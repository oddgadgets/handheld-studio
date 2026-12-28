package dev.oddgadgets.handheldstudio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.URLDecoder

class ReportTest {
    private val root = generateSequence(File(".").absoluteFile) { it.parentFile }.first { File(it, "LICENSE").exists() }
    private fun parts(link: String) = link.substringAfter('?').split('&').associate { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), "UTF-8") }

    @Test fun nothingPrivateGoesAlong() {
        assertEquals("smb://… timed out at x.x.x.x", Report.clean("smb://someone:secret@10.1.2.3/DCIM timed out at 10.1.2.3"))
        assertEquals("open content://… failed", Report.clean("open content://media/external/images/Holiday%20Anna.jpg failed"))
        assertEquals("/storage/… (No such file)", Report.clean("/storage/emulated/0/Download/letter.sav (No such file)"))
        assertEquals("from …@… to xx:xx", Report.clean("from a.b@example.org to 00:11:22:AA:bb:CC"))
        val plain = "Read 131072 bytes in 1843 ms (fast reads true), CRC32 1A2B3C4D"; assertEquals(plain, Report.clean(plain))
    }
    @Test fun onlyOurOwnLinesAndErrors() { val l = listOf("12-28 16:00:01.123 I/GBCamUsb( 123): Read 131072 bytes", "12-28 16:00:01.200 W/Handheld Studio(  123): 3DS over Wi-Fi", "12-28 16:00:01.300 I/HWUI    (  123): Davey!", "12-28 16:00:01.400 E/AndroidRuntime(  123): FATAL", "--------- beginning of main", "")
        assertEquals(listOf(l[0], l[1], l[3]), l.filter(Report::ours)) }
    @Test fun fillsInGitHubsForm() {
        val p = parts(Report.link(true, "  It stops & closes\nwhen I press 100% ", "App 1", listOf("a", "b")))
        assertEquals(mapOf("template" to "problem.yml", "title" to "It stops & closes", "words" to "It stops & closes\nwhen I press 100%", "details" to "App 1\na\nb"), p)
        assertFalse("details" in parts(Report.link(false, "More frames", "App 1", emptyList())))
        // The form has the fields the link fills in, and each kind its label.
        for ((f, ids, label) in listOf(Triple("problem.yml", listOf("words", "details"), "bug"), Triple("idea.yml", listOf("words"), "enhancement"))) { val y = File(root, ".github/ISSUE_TEMPLATE/$f").readText()
            for (id in ids) assertTrue("$f $id", "id: $id" in y); assertTrue("labels: [$label]" in y) }
    }
    @Test fun neverTooLongForALink() {
        val log = List(60) { "$it " + "x".repeat(200) }
        val link = Report.link(true, "Help", "App 1", log); assertTrue(link.length <= Report.LINK); assertTrue("59 xxx" in parts(link).getValue("details")); assertTrue("App 1" in link.replace("+", " "))
        val long = Report.link(true, "写真が消えました。".repeat(200), "App 1", log); assertTrue("${long.length}", long.length <= Report.LINK); assertTrue("App 1" in long.replace("+", " ")) }
    @Test fun aLongFirstLineIsCutForTheTitle() { assertEquals("Short", Report.title("\n Short \nmore")); assertTrue(Report.title("a".repeat(200)).length <= 70) }
    @Test fun saysWhatStoppedIt() { val e = IllegalStateException("outer\nsecond line", java.io.IOException("inner")); val s = Report.short(e)
        assertTrue(s.first().endsWith("outer")); assertTrue(s.any { it.startsWith("Caused by: java.io.IOException: inner") }); assertTrue(s.size < 30) }
}
