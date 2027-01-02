package dev.oddgadgets.handheldstudio

import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewModelScope
import dev.oddgadgets.handheldstudio.CamViewModel.GameOffer
import dev.oddgadgets.handheldstudio.CamViewModel.LiveRead
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// [CamViewModel], part of it by subject: reading and writing the cartridge. What it remembers stays in the class.

/** Writes the edited backup back over the file it came from (or, if that can't be written, a new one in Download/Handheld Studio). */
fun CamViewModel.saveBackup() = viewModelScope.launch {
    val f = fileCart ?: return@launch
    try {
        val where = withContext(Dispatchers.IO) {
            val ok = backupUri?.let { u -> runCatching { writeSave(u, f.data); true }.getOrDefault(false) } ?: false
            if (ok) "the file" else { Storage.saveSav(ctx, f.data, "GBCamera-${Storage.stamp()}"); "Download/Handheld Studio" }
        }
        backupChanged = false; saveSource = "Opened from file"
        playSave(SaveFx.Kind.BACKUP)
        sfx(Sfx.SAVED); message = "Backup saved to $where."
    } catch (e: Exception) { sfx(Sfx.ERROR); message = why(e) }
}

/** Why the reader stopped: gone from the phone halfway ([opened]), or what it said itself. */
internal fun CamViewModel.readerWhy(e: Throwable, opened: Boolean, label: String = ""): String = when {
    !opened || usb.findDevice() != null -> why(e)
    label.startsWith("Writing") || label.startsWith("Putting") -> "The reader came loose. Plug it in and write it again."
    else -> "The reader came loose. Plug it in and try again."
}
internal fun CamViewModel.runOp(label: String, quiet: Boolean = false, onDone: ((Boolean) -> Unit)? = null,
                  /** On the opened backup, if there is one (a read of the cartridge passes false). */
                  onFile: Boolean = fileCart != null, block: suspend (CartIo) -> Unit): Boolean {
    if (busy != null || cartBusy) return false
    cartBusy = true
    var worked = false
    val file = if (onFile) fileCart else null
    if (file != null) {
        // A backup: no reader, nothing to wait for; the same job on its bytes.
        viewModelScope.launch {
            busy = label; progress = null; opOnFile = true
            try {
                // Like the cartridge, the file changes straight away; only if it can't be written does Save backup show.
                val written = withContext(Dispatchers.IO) {
                    block(file)
                    backupUri?.let { u -> runCatching { writeSave(u, file.data); true }.getOrDefault(false) } ?: false
                }
                worked = true; backupChanged = !written
            } catch (e: Exception) {
                if (!quiet) { sfx(Sfx.ERROR); message = why(e) }
            } finally {
                opOnFile = false; busy = null; progress = null; cartBusy = false; partial = false
                onDone?.invoke(worked)
            }
        }
        return true
    }
    viewModelScope.launch { var opened = false; try { job(label) {
        try {
            val cart = usb.open(); opened = true
            readerLabel = cart.firmware?.label
            try {
                withContext(Dispatchers.IO) { block(CameraCart(cart).also { it.onCamera = { cartIn = true; cartGame = null } }) }
                worked = true
                // The cartridge was read: the backup (if one was open) isn't what's shown anymore.
                if (label.startsWith("Reading") || label.startsWith("Moving all")) { fileCart = null; backupUri = null; backupChanged = false }
            } finally {
                withContext(Dispatchers.IO) { cart.close() }
            }
        } catch (e: Exception) {
            runCatching { android.util.Log.w("GBCamUsb", label, e) }
            if (noCamera(e)) { cartIn = false; cartGame = (e as? NotACamera)?.title }
            // LSDj in the reader: its songs instead.
            if (e is NotACamera && LsdjSave.isLsdj(e.title) && label.startsWith("Reading photos")) { lsdjNext = quiet; return@job }
            // Plugged in with Handheld Studio on screen: a flash cart says so by itself, as its card takes a moment to read.
            if (e is SdFlashCart && (!quiet || CartService.onScreen)) { sfx(Sfx.WARNING); gameOffer = GameOffer(e.name, false, 0, card = true) }
            else if (!quiet) { if (e is AdvanceCart) { sfx(Sfx.WARNING); gameOffer = GameOffer("Game Boy Advance", false, 0, advance = true) } else if (e is NotACamera && (e.sgb || e.saveSize > 0)) { sfx(Sfx.WARNING); gameOffer = GameOffer(e.title, e.sgb, e.saveSize) } else { sfx(Sfx.ERROR); message = readerWhy(e, opened, label) } }
        } } } finally {
            cartBusy = false; partial = false; quietLoad = false
            refreshReader()
            onDone?.invoke(worked)
            lsdjNext?.let { q -> lsdjNext = null; readSongs(auto = q) }
        }
    }
    return true
}

/**
 * The one way a long job runs, reading or writing a cartridge or reading an SD card: the busy line and bar, kept
 * going with the screen off by [CartService], whose notification follows them and says how it ended.
 */
internal suspend fun CamViewModel.job(label: String, block: suspend () -> Unit) {
    busy = label; progress = null
    CartService.start(ctx, label)
    val watch = viewModelScope.launch { androidx.compose.runtime.snapshotFlow { busy to progress }.collect { (b, p) -> if (b != null) CartService.update(ctx, b, p) } }
    val msgBefore = message; val undoBefore = undoOffer
    try { block() } finally {
        watch.cancel()
        CartService.stop(ctx, when {
            undoOffer != undoBefore -> undoOffer
            message != msgBefore -> message
            else -> "Done: ${label.trimEnd('…').lowercase()}."
        })
        busy = null; progress = null
    }
}

/**
 * Progress plus a charge-up: pulses (sound and buzz) that start faint and slow and get stronger and closer together
 * as the bar fills, until the release sound when it's done.
 */
internal fun CamViewModel.onProgress(quiet: Boolean = false): CameraCart.Progress {
    var next = 0f
    return CameraCart.Progress { done, total ->
        val p = done.toFloat() / total
        progress = p
        if (!quiet && p >= next && p < 1f) {
            if (sounds) fx.charge(p)
            if (haptics) buzz.charge(p)
            next = p + 0.07f * (1f - p) + 0.012f
        }
    }
}

/** [auto]: started by plugging in or opening the app; says nothing if there's no camera in the reader. */
/**
 * QuickDump: read everything, keep every photo in the library, then free the camera's album so you can get
 * straight back to taking pictures. The pictures stay in their slots (Show deleted / Undo / Recover still work)
 * until the camera takes new ones; the album is only changed after the library copies are written.
 */
fun CamViewModel.quickDump() = readCamera(dump = true)

fun CamViewModel.readCamera(auto: Boolean = false, dump: Boolean = false) = runOp(if (dump) "Moving all: reading photos…" else "Reading photos…", quiet = auto, onFile = false) { cam ->
    // Plugged in with Handheld Studio on screen: the photos pop in with their sounds like a tapped read. In the background, quiet.
    quietLoad = auto && !CartService.onScreen
    readSeed = System.nanoTime()
    cam.checkCamera()
    // Photos show up as they come off the cart: the album list arrives first, then each slot in turn.
    var order: List<CameraSave.Photo>? = null
    var lr: LiveRead? = null
    val ui = kotlinx.coroutines.CoroutineScope(Dispatchers.Main)
    ui.launch { finding = lr == null }
    val data = try {
        // Album list first, then the banks with the album's photos (in album order), then everything else.
        val firstSlots = { bank0: ByteArray -> CameraSave(bank0).photos.filter { !it.deleted }.sortedBy { it.index }.map { it.slot } }
        cam.readSave(onProgress(quiet = auto || loadEffect != LoadEffect.OFF || !gbMode), firstSlots) { buf, isRead ->
            if (order == null && isRead(CameraSave.ALBUM_END - 1)) {
                order = CameraSave(buf.copyOf(), cam.japanese).photos.filter { !it.deleted }
                val r = LiveRead(order!!.size).also { lr = it }
                ui.launch { live = r; finding = false }
            }
            val o = order ?: return@readSave
            val r = lr!!
            val ready = o.filter { it.index !in r.photos && isRead(CameraSave.slotOffset(it.slot)) && isRead(CameraSave.slotOffset(it.slot) + PICTURE_BYTES - 1) }
            if (ready.isNotEmpty()) {
                val snap = CameraSave(buf.copyOf(), cam.japanese)
                val got = ready.map { w -> snap.photos.first { it.index == w.index } }
                val snapshot = if (r.photos.size + got.size == r.count) CameraSave(buf.copyOf(), cam.japanese) else null
                ui.launch {
                    got.forEach { r.add(it) }
                    if (snapshot != null) {
                        busy = "Photos are in. Reading the rest…"
                        // Once their entrance is done, the real album takes over: photos can be opened, saved
                        // and shared while the rest loads. Cart actions wait for the whole save.
                        settleIn()
                        if (live === r) { letGo(); save = snapshot; partial = true; live = null }
                    }
                }
            }
        }
    } catch (e: Exception) {
        withContext(Dispatchers.Main) { live = null; finding = false }; throw e
    }
    val s = CameraSave(data, cam.japanese)
    // Let the last photos finish their entrance before the real album takes over.
    if (lr != null && !partial) settleIn()
    // An opened backup's photos were never on this read's cartridge: not "overwritten".
    val prev = save.takeIf { fileCart == null }
    withContext(Dispatchers.Main) { updateLost(prev, s); letGo(); save = s; live = null; partial = false; finding = false }
    saveSource = sourceLabel
    // The first time: the cartridge's own frames come along (about a second), so they're there in the viewer.
    val newFrames = runCatching { fetchCartFrames(cam) }.getOrDefault(0)
    val framesNote = if (newFrames > 0) " Kept its $newFrames frames too." else ""
    unlock(IntroStyle.DMG)
    sfx(Sfx.SHUTTER)
    if (!dump) { message = "Read ${s.activeCount} photo${if (s.activeCount == 1) "" else "s"} from the cartridge.$framesNote"; return@runOp }
    val keep = s.photos.filter { !it.deleted && !it.empty && it.slot >= 0 }
    if (keep.isEmpty()) { message = "No photos on the cartridge."; return@runOp }
    withContext(Dispatchers.Main) { busy = "Moving all: keeping ${keep.size} photos…" }
    val fresh = keep.filter { !inLibrary(it) }.distinctBy { it.pixels.contentHashCode() }
    library = withContext(Dispatchers.IO) { fresh.forEach { Library.add(ctx, it) }; Library.load(ctx) }
    // Only free the album once every photo is safely in the library.
    if (keep.any { !inLibrary(it) }) throw java.io.IOException("Couldn't keep them all, cartridge not changed.")
    cam.checkCamera()
    checkAlbum(cam, s)
    val album = s.albumWithout(keep.map { it.slot }.toSet())
    cam.writeAlbum(album)
    // The photos themselves fly off to the library (their spots empty); without the send, the stamp.
    if (gbMode && (truckOn || sendLookNow != SendLook.OFF)) playSend(keep, move = true, truck = truckOn) { save = s.withAlbum(album) }
    else explodeThen(keep.map { it.index }.toSet(), s.withAlbum(album), soft = true)
    undoAlbum = s.albumState; undoSlots = keep.map { it.slot }.toSet()
    sfx(Sfx.SAVED)
    undoOffer = "${keep.size} moved to the library, cartridge free.$framesNote"
}

/** Plays the explosion over [indices] and only then shows [after], so the slots burst before they empty. */
internal suspend fun CamViewModel.explodeThen(indices: Set<Int>, after: CameraSave, soft: Boolean = false) =
    animateOut(indices, soft) { save = after }

fun CamViewModel.pickDeleteLook(l: DeleteLook?) = deleteFx.set(l)
fun CamViewModel.pickReviveLook(l: ReviveLook?) = reviveFx.set(l)
/** The photos at [indices] (cartridge or library) go, as [look]; then [then] changes what's shown. [soft]: they can be recovered. */
internal suspend fun CamViewModel.animateOut(indices: Set<Int>, soft: Boolean, look: DeleteLook = deleteLook, then: suspend () -> Unit) {
    withContext(Dispatchers.Main) {
        // Outside GB mode they just fade. With deleted photos shown it stays where it is, marked: a look that takes it away stamps it instead.
        val l = (if (gbMode) look else if (soft) DeleteLook.STAMP else DeleteLook.EXPLODE).let { if (soft && showDeleted && !it.marks) DeleteLook.STAMP else it }
        if (l == DeleteLook.OFF) { sfx(Sfx.CLICK); then(); return@withContext }
        stamping = soft; outLook = l
        exploding = indices
        sfx(when (l) { DeleteLook.STAMP -> Sfx.STAMP; DeleteLook.EXPLODE -> Sfx.EXPLODE; DeleteLook.CORRUPT -> Sfx.GLITCH; DeleteLook.GLITCH -> Sfx.DYING; DeleteLook.TEAR -> Sfx.CLICK; else -> Sfx.SWISH })
        // A fade is all there at once, and over sooner than any of the looks.
        // Deleted photos shown and a look with a marked state of its own: into that, and it stays ([MarkFx]).
        val marking = gbMode && soft && showDeleted && l.ownMark
        val ms = if (!gbMode) FADE_MS + 20L else (if (marking) l.markMs else l.ms) + 60L * (indices.size - 1).coerceAtMost(10)
        if (marking) { repeat((ms / 120).toInt()) { sendTick(0.3f + 0.1f * (it % 3)); kotlinx.coroutines.delay(120) }; kotlinx.coroutines.delay(ms % 120) }
        else if (l == DeleteLook.SHRED) { repeat((ms / 90).toInt()) { sendTick(0.5f + 0.2f * (it % 2)); kotlinx.coroutines.delay(90) }; kotlinx.coroutines.delay(ms % 90) }
        else if (l == DeleteLook.POOF) { val at = (l.ms * POOF_AT).toLong(); kotlinx.coroutines.delay(at); sfx(Sfx.POP); sendTick(0.8f); kotlinx.coroutines.delay(ms - at) }
        // The rot crackles, closer and closer together; then a jolt for each twitch, weaker and weaker.
        else if (l == DeleteLook.GLITCH) { val run = l.ms - 50f; var at = 0f; suspend fun to(q: Float) { kotlinx.coroutines.delay(((q - at) * run).toLong().coerceAtLeast(1)); at = q }
            for (k in 1..12) { to(0.58f * kotlin.math.sqrt(k / 12f)); sendTick(0.2f + 0.05f * k) }
            Glitch.TWITCHES.forEachIndexed { k, q -> to(q); sendTick(0.9f - 0.14f * k) }; to(1f); kotlinx.coroutines.delay(ms - l.ms + 50) }
        // Uneven little buzzes, as it goes wrong.
        else if (l == DeleteLook.CORRUPT) { var left = ms; var k = 0; while (left > 0) { sendTick(0.35f + 0.2f * (k * 7 % 4)); val d = minOf(left, 60L + 45L * (k * 5 % 3)); kotlinx.coroutines.delay(d); left -= d; k++ } }
        else if (l == DeleteLook.TEAR || l == DeleteLook.ZOOM || l == DeleteLook.WARP) { var at = 0L; var ripped = l != DeleteLook.TEAR
            for ((f, level) in deleteTicks(l)) { val to = (f * l.ms).toLong(); kotlinx.coroutines.delay(to - at); at = to
                if (!ripped && f >= TORN_AT) { ripped = true; sfx(Sfx.SWISH) } else sendTick(level) }
            // Too small to see: gone with a pop.
            kotlinx.coroutines.delay(l.ms - at); if (l != DeleteLook.TEAR) sfx(Sfx.POP); kotlinx.coroutines.delay(ms - l.ms) }
        else kotlinx.coroutines.delay(ms)
        if (l == DeleteLook.FALL || l == DeleteLook.CORRUPT) sfx(Sfx.LAND)
        then()
        exploding = emptySet()
    }
}

/**
 * Deletes one photo from the camera's album, like the camera's own delete. Reads the camera first: if its
 * album no longer matches what is shown, nothing is written. Backs the save up before writing.
 */
/**
 * Checks that the album on the camera is still the one on screen, by reading just the album list (74 bytes):
 * instant, where reading the whole save takes seconds.
 */
internal fun CamViewModel.checkAlbum(cam: CartIo, shown: CameraSave) {
    if (!albumUnchanged(cam, shown)) throw changed()
}

internal fun CamViewModel.albumUnchanged(cam: CartIo, shown: CameraSave) =
    cam.readRange(CameraSave.ALBUM_START, CameraSave.ALBUM_END - CameraSave.ALBUM_START)
        .contentEquals(shown.data.copyOfRange(CameraSave.ALBUM_START, CameraSave.ALBUM_END))

/**
 * The album list can come out the same after photos are deleted and taken on the Game Boy (a new picture in the
 * slot the last one left), so the pictures themselves are compared too: 3.5 KB each, a fraction of a second.
 */
internal fun CamViewModel.pictureUnchanged(cam: CartIo, shown: CameraSave, slot: Int): Boolean {
    val at = CameraSave.slotOffset(slot)
    return cam.readRange(at, PICTURE_BYTES).contentEquals(shown.data.copyOfRange(at, at + PICTURE_BYTES))
}

internal fun CamViewModel.checkPictures(cam: CartIo, shown: CameraSave, slots: Collection<Int>) {
    if (slots.any { !pictureUnchanged(cam, shown, it) }) throw changed()
}

internal fun CamViewModel.changed() = java.io.IOException("The cartridge changed. Read it again first.")

fun CamViewModel.deletePhoto(photo: CameraSave.Photo) = deletePhotos(listOf(photo))

fun CamViewModel.deletePhotos(list: List<CameraSave.Photo>) {
    // The SD card's photos: off the card, with Undo, as on the cartridge.
    if (list.any { it.stereo != null && !it.inLibrary }) { deleteCardStereo(list.filter { it.stereo != null && !it.inLibrary }); return }
    if (list.any { it.inLibrary }) { removeFromLibrary(list.filter { it.inLibrary }); return }
    forgetUndos()
    val shown = save ?: return
    val targets = list.filter { it.slot >= 0 && !it.deleted }
    if (targets.isEmpty()) return
    runOp(if (targets.size == 1) "Deleting ${targets[0].title}…" else "Deleting ${targets.size} photos…") { cam ->
        cam.checkCamera()
        checkAlbum(cam, shown)
        // Deleting every photo frees them all whatever they show; otherwise make sure each one is still the same.
        if (targets.size < shown.activeCount) checkPictures(cam, shown, targets.map { it.slot })
        val album = shown.albumWithout(targets.map { it.slot }.toSet())
        cam.writeAlbum(album)
        saveSource = sourceLabel
        withContext(Dispatchers.Main) { hold() }
        explodeThen(targets.map { it.index }.toSet(), shown.withAlbum(album), soft = true)
        undoAlbum = shown.albumState; undoSlots = targets.map { it.slot }.toSet()
        undoOffer = if (targets.size == 1) "${targets[0].title} deleted from $cartName." else "${targets.size} photos deleted from $cartName."
    }
}

/** Puts the album back as it was before the last delete (or the library photos last put in the bin). */
fun CamViewModel.undoDelete() {
    goneFrames?.let { l -> goneFrames = null; sfx(Sfx.OPEN); storeKept((kept + l).sortedBy { it.id }); return }
    ownUndo?.let { (ids, files) -> ownUndo = null; unbin(ids, files); return }
    cardUndo?.let { d -> cardUndo = null; recoverCard(d); return }
    val shown = save ?: return
    val old = undoAlbum ?: return
    undoAlbum = null
    runOp("Putting them back…") { cam ->
        cam.checkCamera()
        checkAlbum(cam, shown)
        checkPictures(cam, shown, undoSlots)
        cam.writeAlbum(old)
        val after = shown.withAlbum(old)
        withContext(Dispatchers.Main) {
            save = after
            revive(after.photos.filter { it.slot in undoSlots && !it.deleted }.map { it.index }.toSet())
        }
        message = "Back on $cartName."
    }
}

fun CamViewModel.pickEraseLook(l: EraseLook?) = eraseFx.set(l)
/** Everything goes at once, the way it's set; plain mode just fades. */
internal suspend fun CamViewModel.eraseOut(indices: Set<Int>, then: suspend () -> Unit) = when {
    !gbMode || eraseLook == EraseLook.EXPLODE -> animateOut(indices, false, DeleteLook.EXPLODE, then)
    eraseLook == EraseLook.SHRED -> animateOut(indices, false, DeleteLook.SHRED, then)
    eraseLook == EraseLook.GLITCH -> animateOut(indices, false, DeleteLook.GLITCH, then)
    eraseLook == EraseLook.WARP -> animateOut(indices, false, DeleteLook.WARP, then)
    eraseLook == EraseLook.OFF -> then()
    else -> withContext(Dispatchers.Main) {
        val w = Wiping(indices); wiping = w
        kotlinx.coroutines.withTimeoutOrNull(2500) { w.swept.await() }
        then(); if (wiping === w) wiping = null
    }
}
fun CamViewModel.previewDelete(index: Int) = viewModelScope.launch { animateOut(setOf(index), true) { } }
fun CamViewModel.previewRevive(index: Int) = viewModelScope.launch { revive(setOf(index)) }
fun CamViewModel.previewErase(vararg index: Int) = viewModelScope.launch { eraseOut(index.toSet()) { } }

/** FlashGBX-style full erase: wipes everything incl. Game Face and settings. Backs up first. */
fun CamViewModel.eraseEverything(backup: Boolean) = runOp("Erasing save data…", onFile = false) { cam ->
    cam.checkCamera()
    if (backup) {
        Storage.saveSav(ctx, cam.readSave(onProgress()), "GBCamera-backup-${Storage.stamp()}")
        progress = null
    }
    cam.writeSave(CameraSave.erasedImage(), onProgress())
    // With a backup open, that's what is on screen, and nothing happens to it.
    val before = save
    if (fileCart == null) saveSource = sourceLabel
    if (fileCart == null) eraseOut(before?.photos?.filter { !it.deleted && it.slot >= 0 }?.map { it.index }?.toSet() ?: emptySet()) { save = CameraSave(CameraSave.erasedImage()) }
    message = if (backup) "Erased. Backup in Download/Handheld Studio." else "Save data erased."
}

internal suspend fun CamViewModel.revive(indices: Set<Int>) = withContext(Dispatchers.Main) {
    val l = if (gbMode) reviveLook else ReviveLook.GLOW
    if (l == ReviveLook.OFF || l == ReviveLook.REWIND && deleteLook == DeleteLook.OFF) { sfx(Sfx.CLICK); return@withContext }
    reviving = indices
    // Developing: it comes up tick by tick, and the chime is for the finished picture.
    if (l == ReviveLook.GLOW) { sfx(Sfx.HEAVENLY); kotlinx.coroutines.delay(l.ms) }
    else if (l == ReviveLook.REWIND && showDeleted && deleteLook.ownMark) { sfx(Sfx.SWISH); kotlinx.coroutines.delay(deleteLook.markMs); sfx(Sfx.LAND) }
    else if (l == ReviveLook.REWIND) { val ms = deleteLook.backMs; val all = deleteLook.ms
        // The ticks of the way out, backwards, and then it's in its place.
        sfx(Sfx.SWISH); var at = 0L
        for ((f, level) in deleteTicks(deleteLook).ifEmpty { (1..8).map { it / 9f to 0.8f - 0.08f * it } }.reversed()) { val to = (ms - f * all).toLong(); if (to < at) continue; kotlinx.coroutines.delay(to - at); at = to; sendTick(level) }
        kotlinx.coroutines.delay(ms - at); sfx(Sfx.LAND) }
    else { sfx(Sfx.CLICK); repeat(8) { kotlinx.coroutines.delay(l.ms / 8); sendTick(0.1f + 0.08f * it) }; sfx(Sfx.SAVED) }
    reviving = emptySet()
}

/** Puts a deleted photo back in the album, as the newest one. Its picture never left the camera. */
fun CamViewModel.recoverPhoto(photo: CameraSave.Photo) = recoverPhotos(listOf(photo))

/**
 * Puts deleted photos back. A photo still where it was just goes back in the album list. If the camera changed
 * since the read (its slot may hold a new picture by now), the phone still has the photo: it's copied into a
 * free slot and added to the album the camera has now.
 */
fun CamViewModel.recoverPhotos(list: List<CameraSave.Photo>) {
    // An Undo still offered would undo what's been done another way by now.
    undoOffer = null
    cardBinOf(list).takeIf { it.isNotEmpty() }?.let { recoverCard(it) }
    val own = list.filter { it.inLibrary && it.deleted }
    if (own.isNotEmpty()) unbin(own.mapNotNull { libraryItem(it)?.id }, own.mapNotNull { it.stereo?.uri?.toString() })
    if (list.any { it.inLibrary || it.stereo != null }) return
    val shown = save ?: return
    val targets = list.filter { it.slot >= 0 && it.deleted && !it.empty }
    if (targets.isEmpty()) return
    runOp(if (targets.size == 1) "Recovering ${targets[0].title}…" else "Recovering ${targets.size} photos…") { cam ->
        cam.checkCamera()
        val sameAlbum = albumUnchanged(cam, shown)
        var current = if (sameAlbum) shown else shown.withAlbum(cam.readRange(CameraSave.ALBUM_START, 37))
        val chosen = mutableListOf<Int>()
        var copied = false
        for (p in targets) {
            if (current.activeCount >= 30) throw java.io.IOException("${cartName.replaceFirstChar { it.uppercase() }} is full: delete a photo first.")
            val slot = if (sameAlbum && pictureUnchanged(cam, shown, p.slot)) p.slot else {
                val inUse = current.photos.filter { !it.deleted }.map { it.slot }.toSet()
                val keep = if (sameAlbum) targets.map { it.slot }.toSet() else emptySet()
                val free = (0 until 30).filter { it !in inUse && it !in chosen && it !in keep }
                if (free.isEmpty()) throw java.io.IOException("${cartName.replaceFirstChar { it.uppercase() }} is full: delete a photo first.")
                // Prefer a slot that was empty when read, so no deleted picture gets overwritten when it needn't be.
                val s = free.minBy { s -> if (shown.photos.firstOrNull { it.slot == s }?.empty == true) 0 else 1 }
                val from = CameraSave.slotOffset(p.slot)
                // Only the photo's own bytes (picture, thumbnail, its info block and copy). The rest of a slot is
                // shared camera data (owner info in slot 0, sensor calibration in others); overwriting it with
                // another slot's bytes can make the camera wipe the save at its next start.
                cam.writeRange(CameraSave.slotOffset(s), shown.data.copyOfRange(from, from + CameraSave.SLOT_PHOTO_BYTES))
                copied = true
                s
            }
            chosen += slot
            current = current.withAlbum(current.albumWith(slot))
        }
        cam.writeAlbum(current.albumState)
        // After copying, the rest of the phone's copy is out of date, so read the camera again.
        val after = if (copied) CameraSave(cam.readSave(onProgress()), cam.japanese || shown.japanese).also { progress = null } else current
        saveSource = sourceLabel
        withContext(Dispatchers.Main) {
            hold(); save = after
            revive(after.photos.filter { it.slot in chosen && !it.deleted }.map { it.index }.toSet())
        }
        message = if (targets.size == 1) "${targets[0].title} is back on $cartName." else "${targets.size} photos are back on $cartName."
    }
}

/** Whether [p] can get a comment: kept photos, and the camera's own whose info block checks out. */
fun CamViewModel.canComment(p: CameraSave.Photo) = !p.deleted && !p.empty && p.stereo == null &&
    (p.inLibrary || p.slot >= 0 && save?.let { PhotoInfo.sound(it.infoBlock(p.slot)) } == true)

/** Writes [comment] with [p] ("" takes it off): in the library, or on the camera as the camera itself does. */
fun CamViewModel.setComment(p: CameraSave.Photo, comment: String) {
    if (p.inLibrary) { commentLibrary(p, PhotoInfo.fit(comment, null)); return }
    writeInfo(p, "Writing the comment…") { was, japanese -> PhotoInfo.withComment(was, comment, japanese) ?: throw java.io.IOException("This photo can't have a comment.") }
}

/** Writes [p]'s hotspots on the camera. */
fun CamViewModel.setHotspots(p: CameraSave.Photo, spots: List<Hotspot>) =
    writeInfo(p, "Writing the hotspots…") { was, _ -> PhotoInfo.withHotspots(was, spots) ?: throw java.io.IOException("This photo can't have hotspots.") }

/** Puts what [make] makes of [p]'s info block (and whether the camera is Japanese) on the camera. */
private fun CamViewModel.writeInfo(p: CameraSave.Photo, doing: String, make: (ByteArray, Boolean) -> ByteArray) {
    val shown = save ?: return
    if (p.slot < 0) return
    runOp(doing) { cam ->
        cam.checkCamera()
        checkAlbum(cam, shown)
        checkPictures(cam, shown, listOf(p.slot))
        val at = CameraSave.slotOffset(p.slot) + GbPicture.INFO_AT
        val was = shown.infoBlock(p.slot)
        if (!cam.readRange(at, GbPicture.INFO_BYTES).contentEquals(was)) throw changed()
        val new = make(was, shown.japanese || cam.japanese)
        // One copy after the other: whatever happens in between, one of them is whole.
        val half = new.size / 2
        cam.writeRange(at, new.copyOf(half)); cam.writeRange(at + half, new.copyOfRange(half, new.size))
        saveSource = sourceLabel
        withContext(Dispatchers.Main) { save = shown.withInfo(p.slot, new) }
        sfx(Sfx.SAVED)
    }
}

/** Wipes deleted photos' pictures from the camera for good: they can't be recovered after this. */
fun CamViewModel.forgetPhotos(list: List<CameraSave.Photo>) {
    undoOffer = null
    // Photos on this phone; the SD card's bin. Never the cartridge's along with them.
    if (list.any { it.inLibrary || it.stereo != null }) { viewModelScope.launch {
        list.filter { !it.inLibrary && it.deleted }.takeIf { it.isNotEmpty() }?.let { forgetCard(it) }
        list.filter { it.inLibrary && (it.deleted || binHours == 0) }.takeIf { it.isNotEmpty() }?.let { eraseOwn(it) } }; return }
    val shown = save ?: return
    val targets = list.filter { it.slot >= 0 && it.deleted }
    if (targets.isEmpty()) return
    runOp(if (targets.size == 1) "Deleting ${targets[0].title} for good…" else "Deleting ${targets.size} photos for good…") { cam ->
        cam.checkCamera()
        checkAlbum(cam, shown)
        checkPictures(cam, shown, targets.map { it.slot })
        var after = shown
        for (p in targets) {
            cam.writeRange(CameraSave.slotOffset(p.slot), ByteArray(CameraSave.SLOT_PICTURE_BYTES))
            after = after.withSlotWiped(p.slot)
        }
        saveSource = sourceLabel
        withContext(Dispatchers.Main) { hold() }
        eraseOut(targets.map { it.index }.toSet()) { save = after }
        message = if (targets.size == 1) "${targets[0].title} is gone for good." else "${targets.size} photos are gone for good."
    }
}

fun CamViewModel.restoreSave(uri: Uri) = viewModelScope.launch {
    val data = try {
        bytes(uri)
    } catch (e: Exception) { sfx(Sfx.ERROR); message = why(e); return@launch }
    // An LSDj save is just as big: only one with the camera's marks may go on the cartridge.
    if (data.size != CameraSave.SAVE_SIZE || !CameraSave(data).real) { sfx(Sfx.ERROR); message = "That's not a Game Boy Camera backup."; return@launch }
    // Some of the backup's photos hop into the cartridge and push for as long as the write takes.
    val written = kotlinx.coroutines.CompletableDeferred<Boolean>()
    val inIt = runCatching { CameraSave(data).photos.filter { !it.deleted && !it.empty } }.getOrDefault(emptyList())
    val pics = inIt.take(3).mapIndexed { i, p -> CameraSave.Photo(CameraSave.RESTORE_BASE + i, -1, p.width, p.height, p.pixels, deleted = false, empty = false) }
    val started = runOp("Writing save…", onFile = false, onDone = { written.complete(it) }) { cam ->
        cam.checkCamera()
        val backup = cam.readSave(onProgress())
        Storage.saveSav(ctx, backup, "GBCamera-backup-${Storage.stamp()}")
        cam.writeSave(data, onProgress())
        // The cartridge is what's shown now, unless an opened backup still has unsaved changes.
        if (!backupChanged) withContext(Dispatchers.Main) {
            fileCart = null; backupUri = null
            letGo(); save = CameraSave(data); saveSource = sourceLabel
        }
        sfx(Sfx.SAVED); message = "Save written. Old one backed up."
    }
    if (started) playSend(pics, move = false, toCart = true, result = written, count = inIt.size)
}
