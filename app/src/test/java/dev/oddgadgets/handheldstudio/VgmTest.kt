package dev.oddgadgets.handheldstudio

import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class VgmTest {
    private fun pcm(t: Tune, seconds: Int, once: Boolean = false, len: (TunePlayer.Length) -> Unit = {}): ShortArray { val parts = ArrayList<ShortArray>(); len(t.player()!!.record(seconds, once, false, {}, { false }, null) { parts += it }); return parts.flatMap { it.toList() }.toShortArray() }
    private fun hz(p: ShortArray, from: Double, to: Double): Double { val l = (from * 44100).toInt() until (to * 44100).toInt(); val mid = l.sumOf { p[it * 2].toInt() }.toDouble() / l.count()
        return l.count { it > l.first && p[it * 2 - 2] < mid && p[it * 2] >= mid } / (to - from) }

    @Test fun `it knows a file and who made it`() {
        val v = TuneFiles.read(file(), "stem")!!; assertEquals("Two notes", v.name); assertEquals("VGM · 0:02 · Someone", v.about()); assertEquals("Two notes.vgm", v.fileName)
        val packed = java.io.ByteArrayOutputStream().also { o -> java.util.zip.GZIPOutputStream(o).use { it.write(file()) } }.toByteArray(); assertTrue(v.same(packed)); assertEquals("Two notes", TuneFiles.kept(packed, "vgz", "x")!!.name); assertArrayEquals(file(), TuneFiles.read(packed, "x")!!.bytes())
        val n = v.named("Été"); assertEquals("Été", n.name); assertEquals("Someone", n.by); assertTrue(v.same(n.bytes())); assertEquals(v.key, n.key); val back = VgmSong.read(n.bytes(), "x")!!; assertEquals("Été", back.name); assertEquals("Someone", back.by); assertEquals(n.bytes().size, n.named("Una").bytes().size)
        assertEquals("stem", VgmSong.read(file(tags = null), "stem")!!.name); assertEquals("ふたつ", VgmSong.read(file(tags = listOf("", "ふたつ")), "stem")!!.name)
    }
    @Test fun `only a Game Boy's`() {
        fun with(change: (ByteArray) -> Unit) = VgmSong.read(file().also(change), "x")
        assertNotNull(with { }); assertNull(with { it[0] = 0 }); assertNull(with { it.fill(0, 0x80, 0x84) }); assertNull("two of them", with { it[0x83] = 0x40 }); assertNull("another chip too", with { it[0x100] = 0x50 })
        for (cut in listOf(0, 3, 0x40, 0x83, 0x100)) assertNull("$cut", VgmSong.read(file().copyOf(cut), "x")); assertNull(VgmSong.read(byteArrayOf(0x1F, 0x8B.toByte(), 8) + ByteArray(40), "x"))
        val r = java.util.Random(3); repeat(300) { val f = file(); repeat(6) { f[r.nextInt(f.size)] = r.nextInt().toByte() }; VgmSong.read(f, "x")?.let { s -> s.named("y"); s.about() } }
    }
    @Test fun `each write comes at its own sample`() {
        val p = pcm(VgmSong.read(file(), "x")!!, 5); for (from in listOf(0.0, 1.0)) { assertEquals(256.0, hz(p, from + 0.05, from + 0.45), 4.0); assertEquals(512.0, hz(p, from + 0.55, from + 0.95), 4.0) }
        // It ends after two seconds: nothing rings on.
        assertTrue(p.size / 88200.0 < 6); assertTrue(p.drop(2 * 88200 + 20000).all { it in -300..300 })
        // It says how often its notes change; that's only for writing them down.
        assertNotNull(VgmSong.read(file(), "x")!!.player()!!.score(Score.UGE, 10, true, {}, { false })); assertNotNull(VgmSong.read(file(), "x")!!.player()!!.score(Score.MIDI, 10, true, {}, { false }))
    }
    @Test fun `it goes on where it says`() {
        val s = VgmSong.read(file(loop = true), "x")!!; var len: TunePlayer.Length? = null; val p = pcm(s, 60, once = true) { len = it }; assertTrue(len!!.looped); assertEquals(2.0 + 3, len!!.frames / 44100.0, 0.01)
        // From the second note of the second round: 512 for half a second, then around again to that same note.
        assertEquals(512.0, hz(p, 2.05, 2.45), 4.0); assertEquals(512.0, hz(p, 2.55, 2.95), 4.0)
    }
    @Test fun `a song of another kind, written down, sounds the same`() {
        // What a Trackerboy song tells the chip, as a VGM: the same sound but for the ticks being rounded to samples.
        val t = TbmSong.read(TbmTest.file(songs = listOf("Up")), "x")!!; val hz = ChipSource.SCREEN; val out = ArrayList<Triple<Int, Int, Int>>(); var tick = 0; val d = TbmPlayer(t) { r, v -> out += Triple((tick * 44100 / hz).toInt(), r, v) }
        d.start(); while (!d.done && tick < 120) { d.tick(); tick++ }
        val body = java.io.ByteArrayOutputStream(); var at = 0; for ((time, r, v) in out) { while (at < time) { val n = minOf(65535, time - at); body.write(byteArrayOf(0x61, n.toByte(), (n shr 8).toByte())); at += n }; body.write(byteArrayOf(0xB3.toByte(), (r - 0x10).toByte(), v.toByte())) }
        body.write(byteArrayOf(0x61, 0xFF.toByte(), 0x3F, 0x66)); fun apart(x: Tune): List<ShortArray> { val l = List(4) { ArrayList<Short>() }; x.player()!!.record(1, false, false, {}, { false }, { it.forEachIndexed { c, p -> l[c] += p.toList() } }) { }; return l.map { it.toShortArray() } }
        val a = apart(t); val b = apart(VgmSong.read(wrap(body.toByteArray(), 0, null), "x")!!); var heard = 0
        for (c in 0 until 4) for (from in listOf(0.05, 0.3, 0.6)) { val x = a[c].drop((from * 88200).toInt() / 2 * 2).take(17640).map { it.toDouble() }; if (x.none { it > 300 }) continue; heard++
            val best = (-6..6).maxOf { off -> val y = b[c].drop((from * 88200).toInt() / 2 * 2 + 2 * off).take(17640).map { it.toDouble() }; x.indices.sumOf { x[it] * y[it] } / kotlin.math.sqrt(x.sumOf { it * it } * y.sumOf { it * it }) }; assertTrue("channel $c at $from: $best", best > 0.95) }
        assertTrue("$heard", heard > 2)
    }
    /** Real ones, when there's a folder of them outside the project. */
    @Test fun `real files`() { val dir = java.io.File(System.getenv("VGM_DIR") ?: "nothing"); org.junit.Assume.assumeTrue(dir.isDirectory)
        for (f in dir.listFiles()!!.filter { it.extension in listOf("vgm", "vgz") }.sorted()) { val g = VgmSong.read(f.readBytes(), f.nameWithoutExtension); println("VGM ${f.name}: ${g?.about()} | peak ${g?.let { pcm(it, 20) }?.maxOfOrNull { it.toInt() }}") } }

    companion object {
        /** Two seconds of two notes, 256 and 512 a second, each half a second, twice over. With [loop] it goes on at the second note of the second time. */
        fun file(tags: List<String>? = listOf("Two notes", "", "A game", "", "Game Boy", "", "Someone", "", "", "", ""), loop: Boolean = false): ByteArray {
            val b = java.io.ByteArrayOutputStream(); fun w(vararg v: Int) = v.forEach(b::write)
            fun reg(r: Int, v: Int) = w(0xB3, r - 0x10, v)
            fun half() { w(0x61, 21000 and 255, 21000 shr 8); w(0x62); w(0x7F, 0x7F, 0x7F); w(0x61, 267, 1); }
            reg(0x26, 0x80); reg(0x25, 0xFF); reg(0x24, 0x77); reg(0x11, 0x80); reg(0x12, 0xF0); w(0x67, 0x66, 0, 2, 0, 0, 0, 1, 2); var at = 0
            for (k in 0 until 4) { if (k == 3) at = b.size(); val f = if (k % 2 == 0) 1536 else 1792; reg(0x13, f and 255); reg(0x14, 0x80 or (f shr 8)); half() }
            w(0x66); return wrap(b.toByteArray(), if (loop) at else 0, tags) }
        fun wrap(body: ByteArray, loopAt: Int, tags: List<String>?): ByteArray { val text = tags?.joinToString("") { it + "\u0000" }?.toByteArray(Charsets.UTF_16LE); val head = 0x100
            val b = ByteBuffer.allocate(head + body.size + (text?.let { 12 + it.size } ?: 0)).order(ByteOrder.LITTLE_ENDIAN); b.put("Vgm ".toByteArray()); b.putInt(4, b.capacity() - 4); b.putInt(8, 0x161); b.putInt(0x34, head - 0x34); b.putInt(0x80, 4194304)
            if (loopAt > 0) b.putInt(0x1C, head + loopAt - 0x1C); b.position(head); b.put(body); if (text != null) { b.putInt(0x14, b.position() - 0x14); b.put("Gd3 ".toByteArray()).putInt(0x100).putInt(text.size).put(text) }; return b.array() }
    }
}
