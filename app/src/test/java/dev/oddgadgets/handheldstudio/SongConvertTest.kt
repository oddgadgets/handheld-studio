package dev.oddgadgets.handheldstudio

import java.io.File
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

/** Songs from one kind into another: MIDI files in, GBS and LSDj out. */
class SongConvertTest {
    private fun midi(p: TunePlayer) = SongMidi(120, false).let { m -> val b = p.score(Score.MIDI, 60, true, {}, { false })!!; assertEquals("MThd", String(b, 0, 4)); MidiNotes.of(b) }
    /** A small MIDI file by hand: a tune, chords, a bass and drums, 120 beats a minute. */
    private fun file(): ByteArray { val o = java.io.ByteArrayOutputStream()
        fun chunk(id: String, vararg b: Int) { o.write(id.toByteArray()); for (s in listOf(24, 16, 8, 0)) o.write(b.size shr s); b.forEach(o::write) }
        chunk("MThd", 0, 1, 0, 5, 0, 96); chunk("MTrk", 0, 0xFF, 3, 4, 'T'.code, 'u'.code, 'n'.code, 'e'.code, 0, 0xFF, 0x51, 3, 0x07, 0xA1, 0x20, 0, 0xFF, 0x2F, 0)
        // Running status, and a note let go of with force 0.
        chunk("MTrk", 0, 0xC0, 80, 0, 0x90, 72, 100, 48, 72, 0, 0, 74, 100, 48, 74, 0, 0, 76, 100, 96, 76, 0, 0, 0xFF, 0x2F, 0)
        chunk("MTrk", 0, 0xC1, 48, 0, 0x91, 60, 60, 0, 64, 60, 0, 67, 60, 0x81, 0x40, 0x81, 60, 0, 0, 64, 0, 0, 67, 0, 0, 0xFF, 0x2F, 0)
        chunk("MTrk", 0, 0xC2, 33, 0, 0x92, 36, 100, 0x60, 36, 0, 0, 43, 100, 0x60, 43, 0, 0, 0xFF, 0x2F, 0)
        chunk("MTrk", 0, 0x99, 36, 100, 48, 42, 60, 48, 38, 100, 48, 42, 60, 0, 0xFF, 0x2F, 0)
        return o.toByteArray() }

    @Test fun `a midi file plays on the four voices`() {
        val s = TuneFiles.read(file(), "x") as HugeSong; assertEquals("Tune", s.name); assertEquals("Tune.uge", s.fileName); assertEquals(16, SongLsdj.rows(s)); assertEquals(0.125, SongLsdj.seconds(s), 0.0005)
        with(HugeSong) { val p = s.orders.map { s.patterns.getValue(it[0]) }
            assertEquals(listOf(0 to 36, 2 to 38, 4 to 40), (0 until 16).filter { p[0][it].note != NO_NOTE }.map { it to p[0][it].note })
            assertEquals(listOf(0 to 24), (0 until 16).filter { p[1][it].note != NO_NOTE }.map { it to p[1][it].note }); assertEquals(0xE, p[1][8].effect)
            assertEquals(listOf(36, 40, 43), s.instruments[0][p[1][0].instrument - 1].table!!.take(3 * 2).map { it.note }.distinct().filter { it != NO_NOTE })
            assertEquals(listOf(0 to 0, 4 to 7), (0 until 16).filter { p[2][it].note != NO_NOTE }.map { it to p[2][it].note }); assertEquals(listOf(0, 2, 4, 6), (0 until 16).filter { p[3][it].note != NO_NOTE }) }
        val back = HugeSong.read(s.bytes(), "y")!!; assertEquals(s.key, back.key)
        // Heard back: the tune's notes, when they should be.
        val heard = midi(s.player()!!).filter { it.first == 0 }.distinctBy { it.second }; assertEquals(listOf(72, 74, 76), heard.map { it.third }); assertEquals(0.25, heard[1].second - heard[0].second, 0.02) }

    @Test fun `odd midi files don't hurt`() { val f = file()
        for (n in f.indices step 3) MidiSong.read(f.copyOf(n), "x")
        val r = java.util.Random(3); repeat(300) { val b = f.copyOf(); repeat(4) { b[r.nextInt(b.size)] = r.nextInt(256).toByte() }; MidiSong.read(b, "x")?.bytes() }
        assertNull(MidiSong.read(ByteArray(40), "x")); assertNull(MidiSong.read("MThd".toByteArray(), "x"))
        val far = MidiSong.make(listOf(MidiSong.Hit(0, 60, 100, 0.0, 1.0), MidiSong.Hit(0, 60, 100, 1e6, 1e6 + 1)), 120.0, "x")!!; assertTrue(far.count <= 1000) }

    @Test fun `triplets get rows of their own, one part alone gets a bass`() {
        val s = MidiSong.make(List(12) { MidiSong.Hit(0, 60 + it, 100, it / 3.0, it / 3.0 + 0.3) }, 90.0, "x")!!; assertEquals(12, SongLsdj.rows(s)); assertEquals(60.0 / 90 / 3, SongLsdj.seconds(s), 0.001)
        val p = MidiSong.make(listOf(MidiSong.Hit(0, 76, 90, 0.0, 2.0, 0), MidiSong.Hit(0, 40, 90, 0.0, 1.0, 0), MidiSong.Hit(0, 43, 90, 1.0, 2.0, 0)), 120.0, "x")!!
        with(HugeSong) { assertEquals(listOf(4, 7), p.patterns.getValue(p.orders[2][0]).filter { it.note != NO_NOTE }.map { it.note }); assertEquals(listOf(40), p.patterns.getValue(p.orders[0][0]).filter { it.note != NO_NOTE }.map { it.note }) } }

    @Test fun `as a gbs file it sounds the same`() { val s = TuneFiles.read(file(), "x")!!; assertTrue(Score.GBS in s.scores); val b = s.player()!!.score(Score.GBS, 60, true, {}, { false })!!
        val g = GbsSong.read(b, "x")!!; assertEquals("Tune", g.name); assertFalse(Score.GBS in g.scores); assertTrue(b.size < 4000)
        // The file goes round and round: what is asked is the first time.
        val a = midi(s.player()!!).filter { it.second < 1.9 }; val c = midi(g.player()!!).filter { it.second < 1.9 }; assertTrue("${a.size} ${c.size}", abs(a.size - c.size) <= 2)
        for (n in a) assertTrue("$n", c.any { it.first == n.first && it.third == n.third && abs(it.second - n.second) < 0.03 }) }

    /** What's in an LSDj song at a step of a channel: note, instrument, command, value. */
    private fun ByteArray.step(ch: Int, step: Int): List<Int> {
        fun at(i: Int) = this[i].toInt() and 255
        val chain = at(0x1290 + step / 256 * 4 + ch); if (chain == 255) return emptyList(); val p = at(0x2080 + chain * 16 + step / 16 % 16) * 16 + step % 16; return listOf(at(p), at(0x7000 + p), at(0x4000 + p), at(0x4FF0 + p)) }
    private val blank = ByteArray(LsdjSave.SONG).also { it.fill(-1, 0x1290, 0x1690); it.fill(-1, 0x2080, 0x2880); it.fill(-1, 0x7000, 0x7FF0); it[SongLsdj.FORMAT_AT] = SongLsdj.FORMAT.toByte() }
    @Test fun `as an lsdj song`() { val s = TuneFiles.read(file(), "x") as HugeSong; val m = SongLsdj(blank).make(listOf(SongLsdj.Part(s))); assertEquals(listOf(16), m.parts); val b = m.song
        assertEquals(listOf(37, 39, 41), listOf(0, 2, 4).map { b.step(0, it)[0] }); assertEquals(1, b.step(2, 0)[0]); assertEquals(25, b.step(1, 0)[0]); assertEquals(9, b.step(1, 8)[2]); assertEquals(150.0, SongMidi.tempo(b).toDouble(), 145.0)
        // How long a row takes: its ticks at its tempo.
        assertEquals(0.125, b[0x1090] / (SongMidi.tempo(b) * 0.4), 0.001) }

    @Test fun `several in one lsdj song, a stretch of each`() { val s = MidiSong.make(List(64) { MidiSong.Hit(0, 60 + it % 12, 100, it / 4.0, it / 4.0 + 0.2) }, 120.0, "x")!!; val t = MidiSong.make(List(32) { MidiSong.Hit(0, 72, 100, it / 4.0, it / 4.0 + 0.2) }, 90.0, "y")!!
        val m = SongLsdj(blank).make(listOf(SongLsdj.Part(s, 16, 16), SongLsdj.Part(t))); assertEquals(listOf(16, 32), m.parts); val b = m.song
        assertEquals(25 + 16 % 12, b.step(0, 0)[0]); val second = b.step(0, 256); assertEquals(37, second[0]); assertEquals(7, second[2]); assertEquals(1, second[3])
        assertEquals("its own tempo", 0x10, b.step(0, 257)[2]); assertEquals(0, (0..3).count { b[0x1290 + 8 + it].toInt() != -1 }) }

    @Test fun `what a joined song is called, and whether it fits`() { val s = MidiSong.make(List(64) { MidiSong.Hit(0, 60 + it % 12, 100, it / 4.0, it / 4.0 + 0.2) }, 120.0, "Evening walk")!!; val t = MidiSong.make(List(32) { MidiSong.Hit(0, 72, 100, it / 4.0, it / 4.0 + 0.2) }, 90.0, "y")!!
        val one = SongMix.Part(s, s); val two = SongMix(listOf(one, SongMix.Part(t, t)))
        assertEquals("EVENINGW", SongMix(listOf(one)).name(emptyList())); assertEquals("EVENING2", SongMix(listOf(one, one)).name(listOf("EVENINGW"))); assertEquals("MIX", two.name(listOf("SONG"))); assertEquals("MIX3", two.name(listOf("MIX", "MIX2"))); assertEquals("MINE", SongMix(two.parts, null, "MINE").name(listOf("MINE")))
        fun made(l: List<SongMix.Part>) = SongMix(l, SongLsdj(blank).make(l.map { SongLsdj.Part(it.song, it.from * 16, (it.to - it.from) * 16) }))
        val fine = made(listOf(one.with(from = 1, to = 3), SongMix.Part(t, t))); assertFalse(fine.short); assertTrue(fine.made!!.full in 0.001f..0.2f); assertEquals("0:02 – 0:06", fine.parts[0].span); assertFalse(fine.parts[0].whole); assertEquals(1, one.with(from = 9, to = 0).let { it.to - it.from })
        val r = java.util.Random(1); val long = MidiSong.make(List(8000) { MidiSong.Hit(0, 48 + r.nextInt(40), 100, it / 4.0, it / 4.0 + 0.2) }, 120.0, "x")!!; assertTrue(made(listOf(SongMix.Part(long, long), one)).short) }

    @Test fun `a new save opens with the song and lists it`() { val song = SongLsdj(blank).make(listOf(SongLsdj.Part(TuneFiles.read(file(), "x") as HugeSong))).song; val s = LsdjSave.empty(song).with(LsdjSave.SongFile("MIX", 0, song))!!.first
        val back = LsdjSave(s.bytes); assertTrue(back.valid); assertEquals(listOf("MIX"), back.songs.map { it.name }); assertArrayEquals(song, back.working().song); assertArrayEquals(song, back.file(back.songs[0].slot).song) }

    /** All that sounds on a channel, in order: the step it's on, its note as it's played, and its instrument. Phrases may hop, and be played higher. */
    private fun ByteArray.heard(ch: Int): List<Triple<Int, Int, Int>> {
        fun at(i: Int) = this[i].toInt() and 255
        val out = ArrayList<Triple<Int, Int, Int>>(); var step = 0
        for (row in 0 until 128) { val chain = at(0x1290 + row * 4 + ch); if (chain == 255) break
            for (k in 0 until 16) { val p = at(0x2080 + chain * 16 + k); if (p == 255) break
                val up = this[0x2880 + chain * 16 + k].toInt()
                for (s in 0 until 16) { val i = p * 16 + s; if (at(0x4000 + i) == 8) break; if (at(i) != 0) out.add(Triple(step, at(i) + up, at(0x7000 + i))); step++ } } }
        return out }
    @Test fun `what repeats takes no more room`() { val tune = listOf(0, 4, 7, 4, 9, 7, 12, 11, 7, 5, 4, 2)
        // Three in a bar, an upbeat of two, then the same twelve notes in other keys.
        fun song(bars: Int): HugeSong = MidiSong.make((0 until 12 * bars + 2).map { val n = it - 2; MidiSong.Hit(0, if (n < 0) 60 else 60 + tune[n % 12] + n / 12 % 5, 100, it / 4.0, it / 4.0 + 0.24) }, 120.0, "x")!!
        val s = song(40); val a = SongLsdj(blank, false).make(listOf(SongLsdj.Part(s))); val b = SongLsdj(blank).make(listOf(SongLsdj.Part(s)))
        assertEquals(a.parts, b.parts); for (c in 0..3) assertEquals("$c", a.song.heard(c), b.song.heard(c)); assertTrue("${a.room} ${b.room}", b.room[0] * 2 < a.room[0]); assertTrue(b.full < a.full)
        // Twice in a mix it's there once.
        val two = SongLsdj(blank).make(List(2) { SongLsdj.Part(s) }); assertTrue("${b.room} ${two.room}", two.room[0] <= b.room[0] + 4) }

    /** With the owner's own LSDj (LSDJ_GB, LSDJ_FRESH): packed or not, it tells the sound chip the same at the same time. UGE_SONGS: a folder with more songs to try. */
    @Test fun `packed it plays the same in LSDj`() { val f = File(System.getenv("LSDJ_GB") ?: "nothing"); val g = File(System.getenv("LSDJ_FRESH") ?: "nothing"); org.junit.Assume.assumeTrue(f.exists() && g.exists()); val rom = f.readBytes(); val fresh = g.readBytes().copyOf(LsdjSave.SONG)
        val tune = listOf(0, 4, 7, 4, 9, 7, 12, 11, 7, 5, 4, 2); val own = MidiSong.make((0 until 290).flatMap { val n = it - 2; listOfNotNull(MidiSong.Hit(0, if (n < 0) 60 else 60 + tune[n % 12] + n / 12 % 5, 100, it / 4.0, it / 4.0 + 0.24), if (n % 6 == 0) MidiSong.Hit(1, 36 + n / 12 % 5, 100, it / 4.0, it / 4.0 + 1) else null) }, 120.0, "x")!!
        fun play(m: SongLsdj.Made, secs: Double): Map<Int, List<Pair<Double, Int>>> { val p = LsdjPlayer(rom.size / 0x4000, SgbBorder.Header(rom).type) { n -> rom.copyOfRange(n * 0x4000, n * 0x4000 + 0x4000) }; val gb = p.boot(LsdjSave.empty(m.song).bytes); val at = gb.clock; val out = HashMap<Int, MutableList<Pair<Double, Int>>>()
            // NR44 is written twice now and then.
            gb.apu!!.onWrite = { r, v -> val t = (gb.clock - at) / 4194304.0; if (r != 0x25 && r !in 0x30..0x3F) out.getOrPut(r) { ArrayList() }.let { l -> if (r != 0x23 || l.isEmpty() || t - l.last().first > 0.001) l += t to v } }
            gb.held = LsdjPlayer.START; p.run(gb, 0.12); gb.held = 0; p.run(gb, secs); return out }
        val songs = listOf("own" to own) + File(System.getenv("UGE_SONGS") ?: "nothing").listFiles().orEmpty().sorted().map { it.name to HugeSong.read(it.readBytes(), it.name)!! }
        for (bad in songs.parallelStream().map { (name, s) -> val l = listOf(SongLsdj.Part(s, 0, 800)); val a = SongLsdj(fresh, false).make(l); val b = SongLsdj(fresh).make(l); val secs = minOf(30.0, minOf(a.parts[0], b.parts[0]) * SongLsdj.seconds(s)); val x = play(a, secs); val y = play(b, secs); println("$name ${a.room} ${b.room} $secs s ${x.values.sumOf { it.size }}")
            (x.keys + y.keys).firstOrNull { r -> val p = x[r].orEmpty(); val q = y[r].orEmpty(); abs(p.size - q.size) > 2 || p.zip(q).any { (v, w) -> v.second != w.second || abs(v.first - w.first) > 0.004 } }?.let { "$name: register $it" } ?: "" }.toList()) assertEquals("", bad) }

    @Test fun `channels can stay behind, and an empty one takes no room`() { val s = TuneFiles.read(file(), "x") as HugeSong; assertEquals(15, SongLsdj.channels(s)); val all = SongLsdj(blank).make(listOf(SongLsdj.Part(s), SongLsdj.Part(s)))
        val p = SongMix.Part(s, s); assertTrue(p.asIs); val q = p.with(channels = 0b0101); assertEquals(listOf("Pulse 2", "Noise"), q.without); assertTrue(q.whole); assertFalse(q.asIs); assertEquals(5, q.with(from = 0).channels)
        val b = SongLsdj(blank).make(listOf(q.written, q.written)); assertTrue(b.room[0] < all.room[0]); for (c in 0..3) assertEquals("$c", if (c % 2 == 0) all.song.heard(c).map { it.first to it.second } else emptyList(), b.song.heard(c).map { it.first to it.second })
        for (c in listOf(1, 3)) assertEquals(-1, b.song[0x1290 + c].toInt())
        // Left out of one only, it waits there for the next.
        val m = SongLsdj(blank).make(listOf(q.written, p.written)); assertEquals(all.song.heard(1).filter { it.first >= 16 }.map { it.first to it.second }, m.song.heard(1).map { it.first to it.second }) }

    @Test fun `too long for lsdj it says how much is in`() { val r = java.util.Random(1); val s = MidiSong.make(List(8000) { MidiSong.Hit(0, 48 + r.nextInt(40), 100, it / 4.0, it / 4.0 + 0.2) }, 120.0, "x")!!
        val m = SongLsdj(blank).make(listOf(SongLsdj.Part(s))); assertTrue("${m.parts}", m.parts[0] in 1000..4080); assertTrue(m.room[0] <= 255 && m.room[1] <= 128)
        val end = SongLsdj(blank).make(listOf(SongLsdj.Part(s, 7000))); assertEquals(1000, end.parts[0]) }

    @Test fun tooMuchForAGameBoyFileSaysSo() { val g = SongGbs(60.0); g.write(0.0, 0x26, 0x80)
        for (n in 0 until 900_000) { g.write(n / 60.0, 0x13, n and 255); g.write(n / 60.0, 0x18, n and 255) }
        try { g.file("Long", null, 15_000.0, false); org.junit.Assert.fail() } catch (e: Unmakable) { assertTrue(e.message!!.startsWith("Too much for a GBS file")) } }
}

/** The notes in a MIDI file as they're written: track, seconds at 120 beats a minute, key. */
internal object MidiNotes { fun of(b: ByteArray): List<Triple<Int, Double, Int>> { val out = ArrayList<Triple<Int, Double, Int>>(); var at = 14
    fun u() = b[at++].toInt() and 255
    val beat = (b[12].toInt() and 255 shl 8) or (b[13].toInt() and 255); var tempo = 500000
    while (at < b.size) { at += 4; val size = (u() shl 24) or (u() shl 16) or (u() shl 8) or u(); val end = at + size; var t = 0
        while (at < end) { var d = 0; while (true) { val x = u(); d = d shl 7 or (x and 127); if (x < 128) break }; t += d; val s = u()
            if (s == 0xFF) { val k = u(); val n = u(); if (k == 0x51) tempo = (u() shl 16) or (u() shl 8) or u() else at += n } else { val x = u(); if (s shr 4 !in 0xC..0xD) { val v = u(); if (s shr 4 == 9 && v > 0) out += Triple(s and 15, t.toDouble() / beat * tempo / 1e6, x) } } }
        at = end }
    return out.sortedBy { it.second } }
}
