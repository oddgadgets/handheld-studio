package dev.oddgadgets.handheldstudio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class FrameGrowTest {
    private fun frame(w: Int = 160, h: Int = 144, at: (Int, Int) -> Int) = IntArray(w * h) { at(it % w, it / w) }
    private fun out(x: Int, y: Int) = x < 16 || y < 16 || x >= 144 || y >= 128

    @Test fun `one photo's size stays as it is`() { val f = frame { x, y -> x * y }; assertSame(f, FrameGrow.grow(f, 160, 144, 16, 16, 128, 112)) }

    @Test fun `corners stay, whatever the size`() {
        val f = frame { x, y -> x * 1000 + y }
        for ((nw, nh) in listOf(300 to 112, 128 to 500, 341 to 117, 129 to 113, 1000 to 300)) { val g = FrameGrow.grow(f, 160, 144, 16, 16, nw, nh); val w = nw + 32; val h = nh + 32
            assertEquals(w * h, g.size)
            for (y in 0 until 16) for (x in 0 until 16) { assertEquals(f[y * 160 + x], g[y * w + x]); assertEquals(f[y * 160 + 144 + x], g[y * w + w - 16 + x])
                assertEquals(f[(128 + y) * 160 + x], g[(h - 16 + y) * w + x]); assertEquals(f[(128 + y) * 160 + 144 + x], g[(h - 16 + y) * w + w - 16 + x]) }
            for (y in 16 until h - 16) for (x in 16 until w - 16) assertEquals("the middle is free", 0, g[y * w + x]) }
    }

    @Test fun `a pattern goes on without a seam`() {
        val dots = { x: Int, y: Int -> if (x % 8 < 3 && y % 8 < 4) 1 else 2 }
        val f = frame { x, y -> if (out(x, y)) dots(x, y) else 0 }
        for (n in listOf(8, 64, 200, 360)) { val w = 160 + n; val g = FrameGrow.grow(f, 160, 144, 16, 16, 128 + n, 112); for (y in 0 until 144) for (x in 0 until w) if (y < 16 || y >= 128) assertEquals("$n at $x $y", dots(x, y), g[y * w + x]) }
        val g = FrameGrow.grow(f, 160, 144, 16, 16, 128, 112 + 88); for (y in 0 until 232) for (x in 0 until 16) assertEquals(dots(x, y), g[y * 160 + x])
    }

    @Test fun `a drawing on a plain side isn't repeated, and stays in the middle`() {
        // A sign in the middle of the top, on one color.
        val f = frame { x, y -> if (!out(x, y)) 0 else if (y in 3..12 && x in 60..99) x * 7 + y else 5 }
        val w = 160 + 333; val g = FrameGrow.grow(f, 160, 144, 16, 16, 128 + 333, 112)
        assertEquals(400, (0 until 16 * w).count { g[it] != 5 }); assertTrue((0 until 16 * w).filter { g[it] != 5 }.map { it % w }.let { it.max() - it.min() == 39 && it.min() in 60 + 160..60 + 174 })
    }

    @Test fun `what reaches over the photo's edge comes along`() {
        val f = frame { x, y -> if (out(x, y)) 5 or (255 shl 24) else if (x < 24 && y < 24) 9 or (255 shl 24) else 0 }
        val g = FrameGrow.grow(f, 160, 144, 16, 16, 300, 112, true); assertEquals(64, g.count { it and 255 == 9 }); assertEquals(9, g[20 * 332 + 20] and 255)
    }
}
