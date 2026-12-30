package dev.oddgadgets.handheldstudio

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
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
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** Kept songs put together by hand, by what each is known by ([CamViewModel.KeptSong.queue]), every song once. The one without a name is the favorites. */
data class SongList(val name: String, val songs: List<String>) {
    val favorites get() = name.isEmpty()
    val label: String get() = if (favorites) tr("Favorites") else name
    fun with(key: String, on: Boolean) = copy(songs = if (on) (songs + key).distinct() else songs - key)
    fun moved(key: String, by: Int): SongList { val at = songs.indexOf(key); val to = at + by; if (at < 0 || to !in songs.indices) return this
        return copy(songs = songs.toMutableList().also { it.add(to, it.removeAt(at)) }) }
    /** The kept file [from] is called [to] now, or gone. */
    fun after(from: String, to: String?) = copy(songs = songs.mapNotNull { k -> val file = k.removePrefix("kept:").replace(NUMBER, "")
        if (file != from) k else to?.let { "kept:$it" + k.substring("kept:".length + file.length) } }.distinct())
    companion object {
        private val NUMBER = Regex("#\\d+$")
        const val FILE = "playlists.json"
        fun encode(l: List<SongList>): String = JSONArray(l.map { JSONObject().put("name", it.name).put("songs", JSONArray(it.songs)) }).toString()
        fun decode(s: String): List<SongList> = runCatching { val a = JSONArray(s); List(a.length()) { i -> a.getJSONObject(i).let { o -> val k = o.getJSONArray("songs"); SongList(o.getString("name"), List(k.length()) { k.getString(it) }.distinct()) } }.distinctBy { it.name } }.getOrDefault(emptyList())
        /** Ours, with what [more] has besides. */
        fun both(ours: List<SongList>, more: List<SongList>) = ours.map { o -> o.copy(songs = (o.songs + more.firstOrNull { it.name == o.name }?.songs.orEmpty()).distinct()) } + more.filter { m -> ours.none { it.name == m.name } }
    }
}

private fun CamViewModel.listsFile() = java.io.File(ctx.filesDir, SongList.FILE)
internal suspend fun CamViewModel.loadLists() = listsLock.withLock { songLists = withContext(Dispatchers.IO) { listsFile().takeIf { it.exists() }?.let { SongList.decode(it.readText()) }.orEmpty() } }
/** Changes the lists: the file is written before anything reads it again. Favorites with nothing in them aren't kept. */
internal suspend fun CamViewModel.changeLists(change: (List<SongList>) -> List<SongList>) = listsLock.withLock {
    songLists = change(songLists).filterNot { it.favorites && it.songs.isEmpty() }.sortedByDescending { it.favorites }
    try { withContext(Dispatchers.IO) { listsFile().writeSafely(SongList.encode(songLists).toByteArray()) } } catch (e: Exception) { sfx(Sfx.ERROR); message = why(e) } }

/** What's in [l] and still kept, to play. */
internal fun CamViewModel.songsOf(l: SongList): List<Pair<String, Tune>> { val all = keptSongs.flatMap { it.queue }.toMap(); return l.songs.mapNotNull { k -> all[k]?.let { k to it } } }
/** What [f], known by [key] where it's listed, is kept as; null when it isn't. */
internal fun CamViewModel.keptAs(key: String?, f: Tune): String? { val all = keptSongs.flatMap { it.queue }
    return key?.takeIf { k -> all.any { it.first == k } } ?: f.key.let { k -> all.firstOrNull { it.second.program == f.program && it.second.key == k }?.first } }
/** [f] into the list called [name] or out of it; a song from a cartridge or a card is kept first. */
internal fun CamViewModel.putInList(name: String, key: String?, f: Tune, on: Boolean) = viewModelScope.launch {
    val k = keptAs(key, f) ?: run { if (!on) return@launch
        try { putSongs(listOf(f)) } catch (e: Exception) { sfx(Sfx.ERROR); message = why(e); return@launch }; keptAs(null, f) ?: return@launch }
    changeLists { l -> (if (l.none { it.name == name }) l + SongList(name, emptyList()) else l).map { if (it.name == name) it.with(k, on) else it } }
    sfx(if (on) Sfx.SAVED else Sfx.CLICK)
}
internal fun CamViewModel.changeList(l: SongList, change: (SongList) -> SongList?) = viewModelScope.launch { changeLists { all -> all.mapNotNull { if (it.name == l.name) change(it) else it } }; sfx(Sfx.CLICK) }
internal fun CamViewModel.playList(l: SongList, key: String? = null) { val q = songsOf(l); val first = (if (key != null) q.firstOrNull { it.first == key } else if (songShuffle) q.randomOrNull() else q.firstOrNull()) ?: return
    playSong(first.first, first.second, q, l.name) }

/** Which lists a song is in: a tick for each, and a new one. */
@Composable
internal fun ListsOfSong(vm: CamViewModel, key: String?, f: Tune, onClose: () -> Unit) {
    var new by remember { mutableStateOf(false) }
    if (new) { NameDialog("", null, "New playlist", new = true, onDone = { n -> new = false; vm.putInList(n, key, f, true) }) { vm.sfx(Sfx.CLOSE); new = false }; return }
    val k = remember(vm.keptSongs, key, f) { vm.keptAs(key, f) }
    val lists = if (vm.songLists.any { it.favorites }) vm.songLists else listOf(SongList("", emptyList())) + vm.songLists
    AppDialog(onDismissRequest = { vm.sfx(Sfx.CLOSE); onClose() }, title = { Text("Playlists") },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(if (LocalCtrLook.current) 8.dp else 0.dp)) {
            lists.forEach { l -> Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(l.label, own = !l.favorites, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                androidx.compose.foundation.layout.Box(Modifier.semantics { contentDescription = l.label }) { PxCheckbox(k != null && k in l.songs, { vm.putInList(l.name, key, f, it) }) } } }
            AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { vm.sfx(Sfx.OPEN); new = true }) { GbIcon(Icons.Default.Add); Text("New playlist") }
        } },
        confirmButton = { AppTextButton(shape = btnShape(), onClick = { vm.sfx(Sfx.CLOSE); onClose() }) { Text("Close") } })
}

/** A list's songs: played from any of them, moved about, taken out. */
@Composable
internal fun ListWindow(vm: CamViewModel, name: String, onSave: (Tune) -> Unit, onClose: () -> Unit) {
    val l = vm.songLists.firstOrNull { it.name == name }; if (l == null) { androidx.compose.runtime.LaunchedEffect(Unit) { onClose() }; return }; val songs = vm.songsOf(l)
    AppDialog(onDismissRequest = { vm.sfx(Sfx.CLOSE); onClose() }, title = { Text(l.label, own = !l.favorites) },
        text = { if (songs.isEmpty()) Text("None yet.") else LazyColumn(Modifier.heightIn(max = 420.dp)) { items(songs, key = { it.first }) { (k, f) ->
            SongRow(vm, f.name.ifBlank { "(no name)" }, f.about(), vm.playingSong == k, { vm.playList(l, k) }, listOfNotNull(
                if (k != songs.first().first) RowAct("Move up", Icons.Default.KeyboardArrowUp) { vm.changeList(l) { it.copy(songs = songs.map { s -> s.first }).moved(k, -1) } } else null,
                if (k != songs.last().first) RowAct("Move down", Icons.Default.KeyboardArrowDown) { vm.changeList(l) { it.copy(songs = songs.map { s -> s.first }).moved(k, 1) } } else null,
                RowAct("Take out", Icons.Default.Delete) { vm.changeList(l) { it.with(k, false) } }), { onSave(f) }) } } },
        confirmButton = { AppTextButton(shape = btnShape(), onClick = { vm.sfx(Sfx.CLOSE); onClose() }) { Text("Close") } })
}
