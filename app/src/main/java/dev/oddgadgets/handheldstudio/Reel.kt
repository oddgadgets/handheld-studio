package dev.oddgadgets.handheldstudio

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * The pictures of an animation or a wiggle (one for a still), for the viewer, the slide show and the tiles: each is made just before
 * it shows, and kept as long as there's [room], so a time-lapse of hundreds doesn't fill the phone's memory. The first one always stays.
 */
internal class Reel(val size: Int, private val room: Long = Runtime.getRuntime().maxMemory() / 8, private val make: (Int) -> ImageBitmap) {
    private val kept = HashMap<Int, ImageBitmap>(); private var used = 0L
    fun at(i: Int): ImageBitmap {
        synchronized(kept) { kept[i]?.let { return it } }
        val pic = make(i); val takes = pic.width * pic.height * 4L
        synchronized(kept) { if (i !in kept && (i == 0 || used + takes <= room)) { kept[i] = pic; used += takes } }
        return pic
    }
}

/** The one showing now: round and round, [ms] each. With a [clock] (seconds into its song): the one that goes with that moment, as in a video. */
@Composable
internal fun Reel.playing(ms: Long, clock: (() -> Double)? = null): ImageBitmap {
    var pic by remember(this) { mutableStateOf(at(0)) }
    val each by rememberUpdatedState(ms)
    val told by rememberUpdatedState(clock)
    if (size > 1) LaunchedEffect(this, clock != null) {
        var i = if (clock == null) 0 else -1
        while (true) { val secs = told ?: break; val n = ((secs() * 1000 / each).toLong() % size).toInt()
            if (n != i) { i = n; pic = withContext(Dispatchers.Default) { at(n) } }
            androidx.compose.runtime.withFrameMillis { } }
        while (true) {
            val t = android.os.SystemClock.uptimeMillis(); i = (i + 1) % size
            val next = withContext(Dispatchers.Default) { at(i) }
            delay((each - (android.os.SystemClock.uptimeMillis() - t)).coerceAtLeast(1)); pic = next
        }
    }
    return pic
}
