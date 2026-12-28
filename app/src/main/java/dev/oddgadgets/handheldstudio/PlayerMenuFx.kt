package dev.oddgadgets.handheldstudio

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp

/** Whether the page is in sight: false while an intro still covers it. */
val LocalInSight = staticCompositionLocalOf { true }

/**
 * How the Player's menu comes in, timed as the console's own (the owner's start-up disc; the timing only): its icons turn
 * from edge-on to flat one after another, jumping up past their place and settling back.
 */
internal object MenuIn {
    /** One frame of the console, in ms. */
    private const val F = 1000f / 60f
    const val STEP = 2 * F; const val TURN = 19 * F; private const val UP = 12 * F; private const val DOWN = 7 * F
    private fun ease(v: Float) = v.coerceIn(0f, 1f).let { it * it * (3f - 2f * it) }
    /** Until the last of [n] lies flat. */
    fun ms(n: Int) = STEP * (n - 1).coerceAtLeast(0) + TURN + 5 * F
    /** How far icon [k] still has to turn, [t] ms in: 90 degrees to 0. */
    fun turn(k: Int, t: Float) = 90f * (1f - ease((t - STEP * k - 3 * F) / TURN))
    /** Its height: 1 below its place, up to 1 above it, then 0. */
    fun hop(k: Int, t: Float): Float { val e = t - STEP * k; return if (e < UP) 1f - 2f * ease(e / UP) else -1f + ease((e - UP) / DOWN) }
    /** When icon [k] is down. */
    fun lands(k: Int) = STEP * k + UP + DOWN
    fun alpha(k: Int, t: Float) = ((t - STEP * k) / (8 * F)).coerceIn(0f, 1f)
}

/** The [k]th icon of a Player menu that's [t] ms into coming in. */
internal fun Modifier.menuIn(k: Int, t: () -> Float) = graphicsLayer {
    val e = t(); rotationY = MenuIn.turn(k, e); translationY = MenuIn.hop(k, e) * 9.dp.toPx(); alpha = MenuIn.alpha(k, e); cameraDistance = 14f * density }

/** The clock of a menu of [n] icons that comes in when [open]: ms, at its end when it's done or without effects. */
@Composable internal fun menuClock(open: Boolean, n: Int, tick: (Float) -> Unit = {}): State<Float> {
    val extras = LocalExtras.current; val t = remember { mutableFloatStateOf(if (extras && open) 0f else MenuIn.ms(n)) }
    LaunchedEffect(open) { val end = MenuIn.ms(n); var down = 0
        if (open && extras) androidx.compose.animation.core.animate(0f, end, animationSpec = tween(end.toInt(), easing = LinearEasing)) { v, _ -> t.floatValue = v
            // A faint tick for each icon as it drops into place.
            while (down < n && v >= MenuIn.lands(down)) { tick(0.15f + 0.25f * down / n); down++ } } }
    return t
}

/** The same for the bar at the bottom: once, when the page comes in sight (after the intro); turning the phone doesn't replay it. */
@Composable internal fun barClock(n: Int): State<Float> {
    val extras = LocalExtras.current; val seen = LocalInSight.current; var done by rememberSaveable { mutableStateOf(false) }
    val end = MenuIn.ms(n); val t = remember { mutableFloatStateOf(if (done || !extras) end else 0f) }
    LaunchedEffect(seen) { if (!seen || done) return@LaunchedEffect
        if (extras) androidx.compose.animation.core.animate(0f, end, animationSpec = tween(end.toInt(), easing = LinearEasing)) { v, _ -> t.floatValue = v }
        t.floatValue = end; done = true }
    return t
}
