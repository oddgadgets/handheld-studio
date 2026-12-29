package dev.oddgadgets.handheldstudio

import org.junit.Assert.*
import org.junit.Test

class MarioPaintTest {
    private val red = 0xFFFF0000.toInt()

    @Test fun `a drawing comes out in its colours, on white paper, without the edge`() {
        val d = blank(); dot(d, 0x6000, 4, 4, 1); dot(d, 0x6000, 251, 171, 13); dot(d, 0x6000, 100, 50, 7); dot(d, 0x6000, 0, 0, 1)
        val s = MarioPaint.read(pack(d))!!; val p = s.drawing!!; val px = p.argb()
        assertEquals(248, p.width); assertEquals(168, p.height); assertEquals(red, px[0]); assertEquals(0xFF000000.toInt(), px.last())
        assertEquals(0xFF0000FF.toInt(), px[46 * 248 + 96]); assertEquals(0xFFFFFFFF.toInt(), px[1]); assertEquals(3, p.over!!.count { it != 0 })
        assertTrue(s.frames.isEmpty())
    }
    @Test fun `an animation's pictures, however many it has`() {
        for ((layout, n, w, h) in listOf(listOf(0, 4, 120, 80), listOf(1, 6, 72, 80), listOf(2, 9, 72, 48))) {
            val d = blank(); d[0x5FF8] = layout.toByte(); d[0x5FFE] = 12
            val wide = if (layout == 0) 128 else 80; val high = if (layout == 2) 56 else 88; val left = if (layout == 0) 0 else 8; val cols = if (layout == 0) 2 else 3
            // Each has its dot one further to the right.
            for (i in 0 until n) dot(d, 0, left + i % cols * wide + 4 + i, i / cols * high + 4, 1)
            val s = MarioPaint.read(pack(d))!!; assertNull(s.drawing); assertEquals(n, s.frames.size); assertEquals(50, s.ms)
            s.frames.forEachIndexed { i, f -> assertEquals(w, f.width); assertEquals(h, f.height); assertEquals(i, f.over!!.indexOfFirst { it == red }); assertEquals(1, f.over!!.count { it != 0 }) }
        }
    }
    @Test fun `anything else is no such save`() {
        assertFalse(MarioPaint.looksLike(ByteArray(0))); assertFalse(MarioPaint.looksLike(ByteArray(0x8000))); assertFalse(MarioPaint.looksLike(ByteArray(0x8000) { -1 })); assertFalse(MarioPaint.looksLike(ByteArray(0x20000)))
        val r = java.util.Random(5); repeat(200) { assertFalse(MarioPaint.looksLike(ByteArray(0x8000).also(r::nextBytes))) }
        val good = pack(blank()); assertTrue(MarioPaint.looksLike(good)); assertNull(MarioPaint.read(good)!!.drawing)
        // Cut short or damaged: never a crash.
        assertFalse(MarioPaint.looksLike(good.copyOf(0x4000)))
        repeat(300) { MarioPaint.read(good.copyOf().also { b -> repeat(8) { b[0x7FE + r.nextInt(0x1000)] = r.nextInt().toByte() } }) }
    }
    /** A real one, when there is one next to the project (never in it). */
    @Test fun `a real save`() { val f = java.io.File(System.getenv("MARIO_PAINT_SRM") ?: "nothing")
        org.junit.Assume.assumeTrue(f.exists()); val s = MarioPaint.read(f.readBytes())!!; println("REAL drawing ${s.drawing?.over?.count { it != 0 }} frames ${s.frames.size} ms ${s.ms}") }

    companion object {
        fun blank() = ByteArray(0xBA58)
        fun dot(d: ByteArray, at: Int, x: Int, y: Int, c: Int) { val t = at + (y / 8 * 32 + x / 8) * 32 + y % 8 * 2
            for ((k, o) in listOf(0, 1, 16, 17).withIndex()) if (c shr k and 1 != 0) d[t + o] = (d[t + o].toInt() or (0x80 shr x % 8)).toByte() }
        /** Packed as the game does, only simpler: every byte 8 bits, and copies of the byte before. */
        fun pack(d: ByteArray): ByteArray {
            val lz = ArrayList<Int>(); var i = 0
            while (i < d.size) {
                var run = 0; while (i > 0 && run < 0x7F && i + run < d.size && d[i + run] == d[i - 1]) run++
                if (run >= 3) { lz += 1; lz += 0x80 + run; i += run; continue }
                lz += 1; lz += 0; lz += d[i++].toInt() and 255
            }
            if (lz.size % 2 != 0) lz += 0
            val out = ByteArray(0x8000); fun word(at: Int, v: Int) { out[at] = v.toByte(); out[at + 1] = (v shr 8).toByte() }
            // A full tree: node n leads to 2n + 1 and 2n + 2, the last 256 are the bytes.
            for (n in 0 until 511) if (n < 255) { word(0x800 + n * 4, (2 * n + 1) * 4); word(0x802 + n * 4, (2 * n + 2) * 4) } else word(0x802 + n * 4, n - 255)
            for (k in lz.indices step 2) word(0x1000 + k, lz[k] shl 8 or lz[k + 1])
            word(0x7FE, 0x800 + lz.size); return out
        }
    }
}
