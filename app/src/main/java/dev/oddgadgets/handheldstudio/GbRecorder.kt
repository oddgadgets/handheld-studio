package dev.oddgadgets.handheldstudio

/** Something that plays on a Game Boy's sound chip: a whole console ([GbConsole]) or only the chip, told what to do ([ChipSource]). */
interface GbSource {
    val apu: GbApu
    /** Game Boy time so far, in seconds. */
    val now: Double
    /** Runs for [seconds]. False when it can't go on. */
    fun go(seconds: Double): Boolean
    /** With the screen's hum in the sound, where there is a screen. */
    fun hum(on: GbHum?) {}
}
class GbConsole(private val gb: MiniGb) : GbSource {
    override val apu = gb.apu!!
    override val now get() = gb.clock / SECOND
    override fun go(seconds: Double): Boolean { val until = gb.clock + (seconds * SECOND).toLong(); while (gb.clock < until) { if (gb.stuck) return false; gb.step() }; return true }
    override fun hum(on: GbHum?) { apu.hum = on; if (on != null) gb.draws = true }
    private companion object { const val SECOND = 4194304.0 }
}
/** A song's own player, for the chip alone: writes to it each [tick]. */
interface ChipDriver {
    fun start()
    fun tick()
    /** Where in the song the next tick begins, as a number of its own; null when that's halfway something. */
    val begins: Int?
    /** It stopped, for good. */
    val done: Boolean get() = false
    companion object {
        /** How many seconds [p] takes once round, and whether it goes on after that. */
        fun round(hz: Double, p: ChipDriver): Pair<Double, Boolean> { val seen = HashSet<Int>(); var n = 0
            while (n < hz * 1800) { if (p.done) return n / hz to false; if (p.begins?.let(seen::add) == false) break; p.tick(); n++ }
            return n / hz to true }
    }
}
/** The chip alone; [tick] writes to it [hz] times a second. */
class ChipSource(hz: Double, color: Boolean = false, private val tick: (GbApu) -> Unit) : GbSource {
    override val apu = GbApu(GbRecorder.RATE, color)
    private var cycles = 0L; private var due = 0.0; private val every = SECOND / hz
    override val now get() = cycles / SECOND
    override fun go(seconds: Double): Boolean { val until = Math.round((now + seconds) * SECOND)
        while (cycles < until) { if (cycles >= due) { tick(apu); due += every }; apu.mCycle(false); cycles++ }
        return true }
    companion object { private const val SECOND = 1048576.0; /** How often a Game Boy draws its screen. */ const val SCREEN = 4194304.0 / 70224 }
}

/** The sound of a [GbSource] as it's made, or for a file: LSDj's songs, GBS files and those of the trackers all go through here. */
class GbRecorder(/** Up and ready to play; [apart]: each channel can be had by itself. */ private val start: (apart: Boolean, cancel: () -> Boolean) -> GbSource,
                 /** How long once round takes and whether it goes on after that, when that's known without listening ([ChipDriver.round]). */ private val round: Pair<Double, Boolean>? = null,
                 /** What sets it going, when that's part of the song ([GbSource.go] for a while). */ private val begin: (GbSource, (Double) -> Boolean) -> Unit = { _, _ -> }) {
    /**
     * Hands over each quarter second as it's made ([onChunk] gets the stereo samples, 16-bit at [RATE], and the time played so far): for playing
     * while it runs. Ends after [quiet] seconds of silence once it has played (not when it's known to go on); one that makes no sound at all after [NOTHING_S]. [hum] can change while it plays.
     */
    fun stream(maxSeconds: Int = 600, quiet: Double = 3.0, cancel: () -> Boolean = { false }, hum: () -> Boolean = { false },
               /** Each channel by itself too, just before the mix of that stretch. */ apart: ((List<ShortArray>) -> Unit)? = null, /** Hears the notes. */ notes: ChipEar? = null, /** Plays channels on something else. */ band: ChipBand? = null, /** Each channel too, whenever it wants. */ parts: PartsEar? = null, onChunk: (ShortArray, Double) -> Unit) {
        val buzz = GbHum(RATE)
        val gb = start(apart != null, cancel); val apu = gb.apu
        if (cancel()) return
        apu.drain()
        val zero = gb.now; fun now() = gb.now - zero
        if (notes != null || band != null) apu.onWrite = { r, v -> val t = now(); notes?.write(t, r, v); band?.write(t, r, v) }
        notes?.before(apu::read)
        var ours = band?.wants == true; if (ours) apu.apart = true
        fun go(seconds: Double): Boolean { if (notes == null && !ours) return gb.go(seconds)
            val steps = Math.round(seconds / 0.005).toInt(); for (i in 0 until steps) { if (!gb.go(seconds / steps)) return false; val t = now(); notes?.look(t) { apu.level(it) }; if (ours) band?.look(t) { apu.level(it) } }; return true }
        begin(gb, ::go)
        val chunk = 0.25; var played = false; var silent = 0.0; var t = now()
        while (t < maxSeconds && !cancel()) {
            gb.hum(if (hum()) buzz else null)
            // It can change while it plays.
            ours = band?.wants == true; val asked = parts?.wants == true; apu.apart = apart != null || ours || asked
            if (!go(chunk)) break
            val each = if (apu.apart) apu.drainApart() else null
            // Quiet or not leaving out the hum.
            val peak = apu.peak
            val pcm = apu.drain().let { if (ours) band!!.mix(it, each!!) else it }
            if (apart != null) apart(each!!)
            if (asked) parts!!.hear(each!!)
            if (peak > 300) { played = true; silent = 0.0 } else if (played) silent += chunk
            t += chunk; onChunk(pcm, t)
            if (played && silent >= quiet && round?.second != true || !played && t >= NOTHING_S) break
        }
    }

    /**
     * Plays it from the top for up to [maxSeconds], handing over the mix ([mix]) and, asked for, each channel ([apart]) as they're made. With [onePass],
     * a song that loops stops once it has gone round once (the start of the repeat fading out over 3 s); cut at the limit it fades too. [progress] gets 0..1; [cancel] stops it.
     */
    fun record(maxSeconds: Int = 180, quiet: Double = 3.0, progress: (Float) -> Unit = {}, cancel: () -> Boolean = { false }, hum: Boolean = false,
               onePass: Boolean = false, apart: ((List<ShortArray>) -> Unit)? = null, notes: ChipEar? = null, band: ChipBand? = null, mix: (ShortArray) -> Unit): TunePlayer.Length {
        val loops = if (onePass && round == null) LoopFinder(RATE) else null; var looped: Int? = null; val end = round?.takeIf { onePass && it.second }?.let { Math.round(it.first * RATE).toInt() }
        var made = 0; var loud = 0
        stream(maxSeconds, quiet, { cancel() || looped != null }, { hum }, apart, notes, band) { pcm, t ->
            mix(pcm); progress((t / maxSeconds).toFloat())
            pcm.indexOfLast { kotlin.math.abs(it.toInt()) >= 300 }.let { if (it >= 0) loud = made + it / 2 + 1 }
            made += pcm.size / 2
            loops?.let { it.add(pcm); looped = it.passEnd() }
            if (end != null && made >= end + RATE * 3) looped = end
        }
        looped?.let { return TunePlayer.Length(minOf(made, it + RATE * 3), 3.0, looped = true) }
        // Leave off the silence at the end, but keep a short tail.
        val frames = minOf(made, loud + RATE / 2)
        return TunePlayer.Length(frames, if (frames >= (maxSeconds - 0.5) * RATE) 2.0 else 0.0)
    }

    /**
     * Finds where a song starts over: chip music repeats exactly, so once the last 8 s of loudness and pitch (20 times a
     * second) match an earlier stretch, the distance between them is the loop (once it has repeated a whole turn, 30 s at least). [passEnd] is then the frame where the
     * first time round ends (where the repeat begins), else null. Checked every 2 s.
     */
    class LoopFinder(private val rate: Int) {
        /** How long once round is, when [passEnd] has it. */
        var turn = 0; private set
        private val level = ArrayList<Float>(); private val zc = ArrayList<Float>()
        private var acc = 0.0; private var cross = 0; private var n = 0; private var last = 0; private var checked = 0
        private val per = rate / 20
        fun add(pcm: ShortArray) {
            for (i in 0 until pcm.size / 2) {
                val m = (pcm[2 * i] + pcm[2 * i + 1]) / 2
                acc += m.toDouble() * m; if ((m >= 0) != (last >= 0)) cross++; last = m
                if (++n == per) { level += kotlin.math.sqrt(acc / per).toFloat(); zc += cross.toFloat(); acc = 0.0; cross = 0; n = 0 }
            }
        }
        fun passEnd(): Int? {
            val size = level.size; val w = 160; val minLag = 200
            if (size < w + minLag || size - checked < 40) return null
            checked = size
            val a = size - w
            val mean = (a until size).sumOf { level[it].toDouble() } / w
            if (mean < 200) return null
            val zMean = (a until size).sumOf { zc[it].toDouble() } / w
            // Every distance's difference; the loop is a clear standout (the noise channel keeps it from being exact).
            val lags = minLag..a; val dls = DoubleArray(lags.count()); val dzs = DoubleArray(dls.size)
            for ((k, lag) in lags.withIndex()) {
                var dl = 0.0; var dz = 0.0
                for (i in a until size) { dl += kotlin.math.abs(level[i] - level[i - lag]); dz += kotlin.math.abs(zc[i] - zc[i - lag]) }
                dls[k] = dl / w; dzs[k] = dz / w
            }
            val median = dls.sorted()[dls.size / 2]
            // The shortest distance that matches (twice the loop matches too).
            for (k in dls.indices) {
                if (dls[k] >= 0.11 * mean + 20 || dzs[k] >= 0.5 * zMean + 1 || dls[k] >= 0.45 * median) continue
                // Only the best of its neighbourhood (a lag a step off matches nearly as well).
                if ((k - 10..k + 10).any { it in dls.indices && dls[it] < dls[k] }) continue
                val lag = minLag + k
                // Back to where the repeat starts matching (2 s at a time, loosely: the frames don't line up with the loop
                // exactly): the first time round ends a loop after that.
                var s = a - lag
                fun alike(from: Int, n: Int) = (from until from + n).sumOf { kotlin.math.abs(level[it] - level[it + lag]).toDouble() } / n < 0.3 * mean + 40
                while (s >= 40 && alike(s - 40, 40)) s -= 40
                // Then half a second at a time from one step later, so it never ends early (cutting the song's end off).
                if (s < a - lag) s += 40
                while (s >= 10 && alike(s - 10, 10)) s -= 10
                // Only once it has repeated a whole turn, and at least 30 s: a pattern repeating in a song's intro isn't its loop.
                if (size - (s + lag) >= maxOf(lag, 600)) { turn = lag * per; return (s + lag) * per }
            }
            return null
        }
    }

    companion object { const val RATE = 44100; const val NOTHING_S = 15.0 }
}

/** What files call the chip's channels. */
internal val CHIP_CHANNELS = listOf("PU1", "PU2", "WAV", "NOI")

/** A song on the Game Boy's sound chip, for the Songs page. [hz]: how often a second its own player runs; [bpm]: what its MIDI file says. */
class ChipTune(private val sound: GbRecorder, private val tune: Tune, private val hz: Double, private val bpm: () -> Int = { 120 }) : TunePlayer {
    private val lsdj = tune is LsdjSave.SongFile
    /** What its channels are played on, when that isn't the chip. */
    var on: (() -> SongSound)? = null
    private fun band() = on?.let { ChipBand(it, lsdj) }
    override val channels get() = CHIP_CHANNELS
    override fun stream(cancel: () -> Boolean, hum: () -> Boolean, parts: PartsEar?, onChunk: (ShortArray, Double) -> Unit) = sound.stream(TunePlayer.LONGEST, cancel = cancel, hum = hum, band = band(), parts = parts, onChunk = onChunk)
    override fun record(maxSeconds: Int, onePass: Boolean, hum: Boolean, progress: (Float) -> Unit, cancel: () -> Boolean, apart: ((List<ShortArray>) -> Unit)?, mix: (ShortArray) -> Unit) =
        sound.record(maxSeconds, progress = progress, cancel = cancel, hum = hum, onePass = onePass, apart = apart, band = band(), mix = mix)
    override fun score(kind: Score, maxSeconds: Int, onePass: Boolean, progress: (Float) -> Unit, cancel: () -> Boolean): ByteArray? {
        val midi = SongMidi(bpm(), lsdj); val uge = SongUge(hz, lsdj); val gbs = SongGbs(if (lsdj) SongGbs.LSDJ else hz)
        val len = sound.record(maxSeconds, onePass = onePass, progress = progress, cancel = cancel, notes = when (kind) { Score.MIDI -> midi; Score.UGE -> uge; Score.GBS -> gbs }) { }
        if (cancel()) return null
        val until = len.frames.toDouble() / GbRecorder.RATE - if (len.looped) len.fade else 0.0; val name = tune.name.trim().ifEmpty { "song" }
        return when (kind) { Score.MIDI -> midi.file(until, name); Score.UGE -> uge.song(name, tune.by, until)?.bytes(); Score.GBS -> gbs.file(name, tune.by, until, len.looped) }
    }
    companion object {
        /** For a song that has a [driver] in the app: [round] is what [ChipDriver.round] says of it. */
        fun of(tune: Tune, hz: Double, round: Pair<Double, Boolean>, bpm: Int, /** How often its notes can change, when that isn't [hz]. */ ticks: Double = hz, driver: (chip: (Int, Int) -> Unit) -> ChipDriver) = ChipTune(GbRecorder({ apart, _ -> lateinit var chip: GbApu; val p = driver { r, v -> chip.write(r, v) }
            ChipSource(hz) { p.tick() }.also { chip = it.apu; chip.apart = apart; p.start() } }, round), tune, ticks) { bpm }
    }
}
