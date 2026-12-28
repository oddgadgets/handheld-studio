package dev.oddgadgets.handheldstudio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoInfoTest {
    /** An info block as the camera writes it, from letter numbers. */
    private fun block(name: IntArray, comment: IntArray = intArrayOf(), about: Int = 0, copy: Int = 0) = ByteArray(GbPicture.INFO_BYTES).also { b ->
        name.forEachIndexed { i, v -> b[4 + i] = v.toByte() }; comment.forEachIndexed { i, v -> b[0x15 + i] = v.toByte() }
        b[0x0D] = about.toByte(); b[0x33] = copy.toByte()
        for (at in listOf(0x55, 0x5C + 0x55)) "Magic".toByteArray().copyInto(b, at)
    }
    private val white = ByteArray(GbPicture.THUMB_BYTES)
    // "Ada" and "Hi you!"
    private val ada = intArrayOf(0x56, 0x8B, 0x88); private val hi = intArrayOf(0x5D, 0x90, 0x87, 0xA0, 0x96, 0x9C, 0x85)
    // "ケン" and "うみ"
    private val ken = intArrayOf(0x5E, 0x85); private val umi = intArrayOf(0x03, 0x20)

    @Test fun nameAndCommentInBothAlphabets() {
        assertEquals("By Ada · \"Hi you!\" · Traded", PhotoInfo.of(block(ada, hi, copy = 1), white, false)!!.line)
        assertEquals("By ケン · \"うみ\"", PhotoInfo.of(block(ken, umi), white, true)!!.line)
        assertEquals('A', PhotoInfo.letter(0x56, false)); assertEquals('@', PhotoInfo.letter(0xC8, false))
        assertEquals('あ', PhotoInfo.letter(0x01, true)); assertEquals('ア', PhotoInfo.letter(0x56, true))
        assertEquals('a', PhotoInfo.letter(0xC9, true)); assertEquals('@', PhotoInfo.letter(0xF5, true))
        assertEquals(' ', PhotoInfo.letter(0, true)); assertEquals(' ', PhotoInfo.letter(0xFF, true)); assertEquals(' ', PhotoInfo.letter(0xAA + 0x40, false))
    }
    @Test fun aJapaneseCameraIsToldByItsLetters() {
        assertFalse(PhotoInfo.japanese(listOf(block(ada, hi))))
        assertTrue(PhotoInfo.japanese(listOf(block(ken), block(ken, umi))))
        assertTrue(PhotoInfo.japanese(listOf(block(ken, about = 0x05))))
        assertFalse(PhotoInfo.japanese(listOf(block(ada, about = 2))))
        assertFalse(PhotoInfo.japanese(emptyList()))
    }
    @Test fun nothingWrittenIsNothingShown() {
        assertNull(PhotoInfo.of(block(intArrayOf()), white, false))
        assertNull(PhotoInfo.of(ByteArray(GbPicture.INFO_BYTES) { 0xAA.toByte() }, white, true))
        assertNull(PhotoInfo.of(ByteArray(GbPicture.INFO_BYTES), ByteArray(256) { 0xAA.toByte() }, false))
    }
    @Test fun howLongAShotTookFromPhotoAndPxlr() {
        // Photo!: 0x0400 steps of 15 µs.
        val photo = white.copyOf().also { it[0xC8] = 2; it[0xC9] = 4; it[0xCA] = 4; it[0xCB] = 0 }
        assertEquals(LiveCapture.exposureText(0x400), PhotoInfo.of(ByteArray(GbPicture.INFO_BYTES), photo, false)!!.line)
        val pxlr = white.copyOf().also { t -> for (r in 0xC8..0xF8 step 16) for (i in r until r + 8) t[i] = -1; t[0x20] = 0x10; t[0x30] = 1 }
        assertEquals(LiveCapture.exposureText(0x110), PhotoInfo.shotOf(pxlr))
        // Handheld Studio's own thumbnail has the camera's white rows.
        assertEquals("", PhotoInfo.shotOf(GbPicture.thumbnail(ByteArray(128 * 112) { 3 })))
    }
    @Test fun readWithTheSaveAndKeptWithThePhoto() {
        val d = CameraSave.erasedImage(); val at = CameraSave.slotOffset(0)
        d[0x11D7] = 0; d[at] = 0x55; block(ada, hi).copyInto(d, at + GbPicture.INFO_AT)
        val p = CameraSave(d).photos[0]
        assertEquals("By Ada · \"Hi you!\"", p.info!!.line)
        assertNull(CameraSave(d).photos[1].info)
        val back = Library.decode(Library.encode(Library.Item(1L, 2L, p.title, p.width, p.height, p.pixels, info = p.info)))!!
        assertEquals("By Ada · \"Hi you!\"", back.photo(0).info!!.line)
        // A photo from a version that didn't keep it.
        val old = Library.encode(Library.Item(1L, 2L, "x", p.width, p.height, p.pixels)).let { it.copyOf(it.size - 7) }.also { it[4] = 4 }
        assertNull(Library.decode(old)!!.info)
    }

    /** A block with the camera's checksum on it, worked out by hand here. */
    private fun signed(b: ByteArray) = b.also { d -> for (o in listOf(0, 0x5C)) { if (o > 0) d.copyInto(d, o, 0, 0x5C)
        var s = 0x2F; var x = 0x15; for (i in 0 until 0x55) { s += d[i].toInt() and 0xFF; x = x xor (d[i].toInt() and 0xFF) }; d[o + 0x5A] = s.toByte(); d[o + 0x5B] = x.toByte() } }
    /** As a camera wrote it: its third hotspot in the middle, the first sound, no effect, to the photo in the second slot; the checksum is its own. */
    @Test fun hotspotsAsTheCameraWritesThem() {
        val none = signed(block(intArrayOf()).also { b -> intArrayOf(0x53, 0x58, 0x29, 0x32).forEachIndexed { i, v -> b[i] = v.toByte() } }); assertEquals(listOf(0x35, 0x05), listOf(none[0x5A].toInt(), none[0x5B].toInt()))
        val cam = none.copyOf().also { b -> for (o in listOf(0, 0x5C)) { b[o + 0x38] = 1; b[o + 0x3D] = 7; b[o + 0x42] = 6; b[o + 0x4C] = -1; b[o + 0x51] = 1; b[o + 0x5A] = 0x43; b[o + 0x5B] = 0xFB.toByte() } }
        val spot = Hotspot(7, 6, 0, null, 1); assertEquals(listOf(spot), PhotoInfo.hotspots(cam)); assertEquals("1 hotspot", PhotoInfo.of(cam, white, false)!!.line)
        val new = PhotoInfo.withHotspots(none, listOf(spot))!!; assertEquals("the same checksum", listOf(cam[0x5A], cam[0x5B]), listOf(new[0x5A], new[0x5B])); assertEquals(listOf(spot), PhotoInfo.hotspots(new)); assertArrayEquals(new.copyOf(0x5C), new.copyOfRange(0x5C, 0xB8))
        assertEquals("nothing else changes", emptyList<Int>(), (0 until 0x5C).filter { new[it] != none[it] && it !in 0x36..0x53 && it !in 0x5A..0x5B })
        assertArrayEquals("taken off again", none, PhotoInfo.withHotspots(cam, emptyList()))
        val five = List(6) { Hotspot(it * 2, it, it, it, it + 20) }; assertEquals(five.take(5), PhotoInfo.hotspots(PhotoInfo.withHotspots(none, five)!!))
        assertEquals("not a sound block", emptyList<Hotspot>(), PhotoInfo.hotspots(cam.copyOf().also { it[4] = 9 })); assertNull(PhotoInfo.withHotspots(cam.copyOf().also { it[4] = 9 }, five))
    }
    @Test fun effectsStartOldAndEndNew() { for (e in Hotspot.Effect.entries) {
        fun n(t: Float) = (0 until 224).count { e.shows(it % 16, it / 16, t) }
        assertEquals(e.name, 0, n(0f)); assertEquals(224, n(1f)); assertTrue((0..20).map { n(it / 20f) }.zipWithNext().all { (a, b) -> b >= a }) } }

    @Test fun aCommentIsWrittenAsTheCameraDoes() {
        val was = signed(block(ada, umi, about = 1).also { it[0x36] = 1; it[0x54] = 7; it[0x34] = 0x42 })
        val new = PhotoInfo.withComment(was, "Hi you!", false)!!
        assertEquals("By Ada · \"Hi you!\" · 1 hotspot", PhotoInfo.of(new, white, false)!!.line)
        assertTrue(PhotoInfo.sound(new)); assertTrue(new.copyOf(0x5C).contentEquals(new.copyOfRange(0x5C, 0xB8)))
        // Exactly the block the camera would have made, and nothing else touched.
        assertTrue(new.contentEquals(signed(block(ada, hi, about = 1).also { it[0x36] = 1; it[0x54] = 7; it[0x34] = 0x42 })))
        // The other rule from the notes: add the difference to the first byte, xor both values into the second.
        var s = was[0x5A].toInt(); var x = was[0x5B].toInt()
        for (i in 0 until 0x55) { s += new[i] - was[i]; x = x xor was[i].toInt() xor new[i].toInt() }
        assertEquals(s.toByte(), new[0x5A]); assertEquals(x.toByte(), new[0x5B])
        // Taken off again, and back to where it was.
        assertEquals("By Ada · 1 hotspot", PhotoInfo.of(PhotoInfo.withComment(new, "", false)!!, white, false)!!.line)
        assertTrue(PhotoInfo.withComment(PhotoInfo.withComment(new, "", false)!!, "Hi you!", false)!!.contentEquals(new))
        // With another photo: no hotspots.
        assertEquals(0, PhotoInfo.withComment(was, "", false, other = true)!![0x36].toInt())
        // One the camera didn't write, or that doesn't add up, is left alone.
        assertNull(PhotoInfo.withComment(block(ada), "Hi", false)); assertNull(PhotoInfo.withComment(ByteArray(GbPicture.INFO_BYTES), "Hi", false))
    }
    @Test fun onlyLettersTheCameraHas() {
        assertEquals("Mum's 1st", PhotoInfo.fit("Mum\u2019s 1st \uD83D\uDE00", false).trim()); assertEquals("", PhotoInfo.fit("うみ", false)); assertEquals("うみ A", PhotoInfo.fit("うみ A", true))
        assertEquals("うみé", PhotoInfo.fit("うみé", null)); assertEquals(27, PhotoInfo.fit("a".repeat(40), false).length)
        val jp = PhotoInfo.withComment(signed(block(ken)), "うみ HI!", true)!!
        assertEquals("By ケン · \"うみ HI!\"", PhotoInfo.of(jp, white, true)!!.line)
    }
    @Test fun capitalsOnAJapaneseCameraNeedItsTitle() {
        val d = CameraSave.erasedImage(); val at = CameraSave.slotOffset(0); d[0x11D7] = 0; d[at] = 0x55
        PhotoInfo.withComment(signed(block(intArrayOf())), "HI", true)!!.copyInto(d, at + GbPicture.INFO_AT)
        assertEquals("\"HI\"", CameraSave(d, true).photos[0].info!!.line)
        assertTrue(CameraSave(d, true).let { it.withAlbum(it.albumState) }.japanese)
        assertFalse(CameraSave(d).japanese)
        // Written into a save: only that photo's block changes.
        val s = CameraSave(d, true); val w = s.withInfo(0, PhotoInfo.withComment(s.infoBlock(0), "うみ", true)!!)
        assertEquals("\"うみ\"", w.photos[0].info!!.line)
        assertTrue(w.data.indices.all { w.data[it] == d[it] || it - at in GbPicture.INFO_AT until GbPicture.PHOTO_BYTES })
    }
}
