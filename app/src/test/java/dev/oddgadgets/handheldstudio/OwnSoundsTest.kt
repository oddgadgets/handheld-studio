package dev.oddgadgets.handheldstudio

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sqrt

/** Our own instruments for Mario Paint songs, for when its game file isn't there. */
class OwnSoundsTest {
    private val rate = PaintSound.RATE
    private fun loud(d: ShortArray, from: Int = 0, to: Int = d.size) = sqrt((from until to).sumOf { d[it].toDouble() * d[it] } / (to - from))
    private fun loudest(d: ShortArray) = (0 until maxOf(1, d.size - rate / 10) step rate / 40).maxOf { loud(d, it, minOf(it + rate / 10, d.size)) }

    @Test fun `every note of every instrument sounds, clean and as loud as the others`() {
        for (i in 0 until PaintSong.INSTRUMENTS) for (n in 1..PaintSong.HIGHEST) { val d = OwnSounds.wave(i, n); val at = "${PaintPlayer.NAMES[i]} $n"
            assertTrue("$at length ${d.size}", d.size / rate.toDouble() in 0.1..1.3); assertTrue("$at peak", d.maxOf { abs(it.toInt()) } in 2500..11500)
            assertTrue("$at loud ${loudest(d)}", loudest(d) in 1100.0..3900.0)
            assertTrue("$at starts at ${d[0]}, ends at ${d.last()}", d[0].toInt() == 0 && abs(d.last().toInt()) < 40)
            assertSame(d, OwnSounds.wave(i, n)) }
        // Each its own.
        for (n in listOf(3, 10)) assertEquals(15, (0 until 15).map { OwnSounds.wave(it, n).toList() }.toSet().size)
    }
    /** How well [d] repeats itself after [lag] points, 1 = exactly. */
    private fun same(d: ShortArray, from: Int, lag: Double): Double { val n = rate / 10; var ab = 0.0; var aa = 0.0; var bb = 0.0; val whole = lag.toInt(); val part = lag - whole
        for (i in from until from + n) { val a = d[i].toDouble(); val b = d[i + whole] * (1 - part) + d[i + whole + 1] * part; ab += a * b; aa += a * a; bb += b * b }; return ab / sqrt(aa * bb) }
    @Test fun `in tune`() {
        // Which octave each is in; the plane's note and fifth come together an octave under it.
        for ((i, octave) in mapOf(0 to 1.0, 2 to 1.0, 3 to 2.0, 4 to 1.0, 5 to 1.0, 9 to 0.5, 10 to 1.0, 11 to 0.25, 13 to 0.5, 14 to 0.25)) for (n in 1..PaintSong.HIGHEST) {
            val f = 440 * 2.0.pow((PaintPlayer.STAFF[n - 1] - 69) / 12.0) * octave; val d = OwnSounds.wave(i, n)
            fun at(half: Double) = same(d, (rate * 0.2).toInt(), rate / (f * 2.0.pow(half / 12)))
            val right = at(0.0); assertTrue("${PaintPlayer.NAMES[i]} $n $right", right > 0.8); assertTrue("${PaintPlayer.NAMES[i]} $n under ${at(-1.0)} over ${at(1.0)} right $right", right > at(-1.0) && right > at(1.0)) }
    }
    @Test fun `plays, records and writes notes without the game`() {
        var s = PaintSong.empty("t").ending(12).fast(80); for (k in 0 until 12) { s = s.put(k, 1 + k, k)!!; s = s.put(k, 13 - k, 14 - k) ?: s; s = s.put(k, 7, 13) ?: s }
        val parts = ArrayList<Short>(); val len = PaintPlayer(OwnSounds, s).record(60, true, false, {}, { false }, null) { parts += it.toList() }
        assertEquals(parts.size / 2, len.frames); assertEquals(s.seconds, len.frames / 44100.0, 1.2); assertTrue(parts.count { abs(it.toInt()) >= 32700 } < 3); assertTrue(parts.any { it > 5000 })
        assertEquals("MThd", String(PaintPlayer(OwnSounds, s).score(Score.MIDI, 60, true, {}, { false })!!, 0, 4))
        val one = PaintPlayer.one(OwnSounds, 3, 8); assertTrue(one.any { it > 2000 }); assertTrue(abs(one.last().toInt()) < 40)
        // Let go early it fades at once, without a click.
        val v = OwnSounds.voice(); v.start(13, 8); val l = ArrayList<Int>(); repeat(3000) { v.next(); l += v.left }; v.letGo(); repeat(600) { v.next(); l += v.left }; assertTrue(v.silent); assertEquals(0, l.last())
        assertTrue(l.zipWithNext { a, b -> abs(a - b) }.let { d -> d.subList(3000, 3599).max() <= d.subList(1000, 3000).max() + 60 })
    }
    @Test fun `a song keeps whose instruments it's for`() {
        val game = PaintSong.empty("a").put(0, 3, 4)!!; val ours = game.playedOn(true); assertNull(game.ours)
        val back = PaintSong.read(ours.bytes())!!; assertEquals(true, back.ours); assertEquals("a", back.name); assertArrayEquals(game.data, back.data); assertNull(PaintSong.read(game.bytes())!!.ours); assertEquals(false, PaintSong.read(game.playedOn(false).bytes())!!.ours)
        // Whatever else is done to it; the notes, and what an animation finds it by, stay the same.
        assertEquals(true, ours.named("b").put(1, 2, 3)!!.fast(9).looping(true).cleared().ours); assertEquals(game.key, ours.key); assertTrue(game.same(ours.bytes()) && ours.same(game.bytes()))
    }
    /** All of them one after the other, then a tune of our own, as WAVs in OWN_SOUNDS=folder; next to MARIO_PAINT_SFC=file also how loud the game's are. */
    @Test fun `to listen to`() { val dir = java.io.File(System.getenv("OWN_SOUNDS") ?: "nothing"); org.junit.Assume.assumeTrue(dir.exists())
        fun write(name: String, songs: List<PaintSong>, band: Band = OwnSounds) { val all = ArrayList<Short>(); songs.forEach { s -> PaintPlayer(band, s).record(60, true, false, {}, { false }, null) { all += it.toList() } }
            java.io.File(dir, "$name.wav").outputStream().use { SongAudio.wav(SongAudio.Pcm.of(all.toShortArray(), 44100), it) }; println("OWN $name ${all.size / 88200} s peak ${all.maxOf { abs(it.toInt()) }}") }
        write("each", (0 until 15).map { i -> var s = PaintSong.empty("e").ending(5).fast(90); listOf(2, 4, 6, 9).forEachIndexed { k, n -> s = s.put(k, n, i)!! }; s })
        var t = PaintSong.empty("tune").ending(64).fast(110)
        // A walk through C, A minor, F and G: bass and drum, chords, and a line on top that changes hands.
        val roots = listOf(2, 7, 5, 6); val top = listOf(9, 0, 11, 9, 13, 0, 11, 0, 9, 11, 9, 7, 6, 0, 7, 0, 12, 0, 11, 9, 7, 0, 9, 0, 10, 0, 9, 10, 8, 0, 6, 0); val hands = listOf(0, 3, 4, 2)
        for (k in 0 until 64) { val r = roots[k / 8 % 4]; val h = hands[k / 16]
            if (k % 4 == 0) t = t.put(k, r, 14)!!; if (k % 4 == 2) t = t.put(k, 13, 12) ?: t; if (k % 8 == 4) t = t.put(k, 1, 1) ?: t; if (k % 8 == 3) t = t.put(k, r, 13) ?: t
            top[k % 32].takeIf { it > 0 }?.let { n -> t = t.put(k, n, h) ?: t } }
        write("tune", listOf(t))
        val game = System.getenv("MARIO_PAINT_SFC")?.let { java.io.File(it) }?.takeIf { it.exists() }?.readBytes()?.let(PaintSound::read)
        val t0 = System.nanoTime(); for (i in 0 until 15) println("OWN %-9s loud %5.0f, the game's %s, %.2f s, theirs %s".format(PaintPlayer.NAMES[i], loudest(mono(OwnSounds, i)), game?.let { "%.0f".format(loudest(mono(it, i))) }, OwnSounds.length(i, 5), game?.let { "%.2f".format(it.length(i, 5)) })); println("OWN one of each in ${(System.nanoTime() - t0) / 1_000_000} ms")
    }
    private fun mono(b: Band, i: Int) = PaintPlayer.one(b, i, 5).let { d -> ShortArray(d.size / 2) { ((d[2 * it] + d[2 * it + 1]) / 2).toShort() } }
}
