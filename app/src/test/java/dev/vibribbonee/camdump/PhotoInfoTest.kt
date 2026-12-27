package dev.vibribbonee.camdump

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
        // GBCam's own thumbnail has the camera's white rows.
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
}
