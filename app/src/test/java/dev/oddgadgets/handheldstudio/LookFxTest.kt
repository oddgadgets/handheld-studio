package dev.oddgadgets.handheldstudio

import androidx.compose.animation.core.VectorConverter
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LookFxTest {
    /** Settings in memory. */
    private class Mem : android.content.SharedPreferences {
        val m = HashMap<String, Any?>()
        override fun getAll() = m
        override fun getString(k: String?, d: String?) = m[k] as String? ?: d
        @Suppress("UNCHECKED_CAST") override fun getStringSet(k: String?, d: MutableSet<String>?) = m[k] as MutableSet<String>? ?: d
        override fun getInt(k: String?, d: Int) = m[k] as Int? ?: d
        override fun getLong(k: String?, d: Long) = m[k] as Long? ?: d
        override fun getFloat(k: String?, d: Float) = m[k] as Float? ?: d
        override fun getBoolean(k: String?, d: Boolean) = m[k] as Boolean? ?: d
        override fun contains(k: String?) = k in m
        override fun registerOnSharedPreferenceChangeListener(l: android.content.SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun unregisterOnSharedPreferenceChangeListener(l: android.content.SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun edit() = object : android.content.SharedPreferences.Editor {
            override fun putString(k: String, v: String?) = apply { m[k] = v }
            override fun putStringSet(k: String, v: MutableSet<String>?) = apply { m[k] = v }
            override fun putInt(k: String, v: Int) = apply { m[k] = v }
            override fun putLong(k: String, v: Long) = apply { m[k] = v }
            override fun putFloat(k: String, v: Float) = apply { m[k] = v }
            override fun putBoolean(k: String, v: Boolean) = apply { m[k] = v }
            override fun remove(k: String) = apply { m.remove(k) }
            override fun clear() = apply { m.clear() }
            override fun commit() = true
            override fun apply() {}
        }
    }

    @Test fun everyLooksOwnEffectsAreOfferedThere() = IntroStyle.entries.forEach { t ->
        val f = LookFx.of(t); val player = t == IntroStyle.GBP; val ctr = t == IntroStyle.CTR
        assertTrue("$t load", f.load in LoadEffect.choicesFor(player, ctr, t.turns))
        assertTrue("$t send", f.send in SendLook.shownIn(player))
        assertTrue("$t combine", f.combine in CombineLook.shownIn(player, ctr))
        assertTrue("$t delete", f.delete in DeleteLook.shownIn(!player && !ctr, t.turns))
        assertTrue("$t save", f.save in SaveStyle.shownIn(player))
        assertTrue("$t erase", f.erase in EraseLook.shownIn(!player && !ctr))
        assertTrue("$t plug", f.plug in PlugLook.shown)
        assertTrue("$t page", f.page in PageLook.shown)
    }

    /** No two looks tell the same story at any moment: what a photo travels in, saving, merging, deleting, erasing, loading, and (where there's a menu to land on or a page to turn) landing and page changes. */
    @Test fun everyLookHasItsOwnStoryAtEveryMoment() {
        val looks = IntroStyle.entries - IntroStyle.OFF
        fun <T> own(what: String, of: (LookFx) -> T, among: List<IntroStyle> = looks) { val l = among.map { of(LookFx.of(it)) }; assertEquals("$what: $among = $l", l.size, l.toSet().size) }
        // The Player's photos go as glass blocks and the Super's by vacuum: what carries them only counts where a bundle does.
        own("sending", { f -> f.send to f.bundle.takeIf { f.send == SendLook.FULL || f.send == SendLook.SHORT } })
        // The Player's folder is a memory card of glass slots.
        own("saving", { it.save }, looks - IntroStyle.GBP)
        own("merging", { it.combine }); own("loading", { it.load })
        // The Player's explosion is glass flying apart, the Super's a cartoon bang.
        own("erasing", { it.erase }, looks - IntroStyle.GBP)
        // Docked looks knock their dock's button and don't turn pages as the others do.
        own("landing", { it.hit }, listOf(IntroStyle.DMG, IntroStyle.GBC, IntroStyle.GBA))
        own("page changes", { it.page }, listOf(IntroStyle.DMG, IntroStyle.GBC, IntroStyle.GBA, IntroStyle.SGB))
    }
    @Test fun everyLookPlugsInItsOwnWay() { val l = (IntroStyle.entries - IntroStyle.OFF).map { LookFx.of(it).plug }; assertEquals(l.toString(), l.size, l.toSet().size) }

    @Test fun burstIsForPlayerOnly() = IntroStyle.entries.forEach { t ->
        assertEquals("$t", t == IntroStyle.GBP, CombineLook.BURST in CombineLook.shownIn(t == IntroStyle.GBP, t == IntroStyle.CTR))
    }

    @Test fun everyCubeOfABurstComesHomeBottomRowFirst() {
        for ((w, h) in listOf(128 to 112, 112 to 128, 600 to 112, 128 to 900)) {
            val (cols, rows) = Burst.grid(w, h); assertTrue("$w x $h: $cols x $rows", cols * rows in 40..80)
            for (j in 0 until cols * rows) { assertEquals(0f, Burst.home(j, cols, rows, 0f), 0f); assertEquals(1f, Burst.home(j, cols, rows, 1f), 0f) }
            assertTrue(Burst.home(cols * rows - 1, cols, rows, 0.5f) > Burst.home(0, cols, rows, 0.5f))
        }
        // They start on the ring, pull back, and are touching at the crash.
        assertEquals(1f, Burst.out(0f, 0.55f), 0.001f); assertEquals(1.2f, Burst.out(Burst.WIND, 0.55f), 0.001f); assertEquals(0.55f, Burst.out(Burst.CRASH, 0.55f), 0.001f)
    }

    @Test fun theGlassMirrorsCloudsWithClearGapsAndNoHardLines() {
        val n = 96; val l = List(n) { y -> List(n) { x -> Clouds.light((x + 0.5f) / n, (y + 0.5f) / n) } }; val all = l.flatten()
        assertTrue("clear parts", all.count { it < 0.1f } > all.size / 5); assertTrue("bright parts", all.count { it > 0.6f } > all.size / 20)
        for (y in 0 until n) for (x in 1 until n) { assertTrue(kotlin.math.abs(l[y][x] - l[y][x - 1]) < 0.12f); assertTrue(kotlin.math.abs(l[x][y] - l[x - 1][y]) < 0.12f) }
    }

    @Test fun thePlayersMenuIconsTurnInOneAfterAnother() {
        val end = MenuIn.ms(6)
        for (k in 0 until 6) { assertEquals(90f, MenuIn.turn(k, 0f), 0f); assertEquals(1f, MenuIn.hop(k, 0f), 0f); assertEquals(0f, MenuIn.turn(k, end), 0.01f); assertEquals(0f, MenuIn.hop(k, end), 0.01f); assertEquals(1f, MenuIn.alpha(k, end), 0f) }
        assertTrue(MenuIn.turn(0, 200f) < MenuIn.turn(1, 200f)); assertEquals(-1f, MenuIn.hop(0, 200f), 0.01f)
    }

    @Test fun whatMovesOverGetsThereInEveryLook() {
        for (n in listOf(4, 6, 8, 16)) { val e = Moves.steps(n)
            assertEquals(0f, e.transform(0f), 0f); assertEquals(1f, e.transform(1f), 0f)
            val seen = (0..1000).map { e.transform(it / 1000f) }
            assertEquals("the places $n steps stop at", n + 1, seen.distinct().size); assertEquals(seen.sorted(), seen) }
        val v = Float.VectorConverter
        for (l in IntroStyle.entries) { val a = Moves.spec<Float>(l).vectorize(v); val from = v.convertToVector(0f); val to = v.convertToVector(1f)
            val ms = a.getDurationNanos(from, to, from) / 1_000_000
            assertTrue("$l takes $ms ms", ms in 150..1200)
            assertEquals("$l", 1f, a.getValueFromNanos(ms * 1_000_000 + 1_000_000, from, to, from).value, 0.02f) }
    }

    @Test fun theNextPhotoWaitsWhereItWas() {
        val n = NextPhoto(); assertEquals(0, n.way); assertEquals(1f, n.far, 0f)
        n.go(-1, null); assertEquals(-1, n.way); assertEquals(0f, n.far, 0f); assertEquals(1, n.turns)
        n.done(); assertEquals(0, n.way); assertEquals(1f, n.far, 0f)
    }

    @Test fun theSuperDocksWoodIsRingsOfEveryBrown() {
        val seen = IntArray(4); for (y in 0 until 28) for (x in 0 until 300) seen[Wood.tone(x, y)]++
        for (n in seen) assertTrue("a brown is missing or takes over: ${seen.toList()}", n in 300 * 28 / 8..300 * 28 / 2)
    }

    @Test fun everyConsoleAnswersAPressItsOwnWay() {
        val face = androidx.compose.ui.graphics.Color.White; val ink = androidx.compose.ui.graphics.Color.Black
        fun of(t: IntroStyle) = PressLook.of(t, 4, ink)
        assertEquals(null, of(IntroStyle.OFF)); IntroStyle.entries.filter { it != IntroStyle.OFF }.forEach { assertTrue("$it", of(it) != null) }
        for (t in listOf(IntroStyle.DMG, IntroStyle.GBC)) { assertEquals(ink to face, of(t)!!.colors(face, ink, 1f)); assertEquals(face to ink, of(t)!!.colors(face, ink, 0f)) }
        // Blended: darker, its letters still in the same ink.
        for (t in listOf(IntroStyle.GBA, IntroStyle.SGB)) of(t)!!.colors(face, ink, 1f).let { (f, i) -> assertEquals(ink, i); assertTrue(f.red in 0.5f..0.9f) }
        assertEquals(face to ink, of(IntroStyle.GBP)!!.colors(face, ink, 1f))
    }

    @Test fun aMarkedPhotoIsStillItselfAndAGoneOneIsnt() {
        // Rings on a slope: something in every tile.
        val pic = ByteArray(Glitch.W * Glitch.H) { val x = it % Glitch.W - 60; val y = it / Glitch.W - 50; (((x * x + y * y) / 300 + (x + y and 1)) and 3).toByte() }
        val mem = Glitch.bytes(pic)
        assertArrayEquals(pic, Glitch.wrong(mem, 0, 0))
        for (seed in 0 until 40) {
            val kept = Glitch.wrong(mem, seed, Glitch.KEPT); val wrong = kept.indices.count { kept[it] != pic[it] }
            assertTrue("$seed: $wrong wrong", wrong in pic.size * 3 / 100..pic.size * 35 / 100)
            // It ends as the mark it keeps; not staying, it ends empty.
            assertArrayEquals(kept, Glitch.marked(mem, seed, 1f, true)); assertTrue(Glitch.marked(mem, seed, 1f, false).all { it == Glitch.EMPTY })
            for (b in 0..4) { val g = Glitch.garbage(mem, seed, b); assertTrue("all of it is there", g.all { it in 0..3 }); assertTrue("$seed: too much of it is left", g.indices.count { g[it] == pic[it] } < pic.size / 2) }
            // A marked photo starts dying from the mark it has, gets worse and worse, and is gone in the end.
            assertArrayEquals(kept, Glitch.forGood(mem, seed and 3.inv(), 0f, true).let { if (seed and 3 == 0) it else kept })
            // What it keeps between beats changes nothing, played on or backwards.
            val keep = Glitch.Keep(); for (k in (0..38) + (38 downTo 0)) assertArrayEquals(Glitch.forGood(mem, seed, k / 38f), Glitch.forGood(mem, seed, k / 38f, false, keep))
            fun left(t: Float) = Glitch.forGood(mem, seed, t, true).let { g -> g.indices.count { g[it] == pic[it] } }
            assertTrue(left(0.2f) > left(0.4f) && left(0.4f) > left(0.6f)); assertTrue(Glitch.forGood(mem, seed, 1f).all { it == Glitch.EMPTY })
        }
    }

    /** Deleting (forever or not) never looks the same in two looks; Player's bang and Super's are drawn their own way. */
    @Test fun everyLookDeletesItsOwnWay() {
        val looks = IntroStyle.entries.filter { it != IntroStyle.OFF }.map { LookFx.of(it) }
        assertEquals(looks.size, looks.map { it.delete }.distinct().size)
        assertEquals(2, looks.count { it.erase == EraseLook.EXPLODE }); assertEquals(looks.size - 1, looks.map { it.erase }.distinct().size)
        assertTrue(IntroStyle.entries.all { LookFx.of(it).revive == ReviveLook.REWIND })
    }

    @Test fun rewoundItStartsGoneAndEndsInItsPlace() {
        for (l in DeleteLook.entries - DeleteLook.OFF - DeleteLook.STAMP) { assertTrue("$l", l.leaves(l.back(0f), false)); assertTrue("$l", !l.leaves(l.back(1f), false)); assertEquals(0f, l.back(1f), 0f); assertTrue("$l", l.backMs in 400..2000) }
    }

    @Test fun aWarpSwellsAndShootsAwayWithoutJumps() {
        val l = (0..800).map { warp(it / 800f) }
        assertArrayEquals(floatArrayOf(1f, 1f, 0f, 0f), l.first(), 0.001f); assertTrue(l.last()[0] < 0.07f && l.last()[2] < -8f && l.last()[3] == 1f)
        for (k in 1 until l.size) for (j in listOf(0, 1, 3)) assertTrue("$j at $k", kotlin.math.abs(l[k][j] - l[k - 1][j]) < 0.02f)
    }

    @Test fun nothingPickedFollowsTheLook() {
        var look = IntroStyle.SGB
        val fx = FxPick(Mem(), "combineLook", CombineLook.entries, { it in CombineLook.shownIn(look == IntroStyle.GBP, look == IntroStyle.CTR) }) { LookFx.of(look).combine }
        assertNull(fx.pick); assertEquals(CombineLook.PILE, fx.now)
        look = IntroStyle.GBP; assertEquals(CombineLook.BURST, fx.now)
    }

    @Test fun aPickThatDoesntFitWaitsForItsLook() {
        var look = IntroStyle.GBP; val mem = Mem()
        val fx = FxPick(mem, "combineLook", CombineLook.entries, { it in CombineLook.shownIn(look == IntroStyle.GBP, look == IntroStyle.CTR) }) { LookFx.of(look).combine }
        fx.set(CombineLook.JOSTLE)
        look = IntroStyle.CTR; assertNull(fx.pick); assertEquals(CombineLook.POP, fx.now)
        look = IntroStyle.GBP; assertEquals(CombineLook.JOSTLE, fx.pick)
        fx.set(null); assertTrue("combineLook" !in mem.m && !fx.custom)
    }

    @Test fun anOlderPickIsKept() {
        val mem = Mem().apply { m["deleteLook"] = DeleteLook.OFF.ordinal }
        assertEquals(DeleteLook.OFF, FxPick(mem, "deleteLook", DeleteLook.entries) { DeleteLook.STAMP }.now)
    }
}
