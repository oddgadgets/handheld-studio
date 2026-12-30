package dev.oddgadgets.handheldstudio

import java.util.PriorityQueue
import kotlin.math.abs
import kotlin.math.ln

/**
 * Pictures into a copy of Mario Paint's save: the other way round from [MarioPaint.read]. How it's packed and checked comes from
 * the game itself: its own loading code, run on what this writes, takes it and unpacks the same.
 */
object PaintSave {
    /** An animation for it: as many pictures as [sheet] has, in the game's colour numbers, [ms] each. */
    class Moving(val sheet: MarioPaint.Sheet, val frames: List<ByteArray>, val ms: Int)

    /**
     * [file], a save, with [drawing] (colour numbers, [MarioPaint.W] × [MarioPaint.H]) or [moving] in place of its own; [alone]: without its
     * other picture, for the room. The song stays, unless there's another [song]. Null when it's too much for a save.
     */
    fun write(file: ByteArray, drawing: ByteArray? = null, moving: Moving? = null, alone: Boolean = false, song: PaintSong? = null): ByteArray? {
        val was = MarioPaint.unpack(file) ?: throw java.io.IOException("That's not a Mario Paint save."); val d = was.copyOf(SIZE)
        if (drawing != null || alone) { d.fill(0, MarioPaint.DRAWING, MarioPaint.SONG); if (drawing != null) put(d, MarioPaint.DRAWING, MarioPaint.EDGE, MarioPaint.EDGE, drawing, MarioPaint.W) }
        if (moving != null || alone && drawing != null) {
            // As the game starts a new one: no path, in the middle.
            d.fill(0, MarioPaint.ANIM, MarioPaint.DRAWING); d[PATH + 2] = 0x80.toByte(); d[PATH + 3] = 0x80.toByte(); d[PATH_END] = 4; d[MarioPaint.SPEED] = 2
            if (moving != null) { d[MarioPaint.LAYOUT] = moving.sheet.ordinal.toByte(); d[MarioPaint.SPEED] = speed(moving.ms).toByte()
                moving.frames.take(moving.sheet.count).forEachIndexed { i, f -> put(d, MarioPaint.ANIM, moving.sheet.x(i), moving.sheet.y(i), f, moving.sheet.w) } }
        }
        if (song != null) { fun num(at: Int, n: Int) = (0 until n).fold(0L) { v, i -> v or ((was[MarioPaint.SONG + PaintSong.NOTES + at + i].toLong() and 255) shl 8 * i) }
            // What the game counts by goes with its slider, and the European one counts faster: as the save has it.
            val eu = num(6, 4) == (num(4, 2) + 14) * PaintSong.PACE_EU; val pace = (song.slider + 14) * (if (eu) PaintSong.PACE_EU else PaintSong.PACE)
            song.data.copyInto(d, MarioPaint.SONG); for (i in 0..3) d[MarioPaint.SONG + PaintSong.NOTES + 6 + i] = (pace shr 8 * i).toByte() }
        val packed = pack(d) ?: return null
        val old = SuperBorders.plain(file); val new = old.copyOf(0x8000); packed.copyInto(new, HEAD); check(new)
        // Never one that doesn't come back out as it went in.
        if (MarioPaint.unpack(new)?.copyOf(SIZE)?.contentEquals(d) != true) throw java.io.IOException("That didn't work.")
        // As big as it was, with a copier's bytes in front and every copy of it alike.
        val out = file.copyOf(); val front = file.size - old.size
        for (at in 0..old.size - 0x8000 step 0x8000) if (at == 0 || (0 until 0x8000).all { old[at + it] == old[it] }) new.copyInto(out, front + at)
        return out
    }

    /** What the game unpacks, to the byte. */
    private const val SIZE = 0xBA52; private const val PATH = 0x5800; private const val PATH_END = 0x5FFA
    /** From here on it's packed: how much, the tree, the bits. Before it: the game's own settings, left alone. */
    private const val HEAD = 0x7FE; private const val ROOM = 0x7000
    private fun speed(ms: Int) = MarioPaint.STAYS.indices.minBy { abs(ln(MarioPaint.STAYS[it] * 1000 / 60f) - ln(ms.coerceAtLeast(1).toFloat())) }

    private fun put(d: ByteArray, at: Int, x0: Int, y0: Int, px: ByteArray, w: Int) { for (i in px.indices) { val c = px[i].toInt(); if (c == 0) continue
        val x = x0 + i % w; val y = y0 + i / w; val t = at + (y / 8 * MarioPaint.ACROSS + x / 8) * 32 + y % 8 * 2
        for (k in 0..3) if (c shr k and 1 != 0) { val o = t + (k and 1) + (k shr 1) * 16; d[o] = (d[o].toInt() or (0x80 shr x % 8)).toByte() } } }

    /** The game's own sum of what's packed. */
    private fun check(s: ByteArray) { fun w(at: Int) = (s[at].toInt() and 255) or (s[at + 1].toInt() and 255 shl 8)
        fun put(at: Int, v: Int) { s[at] = v.toByte(); s[at + 1] = (v shr 8).toByte() }
        var sum = 0x7003; var xor = 0x2122; var carry = 0
        for (at in (0x7FFE downTo 0x800 step 2) + HEAD) { val v = w(at); val t = sum + v + carry; sum = t and 0xFFFF; carry = t shr 16; xor = xor xor v }
        put(0x7C2, sum); put(0x7C4, xor) }

    /** [d] from [HEAD] to the end of a save; null when it's too much. */
    private fun pack(d: ByteArray): ByteArray? {
        val far = Copies(d)
        // What a byte costs decides which copies are worth it, and the other way round: a few times over.
        var cost = IntArray(256) { 8 }; var best: ByteArray? = null; var tree: Tree? = null
        repeat(4) { val s = far.stream(cost); val t = Tree(s); if (tree == null || t.bits < tree!!.bits) { best = s; tree = t }; cost = IntArray(256) { t.length[it].takeIf { l -> l > 0 } ?: 14 } }
        return tree!!.write(best!!)
    }

    /** Where the same bytes were up to 255 back, for each place in [d]. */
    private class Copies(val d: ByteArray) {
        private val long = IntArray(d.size); private val back = IntArray(d.size)
        init { for (i in 1 until d.size) { var n = 0; val most = minOf(127, d.size - i)
            for (o in 1..minOf(255, i)) { if (n > 0 && d[i + n - 1] != d[i + n - 1 - o]) continue
                var k = 0; while (k < most && d[i + k] == d[i + k - o]) k++
                if (k > n) { n = k; back[i] = o; if (n == most) break } }
            long[i] = n } }
        /** The fewest bits: from the end, what's left costs after a copy, or in a run of bytes as they are. */
        fun stream(cost: IntArray): ByteArray { val n = d.size; val fresh = IntArray(n + 1); val inRun = IntArray(n + 1); val take = IntArray(n)
            for (i in n - 1 downTo 0) { val c = cost[d[i].toInt() and 255]; var b = 14 + c + inRun[i + 1]; val o = if (long[i] > 1) cost[back[i]] else 0
                for (k in 2..long[i]) { val v = o + cost[0x80 + k] + fresh[i + k]; if (v < b) { b = v; take[i] = k } }
                fresh[i] = b; inRun[i] = minOf(c + inRun[i + 1], b) }
            val out = java.io.ByteArrayOutputStream(); var i = 0
            while (i < n) { if (take[i] > 0) { out.write(back[i]); out.write(0x80 + take[i]); i += take[i]; continue }
                var e = i + 1; while (e < n && e - i < 0x7FFF && !(take[e] > 0 && inRun[e] == fresh[e])) e++
                out.write(e - i and 255); out.write(e - i shr 8); out.write(d, i, e - i); i = e }
            return out.toByteArray() }
    }

    /** The Huffman tree for [s]. */
    private class Tree(s: ByteArray) {
        private class Node(val n: Int, val byte: Int, val zero: Node? = null, val one: Node? = null)
        val length = IntArray(256); private val code = IntArray(256); private val words = ArrayList<Int>()
        init { val f = IntArray(256); for (b in s) f[b.toInt() and 255]++
            val q = PriorityQueue<Node>(compareBy({ it.n }, { it.byte })); var made = 256
            f.forEachIndexed { b, n -> if (n > 0) q += Node(n, b) }
            while (q.size > 1) { val a = q.poll()!!; val b = q.poll()!!; q += Node(a.n + b.n, made++, a, b) }
            // Two words a node: where 0 and 1 lead, or 0 and the byte.
            val all = arrayListOf(Triple(q.poll()!!, 0, 0)); var k = 0
            while (k < all.size) { val (t, c, l) = all[k++]
                if (t.zero == null) { words += 0; words += t.byte; length[t.byte] = l; code[t.byte] = c }
                else { words += all.size * 4; all += Triple(t.zero, c shl 1, l + 1); words += all.size * 4; all += Triple(t.one!!, c shl 1 or 1, l + 1) } } }
        val bits = s.sumOf { length[it.toInt() and 255] }

        fun write(s: ByteArray): ByteArray? { val size = (bits + 15) / 16 * 2; if (size > ROOM) return null
            val out = ByteArray(0x8000 - HEAD); fun put(at: Int, v: Int) { out[at - HEAD] = v.toByte(); out[at + 1 - HEAD] = (v shr 8).toByte() }
            put(HEAD, 0x800 + size); words.forEachIndexed { i, v -> put(0x800 + i * 2, v) }
            var at = 0
            s.forEachIndexed { i, b -> val c = code[b.toInt() and 255]; val l = length[b.toInt() and 255]
                for (k in l - 1 downTo 0) { if (c shr k and 1 != 0) { val o = 0x1000 - HEAD + at / 16 * 2 + (if (at and 8 == 0) 1 else 0); out[o] = (out[o].toInt() or (0x80 shr (at and 7))).toByte() }; at++ }
                // The game unpacks this into the same memory, right behind what it still has to read: never past it.
                if (i + 16 >= 0xD800 - size + (at - 1) / 16 * 2 && i < s.size - 1) return null }
            return out }
    }

    // ----- a picture in its colours -----

    class Still(val w: Int, val h: Int, val argb: IntArray)
    /** A Game Boy photo's four shades in the game's own white, greys and black. */
    fun still(px: ByteArray, w: Int, h: Int) = Still(w, h, IntArray(px.size) { MarioPaint.argb(SHADES[px[it].toInt() and 3]) })
    private val SHADES = intArrayOf(12, 15, 14, 13)
    /** A colour one; what's only drawn on white (one out of Mario Paint) stays on the game's paper. */
    fun still(c: ColorCombine.Layers) = Still(c.width, c.height, c.over?.takeIf { c.layers.all { l -> l == null || l.all { b -> b.toInt() == 0 } } } ?: c.argb())
    /** Turned right [n] times. */
    fun turned(s: Still, n: Int): Still = if (n and 3 == 0) s else turned(Still(s.h, s.w, IntArray(s.argb.size) { s.argb[(s.h - 1 - it % s.h) * s.w + it / s.h] }), n - 1)

    /** [s], [k] times as big with its corner at [left], [top], on [w] × [h] dots; nothing around it. */
    fun placed(s: Still, w: Int, h: Int, k: Float, left: Float, top: Float): IntArray {
        val out = IntArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            val sx = (x + 0.5f - left) / k; val sy = (y + 0.5f - top) / k; if (sx < 0 || sy < 0 || sx >= s.w || sy >= s.h) continue
            if (k >= 1f) { out[y * w + x] = s.argb[sy.toInt() * s.w + sx.toInt()].let { if (it ushr 24 == 0) 0 else over(it) }; continue }
            // Smaller: all that comes together in a dot.
            val x0 = ((x - left) / k).toInt().coerceIn(0, s.w - 1); val x1 = ((x + 1 - left) / k).toInt().coerceIn(x0 + 1, s.w); val y0 = ((y - top) / k).toInt().coerceIn(0, s.h - 1); val y1 = ((y + 1 - top) / k).toInt().coerceIn(y0 + 1, s.h)
            var r = 0; var g = 0; var b = 0; for (v in y0 until y1) for (u in x0 until x1) { val c = over(s.argb[v * s.w + u]); r += c shr 16 and 255; g += c shr 8 and 255; b += c and 255 }
            val n = (x1 - x0) * (y1 - y0); out[y * w + x] = 0xFF000000.toInt() or (r / n shl 16) or (g / n shl 8) or b / n }
        return out
    }
    /** What's see-through is white. */
    private fun over(c: Int): Int { val a = c ushr 24; if (a == 255) return c; fun p(s: Int) = ((c shr s and 255) * a + 255 * (255 - a)) / 255 shl s
        return 0xFF000000.toInt() or p(16) or p(8) or p(0) }

    /** Whether [argb] has colours the game doesn't. */
    fun others(argb: IntArray) = argb.any { it != 0 && MarioPaint.number(it) == 0 }
    /** [argb] in the game's colours (only its greys when there's no colour in it), 0 where there's nothing; [mixed]: what's missing goes into the dots next to it. */
    fun colors(argb: IntArray, w: Int, mixed: Boolean): ByteArray { val h = argb.size / w; val left = FloatArray((w + 2) * 3); var next = FloatArray((w + 2) * 3)
        val out = ByteArray(argb.size); val v = IntArray(3)
        val from = if (argb.all { (it shr 16 and 255) == (it and 255) && (it shr 8 and 255) == (it and 255) }) SHADES.min() else 1
        for (y in 0 until h) { for (x in 0 until w) { val c = argb[y * w + x]; if (c == 0) continue
            for (j in 0..2) v[j] = ((c shr 16 - 8 * j and 255) + left[(x + 1) * 3 + j]).toInt().coerceIn(0, 255)
            val n = MarioPaint.nearest(v[0], v[1], v[2], from); out[y * w + x] = n.toByte()
            if (mixed) { val got = MarioPaint.argb(n); for (j in 0..2) { val e = v[j] - (got shr 16 - 8 * j and 255); left[(x + 2) * 3 + j] += e * 7 / 16f; next[x * 3 + j] += e * 3 / 16f; next[(x + 1) * 3 + j] += e * 5 / 16f; next[(x + 2) * 3 + j] += e / 16f } } }
            next.copyInto(left); next = FloatArray(next.size) }
        return out }
    /** To look at: white where there's nothing, like the game's paper. */
    fun shown(px: ByteArray) = IntArray(px.size) { if (px[it].toInt() == 0) -1 else MarioPaint.argb(px[it].toInt()) }

    /** The sheet [n] pictures fit best: round and round, else with a few staying longer, else the most it has. */
    fun sheet(n: Int) = MarioPaint.Sheet.entries.let { l -> l.firstOrNull { it.count % n == 0 } ?: l.firstOrNull { it.count >= n } ?: l.last() }
    /** Which of [n] pictures, [ms] each, go on [count] places, and how long each stays. */
    fun picks(n: Int, count: Int, ms: Int): Pair<List<Int>, Int> = if (count % n == 0) List(count) { it % n } to ms else List(count) { it * n / count } to (ms.toLong() * n / count).toInt()
}
