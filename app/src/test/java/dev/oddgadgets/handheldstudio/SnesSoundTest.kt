package dev.oddgadgets.handheldstudio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SnesSoundTest {
    /** A program of ours: sets one voice to a square wave, starts it, then counts timer 0 (every 8 ms) at 0x20 and says the count on nothing. */
    private fun program(): ByteArray { val ram = ByteArray(0x10000)
        // One sample: a block that goes round, eight points up and eight down.
        fun put(at: Int, vararg b: Int) = b.forEachIndexed { i, v -> ram[at + i] = v.toByte() }
        put(0x2000, 0xC3, 0x77, 0x77, 0x77, 0x77, 0x99, 0x99, 0x99, 0x99); put(0x1000, 0x00, 0x20, 0x00, 0x20)
        val sets = listOf(0x6C to 0x20, 0x5D to 0x10, 0x0C to 0x7F, 0x1C to 0x7F, 0x00 to 0x40, 0x01 to 0x20, 0x02 to 0x00, 0x03 to 0x08, 0x04 to 0, 0x05 to 0, 0x07 to 0x7F, 0x4C to 1)
        var at = 0x500; for ((r, v) in sets) { put(at, 0x8F, r, 0xF2, 0x8F, v, 0xF3); at += 6 }
        put(at, 0x8F, 64, 0xFA, 0x8F, 1, 0xF1); at += 6
        // MOV A,$FD; CLRC; ADC A,$20; MOV $20,A; BRA back
        put(at, 0xE4, 0xFD, 0x60, 0x84, 0x20, 0xC4, 0x20, 0x2F, 0xF7); return ram }

    @Test fun itPlaysWhatAProgramSetsAndKeepsTime() {
        val ram = program(); val s = SnesSound(ram, 0x500); val out = ShortArray(32000 * 2); s.fill(out)
        assertFalse(s.stuck); assertEquals(1, s.begun)
        // 64 steps of an eighth of a millisecond: 125 a second.
        assertTrue("${ram[0x20]}", ram[0x20].toInt() and 255 in 124..125)
        // Sixteen points at half speed: 1000 a second; left twice as loud as right.
        val left = (4000 until 32000).map { out[2 * it].toInt() }; val ups = left.zipWithNext().count { (a, b) -> a < 0 && b >= 0 }; assertTrue("$ups", ups in 870..880)
        assertTrue(left.max() > 5000); assertEquals(0.5, (4000 until 32000).maxOf { out[2 * it + 1].toInt() } / left.max().toDouble(), 0.01)
    }

    @Test fun anotherGameHasNoTunes() { assertNull(PaintTunes.read(ByteArray(0x100000) { (it * 31).toByte() })); assertNull(PaintTunes.kept(ByteArray(5))) }

    /** The real ones, when the game file is there: three different tunes, none stops, as loud as music is. TUNES=folder writes them to listen to. */
    @Test fun marioPaintsOwnTunes() {
        for (path in (System.getenv("MARIO_PAINT_GAMES") ?: System.getenv("MARIO_PAINT_SFC") ?: return).split(':')) { val ram = PaintTunes.read(File(path).readBytes()); assertTrue(path, ram != null)
            val each = (0 until PaintTunes.COUNT).map { n -> val s = PaintTunes.play(ram!!, n); val r = Resampler(640); val out = ArrayList<ShortArray>(); val t0 = System.nanoTime()
                repeat(System.getenv("TUNES_S")?.toInt() ?: 20) { val b = ShortArray(64000); s.fill(b); out += r.next(b) }
                val all = out.fold(ShortArray(0)) { a, b -> a + b }; val loud = out.map { b -> Math.sqrt(b.sumOf { it.toDouble() * it } / b.size) }
                println("TUNE ${File(path).name} $n: ${s.begun} notes, loud ${loud.average().toInt()}, softest second ${loud.drop(1).min().toInt()}, peak ${all.maxOf { Math.abs(it.toInt()) }}, ${(System.nanoTime() - t0) / 1000000} ms")
                assertFalse(s.stuck); assertTrue(s.begun > 40); assertTrue(loud.drop(1).all { it > 100 })
                System.getenv("TUNES")?.let { d -> File(d).mkdirs(); File(d, "${File(path).nameWithoutExtension}-$n.wav").writeBytes(java.nio.ByteBuffer.allocate(44 + all.size * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN).apply {
                    put("RIFF".toByteArray()); putInt(36 + all.size * 2); put("WAVEfmt ".toByteArray()); putInt(16); putShort(1); putShort(2); putInt(22050); putInt(88200); putShort(4); putShort(16); put("data".toByteArray()); putInt(all.size * 2); all.forEach { putShort(it) } }.array()) }
                s.begun }
            assertEquals(3, each.distinct().size) }
    }
}
