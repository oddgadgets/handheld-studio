package dev.oddgadgets.handheldstudio

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CamScreen(vm: CamViewModel) {
    val snackbar = remember { SnackbarHostState() }
    var viewing by remember { mutableStateOf<CameraSave.Photo?>(null) }
    // The previews in Settings play on the photo opened last.
    LaunchedEffect(viewing) { viewing?.takeIf { it.stereo == null }?.let { vm.lastViewed = it } }
    // A file made for sharing (a 3D video's export): the share sheet, once.
    val shareCtx = LocalContext.current
    LaunchedEffect(vm.shareFile) { vm.shareFile?.let { (u, mime) -> vm.shareFile = null; shareUris(shareCtx, arrayListOf(u), mime) } }
    // Pictures and videos to make 3D: what each looks like is picked, a wiggle shows it, picking another applies to all.
    vm.importAsk?.let { ask -> ImportAsk(vm, ask) }
    if (vm.wifiOpen) WifiDialog(vm)
    vm.restoreAsk?.let { (u, a) -> RestoreAsk(vm, u, a) }
    /** A photo opened before it was read (by index): the viewer waits, then plays it in. */
    var waiting by remember { mutableStateOf<Int?>(null) }
    var entering by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf<ConfirmAction?>(null) }
    var editColor by remember { mutableStateOf<Int?>(null) }
    var printing by remember { mutableStateOf<List<CameraSave.Photo>?>(null) }
    // Photos being combined into one colour picture.
    var combining by remember { mutableStateOf<Combine?>(null) }
    var managePrinters by remember { mutableStateOf(false) }
    // From the view model: switching the look builds this screen anew, and it used to land on the Cartridge page then.
    var page by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(vm.shownPage) }
    var navOpen by remember { mutableStateOf(false) }
    // The pages you came through: back to the one before goes backwards, anywhere else is a step forward.
    var trail by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(ArrayList(vm.pageTrail)) }
    LaunchedEffect(trail) { vm.pageTrail = trail.toList() }
    fun go(want: Page, tapped: Boolean = false) {
        // With the SD card open, Library opens on its 3D photos (the tab still switches to Photos). Library tapped again
        // in the bar goes on to its next tab (owner); from the menu it only closes it, as any page does.
        val tabs = vm.libraryTabs
        val to = when {
            tapped && want == Page.LIBRARY && page.home == Page.LIBRARY && !navOpen -> tabs[(tabs.indexOf(page) + 1) % tabs.size]
            want == Page.LIBRARY && page.home != Page.LIBRARY && vm.sdOpen && MenuPages.stereo -> Page.STEREO
            else -> want
        }
        // Camera tapped again goes on to the next kind of camera, as Library does with its tabs (owner).
        if (tapped && want == Page.CAMERA && page == Page.CAMERA && !navOpen && vm.nextCamera()) return
        // The page you're on again (dock or menu): back to its top, e.g. from a Settings page to the list.
        if (to == page) { navOpen = false; vm.settingsPage = null; return }
        val back = trail.lastOrNull() == to || (trail.isEmpty() && to == Page.ALBUM)
        trail = ArrayList(if (back) trail.dropLast(1) else (trail + page).takeLast(8))
        vm.turnPage(forward = !back, menu = navOpen) { navOpen = false; vm.settingsPage = null; page = to }
    }
    fun back() = go(trail.lastOrNull() ?: Page.ALBUM)
    // A 3D photo opened by itself (just taken, or opened as a file) opens in the same viewer. After the page change, in
    // one effect: a file opened from another app asks for both at once, and turning the page closes the viewer.
    LaunchedEffect(vm.wantPage, vm.stereoOpen) {
        vm.wantPage?.let { viewing = null; go(it); vm.wantPage = null }
        vm.stereoOpen?.let { viewing = vm.stereoPhotoOf(it); vm.stereoOpen = null }
    }
    // Library photos waiting for "Remove from the library?" (from the viewer or a Library selection).
    // Photos picked for a bulk delete (by album index). Long-press starts picking; taps add or remove.
    var picked by remember { mutableStateOf(setOf<Int>()) }
    LaunchedEffect(vm.pickDone) { picked = emptySet() }
    BackHandler(picked.isNotEmpty()) { picked = emptySet() }
    // Shockwaves: when a photo is hit (stamped or blown up) a ring travels out through the grid and nudges the others.
    val centers = remember { mutableStateMapOf<Int, Offset>() }
    val waves = remember { mutableStateListOf<Wave>() }
    var now by remember { mutableLongStateOf(0L) }
    LaunchedEffect(vm.exploding) {
        val ids = vm.exploding.sorted()
        if (ids.isEmpty()) return@LaunchedEffect
        // Only what comes down hard shakes the rest.
        if (vm.gbMode && vm.outLook != DeleteLook.STAMP && vm.outLook != DeleteLook.EXPLODE) return@LaunchedEffect
        val hit = (EXPLODE_MS * if (vm.outLook == DeleteLook.STAMP) 0.35 else 0.3).toLong()
        ids.forEachIndexed { i, id ->
            launch {
                kotlinx.coroutines.delay(60L * i.coerceAtMost(10) + hit)
                centers[id]?.let { waves += Wave(it, System.nanoTime(), if (vm.outLook == DeleteLook.STAMP) 14f else 24f) }
            }
        }
    }
    // Something heavy came down ([CamViewModel.thump]): the photos jump.
    LaunchedEffect(vm.thump) { vm.thump?.let { waves += Wave(it, System.nanoTime(), 18f); vm.thump = null } }
    LaunchedEffect(waves.size) {
        while (waves.isNotEmpty()) {
            androidx.compose.runtime.withFrameNanos { }
            now = System.nanoTime()
            waves.removeAll { now - it.start > WAVE_LIFE_NS }
        }
    }
    val density = androidx.compose.ui.platform.LocalDensity.current.density
    // Each wave reaches a photo after distance / speed; the photo is flung away from the hit at once, then springs
    // back with a damped wobble. Closer photos are hit sooner and harder.
    fun shove(at: Offset?): Offset {
        if (waves.isEmpty()) return Offset.Zero
        // Game Boy and Color: tiles can't leave the background, so all of it jolts (they shook the scroll position).
        if (vm.gbMode && (vm.theme == IntroStyle.DMG || vm.theme == IntroStyle.GBC))
            return Offset(0f, waves.maxBy { it.start }.let { jolt((now - it.start) / 1_000_000f, it.strength) } * vm.gridCell.toFloat())
        if (at == null) return Offset.Zero
        var out = Offset.Zero
        for (w in waves) {
            val d = (at - w.center).getDistance()
            if (d < 1f) continue
            val dt = (now - w.start) / 1e9f - d / (WAVE_SPEED_DP * density)
            if (dt <= 0f) continue
            val amp = w.strength * density / (1f + d / (140f * density))
            val disp = amp * kotlin.math.exp(-dt * 7f) * kotlin.math.sin(dt * 34f + 0.35f) / kotlin.math.sin(0.35f + 0.6f)
            out += (at - w.center) / d * disp
        }
        return out
    }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val askNotify = rememberAskNotify()
    val updater = remember { Updater.get(context) }
    val update by updater.status.collectAsState()
    var updateLater by remember { mutableStateOf(false) }
    LaunchedEffect(update.message) { update.message?.let { snackbar.showSnackbar(it, withDismissAction = true) } }
    LaunchedEffect(update.newer?.version) { if (update.newer != null) vm.sfx(Sfx.DETECTED) }

    val openSav = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(vm::openSaveFile) }
    // Photos on their way into another backup, once it's picked.
    var copying by remember { mutableStateOf<List<CameraSave.Photo>>(emptyList()) }
    val copyInto = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { vm.copyTo(copying, it) }; copying = emptyList() }
    val restoreSav = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { confirm = ConfirmAction.Restore(it) }
    }

    // Messages wait until every effect has played (vm.fxPlaying), so they don't land on top of one.
    LaunchedEffect(vm.undoOffer) {
        val offer = vm.undoOffer ?: return@LaunchedEffect
        // Never held for ever by an effect that got stuck.
        kotlinx.coroutines.withTimeoutOrNull(10_000) { androidx.compose.runtime.snapshotFlow { !vm.fxPlaying }.first { it } }
        val r = snackbar.showSnackbar(offer, actionLabel = "Undo", withDismissAction = true, duration = SnackbarDuration.Long)
        vm.undoOffer = null
        if (r == SnackbarResult.ActionPerformed) vm.undoDelete()
    }
    // A song needs its game: picked here, whatever page asks.
    val romPick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u -> if (u != null) vm.useLsdjRom(u) else { vm.kitsAfter = false; vm.pendingPlay = null } }
    LaunchedEffect(vm.lsdjRomWanted) { if (vm.lsdjRomWanted) { vm.lsdjRomWanted = false; romPick.launch(arrayOf("*/*")) } }
    LaunchedEffect(vm.message) {
        vm.message?.let {
            kotlinx.coroutines.withTimeoutOrNull(10_000) { androidx.compose.runtime.snapshotFlow { !vm.fxPlaying }.first { idle -> idle } }
            // A beat after it ends, so the message doesn't arrive on the effect's last frame.
            kotlinx.coroutines.delay(150)
            snackbar.showSnackbar(it, withDismissAction = true); vm.message = null
        }
    }

    // A game that isn't a camera: its border, its save.
    var gameRestore by remember { mutableStateOf<Pair<String, android.net.Uri>?>(null) }
    val pickGameSave = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> val g = vm.gameOffer; vm.gameOffer = null; if (uri != null && g != null) gameRestore = g.title to uri }
    vm.gameOffer?.let { game ->
        AppDialog(onDismissRequest = { vm.gameOffer = null }, title = { Text(game.title) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (game.card) { Text("Its saves are on its SD card."); Text("Just played? Start it on your Game Boy once, so the save gets on the card.", style = MaterialTheme.typography.bodySmall) }
                    else Text(if (game.advance) "Only nanoloop two can be read so far." else if (game.saveSize > 0) "Not a camera. ${if (game.saveSize < 1024) "${game.saveSize} byte" else "${game.saveSize / 1024} KB"} save." else "Not a camera.")
                    if (game.border) AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { vm.gameOffer = null; vm.readBorder() }) { Text("Get the border") }
                    if (Carillon.isEditor(game.title)) AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { vm.gameOffer = null; vm.readSongs() }) { Text("Get the songs") }
                    // nanoloop: only read until it has been tried on a real one.
                    if (game.saveSize > 0 && !NanoCart.isNano(game.title)) AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { pickGameSave.launch(arrayOf("*/*")) }) { Text("Put a backup on it…") }
                }
            },
            confirmButton = { if (game.card) AppButton(shape = btnShape(), onClick = { vm.gameOffer = null; vm.lookOnCard(true) }) { Text("Find saves") }
                else if (game.advance) SaveToButton(onClick = { vm.gameOffer = null; vm.backUpNanoTwo() }) { Text("Back up nanoloop two") }
                else if (game.saveSize > 0) SaveToButton(onClick = { vm.gameOffer = null; vm.backUpGame(game.title) }) { Text("Back up save") } },
            dismissButton = { AppTextButton(shape = btnShape(), onClick = { vm.gameOffer = null }) { Text("Close") } })
    }
    CardWindow(vm)
    gameRestore?.let { (title, uri) ->
        AppDialog(onDismissRequest = { gameRestore = null }, title = { Text("Write over $title's save?") },
            text = { Text("The save on it is copied first.") },
            confirmButton = { SaveToButton(onClick = { gameRestore = null; vm.restoreGame(uri) }) { Text("Write") } },
            dismissButton = { AppTextButton(shape = btnShape(), onClick = { gameRestore = null }) { Text("Cancel") } })
    }

    val pickCard = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { it?.let { t -> vm.useStereoTree(t) } }
    val navActions = listOf(
        NavAction("Open a file…", Icons.Default.FolderOpen) { vm.openFrom = vm.menuButton; openSav.launch(arrayOf("*/*")) },
        NavAction("Back up cartridge", Icons.Default.SaveAlt, enabled = vm.save != null) { vm.exportSav() },
        NavAction("Print all photos…", Icons.Default.Print, enabled = vm.save != null) { printing = vm.bulkPhotos() },
        NavAction("Copy all to the library", Icons.Default.LibraryAdd, enabled = vm.save != null && !vm.partial) { vm.addToLibrary(vm.bulkPhotos()) },
        // Read, keep everything in the library, free the camera: back to shooting in seconds.
        NavAction("Move all off the cartridge", Icons.Default.MoveToInbox, enabled = vm.readerPresent && vm.busy == null) { askNotify { vm.quickDump() } },
    ) + listOfNotNull(
        // An SD card opens on the Cartridge page like a cartridge: 3D photos, games, LSDj.
        NavAction(if (vm.sdOpen) "Close SD card" else "Open SD card…", Icons.Default.SdCard) {
            when { vm.sdOpen -> vm.sdOpen = false; vm.stereoTree == null -> pickCard.launch(null); else -> vm.openCard() } },
        if (vm.has3d) NavAction("3DS over Wi-Fi…", Icons.Default.Wifi) { vm.wifiOpen = true } else null,
        // These change the whole cartridge in the reader at once: last, in red, only with a reader, and each asks first.
        NavAction("Put a backup on the cartridge…", Icons.Default.Download, enabled = vm.readerPresent && vm.busy == null, danger = true) { restoreSav.launch(arrayOf("*/*")) },
        NavAction("Erase the cartridge…", Icons.Default.Warning, enabled = vm.readerPresent && vm.busy == null, danger = true) { confirm = ConfirmAction.EraseAll },
    )
    NavShell(vm, navOpen, { navOpen = it }, page, { go(it, tapped = true) }, navActions) {
    Box(Modifier.fillMaxSize()) {
    // The Library, its 3D photos and an SD card: one screen.
    val shelfScreen: @Composable (Shelf) -> Unit = { s ->
            LibraryScreen(vm, onMenu = { navOpen = true }, onPrint = { printing = it }, onCombine = { combining = Combine(it) }, onRemove = { if (vm.binHours == 0) confirm = ConfirmAction.Forget(it) else vm.removeFromLibrary(it) },
                onRecover = { vm.recoverPhotos(it) }, onForget = { confirm = ConfirmAction.Forget(it) },
                shove = { i -> shove(centers[i]) }, onPlaced = { i, o -> centers.place(i, o) },
                onPut = { vm.forCartridge(it).let { l -> confirm = ConfirmAction.PutOnCamera(l, vm.putOverwrites(l.size), colors = it.any { p -> p.color != null }) } }, onOpen = { viewing = it }, shelf = s, onDelete = { confirm = ConfirmAction.DeleteMany(it) })
    }
    when (page) {
    Page.SETTINGS -> {
        BackHandler { back() }
        SettingsScreen(
            vm, centers = centers, onMenu = { navOpen = true },
            onEditColor = { editColor = it },
            onPrinters = { managePrinters = true },
        )
    }
    Page.LIBRARY -> {
        BackHandler { vm.sfx(Sfx.CLOSE); back() }
        shelfScreen(Shelf.PHOTOS)
    }
    Page.FRAMES -> {
        BackHandler { vm.sfx(Sfx.CLOSE); back() }
        FramesScreen(vm, onMenu = { navOpen = true })
    }
    Page.CAMERA -> {
        BackHandler { vm.sfx(Sfx.CLOSE); back() }
        CameraScreen(vm, onMenu = { navOpen = true })
    }
    Page.STEREO -> {
        BackHandler { vm.sfx(Sfx.CLOSE); vm.wantPage = Page.LIBRARY }
        shelfScreen(Shelf.THREE_D)
    }
    Page.PAINT -> {
        BackHandler { vm.sfx(Sfx.CLOSE); vm.wantPage = Page.LIBRARY }
        shelfScreen(Shelf.PAINT)
    }
    Page.SONGS -> {
        BackHandler { vm.sfx(Sfx.CLOSE); back() }
        SongsScreen(vm, onMenu = { navOpen = true })
    }
    // An SD card opened works like a cartridge, so it's shown on this page; a reader plugged in takes it back.
    Page.ALBUM -> if (vm.sdOpen) {
        LaunchedEffect(vm.readerPresent) { if (vm.readerPresent) vm.sdOpen = false }
        BackHandler { vm.sfx(Sfx.CLOSE); vm.sdOpen = false }
        shelfScreen(Shelf.CARD)
    } else Scaffold(
        bottomBar = {
            val save = vm.save
            if (save != null && vm.live == null) PickSlot(vm, picked) { now ->
                val shown = vm.cartPhotos
                val pickedLost = vm.lost.filter { it.index in now }
                val pickedPhotos = save.photos.filter { it.index in now } + pickedLost
                            // Selecting: the shared bar, plus the camera's own Recover / Delete.
                            val every = (shown.filter { it.slot >= 0 && !it.empty } + vm.lost).map { it.index }.toSet()
                            SelectionBar(vm, pickedPhotos, all = picked.containsAll(every), onAll = { picked = every },
                                onCancel = { picked = emptySet() }, onShare = { sharePhotos(context, scope, vm, pickedPhotos) },
                                onPrint = { printing = pickedPhotos }, onCombine = { combining = Combine(pickedPhotos) },
                                lead = {
                                    // Keep (to the library) first: deleted ones too, they're still on the cartridge until written over.
                                    val toKeep = pickedPhotos.filter { !it.empty }
                                    if (toKeep.isNotEmpty()) AppButton(shape = btnShape(), enabled = vm.busy == null,
                                        onClick = { picked = emptySet(); vm.addToLibrary(toKeep) }) { GbIcon(Icons.Default.LibraryAdd); Text("Keep") }
                                }) {
                                val onCart = pickedPhotos.filter { !vm.isLost(it) }
                                val toRecover = onCart.filter { it.deleted }
                                val toDelete = onCart.filter { !it.deleted }
                                // Into another save: a backup file, or from an open backup onto the cartridge.
                                val toCopy = pickedPhotos.filter { !it.empty }
                                if (toCopy.isNotEmpty()) AppOutlinedButton(shape = btnShape(), border = outlineBorder(), enabled = vm.busy == null,
                                    onClick = { copying = toCopy; picked = emptySet(); copyInto.launch(arrayOf("*/*")) }) { GbIcon(Icons.Default.SaveAlt); Text("Copy to backup…") }
                                if (toCopy.isNotEmpty() && vm.canCopyToCart) AppOutlinedButton(shape = btnShape(), border = outlineBorder(), enabled = vm.busy == null,
                                    onClick = { picked = emptySet(); vm.copyTo(toCopy, null) }) { GbIcon(Icons.Default.VideogameAsset); Text("Copy to cartridge") }
                                // Overwritten ones ("!"): back onto the cartridge, or off the list.
                                if (pickedLost.isNotEmpty()) AppTonalButton(shape = btnShape(), border = pxBorder(), enabled = vm.canEditCart,
                                    onClick = { picked = emptySet(); vm.putBack(pickedLost) }) { GbIcon(Icons.Default.Restore); Text("Put back") }
                                if (pickedLost.isNotEmpty()) AppOutlinedButton(shape = btnShape(), border = outlineBorder(),
                                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                                    onClick = { picked = emptySet(); vm.forgetLost(pickedLost) }) { GbIcon(Icons.Default.Delete); Text("Remove") }
                                if (toRecover.isNotEmpty()) AppTonalButton(shape = btnShape(), border = pxBorder(), enabled = vm.canEditCart,
                                    onClick = { picked = emptySet(); vm.recoverPhotos(toRecover) }) {
                                    GbIcon(Icons.Default.Restore); Text(if (toDelete.isEmpty()) "Recover" else "Recover ${toRecover.size}")
                                }
                                // Deleted ones can also be wiped for good, all at once.
                                if (toRecover.isNotEmpty()) AppOutlinedButton(shape = btnShape(), enabled = vm.canEditCart,
                                    border = androidx.compose.foundation.BorderStroke(2.dp, MaterialTheme.colorScheme.error),
                                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                                    onClick = { confirm = ConfirmAction.Forget(toRecover) }) {
                                    GbIcon(Icons.Default.DeleteForever); Text(if (toDelete.isEmpty()) "Delete forever" else "Delete ${toRecover.size} forever")
                                }
                                if (toDelete.isNotEmpty()) AppButton(shape = btnShape(), enabled = vm.canEditCart,
                                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                                    onClick = { confirm = ConfirmAction.DeleteMany(toDelete) }) {
                                    GbIcon(Icons.Default.Delete); Text(if (toRecover.isEmpty()) "Delete" else "Delete ${toDelete.size}")
                                }
                            }
            }
        },
        topBar = {
            TopAppBar(
                title = { BarTitle(vm, Page.ALBUM.label) },
                modifier = Modifier.gridCover().barEdge(),
                colors = gbBarColors(vm.gbTheme),
                navigationIcon = { if (!vm.menuRight) NavButton(vm) { navOpen = true } },
                actions = { if (vm.menuRight) NavButton(vm) { navOpen = true } },
            )
        },
    ) { pad ->
        val save = vm.save
        // Deleted photos wiped for good are blank, so they aren't shown at all.
        // Deleted photos only once the whole save is in.
        val shown = vm.cartPhotos; val places = vm.cartPlaces
        val grid = rememberLazyGridState(); val held = remember { mutableStateOf<Int?>(null) }
        if (vm.live == null) KeepReady(grid, shown, vm.palette, vm.garbles)
        var gridAt by remember { mutableStateOf(Offset.Zero) }
        vm.live?.let { OffScreenLoad(vm, it, grid) { gridAt } }
        TileGrid(vm, grid, held,
                vm.live?.let { l -> List(l.count) { "live$it" to it } } ?: (places.mapNotNull { (slot, p) -> p?.takeIf { it.slot >= 0 && !it.empty }?.let { "slot$slot" to it.index } } + vm.lost.map { "lost${it.index}" to it.index }),
                picked, { picked = it }, pad.calculateTopPadding(), pad.calculateBottomPadding(), Modifier.fillMaxSize().onGloballyPositioned { gridAt = it.positionInRoot() }) {
            update.newer?.takeIf { !updateLater }?.let { r ->
                item(span = { GridItemSpan(maxLineSpan) }) { UpdateCard(vm, r, update.progress, onUpdate = updater::install, onLater = { updateLater = true }) }
            }
            item(span = { GridItemSpan(maxLineSpan) }) { ReaderCard(vm, onOpenBackup = { openSav.launch(arrayOf("*/*")) }, onSdCard = { if (vm.stereoTree == null) pickCard.launch(null) else vm.openCard() }) }
            // Nothing plugged in and nothing open: what can be done without a reader.
            if (save == null && vm.live == null && !vm.readerPresent && !vm.backupOpen && vm.busy == null) item(span = { GridItemSpan(maxLineSpan) }) { NoReaderCard(vm) }

            // Player: the cartridge's 30 places from the start, each with a question mark until it's known what's there.
            val live = vm.live; val all = if (vm.playerLook) 30 else 0; val blank = live == null && vm.finding && save == null && all > 0
            if (live != null || blank) {
                // Laid out exactly like the finished album's header, so nothing moves when the photos are in.
                item(span = { GridItemSpan(maxLineSpan) }) {
                    PhotosHeader(null, (if (picked.isNotEmpty()) "${picked.size} selected · " else "") + (if (live == null) "Reading photos…" else "${live.photos.size} of ${live.count} photos in…"),
                        null, null, null, showDeleted = vm.showDeleted)
                }
                // Every square works from the start: open one before it's read and the viewer waits for it; hold to select.
                items(maxOf(all, live?.count ?: 0), key = { "live$it" }) { i ->
                    if (live == null || i >= live.count) return@items with(PlayerLook) { EmptyCube(100 + i, asks = true) }
                    LiveThumb(i, live.photos[i], vm.palette, vm.effectFor(i), vm::loadSound, picked = i in picked, came = live.at[i],
                        onLongClick = { vm.sfx(Sfx.CLICK); held.value = i; picked = picked + i }) {
                        when {
                            picked.isNotEmpty() -> { vm.sfx(Sfx.CLICK); picked = picked.toggled(i) }
                            live.photos[i] != null -> { vm.sfx(Sfx.OPEN); entering = false; viewing = live.photos[i] }
                            else -> { vm.sfx(Sfx.OPEN); waiting = i }
                        }
                    }
                }
            } else if (save != null) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Column {
                        run {
                            val ready = vm.busy == null
                            // Both at once: HDR sets leave out the color sets' photos, and worked out apart one flashed up for a moment after each delete.
                            val found by produceState(emptyList<List<CameraSave.Photo>>() to emptyList<List<CameraSave.Photo>>(), save, vm.findSets, vm.partial, vm.library.size) {
                                value = if (vm.findSets && !vm.partial) withContext(Dispatchers.Default) { vm.colorSets(save).let { it to vm.hdrSets(save, it) } } else emptyList<List<CameraSave.Photo>>() to emptyList()
                            }
                            val (sets, brackets) = found
                            PhotosHeader(null, if (vm.partial) "${save.activeCount} of 30 photos · reading the rest…" else "${save.activeCount} of 30 photos · ${vm.saveSource}",
                                onSaveAll = if (ready) ({ vm.askSaveAll() }) else null,
                                onShareAll = if (ready) ({ sharePhotos(context, scope, vm, vm.bulkPhotos()); Unit }) else null,
                                showDeleted = vm.showDeletedOn, onShowDeleted = if (vm.partial) null else ({ vm.toggleShowDeleted() }),
                                // As in the Library: with nothing to save or hold, no Save all / Share all or hint.
                                showAll = shown.isNotEmpty(), hint = if (shown.isEmpty()) "" else null, picking = picked.isNotEmpty(),
                                sets = sets.map { l -> l.first().title.removePrefix("Photo ") + "–" + l.last().title.removePrefix("Photo ") to { vm.sfx(Sfx.OPEN); combining = Combine(l) } } +
                                    brackets.map { l -> "HDR set " + l.first().title.removePrefix("Photo ") + "–" + l.last().title.removePrefix("Photo ") to { vm.sfx(Sfx.OPEN); vm.mergeStart = Merge.Mode.HDR; vm.merging = l } })
                            // An opened backup that was edited: write it back.
                            if (vm.backupChanged) AppButton(shape = btnShape(), enabled = vm.busy == null, onClick = { vm.saveBackup() }) {
                                GbIcon(Icons.Default.SaveAlt); Text("Save backup")
                            }
                        }
                    }
                }
                if (shown.isEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        EmptyNote(vm, "No photos on the cartridge.")
                    }
                }
                items(places, key = { "slot${it.first}" }) { (_, photo) ->
                    val p = photo ?: return@items EmptyPlace()
                    // Holding works without the reader (Save, Share, Print, Keep); the cartridge's own actions say if they can't.
                    val canPick = p.slot >= 0 && !p.empty && vm.busy == null
                    GridThumb(vm, p, picked = p.index in picked, shove = { shove(centers[p.index]) }, onPlaced = { centers.place(p.index, it) },
                        onLongClick = if (canPick) ({ vm.sfx(Sfx.CLICK); held.value = p.index; picked = picked + p.index }) else null, moves = movesOver(vm)) {
                        when {
                            picked.isEmpty() -> { vm.sfx(Sfx.OPEN); viewing = p }
                            canPick -> { vm.sfx(Sfx.CLICK); picked = picked.toggled(p.index) }
                        }
                    }
                }
                // Player look: the free slots as empty glass blocks, so the page always shows the cartridge's 30.
                if (vm.playerLook && places.isNotEmpty()) items(maxOf(0, 30 - places.size), key = { "free$it" }) { i -> with(PlayerLook) { EmptyCube(100 + i, asks = vm.partial) } }
                // Written over since the last read: still here (with a "!") until they're kept, put back or time out.
                if (!vm.partial) items(vm.lost, key = { "lost${it.index}" }) { p ->
                    GridThumb(vm, p, picked = p.index in picked, shove = { shove(centers[p.index]) }, onPlaced = { centers.place(p.index, it) },
                        onLongClick = { vm.sfx(Sfx.CLICK); held.value = p.index; picked = picked + p.index }, moves = movesOver(vm)) {
                        if (picked.isEmpty()) { vm.sfx(Sfx.OPEN); viewing = p } else { vm.sfx(Sfx.CLICK); picked = picked.toggled(p.index) }
                    }
                }
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                        AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { vm.sfx(Sfx.OPEN); viewing = save.gameFace }) { Text("Game Face") }
                        AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { vm.sfx(Sfx.OPEN); viewing = save.lastSeen }) { Text("Last Seen Image") }
                    }
                }
            }
        }
    }
    }
    vm.saveAsk?.let { list -> SaveAllDialog(vm, list, onChangeLook = { p -> vm.saveAsk = null; viewing = p }) }
    // Gone to the Library while something was on its way there: the rest plays from that side.
    LaunchedEffect(page) { vm.shownPage = page; vm.libraryPage(page == Page.LIBRARY || page == Page.PAINT); vm.onFramesPage = page == Page.FRAMES; if (page != Page.ALBUM) vm.letGo() }
    // Super draws its effects as a paint program does: outlined, with a hard shadow.
    Box(Modifier.fillMaxSize().paintInk(LocalSuper.current?.kind == IntroStyle.SGB, (LocalScreenGrid.current?.cellPx ?: vm.gridCell).toFloat()) { vm.fxPlaying || FlyIn.flights.isNotEmpty() || Parcel.drops.isNotEmpty() }) {
        SendOverlay(vm, centers)
        CombineOverlay(vm, centers)
        ArrivalOverlay(vm, centers, tab = page.takeIf { (it == Page.LIBRARY || it == Page.PAINT) && !navOpen })
        SaveOverlay(vm, inside = false, centers)
        PrintOverlay(vm)
        ShotOverlay(vm)
        ExtraOverlay(vm)
        FramesOutOverlay(vm, inside = false)
        WipeOverlay(vm, centers)
        SplitOverlay(vm, centers)
        androidx.compose.runtime.SideEffect { vm.tileAt = { centers[it] } }
        FlyInOverlay(vm)
        ParcelOverlay(vm)
    }
    PlugLight(vm)
    // Plain look: no send animations, so a thin bar under the top bar shows a cartridge or print job is running
    // (the Cartridge page's card has its own).
    if (!vm.gbMode && vm.busy != null && page != Page.ALBUM) {
        val p = vm.progress
        Box(Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 64.dp).fillMaxWidth()) {
            PxProgress(p)
        }
    }
    // One place for messages, whichever page is showing.
    SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding()) { androidx.compose.runtime.key(it) { Box(Modifier.popOpen(quiet = true)) { AppSnackbar(it) } } }
    }
    }

    // The photo being waited for: once it's off the cart the viewer shows it, playing it in.
    waiting?.let { i ->
        val got = vm.live?.photos?.get(i) ?: vm.save?.photos?.firstOrNull { it.index == i }
        LaunchedEffect(got) { if (got != null) { entering = true; viewing = got; waiting = null } }
        if (got == null && vm.live == null && vm.busy == null) LaunchedEffect(Unit) { waiting = null }
    }
    // As it is now: its name or comment may have changed while it's open.
    val open = viewing?.let(vm::asNow)
    if (open != null || waiting != null) {
        // Swipes go through the photos in the order the album shows them.
        val around = when {
            open == null -> emptyList()
            open.stereo != null && vm.stereoFresh?.uri == open.stereo?.uri -> emptyList()
            open.inLibrary -> vm.shownOf(vm.photosOf(vm.tabOf(open)))
            open.stereo != null -> vm.cardPhotos
            open.index >= 30 -> listOf(open)
            else -> vm.live?.let { l -> l.photos.values.sortedBy { q -> q.index } } ?: vm.cartPhotos
        }
        PhotoDialog(vm, open, around, waitingTitle = "Photo %02d".format((waiting ?: 0) + 1), entrance = entering,
            onGo = { n -> entering = false; viewing = n }, onPrint = { open?.let { printing = listOf(it) } },
            onRecover = { viewing = null; open?.let { vm.recoverPhoto(it) } },
            onForget = { open?.let { confirm = ConfirmAction.Forget(listOf(it)) }; viewing = null },
            onDelete = { open?.let { confirm = ConfirmAction.DeleteOne(it) } },
            onUnkeep = { open?.let { if (vm.binHours == 0) confirm = ConfirmAction.Forget(listOf(it)) else vm.removeFromLibrary(listOf(it)) }; viewing = null },
            onPut = { open?.let { o -> vm.forCartridge(listOf(o)).let { l -> confirm = ConfirmAction.PutOnCamera(l, vm.putOverwrites(l.size), colors = o.color != null) } } },
            onColors = { open?.let { p -> vm.libraryItem(p)?.let { item -> item.color?.let { c -> combining = Combine.edit(item.id, c) } } } }) { vm.sfx(Sfx.CLOSE); viewing = null; waiting = null; entering = false }
    }
    // No printer yet: go straight to finding one; once one is added the print dialog takes over.
    printing?.let { list ->
        if (vm.printers.isEmpty()) PrintersDialog(vm) { if (vm.printers.isEmpty()) printing = null }
        // Printing from the viewer closes it too, back to the photos.
        else PrintDialog(vm, list, onManage = { managePrinters = true }, onPrinted = { viewing = null; vm.pickDone++ }) { printing = null }
    }
    if (managePrinters) PrintersDialog(vm) { managePrinters = false }
    // From the viewer it shows the photo being viewed; from Settings, the first photo.
    vm.converting?.let { src -> ConvertDialog(vm, src) }
    combining?.let { job -> CombineDialog(vm, job) { combining = null } }
    vm.tagging?.let { TagsDialog(vm, it) { vm.tagging = null; vm.pickDone++ } }
    vm.merging?.let { MergeDialog(vm, it) { vm.merging = null; vm.mergeEditing = null; vm.mergeStart = null } }
    vm.drawing?.let { DrawScreen(vm, it) { vm.drawing = null } }
    vm.painting?.let { PaintDialog(vm, it) }
    // The Camera page's three filter shots open the same dialog.
    // A library photo open in the viewer follows its entry: new colours after an edit, closed once it's gone.
    LaunchedEffect(vm.library) { viewing?.let { v -> if (v.inLibrary && v.stereo == null) viewing = vm.libraryPhotos.firstOrNull { it.stem == v.stem } } }
    LaunchedEffect(vm.combineRequest) { vm.combineRequest?.let { combining = Combine(it, fresh = true); vm.combineRequest = null } }
    editColor?.let { slot -> ColorDialog(vm.palette.colors[slot], onDismiss = { editColor = null }) { vm.setCustomColor(slot, it); editColor = null } }
    var eraseBackup by remember { mutableStateOf(true) }
    confirm?.let { action ->
        // Its own warning tone, so a confirmation that changes the camera never sounds like an ordinary tap.
        LaunchedEffect(action) { vm.sfx(Sfx.WARNING) }
            val take: () -> Unit = {
                confirm = null
                // Done once it's said yes to, on every page alike (the shelves' selection too, where a deleted photo
                // can stay in the list, marked: the SD card's since its bin).
                picked = emptySet(); vm.selectionDone++
                when (action) {
                    is ConfirmAction.DeleteOne -> { viewing = null; vm.deletePhoto(action.photo) }
                    is ConfirmAction.DeleteMany -> vm.deletePhotos(action.photos)
                    ConfirmAction.EraseAll -> vm.eraseEverything(eraseBackup)
                    is ConfirmAction.Forget -> vm.forgetPhotos(action.photos)
                    is ConfirmAction.Restore -> vm.restoreSave(action.uri)
                    is ConfirmAction.PutOnCamera -> { viewing = null; vm.putOnCamera(action.photos) }
                }
            }
        AppDialog(
            onDismissRequest = { confirm = null },
            icon = if (LocalGbLook.current) null else ({ Icon(Icons.Default.Warning, null) }),
            title = { Text(action.title) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(action.text)
                    // What's on screen may be an opened backup: say which one this writes to.
                    if ((action == ConfirmAction.EraseAll || action is ConfirmAction.Restore) && vm.backupOpen)
                        Text("This is the cartridge in the reader, not the open backup.", fontWeight = FontWeight.Bold)
                    if (action == ConfirmAction.EraseAll) CheckRow(eraseBackup, { eraseBackup = !eraseBackup }, "Save a backup to Download/Handheld Studio first")
                }
            },
            confirmButton = {
                // A careful one swaps them: the big button keeps you safe, the step is the small red one.
                if (action.careful) AppButton(shape = btnShape(), onClick = { vm.sfx(Sfx.CLOSE); confirm = null }) { Text("Cancel") }
                else AppButton(shape = btnShape(), onClick = take, colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)) { Text(action.button) }
            },
            dismissButton = {
                if (action.careful) AppTextButton(shape = btnShape(), onClick = take,
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text(action.button) }
                else AppTextButton(shape = btnShape(), onClick = { confirm = null }) { Text("Cancel") }
            },
        )
    }
}

/**
 * A step that asks first. [careful]: one that can't be taken back later, unlike its look-alikes (an SD card's photos
 * go at once, while a cartridge's are only marked deleted; owner): Cancel is the big button and the step the small one.
 */
/** Photos on the SD card (not kept in Handheld Studio): deleting them takes them off the card at once. */
private fun List<CameraSave.Photo>.onCard() = any { it.stereo != null && !it.inLibrary }
/** What deleting off the card does: into the bin for its time (Settings), or gone at once with the bin on Instant. */
private val CARD_GONE get() = when (Library.binHours) {
    0 -> "Unlike the cartridge, the SD card doesn't mark them as deleted: they're gone at once. Undo only works right after."
    -1 -> "Off the card now. Handheld Studio keeps them in the bin to recover."
    else -> "Off the card now. Handheld Studio keeps them for ${binLabel(Library.binHours)} to recover."
}

internal sealed class ConfirmAction(val title: String, val text: String, val button: String, val careful: Boolean = false) {
    class DeleteMany(val photos: List<CameraSave.Photo>) : ConfirmAction(
        (if (photos.size == 1) "Delete ${photos[0].title}" else "Delete ${photos.size} photos") + (if (photos.onCard()) " from the SD card?" else "?"),
        if (photos.onCard()) CARD_GONE else "You can undo it right after.",
        "Delete", careful = photos.onCard() && Library.binHours == 0,
    )
    class DeleteOne(val photo: CameraSave.Photo) : ConfirmAction(
        "Delete ${photo.title}" + (if (listOf(photo).onCard()) " from the SD card?" else "?"),
        if (listOf(photo).onCard()) CARD_GONE else "Removed from the cartridge.",
        "Delete", careful = listOf(photo).onCard() && Library.binHours == 0,
    )
    data object EraseAll : ConfirmAction(
        "Erase the cartridge?",
        "All its photos, Game Face, settings and scores.",
        "Erase everything",
    )
    class PutOnCamera(val photos: List<CameraSave.Photo>, overwrites: Int, colors: Boolean = false) : ConfirmAction(
        if (photos.size == 1) "Put it on the cartridge?" else "Put ${photos.size} photos on the cartridge?",
        (if (colors) "Colors go on as their filter shots. " else "") +
        (if (photos.size == 1) "Goes into a free spot." else "They go into free spots.") +
            when (overwrites) { 0 -> ""; 1 -> " One deleted photo is written over for good."
                else -> " $overwrites deleted photos are written over for good." },
        "Put on cartridge",
    )
    class Forget(val photos: List<CameraSave.Photo>) : ConfirmAction(
        if (photos.size == 1) "Delete ${photos[0].title} forever?" else "Delete ${photos.size} photos forever?",
        if (photos.size == 1) "Can't be recovered after this."
        else "Can't be recovered after this.",
        "Delete forever",
    )
    class Restore(val uri: android.net.Uri) : ConfirmAction(
        "Put this backup on the cartridge?",
        "Replaces what's on the cartridge. What's on it now is backed up first.",
        "Write",
    )
}


/** No reader: the app still does things, with a picture of the phone's made into a photo. */
@Composable
private fun NoReaderCard(vm: CamViewModel) {
    Column(Modifier.fillMaxWidth().padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("No reader?", style = MaterialTheme.typography.titleSmall)
        ButtonRow {
            AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { vm.sfx(Sfx.CLICK); vm.askPicture = true; vm.wantPage = Page.LIBRARY }) {
                GbIcon(Icons.Default.FolderOpen); Text("Add a picture…") }
        }
    }
}

/** A Game Boy cartridge in 8 × 8 blocks: body (#), label (o). */
private val CART = listOf("#######.", "#.....##", "#.oooo.#", "#.oooo.#", "#.oooo.#", "#......#", "#......#", "########")

@Composable
internal fun ReaderCard(vm: CamViewModel, onOpenBackup: () -> Unit, onSdCard: () -> Unit, present: Boolean = vm.readerPresent, cartIn: Boolean? = vm.cartIn) {
    val gb = LocalGbLook.current
    val density = androidx.compose.ui.platform.LocalDensity.current
    val cell = LocalScreenGrid.current?.cellPx?.toFloat() ?: with(density) { 3.dp.toPx() }
    // The reader comes in from below (where the cable is): the card is bumped up. Once a camera cartridge is found in
    // it, the cartridge drops in from the top of the card and the card bumps down as it lands. Pulled out: a bump
    // down and the cartridge flies back out the top. Plug-in effect Off: no bumps, the cartridge just shows.
    val moves = vm.plugLook != PlugLook.OFF
    val cartShown = present && cartIn == true
    val slide = remember { androidx.compose.animation.core.Animatable(if (cartShown) 1f else 0f) }
    val bump = remember { androidx.compose.animation.core.Animatable(0f) }
    var seenReader by remember { mutableStateOf(present) }
    var seenCart by remember { mutableStateOf(cartShown) }
    var holdBar by remember { mutableStateOf(false) }
    val kick = with(density) { 6.dp.toPx() }
    val springy = androidx.compose.animation.core.spring<Float>(dampingRatio = 0.3f, stiffness = 500f)
    LaunchedEffect(present) {
        if (present == seenReader) return@LaunchedEffect
        seenReader = present
        if (!moves) return@LaunchedEffect
        if (present) launch { holdBar = true; kotlinx.coroutines.delay(550); holdBar = false }
        if (present) {
            // With an effect over the screen, its own sound plays instead.
            if (!(vm.gbMode && vm.plugLook.overlay)) vm.sfx(Sfx.DETECTED)
            bump.snapTo(-kick); bump.animateTo(0f, springy)
        }
        else { bump.snapTo(kick); bump.animateTo(0f, springy) }
    }
    LaunchedEffect(cartShown) {
        if (cartShown == seenCart) return@LaunchedEffect
        seenCart = cartShown
        if (!moves) { slide.snapTo(if (cartShown) 1f else 0f); return@LaunchedEffect }
        if (cartShown) {
            slide.animateTo(1f, androidx.compose.animation.core.tween(280, easing = androidx.compose.animation.core.FastOutLinearInEasing))
            vm.sfx(Sfx.LAND)
            bump.snapTo(kick)
            bump.animateTo(0f, springy)
        } else {
            vm.sfx(Sfx.SWISH)
            slide.animateTo(0f, androidx.compose.animation.core.tween(300, easing = androidx.compose.animation.core.LinearOutSlowInEasing))
        }
    }
    // GB mode moves in whole grid cells.
    fun snap(px: Float) = if (gb) kotlin.math.round(px / cell) * cell else px
    // LSDj in the reader: its songs can be read, so the button is lit too.
    val songsIn = cartIn == false && vm.cartGame?.let { LsdjSave.isLsdj(it) } == true
    val lit by androidx.compose.animation.animateColorAsState(
        if (present && (cartIn != false || songsIn)) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant, label = "lit")
    val litText by androidx.compose.animation.animateColorAsState(
        if (present && (cartIn != false || songsIn)) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant, label = "litText")
    AppCard(Modifier.fillMaxWidth().graphicsLayer { translationY = snap(bump.value) }) {
        Box(Modifier.fillMaxWidth().clipToBounds()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(10.dp).clip(pxCircle()).background(if (present) Color(0xFF4CAF50) else Color(0xFF9E9E9E)))
                Spacer(Modifier.width(8.dp))
                Text(
                    when {
                        present && cartIn == false -> vm.cartGame?.takeIf { it.isNotBlank() }?.let { if (LsdjSave.isLsdj(it)) "LSDj is in" else "$it is in" } ?: "Put the camera cartridge in"
                        // Plugged in while a backup is shown: the photos below aren't the cartridge's yet.
                        present && vm.backupOpen -> "A backup is open. Read to see the cartridge."
                        present -> vm.readerLabel ?: "GBxCart RW connected"
                        vm.backupOpen && vm.save != null -> "A backup is open"
                        else -> "Plug in a GBxCart RW with the cartridge"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            // Same height busy or not, so the album below never jumps when a read starts or ends. Just plugged in,
            // the lit button stays a moment for the bump, then the read's bar takes over.
            val busy = vm.busy?.takeIf { !holdBar }
            Box(Modifier.fillMaxWidth().heightIn(min = 56.dp), contentAlignment = Alignment.Center) {
                if (busy != null) Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(busy, fontWeight = FontWeight.Medium, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    PxProgress(vm.progress)
                } else if (!present) Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    // Nothing to read yet: what else there is to do.
                    var at by remember { mutableStateOf(Offset.Zero) }
                    AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { vm.openFrom = at; onOpenBackup() },
                        modifier = Modifier.weight(1f).fillMaxHeight().heightIn(min = 52.dp).onGloballyPositioned { at = it.boundsInRoot().center },
                        contentPadding = PaddingValues(horizontal = 4.dp)) {
                        GbIcon(Icons.Default.FolderOpen); Text("Open a file…", maxLines = 2)
                    }
                    // An SD card opens here like a cartridge: 3D photos, games, LSDj (Library is in the menu).
                    AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { vm.sfx(Sfx.CLICK); onSdCard() }, modifier = Modifier.fillMaxHeight().heightIn(min = 52.dp),  // as wide as its words: they never break
                        contentPadding = PaddingValues(horizontal = 8.dp)) {
                        GbIcon(Icons.Default.SdCard); Text("SD card", maxLines = 1)
                    }
                } else AppButton(shape = btnShape(), onClick = { vm.readCamera() }, modifier = Modifier.fillMaxWidth().height(52.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = lit, contentColor = litText)) {
                    GbIcon(Icons.Default.Download); Text(if (songsIn) "Read songs" else "Read cartridge")
                }
            }
        }
        // The cartridge, top right; above the card (cut off) while nothing's plugged in.
        val body = MaterialTheme.colorScheme.onSurface
        val label = MaterialTheme.colorScheme.primary
        val size = with(density) { (cell * 8).toDp() }
        Box(Modifier.align(Alignment.TopEnd).padding(top = 10.dp, end = 16.dp).size(size).graphicsLayer {
            translationY = snap(-(1f - slide.value) * (size.toPx() + 12.dp.toPx() + 10.dp.toPx()))
        }) {
            if (gb) androidx.compose.foundation.Canvas(Modifier.matchParentSize()) {
                CART.forEachIndexed { y, row -> row.forEachIndexed { x, c ->
                    if (c != '.') drawRect(if (c == 'o') label else body, Offset(x * cell, y * cell), androidx.compose.ui.geometry.Size(cell, cell))
                } }
            } else Icon(CartridgeIcon, null, Modifier.matchParentSize(), tint = body)
        }
        }
    }
}

/** A symbol drawn with the border's own pixel font, 2 dp per font pixel, so the button shows exactly what goes on the picture. */
@Composable
internal fun FontGlyph(c: String) {
    val ink = LocalContentColor.current
    val w = PixelFont.width(c, 1).coerceAtLeast(1)
    val cell = LocalScreenGrid.current?.unit ?: 5
    val d = androidx.compose.ui.platform.LocalDensity.current
    androidx.compose.foundation.Canvas(Modifier.size(with(d) { (w * cell).toDp() }, with(d) { (7 * cell).toDp() }).semantics { contentDescription = tr(c) }) {
        val p = size.height / 7f
        PixelFont.draw(c, 0, 0, 1) { x, y -> drawRect(ink, Offset(x * p, y * p), androidx.compose.ui.geometry.Size(p, p)) }
    }
}

/** A small heading over a group of controls. */
@Composable
internal fun GroupLabel(text: String, moves: Modifier = Modifier) {
    // Area and setting names are all bold titles (the pixel font's real bold in GB mode).
    Text(text, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = moves.padding(top = 2.dp))
}

/** A pop-up's picture: as wide as it gets, but on a phone on its side only part of the height, so the controls show too. */
@Composable
internal fun Modifier.pictureSize(ratio: Float): Modifier {
    val tall = androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp
    return if (tall >= 480) fillMaxWidth().aspectRatio(ratio)
        else fillMaxWidth().height((tall * 0.45f).dp).wrapContentSize(Alignment.Center).aspectRatio(ratio, matchHeightConstraintsFirst = true)
}

/** The app name drawn with the pixel font, for the Game Boy look. */
@Composable
private fun PixelTitle(text: String, palette: Palette) {
    val bmp = remember(text, palette) {
        val w = PixelFont.width(text, 1) + 2
        val px = IntArray(w * 9)
        PixelFont.draw(text, 1, 1, 1) { x, y -> px[y * w + x] = palette.argb(0) }
        android.graphics.Bitmap.createBitmap(px, w, 9, android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap()
    }
    // One grid cell per font pixel, like all the other text.
    val cell = LocalScreenGrid.current?.unit ?: 6
    val h = with(androidx.compose.ui.platform.LocalDensity.current) { (9 * cell).toDp() }
    Image(bmp, text, Modifier.height(h).aspectRatio(bmp.width / 9f), contentScale = ContentScale.FillBounds, filterQuality = FilterQuality.None)
}


@Composable
internal fun UpdateCard(vm: CamViewModel, r: Release, progress: Float?, onUpdate: () -> Unit, onLater: (() -> Unit)? = null) {
    AppCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("New version ${r.version}", style = MaterialTheme.typography.titleMedium)
            if (r.notes.isNotBlank()) Text(r.notes, style = MaterialTheme.typography.bodySmall, maxLines = 6, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            if (progress != null && vm.gbMode) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                FillingCart(vm, progress); Text("${(progress * 100).toInt()}%", style = MaterialTheme.typography.titleMedium)
            } else if (progress != null) PxProgress(progress)
            else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AppButton(shape = btnShape(), onClick = onUpdate) { GbIcon(Icons.Default.SystemUpdate); Text("Update") }
                if (onLater != null) AppTextButton(shape = btnShape(), onClick = onLater) { Text("Later") }
            }
        }
    }
}

/** The app's messages: the regular snackbar, with the pixel ✕ in GB mode instead of the smooth one. */
@Composable
private fun AppSnackbar(data: SnackbarData) {
    if (hasConsoleMessage()) { ConsoleMessage(data); return }
    Snackbar(
        modifier = Modifier.padding(12.dp).gridCover(),
        shape = if (LocalGbLook.current) androidx.compose.ui.graphics.RectangleShape else androidx.compose.material3.SnackbarDefaults.shape,
        // In the bar's own text colour: the theme's button colour is the bar's colour in GB mode (Undo was invisible).
        action = data.visuals.actionLabel?.let { label -> { AppTextButton(shape = btnShape(), onClick = { data.performAction() }) {
            Text(label, color = if (LocalGbLook.current) MaterialTheme.colorScheme.inverseOnSurface else androidx.compose.material3.SnackbarDefaults.actionColor,
                fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
        } } },
        dismissAction = if (data.visuals.withDismissAction) ({ AppIconButton("Close", onClick = { data.dismiss() }) { SmallIcon(Icons.Default.Close) } }) else null,
    ) { Text(data.visuals.message) }
}

/** A backup of everything in Handheld Studio: what's in it, and whether its settings come too. */
@Composable
private fun RestoreAsk(vm: CamViewModel, uri: android.net.Uri, about: AppBackup.About) {
    var settings by remember { mutableStateOf(true) }
    val made = remember(about) { java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM).format(java.util.Date(about.made)) }
    AppDialog(onDismissRequest = { vm.restoreAsk = null }, title = { Text("Restore this backup?") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("From $made" + holds(about.photos, about.frames, about.songs, about.three).let { if (it.isEmpty()) "." else ": $it." })
            Text("What's here now stays.")
            SettingRow("Its settings too", icon = null, subtitle = null) { PxSwitch(settings, { settings = !settings }) }
        } },
        confirmButton = { AppButton(shape = btnShape(), onClick = { vm.restoreAll(uri, settings) }) { Text("Restore") } },
        dismissButton = { AppTextButton(shape = btnShape(), onClick = { vm.restoreAsk = null }) { Text("Cancel") } })
}
@Composable
private fun ImportAsk(vm: CamViewModel, ask: List<Triple<android.net.Uri, String, StereoImport.Split?>>) {
    var pick by remember(ask) { mutableStateOf(ask.firstNotNullOfOrNull { it.third } ?: StereoImport.Split.SIDE) }
    val source by produceState<android.graphics.Bitmap?>(null, ask) { value = vm.importPreview(ask.first().first, ask.first().second) }
    val eyes = remember(source, pick) { source?.let { runCatching { StereoImport.eyes(it, pick) }.getOrNull() } }
    var eye by remember { mutableIntStateOf(0) }
    LaunchedEffect(eyes) { while (eyes != null) { kotlinx.coroutines.delay(vm.wiggleMs.toLong()); eye = 1 - eye } }
    AppDialog(onDismissRequest = { vm.importAsk = null }, title = { Text("Make it 3D?") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            eyes?.let { (l, r) -> val b = if (eye == 0) l else r
                Image(b.asImageBitmap(), null, Modifier.fillMaxWidth().aspectRatio(b.width.toFloat() / b.height).noGrid(), contentScale = ContentScale.Fit) }
                ?: Text("Where are the two pictures?", style = MaterialTheme.typography.bodySmall)
            ChipRow { for (sp in StereoImport.Split.entries) PxChip(pick == sp, { vm.sfx(Sfx.CLICK); pick = sp }, { Text(sp.label) }) }
        } },
        confirmButton = { AppButton(shape = btnShape(), onClick = { vm.importAsk = null; ask.forEach { (u, n) -> vm.importStereo(u, n, pick) } }) { Text("Make it 3D") } },
        dismissButton = { AppTextButton(onClick = { vm.importAsk = null }) { Text("Cancel") } })
}
