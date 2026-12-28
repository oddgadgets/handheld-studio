package dev.oddgadgets.handheldstudio

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.nativeCanvas
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 3DS, Pop out (owner's idea): the first shot is thrown to the middle, the others one by one out round it and off into the
 * distance, tumbling, and back: they burst through it at you, one right after the other. They hang there a moment, lined up, so you see the picture, and snap shut on elastic.
 * About two seconds, with its weight in the two blows: time stands still for an instant at each ([clock]). Nothing follows a planned path: a blow throws a photo out, its own elastic brings it back
 * ([out]). They come straight at you and shut straight back (owner: "aim at the camera instead of top right, bottom left"):
 * the stack never leans (unless you turn on Swing: then it goes over from top to bottom, [lean]), and none of them turns once it's through ("we're aligning a picture").
 * All of it in one space: x and y in print widths from the middle, z away from you, the eye [EYE] in front.
 */
internal object Pop {
    const val EYE = 3f
    /** Off the page; the first is down in the middle at [LAND]. */
    const val RISE = 90f
    const val LAND = 290f
    /** How far off the others get, and the last bit of their way back. */
    const val FAR = 3.7f
    const val CHARGE = 160f
    private const val FIRST = 620f
    /** From the last blow until they're all back in, and what's left to ring out. */
    const val FLIGHT = 660f
    const val RING = 380f
    const val LIFT = -0.45f
    /** Shot [i] of [n] comes through; the first is what it goes through. */
    fun hit(i: Int, n: Int) = FIRST + (i - 1).coerceAtLeast(0) * minOf(90f, 270f / (n - 2).coerceAtLeast(1))
    /** Shot [i] is back in. They shut from the back to the front, the nearest one last. */
    fun back(i: Int, n: Int) = meet(n) - 80f * (1f - i / (n - 1f))
    /** The last one is in; after this they only bounce a little. */
    fun meet(n: Int) = hit(n - 1, n) + FLIGHT
    fun ms(n: Int) = meet(n) + RING
    /** At the first blow and when it slams shut everything holds still this long, so it hits: all other times here leave it out. */
    private const val STOP = 75f
    private const val SLAM = 55f
    /** The animation's own time, [real] ms after it began; [real] is the way back, and [lasts] how long it really takes. */
    fun clock(real: Float, n: Int): Float { val a = hit(1, n); val b = meet(n)
        return if (real < a) real else if (real < a + STOP) a + 0.01f else if (real - STOP < b) maxOf(real - STOP, a + 0.01f) else if (real - STOP < b + SLAM) b + 0.01f else maxOf(real - STOP - SLAM, b + 0.01f) }
    fun real(t: Float, n: Int) = t + (if (t > hit(1, n)) STOP else 0f) + (if (t > meet(n)) SLAM else 0f)
    fun lasts(n: Int) = ms(n) + STOP + SLAM
    fun scale(z: Float) = EYE / (EYE + z)

    /** A print: where its middle is, and how far it's turned about the level ([rx]) and the upright ([ry]). */
    class At(val x: Float, val y: Float, val z: Float, val rx: Float, val ry: Float)
    private fun mix(a: Float, b: Float, f: Float) = a + (b - a) * f
    private fun smooth(f: Float) = f.coerceIn(0f, 1f).let { it * it * (3f - 2f * it) }
    /** A weight on a spring, [t] ms after it's let go [from] its rest at [speed] (a second): [w] how stiff, [z] how soon it's still. */
    fun spring(t: Float, from: Float, speed: Float, w: Float, z: Float): Float {
        if (t < 0f) return from
        val s = t / 1000f; val wd = w * sqrt(1f - z * z)
        return exp(-z * w * s) * (from * cos(wd * s) + (speed + z * w * from) / wd * sin(wd * s))
    }

    /** When shot [i] leaves its tile: one after the other. */
    private fun from(i: Int) = RISE * 0.4f + 35f * (i - 1).coerceIn(0, 4)
    /** How far shot [i] is on its way: the first to the middle, where it gets at full speed, the others there and back. */
    fun gone(i: Int, n: Int, t: Float) = if (i == 0) ((t - RISE * 0.4f) / (LAND - RISE * 0.4f)).coerceIn(0f, 1f).let { it * it * (2f - it) } else ((t - from(i)) / (hit(i, n) - from(i))).coerceIn(0f, 1f)
    /** Which way shot [i] swings out on its way: left and right in turn, each at its own height. */
    private fun out(i: Int) = Offset(if (i % 2 == 1) 2.9f else -2.9f, -2.1f + 1.1f * ((i - 1) / 2 % 3))
    /**
     * Shot [i] of [n], [t] ms in, until it's through. The first goes straight to the middle. The others are thrown: away
     * from you slower and slower, and back faster and faster, flipping over once at the far end, in a bow round the first one.
     * [hx], [hy]: where it leaves from. [seat]: where in the finished picture it goes (0, 0 but for a panorama), in print widths.
     */
    fun at(i: Int, n: Int, t: Float, hx: Float, hy: Float, seat: Offset = Offset.Zero): At {
        val f = gone(i, n, t); val l = 1f - f
        if (i == 0) { val up = smooth(t / RISE); val left = l * (EYE + LIFT * up) / EYE; val tip = 0.3f * up * l; return At(hx * left + seat.x * f, hy * left + seat.y * f, LIFT * up * l, tip * sin(0.7f), tip * cos(0.7f)) }
        val o = out(i); val a = l * l * l; val b = 3f * f * l * l; val z = FAR * 4f * f * l; val k = (EYE + z) / EYE; val way = if (i % 2 == 1) 1f else -1f
        val e = 1f - a - 3f * f * l * l
        return At((hx * a + o.x * b + seat.x * e) * k, (hy * a + o.y * b + seat.y * e) * k, z, 0.7f * sin(PI.toFloat() * f) * way, 2f * PI.toFloat() * smooth(smooth(f)) * way)
    }
    /** How far out the throw takes it. */
    fun depth(i: Int, n: Int) = DEEP * i / (n - 1)
    private const val DEEP = 1.65f
    /** The edges of a photo, this much later than its middle: it bends with every blow. */
    private const val BEND = 50f
    fun bend(r2: Float) = BEND * r2
    /**
     * How far shot [i] stands out towards you ([t] as in [at]): out in a blink, a moment there, and back faster and faster
     * until it slaps down on the rest and bounces, twice. The first is what they land on: it only gives.
     */
    fun out(i: Int, n: Int, t: Float): Float {
        if (i == 0) { var p = spring(t - LAND, 0f, -2.2f, 26f, 0.4f); for (k in 1 until n) p += spring(t - hit(k, n), 0f, 4f * minOf(1f, 2f / n), 30f, 0.35f); return p * still(n, t) }
        val d = depth(i, n); val e = t - hit(i, n); val long = back(i, n) - hit(i, n); val pi = PI.toFloat(); val after = e - long
        return if (e <= 0f) 0f else if (after < 0f) { val u = e / long; if (u < OPEN) d * (1f - (1f - u / OPEN).pow(3)) else d * (1f - ((u - OPEN) / (1f - OPEN)).pow(2.1f)) } else if (after < HOP) 0.13f * d * sin(pi * after / HOP) else if (after < HOP * 1.6f) 0.035f * d * sin(pi * (after - HOP) / (HOP * 0.6f)) else 0f
    }
    const val HOP = 130f
    /** The part of it that goes on flying out. */
    private const val OPEN = 0.22f
    /** The last little bit of ringing is taken out, so it ends exactly on the picture. */
    private fun still(n: Int, t: Float) = 1f - smooth((t - ms(n) + 160f) / 150f)
    /** With Swing on: how far the blow tips the stack over, from the top through level to the bottom; [reach]: 0 = the first, 1 = the nearest, which trails a little. */
    fun lean(t: Float, n: Int, reach: Float): Float { var a = 0f; for (k in 1 until n) a += spring(t - 45f * reach - hit(k, n), 0f, 3.4f / (n - 1), 8.6f, 0.2f); return a * still(n, t) }
    /** Nearer while they're out; and the whole of it gives a little under every one that slaps down. */
    fun zoom(n: Int, t: Float): Float { var z = 1f + 0.14f * out(n - 1, n, t) / DEEP - 0.07f * smooth((t - hit(1, n) + CHARGE) / CHARGE) * (if (t < hit(1, n)) 1f else exp(-(t - hit(1, n)) / 40f)); for (k in 1 until n) z += spring(t - back(k, n), 0f, -4.2f / (n - 1), 27f, 0.3f) * still(n, t); return z }
    /** The view is knocked by each blow, and once more as the last one shuts: in print widths, sideways and down. */
    fun shake(n: Int, t: Float): Offset { var x = 0f; var y = 0f; for (k in 1..n) { val at = if (k < n) hit(k, n) else meet(n); if (t > at) { val s = if (k == 1 || k == n) 1f else minOf(0.7f, 3f / n); x += spring(t - at, 0f, (if (k % 2 == 0) 1.7f else -1.7f) * s, 44f, 0.25f); y += spring(t - at, 0f, 3.2f * s, 38f, 0.25f) } }
        return Offset(x, y) * still(n, t) }
}

/**
 * The whole of Pop out, [real] ms in. [homes]: where the shots ([pics]) leave from; each ends [sizes] big in its [seats]
 * from [mid]. [light]: they're light of their own colour, which adds up; else each shows through the next, evenly once
 * it's down; [swings]: [CamViewModel.popSwing]. So the picture ([done]) comes together as they land. [edges]: each one's rim.
 */
internal fun DrawScope.drawPop(real: Float, pics: List<ImageBitmap>, homes: List<Offset>, seats: List<Offset>, sizes: List<Size>, light: Boolean, edges: List<Color>, done: ImageBitmap, middle: Offset, whole: Size, w: Float, swings: Boolean) {
    val n = pics.size; val t = Pop.clock(real, n); val mid = middle + Pop.shake(n, t) * (w * 0.8f); dim((t / 260f).coerceIn(0f, 1f) * (1f - ((t - Pop.meet(n)) / 300f).coerceIn(0f, 1f)))
    /** A point of the stack ([z] behind the page), [zoom] times as big, as you see it. */
    fun seen(x: Float, y: Float, z: Float, zoom: Float, ca: Float, sa: Float) = mid + Offset(x, y * ca + z * sa) * (w * zoom * Pop.EYE / (Pop.EYE - y * sa + z * ca).coerceAtLeast(0.25f))
    fun half(s: Size, rim: Float = 0f) = Size(s.width / w / 2f + rim, s.height / w / 2f + rim)
    /**
     * Shot [i] ([f] of the way to it from the one before) as it is at [at]: a net of [NET] by [NET] places over it, each as
     * far out as the blow has got there. [rim]: wider than the picture.
     */
    fun net(i: Int, f: Float, at: Float, c: Offset, half: Size): FloatArray {
        val zoom = Pop.zoom(n, at); val lean = if (swings) Pop.lean(at, n, (i - 1 + f).coerceAtLeast(0f) / (n - 1)) else 0f; val ca = cos(lean); val sa = sin(lean); val before = (i - 1).coerceAtLeast(0)
        // How far out it is, from the middle to a corner; in between is in between.
        val far = FloatArray(RINGS + 1) { k -> val e = at - Pop.bend(k / RINGS.toFloat()); val o = Pop.out(i, n, e); if (f >= 1f) o else Pop.out(before, n, e).let { it + (o - it) * f } }
        val p = FloatArray((NET + 1) * (NET + 1) * 2); var o = 0
        for (row in 0..NET) for (col in 0..NET) { val u = col * 2f / NET - 1f; val q = row * 2f / NET - 1f; val r = (u * u + q * q) / 2f * RINGS; val k = r.toInt().coerceAtMost(RINGS - 1); val z = far[k] + (far[k + 1] - far[k]) * (r - k)
            val x = u * half.width; val y = q * half.height; val s = seen(c.x + x, c.y + y, -z, zoom, ca, sa); p[o++] = s.x; p[o++] = s.y }
        return p }
    /** Round the edge of a net. */
    fun path(p: FloatArray) = Path().apply { fun go(row: Int, col: Int) { val k = (row * (NET + 1) + col) * 2; if (isEmpty) moveTo(p[k], p[k + 1]) else lineTo(p[k], p[k + 1]) }
        for (k in 0..NET) go(0, k); for (k in 1..NET) go(k, NET); for (k in NET - 1 downTo 0) go(NET, k); for (k in NET - 1 downTo 1) go(k, 0); close() }
    val brush = android.graphics.Paint().apply { isFilterBitmap = true; isAntiAlias = true }
    fun sheet(pic: ImageBitmap, p: FloatArray, alpha: Float, add: Boolean = light) { if (alpha <= 0.004f) return
        brush.alpha = (alpha * 255).toInt().coerceIn(0, 255); brush.blendMode = if (add) android.graphics.BlendMode.SCREEN else null
        drawContext.canvas.nativeCanvas.drawBitmapMesh(pic.asAndroidBitmap(), NET, NET, p, 0, null, 0, brush) }
    // Still on their way, the furthest first.
    val flying = pics.indices.filter { t < if (it == 0) Pop.LAND else Pop.hit(it, n) }
    val at = flying.associateWith { i -> val h = (homes[i] - mid) / w; Pop.at(i, n, t, h.x, h.y, seats[i] / w) }
    fun fly(only: (Float) -> Boolean) { for (k in flying.sortedByDescending { at.getValue(it).z }) if (only(at.getValue(k).z)) print(pics[k], at.getValue(k), mid, w, 1f + (sizes[k].width / w - 1f) * Pop.gone(k, n, t)) }
    if (t < Pop.LAND) { fly { true }; return }
    fly { it >= 0f }
    // Each time one comes through: light bursts out from behind it.
    for (i in 1 until n) if (t >= Pop.hit(i, n)) drawPopLight(t - Pop.hit(i, n), mid, whole.height, if (i == 1) 1.5f else 0.6f)
    drawPopShut(t - Pop.meet(n), mid, whole)
    drawPopRing(t - Pop.hit(1, n), mid, whole.height * 1.9f, 14.dp.toPx()); drawPopRing(t - Pop.meet(n), mid, whole.height * 1.5f, 10.dp.toPx())
    // The first one, on the print it all comes together on.
    val outs = FloatArray(n) { Pop.out(it, n, t) }; val wide = whole.width > sizes[0].width * 1.02f || whole.height > sizes[0].height * 1.02f; val paper = if (wide) ((t - Pop.hit(1, n)) / 60f).coerceIn(0f, 1f) else 1f
    val whole4 = net(0, 1f, t, Offset.Zero, half(whole))
    if (paper < 1f) drawPath(path(net(0, 1f, t, seats[0] / w, half(sizes[0], 0.045f))), Color.White.copy(alpha = 1f - paper))
    drawPath(path(net(0, 1f, t, Offset.Zero, half(whole, 0.045f))), Color.White.copy(alpha = paper)); drawPath(path(whole4), Color.Black.copy(alpha = paper))
    val pulled = (1 until n).maxOf { abs(outs[it]) / Pop.depth(it, n) }.let { (it * 1.6f).coerceIn(0f, 1f) }
    // They're out: now the picture shows through.
    val mixing = ((t - Pop.hit(n - 1, n) - 60f) / 180f).coerceIn(0f, 1f).let { it * it * (3f - 2f * it) } * pulled; val trail = (12 / n).coerceIn(0, 3)
    // How fast it goes, and so how much it smears.
    val rush = ((abs(outs[n - 1] - Pop.out(n - 1, n, t - 16f)) * 1.1f) / 0.09f - 0.3f).coerceIn(0f, 1f)
    for (i in 0 until n) { if (i > 0 && t < Pop.hit(i, n)) continue
        val c = seats[i] / w; val fresh = if (i == 0) 1f else ((t - Pop.hit(i, n)) / 40f).coerceIn(0f, 1f); val shown = minOf(1f, pulled * 2.5f) * fresh; val h = half(sizes[i])
        // What it drags along behind it, back to the one it passed.
        if (i > 0 && shown > 0.02f) for (g in 1..trail) { val q = net(i, g / (trail + 1f), t, c, h); val see = shown * (1f - 0.85f * mixing) * g / trail
            sheet(pics[i], q, 0.34f * see); drawPath(path(q), edges[i].copy(alpha = 0.35f * see), style = Stroke(1.dp.toPx())) }
        // Where it was a moment ago.
        if (i > 0 && rush > 0.03f) for (g in 3 downTo 1) if (t - g * 13f > Pop.hit(i, n)) { val q = net(i, 1f, t - g * 13f, c, h); sheet(pics[i], q, 0.3f * rush * shown * (1f - g / 4f)); drawPath(path(q), edges[i].copy(alpha = 0.45f * rush * shown * (1f - g / 4f)), style = Stroke(4.dp.toPx())) }
        val down = if (light || seats[i] != Offset.Zero) 1f else 1f / (i + 1); val q = net(i, 1f, t, c, h)
        sheet(pics[i], q, down + ((if (i == 0) 1f else (if (light) 0.94f else 0.74f) * (1f - 0.42f * mixing)) - down) * pulled)
        if (i == 0) sheet(done, whole4, 0.8f * mixing, add = false)
        if (i > 0 || t >= Pop.hit(1, n)) { val rim = path(net(i, 1f, t, c, half(sizes[i], 0.012f))); drawPath(rim, edges[i].copy(alpha = 0.35f * shown), style = Stroke(6.dp.toPx())); drawPath(rim, androidx.compose.ui.graphics.lerp(edges[i], Color.White, 0.5f).copy(alpha = shown * (1f - 0.4f * mixing)), style = Stroke(1.6.dp.toPx())) }
    }
    // White-hot where they come through; and once they're in, the finished picture.
    var hot = 0f; for (i in 1 until n) if (t >= Pop.hit(i, n)) hot = maxOf(hot, (if (i == 1) 0.95f else 0.7f) * exp(-(t - Pop.hit(i, n)) / 45f))
    if (t >= Pop.meet(n)) hot = maxOf(hot, 0.85f * exp(-(t - Pop.meet(n)) / 60f))
    if (hot > 0.01f) drawPath(path(whole4), Color.White.copy(alpha = hot))
    val made = ((t - Pop.meet(n) - 60f) / 160f).coerceIn(0f, 1f); if (made > 0f) sheet(done, whole4, made, add = false)
    fly { it < 0f }
}

/** They're in, [e] ms ago: a soft light out from behind the picture ([whole]). */
private fun DrawScope.drawPopShut(e: Float, mid: Offset, whole: Size) {
    val f = e / 300f; if (f !in 0f..1f) return
    val r = maxOf(whole.width, whole.height) * (0.62f + 0.6f * (1f - (1f - f) * (1f - f))); val see = (1f - f) * minOf(1f, f * 6f)
    drawCircle(Brush.radialGradient(0f to Color.White.copy(alpha = 0.55f * see), 0.5f to tones()[1].copy(alpha = 0.5f * see), 1f to Color.Transparent, center = mid, radius = r), r, mid)
}
/** Light bursts out from behind the picture as one comes through. */
private fun DrawScope.drawPopLight(e: Float, mid: Offset, w: Float, power: Float) {
    val f = (e / 280f).coerceIn(0f, 1f); if (f >= 1f) return
    val open = 1f - (1f - f) * (1f - f) * (1f - f); val glow = w * (0.5f + 0.9f * open) * (0.6f + 0.4f * power); val see = minOf(1f, power) * (1f - f) * (1f - f)
    drawCircle(Brush.radialGradient(0f to Color.White.copy(alpha = see), 0.45f to Color.White.copy(alpha = 0.8f * see), 0.7f to tones()[1].copy(alpha = 0.5f * see), 1f to Color.Transparent, center = mid, radius = glow), glow, mid)
}

/** The blow itself, running out from behind the picture. */
private fun DrawScope.drawPopRing(e: Float, mid: Offset, far: Float, thick: Float) { val f = e / 340f; if (f !in 0f..1f) return; val g = 1f - (1f - f) * (1f - f) * (1f - f)
    drawCircle(Color.White.copy(alpha = 0.8f * (1f - f)), far * (0.3f + 0.7f * g), mid, style = Stroke(1f + thick * (1f - g))) }

/** How finely a photo bends: this many pieces across, and this many steps from its middle to a corner. */
private const val NET = 8
private const val RINGS = 6
/** The page's colour and a lighter one. */
private fun tones() = CtrLook.fxShades[2].let { listOf(it, androidx.compose.ui.graphics.lerp(it, Color.White, 0.45f)) }
/** The page goes dim behind them, so they stand out from it. */
private fun DrawScope.dim(f: Float) { if (f > 0.01f) drawRect(Color(0xFF10151C).copy(alpha = 0.8f * f)) }

/**
 * A photo print as a thick card, [big] print widths wide, seen as it's turned: its picture, its plain back, or its white
 * edges.
 */
private fun DrawScope.print(pic: ImageBitmap, a: Pop.At, mid: Offset, w: Float, big: Float) {
    val h = pic.height / pic.width.toFloat(); val hx = 0.5f * big; val hy = h * hx; val hz = 0.03f; val b = 0.045f
    val cx = cos(a.rx); val sx = sin(a.rx); val cy = cos(a.ry); val sy = sin(a.ry)
    fun flat(x: Float, y: Float, z: Float): Offset { val x1 = x * cy + z * sy; val z1 = -x * sy + z * cy; val y2 = y * cx - z1 * sx; val z2 = y * sx + z1 * cx
        val k = Pop.EYE / (Pop.EYE + a.z + z2).coerceAtLeast(0.25f); return mid + Offset(a.x + x1, a.y + y2) * (w * k) }
    val ox = hx + b; val oy = hy + b
    val p = Array(8) { i -> flat(if (i and 1 == 0) -ox else ox, if (i and 2 == 0) -oy else oy, if (i and 4 == 0) -hz else hz) }
    fun face(i: Int, j: Int, k: Int, l: Int, c: Color): Boolean {
        val u = p[j] - p[i]; val v = p[l] - p[i]; if (u.x * v.y - u.y * v.x <= 0f) return false
        drawPath(Path().apply { moveTo(p[i].x, p[i].y); lineTo(p[j].x, p[j].y); lineTo(p[k].x, p[k].y); lineTo(p[l].x, p[l].y); close() }, c); return true
    }
    face(0, 4, 5, 1, Color(0xFFF7F9FB)); face(2, 3, 7, 6, Color(0xFFA7B0BA)); face(0, 2, 6, 4, Color(0xFFCBD2DA)); face(1, 5, 7, 3, Color(0xFFBAC2CB))
    if (face(5, 4, 6, 7, Color(0xFFDDE3E9))) return
    // Turned away it catches less light.
    val lit = 0.8f + 0.2f * abs(cx * cy)
    if (!face(0, 1, 3, 2, Color(lit, lit, lit))) return
    val q = arrayOf(flat(-hx, -hy, -hz), flat(hx, -hy, -hz), flat(hx, hy, -hz), flat(-hx, hy, -hz)); val pw = pic.width.toFloat(); val ph = pic.height.toFloat()
    val m = android.graphics.Matrix()
    if (!m.setPolyToPoly(floatArrayOf(0f, 0f, pw, 0f, pw, ph, 0f, ph), 0, floatArrayOf(q[0].x, q[0].y, q[1].x, q[1].y, q[2].x, q[2].y, q[3].x, q[3].y), 0, 4)) return
    drawContext.canvas.nativeCanvas.let { nc -> nc.save(); nc.concat(m); nc.drawBitmap(pic.asAndroidBitmap(), 0f, 0f, android.graphics.Paint().apply { isFilterBitmap = true }); nc.restore() }
}
