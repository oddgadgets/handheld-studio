package dev.oddgadgets.handheldstudio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PaletteNamesTest {
    /** Every name a palette had before 0.4.90 still finds it. */
    @Test fun oldPicksStayPicked() {
        val old = listOf("Original Game Boy", "Super Game Boy", "Game Boy Color (JPN)", "Game Boy Color (USA Gold)", "Game Boy Color (USA/EUR)", "Game Boy Pocket", "Game Boy Light (backlight)",
            "Game Boy Color: blue", "Game Boy Color: dark blue", "Game Boy Color: sepia", "Game Boy Color: yellow", "Game Boy Color: inverted", "Kirokaze Gameboy (Kirokaze)")
        assertEquals(Palettes.builtIn.map { it.name }.filter { n -> old.any { Palettes.now(it) == n } }, old.map { Palettes.now(it) })
        for (p in Palettes.builtIn) assertEquals(p.name, Palettes.now(p.name))
        assertEquals(null, Palettes.now(null)); assertEquals("Mine", Palettes.now("Mine"))
    }

    @Test fun noConsoleBrands() { for (p in Palettes.builtIn) assertTrue(p.name, !Regex("(?i)game ?boy|gbc|dmg|sgb|nintendo").containsMatchIn(p.name + p.short)) }
}
