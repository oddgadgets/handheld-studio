package dev.oddgadgets.handheldstudio

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp

/** What's on its way into a Mario Paint save: a picture, or an animation's [count], [ms] each. [photo]: the phone's own. */
class Painting(val count: Int = 1, val ms: Int = 0, val photo: Boolean = false, val pic: (Int) -> PaintSave.Still) {
    val moves get() = count > 1
    /** The save it goes into, once picked. */
    var save by mutableStateOf<android.net.Uri?>(null)
    /** It didn't fit into that one. */
    var full by mutableStateOf(false)
}

/** How a picture of [sw] × [sh] lies on [w] × [h] dots: [k] times as big, from [left], [top]. */
internal class Placing(val sw: Int, val sh: Int, val w: Int, val h: Int, fill: Boolean) {
    val whole = minOf(w / sw.toFloat(), h / sh.toFloat()); val fill = maxOf(w / sw.toFloat(), h / sh.toFloat())
    var k by mutableFloatStateOf(0f); private set
    var left by mutableFloatStateOf(0f); private set
    var top by mutableFloatStateOf(0f); private set
    init { size(if (fill) this.fill else whole) }
    /** That size, in the middle. */
    fun size(to: Float) { k = to; left = (w - sw * k) / 2; top = (h - sh * k) / 2 }
    /** [zoom] times bigger round [x], [y], moved by [dx], [dy]: it covers the dots, or stays on them where it's smaller. */
    fun by(zoom: Float, x: Float, y: Float, dx: Float, dy: Float) { val now = (k * zoom).coerceIn(minOf(whole, 1f), fill * 8); val r = now / k; k = now
        fun stay(at: Float, room: Float) = at.coerceIn(minOf(0f, room), maxOf(0f, room))
        left = stay(x - (x - left) * r + dx, w - sw * k); top = stay(y - (y - top) * r + dy, h - sh * k) }
}

/** A picture or an animation into a copy of the owner's Mario Paint save ([PaintSave]): how it lies there, in the game's colours. */
@Composable
internal fun PaintDialog(vm: CamViewModel, job: Painting) {
    var sheet by remember(job) { mutableStateOf(PaintSave.sheet(job.count)) }
    val w = if (job.moves) sheet.w else MarioPaint.W; val h = if (job.moves) sheet.h else MarioPaint.H
    val (which, ms) = remember(job, sheet) { if (job.moves) PaintSave.picks(job.count, sheet.count, job.ms) else listOf(0) to 0 }
    val pics = remember(job, which) { which.distinct().associateWith(job.pic) }
    val at = remember(job, w, h) { pics.values.first().let { Placing(it.w, it.h, w, h, job.photo) } }
    // A Game Boy photo has its dots already.
    var mixed by remember(job) { mutableStateOf(job.photo || job.moves) }; var alone by remember(job) { mutableStateOf(false) }
    val dots = remember(pics, at, at.k, at.left, at.top) { pics.mapValues { (_, s) -> PaintSave.placed(s, w, h, at.k, at.left, at.top) } }
    val others = remember(dots) { dots.values.any(PaintSave::others) }
    val drawn = remember(dots, mixed) { dots.mapValues { (_, a) -> PaintSave.colors(a, w, mixed && others) } }
    val reel = remember(drawn, which) { Reel(which.size) { evenPixels(android.graphics.Bitmap.createBitmap(PaintSave.shown(drawn.getValue(which[it])), w, h, android.graphics.Bitmap.Config.ARGB_8888)).asImageBitmap() } }
    fun write() { job.save?.let { u -> vm.intoPaintSave(u, { job.full = true }, { vm.painting = null }) { file -> if (job.moves) PaintSave.write(file, moving = PaintSave.Moving(sheet, which.map(drawn::getValue), ms), alone = alone) else PaintSave.write(file, drawn.getValue(0), alone = alone) } } }
    val pick = rememberPaintSave(vm) { u -> vm.pickPaintSave(job, u) { write() } }
    val other = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { u -> if (u != null) vm.paintPicture(u) }
    fun click(f: () -> Unit) { vm.sfx(Sfx.CLICK); f() }
    AppDialog(onDismissRequest = { vm.painting = null }, title = { Text(MarioPaint.NAME) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Image(reel.playing(ms.coerceAtLeast(60).toLong()), tr("Drawing"), Modifier.pictureSize(w / h.toFloat()).noGrid().pointerInput(at) {
                    detectTransformGestures { c, pan, zoom, _ -> val d = w / size.width.toFloat(); at.by(zoom, c.x * d, c.y * d, pan.x * d, pan.y * d) } }, filterQuality = FilterQuality.Low)
                Text("Pinch and drag to frame it.", style = MaterialTheme.typography.bodySmall)
                if (job.moves) ChipRow { MarioPaint.Sheet.entries.forEach { s -> PxChip(sheet == s, { click { sheet = s } }, { Text("${s.count} pictures") }) } }
                if (at.whole != at.fill) ChipRow {
                    if (at.whole > 1f) PxChip(at.k == 1f, { click { at.size(1f) } }, { Text("×1") })
                    PxChip(at.k == at.whole, { click { at.size(at.whole) } }, { Text("Whole") })
                    PxChip(at.k == at.fill, { click { at.size(at.fill) } }, { Text("Filled") })
                }
                if (others) ChipRow { PxChip(mixed, { click { mixed = true } }, { Text("Dithered") }); PxChip(!mixed, { click { mixed = false } }, { Text("Flat") }) }
                if (job.full) { Text("Too much for one save.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    SettingRow(if (job.moves) "Leave out its drawing" else "Leave out its animation", icon = null, subtitle = null) { PxSwitch(alone, { click { alone = it } }) } }
                Text(if (job.moves) "This becomes the animation in your save." else "This becomes the drawing in your save.", style = MaterialTheme.typography.bodySmall)
                if (!job.moves) AppTextButton(shape = btnShape(), onClick = { other.launch("image/*") }) { GbIcon(Icons.Default.FolderOpen); Text("Other picture…") }
            }
        },
        confirmButton = { SaveToButton({ if (job.save == null) pick() else write() }, enabled = vm.busy == null) { GbIcon(Icons.Default.SaveAlt); Text(if (job.save == null) "Save to…" else "Save") } },
        dismissButton = { AppTextButton(shape = btnShape(), onClick = { vm.painting = null }) { Text("Cancel") } })
}

/** Asks which Mario Paint save to write into: one opened before or on the SD card, or any other file. Call what it gives back to ask; [picked] gets the save. */
@Composable
internal fun rememberPaintSave(vm: CamViewModel, picked: (android.net.Uri) -> Unit): () -> Unit {
    var asking by remember { mutableStateOf(false) }
    val other = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u -> if (u != null) picked(u) }
    if (asking) { val names by androidx.compose.runtime.produceState(emptyList<Pair<android.net.Uri, String>>(), vm.paintSaves) { value = vm.paintSaves.map { it to (vm.fileName(it) ?: MarioPaint.SAVE_NAME) } }
        AppDialog(onDismissRequest = { asking = false }, title = { Text("Save to") },
            text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("The old one is kept in Download.", style = MaterialTheme.typography.bodySmall)
                names.forEach { (u, n) -> SaveToButton({ asking = false; picked(u) }, Modifier.fillMaxWidth()) { Text(n, own = true, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) } }
                AppOutlinedButton(shape = btnShape(), border = outlineBorder(), modifier = Modifier.fillMaxWidth(), onClick = { vm.sfx(Sfx.CLICK); asking = false; other.launch(arrayOf("*/*")) }) { GbIcon(Icons.Default.FolderOpen); Text("Other file…") } } },
            confirmButton = { AppTextButton(shape = btnShape(), onClick = { vm.sfx(Sfx.CLOSE); asking = false }) { Text("Cancel") } }) }
    return { if (vm.paintSaves.isEmpty()) other.launch(arrayOf("*/*")) else { vm.sfx(Sfx.OPEN); asking = true } }
}
