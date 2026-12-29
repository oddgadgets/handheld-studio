package dev.oddgadgets.handheldstudio

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.first

// Three photos through color filters into one, and a picture turned into a Game Boy photo.
/**
 * Your own picture turned into a Game Boy Camera photo: 128 × 112, four shades, the camera's own dithering. Pinch to
 * zoom and drag to place it in the frame; brightness and contrast work like the camera's; the preview is in the
 * picked palette.
 */
@Composable
internal fun ConvertDialog(vm: CamViewModel, src: android.graphics.Bitmap) {
    val luma = remember(src, vm.convertZoom, vm.convertX, vm.convertY) { cameraLuma(src, vm.convertZoom, vm.convertX, vm.convertY) }
    val px = remember(luma, vm.convertBrightness, vm.convertContrast) { GbPicture.fromLuma(luma, vm.convertBrightness, vm.convertContrast) }
    val layers = remember(src, vm.convertColor, vm.convertZoom, vm.convertX, vm.convertY, vm.convertBrightness, vm.convertContrast) {
        if (vm.convertColor) vm.convertLayers(src) else null
    }
    val bmp = remember(px, layers, vm.palette) {
        val p = CameraSave.Photo(98, -1, GbPicture.W, GbPicture.H, px, deleted = false, empty = false, color = layers)
        evenPixels(PhotoRenderer.render(p, vm.palette)).asImageBitmap()
    }
    AppDialog(
        onDismissRequest = { vm.cancelConvert() },
        title = { Text("Your picture") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                // Pinch and drag move the picture under the frame: dragging right shows more of its left side.
                Image(bmp, tr("Your picture as a Game Boy Camera photo. Pinch to zoom, drag to move it."),
                    Modifier.onGloballyPositioned { c -> vm.convertAt = androidx.compose.ui.geometry.Rect(c.positionOnScreen(), androidx.compose.ui.geometry.Size(c.size.width.toFloat(), c.size.height.toFloat())) }
                        .pictureSize(128f / 112f).noGrid().pointerInput(src) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            vm.convertZoom = (vm.convertZoom * zoom).coerceIn(1f, 8f)
                            val win = cameraWindow(src.width, src.height, vm.convertZoom, vm.convertX, vm.convertY)
                            val perPx = win[2].toFloat() / size.width
                            // Keep the centre where the window can actually go, so a drag back moves at once.
                            val halfW = win[2] / 2f / src.width; val halfH = win[3] / 2f / src.height
                            vm.convertX = (vm.convertX - pan.x * perPx / src.width).coerceIn(halfW, 1f - halfW)
                            vm.convertY = (vm.convertY - pan.y * perPx / src.height).coerceIn(halfH, 1f - halfH)
                        }
                    },
                    filterQuality = FilterQuality.Low)
                Text("Pinch and drag to frame it.", style = MaterialTheme.typography.bodySmall)
                // Colour: as three filter shots, like the camera's own colour photos (Colors to tweak, Put on cartridge as 3).
                SettingRow("Color photo", icon = null, subtitle = null) {
                    PxSwitch(vm.convertColor, { vm.sfx(Sfx.CLICK); vm.convertColor = it })
                }
                LevelLabel("Brightness", vm.convertBrightness != GbPicture.DEFAULT_BRIGHTNESS) { vm.sfx(Sfx.CLICK); vm.convertBrightness = GbPicture.DEFAULT_BRIGHTNESS }
                Level("Brightness", vm.convertBrightness) { vm.convertBrightness = it }
                LevelLabel("Contrast", vm.convertContrast != GbPicture.DEFAULT_CONTRAST) { vm.sfx(Sfx.CLICK); vm.convertContrast = GbPicture.DEFAULT_CONTRAST }
                Level("Contrast", vm.convertContrast) { vm.convertContrast = it }
                Text("Goes to the library.",
                    style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { AppButton(shape = btnShape(), onClick = { vm.keepConverted() }) { Text("Keep in library") } },
        dismissButton = { AppTextButton(shape = btnShape(), onClick = { vm.cancelConvert() }) { Text("Cancel") } },
    )
}

/** What the Combine colors dialog opens with: source photos, or a library colour picture to tweak ([editing]). */
internal class Combine(val photos: List<CameraSave.Photo>, val picks: List<ColorCombine.Channel>? = null,
                      val gains: FloatArray? = null, val editing: Long? = null, val mix: ColorCombine.Mix = ColorCombine.Mix.BRIGHTNESS,
                      /** Just taken: the shots aren't in the library. */
                      val fresh: Boolean = false,
                      /** What's drawn on it. */
                      val over: IntArray? = null) {
    companion object {
        /** A library colour picture opened again: its layers as photos, in channel order. */
        fun edit(id: Long, c: ColorCombine.Layers): Combine {
            val used = c.layers.withIndex().filter { it.value != null }
            return Combine(used.map { (ch, px) -> CameraSave.Photo(90 + ch, -1, c.width, c.height, px!!, deleted = false, empty = false,
                label = ColorCombine.Channel.entries[ch].label) }, used.map { ColorCombine.Channel.entries[it.index] }, c.gains.copyOf(), id, c.mix, over = c.over)
        }
    }
}

/**
 * Three photos taken through red, green and blue filters (and maybe a fourth without one, for the brightness) made
 * into one colour picture, kept in the library with what it's made of: each photo gets a channel and a strength,
 * and it can be opened again to change them or split back into photos.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CombineDialog(vm: CamViewModel, job: Combine, onDismiss: () -> Unit) {
    ShowingPicture(vm)
    val photos = job.photos
    val order = ColorCombine.Channel.entries
    var picks by remember(job) { mutableStateOf(job.picks ?: photos.indices.map { order[it] }) }
    // Strength per channel as 1..16 blocks, 8 = as taken.
    var levels by remember(job) { mutableStateOf(List(4) { ch -> ((job.gains?.get(ch) ?: 1f) * 8).roundToInt().coerceIn(1, 16) }) }
    var mix by remember(job) { mutableStateOf(job.mix) }
    val w = photos[0].width; val h = photos[0].height
    // Per photo: how far it's moved to line up with the others (the camera moved a little between filter shots).
    val line = remember(job) { LineUp(photos.size) }; val shifts = line.shifts
    val layers = remember(picks, levels, shifts, mix) {
        ColorCombine.Layers(w, h, order.map { ch -> picks.indexOf(ch).takeIf { it >= 0 }?.let { k ->
            photos.getOrNull(k)?.pixels?.let { ColorCombine.shift(it, w, h, shifts[k].first, shifts[k].second) } } },
            FloatArray(4) { levels[it] / 8f }, mix, job.over)
    }
    val color = remember(layers) {
        if (!layers.complete) null else android.graphics.Bitmap.createBitmap(layers.argb(), w, h, android.graphics.Bitmap.Config.ARGB_8888)
    }
    AppDialog(
        // Shots just taken are only here: Back doesn't throw them away.
        onDismissRequest = { if (!job.fresh) onDismiss() },
        // A stray tap next to it doesn't lose the lining up.
        properties = DialogProperties(dismissOnClickOutside = false),
        title = { Text(if (job.editing != null) "Colors" else "Combine colors") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()).opensUp(vm), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                // Colour fringes show how far off a photo is. Auto fits every photo to the green one (or the first).
                Box(Modifier.pictureSize(w.toFloat() / h).noGrid().background(Color.Black)
                    .dragsLineUp(vm, line, w),
                    contentAlignment = Alignment.Center) {
                    if (color != null) Image(evenPixels(color).asImageBitmap(), tr("The colour picture"), Modifier.fillMaxSize(), filterQuality = FilterQuality.Low)
                    else Text("Pick red, green and blue.", color = Color.White, textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.padding(16.dp))
                }
                LineUpControls(vm, line, photos, picks.map { if (it == ColorCombine.Channel.LIGHT) "Light" else it.label }, picks.indexOf(ColorCombine.Channel.GREEN).coerceAtLeast(0))
                if (photos.size > 3) { GroupLabel("Shot without a filter")
                    ChipRow { ColorCombine.Mix.entries.forEach { m -> PxChip(mix == m, { vm.sfx(Sfx.CLICK); mix = m }, { Text(m.label) }) } } }
                GroupLabel("Strength")
                photos.forEachIndexed { i, p ->
                    // The photo and its strength, then its channel: one row of equal buttons under them.
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.width(56.dp).aspectRatio(p.width.toFloat() / p.height).noGrid()) {
                                Image(evenPixels(PhotoRenderer.render(p, vm.palette)).asImageBitmap(), p.title, Modifier.fillMaxSize(), filterQuality = FilterQuality.Low)
                            }
                            val ch = picks[i].ordinal
                            Box(Modifier.padding(start = 8.dp).weight(1f)) { Level("Strength, ${p.title}", levels[ch]) { v -> levels = levels.toMutableList().also { it[ch] = v } } }
                        }
                        // Four don't fit as equal ones in every look ("GREE"): those are as wide as their names.
                        val equal = photos.size <= 3
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            order.filter { it != ColorCombine.Channel.LIGHT || photos.size > 3 }.forEach { ch ->
                                // Picking a channel that another photo has swaps the two.
                                PxChip(picks[i] == ch, {
                                    vm.sfx(Sfx.CLICK)
                                    val j = picks.indexOf(ch)
                                    picks = picks.toMutableList().also { l -> if (j >= 0) l[j] = l[i]; l[i] = ch }
                                }, {
                                    Text(if (ch == ColorCombine.Channel.LIGHT) "Light" else ch.label, maxLines = 1,
                                        modifier = if (equal) Modifier.fillMaxWidth() else Modifier, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                                }, modifier = if (equal) Modifier.weight(1f) else Modifier)
                            }
                        }
                    }
                }
                if (job.fresh) AppTextButton(shape = btnShape(), onClick = { vm.keepShots(photos); onDismiss() }) {
                    GbIcon(Icons.Default.LibraryAdd); Text("Keep the shots instead")
                }
                if (job.editing != null) AppTextButton(shape = btnShape(), onClick = { vm.splitColor(job.editing); onDismiss() }) {
                    GbIcon(Icons.Default.Layers); Text("Split into photos")
                }
            }
        },
        confirmButton = {
            AppButton(shape = btnShape(), enabled = color != null, onClick = { onDismiss(); vm.keepColor(layers, job.editing, photos, picks) }) {
                GbIcon(Icons.Default.LibraryAdd); Text(if (job.editing != null) "Done" else "Keep in library")
            }
        },
        dismissButton = { AppTextButton(shape = btnShape(), onClick = onDismiss) { Text(if (job.fresh) "Discard" else "Cancel") } },
    )
}
