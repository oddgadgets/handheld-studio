package dev.oddgadgets.handheldstudio

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * A song made in Mario Paint: up to 96 steps of three notes, each an instrument (0..14) and a place on the staff (1..13, 13 the
 * highest). [data]: the 576 bytes of notes as its save has them (note, instrument; an instrument from 0x80 is a rest), then
 * where it ends, whether it starts over, the tempo slider and its beat. The format was worked out by B00daW, HertzDevil and
 * Jangler (NESdev); tempo, volumes, lengths and tuning were read off the game itself.
 */
class PaintSong private constructor(override val name: String, val data: ByteArray, /** Whose instruments it's for: ours ([OwnSounds]) or the game's; null: as Settings has it. */ val ours: Boolean? = null) : Tune {
    override val program get() = MarioPaint.NAME
    override val hums get() = false
    override val fileName get() = "${name.trim().ifEmpty { "Song" }}.$ENDING"
    /** [ours] goes where the game keeps its counting, which is nothing to a song. */
    override fun bytes() = data.copyOf().also { it[OURS] = when (ours) { true -> 1; false -> 2; null -> 0 } } + name.toByteArray()
    /** The same notes, whichever instruments they're for. */
    override fun same(file: ByteArray) = file.size >= SIZE && file.copyOf(SIZE).also { it[OURS] = 0 }.contentEquals(data)
    override fun named(name: String) = PaintSong(name, data, ours)
    fun playedOn(ours: Boolean?) = PaintSong(name, data, ours)
    override val key by lazy { tuneKey(data) }

    private fun word(at: Int) = (data[at].toInt() and 255) or (data[at + 1].toInt() and 255 shl 8)
    /** The end's place on the screen: 16 before the first step, 8 dots to a step. */
    val steps = ((word(NOTES) - 16) / 8).coerceIn(1, STEPS)
    val loops get() = word(NOTES + 2) != 0
    /** Three quarter time, else four. */
    val beats get() = if (data[NOTES + 14].toInt() == 0) 3 else 4
    /** What the game counts up by each picture; a step is due whenever that passes 2^32. The European game counts a fifth more, as it draws a fifth fewer. */
    private val pace = (word(NOTES + 4).coerceAtMost(FASTEST) + 14) * PACE
    val stepSeconds = 4294967296.0 / pace / PICTURES
    override val seconds = steps * stepSeconds
    /** When step [n] sounds, counted from the first: on a picture of the game's, as it does. */
    fun at(n: Int): Double = (picture(n + 1L) - picture(1L)) / PICTURES
    private fun picture(step: Long): Long = ((step shl 32) + pace - 1) / pace

    class Note(val instrument: Int, val note: Int)
    /** What voice [v] (0..2) plays in step [n]; null: it goes on with what it was at. */
    fun note(n: Int, v: Int): Note? { val i = n * 6 + v * 2; val ins = data[i + 1].toInt() and 255; val note = data[i].toInt() and 255; return if (ins < INSTRUMENTS && note in 1..HIGHEST) Note(ins, note) else null }
    val notes = (0 until steps).sumOf { n -> (0 until VOICES).count { note(n, it) != null } }

    // ----- changing it: a new song each time, so Undo is only the one before -----
    /** The tempo slider, 0..[FASTEST], and what it comes to in steps a minute. */
    val slider get() = word(NOTES + 4).coerceAtMost(FASTEST)
    val bpm get() = Math.round(60 / stepSeconds).toInt()
    private fun with(change: (ByteArray) -> Unit) = PaintSong(name, data.copyOf().also(change), ours)
    private fun with(at: Int, v: Int) = with { it[NOTES + at] = v.toByte(); it[NOTES + at + 1] = (v shr 8).toByte() }
    private fun voiceAt(n: Int, note: Int) = (0 until VOICES).firstOrNull { note(n, it)?.note == note }
    private fun cell(n: Int, v: Int, note: Int, instrument: Int) = with { it[n * 6 + v * 2] = note.toByte(); it[n * 6 + v * 2 + 1] = instrument.toByte() }
    fun has(n: Int, note: Int) = voiceAt(n, note) != null
    /** [instrument] put at height [note] in step [n]: in place of another one there (the game never has two at one height), else on the last free voice, as the game does. Null when the step is full. */
    fun put(n: Int, note: Int, instrument: Int): PaintSong? = (voiceAt(n, note) ?: (VOICES - 1 downTo 0).firstOrNull { note(n, it) == null })?.let { cell(n, it, note, instrument) }
    fun without(n: Int, note: Int): PaintSong = voiceAt(n, note)?.let { cell(n, it, 0xFF, 0xFF) } ?: this
    /** What a tap does: puts it there, or takes it off when it's there already ([instrument] null: whichever it is). */
    fun tapped(n: Int, note: Int, instrument: Int?): PaintSong? = voiceAt(n, note).let { v -> if (instrument == null || v != null && note(n, v)?.instrument == instrument) without(n, note) else put(n, note, instrument) }
    /** The note at height [note] in step [n], at height [to] instead, on its own voice still; null when another one is there. */
    fun moved(n: Int, note: Int, to: Int): PaintSong? = if (to == note) this else if (has(n, to)) null else voiceAt(n, note)?.let { v -> cell(n, v, to, note(n, v)!!.instrument) }
    /** The note in step [n] nearest to height [at] (between two lines too): notes right above each other overlap. Null when none is within a line of it. */
    fun nearest(n: Int, at: Float): Note? = (0 until VOICES).mapNotNull { note(n, it) }.minByOrNull { kotlin.math.abs(it.note - at) }?.takeIf { kotlin.math.abs(it.note - at) <= 1 }
    fun ending(steps: Int) = with(0, 16 + steps.coerceIn(1, STEPS) * 8)
    fun looping(on: Boolean) = with(2, if (on) 1 else 0)
    fun fast(slider: Int) = with(4, slider.coerceIn(0, FASTEST))
    fun beating(beats: Int) = with(14, if (beats == 3) 0 else 1)
    fun cleared() = with { it.fill(-1, 0, NOTES) }

    companion object {
        const val VOICES = 3; const val STEPS = 96; const val INSTRUMENTS = 15; const val HIGHEST = 13
        const val NOTES = STEPS * VOICES * 2; const val SIZE = NOTES + 16; private const val OURS = NOTES + 6
        const val ENDING = "paintsong"
        /** Pictures a second on the American and Japanese console. */
        const val PICTURES = 60.0988
        const val PACE = 0x323819L; const val PACE_EU = 0x3C4351L
        const val FASTEST = 0x9F

        /** The song at [at]; null when there's not a note in it. What the game leaves of its counting goes, so the same song is the same. */
        fun of(d: ByteArray, at: Int, name: String): PaintSong? { if (at < 0 || at + SIZE > d.size) return null
            val b = d.copyOfRange(at, at + SIZE); b.fill(0, NOTES + 6, NOTES + 14); return PaintSong(name, b).takeIf { it.notes > 0 } }
        /** One kept before ([bytes]). */
        fun read(file: ByteArray): PaintSong? = of(file, 0, if (file.size > SIZE) String(file, SIZE, file.size - SIZE) else "")?.playedOn(when (file[OURS].toInt()) { 1 -> true; 2 -> false; else -> null })
        /** One with nothing in it yet, as the game starts one. */
        fun empty(name: String) = PaintSong(name, ByteArray(SIZE)).cleared().ending(STEPS).fast(0x50).beating(4)
        /** The songs that come with the game: found by a tempo that goes with its slider. */
        fun inGame(rom: ByteArray): List<PaintSong> { val l = ArrayList<PaintSong>()
            for (at in NOTES..rom.size - 16 step 2) { fun b(i: Int) = rom[at + i].toInt() and 255
                if (b(3) != 0 || b(5) != 0 || b(2) > 1 || b(4) > FASTEST) continue
                val pace = b(6).toLong() or (b(7).toLong() shl 8) or (b(8).toLong() shl 16) or (b(9).toLong() shl 24)
                if (pace == (b(4) + 14) * PACE || pace == (b(4) + 14) * PACE_EU) of(rom, at - NOTES, "${MarioPaint.NAME} ${l.size + 1}")?.let { l += it } }
            return l }
    }
}

/**
 * The composer's instruments out of the user's own game file: what the game puts in its sound chip's memory (samples and
 * tables), and the songs that come with it. Kept in the app's files only, never shipped.
 */
class PaintSound private constructor(private val ram: ByteArray, val songs: List<PaintSong>) : Band {
    override fun voice(): Band.Voice = Voice()
    override fun length(instrument: Int, note: Int) = voicing(instrument, note).length
    fun bytes(): ByteArray = songs.fold(ram) { a, s -> a + s.data }
    private fun b(at: Int) = ram[at and 0xFFFF].toInt() and 255
    private fun w(at: Int) = b(at) or (b(at + 1) shl 8)

    /** How a note of an instrument is played: what the game sets the chip to. [length] in seconds, then it's let go. */
    class Voicing(val sample: Int, val pitch: Int, val left: Int, val right: Int, val adsr: Int, val slope: Int, val gain: Int, val length: Double)
    fun voicing(instrument: Int, note: Int): Voicing {
        // The boat's upper half is a cymbal.
        val sample = if (instrument == 12 && note >= 7) CYMBAL else b(SAMPLES + instrument); val at = SETTINGS + 6 * sample
        val volume = b(VOLUMES + instrument); val pan = b(PANS + instrument)
        fun side(place: Int, flip: Boolean) = (volume * b(PAN + place) shr 8).let { if (flip) -it else it }
        return Voicing(b(at), pitch(b(KEYS + b(FIRST + instrument) + note - 1) and 0x7F, b(FINE + instrument), b(at + 4), b(at + 5)),
            side(pan and 31, pan and 0x80 != 0), side(20 - (pan and 31), pan and 0x40 != 0), b(at + 1), b(at + 2), b(at + 3), (b(LENGTHS + instrument) - 1) * 0.016)
    }
    /** The game's sum: [key] and [fine] (256ths of a half tone) from its scale, times the sample's own [high].[low]. */
    private fun pitch(key: Int, fine: Int, high: Int, low: Int): Int {
        val a = w(SCALE + key % 12 * 2); val next = w(SCALE + key % 12 * 2 + 2)
        val p = (a + ((next - a and 255) * fine shr 8)) * 2 shr (6 - key / 12).coerceAtLeast(0)
        return (low * (p shr 8) + (low * (p and 255) shr 8) + high * (p and 255) + ((high * (p shr 8) and 255) shl 8)) and 0x3FFF
    }

    /**
     * One of the sound chip's voices, 32000 times a second: a sample of 4-bit steps (BRR) read at any pitch, smoothed between
     * four of its points, under an envelope. After Martin Korth's notes on the chip (Fullsnes).
     */
    inner class Voice : Band.Voice {
        private var v: Voicing? = null; private var at = 0; private var loop = 0; private var head = 0; private var pos = 0; private var wait = 0
        private val pcm = IntArray(16); private val was = IntArray(3); private var p1 = 0; private var p2 = 0
        private var env = 0; private var stage = OFF; private var time = 0
        override var left = 0; private set; override var right = 0; private set
        override val silent get() = stage == OFF

        override fun start(instrument: Int, note: Int) { val n = voicing(instrument, note); v = n; at = w(DIRECTORY + 4 * n.sample); loop = w(DIRECTORY + 4 * n.sample + 2); p1 = 0; p2 = 0; was.fill(0); block(); pos = 0; env = 0; stage = ATTACK; wait = 5 }
        override fun letGo() { if (stage != OFF) stage = RELEASE }

        /** The next sixteen points of the sample; false at the end of one that doesn't go round. */
        private fun block() {
            head = b(at); val shift = head shr 4
            for (i in 0 until 16) {
                val nib = b(at + 1 + i / 2).let { if (i % 2 == 0) it shr 4 else it and 15 }.let { if (it > 7) it - 16 else it }
                var s = if (shift <= 12) nib shl shift shr 1 else if (nib < 0) -0x800 else 0
                val older = p2 shr 1
                when (head shr 2 and 3) {
                    1 -> s += (p1 shr 1) + (-p1 shr 5)
                    2 -> s += p1 - older + (older shr 4) + (p1 * -3 shr 6)
                    3 -> s += p1 - older + (p1 * -13 shr 7) + (older * 3 shr 4)
                }
                s = (s.coerceIn(-32768, 32767) * 2).toShort().toInt(); pcm[i] = s; p2 = p1; p1 = s
            }
        }
        private fun point(i: Int) = if (i < 0) was[i + 3] else pcm[i]

        override fun next() {
            val n = v; left = 0; right = 0; if (n == null || stage == OFF) return
            if (wait > 0) { wait--; return }
            val i = pos shr 12; val f = pos shr 4 and 255
            var s = (CURVE[255 - f] * point(i - 3) shr 11) + (CURVE[511 - f] * point(i - 2) shr 11) + (CURVE[256 + f] * point(i - 1) shr 11)
            s = (s.toShort() + (CURVE[f] * point(i) shr 11)).coerceIn(-32768, 32767) and -2
            s = s * env shr 11 and -2; left = s * n.left shr 7; right = s * n.right shr 7
            envelope(n)
            pos += n.pitch
            while (pos >= 0x10000) { pos -= 0x10000; for (k in 0..2) was[k] = pcm[13 + k]
                if (head and 1 != 0) { if (head and 2 == 0) { stage = OFF; env = 0; return }; at = loop } else at += 9
                block() }
        }
        private fun envelope(n: Voicing) {
            time++
            if (stage == RELEASE) { env -= 8; if (env <= 0) { env = 0; stage = OFF }; return }
            fun due(rate: Int) = RATES[rate].let { it != 0 && time % it == 0 }
            fun sink() { env -= (env - 1 shr 8) + 1 }
            if (n.adsr and 0x80 != 0) when (stage) {
                ATTACK -> { val rate = (n.adsr and 15) * 2 + 1; if (due(rate)) env += if (rate < 31) 0x20 else 0x400; if (env > 0x7FF) { env = 0x7FF; stage = DECAY } }
                DECAY -> { if (due((n.adsr shr 3 and 14) + 16)) sink(); if (env shr 8 == n.slope shr 5) stage = SUSTAIN }
                else -> if (due(n.slope and 31)) sink()
            } else if (n.gain < 0x80) env = n.gain * 16
            else if (due(n.gain and 31)) when (n.gain shr 5) { 4 -> env -= 0x20; 5 -> sink(); 6 -> env += 0x20; else -> env += if (env < 0x600) 0x20 else 8 }
            env = env.coerceIn(0, 0x7FF)
        }
    }

    companion object {
        private const val CYMBAL = 0x10; private const val STAND_IN = 18
        const val RATE = 32000; const val FILE = "mariopaint-sound.bin"
        private const val SAMPLES = 0x254C; private const val VOLUMES = 0x256A; private const val PANS = 0x2588; private const val FIRST = 0x25A6; private const val KEYS = 0x25C4; private const val FINE = 0x2687; private const val LENGTHS = 0x26A5
        private const val SCALE = 0xE7A; private const val PAN = 0xE31; private const val DIRECTORY = 0x6C00; private const val SETTINGS = 0x6E00
        private const val OFF = 0; private const val ATTACK = 1; private const val DECAY = 2; private const val SUSTAIN = 3; private const val RELEASE = 4
        /** How many samples apart an envelope's steps are, by its rate. */
        private val RATES = intArrayOf(0, 2048, 1536, 1280, 1024, 768, 640, 512, 384, 320, 256, 192, 160, 128, 96, 80, 64, 48, 40, 32, 24, 20, 16, 12, 10, 8, 6, 5, 4, 3, 2, 1)
        /** The chip's curve between points, by the formula ares uses. */
        private val CURVE = DoubleArray(512) { i -> val k = 511.5 - i; val s = sin(PI * k * 1.28 / 1024); val t = (cos(PI * k * 2 / 1023) - 1) * 0.5; val u = (cos(PI * k * 4 / 1023) - 1) * 0.08; s * (t + u + 1) / k }
            .let { c -> IntArray(512).also { out -> for (f in 0 until 128) { val four = intArrayOf(255 - f, 511 - f, 256 + f, f); val sum = 2048 / four.sumOf { c[it] }
                for (k in four) { out[k] = Math.round(c[k] * sum).toInt() } } } }

        /**
         * Out of the game's [file]. It sends its sound chip blocks (length, address, bytes; 0 ends them): its program with a first
         * set of sounds when it's turned on, then other sounds for each screen. The composer's are the ones where every
         * instrument has a sample of its own (the others leave a stand-in of 32 points for what they don't use). Null when they aren't there.
         */
        fun read(file: ByteArray): PaintSound? { val rom = SuperBorders.plain(file); fun w(at: Int) = (rom[at].toInt() and 255) or (rom[at + 1].toInt() and 255 shl 8)
            /** The blocks from [from] on, put in [ram]; where they went, or null when it's something else. */
            fun load(from: Int, ram: ByteArray): Set<Int>? { val got = HashSet<Int>(); var at = from
                while (at + 4 <= rom.size) { val n = w(at); val to = w(at + 2); if (n == 0) return got; if (at + 4 + n > rom.size || to + n > ram.size) return null; rom.copyInto(ram, to, at + 4, at + 4 + n); got += to; at += 4 + n }
                return null }
            fun starts(address: Int) = (0 until rom.size - 4).asSequence().filter { rom[it + 2] == address.toByte() && rom[it + 3] == (address shr 8).toByte() }
            val base = starts(0x500).filter { w(it) in 0x2200..0x6000 }.firstNotNullOfOrNull { at -> ByteArray(0x10000).takeIf { load(at, it)?.containsAll(listOf(DIRECTORY, SETTINGS)) == true } } ?: return null
            val songs = PaintSong.inGame(rom)
            return starts(SETTINGS).firstNotNullOfOrNull { at -> val ram = base.copyOf(); if (load(at, ram)?.contains(DIRECTORY) == true) of(ram, songs) else null } }
        /** One kept before ([bytes]). */
        fun kept(file: ByteArray): PaintSound? = if (file.size < 0x10000) null else
            of(file.copyOf(0x10000), (0 until (file.size - 0x10000) / PaintSong.SIZE).mapNotNull { PaintSong.of(file, 0x10000 + it * PaintSong.SIZE, "${MarioPaint.NAME} ${it + 1}") })
        private fun of(ram: ByteArray, songs: List<PaintSong>) = PaintSound(ram, songs).takeIf { s ->
            (0 until PaintSong.INSTRUMENTS).all { i -> s.b(SAMPLES + i) < 0x20 && s.b(LENGTHS + i) in 2..0x60 && s.b(PANS + i) and 31 <= 20 && s.b(FIRST + i) + PaintSong.HIGHEST <= FINE - KEYS } &&
                ((0 until PaintSong.INSTRUMENTS).map { s.b(SAMPLES + it) } + CYMBAL).all { n -> s.w(DIRECTORY + 4 * n) >= 0x7000 && s.w(DIRECTORY + 4 * n + 2) - s.w(DIRECTORY + 4 * n) != STAND_IN } }
    }
}

/** [song] on the instruments of the game, or ours. */
class PaintPlayer(private val sound: Band, private val song: PaintSong) : TunePlayer {
    /** The step it starts at; and its notes as they are by now, while it's being changed. */
    var from = 0; var live: (() -> PaintSong)? = null
    override val channels = listOf("1", "2", "3")
    override fun stream(cancel: () -> Boolean, hum: () -> Boolean, onChunk: (ShortArray, Double) -> Unit) { play(600, false, cancel, null, onChunk) }
    override fun record(maxSeconds: Int, onePass: Boolean, hum: Boolean, progress: (Float) -> Unit, cancel: () -> Boolean, apart: ((List<ShortArray>) -> Unit)?, mix: (ShortArray) -> Unit): TunePlayer.Length {
        val all = if (onePass || !song.loops) song.seconds + 1 else maxSeconds.toDouble()
        return play(maxSeconds, onePass, cancel, apart) { pcm, t -> mix(pcm); progress((t / all).toFloat().coerceAtMost(1f)) }
    }

    /** The song from the top: once ([onePass], or when it doesn't start over), else for [maxSeconds]. What still sounds at its end rings out. */
    private fun play(maxSeconds: Int, onePass: Boolean, cancel: () -> Boolean, apart: ((List<ShortArray>) -> Unit)?, out: (ShortArray, Double) -> Unit): TunePlayer.Length {
        val voices = List(PaintSong.VOICES) { sound.voice() }; val off = LongArray(PaintSong.VOICES) { Long.MAX_VALUE }
        val whole = Resampler(); val each = List(PaintSong.VOICES) { Resampler() }
        fun at(n: Int) = Math.round(song.at(n) * PaintSound.RATE)
        fun last(n: Int) = n >= song.steps && (onePass || !song.loops)
        var step = from.coerceIn(0, song.steps - 1); var due = at(step); var t = due; var frames = 0; val limit = t + maxSeconds.toLong() * PaintSound.RATE
        fun note(v: Int) = (live?.invoke() ?: song).note(step % song.steps, v)
        val mix = ShortArray(CHUNK * 2); val parts = List(PaintSong.VOICES) { ShortArray(CHUNK * 2) }
        while (t < limit && !cancel()) {
            for (i in 0 until CHUNK) {
                if (!last(step)) {
                    // The game lets go of a note just before the next one on the same voice.
                    if (t == due - CUT) for (v in voices.indices) if (note(v) != null) voices[v].letGo()
                    if (t == due) { for (v in voices.indices) note(v)?.let { n -> voices[v].start(n.instrument, n.note); off[v] = t + Math.round(sound.length(n.instrument, n.note) * PaintSound.RATE) }
                        step++; due = at(step) }
                }
                var l = 0; var r = 0
                for (v in voices.indices) { if (t == off[v]) voices[v].letGo(); voices[v].next(); l += voices[v].left; r += voices[v].right
                    if (apart != null) { parts[v][2 * i] = level(voices[v].left); parts[v][2 * i + 1] = level(voices[v].right) } }
                mix[2 * i] = level(l); mix[2 * i + 1] = level(r); t++
            }
            if (apart != null) apart(parts.mapIndexed { v, p -> each[v].next(p) })
            val pcm = whole.next(mix); frames += pcm.size / 2; out(pcm, t.toDouble() / PaintSound.RATE)
            if (last(step) && t >= due && voices.all { it.silent }) return TunePlayer.Length(frames, 0.0)
        }
        return TunePlayer.Length(frames, if (t >= limit) 2.0 else 0.0)
    }

    /** The notes as they stand on the staff, one to a step; a track for each instrument. */
    override fun score(kind: Score, maxSeconds: Int, onePass: Boolean, progress: (Float) -> Unit, cancel: () -> Boolean): ByteArray? {
        val rounds = if (onePass || !song.loops) 1 else Math.ceil(maxSeconds / song.seconds).toInt().coerceAtLeast(1)
        val until = if (rounds == 1) song.seconds + 1 else maxSeconds.toDouble(); val notes = ArrayList<SongMidi.Note>()
        for (v in 0 until PaintSong.VOICES) { var on: SongMidi.Note? = null
            for (n in 0 until song.steps * rounds) { val x = song.note(n % song.steps, v) ?: continue; val t = n * song.stepSeconds
                on?.let { it.end = minOf(it.end, t) }
                on = SongMidi.Note(x.instrument, t, STAFF[x.note - 1].toDouble()).also { it.peak = 12; it.end = t + sound.length(x.instrument, x.note); notes += it } } }
        return SongMidi.write(notes, until, song.name, 60 / song.stepSeconds, PARTS, song.beats)
    }

    /** 32000 to 44100 a second: 441 out for every 320 in. */
    private class Resampler { private val held = ShortArray((TAPS - 1) * 2)
        fun next(pcm: ShortArray): ShortArray { val all = held + pcm; val n = pcm.size / 2 * 441 / 320; val out = ShortArray(n * 2)
            for (m in 0 until n) { val p = m * 320L; val i = (p / 441).toInt(); val row = SINC[(p % 441).toInt()]
                for (c in 0..1) { var s = 0f; for (k in 0 until TAPS) s += row[k] * all[(i + k) * 2 + c]; out[2 * m + c] = Math.round(s).coerceIn(-32768, 32767).toShort() } }
            all.copyInto(held, 0, all.size - held.size); return out } }

    companion object {
        /** The game's own volume for all of it, and as loud as our other songs. */
        private fun level(s: Int) = ((s.coerceIn(-32768, 32767) * MASTER shr 7) * LOUDER).toInt().coerceIn(-32768, 32767).toShort()
        /** One note by itself, stereo at [PaintSound.RATE], until it's silent. */
        fun one(sound: Band, instrument: Int, note: Int): ShortArray { val v = sound.voice(); val off = Math.round(sound.length(instrument, note) * PaintSound.RATE).toInt()
            val out = ShortArray((off + PaintSound.RATE / 2) * 2); v.start(instrument, note); var t = 0
            while (t < out.size / 2) { if (t == off) v.letGo(); v.next(); out[2 * t] = level(v.left); out[2 * t + 1] = level(v.right); t++; if (v.silent) break }
            return out.copyOf(t * 2) }
        /** A quarter second: a whole number of samples on both sides. */
        private const val CHUNK = PaintSound.RATE / 4
        private const val CUT = PaintSound.RATE * 18 / 1000; private const val MASTER = 0x70; private const val LOUDER = 1.0
        private const val TAPS = 16
        private val SINC = Array(441) { f -> val row = DoubleArray(TAPS) { k -> val x = k - (TAPS / 2 - 1) - f / 441.0; (if (x == 0.0) 1.0 else sin(PI * x * 0.96) / (PI * x * 0.96)) * (0.5 + 0.5 * cos(PI * x / (TAPS / 2))) }
            val sum = row.sum(); FloatArray(TAPS) { (row[it] / sum).toFloat() } }
        /** Its thirteen notes, the B under middle C to the G above the staff. */
        internal val STAFF = intArrayOf(59, 60, 62, 64, 65, 67, 69, 71, 72, 74, 76, 77, 79)
        /** The pictures on its instruments; channel 10 is left out: it's drums. */
        val NAMES = listOf("Mario", "Mushroom", "Yoshi", "Star", "Flower", "Game Boy", "Dog", "Cat", "Pig", "Swan", "Face", "Plane", "Boat", "Car", "Heart")
        private val PARTS = NAMES.mapIndexed { i, n -> SongMidi.Part(n, if (i < 9) i else i + 1, false) }
    }
}
