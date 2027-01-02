package dev.oddgadgets.handheldstudio

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Piano
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.Loop
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.ViewInAr
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Brush
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material.icons.filled.SdCard
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.StopCircle
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.VideogameAsset
import androidx.compose.material.icons.filled.LibraryAdd
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** The pages in the menu and docks: Songs only once the owner opened their LSDj game file (set by [CamViewModel]). */
object MenuPages {
    var songs by mutableStateOf(false)
    var stereo by mutableStateOf(false)
    // The Library's tabs ([LibraryTabs]) are no pages of their own in menus.
    val shown get() = Page.entries.filter { (it != Page.SONGS || songs) && it.home == it }
}

/** The menu or dock entry a page sits under: the Library's tabs under Library. */
val Page.home get() = if (this == Page.STEREO || this == Page.PAINT) Page.LIBRARY else this

/** The Library's tabs, once there's something for a second one: Photos, 3D photos, Mario Paint. */
@Composable
fun LibraryTabs(vm: CamViewModel, page: Page) {
    // The one you're on stays when its last picture goes.
    val tabs = Page.entries.filter { it == page || it in vm.libraryTabs }
    if (tabs.size < 2) return
    ChipRow { tabs.forEach { p -> PxChip(page == p, { if (page != p) { vm.sfx(Sfx.CLICK); vm.wantPage = p } }, { Text(if (p == Page.LIBRARY) "Photos" else p.label) }, icon = p.icon) } }
}

/** LSDj's songs: on the cartridge in the reader, or in an opened backup. Save, share, add, delete. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SongsScreen(vm: CamViewModel, onMenu: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val add = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { if (it.isNotEmpty()) vm.addSongs(it) }
    // [add] is for the save that's open, this one keeps them.
    val more = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { if (it.isNotEmpty()) vm.addSongs(it, save = false) }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(vm::openSaveFile) }
    val card = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { it?.let(vm::useCard) }
    // The card may have been put in or taken out since.
    androidx.compose.runtime.LaunchedEffect(Unit) { vm.scanCard() }
    // Songs go on when the page closes; a recording ends with it.
    androidx.compose.runtime.DisposableEffect(Unit) { vm.lsdjTouched(); onDispose { if (vm.recording) vm.toggleRecord(); vm.lsdjTouched() } }
    var deleting by remember { mutableStateOf<LsdjSave.Song?>(null) }
    // A song being renamed, how long its name can be in LSDj (null: any), and what to do with the new one.
    var naming by remember { mutableStateOf<Triple<String, Int?, (String) -> Unit>?>(null) }
    var audioOf by remember { mutableStateOf<Tune?>(null) }
    var forgetting by remember { mutableStateOf<CamViewModel.KeptSong?>(null) }
    // The songs of a kept file that has more than one, and which long lists are shown whole.
    var listing by remember { mutableStateOf<CamViewModel.KeptSong?>(null) }
    var whole by remember { mutableStateOf(emptySet<String>()) }
    // Whose playlists are asked for, and the playlist that's open.
    var listed by remember { mutableStateOf<Pair<String, Tune>?>(null) }
    var listOpen by remember { mutableStateOf<String?>(null) }
    fun lists(key: String, f: Tune) = RowAct("Playlists…", Icons.Default.LibraryMusic) { vm.sfx(Sfx.OPEN); listed = key to f }
    fun <T> LazyListScope.fold(id: String, all: List<T>, key: (T) -> Any, row: @Composable androidx.compose.foundation.lazy.LazyItemScope.(T) -> Unit) { val few = all.size > FEW + 2 && id !in whole
        items(if (few) all.take(FEW) else all, key = key, itemContent = row)
        if (few) item(key = "more$id") { AppTextButton(shape = btnShape(), modifier = movesOver(vm), onClick = { vm.sfx(Sfx.OPEN); whole = whole + id }) { Text("Show all ${all.size}") } } }
    androidx.compose.runtime.LaunchedEffect(Unit) { vm.loadKept() }
    val s = vm.lsdj
    val idle = vm.busy == null
    // A song on its way out: where to is asked ([SaveSong]); a Mario Paint one, whose save is being picked.
    var out by remember { mutableStateOf<Pair<Tune, Boolean>?>(null) }
    var saving by remember { mutableStateOf<PaintSong?>(null) }
    var keys by remember { mutableStateOf(false) }; var choosing by remember { mutableStateOf<Choosing?>(null) }
    val paintSave = rememberPaintSave(vm) { u -> val f = saving; saving = null; if (f != null) vm.songToSave(f, u) }
    fun painted(f: PaintSong, file: java.io.File? = null) = listOf(RowAct(if (file != null) "Edit" else "Edit a copy", Icons.Default.Edit) { vm.editSong(f, file) })
    // Deleted songs that are still there, and what's left of damaged ones.
    val found by androidx.compose.runtime.produceState(emptyList<LsdjRescue.Found>(), s) { value = if (s == null) emptyList() else kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { LsdjRescue.found(s) } }
    // The list Play moves through: saved songs in order, then the working one.
    fun queue() = vm.lsdj?.let { l -> l.songs.map { "slot:${it.slot}" to l.file(it.slot) } + ("working" to l.working()) }
    fun share(f: Tune) = scope.launch {
        vm.songUri(f)?.let { u ->
            vm.sfx(Sfx.CLICK)
            shareUris(context, arrayListOf(u), "application/octet-stream")
        }
    }
    /** Asks where a song goes; [kept]: it's in Handheld Studio already. */
    fun save(f: Tune, kept: Boolean = false) { vm.sfx(Sfx.OPEN); out = f to kept }
    /** Into an LSDj song, alone or with others; [file]: it has more songs, one of them is picked first. */
    fun remix(f: Tune, file: Boolean = false) = RowAct("Remix or join…", Icons.Default.Sync) { listing = null; if (file) vm.startMix(open = f) else vm.startMix(f) }
    fun inLsdj(get: ((Tune) -> Unit) -> Unit) = RowAct("Open in LSDj", Icons.Default.VideogameAsset) { get { f -> (f as? LsdjSave.SongFile)?.let { vm.openLsdj(it) } } }
    Scaffold(topBar = {
        TopAppBar(title = { BarTitle(vm, Page.SONGS.label) }, navigationIcon = { if (!vm.menuRight) NavButton(vm, onMenu) },
            actions = { if (vm.menuRight) NavButton(vm, onMenu) }, modifier = Modifier.gridCover().barEdge(), colors = gbBarColors(vm.gbTheme))
    }, bottomBar = { if (vm.playingSong != null) NowPlaying(vm) }) { pad ->
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, pad.calculateTopPadding() + 8.dp, 16.dp, pad.calculateBottomPadding() + 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            // Two things to do for somebody new; what they lead to is said in their windows. All that's about a save is with the save.
            item(key = "top") { val none = s == null && vm.keptSongs.isEmpty() && vm.cardSaves.isEmpty() && vm.paintSound == null
                AppCard(Modifier.fillMaxWidth()) { Column(Modifier.padding(16.dp, 12.dp)) {
                    if (none) Text("Make your own music, or add songs to play.", style = MaterialTheme.typography.bodyMedium)
                    vm.busy?.let { b -> Text(b, style = MaterialTheme.typography.bodySmall); Column(Modifier.padding(vertical = 4.dp)) { PxProgress(vm.progress) } }
                    // Under each other: beside, the second one was cut off in the pixel looks.
                    Column(Modifier.padding(top = 4.dp)) {
                        AppButton(shape = btnShape(), modifier = Modifier.fillMaxWidth(), enabled = idle, onClick = { vm.sfx(Sfx.OPEN); choosing = Choosing.MAKE }) { GbIcon(Icons.Default.MusicNote); Text("Make music") }
                        AppOutlinedButton(shape = btnShape(), border = outlineBorder(), modifier = Modifier.fillMaxWidth(), enabled = idle, onClick = { vm.sfx(Sfx.OPEN); choosing = Choosing.ADD }) { GbIcon(Icons.Default.Add); Text("Add songs") } }
                } }
            }
            if (s != null) item(key = "save") { AppCard(Modifier.fillMaxWidth()) { Column(Modifier.padding(16.dp, 12.dp)) {
                Text("LSDj save", style = MaterialTheme.typography.titleSmall)
                Text(when { vm.songsUri != null && vm.cardSaves.any { it.uri == vm.songsUri } -> "From the SD card"; vm.songsRepaired -> "A repaired copy"; vm.songsUri != null -> "From a backup"; else -> "From the cartridge" }, style = MaterialTheme.typography.bodySmall)
                Text("${s.freeBlocks} of ${LsdjSave.BLOCKS} blocks free", style = MaterialTheme.typography.bodySmall)
                Column(Modifier.padding(vertical = 4.dp)) { PxProgress(1f - s.freeBlocks / LsdjSave.BLOCKS.toFloat()) }
                ChipRow(Modifier.padding(top = 4.dp)) {
                    if (vm.cartHome?.copy.let { it != null && it == vm.songsUri }) SaveToButton({ vm.saveHome() }, enabled = idle) { GbIcon(Icons.Default.SdCard); Text("Save to cart") }
                    AppOutlinedButton(shape = btnShape(), border = outlineBorder(), enabled = idle, onClick = { vm.openLsdj() }) { GbIcon(Icons.Default.VideogameAsset); Text("Open in LSDj") }
                    SaveToButton(onClick = { vm.backUpSongs() }) { GbIcon(Icons.Default.SaveAlt); Text("Back up") }
                    AppOutlinedButton(shape = btnShape(), border = outlineBorder(), enabled = idle, onClick = { vm.sfx(Sfx.CLICK); add.launch(arrayOf("*/*")) }) { GbIcon(Icons.Default.Add); Text("Add songs…") }
                    if (s.songs.isNotEmpty()) { AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { vm.keepSongs(s.songs.map { s.file(it.slot) }) }) { GbIcon(Icons.Default.LibraryAdd); Text("Keep all") }
                        SaveToButton(onClick = { vm.saveAllSongs() }) { GbIcon(Icons.Default.Download); Text("Save all") } }
                    if (vm.songsUri == null && vm.readerPresent) AppOutlinedButton(shape = btnShape(), border = outlineBorder(), enabled = idle, onClick = { vm.readSongs() }) { GbIcon(CartridgeIcon); Text("Read again") } }
            } } }
            val copies = vm.lsdjTool && vm.cardTree != null
            if (vm.cardSaves.isNotEmpty() || copies) {
                item(key = "cardLabel") { GroupLabel("On the SD card") }
                if (copies) item(key = "copies") { AppOutlinedButton(shape = btnShape(), border = outlineBorder(), enabled = idle, onClick = { vm.lookOnCard(false) }) { GbIcon(Icons.Default.SdCard); Text("LSDj copies") } }
                fold("card", vm.cardSaves, key = { "card${it.uri}" }) { f ->
                    if (f.kind == CamViewModel.CardKind.SAVE) Column {
                        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(f.path, style = MaterialTheme.typography.titleMedium, maxLines = 2, modifier = Modifier.weight(1f))
                            if (vm.songsUri != f.uri) AppTonalButton(shape = btnShape(), enabled = idle, onClick = { vm.openCardSave(f.uri) }) { Text("Open") }
                        }
                        HorizontalDivider()
                    } else SongRow(vm, f.path, about(f.program, more = if (f.kind == CamViewModel.CardKind.WORKING) tr("One song (working)") else null),
                        vm.playingSong == "card:${f.uri}", { scope.launch { vm.cardSong(f)?.let { vm.playSong("card:${f.uri}", it, listOf("card:${f.uri}" to it)) } } },
                        listOfNotNull(if (f.program == LsdjSave.PROGRAM) RowAct("Open in LSDj", Icons.Default.VideogameAsset) { vm.openCardSong(f) } else null, RowAct("Remix or join…", Icons.Default.Sync) { scope.launch { vm.cardSong(f)?.let { vm.startMix(it) } } }), { scope.launch { vm.cardSong(f)?.let { save(it) } } })
                }
            }
            if (s != null) {
                item(key = "workingLabel") { GroupLabel("Working on") }
                item(key = "working") { SongRow(vm, s.workingName?.ifBlank { null } ?: tr("Not saved yet"), about(LsdjSave.PROGRAM), vm.playingSong == "working", { vm.playSong("working", s.working(), queue()) },
                    listOf(RowAct("Open in LSDj", Icons.Default.VideogameAsset) { vm.openLsdj() }, remix(s.working()), lists("working", s.working())), { save(s.working()) }) }
                item(key = "savedLabel") { GroupLabel("Saved songs") }
                if (s.songs.isEmpty()) item(key = "none") { Text("None yet.", style = MaterialTheme.typography.bodyMedium) }
                items(s.songs, key = { "song${it.blocks.firstOrNull() ?: "s${it.slot}"}" }) { song ->
                    SongRow(vm, "%02d  %s".format(song.slot + 1, song.name.ifEmpty { "(no name)" }), about(LsdjSave.PROGRAM, more = "v.%02X · %d bl.".format(song.version, song.blocks.size)),
                        vm.playingSong == "slot:${song.slot}", { vm.playSong("slot:${song.slot}", s.file(song.slot), queue()) },
                        listOfNotNull(inLsdj { it(s.file(song.slot)) }, remix(s.file(song.slot)), lists("slot:${song.slot}", s.file(song.slot)),
                            if (idle) RowAct("Rename", Icons.Default.Edit) { vm.sfx(Sfx.CLICK); naming = Triple(song.name, LsdjSave.NAME) { n -> vm.renameSong(song.slot, n) } } else null,
                            if (idle && song !== s.songs.first()) RowAct("Move up", Icons.Default.KeyboardArrowUp) { vm.moveSong(song.slot, -1) } else null,
                            if (idle && song !== s.songs.last()) RowAct("Move down", Icons.Default.KeyboardArrowDown) { vm.moveSong(song.slot, 1) } else null,
                            if (idle) RowAct("Delete", Icons.Default.Delete) { vm.sfx(Sfx.CLICK); deleting = song } else null), { save(s.file(song.slot)) }, moves = movesOver(vm))
                }
            }
            if (s != null && found.isNotEmpty()) {
                item(key = "foundLabel") { GroupLabel(if (found.all { it.whole }) "Deleted, still there" else if (found.none { it.whole }) "Damaged" else "Deleted or damaged", movesOver(vm)) }
                items(found, key = { "found${it.blocks.first()}" }) { f -> val id = "found:${f.blocks.first()}"
                    SongRow(vm, f.song.name.ifBlank { "(no name)" }, f.song.about(tr(if (f.whole) "Deleted" else "Damaged, ${(f.read * 100).toInt()}% read")), vm.playingSong == id,
                        { vm.playSong(id, f.song, found.map { "found:${it.blocks.first()}" to it.song }) },
                        listOfNotNull(inLsdj { it(f.song) }, remix(f.song), f.slot?.takeIf { idle }?.let { n -> RowAct("Delete", Icons.Default.Delete) { vm.sfx(Sfx.CLICK); deleting = LsdjSave.Song(n, f.song.name, f.song.version, f.blocks) } }), { save(f.song) },
                        add = if (idle) RowAct("Put back", Icons.Default.Add) { vm.putBackSong(f) } else null, moves = movesOver(vm))
                }
            }
            // Everything kept, each song under what made it.
            run { val (lsdjs, rest) = vm.keptSongs.partition { it.song is LsdjSave.SongFile }; val (paints, others) = rest.partition { it.song is PaintSong }; val queue = (lsdjs + paints + others).flatMap { it.round }
                fun kept(of: String, l: List<CamViewModel.KeptSong>) = fold("kept$of", l, key = { "kept${it.file.name}" }) { k -> val lsdj = k.song as? LsdjSave.SongFile; val name = k.song.title
                    SongRow(vm, name.ifBlank { "(no name)" }, k.song.about(k.file.nameWithoutExtension.takeIf { lsdj != null && it != name.trim() }), k.playing(vm.playingSong),
                        { if (k.playing(vm.playingSong)) vm.stopSong() else k.first.let { (id, f) -> vm.playSong(id, f, queue) } },
                        listOfNotNull(if (k.queue.size > 1) RowAct("All songs", Icons.Default.MusicNote) { vm.sfx(Sfx.OPEN); listing = k } else null) +
                        ((k.song as? PaintSong)?.let { painted(it, k.file) } ?: listOfNotNull(if (lsdj != null) inLsdj { it(lsdj) } else null)) + remix(k.song, file = k.queue.size > 1) +
                        listOfNotNull(k.queue.singleOrNull()?.let { (id, f) -> lists(id, f) }) + RowAct("Rename", Icons.Default.Edit) { vm.sfx(Sfx.CLICK); naming = Triple(name, when (k.song) { is LsdjSave.SongFile -> LsdjSave.NAME; is GbsSong -> GbsSong.TEXT; is TbmSong -> TbmSong.TEXT; else -> null }) { n -> vm.renameKept(k, n) } } + RowAct("Remove", Icons.Default.Delete) { vm.sfx(Sfx.CLICK); forgetting = k }, { save(k.first.second, kept = true) }, moves = movesOver(vm))
                }
                if (vm.songLists.isNotEmpty()) item(key = "listsLabel") { GroupLabel("Playlists", movesOver(vm)) }
                items(vm.songLists, key = { "list${it.name}" }) { l -> val n = vm.songsOf(l).size; val on = vm.playingSong != null && vm.playingList == l.name
                    SongRow(vm, l.label, if (n == 1) tr("1 song") else tr("$n songs"), on, { if (on) vm.stopSong() else vm.playList(l) },
                        listOf(RowAct("All songs", Icons.Default.MusicNote) { vm.sfx(Sfx.OPEN); listOpen = l.name }) + if (l.favorites) emptyList() else listOf(
                            RowAct("Rename", Icons.Default.Edit) { vm.sfx(Sfx.CLICK); naming = Triple(l.name, null) { to -> if (vm.songLists.none { it.name == to }) { if (vm.playingList == l.name) vm.playingList = to; vm.changeList(l) { it.copy(name = to) } } else vm.message = "There's one called $to already." } },
                            RowAct("Remove", Icons.Default.Delete) { vm.changeList(l) { null } }), moves = movesOver(vm)) }
                item(key = "keptLabel") { GroupLabel("My songs", movesOver(vm)) }
                // The songs that come with Mario Paint are out of the user's own game file.
                val l = vm.paintSound?.songs.orEmpty()
                fun kind(what: String, icon: ImageVector) = item(key = "make$what") { Row(movesOver(vm).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) { GbIcon(icon); Text(what, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f)) } }
                if (vm.keptSongs.isEmpty()) item(key = "noneKept") { Text("None yet.", style = MaterialTheme.typography.bodyMedium, modifier = movesOver(vm)) }
                // The icons they have on an SD card's page too.
                if (lsdjs.isNotEmpty()) kind(LsdjSave.PROGRAM, Icons.Default.VideogameAsset); kept("lsdj", lsdjs)
                if (paints.isNotEmpty()) kind(MarioPaint.NAME, Icons.Default.Brush); kept("paint", paints)
                if (others.isNotEmpty()) { kind("Other songs", Icons.Default.MusicNote); kept("others", others) }
                // Not the user's: the game's own, under a heading of their own.
                if (l.isNotEmpty()) item(key = "paintGameLabel") { GroupLabel("Came with Mario Paint", movesOver(vm)) }
                items(l, key = { "paint${it.name}" }) { f -> SongRow(vm, f.name, f.about(), vm.playingSong == "paint:${f.name}", { vm.playSong("paint:${f.name}", f, l.map { "paint:${it.name}" to it }) }, painted(f) + remix(f) + lists("paint:${f.name}", f), { save(f) }, moves = movesOver(vm)) }
            }
        }
    }
    // A recording ends once nothing has played for a moment (not between songs).
    androidx.compose.runtime.LaunchedEffect(vm.soundGoing, vm.recording) {
        if (!vm.soundGoing && vm.recording) { kotlinx.coroutines.delay(1500); if (!vm.soundGoing && vm.recording) vm.toggleRecord() }
    }
    fun shareAudio(u: List<android.net.Uri>) = shareUris(context, ArrayList(u), context.contentResolver.getType(u[0]) ?: "audio/*")
    out?.let { (f, kept) -> SaveSong(vm, f, kept, onAudio = { audioOf = f }, onShare = { share(f) }, onPaint = { saving = it; paintSave() }) { out = null } }
    if (keys) KeysWindow(vm) { keys = false }
    when (choosing) { null -> {}
        Choosing.MAKE -> MakeMusic(vm, { keys = true }) { choosing = null }
        Choosing.ADD -> AddFrom(vm, { more.launch(arrayOf("*/*")) }, { card.launch(vm.cardTree) }, { open.launch(arrayOf("*/*")) }) { choosing = null } }
    if (vm.mixAt != null || vm.mixing != null) { val given = vm.paintSound?.songs.orEmpty()
        // A song that's in the save and kept as well is there once.
        val all = remember(s, vm.keptSongs, given) { val seen = HashSet<String>()
            listOf("Saved songs" to s?.songs.orEmpty().map { s!!.file(it.slot).let { f -> f to listOf(f) } }, "My songs" to vm.keptSongs.map { k -> k.song to k.queue.map { it.second } } + given.map { it to listOf(it) })
                .map { (g, l) -> g to l.filter { seen.add(it.first.program + it.first.key) } }.filter { it.second.isNotEmpty() } }
        MixWindow(vm, all, { more.launch(arrayOf("*/*")) }) { save(it, kept = true) } }
    // A finished recording: share, save or throw away.
    vm.take?.let { t -> val secs = t.seconds.toInt()
        AudioDialog(vm, "Recording %d:%02d".format(secs / 60, secs % 60), parts = t.parts.isNotEmpty(), drop = "Delete", top = { TakeBar(vm, t) },
            make = { wav, _, apart, _, share -> vm.keepTake(wav, apart, if (share) ::shareAudio else null) }, onDrop = { vm.dropTake() }) }
    // A song as an audio file.
    audioOf?.let { f -> AudioDialog(vm, "${f.name.ifBlank { "Song" }} as audio", scores = f.scores, drop = "Cancel",
        make = { wav, minutes, apart, score, share -> if (share) vm.songAudio(f, wav, minutes * 60, apart, score) { u -> shareAudio(u); audioOf = null } else { vm.songAudio(f, wav, minutes * 60, apart, score); audioOf = null } },
        onDrop = { audioOf = null }) }
    naming?.let { (old, most, rename) -> NameDialog(old, most, onDone = { naming = null; rename(it) }) { vm.sfx(Sfx.CLOSE); naming = null } }
    listing?.let { k -> AppDialog(onDismissRequest = { vm.sfx(Sfx.CLOSE); listing = null }, title = { Text(k.song.title, own = true) },
        text = { val at = k.queue.indexOf(k.first); LazyColumn(Modifier.heightIn(max = 420.dp), androidx.compose.foundation.lazy.rememberLazyListState(at)) { items(k.queue.size, key = { it }) { i -> val (id, f) = k.queue[i]
            SongRow(vm, f.calledIn(i), null, vm.playingSong == id, { vm.playSong(id, f, k.queue) }, listOf(remix(f), lists(id, f)), { save(f, kept = true) }) } } },
        confirmButton = { AppTextButton(shape = btnShape(), onClick = { vm.sfx(Sfx.CLOSE); listing = null }) { Text("Close") } }) }
    listOpen?.let { ListWindow(vm, it, { f -> save(f, kept = true) }) { listOpen = null } }
    listed?.let { (k, f) -> ListsOfSong(vm, k, f) { listed = null } }
    forgetting?.let { k ->
        AppDialog(onDismissRequest = { forgetting = null },
            title = { Text("Remove ${k.song.title.ifBlank { "this song" }}?") },
            text = { Text("From Handheld Studio.") },
            confirmButton = { AppButton(shape = btnShape(), colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                onClick = { forgetting = null; vm.forgetKept(k) }) { Text("Remove") } },
            dismissButton = { AppTextButton(shape = btnShape(), onClick = { vm.sfx(Sfx.CLOSE); forgetting = null }) { Text("Cancel") } })
    }
    LsdjDialog(vm)
    SongEditor(vm)
    KitsWindow(vm)
    deleting?.let { song ->
        AppDialog(onDismissRequest = { deleting = null },
            title = { Text("Delete ${song.name}?") },
            text = { Text(if (vm.songsUri != null) "From the backup." else "From the cartridge.") },
            confirmButton = { AppButton(shape = btnShape(), colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                onClick = { deleting = null; vm.deleteSong(song.slot) }) { Text("Delete") } },
            dismissButton = { AppTextButton(shape = btnShape(), onClick = { vm.sfx(Sfx.CLOSE); deleting = null }) { Text("Cancel") } })
    }
}

/**
 * Sound as a file, one dialog for a song and a recording: its length (a song's: once round or a few minutes), M4A or
 * WAV (a song also written down: [Score]), then Share or Save ([make] with the length in minutes, 0 = once); [drop] ends it ([onDrop]), or cancels while making.
 */
@Composable
private fun AudioDialog(vm: CamViewModel, title: String, /** For a song: what it can be written down as; null for a recording. */ scores: List<Score>? = null, /** Each channel can be had by itself. */ parts: Boolean = scores != null, drop: String, /** Over the choices. */ top: @Composable () -> Unit = {}, make: (wav: Boolean, minutes: Int, apart: Boolean, score: Score?, share: Boolean) -> Unit, onDrop: () -> Unit) {
    var minutes by remember { mutableStateOf(0) }
    var wav by remember { mutableStateOf(false) }
    var apart by remember { mutableStateOf(parts && scores == null) }
    var score by remember { mutableStateOf<Score?>(null) }
    val making = vm.audioProgress
    AppDialog(onDismissRequest = { if (making == null && scores != null) { vm.sfx(Sfx.CLOSE); onDrop() } },
        title = { Text(title) },
        text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (making != null) { Text("Making it…", style = MaterialTheme.typography.bodyMedium); PxProgress(making) }
            else {
                top()
                if (scores != null) {
                    Text("Length", style = MaterialTheme.typography.titleSmall)
                    ChipRow { listOf(0, 1, 3, 5, 10).forEach { m -> PxChip(minutes == m, { vm.sfx(Sfx.CLICK); minutes = m }, { Text(if (m == 0) "Once" else "$m min") }) } }
                    Text("Format", style = MaterialTheme.typography.titleSmall)
                }
                ChipRow { PxChip(!wav && score == null, { vm.sfx(Sfx.CLICK); wav = false; score = null }, { Text("M4A") }); PxChip(wav && score == null, { vm.sfx(Sfx.CLICK); wav = true; score = null }, { Text("WAV") })
                    scores?.forEach { s -> PxChip(score == s, { vm.sfx(Sfx.CLICK); score = s }, { Text(s.label) }) } }
                score?.let { Text(it.about, style = MaterialTheme.typography.bodySmall) }
                if (scores != null && score == null && !vm.songSound.plain) Text("With the sound picked in the player.", style = MaterialTheme.typography.bodySmall)
                if (parts && score == null) {
                    Text("Sound", style = MaterialTheme.typography.titleSmall)
                    ChipRow { PxChip(!apart, { vm.sfx(Sfx.CLICK); apart = false }, { Text("Whole song") }); PxChip(apart, { vm.sfx(Sfx.CLICK); apart = true }, { Text("Each channel") }) }
                }
            }
        } },
        confirmButton = { if (making == null) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { make(wav, minutes, apart, score, true) }) { Text("Share") }
            SaveToButton(onClick = { make(wav, minutes, apart, score, false) }) { Text("Save") }
        } },
        dismissButton = { AppTextButton(shape = btnShape(), onClick = { vm.sfx(Sfx.CLOSE); if (making != null) vm.cancelSongAudio() else onDrop() }) { Text(if (making != null) "Cancel" else drop) } })
}

/** Hears a recording before it's kept: play, pause and anywhere in it. */
@Composable
private fun TakeBar(vm: CamViewModel, t: SongAudio.Take) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        AppIconButton(if (vm.takePlaying) "Pause" else "Play", onClick = { vm.playTake() }) { GbIcon(if (vm.takePlaying) Icons.Default.Pause else Icons.Default.PlayArrow) }
        AppSlider("Position", vm.takeAt.toFloat(), { vm.seekTake(it.toDouble()) }, Modifier.weight(1f).padding(horizontal = 8.dp), valueRange = 0f..t.seconds.toFloat())
        val s = vm.takeAt.toInt(); Text("%d:%02d".format(s / 60, s % 60), style = MaterialTheme.typography.bodyMedium)
    }
}

/** What's playing: name, where it's from and time; the buttons; and under them how the list goes and how it sounds. */
@Composable
private fun NowPlaying(vm: CamViewModel) {
    var sound by remember { mutableStateOf(false) }
    // The Player's dock has its picked page's name standing out above it.
    AppCard(Modifier.fillMaxWidth().gridCover().padding(12.dp, 8.dp, 12.dp, if (LocalPlayerLook.current) 24.dp else 8.dp)
        .windowInsetsPadding(androidx.compose.foundation.layout.WindowInsets.Companion.navigationBars)
        // A console's own box is only an outline: the list went on behind the words.
        .then(if (LocalSuper.current != null) Modifier.background(MaterialTheme.colorScheme.background) else Modifier)) {
        Column(Modifier.padding(12.dp, 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(vm.playingName, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                if (vm.recording) { val r = vm.recordedSecs.toInt()
                    Text("REC %d:%02d  ".format(r / 60, r % 60), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
                val t = vm.playedSecs.toInt()
                Text("%d:%02d".format(t / 60, t % 60), style = MaterialTheme.typography.bodyMedium)
            }
            vm.playingTune?.album?.takeIf { it != vm.playingName }?.let { Text(it, own = true, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                @Composable fun act(label: String, icon: ImageVector, enabled: Boolean = true, quiet: Boolean = false, onClick: () -> Unit) =
                    AppIconButton(label, onClick = onClick, enabled = enabled, quiet = quiet) { GbIcon(icon, gap = false) }
                act("Previous", Icons.Default.SkipPrevious, quiet = true) { vm.skipSong(-1) }
                act(if (vm.songPaused) "Play" else "Pause", if (vm.songPaused) Icons.Default.PlayArrow else Icons.Default.Pause, quiet = true) { vm.pauseSong() }
                act("Next", Icons.Default.SkipNext, vm.canSkip, quiet = true) { vm.skipSong(1) }
                act("Stop", Icons.Default.Stop) { vm.sfx(Sfx.CLOSE); if (vm.recording) vm.toggleRecord(); vm.endSongs() }
                vm.playingTune?.takeIf { vm.playingSong !in listOf(EDITING, KEYS) && !SongMix.own(vm.playingSong) }?.let { f -> val key = vm.playingSong; val kept = remember(vm.keptSongs, key, f) { vm.keptAs(key, f) }
                    val star = kept != null && vm.songLists.any { it.favorites && kept in it.songs }
                    act(if (star) "Unfavorite" else "Favorite", if (star) Icons.Default.Star else Icons.Default.StarBorder, quiet = true) { vm.putInList("", key, f, !star) } }
                act(if (vm.recording) "Stop recording" else "Record", if (vm.recording) Icons.Default.StopCircle else Icons.Default.FiberManualRecord) { vm.toggleRecord() }
                if (vm.canEditPlaying) { Spacer(Modifier.weight(1f)); act(if (vm.playingTune is PaintSong) "Edit" else "Open in LSDj", if (vm.playingTune is PaintSong) Icons.Default.Edit else Icons.Default.VideogameAsset) { vm.editPlaying() } }
            }
            if (vm.scopeOn) (vm.playingTune is PaintSong).let { p -> if (p) ScopeRow(vm.songScope, 3, vm.songPaused, vm.songMute, names = PAINT_CHANNELS) { vm.heardFrames() } else ScopeRow(vm.songScope, 4, vm.songPaused, vm.songMute) { vm.heardFrames() } }
            ChipRow {
                PxChip(vm.songShuffle, { vm.turnShuffle() }, { Text("Shuffle") }, icon = Icons.Default.Shuffle)
                PxChip(vm.songRepeat != Repeat.OFF, { vm.turnRepeat() }, { Text(if (vm.songRepeat == Repeat.ONE) "Repeat song" else "Repeat") }, icon = if (vm.songRepeat == Repeat.ONE) Icons.Default.RepeatOne else Icons.Default.Repeat)
                PickChip(vm, "Loops: ${vm.songLoops}", false, Icons.Default.Loop, listOf(1, 2, 3, 5).map { n -> "Loops: $n" to { vm.pickLoops(n) } })
                if (vm.playingList == null) PxChip(vm.songAlbum, { vm.turnAlbum() }, { Text("Album only") }, icon = Icons.Default.Album)
                PxChip(!vm.songSound.plain, { vm.sfx(Sfx.OPEN); sound = true }, { Text("Sound") }, icon = Icons.Default.Tune)
                PxChip(vm.scopeOn, { vm.turnScope() }, { Text("Scope") }, icon = Icons.Default.GraphicEq)
                PickChip(vm, if (vm.sleepSong) "After this song" else if (vm.sleepLeft > 0) "${vm.sleepLeft} min" else "Sleep timer", vm.sleepSong || vm.sleepLeft > 0, Icons.Default.Bedtime,
                    listOf("Off" to { vm.sleepAfter() }, "After this song" to { vm.sleepAfter(song = true) }) + listOf(15, 30, 45, 60).map { m -> "$m min" to { vm.sleepAfter(m) } })
                if (vm.playingTune?.hums != false) PxChip(vm.songHum, { vm.sfx(Sfx.CLICK); vm.toggleSongHum() }, { Text("Hum") }, icon = Icons.Default.MusicNote)
            }
        }
    }
    if (sound) SoundWindow(vm) { sound = false }
}

/** A chip that opens what there is to pick. */
@Composable
private fun PickChip(vm: CamViewModel, label: String, on: Boolean, icon: ImageVector, picks: List<Pair<String, () -> Unit>>) = Box { var open by remember { mutableStateOf(false) }
    PxChip(on, { vm.sfx(Sfx.CLICK); open = true }, { Text(label) }, icon = icon)
    AppMenu(open, { open = false }) { picks.forEach { (l, pick) -> androidx.compose.material3.DropdownMenuItem(text = { Text(l) }, onClick = { open = false; pick() }) } } }

/** How much of a long list shows at first. */
private const val FEW = 6

internal class RowAct(val label: String, val icon: ImageVector, val onClick: () -> Unit)

/** Where a song goes: everywhere it can, in one window. [kept]: it's in Handheld Studio already. */
@Composable
private fun SaveSong(vm: CamViewModel, f: Tune, kept: Boolean, onAudio: () -> Unit, onShare: () -> Unit, onPaint: (PaintSong) -> Unit, onClose: () -> Unit) {
    val idle = vm.busy == null; val lsdj = f as? LsdjSave.SongFile; val s = vm.lsdj; val u = vm.songsUri
    @Composable fun to(what: String, icon: ImageVector, about: String? = null, go: () -> Unit) = SaveToButton({ onClose(); go() }, Modifier.fillMaxWidth(), idle) { ChoiceText(icon, what, about) }
    AppDialog(onDismissRequest = { vm.sfx(Sfx.CLOSE); onClose() }, title = { Text("Save ${f.title.ifBlank { "the song" }} to") },
        text = { Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!kept) to("My songs", Icons.Default.LibraryAdd, "Here in Handheld Studio") { vm.keepSongs(listOf(f)) }
            to("Audio file…", Icons.Default.MusicNote, "To hear anywhere, or its notes as MIDI") { vm.sfx(Sfx.CLICK); onAudio() }
            to("Phone", Icons.Default.Download, "The song itself, in Downloads") { vm.saveSong(f) }
            if (lsdj != null) {
                // The save that's open; the cartridge's own is under Cart.
                if (s != null && u != null) to(if (vm.cardSaves.any { it.uri == u }) "The open save" else "The open backup", Icons.Default.FolderOpen) { vm.addSongFiles(listOf(lsdj)) }
                to("New LSDj save", Icons.Default.SaveAlt, "A .sav with only this song, for a cart or emulator") { vm.newSave(lsdj) }
                if (vm.readerPresent) to("Cart", Icons.Default.VideogameAsset, "LSDj in the reader") { vm.songToCart(lsdj) }
                if (vm.cardTree != null) to("SD card…", Icons.Default.SdCard, "Into a save that's on it") { vm.lookOnCard(false, lsdj) }
            }
            if (f is PaintSong) to("Mario Paint save…", Icons.Default.SaveAlt) { onPaint(f) }
            AppOutlinedButton(shape = btnShape(), border = outlineBorder(), modifier = Modifier.fillMaxWidth(), onClick = { onClose(); onShare() }) { GbIcon(Icons.Default.Share); Text("Share") }
        } },
        confirmButton = { AppTextButton(shape = btnShape(), onClick = { vm.sfx(Sfx.CLOSE); onClose() }) { Text("Cancel") } })
}

/** A song: Save to and Play in reach (and Put back for one that was deleted), the rest under ⋮. */
@Composable
internal fun SongRow(vm: CamViewModel, name: String, sub: String?, playing: Boolean, onPlay: () -> Unit, more: List<RowAct>, onSave: (() -> Unit)? = null, add: RowAct? = null, moves: Modifier = Modifier, /** To pick from: whether it's ticked, and what a tap does. */ tick: Pair<Boolean, () -> Unit>? = null, /** What's wrong with it. */ warn: String? = null) {
    var open by remember { mutableStateOf(false) }
    Column(moves) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            // Tapped: what it can do, the same as ⋮.
            // The 3DS has no checkboxes, and its On and Off leave no room for the name: a button that's lit.
            tick?.let { (on, turn) -> Box(Modifier.semantics { contentDescription = name }.padding(end = if (LocalCtrLook.current) 8.dp else 0.dp)) { if (!LocalCtrLook.current) PxCheckbox(on, { turn() })
                else { val m = Modifier.size(40.dp).semantics { selected = on }; val none = PaddingValues(0.dp); if (on) AppButton(turn, m, contentPadding = none) { SmallIcon(Icons.Default.Check) } else AppOutlinedButton(turn, m, border = outlineBorder(), contentPadding = none) { SmallIcon(Icons.Default.Add) } } } }
            Column(Modifier.weight(1f).clickable(onClickLabel = tr("Actions")) { if (tick != null) tick.second() else if (more.isEmpty()) onSave?.invoke() else { vm.sfx(Sfx.CLICK); open = true } }.padding(vertical = 4.dp)) {
                Text(name, own = name != "(no name)", style = MaterialTheme.typography.titleMedium, maxLines = 1, softWrap = false, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                sub?.split('\n')?.forEach { Text(it, style = MaterialTheme.typography.bodySmall, maxLines = 1, softWrap = false, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) }
            }
            @Composable fun act(label: String, icon: ImageVector, quiet: Boolean = false, onClick: () -> Unit) =
                AppIconButton("${tr(label)} $name", onClick = onClick, modifier = Modifier.size(40.dp), quiet = quiet) { SmallIcon(icon) }
            // Put back first, so the others line up down the page.
            add?.let { act(it.label, it.icon, onClick = it.onClick) }
            onSave?.let { act("Save to", Icons.Default.SaveAlt, onClick = it) }
            act(if (playing) "Stop" else "Play", if (playing) Icons.Default.Stop else Icons.Default.PlayArrow, quiet = !playing, onClick = onPlay)
            if (tick != null) Unit else if (more.isEmpty()) androidx.compose.foundation.layout.Spacer(Modifier.size(40.dp)) else Box {
                act("More", Icons.Default.MoreVert) { vm.sfx(Sfx.CLICK); open = true }
                AppMenu(open, { open = false }) {
                    more.forEach { a ->
                        androidx.compose.material3.DropdownMenuItem(text = { Text(a.label) }, leadingIcon = { SmallIcon(a.icon) },
                            onClick = { open = false; a.onClick() }, modifier = Modifier.semantics { contentDescription = "${tr(a.label)} $name" })
                    }
                }
            }
        }
        warn?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(bottom = 4.dp)) }
        HorizontalDivider()
    }
}
