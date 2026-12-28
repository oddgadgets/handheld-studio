package dev.oddgadgets.handheldstudio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ClipTest {
    @Test fun `small pictures grow by whole times, big ones shrink to fit`() {
        assertEquals(8f, Clip.zoom(128, 112), 0f); assertEquals(6f, Clip.zoom(160, 144), 0f)
        assertEquals(1f, Clip.zoom(1280, 1120), 0f)
        assertEquals(1920f, 3000 * Clip.zoom(3000, 400), 0.01f)
        for (s in 1..4000) { val side = s * Clip.zoom(s, s); assertTrue("$s", side <= Clip.MOST + 1 && (s >= Clip.SIDE || side > Clip.SIDE / 2)) }
    }
    @Test fun `it goes round until it's long enough, a long one once`() {
        assertEquals(22, Clip.rounds(2, 140)); assertEquals(1, Clip.rounds(300, 125)); assertEquals(1, Clip.rounds(1, 6000))
        for (n in 1..60) for (ms in listOf(40, 80, 125, 250, 500)) assertTrue(Clip.rounds(n, ms) * n * ms >= Clip.LEAST_MS)
    }
    @Test fun `sizes are whole blocks`() { assertEquals(1024, Clip.blocks(1024)); assertEquals(1040, Clip.blocks(1025)); assertEquals(16, Clip.blocks(1)) }
}
