package dev.oddgadgets.handheldstudio

import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class StereoViewsTest {
    private val w = 640; private val h = 480
    private fun tex(seed: Int): IntArray { val r = java.util.Random(seed.toLong()); val g = IntArray(100 * 80) { 40 + r.nextInt(170) }
        return IntArray(1000 * 480) { i -> val x = i % 1000 / 10f; val y = i / 1000 / 8f; val xi = x.toInt().coerceAtMost(98); val yi = y.toInt().coerceAtMost(58); val fx = x - xi; val fy = y - yi
            ((g[yi * 100 + xi] * (1 - fx) + g[yi * 100 + xi + 1] * fx) * (1 - fy) + (g[yi * 100 + 100 + xi] * (1 - fx) + g[yi * 100 + 101 + xi] * fx) * fy).toInt().coerceIn(0, 255) } }
    private val far = tex(1); private val near = tex(2)
    /** A wall that moves by +8 from eye to eye, with a box before it that moves by −24. */
    private fun seen(t: Float) = IntArray(w * h) { i -> val x = i % w; val y = i / w; val bx = x - Math.round(-24 * t)
        if (bx in 250 until 400 && y in 150 until 330) near[y * 1000 + bx + 100] else far[y * 1000 + x - Math.round(8 * t) + 100] }
    private fun rgb(a: IntArray) = IntArray(a.size) { -0x1000000 or a[it] * 0x10101 }

    @Test fun `a view between the eyes is what would have been seen there`() {
        val l = seen(0f); val r = seen(1f); val t0 = System.nanoTime()
        val m = StereoViews.match(l, r, w, h, 0, 0)
        println("VIEWS matched in ${(System.nanoTime() - t0) / 1_000_000} ms, sure ${m.sure}")
        assertTrue("${m.sure}", m.sure > 0.8f)
        for (t in listOf(0.25f, 0.5f, 0.75f)) {
            val v = StereoViews.view(rgb(l), rgb(r), w, h, m, 0, t); val want = seen(t)
            val off = IntArray(w * h) { abs((v[it] and 255) - want[it]) }; val wrong = off.count { it > 24 } / off.size.toFloat()
            println("VIEWS $t off ${off.average()} wrong $wrong"); assertTrue("$t: $wrong", wrong < 0.02f && off.average() < 3)
        }
    }
    @Test fun `eyes at different heights meet halfway`() {
        val l = seen(0f); val r = seen(1f).let { a -> IntArray(a.size) { i -> val y = i / w - 6; if (y < 0) 0 else a[y * w + i % w] } }
        val m = StereoViews.match(l, r, w, h, 0, 6); val v = StereoViews.view(rgb(l), rgb(r), w, h, m, 6, 0.5f); val want = seen(0.5f)
        val at = (10 * w until (h - 20) * w); val wrong = at.count { abs((v[it + 3 * w] and 255) - want[it]) > 24 } / at.count().toFloat()
        assertTrue("$wrong", wrong < 0.03f)
    }
    @Test fun `two pictures that have nothing to do with each other are not enough`() { val o = tex(9); val other = IntArray(w * h) { o[it % w + it / w * 1000] }
        val m = StereoViews.match(seen(0f), other, w, h, 0, 0); println("VIEWS strangers ${m.sure}"); assertTrue("${m.sure}", m.sure < StereoViews.ENOUGH)
    }
}
