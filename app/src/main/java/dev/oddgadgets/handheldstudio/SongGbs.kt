package dev.oddgadgets.handheldstudio

import java.io.ByteArrayOutputStream
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Any song for the Game Boy's chip as a GBS file, by keeping what the chip is told and when. The code that plays it back is our own ([CODE]): nothing of what
 * made the song goes along. [hz]: how often the song's own player runs; LSDj does things in between, so for its songs it's six times the screen's.
 *
 * What it plays: a register (0x10 to 0x2F) and its value; [WAVE] and the 16 bytes of a wave; [WAIT] and more: so many ticks; [NEXT]: on in the next bank; [AGAIN]: from the top; [END].
 */
class SongGbs(hz: Double) : ChipEar {
    private class Told(val t: Double, val reg: Int, val v: Int)
    private val told = ArrayList<Told>(); private val first = ArrayList<Told>()
    /** The timer (what it counts from, and how fast), and how often a second that is. */
    private val timer: Pair<Int, Int>?; private val rate: Double
    init { val best = listOf(4 to 4096.0, 7 to 16384.0, 6 to 65536.0).flatMap { (c, f) -> (1..256).map { Triple(c, it, f / it) } }.minBy { abs(it.third / hz - 1) }
        if (abs(ChipSource.SCREEN / hz - 1) <= abs(best.third / hz - 1)) { timer = null; rate = ChipSource.SCREEN } else { timer = 256 - best.second to best.first; rate = best.third } }

    override fun before(read: (Int) -> Int) { for (r in intArrayOf(0x24, 0x25, 0x10, 0x12, 0x17, 0x1A, 0x1C, 0x21)) first += Told(0.0, r, read(r)); for (r in 0x30..0x3F) first += Told(0.0, r, read(r)) }
    override fun write(t: Double, reg: Int, v: Int) { if (reg in 0x10..0x25 || reg in 0x30..0x3F) told += Told(t, reg, v) }
    override fun look(t: Double, level: (Int) -> Int) {}

    /** What was heard until [until] (seconds) as a file, going round there when [again]; null when that was nothing, or it's too much. */
    fun file(name: String, by: String?, until: Double, again: Boolean): ByteArray? {
        val zero = told.firstOrNull()?.t ?: return null; val out = ByteArrayOutputStream(); var bank = 0
        // Room is kept for the longest there is, and for going on.
        fun put(vararg b: Int) { if (out.size() % BANK + b.size + 1 > BANK) { out.write(NEXT); while (out.size() % BANK != 0) out.write(0); bank++ }; b.forEach(out::write) }
        fun wait(n: Int) { var left = n; while (left > 0) minOf(left, MOST).let { put(WAIT + it); left -= it } }
        val had = IntArray(0x40) { -1 }
        fun tell(l: List<Told>) { var k = 0; while (k < l.size) { val x = l[k]
            if (x.reg == 0x30 && k + 16 <= l.size && (0..15).all { l[k + it].reg == 0x30 + it }) { put(WAVE, *IntArray(16) { l[k + it].v }); k += 16; continue }
            // A wave byte by itself: rare, so all of it isn't kept.
            k++; if (x.reg in SAME && had[x.reg] == x.v) continue
            had[x.reg] = x.v; put(x.reg, x.v) } }
        tell(first); val last = ((until - zero) * rate).roundToInt(); var now = 0; var k = 0
        while (k < told.size) { val n = Math.floor((told[k].t - zero) * rate + 0.25).toInt(); if (n >= last) break
            var e = k + 1; while (e < told.size && Math.floor((told[e].t - zero) * rate + 0.25).toInt() == n) e++
            wait(n - now); now = n; tell(told.subList(k, e)); k = e; if (bank > 250) throw Unmakable("Too much for a GBS file. Pick a shorter time.") }
        wait(last - now); if (again) put(0x12, 0, 0x17, 0, 0x1C, 0, 0x21, 0, AGAIN) else put(0x12, 0, 0x17, 0, 0x1C, 0, 0x21, 0, END)

        val file = ByteArrayOutputStream(); fun word(v: Int) { file.write(v); file.write(v shr 8) }
        fun text(s: String) = file.write(textBytes(s, GbsSong.TEXT).copyOf(GbsSong.TEXT))
        file.write("GBS".toByteArray()); file.write(1); file.write(1); file.write(1); word(LOAD); word(LOAD); word(LOAD + PLAY); word(0xDFF0); file.write(timer?.first ?: 0); file.write(timer?.second ?: 0)
        text(name); text(by ?: ""); text("Handheld Studio")
        file.write(ByteArray(BANK - LOAD) { (CODE.getOrNull(it) ?: 0).toByte() }); out.writeTo(file)
        return file.toByteArray() }

    companion object {
        /** Six times a screen: how often LSDj moves a slide on. */
        const val LSDJ = 6 * ChipSource.SCREEN
        private const val BANK = 0x4000; private const val LOAD = 0x3F80; private const val WAVE = 0x40; private const val WAIT = 0x80; private const val MOST = 0x7C; private const val AGAIN = 0xFD; private const val NEXT = 0xFE; private const val END = 0xFF
        /** Writing what's there already changes nothing for these; for the others it does. */
        private val SAME = setOf(0x10, 0x13, 0x18, 0x1D, 0x22, 0x24, 0x25)
        private val START = intArrayOf(
            0x3E, 0x80, 0xE0, 0x26, 0x3E, 0xFF, 0xE0, 0x25, 0x3E, 0x77, 0xE0, 0x24, // on, both sides, loud
            0x21, 0x00, 0xC0, 0x3E, 0x01, 0x22, 0xAF, 0x22, 0x3E, 0x40, 0x22, 0x36, 0x01, 0xC9) // C000: bank 1, C001: at 4000, C003: next tick
        private val PLAY = START.size
        private val CODE = START + intArrayOf(
            0x21, 0x03, 0xC0, 0x35, 0xC0, // ld hl,C003; dec (hl); ret nz
            0x21, 0x00, 0xC0, 0x2A, 0xEA, 0x00, 0x20, 0x2A, 0x66, 0x6F, // the bank, and hl from C001
            /* 15 next */ 0x2A, 0xCB, 0x7F, 0x20, 0x14, 0xFE, 0x40, 0x28, 0x05, 0x4F, 0x2A, 0xE2, 0x18, 0xF2, // a register: ld c,a; ld a,(hl+); ldh (c),a; jr next
            /* 29 wave */ 0x0E, 0x30, 0x2A, 0xE2, 0x0C, 0xCB, 0x71, 0x28, 0xF9, 0x18, 0xE7,
            /* 40 more */ 0xFE, 0xFD, 0x28, 0x16, 0xFE, 0xFE, 0x28, 0x16, 0x3C, 0x20, 0x01, 0x2B, // the end: this again next time
            /* 52 wait */ 0x3D, 0xE6, 0x7F, 0x11, 0x03, 0xC0, 0x12, 0x1B, 0x7C, 0x12, 0x1B, 0x7D, 0x12, 0xC9, // C003: ticks, C002: h, C001: l
            /* 66 again */ 0x3E, 0x01, 0x18, 0x04, /* 70 bank */ 0xFA, 0x00, 0xC0, 0x3C, /* 74 */ 0xEA, 0x00, 0xC0, 0xEA, 0x00, 0x20, 0x21, 0x00, 0x40, 0x18, 0xBA)
    }
}
