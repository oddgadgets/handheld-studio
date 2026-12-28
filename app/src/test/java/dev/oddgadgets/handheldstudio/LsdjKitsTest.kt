package dev.oddgadgets.handheldstudio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class LsdjKitsTest {
    /** Nothing of LSDj: a title, some free banks, and what the fonts and palettes are found by, all from [seed]. */
    private fun rom(version: String = "9.4.2", free: IntRange = 8..12, seed: Int = 1): ByteArray = ByteArray(64 * 0x4000).also { r ->
        "LSDj-v$version".toByteArray().copyInto(r, 0x134); for (b in free) r.fill(-1, b * 0x4000, (b + 1) * 0x4000)
        val names = 27 * 0x4000 + 100 + seed; fun name(at: Int, s: String) = s.toByteArray().copyInto(r, at)
        for (i in 0 until 3) name(names + 5 * i, "FNT$i"); for (i in 0 until 4) name(names + 15 + 5 * i, "PAL${seed + i % 2}")
        r[names + 15 + 20 + 4] = 9
        val back = 0x4000 + 500 + 8 * seed; for (i in 0 until 80) r[back - 80 + i] = (seed * 10 + i % 7 + 1).toByte(); for (i in 17..19) r[back + i] = 72
        val gfx = 30 * 0x4000 + 40 + seed; r[gfx] = 1; r[gfx + 1] = 46; r[gfx + 3] = 1; for (i in 0 until 46 * 16 + 3 * 0xE96) r[gfx + 130 + i] = (seed + i % 5 + 2).toByte()
    }
    private fun steps(n: Int, k: Int = 7) = ByteArray(n) { (it * k / 3 % 16).toByte() }

    @Test fun `a kit comes back as it went in`() { for (v in listOf("9.4.2", "8.5.1")) {
        val r = rom(v); assertEquals(5, LsdjKits.read(r).size); assertTrue(LsdjKits.read(r).all { it.empty })
        val a = LsdjKits.Kit(2, "DRUMS", listOf(LsdjKits.Sample("BD", steps(320)), LsdjKits.Sample("SNR", steps(64, 5))))
        val w = LsdjKits.write(r, a); val b = LsdjKits.read(w)[2]
        assertEquals("DRUMS", b.name); assertEquals(listOf("BD", "SNR"), b.samples.map { it.name }); for (i in 0..1) assertArrayEquals(a.samples[i].steps, b.samples[i].steps)
        assertEquals(LsdjKits.ROOM - 192, b.free); assertTrue(LsdjKits.read(w).filter { it.slot != 2 }.all { it.empty })
        // Written again it's the same file; the header's sum is right; nothing outside its bank and the sums moved.
        assertArrayEquals(w, LsdjKits.write(w, b)); var h = 0; for (i in 0x134..0x14C) h = h - w[i] - 1; assertEquals(h.toByte(), w[0x14D])
        assertTrue(w.indices.all { w[it] == r[it] || it / 0x4000 == 10 || it in 0x14D..0x14F })
        // The samples end where LSDj looks for it, the first at 4060.
        val at = 10 * 0x4000; val ends = (0..3).map { i -> (w[at + 2 * i].toInt() and 255) or (w[at + 2 * i + 1].toInt() and 255 shl 8) }; assertEquals(listOf(0x4060, 0x4100, 0x4120, 0), ends)
    } }

    @Test fun `for 9_2 and up a wave is turned by one and upside down`() {
        val s = ByteArray(32).also { it[0] = 15; it[31] = 3 }; fun at(v: String, i: Int): Int { return LsdjKits.write(rom(v), LsdjKits.Kit(0, "A", listOf(LsdjKits.Sample("A", s))))[8 * 0x4000 + 0x60 + i].toInt() and 255 }
        assertEquals("the last step first, then the first", 0xC0, at("9.2.0", 0)); assertEquals(0xF0, at("9.1.0", 0)); assertEquals(0x03, at("9.1.0", 15))
    }

    @Test fun `loops stay with their samples`() { val r = rom(); val k = LsdjKits.Kit(0, "K", listOf(LsdjKits.Sample("A", steps(32)), LsdjKits.Sample("B", steps(32))), loops = 0x4007)
        val b = LsdjKits.read(LsdjKits.write(r, k))[0]; assertEquals(0x4007, b.loops); assertEquals(0x4007, b.plus(b.samples[0]).loops); assertEquals(0, b.without(0).loops); assertEquals("B", b.without(0).samples.single().name) }

    @Test fun `a full kit is full`() { val r = rom(); val s = LsdjKits.Sample("BIG", steps(LsdjKits.ROOM * 2)); val k = LsdjKits.Kit(1, "K", listOf(s)); assertTrue(k.full); assertArrayEquals(s.steps, LsdjKits.read(LsdjKits.write(r, k))[1].samples[0].steps)
        assertThrows(java.io.IOException::class.java) { LsdjKits.write(r, k.plus(LsdjKits.Sample("X", steps(32)))) }
        val many = LsdjKits.Kit(1, "K", List(15) { LsdjKits.Sample("S$it".take(3), steps(32)) }); assertTrue(many.full); assertEquals(15, LsdjKits.read(LsdjKits.write(r, many))[1].samples.size) }

    @Test fun `sound keeps its pitch and length, silence goes`() {
        val rate = 44100; val pcm = FloatArray(rate) { if (it in 10000 until 32050) (0.1 * kotlin.math.sin(it * 2 * Math.PI * 440 / rate)).toFloat() else 0f }
        for (half in listOf(false, true)) { val m = LsdjKits.make(pcm, rate, half)!!; val out = if (half) LsdjKits.RATE / 2 else LsdjKits.RATE; assertFalse(m.cut); assertEquals(0, m.steps.size % 32)
            assertEquals(0.5, m.steps.size.toDouble() / out, 0.01); assertTrue("as loud as it goes", m.steps.max() >= 14 && m.steps.min() <= 1)
            // How strong 440 is beside another note.
            fun at(f: Double): Double { var a = 0.0; var b = 0.0; m.steps.forEachIndexed { i, v -> a += (v - 7.5) * kotlin.math.sin(i * 2 * Math.PI * f / out); b += (v - 7.5) * kotlin.math.cos(i * 2 * Math.PI * f / out) }; return kotlin.math.hypot(a, b) / m.steps.size }
            assertTrue(at(440.0) > 20 * at(700.0)) }
        // Too high to be played: nearly gone beside a low one, not folded down to another note.
        val high = FloatArray(rate) { (0.5 * kotlin.math.sin(it * 2 * Math.PI * 300 / rate) + 0.5 * kotlin.math.sin(it * 2 * Math.PI * 9000 / rate)).toFloat() }; val m = LsdjKits.make(high, rate, false)!!
        var a = 0.0; var b = 0.0; m.steps.forEachIndexed { i, v -> a += v * kotlin.math.sin(i * 2 * Math.PI * (LsdjKits.RATE - 9000) / LsdjKits.RATE); b += v * kotlin.math.cos(i * 2 * Math.PI * (LsdjKits.RATE - 9000) / LsdjKits.RATE) }; assertTrue(kotlin.math.hypot(a, b) / m.steps.size < 0.08)
        assertNull(LsdjKits.make(FloatArray(5000), rate, false)); assertNull(LsdjKits.make(FloatArray(0), rate, false))
        val cut = LsdjKits.make(FloatArray(rate * 5) { if (it % 100 < 50) 0.5f else -0.5f }, rate, false, room = 1000)!!; assertTrue(cut.cut); assertEquals(1984, cut.steps.size)
    }

    @Test fun `names of three`() { assertEquals("KIC", LsdjKits.nameFor("kick-01.wav", emptyList())); assertEquals("KI2", LsdjKits.nameFor("Kick 02.wav", listOf("KIC"))); assertEquals("SMP", LsdjKits.nameFor("\u30c9.wav", emptyList())) }

    @Test fun `the kits a song plays`() { val s = LsdjRescue.blank(9); assertEquals(emptySet<Int>(), LsdjKits.used(s))
        s[0x2040 + 3] = 1; s[0x3080 + 48] = 2; s[0x3080 + 50] = (0x80 + 0x40 + 21).toByte(); s[0x3080 + 57] = 4; assertEquals("named, never played", emptySet<Int>(), LsdjKits.used(s))
        s[17] = 0x20; s[0x7011] = 3; assertEquals(setOf(21), LsdjKits.used(s)); s[18] = 0x03; s[0x7012] = 3; assertEquals(setOf(21, 4), LsdjKits.used(s)) }

    @Test fun `a deleted kit is free`() { val r = rom(); val w = LsdjKits.write(r, LsdjKits.Kit(1, "K", listOf(LsdjKits.Sample("A", steps(32))))); assertTrue(LsdjKits.read(LsdjKits.clear(w, 1))[1].empty); assertEquals(5, LsdjKits.read(LsdjKits.clear(w, 1)).size) }

    @Test fun `any plain WAV`() { val n = 1000; fun v(i: Int) = kotlin.math.sin(i / 9.0) * 0.5
        for ((kind, bits, ch) in listOf(Triple(1, 8, 1), Triple(1, 16, 2), Triple(1, 24, 2), Triple(1, 32, 1), Triple(3, 32, 2))) for (ext in listOf(false, true)) {
            val w = bits / 8; val d = java.nio.ByteBuffer.allocate(200 + n * w * ch).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            d.put("RIFF".toByteArray()).putInt(0).put("WAVE".toByteArray()).put("LIST".toByteArray()).putInt(3).put(ByteArray(4)).put("fmt ".toByteArray()).putInt(if (ext) 40 else 16).putShort((if (ext) 0xFFFE else kind).toShort()).putShort(ch.toShort()).putInt(22050).putInt(22050 * w * ch).putShort((w * ch).toShort()).putShort(bits.toShort())
            if (ext) d.putShort(22).putShort(bits.toShort()).putInt(0).putShort(kind.toShort()).put(ByteArray(14))
            d.put("data".toByteArray()).putInt(n * w * ch); for (i in 0 until n) repeat(ch) { when { kind == 3 -> d.putFloat(v(i).toFloat()); bits == 8 -> d.put((128 + v(i) * 128).toInt().toByte()); bits == 16 -> d.putShort((v(i) * 32768).toInt().toShort())
                bits == 24 -> (v(i) * 8388608).toInt().let { x -> d.put(x.toByte()).put((x shr 8).toByte()).put((x shr 16).toByte()) }; else -> d.putInt((v(i) * 2147483648.0).toInt()) } }
            val s = AudioIn.wav(d.array().copyOf(d.position()))!!; assertEquals("$kind $bits", n, s.pcm.size); assertEquals(22050, s.rate); for (i in 0 until n) assertEquals(v(i).toFloat(), s.pcm[i], if (bits == 8) 0.01f else 0.0001f)
            assertEquals("cut off", n / 2, AudioIn.wav(d.array().copyOf(d.position() - n / 2 * w * ch))!!.pcm.size) }
        assertNull(AudioIn.wav(ByteArray(100))) }

    @Test fun `another version keeps kits, fonts and palettes`() {
        var old = rom(seed = 1); old = LsdjKits.write(old, LsdjKits.Kit(1, "ONE", listOf(LsdjKits.Sample("A", steps(64))))); old = LsdjKits.write(old, LsdjKits.Kit(3, "TWO", listOf(LsdjKits.Sample("B", steps(96)))))
        // The new one has its banks elsewhere and a kit of its own.
        var new = rom("9.5.0", 14..20, seed = 4); new = LsdjKits.write(new, LsdjKits.Kit(0, "NEW", listOf(LsdjKits.Sample("N", steps(32)))))
        val m = LsdjKits.move(old, new); assertEquals(2, m.kits); assertTrue(m.look); val k = LsdjKits.read(m.rom); assertEquals(listOf("NEW", "ONE", "", "TWO"), k.take(4).map { it.name }); assertArrayEquals(steps(96), k[3].samples[0].steps)
        fun has(r: ByteArray, seed: Int) = r[27 * 0x4000 + 100 + 4 + 25].toInt().toChar() to r[0x4000 + 500 + 8 * 4 - 80].toInt() / 10
        assertEquals("the title stays the new one's", "LSDj-v9.5.0", String(m.rom, 0x134, 11)); assertEquals('P', has(m.rom, 1).first); assertEquals(1, has(m.rom, 1).second); assertEquals(3, m.rom[30 * 0x4000 + 44 + 130].toInt())
        // Older to newer: made anew for how the new one plays them.
        val older = LsdjKits.write(rom("8.5.1"), LsdjKits.Kit(0, "OLD", listOf(LsdjKits.Sample("O", steps(64))))); assertArrayEquals(steps(64), LsdjKits.read(LsdjKits.move(older, rom()).rom)[0].samples[0].steps)
        assertThrows(java.io.IOException::class.java) { LsdjKits.move(old, rom(free = 8..9)) }
        val plain = ByteArray(64 * 0x4000).also { "LSDj-v9.5.0".toByteArray().copyInto(it, 0x134); it.fill(-1, 8 * 0x4000, 14 * 0x4000) }; assertFalse(LsdjKits.move(old, plain).look)
    }
}
