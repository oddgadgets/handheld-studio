package dev.oddgadgets.handheldstudio

import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** The hum is made by the screen, the processor and the sound, as on a first Game Boy (made-up screens and notes). */
class GbHumTest {
    private val rate = 44100

    /**
     * One second of the sound chip with or without the hum, the screen's timing fed line by line as [MiniGb] does:
     * the screen [on], its rows [rows] (shades), the processor [busy], a note on channel 2 or not.
     */
    private fun play(hum: Boolean, on: Boolean = true, rows: ByteArray = ByteArray(160 * 144), busy: Double = 1.0, note: Boolean = false): DoubleArray {
        val a = GbApu(rate); val h = GbHum(rate)
        a.write(0x26, 0x80); a.write(0x24, 0x77); a.write(0x25, 0xFF)
        if (note) { a.write(0x16, 0x80); a.write(0x17, 0xF0); a.write(0x18, 0x00); a.write(0x19, 0x86) }
        if (hum) { a.hum = h; for (y in 0 until 144) h.row(y, rows) }
        for (frame in 0 until 60) for (line in 0 until 154) { a.screenAt(line, 0, on, busy); a.tick(456) }
        val pcm = a.drain()
        // The second half of it (the filters have settled), left side.
        return DoubleArray(pcm.size / 4) { pcm[pcm.size / 2 + it * 2] / 32767.0 }
    }
    private fun rms(x: DoubleArray) = sqrt(x.sumOf { it * it } / x.size)
    private fun minus(a: DoubleArray, b: DoubleArray) = DoubleArray(a.size) { a[it] - b[it] }
    private fun at(x: DoubleArray, hz: Double): Double {
        var re = 0.0; var im = 0.0
        for (i in x.indices) { val p = 2 * PI * hz * i / rate; re += x[i] * cos(p); im += x[i] * sin(p) }
        return sqrt(re * re + im * im) / x.size
    }

    @Test fun buzzesAtTheScreensRates() {
        val x = play(true)
        assertTrue("there at all: ${rms(x)}", rms(x) > 0.002)
        // The frame (59.7 Hz) and the line (9.2 kHz) stand out from their neighbours.
        val frame = 4194304.0 / 70224; val line = 4194304.0 / 456
        assertTrue("frame ${at(x, frame)} vs ${at(x, frame * 1.5)}", at(x, frame) > 3 * at(x, frame * 1.5))
        assertTrue("line ${at(x, line)} vs ${at(x, line * 0.93)}", at(x, line) > 3 * at(x, line * 0.93))
    }

    @Test fun aBlankScreenIsQuiet() {
        val lit = rms(play(true)); val off = rms(play(true, on = false))
        assertTrue("screen off $off vs on $lit", off < lit / 3)
    }

    @Test fun stripesBuzzMore() {
        val stripes = ByteArray(160 * 144) { if (it % 2 == 0) 3 else 0 }
        val plain = rms(play(true)); val busy = rms(play(true, rows = stripes))
        assertTrue("stripes $busy vs plain $plain", busy > plain * 1.3)
    }

    @Test fun followsTheProcessor() {
        // Running for half of each frame, sleeping for the rest (as a power save does) adds a buzz of its own.
        val a = GbApu(rate); val h = GbHum(rate); a.write(0x26, 0x80); a.hum = h
        for (frame in 0 until 60) for (line in 0 until 154) { a.screenAt(line, 0, false, if (line < 77) 1.0 else 0.0); a.tick(456) }
        val pcm = a.drain(); val x = DoubleArray(pcm.size / 4) { pcm[pcm.size / 2 + it * 2] / 32767.0 }
        val still = rms(play(true, on = false))
        assertTrue("sleeping and waking ${rms(x)} vs steady $still", rms(x) > still * 1.5)
    }

    @Test fun swellsWithLoudMusic() {
        // What the hum adds at least doubles while a loud note plays: the DACs and the amplifier carry it.
        val quiet = rms(minus(play(true), play(false)))
        val playing = rms(minus(play(true, note = true), play(false, note = true)))
        assertTrue("with a note $playing vs without $quiet", playing > quiet * 2)
    }

    @Test fun silenceStillHums() = assertTrue(rms(minus(play(true), play(false))) > 100.0 / 32767)
}
