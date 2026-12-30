package dev.oddgadgets.handheldstudio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test

class LibraryTest {
    private val pixels = ByteArray(128 * 112) { ((it * 7 + it / 128) % 4).toByte() }

    @Test fun keepsEveryPixelAndTheDetails() {
        // An animation's song goes with it, whatever else changes; the rest stays a file older versions read.
        val part = CameraSave.Part(128, 112, pixels); val moving = Library.Item(7L, 8L, "Animation", 128, 112, pixels, parts = listOf(part, part), frameMs = 200, song = "abc")
        for (i in listOf(moving, moving.with(from = "x"), moving.with(info = PhotoInfo(comment = "hi")))) { val b = Library.encode(i); assertEquals(7, b[4].toInt()); val back = Library.decode(b)!!; assertEquals("abc", back.song); assertEquals(2, back.parts!!.size); assertEquals(i.from, back.from); assertEquals("abc", back.photo(0).song) }
        val none = Library.encode(moving.with(song = null)); assertEquals(5, none[4].toInt()); assertNull(Library.decode(none)!!.song); assertEquals(9L, moving.with(binnedAt = 9L).binnedAt)
        val item = Library.Item(1234L, 1_700_000_000_000L, "Photo 05", 128, 112, pixels)
        val back = Library.decode(Library.encode(item))!!
        assertEquals(1234L, back.id); assertEquals(1_700_000_000_000L, back.savedAt); assertEquals("Photo 05", back.from)
        assertEquals(128, back.width); assertEquals(112, back.height)
        assertArrayEquals(pixels, back.pixels)
    }

    @Test fun packsFourPixelsPerByte() {
        val size = Library.encode(Library.Item(1L, 2L, "x", 128, 112, pixels)).size
        assertEquals(true, size < 128 * 112 / 4 + 64)
    }

    @Test fun oddSizesAndTheLastSeenImageWork() {
        val px = ByteArray(128 * 123) { (it % 4).toByte() }
        assertArrayEquals(px, Library.decode(Library.encode(Library.Item(9L, 9L, "Last Seen Image", 128, 123, px)))!!.pixels)
    }

    @Test fun rejectsOtherFiles() {
        assertNull(Library.decode("hello".toByteArray()))
        assertNull(Library.decode(ByteArray(0)))
    }

    @Test fun libraryPhotosHaveTheirOwnNumbersAndNames() {
        val p = Library.Item(42L, 0L, "Photo 05", 128, 112, pixels).photo(3)
        assertEquals(true, p.inLibrary)
        assertEquals("Handheld-Studio-library-42", p.fileStem)
        assertEquals(true, p.title.startsWith("Photo 05 · "))
    }

    @Test fun colourPicturesKeepTheirLayersAndStrengths() {
        val r = ByteArray(128 * 112) { 0 }; val g = ByteArray(128 * 112) { 3 }; val b = ByteArray(128 * 112) { 2 }
        val layers = ColorCombine.Layers(128, 112, listOf(r, g, b, null), floatArrayOf(1f, 1f, 0.5f, 1f))
        val back = Library.decode(Library.encode(Library.Item(5L, 6L, "Color", 128, 112, layers.grey(), layers)))!!
        val c = back.color!!
        assertArrayEquals(r, c.layers[0]); assertArrayEquals(g, c.layers[1]); assertArrayEquals(b, c.layers[2])
        assertNull(c.layers[3])
        assertEquals(0.5f, c.gains[2], 0f)
    }

    @Test fun `how the unfiltered shot goes in is kept`() {
        val px = ByteArray(128 * 112) { (it % 4).toByte() }
        for (m in ColorCombine.Mix.entries) for (light in listOf(px, null)) {
            val c = ColorCombine.Layers(128, 112, listOf(px, px, px, light), floatArrayOf(1f, 0.5f, 1.5f, 0.75f), m)
            val back = Library.decode(Library.encode(Library.Item(5L, 6L, "x", 128, 112, px, c)))!!.color!!
            assertEquals(if (light == null) ColorCombine.Mix.BRIGHTNESS else m, back.mix); assertArrayEquals(c.argb(), back.argb())
        }
    }

    @Test fun greyPhotosHaveNoColour() {
        assertNull(Library.decode(Library.encode(Library.Item(1L, 2L, "x", 128, 112, pixels)))!!.color)
    }

    @Test fun binnedPhotosAreCrossedOutAndLeaveAfterADay() {
        val pixels = ByteArray(128 * 112)
        assertTrue(Library.Item(1L, 2L, "x", 128, 112, pixels, binnedAt = 5L).photo(0).deleted)
        assertFalse(Library.Item(1L, 2L, "x", 128, 112, pixels).photo(0).deleted)
        val t = 1_000_000L
        val day = 24 * Library.HOUR_MS
        assertFalse(Library.expired(t, t + day - 1, hours = 24))
        assertTrue(Library.expired(t, t + day, hours = 24))
        assertFalse(Library.expired(t, t + 1000 * day, hours = -1))
        assertEquals(24L, Library.hoursLeft(t, t + 1, hours = 24))
        assertEquals(1L, Library.hoursLeft(t, t + day - 1, hours = 24))
        assertNull(Library.hoursLeft(t, t, hours = -1))
    }

    @Test fun aLongPanoramaIsStillThere() {
        val w = 128 * 5; val px = ByteArray(w * 112) { (it % 4).toByte() }
        val back = Library.decode(Library.encode(Library.Item(3L, 4L, "Panorama", w, 112, px)))!!
        assertEquals(w, back.width); assertArrayEquals(px, back.pixels)
    }

    @Test fun animationsAndMergesKeepTheirColours() {
        val r = ByteArray(128 * 112) { 0 }; val g = ByteArray(128 * 112) { 3 }; val b = pixels
        val color = ColorCombine.Layers(128, 112, listOf(r, g, b, null), floatArrayOf(1f, 0.5f, 1f, 1f))
        val parts = listOf(CameraSave.Part(128, 112, color.grey(), color), CameraSave.Part(128, 112, pixels))
        val back = Library.decode(Library.encode(Library.Item(7L, 8L, "Animation", 128, 112, color.grey(), parts = parts, frameMs = 250)))!!
        assertArrayEquals(b, back.parts!![0].color!!.layers[2]); assertEquals(0.5f, back.parts!![0].color!!.gains[1], 0f)
        assertNull(back.parts!![1].color); assertArrayEquals(pixels, back.parts!![1].pixels)
        val stills = back.photo(0).stills
        assertTrue(stills[0].color != null); assertNull(stills[1].color)
    }

    @Test fun `a colour merge keeps both its colours and its parts`() {
        val c = ColorCombine.Layers(1, 1, listOf(byteArrayOf(1), byteArrayOf(2), byteArrayOf(3), null)); val part = CameraSave.Part(1, 1, byteArrayOf(2), c)
        val back = Library.decode(Library.encode(Library.Item(5L, 6L, "x", 1, 1, c.grey(), c, parts = listOf(part, part))))!!; assertEquals(2, back.parts!!.size); assertArrayEquals(c.argb(), back.color!!.argb()); assertArrayEquals(c.argb(), back.parts!![1].color!!.argb())
    }
    @Test fun `what is drawn on a colour photo is kept, and files without a drawing stay as they were`() {
        val px = ByteArray(128 * 112) { (it % 4).toByte() }; val c = ColorCombine.Layers(128, 112, listOf(px, px, px, null))
        val over = IntArray(128 * 112).also { it[5] = 0xFF12AB34.toInt(); it[9000] = 0xFFFFFFFF.toInt() }; val drawn = c.drawn(over)
        fun file(l: ColorCombine.Layers, parts: List<CameraSave.Part>? = null) = Library.encode(Library.Item(5L, 6L, "Drawing", 128, 112, l.grey(), l, parts = parts, info = PhotoInfo("ANN", "HELLO")))
        val back = Library.decode(file(drawn))!!
        assertArrayEquals(over, back.color!!.over); assertArrayEquals(px, back.color!!.layers[0]); assertEquals("HELLO", back.info!!.comment)
        // As a part of an animation or merge too, next to one without.
        val parts = Library.decode(file(c, listOf(CameraSave.Part(128, 112, px, drawn), CameraSave.Part(128, 112, px, c), CameraSave.Part(128, 112, px))))!!
        assertArrayEquals(over, parts.parts!![0].color!!.over); assertNull(parts.parts!![1].color!!.over); assertNull(parts.parts!![2].color); assertNull(parts.color!!.over)
        assertEquals(5, file(c)[4].toInt()); assertEquals(6, file(drawn)[4].toInt()); assertNull(Library.decode(file(c))!!.color!!.over)
        assertNull(Library.decode(file(drawn).let { it.copyOf(it.size / 2) }))
    }
}
