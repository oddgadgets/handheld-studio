package dev.oddgadgets.handheldstudio

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlin.math.abs

/** Gets each channel by itself while a song plays, when it [wants] to. */
interface PartsEar { val wants: Boolean; fun hear(parts: List<ShortArray>) }

/** The last seconds of each channel, to draw what's heard now: a song is made ahead of the ear. */
class SongScope : PartsEar {
    @Volatile override var wants = false
    /** One channel: its samples, both sides together, from [from] on; [high]: how far it went. */
    private class Line { val ring = ShortArray(SIZE); @Volatile var from = 0; @Volatile var until = -1; @Volatile var high = 0 }
    @Volatile private var lines = emptyList<Line>(); @Volatile private var made = 0
    val channels get() = lines.size
    fun start() { lines = emptyList(); made = 0 }
    override fun hear(parts: List<ShortArray>) { if (lines.size != parts.size) lines = List(parts.size) { Line() }
        for ((l, p) in lines.zip(parts)) { if (l.until != made) l.from = made; var high = l.high
            for (i in 0 until p.size / 2) { val v = (p[2 * i] + p[2 * i + 1]) / 2; l.ring[made + i and SIZE - 1] = v.toShort(); if (abs(v) > high) high = abs(v) }
            l.high = high; l.until = made + p.size / 2 } }
    /** [frames] more of the song are made. */
    fun moved(frames: Int) { made += frames }
    /** What [channel] does around sample [now], into [out] as -1 to 1, begun where the wave goes up, so it stands still; false when that's not here. */
    fun look(channel: Int, now: Int, out: FloatArray): Boolean { val l = lines.getOrNull(channel) ?: return false; val first = now - out.size - LONGEST
        if (first < l.from || now > l.until || first < made - SIZE + CHUNK) return false
        fun at(i: Int) = l.ring[i and SIZE - 1].toInt()
        var sum = 0L; for (i in first until now) sum += at(i); val mid = (sum / (now - first)).toInt()
        var s = first; while (s < first + LONGEST && !(at(s) <= mid && at(s + 1) > mid)) s++
        if (s == first + LONGEST) s = first
        val most = maxOf(l.high, 2500).toFloat(); for (i in out.indices) out[i] = ((at(s + i) - mid) / most).coerceIn(-1f, 1f); return true }
    companion object { private const val SIZE = 1 shl 17; private const val CHUNK = 1 shl 14; /** The lowest note's one turn. */ private const val LONGEST = 1100; const val WIDE = 1200 }
}

/** What each channel does, live; a [muted] one (a bit each) is dotted. [onTap] and [onHold] get the channel. [heard] is the sample the ear is at. [lanes]: how many there will be, until the first sound tells. */
@Composable
internal fun ScopeRow(s: SongScope, lanes: Int, paused: Boolean, modifier: Modifier = Modifier, muted: Int = 0, onTap: ((Int) -> Unit)? = null, onHold: (Int) -> Unit = {}, heard: () -> Int) { var frame by remember { mutableLongStateOf(0L) }
    DisposableEffect(s) { s.wants = true; onDispose { s.wants = false } }
    LaunchedEffect(paused) { do withFrameNanos { frame = it } while (!paused) }
    val ink = MaterialTheme.colorScheme.primary; val quiet = ink.copy(alpha = 0.3f); val cell = LocalScreenGrid.current?.cellPx?.toFloat()
    val look = remember { FloatArray(SongScope.WIDE) }
    Row(modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        repeat(s.channels.takeIf { it > 0 } ?: lanes) { c -> val off = muted shr c and 1 != 0; val name = tr(CHANNELS.getOrElse(c) { "" }) + if (off) ", " + tr("Mute") else ""
            val touch = if (onTap == null) Modifier else Modifier.semantics { contentDescription = name }.combinedClickable(remember { MutableInteractionSource() }, null, onLongClick = { onHold(c) }) { onTap(c) }
            Canvas(Modifier.weight(1f).height(36.dp).then(touch)) { frame
            val u = cell ?: 1.5.dp.toPx(); val n = (size.width / u).toInt(); val rows = (size.height / u).toInt(); val there = !off && s.look(c, heard(), look); var before = -1
            for (x in 0 until n) { if (off && x / 3 % 2 == 1) continue; val y = if (there) ((1 - look[x * (look.size - 1) / n]) / 2 * (rows - 1)).toInt().coerceIn(0, rows - 1) else rows / 2
                // One line without holes: from the row before to this one.
                val a = if (before < 0) y else minOf(y, before); val b = if (before < 0) y else maxOf(y, before); before = y
                drawRect(if (there) ink else quiet, Offset(x * u, a * u), Size(u, (b - a + 1) * u)) } } } }
}

private val CHANNELS = listOf("Pulse 1", "Pulse 2", "Wave", "Noise")
