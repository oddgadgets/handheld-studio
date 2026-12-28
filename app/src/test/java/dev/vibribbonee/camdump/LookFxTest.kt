package dev.vibribbonee.camdump

import androidx.compose.animation.core.VectorConverter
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
        for (seed in 0 until 60) {
            assertEquals((0 until Glitch.N).toList(), Glitch.tiles(seed, 0).toList())
            val kept = Glitch.tiles(seed, Glitch.KEPT); val wrong = kept.indices.count { kept[it] != it }
            assertTrue("$seed: $wrong wrong", wrong in 12..Glitch.N * 35 / 100)
            // It ends as the mark it keeps; not staying, it ends empty.
            assertEquals(kept.toList(), Glitch.marked(seed, 1f, true).toList()); assertTrue(Glitch.marked(seed, 1f, false).all { it == -1 })
            for (b in 0..4) { val block = Glitch.block(seed, b); assertTrue(block.all { it in -1 until Glitch.N }); assertEquals(10 * 14 - 5 * 6, block.count { it >= 0 }); assertEquals("its top left is missing", -1, block[3]) }
            assertTrue(Glitch.forGood(seed, 1f).all { it == -1 })
        }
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
        look = IntroStyle.CTR; assertNull(fx.pick); assertEquals(CombineLook.LAYERS, fx.now)
        look = IntroStyle.GBP; assertEquals(CombineLook.JOSTLE, fx.pick)
        fx.set(null); assertTrue("combineLook" !in mem.m && !fx.custom)
    }

    @Test fun anOlderPickIsKept() {
        val mem = Mem().apply { m["deleteLook"] = DeleteLook.OFF.ordinal }
        assertEquals(DeleteLook.OFF, FxPick(mem, "deleteLook", DeleteLook.entries) { DeleteLook.STAMP }.now)
    }
}
