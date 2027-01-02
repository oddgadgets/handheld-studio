package dev.oddgadgets.handheldstudio

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Comment
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// A photo opened from any page: its look, frame, and what can be done with it.
/** Which screen a picture is on: off, the consoles' own as they're unlocked ([ConsoleScreens.shown]), or a TV. For photos and LSDj. */
@Composable
internal fun ScreenChips(vm: CamViewModel, l: LcdSpec, onPick: (LcdSpec) -> Unit) = ChipRow {
    PxChip(!l.enabled, { onPick(l.copy(enabled = false)) }, { Text("Off") })
    ConsoleScreens.shown(vm.unlocked).forEach { k ->
        PxChip(l.enabled && !l.crt && l.screen == k, { onPick(l.copy(enabled = true, crt = false, screen = k)) }, { Text(k.chip, own = k == ScreenKind.LIGHT) }, icon = k.icon)
    }
    // One CRT: a monitor or a living-room TV is its Cable and Glass (the owner: not two buttons).
    PxChip(l.enabled && l.crt, { onPick(l.copy(enabled = true, crt = true)) }, { Text("CRT") }, icon = Icons.Default.Tv)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PhotoDialog(vm: CamViewModel, photo: CameraSave.Photo?, around: List<CameraSave.Photo>, waitingTitle: String = "", entrance: Boolean = false, onGo: (CameraSave.Photo) -> Unit, onPrint: () -> Unit, onRecover: () -> Unit, onForget: () -> Unit, onUnkeep: () -> Unit = {}, onPut: () -> Unit = {}, onColors: () -> Unit = {}, onDelete: () -> Unit = {}, onDone: () -> Unit) {
    ShowingPicture(vm)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // GB mode: it grows out of its tile, in steps, and goes back into the tile of the photo that's open then.
    fun tile(): Offset? = photo?.let { vm.tileAt(it.index) }?.takeIf { vm.gbMode && vm.growPhotos && !entrance && TileSize.px > 0 }
    var from by remember { mutableStateOf(tile()) }
    val grown = remember { androidx.compose.animation.core.Animatable(if (from == null) 1f else 0f) }
    var card by remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
    // The picture's place in the card.
    var inner by remember { mutableStateOf<androidx.compose.ui.layout.LayoutCoordinates?>(null) }
    var pic by remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
    val onScreen = remember { arrayOfNulls<androidx.compose.ui.geometry.Rect>(1) }
    val atPic = Modifier.onGloballyPositioned { c -> onScreen[0] = androidx.compose.ui.geometry.Rect(c.positionOnScreen(), androidx.compose.ui.geometry.Size(c.size.width.toFloat(), c.size.height.toFloat())); inner?.takeIf { it.isAttached && c.isAttached }?.let { i -> pic = i.localBoundingBoxOf(c, clipBounds = false) } }
    // Player look: no steps; the block swings round and comes up past its place before it settles.
    val swing = vm.playerLook
    // 3DS: straight out of its tile with a bounce, and back.
    val bounce = vm.ctrLook && !swing
    // Where the photo is in the picture (its frame or border round it), and whether the picture is drawn yet: it grows
    // from the photo alone, and only once there's something to show.
    var window by remember { mutableStateOf<android.graphics.RectF?>(null) }
    LaunchedEffect(photo?.index, vm.lookKey) { photo?.let { p -> window = if (p.stereo != null) android.graphics.RectF(0f, 0f, 1f, 1f) else withContext(Dispatchers.Default) { vm.photoWindow(p) } } }
    var drawn by remember { mutableStateOf(photo == null) }
    val next = remember { NextPhoto() }
    val ready = card != null && pic != null && (drawn && window != null || from == null)
    LaunchedEffect(ready) {
        if (!ready) { kotlinx.coroutines.delay(600); if (!ready) drawn = true; if (window == null) window = android.graphics.RectF(0f, 0f, 1f, 1f) }
        else grown.animateTo(1f, if (bounce) androidx.compose.animation.core.spring(0.55f, 420f) else androidx.compose.animation.core.tween(if (swing) 460 else 220))
    }
    var leaving by remember { mutableStateOf(false) }
    val screen = androidx.compose.ui.platform.LocalWindowInfo.current.containerSize
    // A 3D photo just taken isn't kept yet: closing asks first.
    var askFresh by remember { mutableStateOf(false) }
    fun onDismiss() {
        if (vm.stereoFresh != null && vm.stereoFresh?.uri == photo?.stereo?.uri) { askFresh = true; return }
        val to = tile()?.takeIf { it.y in 0f..screen.height.toFloat() }
        if (leaving || to == null) { onDone(); return }
        leaving = true; from = to
        scope.launch { grown.animateTo(0f, androidx.compose.animation.core.tween(if (swing) 320 else 180)); onDone() }
    }
    if (askFresh) AppDialog(onDismissRequest = { askFresh = false }, title = { Text("Keep this photo?") },
        confirmButton = { AppButton(shape = btnShape(), onClick = { askFresh = false; vm.keepFresh() }) { GbIcon(Icons.Default.LibraryAdd); Text("Keep") } },
        dismissButton = { AppTextButton(shape = btnShape(), onClick = { askFresh = false; vm.dropFresh(); onDismiss() }) { Text("Discard") } })
    Dialog(::onDismiss, DialogProperties(usePlatformDefaultWidth = false)) {
        // The whole screen, so nothing is cut off on the way; a tap next to the card closes it.
        Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { onDismiss() } }, contentAlignment = Alignment.Center) {
        Card(Modifier.fillMaxWidth(0.94f).onGloballyPositioned { c -> card = androidx.compose.ui.geometry.Rect(c.positionOnScreen(), androidx.compose.ui.geometry.Size(c.size.width.toFloat(), c.size.height.toFloat())) }
            // The photo keeps its shape: the card is sized so the photo in it covers the tile, and opens up around it.
            .graphicsLayer {
                val f = from; val c = card; val p = pic
                val past = if (bounce) (grown.value - 1f).coerceAtLeast(0f) else 0f
                val g = if (swing || bounce) grown.value.coerceAtMost(1f) else kotlin.math.round(grown.value * 8f) / 8f
                if (past > 0f) { scaleX = 1f + past * 0.5f; scaleY = scaleX }
                if (f == null || g >= 1f) return@graphicsLayer
                val w = window
                if (c == null || p == null || w == null || !drawn) { alpha = 0f; return@graphicsLayer }
                transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0f)
                // The photo alone (its frame or border not yet) covers the tile, then everything opens out round it.
                val ph = androidx.compose.ui.geometry.Rect(p.left + p.width * w.left, p.top + p.height * w.top, p.left + p.width * w.right, p.top + p.height * w.bottom)
                val k = TileSize.px / ph.width; val z = (k + (1f - k) * g) * (if (swing) 1f + 0.07f * kotlin.math.sin(Math.PI.toFloat() * g) else 1f)
                scaleX = z; scaleY = z
                if (swing) { rotationY = -32f * (1f - g); rotationX = 12f * (1f - g); cameraDistance = 12f * density }
                translationX = (f.x - c.left - ph.center.x * k) * (1f - g); translationY = (f.y - c.top - ph.center.y * k) * (1f - g)
                clip = true
                shape = androidx.compose.foundation.shape.GenericShape { full, _ ->
                    addRect(androidx.compose.ui.geometry.Rect(ph.left * (1f - g), ph.top * (1f - g), ph.right + (full.width - ph.right) * g, ph.bottom + (full.height - ph.bottom) * g))
                }
            }.then(if (vm.playerLook) with(PlayerLook) { Modifier.panel(6.dp) } else Modifier)
            .pointerInput(Unit) { detectTapGestures { } }.textBox().screenGrid()) { Box(Modifier.onGloballyPositioned { inner = it }) {
            // The top row is level with the ✕ pinned beside it.
            Column(Modifier.verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val framedShape = vm.framedSize.let { (w, h) -> w / h.toFloat() }
                if (photo == null) {
                    // Opened before it was read: an empty screen until it comes off the cart.
                    Row(Modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(waitingTitle, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                        Spacer(Modifier.width(40.dp))
                    }
                    Box(atPic.pictureSize(framedShape).clip(pxShape(6.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
                        contentAlignment = Alignment.Center) { Text("Coming off the cart…", style = MaterialTheme.typography.bodySmall) }
                } else {
                val p = photo
                // The LCD look takes a moment to draw, so the preview is made off the main thread.
                // Drawn at the save size, so zooming in shows exactly what gets saved, dot grid and all.
                val made by produceState<Pair<Int, Reel>?>(null, p, vm.lookKey) {
                    if (p.stereo == null) value = p.index to withContext(Dispatchers.Default) { val t = vm.turnOf(p); val all = p.stills; Reel(all.size) { vm.exportBitmap(all[it], t).asImageBitmap() }.also { it.at(0) } }
                }
                // Whose picture this is: a moment behind the photo.
                val whose = made?.first
                // An animation plays its frames here too.
                // With its song, as in the video, once that's asked for (the note in its corner).
                val song = if (p.frames != null && p.stereo == null && p.inLibrary) vm.songOf(p.song) else null; val heard = "reel ${p.index}"; val sings = song != null && vm.playingSong == heard
                fun hush() { if (vm.playingSong == heard) vm.stopSong() }
                androidx.compose.runtime.DisposableEffect(p.index, song?.key) { onDispose { hush() } }
                androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_STOP) { hush() }
                val bmp = made?.second?.playing(p.frameMs.coerceAtLeast(60).toLong(), if (sings) vm::heardSecs else null)
                if ((bmp != null || p.stereo != null) && !drawn) androidx.compose.runtime.SideEffect { drawn = true }
                // What Save and Keep take a copy of.
                androidx.compose.runtime.SideEffect { vm.shown = { bmp?.let { b -> onScreen[0]?.let { Shown(it, b) } } } }
                var commenting by remember(p.index) { mutableStateOf(false) }; var spotting by remember(p.index) { mutableStateOf(false) }
                val at = around.indexOfFirst { it.index == p.index }
                fun go(d: Int) { if (at >= 0) around.getOrNull(at + d)?.let { vm.sfx(Sfx.SWISH); next.go(d, if (p.stereo != null) next.stereo else bmp); onGo(it) } }
                // As tall as the ✕ pinned beside it, which would cover the photo's corner.
                Row(Modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    // Library photos can be renamed: tap the name.
                    var renaming by remember(p.index) { mutableStateOf(false) }
                    var name by remember(p.index) { mutableStateOf(p.title) }
                    val canRename = p.inLibrary && !p.deleted && p.stereo == null
                    Text(name + if (p.deleted) " (deleted)" else "", own = canRename && name.none { it.isDigit() }, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).then(if (canRename) Modifier.clickable { renaming = true } else Modifier))
                    if (renaming) {
                        var text by remember { mutableStateOf(p.title.substringBefore(" · ")) }
                        AppDialog(onDismissRequest = { renaming = false }, title = { Text("Name") },
                            text = { AppTextField(text, { text = it.take(40) }, singleLine = true) },
                            confirmButton = { AppTextButton(shape = btnShape(), enabled = text.isNotBlank(), onClick = {
                                vm.renameLibrary(p, text); name = text.trim() + p.title.substringAfter(" · ", "").let { if (it.isEmpty()) "" else " · $it" }; renaming = false
                            }) { Text("Rename") } },
                            dismissButton = { AppTextButton(shape = btnShape(), onClick = { renaming = false }) { Text("Cancel") } })
                    }
                    // Narrow, so the name stays on one line (the 3DS buttons have a width of their own).
                    val slim = if (LocalCtrLook.current) Modifier else Modifier.width(40.dp); val snug = PaddingValues(0.dp)
                    if (p.inLibrary && !p.deleted) { val star = vm.isFavorite(p)
                        AppTextButton(shape = btnShape(), onClick = { vm.toggleFavorite(listOf(p)) }, contentPadding = snug, modifier = slim.semantics { contentDescription = tr(if (star) "Unfavorite" else "Favorite") }) {
                            Box(Modifier.starPop(star, p.index)) { GbIcon(if (star) Icons.Default.Star else Icons.Default.StarBorder, gap = false) } } }
                    if (at >= 0 && around.size > 1) {
                        AppTextButton(shape = btnShape(), enabled = at > 0, modifier = slim.semantics { contentDescription = tr("Previous") }, contentPadding = snug, onClick = { go(-1) }) { Text("<") }
                        // The width of the longest one, so < and > stay put while going through them.
                        Text("${at + 1} / ${around.size}", style = MaterialTheme.typography.bodySmall, maxLines = 1, softWrap = false, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            modifier = Modifier.padding(horizontal = 4.dp).widthIn(min = if (around.size > 9) 48.dp else 32.dp))
                        AppTextButton(shape = btnShape(), enabled = at < around.size - 1, modifier = slim.semantics { contentDescription = tr("Next") }, contentPadding = snug, onClick = { go(1) }) { Text(">") }
                    }
                    Spacer(Modifier.width(40.dp))
                }
                // All of them by themselves, from this one on.
                val shows = around.filter { !it.deleted && !it.empty }
                var showing by remember { mutableStateOf(false) }
                val showButton: @Composable () -> Unit = { if (shows.size > 1 && !p.deleted) AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { vm.sfx(Sfx.OPEN); showing = true }) {
                    GbIcon(Icons.Default.PlayArrow); Text("Slide show") } }
                if (showing) SlideShow(vm, shows, p) { showing = false; if (it.index != p.index) onGo(it) }
                // A 3D photo: the same viewer, with what a 3D photo has instead of palette, frame and screen.
                // Its own viewer per photo: nothing of the last one left in it.
                if (p.stereo != null) androidx.compose.runtime.key(p.stereo.uri) { StereoView(vm, p, next, atPic, onSwipe = { go(it) }, onDismiss = { onDismiss() },
                    onRecover = onRecover, onForget = onForget, onRemove = onUnkeep, onDelete = onDelete, showButton = showButton) } else {
                // Waited for: it plays in with the load-in effect at full size, then the finished picture takes over.
                var playIn by remember(p.index) { mutableStateOf(entrance && vm.turnOf(p) == 0) }
                if (playIn) LaunchedEffect(p.index) { kotlinx.coroutines.delay(loadFxMs(vm.effectFor(p.index)) + 150); playIn = false }
                val b = bmp
                // The frame and screen look are there from the first moment: the same picture with a blank photo,
                // with the photo playing in through the window (dot gaps on top when the screen look is on).
                val shell by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, p.index, vm.lookKey) {
                    val blank = CameraSave.Photo(p.index, -1, 128, 112, ByteArray(128 * 112), deleted = false, empty = false)
                    value = withContext(Dispatchers.Default) { evenPixels(vm.exportBitmap(blank, 0), 2).asImageBitmap() }
                }
                val sh = shell
                if (playIn || b == null) Box(atPic.pictureSize((b ?: sh)?.let { it.width.toFloat() / it.height } ?: (128f / 112f)),
                    contentAlignment = Alignment.Center) {
                    if (playIn && sh != null) BoxWithConstraints(Modifier.fillMaxSize()) {
                        Image(sh, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds, filterQuality = FilterQuality.Low)
                        // The window in the shell: the frame is centred on the 128×112 photo, at the shell's own scale.
                        val k = sh.width / 2f / (if (vm.lcd.enabled) maxOf(vm.scale, LcdSpec.MIN_SCALE) else vm.scale).toFloat()
                        val fw = k; val fh = sh.height * k / sh.width
                        val left = ((fw / 2f).toInt() - 64) / fw; val top = ((fh / 2f).toInt() - 56) / fh
                        Box(Modifier.offset(x = maxWidth * left, y = maxHeight * top).size(maxWidth * (128f / fw), maxHeight * (112f / fh))) {
                            LiveThumb(p.index, p, vm.palette, vm.effectFor(p.index), vm::loadSound, bare = true)
                            if (vm.lcd.enabled && !vm.lcd.crt) DotGaps(Color(0xFF000000 or vm.palette.colors[0].toLong()), if (vm.lcd.boldGrid) 0.20f else 0.12f)
                        }
                    }
                    else if (playIn) LiveThumb(p.index, p, vm.palette, vm.effectFor(p.index), vm::loadSound)
                    // The bare photo until it's drawn with its border and screen look.
                    else Image(remember(p, vm.palette) { evenPixels(PhotoRenderer.render(p, vm.palette)).asImageBitmap() }, null, Modifier.fillMaxSize(), filterQuality = FilterQuality.Low)
                } else ZoomImage(b, tr("${p.title}. Pinch or double-tap to zoom, swipe for the next photo."), Modifier.turnsOver(b, vm.turnOf(p), whose).then(atPic.nextPhoto(vm, next, there = whose == p.index).pictureSize(b.width.toFloat() / b.height)), key = p,
                    onSwipe = { d -> go(d) }, over = { if (p.frames == null) WipedOff(vm, b, whose, CardDefaults.cardColors().containerColor, vm.turnOf(p))
                        else if (song != null) Box(Modifier.fillMaxSize().padding(6.dp), contentAlignment = Alignment.BottomEnd) {
                            AppIconButton(if (sings) "Stop" else "Play its song", onClick = { if (sings) vm.sfx(Sfx.CLOSE); vm.playSong(heard, song) }, quiet = !sings,
                                modifier = if (vm.playerLook || vm.ctrLook) Modifier else Modifier.clip(pxShape(6.dp)).background(MaterialTheme.colorScheme.surface)) { GbIcon(if (sings) Icons.Default.Stop else Icons.Default.MusicNote, gap = false) } } })
                // Quick controls in two groups: changes show in the picture right away.
                val l = vm.lcd
                // GB mode: what folds out under the three buttons (0 = nothing), so they stay where they were tapped.
                var fold by remember { mutableIntStateOf(0) }
                val sc = if (l.enabled) maxOf(vm.scale, LcdSpec.MIN_SCALE) else vm.scale
                val gbLook = LocalGbLook.current
                val frameName = frameName(vm)
                // A colour photo has its own colours instead of a palette; an animation has them per picture, so there is nothing to set here.
                // Drawing and stamps, on a copy: one photo, grey or colour. For a Mario Paint picture that's what the colour mixer is
                // for a photo, so it's up there in its place, and only there.
                val draw: (() -> Unit)? = if (p.color?.complete != false && p.parts == null && !p.empty) ({ onDismiss(); vm.sfx(Sfx.OPEN); vm.drawPhoto(p) }) else null
                val drawn = p.color != null && p.paint; val drawFirst = drawn && draw != null && !p.deleted
                val colors: (() -> Unit)? = if (p.color != null && !drawn && p.frames == null && p.inLibrary && !p.deleted) onColors else null
                // What a choice brings or takes away opens and closes.
                Column(Modifier.fillMaxWidth().opensUp(vm), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                GroupLabel("Picture")
                if (gbLook) {
                    fun fold(n: Int) { vm.sfx(Sfx.CLICK); fold = if (fold == n) 0 else n }
                    ChipRow {
                        if (p.color == null) PxChip(fold == 1, { fold(1) }, { Text("Palette") }, icon = Icons.Default.Palette)
                        else if (colors != null) PxChip(false, { vm.sfx(Sfx.CLICK); colors() }, { Text("Colors…") }, icon = Icons.Default.Palette)
                        else if (drawFirst) PxChip(false, { draw!!() }, { Text("Draw") }, icon = Icons.Default.Brush)
                        // A tap opens or closes its row; holding switches it off (or the last one back on).
                        PxChip(fold == 2, { fold(2) }, { Text("Frame") }, icon = FrameIcon, modifier = Modifier.onHold { vm.toggleFrame() })
                        if (vm.borders.isNotEmpty()) PxChip(fold == 3, { fold(3) }, { Text("Border") },
                            icon = if (vm.borders.any { it.id == vm.around }) Icons.Default.Tv else Icons.Default.TvOff, modifier = Modifier.onHold { vm.toggleBorder() })
                        PxChip(false, { vm.turnPhoto(p) }, { Text("Rotate") }, icon = Icons.Default.RotateRight)
                    }
                    if (fold == 1 && p.color == null) PaletteStrip(vm)
                    // This photo in each frame (there can be a lot of saved ones), and what the picked one can do.
                    if (fold == 2) {
                        FrameStrip(vm, p)
                        if (vm.framePickedOwn) PxChip(false, { vm.drawPicked() }, { Text("Edit border") }, icon = Icons.Default.Edit)
                        if (vm.frame != FrameMode.NONE) InkStrip(vm, around = false)
                        if (vm.frame == FrameMode.CUSTOM) FrameImageControls(vm)
                    }
                    // Around all of that: a Super Game Boy border.
                    if (fold == 3) {
                        AroundStrip(vm, p)
                        if (vm.borders.any { it.id == vm.around }) InkStrip(vm, around = true)
                        if (vm.borders.any { it.id == vm.around && it.player }) PxChip(vm.playerStretch, { vm.togglePlayerStretch() }, { Text("Stretch") }, icon = Icons.Default.Fullscreen)
                    }
                    // Save size: one sideways row, like the palettes (the screen look needs ×6 or more for its dots).
                    GroupLabel("Size")
                    ScrollRow(gap = 6.dp) {
                        ((if (l.enabled) LcdSpec.MIN_SCALE else 1)..10).forEach { n ->
                            PxChip(sc == n, { vm.sfx(Sfx.CLICK); vm.updateScale(n) }, { Text("×$n") })
                        }
                    }
                    // The shape it's saved and shared in, for where it's going: filled out round it, never cut.
                    if (p.stereo == null) { GroupLabel("Shape"); ChipRow { ExportShape.entries.forEach { e ->
                        PxChip(vm.shape == e, { vm.sfx(Sfx.CLICK); vm.pickShape(e) }, { Text(e.label) }, modifier = Modifier.chosen(vm.shape == e)) } } }
                } else {
                    // Without GB mode: ordinary drop-down menus.
                    ChipRow {
                        val order = vm.paletteOrder; val pals = order.map { vm.palettes[it] }
                        @Composable fun inks(around: Boolean) { val inks = Inks(vm, around); MenuChip((if (around) "Border colors: " else "Frame colors: ") + inks.items[inks.picked].first, Icons.Default.Palette, inks.items.map { it.first }, inks.picked, onPick = inks::pick) }
                        if (colors != null) PxChip(false, colors, { Text("Colors…") }, icon = Icons.Default.Palette)
                        else if (drawFirst) PxChip(false, draw!!, { Text("Draw") }, icon = Icons.Default.Brush)
                        else if (p.color == null) MenuChip("Palette: ${vm.palette.short}", Icons.Default.Palette, pals.map { it.name }, pals.indexOfFirst { it.name == vm.palette.name },
                            leading = { i -> Row(Modifier.size(40.dp, 16.dp).clip(pxShape(3.dp))) { pals[i].colors.forEach { c -> Box(Modifier.weight(1f).fillMaxHeight().background(Color(0xFF000000 or c.toLong()))) } } }) { vm.selectPalette(order[it]) }
                        val fc = frameChoices(vm)
                        MenuChip("Frame: $frameName", FrameIcon, fc.map { it.label },
                            fc.indexOfFirst { it.picked(vm) }) { i -> fc[i].pick(vm) }
                        if (vm.frame != FrameMode.NONE) inks(around = false)
                        val sgb = vm.borders
                        if (vm.borders.isNotEmpty()) MenuChip("Border: ${aroundName(vm)}", Icons.Default.Tv, listOf("None") + sgb.map { it.name }, sgb.indexOfFirst { it.id == vm.around } + 1) { i ->
                            vm.pickAround(if (i == 0) 0L else sgb[i - 1].id)
                        }
                        if (sgb.any { it.id == vm.around }) inks(around = true)
                        if (sgb.any { it.id == vm.around && it.player }) PxChip(vm.playerStretch, { vm.togglePlayerStretch() }, { Text("Stretch") }, icon = Icons.Default.Fullscreen)
                    }
                    // What it's saved as on a row of its own: behind the colours and frames it was out of sight.
                    ChipRow {
                        val sizes = ((if (l.enabled) LcdSpec.MIN_SCALE else 1)..10).toList()
                        MenuChip("Size: ×$sc", Icons.Default.PhotoSizeSelectLarge, sizes.map { "×$it" }, sizes.indexOf(sc)) { vm.updateScale(sizes[it]) }
                        if (p.stereo == null) MenuChip("Shape: ${tr(vm.shape.label)}", Icons.Default.CropSquare, ExportShape.entries.map { it.label }, vm.shape.ordinal) { vm.pickShape(ExportShape.entries[it]) }
                        PxChip(false, { vm.turnPhoto(p) }, { Text("Rotate") }, icon = Icons.Default.RotateRight)
                        if (vm.framePickedOwn) PxChip(false, { vm.drawPicked() }, { Text("Edit border") }, icon = Icons.Default.Edit)
                    }
                    if (vm.frame == FrameMode.CUSTOM) FrameImageControls(vm)
                }
                if (p.frames != null && p.stereo == null) { GroupLabel("Save as"); ChipRow { ClipChips(vm)
                    // Only a video has sound.
                    val songs = vm.videoSongs; if (vm.clips && p.inLibrary && songs.isNotEmpty()) { val on = vm.songOf(p.song)
                        MenuChip("Song: ${on?.name ?: "None"}", Icons.Default.MusicNote, listOf("None") + songs.map { it.name.ifBlank { "(no name)" } }, songs.indexOfFirst { it.key == on?.key } + 1) { vm.pickSong(p, songs.getOrNull(it - 1)) } } } }
                GroupLabel("Screen look")
                ScreenChips(vm, l) { vm.updateLcd(it) }
                if (l.enabled && l.crt) {
                    fun pick(n: LcdSpec) { vm.sfx(Sfx.CLICK); vm.updateLcd(n) }
                    if (LocalGbLook.current) {
                        GroupLabel("Cable")
                        ChipRow { Cable.entries.forEach { c -> PxChip(l.cable == c, { pick(l.copy(cable = c)) }, { Text(c.label) }) } }
                        // Where the TV is from only shows with composite.
                        if (l.cable == Cable.COMPOSITE) ChipRow { listOf(false, true).forEach { eu -> PxChip(l.pal == eu, { pick(l.copy(pal = eu)) }, { Text(if (eu) "PAL" else "NTSC") }) } }
                        GroupLabel("Glass")
                        ChipRow { Mask.entries.forEach { m -> PxChip(l.mask == m, { pick(l.copy(mask = m)) }, { Text(m.label) }) } }
                    } else ChipRow {
                        MenuChip("Cable: ${l.cable.label}", Icons.Default.Cable, Cable.entries.map { it.label }, l.cable.ordinal) { vm.updateLcd(l.copy(cable = Cable.entries[it])) }
                        if (l.cable == Cable.COMPOSITE) MenuChip("TV: " + if (l.pal) "PAL" else "NTSC", Icons.Default.Tv, listOf("NTSC", "PAL"), if (l.pal) 1 else 0) { vm.updateLcd(l.copy(pal = it == 1)) }
                        MenuChip("Glass: ${l.mask.label}", Icons.Default.Grain, Mask.entries.map { it.label }, l.mask.ordinal) { vm.updateLcd(l.copy(mask = Mask.entries[it])) }
                    }
                }
                if (l.enabled && !l.crt && l.screen in listOf(ScreenKind.DMG, ScreenKind.POCKET)) ChipRow {
                    run {
                        PxChip(l.shadow > 0, { vm.updateLcd(l.copy(shadow = (l.shadow + 1) % 3)) },
                            { Text("Shadow: " + listOf("none", "soft", "strong")[l.shadow]) }, icon = Icons.Default.Layers)
                        PxChip(l.boldGrid, { vm.updateLcd(l.copy(boldGrid = !l.boldGrid)) }, { Text("Bold grid") }, icon = Icons.Default.GridOn)
                        PxChip(l.grain, { vm.updateLcd(l.copy(grain = !l.grain)) }, { Text("Grain") }, icon = Icons.Default.Grain)
                        PxChip(l.bezel, { vm.updateLcd(l.copy(bezel = !l.bezel)) }, { Text("Edge shade") }, icon = Icons.Default.Vignette)
                    }
                }
                }
                if (p.deleted) {
                    // On the cartridge it needs the reader; the library's bin is on the phone.
                    val can = p.inLibrary || vm.canEditCart
                    Text(if (p.inLibrary) p.binnedAt?.let { Library.hoursLeft(it) }?.let { "In the bin: gone in $it h." } ?: "In the bin."
                        else "Deleted, but still there until new pictures are taken.", style = MaterialTheme.typography.bodySmall)
                    if (p.slot >= 0 || p.inLibrary) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AppButton(shape = btnShape(), enabled = can, onClick = onRecover) { GbIcon(Icons.Default.Restore); Text("Recover") }
                        AppOutlinedButton(shape = btnShape(), border = outlineBorder(), enabled = can, onClick = onForget,
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text("Delete forever…") }
                    }
                }
                ChipRow {
                    // Off the cartridge, Keep (to the library) comes first: that's what you'll mostly want; Save is for the phone's pictures.
                    val onCartOnly = !p.inLibrary
                    if (onCartOnly) {
                        val kept = vm.inLibrary(p)
                        AppButton(shape = btnShape(), enabled = !kept, onClick = {
                            vm.addToLibrary(listOf(p))
                        }) {
                            GbIcon(if (kept) Icons.Default.LibraryAddCheck else Icons.Default.LibraryAdd); Text(if (kept) "Kept" else "Keep")
                        }
                    }
                    SaveToButton(onClick = { vm.savePhoto(p) }) { GbIcon(Icons.Default.Download); Text("Save") }
                    AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { sharePhotos(context, scope, vm, listOf(p), posted = false) }) {
                        GbIcon(Icons.Default.Share); Text("Share")
                    }
                    showButton()
                    AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = onPrint) { GbIcon(Icons.Default.Print); Text("Print") }
                    if (draw != null && !drawFirst) AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = draw) {
                        GbIcon(Icons.Default.Brush); Text("Draw")
                    }
                    TagsButton(vm, p)
                    if (vm.canComment(p)) AppOutlinedButton(shape = btnShape(), border = outlineBorder(), enabled = p.inLibrary || vm.canEditCart, onClick = { vm.sfx(Sfx.OPEN); commenting = true }) {
                        GbIcon(Icons.AutoMirrored.Default.Comment); Text("Comment")
                    }
                    if (!p.inLibrary && vm.canComment(p)) AppOutlinedButton(shape = btnShape(), border = outlineBorder(), enabled = vm.canEditCart || (p.info?.spots ?: 0) > 0, onClick = { vm.sfx(Sfx.OPEN); spotting = true }) {
                        GbIcon(Icons.Default.TouchApp); Text("Hotspots")
                    }
                    // The library keeps a copy on the phone, safe from erasing the camera.
                    if (p.inLibrary && !p.deleted) {
                        // An animation or merge: back into the photos it's made of.
                        if (p.parts != null) AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = {
                            onDismiss(); vm.editMerge(p)
                        }) { GbIcon(Icons.Default.Edit); Text("Edit") }
                        if (p.parts != null) AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = {
                            vm.libraryItem(p)?.let { vm.splitParts(it.id) }; onDismiss()
                        }) { GbIcon(Icons.Default.Layers); Text("Split into photos") }
                        AppOutlinedButton(shape = btnShape(), border = outlineBorder(), enabled = vm.canEditCart && vm.save != null && p.width == GbPicture.W && p.height == GbPicture.H,
                            onClick = onPut) { GbIcon(Icons.Default.VideogameAsset); Text("Put on cartridge") }
                        // Only for who has the game.
                        if (vm.hasPaint && p.stereo == null && !p.empty && p.color?.complete != false) AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { onDismiss(); vm.toPaint(p) }) { GbIcon(Icons.Default.SaveAlt); Text("To Mario Paint") }
                        AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = onUnkeep,
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)) { GbIcon(Icons.Default.Delete); Text("Remove") }
                    } else if (!p.inLibrary) {
                        if (vm.isLost(p)) AppTonalButton(shape = btnShape(), border = pxBorder(), enabled = vm.canEditCart && vm.save != null,
                            onClick = { onDismiss(); vm.putBack(listOf(p)) }) { GbIcon(Icons.Default.Restore); Text("Put back") }
                        if (p.slot >= 0) AppOutlinedButton(shape = btnShape(), border = outlineBorder(), enabled = vm.canEditCart, onClick = onDelete,
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)) { GbIcon(Icons.Default.Delete); Text("Delete") }
                    }
                }
                if (commenting) CommentDialog(p.info?.comment.orEmpty(), if (p.inLibrary) null else vm.save?.japanese == true, { commenting = false }) { vm.setComment(p, it) }
                if (spotting) HotspotsDialog(vm, p) { spotting = false }
                // The untouched picture, for archiving or other tools.
                AppTextButton(shape = btnShape(), onClick = { vm.saveOriginal(p) }, contentPadding = PaddingValues(horizontal = 4.dp)) {
                    Text("Save original (${p.width} × ${p.height})", style = MaterialTheme.typography.bodySmall)
                }
                // The saved file's real size.
                b?.let { val (w, h) = if (p.stereo == null) vm.shape.size(it.width, it.height) else it.width to it.height; Text("$w × $h px · ${frameLine(vm)}${l.label?.let { " · $it" } ?: ""}",
                    style = MaterialTheme.typography.bodySmall) }
                p.info?.line?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                }
                }
            }
            // Pinned: stays at the top right however far the viewer is scrolled.
            Box(Modifier.align(Alignment.TopEnd).padding(6.dp).then(if (LocalPlayerLook.current) with(PlayerLook) { Modifier.panel(4.dp) }
                else Modifier.clip(pxShape(8.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.9f)))) {
                CloseButton(::onDismiss)
            }
            androidx.compose.runtime.DisposableEffect(Unit) { vm.photoOpen = true; onDispose { vm.photoOpen = false; vm.shown = null } }
            Box(Modifier.matchParentSize()) { FramesOutOverlay(vm, inside = true) }
        } }
        SaveOverlay(vm, inside = true, emptyMap())
        KeepOverlay(vm)
        }
    }
}

/** Types the comment that goes with a photo, in the letters the camera has ([japanese] null: either camera's). */
@Composable
private fun CommentDialog(now: String, japanese: Boolean?, onDismiss: () -> Unit, onWrite: (String) -> Unit) {
    var text by remember { mutableStateOf(now) }; var no by remember { mutableStateOf(false) }
    AppDialog(onDismissRequest = onDismiss, title = { Text("Comment") },
        text = { AppTextField(text, { t -> PhotoInfo.fit(t, japanese).let { no = it.length < t.length && it.length < PhotoInfo.COMMENT_MAX; text = it } }, Modifier.fillMaxWidth(), singleLine = true,
            supportingText = { Text(if (no) "The camera doesn't have that letter." else "${text.length} / ${PhotoInfo.COMMENT_MAX}") }) },
        confirmButton = { SaveToButton(enabled = text.trim() != now, onClick = { onWrite(text); onDismiss() }) { Text("Write") } },
        dismissButton = { AppTextButton(shape = btnShape(), onClick = onDismiss) { Text("Cancel") } })
}

/** A chip that opens an ordinary drop-down menu of [items], the picked one ticked. */
@Composable
internal fun MenuChip(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, items: List<String>, selected: Int,
                     leading: (@Composable (Int) -> Unit)? = null, onPick: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        PxChip(open, { open = true }, { Row(verticalAlignment = Alignment.CenterVertically) { Text(label); Spacer(Modifier.width(4.dp)); SmallIcon(Icons.Default.ArrowDropDown) } }, icon = icon)
        AppMenu(open, { open = false }) {
            items.forEachIndexed { i, t ->
                // Opens at the picked one, however far down the list it is.
                val here = remember { androidx.compose.foundation.relocation.BringIntoViewRequester() }
                if (i == selected) LaunchedEffect(Unit) { withFrameNanos { }; here.bringIntoView() }
                DropdownMenuItem(text = { Text(t) }, onClick = { open = false; onPick(i) }, modifier = Modifier.bringIntoViewRequester(here),
                    leadingIcon = leading?.let { f -> { f(i) } },
                    trailingIcon = if (i == selected) ({ Icon(Icons.Default.Check, tr("Picked")) }) else null)
            }
        }
    }
}

/** ✕ at the top right of a pop-up. */
@Composable
private fun CloseButton(onClick: () -> Unit) {
    AppIconButton("Close", onClick = onClick) { SmallIcon(Icons.Default.Close) }
}

@Composable
internal fun ColorDialog(initial: Int, onDismiss: () -> Unit, onPick: (Int) -> Unit) {
    var r by remember { mutableFloatStateOf(((initial shr 16) and 0xFF).toFloat()) }
    var g by remember { mutableFloatStateOf(((initial shr 8) and 0xFF).toFloat()) }
    var b by remember { mutableFloatStateOf((initial and 0xFF).toFloat()) }
    val rgb = (r.toInt() shl 16) or (g.toInt() shl 8) or b.toInt()
    AppDialog(
        onDismissRequest = onDismiss,
        title = { Text("Custom color") },
        text = {
            Column {
                Box(Modifier.fillMaxWidth().height(48.dp).clip(pxShape(8.dp)).background(Color(0xFF000000 or rgb.toLong())))
                Text("#%06X".format(rgb), Modifier.padding(vertical = 8.dp))
                listOf(Triple("R", r) { v: Float -> r = v }, Triple("G", g) { v: Float -> g = v }, Triple("B", b) { v: Float -> b = v })
                    .forEach { (label, value, set) ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(label, Modifier.width(20.dp))
                            AppSlider(when (label) { "R" -> "Red"; "G" -> "Green"; else -> "Blue" }, value, set, valueRange = 0f..255f, modifier = Modifier.weight(1f))
                        }
                    }
                Text("Saved as your Custom palette.", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { AppButton(shape = btnShape(), onClick = { onPick(rgb) }) { Text("Use") } },
        dismissButton = { AppTextButton(shape = btnShape(), onClick = onDismiss) { Text("Cancel") } },
    )
}

/**
 * An image you can pinch or double-tap to zoom and drag around when zoomed. One finger at 1x is left alone, so a
 * scrolling dialog around it still scrolls. Pixel-sharp once zoomed past 1 bitmap pixel per screen pixel.
 */
@Composable
internal fun ZoomImage(b: androidx.compose.ui.graphics.ImageBitmap, description: String, modifier: Modifier, key: Any? = null, onSwipe: ((Int) -> Unit)? = null, over: @Composable () -> Unit = {}) {
    val z = remember(key, b.width, b.height) { PicZoom() }
    BoxWithConstraints(modifier.clipToBounds().noGrid()) {
        val boxW = constraints.maxWidth.toFloat()
        androidx.compose.runtime.SideEffect { z.box = androidx.compose.ui.geometry.Size(boxW, constraints.maxHeight.toFloat()) }
        // Even pixels at the fitted size (see evenPixels); zoomed in, the pixels are big enough to draw them plainly.
        val k = kotlin.math.ceil(boxW / b.width).toInt().coerceIn(1, 8)
        val even = remember(b, k) { if (k == 1 && boxW.toInt() == b.width) b else evenPixels(b.asAndroidBitmap(), k).asImageBitmap() }
        Image(
            even, description,
            modifier = Modifier.fillMaxSize()
                .pointerInput(z) { detectTapGestures(onDoubleTap = z::toggle) }
                .pointerInput(z) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        // Not zoomed in: a sideways swipe goes to the next or previous photo.
                        var swipe = 0f; var pinched = false
                        do {
                            val event = awaitPointerEvent()
                            val pinching = event.changes.count { it.pressed } >= 2
                            if (pinching) pinched = true
                            if (pinching || z.on) {
                                z.by(event)
                                event.changes.forEach { if (it.positionChanged()) it.consume() }
                            } else swipe += event.calculatePan().x
                        } while (event.changes.any { it.pressed })
                        if (onSwipe != null && !pinched && !z.on && abs(swipe) > boxW * 0.2f) onSwipe(if (swipe < 0) 1 else -1)
                    }
                }
                .zoomed(z),
            contentScale = ContentScale.FillBounds,
            filterQuality = if (z.zoom > 1.5f) FilterQuality.None else FilterQuality.Low,
        )
        if (!z.on) over()
    }
}
