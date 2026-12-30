package dev.oddgadgets.handheldstudio

import java.util.concurrent.ConcurrentHashMap
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/** What plays a Mario Paint song's notes: the game's own instruments ([PaintSound]) when its file is here, else ours ([OwnSounds]). */
interface Band {
    /** One of the voices, [PaintSound.RATE] times a second. */
    interface Voice { val left: Int; val right: Int; val silent: Boolean; fun start(instrument: Int, note: Int); fun letGo(); fun next() }
    fun voice(): Voice
    /** Seconds until a note is let go. */
    fun length(instrument: Int, note: Int): Double
}

/**
 * Our own fifteen instruments, for songs without the game file. All of it is worked out here from sines and noise: nothing is taken
 * from the game or any recording. They go by the pictures ([SongIcons]), and stay in tune so a song sounds right on either.
 */
object OwnSounds : Band {
    private const val RATE = PaintSound.RATE
    /** How loud each comes out: its loudest tenth of a second, and never over [PEAK] (three voices still fit). */
    private const val LOUD = 3400.0; private const val PEAK = 11500.0
    private val LONG = doubleArrayOf(0.7, 0.35, 0.4, 1.1, 0.4, 0.3, 0.24, 0.5, 0.34, 0.6, 0.5, 0.8, 0.16, 0.5, 0.7)
    private val made = ConcurrentHashMap<Int, ShortArray>()

    override fun length(instrument: Int, note: Int) = if (cymbal(instrument, note)) 0.8 else LONG[instrument]
    override fun voice(): Band.Voice = object : Band.Voice {
        private var pcm = ShortArray(0); private var at = 0; private var fade = 0; private var going = false
        override var left = 0; private set
        override val right get() = left
        override val silent get() = !going
        override fun start(instrument: Int, note: Int) { pcm = wave(instrument, note); at = 0; fade = 0; going = true }
        override fun letGo() { if (going && fade == 0) fade = FADE }
        override fun next() { if (!going || at >= pcm.size || fade == 1) { going = false; left = 0; return }
            left = if (fade > 0) pcm[at] * --fade / FADE else pcm[at].toInt(); at++ }
    }
    private const val FADE = RATE * 12 / 1000
    /** As in the game, the boat's upper half is a cymbal. */
    private fun cymbal(instrument: Int, note: Int) = instrument == 12 && note >= 7

    /** The whole note, made once. */
    fun wave(instrument: Int, note: Int): ShortArray = made.getOrPut(instrument * 16 + note) { level(make(instrument, note)) }
    private fun level(d: DoubleArray): ShortArray {
        val part = RATE / 10; var loudest = 0.0; var at = 0
        while (at < d.size) { var s = 0.0; for (i in at until minOf(at + part, d.size)) s += d[i] * d[i]; loudest = maxOf(loudest, sqrt(s / part)); at += part / 2 }
        val k = minOf(LOUD / loudest, PEAK / d.maxOf { abs(it) })
        // No click at either end.
        return ShortArray(d.size) { i -> (d[i] * k * minOf(1.0, i / 24.0, (d.size - 1 - i) / 320.0)).toInt().toShort() }
    }

    private fun make(instrument: Int, note: Int): DoubleArray {
        val f = 440 * 2.0.pow((PaintPlayer.STAFF[note - 1] - 69) / 12.0); val n = ((length(instrument, note) + 0.02) * RATE).toInt()
        return when (instrument) {
            // Mario: a plucked wooden bar with a bit of string in it.
            0 -> tones(n, { f }, 9) { h, _, t -> exp(-t * (3.5 + h * 2.2)) / h.toDouble().pow(1.25) * if (h == 4) 2.2 else 1.0 }
            // Mushroom: a soft drum, tuned two octaves down; it drops into its note.
            1 -> { val knock = noise(1, n) { 0.12 }; tones(n, { t -> f / 4 * (1 + 1.6 * exp(-t * 45)) }, 4) { h, _, t -> exp(-t * (6 + 5 * h)) / (h * h) }.also { d -> for (i in d.indices) d[i] += knock[i] * 0.5 * exp(-i / (RATE * 0.006)) } }
            // Yoshi: a hop, up and over the note.
            2 -> tones(n, { t -> f * (1 + 0.18 * sin(PI * (t / 0.16).coerceAtMost(1.0)) * exp(-t * 4) - 0.12 * exp(-t * 60)) }, 7) { h, _, t -> (if (h % 2 == 1) 1.0 else 0.25) / h.toDouble().pow(1.5) * minOf(1.0, t / 0.008) * exp(-t * (3 + h)) }
            // Star: a little bell, an octave up. A bar's own overtones, which aren't whole ones.
            3 -> bars(n, f * 2, doubleArrayOf(1.0, 2.756, 5.404), doubleArrayOf(1.0, 0.35, 0.16), doubleArrayOf(3.2, 6.5, 13.0))
            // Flower: a horn: the high tones come in after the low ones.
            4 -> tones(n, { t -> f * (1 + 0.005 * sin(2 * PI * 5.5 * t) * (t / 0.3).coerceAtMost(1.0) - 0.02 * exp(-t * 50)) }, 24) { h, _, t -> (1 - exp(-t / (0.012 + 0.006 * h))) * exp(-t * 1.2) / h * exp(-h / (3.0 + 7 * minOf(1.0, t / 0.06) * exp(-t * 1.5))) }
            // Game Boy: a quarter pulse, its volume in steps.
            5 -> tones(n, { f }, 60) { h, _, t -> sin(PI * h / 4) / h * (15 - (t * 32).toInt()).coerceAtLeast(0) / 15.0 }
            // Dog: a short bark.
            6 -> { val rough = noise(6, n) { 0.35 }; throat(n, { t -> f / 2 * (0.75 + 0.6 * sin(PI * (t / 0.17).coerceAtMost(1.0))) }, { t -> doubleArrayOf(520 + 500 * sin(PI * (t / 0.17).coerceAtMost(1.0)), 1500.0, 2700.0) }, { t -> minOf(1.0, t / 0.006) * exp(-(t / 0.11).pow(3)) }).let { d -> val top = d.maxOf { abs(it) }; for (i in d.indices) d[i] = d[i] / top + rough[i] * 0.25 * exp(-i / (RATE * 0.035)); d } }
            // Cat: me-ow, held on its note.
            7 -> throat(n, { t -> f * (1 - 0.12 * exp(-t * 30) - 0.13 * ((t - 0.34) / 0.16).coerceIn(0.0, 1.0)) * (1 + 0.006 * sin(2 * PI * 6 * t)) }, { t -> val a = (t / 0.17).coerceIn(0.0, 1.0); val b = ((t - 0.2) / 0.25).coerceIn(0.0, 1.0)
                doubleArrayOf(380 + 620 * a - 520 * b, 2300 - 700 * a - 700 * b, 3100.0) }, { t -> minOf(1.0, t / 0.04) * (1 - ((t - 0.3) / 0.2).coerceIn(0.0, 1.0) * 0.8) })
            // Pig: a grunt with a rattle in it, an octave down.
            8 -> throat(n, { t -> f / 2 * (0.9 + 0.22 * (t / 0.2).coerceAtMost(1.0) - 0.12 * ((t - 0.2) / 0.14).coerceIn(0.0, 1.0)) }, { t -> doubleArrayOf(420 + 500 * (t / 0.2).coerceAtMost(1.0), 1250 + 500 * (t / 0.2).coerceAtMost(1.0), 2500.0) },
                { t -> minOf(1.0, t / 0.015) * (0.6 + 0.4 * sin(2 * PI * 38 * t)) * (1 - ((t - 0.24) / 0.1).coerceIn(0.0, 1.0)) })
            // Swan: a whole orchestra at once: strings in three octaves, a little apart.
            9 -> DoubleArray(n).also { d -> listOf(0.5 to 0.9, 0.5015 to 0.7, 1.0 to 1.0, 1.004 to 0.8, 2.0 to 0.5, 1.993 to 0.4).forEach { (m, v) -> tones(n, { f * m }, 20) { h, _, t -> v * minOf(1.0, t / 0.01) * exp(-t * (3.5 + 0.5 * h)) / h }.forEachIndexed { i, x -> d[i] += x } } }
            // Face: a baby's "ah".
            10 -> throat(n, { t -> f * (1 - 0.06 * exp(-t * 25)) * (1 + 0.012 * sin(2 * PI * 6.5 * t) * (t / 0.15).coerceAtMost(1.0)) }, { doubleArrayOf(950.0, 1500.0, 3400.0) }, { t -> minOf(1.0, t / 0.03) * (1 - ((t - 0.38) / 0.12).coerceIn(0.0, 1.0)) })
            // Plane: an electric guitar, turned up: the note and its fifth through a tube.
            11 -> { val string = { at: Double -> tones(n, { at }, 12) { h, _, t -> sin(PI * h * 0.18) * exp(-t * (1.0 + 0.5 * h)) / h } }; val a = string(f / 2); val b = string(f * 0.75)
                var low = 0.0; DoubleArray(n) { i -> low += (tanh((a[i] + 0.7 * b[i]) * 5) - low) * 0.45; low * exp(-i / RATE.toDouble() * 1.2) } }
            // Boat: a hi-hat, brighter up the staff; its upper half rings.
            12 -> { val ring = cymbal(instrument, note); val hiss = noise(12, n) { 0.25 + 0.05 * note }; val metal = bars(n, 2100.0 + 90 * note, doubleArrayOf(1.0, 1.342, 1.231, 1.655, 1.957, 2.219), DoubleArray(6) { 0.2 }, DoubleArray(6) { if (ring) 5.0 else 40.0 })
                DoubleArray(n) { i -> val t = i / RATE.toDouble(); hiss[i] * exp(-t * if (ring) 5.5 else 38.0) + metal[i] * 0.6 } }
            // Car: an organ with its engine running.
            13 -> tones(n, { t -> f / 2 * (1 + 0.004 * sin(2 * PI * 6.8 * t)) }, 16) { h, _, t -> minOf(1.0, t / 0.012) * when (h) { 1 -> 0.5; 2 -> 1.0; 3 -> 0.35; 4 -> 0.7; 6 -> 0.4; 8 -> 0.35; 12 -> 0.12; 16 -> 0.1; else -> 0.0 } }
            // Heart: a bass, two octaves down.
            else -> tones(n, { t -> f / 4 * (1 + 0.03 * exp(-t * 60)) }, 14) { h, _, t -> minOf(1.0, t / 0.004) * abs(sin(PI * h * 0.23)) / h.toDouble().pow(1.1) * exp(-t * (1.6 + 1.3 * h)) }
        }
    }

    /** Whole overtones on [pitch] (Hz at t), each as strong as [part] (which one, its Hz, t) says; none too high to be heard cleanly. */
    private fun tones(n: Int, pitch: (Double) -> Double, count: Int, part: (Int, Double, Double) -> Double): DoubleArray {
        val out = DoubleArray(n); var turn = 0.0; val was = DoubleArray(count + 1); var hz = pitch(0.0)
        fun strong(h: Int, t: Double) = (h * hz).let { x -> if (x > RATE * 0.44) 0.0 else part(h, x, t) }
        for (h in 1..count) was[h] = strong(h, 0.0)
        var at = 0
        while (at < n) { val m = minOf(BIT, n - at); val t = (at + m) / RATE.toDouble(); val to = pitch(t); val turns = DoubleArray(m) { i -> turn += (hz + (to - hz) * i / m) / RATE; turn }; hz = to
            for (h in 1..count) { val s = strong(h, t); if (s != 0.0 || was[h] != 0.0) for (i in 0 until m) out[at + i] += sin(2 * PI * h * turns[i]) * (was[h] + (s - was[h]) * i / m); was[h] = s }
            at += m }
        return out
    }
    private const val BIT = 32
    /** Overtones that aren't whole: bells and cymbals. */
    private fun bars(n: Int, f: Double, times: DoubleArray, strong: DoubleArray, fade: DoubleArray): DoubleArray = DoubleArray(n) { i -> val t = i / RATE.toDouble()
        times.indices.sumOf { k -> if (f * times[k] > RATE * 0.44) 0.0 else strong[k] * exp(-t * fade[k]) * sin(2 * PI * f * times[k] * t) } }
    /** A voice: a buzz on [pitch] through a mouth that lets three heights through ([mouth], in Hz). */
    private fun throat(n: Int, pitch: (Double) -> Double, mouth: (Double) -> DoubleArray, loud: (Double) -> Double) = tones(n, pitch, 48) { h, x, t -> val m = mouth(t)
        var s = 0.03; for (k in 0..2) { val off = (x - m[k]) / (90 + 45 * k); s += STRONG[k] / (1 + off * off) }
        s * loud(t) / sqrt(h.toDouble()) }
    private val STRONG = doubleArrayOf(1.0, 0.6, 0.25)
    /** Hiss, the same each time; [bright] 0..1 takes the low part out. */
    private fun noise(seed: Int, n: Int, bright: () -> Double): DoubleArray { val r = java.util.Random(seed.toLong()); val k = bright(); var low = 0.0
        return DoubleArray(n) { val x = r.nextDouble() * 2 - 1; low += (x - low) * k; x - low } }
}
