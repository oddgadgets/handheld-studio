package dev.oddgadgets.handheldstudio

import org.junit.Assert.*
import org.junit.Test

class CarillonTest {
    private fun pcm(t: Tune, seconds: Int = 1): ShortArray { val parts = ArrayList<ShortArray>(); t.player()!!.record(seconds, false, false, {}, { false }, null) { parts += it }; return parts.flatMap { it.toList() }.toShortArray() }
    private fun hz(p: ShortArray, from: Double, to: Double): Double { val l = (from * 44100).toInt() until (to * 44100).toInt(); val mid = l.sumOf { p[it * 2].toInt() }.toDouble() / l.count()
        return l.count { it > l.first && p[it * 2 - 2] < mid && p[it * 2] >= mid } / (to - from) }

    @Test fun `a save becomes a GBS file, named and known`() {
        val s = TuneFiles.read(save(0x00 to 2, 0x80 to 1, 0x20 to 1), "Tune")!!
        assertEquals("Carillon · 3 songs", s.about()); assertEquals("Tune.gbs", s.fileName); assertEquals("Tune 1", s.name); assertEquals(listOf(Score.MIDI, Score.UGE), s.scores)
        val again = TuneFiles.kept(s.named("Other").bytes(), "gbs", "x")!!; assertEquals("Other", again.title); assertEquals("Carillon · 3 songs", again.about()); assertTrue(s.same(again.bytes())); assertEquals(s.key, again.key)
        assertEquals("GBS · 3 songs · Someone", GbsSong.read(GbsTest.file(), "x")!!.about())
    }
    @Test fun `it finds the songs that are there`() {
        assertEquals(listOf(0, 1, 4), Carillon.songs(save(0x00 to 2, 0x80 to 1, 0x20 to 1)))
        // 48 steps from the start: over where the fifth song would begin.
        assertEquals(listOf(0), Carillon.songs(save(0x00 to 48))); assertEquals(listOf(7), Carillon.songs(save(0xE0 to 32)))
        val empty = save(0x00 to 1).also { it.fill(0, 0x1000, 0x4000) }; assertTrue(Carillon.songs(empty).isEmpty()); assertNull(Carillon.read(empty, "x"))
        assertNull(Carillon.read(ByteArray(0x8000), "x")); assertNull(Carillon.read(save(0 to 1).copyOf(0x3FFF), "x")); assertNotNull(Carillon.read(save(0 to 1).copyOf(0x4000), "x")); assertNotNull(Carillon.read(save(0 to 1).copyOf(0x20000), "x"))
        assertTrue(Carillon.isEditor("CARILLON EDITOR")); assertFalse(Carillon.isEditor("MUSIC"))
    }
    @Test fun `each song is started by its own number`() {
        val all = Carillon.read(save(0x00 to 2, 0x80 to 1, 0x20 to 1), "x")!!.all
        // 131072 / (1024 - 64 * number), and it isn't touched without samples.
        for ((t, n) in all.zip(listOf(0, 1, 4))) assertEquals(131072.0 / (1024 - 64 * n), hz(pcm(t), 0.1, 0.9), 3.0)
    }
    @Test fun `samples get their four turns a frame`() {
        val p = pcm(Carillon.read(save(0x00 to 2, samples = true), "x")!!)
        // One up for each turn: 239 of them a second.
        for (at in listOf(0.3, 0.6)) assertEquals(131072.0 / (1024 - at * 238.9), hz(p, at - 0.1, at + 0.1), 6.0)
    }
    /** Real ones, when there's a folder of them outside the project. */
    @Test fun `real files`() { val dir = java.io.File(System.getenv("CARILLON_DIR") ?: "nothing"); org.junit.Assume.assumeTrue(dir.isDirectory)
        for (f in dir.listFiles()!!.filter { it.extension == "sav" }.sorted()) { val g = Carillon.read(f.readBytes(), f.nameWithoutExtension); val at = System.nanoTime(); val parts = ArrayList<ShortArray>()
            val l = g?.player()?.record(120, true, false, {}, { false }, null) { parts += it }; val uge = g?.player()?.score(Score.UGE, 30, true, {}, { false })
            println("CARILLON ${f.name}: ${g?.about()} ${g?.bytes()?.size} | ${l?.frames?.div(44100.0)} s, round ${l?.looped}, peak ${parts.maxOfOrNull { p -> p.maxOf { it.toInt() } }}, uge ${uge?.size}, made in ${(System.nanoTime() - at) / 1_000_000} ms") } }

    companion object {
        /**
         * A made-up save with songs of so many steps at those places in the order. The player in it is this test's own: song n is a square wave of 1024 + 64 × n,
         * and with [samples] it goes one up for each turn those get.
         */
        fun save(vararg songs: Pair<Int, Int>, samples: Boolean = false): ByteArray { val d = ByteArray(0x8000)
            fun put(at: Int, vararg v: Int) = v.forEachIndexed { i, b -> d[at + i] = b.toByte() }
            for (i in 0 until 5) put(3 * i, 0xC3, 0x20 + 0x20 * minOf(i, 4), 0x40)
            "CARILLON PLAYER".toByteArray().copyInto(d, 0x0F)
            // Initialize: sound on. MusicStart: song 0, no turns yet. SongSelect: that song.
            put(0x20, 0x3E, 0x80, 0xE0, 0x26, 0x3E, 0x77, 0xE0, 0x24, 0x3E, 0xFF, 0xE0, 0x25, 0x3E, 0x80, 0xE0, 0x11, 0x3E, 0xF0, 0xE0, 0x12, 0xC9)
            put(0x40, 0xAF, 0xEA, 0xC0, 0xC7, 0xEA, 0xC1, 0xC7, 0xEA, 0xC2, 0xC7, 0xC9); put(0xA0, 0xEA, 0xC0, 0xC7, 0xC9)
            // MusicUpdate: pitch = 1024 + 64 * song + turns; set going only the first time.
            put(0x100, 0xFA, 0xC0, 0xC7, 0x26, 0, 0x6F, 0x29, 0x29, 0x29, 0x29, 0x29, 0x29, 0xFA, 0xC1, 0xC7, 0x85, 0xE0, 0x13, 0x7C, 0xC6, 4, 0x47, 0xFA, 0xC2, 0xC7, 0xB7, 0x20, 4, 0x3C, 0xEA, 0xC2, 0xC7)
            put(0x120, 0xFA, 0xC2, 0xC7, 0x3D, 0x20, 0x09, 0x3C, 0x3C, 0xEA, 0xC2, 0xC7, 0x78, 0xF6, 0x80, 0x47, 0x78, 0xE0, 0x14, 0xC9)
            for ((at, n) in songs) for (k in 0 until n) d[0xF00 + at + k] = 0x50; put(0x1000, 0x10)
            // SampleUpdate: one more turn.
            put(0x4000, 0xFA, 0xC1, 0xC7, 0x3C, 0xEA, 0xC1, 0xC7, 0xC9); if (samples) put(0x4100, 1)
            return d }
    }
}
