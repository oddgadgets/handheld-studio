package dev.oddgadgets.handheldstudio

import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File

/** A bitmap glyph: [w]×[h] pixels row by row from the top; [adv] = how far the next one starts, in pixels. */
/** [up] = how many of its rows stand above the font's top (a mark on a capital). */
class PxGlyph(val w: Int, val h: Int, val px: BooleanArray, val adv: Int, val up: Int = 0) {
    operator fun get(x: Int, y: Int) = x in 0 until w && y in 0 until h && px[y * w + x]
}

/**
 * Retro mode's text per console, all our own drawings made from the 5×7 font ([PixelFont]):
 * Game Boy = the 5×7 as it is (res/font); Color = rounded corners; Advance = proportional (each letter as wide as it
 * is); Super = heavy (two-pixel flat strokes); Player = rounded and proportional. Bold is the bitmap bold (each pixel
 * once more to its right), never Android's fake bold. One font pixel = one cell, like the Game Boy font.
 *
 * Plus the experimental **camera font**: the Game Boy Camera's own lettering, read from the user's cartridge or ROM file
 * ([CartFont]) and kept in the app's files only, at two font pixels per cell (it is drawn 16 pixels high).
 * Fonts are built on the phone ([PixelTtf]) the first time they're needed and kept in `filesDir/fonts`.
 */
object ConsoleFonts {
    /** Bump when a drawing changes, so built fonts are made again. */
    private const val VERSION = 11

    /** The glyphs of [kind]'s font, [bold] or not. Game Boy's own is the res font; this builds it the same way. */
    fun glyphs(kind: IntroStyle, bold: Boolean): Map<Int, PxGlyph> {
        val base = withSmall(PixelFont.glyphs.filterKeys { it <= 0xFFFF }).mapValues { (_, b) -> PxGlyph(PixelFont.W, PixelFont.H, b, PixelFont.ADVANCE) }
        // Rounded corners must not turn one letter into another (D into O, B into 8): those keep their square corners.
        val round = if (kind == IntroStyle.GBC || kind == IntroStyle.GBP) distinct(base, ::rounded) else base
        return marked(base.mapValues { (cp, b) -> var g = b
        when (kind) {
            IntroStyle.GBC -> g = round.getValue(cp)
            IntroStyle.GBA -> g = proportional(g)
            IntroStyle.SGB -> g = heavy(g)
            IntroStyle.GBP -> g = proportional(round.getValue(cp))
            else -> {}
        }
        if (bold) g = chunky(g)
        // Advance too keeps whole, crisp font pixels (Scale2x at half size read as smooth type on a phone); its
        // sharper screen shows in its finer lines and outlines instead.
        g
    }, bold) }

    /** É and its like: the plain letter as [styled], with its mark above it. */
    internal fun marked(styled: Map<Int, PxGlyph>, bold: Boolean): Map<Int, PxGlyph> = styled + listOf(PixelFont.ACUTE to listOf(1 to 0, 0 to 1), PixelFont.DOTS to listOf(-1 to 1, 1 to 1), PixelFont.GRAVE to listOf(-1 to 0, 0 to 1), PixelFont.HAT to listOf(0 to 0, -1 to 1, 1 to 1), PixelFont.TILDE to listOf(-1 to 0, 0 to 0, 2 to 0, -2 to 1, 1 to 1)).flatMap { (l, mark) -> l.chunked(2).map { it to mark } }.flatMap { (two, mark) ->
        val g = styled.getValue(two[1].code); val mid = (g.w - (if (bold) 1 else 0)) / 2
        val ink = mark.map { (x, y) -> mid + x to y }.toSet()
        val m = PxGlyph(g.w, g.h + 3, BooleanArray(g.w * (g.h + 3)) { i -> val x = i % g.w; val y = i / g.w; if (y >= 3) g[x, y - 3] else (x to y) in ink || (bold && (x - 1 to y) in ink) }, g.adv, up = g.up + 3)
        listOf(two[0].code to m, two[0].lowercaseChar().code to m) }

    /** [style] on each glyph, except where that would make it the same as a different glyph (styled or not): that one stays as it was. */
    internal fun distinct(base: Map<Int, PxGlyph>, style: (PxGlyph) -> PxGlyph): Map<Int, PxGlyph> {
        val styled = base.mapValues { style(it.value) }
        return styled.mapValues { (cp, g) -> val mine = base.getValue(cp)
            val clash = base.any { (o, b) -> o != cp && !(b.px contentEquals mine.px) && (b.px contentEquals g.px || styled.getValue(o).px contentEquals g.px) }
            if (clash) mine else g }
    }

    /** The 5×7 font has capitals only: small letters get the capital's drawing, like the res font. */
    internal fun <T> withSmall(m: Map<Int, T>): Map<Int, T> = m + m.entries.mapNotNull { (cp, g) ->
        val small = Character.toLowerCase(cp); if (small != cp && small !in m) small to g else null }

    /**
     * Lit corners where a stroke turns are cut off (both neighbours lit, the inside diagonal not). A straight stem down
     * the left side keeps its corners: cut, B reads as 8 and D as O.
     */
    fun rounded(g: PxGlyph): PxGlyph = PxGlyph(g.w, g.h, BooleanArray(g.w * g.h) { i ->
        val x = i % g.w; val y = i / g.w
        if (!g[x, y]) return@BooleanArray false
        if (x == 0 && (0 until g.h).count { g[0, it] } >= g.h - 1) return@BooleanArray true
        val n = listOf(g[x, y - 1], g[x, y + 1], g[x - 1, y], g[x + 1, y])
        val vert = if (g[x, y - 1]) -1 else if (g[x, y + 1]) 1 else 0
        val hor = if (g[x - 1, y]) -1 else if (g[x + 1, y]) 1 else 0
        !(n.count { it } == 2 && vert != 0 && hor != 0 && !g[x + hor, y + vert])
    }, g.adv)

    /** Trimmed to its ink, one pixel between letters; a blank (space) is 3 wide. */
    fun proportional(g: PxGlyph): PxGlyph {
        val cols = (0 until g.w).filter { x -> (0 until g.h).any { g[x, it] } }
        if (cols.isEmpty()) return PxGlyph(0, g.h, BooleanArray(0), 3)
        val l = cols.first(); val w = cols.last() - l + 1
        return PxGlyph(w, g.h, BooleanArray(w * g.h) { g[l + it % w, it / w] }, w + 1)
    }

    /**
     * Flat strokes two pixels thick: a pixel with a lit one beside it is copied once below it; an upright stroke's lone
     * pixels aren't, so openings (G, C, S) stay open. The same width; the last row goes into the descent.
     */
    fun heavy(g: PxGlyph): PxGlyph = PxGlyph(g.w, g.h + 1, BooleanArray(g.w * (g.h + 1)) { i ->
        val x = i % g.w; val y = i / g.w; g[x, y] || (g[x, y - 1] && (g[x - 1, y - 1] || g[x + 1, y - 1])) }, g.adv)

    /** Each pixel once more to its right: one wider. */
    fun chunky(g: PxGlyph): PxGlyph = PxGlyph(g.w + 1, g.h, BooleanArray((g.w + 1) * g.h) { i ->
        val x = i % (g.w + 1); val y = i / (g.w + 1); g[x, y] || g[x - 1, y] }, g.adv + 1)

    private val built = HashMap<String, FontFamily>()

    /** A game's own lettering for Retro mode: its [data] as read, drawn [em] pixels high with [top] of them above the line. */
    data class GameFont(val data: ByteArray, val em: Int, val top: Int, val glyphs: (ByteArray) -> Map<Int, PxGlyph>?)

    /** [kind]'s font family; a game's instead when [game] is given (the camera's, [CartFont], or Mario Paint's). */
    fun family(ctx: android.content.Context, kind: IntroStyle, game: GameFont?): FontFamily {
        if (game != null) {
            val key = "camera-$VERSION-" + game.data.contentHashCode().toUInt().toString(16)
            built[key]?.let { return it }
            val glyphs = game.glyphs(game.data) ?: return family(ctx, kind, null)
            val f = file(ctx, key) { PixelTtf.build(glyphs, em = game.em, top = game.top, name = "Handheld Studio Camera", bold = false) }
            return FontFamily(Font(f), Font(f, FontWeight.Bold)).also { built[key] = it }
        }
        if (kind == IntroStyle.DMG || kind == IntroStyle.OFF) return PixelFamily
        val key = "${kind.name.lowercase()}-$VERSION"
        built[key]?.let { return it }
        val reg = file(ctx, key) { PixelTtf.build(glyphs(kind, false), em = 8, top = 7, name = "Handheld Studio ${kind.label}", bold = false) }
        val bold = file(ctx, "$key-bold") { PixelTtf.build(glyphs(kind, true), em = 8, top = 7, name = "Handheld Studio ${kind.label}", bold = true) }
        return FontFamily(Font(reg), Font(bold, FontWeight.Bold)).also { built[key] = it }
    }

    private fun file(ctx: android.content.Context, name: String, make: () -> ByteArray): File {
        val f = File(File(ctx.filesDir, "fonts").apply { mkdirs() }, "$name.ttf")
        if (!f.exists()) { val t = File(f.path + ".new"); t.writeBytes(make()); t.renameTo(f) }
        return f
    }
}

/**
 * The Game Boy Camera's lettering, out of the user's own cartridge or ROM file (never shipped): bank 0x2E starts with
 * its big font, 16 × 16 pixels a letter, each four tiles (top left, top right, bottom left, bottom right): A–Z, accented
 * capitals, ' , . -, a–z, accented small letters, ! ? and 0–9. Kept in the app's files only. Letters it has no drawing
 * for come from Handheld Studio's own 5×7 font, at two pixels a pixel.
 */
object CartFont {
    const val BANK = 0x2E
    private const val COUNT = 100
    private const val FILE = "camfont.bin"
    private const val ORDER = "ABCDEFGHIJKLMNOPQRSTUVWXYZÁÂÀÄÉÊÈËÍÏÓÖÚÜÑ',.-abcdefghijklmnopqrstuvwxyzáâàäéêèëíïóöúüñçß!?0123456789"

    /** The font's glyph data (64 bytes a letter) out of [bank] at [at], or null if it doesn't look like the sheet we know. */
    fun find(bank: ByteArray, at: Int = 0): ByteArray? {
        if (bank.size < at + COUNT * 64) return null
        val data = bank.copyOfRange(at, at + COUNT * 64)
        return data.takeIf { glyphs(it) != null }
    }
    /** Its two other fonts, same letters in the same order: bank 0x30, handwritten at 0, italic at 0x2000. */
    const val MORE_BANK = 0x30
    val MORE = listOf("Handwritten" to 0, "Italic" to 0x2000)

    private fun lit(data: ByteArray, g: Int): BooleanArray = BooleanArray(256) { i ->
        val x = i % 16; val y = i / 16; val q = (y / 8) * 2 + x / 8; val b = g * 64 + q * 16 + (y % 8) * 2
        ((data[b].toInt() or data[b + 1].toInt()) shr (7 - x % 8)) and 1 != 0
    }

    /** Letters by code point; null when [data] isn't the camera's font (a letter empty, the dot not a dot…). */
    fun glyphs(data: ByteArray): Map<Int, PxGlyph>? {
        if (data.size < COUNT * 64 || ORDER.length != COUNT) return null
        val sheet = List(COUNT) { lit(data, it) }
        // Every letter and digit has ink; the full stop is small and low; the hyphen sits on one or two rows.
        if (sheet.any { it.none { p -> p } }) return null
        val dot = sheet[ORDER.indexOf('.')]
        if (dot.count { it } > 9 || (0 until 256).any { dot[it] && it / 16 < 9 }) return null
        if ((0 until 256).filter { sheet[ORDER.indexOf('-')][it] }.map { it / 16 }.distinct().size > 3) return null
        val out = doubled()
        ORDER.forEachIndexed { k, ch -> out[ch.code] = trimmed(sheet[k]) }
        return out
    }

    fun font(data: ByteArray) = ConsoleFonts.GameFont(data, em = 16, top = 13, glyphs = ::glyphs)

    /** Ours, twice as big, for whatever the camera has no drawing of. */
    private fun doubled(): HashMap<Int, PxGlyph> {
        val out = HashMap<Int, PxGlyph>()
        ConsoleFonts.withSmall(PixelFont.glyphs.filterKeys { it <= 0xFFFF }).forEach { (cp, b) ->
            val w = PixelFont.W * 2; val h = 16
            out[cp] = PxGlyph(w, h, BooleanArray(w * h) { i -> val y = i / w - 2; y in 0 until 14 && b[y / 2 * PixelFont.W + i % w / 2] }, w + 2)
        }
        out[' '.code] = PxGlyph(0, 16, BooleanArray(0), 8)
        return out
    }
    /** A 16 × 16 letter as wide as its ink. */
    private fun trimmed(p: BooleanArray): PxGlyph {
        val cols = (0 until 16).filter { x -> (0 until 16).any { p[it * 16 + x] } }
        val l = cols.first(); val w = cols.last() - l + 1
        return PxGlyph(w, 16, BooleanArray(w * 16) { p[(it / w) * 16 + l + it % w] }, w + 2)
    }

    /**
     * Its kanji, in every edition: 90 in [BANK] at 0x2000. The Japanese one has them at 0x1800, after its hiragana, and
     * its katakana in [MORE_BANK].
     */
    const val KANJI = "一二三四五六七八九十月火水木金土日()休春夏秋冬期年入学卒業式生祝記念百千万時分今点才名前組部会" +
        "男女父母子君様私兄弟姉妹新高大中小校上下左右恋好愛楽正悪笑命肉超人山川海空友泣怒心爆"
    private const val HIRAGANA = "あいうえおかきくけこさしすせそたちつてとなにぬねのはひふへほまみむめもやゆよっ らりるれろわをん" +
        "!?がぎぐげござじずぜぞだぢづでどばびぶべぼぱぴぷぺぽゃゅょ&♥ぁぃぅぇぉ|ー 〜・"
    private const val KATAKANA = "アイウエオカキクケコサシスセソタチツテトナニヌネノハヒフヘホマミムメモヤユヨッ ラリルレロワヲン" +
        "、。ガギグゲゴザジズゼゾダヂヅデドバビブベボパピプペポャュョヴ ァィゥェォ"
    const val KANJI_FILE = "camkanji.bin"

    /** The kanji's data out of [bank], then the kana's when it's the Japanese camera ([more] is [MORE_BANK]). */
    fun findKanji(bank: ByteArray, more: ByteArray): ByteArray? {
        val n = KANJI.length * 64
        fun at(o: Int) = bank.copyOfRange(o, o + n).takeIf { d -> kanjiGlyphs(d) != null }
        if (bank.size < 0x4000 || more.size < 0x4000) return null
        at(0x2000)?.let { return it }
        return at(0x1800)?.let { it + bank.copyOfRange(0, HIRAGANA.length * 64) + more.copyOfRange(0, KATAKANA.length * 64) }?.takeIf { kanjiGlyphs(it) != null }
    }
    /** Whether [findKanji]'s data has the kana too. */
    fun hasKana(data: ByteArray) = data.size > KANJI.length * 64

    /** The kanji (and kana) by code point, the rest from [base] (the camera's letters) or ours doubled; null if [data] isn't them. */
    fun kanjiGlyphs(data: ByteArray, base: Map<Int, PxGlyph>? = null): Map<Int, PxGlyph>? {
        val order = if (hasKana(data)) KANJI + HIRAGANA + KATAKANA else KANJI
        if (data.size != order.length * 64) return null
        val sheet = List(order.length) { lit(data, it) }
        if (order.indices.any { order[it] != ' ' && sheet[it].none { p -> p } }) return null
        // One, two and three: that many strokes under each other.
        fun strokes(k: Int) = (0 until 16).map { y -> (0 until 16).count { sheet[k][y * 16 + it] } >= 3 }.let { r -> r.indices.count { r[it] && (it == 0 || !r[it - 1]) } }
        if ((0..2).any { strokes(it) != it + 1 }) return null
        val out = HashMap(base ?: doubled())
        order.forEachIndexed { k, ch -> if (ch != ' ' && (ch.code > 127 || base == null)) out[ch.code] = trimmed(sheet[k]) }
        return out
    }

    /** Its small 8 × 8 letters, two tiles bytes a row: digits, capitals, + and - ([SMALL_BANK] at [SMALL_AT]). */
    const val SMALL_BANK = 0x24
    private const val SMALL_AT = 0x17E0
    private const val SMALL = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ+-"
    const val SMALL_FILE = "camsmall.bin"
    fun findSmall(bank: ByteArray): ByteArray? = if (bank.size < SMALL_AT + SMALL.length * 16) null else
        bank.copyOfRange(SMALL_AT, SMALL_AT + SMALL.length * 16).takeIf { smallGlyphs(it) != null }

    /** The small letters by code point, the rest from ours; null if [data] isn't them. */
    fun smallGlyphs(data: ByteArray): Map<Int, PxGlyph>? {
        if (data.size != SMALL.length * 16) return null
        val sheet = List(SMALL.length) { k -> PxGlyph(8, 8, BooleanArray(64) { i -> ((data[k * 16 + i / 8 * 2].toInt() or data[k * 16 + i / 8 * 2 + 1].toInt()) shr (7 - i % 8)) and 1 != 0 }, 8) }
        fun rows(g: PxGlyph) = (0 until 8).filter { y -> (0 until 8).any { g[it, y] } }
        // Every letter different and with ink; the minus is one bar, the plus the same bar with an upright.
        if (sheet.any { rows(it).isEmpty() } || sheet.map { it.px.toList() }.distinct().size != sheet.size) return null
        val minus = sheet.last(); if (rows(minus).size > 2 || rows(sheet[SMALL.length - 2]).size < 4) return null
        val top = sheet.minOf { rows(it).first() }; val h = sheet.maxOf { rows(it).last() } - top + 1
        val out = HashMap<Int, PxGlyph>()
        PixelFont.glyphs.filterKeys { it <= 0xFFFF }.forEach { (cp, b) -> out[cp] = PxGlyph(PixelFont.W, PixelFont.H, b, PixelFont.ADVANCE) }
        SMALL.forEachIndexed { k, ch -> val g = sheet[k]; out[ch.code] = ConsoleFonts.proportional(PxGlyph(8, h, BooleanArray(8 * h) { g[it % 8, it / 8 + top] }, 8)) }
        return ConsoleFonts.withSmall(out)
    }

    fun load(ctx: android.content.Context, name: String = FILE): ByteArray? = File(ctx.filesDir, name).takeIf { it.exists() }?.readBytes()
    fun store(ctx: android.content.Context, data: ByteArray, name: String = FILE) = File(ctx.filesDir, name).writeBytes(data)
    /** Where [MORE]'s font [k] is kept. */
    fun moreFile(k: Int) = "camfont_${MORE[k].first.lowercase()}.bin"
}

/**
 * Photo!'s fonts (the gb-photo camera ROM, read from the user's own file like its frames; never shipped). It writes with
 * GBDK's variable-width font code: a descriptor of an attr byte (bit 0: a 128-entry recode table, else 256) and three
 * pointers into the same bank (recode table: character → glyph; widths; 8 bytes per glyph, one row a byte, left bit
 * first). Found by that shape in any bank, so no symbol file is needed.
 */
object VwfFont {
    /** The fonts in [bank] (16 KB, seen at 0x4000), each in the kept form: table size / 128, recode table, widths, bitmaps. */
    fun find(bank: ByteArray): List<ByteArray> {
        fun u16(o: Int) = (bank[o].toInt() and 255) or ((bank[o + 1].toInt() and 255) shl 8)
        val out = ArrayList<ByteArray>()
        for (o in 0 until bank.size - 7) {
            val attr = bank[o].toInt() and 255
            if (attr > 7) continue
            val p1 = u16(o + 1); val p2 = u16(o + 3); val p3 = u16(o + 5)
            if (p1 !in 0x4000..0x7FFF || p2 !in 0x4000..0x7FFF || p3 !in 0x4000..0x7FFF) continue
            val table = if (attr and 1 != 0) 128 else 256
            val n = p3 - p2
            if (p2 - p1 != table || n !in 32..256 || p3 + 8 * n > 0x8000) continue
            val r = p1 - 0x4000; val wd = p2 - 0x4000; val bm = p3 - 0x4000
            // Every character points at a glyph there is; every width fits the 8-pixel cell; most glyphs have ink.
            if ((0 until table).any { (bank[r + it].toInt() and 255) >= n }) continue
            if ((0 until n).any { (bank[wd + it].toInt() and 255) !in 1..8 }) continue
            if ((0 until n).count { g -> (0 until 8).any { bank[bm + 8 * g + it].toInt() != 0 } } < n * 3 / 4) continue
            out += byteArrayOf((table / 128).toByte()) + bank.copyOfRange(r, r + table) + bank.copyOfRange(wd, wd + n) + bank.copyOfRange(bm, bm + 8 * n)
        }
        return out
    }

    /** Letters by character (from a space up: below that are its icons), 8 pixels tall; null if [data] isn't one. */
    fun glyphs(data: ByteArray): Map<Int, PxGlyph>? {
        if (data.isEmpty()) return null
        val table = 128 * (data[0].toInt() and 3); if (table == 0 || data.size < 1 + table) return null
        val n = (data.size - 1 - table) / 9; if (n < 32) return null
        val wd = 1 + table; val bm = wd + n
        val out = HashMap<Int, PxGlyph>()
        for (c in 0x20 until table) {
            val g = data[1 + c].toInt() and 255
            if (g >= n || (g == 0 && c != 0x20)) continue
            val w = data[wd + g].toInt() and 255
            out[c] = PxGlyph(w, 8, BooleanArray(w * 8) { i -> (data[bm + 8 * g + i / w].toInt() shr (7 - i % w)) and 1 != 0 }, w)
        }
        if (out.size < 60) return null
        if (!out.containsKey(' '.code)) out[' '.code] = PxGlyph(0, 8, BooleanArray(0), 3)
        return out
    }

    /** Its icons (the glyphs below a space: battery, sun, clock, buttons…) as black stamps, each once, see-through round. */
    fun icons(data: ByteArray): List<Draw.Stamp> {
        val table = 128 * (data.getOrElse(0) { 0 }.toInt() and 3); if (table == 0 || data.size < 1 + table) return emptyList()
        val n = (data.size - 1 - table) / 9; val wd = 1 + table; val bm = wd + n
        return (1 until 0x20).map { data[1 + it].toInt() and 255 }.filter { it in 1 until n }.distinct().mapNotNull { g ->
            val w = data[wd + g].toInt() and 255
            val px = IntArray(w * 8) { i -> if ((data[bm + 8 * g + i / w].toInt() shr (7 - i % w)) and 1 != 0) 3 else -1 }
            // Narrow ones are pieces of a wider drawing (the battery's ends).
            if (w < 5 || px.count { it == 3 } < 4) null else Draw.Stamp(w, 8, px)
        }
    }

    fun file(k: Int) = "photofont_$k.bin"
}

/**
 * A TrueType font from bitmap glyphs ([build]; [write] takes any outlines): every lit run of a row is one square outline, so the letters stay exact pixels at
 * any size. [em] pixels to the em; a glyph's top row starts [top] pixels above the baseline. Code points above 0xFFFF
 * are left out (cmap format 4). The same tables as tools/make_pixel_font.py writes for the res font.
 */
object PixelTtf {
    /** A letter as outlines, each x, y, x, y… in font units (y up from the line it stands on), and how far the next one starts. */
    class Letter(val adv: Int, val outlines: List<IntArray>)

    fun build(glyphs: Map<Int, PxGlyph>, em: Int, top: Int, name: String, bold: Boolean): ByteArray {
        val u = 128
        val letters = glyphs.filterKeys { it in 0x21..0xFFFE }.mapValues { (_, g) ->
            val runs = ArrayList<IntArray>()
            for (r in 0 until g.h) {
                var c = 0
                while (c < g.w) {
                    // Clockwise: (x0,y0) (x0,y1) (x1,y1) (x1,y0).
                    if (g[c, r]) { val s = c; while (c < g.w && g[c, r]) c++; val y1 = (top + g.up - r) * u; val y0 = y1 - u; runs += intArrayOf(s * u, y0, s * u, y1, c * u, y1, c * u, y0) } else c++
                }
            }
            Letter(g.adv * u, runs)
        }
        return write(letters, space = (glyphs[0x20]?.adv ?: (glyphs.values.firstOrNull()?.adv ?: em / 2)) * u, em = em * u, asc = top * u, desc = (em - top) * u, unit = u,
            capital = top * u, small = (top * 4 / 7) * u, name = name, bold = bold)
    }

    /** The font file: [letters] by code point (0x21..0xFFFE), all sizes in font units, [em] of them to the em. [unit]: one of its drawing's pixels. */
    fun write(letters: Map<Int, Letter>, space: Int, em: Int, asc: Int, desc: Int, unit: Int, capital: Int, small: Int, name: String, bold: Boolean): ByteArray {
        val u = unit; val across = em / u
        val chars = letters.keys.sorted()
        val order = listOf<Int?>(null, 0x20) + chars
        val maxAdv = maxOf(letters.values.maxOfOrNull { it.adv } ?: u, space)
        val glyf = ByteArrayOutputStream(); val loca = ArrayList<Int>(); val hmtx = ByteArrayOutputStream()
        var maxPts = 0; var maxCont = 0
        for (cp in order) {
            loca += glyf.size()
            // The first one is for letters it hasn't got: a block.
            val right = maxOf(2, across / 2 - 1) * u
            val cs = if (cp == null) listOf(intArrayOf(u, 0, u, capital - u, right, capital - u, right, 0)) else letters[cp]?.outlines.orEmpty()
            val adv = if (cp == null) maxOf(3, across / 2) * u else if (cp == 0x20) space else letters.getValue(cp).adv
            if (cs.isEmpty()) { hmtx.write(be16(adv)); hmtx.write(be16(0)); continue }
            val d = DataOutputStream(glyf)
            val pts = cs.flatMap { o -> List(o.size / 2) { o[2 * it] to o[2 * it + 1] } }
            val left = pts.minOf { it.first }
            d.writeShort(cs.size); d.writeShort(left); d.writeShort(pts.minOf { it.second }); d.writeShort(pts.maxOf { it.first }); d.writeShort(pts.maxOf { it.second })
            var end = -1; cs.forEach { end += it.size / 2; d.writeShort(end) }
            d.writeShort(0)
            repeat(pts.size) { d.writeByte(1) }
            // Coordinates as 16-bit steps from the last point.
            var px = 0; pts.forEach { d.writeShort(it.first - px); px = it.first }
            var py = 0; pts.forEach { d.writeShort(it.second - py); py = it.second }
            while (glyf.size() % 4 != 0) glyf.write(0)
            maxPts = maxOf(maxPts, pts.size); maxCont = maxOf(maxCont, cs.size)
            hmtx.write(be16(adv)); hmtx.write(be16(left))
        }
        loca += glyf.size()
        val n = order.size

        // cmap format 4: runs of code points whose glyph numbers also run on.
        val ids = chars.withIndex().associate { (i, c) -> c to i + 2 } + (0x20 to 1)
        val keys = ids.keys.sorted()
        val segs = ArrayList<IntArray>()
        for (k in keys) { val l = segs.lastOrNull(); if (l != null && k == l[1] + 1 && ids[k] == ids[l[1]]!! + 1) l[1] = k else segs += intArrayOf(k, k) }
        segs += intArrayOf(0xFFFF, 0xFFFF)
        val sc = segs.size; val es = 31 - Integer.numberOfLeadingZeros(sc); val sr = 2 * (1 shl es)
        val sub = ByteArrayOutputStream().also { o -> val d = DataOutputStream(o)
            d.writeShort(4); d.writeShort(16 + sc * 8); d.writeShort(0); d.writeShort(sc * 2); d.writeShort(sr); d.writeShort(es); d.writeShort(sc * 2 - sr)
            segs.forEach { d.writeShort(it[1]) }; d.writeShort(0); segs.forEach { d.writeShort(it[0]) }
            segs.forEach { s -> d.writeShort(if (s[0] == 0xFFFF) 1 else (ids[s[0]]!! - s[0]) and 0xFFFF) }
            repeat(sc) { d.writeShort(0) } }.toByteArray()
        val cmap = bytes { writeShort(0); writeShort(2); writeShort(0); writeShort(3); writeInt(20); writeShort(3); writeShort(1); writeInt(20); write(sub) }

        val now = 0x7C25B080L  // a fixed date (2026), so the same glyphs make the same file
        val head = bytes { writeInt(0x00010000); writeInt(0x00010000); writeInt(0); writeInt(0x5F0F3CF5); writeShort(0b1011); writeShort(em)
            writeLong(now); writeLong(now); writeShort(0); writeShort(-desc); writeShort(maxAdv); writeShort(asc); writeShort(if (bold) 1 else 0); writeShort(8); writeShort(2); writeShort(1); writeShort(0) }
        val hhea = bytes { writeInt(0x00010000); writeShort(asc); writeShort(-desc); writeShort(0); writeShort(maxAdv); writeShort(0); writeShort(0); writeShort(maxAdv)
            writeShort(1); writeShort(0); writeShort(0); repeat(4) { writeShort(0) }; writeShort(0); writeShort(n) }
        val maxp = bytes { writeInt(0x00010000); writeShort(n); writeShort(maxPts); writeShort(maxCont); writeShort(0); writeShort(0); writeShort(2); repeat(8) { writeShort(0) } }
        val fixed = (letters.values.map { it.adv } + space).distinct().size == 1
        val post = bytes { writeInt(0x00030000); writeInt(0); writeShort(-u); writeShort(u / 2); writeInt(if (fixed) 1 else 0); repeat(4) { writeInt(0) } }
        val os2 = bytes { writeShort(4); writeShort(space); writeShort(if (bold) 700 else 400); writeShort(5); writeShort(0)
            listOf(em * 65 / 100, em * 70 / 100, 0, em * 14 / 100, em * 65 / 100, em * 70 / 100, 0, em * 48 / 100, em / 20, em * 26 / 100, 0).forEach { writeShort(it) }
            write(ByteArray(10)); write(ByteArray(16)); write("CAMD".toByteArray()); writeShort(if (bold) 0x20 else 0x40); writeShort(0x20); writeShort(0xFFFF)
            writeShort(asc); writeShort(-desc); writeShort(0); writeShort(asc); writeShort(desc); writeInt(1); writeInt(0)
            writeShort(small); writeShort(capital); writeShort(0); writeShort(0x20); writeShort(0) }
        val style = if (bold) "Bold" else "Regular"
        val recs = listOf(1 to name, 2 to style, 3 to "$name $style", 4 to "$name $style", 5 to "Version 1.0", 6 to name.replace(" ", "") + "-" + style)
        val nameTable = run {
            val data = ByteArrayOutputStream()
            bytes { writeShort(0); writeShort(recs.size); writeShort(6 + 12 * recs.size)
                recs.forEach { (id, t) -> val b = t.toByteArray(Charsets.UTF_16BE); writeShort(3); writeShort(1); writeShort(0x409); writeShort(id); writeShort(b.size); writeShort(data.size()); data.write(b) }
                write(data.toByteArray()) }
        }
        val locaB = bytes { loca.forEach { writeInt(it) } }
        val tables = sortedMapOf(compareBy<String> { it }, "OS/2" to os2, "cmap" to cmap, "glyf" to glyf.toByteArray(), "head" to head, "hhea" to hhea,
            "hmtx" to hmtx.toByteArray(), "loca" to locaB, "maxp" to maxp, "name" to nameTable, "post" to post)
        val nt = tables.size; val tes = 31 - Integer.numberOfLeadingZeros(nt); val tsr = 16 * (1 shl tes)
        val out = ByteArrayOutputStream(); val d = DataOutputStream(out)
        d.writeInt(0x00010000); d.writeShort(nt); d.writeShort(tsr); d.writeShort(tes); d.writeShort(nt * 16 - tsr)
        var off = 12 + 16 * nt; var headAt = 0
        for ((tag, t) in tables) {
            d.write(tag.toByteArray(Charsets.US_ASCII)); d.writeInt(checksum(t)); d.writeInt(off); d.writeInt(t.size)
            if (tag == "head") headAt = off
            off += (t.size + 3) / 4 * 4
        }
        for (t in tables.values) { d.write(t); repeat((4 - t.size % 4) % 4) { d.writeByte(0) } }
        val font = out.toByteArray()
        val adj = (0xB1B0AFBAL - (checksum(font).toLong() and 0xFFFFFFFFL)).toInt()
        for (i in 0 until 4) font[headAt + 8 + i] = (adj ushr (24 - 8 * i)).toByte()
        return font
    }

    private fun be16(v: Int) = byteArrayOf((v shr 8).toByte(), v.toByte())
    private fun bytes(f: DataOutputStream.() -> Unit): ByteArray = ByteArrayOutputStream().also { DataOutputStream(it).f() }.toByteArray()
    internal fun checksum(b: ByteArray): Int {
        var s = 0
        for (i in b.indices step 4) {
            var w = 0
            for (k in 0 until 4) w = (w shl 8) or (if (i + k < b.size) b[i + k].toInt() and 255 else 0)
            s += w
        }
        return s
    }
}
