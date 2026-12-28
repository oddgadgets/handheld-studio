package dev.oddgadgets.handheldstudio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** Made-up photos of a printed strip: turned, tilted, in a shadow, with noise, on a dark or a busy table. */
class StripPhotoTest {
    private val ql = QlMedia.all.first { it.id == "62" }
    private val scales = PrintJobs.CALIBRATE_FIRST

    /** [w] × [h] with the print in it, [turn] degrees round, [size] of the photo's height tall and [tilt] narrower at the top. */
    private fun photo(media: PrintMedia, profile: ThermalProfile, turn: Double, w: Int = 1500, h: Int = 1200, size: Double = 0.8, tilt: Double = 0.15, dim: Double = 1.0, busy: Boolean = false, strip: List<Double> = scales): Pair<IntArray, Int> {
        val d = PrintJobs.calibration(media, strip); val look = PrintJobs.thermalLook(d, profile); val paper = 30
        val a = Math.toRadians(turn); val ca = cos(a); val sa = sin(a); val per = d.h / (h * size); val rnd = java.util.Random(7)
        val out = IntArray(w * h) { i -> var sum = 0.0
            for (s in 0 until 4) { val x = i % w + 0.25 + 0.5 * (s % 2) - w / 2; val y = i / w + 0.25 + 0.5 * (s / 2) - h / 2
                val u0 = (x * ca + y * sa) * per; val v0 = (-x * sa + y * ca) * per; val z = 1 + tilt * v0 / d.h; val u = u0 / z + d.w / 2.0; val v = v0 / z + d.h / 2.0
                val c = if (u >= 0 && v >= 0 && u < d.w && v < d.h) look[v.toInt() * d.w + u.toInt()] and 255
                    else if (u >= -paper && v >= -paper && u < d.w + paper && v < d.h + paper) 0xF6
                    else if (busy && ((x / 23).toInt() + (y / 31).toInt()) % 2 == 0) 0xB0 else 0x38
                sum += Math.pow(c / 255.0, 2.2) / 4 }
            // A lamp to one side: the far corner gets under half the light.
            val light = dim * (1.0 - 0.55 * (i % w + i / w) / (w + h))
            val g = (Math.pow(sum * light, 1 / 2.2) * 255 + rnd.nextGaussian() * 3).toInt().coerceIn(0, 255); (255 shl 24) or g * 0x10101 }
        return out to w
    }
    private fun read(p: Pair<IntArray, Int>): StripPhoto.Result { val (px, w) = p; val h = px.size / w; return StripPhoto.read(StripPhoto.shrink(w, h) { y, row -> px.copyInto(row, 0, y * w, (y + 1) * w) }) }
    private fun best(p: Pair<IntArray, Int>, s: List<Double> = scales, m: PrintMedia = ql): StripPhoto.Best { val r = read(p); assertTrue("not found: $r", r is StripPhoto.Result.Found); return StripPhoto.best((r as StripPhoto.Result.Found).read, s, PrintJobs.stripLevels(m)) }

    @Test fun howeverItsHeldItSaysTheSame() {
        val straight = best(photo(ql, ThermalProfile.QL, 0.0, tilt = 0.0)); println("STRIP straight ${straight.tone} ${straight.light} ${straight.dark} ${straight.lightAt} ${straight.darkAt}")
        for ((turn, tilt, dim, busy) in listOf(listOf(12.0, 0.2, 1.0, 0), listOf(90.0, 0.1, 0.5, 1), listOf(197.0, 0.25, 1.0, 1), listOf(270.0, 0.0, 0.3, 0), listOf(45.0, 0.1, 1.0, 1))) {
            val b = best(photo(ql, ThermalProfile.QL, turn as Double, tilt = tilt as Double, dim = dim as Double, busy = busy == 1, size = if (turn % 90 > 10) 0.62 else 0.8)); println("STRIP $turn ${b.tone} ${b.light} ${b.dark} ${b.lightAt} ${b.darkAt}")
            for (k in listOf(false, true)) assertTrue("$turn: ${b.light} ${b.dark} ${b.lightAt} ${b.darkAt}", abs(PrintJobs.inked(b.tone, k, 16) - PrintJobs.inked(straight.tone, k, 16)) < 1.01 / 16)
        }
    }

    @Test fun aPrinterThatRunsDarkerIsToldToGoLighter() {
        val same = best(photo(ql, ThermalProfile.QL, 5.0)); val dark = best(photo(ql, ThermalProfile.QL.copy(spread = 0.24f), 5.0)); val pale = best(photo(ql, ThermalProfile.QL.copy(spread = 0.04f), 5.0))
        println("STRIP pale ${pale.tone} ${pale.off} same ${same.tone} dark ${dark.tone} ${dark.off}")
        assertTrue(dark.tone.light > same.tone.light); assertTrue(pale.tone.light < same.tone.light); assertTrue(dark.tone.dark >= same.tone.dark); assertTrue(pale.tone.dark <= same.tone.dark)
    }

    /** Both greys calibrated from the photo print closer to evenly spread than one setting for the two can. */
    @Test fun eachGreyGetsItsOwn() {
        for (spread in listOf(0.24f, 0.12f)) { val profile = ThermalProfile.QL.copy(spread = spread); val b = best(photo(ql, profile, 5.0))
            fun miss(tone: PrintJobs.Tone): Double { val w = 160; val px = IntArray(w * 40) { val v = 255 - (it % w) / 40 * 85; (255 shl 24) or v * 0x10101 }
                val d = PrintJobs.dither(px, w, 40, ql.printableW, 0, 1.25, tone = tone); val look = PrintJobs.thermalLook(d, profile)
                fun shade(k: Int): Double { val x0 = d.w * k / 4 + 8; val x1 = d.w * (k + 1) / 4 - 8; var sum = 0.0; var n = 0; for (y in 8 until d.h - 8) for (x in x0 until x1) { sum += Math.pow((look[y * d.w + x] and 255) / 255.0, 2.2); n++ }; return Math.pow(sum / n, 1 / 2.2) }
                val l = (shade(1) - shade(3)) / (shade(0) - shade(3)); val k = (shade(2) - shade(3)) / (shade(0) - shade(3)); return abs(l - StripPhoto.LIGHT) + abs(k - StripPhoto.DARK) }
            val one = scales.minOf { miss(PrintJobs.Tone(it)) }; println("STRIP spread $spread own ${b.tone} misses ${miss(b.tone)} best row $one")
            assertTrue("spread $spread: ${miss(b.tone)} against $one", miss(b.tone) <= one + 0.02) }
    }

    /** Whatever the two are set to, a darker shade never gets less ink. */
    @Test fun aDarkerShadeIsNeverLighter() {
        val far = PrintJobs.NUDGES
        for (g in listOf(1.6, 1.25, 0.95)) for (l in -far..far step 4) for (d in -far..far step 4) { val t = PrintJobs.Tone(PrintJobs.nudged(l), PrintJobs.nudged(d))
            val ink = (0..60).map { t.ink(it / 60.0, g) }; assertEquals(0.0, ink.first(), 1e-9); assertEquals(1.0, ink.last(), 1e-9)
            assertTrue("$g light $l dark $d", ink.zipWithNext().all { (a, b) -> b >= a - 1e-9 }) }
    }

    /** A strip whose rows are all far too light or too dark still says which way, and by about as much. */
    @Test fun aStripThatsAllTooLightOrTooDarkStillHelps() {
        val good = best(photo(ql, ThermalProfile.QL, 3.0))
        for (k in listOf(2.2, 0.35)) { val far = scales.map { it * k }; val b = best(photo(ql, ThermalProfile.QL, 3.0, strip = far), far); println("STRIP rows x$k ${b.light} ${b.dark} ${b.lightAt} ${b.darkAt} ${b.off}")
            for (g in listOf(false, true)) assertTrue("x$k ${b.tone} against ${good.tone}", abs(PrintJobs.inked(b.tone, g, 16) - PrintJobs.inked(good.tone, g, 16)) < 2.01 / 16) }
    }

    @Test fun itReadsReceiptsAndCutLabels() {
        for (m in listOf(ReceiptPaper.all[0], ReceiptPaper.all[1], QlMedia.all.first { it.id == "62x29" }, QlMedia.all.first { it.id == "29" })) { val b = best(photo(m, ThermalProfile.QL, 8.0), m = m); println("STRIP ${m.id} ${b.tone} ${b.light} ${b.dark} ${b.off}"); assertEquals(m.id, 0, b.off); assertTrue(m.id, b.lightAt in 0.5..0.8 && b.darkAt in 0.15..0.45) }
    }

    @Test fun noStripIsNoStrip() {
        val rnd = java.util.Random(3); assertEquals(StripPhoto.Result.None, read(IntArray(900 * 700) { (255 shl 24) or rnd.nextInt(256) * 0x10101 } to 900))
        assertEquals(StripPhoto.Result.None, read(IntArray(900 * 700) { -1 } to 900))
        // Too small to measure isn't guessed at.
        assertTrue(read(photo(ql, ThermalProfile.QL, 0.0, size = 0.2)) !is StripPhoto.Result.Found)
    }
}
