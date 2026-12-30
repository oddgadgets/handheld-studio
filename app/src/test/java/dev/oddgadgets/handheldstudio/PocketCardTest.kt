package dev.oddgadgets.handheldstudio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PocketCardTest {
    @Test fun onlyItsOwnScreenshots() {
        for (p in listOf("Memories/Screenshots/a.png", "memories/screenshots/B.PNG", "Card/Memories/Screenshots/a.png", "Screenshots/a.png")) assertTrue(p, PocketCard.shot(p))
        for (p in listOf("Pictures/Screenshots/a.png", "Memories/Screenshots/a.txt", "Memories/a.png", "Memories/Screenshots/old/a.png", "a.png")) assertFalse(p, PocketCard.shot(p))
    }
    @Test fun aSaveWithAByteBeforeIt() {
        val save = ByteArray(0x20000) { (it * 3).toByte() }
        assertArrayEquals(save, PocketCard.plain(byteArrayOf(9) + save)); assertArrayEquals(save, PocketCard.plain(save))
        // Emulators put a clock behind a save, not a byte before it; and a tiny file isn't one.
        assertEquals(0x8030, PocketCard.plain(ByteArray(0x8030)).size); assertEquals(1, PocketCard.plain(ByteArray(1)).size)
    }
    @Test fun whatMattersFirst() = assertEquals(listOf("Memories", "Saves", "Assets", "Cores", "System"), listOf("Assets", "Cores", "Memories", "Saves", "System").sortedBy(PocketCard::turn))
}
