package dev.oddgadgets.handheldstudio

/**
 * A frame made for one photo, around a bigger picture (a panorama, a tall merge): its corners stay, and each side gets longer
 * by repeating a piece of itself, there where the seam shows least. A plain or patterned side grows without a trace, a title
 * on it stays in the middle; a drawing is repeated only when nothing else fits.
 */
object FrameGrow {
    /**
     * [px] ([w] × [h], ARGB) whose photo goes at ([left], [top]), [pw] × [ph], for a photo of [nw] × [nh] (never smaller).
     * [window]: the photo shows through it, and the frame's own drawing can reach over the photo's edges. The middle comes out see-through.
     */
    fun grow(px: IntArray, w: Int, h: Int, left: Int, top: Int, nw: Int, nh: Int, window: Boolean = false, pw: Int = 128, ph: Int = 112): IntArray {
        require(nw >= pw && nh >= ph); if (nw == pw && nh == ph) return px
        val right = w - left - pw; val bottom = h - top - ph; val ow = w + nw - pw; val oh = h + nh - ph
        // How far that drawing reaches in (at most a third of the photo).
        var over = 0
        if (window) for (y in 0 until ph) for (x in 0 until pw) if (px[(top + y) * w + left + x] ushr 24 >= 128) over = maxOf(over, 1 + minOf(minOf(x, pw - 1 - x), minOf(y, ph - 1 - y)))
        val m = minOf(over, 40)
        // Which row or column of the old frame each new one shows, per side.
        val up = stretch(left + m, left + pw - m, nw - pw, w) { a, b -> differ(px, 0, top + m) { y -> y * w + a to y * w + b } }
        val down = stretch(left + m, left + pw - m, nw - pw, w) { a, b -> differ(px, h - bottom - m, h) { y -> y * w + a to y * w + b } }
        val west = stretch(top + m, top + ph - m, nh - ph, h) { a, b -> differ(px, 0, left + m) { x -> a * w + x to b * w + x } }
        val east = stretch(top + m, top + ph - m, nh - ph, h) { a, b -> differ(px, w - right - m, w) { x -> a * w + x to b * w + x } }
        return IntArray(ow * oh) { i -> val x = i % ow; val y = i / ow
            when {
                y < top + m -> px[y * w + up[x]]
                y >= oh - bottom - m -> px[(y - oh + h) * w + down[x]]
                x < left + m -> px[west[y] * w + x]
                x >= ow - right - m -> px[east[y] * w + x - ow + w]
                else -> 0
            } }
    }

    private inline fun differ(px: IntArray, from: Int, to: Int, at: (Int) -> Pair<Int, Int>): Int { var n = 0; for (k in from until to) { val (a, b) = at(k); if (px[a] != px[b]) n++ }; return n }

    /** [n] lines more: a piece of [p] lines ending at [c], [times] times, and one of the [rest] that's left ending at [restAt]. */
    private class Plan(val seams: Int, val p: Int, val c: Int, val times: Int, val rest: Int, val restAt: Int)

    /**
     * For a side [size] long made [by] longer, only between [from] and [to]: which old line each new one shows.
     * [cost] says how much two lines differ.
     */
    private fun stretch(from: Int, to: Int, by: Int, size: Int, cost: (Int, Int) -> Int): IntArray {
        if (by == 0) return IntArray(size) { it }
        val mid = (from + to) / 2
        // The seam when line c - p follows c - 1 (as c does): the 8 lines on either side, compared, so a pattern goes on as it was.
        val same = HashMap<Int, Int>()
        fun lines(a: Int, b: Int) = if (a !in 0 until size || b !in 0 until size) 0 else same.getOrPut(a * size + b) { cost(a, b) }
        fun seam(c: Int, p: Int): Int { var n = 0; for (k in -8..7) n += (if (k == -1 || k == 0) 3 else 1) * lines(c - p + k, c + k); return n }
        /** The fewest seams for [n] more between [lo] and [hi], then the smallest piece (a drawing stays the only one). */
        fun plan(n: Int, lo: Int, hi: Int): Plan {
            val found = HashMap<Int, Pair<Int, Int>>()
            fun at(p: Int) = found.getOrPut(p) { (lo + p until hi).map { c -> seam(c, p) to c }.minWith(compareBy({ it.first }, { kotlin.math.abs(2 * it.second - p - lo - hi) })) }
            return (1..minOf(n, hi - lo - 1)).map { p -> val rest = n % p; val r = if (rest > 0) at(rest) else 0 to 0; Plan(n / p * at(p).first + r.first, p, at(p).second, n / p, rest, r.second) }.minWith(compareBy({ it.seams }, { it.p }))
        }
        val one = listOf(plan(by, from, to))
        // Both halves alike, when that shows no more: what's in the middle stays there.
        val plans = if (by < 2) one else listOf(plan(by - by / 2, from, mid), plan(by / 2, mid, to)).takeIf { l -> l.sumOf { it.seams } <= one[0].seams } ?: one
        var map = IntArray(size) { it }
        fun insert(n: Int, c: Int, times: Int) { val i = map.indexOfLast { it == c - 1 } + 1; map = map.copyOfRange(0, i) + IntArray(n * times) { c - n + it % n } + map.copyOfRange(i, map.size) }
        for (l in plans) { insert(l.p, l.c, l.times); if (l.rest > 0) insert(l.rest, l.restAt, 1) }
        return map
    }
}
