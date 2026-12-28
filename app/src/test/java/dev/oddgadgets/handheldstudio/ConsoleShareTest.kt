package dev.oddgadgets.handheldstudio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ConsoleShareTest {
    @Test fun whatADsCameraSaves() {
        assertTrue(DsFiles.folder("100NIN03")); assertTrue(DsFiles.folder("112nin02")); assertFalse(DsFiles.folder("100CANON")); assertFalse(DsFiles.folder("Private"))
        assertTrue(DsFiles.photo("HNI_0001.MPO", false)); assertTrue(DsFiles.photo("HNI_0001.JPG", true)); assertFalse(DsFiles.photo("HNI_0001.JPG", false)); assertTrue(DsFiles.photo("HNI_0002.avi", true)); assertFalse(DsFiles.photo("x.txt", true))
        assertEquals(listOf("HNI_0001.MPO", "HNI_0003.JPG"), DsFiles.alone(listOf("HNI_0001.MPO", "HNI_0001.JPG", "HNI_0003.JPG")) { it })
    }

    @Test fun loginComesBackAndStaysOutOfBackups() {
        val l = ConsoleShare.Login.decode(ConsoleShare.Login("my3ds", "me", "p w\t1").encode())!!
        assertEquals(listOf("my3ds", "me", "p w\t1"), listOf(l.name, l.user, l.password))
        for (s in listOf(null, "", "a", "\nme\nx")) assertNull(ConsoleShare.Login.decode(s))
        val dir = java.nio.file.Files.createTempDirectory("b").toFile(); val out = java.io.ByteArrayOutputStream()
        try { AppBackup.write(dir, mapOf("wifiLogin" to "my3ds\nme\nsecret", "scale" to 4), out) {}
            java.util.zip.ZipInputStream(out.toByteArray().inputStream()).use { z -> while (true) { z.nextEntry ?: break; assertFalse("secret" in z.readBytes().decodeToString()) } }
        } finally { dir.deleteRecursively() }
    }

    @Test fun aFileIsKeptOnceAndItsPartGoes() {
        val dir = java.nio.file.Files.createTempDirectory("ds").toFile()
        fun part(vararg b: Byte) = File(dir, ".wifi").apply { writeBytes(b) }
        try {
            val a = StereoKeep.keep(dir, "HNI_0001.MPO", part(1, 2, 3)); assertEquals("HNI_0001.MPO", a.name)
            assertEquals(a, StereoKeep.keep(dir, "HNI_0001.MPO", part(1, 2, 3))); assertEquals("HNI_0001 (2).MPO", StereoKeep.keep(dir, "HNI_0001.MPO", part(1, 2, 4)).name)
            assertEquals(listOf("HNI_0001 (2).MPO", "HNI_0001.MPO"), dir.list()!!.sorted())
        } finally { dir.deleteRecursively() }
    }
}
