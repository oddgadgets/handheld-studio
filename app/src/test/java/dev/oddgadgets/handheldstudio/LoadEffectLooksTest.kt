package dev.oddgadgets.handheldstudio

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LoadEffectLooksTest {
    private val looks = listOf(false to false, true to false, false to true)

    @Test fun packageAndRandomFitEveryLook() = looks.forEach { (p, c) ->
        for (e in listOf(LoadEffect.PARCEL, LoadEffect.RANDOM_READ, LoadEffect.RANDOM_PHOTO)) assertTrue("$e $p $c", e in LoadEffect.choicesFor(p, c))
    }

    @Test fun gameBoyLooksKeepEveryTileEffect() {
        val all = LoadEffect.choicesFor(false, false)
        assertTrue(LoadEffect.choices.all { it in all || it == LoadEffect.PRESENT })
        assertFalse(LoadEffect.SMOOTH in all)
    }

    @Test fun presentsAreOnlyFor3ds() = looks.forEach { (p, c) ->
        org.junit.Assert.assertEquals("$p $c", c, LoadEffect.PRESENT in LoadEffect.choicesFor(p, c))
    }

    @Test fun threeDsHasNoPixelTricks() {
        val ctr = LoadEffect.choicesFor(false, true)
        for (e in listOf(LoadEffect.PIXELS, LoadEffect.ROWS, LoadEffect.MOSAIC, LoadEffect.SCANLINE, LoadEffect.PRINTER, LoadEffect.BITS, LoadEffect.FADE)) assertFalse("$e", e in ctr)
        assertTrue(LoadEffect.SMOOTH in ctr)
    }

    @Test fun zoomOnlyWhereTheConsoleCouldTurnAPicture() = IntroStyle.entries.forEach { t ->
        val offered = LoadEffect.choicesFor(t == IntroStyle.GBP, t == IntroStyle.CTR, t.turns)
        org.junit.Assert.assertEquals("$t", t == IntroStyle.GBA || t == IntroStyle.SGB, LoadEffect.ZOOM in offered)
    }

    @Test fun zoomEndsUprightAndFull() {
        val (k, turn) = zoomIn(1f); org.junit.Assert.assertEquals(1f, k, 0.001f); org.junit.Assert.assertEquals(0f, turn, 0.001f)
        val sizes = (0..78).map { zoomIn(it / 100f).first }; assertTrue(sizes.zipWithNext().all { (a, b) -> b >= a })
    }

    @Test fun originalAndColorChangeSizeInSteps() {
        val was = FxLook.tiles
        try {
            FxLook.tiles = true
            org.junit.Assert.assertEquals(listOf(0f, 0.4f, 0.75f, 1f), (0..100).map { FxLook.sized(it / 100f) }.distinct())
            FxLook.tiles = false; org.junit.Assert.assertEquals(0.37f, FxLook.sized(0.37f), 0f)
        } finally { FxLook.tiles = was }
    }

    @Test fun randomPicksOnlyFittingOnes() = looks.forEach { (p, c) ->
        assertTrue(LoadEffect.playableFor(p, c).all { it.fits(p, c) && !it.random })
    }
}
