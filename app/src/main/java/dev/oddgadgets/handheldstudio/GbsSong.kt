package dev.oddgadgets.handheldstudio

/**
 * Song [number] of a GBS file: the music of a Game Boy game or a homebrew tool with the code that plays it, taken out of its cartridge. It gets
 * a made-up cartridge of its own here ([cartridge]) and runs on [MiniGb]. The format is as gbsplay (Tobias Diedrich and Christian Garbs) reads it.
 */
class GbsSong private constructor(private val data: ByteArray, val number: Int) : Tune {
    private fun byte(at: Int) = data[at].toInt() and 255
    private fun word(at: Int) = byte(at) or (byte(at + 1) shl 8)
    val count get() = byte(4)
    private val load get() = word(6)
    private val timer get() = byte(15)
    override val program get() = PROGRAM
    override val title get() = text(TITLE) ?: ""
    override val by get() = text(0x30)
    override val name get() = if (count > 1) "$title $number" else title
    override val fileName get() = "${title.ifEmpty { "Song" }}.$ENDING"
    override fun bytes() = data
    /** Whatever it's called now. */
    override fun same(file: ByteArray) = file.size == data.size && looksLike(file) && plain(file).contentEquals(plain(data))
    override fun named(name: String): GbsSong { val b = data.copyOf(); val t = fit(name); for (i in 0 until TEXT) b[TITLE + i] = t.getOrElse(i) { 0 }; return GbsSong(b, number) }
    override val key by lazy { tuneKey(plain(data), byteArrayOf(number.toByte())) }
    override val all: List<Tune> get() = (1..count).map { GbsSong(data, it) }
    override fun player(): TunePlayer = ChipTune(GbRecorder({ apart, _ -> GbConsole(console(apart)) }), name)

    /** One of its three texts; none when it's empty or "<?>", as they write what they don't know. */
    private fun text(at: Int): String? { val b = data.copyOfRange(at, at + TEXT).takeWhile { it.toInt() != 0 }.toByteArray()
        val s = String(b, Charsets.UTF_8).let { if ('\uFFFD' in it) String(b, Charsets.ISO_8859_1) else it }
        return s.filter { !it.isISOControl() }.trim().takeIf { it.isNotEmpty() && it != "<?>" } }

    internal fun console(apart: Boolean = false): MiniGb { val rom = cartridge(); val color = timer and 0x80 != 0 || (DATA until data.size - 1).any { byte(it) == 0xE0 && byte(it + 1) == 0x70 }
        return MiniGb(rom.size / BANK, MiniGb.GBS, superGb = false, color = color) { n -> rom.copyOfRange(n * BANK, (n + 1) * BANK) }.also { gb -> gb.apu = GbApu(GbRecorder.RATE, color).also { it.apart = apart } } }

    /** Its code where it wants to be, and under it what starts the song and then calls its player each time the screen or the timer says so. */
    private fun cartridge(): ByteArray {
        val rom = ByteArray((load + data.size - DATA + BANK - 1) / BANK * BANK); data.copyInto(rom, load, DATA)
        fun put(at: Int, vararg v: Int) { v.forEachIndexed { i, b -> rom[at + i] = b.toByte() } }
        fun low(v: Int) = v and 255
        fun high(v: Int) = v shr 8
        val play = word(10); val stack = word(12)
        for (n in 0 until 8) (load + 8 * n).let { put(8 * n, 0xC3, low(it), high(it)) }
        for (n in 0 until 5) put(0x40 + 8 * n, 0xD9)
        // Some take both: the screen's turn is theirs and the player's, the timer's is their own.
        val both = timer and 0x78 == 0x40
        if (both) { put(0x40, 0xCD, low(load + 0x40), high(load + 0x40), 0xCD, low(play), high(play), 0xD9); put(0x50, 0xCD, low(load + 0x48), high(load + 0x48), 0xD9) }
        val code = ArrayList<Int>(); fun add(vararg v: Int) { v.forEach { code += it } }
        fun set(register: Int, v: Int) = add(0x3E, v, 0xE0, register)
        add(0xF3, 0x31, low(stack), high(stack))
        if (timer and 0x80 != 0) { set(0x4D, 1); add(0x10, 0) }
        set(0x26, 0x80); set(0x25, 0xFF); set(0x24, 0x77); set(0x06, byte(14)); set(0x07, timer and 7)
        add(0x01, 0, 0, 0x11, 0, 0, 0x21, 0, 0, 0x3E, number - 1, 0xCD, byte(8), byte(9))
        val again = code.size
        // Some turn the screen or the interrupts off, which would be the end of it.
        set(0x40, 0x91); set(0xFF, if (both) 5 else if (timer and 4 != 0) 4 else 1); add(0xFB, 0x76, 0)
        if (!both) add(0xCD, low(play), high(play))
        add(0x18, again - code.size - 2)
        put(START, *code.toIntArray()); put(0x100, 0xC3, START, 0)
        return rom
    }

    companion object {
        const val ENDING = "gbs"; const val PROGRAM = "GBS"
        /** How long its texts can be. */
        const val TEXT = 32
        private const val TITLE = 0x10; private const val DATA = 0x70; private const val START = 0x68; private const val BANK = 0x4000
        fun looksLike(d: ByteArray): Boolean { fun w(at: Int) = (d[at].toInt() and 255) or (d[at + 1].toInt() and 255 shl 8)
            return d.size > DATA && d[0] == 'G'.code.toByte() && d[1] == 'B'.code.toByte() && d[2] == 'S'.code.toByte() && d[3].toInt() == 1 && d[4].toInt() != 0 && w(6) in 0x103..0x7FFF && w(8) in 0x103..0x7FFF && w(10) < 0x8000 && d.size < 0x400000 }
        /** The file [data], at the song it says to begin with; called [stem] when it has no title. */
        fun read(data: ByteArray, stem: String): GbsSong? { if (!looksLike(data)) return null
            val s = GbsSong(data, (data[5].toInt() and 255).coerceIn(1, data[4].toInt() and 255)); return if (s.title.isEmpty()) s.named(stem) else s }
        private fun plain(d: ByteArray) = d.copyOf().also { it.fill(0, TITLE, TITLE + TEXT) }
        /** As much of [s] as fits, never half a letter. */
        private fun fit(s: String): ByteArray { var t = s.trim(); while (t.toByteArray().size > TEXT) t = t.dropLast(1); return t.toByteArray() }
    }
}
