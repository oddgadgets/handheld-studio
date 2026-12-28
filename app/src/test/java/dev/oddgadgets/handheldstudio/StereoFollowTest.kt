package dev.oddgadgets.handheldstudio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** A made-up 3D video, brightness only: a far wall (the eyes 2 apart) and something in front that walks across and comes closer. */
class StereoFollowTest {
    private val w = 480; private val h = 240; private val frames = 100
    private val rnd = java.util.Random(7)
    private fun texture(tw: Int, th: Int) = IntArray((tw / 6 + 1) * (th / 6 + 1)) { 30 + rnd.nextInt(200) }.let { t -> { x: Int, y: Int -> t[y / 6 * (tw / 6 + 1) + x / 6] } }
    private val wall = texture(w + 40, h); private val box = texture(100, 100)
    private var wide = 100
    private fun left(i: Int) = 60 + i * 2
    private fun apart(i: Int) = 4 + i / 10
    private fun eye(i: Int, right: Boolean) = IntArray(w * h) { k -> val x = k % w; val y = k / w
        val bx = x - left(i) - if (right) apart(i) else 0
        if (bx in 0 until wide && y in 120 - wide / 2 until 120 + wide / 2) box(bx, y - 70) else wall(x + if (right) 18 else 20, y) }
    private fun eyes(i: Int) = eye(i, false) to eye(i, true)

    @Test fun goesAlongWithWhatWasTapped() = walks()
    /** Something narrow, with plenty of wall round it. */
    @Test fun aSmallOneIsNotLostToTheWall() { wide = 56; walks() }

    private fun walks() {
        // Tapped halfway, on the one walking: before and after it are followed too.
        val from = 50; val px = (left(from) + wide / 2f) / w; val py = 0.5f
        val first = eyes(from).let { (l, r) -> Stereo.align(l, r, w, h, px, py) }
        if (wide == 100) assertEquals(apart(from) to 0, first)
        val t = StereoVideo.follow(frames, 50_000, from, px, py, first, w, h, ::eyes)
        for (i in 0 until frames) {
            assertTrue("picture $i: ${t.dx(i)} for ${apart(i)}", abs(t.dx(i) - apart(i)) <= 1)
            assertTrue("picture $i's point", abs(t.point(i)!!.first * w - (left(i) + wide / 2)) <= 6)
        }
        // It never jumps, and what's cut off is the same on every picture.
        for (i in 1 until frames) assertTrue(abs(t.dx(i) - t.dx(i - 1)) <= 1)
        val (x0, _, cw, _) = t.box(w, h).toList()
        for (i in 0 until frames) assertTrue(x0 + t.dx(i) >= 0 && x0 + cw + t.dx(i) <= w)
    }

    @Test fun aWallStaysPut() {
        val t = StereoVideo.follow(frames, 50_000, 0, 0.92f, 0.12f, 2 to 0, w, h, ::eyes)
        for (i in 0 until frames) assertEquals(2, t.dx(i))
    }

    @Test fun aPlainPictureKeepsItsDepth() {
        // Nothing to go by (a dark room, with a camera's noise): what was measured stays.
        val t = StereoVideo.follow(frames, 50_000, 10, null, null, 5 to 0, w, h) { IntArray(w * h) { 20 + rnd.nextInt(3) } to IntArray(w * h) { 20 + rnd.nextInt(3) } }
        for (i in 0 until frames) assertEquals(5, t.dx(i))
    }

    @Test fun unreadablePicturesAreSkipped() {
        val t = StereoVideo.follow(frames, 50_000, 0, null, null, 3 to 1, w, h) { null }
        assertEquals(3, t.dx(99)); assertEquals(1, t.dy)
        val u = StereoVideo.follow(1, 50_000, 0, null, null, 3 to 0, w, h, ::eyes)
        assertEquals(3, u.dx(0))
    }
}
