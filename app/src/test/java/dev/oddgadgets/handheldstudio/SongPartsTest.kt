package dev.oddgadgets.handheldstudio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class SongPartsTest {
    @Test fun `the four channels add up to the mix`() {
        for (color in listOf(false, true)) {
            val a = GbApu(44100, color).apply { apart = true }
            a.write(0x26, 0x80); a.write(0x24, 0x77); a.write(0x25, 0xDB)
            a.tick(400_000); a.drain()
            a.write(0x11, 0x80); a.write(0x12, 0xF3); a.write(0x13, 0x20); a.write(0x14, 0x86)
            a.write(0x16, 0x40); a.write(0x17, 0xA2); a.write(0x18, 0x80); a.write(0x19, 0x85)
            for (i in 0 until 16) a.write(0x30 + i, i * 17)
            a.write(0x1A, 0x80); a.write(0x1C, 0x20); a.write(0x1D, 0x00); a.write(0x1E, 0x87)
            a.write(0x21, 0xC2); a.write(0x22, 0x35); a.write(0x23, 0x80)
            a.tick(4_194_304)
            val parts = a.drainApart(); val mix = a.drain()
            assertEquals(4, parts.size); parts.forEach { assertEquals(mix.size, it.size) }
            assertTrue("each one plays", parts.all { p -> p.maxOf { abs(it.toInt()) } > 1000 })
            assertTrue("off by ${mix.indices.maxOf { i -> abs(mix[i] - parts.sumOf { p -> p[i].toInt() }) }}", mix.indices.all { i -> abs(mix[i] - parts.sumOf { p -> p[i].toInt() }) <= 40 })
        }
    }

    @Test fun `apart changes nothing in the mix`() {
        fun play(on: Boolean) = GbApu(44100, true).run { apart = on; write(0x26, 0x80); write(0x24, 0x77); write(0x25, 0xFF); write(0x11, 0x80); write(0x12, 0xF3); write(0x13, 0x20); write(0x14, 0x86); tick(2_000_000); drain() }
        assertArrayEquals(play(false), play(true))
    }

    @Test fun `sound read in pieces, from a file or from memory, fades the same`() {
        val all = ShortArray(20_000) { 10_000 }; val f = java.io.File.createTempFile("song", ".pcm")
        try {
            f.writeBytes(SongAudio.bytes(all))
            val whole = SongAudio.Pcm.of(all, 1000, 9_000, 2.0).read(0, 9_000); val disk = SongAudio.Pcm.of(f, 1000, 9_000, 2.0)
            assertArrayEquals(whole, (0 until 9_000 step 700).flatMap { disk.read(it, minOf(700, 9_000 - it)).toList() }.toShortArray())
            assertEquals(10_000, whole[2 * 6_999].toInt()); assertEquals(2_500, whole[2 * 8_000].toInt()); assertTrue(whole.last() in 0..5)
            val wav = java.io.ByteArrayOutputStream().also { SongAudio.wav(disk, it) }.toByteArray()
            assertEquals(44 + 9_000 * 4, wav.size); assertArrayEquals(SongAudio.bytes(whole), wav.copyOfRange(44, wav.size))
        } finally { f.delete() }
    }

    @Test fun `a recording goes to its file as it plays, and is still there after the app was closed`() {
        val f = java.io.File.createTempFile("take", ".pcm"); val piece = { k: Int -> ShortArray(1_480) { (k * 7 + it).toShort() } }
        try {
            val t = SongAudio.Take(f); repeat(600) { t.add(piece(it)) }
            assertEquals(600 * 740, t.frames); assertTrue("it's on disk while it goes on", f.length() > 1_000_000)
            // Closed on the way: all but the last moment.
            val left = SongAudio.Take(f, going = false); assertTrue(left.frames in 600 * 740 - 20_000..600 * 740); assertArrayEquals(piece(3), left.pcm.read(3 * 740, 740))
            t.done(); t.add(piece(0)); assertEquals(600 * 740, t.frames); assertEquals(600 * 740 * 4L, f.length()); assertArrayEquals(piece(599), t.pcm.read(599 * 740, 740))
            assertEquals(0, SongAudio.Take(f).done().frames)
        } finally { f.delete() }
    }

    private fun save(vararg names: String): LsdjSave { var s = LsdjSave.empty(LsdjRescue.blank(9))
        names.forEachIndexed { i, n -> s = s.with(LsdjSave.SongFile(n, i + 1, LsdjRescue.blank(9).also { it[i] = 7 }))!!.first }; return s }
    private fun LsdjSave.list() = songs.map { Triple(it.name, it.version, file(it.slot).song.toList().indexOf(7.toByte())) }

    @Test fun `a song is renamed and moved with everything that is its own`() {
        val s = save("ONE", "TWO", "THREE", "FOUR").without(1); s.bytes[LsdjSave.ACTIVE] = 2
        assertEquals("NEW 2", s.named(2, "NEW 2").name(2)); assertEquals(listOf("ONE", "NEW 2", "FOUR"), s.named(2, "NEW 2").songs.map { it.name })
        val up = s.moved(2, -1)!!   // past the empty place
        assertEquals(listOf(Triple("THREE", 3, 2), Triple("ONE", 1, 0), Triple("FOUR", 4, 3)), up.list())
        assertEquals("the open song stays the open one", "THREE", up.workingName)
        assertArrayEquals(s.bytes, up.moved(0, 1)!!.bytes)
        assertNull(s.moved(0, -1)); assertNull(s.moved(3, 1)); assertNull(s.moved(1, 1))
        // Only the header is touched.
        assertArrayEquals(s.bytes.copyOfRange(LsdjSave.FIRST, LsdjSave.SIZE), up.bytes.copyOfRange(LsdjSave.FIRST, LsdjSave.SIZE))
    }
}
