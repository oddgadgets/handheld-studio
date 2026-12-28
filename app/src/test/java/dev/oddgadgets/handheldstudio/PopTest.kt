package dev.oddgadgets.handheldstudio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class PopTest {
    private val turn = 2.0 * Math.PI
    private fun end(n: Int) = Pop.ms(n).toInt()
    @Test fun leavesItsTileFlatAndGetsToTheMiddleFaceOn() { for (n in 2..12) for (i in 0 until n) {
        val a = Pop.at(i, n, 0f, 1.2f, 2f); assertEquals(1.2f, a.x, 0.001f); assertEquals(2f, a.y, 0.001f); assertEquals(0f, a.z, 0.001f); assertEquals(0f, a.rx, 0.001f); assertEquals(0f, a.ry, 0.001f)
        val b = Pop.at(i, n, if (i == 0) Pop.LAND else Pop.hit(i, n), 1.2f, 2f); for (v in listOf(b.x, b.y, b.z)) assertEquals(0f, v, 0.001f); for (v in listOf(b.rx, b.ry)) { val r = abs(v.toDouble()) % turn; assertTrue(minOf(r, turn - r) < 0.001) }
    } }
    @Test fun nothingJumpsOnTheWay() { for (n in listOf(2, 3, 7, 12)) for (i in 0 until n) { var p = Pop.at(i, n, 0f, -1f, 1.5f)
        for (t in 5..(if (i == 0) Pop.LAND else Pop.hit(i, n)).toInt() step 5) { val q = Pop.at(i, n, t.toFloat(), -1f, 1.5f)
            assertTrue("$i of $n at $t", abs(q.x - p.x) < 0.16f && abs(q.y - p.y) < 0.16f && abs(q.z - p.z) < 0.16f)
            // A full turn is the same as none.
            for (d in listOf(q.rx - p.rx, q.ry - p.ry)) { val r = abs(d.toDouble()) % turn; assertTrue("turn $i of $n at $t", minOf(r, turn - r) < 0.13) }
            p = q } } }
    /** Owner: "we don't see the cards flying into the back, they overlap from the start". From tiles side by side: well apart, small in the distance and clear of the first, then back behind it. */
    @Test fun youSeeThemFlyOffAndBack() { for (n in 2..6) { fun seen(i: Int, t: Float): Triple<Float, Float, Float> { val a = Pop.at(i, n, t, (i % 3 - 1f) * 1.1f, 1.4f); val k = Pop.scale(a.z); return Triple(a.x * k, a.y * k, k) }
        for (i in 1 until n) { var clear = 0; for (t in Pop.LAND.toInt()..Pop.hit(i, n).toInt() step 10) { val (x, y, k) = seen(i, t.toFloat()); if (abs(x) > 0.5f + k / 2f || abs(y) > 0.45f + k * 0.45f) clear += 10 }
            assertTrue("$i of $n clear for $clear ms", clear >= 120); assertTrue((0..Pop.hit(i, n).toInt()).minOf { seen(i, it.toFloat()).third } < 0.46f)
            // Never on top of one another while they're on their way out.
            for (j in 1 until i) { val t = 260f; val p = seen(i, t); val q = seen(j, t); assertTrue("$i and $j of $n", abs(p.first - q.first) > 0.25f || abs(p.second - q.second) > 0.25f) } } } }
    /** Owner: "weirdly slow and robotic" (3.4 s), then "too short, doesn't feel impactful" (1.7 s). */
    @Test fun aboutTwoSeconds() { for (n in 2..12) assertTrue("$n: ${Pop.lasts(n)}", Pop.lasts(n) in 1750f..2300f) }
    @Test fun timeStandsStillAtBothBlows() { for (n in 2..12) { var was = 0f; var still = 0
        for (t in 0..Pop.lasts(n).toInt()) { val now = Pop.clock(t.toFloat(), n); assertTrue(now >= was && now - was < 1.1f); if (t > 0 && now == was) still++; was = now }
        assertTrue("$n: $still", still in 115..135); for (t in listOf(100f, Pop.hit(1, n) - 1f, Pop.hit(1, n) + 90f, Pop.meet(n) + 90f)) assertEquals(t, Pop.clock(Pop.real(t, n), n), 0.01f) } }
    @Test fun outInABlinkAndSnapsShut() { for (n in 2..12) for (i in 1 until n) { val d = Pop.depth(i, n); val hit = Pop.hit(i, n); val back = Pop.back(i, n)
        assertEquals(0f, Pop.out(i, n, hit), 0.001f); assertEquals(0f, Pop.out(i, n, back), 0.01f); assertEquals(0f, Pop.out(i, n, Pop.ms(n)), 0.001f)
        val top = (hit.toInt()..back.toInt()).maxByOrNull { Pop.out(i, n, it.toFloat()) }!!; assertEquals(d, Pop.out(i, n, top.toFloat()), 0.01f); assertTrue("$i of $n", top - hit < (back - hit) * 0.45f)
        // Faster and faster on the way back, so it lands with a slap, and then only small bounces, never through the rest.
        assertTrue(Pop.out(i, n, back - 40f) - Pop.out(i, n, back - 20f) > Pop.out(i, n, top + 40f) - Pop.out(i, n, top + 60f))
        for (t in back.toInt() + 1..end(n)) assertTrue(Pop.out(i, n, t.toFloat()) in -0.001f..0.14f * d) }
        for (n in 2..12) assertEquals(0f, Pop.out(0, n, Pop.ms(n)), 0.001f) }
    @Test fun itEndsExactlyOnThePicture() { for (n in 2..12) for (v in listOf(Pop.zoom(n, Pop.ms(n)) - 1f, Pop.shake(n, Pop.ms(n)).x, Pop.shake(n, Pop.ms(n)).y)) assertEquals(0f, v, 0.001f) }
    /** Owner: "aim at the camera instead of top right, bottom left": on the last bit it's right behind the first, coming straight on. */
    @Test fun comesStraightAtYou() { for (n in 2..12) for (i in 1 until n) { val a = Pop.at(i, n, Pop.hit(i, n) - 20f, 1.2f, 2f); assertTrue(abs(a.x) < 0.05f && abs(a.y) < 0.05f && a.z > 0.1f) } }
    /** The Swing switch: level at the blow, over to one side, then to the other, and level again at the end. */
    @Test fun swingGoesOverAndBack() { for (n in 2..12) for (reach in listOf(0f, 1f)) { val a = (0..Pop.ms(n).toInt()).map { Pop.lean(it.toFloat(), n, reach) }
        assertEquals(0f, a[Pop.hit(1, n).toInt()], 0.01f); assertEquals(0f, a.last(), 0.01f); assertTrue("$n: ${a.min()} ${a.max()}", a.max() > 0.1f && a.min() < -0.03f); for (k in 1 until a.size) assertTrue("$n at $k", abs(a[k] - a[k - 1]) < 0.05f) } }
}
