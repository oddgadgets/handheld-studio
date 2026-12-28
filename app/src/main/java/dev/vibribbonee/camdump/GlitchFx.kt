package dev.vibribbonee.camdump

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Original: a photo's 8 × 8 tiles gone wrong, as when a Game Boy reads its picture from the wrong place in its memory.
 * Nothing is drawn for it: every wrong tile is another tile of the same photo.
 */
internal object Glitch {
    const val COLS = 16; const val ROWS = 14; const val N = COLS * ROWS
    /** How many stretches of tiles can go wrong. */
    const val ALL = 26
    /** This many stay wrong in a photo marked as deleted: you can still see which one it is. */
    const val KEPT = 7
    private fun roll(a: Int, b: Int): Int { var x = (a + 1) * 73856093 xor (b + 1) * 19349663; x = x xor (x ushr 13); x *= 1274126177; return (x ushr 7) and 0xFFFF }

    /** Which tile each place shows with the first [runs] stretches gone wrong: a stretch reads from further on, or one tile over and over. */
    fun tiles(seed: Int, runs: Int) = IntArray(N) { it }.also { a ->
        for (r in 0 until runs) { val at = roll(seed, r * 3) % N; val long = 4 + roll(seed, r * 3 + 1) % 9; val by = roll(seed, r * 3 + 2)
            for (k in at until minOf(N, at + long)) a[k] = if (by % 3 == 0) at else (k + 1 + by % (N - 1)) % N } }

    /**
     * Gone for good: the size it reads is wrong too, so what's left is a tall block of short, repeating stretches with its
     * top left missing (our own take on the best known glitch of the era). -1: nothing there. [beat] rolls it again.
     */
    fun block(seed: Int, beat: Int) = IntArray(N) { k -> val x = k % COLS - 3; val y = k / COLS
        if (x !in 0..9 || x < 5 && y < 6) -1 else (roll(seed + beat * 31, x / 2) + (y % 4) * 37 + x) % N }

    /** Marked as deleted at [t] (0..1): stretch after stretch goes wrong; unless it [stays], the rest too, and then it's wiped tile by tile. */
    fun marked(seed: Int, t: Float, stays: Boolean): IntArray { val q = (t * STEPS).toInt() / STEPS.toFloat()
        if (q < 0.5f || stays) return tiles(seed, (KEPT * q / 0.5f).roundToInt().coerceAtMost(KEPT))
        val a = tiles(seed, KEPT + ((ALL - KEPT) * ((q - 0.5f) / 0.22f)).toInt().coerceIn(0, ALL - KEPT)); val gone = N * ((q - 0.72f) / 0.24f)
        for (k in a.indices) if (k < gone) a[k] = -1
        return a }
    /** Deleted for good at [t]: all wrong at once, then the block, rolled again and again, flickering out. */
    fun forGood(seed: Int, t: Float): IntArray { val q = (t * STEPS).toInt()
        return when { t < 0.28f -> tiles(seed, (ALL * t / 0.26f).toInt().coerceAtMost(ALL)); t < 0.78f -> block(seed, ((t - 0.28f) / 0.125f).toInt()); q % 2 == 0 && t < 0.97f -> block(seed, 4); else -> IntArray(N) { -1 } } }
    /** It moves in beats, not smoothly. */
    private const val STEPS = 24

    /** [pic] with its places showing the tiles [from], over the whole of this surface. */
    fun DrawScope.drawTiles(pic: androidx.compose.ui.graphics.ImageBitmap, from: IntArray) {
        val sheet = TileSheet(pic, smooth = false)
        fun sx(c: Int) = pic.width * c / COLS
        fun sy(r: Int) = pic.height * r / ROWS
        fun x(c: Int) = (size.width * c / COLS).roundToInt()
        fun y(r: Int) = (size.height * r / ROWS).roundToInt()
        for (k in 0 until N) { val f = from[k]; if (f < 0) continue; val c = k % COLS; val r = k / COLS; val fc = f % COLS; val fr = f / COLS
            sheet.add(sx(fc), sy(fr), sx(fc + 1) - sx(fc), sy(fr + 1) - sy(fr), x(c), y(r), x(c + 1), y(r + 1)) }
        with(sheet) { flush() } }
}

/**
 * Color, Tear: every pair of lines has its own scroll, as its games did it: they sway further and further, then come apart
 * to both sides, a line of the intro's colours at each torn edge. [t] 0..1.
 */
internal fun DrawScope.drawTorn(pic: androidx.compose.ui.graphics.ImageBitmap, t: Float) {
    val lines = 56; val u = size.width / 128f; val sway = (t / 0.4f).coerceAtMost(1f); val q = ((t - 0.4f) / 0.6f).coerceIn(0f, 1f)
    fun off(k: Int) = ((sin(k * 0.32f + t * 26f) * 9f * sway * (1f - q) + (if (k % 2 == 0) -1f else 1f) * q * q * 134f).roundToInt() * u)
    fun y(k: Int) = (size.height * k / lines).roundToInt()
    val sheet = TileSheet(pic, smooth = false)
    clipRect { for (k in 0 until lines) { val x = off(k).roundToInt(); sheet.add(0, pic.height * k / lines, pic.width, pic.height * (k + 1) / lines - pic.height * k / lines, x, y(k), x + size.width.roundToInt(), y(k + 1)) }
        with(sheet) { flush() }
        if (q > 0f) for (k in 0 until lines) { val x = off(k) + if (k % 2 == 0) size.width else -3 * u
            drawRect(GBC_WAVE[k / 2 % GBC_WAVE.size], Offset(x, y(k).toFloat()), androidx.compose.ui.geometry.Size(3 * u, (y(k + 1) - y(k)).toFloat())) } }
}
