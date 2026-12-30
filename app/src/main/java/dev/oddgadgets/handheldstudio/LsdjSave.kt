package dev.oddgadgets.handheldstudio

import java.io.IOException

/**
 * LSDj's 128 KB save: the song being worked on (uncompressed, 0x0000–0x7FFF), a header at 0x8000 (32 song names of
 * 8 bytes, their versions, "jk", the open song, which song owns each block) and 191 blocks of 512 bytes from 0x8200
 * holding up to 32 packed songs. Layout and packing as in liblsdj (MIT, Stijn Frishert), not checked against a cart
 * yet. Edits only ever touch free blocks and the header, so the songs already there stay byte for byte as LSDj wrote them.
 */
class LsdjSave(bytes: ByteArray) {
    val bytes: ByteArray = bytes.copyOf()

    /** A song in the save: [slot] 0–31, its [blocks] (1-based, in the order they're read). */
    class Song(val slot: Int, val name: String, val version: Int, val blocks: List<Int>)

    /** A song file (.lsdsng): name, version and the song itself (0x8000 bytes). */
    class SongFile(override val name: String, val version: Int, val song: ByteArray) : Tune {
        override val program get() = PROGRAM
        override val scores get() = Score.entries
        override fun named(name: String) = SongFile(name, version, song)
        override val key by lazy { tuneKey(byteArrayOf(version.toByte()), song) }
        /** The .lsdsng bytes: 8 name bytes, the version, the song packed into blocks numbered from 1. */
        override fun bytes(): ByteArray {
            val blocks = pack(song, (1..MAX_FILE_BLOCKS).toList()) ?: throw IOException("That song is too big.")
            return nameBytes(name) + byteArrayOf(version.toByte()) + blocks.fold(ByteArray(0)) { a, b -> a + b }
        }
        override val fileName get() = "${name.trim().ifEmpty { "SONG" }}.lsdsng"
    }

    /** One block unpacked, and the block it says comes [next]: [END] after the last, -1 when it runs off its end (damaged). */
    class Piece(val bytes: ByteArray, val next: Int)

    val valid get() = looksLike(bytes)
    val activeSlot get() = (bytes[ACTIVE].toInt() and 0xFF).takeIf { it < SLOTS }
    val freeBlocks get() = (0 until BLOCKS).count { owner(it + 1) == null }
    fun owner(block: Int) = (bytes[BAT + block - 1].toInt() and 0xFF).takeIf { it < SLOTS }
    fun name(slot: Int) = nameOf(bytes, NAMES + slot * NAME)
    fun version(slot: Int) = bytes[VERSIONS + slot].toInt() and 0xFF

    /** The songs kept in the save, by slot. One that can't be unpacked is left out ([LsdjRescue] finds what's left of it). */
    val songs: List<Song> by lazy {
        (0 until SLOTS).mapNotNull { s -> runCatching { chain(s)?.let { Song(s, name(s), version(s), it.second) } }.getOrNull() }
    }

    /** The open song's name, if it was loaded from a slot. */
    val workingName get() = activeSlot?.let { name(it) }

    /** The song being worked on, as a file. */
    fun working() = SongFile(workingName ?: "WORKING", activeSlot?.let { version(it) } ?: 0, bytes.copyOfRange(0, SONG))

    /** Slot [slot]'s song as a file. */
    fun file(slot: Int): SongFile {
        val (song, _) = chain(slot) ?: throw IOException("Nothing in slot ${slot + 1}.")
        return SongFile(name(slot), version(slot), song)
    }

    private fun chain(slot: Int): Pair<ByteArray, List<Int>>? {
        val first = (1..BLOCKS).firstOrNull { owner(it) == slot } ?: return null
        return unpack(bytes, at(first), follow = true, firstBlock = first)
    }

    /**
     * A copy with [file] in the first free slot, packed into the lowest free blocks. Returns the new save and the
     * byte ranges that changed (blocks first, the header last), or null when there's no room.
     */
    fun with(file: SongFile): Pair<LsdjSave, List<IntRange>>? {
        val slot = (0 until SLOTS).firstOrNull { s -> (1..BLOCKS).none { owner(it) == s } } ?: return null
        val free = (1..BLOCKS).filter { owner(it) == null }
        val packed = pack(file.song, free) ?: return null
        val out = bytes.copyOf()
        val ranges = ArrayList<IntRange>()
        packed.forEachIndexed { i, b ->
            val at = at(free[i])
            b.copyInto(out, at); out[BAT + free[i] - 1] = slot.toByte()
            ranges += at until at + BLOCK
        }
        nameBytes(file.name).copyInto(out, NAMES + slot * NAME)
        out[VERSIONS + slot] = file.version.toByte()
        ranges += HEADER until FIRST
        return LsdjSave(out) to ranges
    }

    /**
     * A copy with the deleted song in [blocks] listed again, as [name]: they're still in their places, so only the header
     * changes and no other deleted song is saved over. Null when a block has been taken since, or every slot is.
     */
    fun again(blocks: List<Int>, name: String): LsdjSave? {
        if (blocks.any { owner(it) != null }) return null
        val slot = (0 until SLOTS).firstOrNull { s -> (1..BLOCKS).none { owner(it) == s } } ?: return null
        val out = bytes.copyOf()
        for (b in blocks) out[BAT + b - 1] = slot.toByte()
        nameBytes(name).copyInto(out, NAMES + slot * NAME); out[VERSIONS + slot] = 0
        return LsdjSave(out)
    }

    /** A copy with slot [slot] called [name]. Only the header changes, as with [moved]. */
    fun named(slot: Int, name: String) = LsdjSave(bytes.copyOf().also { nameBytes(name).copyInto(it, NAMES + slot * NAME) })

    /** A copy with [slot]'s song and the one [by] places further in the list changing places; null at the end of it. */
    fun moved(slot: Int, by: Int): LsdjSave? {
        val other = songs.getOrNull(songs.indexOfFirst { it.slot == slot }.also { if (it < 0) return null } + by)?.slot ?: return null
        fun swap(s: Int) = when (s) { slot -> other; other -> slot; else -> s }
        val out = bytes.copyOf()
        for (at in (BAT until BAT + BLOCKS) + ACTIVE) out[at] = swap(bytes[at].toInt() and 0xFF).toByte()
        for ((from, to) in listOf(slot to other, other to slot)) { bytes.copyInto(out, NAMES + to * NAME, NAMES + from * NAME, NAMES + from * NAME + NAME); out[VERSIONS + to] = bytes[VERSIONS + from] }
        return LsdjSave(out)
    }

    /** A copy without slot [slot]: its blocks freed, its name cleared. Only the header changes. */
    fun without(slot: Int): LsdjSave {
        val out = bytes.copyOf()
        for (b in 1..BLOCKS) if (owner(b) == slot) out[BAT + b - 1] = 0xFF.toByte()
        ByteArray(NAME).copyInto(out, NAMES + slot * NAME)
        out[VERSIONS + slot] = 0
        if (activeSlot == slot) out[ACTIVE] = 0xFF.toByte()
        return LsdjSave(out)
    }

    companion object {
        const val SIZE = 0x20000
        const val SONG = 0x8000
        const val HEADER = 0x8000
        const val NAMES = 0x8000
        /** What its songs say they were made with. */
        const val PROGRAM = "LSDj"
        const val NAME = 8
        const val VERSIONS = 0x8100
        const val INIT = 0x813E
        /** Where a song says "rb". */
        val SONG_MARKS = listOf(0x1E78, 0x3E80, 0x7FF0)
        const val ACTIVE = 0x8140
        const val BAT = 0x8141
        const val FIRST = 0x8200
        const val BLOCK = 0x200
        const val BLOCKS = 191
        const val SLOTS = 32
        private const val MAX_FILE_BLOCKS = BLOCKS
        private const val RLE = 0xC0
        private const val SPECIAL = 0xE0
        private const val WAVE = 0xF0
        private const val INSTRUMENT = 0xF1
        const val END = 0xFF
        val DEFAULT_WAVE = bytesOf(0x8E, 0xCD, 0xCC, 0xBB, 0xAA, 0xA9, 0x99, 0x88, 0x87, 0x76, 0x66, 0x55, 0x54, 0x43, 0x32, 0x31)
        val DEFAULT_INSTRUMENT = bytesOf(0xA8, 0, 0, 0xFF, 0, 0, 3, 0, 0, 0xD0, 0, 0, 0, 0xF3, 0, 0)
        private fun bytesOf(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

        /** An LSDj save: the right size and "jk" where LSDj marks it. */
        fun looksLike(b: ByteArray) = b.size == SIZE && b[INIT] == 'j'.code.toByte() && b[INIT + 1] == 'k'.code.toByte()

        /** A cartridge or ROM title that's LSDj ("LSDj-v9.4.2"…). */
        fun isLsdj(title: String) = title.startsWith("LSDj")

        /** A song looks like LSDj's: "rb" at one of its three marks. */
        fun songLooksRight(song: ByteArray) = song.size == SONG && SONG_MARKS.any { song[it] == 'r'.code.toByte() && song[it + 1] == 'b'.code.toByte() }

        /** Reads a .lsdsng file. */
        fun readFile(b: ByteArray): SongFile {
            if (b.size < NAME + 1 + 3) throw IOException("That isn't an LSDj song.")
            val (song, _) = runCatching { unpack(b, NAME + 1, follow = false, firstBlock = 1) }.getOrNull() ?: throw IOException("That isn't an LSDj song.")
            if (!songLooksRight(song)) throw IOException("That isn't an LSDj song.")
            return SongFile(nameOf(b, 0), b[NAME].toInt() and 0xFF, song)
        }

        /** An empty LSDj save (no songs), with [working] as the open song. For tests and starting fresh. */
        fun empty(working: ByteArray = ByteArray(SONG)): LsdjSave {
            val b = ByteArray(SIZE)
            working.copyInto(b, 0, 0, SONG)
            b[INIT] = 'j'.code.toByte(); b[INIT + 1] = 'k'.code.toByte(); b[ACTIVE] = 0xFF.toByte()
            for (i in 0 until BLOCKS) b[BAT + i] = 0xFF.toByte()
            return LsdjSave(b)
        }

        private fun nameOf(b: ByteArray, at: Int) = String(CharArray(NAME) { (b[at + it].toInt() and 0xFF).toChar() }).substringBefore('\u0000').trimEnd()

        /** A name as LSDj keeps it: 8 bytes, capitals, digits, x and spaces, zero-padded. */
        fun nameBytes(name: String): ByteArray {
            val n = name.uppercase().map { if (it in 'A'..'Z' || it in '0'..'9' || it == ' ') it else 'X' }.take(NAME)
            return ByteArray(NAME) { if (it < n.size) n[it].code.toByte() else 0 }
        }

        /**
         * Unpacks a song starting at [start]. [follow]: block jumps say which block comes next (in a save, 1-based from
         * [FIRST]); otherwise the next block is simply the next 512 bytes (a .lsdsng). Returns the song and the blocks read.
         */
        fun unpack(b: ByteArray, start: Int, follow: Boolean, firstBlock: Int): Pair<ByteArray, List<Int>> {
            val out = ByteArray(SONG); var o = 0; var at = start; val blocks = arrayListOf(firstBlock)
            while (true) {
                val p = block(b, at)
                if (o + p.bytes.size > SONG) throw IOException("Song too long.")
                p.bytes.copyInto(out, o); o += p.bytes.size
                if (p.next == END) break
                if (p.next < 0) throw IOException("Song runs off its block.")
                if (blocks.size > BLOCKS) throw IOException("Song blocks go round in a circle.")
                if (follow && p.next !in 1..BLOCKS) throw IOException("Bad block ${p.next}.")
                at = if (follow) at(p.next) else at + BLOCK
                blocks += if (follow) p.next else blocks.last() + 1
            }
            if (o != SONG) throw IOException("Song is ${o} bytes, not $SONG.")
            return out to blocks
        }

        /** Where block [n] (1-based) is in a save. */
        fun at(n: Int) = FIRST + (n - 1) * BLOCK

        /** Unpacks the block at [start] by itself: no run ever goes on into the next one. */
        fun block(b: ByteArray, start: Int): Piece {
            val out = java.io.ByteArrayOutputStream(); var p = start; val end = minOf(b.size, start + BLOCK)
            fun next(): Int = if (p >= end) -1 else b[p++].toInt() and 0xFF
            while (out.size() <= SONG) {
                when (val c = next()) {
                    -1 -> break
                    RLE -> { val v = next(); if (v < 0) break; if (v == RLE) out.write(RLE) else { val n = next(); if (n < 0) break; repeat(n) { out.write(v) } } }
                    SPECIAL -> when (val s = next()) {
                        -1 -> break
                        SPECIAL -> out.write(SPECIAL)
                        WAVE, INSTRUMENT -> { val n = next(); if (n < 0) break; repeat(n) { out.write(if (s == WAVE) DEFAULT_WAVE else DEFAULT_INSTRUMENT, 0, 16) } }
                        else -> return Piece(out.toByteArray(), s)
                    }
                    else -> out.write(c)
                }
            }
            return Piece(out.toByteArray(), -1)
        }

        /**
         * Packs a song (0x8000 bytes) the way liblsdj does: runs of the default wave / instrument, runs of 4+ equal bytes,
         * C0 and E0 escaped; a block ends with a jump to the next number in [numbers] (block k is numbers[k]).
         * Null when it needs more blocks than [numbers] has.
         */
        fun pack(song: ByteArray, numbers: List<Int>): List<ByteArray>? {
            require(song.size == SONG)
            val blocks = ArrayList<ByteArray>()
            var cur = ByteArray(BLOCK); var n = 0
            fun same(at: Int, pat: ByteArray) = at + pat.size <= SONG && (pat.indices).all { song[at + it] == pat[it] }
            var p = 0
            while (p < SONG) {
                val ev: ByteArray; val adv: Int
                when {
                    same(p, DEFAULT_WAVE) -> { var k = 0; while (k < 255 && same(p + k * 16, DEFAULT_WAVE)) k++; ev = bytesOf(SPECIAL, WAVE, k); adv = k * 16 }
                    same(p, DEFAULT_INSTRUMENT) -> { var k = 0; while (k < 255 && same(p + k * 16, DEFAULT_INSTRUMENT)) k++; ev = bytesOf(SPECIAL, INSTRUMENT, k); adv = k * 16 }
                    (song[p].toInt() and 0xFF) == RLE -> { ev = bytesOf(RLE, RLE); adv = 1 }
                    (song[p].toInt() and 0xFF) == SPECIAL -> { ev = bytesOf(SPECIAL, SPECIAL); adv = 1 }
                    else -> {
                        var r = 1; while (r < 255 && p + r < SONG && song[p + r] == song[p]) r++
                        if (r >= 4) { ev = bytesOf(RLE, song[p].toInt() and 0xFF, r); adv = r } else { ev = byteArrayOf(song[p]); adv = 1 }
                    }
                }
                if (n + ev.size + 2 >= BLOCK) {
                    if (blocks.size + 1 >= numbers.size) return null
                    cur[n] = SPECIAL.toByte(); cur[n + 1] = numbers[blocks.size + 1].toByte()
                    blocks += cur; cur = ByteArray(BLOCK); n = 0
                }
                ev.copyInto(cur, n); n += ev.size; p += adv
            }
            if (blocks.size >= numbers.size) return null
            cur[n] = SPECIAL.toByte(); cur[n + 1] = END.toByte()
            blocks += cur
            return blocks
        }
    }
}
