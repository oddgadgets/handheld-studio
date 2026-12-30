package dev.oddgadgets.handheldstudio

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import kotlin.math.abs
import kotlin.math.log2

class SongUgeTest {
    /** What's heard every 10 ms: pitch in half tones and loudness of each channel. */
    private class Heard : ChipEar { val pitch = ArrayList<DoubleArray>(); val level = ArrayList<IntArray>(); private val io = IntArray(0x40); private var top = IntArray(4); private var next = 0.0
        override fun write(t: Double, reg: Int, v: Int) { if (reg < 0x40) io[reg] = v }
        override fun look(t: Double, level: (Int) -> Int) { for (c in 0..3) top[c] = maxOf(top[c], level(c)); if (t < next) return; next += 0.01
            pitch += DoubleArray(4) { c -> if (c < 3) 12 * log2(2004.0 / (2048 - minOf(2047, io[0x13 + 5 * c] or (io[0x14 + 5 * c] and 7 shl 8)))) else io[0x22].let { r -> 6 * log2(524288.0 / (if (r and 7 == 0) 0.5 else (r and 7).toDouble()) / (1 shl (r shr 4))) } }; this.level += top; top = IntArray(4) } }
    /** For each channel, how much of the time it does the same, of the time either plays (within 30 ms). [stretch]: how much longer [b] takes. */
    private fun same(a: Heard, b: Heard, stretch: Double): List<Double> = (0..3).map { c -> var all = 0; var good = 0
        for (n in a.level.indices) { val m = (n * stretch).toInt(); if (m >= b.level.size - 3) break; if (a.level[n][c] == 0 && b.level[m][c] == 0) continue; all++
            if ((maxOf(0, m - 3)..m + 3).any { k -> val x = a.level[n][c]; val y = b.level[k][c]; if (x == 0) y == 0 else y > 0 && abs(x - y) <= 4 && abs(a.pitch[n][c] - b.pitch[k][c]) < if (c == 3) 1.5 else 0.6 }) good++ }
        if (all < 20) 1.0 else good.toDouble() / all }
    /** [t] turned into a hUGETracker song, and how alike the two are. */
    private fun turned(what: String, sound: GbRecorder, hz: Double, lsdj: Boolean, seconds: Int): Pair<HugeSong, List<Double>> {
        val uge = SongUge(hz, lsdj); val a = Heard(); sound.record(seconds, notes = object : ChipEar { override fun write(t: Double, reg: Int, v: Int) { uge.write(t, reg, v); a.write(t, reg, v) }; override fun look(t: Double, level: (Int) -> Int) { uge.look(t, level); a.look(t, level) } }) { }
        val g = uge.grid(); val s = uge.song(what, null, seconds.toDouble())!!; val b = Heard(); 
        lateinit var chip: GbApu; val q = HugePlayer(s) { r, v -> chip.write(r, v) }
        GbRecorder({ _, _ -> ChipSource(s.hz) { q.tick() }.also { chip = it.apu; q.start() } }).record(seconds, notes = b) { }
        // Both from their first note.
        val from = (g.zero / 0.01).toInt(); (if (from > 0) a else b).let { h -> repeat(abs(from)) { h.pitch.removeAt(0); h.level.removeAt(0) } }
        val l = same(a, b, g.hz / s.hz)
        println("TURNED $what: ${"%.3f".format(g.hz)} a second, ${g.a}/${g.b} to a row, ${s.patterns.size} patterns, instruments ${s.instruments.map { k -> k.count { it != HugeSong.Instrument() && it != HugeSong.Instrument(wave = it.wave) } }}, alike ${l.map { "%.2f".format(it) }}")
        assertTrue(what, l.average() > 0.75)
        assertArrayEquals(s.bytes(), HugeSong.read(s.bytes(), "x")!!.bytes()); return s to l }
    private fun source(s: HugeSong) = GbRecorder({ _, _ -> lateinit var chip: GbApu; val p = HugePlayer(s) { r, v -> chip.write(r, v) }; ChipSource(s.hz) { p.tick() }.also { chip = it.apu; p.start() } })

    @Test fun `a scale comes out as it went in`() { val s = HugeSong.read(UgeTest.file(), "x")!!; val (t, alike) = turned("scale", source(s), s.hz, false, 5)
        assertTrue(alike.all { it > 0.9 }); assertEquals(null, t.timer); with(HugeSong) { assertEquals(listOf(24, 26, 28, 29), t.patterns.getValue(t.orders[0][0]).map { it.note }.filter { it != NO_NOTE }.take(4)) } }
    @Test fun `swing, volume steps and silence`() {
        // Two notes to 10 ticks, 6 and 4; the first is turned down by setting it going again, the second cut.
        val uge = SongUge(60.0); val loud = IntArray(4); var t = 0.0
        fun play(c: Int, period: Int, v: Int) { val r = 0x12 + 5 * c; uge.write(t, r, v shl 4); uge.write(t, r + 1, period and 255); uge.write(t, r + 2, 0x80 or (period shr 8)); loud[c] = v }
        for (n in 0 until 600) { t = n / 60.0; when (n % 10) { 0 -> play(0, 1546, 15); 1 -> play(0, 1546, 10); 2 -> play(0, 1546, 5); 6 -> play(0, 1797, 12); 8 -> play(0, 1797, 0) }; for (k in 0..2) uge.look(t + 0.001 + k / 180.0) { loud[it] } }
        val g = uge.grid(); assertEquals(6 to 4, g.a to g.b); val s = uge.song("x", null, 10.0)!!; val rows = s.patterns.getValue(s.orders[0][0])
        with(HugeSong) { assertTrue((0 until 60).all { rows[it].note == if (it % 2 == 0) 24 else 36 }) }
        assertEquals(2, s.instruments[0].count { it != HugeSong.Instrument() }); assertEquals(1, s.instruments[0].count { it.table != null && it.volume == 15 }) }
    @Test fun `silence is no song`() { assertNull(SongUge(60.0).song("x", null, 5.0)) }
    @Test fun `real files`() { val dir = File(System.getenv("UGE_DIR") ?: "nothing"); org.junit.Assume.assumeTrue(dir.isDirectory)
        for (f in dir.listFiles()!!.filter { it.extension == "uge" }.sorted()) { val s = HugeSong.read(f.readBytes(), f.nameWithoutExtension)!!; turned(s.name, source(s), s.hz, false, 60) } }
    @Test fun `real GBS files`() { val dir = File(System.getenv("GBS_DIR") ?: "nothing"); org.junit.Assume.assumeTrue(dir.isDirectory)
        for (f in dir.listFiles()!!.filter { it.extension == "gbs" }) { val s = GbsSong.read(f.readBytes(), "x")!!; turned(s.name, GbRecorder({ _, _ -> GbConsole(s.console()) }), ChipSource.SCREEN, false, 60) } }
    @Test fun `real LSDj songs`() { val rom = File(System.getenv("LSDJ_GB") ?: "nothing"); org.junit.Assume.assumeTrue(rom.isFile); val b = rom.readBytes()
        for (f in File(System.getenv("LSDJ_SONGS")!!).listFiles()!!.filter { it.extension in setOf("lsdsng", "lsdprj") }) { val s = LsdjSave.readFile(f.readBytes()); val bpm = SongMidi.tempo(s.song)
            val (u, _) = turned("${s.name} at $bpm", LsdjPlayer(b.size / 0x4000, b[0x147].toInt() and 255, true) { n -> b.copyOfRange(n * 0x4000, n * 0x4000 + 0x4000) }.song(LsdjSave.empty(s.song).bytes), bpm * 0.4, true, 60)
            System.getenv("UGE_OUT")?.let { File(it, "${s.name.trim()}.uge").writeBytes(u.bytes()) } } }
}
