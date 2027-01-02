package dev.oddgadgets.handheldstudio

import dev.oddgadgets.handheldstudio.HugeSong.Companion.cell
import kotlin.math.abs
import kotlin.math.log2
import kotlin.math.roundToInt

/** Hears what a song does on the sound chip while it plays ([GbRecorder]): [SongMidi] and [SongUge]. */
interface ChipEar {
    /** What's in its registers when it begins. */
    fun before(read: (Int) -> Int) {}
    /** The chip is told [v] in [reg] (0x10 = NR10), [t] seconds in. */
    fun write(t: Double, reg: Int, v: Int)
    /** Every 5 ms: how loud each channel is, 0..15 ([GbApu.level]). */
    fun look(t: Double, level: (Int) -> Int)
}

/**
 * Any song for the Game Boy's chip as one for hUGETracker, by listening to it: what made it doesn't matter, so LSDj's songs of every version and
 * GBS files go the same way. Its ticks are found from when the notes start ([grid]), each note becomes a row, and what a note does in its first 32 ticks (chords,
 * tables, slides, volume) the subpattern of an instrument; notes that do nearly the same share one, as there are only 15 for a channel kind.
 * What hUGETracker can't do is left out: samples, more than 16 waves, notes between two ticks. [hz]: how often the song's own player runs, as far as known.
 */
class SongUge(private val hz: Double, /** LSDj sets its waves going again all the time: only a volume and then a length begins a note. */ private val lsdj: Boolean = false) : ChipEar {
    private class Look(val t: Double, /** Period; for noise its register. */ val pitch: IntArray, val level: IntArray, val duty: IntArray, val wave: Int, val pan: Int, val master: Int)
    private val looks = ArrayList<Look>(); private val starts = List(4) { ArrayList<Double>() }
    private val io = IntArray(0x40); private val ram = IntArray(16); private var stirred = false
    private val waves = ArrayList<IntArray>(); private val known = HashMap<List<Int>, Int>(); private var wave = 0
    private var hit = -1.0; private var loaded = -1.0; private var sample = -1.0

    private fun period(c: Int) = io[0x13 + 5 * c] or (io[0x14 + 5 * c] and 7 shl 8)
    private fun start(c: Int, t: Double) { if (t - (starts[c].lastOrNull() ?: -1.0) > 0.004) starts[c] += t }

    override fun write(t: Double, reg: Int, v: Int) {
        if (reg in 0x30..0x3F) { ram[reg - 0x30] = v; stirred = true; if (reg == 0x30) { if (loaded >= 0 && t - loaded < 0.004) { sample = t; hit = -1.0 }; loaded = t }; return }
        if (reg !in 0x10..0x3F) return
        io[reg] = v
        when (reg) {
            0x14, 0x19 -> if (v and 0x80 != 0) ((reg - 0x14) / 5).let { if (!step(it, t, period(it), reg - 2)) start(it, t) }
            0x23 -> if (v and 0x80 != 0 && !step(3, t, io[0x22], 0x21)) start(3, t)
            0x1C -> if (v and 0x60 != 0) hit = t
            0x1B -> if (lsdj && hit >= 0) { start(2, hit); hit = -1.0 }
            // The others: a wave set going is a note when its pitch or its volume was set for it, not when only the wave changed.
            0x1E -> if (!lsdj && v and 0x80 != 0) { val p = period(2); if (hit >= 0 || p != last || looks.lastOrNull()?.level?.get(2) == 0) start(2, t); hit = -1.0; last = p }
        }
    }
    private var last = -1; private val set = IntArray(4) { -1 }
    private val again = DoubleArray(4) { -1.0 }
    /** Set going again only to be softer, or a tick after the last time: a step of its volume, no note. */
    private fun step(c: Int, t: Double, pitch: Int, volume: Int): Boolean { val same = set[c] == pitch; val soon = t - again[c] < 1.5 / hz; set[c] = pitch; again[c] = t; return same && (soon || io[volume] shr 4 < (looks.lastOrNull()?.level?.get(c) ?: 0)) }
    override fun look(t: Double, level: (Int) -> Int) {
        if (stirred) { stirred = false; val w = IntArray(32) { ram[it / 2] shr (if (it % 2 == 0) 4 else 0) and 15 }; wave = known.getOrPut(w.toList()) { waves += w; waves.size - 1 } }
        val quiet = sample >= 0 && t - sample < 0.02
        looks += Look(t, IntArray(4) { if (it < 3) period(it) else io[0x22] }, IntArray(4) { if (it == 2 && quiet) 0 else level(it) }, IntArray(2) { io[0x11 + 5 * it] shr 6 }, wave, io[0x25], io[0x24])
    }

    /** A note as it sounds, tick by tick until the next. */
    private class Shape(val row: Int, val delay: Int, val start: Int, /** Half tones over C-3; for noise a note of [HugePlayer.poly]. */ val pitch: DoubleArray, val level: IntArray, /** Duty, wave or short noise. */ val color: IntArray) { val base = pitch[0].roundToInt(); lateinit var by: Sound }
    /** An instrument and what it sounds like: 32 ticks, then from [loop] again. */
    private class Sound(val pitch: IntArray, val level: IntArray, val color: IntArray, val loop: Int, val made: HugeSong.Instrument) { var used = 0
        fun at(k: Int) = if (k < pitch.size) k else loop + (k - loop) % (pitch.size - loop)
        /** The chip's own envelope takes no notice of the table. */
        fun level(k: Int) = if (level.size == 96) level[minOf(k, 95)] else level[at(k)] }

    /** The ticks: how many a second, when the first is, and how many to a row, by turns ([a], [b]: swing). */
    internal class Grid(val hz: Double, val zero: Double, val a: Int, val b: Int) {
        fun row(tick: Int) = tick / (a + b) * 2 + if (tick % (a + b) >= a) 1 else 0
        fun start(row: Int) = row / 2 * (a + b) + row % 2 * a
        fun late(tick: Int) = tick - start(row(tick))
    }
    /** Rows are the longest steps nearly all notes fall on; the exact speed is what keeps them on it to the end of the song. */
    internal fun grid(): Grid {
        val all = starts.flatten().sorted(); val first = all.firstOrNull() ?: return Grid(hz, 0.0, 6, 6)
        val some = if (all.size > 3000) all.filterIndexed { i, _ -> i % (all.size / 3000 + 1) == 0 } else all
        fun fit(step: Double): Pair<Double, Double> { var re = 0.0; var im = 0.0; for (t in some) { val a = 2 * Math.PI * (t - first) / step; re += Math.cos(a); im += Math.sin(a) }; return Math.hypot(re, im) / some.size to Math.atan2(im, re) / (2 * Math.PI) * step }
        // LSDj's speed isn't known to the last digit, and over minutes that counts.
        val span = maxOf(1.0, some.last() - first); val wide = if (lsdj) 0.006 else 0.0003; var speed = hz; var top = -1.0
        for (n in 1..12) { var f = -wide; while (f <= wide) { val h = hz * (1 + f); val s = fit(n / h).first * (1 + 0.02 * n); if (s > top) { top = s; speed = h }; f += 0.1 * n / span / hz } }
        val zero = first + fit(1 / speed).second
        fun tick(t: Double) = ((t - zero) * speed).roundToInt()
        val at = some.map(::tick); val each = starts.map { l -> l.map(::tick).distinct() }; val count = each.sumOf { it.size }
        var best = Grid(speed, zero, 6, 6); top = -1.0
        for (two in 4..32) { val hits = IntArray(two); for (t in at) hits[Math.floorMod(t, two)]++
            for (a in maxOf(two / 2, 2)..minOf(two - 2, two * 3 / 4)) { val o = (0 until two).maxBy { hits[it] + hits[(it + a) % two] }; val g = Grid(speed, zero + (if (o == 0) 0 else o - two) / speed, a, two - a)
                // A note beside its row is only a bit harder to read; two of a channel in one row lose one. Even and long rows read best.
                val lost = each.sumOf { l -> (1 until l.size).count { k -> g.row(l[k] - o + two) == g.row(l[k - 1] - o + two) } }.toDouble() / count
                val worth = 1 - 2 * lost + 0.5 * (hits[o] + hits[(o + a) % two]) / at.size + 0.006 * minOf(two, 16) - (if (2 * a == two) 0.0 else 0.03)
                if (worth > top) { top = worth; best = g } } }
        // It begins with the row of its first note.
        return if (at.min() < Math.round((best.zero - zero) * speed) + best.a) best else Grid(speed, best.zero + best.a / speed, best.b, best.a)
    }

    /** What was heard until [until] (seconds) as a song; null when there wasn't a note. */
    fun song(name: String, by: String?, until: Double): HugeSong? {
        if (starts.all { it.isEmpty() }) return null
        val g = grid(); val ticks = ((until - g.zero) * g.hz).roundToInt().coerceAtLeast(1)
        // What there is at each tick: just before the next.
        var i = 0; val heard = Array(ticks) { n -> val t = g.zero + (n + 0.75) / g.hz; while (i < looks.size - 1 && looks[i + 1].t <= t) i++; looks[i] }
        val loud = Array(ticks) { IntArray(4) }; for (l in looks) { val n = Math.floor((l.t - g.zero) * g.hz).toInt(); if (n in 0 until ticks) for (c in 0..3) loud[n][c] = maxOf(loud[n][c], l.level[c]) }
        val shapes = List(4) { c -> val at = starts[c].map { ((it - g.zero) * g.hz).roundToInt() }.filter { it in 0 until ticks }.distinctBy { g.row(it) }
                // One without a sound ends the note before it.
                .let { l -> l.filterIndexed { k, from -> (from until (l.getOrNull(k + 1) ?: ticks)).any { (if (it == from) loud[it] else heard[it].level)[c] > 0 } } }
            at.mapIndexed { k, s -> val end = at.getOrNull(k + 1) ?: ticks; val n = end - s
                Shape(g.row(s), g.late(s), s, DoubleArray(n) { heard[s + it].pitch[c].let { p -> if (c < 3) half(p) else noise(p).toDouble() } }, IntArray(n) { if (it == 0) loud[s][c] else heard[s + it].level[c] },
                    IntArray(n) { heard[s + it].let { l -> when (c) { 2 -> l.wave; 3 -> l.pitch[3] shr 3 and 1; else -> l.duty[c] } } }) } }
        val kept = few(shapes[2]); val banks = listOf(sounds(0, shapes[0] + shapes[1], g), sounds(1, shapes[2], g), sounds(2, shapes[3], g))

        val rows = g.row(ticks - 1) + 1; val length = (rows + 63) / 64 * 64; val grid = List(4) { IntArray(length) { HugeSong.NOTHING } }
        fun put(c: Int, r: Int, fx: Int, param: Int): Boolean { val x = grid[c][r]; if (with(HugeSong) { x.effect or x.param } != 0) return false; grid[c][r] = with(HugeSong) { cell(x.note, x.instrument, fx, param) }; return true }
        for (c in 0..3) for (s in shapes[c]) grid[c][s.row] = cell(s.base.coerceIn(0, if (c < 3) 71 else 63), banks[maxOf(0, c - 1)].indexOf(s.by) + 1, if (s.delay > 0) 7 else 0, s.delay)
        // Swing: how long each row is.
        if (g.a != g.b) for (r in 0 until rows) { val v = if (r % 2 == 0) g.a else g.b; if ((3 downTo 0).none { put(it, r, 0xF, v) }) grid[3][r] = with(HugeSong) { cell(grid[3][r].note, grid[3][r].instrument, 0xF, v) } }
        // Where it goes back to the start.
        if (rows < length) (3 downTo 0).any { put(it, rows - 1, 0xD, 1) }
        // What's still sounding when it shouldn't.
        for (c in 0..3) for (s in shapes[c]) { val end = s.level.indexOfLast { it > 0 } + 1; if (s.level.size - end < 2 || s.by.level(end) == 0) continue; val at = s.start + end; val r = g.row(at); if (r > s.row || g.late(at) > 0) put(c, r, 0xE, g.late(at)) }
        // A slide that goes on after its instrument is done: straight to where it is by then.
        for (c in 0..2) for (s in shapes[c]) { var now = s.pitch[minOf(HugeSong.TABLE, s.pitch.size) - 1]; val still = s.by.loop == s.by.pitch.size - 1; var r = g.row(s.start + HugeSong.TABLE) + 1
            while (still && r < rows && g.start(r) < s.start + s.pitch.size) { val k = g.start(r) - s.start; val p = s.pitch[minOf(k + 1, s.pitch.size - 1)]; if (s.level[k] > 0 && abs(p - now) > 0.6 && with(HugeSong) { grid[c][r].note == NO_NOTE && grid[c][r].effect or grid[c][r].param == 0 }) { grid[c][r] = cell(p.roundToInt(), 0, 3, 0xFF); now = p }; r++ } }
        for ((fx, of) in listOf<Pair<Int, (Look) -> Int>>(8 to { it.pan }, 5 to { it.master })) { var had = if (fx == 8) 0xFF else 0x77
            for (r in 0 until rows) { val v = of(heard[minOf(ticks - 1, g.start(r) + g.b / 2)]); if (v == had) continue; if ((3 downTo 0).any { c -> put(c, r, fx, v) }) had = v } }

        val patterns = LinkedHashMap<List<Int>, Int>(); val orders = List(4) { c -> IntArray(length / 64) { n -> patterns.getOrPut(grid[c].slice(n * 64 until n * 64 + 64)) { patterns.size } } }
        val timer = if (abs(g.hz / ChipSource.SCREEN - 1) < 0.004) null else (256 - 4096 / g.hz).roundToInt().coerceIn(0, 255)
        fun full(b: List<Sound>, rest: (Int) -> HugeSong.Instrument) = List(15) { b.getOrNull(it)?.made ?: rest(it) }
        return HugeSong(name, by, "", listOf(full(banks[0]) { HugeSong.Instrument() }, full(banks[1]) { HugeSong.Instrument(wave = it) }, full(banks[2]) { HugeSong.Instrument() }), kept, g.a, timer, patterns.entries.associate { it.value to it.key.toIntArray() }, orders)
    }

    /** The 16 waves heard most; the others become the nearest of them. */
    private fun few(notes: List<Shape>): List<IntArray> { val time = IntArray(waves.size); for (s in notes) for (k in s.color.indices) if (s.level[k] > 0) time[s.color[k]]++
        val best = time.indices.filter { time[it] > 0 }.sortedByDescending { time[it] }.take(16)
        val near = IntArray(waves.size) { w -> best.indices.minByOrNull { b -> (0 until 32).sumOf { k -> (waves[w][k] - waves[best[b]][k]).let { it * it } } } ?: 0 }
        for (s in notes) for (k in s.color.indices) s.color[k] = near[s.color[k]]
        return List(16) { best.getOrNull(it)?.let(waves::get) ?: IntArray(32) } }

    /** At most 15 that together do what [notes] do, each note told which is its own ([Shape.by]). */
    private fun sounds(kind: Int, notes: List<Shape>, g: Grid): List<Sound> {
        val made = ArrayList<Sound>()
        fun off(s: Shape, x: Sound, enough: Double): Double { var d = 0.0; val n = minOf(s.level.size, 96)
            for (k in 0 until n) { val at = x.at(k); val l = s.level[k]; val m = x.level(k)
                d += minOf(6, abs(l - m)) * 0.25; if (l > 0) { val p = abs(s.pitch[k] - s.base - x.pitch[at]); d += if (p > 0.6) minOf(3.0, p) else 0.0; if (s.color[k] != x.color[at]) d += 0.7 }
                if (d / n > enough) return d / n }
            return d / n }
        // Long ones first: a short note can be the start of a longer one.
        for (s in notes.sortedByDescending { minOf(it.level.size, 64) }) { val near = made.minByOrNull { off(s, it, 9.0) }; if (near != null && off(s, near, 9.0) < 0.35) { s.by = near; near.used += minOf(64, s.level.size) } else { s.by = sound(kind, s, g).also { it.used = minOf(64, s.level.size); made += it } } }
        val best = made.sortedByDescending { it.used }.take(15)
        for (s in notes) if (s.by !in best) s.by = best.minBy { off(s, it, 9.0) }
        return best.filter { b -> notes.any { it.by === b } }
    }

    /** An instrument that does what [s] does. */
    private fun sound(kind: Int, s: Shape, g: Grid): Sound { val n = minOf(s.level.size, HugeSong.TABLE); val size = s.level.size
        val pitch = IntArray(HugeSong.TABLE) { k -> (s.pitch[minOf(k, n - 1)] - s.base).roundToInt().coerceIn(-36, 36) }; val color = IntArray(HugeSong.TABLE) { s.color[minOf(it, n - 1)] }
        // Volume: the chip's own envelope if one comes close, else set at each step.
        var volume = maxOf(1, s.level[0]); var up = false; var fade = 0; var level = IntArray(HugeSong.TABLE)
        fun envelope(v: Int, u: Boolean, f: Int, k: Int) = if (f == 0) v else (v + (if (u) 1 else -1) * Math.floor((k + 0.5) / g.hz * 64 / f).toInt()).coerceIn(0, 15)
        var steps = false
        if (kind == 1) steps = (0 until n).any { s.level[it] != s.level[0] } else {
            var least = 99.0; for (v in maxOf(1, volume - 1)..minOf(15, volume + 1)) for (u in listOf(false, true)) for (f in 0..7) { val m = minOf(size, 96); val e = (0 until m).sumOf { abs(envelope(v, u, f, it) - s.level[it]).toDouble() } / m; if (e < least - 0.001) { least = e; up = u; fade = f; volume = v } }
            if (least > 1.2) { steps = true; volume = maxOf(1, s.level[0]); up = false; fade = 0 } }
        for (k in level.indices) level[k] = if (steps) s.level[minOf(k, n - 1)] else envelope(volume, up, fade, k)
        // Where it goes round from, when it keeps doing something: the step that comes closest in what's heard after. Else it ends on a row that does nothing.
        val most = HugeSong.TABLE - 1
        val still = (minOf(n, most) - 1 downTo 1).firstOrNull { pitch[it] != pitch[it - 1] || color[it] != color[it - 1] || steps && level[it] != level[it - 1] } ?: 0
        var used = minOf(most, still + 1); var loop = used
        if (size > n && still > n - 14) { val m = minOf(size, 96); fun off(from: Int, last: Int) = (last until m).sumOf { k -> val at = if (from == last) last - 1 else from + (k - from) % (last - from)
                (if (abs(s.pitch[k] - s.base - pitch[at]) > 0.6) 1.0 else 0.0) + (if (s.color[k] != color[at]) 0.5 else 0.0) + abs(s.level[k] - level[at]).coerceAtMost(4) * 0.2 }
            var least = off(used, used); for (len in 2..16) for (last in most - 3..most) { val e = off(last - len, last) + 1 + len * 0.05; if (e < least) { least = e; loop = last - len; used = last } } }
        val table = if (still == 0) null else IntArray(HugeSong.TABLE) { k -> if (k > used) HugeSong.NOTHING else if (k == used) cell(instrument = if (loop == used) used + 1 else 0) else {
            // What came before: nothing, the row above, or the end of the round.
            fun new(v: IntArray) = k > 0 && v[k] != v[k - 1] || k == loop && v[k] != v[used - 1]
            val (fx, param) = when { steps && new(level) -> 0xC to level[k]; new(color) -> 9 to when (kind) { 0 -> color[k] shl 6; 1 -> color[k]; else -> color[k] shl 3 }; else -> 0 to 0 }
            cell(if (new(pitch)) pitch[k] + 36 else HugeSong.NO_NOTE, if (k == used - 1 && loop < used) loop + 1 else 0, fx, param) } }
        val i = HugeSong.Instrument(volume = volume, up = up, fade = fade, table = table)
        val done = when (kind) { 0 -> i.copy(duty = color[0]); 1 -> i.copy(level = when { s.level[0] >= 12 -> 1; s.level[0] >= 6 -> 2; else -> 3 }, wave = color[0]); else -> i.copy(short = color[0] == 1) }
        // The row that does nothing keeps what the last one did; the chip's envelope goes on.
        fun as32(v: IntArray) = if (loop < used) v.copyOf(used) else IntArray(used + 1) { v[minOf(it, used - 1)] }
        return Sound(as32(pitch), if (steps || kind == 1) as32(level) else IntArray(96) { envelope(volume, up, fade, it) }, as32(color), loop, done) }

    companion object {
        private fun half(p: Int) = (12 * log2(2004.0 / (2048 - minOf(p, 2047)))).coerceIn(0.0, 71.0)
        /** How fast the noise channel's register [r] (NR43) clocks its shift register, as log2 of hertz: 524288 / r / 2^(s+1). */
        internal fun speed(r: Int) = log2(524288.0 / (if (r and 7 == 0) 0.5 else (r and 7).toDouble()) / (1 shl (r shr 4) + 1))
        private val NOISES = DoubleArray(64) { speed(HugePlayer.poly(it)) }
        private fun noise(r: Int): Int { val s = speed(r); return NOISES.indices.minBy { abs(NOISES[it] - s) } }
    }
}
