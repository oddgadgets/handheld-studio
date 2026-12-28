package dev.oddgadgets.handheldstudio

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

    /** Whole at the start, gone at the end; one that stays put is only ever left by looks that can't keep it. */
    @Test fun nothingOfThePhotosPlaceIsLeftBehind() {
        for (l in DeleteLook.entries - DeleteLook.OFF) {
            assertEquals(l.name, false, l.leaves(0f, false)); assertEquals(l.name, true, l.leaves(1f, false))
            val steps = (0..100).map { l.leaves(it / 100f, false) }
            assertEquals(l.name, steps.sorted(), steps)
        }
        for (l in listOf(DeleteLook.STAMP, DeleteLook.CORRUPT)) assertEquals(l.name, false, l.leaves(1f, true))
    }

    @Test fun menuIconsLandBeforeTheMenuIsDone() { for (n in 1..8) assertTrue(MenuIn.lands(n - 1) <= MenuIn.ms(n)) }
}
