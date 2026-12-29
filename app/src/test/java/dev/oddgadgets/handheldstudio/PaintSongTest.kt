package dev.oddgadgets.handheldstudio

import org.junit.Assert.*
import org.junit.Test

class PaintSongTest {
    @Test fun `a song's notes, length and speed`() {
        val d = song(4, false, 50, listOf(0, 0, 0, 1), listOf(0, 2, 14, 13), listOf(3, 1, 7, 5), listOf(8, 0, 1, 1)); val s = PaintSong.of(d, 0, "x")!!
        assertEquals(4, s.steps); assertFalse(s.loops); assertEquals(4, s.beats); assertEquals(3, s.notes); assertEquals(1, s.note(0, 0)!!.note); assertEquals(14, s.note(0, 2)!!.instrument); assertNull(s.note(0, 1)); assertNull(s.note(1, 0))
        // 64 x 0x323819 of 2^32 a picture.
        assertEquals(20.4 / 60.0988, s.stepSeconds, 0.001); assertEquals(0.0, s.at(0), 0.0); for (n in 0..200) assertEquals(n * s.stepSeconds, s.at(n), 1 / 60.0)
        // The European game counts faster at the same speed: the slider says it all.
        val eu = d.copyOf(); val pace = 64 * PaintSong.PACE_EU; word(eu, 582, pace.toInt()); word(eu, 584, (pace shr 16).toInt()); eu[587] = 9; assertArrayEquals(s.data, PaintSong.of(eu, 0, "y")!!.data)
        assertNull(PaintSong.of(song(96, true, 50), 0, "")); assertNull(PaintSong.of(d, 100, "")); assertNull(PaintSong.of(ByteArray(10), 0, ""))
    }
    @Test fun `kept with its name, and known again by its notes`() {
        val s = PaintSong.of(song(9, true, 10, listOf(2, 1, 3, 4)), 0, "Één liedje")!!; val r = PaintSong.read(s.bytes())!!
        assertEquals("Één liedje", r.name); assertArrayEquals(s.data, r.data); assertTrue(r.loops); assertTrue(s.named("other").same(s.bytes())); assertEquals("a.paintsong", s.named("a").fileName); assertFalse(s.same(ByteArray(700)))
        // It comes out of a save, and a save with only a song isn't empty.
        val save = MarioPaintTest.blank(); song(9, true, 10, listOf(2, 1, 3, 4)).copyInto(save, 0xB800); val m = MarioPaint.read(MarioPaintTest.pack(save))!!; assertArrayEquals(s.data, m.song!!.data); assertFalse(m.empty); assertNull(MarioPaint.read(MarioPaintTest.pack(MarioPaintTest.blank()))!!.song)
    }
    @Test fun `instruments and songs come out of a game, wherever they are in it`() {
        val tune = song(8, true, 80, listOf(0, 0, 0, 1))
        for ((at, where, front) in listOf(Triple(0xC00E4, 0x17310, 0), Triple(0x40002, 0x60000, 512))) { val s = PaintSound.read(ByteArray(front) + game(at, where, tune))!!; assertEquals(1, s.songs.size); assertEquals("Mario Paint 1", s.songs[0].name); assertEquals(8, s.songs[0].steps)
            val k = PaintSound.kept(s.bytes())!!; assertArrayEquals(s.bytes(), k.bytes()); assertEquals(s.voicing(3, 4).pitch, k.voicing(3, 4).pitch); assertEquals(1, k.songs.size) }
        assertNull(PaintSound.read(ByteArray(0x100000))); assertNull(PaintSound.read(ByteArray(3))); assertNull(PaintSound.kept(ByteArray(100))); assertNull(PaintSound.kept(ByteArray(0x10000)))
        val r = java.util.Random(4); repeat(3) { assertNull(PaintSound.read(ByteArray(0x100000).also(r::nextBytes))) }
    }
    @Test fun `it sounds when and as high as it should`() {
        val sound = PaintSound.read(game(0xC00E4, 0x17310, song(8, true, 80, listOf(0, 0, 0, 1))))!!; val s = PaintSong.of(song(8, false, 80, listOf(0, 0, 0, 1), listOf(4, 0, 0, 13)), 0, "t")!!
        val (pcm, len) = play(PaintPlayer(sound, s), true); assertEquals(pcm.size / 2, len.frames); assertFalse(len.looped)
        fun loud(from: Double, to: Double) = ((from * 44100).toInt() until (to * 44100).toInt()).maxOf { kotlin.math.abs(pcm[2 * it].toInt()) }
        val second = s.at(4); assertTrue(loud(0.01, 0.19) > 3000); assertTrue(loud(0.21, second - 0.01) < 50); assertTrue(loud(second + 0.01, second + 0.19) > 3000); assertEquals(s.seconds, len.frames / 44100.0, 0.3)
        // An octave between them: 16 points to a wave at the pitch it's set to.
        for ((at, note) in listOf(0.0 to 1, second to 13)) { val a = ((at + 0.02) * 44100).toInt(); val n = 6615; val turns = (a until a + n).count { pcm[2 * it] < 0 && pcm[2 * it + 2] >= 0 }; assertEquals(sound.voicing(0, note).pitch / 4096.0 * 32000 / 16, turns / 0.15, 8.0) }
        // Right is as loud as left when it's in the middle.
        assertEquals(loud(0.01, 0.19).toDouble(), (441 until 8000).maxOf { kotlin.math.abs(pcm[2 * it + 1].toInt()) }.toDouble(), 50.0)
    }
    @Test fun `round again, for as long as asked, each channel by itself`() {
        val sound = PaintSound.read(game(0xC00E4, 0x17310, song(8, true, 80, listOf(0, 0, 0, 1))))!!; val s = PaintSong.of(song(4, true, 159, listOf(0, 0, 0, 1), listOf(2, 1, 9, 3)), 0, "t")!!
        val (_, once) = play(PaintPlayer(sound, s), true); assertEquals(0.0, once.fade, 0.0); assertTrue(once.frames / 44100.0 < 1.5)
        val parts = List(3) { ArrayList<Short>() }; val len = PaintPlayer(sound, s).record(7, false, false, {}, { false }, { l -> l.forEachIndexed { i, p -> parts[i] += p.toList() } }) { }
        assertEquals(7 * 44100, len.frames); assertEquals(2.0, len.fade, 0.0); assertEquals(len.frames * 2, parts[0].size)
        assertTrue(parts[0].any { it > 1000 }); assertTrue(parts[1].any { it > 100 }); assertTrue(parts[2].all { it.toInt() == 0 }); assertTrue(parts[0].takeLast(44100).any { it > 1000 })
        // Stopped at once.
        var n = 0; PaintPlayer(sound, s).stream({ n >= 2 }, { false }) { _, _ -> n++ }; assertEquals(2, n)
    }
    @Test fun `its notes as MIDI, a track for each instrument`() {
        val sound = PaintSound.read(game(0xC00E4, 0x17310, song(8, true, 80, listOf(0, 0, 0, 1))))!!; val s = PaintSong.of(song(4, true, 46, listOf(0, 0, 0, 2), listOf(1, 1, 14, 7), listOf(2, 0, 0, 13)), 0, "t")!!
        val m = PaintPlayer(sound, s).midi(600, true, {}, { false })!!; assertEquals("MThd", String(m, 0, 4)); assertEquals(3, m[11].toInt()); val text = String(m, Charsets.ISO_8859_1); assertTrue("Mario" in text && "Heart" in text && "Yoshi" !in text)
        fun has(vararg b: Int) = String(ByteArray(b.size) { b[it].toByte() }, Charsets.ISO_8859_1) in text
        assertTrue(has(0x90, 60)); assertTrue(has(0x90, 79)); assertTrue(has(0x9F, 69)); assertFalse(has(0xB0, 101))
    }
    /** Every instrument and note as the game's own sound program sets the chip, and real songs as WAVs, when they're next to the project (never in it). */
    @Test fun `as the game does`() { val dir = java.io.File(System.getenv("MARIO_PAINT_SOUND") ?: "nothing"); org.junit.Assume.assumeTrue(dir.exists())
        for (g in listOf("us.sfc", "eu.sfc", "bs.sfc")) { val s = PaintSound.read(java.io.File(dir, g).readBytes())!!; println("SONGS $g ${s.songs.map { "${it.steps} steps ${it.notes} notes %.1f s ${if (it.loops) "round" else "once"} ${it.beats}/4".format(it.seconds) }}"); assertEquals(4, s.songs.size)
            val rows = java.io.File(dir, "rows.txt").readLines(); assertEquals(195, rows.size); for (l in rows) { val r = l.split(' '); val v = s.voicing(r[0].toInt(), r[1].toInt()); assertEquals(l, r.subList(2, 8).map { it.toInt() }, listOf(v.left, v.right, v.pitch, v.sample, v.adsr, v.slope)); assertEquals(l, r[8].toDouble(), v.length * 1000, 5.0) } }
        val s = PaintSound.read(java.io.File(dir, "us.sfc").readBytes())!!; val made = MarioPaint.read(java.io.File(dir, "sf/marpaint.srm").readBytes())!!.song!!.named("sf")
        for (t in s.songs + made) { val t0 = System.nanoTime(); val (pcm, len) = play(PaintPlayer(s, t), true); val ms = (System.nanoTime() - t0) / 1_000_000; val peak = pcm.maxOf { kotlin.math.abs(it.toInt()) }; val rms = Math.sqrt(pcm.sumOf { it.toDouble() * it } / pcm.size)
            println("SOUND ${t.name} ${t.steps} steps %.1f s made in $ms ms peak $peak rms ${rms.toInt()}".format(len.frames / 44100.0)); java.io.File(dir, "out").mkdirs(); java.io.File(dir, "out/${t.name}.wav").outputStream().use { SongAudio.wav(SongAudio.Pcm.of(pcm, 44100), it) }; java.io.File(dir, "out/${t.name}.mid").writeBytes(PaintPlayer(s, t).midi(600, true, {}, { false })!!) }
    }
    private fun play(p: PaintPlayer, once: Boolean): Pair<ShortArray, LsdjPlayer.Length> { val parts = ArrayList<ShortArray>(); val l = p.record(600, once, false, {}, { false }, null) { parts += it }; val all = ShortArray(parts.sumOf { it.size }); var o = 0; parts.forEach { it.copyInto(all, o); o += it.size }; return all to l }

    companion object {
        fun word(d: ByteArray, at: Int, v: Int) { d[at] = v.toByte(); d[at + 1] = (v shr 8).toByte() }
        /** A made-up song: (step, voice, instrument, note)s, the rest rests. */
        fun song(steps: Int, loops: Boolean, slider: Int, vararg notes: List<Int>): ByteArray { val d = ByteArray(PaintSong.NOTES + 24)
            for (i in 0 until PaintSong.NOTES step 2) { d[i] = if (i % 4 == 0) 0xDF.toByte() else -1; d[i + 1] = -1 }
            for ((n, v, ins, note) in notes) { d[n * 6 + v * 2] = note.toByte(); d[n * 6 + v * 2 + 1] = ins.toByte() }
            word(d, PaintSong.NOTES, 16 + steps * 8); word(d, PaintSong.NOTES + 2, if (loops) 1 else 0); word(d, PaintSong.NOTES + 4, slider); val pace = (slider + 14) * PaintSong.PACE; word(d, PaintSong.NOTES + 6, pace.toInt()); word(d, PaintSong.NOTES + 8, (pace shr 16).toInt())
            d[PaintSong.NOTES + 14] = 1; return d }
        /** A made-up game: its blocks for the sound chip at [at] (every instrument a square wave that goes round, the ninth one that doesn't) and a song at [tune]. */
        fun game(at: Int, tune: Int, song: ByteArray): ByteArray { val rom = ByteArray(0x100000); val ram = ByteArray(0x10000)
            for (i in 0 until 30) { ram[0x254C + i] = if (i == 9) 1 else 0; ram[0x256A + i] = 127; ram[0x2588 + i] = 10; ram[0x25A6 + i] = 0; ram[0x26A5 + i] = 13 }
            for (n in 0 until 13) ram[0x25C4 + n] = (0x80 + 48 + n).toByte()
            for (k in 0..12) word(ram, 0xE7A + 2 * k, (2143 * Math.pow(2.0, k / 12.0)).toInt()); for (k in 0..20) ram[0xE31 + k] = (k * 6).toByte()
            word(ram, 0x6C00, 0x7000); word(ram, 0x6C02, 0x7000); word(ram, 0x6C04, 0x7010); word(ram, 0x6C06, 0x7010); word(ram, 0x6C40, 0x7000); word(ram, 0x6C42, 0x7000)
            for (s in listOf(0, 1, 16)) { ram[0x6E00 + 6 * s] = (if (s == 1) 1 else 0).toByte(); ram[0x6E01 + 6 * s] = -1; ram[0x6E02 + 6 * s] = 0xE0.toByte(); ram[0x6E04 + 6 * s] = 1 }
            for (s in 0..1) { ram[0x7000 + 16 * s] = if (s == 0) 0xB3.toByte() else 0xB1.toByte(); for (i in 1..8) ram[0x7000 + 16 * s + i] = if (i < 5) 0x77 else 0x88.toByte() }
            var p = at; fun send(vararg l: Pair<Int, Int>) { for ((to, n) in l) { word(rom, p, n); word(rom, p + 2, to); ram.copyInto(rom, p + 4, to, to + n); p += 4 + n }; p += 4 }
            // First the program with stand-ins for sounds, and again a set with one missing; then the composer's.
            val right = ram.copyOf(); for (s in listOf(0, 1, 16)) word(ram, 0x6C02 + 4 * s, 0x7012); send(0x500 to 0x221C, 0x6E00 to 0xC0, 0x6C00 to 0x80, 0x7000 to 0x40); right.copyInto(ram, 0x6C00, 0x6C00, 0x6C04); send(0x6E00 to 0xC0, 0x6C00 to 0x80, 0x7000 to 0x40)
            right.copyInto(ram); send(0x6E00 to 0x66, 0x6C00 to 0x60, 0x7000 to 0x40); song.copyInto(rom, tune); return rom }
    }
}
