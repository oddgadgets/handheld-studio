package dev.oddgadgets.handheldstudio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SongMidiTest {
    /** What LSDj writes, by hand: [loud] says how loud each channel is from then on. */
    private class Chip(bpm: Int = 120) { val midi = SongMidi(bpm); val loud = IntArray(4); var t = 0.0
        fun run(seconds: Double) { val n = Math.round(seconds / 0.005).toInt(); repeat(n) { t += 0.005; midi.look(t) { loud[it] } } }
        fun hz(c: Int, reg: Int, f: Double, go: Boolean) { val x = 2048 - Math.round((if (c == 2) 65536 else 131072) / f).toInt(); midi.write(t, reg, x and 255); midi.write(t, reg + 1, (x shr 8) or (if (go) 0x80 else 0)) }
        fun pulse(f: Double, v: Int = 10) { hz(0, 0x13, f, true); loud[0] = v } }

    @Test fun notesAndTheirEnds() { val c = Chip(); c.run(0.04); c.pulse(440.0); c.run(0.5); c.pulse(523.25); c.run(0.25); c.loud[0] = 0; c.run(0.25); c.pulse(523.25, 0); c.run(0.3)
        val n = c.midi.notes; assertEquals(listOf(69, 72, 72), n.map { it.key }); assertEquals(0.54, n[0].end, 0.001); assertEquals(0.79, n[1].end, 0.011); assertEquals("never heard", 0, n[2].peak) }
    /** Vibrato and slides bend the note, a chord is new notes, and a pitch set right after the trigger is the note's own. */
    @Test fun bendsAndLeaps() { val c = Chip(); c.pulse(440.0); c.run(0.1); c.hz(0, 0x13, 444.0, false); c.run(0.005); c.hz(0, 0x13, 440.0, false); c.run(0.02); val n = c.midi.notes.single(); assertEquals(2, n.bends.size); assertEquals(0.17, n.bends[0].second, 0.02); assertEquals(0.0, n.bends[1].second, 0.02)
        c.hz(0, 0x13, 554.4, false); c.run(0.02); c.hz(0, 0x13, 659.3, false); c.run(0.02); assertEquals(listOf(69, 73, 76), c.midi.notes.map { it.key }); assertTrue(c.midi.notes.all { it.peak == 10 })
        val f = Chip(); f.pulse(440.0); f.t += 0.002; f.hz(0, 0x13, 880.0, false); f.run(0.3); assertEquals(81, f.midi.notes.single().key)
        val s = Chip(); s.pulse(1760.0); s.run(0.1); var hz = 1760.0; repeat(12) { hz *= 0.9; s.hz(0, 0x13, hz, false); s.t += 0.0028; s.midi.look(s.t) { s.loud[it] } }; assertEquals("one note to slide from, one that slides", 2, s.midi.notes.size); assertEquals("the second step, 3 ms in, is still where it starts", 10, s.midi.notes[1].bends.size) }
    /** The wave channel is set going again all the time, and its length written with each bend; quick refills alone are a sample. */
    @Test fun wavesAndSamples() { val c = Chip(); c.loud[2] = 15
        c.run(0.1); c.midi.write(c.t, 0x1C, 0x20); c.hz(2, 0x1D, 110.0, false); c.midi.write(c.t, 0x1B, 0)
        repeat(10) { c.run(0.02); c.midi.write(c.t, 0x30, 1); c.midi.write(c.t, 0x1D, 0xE0); c.midi.write(c.t, 0x1E, 0x87); c.hz(2, 0x1D, 110.0 + it / 10.0, false); c.midi.write(c.t, 0x1B, 0) }; assertEquals(listOf(45), c.midi.notes.map { it.key })
        c.midi.write(c.t, 0x1C, 0x20); val hit = c.t; c.hz(2, 0x1D, 358.0, false); repeat(40) { c.t += 0.0028; c.midi.write(c.t, 0x30, 1); c.midi.look(c.t) { 15 } }; c.run(0.1)
        assertEquals(listOf(2, SongMidi.KIT), c.midi.notes.map { it.track }); assertEquals(hit, c.midi.notes[0].end, 0.0001); val k = c.midi.notes[1]; assertEquals(hit, k.start, 0.0001); assertEquals(hit + 0.112, k.end, 0.02) }
    /** Higher noise, higher key, never off the keyboard; set going twice is one note. */
    @Test fun noise() { val keys = listOf(0xD7, 0x57, 0x31, 0x00).map { v -> val c = Chip(); c.loud[3] = 9; c.midi.write(0.0, 0x22, v); c.midi.write(0.0, 0x23, 0x80); c.midi.write(0.0001, 0x23, 0x80); c.run(0.1); assertEquals(1, c.midi.notes.size); c.midi.notes[0].key }; assertEquals(keys.sorted().distinct(), keys); assertTrue(keys.all { it in 1..126 }) }

    /** Read back: a tempo, a track for each channel that plays, notes on the beat, all ended and in order. */
    @Test fun theFile() { val c = Chip(); c.run(0.04); for (f in listOf(440.0, 493.9, 523.25, 587.3)) { c.pulse(f, 15); c.loud[3] = 5; c.midi.write(c.t, 0x23, 0x80); c.run(0.5) }
        val b = c.midi.file(1.6, "TEST")!!; val d = java.io.DataInputStream(b.inputStream()); fun id(): String { val x = ByteArray(4); d.readFully(x); return String(x) }
        assertEquals("MThd", id()); assertEquals(6, d.readInt()); assertEquals(1, d.readShort().toInt()); assertEquals(3, d.readShort().toInt()); assertEquals(480, d.readShort().toInt())
        val tracks = List(3) { assertEquals("MTrk", id()); ByteArray(d.readInt()).also { d.readFully(it) } }; assertEquals(0, d.available()); assertTrue("120 a minute", tracks[0].toList().windowed(6).any { it == listOf<Byte>(-1, 0x51, 3, 7, 0xA1.toByte(), 0x20) })
        val seen = read(tracks[1]); assertEquals(listOf(0 to 69, 480 to 71, 960 to 72, 1440 to 74), seen.filter { it.second in 0x90..0x9F }.map { it.first to it.third }); assertEquals("each ends, the last at the cut", listOf(480 to 69, 960 to 71, 1440 to 72, 1498 to 74), seen.filter { it.second in 0x80..0x8F }.map { it.first to it.third })
        assertNull(SongMidi(120).file(5.0, "x")) }
    /** Time, status and first value of each channel event; checks the lengths on the way. */
    private fun read(t: ByteArray): List<Triple<Int, Int, Int>> { var p = 0; var at = 0; val l = ArrayList<Triple<Int, Int, Int>>(); fun u(): Int = t[p++].toInt() and 255
        fun v(): Int { var n = 0; while (true) { val x = u(); n = (n shl 7) or (x and 127); if (x < 128) return n } }
        while (p < t.size) { at += v(); val s = u(); if (s == 0xFF) { val k = u(); val n = v(); p += n; if (k == 0x2F) assertEquals(t.size, p) } else { l += Triple(at, s, u()); u() } }; return l }
    @Test fun tempo() { val s = ByteArray(LsdjSave.SONG); s[0x3FB4] = 180.toByte(); assertEquals(180, SongMidi.tempo(s)); s[0x3FB4] = 5; assertEquals(261, SongMidi.tempo(s))
        val b = LsdjRescue.blank(9); assertEquals(128, SongMidi.tempo(b)); b[0x1291] = 3; b[0x2080 + 48] = 7; b[0x4000 + 112] = 0x10; b[0x4FF0 + 112] = 0x86.toByte(); assertEquals("the first step's own", 134, SongMidi.tempo(b)) }
}
