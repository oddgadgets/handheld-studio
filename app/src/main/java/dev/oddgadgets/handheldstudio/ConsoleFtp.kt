package dev.oddgadgets.handheldstudio

import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.Callable
import java.util.concurrent.Executors

/**
 * The SD card of a 3DS (any of them) running an FTP server such as ftpd: port 5000, no login unless one was set. It
 * has no name to find it by, so it's looked for on the network the phone is on ([find]); its address may change. As
 * with [ConsoleShare], only ever read.
 */
internal object ConsoleFtp {
    internal var port = 5000
    private val folders = listOf("/DCIM", "/sdmc:/DCIM", "sdmc:/DCIM")

    /** One visit (ftpd says 200 to CWD and 430 to a wrong login, others 250 and 530): commands over one line, each listing or file over one of its own. */
    class Session(private val host: String, user: String, password: String, wait: Int = 4000) : Closeable {
        private val line = Socket(); private val inp: java.io.BufferedReader
        init {
            try {
                line.connect(InetSocketAddress(host, port), wait); line.soTimeout = wait
                inp = line.getInputStream().bufferedReader(Charsets.UTF_8)
                if (reply().first !in 200..299) throw IOException("Not an FTP server.")
                line.soTimeout = 20_000
                var r = say("USER ${user.ifBlank { "anonymous" }}"); if (r.first == 331) r = say("PASS ${password.ifEmpty { "gbcam" }}")
                if (r.first == 530 || r.first == 430) throw ConsoleShare.Refused()
                if (r.first !in 200..299) throw IOException("FTP: ${r.second}")
                say("TYPE I")
            } catch (e: Throwable) { runCatching { line.close() }; throw e }
        }
        private fun reply(): Pair<Int, String> {
            var l = inp.readLine() ?: throw IOException("Cut off."); val code = l.take(3)
            // Several lines: up to the one with the code and a space.
            if (l.getOrNull(3) == '-') while (true) { l = inp.readLine() ?: throw IOException("Cut off."); if (l.startsWith("$code ")) break }
            return (code.toIntOrNull() ?: throw IOException("Not an FTP server.")) to l.drop(4)
        }
        fun say(cmd: String): Pair<Int, String> { line.getOutputStream().run { write("$cmd\r\n".toByteArray()); flush() }; return reply() }

        /** What [cmd] sends back; null when the server doesn't know the command. Closing it ends the exchange. */
        fun data(cmd: String): InputStream? {
            val r = say("PASV"); val n = Regex("(\\d+),(\\d+),(\\d+),(\\d+),(\\d+),(\\d+)").find(r.second)?.groupValues ?: throw IOException("FTP: ${r.second}")
            // Always the console itself, whatever address it says.
            val s = Socket(); try { s.connect(InetSocketAddress(host, n[5].toInt() * 256 + n[6].toInt()), 8000); s.soTimeout = 20_000 } catch (e: IOException) { s.close(); throw e }
            val a = try { say(cmd) } catch (e: IOException) { s.close(); throw e }
            if (a.first in 500..502) { s.close(); return null }
            if (a.first !in 100..199) { s.close(); throw IOException("FTP: ${a.second}") }
            return object : java.io.FilterInputStream(s.getInputStream()) {
                private var ended = false; private var closed = false
                override fun read(b: ByteArray, at: Int, n: Int) = super.read(b, at, n).also { if (it < 0) ended = true }
                override fun read() = super.read().also { if (it < 0) ended = true }
                // Left halfway (Stop): the console isn't waited for, the visit is over.
                override fun close() { if (closed) return; closed = true; s.close(); if (!ended) line.close() else if (reply().first !in 200..299) throw IOException("Cut off.") }
            }
        }
        /** Goes to the photos' folder, if there is one. */
        fun photos(): String? = folders.firstOrNull { say("CWD $it").first in 200..299 }

        class Entry(val name: String, val dir: Boolean, val size: Long, val date: Long)
        fun list(folder: String): List<Entry> {
            if (say("CWD $folder").first !in 200..299) throw IOException("FTP: no $folder")
            data("MLSD")?.use { i -> return i.bufferedReader().readLines().mapNotNull(::facts) }
            return data("LIST")?.use { i -> i.bufferedReader().readLines().mapNotNull { columns(it) } }.orEmpty()
        }
        override fun close() { runCatching { line.close() } }
    }

    /** `type=file;size=512;modify=20260102030405; NAME` */
    internal fun facts(l: String): Session.Entry? {
        val name = l.substringAfter("; ", l.substringAfter(' ', "")); val f = l.substringBefore(' ').split(';').associate { it.substringBefore('=').lowercase() to it.substringAfter('=', "") }
        val type = f["type"]?.lowercase(); if (name.isEmpty() || type != "file" && type != "dir") return null
        return Session.Entry(name, type == "dir", f["size"]?.toLongOrNull() ?: 0, f["modify"]?.take(14)?.let { runCatching { stamp("yyyyMMddHHmmss").parse(it)!!.time }.getOrNull() } ?: 0)
    }
    /** `-rw-r--r-- 1 3DS 3DS 512 Jan 02 03:04 NAME`, or with the year for older ones. */
    internal fun columns(l: String, now: Long = System.currentTimeMillis()): Session.Entry? {
        val c = l.trim().split(Regex("\\s+"), 9); if (c.size < 9 || l[0] !in "-d") return null
        val year = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC")).apply { timeInMillis = now }.get(java.util.Calendar.YEAR)
        fun at(y: String, t: String) = runCatching { stamp("yyyy MMM d HH:mm").parse("$y ${c[5]} ${c[6]} $t")!!.time }.getOrDefault(0L)
        val date = if (':' in c[7]) at("$year", c[7]).let { if (it > now + 86_400_000L) at("${year - 1}", c[7]) else it } else at(c[7], "00:00")
        return Session.Entry(c[8], l[0] == 'd', c[4].toLongOrNull() ?: 0, date)
    }
    private fun stamp(p: String) = java.text.SimpleDateFormat(p, java.util.Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }

    /** Whether anything answers at [host]: a knock, no more. */
    fun knock(host: String): Boolean = host.isNotBlank() && runCatching { Socket().use { it.connect(InetSocketAddress(host, port), 900) } }.isSuccess

    enum class Is { PHOTOS, LOCKED, NOTHING }
    /** What answers at [host]: a console's card, one that wants (another) login, or nothing of the kind. */
    fun at(host: String, user: String = "", password: String = "", wait: Int = 1500): Is =
        try { if (host.isNotBlank() && Session(host, user, password, wait).use { it.photos() != null }) Is.PHOTOS else Is.NOTHING } catch (e: ConsoleShare.Refused) { Is.LOCKED } catch (e: Exception) { Is.NOTHING }

    /** Everything else on the network [own] (this phone's address) is in. */
    fun around(own: String): List<String> = own.substringBeforeLast('.').let { net -> (1..254).map { "$net.$it" } - own }

    /** The one of [hosts] that's a console, all asked at once; one that wants a login only when none is open. No login is sent: it isn't for whatever else answers. */
    fun find(hosts: List<String>): String? {
        val pool = Executors.newFixedThreadPool(64)
        return try { val all = pool.invokeAll(hosts.map { h -> Callable { h to if (knock(h)) at(h, wait = 2500) else Is.NOTHING } }).map { it.get() }
            (all.firstOrNull { it.second == Is.PHOTOS } ?: all.firstOrNull { it.second == Is.LOCKED })?.first } finally { pool.shutdownNow() }
    }

    /** The console's photos and videos, read over [s]. */
    fun list(s: Session): List<ConsoleShare.Remote> {
        val dcim = s.photos() ?: return emptyList()
        return s.list(dcim).filter { it.dir && DsFiles.folder(it.name) }.flatMap { d -> val path = "$dcim/${d.name}"
            s.list(path).filter { !it.dir && DsFiles.photo(it.name, true) }.map { f -> ConsoleShare.Remote(f.name, f.size, f.date) { s.data("RETR $path/${f.name}") ?: throw IOException("FTP: can't read") } } }
    }
}
