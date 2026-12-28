package dev.oddgadgets.handheldstudio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class GbPrinterWebTest {
    private fun px(w: Int, h: Int, k: Int) = ByteArray(w * h) { i -> ((i % w / 9 + i / w / (7 + k) + k) and 3).toByte() }
    private fun photo(w: Int, h: Int, k: Int = 0, color: ColorCombine.Layers? = null, parts: List<CameraSave.Part>? = null, ms: Int = 0, info: PhotoInfo? = null) =
        CameraSave.Photo(k, k, w, h, px(w, h, k), deleted = false, empty = false, color = color, parts = parts, frameMs = ms, info = info)

    /** Lines back to pixels, as gb-printer-web draws them: 20 tiles a row. */
    private fun back(lines: List<String>): ByteArray { val b = ByteArray(lines.size * 16) { lines[it / 16].substring(it % 16 * 2, it % 16 * 2 + 2).toInt(16).toByte() }
        return GbPicture.decodeTiles(b, 0, 160, lines.size / 20 * 8) }

    @Test fun photoSitsWhereTheFrameLeavesRoom() {
        val p = px(128, 112, 1); val lines = GbPrinterWeb.lines(p, 128, 112); assertEquals(360, lines.size); assertTrue(lines.all { it.length == 32 })
        val all = back(lines)
        assertArrayEquals(p, ByteArray(128 * 112) { all[(16 + it / 128) * 160 + 16 + it % 128] }); assertEquals(3, all[0].toInt())
        assertArrayEquals(px(160, 144, 2), back(GbPrinterWeb.lines(px(160, 144, 2), 160, 144)))
        assertEquals(20 * 20, GbPrinterWeb.lines(px(160, 155, 0), 160, 155).size)
    }

    @Test fun whatFits() { assertTrue(GbPrinterWeb.fits(photo(128, 112))); assertTrue(GbPrinterWeb.fits(photo(128, 123))); assertFalse(GbPrinterWeb.fits(photo(300, 112))) }

    /** The file itself; also written to build/, for a look by gb-printer-web. */
    @Test fun wholeFile() {
        val rgb = ColorCombine.Layers(128, 112, listOf(px(128, 112, 3), px(128, 112, 4), px(128, 112, 5), null), floatArrayOf(1f, 0.5f, 2f, 1f))
        val pics = listOf(
            GbPrinterWeb.Pic(photo(128, 112, 1, info = PhotoInfo("ANNA", "HI \"YOU\"", true)), "Photo 01", 1_700_000_000_000, listOf("Cats"), true, 1),
            GbPrinterWeb.Pic(photo(128, 112, 6, color = rgb), "Color photo", 1_700_000_001_000),
            GbPrinterWeb.Pic(photo(128, 112, 7, parts = List(2) { CameraSave.Part(128, 112, px(128, 112, 8 + it), null) }, ms = 200), "Animation", 1_700_000_002_000),
            // The same picture twice is in it once.
            GbPrinterWeb.Pic(photo(128, 112, 1), "写真", 1_700_000_003_000))
        val s = StringBuilder().also { GbPrinterWeb.write(pics, Palettes.builtIn[1], it, 1_700_000_009_000) }.toString()
        assertEquals(6, Regex("\"[0-9a-f]{40}\":\"").findAll(s.substringBefore("\"state\"")).count())
        assertEquals(5, Regex("\"type\":").findAll(s).count())
        for (part in listOf("\"userName\":\"ANNA\"", "\"comment\":\"HI \\\"YOU\\\"\"", "\"rotation\":1", "\"tags\":[\"__filter:favourite__\",\"Cats\"]", "\"g\":[0, 42, 85, 127]", "\"b\":[0, 170, 255, 255]",
            "\"shortName\":\"gbcamoriginalscreen\"", "\"title\":\"Animation 2\"")) assertTrue(part, part in s)
        File("build/gb-printer-web-test.json").writeText(s)
    }

    /** What's written comes back: pixels, names, days, tags, stars, turns, comments and colours. */
    @Test fun readsItsOwn() {
        val rgb = ColorCombine.Layers(128, 112, listOf(px(128, 112, 3), px(128, 112, 4), px(128, 112, 5), null), floatArrayOf(1f, 0.5f, 1f, 1f), ColorCombine.Mix.SCREEN)
        val pics = listOf(GbPrinterWeb.Pic(photo(128, 112, 1, info = PhotoInfo("ANNA", "HI \"YOU\"", true)), "写真", 1_700_000_000_000, listOf("Cats"), true, 1),
            GbPrinterWeb.Pic(photo(128, 112, 6, color = rgb), "Color photo", 1_700_000_001_000), GbPrinterWeb.Pic(photo(160, 144, 2), "With its frame", 1_700_000_002_000))
        val s = StringBuilder().also { GbPrinterWeb.write(pics, Palettes.builtIn[1], it, 0) }.toString()
        assertTrue(GbPrinterWeb.looksLike(s.toByteArray()))
        val (got, lost) = GbPrinterWeb.read(String(s.toByteArray(), Charsets.UTF_8))!!; assertEquals(0, lost); assertEquals(3, got.size)
        got[0].let { assertArrayEquals(px(128, 112, 1), it.photo.pixels); assertEquals(128, it.photo.width); assertEquals("写真", it.title); assertEquals(1_700_000_000_000, it.at); assertEquals(listOf("Cats"), it.tags)
            assertTrue(it.favorite); assertEquals(1, it.turn); assertEquals("ANNA", it.photo.info!!.owner); assertEquals("HI \"YOU\"", it.photo.info!!.comment); assertTrue(it.photo.info!!.copy) }
        val c = got[1].photo.color!!; for (k in 0..2) assertArrayEquals(rgb.layers[k], c.layers[k]); assertEquals(null, c.layers[3]); assertEquals(0.5f, c.gains[1], 0.01f); assertEquals(ColorCombine.Mix.SCREEN, c.mix)
        assertEquals(160, got[2].photo.width); assertArrayEquals(px(160, 144, 2), got[2].photo.pixels); assertFalse(got[2].favorite)
    }

    @Test fun otherFilesAndMissingTiles() {
        assertFalse(GbPrinterWeb.looksLike(ByteArray(131072))); assertFalse(GbPrinterWeb.looksLike(ByteArray(0))); assertFalse(GbPrinterWeb.looksLike("{\"a\":1}".toByteArray()))
        assertEquals(null, GbPrinterWeb.read("{\"images\":[")); assertEquals(null, GbPrinterWeb.read("{\"images\":[]}"))
        val (got, lost) = GbPrinterWeb.read("{\"state\":{\"images\":[{\"hash\":\"gone\",\"title\":\"x\"},{\"hash\":\"bad\"}]},\"bad\":\"not deflated\"}")!!; assertEquals(0, got.size); assertEquals(2, lost)
        // Tiles as they are, not deflated; a frame on it: only the photo is kept.
        val lines = GbPrinterWeb.lines(px(160, 144, 4), 160, 144).joinToString("\\n")
        val (two, _) = GbPrinterWeb.read("{\"h\":\"$lines\",\"state\":{\"images\":[{\"hash\":\"h\",\"title\":\"\",\"frame\":\"int01\",\"tags\":[]}]}}")!!
        assertEquals(128, two[0].photo.width); assertEquals(px(160, 144, 4)[16 * 160 + 16], two[0].photo.pixels[0]); assertEquals(0L, two[0].at)
    }

    /** object-hash's own answer for "hello": SHA-1 of "string:5:hello". */
    @Test fun hashes() { assertEquals("string:5:hello".toByteArray().let { b -> java.security.MessageDigest.getInstance("SHA-1").digest(b).joinToString("") { "%02x".format(it) } }, GbPrinterWeb.hash("hello")) }
}
