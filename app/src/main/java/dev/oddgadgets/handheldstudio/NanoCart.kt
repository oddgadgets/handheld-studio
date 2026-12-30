package dev.oddgadgets.handheldstudio

/**
 * nanoloop's own cartridges (one and [mono]): 512 KB of flash memory, and no bank switch like other cartridges have. They
 * show 32 KB at a time, and the lowest bit of each write goes into a line of eight that picks which. The music is in the
 * same flash as the program, written with the usual flash commands. Worked out from how nanoloop's own program (1.6.3,
 * 1.7.6, mono 1.1.1) uses it; not tried on a real cartridge yet. This one is imitated, for [MiniGb] and the tests.
 */
class NanoCart(rom: ByteArray, val mono: Boolean) {
    /** 32 pieces of 16 KB, as [MiniGb] takes them; written in place. */
    val pieces = Array(FLASH / PIECE) { ByteArray(PIECE) { -1 } }
    /** Which 32 KB shows. */
    var bank = PROGRAM; private set
    /** Told when [bank] changes. */
    var onBank: () -> Unit = {}

    // An update file is only the program; a whole cartridge is everything.
    init { val from = if (rom.size == FLASH) 0 else PROGRAM * SHOWN; for (i in 0 until minOf(rom.size, FLASH - from)) put(from + i, rom[i]) }

    fun at(a: Int): Byte = pieces[a / PIECE][a % PIECE]
    fun put(a: Int, v: Byte) { pieces[a / PIECE][a % PIECE] = v }
    fun whole() = ByteArray(FLASH) { at(it) }
    /** Switched off and on. */
    fun reset() { bits = 0; count = 0; step = 0; bank = PROGRAM; onBank() }

    private var bits = 0; private var count = 0; private var step = 0

    /** A write anywhere below 0x8000. */
    fun write(a: Int, v: Int) {
        flash(a, v)
        val was = bits; bits = (bits shl 1 or (v and 1)) and 0xFF
        if (!mono) { if (++count % 8 == 0 && bits and 7 == 0) pick(bits shr 4) }
        // The mono waits for a 1 after whole eights, and only then does what came before count.
        else if (count > 0 && count % 8 == 0 && a == 0 && v and 1 == 1) { count = 0; if (was and 0x3C == 0x28) pick((was shr 6) or (was and 2 shl 1) or (was and 1 shl 3)) }
        else count++
    }
    private fun pick(b: Int) { if (b != bank) { bank = b; onBank() } }

    private fun flash(a: Int, v: Int) {
        val one = if (mono) 0x5555 else 0x555; val two = if (mono) 0x2AAA else 0x2AA; val at = bank * SHOWN + a
        step = when {
            step == 3 -> { put(at, (at(at).toInt() and v).toByte()); 0 }
            step == 6 && v == 0x30 -> { val size = if (mono) 0x1000 else 0x10000; val from = at / size * size; for (i in from until from + size) put(i, -1); 0 }
            v == 0xAA && a == one -> if (step == 4) 5 else 1
            v == 0x55 && a == two && (step == 1 || step == 5) -> step + 1
            step == 2 && a == one && v == 0xA0 -> 3
            step == 2 && a == one && v == 0x80 -> 4
            else -> 0
        }
    }

    /** What's in one of its eight banks: for each channel which patterns (1 to 15), and whether there's a song. */
    class Bank(val patterns: List<List<Int>>, val song: Boolean) { val empty get() = !song && patterns.all { it.isEmpty() } }

    companion object {
        const val FLASH = 0x80000; const val PIECE = 0x4000; const val SHOWN = 0x8000
        /** Where the program starts (two of the sixteen), and the music (two halves of four: one is in use while the other is tidied). */
        const val PROGRAM = 2; const val MUSIC = 8
        private const val PAGE = 0x80

        fun isNano(title: String) = title == "NANOLOOP"

        /** nanoloop two, a Game Boy Advance cartridge: what it's called here, and how much of its start has its program. */
        const val TWO = "nanoloop two"; const val TWO_PROGRAM = 0x60000
        /** Its header has no name in it; the program says it further on. */
        fun isTwo(program: ByteArray): Boolean { val w = "nanoloop2".toByteArray(); return (0..program.size - w.size).any { i -> w.indices.all { program[i + it] == w[it] } } }
        /**
         * How big an Advance cartridge is, by [read]ing (address, length) on past its end: there it starts over, or nothing
         * answers and the last address is what's read. Empty flash looks like neither.
         */
        fun sizeOf(read: (Int, Int) -> ByteArray): Int { val n = 0x200
            // From where the program is: its very start could be anything's.
            val spots = listOf(0, 0x8000, 0x20000); val own = spots.map { read(it, n) }
            return generateSequence(0x100000) { it * 2 }.takeWhile { it < TWO_MOST }.firstOrNull { s ->
                val got = spots.map { read(s + it, n) }
                got.indices.all { got[it].contentEquals(own[it]) } ||
                    spots.indices.all { i -> (0 until n / 2).all { h -> val a = (s + spots[i]) / 2 + h; got[i][2 * h] == a.toByte() && got[i][2 * h + 1] == (a shr 8).toByte() } } } ?: TWO_MOST }
        private const val TWO_MOST = 0x1000000
        /** Which one its program is for, by where it sends its flash commands; null: neither. */
        fun mono(program: ByteArray): Boolean? {
            fun sends(to: Int) = (0 until program.size - 2).any { program[it] == 0xEA.toByte() && program[it + 1] == to.toByte() && program[it + 2] == (to shr 8).toByte() }
            return if (sends(0x5555) && sends(0x2AAA)) true else if (sends(0x555) && sends(0x2AA)) false else null
        }
        /** What to write to address 0, in order, to show 32 KB number [bank]. Only ones and zeros: never a flash command. */
        fun pick(bank: Int, mono: Boolean): IntArray { fun b(n: Int) = bank shr n and 1
            return if (mono) intArrayOf(b(1), b(0), 1, 0, 1, 0, b(2), b(3), 1) else intArrayOf(b(3), b(2), b(1), b(0), 0, 0, 0, 0) }

        /**
         * The eight banks in a [whole] cartridge. A page of 128 bytes starts with what it is (AE a pattern, AB a song of four
         * pages, A0 cleared, 80 to 9F replaced), then channel × 16 + pattern, then the bank; a later page replaces an earlier one.
         */
        fun banks(whole: ByteArray): List<Bank> {
            require(whole.size == FLASH)
            fun u(a: Int) = whole[a].toInt() and 0xFF
            // The fullest of a half's four says which half is in use; the first when they're the same.
            fun full(half: Int) = (0 until 4).maxOf { k -> val at = (half + k) * SHOWN; var p = PAGE; var n = 0
                while (p < SHOWN) { when (u(at + p)) { 0xAE, 0xA0 -> n++; 0xAB -> { n += 4; p += 3 * PAGE } }; p += PAGE }; n }
            val half = if (full(MUSIC + 4) > full(MUSIC)) MUSIC + 4 else MUSIC
            val got = Array(8) { IntArray(64) }
            for (k in 0 until 4) { val at = (half + k) * SHOWN; var p = PAGE
                while (p < SHOWN) { val kind = u(at + p)
                    if (kind == 0xAE || kind == 0xAB || kind == 0xA0) got[u(at + p + 2) and 7][u(at + p + 1) and 63] = if (kind == 0xA0) 0 else kind
                    if (kind == 0xAB) p += 3 * PAGE
                    p += PAGE } }
            return got.map { b -> Bank(List(4) { c -> (1..15).filter { b[c * 16 + it] == 0xAE } }, b.any { it == 0xAB }) }
        }
    }
}
