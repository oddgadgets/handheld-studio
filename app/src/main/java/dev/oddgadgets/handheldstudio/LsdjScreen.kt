package dev.oddgadgets.handheldstudio

import android.graphics.Bitmap
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.FileCopy
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.Gamepad
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.StopCircle
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.VideogameAsset
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver

/** Game Boy buttons as [MiniGb.held] bits. */
internal object Pad {
    const val A = 1; const val B = 2; const val SELECT = 4; const val START = 8
    const val RIGHT = 0x10; const val LEFT = 0x20; const val UP = 0x40; const val DOWN = 0x80

    /** Where the buttons sit in a [w] × [h] area: the cross left, B and A right, Select and Start below. With the phone on its side the
     * picture is between them, [mid] wide: Select goes under the cross and Start under B and A. */
    class Layout(val w: Float, val h: Float, mid: Float = 0f) {
        private val side = (w - mid) / 2; private val beside = mid > 0
        val r = if (beside) minOf(side * 0.40f, h * 0.25f) else minOf(w * 0.17f, h * 0.30f)
        val cross = if (beside) Offset(side / 2, h * 0.34f) else Offset(w * 0.24f, h * 0.42f)
        val a = if (beside) Offset(w - side / 2 + r * 0.62f, h * 0.34f - r * 0.3f) else Offset(w * 0.86f, h * 0.34f)
        val b = if (beside) Offset(w - side / 2 - r * 0.62f, h * 0.34f + r * 0.3f) else Offset(w * 0.66f, h * 0.50f)
        val ab = r * 0.52f
        /** A+B, above B: both at once, for taking things away (owner: hard to do with two thumbs). A bit smaller than those two. */
        val both = Offset(b.x, maxOf(b.y - r * 1.2f, r * 0.46f)); val bothR = r * 0.44f
        val select = if (beside) Offset(side / 2, h * 0.80f) else Offset(w * 0.37f, h * 0.84f)
        val start = if (beside) Offset(w - side / 2, h * 0.80f) else Offset(w * 0.63f, h * 0.84f)
        val pill = Size(r * 1.0f, r * 0.34f)

        /**
         * The buttons a finger at [p] holds. The cross gives one direction at a time (LSDj has no use for two, and a
         * thumb a little off would move both ways). A finger that already held something ([was]) stays with that part
         * of the pad, wherever it slides: it can turn on the cross and roll between B and A, but not let go by accident.
         */
        fun at(p: Offset, was: Int = 0): Int {
            val d = p - cross; val far = d.getDistance()
            if (was and 0xF0 != 0 || was == 0 && far < r * 1.6f && far > r * 0.12f) {
                if (far < r * 0.12f) return was
                val x = kotlin.math.abs(d.x); val y = kotlin.math.abs(d.y)
                // Near a diagonal it keeps the way it had.
                val across = if (was and (LEFT or RIGHT) != 0) x > y * 0.7f else if (was and (UP or DOWN) != 0) x > y * 1.4f else x > y
                return if (across) { if (d.x > 0) RIGHT else LEFT } else if (d.y > 0) DOWN else UP
            }
            // Between A and B: both (LSDj's B+A).
            val da = (p - a).getDistance(); val db = (p - b).getDistance(); val dc = (p - both).getDistance()
            // Only a finger that comes down on it, or already had both: one sliding up from B doesn't take anything away.
            if (dc < bothR * 1.4f && dc < da && dc < db && (was == 0 || was == A or B)) return A or B
            if (da < ab * 1.5f || db < ab * 1.5f) { if (was == 0 || was and (A or B) != 0) return if (kotlin.math.abs(da - db) < ab * 0.5f) A or B else if (da < db) A else B }
            if (was != 0) return was
            fun inPill(c: Offset) = kotlin.math.abs(p.x - c.x) < pill.width * 0.75f && kotlin.math.abs(p.y - c.y) < pill.height * 2.2f
            if (inPill(select)) return SELECT
            if (inPill(start)) return START
            return 0
        }
    }

    /** Every finger on the pad, by its number: what each holds, and all of them together. */
    class Fingers {
        private val on = HashMap<Long, Int>()
        /** Fingers that count for nothing until they're lifted. */
        private val off = HashSet<Long>()
        fun move(l: Layout, down: List<Pair<Long, Offset>>): Int {
            on.keys.retainAll(down.map { it.first }.toSet())
            off.retainAll(on.keys)
            down.forEach { (id, p) -> on[id] = l.at(p, on[id] ?: 0) }
            // Select + A + B erases every song on LSDj's file screen: one finger on both does nothing next to Select.
            if (on.any { it.value == SELECT }) on.forEach { (id, b) -> if (b == A or B) off += id }
            return on.entries.fold(0) { m, (id, b) -> if (id in off) m else m or b }
        }
    }
}

/** LSDj full screen: its picture over the buttons, or between them with the phone on its side. Leaving asks what to do with changes. */
@Composable
fun LsdjDialog(vm: CamViewModel) {
    val m = vm.lsdjMachine ?: return
    var asking by remember { mutableStateOf(false) }; var tuning by remember { mutableStateOf(false) }; var helping by remember { mutableStateOf(false) }; var going by remember { mutableStateOf(false) }
    val rom = vm.machineRom; val help = remember(rom) { rom?.let(LsdjHelp::read).orEmpty() }
    // A recording being played back is all there is to hear.
    val quiet = asking || vm.takePlaying
    fun leave() { if (vm.lsdjChanged()) asking = true else vm.closeLsdj(false) }
    // Runs only while Handheld Studio is on screen; stops for the question.
    val owner = LocalLifecycleOwner.current
    DisposableEffect(m, owner, quiet) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_STOP) { m.stop(); vm.parkLsdj() } else if (e == Lifecycle.Event.ON_START && !quiet) m.start() }
        owner.lifecycle.addObserver(obs)
        if (quiet) m.stop() else if (owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) m.start()
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
    // A MIDI keyboard or anything else with a MIDI plug: into LSDj's link port, whichever machine is on now.
    val ctx = androidx.compose.ui.platform.LocalContext.current.applicationContext
    val midi = remember { var at = 0L; val s = MidiStream(clock = { vm.lsdjMachine?.link?.clock(it, at) }, program = { vm.lsdjMachine?.link?.program(it, at) }) { k, force -> if (force > 0) vm.lsdjMachine?.link?.note(k, at) }
        MidiPlug(ctx, { vm.lsdjMachine?.link?.unplugged() }) { msg, from, count, t -> at = t; s.feed(msg, from, count) } }
    DisposableEffect(Unit) { onDispose { midi.close() } }
    FullWindow({ leave() }) { wide ->
        PadKeysHere(remember(m) { PadKeys({ vm.padMap }) { m.pressKeys(it) } })
        // The phone going to sleep would stop the song.
        val view = androidx.compose.ui.platform.LocalView.current
        DisposableEffect(view) { view.keepScreenOn = true; onDispose { view.keepScreenOn = false } }
        val ink = MaterialTheme.colorScheme.onSurface
        val border = vm.lsdjBorder; val shape = border?.let(::borderRatio) ?: (160f / 144f); val whole = vm.lsdjWhole
        // [beside]: the picture stands between its name and its buttons, with this much room at either side.
        @Composable fun bar(beside: androidx.compose.ui.unit.Dp?) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                AppIconButton("Close LSDj", onClick = { leave() }) { SmallIcon(Icons.Default.Close) }
                Text(vm.machineSong?.name?.ifBlank { null } ?: "LSDj", style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    modifier = if (beside == null) Modifier.weight(1f) else Modifier.width(beside - 108.dp))
                AppIconButton("Go back", enabled = vm.lsdjPast.moments.isNotEmpty(), onClick = { vm.sfx(Sfx.OPEN); going = true }) { SmallIcon(Icons.Default.Restore) }
                if (beside != null) androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
                AppIconButton("Controls", onClick = { vm.sfx(Sfx.CLICK); helping = true }) { SmallIcon(Icons.Default.Gamepad) }
                AppIconButton("Screen and sound", onClick = { vm.sfx(Sfx.CLICK); tuning = !tuning }) { SmallIcon(Icons.Default.Tune, if (tuning) MaterialTheme.colorScheme.primary else ink) }
                if (vm.recording) Text("%d:%02d".format(vm.recordedSecs.toInt() / 60, vm.recordedSecs.toInt() % 60), style = MaterialTheme.typography.bodyMedium)
                AppIconButton(if (vm.recording) "Stop recording" else "Record", onClick = { vm.toggleRecord() }) {
                    SmallIcon(if (vm.recording) Icons.Default.StopCircle else Icons.Default.FiberManualRecord, if (vm.recording) MaterialTheme.colorScheme.error else ink)
                }
            }
        }
        @Composable fun shortcuts(at: Modifier) { if (vm.lsdjShortcuts) { val haptic = LocalHapticFeedback.current; val keys = remember(help) { LsdjShortcut.of(help) }
            ChipRow(at) { keys.forEach { k -> PxChip(k == LsdjShortcut.SELECT && m.block, { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); m.shortcut(k) }, { Text(k.label) }) } } } }
        @Composable fun waves(at: Modifier) { if (vm.lsdjScope) { val haptic = LocalHapticFeedback.current; ScopeRow(m.scope, 4, quiet, at, m.muted, { m.mute1(it) }, { haptic.performHapticFeedback(HapticFeedbackType.LongPress); m.solo(it) }) { m.heard } } }
        /** The picture between the buttons, [high] with its waves and shortcuts under it. */
        @Composable fun androidx.compose.foundation.layout.BoxScope.middle(high: androidx.compose.ui.unit.Dp) = Column(Modifier.align(Alignment.TopCenter), horizontalAlignment = Alignment.CenterHorizontally) {
            LsdjPicture(vm, m, border, whole, Modifier.size(high * shape, high)); waves(Modifier.width(high * shape)); shortcuts(Modifier.width(high * shape).padding(top = 4.dp)) }
        val under = (if (vm.lsdjShortcuts) 60.dp else 0.dp) + if (vm.lsdjScope) 44.dp else 0.dp
        if (wide && whole && !tuning && !m.failed) {
            // From top to bottom: the row on top goes to its sides.
            val high = minOf((maxWidth - 376.dp) / shape, maxHeight - under).coerceAtLeast(72.dp); val mid = high * shape; val side = (maxWidth - mid) / 2
            Column(Modifier.fillMaxSize()) { bar(side); PadArea(m, ink, Modifier.fillMaxWidth().weight(1f), mid) }
            middle(high)
        } else Column(Modifier.fillMaxSize()) {
            bar(null)
            if (tuning) Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                ScreenChips(vm, vm.lsdjLcd) { vm.pickLsdjLcd(it) }
                ChipRow {
                    // "Console", so it isn't mistaken for the Color screen above.
                    MenuChip("Console: " + if (m.color) "Color" else "Original", Icons.Default.VideogameAsset, listOf("Original", "Color"), if (m.color) 1 else 0) { if ((it == 1) != m.color) vm.toggleLsdjColor() }
                    PxChip(vm.songHum, { vm.sfx(Sfx.CLICK); vm.toggleSongHum() }, { Text("Hum") }, icon = Icons.Default.MusicNote)
                    PxChip(vm.lsdjWhole, { vm.sfx(Sfx.CLICK); vm.toggleLsdjWhole() }, { Text("Edge to edge") }, icon = Icons.Default.Fullscreen)
                    PxChip(vm.lsdjScope, { vm.sfx(Sfx.CLICK); vm.toggleLsdjScope() }, { Text("Scope") }, icon = Icons.Default.GraphicEq)
                    PxChip(vm.lsdjApart, { vm.sfx(Sfx.CLICK); vm.toggleLsdjApart() }, { Text("Record each channel") }, enabled = !vm.recording, icon = Icons.Default.FileCopy)
                    if (vm.borders.isNotEmpty()) MenuChip("Border: ${vm.lsdjBorder?.name ?: "None"}", Icons.Default.Tv, listOf("None") + vm.borders.map { it.name }, vm.borders.indexOfFirst { it.id == vm.lsdjBorder?.id } + 1) { i ->
                        vm.pickLsdjBorder(if (i == 0) 0L else vm.borders[i - 1].id) }
                }
            }
            if (m.failed) Text("LSDj stopped. Is it the right game file?", color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp))
            androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
                val across = maxWidth; val room = maxHeight
                // On a wide window the picture leaves room for the buttons.
                if (wide) { val high = minOf((across - 320.dp) / shape, room - maxOf(under, 8.dp)).coerceAtLeast(72.dp)
                    PadArea(m, ink, Modifier.fillMaxSize(), high * shape); middle(high)
                } else Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                    val high = minOf((if (border != null || whole) across else across - 16.dp) / shape, room * 0.6f)
                    LsdjPicture(vm, m, border, whole, Modifier.size(high * shape, high))
                    waves(Modifier.padding(horizontal = 12.dp))
                    shortcuts(Modifier.padding(horizontal = 12.dp).padding(top = 4.dp))
                    PadArea(m, ink, Modifier.fillMaxWidth().weight(1f))
                }
            }
        }
    }
    if (going) LsdjBack(vm) { going = false }
    if (helping) LsdjControls(vm, help, midi.name) { vm.sfx(Sfx.CLOSE); helping = false }
    if (asking) {
        val alone = vm.machineSong != null
        AppDialog(onDismissRequest = { asking = false },
            title = { Text("Keep your changes?") },
            text = { Text(when { alone -> "Kept in Handheld Studio."; vm.songsUri != null -> "Written to the backup."; else -> "Written to the cartridge." }) },
            confirmButton = { SaveToButton(onClick = { asking = false; vm.closeLsdj(true) }) { Text(if (alone) "Keep" else "Write") } },
            dismissButton = { Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                AppTextButton(shape = btnShape(), onClick = { asking = false; vm.closeLsdj(false) }) { Text("Throw away") }
                AppTextButton(shape = btnShape(), onClick = { vm.sfx(Sfx.CLOSE); asking = false }) { Text("Back") }
            } })
    }
}

/** The song as it was before ([LsdjPast]), the latest first. */
@Composable
private fun LsdjBack(vm: CamViewModel, onClose: () -> Unit) {
    val list = remember { val now = android.os.SystemClock.elapsedRealtime(); val l = vm.lsdjPast.moments
        l.mapIndexed { i, m -> (if (i == 0) "When you opened it" else lsdjAgo(now - m.at)) to m }.asReversed().distinctBy { it.first } }
    AppDialog(onDismissRequest = { vm.sfx(Sfx.CLOSE); onClose() }, title = { Text("Go back") },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) { Text("The song as it was. You can come back to now, too.", style = MaterialTheme.typography.bodySmall)
            list.forEach { (name, m) -> AppOutlinedButton(shape = btnShape(), border = outlineBorder(), modifier = Modifier.fillMaxWidth(), onClick = { onClose(); vm.lsdjBack(m) }) { Text(name) } } } },
        confirmButton = { AppTextButton(shape = btnShape(), onClick = { vm.sfx(Sfx.CLOSE); onClose() }) { Text("Close") } })
}
/** How long ago, in half minutes and then in whole ones. */
internal fun lsdjAgo(ms: Long): String { val s = ms / 1000; return if (s < 60) "${maxOf(5, s / 5 * 5)} s ago" else "${s / 60} min ago" }

/** What LSDj's buttons do, by its own help ([LsdjHelp]), and the switch for the [LsdjShortcut]s. The song plays on. */
@Composable
private fun LsdjControls(vm: CamViewModel, help: List<LsdjHelp.Page>, /** What's plugged in for MIDI. */ midi: String?, onClose: () -> Unit) {
    var mapping by remember { mutableStateOf(false) }; if (mapping) PadMapWindow(vm) { mapping = false }
    var page by remember { mutableIntStateOf(0) }; val links = androidx.compose.ui.platform.LocalUriHandler.current
    AppDialog(onDismissRequest = onClose, title = { Text("Controls") },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            CheckRow(vm.lsdjShortcuts, { vm.sfx(Sfx.CLICK); vm.showLsdjShortcuts(it) }, "Shortcut buttons")
            val small = MaterialTheme.typography.bodySmall
            AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { vm.sfx(Sfx.OPEN); mapping = true }) { Text("Controller buttons") }
            if (vm.lsdjScope) Text("Tap a wave to mute it. Hold it to hear only that one.", style = small)
            if (midi != null) Text("MIDI: set SYNC in LSDj to MIDI to follow the clock, or to KEYBD to play notes.", style = small)
            if (help.isNotEmpty()) {
                ChipRow { help.forEachIndexed { i, p -> PxChip(page == i, { vm.sfx(Sfx.CLICK); page = i }, { Text(p.title, own = true) }) } }
                help[page].lines.forEach { l ->
                    if (l.keys.isEmpty()) Text(l.what, own = true, style = MaterialTheme.typography.titleSmall)
                    else Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(l.keys, own = true, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f))
                        Text(l.what, own = true, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1.1f)) } }
            }
        } },
        confirmButton = { AppButton(shape = btnShape(), onClick = onClose) { Text("Close") } },
        dismissButton = { AppTextButton(shape = btnShape(), onClick = { vm.sfx(Sfx.CLICK); links.openUri(LsdjHelp.MANUALS) }) { Text("Full manual") } })
}

/** The picture, in whole pixels as big as fits, on the picked screen and in its border ([LiveScreen]). [whole]: right up to the edges; it's drawn a step too big
 * and made smaller all at once, so every pixel stays as wide as the next. */
@Composable
private fun LsdjPicture(vm: CamViewModel, m: LsdjMachine, border: KeptFrame?, whole: Boolean, modifier: Modifier) {
    val w = if (border?.player == true) PlayerBorders.W else if (border != null) SgbBorder.W else 160
    val h = if (border != null) SgbBorder.H else 144
    androidx.compose.foundation.layout.BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val fits = minOf(constraints.maxWidth / w.toFloat(), constraints.maxHeight / h.toFloat())
        val k = maxOf(1, if (whole) kotlin.math.ceil(fits - 0.02f).toInt() else fits.toInt()); val smaller = if (whole) fits / k else 1f
        val lcd = vm.lsdjLcd; val colors = vm.palette.colors
        // Plain until the screen is worked out.
        val live by androidx.compose.runtime.produceState<LiveScreen?>(null, lcd, border, colors, m.color, k) {
            val b = border?.let { vm.keptPicture(it) }?.takeIf { it.width == w && it.height == h }
            if (value == null) value = withContext(Dispatchers.Default) { LiveScreen.make(LcdSpec(), b, colors, m.color, k) }
            if (lcd.enabled) value = withContext(Dispatchers.Default) { LiveScreen.make(lcd, b, colors, m.color, k) } else value = withContext(Dispatchers.Default) { LiveScreen.make(LcdSpec(), b, colors, m.color, k) }
        }
        val exact = with(androidx.compose.ui.platform.LocalDensity.current) { Modifier.requiredSize((w * k).toDp(), (h * k).toDp()) }
        Canvas(if (smaller == 1f) Modifier.fillMaxSize() else exact.graphicsLayer { scaleX = smaller; scaleY = smaller; compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }) {
            val s = live ?: return@Canvas
            s.take(m, m.frames)
            translate(kotlin.math.floor((size.width - s.width * k) / 2), kotlin.math.floor((size.height - s.height * k) / 2)) { drawIntoCanvas { s.draw(it.nativeCanvas) } }
        }
    }
}

/** The buttons; every finger counts, so Select + a direction, A + a direction and B + A work as on the console. */
@Composable
private fun PadArea(m: LsdjMachine, ink: Color, modifier: Modifier, /** The picture between the buttons, how wide; 0 = it's above them. */ between: androidx.compose.ui.unit.Dp = 0.dp) {
    val haptic = LocalHapticFeedback.current; val mid = with(androidx.compose.ui.platform.LocalDensity.current) { between.toPx() }
    // Leaving mid-press lets go.
    DisposableEffect(m) { onDispose { m.press(0) } }
    Box(modifier
        // The phone's swipe back from the edge starts right beside the cross: not there.
        .systemGestureExclusion { c -> val l = Pad.Layout(c.size.width.toFloat(), c.size.height.toFloat(), mid); androidx.compose.ui.geometry.Rect(0f, l.cross.y - l.r * 1.3f, l.cross.x, l.cross.y + l.r * 1.3f) }
        .pointerInput(m, mid) {
        val fingers = Pad.Fingers()
        awaitPointerEventScope {
            while (true) {
                val e = awaitPointerEvent()
                val was = m.fingers
                val mask = fingers.move(Pad.Layout(size.width.toFloat(), size.height.toFloat(), mid), e.changes.filter { it.pressed }.map { it.id.value to it.position })
                e.changes.forEach { it.consume() }
                if (mask != was) {
                    if (mask and was.inv() != 0) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    m.press(mask)
                }
            }
        }
    }) {
        Canvas(Modifier.fillMaxSize()) { drawPad(Pad.Layout(size.width, size.height, mid), m.shown, ink) }
    }
}

private fun DrawScope.drawPad(l: Pad.Layout, held: Int, ink: Color) {
    fun fill(on: Boolean) = if (on) ink else ink.copy(alpha = 0.22f)
    // The cross: four arms round a middle.
    val t = l.r * 0.36f
    val c = l.cross
    drawRoundRect(ink.copy(alpha = 0.22f), Offset(c.x - t, c.y - t), Size(t * 2, t * 2))
    listOf(Pad.UP to Offset(0f, -1f), Pad.DOWN to Offset(0f, 1f), Pad.LEFT to Offset(-1f, 0f), Pad.RIGHT to Offset(1f, 0f)).forEach { (bit, d) ->
        val tl = if (d.x != 0f) Offset(c.x + (if (d.x > 0) t else -l.r), c.y - t) else Offset(c.x - t, c.y + (if (d.y > 0) t else -l.r))
        val sz = if (d.x != 0f) Size(l.r - t, t * 2) else Size(t * 2, l.r - t)
        drawRoundRect(fill(held and bit != 0), tl, sz, CornerRadius(t * 0.3f))
        // A small arrow on each arm.
        val tip = c + d * (l.r * 0.82f); val back = c + d * (l.r * 0.56f); val side = Offset(-d.y, d.x) * (t * 0.45f)
        drawPath(Path().apply { moveTo(tip.x, tip.y); lineTo(back.x + side.x, back.y + side.y); lineTo(back.x - side.x, back.y - side.y); close() },
            if (held and bit != 0) Color.Black.copy(alpha = 0.35f) else ink.copy(alpha = 0.55f))
    }
    // B and A.
    listOf(Triple(Pad.B, l.b, "B"), Triple(Pad.A, l.a, "A")).forEach { (bit, p, _) ->
        drawCircle(fill(held and bit != 0), l.ab, p)
        drawCircle(ink.copy(alpha = 0.5f), l.ab, p, style = androidx.compose.ui.graphics.drawscope.Stroke(l.ab * 0.08f))
    }
    drawCircle(fill(held and (Pad.A or Pad.B) == Pad.A or Pad.B), l.bothR, l.both)
    drawCircle(ink.copy(alpha = 0.5f), l.bothR, l.both, style = androidx.compose.ui.graphics.drawscope.Stroke(l.ab * 0.08f))
    word(l.both, "A+B", if (held and (Pad.A or Pad.B) == Pad.A or Pad.B) Color.Black else ink, l.bothR * 0.075f)
    letter(l.b + Offset(0f, l.ab * 1.55f), 'B', ink, l.ab * 0.09f)
    letter(l.a + Offset(0f, l.ab * 1.55f), 'A', ink, l.ab * 0.09f)
    // Select and Start: tilted pills, as on the console.
    listOf(Pad.SELECT to l.select, Pad.START to l.start).forEach { (bit, p) ->
        drawRoundRect(fill(held and bit != 0), p - Offset(l.pill.width / 2, l.pill.height / 2), l.pill, CornerRadius(l.pill.height / 2))
    }
    // As wide as the pill at most, so the two never touch.
    val k = minOf(l.pill.height * 0.16f, l.pill.width / 36f)
    word(l.select + Offset(0f, l.pill.height * 0.6f + 6 * k), "SELECT", ink, k)
    word(l.start + Offset(0f, l.pill.height * 0.6f + 6 * k), "START", ink, k)
}

/** A label in the app's own 5×7 letters, centred on [at], [k] pixels per font pixel. */
private fun DrawScope.word(at: Offset, s: String, ink: Color, k: Float) {
    val w = s.length * 6 * k - k
    s.forEachIndexed { i, ch -> letter(Offset(at.x - w / 2 + i * 6 * k + 2.5f * k, at.y), ch, ink, k) }
}

private fun DrawScope.letter(at: Offset, ch: Char, ink: Color, k: Float) {
    val g = PixelFont.glyphs[ch.code] ?: return
    for (y in 0 until 7) for (x in 0 until 5) if (g[y * 5 + x]) drawRect(ink.copy(alpha = 0.7f), Offset(at.x + (x - 2.5f) * k, at.y + (y - 3.5f) * k), Size(k, k))
}
