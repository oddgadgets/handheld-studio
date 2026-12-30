package dev.oddgadgets.handheldstudio

/** A GIF read as what it is: pictures one after the other (the phone's own reader only gives the first). [Merge.gif] writes them. */
class GifFile private constructor(private val b: ByteArray, val w: Int, val h: Int, private val parts: List<Part>) {
    private class Part(val x: Int, val y: Int, val w: Int, val h: Int, val laced: Boolean, val table: Int, val colors: Int, val clear: Int, val after: Int, val delay: Int, val data: Int)
    val count get() = parts.size
    /** How long a picture stays: most of them, so one that's held doesn't slow the rest. As browsers do, next to nothing is a tenth of a second. */
    val ms: Int get() = parts.map { if (it.delay <= 1) 100 else it.delay * 10 }.sorted()[parts.size / 2]

    /** Every picture whole, on white, until [f] says no. The array is used again for the next. */
    fun play(f: (Int, IntArray) -> Boolean) {
        val all = IntArray(w * h); val out = IntArray(w * h)
        for ((i, p) in parts.withIndex()) {
            val was = if (p.after == 3) all.copyOf() else null; val px = dots(p)
            for (k in px.indices) { val c = px[k].toInt() and 255; if (px[k] < 0 && c == 255 && p.colors < 256 || c == p.clear || c >= p.colors) continue
                val y = p.y + (if (p.laced) laced(k / p.w, p.h) else k / p.w); val x = p.x + k % p.w; if (x >= w || y >= h) continue
                val t = p.table + c * 3; all[y * w + x] = 0xFF000000.toInt() or (u8(t) shl 16) or (u8(t + 1) shl 8) or u8(t + 2) }
            for (k in all.indices) out[k] = if (all[k] == 0) -1 else all[k]
            if (!f(i, out)) return
            if (was != null) was.copyInto(all) else if (p.after == 2) for (y in p.y until minOf(h, p.y + p.h)) all.fill(0, y * w + minOf(w, p.x), y * w + minOf(w, p.x + p.w))
        }
    }
    /** Which row the [n]th one read is: every eighth first, then the ones between. */
    private fun laced(n: Int, h: Int): Int { var k = n; for ((from, step) in listOf(0 to 8, 4 to 8, 2 to 4, 1 to 2)) { val rows = (h - from + step - 1) / step; if (k < rows) return from + k * step; k -= rows }; return h }

    private fun u8(at: Int) = b[at].toInt() and 255
    /** A picture's colour numbers; what's missing from a damaged one stays 255 or 0. */
    private fun dots(p: Part): ByteArray {
        val out = ByteArray(p.w * p.h); if (p.colors < 256) out.fill(-1)
        val min = u8(p.data).coerceIn(2, 8); val clear = 1 shl min; val end = clear + 1
        val before = IntArray(4096); val last = ByteArray(4096); val long = IntArray(4096); for (i in 0 until clear) { last[i] = i.toByte(); long[i] = 1 }
        var at = p.data + 1; var left = 0; var acc = 0; var have = 0; var wide = min + 1; var next = end + 1; var prev = -1; var o = 0
        while (o < out.size) {
            while (have < wide) { if (left == 0) { if (at >= b.size) return out; left = u8(at++); if (left == 0) return out }; if (at >= b.size) return out; acc = acc or (u8(at++) shl have); have += 8; left-- }
            val c = acc and (1 shl wide) - 1; acc = acc ushr wide; have -= wide
            if (c == end) return out
            if (c == clear) { wide = min + 1; next = end + 1; prev = -1; continue }
            if (c > next || c == next && prev < 0 || c in clear..end) return out
            // Backwards from its last dot. One that isn't there yet is the one before with its own first dot after it.
            val from = if (c < next) c else prev; val n = long[from]; var k = from; var j = o + n - 1; var first: Byte = 0
            while (j >= o) { first = last[k]; if (j < out.size) out[j] = first; k = before[k]; j-- }
            o += n; if (c == next && o < out.size) out[o] = first; if (c == next) o++
            if (prev >= 0 && next < 4096) { before[next] = prev; last[next] = first; long[next] = long[prev] + 1; next++; if (next == 1 shl wide && wide < 12) wide++ }
            prev = c
        }
        return out
    }

    companion object {
        /** The [HEAD] first bytes are enough. */
        fun looksLike(b: ByteArray) = b.size >= HEAD && b[0] == 'G'.code.toByte() && b[1] == 'I'.code.toByte() && b[2] == 'F'.code.toByte() && b[3] == '8'.code.toByte()
        /** Null when there's nothing to see in it. One that's cut short has what's there. */
        fun of(b: ByteArray): GifFile? {
            if (!looksLike(b)) return null
            fun u8(at: Int) = b[at].toInt() and 255
            fun u16(at: Int) = u8(at) or (u8(at + 1) shl 8)
            val w = u16(6); val h = u16(8); if (w == 0 || h == 0 || w.toLong() * h > MOST) return null
            val own = if (u8(10) and 0x80 != 0) 2 shl (u8(10) and 7) else 0; var at = 13 + own * 3
            val parts = ArrayList<Part>(); var clear = -1; var after = 0; var delay = 0
            fun skip() { while (at < b.size) { val n = u8(at++); if (n == 0) return; at += n } }
            try { while (at < b.size && parts.size < 10_000) when (u8(at++)) {
                0x21 -> { if (u8(at++) == 0xF9 && u8(at) == 4) { val f = u8(at + 1); after = f shr 2 and 7; delay = u16(at + 2); clear = if (f and 1 != 0) u8(at + 4) else -1 }; skip() }
                0x2C -> { val f = u8(at + 8); val n = if (f and 0x80 != 0) 2 shl (f and 7) else own; val table = if (f and 0x80 != 0) at + 9 else 13; val data = at + 9 + (if (f and 0x80 != 0) n * 3 else 0)
                    val pw = u16(at + 4); val ph = u16(at + 6)
                    if (n > 0 && pw > 0 && ph > 0 && pw.toLong() * ph <= MOST && data < b.size && table + n * 3 <= b.size) parts += Part(u16(at), u16(at + 2), pw, ph, f and 0x40 != 0, table, n, clear, after, delay, data)
                    at = data + 1; skip(); clear = -1; after = 0; delay = 0 }
                else -> break
            } } catch (_: IndexOutOfBoundsException) {}
            return GifFile(b, w, h, parts).takeIf { parts.isNotEmpty() }
        }
        const val HEAD = 13
        /** Two of these are in memory at a time, and the phone's picture of it. */
        private const val MOST = 4_000_000L
    }
}
