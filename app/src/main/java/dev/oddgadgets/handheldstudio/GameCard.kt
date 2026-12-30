package dev.oddgadgets.handheldstudio

import java.io.IOException

/** An SD card with games and their saves on it, whether it's in the phone ([PhoneCard]) or in the cartridge in the reader ([CartCard]). */
internal interface GameCard {
    class Item(val folder: String, val name: String, val size: Long, /** How the card finds it. */ val at: Any?) {
        val path get() = if (folder.isEmpty()) name else "$folder/$name"
        val stem get() = name.substringBeforeLast('.'); val ext get() = name.substringAfterLast('.', "").lowercase()
    }
    /** Looking into a file takes no time worth counting. */
    val quick: Boolean
    /** What's on it; without [games] only where saves are, if that's quicker. */
    fun items(games: Boolean): List<Item>
    /** [i] as it is now, null when it's gone (or it's another card). */
    fun again(i: Item): Item?
    fun peek(i: Item, at: Int, n: Int): ByteArray
    fun read(i: Item, progress: (Int, Int) -> Unit = { _, _ -> }): ByteArray
    /** As long as it was; looked at afterwards. */
    fun overwrite(i: Item, new: ByteArray, progress: (Int, Int) -> Unit = { _, _ -> })
    /** A new file in [folder], looked at afterwards. */
    fun create(folder: Folder, name: String, bytes: ByteArray, progress: (Int, Int) -> Unit = { _, _ -> })
    fun rename(i: Item, name: String)
    fun delete(i: Item)
    /** The folder [beside] is in, or the top one. */
    class Folder(val beside: Item?)
}

/** The card in the flash cart in the reader. */
internal class CartCard(private val fat: FatCard) : GameCard {
    override val quick get() = false
    private fun entry(i: GameCard.Item) = i.at as FatCard.Entry
    private fun folder(path: String): FatCard.Entry? = path.split('/').filter { it.isNotEmpty() }.fold(null as FatCard.Entry?) { d, n -> fat.find(d, n)?.takeIf { it.folder } ?: throw IOException("That's another SD card.") }

    override fun items(games: Boolean): List<GameCard.Item> {
        val out = ArrayList<GameCard.Item>(); val todo = ArrayDeque<Pair<String, FatCard.Entry?>>(); todo += "" to null; var seen = 0
        // Where the carts keep saves, then anything that sounds like LSDj, then the rest: a card can have hundreds of folders, and each takes a moment.
        fun saves(p: String) = p.lowercase() in SAVES
        fun turn(p: String) = if (saves(p)) 0 else if (hint(p)) 1 else 2
        while (todo.isNotEmpty() && seen++ < MOST) { val (path, dir) = todo.removeAt(todo.indices.minBy { turn(todo[it].first) })
            for (e in fat.list(dir)) { val p = if (path.isEmpty()) e.name else "$path/${e.name}"
                if (!e.folder) out += GameCard.Item(path, e.name, e.size, e)
                else if (saves(p) || games && !e.name.startsWith(".") && !e.name.equals("System Volume Information", true) && p.count { it == '/' } < 3) todo += p to e } }
        return out
    }
    override fun again(i: GameCard.Item) = runCatching { fat.find(folder(i.folder), i.name) }.getOrElse { if (it.message == FatCard.NONE) throw it else null }
        ?.takeIf { !it.folder && it.size == i.size }?.let { GameCard.Item(i.folder, it.name, it.size, it) }
    override fun peek(i: GameCard.Item, at: Int, n: Int) = fat.peek(entry(i), at, n)
    override fun read(i: GameCard.Item, progress: (Int, Int) -> Unit) = fat.read(entry(i), progress)
    override fun overwrite(i: GameCard.Item, new: ByteArray, progress: (Int, Int) -> Unit) = fat.overwrite(entry(i), new, progress)
    override fun create(folder: GameCard.Folder, name: String, bytes: ByteArray, progress: (Int, Int) -> Unit) = fat.create(folder(folder.beside?.folder.orEmpty()), name, bytes, progress)
    override fun rename(i: GameCard.Item, name: String) = fat.rename(folder(i.folder), entry(i), name)
    override fun delete(i: GameCard.Item) = fat.delete(entry(i))

    companion object {
        private const val MOST = 40
        /** The Junior's folder, and the EverDrive's. */
        private val SAVES = setOf("saver", "edgb", "edgb/save")
        fun hint(path: String) = path.lowercase().let { p -> listOf("lsdj", "littlesound", "little sound").any { it in p } }
    }
}

/**
 * What's on a [GameCard] for Handheld Studio: LSDj, each copy with its own save, and the camera's saves. A cart finds a game's save by its name, so
 * a copy and its save always change together. Many carts give LSDj room for one song only: then each copy holds a song of its own.
 */
internal object CardGames {
    enum class Kind { /** A whole LSDj save. */ SONGS, /** Just the song being worked on. */ SONG, CAMERA, /** Not played yet. */ NONE }
    class Entry(val name: String, val kind: Kind, val save: GameCard.Item?, val game: GameCard.Item?) { val key get() = "${game?.path}|${save?.path}" }

    fun find(card: GameCard, games: Boolean, progress: (Int, Int) -> Unit = { _, _ -> }): List<Entry> {
        val all = card.items(games)
        val saves = all.filter { it.ext in listOf("sav", "srm") && (it.size == LsdjSave.SIZE.toLong() || it.size == LsdjSave.SONG.toLong()) }
        val known = saves.map { it.stem.lowercase() }.toSet()
        val roms = if (!games) emptyList() else all.filter { it.ext in listOf("gb", "gbc") && it.size in 0x40000L..0x800000L && it.size % 0x4000 == 0L && (card.quick || CartCard.hint(it.path) || it.stem.lowercase() in known) }
        var n = 0; val total = saves.size + roms.size
        // One damaged file is left out; a card that doesn't answer isn't.
        fun <T> look(what: () -> T): T? = runCatching(what).getOrElse { if (it is IOException && it.message == FatCard.DAMAGED || card.quick) null else throw it }.also { progress(++n, total) }
        fun text(i: GameCard.Item, at: Int, k: Int) = String(card.peek(i, at, k), Charsets.US_ASCII)
        val kinds = saves.associateWith { s -> look { when {
            s.size == LsdjSave.SONG.toLong() -> if (LsdjSave.SONG_MARKS.any { text(s, it, 2) == "rb" }) Kind.SONG else null
            text(s, LsdjSave.INIT, 2) == "jk" -> Kind.SONGS
            CameraSave.MAGIC_AT.any { text(s, it, 5) == "Magic" } -> Kind.CAMERA
            else -> null } } }.filterValues { it != null }
        val left = kinds.keys.toMutableList()
        val lsdjs = roms.filter { r -> look { LsdjSave.isLsdj(text(r, 0x134, 11)) } == true }.map { r ->
            val s = left.firstOrNull { it.stem.equals(r.stem, true) && kinds[it] != Kind.CAMERA }?.also { left -= it }
            Entry(r.stem, s?.let { kinds[it] } ?: Kind.NONE, s, r) }
        return (lsdjs + left.map { Entry(it.stem, kinds[it]!!, it, null) }).sortedWith(compareBy({ it.kind == Kind.CAMERA }, { natural(it.name) }))
    }
    /** "SAV10" after "SAV9". */
    private fun natural(s: String) = Regex("\\d+").replace(s.lowercase()) { it.value.padStart(8, '0') }

    /** [name] with the next number that none of [taken] has: "lsdj(SAV3)" → "lsdj(SAV4)", "lsdj" → "lsdj 2". */
    fun next(name: String, taken: Collection<String>): String {
        val m = Regex("^(.*?)(\\(SAV|\\(| )(\\d{1,3})(\\)?)$").find(name); val has = taken.map { it.lowercase() }.toSet()
        val (a, b, z) = if (m != null) Triple(m.groupValues[1] + m.groupValues[2], m.groupValues[3].toInt() + 1, m.groupValues[4]) else Triple("$name ", 2, "")
        return generateSequence(b) { it + 1 }.map { "$a$it$z" }.first { it.lowercase() !in has }
    }
    /** What a card can write. */
    fun clean(name: String) = name.filter { it >= ' ' && it !in "\"*/:<>?\\|" }.trim().trimEnd('.', ' ').take(60)

    private fun check(card: GameCard, name: String, vararg beside: GameCard.Item?) {
        if (name != clean(name) || name.isEmpty()) throw IOException("Pick another name.")
        val all = card.items(true)
        for (i in beside) if (i != null) { val new = "$name.${i.name.substringAfterLast('.')}"; if (all.any { it.folder.equals(i.folder, true) && it.name.equals(new, true) }) throw IOException("There's a $new already.") }
    }
    private fun now(card: GameCard, i: GameCard.Item?) = i?.let { card.again(it) ?: throw IOException(GONE) }
    private fun named(i: GameCard.Item, name: String) = "$name.${i.name.substringAfterLast('.')}"

    /** Another copy of [e] called [name], with its save. */
    fun duplicate(card: GameCard, e: Entry, name: String, progress: (Int, Int) -> Unit) {
        val g = now(card, e.game)!!; val s = now(card, e.save); check(card, name, g, s)
        val total = 2 * (g.size + (s?.size ?: 0)).toInt(); var done = 0
        val step = { d: Int, _: Int -> progress(done + d, total) }
        // The save first: a copy that starts without one would start empty.
        for (i in listOfNotNull(s, g)) { val n = i.size.toInt(); val b = card.read(i, step); done += n; card.create(GameCard.Folder(i), named(i, name), b, step); done += n }
    }
    fun rename(card: GameCard, e: Entry, name: String) {
        val g = now(card, e.game); val s = now(card, e.save); val same = name.equals(e.name, true); if (!same) check(card, name, g, s) else if (name != clean(name)) throw IOException("Pick another name.")
        s?.let { card.rename(it, named(it, name)) }
        try { g?.let { card.rename(it, named(it, name)) } }
        catch (x: Exception) { // Back, so the two still belong together.
            runCatching { s?.let { o -> card.again(GameCard.Item(o.folder, named(o, name), o.size, null))?.let { card.rename(it, o.name) } } }; throw x }
    }
    /** The game and its save; [keep] gets the save first. */
    fun delete(card: GameCard, e: Entry, keep: (ByteArray) -> Unit, progress: (Int, Int) -> Unit) {
        val g = now(card, e.game); val s = now(card, e.save)
        s?.let { keep(card.read(it, progress)) }
        g?.let(card::delete); s?.let(card::delete)
    }
    /** A game file as a new copy, [beside] the others. */
    fun add(card: GameCard, beside: GameCard.Item?, name: String, rom: ByteArray, progress: (Int, Int) -> Unit) {
        if (!LsdjPlayer.isLsdjRom(rom)) throw IOException("That isn't LSDj.")
        val b = now(card, beside); check(card, name, GameCard.Item(b?.folder.orEmpty(), "x.gb", 0, null))
        card.create(GameCard.Folder(b), "$name.gb", rom, progress)
    }
    /** Another LSDj under [e]'s name, so its save goes on with it. The old one ([keep] gets it) goes only when the new one is there whole. */
    fun change(card: GameCard, e: Entry, rom: ByteArray, keep: (ByteArray) -> Unit, progress: (Int, Int) -> Unit) {
        if (!LsdjPlayer.isLsdjRom(rom)) throw IOException("That isn't LSDj.")
        val g = now(card, e.game)!!; val old = card.read(g) { d, t -> progress(d, t + rom.size) }
        if (old.contentEquals(rom)) throw IOException("That's the same LSDj.")
        keep(old)
        val temp = named(g, next(e.name + " new", card.items(true).map { it.stem })); card.create(GameCard.Folder(g), temp, rom) { d, _ -> progress(old.size + d, old.size + rom.size) }
        card.delete(g); card.rename(card.again(GameCard.Item(g.folder, temp, rom.size.toLong(), null)) ?: throw IOException(GONE), g.name)
    }

    /** [song] into [e]'s save: in place of the one song there is, or added to the songs. [keep] gets the save as it was. */
    fun putSong(card: GameCard, e: Entry, song: LsdjSave.SongFile, keep: (ByteArray) -> Unit, progress: (Int, Int) -> Unit) {
        val s = now(card, e.save) ?: throw IOException(GONE); val old = card.read(s) { d, t -> progress(d, t * 2) }
        val new = if (old.size == LsdjSave.SONG) song.song.copyOf(LsdjSave.SONG)
            else (LsdjSave(old).takeIf { it.valid }?.with(song) ?: throw IOException("No room for ${song.name}.")).first.bytes
        put(card, s, old, new, keep) { d, t -> progress(t + d, t * 2) }
    }
    /** [new] as that save, if the one there is still [was] (its SHA-1); null: whatever it is. False when it's another by now. */
    fun putSave(card: GameCard, i: GameCard.Item, was: String?, new: ByteArray, keep: (ByteArray) -> Unit, progress: (Int, Int) -> Unit): Boolean {
        val s = now(card, i)!!; val old = card.read(s) { d, t -> progress(d, t * 2) }
        if (was != null && JuniorCard.sha1(old) != was) return false
        put(card, s, old, new, keep) { d, t -> progress(t + d, t * 2) }; return true
    }
    private fun put(card: GameCard, s: GameCard.Item, old: ByteArray, new: ByteArray, keep: (ByteArray) -> Unit, progress: (Int, Int) -> Unit) {
        if (new.contentEquals(old)) return
        keep(old); card.overwrite(s, new, progress)
    }
    const val GONE = "It isn't on the card anymore."
}
