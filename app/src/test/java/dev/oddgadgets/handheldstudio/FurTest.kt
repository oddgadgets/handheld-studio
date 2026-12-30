package dev.oddgadgets.handheldstudio

import org.junit.Assert.*
import org.junit.Test

/** Files made here, by Furnace's own description of them (its papers/format.md and newIns.md); what's expected of them worked out from its source, not from running it. */
class FurTest {
    private class Heard(val p: FurPlayer, val ticks: MutableList<List<Pair<Int, Int>>>) { fun last(r: Int, tick: Int) = ticks.take(tick + 1).flatten().last { it.first == r }.second; fun at(tick: Int, r: Int) = ticks[tick].filter { it.first == r }.map { it.second } }
    /** What the chip is told in each of [n] ticks. */
    private fun play(d: ByteArray, n: Int, part: Int = 1): Heard { val s = FurSong.read(d, "x")!!.all[part - 1] as FurSong; var now = ArrayList<Pair<Int, Int>>(); val out = ArrayList<List<Pair<Int, Int>>>(); val p = FurPlayer(s) { r, v -> now.add(r to v) }
        p.start(); now = ArrayList(); repeat(n) { if (!p.done) p.tick(); out += now; now = ArrayList() }; return Heard(p, out) }
    /** The pitch of channel [c] after each tick, as it's written. */
    private fun Heard.pitches(c: Int) = ticks.indices.map { t -> last(0x13 + 5 * c, t) or (last(0x14 + 5 * c, t) and 7 shl 8) }
    private fun period(note: Int) = 2048 - Math.round(131072 / (440 * Math.pow(2.0, (note - 117) / 12.0))).toInt()
    private fun one(vararg rows: Pair<Int, IntArray>, c: Int = 0, length: Int = 16, speeds: List<Int> = listOf(4), ins: List<Ins> = listOf(Ins()), flags: Map<String, Int> = emptyMap(), waves: List<List<Int>> = emptyList(), grooves: List<List<Int>> = emptyList(), version: Int = 228) =
        file(version, songs = listOf(Song("", mapOf(c to listOf(rows.toMap())), rows = length, speeds = speeds)), ins = ins, flags = flags, waves = waves, grooves = grooves)

    @Test fun `it knows a file and who made it`() {
        for (v in listOf(114, 139, 181, 228, 241)) { val d = file(v); val s = TuneFiles.read(d, "stem")!!; assertEquals("$v", "Two parts", s.title); assertEquals("Furnace · 0:01 · 2 songs · Someone", s.about().replace(tr("2 songs"), "2 songs")); assertEquals("Two parts.fur", s.fileName); assertEquals(listOf("Low", "High"), s.all.map { it.name })
            val packed = java.io.ByteArrayOutputStream().also { o -> java.util.zip.DeflaterOutputStream(o).use { it.write(d) } }.toByteArray(); assertTrue(s.same(packed)); assertArrayEquals(d, TuneFiles.kept(packed, "fur", "x")!!.bytes())
            // The name goes in the file itself; once more and it isn't longer than it has to be.
            val n = s.named("Été"); assertEquals("Été", n.title); assertEquals("Someone", n.by); assertTrue(s.same(n.bytes())); assertTrue(n.same(d)); assertEquals(s.key, n.key); assertEquals(n.bytes().size + 1, n.named("Dansen").bytes().size); assertEquals("Été", FurSong.read(n.bytes(), "x")!!.title)
            assertEquals(play(d, 40).ticks, play(n.bytes(), 40).ticks); assertNotEquals(s.all[0].key, s.all[1].key) }
        assertEquals("stem", FurSong.read(file(name = "", songs = listOf(Song("", emptyMap()))), "stem")!!.name)
    }
    @Test fun `only a Game Boy's`() {
        fun with(v: Int = 228, change: (ByteArray) -> Unit) = FurSong.read(file(v).also(change), "x")
        assertNotNull(with { }); assertNull(with { it[0] = 0 }); val chips = 32 + 8 + 20 + 8 + 4 - 12
        assertEquals(4.toByte(), file()[chips]); assertNull("another chip", with { it[chips] = 6 }); assertNull("two of them", with { it[chips + 1] = 4 })
        for (cut in listOf(0, 16, 40, 200, 900)) assertNull("$cut", FurSong.read(file().copyOf(cut), "x"))
        val r = java.util.Random(5); for (v in listOf(114, 228, 241)) repeat(300) { val f = file(v); repeat(4) { f[r.nextInt(f.size)] = r.nextInt().toByte() }; FurSong.read(f, "x")?.let { s -> val p = FurPlayer(s) { _, _ -> }; p.start(); repeat(200) { if (!p.done) p.tick() }; s.named("y") } }
    }
    @Test fun `every version plays the same`() { val a = play(file(228, flags = MARKED), 200).ticks; assertTrue(a.flatten().size > 100); for (v in listOf(114, 122, 139, 173, 213, 241)) assertEquals("$v", a, play(file(v, flags = MARKED), 200).ticks) }

    @Test fun `a note, and what it's written with`() {
        val h = play(one(0 to row(117, 0, 12), 1 to row(FurSong.OFF)), 8)
        // The instrument's own envelope first, then the note at the volume beside it.
        assertEquals(listOf(0x12 to 0xF2, 0x11 to 0x00, 0x12 to 0xC2, 0x13 to (period(117) and 255), 0x14 to (0x80 or (period(117) shr 8))), h.ticks[0].filter { it.first in 0x10..0x14 })
        assertTrue((1..3).all { h.ticks[it].none { w -> w.first in 0x10..0x14 } }); assertEquals(listOf(8), h.at(4, 0x12)); assertEquals(0x80, h.at(4, 0x14).single() and 0x80)
        for (n in listOf(96, 100, 117, 131, 160)) assertEquals("$n", period(n), play(one(0 to row(n, 0)), 1).pitches(0)[0], 1)
        val d = play(one(0 to row(100, 0), 1 to row(FurSong.PITCHED), c = 3), 6); assertEquals(FurPlayer.noise(40), d.at(0, 0x22).single())
        assertEquals(listOf(0, 0xF7, 0xF4, 0xE7, 0x14, 0x07, 0x04, 0x03, 0x01, 0, 0), listOf(0, 1, 4, 5, 60, 61, 64, 65, 67, 68, 200).map(FurPlayer::noise))
    }
    private fun assertEquals(m: String, a: Int, b: Int, off: Int) = assertTrue("$m: $a, $b", Math.abs(a - b) <= off)
    @Test fun `rows, orders and speeds`() {
        fun starts(d: ByteArray, n: Int = 60): List<Pair<Int, Int>> { val p = FurPlayer(FurSong.read(d, "x")!!) { _, _ -> }; p.start(); return (0 until n).mapNotNull { t -> val b = if (p.done) null else p.begins; if (!p.done) p.tick(); b?.let { t to it } } }
        assertEquals(listOf(0 to 0, 2 to 1, 5 to 2, 7 to 3, 10 to 0), starts(one(length = 4, speeds = listOf(2, 3))).take(5))
        assertEquals("a jump", listOf(0 to 0, 4 to 1, 8 to 0), starts(one(1 to row(fx = intArrayOf(0x0B, 0)))).take(3))
        assertEquals("a groove", listOf(0 to 0, 1 to 1, 6 to 2, 7 to 3), starts(one(0 to row(fx = intArrayOf(9, 1)), grooves = listOf(listOf(9), listOf(1, 5)))).take(4))
        assertEquals("half the tempo, at once", listOf(0 to 0, 8 to 1, 16 to 2), starts(one(0 to row(fx = intArrayOf(0xFD, 1, 0xFE, 2)))).take(3))
        assertTrue(play(one(1 to row(fx = intArrayOf(0xFF, 0))), 20).p.done); assertEquals(8 / 60.0, FurSong.read(one(1 to row(fx = intArrayOf(0xFF, 0))), "x")!!.seconds, 0.02)
        // How often it ticks: 30 times a second from the second row on.
        val s = FurSong.read(one(1 to row(fx = intArrayOf(0xC0, 30)), length = 4), "x")!!; assertEquals(4 / 60.0 + 12 / 30.0, s.seconds, 0.001)
        assertEquals(50.0, FurPlayer(FurSong.read(one(0 to row(fx = intArrayOf(0xF0, 125))), "x")!!) { _, _ -> }.also { it.start(); it.tick() }.hz, 0.0)
    }
    @Test fun `effects`() {
        fun on(vararg r: Pair<Int, IntArray>, n: Int = 16, flags: Map<String, Int> = emptyMap()) = play(one(*r, flags = flags), n)
        assertEquals("arpeggio", listOf(117, 121, 124, 117).map(::period), on(0 to row(117, 0, fx = intArrayOf(0, 0x47))).pitches(0).take(4))
        // Up 4 * 8 / 128 of a note each tick, and there after four of them.
        assertEquals("portamento", listOf(117, 118).map(::period), on(0 to row(117, 0), 1 to row(118, fx = intArrayOf(3, 8))).pitches(0).let { p -> assertTrue(p[4] in period(117) + 1 until period(118)); assertTrue(p[4] < p[5]); listOf(p[3], p[7]) })
        assertEquals("a shortcut", period(120), on(0 to row(117, 0, fx = intArrayOf(0xE1, 0xF3))).pitches(0)[15], 1); assertEquals("down", period(115), on(0 to row(117, 0, fx = intArrayOf(0xE2, 0xF2))).pitches(0)[15], 1)
        assertTrue("slides", on(0 to row(117, 0, fx = intArrayOf(1, 4))).pitches(0).zipWithNext().all { (a, b) -> a <= b }); assertTrue(on(0 to row(117, 0, fx = intArrayOf(2, 4))).pitches(0).let { it[15] < it[0] })
        assertEquals("a cut", listOf(8), on(0 to row(117, 0, fx = intArrayOf(0xEC, 2))).at(2, 0x12)); val late = on(0 to row(117, 0, fx = intArrayOf(0xED, 2))); assertTrue(late.ticks[1].none { it.first == 0x14 }); assertEquals(1, late.at(2, 0x14).size)
        assertEquals("again", listOf(0, 2), on(0 to row(117, 0, fx = intArrayOf(0x0C, 2)), n = 8).let { h -> h.ticks.indices.filter { t -> h.at(t, 0x14).any { it and 0x80 != 0 } } })
        assertEquals("sides", 0xFE, on(0 to row(117, 0, fx = intArrayOf(8, 0xF0))).last(0x25, 0)); assertEquals(0xEF, on(0 to row(117, 0, fx = intArrayOf(0x80, 255))).last(0x25, 0))
        assertEquals("duty and sweep", listOf(0xC0, 0x17, 0x1F), on(0 to row(117, 0, fx = intArrayOf(0x12, 3, 0x13, 0x17)), 1 to row(fx = intArrayOf(0x14, 1))).let { h -> listOf(h.last(0x11, 0), h.at(0, 0x10).single(), h.at(4, 0x10).single()) })
        val vib = on(0 to row(117, 0, fx = intArrayOf(4, 0x8F)), n = 9).pitches(0); assertTrue("$vib", vib.maxOf { it } >= period(118) - 1 && vib.minOf { it } <= period(116) + 2); assertEquals("$vib", period(117), vib[7], 1)
        assertEquals("a bend up", period(117) + (period(118) - period(117)) / 2, on(0 to row(117, 0, fx = intArrayOf(0xE5, 0xC0))).pitches(0)[0], 1)
        assertEquals("quietly on", listOf(period(117), period(119)), on(0 to row(117, 0, fx = intArrayOf(0xE8, 0x22))).pitches(0).let { listOf(it[1], it[2]) })
    }
    @Test fun `the volume goes a step at a time, without beginning the note again`() {
        val soft = Ins(soft = true); val h = play(one(0 to row(117, 0, 15), 1 to row(volume = 12), ins = listOf(soft)), 8); assertEquals(listOf(0xF8), h.at(0, 0x12))
        // Four steps up from 15 to 12 of 16: 15 - 12 + 1.
        assertEquals(listOf(0xC8) + List(4) { listOf(9, 0x11, 8) }.flatten(), h.at(4, 0x12)); assertTrue(h.at(4, 0x14).all { it and 0x80 == 0 })
        fun loud(d: ByteArray): List<Double> { val x = FurSong.read(d, "x")!!; val p = ArrayList<Short>(); x.player()!!.record(1, false, false, {}, { false }, null) { p += it.toList() }; return listOf(0.02, 0.09).map { t -> val l = p.drop((t * 88200).toInt()).take(3000); (l.max() - l.min()).toDouble() } }
        loud(one(0 to row(93, 0, 15), 1 to row(volume = 5), length = 8, ins = listOf(soft))).let { (a, b) -> assertEquals("$a $b", 5 / 15.0, b / a, 0.06) }; loud(one(0 to row(93, 0, 5), 1 to row(volume = 15), length = 8, ins = listOf(soft))).let { (a, b) -> assertEquals("$a $b", 3.0, b / a, 0.4) }
        val slide = play(one(0 to row(117, 0, 15, fx = intArrayOf(0x0A, 4)), ins = listOf(soft)), 16)
        // One a tick, from the first on: 14, 13, 12...
        assertEquals((14 downTo 1).toList(), slide.ticks.flatten().filter { it.first == 0x12 && it.second and 15 == 8 && it.second > 8 }.map { it.second shr 4 })
        val wave = play(one(0 to row(117, 0, 15), 1 to row(volume = 7), 2 to row(volume = 3), c = 2, waves = listOf(List(32) { it / 2 })), 12); assertEquals(listOf(0x20, 0x60, 0), listOf(3, 7, 11).map { wave.last(0x1C, it) })
    }
    @Test fun `instruments change each tick`() {
        fun duties(m: Mac, n: Int = 10, vararg more: Pair<Int, IntArray>, version: Int = 228) = play(one(0 to row(117, 0), *more, ins = listOf(Ins(macros = mapOf(2 to m))), version = version), n).let { h -> (0 until n).map { h.last(0x11, it) shr 6 } }
        assertEquals(listOf(1, 2, 3, 2, 3, 2, 3, 2, 3, 2), duties(Mac(listOf(1, 2, 3), loop = 1))); assertEquals(listOf(1, 2, 3, 3, 3), duties(Mac(listOf(1, 2, 3)), 5)); assertEquals("slower, and the first for longer", listOf(1, 1, 1, 1, 2, 2, 3), duties(Mac(listOf(1, 2, 3), speed = 2, delay = 3), 7))
        assertEquals("held until it's let go", listOf(1, 2, 2, 2, 2, 3, 0), duties(Mac(listOf(1, 2, 3, 0), release = 1), 7, 1 to row(FurSong.RELEASE)))
        // An envelope: up 1.5 a tick to 3, held for 2, then down to 1 and there it stays; and as it was counted before version 245.
        for ((v, m) in listOf(246 to listOf(0, 3, 0x180, 2, 0x100, 1, 0, 0, 0x100), 228 to listOf(0, 3, 128, 2, 85, 85, 0, 0, 85))) assertEquals("$v", listOf(1, 3, 3, 3, 3, 2, 1, 1), duties(Mac(m + List(7) { 0 }, kind = 1), 8, version = v))
        for ((v, by) in listOf(246 to 0x8000, 228 to 0x200)) assertEquals("a square, $v", listOf(3, 1, 3, 1), duties(Mac(List(11) { listOf(1, 3).getOrElse(it) { 0 } } + listOf(by, 2, 0, 0, 0), kind = 2), 4, version = v))
        fun arps(m: Mac, flags: Map<String, Int> = emptyMap()) = play(one(0 to row(117, 0), ins = listOf(Ins(macros = mapOf(1 to m))), flags = flags), 4).pitches(0)
        for (f in listOf(emptyMap(), mapOf("oldArpStrategy" to 1))) assertEquals(listOf(117, 129, 114, 100).map(::period), arps(Mac(listOf(0, 12, -3, 0x40000000 or if (f.isEmpty()) 40 else 16)), f))
        val sides = play(one(0 to row(117, 0), ins = listOf(Ins(macros = mapOf(12 to Mac(listOf(1, 2, 3)))))), 3); assertEquals(listOf(0xEF, 0xFE, 0xFF), (0..2).map { sides.last(0x25, it) })
        // The chip told by itself: louder, wait two, a sweep, and round again.
        val hard = play(one(0 to row(117, 0), ins = listOf(Ins(steps = listOf(0 to 0x40A3, 2 to 1, 1 to 0x23, 2 to 0, 4 to 0)))), 5); assertEquals(listOf(0xA3), hard.at(0, 0x12).takeLast(1)); assertEquals(listOf(0x23), hard.at(2, 0x10)); assertEquals(listOf(0xA3), hard.at(3, 0x12))
    }
    @Test fun `waves`() { val saw = List(32) { it / 2 }; val flat = List(32) { 15 }
        fun shapes(h: Heard, t: Int) = h.ticks[t].filter { it.first in 0x30..0x3F }.map { it.second xor 255 }.flatMap { listOf(it shr 4, it and 15) }
        val a = play(one(0 to row(117, 0), 1 to row(fx = intArrayOf(0x10, 1)), c = 2, waves = listOf(saw, flat)), 5); assertEquals(saw, shapes(a, 0)); assertEquals(flat, shapes(a, 4)); assertEquals(listOf(0, 0x80), a.ticks[0].filter { it.first == 0x1A }.map { it.second }.takeLast(2))
        // One fades into the other, all 32 steps a tick, in eight of them.
        val fade = play(one(0 to row(117, 0), c = 2, length = 64, ins = listOf(Ins(synth = listOf(0, 1, 1, 130, 1, 0, 31, 63, 0))), waves = listOf(saw, flat)), 12); assertEquals(saw, shapes(fade, 0)); assertEquals("halfway", saw.map { it + (15 - it) / 2 }, shapes(fade, 4)); assertEquals(flat, shapes(fade, 8)); assertTrue(shapes(fade, 9).isEmpty())
    }
    @Test fun `it goes round`() {
        val d = one(0 to row(117, 0), 4 to row(121, 0), 8 to row(fx = intArrayOf(0x0B, 0)), length = 16); val s = FurSong.read(d, "x")!!; assertEquals(36 / 60.0, s.seconds, 0.001); var len: TunePlayer.Length? = null; s.player()!!.record(60, true, false, {}, { false }, null) { }.also { len = it }; assertTrue(len!!.looped)
        // What it's like the second time: the same, also when everything begins afresh.
        for (how in 0..2) { val h = play(one(0 to row(117, 0, 12), 4 to row(121, 0), 8 to row(fx = intArrayOf(0x0B, 0)), flags = mapOf("loopModality" to how)), 108); assertEquals("$how", h.ticks.subList(37, 72), h.ticks.subList(73, 108)) }
        // Around to further on: everything as it was by then.
        val part = Song("", mapOf(0 to listOf(mapOf(0 to row(117, 0, 9, intArrayOf(0x12, 2))), mapOf(0 to row(119), 3 to row(fx = intArrayOf(0x0B, 1))))), rows = 4, speeds = listOf(3), order = listOf(0, 1)); for (how in 0..2) { val h = play(file(songs = listOf(part), flags = mapOf("loopModality" to how)), 48); assertEquals("$how", period(119), h.pitches(0)[25]); assertEquals(0x80, h.last(0x11, 30) and 0xC0) }
        for (k in Score.entries) assertNotNull(s.player()!!.score(k, 10, true, {}, { false }))
    }
    /** Real ones, when there's a folder of them outside the project. */
    @Test fun `real files`() { val dir = java.io.File(System.getenv("FUR_DIR") ?: "nothing"); org.junit.Assume.assumeTrue(dir.isDirectory)
        for (f in dir.listFiles()!!.filter { it.extension == "fur" }.sorted()) { val s = FurSong.read(f.readBytes(), f.nameWithoutExtension); if (s == null) { println("FUR ${f.name}: not read"); continue }
            for (x in s.all) { val p = ArrayList<Short>(); x.player()!!.record(20, false, false, {}, { false }, null) { p += it.toList() }; println("FUR ${f.name}: ${x.name} | ${x.about()} | peak ${p.max()} | quiet ${p.chunked(8820).count { c -> c.all { it in -40..40 } }} of ${p.size / 8820} | round ${ChipDriver.round((x as FurSong).part.hz, FurPlayer(x) { _, _ -> })}${if (x.part.shifts) ", its own speed" else ""}")
                // It only ends where it says so itself.
                val stops = x.part.patterns.values.any { q -> q.indices.any { it % FurSong.WIDTH >= FurSong.FX && (it % FurSong.WIDTH - FurSong.FX) % 2 == 0 && q[it] == 0xFF } }
                assertEquals(x.name, !stops, ChipDriver.round(x.part.hz, FurPlayer(x) { _, _ -> }).second)
                val uge = x.player()!!.score(Score.UGE, 30, false, {}, { false }); println("FUR   as uge: ${uge?.size} bytes, ${uge?.let { HugeSong.read(it, "x")?.about() }}") }
            assertTrue(s.same(s.named("Other").bytes())) } }

    /** [kind]: 0 for steps, 1 an envelope, 2 a wave. */
    class Mac(val v: List<Int>, val loop: Int = 255, val release: Int = 255, val kind: Int = 0, val speed: Int = 1, val delay: Int = 0)
    class Ins(val macros: Map<Int, Mac> = emptyMap(), val soft: Boolean = false, val steps: List<Pair<Int, Int>> = emptyList(), val synth: List<Int>? = null)
    /** [patterns]: by channel, for each number the rows that have something in them. */
    class Song(val name: String, val patterns: Map<Int, List<Map<Int, IntArray>>>, val rows: Int = 16, val speeds: List<Int> = listOf(4), val order: List<Int> = listOf(0))
    private class Out { val b = java.io.ByteArrayOutputStream(); val size get() = b.size()
        fun b(vararg v: Int) = apply { v.forEach(b::write) }
        fun w(vararg v: Int) = apply { v.forEach { b(it, it shr 8) } }
        fun i(vararg v: Int) = apply { v.forEach { w(it, it shr 16) } }
        fun f(v: Float) = i(v.toRawBits())
        fun s(vararg s: String) = apply { s.forEach { b.write(it.toByteArray()); b(0) } }
        fun raw(d: ByteArray) = apply { b.write(d) } }

    companion object {
        /** So that old versions, which had them otherwise, are told the same as new ones. */
        val MARKED = mapOf("linearPitch" to 1, "pitchSlideSpeed" to 4, "loopModality" to 2, "delayBehavior" to 2, "noteOffResetsSlides" to 1, "targetResetsSlides" to 1, "newInsTriggersInPorta" to 1, "arp0Reset" to 1, "gbInsAffectsEnvelope" to 1, "volMacroLinger" to 1, "oldArpStrategy" to 1, "brokenPortaLegato" to 1)
        private val NAMES = listOf("limitSlides linearPitch loopModality - waveDutyIsVol resetMacroOnPorta legacyVolumeSlides compatibleArpeggio noteOffResetsSlides targetResetsSlides arpNonPorta - brokenShortcutSlides ignoreDuplicateSlides stopPortaOnNoteOff continuousVibrato - oneTickCut newInsTriggersInPorta arp0Reset",
            "brokenSpeedSel noSlidesOnFirstTick rowResetsArpPos ignoreJumpAtEnd buggyPortaAfterSlide gbInsAffectsEnvelope - - e1e2AlsoTakePriority - - - - pitchSlideSpeed - - - volMacroLinger brokenOutVol e1e2StopOnSameNote brokenPortaArp - delayBehavior jumpTreatment - - - oldArpStrategy", "brokenPortaLegato - - - resetArpPhaseOnNewNote ceilVolumeScaling - -").map { it.split(' ') }
        fun row(note: Int = -1, instrument: Int = -1, volume: Int = -1, fx: IntArray = IntArray(0)) = intArrayOf(note, instrument, volume) + fx
        fun two() = listOf(Song("Low", mapOf(0 to listOf(mapOf(0 to row(105, 0, 15), 4 to row(107, 1), 8 to row(109, fx = intArrayOf(3, 6)), 12 to row(FurSong.OFF))), 2 to listOf(mapOf(0 to row(93, 0), 6 to row(100, fx = intArrayOf(4, 0x46)))), 3 to listOf(mapOf(2 to row(110, 1, 9), 5 to row(115), 9 to row(FurSong.RELEASE))))),
            Song("High", mapOf(1 to listOf(mapOf(0 to row(129, 1), 3 to row(131), 6 to row(133, fx = intArrayOf(0, 0x37)))))))
        fun file(version: Int = 228, name: String = "Two parts", songs: List<Song> = two(), ins: List<Ins> = listOf(Ins(), Ins(mapOf(0 to Mac(listOf(15, 12, 9, 6, 3), release = 2), 2 to Mac(listOf(0, 1, 2), loop = 0), 1 to Mac(listOf(0, 0, 12, -12))), soft = true)),
                 waves: List<List<Int>> = listOf(List(32) { it / 2 }), grooves: List<List<Int>> = emptyList(), flags: Map<String, Int> = emptyMap()): ByteArray {
            val new = version >= 240; val told = MARKED - "oldArpStrategy" - "brokenPortaLegato" + flags; val blocks = ArrayList<ByteArray>(); val at = ArrayList<Int>(); var next = 0
            fun block(mark: String, body: Out): Int { val d = Out().raw(mark.toByteArray()).i(body.size).raw(body.b.toByteArray()).b.toByteArray(); blocks += d; at += next; next += d.size; return next - d.size }
            fun wide(l: List<Int>) = IntArray(16) { l.getOrElse(it) { 0 } }
            // First what the header points at, counted from the first of them; then the header, which says how far that is.
            fun song(s: Song) = Out().also { o -> if (new) o.f(60f).b(1, 1) else o.b(0, s.speeds[0], s.speeds.last(), 1).f(60f); o.w(s.rows, s.order.size).b(4, 16).w(1, 1); if (new) o.b(s.speeds.size).w(*wide(s.speeds)); o.s(s.name, "").b(*List(4) { s.order }.flatten().toIntArray()).b(2, 2, 2, 2).b(*IntArray(8)).s(*Array(8) { "" }); if (new) o.i(0, 0, 0, 0) else if (version >= 139) o.b(s.speeds.size).b(*wide(s.speeds)) }
            val parts = (if (new) songs else songs.drop(1)).map { block(if (new) "SNG2" else "SONG", song(it)) }
            val made = ins.map { if (version >= 127) block("INS2", new(it, version)) else block("INST", old(it, version)) }
            val drawn = waves.map { block("WAVE", Out().s("").i(it.size, 0, 15).i(*it.toIntArray())) }
            val patterns = songs.flatMapIndexed { n, s -> s.patterns.flatMap { (c, l) -> l.mapIndexed { k, p -> if (version >= 157) block("PATN", pattern(n, c, k, p, s.rows)) else block("PATR", Out().w(c, k, n, 0).also { o -> for (r in 0 until s.rows) { val x = p[r] ?: IntArray(3) { -1 }; val note = x[0]
                when { note == -1 -> o.w(0, 0); note == FurSong.OFF -> o.w(100, 0); note == FurSong.RELEASE -> o.w(101, 0); note % 12 == 0 -> o.w(12, note / 12 - 6 and 255); else -> o.w(note % 12, note / 12 - 5 and 255) }; o.w(x[1], x[2]); for (e in 0..3) o.w(x.getOrElse(3 + e) { -1 }) }; o.s("") }) } } }
            val chip = if (version >= 119) block("FLAG", Out().s("chipType=0\nnoAntiClick=true\n")) else -1; val how = if (new) block("CFLG", Out().s(told.entries.joinToString("") { (k, v) -> "$k=${if (k in listOf("linearPitch", "pitchSlideSpeed", "loopModality", "delayBehavior", "jumpTreatment")) "$v" else "${v != 0}"}\n" })) else 0; val own = if (new) grooves.map { block("GROV", Out().b(it.size).w(*wide(it))) } else emptyList()
            fun head(base: Int): ByteArray { fun to(l: List<Int>) = l.map { it + base }.toIntArray()
            fun marks(k: Int) = NAMES[k].map { told[it] ?: 0 }.toIntArray()
                val o = Out(); if (new) { o.s(name, "Someone", "", "", "", "", "", "").f(440f).b(1).f(1f).w(4, 1, 4, 4).f(1f).f(0f).f(0f).i(0).b(1); for ((k, l) in listOf(1 to parts, 2 to listOf(chip), 4 to made, 5 to drawn, 7 to patterns, 8 to listOf(how), 10 to own)) o.b(k).i(l.size).i(*to(l)); o.b(0) }
                else { val s = songs[0]; o.b(0, s.speeds[0], s.speeds.last(), 1).f(60f).w(s.rows, s.order.size).b(4, 16).w(ins.size, waves.size, 0).i(patterns.size).b(4).b(*IntArray(31)).b(*IntArray(64)).i(if (version >= 119) chip + base else 8).i(*IntArray(31)).s(name, "Someone").f(440f).b(*marks(0)).i(*to(made)).i(*to(drawn)).i(*to(patterns))
                    o.b(*List(4) { s.order }.flatten().toIntArray()).b(2, 2, 2, 2).b(*IntArray(8)).s(*Array(9) { "" }).f(1f).b(*marks(1)).w(1, 1).s(s.name, "").b(parts.size, 0, 0, 0).i(*to(parts)).s("", "", "", "", "", ""); if (version >= 135) o.f(1f).f(0f).f(0f).i(0); if (version >= 136) o.b(1); if (version >= 138) o.b(*marks(2))
                    if (version >= 139) { o.b(s.speeds.size).b(*wide(s.speeds)).b(grooves.size); for (g in grooves) o.b(g.size).b(*wide(g)) }; if (version >= 156) o.i(0, 0, 0) }
                return Out().raw("-Furnace module-".toByteArray()).w(version, 0).i(32, 0, 0).raw((if (new) "INF2" else "INFO").toByteArray()).i(o.size).raw(o.b.toByteArray()).b.toByteArray() }
            val first = head(head(0).size); return blocks.fold(first) { a, b -> a + b }
        }
        private fun pattern(song: Int, c: Int, k: Int, p: Map<Int, IntArray>, rows: Int) = Out().b(song, c).w(k).s("").also { o -> var r = 0
            while (r < rows) { val x = p[r]; if (x == null) { var n = 1; while (r + n < rows && p[r + n] == null) n++; if (r + n >= rows) break; if (n == 1) o.b(0) else o.b(128 or (n - 2)); r += n; continue }
                val fx = x.size - 3; o.b((if (x[0] >= 0) 1 else 0) or (if (x[1] >= 0) 2 else 0) or (if (x[2] >= 0) 4 else 0) or if (fx > 0) 32 else 0); if (fx > 0) o.b((1 shl fx) - 1)
                if (x[0] >= 0) o.b(when (x[0]) { FurSong.OFF -> 180; FurSong.RELEASE -> 181; FurSong.MACRO_RELEASE -> 182; FurSong.PITCHED -> 183; else -> x[0] }); if (x[0] == FurSong.PITCHED) o.i(0x33); if (x[1] >= 0) o.b(x[1]); if (x[2] >= 0) o.b(x[2]); for (e in 0 until fx) o.b(x[3 + e]); r++ }
            o.b(255) }
        private fun new(i: Ins, version: Int) = Out().w(version, 2).also { o -> o.raw("NA".toByteArray()).w(2).s("a"); val m = Out().w(8)
            for ((n, v) in i.macros) { m.b(n, v.v.size, v.loop, v.release, 0, v.kind shl 1 or 0xC0, v.delay, v.speed); m.i(*v.v.toIntArray()) }; m.b(255); o.raw("MA".toByteArray()).w(m.size).raw(m.b.toByteArray())
            o.raw("GB".toByteArray()).w(4 + 3 * i.steps.size).b(0x4F, 64, (if (i.soft) 1 else 0) or 8, i.steps.size); for ((c, v) in i.steps) o.b(c).w(v)
            i.synth?.let { s -> o.raw("WS".toByteArray()).w(17).i(s[0], s[1]).b(s[2], s[3], s[4], s[5], s[6], s[7], s[8], 0, 0) }; o.raw("EN".toByteArray()) }
        private fun old(i: Ins, version: Int) = Out().w(version).b(2, 0).s("a").b(*IntArray(8 + 4 * 32)).b(15, 0, 2, 64).b(*IntArray(40)).also { o -> val none = Mac(emptyList()); fun m(n: Int) = i.macros[n] ?: none
            val a = 0..7; val b = 8..11; val c = 12..19
            fun sizes(l: IntRange) = l.forEach { o.i(m(it).v.size) }
            fun loops(l: IntRange) = l.forEach { o.i(m(it).loop) }
            fun ends(l: IntRange) = l.forEach { o.i(m(it).release) }
            fun opens(l: IntRange) = l.forEach { o.b(m(it).kind shl 1) }
            fun values(l: IntRange) = l.forEach { o.i(*m(it).v.toIntArray()) }
            sizes(a); loops(a); o.b(0, 0, 0, 0); values(a); sizes(b); loops(b); opens(a); opens(b); values(b); o.b(*IntArray(4 * 108)); ends(a); ends(b); o.b(*IntArray(4 * 48)); o.b(*IntArray(4 * 104)); o.b(*IntArray(8)); o.b(1).b(*IntArray(720)); o.b(*IntArray(8)); sizes(c); loops(c); ends(c); opens(c); values(c); o.b(*IntArray(44 + 2))
            i.synth.let { s -> if (s == null) o.b(*IntArray(17)) else o.i(s[0], s[1]).b(s[2], s[3], s[4], s[5], s[6], s[7], s[8], 0, 0) }; o.b(*IntArray(19 + 1 + 32 + 2)); o.b(i.steps.size); for ((k, v) in i.steps) o.b(k).w(v); o.b(if (i.soft) 1 else 0, 0).b(*IntArray(13 + 7)); (0..19).forEach { o.b(m(it).speed) }; (0..19).forEach { o.b(m(it).delay) }; o.b(*IntArray(160)) }
    }
}
