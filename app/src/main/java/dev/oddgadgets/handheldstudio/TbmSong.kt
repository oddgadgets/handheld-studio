package dev.oddgadgets.handheldstudio

/**
 * Song [number] of a Trackerboy module (.tbm), all versions of the file (0 to 2). Trackerboy and libtrackerboy are stoneface's: the file is read as
 * their `io.nim` does, and played by [TbmPlayer].
 */
class TbmSong private constructor(private val data: ByteArray, private val module: Module, val number: Int) : Tune {
    /** [sequences]: chord, panning, pitch, timbre, envelope, one step each tick. */
    class Instrument(val sequences: List<Sequence>)
    class Sequence(val steps: IntArray, /** Where it goes on after the last step; null: nowhere. */ val loop: Int?)
    /** [note] and [instrument]: -1 for none; [effects]: command (0 none, then in the order of `EffectCmd`) and its value. */
    class Row(val note: Int, val instrument: Int, val effects: List<Pair<Int, Int>>)
    /** [speed]: ticks to a row, in sixteenths; [order]: a track for each channel; [tracks]: by channel * 256 + its number. */
    class Part(val name: String?, val beat: Int, val speed: Int, val rows: Int, val hz: Double, val order: List<IntArray>, val tracks: Map<Int, Array<Row?>>) {
        fun row(pattern: Int, row: Int, channel: Int): Row? = tracks[channel shl 8 or order[pattern][channel]]?.get(row) }
    class Module(val parts: List<Part>, val instruments: Map<Int, Instrument>, /** 16 bytes, as they go in the chip's memory. */ val waves: Map<Int, IntArray>)

    internal val part get() = module.parts[number - 1]; internal val instruments get() = module.instruments; internal val waves get() = module.waves
    override val program get() = PROGRAM
    override val hums get() = false
    override val scores get() = Score.entries
    override val title get() = text(TITLE) ?: module.parts.singleOrNull()?.name ?: ""
    override val by get() = text(TITLE + TEXT)
    override val album get() = title.takeIf { module.parts.size > 1 && it.isNotEmpty() }
    override val own get() = part.name?.takeIf { module.parts.size > 1 }
    override val name get() = if (module.parts.size > 1) own ?: "$title $number" else title
    override val fileName get() = "${title.ifEmpty { "Song" }}.$ENDING"
    override fun bytes() = data
    override fun same(file: ByteArray) = file.size == data.size && looksLike(file) && plain(file).contentEquals(plain(data))
    override fun named(name: String): TbmSong { val b = data.copyOf(); val t = textBytes(name, TEXT); for (i in 0 until TEXT) b[TITLE + i] = t.getOrElse(i) { 0 }; return TbmSong(b, module, number) }
    override val key by lazy { tuneKey(plain(data), byteArrayOf(number.toByte())) }
    override val all: List<Tune> get() = module.parts.indices.map { TbmSong(data, module, it + 1) }
    private val round by lazy { ChipDriver.round(part.hz, TbmPlayer(this) { _, _ -> }) }
    override val seconds get() = round.first
    override fun player(): TunePlayer = ChipTune.of(this, part.hz, round, Math.round(part.hz * 60 * 16 / (part.speed * part.beat.coerceAtLeast(1))).toInt().coerceIn(20, 999)) { TbmPlayer(this, it) }
    private fun text(at: Int): String? = tuneText(data.copyOfRange(at, at + TEXT).takeWhile { it.toInt() != 0 }.toByteArray())

    companion object {
        const val ENDING = "tbm"; const val PROGRAM = "Trackerboy"
        /** How long its texts can be. */
        const val TEXT = 32
        private const val TITLE = 28; private const val HEADER = 160
        private val SIGN = "\u0000TRACKERBOY\u0000".toByteArray()
        private fun looksLike(d: ByteArray) = d.size > HEADER && d.size < 0x400000 && SIGN.indices.all { d[it] == SIGN[it] } && d[24] in 0..2
        private fun plain(d: ByteArray) = d.copyOf().also { it.fill(0, TITLE, TITLE + TEXT) }
        /** [data] at its first song, called [stem] when it has no title; null when it isn't one. */
        fun read(data: ByteArray, stem: String): TbmSong? { if (!looksLike(data)) return null
            val m = runCatching { Reader(data).module() }.getOrNull() ?: return null
            val s = TbmSong(data, m, 1); return if (s.title.isEmpty()) s.named(stem) else s }

        private class Reader(private val d: ByteArray) {
            private var at = HEADER; private val version = d[24].toInt()
            private fun byte() = d[at++].toInt() and 255
            private fun word() = byte() or (byte() shl 8)
            private fun int() = word() or (word() shl 16)
            private fun float() = Float.fromBits(int())
            private fun text(n: Int) = tuneText(d.copyOfRange(at, at + n)).also { at += n }
            private fun rate(system: Int, own: Double) = when (system) { 1 -> 61.1; 2 -> own.takeIf { it > 0 }?.coerceIn(1.0, 1000.0) ?: 30.0; else -> ChipSource.SCREEN }
            /** What's in the next block, which has to be a [name]. */
            private fun <T> block(name: String, read: () -> T): T { repeat(4) { require(byte() == name[it].code) }; val n = int(); require(n in 0..d.size - at); val end = at + n; return read().also { require(at <= end); at = end } }

            fun module(): Module {
                val hz = rate(byteAt(if (version == 0) 25 else 127), when (version) { 0 -> wordAt(26).toDouble(); 1 -> wordAt(128).toDouble(); else -> Float.fromBits(wordAt(128) or (wordAt(130) shl 16)).toDouble() })
                val made = if (version == 0) wordAt(124) else byteAt(124); val waves = if (version == 0) wordAt(126) else byteAt(126); require(made <= MOST && waves <= MOST)
                if (version == 0) { var name: String? = null; val ids = ArrayList<Int>(); val waveIds = ArrayList<Int>()
                    block("INDX") { name = text(byte()); repeat(made) { ids += byte(); text(byte()) }; repeat(waves) { waveIds += byte(); text(byte()) } }
                    block("COMM") {}
                    val part = block("SONG") { part(name, hz) }
                    return Module(listOf(part), block("INST") { ids.sorted().associateWith { instrument() } }, block("WAVE") { waveIds.sorted().associateWith { wave() } }) }
                block("COMM") {}
                val parts = List(byteAt(125) + 1) { block("SONG") { part(text(word()), hz) } }
                return Module(parts, List(made) { block("INST") { byte().also { text(word()) } to instrument() } }.toMap(), List(waves) { block("WAVE") { byte().also { text(word()) } to wave() } }.toMap())
            }
            private fun byteAt(n: Int) = d[n].toInt() and 255
            private fun wordAt(n: Int) = byteAt(n) or (byteAt(n + 1) shl 8)
            private fun wave() = IntArray(16) { byte() }
            private fun instrument(): Instrument { byte(); val first = if (version < 2) { val on = byte() != 0; byte().takeIf { on } } else null
                val s = List(if (version < 2) 4 else 5) { val n = word(); require(n <= 256); val on = byte() != 0; val to = byte(); Sequence(IntArray(n) { byte() }, to.takeIf { on }) }
                return Instrument(if (version < 2) s + Sequence(if (first != null) intArrayOf(first) else IntArray(0), null) else s) }
            private fun part(name: String?, usual: Double): Part {
                val beat = byte(); byte(); val speed = byte(); require(speed in SPEEDS); val patterns = byte() + 1; val rows = byte() + 1; val count = word(); var hz = usual
                if (version > 0) byte()
                if (version > 1) { val system = byte(); val own = float(); if (system in 1..3) hz = rate(system - 1, own.toDouble()) }
                val order = List(patterns) { IntArray(4) { byte() } }; val tracks = HashMap<Int, Array<Row?>>()
                repeat(count) { val c = byte(); require(c < 4); val id = byte(); val t = tracks.getOrPut(c shl 8 or id) { arrayOfNulls(rows) }
                    repeat(byte() + 1) { val r = byte(); require(r < rows); t[r] = Row(byte() - 1, byte() - 1, List(3) { byte() to byte() }).takeIf { it.note >= 0 || it.instrument >= 0 || it.effects.any { e -> e.first != 0 || e.second != 0 } } } }
                return Part(name?.takeIf { it != UNNAMED }, beat, speed, rows, hz, order, tracks) }
        }
        private const val MOST = 64
        /** What Trackerboy calls a song until it gets a name. */
        private const val UNNAMED = "New song"
        /** A tick is 16: 1 to 15 of them to a row. */
        val SPEEDS = 0x10..0xF0
    }
}

/** libtrackerboy's engine, line by line (`tracking.nim`, `enginecontrol.nim`, `frequency.nim`, `apucontrol.nim`): what it writes to the sound chip ([chip]: register, value) each [tick]. */
class TbmPlayer(private val song: TbmSong, private val chip: (Int, Int) -> Unit) : ChipDriver {
    private val part = song.part
    /** What a row asks for; -1: nothing. */
    private class Op(r: TbmSong.Row, last: Int) {
        var note = r.note.takeIf { it != CUT } ?: -1; val instrument = r.instrument; var cut = if (r.note == CUT) 0 else -1
        var jump = -1; var skip = -1; var halt = false; var speed = -1; var delay = 0; var envelope = -1; var timbre = -1; var panning = -1; var sweep = -1; var volume = -1
        /** What moves the pitch, as its command, and by how much. */ var move = 0; var by = 0
        var vibrato = -1; var vibratoDelay = -1; var tune = -1
        init { if (note > last) note = last
            for ((c, p) in r.effects) when (c) { 1 -> { jump = p; skip = -1 }; 2 -> halt = true; 3 -> { skip = p; jump = -1 }; 4 -> if (p in TbmSong.SPEEDS) speed = p; 6 -> envelope = p; 7 -> timbre = minOf(p, 3); 8 -> panning = minOf(p, 3); 9 -> sweep = p
                10 -> cut = p; 11 -> if (p > 0) delay = p; 13, 14, 15, 16, 20, 21 -> { move = c; by = p }; 17 -> vibrato = p; 18 -> vibratoDelay = p; 19 -> tune = p; 22 -> if (p and 0x88 == 0) volume = p } }
    }
    private inner class Track(val c: Int) {
        val last = if (c == 3) 59 else 83
        var op: Op? = null; var wait = 0
        var instrument: TbmSong.Instrument? = null; val steps = IntArray(5)
        var cut = 0; var on = false; var fresh = false
        // Kept for the notes to come, and as it is now.
        var envelope = if (c == 2) 0 else 0xF0; var panning = 3; var timbre = if (c == 3) 0 else 3; val now = IntArray(4); val was = intArrayOf(-1, -1, -1, -1)
        var note = 0; var tune = 0; var pitch = 0; var bend = 0
        var move = 0; var amount = 0; var target = 0; val chord = IntArray(3); var n1 = 0; var n2 = 0; var beat = 0
        var vDelay = 0; var vPeriod = 0; var vExtent = 0; var vWait = 0; var vCount = 0; var vValue = 0

        fun pitchOf(n: Int) = if (c == 3) n else TONES[n.coerceIn(0, 83)]
        private val top get() = if (c == 3) 59 else 2047
        private fun moves(m: Int) { if (move != m) { move = m; amount = 0; target = 0; chord.fill(0); n1 = 0; n2 = 0; beat = 0 } }

        fun begin(o: Op) {
            if (o.instrument >= 0) song.instruments[o.instrument]?.let { instrument = it; steps.fill(0) }
            if (o.envelope >= 0) { envelope = o.envelope; now[ENVELOPE] = envelope }
            if (o.panning >= 0) { panning = o.panning; now[PANNING] = panning }
            if (o.timbre >= 0) { timbre = o.timbre; now[TIMBRE] = timbre }
            if (o.note >= 0) { steps.fill(0); on = true; fresh = true; now[ENVELOPE] = envelope; now[PANNING] = panning; now[TIMBRE] = timbre }
            // Pitch.
            var set = false
            if (o.note >= 0) { if (move == UP) moves(0); note = o.note }
            when (o.move) {
                CHORD -> if (o.by == 0) { if (move == CHORD) pitch = chord[0]; moves(0) } else { moves(CHORD); n1 = o.by shr 4; n2 = o.by and 15; set = true }
                RISE, FALL -> if (o.by == 0) moves(0) else { moves(RISE); amount = o.by; target = if (o.move == RISE) top else 0 }
                UP, DOWN -> { moves(UP); amount = 1 + 2 * (o.by and 15); note = if (o.move == UP) minOf(note + (o.by shr 4), last) else maxOf(note - (o.by shr 4), 0); target = pitchOf(note) }
                GLIDE -> if (o.by == 0) moves(0) else { if (move != GLIDE) { moves(GLIDE); target = pitch }; amount = o.by }
            }
            if (o.vibrato >= 0) { vExtent = o.vibrato and 15; if (vExtent == 0) { vValue = 0; vPeriod = 0 } else { vPeriod = o.vibrato shr 4; vValue = if (vValue < 0) -vExtent else vExtent } }
            if (o.vibratoDelay >= 0) vDelay = o.vibratoDelay
            if (o.tune >= 0) tune = o.tune - 0x80
            if (o.note >= 0) { if (move == CHORD) set = true else if (move == GLIDE) target = pitchOf(note) else pitch = pitchOf(note)
                if (vExtent != 0) { vWait = vDelay; vCount = vPeriod; vValue = -vExtent }; bend = 0 }
            if (set) { chord[0] = pitchOf(note); chord[1] = pitchOf(note + n1); chord[2] = pitchOf(note + n2) }
            cut = o.cut + 1
        }
        /** The next step of each of its instrument's sequences; -1: none left. */
        private fun step(kind: Int): Int { val s = instrument?.sequences?.get(kind) ?: return -1; val at = steps[kind]; if (at >= s.steps.size) return -1
            steps[kind] = if (at + 1 < s.steps.size) at + 1 else s.loop?.takeIf { it < s.steps.size } ?: (at + 1); return s.steps[at] }
        private fun slide(): Boolean { if (pitch == target) return true
            if (pitch > target) { if (pitch > amount) pitch -= amount else { pitch = target; return true } } else { pitch += amount; if (pitch >= target) { pitch = target; return true } }
            return false }
        /** What it does this tick: [OFF], [HOLD], [START] or [CUT_OFF]. */
        fun tick(): Int { if (!on) return OFF
            val does = if (fresh) START else HOLD; fresh = false
            if (cut > 0 && --cut == 0) { on = false; return CUT_OFF }
            val arp = step(0); val pan = step(1); val bent = step(2); val color = step(3); val env = step(4)
            var shake = 0; if (vExtent != 0) { if (vWait > 0) vWait-- else if (vCount == 0) { vValue = -vValue; vCount = vPeriod; shake = vValue } else vCount-- }
            if (bent >= 0) bend += bent.toByte()
            if (arp >= 0) pitch = pitchOf((note + arp.toByte()).coerceIn(0, last)) else when (move) { CHORD -> { pitch = chord[beat]; beat = (beat + 1) % 3 }; RISE, GLIDE -> slide(); UP -> if (slide()) moves(0) }
            now[PITCH] = (pitch + tune + bend + shake).coerceIn(0, top)
            if (pan >= 0) now[PANNING] = minOf(pan, 3); if (color >= 0) now[TIMBRE] = minOf(color, 3); if (env >= 0) now[ENVELOPE] = env
            return does }
    }
    private val tracks = List(4) { Track(it) }
    /** For the tests: pitch, envelope, timbre and panning as last written, the same as set for the notes to come, the note, and where it is. */
    internal fun state(c: Int) = tracks[c].was.toList()
    internal fun kept(c: Int) = tracks[c].let { listOf(it.envelope, it.timbre, it.panning) }
    internal fun note(c: Int) = tracks[c].note
    internal val at get() = pattern to row
    internal val speed get() = period
    private var pattern = 0; private var row = 0; private var period = part.speed; private var counter = 0; private var jump = -1; private var skip = -1; private var next = false; private var pan = 0
    override var done = false; private set

    /** Where the row is that the next tick begins, and whether a pattern begins there; null when it begins none. */
    private fun coming(): Triple<Int, Int, Boolean>? { if (done || counter >= 16) return null
        fun after(at: Int) = Triple((pattern + 1) % part.order.size, minOf(at, part.rows - 1), true)
        return when { skip >= 0 -> after(skip); jump >= 0 -> Triple(minOf(jump, part.order.size - 1), 0, true); !next -> Triple(pattern, row, false); row + 1 >= part.rows -> after(0); else -> Triple(pattern, row + 1, false) } }
    override val begins get() = if (!begun) 0 else coming()?.takeIf { it.third }?.let { it.first shl 8 or it.second }
    private var begun = false
    override fun start() { chip(0x26, 0); chip(0x26, 0x80); chip(0x24, 0x77) }

    override fun tick() { if (done) return
        coming()?.let { (p, r, _) -> pattern = p; row = r; jump = -1; skip = -1; begun = true
            for (t in tracks) part.row(p, r, t.c)?.let { t.op = Op(it, t.last); t.wait = t.op!!.delay + 1 } }
        var speed = -1; val now = tracks.filter { t -> t.wait > 0 && --t.wait == 0 }
        var to = -1; var past = -1
        for (t in now) { val o = t.op!!; if (o.jump >= 0) { to = o.jump; past = -1 }; if (o.skip >= 0) { past = o.skip; to = -1 }; if (o.speed >= 0) speed = o.speed; if (o.halt) done = true }
        if (done) { quiet(); return }
        if (speed >= 0 && speed != period) { period = speed; counter = minOf(counter, period - 16) }
        if (to >= 0 || past >= 0) { jump = to; skip = past }
        counter += 16; val over = counter >= period; if (over) counter -= period; next = over && jump < 0 && skip < 0
        var volume = -1; var sweep = -1
        for (t in now) { val o = t.op!!; t.begin(o); if (o.volume >= 0) volume = o.volume; if (o.sweep >= 0) sweep = o.sweep }
        val does = tracks.map { it.tick() }; var side = pan
        if (sweep >= 0) chip(0x10, sweep and 0x7F)
        for (t in tracks) { val c = t.c; val x = does[c]; if (x == OFF) { if (c == 0 && sweep >= 0) chip(0x10, 0); continue }
            if (x == CUT_OFF) side = side and (0x11 shl c).inv() else { val again = x == START || c == 0 && sweep >= 0; val s = t.now; val w = t.was; val reg = 0x10 + 5 * c
                fun new(k: Int) = s[k] != w[k]
                if (again || new(PANNING)) side = side and (0x11 shl c).inv() or (SIDES[s[PANNING]] shl c)
                var go = false; val pitched = new(PITCH) || c == 0 && sweep >= 0
                if (c == 2) { if (new(ENVELOPE)) song.waves[s[ENVELOPE]]?.let { wave -> chip(0x1A, 0); wave.forEachIndexed { i, v -> chip(0x30 + i, v) }; chip(0x1A, 0x80); go = true } }
                else if (again || new(ENVELOPE)) { chip(reg + 2, s[ENVELOPE]); go = true }
                if (c == 3) { if (new(TIMBRE) || pitched) chip(0x22, noise(s[PITCH]) or if (s[TIMBRE] > 0) 8 else 0); if (go) chip(0x23, 0x80) }
                else { if (new(TIMBRE)) chip(if (c == 2) 0x1C else reg + 1, if (c == 2) LEVELS[s[TIMBRE]] else s[TIMBRE] shl 6)
                    if (pitched) chip(reg + 3, s[PITCH] and 255)
                    if (go || pitched) chip(reg + 4, (if (go) 0x80 else 0) or (s[PITCH] shr 8)) }
                s.copyInto(w) }
            if (c == 0 && sweep >= 0) chip(0x10, 0) }
        if (volume >= 0) chip(0x24, volume)
        sides(side)
    }
    private fun sides(v: Int) { if (v != pan) { pan = v; chip(0x25, v) } }
    /** It stopped: no channel goes on. */
    private fun quiet() { for (c in 0..3) for (k in 0..4) chip(0x10 + 5 * c + k, 0); sides(0) }

    companion object {
        private const val CUT = 84
        private const val PITCH = 0; private const val ENVELOPE = 1; private const val TIMBRE = 2; private const val PANNING = 3
        private const val OFF = 0; private const val HOLD = 1; private const val START = 2; private const val CUT_OFF = 3
        private const val CHORD = 13; private const val RISE = 14; private const val FALL = 15; private const val GLIDE = 16; private const val UP = 20; private const val DOWN = 21
        private val SIDES = intArrayOf(0, 0x10, 0x01, 0x11); private val LEVELS = intArrayOf(0, 0x60, 0x40, 0x20)
        /** C-2 to B-8, then the noises C-2 to B-6. */
        internal val TONES = intArrayOf(0x02C, 0x09D, 0x107, 0x16B, 0x1C9, 0x223, 0x277, 0x2C7, 0x312, 0x358, 0x39B, 0x3DA, 0x416, 0x44E, 0x483, 0x4B5, 0x4E5, 0x511, 0x53B, 0x563, 0x589, 0x5AC, 0x5CE, 0x5ED,
            0x60B, 0x627, 0x642, 0x65B, 0x672, 0x689, 0x69E, 0x6B2, 0x6C4, 0x6D6, 0x6E7, 0x6F7, 0x706, 0x714, 0x721, 0x72D, 0x739, 0x744, 0x74F, 0x759, 0x762, 0x76B, 0x773, 0x77B,
            0x783, 0x78A, 0x790, 0x797, 0x79D, 0x7A2, 0x7A7, 0x7AC, 0x7B1, 0x7B6, 0x7BA, 0x7BE, 0x7C1, 0x7C5, 0x7C8, 0x7CB, 0x7CE, 0x7D1, 0x7D4, 0x7D6, 0x7D9, 0x7DB, 0x7DD, 0x7DF,
            0x7E1, 0x7E2, 0x7E4, 0x7E6, 0x7E7, 0x7E9, 0x7EA, 0x7EB, 0x7EC, 0x7ED, 0x7EE, 0x7EF)
        /** From low to high, four to a step of its clock. */
        internal fun noise(n: Int): Int = if (n >= 56) 59 - n else (13 - n / 4 shl 4) or (7 - n % 4)
    }
}
