package dev.oddgadgets.handheldstudio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveCaptureTest {
    @Test fun `fine steps reach both ends and never stand still`() {
        var e = LiveCapture.SHORTEST; var n = 0
        while (e < LiveCapture.LONGEST) { val next = LiveCapture.finer(e, true); assertTrue(next > e); assertTrue("$e to $next", next - e == 1 || next < e * 1.2); e = next; n++ }
        assertTrue("$n steps", n in 60..80)
        while (e > LiveCapture.SHORTEST) { val next = LiveCapture.finer(e, false); assertTrue(next < e); e = next }
        assertEquals(LiveCapture.SHORTEST, LiveCapture.finer(e, false))
    }
    @Test fun `the slider goes over the whole range`() {
        for (l in 1..16) assertEquals(l, LiveCapture.levelOf(LiveCapture.ofLevel(l)))
        assertEquals(LiveCapture.SHORTEST, LiveCapture.ofLevel(1)); assertEquals(LiveCapture.LONGEST, LiveCapture.ofLevel(16))
    }
    @Test fun `an HDR photo's exposures are a stop apart and stay in range`() {
        assertEquals(listOf(0x800, 0x1000, 0x2000), LiveCapture.around(0x1000, 3))
        assertEquals(listOf(0x400, 0x800, 0x1000, 0x2000, 0x4000), LiveCapture.around(0x1000, 5))
        assertEquals(listOf(LiveCapture.SHORTEST, 0x20), LiveCapture.around(LiveCapture.SHORTEST, 3))
        assertEquals(3, LiveCapture.around(LiveCapture.LONGEST, 5).size)
    }
}
