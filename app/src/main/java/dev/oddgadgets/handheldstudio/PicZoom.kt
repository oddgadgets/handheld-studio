package dev.oddgadgets.handheldstudio

import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.center
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEvent

/** How far a picture in a [box] is zoomed in and moved about: the viewer's, the print preview's and Draw's. [most]: the closest. */
internal class PicZoom(val most: Float = 8f) {
    var box by mutableStateOf(Size.Zero)
    var zoom by mutableStateOf(1f); private set
    var pan by mutableStateOf(Offset.Zero); private set
    val on get() = zoom > 1f

    /** [k] times closer round [about], and moved by [move]; the picture never leaves the box's edge. */
    fun by(k: Float, move: Offset = Offset.Zero, about: Offset = box.center) {
        val z = (zoom * k).coerceIn(1f, most); val real = z / zoom; val c = about - box.center
        val to = c * (1 - real) + pan * real + move; val x = box.width * (z - 1) / 2; val y = box.height * (z - 1) / 2
        zoom = z; pan = Offset(to.x.coerceIn(-x, x), to.y.coerceIn(-y, y))
    }
    /** What the fingers did: what's between them stays between them. */
    fun by(e: PointerEvent) = by(e.calculateZoom(), e.calculatePan(), e.calculateCentroid(useCurrent = false).takeIf { it.isSpecified } ?: box.center)
    /** Closer round [about], or back to the whole picture. */
    fun toggle(about: Offset = box.center) = if (on) { zoom = 1f; pan = Offset.Zero } else by(most * 3 / 8, about = about)

    /** Where the finger at [o] is on the picture as if it weren't zoomed, and the other way round. */
    fun under(o: Offset) = box.center + (o - box.center - pan) / zoom
    fun shown(p: Offset) = box.center + (p - box.center) * zoom + pan
}

internal fun Modifier.zoomed(z: PicZoom) = graphicsLayer { scaleX = z.zoom; scaleY = z.zoom; translationX = z.pan.x; translationY = z.pan.y }
