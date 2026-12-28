package dev.oddgadgets.handheldstudio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.File

class StorageTest {
    @Test fun sharedFilesNeverReplaceEachOther() {
        val taken = HashSet<String>()
        assertEquals(listOf("a.png", "a (2).png", "A (3).png", "b.png", "none", "none (2)"), listOf("a.png", "a.png", "A.png", "b.png", "none", "none").map { Storage.free(it, taken) })
    }

    @Test fun aFileIsWrittenWholeOrNotAtAll() {
        val dir = File.createTempFile("safe", "").apply { delete(); mkdirs() }
        try {
            val f = File(dir, "photo.gbcl"); f.writeSafely(byteArrayOf(1, 2)); f.writeSafely(byteArrayOf(3))
            assertArrayEquals(byteArrayOf(3), f.readBytes())
            // A name that can't be written leaves nothing behind, and nothing else changed.
            assertThrows(Exception::class.java) { File(dir, "not/there").writeSafely(byteArrayOf(4)) }
            assertEquals(listOf("photo.gbcl"), dir.list()!!.toList()); assertFalse(File(dir, "photo.gbcl.tmp").exists())
        } finally { dir.deleteRecursively() }
    }
}
