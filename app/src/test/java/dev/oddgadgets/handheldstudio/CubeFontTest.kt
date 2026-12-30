package dev.oddgadgets.handheldstudio

import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer

/** The GameCube's fonts out of an IPL.bin: a made-up one always, the user's own when IPL_BIN points at it. */
class CubeFontTest {
    companion object {
        /** Yay0 with nothing packed: every byte as it is. */
        fun yay0(b: ByteArray): ByteArray { val masks = (b.size + 31) / 32 * 4; val at = 16 + masks
            return ByteBuffer.allocate(at + b.size).put("Yay0".toByteArray()).putInt(b.size).putInt(at).putInt(at).put(ByteArray(masks) { -1 }).put(b).array() }
        /** A font of [count] letters, each a block [wide] pixels wide on the line, 20 high (small letters 12), from code [first]; the space empty. */
        fun sheet(first: Int, count: Int, wide: (Int) -> Int): ByteArray { val pages = (count + 440) / 441; val image = (48 + count + 31) / 32 * 32; val b = ByteArray(image + pages * 65536); val h = ByteBuffer.wrap(b)
            h.putShort(2, first.toShort()); h.putShort(16, 24); h.putShort(18, 24); h.putShort(26, 21); h.putShort(28, 21); h.putShort(30, 512); h.putShort(32, 512); h.putShort(34, 48); h.putInt(36, image)
            for (k in 0 until count) { b[48 + k] = (wide(k) + 3).toByte(); if (first == 0x20 && k == 0) continue
                for (y in (if (first == 0x20 && k + 32 in 'a'.code..'z'.code) 8 else 0) until 20) for (x in 1..wide(k)) { val px = k % 21 * 24 + x; val py = k / 21 % 21 * 24 + y
                    val at = image + k / 441 * 65536 + (py / 8 * 64 + px / 8) * 16 + py % 8 * 2 + px % 8 / 4; b[at] = (b[at].toInt() or (3 shl (6 - px % 4 * 2))).toByte() } }
            return b }
        fun ipl() = ByteArray(2 shl 20).also { d -> yay0(sheet(0x8140, 3500) { 20 }).copyInto(d, 0x140000); yay0(sheet(0x20, 224) { 4 + it % 14 }).copyInto(d, 0x1E0000) }
    }

    @Test fun unpacks() {
        // Three bytes as they are, then nine more from three back, then a long one of 20 from one back.
        val d = ByteBuffer.allocate(64).put("Yay0".toByteArray()).putInt(32).putInt(20).putInt(24).putInt(0xE0000000.toInt()).putShort(0x7002).putShort(0x0000).put("abc".toByteArray()).put(2).array()
        assertEquals("abcabcabcabc" + "c".repeat(20), String(CubeFont.unpack(d, 0)!!.first)); assertNull(CubeFont.unpack(d.copyOf(22), 0))
    }
    @Test fun findsAndKeepsOnlyTheFonts() {
        val d = ipl(); val kept = CubeFont.find(d)!!; assertTrue("${kept.size}", kept.size < d.size); val l = CubeFont.letters(kept)!!
        assertEquals(7, l.getValue(' ').third); assertEquals(4 + ('A'.code - 32) % 14 + 3, l.getValue('A').third); assertTrue(l.keys.containsAll("Zz€ßéñあア亜。".toList())); assertFalse('Ω' in l)
        assertNull(CubeFont.find(ByteArray(2 shl 20))); assertNull(CubeFont.find(d.copyOf(1 shl 20))); assertNull(CubeFont.find(ByteArray(0))); assertNull(CubeFont.letters(ByteArray(40)))
        // Without the Japanese one it's still a font; cut off it isn't.
        val west = ByteArray(2 shl 20).also { yay0(sheet(0x20, 224) { 9 }).copyInto(it, 0x1E0000) }; assertFalse('あ' in CubeFont.letters(CubeFont.find(west)!!)!!); assertNull(CubeFont.letters(kept.copyOf(5000)))
    }
    @Test fun tracesOutlinesAndHoles() {
        // A ring of full ink, 6 × 6 with a hole of 2 × 2: two outlines, going round opposite ways, edges halfway between the pixels.
        val px = IntArray(64) { i -> val x = i % 8; val y = i / 8; if (x in 1..6 && y in 1..6 && !(x in 3..4 && y in 3..4)) 3 else 0 }
        fun area(p: FloatArray) = (0 until p.size / 2).sumOf { k -> val n = (k + 1) % (p.size / 2); (p[2 * k] * p[2 * n + 1] - p[2 * n] * p[2 * k + 1]).toDouble() } / 2
        val l = CubeFont.trace(px, 8, 1.5f).map(::area).sortedBy { kotlin.math.abs(it) }; assertEquals(2, l.size); assertTrue("$l", l[0] * l[1] < 0); assertEquals(4.0, kotlin.math.abs(l[0]), 0.6); assertEquals(36.0, kotlin.math.abs(l[1]), 0.6)
        assertTrue(CubeFont.trace(IntArray(64), 8, 1.5f).isEmpty())
    }
    /** The file [PixelTtf] writes: which letters it says it has, and that its sum is right. */
    private fun has(f: ByteArray): Set<Char> { val h = ByteBuffer.wrap(f); assertEquals(0xB1B0AFBA.toInt(), PixelTtf.checksum(f)); val out = HashSet<Char>()
        val at = (0 until h.getShort(4)).first { String(f, 12 + 16 * it, 4) == "cmap" }.let { h.getInt(12 + 16 * it + 8) } + 20; val n = h.getShort(at + 6) / 2
        for (k in 0 until n) { val end = h.getShort(at + 14 + 2 * k).toInt() and 0xFFFF; val from = h.getShort(at + 16 + 2 * n + 2 * k).toInt() and 0xFFFF; if (from != 0xFFFF) for (c in from..end) out += c.toChar() }
        return out }
    @Test fun makesAFont() { val l = has(CubeFont.build(CubeFont.find(ipl())!!, false)!!); assertTrue(l.containsAll(" A€éあ亜".toList())); assertFalse('Ω' in l); assertNull(CubeFont.build(ByteArray(99), false)) }
    /** With IPL_BIN: every letter of every text of ours is in it; with IPL_OUT the font files are put there. */
    @Test fun theRealOne() { val file = System.getenv("IPL_BIN"); assumeTrue(file != null)
        val t0 = System.nanoTime(); val kept = CubeFont.find(File(file!!).readBytes())!!; val all = CubeFont.letters(kept)!!; val plain = CubeFont.build(kept, false)!!; val heavy = CubeFont.build(kept, true)!!
        println("IPL kept ${kept.size}, letters ${all.size}, font ${plain.size} and ${heavy.size}, ${(System.nanoTime() - t0) / 1000000} ms")
        val words = File("src/main/assets/words.txt").readLines().filter { '|' in it && !it.startsWith("#") }
        val lost = words.flatMap { it.toList() }.distinct().filter { it !in all && it != '|' }; println("IPL not in it: ${lost.joinToString("")}"); assertTrue("$lost", lost.all { it in "→\t" || it.isSurrogate() || Character.getType(it) == Character.OTHER_SYMBOL.toInt() })
        for ((c, k) in mapOf('あ' to 'あ', '亜' to '亜', '編' to '編', '一' to '一')) assertTrue("$c", k in all)
        // One is a single stroke, on its side: the kanji are where they should be.
        all.getValue('一').let { (s, k) -> val rows = (0 until 24).count { y -> (0 until 24).count { x -> s.cell(k)[y * 24 + x] > 1 } > 12 }; assertTrue("$rows", rows in 1..4) }
        assertEquals(all.keys, has(plain)); assertEquals(all.keys, has(heavy))
        System.getenv("IPL_OUT")?.let { File(it, "plain.ttf").writeBytes(plain); File(it, "heavy.ttf").writeBytes(heavy) } }
}
