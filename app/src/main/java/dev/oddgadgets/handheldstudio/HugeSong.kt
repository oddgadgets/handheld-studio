package dev.oddgadgets.handheldstudio

/**
 * A hUGETracker song (.uge, also what GB Studio plays), all versions of the file (1 to 6). hUGETracker and hUGEDriver are SuperDisk's,
 * in the public domain: the file is read as `song.pas` does, older ones brought up to date the same way, and played by [HugePlayer].
 */
class HugeSong(override val name: String, override val by: String?, val comment: String, /** By channel kind: square, wave, noise; 15 each, the first is number 1. */ val instruments: List<List<Instrument>>,
               /** 16 of 32 steps, 0 to 15. */ val waves: List<IntArray>, val ticks: Int, /** What the timer counts from, when it sets the tempo; else the screen does. */ val timer: Int?,
               /** By number: 64 [cell]s. */ val patterns: Map<Int, IntArray>, /** For each channel. */ val orders: List<IntArray>) : Tune {
    /** [table]: its subpattern, 32 rows, when that's on; a cell's instrument is then the row to jump to. */
    data class Instrument(val name: String = "", val length: Int = 0, val timed: Boolean = false, val volume: Int = 15, val up: Boolean = false, val fade: Int = 0, val sweepTime: Int = 0, val sweepDown: Boolean = true,
                          val sweepShift: Int = 0, val duty: Int = 2, val level: Int = 1, val wave: Int = 0, val short: Boolean = false, val table: IntArray? = null) {
        val envelope get() = (volume and 15 shl 4) or (if (up) 8 else 0) or (fade and 7)
        val sweep get() = (sweepTime and 7 shl 4) or (if (sweepDown) 8 else 0) or (sweepShift and 7)
        val start get() = 0x80 or if (timed) 0x40 else 0
    }
    override val program get() = PROGRAM
    override val hums get() = false
    override val fileName get() = "${name.ifBlank { "Song" }}.$ENDING"
    override fun bytes() = file
    private val file by lazy { write() }
    override fun named(name: String) = HugeSong(tuneText(textBytes(name, 255)) ?: "", by, comment, instruments, waves, ticks, timer, patterns, orders)
    override val key by lazy { tuneKey(HugeSong("", by, comment, instruments, waves, ticks, timer, patterns, orders).write()) }
    override fun same(file: ByteArray) = read(file, "")?.key == key
    /** How often a second its player runs. */
    val hz get() = timer?.let { 4096.0 / (256 - it) } ?: ChipSource.SCREEN
    val count get() = orders.maxOf { it.size }
    override val seconds by lazy { val p = HugePlayer(this) { _, _ -> }; val seen = HashSet<Int>(); var n = 0; while (n < hz * 1800) { if (p.top && !seen.add(p.at)) break; p.tick(); n++ }; n / hz }
    override fun player(): TunePlayer = ChipTune(GbRecorder({ apart, _ -> lateinit var chip: GbApu; val p = HugePlayer(this) { r, v -> chip.write(r, v) }; ChipSource(hz) { p.tick() }.also { chip = it.apu; chip.apart = apart; p.start() } }, once = seconds), this, hz) { Math.round(hz * 15 / (ticks and 255).let { if (it == 0) 256 else it }).toInt().coerceIn(20, 999) }

    private fun write(): ByteArray { val o = java.io.ByteArrayOutputStream()
        fun byte(v: Int) = o.write(v)
        fun int(v: Int) { for (k in 0..3) o.write(v shr 8 * k) }
        fun text(s: String) { val b = textBytes(s, 255); byte(b.size); o.write(b.copyOf(255)) }
        fun row(c: Int) { int(c.note); int(c.instrument); int(0); int(c.effect); byte(c.param) }
        int(6); text(name); text(by ?: ""); text(comment)
        for ((kind, bank) in instruments.withIndex()) for (i in bank) { int(kind); text(i.name); int(i.length); byte(if (i.timed) 1 else 0); byte(i.volume); int(if (i.up) 0 else 1); byte(i.fade); int(i.sweepTime); int(if (i.sweepDown) 1 else 0); int(i.sweepShift); byte(i.duty)
            int(i.level); int(i.wave); int(if (i.short) 1 else 0); byte(if (i.table != null) 1 else 0); for (r in 0 until ROWS) (i.table?.getOrNull(r) ?: NOTHING).let { int(it.note); int(0); int(it.instrument); int(it.effect); byte(it.param) } }
        for (w in waves) w.forEach(::byte)
        int(ticks); byte(if (timer != null) 1 else 0); int(timer ?: 0)
        int(patterns.size); for ((n, p) in patterns) { int(n); p.forEach(::row) }
        // One more than there are: a mistake in the format that stayed.
        for (x in orders) { int(x.size + 1); x.forEach(::int); int(0) }
        repeat(16) { int(0) }
        return o.toByteArray() }

    companion object {
        const val ENDING = "uge"; const val PROGRAM = "hUGETracker"
        const val ROWS = 64; const val TABLE = 32; const val NO_NOTE = 90; const val LAST = 72
        fun cell(note: Int = NO_NOTE, instrument: Int = 0, effect: Int = 0, param: Int = 0) = (note and 255) or (instrument and 255 shl 8) or (effect and 15 shl 16) or (param and 255 shl 20)
        val NOTHING = cell()
        val Int.note get() = this and 255
        val Int.instrument get() = this shr 8 and 255
        val Int.effect get() = this shr 16 and 15
        val Int.param get() = this shr 20 and 255

        /** [data] as a song, called [stem] when it has no name; null when it isn't one. */
        fun read(data: ByteArray, stem: String): HugeSong? = if (data.size < 5000 || data[0] !in 1..6 || (1..3).any { data[it].toInt() != 0 }) null else runCatching { Reader(data).song(stem) }.getOrNull()

        private class Reader(private val d: ByteArray) {
            private var at = 0
            private fun byte() = d[at++].toInt() and 255
            private fun int() = byte() or (byte() shl 8) or (byte() shl 16) or (byte() shl 24)
            private fun flag() = byte() != 0
            private fun text(): String { val n = byte(); at += 255; return tuneText(d.copyOfRange(at - 255, at - 255 + n)) ?: "" }
            private fun size(max: Int) = int().also { require(it in 0..max) }
            private val version = int()
            /** With what kind it is. */
            private fun instrument(): Pair<Int, Instrument> { val kind = int(); require(kind in 0..2)
                var i = Instrument(text(), int() and 255, flag(), byte(), int() == 0, byte(), int(), int() == 1, int(), byte(), int(), int())
                if (version < 6) { int(); i = i.copy(short = int() == 1); int(); if (version >= 4) { val m = List(6) { d[at++].toInt() }; if (m.any { it != 0 }) i = i.copy(table = IntArray(TABLE) { r -> if (r in 1..6) cell(m[r - 1] + 36) else NOTHING }) } }
                else { i = i.copy(short = int() == 1); val on = flag(); val rows = IntArray(ROWS) { val n = int(); int(); val jump = int(); cell(n.coerceIn(0, 127), jump.coerceIn(0, TABLE), int(), byte()) }; if (on) i = i.copy(table = rows.copyOf(TABLE)) }
                return kind to i }
            private fun row(): Int { val n = int(); val i = int(); if (version >= 6) int(); return cell(if (n in 0 until LAST) n else NO_NOTE, if (i in 0..15) i else 0, int(), byte()) }

            fun song(stem: String): HugeSong {
                val name = text(); val by = text(); val comment = text()
                val made = List(if (version < 3) 15 else 45) { instrument() }
                // The first versions had 15 for all channels together.
                val banks = List(3) { kind -> List(15) { n -> if (version >= 3) made[kind * 15 + n].second else made[n].takeIf { it.first == kind }?.second ?: Instrument(wave = n) } }
                val waves = List(16) { IntArray(32) { byte() and 15 }.also { if (version < 3) at++ } }
                val ticks = int(); val timer = if (version >= 6) flag().let { on -> int().takeIf { on }?.and(255) } else null
                var patterns = List(size(4096)) { n -> (if (version >= 5) int() else n) to IntArray(ROWS) { row() } }.toMap()
                val orders = List(4) { IntArray(size(1024)) { int() }.dropLast(1).toIntArray() }
                require(orders.all { it.isNotEmpty() })
                // Noise used to be written with the notes of the other channels.
                if (version < 4) patterns = patterns.mapValues { (n, p) -> if (n !in orders[3]) p else IntArray(ROWS) { r -> p[r].let { c -> if (c.note == NO_NOTE || c.instrument == 0) c else cell(when (val s = 15 - (HugePlayer.period(c.note) shr 7)) { 0, 1, 2 -> 63 - s; else -> 71 - 4 * s }, c.instrument, c.effect, c.param) } } }
                val noise = banks[2].map { i -> if (version >= 6 || i.table == null) i else i.copy(table = i.table.copyOf().also { t -> val hold = ticks.coerceIn(1, 7); t[hold - 1] = cell(t[hold - 1].note, hold) }) }
                return HugeSong(name.ifEmpty { stem }, by.ifEmpty { null }, comment, listOf(banks[0], banks[1], noise), waves, ticks, timer, patterns, orders)
            }
        }
    }
}

/** hUGEDriver, line by line: what it writes to the sound chip ([chip]: register, value) each [tick]. Its oddities are part of the songs, so they're here too. Calls to a song's own code (effect 6) do nothing. */
class HugePlayer(private val song: HugeSong, private val chip: (Int, Int) -> Unit) {
    private class Channel { var period = 0; var target = 0; var note = 0; /** What goes with the high bits: start, and whether its length counts. */ var mask = 0; var table: IntArray? = null; var row = 0 }
    private val channels = List(4) { Channel() }
    /** What was last written; the first volume is what a Game Boy's own start leaves there. */
    private val io = IntArray(0x40).also { it[0x12] = 0xF3 }
    private var perRow = song.ticks and 255; private var counter = 0; private var tick = 0; private var rowBreak = 0; private var nextOrder = 0; private var row = 0; private var order = 0; private var wave = -1; private var step = 0
    /** At the start of a row, and which that is (with the tempo). */
    val top get() = tick == 0
    val at get() = (order shl 14) or (row shl 8) or perRow

    private fun out(r: Int, v: Int) { io[r] = v and 255; chip(r, v and 255) }
    fun start() { out(0x26, 0x80); out(0x25, 0xFF); out(0x24, 0x77) }

    fun tick() = with(HugeSong) {
        for ((c, k) in channels.withIndex()) {
            val x = song.orders[c].getOrNull(order)?.let { song.patterns[it] }?.get(row) ?: NOTHING
            if (tick == 0) {
                var plays = x.note < LAST
                if (plays) { k.note = x.note; if (c == 3) k.period = k.period and 0xFF00 or poly(x.note) else if (x.effect != 3) k.period = period(x.note)
                    val i = song.instruments[maxOf(0, c - 1)].getOrNull(x.instrument - 1); if (i == null) k.mask = k.mask and 0x7F else take(c, k, i) }
                if (!effect(c, k, x.effect, x.param, false)) plays = false
                if (plays) play(c, k)
            } else if (x.param != 0) effect(c, k, x.effect, x.param, false)
            k.table?.let { table(c, k, it) }
        }
        time()
    }
    private fun take(c: Int, k: Channel, i: HugeSong.Instrument) { when (c) {
            0 -> { out(0x10, i.sweep); out(0x11, i.duty and 3 shl 6 or (i.length and 63)); out(0x12, i.envelope) }
            1 -> { out(0x16, i.duty and 3 shl 6 or (i.length and 63)); out(0x17, i.envelope) }
            2 -> { out(0x1B, i.length); out(0x1C, i.level and 3 shl 5); if (wave != i.wave) load(i.wave) }
            else -> { out(0x21, i.envelope); out(0x20, i.length and 63); step = if (i.short) 8 else 0; k.period = k.period or step } }
        k.table = i.table; k.row = 0; k.mask = i.start }
    /** All waves after each other. A number over 15 begins somewhere inside one: songs use that. */
    private val waves = IntArray(272).also { b -> song.waves.forEachIndexed { n, w -> for (k in 0 until 16) b[16 * n + k] = w[2 * k] shl 4 or w[2 * k + 1] } }
    private fun load(n: Int) { wave = n; val from = (n shl 4 or (n shr 4)) and 255; val pan = io[0x25]; out(0x25, pan and 0xBB); out(0x1A, 0); for (b in 0 until 16) out(0x30 + b, waves[from + b]); out(0x1A, 0x80); out(0x25, pan) }
    private fun play(c: Int, k: Channel) { val low = k.period; val high = k.mask or (k.period shr 8); when (c) {
            0 -> { out(0x13, low); out(0x14, high) }
            1 -> { out(0x18, low); out(0x19, high) }
            // Started while it's off: starting it mid-read would garble the wave.
            2 -> { val pan = io[0x25]; out(0x25, pan and 0xBB); out(0x1A, 0); out(0x1A, 0xFF); out(0x1D, low); out(0x1E, high); out(0x25, pan) }
            else -> { out(0x22, low); out(0x23, k.mask) } } }
    /** Another pitch, from here on. */
    private fun pitch(c: Int, k: Channel, p: Int, mask: Int = 0) { if (c == 3) { out(0x22, poly(p and 255) or step); out(0x23, mask); return }
        k.period = p and 0xFFFF; val r = 0x13 + 5 * c; out(r, p); out(r + 1, p shr 8 and 255 or mask) }

    private fun table(c: Int, k: Channel, t: IntArray) = with(HugeSong) { val x = t[k.row and 31]; k.row++
        if (x.instrument != 0) k.row = x.instrument - 1 else if (k.row >= TABLE) k.row = 0
        if (x.note != NO_NOTE) { val n = x.note - 36 + k.note; pitch(c, k, if (c == 3) n else period(n), k.mask and 0x7F) }
        effect(c, k, x.effect, x.param, true) }

    /** False when the row's note isn't to be played now. In a [table] what happens once a row happens each time. */
    private fun effect(c: Int, k: Channel, fx: Int, p: Int, table: Boolean): Boolean {
        if (fx == 0 && p == 0) return true
        val first = tick == 0; val now = table || first; val later = table || !first
        when (fx) {
            0 -> pitch(c, k, period(k.note + when ((counter - 1 and 255) % 3) { 0 -> p and 15; 1 -> p shr 4; else -> 0 }))
            1 -> if (later) pitch(c, k, k.period + p)
            2 -> if (later) pitch(c, k, k.period - p)
            3 -> if (table) Unit else if (first) { k.target = period(k.note); return false } else {
                k.period = if (k.target < k.period) maxOf(k.target, k.period - p) else minOf(k.target, k.period + p); val m = k.mask; k.mask = m and 0x7F; pitch(c, k, k.period, m) }
            4 -> if (later) pitch(c, k, period(k.note) + if (counter and (p shr 4) == 0) p and 15 else 0)
            5 -> if (now) out(0x24, p)
            7 -> if (table) Unit else if (first) return false else if (tick == p) play(c, k)
            8 -> if (now) out(0x25, p)
            9 -> if (now) when (c) { 0 -> out(0x11, p); 1 -> out(0x16, p); 2 -> { load(p); play(c, k) }; else -> out(0x22, io[0x22] and 0xF7 or p) }
            0xA -> if (now) { val r = 0x12 + 5 * c; val had = if (c == 2) io[r] or 0x9F else io[r]; out(r, minOf(15, maxOf(0, (had shr 4) - (p and 15)) + (p shr 4)) shl 4); out(r + 2, io[r + 2] or 0xBF); play(c, k) }
            0xB -> if (now) { if (tick or rowBreak == 0) rowBreak = 1; nextOrder = p }
            0xC -> if (now) { val v = p shl 4 and 0xF0 or (p shr 4); when (c) {
                2 -> out(0x1C, if (v >= 0xA0) 0x20 else if (v >= 0x50) 0x40 else if (v == 0) 0 else 0x60)
                3 -> { out(0x21, v); play(c, k) }
                else -> { val r = 0x12 + 5 * c; out(r, io[r] and 15 or v); play(c, k) } } }
            0xD -> if (now) rowBreak = p
            0xE -> if (if (table) first else tick == p) { val r = 0x12 + 5 * c; out(r, 0); if (c != 2) out(r + 2, 0xFF) }
            0xF -> if (now) perRow = p
        }
        return true
    }
    private fun time() { counter = counter + 1 and 255; tick = tick + 1 and 255; if (tick != perRow) return
        tick = 0; var to = 0
        if (rowBreak == 0) { if (row < HugeSong.ROWS - 1) { row++; return } } else { to = rowBreak - 1; rowBreak = 0 }
        if (nextOrder == 0) order++ else { order = nextOrder - 1; nextOrder = 0 }
        if (order >= song.count) order = 0
        row = to and 63 }

    companion object {
        private val PERIODS = intArrayOf(44, 156, 262, 363, 457, 547, 631, 710, 786, 854, 923, 986, 1046, 1102, 1155, 1205, 1253, 1297, 1339, 1379, 1417, 1452, 1486, 1517, 1546, 1575, 1602, 1627, 1650, 1673, 1694, 1714, 1732, 1750, 1767, 1783,
            1798, 1812, 1825, 1837, 1849, 1860, 1871, 1881, 1890, 1899, 1907, 1915, 1923, 1930, 1936, 1943, 1949, 1954, 1959, 1964, 1969, 1974, 1978, 1982, 1985, 1988, 1992, 1995, 1998, 2001, 2004, 2006, 2009, 2011, 2013, 2015)
        /** Past either end of its table there's nothing. */ fun period(note: Int) = PERIODS.getOrElse(note) { 0 }
        /** Noise: how fast, from the note. */
        fun poly(note: Int): Int { val n = 63 - note and 255; val high = (n shr 2) - 1; return if (n < 7) n else (high shl 4 and 255) or (high shr 4) or ((n and 3) + 4) }
    }
}
