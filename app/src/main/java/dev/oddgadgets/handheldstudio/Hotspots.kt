package dev.oddgadgets.handheldstudio

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * A place on a camera photo that leads to another one when it's pressed (on the camera: View, Show, Hot-spot; "Pictrip" on a Japanese one).
 * [x], [y] in steps of 8 pixels, two steps wide and high; [sound] and [effect] as the camera numbers them from 0, null = none;
 * [to]: the *slot* of the photo it goes to, not its place in the album (found by swapping two photos in the camera's own game), null = nowhere.
 */
data class Hotspot(val x: Int, val y: Int, val sound: Int? = null, val effect: Int? = null, val to: Int? = null) {
    /** The camera's own ways to change photos, in its order, as watched in its own game. */
    enum class Effect(val label: String, val ms: Int = 700) { BLOCKS("Blocks"), WIPE("Wipe"), FADE("Fade"), NEGATIVE("Negative", 1200), FLASH("Flash"), CURTAIN("Curtain"), SPIRAL("Spiral");
        /** Whether the new photo shows at this step (16 by 14 of them), [t] of the way. Fade, Negative and Flash change all of it at once. */
        fun shows(cx: Int, cy: Int, t: Float): Boolean = t >= 1f || when (this) {
            BLOCKS -> t * 17 - (13 - cy) > (cx * 7 + cy * 3) % 3
            WIPE -> cx >= 16 * (1 - t)
            CURTAIN -> abs(cx - 7.5f) < 8 * t
            SPIRAL -> maxOf(abs(cx - 7.5f) / 8, abs(cy - 6.5f) / 7) < t
            FADE, NEGATIVE -> false
            FLASH -> t > 0.6f
        } }
    companion object { const val MAX = 5; const val MAX_X = 14; const val MAX_Y = 12; const val SOUNDS = 64 }
}

/** [old] (its shades swapped already for Negative) on its way to [new], [t] of the way, the way the camera does [effect]. */
internal fun DrawScope.changing(old: ImageBitmap, new: ImageBitmap, effect: Hotspot.Effect?, t: Float) {
    val all = IntSize(size.width.roundToInt(), size.height.roundToInt())
    fun pic(b: ImageBitmap) = drawImage(b, dstSize = all, filterQuality = FilterQuality.Low)
    if (effect == null || t >= 1f) { pic(new); return }
    pic(old)
    // In the Game Boy's four steps.
    if (effect == Hotspot.Effect.FADE) { drawRect(Color.Black, alpha = ((t * 4).toInt() / 3f).coerceAtMost(1f)); return }
    if (effect == Hotspot.Effect.FLASH && t in 0.15f..0.6f) { drawRect(Color.White); return }
    val cw = size.width / 16; val ch = size.height / 14; val p = Path()
    for (cy in 0 until 14) for (cx in 0 until 16) if (effect.shows(cx, cy, t)) p.addRect(Rect(Offset(cx * cw, cy * ch), Size(cw + 0.5f, ch + 0.5f)))
    clipPath(p) { pic(new) }
}

/** Places, moves and tries the hotspots of a photo on the camera, and writes them there. */
@Composable
internal fun HotspotsDialog(vm: CamViewModel, p: CameraSave.Photo, onDismiss: () -> Unit) {
    val save = vm.save ?: return
    ShowingPicture(vm)
    val photos = remember(save) { save.photos.filter { !it.deleted && !it.empty && it.slot >= 0 } }
    val was = remember(save) { PhotoInfo.hotspots(save.infoBlock(p.slot)) }
    var spots by remember { mutableStateOf(was) }; var sel by remember { mutableStateOf(if (was.isEmpty()) -1 else 0) }
    // Trying: the photo that's showing, and the one it came from.
    var trying by remember { mutableStateOf(false) }; var at by remember { mutableStateOf(p) }; var from by remember { mutableStateOf(p) }; var how by remember { mutableStateOf<Hotspot.Effect?>(null) }
    val way = remember { Animatable(1f) }; val scope = rememberCoroutineScope()
    val palette = vm.palette
    fun draw(x: CameraSave.Photo) = evenPixels(PhotoRenderer.render(x, palette)).asImageBitmap()
    val now = remember(at, palette) { draw(at) }; val swap = how == Hotspot.Effect.NEGATIVE
    val before = remember(from, palette, swap) { draw(if (!swap) from else CameraSave.Photo(from.index, from.slot, from.width, from.height, ByteArray(from.pixels.size) { (3 - from.pixels[it]).toByte() }, deleted = false, empty = false)) }
    val here = if (at.slot == p.slot) spots else PhotoInfo.hotspots(save.infoBlock(at.slot))
    fun change(f: (Hotspot) -> Hotspot) { if (sel in spots.indices) spots = spots.mapIndexed { i, s -> if (i == sel) f(s) else s } }
    fun press(s: Hotspot) { val to = photos.firstOrNull { it.slot == s.to }; vm.sfx(if (to == null) Sfx.CLICK else Sfx.SWISH); if (to == null || way.isRunning) return
        // Back at the start before the new photo is there, or it would show for a moment first.
        scope.launch { way.snapTo(0f); from = at; at = to; how = s.effect?.let { Hotspot.Effect.entries[it] }; way.animateTo(1f, tween(how?.ms ?: 0, easing = LinearEasing)) } }
    val shown by rememberUpdatedState(here); val pick by rememberUpdatedState(sel); val press by rememberUpdatedState(::press)
    val ink = MaterialTheme.colorScheme.primary
    AppDialog(onDismissRequest = onDismiss, properties = androidx.compose.ui.window.DialogProperties(dismissOnClickOutside = false), title = { Text("Hotspots") },
        text = { Column(Modifier.verticalScroll(rememberScrollState()).opensUp(vm), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val name = tr(at.title)
            Box(Modifier.pictureSize(128f / 112).noGrid().semantics { contentDescription = name }
                .pointerInput(trying) {
                    fun under(o: Offset) = shown.indexOfLast { s -> o.x * 16 / size.width - s.x in 0f..2f && o.y * 14 / size.height - s.y in 0f..2f }
                    detectTapGestures { o -> val k = under(o); if (k >= 0) { if (trying) press(shown[k]) else { vm.sfx(Sfx.CLICK); sel = k } } } }
                .pointerInput(trying) { if (!trying) {
                    var x = 0f; var y = 0f; var held = false
                    detectDragGestures(onDragStart = { o ->
                        // The one under the finger, or right next to it.
                        val near = shown.indices.minByOrNull { k -> maxOf(abs(o.x * 16 / size.width - shown[k].x - 1), abs(o.y * 14 / size.height - shown[k].y - 1)) }
                        held = near != null && maxOf(abs(o.x * 16 / size.width - shown[near].x - 1), abs(o.y * 14 / size.height - shown[near].y - 1)) < 2
                        if (held) { sel = near!!; x = shown[near].x.toFloat(); y = shown[near].y.toFloat() } }) { c, d ->
                        if (held) { c.consume(); x += d.x * 16 / size.width; y += d.y * 14 / size.height
                            val s = shown[pick]; val nx = x.roundToInt().coerceIn(0, Hotspot.MAX_X); val ny = y.roundToInt().coerceIn(0, Hotspot.MAX_Y)
                            if (nx != s.x || ny != s.y) { vm.sfx(Sfx.CLICK); change { it.copy(x = nx, y = ny) } } } } } }
                .drawBehind {
                    changing(before, now, how, way.value)
                    val c = size.width / 16; val d = size.height / 14; val line = 2.dp.toPx()
                    if (!way.isRunning) here.forEachIndexed { k, s -> val o = Offset(s.x * c, s.y * d); val z = Size(2 * c, 2 * d); val on = !trying && k == sel
                        // Black and white around it, to be seen on any picture; the picked one is filled and thicker.
                        val w = if (on) line * 1.5f else line
                        drawRect(if (on) ink else Color.White, o, z, alpha = if (on) 0.7f else 0.25f)
                        drawRect(Color.Black, o, z, style = Stroke(w * 2)); drawRect(Color.White, o, z, style = Stroke(w)) }
                })
            if (trying) Text(if (at.slot == p.slot) "Press a hotspot." else at.title, style = MaterialTheme.typography.bodySmall)
            else {
                if (spots.isEmpty()) Text("Press one on the camera and it goes to another photo (View, Show, Hot-spot).", style = MaterialTheme.typography.bodySmall)
                spots.getOrNull(sel)?.let { s ->
                    ChipRow {
                        val to = photos.indexOfFirst { it.slot == s.to }
                        MenuChip("Goes to: " + if (to < 0) "Nowhere" else photos[to].title, Icons.AutoMirrored.Filled.ArrowForward, listOf("Nowhere") + photos.map { it.title }, to + 1) { i -> vm.sfx(Sfx.CLICK); change { it.copy(to = if (i == 0) null else photos[i - 1].slot) } }
                        MenuChip("Effect: " + (s.effect?.let { Hotspot.Effect.entries[it].label } ?: "None"), Icons.Default.AutoAwesome, listOf("None") + Hotspot.Effect.entries.map { it.label }, (s.effect ?: -1) + 1) { i -> vm.sfx(Sfx.CLICK); change { it.copy(effect = if (i == 0) null else i - 1) } }
                        // Numbered as on the camera; they can only be heard there.
                        MenuChip("Sound: ${s.sound?.let { it + 1 } ?: "None"}", Icons.Default.MusicNote, listOf("None") + List(Hotspot.SOUNDS) { "${it + 1}" }, (s.sound ?: -1) + 1) { i -> vm.sfx(Sfx.CLICK); change { it.copy(sound = if (i == 0) null else i - 1) } }
                    }
                }
            }
            ChipRow {
                if (!trying) {
                    AppOutlinedButton(shape = btnShape(), border = outlineBorder(), enabled = spots.size < Hotspot.MAX, onClick = { vm.sfx(Sfx.POP)
                        val free = listOf(7 to 6, 3 to 3, 11 to 3, 3 to 9, 11 to 9).first { (x, y) -> spots.none { it.x == x && it.y == y } }; spots = spots + Hotspot(free.first, free.second); sel = spots.lastIndex }) { GbIcon(Icons.Default.Add); Text("Add") }
                    if (sel in spots.indices) AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { vm.sfx(Sfx.CLICK); spots = spots.filterIndexed { i, _ -> i != sel }; sel = spots.lastIndex }) { GbIcon(Icons.Default.Delete); Text("Remove") }
                }
                if (spots.isNotEmpty()) PxChip(trying, { vm.sfx(Sfx.CLICK); trying = !trying; at = p; from = p; how = null }, { Text("Try") }, icon = Icons.Default.PlayArrow)
            }
        } },
        confirmButton = { AppButton(shape = btnShape(), enabled = vm.canEditCart && spots != was, onClick = { vm.setHotspots(p, spots); onDismiss() }) { Text("Write") } },
        dismissButton = { AppTextButton(shape = btnShape(), onClick = onDismiss) { Text("Cancel") } })
}
