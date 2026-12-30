package dev.oddgadgets.handheldstudio

import android.net.Uri
import android.provider.DocumentsContract
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewModelScope
import dev.oddgadgets.handheldstudio.CamViewModel.CardBinned
import dev.oddgadgets.handheldstudio.CamViewModel.CardFile
import dev.oddgadgets.handheldstudio.CamViewModel.CardKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

// [CamViewModel], part of it by subject: the SD card: reading it, its bin. What it remembers stays in the class.

internal fun CamViewModel.readCardBin(): List<CardBinned> = cardBinDir.listFiles()?.mapNotNull { d -> runCatching {
    val m = java.io.File(d, "meta.txt").readLines()[0].split('\t')
    CardBinned(d, StereoFile(m[0], Uri.parse(m[1]), m[2].toLong(), m[4] == "1", m[3].toLong()), m[5].toLong())
}.getOrNull() }.orEmpty().sortedByDescending { it.at }
/** A binned photo's files as they were on the card: (folder, name, bytes). */
internal fun CamViewModel.heldOf(b: CardBinned) = java.io.File(b.dir, "meta.txt").readLines().drop(1).mapIndexed { k, l ->
    val (folder, n) = l.split('\t'); Triple(folder, n, java.io.File(b.dir, "$k").readBytes()) }
internal fun CamViewModel.binFile(f: StereoFile) = cardBin.firstOrNull { it.f.uri == f.uri }?.let { java.io.File(it.dir, "0") }?.takeIf { it.exists() }
/** Gone for good once the bin's time is up; with the bin on Instant, all but [keep] (the last delete, for Undo). */
internal fun CamViewModel.purgeCardBin(keep: Set<java.io.File> = emptySet()) {
    val now = System.currentTimeMillis()
    for (b in readCardBin()) if (b.dir !in keep && (binHours == 0 || binHours > 0 && now - b.at > binHours * 3_600_000L)) b.dir.deleteRecursively()
    cardBin = readCardBin()
}
/** Off the SD card, as a delete on the cartridge: into the card's bin first (Recover, Undo), then off the card. */
fun CamViewModel.deleteCardStereo(photos: List<CameraSave.Photo>) = viewModelScope.launch {
    val t = photos.filter { it.stereo != null && !it.deleted }; val tree = stereoTree
    if (t.isEmpty() || tree == null) return@launch
    val now = System.currentTimeMillis()
    // Each file kept before it goes (from the card, or the copy read off it).
    val dirs = withContext(Dispatchers.IO) { t.mapNotNull { it.stereo }.associateWith { f -> runCatching {
        val id = android.provider.DocumentsContract.getDocumentId(f.uri); val folder = id.substringBeforeLast('/')
        val flatName = id.substringAfterLast('/').substringBeforeLast('.') + ".JPG"
        val files = listOfNotNull(folder to f.name to null, if (f.flat) null else runCatching {
            folder to flatName to bytes(android.provider.DocumentsContract.buildDocumentUriUsingTree(tree, "$folder/$flatName")) }.getOrNull())
        val d = java.io.File(cardBinDir, "${now}-${f.name}").apply { deleteRecursively(); mkdirs() }
        try { files.forEachIndexed { k, (fn, data) -> java.io.File(d, "$k").outputStream().use { if (data == null) stereoWrite(f, it, swap = false) else it.write(data) } }
        java.io.File(d, "meta.txt").writeText((listOf(listOf(f.name, f.uri, f.date, f.size, if (f.flat) 1 else 0, now).joinToString("\t")) +
            files.map { (fn, _) -> "${fn.first}\t${fn.second}" }).joinToString("\n"))
        } catch (e: Exception) { d.deleteRecursively(); throw e }
        d
    }.getOrNull() } }
    // No copy (the phone is full, say): it stays on the card.
    val safe = t.filter { dirs[it.stereo] != null }
    if (safe.size < t.size) { sfx(Sfx.ERROR); message = if (t.size == 1) "Couldn't keep a copy, so it stays on the card." else "Couldn't keep a copy of ${t.size - safe.size}, so they stay on the card." }
    if (safe.isEmpty()) return@launch
    val gone = dropStereo(safe) { i, then -> animateOut(i, soft = binHours != 0, then = then) }
    withContext(Dispatchers.IO) { dirs.filterKeys { it !in gone }.values.filterNotNull().forEach { it.deleteRecursively() } }
    val kept = gone.mapNotNull { dirs[it] }.toSet()
    purgeCardBin(keep = kept)
    if (gone.isEmpty()) return@launch
    forgetUndos(); cardUndo = kept.toList()
    val n = gone.size
    undoOffer = when { binHours == 0 -> if (n == 1) "Deleted from the SD card." else "$n deleted from the SD card."
        binHours < 0 -> if (n == 1) "Off the card, in the bin." else "$n off the card, in the bin."
        else -> (if (n == 1) "Off the card, in the bin for " else "$n off the card, in the bin for ") + binLabel(binHours).lowercase() + "." }
}
/** Writes binned card photos back onto the card (it has to be in); the ones put back leave the bin. */
internal fun CamViewModel.recoverCard(dirs: List<java.io.File>) = viewModelScope.launch {
    val tree = stereoTree
    val bins = cardBin.filter { it.dir in dirs }
    if (tree == null || bins.isEmpty()) return@launch
    var failed = 0
    withContext(Dispatchers.IO) { for (b in bins) {
        // The photo itself first, then the left eye's JPG: without the photo nothing is written, and the bin keeps both.
        var ok = false
        for ((k, held) in runCatching { heldOf(b) }.getOrDefault(emptyList()).withIndex()) { val (folder, name, data) = held
            val put = putOnCard(tree, folder, name, data) != null
            if (k == 0) { ok = put; if (!put) break }
        }
        if (ok) b.dir.deleteRecursively() else failed++
    } }
    cardBin = readCardBin()
    scanStereo()
    if (failed > 0) { sfx(Sfx.ERROR); message = if (failed == bins.size) if (failed == 1) "Couldn't put it back. Is the SD card in, with room on it?" else "Couldn't put them back. Is the SD card in, with room on it?" else "Couldn't put $failed back. Is there room on the SD card?" } else sfx(Sfx.HEAVENLY)
}
/** Binned card photos gone for good. */
internal fun CamViewModel.forgetCard(photos: List<CameraSave.Photo>) = viewModelScope.launch {
    val bins = cardBin.filter { b -> photos.any { it.stereo?.uri == b.f.uri } }
    eraseOut(photos.map { it.index }.toSet()) { withContext(Dispatchers.IO) { bins.forEach { it.dir.deleteRecursively() } }; cardBin = readCardBin() }
}
internal fun CamViewModel.cardBinOf(photos: List<CameraSave.Photo>) = cardBin.filter { b -> photos.any { it.stereo?.uri == b.f.uri } }.map { it.dir }

/** What a flat photo file is, by its name; a DSi's and most others are JPEGs. */
private val FLAT_MIME = mapOf("jpg" to "image/jpeg", "jpeg" to "image/jpeg", "png" to "image/png", "webp" to "image/webp", "gif" to "image/gif")
/** A flat photo file as it is into Pictures/Handheld Studio (or [folder] in it); false when it's [have] there already. */
internal fun CamViewModel.saveFlat(f: StereoFile, have: Set<String>, folder: String): Boolean {
    val data = java.io.ByteArrayOutputStream().also { stereoWrite(f, it) }.toByteArray(); val ext = f.name.substringAfterLast('.', "jpg")
    val name = "${f.name.substringBeforeLast('.')}-%08x".format(data.contentHashCode()); if (name in have) return false
    Storage.saveImage(ctx, data, "$name.$ext", FLAT_MIME[ext.lowercase()] ?: "image/jpeg", folder); return true
}

/** 3D ones to Download/Handheld Studio/3D, flat ones to Pictures, where other apps find them (the ones Handheld Studio took are there already). */
fun CamViewModel.saveStereoFiles(photos: List<CameraSave.Photo>) = viewModelScope.launch {
    val (flat, three) = photos.partition { it.stereo?.flat == true }
    if (flat.isNotEmpty()) { val have = withContext(Dispatchers.IO) { Storage.savedNames(ctx) }
        val bad = withContext(Dispatchers.IO) { flat.count { runCatching { saveFlat(it.stereo!!, have, "") }.isFailure } }
        sfx(if (bad == 0) Sfx.SAVED else Sfx.ERROR); message = if (bad > 0) "Couldn't save $bad." else if (flat.size == 1) "Saved ${flat[0].title} to Pictures/Handheld Studio." else "Saved ${flat.size} photos to Pictures/Handheld Studio."
        if (three.isEmpty()) return@launch }
    val t = three.mapNotNull { it.stereo }.filter { f -> Storage.taken3d(ctx).none { it.uri == f.uri } }
    if (t.isEmpty()) { sfx(Sfx.SAVED); message = "They're in Download/Handheld Studio/3D."; return@launch }
    val n = withContext(Dispatchers.IO) { t.count { f -> runCatching { Storage.saveDownload(ctx, f.name, "application/octet-stream", "3D") { stereoWrite(f, it) } }.isSuccess } }
    playSave(SaveFx.Kind.PHOTO, emptyList())
    sfx(Sfx.SAVED); message = if (n < t.size) "Couldn't save ${t.size - n}." else "In Download/Handheld Studio/3D."
    ownStereoFiles = withContext(Dispatchers.IO) { ownStereo() }
}
/** 3D photos and videos to share: one as itself, several as one `.zip` (Handheld Studio opens it back into 3D photos). */
suspend fun CamViewModel.stereoShareUris(photos: List<CameraSave.Photo>): ArrayList<Uri> = forShare {
    val dir = Storage.shareDir(ctx)
    val files = photos.mapNotNull { it.stereo }
    fun uri(f: java.io.File) = Storage.uriOf(ctx, f)
    if (files.size > 1) {
        val zip = java.io.File(dir, "3D photos.zip"); val names = HashSet<String>(); var put = 0
        val part = java.io.File(dir, ".part")
        java.util.zip.ZipOutputStream(zip.outputStream().buffered()).use { z ->
            for (f in files) { if (runCatching { part.outputStream().use { stereoWrite(f, it) } }.isFailure) continue
                z.putNextEntry(java.util.zip.ZipEntry(Storage.free(f.name, names))); part.inputStream().use { it.copyTo(z) }; z.closeEntry(); put++ }
        }
        part.delete()
        if (put == 0) error("Couldn't read those files.")
        arrayListOf(uri(zip))
    } else ArrayList(files.map { f -> uri(java.io.File(dir, f.name).also { to -> if (runCatching { to.outputStream().use { stereoWrite(f, it) } }.isFailure) { to.delete(); error("Couldn't read ${f.name}.") } }) })
} ?: arrayListOf()
/** What [stereoShareUris] made is, for the share sheet. */
fun CamViewModel.stereoShareMime(uris: List<Uri>) = uris.singleOrNull()?.lastPathSegment.orEmpty().let { n ->
    val e = n.substringAfterLast('.').lowercase(); if (e in FLAT_MIME) return FLAT_MIME.getValue(e)
    // A 3D photo goes as a file, not a picture: chat apps squeeze pictures into a plain JPEG and the second eye is
    // lost (owner, Telegram). Export as makes ones to look at.
    when { n.endsWith(".zip", true) -> "application/zip"; n.endsWith(".avi", true) -> "video/x-msvideo"; else -> "application/octet-stream" } }
fun CamViewModel.turnCrossDots(on: Boolean) { crossDots = on; prefs.edit().putBoolean("crossDots", on).apply(); sfx(Sfx.CLICK) }
/** The cross goes, without a sound of its own (Set point and Cancel have theirs). */
fun CamViewModel.hideStereoPoint() { stereoPoint = false; prefs.edit().putBoolean("stereoPoint", false).apply() }
fun CamViewModel.turnStereoPoint(on: Boolean) { stereoPoint = on; prefs.edit().putBoolean("stereoPoint", on).apply(); sfx(Sfx.CLICK) }
fun CamViewModel.turnStereoPlay(on: Boolean) { stereoPlay = on; prefs.edit().putBoolean("stereoPlay", on).apply(); sfx(Sfx.CLICK) }
fun CamViewModel.setWiggle(ms: Int) { Wiggle.ms = ms.coerceIn(40, 400); prefs.edit().putInt("wiggleMs", Wiggle.ms).apply() }
fun CamViewModel.pickStereoExport(l: Stereo.Layout?) { stereoExportAs = l; prefs.edit().putString("stereoExportAs", l?.name).apply() }
fun CamViewModel.pickGlasses(g: Stereo.Glasses) { glasses = g; prefs.edit().putInt("glasses", g.ordinal).apply() }
fun CamViewModel.turnStereoWiggle(on: Boolean) { stereoWiggle = on; prefs.edit().putBoolean("stereoWiggle", on).apply(); sfx(Sfx.CLICK) }
internal fun CamViewModel.cardCopy(f: StereoFile) = java.io.File(cardDir,
    java.security.MessageDigest.getInstance("SHA-1").digest(f.uri.toString().toByteArray()).joinToString("") { "%02x".format(it) }.take(24) + "-" + f.size)
/** A card photo's load-in: the read's effect (a plain fade outside Retro mode); Package needs a read's package, so Fly in. */
fun CamViewModel.cardEffectFor(index: Int): LoadEffect = if (!gbMode) LoadEffect.SMOOTH else effectFor(index).let { if (it == LoadEffect.PARCEL) LoadEffect.FLY else it }
internal suspend fun CamViewModel.readCardPhotos(found: List<StereoFile>) = cardReading.withLock { readCardPhotosNow(found.distinctBy { it.uri }) }
internal suspend fun CamViewModel.readCardPhotosNow(found: List<StereoFile>) {
    val todo = found.filter { !cardCopy(it).exists() }
    // A card just opened or put in plays all its photos in; a look again only the new ones.
    val fresh = cardStereo.isEmpty()
    if ((todo.isEmpty() && !fresh) || busy != null) { cardStereo = found; return }
    readSeed = System.nanoTime()
    fun land(f: StereoFile) { cardLanding[f.uri.toString()] = android.os.SystemClock.uptimeMillis() }
    val ready = found.filter { it !in todo }
    if (fresh) { cardStereo = emptyList()
        // Ones copied before: in one after another, quicker the more there are.
        val gap = (2400L / ready.size.coerceAtLeast(1)).coerceIn(30L, 90L)
        for (f in ready) { land(f); if (cardStereo.none { it.uri == f.uri }) cardStereo = cardStereo + f; kotlinx.coroutines.delay(gap) }
    } else cardStereo = ready
    if (todo.isEmpty()) { settleCard(); return }
    val bar = onProgress()
    try { job("Reading the SD card…") {
        todo.forEachIndexed { i, f ->
            val ok = withContext(Dispatchers.IO) { runCatching {
                val part = java.io.File(cardDir, ".part")
                ctx.contentResolver.openInputStream(f.uri)!!.use { s -> part.outputStream().use { s.copyTo(it) } }
                part.renameTo(cardCopy(f))
            }.getOrDefault(false) }
            if (ok) { land(f); cardStereo = found.filter { cardCopy(it).exists() } }
            bar.update(i + 1, todo.size)
        }
    } } finally { cardStereo = found }
    settleCard()
}
internal suspend fun CamViewModel.settleCard() { kotlinx.coroutines.delay(loadFxWait + 400); cardLanding.clear() }
/** A made 3D file to Pictures/Handheld Studio/3D, with the save effect. */
fun CamViewModel.saveStereo(data: ByteArray, fileName: String, mime: String, what: String) =
    saveFile(if (mime.startsWith("video/")) "Saved $what to Movies/Handheld Studio/3D." else "Saved $what to Pictures/Handheld Studio/3D.", SaveFx.Kind.PHOTO) { Storage.saveImage(ctx, data, fileName, mime, "3D") }
suspend fun CamViewModel.stereoShareUri(data: ByteArray, fileName: String): Uri? = forShare { Storage.uriOf(ctx, Storage.shareBytes(ctx, fileName, data)) }

/** The folder (an SD card) picked once: kept, then searched. */
fun CamViewModel.useCard(tree: Uri) { useStereoTree(tree, open = false); scanCard(said = true) }

/** Looks through the allowed folder (4 levels, a few thousand files at most) for 128 KB saves marked as LSDj's. */
fun CamViewModel.scanCard(said: Boolean = false) = viewModelScope.launch {
    val tree = cardTree ?: return@launch
    val found = withContext(Dispatchers.IO) {
        val out = ArrayList<CardFile>(); val roms = ArrayList<Uri>(); val paint = ArrayList<Uri>(); val drawn = ArrayList<Uri>(); val cams = ArrayList<Pair<String, Uri>>()
        fun all(u: Uri) = runCatching { ctx.contentResolver.openInputStream(u)!!.use { it.readBytes() } }.getOrNull()
        fun part(u: Uri, at: Int, n: Int) = runCatching { pieces(u) { it.read(at.toLong(), n) } }.getOrNull()
        cardFiles(tree, 4000) { f ->
            var made = TuneFiles.program(f.ext) ?: LsdjSave.PROGRAM
            val kind = when (f.ext) {
                "gb" -> { if (f.size in 0x8000L..0x800000L && part(f.uri, 0x134, 11)?.let { LsdjSave.isLsdj(String(it, Charsets.US_ASCII)) } == true) roms += f.uri; null }
                // Mario Paint is 1 MB; only its title is read, a card can hold a thousand of these.
                "sfc", "smc" -> { if ((f.size == 0x100000L || f.size == 0x100200L) && part(f.uri, MarioPaint.TITLE_AT + (f.size % 1024).toInt(), 21)?.let(MarioPaint::named) == true) paint += f.uri; null }
                // Saves are checked for LSDj's marks: "jk" in the header, "rb" in the song; else for a Mario Paint drawing.
                "sav", "srm" -> if (f.size !in 0x8000L..0x20200L) null else all(f.uri)?.let(PocketCard::plain)?.let { b -> when {
                    b.size == LsdjSave.SIZE && LsdjSave.looksLike(b) -> CardKind.SAVE
                    b.size == LsdjSave.SONG && LsdjSave.songLooksRight(b) -> CardKind.WORKING
                    Carillon.looksLike(b) -> CardKind.SONG.takeIf { Carillon.songs(b).isNotEmpty() }?.also { made = Carillon.NAME }
                    b.size == CameraSave.SAVE_SIZE && runCatching { CameraSave(b) }.getOrNull()?.let { c -> c.real && c.photos.any { !it.deleted && !it.empty } } == true -> { cams += f.name.substringBeforeLast('.') to f.uri; null }
                    else -> { if (MarioPaint.read(b)?.empty == false) drawn += f.uri; null } } }
                else -> CardKind.SONG.takeIf { TuneFiles.program(f.ext) != null && f.size in LsdjSave.NAME + 2L..0x400000L }
            }
            if (kind != null) out += CardFile(f.path, f.uri, kind, made)
        }
        cardCams = cams.sortedByDescending { it.first }; cardRoms = roms; cardPaint = if (paint.isEmpty() && drawn.isEmpty()) null else CamViewModel.CardPaint(paint, drawn)
        out
    }
    cardSaves = found
    if (said) { if (found.isEmpty()) { sfx(Sfx.WARNING); message = "No songs there." } else sfx(Sfx.POP) }
}

/** A file on the card: its [path] from the folder picked, and the name of the [folder] it's in ("" at the top). */
internal class CardEntry(val name: String, val path: String, val folder: String, val uri: Uri, val size: Long, val date: Long) { val ext = name.substringAfterLast('.', "").lowercase() }
/** Every file in the folder picked ([tree]) for [each], 4 levels down, [most] at most; hidden folders stay shut. How many were seen. */
internal fun CamViewModel.cardFiles(tree: Uri, most: Int, each: (CardEntry) -> Unit): Int {
    var seen = 0
    val cols = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE,
        DocumentsContract.Document.COLUMN_LAST_MODIFIED, DocumentsContract.Document.COLUMN_SIZE)
    fun walk(doc: String, path: String, folder: String, depth: Int) {
        val dirs = ArrayList<Pair<String, String>>()
        runCatching { ctx.contentResolver.query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, doc), cols, null, null, null) }.getOrNull()?.use { c ->
            while (c.moveToNext() && seen < most) {
                seen++
                val id = c.getString(0); val name = c.getString(1) ?: continue
                if (c.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR) { if (!name.startsWith(".")) dirs += id to name; continue }
                each(CardEntry(name, path + name, folder, DocumentsContract.buildDocumentUriUsingTree(tree, id), c.getLong(4), c.getLong(3)))
            }
        }
        if (depth < 4) dirs.sortedBy { PocketCard.turn(it.second) }.forEach { (id, n) -> walk(id, "$path$n/", n, depth + 1) }
    }
    runCatching { walk(DocumentsContract.getTreeDocumentId(tree), "", "", 0) }
    return seen
}

/** One of the card's saves on the Songs page; changes go straight back to it. */
fun CamViewModel.openCardSave(u: Uri) = viewModelScope.launch {
    try { openSongsFile(u, withContext(Dispatchers.IO) { PocketCard.plain(bytes(u)) }) } catch (e: Exception) { sfx(Sfx.ERROR); message = "Couldn't open it. Is the card still in?" }
}

/** A one-song file on the card as a song: a 32 KB save is named after its file ("(SAV3)" → SAV3). */
suspend fun CamViewModel.cardSong(f: CardFile): Tune? = try {
    val b = withContext(Dispatchers.IO) { bytes(f.uri).let { if (f.kind == CardKind.WORKING) PocketCard.plain(it) else it } }
    if (f.kind == CardKind.WORKING) {
        LsdjSave.SongFile(songName(f.path.substringAfterLast('/').substringBeforeLast('.')), 0, b)
    } else if (f.program == LsdjSave.PROGRAM) LsdjSave.readFile(b) else songsIn(f.uri, b)?.first() ?: throw java.io.IOException("No song in that file.")
} catch (e: Exception) { sfx(Sfx.ERROR); message = why(e); null }
/** A card's song into LSDj; a one-song save can go back to the card after. */
fun CamViewModel.openCardSong(f: CardFile) = viewModelScope.launch { val song = cardSong(f) as? LsdjSave.SongFile ?: return@launch
    openLsdj(song, home = if (f.kind != CardKind.WORKING) null else { val i = GameCard.Item(f.path.substringBeforeLast('/', ""), f.path.substringAfterLast('/'), LsdjSave.SONG.toLong(), null); CardHome(false, CardGames.Entry(i.stem, CardGames.Kind.SONG, i, null), JuniorCard.sha1(song.song)) }) }
