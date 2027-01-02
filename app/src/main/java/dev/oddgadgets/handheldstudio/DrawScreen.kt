package dev.oddgadgets.handheldstudio

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Brush
import androidx.compose.material.icons.filled.Colorize
import androidx.compose.material.icons.filled.CropFree
import androidx.compose.material.icons.filled.CropSquare
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.EmojiEmotions
import androidx.compose.material.icons.filled.FormatColorFill
import androidx.compose.material.icons.filled.HighlightAlt
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.OpenWith
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.RotateRight
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material.icons.filled.ZoomOut
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.center
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.drawText
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.AlignHorizontalCenter
import androidx.compose.material.icons.filled.AlignVerticalCenter
import androidx.compose.ui.unit.toSize
import kotlin.math.abs

/**
 * Draw on a photo or a border ([Draw.Job]), as big as the screen and laid out like Mario Paint: colours on top, the picture, what
 * the tool can do, and the tools at the bottom. A grey photo is drawn on in its four shades until a colour is asked for; a border
 * stays in shades, shows a photo where the screen goes and has nothing drawn there. This is the one place borders are made.
 * Stamp and Text always put a new one down, so they stack; Move picks one up: tapped it takes the next colours, dragged it
 * moves, tapped again the one under it is picked. None of them changes the order they lie in. Select lifts a piece off the picture as a stamp.
 * Two fingers zoom and move the picture about ([PicZoom]); one always draws, or moves it when the tool has nothing to do there.
 */
@Composable
fun DrawScreen(vm: CamViewModel, given: Draw.Job, onDismiss: () -> Unit) {
    StayAwake()
    // Each size keeps what was drawn on it.
    val sheets = remember(given) { (listOf(given) + given.others).map { it.sheet } }; var at by remember(given) { mutableIntStateOf(0) }
    val sheet = sheets[at]; val job = sheet.job; val w = job.w; val h = job.h; val hole = job.hole; val now = sheet.now; val color = sheet.color
    var tool by remember { mutableStateOf(Draw.Tool.PEN) }
    val sizes = remember { mutableStateMapOf<Draw.Tool, Int>() }; val size = sizes[tool] ?: tool.sizes.getOrElse(if (tool == Draw.Tool.ERASER) 1 else 0) { 1 }
    var shade by remember { mutableIntStateOf(3) }; var filled by remember { mutableStateOf(false) }
    // In colour: a palette's shade, or one colour of your own ([mine]).
    var ink by remember { mutableIntStateOf(vm.paletteIndex) }; var mine by remember { mutableStateOf<Int?>(null) }
    val pal = if (color) vm.palettes.getOrElse(ink) { vm.palette } else vm.palette
    val paint = if (color) mine ?: pal.argb(shade) else shade + 1
    // Read as they are when the finger does something: picking a stamp up changes them, and mustn't let go of it.
    val palNow by rememberUpdatedState(pal); val paintNow by rememberUpdatedState(paint); val shadeNow by rememberUpdatedState(shade)
    // Stamps with colours of their own keep them until a palette is picked.
    var own by remember { mutableStateOf(true) }
    var pattern by remember { mutableStateOf(FramePattern.NONE) }
    // Or one out of Mario Paint, on a grey photo in shades: those that still look like something, each once.
    val tiles = remember(vm.paintFills, color) { if (color) vm.paintFills else vm.paintFills.filter { f -> f.px.any { it != f.px[0] } }.distinctBy { it.px.toList() } }
    var tiled by remember { mutableStateOf(false) }; var tileAt by remember { mutableIntStateOf(0) }
    val tile = if (tool == Draw.Tool.FILL && tiled) tiles.getOrNull(tileAt) else null
    var words by remember { mutableStateOf("") }; var outline by remember { mutableStateOf(true) }
    // Ours, then each of the camera's fonts read so far (its main one, handwritten, italic).
    val fonts = listOf<Pair<String, Map<Int, PxGlyph>?>>("Handheld Studio" to null) + vm.letterFonts
    var font by remember { mutableIntStateOf(0) }; val letters = fonts.getOrNull(font)?.second
    val wordStamp = remember(words, shade, outline, letters, mine, color) { Draw.textStamp(words, shade, outline, letters)?.let { s -> mine?.takeIf { color }?.let { s.inked(it, shade) } ?: s } }
    val kinds = vm.stamps; var kind by remember { mutableIntStateOf(0) }; var picked by remember { mutableIntStateOf(0) }
    val stamps = kinds.getOrElse(kind) { kinds[0] }.second
    // What Select does: only what's drawn on paper, everything on a photo.
    var cut by remember { mutableStateOf(false) }; var only by remember(sheet) { mutableStateOf(now.clean.all { it == now.clean[0] }) }
    var pulled by remember { mutableStateOf<List<Int>?>(null) }
    // The stamp or text picked with Move, and whether there's another under the same finger.
    var tapped by remember(sheet) { mutableStateOf<Laid?>(null) }; var stacked by remember(sheet) { mutableStateOf(false) }
    // While one is dragged or nudged: its distances to the edges, and the middle when it's there (as drawing programs show them).
    var showing by remember(sheet) { mutableStateOf<Laid?>(null) }; var nudged by remember { mutableIntStateOf(0) }
    LaunchedEffect(nudged) { if (nudged > 0) { kotlinx.coroutines.delay(1500); showing = null } }
    /** Snapped to the middle, or flush with an edge, when it's nearly there: [c] is where the stamp's middle is, [b] how big it is, [n] the picture's size. */
    fun snap(c: Int, b: Int, n: Int): Int { val l = c - b / 2; val mid = (n - b) / 2
        return when { abs(l - mid) <= 2 -> mid + b / 2; abs(l) <= 1 -> b / 2; abs(l + b - n) <= 1 -> n - b + b / 2; else -> c } }
    val held = tapped?.takeIf { tool == Draw.Tool.MOVE && it in now.laid }; val heldNow by rememberUpdatedState(held)
    val loose = now.laid.any { it.ink == null }; if (tool == Draw.Tool.MOVE && !loose) tool = if (tapped?.word != null) Draw.Tool.TEXT else Draw.Tool.STAMP
    var mixing by remember { mutableStateOf(false) }; var dropper by remember { mutableStateOf(false) }; var asking by remember { mutableStateOf(false) }
    var say by remember { mutableStateOf<String?>(null) }
    val zoom = remember(sheet) { PicZoom(maxOf(8f, w / 16f)) }
    fun leave() { if (sheets.any { it.canUndo }) { vm.sfx(Sfx.OPEN); asking = true } else { vm.sfx(Sfx.CLOSE); onDismiss() } }
    /** Its size on show, or the other one when only that was drawn on. */
    fun keep() { (if (sheet.canUndo) sheet else sheets.first { it.canUndo }).keep(); onDismiss() }
    fun change(to: Laid) { val t = held ?: return; sheet.push(); sheet.now = sheet.lay(sheet.now, laid = sheet.now.laid.map { if (it === t) to else it }); tapped = to }
    /** One pixel at a time (the arrows): never snapped, so it can sit one off the middle or an edge. */
    fun nudge(dx: Int, dy: Int, first: Boolean) { val t = heldNow ?: return; if (first) sheet.push()
        val to = t.to((t.x + dx).coerceIn(0, w - 1), (t.y + dy).coerceIn(0, h - 1)); sheet.now = sheet.lay(sheet.now, laid = sheet.now.laid.map { if (it === t) to else it }); tapped = to; showing = to; nudged++ }
    /** To the middle across or down. */
    fun center(across: Boolean) { val t = held ?: return; val bw = t.s.w * t.scale; val bh = t.s.h * t.scale
        change(if (across) t.to(x = (w - bw) / 2 + bw / 2) else t.to(y = (h - bh) / 2 + bh / 2)); showing = tapped; nudged++ }
    fun take(c: Int) { mine = c; held?.let { t -> t.word?.let { k -> change(t.to(pal = null, s = t.s.inked(c, k))) } } }

    // Wiping it all away, seen for a moment: how it was, and how far along.
    var wiping by remember(sheet) { mutableStateOf<Pair<IntArray, Draw.Wipe>?>(null) }; var gone by remember { mutableFloatStateOf(0f) }; val moves = LocalExtras.current
    LaunchedEffect(wiping) { if (wiping != null) { animate(0f, 1f, animationSpec = tween(650, easing = LinearEasing)) { v, _ -> gone = v }; wiping = null } }
    val sample = remember(hole, pal) { hole?.let { PhotoRenderer.render(vm.effectPhoto, pal) } }
    val left = wiping?.let { gone }
    val bmp = remember(now, pal.takeIf { !color }, left) {
        val px = sheet.argb(now, pal); wiping?.let { (was, how) -> for (i in px.indices) if (how.at(i, w, h) > gone) px[i] = was[i] }
        val b = android.graphics.Bitmap.createBitmap(px, w, h, android.graphics.Bitmap.Config.ARGB_8888).copy(android.graphics.Bitmap.Config.ARGB_8888, true)
        if (hole != null && sample != null) android.graphics.Canvas(b).drawBitmap(sample, hole.exactCenterX() - sample.width / 2f, hole.exactCenterY() - sample.height / 2f, null)
        evenPixels(b).asImageBitmap()
    }

    @Composable fun Picture() {
        val edge = MaterialTheme.colorScheme.outline
        Box(Modifier.fillMaxSize().noGrid().semantics { contentDescription = tr("Drawing") }
            // A line just outside it: a border as light as the window would have no edge.
            .drawBehind { val m = 1.dp.toPx(); drawRect(edge, Offset(-m, -m), Size(this.size.width + 2 * m, this.size.height + 2 * m)) }
            .clipToBounds()
            .onGloballyPositioned { vm.drawAt = it.boundsInRoot(); zoom.box = it.size.toSize() }
            .pointerInput(sheet, tool, size, stamps, wordStamp, tile, color) {
                awaitEachGesture {
                    val down = awaitFirstDown(); down.consume(); say = null
                    fun at(o: Offset) = zoom.under(o).let { p -> (p.x / this.size.width * w).toInt().coerceIn(0, w - 1) to (p.y / this.size.height * h).toInt().coerceIn(0, h - 1) }
                    var (lx, ly) = at(down.position); val fx = lx; val fy = ly; val was = sheet.now
                    if (dropper && color) { val c = sheet.seen(was)[ly * w + lx]; vm.sfx(Sfx.CLICK); dropper = false; vm.keepColor(c); take(c); while (awaitPointerEvent().changes.any { it.pressed }) {}; return@awaitEachGesture }
                    // As it was before this finger: a second one that comes down right after takes it all back.
                    val before = sheet.mark(); val wasTapped = tapped; val wasStacked = stacked; val wasOwn = own; val wasInk = ink
                    fun repick() { tapped = wasTapped; stacked = wasStacked; own = wasOwn; ink = wasInk; pulled = null }
                    fun takeBack() { before(); repick() }
                    // Move picks up the one picked already, else the top one; it stays under the finger where it was caught.
                    val moving = tool == Draw.Tool.MOVE; val stamping = tool.puts
                    val here = if (moving) was.laid.filter { it.hit(lx, ly, 3) }.asReversed() else emptyList(); val again = heldNow?.takeIf { it in here }
                    val caught = again ?: here.firstOrNull()
                    fun pick(t: Laid?) { tapped = t; if (t != null && color) { if (t.s.argb != null) own = t.pal == null; vm.palettes.indexOf(t.pal).takeIf { it >= 0 }?.let { ink = it } } }
                    if (moving) { stacked = here.size > 1; pick(caught) }
                    val new = if (tool == Draw.Tool.STAMP) stamps.getOrNull(picked) else if (moving) null else wordStamp
                    // Nothing to do for this finger: zoomed in it moves the picture about.
                    val idle = tool == Draw.Tool.PAPER || stamping && caught == null && new == null; val selecting = tool == Draw.Tool.SELECT
                    // One caught only counts as changed once it moves, a piece once it's let go of.
                    var moved = caught == null && !idle && !selecting; if (moved) sheet.push()
                    // The rubber goes through the stamps too; the rest goes on top of them.
                    val rubber = tool == Draw.Tool.ERASER; val first = if (rubber) was.over.copyOf() else if (stamping || selecting || idle) null else sheet.top(was); val stroke = first?.copyOf()
                    val offX = (caught?.x ?: lx) - lx; val offY = (caught?.y ?: ly) - ly
                    // It goes to the middle or an edge when it's nearly there.
                    val bw = caught?.let { it.s.w * it.scale } ?: new?.let { it.w * size } ?: 0; val bh = caught?.let { it.s.h * it.scale } ?: new?.let { it.h * size } ?: 0
                    fun put(x: Int, y: Int) {
                        if (stamping) { val put = caught?.to(snap(x + offX, bw, w), snap(y + offY, bh, h)) ?: Laid(new!!, snap(x, bw, w), snap(y, bh, h), size, palNow.takeIf { new.argb == null || !own && tool != Draw.Tool.TEXT }, word = shadeNow.takeIf { tool == Draw.Tool.TEXT })
                            if (caught != null) tapped = put; showing = put
                            sheet.now = sheet.lay(was, laid = if (caught == null) was.laid + put else was.laid.map { if (it === caught) put else it })
                        } else if (rubber) { Draw.line(stroke!!, w, h, lx, ly, x, y, size, 0); sheet.now = sheet.lay(was, stroke, emptyList()) }
                        else { sheet.now = sheet.inked(was, when (tool) {
                                Draw.Tool.FILL -> Draw.fill(stroke!!, sheet.seen(was), w, h, x, y, paintNow, pattern, if (color && mine != null) (if (Draw.light(paintNow)) Draw.BLACK else Draw.WHITE) else sheet.ink(palNow, Draw.next(shade)), tile, tile?.let { sheet.colors(it, palNow.takeIf { !own || !color }) })
                                Draw.Tool.SPRAY -> Draw.spray(stroke!!, w, h, x, y, size, paintNow)
                                Draw.Tool.PEN -> Draw.line(stroke!!, w, h, lx, ly, x, y, size, paintNow)
                                else -> Draw.shape(first!!.copyOf(), w, h, tool, fx, fy, x, y, size, filled, paintNow) }) }
                        lx = x; ly = y
                    }
                    if (moved) put(lx, ly); if (!idle) vm.sfx(Sfx.CLICK)
                    // A pen draws along; a stamp moves with the finger until let go.
                    var far = 0f
                    while (true) {
                        // A spray can held still goes on.
                        val e = if (tool == Draw.Tool.SPRAY) withTimeoutOrNull(60) { awaitPointerEvent() } ?: run { put(lx, ly); null } ?: continue else awaitPointerEvent()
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
                        if (selecting) { lx = x; ly = y; pulled = listOf(fx, fy, x, y); continue }
                        // A finger tapping is never quite still.
                        if (!moved && maxOf(abs(x - lx), abs(y - ly)) > 1) { moved = true; sheet.push() }
                        if (moved && (x != lx || y != ly)) put(x, y)
                    }
                    showing = null
                    if (idle) return@awaitEachGesture
                    if (selecting) { pulled = null; if (abs(lx - fx) < 2 || abs(ly - fy) < 2) return@awaitEachGesture
                        val p = sheet.piece(fx, fy, lx, ly, cut, only); if (p == null) { vm.sfx(Sfx.ERROR); say = "Nothing drawn there." } else { vm.sfx(Sfx.LAND); own = true; stacked = false; tapped = p; tool = Draw.Tool.MOVE } }
                    else if (stamping && moved) vm.sfx(Sfx.LAND)
                    else if (again != null) pick(here[(here.indexOf(again) + 1) % here.size])
                }
            }) {
            val near by remember(zoom) { derivedStateOf { zoom.zoom > 1.5f } }
            val measure = androidx.compose.ui.text.rememberTextMeasurer(); val label = MaterialTheme.typography.labelSmall.copy(color = Color.White)
            Image(bmp, null, Modifier.matchParentSize().drawWithContent { drawContent(); val c = this.size.width / w; val m = 1.dp.toPx()
                // Close by: a line between the dots.
                if (c * zoom.zoom >= 8 * m) { val a = zoom.under(Offset.Zero); val b = zoom.under(Offset(this.size.width, this.size.height)); val line = Color(0x70808080)
                    for (x in (a.x / c).toInt()..(b.x / c).toInt()) zoom.shown(Offset(x * c, 0f)).x.let { drawLine(line, Offset(it, 0f), Offset(it, this.size.height)) }
                    for (y in (a.y / c).toInt()..(b.y / c).toInt()) zoom.shown(Offset(0f, y * c)).y.let { drawLine(line, Offset(0f, it), Offset(this.size.width, it)) } }
                // Round the tapped one or the piece being picked: light on dark, so it shows on any photo.
                fun round(l: Int, t: Int, wide: Int, high: Int) { val o = zoom.shown(Offset(l * c, t * c)); val s = Size(wide * c, high * c) * zoom.zoom
                    for ((i, line) in listOf(Color.Black to 4 * m, Color.White to 2 * m)) drawRect(i, o, s, style = Stroke(line)) }
                held?.let { t -> round(t.x - t.s.w * t.scale / 2, t.y - t.s.h * t.scale / 2, t.s.w * t.scale, t.s.h * t.scale) }
                // Moving: pink lines to each edge with how far it is, and the middle's line once it's there.
                showing?.let { t -> val bw = t.s.w * t.scale; val bh = t.s.h * t.scale; val l = t.x - bw / 2; val tp = t.y - bh / 2; val r = l + bw; val b = tp + bh
                    val mx = l + bw / 2f; val my = tp + bh / 2f
                    fun seg(x0: Float, y0: Float, x1: Float, y1: Float) { val a = zoom.shown(Offset(x0 * c, y0 * c)); val z = zoom.shown(Offset(x1 * c, y1 * c)); drawLine(Color.Black, a, z, 3 * m); drawLine(GUIDE, a, z, 1.5f * m) }
                    if (l == (w - bw) / 2) seg(mx, 0f, mx, h.toFloat())
                    if (tp == (h - bh) / 2) seg(0f, my, w.toFloat(), my)
                    fun gap(n: Int, x0: Float, y0: Float, x1: Float, y1: Float) { if (n <= 0) return; seg(x0, y0, x1, y1)
                        val said = measure.measure("$n", label); val at = zoom.shown(Offset((x0 + x1) / 2 * c, (y0 + y1) / 2 * c)) - Offset(said.size.width / 2f, said.size.height / 2f)
                        drawRect(GUIDE, at - Offset(2 * m, m), Size(said.size.width + 4 * m, said.size.height + 2 * m)); drawText(said, topLeft = at) }
                    gap(l, 0f, my, l.toFloat(), my); gap(w - r, r.toFloat(), my, w.toFloat(), my); gap(tp, mx, 0f, mx, tp.toFloat()); gap(h - b, mx, b.toFloat(), mx, h.toFloat()) }
                pulled?.let { (a, b, x, y) -> round(minOf(a, x), minOf(b, y), abs(x - a) + 1, abs(y - b) + 1) } }
                .zoomed(zoom), contentScale = ContentScale.FillBounds, filterQuality = if (near) FilterQuality.None else FilterQuality.Low)
        }
    }

    /** What it's drawn with. In colour any there is: mixed, off the picture, the palette's four, your last ones, and Mario Paint's fifteen, all in sight unless it's [one] row. */
    @Composable fun Colors(m: Modifier, one: Boolean) {
        val base = remember { MarioPaint.COLORS.drop(1).map { it or Draw.BLACK } }
        @Composable fun cell(on: Boolean, name: String?, c: Color, m: Modifier = Modifier.size(if (color) 36.dp else 52.dp, 36.dp), tap: () -> Unit, inside: @Composable () -> Unit) { val said = name?.let { tr(it) }
            Box(m.background(c).noGrid().border(if (on) 3.dp else 1.dp, MaterialTheme.colorScheme.primary).clickable { vm.sfx(Sfx.CLICK); tap() }.semantics { if (said != null) contentDescription = said }, contentAlignment = Alignment.Center) { inside() } }
        @Composable fun swatch(c: Int, on: Boolean, name: String?, m: Modifier = Modifier.size(if (color) 36.dp else 52.dp, 36.dp), tap: () -> Unit) =
            cell(on, if (on) "Picked" else name, Color(c), m, { dropper = false; tap() }) { if (on) CheckMark(if (Draw.light(c)) Color.Black else Color.White) }
        val mix = { dropper = false; mixing = true }
        Column(m, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            ScrollRow(gap = 6.dp) {
                if (color) { cell(false, "Color…", MaterialTheme.colorScheme.surface, tap = mix) { SmallIcon(Icons.Default.Palette) }
                    cell(dropper, "Pick", if (dropper) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface, tap = { dropper = !dropper; say = if (dropper) "Tap the picture for its color." else null }) { SmallIcon(Icons.Default.Colorize, if (dropper) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface) }
                } else if (hole == null) PxChip(false, { vm.sfx(Sfx.OPEN); mix() }, { Text("Color…") }, icon = Icons.Default.Palette)
                (0..3).forEach { s -> swatch(pal.argb(s), shade == s && (!color || mine == null), null) { shade = s; mine = null } }
                if (color) (vm.mixed.filter { it !in base } + if (one) base else emptyList()).forEach { c -> swatch(c, mine == c, Hsv.text(c)) { take(c) } }
            }
            if (color && !one) Row(Modifier.fillMaxWidth()) { base.forEach { c -> swatch(c, mine == c, Hsv.text(c), Modifier.weight(1f).height(32.dp)) { take(c) } } }
        }
    }

    /** What the tool can do. */
    @Composable fun Options() {
        if (tool == Draw.Tool.PAPER) ScrollRow(gap = 6.dp) {
            val papers = remember(vm.pages, w, h) { listOf(ByteArray(w * h)) + if (w == CartAlbum.W && h == CartAlbum.H) vm.pages else emptyList() }
            papers.forEachIndexed { i, page -> val thumb = remember(page, pal) { evenPixels(PhotoRenderer.render(CameraSave.Photo(97, -1, w, h, page, deleted = false, empty = false), pal)).asImageBitmap() }
                Image(thumb, tr(if (i == 0) "Blank" else "Page $i"), Modifier.height(56.dp).aspectRatio(w / h.toFloat()).noGrid().border(1.dp, MaterialTheme.colorScheme.primary)
                    .clickable { vm.sfx(Sfx.SWISH); sheet.paper(page); only = true }, filterQuality = FilterQuality.Low) } }
        if (tool == Draw.Tool.MOVE) { ChipRow {
                // Only this one goes, the others stay as they lie.
                AppOutlinedButton(shape = btnShape(), border = outlineBorder(), enabled = held != null, onClick = { held?.let { t -> vm.sfx(Sfx.DELETED); sheet.push(); sheet.now = sheet.lay(sheet.now, laid = sheet.now.laid.filter { it !== t }); stacked = false; if (sheet.now.laid.any { it.ink == null }) tapped = null } }) { GbIcon(Icons.Default.Delete); Text("Remove") }
                AppOutlinedButton(shape = btnShape(), border = outlineBorder(), enabled = held != null, onClick = { vm.sfx(Sfx.SWISH); held?.let { change(it.to(s = it.s.flipped(true))) } }) { FlipIcon(false); Text("Flip") }
                AppOutlinedButton(shape = btnShape(), border = outlineBorder(), enabled = held != null, onClick = { vm.sfx(Sfx.SWISH); held?.let { change(it.to(s = it.s.flipped(false))) } }) { FlipIcon(true); Text("Upside down") }
                AppOutlinedButton(shape = btnShape(), border = outlineBorder(), enabled = held != null, onClick = { vm.sfx(Sfx.SWISH); held?.let { change(it.to(s = it.s.turned())) } }) { GbIcon(Icons.Default.RotateRight); Text("Rotate") }
                AppOutlinedButton(shape = btnShape(), border = outlineBorder(), enabled = held != null, onClick = { held?.let { t -> vm.sfx(Sfx.SAVED); vm.keepStamps(listOf(t.pal?.takeIf { color }?.let { Draw.Stamp(t.s.w, t.s.h, t.s.px, Draw.colors(t.s, it)) } ?: t.s) + vm.myStamps); say = "It's with your stamps." } }) { GbIcon(Icons.Default.EmojiEmotions); Text("Keep as stamp") } }
            // A pixel at a time, held down it goes on; and right to the middle.
            held?.let { t -> val bw = t.s.w * t.scale; val bh = t.s.h * t.scale; val l = t.x - bw / 2; val tp = t.y - bh / 2
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Nudge(vm, Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Move left") { nudge(-1, 0, it) }; Nudge(vm, Icons.Default.KeyboardArrowUp, "Move up") { nudge(0, -1, it) }
                    Nudge(vm, Icons.Default.KeyboardArrowDown, "Move down") { nudge(0, 1, it) }; Nudge(vm, Icons.AutoMirrored.Filled.KeyboardArrowRight, "Move right") { nudge(1, 0, it) }
                    Text("Left $l · Top $tp", style = MaterialTheme.typography.bodySmall)
                }
                ChipRow {
                    PxChip(l == (w - bw) / 2, { vm.sfx(Sfx.CLICK); center(true) }, { Text("Middle across") }, icon = Icons.Default.AlignHorizontalCenter)
                    PxChip(tp == (h - bh) / 2, { vm.sfx(Sfx.CLICK); center(false) }, { Text("Middle down") }, icon = Icons.Default.AlignVerticalCenter)
                } } }
        if (tool.sizes.isNotEmpty()) ChipRow {
            tool.sizes.forEach { n -> PxChip(size == n, { vm.sfx(Sfx.CLICK); sizes[tool] = n }, { Text(if (tool.puts) "×$n" else "$n px") }) }
            if (tool == Draw.Tool.BOX || tool == Draw.Tool.CIRCLE) PxChip(filled, { vm.sfx(Sfx.CLICK); filled = !filled }, { Text("Filled in") })
            if (tool == Draw.Tool.TEXT) PxChip(outline, { vm.sfx(Sfx.CLICK); outline = !outline }, { Text("Outline") }) }
        if (tool == Draw.Tool.ERASER) { Text("Wipe it all", style = MaterialTheme.typography.titleSmall); ChipRow { Draw.Wipe.entries.forEach { how -> PxChip(false, { vm.sfx(Sfx.DELETED); val seen = sheet.argb(now, pal); sheet.push(); sheet.now = sheet.lay(sheet.now, IntArray(w * h), emptyList()); if (moves) { gone = 0f; wiping = seen to how } },
            { Text(how.label) }, enabled = now.over.any { it != 0 }) } } }
        if (tool == Draw.Tool.SELECT) ChipRow { PxChip(!cut, { vm.sfx(Sfx.CLICK); cut = false }, { Text("Copy") }); PxChip(cut, { vm.sfx(Sfx.CLICK); cut = true }, { Text("Cut out") })
            PxChip(only, { vm.sfx(Sfx.CLICK); only = !only }, { Text("Only what's drawn") }) }
        if (tool == Draw.Tool.FILL) { ChipRow { FramePattern.entries.forEach { p -> PxChip(tile == null && pattern == p, { vm.sfx(Sfx.CLICK); tiled = false; pattern = p }, { Text(p.label) }) }
                if (tiles.isNotEmpty()) PxChip(tile != null, { vm.sfx(Sfx.CLICK); tiled = true }, { Text(MarioPaint.NAME) }) }
            if (tile != null) StampRow(vm, tiles, tileAt, pal.takeIf { !color || !own }, { "Pattern $it" }) { tileAt = it } }
        if (tool == Draw.Tool.TEXT) {
            // Type, then tap or drag on the picture to place it.
            AppTextField(words, { words = PixelFont.take(it, 40) }, Modifier.fillMaxWidth(), singleLine = true, placeholder = { Text("Text") })
            if (fonts.size > 1) ChipRow { fonts.forEachIndexed { k, (n, _) -> PxChip(font == k, { vm.sfx(Sfx.CLICK); font = k }, { Text(n) }) } }
            ScrollRow(gap = 2.dp) {
                // The camera's kanji can't be typed on every keyboard; Mario Paint has some of them.
                val kanji = letters?.containsKey(CartFont.KANJI[0].code) == true
                (if (kanji) CartFont.KANJI.filter { letters.orEmpty().containsKey(it.code) }.map { "$it" } else PixelFont.symbols).forEach { c -> AppTextButton(shape = btnShape(), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 6.dp),
                    modifier = Modifier.defaultMinSize(minWidth = 40.dp), onClick = { vm.sfx(Sfx.CLICK); if (PixelFont.length(words) < 40) words += c }) { if (kanji) LetterGlyph(c, letters!!.getValue(c[0].code)) else FontGlyph(c) } } } }
        if (tool == Draw.Tool.STAMP) { if (kinds.size > 1) ChipRow { kinds.forEachIndexed { k, (n, _) -> PxChip(kind == k, { vm.sfx(Sfx.CLICK); kind = k; picked = 0 }, { Text(n) }) } }
            key(kind, stamps.size) { StampRow(vm, stamps, picked, pal.takeIf { !color || !own }, { "Stamp $it" }) { picked = it } }
            if (kinds.getOrNull(kind)?.first == "Yours") ChipRow { AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { vm.sfx(Sfx.DELETED); vm.keepStamps(vm.myStamps.filterIndexed { i, _ -> i != picked }); picked = 0 }) { GbIcon(Icons.Default.Delete); Text("Remove from yours") } } }
        // In colour: the palette of what comes next, or of the picked stamp.
        val ownable = if (tool == Draw.Tool.MOVE) held?.s?.argb != null else tile != null || tool == Draw.Tool.STAMP && stamps.getOrNull(picked)?.argb != null
        if (color && tool != Draw.Tool.ERASER && tool != Draw.Tool.SELECT) PaletteStrip(vm, if (ownable && own) -1 else ink, ownable) { i -> if (ownable) own = i < 0; if (i >= 0) ink = i; mine = null
            val to = vm.palettes.getOrNull(i); held?.takeIf { it.pal != to }?.let { change(it.to(pal = to)) } }
    }
    @Composable fun Extras() = ChipRow {
        if (sheets.size > 1) sheets.forEachIndexed { i, s -> PxChip(at == i, { vm.sfx(Sfx.CLICK); at = i }, { Text(s.job.size) }) }
        // Closer round the picked stamp or the middle, and back to the whole picture; two fingers do it too.
        AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { vm.sfx(Sfx.CLICK); zoom.toggle(held?.let { Offset(it.x * zoom.box.width / w, it.y * zoom.box.height / h) } ?: zoom.box.center) }) {
            GbIcon(if (zoom.on) Icons.Default.ZoomOut else Icons.Default.ZoomIn); Text(if (zoom.on) "Zoom ×${"%.1f".format(Words.locale, zoom.zoom)}" else "Zoom") }
        // Off, the theme's own, or Mario Paint's, out of the user's game file.
        val tunes = listOf(0) + (if (vm.themeMusic) listOf(THEME_TUNE) else emptyList()) + if (vm.paintMusic != null) (1..PaintTunes.COUNT).toList() else emptyList()
        val tune = vm.paintTune.takeIf { it in tunes } ?: if (vm.themeMusic) THEME_TUNE else 0
        if (tunes.size > 1) MenuChip(if (tune == 0) "Music: Off" else if (tune == THEME_TUNE) "Music: Theme" else "Music: $tune", Icons.Default.MusicNote,
            tunes.map { if (it == 0) "Off" else if (it == THEME_TUNE) "Theme music" else "Tune $it" } + if (vm.paintMusic == null && vm.paintSheets != null) listOf("Mario Paint…") else emptyList(), tunes.indexOf(tune)) { i ->
            if (i == tunes.size) { vm.sfx(Sfx.CLICK); say = "Open your Mario Paint game file again for its music." } else { vm.pickPaintTune(tunes[i]); if (!vm.sounds) say = "Sounds are off in Settings." } }
        else if (vm.paintSheets != null) PxChip(false, { vm.sfx(Sfx.CLICK); say = "Open your Mario Paint game file again for its music." }, { Text("Music") }, icon = Icons.Default.MusicNote)
        hole?.let { r -> AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { vm.sfx(Sfx.CLICK); sheet.push(); sheet.now = sheet.inked(sheet.now, Draw.around(sheet.top(sheet.now), w, h, r, paint)) }) { GbIcon(Icons.Default.CropFree); Text("Line round photo") } }
        for (across in listOf(true, false)) AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { vm.sfx(Sfx.SWISH); sheet.push(); sheet.now = sheet.lay(sheet.now, Draw.mirror(sheet.now.over.copyOf(), sheet.seen(sheet.now), w, h, across), emptyList()) }) {
            FlipIcon(!across); Text(if (across) "Mirror" else "Mirror down") }
    }
    @Composable fun Tools(across: Int, m: Modifier) = PickGrid(Draw.Tool.entries, across, tool, { it.label }, { vm.sfx(Sfx.CLICK); dropper = false; say = null; tool = it }, m,
        // A border has a photo in the middle instead of paper; paper is in the four shades only.
        enabled = { it != Draw.Tool.MOVE && it != Draw.Tool.PAPER || it == Draw.Tool.MOVE && loose || it == Draw.Tool.PAPER && !color && hole == null }) { GbIcon(icon(it), gap = false) }

    FullWindow({ leave() }) { wide ->
        @Composable fun Hint() = Text(say ?: when (tool) { Draw.Tool.MOVE -> if (held != null && stacked) "Tap again for the one under it." else if (color) "Tap to recolor, drag to move." else "Drag to move."
                Draw.Tool.SELECT -> "Drag round a piece."; else -> tool.label }, style = MaterialTheme.typography.bodySmall, maxLines = 2, modifier = Modifier.padding(horizontal = 4.dp))
        val ratio = w / h.toFloat()
        @Composable fun Middle(m: Modifier) = BoxWithConstraints(m.padding(6.dp), contentAlignment = Alignment.Center) { Box(Modifier.aspectRatio(ratio, matchHeightConstraintsFirst = maxWidth / maxHeight > ratio)) { Picture() } }
        Column(Modifier.fillMaxSize()) {
            EditBar(vm, { leave() }, sheet.canUndo, { tapped = null; sheet.undo() }, sheet.canRedo, { tapped = null; sheet.redo() }, job.keepLabel, sheets.any { it.canUndo }, { keep() }) { m ->
                if (wide) Colors(m, one = true) else Text(job.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = m.padding(vertical = 12.dp)) }
            if (wide) Row(Modifier.weight(1f).fillMaxWidth()) {
                Tools(3, Modifier.width(156.dp).fillMaxHeight().verticalScroll(rememberScrollState()).padding(start = 8.dp, top = 4.dp))
                Middle(Modifier.weight(1f).fillMaxHeight())
                Column(Modifier.width(280.dp).fillMaxHeight().verticalScroll(rememberScrollState()).padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { Extras(); Hint(); Options() }
            } else {
                // The picture as big as fits; under it always the same room, so it stays put from tool to tool.
                val room = (this@FullWindow.maxHeight - (if (color) 294.dp else 256.dp) - (this@FullWindow.maxWidth - 12.dp) / ratio).coerceIn(104.dp, 230.dp)
                Colors(Modifier.fillMaxWidth().padding(horizontal = 8.dp), one = false)
                Middle(Modifier.weight(1f).fillMaxWidth())
                Box(Modifier.padding(horizontal = 8.dp)) { Extras() }
                Column(Modifier.fillMaxWidth().height(room).verticalScroll(rememberScrollState()).padding(horizontal = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { Hint(); Options() }
                Tools(6, Modifier.fillMaxWidth().padding(8.dp))
            }
        }
    }
    if (mixing) ColorPicker(vm, if (color) paint else pal.argb(shade), { mixing = false }) { c -> mixing = false; sheet.intoColor(vm.palette); vm.keepColor(c); take(c) }
    if (asking) KeepChanges(vm, { asking = false }) { asking = false; if (it) keep() else { vm.sfx(Sfx.CLOSE); onDismiss() } }
}

private fun icon(t: Draw.Tool): ImageVector = when (t) {
    Draw.Tool.PEN -> Icons.Default.Brush; Draw.Tool.SPRAY -> SprayIcon; Draw.Tool.LINE -> LineIcon; Draw.Tool.BOX -> Icons.Default.CropSquare; Draw.Tool.CIRCLE -> Icons.Default.RadioButtonUnchecked
    Draw.Tool.FILL -> Icons.Default.FormatColorFill; Draw.Tool.ERASER -> EraserIcon; Draw.Tool.STAMP -> Icons.Default.EmojiEmotions; Draw.Tool.TEXT -> Icons.Default.TextFields
    Draw.Tool.SELECT -> Icons.Default.HighlightAlt; Draw.Tool.MOVE -> Icons.Default.OpenWith; Draw.Tool.PAPER -> Icons.Default.Description }

/** Stamps or what to fill with, to pick one: in the colours of [pal], null: in their own where they have them. */
@Composable
private fun StampRow(vm: CamViewModel, all: List<Draw.Stamp>, picked: Int, pal: Palette?, name: (Int) -> String, onPick: (Int) -> Unit) = ScrollRow(gap = 6.dp) {
    all.forEachIndexed { i, s -> val now = pal ?: vm.palette.takeIf { s.argb == null }
        val thumb = remember(s, now) { evenPixels(android.graphics.Bitmap.createBitmap(Draw.colors(s, now), s.w, s.h, android.graphics.Bitmap.Config.ARGB_8888)).asImageBitmap() }
        Box(Modifier.size(48.dp).background(Color(0xFFD9D9DE)).border(if (picked == i) 3.dp else 1.dp, MaterialTheme.colorScheme.primary).clickable { vm.sfx(Sfx.CLICK); onPick(i) }.padding(3.dp), contentAlignment = Alignment.Center) {
            val r = s.w / s.h.toFloat(); Image(thumb, tr(name(i + 1)), Modifier.aspectRatio(r, matchHeightConstraintsFirst = r < 1f).noGrid(), filterQuality = FilterQuality.Low) }
    }
}

/** [c] as [g] draws it, in the colour of the text around it. */
@Composable
private fun LetterGlyph(c: String, g: PxGlyph) {
    val ink = androidx.compose.material3.LocalContentColor.current; val cell = LocalScreenGrid.current?.cellPx ?: 4
    val d = androidx.compose.ui.platform.LocalDensity.current
    androidx.compose.foundation.Canvas(Modifier.size(with(d) { (g.w * cell).toDp() }, with(d) { (g.h * cell).toDp() }).semantics { contentDescription = tr(c) }) {
        for (y in 0 until g.h) for (x in 0 until g.w) if (g[x, y]) drawRect(ink, Offset(x * cell.toFloat(), y * cell.toFloat()), Size(cell.toFloat(), cell.toFloat()))
    }
}

/** The guides' colour while moving a stamp: pink, as drawing programs have it, outlined so it shows on any picture. */
private val GUIDE = Color(0xFFFF2E93)

/** One step a tap; held down, it goes on. */
@Composable
private fun Nudge(vm: CamViewModel, icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, step: (first: Boolean) -> Unit) {
    val src = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState(); val now by rememberUpdatedState(step); var going by remember { mutableStateOf(false) }
    LaunchedEffect(pressed) { if (pressed) { going = false; kotlinx.coroutines.delay(400); going = true; var first = true; while (true) { now(first); first = false; kotlinx.coroutines.delay(50) } } }
    AppOutlinedButton(onClick = { if (!going) { vm.sfx(Sfx.CLICK); now(true) }; going = false }, shape = btnShape(), border = outlineBorder(), interactionSource = src,
        contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp), modifier = Modifier.size(44.dp).semantics { contentDescription = tr(label) }) { GbIcon(icon, gap = false) }
}
