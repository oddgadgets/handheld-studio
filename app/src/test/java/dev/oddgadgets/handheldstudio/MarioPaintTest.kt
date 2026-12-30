package dev.oddgadgets.handheldstudio

import org.junit.Assert.*
import org.junit.Test

class MarioPaintTest {
    private val red = 0xFFFF0000.toInt()

    @Test fun `only its own pictures are on its tab`() {
        fun part(w: Int, h: Int) = CameraSave.Part(w, h, ByteArray(w * h), null)
        assertTrue(MarioPaint.owns(248, 168, null, 0)); for (e in MarioPaint.Sheet.entries) assertTrue(MarioPaint.owns(e.w, e.h, List(e.count) { part(e.w, e.h) }, 200))
        for ((w, h) in listOf(128 to 112, 160 to 144, 256 to 224, 128 to 123, 640 to 480)) assertFalse(MarioPaint.owns(w, h, null, 0))
        // A merge is by what it's made of: a panorama of photos can come out in any size, one of drawings stays theirs.
        assertFalse(MarioPaint.owns(248, 168, List(4) { part(128, 112) }, 0)); assertTrue(MarioPaint.owns(480, 168, List(2) { part(248, 168) }, 0))
        assertFalse(MarioPaint.owns(248, 168, listOf(part(248, 168), part(128, 112)), 0))
        // No contact sheet is one of its sizes either.
        for (n in 1..Merge.SHEET_MAX) for (a in 1..minOf(n, 8)) for (num in listOf(true, false)) Merge.sheetSize(n, a, num).let { (w, h) -> assertFalse("$n $a", MarioPaint.owns(w, h, null, 0)) } }

    @Test fun `a drawing comes out in its colours, on white paper, without the edge`() {
        val d = blank(); dot(d, 0x6000, 4, 4, 1); dot(d, 0x6000, 251, 171, 13); dot(d, 0x6000, 100, 50, 7); dot(d, 0x6000, 0, 0, 1)
        val s = MarioPaint.read(pack(d))!!; val p = s.drawing!!; val px = p.argb()
        assertEquals(248, p.width); assertEquals(168, p.height); assertEquals(red, px[0]); assertEquals(0xFF000000.toInt(), px.last())
        assertEquals(0xFF0000FF.toInt(), px[46 * 248 + 96]); assertEquals(0xFFFFFFFF.toInt(), px[1]); assertEquals(3, p.over!!.count { it != 0 })
        assertTrue(s.frames.isEmpty())
    }
    @Test fun `an animation's pictures, however many it has`() {
        for ((layout, n, w, h) in listOf(listOf(0, 4, 120, 80), listOf(1, 6, 72, 80), listOf(2, 9, 72, 48))) {
            val d = blank(); d[0x5FFC] = layout.toByte(); d[0x5FFE] = 12
            val wide = if (layout == 0) 128 else 80; val high = if (layout == 2) 56 else 88; val left = if (layout == 0) 0 else 8; val cols = if (layout == 0) 2 else 3
            // Each has its dot one further to the right.
            for (i in 0 until n) dot(d, 0, left + i % cols * wide + 4 + i, i / cols * high + 4, 1)
            val s = MarioPaint.read(pack(d))!!; assertNull(s.drawing); assertEquals(n, s.frames.size); assertEquals(16, s.ms)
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
    @Test fun `written twice, padded, or with a copier's header is still the same save`() {
        val d = blank(); dot(d, 0x6000, 40, 40, 1); val good = pack(d)
        fun drawn(b: ByteArray) = MarioPaint.read(b)?.drawing?.over?.count { it == red }
        for (n in listOf(0x10000, 0x20000)) { assertEquals(1, drawn(good.copyOf(n))); assertEquals(1, drawn(ByteArray(n) { good[it % 0x8000] })); assertEquals(1, drawn(good + ByteArray(n - 0x8000) { -1 })) }
        assertEquals(1, drawn(ByteArray(512) + good)); assertEquals(1, drawn(ByteArray(512) + good.copyOf(0x20000)))
        // A few bytes added by an emulator (a clock) don't matter; a whole game isn't a save.
        assertEquals(1, drawn(good + ByteArray(16))); assertNull(drawn(good.copyOf(0x100000))); assertNull(drawn(good.copyOf(0x7FFF)))
    }
    @Test fun `empty pictures of an animation are left out`() {
        val d = blank(); dot(d, 0, 140, 10, 7); val s = MarioPaint.read(pack(d))!!; assertEquals(1, s.frames.size); assertFalse(s.empty); assertTrue(MarioPaint.read(pack(blank()))!!.empty)
    }
    @Test fun `stamps, letters and pages come out of a game, wherever they are in it`() {
        for ((at, book, front) in listOf(Triple(0x50000, 0x72400, 0), Triple(0x20400, 0x40000, 512))) {
            val rom = ByteArray(front) + game(at, book); assertTrue(MarioPaint.isGame(rom))
            val s = MarioPaint.sheets(rom)!!; val l = MarioPaint.stamps(s); assertEquals(120, l.size)
            // The first: a red frame round white, two in from the corner; red is a middle shade, black the darkest, white the lightest.
            val a = l[0]; assertEquals(12, a.w); assertEquals(12, a.h); assertEquals(red, a.argb!![0]); assertEquals(2, a.px[0]); assertEquals(0, a.px[5 * 12 + 5]); assertEquals(-1, a.px[1 * 12 + 1]); assertEquals(0, a.argb!![1 * 12 + 1])
            val fills = MarioPaint.fills(s); assertEquals(90, fills.size); assertTrue(fills.take(15).all { it.argb!!.distinct().size == 1 && it.argb!![0] != 0 }); assertEquals(15, fills.take(15).map { it.argb!![0] }.distinct().size)
            assertEquals(red, fills[15].argb!![0]); assertNotEquals(red, fills[15].argb!![1]); assertEquals(-1, fills[82].px[0]); assertEquals(0, MarioPaint.fills(s.copyOf(24 * 0x800)).size); assertEquals(l.size, MarioPaint.stamps(s.copyOf(24 * 0x800)).size)
            val f = MarioPaint.letters(s)!!; for (c in "Aa5.あア東") assertTrue("$c", f.getValue(c.code).let { it.w in 1..8 && it.h == 8 }); assertTrue(f.containsKey('$'.code))
            // As high as ours, and an accent goes on its own letter.
            assertEquals(8, MarioPaint.font(s).glyphs(s)!!.getValue('A'.code).h); assertTrue(MarioPaint.font(s).glyphs(s)!!.getValue('É'.code).px.size > f.getValue('E'.code).px.size)
            val p = MarioPaint.pages(rom); assertEquals(1, p.size); assertEquals(248 * 168, p[0].size); assertEquals(setOf<Byte>(0, 3), p[0].toSet())
        }
        assertNull(MarioPaint.sheets(ByteArray(0x100000))); assertNull(MarioPaint.sheets(ByteArray(100))); assertEquals(0, MarioPaint.pages(ByteArray(0x100000)).size); assertFalse(MarioPaint.isGame(ByteArray(0x8000))); assertFalse(MarioPaint.isGame(ByteArray(3)))
        assertNull(MarioPaint.sheets(ByteArray(0x100000).also { java.util.Random(3).nextBytes(it) }))
    }
    @Test fun `a stamp keeps its own colours unless a palette is picked`() {
        val s = Draw.Stamp(2, 1, intArrayOf(3, -1), intArrayOf(red, 0)); assertEquals(red, Draw.stamp(IntArray(4), 4, 1, s, 1, 0, 1, Draw.colors(s, null))[0])
        val p = Palettes.builtIn[1]; assertEquals(p.argb(3), Draw.stamp(IntArray(4), 4, 1, s, 1, 0, 1, Draw.colors(s, p))[0]); assertEquals(0, Draw.stamp(IntArray(4), 4, 1, s, 1, 0, 1, Draw.colors(s, null))[1])
    }
    @Test fun `animations are the same only when every picture is`() {
        fun part(v: Int) = CameraSave.Part(1, 1, byteArrayOf(v.toByte()), null)
        assertTrue(Library.samePictures(listOf(part(1), part(2)), listOf(part(1), part(2)))); assertFalse(Library.samePictures(listOf(part(1), part(2)), listOf(part(1), part(3))))
        assertFalse(Library.samePictures(listOf(part(1)), listOf(part(1), part(3)))); assertTrue(Library.samePictures(listOf(part(1)), null)); assertFalse(Library.samePictures(null, listOf(part(1))))
    }
    /** The game itself, when there is one next to the project (never in it). */
    @Test fun `a real game`() { val f = java.io.File(System.getenv("MARIO_PAINT_SFC") ?: "nothing")
        org.junit.Assume.assumeTrue(f.exists()); val b = f.readBytes(); assertTrue(MarioPaint.isGame(b)); val s = MarioPaint.sheets(b)!!; assertEquals(120, MarioPaint.stamps(s).size); assertEquals(90, MarioPaint.fills(s).distinctBy { it.argb!!.toList() }.size); assertEquals(4, MarioPaint.pages(b).size)
        for (c in "Ag.,5") { val g = MarioPaint.letters(s)!!.getValue(c.code); for (y in 0 until g.h) println("LETTER " + (0 until g.w).joinToString("") { if (g[it, y]) "#" else "." }) } }
    /** A real one, when there is one next to the project (never in it). */
    @Test fun `a real save`() { val f = java.io.File(System.getenv("MARIO_PAINT_SRM") ?: "nothing")
        org.junit.Assume.assumeTrue(f.exists()); val s = MarioPaint.read(f.readBytes())!!; println("REAL drawing ${s.drawing?.over?.count { it != 0 }} frames ${s.frames.size} ms ${s.ms}") }

    companion object {
        /** A made-up game: noise, with a page of plain colours, stamps and letters from [at], and a page to colour at [book]. */
        fun game(at: Int, book: Int): ByteArray { val rom = ByteArray(0x100000).also { java.util.Random(7).nextBytes(it) }
            "MARIOPAINT           ".toByteArray().copyInto(rom, 0x7FC0); rom.fill(0, at, at + 32 * 0x800); rom.fill(0, book - 0x400, book + 23 * 0x400)
            fun put(from: Int, across: Int, x: Int, y: Int, c: Int) { val t = from + (y / 8 * across + x / 8) * 32 + y % 8 * 2; for ((k, o) in listOf(0, 1, 16, 17).withIndex()) if (c shr k and 1 != 0) rom[t + o] = (rom[t + o].toInt() or (0x80 shr x % 8)).toByte() }
            for (p in 0 until 32) for (n in 0 until 15) { val item = at + p * 0x800 + n / 8 * 0x400 + n % 8 * 64
                for (y in 0 until 16) for (x in 0 until 16) { val c = if (p == 0) n + 1 else if (p < 6) (if (p == 5 && n == 7 && x < 4) 0 else if ((x / p + y / p) % 2 == 0) n + 1 else (n + p) % 15 + 1) else if (p < 8) 0 else if (p < 16) { val edge = maxOf(kotlin.math.abs(2 * x - 15), kotlin.math.abs(2 * y - 15)); if (edge == 11) n % 11 + 1 else if (edge < 9) 12 else 0 }
                    else if (y in 5..10 && x in 4..10 && (x * 3 + y * 5 + n + p * 7) % 3 != 0) 15 else 0; if (c != 0) put(item, 16, x, y, c) } }
            for (y in 4 until 172) for (x in 4 until 252) put(book, 32, x, y, if ((x + y) % 20 == 9) 13 else 12)
            return rom }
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
