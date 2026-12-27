package dev.vibribbonee.camdump

import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewModelScope
import dev.vibribbonee.camdump.CamViewModel.CardBinned
import dev.vibribbonee.camdump.CamViewModel.CardFile
import dev.vibribbonee.camdump.CamViewModel.CardKind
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
        val files = listOfNotNull(folder to f.name to (stereoData(f, hold = false, swap = false) ?: bytes(f.uri)), if (f.flat) null else runCatching {
            folder to flatName to bytes(android.provider.DocumentsContract.buildDocumentUriUsingTree(tree, "$folder/$flatName")) }.getOrNull())
        val d = java.io.File(cardBinDir, "${now}-${f.name}").apply { deleteRecursively(); mkdirs() }
        try { files.forEachIndexed { k, (fn, data) -> java.io.File(d, "$k").writeBytes(data) }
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
    val tree = stereoTree; val r = ctx.contentResolver
    val bins = cardBin.filter { it.dir in dirs }
    if (tree == null || bins.isEmpty()) return@launch
    var failed = 0
    withContext(Dispatchers.IO) { for (b in bins) {
        // The photo itself first, then the left eye's JPG: without the photo nothing is written, and the bin keeps both.
        var ok = false
        for ((k, held) in runCatching { heldOf(b) }.getOrDefault(emptyList()).withIndex()) { val (folder, name, data) = held; var made: Uri? = null
            val put = runCatching {
                val out = android.provider.DocumentsContract.createDocument(r, android.provider.DocumentsContract.buildDocumentUriUsingTree(tree, folder), "application/octet-stream", name)!!.also { made = it }
                r.openFileDescriptor(out, "w")!!.use { fd -> java.io.FileOutputStream(fd.fileDescriptor).run { write(data); flush() }; fd.fileDescriptor.sync() }; true
            }.getOrElse { made?.let { u -> runCatching { android.provider.DocumentsContract.deleteDocument(r, u) } }; false }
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

/** To Download/GBCam/3D, where other apps find them (the ones GBCam took are there already). */
fun CamViewModel.saveStereoFiles(photos: List<CameraSave.Photo>) = viewModelScope.launch {
    val t = photos.mapNotNull { it.stereo }.filter { f -> Storage.taken3d(ctx).none { it.uri == f.uri } }
    if (t.isEmpty()) { sfx(Sfx.SAVED); message = "They're in Download/GBCam/3D."; return@launch }
    val n = withContext(Dispatchers.IO) { t.count { f -> runCatching { Storage.saveDownload(ctx, stereoData(f)!!, f.name, "3D") }.isSuccess } }
    playSave(SaveFx.Kind.PHOTO, emptyList())
    sfx(Sfx.SAVED); message = if (n < t.size) "Couldn't save ${t.size - n}." else "In Download/GBCam/3D."
    ownStereoFiles = withContext(Dispatchers.IO) { ownStereo() }
}
/** 3D photos and videos to share: one as itself, several as one `.zip` (GBCam opens it back into 3D photos). */
suspend fun CamViewModel.stereoShareUris(photos: List<CameraSave.Photo>): ArrayList<Uri> = forShare {
    val dir = Storage.shareDir(ctx)
    val files = photos.mapNotNull { it.stereo }
    fun uri(f: java.io.File) = Storage.uriOf(ctx, f)
    if (files.size > 1) {
        val zip = java.io.File(dir, "3D photos.zip"); val names = HashSet<String>(); var put = 0
        java.util.zip.ZipOutputStream(zip.outputStream().buffered()).use { z ->
            for (f in files) { val data = stereoData(f, hold = false) ?: continue
                var n = f.name; var k = 2; while (!names.add(n.lowercase())) n = "${f.name.substringBeforeLast('.')} (${k++}).${f.name.substringAfterLast('.')}"
                z.putNextEntry(java.util.zip.ZipEntry(n)); z.write(data); z.closeEntry(); put++ }
        }
        if (put == 0) error("Couldn't read those files.")
        arrayListOf(uri(zip))
    } else ArrayList(files.map { f -> uri(java.io.File(dir, f.name).also { it.writeBytes(stereoData(f) ?: error("Couldn't read ${f.name}.")) }) })
} ?: arrayListOf()
/** What [stereoShareUris] made is, for the share sheet. */
fun CamViewModel.stereoShareMime(uris: List<Uri>) = uris.singleOrNull()?.lastPathSegment.orEmpty().let { n ->
    // A 3D photo goes as a file, not a picture: chat apps squeeze pictures into a plain JPEG and the second eye is
    // lost (owner, Telegram). Export as makes ones to look at.
    when { n.endsWith(".zip", true) -> "application/zip"; n.endsWith(".avi", true) -> "video/x-msvideo"; else -> "application/octet-stream" } }
fun CamViewModel.turnCrossDots(on: Boolean) { crossDots = on; prefs.edit().putBoolean("crossDots", on).apply(); sfx(Sfx.CLICK) }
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
/** A made 3D file to Pictures/GBCam/3D, with the save effect. */
fun CamViewModel.saveStereo(data: ByteArray, fileName: String, mime: String, what: String) =
    saveFile("Saved $what to Pictures/GBCam/3D.", SaveFx.Kind.PHOTO) { Storage.saveImage(ctx, data, fileName, mime, "3D") }
suspend fun CamViewModel.stereoShareUri(data: ByteArray, fileName: String): Uri? = forShare { Storage.uriOf(ctx, Storage.shareBytes(ctx, fileName, data)) }

/** The folder (an SD card) picked once: kept, then searched. */
fun CamViewModel.useCard(tree: Uri) { useStereoTree(tree, open = false); scanCard(said = true) }

/** Looks through the allowed folder (4 levels, a few thousand files at most) for 128 KB saves marked as LSDj's. */
fun CamViewModel.scanCard(said: Boolean = false) = viewModelScope.launch {
    val tree = cardTree ?: return@launch
    val found = withContext(Dispatchers.IO) {
        val r = ctx.contentResolver; val out = ArrayList<CardFile>(); var seen = 0; val roms = ArrayList<Uri>()
        fun walk(doc: String, path: String, depth: Int) {
            val kids = android.provider.DocumentsContract.buildChildDocumentsUriUsingTree(tree, doc)
            val cols = arrayOf(android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID, android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                android.provider.DocumentsContract.Document.COLUMN_MIME_TYPE, android.provider.DocumentsContract.Document.COLUMN_SIZE)
            val dirs = ArrayList<Pair<String, String>>()
            runCatching { r.query(kids, cols, null, null, null) }.getOrNull()?.use { c ->
                while (c.moveToNext() && seen < 4000) {
                    seen++
                    val id = c.getString(0); val name = c.getString(1) ?: continue
                    if (c.getString(2) == android.provider.DocumentsContract.Document.MIME_TYPE_DIR) { if (!name.startsWith(".")) dirs += id to name; continue }
                    val ext = name.substringAfterLast('.', "").lowercase(); val size = c.getLong(3)
                    if (ext == "gb" && size in 0x8000L..0x800000L) {
                        val u = android.provider.DocumentsContract.buildDocumentUriUsingTree(tree, id)
                        val head = runCatching { r.openInputStream(u)!!.use { s -> ByteArray(0x150).also { b -> var o = 0; while (o < b.size) { val k = s.read(b, o, b.size - o); if (k < 0) break; o += k } } } }.getOrNull()
                        if (head != null && LsdjSave.isLsdj(String(head, 0x134, 11, Charsets.US_ASCII))) roms += u
                        continue
                    }
                    val kind = when {
                        ext == "lsdsng" || ext == "lsdprj" -> CardKind.SONG.takeIf { size > LsdjSave.NAME + 1 }
                        ext != "sav" && ext != "srm" -> null
                        size == LsdjSave.SIZE.toLong() -> CardKind.SAVE
                        size == LsdjSave.SONG.toLong() -> CardKind.WORKING
                        else -> null
                    } ?: continue
                    val u = android.provider.DocumentsContract.buildDocumentUriUsingTree(tree, id)
                    // Saves are checked for LSDj's marks: "jk" in the header, "rb" in the song.
                    val ok = kind == CardKind.SONG || runCatching { r.openInputStream(u)!!.use { s -> s.readBytes() } }.getOrNull()?.let { b ->
                        if (kind == CardKind.SAVE) LsdjSave.looksLike(b) else LsdjSave.songLooksRight(b) } == true
                    if (ok) out += CardFile(if (path.isEmpty()) name else "$path/$name", u, kind)
                }
            }
            if (depth < 4) dirs.forEach { (id, n) -> walk(id, if (path.isEmpty()) n else "$path/$n", depth + 1) }
        }
        runCatching { walk(android.provider.DocumentsContract.getTreeDocumentId(tree), "", 0) }
        cardRoms = roms
        out
    }
    cardSaves = found
    if (said) { if (found.isEmpty()) { sfx(Sfx.WARNING); message = "No LSDj saves there." } else sfx(Sfx.POP) }
}

/** One of the card's saves on the Songs page; changes go straight back to it. */
fun CamViewModel.openCardSave(u: Uri) = viewModelScope.launch {
    try { openSongsFile(u, withContext(Dispatchers.IO) { bytes(u) }) } catch (e: Exception) { sfx(Sfx.ERROR); message = "Couldn't open it. Is the card still in?" }
}

/** A one-song file on the card as a song: a 32 KB save is named after its file ("(SAV3)" → SAV3). */
suspend fun CamViewModel.cardSong(f: CardFile): LsdjSave.SongFile? = try {
    val b = withContext(Dispatchers.IO) { bytes(f.uri) }
    if (f.kind == CardKind.WORKING) {
        val stem = f.path.substringAfterLast('/').substringBeforeLast('.')
        LsdjSave.SongFile(String(LsdjSave.nameBytes(Regex("\\(([^)]+)\\)").findAll(stem).lastOrNull()?.groupValues?.get(1) ?: stem)).trimEnd('\u0000'), 0, b)
    } else LsdjSave.readFile(b)
} catch (e: Exception) { sfx(Sfx.ERROR); message = e.message ?: "Couldn't open it. Is the card still in?"; null }
fun CamViewModel.saveCardSong(f: CardFile) = viewModelScope.launch { cardSong(f)?.let { saveSong(it) } }
/** Into the save that's open (cartridge, backup or the card's own save). */
fun CamViewModel.addCardSong(f: CardFile) = viewModelScope.launch { cardSong(f)?.let { addSongFiles(listOf(it)) } }
