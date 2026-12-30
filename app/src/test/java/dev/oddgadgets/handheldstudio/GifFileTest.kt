package dev.oddgadgets.handheldstudio

import org.junit.Assert.*
import org.junit.Test
import java.io.File

class GifFileTest {
    private fun all(g: GifFile) = ArrayList<IntArray>().also { l -> g.play { _, px -> l += px.copyOf(); true } }
    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }
    /** A 4 × 4 GIF of white, red, green and blue; every part says where it goes and what's in it, one dot per code. */
    private class Part(val x: Int, val y: Int, val w: Int, val h: Int, val px: List<Int>, val after: Int = 0, val clear: Int = -1, val laced: Boolean = false, val delay: Int = 10)
    private fun gif(vararg parts: Part): ByteArray { val o = java.io.ByteArrayOutputStream()
        o.write("GIF89a".toByteArray()); o.write(bytes(4, 0, 4, 0, 0x81, 0, 0, 255, 255, 255, 255, 0, 0, 0, 255, 0, 0, 0, 255))
        for (p in parts) { o.write(bytes(0x21, 0xF9, 4, p.after shl 2 or (if (p.clear >= 0) 1 else 0), p.delay, 0, maxOf(0, p.clear), 0, 0x2C, p.x, 0, p.y, 0, p.w, 0, p.h, 0, if (p.laced) 0x40 else 0, 2))
            // Clear before every dot: the codes stay three bits wide.
            val codes = p.px.flatMap { listOf(4, it) } + 5; var acc = 0; var have = 0; val d = ArrayList<Int>()
            for (c in codes) { acc = acc or (c shl have); have += 3; while (have >= 8) { d += acc and 255; acc = acc shr 8; have -= 8 } }; if (have > 0) d += acc
            o.write(d.size); d.forEach { o.write(it) }; o.write(0) }
        o.write(0x3B); return o.toByteArray() }
    private val W = 0xFFFFFFFF.toInt(); private val R = 0xFFFF0000.toInt(); private val G = 0xFF00FF00.toInt(); private val B = 0xFF0000FF.toInt()

    @Test fun `ours come back as they were`() { val rnd = java.util.Random(5)
        for (n in listOf(2, 4, 37, 200)) { val colors = IntArray(n) { 0xFF000000.toInt() or rnd.nextInt(0x1000000) }
            val frames = List(3) { IntArray(90 * 70) { colors[rnd.nextInt(n)] } }; val g = GifFile.of(Merge.gif(frames, 90, 70, 200))!!
            assertTrue(GifFile.looksLike(readUpTo(Merge.gif(frames, 90, 70, 200).inputStream(), GifFile.HEAD, short = true)))
            assertEquals(3, g.count); assertEquals(200, g.ms); all(g).forEachIndexed { i, px -> assertArrayEquals("$n colours, $i", frames[i], px) } } }

    @Test fun `parts go over, away or back to what was there`() {
        val red = Part(0, 0, 4, 4, List(16) { 1 }); val spot = { after: Int -> Part(1, 1, 2, 2, listOf(2, 3, 3, 2), after, clear = 3) }; val end = Part(0, 0, 1, 1, listOf(3))
        fun last(after: Int) = all(GifFile.of(gif(red, spot(after), end))!!)
        val spotted = IntArray(16) { when (it) { 5, 10 -> G; else -> R } }
        assertArrayEquals(spotted, last(1)[1]); assertArrayEquals(spotted.copyOf().also { it[0] = B }, last(1)[2])
        // Away: its whole part, see-through dots too. Nothing there is white.
        assertArrayEquals(IntArray(16) { when (it) { 0 -> B; 5, 6, 9, 10 -> W; else -> R } }, last(2)[2])
        assertArrayEquals(IntArray(16) { if (it == 0) B else R }, last(3)[2]) }

    @Test fun `rows out of order, and parts over the edge`() {
        // Four rows come as 0, 2, 1, 3.
        val g = all(GifFile.of(gif(Part(0, 0, 4, 4, listOf(0, 1, 2, 3).flatMap { c -> List(4) { c } }, laced = true), Part(3, 3, 2, 2, listOf(1, 2, 2, 2))))!!)
        assertArrayEquals(IntArray(16) { listOf(W, G, R, B)[it / 4] }, g[0]); assertEquals(R, g[1][15]) }

    @Test fun `how long a picture stays`() { fun ms(vararg d: Int) = GifFile.of(gif(*d.map { Part(0, 0, 1, 1, listOf(1), delay = it) }.toTypedArray()))!!.ms
        assertEquals(100, ms(0, 0)); assertEquals(20, ms(2, 2)); assertEquals(80, ms(8, 8, 200)) }

    @Test fun `damaged ones don't stop it`() { val rnd = java.util.Random(6)
        val whole = Merge.gif(List(3) { IntArray(40 * 30) { if (rnd.nextInt(3) == 0) W else B } }, 40, 30, 100)
        for (n in 0..whole.size) GifFile.of(whole.copyOf(n).copyOf(n))?.let { all(it) }
        repeat(4000) { val b = whole.copyOf(); repeat(1 + rnd.nextInt(4)) { b[rnd.nextInt(b.size)] = rnd.nextInt().toByte() }; GifFile.of(b)?.let { g -> if (g.w * g.h < 100_000) all(g) } }
        assertNull(GifFile.of(ByteArray(40))); assertNull(GifFile.of("GIF89a".toByteArray())) }

    @Test fun `photos of one GIF tell their shades together`() { val greys = listOf(0xFFFFFF, 0xAAAAAA, 0x555555, 0)
        // The first has only two shades: alone it's anybody's guess which.
        val a = ByteArray(128 * 112) { (it and 1).toByte() }; val b = ByteArray(128 * 112) { (it * 7 and 3).toByte() }; val pal = listOf(0xE0F8D0, 0x88C070, 0x346856, 0x081820)
        for (p in listOf(greys, pal)) { val r = GbExact.Reader(256, 224); for (f in listOf(a, b)) assertTrue(r.add(IntArray(256 * 224) { 0xFF000000.toInt() or p[f[it / 512 * 128 + it % 256 / 2].toInt()] }))
            val got = r.photos(listOf(pal))!!; assertArrayEquals(a, got[0].pixels); assertArrayEquals(b, got[1].pixels) } }

    @Test fun `Mario Paint's own come back in its colors`() {
        for (s in MarioPaint.Sheet.entries) { val frames = List(3) { k -> IntArray(s.w * s.h) { MarioPaint.argb(1 + (it / 5 + k) % 15) } }
            val r = GbExact.Reader(s.w * 2, s.h * 2); for (f in frames) assertTrue(r.add(IntArray(s.w * s.h * 4) { f[it / (s.w * 4) * s.w + it % (s.w * 2) / 2] }))
            r.photos()!!.forEachIndexed { i, p -> assertEquals(s.w, p.width); assertArrayEquals(frames[i], p.color!!.argb()) } } }

    /** GIFS=folder: each x.gif next to x.rgb, all its pictures as another program sees them. */
    @Test fun `the same as others read them`() { val dir = System.getenv("GIFS")?.let(::File); org.junit.Assume.assumeTrue(dir != null)
        for (f in dir!!.listFiles()!!.filter { it.name.endsWith(".gif") }.sorted()) { val rgb = File(f.path.replace(".gif", ".rgb")).readBytes(); val g = GifFile.of(f.readBytes())!!; val n = g.w * g.h; var bad = 0; var t = System.nanoTime()
            assertEquals(f.name, rgb.size, g.count * n * 3)
            g.play { i, px -> for (k in 0 until n) { val at = (i * n + k) * 3; if (px[k] and 0xFFFFFF != ((rgb[at].toInt() and 255 shl 16) or (rgb[at + 1].toInt() and 255 shl 8) or (rgb[at + 2].toInt() and 255))) bad++ }; true }
            println("GIF ${f.name} ${g.w}x${g.h} x${g.count} ${g.ms} ms, wrong dots $bad, ${(System.nanoTime() - t) / 1000000} ms"); assertEquals(f.name, 0, bad) } }
}
