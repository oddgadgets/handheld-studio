package dev.oddgadgets.handheldstudio

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class AppBackupTest {
    @get:Rule val tmp = TemporaryFolder()
    private fun photo(id: Long, v: Int) = Library.Item(id, id, "Test", 128, 112, ByteArray(128 * 112) { ((it + v) % 4).toByte() })
    private fun File.add(i: Library.Item) = File(this, "library").apply { mkdirs() }.let { File(it, "${i.id}.gbcl").writeBytes(Library.encode(i)) }
    private fun File.frame(id: Long, name: String, b: Int) { val d = File(this, "frames").apply { mkdirs() }; File(d, "$id.png").writeBytes(byteArrayOf(b.toByte()))
        val l = File(d, "index.json").takeIf { it.exists() }?.let { KeptFrames.decode(it.readText()) }.orEmpty(); File(d, "index.json").writeText(KeptFrames.encode(l + KeptFrame(id, name, false))) }
    private fun File.put(n: String, t: String) = File(this, n).apply { parentFile!!.mkdirs(); writeText(t) }
    private fun backup(d: File, prefs: Map<String, *>) = ByteArrayOutputStream().also { AppBackup.write(d, prefs, it, 5) }.toByteArray()

    @Test fun everythingComesBackOnAnEmptyPhone() {
        val a = tmp.newFolder("a"); val b = tmp.newFolder("b")
        a.add(photo(1, 0)); a.add(photo(2, 1)); Library.binOf(File(a, "library"), mapOf(2L to 9L)); a.frame(7, "Mine", 3)
        a.put("songs/One.lsdsng", "x"); a.put("stereo/HNI_0001.MPO", "y"); a.put("stereo-depth.txt", "HNI_0001\t4\n"); a.put("fonts/a.ttf", "z"); a.put("lsdj-open.sav", "z"); a.put("camsmall.bin", "s")
        val prefs = mapOf("theme" to 3, "myFrame" to 7L, "wide" to 0.1f, "on" to true, "name" to "Zoë\n1", "unlocked" to setOf("DMG"), "stereoTree" to "content://x")
        val zip = backup(a, prefs)
        assertEquals(AppBackup.About(5, 2, 1, 1, 1), AppBackup.about(zip.inputStream()))
        val (done, p) = AppBackup.restore(zip.inputStream(), File(tmp.root, "room"), b, emptyMap<String, Any>(), true, 100)
        assertEquals(AppBackup.Done(2, 1, 1, 1), done)
        assertEquals(prefs - "stereoTree", p)
        assertArrayEquals(photo(1, 0).pixels, Library.decode(File(b, "library/1.gbcl").readBytes())!!.pixels)
        assertEquals("the bin's time starts again", mapOf(2L to 100L), Library.binOf(File(b, "library")))
        assertEquals("s", File(b, "camsmall.bin").readText()); assertEquals(mapOf("HNI_0001" to 4L), StereoBin.read(File(b, "stereo-depth.txt")))
        assertFalse(File(b, "fonts").exists()); assertFalse(File(b, "lsdj-open.sav").exists()); assertFalse(File(tmp.root, "room").exists())
        assertEquals("a second time adds nothing", AppBackup.Done(0, 0, 0, 0), AppBackup.restore(zip.inputStream(), File(tmp.root, "room"), b, p, true).first)
    }

    @Test fun whatIsHereStays() {
        val a = tmp.newFolder("a"); val b = tmp.newFolder("b")
        a.add(photo(1, 0)); a.add(photo(2, 1)); a.frame(7, "Mine", 3); a.frame(8, "Same", 4); a.put("camsmall.bin", "old")
        // The same picture under another number (the camera read again), another frame under the same number.
        b.add(photo(50, 0)); b.frame(7, "Mine", 9); b.frame(9, "Copy", 4); b.put("camsmall.bin", "new")
        val zip = backup(a, mapOf("myFrame" to 7L, "theme" to 1, "new" to true, "savedPalettes" to "Red\t1,2\nBlue\t3,4"))
        val here = mapOf("myFrame" to 9L, "theme" to 2, "savedPalettes" to "Blue\t9,9", "unlocked" to setOf("GBC"))
        val (done, p) = AppBackup.restore(zip.inputStream(), File(tmp.root, "room"), b, here, false)
        assertEquals(1, done.photos); assertEquals(1, done.frames); assertEquals("new", File(b, "camsmall.bin").readText())
        val l = KeptFrames.decode(File(b, "frames/index.json").readText())
        assertEquals(listOf("Mine", "Copy", "Mine 2"), l.map { it.name }); assertEquals(3, l.map { it.id }.toSet().size)
        assertEquals(9, File(b, "frames/7.png").readBytes()[0].toInt()); assertEquals(3, File(b, "frames/${l[2].id}.png").readBytes()[0].toInt())
        assertEquals(mapOf("new" to true, "savedPalettes" to "Blue\t9,9\nRed\t1,2", "unlocked" to setOf("GBC")), p)
        // With its settings too: the picked frame follows its new number.
        assertEquals(l[2].id, AppBackup.merge(mapOf("myFrame" to 7L), here, true, mapOf(7L to l[2].id))["myFrame"])
    }

    @Test fun aDamagedOneChangesNothing() {
        val a = tmp.newFolder("a"); val b = tmp.newFolder("b"); val room = File(tmp.root, "room")
        val rnd = java.util.Random(1)
        repeat(20) { a.add(Library.Item(it + 1L, 1, "Test", 128, 112, ByteArray(128 * 112) { rnd.nextInt(4).toByte() })) }
        val zip = backup(a, mapOf("theme" to 1))
        // The last one right after the last photo: whole photos, but not all that was written.
        fun entry(name: String): Int { val b = name.toByteArray(); return (0..zip.size - b.size).first { i -> b.indices.all { zip[i + it] == b[it] } } }
        for (n in listOf(0, 40, zip.size / 2, zip.size * 3 / 4, entry("files/library/9.gbcl") - 30, entry("end") - 30)) {
            assertThrows(Exception::class.java) { AppBackup.restore(zip.copyOf(n).inputStream(), room, b, emptyMap<String, Any>(), true) }
            assertEquals("cut at $n", emptyList<String>(), b.walkTopDown().filter { it.isFile }.map { it.name }.toList())
        }
        val evil = ByteArrayOutputStream().also { ZipOutputStream(it).use { z -> for (n in listOf(AppBackup.MARK, "settings.json", "files/../../out.txt")) { z.putNextEntry(ZipEntry(n)); z.write("{}".toByteArray()) } } }.toByteArray()
        assertThrows(AppBackup.Damaged::class.java) { AppBackup.restore(evil.inputStream(), room, b, emptyMap<String, Any>(), true) }
        assertFalse(File(tmp.root, "out.txt").exists())
        assertNull(AppBackup.about("not a zip".byteInputStream()))
    }

    @Test fun starsAndTurnsOfBothAreKept() {
        val back = mapOf<String, Any>("favorites" to setOf("a", "b"), "turns" to setOf("1:1", "2:2")); val here = mapOf("favorites" to setOf("b", "c"), "turns" to setOf("2:3", "-4:1"))
        for (settings in listOf(true, false)) { val m = AppBackup.merge(back, here, settings, emptyMap())
            assertEquals(setOf("a", "b", "c"), m["favorites"]); assertEquals(setOf("1:1", "2:3", "-4:1"), m["turns"]) }
    }
}
