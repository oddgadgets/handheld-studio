package dev.oddgadgets.handheldstudio

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope

/**
 * What plugging the reader in looks like. Stored by ordinal, so new ones go at the end; [shown] is the order in
 * Settings. Sparkles took the place of the old light beam.
 */
enum class PlugLook(val label: String) {
    SPARKLES("Sparkles"), BUMP("Bump"), OFF("Off"), RING("Ring"), BLINK("Blink"),
    CIRCUIT("Circuit"), PLUG("Plug"), BUBBLE("Bubble");
    /** Drawn over the screen (GB mode only); Bump and Off only move the card (or not). */
    val overlay get() = this != BUMP && this != OFF
    companion object { val shown = listOf(BLINK, SPARKLES, CIRCUIT, PLUG, RING, BUBBLE, BUMP, OFF) }
}

private const val SPARKLE_MS = 1300f
private const val RING_MS = 800f
private const val BLINK_MS = 520f
/** When the two ends of Circuit meet, when Plug slams in, when Bubble's plug clicks: sound and buzz go with it. */
internal const val CIRCUIT_MEETS = 520f
internal const val PLUG_SLAMS = 330f
internal const val BUBBLE_CLICKS = 560f

/**
 * The plug-in effect over the screen (GB mode), from the bottom edge where the cable goes in, in whole grid cells in
 * the palette's colours. Sparkles: little stars rising from the port and twinkling. Ring: rings of blocks bursting out
 * of the port. Blink: the screen powers on, a bright line opening to the whole screen and fading. Circuit: current runs
 * from the port round both edges and meets at the top ([circuit]). Plug: a cartoon plug slams into its socket ([plugIn]).
 * Bubble: a message bubble bounces up in which plug and socket click together ([bubble]). Pulled out, each ends
 * its own way: sparks spat out of the port that fall and bounce ([sparksOut]), the ring breaking and dropping
 * ([ringOut]), the screen switching off.
 */
@Composable
fun PlugLight(vm: CamViewModel) {
    val inN = vm.plugCount; val outN = vm.unplugCount
    val n = inN + outN
    var seenIn by remember { mutableIntStateOf(inN) }
    var seenOut by remember { mutableIntStateOf(outN) }
    var t by remember { mutableFloatStateOf(-1f) }
    var look by remember { androidx.compose.runtime.mutableStateOf(PlugLook.SPARKLES) }
    // Pulled out: each look's ending.
    var out by remember { androidx.compose.runtime.mutableStateOf(false) }
    LaunchedEffect(inN, outN) {
        if (inN == seenIn && outN == seenOut) return@LaunchedEffect
        t = -1f // pulled out while it was still playing: the ending never shows the old time
        out = outN != seenOut
        seenIn = inN; seenOut = outN
        if (!vm.gbMode || !vm.plugLook.overlay) return@LaunchedEffect
        look = vm.plugLook
        if (out) vm.sfx(Sfx.CLOSE) else vm.plugChime(look)
        val dur = when (look) { PlugLook.RING -> RING_MS; PlugLook.BLINK -> BLINK_MS; PlugLook.CIRCUIT -> 1000f; PlugLook.PLUG -> 1150f; PlugLook.BUBBLE -> 1500f; else -> SPARKLE_MS }
        val start = withFrameNanos { it }
        while (true) {
            val now = withFrameNanos { it }
            val e = (now - start) / 1_000_000f
            if (e > dur) break
            t = e
        }
        t = -1f
    }
    if (t < 0f) return
    val cell = (LocalScreenGrid.current?.cellPx ?: 4).toFloat()
    val shades = vm.fxShades()
    val rnd = remember(n) { java.util.Random(n * 31L + 7) }
    val sparks = remember(n) { List(22) { floatArrayOf(rnd.nextFloat() * 2f - 1f, 0.45f + rnd.nextFloat() * 0.55f, rnd.nextFloat() * 450f, rnd.nextFloat()) } }
    Box(Modifier.fillMaxSize().drawBehind {
        fun snap(v: Float) = fxSnap(v, cell)
        val cx = size.width / 2f
        val bottom = size.height
        when (look) { PlugLook.CIRCUIT -> { circuit(t, cell, shades, out); return@drawBehind }
            PlugLook.PLUG -> { if (out) plugOut(t, cell, shades) else plugIn(t, cell, shades); return@drawBehind }
            PlugLook.BUBBLE -> { bubble(t, cell, shades, out); return@drawBehind }
            else -> {} }
        if (out && look == PlugLook.RING) { ringOut(t, cell, shades); return@drawBehind }
        if (out && look != PlugLook.BLINK) { sparksOut(t, cell, shades, sparks); return@drawBehind }
        when (look) {
            PlugLook.RING -> for (r in 0 until 3) {
                // Rings of blocks out of the port, one after another, thinning out as they go.
                val f = ((t - r * 140f) / (RING_MS - 280f)).coerceIn(0f, 1f)
                if (f <= 0f || f >= 1f) continue
                val radius = (1f - (1f - f) * (1f - f)) * size.width * 0.75f
                val c = (if (r == 1) shades[1] else shades[2]).copy(alpha = 1f - f)
                if (FxLook.soft) { drawCircle(c, radius, Offset(cx, bottom), style = androidx.compose.ui.graphics.drawscope.Stroke(cell * 2)); continue }
                // The Player look: an arc of glass cubes bursting out of the port, turning as they go.
                if (FxLook.glass) {
                    val cube = size.width * 0.045f; val n = (radius * Math.PI / (cube * 1.6f)).toInt().coerceIn(6, 28)
                    for (k in 0..n) { val a = Math.PI * k / n
                        drawGlassCube(null, 0, 0, 0, 0, Offset(cx + (radius * kotlin.math.cos(a)).toFloat(), bottom - (radius * kotlin.math.sin(a)).toFloat()),
                            cube, cube, 0.3f + f * 2f, (a.toFloat() - 1.57f) * 0.8f + f * 1.5f, 1f - f, glass = 0.8f) }
                    continue
                }
                val steps = (radius * Math.PI / (cell * 2.5f)).toInt().coerceAtLeast(6)
                for (k in 0..steps) {
                    val a = Math.PI * k / steps
                    val x = snap(cx + (radius * kotlin.math.cos(a)).toFloat())
                    val y = snap(bottom - (radius * kotlin.math.sin(a)).toFloat())
                    drawRect(c, Offset(x, y), Size(cell * 2, cell * 2))
                }
            }
            PlugLook.BLINK -> if (out) {
                // Pulled out: the screen switches off as a screen does, not a fade backwards: a flash, the picture
                // squeezed to a bright line across the middle, the line drawn in to a dot, the dot gone.
                val e = t; val mid = Offset(cx, size.height / 2f)
                val squeeze = (e / 180f).coerceIn(0f, 1f); val shrink = ((e - 180f) / 200f).coerceIn(0f, 1f); val gone = ((e - 380f) / 140f).coerceIn(0f, 1f)
                val h = maxOf(cell, size.height * (1f - squeeze) * (1f - squeeze))
                val w = maxOf(cell * 2, size.width * (1f - shrink * shrink))
                val a = (if (squeeze < 1f) 0.55f + 0.4f * squeeze else 0.95f) * (1f - gone)
                if (FxLook.soft) { drawRoundRect(shades[0].copy(alpha = a), Offset(mid.x - w / 2f, mid.y - h / 2f), Size(w, h), androidx.compose.ui.geometry.CornerRadius(h / 2f)); return@drawBehind }
                drawRect(shades[0].copy(alpha = a), Offset(snap(mid.x - w / 2f), snap(mid.y - h / 2f)), Size(snap(w).coerceAtLeast(cell), snap(h).coerceAtLeast(cell)))
                if (squeeze >= 1f && gone < 1f) drawRect(shades[1].copy(alpha = 1f - gone), Offset(snap(mid.x - w / 2f), snap(mid.y) - cell), Size(snap(w).coerceAtLeast(cell), cell * 2))
            } else {
                // Power-on: a line across the middle opens to the whole screen, then fades.
                val open = (t / 140f).coerceIn(0f, 1f)
                val fade = if (t < 140f) 0.85f else (0.85f * (1f - (t - 140f) / (BLINK_MS - 140f))).coerceAtLeast(0f)
                val h = snap(maxOf(cell, size.height * open * open))
                drawRect(shades[0].copy(alpha = fade), Offset(0f, snap(size.height / 2f - h / 2f)), Size(size.width, h))
                if (t < 140f) drawRect(shades[1].copy(alpha = 0.9f), Offset(0f, snap(size.height / 2f - cell)), Size(size.width, cell * 2))
            }
            else -> {
                val beamH = size.height * 0.8f
                // The port glowing, briefly.
                val glow = (1f - t / 500f).coerceIn(0f, 1f)
                if (glow > 0f) drawRect(shades[1].copy(alpha = glow), Offset(snap(cx - 8 * cell), bottom - 2 * cell), Size(16 * cell, 2 * cell))
                // Little stars rising from the port, spreading and twinkling.
                sparks.forEach { (sx, speed, delay, kind) ->
                    val lt = t - delay
                    if (lt < 0f) return@forEach
                    val up = (lt / SPARKLE_MS) * speed * 1.4f
                    if (up > 1f) return@forEach
                    val y = snap(bottom - up * beamH)
                    val x = snap(cx + sx * (8 * cell + size.width * 0.35f * up))
                    // The 3DS look: they swell and shrink instead of blinking.
                    if (FxLook.soft) { softStar(Offset(x, y), cell * (1.5f + 3f * kind) * (0.75f + 0.25f * kotlin.math.sin(lt / 70f + kind * 6f)), (if (kind > 0.5f) shades[2] else androidx.compose.ui.graphics.lerp(shades[2], shades[0], 0.5f)).copy(alpha = 1f - up * up)); return@forEach }
                    // The Player look: little glass cubes tumbling up out of the port.
                    if (FxLook.glass) { val sz = size.width * (0.025f + 0.03f * kind)
                        drawGlassCube(null, 0, 0, 0, 0, Offset(x, y), sz, sz, lt / 260f + kind * 6f, lt / 340f - kind * 4f, 1f - up * up, glass = 0.8f); return@forEach }
                    if (((lt / 110f).toInt() + (kind * 3).toInt()) % 3 == 0) return@forEach
                    val c = (if (kind > 0.5f) shades[2] else shades[1]).copy(alpha = 1f - up * up)
                    drawRect(c, Offset(x, y), Size(cell, cell))
                    if (kind > 0.3f) {
                        drawRect(c, Offset(x - cell, y), Size(cell, cell)); drawRect(c, Offset(x + cell, y), Size(cell, cell))
                        drawRect(c, Offset(x, y - cell), Size(cell, cell)); drawRect(c, Offset(x, y + cell), Size(cell, cell))
                    }
                }
            }
        }
    })
}

/** One piece of an ending: a pixel star or block, a glass cube (Player) or a soft bead (3DS). */
internal fun DrawScope.plugBit(at: Offset, cell: Float, c: Color, alpha: Float, spin: Float, star: Boolean, big: Float) {
    if (alpha <= 0f) return
    when {
        FxLook.glass -> { val sz = size.width * 0.045f * big; drawGlassCube(null, 0, 0, 0, 0, at, sz, sz, spin, spin * 0.8f, alpha, glass = 0.8f) }
        FxLook.soft -> if (star) softStar(at, cell * 4f * big, c.copy(alpha = alpha)) else drawCircle(c.copy(alpha = alpha), cell * 1.6f * big, at)
        else -> { val x = fxSnap(at.x, cell); val y = fxSnap(at.y, cell); val k = c.copy(alpha = alpha)
            val u = cell * 2
            if (!star) drawRect(k, Offset(x, y), Size(cell * 3, cell * 3))
            else { drawRect(k, Offset(x, y), Size(u, u)); if (big > 0.8f) for ((dx, dy) in listOf(-1 to 0, 1 to 0, 0 to -1, 0 to 1)) drawRect(k, Offset(x + dx * u, y + dy * u), Size(u, u)) } }
    }
}

/** Sparkles, pulled out: the plug spits sparks that fly up in an arc, fall, bounce once on the edge and go out. */
private fun DrawScope.sparksOut(t: Float, cell: Float, shades: List<Color>, sparks: List<FloatArray>) {
    val cx = size.width / 2f; val g = size.height * 2.2f
    // The contact flickers for a moment.
    if (t < 160f && (t / 32f).toInt() % 2 == 0) drawRect(shades[1], Offset(fxSnap(cx - 6 * cell, cell), size.height - 2 * cell), Size(12 * cell, 2 * cell))
    sparks.forEachIndexed { i, (sx, speed, delay, kind) ->
        val s = (t - delay * 0.25f) / 1000f
        if (s < 0f) return@forEachIndexed
        val v = kotlin.math.sqrt(2f * g * size.height * 0.3f * speed * speed); val lands = 2f * v / g
        val up = if (s < lands) v * s - g * s * s / 2f else { val b = s - lands; (v * 0.35f * b - g * b * b / 2f).coerceAtLeast(0f) }
        val x = cx + sx * size.width * 0.55f * minOf(s, lands + (s - lands) * 0.4f)
        val life = (t / SPARKLE_MS).coerceIn(0f, 1f)
        plugBit(Offset(x, size.height - cell * 2 - up), cell, if (kind > 0.5f) shades[2] else shades[1], 1f - life * life * life, s * 7f + i, star = true, big = 0.55f + 0.6f * kind)
    }
}

/** Ring, pulled out: it hangs there for a moment without power, shivering, then breaks from the top and its pieces drop. */
private fun DrawScope.ringOut(t: Float, cell: Float, shades: List<Color>) {
    val cx = size.width / 2f; val r = size.width * 0.42f * (0.6f + 0.4f * (t / 110f).coerceIn(0f, 1f)); val g = size.height * 2.4f
    val n = if (FxLook.glass) 14 else if (FxLook.soft) 30 else 34
    for (k in 0..n) {
        val a = (Math.PI * k / n).toFloat(); val side = kotlin.math.cos(a)
        val s = ((t - 150f - 160f * kotlin.math.abs(side) - 50f * ((k * 7) % 5) / 5f) / 1000f).coerceAtLeast(0f)
        val shiver = if (s == 0f && t > 90f) (if ((t / 24f).toInt() % 2 == 0) 1f else -1f) * cell * 0.5f else 0f
        val y = size.height - r * kotlin.math.sin(a) + g * s * s / 2f
        if (y > size.height + 4 * cell) continue
        plugBit(Offset(cx + r * side + side * size.width * 0.25f * s + shiver, y), cell, if (k % 3 == 0) shades[1] else shades[2],
            (t / 70f).coerceIn(0f, 1f), s * 9f * (if (side < 0) -1f else 1f), star = false, big = 1f)
    }
}

/**
 * Circuit: current runs from the port along the bottom, up both sides, and meets at the top, where the closed circuit
 * flashes. Pulled out: the circuit stands there flickering and goes dark from the port up. Stretches, not blocks: a
 * handful of boxes a frame.
 */
private fun DrawScope.circuit(t: Float, cell: Float, shades: List<Color>, out: Boolean) {
    val w = size.width; val h = size.height; val th = cell * 4; val half = w / 2f; val whole = half + h + half
    /** The stretch from [a] to [b] along both halves of the way round. */
    fun run(a: Float, b: Float, c: Color, thick: Float = th) {
        if (b <= a || c.alpha <= 0f) return
        fun leg(from: Float, len: Float, draw: (Float, Float) -> Unit) { val s = (a - from).coerceIn(0f, len); val e = (b - from).coerceIn(0f, len); if (e > s) draw(fxSnap(s, cell), fxSnap(e, cell)) }
        for (side in 0..1) { fun x(from: Float, len: Float) = if (side == 0) half + from else half - from - len
            leg(0f, half) { s, e -> drawRect(c, Offset(x(s, e - s), h - thick), Size(e - s, thick)) }
            leg(half, h) { s, e -> drawRect(c, Offset(if (side == 0) w - thick else 0f, h - e), Size(thick, e - s)) }
            leg(half + h, half) { s, e -> drawRect(c, Offset(if (side == 0) w - e else s, 0f), Size(e - s, thick)) } }
    }
    val glow = shades[1]; val line = shades[2]
    if (out) {
        // The contact is gone: a flicker, then dark from the port on, the last stretch at the top going out in bits.
        val flick = t < 200f && (t / 40f).toInt() % 2 == 1
        val dark = ((t - 200f) / 420f).coerceIn(0f, 1f); val from = dark * dark * whole
        if (flick) return
        run(from, whole, line); if (t < 200f) run(0f, whole, glow, cell)
        if (dark > 0f && dark < 1f) for (k in 0..3) { val p = from - (k * 2 + 1) * th * (2f + k); run(p.coerceAtLeast(0f), (p + th * 2).coerceAtLeast(0f), line.copy(alpha = 0.8f - k * 0.2f)) }
        return
    }
    val p = (t / CIRCUIT_MEETS).coerceIn(0f, 1f); val head = p * p * (3f - 2f * p) * whole
    val gone = ((t - CIRCUIT_MEETS - 120f) / 340f).coerceIn(0f, 1f)
    run(0f, head, line.copy(alpha = 1f - gone))
    if (p < 1f) { run(head - h * 0.3f, head, glow, th * 1.5f); run(head - th * 4, head, shades[3], th * 2) }
    else { // Closed: the whole way round lights up, and a spark where they met.
        val f = 1f - ((t - CIRCUIT_MEETS) / 320f).coerceIn(0f, 1f)
        run(0f, whole, glow.copy(alpha = f), fxSnap(th * (1f + 4f * f), cell).coerceAtLeast(cell))
        if (f > 0f) for (k in -4..4) { val a = k * 0.36f + 1.57f; val r = (1f - f * f) * w * 0.3f
            plugBit(Offset(half + kotlin.math.cos(a) * r, th * 2 + kotlin.math.sin(a) * r), cell, if (k % 2 == 0) line else glow, f, a + t / 200f, star = k % 2 == 0, big = 0.9f) }
    }
}

/** A plug and its socket from the side, in blocks: # edge, o body, + shine. The pins go up into the socket. */
private val PLUG_ART = listOf("..##..##..", "..##..##..", "..##..##..", "##########", "#+ooooooo#", "#+ooooooo#", ".#oooooo#.", "..#oooo#..", "...####...")
private val SOCKET_ART = listOf(".############.", "#++++++++++++#", "#oooooooooooo#", "#oooooooooooo#", "#oooooooooooo#", "##############")

/** Same letters next to each other as one box: row, from, until, letter. */
private fun boxesOf(art: List<String>): List<IntArray> = art.flatMapIndexed { y, row ->
    val l = ArrayList<IntArray>(); var x = 0
    while (x < row.length) { var e = x; while (e < row.length && row[e] == row[x]) e++; if (row[x] != '.') l += intArrayOf(y, x, e, row[x].code); x = e }
    l }
private val PLUG_BOXES = boxesOf(PLUG_ART); private val SOCKET_BOXES = boxesOf(SOCKET_ART)

/**
 * The socket above [at] and the plug [gap] blocks of [u] below it: 0 is all the way in. [flat] squashes both towards the
 * joint (under 1 flatter and wider), [pull] stretches the plug. The cable runs on to [cable].
 */
private fun DrawScope.plugPair(at: Offset, u: Float, gap: Float, cell: Float, shades: List<Color>, alpha: Float = 1f, flat: Float = 1f, pull: Float = 1f, cable: Float = size.height, socket: Float = 1f, plugX: Float = 0f) {
    val edge = shades.last().copy(alpha = alpha); val body = shades[2].copy(alpha = alpha); val shine = shades[1].copy(alpha = alpha)
    val wide = 1f + (1f - flat) * 0.7f; val smooth = FxLook.soft || FxLook.glass
    fun box(c: Color, l: Float, t: Float, r: Float, b: Float, round: Float) {
        if (r <= l || b <= t) return
        if (smooth) drawRoundRect(c, Offset(l, t), Size(r - l, b - t), androidx.compose.ui.geometry.CornerRadius(round))
        else { val x = fxSnap(l, cell); val y = fxSnap(t, cell); drawRect(c, Offset(x, y), Size(fxSnap(r, cell) - x, fxSnap(b, cell) - y)) }
    }
    fun art(boxes: List<IntArray>, cols: Int, cx: Float, top: Float, sx: Float, sy: Float) = boxes.forEach { (y, a, b, ch) ->
        box(when (ch) { '#'.code -> edge; '+'.code -> shine; else -> body }, cx + (a - cols / 2f) * u * sx, top + y * u * sy, cx + (b - cols / 2f) * u * sx, top + (y + 1) * u * sy, 0f) }
    val px = at.x + plugX; val sy = flat * pull; val sx = wide / kotlin.math.sqrt(pull); val top = at.y + gap * u
    if (top < size.height + 4 * u) {
        box(edge, px - u, top + 5.5f * u * sy, px + u, cable, u)
        if (smooth) {
            for (s in intArrayOf(-1, 1)) box(edge, px + (s * 2 - 1) * u * sx, top - 3 * u, px + (s * 2 + 1) * u * sx, top + u * sy, u * 0.6f)
            box(edge, px - 5 * u * sx, top, px + 5 * u * sx, top + 6 * u * sy, u * 2.2f)
            box(body, px - 4.3f * u * sx, top + 0.7f * u, px + 4.3f * u * sx, top + 6 * u * sy - 0.7f * u, u * 1.7f)
            box(shine, px - 3.4f * u * sx, top + 1.4f * u, px - 2.4f * u * sx, top + 4.2f * u * sy, u * 0.5f)
        } else art(PLUG_BOXES, 10, px, top - 3 * u * sy, sx, sy)
    }
    if (socket <= 0f) return
    val hi = 6 * u * flat * socket; val ws = wide * (0.6f + 0.4f * socket)
    if (smooth) {
        box(edge, at.x - 7 * u * ws, at.y - hi, at.x + 7 * u * ws, at.y, u * 1.8f)
        box(body, at.x - 6.3f * u * ws, at.y - hi + 0.7f * u, at.x + 6.3f * u * ws, at.y - 0.7f * u, u * 1.3f)
        box(shine, at.x - 5.2f * u * ws, at.y - hi + 1.3f * u, at.x + 5.2f * u * ws, at.y - hi + 2.1f * u, u * 0.4f)
    } else art(SOCKET_BOXES, 14, at.x, at.y - hi, ws, flat * socket)
}
private fun DrawScope.plugUnit(cell: Float, share: Float) = maxOf(cell, fxSnap(size.width * share, cell))

/** Up past its size and back: 0 at the start, over 1 on the way, 1 at the end. */
private fun pop(x: Float): Float { val p = x.coerceIn(0f, 1f) - 1f; return 1f + 2.7f * p * p * p + 1.7f * p * p }
/** Pieces thrown out from the joint. */
private fun DrawScope.plugStars(at: Offset, ms: Float, cell: Float, shades: List<Color>) {
    val f = ms / 380f; if (f <= 0f || f >= 1f) return
    for (k in 0 until 8) { val a = k * 0.785f + 0.39f; val r = size.width * (0.16f + 0.26f * (1f - (1f - f) * (1f - f)))
        plugBit(Offset(at.x + kotlin.math.cos(a) * r, at.y + kotlin.math.sin(a) * r * 0.75f), cell, if (k % 2 == 0) shades[1] else shades[2], 1f - f * f, a + f * 3f, star = true, big = if (k % 2 == 0) 1.1f else 0.7f) }
}

/** Plug: the socket pops up, the plug shoots in from below, both are squashed by the slam and spring back, and off they go. */
private fun DrawScope.plugIn(t: Float, cell: Float, shades: List<Color>) {
    val u = plugUnit(cell, 0.03f); val at = Offset(size.width / 2f, size.height * 0.6f)
    val since = t - PLUG_SLAMS
    val far = (size.height - at.y) / u + 4f
    val p = ((t - 40f) / (PLUG_SLAMS - 40f)).coerceIn(0f, 1f); val gap = far * (1f - p * p)
    val flat = if (since < 0f) 1f else 1f - 0.42f * kotlin.math.exp(-since / 110f) * kotlin.math.cos(since / 48f)
    // Off the screen as one, the way the cable came: a little jump first.
    val leave = ((since - 480f) / 300f).coerceIn(0f, 1f); val drop = (leave * leave * 1.5f - leave * 0.5f) * (size.height - at.y + 8 * u)
    val jolt = if (since in 0f..140f) -cell * 5 * (1f - since / 140f) else 0f
    val here = Offset(at.x, at.y + drop + jolt)
    plugPair(here, u, gap, cell, shades, flat = flat, pull = if (since < 0f) 1.18f else 1f, socket = pop(t / 200f))
    plugStars(at, since, cell, shades)
}

/** Plug, pulled out: a tug, a longer one, the plug lets go and falls away; the socket jumps and goes. */
private fun DrawScope.plugOut(t: Float, cell: Float, shades: List<Color>) {
    val u = plugUnit(cell, 0.03f); val at = Offset(size.width / 2f, size.height * 0.6f); val free = 430f
    val since = t - free
    if (since < 0f) {
        val tug = (kotlin.math.sin(((t - 140f) / 90f).coerceIn(0f, 1f) * Math.PI).toFloat() * 0.12f + ((t - 250f) / 180f).coerceIn(0f, 1f).let { it * it } * 0.42f)
        val shake = if (t > 250f && (t / 28f).toInt() % 2 == 0) cell else 0f
        plugPair(Offset(at.x + shake, at.y + tug * 3 * u), u, 0f, cell, shades, pull = 1f + tug, socket = pop(t / 150f))
        return
    }
    val s = since / 1000f; val gap = (size.height * (0.5f * s + 2.6f * s * s)) / u
    val rec = kotlin.math.exp(-since / 130f) * kotlin.math.cos(since / 45f)
    plugPair(Offset(at.x, at.y - rec * 1.5f * u), u, gap + 0.5f, cell, shades, flat = 1f + 0.2f * rec, socket = 1f - ((since - 380f) / 160f).coerceIn(0f, 1f), plugX = -s * size.width * 0.15f)
    plugStars(at, since, cell, shades)
}

/**
 * Bubble: a message bubble from the port bounces up, straight up and down as the 3DS does, and the plug inside it clicks
 * into its socket (pulled out: comes loose). Then it drops back.
 */
private fun DrawScope.bubble(t: Float, cell: Float, shades: List<Color>, out: Boolean) {
    val u = plugUnit(cell, 0.014f); val w = size.width * 0.44f; val h = 21f * u; val cx = size.width / 2f; val rest = size.height - h - 9 * u
    val up = when { t < 230f -> { val p = t / 230f; 1f - (1f - p) * (1f - p) }
        else -> { val b = t - 230f; 1f + kotlin.math.abs(kotlin.math.sin(b / 62f)) * 0.16f * kotlin.math.exp(-b / 120f) } }
    val leave = ((t - 1270f) / 200f).coerceIn(0f, 1f)
    val y = rest + (1f - up + leave * leave) * (size.height - rest)
    val paper = shades[0]; val edge = shades[2]; val r = u * 4
    fun tail(c: Color, o: Float) { if (FxLook.soft || FxLook.glass) drawPath(androidx.compose.ui.graphics.Path().apply { moveTo(cx - 4 * u + o, y + h - u); lineTo(cx + 4 * u - o, y + h - u); lineTo(cx, y + h + 4 * u - o * 1.6f); close() }, c)
        else for (k in 0..3) { val half = fxSnap((4 - k) * u - o, cell); if (half > 0f) drawRect(c, Offset(fxSnap(cx, cell) - half, fxSnap(y + h, cell) + fxSnap(k * u, cell) - (if (o > 0f) cell * 2 else 0f)), Size(half * 2, u)) } }
    fun box(c: Color, o: Float) { val l = cx - w / 2f + o; val tp = y + o; val sz = Size(w - 2 * o, h - 2 * o)
        if (FxLook.soft || FxLook.glass) drawRoundRect(c, Offset(l, tp), sz, androidx.compose.ui.geometry.CornerRadius(r - o))
        else { val x0 = fxSnap(l, cell); val y0 = fxSnap(tp, cell); val x1 = fxSnap(l + sz.width, cell); val y1 = fxSnap(tp + sz.height, cell); val c2 = cell * 2
            drawRect(c, Offset(x0 + c2, y0), Size(x1 - x0 - 2 * c2, y1 - y0)); drawRect(c, Offset(x0, y0 + c2), Size(x1 - x0, y1 - y0 - 2 * c2)) } }
    val line = if (FxLook.soft || FxLook.glass) u * 0.7f else cell * 2
    box(edge, 0f); tail(edge, 0f); box(paper, line); tail(paper, line)
    val c = ((t - BUBBLE_CLICKS + 110f) / 110f).coerceIn(0f, 1f); val b = t - BUBBLE_CLICKS
    val gap = if (out) 4f * (if (b < 0f) 0f else pop(b / 200f)) else 4f * (1f - c * c)
    val hop = if (b in 0f..160f) kotlin.math.sin(b / 160f * Math.PI).toFloat() * 1.2f * u else 0f
    plugPair(Offset(cx, y + 8.2f * u - hop + (if (out) gap * -0.2f * u else 0f)), u, gap, cell, shades, cable = y + h - line)
    if (b in 0f..260f) for (k in 0 until 6) { val a = k * 1.047f; val rr = u * (9f + 4f * b / 260f)
        plugBit(Offset(cx + kotlin.math.cos(a) * rr * 1.25f, y + 9f * u + kotlin.math.sin(a) * rr * 0.7f), cell, shades[1], 1f - b / 260f, a, star = true, big = 0.45f) }
}
