package dev.oddgadgets.handheldstudio

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException

class ConsoleFtpTest {
    /** On 127.0.0.1 only: on all addresses (`ServerSocket(0)`) a call sometimes never arrives here on a Mac (it stalled within 154 runs; 1,185 in a row were fine like this). */
    private fun listen() = java.net.ServerSocket(0, 50, java.net.InetAddress.getByName("127.0.0.1"))
    /** A small FTP server that answers as ftpd does (200 to CWD, 430 to a wrong login, 230 to USER when it has none): [root] is the card, [login] what it asks for, [facts] = it knows MLSD, [cut] = files stop halfway. */
    private inner class Server(val root: File, val login: String? = null, val facts: Boolean = true, val cut: Boolean = false) : AutoCloseable {
        private val main = listen(); val port = main.localPort
        init { Thread { runCatching { while (true) { val s = main.accept(); Thread { runCatching { serve(s) } }.apply { isDaemon = true }.start() } } }.apply { isDaemon = true }.start() }
        private fun serve(s: java.net.Socket) = s.use { val inp = s.getInputStream().bufferedReader(); var at = "/"; var data: java.net.ServerSocket? = null; var user = ""
            fun say(l: String) { s.getOutputStream().write("$l\r\n".toByteArray()); s.getOutputStream().flush() }
            fun send(b: ByteArray, whole: Boolean = true) { say("150 here"); data!!.accept().use { it.getOutputStream().write(if (whole) b else b.copyOf(b.size / 2)) }; data!!.close(); say("226 done") }
            say("220-Hello"); say("220 made up")
            while (true) { val l = inp.readLine() ?: break; val arg = l.substringAfter(' ', "")
                when (l.substringBefore(' ')) {
                    "USER" -> { user = arg; say(if (login == null) "230 OK" else if (login.substringBefore(':') == arg) "331 Need password" else "430 Invalid user") }
                    "PASS" -> say(if (login == "$user:$arg") "230 OK" else "430 Invalid password")
                    "TYPE" -> say("200 ok")
                    "CWD" -> if (File(root, arg).isDirectory) { at = arg; say("200 OK") } else say("550 no")
                    "PASV" -> { data = listen(); say("227 Entering (10,1,2,3,${data!!.localPort / 256},${data!!.localPort % 256})") }
                    "MLSD" -> if (!facts) { say("502 what"); data!!.close() } else send(File(root, at).listFiles()!!.joinToString("") { "Type=${if (it.isDirectory) "dir" else "file"};Size=${it.length()};Modify=20260102030405; ${it.name}\r\n" }.toByteArray())
                    "LIST" -> send(File(root, at).listFiles()!!.joinToString("") { "${if (it.isDirectory) "d" else "-"}rw-rw-rw- 1 3DS 3DS ${it.length()} Jan 02 2026 ${it.name}\r\n" }.toByteArray())
                    "RETR" -> send(File(root, arg).readBytes(), whole = !cut)
                    else -> say("502 what") } } }
        override fun close() = main.close()
    }
    private fun on(login: String? = null, facts: Boolean = true, cut: Boolean = false, test: (File) -> Unit) {
        val card = java.nio.file.Files.createTempDirectory("card").toFile(); val nin = File(card, "DCIM/100NIN03").apply { mkdirs() }
        File(nin, "HNI_0001.MPO").writeBytes(ByteArray(90_000) { (it * 7).toByte() }); File(nin, "HNI_0001.JPG").writeBytes(ByteArray(10)); File(nin, "HNI_0002.JPG").writeBytes(ByteArray(300) { 2 }); File(nin, "notes.txt").writeText("x"); File(card, "DCIM/Camera").mkdirs()
        val was = ConsoleFtp.port
        try { Server(card, login, facts, cut).use { ConsoleFtp.port = it.port; test(card) } } finally { ConsoleFtp.port = was; card.deleteRecursively() }
    }
    private fun login(user: String = "", pass: String = "") = ConsoleShare.Login("127.0.0.1", user, pass, ftp = true)

    @Test fun `photos come over whole, with either kind of list`() { for (facts in listOf(true, false)) on(facts = facts) { card ->
        val to = File(card, "got")
        runBlocking { ConsoleShare.visit(login()) { all ->
            assertEquals(setOf("HNI_0001.MPO" to 90_000L, "HNI_0002.JPG" to 300L), all.map { it.name to it.size }.toSet()); assertTrue(all.all { it.date > 1_767_000_000_000 })
            // Two over the same line.
            for (r in all) { ConsoleShare.read(r, to) { true }; assertArrayEquals(File(card, "DCIM/100NIN03/${r.name}").readBytes(), to.readBytes()) }
        } } } }

    @Test fun `half a file is not a file`() = on(cut = true) { card -> runBlocking { ConsoleShare.visit(login()) { all -> assertThrows(IOException::class.java) { ConsoleShare.read(all.first { it.size > 1000 }, File(card, "got")) { true } } } } }

    @Test fun `a login only when it asks for one`() = on(login = "me:secret") { _ ->
        assertThrows(ConsoleShare.Refused::class.java) { runBlocking { ConsoleShare.visit(login()) { } } }
        assertEquals(2, runBlocking { ConsoleShare.visit(login("me", "secret")) { it.size } })
        assertEquals(ConsoleFtp.Is.LOCKED, ConsoleFtp.at("127.0.0.1")); assertEquals(ConsoleFtp.Is.LOCKED, ConsoleFtp.at("127.0.0.1", "me", "wrong")); assertEquals("found all the same, to ask for it", "127.0.0.1", ConsoleFtp.find(listOf("127.0.0.1")))
    }

    @Test fun `it is found on the network`() = on { _ ->
        assertEquals("127.0.0.1", ConsoleFtp.find(listOf("127.0.0.9", "127.0.0.1"))); assertNull(ConsoleFtp.find(emptyList()))
        val all = ConsoleFtp.around("192.0.2.7"); assertEquals(253, all.size); assertTrue("192.0.2.7" !in all && "192.0.2.254" in all)
        // Something else on that port (a computer's web page) isn't one.
        listen().use { other -> Thread { runCatching { while (true) other.accept().getOutputStream().write("HTTP/1.1 200 OK\r\n\r\n".toByteArray()) } }.apply { isDaemon = true }.start()
            ConsoleFtp.port = other.localPort; assertNull(ConsoleFtp.find(listOf("127.0.0.1"))) }
    }

    @Test fun `dates without a year are the last such day`() {
        val now = 1_767_400_000_000   // 3 January 2026
        fun year(l: String) = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC")).apply { timeInMillis = ConsoleFtp.columns(l, now)!!.date }.get(java.util.Calendar.YEAR)
        assertEquals(2026, year("-rw-rw-rw- 1 3DS 3DS 5 Jan 02 03:04 A.MPO")); assertEquals(2025, year("-rw-rw-rw- 1 3DS 3DS 5 Dec 27 03:04 A.MPO")); assertEquals(2019, year("-rw-rw-rw- 1 3DS 3DS 5 Dec 27 2019 A B.MPO"))
        assertEquals("A B.MPO", ConsoleFtp.columns("-rw-rw-rw- 1 3DS 3DS 5 Dec 27 2019 A B.MPO")!!.name); assertNull(ConsoleFtp.columns("total 3"))
    }

    @Test fun `the login is kept with its kind`() { val l = ConsoleShare.Login.decode(login("me", "x").encode())!!; assertTrue(l.ftp); assertEquals("me", l.user); assertTrue(ConsoleShare.Login.decode(ConsoleShare.Login("", "", "", true).encode())!!.ftp) }
}
