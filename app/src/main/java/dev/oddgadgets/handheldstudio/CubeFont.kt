package dev.oddgadgets.handheldstudio

import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import java.io.File
import java.nio.ByteBuffer
import java.util.zip.CRC32
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * The GameCube's own two fonts, out of the user's IPL.bin (its BIOS; never shipped), for the Player look: Western letters each as
 * wide as they are, and Japanese ones. Both sit packed (Yay0) near the end of the file, in cells of 24 × 24 with four shades. Their
 * edges are traced to outlines, so they're smooth at any size, and made into a TrueType font once ([PixelTtf]). What's kept is the
 * packed fonts only ([FILE]), in the app's own files.
 */
object CubeFont {
    const val NAME = "GameCube"
    const val FILE = "cubefont.bin"
    private const val SIZE = 2 shl 20
    /** Bump when the tracing changes, so the font is made again. */
    private const val VERSION = 1

    /** Whether [d] could be one, by its size. */
    fun fits(d: ByteArray) = d.size == SIZE
    /** The packed fonts in an IPL.bin, one after the other; null when [ipl] isn't one. */
    fun find(ipl: ByteArray): ByteArray? = if (!fits(ipl)) null else kept(ipl, SIZE / 2)?.let { l -> l.fold(ByteArray(0)) { a, (from, to) -> a + ipl.copyOfRange(from, to) } }
    /** Where the packed fonts are in [d]; null without the Western one. */
    private fun kept(d: ByteArray, start: Int = 0): List<Pair<Int, Int>>? {
        val l = ArrayList<Pair<Int, Int>>(); var western = false; var at = start
        while (at < d.size - 16) {
            if (d[at] != 'Y'.code.toByte() || d[at + 1] != 'a'.code.toByte() || d[at + 2] != 'y'.code.toByte() || d[at + 3] != '0'.code.toByte()) { at++; continue }
            val (b, end) = unpack(d, at) ?: run { at++; null } ?: continue
            val s = Sheet.of(b); if (s == null) { at++; continue }
            if (s.first == 0x20) western = true
            l += at to end; at = end
        }
        return l.takeIf { western }
    }

    /** Yay0: a bit for each step, a byte as it is or a piece from before again. With where it ends. */
    internal fun unpack(d: ByteArray, at: Int): Pair<ByteArray, Int>? = try {
        val h = ByteBuffer.wrap(d); val size = h.getInt(at + 4); var links = at + h.getInt(at + 8); var plain = at + h.getInt(at + 12)
        if (size !in 1..SIZE) null else { val out = ByteArray(size); var n = 0; var bits = 0; var left = 0; var mask = at + 16
            while (n < size) {
                if (left == 0) { bits = h.getInt(mask); mask += 4; left = 32 }
                if (bits < 0) out[n++] = d[plain++] else { val v = h.getShort(links).toInt() and 0xFFFF; links += 2
                    val long = if (v shr 12 == 0) (d[plain++].toInt() and 255) + 18 else (v shr 12) + 2; val from = n - (v and 0xFFF) - 1
                    for (k in 0 until minOf(long, size - n)) out[n + k] = out[from + k]; n = minOf(size, n + long) }
                bits = bits shl 1; left-- }
            out to maxOf(plain, links) }
    } catch (_: IndexOutOfBoundsException) { null }

    /** One unpacked font. */
    internal class Sheet private constructor(private val b: ByteArray, val first: Int, val w: Int, val h: Int, private val across: Int, private val down: Int, private val sw: Int, private val sh: Int, private val widths: Int, private val image: Int) {
        val count get() = (b.size - image) / (sw * sh / 4) * across * down
        fun width(k: Int) = b[widths + k].toInt() and 255
        /** Letter [k]'s shades, 0 to 3, row by row: two bits each, in squares of 8 × 8. */
        fun cell(k: Int) = IntArray(w * h) { i -> val x = k % across * w + i % w; val y = k / across % down * h + i / w; val page = k / (across * down)
            val at = image + page * (sw * sh / 4) + (y / 8 * (sw / 8) + x / 8) * 16 + y % 8 * 2 + x % 8 / 4; b[at].toInt() shr (6 - x % 4 * 2) and 3 }
        companion object { fun of(b: ByteArray): Sheet? { if (b.size < 48) return null
            val h = ByteBuffer.wrap(b); fun s(at: Int) = h.getShort(at).toInt() and 0xFFFF
            val f = Sheet(b, s(2), s(16), s(18), s(26), s(28), s(30), s(32), s(34), h.getInt(36))
            return f.takeIf { it.w == 24 && it.h == 24 && it.across in 1..64 && it.down in 1..64 && it.sw >= it.across * 24 && it.sh >= it.down * 24 && it.sw <= 1024 && it.sh <= 1024 && (it.first == 0x20 || it.first == 0x8140) &&
                it.image in 48 until b.size && it.count >= 224 && it.widths in 40 until b.size - 224 } } }
    }

    /** What the Japanese one has, in its order: its signs and letters, the narrow ones ([NARROW] of them), a row of its maker's, then the kanji. */
    private const val NARROW = 189
    private val japanese: Map<Char, Int> by lazy { val set = java.nio.charset.Charset.forName("windows-31j"); val m = LinkedHashMap<Char, Int>(); var k = 0
        fun row(lead: Int) { for (t in 0x40..0xFC) if (t != 0x7F) { val c = String(byteArrayOf(lead.toByte(), t.toByte()), set); if (c.length == 1 && c[0] != '\uFFFD' && c[0] !in '\uE000'..'\uF8FF') m.putIfAbsent(c[0], k++) } }
        for (l in 0x81..0x84) row(l); k += NARROW; row(0x87); for (l in 0x88..0x98) row(l); m }
    /** The rest of what it has (Greek, Cyrillic, whole-width signs) would stand too far apart in a line of ours. */
    private fun ours(c: Char) = c in '\u3000'..'\u30FF' || c in '\u4E00'..'\u9FFF' || c in '\uFF01'..'\uFF60' || c in '\u2190'..'\u2193'

    /** The letters and where each is: which font, which cell, how wide. */
    internal fun letters(packed: ByteArray): Map<Char, Triple<Sheet, Int, Int>>? {
        val sheets = kept(packed)?.mapNotNull { (at, _) -> unpack(packed, at)?.let { Sheet.of(it.first) } } ?: return null
        val out = LinkedHashMap<Char, Triple<Sheet, Int, Int>>(); val west = sheets.first { it.first == 0x20 }; val set = java.nio.charset.Charset.forName("windows-1252")
        for (b in 0x20..0xFF) String(byteArrayOf(b.toByte()), set)[0].let { c -> if (c != '\uFFFD' && (c == ' ' || west.cell(b - 0x20).any { it > 0 })) out[c] = Triple(west, b - 0x20, west.width(b - 0x20)) }
        sheets.firstOrNull { it.first != 0x20 }?.let { s -> japanese.forEach { (c, k) -> if (ours(c) && c !in out && k < s.count) out[c] = Triple(s, k, s.w) } }
        return out
    }

    /** The outlines round what's darker than [line] in [px] (shades 0..3, [w] wide), ink to the right going round; corners as x, y in cells from the top left. */
    internal fun trace(px: IntArray, w: Int, line: Float): List<FloatArray> {
        val h = px.size / w; val gw = w + 2; val gh = h + 2
        fun v(x: Int, y: Int) = if (x in 1..w && y in 1..h) px[(y - 1) * w + x - 1] else 0
        // The crossing between two neighbours: 2 × place for one beside the other, + 1 for one under the other.
        val next = IntArray(gw * gh * 2) { -1 }
        for (y in 0 until gh - 1) for (x in 0 until gw - 1) {
            val a = v(x, y); val b = v(x + 1, y); val c = v(x + 1, y + 1); val d = v(x, y + 1)
            val kind = (if (a > line) 1 else 0) or (if (b > line) 2 else 0) or (if (c > line) 4 else 0) or (if (d > line) 8 else 0); if (kind == 0 || kind == 15) continue
            val t = 2 * (y * gw + x); val l = t + 1; val r = 2 * (y * gw + x + 1) + 1; val u = 2 * ((y + 1) * gw + x); val whole = a + b + c + d > 4 * line
            when (kind) { 1 -> next[t] = l; 2 -> next[r] = t; 4 -> next[u] = r; 8 -> next[l] = u; 3 -> next[r] = l; 6 -> next[u] = t; 12 -> next[l] = r; 9 -> next[t] = u
                14 -> next[l] = t; 13 -> next[t] = r; 11 -> next[r] = u; 7 -> next[u] = l
                5 -> if (whole) { next[t] = r; next[u] = l } else { next[t] = l; next[u] = r }
                10 -> if (whole) { next[l] = t; next[r] = u } else { next[r] = t; next[l] = u } }
        }
        val out = ArrayList<FloatArray>()
        for (s in next.indices) { if (next[s] < 0) continue; val pts = ArrayList<Float>(); var e = s
            while (next[e] >= 0) { val x = e / 2 % gw; val y = e / 2 / gw; val p = v(x, y); val q = if (e % 2 == 0) v(x + 1, y) else v(x, y + 1); val part = (line - p) / (q - p)
                pts += x - 0.5f + if (e % 2 == 0) part else 0f; pts += y - 0.5f + if (e % 2 == 0) 0f else part; val n = next[e]; next[e] = -1; e = n }
            thin(pts.toFloatArray())?.let { out += it } }
        return out
    }
    /** The corners that matter: the rest lie within a twelfth of a cell of the line between them. */
    private fun thin(p: FloatArray): FloatArray? { val n = p.size / 2; if (n < 3) return null; val keep = BooleanArray(n)
        val far = (0 until n).maxBy { hypot(p[2 * it] - p[0], p[2 * it + 1] - p[1]) }; keep[0] = true; keep[far] = true
        fun cut(a: Int, b: Int) { if (b - a < 2) return; val ax = p[2 * a]; val ay = p[2 * a + 1]; val bx = p[2 * (b % n)] - ax; val by = p[2 * (b % n) + 1] - ay; val long = hypot(bx, by); var most = 0f; var at = -1
            for (k in a + 1 until b) { val dx = p[2 * k] - ax; val dy = p[2 * k + 1] - ay; val off = if (long < 1e-4f) hypot(dx, dy) else abs(dx * by - dy * bx) / long; if (off > most) { most = off; at = k } }
            if (most > 1f / 12) { keep[at] = true; cut(a, at); cut(at, b) } }
        cut(0, far); cut(far, n)
        val l = (0 until n).filter { keep[it] }; return if (l.size < 3) null else FloatArray(l.size * 2) { p[2 * l[it / 2] + it % 2] } }

    private const val UNITS = 64
    /** The font itself; [heavy]: a little thicker, for headings. */
    fun build(packed: ByteArray, heavy: Boolean): ByteArray? { val all = letters(packed) ?: return null
        val (sheet, k) = all['H'] ?: return null; val base = sheet.cell(k).indexOfLast { it > 1 } / sheet.w + 1
        val line = if (heavy) 0.9f else 1.5f
        val drawn = all.filterKeys { it != ' ' }.entries.associate { (c, at) -> val (s, i, wide) = at
            c.code to PixelTtf.Letter(wide * UNITS, trace(s.cell(i), s.w, line).map { o -> IntArray(o.size) { n -> (if (n % 2 == 0) o[n] * UNITS else (base - o[n]) * UNITS).roundToInt() } }) }
        val em = 24 * UNITS
        // As high and low as the phone's own font, so nothing moves.
        return PixelTtf.write(drawn, space = all.getValue(' ').third * UNITS, em = em, asc = em * 93 / 100, desc = em * 24 / 100, unit = UNITS, capital = base * UNITS * 3 / 4, small = base * UNITS * 9 / 16, name = "Handheld Studio $NAME", bold = false) }

    private fun dir(ctx: android.content.Context) = File(ctx.filesDir, "fonts").apply { mkdirs() }
    private fun made(ctx: android.content.Context) = dir(ctx).listFiles { f -> f.name.startsWith("cube-") }.orEmpty().toList()
    /** The font as it was made before, at once; null if it wasn't. */
    fun ready(ctx: android.content.Context): FontFamily? = made(ctx).filter { it.name.startsWith("cube-$VERSION-") && it.name.endsWith(".ttf") }.let { l -> val heavy = l.firstOrNull { it.name.endsWith("-heavy.ttf") }; val plain = l.firstOrNull { it != heavy }
        if (heavy == null || plain == null) null else FontFamily(Font(plain), Font(heavy, FontWeight.Medium), Font(heavy, FontWeight.Bold)) }
    /** Made out of what's kept, or out of [packed], which is kept then. Takes a moment: not on the main thread. */
    fun make(ctx: android.content.Context, packed: ByteArray? = null): FontFamily? { val d = packed ?: CartFont.load(ctx, FILE) ?: return null
        val plain = build(d, false) ?: return null; val heavy = build(d, true) ?: return null
        val key = "cube-$VERSION-" + CRC32().apply { update(d) }.value.toString(16); val old = made(ctx)
        for ((n, b) in listOf("$key.ttf" to plain, "$key-heavy.ttf" to heavy)) File(dir(ctx), n).writeSafely(b)
        old.forEach { if (it.name != "$key.ttf" && it.name != "$key-heavy.ttf") it.delete() }
        if (packed != null) File(ctx.filesDir, FILE).writeSafely(packed)
        return ready(ctx) }
    fun forget(ctx: android.content.Context) { File(ctx.filesDir, FILE).delete(); made(ctx).forEach { it.delete() } }
}
