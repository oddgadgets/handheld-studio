package dev.oddgadgets.handheldstudio

import dev.oddgadgets.handheldstudio.HugeSong.Companion.cell
import dev.oddgadgets.handheldstudio.HugeSong.Companion.effect
import dev.oddgadgets.handheldstudio.HugeSong.Companion.note
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * A MIDI file, or what was played on a keyboard, as a song for the Game Boy's chip ([HugeSong]), so everything that can be done with those can be done with it.
 * There are four voices: the part that leads and the rest are on the two pulses, the lowest on the wave, drums on the noise. What sounds together on
 * one voice becomes a chord as Game Boy music does it: its tones quickly after each other. It has one tempo, the one most of the file is in.
 */
object MidiSong {
    const val PROGRAM = "MIDI"; const val ENDING = "mid"
    /** A note: [from] and [to] in beats, [force] 1 to 127, [program] the General MIDI number of its instrument. */
    class Hit(val part: Int, val key: Int, val force: Int, val from: Double, val to: Double, val program: Int = 0, val drum: Boolean = false)

    fun looksLike(d: ByteArray) = head(d) != null
    private fun head(d: ByteArray): Int? { fun at(i: Int, s: String) = d.size > i + 14 && s.indices.all { d[i + it] == s[it].code.toByte() }
        // Some come wrapped in a RIFF.
        return if (at(0, "MThd")) 0 else if (at(0, "RIFF") && at(20, "MThd")) 20 else null }

    /** [data] as a song called [stem], unless it says what it's called; null when it's no MIDI file or has no notes. */
    fun read(data: ByteArray, stem: String): HugeSong? { val zero = head(data) ?: return null; return runCatching { File(data, zero).song(stem) }.getOrNull() }

    private class File(private val d: ByteArray, private var at: Int) {
        private fun byte() = d[at++].toInt() and 255
        private fun word() = byte() shl 8 or byte()
        private fun long() = word() shl 16 or word()
        private fun length(): Int { var v = 0; repeat(4) { val b = byte(); v = v shl 7 or (b and 127); if (b < 128) return v }; return v }
        private class Open(val key: Int, val force: Int, val from: Int, val program: Int, var let: Boolean = false)
        private var title: String? = null; private val tempos = ArrayList<Pair<Int, Int>>(); private val hits = ArrayList<Hit>(); private var beat = 480.0

        fun song(stem: String): HugeSong? {
            at += 4; val head = long(); val next = at + head; word(); val tracks = word(); val division = word(); at = next
            // Frames a second instead of beats: as if at 120.
            beat = if (division and 0x8000 != 0) (256 - (division shr 8)) * (division and 255) / 2.0 else maxOf(1, division).toDouble()
            var n = 0
            while (n < tracks && at + 8 <= d.size) { val id = long(); val size = long().toLong() and 0xFFFFFFFFL; val to = minOf(d.size.toLong(), at + size).toInt(); if (id == 0x4D54726B) { runCatching { track(n, to) }; n++ }; at = to }
            // The tempo most notes are in.
            val turns = tempos.sortedBy { it.first }; val bpm = if (turns.isEmpty()) 120.0 else 60e6 / (hits.groupingBy { h -> (turns.lastOrNull { it.first <= h.from * beat + 0.5 } ?: turns[0]).second }.eachCount().maxByOrNull { it.value }?.key ?: turns[0].second)
            return make(hits, bpm, title ?: stem) }

        private fun track(n: Int, end: Int) { var t = 0; var status = 0; val programs = IntArray(16); val loud = IntArray(16) { 100 }; val pedal = BooleanArray(16); val open = List(16) { ArrayList<Open>() }
            fun close(c: Int, o: Open) { open[c].remove(o); if (hits.size < 200_000) hits += Hit(n * 16 + c, o.key, (o.force * loud[c] / 100).coerceIn(1, 127), o.from / beat, maxOf(o.from + 1, t) / beat, o.program, c == 9) }
            while (at < end) { t += length(); var b = byte(); if (b < 128) { at--; b = status; if (b < 128) return } else if (b < 0xF0) status = b
                val c = b and 15
                when (b shr 4) {
                    8, 9 -> { val key = byte() and 127; val force = byte() and 127
                        if (b shr 4 == 9 && force > 0) { open[c].filter { it.key == key }.forEach { close(c, it) }; open[c] += Open(key, force, t, programs[c]) }
                        else open[c].firstOrNull { it.key == key && !it.let }?.let { if (pedal[c] && c != 9) it.let = true else close(c, it) } }
                    0xB -> { val what = byte(); val v = byte(); when (what) { 7 -> loud[c] = v.coerceAtMost(127); 64 -> { pedal[c] = v >= 64; if (v < 64) open[c].filter { it.let }.forEach { close(c, it) } }; 120, 123 -> open[c].toList().forEach { close(c, it) } } }
                    0xA, 0xE -> at += 2
                    0xC -> programs[c] = byte() and 127
                    0xD -> at++
                    else -> { val what = if (b == 0xFF) byte() else -1; val size = length(); val to = at + size
                        when (what) { 0x2F -> { at = end; break }; 0x51 -> tempos += t to (byte() shl 16 or word()).coerceAtLeast(1); 3 -> if (n == 0 && title == null) title = tuneText(d.copyOfRange(at, minOf(to, d.size))) }
                        at = to } } }
            for (c in 0..15) open[c].toList().forEach { close(c, it) } }
    }

    /** What a voice does from [row] until [to]: [tones] over [key], [force] in three steps. */
    private class Say(val row: Int, var to: Int, val key: Int, val tones: List<Int>, val force: Int, val struck: Boolean)

    /** [hits] as a song of [bpm] beats a minute; null when there are none. */
    fun make(hits: List<Hit>, bpm: Double, name: String): HugeSong? {
        if (hits.isEmpty()) return null
        val zero = floor(hits.minOf { it.from } / 4 + 0.01) * 4; val each = rows(hits)
        fun row(beat: Double) = ((beat - zero) * each).roundToInt().coerceAtLeast(0)
        val most = 64 * 1000; val played = hits.filter { row(it.from) < most }
        val (lead, second, low) = voices(played.filter { !it.drum }, ::row); val drums = played.filter { it.drum }.groupBy { row(it.from) }.map { (r, l) -> r to l.map { drum(it.key) to it.force }.maxBy { it.first.rank } }
        val end = maxOf(listOf(lead, second, low).flatten().maxOfOrNull { it.to } ?: 0, (drums.maxOfOrNull { it.first } ?: 0) + 1)
        val rows = ((end + 4 * each - 1) / (4 * each) * 4 * each).coerceAtMost(most); val length = (rows + 63) / 64 * 64

        // Its speed: the timer and so many ticks a row, as near as can be.
        val row = 60 / bpm.coerceIn(20.0, 400.0) / each * 4096; val (ticks, timer) = (2..40).flatMap { n -> (35..91).map { n to it } }.minBy { (n, m) -> abs(n * m / row - 1) * 100 + abs(m - 64) * 0.004 }
        val hz = 4096.0 / timer; val hold = if (hz > 80) 2 else 1

        val grid = List(4) { IntArray(length) { HugeSong.NOTHING } }
        fun fold(k: Int): Int { var n = k - 36; while (n < 0) n += 12; while (n > 71) n -= 12; return n }
        /** The [most] of [all] used most, and which of those each is. */
        fun <T> fifteen(all: List<T>, off: (T, T) -> Int): Pair<List<T>, Map<T, Int>> { val best = all.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.take(15).map { it.key }; return best to all.distinct().associateWith { x -> best.indices.minBy { off(x, best[it]) } } }
        fun lay(c: Int, l: List<Say>, sound: (Say) -> Int) { for ((k, s) in l.withIndex()) { grid[c][s.row] = cell(fold(s.key), sound(s)); if (s.to < minOf(rows, l.getOrNull(k + 1)?.row ?: rows)) grid[c][s.to] = cell(effect = 0xE) } }

        class Tone(val lead: Boolean, val struck: Boolean, val force: Int, val tones: List<Int>) { val all = listOf(lead, struck, force, tones); override fun equals(other: Any?) = other is Tone && all == other.all; override fun hashCode() = all.hashCode() }
        fun tone(s: Say, lead: Boolean) = Tone(lead, s.struck, s.force, s.tones)
        val (tones, toneOf) = fifteen(lead.map { tone(it, true) } + second.map { tone(it, false) }) { a, b -> (if (a.tones != b.tones) (if (b.tones.isEmpty()) 8 else 20) else 0) + abs(a.force - b.force) + (if (a.lead != b.lead) 2 else 0) + if (a.struck != b.struck) 3 else 0 }
        lay(0, lead) { toneOf.getValue(tone(it, true)) + 1 }; lay(1, second) { toneOf.getValue(tone(it, false)) + 1 }; lay(2, low) { it.force + 1 }
        val (noises, noiseOf) = fifteen(drums.map { (_, x) -> x.first to (x.second >= 72) }) { a, b -> (if (a.first == b.first) 0 else 2 + abs(a.first.note - b.first.note)) + if (a.second == b.second) 0 else 1 }
        for ((r, x) in drums) if (r < rows) grid[3][r] = cell(x.first.note, noiseOf.getValue(x.first to (x.second >= 72)) + 1)
        if (rows < length) (3 downTo 0).firstOrNull { grid[it][rows - 1].effect == 0 }?.let { grid[it][rows - 1] = grid[it][rows - 1] or cell(note = 0, effect = 0xD, param = 1) }

        val pulses = List(15) { n -> val x = tones.getOrNull(n) ?: return@List HugeSong.Instrument()
            HugeSong.Instrument(volume = (if (x.lead) VOLUMES else SOFTER)[x.force], fade = if (x.struck) 5 else 0, duty = if (x.lead) 2 else 1, table = if (x.tones.isEmpty()) null else round(listOf(0) + x.tones, hold)) }
        val hiss = List(15) { n -> val (x, loud) = noises.getOrNull(n) ?: return@List HugeSong.Instrument(); HugeSong.Instrument(volume = if (loud) x.volume else x.volume * 2 / 3, fade = x.fade, table = if (x.falls) fall(hold) else null) }
        val patterns = LinkedHashMap<List<Int>, Int>(); val orders = List(4) { c -> IntArray(length / 64) { n -> patterns.getOrPut(grid[c].slice(n * 64 until n * 64 + 64)) { patterns.size } } }
        return HugeSong(name, null, "", listOf(pulses, List(15) { HugeSong.Instrument(level = (3 - it).coerceIn(1, 3)) }, hiss), List(16) { TRIANGLE }, ticks, 256 - timer, patterns.entries.associate { it.value to it.key.toIntArray() }, orders)
    }

    /** Rows to a beat: the fewest that nearly all notes fall on. */
    private fun rows(hits: List<Hit>): Int { val some = if (hits.size > 4000) hits.filterIndexed { i, _ -> i % (hits.size / 4000 + 1) == 0 } else hits; val parts = hits.groupBy { if (it.drum) -1 else it.part }.values.map { l -> l.map { it.from }.distinct().sorted() }; val count = parts.sumOf { it.size }.toDouble()
        return intArrayOf(4, 3, 6, 8, 12, 16).minBy { n -> val off = some.sumOf { abs(it.from * n - Math.rint(it.from * n)) / n } / some.size
            val lost = parts.sumOf { l -> (1 until l.size).count { l[it] - l[it - 1] > 0.06 && Math.rint(l[it] * n) == Math.rint(l[it - 1] * n) } } / count
            off * 8 + lost * 3 + n * 0.02 } }

    /** Who plays what: the part that leads, the others, and the lowest. */
    private fun voices(hits: List<Hit>, row: (Double) -> Int): List<List<Say>> {
        val out = List(3) { ArrayList<Say>() }; if (hits.isEmpty()) return out
        val parts = hits.groupBy { it.part }; fun mean(p: Int) = parts.getValue(p).let { l -> l.sumOf { it.key }.toDouble() / l.size }
        val bass = if (parts.size < 2) null else parts.keys.minBy { mean(it) - if (parts.getValue(it)[0].program in 32..39) 24 else 0 }
        // High, one note at a time, and there most of the time.
        val top = (parts.keys - setOfNotNull(bass)).maxBy { p -> val l = parts.getValue(p); val at = l.map { row(it.from) }.distinct(); mean(p) / 12 + 2.0 * at.size / l.size + 2.0 * at.map { it / 16 }.distinct().size / hits.map { row(it.from) / 16 }.distinct().size }
        fun say(v: Int, r: Int, l: List<Hit>) { if (l.isEmpty()) return; val low = l.minBy { it.key }; val tones = if (v == 1) l.map { (it.key - low.key) % 12 }.filter { it > 0 }.distinct().sorted().take(3) else emptyList(); val h = if (v == 1) low else l[0]
            val force = l.maxOf { it.force }; val program = h.program
            out[v] += Say(r, maxOf(r + 1, l.maxOf { row(it.to) }), h.key, tones, if (force >= 88) 2 else if (force >= 48) 1 else 0, program < 16 || program in 24..31 || program in 45..47 || program in 104..115) }
        val high = hits.maxOf { it.key }
        for ((r, l) in hits.groupBy { row(it.from) }.toSortedMap()) { val now = l.sortedByDescending { it.key }.distinctBy { it.key }; val first: Hit?; val last: Hit?
            if (bass != null) { first = now.firstOrNull { it.part == top }; last = now.lastOrNull { it.part == bass } }
            else if (now.size > 1) { first = now[0]; last = now.last().takeIf { it.key < 60 && first.key - it.key >= 7 } }
            else { val x = now[0]; val under = out[0].lastOrNull()?.let { it.to > r && it.key > x.key + 6 } == true || x.key < 52 && high > 64; first = x.takeIf { !under }; last = x.takeIf { under && it.key < 60 } }
            say(0, r, listOfNotNull(first)); say(2, r, listOfNotNull(last)); say(1, r, now.filter { it !== first && it !== last }) }
        return out }

    /** The tones of a chord, [hold] ticks each, around and around. */
    private fun round(tones: List<Int>, hold: Int) = IntArray(HugeSong.TABLE) { k -> if (k >= tones.size * hold) HugeSong.NOTHING else cell(tones[k / hold] + 36, if (k == tones.size * hold - 1) 1 else 0) }
    /** A thud: down in a few ticks, and it stays there. */
    private fun fall(hold: Int) = IntArray(HugeSong.TABLE) { k -> when { k < 3 * hold -> cell(36 - 7 * (k / hold)); k == 3 * hold -> cell(instrument = k + 1); else -> HugeSong.NOTHING } }

    /** A drum on the noise channel. [rank]: which one is heard when there are more. */
    private enum class Drum(val note: Int, val volume: Int, val fade: Int, val rank: Int, val falls: Boolean = false) {
        KICK(30, 15, 2, 5, true), SNARE(44, 13, 2, 6), CLAP(48, 12, 2, 4), LOW_TOM(26, 13, 3, 3), HIGH_TOM(34, 13, 3, 3), CRASH(52, 12, 5, 7), OPEN_HAT(58, 8, 3, 2), RIDE(61, 7, 2, 1), HAT(60, 8, 1, 0) }
    private fun drum(key: Int) = when (key) { 35, 36 -> Drum.KICK; 38, 40 -> Drum.SNARE; 37, 39, 54, 75, 76, 77 -> Drum.CLAP; 41, 43, 45, 61, 64, 66 -> Drum.LOW_TOM; 47, 48, 50, 60, 62, 63, 65 -> Drum.HIGH_TOM; 49, 52, 55, 57 -> Drum.CRASH; 46 -> Drum.OPEN_HAT; 51, 53, 59 -> Drum.RIDE; else -> Drum.HAT }

    private val VOLUMES = intArrayOf(7, 11, 14); private val SOFTER = intArrayOf(4, 7, 9)
    private val TRIANGLE = IntArray(32) { if (it < 16) it else 31 - it }
}
