package dev.vibribbonee.camdump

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
}
