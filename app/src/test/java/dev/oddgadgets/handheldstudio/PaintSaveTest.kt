package dev.oddgadgets.handheldstudio

import org.junit.Assert.*
import org.junit.Test

class PaintSaveTest {
    private val r = java.util.Random(11)
    private fun noise(n: Int) = ByteArray(n) { (1 + r.nextInt(15)).toByte() }
    /** A few flat shapes, the way people draw. */
    private fun flat(w: Int, h: Int, turn: Int = 0) = ByteArray(w * h) { i -> val x = i % w; val y = i / w; (if ((x - w / 2) * (x - w / 2) + (y - h / 2) * (y - h / 2) < h * h / 9) 1 + turn % 15 else if (y > h * 3 / 4) 5 else 0).toByte() }
    /** A save with a song, an animation of six and settings in front of it. */
    private fun save(): ByteArray { val d = MarioPaintTest.blank(); for (i in 0 until 0x240) d[0xB800 + i] = (if (i % 2 == 0) 1 + i % 13 else i / 2 % 15).toByte(); d[0xBA46] = 3
        d[0x5FFC] = 1; d[0x5FFE] = 7; for (i in 0 until 6) MarioPaintTest.dot(d, 0, 12 + i % 3 * 80 + i, 4 + i / 3 * 88, 1); MarioPaintTest.dot(d, 0x6000, 9, 9, 7)
        return MarioPaintTest.pack(d).also { for (i in 0 until 0x7C6) it[i] = (i * 7).toByte() } }
    private fun numbers(l: ColorCombine.Layers) = ByteArray(l.over!!.size) { MarioPaint.number(l.over!![it]).let { n -> if (l.over!![it] == 0) 0 else n }.toByte() }

    @Test fun `a drawing goes in, the rest stays`() {
        val was = save(); val d0 = MarioPaint.unpack(was)!!
        for (px in listOf(noise(248 * 168), flat(248, 168), ByteArray(248 * 168) { 12 }, ByteArray(248 * 168) { (12 + (it / 3 + it / 248) % 4).toByte() })) {
            val out = PaintSave.write(was, px)!!; assertEquals(0x8000, out.size); val s = MarioPaint.read(out)!!
            assertArrayEquals(px, numbers(s.drawing!!)); assertEquals(6, s.frames.size); assertEquals(166, s.ms); val d = MarioPaint.unpack(out)!!
            for (i in (0 until 0x6000) + (0xB800 until 0xBA52)) assertEquals(d0[i], d[i]); for (i in 0 until 0x7C2) assertEquals(was[i], out[i]) }
    }
    @Test fun `an animation of four, six or nine goes in, the drawing and song stay`() {
        val was = save(); val d0 = MarioPaint.unpack(was)!!
        for (sheet in MarioPaint.Sheet.entries) for (busy in listOf(false, true)) { val f = List(sheet.count) { if (busy && it % 2 == 0) noise(sheet.w * sheet.h) else flat(sheet.w, sheet.h, it) }
            val out = PaintSave.write(was, moving = PaintSave.Moving(sheet, f, 120))!!; val s = MarioPaint.read(out)!!; assertEquals(sheet.count, s.frames.size); assertEquals(116, s.ms); assertNotNull(s.drawing)
            s.frames.forEachIndexed { i, l -> assertEquals(sheet.w, l.width); assertEquals(sheet.h, l.height); assertArrayEquals(f[i], numbers(l)) }
            val d = MarioPaint.unpack(out)!!; for (i in 0x6000 until 0xBA52) assertEquals(d0[i], d[i]) }
    }
    @Test fun `too much is said, and fits without the other one`() {
        val full = PaintSave.write(save(), moving = PaintSave.Moving(MarioPaint.Sheet.FOUR, List(4) { noise(120 * 80) }, 100))!!; val px = noise(248 * 168)
        assertNull(PaintSave.write(full, px)); val out = PaintSave.write(full, px, alone = true)!!; assertTrue(MarioPaint.read(out)!!.let { it.frames.isEmpty() && numbers(it.drawing!!).contentEquals(px) })
        val m = PaintSave.Moving(MarioPaint.Sheet.FOUR, List(4) { noise(120 * 80) }, 100); assertNull(PaintSave.write(out, moving = m)); assertTrue(MarioPaint.read(PaintSave.write(out, moving = m, alone = true)!!)!!.let { it.drawing == null && it.frames.size == 4 })
        try { PaintSave.write(ByteArray(0x8000), px); fail() } catch (e: java.io.IOException) { assertEquals("That's not a Mario Paint save.", e.message) }
    }
    @Test fun `as big as the file was, every copy of it alike`() {
        val was = save(); val px = flat(248, 168); val one = PaintSave.write(was, px)!!
        assertArrayEquals(one + one, PaintSave.write(was + was, px)); assertArrayEquals(one + ByteArray(0x8000) { -1 }, PaintSave.write(was + ByteArray(0x8000) { -1 }, px))
        assertArrayEquals(ByteArray(512) { 3 } + one, PaintSave.write(ByteArray(512) { 3 } + was, px)); assertArrayEquals(one + ByteArray(16) { 9 }, PaintSave.write(was + ByteArray(16) { 9 }, px))
    }
    @Test fun `every speed goes in and comes out the same`() { val f = List(4) { flat(120, 80, it) }
        for (n in MarioPaint.STAYS.map { it * 1000 / 60 }) assertEquals(n, MarioPaint.read(PaintSave.write(save(), moving = PaintSave.Moving(MarioPaint.Sheet.FOUR, f, n))!!)!!.ms) }
    @Test fun `any number of pictures finds its places`() {
        assertEquals(listOf(4, 6, 4, 6, 6, 9, 9, 9, 9, 9), (2..11).map { PaintSave.sheet(it).count })
        assertEquals(listOf(0, 1, 0, 1) to 100, PaintSave.picks(2, 4, 100)); assertEquals(listOf(0, 0, 1, 2, 3, 4) to 83, PaintSave.picks(5, 6, 100)); assertEquals(listOf(0, 2, 4, 6, 8, 10, 12, 14, 16) to 200, PaintSave.picks(18, 9, 100))
    }
    @Test fun `a photo in the game's colours`() {
        val g = PaintSave.still(byteArrayOf(0, 1, 2, 3), 2, 2); assertFalse(PaintSave.others(g.argb)); for (mixed in listOf(true, false)) assertArrayEquals(byteArrayOf(12, 15, 14, 13), PaintSave.colors(g.argb, 2, mixed))
        assertArrayEquals(g.argb, PaintSave.turned(g, 4).argb); assertArrayEquals(byteArrayOf(14, 12, 13, 15), PaintSave.colors(PaintSave.turned(g, 1).argb, 2, false))
        // Twice as big with one dot round it; half as big is all of it together.
        val big = PaintSave.placed(g, 6, 6, 2f, 1f, 1f); assertEquals(0, big[0]); assertEquals(g.argb[0], big[7]); assertEquals(g.argb[3], big[4 * 6 + 4]); assertEquals(20, big.count { it == 0 })
        val c = PaintSave.placed(PaintSave.Still(2, 2, intArrayOf(-1, -1, 0xFF000000.toInt(), 0xFF000000.toInt())), 1, 1, 0.5f, 0f, 0f)[0]; assertEquals(127, c and 255)
        // A grey the game hasn't: flat it's one colour, mixed about as light as it was.
        val grey = IntArray(64 * 64) { 0xFF646464.toInt() }; assertEquals(1, PaintSave.colors(grey, 64, false).distinct().size); assertEquals(100.0, PaintSave.colors(grey, 64, true).map { GbExact.luma(MarioPaint.argb(it.toInt())) }.average(), 6.0)
        assertTrue(PaintSave.colors(IntArray(64 * 64) { 0xFF000000.toInt() or (it / 16) * 0x10101 }, 64, true).all { it >= 12 })
        assertEquals(-1, PaintSave.shown(byteArrayOf(0))[0]); assertTrue(PaintSave.others(grey))
    }
    @Test fun `a drawing out of a save goes back in as it was`() { val px = flat(248, 168, 3); val back = PaintSave.still(MarioPaint.read(PaintSave.write(save(), px)!!)!!.drawing!!)
        val a = PaintSave.placed(back, 248, 168, 1f, 0f, 0f); assertFalse(PaintSave.others(a)); assertArrayEquals(px, PaintSave.colors(a, 248, false)) }
    /** Out of real saves, for the game's own code to look at (never in the project). */
    @Test fun `real saves`() { val dir = java.io.File(System.getenv("MARIO_PAINT_SAVES") ?: "nothing"); org.junit.Assume.assumeTrue(dir.isDirectory); val out = java.io.File(dir, "made").apply { mkdirs() }
        for (f in dir.listFiles()!!.filter { it.name.endsWith(".srm") }.sorted()) { val b = f.readBytes(); val name = f.name.removeSuffix(".srm")
            fun say(what: String, s: ByteArray?) { println("SAVE $name $what ${s?.let { (it[0x7FE].toInt() and 255 or (it[0x7FF].toInt() and 255 shl 8)) - 0x800 } ?: "too much"}"); s?.let { java.io.File(out, "$name-$what.srm").writeBytes(it) } }
            say("was", b); val photo = IntArray(248 * 168) { i -> val x = i % 248; val y = i / 248; val p = { v: Double -> (128 + 120 * v).toInt().coerceIn(0, 255) }; 0xFF000000.toInt() or (p(Math.sin(x / 31.0 + y / 50.0)) shl 16) or (p(Math.cos(y / 23.0)) shl 8) or p(Math.sin((x - y) / 40.0)) }
            val t = System.nanoTime(); say("mixed", PaintSave.write(b, PaintSave.colors(photo, 248, true))); println("SAVE took ${(System.nanoTime() - t) / 1000000} ms"); say("flat", PaintSave.write(b, PaintSave.colors(photo, 248, false))); say("noise", PaintSave.write(b, noise(248 * 168)))
            for (s in MarioPaint.Sheet.entries) say("moving${s.count}", PaintSave.write(b, moving = PaintSave.Moving(s, List(s.count) { flat(s.w, s.h, it) }, 200)))
            say("both", PaintSave.write(b, noise(248 * 168), PaintSave.Moving(MarioPaint.Sheet.NINE, List(9) { flat(72, 48, it) }, 50))) } }
}
