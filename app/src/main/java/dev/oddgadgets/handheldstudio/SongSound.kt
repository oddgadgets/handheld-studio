package dev.oddgadgets.handheldstudio

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/** What a channel of the Game Boy's chip is played on. */
enum class Patch(val label: String) {
    CHIP("Game Boy"), PIANO("Piano"), BOX("Music box"), FLUTE("Flute"), STRINGS("Strings"), ORGAN("Organ"), GUITAR("Guitar"), BASS("Bass"), DRUMS("Drums"), OFF("Off");
    companion object { val TUNED = entries - DRUMS; val NOISE = listOf(CHIP, DRUMS, OFF) }
}

/** How songs sound: how much of the sharp edge is taken off ([soft], 0 to 2), and what each channel is played on. */
data class SongSound(val soft: Int = 0, val parts: List<Patch> = List(4) { Patch.CHIP }) {
    val swaps get() = parts.any { it != Patch.CHIP }
    val plain get() = soft == 0 && !swaps
    fun with(channel: Int, p: Patch) = copy(parts = parts.mapIndexed { i, x -> if (i == channel) p else x })
    fun text() = "$soft," + parts.joinToString(",") { it.name }
    companion object {
        fun of(s: String?): SongSound { val p = s?.split(',') ?: return SongSound(); val l = p.drop(1).mapNotNull { n -> Patch.entries.firstOrNull { it.name == n } }
            return if (l.size == 4) SongSound((p[0].toIntOrNull() ?: 0).coerceIn(0, 2), l) else SongSound() }
    }
}

/** Takes the high end off stereo sound at 44100: a soft slope. It can change while it runs. */
class Soften {
    private var now = 0; private var b0 = 0.0; private var b1 = 0.0; private var a1 = 0.0; private var a2 = 0.0; private val z = DoubleArray(4)
    fun run(pcm: ShortArray, soft: Int): ShortArray {
        if (soft != now) { now = soft; if (soft > 0) { val w = 2 * PI * (if (soft == 1) 5200.0 else 2400.0) / 44100; val al = sin(w) / (2 * 0.6); val a0 = 1 + al
            b1 = (1 - cos(w)) / a0; b0 = b1 / 2; a1 = -2 * cos(w) / a0; a2 = (1 - al) / a0 } else z.fill(0.0) }
        if (soft == 0) return pcm
        val out = ShortArray(pcm.size)
        for (i in pcm.indices) { val x = pcm[i].toDouble(); val c = i and 1
            val y = b0 * x + z[2 * c]; z[2 * c] = b1 * x - a1 * y + z[2 * c + 1]; z[2 * c + 1] = b0 * x - a2 * y
            out[i] = y.roundToInt().coerceIn(-32768, 32767).toShort() }
        return out
    }
}

/** [p] with its edge off, heard or in a file. */
class SoftTune(private val p: TunePlayer, private val sound: () -> SongSound) : TunePlayer by p {
    override fun stream(cancel: () -> Boolean, hum: () -> Boolean, parts: PartsEar?, onChunk: (ShortArray, Double) -> Unit) { val s = Soften(); p.stream(cancel, hum, parts) { pcm, t -> onChunk(s.run(pcm, sound().soft), t) } }
    override fun record(maxSeconds: Int, onePass: Boolean, hum: Boolean, progress: (Float) -> Unit, cancel: () -> Boolean, apart: ((List<ShortArray>) -> Unit)?, mix: (ShortArray) -> Unit): TunePlayer.Length {
        val all = Soften(); val each = List(p.channels.size) { Soften() }; val soft = sound().soft
        return p.record(maxSeconds, onePass, hum, progress, cancel, apart?.let { a -> { l -> a(l.mapIndexed { i, x -> each[i].run(x, soft) }) } }) { mix(all.run(it, soft)) } }
}

/**
 * Plays the notes the chip gets ([SongMidi] hears them) on instruments of our own, in place of the channels they're on. Everything is worked out here from
 * sines and hiss. A slide or a chord's next tone goes on with the same note, a new one starts again; how loud follows the song.
 */
class ChipBand(private val sound: () -> SongSound, lsdj: Boolean) : ChipEar {
    private val ear = SongMidi(120, lsdj)
    /** Whether there's anything to do for it now. */
    val wants get() = sound().swaps
    private var pan = 0xFF; private var last = -1.0; private var rest = 0.0
    private val lines = List(4) { Line(it) }
    /** Whether the wave channel plays a sample: those stay as they are. */
    private val kit = Queue()

    private class Queue { var a = FloatArray(1 shl 14); var n = 0
        fun add(v: Float) { if (n == a.size) a = a.copyOf(n * 2); a[n++] = v }
        fun drop(k: Int) { a.copyInto(a, 0, k, n); n -= k } }

    /** One channel's player: the note that sounds, and the one before, going out. */
    private inner class Line(val channel: Int) { val left = Queue(); val right = Queue(); var note: SongMidi.Note? = null; var now: Voice? = null; var old: Voice? = null
        fun hear(patch: Patch) {
            val n = ear.now(if (channel == 3) SongMidi.NOI else channel)
            if (n !== note) { val slid = n != null && n.slid && note != null; note = n
                if (n == null) now?.off = true
                else if (!slid || now == null || now!!.patch != patch) { old = now?.also { it.off = true; it.quick = true }; now = if (patch == Patch.CHIP || patch == Patch.OFF) null else Voice(patch, n.pitch) } }
            if (now?.patch != null && now!!.patch != patch) { old = now?.also { it.off = true; it.quick = true }; now = if (n == null || patch == Patch.CHIP || patch == Patch.OFF) null else Voice(patch, n.pitch) }
            n?.let { now?.follow(it.pitch, it.level) } }
        fun play(count: Int) { val l = if (pan shr channel + 4 and 1 != 0) 1f else 0f; val r = if (pan shr channel and 1 != 0) 1f else 0f
            for (i in 0 until count) { var s = 0.0; now?.let { s += it.next() }; old?.let { s += it.next(); if (it.done) old = null }; left.add((s * l).toFloat()); right.add((s * r).toFloat()) }
            if (now?.done == true) now = null }
    }

    override fun write(t: Double, reg: Int, v: Int) { if (reg == 0x25) pan = v; ear.write(t, reg, v) }
    override fun look(t: Double, level: (Int) -> Int) { ear.look(t, level)
        // It was off for a while, or this is the first time.
        if (last < 0 || t - last > 0.02) last = t - 0.005
        val want = (t - last) * RATE + rest; val n = want.toInt(); rest = want - n; last = t
        val s = sound(); val sample = if (ear.now(SongMidi.KIT) != null) 1f else 0f
        for (l in lines) { l.hear(s.parts[l.channel]); l.play(n) }; repeat(n) { kit.add(sample) } }

    /** The chip's sound with the picked channels taken out ([parts]: each by itself, changed too) and ours in. */
    fun mix(pcm: ShortArray, parts: List<ShortArray>): ShortArray { val s = sound(); val frames = pcm.size / 2; val sum = FloatArray(pcm.size) { pcm[it].toFloat() }
        while (kit.n < frames) { for (l in lines) l.play(1); kit.add(if (kit.n > 0) kit.a[kit.n - 1] else 0f) }
        for (l in lines) { if (s.parts[l.channel] != Patch.CHIP) { val p = parts[l.channel]
                for (i in 0 until frames) { val keep = if (l.channel == 2) kit.a[i] else 0f; val on = 1 - keep
                    val a = l.left.a[i] * on + p[2 * i] * keep; val b = l.right.a[i] * on + p[2 * i + 1] * keep
                    sum[2 * i] += a - p[2 * i]; sum[2 * i + 1] += b - p[2 * i + 1]; p[2 * i] = short(a); p[2 * i + 1] = short(b) } }
            l.left.drop(frames); l.right.drop(frames) }
        kit.drop(frames)
        return ShortArray(pcm.size) { short(sum[it]) } }
    private fun short(v: Float) = v.roundToInt().coerceIn(-32768, 32767).toShort()

    /** One note. */
    internal class Voice(val patch: Patch, pitch: Double) { private val o = OF.getValue(patch); private val turn = DoubleArray(o.at.size); private val loud = DoubleArray(o.at.size) { o.loud[it] }
        private var hz = freq(pitch); private var aim = hz; private var level = 0.0; private var want = 0.0; private var gain = 0.0; private var out = 1.0; private var t = 0; private var peak = 0; private val key = pitch
        var off = false; var quick = false; var done = false; private set
        private val hiss = java.util.Random(7); private var low = 0.0; private val fall = DoubleArray(o.at.size) { exp(-o.fall[it] * (0.6 + hz / 500) / RATE) }
        fun follow(p: Double, l: Int) { aim = freq(p); if (o.holds) want = l / 15.0 else if (t < RATE / 50) { peak = maxOf(peak, l); want = peak / 15.0 } }
        fun next(): Double { if (done) return 0.0
            hz += (aim - hz) * 0.02; level += (want - level) * 0.01; t++
            gain = minOf(1.0, gain + 1.0 / (o.rise * RATE)); if (off) { out *= if (quick) 0.985 else o.end; if (out < 0.001) done = true }
            if (patch == Patch.DRUMS) return drum() * level * out * LOUD
            var s = 0.0; val wave = if (o.holds && t > RATE / 4) 1 + 0.004 * SINE[(t * 5.5 / RATE * SIZE).toInt() and SIZE - 1] else 1.0
            for (k in turn.indices) { val f = hz * o.at[k] * wave; if (f > 12000) break; turn[k] += f / RATE; if (turn[k] >= 1) turn[k] -= 1.0
                s += SINE[(turn[k] * SIZE).toInt() and SIZE - 1] * loud[k]; if (!o.holds) loud[k] *= fall[k] }
            return s * level * gain * out * LOUD * o.all }
        /** High noise is a hi-hat, the middle a snare, low a drum. */
        private fun drum(): Double { val s = t / RATE.toDouble(); val x = hiss.nextDouble() * 2 - 1; low += (x - low) * 0.3
            return when { key >= 103 -> (x - low) * exp(-s * 45); key >= 80 -> (x * 0.7 * exp(-s * 18) + sin(2 * PI * 190 * s) * exp(-s * 28)); else -> { turn[0] += (48 + 110 * exp(-s * 32)) / RATE; sin(2 * PI * turn[0]) * 1.6 * exp(-s * 9) + low * 0.4 * exp(-s * 40) } } }
    }
    /** An instrument: its tones ([at] times the note, how [loud], how fast each goes), how long it takes to come in, whether it [holds], and how it ends. */
    private class Tones(val at: DoubleArray, loud: DoubleArray, val fall: DoubleArray, val rise: Double, val holds: Boolean, end: Double) { val loud = loud; val all = 1 / kotlin.math.sqrt(loud.sumOf { it * it }); val end = exp(-1 / (end * RATE)) }

    companion object {
        private const val RATE = GbRecorder.RATE; private const val SIZE = 4096; private const val LOUD = 6200.0
        private val SINE = DoubleArray(SIZE) { sin(2 * PI * it / SIZE) }
        private fun freq(key: Double) = 440 * 2.0.pow((key - 69) / 12)
        private fun whole(n: Int, rise: Double, holds: Boolean, end: Double, fall: (Int) -> Double = { 0.0 }, loud: (Int) -> Double) = Tones(DoubleArray(n) { it + 1.0 }, DoubleArray(n) { loud(it + 1) }, DoubleArray(n) { fall(it + 1) }, rise, holds, end)
        private val OF = mapOf(
            Patch.PIANO to whole(9, 0.003, false, 0.08, { 0.9 + 0.7 * it }) { 1 / it.toDouble().pow(1.4) },
            Patch.BOX to Tones(doubleArrayOf(1.0, 4.0, 9.0), doubleArrayOf(1.0, 0.28, 0.1), doubleArrayOf(2.0, 5.0, 11.0), 0.002, false, 0.25),
            Patch.FLUTE to whole(4, 0.035, true, 0.04) { doubleArrayOf(1.0, 0.22, 0.1, 0.03)[it - 1] },
            // Two of each, a little apart.
            Patch.STRINGS to Tones(DoubleArray(16) { (it / 2 + 1) * (if (it % 2 == 0) 0.9985 else 1.0018) }, DoubleArray(16) { 1.0 / (it / 2 + 1) }, DoubleArray(16), 0.06, true, 0.09),
            Patch.ORGAN to Tones(doubleArrayOf(1.0, 2.0, 3.0, 4.0, 6.0, 8.0), doubleArrayOf(1.0, 0.75, 0.35, 0.4, 0.18, 0.15), DoubleArray(6), 0.008, true, 0.02),
            Patch.GUITAR to whole(10, 0.002, false, 0.06, { 1.4 + 1.1 * it }) { abs(sin(PI * it * 0.21)) / it },
            Patch.BASS to whole(6, 0.004, false, 0.04, { 0.7 + 0.9 * it }) { 1 / it.toDouble().pow(1.7) },
            Patch.DRUMS to Tones(doubleArrayOf(1.0), doubleArrayOf(1.0), doubleArrayOf(0.0), 0.001, false, 0.03))
    }
}

/** The player's Sound window: whose instruments a Mario Paint song has, how sharp songs sound, and what the Game Boy's channels play on. All of it is heard at once. */
@Composable
internal fun SoundWindow(vm: CamViewModel, onClose: () -> Unit) { val s = vm.songSound; val f = vm.playingTune
    AppDialog(onDismissRequest = { vm.sfx(Sfx.CLOSE); onClose() }, title = { Text("Sound") },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (f is PaintSong && vm.paintSound != null) { Text("Instruments", style = MaterialTheme.typography.titleSmall)
                ChipRow { listOf(false to MarioPaint.NAME, true to APP_NAME).forEach { (own, l) -> PxChip((vm.heardBand(f) === OwnSounds) == own, { vm.hearOn(own) }, { Text(l) }) } } }
            Text("Tone", style = MaterialTheme.typography.titleSmall)
            ChipRow { listOf("As it is", "Softer", "Softest").forEachIndexed { i, l -> PxChip(s.soft == i, { vm.sound(s.copy(soft = i)) }, { Text(l) }) } }
            if (f !is PaintSong) listOf("Pulse 1", "Pulse 2", "Wave", "Noise").forEachIndexed { c, name -> Text(name, style = MaterialTheme.typography.titleSmall)
                ChipRow { (if (c == 3) Patch.NOISE else Patch.TUNED).forEach { p -> PxChip(s.parts[c] == p, { vm.sound(s.with(c, p)) }, { Text(p.label) }) } } }
        } },
        confirmButton = { AppTextButton(shape = btnShape(), onClick = { vm.sfx(Sfx.CLOSE); onClose() }) { Text("Close") } },
        dismissButton = { if (!s.plain) AppTextButton(shape = btnShape(), onClick = { vm.sound(SongSound()) }) { Text("Reset") } })
}
