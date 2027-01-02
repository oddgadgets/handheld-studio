package dev.oddgadgets.handheldstudio

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewModelScope
import dev.oddgadgets.handheldstudio.CamViewModel.Companion.PRINT_GRAYS
import dev.oddgadgets.handheldstudio.CamViewModel.Kept
import dev.oddgadgets.handheldstudio.CamViewModel.LiveRead
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// [CamViewModel], part of it by subject: opening, saving and sharing files. What it remembers stays in the class.

/** What a file has to go around photos, when it's a game or a Super Game Boy; null for anything else. */
internal suspend fun CamViewModel.framesIn(data: ByteArray): Kept? {
    if (SuperBorders.model(data) != 0) {
        val had = kept.map { it.id }.toSet()
        val l = withContext(Dispatchers.Default) { SuperBorders.find(data) }.map { keepFrame(it.name, Bitmap.createBitmap(it.picture, SgbBorder.W, SgbBorder.H, Bitmap.Config.ARGB_8888), around = true) }
        if (l.isEmpty()) throw java.io.IOException("Couldn't find borders in that Super Game Boy.")
        return Kept(l, l.filter { it.id !in had })
    }
    val h = data.takeIf { it.size >= 0x8000 && it.size % 0x4000 == 0 }?.let { SgbBorder.Header(it) }?.takeIf { it.game } ?: return null
    return framesOf(h) { n -> data.copyOfRange((n * 0x4000).mod(data.size), (n * 0x4000).mod(data.size) + 0x4000) }
}
/** A Game Boy Player disc image's borders; null when [uri] isn't a disc image. Read in place: they can be 1.4 GB. */
internal suspend fun CamViewModel.playerIn(uri: Uri): Kept? = withContext(Dispatchers.IO) {
    pieces(uri) { read ->
        if (!PlayerBorders.isDisc(read.read(0, 0x40))) return@withContext null
        val had = kept.map { it.id }.toSet()
        val l = PlayerBorders.find(read).map { keepFrame("Player ${it.name}", Bitmap.createBitmap(it.picture, PlayerBorders.W, PlayerBorders.H, Bitmap.Config.ARGB_8888), around = true, player = true) }
        if (l.isEmpty()) throw java.io.IOException("Couldn't find Game Boy Player borders on that disc.")
        Kept(l, l.filter { it.id !in had })
    }
}
/** [uri] read in pieces, from anywhere in it, without taking all of it in. */
internal inline fun <T> CamViewModel.pieces(uri: Uri, use: (PlayerBorders.Reader) -> T): T? = ctx.contentResolver.openFileDescriptor(uri, "r")?.use { fd ->
    java.io.FileInputStream(fd.fileDescriptor).channel.use { ch ->
        use(PlayerBorders.Reader { at, n -> val b = java.nio.ByteBuffer.allocate(n); var p = at; while (b.hasRemaining()) { val k = ch.read(b, p); if (k <= 0) break; p += k }; b.array() }) } }
/** A whole file, up to 64 MB (the biggest game is 32): a film picked by accident must not take all memory. */
internal suspend fun CamViewModel.bytes(uri: Uri): ByteArray = withContext(Dispatchers.IO) { ctx.contentResolver.openInputStream(uri)!!.use { readUpTo(it, 64 shl 20) } }
/** [short]: only that many, however much there is. */
internal fun readUpTo(s: java.io.InputStream, most: Int, short: Boolean = false): ByteArray { val o = java.io.ByteArrayOutputStream(); val b = ByteArray(65536)
    while (true) { val k = s.read(b); if (k < 0) return o.toByteArray(); if (o.size() + k > most) if (short) return o.toByteArray() + b.copyOf(most - o.size()) else throw java.io.IOException("That file is too big."); o.write(b, 0, k) } }
/** A changed save back into its file; the byte a Pocket has before it stays. */
internal fun CamViewModel.writeSave(uri: Uri, data: ByteArray) {
    val first = runCatching { ctx.contentResolver.openInputStream(uri)!!.use { readUpTo(it, data.size + 2, short = true) } }.getOrNull()?.takeIf { it.size == data.size + 1 && PocketCard.ahead(it.size.toLong()) }?.get(0)
    // Synced, or a card taken out right after has an empty one.
    ctx.contentResolver.openFileDescriptor(uri, "wt")!!.use { fd -> java.io.FileOutputStream(fd.fileDescriptor).run { first?.let { write(it.toInt()) }; write(data); flush() }; runCatching { fd.fileDescriptor.sync() } }
}
/** Borders and frames out of several files at once. */
fun CamViewModel.openGames(uris: List<Uri>, fromCard: Boolean = false) {
    if (uris.size == 1 && !fromCard) { openSaveFile(uris[0]); return }
    if (uris.isEmpty() || busy != null) return
    viewModelScope.launch {
        val all = ArrayList<KeptFrame>(); val new = ArrayList<KeptFrame>(); var bare = 0; var paint = false; var cube = false; val gens = LinkedHashSet<IntroStyle>()
        try {
            uris.forEachIndexed { i, u ->
                busy = "Getting borders… ${i + 1} of ${uris.size}"
                val k = try { playerIn(u) ?: bytes(u).let { d -> if (MarioPaint.isGame(d) && keepPaint(d)) { paint = true; return@forEachIndexed }; if (keepCube(d)) { cube = true; gens += IntroStyle.GBP; return@forEachIndexed }; Consoles.of(d)?.let { gens += it }; framesIn(d) } } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { null }
                if (k == null) bare++ else { all += k.all; new += k.new }
            }
        } finally { busy = null }
        gens.sortedBy { it.ordinal }.forEach { unlock(it) }
        if (all.isEmpty() && paint) showPaint(had = false) else if (all.isEmpty() && cube) { sfx(Sfx.SAVED); message = "GameCube font added." } else if (all.isEmpty()) { if (gens.all { it in unlocked }) { sfx(Sfx.ERROR) }; message = "No borders or frames in those files." } else framesKept(Kept(all.distinct(), new.distinct()), null, bare)
    }
}

/** Files from another app: 3D ones (several at once) to 3D photos, anything else as Open a backup… takes it. */
fun CamViewModel.openShared(uris: List<Uri>) = viewModelScope.launch {
    val names = uris.map { fileName(it).orEmpty() }
    val three = uris.filterIndexed { i, _ -> stereoName(names[i]) || Regex("^HNI_\\d{4}\\.JPG$", RegexOption.IGNORE_CASE).matches(names[i]) }
    // A .zip of them (as several are shared), unpacked.
    val zips = uris.filterIndexed { i, _ -> names[i].endsWith(".zip", true) }
    val unzipped = withContext(Dispatchers.IO) { zips.flatMap { u -> runCatching { unzipStereo(u) }.getOrDefault(emptyList()) } }
    // Both eyes as two files (a homebrew 3DS's screenshots, or left and right), or in one HEIC (a phone's spatial photo).
    val pairs = StereoImport.pairs(names); val ofPairs = pairs.flatMap { listOf(uris[it.first], uris[it.second]) }.toSet()
    val spatial = uris.filterIndexed { i, _ -> Regex("\\.hei[cf]$", RegexOption.IGNORE_CASE).containsMatchIn(names[i]) }
    val made = LinkedHashMap<Uri, Uri>()
    if (pairs.isNotEmpty() || spatial.isNotEmpty()) withContext(Dispatchers.IO) {
        for ((l, r) in pairs) madeStereo(StereoImport.pairName(names[l])) { picture(uris[l]) to picture(uris[r]) }?.let { made[uris[l]] = it }
        for (u in spatial) madeStereo(names[uris.indexOf(u)].substringBeforeLast('.')) { heicEyes(u) }?.let { made[u] = it }
    }
    if (three.isNotEmpty() || unzipped.isNotEmpty() || made.isNotEmpty()) openStereoFiles(three + unzipped + made.values)
    // 3D TV and VR pictures and videos: by their names, or a picture by its shape; a video that doesn't say is asked about.
    val rest = uris.indices.filter { uris[it] !in three && uris[it] !in zips && uris[it] !in made && uris[it] !in ofPairs && !(pairs.isNotEmpty() && StereoImport.lumaExtra(names[it])) }
    val asked = ArrayList<Triple<Uri, String, StereoImport.Split?>>(); var other: Uri? = null
    for (i in rest) { val n = names[i]; val u = uris[i]
        val split = StereoImport.splitOf(n) ?: withContext(Dispatchers.IO) { runCatching { stereoLayout(u, n) }.getOrNull() }
        // Asked every time, with what it looks like picked: a guess can be wrong. An ordinary picture opens as before.
        when {
            StereoImport.isVideo(n) || split != null && StereoImport.isPicture(n) -> asked += Triple(u, n, split)
            else -> if (other == null) other = u
        }
    }
    if (asked.isNotEmpty()) importAsk = asked
    if (three.isEmpty() && unzipped.isEmpty() && made.isEmpty() && asked.isEmpty()) (other ?: zips.firstOrNull())?.let { u ->
        // An ordinary picture becomes a photo in the library, as Add a picture… does it.
        if (StereoImport.isPicture(fileName(u).orEmpty()) || fileName(u).orEmpty().endsWith(".gif", true) || ctx.contentResolver.getType(u).orEmpty().startsWith("image/")) { wantPage = Page.LIBRARY; startConvert(u) } else openSaveFile(u) }
}
private fun CamViewModel.picture(u: Uri): android.graphics.Bitmap = readPicture(u)
/** The two pictures of a phone's spatial photo ([HeicPair]), or null for an ordinary HEIC. */
private fun CamViewModel.heicEyes(u: Uri): Pair<android.graphics.Bitmap, android.graphics.Bitmap>? {
    // The list of pictures is at the start; a whole one can be many MB.
    val head = ctx.contentResolver.openInputStream(u)!!.use { st -> val b = ByteArray(1 shl 20); var n = 0; while (n < b.size) { val k = st.read(b, n, b.size - n); if (k < 0) break; n += k }; b.copyOf(n) }
    val (l, r) = HeicPair.indexes(head) ?: return null
    return android.media.MediaMetadataRetriever().run { try { setDataSource(ctx, u); getImageAtIndex(l)!! to getImageAtIndex(r)!! } finally { release() } }
}
/** Two pictures of the same size as a 3D photo file called [stem], or null when they aren't there or don't fit. */
private fun CamViewModel.madeStereo(stem: String, eyes: () -> Pair<android.graphics.Bitmap, android.graphics.Bitmap>?): Uri? = runCatching {
    val (l, r) = eyes() ?: return null
    if (l.width != r.width || l.height != r.height) return null
    Uri.fromFile(java.io.File(java.io.File(ctx.cacheDir, "import").apply { mkdirs() }, "${stem.replace(Regex("[/\\\\:]"), "_").trimStart('.').ifEmpty { "3D" }}.MPO").apply { writeBytes(Stereo.mpo(jpeg(l), jpeg(r))) })
}.getOrNull()
/** Where a picture's or video's eyes are, by its shape or by two halves alike (a video by its picture a second in). */
internal fun CamViewModel.stereoLayout(u: Uri, n: String): StereoImport.Split? {
    val b: android.graphics.Bitmap = when {
        StereoImport.isPicture(n) -> {
            val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            ctx.contentResolver.openInputStream(u)!!.use { android.graphics.BitmapFactory.decodeStream(it, null, o) }
            // Striped (interlaced) ones: a piece from the middle at full size.
            runCatching { ctx.contentResolver.openInputStream(u)!!.use { st ->
                val rd = if (android.os.Build.VERSION.SDK_INT >= 31) android.graphics.BitmapRegionDecoder.newInstance(st) else @Suppress("DEPRECATION") android.graphics.BitmapRegionDecoder.newInstance(st, false)
                val cw = minOf(256, o.outWidth); val ch = minOf(256, o.outHeight)
                rd!!.decodeRegion(android.graphics.Rect((o.outWidth - cw) / 2, (o.outHeight - ch) / 2, (o.outWidth + cw) / 2, (o.outHeight + ch) / 2), null).also { rd.recycle() } }
            }.getOrNull().let { c ->
                // Some phones can't cut a piece out: then the whole, at full size, when it isn't huge.
                val whole = c ?: if (o.outWidth * o.outHeight <= 4_000_000) ctx.contentResolver.openInputStream(u)!!.use { android.graphics.BitmapFactory.decodeStream(it) } else null
                whole?.let { StereoImport.interlaced(luma(it), it.width, it.height)?.let { s -> return s } } }
            o.inJustDecodeBounds = false; o.inSampleSize = (o.outWidth / 256).coerceAtLeast(1)
            ctx.contentResolver.openInputStream(u)!!.use { android.graphics.BitmapFactory.decodeStream(it, null, o) } ?: return null
        }
        StereoImport.isVideo(n) -> android.media.MediaMetadataRetriever().run { try { setDataSource(ctx, u); getScaledFrameAtTime(1_000_000, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 256, 256) } finally { release() } } ?: return null
        else -> return null
    }
    StereoImport.splitByLook(luma(b), b.width, b.height)?.let { return it }
    val px = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
    return if (StereoImport.isRedCyan(px)) StereoImport.Split.GLASSES else null
}
/** A small picture of [u] (a video's a second in) for the make-3D question's wiggle. */
internal suspend fun CamViewModel.importPreview(u: Uri, n: String): android.graphics.Bitmap? = withContext(Dispatchers.IO) { runCatching {
    if (StereoImport.isVideo(n)) android.media.MediaMetadataRetriever().run { try { setDataSource(ctx, u); getScaledFrameAtTime(1_000_000, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 960, 960) } finally { release() } }
    else { val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        ctx.contentResolver.openInputStream(u)!!.use { android.graphics.BitmapFactory.decodeStream(it, null, o) }
        // Striped ones must keep every column and row: only shrunk when far too big to show.
        o.inJustDecodeBounds = false; o.inSampleSize = if (o.outWidth > 2400) 2 else 1
        ctx.contentResolver.openInputStream(u)!!.use { android.graphics.BitmapFactory.decodeStream(it, null, o) } }
}.getOrNull() }
/** The 3D photos and videos in a shared `.zip`, kept as files Handheld Studio can open. */
internal fun CamViewModel.unzipStereo(u: Uri): List<Uri> {
    val dir = java.io.File(ctx.cacheDir, "unzip").apply { deleteRecursively(); mkdirs() }; val out = ArrayList<Uri>()
    java.util.zip.ZipInputStream(ctx.contentResolver.openInputStream(u)!!.buffered()).use { z ->
        while (true) { val e = z.nextEntry ?: break
            val name = e.name.substringAfterLast('/').replace(Regex("[\\\\:]"), "_").trimStart('.')
            if (e.isDirectory || !(stereoName(name) || Regex(".*_top(_right)?\\.bmp$", RegexOption.IGNORE_CASE).matches(name) || Regex("^HNI_\\d{4}\\.JPG$", RegexOption.IGNORE_CASE).matches(name))) continue
            val f = java.io.File(dir, name); f.outputStream().use { z.copyTo(it) }; out += Uri.fromFile(f) }
    }
    val names = out.map { it.lastPathSegment.orEmpty() }; val pairs = StereoImport.pairs(names)
    return out.filterIndexed { i, _ -> !names[i].endsWith(".bmp", true) } +
        pairs.mapNotNull { (l, r) -> madeStereo(StereoImport.pairName(names[l])) { picture(out[l]) to picture(out[r]) } }
}
/** [u] ([name], eyes as [split]) made into a 3DS photo or video and opened with the 3D photos. */
internal fun CamViewModel.importStereo(u: Uri, name: String, split: StereoImport.Split) = viewModelScope.launch {
    val stem = name.substringBeforeLast('.').ifEmpty { "3D" }
    val video = StereoImport.isVideo(name)
    var made: java.io.File? = null
    job(if (video) "Making a 3DS video…" else "Making a 3D photo…") {
        made = withContext(Dispatchers.IO) {
            val dir = java.io.File(ctx.cacheDir, "import").apply { mkdirs() }
            if (video) java.io.File(dir, "$stem.AVI").takeIf { StereoImport.video(ctx, u, split, it) { p -> progress = p } }
            else ctx.contentResolver.openInputStream(u)?.use { it.readBytes() }?.let { StereoImport.photo(it, split) }?.let { java.io.File(dir, "$stem.MPO").apply { writeBytes(it) } }
        }
    }
    val f = made
    if (f == null) { sfx(Sfx.ERROR); message = "Couldn't make it 3D." } else openStereoFiles(listOf(Uri.fromFile(f)))
}
fun CamViewModel.openSaveFile(uri: Uri) = viewModelScope.launch {
    withContext(Dispatchers.IO) { runCatching { ctx.contentResolver.openInputStream(uri)?.use(AppBackup::about) }.getOrNull() }?.let { restoreAsk = uri to it; return@launch }
    if (dsPhoto(uri, flat = true)) return@launch
    // A backup takes the Cartridge page over from an open SD card.
    sdOpen = false
    try {
        if (busy == null) {
            busy = "Getting the borders…"
            val disc = try { playerIn(uri) } finally { busy = null }
            if (disc != null) { framesKept(disc, "Game Boy Player"); return@launch }
        }
        val data = PocketCard.plain(bytes(uri))
        MarioPaint.read(data)?.let { paintOpened = uri; bringPaint(listOf(stem(uri) to it)); return@launch }
        if (MarioPaint.isGame(data)) { openPaint(data); return@launch }
        // A GameCube's BIOS: its font, and the look it's for.
        if (openCube(data)) { unlock(IntroStyle.GBP); return@launch }
        songsIn(uri, data)?.let { bringSongs(it); return@launch }
        if (LsdjSave.looksLike(data)) { openSongsFile(uri, data); return@launch }
        if (LsdjPlayer.isLsdjRom(data)) { keepLsdjRom(data); return@launch }
        if (data.size >= LsdjSave.SONG && LsdjRescue.repair(data) != null) { openSongsFile(uri, data); return@launch }
        // A song file: kept in Handheld Studio (or into the open save), shown on the Songs page.
        if (fileName(uri)?.substringAfterLast('.')?.lowercase() in setOf("lsdsng", "lsdprj")) {
            if (songsOn) wantPage = Page.SONGS
            addSongs(listOf(uri)); return@launch
        }
        if (GbPrinterWeb.looksLike(data)) { bringPrinterWeb(data); return@launch }
        // An Advance game: only what it unlocks.
        if (Consoles.advance(data)) { if (IntroStyle.GBA in unlocked) message = "No borders or frames in that game."; unlock(IntroStyle.GBA); return@launch }
        // A game's file: its Super Game Boy borders and frames.
        val game = SuperBorders.model(data) != 0 || data.size >= 0x8000 && data.size % 0x4000 == 0 && SgbBorder.Header(data).game
        if (game) {
            if (busy != null) return@launch
            busy = "Getting the border…"
            val got = try { framesIn(data) } finally { busy = null }
            Consoles.of(data)?.let { unlock(it) }
            if (got != null) framesKept(got, if (SuperBorders.model(data) != 0) "Super Game Boy" else gameName(SgbBorder.Header(data)))
            else message = "No borders or frames in that game."
            return@launch
        }
        // Anything else (a log, a picture, a cut-off file) gets a plain message, not a parser error.
        val s = data.takeIf { it.size >= CameraSave.SAVE_SIZE }?.let { runCatching { CameraSave(it) }.getOrNull() }?.takeIf { it.real }
            ?: run { sfx(Sfx.ERROR); message = "That's not a Game Boy Camera backup."; return@launch }
        showBackup(s, data, uri, "Opened from file")
    } catch (e: Exception) { sfx(Sfx.ERROR); message = why(e) }
}

/** A backup's photos on the Cartridge page, played in like a read: [uri] is where edits are written back (none: a new file). */
internal suspend fun CamViewModel.showBackup(s: CameraSave, data: ByteArray, uri: Uri?, source: String) {
        fileCart = FileCart(data.copyOf().copyOf(CameraSave.SAVE_SIZE)); backupUri = uri; backupChanged = false
        // Its photos are on the Cartridge page: go there first, so they're seen coming in.
        wantPage = Page.ALBUM
        for (n in 0 until 20) { kotlinx.coroutines.delay(50); if (wantPage == null && pageTurn == null && pageSwap == null) break }
        // Plays in like a read: the album's photos one after another with the backup's load-in effect.
        val effect = when (val n = backupEffectNow) { -1 -> loadEffect; -2 -> null; else -> LoadEffect.entries.getOrNull(n) ?: loadEffect }
        val inOrder = s.photos.filter { !it.deleted }.sortedBy { it.index }
        if (gbMode && effect != null && inOrder.isNotEmpty()) {
            readSeed = System.nanoTime(); quietLoad = false; loadingBackup = effect
            val r = LiveRead(inOrder.size); live = r
            try {
                for (p in inOrder) { r.add(p); kotlinx.coroutines.delay(90) }
                settleIn()
            } finally { if (live === r) live = null; loadingBackup = null; openFrom = null }
        }
        letGo(); save = s
        saveSource = source
        sfx(Sfx.SHUTTER)
}

/**
 * Made-up photos to try the app with, no reader or backup needed: a few drawn scenes opened like a backup (edits
 * stay in memory until Save backup writes them as a new file). Nothing of anyone's, nothing from a game.
 */
fun CamViewModel.openSample() = viewModelScope.launch {
    if (busy != null) return@launch
    try {
        val data = withContext(Dispatchers.Default) { SamplePhotos.save() }
        showBackup(CameraSave(data), data, null, "Sample photos")
    } catch (e: Exception) { sfx(Sfx.ERROR); message = why(e) }
}

/** Everything in Handheld Studio as one file in Download, where it stays when the app goes. */
fun CamViewModel.backUpAll() = viewModelScope.launch {
    if (busy != null) return@launch
    busy = "Backing up Handheld Studio…"; progress = 0f
    try {
        withContext(Dispatchers.IO) { Storage.saveDownload(ctx, "Handheld-Studio-backup-${Storage.stamp()}.zip", "application/zip") { out ->
            AppBackup.write(ctx.filesDir, prefs.all, out) { progress = it } } }
        playSave(SaveFx.Kind.BACKUP)
        sfx(Sfx.SAVED); message = "Backup saved to Download/Handheld Studio."
    } catch (e: Exception) { sfx(Sfx.ERROR); message = why(e) } finally { busy = null; progress = null }
}
/** [uri]'s photos, borders, songs and the rest put back next to what's here, [settings] too if wanted; then the app starts again. */
internal fun CamViewModel.restoreAll(uri: Uri, settings: Boolean) = viewModelScope.launch {
    restoreAsk = null
    if (busy != null) { sfx(Sfx.ERROR); message = "Wait until it's done, then try again."; return@launch }
    busy = "Putting everything back…"
    try {
        withContext(Dispatchers.IO) {
            val (done, put) = ctx.contentResolver.openInputStream(uri)!!.use { AppBackup.restore(it, java.io.File(ctx.cacheDir, "restore"), ctx.filesDir, prefs.all, settings) }
            val e = prefs.edit()
            for ((k, v) in put) when (v) { is Boolean -> e.putBoolean(k, v); is Int -> e.putInt(k, v); is Long -> e.putLong(k, v); is Float -> e.putFloat(k, v)
                is String -> e.putString(k, v); is Set<*> -> e.putStringSet(k, v.map { "$it" }.toSet()) }
            val what = holds(done.photos, done.frames, done.songs, done.three)
            e.putString("restored", if (what.isEmpty()) "All of it was here already." else "Put back $what.")
            // Written before the app goes: apply() would be too late.
            e.commit()
        }
        restart()
    } catch (e: Exception) { sfx(Sfx.ERROR); message = why(e) } finally { busy = null }
}
/** "12 photos, 1 border and 3 songs": what a backup holds or brought in. */
internal fun holds(photos: Int, frames: Int, songs: Int, three: Int): String {
    val l = listOf(photos to "photo", frames to "frame or border", songs to "song", three to "3D photo").filter { it.first > 0 }.map { (n, s) -> if (n == 1) "1 $s" else if (s.startsWith("frame")) "$n frames and borders" else "$n ${s}s" }
    return if (l.size < 2) l.joinToString() else l.dropLast(1).joinToString() + " and " + l.last()
}

fun CamViewModel.exportSav() = viewModelScope.launch {
    val s = save ?: return@launch
    try {
        withContext(Dispatchers.IO) { Storage.saveSav(ctx, s.data, "GBCamera-${Storage.stamp()}") }
        playSave(SaveFx.Kind.BACKUP)
        sfx(Sfx.SAVED); message = "Backup saved to Download/Handheld Studio."
    } catch (e: Exception) { sfx(Sfx.ERROR); message = why(e) }
}

/** The size picked, or as much of it as fits in memory (a contact sheet at its biggest doesn't). */
internal fun fitScale(w: Int, h: Int, scale: Int) = generateSequence(scale) { it - 1 }.first { it <= 1 || w.toLong() * h * it * it <= 24_000_000L }

fun CamViewModel.exportBitmap(photo: CameraSave.Photo, turn: Int = turnOf(photo), shaped: Boolean = true): Bitmap = photo.stereo?.let { f ->
    // A photo file is its own picture: no palette, frame or size.
    val b = java.io.ByteArrayOutputStream().also { stereoWrite(f, it) }.toByteArray(); BitmapFactory.decodeByteArray(b, 0, b.size) ?: error("Couldn't read ${f.name}.") } ?: framed(photo, scale = fitScale(photo.width, photo.height, scale), lcd = lcd).let { b ->
    (if (shaped) shape else ExportShape.AS_IS).pad(if (turn == 0) b else Bitmap.createBitmap(b, 0, 0, b.width, b.height, android.graphics.Matrix().apply { postRotate(turn * 90f) }, false)) }

/** Quarter turns clockwise [p] is saved, shared and shown with (**Rotate**); an animation's are its first picture's. Prints stay as they are. */
fun CamViewModel.turnOf(p: CameraSave.Photo): Int = if (turns.isEmpty() || p.stereo != null) 0 else turns[p.stills[0].pixels.contentHashCode()] ?: 0
fun CamViewModel.turnPhoto(p: CameraSave.Photo) { setTurn(p, (turnOf(p) + 1) % 4); sfx(Sfx.CLICK) }
internal fun CamViewModel.setTurn(p: CameraSave.Photo, n: Int) {
    val k = p.stills[0].pixels.contentHashCode()
    turns = if (n == 0) turns - k else turns + (k to n)
    prefs.edit().putStringSet("turns", turns.map { (a, b) -> "$a:$b" }.toSet()).apply()
}

/**
 * Where the photo itself sits in [exportBitmap] (fractions of its width and height): drawn once all dark and once
 * all light, without the screen look, and whatever changed is the photo. For the viewer to grow out of the tile from
 * the photo, its frame or border unfolding round it.
 */
fun CamViewModel.photoWindow(p: CameraSave.Photo): android.graphics.RectF = runCatching {
    fun plain(v: Byte) = CameraSave.Photo(p.index, p.slot, p.width, p.height, ByteArray(p.width * p.height) { v }, false, false)
    val a = framed(plain(0)); val b = framed(plain(3))
    var l = a.width; var t = a.height; var r = -1; var bt = -1
    for (y in 0 until a.height) for (x in 0 until a.width) if (a.getPixel(x, y) != b.getPixel(x, y)) { if (x < l) l = x; if (x > r) r = x; if (y < t) t = y; if (y > bt) bt = y }
    var w = if (r < 0) android.graphics.RectF(0f, 0f, 1f, 1f)
    else android.graphics.RectF(l.toFloat() / a.width, t.toFloat() / a.height, (r + 1f) / a.width, (bt + 1f) / a.height)
    repeat(turnOf(p)) { w = android.graphics.RectF(1f - w.bottom, w.left, 1f - w.top, w.right) }
    // In its shape ([ExportShape]): the picture sits in the middle of a bigger one.
    val (aw, ah) = if (turnOf(p) % 2 == 0) a.width to a.height else a.height to a.width
    val (cw, ch) = shape.size(aw, ah); val ox = (cw - aw) / 2f; val oy = (ch - ah) / 2f
    if (cw != aw || ch != ah) w = android.graphics.RectF((ox + w.left * aw) / cw, (oy + w.top * ah) / ch, (ox + w.right * aw) / cw, (oy + w.bottom * ah) / ch)
    w
}.getOrElse { android.graphics.RectF(0f, 0f, 1f, 1f) }

fun CamViewModel.savePhoto(photo: CameraSave.Photo) = if (photo.stereo != null) saveStereoFiles(listOf(photo)) else if (photo.frames != null) saveAnimation(photo.stills, photo.frameMs, songOf(photo.song))
    else saveFile("Saved ${photo.title} to Pictures/Handheld Studio.", SaveFx.Kind.PHOTO, listOf(photo)) { Storage.savePng(ctx, exportBitmap(photo), "${photo.fileStem}-${Storage.stamp()}", "") }

/**
 * The photo exactly as the camera stores it: 128 × 112 (Last Seen 128 × 123) at ×1, in the camera's own four
 * greys, with no palette, frame, scaling or screen look. For archiving or other tools.
 */
fun CamViewModel.saveOriginal(photo: CameraSave.Photo) = saveFile("Saved to Pictures/Handheld Studio/Originals.", SaveFx.Kind.PHOTO, listOf(photo), plain = true) {
    Storage.savePng(ctx, PhotoRenderer.render(photo, PRINT_GRAYS), "${photo.fileStem}-original-${Storage.stamp()}", "Originals") }

/** [list] as one file for gb-printer-web ([GbPrinterWeb]), in Download/Handheld Studio. Pictures too wide for it stay behind, and that's said. */
fun CamViewModel.saveForPrinterWeb(list: List<CameraSave.Photo>) {
    val fit = list.filter { GbPrinterWeb.fits(it) }; val left = list.size - fit.size
    if (fit.isEmpty()) { sfx(Sfx.ERROR); message = "Too wide for gb-printer-web."; return }
    val now = System.currentTimeMillis()
    // Photos off the cartridge have no date: in their order, a second apart.
    val pics = fit.mapIndexed { i, p -> GbPrinterWeb.Pic(p, tr(p.title), libraryItem(p)?.savedAt ?: (now - (fit.size - i) * 1000L), tagsOf(p), isFavorite(p), turnOf(p)) }
    saveFile("In Download/Handheld Studio. Open it in gb-printer-web under Import." + if (left > 0) " ${if (left == 1) "1 photo" else "$left photos"} left out: too wide for it." else "", SaveFx.Kind.PHOTO, fit, plain = true) {
        Storage.saveDownload(ctx, "Handheld-Studio-gb-printer-web-${Storage.stamp()}.json", "application/json") { o -> o.bufferedWriter().let { w -> GbPrinterWeb.write(pics, palette, w); w.flush() } }
    }
}

/** The photos in a file of gb-printer-web's Export, into the library: with their names, days, comments, tags, stars and turns. Ones already there are skipped. */
private suspend fun CamViewModel.bringPrinterWeb(data: ByteArray) {
    if (busy != null) return
    busy = "Getting the photos…"
    try {
        val (pics, lost) = withContext(Dispatchers.Default) { GbPrinterWeb.read(String(data, Charsets.UTF_8)) } ?: throw java.io.IOException("That's not a file from gb-printer-web.")
        bringPics(pics, lost)
    } finally { busy = null }
}

/** A GameCube's IPL.bin: its font, for the Player look; false when [data] isn't one. */
internal suspend fun CamViewModel.keepCube(data: ByteArray): Boolean { val f = withContext(Dispatchers.Default) { CubeFont.find(data)?.let { CubeFont.make(ctx, it) } } ?: return false
    cubeFont = f; return true }
/** The same, picked in Settings. */
fun CamViewModel.useCubeFont(uri: Uri) = viewModelScope.launch {
    if (busy != null) { sfx(Sfx.ERROR); message = "Wait until it's done, then try again."; return@launch }
    val d = try { bytes(uri) } catch (e: java.io.IOException) { null }
    if (d == null || !openCube(d)) { sfx(Sfx.ERROR); message = "No GameCube font in that file." } }
/** The same out of [data], said and shown to be busy: tracing it takes a moment. */
private suspend fun CamViewModel.openCube(data: ByteArray): Boolean { if (busy != null || !CubeFont.fits(data)) return false
    busy = "Getting the font…"
    if (!try { keepCube(data) } finally { busy = null }) return false
    sfx(Sfx.SAVED); message = "GameCube font added."; return true }
fun CamViewModel.forgetCubeFont() { cubeFont = null; sfx(Sfx.DELETED); viewModelScope.launch(Dispatchers.IO) { CubeFont.forget(ctx) } }

/** Mario Paint's game file: its stamps and letters for Draw, its colouring book for the library, its instruments and songs for Songs, its music for drawing; false when it has none we know. */
internal suspend fun CamViewModel.keepPaint(data: ByteArray): Boolean {
    val (sheets, book, sound) = withContext(Dispatchers.Default) { Triple(MarioPaint.sheets(data), MarioPaint.pages(data), PaintSound.read(data)) }
    if (sound != null) { withContext(Dispatchers.IO) { paintSoundFile.writeSafely(sound.bytes()) }; paintSound = sound }
    withContext(Dispatchers.Default) { PaintTunes.read(data) }?.let { withContext(Dispatchers.IO) { paintMusicFile.writeSafely(it) }; paintMusic = it }
    if (sheets == null) return false
    withContext(Dispatchers.IO) { CartFont.store(ctx, sheets, MarioPaint.FILE) }; paintSheets = sheets
    keepPictures(MarioPaint.NAME, book); return true
}
/** The same, picked in Settings for its sounds. */
fun CamViewModel.usePaintGame(uri: android.net.Uri) = viewModelScope.launch {
    val b = runCatching { withContext(Dispatchers.IO) { bytes(uri) } }.getOrNull()
    if (b != null && MarioPaint.isGame(b)) keepPaint(b)
    if (b == null || !MarioPaint.isGame(b) || paintSound == null) { sfx(Sfx.ERROR); message = "That isn't Mario Paint." } else { sfx(Sfx.SAVED); message = "Mario Paint added." }
}
/** The same, then shown: its pictures open up in the library, like the camera's. */
private suspend fun CamViewModel.openPaint(data: ByteArray) {
    if (busy != null) return
    val had = paintSheets != null; val heard = paintSound != null; val tunes = paintMusic != null
    busy = "Getting the stamps…"
    val ok = try { keepPaint(data) } finally { busy = null }
    if (!ok) { sfx(Sfx.ERROR); message = "Couldn't find stamps in that game."; return }
    showPaint(had, music = !tunes && paintMusic != null); if (!heard) songsCame(quiet = had)
}
/** Mario Paint's songs can be heard now, or one came in: said (after what was said already, unless [quiet]), and the page is there. */
private fun CamViewModel.songsCame(song: Boolean = false, go: Boolean = false, quiet: Boolean = false) {
    if (!song && paintSound?.songs.isNullOrEmpty()) return
    val said = message; if (!MenuPages.songs) unlockSongs(MarioPaint.NAME, go) else { if (go) { wantPage = Page.SONGS; sfx(Sfx.SAVED) }; message = if (song) "Its song is in Songs." else "Its songs are in Songs." }
    if (!go && !quiet) message = listOfNotNull(said, message).joinToString(" ")
}
/** [uri]'s name without its ending. */
internal suspend fun CamViewModel.stem(uri: Uri, or: String = MarioPaint.NAME) = fileName(uri)?.substringBeforeLast('.')?.trim()?.take(40)?.ifEmpty { null } ?: or
private suspend fun CamViewModel.showPaint(had: Boolean, music: Boolean = false) {
    sfx(Sfx.SAVED); message = if (had && music) "Its music is in Draw now." else if (had) "You already have these." else "Its stamps and letters are in Draw."
    turnPaint(true); wantPage = Page.PAINT
    for (n in 0 until 40) { if (shownPage == Page.PAINT && wantPage == null && pageTurn == null && pageSwap == null) break; kotlinx.coroutines.delay(50) }
    if (shownPage == Page.PAINT) { sfx(Sfx.OPEN); albumOpen = cameraAlbum.containsKey(MarioPaint.NAME) }
}
/** The card's Mario Paint: what's drawn in its saves; its stamps the first time. */
fun CamViewModel.openCardPaint() = viewModelScope.launch {
    val c = cardPaint ?: return@launch
    if (busy != null) return@launch
    try {
        var new = false
        val heard = paintSound != null
        if (paintSheets == null || paintSound == null || paintMusic == null || paintFills.isEmpty()) { val had = paintSheets != null; busy = "Getting the stamps…"; try { new = c.games.any { keepPaint(bytes(it)) } && !had } finally { busy = null } }
        val saves = c.saves.mapNotNull { u -> bytes(u).let { b -> withContext(Dispatchers.Default) { MarioPaint.read(b) } }?.let { stem(u) to it } }
        if (saves.isNotEmpty()) { sdOpen = false; bringPaint(saves); if (new) message = listOfNotNull(message, "Its stamps and letters are in Draw.").joinToString(" "); if (!heard && saves.all { it.second.song == null }) songsCame() }
        else if (paintSheets != null) { sdOpen = false; showPaint(had = !new); if (!heard) songsCame(quiet = !new) } else { sfx(Sfx.ERROR); message = "Couldn't find stamps in that game." }
    } catch (e: Exception) { if (e is kotlinx.coroutines.CancellationException) throw e; sfx(Sfx.ERROR); message = "Couldn't open it. Is the card still in?" }
}

/** What was made in Mario Paint ([all]: each save with its file's name): the drawing as a colour picture and the animation as one of ours into the library, the song into the kept ones. */
private suspend fun CamViewModel.bringPaint(all: List<Pair<String, MarioPaint.Save>>) {
    if (busy != null) return
    seenPaintSave()
    if (all.all { it.second.empty }) { sfx(Sfx.ERROR); message = "That save is empty."; return }
    busy = "Getting the photos…"
    try {
        fun photo(l: ColorCombine.Layers, ms: Int = 0, parts: List<CameraSave.Part>? = null, song: String? = null) = CameraSave.Photo(97, -1, l.width, l.height, l.grey(), deleted = false, empty = false, color = l, parts = parts, frameMs = ms, song = song)
        val pics = withContext(Dispatchers.Default) { all.flatMap { (_, s) -> listOfNotNull(s.drawing?.let { GbPrinterWeb.Pic(photo(it), "Mario Paint", 0) },
            s.frames.takeIf { it.isNotEmpty() }?.let { f -> GbPrinterWeb.Pic(if (f.size == 1) photo(f[0]) else photo(f[0], s.ms, f.map { CameraSave.Part(it.width, it.height, it.grey(), it) }, s.song?.key), "Mario Paint animation", 0) }) } }
        if (pics.isNotEmpty()) bringPics(pics)
        val songs = all.mapNotNull { (name, s) -> s.song?.named(name) }
        if (songs.isNotEmpty()) { val new = putSongs(songs) > 0; if (pics.isEmpty()) message = null
            if (new || pics.isEmpty() || !MenuPages.songs) songsCame(song = true, go = pics.isEmpty()) }
    } finally { busy = null }
}

/** [p] into a Mario Paint save: how it goes in is picked in [PaintDialog]. */
fun CamViewModel.toPaint(p: CameraSave.Photo) { sfx(Sfx.OPEN); val t = turnOf(p); val all = p.stills
    painting = Painting(all.size, p.frameMs) { i -> all[i].let { s -> PaintSave.turned(s.color?.let(PaintSave::still) ?: PaintSave.still(s.pixels, s.width, s.height), t) } } }
/** The same with a picture of the phone's. */
fun CamViewModel.paintPicture(uri: Uri) = viewModelScope.launch {
    try { val s = withContext(Dispatchers.IO) { small(readPicture(uri)).let { b -> PaintSave.Still(b.width, b.height, IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }) } }
        val save = painting?.save; painting = Painting(photo = true) { s }.also { it.save = save } } catch (e: Exception) { sfx(Sfx.ERROR); message = why(e) } }
/** The save picked for [job]; then [write]. */
internal fun CamViewModel.pickPaintSave(job: Painting, uri: Uri, write: () -> Unit) = viewModelScope.launch {
    try { val b = bytes(uri); if (!withContext(Dispatchers.Default) { MarioPaint.looksLike(b) }) throw java.io.IOException("That's not a Mario Paint save.")
        job.save = uri; seenPaintSave(); write() } catch (e: Exception) { sfx(Sfx.ERROR); message = why(e) } }
private fun CamViewModel.seenPaintSave() { if (!paintSaveSeen) { paintSaveSeen = true; prefs.edit().putBoolean("paintSaveSeen", true).apply() } }
/**
 * The Mario Paint save at [uri] with something new in it: [make] gets it as it is now, and gives null when it's too much ([full]). Written into that
 * file itself, the SD card's say, once a copy of the old one is in Downloads. A file that can't be written stays, and the new one goes to Downloads.
 */
internal fun CamViewModel.intoPaintSave(uri: Uri, full: () -> Unit, done: () -> Unit = {}, make: (ByteArray) -> ByteArray?) = viewModelScope.launch {
    if (busy != null) return@launch
    busy = "Saving…"
    val (name, wrote) = try { withContext(Dispatchers.IO) { val name = fileName(uri) ?: MarioPaint.SAVE_NAME
        val old = bytes(uri); val out = make(old) ?: return@withContext name to null
        fun keep(b: ByteArray, n: String) { Storage.saveDownload(ctx, b, n, MarioPaint.NAME) }
        if (out.contentEquals(old)) return@withContext name to true
        keep(old, "${name.substringBeforeLast('.')} ${Storage.stamp()}.${name.substringAfterLast('.', "srm")}")
        name to runCatching { writeSave(uri, out); bytes(uri).contentEquals(out) }.getOrDefault(false).also { ok -> if (!ok) { runCatching { if (!bytes(uri).contentEquals(old)) writeSave(uri, old) }; keep(out, name) } }
    } } catch (e: Exception) { sfx(Sfx.ERROR); message = why(e); return@launch } finally { busy = null }
    if (wrote == null) { full(); sfx(Sfx.ERROR); return@launch }
    done(); paintOpened = uri; if (cardPaint?.saves?.contains(uri) == true) scanCard()
    if (wrote) { sfx(Sfx.SAVED); message = "Saved in $name. The old one is in Download." } else { sfx(Sfx.WARNING); message = "Couldn't write $name. The new one is in Download/Handheld Studio/Mario Paint." }
}

/** [pics] into the library, the ones that aren't there yet; [lost]: how many of the file couldn't be read. */
internal suspend fun CamViewModel.bringPics(pics: List<GbPrinterWeb.Pic>, lost: Int = 0) {
    val new = pics.filter { !inLibrary(it.photo) }.distinctBy { it.photo.pixels.contentHashCode() to it.photo.color?.over.contentHashCode() }
    if (new.isEmpty()) { sfx(if (pics.isEmpty()) Sfx.ERROR else Sfx.CLICK); message = if (pics.isEmpty()) "No photos in that file." else "They're all in the library already."; return }
    wantPage = if (new.all { it.photo.paint }) Page.PAINT else Page.LIBRARY
    val now = System.currentTimeMillis()
    // Without a day of its own: today, in its order.
    val (ids, items) = withContext(Dispatchers.IO) {
        val made = new.mapIndexed { i, p -> Library.bring(ctx, p.photo, p.title.take(40).ifEmpty { "Photo ${i + 1}" }, p.at.takeIf { it > 0 } ?: (now - i), i, now).id }
        made to Library.load(ctx) }
    library = items
    // Stars, tags and turns go by the photo as it's kept.
    val kept = ids.mapIndexedNotNull { i, id -> items.indexOfFirst { it.id == id }.takeIf { it >= 0 }?.let { new[i] to items[it].photo(it) } }
    val stars = kept.filter { it.first.favorite }.map { favoriteKey(it.second) }
    if (stars.isNotEmpty()) { favorites = favorites + stars; prefs.edit().putStringSet("favorites", favorites).apply() }
    addTags(kept.flatMap { (p, k) -> p.tags.map { it to favoriteKey(k) } })
    kept.forEach { (p, k) -> if (p.turn != 0) setTurn(k, p.turn) }
    sfx(Sfx.SAVED)
    message = (if (new.size == 1) "1 photo is in the library." else "${new.size} photos are in the library.") + if (lost == 0) "" else if (lost == 1) " 1 photo couldn't be read." else " $lost photos couldn't be read."
}

fun CamViewModel.askSaveAll(only: List<CameraSave.Photo>? = null) {
    val list = only ?: if (save != null) bulkPhotos() else return
    if (list.isEmpty()) { sfx(Sfx.ERROR); message = "There are no photos to save."; return }
    sfx(Sfx.OPEN); saveAsk = list
}

fun CamViewModel.saveAll(only: List<CameraSave.Photo>? = null) = viewModelScope.launch {
    val list = only ?: if (save != null) bulkPhotos() else return@launch
    if (list.isEmpty()) { sfx(Sfx.ERROR); message = "There are no photos to save."; return@launch }
    busy = "Saving photos…"
    try {
        val folder = Storage.stamp().take(8)
        // Pictures already saved the same way (same photo, same look) are skipped, so Save all twice doesn't copy them.
        var skipped = 0
        val saved = withContext(Dispatchers.IO) {
            val have = Storage.savedNames(ctx)
            list.filterIndexed { i, p ->
                val new = p.stereo?.let { saveFlat(it, have, folder) } ?: run { val bmp = exportBitmap(p); val name = Storage.contentName(p.fileStem, bmp)
                    (name !in have).also { if (it) Storage.savePng(ctx, bmp, name, folder) } }
                if (!new) skipped++
                progress = (i + 1f) / list.size
                new
            }
        }
        busy = null; progress = null
        if (saved.isNotEmpty()) playSave(SaveFx.Kind.PHOTO, saved.filter { it.stereo == null })
        sfx(if (saved.isEmpty()) Sfx.CLICK else Sfx.SAVED)
        message = when {
            saved.isEmpty() -> "All of them were saved already."
            skipped > 0 -> "Saved ${saved.size} new photos to Pictures/Handheld Studio/$folder ($skipped already saved)."
            else -> "Saved ${saved.size} photos to Pictures/Handheld Studio/$folder."
        }
    } catch (e: Exception) { sfx(Sfx.ERROR); message = why(e) } finally { busy = null; progress = null }
}
