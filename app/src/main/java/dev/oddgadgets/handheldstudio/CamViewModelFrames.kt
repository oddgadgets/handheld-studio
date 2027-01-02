package dev.oddgadgets.handheldstudio

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewModelScope
import dev.oddgadgets.handheldstudio.CamViewModel.Companion.FOLLOW
import dev.oddgadgets.handheldstudio.CamViewModel.Companion.PRINT_FRAME
import dev.oddgadgets.handheldstudio.CamViewModel.Companion.PRINT_GRAYS
import dev.oddgadgets.handheldstudio.CamViewModel.Kept
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// [CamViewModel], part of it by subject: frames, borders and the letters read off cameras. What it remembers stays in the class.

/** [f] as it goes on a photo: your own picture placed in 160 × 144, a cartridge's in [pal], a border as it is. */
fun CamViewModel.keptPicture(f: KeptFrame, pal: Palette = palette): Bitmap? {
    val key = f to pal.colors.takeIf { f.shades }
    return keptPictures[key] ?: KeptFrames.picture(ctx, f.id)?.let { if (f.around) { if (f.own && f.shades) PhotoRenderer.recolor(it, pal) else if (f.own) PhotoRenderer.fitBorder(it, f.zoom, f.x, f.y, f.player, f.tiled) else it } else if (f.shades) PhotoRenderer.recolor(it, pal) else PhotoRenderer.fitFrame(it, f.zoom, f.x, f.y) }?.also { b ->
        // While it's being placed only the latest place is kept.
        if (!f.shades) keptPictures.keys.removeAll { it.first.id == f.id }; keptPictures[key] = b
    }
}
/** A frame taller than the Game Boy's screen: no border goes around it, so picking one of the two lets go of the other. */
internal fun CamViewModel.tall(f: KeptFrame?) = f?.shades == true && (keptPicture(f)?.height ?: 0) > 144
fun CamViewModel.pickMyFrame(id: Long) { myFrame = id; prefs.edit().putLong("myFrame", id).apply(); updateFrame(FrameMode.CUSTOM) }
fun CamViewModel.pickAround(id: Long) {
    if (id != 0L) { aroundBefore = id; if (frame == FrameMode.CUSTOM && tall(myPick)) updateFrame(FrameMode.NONE) }
    around = id; prefs.edit().putLong("around", id).apply()
}
/** Border off, or the last one back on. */
fun CamViewModel.toggleBorder() {
    val back = aroundBefore.takeIf { id -> borders.any { it.id == id } } ?: borders.firstOrNull()?.id ?: return
    sfx(Sfx.CLICK); pickAround(if (around != 0L && borders.any { it.id == around }) 0L else back)
}
/** Frame off, or the last one back on (holding the viewer's Frame chip). */
fun CamViewModel.toggleFrame() {
    if (frame != FrameMode.NONE) { frameBefore = frame; sfx(Sfx.CLICK); updateFrame(FrameMode.NONE) }
    else frameBefore?.let { sfx(Sfx.CLICK); updateFrame(it) }
}
fun CamViewModel.pickFrameInk(name: String?) { sfx(Sfx.CLICK); frameInk = name; prefs.edit().putString("frameInk", name).remove("frameMatch").apply() }
fun CamViewModel.pickAroundInk(name: String?) { sfx(Sfx.CLICK); aroundInk = name; prefs.edit().putString("aroundInk", name).apply() }
internal fun CamViewModel.ink(name: String?, pal: Palette): Palette? = when {
    name == null -> null
    name == FOLLOW || pal === PRINT_GRAYS -> pal
    else -> palettes.firstOrNull { it.name == name }
}
/** [photo] with everything around it, for saving, printing, the preview and the tiles to pick from. */
fun CamViewModel.framed(photo: CameraSave.Photo, pal: Palette = palette, scale: Int = 1, lcd: LcdSpec = LcdSpec(), mode: FrameMode = frame,
           mine: KeptFrame? = myPick, border: KeptFrame? = pickedBorder): Bitmap {
    if (border != null && mode == FrameMode.CUSTOM && tall(mine)) return framed(photo, pal, scale, lcd, FrameMode.NONE, null, border)
    // A colour picture isn't in the palette: "as photo" is then its own colours.
    val own = photo.color?.takeIf { pal !== PRINT_GRAYS && it.complete }?.let(PhotoInk::of)
    val ink = ink(frameInk, own ?: pal)
    return PhotoRenderer.export(photo, pal, scale, mode, mine?.let { keptPicture(it, ink ?: own ?: pal) }, flashgbxFrame, lcd,
        ink.takeUnless { mode == FrameMode.CUSTOM && mine?.shades == true }, border?.let { keptPicture(it) },
        if (pal === PRINT_GRAYS) pal else ink(aroundInk, own ?: pal), mine?.takeIf { it.shades }?.top, stretch = border?.player == true && playerStretch)
}
fun CamViewModel.togglePlayerStretch() { playerStretch = !playerStretch; prefs.edit().putBoolean("playerStretch", playerStretch).apply(); sfx(Sfx.CLICK) }
internal fun CamViewModel.storeKept(all: List<KeptFrame>) { kept = all; viewModelScope.launch(Dispatchers.IO) { synchronized(KeptFrames) { KeptFrames.store(ctx, kept) } } }
fun CamViewModel.placeMyFrame(f: KeptFrame) = storeKept(kept.map { if (it.id == f.id) f else it })
/** What a picture of yours is used as: 0 = a frame, 1 = a border, 2 = a Player border. */
fun CamViewModel.useAs(f: KeptFrame, kind: Int) {
    sfx(Sfx.CLICK)
    val g = f.copy(around = kind > 0, own = kind > 0, player = kind == 2, x = 0, y = 0)
    placeMyFrame(g)
    if (kind == 0) { if (around == f.id) pickAround(0L); pickMyFrame(f.id) }
    else { if (myFrame == f.id && frame == FrameMode.CUSTOM) updateFrame(FrameMode.NONE); pickAround(f.id) }
}
fun CamViewModel.renameKept(id: Long, name: String) = storeKept(kept.map { if (it.id == id) it.copy(name = name.trim().take(20).ifEmpty { it.name }) else it })
/** Off the list, with Undo; their files go at the next start ([KeptFrames.tidy]). */
fun CamViewModel.deleteKept(l: List<KeptFrame>) {
    if (l.isEmpty()) return
    val ids = l.map { it.id }.toSet()
    sfx(Sfx.CLOSE); storeKept(kept.filter { it.id !in ids })
    if (around in ids) pickAround(0)
    if (myFrame in ids) { myFrame = 0; if (frame == FrameMode.CUSTOM) updateFrame(FrameMode.NONE) }
    undoOffer = if (l.size == 1) "${l[0].name} deleted." else "${l.size} deleted."
    goneFrames = l
}
/** Keeps [b] under [name]; one that looks exactly the same is found instead. */
internal suspend fun CamViewModel.keepFrame(name: String, b: Bitmap, around: Boolean, shades: Boolean = false, top: Int = 16, palettes: List<List<Int>> = emptyList(), player: Boolean = false, own: Boolean = false): KeptFrame = withContext(Dispatchers.IO) {
    kept.firstOrNull { it.around == around && KeptFrames.picture(ctx, it.id)?.sameAs(b.copy(Bitmap.Config.ARGB_8888, false)) == true } ?: run {
        val f = KeptFrame(maxOf(System.currentTimeMillis(), (kept.maxOfOrNull { it.id } ?: 0) + 1), KeptFrames.freeName(name, kept.map { it.name }), around, shades = shades, top = top, palettes = palettes, player = player, own = own)
        KeptFrames.write(ctx, f.id, b)
        withContext(Dispatchers.Main) { storeKept(kept + f) }; f
    }
}
/**
 * The one way a file is saved to the phone: [write] it, the save effect ([kind]; a file for frames, songs and
 * backups), then where it went. Any failure, running out of memory too, is said, not a crash.
 */
internal fun CamViewModel.saveFile(said: String, kind: SaveFx.Kind = SaveFx.Kind.BACKUP, photos: List<CameraSave.Photo> = emptyList(), plain: Boolean = false,
                     tooBig: String = "Not enough memory to save that.", write: () -> Unit) = viewModelScope.launch {
    try {
        withContext(Dispatchers.IO) { write() }
        playSave(kind, photos, plain)
        sfx(Sfx.SAVED); message = said
    } catch (e: kotlinx.coroutines.CancellationException) { throw e
    } catch (e: OutOfMemoryError) { sfx(Sfx.ERROR); message = tooBig
    } catch (e: Exception) { sfx(Sfx.ERROR); message = why(e) }
}

/**
 * The one way something is made ready for the share sheet: [make] on IO. Any failure, running out of memory too,
 * is said ([tooBig] for memory) and gives null.
 */
internal suspend fun <T> CamViewModel.forShare(tooBig: String = "Not enough memory to share that.", make: suspend () -> T): T? = try { withContext(Dispatchers.IO) { make() } }
    catch (e: kotlinx.coroutines.CancellationException) { throw e }
    catch (e: OutOfMemoryError) { sfx(Sfx.ERROR); message = tooBig; null }
    catch (e: Exception) { sfx(Sfx.ERROR); message = why(e); null }

fun CamViewModel.saveKept(l: List<KeptFrame>) = saveFile("Saved to Pictures/Handheld Studio.") { l.forEach { f -> Storage.savePng(ctx, KeptFrames.picture(ctx, f.id) ?: error("That frame is gone."), "${f.name.replace(Regex("[^A-Za-z0-9 _-]"), "")}-${Storage.stamp()}", "") } }

/** Copies the save of the [game] in the reader (nanoloop: the whole cartridge) to Download/Handheld Studio/Saves. */
fun CamViewModel.backUpGame(game: String) {
    if (!readerPresent) { sfx(Sfx.WARNING); message = "Plug in the reader first."; return }
    runOp("Copying the save…", onFile = false) { cart ->
        val bar = CameraCart.Progress { d, t -> progress = d.toFloat() / t }
        val (title, data) = if (NanoCart.isNano(game)) (cart as CameraCart).readNano(bar).let { (mono, d) -> "nanoloop ${if (mono) "mono" else "one"}" to d } else (cart as CameraCart).readGameSave(bar)
        withContext(Dispatchers.IO) { Storage.saveDownload(ctx, data, GameSaves.fileName(title, Storage.stamp()), "Saves") }
        sfx(Sfx.SAVED); message = if (NanoCart.isNano(game)) "Saved. ${NanoCart.banks(data).count { !it.empty }} of 8 banks have music." else "Saved to Download/Handheld Studio/Saves."
    }
}
/** Copies the whole nanoloop two in the reader there, program and music. */
fun CamViewModel.backUpNanoTwo() {
    if (!readerPresent) { sfx(Sfx.WARNING); message = "Plug in the reader first."; return }
    runOp("Reading nanoloop two…", onFile = false) { cart ->
        val data = (cart as CameraCart).readNanoTwo(CameraCart.Progress { d, t -> progress = d.toFloat() / t })
        withContext(Dispatchers.IO) { Storage.saveDownload(ctx, data, GameSaves.fileName(NanoCart.TWO, Storage.stamp(), "gba"), "Saves") }
        sfx(Sfx.SAVED); message = "Saved to Download/Handheld Studio/Saves."
    }
}
/** Writes a backup over the game's save, after copying the save that's there. */
fun CamViewModel.restoreGame(uri: Uri) {
    if (!readerPresent) { sfx(Sfx.WARNING); message = "Plug in the reader first."; return }
    viewModelScope.launch {
        val data = runCatching { bytes(uri) }.getOrNull() ?: run { sfx(Sfx.ERROR); message = "Couldn't open that file."; return@launch }
        runOp("Writing the save…", onFile = false) { cart ->
            val cam = cart as CameraCart
            val (title, before) = cam.readGameSave(CameraCart.Progress { d, t -> progress = d.toFloat() / t / 3 })
            withContext(Dispatchers.IO) { Storage.saveDownload(ctx, before, GameSaves.fileName("$title before", Storage.stamp()), "Saves") }
            cam.writeGameSave(data, CameraCart.Progress { d, t -> progress = 1f / 3 + d.toFloat() / t * 2 / 3 })
            sfx(Sfx.SAVED); message = "Written. The old save is in Download/Handheld Studio/Saves."
        }
    }
}
/** Gets the border off the game in the reader (its start is run on the phone, see [SgbBorder]). */
fun CamViewModel.readBorder() {
    if (!readerPresent) { sfx(Sfx.WARNING); message = "Plug in the reader first."; return }
    runOp("Getting the border…", onFile = false) { cart -> val (h, bank) = cart.game(); if (h.game) unlock(if (h.color) IntroStyle.GBC else IntroStyle.DMG); keepFromGame(h, bank) }
}
/** Everything a game has to go around photos: its Super Game Boy borders, and a camera's own frames. */
internal suspend fun CamViewModel.framesOf(h: SgbBorder.Header, more: Long = 8000, bank: (Int) -> ByteArray): Kept {
    val name = h.title.ifEmpty { "Game" }; val camera = h.type == 0xFC
    if (!h.sgb && !camera) throw java.io.IOException("$name has no Super Game Boy border.")
    val job = kotlin.coroutines.coroutineContext[kotlinx.coroutines.Job]
    val had = kept.map { it.id }.toSet()
    // Each bank is read off the cartridge once.
    val banks = HashMap<Int, ByteArray>(); val once = { n: Int -> banks.getOrPut(n) { bank(n) } }
    val found = if (!h.sgb) SgbBorder.Found(emptyList(), emptyList()) else withContext(Dispatchers.Default) { SgbBorder.find(h, more = if (camera && CartFrames.knownTitle(name)) 1500 else more, cancelled = { job?.isActive == false }, bank = once) }
    val around = found.borders.map { keepFrame(if (camera && CartFrames.knownTitle(name)) CartFrames.name(name) else name, Bitmap.createBitmap(it, SgbBorder.W, SgbBorder.H, Bitmap.Config.ARGB_8888), around = true, palettes = found.palettes) }
    val own = when {
        !camera -> emptyList()
        CartFrames.knownTitle(name) -> { keepAlbum(CartFrames.name(name), once); keepStamps(once(CartStamps.BANK) + once(CartStamps.BANK + 1), CartFrames.name(name)); keepSymbols(once(CartSymbols.BANK)); keepMoreFonts(once(CartFont.MORE_BANK)); keepCameraFont(once(CartFont.BANK)); keepSmallAndKanji(once(CartFont.SMALL_BANK), once(CartFont.BANK), once(CartFont.MORE_BANK)); keepCartFrames(once(CartFrames.FIRST_BANK) + once(CartFrames.FIRST_BANK + 1), CartFrames.name(name)) +
            keepTallFrames((0 until CartFrames.TALL_BANKS).map { once(CartFrames.TALL_BANK + it) }.reduce(ByteArray::plus), CartFrames.name(name)) }
        else -> withContext(Dispatchers.Default) { PhotoFrames.find(h.banks, once) }.map { f -> keepShades(f.name, f.shades, f.height, f.top) }
            .also { if (it.isNotEmpty()) keepPhotoFonts(h.banks, once) }
    }
    if (around.isEmpty() && own.isEmpty()) throw java.io.IOException("Couldn't find frames in $name.")
    return Kept(around + own, (around + own).distinct().filter { it.id !in had })
}
internal suspend fun CamViewModel.keepShades(name: String, shades: IntArray, height: Int, top: Int): KeptFrame =
    keepFrame(name, Bitmap.createBitmap(IntArray(shades.size) { i -> if (shades[i] < 0) 0 else PRINT_FRAME.argb(shades[i]) }, 160, height, Bitmap.Config.ARGB_8888), around = false, shades = true, top = top)
/** The 18 frames in a Game Boy Camera ([CartFrames]). */
internal suspend fun CamViewModel.keepCartFrames(two: ByteArray, name: String): List<KeptFrame> = withContext(Dispatchers.Default) {
    // Once per edition (Camera, Gold, Pocket Camera…): each has its own frames; ones already kept aren't kept twice.
    prefs.edit().putBoolean("cameraFrames:$name", true).apply()
    (0 until CartFrames.COUNT).mapNotNull { n -> CartFrames.decode(two, n)?.let { keepShades("$name ${n + 1}", it, 144, 16) } }
}
/** Its tall ones ([CartFrames.tall]), for prints: also once per edition. */
internal suspend fun CamViewModel.keepTallFrames(three: ByteArray, name: String): List<KeptFrame> = withContext(Dispatchers.Default) {
    prefs.edit().putBoolean("cameraTall:$name", true).apply()
    CartFrames.tall(three).mapIndexed { n, f -> keepShades("$name tall ${n + 1}", f, CartFrames.TALL_H, CartFrames.TALL_TOP) }
}
/** What came is picked, said and shown; [bare] files had nothing. */
internal suspend fun CamViewModel.framesKept(got: Kept, name: String?, bare: Int = 0) = withContext(Dispatchers.Main) {
    val borders = got.new.count { it.around }; val frames = got.new.size - borders
    if (borders > 0 || name != null) got.all.firstOrNull { it.around }?.let { pickAround(it.id) }
    // The first of a kind unlocks its intro: it plays once, right after they've landed.
    val all = this@framesKept.borders
    val unlocks = listOfNotNull(IntroStyle.SGB.takeIf { got.all.any { it.around && !it.player && !it.own } },
        IntroStyle.GBP.takeIf { got.all.any { it.player && !it.own } }).filter { it !in unlocked }
    fun n(k: Int, what: String) = if (k == 1) "1 $what" else "$k ${what}s"
    val what = listOfNotNull(n(borders, "border").takeIf { borders > 0 }, n(frames, "frame").takeIf { frames > 0 }).joinToString(" and ")
    sfx(Sfx.SAVED)
    val said = (if (what.isEmpty()) "You already have these." else "$what kept" + (name?.let { ": $it." } ?: ".")) +
        (if (bare > 0) " ${n(bare, "file")} had none." else "")
    message = said
    val l = got.new.ifEmpty { got.all }
    if (extrasOn) framesDue = l.take(FRAMES_FLY).map { it.id }.toSet()
    if (!onFramesPage) wantPage = Page.FRAMES
    viewModelScope.launch {
        for (n in 0 until 24) { if (onFramesPage && wantPage == null && pageTurn == null && pageSwap == null) break; kotlinx.coroutines.delay(50) }
        playFrames(l)
        kotlinx.coroutines.delay(300)
        unlocks.forEach { unlock(it) }
    }
}
internal suspend fun CamViewModel.keepFromGame(h: SgbBorder.Header, bank: (Int) -> ByteArray) = framesKept(framesOf(h, bank = bank), gameName(h))
internal fun CamViewModel.gameName(h: SgbBorder.Header) = if (h.type == 0xFC && CartFrames.knownTitle(h.title)) CartFrames.name(h.title) else h.title.ifEmpty { "Game" }

fun CamViewModel.updateLcd(spec: LcdSpec) { sfx(Sfx.CLICK); lcd = spec; prefs.edit().putString("lcd", spec.encode()).apply() }

/**
 * The palette as it is with [border] around the photo. A game's colours stay picked: each border then brings its own
 * ("Game 2", or its first), and one without them shows the palette from before.
 */
fun CamViewModel.paletteWith(border: KeptFrame?): Palette {
    val own = Palettes.builtIn + savedPalettes + customPalette
    val game = if (paletteName.isGame) border.game else emptyList()
    return game.firstOrNull { it.name == paletteName } ?: game.firstOrNull() ?: own.firstOrNull { it.name == if (paletteName.isGame) paletteBefore else paletteName } ?: Palettes.builtIn[Palettes.DEFAULT_INDEX]
}
fun CamViewModel.isSaved(p: Palette) = savedPalettes.any { it.name == p.name }

/** Keeps the colours shown now as a new palette and picks it. */
fun CamViewModel.saveCurrentPalette() {
    val used = savedPalettes.map { it.name }.toSet()
    val name = generateSequence(1) { it + 1 }.map { "My palette $it" }.first { it !in used }
    savedPalettes = savedPalettes + Palette(name, palette.colors, name.removePrefix("My palette ").let { "Mine $it" })
    storeSaved(); selectPalette(palettes.indexOfFirst { it.name == name }); sfx(Sfx.SAVED)
}

/** Adds [p] ([Palettes.read]) to your palettes and picks it; one with these colors already there is just picked. */
fun CamViewModel.addPalette(p: Palette) {
    val same = palettes.firstOrNull { it.colors == p.colors && it.name != customPalette.name }
    if (same != null) { selectPalette(palettes.indexOf(same)); sfx(Sfx.CLICK); message = "You have it: ${same.name}."; return }
    val used = palettes.map { it.name }.toSet(); val own = p.name.isEmpty() || p.name.startsWith("My palette ")
    val name = if (own) generateSequence(1) { it + 1 }.map { "My palette $it" }.first { it !in used }
        else (listOf(p.name) + generateSequence(2) { it + 1 }.map { "${p.name} $it" }.take(99)).first { it !in used }
    savedPalettes = savedPalettes + Palette(name, p.colors, name.removePrefix("My palette ").let { if (own) "Mine $it" else name })
    storeSaved(); selectPalette(palettes.indexOfFirst { it.name == name }); sfx(Sfx.SAVED)
}

fun CamViewModel.deleteSavedPalette(p: Palette) {
    val wasPicked = palette.name == p.name
    savedPalettes = savedPalettes.filter { it.name != p.name }; storeSaved()
    if (wasPicked) selectPalette(palettes.size - 1)
}

internal fun CamViewModel.storeSaved() = prefs.edit().putString("savedPalettes",
    savedPalettes.joinToString("\n") { it.name + "\t" + it.colors.joinToString(",") }).apply()

internal fun CamViewModel.loadSaved(): List<Palette> = prefs.getString("savedPalettes", null).orEmpty().lines().mapNotNull { line ->
    val name = line.substringBefore('\t', "").takeIf { it.isNotBlank() } ?: return@mapNotNull null
    val c = line.substringAfter('\t').split(',').mapNotNull { it.trim().toIntOrNull() }
    if (c.size == 4) Palette(name, c, if (name.startsWith("My palette ")) "Mine " + name.removePrefix("My palette ") else name) else null
}
fun CamViewModel.toggleAutoRead() { autoRead = !autoRead; prefs.edit().putBoolean("autoRead", autoRead).apply() }
fun CamViewModel.toggleAutoDump() { autoDump = !autoDump; prefs.edit().putBoolean("autoDump", autoDump).apply() }
/**
 * Called on resume and on USB plug events. With [autoRead], a reader that's just been plugged in (or is there
 * when the app opens, before anything was read) gets read at once if a camera is in it.
 */
fun CamViewModel.refreshReader() {
    val was = readerPresent
    readerPresent = usb.findDevice() != null
    val first = !everChecked; everChecked = true
    if (!readerPresent) { cartIn = null; cartGame = null }
    if (readerPresent && !was && !first) plugCount++
    if (!readerPresent && was) unplugCount++
    val fresh = (!was && !first) || (first && save == null)
    if (autoRead && readerPresent && busy == null && !cartBusy && fresh) readCamera(auto = true, dump = autoDump)
    else if (readerPresent && !was) probeCart()
}

fun CamViewModel.pickPlugLook(l: PlugLook?) {
    plugFx.set(l)
    // Picking one plays it, as a preview: plugging in, then pulling out.
    val now = plugLook
    if (now.overlay && gbMode) {
        plugCount++
        viewModelScope.launch { kotlinx.coroutines.delay(1800); if (plugLook == now) unplugCount++ }
    }
}

/** A quick look whether a camera cartridge is in the reader (only its header), so it can slot in on screen. */
internal fun CamViewModel.probeCart() {
    if (busy != null || cartBusy) return
    cartBusy = true
    viewModelScope.launch {
        try {
            val cart = usb.open()
            try { withContext(Dispatchers.IO) { CameraCart(cart).checkCamera() }; cartIn = true; cartGame = null }
            catch (e: java.io.IOException) { if (noCamera(e)) { cartIn = false; cartGame = (e as? NotACamera)?.title } }
            finally { withContext(Dispatchers.IO) { cart.close() } }
        } catch (_: Exception) {
        } finally { cartBusy = false }
    }
}
/** Before 0.2.65 one camera's frames were kept apart, in a file of their own: now they're with the others. */
internal fun CamViewModel.moveCartFrames() {
    val file = java.io.File(ctx.filesDir, "cartframes.bin"); if (!file.exists()) return
    viewModelScope.launch {
        val was = prefs.getInt("cartFrame", 0).takeIf { prefs.getString("frame", null) == "CART" }
        val l = keepCartFrames(withContext(Dispatchers.IO) { file.readBytes() }, "Camera")
        was?.let { n -> l.firstOrNull { it.name == "Camera ${n + 1}" }?.let { pickMyFrame(it.id) } }
        withContext(Dispatchers.IO) { file.delete() }
    }
}
/** Up to 0.4.54 borders were also made from settings ([FrameSpec]): now they're drawn ones, with their names, and the picked one stays picked. */
internal fun CamViewModel.moveMadeBorders() {
    val was = prefs.getString("frame", null) in listOf("MADE", "PLAIN"); val last = FrameSpec.decode(prefs.getString("frameSpec", null))
    val l = runCatching { org.json.JSONArray(prefs.getString("savedBorders", null) ?: "[]").let { a -> List(a.length()) { a.getJSONObject(it).let { o -> o.getString("name") to FrameSpec.decode(o.getString("spec")) } } } }.getOrDefault(emptyList())
        .let { l -> if (l.any { it.second == last } || !was && last == FrameSpec()) l else l + ("My border" to last) }
    if (l.isEmpty()) return
    viewModelScope.launch {
        // Their fonts are read from the app's files meanwhile.
        val fonts = l.map { it.second.font }.filter { it.isNotEmpty() }
        kotlinx.coroutines.withTimeoutOrNull(5000) { androidx.compose.runtime.snapshotFlow { letterFonts }.first { f -> fonts.all { n -> f.any { it.first == n } } } }
        l.forEach { (name, spec) ->
            val b = withContext(Dispatchers.Default) { PhotoRenderer.madeFrame(spec, PRINT_FRAME, letterFonts.firstOrNull { it.first == spec.font }?.second) }
            val f = keepFrame(name, b, around = false, shades = true, own = true)
            if (was && spec == last && frame == FrameMode.NONE) pickMyFrame(f.id)
        }
        prefs.edit().remove("savedBorders").remove("frameSpec").apply()
    }
}
/** For the drawn scenes (tools/Frames.kt): a camera's frames as if just read; [asked] for, or along with its photos. */
internal fun CamViewModel.framesCame(two: ByteArray, asked: Boolean = false) { viewModelScope.launch { val l = keepCartFrames(two, "Camera"); if (asked) framesKept(Kept(l, l), "Camera") else playFrames(l) } }
/** The first time a camera is read its frames come along: they take about a second. How many. */
internal suspend fun CamViewModel.fetchCartFrames(cam: CartIo): Int {
    val title = cam.checkCamera()
    if (!CartFrames.knownTitle(title)) return 0
    if (!prefs.getBoolean("cameraStamps:${CartFrames.name(title)}", false)) runCatching { keepStamps(cam.readRomBanks(CartStamps.BANK, 2), CartFrames.name(title)) }
    if (cameraSymbols.isEmpty()) runCatching { keepSymbols(cam.readRomBanks(CartSymbols.BANK, 1)) }
    if (cameraMoreFonts.size < CartFont.MORE.size) runCatching { keepMoreFonts(cam.readRomBanks(CartFont.MORE_BANK, 1)) }
    if (cameraFontData == null) runCatching { keepCameraFont(cam.readRomBanks(CartFont.BANK, 1)) }
    // Looked for once per edition: some may not have them.
    if (!prefs.getBoolean("cameraLetters:${CartFrames.name(title)}", false)) runCatching {
        keepSmallAndKanji(cam.readRomBanks(CartFont.SMALL_BANK, 1), cam.readRomBanks(CartFont.BANK, 1), cam.readRomBanks(CartFont.MORE_BANK, 1))
        prefs.edit().putBoolean("cameraLetters:${CartFrames.name(title)}", true).apply()
    }
    // Its own pictures, once per edition (8 banks: about 3 s through the reader).
    if (!cameraAlbum.containsKey(CartFrames.name(title))) runCatching {
        val b = cam.readRomBanks(CartAlbum.FIRST_BANK, CartAlbum.BANKS)
        keepAlbum(CartFrames.name(title)) { n -> b.copyOfRange((n - CartAlbum.FIRST_BANK) * 0x4000, (n - CartAlbum.FIRST_BANK + 1) * 0x4000) }
    }
    val had = kept.size; val name = CartFrames.name(title); val l = ArrayList<KeptFrame>()
    if (!prefs.getBoolean("cameraFrames:$name", false)) l += keepCartFrames(cam.readRomBanks(CartFrames.FIRST_BANK, CartFrames.BANKS), name)
    if (!prefs.getBoolean("cameraTall:$name", false)) l += keepTallFrames(cam.readRomBanks(CartFrames.TALL_BANK, CartFrames.TALL_BANKS), name)
    val new = kept.size - had
    if (new > 0) viewModelScope.launch { playFrames(l) }
    return new
}

fun CamViewModel.readRolls() = if (!readerPresent) { sfx(Sfx.WARNING); message = "Plug in the reader first."; false } else runOp("Reading Photo! rolls…", onFile = false) { cam ->
    cam.checkCamera()
    val rolls = cam.readRolls(onProgress(quiet = true))
    val new = ArrayList<CameraSave.Photo>()
    val have = Library.load(ctx)
    for ((n, data) in rolls) for (p in CameraSave(data).photos.filter { !it.deleted && !it.empty }) {
        if (have.any { it.samePicture(p) }) continue
        Library.add(ctx, CameraSave.Photo(p.index, -1, p.width, p.height, p.pixels, deleted = false, empty = false, label = "Roll $n", info = p.info), System.currentTimeMillis() + new.size); new += p
    }
    val lib = Library.load(ctx)
    withContext(Dispatchers.Main) {
        library = lib
        playExtra(Extra.Kind.FILM, new)
        playSend(new.take(HOPPING).mapIndexed { i, p -> CameraSave.Photo(CameraSave.RESTORE_BASE + i, -1, p.width, p.height, p.pixels, deleted = false, empty = false) }, move = false, count = new.size)
        val added = new.size
        if (rolls.isEmpty()) { sfx(Sfx.WARNING); message = "No Photo! rolls on this cart." }
        else { sfx(Sfx.SAVED); message = "${rolls.size} roll${if (rolls.size == 1) "" else "s"}, $added new photo${if (added == 1) "" else "s"} in the library." }
    }
}

/** The library entry behind a library photo. */
fun CamViewModel.libraryItem(p: CameraSave.Photo) = if (p.stereo != null) null else library.getOrNull(p.index - CameraSave.LIBRARY_BASE)

/** A colour picture into the library, kept as its layers; [editing] replaces that entry. */
fun CamViewModel.keepColor(layers: ColorCombine.Layers, editing: Long? = null, from: List<CameraSave.Photo> = emptyList(),
              channels: List<ColorCombine.Channel> = emptyList()) = viewModelScope.launch {
    pickDone++
    val shown = if (editing == null && from.isNotEmpty()) {
        val grey = layers.layers.firstOrNull { it != null } ?: ByteArray(layers.width * layers.height)
        playCombine(from, from.indices.map { i -> channels.getOrNull(i)?.ordinal ?: 3 },
            CameraSave.Photo(97, -1, layers.width, layers.height, grey, deleted = false, empty = false, color = layers), CombineMix.LIGHT)
    } else null
    landing(shown, if (editing != null) "Updated." else "It's in the library.") {
        val was = library.firstOrNull { it.id == editing }; val at = was?.savedAt ?: System.currentTimeMillis()
        library = withContext(Dispatchers.IO) { Library.addColor(ctx, layers, editing, savedAt = at, name = was?.from ?: Library.COLOR, parts = was?.parts); Library.load(ctx) }
    }
}

/** A colour picture back into its photos (those not in the library already), and the colour entry removed. */
fun CamViewModel.splitColor(id: Long) = viewModelScope.launch {
    val item = library.firstOrNull { it.id == id } ?: return@launch
    val c = item.color?.flat() ?: return@launch
    try {
        val new = ArrayList<Pair<Library.Item, Int>>()
        val now = withContext(Dispatchers.IO) {
            var n = 0
            c.layers.forEachIndexed { ch, px ->
                if (px == null) return@forEachIndexed
                library.firstOrNull { it.binnedAt == null && it.color == null && it.pixels.contentEquals(px) }?.let { new += it to ch; return@forEachIndexed }
                new += Library.add(ctx, CameraSave.Photo(90 + ch, -1, c.width, c.height, px, deleted = false, empty = false,
                    label = ColorCombine.Channel.entries[ch].label), System.currentTimeMillis() + n++) to ch
            }
            Library.remove(ctx, id); Library.load(ctx)
        }
        splitInto(item, new, now)
        sfx(Sfx.SAVED); message = "Split into photos."
    } catch (e: Exception) { sfx(Sfx.ERROR); message = why(e) }
}

/** Renders every photo for the share sheet; returns content URIs, or null if there was nothing to share. */
suspend fun CamViewModel.shareAllUris(only: List<CameraSave.Photo>? = null): ArrayList<Uri>? {
    val list = only ?: bulkPhotos()
    if (list.isEmpty()) { sfx(Sfx.ERROR); message = "There are no photos to share."; return null }
    busy = "Preparing photos…"
    try { return forShare { ArrayList(Storage.shareFiles(Storage.shareDir(ctx), list.size, { list[it].stereo?.name ?: "${list[it].fileStem}.png" },
        { i, o -> list[i].stereo?.let { stereoWrite(it, o) } ?: exportBitmap(list[i]).compress(android.graphics.Bitmap.CompressFormat.PNG, 100, o) }) { progress = it }.map { Storage.uriOf(ctx, it) }) } } finally { busy = null; progress = null }
}
