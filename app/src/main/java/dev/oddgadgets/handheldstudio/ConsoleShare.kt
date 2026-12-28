package dev.oddgadgets.handheldstudio

import jcifs.netbios.NbtAddress
import jcifs.smb.NtlmPasswordAuthentication
import jcifs.smb.SmbAuthException
import jcifs.smb.SmbFile
import jcifs.smb.SmbFileInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.Socket

/** What a DS camera saves where: the same rule for an SD card and for a console over Wi-Fi. */
internal object DsFiles {
    /** A DSi's or 3DS's photo folder: `100NIN03`. */
    fun folder(name: String) = Regex("^\\d{3}NIN\\d\\d$").matches(name.uppercase())
    fun flat(name: String) = name.endsWith(".jpg", ignoreCase = true) || name.endsWith(".jpeg", ignoreCase = true)
    /** A photo or video; [ds] = it's in such a folder (elsewhere only an MPO is sure to be one). */
    fun photo(name: String, ds: Boolean) = name.endsWith(".mpo", ignoreCase = true) || ds && (flat(name) || name.endsWith(".avi", ignoreCase = true))
    /** A 3DS also saves the left eye as a .JPG with the same name: that one isn't a photo of its own. */
    fun <T> alone(list: List<T>, name: (T) -> String): List<T> {
        val pairs = list.filter { !flat(name(it)) }.map { name(it).substringBeforeLast('.').uppercase() }.toSet()
        return list.filterNot { flat(name(it)) && name(it).substringBeforeLast('.').uppercase() in pairs }
    }
}

/**
 * The microSD card a New 3DS shares over Wi-Fi while System Settings → Data Management → microSD Management is open:
 * SMB 1 (jcifs), share "microSD", found by the console's name so its address can change. **Only ever read**: writing
 * this way is said to damage cards. Signs in as Windows does by default (NTLMv2). A 3DS with homebrew does it over FTP ([ConsoleFtp]).
 */
internal object ConsoleShare {
    /** [ftp]: a homebrew console's; [name] is then the address it had last, if it was found. */
    class Login(val name: String, val user: String, val password: String, val ftp: Boolean = false) {
        fun encode() = (listOf(name, user, password) + if (ftp) listOf("ftp") else emptyList()).joinToString("\n")
        companion object { fun decode(s: String?) = s?.split('\n')?.takeIf { it.size == 4 && it[3] == "ftp" || it.size == 3 && it[0].isNotBlank() }?.let { Login(it[0], it[1], it[2], it.size == 4) } }
    }
    class Remote(val name: String, val size: Long, val date: Long, internal val open: () -> InputStream) { val key get() = "$name|$size|$date" }
    class Refused : IOException("Wrong user name or password.")

    /** 139 asks for the console by its name, as it may insist on; 445 when that's closed. (Tests have their own.) */
    internal var ports = listOf(139, 445)
    private val address = Regex("\\d+(\\.\\d+){3}")

    init {
        mapOf("jcifs.resolveOrder" to "BCAST,DNS", "jcifs.netbios.retryTimeout" to "1200", "jcifs.netbios.retryCount" to "3",
            "jcifs.smb.client.connTimeout" to "8000", "jcifs.smb.client.responseTimeout" to "20000", "jcifs.smb.client.soTimeout" to "30000",
            // What a folder listing says of each file is enough: no question more per file.
            "jcifs.smb.client.attrExpirationPeriod" to "3600000").forEach { (k, v) -> jcifs.Config.setProperty(k, v) }
    }

    /** Whether it's on this network now. */
    fun there(l: Login): Boolean = if (l.ftp) ConsoleFtp.knock(l.name) else if (address.matches(l.name)) ports.any { p -> runCatching { Socket().use { it.connect(InetSocketAddress(l.name, p), 1500) } }.isSuccess }
        else runCatching { NbtAddress.getByName(l.name) }.isSuccess

    private fun root(l: Login): SmbFile {
        val who = NtlmPasswordAuthentication("", l.user, l.password); var last: IOException? = null
        for (p in ports) try { return SmbFile("smb://${l.name}:$p/microSD/", who).also { it.connect() } }
            catch (e: SmbAuthException) { throw Refused() } catch (e: IOException) { last = e }
        throw last!!
    }

    /** Its photos and videos, newest first, for [use] to read while the line is open. */
    suspend fun <T> visit(l: Login, use: suspend (List<Remote>) -> T): T =
        if (l.ftp) ConsoleFtp.Session(l.name, l.user, l.password).use { use(sorted(ConsoleFtp.list(it))) } else use(sorted(shared(l)))
    private fun sorted(all: List<Remote>) = DsFiles.alone(all) { it.name }.sortedWith(compareByDescending<Remote> { it.date }.thenByDescending { it.name })
    private fun shared(l: Login): List<Remote> {
        val dcim = SmbFile(root(l), "DCIM/"); if (!dcim.exists()) return emptyList()
        return dcim.listFiles().filter { it.isDirectory && DsFiles.folder(it.name.trimEnd('/')) }.flatMap { d -> d.listFiles().toList() }
            .filter { !it.isDirectory && DsFiles.photo(it.name, true) }.map { f -> Remote(f.name, f.length(), f.lastModified()) { SmbFileInputStream(f) } }
    }

    /** [r] whole into [to], or not at all; stops as soon as [go] says no. */
    fun read(r: Remote, to: File, go: () -> Boolean) {
        var n = 0L
        r.open().use { i -> to.outputStream().use { o ->
            val b = ByteArray(32768); while (true) { if (!go()) throw java.util.concurrent.CancellationException("Stopped."); val k = i.read(b); if (k < 0) break; o.write(b, 0, k); n += k } } }
        if (n != r.size) throw IOException("Cut off.")
    }
}
