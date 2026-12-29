package dev.oddgadgets.handheldstudio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ColorCombineTest {
    private fun px(v: Int) = ByteArray(4) { v.toByte() }

    @Test fun lightRedOnlyIsRed() {
        // Bright through the red filter (0 = lightest), dark through green and blue.
        val c = ColorCombine.combine(px(0), px(3), px(3))[0]
        assertEquals(0xFFFF0000.toInt(), c)
    }

    @Test fun allLightIsWhiteAllDarkIsBlack() {
        assertEquals(0xFFFFFFFF.toInt(), ColorCombine.combine(px(0), px(0), px(0))[0])
        assertEquals(0xFF000000.toInt(), ColorCombine.combine(px(3), px(3), px(3))[0])
    }

    @Test fun middleShadesStepEvenly() {
        assertEquals(0xFFAAAAAA.toInt(), ColorCombine.combine(px(1), px(1), px(1))[0])
        assertEquals(0xFF555555.toInt(), ColorCombine.combine(px(2), px(2), px(2))[0])
    }

    @Test fun brightnessPhotoSetsTheLevelOfAGrey() {
        // A mid grey from the filters, but the unfiltered photo says white: the grey becomes white.
        assertEquals(0xFFFFFFFF.toInt(), ColorCombine.combine(px(2), px(2), px(2), px(0))[0])
    }

    @Test fun `ways to lay the unfiltered shot over the colors`() {
        val all = ByteArray(16) { (it / 4).toByte() }; val l = ByteArray(16) { (it % 4).toByte() }; val dark = ByteArray(16) { 3 }; val g = FloatArray(4) { 1f }
        fun red(m: ColorCombine.Mix, under: ByteArray = all, over: ByteArray = l) = ColorCombine.combine(under, dark, dark, over, g, m).map { it shr 16 and 255 }
        // White over a color with Multiply, and black with Screen, leave it as it was.
        val plain = ColorCombine.combine(all, dark, dark).map { it shr 16 and 255 }
        assertEquals(plain, red(ColorCombine.Mix.MULTIPLY, over = ByteArray(16))); assertEquals(plain, red(ColorCombine.Mix.SCREEN, over = dark))
        assertEquals(List(16) { 0 }, red(ColorCombine.Mix.MULTIPLY, over = dark)); assertEquals(List(16) { 255 }, red(ColorCombine.Mix.SCREEN, over = ByteArray(16)))
        for (m in ColorCombine.Mix.entries.drop(1)) { val out = red(m); for (row in 0 until 4) for (k in 0 until 3) { assertTrue("$m lighter shot, lighter picture", out[row * 4 + k] >= out[row * 4 + k + 1]); assertTrue("$m", out[k * 4 + row] >= out[k * 4 + 4 + row]) } }
        for (m in listOf(ColorCombine.Mix.OVERLAY, ColorCombine.Mix.SOFT)) { val out = red(m); assertEquals("$m keeps white", 255, out[0]); assertEquals("$m keeps black", 0, out[15]) }
    }

    @org.junit.Test fun shiftMovesAndFillsFromTheEdge() {
        // 3 × 2: rows 0 1 2 / 3 0 1 (shades), moved right by one: the left column repeats.
        val px = byteArrayOf(0, 1, 2, 3, 0, 1)
        org.junit.Assert.assertArrayEquals(byteArrayOf(0, 0, 1, 3, 3, 0), ColorCombine.shift(px, 3, 2, 1, 0))
        org.junit.Assert.assertArrayEquals(byteArrayOf(3, 0, 1, 3, 0, 1), ColorCombine.shift(px, 3, 2, 0, -1))
        org.junit.Assert.assertSame(px, ColorCombine.shift(px, 3, 2, 0, 0))
    }

    @org.junit.Test fun bestShiftFindsTheMoveEvenWhenBrighter() {
        val w = 64; val h = 56
        // A made-up picture with shapes, so only one move fits.
        val ref = ByteArray(w * h) { i -> val x = i % w; val y = i / w; (((x / 5) * 7 + (y / 3) * 3 + (x * y) / 17) % 4).toByte() }
        val moved = ColorCombine.shift(ref, w, h, -3, 2)
        val brighter = ByteArray(moved.size) { (moved[it] + 1).coerceAtMost(3).toByte() }
        org.junit.Assert.assertEquals(3 to -2, ColorCombine.bestShift(moved, ref, w, h))
        org.junit.Assert.assertEquals(3 to -2, ColorCombine.bestShift(brighter, ref, w, h))
        org.junit.Assert.assertEquals(0 to 0, ColorCombine.bestShift(ref, ref, w, h))
    }

    @Test fun `a drawing covers the photo, moves with it and goes into merges`() {
        val px = ByteArray(16) { (it % 4).toByte() }; val c = ColorCombine.Layers(4, 4, listOf(px, px, px, null)); val red = 0xFFFF0000.toInt()
        val d = c.drawn(IntArray(16).also { it[5] = red })
        for (i in 0 until 16) assertEquals(if (i == 5) red else c.argb()[i], d.argb()[i])
        assertEquals(null, c.drawn(IntArray(16)).over); assertEquals(true, c.flat() === c)
        assertEquals(red, d.moved(1, 1).argb()[10]); assertEquals(1, d.moved(1, 1).over!!.count { it != 0 }); assertEquals(0, d.moved(3, 0).over!!.count { it != 0 })
        assertEquals(listOf(red, 0, 0, 0), d.cut(intArrayOf(1, 1, 3, 3)).over!!.toList())
        // Only the three photos: red is one of their colours, the rest is as it was.
        val f = d.flat(); assertEquals(null, f.over); assertEquals(d.argb().toList(), f.argb().toList())
        fun photo(l: ColorCombine.Layers) = CameraSave.Photo(0, -1, 4, 4, l.grey(), deleted = false, empty = false, color = l)
        val both = ColorCombine.perChannel(listOf(photo(d), photo(c))) { l -> Triple(l[0], 4, 4) }!!
        assertEquals(red, both.argb()[5])
    }
}
