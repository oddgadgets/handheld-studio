package dev.oddgadgets.handheldstudio

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalContext
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.currentCompositionLocalContext
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.PopupPositionProvider
import kotlin.math.round

// Every pop-up and drop-down menu in the app: how it looks, comes in and goes out again, each theme its own way.
// Use these, never Material's AlertDialog, Dialog or DropdownMenu (UiRulesTest).

/** A window on its way out: [going] starts it ([popOpen] draws it), [gone] when it's done. */
internal class Shut { var going by mutableStateOf(false); var gone: () -> Unit = {} }
internal val LocalShut = compositionLocalOf<Shut?> { null }

/** Keeps pop-ups on screen while they go out, after the page that opened them has let go of them. Shown by [CamScreen]. */
internal class WindowHost {
    private class Entry(locals: CompositionLocalContext, content: @Composable () -> Unit) {
        var locals by mutableStateOf(locals); var content by mutableStateOf(content); val shut = Shut()
    }
    private val open = mutableStateListOf<Entry>()

    @Composable fun Keep(content: @Composable () -> Unit) {
        val locals = currentCompositionLocalContext
        val e = remember { Entry(locals, content) }
        SideEffect { e.locals = locals; e.content = content }
        DisposableEffect(e) { open += e; onDispose { e.shut.gone = { open -= e }; e.shut.going = true } }
    }
    @Composable fun Show() = open.forEach { e -> key(e) {
        CompositionLocalProvider(e.locals) { CompositionLocalProvider(LocalShut provides e.shut) { e.content() } }
        // Whatever happens to its way out, it never stays.
        if (e.shut.going) LaunchedEffect(e) { kotlinx.coroutines.delay(600); e.shut.gone() }
    } }
}
internal val LocalWindowHost = staticCompositionLocalOf<WindowHost?> { null }

/** Plain mode's windows are Android's own and just close. */
@Composable private fun Windowed(content: @Composable () -> Unit) {
    val host = LocalWindowHost.current
    if (host != null && LocalExtras.current && themed()) host.Keep(content) else content()
}
@Composable private fun themed() = LocalGbLook.current || LocalPlayerLook.current || LocalCtrLook.current

/** Every question and small window. */
@Composable
fun AppDialog(onDismissRequest: () -> Unit, confirmButton: @Composable () -> Unit, modifier: Modifier = Modifier,
              dismissButton: @Composable (() -> Unit)? = null, icon: @Composable (() -> Unit)? = null, title: @Composable (() -> Unit)? = null,
              text: @Composable (() -> Unit)? = null, properties: DialogProperties = DialogProperties()) = Windowed {
    val shut = LocalShut.current
    androidx.compose.material3.AlertDialog({ if (shut?.going != true) onDismissRequest() }, confirmButton, modifier.room().popOpen().textBox().screenGrid(),
        dismissButton, icon, title?.let { t -> { if (LocalGbLook.current) androidx.compose.material3.ProvideTextStyle(MaterialTheme.typography.titleLarge, t) else t() } }, text, properties = properties)
}

/** A window that lays itself out: [content] calls [popOpen] on what should move. */
@Composable
fun AppWindow(onDismissRequest: () -> Unit, properties: DialogProperties = DialogProperties(), content: @Composable () -> Unit) = Windowed {
    val shut = LocalShut.current
    androidx.compose.ui.window.Dialog({ if (shut?.going != true) onDismissRequest() }, properties) { content() }
}

/** The phone doesn't go to sleep while this is up (and [on]): it would stop the song, the camera or the show. */
@Composable internal fun StayAwake(on: Boolean = true) { val view = androidx.compose.ui.platform.LocalView.current
    // Counted: a page on its way out doesn't let go for the one that's coming in.
    androidx.compose.runtime.DisposableEffect(view, on) { fun count(by: Int) { val n = (awake[view] ?: 0) + by; awake[view] = n; view.keepScreenOn = n > 0 }
        if (on) count(1); onDispose { if (on) count(-1) } } }
private val awake = java.util.WeakHashMap<android.view.View, Int>()

/** The Game Boy looks' windows have a line round them, a cell in from the edge, like a game's text box. */
@Composable internal fun Modifier.textBox(): Modifier {
    if (!LocalGbLook.current) return this
    // [GridSpec.unit]: on the Advance's fine grid a single cell was too thin to see.
    val cell = (LocalScreenGrid.current?.unit ?: 4).toFloat(); val ink = MaterialTheme.colorScheme.onSurface
    return drawWithContent { drawContent()
        drawRect(ink, Offset(cell * 1.5f, cell * 1.5f), Size(size.width - 3 * cell, size.height - 3 * cell), style = androidx.compose.ui.graphics.drawscope.Stroke(cell)) }
}

/** Room for a 3DS window to bounce past its size. */
@Composable internal fun Modifier.room() = if (LocalCtrLook.current) padding(horizontal = 8.dp, vertical = 12.dp) else this

/** Every drop-down menu: a panel of the theme's own that opens and closes like its windows. */
@Composable
fun AppMenu(open: Boolean, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    if (!themed()) { androidx.compose.material3.DropdownMenu(open, onDismiss, content = content); return }
    var kept by remember { mutableStateOf(false) }
    val shut = remember { Shut() }
    SideEffect { shut.gone = { kept = false }; shut.going = !open; if (open) kept = true }
    if (!open && !kept) return
    val place = remember { MenuPlace() }
    androidx.compose.ui.window.Popup(place, { if (open) onDismiss() }, androidx.compose.ui.window.PopupProperties(focusable = open)) {
        CompositionLocalProvider(LocalShut provides shut) {
            val inside: @Composable ColumnScope.() -> Unit = { Column(Modifier.width(IntrinsicSize.Max).verticalScroll(rememberScrollState()).padding(vertical = 6.dp), content = content) }
            val box = Modifier.padding(MenuPlace.ROOM).popOpen(quiet = true).widthIn(112.dp, 300.dp)
            // The Player's windows bring their own glass panel.
            if (LocalPlayerLook.current) Column(box, content = inside) else AppCard(box.screenGrid(), inside)
        }
    }
}

/** Under what opened it, or above it when there's no room, always on the screen. */
private class MenuPlace : PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
        val x = anchorBounds.left.coerceIn(0, maxOf(0, windowSize.width - popupContentSize.width))
        val under = anchorBounds.bottom; val over = anchorBounds.top - popupContentSize.height
        val y = if (under + popupContentSize.height <= windowSize.height) under else if (over >= 0) over else maxOf(0, windowSize.height - popupContentSize.height)
        return IntOffset(x, y)
    }
    companion object { val ROOM = 6.dp }
}

/**
 * A window coming in, and going out again when it's [LocalShut]. Game Boy looks: from a line across its middle and back
 * to it, like a text box, in whole cells. 3DS: a straight bounce, out with a little hop first; nothing tilts. Player: a
 * fade ([PlayerLook.window]). [quiet]: no sound of its own.
 */
@Composable
fun Modifier.popOpen(quiet: Boolean = false): Modifier {
    val shut = LocalShut.current; val extras = LocalExtras.current
    val player = LocalPlayerLook.current; val ctr = LocalCtrLook.current
    val out = remember { Animatable(0f) }
    LaunchedEffect(shut?.going) {
        if (shut?.going != true) { out.snapTo(0f); return@LaunchedEffect }
        if (player && !quiet) UiSfx.play(Sfx.CLOSE)
        if (extras) out.animateTo(1f, tween(if (ctr) 190 else 130, easing = LinearEasing))
        shut.gone()
    }
    // Going, it can't be pressed any more.
    val held = if (shut?.going == true) pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() } } } else this
    if (player) return with(PlayerLook) { held.graphicsLayer { alpha = 1f - out.value }.window(extras, quiet || shut != null) }
    if (!extras) return this
    val f = remember { Animatable(0f) }
    LaunchedEffect(Unit) { f.animateTo(1f, if (ctr) spring(dampingRatio = 0.5f, stiffness = 520f) else tween(170)) }
    if (ctr) return held.graphicsLayer { val z = bounceScale(f.value, out.value); scaleX = z; scaleY = z; alpha = minOf((f.value * 3f).coerceIn(0f, 1f), 1f - ((out.value - 0.4f) / 0.6f).coerceIn(0f, 1f)) }
    val cell = (LocalScreenGrid.current?.cellPx ?: 4).toFloat(); val ink = MaterialTheme.colorScheme.onBackground
    return held.drawWithContent {
        val open = f.value * (1f - out.value)
        if (open >= 1f) { drawContent(); return@drawWithContent }
        val mid = size.height / 2f; val half = maxOf(cell, round(mid * open / cell) * cell)
        clipRect(top = mid - half, bottom = mid + half) { this@drawWithContent.drawContent() }
        drawRect(ink, Offset(0f, mid - half), Size(size.width, cell)); drawRect(ink, Offset(0f, mid + half - cell), Size(size.width, cell))
    }
}

/** The 3DS look's size of something coming in ([f] 0..1, past 1 as it bounces) and going out ([out] 0..1): a small hop up, then away. */
internal fun bounceScale(f: Float, out: Float): Float {
    val come = 0.78f + 0.22f * f
    val go = if (out <= 0.35f) 1f + 0.035f * kotlin.math.sin(out / 0.35f * Math.PI.toFloat() / 2f) else { val q = (out - 0.35f) / 0.65f; 1.035f - 0.255f * q * q }
    return come * go
}

/** A window as big as the screen, for making something: Draw, the song editor and LSDj. It turns with the phone (the rest of the app stays upright);
 * [content] is told whether it lies on its side. The activity isn't made anew for that, so nothing stops. */
@Composable
internal fun FullWindow(onBack: () -> Unit, content: @Composable androidx.compose.foundation.layout.BoxWithConstraintsScope.(Boolean) -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    androidx.compose.runtime.DisposableEffect(context) {
        val act = generateSequence(context) { (it as? android.content.ContextWrapper)?.baseContext }.filterIsInstance<android.app.Activity>().firstOrNull(); val was = act?.requestedOrientation
        // As the phone is set: with turning off there, it stays upright.
        act?.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_USER
        onDispose { was?.let { act.requestedOrientation = it } } }
    androidx.compose.ui.window.Dialog(onDismissRequest = onBack, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val c = MaterialTheme.colorScheme
        androidx.compose.material3.Surface(Modifier.fillMaxSize(), color = c.surface, contentColor = c.onSurface) {
            BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(androidx.compose.foundation.layout.WindowInsets.safeDrawing)) { content(maxWidth > maxHeight) } }
    }
}

/** Its top row: away, what it's called ([title]), back and forth, and done ([keep]: what that does). */
@Composable
internal fun EditBar(vm: CamViewModel, onClose: () -> Unit, canUndo: Boolean, onUndo: () -> Unit, canRedo: Boolean, onRedo: () -> Unit, keep: String, canKeep: Boolean, onKeep: () -> Unit, title: @Composable (Modifier) -> Unit) =
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        AppIconButton("Close", onClick = onClose) { SmallIcon(androidx.compose.material.icons.Icons.Default.Close) }
        title(Modifier.weight(1f))
        AppIconButton("Undo", enabled = canUndo, onClick = { vm.sfx(Sfx.CLICK); onUndo() }) { SmallIcon(androidx.compose.material.icons.Icons.AutoMirrored.Default.Undo) }
        AppIconButton("Redo", enabled = canRedo, onClick = { vm.sfx(Sfx.CLICK); onRedo() }) { SmallIcon(androidx.compose.material.icons.Icons.AutoMirrored.Default.Redo) }
        AppIconButton(keep, enabled = canKeep, onClick = onKeep) { SmallIcon(androidx.compose.material.icons.Icons.Default.Check) }
    }

/** Leaving it with something changed. */
@Composable
internal fun KeepChanges(vm: CamViewModel, onBack: () -> Unit, note: String? = null, onDone: (Boolean) -> Unit) =
    AppDialog(onDismissRequest = onBack, title = { Text("Keep your changes?") }, text = note?.let { { Text(it) } },
        confirmButton = { AppButton(shape = btnShape(), onClick = { onDone(true) }) { Text("Keep") } },
        dismissButton = { Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(4.dp)) {
            AppTextButton(shape = btnShape(), onClick = { onDone(false) }) { Text("Throw away") }
            AppTextButton(shape = btnShape(), onClick = { vm.sfx(Sfx.CLOSE); onBack() }) { Text("Back") } } })

/** Things to pick one of, always in reach: [across] in a row, a cell each on [paper], or lit up when it's the one. */
@Composable
internal fun <T> PickGrid(all: List<T>, across: Int, picked: T, name: (T) -> String, onPick: (T) -> Unit, modifier: Modifier = Modifier, paper: androidx.compose.ui.graphics.Color? = null, enabled: (T) -> Boolean = { true }, content: @Composable (T) -> Unit) {
    val c = MaterialTheme.colorScheme
    Column(modifier, verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(4.dp)) {
        all.chunked(across).forEach { row -> Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(4.dp)) {
            row.forEach { t -> val on = t == picked; val can = enabled(t); val label = tr(name(t))
                Box(Modifier.weight(1f).height(44.dp).clip(pxShape(6.dp)).background(paper ?: if (on) c.primary else c.surfaceVariant).border(if (on) 3.dp else 1.dp, if (on) c.primary else c.outline, pxShape(6.dp))
                    .semantics { contentDescription = label; selected = on }.clickable(enabled = can, role = androidx.compose.ui.semantics.Role.RadioButton) { onPick(t) }.alpha(if (can) 1f else 0.35f), contentAlignment = androidx.compose.ui.Alignment.Center) {
                    CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides if (paper != null) androidx.compose.material3.LocalContentColor.current else if (on) c.onPrimary else c.onSurfaceVariant) { content(t) } } }
            repeat(across - row.size) { Spacer(Modifier.weight(1f)) } } }
    }
}
