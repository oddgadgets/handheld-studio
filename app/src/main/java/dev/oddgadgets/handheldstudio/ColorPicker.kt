package dev.oddgadgets.handheldstudio

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** A colour as hue (0 to 360), how full and how bright (0 to 1), and back. */
internal object Hsv {
    fun of(argb: Int): FloatArray { val r = (argb shr 16 and 255) / 255f; val g = (argb shr 8 and 255) / 255f; val b = (argb and 255) / 255f
        val v = maxOf(r, g, b); val d = v - minOf(r, g, b)
        val h = if (d == 0f) 0f else 60 * (if (v == r) (g - b) / d + (if (g < b) 6 else 0) else if (v == g) (b - r) / d + 2 else (r - g) / d + 4)
        return floatArrayOf(h, if (v == 0f) 0f else d / v, v) }
    fun argb(h: Float, s: Float, v: Float): Int { fun part(n: Int): Int { val k = (n + h / 60f) % 6; return Math.round(255 * (v - v * s * minOf(k, 4 - k, 1f).coerceAtLeast(0f))) }
        return 0xFF000000.toInt() or (part(5) shl 16) or (part(3) shl 8) or part(1) }
    /** #RGB or #RRGGBB, with or without the #. */
    fun read(t: String): Int? { val x = t.trim().removePrefix("#"); if (x.any { it.digitToIntOrNull(16) == null }) return null
        return when (x.length) { 3 -> x.map { "$it$it" }.joinToString(""); 6 -> x; else -> null }?.toInt(16)?.or(0xFF000000.toInt()) }
    fun text(argb: Int) = "#%06X".format(argb and 0xFFFFFF)
}

/** Any colour there is: how full across and how bright upwards, the rainbow under it, or typed in. */
@Composable
internal fun ColorPicker(vm: CamViewModel, first: Int, onDismiss: () -> Unit, onPick: (Int) -> Unit) {
    val start = remember { Hsv.of(first) }
    var hue by remember { mutableFloatStateOf(start[0]) }; var full by remember { mutableFloatStateOf(start[1]) }; var bright by remember { mutableFloatStateOf(start[2]) }
    var typed by remember { mutableStateOf<String?>(null) }
    fun set(argb: Int) { val c = Hsv.of(argb); if (c[1] > 0f) { hue = c[0] }; full = c[1]; bright = c[2] }
    val now = Hsv.argb(hue, full, bright)
    // The Game Boy looks have big dots, the others a smooth field.
    val cells = LocalGbLook.current; val edge = MaterialTheme.colorScheme.outline
    AppDialog(onDismissRequest = onDismiss, title = { Text("Pick a color") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Canvas(Modifier.fillMaxWidth().height(160.dp).noGrid().border(1.dp, edge).semantics { contentDescription = tr("Brightness") + ", " + tr("Color") }.drags { x, y -> full = x; bright = 1 - y; typed = null }) {
                field(if (cells) 20 else 64, if (cells) 12 else 40) { x, y -> Color(Hsv.argb(hue, x, 1 - y)) }
                ring(Offset(full * size.width, (1 - bright) * size.height)) }
            Canvas(Modifier.fillMaxWidth().height(36.dp).noGrid().border(1.dp, edge).semantics { contentDescription = tr("Hue") }.drags { x, _ -> hue = (x * 360).coerceAtMost(359.9f); typed = null }) {
                field(if (cells) 24 else 96, 1) { x, _ -> Color(Hsv.argb(x * 360 % 360, 1f, 1f)) }
                ring(Offset(hue / 360 * size.width, size.height / 2)) }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.size(80.dp, 44.dp).noGrid().border(1.dp, edge)) { for (c in listOf(first, now)) Box(Modifier.weight(1f).height(44.dp).background(Color(c))) }
                AppTextField(typed ?: Hsv.text(now), { t -> typed = t.take(7); Hsv.read(t.take(7))?.let(::set) }, Modifier.weight(1f))
            }
        }
    }, confirmButton = { AppButton(shape = btnShape(), onClick = { vm.sfx(Sfx.CLICK); onPick(typed?.let(Hsv::read) ?: now) }) { Text("Use") } },
        dismissButton = { AppTextButton(shape = btnShape(), onClick = { vm.sfx(Sfx.CLOSE); onDismiss() }) { Text("Cancel") } })
}

private fun DrawScope.field(across: Int, down: Int, color: (Float, Float) -> Color) { for (y in 0 until down) for (x in 0 until across) {
    val l = kotlin.math.floor(x * size.width / across); val t = kotlin.math.floor(y * size.height / down)
    drawRect(color(if (across == 1) 0f else x / (across - 1f), if (down == 1) 0f else y / (down - 1f)), Offset(l, t), Size(kotlin.math.ceil((x + 1) * size.width / across) - l, kotlin.math.ceil((y + 1) * size.height / down) - t)) } }
/** Where it is: light on dark, seen on any colour. */
private fun DrawScope.ring(at: Offset) { val r = 9.dp.toPx(); val o = Offset(at.x.coerceIn(r, size.width - r), at.y.coerceIn(r, size.height - r)) - Offset(r, r)
    for ((c, wide) in listOf(Color.Black to 4.dp, Color.White to 2.dp)) drawRect(c, o, Size(2 * r, 2 * r), style = Stroke(wide.toPx())) }
/** Where the finger is in it, 0 to 1 each way, from the first touch on. */
private fun Modifier.drags(at: (Float, Float) -> Unit) = pointerInput(Unit) { awaitEachGesture { val d = awaitFirstDown(); d.consume()
    fun go(o: Offset) = at((o.x / size.width).coerceIn(0f, 1f), (o.y / size.height).coerceIn(0f, 1f))
    go(d.position)
    while (true) { val c = awaitPointerEvent().changes.firstOrNull { it.id == d.id } ?: break; if (!c.pressed) break; c.consume(); go(c.position) } } }
