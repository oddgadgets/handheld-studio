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
import kotlin.math.sin

/**
 * 3DS, Pop out (owner's idea, after the logo films games opened with): the prints dive into the distance through soft
 * drops and shut into one there. From that far away they blast out at you: the shots stand in layers, one behind the
 * other, out past your eyes, seen from below, then from above, already mixing as you pass the middle, and they slam
 * together into the picture ([drawPopLayers]). All of it in one space: x and y in print widths from the middle, z away from you, the eye [EYE] in front.
 */
internal object Pop {
    const val EYE = 3f
    /** Off the page, away into the distance and in line, shut. */
    const val RISE = 200f
    const val FALL = 780f
    const val SHUT = 180f
    /** Shut: here the layers burst out. */
    const val JOINED = RISE + FALL + SHUT
    const val OUT = 200f
    const val HOLD = 1400f
    const val BACK = 210f
    const val MS = JOINED + OUT + HOLD + BACK
    /** How far they lift, how far away they meet, and how near the drops come. */
    const val LIFT = -0.45f
    const val FAR = 8f
    const val NEAR = -1.9f
    /** How big the joined picture is back there; it comes out from that. */
    val AWAY get() = scale(FAR)
    fun scale(z: Float) = EYE / (EYE + z)

    /** A print: where its middle is, and how far it's turned about the level ([rx]) and the upright ([ry]). */
    class At(val x: Float, val y: Float, val z: Float, val rx: Float, val ry: Float)
    private fun mix(a: Float, b: Float, f: Float) = a + (b - a) * f
    private fun smooth(f: Float) = f.coerceIn(0f, 1f).let { it * it * (3f - 2f * it) }

    /**
     * Print [i] of [n], [t] ms in. It lifts off [hx], [hy] a little, then dives straight away from you to the middle,
     * turning over, one just after the other, and is flat again in the line. [seat]: where in the finished picture it goes
     * (0, 0 but for a panorama), in the picture's own size.
     */
    fun at(i: Int, n: Int, t: Float, hx: Float, hy: Float, seat: Offset = Offset.Zero): At {
        val late = minOf(90f, 270f / n) * i
        val up = smooth((t - late) / RISE); val f = ((t - RISE - late) / (FALL - late)).coerceIn(0f, 1f).let { it * it * (2.2f - 1.2f * it) }; val shut = ((t - RISE - FALL) / SHUT).coerceIn(0f, 1f)
        val z = mix(LIFT * up, FAR, f); val turn = 0.9f * f; val left = (1f - f) * (EYE + LIFT * up) / EYE
        // From its own spot, curling in a little; lifted it stays over it.
        val x = (hx * cos(turn) - hy * sin(turn)) * left + (i - (n - 1) / 2f) * minOf(1.1f, 4.4f / n) * f * f
        val y = (hx * sin(turn) + hy * cos(turn)) * left
        val a = 2f * PI.toFloat() * i / n + 0.7f; val tip = 0.25f * up * (1f - f)
        val rx = tip * sin(a) + 2f * PI.toFloat() * (if (i % 2 == 0) 1f else -1f) * f; val ry = tip * cos(a) + (if (i % 3 == 1) -1f else 1f) * PI.toFloat() * 2f * f
        val s = shut * shut
        return At(mix(x, seat.x, s), mix(y, seat.y, s), z, if (f >= 1f) 0f else rx, if (f >= 1f) 0f else ry)
    }
    /** How big it all is, [e] ms after they shut: out of the distance. */
    fun size(e: Float) = AWAY + (1f - AWAY) * (e / OUT).coerceIn(0f, 1f).let { 1f - (1f - it) * (1f - it) }
    /** How much you're passing the middle: 1 = right in front, where they overlap. */
    fun middle(e: Float) = ((e - OUT) / HOLD).let { smooth((it - 0.2f) / 0.25f) * (1f - smooth((it - 0.68f) / 0.27f)) }
    /**
     * How far the layers stand out: 0 = on the picture, 1 = all the way. Closer together in the middle, so they mix; at
     * the end a breath further out, and all in at once.
     */
    fun stand(e: Float): Float {
        val q = 1f - (e / OUT).coerceIn(0f, 1f); val f = ((e - OUT - HOLD) / BACK).coerceIn(0f, 1f)
        return (1f - q * q * q) * (0.95f - 0.38f * middle(e)) * (1f + 0.5f * f - 1.5f * f * f * f)
    }
    /** How near it is then. */
    fun near(i: Float, n: Int) = -DEEP * i / (n - 1).coerceAtLeast(2)
    private const val DEEP = 2.1f
    /** Where you look from: up from below, over the top, and straight on again (how far the whole stack leans back). */
    fun lean(e: Float): Float { val f = (e - OUT) / HOLD
        // Quickly down to nearly level, slowly past it, and on.
        return 0.52f * smooth(e / OUT) - 0.45f * smooth((f - 0.12f) / 0.33f) - 0.14f * ((f - 0.4f) / 0.3f).coerceIn(0f, 1f) - 0.27f * smooth((f - 0.68f) / 0.3f) + 0.34f * smooth((e - OUT - HOLD) / BACK) }
    /** And a little from one side to the other. */
    fun side(e: Float) = mix(-0.2f, 0.2f, smooth((e - OUT) / HOLD)) * smooth(e / OUT) * (1f - smooth((e - OUT - HOLD) / BACK))
}

/** Everything up to the moment they shut: [t] ms in. [homes]: where the prints leave from; [seats] as in [Pop.at]. */
internal fun DrawScope.drawPop(t: Float, pics: List<ImageBitmap>, homes: List<Offset>, seats: List<Offset>, mid: Offset, w: Float) {
    val at = pics.indices.map { i -> val h = (homes[i] - mid) / w; Pop.at(i, pics.size, t, h.x, h.y, seats[i]) }
    val there = (t / 400f).coerceIn(0f, 1f); dim(((t - Pop.RISE * 0.4f) / Pop.FALL).coerceIn(0f, 1f))
    val drops = List(DROPS) { k -> val r = Dice(k)
        val a = r.nextFloat() * 2f * PI.toFloat(); val d = 0.5f + 1.9f * r.nextFloat(); val z = Pop.NEAR + (r.nextFloat() + t / 1500f) % 1f * (Pop.FAR + 1.5f - Pop.NEAR)
        Drop(d * cos(a), d * sin(a) * 1.3f, z, 0.04f + 0.06f * r.nextFloat(), k) }
    // The furthest first.
    val order = pics.indices.map { at[it].z to it } + drops.map { it.z to -1 - it.k }
    for ((_, k) in order.sortedByDescending { it.first }) if (k < 0) drop(drops[-1 - k], mid, w, there) else print(pics[k], at[k], mid, w)
}

/**
 * The burst, [e] ms after they shut: the shots ([pics], each [sizes] big in its [seats] from [mid]) stand out towards you,
 * the first where the picture will be. [light]: they're light of their own colour, which adds up; else each shows through
 * the next, evenly once it's down. So the picture ([done]) comes together as they land. [edges]: each one's rim.
 */
internal fun DrawScope.drawPopLayers(e: Float, pics: List<ImageBitmap>, seats: List<Offset>, sizes: List<Size>, light: Boolean, edges: List<Color>, done: ImageBitmap, mid: Offset, whole: Size, w: Float) {
    dim(1f); drawPopLight(e, mid, whole.height)
    val n = pics.size; val s = Pop.size(e); val a = Pop.lean(e); val b = Pop.side(e); val ca = cos(a); val sa = sin(a); val cb = cos(b); val sb = sin(b)
    /** A point of the stack ([z] nearer), as you see it. */
    fun seen(x: Float, y: Float, z: Float): Offset { val x1 = x * cb + z * sb; val z1 = -x * sb + z * cb; val y2 = y * ca + z1 * sa; val z2 = -y * sa + z1 * ca
        return mid + Offset(x1, y2) * (w * s * Pop.EYE / (Pop.EYE + z2).coerceAtLeast(0.25f)) }
    fun quad(i: Int, z: Float, rim: Float = 0f): Array<Offset> { val c = seats[i] / w; val hx = sizes[i].width / w / 2f + rim; val hy = sizes[i].height / w / 2f + rim
        return arrayOf(seen(c.x - hx, c.y - hy, z), seen(c.x + hx, c.y - hy, z), seen(c.x + hx, c.y + hy, z), seen(c.x - hx, c.y + hy, z)) }
    fun path(q: Array<Offset>) = Path().apply { moveTo(q[0].x, q[0].y); for (k in 1..3) lineTo(q[k].x, q[k].y); close() }
    fun sheet(pic: ImageBitmap, q: Array<Offset>, alpha: Float) { val pw = pic.width.toFloat(); val ph = pic.height.toFloat(); val m = android.graphics.Matrix()
        if (alpha <= 0.004f || !m.setPolyToPoly(floatArrayOf(0f, 0f, pw, 0f, pw, ph, 0f, ph), 0, floatArrayOf(q[0].x, q[0].y, q[1].x, q[1].y, q[2].x, q[2].y, q[3].x, q[3].y), 0, 4)) return
        drawContext.canvas.nativeCanvas.let { nc -> nc.save(); nc.concat(m); nc.drawBitmap(pic.asAndroidBitmap(), 0f, 0f, android.graphics.Paint().apply { isFilterBitmap = true; this.alpha = (alpha * 255).toInt().coerceIn(0, 255); if (light) blendMode = android.graphics.BlendMode.SCREEN }); nc.restore() } }
    // The print it comes together on.
    val hx = whole.width / w / 2f; val hy = whole.height / w / 2f; val r = 0.045f
    drawPath(path(arrayOf(seen(-hx - r, -hy - r, 0f), seen(hx + r, -hy - r, 0f), seen(hx + r, hy + r, 0f), seen(-hx - r, hy + r, 0f))), Color.White)
    val whole4 = arrayOf(seen(-hx, -hy, 0f), seen(hx, -hy, 0f), seen(hx, hy, 0f), seen(-hx, hy, 0f)); drawPath(path(whole4), Color.Black)
    // Copies trailing behind each, as long as there's room between them.
    val trail = (9 / n).coerceIn(0, 3); val out0 = Pop.stand(e); val mixing = Pop.middle(e)
    for (i in 0 until n) { val out = if (i == 0) 0f else out0; val z = Pop.near(i.toFloat(), n) * out; val gap = Pop.near(1f, n) * out
        if (out > 0.02f) for (g in 1..trail) { val q = quad(i, z - gap * (1f - g / (trail + 1f))); sheet(pics[i], q, 0.36f * out * (1f - mixing) * g / trail); drawPath(path(q), edges[i].copy(alpha = 0.4f * out * (1f - mixing) * g / trail), style = Stroke(1.dp.toPx())) }
        val down = if (light || seats[i] != Offset.Zero) 1f else 1f / (i + 1); val q = quad(i, z)
        sheet(pics[i], q, down + ((if (light) 0.92f else if (i == 0) 1f else 0.74f - 0.26f * mixing) - down) * minOf(1f, out * 3f))
        if (out > 0.02f) { val rim = path(quad(i, z, 0.012f)); drawPath(rim, edges[i].copy(alpha = 0.35f * out), style = Stroke(6.dp.toPx())); drawPath(rim, androidx.compose.ui.graphics.lerp(edges[i], Color.White, 0.5f).copy(alpha = minOf(1f, out * 2f)), style = Stroke(1.6.dp.toPx())) }
    }
    // All down: it's the finished picture. White-hot as they leave.
    if (e > Pop.MS - Pop.JOINED - 20f) softPrint(done, mid - Offset(whole.width / 2f, whole.height / 2f), whole)
    val hot = (1f - e / (Pop.OUT * 1.4f)).coerceIn(0f, 1f); if (hot > 0f) drawPath(path(whole4), Color.White.copy(alpha = hot * 0.95f))
}

/** Slammed together, [e] ms later: a flash out from behind the picture ([whole]); then the page comes back. */
internal fun DrawScope.drawPopSettled(e: Float, mid: Offset, whole: Size) {
    dim(1f - e / 380f); val f = (e / 300f).coerceIn(0f, 1f); if (f >= 1f) return
    val r = maxOf(whole.width, whole.height) * (0.7f + 0.9f * (1f - (1f - f) * (1f - f)))
    drawCircle(Brush.radialGradient(0f to Color.White.copy(alpha = 1f - f), 0.45f to tones()[1].copy(alpha = 0.8f * (1f - f)), 1f to Color.Transparent, center = mid, radius = r), r, mid)
}

/** Thin streaks out of the picture as it bursts, and the drops blown past you. */
private fun DrawScope.drawPopLight(e: Float, mid: Offset, w: Float) {
    val f = (e / 620f).coerceIn(0f, 1f); if (f >= 1f) return
    val far = size.maxDimension; val open = 1f - (1f - f) * (1f - f) * (1f - f)
    for (k in 0 until 22) { val r = Dice(100 + k); val a = 2f * PI.toFloat() * (k + 0.8f * r.nextFloat()) / 22f + 0.08f * f; val half = 0.004f + 0.012f * r.nextFloat()
        val long = far * (0.35f + 0.65f * r.nextFloat()) * open
        fun p(a: Float) = mid + Offset(cos(a), sin(a)) * long
        val c = if (k % 3 == 0) Color.White else tones()[k % 2]
        val l = p(a - half); val m = p(a + half)
        drawPath(Path().apply { moveTo(mid.x, mid.y); lineTo(l.x, l.y); lineTo(m.x, m.y); close() }, Brush.radialGradient(0f to c.copy(alpha = 0.85f * (1f - f)), 1f to c.copy(alpha = 0f), center = mid, radius = long.coerceAtLeast(1f))) }
    val glow = w * (0.35f + 0.9f * open)
    drawCircle(Brush.radialGradient(0f to Color.White.copy(alpha = (1f - f) * (1f - f)), 0.4f to Color.White.copy(alpha = 0.75f * (1f - f) * (1f - f)), 1f to Color.Transparent, center = mid, radius = glow), glow, mid)
    for (k in 0 until DROPS) { val r = Dice(200 + k); val a = r.nextFloat() * 2f * PI.toFloat(); val d = 0.3f + 1.2f * r.nextFloat()
        drop(Drop(d * cos(a) * (0.4f + open), d * sin(a) * (0.4f + open), Pop.FAR + (Pop.NEAR - 0.6f - Pop.FAR) * f * (0.6f + 0.4f * r.nextFloat()), 0.05f + 0.06f * r.nextFloat(), k), mid, w, 1f - f * f) }
}

private const val DROPS = 34
/** The same throws every frame, thrown once. */
private val THROWS = java.util.Random(7).let { r -> FloatArray(300 * 6) { r.nextFloat() } }
private class Dice(k: Int) { private var at = k * 6; fun nextFloat() = THROWS[at++] }
/** The page's colour and a lighter one. */
private fun tones() = CtrLook.fxShades[2].let { listOf(it, androidx.compose.ui.graphics.lerp(it, Color.White, 0.45f)) }
/** The page goes dim behind them, so they stand out from it. */
private fun DrawScope.dim(f: Float) { if (f > 0.01f) drawRect(Color(0xFF10151C).copy(alpha = 0.8f * f)) }
private class Drop(val x: Float, val y: Float, val z: Float, val r: Float, val k: Int)

/** A soft round drop: sharp where the page is, blurred the nearer or further it is from there. */
private fun DrawScope.drop(d: Drop, mid: Offset, w: Float, there: Float) {
    if (d.z <= -Pop.EYE + 0.2f) return
    val k = Pop.scale(d.z); val c = mid + Offset(d.x, d.y) * (w * k); val soft = (abs(d.z - 1.2f) / 3.2f).coerceIn(0f, 1f); val r = d.r * w * k * (1f + 0.6f * soft)
    if (r < 0.5f || c.x < -r || c.y < -r || c.x > size.width + r || c.y > size.height + r) return
    val col = tones()[d.k % 2].copy(alpha = there * (0.85f - 0.5f * soft)); val hard = (1f - soft) * 0.86f
    drawCircle(Brush.radialGradient(0f to col, hard to col, 1f to col.copy(alpha = 0f), center = c, radius = r), r, c)
}

/** A photo print as a thick card, seen as it's turned: its picture, its plain back, or its white edges. */
private fun DrawScope.print(pic: ImageBitmap, a: Pop.At, mid: Offset, w: Float) {
    val h = pic.height / pic.width.toFloat(); val hx = 0.5f; val hy = h / 2f; val hz = 0.03f; val b = 0.045f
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
