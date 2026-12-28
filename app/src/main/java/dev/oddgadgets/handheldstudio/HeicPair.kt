package dev.oddgadgets.handheldstudio

/**
 * A phone's spatial photo (iPhone, Vision Pro, Galaxy): one HEIC file with a picture for each eye. The file names
 * them itself, in a "ster" group of two item numbers, left then right; there can be more pictures in it (an iPhone 16
 * puts its ordinary photo first). Android hands out a file's pictures by index, so the numbers are turned into those.
 */
internal object HeicPair {
    /** Which of the file's pictures are the left and the right eye, or null when it isn't a spatial one. */
    fun indexes(b: ByteArray): Pair<Int, Int>? = runCatching {
        fun u(o: Int, n: Int): Long { var v = 0L; for (k in 0 until n) v = v shl 8 or (b[o + k].toLong() and 255); return v }
        /** The boxes from [from] to [to]: type, where its inside starts and ends. */
        fun boxes(from: Int, to: Int): List<Triple<String, Int, Int>> { val out = ArrayList<Triple<String, Int, Int>>(); var i = from
            while (i + 8 <= to) { var n = u(i, 4); var h = 8
                if (n == 1L) { n = u(i + 8, 8); h = 16 } else if (n == 0L) n = (to - i).toLong()
                if (n < h || i + n > to) break
                out += Triple(String(b, i + 4, 4, Charsets.ISO_8859_1), i + h, (i + n).toInt()); i += n.toInt() }
            return out }
        fun List<Triple<String, Int, Int>>.one(t: String) = firstOrNull { it.first == t }
        val top = ArrayList<Triple<String, Int, Int>>().apply { // The pictures themselves may be cut off: only the head is needed.
            var i = 0; while (i + 8 <= b.size) { val n = u(i, 4); if (n < 8) break; add(Triple(String(b, i + 4, 4, Charsets.ISO_8859_1), i + 8, minOf(b.size.toLong(), i + n).toInt())); i += minOf(n, Int.MAX_VALUE.toLong() / 2).toInt() } }
        if (top.one("ftyp") == null) return null
        val meta = top.one("meta")?.let { boxes(it.second + 4, it.third) } ?: return null
        val (_, g, ge) = meta.one("grpl")?.let { boxes(it.second, it.third).one("ster") } ?: return null
        if (u(g + 8, 4) < 2 || g + 20 > ge) return null
        val left = u(g + 12, 4); val right = u(g + 16, 4)
        // Pictures of their own: not hidden, not a tile of another, not a thumbnail or an extra (depth) of one.
        val parts = HashSet<Long>()
        meta.one("iref")?.let { (_, s, e) -> val wide = if (b[s].toInt() == 0) 2 else 4
            for ((t, i, _) in boxes(s + 4, e)) { val from = u(i, wide); val n = u(i + wide, 2).toInt()
                if (t == "thmb" || t == "auxl") parts += from
                if (t == "dimg") for (k in 0 until n) parts += u(i + wide + 2 + k * wide, wide) } }
        val own = meta.one("iinf")!!.let { (_, s, e) -> boxes(s + if (b[s].toInt() == 0) 6 else 8, e) }.filter { it.first == "infe" }.mapNotNull { (_, i, _) ->
            val v = b[i].toInt(); val hidden = b[i + 3].toInt() and 1 == 1; val wide = if (v >= 3) 4 else 2; val id = u(i + 4, wide)
            val type = String(b, i + 4 + wide + 2, 4, Charsets.ISO_8859_1)
            id.takeIf { !hidden && it !in parts && type in setOf("grid", "hvc1", "av01", "iden", "iovl", "jpeg") } }.sorted()
        val l = own.indexOf(left); val r = own.indexOf(right)
        if (l < 0 || r < 0 || l == r) null else l to r
    }.getOrNull()
}
