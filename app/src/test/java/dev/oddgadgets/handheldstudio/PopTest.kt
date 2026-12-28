package dev.oddgadgets.handheldstudio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class PopTest {
    private val turn = 2.0 * Math.PI
    @Test fun leavesItsTileFlatAndEndsInItsPlace() { for (n in 1..12) for (i in 0 until n) {
        val a = Pop.at(i, n, 0f, 1.2f, 2f); assertEquals(1.2f, a.x, 0.001f); assertEquals(2f, a.y, 0.001f); assertEquals(0f, a.z, 0.001f); assertEquals(0f, a.rx, 0.001f); assertEquals(0f, a.ry, 0.001f)
        val b = Pop.at(i, n, Pop.JOINED, 1.2f, 2f); assertEquals(0f, b.x, 0.001f); assertEquals(0f, b.y, 0.001f); assertEquals(Pop.FAR, b.z, 0.001f); assertEquals(0f, b.rx, 0.001f)
    } }
    @Test fun nothingJumps() { for (n in listOf(2, 3, 7)) for (i in 0 until n) { var p = Pop.at(i, n, 0f, -1f, 1.5f)
        for (t in 5..Pop.JOINED.toInt() step 5) { val q = Pop.at(i, n, t.toFloat(), -1f, 1.5f)
            assertTrue("$i of $n at $t", abs(q.x - p.x) < 0.16f && abs(q.y - p.y) < 0.16f && abs(q.z - p.z) < 0.16f)
            // A full turn is the same as none.
            for (d in listOf(q.rx - p.rx, q.ry - p.ry)) { val r = abs(d.toDouble()) % turn; assertTrue("turn $i of $n at $t", minOf(r, turn - r) < 0.13) }
            p = q } } }
    @Test fun neverThroughYourEyes() { for (t in 0..Pop.MS.toInt() step 10) assertTrue(Pop.at(1, 3, t.toFloat(), 0f, 2f).z > -Pop.EYE + 0.9f) }
    @Test fun theLayersComeOutMixInTheMiddleAndSlamTogether() { val end = Pop.MS - Pop.JOINED; val half = Pop.OUT + Pop.HOLD * 0.55f
        assertEquals(0f, Pop.stand(0f), 0.001f); assertEquals(0f, Pop.stand(end), 0.001f); assertTrue(Pop.stand(Pop.OUT) > 0.9f)
        // Passing the middle they're close together and straight in front of you.
        assertTrue(Pop.stand(half) < 0.6f); assertTrue(kotlin.math.abs(Pop.lean(half)) < 0.08f); assertEquals(1f, Pop.middle(half), 0.001f)
        // Then out again, and never through your eyes.
        assertTrue(Pop.stand(Pop.OUT + Pop.HOLD) > 0.9f)
        for (n in 2..12) for (e in 0..end.toInt() step 10) assertTrue(-Pop.near(n - 1f, n) * Pop.stand(e.toFloat()) < Pop.EYE - 0.4f)
        // From where they shut to its full size; from below, then from above, then straight on.
        assertEquals(Pop.AWAY, Pop.size(0f), 0.001f); assertEquals(1f, Pop.size(end), 0.001f); assertTrue(Pop.lean(Pop.OUT + 100f) > 0.4f); assertTrue(Pop.lean(Pop.OUT + Pop.HOLD) < -0.25f)
        for (f in listOf(Pop.lean(0f), Pop.lean(end), Pop.side(0f), Pop.side(end))) assertEquals(0f, f, 0.001f) }
}
