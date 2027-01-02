package dev.oddgadgets.handheldstudio

import android.graphics.Bitmap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.findRootCoordinates
import androidx.lifecycle.viewModelScope
import dev.oddgadgets.handheldstudio.CamViewModel.Companion.PRINT_FRAME
import dev.oddgadgets.handheldstudio.CamViewModel.Companion.PRINT_GRAYS
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// [CamViewModel], part of it by subject: photos going between the cartridge and the library. What it remembers stays in the class.

fun CamViewModel.pickBundleLook(l: BundleLook?) = bundleFx.set(l)
fun CamViewModel.pickGrowPhotos(on: Boolean) { growPhotos = on; prefs.edit().putBoolean("growPhotos", on).apply() }
fun CamViewModel.pickMoveTruck(on: Boolean) { moveTruck = on; prefs.edit().putBoolean("moveTruck", on).apply() }
fun CamViewModel.pickTruckSign(l: TruckSign) { truckSign = l; prefs.edit().putInt("truckSign", l.ordinal).apply() }
fun CamViewModel.previewMove() = viewModelScope.launch {
    val p = effectPhoto
    playSend(List(4) { CameraSave.Photo(CameraSave.PREVIEW - it, -1, p.width, p.height, p.pixels, deleted = false, empty = false) }, move = false, truck = truckOn)
}
fun CamViewModel.pickSendLook(l: SendLook?) = sendFx.set(l)
fun CamViewModel.pickCombineLook(l: CombineLook?) = combineFx.set(l)
/** Told by the screen. Switching there mid-way ends the trip to the menu; the photos arrive on the page instead. */
fun CamViewModel.libraryPage(on: Boolean) {
    onLibraryPage = on
    if (!on) return
    sending?.takeIf { !it.toCart && !it.toFile }?.let { sending = null; menuPeek = false; it.done.complete(Unit) }
    combining?.let { it.stays = it.stays || !it.leaving }
}
/**
 * Plays the combine (GB mode, not Off) and returns when it's done. On the Library page the result is still up
 * then, waiting for [landing] to put it on its spot; elsewhere it has flown onto the menu's Library item.
 */
internal suspend fun CamViewModel.playCombine(shots: List<CameraSave.Photo>, channels: List<Int>, result: CameraSave.Photo, mix: CombineMix, frameMs: Int = 0,
                                at: List<Pair<Int, Int>>? = null): Combining? {
    if (!gbMode || combineLookNow == CombineLook.OFF || shots.isEmpty()) return null
    val c = Combining(shots.take(MANY), channels.take(MANY), result, combineLookNow, towardRight(), mix, frameMs, stays = onLibraryPage, at = at?.take(MANY))
    if (!onLibraryPage) stillPage()
    return withContext(Dispatchers.Main) {
        combining?.done?.complete(Unit)
        landPage = Page.LIBRARY
        combining = c
        // Its own length and a little over, so no style is cut short.
        kotlinx.coroutines.withTimeoutOrNull(c.ms.toLong() + 1500) { c.done.await() }
        if (c.stays && combining === c) return@withContext c
        // Another one started meanwhile: that one lands.
        if (combining === c) { combining = null; landOnLibrary() }
        null
    }
}
fun CamViewModel.pickSaveStyle(s: SaveStyle?) = saveFx.set(s)
fun CamViewModel.pickPrintLook(on: Boolean) { printLook = on; prefs.edit().putBoolean("printLook", on).apply() }
/** The photos coming out of a little printer; without it, just the sound. */
internal suspend fun CamViewModel.playPrint(photos: List<CameraSave.Photo>) {
    if (!gbMode || !printLook || photos.isEmpty()) { sfx(Sfx.PRINT); return }
    val p = Printing(photos)
    printing?.done?.complete(Unit); printing = p
    try { kotlinx.coroutines.withTimeoutOrNull(5000) { p.done.await() } } finally { if (printing === p) printing = null }
}
fun CamViewModel.pickPageLook(l: PageLook?) {
    pageFx.set(l)
    if (pageLook != PageLook.OFF) pageTurn = PageTurn(pageLook, forward = true, steps = if (theme == IntroStyle.GBA) 16 else 4, preview = true, change = null)
}
/** Goes to another page by way of the effect; [change] always happens, right away when there's none. */
fun CamViewModel.turnPage(forward: Boolean, menu: Boolean, change: () -> Unit) {
    pageTurn?.swap(); pageSwap?.swap(); pageLeft()
    if (!gbMode || pageLook == PageLook.OFF) { change(); return }
    // The Player look moves between pages with its bottom buttons only, as on the console: no turn.
    if (playerLook) { change(); return }
    // 3DS: straight out and in, with a bounce.
    if (ctrLook) { if (extrasOn) pageLeaving = change else change(); return }
    val turn = PageTurn(pageLook, forward, steps = if (theme == IntroStyle.GBA) 16 else 4, change = change)
    if (menu && pageLook == PageLook.SLIDE) pageSwap = turn else { menuShut = menu; pageTurn = turn }
}
fun CamViewModel.pickShotLook(on: Boolean) { shotLook = on; prefs.edit().putBoolean("shotLook", on).apply() }
/** Knocks [p]'s dock button once (Super and Player), as each of the Player's sent blocks hits it. */
fun CamViewModel.knockDock(p: Page) { if (docked) { dockHitPage = p; dockHit++ } }
/** Which side things leave by for the library: the menu's side, or with a dock the side its button is on. */
fun CamViewModel.towardRight(): Boolean = if (!docked) menuRight else dockIcons[landPage]?.takeIf { it.isAttached }?.let {
    it.localToRoot(androidx.compose.ui.geometry.Offset(it.size.width / 2f, 0f)).x > it.findRootCoordinates().size.width / 2f } ?: menuRight
/** Where a dock button is (its middle, root coordinates), in the themes that have a dock. */
fun CamViewModel.dockAt(p: Page): androidx.compose.ui.geometry.Offset? = dockIcons[p]?.takeIf { docked && it.isAttached }
    ?.let { it.localToRoot(androidx.compose.ui.geometry.Offset(it.size.width / 2f, it.size.height / 2f)) }
fun CamViewModel.shotLanded(slot: Int? = null, onto: Long? = null) { if (onto != null) arrivals.remove(onto); if (slot != null || onto != null) { sfx(Sfx.LAND); sendTick(0.6f); return }; if (docked) { dockHitPage = Page.LIBRARY; dockHit++ } else menuHit++; sfx(Sfx.LAND); sendTick(0.4f) }
fun CamViewModel.drawPhoto(p: CameraSave.Photo) { drawing = photoJob(p) }
private fun CamViewModel.photoJob(p: CameraSave.Photo, title: String = "Draw", size: String = "", others: List<Draw.Job> = emptyList()): Draw.Job =
    Draw.Job(p.width, p.height, p.pixels, title, "Keep in library", size = size, others = others, color = p.color) { px, over -> keepDrawing(p, px, over) }
/** An empty sheet: a photo's size, the whole screen's, or Mario Paint's in colour once there's something of its ([paint]: that one first). */
fun CamViewModel.drawNew(paint: Boolean = false) {
    fun sheet(w: Int, h: Int, color: ColorCombine.Layers? = null) = CameraSave.Photo(98, -1, w, h, ByteArray(w * h), deleted = false, empty = false, color = color)
    val sizes = listOfNotNull("Photo" to sheet(GbPicture.W, GbPicture.H), "Big" to sheet(160, 144),
        if (paintFound || paintSheets != null) MarioPaint.NAME to sheet(MarioPaint.W, MarioPaint.H, MarioPaint.layers(MarioPaint.W, MarioPaint.H, IntArray(MarioPaint.W * MarioPaint.H))) else null)
    val jobs = sizes.sortedBy { paint && it.first != MarioPaint.NAME }
    sfx(Sfx.OPEN); drawing = photoJob(jobs[0].second, "New drawing", jobs[0].first, jobs.drop(1).map { (n, p) -> photoJob(p, "New drawing", n) })
}
/**
 * Draw a border in the four shades: a new one (thin, the photo's own 160 × 144, or wide like a Super Game Boy's),
 * one drawn before (changed in place), or any other frame or border (drawn on a copy, turned into four shades).
 */
fun CamViewModel.drawBorder(from: KeptFrame? = null) = viewModelScope.launch {
    sfx(Sfx.OPEN)
    if (from == null) { val wide = borderJob("New frame or border", null, around = true, size = "Border"); drawing = borderJob("New frame or border", null, around = false, size = "Frame", others = listOf(wide)); return@launch }
    val src = withContext(Dispatchers.IO) { keptPicture(from, PRINT_FRAME) }
    drawing = borderJob("Draw on ${from.name}", src, from.around, from.player, from.takeIf { it.own && it.shades })
}
/** Draws on the picked frame. */
fun CamViewModel.drawPicked() { myPick?.let { drawBorder(it) } }
/** Whether Draw can open [f]: everything but the frames taller than the screen. */
fun CamViewModel.drawable(f: KeptFrame) = f.around || !tall(f)
internal suspend fun CamViewModel.borderJob(title: String, src: Bitmap?, around: Boolean, player: Boolean = false, mine: KeptFrame? = null, size: String = "", others: List<Draw.Job> = emptyList()): Draw.Job {
    val w = if (!around) 160 else if (player) PlayerBorders.W else SgbBorder.W; val h = if (!around) 144 else if (player) PlayerBorders.H else SgbBorder.H
    val sw = if (!around) GbPicture.W else if (player) PlayerBorders.SCREEN_W else 160; val sh = if (!around) GbPicture.H else if (player) PlayerBorders.SCREEN_H else 144
    val hole = android.graphics.Rect((w - sw) / 2, (h - sh) / 2, (w + sw) / 2, (h + sh) / 2)
    val px = withContext(Dispatchers.Default) {
        val argb = IntArray(w * h).also { a -> src?.takeIf { it.width == w && it.height == h }?.getPixels(a, 0, w, 0, 0, w, h) }
        // Each pixel to the nearest of four greys by its brightness; a new one starts light grey.
        Draw.clear(ByteArray(w * h) { i -> if (src == null) 1 else argb[i].let { c -> if (c ushr 24 < 128) 0 else
            (3 - (((c shr 16 and 255) * 3 + (c shr 8 and 255) * 6 + (c and 255)) / 10 + 42) / 85).coerceIn(0, 3) }.toByte() }, w, hole)
    }
    return Draw.Job(w, h, px, title, "Keep", hole, size, others) { made, _ -> keepDrawnBorder(made, w, h, hole, player, mine, around) }
}
internal fun CamViewModel.keepDrawnBorder(px: ByteArray, w: Int, h: Int, hole: android.graphics.Rect, player: Boolean, replaces: KeptFrame?, around: Boolean) = viewModelScope.launch {
    // Greys like a cartridge's frames ([PhotoRenderer.recolor] draws them in the palette); the screen's place see-through.
    val b = Bitmap.createBitmap(IntArray(w * h) { i -> if (hole.contains(i % w, i / w)) (if (player) PRINT_FRAME.argb(3) else 0) else PRINT_FRAME.argb(px[i].toInt()) }, w, h, Bitmap.Config.ARGB_8888)
    val f = keepFrame(replaces?.name ?: "Drawn border", b, around = around, shades = true, player = player, own = true)
    if (replaces != null && replaces.id != f.id) {
        // In the old one's place in the list, with its name.
        val i = kept.indexOfFirst { it.id == replaces.id }.coerceAtLeast(0); val rest = kept.filter { it.id != replaces.id && it.id != f.id }
        storeKept(rest.take(i) + f.copy(name = replaces.name) + rest.drop(i))
    }
    if (around) pickAround(f.id) else pickMyFrame(f.id); sfx(Sfx.SAVED); message = "Border kept."
}
fun CamViewModel.pickCameraFont(name: String?) { cameraFont = name; prefs.edit().putString("cameraFontName", name).apply(); sfx(Sfx.CLICK) }
/** Its fonts sit in its first banks (4 and 6 in the builds seen); only those are looked through. */
internal suspend fun CamViewModel.keepPhotoFonts(banks: Int, bank: (Int) -> ByteArray) {
    if (photoFonts.isNotEmpty()) return
    val got = withContext(Dispatchers.Default) { (1 until minOf(banks, 16)).flatMap { VwfFont.find(bank(it)) }.filter { VwfFont.glyphs(it) != null } }
    if (got.isEmpty()) return
    withContext(Dispatchers.IO) { got.forEachIndexed { k, d -> CartFont.store(ctx, d, VwfFont.file(k)) } }
    photoFonts = got
}
/** The small letters and the kanji out of a camera's banks ([CartFont.SMALL_BANK], [CartFont.BANK], [CartFont.MORE_BANK]). The Japanese camera's win: they have the kana too. */
internal suspend fun CamViewModel.keepSmallAndKanji(small: ByteArray, bank: ByteArray, more: ByteArray) {
    val (a, b) = withContext(Dispatchers.Default) { CartFont.findSmall(small) to CartFont.findKanji(bank, more) }
    if (a != null && cameraSmall == null) { withContext(Dispatchers.IO) { CartFont.store(ctx, a, CartFont.SMALL_FILE) }; cameraSmall = a }
    if (b != null && b.size > (cameraKanji?.size ?: 0)) { withContext(Dispatchers.IO) { CartFont.store(ctx, b, CartFont.KANJI_FILE) }; cameraKanji = b }
}
internal suspend fun CamViewModel.keepMoreFonts(bank: ByteArray) {
    if (cameraMoreFonts.size == CartFont.MORE.size) return
    val got = withContext(Dispatchers.Default) { CartFont.MORE.mapIndexedNotNull { k, (name, at) -> CartFont.find(bank, at)?.let { Triple(k, name, it) } } }
    if (got.isEmpty()) return
    withContext(Dispatchers.IO) { got.forEach { (k, _, d) -> CartFont.store(ctx, d, CartFont.moreFile(k)) } }
    cameraMoreFonts = got.associate { it.second to it.third }
}
internal suspend fun CamViewModel.keepCameraFont(bank: ByteArray) {
    if (cameraFontData != null) return
    val d = withContext(Dispatchers.Default) { CartFont.find(bank) } ?: return
    withContext(Dispatchers.IO) { CartFont.store(ctx, d) }; cameraFontData = d
}
internal suspend fun CamViewModel.keepAlbum(edition: String, bank: (Int) -> ByteArray) {
    if (cameraAlbum.containsKey(edition)) return
    keepPictures(edition, withContext(Dispatchers.Default) { CartAlbum.find(bank) })
}
internal suspend fun CamViewModel.keepPictures(edition: String, l: List<ByteArray>) {
    if (l.isEmpty()) return
    withContext(Dispatchers.IO) { CartAlbum.store(ctx, edition, l) }
    prefs.edit().putString("albumName:${CartAlbum.file(edition)}", edition).apply()
    cameraAlbum = cameraAlbum + (edition to l)
}
/** Copies of the camera's pictures [l] into the library (ones already there are skipped). */
fun CamViewModel.keepAlbumPictures(l: List<Pair<String, ByteArray>>) = viewModelScope.launch {
    val photos = l.mapIndexed { k, (ed, px) -> CameraSave.Photo(k, -1, CartAlbum.size(ed).first, CartAlbum.size(ed).second, px, deleted = false, empty = false, label = "$ed picture") }.filterNot(::inLibrary)
    if (photos.isEmpty()) { sfx(Sfx.CLICK); message = "They're already in the library."; return@launch }
    val now = System.currentTimeMillis()
    landing(null, if (photos.size == 1) "It's in the library." else "${photos.size} pictures in the library.") {
        library = withContext(Dispatchers.IO) { photos.forEachIndexed { k, p -> Library.add(ctx, p, now + k) }; Library.load(ctx) }
    }
}
internal suspend fun CamViewModel.keepSymbols(bank: ByteArray) {
    if (cameraSymbols.isNotEmpty()) return
    val l = withContext(Dispatchers.Default) { CartSymbols.find(bank) }
    if (l.isNotEmpty()) { withContext(Dispatchers.IO) { CartSymbols.store(ctx, l) }; cameraSymbols = l }
}
/** Its face parts and pictures (banks 0x2C and 0x2D, [two]), once per edition: another one's are added to them. */
internal suspend fun CamViewModel.keepStamps(two: ByteArray, name: String) {
    val (faces, pics) = withContext(Dispatchers.Default) { CartStamps.find(two) to CartPics.find(two) }
    fun List<Draw.Stamp>.and(more: List<Draw.Stamp>) = this + more.filter { m -> none { it.w == m.w && it.h == m.h && it.px.contentEquals(m.px) } }
    val f = cameraStamps.and(faces); val p = cameraPics.and(pics)
    withContext(Dispatchers.IO) { if (faces.isNotEmpty()) CartStamps.store(ctx, f); if (pics.isNotEmpty()) CartPics.store(ctx, p) }
    cameraStamps = f; cameraPics = p; prefs.edit().putBoolean("cameraStamps:$name", true).apply()
}
/** A drawing kept as a new photo; it flies from the drawing onto its tile (or the menu). */
internal fun CamViewModel.keepDrawing(src: CameraSave.Photo, px: ByteArray, over: IntArray?) = viewModelScope.launch {
    // A grey photo gone into colour: under the drawing it stays, in the nearest of the 64 colours a camera's three photos give.
    val c = src.color?.drawn(over) ?: over?.let { o -> ColorCombine.Layers(src.width, src.height, listOf(16, 8, 0).map { s -> ByteArray(px.size) { i -> (3 - ((palette.argb(px[i].toInt()) shr s and 255) + 42) / 85).toByte() } } + null, over = o) }
    val p = CameraSave.Photo(98, -1, src.width, src.height, c?.grey() ?: px, deleted = false, empty = false, label = "Drawing", color = c)
    try {
        val had = library.mapTo(HashSet()) { it.id }
        library = withContext(Dispatchers.IO) { if (c != null) Library.addColor(ctx, c, name = p.title) else Library.add(ctx, p); Library.load(ctx) }
        sfx(Sfx.SAVED); flyShot(p, drawAt, onto = library.firstOrNull { it.id !in had }?.id); message = "It's in the library."
    } catch (e: Exception) { sfx(Sfx.ERROR); message = why(e) }
}
internal fun CamViewModel.flyShot(p: CameraSave.Photo, from: androidx.compose.ui.geometry.Rect? = finder, slot: Int? = null, onto: Long? = null) {
    val f = from?.takeIf { gbMode && shotLook && shots.size < MANY }
    if (f == null) { onto?.let { arrivals.remove(it) }; return }
    shots += Shot(p, f, slot, onto)
}
fun CamViewModel.previewShot(from: androidx.compose.ui.geometry.Rect) { if (shots.size < MANY) shots += Shot(effectPhoto, from) }
fun CamViewModel.pickExtraFx(on: Boolean) { extraFx = on; prefs.edit().putBoolean("extraFx", on).apply(); if (on) viewModelScope.launch { val p = effectPhoto; when (extrasShown++ % 3) { 0 -> playExtra(Extra.Kind.POST, listOf(p)); 1 -> playExtra(Extra.Kind.FILM, List(4) { p }); else -> playFrames(emptyList(), p) } } }
internal suspend fun CamViewModel.playKeep(from: Shown) = withContext(Dispatchers.Main) {
    val k = Keeping(from); keeping?.done?.complete(Unit); keeping = k
    kotlinx.coroutines.withTimeoutOrNull(4000) { k.done.await() }
    if (keeping === k) keeping = null
}
/** Frame [id] is still on its way to its tile. */
fun CamViewModel.frameComing(id: Long) = id in framesDue || framesOut?.let { f -> f.home && f.ids.indexOf(id).let { it >= 0 && !f.landed(it) } } == true
/** Frames just read come out of the port; [sample] stands in for them in the preview. */
internal suspend fun CamViewModel.playFrames(frames: List<KeptFrame>, sample: CameraSave.Photo? = null) = withContext(Dispatchers.Main) {
    if (!extrasOn) return@withContext
    val some = frames.take(FRAMES_FLY)
    try {
        framesDue = some.map { it.id }.toSet()
        // Their tiles need a moment to be there.
        if (some.isNotEmpty()) kotlinx.coroutines.delay(160)
        val out = withContext(Dispatchers.Default) { sample?.let { p -> val b = evenPixels(PhotoRenderer.render(p, palette)).asImageBitmap(); List(9) { b } } ?: tryPhoto.let { p -> some.map { f -> (if (f.around) evenPixels(framed(p, paletteWith(f), border = f), 2) else evenPixels(framed(p, mode = FrameMode.CUSTOM, mine = f, border = null))).asImageBitmap() } } }
        if (out.isEmpty() || sample == null && out.size != some.size) return@withContext
        val home = sample == null && (onFramesPage && !photoOpen || some.any { frameSpots[it.id]?.isAttached == true })
        landPage = Page.FRAMES
        val f = FramesOut(out, some.map { it.id }, home, inside = photoOpen); framesOut?.done?.complete(Unit); framesOut = f; framesDue = emptySet()
        kotlinx.coroutines.withTimeoutOrNull(f.ms.toLong() * 2 + 3000) { f.done.await() }
        if (framesOut === f) { framesOut = null; if (!home && !photoOpen) landOnLibrary() }
    } finally { framesDue = emptySet() }
}
suspend fun CamViewModel.playExtra(kind: Extra.Kind, photos: List<CameraSave.Photo>, at: androidx.compose.ui.geometry.Offset? = null) {
    if (!gbMode || (!extraFx && kind != Extra.Kind.GROW) || photos.isEmpty()) return
    val e = Extra(kind, photos, at)
    extra?.done?.complete(Unit); extra = e
    kotlinx.coroutines.withTimeoutOrNull(kind.ms.toLong() + 1500) { e.done.await() }
    if (extra === e) extra = null
}
/** [plain]: saved without its palette, frame and screen look. With a photo open a copy of its picture goes in, right there. */
suspend fun CamViewModel.playSave(kind: SaveFx.Kind, photos: List<CameraSave.Photo> = emptyList(), plain: Boolean = false) {
    if (!gbMode || !saveLook) return
    val s = Saving(kind, photos, saveStyleNow, shown?.takeIf { photoOpen }?.invoke()?.let { if (plain) Shown(it.at, evenPixels(PhotoRenderer.render(photos[0], PRINT_GRAYS)).asImageBitmap()) else it })
    withContext(Dispatchers.Main) {
        saving?.done?.complete(Unit)
        saving = s
        kotlinx.coroutines.withTimeoutOrNull(5000) { s.done.await() }
        if (saving === s) saving = null
    }
}

fun CamViewModel.toggleFindSets() { findSets = !findSets; prefs.edit().putBoolean("findSets", findSets).apply() }
/** The ones on the cartridge that aren't a color picture in the library yet. */
fun CamViewModel.colorSets(save: CameraSave): List<List<CameraSave.Photo>> {
    val made = library.filter { it.binnedAt == null }.flatMap { it.color?.layers.orEmpty().toList() }.filterNotNull()
    return ColorSets.find(save.photos.filter { !it.deleted && !it.empty }.sortedBy { it.index }).filter { l -> l.none { p -> made.any { it.contentEquals(p.pixels) } } }
}
/** Exposure brackets on the cartridge (not color sets), for an HDR merge, unless that merge is in the library already. */
fun CamViewModel.hdrSets(save: CameraSave, colors: List<List<CameraSave.Photo>>): List<List<CameraSave.Photo>> {
    // Not photos already merged or made into a colour picture.
    val made = library.filter { it.binnedAt == null }.flatMap { it.parts.orEmpty().map { p -> p.pixels } + it.color?.layers.orEmpty().filterNotNull() }
    return ColorSets.brackets(save.photos.filter { !it.deleted && !it.empty }.sortedBy { it.index })
        .filter { l -> colors.none { c -> c.any { it in l } } && l.none { p -> made.any { it.contentEquals(p.pixels) } } }
}
fun CamViewModel.pickLostReads(n: Int) { lostReads = n; prefs.edit().putInt("lostReads", n).apply(); if (n == 0) lostLeft = emptyList() }
fun CamViewModel.isLost(p: CameraSave.Photo) = p.index in CameraSave.LOST_BASE until CameraSave.LIBRARY_BASE
/** Drops overwritten photos from the list (they're not on the cartridge, so nothing is written). */
fun CamViewModel.forgetLost(list: List<CameraSave.Photo>) = viewModelScope.launch {
    val keys = list.map { it.pixels.contentHashCode() }.toSet()
    animateOut(list.map { it.index }.toSet(), soft = true) { lostLeft = lostLeft.filter { it.first.pixels.contentHashCode() !in keys } }
}
/** Overwritten photos back onto the cartridge: once they're written they return on their new spots. */
fun CamViewModel.putBack(list: List<CameraSave.Photo>) = putOnCamera(list, back = true)
internal fun CamViewModel.updateLost(prev: CameraSave?, now: CameraSave) {
    if (lostReads == 0) { lostLeft = emptyList(); return }
    fun key(p: CameraSave.Photo) = p.pixels.contentHashCode()
    val present = now.photos.filter { !it.empty }.map(::key).toSet()
    // Earlier ones count down (and go once they're back on the camera).
    val older = lostLeft.filter { (p, n) -> n != 1 && key(p) !in present }.map { (p, n) -> p to (if (n < 0) n else n - 1) }
    // Only when it's the same camera: the same Game Face, or some of the same pictures.
    val same = prev != null && ((!now.gameFace.empty && prev.gameFace.pixels.contentEquals(now.gameFace.pixels)) ||
        prev.photos.any { !it.empty && it.slot >= 0 && key(it) in present })
    val seen = older.map { key(it.first) }.toMutableSet()
    // Another cartridge (or this one wiped and refilled): the last read's photos that aren't kept in the library yet,
    // so swapping cartridges never quietly loses them. Deleted ones only count on the same camera.
    val fresh = prev?.photos.orEmpty().filter { !it.empty && it.slot >= 0 && key(it) !in present &&
        (if (same) true else !it.deleted && key(it) !in libraryHashes) && seen.add(key(it)) }
    lostLeft = (older + fresh.map { it to lostReads }).mapIndexed { i, (p, n) ->
        CameraSave.Photo(CameraSave.LOST_BASE + i, -1, p.width, p.height, p.pixels, deleted = false, empty = false,
            label = "Overwritten ${p.title.lowercase()}".takeIf { p.label == null } ?: p.label, stem = "Overwritten-${p.fileStem}", info = p.info) to n
    }
}
