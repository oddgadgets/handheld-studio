package dev.oddgadgets.handheldstudio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MicTest {
    /** A tap at both ends, a tone in the middle: only the tone is left. */
    @Test fun tapsAreCutOff() {
        val rate = 44100; val all = ShortArray(rate * 10); val n = rate * 2
        for (i in 0 until rate / 10) { all[i] = 30000; all[n - 1 - i / 2] = 30000 }
        for (i in rate / 2 until rate) all[i] = (Math.sin(i * 0.05) * 6000).toInt().toShort()
        val s = AudioIn.tapsOff(all, n, rate)
        assertEquals(n - rate / 5 - rate / 10, s.size); assertTrue(s.max() < 0.2f)
        val m = LsdjKits.make(s, rate, false)!!; assertEquals(0.5, m.steps.size / LsdjKits.RATE.toDouble(), 0.02)
    }
    /** Stopped at once: nothing, and no crash. */
    @Test fun tooShort() { for (n in listOf(0, 100, 9000)) assertNull(LsdjKits.make(AudioIn.tapsOff(ShortArray(44100), n, 44100), 44100, false)) }
}
