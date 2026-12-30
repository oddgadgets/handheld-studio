package dev.oddgadgets.handheldstudio

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File

/** What's expected is what libtrackerboy's own tests expect (`tengine.nim`), so a song does here what it does there. */
class TbmTest {
    companion object {
        private const val COMMANDS = "?BCDFTEVIHSGL012345PQRJ"
        private val NOTES = listOf("C-", "C#", "D-", "D#", "E-", "F-", "F#", "G-", "G#", "A-", "A#", "B-")
        fun note(s: String) = if (s == "---") 84 else NOTES.indexOf(s.take(2)) + 12 * (s[2] - '2')
        class Seq(val kind: Int, val steps: List<Int>, val loop: Int? = null)
        /** [tracks]: by channel and number, its rows as "C-4 .. 012 ... ...". A file of [version] with [songs] of them. */
        fun file(tracks: Map<Pair<Int, Int>, Map<Int, String>> = scale, speed: Int = 0x10, rows: Int = 64, order: List<List<Int>> = listOf(listOf(0, 0, 0, 0)), instrument: List<Seq> = emptyList(), version: Int = 2, songs: List<String> = listOf("Scale"), title: String = "Scale in C", system: Int = 0): ByteArray {
            val o = ByteArrayOutputStream()
            fun b(v: Int) = o.write(v)
            fun ByteArrayOutputStream.w(v: Int) { write(v); write(v shr 8) }
            fun ByteArrayOutputStream.i(v: Int) { w(v); w(v shr 16) }
            fun name(p: ByteArrayOutputStream, s: String) { if (version > 0) p.w(s.length); if (version > 0) p.write(s.toByteArray()) }
            fun block(id: String, fill: ByteArrayOutputStream.() -> Unit) { val p = ByteArrayOutputStream().apply(fill); o.write(id.toByteArray()); o.i(p.size()); p.writeTo(o) }
            o.write("\u0000TRACKERBOY\u0000".toByteArray()); repeat(3) { o.i(0) }; b(version); b(if (version == 0) system else 0); o.w(0)
            for (t in listOf(title, "Nobody", "")) o.write(t.toByteArray().copyOf(32))
            if (version == 0) { o.w(1); o.w(1); repeat(32) { b(0) } } else { b(1); b(songs.size - 1); b(1); b(system); o.i(0); repeat(28) { b(0) } }
            if (version == 0) block("INDX") { write(songs[0].length); write(songs[0].toByteArray()); repeat(2) { write(0); write(1); write('x'.code) } }
            block("COMM") { write("none".toByteArray()) }
            for (s in songs) block("SONG") { name(this, s); write(4); write(16); write(speed); write(order.size - 1); write(rows - 1); w(tracks.size); if (version > 0) write(0xAA); if (version > 1) { write(0); i(0) }
                for (r in order) r.forEach(::write)
                for ((k, t) in tracks) { write(k.first); write(k.second); write(t.size - 1); for ((r, x) in t) { val p = x.split(" "); write(r); write(if (p[0] == "...") 0 else note(p[0]) + 1); write(if (p[1] == "..") 0 else p[1].toInt(16) + 1)
                    for (n in 2..4) p[n].let { if (it == "...") w(0) else { write(COMMANDS.indexOf(it[0])); write(it.drop(1).toInt(16)) } } } } }
            block("INST") { if (version > 0) write(0); name(this, "lead"); write(0); val env = instrument.find { it.kind == 4 }
                if (version < 2) { write(if (env != null) 1 else 0); write(env?.steps?.get(0) ?: 0) }
                for (k in 0 until if (version < 2) 4 else 5) { val q = instrument.find { it.kind == k }; w(q?.steps?.size ?: 0); write(if (q?.loop != null) 1 else 0); write(q?.loop ?: 0); q?.steps?.forEach(::write) } }
            block("WAVE") { if (version > 0) write(0); name(this, "saw"); for (n in 0 until 16) write((n shl 4) or n) }
            if (version > 0) o.write("\u0000YOBREKCART\u0000".toByteArray())
            return o.toByteArray() }
        private val scale = mapOf((0 to 0) to listOf("C-4", "D-4", "E-4", "F-4", "G-4", "A-4", "B-4", "C-5").mapIndexed { n, s -> 2 * n to "$s 00 ${if (n == 0) "E87" else "..."} ... ..." }.toMap(), (3 to 0) to (0..14 step 2).associateWith { "C-5 .. EA1 ... ..." })
        private fun String.row() = split(" ").let { (it + List(5) { "..." }).take(5).toMutableList().also { l -> if (l[1] == "...") l[1] = ".." }.joinToString(" ") }
    }
    private fun song(vararg t: Pair<Pair<Int, Int>, Map<Int, String>>, speed: Int = 0x10, rows: Int = 64, order: List<List<Int>> = listOf(listOf(0, 0, 0, 0)), instrument: List<Seq> = emptyList()) =
        TbmSong.read(file(t.associate { it.first to it.second.mapValues { r -> r.value.row() } }, speed, rows, order, instrument), "x")!!
    private fun play(s: TbmSong) = TbmPlayer(s) { _, _ -> }
    private fun TbmPlayer.pitches(c: Int, n: Int) = List(n) { tick(); state(c)[0] }
    private fun tone(s: String, more: Int = 0) = TbmPlayer.TONES[note(s) + more]

    @Test fun `chords`() { val c = (0..2).map { tone("C-4", it) }; val top = tone("B-8")
        val s = song((0 to 0) to mapOf(0 to "C-4 .. 012", 5 to "... .. 000", 7 to "C-8 .. 0FF"), (3 to 0) to mapOf(0 to "C-2 .. 012", 5 to "... .. 000", 7 to "C-6 .. 0FF"))
        assertEquals(listOf(c[0], c[1], c[2], c[0], c[1], c[0], c[0], tone("C-8"), top, top, tone("C-8")), play(s).pitches(0, 11))
        assertEquals(listOf(0, 1, 2, 0, 1, 0, 0, 48, 59, 59, 48), play(s).pitches(3, 11)) }
    @Test fun `slides up`() { val s = song((0 to 0) to mapOf(0 to "B-8 .. 109", 1 to "... .. 100", 2 to "... .. 109", 4 to "C-4"), (3 to 0) to mapOf(0 to "C#6 .. 109", 1 to "... .. 100", 2 to "... .. 109", 4 to "C-2"))
        assertEquals(listOf(tone("B-8") + 9, tone("B-8") + 9, 0x7FF, 0x7FF, tone("C-4") + 9), play(s).pitches(0, 5)); assertEquals(listOf(58, 58, 59, 59, 9), play(s).pitches(3, 5)) }
    @Test fun `tuning`() { val a = tone("C-4"); val s = song((0 to 0) to mapOf(0 to "C-4", 1 to "... .. P80", 2 to "... .. P7F", 3 to "... .. P81", 4 to "D-6", 5 to "C-4 .. P80", 6 to "... .. P00", 7 to "... .. PFF", 8 to "B-8", 9 to "C-2 .. P00"),
            (3 to 0) to mapOf(0 to "C-4", 1 to "... .. P80", 2 to "... .. P81", 3 to "... .. P7F", 4 to "... .. PFF", 5 to "... .. P00"))
        assertEquals(listOf(a, a, a - 1, a + 1, tone("D-6") + 1, a, a - 128, a + 127, 2047, 0), play(s).pitches(0, 10)); assertEquals(listOf(24, 24, 25, 23, 59, 0), play(s).pitches(3, 6)) }
    @Test fun `jumps, stops and speeds`() {
        fun places(s: TbmSong, n: Int) = play(s).let { p -> List(n) { p.tick(); p.at } }
        val three = listOf(listOf(0, 0, 0, 0), listOf(1, 0, 0, 0), listOf(0, 0, 0, 0))
        assertEquals(listOf(0 to 0, 1 to 0, 2 to 0), places(song((0 to 0) to mapOf(0 to "... .. B01"), (0 to 1) to mapOf(0 to "... .. BFF"), order = three), 3))
        assertEquals(listOf(0 to 0, 1 to 10, 0 to 32), places(song((0 to 0) to mapOf(0 to "... .. D0A"), (2 to 1) to mapOf(10 to "... .. ... D20"), order = listOf(listOf(0, 0, 0, 0), listOf(0, 0, 1, 0))), 3))
        assertEquals(listOf(0 to 0, 1 to 0, 2 to 0, 0 to 0), places(song(rows = 1, order = three), 4))
        val stop = play(song((0 to 0) to mapOf(1 to "... .. C00"))); assertEquals(listOf(false, true, true, true), List(4) { stop.tick(); stop.done })
        for ((speed, starts) in listOf(0x10 to listOf(0, 1, 2), 0x28 to listOf(0, 0, 0, 1, 1, 2), 0x60 to listOf(0, 0, 0, 0, 0, 0, 1))) assertEquals(starts, places(song(speed = speed), starts.size).map { it.second })
        val p = play(song((0 to 0) to mapOf(4 to "... .. F40", 5 to "... .. F02", 6 to "... .. FFF"), speed = 0x60)); repeat(24) { p.tick(); assertEquals(0x60, p.speed) }; repeat(12) { p.tick(); assertEquals(0x40, p.speed) } }
    @Test fun `late notes`() { val p = play(song((0 to 0) to mapOf(0 to "A-4 .. G01", 1 to "G-3 .. G04", 4 to "A-4 .. G02", 5 to "F-3"), speed = 0x20)); val a = note("A-4"); val g = note("G-3")
        assertEquals(listOf(0, a, a, a, a, a, g, g, g, g, note("F-3")), List(11) { p.tick(); p.note(0) }) }
    @Test fun `timbre stays for the notes to come`() { val p = play(song((0 to 0) to (listOf("V00", "V01", "V02", "V03", "V04", "V00", "VFF").mapIndexed { n, x -> n to "... .. $x" } + listOf(7 to "C-2", 8 to "... .. V02")).toMap()))
        assertEquals(listOf(0 to -1, 1 to -1, 2 to -1, 3 to -1, 3 to -1, 0 to -1, 3 to -1, 3 to 3, 2 to 2), List(9) { p.tick(); p.kept(0)[1] to p.state(0)[2] }) }
    @Test fun `an instrument's sequences`() { val t = (0 to 0) to mapOf(0 to "C-4 00"); val c = tone("C-4")
        fun states(k: Int, n: Int, at: Int, loop: Int?, vararg v: Int) = play(song(t, speed = 0x60, instrument = listOf(Seq(k, v.map { it and 255 }, loop)))).let { p -> List(n) { p.tick(); p.state(0)[at] } }
        assertEquals(listOf(0, 1, 2, 3, -1, -1, -1).map { tone("C-4", it) }, states(0, 7, 0, null, 0, 1, 2, 3, -1))
        assertEquals(listOf(0) + List(3) { listOf(-1, -2, -3, -2, -1, 0) }.flatten(), states(2, 19, 0, 1, 0, -1, -1, -1, 1, 1, 1).map { it - c })
        assertEquals(listOf(3, 2, 1, 0, 2, 3, 3), states(1, 7, 3, null, 3, 2, 1, 0, 2, -1, 5)); assertEquals(listOf(0, 0, 1, 1, 3, 2, 2), states(3, 7, 2, null, 0, 0, 1, 1, 3, 2)); assertEquals(listOf(0x91, 0, 0x91, 0, 0), states(4, 5, 1, null, 0x91, 0, 0x91, 0)) }
    @Test fun `what the chip is told`() { val told = ArrayList<Pair<Int, Int>>(); val s = song((0 to 0) to mapOf(0 to "C-4 .. H77 J43", 1 to "---"), (1 to 0) to mapOf(0 to "D-4 .. V01 I01"), (2 to 0) to mapOf(0 to "C-4 .. V02"), (3 to 0) to mapOf(0 to "C-5 .. V01 EA3")); val p = TbmPlayer(s) { r, v -> told += r to v }
        p.tick(); val c = tone("C-4"); val d = tone("D-4")
        assertEquals(listOf(0x10 to 0x77, 0x12 to 0xF0, 0x11 to 0xC0, 0x13 to (c and 255), 0x14 to (0x80 or (c shr 8)), 0x10 to 0, 0x17 to 0xF0, 0x16 to 0x40, 0x18 to (d and 255), 0x19 to (0x80 or (d shr 8)), 0x1A to 0) + (0..15).map { 0x30 + it to it * 17 } +
            listOf(0x1A to 0x80, 0x1C to 0x40, 0x1D to (c and 255), 0x1E to (0x80 or (c shr 8)), 0x21 to 0xA3, 0x22 to 0x4F, 0x23 to 0x80, 0x24 to 0x43, 0x25 to 0xFD), told)
        told.clear(); p.tick(); assertEquals(listOf(0x25 to 0xEC), told); told.clear(); p.tick(); assertEquals(emptyList<Any>(), told) }

    @Test fun `every version of the file`() { for (v in 0..2) { val b = file(version = v); val s = TbmSong.read(b, "x")!!
            assertEquals("Scale in C", s.name); assertEquals("Nobody", s.by); assertEquals("Scale in C.tbm", s.fileName); assertEquals(64 / ChipSource.SCREEN, s.seconds, 0.001); assertTrue(s.same(s.named("New name").bytes())); assertEquals("New name", s.named("New name").name); assertEquals(s.key, s.named("Other").key)
            for (n in listOf(0, 24, 100, b.size / 2, b.size - 30)) TbmSong.read(b.copyOf(n), "x")?.player() }
        assertNull(TbmSong.read(ByteArray(900), "x")); assertEquals("file", TbmSong.read(file(title = ""), "file")!!.let { it.named("file").name })
        val two = TbmSong.read(file(songs = listOf("One", "Two")), "x")!!; assertEquals(listOf("One", "Two"), two.all.map { it.name }); assertEquals("Scale in C", two.title); assertEquals(2, two.all.map { it.key }.toSet().size)
        assertEquals("Trackerboy · 0:01 · 2 songs · Nobody", two.about()) }
    @Test fun `it sounds, as notes and as a hUGETracker song too`() { val s = TbmSong.read(file(speed = 0x60), "x")!!; val p = s.player()!!; var peak = 0
        val len = p.record(60, true, false, {}, { false }, null) { b -> peak = maxOf(peak, b.maxOf { Math.abs(it.toInt()) }) }; assertTrue(peak > 2000); assertTrue(len.looped); assertEquals(s.seconds + 3, len.frames / 44100.0, 0.01)
        val midi = p.score(Score.MIDI, 60, true, {}, { false })!!; assertEquals("MThd", String(midi, 0, 4))
        val uge = HugeSong.read(p.score(Score.UGE, 60, true, {}, { false })!!, "x")!!; with(HugeSong) { assertEquals(listOf(24, 26, 28, 29, 31, 33, 35, 36), uge.patterns.getValue(uge.orders[0][0]).map { it.note }.filter { it != NO_NOTE }.take(8)) }
        val stops = TbmSong.read(file(mapOf((0 to 0) to mapOf(0 to "C-4 .. ... ... ...", 60 to "... .. C00 ... ..."))), "x")!!; val end = stops.player()!!.record(60, true, false, {}, { false }, null) { }; assertFalse(end.looped); assertEquals(60 / ChipSource.SCREEN + 0.5, end.frames / 44100.0, 0.1) }
    @Test fun `real files`() { val dir = File(System.getenv("TBM_DIR") ?: "nothing"); org.junit.Assume.assumeTrue(dir.isDirectory)
        for (f in dir.listFiles()!!.filter { it.extension == "tbm" }.sorted()) { val s = TbmSong.read(f.readBytes(), f.nameWithoutExtension); assertNotNull(f.name, s)
            for (t in s!!.all) { var peak = 0; val at = System.nanoTime(); val len = t.player()!!.record(30, false, false, {}, { false }, null) { b -> peak = maxOf(peak, b.maxOf { Math.abs(it.toInt()) }) }; println("TBM ${f.name}: ${t.name} | ${t.about()} | peak $peak, ${len.frames / 44100} s in ${(System.nanoTime() - at) / 1000000} ms") } } }
}
