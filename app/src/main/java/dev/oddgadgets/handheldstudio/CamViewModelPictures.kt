package dev.oddgadgets.handheldstudio

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// [CamViewModel], part of it by subject: your own pictures and library photos onto the camera. What it remembers stays in the class.

fun CamViewModel.convertLayers(src: Bitmap): ColorCombine.Layers =
    cameraChannels(src, convertZoom, convertX, convertY).map { GbPicture.fromLuma(it, convertBrightness, convertContrast) }
        .let { (r, g, b) -> ColorCombine.Layers(GbPicture.W, GbPicture.H, listOf(r, g, b, null)) }

/** A picture the way up it was taken, at most some 13 million pixels: a phone's biggest don't fit in memory. */
internal fun CamViewModel.readPicture(uri: Uri): Bitmap {
    fun <T> open(f: (java.io.InputStream) -> T): T = ctx.contentResolver.openInputStream(uri)!!.use(f)
    val b = android.graphics.BitmapFactory.Options().run {
        inJustDecodeBounds = true; open { android.graphics.BitmapFactory.decodeStream(it, null, this) }
        inSampleSize = 1; while (outWidth.toLong() / inSampleSize * (outHeight / inSampleSize) > 13_000_000) inSampleSize *= 2
        inJustDecodeBounds = false; open { android.graphics.BitmapFactory.decodeStream(it, null, this) }
    } ?: throw java.io.IOException("That file isn't a picture Handheld Studio can open.")
    val note = runCatching { open { android.media.ExifInterface(it).getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 1) } }.getOrDefault(1)
    if (note !in 2..8) return b
    // The eight notes: turned 0, 180, 90 or 270 degrees, four of them mirrored first.
    val m = android.graphics.Matrix().apply { if (note in listOf(2, 4, 5, 7)) postScale(-1f, 1f); postRotate(when (note) { 3, 4 -> 180f; 6, 7 -> 90f; 5, 8 -> 270f; else -> 0f }) }
    return Bitmap.createBitmap(b, 0, 0, b.width, b.height, m, false)
}
/** What to say when something went wrong: never a path or a code. */
internal fun why(e: Throwable): String = when {
    e is java.io.FileNotFoundException || e is SecurityException -> "Couldn't open that file."
    "ENOSPC" in e.message.orEmpty() -> "No space left on the phone."
    else -> e.message ?: "That didn't work."
}
fun CamViewModel.startConvert(uri: Uri) = viewModelScope.launch {
    if (dsPhoto(uri)) return@launch
    try {
        val gif = withContext(Dispatchers.IO) { if (ctx.contentResolver.openInputStream(uri)!!.use { GifFile.looksLike(readUpTo(it, GifFile.HEAD, short = true)) }) GifFile.of(bytes(uri)) else null }
        if (gif != null && gif.count > 1) { openGif(gif); return@launch }
        val src = withContext(Dispatchers.IO) { readPicture(uri) }
        // Already a Game Boy photo: pixel for pixel, nothing to set.
        val exact = withContext(Dispatchers.Default) {
            val px = IntArray(src.width * src.height).also { src.getPixels(it, 0, src.width, 0, 0, src.width, src.height) }
            GbExact.read(px, src.width, src.height, palettes.map { it.colors })
        }
        if (exact != null) {
            val p = CameraSave.Photo(98, -1, exact.width, exact.height, exact.pixels, deleted = false, empty = false, label = "Your picture", color = exact.color)
            if (inLibrary(p)) { sfx(Sfx.CLICK); message = "It's already in the library."; return@launch }
            landing(null) { library = withContext(Dispatchers.IO) { if (exact.color != null) Library.addColor(ctx, exact.color, null, savedAt = System.currentTimeMillis()) else Library.add(ctx, p); Library.load(ctx) } }
            return@launch
        }
        frame(listOf(withContext(Dispatchers.IO) { small(src) }))
    } catch (e: Exception) { sfx(Sfx.ERROR); message = why(e) }
}
/** [all] (more than one move, [ms] each) in the window that makes them the camera's. */
private fun CamViewModel.frame(all: List<Bitmap>, ms: Int = 0) {
    convertMore = all.drop(1); convertMs = ms; converting = all[0]
    convertBrightness = GbPicture.DEFAULT_BRIGHTNESS; convertContrast = GbPicture.DEFAULT_CONTRAST
    convertZoom = 1f; convertX = 0.5f; convertY = 0.5f
}
/** A GIF that moves: Game Boy photos and Mario Paint's pictures as they are, others to be framed like any picture. */
private suspend fun CamViewModel.openGif(g: GifFile) {
    if (busy != null) return
    busy = "Getting the photos…"
    val ways = palettes.map { it.colors }; var exact: List<GbExact.Photo>? = null; val pics = ArrayList<Bitmap>()
    // So many, spread over a longer one.
    val n = minOf(g.count, GIF_MOST); val ms = (g.ms.toLong() * g.count / n).toInt()
    fun turn(i: Int) = (i.toLong() * n / g.count).toInt().let { k -> i == 0 || k != ((i - 1).toLong() * n / g.count).toInt() }
    try { withContext(Dispatchers.Default) {
        val r = GbExact.Reader(g.w, g.h); var ok = true
        g.play { i, px -> if (turn(i)) ok = r.add(px); ok }
        if (ok) exact = r.photos(ways)
        if (exact == null) { val k = minOf(1.0, 1024.0 / maxOf(g.w, g.h), Math.sqrt(GIF_ROOM / n / g.w / g.h)); val w = (g.w * k).toInt().coerceAtLeast(1); val h = (g.h * k).toInt().coerceAtLeast(1)
            g.play { i, px -> if (turn(i)) pics += Bitmap.createScaledBitmap(Bitmap.createBitmap(px, g.w, g.h, Bitmap.Config.ARGB_8888), w, h, true); true } }
    } } finally { busy = null }
    exact?.let { keepMoving(it.map { p -> CameraSave.Photo(98, -1, p.width, p.height, p.pixels, deleted = false, empty = false, color = p.color) }, ms) } ?: frame(pics, ms)
}
/** Pictures of a GIF at most, and dots of all of them together. */
private const val GIF_MOST = 200; private const val GIF_ROOM = 8_000_000.0
/** [all] as one animation in the library. */
private suspend fun CamViewModel.keepMoving(all: List<CameraSave.Photo>, ms: Int) = all[0].let { p ->
    bringPics(listOf(GbPrinterWeb.Pic(CameraSave.Photo(98, -1, p.width, p.height, p.pixels, deleted = false, empty = false, color = p.color, parts = all.map { CameraSave.Part(it.width, it.height, it.pixels, it.color) }, frameMs = ms), "Animation", 0))) }
/** [src] as the window has it now: a photo of the camera's. */
internal fun CamViewModel.converted(src: Bitmap): CameraSave.Photo { val l = if (convertColor) convertLayers(src) else null
    return CameraSave.Photo(98, -1, GbPicture.W, GbPicture.H, l?.grey() ?: GbPicture.fromLuma(cameraLuma(src, convertZoom, convertX, convertY), convertBrightness, convertContrast), deleted = false, empty = false, label = "Your picture", color = l) }
/** [src], at most 1024 dots wide and high. */
internal fun small(src: Bitmap): Bitmap { val k = 1024f / maxOf(src.width, src.height)
    return if (k < 1f) Bitmap.createScaledBitmap(src, (src.width * k).toInt().coerceAtLeast(1), (src.height * k).toInt().coerceAtLeast(1), true) else src }
fun CamViewModel.cancelConvert() { converting = null; convertMore = emptyList() }

/** Keeps the converted picture in the library, from where it can be printed, shared or put on the camera. */
fun CamViewModel.keepConverted() = viewModelScope.launch {
    val src = converting ?: return@launch
    if (convertMore.isNotEmpty()) {
        val all = listOf(src) + convertMore; cancelConvert(); busy = "Making it…"
        try { val made = withContext(Dispatchers.Default) { all.map { converted(it) } }; busy = null; keepMoving(made, convertMs) }
        catch (e: Exception) { sfx(Sfx.ERROR); message = why(e) } finally { busy = null }
        return@launch
    }
    val p = withContext(Dispatchers.Default) { converted(src) }
    p.color?.let { converting = null; keepColor(it); return@launch }
    try {
        val had = library.mapTo(HashSet()) { it.id }
        library = withContext(Dispatchers.IO) { Library.add(ctx, p); Library.load(ctx) }
        // From the preview straight onto its own tile.
        converting = null; sfx(Sfx.SAVED); flyShot(p, convertAt, onto = library.firstOrNull { it.id !in had }?.id); message = "It's in the library."
    } catch (e: Exception) { sfx(Sfx.ERROR); message = why(e) }
}

/** Slots a photo put on the camera would go into: empty ones first, then ones holding deleted photos. */
internal fun CamViewModel.freeSlots(shown: CameraSave): List<Int> {
    val inUse = shown.photos.filter { !it.deleted && it.slot >= 0 }.map { it.slot }.toSet()
    return (0 until 30).filter { it !in inUse }.sortedBy { s -> if (shown.photos.firstOrNull { it.slot == s }?.empty != false) 0 else 1 }
}

/** How many deleted photos would be overwritten by putting [n] photos on the camera (for the warning). */
/**
 * What goes on the cartridge for [list]: a colour picture as its filter shots (3, or 4 with the brightness one),
 * so a later read can combine them again; the cartridge itself only shows grey.
 */
fun CamViewModel.forCartridge(list: List<CameraSave.Photo>): List<CameraSave.Photo> = list.flatMap { p ->
    if (p.frames != null) return@flatMap p.stills
    val layers = p.color?.flat() ?: return@flatMap listOf(p)
    layers.layers.mapIndexedNotNull { ch, px -> px?.let {
        CameraSave.Photo(p.index, -1, layers.width, layers.height, it, deleted = false, empty = false,
            label = ColorCombine.Channel.entries[ch].name.lowercase().replaceFirstChar { c -> c.uppercase() }, stem = p.fileStem + "-$ch", info = p.info)
    } }
}

fun CamViewModel.putOverwrites(n: Int): Int {
    val shown = save ?: return 0
    return freeSlots(shown).take(n).count { s -> shown.photos.firstOrNull { it.slot == s }?.empty == false }
}

/**
 * Writes library photos into free slots on the camera and adds them to its album, as if the camera had taken
 * them. Each gets a copy of the info block of one of the camera's own photos (owner, checksums), so the camera
 * takes it as its own. Checks the album first, then reads the whole camera again.
 */
/** [back] = overwritten photos: they return on their new spots, like a recovered one, instead of flying off. */
fun CamViewModel.putOnCamera(list: List<CameraSave.Photo>, back: Boolean = false) {
    val shown = save
    if (shown == null || (!readerPresent && fileCart == null)) { sfx(Sfx.ERROR); message = "Read the cartridge first."; return }
    // Nothing (left) to put: not a wrong size.
    if (list.isEmpty()) return
    val pics = list.filter { it.width == GbPicture.W && it.height == GbPicture.H }
    if (pics.isEmpty()) { sfx(Sfx.ERROR); message = "Only 128 × 112 photos fit on $cartName."; return }
    // Copies fly off to the cartridge and push into the cable for as long as the write takes.
    val written = kotlinx.coroutines.CompletableDeferred<Boolean>()
    // No room left (as of the last read): it flies to the port anyway and gets bonked off, then says so.
    val room = freeSlots(shown).size
    val toFile = fileCart != null
    val going = if (back) emptyList() else libraryPhotos.filter { lp -> pics.any { it.index == lp.index } }
    if (room < pics.size && gbMode && sendLookNow != SendLook.OFF && !toFile && going.isNotEmpty()) {
        written.complete(false)
        viewModelScope.launch {
            playSend(going, move = false, toCart = true, result = written)
            message = if (room == 0) "${cartName.replaceFirstChar { it.uppercase() }} is full: delete a photo first." else "Room for $room more on $cartName."
        }
        return
    }
    val started = runOp(if (pics.size == 1) "Putting it on $cartName…" else "Putting ${pics.size} photos on $cartName…",
        onDone = { written.complete(it) }) { cam ->
        cam.checkCamera()
        checkAlbum(cam, shown)
        val info = infoOf(shown) ?: throw java.io.IOException("Take one picture on the Game Boy first.")
        val free = freeSlots(shown)
        if (free.size < pics.size) throw java.io.IOException(
            if (free.isEmpty()) "${cartName.replaceFirstChar { it.uppercase() }} is full: delete a photo first." else "Room for ${free.size} more on $cartName.")
        var current: CameraSave = shown
        pics.forEachIndexed { k, p ->
            cam.writeRange(CameraSave.slotOffset(free[k]), GbPicture.slotPicture(p.pixels) + infoFor(p, info, shown.japanese || cam.japanese))
            current = current.withAlbum(current.albumWith(free[k]))
        }
        cam.writeAlbum(current.albumState)
        val after = CameraSave(cam.readSave(onProgress()), cam.japanese || shown.japanese).also { progress = null }
        saveSource = sourceLabel
        withContext(Dispatchers.Main) { save = after }
        val slots = free.take(pics.size).toSet()
        if (back) revive(after.photos.filter { it.slot in slots && !it.deleted }.map { it.index }.toSet()) else sfx(Sfx.SAVED)
        message = if (pics.size == 1) "It's on $cartName now." else "${pics.size} photos are on $cartName now."
    }
    // Into the port the reader's on; into an opened backup (written in a blink): onto Cartridge in the menu, once it worked.
    if (started) viewModelScope.launch {
        if (!toFile) playSend(going, move = false, toCart = true, result = written)
        else if (written.await()) playSend(going, move = false, toFile = true)
    }
}

/**
 * Photos copied into another save: a backup file ([uri]; written back where it is), or, while a backup is open,
 * the cartridge in the reader (null). Into free slots, empty ones first, like Put on cartridge.
 */
fun CamViewModel.copyTo(list: List<CameraSave.Photo>, uri: Uri?) {
    val pics = forCartridge(list.filter { !it.empty }).filter { it.width == GbPicture.W && it.height == GbPicture.H }
    if (pics.isEmpty()) { sfx(Sfx.ERROR); message = "Only 128 × 112 photos fit on a cartridge."; return }
    val from = save
    fun said(n: Int, where: String) = if (n == 1) "It's on $where now." else "$n photos are on $where now."
    if (uri == null) {
        val written = kotlinx.coroutines.CompletableDeferred<Boolean>()
        val started = runOp(if (pics.size == 1) "Copying it to the cartridge…" else "Copying ${pics.size} photos to the cartridge…", onFile = false, onDone = { written.complete(it) }) { cam ->
            cam.checkCamera()
            val target = CameraSave(cam.readSave(onProgress()), cam.japanese).also { progress = null }
            val (out, slots) = withPhotos(target, pics, from)
            slots.forEach { cam.writeRange(CameraSave.slotOffset(it), out.data.copyOfRange(CameraSave.slotOffset(it), CameraSave.slotOffset(it) + GbPicture.PHOTO_BYTES)) }
            cam.writeAlbum(out.albumState)
            sfx(Sfx.SAVED); message = said(slots.size, "the cartridge")
        }
        if (started) viewModelScope.launch { playSend(list, move = false, toCart = true, result = written) }
        return
    }
    if (uri == backupUri) { sfx(Sfx.ERROR); message = "That's the backup that's open."; return }
    viewModelScope.launch {
        try {
            val data = bytes(uri)
            val target = data.takeIf { it.size >= CameraSave.SAVE_SIZE }?.let { runCatching { CameraSave(it.copyOf(CameraSave.SAVE_SIZE)) }.getOrNull() }
                ?: throw java.io.IOException("That's not a Game Boy Camera backup.")
            val (out, slots) = withContext(Dispatchers.Default) { withPhotos(target, pics, from) }
            // A backup bigger than the save (some readers add a few bytes) keeps its tail.
            withContext(Dispatchers.IO) { ctx.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(out.data + data.drop(CameraSave.SAVE_SIZE).toByteArray()) } }
            playSave(SaveFx.Kind.BACKUP)
            sfx(Sfx.SAVED); message = said(slots.size, "that backup")
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { sfx(Sfx.ERROR); message = why(e) }
    }
}
/** A camera photo's info block (owner data, its own checksums), from [s]'s first valid one. */
internal fun CamViewModel.infoOf(s: CameraSave?): ByteArray? { val l = (0 until 30).mapNotNull { s?.infoBlock(it) }.filter(GbPicture::infoLooksValid)
    // The camera owner's own before a traded one, which has someone else's name.
    return l.firstOrNull { PhotoInfo.sound(it) && !PhotoInfo.traded(it) } ?: l.firstOrNull(PhotoInfo::sound) ?: l.firstOrNull() }
/** [info] (another photo's) for [p]: its own comment, or none, and no hotspots. */
private fun infoFor(p: CameraSave.Photo, info: ByteArray, japanese: Boolean): ByteArray =
    PhotoInfo.withComment(info, p.info?.comment.orEmpty(), japanese, other = true) ?: info
/** [target] with [pics] in its free slots and on its album, and the slots used. */
internal fun CamViewModel.withPhotos(target: CameraSave, pics: List<CameraSave.Photo>, from: CameraSave?): Pair<CameraSave, List<Int>> {
    val info = infoOf(target) ?: infoOf(from) ?: throw java.io.IOException("Take one picture on the Game Boy first.")
    val free = freeSlots(target)
    if (free.size < pics.size) throw java.io.IOException(if (free.isEmpty()) "That save is full: delete a photo first." else "Room for ${free.size} more there.")
    val d = target.data.copyOf(); val japanese = target.japanese || infoOf(target) == null && from?.japanese == true
    pics.forEachIndexed { k, p -> (GbPicture.slotPicture(p.pixels) + infoFor(p, info, japanese)).copyInto(d, CameraSave.slotOffset(free[k])) }
    var cur = CameraSave(d, japanese)
    free.take(pics.size).forEach { cur = cur.withAlbum(cur.albumWith(it)) }
    return cur to free.take(pics.size)
}

internal fun CamViewModel.lightId(): String? = runCatching {
    val cm = ctx.getSystemService(android.hardware.camera2.CameraManager::class.java)
    cm.cameraIdList.firstOrNull { cm.getCameraCharacteristics(it).get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }
}.getOrNull()
fun CamViewModel.toggleLight() {
    if (screenLight) { light = !light; sfx(Sfx.CLICK); return }
    // While the phone camera runs, the torch belongs to it.
    phoneCam?.let { cam -> runCatching { cam.cameraControl.enableTorch(!light) }; light = !light; sfx(Sfx.CLICK); return }
    val id = lightId() ?: run { message = "This phone has no light to turn on."; return }
    try {
        ctx.getSystemService(android.hardware.camera2.CameraManager::class.java).setTorchMode(id, !light)
        light = !light; sfx(Sfx.CLICK)
    } catch (e: Exception) { message = why(e) }
}
fun CamViewModel.lightOff() { if (light) toggleLight() }

/** Photos "Save all" / "Share all" act on. */
fun CamViewModel.bulkPhotos(): List<CameraSave.Photo> = save?.photos?.filter { !it.empty && (showDeleted || !it.deleted) } ?: emptyList()
