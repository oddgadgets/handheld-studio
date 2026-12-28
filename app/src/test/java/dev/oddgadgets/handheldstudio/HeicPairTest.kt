package dev.oddgadgets.handheldstudio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Made-up pictures, written as spatial photos by Apple's own ImageIO (spatial2: the two eyes; spatial3: an ordinary picture first). */
class HeicPairTest {
    private fun file(n: String) = javaClass.getResourceAsStream("/$n.heic")!!.readBytes()
    @Test fun findsTheEyes() { assertEquals(0 to 1, HeicPair.indexes(file("spatial2"))); assertEquals(1 to 2, HeicPair.indexes(file("spatial3"))) }
    @Test fun onlyTheHeadIsNeeded() = assertEquals(1 to 2, HeicPair.indexes(file("spatial3").copyOf(1500)))
    @Test fun otherFilesAreNot() {
        assertNull(HeicPair.indexes(file("plain"))); assertNull(HeicPair.indexes(ByteArray(0))); assertNull(HeicPair.indexes(ByteArray(5000)))
        val r = java.util.Random(2); val b = file("spatial2"); repeat(300) { val c = b.copyOf(); repeat(8) { c[r.nextInt(1000)] = r.nextInt(256).toByte() }; HeicPair.indexes(c) }
    }
}
