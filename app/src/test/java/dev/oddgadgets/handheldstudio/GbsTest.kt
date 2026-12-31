package dev.oddgadgets.handheldstudio

import org.junit.Assert.*
import org.junit.Test

class GbsTest {
    private fun pcm(t: Tune, seconds: Int = 2): ShortArray { val parts = ArrayList<ShortArray>(); t.player()!!.record(seconds, false, false, {}, { false }, null) { parts += it }; return parts.flatMap { it.toList() }.toShortArray() }
    /** How often a second the sound of the left side goes up through the middle. */
    private fun hz(p: ShortArray, from: Double, to: Double): Double { val l = (from * 44100).toInt() until (to * 44100).toInt(); val mid = l.sumOf { p[it * 2].toInt() }.toDouble() / l.count()
        return l.count { it > l.first && p[it * 2 - 2] < mid && p[it * 2] >= mid } / (to - from) }

    @Test fun `it knows a file, its songs and who made it`() {
        val f = GbsSong.read(file(), "stem")!!; assertEquals("Two tones", f.title); assertEquals("Someone", f.by); assertEquals(2, f.number); assertEquals("Two tones 2", f.name); assertEquals("GBS · 3 songs · Someone", f.about())
        assertEquals(listOf("Two tones 1", "Two tones 2", "Two tones 3"), f.all.map { it.name }); assertEquals(3, f.all.map { it.key }.distinct().size); assertEquals("Two tones.gbs", f.fileName)
        val n = f.named("Été, a name much longer than there is room for"); assertTrue(n.title.startsWith("Été, a name")); assertTrue(n.title.toByteArray().size <= 32); assertEquals(f.key, n.key); assertTrue(f.same(n.bytes())); assertTrue(n.same(f.bytes()))
        val one = GbsSong.read(file(title = "<?>", songs = 1, first = 0), "stem")!!; assertEquals("stem", one.name); assertEquals(1, one.number); assertEquals("GBS · Someone", one.about()); assertFalse(f.same(one.bytes()))
        for (bad in listOf(ByteArray(0), ByteArray(200), file().copyOf(0x70), file().also { it[3] = 2 }, file().also { it[4] = 0 }, file().also { it[7] = 0 }, file().also { it[7] = 0x80.toByte() })) assertNull(GbsSong.read(bad, "x"))
        assertNotNull(TuneFiles.read(file(), "x")); assertNull(TuneFiles.read(ByteArray(500), "x")); assertEquals("Two tones", TuneFiles.kept(file(), "gbs", "x")!!.title)
    }
    @Test fun `each song plays its own tone, faster with the timer`() {
        val f = GbsSong.read(file(), "x")!!
        // 131072 / (2048 - 1024 - 256 * song): 128, 170.7 and 256 a second; a key higher each time the player has been called 32 times.
        for ((k, t) in f.all.withIndex()) { val p = pcm(t); val base = 131072.0 / (1024 - 256 * k); assertEquals(base, hz(p, 0.1, 0.45), 4.0); assertTrue(hz(p, 0.6, 1.0) > base * 1.02) }
        val quick = pcm(GbsSong.read(file(timer = 0x04, modulo = 0), "x")!!.all[0]); assertEquals(128.0, hz(quick, 0.02, 0.4), 6.0)
        // 4096 / 16 = 256 a second: a key higher every eighth of a second.
        val fast = pcm(GbsSong.read(file(timer = 0x04, modulo = 0xF0), "x")!!.all[0]); assertTrue(hz(fast, 0.5, 0.9) > 128 * 1.1)
        for (t in listOf(0x84, 0x44, 0x80)) assertTrue("$t", pcm(GbsSong.read(file(timer = t), "x")!!).any { it > 300 })
    }
    @Test fun `code in another bank is found, and memory is there`() { val p = pcm(GbsSong.read(file(banked = true), "x")!!.all[0]); assertEquals(128.0, hz(p, 0.1, 0.45), 4.0) }
    private fun zip(vararg files: Pair<String, ByteArray>) = java.io.ByteArrayOutputStream().also { o -> java.util.zip.ZipOutputStream(o).use { z -> files.forEach { (n, b) -> z.putNextEntry(java.util.zip.ZipEntry(n)); z.write(b); z.closeEntry() } } }.toByteArray()
    @Test fun `the lists in a zip give the songs their order and names`() { fun m(n: String, name: String) = "game.gbs::GBS,$n,$name - Some One\\, Other - The Game - \u00A91999 Us,0:32,,1".toByteArray(Charsets.ISO_8859_1)
        val f = TuneFiles.zipped(zip("10 End.m3u" to m("0", "The End - again"), "2 Start.m3u" to m("$2", "Caf\u00E9, at night".replace(",", "\\,")), "a/GAME.gbs" to file(), "x.m3u" to "other.gbs::GBS,1,No".toByteArray(), "y.m3u" to ByteArray(9) { -1 })).single() as GbsSong
        assertEquals(listOf(3, 1, 2), f.all.map { (it as GbsSong).number }); assertEquals(listOf("Caf\u00E9, at night", "The End - again", null), f.all.map { it.own }); assertEquals(3, f.number); assertEquals("Two tones 2", f.all[2].name); assertEquals("Song 2", f.all[2].calledIn(2)); assertEquals("Two tones", f.title)
        // Kept, called something else, and known as the same with or without them.
        val back = GbsSong.read(f.named("Mine").bytes(), "x")!!; assertEquals("Mine", back.title); assertEquals(f.all.map { it.own }, back.all.map { it.own }); assertArrayEquals(file(), GbsSong.read(file(), "x")!!.bytes())
        val plain = GbsSong.read(file(), "x")!!; assertTrue(plain.same(f.bytes())); assertTrue(f.same(file())); assertFalse(plain.listed); assertEquals(plain.all.map { it.key }.toSet(), back.all.map { it.key }.toSet()); assertArrayEquals(pcm(plain.all[0]), pcm(back.all[1]))
        // All in one list, and numbers that aren't in the file.
        val one = TuneFiles.zipped(zip("game.gbs" to file(), "all.m3u" to "#x\r\ngame.gbs::GBS,1,B\r\ngame.gbs::GBS,77,C\r\ngame.gbs::GBS,0,A".toByteArray())).single(); assertEquals(listOf("B", "A", null), one.all.map { it.own }) }
    @Test fun `play goes through all of a file, wherever it begins`() { fun kept(s: Tune) = CamViewModel.KeptSong(java.io.File("t.gbs"), s)
        val k = kept(GbsSong.read(file(first = 3), "x")!!); assertEquals(listOf("kept:t.gbs#2", "kept:t.gbs#0", "kept:t.gbs#1"), k.round.map { it.first }); assertEquals(listOf("kept:t.gbs#0", "kept:t.gbs#1", "kept:t.gbs#2"), k.queue.map { it.first })
        // A favorite stays the same song when the names come later.
        val l = kept(GbsSong.read(file(first = 3), "x")!!.with(listOf(GbsSong.Track(2, "b"), GbsSong.Track(1, "a")))); assertEquals(listOf("kept:t.gbs#1", "kept:t.gbs#0", "kept:t.gbs#2"), l.round.map { it.first }); assertEquals(k.queue.toMap()["kept:t.gbs#1"]!!.key, l.queue.toMap()["kept:t.gbs#1"]!!.key) }
    @Test fun `one that runs into nothing stops`() { val f = file(); f[0x70 + 0x10] = 0xD3.toByte(); assertTrue(pcm(GbsSong.read(f, "x")!!).none { it > 300 }) }
    /** Real ones, when there's a folder of them outside the project. */
    @Test fun `real files`() { val dir = java.io.File(System.getenv("GBS_DIR") ?: "nothing"); org.junit.Assume.assumeTrue(dir.isDirectory)
        for (f in dir.listFiles()!!.filter { it.extension == "gbs" }.sorted()) { val g = GbsSong.read(f.readBytes(), f.nameWithoutExtension); val at = System.nanoTime(); val p = g?.let { pcm(it, 20) }
            println("GBS ${f.name}: ${g?.title} | ${g?.about()} | ${p?.size?.div(88200.0)} s, peak ${p?.maxOfOrNull { it.toInt() }}, made in ${(System.nanoTime() - at) / 1_000_000} ms") } }

    companion object {
        /**
         * A made-up GBS file with [songs] songs: init sets a square wave of 1024 + 256 × song, play moves it up by 32 every 32 calls (counted in its memory at A000).
         * [banked]: the player is in bank 2, called by way of bank 0.
         */
        fun file(title: String = "Two tones", songs: Int = 3, first: Int = 2, timer: Int = 0, modulo: Int = 0, banked: Boolean = false): ByteArray {
            val load = 0x400; val code = ByteArray(if (banked) 0x8000 - load + 0x100 else 0x100)
            fun put(at: Int, vararg v: Int) = v.forEachIndexed { i, b -> code[at + i] = b.toByte() }
            // init: high = 4 + song into A001, 0 into A000 (count) and A002 (low); sound on.
            put(0x10, 0xC6, 4, 0xEA, 1, 0xA0, 0xAF, 0xEA, 0, 0xA0, 0xEA, 2, 0xA0, 0x3E, 0x80, 0xE0, 0x11, 0x3E, 0xF0, 0xE0, 0x12, 0xAF, 0xE0, 0x13, 0xFA, 1, 0xA0, 0xF6, 0x80, 0xE0, 0x14, 0xC9)
            // play: count up; every 32nd call low += 32 and into the chip.
            val play = intArrayOf(0xFA, 0, 0xA0, 0x3C, 0xEA, 0, 0xA0, 0xE6, 0x1F, 0xC0, 0xFA, 2, 0xA0, 0xC6, 0x20, 0xEA, 2, 0xA0, 0xE0, 0x13, 0xC9)
            if (banked) { put(0x60, 0x3E, 2, 0xEA, 0, 0x20, 0xCD, 0, 0x40, 0x3E, 1, 0xEA, 0, 0x20, 0xC9); put(0x8000 - load, *play) } else put(0x60, *play)
            // What a file with both interrupts calls at load + 40 and + 48.
            put(0x40, 0xC9); put(0x48, 0xC9)
            val head = ByteArray(0x70); "GBS".toByteArray().copyInto(head); head[3] = 1; head[4] = songs.toByte(); head[5] = first.toByte()
            for ((at, v) in listOf(6 to load, 8 to load + 0x10, 10 to load + 0x60, 12 to 0xDFFF)) { head[at] = v.toByte(); head[at + 1] = (v shr 8).toByte() }
            head[14] = modulo.toByte(); head[15] = timer.toByte(); title.toByteArray().copyInto(head, 0x10); "Someone".toByteArray().copyInto(head, 0x30)
            return head + code
        }
    }
}
