package dev.oddgadgets.handheldstudio

import dev.oddgadgets.handheldstudio.HugeSong.Companion.effect
import dev.oddgadgets.handheldstudio.HugeSong.Companion.instrument
import dev.oddgadgets.handheldstudio.HugeSong.Companion.note
import dev.oddgadgets.handheldstudio.HugeSong.Companion.param
import kotlin.math.abs
import kotlin.math.log2
import kotlin.math.roundToInt

/**
 * Any song for the Game Boy's chip as one for LSDj: [SongUge] has listened to it and found its rows and instruments, and here those become phrases, chains,
 * instruments and tables. The empty song it's written into is LSDj's own ([LsdjPlayer.fresh]). Where things are in a song is from liblsdj (MIT, Stijn Frishert);
 * what they do was measured by playing them in LSDj 9.4.2: how fast each envelope speed goes, which noise each note is, and that a table goes round every 16 steps.
 * Several songs can go into one, after each other: they share what's the same, and each has its own groove, waves and tempo.
 */
class SongLsdj(private val fresh: ByteArray, /** Off only to compare with: phrases of 16 steps, and none used again in another key. */ private val tight: Boolean = true,
    /** Notes that come one tick late come on time: a game's own timing wavers, and what repeats is the same again. Only for what doesn't fit otherwise. */ private val even: Boolean = false, /** It's not wanted any more: what comes out then is no good. */ private val cancel: () -> Boolean = { false }) {
    /** A song, or the stretch of it from row [from], [most] at the longest, with only its [channels] (a bit for each). */
    class Part(val song: HugeSong, val from: Int = 0, val most: Int = Int.MAX_VALUE, val channels: Int = 15)
    /** The song, how many rows of each part are in it, and what's used of the room for phrases, chains, instruments and tables. */
    class Made(val song: ByteArray, val parts: List<Int>, val room: List<Int>, /** How much of the room for what ends a song is used, 0 to 1. */ val full: Float = 0f,
        /** There were more instruments or tables than LSDj has, so some notes got another one. */ val swapped: Boolean = false)

    private val out = fresh.copyOf(LsdjSave.SONG)
    private val phrases = HashMap<List<Int>, IntArray>(); private val chains = HashMap<List<Int>, Int>(); private val tables = HashMap<List<Int>, Int>(); private val sounds = LinkedHashMap<List<Int>, Int>(); private var row = 0; private var tempo = 0; private var swapped = false; private var used = listOf(0); private val seen = HashSet<Long>(); private val before = ArrayList<Any>()
    private fun put(at: Int, vararg v: Int) { for (i in v.indices) out[at + i] = v[i].toByte() }

    /** The phrase for these steps of channel [c], each its note (0: none), instrument (255: none), command and value; above the lowest 8 bits how much higher a chain plays it: the same in another key is there once. */
    private fun phrase(c: Int, steps: List<IntArray>): Int? { val base = base(c, steps.firstOrNull { it[0] != 0 }?.get(0)); val key = steps.flatMap { listOf(if (it[0] == 0) -1000 else it[0] - base, it[1], it[2], it[3]) }
        phrases[key]?.let { (n, b) -> return n or (base - b and 255 shl 8) }
        val n = phrases.size; if (n >= 255) return null
        steps.forEachIndexed { k, s -> put(n * 16 + k, s[0]); put(INSTRUMENTS_AT + n * 16 + k, s[1]); put(COMMANDS_AT + n * 16 + k, s[2]); put(VALUES_AT + n * 16 + k, s[3]) }
        PHRASES_USED.let { put(it + n / 8, out[it + n / 8].toInt() or (1 shl n % 8)) }; phrases[key] = intArrayOf(n, base); return n }
    /** What notes are counted from. Noise has no key: its notes are what they are. */
    private fun base(c: Int, first: Int?) = if (tight && c < 3) first ?: 0 else 0
    private fun chain(l: List<Int>): Int? { chains[l]?.let { return it }; val n = chains.size; if (n >= 128) return null
        for (k in 0 until 16) { put(CHAINS_AT + n * 16 + k, l.getOrElse(k) { 255 }); put(HIGHER_AT + n * 16 + k, l.getOrElse(k) { 0 } shr 8) }; CHAINS_USED.let { put(it + n / 8, out[it + n / 8].toInt() or (1 shl n % 8)) }; chains[l] = n; return n }

    fun make(parts: List<Part>): Made { // A channel without a note anywhere stays empty; the others all take part everywhere, or the next song wouldn't begin together.
        used = (0..3).filter { c -> parts.take(16).any { p -> p.channels shr c and 1 != 0 && cells(p.song)[c].let { l -> val a = p.from.coerceIn(0, rows(p.song) - 1); (a until minOf(rows(p.song).toLong(), a + p.most.toLong()).toInt()).any { l[it].note != HugeSong.NO_NOTE } } } }.ifEmpty { listOf(0) }
        val fitted = parts.take(16).mapIndexed { n, p -> add(p, n) }
        // Too long: once more, a bit less exact.
        if (tight && !even && parts.take(16).indices.any { fitted[it] < minOf(rows(parts[it].song) - parts[it].from, parts[it].most) }) SongLsdj(fresh, even = true, cancel = cancel).make(parts).let { if (it.parts.sum() > fitted.sum()) return it }
        return Made(out, fitted, listOf(phrases.size, chains.size, sounds.size, tables.size), maxOf(phrases.size / 255f, chains.size / 128f, row / 128f), swapped) }

    /** Puts [part] after what's there, as the [n]th; gives how many of its rows fitted. */
    private fun add(part: Part, n: Int): Int { val from = part.song
        // Its rows, and by turns how many ticks they take (swing).
        val all = rows(from); val cells = cells(from); val first = part.from.coerceIn(0, all - 1); val rows = minOf(all - first, part.most)
        fun fx(r: Int, what: Int) = (0..3).firstNotNullOfOrNull { c -> cells[c][r].takeIf { it.effect == what }?.param }
        var a = fx(0, 0xF) ?: from.ticks; var b = (if (all > 1) fx(1, 0xF) else null) ?: a
        // LSDj has 24 ticks to a beat, at 40 to 295 beats a minute.
        var hz = from.hz; var each = 1
        while (hz * 2.5 > 295.4) { hz /= 2; each *= 2 }
        while (hz * 2.5 < 39.6) { hz *= 2; a *= 2; b *= 2 }
        if (each > 1) { a = (a / each).coerceAtLeast(1); b = (b / each).coerceAtLeast(1) }
        if (first % 2 == 1) a = b.also { b = a }
        val bpm = (hz * 2.5).roundToInt().coerceIn(40, 295).let { if (it > 255) it - 256 else it }; val turns = n > 0 && bpm != tempo
        if (n == 0) put(TEMPO_AT, bpm)
        put(GROOVES_AT + n * 16, a.coerceIn(1, 255), b.coerceIn(1, 255))
        for (w in 0 until 16) for (k in 0 until 16) put(WAVES_AT + (n * 16 + w) * 16 + k, from.waves[w][2 * k] shl 4 or from.waves[w][2 * k + 1])

        val known = HashMap<Triple<Int, Int, Int>, Int>()
        /** The one for number [x] of [bank] on that side ([pan]: 1 left, 2 right, 3 both); 255 when there's no room for another. */
        fun sound(bank: Int, x: Int, pan: Int, note: Int): Int = known.getOrPut(Triple(bank, x, pan)) { val i = from.instruments[bank][x - 1]; val v = IntArray(16)
            v[0] = if (bank == 2) 3 else bank; v[1] = if (bank == 1) LEVELS[i.level and 3] else i.volume shl 4 or if (i.fade == 0) 0 else fade(i.fade); if (bank != 1 && i.up && i.fade > 0) v[9] = 0xF0
            if (bank == 1) v[3] = n * 16 + (i.wave and 15)
            i.table?.let { t -> table(bank, t, note, i, each) }?.let { v[6] = 0x20 or it }
            v[7] = pan or if (bank == 0) i.duty shl 6 else 0
            sounds[v.toList()] ?: if (sounds.size >= 64) { swapped = true; sounds.entries.filter { it.key[0] == v[0] }.minByOrNull { (o, _) -> apart(o, v) }?.value ?: 255 }
            else sounds.size.also { id -> sounds[v.toList()] = id; put(SOUNDS_USED + id, 1); put(SOUNDS_AT + id * 16, *v) } }

        var pan = 0xFF; val pans = IntArray(all) { r -> fx(r, 8)?.let { pan = it }; pan }
        val steps = List(4) { c -> val bank = maxOf(0, c - 1); if (part.channels shr c and 1 == 0) return@List List(rows) { intArrayOf(0, 255, 0, 0) }; List(rows) { k -> val r = first + k; val x = cells[c][r]; var command = 0; var value = 0
            when (x.effect) { 7 -> if (x.param > 0) { command = DELAY; value = x.param / each }; 0xE -> { command = KILL; value = x.param / each } }
            if (even && value <= 1) { value = 0; if (command == DELAY) command = 0 }
            if (x.note == HugeSong.NO_NOTE) intArrayOf(0, 255, command, value)
            else { val i = from.instruments[bank].getOrNull(x.instrument - 1); val side = (if (pans[r] shr c + 4 and 1 != 0) 1 else 0) or if (pans[r] shr c and 1 != 0) 2 else 0
                val note = if (c < 3) (x.note + 1).coerceIn(1, 108) else hiss(HugePlayer.poly(x.note), i?.short == true)
                // Without an instrument only the pitch changes: a slide that goes on.
                intArrayOf(note, if (i == null) 255 else sound(bank, x.instrument, if (side == 0) 3 else side, x.note), command, value) } } }
        // Each channel says how it swings, and one how fast.
        if (n > 0) for (c in used) steps[c][0].let { it[2] = GROOVE; it[3] = n }
        if (turns) (1 until minOf(rows, 16)).firstNotNullOfOrNull { r -> used.map { steps[it][r] }.firstOrNull { it[2] == 0 } }?.let { it[2] = TEMPO; it[3] = bpm }

        before.add(listOf(from.key, first, rows, part.channels)); val key = before.toList() + even
        val cut = synchronized(CUTS) { CUTS[key] }?.takeIf { tight }?.also { l -> prints(flat(steps), l) { _, h, _ -> seen += h } } ?: cut(steps, rows).also { if (tight && !cancel()) synchronized(CUTS) { CUTS[key] = it } }; val blocks = cut.size; val made = List(4) { ArrayList<Int>() }; var fitted = blocks
        fill@ for (k in 0 until blocks) for (c in used) {
            val p = phrase(c, List(16) { s -> val r = cut[k].first + s; if (r <= cut[k].last) steps[c][r] else intArrayOf(0, 255, if (r == cut[k].last + 1) HOP else 0, 0) })
            if (p == null) { fitted = k; break@fill }; made[c] += p }
        var at = 0
        while (at < fitted) { val l = used.map { c -> c to made[c].subList(at, minOf(fitted, at + 16)).toList() }
            // All of them or none: a channel by itself would go on without the others.
            val ids = if (row >= 128) null else l.map { (c, x) -> c to (chain(x) ?: -1) }; if (ids == null || ids.any { it.second < 0 }) { fitted = at; break }
            for ((c, id) in ids) put(SONG_AT + row * 4 + c, id); row++; at += 16 }
        if (fitted > 0) tempo = bpm
        return if (fitted == blocks) rows else cut[fitted].first
    }

    private fun flat(steps: List<List<IntArray>>) = used.map { c -> IntArray(steps[c].size) { steps[c][it][0] } to LongArray(steps[c].size) { r -> steps[c][r].let { (it[1].toLong() shl 16 or (it[2].toLong() shl 8) or it[3].toLong()) } } }
    /** What each phrase is, whatever its key: which of [used], a number for it, and its key. */
    private fun prints(flat: List<Pair<IntArray, LongArray>>, l: List<IntRange>, each: (Int, Long, Int) -> Unit) = used.forEachIndexed { i, c -> val (notes, rest) = flat[i]
        for (b in l) { var h = b.last - b.first + 7L; var first = 0; for (r in b) { val x = notes[r]; if (x != 0 && first == 0) first = x; h = (h xor (if (x == 0) 9999L else (x - base(c, first)).toLong()) * -0x61c8864680b583ebL + rest[r]) * 0x100000001b3L; h = h xor (h ushr 29) }; each(i, h, base(c, first)) } }

    /**
     * Where the phrases of a song begin and end: 16 steps each, unless it repeats in another measure (12 for one in three) or begins with an upbeat, and that
     * takes a tenth less room. Shorter ones hop to the next. Found by trying them all; what earlier songs have ([seen]) is free.
     */
    private fun cut(steps: List<List<IntArray>>, rows: Int): List<IntRange> {
        fun blocks(size: Int, upbeat: Int) = (if (upbeat > 0) listOf(0 until minOf(upbeat, rows)) else emptyList()) + (upbeat until rows step size).map { it until minOf(it + size, rows) }
        if (!tight) return blocks(16, 0)
        val flat = flat(steps); fun prints(l: List<IntRange>, each: (Int, Long, Int) -> Unit) = prints(flat, l, each)
        var need = 0
        fun cost(l: List<IntRange>): Double { val new = HashSet<Long>(); val lines = HashSet<Long>(); var at = 0; var line = 0L
            prints(l) { _, h, b -> if (h !in seen) new += h; line = line * 1000003 + h * 31 + b; if (++at % l.size % 16 == 0) { lines += line; line = 0 } }
            need = phrases.size + new.size; return room(need, chains.size + lines.size, row + (l.size + 15) / 16) }
        val counts = IntArray(4)
        val even = blocks(16, 0); val now = room(phrases.size, chains.size, row); val plain = cost(even); var best = even; var least = if (plain >= 2) plain else now + (plain - now) * 0.9
        for (size in 16 downTo 8) for (upbeat in 0 until size) if ((size < 16 || upbeat > 0) && !cancel()) { val l = blocks(size, upbeat); val x = cost(l); if (x < least - 1e-9) { least = x; best = l } }
        // A part of the song that begins off the beat: one shorter phrase before it, and what comes again falls on the same steps.
        val size = best.maxOf { it.last - it.first + 1 }; val ids = HashMap<Long, Int>(); var mark = IntArray(4096); var turn = 0
        // A number for each phrase there can be; -1 when an earlier song has it.
        fun id(h: Long) = if (h in seen) -1 else ids.getOrPut(h) { ids.size }.also { if (it >= mark.size) mark = mark.copyOf(2 * mark.size) }
        if (rows <= MANY) { val from = Array(rows) { IntArray(used.size) }; prints(from.indices.map { it until minOf(it + size, rows) }) { i, h, _ -> from[counts[i]++][i] = id(h) }; counts.fill(0)
            repeat(12) { if (cancel()) return best; var next: List<IntRange>? = null; cost(best); var most = need - 2; val here = Array(best.size) { IntArray(used.size) }; prints(best) { i, h, _ -> here[counts[i]++][i] = id(h) }; counts.fill(0)
                val before = HashSet<Int>()
                for (k in best.indices) { val b = best[k]
                    for (short in 1 until minOf(size, rows - b.first)) { turn++; var new = before.size; for (x in before) mark[x] = turn
                        prints(listOf(b.first until b.first + short)) { _, h, _ -> val x = id(h); if (x >= 0 && mark[x] != turn) { mark[x] = turn; new++ } }
                        var q = b.first + short; while (q < rows) { for (x in from[q]) if (x >= 0 && mark[x] != turn) { mark[x] = turn; new++ }; q += size }
                        val x = phrases.size + new; if (x < most) { most = x; next = best.take(k) + listOf(b.first until b.first + short) + (b.first + short until rows step size).map { it until minOf(it + size, rows) } } }
                    for (x in here[k]) if (x >= 0) before += x }
                val l = next ?: return@repeat; val x = cost(l); if (x < least) { least = x; best = l } } }
        prints(best) { _, h, _ -> seen += h }; return best
    }

    /** How much is used: what's nearly full counts, and before that mostly the phrases, as those run out first. */
    private fun room(phrases: Int, chains: Int, rows: Int) = maxOf(phrases / 255.0, chains / 128.0, rows / 128.0).let { if (it > 1) 1 + it else phrases / 255.0 + 0.2 * (chains + rows) / 128 }

    /** How different two instruments of one kind sound, more or less: their wave or table first, then how loud they are, how they fade and their duty. */
    private fun apart(o: List<Int>, v: IntArray): Int = (if (v[0] == 1) (if (o[3] == v[3]) 0 else if (o[3] / 16 == v[3] / 16) 20 else 40) + abs(LEVELS.indexOf(o[1]) - LEVELS.indexOf(v[1])) * 4 else abs((o[1] shr 4) - (v[1] shr 4)) * 2 + abs((o[1] and 15) - (v[1] and 15))) +
        (if (o[6] == v[6]) 0 else 24) + (if (o[7] shr 6 == v[7] shr 6) 0 else 8) + (if (o[7] and 3 == v[7] and 3) 0 else 6) + if (o[9] == v[9]) 0 else 12

    /** What an instrument does in its first ticks as a table; null when there's nothing to it, or no more room. */
    private fun table(bank: Int, t: IntArray, note: Int, i: HugeSong.Instrument, each: Int): Int? {
        // What there is at each step, and where it goes on from after the last.
        val pitch = ArrayList<Int>(); val level = ArrayList<Int>(); val color = ArrayList<Int>(); var p = 0; var c = -1; var loop = -1; var k = 0
        while (k < t.size) { val x = t[k]; if (x.note != HugeSong.NO_NOTE) p = x.note - 36; if (x.effect == 9) c = x.param; pitch += p; color += c; level += if (x.effect == 0xC) x.param and 15 else -1
            if (x.instrument in 1..t.size) { loop = x.instrument - 1; if (loop > k) loop = k; break }; k++ }
        if (loop < 0) loop = pitch.size - 1
        // Slower ticks: one of each two.
        fun thin(l: List<Int>) = l.filterIndexed { n, _ -> n % each == 0 }
        val last = (if (loop == pitch.size - 1) pitch.size else pitch.size / each * each).coerceAtLeast(1); val ps = thin(pitch.take(last)); val cs = thin(color.take(last)); val vs = thin(level.take(last)); loop = (loop / each).coerceAtMost(ps.size - 1)
        if (ps.all { it == 0 } && cs.all { it == cs[0] } && vs.all { it < 0 }) return null
        // The last of the 16 steps goes back; a round that's too long keeps what fits.
        val n = minOf(ps.size, 15); var back = if (loop < n) loop else n - 1; if (ps.size > 15 && loop < ps.size - 1) back = maxOf(0, n - (ps.size - loop))
        val v = List(5) { IntArray(16) }; val (tp, f1, v1, f2, v2) = v; var wave = i.wave
        for (s in 0 until 15) { val x = if (s < n) s else back + (s - back) % (n - back)
            tp[s] = if (bank < 2) ps[x] and 255 else (hiss(HugePlayer.poly((note + ps[x]).coerceIn(0, 63)), if (cs[x] < 0) i.short else cs[x] != 0) - hiss(HugePlayer.poly(note.coerceIn(0, 63)), i.short)) and 255
            // As a command: LSDj's own column for it can't go down to nothing. On the wave channel there are three steps.
            if (vs[x] >= 0) { f2[s] = ENVELOPE; v2[s] = if (bank != 1) vs[x] shl 4 else when { vs[x] == 0 -> 0; vs[x] >= 12 -> 3; vs[x] >= 6 -> 2; else -> 1 } }
            if (cs[x] >= 0) when (bank) { 0 -> { f1[s] = DUTY; v1[s] = cs[x] shr 6 and 3 }; 1 -> { val to = cs[x] and 15; if (to != wave) { f1[s] = FRAME; v1[s] = to - wave and 255; wave = to } } } }
        // Rounds of the whole table: as many as fit, so it always ends where one does.
        val round = n - back; val end = back + (15 - back) / round * round
        for (x in v) for (s in end until 16) x[s] = 0
        f1[end] = HOP; v1[end] = end - round
        val all = v.flatMap { it.toList() }; tables[all]?.let { return it }; val id = tables.size; if (id >= 32) { swapped = true; return null }
        tables[all] = id; put(TABLES_USED + id, 1); for ((k, at) in intArrayOf(TABLE_PITCH, TABLE_FX1, TABLE_FX1V, TABLE_FX2, TABLE_FX2V).withIndex()) put(at + id * 16, *v[k])
        return id
    }

    companion object {
        /** How many rows [s] has until it goes round. */
        fun rows(s: HugeSong): Int { val cells = cells(s); return (0 until s.count * 64).firstOrNull { r -> cells.any { it[r].effect == 0xD } }?.plus(1) ?: (s.count * 64) }
        private fun cells(s: HugeSong) = List(4) { c -> IntArray(s.count * 64) { r -> s.patterns[s.orders[c].getOrNull(r / 64) ?: -1]?.get(r % 64) ?: HugeSong.NOTHING } }
        /** The channels with a note in them, a bit for each. */
        fun channels(s: HugeSong): Int { val n = rows(s); return cells(s).foldIndexed(0) { c, m, l -> if ((0 until n).any { l[it].note != HugeSong.NO_NOTE }) m or (1 shl c) else m } }
        /** Seconds a row takes, on average. */
        fun seconds(s: HugeSong): Double { val cells = cells(s)
            fun ticks(r: Int) = cells.firstNotNullOfOrNull { l -> l.getOrNull(r)?.takeIf { it.effect == 0xF }?.param }
            val a = ticks(0) ?: s.ticks; return (a + (ticks(1) ?: a)) / 2.0 / s.hz }
        /** The first LSDj version whose songs are written this way. */
        const val FORMAT = 22; const val FORMAT_AT = 0x7FFF
        private const val GROOVES_AT = 0x1090; private const val SONG_AT = 0x1290; private const val TABLES_USED = 0x2020; private const val SOUNDS_USED = 0x2040; private const val CHAINS_AT = 0x2080; private const val HIGHER_AT = 0x2880
        private const val SOUNDS_AT = 0x3080; private const val TABLE_PITCH = 0x3480; private const val TABLE_FX1 = 0x3680; private const val TABLE_FX1V = 0x3880; private const val TABLE_FX2 = 0x3A80; private const val TABLE_FX2V = 0x3C80
        private const val PHRASES_USED = 0x3E82; private const val CHAINS_USED = 0x3EA2; private const val TEMPO_AT = 0x3FB4; private const val COMMANDS_AT = 0x4000; private const val VALUES_AT = 0x4FF0; private const val WAVES_AT = 0x6000; private const val INSTRUMENTS_AT = 0x7000
        /** With more rows than this, looking for the best takes too long. */
        private const val MANY = 3000
        /** Where songs were cut before, by all that went in up to there: a mix is made again with every change. */
        private val CUTS = object : LinkedHashMap<List<Any>, List<IntRange>>() { override fun removeEldestEntry(eldest: Map.Entry<List<Any>, List<IntRange>>) = size > 64 }
        private const val DELAY = 4; private const val ENVELOPE = 5; private const val FRAME = 6; private const val HOP = 8; private const val KILL = 9; private const val DUTY = 0x12; private const val GROOVE = 7; private const val TEMPO = 0x10
        /** The wave channel's volumes: none, all, half, a quarter. */
        private val LEVELS = intArrayOf(0x00, 0xA8, 0x40, 0x60)
        /** Seconds a step for LSDj's envelope speeds from 1. */
        private val FADES = doubleArrayOf(0.0028, 0.0056, 0.0084, 0.0112, 0.0167, 0.0223, 0.0307, 0.0418, 0.0558, 0.0753, 0.1005, 0.1339, 0.1786, 0.24, 0.375)
        /** The speed nearest to the chip's own [f]: 64ths of a second a step. */
        private fun fade(f: Int) = FADES.indices.minBy { abs(log2(FADES[it] * 64 / f)) } + 1
        /** What the noise channel gets for each of LSDj's notes: long noise from 1, short from 61. */
        private val LONG = intArrayOf(0xD7, 0xD6, 0xD5, 0xD4, 0xC7, 0xD3, 0xC5, 0xD2, 0xB7, 0xC3, 0xB5, 0xD1, 0xA7, 0xB3, 0xA5, 0xD0, 0x97, 0xA3, 0x95, 0xC0, 0x87, 0x93, 0x85, 0xB0, 0x77, 0x83, 0x75, 0xA0, 0x67, 0x73, 0x65, 0x90, 0x57, 0x63, 0x55, 0x80, 0x47, 0x53, 0x45, 0x70, 0x37, 0x43, 0x35, 0x60, 0x27, 0x33, 0x25, 0x50, 0x17, 0x23, 0x15, 0x40, 0x07, 0x13, 0x05, 0x30, 0x03, 0x20, 0x10, 0x00)
        private fun speed(r: Int) = log2(524288.0 / (if (r and 7 == 0) 0.5 else (r and 7).toDouble()) / (1 shl (r shr 4) + 1))
        private fun hiss(r: Int, short: Boolean): Int { val s = speed(r); return LONG.indices.minBy { abs(speed(LONG[it]) - s) } + if (short) 61 else 1 }
    }
}
