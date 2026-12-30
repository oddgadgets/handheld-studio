package dev.oddgadgets.handheldstudio

/**
 * Carillon Editor's save (Aleksi Eeben, 2000): its first 16 KB are the player with the music in it, made to be called at fixed places as its manual
 * says, and the next 16 KB the same for its samples. So it only needs a few lines of code around it to be a GBS file ([GbsSong]), which other players know too.
 */
object Carillon {
    const val NAME = "Carillon"
    private const val BANK = 0x4000
    /** In the music bank: which block each of the 256 steps plays ($50 and up; 0 and then a step: on from there), and the blocks' notes. */
    private const val ORDER = 0xF00; private const val BLOCKS = 0x1000; private const val BLOCK = 0x100; private const val FIRST = 0x50
    private const val SAMPLES = BANK + 0x100
    /** Where its eight songs begin in the order. */
    private val STARTS = intArrayOf(0x00, 0x80, 0x40, 0xC0, 0x20, 0x60, 0xA0, 0xE0)
    private val MARK = "CARILLON PLAYER".toByteArray(); private const val MARK_AT = 0x0F
    /** The code around it: a page right under the music bank. */
    private const val PAGE = 0x100; private const val LOAD = BANK - PAGE; private const val PLAY = LOAD + 0x20; private const val WAIT = LOAD + 0x70; private const val WHICH = LOAD + 0x80

    /** Whether [title], from a cartridge, is its editor's. */
    fun isEditor(title: String) = title.startsWith("CARILLON EDITOR")
    fun looksLike(d: ByteArray) = d.size >= BANK && marked(d, MARK_AT)
    /** Whether [gbs] was made here. */
    fun made(gbs: ByteArray) = marked(gbs, GbsSong.DATA + PAGE + MARK_AT) && (gbs[6].toInt() and 255 or (gbs[7].toInt() and 255 shl 8)) == LOAD
    private fun marked(d: ByteArray, at: Int) = d.size >= at + MARK.size && MARK.indices.all { d[at + it] == MARK[it] }

    /** Which of the eight have notes. One that begins inside another isn't one: that other song is just longer. */
    fun songs(d: ByteArray): List<Int> {
        fun step(n: Int) = d[ORDER + n].toInt() and 255
        val taken = BooleanArray(256)
        return STARTS.indices.sortedBy { STARTS[it] }.filter { n ->
            if (taken[STARTS[n]]) return@filter false
            var at = STARTS[n]; var notes = false
            while (at < 256 && step(at) >= FIRST) { taken[at] = true; val b = BLOCKS + (step(at) - FIRST) * BLOCK; notes = notes || b + BLOCK <= BANK && (b until b + BLOCK).any { d[it].toInt() != 0 }; at++ }
            notes }.sorted()
    }

    /** The save [d] as a GBS file called [name]; null when it's none of Carillon's, or has no song. */
    fun read(d: ByteArray, name: String): GbsSong? {
        if (!looksLike(d)) return null
        val songs = songs(d).ifEmpty { return null }
        val samples = d.size >= 2 * BANK && (SAMPLES until 2 * BANK).any { d[it].toInt() != 0 }
        val out = ByteArray(GbsSong.DATA + PAGE + if (samples) 2 * BANK else BANK)
        fun low(v: Int) = v and 255
        fun high(v: Int) = v shr 8
        fun put(at: Int, vararg v: Int) = v.forEachIndexed { i, b -> out[at + i] = b.toByte() }
        fun code(at: Int, vararg v: Int) = put(GbsSong.DATA + at - LOAD, *v)
        "GBS".toByteArray().copyInto(out); put(3, 1, songs.size, 1, low(LOAD), high(LOAD), low(LOAD), high(LOAD), low(PLAY), high(PLAY), 0xFE, 0xDF)
        // Song A of ours: bank 1, Initialize, MusicStart, SongSelect.
        code(LOAD, 0xC6, low(WHICH), 0x6F, 0x26, high(WHICH), 0x7E, 0xF5, 0x3E, 1, 0xEA, 0, 0x20, 0xCD, 0x00, 0x40, 0xCD, 0x03, 0x40, 0xF1, 0xC3, 0x0C, 0x40)
        // Each frame MusicUpdate, and with samples four times SampleUpdate, at the lines of the screen its manual gives.
        val play = ArrayList<Int>()
        fun line(n: Int, bank: Int) { play += listOf(0x0E, n, 0xCD, low(WAIT), high(WAIT), 0x3E, bank, 0xEA, 0, 0x20) }
        if (samples) line(0x08, 1) else play += listOf(0x3E, 1, 0xEA, 0, 0x20)
        play += listOf(0xCD, 0x00, 0x41)
        if (samples) for (n in intArrayOf(0x10, 0x36, 0x5D, 0x83)) { line(n, 2); play += listOf(0xCD, 0x00, 0x40) }
        code(PLAY, *play.toIntArray(), 0xC9)
        code(WAIT, 0xF0, 0x44, 0xB9, 0x20, 0xFB, 0xC9)
        code(WHICH, *songs.toIntArray())
        d.copyInto(out, GbsSong.DATA + PAGE, 0, out.size - GbsSong.DATA - PAGE)
        return GbsSong.read(out, name)
    }
}
