package dev.oddgadgets.handheldstudio

import androidx.compose.foundation.layout.padding
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.material.icons.filled.CropFree
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Brush
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.EmojiEmotions
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.OpenWith
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material.icons.filled.ZoomOut
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.center
import androidx.compose.ui.unit.toSize
import androidx.compose.material.icons.filled.Flip
import androidx.compose.material.icons.filled.FormatColorFill
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.dp

/** The drawing at one moment: how it looks, and the stamps on top that can still be moved, over [base]. */
private class Drawn(val px: ByteArray, val base: ByteArray = px, val laid: List<Laid> = emptyList(),
                    /** On a colour photo: what's drawn over it, and that without the stamps that can still be moved. */
                    val over: IntArray? = null, val overBase: IntArray? = over)
/**
 * A stamp or a text ([word]) put down with its middle at [x], [y]; on a colour photo in the colours of [pal], or its own (null). Pen strokes drawn
 * there after a stamp lie between them as [ink], so the stamp under them can still be moved and recoloured.
 */
private class Laid(val s: Draw.Stamp, val x: Int, val y: Int, val scale: Int, val pal: Palette?, val word: Boolean = false, val ink: IntArray? = null) {
    fun to(x: Int = this.x, y: Int = this.y, pal: Palette? = this.pal) = Laid(s, x, y, scale, pal, word)
    fun hit(a: Int, b: Int, slack: Int) = ink == null && kotlin.math.abs(a - x) <= s.w * scale / 2 + slack && kotlin.math.abs(b - y) <= s.h * scale / 2 + slack
}

private val NO_STAMP = Draw.Stamp(0, 0, IntArray(0))
/** What's drawn over a colour photo with [l] lying on [base]. */
private fun Drawn.over(base: IntArray, l: List<Laid>, w: Int, h: Int) = Drawn(px, px, l, l.fold(base.copyOf()) { b, t ->
    t.ink?.let { ink -> for (i in ink.indices) if (ink[i] != 0) b[i] = ink[i]; b } ?: Draw.stamp(b, w, h, t.s, t.x, t.y, t.scale, t.pal) }, base)

/** One [Draw.Job] being worked on, with its undo and redo. */
private class Sheet(val job: Draw.Job) {
    var now by mutableStateOf(Drawn(job.px.copyOf(), over = job.color?.let { it.over ?: IntArray(job.w * job.h) }))
    val undo = ArrayList<Drawn>(); val redo = ArrayList<Drawn>()
}

/**
 * Draw on a grey photo or a border ([Draw.Job]): pen, fill (plain or a pattern), stamps, text, mirror; undo and redo.
 * On a colour photo ([Draw.Job.color]) pen, stamps and text go over it, each in the palette picked for it.
 * Stamp and Text always put a new one down, so they stack; Move picks one up: tapped it takes the next palette (colour
 * photos), dragged it moves, tapped again the one under it is picked. None of them changes the order they lie in.
 * Two fingers zoom and move the picture about ([PicZoom]); one always draws, or moves it when the tool has nothing to do there.
 * A border shows a photo where the screen goes, and nothing is drawn there. This is the one place borders are made.
 */
@Composable
fun DrawDialog(vm: CamViewModel, given: Draw.Job, onDismiss: () -> Unit) {
    // Each size keeps what was drawn on it.
    val sheets = remember(given) { (listOf(given) + given.others).map(::Sheet) }; var at by remember(given) { mutableIntStateOf(0) }
    val sheet = sheets[at]; val job = sheet.job
    val w = job.w; val h = job.h; val hole = job.hole
    val px = sheet.now.px; val undo = sheet.undo; val redo = sheet.redo
    var steps by remember { mutableIntStateOf(0) }
    var tool by remember { mutableStateOf(Draw.Tool.PEN) }
    var shade by remember { mutableIntStateOf(3) }
    var pen by remember { mutableIntStateOf(1) }
    var picked by remember { mutableIntStateOf(0) }
    var pattern by remember { mutableStateOf(FramePattern.NONE) }
    // Or one out of Mario Paint, on a grey photo in shades: those that still look like something, each once.
    val tiles = remember(vm.paintFills, job.color != null) { if (job.color != null) vm.paintFills else vm.paintFills.filter { f -> f.px.any { it != f.px[0] } }.distinctBy { it.px.toList() } }
    var tiled by remember { mutableStateOf(false) }; var tileAt by remember { mutableIntStateOf(0) }
    var words by remember { mutableStateOf("") }
    var outline by remember { mutableStateOf(true) }
    // The camera's own lettering, once read off a cartridge or ROM file.
    // Ours, then each of the camera's fonts read so far (its main one, handwritten, italic).
    val fonts = listOf<Pair<String, Map<Int, PxGlyph>?>>("Handheld Studio" to null) + vm.letterFonts
    var font by remember { mutableIntStateOf(0) }
    val letters = fonts.getOrNull(font)?.second
    val wordStamp = remember(words, shade, outline, letters) { Draw.textStamp(words, shade, outline, letters) }
    val kinds = vm.stamps
    var kind by remember { mutableIntStateOf(0) }
    val stamps = kinds.getOrElse(kind) { kinds[0] }.second
    // A colour photo has no palette of its own: what's drawn next is in the one picked here.
    val color = job.color
    var ink by remember { mutableIntStateOf(vm.paletteIndex) }
    val pal = if (color != null) vm.palettes.getOrElse(ink) { vm.palette } else vm.palette
    val palNow by androidx.compose.runtime.rememberUpdatedState(pal)
    // Stamps with colours of their own keep them until a palette is picked.
    var own by remember { mutableStateOf(true) }
    val tile = if (tool == Draw.Tool.FILL && tiled) tiles.getOrNull(tileAt) else null
    // The stamp or text picked with Move, and whether there's another under the same finger.
    var tapped by remember(sheet) { mutableStateOf<Laid?>(null) }; var stacked by remember(sheet) { mutableStateOf(false) }
    val held = tapped?.takeIf { tool == Draw.Tool.MOVE && it in sheet.now.laid }; val heldNow by androidx.compose.runtime.rememberUpdatedState(held)
    // Read through [steps], so the buttons follow the lists.
    val canUndo = steps >= 0 && undo.isNotEmpty(); val canRedo = steps >= 0 && redo.isNotEmpty()
    val zoom = remember(sheet) { PicZoom(maxOf(8f, w / 16f)) }
    /** [d] with [l] lying on it. */
    fun stack(d: Drawn, l: List<Laid>) = if (color != null) d.over(d.overBase!!, l, w, h) else
        Drawn(Draw.clear(l.fold(d.base.copyOf()) { b, t -> Draw.stamp(b, w, h, t.s, t.x, t.y, t.scale) }, w, hole), d.base, l)
    fun push() { undo += sheet.now; if (undo.size > 50) undo.removeAt(0); redo.clear(); steps++ }
    val sample = remember(hole, pal) { hole?.let { PhotoRenderer.render(vm.effectPhoto, pal) } }
    val over = sheet.now.over
    val bmp = remember(px, over, if (color != null) null else pal) {
        val b = PhotoRenderer.render(CameraSave.Photo(97, -1, w, h, px, deleted = false, empty = false, color = color?.drawn(over)), pal).copy(android.graphics.Bitmap.Config.ARGB_8888, true)
        if (hole != null && sample != null) android.graphics.Canvas(b).drawBitmap(sample, hole.exactCenterX() - sample.width / 2f, hole.exactCenterY() - sample.height / 2f, null)
        evenPixels(b).asImageBitmap()
    }
    AppDialog(
        onDismissRequest = onDismiss,
        properties = androidx.compose.ui.window.DialogProperties(dismissOnClickOutside = false),
        title = { Text(job.title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()).opensUp(vm).padding(vertical = 1.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (sheets.size > 1) ChipRow { sheets.forEachIndexed { i, s -> PxChip(at == i, { vm.sfx(Sfx.CLICK); at = i }, { Text(s.job.size) }) } }
                val edge = MaterialTheme.colorScheme.outline
                Box(Modifier.fillMaxWidth().pictureSize(w / h.toFloat()).noGrid().semantics { contentDescription = tr("Drawing") }
                    // A line just outside it: a border as light as the window would have no edge.
                    .drawBehind { drawRect(edge, Offset(-1.dp.toPx(), -1.dp.toPx()), androidx.compose.ui.geometry.Size(size.width + 2.dp.toPx(), size.height + 2.dp.toPx())) }
                    .clipToBounds()
                    .onGloballyPositioned { vm.drawAt = it.boundsInRoot(); zoom.box = it.size.toSize() }
                    .pointerInput(sheet, tool, shade, pen, picked, stamps, wordStamp, pattern, tile) {
                        awaitEachGesture {
                            val down = awaitFirstDown(); down.consume()
                            fun at(o: Offset) = zoom.under(o).let { p -> (p.x / size.width * w).toInt().coerceIn(0, w - 1) to (p.y / size.height * h).toInt().coerceIn(0, h - 1) }
                            var (lx, ly) = at(down.position); val was = sheet.now
                            // As it was before this finger: a second one that comes down right after takes it all back.
                            val before = listOf(undo.toList(), redo.toList()); val wasTapped = tapped; val wasStacked = stacked; val wasOwn = own; val wasInk = ink
                            fun repick() { tapped = wasTapped; stacked = wasStacked; own = wasOwn; ink = wasInk }
                            fun takeBack() { sheet.now = was; for ((l, b) in listOf(undo, redo).zip(before)) { l.clear(); l += b }; steps++; repick() }
                            // Move picks up the one picked already, else the top one; it stays under the finger where it was caught.
                            val moving = tool == Draw.Tool.MOVE; val stamping = moving || tool == Draw.Tool.STAMP || tool == Draw.Tool.TEXT
                            val here = if (moving) was.laid.filter { it.hit(lx, ly, 3) }.asReversed() else emptyList(); val again = heldNow?.takeIf { it in here }
                            val caught = again ?: here.firstOrNull()
                            fun pick(t: Laid?) { tapped = t; if (t != null && color != null) { if (t.s.argb != null) own = t.pal == null; vm.palettes.indexOf(t.pal).takeIf { it >= 0 }?.let { ink = it } } }
                            if (moving) { stacked = here.size > 1; pick(caught) }
                            val new = if (tool == Draw.Tool.STAMP) stamps.getOrNull(picked) else if (moving) null else wordStamp
                            // Nothing to do for this finger: zoomed in it moves the picture about.
                            val idle = tool == Draw.Tool.PAPER || stamping && caught == null && new == null
                            // One caught only counts as changed once it moves.
                            var moved = caught == null && !idle; if (moved) push()
                            // The pen's stroke: with the one before it, or on top of the stamps.
                            val top = was.laid.lastOrNull(); val stroke = if (color == null || stamping) null else (if (top == null) was.overBase!! else top.ink ?: IntArray(w * h)).copyOf()
                            val offX = (caught?.x ?: lx) - lx; val offY = (caught?.y ?: ly) - ly
                            // Text goes to the very middle when it's nearly there.
                            fun mid(x: Int) = if ((caught?.word ?: (tool == Draw.Tool.TEXT)) && kotlin.math.abs(x - w / 2) <= 2) w / 2 else x
                            fun put(x: Int, y: Int) {
                                val put = if (!stamping) null else caught?.to(mid(x + offX), y + offY) ?: Laid(new!!, mid(x), y, pen, palNow.takeIf { new.argb == null || !own }, word = tool == Draw.Tool.TEXT)
                                if (caught != null) tapped = put
                                sheet.now = if (put != null) stack(was, if (caught == null) was.laid + put else was.laid.map { if (it === caught) put else it })
                                else if (stroke != null) { if (tool == Draw.Tool.FILL) Draw.fill(stroke, color!!.drawn(was.over).argb(), w, h, x, y, shade, pattern, tile, palNow.takeIf { tile == null || !own }) else Draw.line(stroke, w, h, lx, ly, x, y, pen, palNow.argb(shade))
                                    if (top == null) was.over(stroke, emptyList(), w, h) else was.over(was.overBase!!, (if (top.ink != null) was.laid.dropLast(1) else was.laid) + Laid(NO_STAMP, 0, 0, 1, palNow, ink = stroke), w, h) }
                                else Drawn(Draw.clear(if (tool == Draw.Tool.PEN) Draw.line(sheet.now.px.copyOf(), w, h, lx, ly, x, y, pen, shade) else Draw.fill(was.px.copyOf(), w, h, x, y, shade, pattern, tile), w, hole))
                                lx = x; ly = y
                            }
                            if (moved) put(lx, ly); if (!idle) vm.sfx(Sfx.CLICK)
                            // A pen draws along; a stamp moves with the finger until let go.
                            var far = 0f
                            while (true) {
                                val e = awaitPointerEvent()
                                // Two fingers zoom; but one that touches it by accident during a long stroke changes nothing.
                                if (e.changes.count { it.pressed } > 1 && (idle || far < viewConfiguration.touchSlop || e.changes[0].uptimeMillis - down.uptimeMillis < 300)) {
                                    takeBack(); e.changes.forEach { it.consume() }
                                    do { val p = awaitPointerEvent(); zoom.by(p); p.changes.forEach { it.consume() } } while (p.changes.any { it.pressed })
                                    return@awaitEachGesture
                                }
                                val c = e.changes.firstOrNull { it.id == down.id } ?: break
                                if (!c.pressed) break
                                far = maxOf(far, (c.position - down.position).getDistance())
                                if (idle) { if (zoom.on) { c.consume(); if (far > viewConfiguration.touchSlop) { repick(); zoom.by(1f, c.position - c.previousPosition) } }; continue }
                                c.consume(); if (tool == Draw.Tool.FILL) continue
                                val (x, y) = at(c.position)
                                // A finger tapping is never quite still.
                                if (!moved && maxOf(kotlin.math.abs(x - lx), kotlin.math.abs(y - ly)) > 1) { moved = true; push() }
                                if (moved && (x != lx || y != ly)) put(x, y)
                            }
                            if (idle) return@awaitEachGesture
                            if (stamping && moved) vm.sfx(Sfx.LAND)
                            else if (again != null) pick(here[(here.indexOf(again) + 1) % here.size])
                        }
                    }) {
                    val near by remember(zoom) { androidx.compose.runtime.derivedStateOf { zoom.zoom > 1.5f } }
                    Image(bmp, null, Modifier.matchParentSize().drawWithContent { drawContent(); val c = size.width / w; val m = 1.dp.toPx()
                        // Close by: a line between the dots.
                        if (c * zoom.zoom >= 8 * m) { val a = zoom.under(Offset.Zero); val b = zoom.under(Offset(size.width, size.height)); val line = Color(0x70808080)
                            for (x in (a.x / c).toInt()..(b.x / c).toInt()) zoom.shown(Offset(x * c, 0f)).x.let { drawLine(line, Offset(it, 0f), Offset(it, size.height)) }
                            for (y in (a.y / c).toInt()..(b.y / c).toInt()) zoom.shown(Offset(0f, y * c)).y.let { drawLine(line, Offset(0f, it), Offset(size.width, it)) } }
                        // Round the tapped one: light on dark, so it shows on any photo.
                        held?.let { t -> val at = zoom.shown(Offset((t.x - t.s.w * t.scale / 2) * c, (t.y - t.s.h * t.scale / 2) * c)); val s = androidx.compose.ui.geometry.Size(t.s.w * t.scale * c, t.s.h * t.scale * c) * zoom.zoom
                            for ((ink, wide) in listOf(Color.Black to 4 * m, Color.White to 2 * m)) drawRect(ink, at, s, style = androidx.compose.ui.graphics.drawscope.Stroke(wide)) } }
                        .zoomed(zoom), contentScale = androidx.compose.ui.layout.ContentScale.FillBounds, filterQuality = if (near) FilterQuality.None else FilterQuality.Low)
                }
                ChipRow {
                    AppIconButton("Undo", enabled = canUndo, onClick = { vm.sfx(Sfx.CLICK); redo += sheet.now; sheet.now = undo.removeAt(undo.size - 1); steps++ }) { GbIcon(Icons.AutoMirrored.Default.Undo) }
                    AppIconButton("Redo", enabled = canRedo, onClick = { vm.sfx(Sfx.CLICK); undo += sheet.now; sheet.now = redo.removeAt(redo.size - 1); steps++ }) { GbIcon(Icons.AutoMirrored.Default.Redo) }
                    // Closer round the picked stamp or the middle, and back to the whole picture; two fingers do it too.
                    ZoomButton(zoom) { vm.sfx(Sfx.CLICK); zoom.toggle(held?.let { Offset(it.x * zoom.box.width / w, it.y * zoom.box.height / h) } ?: zoom.box.center) }
                    hole?.let { r -> AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { vm.sfx(Sfx.CLICK); push(); sheet.now = Drawn(Draw.around(px.copyOf(), w, h, r, shade)) }) {
                        GbIcon(Icons.Default.CropFree); Text("Line round photo") } }
                    if (color == null) AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { vm.sfx(Sfx.SWISH); push(); sheet.now = Drawn(Draw.clear(Draw.mirror(px.copyOf(), w, h, true), w, hole)) }) {
                        GbIcon(Icons.Default.Flip); Text("Mirror")
                    }
                    if (color == null) AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { vm.sfx(Sfx.SWISH); push(); sheet.now = Drawn(Draw.clear(Draw.mirror(px.copyOf(), w, h, false), w, hole)) }) {
                        GbIcon(Icons.Default.Flip); Text("Mirror down")
                    }
                }
                ChipRow {
                    // A border has a photo in the middle instead of paper; paper is in the four shades only.
                    Draw.Tool.entries.filter { if (it == Draw.Tool.MOVE) tool == it || sheet.now.laid.any { l -> l.ink == null } else if (color != null) it != Draw.Tool.PAPER else it != Draw.Tool.PAPER || hole == null }.forEach { t ->
                        PxChip(tool == t, { vm.sfx(Sfx.CLICK); tool = t }, { Text(t.label) }, icon = when (t) {
                            Draw.Tool.PEN -> Icons.Default.Brush; Draw.Tool.FILL -> Icons.Default.FormatColorFill; Draw.Tool.STAMP -> Icons.Default.EmojiEmotions; Draw.Tool.TEXT -> Icons.Default.TextFields; Draw.Tool.PAPER -> Icons.Default.Description; Draw.Tool.MOVE -> Icons.Default.OpenWith })
                    }
                }
                // An empty page instead of what's drawn so far; the stamps and texts that can still be moved stay on it.
                if (tool == Draw.Tool.PAPER) ScrollRow(gap = 6.dp) {
                    val papers = remember(vm.pages, w, h) { listOf(ByteArray(w * h)) + if (w == CartAlbum.W && h == CartAlbum.H) vm.pages else emptyList() }
                    papers.forEachIndexed { i, page ->
                        val thumb = remember(page, pal) { evenPixels(PhotoRenderer.render(CameraSave.Photo(97, -1, w, h, page, deleted = false, empty = false), pal)).asImageBitmap() }
                        Image(thumb, tr(if (i == 0) "Blank" else "Page $i"), Modifier.height(56.dp).aspectRatio(w / h.toFloat()).noGrid().border(1.dp, MaterialTheme.colorScheme.primary)
                            .clickable { vm.sfx(Sfx.SWISH); push(); val l = sheet.now.laid
                                sheet.now = stack(Drawn(page), l) }, filterQuality = FilterQuality.Low)
                    }
                }
                // On a colour photo: the palette of the next stroke, stamp or text.
                val ownable = if (tool == Draw.Tool.MOVE) held?.s?.argb != null else tile != null || tool == Draw.Tool.STAMP && stamps.getOrNull(picked)?.argb != null
                if (color != null) PaletteStrip(vm, if (ownable && own) -1 else ink, ownable) { i -> if (ownable) own = i < 0; if (i >= 0) ink = i
                    val to = vm.palettes.getOrNull(i)
                    held?.takeIf { it.pal != to }?.let { t -> val new = t.to(pal = to)
                        push(); sheet.now = stack(sheet.now, sheet.now.laid.map { if (it === t) new else it }); tapped = new } }
                if (tool == Draw.Tool.MOVE) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) { Text(if (held != null && stacked) "Tap again for the one under it." else if (color != null) "Tap to recolor, drag to move." else "Drag to move.", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                    // Only this one goes, the others stay as they lie; with none left there's nothing to move.
                    AppOutlinedButton(shape = btnShape(), border = outlineBorder(), enabled = held != null, onClick = { held?.let { t ->
                        vm.sfx(Sfx.DELETED); push(); sheet.now = stack(sheet.now, sheet.now.laid.filter { it !== t }); tapped = null; stacked = false
                        if (sheet.now.laid.none { it.ink == null }) tool = if (t.word) Draw.Tool.TEXT else Draw.Tool.STAMP } }) { GbIcon(Icons.Default.Delete); Text("Remove") } }
                // The four shades of the photo's palette; a stamp has its own (the line round a border's photo still takes one).
                if (tool != Draw.Tool.PAPER && tool != Draw.Tool.MOVE && (tool != Draw.Tool.STAMP && tile == null || hole != null)) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    (0..3).forEach { s ->
                        Box(Modifier.size(40.dp, 28.dp).background(Color(pal.argb(s))).noGrid()
                            .border(if (shade == s) 3.dp else 1.dp, MaterialTheme.colorScheme.primary)
                            .clickable { vm.sfx(Sfx.CLICK); shade = s }.semantics { if (shade == s) contentDescription = tr("Picked") }, contentAlignment = Alignment.Center) {
                            if (shade == s) CheckMark(Color(pal.argb(if (Color(pal.argb(s)).luminance() > 0.45f) 3 else 0))) }
                    }
                }
                if (tool == Draw.Tool.FILL) { ChipRow { FramePattern.entries.forEach { p -> PxChip(tile == null && pattern == p, { vm.sfx(Sfx.CLICK); tiled = false; pattern = p }, { Text(p.label) }) }
                        if (tiles.isNotEmpty()) PxChip(tile != null, { vm.sfx(Sfx.CLICK); tiled = true }, { Text(MarioPaint.NAME) }) }
                    if (tile != null) StampRow(vm, tiles, tileAt, pal.takeIf { color == null || !own }, { "Pattern $it" }) { tileAt = it } }
                else if (tool != Draw.Tool.PAPER && tool != Draw.Tool.MOVE) ChipRow {
                    (1..3).forEach { n -> PxChip(pen == n, { vm.sfx(Sfx.CLICK); pen = n }, { Text(if (tool == Draw.Tool.PEN) "$n px" else "×$n") }) }
                    if (tool == Draw.Tool.TEXT) PxChip(outline, { vm.sfx(Sfx.CLICK); outline = !outline }, { Text("Outline") })
                }
                if (tool == Draw.Tool.TEXT && fonts.size > 1) ChipRow {
                    fonts.forEachIndexed { k, (n, _) -> PxChip(font == k, { vm.sfx(Sfx.CLICK); font = k }, { Text(n) }) }
                }
                // Type, then tap or drag on the picture to place it.
                if (tool == Draw.Tool.TEXT) AppTextField(words, { words = PixelFont.take(it, 40) }, Modifier.fillMaxWidth(), singleLine = true,
                    placeholder = { Text("Text") })
                if (tool == Draw.Tool.TEXT) ScrollRow(gap = 2.dp) {
                    // The camera's kanji can't be typed on every keyboard.
                    val kanji = letters?.containsKey(CartFont.KANJI[0].code) == true // Mario Paint has some of them
                    (if (kanji) CartFont.KANJI.filter { letters.orEmpty().containsKey(it.code) }.map { "$it" } else PixelFont.symbols).forEach { c -> AppTextButton(shape = btnShape(), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 6.dp),
                        modifier = Modifier.defaultMinSize(minWidth = 40.dp), onClick = { vm.sfx(Sfx.CLICK); if (PixelFont.length(words) < 40) words += c }) { if (kanji) LetterGlyph(c, letters!!.getValue(c[0].code)) else FontGlyph(c) } }
                }
                if (tool == Draw.Tool.STAMP && kinds.size > 1) ChipRow {
                    kinds.forEachIndexed { k, (n, _) -> PxChip(kind == k, { vm.sfx(Sfx.CLICK); kind = k; picked = 0 }, { Text(n) }) }
                }
                if (tool == Draw.Tool.STAMP) key(kind) { StampRow(vm, stamps, picked, pal.takeIf { color == null || !own }, { "Stamp $it" }) { picked = it } }
            }
        },
        confirmButton = { AppButton(shape = btnShape(), enabled = canUndo, onClick = { job.keep(px, over); onDismiss() }) { Text(job.keepLabel) } },
        dismissButton = { AppTextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}


/** Stamps or what to fill with, to pick one: in the colours of [pal], null: in their own where they have them. */
@Composable
private fun StampRow(vm: CamViewModel, all: List<Draw.Stamp>, picked: Int, pal: Palette?, name: (Int) -> String, onPick: (Int) -> Unit) = ScrollRow(gap = 6.dp) {
    all.forEachIndexed { i, s -> val now = pal ?: vm.palette.takeIf { s.argb == null }
        val thumb = remember(s, now) { evenPixels(android.graphics.Bitmap.createBitmap(Draw.colors(s, now), s.w, s.h, android.graphics.Bitmap.Config.ARGB_8888)).asImageBitmap() }
        Box(Modifier.size(48.dp).border(if (picked == i) 3.dp else 1.dp, MaterialTheme.colorScheme.primary).clickable { vm.sfx(Sfx.CLICK); onPick(i) }, contentAlignment = Alignment.Center) {
            Image(thumb, tr(name(i + 1)), Modifier.fillMaxWidth().aspectRatio(s.w / s.h.toFloat()).noGrid(), filterQuality = FilterQuality.Low) }
    }
}

@Composable
private fun ZoomButton(z: PicZoom, onClick: () -> Unit) = AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = onClick) {
    GbIcon(if (z.on) Icons.Default.ZoomOut else Icons.Default.ZoomIn); Text(if (z.on) "Zoom ×${"%.1f".format(Words.locale, z.zoom)}" else "Zoom") }

/** [c] as [g] draws it, in the colour of the text around it. */
@Composable
private fun LetterGlyph(c: String, g: PxGlyph) {
    val ink = androidx.compose.material3.LocalContentColor.current; val cell = LocalScreenGrid.current?.cellPx ?: 4
    val d = androidx.compose.ui.platform.LocalDensity.current
    androidx.compose.foundation.Canvas(Modifier.size(with(d) { (g.w * cell).toDp() }, with(d) { (g.h * cell).toDp() }).semantics { contentDescription = tr(c) }) {
        for (y in 0 until g.h) for (x in 0 until g.w) if (g[x, y]) drawRect(ink, Offset(x * cell.toFloat(), y * cell.toFloat()), androidx.compose.ui.geometry.Size(cell.toFloat(), cell.toFloat()))
    }
}
