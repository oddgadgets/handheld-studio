package dev.oddgadgets.handheldstudio

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** Songs on their way into one LSDj song ([SongLsdj]): what's picked, and what came of it. */
class SongMix(val parts: List<Part>, /** What's made of them; null while that's being done. */ val made: SongLsdj.Made? = null) {
    /** A song in it, from bar [from] until [to]: a bar is 16 steps, what an LSDj phrase has. */
    class Part(val tune: Tune, val song: HugeSong, val from: Int = 0, val to: Int = bars(song)) { val bars get() = bars(song); val second get() = 16 * SongLsdj.seconds(song)
        fun with(from: Int = this.from, to: Int = this.to) = Part(tune, song, from.coerceIn(0, bars - 1), to.coerceIn(from.coerceIn(0, bars - 1) + 1, bars)) }
    fun song(name: String): LsdjSave.SongFile? = made?.let { LsdjSave.SongFile(name, 0, it.song) }
    /** What LSDj can call it. */
    val name: String get() = (if (parts.size == 1) parts[0].tune.name else "MIX").uppercase().filter { it in 'A'..'Z' || it in '0'..'9' }.take(LsdjSave.NAME).ifEmpty { "SONG" }
    companion object { const val KEY = "mix"; fun bars(s: HugeSong) = (SongLsdj.rows(s) + 15) / 16 }
}

/** [f] into LSDj: it's listened to first, then [SongMix] is up; with one up already it goes after what's there. */
fun CamViewModel.mixIn(f: Tune) { if (mixing != null) return; val before = mix
    mixJob = viewModelScope.launch { mixing = 0f
        try {
            val blank = mixBlank() ?: run { pendingPlay = f to { mixIn(f) }; message = "Pick your LSDj game file first."; lsdjRomWanted = true; return@launch }
            if ((blank[SongLsdj.FORMAT_AT].toInt() and 255) != SongLsdj.FORMAT) { sfx(Sfx.ERROR); message = "This needs LSDj 9.4. Yours is another version."; return@launch }
            val p = tunePlayer(f) ?: return@launch
            val song = withContext(Dispatchers.Default) { val kind = if (Score.UGE in f.scores || f is HugeSong) Score.UGE else Score.MIDI
                p.score(kind, 600, true, { mixing = it }, { !isActive })?.let { b -> if (kind == Score.UGE) HugeSong.read(b, f.name) else MidiSong.read(b, f.name) } }
            if (song == null) { sfx(Sfx.ERROR); message = "${f.name.ifBlank { "Song" }} makes no sound."; return@launch }
            stopSong(); sfx(Sfx.OPEN); mix = SongMix(before?.parts.orEmpty() + SongMix.Part(f, song))
        } catch (e: Exception) { if (e !is CancellationException) { sfx(Sfx.ERROR); message = why(e) } } finally { mixing = null }
    } }
/** The empty song of the user's own LSDj; null without one. */
private suspend fun CamViewModel.mixBlank(): ByteArray? { mixFresh?.let { (rom, b) -> if (rom === lsdjRom()) return b }; val rom = lsdjRom() ?: return null
    return freshLsdj(rom).copyOf(LsdjSave.SONG).also { mixFresh = rom to it } }
fun CamViewModel.closeMix() { mixJob?.cancel(); mixing = null; mix = null; if (playingSong == SongMix.KEY) stopSong() }
/** Writes what's picked; quick enough to do again with every change. */
internal suspend fun CamViewModel.makeMix(m: SongMix) { val blank = mixBlank() ?: return
    val made = withContext(Dispatchers.Default) { SongLsdj(blank).make(m.parts.map { SongLsdj.Part(it.song, it.from * 16, (it.to - it.from) * 16) }) }
    if (mix === m) mix = SongMix(m.parts, made) }

/** Making an LSDj song: which stretch of each song, what it sounds like, and then where to ([onSave]). */
@Composable
internal fun MixWindow(vm: CamViewModel, /** What can go in too: what it's under, and its songs. */ songs: List<Pair<Tune, List<Tune>>>, onSave: (LsdjSave.SongFile) -> Unit) {
    val m = vm.mix; var adding by remember { mutableStateOf(false) }
    if (vm.mixing != null) { AppDialog(onDismissRequest = {}, title = { Text("To LSDj") }, text = { Column { Text("Listening to the song…"); PxProgress(vm.mixing ?: 0f) } },
        confirmButton = { AppTextButton(shape = btnShape(), onClick = { vm.sfx(Sfx.CLOSE); vm.mixJob?.cancel() }) { Text("Cancel") } }); return }
    if (m == null) return
    if (adding) { AddSong(vm, songs, { adding = false; if (vm.playingSong != null) vm.stopSong(); vm.mixIn(it) }) { adding = false }; return }
    // A moment after the last change: a slider makes a lot of them.
    LaunchedEffect(m) { if (m.made == null) { kotlinx.coroutines.delay(250); vm.makeMix(m) } }
    fun set(parts: List<SongMix.Part>) { if (vm.playingSong == SongMix.KEY) vm.stopSong(); vm.mix = SongMix(parts) }
    val some = (m.made?.parts?.sum() ?: 0) > 0
    AppDialog(onDismissRequest = { vm.sfx(Sfx.CLOSE); vm.closeMix() }, title = { Text(if (m.parts.size > 1) "LSDj mix" else "To LSDj") },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            m.parts.forEachIndexed { i, p -> Column {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(p.tune.name.ifBlank { "(no name)" }, own = p.tune.name.isNotBlank(), style = MaterialTheme.typography.titleMedium, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    if (m.parts.size > 1) AppIconButton("${tr("Remove")} ${p.tune.name}", { vm.sfx(Sfx.CLICK); set(m.parts - p) }, Modifier.size(40.dp)) { SmallIcon(Icons.Default.Delete) } }
                if (p.bars > 1) {
                    MixSlider("From", p.from, p.second, 0..p.bars - 1) { if (it != p.from) set(m.parts.map { x -> if (x === p) p.with(from = it, to = maxOf(p.to, it + 1)) else x }) }
                    MixSlider("Until", p.to, p.second, 1..p.bars) { if (it != p.to) set(m.parts.map { x -> if (x === p) p.with(from = minOf(p.from, it - 1), to = it) else x }) } }
                // What didn't fit is said where it ends.
                m.made?.parts?.getOrNull(i)?.let { rows -> if (rows < minOf((p.to - p.from) * 16, SongLsdj.rows(p.song) - p.from * 16))
                    Text(if (rows == 0) "No room left for this one." else "Fits until ${clock((p.from + rows / 16) * p.second)}.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
                HorizontalDivider() } }
            ChipRow {
                val on = vm.playingSong == SongMix.KEY
                AppTonalButton(shape = btnShape(), enabled = some, onClick = { m.song(m.name)?.let { vm.playSong(SongMix.KEY, it, listOf(SongMix.KEY to it)) } }) { GbIcon(if (on) Icons.Default.Stop else Icons.Default.PlayArrow); Text(if (on) "Stop" else "Play") }
                if (m.parts.size < MOST) AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { vm.sfx(Sfx.OPEN); adding = true }) { GbIcon(Icons.Default.Add); Text("Add a song") } }
            Text("Samples stay behind.", style = MaterialTheme.typography.bodySmall)
        } },
        confirmButton = { SaveToButton({ m.song(m.name)?.let { f -> vm.closeMix(); onSave(f) } }, enabled = some) { GbIcon(Icons.Default.SaveAlt); Text("Save to") } },
        dismissButton = { AppTextButton(shape = btnShape(), onClick = { vm.sfx(Sfx.CLOSE); vm.closeMix() }) { Text("Cancel") } })
}
private const val MOST = 16
private fun clock(s: Double) = s.roundToInt().let { "%d:%02d".format(it / 60, it % 60) }

@Composable
private fun MixSlider(label: String, bar: Int, second: Double, range: IntRange, onChange: (Int) -> Unit) { if (range.first >= range.last) return
    Row(verticalAlignment = Alignment.CenterVertically) { Text(label, Modifier.weight(0.22f), style = MaterialTheme.typography.bodyMedium, maxLines = 1, softWrap = false)
        AppSlider(label, bar.toFloat(), { onChange(it.roundToInt()) }, Modifier.weight(0.6f), valueRange = range.first.toFloat()..range.last.toFloat())
        Text(clock(bar * second), Modifier.weight(0.18f), own = true, style = MaterialTheme.typography.bodyMedium, textAlign = androidx.compose.ui.text.style.TextAlign.End, maxLines = 1) } }

/** All songs there are, to hear and to pick from; a file with more of them opens up. */
@Composable
private fun AddSong(vm: CamViewModel, songs: List<Pair<Tune, List<Tune>>>, onPick: (Tune) -> Unit, onClose: () -> Unit) { var open by remember { mutableIntStateOf(-1) }
    fun close() { if (vm.playingSong?.startsWith("add:") == true) vm.stopSong(); vm.sfx(Sfx.CLOSE); onClose() }
    AppDialog(onDismissRequest = ::close, title = { Text("Add a song") }, text = {
        if (songs.isEmpty()) Text("No other songs yet.") else LazyColumn(Modifier.heightIn(max = 420.dp)) {
            songs.forEachIndexed { i, (f, all) ->
                @Composable fun row(k: Int, t: Tune, name: String, sub: String?) { val id = "add:$i:$k"; SongRow(vm, name, sub, vm.playingSong == id, { vm.playSong(id, t, listOf(id to t)) }, emptyList(), add = RowAct("Add", Icons.Default.Add) { onPick(t) }) }
                if (all.size < 2) item(key = "add$i") { row(0, f, f.name.ifBlank { "(no name)" }, f.about()) }
                else { item(key = "add$i") { AppTextButton(shape = btnShape(), modifier = Modifier.fillMaxWidth(), onClick = { vm.sfx(Sfx.CLICK); open = if (open == i) -1 else i }) { Text("${f.title.ifBlank { tr("Songs") }} (${all.size})", own = true, maxLines = 1, overflow = TextOverflow.Ellipsis) } }
                    if (open == i) items(all.size, key = { "add$i:$it" }) { k -> row(k, all[k], all[k].own ?: tr("Song ${k + 1}"), null) } } } } },
        confirmButton = { AppTextButton(shape = btnShape(), onClick = ::close) { Text("Cancel") } })
}
