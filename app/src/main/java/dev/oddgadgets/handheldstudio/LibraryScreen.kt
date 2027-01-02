package dev.oddgadgets.handheldstudio

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// The Library page and the pop-ups that belong to it.
/** Photos kept on the phone: a grid like the album's, opening in the same viewer. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LibraryScreen(vm: CamViewModel, onMenu: () -> Unit, onPrint: (List<CameraSave.Photo>) -> Unit, onCombine: (List<CameraSave.Photo>) -> Unit,
                          onRemove: (List<CameraSave.Photo>) -> Unit, onPut: (List<CameraSave.Photo>) -> Unit, onOpen: (CameraSave.Photo) -> Unit,
                          onRecover: (List<CameraSave.Photo>) -> Unit, onForget: (List<CameraSave.Photo>) -> Unit,
                          shove: (Int) -> Offset, onPlaced: (Int, Offset) -> Unit,
                          /** Which photos: the Library's, one of its other tabs', or the SD card's (on the Cartridge page). One screen for all. */
                          shelf: Shelf = Shelf.PHOTOS, onDelete: (List<CameraSave.Photo>) -> Unit = {}) {
    var fromPrinter by remember { mutableStateOf(false) }
    // Your own picture: picked here, turned into a camera photo in the convert dialog, kept in the library.
    val pickPicture = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { it?.let(vm::startConvert) }
    LaunchedEffect(vm.askPicture) { if (vm.askPicture) { vm.askPicture = false; pickPicture.launch("image/*") } }
    val openSave = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(vm::openSaveFile) }
    // Each photo once: the grid crashes on a key used twice (owner's phone).
    val tab = when (shelf) { Shelf.THREE_D -> Page.STEREO; Shelf.PAINT -> Page.PAINT; else -> Page.LIBRARY }
    val everything = if (shelf == Shelf.CARD) vm.cardPhotos else vm.photosOf(tab)
    val photos = (if (shelf == Shelf.CARD) everything else vm.shownOf(everything))
        .distinctBy { it.stereo?.uri?.toString() ?: "#${it.index}" }
    val three = shelf == Shelf.THREE_D || shelf == Shelf.CARD; val paint = shelf == Shelf.PAINT
    val filters = if (shelf == Shelf.CARD) emptyList() else vm.filtersOf(everything)
    // A photo on its way in must have a place to land.
    LaunchedEffect(vm.arrivingIdx.isNotEmpty()) { if (vm.arrivingIdx.isNotEmpty()) vm.only = null }
    val toCard = rememberToCard(vm)
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    // Hold a photo to select several, like the album; taps then add or remove.
    var picked by remember { mutableStateOf(setOf<String>()) }
    LaunchedEffect(vm.pickDone) { picked = emptySet() }
    // Removed photos drop out of the selection.
    LaunchedEffect(photos) { picked = picked.filter { s -> photos.any { pickKey(it) == s } }.toSet() }
    BackHandler(picked.isNotEmpty()) { picked = emptySet() }
    // Put on cartridge asks first; once it's confirmed the selection is done.
    LaunchedEffect(vm.selectionDone) { picked = emptySet() }
    Scaffold(bottomBar = {
        PickSlot(vm, picked) { now ->
                val pickedPhotos = photos.filter { pickKey(it) in now }
                val every = photos.map { pickKey(it) }.toSet()
                // Photo files among them (3D, or a DSi's flat ones) aren't drawn from pixels: no Print, Combine or cartridge.
                val files = pickedPhotos.any { it.stereo != null }; val onlyFiles = pickedPhotos.all { it.stereo != null }
                SelectionBar(vm, pickedPhotos, all = picked.containsAll(every), onAll = { picked = every },
                    onCancel = { picked = emptySet() },
                    onShare = { if (three) scope.launch { shareStereo(context, vm, pickedPhotos) } else sharePhotos(context, scope, vm, pickedPhotos) },
                    onPrint = if (files) null else ({ onPrint(pickedPhotos) }), onCombine = if (files) null else ({ onCombine(pickedPhotos) }),
                    onSave = if (onlyFiles) ({ vm.saveStereoFiles(pickedPhotos.filter { !it.deleted }); picked = emptySet() }) else null,
                    lead = {
                        // Off the SD card, Keep comes first, as on the cartridge.
                        if (shelf == Shelf.CARD) pickedPhotos.filter { !vm.stereoKept(it) }.mapNotNull { it.stereo }.takeIf { it.isNotEmpty() }?.let { fs ->
                            AppButton(shape = btnShape(), onClick = { vm.sfx(Sfx.CLICK); vm.keepStereo(fs); picked = emptySet() }) { GbIcon(Icons.Default.LibraryAdd); Text("Keep") } }
                        if (shelf != Shelf.CARD && onlyFiles) pickedPhotos.filter { !it.deleted && it.stereo?.let { f -> !f.flat || dsName(f.name) } == true }.mapNotNull { it.stereo }.takeIf { it.isNotEmpty() }?.let { fs ->
                            SaveToButton(onClick = { toCard(fs); picked = emptySet() }) { GbIcon(Icons.Default.SdCard); Text("To SD card") } }
                    }) {
                    val binned = pickedPhotos.filter { it.deleted }; val kept = pickedPhotos.filter { !it.deleted }
                    if (binned.isNotEmpty()) {
                        AppButton(shape = btnShape(), onClick = { onRecover(binned); picked = emptySet() }) { GbIcon(Icons.Default.Restore); Text("Recover") }
                        AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { onForget(binned) },
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text("Delete forever…") }
                    }
                    if (shelf == Shelf.CARD) { if (kept.isNotEmpty()) AppButton(shape = btnShape(), colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                        onClick = { onDelete(kept) }) { GbIcon(Icons.Default.Delete); Text("Delete") } }
                    else if (kept.isNotEmpty()) {
                        val all = kept.all { vm.isFavorite(it) }
                        AppTonalButton(shape = btnShape(), border = pxBorder(), onClick = { vm.toggleFavorite(kept); picked = emptySet() }) { GbIcon(if (all) Icons.Default.StarBorder else Icons.Default.Star); Text(if (all) "Unfavorite" else "Favorite") }
                        AppTonalButton(shape = btnShape(), border = pxBorder(), onClick = { vm.sfx(Sfx.OPEN); vm.tagging = kept }) { GbIcon(Icons.Default.Sell); Text("Tags…") }
                        AppButton(shape = btnShape(), colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                            onClick = { onRemove(kept); picked = emptySet() }) { GbIcon(Icons.Default.Delete); Text("Remove") }
                        if (!files) AppTonalButton(shape = btnShape(), border = pxBorder(), enabled = vm.canEditCart && vm.save != null,
                            onClick = { onPut(kept) }) { GbIcon(Icons.Default.VideogameAsset); Text("Put on cartridge") }
                    }
                }
        }
    }, topBar = {
        TopAppBar(
            // Another shelf says so: it's in the Library, but a page of its own to look at.
            title = { BarTitle(vm, when (shelf) { Shelf.CARD -> Page.ALBUM.label; Shelf.THREE_D -> Page.STEREO.label; Shelf.PAINT -> Page.PAINT.label; else -> Page.LIBRARY.label }) },
            navigationIcon = { if (!vm.menuRight) NavButton(vm, onMenu) },
            actions = { if (vm.menuRight) NavButton(vm, onMenu) },
            modifier = Modifier.gridCover().barEdge(),
            colors = gbBarColors(vm.gbTheme),
        )
    }) { pad ->
        // A long day and its count beside Save and Select: then Save goes without its word, on every day.
        var tight by remember { mutableStateOf(false) }
        val days = remember(photos) { photos.groupByDay(vm::cameIn) }
        val grid = rememberLazyGridState(); val held = remember { mutableStateOf<String?>(null) }
        if (!three) KeepReady(grid, photos, vm.palette, vm.garbles)
        TileGrid(vm, grid, held, remember(photos) { photos.map { pickKey(it) to pickKey(it) } }, picked, { picked = it }, pad.calculateTopPadding(), pad.calculateBottomPadding()) {
            if (shelf != Shelf.CARD && (vm.libraryTabs + tab).distinct().size > 1) item(span = { GridItemSpan(maxLineSpan) }) { LibraryTabs(vm, tab) }
            item(span = { GridItemSpan(maxLineSpan) }) {
                run {
                    val ready = vm.busy == null && photos.isNotEmpty(); val bin = if (shelf == Shelf.CARD) 0 else vm.binnedOf(tab)
                    if (three) {
                        // 3D photos: the same header, their own counts and where they come from.
                        val live = photos.filter { !it.deleted }; val d3 = live.count { it.stereo?.flat == false }
                        val counts = listOfNotNull(if (d3 > 0) "$d3 in 3D" else null, (live.size - d3).takeIf { it > 0 }?.let { "$it in 2D" },
                            bin.takeIf { it > 0 }?.let { "$it in the bin" }).joinToString(" · ")
                        PhotosHeader(null,
                            when { shelf == Shelf.CARD && vm.cardOut -> "SD card (taken out) · $counts"; shelf == Shelf.CARD && counts.isNotEmpty() -> "SD card · $counts"; shelf == Shelf.CARD && (vm.cardGames.isNotEmpty() || vm.cardCams.isNotEmpty() || vm.cardHasLsdj || vm.cardPaint != null) -> "SD card"
                                shelf == Shelf.CARD -> "Nothing for Handheld Studio on this card"; counts.isNotEmpty() -> "$counts on this phone"; else -> "" },
                            onSaveAll = if (ready) ({ vm.saveStereoFiles(live) }) else null,
                            onShareAll = if (ready) ({ scope.launch { shareStereo(context, vm, live) }; Unit }) else null,
                            showAll = live.isNotEmpty(), hint = if (photos.isEmpty()) "" else null, picking = picked.isNotEmpty(),
                            // There whenever something can go in the bin, only usable once something has: the page doesn't jump at the first delete.
                            showDeleted = if (photos.isNotEmpty() && vm.binHours != 0) vm.showDeletedOn else null, onShowDeleted = if (bin > 0 || shelf == Shelf.CARD && vm.cardBin.isNotEmpty()) ({ vm.toggleShowDeleted() }) else null, filters = filters, only = vm.only, onOnly = { vm.sfx(Sfx.CLICK); vm.only = it },
                            more = { StereoShelfButtons(vm, card = shelf == Shelf.CARD) })
                    } else {
                    PhotosHeader(null,
                        photos.count { !it.deleted }.let { n -> if (n == 0 && photos.isEmpty()) "" else if (paint) (if (n == 1) "1 picture on this phone" else "$n pictures on this phone") else if (n == 1) "1 photo on this phone" else "$n photos on this phone" } +
                            bin.let { b -> if (b > 0) " · $b in the bin" else "" },
                        onSaveAll = if (ready) ({ vm.askSaveAll(photos) }) else null,
                        onShareAll = if (ready) ({ sharePhotos(context, scope, vm, photos); Unit }) else null,
                        showAll = photos.isNotEmpty(), hint = if (photos.isEmpty()) "" else null, picking = picked.isNotEmpty(),
                        showDeleted = if (photos.isNotEmpty() && vm.binHours != 0) vm.showDeletedOn else null, onShowDeleted = if (bin > 0) ({ vm.toggleShowDeleted() }) else null, filters = filters, only = vm.only, onOnly = { vm.sfx(Sfx.CLICK); vm.only = it },
                        // Only once there's enough to look for something in.
                        search = if (everything.size > 12 || vm.search.isNotEmpty()) vm.search else null, onSearch = { vm.search = it.take(40) },
                        more = {
                            ChipRow {
                                // Any picture of the phone's, turned into a Game Boy photo: there for everyone, with or without a camera cartridge.
                                if (!paint) AppOutlinedButton(shape = btnShape(), border = outlineBorder(), enabled = vm.busy == null, onClick = { pickPicture.launch("image/*") }) {
                                    GbIcon(Icons.Default.FolderOpen); Text("Add a picture…")
                                }
                                AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { vm.drawNew(paint) }) { GbIcon(Icons.Default.Brush); Text("New drawing") }
                                if (paint) AppOutlinedButton(shape = btnShape(), border = outlineBorder(), enabled = vm.busy == null, onClick = { vm.sfx(Sfx.CLICK); openSave.launch(arrayOf("*/*")) }) {
                                    GbIcon(Icons.Default.FolderOpen); Text("Open save…")
                                }
                                if (!paint) AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { fromPrinter = true }) {
                                    GbIcon(Icons.Default.Print); Text("Printer adapter…")
                                }
                                // The camera's own pictures, or Mario Paint's on its tab, once the cartridge or game file has been read.
                                if (vm.cameraAlbum.keys.any { (it == MarioPaint.NAME) == paint }) AppOutlinedButton(shape = btnShape(), border = outlineBorder(), enabled = vm.busy == null, onClick = { vm.sfx(Sfx.OPEN); vm.albumOpen = true }) {
                                    GbIcon(Icons.Default.Collections); Text("Game pictures…")
                                }
                            }
                        }) }
                    if (fromPrinter) PrinterAdapterDialog(vm) { vm.stopPrinter(); fromPrinter = false }
                    if (vm.albumOpen) GamePicturesDialog(vm, paint) { vm.albumOpen = false }
                }
            }
            if (photos.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                // What fills it, so an empty page says where to start.
                EmptyNote(vm, when { vm.search.isNotBlank() && shelf != Shelf.CARD -> "Nothing found."; shelf == Shelf.CARD -> "Nothing here yet."; three -> "3D photos from a 3DS card or files show up here."
                    paint -> "Mario Paint drawings and animations show up here."; else -> "Photos you keep show up here." })
            }
            // Grouped by the day they came in: a header per day with Save (that day to the phone) and Select.
            days.forEach { (day, list) ->
                item(span = { GridItemSpan(maxLineSpan) }, key = "day-$day") {
                    // Along with its photos when others go, or it lies across them until they're there.
                    Row(movesOver(vm).fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        // How many, right behind the day: loose beside Save it could be anything's.
                        Text("${tr(dayLabel(day))} · ${list.size}", style = MaterialTheme.typography.titleSmall, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis,
                            onTextLayout = { if (it.hasVisualOverflow) tight = true }, modifier = Modifier.weight(1f))
                        AppTextButton(shape = btnShape(), modifier = if (tight) Modifier.semantics { contentDescription = tr("Save") } else Modifier, enabled = vm.busy == null && list.any { !it.deleted }, onClick = {
                            if (three) vm.saveStereoFiles(list.filter { !it.deleted }) else vm.askSaveAll(list.filter { !it.deleted }) }) {
                            GbIcon(Icons.Default.Download); if (!tight) Text("Save")
                        }
                        // The day's own All: once all of it is picked it takes them out again, like the bar's All / None.
                        val keys = list.map { pickKey(it) }; val dayAll = picked.containsAll(keys)
                        AppTextButton(shape = btnShape(), onClick = { vm.sfx(if (dayAll) Sfx.CLOSE else Sfx.CLICK); picked = if (dayAll) picked - keys.toSet() else picked + keys }) { Text(if (dayAll) "None" else "Select") }
                    }
                }
                items(list, key = { pickKey(it) }) { p ->
                    // Coming in off the SD card: the same load-in as a cartridge read, on the 3D photo's own picture.
                    val came = p.stereo?.let { vm.cardLanding[it.uri.toString()] }
                    if (came != null) {
                        val pic = rememberStereoThumb(vm, p.stereo!!)?.firstOrNull()
                        LiveThumb(p.index, if (pic != null) p else null, vm.palette, vm.cardEffectFor(p.index), vm::loadSound, picture = pic, number = false, came = came)
                    } else GridThumb(vm, p, picked = pickKey(p) in picked, shove = { shove(p.index) }, onPlaced = { onPlaced(p.index, it) },
                        onLongClick = { vm.sfx(Sfx.CLICK); held.value = pickKey(p); picked = picked + pickKey(p) }, moves = movesOver(vm)) {
                        if (picked.isEmpty()) { vm.sfx(Sfx.OPEN); onOpen(p) }
                        else { vm.sfx(Sfx.CLICK); picked = picked.toggled(pickKey(p)) }
                    }
                }
            }
        }
    }
}

/** What a [LibraryScreen] shows: the Library's photos, its 3D photos, what's Mario Paint's, or an SD card's (on the Cartridge page). */
internal enum class Shelf { PHOTOS, THREE_D, PAINT, CARD }
/** What picks a photo in a grid: its file name, or for a 3D photo where it is (two cards can both have HNI_0001). */
internal fun pickKey(p: CameraSave.Photo) = p.stereo?.uri?.toString() ?: p.fileStem

/** Runs of photos from the same day (local time), in the order given, keyed by that day (epoch day). */
internal fun <T> List<T>.groupByDay(at: (T) -> Long): List<Pair<Long, List<T>>> {
    val zone = java.time.ZoneId.systemDefault()
    // One header per day, in the order its first photo comes: a list in name order (an SD card's) can have a day's
    // photos apart, and two headers for one day share a key and crash the grid (owner's phone, 0.4.9).
    val out = LinkedHashMap<Long, MutableList<T>>()
    for (x in this) out.getOrPut(java.time.Instant.ofEpochMilli(at(x)).atZone(zone).toLocalDate().toEpochDay()) { mutableListOf() } += x
    return out.map { (d, l) -> d to l }
}

/** "Today", "Yesterday", or the date (with the year when it isn't this year). */
private fun dayLabel(day: Long): String {
    val d = java.time.LocalDate.ofEpochDay(day); val today = java.time.LocalDate.now()
    // No date kept (0 = 1 Jan 1970).
    if (d.year < 2000) return "Earlier"
    return when (d) {
        today -> "Today"
        today.minusDays(1) -> "Yesterday"
        else -> d.format(java.time.format.DateTimeFormatter.ofPattern(tr(if (d.year == today.year) "EEE d MMM" else "d MMM yyyy"), Words.locale))
    }
}

/** As it will be saved; a photo file that can't be read any more has none. */
private fun preview(vm: CamViewModel, p: CameraSave.Photo) = if (p.stereo == null) vm.exportBitmap(p) else runCatching { vm.exportBitmap(p) }.getOrNull()

/**
 * Save all, asked first: swipe through every photo as it will be saved (the look picked in the viewer: palette,
 * frame, size, Game Boy screen), its size and look in one line. Change look opens that photo in the viewer.
 */
@Composable
internal fun SaveAllDialog(vm: CamViewModel, list: List<CameraSave.Photo>, onChangeLook: (CameraSave.Photo) -> Unit) {
    val pager = androidx.compose.foundation.pager.rememberPagerState { list.size }
    val p = list[pager.currentPage.coerceIn(0, list.size - 1)]
    AppDialog(
        onDismissRequest = { vm.saveAsk = null },
        title = { Text(if (list.size == 1) "Save 1 photo?" else "Save ${list.size} photos?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                androidx.compose.foundation.pager.HorizontalPager(pager, Modifier.fillMaxWidth().height(240.dp).noGrid()) { i ->
                    val ph = list[i]
                    // Rendered off the main thread, exactly as Save writes it; shown 1:1 when it fits (no resampling).
                    val bmp by androidx.compose.runtime.produceState<android.graphics.Bitmap?>(null, ph, vm.lookKey) {
                        value = withContext(kotlinx.coroutines.Dispatchers.Default) { preview(vm, ph) }
                    }
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        bmp?.let { Image(it.asImageBitmap(), tr(ph.title), contentScale = ContentScale.Inside, filterQuality = FilterQuality.Low) }
                    }
                }
                val b by androidx.compose.runtime.produceState<android.graphics.Bitmap?>(null, p, vm.lookKey) {
                    value = withContext(kotlinx.coroutines.Dispatchers.Default) { preview(vm, p) }
                }
                Text((if (list.size > 1) "${pager.currentPage + 1} / ${list.size} · " else "") +
                    if (p.stereo != null) b?.let { "${it.width} × ${it.height} px" }.orEmpty() else (b?.let { "${it.width} × ${it.height} px · " } ?: "") + vm.palette.name +
                    " · " + frameLine(vm) +
                    (vm.lcd.label?.let { " · $it" } ?: ""), style = MaterialTheme.typography.bodySmall)
                // The camera's own pixels, for the gallery many Game Boy photographers keep: not this look.
                if (list.any { GbPrinterWeb.fits(it) }) AppTextButton(shape = btnShape(), onClick = { val l = list; vm.saveAsk = null; vm.pickDone++; vm.saveForPrinterWeb(l) }) { GbIcon(Icons.Default.Download); Text("For gb-printer-web") }
            }
        },
        confirmButton = { SaveToButton(onClick = { val l = list; vm.saveAsk = null; vm.pickDone++; if (l.size == 1) vm.savePhoto(l[0]) else vm.saveAll(l) }) { Text("Save") } },
        dismissButton = { if (p.stereo == null) AppTextButton(shape = btnShape(), onClick = { onChangeLook(p) }) { Text("Change look") } },
    )
}

/** Where a photo was until it was deleted just now: its place stays empty, so the others stay where they are. */
/** An empty page, the same on every page: its picture for the look (when extras are on) and [text]. */
@Composable
internal fun EmptyNote(vm: CamViewModel, text: String) {
    Box(Modifier.fillMaxWidth().padding(vertical = 64.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (vm.extrasOn) EmptyEnvelope(vm)
            Text(text, style = MaterialTheme.typography.bodyLarge)
        }
    }
}

@Composable
internal fun EmptyPlace() = if (LocalPlayerLook.current) with(PlayerLook) { EmptyCube(99) }
    else Box(Modifier.fillMaxWidth().aspectRatio(128f / 112f).border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f), pxShape(6.dp)))

@Composable
private fun GamePicturesDialog(vm: CamViewModel, paint: Boolean, onDismiss: () -> Unit) {
    // Each edition's pictures, in the palette; tap to pick, Keep copies them to the library.
    // Pictures two editions share are shown once.
    val all = remember(vm.cameraAlbum) { vm.cameraAlbum.filterKeys { (it == MarioPaint.NAME) == paint }.flatMap { (ed, l) -> l.map { ed to it } }.distinctBy { it.second.contentHashCode() } }
    var picked by remember { mutableStateOf(emptySet<Int>()) }
    val pal = vm.palette
    val pics = remember(all, pal) { all.map { (ed, px) -> PhotoRenderer.render(CameraSave.Photo(0, -1, CartAlbum.size(ed).first, CartAlbum.size(ed).second, px, deleted = false, empty = false, label = ed), pal).asImageBitmap() } }
    AppDialog(
        onDismissRequest = onDismiss,
        title = { Text("Game pictures") },
        text = {
            LazyVerticalGrid(GridCells.Adaptive(96.dp), Modifier.heightIn(max = 420.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(all.size) { k ->
                    Box(Modifier.aspectRatio(CartAlbum.size(all[k].first).let { (w, h) -> w / h.toFloat() }).noGrid().clickable { vm.sfx(Sfx.CLICK); picked = if (k in picked) picked - k else picked + k }) {
                        Image(pics[k], tr(all[k].first), Modifier.fillMaxSize(), filterQuality = FilterQuality.None)
                        if (k in picked) PickedMark(ring = true)
                    }
                }
            }
        },
        confirmButton = {
            AppButton(shape = btnShape(), enabled = picked.isNotEmpty(), onClick = { vm.keepAlbumPictures(picked.sorted().map { all[it] }); onDismiss() }) {
                GbIcon(Icons.Default.LibraryAdd); Text(if (picked.size > 1) "Keep ${picked.size}" else "Keep")
            }
        },
        dismissButton = { AppTextButton(shape = btnShape(), onClick = onDismiss) { Text("Close") } },
    )
}
