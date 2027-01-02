package dev.oddgadgets.handheldstudio

import kotlin.math.roundToInt
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.ui.draw.alpha
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Share
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Merge…: two or more photos into one picture (Double exposure, HDR, Panorama → the library) or an animation
 * (a GIF, saved or shared), or a whole roll on a contact sheet. Modes that need same-size photos only show when they are.
 */
@Composable
fun MergeDialog(vm: CamViewModel, given: List<CameraSave.Photo>, onDismiss: () -> Unit) {
    // The photos in order: reorder or take out (at least two stay).
    var photos by remember(given) { mutableStateOf(given) }
    val same = photos.all { it.width == photos[0].width && it.height == photos[0].height }
    val modes = Merge.Mode.entries.filter { same || it == Merge.Mode.PANORAMA || it == Merge.Mode.SHEET }
    // Editing opens on what it was.
    val was = remember(given) { vm.mergeItem?.let { Merge.modeOf(it.from, it.frameMs, it.width, it.height, given[0].width to given[0].height, given.size) } }
    val wasSheet = remember(given) { vm.mergeItem?.takeIf { was?.first == Merge.Mode.SHEET }?.let { Merge.sheetOf(given.size, it.width, it.height)?.let { (a, n) -> Triple(a, n, it.pixels[0].toInt() == 3) } } }
    var picked by remember { mutableStateOf(was?.first ?: vm.mergeStart?.takeIf { it in modes } ?: if (given.size > 8) Merge.Mode.SHEET else modes.first()) }
    // A contact sheet: how many across (null = about square), numbers, dark paper.
    var across by remember(given) { mutableStateOf(wasSheet?.first) }
    var numbers by remember { mutableStateOf(wasSheet?.second ?: true) }
    var darkPaper by remember { mutableStateOf(wasSheet?.third ?: false) }
    // Photos of other sizes only go into a panorama or on a contact sheet.
    val mode = if (picked in modes) picked else modes.first()
    var blend by remember { mutableStateOf(Merge.Blend.DARKEN) }
    var mix by remember { mutableIntStateOf(8) }
    var vertical by remember { mutableStateOf(was?.second ?: false) }
    val delays = listOf(500, 250, 120)
    var speed by remember { mutableIntStateOf(vm.mergeItem?.frameMs?.takeIf { it > 0 }?.let { ms -> delays.indices.minBy { kotlin.math.abs(delays[it] - ms) } } ?: 1) }
    var adding by remember { mutableStateOf(false) }
    // A montage: which photo each part comes from (tap a part on the picture, or its row of numbers).
    var layout by remember { mutableStateOf(Merge.Layout.HALVES) }
    var from by remember(layout, photos.size) { mutableStateOf(List(layout.parts.size) { it % photos.size }) }
    var chosen by remember(given) { mutableIntStateOf(0) }
    // How the panorama's photos join: matched by itself (null while it looks), until changed by hand. [joint] = the one the buttons change.
    var matched by remember { mutableStateOf<List<Merge.Join>?>(null) }
    var byHand by remember { mutableStateOf<List<Merge.Join>?>(null) }
    var joint by remember { mutableIntStateOf(0) }
    LaunchedEffect(photos, vertical, mode) {
        matched = null; byHand = null; joint = joint.coerceIn(0, photos.size - 2)
        if (mode == Merge.Mode.PANORAMA) matched = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            photos.zipWithNext { a, b -> Merge.bestJoin(Triple(a.pixels, a.width, a.height), Triple(b.pixels, b.width, b.height), vertical) }
        }
    }
    val joins = byHand ?: matched ?: emptyList()
    /** Join [i] becomes [j], the others stay as they are in [all]. */
    fun setJoin(i: Int, j: Merge.Join, all: List<Merge.Join>) { vm.sfx(Sfx.CLICK); joint = i; byHand = List(photos.size - 1) { k -> if (k == i) j else all.getOrNull(k) ?: Merge.Join() } }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val w = photos[0].width; val h = photos[0].height
    // Same-size photos can be lined up; a panorama has its joins for that.
    val line = remember(photos.size, given) { LineUp(photos.size) }
    val lined = remember(photos, line.shifts, mode) { if (mode == Merge.Mode.PANORAMA || mode == Merge.Mode.SHEET) photos else line.apply(photos) }
    val wide = (across ?: Merge.across(photos.size)).coerceAtMost(minOf(photos.size, Merge.SHEET_ACROSS))
    val pics = lined.map { it.pixels }
    // The same merge on any grey layer list (the photos, or one colour channel of each).
    fun mergeOf(layer: List<ByteArray>, sizes: List<Pair<Int, Int>>): Triple<ByteArray, Int, Int>? = when (mode) {
        Merge.Mode.DOUBLE -> Triple(Merge.doubleExposure(layer, w, h, blend, mix / 16f), w, h)
        Merge.Mode.HDR -> Triple(Merge.hdr(layer, w, h), w, h)
        Merge.Mode.PANORAMA -> Merge.panorama(layer.mapIndexed { i, px -> Triple(px, sizes[i].first, sizes[i].second) }, vertical, joins)
        Merge.Mode.MONTAGE -> Triple(Merge.montage(layer, w, h, layout, from), w, h)
        Merge.Mode.SHEET -> if (photos.size > Merge.SHEET_MAX) null else Merge.sheet(layer.mapIndexed { i, px -> Triple(px, sizes[i].first, sizes[i].second) }, wide, numbers, darkPaper)
        Merge.Mode.ANIMATION -> null
    }
    val result: Triple<ByteArray, Int, Int>? = remember(lined, mode, blend, mix, vertical, joins, layout, from, wide, numbers, darkPaper) { mergeOf(pics, photos.map { it.width to it.height }) }
    // With a colour picture among them each channel is merged on its own, so the result is in colour.
    val resultColor: ColorCombine.Layers? = remember(lined, mode, blend, mix, vertical, joins, layout, from, wide, numbers, darkPaper) {
        if (mode == Merge.Mode.ANIMATION || result == null) null else photos.map { it.width to it.height }.let { sizes -> ColorCombine.perChannel(lined) { mergeOf(it, sizes) } }
    }
    // The animation's preview plays the frames at the chosen speed.
    var frame by remember { mutableIntStateOf(0) }
    LaunchedEffect(mode, speed) { while (mode == Merge.Mode.ANIMATION) { delay(delays[speed].toLong()); frame = (frame + 1) % photos.size } }
    val shown = result?.let { (px, rw, rh) -> CameraSave.Photo(96, -1, rw, rh, px, deleted = false, empty = false, color = resultColor) }
        // Lining up an animation: the photo being moved over the first one (or the second, for the first).
        ?: line.moving?.let { k -> val other = if (k == 0) 1 else 0; CameraSave.Photo(96, -1, w, h, Merge.doubleExposure(listOf(pics[other], pics[k]), w, h, Merge.Blend.AVERAGE, 0.5f), deleted = false, empty = false) }
        ?: lined[frame % lined.size]
    val bmp = remember(shown.pixels, shown.color, vm.palette) { evenPixels(PhotoRenderer.render(shown, vm.palette)).asImageBitmap() }
    AppDialog(
        onDismissRequest = onDismiss,
        properties = androidx.compose.ui.window.DialogProperties(dismissOnClickOutside = false),
        title = { Text(if (vm.mergeEditing != null) "Edit merge" else "Merge ${photos.size} photos") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()).opensUp(vm), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ChipRow { modes.forEach { m -> PxChip(mode == m, { vm.sfx(Sfx.CLICK); picked = m }, { Text(m.label) }) } }
                // The photos in order. Tap one, then ‹ › moves it and ✕ takes it out.
                ScrollRow(gap = 6.dp) {
                    photos.forEachIndexed { i, p ->
                        val thumb = remember(p, vm.palette) { evenPixels(PhotoRenderer.render(p, vm.palette)).asImageBitmap() }
                        // The picked one has a ring with a gap round it: a frame touching it read as part of the photo.
                        Image(thumb, tr(p.title), Modifier.clickable { vm.sfx(Sfx.CLICK); chosen = i }
                            .border(3.dp, if (i == chosen) MaterialTheme.colorScheme.primary else androidx.compose.ui.graphics.Color.Transparent).padding(5.dp)
                            .heightIn(max = 52.dp).aspectRatio(p.width.toFloat() / p.height).noGrid(), filterQuality = FilterQuality.Low)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    // Which one the buttons move.
                    Text("${chosen + 1}:", style = MaterialTheme.typography.titleSmall, own = true)
                    fun move(d: Int) { vm.sfx(Sfx.CLICK); fun <T> List<T>.moved() = toMutableList().also { l -> val x = l.removeAt(chosen); l.add(chosen + d, x) }
                        line.shifts = line.shifts.moved(); photos = photos.moved(); chosen += d }
                    @Composable fun small(text: String, what: String, on: Boolean, act: () -> Unit) = AppOutlinedButton(shape = btnShape(), border = outlineBorder(), enabled = on, onClick = act,
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(4.dp), modifier = Modifier.width(48.dp).semantics { contentDescription = tr(what) }) { Text(text) }
                    small("<", "Move left", chosen > 0) { move(-1) }
                    small(">", "Move right", chosen < photos.size - 1) { move(1) }
                    small("✕", "Take out", photos.size > 2) { vm.sfx(Sfx.CLOSE); photos = photos.filterIndexed { k, _ -> k != chosen }; chosen = chosen.coerceAtMost(photos.size - 1) }
                    AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { vm.sfx(Sfx.CLICK); adding = !adding }) { Text(if (adding) "Done" else "Add…") }
                }
                // Tap one to put it at the end.
                if (adding) {
                    val choices = remember(vm.library, vm.save) { vm.mergeChoices() }
                    if (choices.isEmpty()) Text("No photos yet.", style = MaterialTheme.typography.bodySmall)
                    else androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(choices.size) { i ->
                            val p = choices[i]
                            val thumb = remember(p, vm.palette) { evenPixels(PhotoRenderer.render(p, vm.palette)).asImageBitmap() }
                            Image(thumb, tr("Add ${p.title}"), Modifier.heightIn(max = 49.dp).aspectRatio(p.width.toFloat() / p.height).noGrid()
                                .clickable { vm.sfx(Sfx.POP); photos = photos + p; frame = 0 }, filterQuality = FilterQuality.Low)
                        }
                    }
                }
                // Fits inside the box whatever its shape (a stacked panorama is tall), so the buttons stay in view.
                val ratio = shown.width.toFloat() / shown.height
                androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth().heightIn(max = 280.dp), contentAlignment = androidx.compose.ui.Alignment.Center) {
                    Image(bmp, mode.label, Modifier.aspectRatio(ratio, matchHeightConstraintsFirst = ratio < 1f).noGrid().then(if (mode == Merge.Mode.PANORAMA) Modifier.dragsJoins(photos.map { it.width to it.height }, vertical, joins, ::setJoin) else if (mode == Merge.Mode.SHEET) Modifier else Modifier.dragsLineUp(vm, line, w))
                        .then(if (mode == Merge.Mode.MONTAGE && line.moving == null) Modifier.pointerInput(layout, photos.size) {
                            detectTapGestures { o ->
                                val fx = o.x / size.width; val fy = o.y / size.height
                                val k = layout.parts.indexOfFirst { (_, b) -> fx >= b[0] && fx < b[2] && fy >= b[1] && fy < b[3] }
                                if (k >= 0) { vm.sfx(Sfx.CLICK); from = from.mapIndexed { i, v -> if (i == k) (v + 1) % photos.size else v } }
                            }
                        } else Modifier), filterQuality = FilterQuality.Low)
                }
                if (mode != Merge.Mode.PANORAMA && mode != Merge.Mode.SHEET) LineUpControls(vm, line, photos, photos.indices.map { "${it + 1}" }, 0)
                when (mode) {
                    Merge.Mode.DOUBLE -> {
                        ChipRow { Merge.Blend.entries.forEach { b -> PxChip(blend == b, { vm.sfx(Sfx.CLICK); blend = b }, { Text(b.label) }) } }
                        if (blend == Merge.Blend.AVERAGE) Level("Mix", mix) { mix = it }
                    }
                    Merge.Mode.HDR -> Text("Same shot, different exposures.", style = MaterialTheme.typography.bodySmall)
                    Merge.Mode.MONTAGE -> {
                        ChipRow { Merge.Layout.entries.forEach { l -> PxChip(layout == l, { vm.sfx(Sfx.CLICK); layout = l }, { Text(l.label) }) } }
                        layout.parts.forEachIndexed { k, (name, _) ->
                            // The part's name, then its photo: one row that scrolls (never wraps).
                            ChipRow {
                                Text(name, style = MaterialTheme.typography.bodyMedium, softWrap = false, maxLines = 1)
                                photos.indices.forEach { i ->
                                    PxChip(from.getOrNull(k) == i, { vm.sfx(Sfx.CLICK); from = from.mapIndexed { j, v -> if (j == k) i else v } }, { Text("${i + 1}") })
                                }
                            }
                        }
                    }
                    Merge.Mode.PANORAMA -> {
                        ChipRow {
                            PxChip(!vertical, { vm.sfx(Sfx.CLICK); vertical = false }, { Text("Side by side") })
                            PxChip(vertical, { vm.sfx(Sfx.CLICK); vertical = true }, { Text("Stacked") })
                        }
                        ChipRow {
                            PxChip(byHand == null, { vm.sfx(Sfx.CLICK); byHand = null }, { Text(if (matched == null) "Matching…" else "Auto match") })
                            PxChip(byHand?.all { it == Merge.Join() } == true, { vm.sfx(Sfx.CLICK); byHand = List(photos.size - 1) { Merge.Join() } }, { Text("No overlap") })
                        }
                        if (photos.size > 2) ChipRow { for (i in 0 until photos.size - 1) PxChip(joint == i, { vm.sfx(Sfx.CLICK); joint = i }, { Text("${i + 1} + ${i + 2}") }) }
                        val now = joins.getOrNull(joint) ?: Merge.Join()
                        Text("Drag a photo to move it.", style = MaterialTheme.typography.bodySmall)
                        Nudge("Overlap", now.overlap, 0..Merge.mostOver(photos.map { it.width to it.height }, vertical, joint)) { setJoin(joint, now.copy(overlap = it), joins) }
                        Nudge(if (vertical) "Left / right" else "Up / down", now.slip, -Merge.MAX_SLIP..Merge.MAX_SLIP) { setJoin(joint, now.copy(slip = it), joins) }
                    }
                    Merge.Mode.SHEET -> {
                        if (result == null) Text("At most ${Merge.SHEET_MAX} photos.", style = MaterialTheme.typography.bodySmall)
                        ChipRow {
                            PxChip(!darkPaper, { vm.sfx(Sfx.CLICK); darkPaper = false }, { Text("Light") })
                            PxChip(darkPaper, { vm.sfx(Sfx.CLICK); darkPaper = true }, { Text("Dark") })
                            PxChip(numbers, { vm.sfx(Sfx.CLICK); numbers = !numbers }, { Text("Numbers") })
                        }
                        Nudge("Across", wide, 1..minOf(photos.size, Merge.SHEET_ACROSS)) { across = it }
                    }
                    Merge.Mode.ANIMATION -> {
                        ChipRow { listOf("Slow", "Normal", "Fast").forEachIndexed { i, l -> PxChip(speed == i, { vm.sfx(Sfx.CLICK); speed = i }, { Text(l) }) } }
                        // Up here, so the window ends in the same two buttons as the other kinds.
                        ChipRow {
                            AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { vm.shareAnimation(lined, delays[speed], vm.songOf(vm.mergeItem?.song)) }) { GbIcon(androidx.compose.material.icons.Icons.Default.Share); Text("Share") }
                            SaveToButton(onClick = { vm.saveAnimation(lined, delays[speed], vm.songOf(vm.mergeItem?.song)); onDismiss() }) { GbIcon(androidx.compose.material.icons.Icons.Default.Download); Text("Export") }
                            ClipChips(vm)
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (mode == Merge.Mode.ANIMATION) AppButton(shape = btnShape(), onClick = { onDismiss(); vm.keepAnimation(lined, delays[speed]) }) { Text("Keep in library") }
            else AppButton(shape = btnShape(), enabled = result != null, onClick = {
                val (px, rw, rh) = result ?: return@AppButton
                // A montage's pieces fly into their own parts of the picture.
                val pieces = if (mode != Merge.Mode.MONTAGE) null else layout.parts.mapIndexed { k, (_, part) ->
                    val p = lined[from.getOrElse(k) { k } % lined.size]; val b = Merge.box(part, w, h)
                    CameraSave.Photo(p.index, p.slot, b[2] - b[0], b[3] - b[1], Merge.cut(p.pixels, w, b), deleted = false, empty = false,
                        color = p.color?.cut(b)) to (b[0] to b[1])
                }
                onDismiss(); vm.keepMerged(resultColor?.grey() ?: px, rw, rh, mode.label, photos, resultColor, when (mode) {
                    Merge.Mode.PANORAMA -> if (vertical) CombineMix.STACKED else CombineMix.BESIDE
                    Merge.Mode.MONTAGE, Merge.Mode.SHEET -> CombineMix.BESIDE
                    Merge.Mode.DOUBLE -> when (blend) { Merge.Blend.DARKEN -> CombineMix.DARKEN; Merge.Blend.LIGHTEN -> CombineMix.LIGHTEN; else -> CombineMix.AVERAGE }
                    else -> CombineMix.AVERAGE
                }, if (mode == Merge.Mode.PANORAMA) Merge.places(photos.map { it.width to it.height }, vertical, joins).at else if (mode == Merge.Mode.SHEET) photos.indices.map { Merge.sheetSpot(it, wide, numbers) } else pieces?.map { it.second },
                    pieces?.map { it.first })
            }) { Text("Keep in library") }
        },
        dismissButton = { AppTextButton(shape = btnShape(), onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Dragging a photo of the panorama moves it against its neighbour, at the join nearest the finger ([Merge.grab]). */
@Composable
private fun Modifier.dragsJoins(sizes: List<Pair<Int, Int>>, vertical: Boolean, joins: List<Merge.Join>, set: (Int, Merge.Join, List<Merge.Join>) -> Unit): Modifier {
    val now by androidx.compose.runtime.rememberUpdatedState(joins); val put by androidx.compose.runtime.rememberUpdatedState(set)
    if (sizes.size < 2) return this
    return pointerInput(sizes, vertical) {
        var acc = androidx.compose.ui.geometry.Offset.Zero; var base = Merge.Join(); var last = base; var held = 0 to true; var cell = 1f
        detectDragGestures(onDragStart = { o ->
            // The picture changes size as the photos close up: the drag keeps the scale it began with.
            val pl = Merge.places(sizes, vertical, now); cell = (size.width / pl.width.toFloat()).coerceAtLeast(0.01f)
            held = Merge.grab(sizes, vertical, now, (if (vertical) o.y else o.x) / cell)
            base = now.getOrNull(held.first) ?: Merge.Join(); last = base; acc = androidx.compose.ui.geometry.Offset.Zero
        }) { change, d ->
            change.consume(); acc += d
            val x = (acc.x / cell).roundToInt(); val y = (acc.y / cell).roundToInt()
            val next = Merge.moved(base, held.second, if (vertical) y else x, if (vertical) x else y, Merge.mostOver(sizes, vertical, held.first))
            if (next != last) { last = next; put(held.first, next, now) }
        }
    }
}

/** A number with − and +; holding one keeps going. */
@Composable
internal fun Nudge(label: String, value: Int, range: IntRange, onChange: (Int) -> Unit) {
    val latest by androidx.compose.runtime.rememberUpdatedState(onChange); val at by androidx.compose.runtime.rememberUpdatedState(value)
    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        @Composable fun step(text: String, d: Int) {
            val source = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
            val down by source.collectIsPressedAsState()
            LaunchedEffect(down) { if (down) { delay(400); while (at + d in range) { latest(at + d); delay(60) } } }
            AppOutlinedButton(shape = btnShape(), border = outlineBorder(), enabled = value + d in range, interactionSource = source,
                contentPadding = androidx.compose.foundation.layout.PaddingValues(4.dp), modifier = Modifier.width(48.dp),
                onClick = { if (at + d in range) latest(at + d) }) { Text(text) }
        }
        step("−", -1)
        Text("$value", Modifier.width(44.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        step("+", 1)
    }
}

/** A row of chips that scrolls sideways instead of wrapping onto more lines. */
@Composable
fun ChipRow(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    ScrollRow(modifier.fillMaxWidth(), 6.dp) { content() }
}

/** A page's few main actions: every one in sight with all its words, going on to a second line when they don't fit (a [ChipRow] scrolls). */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun ButtonRow(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    androidx.compose.foundation.layout.FlowRow(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
}

/** A [ScrollRow] opens where the chosen one ([chosen]) can be seen; after that it stays where it's put. */
class RowStart(val state: androidx.compose.foundation.ScrollState) { var box: androidx.compose.ui.layout.LayoutCoordinates? = null; var aim by androidx.compose.runtime.mutableIntStateOf(0); var done = false
    /** Asked again after it opened: it glides there instead of opening there. */
    var again by androidx.compose.runtime.mutableIntStateOf(0) }
val LocalRowStart = androidx.compose.runtime.compositionLocalOf<RowStart?> { null }

/** On the chosen one of a row's buttons. */
@Composable
fun Modifier.chosen(yes: Boolean): Modifier {
    val row = LocalRowStart.current ?: return this
    val room = with(androidx.compose.ui.platform.LocalDensity.current) { 40.dp.roundToPx() }
    // Picked later (a palette just added, a pick made elsewhere): brought into sight once, if it's out of it.
    val was = remember { booleanArrayOf(yes) }; val newly = yes && !was[0]; was[0] = yes
    var look by remember { mutableStateOf(false) }; if (newly) look = true
    return if (!yes || (row.done && !look)) this else onGloballyPositioned { c ->
        val box = row.box?.takeIf { it.isAttached && it.size.width > 0 }
        if ((row.done && !look) || box == null) return@onGloballyPositioned
        // Measured inside the row: its window may still be growing or turning into place.
        val x = box.localPositionOf(c, androidx.compose.ui.geometry.Offset.Zero).x.toInt() + row.state.value
        if (look && row.done) { val seen = row.state.value; if (x < seen + room || x + c.size.width > seen + box.size.width - room) { row.aim = (if (x < seen + room) x - room else x + c.size.width - box.size.width + room).coerceAtLeast(0); row.again++ }; look = false }
        else if (x + c.size.width > box.size.width - room) row.aim = x - room
        row.done = true; look = false
    }
}

/**
 * A row that scrolls sideways when it doesn't fit, and shows it: the side with more fades out (plain), or a pixel
 * arrow block sits on it (GB mode). Both go once that end is reached. Every sideways row of buttons uses this.
 */
@Composable
fun ScrollRow(modifier: Modifier = Modifier, gap: androidx.compose.ui.unit.Dp = 6.dp, content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    val state = rememberScrollState()
    val gb = LocalGbLook.current
    // Only hint when there's really more (a few px left over isn't worth covering a label for).
    val more = state.maxValue - state.value > 24; val less = state.value > 24
    // Only just too wide: the buttons close up a little, or the last one loses its edge with nothing to show there's more.
    var tight by remember { mutableStateOf(false) }
    LaunchedEffect(state.maxValue) { if (state.maxValue in 1..24) tight = true }
    val start = remember { RowStart(state) }
    LaunchedEffect(start.aim, start.again) { if (start.again > 0) state.animateScrollTo(start.aim) else if (start.aim > 0) state.scrollTo(start.aim) }
    // Only as it opens: picking something later doesn't move it.
    LaunchedEffect(Unit) { repeat(3) { withFrameNanos { } }; start.done = true }
    // Pixel looks: a "<" / ">" block on each side, beside the row (never over a chip's words); tapping it scrolls.
    val over = gb && state.maxValue > 24
    val scope = rememberCoroutineScope()
    var wide by remember { mutableStateOf(0) }
    /** The ">" block and its gap: as much room as a "<" takes. */
    var side by remember { mutableStateOf(0) }
    val density = androidx.compose.ui.platform.LocalDensity.current
    androidx.compose.runtime.CompositionLocalProvider(LocalRowStart provides start) { Row(modifier, verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        @Composable fun arrow(text: String, on: Boolean, by: Int) = Text(text,
            Modifier.alpha(if (on) 1f else 0f).clickable(enabled = on) { scope.launch { state.animateScrollBy(by * wide * 0.7f) } }
                .background(MaterialTheme.colorScheme.primary).padding(horizontal = 4.dp),
            color = MaterialTheme.colorScheme.onPrimary, style = MaterialTheme.typography.labelLarge)
        // "<" only once it's scrolled, in a place of its own; the row goes on by as much, so what's under the finger stays put.
        val left = over && less
        LaunchedEffect(left) { if (side > 0) state.scrollBy(if (left) side.toFloat() else -side.toFloat()) }
        if (left) { arrow("<", true, -1); androidx.compose.foundation.layout.Spacer(Modifier.width(4.dp)) }
        Row(Modifier.weight(1f).onPlaced { start.box = it; wide = it.size.width }
            .then(if (gb) Modifier else Modifier.graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }
                .drawWithContent {
                    drawContent()
                    val f = 28.dp.toPx().coerceAtMost(size.width / 4)
                    if (more) drawRect(androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(androidx.compose.ui.graphics.Color.Black, androidx.compose.ui.graphics.Color.Transparent), startX = size.width - f, endX = size.width),
                        topLeft = androidx.compose.ui.geometry.Offset(size.width - f, 0f), size = androidx.compose.ui.geometry.Size(f, size.height), blendMode = androidx.compose.ui.graphics.BlendMode.DstIn)
                    if (less) drawRect(androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(androidx.compose.ui.graphics.Color.Transparent, androidx.compose.ui.graphics.Color.Black), startX = 0f, endX = f),
                        size = androidx.compose.ui.geometry.Size(f, size.height), blendMode = androidx.compose.ui.graphics.BlendMode.DstIn)
                })
            .horizontalScroll(state), horizontalArrangement = Arrangement.spacedBy(if (tight) gap / 3 else gap),
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, content = content)
        if (over) { androidx.compose.foundation.layout.Spacer(Modifier.width(4.dp)); androidx.compose.foundation.layout.Box(Modifier.onPlaced { side = it.size.width + with(density) { 4.dp.roundToPx() } }) { arrow(">", more, 1) } }
    } }
}
