package dev.oddgadgets.handheldstudio

import java.util.concurrent.ConcurrentLinkedQueue

/**
 * What's plugged into LSDj's link port: a MIDI cable, the way Arduinoboy's works (each clock is one byte of nothing, each
 * note a key of a PC keyboard). LSDj's own SYNC setting says what it's for: MIDI follows the clock, KEYBD plays the notes.
 * [clock], [note] and [program] come from the MIDI thread; [frame] and [send] are the machine's.
 */
class LsdjLink {
    private class Event(val at: Long, val kind: Int, val value: Int)
    private val events = ConcurrentLinkedQueue<Event>()
    @Volatile private var going = false
    /** One of MIDI's single bytes, at [at] (nanoseconds): start, on, stop, and 24 clocks a beat, which count between those two. */
    fun clock(byte: Int, at: Long) { when (byte) { 0xFA, 0xFB -> going = true; 0xFC -> going = false; 0xF8 -> if (going) events += Event(at, CLOCK, 0) } }
    fun note(key: Int, at: Long) { events += Event(at, NOTE, key) }
    /** A sound picked on the keyboard: LSDj's instrument with that number. */
    fun program(n: Int, at: Long) { events += Event(at, PROGRAM, n.coerceIn(0, 63)) }
    /** The cable's out: what was on its way is dropped. */
    fun unplugged() { going = false; events.clear() }

    /** The machine starts (again): what came in while it stood still is too late. */
    fun begin() { events.clear(); bits.clear(); due = Long.MAX_VALUE; free = 0; known = false }
    /** Takes over from [old], in the machine before: the clock may be running. */
    fun follow(old: LsdjLink) { going = old.going }

    /** Bits on their way: the machine's clock when they're due, and the bit in the lowest place. */
    private val bits = ArrayDeque<Long>(); private var free = 0L
    /** When the next bit is due, on [MiniGb.clock]. */
    var due = Long.MAX_VALUE; private set
    fun send(gb: MiniGb) { val b = bits.removeFirstOrNull() ?: return; gb.linkBit((b and 1).toInt()); due = bits.firstOrNull()?.shr(1) ?: Long.MAX_VALUE }

    /** How far the machine's time is ahead of the real one, evened out: it makes its screens in bursts, and a clock has to stay even. */
    private var ahead = 0.0; private var known = false
    /** Before each screen: [now] in nanoseconds. */
    fun frame(gb: MiniGb, now: Long) {
        val e = gb.clock / HZ * 1e9 - now
        if (!known || kotlin.math.abs(e - ahead) > 1e8) { ahead = e; known = true } else ahead += (e - ahead) * 0.03
        val sync = gb.saveRam[SYNC].toInt()
        while (true) { val v = events.poll() ?: break
            if (v.kind == CLOCK) { if (sync == KEYBD) continue
                byte(maxOf(((v.at + ahead + LATER) / 1e9 * HZ).toLong(), gb.clock), 0, 64, 0) }
            else if (sync == KEYBD) (if (v.kind == NOTE) keys(v.value) else instrument(v.value)).forEach { byte(gb.clock, it, BIT, GAP) } }
        due = bits.firstOrNull()?.shr(1) ?: Long.MAX_VALUE
    }
    /** A byte's eight bits from [at] on, or after what's still going: LSDj reads the first eight, so a key's start bit and seven of its own. */
    private fun byte(at: Long, frame: Int, each: Int, gap: Int) { var t = maxOf(at, free)
        for (i in 0 until 8) { bits += t shl 1 or (frame shr i and 1).toLong(); t += each }; free = t + gap }

    /** The octave and instrument LSDj's keyboard is on; -1: not known yet. */
    private var octave = -1; private var instrument = -1
    /** The keys for a MIDI note: an octave key or more when it's not on these two rows, then the note's. LSDj's lowest C (its C 3) is MIDI's 36. */
    internal fun keys(note: Int): List<Int> { val n = note.coerceIn(36, 107) - 36; val out = ArrayList<Int>()
        if (octave < 0) { repeat(OCTAVES) { out += DOWN }; octave = 0 }
        while (n < octave * 12) { out += DOWN; octave-- }
        while (n >= octave * 12 + 24) { out += UP; octave++ }
        out += NOTES[n - octave * 12]; return out.map { it shl 1 } }
    internal fun instrument(n: Int): List<Int> { val out = ArrayList<Int>()
        if (instrument < 0) { repeat(63) { out += BEFORE }; instrument = 0 }
        while (n < instrument) { out += BEFORE; instrument-- }
        while (n > instrument) { out += AFTER; instrument++ }
        return out.map { it shl 1 } }

    companion object {
        private const val CLOCK = 0; private const val NOTE = 1; private const val PROGRAM = 2; private const val HZ = 4194304.0
        /** In LSDj's save: what the link port is for (its PROJECT screen's SYNC). */
        const val SYNC = 0x3FBD; const val KEYBD = 5; const val MIDI = 3
        /** 100 µs a bit and 4 ms to look at a key, in clocks. */ private const val BIT = 420; private const val GAP = 16777
        /** How much later a clock is than it came in, so there's room to even it out (ns). */ private const val LATER = 20_000_000
        /** A PC keyboard's numbers for its keys (PS/2, set 2): F1 F2 are LSDj's octaves, F3 F4 its instruments, Z to M and Q to U two rows of notes. */
        private const val DOWN = 0x05; private const val UP = 0x06; private const val BEFORE = 0x04; private const val AFTER = 0x0C; private const val OCTAVES = 5
        private val NOTES = intArrayOf(0x1A, 0x1B, 0x22, 0x23, 0x21, 0x2A, 0x34, 0x32, 0x33, 0x31, 0x3B, 0x3A, 0x15, 0x1E, 0x1D, 0x26, 0x24, 0x2D, 0x2E, 0x2C, 0x36, 0x35, 0x3D, 0x3C)
    }
}
