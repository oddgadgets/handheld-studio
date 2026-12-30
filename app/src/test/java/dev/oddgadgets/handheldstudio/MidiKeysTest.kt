package dev.oddgadgets.handheldstudio

import org.junit.Assert.*
import org.junit.Test

class MidiKeysTest {
    private fun ByteArray.heard(cut: Int): List<String> { val out = ArrayList<String>(); val s = MidiStream({ out += "pedal $it" }) { k, f -> out += "$k $f" }; var i = 0; while (i < size) { val n = minOf(cut, size - i); s.feed(this, i, n); i += n }; return out }
    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

    @Test fun `it reads what a keyboard sends, however it's cut up`() {
        // A clock in the middle of a note, running status, a program change, a long message for somebody else, the pedal.
        val b = bytes(0x90, 60, 0xF8, 100, 64, 80, 0xC0, 5, 0x90, 60, 0, 0xF0, 1, 2, 3, 0xF7, 0x80, 64, 10, 0xE0, 0, 64, 0xB0, 64, 127, 64, 0, 0xFE, 1)
        for (cut in 1..b.size) assertEquals(listOf("60 100", "64 80", "60 0", "64 0", "pedal true", "pedal false"), b.heard(cut)) }

    @Test fun `what was played is in beats`() { val s = 1_000_000_000L; val t = KeysTake(120, 10 * s)
        t.key(60, 90, 10 * s - s / 10); t.key(60, 0, 10 * s + s / 4); t.key(62, 90, 11 * s); t.pedal(true, 11 * s); t.key(62, 0, 11 * s + s / 4); t.pedal(false, 12 * s); t.key(64, 90, 12 * s)
        val l = t.done(13 * s); assertEquals(listOf(60, 62, 64), l.map { it.key }); assertEquals(0.0, l[0].from, 0.001); assertEquals(2.0, l[1].from, 0.001); assertEquals(4.0, l[1].to, 0.001); assertEquals(6.0, l[2].to, 0.001) }

    @Test fun `the count is not in it, and without one it starts with the first key`() { val s = 1_000_000_000L
        val t = KeysTake(120, 10 * s); t.key(60, 90, 8 * s); t.key(60, 0, 9 * s); assertEquals(0, t.done(10 * s).size); assertNull(t.song(10 * s, "x"))
        val u = KeysTake(60, null); u.key(60, 90, 5 * s); u.key(60, 0, 6 * s); u.key(67, 90, 7 * s); val l = u.done(8 * s); assertEquals(listOf(0.0, 2.0), l.map { it.from }); assertEquals("Keys", u.song(8 * s, "Keys")!!.name) }
}
