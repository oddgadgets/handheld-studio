package dev.oddgadgets.handheldstudio

import org.junit.Assert.assertEquals
import org.junit.Test

class LapseTest {
    @Test fun keepsTheBeat() {
        assertEquals(6000, lapseNext(1000, 1000, 5000))
        assertEquals(6000, lapseNext(1000, 1090, 5000))
    }
    /** A stall of three pictures: the next one is the next on the beat, not three at once. */
    @Test fun skipsWhatWasMissed() = assertEquals(21000, lapseNext(1000, 16200, 5000))
    @Test fun labels() = assertEquals(listOf("Off", "5 s", "10 s", "30 s", "1 min", "5 min"), LAPSE_EVERY.map(::lapseLabel))
}
