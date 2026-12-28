package dev.oddgadgets.handheldstudio

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Player, Burst (owner's idea): the shots' glass blocks pull back, slam into each other and burst into small cubes, each
 * still a piece of its shot; they hang there, tumbling, then swirl back in and build the finished picture, bottom row first.
 */
internal object Burst {
    const val WIND = 280f
    const val SLAM = 150f
    const val BLAST = 640f
    const val BUILD = 1000f
    /** From the ring to the crash, and from there to the last cube in its place. */
    const val CRASH = WIND + SLAM
    const val MS = CRASH + BLAST + BUILD
    private const val FLY = 0.45f

    /** Columns and rows of cubes a [w] × [h] picture is built of: about square ones, some 56. */
    fun grid(w: Int, h: Int): Pair<Int, Int> {
        val cols = sqrt(56f * w / h).roundToInt().coerceIn(2, 20)
        return cols to (56f / cols).roundToInt().coerceIn(2, 20)
    }
    /** How far cube [j] is on its way in (0..1) at [f] (0..1) of the building: the bottom row first, back and forth. */
    fun home(j: Int, cols: Int, rows: Int, f: Float): Float {
        val row = rows - 1 - j / cols; val col = j % cols
        val nth = row * cols + if (row % 2 == 0) col else cols - 1 - col
        return ((f - (1f - FLY) * nth / (cols * rows - 1)) / FLY).coerceIn(0f, 1f)
    }
    /** When row [k] from the bottom is in, in ms after the crash. */
    fun rowIn(k: Int, rows: Int) = BLAST + BUILD * ((1f - FLY) * (k + 1) / rows + FLY)
    /** How far out the blocks are from where they crash: 1 = the ring; they tremble back a little first. */
    fun out(e: Float, touch: Float): Float =
        if (e < WIND) 1f + 0.2f * sin(PI.toFloat() / 2f * (e / WIND).coerceIn(0f, 1f))
        else ((e - WIND) / SLAM).coerceIn(0f, 1f).let { 1.2f + (touch - 1.2f) * it * it * it }
}

/**
 * [u] ms after the crash: every cube of the burst. [shots] at [from] (their middles as they crashed, [size0] big) become
 * [result], [whole] big about [mid]. [tints]: a colour shot's own glass, until its cubes are on their way in.
 */
internal fun DrawScope.drawBurst(u: Float, shots: List<ImageBitmap>, tints: List<Color?>, from: List<Offset>, size0: Size, result: ImageBitmap, grid: Pair<Int, Int>, mid: Offset, whole: Size) {
    val (cols, rows) = grid; val q = cols * rows; val n = shots.size
    // Each shot is cut into its share of the cubes.
    val per = ceil(q / n.toFloat()).toInt(); val gc = ceil(sqrt(per * size0.width / size0.height)).toInt().coerceAtLeast(1); val gr = ceil(per / gc.toFloat()).toInt()
    val b = (u / Burst.BLAST).coerceIn(0f, 1f); val out = 1f - (1f - b) * (1f - b) * (1f - b)
    val f = ((u - Burst.BLAST) / Burst.BUILD).coerceIn(0f, 1f)
    val cw = whole.width / cols; val ch = whole.height / rows
    // The ones in their place first, the others over them.
    for (pass in 0..1) for (j in 0 until q) {
        val v = Burst.home(j, cols, rows, f); if ((v >= 1f) != (pass == 0)) continue
        val end = mid + Offset(((j % cols) + 0.5f) * cw - whole.width / 2f, ((j / cols) + 0.5f) * ch - whole.height / 2f)
        if (v >= 1f) { piece(result, j % cols, j / cols, cols, rows, end, cw, ch, 0f, 0f, null); continue }
        val s = j % n; val k = j / n; val r = java.util.Random(j * 104729L + 17)
        val w0 = size0.width / gc; val h0 = size0.height / gr
        val start = from[s] + Offset((k % gc + 0.5f) * w0 - size0.width / 2f, (k / gc + 0.5f) * h0 - size0.height / 2f)
        // Away from the crash, each a bit its own way, then hanging in the air.
        val way = (start - mid) / size0.width + Offset((r.nextFloat() - 0.5f) * 0.9f, (r.nextFloat() - 0.5f) * 1.5f)
        val far = size0.width * (0.8f + 1.2f * r.nextFloat()); val len = way.getDistance().coerceAtLeast(0.05f)
        // The phone is narrow: the further to the side, the more it's held back, so they don't line up along the edges.
        val room = size.width / 2f - w0; val to = start + way / len * far; val dx = (to.x - mid.x) / room
        val hang = Offset(mid.x + room * dx / sqrt(1f + dx * dx), to.y); val bob = r.nextFloat() * 6f
        val at = start + (hang - start) * out + Offset(0f, sin(u / 170f + bob) * size0.width * 0.03f * b)
        val close = 0.8f + 0.7f * r.nextFloat(); val spin = (if (r.nextBoolean()) 1f else -1f) * (3f + 4f * r.nextFloat())
        // In again, in a curl round the middle.
        val e = v * v * (3f - 2f * v); val curl = mid + Offset(-(at.y - mid.y), at.x - mid.x) * 0.8f; val a = 1f - e
        val c = at * (a * a) + curl * (2f * a * e) + end * (e * e)
        val big = 1f + (close - 1f) * out * a
        val turned = spin * (0.75f * out + 0.25f * (u / 900f)) * a
        val w = (w0 + (cw - w0) * e) * big; val h = (h0 + (ch - h0) * e) * big
        if (v < 0.5f) piece(shots[s], k % gc, k / gc, gc, gr, c, w, h, turned, turned * 0.8f, tints[s])
        else piece(result, j % cols, j / cols, cols, rows, c, w, h, turned, turned * 0.8f, null)
    }
    // The crash: a white flash, and a ring running out from it.
    val z = u / 260f
    if (z < 1f) { val r = size0.width * (0.5f + 1.3f * z)
        drawCircle(Brush.radialGradient(0f to Color.White.copy(alpha = (1f - z) * 0.95f), 0.4f to Color.White.copy(alpha = 0.5f * (1f - z)), 1f to Color.Transparent, center = mid, radius = r), r, mid)
        drawCircle(Color(0xFFB8D0FF).copy(alpha = 0.8f * (1f - z)), r, mid, style = Stroke(size0.width * 0.04f * (1f - z) + 1f)) }
}

/** One cube with its part ([x], [y] of [cols] × [rows]) of [pic]. */
private fun DrawScope.piece(pic: ImageBitmap, x: Int, y: Int, cols: Int, rows: Int, at: Offset, w: Float, h: Float, rx: Float, ry: Float, tint: Color?) {
    val x0 = pic.width * x / cols; val y0 = pic.height * y / rows
    drawGlassCube(pic, x0, y0, pic.width * (x + 1) / cols - x0, pic.height * (y + 1) / rows - y0, at, w, h, rx, ry, 1f, glass = 0.8f, tint = tint)
}
