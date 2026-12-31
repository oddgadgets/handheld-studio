package dev.oddgadgets.handheldstudio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class LsdjLoopTest {
    /** [count] pitches, made up from [seed]. */
    private fun notes(seed: Long, count: Int): List<Int> { val r = java.util.Random(seed); return List(count) { 1000 + r.nextInt(40) * 20 } }
    /** Each half second the next of [tune] on the first channel, and every [beat] s the next of [drums]: what's found, and when. */
    private fun play(tune: List<Int>, drums: List<Int> = emptyList(), beat: Double = 0.5): Triple<Double, Double, Double>? { val f = LoopFinder(); var d = 0
        for ((n, p) in tune.withIndex()) { val t = n * 0.5
            while (drums.isNotEmpty() && d * beat <= t) { f.write(d * beat, 0x22, drums[d % drums.size]); f.write(d * beat, 0x23, 0x80); d++ }
            f.write(t, 0x13, p and 255); f.write(t, 0x14, 0x80 or (p shr 8)); f.turn(t + 0.4)?.let { return Triple(it.first, it.second, t) } }
        return null }
    private fun <T> List<T>.times(n: Int) = List(n) { this }.flatten()

    @Test fun findsWhereASongStartsOver() {
        // 3 s of intro, then a 15 s loop played over and over.
        val l = play(notes(1, 6) + notes(2, 30).times(6)); assertNotNull(l); assertEquals(3.0, l!!.first, 0.3); assertEquals(15.0, l.second, 0.01); assertEquals(true, l.third < 52)
    }

    @Test fun aPartThatRepeatsIsNoLoop() {
        // Four times the same 4 s with the same loudness, then something else: together that's a turn.
        val part = notes(4, 8).times(4) + notes(5, 24); val l = play(part.times(5))!!; assertEquals(0.0, l.first, 0.01); assertEquals(28.0, l.second, 0.01)
        // The melody goes on alike but the drums don't.
        val d = List(16) { 0x20 + it }; val m = play(notes(6, 8).times(40), d.take(8).times(3) + d); assertEquals(20.0, m!!.second, 0.01)
    }

    @Test fun aChannelCanGoRoundInItsOwnTime() {
        // Drums of 2.1 s under a tune of 16 s.
        val l = play(notes(7, 32).times(6), List(7) { 0x30 + it }, 0.3)!!; assertEquals(16.0, l.second, 0.01)
    }

    @Test fun aToneThatNeverEndsIsOver() { val f = LoopFinder(); f.write(0.0, 0x13, 0); f.write(0.0, 0x14, 0x86); f.write(5.0, 0x14, 0x86)
        assertNull(f.turn(20.0)); assertEquals(5.0 to 10.0, f.turn(40.0))
    }

    @Test fun aSongThatNeverRepeatsHasNoLoop() { assertNull(play(notes(3, 600))) }
}
