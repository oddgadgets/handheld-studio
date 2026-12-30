package dev.oddgadgets.handheldstudio

/**
 * A song to audio the way LSDj itself plays it: the user's own LSDj ROM runs on [MiniGb] with [GbApu], the song in its
 * save as the song being worked on; once it's up, Start is pressed on the song screen and the sound chip is recorded.
 * Nothing of LSDj is shipped: the ROM is read off the user's cartridge or picked as a file.
 */
class LsdjPlayer(private val banks: Int, private val type: Int, /** Runs as a Game Boy Color. */ private val color: Boolean = false, private val rom: (Int) -> ByteArray) {
    private val rate = GbRecorder.RATE

    /** Starts LSDj with [save] in its save RAM and lets it come up ([cancel]: gives up early). */
    fun boot(save: ByteArray, seconds: Double = BOOT_S, cancel: () -> Boolean = { false }, apart: Boolean = false): MiniGb {
        val gb = MiniGb(banks, type, superGb = false, color = color, bank = rom)
        gb.apu = GbApu(rate, color).also { it.apart = apart }
        save.copyInto(gb.saveRam, 0, 0, minOf(save.size, gb.saveRam.size))
        var t = 0.0; while (t < seconds && !cancel()) { run(gb, 0.25); t += 0.25 }
        return gb
    }

    /**
     * A save LSDj has made itself. On one without a song it first tests the whole cartridge (some 25 s) and only then
     * writes an empty song: here that runs as fast as it goes, so a new song opens at once and Start isn't pressed in
     * the middle of the test. Null if it never got there.
     */
    fun fresh(cancel: () -> Boolean = { false }): ByteArray? {
        val gb = boot(LsdjSave.empty().bytes, 1.0, cancel)
        for (i in 0 until 120) {
            if (cancel() || !run(gb, 1.0)) return null
            gb.apu!!.drain()
            if (LsdjSave.songLooksRight(gb.saveRam.copyOf(LsdjSave.SONG))) { run(gb, 2.0); return gb.saveRam.copyOf(LsdjSave.SIZE) }
        }
        return null
    }

    /** Runs [gb] for [seconds] of Game Boy time. False if it hit an instruction that doesn't exist. */
    fun run(gb: MiniGb, seconds: Double): Boolean = GbConsole(gb).go(seconds)

    /** Holds [buttons] ([MiniGb.held] bits) for a moment, then lets go. */
    fun press(gb: MiniGb, buttons: Int) { gb.held = buttons; run(gb, 0.12); gb.held = 0; run(gb, 0.12) }

    /** [save]'s working song from the top: Start is pressed on the song screen, and the song begins 0.04 s into that, so it's part of it. */
    fun song(save: ByteArray): GbRecorder { lateinit var gb: MiniGb
        return GbRecorder({ apart, cancel -> gb = boot(save, cancel = cancel, apart = apart); GbConsole(gb) }) { _, go -> gb.held = START; go(0.12); gb.held = 0; go(0.12) } }

    companion object {
        /** A ROM that's LSDj (by its header's title). */
        fun isLsdjRom(b: ByteArray) = b.size >= 0x8000 && b.size % 0x4000 == 0 && LsdjSave.isLsdj(String(b, 0x134, 11, Charsets.US_ASCII))
        const val START = 0x08
        /** How many there are to a beat. */
        const val TICKS = 24
        const val BOOT_S = 4.0
    }
}
