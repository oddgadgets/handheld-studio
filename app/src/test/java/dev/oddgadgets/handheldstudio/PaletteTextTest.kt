package dev.oddgadgets.handheldstudio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PaletteTextTest {
    private val c = listOf(0xE0F8D0, 0x88C070, 0x346856, 0x081820)

    @Test fun oursComesBackExactly() {
        for (p in Palettes.builtIn) assertEquals(p.name.take(24).trim() to p.colors, Palettes.read(Palettes.text(p))!!.let { it.name to it.colors })
        // Upside down on purpose stays upside down.
        assertEquals(c.reversed(), Palettes.read(Palettes.text(Palette("My palette 2", c.reversed())))!!.colors)
    }

    @Test fun othersLightestFirst() {
        assertEquals(c, Palettes.read("081820\r\n346856\r\n88c070\r\ne0f8d0\r\n")!!.colors)
        assertEquals(c, Palettes.read("#e0f8d0, #88c070, #346856, #081820")!!.colors)
        val j = Palettes.read("""{"shortName":"x1","name":"Night walk","palette":["#e0f8d0","#88c070","#346856","#081820"],"origin":"me"}""")!!
        assertEquals("Night walk" to c, j.name to j.colors)
        assertEquals(c, Palettes.read("0xE0F8D0 0x88C070 0x346856 0x081820")!!.colors)
    }

    @Test fun nothingElse() {
        for (t in listOf("", "hello there", "#E0F8D0", "#E0F8D0 #88C070 #346856", "#E0F8D0 #88C070 #346856 #081820 #000000", "#E0F8D0FF #88C070FF #346856FF #081820FF")) assertNull(t, Palettes.read(t))
    }
}
