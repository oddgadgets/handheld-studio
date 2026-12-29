package dev.oddgadgets.handheldstudio

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewModelScope
import dev.oddgadgets.handheldstudio.CamViewModel.Kept
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// [CamViewModel], part of it by subject: 3D photos. What it remembers stays in the class.

/** Keeps it: a file a 3DS can show in Download/Handheld Studio/3D, with its in-between frames; the viewer stays on it. */
fun CamViewModel.keepFresh() = viewModelScope.launch {
    val f = stereoFresh ?: return@launch; stereoFresh = null
    try {
        val uri = withContext(Dispatchers.IO) {
            Storage.saveDownload(ctx, java.io.File(f.uri.path!!).readBytes(), f.name, "3D").also {
                java.io.File(freshDir, betweenName(f)).let { b -> if (b.exists()) b.copyTo(java.io.File(betweenDir, b.name), overwrite = true) } } }
        val kept = StereoFile(f.name, uri, f.date, size = f.size)
        ownStereoFiles = listOf(kept) + ownStereoFiles
        sfx(Sfx.SAVED); showStereo(go = false); stereoOpen = kept
    } catch (e: Exception) { stereoFresh = f; sfx(Sfx.ERROR); message = "Couldn't keep it." }
}
fun CamViewModel.dropFresh() { stereoFresh = null; viewModelScope.launch(Dispatchers.IO) { freshDir.deleteRecursively() } }

internal fun CamViewModel.betweenName(f: StereoFile) = depthKey(f).replace(Regex("[^A-Z0-9_]"), "-")
internal fun CamViewModel.writeBetween(to: java.io.File, l: List<Pair<Float, ByteArray>>) = java.io.DataOutputStream(to.outputStream().buffered()).use { o ->
    o.writeInt(l.size); for ((t, b) in l) { o.writeFloat(t); o.writeInt(b.size); o.write(b) } }
/** [f]'s in-between frames from left to right, each with how far along it is (0..1): the ones taken with it, else worked out from its two [eyes]. */
suspend fun CamViewModel.stereoBetween(f: StereoFile, eyes: Pair<android.graphics.Bitmap, android.graphics.Bitmap>): List<Pair<Float, android.graphics.Bitmap>> = withContext(Dispatchers.IO) { runCatching {
    val from = listOf(freshDir, betweenDir).map { java.io.File(it, betweenName(f)) }.firstOrNull { it.isFile } ?: return@withContext workedOut(f, eyes)
    val l = readBetween(from)
    if (stereoSwapped(f)) l.reversed().map { (t, b) -> 1f - t to b } else l
}.getOrDefault(emptyList()) }
private fun readBetween(from: java.io.File) = java.io.DataInputStream(from.inputStream().buffered()).use { i -> List(i.readInt()) { i.readFloat() to ByteArray(i.readInt()).also(i::readFully) } }
    .mapNotNull { (t, b) -> android.graphics.BitmapFactory.decodeByteArray(b, 0, b.size)?.let { t to it } }

/** The views between a photo's two eyes ([StereoViews]), kept in the cache; none when the eyes don't agree on enough. */
private suspend fun CamViewModel.workedOut(f: StereoFile, eyes: Pair<android.graphics.Bitmap, android.graphics.Bitmap>): List<Pair<Float, android.graphics.Bitmap>> {
    val (l, r) = eyes; val w = l.width; val h = l.height
    val kept = java.io.File(java.io.File(ctx.cacheDir, "stereo-views").apply { mkdirs() }, betweenName(f) + if (stereoSwapped(f)) "-swapped" else "")
    if (kept.isFile) return readBetween(kept)
    val made = withContext(Dispatchers.Default) {
        val ll = luma(l); val rl = luma(r); val (dx, dy) = Stereo.lineUp(ll, rl, w, h, null, null, null)
        val m = StereoViews.match(ll, rl, w, h, dx, dy); coroutineContext.ensureActive()
        if (m.sure < StereoViews.ENOUGH) return@withContext emptyList()
        fun px(b: android.graphics.Bitmap) = IntArray(w * h).also { b.getPixels(it, 0, w, 0, 0, w, h) }
        val lp = px(l); val rp = px(lit(r, lightOf(l, r, dx to dy)))
        listOf(0.25f, 0.5f, 0.75f).map { t -> coroutineContext.ensureActive(); t to android.graphics.Bitmap.createBitmap(StereoViews.view(lp, rp, w, h, m, dy, t), w, h, android.graphics.Bitmap.Config.ARGB_8888) }
    }
    // Whole before it counts, so one cut short isn't read next time.
    val part = java.io.File(kept.path + ".part"); writeBetween(part, made.map { (t, b) -> t to jpeg(b) }); part.renameTo(kept)
    return made
}
fun CamViewModel.turnStereoFollow(on: Boolean) { stereoFollow = on; prefs.edit().putBoolean("stereoFollow", on).apply(); sfx(Sfx.CLICK) }
/**
 * How far apart a 3D video's eyes are as it goes, lined up at [at] (else the middle) on picture [frame]: followed all
 * through with **Follow** on, else measured there once. The last is kept, so an export has what the viewer showed.
 */
internal suspend fun CamViewModel.stereoTrack(f: StereoFile, b: ByteArray, a: StereoVideo.Avi, at: androidx.compose.ui.geometry.Offset?, frame: Int): StereoVideo.Track = withContext(Dispatchers.Default) {
    val key = listOf(f.uri, stereoSwapped(f), at, frame, stereoFollow)
    trackKept?.takeIf { it.first == key }?.let { return@withContext it.second }
    val k = frame.coerceIn(0, maxOf(0, a.frames - 1)); var w = 0; var h = 0
    fun eyes(i: Int): Pair<IntArray, IntArray>? { coroutineContext.ensureActive()
        val l = StereoVideo.frame(b, a, i, 0) ?: return null; val r = StereoVideo.frame(b, a, i, 1) ?: return null
        if (w == 0) { w = l.width; h = l.height }
        return if (l.width != w || l.height != h || r.width != w || r.height != h) null else luma(l) to luma(r) }
    val first = eyes(k) ?: return@withContext StereoVideo.still(0 to 0, at?.x, at?.y)
    val shift = Stereo.align(first.first, first.second, w, h, at?.x, at?.y)
    (if (stereoFollow) StereoVideo.follow(a.frames, a.frameUs, k, at?.x, at?.y, shift, w, h, ::eyes) else StereoVideo.still(shift, at?.x, at?.y))
        .inLight(StereoVideo.frame(b, a, k, 0)?.let { l -> StereoVideo.frame(b, a, k, 1)?.let { r -> lightOf(l, r, shift) } }).also { trackKept = key to it }
}
fun CamViewModel.turnSmoothWiggle(on: Boolean) { smoothWiggle = on; prefs.edit().putBoolean("smoothWiggle", on).apply(); sfx(Sfx.CLICK) }
/**
 * Deletes 3D photos from where they are (the card, the phone); a 3D one on the card takes the flat copy a 3DS keeps
 * next to it (same name, .JPG) along. Ones that can't be deleted (the card was only allowed to be read) stay. The ones gone.
 */
internal suspend fun CamViewModel.removeStereoFiles(files: List<StereoFile>): List<StereoFile> {
    val r = ctx.contentResolver; val tree = stereoTree
    return withContext(Dispatchers.IO) { files.filter { f ->
        val ok = f.uri.scheme == "file" && runCatching { java.io.File(f.uri.path!!).delete() }.getOrDefault(false) ||
            runCatching { android.provider.DocumentsContract.deleteDocument(r, f.uri) }.getOrDefault(false) ||
            runCatching { r.delete(f.uri, null, null) > 0 }.getOrDefault(false)
        if (ok && !f.flat && tree != null) runCatching {
            val id = android.provider.DocumentsContract.getDocumentId(f.uri)
            android.provider.DocumentsContract.deleteDocument(r, android.provider.DocumentsContract.buildDocumentUriUsingTree(tree, id.substringBeforeLast('.') + ".JPG"))
        }
        if (ok) java.io.File(betweenDir, betweenName(f)).delete()
        ok } }
}

internal fun CamViewModel.putStereoBin(m: Map<String, Long>) { stereoBin = m; runCatching { StereoBin.write(stereoBinFile, m) } }
internal fun CamViewModel.stereoPhoto(f: StereoFile, index: Int, cardBinned: Long? = null): CameraSave.Photo {
    val at = if (index >= CameraSave.CARD3D_BASE) cardBinned else stereoBin[f.uri.toString()]; val stem = f.name.substringBeforeLast('.')
    return CameraSave.Photo(index, -1, 0, 0, ByteArray(0), deleted = at != null, empty = false, label = stem, stem = stem, binnedAt = at, stereo = f)
}
/** A 3D photo opened by itself (just taken, or opened as a file), as a photo for the viewer. */
fun CamViewModel.stereoPhotoOf(f: StereoFile): CameraSave.Photo = (stereoPhotos + cardPhotos).firstOrNull { it.stereo?.uri == f.uri } ?: stereoPhoto(f, CameraSave.CARD3D_BASE - 1)
/** A card photo that's in 3D photos already (a copy is the same size to the byte). */
fun CamViewModel.stereoKept(p: CameraSave.Photo): Boolean = p.stereo?.let(::stereoKept) == true
/** Card photos (with the flat copy beside each) as they were before a delete: folder, name, bytes, for Undo. */
internal fun CamViewModel.forgetUndos() { libUndo = null; stereoUndo = null; cardUndo = null }

/** Own 3D photos into the bin (with no bin: gone at once), as Remove does in the Library. */
fun CamViewModel.binStereo(photos: List<CameraSave.Photo>) = viewModelScope.launch {
    val t = photos.filter { it.stereo != null && it.inLibrary && !it.deleted }
    if (t.isEmpty()) return@launch
    val idx = t.map { it.index }.toSet()
    if (binHours == 0) { val gone = dropStereo(t) { i, then -> eraseOut(i, then) }
        if (gone.size == t.size) message = if (t.size == 1) "Gone for good." else "${t.size} photos are gone for good."; return@launch }
    val now = System.currentTimeMillis()
    animateOut(idx, soft = true) { putStereoBin(stereoBin + t.associate { it.stereo!!.uri.toString() to now }) }
    forgetUndos(); stereoUndo = t.map { it.stereo!!.uri.toString() }
    val how = binLabel(binHours).lowercase()
    undoOffer = if (binHours < 0) (if (t.size == 1) "In the bin." else "${t.size} photos in the bin.")
        else if (t.size == 1) "In the bin for $how." else "${t.size} photos in the bin for $how."
}
fun CamViewModel.recoverStereo(photos: List<CameraSave.Photo>) {
    cardBinOf(photos).takeIf { it.isNotEmpty() }?.let { recoverCard(it) }
    unbinStereo(photos.filter { it.inLibrary }.mapNotNull { it.stereo?.uri?.toString() })
}
internal fun CamViewModel.unbinStereo(keys: List<String>) = viewModelScope.launch {
    putStereoBin(stereoBin - keys.toSet())
    revive(stereoPhotos.filter { it.stereo!!.uri.toString() in keys }.map { it.index }.toSet())
}
/** Delete forever: own ones off the phone, out of the bin. */
fun CamViewModel.forgetStereo(photos: List<CameraSave.Photo>) = viewModelScope.launch {
    photos.filter { !it.inLibrary && it.deleted }.takeIf { it.isNotEmpty() }?.let { forgetCard(it) }
    val t = photos.filter { it.stereo != null && (it.inLibrary || !it.deleted) }; if (t.isEmpty()) return@launch
    dropStereo(t) { i, then -> eraseOut(i, then) }
}
/**
 * Deletes [photos]' files first, then plays [out] (the delete animation) on just the ones that went and takes them
 * away: nothing says or shows "deleted" for one that's still there (owner). Returns the files that went.
 */
internal suspend fun CamViewModel.dropStereo(photos: List<CameraSave.Photo>, out: suspend (Set<Int>, suspend () -> Unit) -> Unit): List<StereoFile> {
    val files = photos.mapNotNull { it.stereo }
    val gone = removeStereoFiles(files)
    if (gone.isNotEmpty()) out(photos.filter { it.stereo in gone }.map { it.index }.toSet()) {
        putStereoBin(stereoBin - gone.map { it.uri.toString() }.toSet())
        ownStereoFiles = ownStereoFiles.filter { it !in gone }; cardStereo = cardStereo.filter { it !in gone }
    }
    if (gone.size < files.size) { sfx(Sfx.ERROR); message = if (gone.isEmpty() && files.size == 1) "Couldn't delete it. Pick the SD card again to allow it."
        else "Couldn't delete ${files.size - gone.size}. Pick the SD card again to allow it." }
    return gone
}
internal fun CamViewModel.depthKey(f: StereoFile) = f.name.substringBeforeLast('.').replace(Regex(" \\(\\d+\\)$"), "").uppercase() + "|" + f.size
fun CamViewModel.stereoDepth(f: StereoFile): androidx.compose.ui.geometry.Offset? =
    depths[depthKey(f)]?.let { it % DEPTH_FRAME }?.let { androidx.compose.ui.geometry.Offset(it / 100000 / 10000f, it % 100000 / 10000f) }
/** For a video: the picture the still point was tapped on (owner: pause and tap), 0 for photos and older points. */
fun CamViewModel.stereoDepthFrame(f: StereoFile): Int = ((depths[depthKey(f)] ?: 0L) / DEPTH_FRAME).toInt()
fun CamViewModel.setStereoDepth(f: StereoFile, p: androidx.compose.ui.geometry.Offset?, frame: Int = 0) {
    val k = depthKey(f); val v = p?.let { Math.round(it.x.coerceIn(0f, 1f) * 10000).toLong() * 100000 + Math.round(it.y.coerceIn(0f, 1f) * 10000) + frame.coerceAtLeast(0) * DEPTH_FRAME }
    if (depths[k] == v) return
    depthBefore = depthBefore + (k to depths[k])
    depths = if (v == null) depths - k else depths + (k to v)
    runCatching { StereoBin.write(depthFile, depths) }
}
/** Its eyes are the wrong way round (a pair made elsewhere): **Swap**, kept with its point. */
fun CamViewModel.stereoSwapped(f: StereoFile) = depths[depthKey(f) + "|swap"] == 1L
fun CamViewModel.turnStereoSwap(f: StereoFile) {
    val k = depthKey(f) + "|swap"; depths = if (k in depths) depths - k else depths + (k to 1L); sfx(Sfx.CLICK)
    runCatching { StereoBin.write(depthFile, depths) }
}
fun CamViewModel.canUndoDepth(f: StereoFile) = depthKey(f) in depthBefore
fun CamViewModel.undoDepth(f: StereoFile) {
    val k = depthKey(f); if (k !in depthBefore) return
    val v = depthBefore[k]; depthBefore = depthBefore - k
    depths = if (v == null) depths - k else depths + (k to v); sfx(Sfx.CLICK)
    runCatching { StereoBin.write(depthFile, depths) }
}
fun CamViewModel.pickCardLimit(n: Int) { cardLimit = n; prefs.edit().putInt("cardLimit", n).apply(); sfx(Sfx.CLICK); scanStereo() }
/** What Handheld Studio has itself, newest first: the 3D photos it took (Download/Handheld Studio/3D) and the ones opened in it. */
internal fun CamViewModel.ownStereo(): List<StereoFile> { val taken = Storage.taken3d(ctx).map { (n, u, at, size) -> StereoFile(n, u, at, size = size) }
    return (taken + stereoDir.listFiles().orEmpty().filter { it.isFile && !it.name.startsWith(".") && taken.none { t -> t.size == it.length() } }.map { f ->
        StereoFile(f.name, Uri.fromFile(f), f.lastModified(), flat = !stereoName(f.name), size = f.length()) }).sortedByDescending { it.date } }

/** Whether [f] is what its name says: a broken one isn't kept. */
private fun opens(f: java.io.File): Boolean = when {
    f.name.endsWith(".avi", true) -> StereoVideo.isAvi(f.inputStream().use { s -> ByteArray(16).also { s.read(it) } })
    stereoName(f.name) -> Stereo.eyes(f.readBytes()) != null
    else -> android.graphics.BitmapFactory.Options().run { inJustDecodeBounds = true; android.graphics.BitmapFactory.decodeFile(f.path, this); outWidth > 0 }
}
/** Photos picked one by one: copied into Handheld Studio, so they are still there next time. The same one twice is kept once. */
fun CamViewModel.openStereoFiles(uris: List<Uri>) = viewModelScope.launch {
    val r = ctx.contentResolver
    val got = withContext(Dispatchers.IO) { uris.mapNotNull { u -> runCatching {
        val name = (runCatching { r.query(u, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null } }.getOrNull()
            ?: u.lastPathSegment?.substringAfterLast('/') ?: "Photo").replace(Regex("[/\\\\:]"), "_").trimStart('.').ifEmpty { "Photo" }
        val f = StereoKeep.keep(stereoDir, name) { out -> r.openInputStream(u)!!.use { it.copyTo(out, 65536) } }
        if (opens(f)) f else { f.delete(); null }
    }.getOrNull() } }
    if (got.size < uris.size) { sfx(Sfx.ERROR); message = "Couldn't open ${if (uris.size == 1) "it" else "${uris.size - got.size} of them"}." }
    if (got.isEmpty()) return@launch
    val kept = got.map { f -> StereoFile(f.name, Uri.fromFile(f), f.lastModified(), flat = !stereoName(f.name), size = f.length()) }
    ownStereoFiles = kept + ownStereoFiles.filter { o -> kept.none { it.uri == o.uri } }
    showStereo()
    if (kept.size == 1) kept.first().let { if (it.flat) startConvert(it.uri) else stereoOpen = it }
    // Only a photo a 3DS took brings its theme (the phone's own 3D shots and other pictures don't).
    if (withContext(Dispatchers.IO) { got.any { stereoName(it.name) && ctrMade(it) } }) unlock(IntroStyle.CTR)
}
/** A photo a 3DS took: its camera details say so (the first 64 KB are enough). */
internal fun ctrMade(f: java.io.File): Boolean = runCatching { f.inputStream().use { s ->
    val b = ByteArray(65536); var n = 0
    while (n < b.size) { val r = s.read(b, n, b.size - n); if (r < 0) break; n += r }
    CtrPhoto.fromCtr(b.copyOf(n)) } }.getOrDefault(false)
/**
 * Every `.MPO` in the folder (4 levels down, so DCIM/100NIN03 on a 3DS card), newest first; and the `.JPG`s in a
 * DS camera's folders (`…NIN0x`: DSi and 3DS), except the flat copy a 3DS keeps next to each `.MPO`. Handheld Studio's own
 * ([ownStereo]) come first, without the ones that are on the card too.
 */
fun CamViewModel.scanStereo(said: Boolean = false) = viewModelScope.launch {
    val tree = stereoTree
    var own = withContext(Dispatchers.IO) { ownStereo() }
    // The bin: what's been in it long enough goes for good.
    val bin = withContext(Dispatchers.IO) { StereoBin.read(stereoBinFile) }.filterKeys { k -> own.any { it.uri.toString() == k } }
    val old = bin.filterValues { Library.expired(it, System.currentTimeMillis()) }.keys
    if (old.isNotEmpty()) { val gone = removeStereoFiles(own.filter { it.uri.toString() in old }); own = own.filter { it !in gone } }
    putStereoBin(bin - old)
    if (tree == null) cardGames = emptyList()
    var reached = true; var fromCtr = false
    val found = if (tree == null) emptyList() else withContext(Dispatchers.IO) {
        val r = ctx.contentResolver; val out = ArrayList<StereoFile>(); var seen = 0; val games = ArrayList<Uri>()
        fun walk(doc: String, depth: Int, ds: Boolean) {
            val kids = android.provider.DocumentsContract.buildChildDocumentsUriUsingTree(tree, doc)
            val cols = arrayOf(android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID, android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                android.provider.DocumentsContract.Document.COLUMN_MIME_TYPE, android.provider.DocumentsContract.Document.COLUMN_LAST_MODIFIED,
                android.provider.DocumentsContract.Document.COLUMN_SIZE)
            val dirs = ArrayList<Pair<String, Boolean>>()
            runCatching { r.query(kids, cols, null, null, null) }.getOrNull()?.use { c ->
                while (c.moveToNext() && seen < 8000) {
                    seen++
                    val id = c.getString(0); val name = c.getString(1) ?: continue
                    if (c.getString(2) == android.provider.DocumentsContract.Document.MIME_TYPE_DIR) { if (!name.startsWith(".") && depth < 4) dirs += id to DsFiles.folder(name); continue }
                    val flat = ds && DsFiles.flat(name)
                    if (name.substringAfterLast('.', "").lowercase() in GAME_FILES) games += android.provider.DocumentsContract.buildDocumentUriUsingTree(tree, id)
                    if (DsFiles.photo(name, ds)) { out += StereoFile(name, android.provider.DocumentsContract.buildDocumentUriUsingTree(tree, id), c.getLong(3), flat, if (c.isNull(4)) 0L else c.getLong(4)); if (ds && !flat) fromCtr = true }
                }
            }
            dirs.forEach { (d, nin) -> walk(d, depth + 1, nin) }
        }
        runCatching { walk(android.provider.DocumentsContract.getTreeDocumentId(tree), 0, false) }
        // Out (or not allowed any more): nothing could be listed at all.
        reached = seen > 0 || runCatching { r.query(android.provider.DocumentsContract.buildChildDocumentsUriUsingTree(tree, android.provider.DocumentsContract.getTreeDocumentId(tree)),
            arrayOf(android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID), null, null, null)?.use { true } }.getOrNull() == true
        cardGames = games
        DsFiles.alone(out) { it.name }.sortedWith(compareByDescending<StereoFile> { it.name.substringBeforeLast('.') }.thenByDescending { it.date })
    }
    ownStereoFiles = own
    // The card taken out: what was read stays, as a cartridge's photos do once read.
    cardOut = tree != null && !reached && cardStereo.isNotEmpty()
    val newest = if (cardLimit > 0) found.sortedByDescending { it.date }.take(cardLimit) else found
    if (!cardOut) { if (sdOpen && newest.isNotEmpty()) readCardPhotos(newest) else cardStereo = newest }
    fingerprints(own + cardStereo)
    // 3D photos on the card open their page up, as opening one does.
    if (found.isNotEmpty()) findStereo()
    if (said) message = null
    // A 3DS's card (3D photos or videos in its own folders) brings its theme.
    if (fromCtr) unlock(IntroStyle.CTR)
}
/**
 * Card photos into 3D photos (Handheld Studio's own copies), as Keep does with the cartridge's; ones kept already stay
 * as they are. A 3D photo keeps only its MPO: the flat JPG beside it is the same picture.
 */
fun CamViewModel.keepStereo(files: List<StereoFile>) = viewModelScope.launch {
    val r = ctx.contentResolver
    val got = withContext(Dispatchers.IO) { files.mapNotNull { f -> runCatching { StereoKeep.keep(stereoDir, f.name) { stereoWrite(f, it) } }.getOrNull() } }
    if (got.size < files.size) { sfx(Sfx.ERROR); message = "Couldn't keep ${files.size - got.size}." }
    if (got.isEmpty()) return@launch
    ownStereoFiles = withContext(Dispatchers.IO) { ownStereo() }; fingerprints(ownStereoFiles + cardStereo)
    sfx(Sfx.SAVED); if (got.size == files.size) message = if (got.size == 1) "Kept in 3D photos." else "${got.size} kept in 3D photos."
}
/** Whether [f] is on the picked SD card already. */
fun CamViewModel.onCard(f: StereoFile): Boolean = stereoTree?.let { f.uri.toString().startsWith(it.toString()) } == true
/**
 * Copies 3D photos onto the SD card (the picked tree) where a 3DS shows them: DCIM/nnnNIN03 (the newest such
 * folder, else a new 100NIN03), named HNI_nnnn.MPO after the highest number there, each with its flat HNI_nnnn.JPG.
 * A 3DS only lists photos it could have taken, so others are written as one ([CtrPhoto], [ctrPhoto]). Ones already
 * on it are left.
 */
fun CamViewModel.copyToCard(files: List<StereoFile>, full: Boolean = false) = viewModelScope.launch {
    val tree = stereoTree ?: run { message = "Pick the SD card first."; return@launch }
    val todo = files.filter { !onCard(it) && (!it.flat || it.video) }
    if (todo.isEmpty()) { message = "Already on the card."; return@launch }
    busy = "Copying to the SD card…"
    val n = withContext(Dispatchers.IO) { runCatching {
        val r = ctx.contentResolver
        val cols = arrayOf(android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID, android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME, android.provider.DocumentsContract.Document.COLUMN_MIME_TYPE)
        fun kids(doc: String) = buildList { r.query(android.provider.DocumentsContract.buildChildDocumentsUriUsingTree(tree, doc), cols, null, null, null)?.use { c ->
            while (c.moveToNext()) add(Triple(c.getString(0), c.getString(1) ?: "", c.getString(2) == android.provider.DocumentsContract.Document.MIME_TYPE_DIR)) } }
        fun dir(parent: String, name: String): String = kids(parent).firstOrNull { it.third && it.second.equals(name, true) }?.first
            ?: android.provider.DocumentsContract.getDocumentId(android.provider.DocumentsContract.createDocument(r, android.provider.DocumentsContract.buildDocumentUriUsingTree(tree, parent), android.provider.DocumentsContract.Document.MIME_TYPE_DIR, name)!!)
        val root = android.provider.DocumentsContract.getTreeDocumentId(tree)
        // The card itself, or its DCIM if that's what was picked.
        val dcim = if (root.substringAfterLast('/').substringAfterLast(':').equals("DCIM", true)) root else dir(root, "DCIM")
        val folder = kids(dcim).filter { it.third && DsFiles.folder(it.second) }.maxByOrNull { it.second }?.first ?: dir(dcim, "100NIN03")
        val num = Regex("^HNI_(\\d{4})\\.", RegexOption.IGNORE_CASE)
        var next = (kids(folder).mapNotNull { num.find(it.second)?.groupValues?.get(1)?.toInt() }.maxOrNull() ?: 0) + 1
        // What only the console itself writes is borrowed from a photo it took that's on the card.
        val sample = kids(dcim).filter { it.third && DsFiles.folder(it.second) }.asSequence()
            .flatMap { d -> kids(d.first).filter { num.containsMatchIn(it.second) }.asSequence() }
            .mapNotNull { (id, _, _) -> runCatching { r.openInputStream(android.provider.DocumentsContract.buildDocumentUriUsingTree(tree, id))?.use { s ->
                val head = ByteArray(65536); var n = 0; while (n < head.size) { val k = s.read(head, n, head.size - n); if (k < 0) break; n += k }
                CtrPhoto.sample(head.copyOf(n)) } }.getOrNull() }.firstOrNull()
        fun put(name: String, mime: String, data: ByteArray) = putOnCard(tree, folder, name, data, mime) != null
        var done = 0
        // Each one its own second: a 3DS skips a photo whose time matches one it has (copies of one photo did).
        val used = HashSet<Long>()
        for (f in todo) {
            var t = (if (f.date > 0) f.date else System.currentTimeMillis()) / 1000
            while (!used.add(t)) t++
            if (next > 9999) break
            val bytes = stereoData(f, hold = false) ?: continue
            // A 3DS video goes as it is: it's the 3DS's own file.
            if (f.video) { if (StereoVideo.isAvi(bytes) && put("HNI_%04d.AVI".format(next++), "video/avi", bytes)) done++; continue }
            val depth = stereoDepth(f)
            val photo = if (CtrPhoto.fromCtr(bytes)) CtrPhoto.flatOf(bytes)?.let { flat -> CtrPhoto.Out(bytes.copyOf(), flat.copyOf()).also { o ->
                // A 3DS's own photo keeps its depth unless one was set in Handheld Studio.
                if (depth != null) Stereo.eyes(bytes)?.let { (l, r) -> val lb = android.graphics.BitmapFactory.decodeByteArray(l, 0, l.size); val rb = android.graphics.BitmapFactory.decodeByteArray(r, 0, r.size)
                    val d = CtrPhoto.forShift(Stereo.lineUp(luma(lb), luma(rb), lb.width, lb.height, depth.x, depth.y, ownDepth(bytes, f, stereoSwapped(f))).first, lb.height); CtrPhoto.setDepth(o.mpo, d); CtrPhoto.setDepth(o.jpg, d) }
                // Turned round by Swap: its own depth goes the other way too.
                else if (stereoSwapped(f)) ownDepth(bytes, f, true)?.let { d -> CtrPhoto.setDepth(o.mpo, d); CtrPhoto.setDepth(o.jpg, d) } } }
                else ctrPhoto(bytes, t * 1000, sample, full, depth)
            if (photo == null) continue
            val n = next++
            if (!put("HNI_%04d.MPO".format(n), "application/octet-stream", photo.mpo)) continue
            put("HNI_%04d.JPG".format(n), "image/jpeg", photo.jpg)
            done++
        }
        done
    }.getOrDefault(-1) }
    busy = null
    if (n <= 0) { sfx(Sfx.ERROR); message = "Couldn't write to the card." } else { sfx(Sfx.SAVED); message = if (n == 1) "On the SD card." else "$n photos on the SD card."; scanStereo() }
}
/**
 * [mpo] as a 3DS would have taken it ([CtrPhoto]): each eye fitted into 640 × 480, or 480 × 640 when upright (the
 * two sizes a 3DS was seen to show; filled, a little off the edges rather than black bars), with quarter-size previews; null if it isn't a 3D photo.
 */
internal fun CamViewModel.ctrPhoto(mpo: ByteArray, time: Long, sample: CtrPhoto.Sample?, full: Boolean = false, depth: androidx.compose.ui.geometry.Offset? = null): CtrPhoto.Out? {
    val (l, r) = Stereo.split(mpo) ?: return null
    val left = android.graphics.BitmapFactory.decodeByteArray(l, 0, l.size) ?: return null
    val right = android.graphics.BitmapFactory.decodeByteArray(r, 0, r.size) ?: return null
    fun fit(b: android.graphics.Bitmap, w: Int, h: Int): android.graphics.Bitmap {
        val out = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
        // Filled, the middle kept: both eyes are cut the same, so the depth stays (owner: no borders).
        val k = maxOf(w.toFloat() / b.width, h.toFloat() / b.height); val dw = b.width * k; val dh = b.height * k
        android.graphics.Canvas(out).apply { drawColor(android.graphics.Color.BLACK)
            drawBitmap(b, null, android.graphics.RectF((w - dw) / 2, (h - dh) / 2, (w + dw) / 2, (h + dh) / 2), android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG)) }
        return out
    }
    // Upright ones stay upright at 480 × 640: a 3DS shows those too. Full size keeps the photo's own pixels in the
    // same shape, at most 3024 tall (taller didn't show on a 3DS) and 4032 wide.
    val up = left.height > left.width
    val k = if (!full) 1f else minOf(if (up) left.height / 640f else left.width / 640f, if (up) 3024f / 640f else 4032f / 640f).coerceAtLeast(1f)
    val w = ((if (up) CtrPhoto.H else CtrPhoto.W) * k).toInt() / 8 * 8; val h = ((if (up) CtrPhoto.W else CtrPhoto.H) * k).toInt() / 8 * 8
    val fl = fit(left, w, h); val fr = fit(right, w, h)
    // The previews stay small whatever the size: they go in the EXIF block, which has room for 64 KB.
    val tw = if (up) CtrPhoto.TH else CtrPhoto.TW; val th = if (up) CtrPhoto.TW else CtrPhoto.TH
    // The depth for the 3DS: the point set in Handheld Studio (else the middle) put on the screen, measured at the 3DS's size.
    val sl = fit(fl, w / k.toInt().coerceAtLeast(1), h / k.toInt().coerceAtLeast(1)); val sr = fit(fr, sl.width, sl.height)
    val shift = Stereo.align(luma(sl), luma(sr), sl.width, sl.height, depth?.x, depth?.y).first
    return CtrPhoto.build(jpeg(fl, 92), jpeg(fr, 92), jpeg(fit(fl, tw, th), 80), jpeg(fit(fr, tw, th), 80),
        CtrPhoto.date(if (time > 0) time else System.currentTimeMillis()), sample, w, h)
        .also { o -> val d = CtrPhoto.forShift(shift, sl.height); CtrPhoto.setDepth(o.mpo, d); CtrPhoto.setDepth(o.jpg, d) }
}
/**
 * A 3D video made into what plays elsewhere ([StereoVideo]): side by side for VR (`_SBS_LR.mp4`), red / cyan (MP4,
 * lined up on the photo's depth) or a wiggle GIF; saved to Movies / Pictures Handheld Studio/3D, or shared. Through [job],
 * so it has the busy line and bar and goes on with the screen off.
 */
/** [at] / [atFrame]: the still point as the viewer shows it (saved or not). */
fun CamViewModel.exportVideo(f: StereoFile, layout: Stereo.Layout?, share: Boolean = false, at: androidx.compose.ui.geometry.Offset? = stereoDepth(f), atFrame: Int = stereoDepthFrame(f)) = viewModelScope.launch {
    val kind = layout
    if (busy != null) return@launch
    val b = stereoData(f) ?: run { sfx(Sfx.ERROR); message = cantOpen(f); return@launch }
    val a = StereoVideo.parse(b) ?: run { sfx(Sfx.ERROR); message = "Not a 3D video."; return@launch }
    val stem = f.name.substringBeforeLast('.')
    var made: Pair<java.io.File, String>? = null
    val clip = kind == null && clips
    job(if (kind == null && !clip) "Making the GIF…" else "Making the video…") { runCatching { withContext(Dispatchers.Default) {
        val depth = stereoTrack(f, b, a, at, atFrame)
        val dir = Storage.shareDir(ctx)
        made = if (clip) java.io.File(dir, "$stem-wiggle.mp4").also { StereoVideo.wiggleMp4(b, a, depth, wiggleMs, it) { p -> progress = p } } to "video/mp4"
            else if (kind == null) java.io.File(dir, "$stem-wiggle.gif").also { it.writeBytes(StereoVideo.gif(b, a, depth, wiggleMs)) } to "image/gif"
            else java.io.File(dir, Stereo.fileName(kind, stem, glasses, "mp4")).also { StereoVideo.mp4(b, a, kind, glasses, depth, it, crossDots) { p -> progress = p } } to "video/mp4"
    } }.onFailure { sfx(Sfx.ERROR); message = "Couldn't make it." } }
    val (file, mime) = made ?: return@launch
    if (share) { shareFile = Storage.uriOf(ctx, file) to mime; return@launch }
    runCatching { withContext(Dispatchers.IO) { Storage.saveImage(ctx, file.readBytes(), file.name, mime, "3D") } }
        .onSuccess { sfx(Sfx.SAVED); message = "Saved to ${if (mime.startsWith("video")) "Movies" else "Pictures"}/Handheld Studio/3D." }
        .onFailure { sfx(Sfx.ERROR); message = "Couldn't save it." }
}
/** The two eyes of an MPO, decoded (left, right), or null with a message. */
suspend fun CamViewModel.stereoPair(f: StereoFile): Pair<android.graphics.Bitmap, android.graphics.Bitmap>? = withContext(Dispatchers.IO) {
    val bytes = stereoData(f) ?: run { withContext(Dispatchers.Main) { sfx(Sfx.ERROR); message = cantOpen(f) }; return@withContext null }
    val pair = bytes?.let(Stereo::eyes)
    val l = pair?.first?.let { android.graphics.BitmapFactory.decodeByteArray(it, 0, it.size) }
    val r = pair?.second?.let { android.graphics.BitmapFactory.decodeByteArray(it, 0, it.size) }
    if (l == null || r == null || l.width != r.width || l.height != r.height) { withContext(Dispatchers.Main) { sfx(Sfx.ERROR); message = "Not a 3D photo." }; null } else l to r
}
/**
 * A 3D file's bytes, as everything reads it: viewer, tiles, exports, save, share, keep, the SD card. With **Swap**
 * on ([stereoSwapped]) its eyes come the other way round, so all of those follow ([swap] false: the file as it is).
 */
suspend fun CamViewModel.stereoData(f: StereoFile, hold: Boolean = true, swap: Boolean = true): ByteArray? {
    val turn = swap && !f.flat && stereoSwapped(f); val key = f.uri.toString() + if (turn) "|swap" else ""
    return stereoHeld.get(key) ?: withContext(Dispatchers.IO) {
        ((binFile(f) ?: cardCopy(f).takeIf { it.exists() })?.let { c -> runCatching { c.readBytes() }.getOrNull() }
            ?: runCatching { ctx.contentResolver.openInputStream(f.uri)!!.use { it.readBytes() } }.getOrNull())
            ?.let { if (turn) Stereo.swapped(it) ?: it else it }?.also { if (hold) stereoHeld.put(key, it) } }
}
/** The same, written to [out] piece by piece: a long video needn't fit in memory (turned round, it must). */
internal fun CamViewModel.stereoWrite(f: StereoFile, out: java.io.OutputStream, swap: Boolean = true) =
    ((binFile(f) ?: cardCopy(f).takeIf { it.exists() })?.inputStream() ?: ctx.contentResolver.openInputStream(f.uri)!!).use { s ->
        if (swap && !f.flat && stereoSwapped(f)) { val b = s.readBytes(); out.write(Stereo.swapped(b) ?: b) } else { s.copyTo(out, 65536); Unit } }
/** Why a 3D file can't be opened. */
internal fun cantOpen(f: StereoFile) = if (f.video && f.size > Runtime.getRuntime().maxMemory() / 3) "That video is too long." else "Can't read it. Is the SD card still in?"
