package dev.oddgadgets.handheldstudio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sqrt

class SongPlayerTest {
    private class Made(override val name: String, override val album: String? = null, override val program: String = "GBS") : Tune {
        override val fileName get() = name; override fun bytes() = name.toByteArray(); override fun named(name: String) = Made(name, album, program); override val key get() = name }
    private val list = (0..4).map { "kept:game.gbs#$it" to Made("G$it") } + (0..3).map { "kept:v$it.vgm" to Made("V$it", "A game") } + ("kept:x.lsdsng" to Made("X", program = "LSDj")) + ("kept:y.lsdsng" to Made("Y", program = "LSDj"))
    private fun names(l: List<Pair<String, Tune>>) = l.map { it.second.name }

    @Test fun theListGoesInItsOrder() {
        fun run(from: String, shuffle: Boolean, album: Boolean, repeat: Repeat, most: Int = 30): List<String> { val o = PlayOrder(list, shuffle, album, from, 5); val out = ArrayList<String>(); var k: String? = from
            while (k != null && out.size < most) { out += list.first { it.first == k }.second.name; k = o.after(k, repeat)?.first }; return out }
        assertEquals(names(list), run("kept:game.gbs#0", false, false, Repeat.OFF))
        assertEquals(listOf("G3", "G4"), run("kept:game.gbs#3", false, true, Repeat.OFF))
        assertEquals(listOf("V2", "V3", "V0", "V1", "V2"), run("kept:v2.vgm", false, true, Repeat.ALL, 5))
        assertEquals(listOf("X", "Y"), run("kept:x.lsdsng", false, true, Repeat.OFF))
        assertEquals(List(4) { "V1" }, run("kept:v1.vgm", true, false, Repeat.ONE, 4))
        // Mixed up: every one once, the picked one first, and not in the old order.
        val mixed = run("kept:v1.vgm", true, false, Repeat.OFF)
        assertEquals("V1", mixed[0]); assertEquals(names(list).toSet(), mixed.toSet()); assertEquals(list.size, mixed.size); assertNotEquals(names(list), mixed)
        assertEquals(setOf("V0", "V1", "V2", "V3"), run("kept:v1.vgm", true, true, Repeat.OFF).toSet())
        // By hand it goes round, both ways; one that isn't in the list goes nowhere.
        val o = PlayOrder(list, false, true, "", 0)
        assertEquals("G4", o.skip("kept:game.gbs#0", -1)!!.second.name); assertEquals("G0", o.skip("kept:game.gbs#4", 1)!!.second.name); assertNull(o.skip("editing", 1)); assertNull(o.after("editing", Repeat.ONE))
        assertTrue(PlayOrder(emptyList(), true, true, "", 0).around("x").isEmpty())
    }

    /** An A on the first pulse, half a second each, with a hi-hat on the noise channel. */
    private fun song() = GbRecorder({ apart, _ -> var n = 0; ChipSource(60.0) { a -> if (n == 0) { a.write(0x26, 0x80); a.write(0x25, 0xFF); a.write(0x24, 0x77) }
        if (n % 30 == 0) { val p = 2048 - 298; a.write(0x11, 0x80); a.write(0x12, 0xF0); a.write(0x13, p and 255); a.write(0x14, 0x80 or (p shr 8)); a.write(0x21, 0x81); a.write(0x22, 0x00); a.write(0x23, 0x80) }; n++ }.also { it.apu.apart = apart } })
    private fun loud(x: List<ShortArray>) = sqrt(x.sumOf { s -> s.sumOf { it.toDouble() * it } } / x.sumOf { it.size })
    private fun hear(sound: () -> SongSound, seconds: Int = 3): List<ShortArray> { val out = ArrayList<ShortArray>(); song().stream(seconds, band = ChipBand(sound, false)) { pcm, _ -> out += pcm }; return out }
    /** How often a second it repeats, by the best match with itself: the note, or a whole part of it. */
    private fun pitch(x: ShortArray): Double { val m = FloatArray(x.size / 2) { x[2 * it].toFloat() }; val from = 6000; return 44100.0 / (60..210).maxBy { lag -> (0 until 3000).sumOf { (m[from + it] * m[from + it + lag]).toDouble() } } }

    @Test fun instrumentsPlayTheSameNotes() {
        val chip = hear({ SongSound() }); val plain = ArrayList<ShortArray>(); song().stream(3) { pcm, _ -> plain += pcm }
        for (i in plain.indices) assertTrue(plain[i].contentEquals(chip[i]))
        val quiet = hear({ SongSound(parts = List(4) { Patch.OFF }) }); assertTrue("${loud(quiet)}", loud(quiet) < 60)
        val first = SongSound().with(3, Patch.OFF); val note = loud(hear({ first }))
        for (p in Patch.TUNED - Patch.CHIP - Patch.OFF) { val x = hear({ first.with(0, p) }); val l = loud(x) / note; val hz = pitch(x[4]); println("$p ${"%.2f".format(l)} as loud, $hz Hz")
            val turns = 440 / hz; assertTrue("$p $hz", abs(turns - Math.round(turns)) < 0.03 * turns); assertTrue("$p $l", l in 0.25..1.6); assertTrue(x.all { s -> s.none { abs(it.toInt()) > 32000 } }) }
        val drums = hear({ SongSound().with(0, Patch.OFF).with(3, Patch.DRUMS) }); assertTrue(loud(drums) > 60)
        // Picked while it plays.
        var n = 0; val turned = hear({ if (n++ < 9) SongSound() else SongSound(parts = List(4) { Patch.OFF }) }, 6); assertTrue(loud(turned.take(2)) > 500); assertTrue("${turned.map { loud(listOf(it)).toInt() }}", loud(turned.takeLast(2)) < 60); assertTrue(turned.all { s -> s.none { abs(it.toInt()) > 20000 } })
    }

    @Test fun listsFollowTheirSongs() {
        val fav = SongList("", emptyList()).with("kept:a.gbs#1", true).with("kept:a.gbs#1", true).with("kept:b.lsdsng", true).with("kept:a.gbs#0", true)
        assertEquals(listOf("kept:a.gbs#1", "kept:b.lsdsng", "kept:a.gbs#0"), fav.songs); assertTrue(fav.favorites)
        assertEquals(listOf("kept:b.lsdsng", "kept:a.gbs#1", "kept:a.gbs#0"), fav.moved("kept:b.lsdsng", -1).songs); assertEquals(fav, fav.moved("kept:a.gbs#1", -1)); assertEquals(fav, fav.moved("gone", 1))
        // Renamed, and gone; one that only begins the same stays.
        assertEquals(listOf("kept:New #2.gbs#1", "kept:b.lsdsng", "kept:New #2.gbs#0"), fav.after("a.gbs", "New #2.gbs").songs); assertEquals(fav, fav.after("a.gbs", "New #2.gbs").after("New #2.gbs", "a.gbs"))
        assertEquals(listOf("kept:b.lsdsng"), fav.after("a.gbs", null).songs); assertEquals(fav, fav.after("a", null))
        val all = listOf(fav, SongList("On \"the\" bus | {}", listOf("kept:c.uge"))); assertEquals(all, SongList.decode(SongList.encode(all))); assertTrue(SongList.decode("[{").isEmpty())
        assertEquals(listOf(SongList("", listOf("1", "2", "3")), SongList("A", listOf("4")), SongList("B", listOf("5"))), SongList.both(listOf(SongList("", listOf("1", "2")), SongList("A", listOf("4"))), listOf(SongList("B", listOf("5")), SongList("", listOf("2", "3")))))
    }

    @Test fun theScopeShowsWhatIsHeard() {
        val s = SongScope(); val out = FloatArray(SongScope.WIDE); s.start(); var n = 0; var made = 0
        // Not looked at for the first half second, then it is.
        song().stream(5, parts = object : PartsEar { override val wants get() = n >= 2; override fun hear(parts: List<ShortArray>) = s.hear(parts) }) { pcm, _ -> n++; made += pcm.size / 2; s.moved(pcm.size / 2) }
        assertEquals(4, s.channels); assertTrue(!s.look(0, 20000, out)); assertTrue(!s.look(0, made + 1, out)); assertTrue(!s.look(9, made, out)); assertTrue(!s.look(0, made - 140000, out))
        // An A: a hundred samples a turn, begun where it goes up, the same wherever it's looked at.
        assertTrue(s.look(0, made - 22050, out)); assertTrue(out.max() > 0.5f && out.min() < -0.5f); val ups = (1 until out.size).count { out[it - 1] <= 0 && out[it] > 0 }; assertTrue("$ups", ups in 11..12)
        val again = FloatArray(out.size); assertTrue(s.look(0, made - 22017, again)); assertTrue(out.indices.count { abs(out[it] - again[it]) > 0.3f } < 60)
        assertTrue(s.look(1, made - 22050, out)); assertTrue(out.all { abs(it) < 0.1f }); s.start(); assertEquals(0, s.channels)
    }

    @Test fun aLoopSaysHowLongItIs() {
        // Eight notes of a second and a half, over and over: 12 s a turn.
        val g = GbRecorder({ _, _ -> var n = 0; ChipSource(60.0) { a -> if (n == 0) { a.write(0x26, 0x80); a.write(0x25, 0xFF); a.write(0x24, 0x77) }
            if (n % 90 == 0) { val p = 2048 - intArrayOf(298, 250, 199, 400, 150, 333, 280, 120)[n / 90 % 8]; a.write(0x11, 0x80); a.write(0x12, 0xF0 - 0x10 * (n / 90 % 8)); a.write(0x13, p and 255); a.write(0x14, 0x80 or (p shr 8)) }; n++ } })
        val f = GbRecorder.LoopFinder(44100); var first: Int? = null; var made = 0; g.stream(80) { pcm, _ -> made += pcm.size / 2; if (first == null) { f.add(pcm); first = f.passEnd() } }
        println("$first ${f.turn}"); assertEquals(12.0, f.turn / 44100.0, 0.1); assertEquals(0.0, first!! % f.turn / 44100.0, 0.6)
    }

    @Test fun softerTakesTheEdgeOff() {
        val x = hear({ SongSound() }); fun edge(l: List<ShortArray>) = sqrt(l.sumOf { s -> (2 until s.size).sumOf { i -> (s[i] - s[i - 2]).toDouble().let { it * it } } })
        val s = List(3) { k -> val f = Soften(); val y = x.map { f.run(it, k) }; edge(y) to loud(y) }; println(s)
        assertTrue(s[1].first < s[0].first * 0.6 && s[2].first < s[1].first * 0.75); assertTrue(s[2].second > s[0].second * 0.45)
        val a = SongSound(2, listOf(Patch.PIANO, Patch.CHIP, Patch.BASS, Patch.DRUMS)); assertEquals(a, SongSound.of(a.text())); assertEquals(SongSound(), SongSound.of("9,WHAT")); assertEquals(SongSound(), SongSound.of(null))
    }
}
