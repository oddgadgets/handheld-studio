package dev.oddgadgets.handheldstudio

import androidx.compose.ui.graphics.graphicsLayer

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.CompletableDeferred
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.round
import kotlin.math.sin

/**
 * How Combine colors looks (GB mode only). Stored by ordinal: new ones go at the end.
 * Collide: the shots fly out of their tiles, hang close and smash together. Stack: they line up and slide onto
 * each other one by one. Spin in: they circle each other, closing in, and merge.
 */
/** Stored by ordinal: add at the end. */
enum class CombineLook(val label: String) {
    COLLIDE("Collide"), STACK("Stack"), SPIN("Spin in"), OFF("Off"),
    /** Player only: the glass blocks creep together, keep shoving each other back out, jittering, then snap into one. */
    JOSTLE("Jostle"),
    /** 3DS only: prints at different depths, seen from side to side as they line up into one. */
    LAYERS("Layers"),
    /** Pixel looks only: they drop from above and bounce onto a pile, stars flying off at each hit. */
    PILE("Pile up"),
    /** Player only: the blocks slam together, burst into cubes, and those build the new picture ([Burst]). */
    BURST("Burst"),
    /** Pixel looks only: they meet in grey, and the colours wash over it from left to right, as over the name when a Game Boy Color starts. */
    PAINT("Color in"),
    /** 3DS only: one lands, the others punch through it from behind, stretch out at you and swing shut ([Pop]). */
    POP("Pop out");
    companion object { fun shownIn(glass: Boolean, ctr: Boolean) = listOf(COLLIDE) + (if (glass) listOf(BURST, JOSTLE) else if (ctr) listOf(POP, LAYERS) else listOf(PILE, PAINT)) + listOf(STACK, SPIN, OFF) }
}

/**
 * What the pictures look like where they overlap. LIGHT: colour channels, which add up like light (red over green is
 * yellow, all three are the colour picture). DARKEN, LIGHTEN and AVERAGE: a double exposure or HDR. BESIDE and
 * STACKED: a panorama, each picture stops at its own place. FLIP: an animation, one on top of the other.
 */
enum class CombineMix { LIGHT, DARKEN, LIGHTEN, AVERAGE, BESIDE, STACKED, FLIP }

/**
 * A combine playing: [shots] are the source photos, [result] the picture they make. [channels]: each shot's colour
 * channel for [CombineMix.LIGHT] (0 red, 1 green, 2 blue, 3 brightness). [frameMs]: an animation's time per frame.
 * [stays]: on the Library page, where the result waits in the middle until it's kept and then lands on its own spot.
 */
/** The Player look's glass for a red, green and blue shot (channels 0, 1, 2; the grey one stays blue). */
private val SHOT_GLASS = listOf(Color(0xFFFF2030), Color(0xFF20E040), Color(0xFF2848FF))

class Combining(val shots: List<CameraSave.Photo>, val channels: List<Int>, val result: CameraSave.Photo, val look: CombineLook,
                val right: Boolean, val mix: CombineMix, val frameMs: Int = 0, stays: Boolean = false,
                /** A panorama: where each photo goes in the result, in its pixels. */
                val at: List<Pair<Int, Int>>? = null) {
    /** Shot [i]'s own glass in the Player look: only the shots of a colour photo have one. */
    internal fun glass(i: Int) = if (mix == CombineMix.LIGHT) SHOT_GLASS.getOrNull(channels.getOrElse(i) { 3 }) else null
    var stays by mutableStateOf(stays)
    /** Already on its way to the menu. */
    var leaving = false
    val done = CompletableDeferred<Unit>()
    /** The kept result's library id, once it has one. */
    var landOn by mutableStateOf<Long?>(null)
    val landed = CompletableDeferred<Unit>()
    /** How long it plays until it's done (each style has its own length). */
    val ms: Float get() = meetAt(look, shots.size) + MERGE + SHOW + AWAY
}

private const val GATHER = 760f
/** They meet this far down the page. */
private const val MIDDLE = 0.38f
private const val MERGE = 260f
private const val SHOW = 420f
private const val AWAY = 520f
private const val STACK_STEP = 300f
private const val SPIN = 1100f
private const val HANG = 0.58f
private const val HOME = 420f
private const val JOSTLE_MS = 1700f
/** Jostle settles at this part of its time: from here the blocks sit as one until they meet. */
private const val SETTLE = 0.9f
/** When the blocks shove each other back out: further apart at first, quicker and quicker. */
private val SHOVES: List<Float> = buildList { var a = 0f; var gap = 330f; while (a < JOSTLE_MS * SETTLE) { add(a); a += gap; gap = (gap * 0.8f).coerceAtLeast(85f) } }
private fun hash(a: Int, b: Int): Float { var x = a * 73856093 xor b * 19349663; x = x xor (x ushr 13); x *= 1274126177; return ((x ushr 8) and 0xFFFF) / 65535f }

/**
 * Jostle at [e] ms in, block [i]: how far out from where it ends (1 = the ring it came to, 0 = home), a jolt (in block
 * widths) and a jolted turn. Each shove throws them out, then they creep back in; the frame-to-frame jitter and the odd
 * big glitch fade as they give in, and at [SETTLE] it all stops dead.
 */
private fun jostle(e: Float, i: Int): Triple<Float, Offset, Float> {
    val f = (e / JOSTLE_MS).coerceIn(0f, 1f)
    if (f >= SETTLE) return Triple(0f, Offset.Zero, 0f)
    val k = SHOVES.indexOfLast { it <= e }.coerceAtLeast(0)
    val next = SHOVES.getOrElse(k + 1) { JOSTLE_MS * SETTLE }; val p = ((e - SHOVES[k]) / (next - SHOVES[k])).coerceIn(0f, 1f)
    val give = 1f - f / SETTLE
    val out = (give * 0.75f + 0.12f) * (0.45f + 0.9f * (1f - p).let { it * it * it })
    val frame = (e / 40f).toInt(); val big = if (hash(frame, i + 7) > 0.9f) 3f else 1f
    val shake = Offset(hash(frame, i) - 0.5f, hash(frame, i + 3) - 0.5f) * (0.07f * give * big)
    return Triple(out, shake, (hash(frame, i + 11) - 0.5f) * 0.6f * give * big)
}
private const val LAYERS_MS = 1500f
private const val PILE_STEP = 420f
/** Color in: they've met, a breath in grey, then the wash. */
private const val PAINT_MS = 1150f
private const val PAINT_COLS = 16
/** Pile up: a photo hits at this part of its fall, the rest is its bounce. */
private const val PILE_HIT = 0.5f
private const val SQUASH = 110f

/** When they've merged, per look. */
private fun meetAt(look: CombineLook, n: Int) = when (look) {
    CombineLook.STACK -> GATHER + STACK_STEP * n
    CombineLook.SPIN -> GATHER + SPIN
    CombineLook.JOSTLE -> GATHER + JOSTLE_MS
    CombineLook.LAYERS -> GATHER + LAYERS_MS
    CombineLook.PILE -> GATHER + PILE_STEP * n + 120f
    CombineLook.BURST -> GATHER + Burst.MS
    CombineLook.PAINT -> GATHER + PAINT_MS
    CombineLook.POP -> Pop.lasts(n)
    else -> GATHER
}

/**
 * Plays [CamViewModel.combining]: the shots lift out of their tiles, come together the chosen way, showing the real
 * mix wherever they overlap, and flash into the finished picture. That shows a moment, then flies onto the menu's
 * Library item, or, on the Library page, onto its own spot. Whole grid cells; the pictures are never rotated.
 */
/** Pop out: the rims of the red, green, blue and brightness shots. */
private val POP_RIMS = listOf(Color(0xFFFF4A4A), Color(0xFF49E36B), Color(0xFF5B8CFF), Color(0xFFF2F5F8))

@Composable
fun CombineOverlay(vm: CamViewModel, centers: Map<Int, Offset>) {
    val c = vm.combining ?: return
    val cell = (LocalScreenGrid.current?.cellPx ?: 4).toFloat()
    val pal = vm.palette
    val shades = vm.fxShades()
    var origin by remember { mutableStateOf(Offset.Zero) }; var area by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
    var t by remember(c) { mutableFloatStateOf(0f) }
    // Where they leave from: their tiles, wherever those are scrolled to by then.
    val homes = remember(c) { c.shots.map { centers[it.index] }.toTypedArray() }  // null: not on screen, up from the bottom edge
    val gains = c.result.color?.gains
    val pics = remember(c, pal) { c.shots.mapIndexed { i, p ->
        evenPixels(if (c.mix == CombineMix.LIGHT) channelPicture(p, c.channels[i], gains?.getOrNull(c.channels[i]) ?: 1f) else PhotoRenderer.render(p, pal)).asImageBitmap()
    } }
    val merged = remember(c, pal) { if (c.mix == CombineMix.FLIP) pics else listOf(evenPixels(PhotoRenderer.render(c.result, pal)).asImageBitmap()) }
    val grey = remember(merged) { if (c.look == CombineLook.PAINT) greyed(merged[0]) else merged[0] }
    val meet = meetAt(c.look, c.shots.size)
    // On the Library page: when the kept picture sets off for its spot.
    var homeFrom by remember(c) { mutableFloatStateOf(-1f) }
    LaunchedEffect(c) {
        val start = withFrameNanos { it }
        val cues = sortedMapOf<Float, () -> Unit>()
        fun cue(at: Float, f: () -> Unit) { var k = at; while (cues.containsKey(k)) k += 0.01f; cues[k] = f }
        c.shots.indices.forEach { i -> cue(i * 60f) { vm.sendTick(0.2f + 0.1f * i) } }
        when (c.look) {
            CombineLook.STACK -> c.shots.indices.forEach { i -> cue(GATHER + STACK_STEP * (i + 1) - 20f) { vm.sendHit() } }
            CombineLook.PILE -> c.shots.indices.forEach { i -> cue(GATHER + PILE_STEP * (i + PILE_HIT)) { vm.sendHit(); vm.sfx(Sfx.POP) } }
            CombineLook.LAYERS -> for (k in 0 until 6) cue(GATHER + LAYERS_MS * k / 6f) { vm.sendTick(0.2f + 0.1f * k) }
            CombineLook.JOSTLE -> SHOVES.forEachIndexed { k, a -> cue(GATHER + a) { vm.sendTick(0.25f + 0.6f * k / SHOVES.size) } }
            CombineLook.BURST -> { val crash = GATHER + Burst.CRASH; val rows = Burst.grid(c.result.width, c.result.height).second
                cue(GATHER) { vm.sendSwell(Burst.WIND.toLong()) }; for (k in 0 until 4) cue(GATHER + Burst.WIND * k / 4f) { vm.sendTick(0.2f + 0.15f * k) }
                cue(GATHER + Burst.WIND) { vm.sfx(Sfx.SWISH) }
                // The photos behind it are knocked aside.
                cue(crash) { vm.sendHit(); vm.sfx(Sfx.EXPLODE); vm.thump = origin + Offset(area.width / 2f, area.height * MIDDLE) }
                cue(crash + Burst.BLAST) { vm.sfx(Sfx.SWISH) }
                for (k in 0 until rows - 1) cue(crash + Burst.rowIn(k, rows)) { vm.sendTick(0.3f + 0.6f * k / rows) } }
            CombineLook.PAINT -> { cue(GATHER * HANG) { vm.sendSwell((GATHER * (1f - HANG)).toLong()) }; cue(GATHER * 0.8f) { vm.sfx(Sfx.SWISH) }; cue(GATHER) { vm.sendHit() }
                for (k in 0 until PAINT_COLS step 2) cue(GATHER + PAINT_MS * paintAt(k)) { vm.sendTick(0.25f + 0.6f * k / PAINT_COLS) } }
            // The first lands, each next one bursts through it, and they slam shut.
            CombineLook.POP -> { val n = c.shots.size; fun at(t: Float, f: () -> Unit) { cue(Pop.real(t, n), f) }; val here = origin + Offset(area.width / 2f, area.height * MIDDLE)
                at(Pop.RISE) { vm.sfx(Sfx.SWISH) }; at(Pop.LAND - 40f) { vm.sendBonkSoft() }
                at(Pop.hit(1, n) - Pop.CHARGE) { vm.sendSwell(Pop.CHARGE.toLong()) }
                for (i in 1 until n) at(Pop.hit(i, n)) { vm.sendHit(); vm.sfx(if (i == 1) Sfx.EXPLODE else Sfx.POP); if (i == 1) vm.thump = here }
                // The elastic pulling harder and harder until they're in.
                at(Pop.hit(n - 1, n) + Pop.FLIGHT * 0.7f) { vm.sfx(Sfx.SWISH) }; for (i in 1 until n - 1) at(Pop.back(i, n)) { vm.sendTick(0.5f) }
                at(Pop.meet(n) - 200f) { vm.sendSwell(200L) }; at(Pop.meet(n)) { vm.sendBonkSoft(); vm.sfx(Sfx.EXPLODE); vm.thump = here }
                at(Pop.meet(n) + Pop.HOP) { vm.sendTick(0.4f) }; at(Pop.meet(n) + Pop.HOP * 1.6f) { vm.sendTick(0.2f) } }
            CombineLook.SPIN -> { var a = GATHER; var gap = 160f; while (a < meet) { val lv = (a - GATHER) / SPIN; cue(a) { vm.sendTick(0.3f + 0.7f * lv) }; a += gap; gap = (gap * 0.86f).coerceAtLeast(40f) } }
            else -> { cue(GATHER * HANG) { vm.sendSwell((GATHER * (1f - HANG)).toLong()) }; cue(GATHER * 0.8f) { vm.sfx(Sfx.SWISH) } }
        }
        if (c.look != CombineLook.POP) cue(meet) { vm.sendBonkSoft() }
        cue(meet + MERGE) { vm.sfx(Sfx.HEAVENLY) }
        // The same story as every trip to the library: the menu opens and it lands on Library.
        cue(meet + MERGE + SHOW - 220f) { if (!c.stays) { c.leaving = true; vm.askPeek() } }
        cue(meet + MERGE + SHOW) { if (!c.stays) vm.sendLaunch() }
        cue(meet + MERGE + SHOW + AWAY - 80f) { if (!c.stays) vm.sfx(Sfx.LAND) }
        while (true) {
            val now = withFrameNanos { it }
            t = (now - start) / 1_000_000f
            for (i in homes.indices) if (t < i * 60f) centers[c.shots[i].index]?.let { homes[i] = it }
            while (cues.isNotEmpty() && cues.firstKey() <= t) cues.remove(cues.firstKey())!!.invoke()
            if (t < meet + MERGE + SHOW + if (c.stays) 0f else AWAY) continue
            c.done.complete(Unit)
            if (!c.stays) break
            // Waiting for its place in the library, then onto it: a swish, a thud and a squash.
            if (homeFrom < 0f && c.landOn != null) { homeFrom = t; vm.sendLaunch(); cue(t + HOME) { vm.sfx(Sfx.LAND); vm.sendHit() } }
            if (homeFrom >= 0f && t >= homeFrom + HOME + SQUASH) break
        }
        c.landed.complete(Unit)
    }
    Box(Modifier.fillMaxSize().graphicsLayer { translationX = -vm.pageShift }.onGloballyPositioned { origin = it.positionInRoot(); area = it.size }.drawBehind {
        fun snap(v: Float) = fxSnap(v, cell)
        val side = TileSize.on(size)
        val w = snap(side); val h = snap(side * 112f / 128f)
        // Everything by its middle.
        val mid = Offset(size.width / 2f, size.height * MIDDLE)
        val n = c.shots.size
        // A tile's picture and the result keep their own shape; a wide or tall result (a panorama) still fits on screen.
        fun fit(p: CameraSave.Photo) = minOf(w / p.width, h / p.height).let { Size(p.width * it, p.height * it) }
        val scale = minOf(w / 128f, size.width * 0.9f / c.result.width, size.height * 0.5f / c.result.height)
        val whole = Size(c.result.width * scale, c.result.height * scale)
        val join = c.mix == CombineMix.BESIDE || c.mix == CombineMix.STACKED
        fun end(p: CameraSave.Photo) = if (join) Size(p.width * scale, p.height * scale) else whole
        // Where each one ends: all on the middle, or its own part of the panorama.
        fun target(i: Int): Offset {
            if (!join) return mid
            val (x, y) = c.at?.getOrNull(i) ?: Merge.places(c.shots.map { it.width to it.height }, c.mix == CombineMix.STACKED).at[i]
            val e = end(c.shots[i])
            return mid - Offset(whole.width / 2f, whole.height / 2f) + Offset(x * scale + e.width / 2f, y * scale + e.height / 2f)
        }
        // Burst: to a ring round where they crash (a panorama's pieces along it), back a little, and in.
        fun burstAt(i: Int, e: Float): Offset {
            val a = 2 * PI.toFloat() * i / n - PI.toFloat() / 2f; val k = i - (n - 1) / 2f
            val dir = if (!join) Offset(cos(a), sin(a) * 0.8f) * (minOf(w * 0.95f, (size.width - w) / 2f)) else if (c.mix == CombineMix.BESIDE) Offset(k * w * 0.45f, 0f) else Offset(0f, k * h * 0.45f)
            return target(i) + dir * Burst.out(e, if (join) 0f else 0.55f)
        }
        val crashed = t - GATHER - Burst.CRASH
        if (c.look == CombineLook.POP) {
            if (t < meet) drawPop(t, pics, List(n) { homes[it]?.let { h -> h - origin } ?: Offset(mid.x, size.height + h) }, List(n) { target(it) - mid }, c.shots.map { end(it) }, c.mix == CombineMix.LIGHT,
                List(n) { i -> if (c.mix == CombineMix.LIGHT) POP_RIMS[c.channels[i].coerceIn(0, 3)] else shades[1 + i % 2] }, merged[0], mid, whole, w, vm.popSwing)
        } else if (c.look == CombineLook.PAINT && t >= GATHER) {
            if (t < meet + MERGE * 0.4f) { val s = Size(snap(whole.width), snap(whole.height)); drawPainted(grey, merged[0], Offset(snap(mid.x - s.width / 2f), snap(mid.y - s.height / 2f)), s, (t - GATHER) / PAINT_MS) }
        } else if (c.look == CombineLook.BURST && crashed >= 0f) {
            if (t < meet + MERGE * 0.4f) drawBurst(crashed, pics, List(n, c::glass),
                List(n) { burstAt(it, Burst.CRASH) }, if (join) end(c.shots[0]) else Size(w, h), merged[0], Burst.grid(c.result.width, c.result.height), mid, whole)
        } else if (t < meet + MERGE * 0.4f) {
            // Pile up: a shelf slides in under where they land, so the pile lies on something; it drops away once they're one.
            if (c.look == CombineLook.PILE) {
                val wide = snap(maxOf(whole.width, w) * 1.3f); val thick = 3 * cell; val top = snap(mid.y + whole.height / 2f)
                val x = snap(mid.x - wide / 2f) - snap((1f - ((t - GATHER * 0.4f) / (GATHER * 0.6f)).coerceIn(0f, 1f)).let { it * it } * (size.width / 2f + wide))
                val fall = ((t - meet) / (MERGE * 0.4f)).coerceIn(0f, 1f).let { snap(it * it * size.height * 0.6f) }
                fxRect(shades[3], Offset(x + cell, top + thick + fall), Size(wide, cell), cell)
                fxRect(shades[3], Offset(x, top + fall), Size(wide, thick), cell)
                fxRect(shades[1], Offset(x + cell, top + fall + cell), Size(wide - 2 * cell, cell), cell)
            }
            val places = c.shots.mapIndexed { i, p ->
                val from = homes[i]?.let { it - origin } ?: Offset(mid.x, size.height + h)
                val to = target(i)
                // Each leaves a beat after the one before, and they all get there together.
                val g = ((t - i * 60f) / (GATHER - i * 60f)).coerceIn(0f, 1f)
                val small = fit(p); val big = end(p)
                fun sized(f: Float) = FxLook.sized(f).let { Size(small.width + (big.width - small.width) * it, small.height + (big.height - small.height) * it) }
                when (c.look) {
                    CombineLook.STACK -> {
                        // A row above the middle, then one by one onto the middle.
                        val step = minOf(w + 4 * cell, (size.width - w) / (n - 1).coerceAtLeast(1))
                        val slot = mid + Offset((i - (n - 1) / 2f) * step, -h - 10 * cell)
                        val s = ((t - GATHER - STACK_STEP * i) / STACK_STEP).coerceIn(0f, 1f)
                        if (s <= 0f) (lerp(from, slot, ease(g)) - Offset(0f, sin(PI.toFloat() * ease(g)) * 8 * cell)) to small
                        else (lerp(slot, to, s * s) - Offset(0f, sin(PI.toFloat() * s) * 6 * cell)) to sized(s)
                    }
                    CombineLook.SPIN -> {
                        // Out to a ring round the middle, then round and round, closing in faster and faster.
                        val f = ((t - GATHER) / SPIN).coerceIn(0f, 1f)
                        val r = minOf(w * 0.9f + 6 * cell, (size.width - w) / 2f) * (1f - f * f)
                        val a = 2 * PI.toFloat() * (i / n.toFloat() + 1.75f * f * f)
                        val ring = lerp(mid, to, f * f) + Offset(r * cos(a), r * sin(a) * 0.8f)
                        (if (t < GATHER) lerp(from, ring, ease(g)) else ring) to sized(f * f)
                    }
                    CombineLook.LAYERS -> {
                        // One behind the other, the front ones bigger; looked at from side to side, the near ones move the
                        // most. The depth goes out of them until they're one.
                        val f = ((t - GATHER) / LAYERS_MS).coerceIn(0f, 1f); val left = (1f - f) * (1f - f) * (1f + 2f * f)
                        val deep = if (n < 2) 0f else (i - (n - 1) / 2f) * 2f / (n - 1)
                        val sway = cos(f * 2.5f * PI.toFloat()) * left
                        val seat = to + Offset(deep * w * 0.55f * sway, -deep * h * 0.42f * left)
                        val s = 1f + 0.24f * deep * left
                        (if (t < GATHER) lerp(from, seat, ease(g)) else seat) to sized(if (t < GATHER) ease(g) else 1f).let { Size(it.width * (if (t < GATHER) 1f + (s - 1f) * ease(g) else s), it.height * (if (t < GATHER) 1f + (s - 1f) * ease(g) else s)) }
                    }
                    CombineLook.PILE -> {
                        // Tossed up off the screen, then down one by one: a hit, a squash, a bounce.
                        val s = ((t - GATHER) / PILE_STEP - i)
                        val slot = to + if (join) Offset.Zero else Offset(((i * 5) % 3 - 1) * 3 * cell, -i * 2 * cell) * (1f - ((t - meet + 120f) / 120f).coerceIn(0f, 1f))
                        if (s <= 0f) lerp(from, Offset(mid.x + (i - (n - 1) / 2f) * w * 0.4f, -h), g * g) to small
                        else if (s < PILE_HIT) { val q = s / PILE_HIT; Offset(slot.x, -h + (slot.y + h) * q * q) to sized(1f) }
                        else { val q = ((s - PILE_HIT) / (1f - PILE_HIT)).coerceIn(0f, 1f); val hit = (1f - q / 0.25f).coerceIn(0f, 1f); val z = sized(1f)
                            slot - Offset(0f, h * 0.22f * sin(PI.toFloat() * ((q - 0.2f) / 0.8f).coerceIn(0f, 1f)) - z.height * 0.09f * hit) to Size(z.width * (1f + 0.12f * hit), z.height * (1f - 0.18f * hit)) }
                    }
                    CombineLook.BURST -> (if (t < GATHER) lerp(from, burstAt(i, 0f), ease(g)) else burstAt(i, t - GATHER)) to small
                    CombineLook.JOSTLE -> {
                        // To a ring round where they end, then the shoving: in, thrown out, in again, until they give in.
                        val a = 2 * PI.toFloat() * i / n - PI.toFloat() / 2f
                        val dir = if (join) Offset((i - (n - 1) / 2f) * 0.5f, 0f) else Offset(cos(a), sin(a) * 0.8f)
                        val ring = to + dir * (w * 0.8f)
                        if (t < GATHER) lerp(from, ring, ease(g)) to sized(ease(g) * 0.85f)
                        else { val (out, shake, _) = jostle(t - GATHER, i); (to + dir * (w * 0.8f * out) + shake * w) to sized(1f - 0.15f * out) }
                    }
                    else -> {
                        // Up close first, overlapping at the corners; they pull back a little and smash together.
                        val a = 2 * PI.toFloat() * i / n - PI.toFloat() / 2f
                        // Panorama pieces pull apart along the panorama, in their own order.
                        val out = (i - (n - 1) / 2f) * 0.45f
                        val near = to + if (join) (if (c.mix == CombineMix.BESIDE) Offset(out * w, (if (i % 2 == 0) -0.1f else 0.1f) * h) else Offset((if (i % 2 == 0) -0.1f else 0.1f) * w, out * h))
                            else Offset(cos(a) * w * 0.42f, sin(a) * h * 0.42f)
                        val k = g / HANG
                        if (k < 1f) quadTo(from, Offset((from.x + near.x) / 2f, minOf(from.y, near.y) - 12 * cell), near, ease(k)) to small
                        else { val q = (g - HANG) / (1f - HANG); val f = q * q * (2.7f * q - 1.7f); Offset(near.x + (to.x - near.x) * f, near.y + (to.y - near.y) * f) to sized(q * q) }
                    }
                }
            }
            // Player: each shot is a glass block, turning a little as it flies (they meet in the flash).
            if (FxLook.glass) places.forEachIndexed { i, (at, sz) -> val q = (t / 1000f + i * 0.37f) * 2f * PI.toFloat()
                // Jostle: jolted about as they shove, square to the screen once they've given in.
                val jolt = if (c.look == CombineLook.JOSTLE && t >= GATHER) jostle(t - GATHER, i).third else 0f
                val calm = if (c.look == CombineLook.JOSTLE) (1f - (t - GATHER) / (JOSTLE_MS * SETTLE)).coerceIn(0f, 1f) else 1f
                // Copies of the shots: each leaves its tile as the bare picture and grows its glass on the way.
                val grow = (t / (GATHER * 0.4f)).coerceIn(0f, 1f)
                drawGlassCube(pics[i], 0, 0, pics[i].width, pics[i].height, at, sz.width, sz.height, (0.25f * sin(q) * calm + jolt) * grow, (0.35f * cos(q * 0.8f) * calm - jolt * 0.7f) * grow, 1f, glass = grow,
                    // A colour photo's shots in glass of their own colour, so the mix reads at a glance.
                    tint = c.glass(i)) }
            else drawMix(c.mix, c.channels, pics, places.map { (at, sz) ->
                val sw = snap(sz.width).coerceAtLeast(cell); val sh = snap(sz.height).coerceAtLeast(cell)
                Offset(snap(at.x - sw / 2f), snap(at.y - sh / 2f)) to Size(sw, sh)
            }, cell, shades,
                // Advance: they turn over and over as they circle in, and are upright as they meet.
                turn = if (c.look == CombineLook.SPIN && FxLook.turns) 720f * ((t - GATHER) / SPIN).coerceIn(0f, 1f).let { it * it } else 0f)
            if (c.look == CombineLook.PILE) for (i in 0 until n) { val q = (t - GATHER - PILE_STEP * (i + PILE_HIT)) / 520f; if (q !in 0f..1f) continue
                for (k in 0 until 6) { val a = PI.toFloat() * (1.05f + 0.9f * k / 5f); val d = w * 0.95f * q * (2f - q)
                    if (q < 0.75f || (q * 40).toInt() % 2 == 0) pixelStar(target(i) + Offset(cos(a) * d, sin(a) * d * 0.8f + h * 0.9f * q * q), cell) } }
        }
        val e = t - meet
        if (e < 0f) return@drawBehind
        // The flash, and blocks bursting out of the meeting point.
        val fw = snap(whole.width) + 8 * cell; val fh = snap(whole.height) + 8 * cell
        // Player, colour shots: red, green and blue light adding up, a white bloom that swells and fades.
        val bloom = FxLook.glass && c.mix == CombineMix.LIGHT
        if (bloom && e < MERGE * 1.8f) { val q = e / (MERGE * 1.8f); val r = maxOf(fw, fh) * (0.55f + 0.6f * q)
            drawCircle(androidx.compose.ui.graphics.Brush.radialGradient(0f to Color.White.copy(alpha = (1f - q) * (1f - q)), 0.45f to Color.White.copy(alpha = 0.7f * (1f - q) * (1f - q)), 1f to Color.Transparent, center = mid, radius = r), r, mid)
            if (e < MERGE * 0.5f) drawRect(Color.White.copy(alpha = 1f - e / (MERGE * 0.5f)), Offset(mid.x - fw / 2f, mid.y - fh / 2f), Size(fw, fh)) }
        else if (e < MERGE && c.look != CombineLook.POP) fxRect(shades[0].copy(alpha = 0.9f * (1f - e / MERGE)), Offset(snap(mid.x - fw / 2f), snap(mid.y - fh / 2f)), Size(fw, fh), cell)
        val f = (e / 520f).coerceIn(0f, 1f)
        if (f < 1f && c.look != CombineLook.BURST && c.look != CombineLook.POP) for (k in 0 until 16) {
            val a = 2 * PI * k / 16
            val d = (1f - (1f - f) * (1f - f)) * (w * 0.75f + 18 * cell)
            val z = if (k % 2 == 0) 2 * cell else cell
            val tint = if (c.mix != CombineMix.LIGHT) shades[1 + k % 3] else when (k % 3) { 0 -> Color(0xFFE04040); 1 -> Color(0xFF40C040); else -> Color(0xFF4060E0) }
            val at = Offset(snap(mid.x + (d * cos(a)).toFloat()), snap(mid.y + (d * sin(a) * 0.85).toFloat()))
            // Player: little glass blocks of the colours, tumbling out.
            if (FxLook.glass) drawGlassCube(null, 0, 0, 0, 0, at, z * 2.2f, z * 2.2f, f * 4f + k, f * 3f - k, 1f - f, glass = 0.9f, tint = if (c.mix == CombineMix.LIGHT) SHOT_GLASS[k % 3] else null)
            else fxDot(tint.copy(alpha = 1f - f), at, z)
        }
        // The finished picture: pops in (a squash in whole cells), shows, then goes to the library.
        val show = e - if (c.look == CombineLook.POP) 0f else MERGE * 0.4f
        if (show < 0f) return@drawBehind
        val pop = if (show < 160f && c.look != CombineLook.POP) sin(PI.toFloat() * show / 160f) else 0f
        var at = mid; var kx = 1f + 0.12f * pop; var ky = 1f - 0.12f * pop; var sz = whole; var sink = 0f
        if (c.stays) {
            if (homeFrom >= 0f) {
                // Onto its own spot; if that's scrolled away, up off the top (new ones come first).
                val spot = vm.library.indexOfFirst { it.id == c.landOn }.takeIf { it >= 0 }?.let { centers[CameraSave.LIBRARY_BASE + it] }?.let { it - origin }
                    ?.takeIf { it.y > 0f && it.y < size.height }
                val g = ((t - homeFrom) / HOME).coerceIn(0f, 1f); val gg = g * g
                val to = spot ?: Offset(mid.x, -h)
                at = quadTo(mid, Offset((mid.x + to.x) / 2f, minOf(mid.y, to.y) - h * 0.6f), to, gg)
                val small = fit(c.result); val sg = FxLook.sized(gg); sz = Size(whole.width + (small.width - whole.width) * sg, whole.height + (small.height - whole.height) * sg)
                val hit = ((t - homeFrom - HOME) / SQUASH)
                if (hit in 0f..1f) { val q = sin(PI.toFloat() * hit); kx = 1f + 0.12f * q; ky = 1f - 0.16f * q; sink = sz.height * 0.08f * q }
            }
        } else {
            val away = ((e - MERGE - SHOW) / AWAY).coerceIn(0f, 1f)
            if (away > 0f) {
                val exit = vm.libraryAt()?.let { it - origin } ?: Offset(if (c.right) size.width + w else -w, size.height * 0.2f)
                at = quadTo(mid, Offset(mid.x, minOf(mid.y, exit.y) - 14 * cell), exit, away * away)
                kx = 1f - 0.8f * FxLook.sized(away); ky = kx
            }
        }
        val ww = snap(sz.width * kx).coerceAtLeast(4 * cell); val hh = snap(sz.height * ky).coerceAtLeast(3 * cell)
        val p = Offset(snap(at.x - ww / 2f), snap(at.y - hh / 2f + sink))
        val pic = merged[if (merged.size > 1) (show / c.frameMs.coerceAtLeast(60)).toInt() % merged.size else 0]
        if (FxLook.glass) drawGlassCube(pic, 0, 0, pic.width, pic.height, Offset(p.x + ww / 2f, p.y + hh / 2f), ww, hh, 0.12f, 0.22f + 0.3f * pop, 1f)
        else if (FxLook.soft) softPrint(pic, p, Size(ww, hh))
        else { drawRect(shades[3].copy(alpha = 0.35f), p + Offset(2 * cell, 2 * cell), Size(ww, hh)); drawPic(pic, p, Size(ww, hh)) }
    })
}

/**
 * A combined picture coming apart, the other way round from [Combining]: [parts] leave the spot it had ([from], root
 * coordinates) for their own ([ids] in the library). [channels] as in [Combining] (colour shots), else empty.
 */
class Splitting(val parts: List<CameraSave.Photo>, val channels: List<Int>, val ids: List<Long>, val whole: CameraSave.Photo, val from: Offset)

private const val SPLIT_SHAKE = 300f
private const val SPLIT_FLY = 480f
private const val SPLIT_NEXT = 90f

@Composable
fun SplitOverlay(vm: CamViewModel, centers: Map<Int, Offset>) {
    val s = vm.splitting ?: return
    val cell = (LocalScreenGrid.current?.cellPx ?: 4).toFloat()
    val pal = vm.palette
    val shades = vm.fxShades()
    var origin by remember { mutableStateOf(Offset.Zero) }
    var t by remember(s) { mutableFloatStateOf(0f) }
    var home by remember(s) { mutableStateOf(emptySet<Int>()) }
    val light = s.channels.isNotEmpty()
    val gains = s.whole.color?.gains
    val pics = remember(s, pal) { s.parts.mapIndexed { i, p ->
        evenPixels(if (light) channelPicture(p, s.channels[i], gains?.getOrNull(s.channels[i]) ?: 1f) else PhotoRenderer.render(p, pal)).asImageBitmap()
    } }
    val whole = remember(s, pal) { evenPixels(PhotoRenderer.render(s.whole, pal)).asImageBitmap() }
    LaunchedEffect(s) {
        val start = withFrameNanos { it }
        var next = 0; var tick = 0f; var out = false
        while (next < s.parts.size) {
            t = (withFrameNanos { it } - start) / 1e6f
            if (t < SPLIT_SHAKE && t >= tick) { vm.sendTick(0.2f + 0.6f * t / SPLIT_SHAKE); tick += 60f }
            if (!out && t >= SPLIT_SHAKE) { out = true; vm.sfx(Sfx.POP); vm.sendLaunch() }
            // Its tile takes over as each one lands; the picture stays a moment until that's drawn.
            while (next < s.parts.size && t >= SPLIT_SHAKE + next * SPLIT_NEXT + SPLIT_FLY) { vm.arrivals.remove(s.ids[next]); vm.sfx(Sfx.LAND); vm.sendTick(0.5f); next++ }
            home = (0 until s.parts.size).filterTo(HashSet()) { t >= SPLIT_SHAKE + it * SPLIT_NEXT + SPLIT_FLY + 50f }
        }
        kotlinx.coroutines.delay(60)
        vm.splitDone(s)
    }
    Box(Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInRoot() }.drawBehind {
        fun snap(v: Float) = fxSnap(v, cell)
        val w = TileSize.on(size); val h = w * 112f / 128f
        fun fit(p: CameraSave.Photo) = minOf(w / p.width, h / p.height).let { Size(p.width * it, p.height * it) }
        val from = s.from - origin
        if (t < SPLIT_SHAKE) {
            // Trembles harder and harder, until it bursts.
            val by = if ((t / 40f).toInt() % 2 == 0) cell else -cell
            val z = fit(s.whole); val at = Offset(snap(from.x - z.width / 2f) + if (t > 60f) by * (1 + (t / 160f).toInt()) else 0f, snap(from.y - z.height / 2f))
            drawPic(whole, at, z)
            return@drawBehind
        }
        val left = s.parts.indices.filter { it !in home }
        val at = left.map { i ->
            val to = vm.library.indexOfFirst { it.id == s.ids[i] }.takeIf { it >= 0 }?.let { centers[CameraSave.LIBRARY_BASE + it] }?.let { it - origin } ?: Offset(from.x, size.height + h)
            val f = ease((t - SPLIT_SHAKE - i * SPLIT_NEXT) / SPLIT_FLY)
            val p = quadTo(from, Offset((from.x + to.x) / 2f, minOf(from.y, to.y) - h * 0.7f), to, f); val z = fit(s.parts[i])
            Offset(snap(p.x - z.width / 2f), snap(p.y - z.height / 2f)) to z
        }
        // Colour shots still show the colours they make where they lie over each other.
        // Player: each shot leaves in its own coloured glass block.
        if (FxLook.glass) left.forEachIndexed { j, i -> val (o, z) = at[j]
            drawGlassCube(pics[i], 0, 0, pics[i].width, pics[i].height, o + Offset(z.width / 2f, z.height / 2f), z.width, z.height, 0.2f * sin(t / 300f + i), 0.3f * cos(t / 380f + i), 1f,
                tint = SHOT_GLASS.getOrNull(s.channels.getOrElse(i) { 3 })) }
        else drawMix(if (light) CombineMix.LIGHT else CombineMix.FLIP, left.map { s.channels.getOrElse(it) { 0 } }, left.map { pics[it] }, at, cell, shades)
        if (t < SPLIT_SHAKE + 90f) drawRect(shades[0].copy(alpha = 1f - (t - SPLIT_SHAKE) / 90f), Offset(snap(from.x - w / 2f) - 2 * cell, snap(from.y - h / 2f) - 2 * cell), Size(snap(w) + 4 * cell, snap(h) + 4 * cell))
    })
}

/** The shots where they are now (top-left and size), mixed for real wherever they overlap. */
private fun DrawScope.drawMix(mix: CombineMix, channels: List<Int>, pics: List<ImageBitmap>, places: List<Pair<Offset, Size>>, cell: Float, shades: List<Color>, turn: Float = 0f) {
    fun spun(i: Int, draw: DrawScope.() -> Unit) { val (at, sz) = places[i]; if (turn == 0f) draw() else rotate(turn, at + Offset(sz.width / 2f, sz.height / 2f)) { draw() } }
    // 3DS: each shot on its print's white paper, as every 3DS photo is; the pictures still mix where they overlap.
    if (FxLook.soft) places.forEach { (at, sz) -> val b = sz.width * 0.045f; softPaper(at - Offset(b, b), Size(sz.width + 2 * b, sz.height + 2 * b)) }
    else places.forEachIndexed { i, (at, sz) -> spun(i) { drawRect(shades[3].copy(alpha = 0.25f), at + Offset(2 * cell, 2 * cell), sz) } }
    drawIntoCanvas { it.saveLayer(androidx.compose.ui.geometry.Rect(Offset.Zero, size), Paint()) }
    when (mix) {
        CombineMix.LIGHT -> {
            // Light adds up on black; the brightness shot then sets how light it is and keeps the colours.
            places.forEachIndexed { i, (at, sz) -> spun(i) { drawRect(Color.Black, at, sz) } }
            val order = pics.indices.sortedBy { channels[it] == 3 }
            for (i in order) spun(i) { drawPic(pics[i], places[i].first, places[i].second, if (channels[i] == 3) BlendMode.Luminosity else BlendMode.Plus) }
        }
        CombineMix.DARKEN -> pics.forEachIndexed { i, p -> spun(i) { drawPic(p, places[i].first, places[i].second, BlendMode.Darken) } }
        CombineMix.LIGHTEN -> pics.forEachIndexed { i, p -> spun(i) { drawPic(p, places[i].first, places[i].second, BlendMode.Lighten) } }
        CombineMix.AVERAGE -> pics.forEachIndexed { i, p ->
            // Full where there's nothing yet, its share where there is.
            spun(i) { drawPic(p, places[i].first, places[i].second, BlendMode.DstOver) }
            if (i > 0) spun(i) { drawPic(p, places[i].first, places[i].second, BlendMode.SrcAtop, 1f / (i + 1)) }
        }
        else -> pics.forEachIndexed { i, p -> spun(i) { drawPic(p, places[i].first, places[i].second) } }
    }
    drawIntoCanvas { it.restore() }
}

/** Color in: when column [k] starts to change (0..1 of its time). */
private fun paintAt(k: Int) = 0.16f + 0.52f * k / PAINT_COLS
/** Four greys, by brightness: a colour picture before its colours. */
private fun greyed(pic: ImageBitmap): ImageBitmap { val b = pic.asAndroidBitmap(); val px = IntArray(b.width * b.height); b.getPixels(px, 0, b.width, 0, 0, b.width, b.height)
    for (i in px.indices) { val c = px[i]; val l = ((c shr 16 and 255) * 77 + (c shr 8 and 255) * 150 + (c and 255) * 29) shr 8; val g = (l + 42) / 85 * 85; px[i] = 0xFF000000.toInt() or (g shl 16) or (g shl 8) or g }
    return android.graphics.Bitmap.createBitmap(px, b.width, b.height, android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap() }
/** Color in at [p] (0..1): each column of tiles runs through the colours of the console's own start-up name, then has its real ones. */
private fun DrawScope.drawPainted(grey: ImageBitmap, real: ImageBitmap, at: Offset, sz: Size, p: Float) {
    for (k in 0 until PAINT_COLS) { val stage = ((p - paintAt(k)) / 0.075f).let { if (it < 0f) -1 else it.toInt() }
        val sx = grey.width * k / PAINT_COLS; val sw = grey.width * (k + 1) / PAINT_COLS - sx; val x = (sz.width * k / PAINT_COLS).toInt(); val w = (sz.width * (k + 1) / PAINT_COLS).toInt() - x
        drawImage(if (stage >= GBC_WAVE.size) real else grey, IntOffset(sx, 0), IntSize(sw, grey.height), IntOffset(at.x.toInt() + x, at.y.toInt()), IntSize(w, sz.height.toInt()), filterQuality = FilterQuality.Low,
            colorFilter = GBC_WAVE.getOrNull(stage)?.let { androidx.compose.ui.graphics.ColorFilter.tint(it, BlendMode.Multiply) }) }
}
private fun DrawScope.drawPic(pic: ImageBitmap, at: Offset, sz: Size, blend: BlendMode = BlendMode.SrcOver, alpha: Float = 1f) {
    drawImage(pic, IntOffset.Zero, IntSize(pic.width, pic.height), IntOffset(at.x.toInt(), at.y.toInt()), IntSize(sz.width.toInt(), sz.height.toInt()),
        alpha = alpha, filterQuality = FilterQuality.Low, blendMode = blend)
}

/** A shot as the light its channel gives (0 red, 1 green, 2 blue; 3 = brightness, in grey), the way [ColorCombine.combine] adds it. */
private fun channelPicture(p: CameraSave.Photo, channel: Int, gain: Float): android.graphics.Bitmap {
    val px = IntArray(p.width * p.height) { i ->
        val v = ((3 - (p.pixels[i].toInt() and 3)) * 85 * gain).toInt().coerceIn(0, 255)
        (0xFF shl 24) or if (channel == 3) v * 0x010101 else v shl (16 - 8 * channel)
    }
    return android.graphics.Bitmap.createBitmap(px, p.width, p.height, android.graphics.Bitmap.Config.ARGB_8888)
}

private fun lerp(a: Offset, b: Offset, f: Float) = Offset(a.x + (b.x - a.x) * f, a.y + (b.y - a.y) * f)
private fun quadTo(a: Offset, c: Offset, b: Offset, f: Float): Offset {
    val u = 1f - f
    return Offset(u * u * a.x + 2 * u * f * c.x + f * f * b.x, u * u * a.y + 2 * u * f * c.y + f * f * b.y)
}
