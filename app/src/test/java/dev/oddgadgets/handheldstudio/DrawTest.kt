package dev.oddgadgets.handheldstudio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DrawTest {
    private fun blank(w: Int = 8, h: Int = 8) = IntArray(w * h)
    private fun job(w: Int, h: Int, px: ByteArray = ByteArray(w * h), color: ColorCombine.Layers? = null, keep: (ByteArray, IntArray?) -> Unit = { _, _ -> }) = Draw.Job(w, h, px, "Draw", "Keep", color = color, keep = keep)

    @Test fun aPatternFillsOnlyItsDots() {
        val seen = IntArray(64) { if (it % 8 < 4) 1 else 2 }
        val px = Draw.fill(blank(), seen, 8, 8, 0, 0, 3, FramePattern.STRIPES)
        for (i in px.indices) assertEquals(if (i % 8 < 4 && (i % 8 + i / 8) % 6 == 0) 3 else 0, px[i])
        // In what's there already it would be invisible: the other one then.
        val dots = Draw.fill(blank(), seen, 8, 8, 4, 0, 2, FramePattern.CHECKER, 3); assertTrue(dots.any { it == 3 } && dots.none { it == 2 }); assertEquals(3, dots[4 * 8 + 4])
    }

    @Test fun aTileCoversWhatItFills() {
        // A line down the middle: only the left is filled, in twos from the picture's corner; what's see-through in it stays.
        val tile = Draw.Stamp(2, 2, intArrayOf(1, 3, -1, 1), intArrayOf(5, 6, 0, 7)); val seen = IntArray(64) { if (it % 8 == 4) 2 else 1 }
        val px = Draw.fill(blank(), seen, 8, 8, 1, 1, 0, tile = tile, colors = tile.argb); assertEquals(listOf(5, 6, 5, 6, 0, 0, 0, 0), px.take(8)); assertEquals(listOf(0, 7, 0, 7, 0, 0, 0, 0), px.drop(8).take(8))
        assertTrue(Draw.fill(blank(), seen, 8, 8, 9, 0, 3).all { it == 0 }); assertTrue(Draw.fill(blank(), seen, 8, 8, -1, 0, 3).all { it == 0 })
    }

    @Test fun lineHasNoGaps() {
        val px = Draw.line(blank(), 8, 8, 0, 0, 7, 3, 1, 3)
        assertEquals(3, px[0]); assertEquals(3, px[3 * 8 + 7])
        // One pixel per column on a shallow line.
        for (x in 0 until 8) assertEquals(1, (0 until 8).count { px[it * 8 + x] == 3 })
        // A small pen is a square, a big one round.
        assertEquals(9, Draw.line(IntArray(400), 20, 20, 9, 9, 9, 9, 3, 1).sum()); val big = Draw.line(IntArray(400), 20, 20, 9, 9, 9, 9, 8, 1); assertTrue(big.sum() in 45..60); assertEquals(8, (0 until 20).count { x -> (0 until 20).any { big[it * 20 + x] == 1 } })
    }

    @Test fun shapesGoFromCornerToCorner() {
        fun on(t: Draw.Tool, size: Int, full: Boolean, vararg at: Int) = Draw.shape(IntArray(400), 20, 20, t, at[0], at[1], at[2], at[3], size, full, 1)
        val box = on(Draw.Tool.BOX, 1, false, 12, 9, 3, 4); assertEquals(2 * 10 + 2 * 4, box.sum()); assertEquals(1, box[4 * 20 + 3]); assertEquals(1, box[9 * 20 + 12]); assertEquals(0, box[5 * 20 + 4])
        assertEquals(60, on(Draw.Tool.BOX, 1, true, 3, 4, 12, 9).sum()); assertEquals(60 - 6 * 2, on(Draw.Tool.BOX, 2, false, 3, 4, 12, 9).sum())
        // A circle is closed (what's inside can't be filled out of it) and the same both ways round.
        for ((x, y) in listOf(16 to 16, 17 to 9, 5 to 18)) { val c = on(Draw.Tool.CIRCLE, 1, false, 2, 2, x, y); val out = Draw.fill(IntArray(400), c, 20, 20, 0, 0, 5); assertEquals(0, out[(2 + y) / 2 * 20 + (2 + x) / 2])
            for (i in c.indices) if (i % 20 in 2..x && i / 20 in 2..y) assertEquals(c[i], c[i / 20 * 20 + 2 + x - i % 20]); assertTrue(on(Draw.Tool.CIRCLE, 1, true, 2, 2, x, y).sum() > c.sum()) }
        // Off the edge, or a single dot: no trouble.
        on(Draw.Tool.CIRCLE, 3, false, 0, 0, 19, 19); assertEquals(1, on(Draw.Tool.CIRCLE, 1, false, 5, 5, 5, 5).sum())
    }

    @Test fun sprayStaysInItsCircle() {
        val r = kotlin.random.Random(5); val px = IntArray(1600); repeat(200) { Draw.spray(px, 40, 40, 20, 20, 12, 1, r) }
        assertTrue(px.sum() > 60); for (i in px.indices) if (px[i] != 0) assertTrue(Math.hypot(i % 40 - 20.0, i / 40 - 20.0) <= 6.8)
        Draw.spray(px, 40, 40, 0, 39, 20, 1, r)
    }

    @Test fun fillStopsAtOtherShades() {
        val seen = IntArray(64) { if (it % 8 == 4) 2 else 1 }; val px = Draw.fill(blank(), seen, 8, 8, 0, 0, 3)
        assertEquals(32, px.count { it == 3 }); assertEquals(0, px[7])
    }

    @Test fun stampKeepsSeeThroughParts() {
        val px = Draw.stamp(IntArray(4) { 1 }, 4, 1, Draw.Stamp(2, 1, intArrayOf(-1, 3)), 2, 0, 1, intArrayOf(0, 4))
        assertEquals(listOf(1, 1, 4, 1), px.toList())
    }

    @Test fun mirrorCopiesTheLeftHalf() { assertEquals(listOf(0, 0, 2, 1), Draw.mirror(IntArray(4), intArrayOf(1, 2, 9, 9), 4, 1, true).toList()); assertEquals(listOf(0, 0, 1, 2), Draw.mirror(IntArray(4), intArrayOf(1, 2, 9, 9), 2, 2, false).toList()) }

    @Test fun aStampTurnsAndFlips() {
        val s = Draw.Stamp(3, 2, intArrayOf(0, 1, 2, 3, -1, 0), intArrayOf(10, 11, 12, 13, 0, 15))
        assertEquals(listOf(2, 1, 0, 0, -1, 3), s.flipped(true).px.toList()); assertEquals(listOf(13, 0, 15, 10, 11, 12), s.flipped(false).argb!!.toList())
        val t = s.turned(); assertEquals(2 to 3, t.w to t.h); assertEquals(listOf(3, 0, -1, 1, 0, 2), t.px.toList()); assertEquals(s.px.toList(), t.turned().turned().turned().px.toList())
        // Letters in a colour of your own, their edge the one that shows.
        val hi = Draw.textStamp("Hi", 3, outline = true)!!; for ((c, edge) in listOf(0xFFFFEE00.toInt() to Draw.BLACK, 0xFF100060.toInt() to Draw.WHITE)) assertEquals(setOf(0, c, edge), hi.inked(c, 3).argb!!.toSet())
    }

    @Test fun everyWipeEndsWithNothing() { for (w in Draw.Wipe.entries) { val t = (0 until 40 * 30).map { w.at(it, 40, 30) }; assertTrue(w.name, t.all { it in 0f..1f }); assertTrue(w.name, t.max() > 0.8f && t.min() < 0.15f) } }

    /** The rubber brings back what was under it; a grey photo goes into colour as it looks, and back with one Undo. */
    @Test fun aSheetKeepsThePhotoUnderIt() {
        val photo = ByteArray(64) { (it % 4).toByte() }; var got: Pair<ByteArray, IntArray?>? = null; val s = Sheet(job(8, 8, photo) { p, o -> got = p to o }); val pal = Palettes.builtIn[1]
        fun line(y: Int, ink: Int) { s.push(); s.now = s.inked(s.now, Draw.line(s.top(s.now), 8, 8, 0, y, 7, y, 1, ink)) }
        line(2, 4); s.keep(); assertTrue(got!!.second == null && (0 until 64).all { got!!.first[it].toInt() == if (it / 8 == 2) 3 else photo[it].toInt() })
        s.push(); s.now = s.lay(s.now, Draw.line(s.now.over.copyOf(), 8, 8, 0, 2, 3, 2, 1, 0), emptyList()); s.keep(); assertEquals(listOf<Byte>(0, 1, 2, 3, 3, 3, 3, 3), got!!.first.toList().subList(16, 24))
        val looked = s.argb(s.now, pal); s.intoColor(pal); assertTrue(s.color); assertEquals(looked.toList(), s.argb(s.now, Palettes.builtIn[0]).toList())
        line(5, 0xFF123456.toInt()); s.keep(); assertTrue(got!!.first.contentEquals(photo)); assertEquals(0xFF123456.toInt(), got!!.second!![40]); assertEquals(looked[0], got!!.second!![0])
        s.undo(); s.undo(); assertTrue(!s.color); s.redo(); assertTrue(s.color)
    }

    /** A piece lifted off lands where it was; cut out it leaves paper, or the photo when only the drawing was taken. */
    @Test fun aPieceLiesWhereItWas() {
        val s = Sheet(job(10, 8)); s.push(); s.now = s.inked(s.now, Draw.shape(s.top(s.now), 10, 8, Draw.Tool.BOX, 2, 1, 6, 5, 1, false, 4)); val was = s.now.over.toList()
        val p = s.piece(6, 5, 2, 1, cut = true, drawn = true)!!; assertEquals(5 to 5, p.s.w to p.s.h); assertEquals(-1, p.s.px[12]); assertEquals(was, s.now.over.toList()); assertTrue(s.now.base.all { it == 0 })
        s.push(); s.now = s.lay(s.now, laid = listOf(p.to(x = p.x + 2))); assertEquals(0, s.now.over[12]); assertEquals(4, s.now.over[14]); s.undo(); s.undo()
        assertEquals(null, s.piece(8, 0, 9, 2, cut = false, drawn = true)); s.piece(2, 1, 6, 5, cut = false, drawn = false)!!.let { assertEquals(0, it.s.px[12]) }
        val l = listOf(p.s, Draw.Stamp(2, 1, intArrayOf(-1, 2), intArrayOf(0, -5))); val back = MyStamps.decode(MyStamps.encode(l)); assertEquals(l.map { Triple(it.w, it.px.toList(), it.argb?.toList()) }, back.map { Triple(it.w, it.px.toList(), it.argb?.toList()) }); assertTrue(MyStamps.decode(byteArrayOf(9, 9, 9, 9)).isEmpty())
    }

    /** A stroke after a stamp stays over it when the stamp moves, on a grey photo too. */
    @Test fun strokesLieOverStampsInShades() {
        val s = Sheet(job(12, 12)); val dot = Draw.Stamp(3, 3, IntArray(9) { 2 }); s.push(); s.now = s.lay(s.now, laid = listOf(Laid(dot, 5, 5, 1, null)))
        s.push(); s.now = s.inked(s.now, Draw.line(s.top(s.now), 12, 12, 0, 5, 11, 5, 1, 4)); assertEquals(4, s.now.over[5 * 12 + 5]); assertEquals(3, s.now.over[4 * 12 + 5])
        s.now = s.lay(s.now, laid = s.now.laid.map { if (it.ink == null) it.to(x = 9) else it }); assertEquals(4, s.now.over[5 * 12 + 9]); assertEquals(0, s.now.over[4 * 12 + 5]); assertEquals(3, s.now.over[4 * 12 + 9])
    }

    @Test fun coloursGoRoundAndBack() {
        for (c in listOf(0xFF000000, 0xFFFFFFFF, 0xFFFF0000, 0xFF00FF00, 0xFF0000FF, 0xFF7B3F9A, 0xFF10C0B0, 0xFFC5C5C5).map { it.toInt() }) { val (h, s, v) = Hsv.of(c); assertEquals(Hsv.text(c), Hsv.text(Hsv.argb(h, s, v))); assertEquals(c, Hsv.read(Hsv.text(c))) }
        assertEquals(0xFFAABBCC.toInt(), Hsv.read("abc")); assertEquals(null, Hsv.read("#12345")); assertEquals(null, Hsv.read("#GG0000"))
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
}
