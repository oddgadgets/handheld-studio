package dev.oddgadgets.handheldstudio

/**
 * A VGM file for the Game Boy: everything that was written to its sound chip, with the time between in samples of 1/44100 s. Furnace, DefleMask and others
 * make them. Read as its specification says (https://vgmrips.net/wiki/VGM_Specification); also packed (.vgz). Files for other chips are left alone.
 */
class VgmSong private constructor(private val data: ByteArray, private val log: Log, private val tags: List<String>) : Tune {
    /** What's written when: [at] in samples, [what] the register and the value; [end] of it all, and where it goes on from ([loopAt], [loopFrom] in [at]), or -1. */
    private class Log(val at: IntArray, val what: IntArray, val end: Int, val loopAt: Int, val loopFrom: Int)
    override val program get() = PROGRAM
    override val scores get() = Score.entries
    override val name get() = tag(0) ?: ""
    override val by get() = tag(6)
    override val album get() = tag(2)
    private fun tag(n: Int) = tags.getOrNull(n)?.trim()?.ifEmpty { null } ?: tags.getOrNull(n + 1)?.trim()?.ifEmpty { null }
    override val seconds get() = log.end / RATE
    override val fileName get() = "${name.ifEmpty { "Song" }}.$ENDING"
    override fun bytes() = data
    override val key by lazy { val b = java.nio.ByteBuffer.allocate(8 * log.at.size + 8); for (i in log.at.indices) b.putInt(log.at[i]).putInt(log.what[i]); tuneKey(b.putInt(log.end).putInt(log.loopAt).array()) }
    /** Whatever it's called now. */
    override fun same(file: ByteArray) = read(file, "")?.key == key
    override fun named(name: String): VgmSong = named(data, List(TAGS) { n -> when (n) { 0 -> name.trim(); 1 -> ""; else -> tags.getOrElse(n) { "" } } })
    override fun player(): TunePlayer = ChipTune.of(this, RATE, seconds to (log.loopAt >= 0), 120, ticks = if (word(data, 0x24) == 50) 50.0 else ChipSource.SCREEN) { Player(it) }

    /** Called once a sample. */
    private inner class Player(private val chip: (Int, Int) -> Unit) : ChipDriver {
        private var i = 0; private var t = 0
        override var done = false; private set
        override val begins: Int? get() = null
        override fun start() { chip(0x26, 0x80); chip(0x25, 0xFF); chip(0x24, 0x77) }
        override fun tick() {
            if (done) return
            while (true) {
                if (i == log.at.size && t >= log.end) {
                    // At its end nothing rings on.
                    if (log.loopAt < 0) { done = true; for (r in intArrayOf(0x12, 0x17, 0x1A, 0x21)) chip(r, 0); return }
                    i = log.loopFrom; t = log.loopAt
                }
                if (i == log.at.size || log.at[i] > t) break
                chip(log.what[i] shr 8, log.what[i] and 255); i++
            }
            t++
        }
    }

    companion object {
        const val ENDING = "vgm"; const val PACKED = "vgz"; const val PROGRAM = "VGM"
        private const val RATE = 44100.0; private const val MOST = 0x1000000
        /** Song, game, system and maker, each in English and Japanese; then the date, who made the file, and notes. */
        private const val TAGS = 11
        private fun word(d: ByteArray, at: Int) = if (at + 4 > d.size) 0 else (d[at].toInt() and 255) or (d[at + 1].toInt() and 255 shl 8) or (d[at + 2].toInt() and 255 shl 16) or (d[at + 3].toInt() shl 24)
        /** An offset in the header counts from where it's written; 0: there's none. */
        private fun offset(d: ByteArray, at: Int) = word(d, at).let { if (it <= 0 || it > d.size) 0 else at + it }
        private fun marked(d: ByteArray, at: Int, mark: String) = at >= 0 && d.size >= at + 4 && mark.indices.all { d[at + it] == mark[it].code.toByte() }
        private fun unpacked(d: ByteArray): ByteArray? = if (d.size < 18 || d[0] != 0x1F.toByte() || d[1] != 0x8B.toByte()) d else runCatching { java.util.zip.GZIPInputStream(d.inputStream()).use { z ->
            val out = java.io.ByteArrayOutputStream(); val part = ByteArray(1 shl 14); while (true) { val n = z.read(part); if (n < 0) break; out.write(part, 0, n); if (out.size() > MOST) return null }; out.toByteArray() } }.getOrNull()

        /** The file [packed], called [stem] when it has no title; null when it isn't one, or not one for (only) a Game Boy. */
        fun read(packed: ByteArray, stem: String): VgmSong? {
            val d = unpacked(packed) ?: return null
            if (!marked(d, 0, "Vgm ") || d.size < 0x84) return null
            val from = if (word(d, 8) >= 0x150) offset(d, 0x34).takeIf { it > 0 } ?: 0x40 else 0x40
            // The Game Boy's clock is at 80; one of the high bits means there are two of them.
            if (from < 0x84 || word(d, 0x80).let { it and 0x3FFFFFFF == 0 || it and 0x40000000 != 0 }) return null
            val log = log(d, from, offset(d, 0x1C)) ?: return null
            val tags = tags(d); val s = VgmSong(d, log, tags)
            return if (s.name.isEmpty() && stem.isNotEmpty()) s.named(stem) else s
        }
        private fun log(d: ByteArray, from: Int, loop: Int): Log? {
            val at = ArrayList<Int>(); val what = ArrayList<Int>(); var t = 0L; var p = from; var loopAt = -1; var loopFrom = -1
            fun byte(n: Int) = d[n].toInt() and 255
            while (p < d.size && t < RATE * 3600) {
                if (p == loop) { loopAt = t.toInt(); loopFrom = at.size }
                val c = byte(p)
                // How long it is with what belongs to it. Writes to another chip: not a Game Boy's song.
                val size = when (c) { 0x61 -> 3; 0x62, 0x63, 0x66, in 0x70..0x7F -> 1; 0x67 -> 7 + word(d, p + 3).let { if (it < 0) return null else it }; 0x68 -> 12; 0x90, 0x91, 0x95 -> 5; 0x92 -> 6; 0x93 -> 11; 0x94 -> 2; 0xB3 -> 3; else -> return null }
                if (c == 0x66) break
                if (p + size > d.size) break
                when (c) {
                    0x61 -> t += byte(p + 1) or (byte(p + 2) shl 8); 0x62 -> t += 735; 0x63 -> t += 882; in 0x70..0x7F -> t += c - 0x6F
                    0xB3 -> { if (byte(p + 1) > 0x2F) return null; at += t.toInt(); what += 0x10 + byte(p + 1) shl 8 or byte(p + 2) }
                }
                p += size
            }
            if (at.isEmpty() || t == 0L) return null
            if (loopAt.toLong() == t) { loopAt = -1; loopFrom = -1 }
            return Log(at.toIntArray(), what.toIntArray(), t.toInt(), loopAt, loopFrom)
        }
        private fun tags(d: ByteArray): List<String> { val at = offset(d, 0x14); if (at == 0 || !marked(d, at, "Gd3 ")) return emptyList()
            val end = (at + 12L + word(d, at + 8).coerceAtLeast(0)).coerceAtMost(d.size.toLong()).toInt()
            return String(d, at + 12, (end - at - 12).coerceAtLeast(0), Charsets.UTF_16LE).split('\u0000').take(TAGS).map { s -> s.filter { !it.isISOControl() } } }
        /** The same song with other [tags], put at the end; old ones that were there go. */
        private fun named(d: ByteArray, tags: List<String>): VgmSong {
            val old = offset(d, 0x14); val keep = if (old > 0 && marked(d, old, "Gd3 ") && old + 12L + word(d, old + 8) >= d.size) d.copyOf(old) else d
            val text = tags.joinToString("") { it + "\u0000" }.toByteArray(Charsets.UTF_16LE); val b = java.nio.ByteBuffer.allocate(keep.size + 12 + text.size).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            b.put(keep).put("Gd3 ".toByteArray()).putInt(0x100).putInt(text.size).put(text); b.putInt(0x14, keep.size - 0x14); b.putInt(4, b.capacity() - 4)
            val out = b.array(); return VgmSong(out, log(out, offset(out, 0x34).takeIf { it > 0 } ?: 0x40, offset(out, 0x1C))!!, tags)
        }
    }
}
