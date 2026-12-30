package dev.oddgadgets.handheldstudio

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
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
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(vm::openSaveFile) }
    val card = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { it?.let(vm::useCard) }
    // The card may have been put in or taken out since.
    androidx.compose.runtime.LaunchedEffect(Unit) { vm.scanCard() }
    // Songs play only while the page is open.
    androidx.compose.runtime.DisposableEffect(Unit) { vm.lsdjTouched(); onDispose { vm.stopSong(); vm.lsdjTouched() } }
    var deleting by remember { mutableStateOf<LsdjSave.Song?>(null) }
    // A song being renamed, how long its name can be in LSDj (null: any), and what to do with the new one.
    var naming by remember { mutableStateOf<Triple<String, Int?, (String) -> Unit>?>(null) }
    var audioOf by remember { mutableStateOf<Tune?>(null) }
    var forgetting by remember { mutableStateOf<CamViewModel.KeptSong?>(null) }
    // The songs of a kept file that has more than one, and which long lists are shown whole.
    var listing by remember { mutableStateOf<CamViewModel.KeptSong?>(null) }
    var whole by remember { mutableStateOf(emptySet<String>()) }
    fun <T> LazyListScope.fold(id: String, all: List<T>, key: (T) -> Any, row: @Composable androidx.compose.foundation.lazy.LazyItemScope.(T) -> Unit) { val few = all.size > FEW + 2 && id !in whole
        items(if (few) all.take(FEW) else all, key = key, itemContent = row)
        if (few) item(key = "more$id") { AppTextButton(shape = btnShape(), modifier = movesOver(vm), onClick = { vm.sfx(Sfx.OPEN); whole = whole + id }) { Text("Show all ${all.size}") } } }
    androidx.compose.runtime.LaunchedEffect(Unit) { vm.loadKept() }
    val s = vm.lsdj
    val idle = vm.busy == null
    // A Mario Paint song on its way into a save that's being picked.
    var saving by remember { mutableStateOf<PaintSong?>(null) }
    val paintSave = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u -> val f = saving; saving = null; if (u != null && f != null) vm.songToSave(f, u) }
    fun painted(f: PaintSong, file: java.io.File? = null) = listOf(RowAct(if (file != null) "Edit" else "Edit a copy", Icons.Default.Edit) { vm.editSong(f, file) }, RowAct("Audio", Icons.Default.MusicNote) { vm.sfx(Sfx.CLICK); audioOf = f },
        RowAct("Into a save…", Icons.Default.SaveAlt) { vm.sfx(Sfx.CLICK); saving = f; paintSave.launch(arrayOf("*/*")) })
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
    fun audio(get: ((Tune) -> Unit) -> Unit) = RowAct("Audio", Icons.Default.MusicNote) { get { vm.sfx(Sfx.CLICK); audioOf = it } }
    // What every song can do from its ⋮ menu; [get] hands over the song when it's there.
    fun common(get: ((Tune) -> Unit) -> Unit, keep: Boolean = true, edit: Boolean = false) = listOfNotNull(
        if (edit) RowAct("Open in LSDj", Icons.Default.VideogameAsset) { get { f -> (f as? LsdjSave.SongFile)?.let { vm.openLsdj(it) } } } else null,
        audio { then -> get(then) },
        RowAct("Save", Icons.Default.Download) { get { vm.saveSong(it) } },
        RowAct("Share", Icons.Default.Share) { get { share(it) } },
        if (keep) RowAct("Keep in Handheld Studio", Icons.Default.LibraryAdd) { get { vm.keepSongs(listOf(it)) } } else null)
    Scaffold(topBar = {
        TopAppBar(title = { BarTitle(vm, Page.SONGS.label) }, navigationIcon = { if (!vm.menuRight) NavButton(vm, onMenu) },
            actions = { if (vm.menuRight) NavButton(vm, onMenu) }, modifier = Modifier.gridCover().barEdge(), colors = gbBarColors(vm.gbTheme))
    }, bottomBar = { if (vm.playingSong != null) NowPlaying(vm) }) { pad ->
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, pad.calculateTopPadding() + 8.dp, 16.dp, pad.calculateBottomPadding() + 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item(key = "top") {
                AppCard(Modifier.fillMaxWidth()) { Column(Modifier.padding(16.dp, 12.dp)) {
                    Text(when { s == null -> "Put LSDj or Carillon in the reader"; vm.songsUri != null && vm.cardSaves.any { it.uri == vm.songsUri } -> "From the SD card"; vm.songsRepaired -> "A repaired copy"; vm.songsUri != null -> "From a backup"; else -> "From the cartridge" },
                        style = MaterialTheme.typography.titleSmall)
                    if (s != null) {
                        Text("${s.freeBlocks} of ${LsdjSave.BLOCKS} blocks free", style = MaterialTheme.typography.bodySmall)
                        Column(Modifier.padding(vertical = 4.dp)) { PxProgress(1f - s.freeBlocks / LsdjSave.BLOCKS.toFloat()) }
                    }
                    vm.busy?.let { b ->
                        Text(b, style = MaterialTheme.typography.bodySmall)
                        Column(Modifier.padding(vertical = 4.dp)) { PxProgress(vm.progress) }
                    }
                    ChipRow(Modifier.padding(top = 4.dp)) {
                        AppButton(shape = btnShape(), enabled = vm.readerPresent && idle, onClick = { vm.readSongs() }) { GbIcon(Icons.Default.SdCard); Text(if (s == null) "Read cartridge" else "Read again") }
                        AppOutlinedButton(shape = btnShape(), border = outlineBorder(), enabled = idle, onClick = { vm.sfx(Sfx.CLICK); add.launch(arrayOf("*/*")) }) { GbIcon(Icons.Default.Add); Text("Add songs…") }
                        if (s != null && s.songs.isNotEmpty()) AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { vm.saveAllSongs() }) { GbIcon(Icons.Default.Download); Text("Save all") }
                        if (s != null && s.songs.isNotEmpty()) AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { vm.keepSongs(s.songs.map { s.file(it.slot) }) }) { GbIcon(Icons.Default.LibraryAdd); Text("Keep all") }
                        if (s != null) AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { vm.backUpSongs() }) { GbIcon(Icons.Default.SaveAlt); Text("Back up") }
                        if (s != null) AppOutlinedButton(shape = btnShape(), border = outlineBorder(), enabled = idle, onClick = { vm.openLsdj() }) { GbIcon(Icons.Default.VideogameAsset); Text("LSDj") }
                        AppOutlinedButton(shape = btnShape(), border = outlineBorder(), enabled = idle, onClick = { vm.openKits() }) { GbIcon(Icons.Default.GraphicEq); Text("Kits") }
                        AppOutlinedButton(shape = btnShape(), border = outlineBorder(), enabled = idle, onClick = { vm.sfx(Sfx.CLICK); open.launch(arrayOf("*/*")) }) { GbIcon(Icons.Default.FolderOpen); Text("Open a backup…") }
                        AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { vm.sfx(Sfx.CLICK); card.launch(vm.cardTree) }) { GbIcon(Icons.Default.SdCard); Text(if (vm.cardTree == null) "SD card…" else "Other SD card…") }
                    }
                } }
            }
            if (vm.cardSaves.isNotEmpty()) {
                item(key = "cardLabel") { GroupLabel("On the SD card") }
                fold("card", vm.cardSaves, key = { "card${it.uri}" }) { f ->
                    if (f.kind == CamViewModel.CardKind.SAVE) Column {
                        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(f.path, style = MaterialTheme.typography.titleMedium, maxLines = 2, modifier = Modifier.weight(1f))
                            if (vm.songsUri != f.uri) AppTonalButton(shape = btnShape(), enabled = idle, onClick = { vm.openCardSave(f.uri) }) { Text("Open") }
                        }
                        HorizontalDivider()
                    } else SongRow(vm, f.path, about(f.program, more = if (f.kind == CamViewModel.CardKind.WORKING) tr("One song (working)") else null),
                        vm.playingSong == "card:${f.uri}", { scope.launch { vm.cardSong(f)?.let { vm.playSong("card:${f.uri}", it, listOf("card:${f.uri}" to it)) } } },
                        common({ scope.launch { vm.cardSong(f)?.let(it) } }, edit = f.program == LsdjSave.PROGRAM),
                        add = if (s != null && idle && f.program == LsdjSave.PROGRAM) RowAct("Add to songs", Icons.Default.Add) { vm.addCardSong(f) } else null)
                }
            }
            if (s != null) {
                item(key = "workingLabel") { GroupLabel("Working on") }
                item(key = "working") { SongRow(vm, s.workingName?.ifBlank { null } ?: tr("Not saved yet"), about(LsdjSave.PROGRAM), vm.playingSong == "working", { vm.playSong("working", s.working(), queue()) },
                    listOf(RowAct("Open in LSDj", Icons.Default.VideogameAsset) { vm.openLsdj() }) + common({ it(s.working()) })) }
                item(key = "savedLabel") { GroupLabel("Saved songs") }
                if (s.songs.isEmpty()) item(key = "none") { Text("None yet.", style = MaterialTheme.typography.bodyMedium) }
                items(s.songs, key = { "song${it.blocks.firstOrNull() ?: "s${it.slot}"}" }) { song ->
                    SongRow(vm, "%02d  %s".format(song.slot + 1, song.name.ifEmpty { "(no name)" }), about(LsdjSave.PROGRAM, more = "v.%02X · %d bl.".format(song.version, song.blocks.size)),
                        vm.playingSong == "slot:${song.slot}", { vm.playSong("slot:${song.slot}", s.file(song.slot), queue()) },
                        common({ it(s.file(song.slot)) }, edit = true) + listOfNotNull(
                            if (idle) RowAct("Rename", Icons.Default.Edit) { vm.sfx(Sfx.CLICK); naming = Triple(song.name, LsdjSave.NAME) { n -> vm.renameSong(song.slot, n) } } else null,
                            if (idle && song !== s.songs.first()) RowAct("Move up", Icons.Default.KeyboardArrowUp) { vm.moveSong(song.slot, -1) } else null,
                            if (idle && song !== s.songs.last()) RowAct("Move down", Icons.Default.KeyboardArrowDown) { vm.moveSong(song.slot, 1) } else null,
                            if (idle) RowAct("Delete", Icons.Default.Delete) { vm.sfx(Sfx.CLICK); deleting = song } else null), moves = movesOver(vm))
                }
            }
            if (s != null && found.isNotEmpty()) {
                item(key = "foundLabel") { GroupLabel(if (found.all { it.whole }) "Deleted, still there" else if (found.none { it.whole }) "Damaged" else "Deleted or damaged", movesOver(vm)) }
                items(found, key = { "found${it.blocks.first()}" }) { f -> val id = "found:${f.blocks.first()}"
                    SongRow(vm, f.song.name.ifBlank { "(no name)" }, f.song.about(tr(if (f.whole) "Deleted" else "Damaged, ${(f.read * 100).toInt()}% read")), vm.playingSong == id,
                        { vm.playSong(id, f.song, found.map { "found:${it.blocks.first()}" to it.song }) },
                        common({ it(f.song) }, edit = true) + listOfNotNull(f.slot?.takeIf { idle }?.let { n -> RowAct("Delete", Icons.Default.Delete) { vm.sfx(Sfx.CLICK); deleting = LsdjSave.Song(n, f.song.name, f.song.version, f.blocks) } }),
                        add = if (idle) RowAct("Put back", Icons.Default.Add) { vm.putBackSong(f) } else null, moves = movesOver(vm))
                }
            }
            // Everything kept, each song under what made it, where New song is too (in one list of their own it looked as if nothing was saved).
            run { val (lsdjs, rest) = vm.keptSongs.partition { it.song is LsdjSave.SongFile }; val (paints, others) = rest.partition { it.song is PaintSong }; val queue = (lsdjs + paints + others).flatMap { it.queue }
                fun kept(of: String, l: List<CamViewModel.KeptSong>) = fold("kept$of", l, key = { "kept${it.file.name}" }) { k -> val lsdj = k.song as? LsdjSave.SongFile; val name = k.song.title
                    SongRow(vm, name.ifBlank { "(no name)" }, k.song.about(k.file.nameWithoutExtension.takeIf { lsdj != null && it != name.trim() }), k.playing(vm.playingSong),
                        { if (k.playing(vm.playingSong)) vm.stopSong() else k.first.let { (id, f) -> vm.playSong(id, f, queue) } },
                        listOfNotNull(if (k.queue.size > 1) RowAct("All songs", Icons.Default.MusicNote) { vm.sfx(Sfx.OPEN); listing = k } else null) +
                        ((k.song as? PaintSong)?.let { painted(it, k.file) } ?: common({ it(k.first.second) }, keep = false, edit = lsdj != null)) +
                        RowAct("Rename", Icons.Default.Edit) { vm.sfx(Sfx.CLICK); naming = Triple(name, when (k.song) { is LsdjSave.SongFile -> LsdjSave.NAME; is GbsSong -> GbsSong.TEXT; is TbmSong -> TbmSong.TEXT; else -> null }) { n -> vm.renameKept(k, n) } } + RowAct("Remove", Icons.Default.Delete) { vm.sfx(Sfx.CLICK); forgetting = k },
                        add = if (lsdj != null && s != null && idle) RowAct("Put back", Icons.Default.Add) { vm.putBack(k) } else null, moves = movesOver(vm))
                }
                item(key = "keptLabel") { GroupLabel("Kept in Handheld Studio", movesOver(vm)) }
                // Making one works for everybody ([OwnSounds]); the songs that come with Mario Paint are out of the user's own game file.
                val l = vm.paintSound?.songs.orEmpty()
                fun kind(what: String, icon: ImageVector, new: (() -> Unit)? = null) = item(key = "make$what") { Row(movesOver(vm).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    GbIcon(icon); Text(what, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                    val says = tr("New song") + ", " + what
                    if (new != null) AppOutlinedButton(shape = btnShape(), border = outlineBorder(), enabled = idle, onClick = new, modifier = Modifier.semantics { contentDescription = says }) { GbIcon(Icons.Default.Add); Text("New song") } } }
                // The icons they have on an SD card's page too.
                kind(LsdjSave.PROGRAM, Icons.Default.VideogameAsset, { vm.openLsdj(new = true) }); kept("lsdj", lsdjs)
                kind(MarioPaint.NAME, Icons.Default.Brush, { vm.editSong() }); kept("paint", paints)
                items(l, key = { "paint${it.name}" }) { f -> SongRow(vm, f.name, f.about(), vm.playingSong == "paint:${f.name}", { vm.playSong("paint:${f.name}", f, l.map { "paint:${it.name}" to it }) }, painted(f), moves = movesOver(vm)) }
                if (others.isNotEmpty()) { kind("Other songs", Icons.Default.MusicNote); kept("others", others) }
            }
        }
    }
    // A recording ends once nothing has played for a moment (not between songs).
    androidx.compose.runtime.LaunchedEffect(vm.soundGoing, vm.recording) {
        if (!vm.soundGoing && vm.recording) { kotlinx.coroutines.delay(1500); if (!vm.soundGoing && vm.recording) vm.toggleRecord() }
    }
    fun shareAudio(u: List<android.net.Uri>) = shareUris(context, ArrayList(u), context.contentResolver.getType(u[0]) ?: "audio/*")
    // A finished recording: share, save or throw away.
    vm.take?.let { t -> val secs = t.seconds.toInt()
        AudioDialog(vm, "Recording %d:%02d".format(secs / 60, secs % 60), drop = "Delete", top = { TakeBar(vm, t) },
            make = { wav, _, _, _, share -> vm.keepTake(wav, if (share) ::shareAudio else null) }, onDrop = { vm.dropTake() }) }
    // A song as an audio file.
    audioOf?.let { f -> AudioDialog(vm, "${f.name.ifBlank { "Song" }} as audio", scores = f.scores, drop = "Cancel",
        make = { wav, minutes, apart, score, share -> if (share) vm.songAudio(f, wav, minutes * 60, apart, score) { u -> shareAudio(u); audioOf = null } else { vm.songAudio(f, wav, minutes * 60, apart, score); audioOf = null } },
        onDrop = { audioOf = null }) }
    naming?.let { (old, most, rename) -> NameDialog(old, most, { naming = null; rename(it) }) { vm.sfx(Sfx.CLOSE); naming = null } }
    listing?.let { k -> AppDialog(onDismissRequest = { vm.sfx(Sfx.CLOSE); listing = null }, title = { Text(k.song.title, own = true) },
        text = { val at = k.queue.indexOf(k.first); LazyColumn(Modifier.heightIn(max = 420.dp), androidx.compose.foundation.lazy.rememberLazyListState(at)) { items(k.queue.size, key = { it }) { i -> val (id, f) = k.queue[i]
            SongRow(vm, f.own ?: tr("Song ${i + 1}"), null, vm.playingSong == id, { vm.playSong(id, f, k.queue) }, listOf(audio { it(f) })) } } },
        confirmButton = { AppTextButton(shape = btnShape(), onClick = { vm.sfx(Sfx.CLOSE); listing = null }) { Text("Close") } }) }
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
private fun AudioDialog(vm: CamViewModel, title: String, /** For a song: what it can be written down as; null for a recording. */ scores: List<Score>? = null, drop: String, /** Over the choices. */ top: @Composable () -> Unit = {}, make: (wav: Boolean, minutes: Int, apart: Boolean, score: Score?, share: Boolean) -> Unit, onDrop: () -> Unit) {
    var minutes by remember { mutableStateOf(0) }
    var wav by remember { mutableStateOf(false) }
    var apart by remember { mutableStateOf(false) }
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
                if (scores != null && score == null) {
                    Text("Sound", style = MaterialTheme.typography.titleSmall)
                    ChipRow { PxChip(!apart, { vm.sfx(Sfx.CLICK); apart = false }, { Text("Whole song") }); PxChip(apart, { vm.sfx(Sfx.CLICK); apart = true }, { Text("Each channel") }) }
                }
            }
        } },
        confirmButton = { if (making == null) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { make(wav, minutes, apart, score, true) }) { Text("Share") }
            AppButton(shape = btnShape(), onClick = { make(wav, minutes, apart, score, false) }) { Text("Save") }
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

/** What's playing: name, time, previous / stop / next and the Game Boy hum. */
@Composable
private fun NowPlaying(vm: CamViewModel) {
    AppCard(Modifier.fillMaxWidth().gridCover().padding(horizontal = 12.dp, vertical = 8.dp)
        .windowInsetsPadding(androidx.compose.foundation.layout.WindowInsets.Companion.navigationBars)
        // A console's own box is only an outline: the list went on behind the words.
        .then(if (LocalSuper.current != null) Modifier.background(MaterialTheme.colorScheme.background) else Modifier)) {
        Column(Modifier.padding(12.dp, 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(vm.playingName, style = MaterialTheme.typography.titleMedium, maxLines = 1, modifier = Modifier.weight(1f))
                if (vm.recording) { val r = vm.recordedSecs.toInt()
                    Text("REC %d:%02d  ".format(r / 60, r % 60), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
                val t = vm.playedSecs.toInt()
                Text("%d:%02d".format(t / 60, t % 60), style = MaterialTheme.typography.bodyMedium)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                @Composable fun act(label: String, icon: ImageVector, enabled: Boolean = true, quiet: Boolean = false, onClick: () -> Unit) =
                    AppIconButton(label, onClick = onClick, enabled = enabled, quiet = quiet) { GbIcon(icon) }
                act("Previous", Icons.Default.SkipPrevious, quiet = true) { vm.skipSong(-1) }
                act("Stop", Icons.Default.Stop) { vm.sfx(Sfx.CLOSE); if (vm.recording) vm.toggleRecord(); vm.stopSong() }
                act("Next", Icons.Default.SkipNext, vm.canSkip, quiet = true) { vm.skipSong(1) }
                act(if (vm.recording) "Stop recording" else "Record", if (vm.recording) Icons.Default.StopCircle else Icons.Default.FiberManualRecord) { vm.toggleRecord() }
                if (vm.playingTune?.hums != false) { Spacer(Modifier.weight(1f)); PxChip(vm.songHum, { vm.sfx(Sfx.CLICK); vm.toggleSongHum() }, { Text("Hum") }, icon = Icons.Default.MusicNote) }
            }
        }
    }
}

/** How much of a long list shows at first. */
private const val FEW = 6

internal class RowAct(val label: String, val icon: ImageVector, val onClick: () -> Unit)

/** A song: Play and Add (or Put back) in reach, the rest under ⋮. */
@Composable
internal fun SongRow(vm: CamViewModel, name: String, sub: String?, playing: Boolean, onPlay: () -> Unit, more: List<RowAct>, add: RowAct? = null, moves: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    Column(moves) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            // Tapped: what it can do, the same as ⋮.
            Column(Modifier.weight(1f).clickable(onClickLabel = tr("Actions")) { vm.sfx(Sfx.CLICK); open = true }.padding(vertical = 4.dp)) {
                Text(name, own = name != "(no name)", style = MaterialTheme.typography.titleMedium, maxLines = 1, softWrap = false, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                if (sub != null) Text(sub, style = MaterialTheme.typography.bodySmall, maxLines = 1, softWrap = false, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            }
            @Composable fun act(label: String, icon: ImageVector, quiet: Boolean = false, onClick: () -> Unit) =
                AppIconButton("${tr(label)} $name", onClick = onClick, modifier = Modifier.size(40.dp), quiet = quiet) { SmallIcon(icon) }
            // Add first, so Play and ⋮ line up down the page.
            add?.let { act(it.label, it.icon, onClick = it.onClick) }
            act(if (playing) "Stop" else "Play", if (playing) Icons.Default.Stop else Icons.Default.PlayArrow, quiet = !playing, onClick = onPlay)
            Box {
                act("More", Icons.Default.MoreVert) { vm.sfx(Sfx.CLICK); open = true }
                AppMenu(open, { open = false }) {
                    more.forEach { a ->
                        androidx.compose.material3.DropdownMenuItem(text = { Text(a.label) }, leadingIcon = { SmallIcon(a.icon) },
                            onClick = { open = false; a.onClick() }, modifier = Modifier.semantics { contentDescription = "${tr(a.label)} $name" })
                    }
                }
            }
        }
        HorizontalDivider()
    }
}
