package dev.oddgadgets.handheldstudio

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitVerticalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.verticalDrag
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlin.math.roundToInt

/** A Mario Paint song being made; [file]: the kept one it takes the place of. */
class SongEdit(val first: PaintSong, val file: java.io.File?) {
    var song by mutableStateOf(first); private set
    private val before = mutableStateListOf<PaintSong>(); private val after = mutableStateListOf<PaintSong>(); private var last: String? = null
    val canUndo get() = before.isNotEmpty(); val canRedo get() = after.isNotEmpty()
    val changed get() = song.name != first.name || song.ours != first.ours || !song.data.contentEquals(first.data)
    /** The instrument notes are put down with; null: they're taken off. */
    var instrument by mutableStateOf<Int?>(0)
    /** The step Play starts from. */
    var from by mutableIntStateOf(0)
    /** What's playing now: the song as it was then, from which step. */
    internal var sounding = first; internal var start = 0
    /** [what]: moves of the same slider are one step back. */
    fun change(to: PaintSong, what: String? = null) { if (to === song) return
        if (what == null || what != last) before += song
        last = what; after.clear(); song = to; from = from.coerceAtMost(to.steps - 1) }
    fun undo() { if (before.isEmpty()) return; after += song; song = before.removeAt(before.lastIndex); last = null; from = from.coerceAtMost(song.steps - 1) }
    fun redo() { if (after.isEmpty()) return; before += song; song = after.removeAt(after.lastIndex); last = null; from = from.coerceAtMost(song.steps - 1) }
}

/** The instruments' pictures: the game's own out of the owner's file, else ours. */
object SongIcons {
    fun of(sheets: ByteArray?): List<ImageBitmap> = sheets?.let { s -> MarioPaint.instruments(s).map { bitmap(16, it) } } ?: own
    private fun bitmap(w: Int, px: IntArray) = android.graphics.Bitmap.createBitmap(px, w, px.size / w, android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap()
    /** Drawn by us: # its colour, @ dark, . nothing. */
    private val own by lazy { listOf(
        0xE8A33D to "..####.. .######. ##@##@## ######## ##@##@## ##@@@@## .######. ..####..",
        0xD9483B to "..####.. .######. ##.##.## ######## ######## ..@..@.. ..@..@.. ..@@@@..",
        0x3FA34D to ".....##. ....#@## ....#### ...##... ####.... #####... .####... .#..#...",
        0xE3B505 to "...##... ...##... ######## .##@@##. ..####.. .######. .##..##. ##....##",
        0xE36397 to "..##.##. .#######. ##@@@##. .#######. ..##.##. ...@.... .@@.@@.. ..@@@...",
        0x6B7A8F to ".######. .#@@@@#. .#@@@@#. .#@@@@#. .######. .#@###@. .#####@. .######.",
        0x9A6B3F to "##....## ##@##@## ##@##@## .######. .##@@##. ..####.. ..####.. ...##...",
        0xE07B39 to "#......# ##....## ######## #@####@# ######## ###@@### .######. ..####..",
        0xF08FB0 to "##....## ######## #@####@# ######## ##@##@## ##@##@## .######. ..####..",
        0x4B8FD4 to "..###... .#@#.... ..##.... ...##... ##.###.. #######. .######. ..####..",
        0xC98A5E to "...##... .######. ######## #@####@# ######## ###@@### .######. ..####..",
        0x5B6EE1 to "...#.... ...##... #..###.. ######## ######## #..###.. ...##... ...#....",
        0x2A8C9E to "...#.... ...##... ...###.. ...####. ...@.... ######## .######. ..####..",
        0xC8372D to "........ ..####.. .##@@##. .#@@@@#. ######## ######## .@@..@@. .@@..@@.",
        0xD9304F to ".##..##. ######## ######## ######## .######. ..####.. ...##... ........").map { (c, rows) ->
            bitmap(8, rows.split(' ').flatMap { r -> r.padEnd(8, '.').take(8).map { when (it) { '#' -> 0xFF000000.toInt() or c; '@' -> 0xFF2B2B33.toInt(); else -> 0 } } }.toIntArray()) } }
}

/** Makes a Mario Paint song: a staff to tap notes on, its fifteen instruments, and how it goes. */
@Composable
fun SongEditor(vm: CamViewModel) {
    val e = vm.songEdit ?: return; val song = e.song; val playing = vm.playingSong == EDITING
    var asking by remember(e) { mutableStateOf(false) }; var naming by remember(e) { mutableStateOf(false) }; var full by remember(e) { mutableStateOf(false) }
    // The app's own message line is behind this window.
    var say by remember(e) { mutableStateOf<String?>(null) }; val old = remember(e) { vm.message }
    LaunchedEffect(vm.message) { vm.message?.let { if (it !== old) say = it } }; LaunchedEffect(playing) { if (playing) say = null }
    fun leave() { if (e.changed && song.notes > 0) { vm.stopSong(); vm.sfx(Sfx.OPEN); asking = true } else vm.closeEdit(false) }
    /** What changes how it runs is heard at once: it goes on from where it is. */
    fun run(to: PaintSong, what: String? = null) { val at = vm.heardStep(); e.change(to, what); if (at != null) vm.playEdit(at.toInt()) }
    fun back(f: () -> Unit) { val at = vm.heardStep(); val was = e.song; full = false; say = null; f()
        if (at != null && (was.slider != e.song.slider || was.loops != e.song.loops || was.steps != e.song.steps || was.ours != e.song.ours)) vm.playEdit(at.toInt()) }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(e, owner) { val obs = LifecycleEventObserver { _, ev -> if (ev == Lifecycle.Event.ON_STOP) vm.parkEdit() }
        owner.lifecycle.addObserver(obs); onDispose { owner.lifecycle.removeObserver(obs) } }
    Dialog(onDismissRequest = { leave() }, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface, contentColor = MaterialTheme.colorScheme.onSurface) {
            BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) { val wide = maxWidth > maxHeight
                // Room for a button next to the hint: not with big letters on a small screen, or lying down on a very low one.
                val roomy = maxHeight >= 320.dp && maxWidth / LocalDensity.current.fontScale >= 300.dp
                Column(Modifier.fillMaxSize()) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        AppIconButton("Close", onClick = { leave() }) { SmallIcon(Icons.Default.Close) }
                        Text(song.name, own = true, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f).clickable(onClickLabel = tr("Rename")) { vm.sfx(Sfx.CLICK); naming = true }.padding(vertical = 12.dp))
                        AppIconButton("Undo", enabled = e.canUndo, onClick = { vm.sfx(Sfx.CLICK); back(e::undo) }) { SmallIcon(Icons.Default.Undo) }
                        AppIconButton("Redo", enabled = e.canRedo, onClick = { vm.sfx(Sfx.CLICK); back(e::redo) }) { SmallIcon(Icons.Default.Redo) }
                        AppIconButton("Save", enabled = e.changed && song.notes > 0, onClick = { vm.closeEdit(true) }) { SmallIcon(Icons.Default.Check) }
                    }
                    Staff(vm, e, Modifier.fillMaxWidth().weight(1f)) { full = it; say = null }
                    // Whose instruments, kept with the song (Settings has what goes for the rest): only a choice once the game's are there.
                    @Composable fun whose() { if (vm.paintSound != null) { val ours = vm.onOurs(song); MenuChip(if (ours) "Handheld Studio" else MarioPaint.NAME, Icons.Default.MusicNote, listOf(MarioPaint.NAME, "Handheld Studio"), if (ours) 1 else 0) { k ->
                        if ((k == 1) != song.ours) { run(song.playedOn(k == 1)); if (!playing) e.instrument?.let { vm.hearNote(it, 8) } } } } }
                    Row(Modifier.fillMaxWidth().padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(say ?: if (full) "Three notes at most here." else "Tap: on/off. Drag: pitch.", style = MaterialTheme.typography.bodySmall, maxLines = 3, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        color = if (full) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 4.dp))
                    if (roomy) whose() }
                    Instruments(vm, e, if (wide) 16 else 8)
                    @Composable fun speed(m: Modifier) = Row(m, verticalAlignment = Alignment.CenterVertically) {
                        Text("Speed", style = MaterialTheme.typography.titleSmall)
                        AppSlider("Speed", song.slider.toFloat(), { v -> if (v.roundToInt() != song.slider) run(song.fast(v.roundToInt()), "speed") }, Modifier.weight(1f).padding(horizontal = 8.dp), valueRange = 0f..PaintSong.FASTEST.toFloat())
                        Text("${song.bpm}", style = MaterialTheme.typography.bodyMedium) }
                    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        AppIconButton(if (playing) "Stop" else "Play", enabled = playing || song.notes > 0, quiet = !playing, onClick = { if (playing) { vm.sfx(Sfx.CLOSE); vm.stopSong() } else vm.playEdit(e.from) }) { GbIcon(if (playing) Icons.Default.Stop else Icons.Default.PlayArrow, gap = false) }
                        AppIconButton("To the start", onClick = { vm.sfx(Sfx.CLICK); e.from = 0; if (playing) vm.playEdit(0) }) { GbIcon(Icons.Default.SkipPrevious, gap = false) }
                        ChipRow(Modifier.weight(1f)) {
                            listOf(4, 3).forEach { b -> PxChip(song.beats == b, { vm.sfx(Sfx.CLICK); e.change(song.beating(b)) }, { Text("$b/4", own = true) }) }
                            PxChip(song.loops, { vm.sfx(Sfx.CLICK); run(song.looping(!song.loops)) }, { Text("Loop") })
                            PxChip(song.steps < PaintSong.STEPS && e.from == song.steps - 1, { vm.sfx(Sfx.CLICK); run(song.ending(if (e.from == song.steps - 1) PaintSong.STEPS else e.from + 1)) }, { Text("End here") })
                            PxChip(false, { vm.sfx(Sfx.DELETED); full = false; e.change(song.cleared()) }, { Text("Clear") }, enabled = song.notes > 0)
                            if (!roomy) whose()
                        }
                        if (wide) speed(Modifier.width(260.dp))
                    }
                    if (!wide) speed(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 8.dp))
                }
            }
        }
    }
    if (naming) NameDialog(song.name, null, { n -> naming = false; e.change(song.named(n)) }) { vm.sfx(Sfx.CLOSE); naming = false }
    if (asking) AppDialog(onDismissRequest = { asking = false }, title = { Text("Keep your changes?") }, text = { Text("Kept in Handheld Studio.") },
        confirmButton = { AppButton(shape = btnShape(), onClick = { asking = false; vm.closeEdit(true) }) { Text("Keep") } },
        dismissButton = { Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            AppTextButton(shape = btnShape(), onClick = { asking = false; vm.closeEdit(false) }) { Text("Throw away") }
            AppTextButton(shape = btnShape(), onClick = { vm.sfx(Sfx.CLOSE); asking = false }) { Text("Back") } } })
}

/** All fifteen and the eraser, [across] in a row: always in reach. */
@Composable
private fun Instruments(vm: CamViewModel, e: SongEdit, across: Int) {
    val icons = vm.paintInstruments; val c = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        (0..PaintSong.INSTRUMENTS).chunked(across).forEach { row -> Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) { row.forEach { i ->
            val ins = i.takeIf { it < PaintSong.INSTRUMENTS }; val on = e.instrument == ins; val name = tr(ins?.let { PaintPlayer.NAMES[it] } ?: "Eraser")
            Box(Modifier.weight(1f).height(44.dp).clip(pxShape(6.dp)).background(PAPER).border(if (on) 3.dp else 1.dp, if (on) c.primary else c.outline, pxShape(6.dp))
                .semantics { contentDescription = name; selected = on }.clickable(role = Role.RadioButton) { e.instrument = ins; if (ins != null) vm.hearNote(ins, 8) else vm.sfx(Sfx.CLICK) }, contentAlignment = Alignment.Center) {
                if (ins != null) Canvas(Modifier.size(32.dp)) { picture(icons[ins], center, size.width) } else CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides INK) { SmallIcon(Icons.Default.Close, INK) }
            } } } }
    }
}

private val PAPER = Color(0xFFFDFBF4); private val INK = Color(0xFF26262E)
private fun DrawScope.picture(b: ImageBitmap, at: Offset, size: Float) { val s = size.roundToInt(); drawImage(b, dstOffset = IntOffset((at.x - s / 2f).roundToInt(), (at.y - s / 2f).roundToInt()), dstSize = IntSize(s, s), filterQuality = FilterQuality.None) }

/** A note held by a finger: from height [from] in [step], at [now] for the moment ([song]: with it there). */
private class Held(val step: Int, val from: Int, val now: PaintSong.Note, val song: PaintSong)

/** The staff: tap a place for a note, drag one up or down for another pitch, the numbers over it for where to play from. It moves along with the song. */
@Composable
private fun Staff(vm: CamViewModel, e: SongEdit, modifier: Modifier, onFull: (Boolean) -> Unit) {
    var held by remember(e) { mutableStateOf<Held?>(null) }
    val song = held?.song ?: e.song; val icons = vm.paintInstruments; val playing = vm.playingSong == EDITING; val main = MaterialTheme.colorScheme.primary
    val scroll = rememberScrollState(); val measurer = rememberTextMeasurer(); val small = MaterialTheme.typography.bodySmall.copy(color = INK)
    var heard by remember { mutableStateOf<Double?>(null) }
    var put by remember { mutableStateOf<Pair<Int, Int>?>(null) }; val pop = remember { Animatable(1f) }
    LaunchedEffect(playing) { if (!playing) { heard = null; return@LaunchedEffect }; while (true) withFrameNanos { heard = vm.heardStep() } }
    LaunchedEffect(put) { if (put != null) { pop.snapTo(1.5f); pop.animateTo(1f, tween(140)) } }
    BoxWithConstraints(modifier.background(PAPER)) {
        val d = LocalDensity.current; val top = 24.dp
        // Lines and spaces as high as fit; a picture covers two of them, as in the game.
        val row = ((maxHeight - top) / 15).coerceAtMost((maxWidth / 16).coerceIn(26.dp, 40.dp)); val step = maxOf(row * 1.9f, 36.dp) + 4.dp; val left = 8.dp
        val rowPx = with(d) { row.toPx() }; val stepPx = with(d) { step.toPx() }; val topPx = with(d) { top.toPx() } + with(d) { (maxHeight - top - row * 15).toPx() } / 2; val leftPx = with(d) { left.toPx() }; val seen = with(d) { maxWidth.toPx() }; val rulerPx = with(d) { top.toPx() }
        fun y(note: Int) = topPx + rowPx * (14 - note)
        val now = heard?.toInt()
        LaunchedEffect(now, playing) { if (playing && now != null) { val x = leftPx + now * stepPx - scroll.value; if (x < 0 || x > seen - 2 * stepPx) scroll.scrollTo((leftPx + (now - 1) * stepPx).roundToInt().coerceAtLeast(0)) } }
        LaunchedEffect(e.from) { val x = leftPx + e.from * stepPx - scroll.value; if (!playing && (x < 0 || x > seen - stepPx)) scroll.animateScrollTo((leftPx + (e.from - 1) * stepPx).roundToInt().coerceAtLeast(0)) }
        val says = tr("Staff")
        Box(Modifier.fillMaxSize().horizontalScroll(scroll)) {
            Canvas(Modifier.width(left * 2 + step * PaintSong.STEPS).fillMaxHeight().semantics { contentDescription = says }.pointerInput(e, stepPx, topPx, rowPx) {
                detectTapGestures { p -> val n = ((p.x - leftPx) / stepPx).toInt().coerceIn(0, PaintSong.STEPS - 1)
                    if (p.y < rulerPx) { if (n < e.song.steps) { vm.sfx(Sfx.CLICK); e.from = n; if (vm.playingSong == EDITING) vm.playEdit(n) } else { vm.sfx(Sfx.CLICK); e.change(e.song.ending(n + 1)); e.from = n; if (vm.playingSong == EDITING) vm.playEdit(n) }
                        return@detectTapGestures }
                    if (n >= e.song.steps) { vm.sfx(Sfx.ERROR); return@detectTapGestures }
                    val note = (14 - (p.y - topPx) / rowPx).roundToInt().coerceIn(1, PaintSong.HIGHEST); val was = e.song; val to = was.tapped(n, note, e.instrument)
                    if (to == null) { vm.sfx(Sfx.ERROR); onFull(true); return@detectTapGestures }
                    onFull(false); if (to === was) return@detectTapGestures
                    e.change(to); val ins = e.instrument
                    if (ins != null && to.has(n, note)) { put = n to note; vm.hearNote(ins, note) } else vm.sfx(Sfx.POP) } }.pointerInput(e, stepPx, topPx, rowPx) {
                // Up and down on a note: its pitch. Sideways stays the staff's own, and so does a touch next to every note.
                awaitEachGesture { val down = awaitFirstDown(); if (down.position.y < rulerPx) return@awaitEachGesture
                    val n = ((down.position.x - leftPx) / stepPx).toInt(); if (n !in 0 until e.song.steps) return@awaitEachGesture
                    val was = e.song; val note = was.nearest(n, 14 - (down.position.y - topPx) / rowPx) ?: return@awaitEachGesture
                    fun to(y: Float) { val h = (note.note + ((down.position.y - y) / rowPx).roundToInt()).coerceIn(1, PaintSong.HIGHEST)
                        // Over another note's line it waits where it was: it never takes one's place.
                        val s = was.moved(n, note.note, h) ?: return; val before = held?.now?.note ?: note.note
                        held = Held(n, note.note, PaintSong.Note(note.instrument, h), s); if (h != before) vm.hearNote(note.instrument, h) }
                    val first = awaitVerticalTouchSlopOrCancellation(down.id) { c, _ -> if (kotlin.math.abs(c.position.y - down.position.y) >= kotlin.math.abs(c.position.x - down.position.x)) c.consume() } ?: return@awaitEachGesture
                    try { onFull(false); to(first.position.y)
                        if (verticalDrag(first.id) { it.consume(); to(it.position.y) }) { currentEvent.changes.forEach { it.consume() }
                            held?.let { h -> if (h.now.note != h.from) e.song.moved(h.step, h.from, h.now.note)?.let { e.change(it); put = h.step to h.now.note } } }
                    } finally { held = null } } }) {
                val from = ((scroll.value - leftPx) / stepPx).toInt().coerceIn(0, PaintSong.STEPS - 1); val to = (from + (seen / stepPx).toInt() + 2).coerceAtMost(PaintSong.STEPS - 1)
                fun x(n: Int) = leftPx + n * stepPx
                val thin = 1.dp.toPx(); val x0 = scroll.value.toFloat(); val x1 = x0 + seen
                // Where it plays from, or what's heard.
                val at = now ?: e.from; drawRect(main.copy(alpha = 0.18f), Offset(x(at), 0f), Size(stepPx, size.height)); drawRect(main, Offset(x(at), rulerPx - 3 * thin), Size(stepPx, 3 * thin))
                for (k in listOf(4, 6, 8, 10, 12)) drawRect(INK, Offset(x0, y(k)), Size(x1 - x0, thin * 1.5f))
                for (n in from..to) { if (n % song.beats == 0) { drawRect(INK.copy(alpha = 0.55f), Offset(x(n), y(12)), Size(thin * 1.5f, y(4) - y(12)))
                        drawText(measurer, "${n / song.beats + 1}", Offset(x(n) + 4 * thin, 2 * thin), small) }
                    else drawRect(INK.copy(alpha = 0.18f), Offset(x(n), y(12)), Size(thin, y(4) - y(12))) }
                val end = x(song.steps)
                if (end < x1) { drawRect(INK.copy(alpha = 0.22f), Offset(end, 0f), Size(x1 - end, size.height)); drawRect(INK, Offset(end - 6 * thin, y(12)), Size(4 * thin, y(4) - y(12)))
                    if (song.loops) for (k in listOf(7, 9)) drawCircle(INK, 2.5f * thin, Offset(end - 12 * thin, y(k))) }
                // The one that's held is drawn last, over the others.
                val up = held; val all = (from..to).flatMap { n -> (PaintSong.VOICES - 1 downTo 0).mapNotNull { v -> song.note(n, v)?.let { n to it } } }.sortedBy { (n, note) -> up != null && n == up.step && note.note == up.now.note }
                for ((n, note) in all) {
                    // The one under the staff and those next to it stand on a line of their own.
                    if (note.note <= 2) drawRect(INK, Offset(x(n) + stepPx * 0.08f, y(2)), Size(stepPx * 0.84f, thin * 1.5f))
                    val part = (heard ?: 0.0) - n; val hop = if (now == n) kotlin.math.sin(Math.PI * part.coerceIn(0.0, 1.0)).toFloat() * rowPx * 0.6f else 0f
                    val big = if (up != null && n == up.step && note.note == up.now.note) 1.4f else if (put?.first == n && put?.second == note.note) pop.value else 1f
                    picture(icons[note.instrument], Offset(x(n) + stepPx / 2, y(note.note) - hop), rowPx * 1.9f * big) }
            }
        }
    }
}
