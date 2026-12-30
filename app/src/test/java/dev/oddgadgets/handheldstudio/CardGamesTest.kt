package dev.oddgadgets.handheldstudio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class CardGamesTest {
    /** A card that's only a list; pulled out after [left] changes. */
    private class MapCard(val files: LinkedHashMap<String, ByteArray>, var left: Int = Int.MAX_VALUE, override val quick: Boolean = true) : GameCard {
        private fun change() { if (left-- <= 0) { left = 0; throw IOException(FatCard.NONE) } }
        private fun item(p: String) = GameCard.Item(p.substringBeforeLast('/', ""), p.substringAfterLast('/'), files.getValue(p).size.toLong(), p)
        override fun items(games: Boolean) = files.keys.map(::item)
        override fun again(i: GameCard.Item) = files[i.path]?.takeIf { it.size.toLong() == i.size }?.let { item(i.path) }
        override fun peek(i: GameCard.Item, at: Int, n: Int) = files.getValue(i.path).copyOfRange(at, at + n)
        override fun read(i: GameCard.Item, progress: (Int, Int) -> Unit) = files.getValue(i.path).copyOf()
        override fun overwrite(i: GameCard.Item, new: ByteArray, progress: (Int, Int) -> Unit) { change(); assertEquals(i.size, new.size.toLong()); files[i.path] = new }
        override fun create(folder: GameCard.Folder, name: String, bytes: ByteArray, progress: (Int, Int) -> Unit) { change(); val p = GameCard.Item(folder.beside?.folder.orEmpty(), name, 0, null).path; assertFalse(p, p in files); files[p] = bytes }
        override fun rename(i: GameCard.Item, name: String) { change(); val p = GameCard.Item(i.folder, name, 0, null).path; assertFalse(p, p in files); files[p] = files.remove(i.path)!! }
        override fun delete(i: GameCard.Item) { change(); files.remove(i.path)!! }
    }
    private fun rom(v: Int, size: Int = 0x40000) = ByteArray(size) { (it * v).toByte() }.also { "LSDj-v9.$v".toByteArray().copyInto(it, 0x134) }
    private fun song(v: Int) = LsdjSave.SongFile("S$v", 0, ByteArray(LsdjSave.SONG) { if (it % 977 == 0) v.toByte() else 0 }.also { "rb".toByteArray().copyInto(it, 0x1E78) })
    /** As an EverDrive's card: the games in one folder, their saves in another. */
    private fun files() = linkedMapOf("LSDj/lsdj.gb" to rom(2), "EDGB/SAVE/lsdj.srm" to LsdjSave.empty(song(1).song).with(song(2))!!.first.bytes, "LSDj/lsdj(SAV9).gb" to rom(2), "EDGB/SAVE/lsdj(SAV9).srm" to song(3).song,
        "LSDj/lsdj(SAV10).gb" to rom(2), "Tetris.gb" to ByteArray(0x40000), "EDGB/SAVE/Tetris.srm" to ByteArray(0x8000), "EDGB/SAVE/photo.srm" to ByteArray(0x20000).also { "Magic".toByteArray().copyInto(it, CameraSave.MAGIC_AT.first()) })
    private val none = { _: Int, _: Int -> }
    private fun MapCard.entry(name: String) = CardGames.find(this, true).first { it.name == name }

    @Test fun findsEachCopyWithItsSave() {
        assertEquals(listOf("lsdj SONGS lsdj.gb lsdj.srm", "lsdj(SAV9) SONG lsdj(SAV9).gb lsdj(SAV9).srm", "lsdj(SAV10) NONE lsdj(SAV10).gb null", "photo CAMERA null photo.srm"),
            CardGames.find(MapCard(files()), true).map { "${it.name} ${it.kind} ${it.game?.name} ${it.save?.name}" })
        assertEquals(listOf("lsdj", "lsdj(SAV9)", "photo"), CardGames.find(MapCard(files()), false).map { it.name })
    }

    @Test fun thinksOfTheNextName() {
        assertEquals("lsdj(SAV11)", CardGames.next("lsdj(SAV9)", listOf("lsdj(SAV9)", "LSDJ(sav10)"))); assertEquals("lsdj 2", CardGames.next("lsdj", listOf("lsdj"))); assertEquals("lsdj 4", CardGames.next("lsdj 2", listOf("lsdj 3")))
        assertEquals("a (2)", CardGames.next("a (1)", emptyList())); assertEquals("lsdj9_2_L 2", CardGames.next("lsdj9_2_L", emptyList()))
        assertEquals("AC DC live", CardGames.clean(" AC/ DC: live?. ".replace("/", "/"))); assertEquals("", CardGames.clean("..."))
    }

    @Test fun aCopyAndItsSaveChangeTogether() {
        val c = MapCard(files()); CardGames.duplicate(c, c.entry("lsdj(SAV9)"), "lsdj(SAV11)", none)
        assertArrayEquals(song(3).song, c.files["EDGB/SAVE/lsdj(SAV11).srm"]); assertArrayEquals(rom(2), c.files["LSDj/lsdj(SAV11).gb"])
        CardGames.duplicate(c, c.entry("lsdj(SAV10)"), "Empty one", none); assertTrue("LSDj/Empty one.gb" in c.files && "EDGB/SAVE/Empty one.srm" !in c.files)
        CardGames.rename(c, c.entry("lsdj"), "LSDJ"); assertTrue("LSDj/LSDJ.gb" in c.files && "EDGB/SAVE/LSDJ.srm" in c.files)
        var kept: ByteArray? = null; CardGames.delete(c, c.entry("LSDJ"), { kept = it }, none); assertEquals(LsdjSave.SIZE, kept!!.size); assertTrue(c.files.keys.none { "LSDJ" in it })
        CardGames.add(c, c.entry("lsdj(SAV10)").game, "lsdj9_4", rom(4), none); assertArrayEquals(rom(4), c.files["LSDj/lsdj9_4.gb"])
        // A newer LSDj under the same name, also a longer one: the save goes on with it, the old game is kept.
        CardGames.change(c, c.entry("lsdj(SAV9)"), rom(4, 0x80000), { kept = it }, none); assertArrayEquals(rom(2), kept); assertArrayEquals(rom(4, 0x80000), c.files["LSDj/lsdj(SAV9).gb"]); assertArrayEquals(song(3).song, c.files["EDGB/SAVE/lsdj(SAV9).srm"])
        assertTrue(c.files.keys.none { " new" in it }); assertEquals("Tetris stays", 0x40000, c.files["Tetris.gb"]!!.size)
    }

    @Test fun namesThatAreTakenOrCantBeWritten() {
        val c = MapCard(files()); val before = HashMap(c.files); fun no(said: String, what: () -> Unit) { assertEquals(said, assertThrows(IOException::class.java) { what() }.message); assertEquals(before, c.files) }
        no("There's a lsdj(SAV9).gb already.") { CardGames.duplicate(c, c.entry("lsdj"), "lsdj(SAV9)", none) }; no("There's a LSDJ(sav9).gb already.") { CardGames.rename(c, c.entry("lsdj"), "LSDJ(sav9)") }
        // Only a save has that name: a new game would start with another's songs.
        no("There's a photo.srm already.") { CardGames.rename(c, c.entry("lsdj"), "photo") }
        no("Pick another name.") { CardGames.rename(c, c.entry("lsdj"), "") }; no("Pick another name.") { CardGames.duplicate(c, c.entry("lsdj"), "a/b", none) }
        no("That isn't LSDj.") { CardGames.add(c, null, "x", ByteArray(0x40000), none) }; no("That's the same LSDj.") { CardGames.change(c, c.entry("lsdj"), rom(2), {}, none) }
        val gone = c.entry("lsdj"); c.files.remove("EDGB/SAVE/lsdj.srm"); before.remove("EDGB/SAVE/lsdj.srm"); no(CardGames.GONE) { CardGames.rename(c, gone, "new") }; no(CardGames.GONE) { CardGames.delete(c, gone, {}, none) }
    }

    /** Pulled out after any number of steps: every game and song is still there, somewhere, or kept on the phone. */
    @Test fun aCardPulledOutLosesNothing() {
        val jobs = listOf<Pair<String, (MapCard, (ByteArray) -> Unit) -> Unit>>("duplicate" to { c, _ -> CardGames.duplicate(c, c.entry("lsdj(SAV9)"), "new", none) }, "rename" to { c, _ -> CardGames.rename(c, c.entry("lsdj(SAV9)"), "new") },
            "delete" to { c, k -> CardGames.delete(c, c.entry("lsdj(SAV9)"), k, none) }, "change" to { c, k -> CardGames.change(c, c.entry("lsdj(SAV9)"), rom(5), k, none) }, "song" to { c, k -> CardGames.putSong(c, c.entry("lsdj(SAV9)"), song(7), k, none) })
        for ((what, job) in jobs) for (n in 0..4) { val c = MapCard(files(), n); val kept = ArrayList<ByteArray>(); val cut = runCatching { job(c) { kept += it } }.isFailure; val all = c.files.values + kept
            assertTrue("$what $n song", all.any { it.contentEquals(song(3).song) }); assertTrue("$what $n game", c.files.values.count { it.contentEquals(rom(2)) } >= 2)
            if (what == "rename" && !cut) assertTrue("LSDj/new.gb" in c.files && "EDGB/SAVE/new.srm" in c.files)
            files().filterKeys { "SAV9" !in it }.forEach { (k, v) -> assertArrayEquals("$what $n $k", v, c.files[k]) } }
        // Only the game wouldn't take its new name: the save goes back to its old one.
        val c = MapCard(files()); val stuck = object : GameCard by c { override fun rename(i: GameCard.Item, name: String) { if (i.ext == "gb") throw IOException("no"); c.rename(i, name) } }
        assertThrows(IOException::class.java) { CardGames.rename(stuck, c.entry("lsdj"), "new") }; assertEquals(files().keys, c.files.keys)
    }

    @Test fun aSongIntoASave() {
        val c = MapCard(files()); val kept = ArrayList<ByteArray>()
        CardGames.putSong(c, c.entry("lsdj(SAV9)"), song(8), { kept += it }, none); assertArrayEquals(song(8).song, c.files["EDGB/SAVE/lsdj(SAV9).srm"]); assertArrayEquals(song(3).song, kept[0])
        val old = c.files.getValue("EDGB/SAVE/lsdj.srm"); CardGames.putSong(c, c.entry("lsdj"), song(9), { kept += it }, none); val s = LsdjSave(c.files.getValue("EDGB/SAVE/lsdj.srm"))
        assertEquals(listOf("S2", "S9"), s.songs.map { it.name }); assertArrayEquals(old, kept[1]); assertArrayEquals("the one being worked on stays", song(1).song, s.working().song)
        // Full: nothing is written, nothing kept.
        var full = LsdjSave(old); while (true) full = full.with(LsdjSave.SongFile("X", 0, ByteArray(LsdjSave.SONG).also(java.util.Random(full.songs.size.toLong())::nextBytes)))?.first ?: break
        c.files["EDGB/SAVE/lsdj.srm"] = full.bytes; val noise = LsdjSave.SongFile("BIG", 0, ByteArray(LsdjSave.SONG).also(java.util.Random(99)::nextBytes)); kept.clear()
        assertEquals("No room for BIG.", assertThrows(IOException::class.java) { CardGames.putSong(c, c.entry("lsdj"), noise, { kept += it }, none) }.message); assertTrue(kept.isEmpty()); assertArrayEquals(full.bytes, c.files["EDGB/SAVE/lsdj.srm"])
    }

    @Test fun aSaveThatChangedMeanwhileIsAskedAbout() {
        val c = MapCard(files()); val e = c.entry("lsdj"); val first = c.files.getValue("EDGB/SAVE/lsdj.srm"); val sha = JuniorCard.sha1(first); val mine = first.copyOf().also { it[3] = 1 }; val kept = ArrayList<ByteArray>()
        val played = first.copyOf().also { it[3] = 2 }; c.files["EDGB/SAVE/lsdj.srm"] = played
        assertFalse(CardGames.putSave(c, e.save!!, sha, mine, { kept += it }, none)); assertArrayEquals(played, c.files["EDGB/SAVE/lsdj.srm"]); assertTrue(kept.isEmpty())
        assertTrue(CardGames.putSave(c, e.save!!, null, mine, { kept += it }, none)); assertArrayEquals(mine, c.files["EDGB/SAVE/lsdj.srm"]); assertArrayEquals(played, kept.single())
        // The copy on the phone couldn't be made: the card isn't touched.
        assertThrows(IOException::class.java) { CardGames.putSave(c, e.save!!, null, first, { throw IOException("full") }, none) }; assertArrayEquals(mine, c.files["EDGB/SAVE/lsdj.srm"])
    }
}
