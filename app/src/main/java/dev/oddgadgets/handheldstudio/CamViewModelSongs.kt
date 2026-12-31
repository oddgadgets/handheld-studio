package dev.oddgadgets.handheldstudio

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewModelScope
import dev.oddgadgets.handheldstudio.CamViewModel.Kept
import dev.oddgadgets.handheldstudio.CamViewModel.KeptSong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

// [CamViewModel], part of it by subject: LSDj: its songs, saves, the editor and playing them. What it remembers stays in the class.

fun CamViewModel.turnSongs(on: Boolean) { if (!on) stopSong(); songsOn = on; prefs.edit().putBoolean("songsOn", on).apply(); MenuPages.songs = songsUnlocked && on; sfx(Sfx.CLICK) }
/** The game file was opened ([by]: which one's), or a song came in: the page is there, also when it had been turned off. [go]: on to it. */
internal fun CamViewModel.unlockSongs(by: String = "LSDj", go: Boolean = true) {
    if (MenuPages.songs) return
    val new = !songsUnlocked
    songsUnlocked = true; songsOn = true; MenuPages.songs = true; prefs.edit().putBoolean("songsUnlocked", true).putBoolean("songsOn", true).apply()
    if (go) wantPage = Page.SONGS; sfx(if (new) Sfx.HEAVENLY else Sfx.SAVED); message = if (new) "$by unlocked Songs." else "Songs is back on."
}
/** Everything Songs keeps on the phone goes: kept songs, the game file. The page hides until the game file is opened again. The SD card stays picked: it's shared. */
fun CamViewModel.wipeSongs() = viewModelScope.launch {
    stopSong(); lsdj = null; songsUri = null
    cardSaves = emptyList(); cardRoms = emptyList(); romHeld = null; lsdjRomName = null; kitsState = ""; keptSongs = emptyList(); paintSound = null
    changeLists { emptyList() }
    withContext(Dispatchers.IO) { keptDir.deleteRecursively(); lsdjRomFile.delete(); paintSoundFile.delete(); ctx.filesDir.listFiles { f -> f.name.startsWith("lsdj-new-") }?.forEach { it.delete() } }
    songsUnlocked = false; MenuPages.songs = false; prefs.edit().remove("songsUnlocked").remove("lsdjTree").apply()
    sfx(Sfx.DELETED); message = "Songs' data is deleted."
}
internal fun CamViewModel.showSongs(s: LsdjSave, uri: Uri?, go: Boolean) {
    lsdj = s; songsUri = uri
    if (!MenuPages.songs) message = if (songsUnlocked) "That's LSDj. Songs is off in Settings → Songs." else "That's LSDj. Open its game file (.gb) here to see its songs."
    else if (go) wantPage = Page.SONGS
}

fun CamViewModel.readSongs(auto: Boolean = false) = runOp("Reading songs…", quiet = auto, onFile = false) { cam ->
    if (Carillon.isEditor(cam.game().first.title)) {
        val (name, d) = (cam as CameraCart).readGameSave(CameraCart.Progress { d, t -> progress = d.toFloat() / t })
        val song = Carillon.read(d, Carillon.NAME) ?: throw java.io.IOException("No songs on \"$name\" yet. Save one on the Game Boy first.")
        withContext(Dispatchers.Main) { bringSongs(listOf(song)) }; return@runOp
    }
    val title = cam.checkLsdj()
    val data = cam.readSave(CameraCart.Progress { d, t -> progress = d.toFloat() / t })
    val s = LsdjSave(data)
    val copy = if (s.valid) null else LsdjRescue.repair(data) ?: throw java.io.IOException("No songs on \"$title\" yet. Save one on the Game Boy first.")
    withContext(Dispatchers.Main) { if (copy != null) showRepaired(copy) else { showSongs(s, null, go = !auto || CartService.onScreen); sfx(Sfx.SAVED) } }
}

/** An LSDj backup (.sav): shown on the Songs page; changes are written back to it. */
fun CamViewModel.openSongsFile(uri: Uri, data: ByteArray) {
    val s = LsdjSave(data)
    if (!s.valid) { LsdjRescue.repair(data)?.let { showRepaired(it) } ?: run { sfx(Sfx.ERROR); message = "That isn't an LSDj save." }; return }
    showSongs(s, uri, go = true); sfx(Sfx.OPEN)
}

/** A damaged save put right ([LsdjRescue.repair]): shown from a copy of its own, so the damaged one stays as it is. */
internal fun CamViewModel.showRepaired(s: LsdjSave) = viewModelScope.launch {
    val f = java.io.File(ctx.cacheDir, "lsdj-repaired.sav")
    try { withContext(Dispatchers.IO) { f.writeSafely(s.bytes) } } catch (e: Exception) { sfx(Sfx.ERROR); message = "Couldn't open it."; return@launch }
    showSongs(s, Uri.fromFile(f), go = true); sfx(Sfx.WARNING)
    if (MenuPages.songs) message = "That save is damaged. This is a repaired copy: back it up to keep it."
}
internal val CamViewModel.songsRepaired get() = songsUri?.path?.endsWith("/lsdj-repaired.sav") == true

/** Makes the change on the cartridge (only the blocks and header it touches, checked first) or the open backup. */
internal fun CamViewModel.changeSongs(label: String, done: () -> String?, make: (LsdjSave) -> Pair<LsdjSave, List<IntRange>>) {
    val old = lsdj ?: return
    val (new, ranges) = try { make(old) } catch (e: Exception) { sfx(Sfx.ERROR); message = why(e); return }
    val uri = songsUri
    if (uri != null) { viewModelScope.launch {
        try {
            withContext(Dispatchers.IO) { writeSave(uri, new.bytes) }
            lsdj = new; sfx(Sfx.SAVED); message = done()
        } catch (e: Exception) { sfx(Sfx.ERROR); message = why(e) }
    }; return }
    runOp(label, onFile = false) { cam ->
        cam.checkLsdj()
        // A song saved on the Game Boy since the read changes the header: then nothing is written.
        if (!cam.readRange(LsdjSave.HEADER, LsdjSave.BLOCK).contentEquals(old.bytes.copyOfRange(LsdjSave.HEADER, LsdjSave.FIRST)))
            throw java.io.IOException("The songs on the cartridge changed. Read them again.")
        ranges.forEach { r -> cam.writeRange(r.first, new.bytes.copyOfRange(r.first, r.last + 1)) }
        withContext(Dispatchers.Main) { lsdj = new; sfx(Sfx.SAVED); message = done() }
    }
}

/** Song files, and every song of an LSDj save: into free slots of the open save (LSDj's, those that aren't there yet), or with none open or without [save], kept in Handheld Studio. */
fun CamViewModel.addSongs(uris: List<Uri>, save: Boolean = true) = viewModelScope.launch {
    val files = try { withContext(Dispatchers.IO) { uris.flatMap { u -> val b = bytes(u); songsIn(u, b) ?: if (LsdjSave.looksLike(b)) LsdjSave(b).let { o -> if (save) missing(o) else o.songs.map { o.file(it.slot) } } else listOf(LsdjSave.readFile(b)) } } }
        catch (e: Exception) { sfx(Sfx.ERROR); message = "No song in that file."; return@launch }
    // LSDj's go into the open save, the others are kept in Handheld Studio.
    val (mine, others) = files.partition { save && lsdj != null && it is LsdjSave.SongFile }
    if (files.isEmpty()) { sfx(Sfx.CLICK); message = "No new songs in there." }
    if (others.isNotEmpty()) keepSongs(others)
    if (mine.isNotEmpty()) addSongFiles(mine.map { it as LsdjSave.SongFile })
}
/** The songs in a file that says it's one, or in a zip; null when it's neither. */
internal suspend fun CamViewModel.songsIn(uri: Uri, data: ByteArray): List<Tune>? = TuneFiles.read(data, stem(uri, "Song"))?.let(::listOf) ?: TuneFiles.zipped(data).ifEmpty { null }
/** Songs opened as a file: kept, and shown on the Songs page. */
internal fun CamViewModel.bringSongs(files: List<Tune>) = viewModelScope.launch { val new = !MenuPages.songs; keepSongs(files).join(); if (new) unlockSongs(files[0].program) else wantPage = Page.SONGS }
/** [other]'s songs that aren't in the open save. */
private fun CamViewModel.missing(other: LsdjSave): List<LsdjSave.SongFile> {
    val here = lsdj?.let { s -> s.songs.map { s.file(it.slot).song } }.orEmpty()
    return other.songs.map { other.file(it.slot) }.filter { f -> here.none { it.contentEquals(f.song) } }
}
/** [files] into free slots, as many as fit. */
internal fun CamViewModel.addSongFiles(files: List<LsdjSave.SongFile>) {
    var no = 0
    changeSongs("Adding songs…", { val n = files.size - no
        (if (n == 1 && no == 0) "Added ${files[0].name}." else "Added $n ${if (n == 1) "song" else "songs"}.") + if (no > 0) " No room for $no more." else "" }) { s ->
        var cur = s; val ranges = LinkedHashSet<IntRange>(); no = 0
        files.forEach { f -> val r = cur.with(f); if (r == null) no++ else { cur = r.first; ranges += r.second } }
        if (no == files.size) throw java.io.IOException("No room for ${if (files.size == 1) files[0].name else "these songs"}.")
        cur to (ranges.filter { it.first != LsdjSave.HEADER } + listOf(HEAD))
    }
}
/** The save's list of songs: what a change to only their names, order or places writes. */
private val HEAD = LsdjSave.HEADER until LsdjSave.FIRST

fun CamViewModel.renameSong(slot: Int, name: String) = changeSongs("Renaming…", { "Renamed to $name." }) { it.named(slot, name) to listOf(HEAD) }
fun CamViewModel.moveSong(slot: Int, by: Int) = changeSongs("Moving…", { null }) { (it.moved(slot, by) ?: it) to listOf(HEAD) }
fun CamViewModel.renameKept(k: KeptSong, name: String) = viewModelScope.launch {
    try { val to = withContext(Dispatchers.IO) { val f = k.song.named(name); keptFile(f).also { it.writeSafely(f.bytes()); k.file.delete() } }; changeLists { l -> l.map { it.after(k.file.name, to.name) } } }
    catch (e: Exception) { sfx(Sfx.ERROR); message = why(e); return@launch }
    loadKept(); sfx(Sfx.SAVED)
}
/** A free file name for [f] among the kept songs. */
private fun CamViewModel.keptFile(f: Tune): java.io.File {
    val ending = f.fileName.substringAfterLast('.'); val stem = f.fileName.removeSuffix(".$ending").replace(Regex("[^A-Za-z0-9 _-]"), "_")
    var out = java.io.File(keptDir, "$stem.$ending"); var n = 2
    while (out.exists()) out = java.io.File(keptDir, "$stem ${n++}.$ending")
    return out
}

/** A deleted song listed again, or what's left of a damaged one added. */
internal fun CamViewModel.putBackSong(f: LsdjRescue.Found) = if (!f.whole) addSongFiles(listOf(f.song)) else
    changeSongs("Putting it back…", { "Put back ${f.song.name}." }) { s -> (s.again(f.blocks, f.song.name) ?: throw java.io.IOException("No room for ${f.song.name}.")) to listOf(HEAD) }

fun CamViewModel.deleteSong(slot: Int) { val n = lsdj?.name(slot) ?: return
    changeSongs("Deleting $n…", { "Deleted $n." }) { it.without(slot) to listOf(HEAD) } }

fun CamViewModel.saveSong(f: Tune) = saveFile("Saved ${f.title} to Download/Handheld Studio/${f.program}.") { Storage.saveDownload(ctx, f.bytes(), f.fileName, f.program) }

fun CamViewModel.saveAllSongs() { val s = lsdj ?: return
    saveFile("Saved ${s.songs.size} songs to Download/Handheld Studio/LSDj.") { s.songs.forEach { Storage.saveDownload(ctx, s.file(it.slot).bytes(), s.file(it.slot).fileName, "LSDj") } } }

suspend fun CamViewModel.songUri(f: Tune): Uri? = forShare { Storage.uriOf(ctx, Storage.shareBytes(ctx, f.fileName, f.bytes())) }

fun CamViewModel.backUpSongs() { val s = lsdj ?: return
    saveFile("Backup saved to Download/Handheld Studio/LSDj.") { Storage.saveDownload(ctx, s.bytes, "LSDj-${Storage.stamp()}.sav", "LSDj") } }

/** [f] in an LSDj save of its own: what LSDj opens with, and in its list. */
fun CamViewModel.newSave(f: LsdjSave.SongFile) = saveFile("Saved ${f.name}.sav to Download/Handheld Studio/LSDj.") { val s = LsdjSave.empty(f.song); Storage.saveDownload(ctx, (s.with(f)?.first ?: s).bytes, "${f.name}.sav", "LSDj") }

suspend fun CamViewModel.keptCount() = withContext(Dispatchers.IO) { keptDir.listFiles { f -> f.extension in TuneFiles.ENDINGS }.orEmpty().size }
fun CamViewModel.loadKept() = viewModelScope.launch { loadLists()
    keptSongs = withContext(Dispatchers.IO) {
        keptDir.listFiles { f -> f.extension in TuneFiles.ENDINGS }.orEmpty().sortedBy { it.name.lowercase() }
            .mapNotNull { f -> runCatching { KeptSong(f, TuneFiles.kept(f.readBytes(), f.extension, f.nameWithoutExtension)!!) }.getOrNull() }
    }
}

/** Into the kept songs; the same song twice is kept once. */
fun CamViewModel.keepSongs(files: List<Tune>) = viewModelScope.launch {
    if (files.isEmpty()) return@launch
    val added = try { putSongs(files) } catch (e: Exception) { sfx(Sfx.ERROR); message = why(e); return@launch }
    sfx(if (added > 0) Sfx.SAVED else Sfx.CLICK)
    message = when { added == 0 -> "Already kept."; files.size == 1 -> "Kept ${files[0].title}."; else -> "Kept $added songs." }
}
/** The same, without a word; how many were new. */
internal suspend fun CamViewModel.putSongs(files: List<Tune>): Int {
    val added = withContext(Dispatchers.IO) {
        val have = keptDir.listFiles().orEmpty().map { it to it.readBytes() }.toMutableList()
        files.count { f ->
            val b = f.bytes(); val old = have.firstOrNull { f.same(it.second) }
            if (old == null) { val to = keptFile(f); to.writeSafely(b); have += to to b; true }
            else {
                // Kept before without its songs' names: those come with it now, under the name it has here.
                val mine = (f as? GbsSong)?.takeIf { it.listed }?.let { GbsSong.read(old.second, old.first.nameWithoutExtension) }?.takeIf { !it.listed }?.with(f as GbsSong)
                mine?.let { old.first.writeSafely(it.bytes()) }; mine != null
            }
        }
    }
    loadKept().join(); return added
}

fun CamViewModel.forgetKept(k: KeptSong) = viewModelScope.launch {
    withContext(Dispatchers.IO) { k.file.delete() }; changeLists { l -> l.map { it.after(k.file.name, null) } }; loadKept(); sfx(Sfx.DELETED)
}

/** Opens LSDj on [song] alone, else on the open save; [new] (or no save open): on an empty song, which goes to the kept ones. */
internal fun CamViewModel.openLsdj(song: LsdjSave.SongFile? = null, new: Boolean = lsdj == null, /** The card it came from. */ home: CardHome? = null) = viewModelScope.launch {
    if (lsdjMachine != null) return@launch
    val rom = lsdjRom() ?: run { message = "Pick your LSDj game file first."; lsdjRomWanted = true; return@launch }
    stopSong(); lsdjTouched(); lsdjPast.clear()
    val start = song?.let { LsdjSave.empty(it.song).bytes } ?: lsdj?.takeIf { !new }?.bytes?.let { b ->
        // No song being worked on: an empty one, or LSDj would first test the whole cartridge.
        if (LsdjSave.songLooksRight(b.copyOf(LsdjSave.SONG))) b.copyOf() else freshLsdj(rom).copyOf(LsdjSave.SONG) + b.copyOfRange(LsdjSave.SONG, b.size)
    } ?: withKept(freshLsdj(rom))
    if (lsdjMachine != null) return@launch
    machineStart = start; songHome = home; machineSong = song ?: if (new) LsdjSave.SongFile("NEW", 0, ByteArray(0)) else null
    machineRom = rom; lsdjMachine = machine(rom, start, lsdjColor)
    sfx(Sfx.OPEN)
}
/** For a new song: LSDj's own file list gets the kept songs, as many as fit, so they can be loaded there. */
internal suspend fun CamViewModel.withKept(fresh: ByteArray): ByteArray {
    loadKept().join()
    var cur = LsdjSave(fresh); if (!cur.valid) return fresh
    for (k in keptSongs.mapNotNull { it.song as? LsdjSave.SongFile }) cur = cur.with(k)?.first ?: break
    return cur.bytes
}
internal fun CamViewModel.machine(rom: ByteArray, save: ByteArray, color: Boolean) = LsdjMachine(rom, save, color, { songHum }, lsdjPast, { taking != null && lsdjApart }) { pcm, parts -> recordChunk(pcm, parts); lsdjTouched() }.also { m -> lsdjMachine?.let { m.mute.set(it.mute.muted); m.link.follow(it.link) } }

fun CamViewModel.pickLsdjLcd(l: LcdSpec) { sfx(Sfx.CLICK); lsdjLcdPick = l; prefs.edit().putString("lsdjLcd", l.encode()).apply() }
fun CamViewModel.showLsdjShortcuts(on: Boolean) { lsdjShortcuts = on; prefs.edit().putBoolean("lsdjShortcuts", on).apply() }
fun CamViewModel.pickLsdjBorder(id: Long) { sfx(Sfx.CLICK); lsdjBorderPick = id; prefs.edit().putLong("lsdjBorder", id).apply() }
/** Starts LSDj again as the other console, on the same song (it works in the save itself). */
fun CamViewModel.toggleLsdjColor() {
    val on = !lsdjColor; lsdjColorPick = on; prefs.edit().putBoolean("lsdjColor", on).apply(); sfx(Sfx.CLICK)
    val m = lsdjMachine ?: return; val rom = machineRom ?: return
    m.stop(); lsdjMachine = machine(rom, m.save(), on)
}

/** The song as it was at [to]; how it is now can be gone back to as well. LSDj starts again with it, its file list as it is. */
fun CamViewModel.lsdjBack(to: LsdjPast.Moment) {
    val m = lsdjMachine ?: return; val rom = machineRom ?: return; sfx(Sfx.CLICK)
    m.stop(); val now = m.save(); lsdjPast.see(now, android.os.SystemClock.elapsedRealtime())
    lsdjMachine = machine(rom, to.song + now.copyOfRange(LsdjSave.SONG, now.size), m.color)
}

/** A new save as this LSDj makes it (it tests the cartridge first, so it's made once and kept). */
internal suspend fun CamViewModel.freshLsdj(rom: ByteArray): ByteArray {
    val f = java.io.File(ctx.filesDir, "lsdj-new-${romTitle(rom).filter { it.isLetterOrDigit() }}.sav")
    withContext(Dispatchers.IO) { f.takeIf { it.length() == LsdjSave.SIZE.toLong() }?.readBytes() }?.let { return it }
    message = "Setting up LSDj…"
    val b = withContext(Dispatchers.Default) { lsdjPlayer(rom).fresh { !isActive } } ?: return LsdjSave.empty().bytes
    withContext(Dispatchers.IO) { f.writeSafely(b) }
    message = null
    return b
}
internal fun CamViewModel.lsdjPlayer(rom: ByteArray) = LsdjPlayer(rom.size / 0x4000, SgbBorder.Header(rom).type) { n -> rom.copyOfRange(n * 0x4000, n * 0x4000 + 0x4000) }

fun CamViewModel.parkLsdj() { if (lsdjChanged()) lsdjMachine?.save()?.let { b -> runCatching { parked.writeSafely(b) } } }
/** Whether LSDj changed anything since it opened (it's stopped first). */
fun CamViewModel.lsdjChanged(): Boolean { val m = lsdjMachine ?: return false; m.stop(); return !m.save().contentEquals(machineStart) }

/** Closes LSDj; with [keep], a song opened alone goes to the kept songs, the open save is written back. */
fun CamViewModel.closeLsdj(keep: Boolean) {
    val m = lsdjMachine ?: return
    m.stop(); val now = m.save(); val start = machineStart; val song = machineSong
    lsdjMachine = null; machineSong = null; machineStart = null; machineRom = null
    viewModelScope.launch(Dispatchers.IO) { parked.delete() }
    if (recording) toggleRecord()
    sfx(Sfx.CLOSE)
    if (!keep || start == null || now.contentEquals(start)) return
    val edited = LsdjSave(now)
    if (song != null) {
        val w = edited.working()
        // Opened with no save: the songs saved in LSDj's file list come back out too (the same ones again are kept once).
        val saved = if (song.song.isEmpty()) edited.songs.map { edited.file(it.slot) } else emptyList()
        val f = LsdjSave.SongFile(edited.workingName ?: song.name, w.version, w.song); keepSongs(saved + f)
        songHome?.let { songBack = f to it }
    } else if (songsUri == null && !readerPresent) viewModelScope.launch {
        // No cartridge to write to: the work isn't lost.
        try { withContext(Dispatchers.IO) { Storage.saveDownload(ctx, now, "LSDj-${Storage.stamp()}.sav", "LSDj") }; sfx(Sfx.WARNING); message = "No cartridge in. Saved a backup to Download/Handheld Studio/LSDj." }
        catch (e: Exception) { sfx(Sfx.ERROR); message = why(e) }
    } else changeSongs("Writing songs…", { if (songsUri != null) "Put on the backup." else "Put on the cartridge." }) { old ->
        // Only the parts that changed (512 bytes at a time).
        val ranges = (0 until LsdjSave.SIZE step 0x200).filter { o -> (o until o + 0x200).any { now[it] != old.bytes[it] } }.map { it until it + 0x200 }
        edited to ranges
    }
}

/** A card photo that's in 3D photos already: a copy has the same size to the byte. */
fun CamViewModel.stereoKept(f: StereoFile): Boolean = f.size > 0 && ownStereoFiles.any { it.size == f.size } ||
    stereoPrints[f.uri.toString()]?.let { p -> ownStereoFiles.any { o -> stereoPrints[o.uri.toString()]?.let { Stereo.samePicture(it, p) } == true } } == true
internal suspend fun CamViewModel.fingerprints(files: List<StereoFile>) {
    val todo = files.filter { !printOf.containsKey("${it.uri}|${it.size}") }
    if (todo.isNotEmpty()) withContext(Dispatchers.IO) { for (f in todo) runCatching {
        // The left eye (an MPO decodes as its first picture), small.
        val d = stereoData(f, hold = false, swap = false)!!
        val e = if (f.video) Stereo.eyes(d)?.first ?: d else d
        val b = android.graphics.BitmapFactory.decodeByteArray(e, 0, e.size, android.graphics.BitmapFactory.Options().apply { inSampleSize = if (f.video) 2 else 8 })!!
        val g = android.graphics.Bitmap.createScaledBitmap(b, 9, 8, true)
        printOf["${f.uri}|${f.size}"] = Stereo.fingerprint(luma(g))
    } }
    stereoPrints = files.mapNotNull { f -> printOf["${f.uri}|${f.size}"]?.let { f.uri.toString() to it } }.toMap()
}
fun CamViewModel.turnStereo(on: Boolean) { stereoOn = on; prefs.edit().putBoolean("stereoOn", on).apply(); MenuPages.stereo = stereoFound && on; if (!on) { camera3d = false; stereoOpen = null }; sfx(Sfx.CLICK) }
/** A DS photo was opened or taken: its page is there, also when it had been turned off. */
internal fun CamViewModel.findStereo() { if (MenuPages.stereo) return; stereoFound = true; stereoOn = true; MenuPages.stereo = true; prefs.edit().putBoolean("stereoOpen", true).putBoolean("stereoOn", true).apply() }
/** How many 3D photos were taken with Handheld Studio (Download/Handheld Studio/3D) and how many were opened and copied in. */
suspend fun CamViewModel.stereoCounts(): Pair<Int, Int> = withContext(Dispatchers.IO) { Storage.taken3d(ctx).size to stereoDir.listFiles().orEmpty().count { it.isFile && stereoName(it.name) } }
/** Handheld Studio's copies of opened 3D photos go, and the SD card's permission; with [taken] also the 3D photos it took. The card itself is left alone. */
fun CamViewModel.wipeStereo(taken: Boolean) = viewModelScope.launch {
    stereoTree?.let { t -> runCatching { ctx.contentResolver.releasePersistableUriPermission(t, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION) } }
    stereoTree = null; stereoOpen = null; wifiForget()
    val left = withContext(Dispatchers.IO) { stereoDir.listFiles().orEmpty().forEach { if (stereoName(it.name)) it.delete() }; cardDir.deleteRecursively()
        if (taken) Storage.taken3d(ctx).count { runCatching { ctx.contentResolver.delete(it.uri, null, null) }.getOrDefault(0) == 0 } else Storage.taken3d(ctx).size }
    // The flat ones are Photos', and stay.
    loadOwnStereo(); cardStereo = emptyList(); sdOpen = false; prefs.edit().remove("stereoTree").apply()
    // Photos left to show keep the page.
    if (left == 0) { stereoFound = false; MenuPages.stereo = false; prefs.edit().remove("stereoOpen").apply() } else scanStereo()
    if (taken && left > 0) { sfx(Sfx.ERROR); message = "Couldn't delete $left. They're in Download/Handheld Studio/3D." } else { sfx(Sfx.DELETED); message = "3D photos' data is deleted." }
}
/**
 * A DS photo opened somewhere else (Add a picture…, Open a backup…): the 3D photos page opens up, it's how it's
 * found. A 3D one (.MPO) goes there (and with it the 3DS theme unlocks); a DSi or 3DS camera's flat one
 * (HNI_0001.JPG) is kept in Photos when [flat], else it goes on as a picture. True when it was taken.
 */
/** A picked or shared file's own name (the one place it's asked for). */
internal suspend fun CamViewModel.fileName(uri: Uri): String? = withContext(Dispatchers.IO) {
    runCatching { ctx.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null } }.getOrNull()
} ?: uri.lastPathSegment?.substringAfterLast('/')
internal suspend fun CamViewModel.dsPhoto(uri: Uri, flat: Boolean = false): Boolean {
    val name = fileName(uri) ?: return false
    if (stereoName(name)) { openStereoFiles(listOf(uri)); return true }
    if (!Regex("^HNI_\\d{4}\\.JPG$", RegexOption.IGNORE_CASE).matches(name)) return false
    if (flat) { openStereoFiles(listOf(uri)); return true }
    return false
}
internal fun CamViewModel.showStereo(go: Boolean = true) { findStereo(); if (go) wantPage = Page.STEREO }
/** The picked SD card, opened on the Cartridge page: what's on it for Handheld Studio (3D photos, games, LSDj). */
fun CamViewModel.openCard() { sdOpen = true; wantPage = Page.ALBUM; scanStereo(); scanCard() }
fun CamViewModel.cardChanged(mounted: Boolean) { cardWatch?.cancel(); cardWatch = cardEvent(mounted) }
/** The phone can say a card is in more than once: only the last word counts ([cardWatch]). */
internal fun CamViewModel.cardEvent(mounted: Boolean) = viewModelScope.launch {
    val tree = stereoTree ?: return@launch
    if (!mounted) { if (sdOpen) scanStereo(); return@launch }
    if (!autoRead) return@launch
    // The phone lists a card a while after it says it's in (a big card is checked first), and a reader on a hub
    // wakes the USB side at the same moment: try for a while, once it lists and nothing else is busy (owner's phone).
    var there = false; var waited = 0
    while (waited < 20_000) {
        kotlinx.coroutines.delay(1000); waited += 1000
        there = withContext(Dispatchers.IO) { runCatching {
            ctx.contentResolver.query(android.provider.DocumentsContract.buildChildDocumentsUriUsingTree(tree, android.provider.DocumentsContract.getTreeDocumentId(tree)),
                arrayOf(android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID), null, null, null)?.use { true } }.getOrNull() == true }
        if (there && busy == null) break
    }
    android.util.Log.i("Handheld Studio", "SD card in: listed=$there busy=${busy != null} after ${waited} ms")
    if (!there || busy != null) return@launch
    cardStereo = emptyList(); openCard()
}
/** The card's LSDj: the Songs page, unlocked by the LSDj game file on the card if it isn't yet. */
fun CamViewModel.cardLsdj() = viewModelScope.launch {
    if (MenuPages.songs) { wantPage = Page.SONGS; return@launch }
    val rom = withContext(Dispatchers.IO) { cardRoms.mapNotNull { u -> runCatching { bytes(u) }.getOrNull()?.takeIf(LsdjPlayer::isLsdjRom) }.firstOrNull() }
    if (rom != null) keepLsdjRom(rom) else { sfx(Sfx.WARNING); message = "Open your LSDj game file to see its songs." }
}
fun CamViewModel.useStereoTree(tree: Uri, open: Boolean = true) {
    // Write too, so photos can be deleted from the card.
    runCatching { ctx.contentResolver.takePersistableUriPermission(tree, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
        .onFailure { runCatching { ctx.contentResolver.takePersistableUriPermission(tree, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) } }
    if (tree != stereoTree) runCatching { cardDir.deleteRecursively() }
    stereoTree = tree; prefs.edit().putString("stereoTree", tree.toString()).apply()
    // Opened like a cartridge: on the Cartridge page.
    if (open) { sdOpen = true; wantPage = Page.ALBUM; scanStereo(said = true); scanCard() } else scanStereo()
}
/**
 * The 3DS camera's shot: a burst taken while the phone slid sideways ([StereoShot]s, tracked as they came in;
 * [focal] the camera's focal length in long sides, [turn] how the frames were turned up). Made like this:
 * 1. the two frames closest to a 25th of the width apart by sliding alone, with the least up-down drift, turning
 *    and shake, become the eyes (`Stereo.choosePair`);
 * 2. any turn or roll between them (gyro) is undone on the right eye, if that lines them up better;
 * 3. what's still up or down is moved to meet the left eye point by point (`Stereo.verticalFit`), so only depth is left;
 * 4. the right eye is brightened or darkened to match, and the middle of the picture put on the screen (no
 *    sideways shift there: nearer things come out, further ones go in);
 * 5. both are cut to what they share and made an `.MPO` a 3DS can show;
 * 6. up to three frames between them go through the same, for a smoother wiggle ([stereoBetween]).
 * Then it opens as a preview ([stereoFresh]): **Keep** or **Retake**.
 */
fun CamViewModel.make3d(shots: List<StereoShot>, focal: Float = StereoTurn.FOCAL_LONG, turn: Int = 0) = viewModelScope.launch {
    if (shots.size < 2) { sfx(Sfx.ERROR); message = "Slide the phone while it shoots."; return@launch }
    busy = "Making a 3D photo…"
    var turnedBy = 0f; var flat = false; var between = emptyList<Pair<Float, ByteArray>>()
    try {
        val mpo = withContext(Dispatchers.Default) {
            fun turned(i: Int, j: Int): Float { val a = shots[i].q ?: return 0f; val b = shots[j].q ?: return 0f
                return StereoTurn.degrees(StereoTurn.between(a, b, turn)).toFloat() }
            val p = Stereo.choosePair(shots.map { it.par }, shots.map { it.parY }, shots.map { it.sharp }, Stereo.SLIDE, ::turned)
            if (p == null) {
                // It moved the picture but didn't slide: turned only. Say so rather than save a flat "3D" photo.
                flat = shots.maxOf { kotlin.math.abs(it.par) } < Stereo.SLIDE * 0.3f && (1 until shots.size).any { turned(0, it) > 3f }
                return@withContext null
            }
            val a = shots[p[0]]
            val l = PhoneFrames.bitmap(a.frame)
            val fw = l.width; val fh = l.height
            fun lumaOf(bm: android.graphics.Bitmap) = IntArray(fw * fh).also { bm.getPixels(it, 0, fw, 0, 0, fw, fh) }
                .let { px -> IntArray(px.size) { i -> val c = px[i]; ((c shr 16 and 255) * 299 + (c shr 8 and 255) * 587 + (c and 255) * 114) / 1000 } }
            val ll = lumaOf(l)
            fun misfit(bm: android.graphics.Bitmap) = Stereo.verticalFit(ll, lumaOf(bm), fw, fh)?.let { Stereo.slipMax(it, fw, fh) } ?: Double.MAX_VALUE
            /** [pic] lined up with the left eye: what to cut off each side ([mx], [my]: turned-in corners, rows moved in from outside) and how far its middle is off ([dx], [dy]). */
            class Eye(val pic: android.graphics.Bitmap, val mx: Int, val my: Int, val dx: Int, val dy: Int, val turned: Float)
            // Steps 2 to 4 for frame [b]: the right eye, and the ones in between.
            fun eye(b: StereoShot): Eye {
            var r = PhoneFrames.bitmap(b.frame); var mx = 0; var my = 0
            // 2. The turn between the two (gyro), undone on the right eye, kept only if they then line up better.
            val m = if (a.q != null && b.q != null) StereoTurn.between(a.q, b.q, turn) else null
            val deg = m?.let { StereoTurn.degrees(it).toFloat() } ?: 0f
            if (m != null && deg > 0.2f) {
                val h = StereoTurn.undo(m, focal * maxOf(fw, fh).toDouble(), fw / 2.0, fh / 2.0)
                val warped = android.graphics.Bitmap.createBitmap(fw, fh, android.graphics.Bitmap.Config.ARGB_8888)
                android.graphics.Canvas(warped).drawBitmap(r, android.graphics.Matrix().apply { setValues(FloatArray(9) { h[it].toFloat() }) },
                    android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
                if (misfit(warped) <= misfit(r) + 0.5) {
                    r = warped
                    val c = listOf(0.0 to 0.0, fw.toDouble() to 0.0, 0.0 to fh.toDouble(), fw.toDouble() to fh.toDouble()).map { (x, y) -> StereoTurn.map(h, x, y) }
                    mx = kotlin.math.ceil(maxOf(c[0][0], c[2][0], fw - c[1][0], fw - c[3][0], 0.0)).toInt().coerceAtMost(fw / 4)
                    my = kotlin.math.ceil(maxOf(c[0][1], c[1][1], fh - c[2][1], fh - c[3][1], 0.0)).toInt().coerceAtMost(fh / 4)
                }
            } else if (m == null) {
                // No gyro: a tilt between them (one side higher in one eye) is turned out of the right eye.
                val tilt = Stereo.tilt(ll, lumaOf(r), fw, fh).takeIf { kotlin.math.abs(it) in 0.3f..8f } ?: 0f
                if (tilt != 0f) {
                    val t = android.graphics.Bitmap.createBitmap(fw, fh, android.graphics.Bitmap.Config.ARGB_8888)
                    android.graphics.Canvas(t).apply { rotate(-tilt, fw / 2f, fh / 2f); drawBitmap(r, 0f, 0f, android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG)) }
                    r = t; mx = kotlin.math.ceil(kotlin.math.sin(Math.toRadians(kotlin.math.abs(tilt).toDouble())) * fw / 2).toInt() + 2; my = mx
                }
            }
            // 3. Every point moved up or down to meet its match in the left eye.
            val fit = Stereo.verticalFit(ll, lumaOf(r), fw, fh)?.takeIf { Stereo.slipMax(it, fw, fh) < fh / 6.0 }
            if (fit != null) {
                val px = IntArray(fw * fh).also { r.getPixels(it, 0, fw, 0, 0, fw, fh) }
                r = android.graphics.Bitmap.createBitmap(Stereo.rectify(px, fw, fh, fit), fw, fh, android.graphics.Bitmap.Config.ARGB_8888)
                my += kotlin.math.ceil(Stereo.slipMax(fit, fw, fh)).toInt() + 1
            }
            // 4. The same brightness and colour in both eyes (the camera's exposure can change as it slides).
            r = matchLight(l, r, mx, my)
            val lr = lumaOf(r)
            // Without a fit, cut both to the rows they share.
            val dy = if (fit != null) 0 else Stereo.align(ll, lr, fw, fh).second.coerceIn(-fh / 4, fh / 4)
            // The middle on the screen: the right eye's cut starts where the left eye's middle is in it.
            val dx = Stereo.align(ll, lr, fw, fh).first.coerceIn(-fw / 8, fw / 8)
            return Eye(r, mx, my, dx, dy, deg)
            }
            val right = eye(shots[p[1]]); turnedBy = right.turned
            val mx = right.mx; val my = right.my; val dx = right.dx; val dy = right.dy
            // 5. Both cut to what they share.
            val cols = fw - 2 * mx - kotlin.math.abs(dx); val rows = fh - 2 * my - kotlin.math.abs(dy)
            if (cols < fw / 2 || rows < fh / 2) return@withContext null
            val lx = mx + maxOf(0, -dx); val ly = my + maxOf(0, -dy)
            val lc = android.graphics.Bitmap.createBitmap(l, lx, ly, cols, rows)
            val rc = android.graphics.Bitmap.createBitmap(right.pic, lx + dx, ly + dy, cols, rows)
            // 6. The frames in between, the same cut, for a smoother wiggle; one that doesn't cover it is left out.
            val pars = shots.map { it.par }
            val mids = Stereo.between(pars, shots.map { it.parY }, shots.map { it.sharp }, p[0], p[1]).mapNotNull { i ->
                val e = eye(shots[i]); val x = lx + e.dx; val y = ly + e.dy
                if (x < e.mx || y < e.my || x + cols > fw - e.mx || y + rows > fh - e.my) null
                else (pars[i] - pars[p[0]]) / (pars[p[1]] - pars[p[0]]) to jpeg(android.graphics.Bitmap.createBitmap(e.pic, x, y, cols, rows), 90) }
            between = mids
            Stereo.mpo(jpeg(lc, 92), jpeg(rc, 92))
        }
        if (mpo == null) { sfx(Sfx.ERROR); message = if (flat) "No depth: slide the phone, don't turn it." else "Slide the phone a bit further."; return@launch }
        // A 3DS only shows files named like its own.
        val name = "HNI_%04d.MPO".format(1 + (System.currentTimeMillis() / 1000 % 9999))
        // Seen first, where it was taken: kept only with Keep ([keepFresh]).
        val f = withContext(Dispatchers.IO) { freshDir.deleteRecursively(); freshDir.mkdirs()
            java.io.File(freshDir, name).apply { writeBytes(mpo) } }
        val shot = StereoFile(name, Uri.fromFile(f), System.currentTimeMillis(), size = mpo.size.toLong())
        withContext(Dispatchers.IO) { if (between.isNotEmpty()) writeBetween(java.io.File(freshDir, betweenName(shot)), between) }
        sfx(Sfx.DETECTED)
        stereoFresh = shot; stereoOpen = shot
        if (turnedBy > 10f) message = "Keep the phone straight as it slides."
    } catch (e: Exception) { sfx(Sfx.ERROR); message = why(e) }
    finally { busy = null }
}
/** The newest LSDj there is: on the card (kept from then on) or kept from before. */
internal suspend fun CamViewModel.lsdjRom(): ByteArray? = romHeld?.takeIf { it.first == cardRoms }?.second ?: withContext(Dispatchers.IO) {
    val on = cardRoms
    fun version(b: ByteArray) = String(b, 0x134, 11, Charsets.US_ASCII)
    val kept = lsdjRomFile.takeIf { it.exists() }?.readBytes()?.takeIf(LsdjPlayer::isLsdjRom)
    val card = cardRoms.mapNotNull { u -> runCatching { bytes(u) }.getOrNull()?.takeIf(LsdjPlayer::isLsdjRom) }.maxByOrNull(::version)
    // One with kits made here stays, whatever is on the card.
    if (card != null && (kept == null || kitsState.isEmpty() && version(card) > version(kept))) { lsdjRomFile.writeSafely(card); card } else kept
}?.also { romHeld = cardRoms to it }
/** The user picked the game file a song asked for: kept, then the song they wanted plays. */
fun CamViewModel.useLsdjRom(uri: Uri) = viewModelScope.launch {
    val b = runCatching { withContext(Dispatchers.IO) { bytes(uri) } }.getOrNull()
    if (b == null || !LsdjPlayer.isLsdjRom(b)) { sfx(Sfx.ERROR); message = "That isn't LSDj."; pendingPlay = null; return@launch }
    keepLsdjRom(b)
}
internal suspend fun CamViewModel.keepLsdjRom(b: ByteArray) {
    // Kits made here that are nowhere else: that file goes to Download first.
    val mine = kitsState == "new" && withContext(Dispatchers.IO) { lsdjRomFile.takeIf { it.exists() }?.readBytes()?.let { old -> if (!old.contentEquals(b)) { Storage.saveDownload(ctx, old, "${romTitle(old)} kits.gb", "LSDj"); true } else false } ?: false }
    withContext(Dispatchers.IO) { lsdjRomFile.writeSafely(b) }; romHeld = null; kitsState = ""
    lsdjRomName = romTitle(b)
    if (!MenuPages.songs) { unlockSongs(); return }
    pendingPlay?.let { then -> pendingPlay = null; then() } ?: run { if (kitsAfter) { kitsAfter = false; openKits() } else sfx(Sfx.SAVED); message = if (mine) "LSDj added. The one with your kits is in Download/Handheld Studio/LSDj." else "LSDj added." }
}

internal fun CamViewModel.romTitle(b: ByteArray) = String(b, 0x134, 15, Charsets.US_ASCII).trimEnd('\u0000', ' ').filter { it in ' '..'~' }
fun CamViewModel.forgetLsdjRom() { stopSong(); kitsState = ""; lsdjRomFile.delete(); romHeld = null; ctx.filesDir.listFiles { f -> f.name.startsWith("lsdj-new-") }?.forEach { it.delete() }; lsdjRomName = null; sfx(Sfx.CLOSE) }

/** Next (+1) or previous (-1) song of the list; at the start of a song, previous plays it again. */
fun CamViewModel.skipSong(by: Int) { val now = playingSong ?: return
    val (k, f) = (if (by < 0 && playedSecs > 3) playQueue.firstOrNull { it.first == now } else playOrder.skip(now, by)) ?: return
    stopSong(); playSong(k, f)
}

/** What plays [f]; null when its game file isn't here yet: that's asked for, and [then] plays. */
internal suspend fun CamViewModel.tunePlayer(f: Tune, then: (() -> Unit)? = null): TunePlayer? = plainPlayer(f, then)?.let { p -> (p as? ChipTune)?.on = { songSound }; SoftTune(p) { songSound } }
private suspend fun CamViewModel.plainPlayer(f: Tune, then: (() -> Unit)?): TunePlayer? {
    f.player()?.let { return it }
    when (f) {
        is LsdjSave.SongFile -> lsdjRom()?.let { return SongMidi.tempo(f.song).let { bpm -> ChipTune(lsdjPlayer(it).song(LsdjSave.empty(f.song).bytes), f, bpm * LsdjPlayer.TICKS / 60.0) { bpm } } }
        is PaintSong -> { if (paintSound == null) cardPaint?.games?.forEach { u -> if (paintSound == null) runCatching { keepPaint(bytes(u)) } }
            return PaintPlayer(band(f), f).also { p -> val e = songEdit?.takeIf { playingSong == EDITING }; if (e != null) { p.from = e.start; p.live = { e.song } } else p.swap = { heardBand(f) } } }
    }
    if (then != null) pendingPlay = then
    message = if (then != null) "Pick your LSDj game file to play songs." else "Pick your LSDj game file first."
    lsdjRomWanted = true; return null
}

/** A stretch of a song on its way to the speaker: each channel too when that's asked for, and how far in it ends. */
private class Made(val pcm: ShortArray, val parts: List<ShortArray>?, val t: Double)

/**
 * Plays [f] the way LSDj does (the user's LSDj on the built-in Game Boy) or Mario Paint ([PaintPlayer]), as it's made; again = stop. One job does
 * all of it, the game file's reading too, so [stopSong] always stops it, and it waits for the one before to be gone.
 */
fun CamViewModel.playSong(key: String, f: Tune, queue: List<Pair<String, Tune>>? = null, /** The playlist [queue] is. */ list: String? = null) {
    if (playingSong == key) { stopSong(); return }
    if (queue != null) { playQueue = queue; playingList = list; beginOrder(key) }
    stopSong(); if (mutedSong != key) { mutedSong = key; songMute.set(0) }
    playingSong = key; playingTune = f; playingName = f.name.ifBlank { "(no name)" }; playedSecs = 0.0
    lateinit var me: kotlinx.coroutines.Job
    me = viewModelScope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
        var ended = false
        try {
            val player = tunePlayer(f) { playSong(key, f) } ?: return@launch
            onePlays.withLock { withContext(Dispatchers.Default) {
                val rate = 44100
                val track = streamTrack(rate, rate / 2)
                songScope.start(); songTrack = track; var once: kotlinx.coroutines.Job? = null; var speaker: kotlinx.coroutines.Job? = null
                try {
                    track.play()
                    // The speaker takes the next stretch when it needs one, so it plays in time however fast it's made.
                    // One that starts over goes round as often as it's set to; then it fades.
                    val round = GbRecorder.LoopFinder(rate); val known = f.turn?.let { (it * rate).toInt() }; var first = known ?: -1; var made = 0; var fade = 0; val out = rate * 4; var over = false; var gain = 1f
                    // Once round is only known after the second time: for just once it's looked up ahead of the ear.
                    var end = -1
                    fun until(): Int? = when { !endsItself(key) -> null
                        songLoops == 1 && end >= 0 -> end
                        first >= 0 -> first + (songLoops - 1) * (known ?: round.turn)
                        else -> rate * 600 }
                    // What's muted, the soft edge and a recording come last, right before the speaker: made ahead, they'd come too late.
                    val soft = Soften(); var done = false; val next = java.util.concurrent.SynchronousQueue<Made>(); val slice = rate / 100
                    speaker = launch { var room = 0; var more = 0; var late = 0
                        while (isActive) { val m = next.poll(20, java.util.concurrent.TimeUnit.MILLISECONDS) ?: if (done) break else continue; val pcm = m.pcm; var at = 0
                            while (at < pcm.size / 2 && isActive) {
                                // On hold nothing is taken in, and what's written stops halfway.
                                if (songPaused) { Thread.sleep(40); continue }
                                if (gain != sleepGain) { gain = sleepGain; track.setVolume(gain) }
                                // With the waves in sight little waits in the speaker, so a tap is heard at once; more each time the phone couldn't keep up.
                                if (track.underrunCount > late) { late = track.underrunCount; more += rate / 50 }
                                val want = minOf(rate / 4, if (songScope.wants) rate / 10 + more else rate / 4); if (want != room) { room = want; track.setBufferSizeInFrames(room) }
                                val to = minOf(at + slice, pcm.size / 2); m.parts?.let { songMute.run(pcm, it, at, to) }
                                val cut = soft.run(pcm.copyOfRange(2 * at, 2 * to), songSound.soft); cut.copyInto(pcm, 2 * at); at = to
                                var given = 0; while (given < cut.size && isActive) { if (songPaused) { Thread.sleep(40); continue }; val n = track.write(cut, given, cut.size - given); if (n < 0) break; given += n; if (n == 0) Thread.sleep(5) } }
                            if (isActive) { recordChunk(pcm); playedSecs = (m.t - room / rate.toDouble()).coerceAtLeast(0.0) } } }
                    var parts: List<ShortArray>? = null
                    val ear = object : PartsEar { override val wants get() = songScope.wants || songMute.on
                        override fun hear(p: List<ShortArray>) { parts = p; if (songScope.wants) songScope.hear(p) } }
                    player.stream({ !isActive || over }, { songHum }, ear) { pcm, t ->
                        if (first < 0 && made < rate * 600) { round.add(pcm); round.passEnd()?.let { first = it } }
                        if (songLoops == 1 && first < 0 && once == null && endsItself(key)) once = launch { val l = tunePlayer(f)?.record(600, true, false, {}, { !isActive }, null) {}; if (isActive && l?.looped == true) end = l.frames - (l.fade * rate).toInt() }
                        val from = if (fade > 0) 0 else until()?.let { it - made } ?: Int.MAX_VALUE; made += pcm.size / 2; songScope.moved(pcm.size / 2)
                        val each = parts; parts = null; val sounds = listOf(pcm) + each.orEmpty()
                        for (i in from.coerceAtLeast(0) until pcm.size / 2) { val g = (1 - fade++ / out.toFloat()).coerceAtLeast(0f); for (x in sounds) for (k in 2 * i..2 * i + 1) x[k] = (x[k] * g).toInt().toShort() }; over = fade >= out
                        val m = Made(pcm, each, t); while (isActive && speaker!!.isActive && !next.offer(m, 20, java.util.concurrent.TimeUnit.MILLISECONDS)) Unit }
                    done = true; speaker!!.join()
                    do kotlinx.coroutines.delay(500) while (songPaused)
                } finally { once?.cancel(); songTrack = null
                    withContext(kotlinx.coroutines.NonCancellable) { speaker?.let { it.cancel(); it.join() } }; runCatching { track.stop() }; track.release() }
            } }
            ended = true
        } catch (e: kotlinx.coroutines.CancellationException) { throw e
        } catch (e: Exception) { sfx(Sfx.ERROR); message = "Couldn't play ${f.name}."
        } finally { if (playJob === me) { playJob = null; playingSong = null } }
        // A song that played to its end goes on to the next one.
        if (ended && playJob == null && sleepSong) sleepSong = false
        else if (ended && playJob == null) playOrder.after(key, songRepeat)?.let { (k, nf) ->
            // The list over again is mixed up again, and begins with another one.
            val again = if (songShuffle && songRepeat == Repeat.ALL && k == playFirst) playOrder.around(key).filter { it.first != key }.randomOrNull() else null
            if (again != null) { beginOrder(again.first); playSong(again.first, again.second) } else playSong(k, nf) }
    }
    playJob = me; me.start()
}

// ----- making a Mario Paint song ([SongEditor]) -----
/** What's playing is the song being made. */
internal const val EDITING = "editing"
/** Changes [song] (a kept one's [file] is written over, any other is a copy), or starts a new one. */
fun CamViewModel.editSong(song: PaintSong? = null, file: java.io.File? = null) { stopSong(); sfx(Sfx.OPEN)
    val names = keptSongs.map { it.song.name }; val new = tr("New song")
    songEdit = SongEdit(song ?: PaintSong.empty(generateSequence(1) { it + 1 }.map { if (it == 1) new else "$new $it" }.first { it !in names }), file) }
/** Plays it from step [from], and goes on from there when it's playing already. */
fun CamViewModel.playEdit(from: Int) { val e = songEdit ?: return; noteJob?.cancel(); stopSong(); e.start = from.coerceIn(0, e.song.steps - 1); e.sounding = e.song; playSong(EDITING, e.song) }
/** How far into what's playing the ear is, in seconds. */
fun CamViewModel.heardSecs(): Double = heardFrames() / 44100.0
internal fun CamViewModel.heardFrames(): Int = runCatching { songTrack?.playbackHeadPosition }.getOrNull() ?: 0
/** The step that's heard now, with how far into it; null while nothing is. */
fun CamViewModel.heardStep(): Double? { val e = songEdit ?: return null; if (playingSong != EDITING) return null
    return (e.start + heardSecs() / e.sounding.stepSeconds).let { if (e.sounding.loops) it % e.sounding.steps else it } }
/** One note, heard as it's put down (not over the song). */
fun CamViewModel.hearNote(instrument: Int, note: Int) { val s = band(songEdit?.song); if (playingSong != null) return
    noteJob?.cancel(); noteJob = viewModelScope.launch(Dispatchers.Default) { val pcm = PaintPlayer.one(s, instrument, note)
        // As long as its buffer at least, or it wouldn't start.
        val all = pcm.copyOf(maxOf(pcm.size, PaintSound.RATE)); val track = runCatching { streamTrack(PaintSound.RATE, all.size / 2) }.getOrNull() ?: return@launch
        try { track.write(all, 0, all.size); track.play(); kotlinx.coroutines.delay(pcm.size * 500L / PaintSound.RATE + 150) } finally { runCatching { track.pause(); track.flush() }; track.release() } } }
fun CamViewModel.parkEdit() { songEdit?.takeIf { it.changed && it.song.notes > 0 }?.let { e -> runCatching { parkedSong.writeSafely(e.song.bytes()) } } }
/** Closes it; with [keep] it's among the kept songs, in place of the one it was. */
fun CamViewModel.closeEdit(keep: Boolean) { val e = songEdit ?: return; stopSong(); noteJob?.cancel()
    viewModelScope.launch {
        if (keep) try { withContext(Dispatchers.IO) { val s = e.song
            // Animations with this song go on having it.
            if (e.file != null && s.key != e.first.key && keptSongs.none { it.file != e.file && it.song.key == e.first.key }) library.filter { it.song == e.first.key }.takeIf { it.isNotEmpty() }?.let { l -> l.forEach { Library.song(ctx, it, s.key) }; Library.load(ctx).let { now -> withContext(Dispatchers.Main) { library = now } } }
            if (e.file != null && s.name == e.first.name) e.file.writeSafely(s.bytes()) else { val to = keptFile(s); to.writeSafely(s.bytes()); e.file?.delete(); e.file?.let { was -> changeLists { l -> l.map { it.after(was.name, to.name) } } } } } }
            catch (x: Exception) { sfx(Sfx.ERROR); message = why(x); return@launch }
        songEdit = null; withContext(Dispatchers.IO) { parkedSong.delete() }
        if (keep) { loadKept().join(); sfx(Sfx.SAVED); message = "Kept ${e.song.name}." } else sfx(Sfx.CLOSE)
    } }
/** [song] into the Mario Paint save at [uri]. */
fun CamViewModel.songToSave(song: PaintSong, uri: Uri) = intoPaintSave(uri, { message = "Too much for one save." }) { PaintSave.write(it, song = song) }

// ----- a song under an animation's video -----
fun CamViewModel.songOf(key: String?): Tune? = key?.let { k -> videoSongs.firstOrNull { it.key == k } }
fun CamViewModel.pickSong(p: CameraSave.Photo, song: Tune?) { sfx(Sfx.CLICK); val item = libraryItem(p) ?: return
    viewModelScope.launch { try {
        // One out of a save is kept, or it's gone when another save is opened.
        if (song != null && lsdj != null && keptSongs.none { k -> k.song.all.any { it.key == song.key } } && paintSound?.songs.orEmpty().none { it.key == song.key }) putSongs(listOf(song))
        library = withContext(Dispatchers.IO) { Library.song(ctx, item, song?.key); Library.load(ctx) } } catch (e: Exception) { sfx(Sfx.ERROR); message = why(e) } } }
/** [p]'s song once through as a video's sound, by way of a file: minutes of it are too much for memory. */
internal fun CamViewModel.songSound(p: TunePlayer, progress: (Float) -> Unit): Clip.Sound { val raw = java.io.File(ctx.cacheDir, "clip.pcm")
    try { val len = raw.outputStream().buffered(1 shl 16).use { o -> p.record(600, true, false, { progress(it * 0.7f) }, { false }, null) { o.write(SongAudio.bytes(it)) } }
        val pcm = SongAudio.Pcm.of(raw, RATE, len.frames, len.fade); return Clip.Sound(len.frames * 1_000_000L / RATE, SongAudio.aac(pcm) { progress(0.7f + it * 0.3f) }) } finally { raw.delete() } }

/** Music as it's made or read: writing waits while its buffer ([frames]) is full. */
private fun streamTrack(rate: Int, frames: Int) = android.media.AudioTrack.Builder()
    .setAudioAttributes(android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_MEDIA).setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC).build())
    .setAudioFormat(android.media.AudioFormat.Builder().setEncoding(android.media.AudioFormat.ENCODING_PCM_16BIT).setSampleRate(rate).setChannelMask(android.media.AudioFormat.CHANNEL_OUT_STEREO).build())
    .setTransferMode(android.media.AudioTrack.MODE_STREAM).setBufferSizeInBytes(frames * 4).build()

/** Whether what plays can be changed: an LSDj song in LSDj, a Mario Paint one in its editor. */
val CamViewModel.canEditPlaying get() = playingTune.let { it is LsdjSave.SongFile || it is PaintSong }
/** Opens it there: a kept Mario Paint song itself, else a copy. */
fun CamViewModel.editPlaying() { val key = playingSong ?: return
    when (val f = playingTune) {
        is PaintSong -> editSong(f, keptSongs.firstOrNull { it.playing(key) }?.file)
        is LsdjSave.SongFile -> cardSaves.firstOrNull { "card:${it.uri}" == key }?.let(::openCardSong) ?: if (key == "working") openLsdj() else openLsdj(f)
        else -> {} } }

/** Stops what's playing at once, or what was about to. */
fun CamViewModel.stopSong() { playJob?.cancel(); playJob = null; playingSong = null; songPaused = false; songTrack?.let { runCatching { it.pause(); it.flush() } } }

/**
 * [f] as an audio file (M4A, or WAV with [wav]), played on the built-in Game Boy: once round ([seconds] 0: a looping
 * song stops where it starts over; 10 minutes at most), or for [seconds]. [apart]: each channel as a file of its own, all
 * as long as the song (without the hum; one that never plays is left out). Saved to Download/Handheld Studio/LSDj, or handed to
 * [onShare]. The sound goes through files: ten minutes of it is more than a phone has memory for.
 */
fun CamViewModel.songAudio(f: Tune, wav: Boolean, seconds: Int, apart: Boolean = false, /** Written down instead. */ score: Score? = null, onShare: ((List<Uri>) -> Unit)? = null) {
    if (audioJob?.isActive == true) return
    audioJob = viewModelScope.launch {
        val p = tunePlayer(f) ?: return@launch; val longest = if (seconds <= 0) 600 else seconds
        audioProgress = 0f
        val dir = java.io.File(ctx.cacheDir, "song"); val name = f.name.replace(Regex("[\\\\/:*?\"<>|]"), "_").ifBlank { "song" }
        try {
            if (score != null) { val named = "$name.${score.ending}"
                val file = withContext(Dispatchers.Default) { p.score(score, longest, seconds <= 0, { audioProgress = it }, { !isActive }).also { ensureActive() } } ?: throw Unmakable("$name makes no sound.")
                if (onShare != null) onShare(listOf(Storage.uriOf(ctx, Storage.shareBytes(ctx, named, file))))
                else { withContext(Dispatchers.IO) { Storage.saveDownload(ctx, named, score.mime, f.program) { it.write(file) } }; sfx(Sfx.SAVED); message = "Saved $named to Download/Handheld Studio/${f.program}." }
                return@launch
            }
            val sounds = withContext(Dispatchers.Default) {
                dir.deleteRecursively(); dir.mkdirs()
                val names = if (apart) p.channels.map { "$name $it" } else listOf(name)
                val raw = names.indices.map { java.io.File(dir, "$it.pcm") }; val outs = raw.map { it.outputStream() }
                val heard = BooleanArray(names.size) { !apart }
                val len = try {
                    p.record(longest, seconds <= 0, hum = songHum && !apart,
                        progress = { audioProgress = it * 0.8f }, cancel = { !isActive },
                        apart = if (apart) ({ l -> l.forEachIndexed { i, pcm -> outs[i].write(SongAudio.bytes(pcm)); if (pcm.any { kotlin.math.abs(it.toInt()) > 60 }) heard[i] = true } }) else null,
                    ) { if (!apart) outs[0].write(SongAudio.bytes(it)) }
                } finally { outs.forEach { it.close() } }
                names.indices.filter { heard[it] }.map { names[it] to SongAudio.Pcm.of(raw[it], RATE, len.frames, len.fade) }
            }
            if (sounds.isEmpty()) throw Unmakable("$name makes no sound.")
            deliverAudio(sounds, name, f.program, wav, 0.8f, onShare)
        } catch (e: Exception) {
            if (e !is kotlinx.coroutines.CancellationException) { sfx(Sfx.ERROR); message = if (e is Unmakable) why(e) else "Couldn't make $name." }
        } finally { audioProgress = null; dir.deleteRecursively() }
    }
}
private const val RATE = 44100

fun CamViewModel.cancelSongAudio() { audioJob?.cancel(); audioJob = null; audioProgress = null }

/** [sounds] (each its file name without the ending) as M4A or WAV: shared through [onShare], else saved to [folder] in Download/Handheld Studio. [what] names them together. */
internal suspend fun CamViewModel.deliverAudio(sounds: List<Pair<String, SongAudio.Pcm>>, what: String, folder: String, wav: Boolean, from: Float, onShare: ((List<Uri>) -> Unit)?) {
    val ending = if (wav) "wav" else "m4a"
    val dir = withContext(Dispatchers.IO) { if (onShare != null) Storage.shareDir(ctx) else java.io.File(ctx.cacheDir, "audio").apply { deleteRecursively(); mkdirs() } }
    try {
        val files = withContext(Dispatchers.Default) {
            sounds.mapIndexed { i, (name, pcm) ->
                val step = { at: Float -> ensureActive(); audioProgress = from + (i + at) / sounds.size * (1 - from) }
                java.io.File(dir, "$name.$ending").also { f -> if (wav) f.outputStream().use { SongAudio.wav(pcm, it, step) } else SongAudio.m4a(pcm, f, step) }
            }
        }
        if (onShare != null) { onShare(files.map { Storage.uriOf(ctx, it) }); return }
        withContext(Dispatchers.IO) { files.forEach { f -> Storage.saveDownload(ctx, f.name, if (wav) "audio/x-wav" else "audio/mp4", folder) { out -> f.inputStream().use { it.copyTo(out) } } } }
        sfx(Sfx.SAVED); message = if (files.size == 1) "Saved ${files[0].name} to Download/Handheld Studio/$folder." else "Saved ${files.size} channels of $what to Download/Handheld Studio/$folder."
    } finally { if (onShare == null) dir.deleteRecursively() }
}

fun CamViewModel.toggleRecord() {
    if (!recording) {
        taking = runCatching { SongAudio.Take.parts(takeFile); SongAudio.Take(takeFile, apart = if (lsdjApart && lsdjMachine != null) 4 else 0) }.getOrElse { sfx(Sfx.ERROR); message = "Couldn't make the recording."; return }
        pauseTake(); takeAt = 0.0; take = null; recordedSecs = 0.0; recording = true; sfx(Sfx.CLICK); return
    }
    endTake(); sfx(Sfx.CLOSE)
}
private fun CamViewModel.endTake() { recording = false; val t = taking?.done(); taking = null; if (t != null && t.frames > 0) take = t else SongAudio.Take.delete(takeFile) }
internal fun CamViewModel.recordChunk(pcm: ShortArray, parts: List<ShortArray>? = null) {
    val t = taking ?: return
    // Full: what's there is kept, and the song goes on.
    try { t.add(pcm, parts); recordedSecs = t.seconds }
    catch (e: java.io.IOException) { viewModelScope.launch { if (taking === t) { endTake(); sfx(Sfx.ERROR); message = "The phone is full. Recording stopped." } } }
}
/** Plays the take from where it is, or pauses it; at its end it's back at the start. LSDj waits meanwhile ([LsdjDialog]). */
fun CamViewModel.playTake() {
    if (takePlaying) { pauseTake(); return }
    val t = take ?: return; val before = takeJob; stopSong(); takePlaying = true
    lateinit var me: kotlinx.coroutines.Job
    me = viewModelScope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
        try {
            before?.join(); if (takeAt >= t.seconds - 0.05) takeAt = 0.0
            takeSeek = (takeAt * t.rate).toInt()
            withContext(Dispatchers.IO) {
                val track = streamTrack(t.rate, t.rate / 5); val pcm = t.pcm; var at = 0; val piece = t.rate / 20
                try {
                    track.play()
                    while (isActive) {
                        val s = takeSeek; if (s >= 0) { takeSeek = -1; at = s.coerceIn(0, t.frames) }
                        val n = minOf(piece, t.frames - at); if (n <= 0) break
                        val p = pcm.read(at, n); track.write(p, 0, p.size); at += n
                        if (isActive && takeSeek < 0) takeAt = at.toDouble() / t.rate
                    }
                    if (isActive) { track.stop(); kotlinx.coroutines.delay(200) } else track.pause()
                } finally { track.release() }
            }
            takeAt = 0.0
        } catch (e: kotlinx.coroutines.CancellationException) { throw e
        } catch (e: Exception) { sfx(Sfx.ERROR); message = "Couldn't play the recording."
        } finally { if (takeJob === me) { takeJob = null; takePlaying = false } }
    }
    takeJob = me; me.start()
}
fun CamViewModel.pauseTake() { takeJob?.cancel(); takePlaying = false }
fun CamViewModel.seekTake(secs: Double) { takeAt = secs; takeSeek = ((take?.rate ?: 0) * secs).toInt() }
fun CamViewModel.dropTake() { pauseTake(); takeAt = 0.0; take = null; if (taking == null) SongAudio.Take.delete(takeFile) }

fun CamViewModel.keepTake(wav: Boolean, /** Each channel a file. */ apart: Boolean = false, onShare: ((List<Uri>) -> Unit)? = null) {
    val t = take ?: return
    if (audioJob?.isActive == true) return
    pauseTake()
    audioJob = viewModelScope.launch {
        audioProgress = 0f
        val from = playingTune?.program ?: LsdjSave.PROGRAM; val name = "$from ${Storage.stamp()}"
        try { deliverAudio(if (apart) t.parts.map { (i, p) -> "$name ${CHIP_CHANNELS[i]}" to p } else listOf(name to t.pcm), name, from, wav, 0f, onShare); dropTake() }
        catch (e: Exception) { if (e !is kotlinx.coroutines.CancellationException) { sfx(Sfx.ERROR); message = "Couldn't make the recording." } }
        finally { audioProgress = null }
    }
}

fun CamViewModel.toggleSongHum() {
    songHum = !songHum; prefs.edit().putBoolean("songHum", songHum).apply()
}

internal fun CamViewModel.noCamera(e: Exception) = e.message?.let { "No cartridge found" in it || "Game Boy Advance cartridge" in it || "Can't read this cartridge" in it || "Flash cart with an SD card" in it || "isn't a Game Boy Camera" in it } == true
