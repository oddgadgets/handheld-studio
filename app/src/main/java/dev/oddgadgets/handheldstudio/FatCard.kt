package dev.oddgadgets.handheldstudio

import java.io.IOException

/**
 * A FAT16 or FAT32 card, from nothing but its sectors ([sectors] reads some, [store] writes one; without it, reading only):
 * folders and files. Every sector written is read back. A new file's place is taken first, then it's filled, and only then
 * listed; a deleted one goes from the list first: whatever is cut short, the files that were there stay whole.
 */
internal class FatCard(private val store: ((at: Long, data: ByteArray) -> Unit)? = null, private val sectors: (from: Long, n: Int) -> ByteArray) {
    /** [lines]: where it's listed, each a sector and a place in it, its long name's lines first. */
    class Entry(val name: String, val folder: Boolean, val size: Long, val start: Long, internal val lines: List<Pair<Long, Int>> = emptyList(), internal val raw: ByteArray = ByteArray(0))

    private val perCluster: Int; private val fat: Long; private val fatSize: Long; private val fats: Int; private val top: Long; private val topSectors: Int; private val data: Long; private val topCluster: Long
    private val clusters: Long; private val info: Long
    /** The part's first sector, with a number no other card has: looked at again while writing. */
    private val start: Long; private val mark: ByteArray; private var seen = System.nanoTime()
    private val wide get() = topSectors == 0

    init {
        val first = sectors(0, 1); if (!signed(first)) throw IOException(NONE)
        fun isFat(b: ByteArray) = String(b, 0x36, 3, Charsets.US_ASCII) == "FAT" || String(b, 0x52, 3, Charsets.US_ASCII) == "FAT"
        // Mostly one part, listed in the first sector; without that list the card starts straight away.
        val at = if (isFat(first)) 0L else int(first, 0x1C6)
        val b = if (at == 0L) first else sectors(at, 1)
        start = at; mark = b; perCluster = b[13].toInt() and 0xFF
        if (!signed(b) || !isFat(b) || short(b, 11) != 512 || perCluster == 0) throw IOException(NONE)
        fatSize = short(b, 22).toLong().takeIf { it != 0L } ?: int(b, 36)
        fats = b[16].toInt() and 0xFF
        fat = at + short(b, 14); top = fat + fats * fatSize
        topSectors = (short(b, 17) * 32 + 511) / 512; data = top + topSectors; topCluster = int(b, 44)
        val all = short(b, 19).toLong().takeIf { it != 0L } ?: int(b, 32)
        clusters = minOf((all - (data - at)) / perCluster, fatSize * (if (topSectors == 0) 128 else 256) - 2)
        info = if (topSectors == 0) short(b, 48).let { if (it in 1..0xFFFE) at + it else 0L } else 0L
    }

    // ----- looking -----

    /** What's in [folder], the top one without it. */
    fun list(folder: Entry? = null): List<Entry> {
        val out = ArrayList<Entry>(); val long = java.util.TreeMap<Int, String>(); val lines = ArrayList<Pair<Long, Int>>()
        for ((from, b) in blocks(folder)) for (e in b.indices step 32) {
            val c = b[e].toInt() and 0xFF; val kind = b[e + 11].toInt() and 0xFF
            if (c == 0) return out
            if (c == 0xE5) { long.clear(); lines.clear(); continue }
            val here = from + e / 512 to e % 512
            if (kind and 0x3F == 0x0F) {
                // A long name comes in pieces of 13 letters before its file, the last one first.
                if (c and 0x40 != 0) { long.clear(); lines.clear() }
                long[c and 0x1F] = String(CharArray(13) { i -> short(b, e + letter(i)).toChar() }); lines += here
                continue
            }
            val full = long.values.joinToString("").substringBefore('\u0000'); val at = lines + here; long.clear(); lines.clear()
            if (kind and 0x08 != 0) continue
            fun part(o: Int, n: Int) = String(b, e + o, n, Charsets.ISO_8859_1).trimEnd()
            val name = full.ifEmpty { part(0, 8) + part(8, 3).let { if (it.isEmpty()) "" else ".$it" } }
            if (name == "." || name == "..") continue
            out += Entry(name, kind and 0x10 != 0, int(b, e + 28), short(b, e + 26).toLong() or if (wide) (short(b, e + 20).toLong() shl 16) else 0L, at, b.copyOfRange(e, e + 32))
        }
        return out
    }
    /** The entry called [name] (capitals or not) in [folder]. */
    fun find(folder: Entry?, name: String) = list(folder).firstOrNull { it.name.equals(name, true) }

    /** All of [file]. */
    fun read(file: Entry, progress: (Int, Int) -> Unit = { _, _ -> }): ByteArray {
        if (file.size > MOST_FILE) throw IOException("That file is too big.")
        val out = ByteArray(file.size.toInt()); var at = 0
        for ((from, n) in runs(file)) {
            // In small steps, so the bar moves.
            var s = 0
            while (s < n && at < out.size) { val k = minOf(STEP, n - s)
                sectors(from + s, k).copyInto(out, at, 0, minOf(k * 512, out.size - at)); at = minOf(at + k * 512, out.size); s += k; progress(at, out.size) }
        }
        if (at < out.size) throw IOException(DAMAGED)
        return out
    }

    /** The [n] bytes of [file] at [at], all in one sector: a look without reading the rest. */
    fun peek(file: Entry, at: Int, n: Int): ByteArray {
        val size = perCluster * 512; val from = at % 512
        require(from + n <= 512 && at + n <= file.size)
        val c = chain(file.start, at / size + 1).elementAtOrNull(at / size) ?: throw IOException(DAMAGED)
        return sectors(sector(c) + at % size / 512, 1).copyOfRange(from, from + n)
    }

    // ----- changing -----

    val writes get() = store != null

    /** [new] into [file], which stays as long as it was and where it was: only sectors that differ are written. */
    fun overwrite(file: Entry, new: ByteArray, progress: (Int, Int) -> Unit = { _, _ -> }) {
        if (new.size.toLong() != file.size) throw IOException("The save on the card is another size.")
        val old = read(file) { d, t -> progress(d / 2, t) }; var o = 0
        val places = runs(file).flatMap { (from, n) -> (0 until n).map { from + it } }
        places.forEach { p -> if (o < new.size) { val end = minOf(o + 512, new.size)
            if ((o until end).any { new[it] != old[it] }) { val s = if (end - o == 512) new.copyOfRange(o, end) else sectors(p, 1).also { new.copyInto(it, 0, o, end) }; put(p, s) }
            o = end; progress(new.size / 2 + o / 2, new.size) } }
    }

    /** A new file; there's none by that name yet. */
    fun create(folder: Entry?, name: String, bytes: ByteArray, progress: (Int, Int) -> Unit = { _, _ -> }) {
        if (find(folder, name) != null) throw IOException("There's a $name already.")
        val got = if (bytes.isEmpty()) emptyList() else take((bytes.size + perCluster * 512 - 1) / (perCluster * 512)); var o = 0
        try {
            for (c in got) { val n = minOf(perCluster, (bytes.size - o + 511) / 512); for (s in 0 until n step STEP) { val k = minOf(STEP, n - s)
                put(sector(c) + s, bytes.copyOfRange(o, minOf(o + k * 512, bytes.size)).copyOf(k * 512)); o += k * 512; progress(minOf(o, bytes.size), bytes.size) } }
            val e = ByteArray(32); e[11] = 0x20; val first = got.firstOrNull() ?: 0L
            short(e, 26, (first and 0xFFFF).toInt()); short(e, 20, (first shr 16).toInt()); int(e, 28, bytes.size.toLong())
            java.util.Calendar.getInstance().let { c -> val d = (c.get(java.util.Calendar.YEAR) - 1980).coerceIn(0, 127) shl 9 or (c.get(java.util.Calendar.MONTH) + 1 shl 5) or c.get(java.util.Calendar.DAY_OF_MONTH)
                val t = c.get(java.util.Calendar.HOUR_OF_DAY) shl 11 or (c.get(java.util.Calendar.MINUTE) shl 5) or c.get(java.util.Calendar.SECOND) / 2
                short(e, 14, t); short(e, 16, d); short(e, 18, d); short(e, 22, t); short(e, 24, d) }
            enlist(folder, name, e)
        } catch (x: Exception) { runCatching { free(got) }; throw x }
    }

    /** [file] under another name: listed anew, then the old line goes. */
    fun rename(folder: Entry?, file: Entry, name: String) {
        find(folder, name)?.let { if (it.lines != file.lines) throw IOException("There's a $name already.") }
        if (name == file.name) return
        enlist(folder, name, file.raw.copyOf()); unlist(file)
    }

    fun delete(file: Entry) { require(!file.folder); unlist(file); free(chain(file.start, Int.MAX_VALUE).toList()) }

    /** Sectors next to each other, looked at afterwards. Never the first one: that's the card's own. */
    private fun put(at: Long, b: ByteArray) {
        val w = store ?: throw IOException("This card can only be read."); val n = b.size / 512; check(at >= fat && at + n <= data + clusters * perCluster || at == info && info > 0 && n == 1)
        var now: ByteArray? = null
        repeat(3) { same()
            for (i in 0 until n) { val s = b.copyOfRange(i * 512, i * 512 + 512); if (now?.copyOfRange(i * 512, i * 512 + 512)?.contentEquals(s) != true) w(at + i, s) }
            now = sectors(at, n).also { if (it.contentEquals(b)) return } }
        throw IOException("The card didn't take it.")
    }
    /** Still the card it was. Asked often enough that nobody can put another one in between. */
    private fun same() { if (System.nanoTime() - seen < SWAP_NS) return
        if (!sectors(start, 1).contentEquals(mark)) throw IOException("That's another SD card. Stopped."); seen = System.nanoTime() }

    private fun enlist(folder: Entry?, name: String, entry: ByteArray) {
        val own = shortName(name, list(folder).map { String(it.raw, 0, 11, Charsets.ISO_8859_1) }.toSet()); own.copyInto(entry); entry[12] = 0
        var sum = 0; own.forEach { sum = (sum and 1 shl 7 or (sum shr 1)) + (it.toInt() and 0xFF) and 0xFF }
        val pieces = (name + if (name.length % 13 == 0) "" else "\u0000").chunked(13)
        val new = pieces.indices.reversed().map { i -> ByteArray(32).also { p -> p[0] = (i + 1 or if (i == pieces.lastIndex) 0x40 else 0).toByte(); p[11] = 0x0F; p[13] = sum.toByte()
            for (k in 0 until 13) short(p, letter(k), pieces[i].getOrNull(k)?.code ?: 0xFFFF) } } + entry
        // Room for all its lines next to each other; what comes after the last file is all empty.
        var free = ArrayList<Pair<Long, Int>>(); var ended = false; var last = 0L
        for ((from, b) in blocks(folder)) { last = from; for (e in b.indices step 32) { if (b[e].toInt() == 0) ended = true
            if (ended || b[e] == GONE) free += from + e / 512 to e % 512 else free = ArrayList(); if (free.size == new.size) break }; if (free.size == new.size) break }
        if (free.size < new.size) {
            if (folder == null && !wide) throw IOException("That folder is full.")
            val end = chain(folder?.start ?: topCluster, MOST_FOLDER).last(); val more = take(1)[0]
            repeat(perCluster) { put(sector(more) + it, ByteArray(512)) }; link(mapOf(end to more))
            for (s in 0 until perCluster) for (e in 0 until 512 step 32) if (free.size < new.size) free += sector(more) + s to e
        }
        // The line with the file itself goes last.
        val at = new.zip(free).groupBy({ it.second.first }) { it.second.second to it.first }
        at.toSortedMap().forEach { (s, l) -> val b = sectors(s, 1); l.forEach { (o, d) -> d.copyInto(b, o) }; put(s, b) }
    }
    private fun unlist(file: Entry) = file.lines.groupBy({ it.first }) { it.second }.toSortedMap(compareByDescending { it }).forEach { (s, l) -> val b = sectors(s, 1); l.forEach { b[it] = GONE }; put(s, b) }

    /** [n] empty clusters, linked into a chain. */
    private fun take(n: Int): List<Long> {
        val each = if (wide) 128 else 256; val got = ArrayList<Long>(); val parts = fatSize.coerceAtMost((clusters + 2 + each - 1) / each)
        // From where the card says there's room, so the start of a full one isn't gone through.
        val hint = (if (info > 0) int(sectors(info, 1), 492).takeIf { it in 2 until clusters + 2 } else null) ?: 2L
        for (i in 0 until parts) { val p = (hint / each + i) % parts; val b = sectors(fat + p, 1)
            for (k in 0 until each) { val c = p * each + k; if (c in 2 until clusters + 2 && (if (wide) int(b, k * 4) and 0x0FFFFFFF else short(b, k * 2).toLong()) == 0L && got.size < n) got += c }
            if (got.size == n) break }
        if (got.size < n) throw IOException("The card is full.")
        link(got.indices.associate { got[it] to (got.getOrNull(it + 1) ?: 0x0FFFFFFFL) }); count(-n, got.last()); return got
    }
    private fun free(l: List<Long>) { if (l.isNotEmpty()) { link(l.associateWith { 0L }); count(l.size, l.min()) } }

    /** Where each cluster goes on, in every copy of the list. */
    private fun link(to: Map<Long, Long>) { val each = if (wide) 128 else 256; fatAt = -1
        to.entries.groupBy { it.key / each }.toSortedMap().forEach { (p, l) -> val b = sectors(fat + p, 1)
            l.forEach { (c, v) -> val o = (c % each).toInt(); if (wide) int(b, o * 4, int(b, o * 4) and 0xF0000000L or v) else short(b, o * 2, (v and 0xFFFF).toInt()) }
            for (i in 0 until fats) put(fat + i * fatSize + p, b) } }

    /** The card's own count of what's free, if it keeps one. */
    private fun count(more: Int, next: Long) { if (info == 0L) return; val b = sectors(info, 1); if (int(b, 0) != 0x41615252L || int(b, 484) != 0x61417272L) return
        int(b, 488).takeIf { it <= clusters }?.let { int(b, 488, (it + more).coerceIn(0, clusters)) }; int(b, 492, next); put(info, b) }

    /** [name] as a card's short one, that nothing in [taken] has: LSDJ92~1GB. */
    private fun shortName(name: String, taken: Set<String>): ByteArray {
        fun part(s: String, n: Int) = s.uppercase().filter { it in 'A'..'Z' || it in '0'..'9' || it == '_' || it == '-' }.take(n)
        val stem = part(name.substringBeforeLast('.'), 8).ifEmpty { "FILE" }; val end = part(name.substringAfterLast('.', ""), 3).padEnd(3)
        return generateSequence(1) { it + 1 }.map { val t = "~$it"; (stem.take(8 - t.length) + t).padEnd(8) + end }.first { it !in taken }.toByteArray(Charsets.ISO_8859_1)
    }

    // ----- where things are -----

    private fun sector(cluster: Long) = data + (cluster - 2) * perCluster
    /** A folder's contents, in pieces, each with the sector it starts at. */
    private fun blocks(folder: Entry?) = if (folder == null && !wide) sequenceOf(top to sectors(top, topSectors)) else chain(folder?.start ?: topCluster, MOST_FOLDER).map { sector(it) to sectors(sector(it), perCluster) }
    /** [file]'s sectors, those next to each other together: from where, and how many. */
    private fun runs(file: Entry): List<Pair<Long, Int>> { val out = ArrayList<Pair<Long, Int>>(); var left = ((file.size + 511) / 512).toInt()
        for (c in chain(file.start, left / perCluster + 1)) { if (left <= 0) break; val n = minOf(perCluster, left); left -= n; val s = sector(c); val l = out.lastOrNull()
            if (l != null && l.first + l.second == s) out[out.lastIndex] = l.first to l.second + n else out += s to n }
        return out }

    private var fatAt = -1L; private var fatPart = ByteArray(0)
    /** The clusters of a file, in order: at most [most], so a damaged card that goes round in circles ends. */
    private fun chain(start: Long, most: Int) = sequence {
        var c = start; var n = 0; val last = if (wide) 0x0FFFFFF7L else 0xFFF7L; val limit = minOf(most.toLong(), clusters)
        while (c in 2 until last && n++ < limit) {
            yield(c)
            val each = if (wide) 128 else 256
            if (c / each >= fatSize) break
            if (fatAt != c / each) { fatPart = sectors(fat + c / each, 1); fatAt = c / each }
            c = if (wide) int(fatPart, (c % each).toInt() * 4) and 0x0FFFFFFF else short(fatPart, (c % each).toInt() * 2).toLong()
        }
    }

    private fun letter(i: Int) = if (i < 5) 1 + i * 2 else if (i < 11) 14 + (i - 5) * 2 else 28 + (i - 11) * 2
    private fun signed(b: ByteArray) = b[510] == 0x55.toByte() && b[511] == 0xAA.toByte()
    private fun short(b: ByteArray, o: Int) = (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8)
    private fun int(b: ByteArray, o: Int) = short(b, o).toLong() or (short(b, o + 2).toLong() shl 16)
    private fun short(b: ByteArray, o: Int, v: Int) { b[o] = v.toByte(); b[o + 1] = (v shr 8).toByte() }
    private fun int(b: ByteArray, o: Int, v: Long) { short(b, o, (v and 0xFFFF).toInt()); short(b, o + 2, (v shr 16 and 0xFFFF).toInt()) }

    companion object {
        const val NONE = "Can't read its SD card. Is it in?"
        const val DAMAGED = "That file is damaged."
        private const val STEP = 8; private const val MOST_FOLDER = 256; private const val MOST_FILE = 0x800000L; private const val GONE = 0xE5.toByte()
        private const val SWAP_NS = 700_000_000L
    }
}
