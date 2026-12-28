package dev.vibribbonee.camdump

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DeleteTicksTest {
    @Test fun ticksGoAlongWithTheAnimation() {
        for (l in DeleteLook.entries) {
            val t = deleteTicks(l)
            assertEquals(l.name, t.map { it.first }.sorted().distinct(), t.map { it.first })
            assertTrue(l.name, t.all { it.first in 0f..1f && it.second in 0f..1f })
        }
        // The rip comes the moment the lines part.
        assertTrue(deleteTicks(DeleteLook.TEAR).any { it.first == TORN_AT })
        // Six quarter turns; the last ends with the pop.
        assertEquals(5, deleteTicks(DeleteLook.ZOOM).size)
    }

    @Test fun menuIconsLandBeforeTheMenuIsDone() { for (n in 1..8) assertTrue(MenuIn.lands(n - 1) <= MenuIn.ms(n)) }
}
