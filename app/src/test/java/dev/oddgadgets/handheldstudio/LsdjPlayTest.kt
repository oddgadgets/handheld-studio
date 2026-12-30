package dev.oddgadgets.handheldstudio

import android.view.KeyEvent
import java.io.File
import kotlin.math.abs
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/** What LSDj gets from outside: controllers, MIDI, muting, going back. */
class LsdjPlayTest {
    @Test fun `a controller's buttons`() { val got = ArrayList<Int>(); var map = PadMap(); val k = PadKeys({ map }) { got += it }
        assertTrue(k.key(KeyEvent.KEYCODE_BUTTON_A, true)); assertTrue(k.key(KeyEvent.KEYCODE_BUTTON_A, true)); map = map.with(KeyEvent.KEYCODE_BUTTON_B, Pad.A); assertTrue(k.key(KeyEvent.KEYCODE_BUTTON_A, false))
        k.key(KeyEvent.KEYCODE_BUTTON_A, true); k.key(KeyEvent.KEYCODE_BUTTON_A, false); assertEquals(listOf(Pad.A, 0, Pad.B, 0), got); got.clear()
        // Both at once, but never next to Select: that erases all songs.
        k.key(KeyEvent.KEYCODE_BUTTON_X, true); k.key(KeyEvent.KEYCODE_BUTTON_L1, true); assertEquals(listOf(Pad.A or Pad.B, Pad.SELECT), got); k.letGo(); assertEquals(0, got.last()); got.clear()
        // Not ours: the volume, back.
        for (c in listOf(KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_Q)) { assertFalse(k.key(c, true)); assertFalse(k.key(c, false)) }; assertEquals(emptyList<Int>(), got) }

    @Test fun `every button can have another key`() { val a = KeyEvent.KEYCODE_BUTTON_A; val b = KeyEvent.KEYCODE_BUTTON_B
        // A and B swap in one go, and back; a keyboard's keys stay out of it.
        val m = PadMap().with(b, Pad.A); assertEquals(Pad.A, m.keys[b]); assertEquals(Pad.B, m.keys[a]); assertEquals(Pad.A, m.keys[KeyEvent.KEYCODE_X]); assertEquals("", m.with(a, Pad.A).text())
        // One of two: the other one stays, nobody loses their last key.
        val n = m.with(KeyEvent.KEYCODE_BUTTON_X, Pad.START); assertEquals(listOf(KeyEvent.KEYCODE_BUTTON_Y, KeyEvent.KEYCODE_C), n.of(PadMap.BOTH)); assertEquals(4, n.of(Pad.START).count { !PadMap.board(it) })
        // One nobody had, as on an unknown controller; never the phone's own.
        assertEquals(Pad.UP, n.with(KeyEvent.KEYCODE_BUTTON_7, Pad.UP).keys[KeyEvent.KEYCODE_BUTTON_7]); for (c in listOf(KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_HOME, 0)) assertSame(n, n.with(c, Pad.A))
        assertEquals(n.keys, PadMap.of(n.text()).keys); for (t in listOf(null, "", "x", "1:2:3,a:b", "96:999")) assertEquals(PadMap.USUAL, PadMap.of(t).keys)
        assertEquals(listOf("L1", "R2", "Start", "Select", "X", "Shift", "Up", "Right", "16", "7"), listOf(KeyEvent.KEYCODE_BUTTON_L1, KeyEvent.KEYCODE_BUTTON_R2, KeyEvent.KEYCODE_BUTTON_START, KeyEvent.KEYCODE_BUTTON_SELECT, KeyEvent.KEYCODE_X, KeyEvent.KEYCODE_SHIFT_LEFT, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_BUTTON_16, KeyEvent.KEYCODE_7).map(PadMap::name))
        var p: PadMap = PadMap(); val r = java.util.Random(1); repeat(500) { p = p.with(PadMap.USUAL.keys.random(kotlin.random.Random(r.nextInt())), PadMap.BUTTONS[r.nextInt(9)]); for (x in PadMap.BUTTONS) assertTrue(p.of(x).any { !PadMap.board(it) }) } }

    @Test fun `a stick gives one way at a time`() { val got = ArrayList<Int>(); val k = PadKeys({ PadMap() }) { got += it }
        k.stick(0.3f, 0f); assertEquals(0, got.size); k.stick(0.9f, 0.1f); k.stick(0.7f, 0.8f); k.stick(0.4f, 0.1f); assertEquals(listOf(Pad.RIGHT), got)
        k.stick(0.1f, 0.9f); k.stick(0f, 0f); assertEquals(listOf(Pad.RIGHT, Pad.DOWN, 0), got); k.stick(0f, -1f); k.key(KeyEvent.KEYCODE_DPAD_LEFT, true); assertEquals(1, Integer.bitCount(got.last() and 0xF0)) }

    @Test fun `notes are keys of a PC keyboard`() { val l = LsdjLink(); fun k(n: Int) = l.keys(n).map { it shr 1 }
        // The first time to the lowest octave; then only as far as needed.
        assertEquals(List(5) { 5 } + 0x1A, k(36)); assertEquals(listOf(0x15), k(48)); assertEquals(listOf(6, 0x15), k(60)); assertEquals(listOf(0x3A), k(59)); assertEquals(listOf(5, 0x1A), k(36))
        // What it hasn't got is the nearest it has.
        assertEquals(listOf(0x1A), k(3)); assertEquals(listOf(6, 6, 6, 6, 0x3C), k(127))
        assertEquals(63 + 2, l.instrument(2).size); assertEquals(listOf(4), l.instrument(1).map { it shr 1 }); assertEquals(emptyList<Int>(), l.instrument(1)) }

    @Test fun `going back keeps what matters`() { val p = LsdjPast(); val s = ByteArray(LsdjSave.SIZE); p.see(s, 0); p.see(s, 30_000); assertEquals(1, p.moments.size)
        // Its own clock going on is no change; another song in its file list neither.
        s[0x3FB3] = 5; s[0x9000] = 1; p.see(s, 60_000); assertEquals(1, p.moments.size); s[7] = 1; p.see(s, 90_000); assertEquals(2, p.moments.size); assertEquals(0.toByte(), p.moments[0].song[7])
        for (i in 1..200) { s[8] = i.toByte(); s[9] = (i shr 7).toByte(); p.see(s, 90_000 + i * 30_000L) }
        assertEquals(LsdjPast.MOST, p.moments.size); assertEquals(0L, p.moments[0].at); assertEquals(90_000 + 6_000_000L, p.moments.last().at); assertEquals(p.moments.map { it.at }.sorted(), p.moments.map { it.at })
        val gaps = p.moments.zipWithNext { a, b -> b.at - a.at }; assertTrue("$gaps", gaps.max() <= 400_000)
        assertEquals(listOf("5 s ago", "55 s ago", "1 min ago", "12 min ago"), listOf(1000L, 59_000L, 61_000L, 779_000L).map(::lsdjAgo)) }

    private fun beep(apu: GbApu) { apu.write(0x26, 0x80); apu.write(0x25, 0xFF); apu.write(0x24, 0x77); for (o in listOf(0x10, 0x15)) { apu.write(o + 1, 0x80); apu.write(o + 2, 0xF0); apu.write(o + 3, 0x00); apu.write(o + 4, 0x86) } }
    @Test fun `muting a channel leaves the others as they were`() { fun loud(p: ShortArray) = p.maxOf { abs(it.toInt()) }
        val a = GbApu(44100); val b = GbApu(44100); for (x in listOf(a, b)) { x.apart = true; beep(x); x.tick(4194304 / 4) }; a.drain(); b.drain()
        val m = ChannelMute(); assertFalse(m.on); fun next(x: GbApu): Pair<List<ShortArray>, ShortArray> { x.tick(4194304 / 4); val p = x.drainApart(); return p to x.drain() }
        next(a); val (p0, s0) = next(b); m.tap(0); m.run(s0, p0)
        // Slowly enough not to click: never a bigger step than the wave itself makes.
        assertTrue(p0[0][20].toInt() != 0 && p0[0].drop(1000).all { it.toInt() == 0 })
        val (pa, sa) = next(a); val (pb, sb) = next(b); m.run(sb, pb); assertTrue(loud(pa[0]) > 1000); assertEquals(0, loud(pb[0])); assertTrue(loud(pb[1]) > 1000); assertArrayEquals(pa[1], pb[1])
        // What's left is the other one, and in slices it's the same.
        assertTrue(sb.indices.all { abs(sb[it] - pb[1][it]) < 8 }); assertTrue(sa.indices.any { abs(sa[it] - sb[it]) > 1000 })
        val whole = ChannelMute().also { it.solo(1, 4) }; val cut = ChannelMute().also { it.solo(1, 4) }; assertEquals(13, cut.muted); val x = sa.copyOf(); val y = sa.copyOf(); val px = pa.map { it.copyOf() }; val py = pa.map { it.copyOf() }
        whole.run(x, px); for (i in 0 until y.size / 2 step 441) cut.run(y, py, i, minOf(i + 441, y.size / 2)); assertArrayEquals(x, y); cut.solo(1, 4); assertEquals(0, cut.muted); assertTrue(cut.on)
        val three = ChannelMute().also { it.solo(0, 3) }; assertEquals(6, three.muted); three.tap(1); assertEquals(4, three.muted)
        // And back, without a step.
        m.tap(0); val (p1, s1) = next(b); m.run(s1, p1); assertTrue(loud(p1[0]) > 1000); assertFalse(m.on) }

    @Test fun `a recording's channels`() { val f = File.createTempFile("take", ".pcm"); val t = SongAudio.Take(f, apart = 4); val on = ShortArray(200) { 500 }; val no = ShortArray(200)
        t.add(on, listOf(on, no, no, on)); t.add(on, null); t.add(on, listOf(no, no, no, on)); t.done(); assertEquals(300, t.frames); assertEquals(listOf(0, 3), t.parts.map { it.first })
        assertEquals(listOf(500, 0, 0), listOf(0, 100, 200).map { t.parts[0].second.read(it, 1)[0].toInt() }); assertEquals(500, t.parts[1].second.read(200, 1)[0].toInt())
        SongAudio.Take.delete(f); assertTrue(f.parentFile!!.listFiles()!!.none { it.name.startsWith(f.name) }) }

    /** With the owner's own LSDj (LSDJ_GB) and an empty save of it (LSDJ_FRESH): it follows a clock, and plays keys at their own height. */
    @Test fun `real LSDj on a MIDI cable`() { val f = File(System.getenv("LSDJ_GB") ?: "nothing"); val fresh = File(System.getenv("LSDJ_FRESH") ?: "nothing"); assumeTrue(f.exists() && fresh.exists())
        val rom = f.readBytes(); val p = LsdjPlayer(rom.size / 0x4000, SgbBorder.Header(rom).type) { n -> rom.copyOfRange(n * 0x4000, n * 0x4000 + 0x4000) }
        var gb = p.boot(fresh.readBytes().also { it[LsdjLink.SYNC] = LsdjLink.KEYBD.toByte() }); var l = LsdjLink()
        fun go(screens: Int) = repeat(screens) { val end = gb.clock + 70224; l.frame(gb, (gb.clock / 4194304.0 * 1e9).toLong()); while (gb.clock < end) { if (gb.clock >= l.due) l.send(gb); gb.step() } }
        fun hop(d: Int) { gb.held = Pad.SELECT; go(5); gb.held = Pad.SELECT or d; go(5); gb.held = 0; go(20) }
        p.press(gb, Pad.A); p.press(gb, Pad.A); hop(Pad.RIGHT); p.press(gb, Pad.A); p.press(gb, Pad.A); hop(Pad.RIGHT)
        val io = MiniGb::class.java.getDeclaredField("io").apply { isAccessible = true }.get(gb) as IntArray
        for (n in listOf(36, 48, 61, 95, 50, 40)) { l.note(n, 0); go(16); val hz = 131072.0 / (2048 - (io[0x13] or (io[0x14] and 7 shl 8))); assertEquals("$n", 440 * Math.pow(2.0, (n - 69) / 12.0), hz, hz * 0.02) }
        // The last one is in the phrase now: started with SYNC on MIDI it waits for the clock, goes along, and waits again.
        gb = p.boot(gb.saveRam.copyOf().also { it[LsdjLink.SYNC] = LsdjLink.MIDI.toByte() }); l = LsdjLink(); go(10); p.press(gb, Pad.START); go(60); gb.apu!!.drain(); go(60); assertTrue(gb.apu!!.peak < 200); gb.apu!!.drain()
        fun now() = (gb.clock / 4194304.0 * 1e9).toLong()
        l.clock(0xF8, now()); go(60); assertTrue(gb.apu!!.peak < 200)
        l.clock(0xFA, now()); repeat(100) { l.clock(0xF8, now()); go(1) }; assertTrue("${gb.apu!!.peak}", gb.apu!!.peak > 2000); l.clock(0xFC, now()); go(90); gb.apu!!.drain(); go(60); assertTrue(gb.apu!!.peak < 200) }
}
