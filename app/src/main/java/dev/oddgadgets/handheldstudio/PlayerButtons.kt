package dev.oddgadgets.handheldstudio

import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.setProgress
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.indication
import androidx.compose.runtime.remember
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonElevation
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp

/**
 * Every button in the app goes through these two, so each look can draw its own. In the Player look they are the
 * console's metal buttons: a dark outline, a light frame, a fill that glows brightest in the middle with a faint grid
 * across it, white text. Filled buttons (the main action) are gold, outlined ones grey. One given the error colour (it
 * deletes something) is red in every look. Elsewhere they are the usual
 * Material buttons, unchanged.
 */
@Composable
fun AppButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, shape: Shape = btnShape(),
              colors: ButtonColors = ButtonDefaults.buttonColors(), elevation: ButtonElevation? = ButtonDefaults.buttonElevation(),
              border: BorderStroke? = null, contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
              interactionSource: MutableInteractionSource? = null, content: @Composable RowScope.() -> Unit) {
    val src = interactionSource ?: remember { MutableInteractionSource() }
    if (LocalPlayerLook.current) Button(clicked(onClick), modifier.presses(src).metal(true, enabled, colors.red(), colors.saves()), enabled, metalShape, metalColors(), null, null, contentPadding, src, metalLabel(content))
    else if (LocalCtrLook.current) CtrControls.Button(onClick, modifier, enabled, true, contentPadding, colors.red(), colors.saves(), content)
    else Button(onClick, modifier.presses(src), enabled, shape, colors.pressed(src), elevation, border, contentPadding, src, content)
}

/** Puts something somewhere for good: Save to cart, to the SD card, to the phone. In a colour of its own, so it isn't taken for one that only opens or picks. */
@Composable
fun SaveToButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable RowScope.() -> Unit) =
    AppButton(onClick, modifier, enabled, colors = MaterialTheme.colorScheme.run { ButtonDefaults.buttonColors(containerColor = save, contentColor = if (save == tertiary) onTertiary else onSecondary) }, content = content)
/** The Super theme's third colour is red, and red deletes. */
private val androidx.compose.material3.ColorScheme.save get() = if (tertiary == error) secondary else tertiary

@Composable
fun AppOutlinedButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, shape: Shape = btnShape(),
                      colors: ButtonColors = ButtonDefaults.outlinedButtonColors(), elevation: ButtonElevation? = null,
                      border: BorderStroke? = ButtonDefaults.outlinedButtonBorder(enabled), contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
                      interactionSource: MutableInteractionSource? = null, content: @Composable RowScope.() -> Unit) {
    val src = interactionSource ?: remember { MutableInteractionSource() }
    if (LocalPlayerLook.current) OutlinedButton(clicked(onClick), modifier.presses(src).metal(false, enabled, colors.red()), enabled, metalShape, metalColors(), null, null, contentPadding, src, metalLabel(content))
    else if (LocalCtrLook.current) CtrControls.Button(onClick, modifier, enabled, false, contentPadding, colors.red(), content = content)
    else OutlinedButton(onClick, modifier.presses(src), enabled, shape, colors.pressed(src), elevation, border, contentPadding, src, content)
}

@Composable
fun AppTonalButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, shape: Shape = btnShape(),
                   colors: ButtonColors = ButtonDefaults.filledTonalButtonColors(), elevation: ButtonElevation? = ButtonDefaults.filledTonalButtonElevation(),
                   border: BorderStroke? = null, contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
                   interactionSource: MutableInteractionSource? = null, content: @Composable RowScope.() -> Unit) {
    val src = interactionSource ?: remember { MutableInteractionSource() }
    if (LocalPlayerLook.current) androidx.compose.material3.FilledTonalButton(clicked(onClick), modifier.presses(src).metal(false, enabled, colors.red()), enabled, metalShape, metalColors(), null, null, contentPadding, src, metalLabel(content))
    else if (LocalCtrLook.current) CtrControls.Button(onClick, modifier, enabled, false, contentPadding, colors.red(), content = content)
    else androidx.compose.material3.FilledTonalButton(onClick, modifier.presses(src), enabled, shape, colors.pressed(src), elevation, border, contentPadding, src, content)
}

/**
 * A text button (Cancel, Close, Select…): in the 3DS look a white pill like its other buttons, plain elsewhere.
 * Every text button goes through this one.
 */
@Composable
fun AppTextButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, shape: Shape = btnShape(),
                  colors: ButtonColors = ButtonDefaults.textButtonColors(), contentPadding: PaddingValues = ButtonDefaults.TextButtonContentPadding,
                  content: @Composable RowScope.() -> Unit) {
    if (LocalCtrLook.current) CtrControls.Button(onClick, modifier.padding(horizontal = 2.dp), enabled, false, PaddingValues(horizontal = 14.dp, vertical = 6.dp), colors.red(), content = content)
    else { val src = remember { MutableInteractionSource() }
        androidx.compose.material3.TextButton(onClick, modifier.presses(src), enabled, shape, colors.pressed(src), contentPadding = contentPadding, interactionSource = src, content = content) }
}

/** Moves as the look's buttons do when pressed; nothing in the plain look, where Material's ripple shows it. */
@Composable internal fun Modifier.presses(src: MutableInteractionSource): Modifier { val look = pressLook(); return if (look == null) this else indication(src, remember(look) { look.copy(bare = true) }) }

/** The Player's metal buttons click when pressed (the other looks' buttons are their actions' sounds). */
@Composable private fun clicked(onClick: () -> Unit, on: Boolean = true): () -> Unit { val click = LocalClick.current; return { if (on) click(); onClick() } }

/** Given the error colour: this button deletes something. */
@Composable private fun ButtonColors.saves() = containerColor == MaterialTheme.colorScheme.save
@Composable private fun ButtonColors.red() = androidx.compose.material3.MaterialTheme.colorScheme.let { it.hasRed && (containerColor == it.error || contentColor == it.error) }

private val metalShape = RoundedCornerShape(5.dp)

/** The console's button labels: a tall, narrow sans, white with a dark edge. */
private val condensed = androidx.compose.ui.text.font.FontFamily(android.graphics.Typeface.create("sans-serif-condensed", android.graphics.Typeface.NORMAL))

private fun metalLabel(content: @Composable RowScope.() -> Unit): @Composable RowScope.() -> Unit = {
    val row = this
    val style = androidx.compose.material3.MaterialTheme.typography.labelLarge.copy(fontFamily = condensed, letterSpacing = androidx.compose.ui.unit.TextUnit.Unspecified,
        fontSize = androidx.compose.ui.unit.TextUnit(16f, androidx.compose.ui.unit.TextUnitType.Sp),
        shadow = androidx.compose.ui.graphics.Shadow(Color.Black, Offset(0f, 1.5f), 4f))
    androidx.compose.material3.ProvideTextStyle(style) { row.content() }
}

@Composable
private fun metalColors() = ButtonDefaults.buttonColors(containerColor = Color.Transparent, contentColor = Color.White,
    disabledContainerColor = Color.Transparent, disabledContentColor = Color.White.copy(alpha = 0.45f))

/** The console's metal button face: [gold] for the main action, grey for the rest; both red for deleting ([red]). */
private fun Modifier.metal(gold: Boolean, enabled: Boolean, red: Boolean = false, saves: Boolean = false): Modifier = drawBehind {
    val a = if (enabled) 1f else 0.45f
    val r = 5.dp.toPx(); val l = 1.5.dp.toPx(); val w = size.width; val h = size.height
    drawRoundRect(Color.Black.copy(alpha = 0.85f * a), cornerRadius = CornerRadius(r))
    drawRoundRect(Color(0xFFA8ACB4).copy(alpha = a), Offset(l, l), Size(w - 2 * l, h - 2 * l), CornerRadius(r - l), style = Stroke(l))
    // The face: darker at both ends, glowing in the middle.
    val face = if (red && gold) listOf(0xFF5C1210, 0xFFA82C24, 0xFFE46A58, 0xFFA82C24, 0xFF5C1210)
        else if (red) listOf(0xFF3A1212, 0xFF6C2624, 0xFF9A4640, 0xFF6C2624, 0xFF3A1212)
        else if (saves) listOf(0xFF1E4A16, 0xFF3C8A2C, 0xFF86D66A, 0xFF3C8A2C, 0xFF1E4A16)
        else if (gold) listOf(0xFF5E5010, 0xFF9A8828, 0xFFC8B850, 0xFF9A8828, 0xFF5E5010)
        // Its glow kept dim enough for white words across the middle (it was 2:1 there; now about 3.5:1, with their dark edge).
        else listOf(0xFF34363A, 0xFF64666C, 0xFF888A90, 0xFF64666C, 0xFF34363A)
    val i = 2.6f * l; val inner = Size(w - 2 * i, h - 2 * i); val ri = CornerRadius(maxOf(0f, r - i))
    drawRoundRect(Brush.horizontalGradient(face.map { Color(it).copy(alpha = a) }, i, w - i), Offset(i, i), inner, ri)
    drawRoundRect(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.22f * a), Color.Transparent, Color.Black.copy(alpha = 0.25f * a)), i, h - i), Offset(i, i), inner, ri)
    // A faint grid across the face, stronger toward the right.
    val step = 4.dp.toPx(); val line = 1.dp.toPx()
    var x = i + step
    while (x < w - i) { drawRect(Color.White.copy(alpha = 0.10f * a * (x / w)), Offset(x, i), Size(line, inner.height)); x += step }
    var y = i + step
    while (y < h - i) { drawRect(Brush.horizontalGradient(listOf(Color.Transparent, Color.White.copy(alpha = 0.08f * a)), i, w - i), Offset(i, y), Size(inner.width, line)); y += step }
}

/** Every slider goes through here: a cube rolling over a path of squares in the Player look ([PlayerLook.CubeSlider]), Material's otherwise. */
@Composable
fun AppSlider(label: String, value: Float, onValueChange: (Float) -> Unit, modifier: Modifier = Modifier, valueRange: ClosedFloatingPointRange<Float> = 0f..1f, steps: Int = 0) {
    @Suppress("NAME_SHADOWING") val modifier = modifier.semantics { contentDescription = tr(label) }
    // The Player's is drawn by hand: told to a screen reader here, as the others tell it themselves.
    if (LocalPlayerLook.current) PlayerLook.CubeSlider(value, onValueChange, valueRange, steps, modifier.semantics {
        progressBarRangeInfo = androidx.compose.ui.semantics.ProgressBarRangeInfo(value, valueRange, steps)
        setProgress { v -> onValueChange(v.coerceIn(valueRange.start, valueRange.endInclusive)); true } })
    else if (LocalCtrLook.current) CtrControls.Slider(value, onValueChange, modifier, valueRange, steps)
    else if (LocalGbLook.current) androidx.compose.material3.Slider(value, onValueChange, modifier, valueRange = valueRange, steps = steps,
        // The rest of the bar, seen on any window's colour.
        colors = androidx.compose.material3.SliderDefaults.colors(inactiveTrackColor = androidx.compose.material3.MaterialTheme.colorScheme.onSurface.copy(alpha = 0.22f)))
    else androidx.compose.material3.Slider(value, onValueChange, modifier, valueRange = valueRange, steps = steps)
}

/** Every button that's only an icon: a small pill on the 3DS, metal on the Player, on the Game Boys the bare pixels, which move a cell when pressed. [quiet]: it plays something to listen to, so no click of its own. */
@Composable
fun AppIconButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, quiet: Boolean = false, content: @Composable () -> Unit) {
    @Suppress("NAME_SHADOWING") val modifier = modifier.semantics { contentDescription = tr(label) }
    val player = LocalPlayerLook.current; val ctr = LocalCtrLook.current
    if (!player && !ctr && !LocalGbLook.current) { androidx.compose.material3.IconButton(onClick, modifier, enabled, content = content); return }
    val ink = if (player) Color.White else if (ctr) CtrLook.ink else androidx.compose.material3.LocalContentColor.current
    val src = remember { MutableInteractionSource() }
    val face = if (ctr) with(CtrControls) { modifier.padding(3.dp).defaultMinSize(38.dp, 38.dp).pressPill(false, enabled, onClick = onClick) }
        else modifier.presses(src).defaultMinSize(if (player) 42.dp else 44.dp, if (player) 38.dp else 44.dp).then(if (player) Modifier.padding(3.dp).metal(false, enabled) else Modifier)
            .clickable(src, null, enabled, role = androidx.compose.ui.semantics.Role.Button, onClick = clicked(onClick, player && !quiet))
    Box(face, contentAlignment = androidx.compose.ui.Alignment.Center) {
        androidx.compose.runtime.CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides if (enabled) ink else ink.copy(alpha = 0.38f), content = content)
    }
}

/** Every text field: square with a thick line on the Game Boys, a sunken white one on the 3DS, glass on the Player. */
@Composable
fun AppTextField(value: String, onValueChange: (String) -> Unit, modifier: Modifier = Modifier, label: @Composable (() -> Unit)? = null, supportingText: @Composable (() -> Unit)? = null, placeholder: @Composable (() -> Unit)? = null,
                 singleLine: Boolean = true, keyboardOptions: androidx.compose.foundation.text.KeyboardOptions = androidx.compose.foundation.text.KeyboardOptions.Default,
                 keyboardActions: androidx.compose.foundation.text.KeyboardActions = androidx.compose.foundation.text.KeyboardActions.Default,
                 /** A password: stars instead of what's typed. */
                 secret: Boolean = false) {
    val c = androidx.compose.material3.MaterialTheme.colorScheme; val plain = androidx.compose.material3.OutlinedTextFieldDefaults.colors()
    val ctr = LocalCtrLook.current; val gb = LocalGbLook.current
    androidx.compose.material3.OutlinedTextField(value, onValueChange, modifier, label = label, supportingText = supportingText, placeholder = placeholder, singleLine = singleLine, keyboardOptions = keyboardOptions, keyboardActions = keyboardActions,
        visualTransformation = if (secret) androidx.compose.ui.text.input.PasswordVisualTransformation('*') else androidx.compose.ui.text.input.VisualTransformation.None,
        shape = if (gb) androidx.compose.ui.graphics.RectangleShape else if (ctr) CtrLook.buttonShape else androidx.compose.material3.OutlinedTextFieldDefaults.shape,
        colors = if (gb) androidx.compose.material3.OutlinedTextFieldDefaults.colors(unfocusedBorderColor = c.primary, unfocusedLabelColor = c.primary)
            else if (ctr) androidx.compose.material3.OutlinedTextFieldDefaults.colors(unfocusedBorderColor = CtrLook.line, focusedBorderColor = CtrLook.accent, focusedLabelColor = CtrLook.accent, unfocusedLabelColor = CtrLook.soft,
                focusedContainerColor = CtrLook.face, unfocusedContainerColor = CtrLook.face) else plain)
}
