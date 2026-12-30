package dev.oddgadgets.handheldstudio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DrawTest {
    private fun blank(w: Int = 8, h: Int = 8) = ByteArray(w * h)

    @Test fun aPatternFillsOnlyItsDots() {
        val px = ByteArray(64) { if (it % 8 < 4) 1 else 2 }
        Draw.fill(px, 8, 8, 0, 0, 3, FramePattern.STRIPES)
        for (i in px.indices) assertEquals(if (i % 8 >= 4) 2 else if ((i % 8 + i / 8) % 6 == 0) 3 else 1, px[i].toInt())
        // In its own shade it would be invisible: the next one then.
        Draw.fill(px, 8, 8, 4, 0, 2, FramePattern.CHECKER)
        assertTrue(px.any { it.toInt() == 3 && true }); assertEquals(3, px[4 * 8 + 4].toInt())
    }

    @Test fun aTileCoversWhatItFills() {
        // A line down the middle: only the left is filled, in twos of 1 and 3 from the picture's corner; what's see-through in it stays.
        val tile = Draw.Stamp(2, 2, intArrayOf(1, 3, -1, 1), intArrayOf(5, 6, 0, 7)); val px = blank(); for (y in 0 until 8) px[y * 8 + 4] = 2
        Draw.fill(px, 8, 8, 1, 1, 0, tile = tile); assertEquals(listOf<Byte>(1, 3, 1, 3, 2, 0, 0, 0), px.take(8)); assertEquals(listOf<Byte>(0, 1, 0, 1, 2, 0, 0, 0), px.drop(8).take(8))
        // In colour: by how the picture looks, into what's drawn on it.
        val seen = IntArray(64) { if (it % 8 < 4) 9 else 8 }; val ink = Draw.fill(IntArray(64), seen, 8, 8, 0, 0, 3, FramePattern.NONE, tile, null)
        assertEquals(listOf(5, 6, 5, 6, 0, 0, 0, 0), ink.take(8)); assertEquals(listOf(0, 7, 0, 7, 0, 0, 0, 0), ink.drop(8).take(8)); assertEquals(9, seen[0])
        val p = Palettes.builtIn[1]; assertEquals(p.argb(1), Draw.fill(IntArray(64), seen, 8, 8, 0, 0, 3, FramePattern.NONE, tile, p)[0]); assertEquals(32, Draw.fill(IntArray(64), seen, 8, 8, 7, 7, 2, FramePattern.NONE, null, p).count { it == p.argb(2) })
        val dots = Draw.fill(IntArray(64), IntArray(64) { p.argb(3) }, 8, 8, 0, 0, 3, FramePattern.DOTS, null, p); assertEquals(4, dots.count { it != 0 }); assertEquals(p.argb(2), dots[9])
        assertTrue(Draw.fill(IntArray(64), seen, 8, 8, 9, 0, 3, FramePattern.NONE, null, p).all { it == 0 }); assertTrue(Draw.fill(blank(), 8, 8, -1, 0, 3).all { it.toInt() == 0 })
    }

    @Test fun lineHasNoGaps() {
        val px = Draw.line(blank(), 8, 8, 0, 0, 7, 3, 1, 3)
        assertEquals(3.toByte(), px[0]); assertEquals(3.toByte(), px[3 * 8 + 7])
        // One pixel per column on a shallow line.
        for (x in 0 until 8) assertEquals(1, (0 until 8).count { px[it * 8 + x] == 3.toByte() })
    }

    @Test fun fillStopsAtOtherShades() {
        val px = blank()
        for (y in 0 until 8) px[y * 8 + 4] = 2
        Draw.fill(px, 8, 8, 0, 0, 3)
        assertEquals(32, px.count { it == 3.toByte() }); assertEquals(0.toByte(), px[7])
    }

    @Test fun stampKeepsSeeThroughParts() {
        val s = Draw.Stamp(2, 1, intArrayOf(-1, 3))
        val px = Draw.stamp(ByteArray(4) { 1 }, 4, 1, s, 2, 0)
        assertEquals(listOf<Byte>(1, 1, 3, 1), px.toList())
    }

    @Test fun mirrorCopiesTheLeftHalf() {
        val px = byteArrayOf(1, 2, 0, 0)
        assertEquals(listOf<Byte>(1, 2, 2, 1), Draw.mirror(px, 4, 1, true).toList())
    }

    @Test fun enclosedLightPartsStay() {
        // A ring with a light middle: the outside goes see-through, the middle stays.
        val shades = intArrayOf(0, 0, 0, 0, 0, 0, 3, 3, 3, 0, 0, 3, 0, 3, 0, 0, 3, 3, 3, 0, 0, 0, 0, 0, 0)
        val out = Draw.seeThrough(5, 5, shades)
        assertEquals(-1, out[0]); assertEquals(0, out[12]); assertEquals(3, out[6])
    }

    /** Made-up banks 0x2C and 0x2D: a dot of [w] × [h] in the block of tiles that starts at [at]. */
    private fun ByteArray.dot(at: Int, tw: Int, x0: Int, y0: Int, w: Int, h: Int) { for (y in y0 until y0 + h) for (x in x0 until x0 + w) { val b = at + (y / 8 * tw + x / 8) * 16 + y % 8 * 2; this[b] = (this[b].toInt() or (0x80 shr (x % 8))).toByte() } }

    @Test fun cameraStampsAreWholeBlocks() {
        val two = ByteArray(0x8000)
        // Face parts reach over both of a block's tile rows.
        for (k in 0 until 63) two.dot(k * 128, 4, 5, 4, 20 + k % 3, 9)
        for (k in 0 until 6) two.dot(0x2000 + k * 400, 5, 2, 3, 35, 30)
        for (k in 0 until 14) two.dot(0x4000 + k * 256, 4, 1, 1, 29, 25)
        val l = CartStamps.find(two)
        assertEquals(63, l.size); assertEquals(20 to 9, l[0].w to l[0].h); assertEquals(21, l[1].w)
        assertEquals(List(6) { 35 to 30 } + List(14) { 29 to 25 }, CartPics.find(two).map { it.w to it.h })
        val back = CartStamps.decode(CartStamps.encode(l))
        assertEquals(l.size, back.size); assertTrue(back[3].px.contentEquals(l[3].px))
        // Something else in those banks: no stamps.
        assertTrue(CartStamps.find(ByteArray(0x8000) { 0x7F }).isEmpty()); assertTrue(CartPics.find(ByteArray(0x8000) { 0x7F }).isEmpty())
    }

    @Test fun nothingIsDrawnWhereTheScreenGoes() {
        val px = Draw.clear(ByteArray(16) { 3 }, 4, 1, 1, 3, 3)
        assertEquals(0.toByte(), px[5]); assertEquals(0.toByte(), px[10]); assertEquals(3.toByte(), px[0])
    }

    @Test fun textStampHasLettersAndAnEdge() {
        val s = Draw.textStamp("Hi", 3, outline = true)!!
        assertEquals(2 * PixelFont.ADVANCE - 1 + 2, s.w); assertEquals(PixelFont.H + 2, s.h)
        // Lower case falls back to the capitals; dark letters get a light edge; the rest stays see-through.
        assertEquals(true, s.px.any { it == 3 }); assertEquals(true, s.px.any { it == 0 }); assertEquals(true, s.px.any { it == -1 })
        assertEquals(null, Draw.textStamp("", 3, true))
        assertEquals(false, Draw.textStamp("A", 1, false)!!.px.any { it == 0 || it == 3 })
    }

    @Test fun ownStampsAreSquare() { Draw.OWN.forEach { assertEquals(it.w * it.h, it.px.size) } }

    /** A made-up symbols bank: a filled square, then hollow boxes; each comes out cut to its ink, its outside see-through. */
    @Test fun cameraSymbolsAreCutToTheirInk() {
        val bank = ByteArray(0x4000)
        fun put(g: Int, x: Int, y: Int) { val b = (CartSymbols.FIRST + g) * 64 + ((y / 8) * 2 + x / 8) * 16 + (y % 8) * 2
            bank[b] = (bank[b].toInt() or (0x80 shr (x % 8))).toByte(); bank[b + 1] = (bank[b + 1].toInt() or (0x80 shr (x % 8))).toByte() }
        for (y in 1 until 15) for (x in 1 until 15) put(0, x, y)
        for (g in 1 until 50) for (k in 0 until 8) { put(g, 4 + k, 4); put(g, 4 + k, 11); put(g, 4, 4 + k); put(g, 11, 4 + k) }
        val l = CartSymbols.find(bank)
        assertEquals(50, l.size)
        assertEquals(14, l[0].w); assertEquals(3, l[0].px[0])
        // The box: 8 × 8, black rim, white inside (not see-through: it's closed).
        assertEquals(8, l[1].w); assertEquals(8, l[1].h); assertEquals(3, l[1].px[0]); assertEquals(0, l[1].px[3 * 8 + 3])
        // Not the sheet we know: nothing.
        assertEquals(0, CartSymbols.find(ByteArray(0x4000)).size)
    }

    /** The camera's pictures: a slot every 0x1000 from bank 0x36; the two placeholders, plain fills and repeats are left out. */
    @Test fun cameraPicturesSkipPlaceholdersAndFills() {
        val banks = HashMap<Int, ByteArray>()
        fun slot(s: Int, shadeOf: (Int, Int) -> Int) {
            val b = banks.getOrPut(CartAlbum.FIRST_BANK + s / 4) { ByteArray(0x4000) }
            val tiles = GbPicture.encodeTiles(ByteArray(128 * 112) { i -> shadeOf(i % 128, i / 128).toByte() }, 128, 112)
            tiles.copyInto(b, (s % 4) * 0x1000)
        }
        // Each slot its own tiles of random shades.
        fun pattern(s: Int, x: Int, y: Int) = ((((s * 73856093) xor (((y / 8) * 16 + x / 8) * 19349663)) * -1640531535) ushr 28) and 3
        for (s in 0 until 32) slot(s) { x, y -> when (s) { 5 -> 3; 9 -> pattern(7, x, y); else -> pattern(s, x, y) } }
        val l = CartAlbum.find { banks[it] ?: ByteArray(0x4000) }
        // 32 − 2 placeholders − 1 fill (slot 5) − 1 repeat (slot 9 = slot 7) = 28.
        assertEquals(28, l.size)
        assertEquals(pattern(2, 0, 0).toByte(), l[0][0])
        assertTrue(CartAlbum.find { ByteArray(0x4000) }.isEmpty())
    }

    @Test fun onlyEmptyPagesAreOfferedAsPaper() {
        val w = CartAlbum.W; val h = CartAlbum.H
        val lined = ByteArray(w * h).also { for (y in 15 until h step 16) for (x in 4 until w) if (x % 8 < 4) it[y * w + x] = 3 }
        val upright = ByteArray(w * h).also { for (x in 15 until w step 16) for (y in 4 until h) if (y % 8 < 4) it[y * w + x] = 3 }
        val calendar = ByteArray(w * h).also { for (y in 0 until h) for (x in 0 until w) if (y % 16 == 15 || x % 16 == 15) it[y * w + x] = 3 }
        val face = ByteArray(w * h).also { for (y in 30 until 70) for (x in 40 until 80) it[y * w + x] = 3 }
        // Mostly white, with dark parts as long as a line.
        val doodle = ByteArray(w * h).also { for (k in 0 until 6) for (y in 0 until 4) for (x in 20 until 90) if (y % 3 == 0 || x % 5 == 0) it[(10 + k * 17 + y) * w + x] = 3; for (y in 20 until 60) for (x in 95 until 125) it[y * w + x] = 3 }
        val sky = ByteArray(w * h) { ((it % w + it / w) % 4).toByte() }; val night = ByteArray(w * h) { 3 }
        assertEquals(listOf(lined, upright, calendar).map { it.contentHashCode() }, CartAlbum.pages(listOf(lined, face, doodle, upright, sky, calendar, night, ByteArray(w * h))).map { it.contentHashCode() })
    }

    @Test fun `in full colour it lands on the same pixels as in shades`() {
        val pal = Palette("x", listOf(0x111111, 0x222222, 0x333333, 0x444444)); val s = Draw.OWN[2]
        val grey = Draw.line(Draw.stamp(ByteArray(900) { 9 }, 30, 30, s, 12, 14, 2), 30, 30, 1, 28, 27, 20, 3, 1)
        val color = Draw.line(Draw.stamp(IntArray(900), 30, 30, s, 12, 14, 2, pal), 30, 30, 1, 28, 27, 20, 3, pal.argb(1))
        for (i in grey.indices) assertEquals(if (grey[i].toInt() == 9) 0 else pal.argb(grey[i].toInt()), color[i])
    }
}
