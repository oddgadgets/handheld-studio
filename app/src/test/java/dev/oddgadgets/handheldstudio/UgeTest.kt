package dev.oddgadgets.handheldstudio

import dev.oddgadgets.handheldstudio.HugeSong.Companion.cell
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import kotlin.random.Random

class UgeTest {
    private fun hz(p: ShortArray, from: Double, to: Double): Double { val l = (from * 44100).toInt() until (to * 44100).toInt(); val mid = l.sumOf { p[it * 2].toInt() }.toDouble() / l.count()
        return l.count { it > l.first && p[it * 2 - 2] < mid && p[it * 2] >= mid } / (to - from) }
    /** The first channel. */
    private fun pcm(t: Tune, seconds: Int, once: Boolean = false, length: (TunePlayer.Length) -> Unit = {}): ShortArray { val parts = ArrayList<ShortArray>(); length(t.player()!!.record(seconds, once, false, {}, { false }, { parts += it[0] }) { }); return parts.flatMap { it.toList() }.toShortArray() }

    @Test fun `what is written is read back`() {
        val s = random(1); val r = HugeSong.read(s.bytes(), "x")!!; assertArrayEquals(s.bytes(), r.bytes()); assertEquals("Random", r.name); assertEquals("Nobody", r.by); assertEquals(s.seconds, r.seconds, 0.0); assertEquals(s.key, r.key)
        val n = r.named("Été"); assertEquals("Été", HugeSong.read(n.bytes(), "x")!!.name); assertEquals(r.key, n.key); assertTrue(n.same(s.bytes())); assertFalse(n.same(random(2).bytes())); assertEquals("Été.uge", n.fileName); assertEquals("stem", HugeSong.read(r.named("").bytes(), "stem")!!.name)
        assertEquals("hUGETracker · 0:05 · Nobody", HugeSong.read(file(), "x")!!.about()); assertEquals("Scale", TuneFiles.kept(file(), "uge", "x")!!.title); assertNotNull(TuneFiles.read(file(), "x"))
        for (bad in listOf(ByteArray(0), ByteArray(9000), s.bytes().copyOf(60000), s.bytes().also { it[0] = 7 }, ByteArray(9000) { 6 })) assertNull(HugeSong.read(bad, "x"))
    }
    @Test fun `it plays its notes, and goes round once`() {
        var len: TunePlayer.Length? = null; val p = pcm(HugeSong.read(file(), "x")!!, 60, once = true) { len = it }
        // Eight rows of 5 ticks a note: C-5, D-5, E-5…
        for ((k, note) in listOf(24, 26, 28).withIndex()) assertEquals(131072.0 / (2048 - HugePlayer.period(note)), hz(p, k * 0.67 + 0.1, k * 0.67 + 0.6), 6.0)
        assertTrue(len!!.looped); assertEquals(5.36, len!!.frames / 44100.0 - 3, 0.02)
        val midi = HugeSong.read(file(), "x")!!.player()!!.score(Score.MIDI, 60, true, {}, { false })!!; assertEquals("MThd", String(midi, 0, 4))
        assertEquals(64 * 5 / 256.0, HugeSong.read(file(timer = 240), "x")!!.seconds, 0.001)
    }
    /** The driver itself (`hugedriver.bin`: hUGEDriver, public domain, assembled for 0480) on the made-up Game Boy, next to [HugePlayer]: everything written to the sound chip has to be the same. */
    @Test fun `it does what hUGEDriver does`() { for (seed in 1..40) same("random $seed", random(seed), 1500) }
    /** Real ones, when there's a folder of them outside the project. */
    @Test fun `real files`() { val dir = File(System.getenv("UGE_DIR") ?: "nothing"); org.junit.Assume.assumeTrue(dir.isDirectory)
        for (f in dir.listFiles()!!.filter { it.extension == "uge" }.sorted()) { val s = HugeSong.read(f.readBytes(), f.nameWithoutExtension); assertNotNull(f.name, s); val n = same(f.name, s!!, 4000); val at = System.nanoTime(); val p = pcm(s, 20)
            println("UGE ${f.name}: ${s.name} | ${s.about()} | $n writes the same, peak ${p.maxOf { it.toInt() }} on the first channel, 20 s in ${(System.nanoTime() - at) / 1_000_000} ms"); assertArrayEquals(s.name, s.bytes(), HugeSong.read(s.bytes(), "x")!!.bytes()) } }

    private fun same(what: String, s: HugeSong, ticks: Int): Int {
        // The chip starts its noise twice for one write.
        fun ArrayList<Int>.hear(r: Int, v: Int) { val w = r shl 8 or v; if (r != 0x23 || lastOrNull() != w) add(w) }
        val mine = ArrayList<Int>(); HugePlayer(s) { r, v -> mine.hear(r, v) }.let { p -> p.start(); repeat(ticks) { p.tick() } }
        val real = ArrayList<Int>(); val gb = GbConsole(GbsSong.read(gbs(s), "x")!!.console()); gb.apu.onWrite = { r, v -> real.hear(r, v) }; while (real.size < mine.size + 3) assertTrue(what, gb.go(0.25))
        for (k in mine.indices) if (mine[k] != real[k + 3]) fail("$what, write $k of ${mine.size}: ours ${mine.subList(maxOf(0, k - 8), k + 3).map { "%04x".format(it) }}, theirs ${real.subList(maxOf(0, k - 5), k + 6).map { "%04x".format(it) }}")
        return mine.size }

    /** [s] with the driver in a GBS file, laid out as hUGETracker does. */
    private fun gbs(s: HugeSong): ByteArray = with(HugeSong) {
        val load = 0x400; val rom = ByteArray(0x8000); javaClass.getResourceAsStream("/hugedriver.bin")!!.readBytes().copyInto(rom, 0x480); var at = 0x1000
        fun put(v: ByteArray): Int { v.copyInto(rom, at); at += v.size; return at - v.size }
        fun words(v: List<Int>) = v.flatMap { listOf(it.toByte(), (it shr 8).toByte()) }.toByteArray()
        fun rows(p: IntArray) = p.flatMap { listOf(it.note or (it.instrument and 16 shl 3), (it.instrument and 15 shl 4) or it.effect, it.param).map(Int::toByte) }.toByteArray()
        val used = s.orders.flatMap { it.toList() }.distinct().associateWith { put(rows(s.patterns[it] ?: IntArray(64) { NOTHING })) }
        val orders = s.orders.map { o -> put(words(o.map { used.getValue(it) })) }; val count = put(byteArrayOf((s.count * 2).toByte()))
        val banks = s.instruments.mapIndexed { kind, b -> put(b.flatMap { i -> val t = i.table?.let { t -> put(rows(IntArray(32) { r -> if (r == 31 && t[r].instrument == 0) cell(t[r].note, 1, t[r].effect, t[r].param) else t[r] })) } ?: 0; val table = listOf(t and 255, t shr 8)
            when (kind) { 0 -> listOf(i.sweep, i.duty shl 6 or (i.length and 63), i.envelope) + table + i.start; 1 -> listOf(i.length, i.level shl 5, i.wave) + table + i.start
                else -> listOf(i.envelope) + table + ((i.length and 63) or (if (i.timed) 0x40 else 0) or if (i.short) 0x80 else 0) + listOf(0, 0) }.map(Int::toByte) }.toByteArray()) }
        val nothing = put(byteArrayOf(0xC9.toByte())); val routines = put(words(List(16) { nothing })); val waves = put(s.waves.flatMap { w -> List(16) { (w[2 * it] shl 4 or w[2 * it + 1]).toByte() } }.toByteArray())
        val song = put(byteArrayOf(s.ticks.toByte()) + words(listOf(count) + orders + banks + routines + waves))
        intArrayOf(0x3E, 0x80, 0xE0, 0x26, 0x3E, 0xFF, 0xE0, 0x25, 0x3E, 0x77, 0xE0, 0x24, 0x21, song and 255, song shr 8, 0xC3, 0x80, 0x04).forEachIndexed { k, b -> rom[0x450 + k] = b.toByte() }
        check(at < 0x8000)
        val head = GbsTest.file("x", 1, 1).copyOf(0x70); for ((k, v) in listOf(6 to load, 8 to 0x450, 10 to 0x8E4, 12 to 0xDFFF)) { head[k] = v.toByte(); head[k + 1] = (v shr 8).toByte() }
        head[14] = (s.timer ?: 0).toByte(); head[15] = if (s.timer != null) 4 else 0
        return head + rom.copyOfRange(load, 0x8000) }

    companion object {
        /** A scale: C-5 up, eight rows each, over a noise beat. */
        fun file(name: String = "Scale", timer: Int? = null): ByteArray { val i = HugeSong.Instrument()
            return HugeSong(name, "Nobody", "", listOf(List(15) { i }, List(15) { i.copy(wave = it) }, List(15) { i.copy(fade = 1) }), List(16) { w -> IntArray(32) { (it + w) and 15 } }, 5, timer,
                mapOf(0 to IntArray(64) { if (it % 8 == 0) cell(intArrayOf(24, 26, 28, 29, 31, 33, 35, 36)[it / 8], 3) else HugeSong.NOTHING }, 1 to IntArray(64) { HugeSong.NOTHING }, 3 to IntArray(64) { if (it % 4 == 0) cell(50, 1) else HugeSong.NOTHING }), listOf(intArrayOf(0), intArrayOf(1), intArrayOf(1), intArrayOf(3))).bytes() }
        /** Anything a song can say, at random. */
        fun random(seed: Int): HugeSong { val r = Random(seed); fun chance(n: Int) = r.nextInt(n) == 0
            fun param(fx: Int) = when (fx) { 9 -> listOf(0, 0x40, 0x80, 0xC0, 3, 8)[r.nextInt(6)]; 0xB -> r.nextInt(1, 4); 0xD -> r.nextInt(1, 65); 0xF -> r.nextInt(1, 9); 7, 0xE -> r.nextInt(0, 6); else -> r.nextInt(256) }
            fun row(notes: Int) = (if (chance(3)) r.nextInt(16) else 0).let { fx -> cell(if (chance(notes)) r.nextInt(20, 46) else HugeSong.NO_NOTE, if (chance(2)) r.nextInt(16) else 0, fx, if (fx == 0 && !chance(5)) 0 else param(fx)) }
            fun table() = IntArray(32) { val fx = listOf(0, 1, 2, 4, 5, 6, 8, 9, 0xA, 0xC, 0xE, 0xF)[r.nextInt(12)]; cell(if (chance(2)) r.nextInt(24, 60) else HugeSong.NO_NOTE, if (chance(8)) r.nextInt(1, 32) else 0, fx, if (chance(3)) if (fx == 9) r.nextInt(16) else param(fx) else 0) }
            fun one(k: Int) = HugeSong.Instrument("i$k", r.nextInt(64), chance(3), r.nextInt(16), chance(2), r.nextInt(8), r.nextInt(8), chance(2), r.nextInt(8), r.nextInt(4), r.nextInt(4), r.nextInt(16), chance(2), if (chance(3)) table() else null)
            return HugeSong("Random", "Nobody", "", List(3) { List(15) { one(it) } }, List(16) { IntArray(32) { r.nextInt(16) } }, r.nextInt(1, 9), if (chance(3)) r.nextInt(150, 240) else null,
                (0..7).associateWith { IntArray(64) { row(3) } }, List(4) { IntArray(4) { r.nextInt(8) } }) }
    }
}
