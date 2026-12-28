package dev.oddgadgets.handheldstudio

import kotlin.math.abs

/**
 * What an eye between the two would have seen, for a photo that has only the two (a 3DS's): a wiggle through these
 * moves instead of jumping. How far apart each point is in the two pictures ([Match]) is found by semi-global matching
 * (Hirschmüller's: census of the brightness round each point, smoothed along eight directions) at about [WORK] pixels
 * wide; a view is then drawn from both eyes, each where it can see that spot.
 */
object StereoViews {
    private const val WORK = 320
    private const val REACH = 32          // looked for this far either side of the middle's, at the working size
    private const val ALIKE = 20          // of the 63 points round it, so many may differ
    private const val SMALL = 8; private const val BIG = 70
    private const val NOISE = 3           // brighter by this much counts: a bare wall is bare, not its grain
    private const val SPECK = 150         // a patch smaller than this, apart from all round it, is a mistake
    /** Below this share of points that both eyes agree on, there's nothing to go by. */
    const val ENOUGH = 0.6f

    /** Each left point's place in the right picture (x + left[i]), the same back (x − right[i]), and how much of it both agree on. */
    class Match(val w: Int, val h: Int, val q: Int, val left: FloatArray, val right: FloatArray, val sure: Float)

    /** [l] and [r] are brightness, [w] × [h]; [dx], [dy] = how the middle lines up ([Stereo.align]). */
    fun match(l: IntArray, r: IntArray, w: Int, h: Int, dx: Int, dy: Int): Match {
        val q = ((w + WORK / 2) / WORK).coerceAtLeast(1); val sw = w / q; val sh = h / q
        fun small(a: IntArray, down: Int) = IntArray(sw * sh) { i -> var s = 0
            for (yy in 0 until q) { val y = (i / sw * q + yy + down).coerceIn(0, h - 1); for (xx in 0 until q) s += a[y * w + i % sw * q + xx] }; s / (q * q) }
        val ls = small(l, 0); val rs = small(r, dy); val cl = census(ls, sw, sh); val cr = census(rs, sw, sh)
        val mid = Math.round(dx.toFloat() / q); val n = 2 * REACH + 1; val from = mid - REACH
        val cost = ByteArray(sw * sh * n)
        for (y in 0 until sh) for (x in 0 until sw) { val i = y * sw + x
            for (k in 0 until n) { val xx = x + from + k; cost[i * n + k] = (if (xx in 0 until sw) java.lang.Long.bitCount(cl[i] xor cr[y * sw + xx]) else 24).toByte() } }
        val sum = IntArray(cost.size)
        for ((px, py) in listOf(1 to 0, -1 to 0, 0 to 1, 0 to -1, 1 to 1, -1 to -1, 1 to -1, -1 to 1)) along(cost, sum, sw, sh, n, px, py)
        val a = best(sw, sh, n, from) { i, k -> sum[i * n + k] }
        // The same sums seen from the right: its point x is the left's x − d.
        val b = best(sw, sh, n, from) { i, k -> val x = i % sw - from - k; if (x in 0 until sw) sum[(i / sw * sw + x) * n + k] else Int.MAX_VALUE }
        var ok = 0
        fun checked(m: FloatArray, other: FloatArray, sign: Int) = FloatArray(m.size) { i -> val d = Math.round(m[i]); val x = i % sw + sign * d
            if (x in 0 until sw && abs(other[i / sw * sw + x] - m[i]) <= 1.5f) {
                // Agreed on, and alike as well: two pictures of different things agree on something too.
                if (cost[(if (sign > 0) i else i / sw * sw + x) * n + (d - from).coerceIn(0, n - 1)] <= ALIKE) { ok++; m[i] } else Float.NaN
            } else Float.NaN }
        val la = checked(a, b, 1); val rb = checked(b, a, -1)
        return Match(sw, sh, q, snapped(filled(specks(la, sw, sh), sw, sh), ls, sw, sh, from, n), snapped(filled(specks(rb, sw, sh), sw, sh), rs, sw, sh, from, n), ok.toFloat() / (2 * a.size))
    }

    /** Which of the points round each one are brighter than it: the same whatever the light. */
    private fun census(a: IntArray, w: Int, h: Int) = LongArray(a.size) { i -> val x = i % w; val y = i / w; var c = 0L; val v = a[i]
        for (yy in -3..3) for (xx in -4..4) c = c shl 1 or (if (a[(y + yy).coerceIn(0, h - 1) * w + (x + xx).coerceIn(0, w - 1)] > v + NOISE) 1L else 0L); c }

    /** One direction's smoothing, added to [sum]: a step of one costs a little, a jump more. */
    private fun along(cost: ByteArray, sum: IntArray, w: Int, h: Int, n: Int, px: Int, py: Int) {
        // Only the row before is needed (or, along a row, the point before).
        var last = IntArray(w * n); var now = IntArray(w * n); val lastMin = IntArray(w); val nowMin = IntArray(w)
        val ys = if (py < 0) h - 1 downTo 0 else 0 until h; val xs = if (px < 0) w - 1 downTo 0 else 0 until w
        for (y in ys) {
            for (x in xs) {
                val fx = x - px; val inside = fx in 0 until w && y - py in 0 until h
                val src = if (py == 0) now else last; val mins = if (py == 0) nowMin else lastMin
                var least = Int.MAX_VALUE; val at = (y * w + x) * n; val to = x * n; val f = fx * n
                val m = if (inside) mins[fx] else 0
                for (k in 0 until n) {
                    var v = cost[at + k].toInt()
                    if (inside) {
                        var b = src[f + k]; if (k > 0) b = minOf(b, src[f + k - 1] + SMALL); if (k < n - 1) b = minOf(b, src[f + k + 1] + SMALL)
                        v += minOf(b, m + BIG) - m
                    }
                    now[to + k] = v; sum[at + k] += v; if (v < least) least = v
                }
                nowMin[x] = least
            }
            if (py != 0) { val t = last; last = now; now = t; nowMin.copyInto(lastMin) }
        }
    }

    private inline fun best(w: Int, h: Int, n: Int, from: Int, at: (Int, Int) -> Int) = FloatArray(w * h) { i ->
        var k = 0; var v = Int.MAX_VALUE; for (j in 0 until n) { val c = at(i, j); if (c < v) { v = c; k = j } }
        // Between two steps: where the curve through the neighbours is lowest.
        var part = 0f
        if (k in 1 until n - 1) { val a = at(i, k - 1); val b = at(i, k + 1); if (a != Int.MAX_VALUE && b != Int.MAX_VALUE) { val d = a + b - 2 * v; if (d > 0) part = (a - b) / (2f * d) } }
        from + k + part }

    /** Leaves out small patches that are nearer or farther than all round them. */
    private fun specks(m: FloatArray, w: Int, h: Int): FloatArray { val seen = BooleanArray(m.size); val q = IntArray(m.size)
        for (s in m.indices) { if (seen[s] || m[s].isNaN()) continue
            var a = 0; var b = 0; q[b++] = s; seen[s] = true
            while (a < b) { val i = q[a++]; val x = i % w; val v = m[i]
                fun go(j: Int) { if (!seen[j] && abs(m[j] - v) <= 1f) { seen[j] = true; q[b++] = j } }
                if (x > 0) go(i - 1); if (x < w - 1) go(i + 1); if (i >= w) go(i - w); if (i < m.size - w) go(i + w) }
            if (b < SPECK) for (k in 0 until b) m[q[k]] = Float.NaN }
        return m }

    /** What only one eye sees is part of what's behind: the farther (greater) of its neighbours in the row. */
    private fun filled(m: FloatArray, w: Int, h: Int): FloatArray { val o = m.copyOf()
        for (y in 0 until h) { var x = 0
            while (x < w) { if (!m[y * w + x].isNaN()) { x++; continue }
                var e = x; while (e < w && m[y * w + e].isNaN()) e++
                val a = if (x > 0) m[y * w + x - 1] else Float.NaN; val b = if (e < w) m[y * w + e] else Float.NaN
                val v = if (a.isNaN()) b else if (b.isNaN()) a else maxOf(a, b)
                for (k in x until e) o[y * w + k] = if (v.isNaN()) 0f else v; x = e } }
        return o }

    /**
     * The middle value of those round each point, the ones that look like it ([a]) counting most: an edge in depth moves
     * onto the edge in the picture, and a lone mistake goes.
     */
    private fun snapped(m: FloatArray, a: IntArray, w: Int, h: Int, from: Int, n: Int): FloatArray {
        val like = IntArray(256) { (1000 * kotlin.math.exp(-it / 9.0)).toInt() + 1 }; val bins = 2 * n; val weight = IntArray(bins)
        val o = FloatArray(m.size) { i -> val x = i % w; val y = i / w; weight.fill(0); var all = 0
            for (yy in maxOf(0, y - 6)..minOf(h - 1, y + 6)) for (xx in maxOf(0, x - 6)..minOf(w - 1, x + 6)) { val j = yy * w + xx
                val k = like[abs(a[j] - a[i])]; weight[((m[j] - from) * 2 + 0.5f).toInt().coerceIn(0, bins - 1)] += k; all += k }
            var k = 0; var sum = weight[0]; while (sum * 2 < all) sum += weight[++k]
            from + k / 2f }
        // Halves of a step made even again, never over an edge.
        return FloatArray(m.size) { i -> val x = i % w; val y = i / w; var s = 0f; var c = 0
            for (yy in maxOf(0, y - 1)..minOf(h - 1, y + 1)) for (xx in maxOf(0, x - 1)..minOf(w - 1, x + 1)) { val v = o[yy * w + xx]; if (abs(v - o[i]) <= 1f) { s += v; c++ } }
            s / c }
    }

    /** The view [t] of the way from the left eye (0) to the right (1): [l] and [r] are colors, [w] × [h], [dy] as in [match]. */
    fun view(l: IntArray, r: IntArray, w: Int, h: Int, m: Match, dy: Int, t: Float): IntArray {
        val out = IntArray(w * h); val row = FloatArray(m.w); val sureOne = 1.5f
        // Up and down the eyes differ by [dy] all over: that goes along with the way too.
        val down = Math.round(dy * t)
        for (sy in 0 until m.h) {
            // How far apart what's at each place of this view is: the nearest (smallest) thing that lands there.
            row.fill(Float.NaN)
            fun land(x: Float, d: Float) { val i = Math.round(x); if (i in 0 until m.w && !(row[i] <= d)) row[i] = d }
            for (x in 0 until m.w) { val a = m.left[sy * m.w + x]; land(x + a * t, a); val b = m.right[sy * m.w + x]; land(x - b * (1 - t), b) }
            val whole = filled(row, m.w, 1)
            val top = if (sy == 0) minOf(0, -down) else sy * m.q; val end = if (sy == m.h - 1) maxOf(h, h - down) else (sy + 1) * m.q
            for (y in top until end) { if (y + down !in 0 until h) continue; for (x in 0 until w) {
                val sx = (x.toFloat() / m.q).toInt().coerceAtMost(m.w - 1); val d = whole[sx]
                val lx = x - d * m.q * t; val rx = x + d * m.q * (1 - t)
                fun sees(map: FloatArray, at: Float) = at > -1 && at < w && abs(map[sy * m.w + (at / m.q).toInt().coerceIn(0, m.w - 1)] - d) <= sureOne
                val a = sees(m.left, lx); val b = sees(m.right, rx)
                val part = if (a == b) t else if (a) 0f else 1f
                out[(y + down) * w + x] = mix(pick(l, w, h, lx, y), pick(r, w, h, rx, y + dy), part)
            } }
        }
        return out
    }
    private fun pick(p: IntArray, w: Int, h: Int, x: Float, y: Int): Int { val yy = y.coerceIn(0, h - 1) * w; val f = kotlin.math.floor(x); val i = f.toInt()
        return mix(p[yy + i.coerceIn(0, w - 1)], p[yy + (i + 1).coerceIn(0, w - 1)], x - f) }
    private fun mix(a: Int, b: Int, t: Float): Int { if (t <= 0f) return a; if (t >= 1f) return b
        fun c(s: Int) = ((a shr s and 255) + ((b shr s and 255) - (a shr s and 255)) * t + 0.5f).toInt() shl s
        return -0x1000000 or c(16) or c(8) or c(0) }
}
