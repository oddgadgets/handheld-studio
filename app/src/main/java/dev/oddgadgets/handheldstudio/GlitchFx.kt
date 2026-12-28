package dev.oddgadgets.handheldstudio

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Original: a photo gone wrong, as when a Game Boy decodes its picture from the wrong place in its memory. Nothing is drawn
 * for it: the garbage is the photo's own bytes (16 for each 8 × 8 tile, two for a row: one for each bit), read from the
 * wrong address, so rows and bits mix, or run through the decoder twice, which smears them into stripes.
 */
internal object Glitch {
    const val COLS = 16; const val ROWS = 14; const val N = COLS * ROWS; const val W = COLS * 8; const val H = ROWS * 8
    /** How many stretches of tiles can go wrong. */
    const val ALL = 30
    /** This many stay wrong in a photo marked as deleted: you can still see which one it is. */
    const val KEPT = 7
    private const val BYTES = N * 16
    private fun roll(a: Int, b: Int): Int { var x = (a + 1) * 73856093 xor (b + 1) * 19349663; x = x xor (x ushr 13); x *= 1274126177; return (x ushr 7) and 0xFFFF }

    /** The bytes a Game Boy would keep [shades] (0..3, [W] × [H]) in. */
    fun bytes(shades: ByteArray) = ByteArray(BYTES).also { out -> for (y in 0 until H) for (x in 0 until W) { val v = shades[y * W + x].toInt(); val at = (y / 8 * COLS + x / 8) * 16 + y % 8 * 2; val bit = 7 - x % 8
        out[at] = (out[at].toInt() or ((v and 1) shl bit)).toByte(); out[at + 1] = (out[at + 1].toInt() or ((v shr 1) shl bit)).toByte() } }

    /** A byte as the games' own picture packing undoes it: every bit flips all that follow. On what was never packed: stripes. */
    private fun smear(b: Int): Int { var v = b and 255; v = v xor (v ushr 1); v = v xor (v ushr 2); v = v xor (v ushr 4); return v }
    /** Tile [k] of [out] read from byte [from] of [mem]; [how]: 0 as it is, 1 smeared, 2 smeared with its two bits mixed, 3 one row over and over. */
    private fun tile(mem: ByteArray, out: ByteArray, k: Int, from: Int, how: Int) { val x0 = k % COLS * 8; val y0 = k / COLS * 8
        for (r in 0 until 8) { val row = if (how == 3) r and 1 else r; val at = Math.floorMod(from + row * 2, BYTES - 1); var a = mem[at].toInt() and 255; var b = mem[at + 1].toInt() and 255
            if (how != 0) { a = smear(a); b = smear(b) }; if (how >= 2) b = b xor a
            for (c in 0 until 8) { val bit = 7 - c; out[(y0 + r) * W + x0 + c] = (((a shr bit) and 1) or (((b shr bit) and 1) shl 1)).toByte() } } }

    /** The picture with its first [runs] stretches of tiles read from the wrong place: shades 0..3. */
    fun wrong(mem: ByteArray, seed: Int, runs: Int): ByteArray { val out = ByteArray(W * H); for (k in 0 until N) tile(mem, out, k, k * 16, 0)
        for (r in 0 until runs) { val at = roll(seed, r * 3) % N; val long = 3 + roll(seed, r * 3 + 1) % 10; val by = roll(seed, r * 3 + 2)
            // Never a whole number of tiles off: the rows come out shifted and their bits swapped.
            for (k in at until minOf(N, at + long)) tile(mem, out, k, k * 16 + (by % BYTES or 1) + 2 * (by % 5), by / 7 % 4) }
        return out }

    /**
     * Gone for good: the whole picture is garbage. It's filled column by column, as the games' own pictures were, so each
     * column slips on its own. [beat] rolls it again.
     */
    fun garbage(mem: ByteArray, seed: Int, beat: Int): ByteArray { val out = ByteArray(W * H); val s = seed + beat * 31
        for (x in 0 until COLS) { val base = roll(s, x / 3) * 7 + x * 0x71; val how = roll(s, 40 + x) % 7; for (y in 0 until ROWS)
            tile(mem, out, y * COLS + x, base + y * (if (how < 3) 16 else 6 + how * 5) + roll(s, 90 + x * ROWS + y) % 3, if (roll(s, 400 + x * ROWS + y) % 6 == 0) 0 else 1 + how % 3) }
        return out }

    /** Marked as deleted at [t] (0..1): stretch after stretch goes wrong; unless it [stays], the rest too, and then it's wiped tile by tile. */
    fun marked(mem: ByteArray, seed: Int, t: Float, stays: Boolean): ByteArray { val q = beat(t)
        if (q < 0.5f || stays) return wrong(mem, seed, (KEPT * q / 0.5f).roundToInt().coerceAtMost(KEPT))
        val a = wrong(mem, seed, KEPT + ((ALL - KEPT) * ((q - 0.5f) / 0.22f)).toInt().coerceIn(0, ALL - KEPT)); val gone = N * ((q - 0.72f) / 0.24f)
        for (y in 0 until H) for (x in 0 until W) if (y / 8 * COLS + x / 8 < gone) a[y * W + x] = EMPTY
        return a }
    /**
     * Deleted for good at [t]: you watch it die. A few bad spots (there already in a [marked] photo), the rot spreads from
     * them, faster and faster, until it's all garbage; that twitches a few times, longer and longer apart; then it goes
     * out, bit by bit, with two last gasps.
     */
    fun forGood(mem: ByteArray, seed: Int, t: Float, marked: Boolean = false, keep: Keep = Keep()): ByteArray { val q = dying(t, seed)
        val spots = if (marked) KEPT else (KEPT * q / 0.12f).toInt().coerceAtMost(KEPT)
        if (q < ROTTEN) { val r = (q / ROTTEN).let { it * it * (0.5f + 0.5f * it) }; val now = (q * DYING).roundToInt()
            val a = keep.of(0, spots) { wrong(mem, seed, spots) }; if (r <= 0f) return a.copyOf()
            // Where it's just got to it's still changing; behind that it has set.
            val set = keep.of(1, 0) { garbage(mem, seed, 0) }; val fresh = garbage(mem, seed, 1 + now); val far = keep.far ?: rot(seed).also { keep.far = it }
            return ByteArray(W * H) { val d = far[it / W / 8 * COLS + it % W / 8]; if (d > r) a[it] else if (d > r - 0.12f) fresh[it] else set[it] } }
        val a = garbage(mem, seed, TWITCHES.count { q >= it } * 7)
        if (q >= GONE || q in 0.86f..0.885f || q in 0.93f..0.95f) return ByteArray(W * H) { EMPTY }
        val lost = ((q - OUT) / (GONE - OUT)).coerceAtLeast(0f)
        if (lost > 0f) for (i in a.indices) if (roll(seed + 7, i / W / 8 * COLS + i % W / 8) / 65536f < lost) a[i] = EMPTY
        return a }
    /** What stays the same from beat to beat of [forGood]. */
    class Keep { var far: FloatArray? = null; private val key = IntArray(2) { -1 }; private val had = arrayOfNulls<ByteArray>(2)
        fun of(k: Int, at: Int, make: () -> ByteArray): ByteArray = had[k]?.takeIf { key[k] == at } ?: make().also { had[k] = it; key[k] = at } }
    private const val ROTTEN = 0.58f; private const val OUT = 0.8f; private const val GONE = 0.97f
    /** When all of it jumps, once it's garbage. */
    val TWITCHES = listOf(0.6f, 0.63f, 0.67f, 0.74f, 0.83f, 0.9f)
    /** When the rot gets to each tile (0..1), from four spots outwards, a bit ragged. */
    private fun rot(seed: Int): FloatArray { val d = FloatArray(N) { k -> (0..3).minOf { s -> val at = roll(seed + 3, s) % N; kotlin.math.hypot((k % COLS - at % COLS).toFloat(), (k / COLS - at / COLS).toFloat()) } + 3f * roll(seed + 5, k) / 65536f }
        val most = d.max(); for (k in d.indices) d[k] /= most; return d }
    private const val DYING = 38
    /** Its beats, quicker than [beat]'s for its length; not every photo on the same frame. */
    fun dying(t: Float, seed: Int) = if (t >= 1f) 1f else ((t * DYING + (seed and 3) / 4f).toInt() / DYING.toFloat()).coerceAtMost(1f)
    const val EMPTY: Byte = -1
    /** It moves in beats, not smoothly. */
    private const val STEPS = 24
    fun beat(t: Float) = (t * STEPS).toInt() / STEPS.toFloat()

    /** A tile's own picture as its four shades, whatever it is (a colour photo by how light it is), and what's made of it. */
    class Pic(pic: androidx.compose.ui.graphics.ImageBitmap) {
        private val colors = IntArray(4); val mem: ByteArray; val keep = Keep()
        init { val b = pic.asAndroidBitmap().let { if (it.config == android.graphics.Bitmap.Config.HARDWARE) it.copy(android.graphics.Bitmap.Config.ARGB_8888, false) else it }
            val px = IntArray(b.width * b.height); b.getPixels(px, 0, b.width, 0, 0, b.width, b.height)
            val own = IntArray(W * H) { px[((it / W * 2 + 1) * b.height / (2 * H)) * b.width + (it % W * 2 + 1) * b.width / (2 * W)] }
            fun light(c: Int) = (c shr 16 and 255) * 77 + (c shr 8 and 255) * 150 + (c and 255) * 29
            // Each colour once (unboxed: a photo is 14,336 of them, on its way to the screen).
            val all = own.copyOf().also { it.sort() }; val sorted = ArrayList<Int>(); for (k in all.indices) if (k == 0 || all[k] != all[k - 1]) sorted += all[k]; sorted.sortByDescending(::light)
            // A Game Boy photo has its four; of more, four spread over them.
            for (k in 0..3) colors[k] = sorted[if (sorted.size <= 4) minOf(k, sorted.size - 1) else k * (sorted.size - 1) / 3]
            val l = IntArray(4) { light(colors[it]) }
            mem = bytes(ByteArray(W * H) { i -> val v = light(own[i]); var at = 0; for (k in 1..3) if (kotlin.math.abs(l[k] - v) < kotlin.math.abs(l[at] - v)) at = k; at.toByte() }) }
        private var key = Float.NaN; private var made: androidx.compose.ui.graphics.ImageBitmap? = null
        /** [make]'s shades as a picture, made anew only when [at] changes. [moves]: one of many in a row, a pixel for a pixel (nine times less to make and to send to the screen). */
        fun show(at: Float, moves: Boolean = false, make: (ByteArray) -> ByteArray) = made?.takeIf { key == at } ?: run { val v = make(mem)
            android.graphics.Bitmap.createBitmap(IntArray(W * H) { if (v[it] == EMPTY) 0 else colors[v[it].toInt()] }, W, H, android.graphics.Bitmap.Config.ARGB_8888).let { if (moves) it else evenPixels(it) }.asImageBitmap().also { made = it; key = at } }
    }
}

/**
 * Color, Tear: every pair of lines has its own scroll, as its games did it: they sway further and further, then come apart
 * to both sides, a line of the intro's colours at each torn edge. [t] 0..1.
 */
internal fun DrawScope.drawTorn(pic: androidx.compose.ui.graphics.ImageBitmap, t: Float) {
    val lines = 56; val u = size.width / 128f; val sway = (t / TORN_AT).coerceAtMost(1f); val q = ((t - TORN_AT) / (1f - TORN_AT)).coerceIn(0f, 1f)
    fun off(k: Int) = ((sin(k * 0.32f + t * 26f) * 9f * sway * (1f - q) + (if (k % 2 == 0) -1f else 1f) * q * q * 134f).roundToInt() * u)
    fun y(k: Int) = (size.height * k / lines).roundToInt()
    val sheet = TileSheet(pic, smooth = false)
    clipRect { for (k in 0 until lines) { val x = off(k).roundToInt(); sheet.add(0, pic.height * k / lines, pic.width, pic.height * (k + 1) / lines - pic.height * k / lines, x, y(k), x + size.width.roundToInt(), y(k + 1)) }
        with(sheet) { flush() }
        if (q > 0f) for (k in 0 until lines) { val x = off(k) + if (k % 2 == 0) size.width else -3 * u
            drawRect(GBC_WAVE[k / 2 % GBC_WAVE.size], Offset(x, y(k).toFloat()), androidx.compose.ui.geometry.Size(3 * u, (y(k + 1) - y(k)).toFloat())) } }
}
