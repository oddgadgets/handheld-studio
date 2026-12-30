package dev.oddgadgets.handheldstudio

/**
 * Mario Paint's save (32 KB, one of each: the drawing, an animation, a song: [PaintSong]), as a flash cart or emulator keeps it (.srm, .sav),
 * and what its game file has for Draw and the library: stamps, letters, the pages of its colouring book.
 * All of it is packed together: at 0x7FE the size, then a Huffman tree of 1024 words, then the bits, which make copies and
 * plain runs. Worked out by HertzDevil and B00daW (NESdev), the places in it by ansbaradigeidfran's Art Extractor.
 */
object MarioPaint {
    /** What's in a save: null or empty where nothing was made. [ms]: how long a picture of the animation stays. */
    class Save(val drawing: ColorCombine.Layers?, val frames: List<ColorCombine.Layers>, val ms: Int, val song: PaintSong? = null) { val empty get() = drawing == null && frames.isEmpty() && song == null }

    private const val SIZE_AT = 0x7FE; private const val TREE_AT = 0x800; private const val BITS_AT = 0x1000
    internal const val ANIM = 0; internal const val LAYOUT = 0x5FFC; internal const val SPEED = 0x5FFE; internal const val DRAWING = 0x6000; internal const val SONG = 0xB800
    /** All that's drawn and the notes; after them the song's settings. */
    private const val END = 0xBA40; private const val SONG_SET = 24
    /** Tiles across, and the edge round a picture that's never drawn on. */
    internal const val ACROSS = 32; internal const val EDGE = 4
    /** How its animations lie on a sheet, by the number in [LAYOUT]: pictures across and down, tiles each, and where they start. */
    enum class Sheet(val cols: Int, rows: Int, val wide: Int, val high: Int, val left: Int) { FOUR(2, 2, 16, 11, 0), SIX(3, 2, 10, 11, 1), NINE(3, 3, 10, 7, 1);
        val count = cols * rows; val w = wide * 8 - 2 * EDGE; val h = high * 8 - 2 * EDGE
        fun x(i: Int) = (left + i % cols * wide) * 8 + EDGE; fun y(i: Int) = i / cols * high * 8 + EDGE }
    /** How long a picture of its animation stays by speed, 0 to 12, in sixtieths of a second (the game's own table). */
    internal val STAYS = intArrayOf(58, 48, 39, 31, 24, 18, 13, 10, 7, 5, 3, 2, 1)
    /** Its fifteen colours; 0 is paper. */
    /** Its fifteen colours, from number 1. */
    internal val COLORS = intArrayOf(0, 0xFF0000, 0xFF8300, 0xFFFF00, 0x00FF00, 0x008341, 0x00FFFF, 0x0000FF, 0xC54120, 0x836200, 0xFFC583, 0xC500C5, 0xFFFFFF, 0x000000, 0x838383, 0xC5C5C5)

    fun looksLike(data: ByteArray) = unpack(data) != null

    fun read(data: ByteArray): Save? {
        val d = unpack(data) ?: return null
        val sheet = Sheet.entries.getOrElse(d[LAYOUT].toInt()) { Sheet.FOUR }
        val frames = (0 until sheet.count).mapNotNull { i -> picture(d, ANIM, sheet.x(i), sheet.y(i), sheet.w, sheet.h) }
        return Save(picture(d, DRAWING, EDGE, EDGE, W, H), frames, STAYS[d[SPEED].toInt().coerceIn(0, 12)] * 1000 / 60, PaintSong.of(d, SONG, NAME))
    }

    /** [pw] × [ph] dots from dot [x0], [y0] of the sheet at [at], drawn over white. Null when it's empty. */
    private fun picture(d: ByteArray, at: Int, x0: Int, y0: Int, pw: Int, ph: Int): ColorCombine.Layers? {
        val over = IntArray(pw * ph) { i -> argb(color(d, at, ACROSS, x0 + i % pw, y0 + i / pw)) }
        return if (over.all { it == 0 }) null else layers(pw, ph, over)
    }
    /** What's drawn ([over], 0 where nothing is) on white paper. */
    internal fun layers(w: Int, h: Int, over: IntArray): ColorCombine.Layers { val paper = ByteArray(w * h); return ColorCombine.Layers(w, h, listOf(paper, paper, paper, null), over = over) }

    /** The number of the colour that's just [argb], or 0. */
    internal fun number(argb: Int) = COLORS.indexOf(argb and 0xFFFFFF).takeIf { it > 0 } ?: COLORS.lastIndexOf(argb and 0xFFFFFF).coerceAtLeast(0)
    /** The nearest colour, from number [from] on: 12 is where white, black and the greys start. */
    internal fun nearest(r: Int, g: Int, b: Int, from: Int = 1): Int { var best = from; var far = Int.MAX_VALUE
        for (c in from..15) { val v = COLORS[c]; val x = r - (v shr 16); val y = g - (v shr 8 and 255); val z = b - (v and 255); val q = x * x + y * y + z * z; if (q < far) { far = q; best = c } }
        return best }
    internal fun argb(c: Int) = if (c == 0) 0 else 0xFF000000.toInt() or COLORS[c]
    /** The colour of dot [x], [y] on a sheet of tiles at [at], [across] tiles wide. */
    private fun color(d: ByteArray, at: Int, across: Int, x: Int, y: Int): Int = SgbBorder.dot(d, at + (y / 8 * across + x / 8) * 32, x % 8, y % 8)

    // ----- out of the user's own game file, never shipped: kept in the app's files only -----

    const val NAME = "Mario Paint"
    const val SAVE_NAME = "Mario Paint.srm"
    /**
     * Whether a kept picture is Mario Paint's, by its size: nothing else in the app comes in these, so it needs no mark that a
     * rename, a backup or an older version could lose. A merge is when all it's made of is (a panorama can have any size).
     */
    fun owns(w: Int, h: Int, parts: List<CameraSave.Part>?, ms: Int): Boolean = if (parts != null && ms == 0) parts.all { sized(it.width, it.height) } else sized(w, h)
    private fun sized(w: Int, h: Int) = w == W && h == H || Sheet.entries.any { it.w == w && it.h == h }
    const val FILE = "mariopaint.bin"
    /** Its stamps and letters come fifteen to a page of 16 × 16, on a sheet 16 tiles wide: 8 pages of stamps, then 16 of letters. */
    private const val PAGE = 0x800; private const val STAMPS = 8; private const val FILLS = 6; private const val ON_PAGE = 15
    private val LETTERS = listOf("ABCDEFGHIJKLMNO", "PQRSTUVWXYZ.,:&", "abcdefghijklmno", "pqrstuvwxyz.,/&", "0123456789+-×÷=", "一二三四五六七八九十百千万円〒", "日月火水木金土時分秒年平点!?", "東西南北上下左右%&#()「」",
        "あいうえおかきくけこさしすせそ", "たちつてとなにぬねのはひふへほ", "まみむめもやゆよらりるれろわを", "んゃゅょっぁぃぅぇぉ゛゜、ー!", "アイウエオカキクケコサシスセソ", "タチツテトナニヌネノハヒフヘホ", "マミムメモヤユヨラリルレロワヲ", "ンャュョッァィゥェォ゛゜、ー~")
    /** A page of its colouring book: as big as a drawing. */
    const val W = 248; const val H = 168
    private const val SHEET = 22 * ACROSS * 32

    /** Whether [head], a game's first 32 KB, says it's Mario Paint (the Japanese ones write it in katakana). */
    fun isGame(head: ByteArray): Boolean = SuperBorders.plain(head).let { it.size >= 0x7FD5 && named(it.copyOfRange(TITLE_AT, TITLE_AT + 21)) }
    const val TITLE_AT = 0x7FC0
    fun named(title: ByteArray): Boolean = String(title, Charsets.ISO_8859_1).let { t -> t.replace(" ", "").startsWith("MARIOPAINT", true) || t.startsWith("\u00CF\u00D8\u00B5\u00CD\u00DF\u00B2\u00DD\u00C4") }

    /** Its stamps and letters as they are in [file], for [stamps] and [letters]; null when they aren't there. */
    fun sheets(file: ByteArray): ByteArray? { val rom = SuperBorders.plain(file); val long = PAGE * (STAMPS + LETTERS.size)
        // Found by the page of plain colours eight pages before them: fifteen squares, each of one colour, no two the same.
        val at = (0..rom.size - 8 * PAGE - long step 0x400).firstOrNull { at -> val c = (0 until ON_PAGE).map { plain(rom, at, it) }; c.all { it > 0 } && c.distinct().size == ON_PAGE } ?: return null
        return rom.copyOfRange(at + 8 * PAGE, at + 8 * PAGE + long).takeIf { stamps(it).size > 100 && letters(it) != null }?.plus(rom.copyOfRange(at, at + FILLS * PAGE)) }
    private fun dot(d: ByteArray, at: Int, n: Int, x: Int, y: Int) = color(d, at + n / 8 * 0x400 + n % 8 * 64, 16, x, y)
    private fun plain(d: ByteArray, at: Int, n: Int): Int { val c = dot(d, at, n, 0, 0); for (y in 0 until 16) for (x in 0 until 16) if (dot(d, at, n, x, y) != c) return -1; return c }

    /** The stamps in their own colours, cut to what's drawn; on a grey photo each colour is the shade nearest to it. */
    fun stamps(sheets: ByteArray): List<Draw.Stamp> = (0 until STAMPS * ON_PAGE).mapNotNull { k ->
        val c = IntArray(256) { i -> dot(sheets, k / ON_PAGE * PAGE, k % ON_PAGE, i % 16, i / 16) }
        if (c.count { it != 0 } < 8) return@mapNotNull null
        val (w, h, cut) = CartBlock.cut(c, 16)
        Draw.Stamp(w, h, IntArray(w * h) { shade(cut[it]) }, IntArray(w * h) { argb(cut[it]) }) }
    /** What it fills with, 16 × 16 each: its fifteen colours, then 75 patterns. Empty for sheets kept before 0.6.25: its game file has to be opened again. */
    fun fills(sheets: ByteArray): List<Draw.Stamp> { val from = PAGE * (STAMPS + LETTERS.size); if (sheets.size < from + FILLS * PAGE) return emptyList()
        return (0 until FILLS * ON_PAGE).map { k -> val c = IntArray(256) { dot(sheets, from + k / ON_PAGE * PAGE, k % ON_PAGE, it % 16, it / 16) }; Draw.Stamp(16, 16, IntArray(256) { shade(c[it]) }, IntArray(256) { argb(c[it]) }) } }
    /** The composer's instruments, in their order: the first page of stamps, whole 16 × 16 squares. */
    fun instruments(sheets: ByteArray): List<IntArray> = (0 until ON_PAGE).map { k -> IntArray(256) { argb(dot(sheets, 0, k, it % 16, it / 16)) } }
    /** Only black is the darkest: the outlines stay to be seen. */
    private fun shade(c: Int): Int { val y = GbExact.luma(COLORS[c])
        return if (c == 0) -1 else if (y >= 215) 0 else if (y >= 125) 1 else if (y > 0) 2 else 3 }

    /** Its letters by code point, as high as ours, what it has no drawing of from ours; null when they aren't. */
    fun letters(sheets: ByteArray): Map<Int, PxGlyph>? {
        val out = HashMap(ConsoleFonts.withSmall(PixelFont.glyphs.filterKeys { it <= 0xFFFF }).mapValues { (_, b) -> PxGlyph(PixelFont.W, PixelFont.H, b, PixelFont.ADVANCE) }); val seen = HashSet<Char>()
        LETTERS.forEachIndexed { p, row -> row.forEachIndexed { k, ch ->
            fun on(x: Int, y: Int) = dot(sheets, (STAMPS + p) * PAGE, k, x, y) != 0
            val rows = (0 until 16).filter { y -> (0 until 16).any { on(it, y) } }; if (rows.isEmpty() || rows.size > 8) return null
            // Eight rows down to the line its page is written on; the dot and the comma float in the game, here they stand on it.
            val last = if (ch in ".,") rows.last() else if (p in LOW) 11 else 10
            val g = ConsoleFonts.proportional(PxGlyph(16, 8, BooleanArray(128) { i -> on(i % 16, last - 7 + i / 16) }, 16))
            if (seen.add(ch)) out[ch.code] = PxGlyph(g.w, g.h, g.px, g.adv, up = 1) } }
        return out
    }
    /** The pages whose letters stand a row lower: capitals, digits, hiragana. */
    private val LOW = setOf(0, 1, 4, 8, 9, 10, 11)
    /** The same for Retro mode, with the accents it lacks put on. */
    fun font(sheets: ByteArray) = ConsoleFonts.GameFont(sheets, em = 8, top = 7, glyphs = ::marked)
    private fun marked(sheets: ByteArray) = letters(sheets)?.let { ConsoleFonts.marked(it, false) }

    /** The pages of its colouring book in [file], as shades: black lines on white. */
    fun pages(file: ByteArray): List<ByteArray> { val rom = SuperBorders.plain(file); val out = ArrayList<ByteArray>(); var at = 0
        while (at + SHEET <= rom.size && out.size < 16) { val p = page(rom, at); if (p != null) out += p; at += if (p != null) SHEET else 0x400 }
        return out }
    private fun page(rom: ByteArray, at: Int): ByteArray? {
        // White and black (and nothing) all over, white in its corners.
        fun c(x: Int, y: Int) = color(rom, at, ACROSS, x + EDGE, y + EDGE)
        if (c(0, 0) != WHITE || c(W - 1, 0) != WHITE || color(rom, at, ACROSS, 0, 0) != 0 || color(rom, at, ACROSS, 255, 100) != 0) return null
        val px = ByteArray(W * H); var other = 0; var ink = 0
        for (i in px.indices) when (c(i % W, i / W)) { BLACK -> { px[i] = 3; ink++ }; WHITE, 0 -> {}; else -> if (++other > 50) return null }
        return px.takeIf { ink in W * H / 50..W * H / 3 } }
    private const val WHITE = 12; private const val BLACK = 13

    /** The whole save unpacked, or null when it isn't one. Some emulators and carts pad it or write it more than once: the first 32 KB count. */
    internal fun unpack(file: ByteArray): ByteArray? {
        if (file.size !in 0x8000..0x20200) return null
        val data = SuperBorders.plain(file)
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
        while (i < n - 1 && o < END + SONG_SET) {
            val low = lz[i].toInt() and 255; val high = lz[i + 1].toInt() and 255; i += 2
            val count = if (high >= 0x80) high - 0x80 else high * 256 + low
            if (o + count > out.size) break
            if (high >= 0x80) { if (low == 0 || low > o) break; repeat(count) { out[o] = out[o - low]; o++ } }
            else { if (i + count > n) break; System.arraycopy(lz, i, out, o, count); i += count; o += count }
        }
        return if (o >= END) out else null
    }
}
