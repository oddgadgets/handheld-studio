package dev.oddgadgets.handheldstudio

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LsdjPadTest {
    private val l = Pad.Layout(1000f, 1000f)

    @Test fun aQuickTapIsHeldForTwoFrames() {
        val q = PadQueue(); q.press(Pad.A); q.press(0)
        assertEquals(listOf(Pad.A, Pad.A, 0, 0), List(4) { q.frame() })
    }

    @Test fun pressesStayInOrder() {
        val q = PadQueue(); q.press(Pad.SELECT); q.press(Pad.SELECT or Pad.RIGHT); q.press(Pad.SELECT); q.press(0)
        assertEquals(listOf(Pad.SELECT, Pad.SELECT or Pad.RIGHT, Pad.SELECT, 0), List(8) { q.frame() }.chunked(2).map { it[0] })
        q.press(Pad.A); q.clear(); assertEquals(0, q.frame()); assertEquals(0, q.held)
    }

    private fun PadQueue.all() = List(60) { frame() }.fold(ArrayList<Int>()) { l, m -> if (l.lastOrNull() != m) l += m; l }

    /** What's held when a shortcut comes doesn't mix in, and doesn't come back by itself; presses made meanwhile wait. */
    @Test fun fingersDontTripAShortcut() {
        val q = PadQueue(); q.press(Pad.A); q.combo(LsdjShortcut.PASTE.steps(q.block))
        q.press(Pad.A or Pad.RIGHT); q.press(Pad.A); q.press(0); q.press(Pad.A)
        val s = Pad.SELECT
        assertEquals(listOf(Pad.A, 0, s, s or Pad.A, s, 0, Pad.RIGHT, 0, Pad.A), q.all())
    }

    /** A marked block, as LSDj has it: that decides what Copy, Cut and Paste press. */
    @Test fun aMarkedBlockIsKnown() {
        val s = Pad.SELECT; val b = Pad.B; val a = Pad.A
        fun after(vararg m: Int) = PadQueue().apply { m.forEach(::press); press(0) }.block
        assertTrue(after(s, s or b, s)); assertTrue("moved", after(s, s or b, s, 0, Pad.DOWN, 0, a, a or Pad.UP)); assertTrue("bigger", after(s, s or b, s, 0, s, s or b, s))
        assertTrue("copied", !after(s, s or b, s, 0, b)); assertTrue("cut", !after(s, s or b, s, 0, s, s or a, s)); assertTrue("let go", !after(s, s or b, s, 0, s))
        assertTrue("cloned", !after(s, s or b, s, s or a, s)); assertTrue("four", !after(s, s or b, s, s or b, s, s or b, s, s or b, s)); assertTrue("muted", !after(b, b or s, s))
        assertTrue("another screen", !after(s, s or b, s, 0, s, s or Pad.RIGHT, s))
        val q = PadQueue(); q.combo(LsdjShortcut.SELECT.steps(q.block)); assertTrue(q.block); q.all()
        q.combo(LsdjShortcut.PASTE.steps(q.block)); assertEquals("not a cut", listOf(s, 0, s, s or a, s, 0), q.all()); assertTrue(!q.block)
        for (k in LsdjShortcut.entries) for (on in listOf(false, true)) { val p = PadQueue(); if (on) p.combo(LsdjShortcut.SELECT.steps(false)); p.combo(k.steps(p.block))
            assertEquals("$k $on", k == LsdjShortcut.SELECT && !on || k == LsdjShortcut.LINE || k == LsdjShortcut.ALL, p.block) }
    }

    /** LSDj's help out of a game file, and only the shortcuts that version has. */
    @Test fun theHelpComesFromTheGame() {
        val text = "HELP / V1.2\u0000\u0000SONG\u0000COMMAND LIST\u0000SONG SCREEN\n\n<A>....PUT CHAIN\n<SEL+[B,A]><\n".replace("><\n", ">\n   COPY IT [ALL]\n") +
            "\nWHILE BUSY...\n<L/R+DPAD> GO\n\nLET GO OF <B>\nTO KEEP!\u0000<L> SLIDE\n<Z> DICE\u0000"
        val rom = ByteArray(5000) { 0x77 } + text.toByteArray() + byteArrayOf(0xC5.toByte(), 0, 65, 10, 0)
        val p = LsdjHelp.read(rom)
        assertEquals(listOf("Song", "Commands"), p.map { it.title })
        assertEquals(listOf("A" to "Put chain", "Select+(B,A)" to "Copy it (all)", "" to "While busy", "Left/Right+D-pad" to "Go", "" to "Let go of B to keep!"), p[0].lines.map { it.keys to it.what })
        assertEquals(listOf("L" to "Slide", "Z" to "Dice"), p[1].lines.map { it.keys to it.what })
        assertEquals(listOf(LsdjShortcut.CLONE), LsdjShortcut.of(p))
        assertTrue(LsdjHelp.read(ByteArray(100)).isEmpty()); assertEquals(LsdjShortcut.entries.toList(), LsdjShortcut.of(emptyList()))
    }

    /** With the phone on its side: every button is where it's drawn, in the area and beside the picture. */
    @Test fun onItsSideThePictureIsBetweenTheButtons() {
        for ((w, h, mid) in listOf(Triple(2257f, 900f, 940f), Triple(1700f, 700f, 860f), Triple(3000f, 1700f, 1900f), Triple(1300f, 560f, 460f))) {
            val s = Pad.Layout(w, h, mid); val left = (w - mid) / 2; val right = w - left
            assertEquals(listOf(Pad.A, Pad.B, Pad.SELECT, Pad.START), listOf(s.a, s.b, s.select, s.start).map { s.at(it) })
            val d = s.r * 0.7f
            assertEquals(listOf(Pad.LEFT, Pad.RIGHT, Pad.UP, Pad.DOWN), listOf(Offset(-d, 0f), Offset(d, 0f), Offset(0f, -d), Offset(0f, d)).map { s.at(s.cross + it) })
            assertTrue(s.cross.x - s.r >= 0 && s.cross.x + s.r <= left && s.cross.y - s.r >= 0); assertTrue(s.b.x - s.ab >= right && s.a.x + s.ab <= w && s.a.y - s.ab >= 0)
            assertTrue((s.a - s.b).getDistance() > s.ab * 2); assertTrue(s.select.y + s.pill.height * 0.6f + 9.5f * s.pill.height * 0.16f <= h)
        }
    }

    /** A+B above B: a button of its own that touches nothing, with B pressed first; next to Select it does nothing until lifted. */
    @Test fun bothAtOnce() {
        val both = Pad.A or Pad.B
        for (s in listOf(l, Pad.Layout(1080f, 900f), Pad.Layout(1080f, 500f), Pad.Layout(1600f, 1300f), Pad.Layout(2257f, 900f, 940f), Pad.Layout(1700f, 700f, 860f), Pad.Layout(3000f, 1700f, 1900f), Pad.Layout(1300f, 560f, 460f))) {
            assertEquals(listOf(both, Pad.A, Pad.B, Pad.SELECT, Pad.START), listOf(s.both, s.a, s.b, s.select, s.start).map { s.at(it) })
            assertTrue("${s.w} ${s.h}", s.both.y >= s.bothR && s.both.x + s.bothR <= s.w && (s.both - s.a).getDistance() > s.bothR + s.ab && (s.both - s.b).getDistance() > s.bothR + s.ab)
            assertTrue((s.both - s.cross).getDistance() > s.bothR + s.r)
        }
        assertEquals("slid up from B", Pad.B, Pad.Fingers().let { it.move(l, listOf(1L to l.b)); it.move(l, listOf(1L to l.both)) })
        val q = PadQueue(); q.press(both); q.press(0); assertEquals(listOf(Pad.B, both, 0), q.all())
        val f = Pad.Fingers(); assertEquals(Pad.SELECT, f.move(l, listOf(1L to l.select, 2L to l.both))); assertEquals("Select let go", 0, f.move(l, listOf(2L to l.both)))
        assertEquals(0, f.move(l, emptyList())); assertEquals(both, f.move(l, listOf(3L to l.both))); assertEquals(Pad.SELECT, f.move(l, listOf(3L to l.both, 4L to l.select)))
        assertEquals("two fingers still can", both or Pad.SELECT, Pad.Fingers().move(l, listOf(1L to l.select, 2L to l.a, 3L to l.b)))
    }

    @Test fun theCrossGivesOneDirection() {
        for (deg in 0 until 360 step 5) { val a = Math.toRadians(deg.toDouble())
            val m = l.at(l.cross + Offset(kotlin.math.cos(a).toFloat(), kotlin.math.sin(a).toFloat()) * (l.r * 0.7f))
            assertEquals("at $deg", 1, Integer.bitCount(m)); assertTrue(m and 0xF0 != 0) }
        // A little past the diagonal it keeps the way it had.
        assertEquals(Pad.RIGHT, l.at(l.cross + Offset(50f, 60f), Pad.RIGHT)); assertEquals(Pad.DOWN, l.at(l.cross + Offset(50f, 60f)))
    }

    @Test fun aSlidingFingerKeepsItsPart() {
        val f = Pad.Fingers()
        assertEquals(Pad.A, f.move(l, listOf(1L to l.a)))
        assertEquals("slid off", Pad.A, f.move(l, listOf(1L to Offset(l.a.x, 990f))))
        assertEquals("rolled", Pad.A or Pad.B, f.move(l, listOf(1L to (l.a + l.b) / 2f)))
        assertEquals("with a direction", Pad.B or Pad.LEFT, f.move(l, listOf(1L to l.b, 2L to l.cross - Offset(l.r, 0f))))
        assertEquals("far out", Pad.B or Pad.LEFT, f.move(l, listOf(1L to l.b, 2L to Offset(-200f, l.cross.y))))
        assertEquals(0, f.move(l, emptyList()))
        assertEquals(Pad.START, f.move(l, listOf(3L to l.start)))
    }

    /** The sound doesn't depend on how often the chip is run: small steps and long ones give the same samples. */
    @Test fun longAndShortStepsSoundTheSame() {
        fun play(step: Int): ShortArray { val a = GbApu(44100)
            a.write(0x26, 0x80); a.write(0x24, 0x77); a.write(0x25, 0xFF)
            a.write(0x11, 0x80); a.write(0x12, 0xF3); a.write(0x13, 0x0B); a.write(0x14, 0x86)
            a.write(0x1A, 0x80); for (i in 0..15) a.write(0x30 + i, i * 17); a.write(0x1C, 0x20); a.write(0x1D, 0x00); a.write(0x1E, 0x87)
            a.write(0x21, 0xA1); a.write(0x22, 0x53); a.write(0x23, 0x80)
            var t = 0; while (t < 1 shl 20) { a.tick(step); t += step }
            return a.drain() }
        val fine = play(4)
        assertEquals(11024.0, fine.size / 2.0, 2.0); assertTrue(fine.any { it > 2000 })
        assertArrayEquals(fine, play(4096))
    }
}
