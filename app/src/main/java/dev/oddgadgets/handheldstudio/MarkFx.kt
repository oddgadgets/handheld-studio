package dev.oddgadgets.handheldstudio

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin

/*
 * Marked as deleted, in the way it was deleted. With deleted photos shown a photo stays in its place, so each look's own
 * delete ends in a state of its own instead of leaving, that state is how the photo lies there, Recover plays it
 * backwards, and Delete forever starts from it. [m] runs 0 (whole) to 1 (marked). Each is what its console could do:
 *  - Color, Tear: torn along a zig-zag, the Game Boy Printer's serrated edge, the halves apart and faded. Lines and the
 *    window moved line by line and a lighter palette: no turning, which it couldn't.
 *  - Advance, Zoom: pushed back, smaller, turned and half see-through: rotation, scaling and blending.
 *  - Super, Poof: the smoke clears on the photo in mosaic blocks, dimmed: its mosaic register and colour math.
 *  - Player, Crumble: its little cubes float loose inside the glass block, as small cubes drift inside the menu's cube.
 *  - Falls off (the Dual look's): it came off one pin and hangs crooked from the other; where nothing turns it slipped down.
 *  - Shredder outside the Player: the shredder jammed with the photo half in it.
 */

/** It has a marked state of its own ([m] in the tile). Stamp and Corrupt stay in place in their own way. */
internal val DeleteLook.ownMark get() = this == DeleteLook.TEAR || this == DeleteLook.ZOOM || this == DeleteLook.POOF || this == DeleteLook.SHRED || this == DeleteLook.FALL
/** How long marking takes, and coming back from it. */
internal val DeleteLook.markMs: Long get() = when (this) { DeleteLook.TEAR -> 750; DeleteLook.ZOOM -> 600; DeleteLook.POOF -> 850; DeleteLook.SHRED -> 950; DeleteLook.FALL -> 800; else -> ms }

/** Past its mark and back, settling (an overshoot of about a tenth). */
private fun settle(q: Float) = if (q <= 0f) 0f else if (q >= 1f) 1f else 1f - exp(-5f * q) * cos(q * 7.5f)
/** When Poof's smoke is at its thickest: the photo under it turns to blocks. */
internal const val MARK_POOF = 0.4f

/** Where the whole tile goes ([m] into the mark of [l]); [turns]: the look can turn things; [u]: a photo pixel; [side]: which pin holds. */
internal fun GraphicsLayerScope.markMove(l: DeleteLook, m: Float, turns: Boolean, u: Float, side: Int, grab: Float) {
    if (m <= 0f) return
    when (l) {
        DeleteLook.ZOOM -> { val e = settle(m); scaleX = 1f - 0.34f * e; scaleY = scaleX; rotationZ = -11f * e; alpha = 1f - 0.4f * e }
        DeleteLook.FALL -> {
            // Works loose with the same little hop as when it falls off; then one pin lets go.
            val hop = if (m < 0.25f) -6f * sin(m / 0.25f * PI.toFloat()) else 0f; val q = ((m - 0.25f) / 0.75f).coerceIn(0f, 1f)
            translationY += (hop * u).roundToInt().toFloat()
            // A shredder taking it pulls it straight first.
            val k = settle(q) * (1f - grab)
            if (turns) { transformOrigin = TransformOrigin(if (side > 0) 0.08f else 0.92f, 0.06f); rotationZ = -side * 8f * k }
            else translationY += (size.height * 0.12f * k / u).roundToInt() * u
        }
        else -> {}
    }
}

/** Poof: squashed flat the way it goes, then back to its size under the smoke. */
internal fun GraphicsLayerScope.markSquash(m: Float) {
    if (m <= 0f || m >= MARK_POOF) return
    val k = m / MARK_POOF * 0.9f; transformOrigin = TransformOrigin(0.5f, 1f)
    val squash = if (k < 0.35f) -0.5f * sin(k / 0.35f * PI.toFloat()) else ((k - 0.35f) / 0.65f).let { it * it }
    scaleX = 1f + 0.22f * squash; scaleY = 1f - 0.5f * squash
}
/** Poof's smoke over it while it's being marked (and coming back), clearing on the blocks. */
internal fun DrawScope.markSmoke(m: Float, at: androidx.compose.ui.geometry.Rect) {
    if (m < MARK_POOF * 0.7f || m >= 1f) return
    drawPoof(POOF_AT + ((m - MARK_POOF * 0.7f) / (1f - MARK_POOF * 0.7f)).coerceIn(0f, 1f) * (1f - POOF_AT), at)
}

/** The Super Nintendo's mosaic: each [k] × [k] block takes its top-left pixel, as the hardware does. */
internal fun mosaic(pic: ImageBitmap, k: Int): ImageBitmap {
    val b = pic.asAndroidBitmap(); val w = (b.width + k - 1) / k; val h = (b.height + k - 1) / k
    val out = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
    for (y in 0 until h) for (x in 0 until w) out.setPixel(x, y, b.getPixel(x * k, y * k))
    return out.asImageBitmap()
}
internal const val MOSAIC = 4

/** The picture in mosaic blocks, over the whole tile, in whole blocks. */
internal fun DrawScope.drawMosaic(blocks: ImageBitmap) =
    drawImage(blocks, IntOffset.Zero, IntSize(blocks.width, blocks.height), IntOffset.Zero, IntSize(size.width.roundToInt(), size.height.roundToInt()), filterQuality = androidx.compose.ui.graphics.FilterQuality.None)

/** The zig-zag a Tear leaves, the Game Boy Printer's serrated edge: where the left half ends, row by row of [rows]. */
private fun tooth(row: Int): Float { val r = row % 8; return (if (r < 4) r else 8 - r) - 2f }

/**
 * Color, Tear, marked: it sways the way it goes, then comes apart along the zig-zag into two halves that drift a few
 * pixels apart and drop a little, faded like an old thermal print. [light]: the palette's paper, for the fading.
 */
internal fun DrawScope.drawTornMark(pic: ImageBitmap, m: Float, light: Color, dim: Float) {
    val sway = 0.45f
    if (m < sway) { drawTorn(pic, m / sway * TORN_AT * 0.999f); return }
    val q = settle((m - sway) / (1f - sway)); val u = size.width / 128f
    val rows = 112; val rh = size.height / rows
    val gap = (4f * q).roundToInt() * u; val drop = (2f * q).roundToInt() * u
    fun edge(row: Int) = size.width / 2f + (tooth(row) * u).roundToInt().toFloat()
    val left = Path().apply { moveTo(0f, 0f); for (r in 0 until rows) { lineTo(edge(r), r * rh); lineTo(edge(r), (r + 1) * rh) }; lineTo(0f, size.height); close() }
    val right = Path().apply { moveTo(size.width, 0f); for (r in 0 until rows) { lineTo(edge(r), r * rh); lineTo(edge(r), (r + 1) * rh) }; lineTo(size.width, size.height); close() }
    val whole = IntSize(size.width.roundToInt(), size.height.roundToInt())
    // A thermal print fades toward its paper, and it's dimmed as deleted photos are; only the halves, not the gap.
    for ((half, at) in listOf(left to Offset(-gap, 0f), right to Offset(gap, drop))) translate(at.x, at.y) { clipPath(half) {
        drawImage(pic, IntOffset.Zero, IntSize(pic.width, pic.height), IntOffset.Zero, whole, filterQuality = androidx.compose.ui.graphics.FilterQuality.None)
        drawRect(light.copy(alpha = 0.28f * q)); drawRect(Color.Black.copy(alpha = dim)) } }
}

/**
 * Player, Crumble, marked: 4 × 4 pieces of the photo come loose, bottom row first, drop a little and float inside the
 * block, small and slowly turning. [spot]: where the photo sits in the block; [clock] 0..1 goes round every few seconds.
 */
internal fun DrawScope.drawLooseCubes(pic: ImageBitmap, m: Float, spot: androidx.compose.ui.geometry.Rect, clock: Float, seed: Int) {
    val n = 4; val cw = spot.width / n; val ch = spot.height / n; val tw = pic.width / n; val th = pic.height / n
    for (k in 0 until n * n) { val x = k % n; val y = k / n
        val q = ((m - looseAt(k)) / 0.45f).coerceIn(0f, 1f)
        val home = Offset(spot.left + x * cw, spot.top + y * ch)
        // Where it floats: spread inside the block, never outside it.
        // A real hash: java.util.Random's first numbers for seeds next to each other lie on a line.
        fun h(n: Int) = (mix(seed * 64L + k * 4L + n) ushr 40).toFloat() / (1L shl 24)
        val there = Offset(spot.left + spot.width * (0.1f + 0.68f * h(0)), spot.top + spot.height * (0.1f + 0.66f * h(1)))
        val phase = h(2) * 6.283f; val a = clock * 6.283f + phase
        val bob = Offset(cos(a) * cw * 0.06f, sin(a * 2f) * ch * 0.08f) * q
        val fall = sin(q * PI.toFloat()) * ch * 0.4f
        val e = settle(q); val s = 1f - 0.38f * e
        val at = home + (there - home) * e + bob + Offset(0f, fall) + Offset(cw * (1f - s) / 2f, ch * (1f - s) / 2f) * (1f - e)
        val shake = if (q == 0f && m > looseAt(k) - 0.08f && m > 0f) (if ((m * 90).toInt() % 2 == 0) 1f else -1f) * cw * 0.05f else 0f
        drawGlassBit(pic, x * tw, y * th, tw, th, at + Offset(shake, 0f), cw * s, ch * s, 1f, (phase - 3f) * 0.3f * e + sin(a) * 0.35f * q)
    }
}
/** SplitMix64's finish: every bit of [z] stirs every bit of the result. */
private fun mix(z0: Long): Long { var z = z0 + -7046029254386353131L; z = (z xor (z ushr 30)) * -4658895280553007687L; z = (z xor (z ushr 27)) * -7723592293110705685L; return z xor (z ushr 31) }
/** When piece [k] of the 4 × 4 comes loose: the bottom row first. */
private fun looseAt(k: Int): Float { val x = k % 4; val y = k / 4; return 0.02f + 0.36f * (3 - y) / 3f + 0.08f * ((x * 37 + y * 11) % 5) / 5f }

/** Dimmed as a deleted photo is, as far into its mark as it is. */
internal fun DrawScope.markDim(m: Float) { if (m > 0f) drawRect(Color.Black.copy(alpha = DELETED_DIM * m)) }

