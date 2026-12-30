package dev.oddgadgets.handheldstudio

import java.io.IOException
import java.security.MessageDigest

/**
 * The microSD card in an EZ-Flash Junior, read through the reader the way the cartridge's own loader reads it (its steps are
 * written down in lukesau/ezgb, stage1/src/fpga.c; checked on a real one with firmware 6). **Reading only**: [put] lets
 * through what a read needs and nothing else. The same registers can write to the card (the count's highest bit) and to the
 * cartridge's firmware ($7FD2 to $7FD4), so nothing is sent before its loader has read back exactly right: a dirty contact
 * could turn one command into another.
 */
internal class JuniorCard(private val cart: GbxCart, private val known: Set<String> = LOADERS, private val settleMs: Long = SETTLE_MS) {
    /** Turns it on and makes sure it's one this knows, with every contact good. */
    fun open(): FatCard {
        cart.setModeDmg()
        // It starts as an older version of itself, and switches to its updated one within a second or so.
        var h = cart.readRom(0, 0x150); var tries = 0
        while (!isLoader(h) || h[0x146].toInt() != 3) {
            if (tries++ == 30) throw IOException(if (isLoader(h)) OTHER else "Can't read this cartridge. Reseat it.")
            Thread.sleep(settleMs / 10); h = cart.readRom(0, 0x150)
        }
        // Its own start-up with the card.
        Thread.sleep(settleMs)
        val a = cart.readRom(0, LOADER)
        if (!a.contentEquals(cart.readRom(0, LOADER))) throw IOException("Can't read this cartridge. Reseat it.")
        if (sha1(a) !in known) throw IOException(OTHER)
        return FatCard(::sectors)
    }

    private fun isLoader(h: ByteArray) = SgbBorder.Header(h).let { it.valid && it.title == TITLE }

    /** The only things ever sent. */
    private fun put(at: Int, value: Int) {
        check(when (at) { 0x7F00 -> value == 0xE1; 0x7F10 -> value == 0xE2; 0x7F20 -> value == 0xE3; 0x7FF0 -> value == 0xE4
            WINDOW -> value == 0 || value == 1 || value == 3; in SECTOR..SECTOR + 3 -> value in 0..0xFF; COUNT -> value in 1..MOST; else -> false })
        cart.cartWrite(at, value)
    }
    private fun set(vararg what: Pair<Int, Int>) { put(0x7F00, 0xE1); put(0x7F10, 0xE2); put(0x7F20, 0xE3); what.forEach { (at, v) -> put(at, v) }; put(0x7FF0, 0xE4) }

    /** [n] sectors (512 bytes) of the card from [from]. */
    private fun sectors(from: Long, n: Int): ByteArray {
        require(from in 0..0xFFFFFFFFL - n && n > 0)
        val out = ByteArray(n * 512); var i = 0
        set(WINDOW to 1)
        while (i < n) {
            val k = minOf(MOST, n - i); val at = from + i
            set(*Array(4) { SECTOR + it to (at shr 8 * it and 0xFF).toInt() }, COUNT to k)
            set(WINDOW to 3)
            val end = System.nanoTime() + WAIT_NS
            while (cart.readRam(0, 64)[0] == BUSY) if (System.nanoTime() > end) { runCatching { set(WINDOW to 0) }; throw IOException(FatCard.NONE) }
            set(WINDOW to 1)
            cart.readRam(0, k * 512).copyInto(out, i * 512)
            i += k
        }
        set(WINDOW to 0)
        return out
    }

    companion object {
        const val NAME = "EZ-Flash Junior"
        const val TITLE = "BOOTLOADER"
        private const val OTHER = "Only an EZ-Flash Junior with firmware 6 can be read so far."
        private const val LOADER = 0x4800
        /** Firmware 6's loader (SHA-1), read off a real one. */
        val LOADERS = setOf("eb266d3689747c1bddd1c857ffd2be80b3744df8")
        private const val SETTLE_MS = 1200L
        private const val WAIT_NS = 4_000_000_000L
        private const val WINDOW = 0x7F30; private const val SECTOR = 0x7FB0; private const val COUNT = 0x7FB4; private const val MOST = 4
        private const val BUSY = 0xE1.toByte()
        fun sha1(b: ByteArray) = MessageDigest.getInstance("SHA-1").digest(b).joinToString("") { "%02x".format(it) }
    }
}

/** A FAT16 or FAT32 card, from nothing but its sectors: folders and files, reading only. */
internal class FatCard(private val sectors: (from: Long, n: Int) -> ByteArray) {
    class Entry(val name: String, val folder: Boolean, val size: Long, val start: Long)

    private val perCluster: Int; private val fat: Long; private val fatSize: Long; private val top: Long; private val topSectors: Int; private val data: Long; private val topCluster: Long
    private val wide get() = topSectors == 0

    init {
        val first = sectors(0, 1); if (!signed(first)) throw IOException(NONE)
        fun isFat(b: ByteArray) = String(b, 0x36, 3, Charsets.US_ASCII) == "FAT" || String(b, 0x52, 3, Charsets.US_ASCII) == "FAT"
        // Mostly one part, listed in the first sector; without that list the card starts straight away.
        val at = if (isFat(first)) 0L else int(first, 0x1C6)
        val b = if (at == 0L) first else sectors(at, 1)
        perCluster = b[13].toInt() and 0xFF
        if (!signed(b) || !isFat(b) || short(b, 11) != 512 || perCluster == 0) throw IOException(NONE)
        fatSize = short(b, 22).toLong().takeIf { it != 0L } ?: int(b, 36)
        fat = at + short(b, 14); top = fat + (b[16].toInt() and 0xFF) * fatSize
        topSectors = (short(b, 17) * 32 + 511) / 512; data = top + topSectors; topCluster = int(b, 44)
    }

    /** What's in [folder], the top one without it. */
    fun list(folder: Entry? = null): List<Entry> {
        val out = ArrayList<Entry>(); val long = java.util.TreeMap<Int, String>()
        for (b in if (folder == null && !wide) sequenceOf(sectors(top, topSectors)) else chain(folder?.start ?: topCluster, MOST_FOLDER)) for (e in b.indices step 32) {
            val c = b[e].toInt() and 0xFF; val kind = b[e + 11].toInt() and 0xFF
            if (c == 0) return out
            if (c == 0xE5) { long.clear(); continue }
            if (kind and 0x3F == 0x0F) {
                // A long name comes in pieces of 13 letters before its file, the last one first.
                if (c and 0x40 != 0) long.clear()
                long[c and 0x1F] = String(CharArray(13) { i -> val o = e + if (i < 5) 1 + i * 2 else if (i < 11) 14 + (i - 5) * 2 else 28 + (i - 11) * 2; short(b, o).toChar() })
                continue
            }
            val full = long.values.joinToString("").substringBefore('\u0000'); long.clear()
            if (kind and 0x08 != 0) continue
            fun part(o: Int, n: Int) = String(b, e + o, n, Charsets.ISO_8859_1).trimEnd()
            val name = full.ifEmpty { part(0, 8) + part(8, 3).let { if (it.isEmpty()) "" else ".$it" } }
            if (name == "." || name == "..") continue
            out += Entry(name, kind and 0x10 != 0, int(b, e + 28), short(b, e + 26).toLong() or if (wide) (short(b, e + 20).toLong() shl 16) else 0L)
        }
        return out
    }

    /** All of [file]. */
    fun read(file: Entry, progress: (Int, Int) -> Unit = { _, _ -> }): ByteArray {
        if (file.size > MOST_FILE) throw IOException("That file is too big.")
        val out = ByteArray(file.size.toInt()); var at = 0
        // In small steps, so the bar moves.
        clusters(file.start, out.size / (perCluster * 512) + 1).forEach { c ->
            var s = 0
            while (s < perCluster && at < out.size) {
                val n = minOf(STEP, perCluster - s, (out.size - at + 511) / 512)
                sectors(sector(c) + s, n).let { b -> b.copyInto(out, at, 0, minOf(b.size, out.size - at)); at = minOf(at + b.size, out.size) }
                s += n; progress(at, out.size)
            }
        }
        if (at < out.size) throw IOException("That file is damaged.")
        return out
    }

    /** The [n] bytes of [file] at [at], all in one sector: a look without reading the rest. */
    fun peek(file: Entry, at: Int, n: Int): ByteArray {
        val size = perCluster * 512; val from = at % 512
        require(from + n <= 512 && at + n <= file.size)
        val c = clusters(file.start, at / size + 1).elementAtOrNull(at / size) ?: throw IOException("That file is damaged.")
        return sectors(sector(c) + at % size / 512, 1).copyOfRange(from, from + n)
    }

    private fun sector(cluster: Long) = data + (cluster - 2) * perCluster
    private fun chain(start: Long, most: Int) = clusters(start, most).map { sectors(sector(it), perCluster) }

    private var fatAt = -1L; private var fatPart = ByteArray(0)
    /** The clusters of a file, in order: at most [most], so a damaged card that goes round in circles ends. */
    private fun clusters(start: Long, most: Int) = sequence {
        var c = start; var n = 0; val last = if (wide) 0x0FFFFFF7L else 0xFFF7L
        while (c in 2 until last && n++ < most) {
            yield(c)
            val each = if (wide) 128 else 256
            if (c / each >= fatSize) break
            if (fatAt != c / each) { fatPart = sectors(fat + c / each, 1); fatAt = c / each }
            c = if (wide) int(fatPart, (c % each).toInt() * 4) and 0x0FFFFFFF else short(fatPart, (c % each).toInt() * 2).toLong()
        }
    }

    private fun signed(b: ByteArray) = b[510] == 0x55.toByte() && b[511] == 0xAA.toByte()
    private fun short(b: ByteArray, o: Int) = (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8)
    private fun int(b: ByteArray, o: Int) = short(b, o).toLong() or (short(b, o + 2).toLong() shl 16)

    companion object {
        const val NONE = "Can't read its SD card. Is it in?"
        private const val STEP = 8; private const val MOST_FOLDER = 256; private const val MOST_FILE = 0x100000L
    }
}

/** The saves on a [FatCard] the app can open: the Junior keeps every game's in one folder, SAVER. */
internal object CardSaves {
    class Found(val file: FatCard.Entry, val camera: Boolean) { val name get() = file.name.substringBeforeLast('.') }

    fun find(card: FatCard, progress: (Int, Int) -> Unit = { _, _ -> }): List<Found> {
        val folder = card.list().firstOrNull { it.folder && it.name.equals("SAVER", true) } ?: return emptyList()
        // LSDj's and the camera's are the same size; which it is shows in a few bytes.
        val all = card.list(folder).filter { !it.folder && it.size == LsdjSave.SIZE.toLong() && it.name.endsWith(".sav", true) }
        return all.mapIndexedNotNull { i, f -> val got = runCatching { when {
            String(card.peek(f, LsdjSave.INIT, 2), Charsets.US_ASCII) == "jk" -> Found(f, false)
            CameraSave.MAGIC_AT.any { String(card.peek(f, it, 5), Charsets.US_ASCII) == "Magic" } -> Found(f, true)
            else -> null } }.getOrElse { if (it is IOException && it.message == "That file is damaged.") null else throw it }
            progress(i + 1, all.size); got }.sortedBy { it.name.lowercase() }
    }
}
