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
    /** How long it's silent when it's over: some songs only sound now and then. */
    private val rest = if (round == null) 10.0 else 3.0

    /**
     * Hands over each quarter second as it's made ([onChunk] gets the stereo samples, 16-bit at [RATE], and the time played so far): for playing
     * while it runs. Ends after [quiet] seconds of silence once it has played (not when it's known to go on); one that makes no sound at all after [NOTHING_S]. [hum] can change while it plays.
     */
    fun stream(maxSeconds: Int = 600, quiet: Double = rest, cancel: () -> Boolean = { false }, hum: () -> Boolean = { false },
               /** Each channel by itself too, just before the mix of that stretch. */ apart: ((List<ShortArray>) -> Unit)? = null, /** Hears the notes. */ notes: ChipEar? = null, /** Plays channels on something else. */ band: ChipBand? = null, /** Each channel too, whenever it wants. */ parts: PartsEar? = null, loops: LoopFinder? = null, onChunk: (ShortArray, Double) -> Unit) {
        val buzz = GbHum(RATE)
        val gb = start(apart != null, cancel); val apu = gb.apu
        if (cancel()) return
        apu.drain()
        val zero = gb.now; fun now() = gb.now - zero
        if (notes != null || band != null || loops != null) apu.onWrite = { r, v -> val t = now(); notes?.write(t, r, v); band?.write(t, r, v); loops?.write(t, r, v) }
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
    fun record(maxSeconds: Int = 180, quiet: Double = rest, progress: (Float) -> Unit = {}, cancel: () -> Boolean = { false }, hum: Boolean = false,
               onePass: Boolean = false, apart: ((List<ShortArray>) -> Unit)? = null, notes: ChipEar? = null, band: ChipBand? = null, mix: (ShortArray) -> Unit): TunePlayer.Length {
        val loops = if (onePass && round == null) LoopFinder() else null; var looped: Int? = null; var turn = 0; val end = round?.takeIf { onePass && it.second }?.let { Math.round(it.first * RATE).toInt() }
        var made = 0; var loud = 0
        stream(maxSeconds, quiet, { cancel() || looped != null }, { hum }, apart, notes, band, loops = loops) { pcm, t ->
            mix(pcm); progress((t / maxSeconds).toFloat())
            pcm.indexOfLast { kotlin.math.abs(it.toInt()) >= 300 }.let { if (it >= 0) loud = made + it / 2 + 1 }
            made += pcm.size / 2
            loops?.turn(t)?.let { (from, long) -> looped = Math.round((from + long) * RATE).toInt(); turn = Math.round(long * RATE).toInt() }
            if (end != null && made >= end + RATE * 3) { looped = end; turn = end }
        }
        looped?.let { return TunePlayer.Length(minOf(made, it + RATE * 3), 3.0, turn) }
        // Leave off the silence at the end, but keep a short tail.
        val frames = minOf(made, loud + RATE / 2)
        return TunePlayer.Length(frames, if (frames >= (maxSeconds - 0.5) * RATE) 2.0 else 0.0)
    }

    companion object { const val RATE = 44100; const val NOTHING_S = 15.0 }
}

/**
 * Finds where a song starts over by the notes the chip is told to play ([write]): once all channels do the same as before, at the same time apart, for a whole
 * turn and [SURE] seconds, that's the loop. A part that only repeats a few times has another melody or drums by then. How loud it sounds isn't enough to go by.
 */
class LoopFinder {
    /** A channel's notes: when, and how high ([GbApu]'s registers). */
    private class Notes(val noise: Boolean) { var n = 0; var at = DoubleArray(256); var key = IntArray(256)
        fun add(t: Double, k: Int) { if (n == at.size) { at = at.copyOf(2 * n); key = key.copyOf(2 * n) }; at[n] = t; key[n++] = k } }
    private val each = List(4) { Notes(it == 3) }; private val io = IntArray(0x40); private var next = 8.0
    fun write(t: Double, reg: Int, v: Int) { if (reg !in 0x10..0x23) return; io[reg] = v
        // NR14, NR24, NR34 and NR44 begin a note.
        if (reg < 0x14 || reg % 5 != 0 || v and 0x80 == 0) return; val c = (reg - 0x14) / 5; each[c].add(t, if (c == 3) io[0x22] else io[reg - 1] or (v and 7 shl 8)) }

    /** At [now] seconds: when the first time round begins to be the same as the next, and how long a turn is; null when it isn't there (yet). Looks only now and then. */
    fun turn(now: Double): Pair<Double, Double>? { if (now < next) return null; next = now + maxOf(2.0, now / 30)
        val ch = each.filter { it.n > 0 }; val heard = ch.maxOfOrNull { it.at[it.n - 1] } ?: return null
        // Only a last note that's never let go.
        if (now - heard > SURE) return heard to 10.0
        if (now - heard > 10 || ch.sumOf { it.n } < 12) return null
        val own = ch.map(::turns); val same = ch.mapIndexed { i, c -> own[i].map { it to from(c, it, now) } }
        // Channels can go round in their own time, so the song's is a few times one of those.
        for (l in own.flatten().flatMap { t -> (1..6).map { t * it } }.filter { 2 * it < now }.sorted()) { var s = 0.0
            for ((i, c) in ch.withIndex()) { val last = c.at[c.n - 1]
                // Silent by now: that was the beginning. One that has a turn of its own never has to fit.
                s = maxOf(s, if (now - last > maxOf(l, 10.0)) last else minOf(from(c, l, now), same[i].filter { it.first < l }.minOfOrNull { it.second } ?: now)); if (now - s - l < maxOf(l, SURE)) break }
            if (now - s - l >= maxOf(l, SURE)) return s to l }
        return null }
    /** How long [c] may take to go round: its last notes are the same as those before them. */
    private fun turns(c: Notes): List<Double> { val n = c.n; val out = ArrayList<Double>(); if (n < 8) return out; val last = c.at[n - 1]; val z = IntArray(n); var l = 0; var r = 0
        fun k(i: Int) = c.key[n - 1 - i]
        for (i in 1 until n) { if (i < r) z[i] = minOf(r - i, z[i - l]); while (i + z[i] < n && k(z[i]) == k(i + z[i])) z[i]++; if (i + z[i] > r) { l = i; r = i + z[i] }
            val t = last - c.at[n - 1 - i]
            if (t >= SHORT && z[i] > 4 && last - c.at[maxOf(0, n - z[i])] >= 0.95 * maxOf(t, 15.0) && out.none { kotlin.math.abs(t / it - Math.round(t / it)) * it <= 0.1 }) { out += t; if (out.size == 8) break } }
        return out }
    /** From when on [c] does the same [turn] later, but for a note here and there; [now] when it never does. */
    private fun from(c: Notes, turn: Double, now: Double): Double { var j = c.n - 1; var i = j; var start = now; val ok = BooleanArray(12); var bad = 0; var seen = 0
        while (i >= 0) { val t = c.at[i]; if (t < turn - NEAR) return if (start < now) 0.0 else now
            while (j >= 0 && c.at[j] > t - turn + NEAR) j--
            var k = j; var same = false; while (k >= 0 && c.at[k] >= t - turn - NEAR && !same) { same = if (c.noise) c.key[k] == c.key[i] else kotlin.math.abs(c.key[k] - c.key[i]) <= 8; k-- }
            if (seen >= ok.size && !ok[seen % ok.size]) bad--; ok[seen++ % ok.size] = same; if (!same && ++bad > 3) return maxOf(0.0, start - turn)
            if (same) start = t; i-- }
        return if (start < now) 0.0 else now }
    private companion object { const val SURE = 30.0; const val SHORT = 1.5; const val NEAR = 0.04 }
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
