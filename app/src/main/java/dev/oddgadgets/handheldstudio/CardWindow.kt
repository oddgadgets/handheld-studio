package dev.oddgadgets.handheldstudio

import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.VideogameAsset
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

/** What the window shows: the card in the phone or in the [reader]'s cartridge, and the [song] that's looking for a place. */
internal class CardView(val reader: Boolean, val entries: List<CardGames.Entry>, val song: LsdjSave.SongFile? = null)
/** Where something opened came from, and what it was then ([sha]); [copy] is what's open. */
internal class CardHome(val reader: Boolean, val entry: CardGames.Entry, val sha: String, val copy: Uri? = null)

/** A file on the phone's card; [ahead]: with a Pocket's extra byte in front. */
private class PhoneFile(val uri: Uri, val ahead: Boolean)

/** The SD card picked on the phone. */
internal class PhoneCard(private val vm: CamViewModel, private val tree: Uri) : GameCard {
    private val r get() = vm.ctx.contentResolver
    override val quick get() = true
    override fun items(games: Boolean): List<GameCard.Item> { val out = ArrayList<GameCard.Item>()
        // A Pocket's save has a byte before it: here it's as long as on every other card.
        vm.cardFiles(tree, 8000) { f -> out += GameCard.Item(f.path.substringBeforeLast('/', ""), f.name, if (PocketCard.ahead(f.size)) f.size - 1 else f.size, PhoneFile(f.uri, PocketCard.ahead(f.size))) }; return out }
    private fun uri(i: GameCard.Item) = (i.at as PhoneFile).uri
    override fun again(i: GameCard.Item) = items(true).firstOrNull { it.path == i.path && it.size == i.size }
    override fun peek(i: GameCard.Item, at: Int, n: Int) = vm.pieces(uri(i)) { r -> r.read(at.toLong() + if ((i.at as PhoneFile).ahead) 1 else 0, n) } ?: throw IOException(CardGames.GONE)
    override fun read(i: GameCard.Item, progress: (Int, Int) -> Unit) = PocketCard.plain(r.openInputStream(uri(i))!!.use { it.readBytes() }).also { if (it.size.toLong() != i.size) throw IOException(CardGames.GONE); progress(it.size, it.size) }
    override fun overwrite(i: GameCard.Item, new: ByteArray, progress: (Int, Int) -> Unit) { if (new.size.toLong() != i.size) throw IOException("The save on the card is another size.")
        vm.writeSave(uri(i), new); if (!read(i).contentEquals(new)) throw IOException(NOT); progress(new.size, new.size) }
    override fun create(folder: GameCard.Folder, name: String, bytes: ByteArray, progress: (Int, Int) -> Unit) {
        val at = folder.beside?.let { DocumentsContract.getDocumentId(uri(it)).let { d -> if ('/' in d) d.substringBeforeLast('/') else d.substringBefore(':') + ":" } } ?: DocumentsContract.getTreeDocumentId(tree)
        val out = vm.putOnCard(tree, at, name, bytes) ?: throw IOException("Couldn't write it. Is there room on the SD card?")
        // The phone can name it otherwise when it doesn't know the ending; a cart needs exactly this one.
        val fine = runCatching { r.openInputStream(out)!!.use { it.readBytes() }.contentEquals(bytes) && DocumentsContract.getDocumentId(out).substringAfterLast('/').substringAfterLast(':') == name }.getOrDefault(false)
        if (!fine) { runCatching { DocumentsContract.deleteDocument(r, out) }; throw IOException(NOT) }
        progress(bytes.size, bytes.size) }
    override fun rename(i: GameCard.Item, name: String) { if (runCatching { DocumentsContract.renameDocument(r, uri(i), name) }.isFailure) throw IOException(NOT) }
    override fun delete(i: GameCard.Item) { if (!runCatching { DocumentsContract.deleteDocument(r, uri(i)) }.getOrDefault(false)) throw IOException("Couldn't delete it.") }
    private companion object { const val NOT = "The card didn't take it." }
}

/** [block] on the card in the cartridge ([reader]) or in the phone, as a long job; [then] when it went well. */
private fun CamViewModel.onCard(label: String, reader: Boolean, then: (() -> Unit)? = null, block: suspend (GameCard) -> Unit) {
    val bar = { d: Int, t: Int -> progress = d.toFloat() / t }; bar(0, 1)
    if (reader) { if (!readerPresent) { sfx(Sfx.WARNING); message = "Plug in the reader first."; return }
        runOp(label, onDone = { if (it) then?.invoke() }, onFile = false) { cart -> block(CartCard((cart as CameraCart).flashCard())) }; return }
    val tree = cardTree ?: run { sfx(Sfx.WARNING); message = "Pick the SD card first."; return }
    if (busy != null) return
    viewModelScope.launch {
        var ok = false
        job(label) { try { withContext(Dispatchers.IO) { block(PhoneCard(this@onCard, tree)) }; ok = true } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { sfx(Sfx.ERROR); message = why(e) } }
        if (ok) { scanCard(); then?.invoke() }
    }
}
private fun CamViewModel.bar() = { d: Int, t: Int -> progress = if (t > 0) d.toFloat() / t else 1f }
/** What was on the card, on the phone. */
private fun CamViewModel.keepOld(name: String, ending: String = "sav"): (ByteArray) -> Unit = { b -> Storage.saveDownload(ctx, b, GameSaves.fileName(name, Storage.stamp(), ending), "Saves") }
private fun where(reader: Boolean) = if (reader) "On the cart." else "On the SD card."

fun CamViewModel.turnLsdjTool(on: Boolean) { lsdjTool = on; prefs.edit().putBoolean("lsdjTool", on).apply(); sfx(Sfx.CLICK) }

/** Lists what's on the card in the [reader]'s cartridge, or in the phone; with [song], to save it there. */
fun CamViewModel.lookOnCard(reader: Boolean, song: LsdjSave.SongFile? = null) = onCard("Looking on the SD card…", reader) { card ->
    val found = CardGames.find(card, games = lsdjTool, progress = bar()).filter { song == null || it.kind == CardGames.Kind.SONGS || it.kind == CardGames.Kind.SONG }
    // With the tool a card without any LSDj is where the first one goes.
    if (found.isEmpty() && (song != null || !lsdjTool)) { sfx(Sfx.WARNING); message = if (song != null) "No LSDj saves there. Start LSDj on your Game Boy once." else "No LSDj or camera saves there." }
    else { sfx(Sfx.OPEN); cardView = CardView(reader, found, song) }
}

/** Opens a save: the one on the phone's card itself, a copy of the cartridge's; a song goes into LSDj. */
internal fun CamViewModel.openEntry(v: CardView, e: CardGames.Entry) {
    val i = e.save ?: return; cardView = null
    if (!v.reader && e.kind != CardGames.Kind.SONG) { val u = (i.at as PhoneFile).uri; if (e.kind == CardGames.Kind.SONGS) openCardSave(u) else openSaveFile(u); return }
    var then: (() -> Unit)? = null
    onCard("Copying the save…", v.reader, { then?.invoke() }) { card ->
        val data = card.read(card.again(i) ?: throw IOException(CardGames.GONE), bar()); val sha = JuniorCard.sha1(data)
        if (e.kind == CardGames.Kind.SONG) { if (!LsdjSave.songLooksRight(data)) throw IOException(CardGames.GONE); val f = LsdjSave.SongFile(songName(e.name), 0, data)
            then = { openLsdj(f, home = CardHome(v.reader, e, sha)) }; return@onCard }
        val copy = Storage.saveDownload(ctx, data, GameSaves.fileName(e.name, Storage.stamp()), "Saves")
        then = { if (e.kind == CardGames.Kind.SONGS) cartHome = CardHome(v.reader, e, sha, copy); openSaveFile(copy) }
        message = "Saved to Download/Handheld Studio/Saves."
    }
}
/** What a one-song save is called: "lsdj(SAV3)" → SAV3. */
internal fun songName(stem: String) = String(LsdjSave.nameBytes(Regex("\\(([^)]+)\\)").findAll(stem).lastOrNull()?.groupValues?.get(1) ?: stem)).trimEnd('\u0000')

/** [song] onto the cartridge in the reader, whichever it is: into a free place on LSDj's own, or on a flash cart's card ([lookOnCard] asks where). */
internal fun CamViewModel.songToCart(song: LsdjSave.SongFile) {
    if (!readerPresent) { sfx(Sfx.WARNING); message = "Plug in the reader first."; return }
    // Its songs are open already.
    if (lsdj != null && songsUri == null) { addSongFiles(listOf(song)); return }
    var then: () -> Unit = {}
    runOp("Reading songs…", onDone = { if (it) then() }, onFile = false) { cam ->
        try { cam.checkLsdj() } catch (e: SdFlashCart) { then = { lookOnCard(true, song) }; return@runOp }
        val s = LsdjSave(cam.readSave(CameraCart.Progress { d, t -> progress = d.toFloat() / t })); if (!s.valid) throw IOException("Start LSDj on your Game Boy once first.")
        then = { showSongs(s, null, go = false); addSongFiles(listOf(song)) }
    }
}
internal fun CamViewModel.putInEntry(v: CardView, e: CardGames.Entry) { val f = v.song ?: return; cardView = null
    onCard("Writing to the card…", v.reader) { card -> CardGames.putSong(card, e, f, keepOld(e.name), bar()); sfx(Sfx.SAVED); message = where(v.reader) } }

/** The open copy back into the cartridge's card; [anyway] also when that one changed since. */
fun CamViewModel.saveHome(anyway: Boolean = false) { val h = cartHome ?: return; val s = lsdj ?: return; homeNewer = false
    onCard("Writing to the card…", h.reader) { card ->
        if (!CardGames.putSave(card, h.entry.save!!, h.sha.takeIf { !anyway }, s.bytes, keepOld(h.entry.name), bar())) { sfx(Sfx.WARNING); homeNewer = true; return@onCard }
        cartHome = CardHome(h.reader, h.entry, JuniorCard.sha1(s.bytes), h.copy); sfx(Sfx.SAVED); message = where(h.reader) } }
/** A song opened from a card, changed in LSDj, back where it was. */
internal fun CamViewModel.songHomeAgain() { val (f, h) = songBack ?: return; songBack = null
    onCard("Writing to the card…", h.reader) { card -> CardGames.putSave(card, h.entry.save!!, null, f.song, keepOld(h.entry.name), bar()); sfx(Sfx.SAVED); message = where(h.reader) } }

/** A change to the copies on the card; the list is looked up again after it. */
private fun CamViewModel.changeCard(v: CardView, label: String, said: String, block: (GameCard) -> Unit) { cardView = null
    onCard(label, v.reader) { card -> block(card); sfx(Sfx.SAVED); message = said; cardView = CardView(v.reader, CardGames.find(card, games = true), v.song) } }
internal fun CamViewModel.duplicateEntry(v: CardView, e: CardGames.Entry, name: String) = changeCard(v, "Copying LSDj…", "Copied to $name.") { CardGames.duplicate(it, e, name, bar()) }
internal fun CamViewModel.renameEntry(v: CardView, e: CardGames.Entry, name: String) = changeCard(v, "Renaming…", "Renamed to $name.") { CardGames.rename(it, e, name) }
internal fun CamViewModel.deleteEntry(v: CardView, e: CardGames.Entry) = changeCard(v, "Deleting ${e.name}…", "Deleted ${e.name}.") { CardGames.delete(it, e, keepOld(e.name), bar()) }
/** The LSDj at [uri] onto the card: as a new copy, or in place of [e]'s. */
internal fun CamViewModel.lsdjOntoCard(v: CardView, uri: Uri, e: CardGames.Entry? = null) = viewModelScope.launch {
    val rom = runCatching { bytes(uri) }.getOrNull()?.takeIf(LsdjPlayer::isLsdjRom) ?: run { sfx(Sfx.ERROR); message = "That isn't LSDj."; return@launch }
    if (e != null) { changeCard(v, "Writing LSDj…", "Changed the LSDj of ${e.name}.") { CardGames.change(it, e, rom, keepOld(e.name, "gb"), bar()) }; return@launch }
    val wish = CardGames.clean((fileName(uri) ?: "LSDj.gb").substringBeforeLast('.')).ifEmpty { "LSDj" }; val taken = v.entries.map { it.name }; val name = if (taken.any { it.equals(wish, true) }) CardGames.next(wish, taken) else wish
    changeCard(v, "Writing LSDj…", "Added $name.") { CardGames.add(it, v.entries.firstNotNullOfOrNull { x -> x.game }, name, rom, bar()) }
}

/** What's on the card: saves to open or to save a song in, and with the tool on, LSDj copies to make, name and delete. */
@Composable
internal fun CardWindow(vm: CamViewModel) {
    if (vm.homeNewer) AppDialog(onDismissRequest = { vm.homeNewer = false }, title = { Text("Replace the save on the cart?") }, text = { Text("It changed since you opened it. The old one is kept on your phone.") },
        confirmButton = { SaveToButton({ vm.saveHome(anyway = true) }) { Text("Replace") } }, dismissButton = { AppTextButton(shape = btnShape(), onClick = { vm.sfx(Sfx.CLOSE); vm.homeNewer = false }) { Text("Cancel") } })
    vm.songBack?.let { (f, h) -> AppDialog(onDismissRequest = { vm.songBack = null }, title = { Text(if (h.reader) "Save ${f.name} to the cart?" else "Save ${f.name} to the SD card?") }, text = { Text("The old one is kept on your phone.") },
        confirmButton = { SaveToButton({ vm.songHomeAgain() }) { Text("Save") } }, dismissButton = { AppTextButton(shape = btnShape(), onClick = { vm.sfx(Sfx.CLOSE); vm.songBack = null }) { Text("Not now") } }) }
    val v = vm.cardView ?: return
    fun close() { vm.sfx(Sfx.CLOSE); vm.cardView = null }
    var copying by remember { mutableStateOf<CardGames.Entry?>(null) }; var naming by remember { mutableStateOf<CardGames.Entry?>(null) }; var deleting by remember { mutableStateOf<CardGames.Entry?>(null) }; var changing by remember { mutableStateOf<CardGames.Entry?>(null) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u -> val e = changing; changing = null; if (u != null) vm.lsdjOntoCard(v, u, e) }
    val tool = vm.lsdjTool && v.song == null
    copying?.let { e -> NameDialog(CardGames.next(e.name, v.entries.map { it.name }), null, "Duplicate", new = true, onDone = { copying = null; vm.duplicateEntry(v, e, CardGames.clean(it)) }) { vm.sfx(Sfx.CLOSE); copying = null }; return }
    naming?.let { e -> NameDialog(e.name, null, onDone = { naming = null; vm.renameEntry(v, e, CardGames.clean(it)) }) { vm.sfx(Sfx.CLOSE); naming = null }; return }
    deleting?.let { e -> AppDialog(onDismissRequest = { deleting = null }, title = { Text("Delete ${e.name}?") },
        text = { Text(if (e.save != null) "LSDj and its songs. The save is kept on your phone." else "From the SD card.") },
        confirmButton = { AppButton(shape = btnShape(), colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error), onClick = { deleting = null; vm.deleteEntry(v, e) }) { Text("Delete") } },
        dismissButton = { AppTextButton(shape = btnShape(), onClick = { vm.sfx(Sfx.CLOSE); deleting = null }) { Text("Cancel") } }); return }
    AppDialog(onDismissRequest = ::close, title = { Text(if (v.song != null) "Save ${v.song.name.ifBlank { "the song" }} to" else "On the SD card") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (v.reader) Text(if (tool) "Slow through the reader: a copy takes about 10 minutes." else "Just played? Start it on your Game Boy once first.", style = MaterialTheme.typography.bodySmall)
            LazyColumn(Modifier.heightIn(max = 420.dp)) { items(v.entries, key = { it.key }) { e ->
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    GbIcon(if (e.kind == CardGames.Kind.CAMERA) Icons.Default.PhotoCamera else Icons.Default.VideogameAsset)
                    Column(Modifier.weight(1f).padding(end = 6.dp)) {
                        Text(e.name, own = true, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(if (v.song != null) (if (e.kind == CardGames.Kind.SONG) "Replaces its song" else "Adds it to its songs") else when (e.kind) { CardGames.Kind.CAMERA -> "Game Boy Camera"; CardGames.Kind.SONGS -> LsdjSave.PROGRAM; CardGames.Kind.SONG -> "One song"; CardGames.Kind.NONE -> "No save yet" }, style = MaterialTheme.typography.bodySmall)
                    }
                    if (v.song != null) SaveToButton({ vm.putInEntry(v, e) }, enabled = vm.busy == null) { Text("Save") }
                    else if (e.save != null) AppTonalButton(shape = btnShape(), enabled = vm.busy == null, onClick = { vm.sfx(Sfx.CLICK); vm.openEntry(v, e) }) { Text("Open") }
                    if (tool && e.kind != CardGames.Kind.CAMERA) Box { var open by remember { mutableStateOf(false) }
                        AppIconButton("${tr("More")} ${e.name}", onClick = { vm.sfx(Sfx.CLICK); open = true }, modifier = Modifier.size(40.dp)) { SmallIcon(Icons.Default.MoreVert) }
                        AppMenu(open, { open = false }) { listOfNotNull(
                            if (e.game != null) RowAct("Duplicate", Icons.Default.ContentCopy) { copying = e } else null, RowAct("Rename", Icons.Default.Edit) { naming = e },
                            if (e.game != null) RowAct("Change LSDj…", Icons.Default.Sync) { changing = e; pick.launch(arrayOf("*/*")) } else null, RowAct("Delete", Icons.Default.Delete) { deleting = e }).forEach { a ->
                            androidx.compose.material3.DropdownMenuItem(text = { Text(a.label) }, leadingIcon = { SmallIcon(a.icon) }, onClick = { vm.sfx(Sfx.CLICK); open = false; a.onClick() }, modifier = Modifier.semantics { contentDescription = "${tr(a.label)} ${e.name}" }) } } }
                } } }
            if (tool) AppOutlinedButton(shape = btnShape(), border = outlineBorder(), enabled = vm.busy == null, onClick = { vm.sfx(Sfx.CLICK); changing = null; pick.launch(arrayOf("*/*")) }) { GbIcon(Icons.Default.Add); Text("Add LSDj…") }
        } },
        confirmButton = { AppTextButton(shape = btnShape(), onClick = ::close) { Text("Close") } })
}
