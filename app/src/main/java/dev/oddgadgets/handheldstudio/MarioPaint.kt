package dev.oddgadgets.handheldstudio

/**
 * Mario Paint's save (32 KB, one of each: the drawing, an animation, a song), as a flash cart or emulator keeps it (.srm).
 * All of it is packed together: at 0x7FE the size, then a Huffman tree of 1024 words, then the bits, which make copies and
 * plain runs. Worked out by HertzDevil and B00daW (NESdev), the places in it by ansbaradigeidfran's Art Extractor.
 */
object MarioPaint {
    /** What's in a save: null or empty where nothing was made. [ms]: how long a picture of the animation stays. */
    class Save(val drawing: ColorCombine.Layers?, val frames: List<ColorCombine.Layers>, val ms: Int)

    private const val SIZE_AT = 0x7FE; private const val TREE_AT = 0x800; private const val BITS_AT = 0x1000
    private const val ANIM = 0; private const val LAYOUT = 0x5FF8; private const val SPEED = 0x5FFE; private const val DRAWING = 0x6000; private const val SONG = 0xB800
    private const val END = 0xBA40
    /** Tiles across, and the edge round a picture that's never drawn on. */
    private const val ACROSS = 32; private const val EDGE = 4
    /** Its fifteen colours; 0 is paper. */
    private val COLORS = intArrayOf(0, 0xFF0000, 0xFF8300, 0xFFFF00, 0x00FF00, 0x008341, 0x00FFFF, 0x0000FF, 0xC54120, 0x836200, 0xFFC583, 0xC500C5, 0xFFFFFF, 0x000000, 0x838383, 0xC5C5C5)

    fun looksLike(data: ByteArray) = data.size in 0x8000..0x20000 && unpack(data) != null

    fun read(data: ByteArray): Save? {
        val d = unpack(data) ?: return null
        // Four, six or nine pictures on one sheet, each with an edge of its own: tiles across and down, and where they start.
        val (cols, rows, wide, high, left) = when (d[LAYOUT].toInt()) { 1 -> listOf(3, 2, 10, 11, 1); 2 -> listOf(3, 3, 10, 7, 1); else -> listOf(2, 2, 16, 11, 0) }
        val frames = (0 until cols * rows).mapNotNull { i -> picture(d, ANIM, left + i % cols * wide, i / cols * high, wide, high) }
        // 0 to 12, slow to fast. How long that is in the game wasn't measured: about half a second to a twentieth.
        val speed = d[SPEED].toInt().coerceIn(0, 12)
        return Save(picture(d, DRAWING, 0, 0, ACROSS, 22), frames, 530 - speed * 40)
    }

    /** [w] × [h] tiles from tile [x0], [y0] of the sheet at [at], without the edge: drawn over white. Null when it's empty. */
    private fun picture(d: ByteArray, at: Int, x0: Int, y0: Int, w: Int, h: Int): ColorCombine.Layers? {
        val pw = w * 8 - 2 * EDGE; val ph = h * 8 - 2 * EDGE
        val over = IntArray(pw * ph) { i -> val x = x0 * 8 + EDGE + i % pw; val y = y0 * 8 + EDGE + i / pw
            val t = at + (y / 8 * ACROSS + x / 8) * 32 + y % 8 * 2; val bit = 7 - x % 8
            fun plane(o: Int) = d[t + o].toInt() shr bit and 1
            val c = plane(0) or (plane(1) shl 1) or (plane(16) shl 2) or (plane(17) shl 3)
            if (c == 0) 0 else 0xFF000000.toInt() or COLORS[c] }
        if (over.all { it == 0 }) return null
        val paper = ByteArray(pw * ph)
        return ColorCombine.Layers(pw, ph, listOf(paper, paper, paper, null), over = over)
    }

    /** The whole save unpacked, or null when it isn't one. */
    internal fun unpack(data: ByteArray): ByteArray? {
        if (data.size < 0x8000) return null
        fun word(at: Int) = (data[at].toInt() and 255) or (data[at + 1].toInt() and 255 shl 8)
        val end = SIZE_AT + 2 + word(SIZE_AT)
        if (word(SIZE_AT) and 1 != 0 || end !in BITS_AT + 2..0x8000) return null
        // Two words a node: where 0 and 1 lead, or 0 and the byte it stands for.
        val tree = IntArray(1024) { word(TREE_AT + it * 2) }
        if (tree[0] == 0) return null
        val lz = ByteArray((end - BITS_AT) * 8); var n = 0; var node = 0
        for (at in BITS_AT until end step 2) { val w = word(at)
            for (bit in 15 downTo 0) {
                val to = tree[node + (w shr bit and 1)]
                if (to and 3 != 0 || to !in 4 until 2048) return null
                node = to / 2
                if (tree[node] == 0) { if (tree[node + 1] > 255) return null; lz[n++] = tree[node + 1].toByte(); node = 0 }
            } }
        val out = ByteArray(0x10000); var o = 0; var i = 0
        while (i < n - 1 && o < END) {
            val low = lz[i].toInt() and 255; val high = lz[i + 1].toInt() and 255; i += 2
            val count = if (high >= 0x80) high - 0x80 else high * 256 + low
            if (o + count > out.size) return null
            if (high >= 0x80) { if (low == 0 || low > o) return null; repeat(count) { out[o] = out[o - low]; o++ } }
            else { if (i + count > n) return null; System.arraycopy(lz, i, out, o, count); i += count; o += count }
        }
        return if (o >= END) out else null
    }
}
