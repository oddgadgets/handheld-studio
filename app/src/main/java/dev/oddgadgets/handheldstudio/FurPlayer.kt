package dev.oddgadgets.handheldstudio

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/**
 * Plays a [FurSong] the way Furnace does: a port of the parts of its engine a Game Boy song goes through (`playback.cpp`, `platform/gb.cpp`, `macroInt.cpp`,
 * `waveSynth.cpp`, `pitchTable.cpp`), copyright tildearrow and contributors, GPL-2.0 or later. In their order, with what older versions did differently.
 */
class FurPlayer(song: FurSong, private val out: (Int, Int) -> Unit) : ChipDriver {
    private val module = song.song; private val part = song.part
    private fun flag(name: String) = module.flags[name] ?: 0
    private fun on(name: String) = flag(name) != 0
    private val linear = on("linearPitch"); private val slide = flag("pitchSlideSpeed"); private val limit = on("limitSlides"); private val strict = flag("delayBehavior"); private val jumps = flag("jumpTreatment"); private val endJump = on("ignoreJumpAtEnd")
    private val oldSlides = on("legacyVolumeSlides"); private val yields = on("compatibleArpeggio"); private val offResets = on("noteOffResetsSlides"); private val targetResets = on("targetResetsSlides"); private val arpOver = on("arpNonPorta")
    private val brokenShort = on("brokenShortcutSlides"); private val firstOnly = on("ignoreDuplicateSlides"); private val offStops = on("stopPortaOnNoteOff"); private val lateStart = on("noSlidesOnFirstTick"); private val keepSlide = on("noVolSlideReset")
    private val newArp = linear && !on("oldArpStrategy"); private val ceil = on("ceilVolumeScaling"); private val lingers = on("volMacroLinger")
    private val noClick = module.chip["noAntiClick"].let { it != "true" && it != "1" }; private val inverted = module.chip["invertWave"].let { it != "false" && it != "0" }; private val lengthAgain = module.chip["enoughAlready"].let { it == "true" || it == "1" }

    // ---- The pitches.
    private val shift: Int; private val pitches = IntArray(13)
    init { val t = module.tuning * 0.0625; var s = 0; fun at(n: Int) = Math.round(CLOCK / (t * 2.0.pow((n + 3).toFloat() / 12.0)) / 16).toInt()
        while (s < 14 && at((s - 4) * 12) > 0x7FF) s++
        shift = s; for (i in 0..12) pitches[i] = at(i + (s - 5) * 12) }
    /** Halved [n] times, to the nearest. */
    private fun halved(v: Int, n: Int) = (v shr n) + (v shr n - 1 and 1)
    private fun period(base: Int, by: Int, more: Int): Int {
        if (!linear) return base - by - more
        val o = base + by + more; val c = (o shr 7).coerceAtLeast(0); val n = c / 12 - shift; var root = pitches[c % 12]; var next = pitches[c % 12 + 1] - root
        if (n < 0) return 0x7FF
        if (n > 0) { root = halved(root, n); next = halved(next, n) }
        return root + (next * (o and 127) shr 7)
    }
    private fun base(note: Int): Int { if (linear) return note shl 7; val n = Math.floorDiv(note, 12) - shift; val root = pitches[Math.floorMod(note, 12)]; return if (n > 0) halved(root, n) else root }

    // ---- What an instrument does each tick.
    private inner class Steps(val m: FurSong.Macro?, val volume: Boolean) {
        var pos = 0; var last = 0; var delay = 0; var value = 0; var has = false; var had = false; var really = false; var finished = false; var will = false; var linger = false; var began = true; var masked = false; var down = false; var kind = 0
        fun clear() { pos = 0; last = 0; kind = 0; delay = 0; has = false; had = false; really = false; will = false; linger = false; began = true; down = false; value = 0 }
        fun prepare(m: FurSong.Macro) { has = true; had = true; really = true; will = true; kind = m.open shr 1 and 3; linger = volume && lingers; down = false; val v = m.steps
            val low = v[0] shl 8; val high = v[1] shl 8 or 255; val phase = v[13]
            if (kind == 1) { pos = low; if (v[0] > v[1]) pos = pos or 255 }
            else if (kind == 2) when (v[12] and 3) {
                0 -> { pos = if (phase and 512 != 0) high + ((low - high) * (phase and 511) shr 9) else low + ((high - low) * phase shr 9); down = phase and 512 != 0 }
                1 -> pos = low + ((high - low) * phase shr 10); 2 -> pos = phase shl 6 } }
        fun step(m: FurSong.Macro, released: Boolean) {
            if (masked) { had = false; has = false; return }
            if (released && kind == 1 && last < 3) delay = 0
            if (released && kind == 0 && pos < m.release && m.release < m.size && m.open and 8 != 0) { delay = 0; pos = m.release }
            if (delay > 0) { delay--; if (!linger) had = false; return }
            delay = if (began && m.delay > 0) m.delay else m.speed - 1
            began = false; finished = really != has; really = has; had = really
            if (!has) return
            val v = m.steps
            when (kind) {
                0 -> { last = pos; value = v[pos++]
                    if (pos > m.release && !released) { if (m.loop < m.size && m.loop < m.release) pos = m.loop else pos-- }
                    if (pos >= m.size) { if (m.loop < m.size && (m.loop >= m.release || m.release >= m.size)) pos = m.loop else if (linger) pos-- else has = false } }
                // Upside down when it begins higher than it goes: the same with every way turned.
                1 -> { if (released && last < 3) last = 3; val turned = v[0] > v[1]; val s = if (turned) -1 else 1; val low = v[0] shl 8 or if (turned) 255 else 0; val top = v[1] shl 8 or if (turned) 0 else 255; val hold = v[5] shl 8 or if (turned) 0 else 255
                    fun fall(by: Int, to: Int): Boolean { pos -= s * by; return (s * pos <= s * to).also { if (it) pos = to } }
                    when (last) {
                        0 -> { pos += s * v[2]; if (s * pos >= s * top) { pos = top; last = 1; delay = v[3] } }
                        1 -> if (fall(v[4], hold)) { last = 2; delay = v[6] }
                        2 -> if (fall(v[7], low)) last = 4
                        3 -> if (fall(v[8], low)) last = 4
                        4 -> { pos = low; if (!linger) has = false } }
                    value = pos shr 8 }
                2 -> { val turned = v[0] > v[1]; val s = if (turned) -1 else 1; val low = v[0] shl 8 or if (turned) 255 else 0; val top = v[1] shl 8 or if (turned) 0 else 255; val by = v[11]
                    when (v[12] and 3) {
                        0 -> { if (down) { pos -= s * by; if (s * pos < s * low) { down = false; pos += s * by * 2 } } else { pos += s * by; if (s * pos > s * top) { down = true; pos -= s * by * 2 } }; value = pos shr 8 }
                        1 -> { pos += s * by; if (s * pos > s * top) pos -= top - low; value = pos shr 8 }
                        2 -> { pos = pos + by and 0xFFFF; value = if (pos and 0x8000 != 0) v[1] else v[0] } } } }
        }
    }

    // ---- The wave channel's shape.
    private inner class Shape {
        val wave = IntArray(32); private val one = IntArray(32); private val two = IntArray(32); private var s: FurSong.Synth? = null
        private var pos = 0; private var stage = 0; private var back = false; private var count = 0; private var first = false; private var changed = false
        fun different(): Boolean { if (changed) { changed = false; return true }; return first }
        private fun load(n: Int, to: IntArray) { val w = module.waves.getOrNull(n) ?: module.waves.firstOrNull() ?: PLAIN; for (i in 0..31) to[i] = if (w.top < 1 || w.steps.isEmpty()) 0 else (w.steps[i * w.steps.size / 32] * 15 / w.top).coerceIn(0, 15) }
        fun pick(n: Int, force: Boolean = false) { load(n, one); val e = s?.effect ?: 0; if (s == null || force || e in 0..4) one.copyInto(wave); first = true }
        fun begin(i: FurSong.Instrument, new: Boolean) { val w = i.synth; if ((w == null) != (s == null)) changed = true; s = w; if (w != null && (new || !w.whole)) { pos = 0; stage = 0; back = false; count = 0; pick(w.first, true); load(w.second, two); first = true } }
        fun tick(): Boolean { var updated = first; first = false; val w = s ?: return updated; if (--count > 0) return updated
            for (k in 0..w.speed) { val o = wave[pos]; var end = {}
                val n = when (w.effect) {
                    1 -> 15 - o; 2 -> (o + minOf(15, w.a)).let { if (it >= 15) it - 15 else it }; 3 -> (o - minOf(15, w.a)).let { if (it < 0) it + 15 else it }
                    4 -> (128 + o * (256 - w.a) + wave[(pos + 1) % 32] * w.a shr 8).coerceIn(0, 15)
                    5 -> { end = { stage = (stage + 1) % 32 }; one[(pos + stage) % 32] }
                    6 -> { end = { stage = (stage + w.a) % 32 }; one[pos] + one[(pos + stage) % 32] shr 1 }
                    129 -> { end = { stage = 1 - stage }; if (stage and 1 != 0) one[pos] else two[pos] }
                    130 -> { end = { stage = minOf(512, stage + 1 + w.a) }; one[pos] + ((two[pos] - one[pos]) * stage shr 9) }
                    131 -> { end = { if (back) { stage -= 1 + w.a; if (stage <= 0) { back = false; stage = 0 } } else { stage += 1 + w.a; if (stage >= 256) { back = true; stage = 256 } } }; one[pos] + ((two[pos] - one[pos]) * stage shr 8) }
                    132 -> (o + two[pos]).let { if (it >= 15) it - 15 else it }; 133 -> (o - two[pos]).let { if (it < 0) it + 15 else it }
                    134 -> { end = { stage = (stage + 1) % 64 }; ((pos + stage) % 64).let { if (it >= 32) two[it - 32] else one[it] } }
                    135 -> { end = { stage = (stage + w.a) % 32 }; one[pos] + two[(pos + stage) % 32] shr 1 }
                    136 -> { end = { stage = minOf(w.b, stage + w.a) }; one[Math.floorMod(pos + two[pos] * (w.b - stage) * 32 / (64 * 16), 32)] }
                    else -> break }
                wave[pos] = n; if (n != o) updated = true
                if (++pos >= 32) { pos = 0; end() } }
            count = w.rate; return updated }
    }

    // ---- A channel of the chip.
    private inner class Voice(val c: Int) {
        var freq = 0; var base = if (linear) 0x1E00 else 0; var fixed: Int? = null; var pitch = 0; var bend = 0; var up = 0; var ins = -1; var note = 0
        var active = false; var insNew = true; var moved = false; var keyOn = false; var keyOff = false; var inPorta = false; var raw = false; var vol = 15; var outVol = 15
        var duty = 0; var sweep = 0; var sweepNew = false; var released = false; var soft = false; var killIt = false; var endless = false; var hack = false; var wave = -1; var lastKill = 0
        var volume = 0; var dir = 0; var fade = 0; var length = 0; var at = 0; var wait = 0
        private var i: FurSong.Instrument? = null; private var let = false; private val masks = HashSet<Int>(); private var running = emptyList<Steps>(); private val none = Steps(null, false)
        var vols = none; var arps = none; var duties = none; var waves = none; var bends = none; var pans = none; var resets = none
        val reg = 0x10 + 5 * c
        private fun steps(n: Int, was: Steps) = Steps(i?.macros?.get(n)?.takeIf { it.size > 0 }, n == 0).also { it.masked = n in masks; it.finished = was.finished }
        fun begin(ins: FurSong.Instrument?) { i = ins; let = false; vols = steps(0, vols); arps = steps(1, arps); duties = steps(2, duties); waves = steps(3, waves); bends = steps(4, bends); pans = steps(12, pans); resets = steps(14, resets)
            running = listOf(vols, arps, duties, waves, bends, pans, resets).filter { it.m != null && !it.masked }; running.forEach { it.prepare(it.m!!) }; bend = 0; up = 0; fixed = null }
        fun next() = running.forEach { it.step(it.m!!, let) }
        fun release() { let = true; released = true }
        private fun named(n: Int) = when (n) { 0 -> vols; 1 -> arps; 2 -> duties; 3 -> waves; 4 -> bends; 12 -> pans; 14 -> resets; else -> null }
        fun mask(n: Int, off: Boolean) { if (off) masks += n else masks -= n; named(n)?.let { it.masked = off; if (!off) it.has = it.really } }
        fun again(n: Int) { val s = named(n) ?: return; val m = s.m ?: return; if (!s.masked) { s.clear(); s.prepare(m) } }
        fun toBase(n: Int): Int { raw = n and RAW != 0; return if (raw) n and RAW.inv() else base(n) }
        fun hz(): Int = if (raw) base + bend else if (!linear) period(base, pitch, bend) else fixed?.let { period(it shl 7, pitch, bend) } ?: period(base + (up shl 7), pitch, bend)
        fun lengths() = (duty and 3 shl 6) or (63 - (length and 63))
        fun envelope() = volume shl 4 or (fade and 7) or (dir and 1 shl 3)
    }
    private fun instrument(n: Int) = module.instruments.getOrNull(n) ?: NOTHING
    /** A step of the arpeggio on [note], where it isn't added while a note slides. */
    private fun arp(note: Int, v: Int) = fixed(v, 24) ?: (note + v)
    private fun fixed(v: Int, more: Int): Int? = if (v < 0) { if (v and FIXED == 0) (v or FIXED) + more + 60 else null } else if (v and FIXED != 0) (v and FIXED.inv()) + more + 60 else null
    private fun scaled(a: Int, b: Int) = if (ceil) (a * b + 14) / 15 else a * b / 15

    private var voices = List(4) { Voice(it) }; private var shape = Shape(); private var pan = 0xFF; private var turned = 0; private var turns = 0; private var mute = false
    private fun write(r: Int, v: Int) { if (!mute) out(r, v and 255) }
    private fun chipReset() { voices = List(4) { Voice(it) }; shape = Shape(); pan = 0xFF; turned = 0; turns = 0; out(0x26, 0); out(0x26, 0x8F); out(0x10, 0); out(0x25, pan); out(0x24, 0xFF) }
    private fun putWave() { val n = IntArray(32) { shape.wave[it + turned and 31] xor if (inverted) 15 else 0 }; write(0x1A, 0); for (i in 0..15) write(0x30 + i, n[2 * i] shl 4 or n[2 * i + 1]); turned = turned and 31 }

    private fun chipTick() {
        if (noClick && voices[2].freq > 0) { turns += (CLOCK / 2 / maxOf(hz, 1.0)).toInt(); turned += turns / voices[2].freq; turns %= voices[2].freq }
        for (v in voices) { val c = v.c; val reg = v.reg
            v.next()
            if (v.soft && v.vols.had) { v.outVol = scaled(v.vol and 15, minOf(15, v.vols.value)).coerceAtLeast(0); v.endless = true
                if (c == 2) write(reg + 2, LEVELS[v.outVol]) else { v.fade = 0; v.dir = 1; v.volume = v.outVol; if (!v.keyOn) v.killIt = true } }
            if (newArp && c != 3) { if (v.arps.had) { val f = fixed(v.arps.value, 0); v.fixed = f; if (f == null) v.up = v.arps.value; v.moved = true } }
            else if (v.arps.had && !v.raw) { if (c == 3) v.base = arp(v.note, v.arps.value).coerceIn(0, 255) else if (!v.inPorta) v.base = v.toBase(arp(v.note, v.arps.value)); v.moved = true }
            if (v.duties.had) { v.duty = v.duties.value and 255
                if (c == 3) v.moved = true else if (c != 2) write(reg + 1, v.lengths()) else { write(reg + 1, v.length xor 255); if (!v.soft && on("waveDutyIsVol")) write(reg + 2, LEVELS[v.duties.value and 3 shl 2]) } }
            if (c == 2 && v.waves.had && (v.wave != v.waves.value || shape.different())) { v.wave = v.waves.value; shape.pick(v.wave); if (!v.keyOff) v.keyOn = true }
            if (v.pans.had) { val p = v.pans.value; pan = pan and (0x11 shl c).inv() or (p and 1 shl c) or (p and 2 shl c + 3); write(0x25, pan) }
            if (v.bends.had) { v.bend = if (v.bends.m!!.mode != 0) (v.bend + v.bends.value).coerceIn(-32768, 32767) else v.bends.value; v.moved = true }
            if (v.resets.had && v.resets.value == 1) { v.keyOn = true; if (c == 2) { turned = 0; turns = 0 } }
            if (c == 2 && v.active && shape.tick()) { putWave(); if (!v.keyOff) v.keyOn = true }
            if (v.active && --v.wait <= 0) steps(v)
            if (v.sweepNew) { v.sweepNew = false; if (c == 0) write(reg, v.sweep) }
            if (v.moved || v.keyOn || v.keyOff) {
                if (c == 3) v.freq = if (v.raw) v.base + v.bend and 0xF7 else noise(v.base + v.bend - 60)
                else { v.freq = v.hz(); if (!v.raw) v.freq = v.freq.coerceIn(1, 2047) }
                if (v.keyOn) if (c == 2) { write(reg, 0); write(reg, 0x80); write(reg + 1, v.length xor 255); write(reg + 2, LEVELS[v.outVol and 15]) } else { write(reg + 1, v.lengths()); write(reg + 2, v.envelope()); v.lastKill = v.volume }
                if (v.keyOff) write(reg + 2, if (c == 2) 0 else 8)
                val go = (if (v.keyOn || v.keyOff && c != 2) 0x80 else 0) or if (v.endless) 0 else 64
                if (c == 3) { write(reg + 3, v.freq and 255 or if (v.duty != 0) 8 else 0); write(reg + 4, go) } else { write(reg + 3, 2048 - v.freq); write(reg + 4, (2048 - v.freq shr 8 and 7) or go) }
                if (lengthAgain) write(reg + 1, if (c == 2) v.length xor 255 else v.lengths())
                v.keyOn = false; v.keyOff = false; v.moved = false }
            // Another volume without beginning the note again: up a step at a time, round by nothing.
            if (v.killIt) { if (c != 2) { var n = v.lastKill - v.outVol + 1; if (n < 0) n += 16; v.lastKill = v.outVol
                if (n != 1) { write(reg + 2, v.volume shl 4 or 8); repeat(n) { write(reg + 2, 0x09); write(reg + 2, 0x11); write(reg + 2, 0x08) } } }
                v.killIt = false }
            v.hack = false }
    }
    private fun steps(v: Voice) { v.wait = 0; val l = instrument(v.ins).steps; var n = 0
        while (v.at < l.size && n < 4) { val (what, d) = l[v.at]; var leave = false
            when (what) {
                0 -> if (!v.soft) { v.fade = d and 7; v.dir = d shr 3 and 1; v.volume = d shr 4 and 15; v.length = d shr 8; v.endless = v.length >= 64; if (v.endless) v.length = 255; v.keyOn = true }
                1 -> { v.sweep = d and 255; v.sweepNew = true }
                2 -> { v.wait = d + 1; leave = true }
                3 -> if (!v.released) { v.at--; leave = true }
                4 -> v.at = d - 1
                5 -> if (!v.released) v.at = d - 1 }
            v.at++; if (leave) break; n++ } }

    // ---- What a row asks of the chip.
    private fun noteOn(c: Int, n: Int?) { val v = voices[c]; val i = instrument(v.ins)
        if (n != null) { if (c == 3) { v.raw = n and RAW != 0; v.base = if (v.raw) n and 255 else n } else v.base = v.toBase(n); v.moved = true; v.note = n }
        v.active = true; v.keyOn = true; v.at = 0; v.wait = 0; v.released = false; v.soft = i.soft; v.begin(i)
        if (c == 2) { if (v.wave < 0) { v.wave = 0; shape.pick(0) }; shape.begin(i, v.insNew) }
        if ((v.insNew || i.always) && !v.soft) { val own = !v.hack && c != 2; if (own) v.volume = i.volume; v.fade = i.fade; v.dir = if (i.up) 1 else 0; v.length = i.length; v.endless = i.endless; if (own) v.outVol = v.volume }
        else if (v.soft && c != 2) { if (!on("brokenOutVol") && !v.vols.will) { v.outVol = v.vol; v.volume = v.outVol }; v.fade = 0; v.dir = 1; v.endless = true }
        if (c == 2 && v.soft) v.endless = true
        v.insNew = false }
    private fun noteOff(c: Int) { val v = voices[c]; v.active = false; v.keyOff = true; v.at = 0; v.wait = 0; v.begin(null) }
    private fun pick(c: Int, n: Int) { val v = voices[c]; if (v.ins == n) return; v.ins = n; v.insNew = true; val i = instrument(n)
        if (c != 2 && !i.soft) { v.volume = i.volume; v.fade = i.fade; v.dir = if (i.up) 1 else 0; v.length = i.length; v.endless = i.endless; v.outVol = v.volume; if (on("gbInsAffectsEnvelope")) write(v.reg + 2, v.envelope()) } }
    private fun volume(c: Int, n: Int) { val v = voices[c]; v.vol = n; v.outVol = n; if (c == 2) write(0x1C, LEVELS[n and 15])
        if (!v.soft) { v.volume = v.vol; v.hack = true }
        else if (c != 2) { if (v.vols.will && !v.vols.finished) v.outVol = scaled(v.vol and 15, minOf(15, v.vols.value)); v.volume = v.outVol; if (!v.keyOn && v.active) v.killIt = true; v.moved = true } }
    private fun pitch(c: Int, n: Int) { voices[c].pitch = n; voices[c].moved = true }
    /** Whether it's there. */
    private fun slide(c: Int, by: Int, to: Int): Boolean { val v = voices[c]; val t = v.toBase(to); val there = if (t > v.base) { v.base += by; v.base >= t } else { v.base -= by; v.base <= t }; if (there) { v.base = t; v.inPorta = false }; v.moved = true; return there }
    private fun legato(c: Int, n: Int) { if (c == 3) return; val v = voices[c]; val a = v.arps.value; v.base = v.toBase(n + if (!v.raw && v.arps.will && (a ushr 30 == 0 || a ushr 30 == 3) && !newArp) a else 0); v.moved = true; v.note = n }
    private fun sliding(c: Int, on: Boolean, really: Boolean = false) { val v = voices[c]; if (v.active && really && on("resetMacroOnPorta")) v.begin(instrument(v.ins)); if (!v.inPorta && on && !on("brokenPortaArp") && v.arps.will && !newArp) v.base = v.toBase(v.note); v.inPorta = on }
    private fun panning(c: Int, l: Int, r: Int) { var p = (if (l > 0) 0x10 else 0) or if (r > 0) 1 else 0; if (p == 0) p = 0x11; pan = pan and (0x11 shl c).inv() or (p shl c); write(0x25, pan) }
    /** One only a Game Boy has, done after the note: whether [fx] is that. */
    private fun chipEffect(c: Int, fx: Int, x: Int): Boolean { val v = voices[c]; when (fx) {
        0x10 -> if (c == 2) { v.wave = x; shape.pick(x); if (v.active) v.keyOn = true }
        0x11, 0x12 -> { v.duty = x; if (c != 2) { v.moved = true; write(v.reg + 1, (x and 3 shl 6) or (63 - (instrument(v.ins).length and 63))) } }
        0x13 -> if (c == 0) { v.sweep = v.sweep and 8 or (x and 0x77); v.sweepNew = true }
        0x14 -> if (c == 0) { v.sweep = v.sweep and 0xF7 or if (x and 1 != 0) 8 else 0; v.sweepNew = true }
        else -> return false }; return true }

    // ---- The song.
    private inner class Line(val c: Int) {
        var note = -1; var before = -1; var ins = -1; var pitch = 0; var speed = -1; var target = 0; var vol = MAX; var volSpeed = 0; var volTarget = -1; var cut = -1; var volCut = -1; var legatoIn = -1; var legatoBy = 0; var delay = 0; var delayOrder = 0; var delayRow = 0; var again = 0; var againIn = 0
        var depth = 0; var rate = 0; var pos = 0; var form = 0; var fine = if (linear) 15 else 4; var tremolo = 0; var tremoloRate = 0; var tremoloPos = 0; var panDepth = 0; var panRate = 0; var panPos = 0; var panSpeed = 0
        var arp = 0; var stage = -1; var arpIn = 1; var arpSpeed = part.arp.coerceAtLeast(1); var left = 255; var right = 255; var lastVibrato = 0; var lastPorta = 0; var cutKind = 0
        var play = false; var legato = false; var stops = false; var on = false; var off = false; var stopOff = false; var yielding = false; var inPorta = false; var resetLater = false; var short = false; var wasShort = false; var resetArp = false
        fun bent(v: Int = VIBRATO[pos]) = pitch(c, pitch + (depth * v * fine shr 4) / 15)
        fun loud() = volume(c, vol shr 8)
        fun halt() { target = 0; speed = -1 }
        fun fade(by: Int) { volSpeed = by; volTarget = -1; tremolo = 0; tremoloRate = 0 }
        fun fades(x: Int, step: Int) { if (x != 0) fade(if (x and 15 != 0) -(x and 15) * step else (x shr 4) * step) else { volSpeed = 0; volTarget = -1 } }
        fun multiplied() = if (linear && note and RAW == 0) speed * slide else speed
        fun turnOff() { on = false; off = true; if (inPorta && offResets) { if (stopOff) { halt(); stopOff = false }; resetLater = true } }
    }
    private var lines = List(4) { Line(it) }; private var speeds = part.speeds.copyOf(); private var tempo = part.tempo; private var per = part.per; private var speedAt = 0; private var nextSpeed = 0
    /** How often it ticks now. */
    var hz = part.hz; private set
    private var order = 0; private var row = 0; private var ticks = 1; private var gathered = 0; private var toOrder = -1; private var toRow = 0; private var ended = false; private var walked = BooleanArray(1 shl 16); private var first = false; private var stopping = false; private var seeking = false
    override var done = false; private set
    private val coming get() = ticks - (gathered + tempo) / per <= 0
    override val begins get() = if (coming && !stopping) order shl 8 or row else null
    override fun start() = reset()
    private fun reset() { lines = List(4) { Line(it) }; speeds = part.speeds.copyOf(); tempo = part.tempo; per = part.per; first = false; stopping = false; nextSpeed = speeds[0]; hz = part.hz; chipReset() }
    private fun cell(c: Int, order: Int, row: Int, k: Int) = if (row >= part.rows) -1 else part.patterns[c shl 8 or part.order[c][order]]?.get(row * FurSong.WIDTH + k) ?: -1

    override fun tick() { if (done) return
        for (l in lines) if (l.delay > 0 && --l.delay == 0) row(l, true)
        gathered += tempo
        while (gathered >= per) { gathered -= per
            if (--ticks <= 0) { if (stopping) { done = true; break }
                if (ended && !seeking && flag("loopModality") != 2) begin()
                ended = false; nextRow(); break } }
        if (gathered > 1023) gathered = 1023
        if (done) { for (r in intArrayOf(0x12, 0x17, 0x1A, 0x21)) out(r, 0); return }
        for (l in lines) each(l)
        first = false; chipTick()
    }
    /** Around it goes: from the start, or, when it loops to somewhere further on, as it was by then. */
    private fun begin() { reset(); if (order == 0) return
        val goal = order; order = 0; row = 0; ended = false; speedAt = 0; walked.fill(false); seeking = true; mute = true
        fun go() { var n = 0
            while (order < goal) { tick(); if (done || ended || n++ > 200000) return }
            val o = order; while (ticks > 1) { tick(); if (done || ended || o != order || coming) break } }
        go(); mute = false; seeking = false; for (v in voices) v.insNew = true; out(0x25, pan); putWave(); for (l in lines) { l.cut = -1; l.cutKind = 0 } }

    private fun nextRow() {
        for (l in lines) { if (strict != 2) l.delay = 0; row(l, false) }
        walked[order shl 8 or row] = true
        if (toOrder != -1) { row = toRow.coerceAtMost(255); toRow = 0; if (toOrder == -2) toOrder = order + 1; order = toOrder; toOrder = -1; if (order >= part.order[0].size) { order = 0; around() } }
        else if (++row >= part.rows) { if (stopping) row = part.rows - 1 else { row = 0; if (++order >= part.order[0].size) { order = 0; around() } } }
        if (!ended && !stopping && walked[order shl 8 or row]) around()
        if (on("brokenSpeedSel")) { val b = speeds.getOrElse(1) { speeds[0] }; val a = speeds[0]; val turn = (row and 1 != 0) == (part.rows and 1 != 0 && order and 1 != 0); ticks = if (turn) b else a; nextSpeed = if (turn) a else b }
        else { if (speedAt >= speeds.size) speedAt = 0; ticks = speeds[speedAt]; speedAt = (speedAt + 1) % speeds.size; nextSpeed = speeds[speedAt] }
        if (on("oneTickCut")) for (l in lines) { val n = cell(l.c, order, row, FurSong.NOTE); if (n == -1 || n >= FurSong.OFF || l.legato) continue
            var more = 0; var cut = true
            for (j in 0 until part.columns[l.c]) { val fx = cell(l.c, order, row, FurSong.FX + 2 * j); val x = cell(l.c, order, row, FurSong.FX + 2 * j + 1); if (x > 0 && (fx == 3 || fx == 6 || fx == 0xEA)) { cut = false; break }; if (fx == 0xED && x > 0) { more = x; break } }
            if (cut && l.cut <= 0) { l.cut = ticks + more; l.cutKind = 0 } }
        first = true
    }
    private fun around() { ended = true; walked.fill(false) }

    private fun row(l: Line, late: Boolean) { val c = l.c; val o = if (late) l.delayOrder else order; val r = if (late) l.delayRow else row
        val effects = List(part.columns[c]) { j -> cell(c, o, r, FurSong.FX + 2 * j) to cell(c, o, r, FurSong.FX + 2 * j + 1).let { if (it == -1) 0 else it and 255 } }
        if (!late) { var wait = false; val last = order >= part.order[0].size - 1
            for ((fx, x) in effects) when (fx) {
                0x09 -> if (module.grooves.isEmpty()) { if (x > 0) speeds[0] = x } else module.grooves.getOrNull(x)?.let { speeds = it.copyOf(); speedAt = 0 }
                0x0F -> if (x > 0) speeds[if (speeds.size == 2 && module.grooves.isEmpty()) 1 else 0] = x
                0xFD -> if (x > 0) tempo = x; 0xFE -> if (x > 0) per = x
                0x0B -> if (toOrder == -1 || jumps == 0) { toOrder = x; if (jumps != 0) toRow = 0 }
                0x0D -> if (!last || !endJump) when (jumps) { 2 -> { toOrder = -2; toRow = x }; 1 -> if (toOrder < 0) { toOrder = -2; toRow = x }; else -> { if (toOrder < 0) toOrder = -2; toRow = x } }
                0xED -> if (x != 0 && (strict == 2 || if (strict == 1) x <= nextSpeed else x < nextSpeed)) { l.delay = x; l.delayOrder = o; l.delayRow = r; wait = true } }
            if (wait) return }
        val i = cell(c, o, r, FurSong.INSTRUMENT); val new = i != -1 && i != l.ins
        if (new) { pick(c, i); l.ins = i; if (oldSlides && l.vol == MAX + 1) { l.vol = MAX; l.loud() } }
        val n = cell(c, o, r, FurSong.NOTE)
        when (n) { -1 -> {}
            FurSong.OFF -> { l.turnOff(); noteOff(c) }
            FurSong.RELEASE -> { l.turnOff(); voices[c].release() }
            FurSong.MACRO_RELEASE -> voices[c].release()
            else -> { val raw = n == FurSong.PITCHED
                if ((l.note and RAW == 0) == raw && l.speed > 0) { l.halt(); l.inPorta = false; sliding(c, false) }
                if (raw) l.arp = 0
                l.before = l.note; l.note = if (raw) RAW or (cell(c, o, r, FurSong.RAW) and if (c == 3) 0xFF else 0x7FF) else n; l.play = true
                if (!raw && l.arp != 0 && yields) l.yielding = true } }
        val v = cell(c, o, r, FurSong.VOLUME); var volTo = -1; var hold = false
        effects.firstOrNull { it.first == 0xD3 || it.first == 0xD4 }?.let { volTo = v shl 8; hold = it.second > 0 }
        if (v != -1 && !hold) { l.vol = v shl 8; l.loud() }
        l.again = 0; var lastSlide = -1; var porta = false; var sides = false
        for ((fx, x) in effects) when (fx) {
            0x08 -> { l.left = x shr 4 or (x and 0xF0); l.right = x and 15 or (x and 15 shl 4); sides = true }
            0x80 -> { l.left = minOf(255, (255 - x) * 2); l.right = minOf(255, x * 2); sides = true }
            0x81 -> { l.left = x; sides = true }; 0x82 -> { l.right = x; sides = true }
            0x83 -> if (x != 0) { l.panSpeed = if (x and 15 != 0) x and 15 else -(x shr 4); l.panDepth = 0; l.panRate = 0; l.panPos = 0 } else l.panSpeed = 0
            0x84 -> { if (l.panDepth == 0) l.panPos = 0; l.panDepth = x and 15; l.panRate = x shr 4; if (l.panDepth != 0) l.panSpeed = 0 }
            0x01, 0x02 -> if (!(firstOnly && (lastSlide == fx || lastSlide == ANY))) { lastSlide = fx
                if (x == 0) { l.halt(); l.inPorta = false; if (!arpOver) sliding(c, false) }
                else { l.target = far(l, fx == 1); l.speed = x; l.stops = true; l.stopOff = false; l.resetLater = false; l.wasShort = false; l.inPorta = false; if (!arpOver) sliding(c, true) } }
            0x03 -> if (x == 0) { l.halt(); l.inPorta = false; sliding(c, false) } else { l.lastPorta = x; porta = true; towards(l, x); lastSlide = ANY }
            0x04 -> { if (x != 0) l.lastVibrato = x; l.depth = x and 15; l.rate = x shr 4; l.bent() }
            0x05 -> { l.depth = if (x == 0) 0 else l.lastVibrato and 15; l.rate = if (x == 0) 0 else l.lastVibrato shr 4; l.bent(); l.fades(x, 64) }
            0x06 -> { if (x == 0 || l.lastPorta == 0) { l.halt(); l.inPorta = false; sliding(c, false) } else { porta = true; towards(l, l.lastPorta); lastSlide = ANY }; l.fades(x, 64) }
            0x07 -> { if (l.tremolo == 0) l.tremoloPos = 0; l.tremolo = x and 15; l.tremoloRate = x shr 4; if (l.tremolo != 0) { l.volSpeed = 0; l.volTarget = -1 } else l.loud() }
            0x0A -> l.fades(x, 64); 0xFA -> l.fades(x, 256)
            0x00 -> if (l.note and RAW == 0) { l.arp = x; if (x == 0 && on("arp0Reset")) l.resetArp = true }
            0x0C -> if (x != 0) { l.again = x; l.againIn = 0 }
            in 0xC0..0xC3 -> hz = maxOf(1, (fx and 3 shl 8) or x).toDouble(); 0xF0 -> hz = maxOf(1.0, x * 2 / 5.0)
            0xDC -> if (x > 0 && (strict == 2 || x < nextSpeed)) { l.volCut = x + 1; l.cutKind = 0 }
            0xD3, 0xD4 -> { val by = if (fx == 0xD3) x else 256 * x; l.tremolo = 0; l.tremoloRate = 0; l.volSpeed = if (volTo < 0) 0 else if (volTo > l.vol) by else -by; l.volTarget = if (l.volSpeed == 0) -1 else volTo }
            0xE0 -> if (x > 0) (if (on("arpSpeedGlobal")) lines else listOf(l)).forEach { it.arpSpeed = x }
            0xE1, 0xE2 -> if (l.note and RAW == 0) { l.target = l.note + if (fx == 0xE1) x and 15 else -(x and 15); l.speed = (x shr 4) * 4; l.stops = true; l.stopOff = offStops; l.resetLater = false
                if (x and 15 != 0) { l.inPorta = true; l.short = true; l.wasShort = true; if (!brokenShort) sliding(c, true); if (on("e1e2AlsoTakePriority")) lastSlide = ANY } else { l.inPorta = false; if (!brokenShort) sliding(c, false) } }
            0xE3 -> l.form = x; 0xE4 -> l.fine = x; 0xE5 -> { l.pitch = x - 0x80; l.bent() }
            0xE6 -> if (x and 15 != 0) { l.legatoIn = (x shr 4 and 7) + 1; l.legatoBy = if (x and 128 != 0) -(x and 15) else x and 15 } else { l.legatoIn = -1; l.legatoBy = 0 }
            0xE8, 0xE9 -> if (x and 15 != 0) { l.legatoIn = (x shr 4) + 1; l.legatoBy = if (fx == 0xE8) x and 15 else -(x and 15) } else { l.legatoIn = -1; l.legatoBy = 0 }
            0xE7, 0xEC -> if (x > 0 && (strict == 2 || x < nextSpeed)) { l.cut = x + 1; l.cutKind = if (fx == 0xE7) 2 else 0 }
            0xFC -> if (strict == 2 || x < nextSpeed) { l.cut = x + 1; l.cutKind = 1 }
            0xEA -> l.legato = x != 0
            0xF3, 0xF4 -> l.fade(if (fx == 0xF3) x else -x)
            0xF5 -> voices[c].mask(x, true); 0xF6 -> voices[c].mask(x, false); 0xF7 -> voices[c].again(x)
            0xF8, 0xF9 -> { l.volSpeed = 0; l.volTarget = -1; l.vol = if (fx == 0xF8) minOf(l.vol + x * 256, MAX) else maxOf(l.vol - x * 256, 0); l.loud() }
            0xFF -> stopping = true }
        if (sides) panning(c, l.left, l.right)
        if (new && (l.inPorta || porta) && on("newInsTriggersInPorta")) noteOn(c, null)
        if (l.play) { if (!on("continuousVibrato")) l.pos = 0; l.bent()
            if (l.legato && (!l.inPorta || on("brokenPortaLegato"))) legato(c, l.note)
            else if (l.inPorta && l.on && !l.short) { if (on("e1e2StopOnSameNote") && l.wasShort) { l.speed = -1; if (!brokenShort) sliding(c, false); l.wasShort = false; l.inPorta = false } else l.target = l.note }
            else { noteOn(c, l.note); if (on("resetArpPhaseOnNewNote")) l.stage = -1 }
            l.play = false
            if (!l.on && l.resetLater) { l.halt(); l.resetLater = false; l.inPorta = false }
            if (!l.on && l.vol > MAX) { l.vol = MAX; l.loud() }
            l.on = true; l.off = false }
        l.short = false
        for ((fx, x) in effects) if (!chipEffect(c, fx, x) && (fx == 0xF1 || fx == 0xF2)) { l.target = far(l, fx == 0xF1); l.speed = x; l.stops = true; l.stopOff = false; l.resetLater = false; if (!arpOver) sliding(c, true); slide(c, l.multiplied(), l.target); l.halt(); l.inPorta = false; if (!arpOver) sliding(c, false) }
    }
    /** As far as a slide goes. */
    private fun far(l: Line, up: Boolean) = if (l.note and RAW != 0) (if (up) if (l.c == 3) 0xFF else 0x7FF else 0) or RAW else if (up) if (limit) 156 else 179 else if (limit) 84 else 0
    private fun towards(l: Line, by: Int) { l.target = l.note; if (l.note == l.before && !l.inPorta && on("buggyPortaAfterSlide")) l.speed = -1 else { l.speed = by; l.inPorta = true; l.wasShort = false }
        l.stops = true; if (l.on) l.play = false; l.stopOff = offStops; l.resetLater = false; sliding(l.c, true, true) }

    /** What goes on between rows. */
    private fun each(l: Line) { val c = l.c
        if (l.again != 0 && --l.againIn < 0) { l.againIn = l.again - 1; noteOn(c, null) }
        if (!lateStart || !first) {
            if (l.volSpeed != 0) { l.vol = l.vol and 255 or (voices[c].vol shl 8); val was = l.vol; l.vol += l.volSpeed
                if (l.volTarget != -1 && if (l.volSpeed > 0) l.vol >= l.volTarget else l.vol <= l.volTarget) { l.vol = if (l.volSpeed > 0) maxOf(was, l.volTarget) else minOf(was, l.volTarget); if (!keepSlide) { l.volSpeed = 0; l.volTarget = -1 }; l.loud() }
                if (l.vol > MAX) { l.vol = MAX; if (!keepSlide) { l.volSpeed = 0; l.volTarget = -1 } } else if (l.vol < 0) { if (!keepSlide) { l.volSpeed = 0; l.volTarget = -1 }; l.vol = if (oldSlides) MAX + 1 else 0 }
                l.loud() }
            else if (l.tremolo > 0) { l.tremoloPos = l.tremoloPos + l.tremoloRate and 127; volume(c, maxOf(0, l.vol - TREMOLO[l.tremoloPos] * l.tremolo) shr 8) } }
        if (l.panSpeed != 0) { var a = l.left; var b = l.right; if (l.panSpeed > 0) { if (b >= 255) a -= l.panSpeed else b += l.panSpeed } else if (a >= 255) b += l.panSpeed else a -= l.panSpeed; l.left = a.coerceIn(0, 255); l.right = b.coerceIn(0, 255); panning(c, l.left, l.right) }
        else if (l.panDepth > 0) { l.panPos = l.panPos + l.panRate and 255; val p = l.panPos and 63 shl 2; val a = when (l.panPos shr 6) { 0 -> p; 1 -> 255 - p; else -> 0 }; val b = when (l.panPos shr 6) { 2 -> p; 3 -> 255 - p; else -> 0 }; l.left = a * l.panDepth / 15 xor 255; l.right = b * l.panDepth / 15 xor 255; panning(c, l.left, l.right) }
        if (l.depth > 0) { l.pos = l.pos + l.rate and 63; val p = l.pos
            l.bent(when (l.form) { 1 -> maxOf(0, VIBRATO[p]); 2 -> minOf(0, VIBRATO[p]); 3 -> (if (p and 16 != 0) 32 - (p and 31) else p and 31).let { if (p and 32 != 0) -it else it } shl 3; 4 -> p shl 1; 5 -> -p shl 1; 6 -> if (p >= 32) -127 else 127
                7 -> { chance = chance * 1103515245 + 12345; (chance ushr 16 and 255) - 128 }; 8 -> if (p >= 32) 0 else 127; 9 -> if (p >= 32) 0 else -127; 10 -> VIBRATO[p shr 1]; 11 -> VIBRATO[32 or (p shr 1)]; else -> VIBRATO[p] }) }
        if (l.legatoIn > 0 && --l.legatoIn < 1) { l.note += l.legatoBy; legato(c, l.note); l.legatoIn = -1; l.legatoBy = 0 }
        if ((!lateStart || !first) && (l.on || l.off) && l.speed > 0 && slide(c, l.multiplied(), l.target) && l.stops && targetResets) { l.speed = 0; l.before = l.note; l.note = l.target; l.inPorta = false; legato(c, l.note) }
        if (l.cut > 0 && --l.cut < 1) if (l.cutKind == 2) voices[c].release() else { l.before = l.note
            if (l.inPorta && offResets) { l.off = true; l.on = false; if (l.stopOff) { l.halt(); l.stopOff = false }; sliding(c, false); l.resetLater = true }
            if (l.cutKind == 1) voices[c].release() else noteOff(c) }
        if (l.volCut > 0 && --l.volCut < 1) { l.vol = 0; l.loud() }
        if (l.resetArp) { legato(c, l.note); l.resetArp = false }
        if (on("rowResetsArpPos") && first) l.stage = -1
        if (l.arp != 0 && !l.yielding && l.speed < 1) { if (--l.arpIn < 1) { l.arpIn = l.arpSpeed; l.stage = (l.stage + 1) % 3; legato(c, l.note + when (l.stage) { 1 -> l.arp shr 4; 2 -> l.arp and 15; else -> 0 }) } }
        else l.yielding = false
    }
    private var chance = 1

    companion object {
        private const val CLOCK = 4194304.0; private const val FIXED = FurSong.FIXED; private const val RAW = Int.MIN_VALUE; private const val MAX = 0xFFF; private const val ANY = 0x1337
        private val NOTHING = FurSong.Instrument(); private val PLAIN = FurSong.Wave(IntArray(32) { it }, 31)
        /** The wave channel's four volumes. */
        private val LEVELS = IntArray(16) { intArrayOf(0, 0x60, 0x40, 0x20)[it shr 2] }
        private val VIBRATO = IntArray(64) { (127 * sin(it / 64.0 * 2 * PI)).toInt() }; private val TREMOLO = IntArray(128) { (255 * 0.5 * (1 - cos(it / 128.0 * 2 * PI))).toInt() }
        /** From low to high, four to a step of its clock. */
        internal fun noise(n: Int): Int = when { n <= 0 || n >= 68 -> 0; n >= 61 -> 68 - n; else -> (15 - (n - 1) / 4 shl 4) or (7 - (n - 1) % 4) }
    }
}
