package dev.oddgadgets.handheldstudio

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp

/** What an effect draws, for its colours: things for the post (and dust, sparkles), what photos are kept in, machines. */
enum class FxThing { POST, KEPT, MACHINE }

/**
 * What effects draw their things in, in each look and by day or night: four shades, lightest first (paper, its shade,
 * the colour, lines). The one place for them; photos stay in their own palette.
 *
 * Original has the page's four shades and nothing else. Color and Advance give each sort of thing one of the look's
 * three colour sets (the bar's, the menu's, the picked bar's), as their games gave each sprite its own palette. Super is
 * drawn for its lavender page: grey plastic with purple, blue folders, a red seal. At night nothing is paper white:
 * four-shade looks go down a shade, Super dims, 3DS turns charcoal with light lines. Player is always dark.
 */
internal object FxColors {
    private fun rgb(c: Int) = Color(0xFF000000.toInt() or c)
    private val ink = 0x1C1C24; private val inkNight = 0x14121C
    private fun sup(of: FxThing, night: Boolean) = when (of) {
        FxThing.POST -> if (night) listOf(0xC8BCD8, 0x9488AC, 0xC02838, inkNight) else listOf(0xF8F4FC, 0xD4CAE4, 0xE02030, ink)
        FxThing.KEPT -> if (night) listOf(0xB8B4F0, 0x6C68C8, 0x4840B0, inkNight) else listOf(0xF8F4FC, 0x8C88F0, 0x5048E0, ink)
        FxThing.MACHINE -> if (night) listOf(0xB4B0C0, 0x807C90, 0x5848A8, inkNight) else listOf(0xF4F0F8, 0xB8B4C4, 0x6A58C0, ink)
    }.map(::rgb)

    /** [photos]: the palette photos are shown in. */
    fun of(theme: IntroStyle, photos: Palette, night: Boolean, thing: FxThing): List<Color> {
        if (theme == IntroStyle.CTR) return if (!night) CtrLook.fxShades else CtrLook.fxNight
        if (theme == IntroStyle.SGB) return sup(thing, night)
        val sets = SuperColors.of(theme)
        val c = sets?.get(if (theme == IntroStyle.GBP) 0 else thing.ordinal)?.map(::rgb) ?: List(4) { Color(photos.argb(it)) }
        return when {
            !night || theme == IntroStyle.GBP -> c
            sets == null -> listOf(c[1], c[2], c[2], c[3])
            else -> listOf(c[1], lerp(c[1], c[2], 0.5f), c[2], c[3])
        }
    }
}
