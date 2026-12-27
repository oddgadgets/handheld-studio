package dev.vibribbonee.camdump

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** How long a photo stays. */
private const val SLIDE_MS = 5000L

/** What a slide shows: its pictures (an animation's or a wiggle's; one for a still) and how long each lasts. */
private class Slide(val pics: List<ImageBitmap>, val ms: Long)

private suspend fun CamViewModel.slide(p: CameraSave.Photo): Slide? = runCatching {
    p.stereo?.let { f -> return@runCatching stereoShown(f)?.let { l -> Slide(l.map { it.asImageBitmap() }, Wiggle.step(l.size).toLong()) } }
    withContext(Dispatchers.Default) { turnOf(p).let { t -> Slide(p.stills.map { exportBitmap(it, t).asImageBitmap() }, p.frameMs.coerceAtLeast(60).toLong()) } }
}.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }.getOrNull()

/**
 * [photos] one after another over the whole screen, from [first] on and round again: a tap ends it, on the photo that's
 * showing ([onEnd]), a swipe goes on or back. They fade out and in, in the steps the console has: four on a Game Boy.
 */
@Composable
internal fun SlideShow(vm: CamViewModel, photos: List<CameraSave.Photo>, first: CameraSave.Photo, onEnd: (CameraSave.Photo) -> Unit) {
    var at by remember { mutableIntStateOf(photos.indexOfFirst { it.index == first.index }.coerceAtLeast(0)) }
    // The one showing and the next, made ahead.
    val made = remember { mutableStateMapOf<Int, Slide?>() }
    val fade = remember { Animatable(0f) }
    var turn by remember { mutableIntStateOf(0) }
    fun step(d: Int) { at = (at + d + photos.size) % photos.size }
    fun end() { vm.sfx(Sfx.CLOSE); onEnd(photos[at]) }
    val steps = when { !vm.gbMode -> 0; vm.introStyle in listOf(IntroStyle.DMG, IntroStyle.GBC) -> 4; vm.introStyle in listOf(IntroStyle.SGB, IntroStyle.GBA) -> 15; else -> 0 }
    LaunchedEffect(at) {
        fade.snapTo(0f); val next = (at + 1) % photos.size
        made.keys.filter { it != at && it != next }.forEach { made.remove(it) }
        if (made[at] == null) made[at] = vm.slide(photos[at])
        val s = made[at]
        if (s == null) { delay(600); if (photos.size > 1) step(1); return@LaunchedEffect }   // one that can't be read (its card is out)
        fade.animateTo(1f, tween(350, easing = LinearEasing))
        val t0 = android.os.SystemClock.uptimeMillis()
        if (made[next] == null) made[next] = vm.slide(photos[next])
        delay((SLIDE_MS - (android.os.SystemClock.uptimeMillis() - t0)).coerceAtLeast(0))
        fade.animateTo(0f, tween(350, easing = LinearEasing)); step(1)
    }
    val s = made[at]
    LaunchedEffect(s) { turn = 0; if (s != null && s.pics.size > 1) while (true) { delay(s.ms); turn++ } }
    Dialog(::end, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val view = LocalView.current
        DisposableEffect(view) {
            view.keepScreenOn = true
            // Nothing but the photo: the phone's bars go, and come back with a swipe from the edge.
            (view.parent as? androidx.compose.ui.window.DialogWindowProvider)?.window?.let { w ->
                WindowCompat.getInsetsController(w, view).run { systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE; hide(WindowInsetsCompat.Type.systemBars()) } }
            onDispose { view.keepScreenOn = false }
        }
        var swept = 0f
        Box(Modifier.fillMaxSize().background(Color.Black)
            .pointerInput(Unit) { detectTapGestures { end() } }
            .pointerInput(Unit) { detectHorizontalDragGestures(onDragStart = { swept = 0f }, onDragEnd = { if (kotlin.math.abs(swept) > 60.dp.toPx()) { vm.sfx(Sfx.SWISH); step(if (swept < 0) 1 else -1) } }) { _, d -> swept += d } },
            contentAlignment = Alignment.Center) {
            s?.let { Image(it.pics[turn % it.pics.size], photos[at].title, Modifier.fillMaxSize().graphicsLayer { alpha = if (steps == 0) fade.value else kotlin.math.round(fade.value * steps) / steps },
                contentScale = ContentScale.Fit, filterQuality = FilterQuality.Low) }
        }
    }
}
