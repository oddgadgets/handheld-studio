package dev.oddgadgets.handheldstudio

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * How anything pressable answers a finger in a console's look, instead of Android's round ripple. Every button, row and
 * photo gets it from [LocalIndication] ([ConsolePress]); only the plain look keeps the ripple.
 * - [Kind.TILES] (Original, Color): it drops a cell at once and its two colours swap; a row or photo gets a frame.
 * - [Kind.BLEND] (Advance, Super): it drops a cell and darkens, and lightens again in steps, as their chips blend.
 * - [Kind.GLASS] (Player): it lights up from the middle and gives a little.
 * - [Kind.SOFT] (3DS): it sinks and springs back (its buttons onto their lip: [CtrControls.sink]).
 * [bare]: only the movement, for what shows the rest itself.
 */
internal data class PressLook(val kind: Kind, val cell: Int, val ink: Color, val bare: Boolean = false) : IndicationNodeFactory {
    enum class Kind { TILES, BLEND, GLASS, SOFT }
    val pixels get() = kind == Kind.TILES || kind == Kind.BLEND
    override fun create(interactionSource: InteractionSource): DelegatableNode = PressNode(this, interactionSource)

    /** The face and the ink of a button [level] (0..1) pressed. */
    fun colors(face: Color, ink: Color, level: Float): Pair<Color, Color> = when {
        level <= 0f || !pixels -> face to ink
        kind == Kind.TILES -> ink to face
        else -> lerp(face, ink, DARK * level) to ink
    }

    companion object {
        /** How dark a pressed thing gets where the console could blend: 4 of 16 steps. */
        const val DARK = 0.25f
        /** A quick tap is still seen this long. */
        const val SEEN = 70L
        fun of(theme: IntroStyle, cell: Int, ink: Color): PressLook? = when (theme) {
            IntroStyle.OFF -> null
            IntroStyle.DMG, IntroStyle.GBC -> PressLook(Kind.TILES, cell, ink)
            IntroStyle.GBA, IntroStyle.SGB -> PressLook(Kind.BLEND, cell, ink)
            IntroStyle.GBP -> PressLook(Kind.GLASS, cell, ink)
            IntroStyle.CTR -> PressLook(Kind.SOFT, cell, ink)
        }
    }
}

/** Follows the presses of [source]: 0 at rest, 1 pressed. A quick tap still goes all the way down. */
internal suspend fun Animatable<Float, AnimationVector1D>.follow(source: InteractionSource, kind: PressLook.Kind) = coroutineScope {
    var up: Job? = null
    source.interactions.collect { when (it) {
        is PressInteraction.Press -> { up?.cancel()
            when (kind) { PressLook.Kind.SOFT -> animateTo(1f, tween(45)); PressLook.Kind.GLASS -> animateTo(1f, tween(60)); else -> snapTo(1f) } }
        is PressInteraction.Release, is PressInteraction.Cancel -> { up?.cancel(); up = launch { when (kind) {
            PressLook.Kind.SOFT -> animateTo(0f, spring(0.32f, 650f))
            PressLook.Kind.GLASS -> animateTo(0f, tween(260))
            PressLook.Kind.TILES -> { delay(PressLook.SEEN); snapTo(0f) }
            PressLook.Kind.BLEND -> { delay(PressLook.SEEN); for (k in 3 downTo 0) { snapTo(k / 4f); delay(33) } }
        } } }
    } }
}

private class PressNode(private val look: PressLook, private val source: InteractionSource) : Modifier.Node(), DrawModifierNode {
    private val level = Animatable(0f)
    private var focused by mutableStateOf(false)

    override fun onAttach() {
        coroutineScope.launch { level.follow(source, look.kind) }
        // With a keyboard or a controller: where you are.
        coroutineScope.launch { var on = 0; source.interactions.collect { if (it is FocusInteraction.Focus) on++ else if (it is FocusInteraction.Unfocus) on--; focused = on > 0 } }
    }

    override fun ContentDrawScope.draw() {
        val v = level.value; val scope = this
        when {
            v == 0f -> drawContent()
            look.pixels -> translate(top = look.cell.toFloat()) {
                if (look.bare) scope.drawContent()
                else if (look.kind == PressLook.Kind.TILES) { scope.drawContent(); scope.frame(look.cell.toFloat()) }
                else { scope.drawContent(); drawRect(look.ink.copy(alpha = PressLook.DARK * v)) }
            }
            look.kind == PressLook.Kind.GLASS -> scale(give(3.dp.toPx() * v)) { scope.drawContent()
                val i = 4.dp.toPx()
                if (size.height > 2 * i) drawRect(Brush.horizontalGradient(listOf(Color.Transparent, GLOW.copy(alpha = 0.2f * v), Color.Transparent)), Offset(0f, i), Size(size.width, size.height - 2 * i), blendMode = BlendMode.Plus) }
            else -> scale(give(6.dp.toPx() * v)) { scope.drawContent() }
        }
        if (focused) frame(if (look.pixels) look.cell.toFloat() else 2.dp.toPx())
    }

    /** The scale at which this is [px] narrower, whatever its size. */
    private fun ContentDrawScope.give(px: Float) = if (size.width <= 0f) 1f else (1f - px / size.width).coerceIn(0.8f, 1.1f)
    private fun ContentDrawScope.frame(w: Float) { if (size.minDimension > 2 * w) drawRect(look.ink, Offset(w / 2f, w / 2f), Size(size.width - w, size.height - w), style = Stroke(w)) }
}

private val GLOW = Color(0xFFDCE6FF)

/** Everything pressable in [content] answers as [theme]'s console would. Inside every [MaterialTheme]: that puts its ripple back. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun ConsolePress(theme: IntroStyle, content: @Composable () -> Unit) {
    val ink = MaterialTheme.colorScheme.onSurface; val cell = LocalScreenGrid.current?.cellPx ?: 4
    val look = remember(theme, ink, cell) { PressLook.of(theme, cell, ink) }
    if (look == null) content() else CompositionLocalProvider(LocalIndication provides look, LocalRippleConfiguration provides null, content = content)
}

/** The same in another window's colours (after a [MaterialTheme] of its own). */
@Composable
internal fun SamePress(was: PressLook?, content: @Composable () -> Unit) {
    if (was == null) { content(); return }
    val ink = MaterialTheme.colorScheme.onSurface
    CompositionLocalProvider(LocalIndication provides remember(was, ink) { was.copy(ink = ink) }, content = content)
}

/** The look's press, for a button that colours itself. */
@Composable internal fun pressLook(): PressLook? = LocalIndication.current as? PressLook

/** How far a pixel look's button on [source] is pressed; 0 in the others, which draw it themselves. */
@Composable internal fun PressLook?.level(source: InteractionSource): Float {
    if (this == null || !pixels) return 0f
    val a = remember(source) { Animatable(0f) }
    LaunchedEffect(source, kind) { a.follow(source, kind) }
    return a.value
}

/** These colours with the button on [source] pressed. */
@Composable internal fun ButtonColors.pressed(source: InteractionSource): ButtonColors {
    val look = pressLook(); val v = look.level(source); if (look == null || v == 0f) return this
    val (face, ink) = look.colors(if (containerColor.alpha < 0.05f) MaterialTheme.colorScheme.surface else containerColor, contentColor, v)
    return copy(containerColor = face, contentColor = ink)
}
