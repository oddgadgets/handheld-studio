package dev.oddgadgets.handheldstudio

/**
 * Song [number] of a Furnace module (.fur) that's for one Game Boy and nothing else; others are left alone. Furnace is tildearrow's and contributors'
 * (GPL-2.0 or later): the file is read as their `fur.cpp`, `song.cpp` and `instrument.cpp` do, every version of it, and played by [FurPlayer].
 */
class FurSong private constructor(/** Unpacked: Furnace opens those too. */ private val data: ByteArray, private val module: Module, val number: Int) : Tune {
    /** One value a step, or for [open]'s other kinds what an envelope or a wave is made from. [loop], [release]: a step, or past the end for none. */
    class Macro(val steps: IntArray = IntArray(256), var size: Int = 0, var loop: Int = 255, var release: Int = 255, var mode: Int = 0, var open: Int = 0, var delay: Int = 0, var speed: Int = 1)
    class Instrument { val macros = HashMap<Int, Macro>(); fun macro(n: Int) = macros.getOrPut(n) { Macro() }
        var volume = 15; var up = false; var fade = 2; var length = 255; var endless = true; var soft = false; var always = false
        /** What the chip is told by itself: a command and its value. */
        var steps: List<Pair<Int, Int>> = emptyList(); var synth: Synth? = null }
    class Synth(val first: Int, val second: Int, val rate: Int, val effect: Int, val whole: Boolean, val speed: Int, val a: Int, val b: Int)
    class Wave(val steps: IntArray, val top: Int)
    /** [order]: by channel, a pattern for each place; [patterns]: by channel * 256 + number, [WIDTH] numbers a row, -1 for nothing. */
    class Part(val name: String, val hz: Double, val arp: Int, val beat: Int, val rows: Int, val order: List<IntArray>, val columns: IntArray, val tempo: Int, val per: Int, val speeds: IntArray, val patterns: HashMap<Int, IntArray> = HashMap()) {
        /** Whether a row changes how often it ticks. */
        val shifts by lazy { patterns.values.any { p -> p.indices.any { it % WIDTH >= FX && (it % WIDTH - FX) % 2 == 0 && (p[it] in 0xC0..0xC3 || p[it] == 0xF0) } } } }
    class Module(val name: String, val by: String, val tuning: Double, val flags: Map<String, Int>, val chip: Map<String, String>, val instruments: List<Instrument>, val waves: List<Wave>, val grooves: List<IntArray>, val parts: List<Part>,
                 /** Where the block with its name is, where the name in it, and where both end. */ val info: Int, val nameAt: Int, val nameEnd: Int, val infoEnd: Int)

    internal val part get() = module.parts[number - 1]; internal val song get() = module
    override val program get() = PROGRAM
    override val hums get() = false
    override val scores get() = Score.entries
    override val title get() = tuneText(module.name.toByteArray()) ?: module.parts.singleOrNull()?.let { tuneText(it.name.toByteArray()) } ?: ""
    override val by get() = tuneText(module.by.toByteArray())
    override val album get() = title.takeIf { module.parts.size > 1 && it.isNotEmpty() }
    override val own get() = tuneText(part.name.toByteArray())?.takeIf { module.parts.size > 1 }
    override val name get() = if (module.parts.size > 1) own ?: "$title $number" else title
    override val fileName get() = "${title.ifEmpty { "Song" }}.$ENDING"
    override fun bytes() = data
    override fun same(file: ByteArray): Boolean { val d = unpacked(file) ?: return false; val m = runCatching { Reader(d).module() }.getOrNull() ?: return false; return plain(d, m).contentEquals(plain(data, module)) }
    override val key by lazy { tuneKey(plain(data, module), byteArrayOf(number.toByte())) }
    override val all: List<Tune> get() = module.parts.indices.map { FurSong(data, module, it + 1) }
    /** Everything else is found by where it is in the file, so the block with the new name goes at the end, and the header points there. */
    override fun named(name: String): FurSong {
        val m = module; val block = data.copyOfRange(m.info, m.nameAt) + textBytes(name, 200) + 0 + data.copyOfRange(m.nameEnd, m.infoEnd); val front = front(data, m); val d = front + block
        put(d, INFO_AT, front.size); put(d, front.size + 4, block.size - 8); return FurSong(d, Reader(d).module(), number)
    }
    private val round by lazy { ChipDriver.round(hz, driver { _, _ -> }) }
    override val seconds get() = round.first
    /** One that changes its speed itself is called once a sample, and counts. */
    private val hz get() = if (part.shifts) GbRecorder.RATE.toDouble() else part.hz
    private fun driver(chip: (Int, Int) -> Unit): ChipDriver { val p = FurPlayer(this, chip); return if (part.shifts) Clocked(p) else p }
    override fun player(): TunePlayer = part.let { p -> ChipTune.of(this, hz, round, Math.round(p.hz * 60 * p.tempo / p.per / (p.speeds.average().coerceAtLeast(1.0) * p.beat.coerceAtLeast(1))).toInt().coerceIn(20, 999), ticks = p.hz) { driver(it) } }

    private class Clocked(private val p: FurPlayer) : ChipDriver by p {
        private var wait = 0.0; private val due get() = wait < 1
        override val begins get() = if (due) p.begins else null
        override fun tick() { if (due) { p.tick(); wait += GbRecorder.RATE / p.hz }; wait-- }
    }

    companion object {
        const val ENDING = "fur"; const val PROGRAM = "Furnace"
        /** Of a row: its note, instrument and volume, the pitch when that's given as such, then eight effects with their values. */
        const val WIDTH = 20; const val NOTE = 0; const val INSTRUMENT = 1; const val VOLUME = 2; const val RAW = 3; const val FX = 4
        const val PITCHED = 251; const val STRANGE = 252; const val OFF = 253; const val RELEASE = 254; const val MACRO_RELEASE = 255
        private const val INFO_AT = 20; private const val MOST = 0x1000000; private const val GAME_BOY = 4
        private val SIGN = "-Furnace module-".toByteArray()
        private fun put(d: ByteArray, at: Int, v: Int) { for (k in 0..3) d[at + k] = (v shr 8 * k).toByte() }
        private fun signed(d: ByteArray) = d.size > 40 && SIGN.indices.all { d[it] == SIGN[it] }
        private fun unpacked(d: ByteArray): ByteArray? = if (signed(d)) d else if (d.size < 32 || d[0] != 0x78.toByte()) null else runCatching { java.util.zip.InflaterInputStream(d.inputStream()).use { z ->
            val out = java.io.ByteArrayOutputStream(); val part = ByteArray(1 shl 14); while (true) { val n = z.read(part); if (n < 0) break; out.write(part, 0, n); if (out.size() > MOST || out.size() == n && n > 40 && !signed(out.toByteArray())) return null }; out.toByteArray() } }.getOrNull()?.takeIf(::signed)
        /** [d] without a block [named] put at its end. */
        private fun front(d: ByteArray, m: Module) = if (m.info > 32 && m.infoEnd == d.size) d.copyOf(m.info) else d
        private fun plain(d: ByteArray, m: Module) = front(d, m).copyOf().also { put(it, INFO_AT, 0) }
        /** The file [packed] at its first song, called [stem] when it has no name; null when it isn't one, or not one for (only) a Game Boy. */
        fun read(packed: ByteArray, stem: String): FurSong? { val d = unpacked(packed) ?: return null
            val m = runCatching { Reader(d).module() }.getOrNull() ?: return null
            val s = FurSong(d, m, 1); return if (s.title.isEmpty() && stem.isNotEmpty()) s.named(stem) else s }

        /** What a song has of its own to be played as the Furnace that made it did: what they are when nothing is said... */
        private val USUAL = mapOf("linearPitch" to 1, "pitchSlideSpeed" to 4, "loopModality" to 2, "delayBehavior" to 2, "noteOffResetsSlides" to 1, "targetResetsSlides" to 1, "newInsTriggersInPorta" to 1, "arp0Reset" to 1, "gbInsAffectsEnvelope" to 1, "volMacroLinger" to 1)
        /** ...and what they were in versions before the one given. */
        private val BEFORE = listOf(37 to "limitSlides=1,loopModality=0", 45 to "resetMacroOnPorta=1,legacyVolumeSlides=1,compatibleArpeggio=1", 46 to "arpNonPorta=1", 49 to "brokenShortcutSlides=1", 62 to "stopPortaOnNoteOff=1", 66 to "newInsTriggersInPorta=0", 69 to "arp0Reset=0",
            71 to "ignoreJumpAtEnd=1", 72 to "buggyPortaAfterSlide=1,gbInsAffectsEnvelope=0", 99 to "volMacroLinger=0,brokenOutVol=1", 101 to "brokenPortaArp=1", 110 to "delayBehavior=1", 113 to "jumpTreatment=1", 130 to "oldArpStrategy=1", 138 to "brokenPortaLegato=1", 255 to "arpSpeedGlobal=1")
        /** The bytes for them in the old header, and since which version each counts. A dash: not one for a Game Boy. */
        private const val FIRST = "37 limitSlides 37 linearPitch 37 loopModality 43 - 43 waveDutyIsVol 45 resetMacroOnPorta 45 legacyVolumeSlides 45 compatibleArpeggio 45 noteOffResetsSlides 45 targetResetsSlides 47 arpNonPorta 47 - 49 brokenShortcutSlides 50 ignoreDuplicateSlides 62 stopPortaOnNoteOff 62 continuousVibrato 64 - 65 oneTickCut 66 newInsTriggersInPorta 69 arp0Reset"
        private const val SECOND = "70 brokenSpeedSel 71 noSlidesOnFirstTick 71 rowResetsArpPos 71 ignoreJumpAtEnd 72 buggyPortaAfterSlide 72 gbInsAffectsEnvelope 78 - 83 - 83 e1e2AlsoTakePriority 84 - 85 - 86 - 90 - 94 pitchSlideSpeed 97 - 98 - 99 - 99 volMacroLinger 99 brokenOutVol 100 e1e2StopOnSameNote 101 brokenPortaArp 108 - 110 delayBehavior 113 jumpTreatment 115 - 117 - 121 - 130 oldArpStrategy"
        private const val THIRD = "138 brokenPortaLegato 155 - 168 - 183 - 184 resetArpPhaseOnNewNote 188 ceilVolumeScaling 191 - 200 -"

        private class Reader(private val d: ByteArray) {
            private var at = 16; private val version = word()
            private fun byte() = d[at++].toInt() and 255
            private fun word() = byte() or (byte() shl 8)
            private fun short() = word().toShort().toInt()
            private fun int() = word() or (word() shl 16)
            private fun float() = Float.fromBits(int()).toDouble()
            private fun text(): String { val from = at; while (byte() != 0) Unit; return String(d, from, at - 1 - from, Charsets.UTF_8) }
            private fun ints(n: Int): List<Int> { require(n in 0..0x10000); return List(n) { int() } }
            private fun mark(vararg names: String): String { val m = String(d, at, 4, Charsets.ISO_8859_1); require(m in names); at += 4; return m }
            private fun <T> there(p: Int, read: () -> T): T { require(p in 1 until d.size); at = p; return read() }
            private fun settings(s: String) = s.split('\n').filter { '=' in it }.associate { it.substringBefore('=').trim() to it.substringAfter('=').trim() }

            fun module(): Module {
                val flags = HashMap(USUAL); for ((v, all) in BEFORE) if (version < v) for (f in all.split(',')) flags[f.substringBefore('=')] = f.substringAfter('=').toInt()
                fun flags(all: String) = all.split(' ').chunked(2).forEach { (v, f) -> val b = byte(); if (version >= v.toInt()) flags[f] = b }
                word(); val info = int(); var tuning = 440.0; val parts = ArrayList<Part>(); val grooves = ArrayList<IntArray>(); var chip = emptyMap<String, String>()
                var instruments = emptyList<Int>(); var waves = emptyList<Int>(); var patterns = emptyList<Int>(); var songs = emptyList<Int>(); var chipAt = 0; val name: String; val by: String; val nameAt: Int; val nameEnd: Int; val end: Int
                at = info; mark(if (version >= 240) "INF2" else "INFO"); val size = int()
                if (version >= 240) {
                    nameAt = at; name = text(); nameEnd = at; by = text(); repeat(6) { text() }; tuning = float(); byte(); float(); require(word() == 4 && word() == 1 && word() == GAME_BOY && word() == 4); at += 12
                    ints(int()); byte(); var settings = 0; var own = emptyList<Int>()
                    while (true) { val kind = byte(); if (kind == 0) break; val l = ints(int()); when (kind) { 1 -> songs = l; 2 -> chipAt = l.firstOrNull() ?: 0; 4 -> instruments = l; 5 -> waves = l; 7 -> patterns = l; 8 -> settings = l.single(); 10 -> own = l } }
                    end = at
                    if (settings != 0) there(settings) { mark("CFLG"); int(); for ((k, v) in settings(text())) number(v)?.let { flags[k] = it } }
                    for (p in own) if (p != 0) there(p) { mark("GROV"); int(); grooves += speeds(byte()) { word() } }
                } else {
                    val base = byte() + 1; var speeds = intArrayOf(byte(), byte()); val arp = byte(); val hz = float(); val rows = word(); val length = word(); require(rows in 1..256 && length in 1..256); val beat = byte(); byte()
                    val made = word(); val drawn = word(); val samples = word(); val count = int(); require(made <= 256); val chips = List(32) { byte() }; require(chips[0] == GAME_BOY && chips.drop(1).all { it == 0 }); at += 64; chipAt = ints(32)[0]
                    nameAt = at; name = text(); nameEnd = at; by = text(); float().let { if (version >= 33) tuning = it }
                    flags(FIRST); instruments = ints(made); waves = ints(drawn); ints(samples); patterns = ints(count)
                    val order = order(length); val columns = columns(); if (version >= 39) { at += 8; repeat(9) { text() } }; if (version >= 59) float()
                    if (version >= 70) flags(SECOND)
                    var tempo = 1; var per = 1; var first = ""
                    if (version >= 96) { tempo = short().coerceAtLeast(1); per = short().coerceAtLeast(1) } else if (version >= 70) int()
                    if (version >= 95) { first = text(); text(); val n = byte(); at += 3; songs = ints(n) }
                    if (version >= 103) repeat(6) { text() }
                    if (version >= 135) { at += 12; ints(int()) }; if (version >= 136) byte()
                    if (version >= 138) flags(THIRD)
                    if (version >= 139) { speeds = speeds(byte()) { byte() }; repeat(byte()) { grooves += speeds(byte()) { byte() } } }
                    if (version >= 156) ints(3); end = at
                    if (version < 119) { chip = mapOf("noAntiClick" to "${chipAt and 8 != 0}"); chipAt = 0 }
                    parts += Part(first, rate(hz), if (version < 255) 1 else arp, beat, rows, order, columns, tempo, per, IntArray(speeds.size) { speeds[it] * base })
                }
                // Old versions meant two kinds of straight pitch; Furnace plays both as one now.
                if (flags.getValue("linearPitch") > 1) flags["linearPitch"] = 1
                if (chipAt != 0) there(chipAt) { mark("FLAG"); int(); chip = settings(text()) }
                for (p in songs) parts += there(p) { part() }
                require(parts.isNotEmpty())
                val ins = instruments.map { p -> there(p) { instrument() } }; val drawn = waves.map { p -> there(p) { wave() } }
                for (p in patterns) there(p) { pattern(parts) }
                return Module(name, by, tuning, flags, chip, ins, drawn, grooves, parts, info, nameAt, nameEnd, if (size > 0 && info + 8L + size in end.toLong()..d.size.toLong()) info + 8 + size else end)
            }
            private fun number(v: String) = when (v) { "true" -> 1; "false" -> 0; else -> v.toIntOrNull() }
            private fun rate(hz: Double) = if (hz.isNaN()) 60.0 else hz.coerceIn(1.0, 1000.0)
            /** Always sixteen of them, [n] used. */
            private fun speeds(n: Int, read: () -> Int): IntArray = IntArray(16) { read() }.copyOf(n.coerceIn(1, 16))
            private fun order(n: Int) = List(4) { IntArray(n) { byte() } }
            private fun columns() = IntArray(4) { byte().also { n -> require(n in 1..8) } }
            private fun part(): Part {
                val new = mark(if (version >= 240) "SNG2" else "SONG") == "SNG2"; int(); var base = 1; var speeds = IntArray(0); val hz: Double; val arp: Int
                if (new) { hz = float(); arp = byte(); byte() } else { base = byte() + 1; speeds = intArrayOf(byte(), byte()); arp = byte(); hz = float() }
                val rows = word(); val length = word(); require(rows in 1..256 && length in 1..256); val beat = byte(); byte(); var tempo = short().coerceAtLeast(1); var per = short().coerceAtLeast(1); if (version < 96) { tempo = 1; per = 1 }
                if (new) speeds = speeds(byte()) { word() }
                val name = text(); text(); val order = order(length); val columns = columns()
                if (!new && version >= 139) { at += 8; repeat(8) { text() }; speeds = speeds(byte()) { byte() } }
                return Part(name, rate(hz), if (version < 255) 1 else arp, beat, rows, order, columns, tempo, per, IntArray(speeds.size) { speeds[it] * base })
            }
            private fun wave(): Wave { mark("WAVE"); int(); text(); val n = int(); int(); val top = int().coerceAtMost(255); require(n in 0..256); return Wave(IntArray(n) { int() }, top) }
            private fun pattern(parts: List<Part>) {
                val new = mark("PATN", "PATR") == "PATN"; int(); val song: Int; val c: Int; val n: Int
                if (new) { song = byte(); c = byte(); n = word() } else { c = word(); n = word(); song = word().let { if (version >= 95) it else 0 }; word() }
                require(c < 4 && n < 256); val part = parts[song]; val rows = part.rows; val p = IntArray(rows * WIDTH) { -1 }; if (new) text()
                var j = 0
                while (j < rows) { val o = j * WIDTH
                    if (new) { val m = byte(); if (m == 255) break; if (m and 128 != 0) { j += (m and 127) + 2; continue }
                        var fx = 0; if (m and 32 != 0) fx = byte(); if (m and 64 != 0) fx = fx or (byte() shl 8); if (m and 8 != 0) fx = fx or 1; if (m and 16 != 0) fx = fx or 2
                        if (m and 1 != 0) when (val note = byte()) { 180 -> p[o] = OFF; 181 -> p[o] = RELEASE; 182 -> p[o] = MACRO_RELEASE; 183 -> { p[o] = PITCHED; p[o + RAW] = int() }; in 0..179 -> p[o] = note }
                        if (m and 2 != 0) p[o + INSTRUMENT] = byte(); if (m and 4 != 0) p[o + VOLUME] = byte()
                        for (k in 0..15) if (fx and (1 shl k) != 0) p[o + FX + k] = byte()
                    } else { var note = short(); var octave = short(); if (note == 0 && octave != 0) { note = 12; octave-- }
                        p[o] = when { note == 100 -> OFF; note == 101 -> RELEASE; note == 102 -> MACRO_RELEASE; note == 0 -> -1; else -> (note + octave.toByte() * 12 + 60).let { if (it in 0..179) it else STRANGE } }
                        p[o + INSTRUMENT] = short(); p[o + VOLUME] = short(); for (k in 0 until part.columns[c]) { p[o + FX + 2 * k] = short(); p[o + FX + 2 * k + 1] = short() } }
                    j++ }
                part.patterns[c shl 8 or n] = p
            }

            private fun instrument(): Instrument { val new = mark("INS2", "INST") == "INS2"; val size = int(); val i = Instrument(); if (new) new(i, at + size) else old(i)
                if (version < 245) for (m in i.macros.values) straighten(m)
                return i }
            private fun new(i: Instrument, end: Int) { at += 4
                while (at < end) { val what = String(d, at, 2, Charsets.ISO_8859_1); at += 2; if (what == "EN") break; val n = word(); val next = at + n
                    when (what) {
                        "MA" -> { val head = word(); while (head > 0 && at < next) { val from = at; val code = byte(); if (code == 255) break; val m = i.macro(code); m.size = byte(); m.loop = byte(); m.release = byte(); m.mode = byte(); val kind = byte(); m.open = kind and 15; m.delay = byte(); m.speed = byte(); at = from + head
                            for (k in 0 until m.size) m.steps[k] = when (kind shr 6) { 0 -> byte(); 1 -> byte().toByte().toInt(); 2 -> short(); else -> int() } } }
                        "GB" -> { val e = byte(); i.fade = e shr 5; i.up = e and 16 != 0; i.volume = e and 15; i.length = byte(); val f = byte(); if (version >= 259) i.endless = f and 8 != 0 else endless(i); i.always = f and 2 != 0; i.soft = f and 1 != 0; i.steps = steps() }
                        "WS" -> i.synth = synth() }
                    at = next } }
            private fun endless(i: Instrument) { i.endless = i.length >= 64; if (i.endless) i.length = 255 }
            private fun steps() = List(byte()) { byte() to word() }
            private fun synth(): Synth? { val a = int(); val b = int(); val rate = byte(); val effect = byte(); val on = byte() != 0; val whole = byte() != 0; val s = Synth(a, b, rate, effect, whole, byte(), byte(), byte()); at += 2; return s.takeIf { on } }
            /** One part after the other, all of them, whatever it's for: most is skipped. */
            private fun old(i: Instrument) {
                at += 4; text(); at += 8 + 4 * 32; i.volume = byte(); i.up = byte() != 0; i.fade = byte(); i.length = byte(); endless(i); at += 24 + 16
                val some = version >= 17; val a = (if (some) 0..7 else 0..3).toList(); val b = (8..11).toList(); val c = listOf(12, 13, 14, 15, 16, 17, 18, 19); fun m(n: Int) = i.macro(n)
                fun sizes(l: List<Int>) = l.forEach { m(it).size = int() and 255 }
                fun loops(l: List<Int>) = l.forEach { m(it).loop = int() and 255 }
                fun releases(l: List<Int>) = l.forEach { m(it).release = int() and 255 }
                fun opens(l: List<Int>) = l.forEach { m(it).open = byte() }
                fun values(l: List<Int>) = l.forEach { n -> for (k in 0 until m(n).size) m(n).steps[k] = int() }
                sizes(a); loops(a); m(1).mode = byte(); at += 3; values(a); if (version < 31 && m(1).mode == 0) for (k in 0 until m(1).size) m(1).steps[k] -= 12
                if (version >= 29) { sizes(b); loops(b); opens(a + b); values(b); val n = List(4) { val l = List(12) { int() and 255 }; at += 60; l.sum() }; at += n.sum() }
                if (version >= 44) { releases(a + b); at += 4 * 48 }
                if (version >= 61) { val n = List(4) { val l = List(8) { int() and 255 }; at += 72; l.sum() }; at += n.sum() }
                if (version >= 63) at += 8
                if (version >= 67 && byte() != 0) at += 720
                if (version >= 73) at += 8
                if (version >= 76) { sizes(c); loops(c); releases(c); opens(c); values(c); at += 44 }
                if (version >= 77) at += 2
                if (version >= 79) i.synth = synth()
                if (version >= 84) (listOf(0) + (2..19)).forEach { m(it).mode = byte() }
                if (version >= 89) at++
                if (version >= 93) at += 32
                if (version >= 104) at += 2
                if (version >= 105) i.steps = steps()
                if (version >= 106) { i.soft = byte() != 0; i.always = byte() != 0 }
                if (version >= 107) at += 13
                if (version >= 109) at += 7
                if (version >= 111) { (0..19).forEach { m(it).speed = byte() }; (0..19).forEach { m(it).delay = byte() } }
                if (version < 112) m(1).let { r -> if (r.mode != 0) { r.mode = 0; for (k in 0 until r.size) r.steps[k] = r.steps[k] xor FIXED; if ((r.loop >= r.size || r.release in r.loop + 1 until r.size) && r.size < 255) r.steps[r.size++] = 0 } }
            }
            /** Envelopes and waves were counted otherwise once. */
            private fun straighten(m: Macro) { val v = m.steps; if (m.open and 6 == 0) return
                if (v[0] >= v[1]) v[0] = v[1] + (255 + (v[0] - v[1]) * 255 shr 8)
                val range = Math.abs(v[1] - v[0])
                if (m.open and 2 != 0) { for (k in intArrayOf(2, 4, 7, 8)) v[k] = v[k] * (range shl 8) / 255; v[5] = v[0] + (v[1] - v[0]) * v[5] / 255 }
                else when (v[12] and 3) { 0 -> v[11] = range * v[11] shr 1; 1 -> v[11] = range * v[11] shr 2; 2 -> v[11] = v[11] shl 6 } }
        }
        /** In a step of the arpeggio: a note as such, not so many up. */
        internal const val FIXED = 0x40000000
    }
}
