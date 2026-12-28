package dev.oddgadgets.handheldstudio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LsdjRescueTest {
    private fun song(seed: Int, noise: Int = 9000): ByteArray { val r = java.util.Random(seed.toLong()); val s = LsdjRescue.blank(9)
        for (i in 0 until noise) { val at = r.nextInt(0x7FE0); if (listOf(0x1E78, 0x3E80).none { at in it..it + 1 }) s[at] = r.nextInt(256).toByte() }
        return s }
    private val a = song(1); private val b = song(2); private val c = song(3)
    private fun save() = listOf("ONE" to a, "TWO" to b, "THREE" to c).fold(LsdjSave.empty(song(9))) { s, (n, x) -> s.with(LsdjSave.SongFile(n, 1, x))!!.first }

    @Test fun nothingWrongFindsNothing() = assertTrue(LsdjRescue.found(save()).isEmpty())

    @Test fun aDeletedSongComesBackWhole() {
        val s = save().without(1); assertEquals(2, s.songs.size)
        val f = LsdjRescue.found(s).single(); assertTrue(f.whole); assertNull(f.slot); assertArrayEquals(b, f.song.song)
        // Deleted twice from different places: both, once each.
        assertEquals(2, LsdjRescue.found(s.without(0)).size)
        // Written over: gone, and nothing made up in its place.
        assertTrue(LsdjRescue.found(s.with(LsdjSave.SongFile("NEW", 0, song(4)))!!.first).isEmpty())
    }

    @Test fun oneBackLeavesTheOthers() {
        // The second one back first: adding it as a new song would land on the first one's blocks.
        val s = save().without(0).without(1); val f = LsdjRescue.found(s); val two = f.first { it.song.song.contentEquals(b) }
        val t = s.again(two.blocks, "TWO")!!; assertArrayEquals(b, t.file(t.songs.first { it.name == "TWO" }.slot).song)
        assertArrayEquals(a, LsdjRescue.found(t).single().song.song)
        assertEquals("only the header", s.bytes.drop(LsdjSave.FIRST), t.bytes.drop(LsdjSave.FIRST))
        assertNull("taken since", t.again(two.blocks, "TWO"))
    }

    @Test fun aDamagedBlockCostsOnlyItself() {
        val s = save(); val blocks = s.songs[1].blocks; assertTrue(blocks.size > 5)
        val broken = s.bytes.copyOf(); val hit = LsdjSave.at(blocks[blocks.size / 2])
        java.util.Random(5).let { r -> for (i in 100 until 300) broken[hit + i] = r.nextInt(256).toByte() }
        for (i in 400 until LsdjSave.BLOCK) broken[hit + i] = 0
        val t = LsdjSave(broken)
        assertEquals("the others are fine", listOf(0, 2), t.songs.map { it.slot }); assertArrayEquals(c, t.file(2).song)
        val f = LsdjRescue.found(t).single(); assertEquals(1, f.slot); assertEquals("TWO", f.song.name)
        val same = b.indices.count { b[it] == f.song.song[it] }.toFloat() / b.size
        assertTrue("${f.read} read, $same right", f.read > 0.85f && f.read < 1f && same >= f.read)
        // It packs and reads like any song.
        assertArrayEquals(f.song.song, LsdjSave.readFile(f.song.bytes()).song)
    }

    @Test fun aLostJumpIsFollowedByTheList() {
        val s = save(); val hit = s.songs[0].blocks[2]; val broken = s.bytes.copyOf()
        val end = LsdjSave.at(hit) + (LsdjSave.BLOCK - 2 downTo 0).first { broken[LsdjSave.at(hit) + it] == 0xE0.toByte() }
        broken[end + 1] = 0xC8.toByte()
        val f = LsdjRescue.found(LsdjSave(broken)).single(); assertEquals(0, f.slot); assertTrue(f.read > 0.85f)
    }

    @Test fun aSaveWithoutItsMarkOpens() {
        val s = save(); val all = s.bytes.copyOf(); all.fill(0, LsdjSave.HEADER, LsdjSave.FIRST)
        assertEquals(false, LsdjSave.looksLike(all))
        // The whole list gone: every song is found by itself, and the open one is still there.
        val t = LsdjRescue.repair(all)!!; assertTrue(t.valid); assertArrayEquals(song(9), t.working().song)
        assertTrue(LsdjRescue.found(t).isEmpty()); assertEquals(listOf("SONG 1", "SONG 2", "SONG 3"), t.songs.map { it.name })
        listOf(a, b, c).forEachIndexed { i, x -> assertArrayEquals(x, t.file(i).song) }
        // Only the mark gone: as it was.
        val m = s.bytes.copyOf(); m[LsdjSave.INIT] = 0; assertEquals(listOf("ONE", "TWO", "THREE"), LsdjRescue.repair(m)!!.songs.map { it.name })
    }

    @Test fun cutOffAndTooLongOnesOpen() {
        val s = save()
        assertEquals(3, LsdjRescue.repair(s.bytes + ByteArray(48))!!.songs.size)
        val cut = LsdjRescue.repair(s.bytes.copyOf(LsdjSave.at(s.songs[2].blocks[1])))!!
        assertEquals(listOf(0, 1), cut.songs.map { it.slot }); assertEquals(2, LsdjRescue.found(cut).single().slot)
        assertArrayEquals(song(9), LsdjRescue.repair(s.bytes.copyOf(LsdjSave.SONG))!!.working().song)
    }

    @Test fun otherFilesAreNot() {
        assertNull(LsdjRescue.repair(ByteArray(LsdjSave.SIZE))); assertNull(LsdjRescue.repair(ByteArray(LsdjSave.SIZE) { -1 }))
        val r = java.util.Random(1); repeat(5) { assertNull(LsdjRescue.repair(ByteArray(LsdjSave.SIZE).also(r::nextBytes))) }
    }
}
