package dev.oddgadgets.handheldstudio

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PicZoomTest {
    private fun same(a: Offset, b: Offset) { assertEquals(a.x, b.x, 0.02f); assertEquals(a.y, b.y, 0.02f) }
    private val spots = listOf(Offset(0f, 0f), Offset(320f, 0f), Offset(31f, 270f), Offset(160f, 140f), Offset(320f, 280f))

    @Test fun `what's between the fingers stays there`() {
        val z = PicZoom().apply { box = Size(320f, 280f) }; val at = Offset(200f, 90f); val dot = z.under(at)
        z.by(2.5f, about = at); same(dot, z.under(at)); z.by(1.7f, Offset(12f, -8f), at); same(dot, z.under(at + Offset(12f, -8f)))
        for (p in spots) same(p, z.shown(z.under(p)))
    }
    @Test fun `the picture never leaves the edge and never gets smaller`() {
        val z = PicZoom(16f).apply { box = Size(320f, 280f) }
        z.by(50f, Offset(9999f, -9999f)); assertEquals(16f, z.zoom, 0f); same(Offset(0f, 280f), z.under(Offset(0f, 280f)))
        for (p in spots) z.under(p).let { assertTrue("$it", it.x in -0.02f..320.02f && it.y in -0.02f..280.02f) }
        z.by(0.01f); assertFalse(z.on); same(Offset.Zero, z.pan)
    }
    @Test fun `the button goes in on a spot and all the way back`() {
        val z = PicZoom(16f).apply { box = Size(320f, 280f) }; val at = Offset(300f, 20f); val dot = z.under(at)
        z.toggle(at); assertEquals(6f, z.zoom, 0.001f); same(dot, z.under(at)); z.toggle(at); assertFalse(z.on); same(Offset.Zero, z.pan)
    }
}
