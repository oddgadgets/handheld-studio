package dev.oddgadgets.handheldstudio

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.grid.LazyGridItemScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlin.math.roundToInt

/**
 * How things change place in each look, wherever something moves over: photos and rows closing up after one is gone, the
 * bar that comes while picking, the next photo in the viewer. Original in a few hard steps, Color in more of them,
 * Advance smooth and quick, Super past its place and back, Player a slow glide, 3DS a soft spring.
 */
internal object Moves {
    /** [n] equal steps, the last one there. */
    fun steps(n: Int) = Easing { t -> if (t >= 1f) 1f else kotlin.math.floor(t * n) / n }
    fun <T> spec(look: IntroStyle, enough: T? = null): FiniteAnimationSpec<T> = when (look) {
        IntroStyle.DMG -> tween(240, easing = steps(4))
        IntroStyle.GBC -> tween(220, easing = steps(8))
        IntroStyle.GBA -> tween(200, easing = FastOutSlowInEasing)
        IntroStyle.SGB -> spring(0.62f, 480f, enough)
        IntroStyle.GBP -> tween(360, easing = FastOutSlowInEasing)
        IntroStyle.CTR -> spring(0.68f, 420f, enough)
        IntroStyle.OFF -> tween(220, easing = FastOutSlowInEasing)
    }
    fun look(vm: CamViewModel) = if (vm.gbMode) vm.theme else IntroStyle.OFF
    /** Off with the theme's effects; the plain look keeps its quiet ones. */
    fun on(vm: CamViewModel) = !vm.gbMode || vm.extrasOn
}

/** A photo in a grid: when others go or come, it moves over to its new place. */
@Composable internal fun LazyGridItemScope.movesOver(vm: CamViewModel): Modifier =
    if (Moves.on(vm)) Modifier.animateItem(null, Moves.spec(Moves.look(vm), IntOffset(1, 1)), null) else Modifier
/** The same for a row in a list. */
@Composable internal fun LazyItemScope.movesOver(vm: CamViewModel): Modifier =
    if (Moves.on(vm)) Modifier.animateItem(null, Moves.spec(Moves.look(vm), IntOffset(1, 1)), null) else Modifier

/** A section that gets longer or shorter as options come and go: what's under it moves along, instead of jumping. Cut off at its edge only while it moves. */
@Composable internal fun Modifier.opensUp(vm: CamViewModel): Modifier {
    if (!Moves.on(vm)) return this
    val look = Moves.look(vm); val cell = if (LocalGbLook.current) LocalScreenGrid.current?.cellPx ?: 1 else 1
    val high = remember { Animatable(-1f) }; var full by remember { mutableStateOf(-1) }
    LaunchedEffect(full) { if (full >= 0) { if (high.value < 0f) high.snapTo(full.toFloat()) else if (high.value != full.toFloat()) high.animateTo(full.toFloat(), Moves.spec(look, 1f)) } }
    val moving by remember { derivedStateOf { high.value >= 0f && high.value != full.toFloat() } }
    return (if (moving) clipToBounds() else this).layout { m, c -> val p = m.measure(c); full = p.height
        val h = high.value; val now = if (h < 0f) p.height else if (h == p.height.toFloat()) p.height else ((h / cell).roundToInt() * cell).coerceAtLeast(0)
        layout(p.width, now) { p.place(0, 0) } }
}

/** The bar for what's picked: up from the bottom edge, and down again. [bar] gets what's picked, on its way out what was. */
@Composable internal fun <T> PickSlot(vm: CamViewModel, picked: Set<T>, bar: @Composable (Set<T>) -> Unit) {
    val open = picked.isNotEmpty(); val on = Moves.on(vm); val look = Moves.look(vm)
    val last = remember { arrayOf(picked) }; if (open) last[0] = picked
    val up = remember { Animatable(if (open) 1f else 0f) }
    LaunchedEffect(open) { val to = if (open) 1f else 0f
        if (!on) up.snapTo(to) else if (open) up.animateTo(1f, Moves.spec(look)) else up.animateTo(0f, if (look == IntroStyle.DMG || look == IntroStyle.GBC) tween(140, easing = Moves.steps(4)) else tween(140)) }
    val gone by remember { derivedStateOf { up.value <= 0f } }
    if (!open && (gone || !on)) return
    val cell = if (LocalGbLook.current) LocalScreenGrid.current?.cellPx ?: 1 else 1
    Box(Modifier.clipToBounds().layout { m, c -> val p = m.measure(c)
        // Past its place would leave a gap under it.
        layout(p.width, p.height) { p.place(0, ((1f - up.value.coerceAtMost(1f)) * p.height / cell).roundToInt() * cell) } }
        .then(if (open) Modifier else Modifier.pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() } } })) { bar(last[0]) }
}

/** The viewer's step to the next or previous photo: what was there, which way, and how far along. */
internal class NextPhoto {
    private val at = Animatable(1f)
    /** Set off, not begun: still where it was. */
    private var waits by mutableStateOf(false)
    val far get() = if (waits) 0f else at.value
    suspend fun run(spec: FiniteAnimationSpec<Float>) { at.snapTo(0f); waits = false; at.animateTo(1f, spec) }
    var way by mutableStateOf(0); private set
    var before: ImageBitmap? = null; private set
    /** What a 3D photo's viewer shows now. */
    var stereo: ImageBitmap? = null
    fun go(way: Int, before: ImageBitmap?) { this.before = before; this.way = way; waits = true; turns++ }
    var turns by mutableStateOf(0); private set
    fun done() { before = null; way = 0; waits = false }
}

/**
 * The picture in the viewer as the next one comes: side by side like a strip of film, in whole cells in the pixel looks;
 * Advance blends one into the other in 16 steps, and in Player the block turns round. It starts once the new one is
 * drawn ([there]); until then the old one is still up, but not for long: one that can't be read says so itself.
 */
@Composable internal fun Modifier.nextPhoto(vm: CamViewModel, next: NextPhoto, there: Boolean): Modifier {
    val look = Moves.look(vm); val on = Moves.on(vm)
    LaunchedEffect(next.turns, there) { if (next.way == 0) return@LaunchedEffect
        if (!there) { kotlinx.coroutines.delay(2000); next.done(); return@LaunchedEffect }
        if (on) next.run(when (look) {
            IntroStyle.DMG -> tween(260, easing = Moves.steps(6)); IntroStyle.GBA -> tween(260, easing = Moves.steps(16))
            IntroStyle.GBP -> tween(480, easing = FastOutSlowInEasing); else -> tween(260, easing = FastOutSlowInEasing) })
        next.done() }
    val cell = if (LocalGbLook.current) (LocalScreenGrid.current?.cellPx ?: 1).toFloat() else 1f
    fun ContentDrawScope.old() { next.before?.let { drawImage(it, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()), filterQuality = FilterQuality.Low) } }
    if (next.way == 0) return this
    if (!there) return drawWithContent { if (next.before != null) old() else drawContent() }
    if (!on) return this
    if (look == IntroStyle.GBP) return graphicsLayer { val t = next.far; rotationY = next.way * if (t < 0.5f) -180f * t else 180f * (1f - t); cameraDistance = 14f * density }
        .drawWithContent { if (next.far < 0.5f && next.before != null) old() else drawContent() }
    return clipToBounds().drawWithContent { val t = next.far
        if (look == IntroStyle.GBA) { old(); drawContext.canvas.saveLayer(androidx.compose.ui.geometry.Rect(0f, 0f, size.width, size.height), Paint().also { it.alpha = t }); drawContent(); drawContext.canvas.restore() }
        else { val x = (t * size.width / cell).roundToInt() * cell
            translate(-next.way * x) { this@drawWithContent.old() }; translate(next.way * (size.width - x)) { this@drawWithContent.drawContent() } } }
}
