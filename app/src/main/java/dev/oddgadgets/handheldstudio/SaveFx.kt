package dev.oddgadgets.handheldstudio

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.CompletableDeferred
import kotlin.math.round
import kotlin.math.sin

/**
 * Saving to the phone (GB mode, Look & sound → Saving): an open folder slides up from the bottom edge, what's saved
 * drops into it (a print of the photo, several one after another, or a file for a backup) and hits: the
 * folder squashes, dust flies out, the print bounces, the front closes over it and it slides away. Whole grid cells,
 * palette colours; the photo itself is never rotated.
 */
object SaveFx {
    enum class Kind { PHOTO, BACKUP }
}

/** Look & sound → Saving. Stored by ordinal: add at the end. */
enum class SaveStyle(val label: String) {
    FOLDER("Folder"), PHONE("Phone"), DROP("Drop"), OFF("Off"), BOOK("Photo book"),
    /** Super: a floppy disk jumps up, its shutter slides open, the print goes in shrinking in steps, it snaps shut and hops off. */
    DISK("Floppy disk");
    companion object {
        val shown = listOf(FOLDER, BOOK, PHONE, DISK, DROP, OFF)
        /** In the Player look the folder is a card of glass slots, and there is no pixel phone or photo book. */
        fun shownIn(glass: Boolean) = if (glass) listOf(FOLDER, OFF) else shown
    }
    fun labelIn(glass: Boolean) = if (glass && this == FOLDER) "Memory card" else label
}

class Saving(val kind: SaveFx.Kind, val photos: List<CameraSave.Photo>, val style: SaveStyle = SaveStyle.FOLDER,
             /** Saved from the open photo: a copy comes off its picture, instead of falling in from above. */
             val from: Shown? = null) {
    val done = CompletableDeferred<Unit>()
}

/** Lifting off the open photo, before anything else moves. */
private const val OFF = 200f
private const val UP = 220f
private const val DROP = 420f
private const val BUMP = 420f
/** Several: up to this many prints fall in, this long after each other. */
private const val MANY = 9
private const val NEXT = 150f
/** All of them within this. */
private const val SPREAD = 800f
private const val AWAY = 240f

@Composable
fun SaveOverlay(vm: CamViewModel, inside: Boolean, centers: Map<Int, Offset>) {
    val s = vm.saving ?: return
    // One in the photo's window, one on the page under it.
    if ((s.from != null) != inside) return
    DisposableEffect(s) { onDispose { s.done.complete(Unit) } }
    var origin by remember { mutableStateOf(Offset.Zero) }
    // The ones on the page come off their own tiles; if none is on screen, a few fall in from above.
    val list = remember(s) { s.photos.filter { centers[it.index] != null }.take(MANY).ifEmpty { s.photos.take(3) } }
    fun home(p: CameraSave.Photo) = centers[p.index]?.let { c -> val w = TileSize.px.toFloat(); val h = w * 112f / 128f; Rect(Offset(c.x - w / 2f, c.y - h / 2f), Size(w, h)) }
    val homes = remember(s) { list.map(::home).toTypedArray() }
    val off = if (s.from != null || homes.any { it != null }) OFF else 0f
    val cell = (LocalScreenGrid.current?.cellPx ?: vm.gridCell).toFloat()
    val pal = vm.palette
    val shades = vm.fxShades(FxThing.KEPT)
    var t by remember(s) { mutableFloatStateOf(-off) }
    val pics = remember(s, pal) { s.from?.let { return@remember listOf(it.pic) }; list.map { evenPixels(PhotoRenderer.render(it, pal)).asImageBitmap() } }
    val pic = pics.firstOrNull()
    // One after another, whatever they go into.
    val items = if (s.kind == SaveFx.Kind.PHOTO) pics.size.coerceAtLeast(1) else 1
    val next = if (items < 2) 0f else minOf(NEXT, SPREAD / (items - 1))
    val drop = DROP + next * (items - 1)
    val total = UP + drop + BUMP + AWAY
    LaunchedEffect(s) {
        val start = withFrameNanos { it }
        var dropped = false; var landed = 0
        while (t < total) {
            t = (withFrameNanos { it } - start) / 1_000_000f - off
            // Waiting for its turn, it's still on its tile, wherever that has been scrolled to.
            for (k in homes.indices) if (t < next * k - off) home(list[k])?.let { homes[k] = it }
            if (!dropped && t >= UP) { dropped = true; vm.sfx(Sfx.SWISH) }
            while (landed < items && t >= UP + DROP + next * landed) { landed++; if (landed == items) vm.sendBonkSoft() else vm.sendHit() }
        }
        s.done.complete(Unit)
    }
    Box(Modifier.fillMaxSize().onGloballyPositioned { origin = if (inside) it.positionOnScreen() else it.positionInRoot() }.drawBehind {
        fun snap(v: Float) = fxSnap(v, cell)
        val fw = snap(size.width * 0.34f); val fh = snap(fw * 0.62f)
        // The folder: up from below, a bump (squash) when the item lands, then back down.
        val rise = when {
            t < UP -> ease(t / UP).coerceAtLeast(0f)
            t < UP + drop + BUMP -> 1f
            // Dips up a little, then drops away.
            else -> ((t - UP - drop - BUMP) / AWAY).coerceIn(0f, 1f).let { 1f - it * it * (2.2f * it - 1.2f) }
        }
        val bt = t - UP - DROP
        val squash = if (bt in 0f..220f) sin(Math.PI.toFloat() * bt / 220f) else 0f
        // The picture's own shape (a panorama is wide or tall), no taller than the folder is wide.
        val shape = pic?.let { it.height.toFloat() / it.width } ?: (112f / 128f)
        val iw = snap(minOf(fw * if (shape < 0.6f) 0.8f else 0.62f, fw * 0.75f / shape)).coerceAtLeast(6 * cell); val ih = snap(iw * shape).coerceAtLeast(3 * cell)
        fun item(ix: Float, iy: Float, iw: Float, ih: Float, pic: androidx.compose.ui.graphics.ImageBitmap? = pics.firstOrNull()) = when {
            s.kind == SaveFx.Kind.BACKUP -> drawFile(Offset(ix + iw * 0.2f, iy), snap(iw * 0.6f), snap(iw * 0.66f), cell, shades)
            pic != null && FxLook.soft -> softPrint(pic, Offset(ix, iy), Size(iw, ih))
            pic != null -> {
                drawRect(shades[0], Offset(ix - cell, iy - cell), Size(iw + 2 * cell, ih + 2 * cell))
                drawRect(shades[3], Offset(ix - cell, iy - cell), Size(iw + 2 * cell, cell))
                drawImage(pic, IntOffset.Zero, IntSize(pic.width, pic.height), IntOffset(ix.toInt(), iy.toInt()), IntSize(iw.toInt(), ih.toInt()),
                    filterQuality = FilterQuality.Low)
            }
            else -> {}
        }
        // Off the open photo it lifts and shrinks first, then drops from there; else it falls in from above the screen.
        fun from(k: Int) = (s.from?.at ?: homes.getOrNull(k))?.translate(-origin)
        // What it will cover once it's up. A folder is open on top only, so whatever isn't above it has to get there first.
        val mid = size.width / 2f
        val solid = when (s.style) { SaveStyle.DROP -> null
            SaveStyle.PHONE -> { val pw = fw * 0.62f; Rect(mid - pw / 2f, size.height - pw * 1.36f, mid + pw / 2f, size.height) }
            SaveStyle.BOOK -> { val pw = fw * 1.05f; Rect(mid - pw - 2 * cell, size.height - pw * 1.05f - 9 * cell, mid + pw + 2 * cell, size.height) }
            SaveStyle.DISK -> { val dw = fw * 0.85f; Rect(mid - dw / 2f, size.height - dw - 10 * cell, mid + dw / 2f, size.height) }
            else -> Rect(0f, size.height - fh - 10 * cell, size.width, size.height) }
        /** Where photo [k] waits above it, when it lies where that comes up: they slip out from under it before it's there. */
        fun above(k: Int, h: Float): Offset? { val at = from(k) ?: return null; if (solid == null || !at.overlaps(solid)) return null
            return Offset(mid + (at.center.x - mid) * 0.6f, solid.top - h * 0.75f - (k % 3) * 3 * cell) }
        fun begins(k: Int, h: Float) = above(k, h) ?: from(k)?.center
        fun startX(k: Int, w: Float, rest: Float, f: Float) = begins(k, w * shape).let { if (it == null) rest else snap(it.x - w / 2f + (rest - it.x + w / 2f) * f) }
        fun startY(k: Int, h: Float) = begins(k, h).let { if (it == null) -h else snap(it.y - h / 2f) }
        /** Photo [k]'s own time, and how far it has fallen; before that it lifts off where it was. */
        fun own(k: Int) = t - next * k
        fun fallen(k: Int, begin: Float) = ((own(k) - begin) / (UP + DROP - begin)).coerceIn(0f, 1f)
        fun lift(k: Int, w: Float, h: Float, begin: Float) { val at = from(k); val e = own(k); val up = above(k, h)
            if (at != null && up != null) { if (e < begin) { val f = ((t + off) / off).coerceIn(0f, 1f).let { it * it * (3f - 2f * it) }
                lifted(at.translate((up - at.center) * f), w, h, f, cell).let { item(it.left, it.top, it.width, it.height, pics.getOrNull(k)) } } }
            else if (at != null && e >= -off && e < begin) lifted(at, w, h, (e + off) / (begin + off), cell).let { item(it.left, it.top, it.width, it.height, pics.getOrNull(k)) } }
        // The Player look: a card of glass slots rises, a copy of each photo comes out of its block, glass and
        // all, and flies into the next free slot, which lights up; the photo stays where it was.
        if (FxLook.glass && s.style != SaveStyle.OFF) { drawCard(items, pics, rise, { from(it) }, Size(iw, ih)) { (own(it) + off) / (off + UP + DROP) }; return@drawBehind }
        when (s.style) {
            SaveStyle.PHONE -> {
                // A pixel phone rises; the item falls in, shrinking onto its screen, which then shows it a beat.
                val pw = snap(fw * 0.62f); val ph = snap(pw * 1.7f)
                val px = snap(size.width / 2f - pw / 2f)
                val py = snap(size.height - rise * (ph * 0.8f)) + snap(squash * 2 * cell)
                fxRect(shades[3], Offset(px, py), Size(pw, ph), cell)
                val sw = pw - 4 * cell; val sh = snap(sw * 112f / 128f)
                val sx = px + 2 * cell; val sy = py + 4 * cell
                fxRect(shades[1], Offset(sx, sy), Size(sw, sh), cell)
                fxRect(shades[2], Offset(px + pw / 2f - 2 * cell, py + cell), Size(4 * cell, cell), cell)
                for (k in 0 until items) {
                    val f = fallen(k, UP * 0.6f); val one = pics.getOrNull(k)
                    if (f <= 0f) { lift(k, iw, ih, UP * 0.6f); continue }
                    val v = 1f - f * f
                    val cw = snap(sw + (iw - sw) * v); val ch = snap(sh + (ih - sh) * v)
                    val cy = snap(startY(k, ih) + (sy - startY(k, ih)) * f * f)
                    if (f < 1f) item(startX(k, cw, snap(size.width / 2f - cw / 2f), f), cy, cw, ch, one)
                    else if (one != null && s.kind != SaveFx.Kind.BACKUP) drawImage(one, IntOffset.Zero, IntSize(one.width, one.height),
                        IntOffset(sx.toInt(), sy.toInt()), IntSize(sw.toInt(), sh.toInt()), filterQuality = FilterQuality.Low)
                    else drawFile(Offset(sx + sw * 0.25f, sy + cell), snap(sw * 0.5f), snap(sh - 2 * cell), cell, shades)
                    // The screen blinks as each lands.
                    if (own(k) - UP - DROP in 0f..120f) fxRect(shades[0].copy(alpha = 0.7f), Offset(sx, sy), Size(sw, sh), cell)
                }
                return@drawBehind
            }
            SaveStyle.BOOK -> {
                // A photo book comes up shut, its cover turns over, the picture lands on the page, and it shuts again.
                val pw = snap(fw * 1.05f); val ph = snap(pw * 1.05f)
                val open = ease((t - UP * 0.7f) / 240f) * (1f - ease((t - UP - drop - 160f) / 240f))
                val turn = kotlin.math.cos(Math.PI.toFloat() * open)
                // Shut it's in the middle; open its spine is.
                val spine = snap(size.width / 2f - pw / 2f * (1f - open)); val py = snap(size.height - rise * (ph + 8 * cell)) + snap(squash * 2 * cell)
                fun page(x: Float, w: Float) { if (w < cell) return
                    fxRect(shades[3], Offset(x, py), Size(w, ph), cell); if (w > 2 * cell) fxRect(shades[0], Offset(x + cell, py + cell), Size(w - 2 * cell, ph - 2 * cell), cell) }
                // The back cover shows around the pages.
                fxRect(shades[3], Offset(spine, py - cell), Size(pw + 2 * cell, ph + 2 * cell), cell); fxRect(shades[2], Offset(spine, py), Size(pw + cell, ph), cell)
                page(spine, pw)
                // Several share the page, in rows.
                val across = kotlin.math.ceil(kotlin.math.sqrt(items.toFloat())).toInt(); val rows = (items + across - 1) / across
                val side = snap(pw * (if (across == 1) 0.76f else 0.86f / across)); val bw = if (shape > 1f) snap(side / shape) else side; val bh = snap(bw * shape)
                fun prints(stuck: Boolean) { for (k in 0 until items) { val f = fallen(k, UP * 0.6f); if ((f >= 1f) != stuck) continue
                    if (f <= 0f) { lift(k, bw, bh, UP * 0.6f); continue }
                    val rx = snap(spine + pw * (k % across + 0.5f) / across - bw / 2f); val ry = snap(py + ph * (k / across + 0.5f) / rows - bh / 2f)
                    val iy = snap(startY(k, bh) + (ry - startY(k, bh)) * f * f); item(startX(k, bw, rx, f), iy, bw, bh, pics.getOrNull(k))
                    // Stuck in: a corner at each corner.
                    val tab = if (across == 1) 4 else 2
                    if (f >= 1f && s.kind != SaveFx.Kind.BACKUP) for (cx in 0..1) for (cy in 0..1) for (q in 0 until tab) fxRect(shades[3],
                        Offset(if (cx == 0) rx - cell else rx + bw + cell - (tab - q) * cell, if (cy == 0) iy - cell + q * cell else iy + bh - q * cell), Size((tab - q) * cell, cell), cell)
                } }
                prints(true)
                val cw = snap(pw * kotlin.math.abs(turn))
                if (turn > 0f && cw >= cell) {
                    // The cover, from outside, with a little picture on it.
                    fxRect(shades[3], Offset(spine, py - cell), Size(cw + cell, ph + 2 * cell), cell); fxRect(shades[2], Offset(spine + cell, py), Size((cw - cell).coerceAtLeast(cell), ph), cell)
                    val lw = snap(cw * 0.5f); if (lw > 2 * cell) { fxRect(shades[3], Offset(snap(spine + (cw - lw) / 2f), py + snap(ph * 0.3f)), Size(lw, snap(ph * 0.3f)), cell); fxRect(shades[0], Offset(snap(spine + (cw - lw) / 2f) + cell, py + snap(ph * 0.3f) + cell), Size(lw - 2 * cell, snap(ph * 0.3f) - 2 * cell), cell) }
                } else { fxRect(shades[3], Offset(spine - cw - cell, py - cell), Size(cw + cell, ph + 2 * cell), cell); page(spine - cw, cw) }
                prints(false)
                return@drawBehind
            }
            SaveStyle.DISK -> {
                // A floppy disk jumps up; its shutter slides aside, each print goes in shrinking a step at a time (it
                // could scale, but in steps), the shutter snaps back and it hops once for the last before it drops away.
                val dw = snap(fw * 0.85f); val dh = dw
                val last = own(items - 1) - UP - DROP; val hop = if (last in 0f..260f) sin(Math.PI.toFloat() * last / 260f) * 7 * cell else 0f
                val px = snap(mid - dw / 2f); val py = snap(size.height - rise * (dh + 8 * cell) - hop) + snap(squash * cell)
                // The body.
                fxRect(shades[3], Offset(px, py), Size(dw, dh), cell); fxRect(shades[2], Offset(px + cell, py + cell), Size(dw - 2 * cell, dh - 2 * cell), cell)
                // The label, paper light, with a line for a name.
                val lx = px + 3 * cell; val ly = snap(py + dh * 0.5f); val lw = dw - 6 * cell; val lh = snap(dh * 0.5f) - 2 * cell
                fxRect(shades[0], Offset(lx, ly), Size(lw, lh), cell); fxRect(shades[1], Offset(lx + 2 * cell, ly + 2 * cell), Size(lw - 4 * cell, cell), cell)
                // The hole the print goes into, and the metal shutter sliding off it while they go in.
                val hw = snap(dw * 0.24f); val hh = snap(dh * 0.34f); val hx = snap(mid - hw / 2f); val hy = py + 2 * cell
                val open = ease((t - UP * 0.6f) / 180f) * (1f - ease((t - UP - drop - 100f) / 120f))
                fxRect(shades[3], Offset(hx, hy), Size(hw, hh), cell)
                for (k in 0 until items) { val f = fallen(k, UP * 0.6f); if (f <= 0f) { lift(k, iw, ih, UP * 0.6f); continue }
                    if (f >= 1f) continue
                    // Four steps smaller on the way, the last one the size of the hole.
                    val step = kotlin.math.floor(f * 4f) / 4f; val cw = snap(iw + (hw - iw) * step).coerceAtLeast(2 * cell); val ch = snap(cw * shape)
                    val top = startY(k, ch); val cy = snap(top + (hy - top) * f * f)
                    clipRect(bottom = if (cy + ch > hy) hy + hh else size.height) { item(startX(k, cw, snap(mid - cw / 2f), f), cy, cw, ch, pics.getOrNull(k)) } }
                val sw = snap(dw * 0.5f); val sx = snap(mid - sw / 2f + open * dw * 0.3f)
                fxRect(shades[1], Offset(sx, py), Size(sw, hh + 4 * cell), cell); fxRect(shades[3], Offset(sx + sw - snap(sw * 0.3f), hy + cell), Size(snap(sw * 0.16f), hh - 2 * cell), cell)
                return@drawBehind
            }
            SaveStyle.DROP -> {
                // Straight down into the bottom edge, a puff of blocks where it goes in.
                val ix = snap(size.width / 2f - iw / 2f)
                for (k in 0 until items) {
                    val f = fallen(k, 0f); val top = if (from(k) == null) -ih else startY(k, ih)
                    if (own(k) < 0f) lift(k, iw, ih, 0f)
                    else if (f < 1f) item(startX(k, iw, ix, f), snap(top + f * f * (size.height - top + ih)), iw, ih, pics.getOrNull(k))
                    val e = (own(k) - UP - DROP) / (BUMP + AWAY)
                    if (e in 0f..1f) for (j in 0 until 10) {
                        val a = Math.PI * (j + 0.5) / 10
                        val d = (2f + e * 14f) * cell
                        val bx = snap(size.width / 2f + kotlin.math.cos(a).toFloat() * d * 1.6f)
                        val by = snap(size.height - kotlin.math.sin(a).toFloat() * d)
                        fxDot(shades[3].copy(alpha = 1f - e), Offset(bx, by), 2 * cell)
                    }
                }
                return@drawBehind
            }
            else -> {}
        }
        // The folder gives at each landing, most at the last: flatter and wider, then a small spring back.
        var give = 0f
        for (k in 0 until items) {
            val e = own(k) - UP - DROP
            if (e in 0f..BUMP) give += (if (k == items - 1) 1f else 0.5f) * kotlin.math.exp(-e / 110f) * kotlin.math.cos(e / 45f)
        }
        val w = snap(fw * (1f + 0.16f * give)); val h = snap(fh * (1f - 0.24f * give))
        val x = snap(size.width / 2f - w / 2f)
        val y = snap(size.height - rise * (fh + 6 * cell)) + (fh - h)
        // The front hangs open until everything's in, then closes over it.
        val close = ease((t - UP - drop - 200f) / 160f)
        val front = y + snap(h * (0.5f - 0.3f * close))
        // Back with its tab, then what falls in, then the front: it goes in between.
        if (FxLook.soft) softFolderBack(Offset(x, y), w, h) else {
        drawRect(shades[3], Offset(x, y - 4 * cell), Size(snap(w * 0.4f) + cell, 4 * cell))
        drawRect(shades[2], Offset(x + cell, y - 3 * cell), Size(snap(w * 0.4f) - cell, 3 * cell))
        drawRect(shades[3], Offset(x, y), Size(w, h))
        drawRect(shades[2], Offset(x + cell, y + cell), Size(w - 2 * cell, h - cell)) }
        for (k in 0 until items) {
            val f = fallen(k, UP * 0.6f)
            if (f <= 0f) { lift(k, iw, ih, UP * 0.6f); continue }
            val e = own(k) - UP - DROP
            // It lands on the folder's bottom and hops once; the later ones lie a little aside. All go down as it closes.
            val hop = if (e in 0f..200f) sin(Math.PI.toFloat() * e / 200f) * 5 * cell else 0f
            val rest = y + h - ih - 2 * cell - 2 * k.coerceAtMost(4) * cell + close * ih * 0.35f
            val iy = if (f < 1f) snap(startY(k, ih) + f * f * (rest - startY(k, ih))) else snap(rest - hop)
            val ix = snap(size.width / 2f - iw / 2f) + (if (k == 0) 0 else if (k % 2 == 1) 2 else -2) * cell
            // Over the opening by the time it gets there: it goes in from the top, not through the side.
            val gate = kotlin.math.sqrt(((y - ih - startY(k, ih)) / (rest - startY(k, ih)).coerceAtLeast(1f)).coerceIn(0.09f, 1f))
            clipRect(bottom = if (iy + ih > y) front + cell else size.height) { item(startX(k, iw, ix, (f / gate).coerceAtMost(1f)), iy, iw, ih, pics.getOrNull(k)) }
        }
        if (FxLook.soft) softFolderFront(Offset(x, y), w, h, front) else {
        drawRect(shades[3], Offset(x, front), Size(w, y + h - front))
        drawRect(shades[1], Offset(x + cell, front + cell), Size(w - 2 * cell, y + h - front - 2 * cell))
        drawRect(shades[0], Offset(x + cell, front + cell), Size(w - 2 * cell, cell)) }
        // Dust out of the mouth on both sides, harder for the last one.
        for (k in 0 until items) {
            val f = (own(k) - UP - DROP) / 360f
            if (f !in 0f..1f) continue
            val hard = if (k == items - 1) 1f else 0.6f
            for (j in 0 until 10) {
                val side = if (j % 2 == 0) -1f else 1f
                val a = 0.25f + 0.22f * (j / 2)
                val d = (1f - (1f - f) * (1f - f)) * (10f + 3f * (j % 3)) * hard * cell
                val z = if (f < 0.5f && j % 3 != 0) 2 * cell else cell
                fxDot(shades[if (j % 3 == 0) 2 else 3].copy(alpha = 1f - f * f),
                    Offset(snap(size.width / 2f + side * (w * 0.42f + kotlin.math.cos(a) * d)), snap(y + h * 0.3f - sin(a) * d * 1.3f + f * f * 6 * cell)), z)
            }
        }
    })
}

private const val SLOTS = 5
/**
 * Player: the memory card things are saved on. Two rows of slots, some taken already; [rise] 0..1 = how far it's up.
 * Copy [k] of [pics] comes from its [home] (none: from above) and is in its slot at [at] = 1.
 */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawCard(items: Int, pics: List<androidx.compose.ui.graphics.ImageBitmap>, rise: Float, home: (Int) -> Rect?, copy: Size, at: (Int) -> Float) {
    val sw = minOf(size.width * 0.17f, size.height * 0.1f); val sh = sw * 0.9f; val pad = sw * 0.16f
    val w = SLOTS * sw + 2 * pad; val h = 2 * sh + 2 * pad; val left = (size.width - w) / 2f; val top = size.height - rise * (h + sw * 0.5f)
    fun slot(n: Int) = Offset(left + pad + (n % SLOTS + 0.5f) * sw, top + pad + (n / SLOTS + 0.5f) * sh)
    val taken = minOf(3, 2 * SLOTS - items)
    drawGlassBack(Offset(left, top), w, h, 1f, sw * 0.22f)
    val well = Size(sw * 0.88f, sh * 0.88f); val round = androidx.compose.ui.geometry.CornerRadius(sw * 0.1f)
    for (n in 0 until 2 * SLOTS) { val c = slot(n); val o = c - Offset(well.width / 2f, well.height / 2f)
        drawRoundRect(Color(0xFF060A38).copy(alpha = 0.75f), o, well, round); drawRoundRect(Color(0xFF7890FF).copy(alpha = 0.55f), o, well, round, style = androidx.compose.ui.graphics.drawscope.Stroke(sw * 0.02f))
        if (n < taken) drawGlassCube(null, 0, 0, 0, 0, c, sw * 0.62f, sh * 0.62f, 0f, 0f, 0.8f, glass = 0.7f)
        // It lights up as its photo goes in, then keeps a glow.
        val lit = at(n - taken).takeIf { n - taken in 0 until items && it >= 1f } ?: continue; val z = ((lit - 1f) * 2.2f).coerceIn(0f, 1f)
        drawRoundRect(Color(0xFFBFD0FF).copy(alpha = 0.95f - 0.6f * z), o, well, round)
        if (z < 1f) drawRoundRect(Color.White.copy(alpha = 1f - z), o - Offset(sw * 0.25f * z, sw * 0.25f * z), Size(well.width + sw * 0.5f * z, well.height + sw * 0.5f * z), round, style = androidx.compose.ui.graphics.drawscope.Stroke(sw * 0.05f)) }
    drawGlassFront(Offset(left, top), w, h, 0f, false, 0.8f, sw * 0.22f)
    // The last ones first: the one that's about to land is on top.
    for (k in items - 1 downTo 0) { val e = at(k); if (e <= 0f) continue; val pic = pics.getOrNull(k); val end = slot(taken + k)
        val from = home(k) ?: Rect(Offset(size.width / 2f - copy.width / 2f, -copy.height * 1.5f), copy)
        val shape = pic?.let { it.height.toFloat() / it.width } ?: 0.875f; val fw = minOf(well.width, well.height / shape) * 0.96f
        // Out toward you first, then over in an arc, turning once all the way round, and square into its slot.
        val out = (e / 0.4f).coerceIn(0f, 1f).let { it * it * (3f - 2f * it) }; val go = ((e - 0.3f) / 0.7f).coerceIn(0f, 1f).let { it * it * (3f - 2f * it) }
        val lift = from.center + Offset(0f, -from.height * 0.22f * out); val over = Offset((lift.x + end.x) / 2f, minOf(lift.y, end.y) - from.height * 0.5f)
        val c = lift * ((1f - go) * (1f - go)) + over * (2f * go * (1f - go)) + end * (go * go)
        val w0 = from.width * PlayerLook.PHOTO_K * PlayerLook.CUBE_K * (1f + 0.12f * out); val cw = w0 + (fw - w0) * go
        drawGlassCube(pic, 0, 0, pic?.width ?: 1, pic?.height ?: 1, c, cw, cw * shape, 0.5f * sin(Math.PI.toFloat() * go), 2f * Math.PI.toFloat() * go, 1f) }
}

/** A save file: a sheet with its corner folded over and a cartridge on it. */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawFile(at: Offset, w: Float, h: Float, cell: Float, shades: List<Color>) {
    if (FxLook.soft) { softPaper(at, Size(w, h)); softPlate(at + Offset(w * 0.25f, h * 0.36f), Size(w * 0.5f, h * 0.44f), w * 0.05f, shades[1], shades[1]); fxRect(shades[2], at + Offset(w * 0.32f, h * 0.43f), Size(w * 0.36f, h * 0.2f), cell); return }
    val fold = 4 * cell
    drawRect(shades[3], at, Size(w - fold, h)); drawRect(shades[3], at + Offset(0f, fold), Size(w, h - fold))
    drawRect(shades[0], at + Offset(cell, cell), Size(w - fold - cell, h - 2 * cell)); drawRect(shades[0], at + Offset(cell, fold), Size(w - 2 * cell, h - fold - cell))
    // The corner, a step at a time.
    for (k in 0 until 4) { drawRect(shades[3], at + Offset(w - fold + k * cell, k * cell), Size(cell, cell)); drawRect(shades[1], at + Offset(w - fold, k * cell), Size(k * cell, cell)) }
    drawRect(shades[3], at + Offset(w - fold, 3 * cell), Size(fold, cell))
    val cw = round(w * 0.5f / cell) * cell; val ch = round(h * 0.42f / cell) * cell; val c = at + Offset(round((w - cw) / 2f / cell) * cell, round(h * 0.4f / cell) * cell)
    drawRect(shades[3], c, Size(cw, ch)); drawRect(shades[1], c + Offset(cell, cell), Size(cw - 2 * cell, ch * 0.5f))
}

private fun ease(x: Float) = 1f - (1f - x.coerceIn(0f, 1f)).let { it * it * it }
