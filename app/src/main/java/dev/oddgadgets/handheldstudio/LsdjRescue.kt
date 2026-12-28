package dev.oddgadgets.handheldstudio

/**
 * What can still be had from an LSDj save that went wrong (a dying battery, a pulled cartridge) or whose songs were
 * deleted: LSDj only marks a deleted song's blocks as free, so it's there until something is saved over it. Nothing
 * here writes to the save.
 */
internal object LsdjRescue {
    /** A song found: a [whole] one that was deleted, or one in slot [slot] of which only [read] (0..1) could be read. */
    class Found(val song: LsdjSave.SongFile, val slot: Int?, val blocks: List<Int>, val read: Float) { val whole get() = read == 1f }

    private val MARKS = intArrayOf(0x1E78, 0x3E80, 0x7FF0)
    private fun marked(s: ByteArray, m: Int) = s[m] == 'r'.code.toByte() && s[m + 1] == 'b'.code.toByte()
    private const val FORMAT = 0x7FFF

    /** The songs in [save] that its own list leaves out: damaged ones by slot, then deleted ones. */
    fun found(save: LsdjSave): List<Found> {
        val good = save.songs; val slots = good.map { it.slot }.toSet()
        val songs = good.map { save.file(it.slot).song } + save.bytes.copyOfRange(0, LsdjSave.SONG)
        // LSDj goes by a song's format number to bring old ones up to date: a rescued one has the others'.
        val format = songs.firstOrNull { LsdjSave.songLooksRight(it) }?.get(FORMAT) ?: 0
        val hurt = (0 until LsdjSave.SLOTS).filter { it !in slots }.mapNotNull { damaged(save, it, format) }
        val taken = good.flatMap { it.blocks }.toSet(); val seen = songs.toMutableList()
        val gone = (1..LsdjSave.BLOCKS).filter { save.owner(it) == null && it !in taken }.mapNotNull { b ->
            val (song, blocks) = runCatching { LsdjSave.unpack(save.bytes, LsdjSave.at(b), follow = true, firstBlock = b) }.getOrNull() ?: return@mapNotNull null
            if (!LsdjSave.songLooksRight(song) || seen.any { it.contentEquals(song) }) null else { seen += song; song to blocks } }
        // Its name may still be there; which one it is shows only when there's one of each.
        val names = (0 until LsdjSave.SLOTS).filter { s -> save.name(s).isNotBlank() && (1..LsdjSave.BLOCKS).none { save.owner(it) == s } }.map { save.name(it) }
        return hurt + gone.mapIndexed { i, (song, blocks) ->
            Found(LsdjSave.SongFile(if (gone.size == 1 && names.size == 1) names[0] else "LOST ${i + 1}", 0, song), null, blocks, 1f) }
    }

    /**
     * What's readable of slot [slot]'s song. Every block unpacks by itself, so only the damaged one is lost: the blocks
     * before it go at the song's start, those after it at its end, and LSDj's empty values fill the gap.
     */
    private fun damaged(save: LsdjSave, slot: Int, format: Byte): Found? {
        val mine = (1..LsdjSave.BLOCKS).filter { save.owner(it) == slot }; if (mine.isEmpty()) return null
        // LSDj fills free blocks from low to high, so that's their order, whatever a damaged one says comes next.
        val pieces = mine.map { LsdjSave.block(save.bytes, LsdjSave.at(it)) }
        var best: Triple<Int, Int, ByteArray>? = null
        for (k in pieces.indices) {
            val song = blank(format); val head = pieces.take(k).fold(ByteArray(0)) { a, b -> a + b.bytes }; val tail = pieces.drop(k + 1).fold(ByteArray(0)) { a, b -> a + b.bytes }
            if (head.size + tail.size > LsdjSave.SONG) continue
            head.copyInto(song); tail.copyInto(song, LsdjSave.SONG - tail.size)
            // The right one has LSDj's marks where they belong; a block that didn't end by going to the next is the likelier one.
            val right = MARKS.count { m -> (m + 2 <= head.size || m >= LsdjSave.SONG - tail.size) && marked(song, m) }
            val wrong = MARKS.count { m -> (m + 2 <= head.size || m >= LsdjSave.SONG - tail.size) && !marked(song, m) }
            val score = 4 * (right - wrong) + if (pieces[k].next != (mine.getOrNull(k + 1) ?: LsdjSave.END)) 2 else 0
            if (best == null || score > best.first) best = Triple(score, head.size + tail.size, song)
        }
        val (_, read, song) = best ?: return null
        if (read == 0) return null
        for (m in MARKS) { song[m] = 'r'.code.toByte(); song[m + 1] = 'b'.code.toByte() }
        return Found(LsdjSave.SongFile(save.name(slot), save.version(slot), song), slot, mine, (read.toFloat() / LsdjSave.SONG).coerceAtMost(0.99f))
    }

    /** An empty song, as liblsdj lays one out: no chains, no phrases, no instruments picked. */
    fun blank(format: Byte = 0): ByteArray {
        val s = ByteArray(LsdjSave.SONG); fun none(from: Int, n: Int) = s.fill(0xFF.toByte(), from, from + n)
        none(0x0FF0, 0x40); none(0x1290, 0x400); none(0x2080, 0x800); none(0x7000, 0xFF0)
        for (k in 0 until 0x20) { s[0x1090 + k * 16] = 6; s[0x1091 + k * 16] = 6 }
        for (k in 0 until 0x40) LsdjSave.DEFAULT_INSTRUMENT.copyInto(s, 0x3081 + k * 16)   // as it's packed: from the second byte on
        for (k in 0 until 0x100) LsdjSave.DEFAULT_WAVE.copyInto(s, 0x6000 + k * 16)
        s[0x3FB4] = 128.toByte(); s[FORMAT] = format
        for (m in MARKS) { s[m] = 'r'.code.toByte(); s[m + 1] = 'b'.code.toByte() }
        return s
    }

    /**
     * A save LSDj's mark is gone from, or that's cut off or too long, put right as far as it can be: a copy, with the
     * songs that read as they were and the rest for [found]. Null when nothing of LSDj's is in it.
     */
    fun repair(data: ByteArray): LsdjSave? {
        if (data.size < LsdjSave.BLOCK || data.size > 4 * LsdjSave.SIZE) return null
        val b = data.copyOf(LsdjSave.SIZE)
        if (LsdjSave.looksLike(b)) return LsdjSave(b)
        b[LsdjSave.INIT] = 'j'.code.toByte(); b[LsdjSave.INIT + 1] = 'k'.code.toByte()
        // Blocks nobody could own are free ones; so are all of them when the list itself isn't there (cut off, or wiped:
        // then slot 1 owns everything).
        val list = data.size >= LsdjSave.BAT + LsdjSave.BLOCKS && (1..LsdjSave.BLOCKS).any { b[LsdjSave.BAT + it - 1] != 0.toByte() }
        val none = 0xFF.toByte()
        for (i in 0 until LsdjSave.BLOCKS) if ((b[LsdjSave.BAT + i].toInt() and 0xFF) >= LsdjSave.SLOTS || !list) b[LsdjSave.BAT + i] = none
        if ((b[LsdjSave.ACTIVE].toInt() and 0xFF) >= LsdjSave.SLOTS || !list) b[LsdjSave.ACTIVE] = none
        val working = b.copyOfRange(0, LsdjSave.SONG); val open = MARKS.count { marked(working, it) } >= 2
        if (!open) blank().copyInto(b)
        var s = LsdjSave(b)
        // Without a list there's no telling which were deleted: all of them are listed again.
        if (!list) found(s).filter { it.whole }.forEachIndexed { i, f -> s = s.again(f.blocks, "SONG ${i + 1}") ?: s }
        return s.takeIf { open || s.songs.any { LsdjSave.songLooksRight(s.file(it.slot).song) } || found(s).any { it.whole } }
    }
}
