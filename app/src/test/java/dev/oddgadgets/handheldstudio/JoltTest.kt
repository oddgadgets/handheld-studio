package dev.oddgadgets.handheldstudio

import org.junit.Assert.assertEquals
import org.junit.Test

class JoltTest {
    /** One value per three frames. */
    private fun steps(strength: Float) = (0 until 7).map { jolt(it * 50f + 10f, strength) }

    @Test fun aHitJoltsTheBackgroundLessEachTimeAndEndsWhereItWas() {
        assertEquals(listOf(2, -2, 1, -1, 0, 0, 0), steps(14f))
        assertEquals(listOf(3, -3, 2, -2, 1, -1, 0), steps(24f))
        assertEquals(0, jolt(-5f, 24f)); assertEquals(0, jolt(5000f, 24f))
    }
}
