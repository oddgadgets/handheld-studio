package dev.oddgadgets.handheldstudio

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewModelScope
import dev.oddgadgets.handheldstudio.CamViewModel.Kept
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// [CamViewModel], part of it by subject: the photos kept on the phone. What it remembers stays in the class.

fun CamViewModel.toggleStayWrapped() { stayWrapped = !stayWrapped; prefs.edit().putBoolean("stayWrapped", stayWrapped).apply(); if (!stayWrapped && !onLibraryPage) arrivals.clear() }
fun CamViewModel.inLibrary(p: CameraSave.Photo) = (p.inLibrary && !p.deleted) || library.any { it.binnedAt == null && it.samePicture(p) }

/** [p] as it's kept now, when only what goes with it changed (its name, its comment, its song); else [p] itself. */
fun CamViewModel.asNow(p: CameraSave.Photo): CameraSave.Photo {
    val now = if (p.stereo != null) null else if (p.inLibrary) libraryPhotos.firstOrNull { it.index == p.index && it.deleted == p.deleted }
        else if (p.slot >= 0) save?.photos?.firstOrNull { it.slot == p.slot && it.index == p.index && it.deleted == p.deleted } else null
    return now?.takeIf { (it.title != p.title || it.info?.line != p.info?.line || it.song != p.song) && it.pixels.contentEquals(p.pixels) } ?: p
}

/** Renames a library photo; blank keeps the old name. */
fun CamViewModel.renameLibrary(p: CameraSave.Photo, name: String) = viewModelScope.launch {
    val item = libraryItem(p) ?: return@launch
    val n = name.trim().take(40).ifEmpty { return@launch }
    try {
        library = withContext(Dispatchers.IO) { Library.rename(ctx, item, n); Library.load(ctx) }
        sfx(Sfx.CLICK)
    } catch (e: Exception) { sfx(Sfx.ERROR); message = why(e) }
}

internal fun CamViewModel.commentLibrary(p: CameraSave.Photo, comment: String) = viewModelScope.launch {
    val item = libraryItem(p) ?: return@launch
    try {
        library = withContext(Dispatchers.IO) { Library.comment(ctx, item, comment); Library.load(ctx) }
        sfx(Sfx.SAVED)
    } catch (e: Exception) { sfx(Sfx.ERROR); message = why(e) }
}

/** Keeps copies of [photos] on the phone (ones already there are skipped). */
fun CamViewModel.addToLibrary(photos: List<CameraSave.Photo>) = viewModelScope.launch {
    // Kept again while still in the bin: just take it back out.
    val fromBin = library.filter { it.binnedAt != null && photos.any { p -> !p.inLibrary && it.samePicture(p) } }
    if (fromBin.isNotEmpty()) library = withContext(Dispatchers.IO) { Library.unbin(ctx, fromBin.map { it.id }); Library.load(ctx) }
    val new = photos.filter { !it.empty && !inLibrary(it) }.distinctBy { it.pixels.contentHashCode() }
    val back = photos.filter { p -> !p.inLibrary && fromBin.any { it.samePicture(p) } }
    if (new.isEmpty() && back.isNotEmpty()) {
        playSend(back, move = false); sfx(Sfx.SAVED)
        message = if (back.size == 1) "Back in the library." else "${back.size} photos back in the library."; return@launch
    }
    if (new.isEmpty()) { sfx(Sfx.CLICK); message = if (photos.size == 1) "It's already in the library." else "They're all in the library already."; return@launch }
    try {
        library = withContext(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            new.forEachIndexed { i, p -> Library.add(ctx, p, now + i) }
            Library.load(ctx)
        }
        val all = photos.filter { it in new || it in back }
        playSend(all, move = false)
        sfx(Sfx.SAVED)
        message = if (all.size == 1) "Kept ${all[0].title} in the library." else "Kept ${all.size} photos in the library."
    } catch (e: Exception) { sfx(Sfx.ERROR); message = why(e) }
}

/**
 * Removes from the library like a delete on the cartridge: stamped and crossed out, kept 24 h in the bin (Undo,
 * Recover, or Delete forever), then gone for good.
 */
fun CamViewModel.removeFromLibrary(photos: List<CameraSave.Photo>) = viewModelScope.launch {
    val t = photos.filter { it.inLibrary && !it.deleted }
    if (t.isEmpty()) return@launch
    // No bin: gone at once, with the explosion of Delete forever.
    if (binHours == 0) { eraseOwn(t); return@launch }
    val ids = t.mapNotNull { libraryItem(it)?.id }; val files = t.mapNotNull { it.stereo?.uri?.toString() }; val now = System.currentTimeMillis()
    animateOut(t.map { it.index }.toSet(), soft = true) {
        if (ids.isNotEmpty()) library = withContext(Dispatchers.IO) { Library.bin(ctx, ids); Library.load(ctx) }
        if (files.isNotEmpty()) putStereoBin(stereoBin + files.associateWith { now })
    }
    forgetUndos(); ownUndo = ids to files
    val how = binLabel(binHours).lowercase()
    undoOffer = if (binHours < 0) (if (t.size == 1) "In the bin." else "${t.size} photos in the bin.")
        else if (t.size == 1) "In the bin for $how." else "${t.size} photos in the bin for $how."
}

/** Takes photos back out of the bin (the Library's by [ids], photo [files] by where they are), with the same return as a recovered cartridge photo. */
internal fun CamViewModel.unbin(ids: List<Long>, files: List<String>) = viewModelScope.launch {
    if (ids.isNotEmpty()) library = withContext(Dispatchers.IO) { Library.unbin(ctx, ids); Library.load(ctx) }
    if (files.isNotEmpty()) putStereoBin(stereoBin - files.toSet())
    revive((library.mapIndexedNotNull { i, it -> if (it.id in ids) CameraSave.LIBRARY_BASE + i else null } + stereoPhotos.filter { it.stereo!!.uri.toString() in files }.map { it.index }).toSet())
}

/** Photos on this phone deleted for good, whatever kind they are, in one go. */
internal suspend fun CamViewModel.eraseOwn(photos: List<CameraSave.Photo>) {
    val files = photos.filter { it.stereo != null }; val drawn = photos - files.toSet()
    val ids = drawn.mapNotNull { libraryItem(it)?.id }; val at = drawn.map { it.index }.toSet()
    suspend fun forget() { if (ids.isNotEmpty()) library = withContext(Dispatchers.IO) { ids.forEach { Library.remove(ctx, it) }; Library.load(ctx) } }
    val gone = if (files.isEmpty()) emptyList() else dropStereo(files) { i, then -> eraseOut(i + at) { then(); forget() } }
    if (gone.isEmpty()) { if (ids.isEmpty()) return; eraseOut(at) { forget() } }
    val n = ids.size + gone.size
    if (gone.size == files.size) message = if (n == 1) "Gone for good." else "$n photos are gone for good."
}

fun CamViewModel.toggleShowDeleted() {
    val on = !showDeletedOn
    prefs.edit().putBoolean("showDeleted", on).apply()
    turning?.cancel()
    if (!extrasOn) { deletedTurn = 0; showDeleted = on; return }
    sfx(Sfx.SWISH); deletedTurn = if (on) 1 else -1
    if (on) showDeleted = true
    turning = viewModelScope.launch { kotlinx.coroutines.delay(TURN_MS + if (on) 150L else 0L); showDeleted = on; deletedTurn = 0 }
}

fun CamViewModel.setCustomFrame(uri: Uri) = viewModelScope.launch {
    try {
        val bmp = withContext(Dispatchers.IO) { readPicture(uri) }
        // The picture itself is kept (at most 1024 on its long side), so its zoom can change later.
        val keep = withContext(Dispatchers.Default) {
            val k = 1024f / maxOf(bmp.width, bmp.height)
            if (k < 1f) Bitmap.createScaledBitmap(bmp, (bmp.width * k).toInt().coerceAtLeast(160), (bmp.height * k).toInt().coerceAtLeast(144), true) else bmp
        }
        // A see-through hole where a Super Game Boy leaves one: a border picture.
        val border = bmp.width == SgbBorder.W && bmp.height == SgbBorder.H && bmp.getPixel(128, 112) ushr 24 < 128
        val f = keepFrame(if (border) "Border" else "My frame", if (border) bmp else keep, border)
        if (border) pickAround(f.id) else pickMyFrame(f.id)
    } catch (e: Exception) { sfx(Sfx.ERROR); message = why(e) }
}

/** What a favorite is remembered by: a 3D photo's name and size, so it's still one after a restore. */
internal fun CamViewModel.favoriteKey(p: CameraSave.Photo) = p.stereo?.let { depthKey(it) } ?: p.fileStem
fun CamViewModel.isFavorite(p: CameraSave.Photo) = p.inLibrary && favoriteKey(p) in favorites
/** Stars [photos], or takes the stars off when all of them have one. */
fun CamViewModel.toggleFavorite(photos: List<CameraSave.Photo>) {
    val keys = photos.map { favoriteKey(it) }.toSet(); val on = !favorites.containsAll(keys)
    favorites = if (on) favorites + keys else favorites - keys
    prefs.edit().putStringSet("favorites", favorites).apply(); sfx(if (on) Sfx.SAVED else Sfx.CLICK)
}
/** The Library's chip for the starred ones; a tag can't be called this. */
const val FAVORITES = "\u2605"
const val TAG_LENGTH = 20
/** What there is to show only: the favorites and each tag, as far as [photos] have them. */
fun CamViewModel.filtersOf(photos: List<CameraSave.Photo>): List<String> { val keys = photos.filter { it.inLibrary }.map { favoriteKey(it) }
    return listOfNotNull(FAVORITES.takeIf { keys.any { it in favorites } }) + tags.filter { (_, k) -> keys.any { it in k } }.keys.sortedBy { it.lowercase() } }
fun CamViewModel.tagsOf(p: CameraSave.Photo): List<String> = if (!p.inLibrary) emptyList() else favoriteKey(p).let { k -> tags.filter { k in it.value }.keys.sortedBy { it.lowercase() } }
/** Puts [name] on [photos], or takes it off ([on] false). The same name in other letters is the same tag. */
fun CamViewModel.tag(photos: List<CameraSave.Photo>, name: String, on: Boolean) {
    val t = tagNamed(name) ?: return; val keys = photos.filter { it.inLibrary }.map { favoriteKey(it) }.toSet()
    val now = if (on) tags[t].orEmpty() + keys else tags[t].orEmpty() - keys
    tags = if (now.isEmpty()) tags - t else tags + (t to now); if (now.isEmpty() && only == t) only = null
    keepTags(); sfx(if (on) Sfx.SAVED else Sfx.CLICK)
}
/** The tag that's called this (in any letters), or the name for a new one; null when there's nothing left of it. */
private fun CamViewModel.tagNamed(name: String): String? { val clean = name.replace(Regex("\\s+"), " ").trim().take(TAG_LENGTH).trim()
    return if (clean.isEmpty() || clean == FAVORITES) null else tags.keys.firstOrNull { it.equals(clean, true) } ?: clean }
private fun CamViewModel.keepTags() = prefs.edit().putStringSet("tags", tags.flatMap { (n, k) -> k.map { "$n\n$it" } }.toSet()).apply()
/** Tags coming in with photos: name to [favoriteKey]. */
internal fun CamViewModel.addTags(all: List<Pair<String, String>>) {
    for ((name, key) in all) { val t = tagNamed(name) ?: continue; tags = tags + (t to tags[t].orEmpty() + key) }
    if (all.isNotEmpty()) keepTags()
}
/** [photos] as the page shows them: only the favorites or one tag's ([CamViewModel.only]), all of them once there are none left. */
fun CamViewModel.shownOf(photos: List<CameraSave.Photo>): List<CameraSave.Photo> = found(only?.let { o ->
    val keys = if (o == FAVORITES) favorites else tags[o].orEmpty(); photos.filter { it.inLibrary && favoriteKey(it) in keys }.ifEmpty { photos } } ?: photos)

/** [photos] with [CamViewModel.search] in their name, comment or one of their tags; all of them while nothing's typed. */
internal fun CamViewModel.found(photos: List<CameraSave.Photo>): List<CameraSave.Photo> {
    val q = search.trim(); if (q.isEmpty()) return photos
    val tagged = tags.filterKeys { it.contains(q, ignoreCase = true) }.values.flatten().toSet()
    return photos.filter { p -> tr(p.title).contains(q, ignoreCase = true) || p.info?.comment?.contains(q, ignoreCase = true) == true || (p.inLibrary && favoriteKey(p) in tagged) }
}

internal fun CamViewModel.loadCustom(): Palette {
    val s = prefs.getString("custom", null) ?: return Palettes.defaultCustom
    val c = s.split(",").mapNotNull { it.toIntOrNull() }
    return if (c.size == 4) Palettes.defaultCustom.copy(colors = c) else Palettes.defaultCustom
}

/** Your own frame picture redrawn in the palette's four shades. */
internal fun CamViewModel.app() = getApplication<Application>()
