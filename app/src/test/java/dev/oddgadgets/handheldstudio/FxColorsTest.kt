package dev.oddgadgets.handheldstudio

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Effects wear their theme's colours, by day and by night. */
class FxColorsTest {
    private val looks = IntroStyle.entries.drop(1)
    private val photos = Palette("Test", listOf(0xF0F0F0, 0xD8C060, 0x705030, 0x202020))
    private fun of(t: IntroStyle, night: Boolean, thing: FxThing = FxThing.POST) = FxColors.of(t, photos, night, thing)
    private fun contrast(a: Color, b: Color) = (maxOf(a.luminance(), b.luminance()) + 0.05f) / (minOf(a.luminance(), b.luminance()) + 0.05f)

    @Test fun nothingGlaresAtNight() {
        for (t in looks - IntroStyle.GBP) for (thing in FxThing.entries) {
            val day = of(t, false, thing); val night = of(t, true, thing)
            assertTrue("$t $thing", night[0].luminance() < day[0].luminance() * 0.85f)
            assertTrue("$t $thing", night[0].luminance() < 0.7f)
        }
    }

    @Test fun linesShowOnThePaper() {
        for (t in looks) for (night in listOf(false, true)) for (thing in FxThing.entries) of(t, night, thing).let { assertTrue("$t $night $thing", contrast(it[0], it[3]) > 3f) }
    }

    @Test fun everyLookHasItsOwn() {
        for (night in listOf(false, true)) assertEquals(looks.size, looks.map { of(it, night) }.distinct().size)
    }

    @Test fun originalHasOnlyItsFourShades() {
        val four = List(4) { Color(photos.argb(it)) }
        for (night in listOf(false, true)) for (thing in FxThing.entries) assertTrue(four.containsAll(of(IntroStyle.DMG, night, thing)))
    }

    @Test fun colorAndAdvanceGiveEachThingItsOwn() {
        for (t in listOf(IntroStyle.GBC, IntroStyle.GBA, IntroStyle.SGB)) assertEquals(3, FxThing.entries.map { of(t, false, it) }.distinct().size)
    }
}
