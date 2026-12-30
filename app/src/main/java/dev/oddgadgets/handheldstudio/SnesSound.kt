package dev.oddgadgets.handheldstudio

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * One voice of the Super Nintendo's sound chip, 32000 times a second: a sample of 4-bit steps (BRR) read out of [ram] at any
 * pitch, smoothed between four of its points, under an envelope. After Martin Korth's notes on the chip (Fullsnes).
 */
internal class SnesVoice(private val ram: ByteArray) {
    /** What the chip is set to for it. */
    var pitch = 0; var volumeLeft = 0; var volumeRight = 0; var adsr = 0; var slope = 0; var gain = 0
    private var at = 0; private var loop = 0; private var head = 0; private var pos = 0; private var wait = 0
    private val pcm = IntArray(16); private val was = IntArray(3); private var p1 = 0; private var p2 = 0
    var env = 0; private set
    private var stage = OFF; private var time = 0
    /** What it sounds like now, before its volumes; and to each side. */
    var now = 0; private set; var left = 0; private set; var right = 0; private set
    val silent get() = stage == OFF
    private fun b(at: Int) = ram[at and 0xFFFF].toInt() and 255
    private fun w(at: Int) = b(at) or (b(at + 1) shl 8)

    /** The sample whose place is in the directory at [entry], from its start. */
    fun start(entry: Int) { at = w(entry); loop = w(entry + 2); p1 = 0; p2 = 0; was.fill(0); block(); pos = 0; env = 0; stage = ATTACK; wait = 5 }
    fun letGo() { if (stage != OFF) stage = RELEASE }

    /** The next sixteen points of the sample. */
    private fun block() {
        head = b(at); val shift = head shr 4
        for (i in 0 until 16) {
            val nib = b(at + 1 + i / 2).let { if (i % 2 == 0) it shr 4 else it and 15 }.let { if (it > 7) it - 16 else it }
            var s = if (shift <= 12) nib shl shift shr 1 else if (nib < 0) -0x800 else 0
            val older = p2 shr 1
            when (head shr 2 and 3) {
                1 -> s += (p1 shr 1) + (-p1 shr 5)
                2 -> s += p1 - older + (older shr 4) + (p1 * -3 shr 6)
                3 -> s += p1 - older + (p1 * -13 shr 7) + (older * 3 shr 4)
            }
            s = (s.coerceIn(-32768, 32767) * 2).toShort().toInt(); pcm[i] = s; p2 = p1; p1 = s
        }
    }
    private fun point(i: Int) = if (i < 0) was[i + 3] else pcm[i]

    /** One step on, at [speed]; [noise] sounds in place of the sample. */
    fun next(speed: Int = pitch, noise: Int? = null) {
        now = 0; left = 0; right = 0; if (stage == OFF) return
        if (wait > 0) { wait--; return }
        var s = noise ?: run { val i = pos shr 12; val f = pos shr 4 and 255
            val x = (CURVE[255 - f] * point(i - 3) shr 11) + (CURVE[511 - f] * point(i - 2) shr 11) + (CURVE[256 + f] * point(i - 1) shr 11)
            (x.toShort() + (CURVE[f] * point(i) shr 11)).coerceIn(-32768, 32767) and -2 }
        s = s * env shr 11 and -2; now = s; left = s * volumeLeft shr 7; right = s * volumeRight shr 7
        envelope()
        pos += speed
        while (pos >= 0x10000) { pos -= 0x10000; for (k in 0..2) was[k] = pcm[13 + k]
            if (head and 1 != 0) { if (head and 2 == 0) { stage = OFF; env = 0; return }; at = loop } else at += 9
            block() }
    }
    private fun envelope() {
        time++
        if (stage == RELEASE) { env -= 8; if (env <= 0) { env = 0; stage = OFF }; return }
        fun due(rate: Int) = RATES[rate].let { it != 0 && time % it == 0 }
        fun sink() { env -= (env - 1 shr 8) + 1 }
        if (adsr and 0x80 != 0) when (stage) {
            ATTACK -> { val rate = (adsr and 15) * 2 + 1; if (due(rate)) env += if (rate < 31) 0x20 else 0x400; if (env > 0x7FF) { env = 0x7FF; stage = DECAY } }
            DECAY -> { if (due((adsr shr 3 and 14) + 16)) sink(); if (env shr 8 == slope shr 5) stage = SUSTAIN }
            else -> if (due(slope and 31)) sink()
        } else if (gain < 0x80) env = gain * 16
        else if (due(gain and 31)) when (gain shr 5) { 4 -> env -= 0x20; 5 -> sink(); 6 -> env += 0x20; else -> env += if (env < 0x600) 0x20 else 8 }
        env = env.coerceIn(0, 0x7FF)
    }

    companion object {
        private const val OFF = 0; private const val ATTACK = 1; private const val DECAY = 2; private const val SUSTAIN = 3; private const val RELEASE = 4
        /** How many samples apart an envelope's steps are, by its rate. */
        val RATES = intArrayOf(0, 2048, 1536, 1280, 1024, 768, 640, 512, 384, 320, 256, 192, 160, 128, 96, 80, 64, 48, 40, 32, 24, 20, 16, 12, 10, 8, 6, 5, 4, 3, 2, 1)
        /** The chip's curve between points, by the formula ares uses. */
        private val CURVE = DoubleArray(512) { i -> val k = 511.5 - i; val s = sin(PI * k * 1.28 / 1024); val t = (cos(PI * k * 2 / 1023) - 1) * 0.5; val u = (cos(PI * k * 4 / 1023) - 1) * 0.08; s * (t + u + 1) / k }
            .let { c -> IntArray(512).also { out -> for (f in 0 until 128) { val four = intArrayOf(255 - f, 511 - f, 256 + f, f); val sum = 2048 / four.sumOf { c[it] }
                for (k in four) { out[k] = Math.round(c[k] * sum).toInt() } } } }
    }
}

/**
 * The Super Nintendo's whole sound side: its own processor (SPC700) running the program a game put in its memory [ram], and the
 * chip with eight voices and an echo it plays on. For music that's a program's, not a list of notes ([PaintTunes]). How long an
 * instruction takes is only roughly right; the timers the music goes by are exact.
 */
internal class SnesSound(private val ram: ByteArray, start: Int) {
    private var a = 0; private var x = 0; private var y = 0; private var sp = 0xEF; private var pc = start
    private var n = false; private var v = false; private var p = false; private var h = false; private var i = false; private var z = false; private var c = false; private var brk = false
    private var cycles = 0L; private val into = IntArray(4); private val count = IntArray(3); private val timer = IntArray(3)
    private val dsp = IntArray(128); private val voices = List(8) { SnesVoice(ram) }
    /** Notes begun so far; and whether its program ran into something that isn't one. */
    var begun = 0; private set; var stuck = false; private set
    /** What the game says to the program, on one of four lines. */
    fun say(line: Int, value: Int) { into[line] = value and 255 }

    // ----- the chip -----
    private var due = 0L; private var lfsr = 0x4000; private var noiseTime = 0
    private val heard = Array(2) { IntArray(8) }; private var tap = 0; private var echo = 0; private var echoLong = 0
    private fun signed(r: Int) = dsp[r].toByte().toInt()
    private fun set(r: Int, d: Int) { dsp[r] = d; val k = r shr 4
        when (r and 15) { 0 -> voices[k].volumeLeft = signed(r); 1 -> voices[k].volumeRight = signed(r)
            2, 3 -> voices[k].pitch = (dsp[k * 16 + 2] or (dsp[k * 16 + 3] shl 8)) and 0x3FFF
            5 -> voices[k].adsr = d; 6 -> voices[k].slope = d; 7 -> voices[k].gain = d
            12 -> if (r == 0x4C) for (k2 in 0..7) { if (d shr k2 and 1 != 0) { begun++; voices[k2].start(dsp[0x5D] * 256 + 4 * dsp[k2 * 16 + 4]) } }
                else if (r == 0x5C) for (k2 in 0..7) if (d shr k2 and 1 != 0) voices[k2].letGo() } }
    private fun get(r: Int) = if (r and 15 == 8 && r < 0x80) voices[r shr 4].env shr 4 else if (r and 15 == 9) voices[r shr 4].now shr 8 and 255 else dsp[r]

    /** Stereo at 32000 a second, all of [out]. */
    fun fill(out: ShortArray) {
        for (k in 0 until out.size / 2) {
            due += 32; while (cycles < due && !stuck) { val was = cycles; step(); val gone = (cycles - was).toInt()
                for (t in 0..2) if (ram[0xF1].toInt() shr t and 1 != 0) { val every = (if (t == 2) 16 else 128) * (ram[0xFA + t].toInt() and 255).let { if (it == 0) 256 else it }
                    timer[t] += gone; while (timer[t] >= every) { timer[t] -= every; count[t]++ } } }
            val flags = dsp[0x6C]; val rate = SnesVoice.RATES[flags and 31]
            if (rate != 0 && ++noiseTime >= rate) { noiseTime = 0; lfsr = (lfsr shr 1) or (((lfsr shl 14) xor (lfsr shl 13)) and 0x4000) }
            var l = 0; var r = 0; var el = 0; var er = 0; var last = 0
            for (n in 0..7) { val o = voices[n]; val bend = if (n > 0 && dsp[0x2D] shr n and 1 != 0) (o.pitch + ((last shr 5) * o.pitch shr 10)).coerceIn(0, 0x3FFF) else o.pitch
                o.next(bend, if (dsp[0x3D] shr n and 1 != 0) (lfsr shl 1).toShort().toInt() else null); last = o.now
                l += o.left; r += o.right; if (dsp[0x4D] shr n and 1 != 0) { el += o.left; er += o.right } }
            val at = (dsp[0x6D] * 256 + echo) and 0xFFFF; val fl = echoed(0, at); val fr = echoed(1, at + 2); tap = (tap + 1) and 7
            if (flags and 0x20 == 0) { store(at, el + (fl * signed(0x0D) shr 7)); store(at + 2, er + (fr * signed(0x0D) shr 7)) }
            if (echo == 0) echoLong = (dsp[0x7D] and 15) * 2048
            echo += 4; if (echo >= echoLong) echo = 0
            val mute = flags and 0xC0 != 0
            out[2 * k] = level(0, if (mute) 0 else both(l, 0x0C, fl, 0x2C)); out[2 * k + 1] = level(1, if (mute) 0 else both(r, 0x1C, fr, 0x3C))
        }
    }
    private fun both(dry: Int, master: Int, wet: Int, much: Int) = ((dry.coerceIn(-32768, 32767) * signed(master) shr 7) + (wet * signed(much) shr 7)).coerceIn(-32768, 32767)
    /** The console's way out holds back a level that only stands there: some samples sit far off the middle. */
    private val stands = DoubleArray(2)
    private fun level(side: Int, s: Int): Short { stands[side] += (s - stands[side]) / 512; return Math.round(s - stands[side]).toInt().coerceIn(-32768, 32767).toShort() }
    private fun store(at: Int, s: Int) { val t = s.coerceIn(-32768, 32767) and -2; ram[at and 0xFFFF] = t.toByte(); ram[at + 1 and 0xFFFF] = (t shr 8).toByte() }
    /** What went into the echo a while ago, through its filter of eight. */
    private fun echoed(side: Int, at: Int): Int { val l = heard[side]
        l[tap] = ((ram[at and 0xFFFF].toInt() and 255) or (ram[at + 1 and 0xFFFF].toInt() shl 8)) shr 1
        var s = 0; for (k in 0..7) s += l[(tap + 1 + k) and 7] * signed(0x0F + 16 * k) shr 6
        return s.coerceIn(-32768, 32767) and -2 }

    // ----- the processor -----
    private fun rd(at: Int): Int { val a = at and 0xFFFF
        if (a in 0xF0..0xFF) when (a) { 0xF3 -> return get(ram[0xF2].toInt() and 127); in 0xF4..0xF7 -> return into[a - 0xF4]
            in 0xFD..0xFF -> return (count[a - 0xFD] and 15).also { count[a - 0xFD] = 0 } }
        return ram[a].toInt() and 255 }
    private fun wr(at: Int, d: Int) { val a = at and 0xFFFF; val b = d and 255
        if (a == 0xF3) { val r = ram[0xF2].toInt() and 255; if (r < 128) set(r, b); return }
        // What it answers is for the game, which isn't there.
        if (a in 0xF4..0xF7) return
        ram[a] = b.toByte() }
    private fun f8(): Int { val b = ram[pc].toInt() and 255; pc = (pc + 1) and 0xFFFF; return b }
    private fun f16(): Int { val l = f8(); return l or (f8() shl 8) }
    private fun d(o: Int) = (if (p) 256 else 0) or (o and 255)
    private fun up(a: Int) = (a and 0xFF00) or ((a + 1) and 255)
    private fun rw(a: Int) = rd(a) or (rd(up(a)) shl 8)
    private fun rwa(a: Int) = rd(a) or (rd(a + 1) shl 8)
    private fun nz(w: Int): Int { val b = w and 255; n = b > 127; z = b == 0; return b }
    private fun nz16(w: Int): Int { val b = w and 0xFFFF; n = b > 32767; z = b == 0; return b }
    private fun push(b: Int) { ram[0x100 or sp] = b.toByte(); sp = (sp - 1) and 255 }
    private fun pop(): Int { sp = (sp + 1) and 255; return ram[0x100 or sp].toInt() and 255 }
    private fun call(to: Int) { push(pc shr 8); push(pc and 255); pc = to }
    private fun back() { val l = pop(); pc = l or (pop() shl 8) }
    private fun bit(b: Boolean, k: Int) = if (b) 1 shl k else 0
    private fun psw() = bit(n, 7) or bit(v, 6) or bit(p, 5) or bit(brk, 4) or bit(h, 3) or bit(i, 2) or bit(z, 1) or bit(c, 0)
    private fun psw(b: Int) { n = b shr 7 and 1 != 0; v = b shr 6 and 1 != 0; p = b shr 5 and 1 != 0; brk = b shr 4 and 1 != 0; h = b shr 3 and 1 != 0; i = b shr 2 and 1 != 0; z = b shr 1 and 1 != 0; c = b and 1 != 0 }
    private fun adc(q: Int, w: Int): Int { val k = if (c) 1 else 0; val r = q + w + k; v = (q xor w).inv() and (q xor r) and 128 != 0; h = (q and 15) + (w and 15) + k > 15; c = r > 255; return nz(r) }
    private fun sbc(q: Int, w: Int) = adc(q, w xor 255)
    private fun cmp(q: Int, w: Int) { c = q >= w; nz(q - w) }
    private fun alu(k: Int, q: Int, w: Int): Int = when (k) { 0 -> nz(q or w); 1 -> nz(q and w); 2 -> nz(q xor w); 3 -> { cmp(q, w); q }; 4 -> adc(q, w); else -> sbc(q, w) }
    private fun shift(k: Int, w: Int): Int { val was = if (c) 1 else 0
        return if (k < 2) { c = w > 127; nz((w shl 1) or if (k == 1) was else 0) } else { c = w and 1 != 0; nz((w shr 1) or if (k == 3) was shl 7 else 0) } }
    private fun br(yes: Boolean) { val r = f8().toByte().toInt(); if (yes) { pc = (pc + r) and 0xFFFF; cycles += 2 } }

    private fun step() {
        val o = f8(); val lo = o and 15; val hi = o shr 4; cycles += 4
        if (lo == 1) { call(rwa(0xFFDE - hi * 2)); return }
        if (lo == 2) { val q = d(f8()); val m = 1 shl (hi shr 1); wr(q, if (hi and 1 != 0) rd(q) and m.inv() else rd(q) or m); return }
        if (lo == 3) { val w = rd(d(f8())); br((w shr (hi shr 1)) and 1 != hi and 1); return }
        if (hi < 12 && lo in 4..9) { val k = hi shr 1; val odd = hi and 1 != 0
            when (lo) {
                4 -> a = alu(k, a, rd(d(f8() + if (odd) x else 0)))
                5 -> a = alu(k, a, rd(f16() + if (odd) x else 0))
                6 -> a = alu(k, a, if (odd) rd(f16() + y) else rd(d(x)))
                7 -> a = alu(k, a, if (odd) rd(rw(d(f8())) + y) else rd(rw(d(f8() + x))))
                8 -> if (!odd) a = alu(k, a, f8()) else { val w = f8(); val q = d(f8()); val r = alu(k, rd(q), w); if (k != 3) wr(q, r) }
                else -> { val w = if (odd) rd(d(y)) else rd(d(f8())); val q = if (odd) d(x) else d(f8()); val r = alu(k, rd(q), w); if (k != 3) wr(q, r) }
            }
            return }
        if (hi < 8 && (lo == 11 || lo == 12)) { val k = hi shr 1
            if (lo == 12 && hi and 1 != 0) a = shift(k, a) else { val q = if (lo == 12) f16() else d(f8() + if (hi and 1 != 0) x else 0); wr(q, shift(k, rd(q))) }
            return }
        when (o) {
            0x00 -> {}
            0x20 -> p = false; 0x40 -> p = true; 0x60 -> c = false; 0x80 -> c = true; 0xA0 -> i = true; 0xC0 -> i = false; 0xE0 -> { v = false; h = false }; 0xED -> c = !c
            0x10 -> br(!n); 0x30 -> br(n); 0x50 -> br(!v); 0x70 -> br(v); 0x90 -> br(!c); 0xB0 -> br(c); 0xD0 -> br(!z); 0xF0 -> br(z); 0x2F -> br(true)
            0x0A, 0x2A, 0x4A, 0x6A, 0x8A, 0xAA, 0xCA, 0xEA -> { val q = f16(); val m = 1 shl (q shr 13); val to = q and 0x1FFF; val w = rd(to); val on = w and m != 0
                when (o) { 0x0A -> c = c || on; 0x2A -> c = c || !on; 0x4A -> c = c && on; 0x6A -> c = c && !on; 0x8A -> c = c != on; 0xAA -> c = on; 0xCA -> wr(to, if (c) w or m else w and m.inv()); else -> wr(to, w xor m) } }
            0x1A, 0x3A -> { val q = d(f8()); val w = nz16(rw(q) + if (o == 0x3A) 1 else -1); wr(q, w); wr(up(q), w shr 8) }
            0x5A -> { val w = (y shl 8 or a) - rw(d(f8())); c = w >= 0; nz16(w) }
            0x7A, 0x9A -> { val w = rw(d(f8())); c = o == 0x9A; if (o == 0x7A) { a = adc(a, w and 255); y = adc(y, w shr 8) } else { a = sbc(a, w and 255); y = sbc(y, w shr 8) }; z = a == 0 && y == 0 }
            0xBA -> { val w = nz16(rw(d(f8()))); a = w and 255; y = w shr 8 }
            0xDA -> { val q = d(f8()); wr(q, a); wr(up(q), y) }
            0x0D -> push(psw()); 0x2D -> push(a); 0x4D -> push(x); 0x6D -> push(y); 0x8E -> psw(pop()); 0xAE -> a = pop(); 0xCE -> x = pop(); 0xEE -> y = pop()
            0x0E, 0x4E -> { val q = f16(); val w = rd(q); nz(a - w); wr(q, if (o == 0x0E) w or a else w and a.inv()) }
            0x1D -> x = nz(x - 1); 0x3D -> x = nz(x + 1); 0xDC -> y = nz(y - 1); 0xFC -> y = nz(y + 1); 0x9C -> a = nz(a - 1); 0xBC -> a = nz(a + 1)
            0x1E -> cmp(x, rd(f16())); 0x3E -> cmp(x, rd(d(f8()))); 0x5E -> cmp(y, rd(f16())); 0x7E -> cmp(y, rd(d(f8()))); 0xC8 -> cmp(x, f8()); 0xAD -> cmp(y, f8())
            0x1F -> pc = rwa(f16() + x); 0x5F -> pc = f16(); 0x3F -> call(f16()); 0x4F -> call(0xFF00 or f8()); 0x6F -> back(); 0x7F -> { psw(pop()); back() }
            0x2E -> { val w = rd(d(f8())); br(a != w) }; 0xDE -> { val w = rd(d(f8() + x)); br(a != w) }
            0x6E -> { val q = d(f8()); val w = (rd(q) - 1) and 255; wr(q, w); br(w != 0) }; 0xFE -> { y = (y - 1) and 255; br(y != 0) }
            0x5D -> x = nz(a); 0x7D -> a = nz(x); 0xDD -> a = nz(y); 0xFD -> y = nz(a); 0x9D -> x = nz(sp); 0xBD -> sp = x
            0x8D -> y = nz(f8()); 0xCD -> x = nz(f8()); 0xE8 -> a = nz(f8()); 0x8F -> { val w = f8(); wr(d(f8()), w) }; 0xFA -> { val w = rd(d(f8())); wr(d(f8()), w) }
            0x8B, 0xAB -> { val q = d(f8()); wr(q, nz(rd(q) + if (o == 0xAB) 1 else -1)) }
            0x9B, 0xBB -> { val q = d(f8() + x); wr(q, nz(rd(q) + if (o == 0xBB) 1 else -1)) }
            0x8C, 0xAC -> { val q = f16(); wr(q, nz(rd(q) + if (o == 0xAC) 1 else -1)) }
            0x9E -> { val ya = y shl 8 or a; v = y >= x; h = y and 15 >= x and 15
                if (y < x shl 1) { a = ya / x; y = ya % x } else { a = 255 - (ya - (x shl 9)) / (256 - x); y = x + (ya - (x shl 9)) % (256 - x) }; a = nz(a); y = y and 255 }
            0xCF -> { val w = y * a; a = w and 255; y = nz(w shr 8) }; 0x9F -> a = nz(a shr 4 or (a shl 4))
            0xAF -> { wr(d(x), a); x = (x + 1) and 255 }; 0xBF -> { a = nz(rd(d(x))); x = (x + 1) and 255 }
            0xC4 -> wr(d(f8()), a); 0xC5 -> wr(f16(), a); 0xC6 -> wr(d(x), a); 0xC7 -> wr(rw(d(f8() + x)), a); 0xC9 -> wr(f16(), x); 0xCB -> wr(d(f8()), y); 0xCC -> wr(f16(), y)
            0xD4 -> wr(d(f8() + x), a); 0xD5 -> wr(f16() + x, a); 0xD6 -> wr(f16() + y, a); 0xD7 -> wr(rw(d(f8())) + y, a); 0xD8 -> wr(d(f8()), x); 0xD9 -> wr(d(f8() + y), x); 0xDB -> wr(d(f8() + x), y)
            0xE4 -> a = nz(rd(d(f8()))); 0xE5 -> a = nz(rd(f16())); 0xE6 -> a = nz(rd(d(x))); 0xE7 -> a = nz(rd(rw(d(f8() + x)))); 0xE9 -> x = nz(rd(f16())); 0xEB -> y = nz(rd(d(f8()))); 0xEC -> y = nz(rd(f16()))
            0xF4 -> a = nz(rd(d(f8() + x))); 0xF5 -> a = nz(rd(f16() + x)); 0xF6 -> a = nz(rd(f16() + y)); 0xF7 -> a = nz(rd(rw(d(f8())) + y)); 0xF8 -> x = nz(rd(d(f8()))); 0xF9 -> x = nz(rd(d(f8() + y))); 0xFB -> y = nz(rd(d(f8() + x)))
            else -> stuck = true
        }
    }
}

/**
 * The three tunes of Mario Paint's drawing screen, out of the user's own game file: what the game puts in its sound chip's
 * memory for that screen, played by its own program ([SnesSound]). Kept in the app's files only, never shipped.
 */
internal object PaintTunes {
    const val FILE = "mariopaint-music.bin"; const val COUNT = 3
    /** The third is much louder in the game than the others; here they're about alike. */
    val LOUD = doubleArrayOf(3.0, 3.0, 1.5)
    /** Its first tune's number, as the game asks for it; and where its program starts. */
    private const val FIRST = 3; private const val START = 0x500; private const val SCORES = 0x3000

    fun read(file: ByteArray): ByteArray? { val b = PaintBlocks(file); val (from, base) = b.base() ?: return null
        // The sets with music of their own; the drawing screen's comes first. The one it starts with isn't one.
        return b.starts(SCORES).filter { it !in from }.firstNotNullOfOrNull { at -> val ram = base.copyOf()
            ram.takeIf { b.load(at, it)?.containsAll(PaintBlocks.SOUNDS) == true && (0 until COUNT).all { n -> sounds(ram, n) } } } }
    fun kept(file: ByteArray) = file.takeIf { it.size == 0x10000 }
    /** Tune [n] from its start. */
    fun play(ram: ByteArray, n: Int) = SnesSound(ram.copyOf(), START).also { s -> s.fill(ShortArray(PaintSound.RATE / 5 * 2)); s.say(0, FIRST + n) }
    private fun sounds(ram: ByteArray, n: Int) = play(ram, n).let { s -> s.fill(ShortArray(PaintSound.RATE * 4)); s.begun in 4..400 && !s.stuck }
}

/** What Mario Paint sends its sound chip: runs of blocks (length, address, bytes; 0 ends them), somewhere in its game file. */
internal class PaintBlocks(file: ByteArray) {
    val rom = SuperBorders.plain(file)
    private fun w(at: Int) = (rom[at].toInt() and 255) or (rom[at + 1].toInt() and 255 shl 8)
    /** The blocks from [from] on, put in [ram]; where they went, or null when it's something else. */
    fun load(from: Int, ram: ByteArray): Set<Int>? { val got = HashSet<Int>(); var at = from
        while (at + 4 <= rom.size) { val n = w(at); val to = w(at + 2); if (n == 0) { end = at; return got }; if (at + 4 + n > rom.size || to + n > ram.size) return null; rom.copyInto(ram, to, at + 4, at + 4 + n); got += to; at += 4 + n }
        return null }
    /** Where the last run [load] took ended. */
    private var end = 0
    fun starts(address: Int) = (0 until rom.size - 4).asSequence().filter { rom[it + 2] == address.toByte() && rom[it + 3] == (address shr 8).toByte() }
    /** What it starts with: its program and a first set of sounds; and which bytes of the file that is. */
    fun base(): Pair<IntRange, ByteArray>? = starts(0x500).filter { w(it) in 0x2200..0x6000 }.firstNotNullOfOrNull { at -> ByteArray(0x10000).takeIf { load(at, it)?.containsAll(SOUNDS) == true }?.let { at..end to it } }
    companion object { const val DIRECTORY = 0x6C00; const val SETTINGS = 0x6E00; val SOUNDS = listOf(DIRECTORY, SETTINGS) }
}
