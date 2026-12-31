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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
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

/**
 * Turns channels off and on while they're heard: a song in the player and LSDj, right before the speaker, so it's heard at once however far ahead the
 * song is made. Faded in and out within 4 ms, so it doesn't click.
 */
class ChannelMute(rate: Int = GbRecorder.RATE) {
    /** A bit each, the first channel the lowest. */
    var muted by mutableIntStateOf(0); private set
    @Volatile private var want = 0; private val shut = FloatArray(4); private val step = 1 / (rate * 0.004f)
    /** Whether it needs the channels by themselves now. */
    val on get() = want != 0 || shut.any { it > 0 }
    fun set(channels: Int) { muted = channels; want = channels }
    fun tap(channel: Int) = set(muted xor (1 shl channel))
    /** Only [channel] of [all]; again: all of them. */
    fun solo(channel: Int, all: Int) { val rest = (1 shl all) - 1 and (1 shl channel).inv(); set(if (muted == rest) 0 else rest) }
    /** Takes them out of [pcm] and [parts], which add up to it, from frame [from] to [until]. */
    fun run(pcm: ShortArray, parts: List<ShortArray>, from: Int = 0, until: Int = pcm.size / 2) { if (!on) return; val w = want
        for ((c, p) in parts.withIndex()) { val to = if (w shr c and 1 != 0) 1f else 0f; var s = shut[c]; if (s == 0f && to == 0f) continue
            for (i in from until until) { if (s < to) s = minOf(to, s + step) else if (s > to) s = maxOf(to, s - step)
                for (k in 2 * i..2 * i + 1) { val less = (p[k] * s).toInt(); p[k] = (p[k] - less).toShort(); pcm[k] = (pcm[k] - less).coerceIn(-32768, 32767).toShort() } }
            shut[c] = s } }
}

/** What each channel does, live; one that's off ([mute]) is dotted: tapping a wave turns it off or on, holding it leaves only that one. [names]: what they're called. [heard] is the sample the ear is at. [lanes]: how many there will be, until the first sound tells. */
@Composable
internal fun ScopeRow(s: SongScope, lanes: Int, paused: Boolean, mute: ChannelMute, modifier: Modifier = Modifier, names: List<String> = CHANNELS, heard: () -> Int) { var frame by remember { mutableLongStateOf(0L) }
    DisposableEffect(s) { s.wants = true; onDispose { s.wants = false } }
    LaunchedEffect(paused) { do withFrameNanos { frame = it } while (!paused) }
    val ink = MaterialTheme.colorScheme.primary; val quiet = ink.copy(alpha = 0.3f); val cell = LocalScreenGrid.current?.cellPx?.toFloat()
    val look = remember { FloatArray(SongScope.WIDE) }; val haptic = LocalHapticFeedback.current; val count = s.channels.takeIf { it > 0 } ?: lanes
    Row(modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        repeat(count) { c -> val off = mute.muted shr c and 1 != 0; val name = names.getOrElse(c) { "" }.let { if (names === CHANNELS) tr(it) else it } + if (off) ", " + tr("Mute") else ""
            val touch = Modifier.semantics { contentDescription = name }.combinedClickable(remember { MutableInteractionSource() }, null, onLongClick = { haptic.performHapticFeedback(HapticFeedbackType.LongPress); mute.solo(c, count) }) { mute.tap(c) }
            Canvas(Modifier.weight(1f).height(36.dp).then(touch)) { frame
            val u = cell ?: 1.5.dp.toPx(); val n = (size.width / u).toInt(); val rows = (size.height / u).toInt(); val there = !off && s.look(c, heard(), look); var before = -1
            for (x in 0 until n) { if (off && x / 3 % 2 == 1) continue; val y = if (there) ((1 - look[x * (look.size - 1) / n]) / 2 * (rows - 1)).toInt().coerceIn(0, rows - 1) else rows / 2
                // One line without holes: from the row before to this one.
                val a = if (before < 0) y else minOf(y, before); val b = if (before < 0) y else maxOf(y, before); before = y
                drawRect(if (there) ink else quiet, Offset(x * u, a * u), Size(u, (b - a + 1) * u)) } } } }
}

/** What the channels are called. */
internal val CHANNELS = listOf("Pulse 1", "Pulse 2", "Wave", "Noise")
