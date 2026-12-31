package dev.oddgadgets.handheldstudio

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.VideogameAsset
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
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

/** Songs on their way into one LSDj song ([SongLsdj]), in the order they'll play: what's picked, and what came of it. */
class SongMix(val parts: List<Part>, /** What's made of them; null while that's being done. */ val made: SongLsdj.Made? = null, /** What the user called it. */ val called: String? = null) {
    /** A song in it, from bar [from] until [to]: a bar is 16 steps, what an LSDj phrase has. */
    class Part(val tune: Tune, val song: HugeSong, val from: Int = 0, val to: Int = bars(song), /** The channels it has, a bit for each, and those that come along. */ val has: Int = SongLsdj.channels(song), val channels: Int = has) { val bars get() = bars(song); val second get() = 16 * SongLsdj.seconds(song); val whole get() = from == 0 && to == bars
        val rows get() = minOf((to - from) * 16, SongLsdj.rows(song) - from * 16); val span get() = "${clock(from * second)} – ${clock(to * second)}"
        /** The names of the channels left out. */
        val without get() = CHANNELS.filterIndexed { c, _ -> (has and channels.inv()) shr c and 1 != 0 }; val asIs get() = whole && without.isEmpty()
        val written get() = SongLsdj.Part(song, from * 16, (to - from) * 16, channels)
        fun with(from: Int = this.from, to: Int = this.to, channels: Int = this.channels) = Part(tune, song, from.coerceIn(0, bars - 1), to.coerceIn(from.coerceIn(0, bars - 1) + 1, bars), has, channels) }
    fun with(parts: List<Part>) = SongMix(parts, null, called)
    /** Not all of it fits in LSDj. */
    val short get() = made?.let { m -> parts.indices.any { (m.parts.getOrNull(it) ?: 0) < parts[it].rows } } == true
    /** What to call it, unless [called]: something no other song has, and LSDj has [LsdjSave.NAME] letters for that. */
    fun name(taken: Collection<String>): String = called ?: (if (parts.map { it.tune.key }.distinct().size == 1) parts[0].tune.name else "MIX").uppercase().filter { it in 'A'..'Z' || it in '0'..'9' }.take(LsdjSave.NAME).ifEmpty { "SONG" }
        .let { n -> freeName(n, taken) { i -> n.take(LsdjSave.NAME - "$i".length) + i } }
    companion object {
        /** What's playing is one of ours: the whole of it, or a part. */
        const val KEY = "mix"; const val CUT = "mix:cut"; fun own(key: String?) = key?.startsWith(KEY) == true
        const val MOST = 16
        fun bars(s: HugeSong) = (SongLsdj.rows(s) + 15) / 16
        fun clock(s: Double) = s.roundToInt().let { "%d:%02d".format(it / 60, it % 60) }
    }
}
/** [name], or with a number after it when that's [taken]. */
internal fun freeName(name: String, taken: Collection<String>, numbered: (Int) -> String = { "$name $it" }) = generateSequence(1) { it + 1 }.map { if (it == 1) name else numbered(it) }.first { it !in taken }
/** Where making an LSDj song is: each step is a window with one thing to do. */
sealed interface MixStep {
    /** There's no LSDj yet, or [wrong] one; [then] goes on once there is. */
    class Need(val wrong: Boolean, val then: () -> Unit) : MixStep
    /** Ticking songs; [open]: a file with more of them, opened up. [picked] by [Tune.key], in the order they were ticked. */
    class Pick(val open: Tune? = null, first: Tune? = null) : MixStep { val first = first; val picked = androidx.compose.runtime.mutableStateListOf<Tune>().also { l -> first?.let(l::add) }; val folds = androidx.compose.runtime.mutableStateListOf<String>().also { l -> open?.let { l += it.key } } }
    /** What's picked: the order, what plays, its name. */
    data object Order : MixStep
    /** Which part of one of them. */
    class Cut(val at: Int) : MixStep
    /** It's made, and kept; a tune from the keyboard ([keepPlayed]) ends here too. */
    class Ready(val song: Tune) : MixStep
}

/** Begins an LSDj song out of others: they're picked first, with [first] ticked or the file [open] opened up. */
fun CamViewModel.startMix(first: Tune? = null, open: Tune? = null) { if (mixJob?.isActive == true) return; mix = null
    mixJob = viewModelScope.launch {
        try {
            // Asked for before any work is done.
            val again = { startMix(first, open) }; val blank = mixBlank()
            if (blank == null || (blank[SongLsdj.FORMAT_AT].toInt() and 255) != SongLsdj.FORMAT) { sfx(Sfx.OPEN); mixAt = MixStep.Need(blank != null, again); return@launch }
            stopSong(); sfx(Sfx.OPEN); mixAt = MixStep.Pick(open, first)
        } catch (e: Exception) { if (e !is CancellationException) { sfx(Sfx.ERROR); message = why(e) } } } }
/** An empty song in LSDj itself; without its game file that's said first. */
fun CamViewModel.newInLsdj() { viewModelScope.launch { if (lsdjRom() == null) { sfx(Sfx.OPEN); mixAt = MixStep.Need(false) { mixAt = null; newInLsdj() } } else openLsdj(new = true) } }
/** The picked songs go in after what's there. */
fun CamViewModel.addToMix(tunes: List<Tune>) { if (mixJob?.isActive == true) return
    mixJob = viewModelScope.launch { try { intoMix(tunes) } catch (e: Exception) { if (e !is CancellationException) { sfx(Sfx.ERROR); message = why(e) } } } }
/** Finds the notes of [tunes] by listening to them; one that's in already isn't listened to again. */
private suspend fun CamViewModel.intoMix(tunes: List<Tune>) { stopSong(); val got = ArrayList<SongMix.Part>(); val mute = ArrayList<Tune>()
    try {
        tunes.forEachIndexed { i, f -> mixNow = f.name.ifBlank { tr("Song ${i + 1}") } + if (tunes.size > 1) " (${i + 1}/${tunes.size})" else ""; mixing = i / tunes.size.toFloat()
            val song = mix?.parts?.firstOrNull { it.tune.key == f.key && it.tune.program == f.program }?.song ?: run { val p = tunePlayer(f) ?: return
                withContext(Dispatchers.Default) { val kind = if (Score.UGE in f.scores || f is HugeSong) Score.UGE else Score.MIDI
                    p.score(kind, 600, true, { mixing = (i + it) / tunes.size }, { !isActive })?.let { b -> if (kind == Score.UGE) HugeSong.read(b, f.name) else MidiSong.read(b, f.name) } } }
            if (song == null) mute += f else got += SongMix.Part(f, song) }
    } finally { mixing = null; mixNow = "" }
    if (mute.isNotEmpty()) { sfx(Sfx.ERROR); message = if (mute.size == 1) "${mute[0].name.ifBlank { "Song" }} makes no sound." else "${mute.size} songs make no sound." }
    if (got.isEmpty()) return
    val old = mix; mix = SongMix((old?.parts.orEmpty() + got).take(SongMix.MOST), null, old?.called); mixAt = MixStep.Order; if (mute.isEmpty()) sfx(Sfx.OPEN) }
/** The empty song of the user's own LSDj; null without one. */
private suspend fun CamViewModel.mixBlank(): ByteArray? { mixFresh?.let { (rom, b) -> if (rom === lsdjRom()) return b }; val rom = lsdjRom() ?: return null
    return freshLsdj(rom).copyOf(LsdjSave.SONG).also { mixFresh = rom to it } }
fun CamViewModel.closeMix() { mixJob?.cancel(); mixing = null; mix = null; mixAt = null; quietMix() }
/** What's playing of it isn't what it is any more. */
internal fun CamViewModel.quietMix() { if (SongMix.own(playingSong)) stopSong() }
private suspend fun CamViewModel.written(parts: List<SongMix.Part>): SongLsdj.Made? { val blank = mixBlank() ?: return null
    return withContext(Dispatchers.Default) { val m = SongLsdj(blank, cancel = { !isActive }).make(parts.map { it.written }); if (isActive) m else null } }
/** Writes what's picked; quick enough to do again with every change. */
internal suspend fun CamViewModel.makeMix(m: SongMix) { val made = written(m.parts) ?: return; if (mix === m) mix = SongMix(m.parts, made, m.called) }
/** One part the way LSDj will play it; again = stop. */
internal fun CamViewModel.hearPart(key: String, p: SongMix.Part) { if (playingSong == key) { stopSong(); return }; if (mixJob?.isActive == true) return
    mixJob = viewModelScope.launch { written(listOf(p))?.let { m -> val f = LsdjSave.SongFile(p.tune.name, 0, m.song); playSong(key, f, listOf(key to f)) } } }
internal val CamViewModel.mixName get() = mix?.name(keptSongs.mapNotNull { (it.song as? LsdjSave.SongFile)?.name }).orEmpty()
/** It's done: kept with the LSDj songs, and what's next is asked. */
internal fun CamViewModel.finishMix() { val f = mix?.made?.let { LsdjSave.SongFile(mixName, 0, it.song) } ?: return; if (mixJob?.isActive == true) return; quietMix()
    mixJob = viewModelScope.launch { try { putSongs(listOf(f)); mix = null; mixAt = MixStep.Ready(f); sfx(Sfx.SAVED) } catch (e: Exception) { if (e !is CancellationException) { sfx(Sfx.ERROR); message = why(e) } } } }

/** What was played on a keyboard is a song from here on: kept, and what's next is asked. */
internal fun CamViewModel.keepPlayed(f: HugeSong) = viewModelScope.launch { val t = f.named(freeName(f.name, keptSongs.map { it.song.name }))
    try { putSongs(listOf(t)); mix = null; mixAt = MixStep.Ready(t); sfx(Sfx.SAVED) } catch (e: Exception) { if (e !is CancellationException) { sfx(Sfx.ERROR); message = why(e) } } }
/** Making an LSDj song out of others, a window for each step ([MixStep]). */
@Composable
internal fun MixWindow(vm: CamViewModel, /** What can go in: a heading, then each file with its songs. */ songs: List<Pair<String, List<Pair<Tune, List<Tune>>>>>, onOpenFiles: () -> Unit, onSave: (Tune) -> Unit) {
    if (vm.mixing != null) { AppDialog(onDismissRequest = {}, title = { Text("Reading the notes…") }, text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { Text(vm.mixNow, own = true, maxLines = 1, overflow = TextOverflow.Ellipsis); PxProgress(vm.mixing ?: 0f) } },
        confirmButton = { AppTextButton(shape = btnShape(), onClick = { vm.sfx(Sfx.CLOSE); vm.mixJob?.cancel() }) { Text("Cancel") } }); return }
    when (val at = vm.mixAt) {
        null -> {}
        is MixStep.Need -> NeedLsdj(vm, at)
        is MixStep.Pick -> PickSongs(vm, at, songs, onOpenFiles)
        is MixStep.Cut -> vm.mix?.parts?.getOrNull(at.at)?.let { CutSong(vm, at.at, it) }
        MixStep.Order -> vm.mix?.let { OrderSongs(vm, it) }
        is MixStep.Ready -> { fun close() { vm.mixAt = null }
            AppDialog(onDismissRequest = { vm.sfx(Sfx.CLOSE); close() }, title = { Text("${at.song.name} is ready") },
                text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { Text("It's in My songs.")
                    val f = at.song as? LsdjSave.SongFile
                    AppButton(shape = btnShape(), modifier = Modifier.fillMaxWidth(), onClick = { close(); if (f != null) vm.openLsdj(f) else vm.startMix(at.song) }) { GbIcon(if (f != null) Icons.Default.VideogameAsset else Icons.Default.Sync); Text(if (f != null) "Open in LSDj" else "Remix or join…") }
                    SaveToButton({ close(); onSave(at.song) }, Modifier.fillMaxWidth()) { GbIcon(Icons.Default.SaveAlt); Text("Save to…") } } },
                confirmButton = { AppTextButton(shape = btnShape(), onClick = { vm.sfx(Sfx.CLOSE); close() }) { Text("Done") } }) }
    }
}

/** Said before anything is picked: without the game file there's no LSDj song. */
@Composable
private fun NeedLsdj(vm: CamViewModel, at: MixStep.Need) { val links = androidx.compose.ui.platform.LocalUriHandler.current
    AppDialog(onDismissRequest = { vm.sfx(Sfx.CLOSE); vm.closeMix() }, title = { Text("First, your LSDj") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { Text(if (at.wrong) "This needs LSDj 9.4. Yours is another version." else "This needs your own LSDj 9.4 game file (.gb).")
            AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { vm.sfx(Sfx.CLICK); links.openUri(LsdjHelp.SITE) }) { GbIcon(Icons.Default.Download); Text("Get LSDj") } } },
        confirmButton = { AppButton(shape = btnShape(), onClick = { vm.sfx(Sfx.CLICK); vm.pendingPlay = at.then; vm.lsdjRomWanted = true }) { Text("Pick file…") } },
        dismissButton = { AppTextButton(shape = btnShape(), onClick = { vm.sfx(Sfx.CLOSE); vm.closeMix() }) { Text("Cancel") } })
}

/** All songs there are, to hear and to tick; a file with more of them opens up. */
@Composable
private fun PickSongs(vm: CamViewModel, at: MixStep.Pick, songs: List<Pair<String, List<Pair<Tune, List<Tune>>>>>, onOpenFiles: () -> Unit) {
    val more = vm.mix != null; val most = SongMix.MOST - (vm.mix?.parts?.size ?: 0); val full = at.picked.size >= most
    fun same(a: Tune, b: Tune) = a.key == b.key && a.program == b.program
    fun close() { vm.sfx(Sfx.CLOSE); if (more) { vm.quietMix(); vm.mixAt = MixStep.Order } else vm.closeMix() }
    // One that isn't in any list (the working song, one from a card) goes on top.
    val all = remember(songs, at) { val f = at.first; if (f == null || songs.any { g -> g.second.any { (_, l) -> l.any { same(it, f) } } }) songs else listOf("" to listOf(f to listOf(f))) + songs }
    fun tick(t: Tune) { val i = at.picked.indexOfFirst { same(it, t) }; if (i >= 0) { vm.sfx(Sfx.CLICK); at.picked.removeAt(i) } else if (full) vm.sfx(Sfx.ERROR) else { vm.sfx(Sfx.CLICK); at.picked += t } }
    val list = androidx.compose.foundation.lazy.rememberLazyListState()
    // The file it's about is in sight.
    LaunchedEffect(at) { at.first?.let { f -> all.forEach { g -> g.second.forEach { (t, l) -> if (l.size > 1 && t.key !in at.folds && l.any { same(it, f) }) at.folds += t.key } } }
        val f = at.open ?: at.first; if (f != null) { var n = 0; for ((g, l) in all) { if (all.size > 1 && g.isNotEmpty()) n++; for ((t, k) in l) { if (same(t, f) || k.any { same(it, f) }) { list.scrollToItem(n); return@LaunchedEffect }; n++ } } } }
    AppDialog(onDismissRequest = ::close, title = { Text(if (more) "Add songs" else "Pick songs") }, text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(if (full) "That's the most that fit." else if (all.isEmpty()) "No songs yet." else if (more) "They go after the others." else "Pick one, or more to join them.", style = MaterialTheme.typography.bodyMedium)
        if (all.isNotEmpty()) LazyColumn(Modifier.weight(1f, fill = false).heightIn(max = 420.dp), list) { all.forEachIndexed { g, (label, files) ->
            if (all.size > 1 && label.isNotEmpty()) item(key = "g$g") { GroupLabel(label, Modifier.padding(top = 8.dp)) }
            files.forEachIndexed { i, (f, l) -> fun LazyListScope.song(k: Int, t: Tune, name: String, sub: String?) = item(key = "s$g:$i:$k") { val id = "${SongMix.KEY}:$g:$i:$k"
                    SongRow(vm, name, sub, vm.playingSong == id, { vm.playSong(id, t, listOf(id to t)) }, emptyList(), tick = at.picked.any { same(it, t) } to { tick(t) }, moves = Modifier.padding(start = if (l.size > 1) 16.dp else 0.dp)) }
                if (l.size < 2) song(0, f, f.name.ifBlank { "(no name)" }, f.about())
                else { val open = f.key in at.folds; val n = l.count { t -> at.picked.any { same(it, t) } }
                    item(key = "f$g:$i") { Column { Row(Modifier.fillMaxWidth().clickable { vm.sfx(Sfx.CLICK); if (open) at.folds -= f.key else at.folds += f.key }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) { Text(f.title.ifBlank { tr("Songs") }, own = true, style = MaterialTheme.typography.titleMedium, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                            Text(tr("${l.size} songs") + if (n > 0) " · " + tr("Picked: $n") else "", own = true, style = MaterialTheme.typography.bodySmall, maxLines = 1) }
                        SmallIcon(if (open) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown) }
                        HorizontalDivider() } }
                    if (open) l.forEachIndexed { k, t -> song(k, t, t.calledIn(k), null) } } } } }
        AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { vm.sfx(Sfx.CLICK); onOpenFiles() }) { GbIcon(Icons.Default.Add); Text("From a file…") } } },
        confirmButton = { AppButton(shape = btnShape(), enabled = at.picked.isNotEmpty(), onClick = { vm.addToMix(at.picked.toList()) }) { Text(if (more) "Add" else "Continue") } },
        dismissButton = { AppTextButton(shape = btnShape(), onClick = ::close) { Text(if (more) "Back" else "Cancel") } })
}

/** The songs in the order they'll play: moved, cut, heard; and what the new one is called. */
@Composable
private fun OrderSongs(vm: CamViewModel, m: SongMix) { var naming by remember { mutableStateOf(false) }; var leaving by remember { mutableStateOf(false) }; var room by remember { mutableFloatStateOf(0f) }
    if (naming) { NameDialog(vm.mixName, LsdjSave.NAME, "Name", new = true, onDone = { n -> naming = false; vm.sfx(Sfx.CLICK); vm.mix = SongMix(m.parts, m.made, n) }) { vm.sfx(Sfx.CLOSE); naming = false }; return }
    LaunchedEffect(m) { if (m.made == null) vm.makeMix(m) }
    m.made?.let { room = if (m.short) 1f else it.full }
    val some = (m.made?.parts?.sum() ?: 0) > 0; val one = m.parts.size == 1
    fun set(parts: List<SongMix.Part>) { vm.quietMix(); vm.mix = m.with(parts) }
    if (leaving) { KeepChanges(vm, { leaving = false }) { keep -> leaving = false; if (keep) vm.finishMix() else { vm.sfx(Sfx.CLOSE); vm.closeMix() } }; return }
    // One song as it came is nothing to lose.
    fun close() { if (some && (!one || !m.parts[0].asIs || m.called != null)) { vm.sfx(Sfx.OPEN); vm.quietMix(); leaving = true } else { vm.sfx(Sfx.CLOSE); vm.closeMix() } }
    AppDialog(onDismissRequest = ::close, title = { Text("New LSDj song") },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth().clickable { vm.sfx(Sfx.OPEN); vm.quietMix(); naming = true }, verticalAlignment = Alignment.CenterVertically) { Text(tr("Name") + ": " + vm.mixName, Modifier.weight(1f), own = true, style = MaterialTheme.typography.titleMedium)
                AppIconButton("Change its name", { vm.sfx(Sfx.OPEN); vm.quietMix(); naming = true }, Modifier.size(40.dp)) { SmallIcon(Icons.Default.Edit) } }
            if (!one) Text("They play one after another.", style = MaterialTheme.typography.bodyMedium)
            Column { m.parts.forEachIndexed { i, p -> val id = "${SongMix.KEY}:$i"; val name = p.tune.name.ifBlank { tr("(no name)") }; val fits = m.made?.parts?.getOrNull(i)
                fun move(by: Int) { vm.sfx(Sfx.CLICK); set(m.parts.toMutableList().also { it.add(i + by, it.removeAt(i)) }) }
                val cut = if (p.bars > 1 || p.has.countOneBits() > 1) RowAct("Pick a part", Icons.Default.ContentCut) { vm.sfx(Sfx.OPEN); vm.quietMix(); vm.mixAt = MixStep.Cut(i) } else null
                SongRow(vm, if (one) name else "${i + 1}. $name", (if (p.whole) tr("Whole song") + " · " + SongMix.clock(p.bars * p.second) else p.span) + p.without.takeIf { it.isNotEmpty() }?.let { l -> "\n" + tr("Without ${l.joinToString { tr(it) }}") }.orEmpty(), vm.playingSong == id, { vm.hearPart(id, p) }, listOfNotNull(cut,
                    if (i > 0) RowAct("Move up", Icons.Default.KeyboardArrowUp) { move(-1) } else null, if (i < m.parts.lastIndex) RowAct("Move down", Icons.Default.KeyboardArrowDown) { move(1) } else null,
                    if (m.parts.size < SongMix.MOST) RowAct("Duplicate", Icons.Default.ContentCopy) { vm.sfx(Sfx.CLICK); set(m.parts.toMutableList().also { it.add(i + 1, p.with()) }) } else null,
                    if (!one) RowAct("Remove", Icons.Default.Delete) { vm.sfx(Sfx.CLICK); set(m.parts.filterIndexed { k, _ -> k != i }) } else null), add = cut,
                    warn = if (fits == null || fits >= p.rows) null else if (fits == 0) "No room left for this one." else "Only ${SongMix.clock(fits / 16 * p.second)} of it fits.") } }
            if (m.parts.size < SongMix.MOST) AppOutlinedButton(shape = btnShape(), border = outlineBorder(), modifier = Modifier.fillMaxWidth(), onClick = { vm.sfx(Sfx.OPEN); vm.quietMix(); vm.mixAt = MixStep.Pick() }) { GbIcon(Icons.Default.Add); Text("Add songs") }
            if (!one) { val on = vm.playingSong == SongMix.KEY
                    AppTonalButton(shape = btnShape(), modifier = Modifier.fillMaxWidth(), enabled = some, onClick = { m.made?.let { val f = LsdjSave.SongFile(vm.mixName, 0, it.song); vm.playSong(SongMix.KEY, f, listOf(SongMix.KEY to f)) } }) { GbIcon(if (on) Icons.Default.Stop else Icons.Default.PlayArrow); Text(if (on) "Stop" else "Play all") } }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) { Text("Space left in the song: ${((1 - room) * 100).toInt()}%", style = MaterialTheme.typography.bodySmall); PxProgress(room)
                if (m.short) Text("Too long for LSDj. Pick shorter parts.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
            if (m.made?.swapped == true) Text("Too many instruments for LSDj: some notes get one that's close.", style = MaterialTheme.typography.bodySmall)
            if (m.parts.any { it.tune !is HugeSong }) Text("Drum kits and other samples don't come along.", style = MaterialTheme.typography.bodySmall)
        } },
        confirmButton = { SaveToButton({ vm.finishMix() }, enabled = some) { Text("Make song") } },
        dismissButton = { AppTextButton(shape = btnShape(), onClick = ::close) { Text("Cancel") } })
}

/** Which part of a song goes in: where it begins and ends, to the bar, and how that sounds. */
@Composable
private fun CutSong(vm: CamViewModel, at: Int, was: SongMix.Part) { var p by remember(was) { mutableStateOf(was) }; val id = SongMix.CUT; val on = vm.playingSong == id
    fun set(x: SongMix.Part) { if (x.from == p.from && x.to == p.to && x.channels == p.channels) return; vm.quietMix(); p = x }
    // What's heard goes on with it or without it; one always stays.
    fun turn(c: Int) { val to = p.channels xor (1 shl c); if (to == 0) return; vm.sfx(Sfx.CLICK); set(p.with(channels = to)); if (on) vm.hearPart(id, p) }
    fun close() { vm.quietMix(); vm.mixAt = MixStep.Order }
    /** Its time, a bar earlier or later, and the slider for bigger steps. */
    @Composable fun end(label: String, bar: Int, range: IntRange, pick: (Int) -> Unit) = Column {
        Row(verticalAlignment = Alignment.CenterVertically) { Text(tr(label) + " " + SongMix.clock(bar * p.second), Modifier.weight(1f), own = true, style = MaterialTheme.typography.titleSmall)
            for (later in listOf(false, true)) AppIconButton(tr(label) + ", " + tr(if (later) "a bit later" else "a bit earlier"), { vm.sfx(Sfx.CLICK); pick(bar + if (later) 1 else -1) }, Modifier.size(40.dp), enabled = if (later) bar < range.last else bar > range.first) { SmallIcon(if (later) Icons.Default.Add else Icons.Default.Remove) } }
        AppSlider(label, bar.toFloat(), { pick(it.roundToInt()) }, Modifier.fillMaxWidth(), valueRange = range.first.toFloat()..range.last.toFloat()) }
    AppDialog(onDismissRequest = { vm.sfx(Sfx.CLOSE); close() }, title = { Text("Which part?") },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(p.tune.name.ifBlank { tr("(no name)") }, own = true, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            // Pushed past the other end, it takes that along.
            if (p.has.countOneBits() > 1) { Text("Channels", style = MaterialTheme.typography.titleSmall)
                ChipRow { CHANNELS.forEachIndexed { c, name -> if (p.has shr c and 1 != 0) PxChip(p.channels shr c and 1 != 0, { turn(c) }, { Text(name) }) } } }
            if (p.bars > 1) { end("From", p.from, 0..p.bars - 1) { set(p.with(from = it, to = maxOf(p.to, it + 1))) }
            end("Until", p.to, 1..p.bars) { set(p.with(from = minOf(p.from, it - 1), to = it)) } }
            ChipRow { AppTonalButton(shape = btnShape(), onClick = { vm.hearPart(id, p) }) { GbIcon(if (on) Icons.Default.Stop else Icons.Default.PlayArrow); Text(if (on) "Stop" else "Play this part") }
                if (p.bars > 1) AppOutlinedButton(shape = btnShape(), border = outlineBorder(), enabled = !p.whole, onClick = { vm.sfx(Sfx.CLICK); set(p.with(0, p.bars)) }) { Text("Whole song") } } } },
        confirmButton = { AppButton(shape = btnShape(), onClick = { vm.sfx(Sfx.CLICK); if (p !== was) vm.mix?.let { m -> vm.mix = m.with(m.parts.mapIndexed { i, x -> if (i == at) p else x }) }; close() }) { Text("Done") } },
        dismissButton = { AppTextButton(shape = btnShape(), onClick = { vm.sfx(Sfx.CLOSE); close() }) { Text("Back") } })
}
