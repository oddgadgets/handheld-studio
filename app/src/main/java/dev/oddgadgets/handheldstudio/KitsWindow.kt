package dev.oddgadgets.handheldstudio

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.SdCard
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.VideogameAsset
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** The sample kits in the LSDj game file: the list, then one kit's samples. */
@Composable
internal fun KitsWindow(vm: CamViewModel) {
    val kits = vm.kits ?: return
    val context = LocalContext.current; val scope = rememberCoroutineScope()
    var half by remember { mutableStateOf(false) }
    // What's being renamed: its name now, how long it can be, and what to do with the new one.
    var naming by remember { mutableStateOf<Triple<String, Int, (String) -> Unit>?>(null) }
    val kit = vm.kitOpen?.let { kits.getOrNull(it) }
    val add = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { u -> vm.kitOpen?.let { vm.addSamples(it, u, half) } }
    val newer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u -> if (u != null) vm.moveLsdj(u) }
    val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (!ok) { vm.sfx(Sfx.ERROR); vm.kitsSay = "Needs microphone permission." } else vm.kitOpen?.let { vm.recordSample(it, half) } }
    fun record(slot: Int) = if (androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED) vm.recordSample(slot, half) else askMic.launch(android.Manifest.permission.RECORD_AUDIO)
    // Another app in front, or the screen off: the phone gives it silence then.
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_STOP) { vm.dropMic() }
    // Back in the list at the kit just looked at: a new one is at the end.
    val list = androidx.compose.foundation.lazy.rememberLazyListState(); var last by remember { mutableStateOf<Int?>(null) }
    androidx.compose.runtime.LaunchedEffect(vm.kitOpen) { val o = vm.kitOpen; if (o != null) last = o else last?.let { l -> kits.filter { !it.empty }.indexOfFirst { it.slot == l }.takeIf { it > 0 }?.let { list.scrollToItem(it - 1) } } }
    fun back() { if (vm.kitOpen != null) { vm.sfx(Sfx.CLOSE); vm.dropMic(); vm.stopSample(); vm.kitsSay = null; vm.kitOpen = null } else vm.closeKits() }
    fun secs(steps: Int) = "%.2f s".format(Words.locale, steps / (LsdjKits.RATE / if (half) 2f else 1f))
    val idle = vm.kitsBusy == null
    AppDialog(onDismissRequest = ::back, title = { Text(if (kit != null) kit.name.ifBlank { "Kit" } else "Sample kits") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (kit == null) {
                ChipRow {
                    AppTonalButton(shape = btnShape(), border = pxBorder(), enabled = idle, onClick = { vm.newKit() }) { GbIcon(Icons.Default.Add); Text("New kit") }
                    AppOutlinedButton(shape = btnShape(), border = outlineBorder(), enabled = idle, onClick = { vm.sfx(Sfx.CLICK); newer.launch(arrayOf("*/*")) }) { GbIcon(Icons.Default.VideogameAsset); Text("Newer LSDj…") }
                    if (vm.kitsChanged && vm.cardRoms.isNotEmpty()) SaveToButton(enabled = idle, onClick = { vm.sfx(Sfx.CLICK); vm.lsdjToCard() }) { GbIcon(Icons.Default.SdCard); Text("Put on SD card") }
                    if (vm.kitsChanged) AppOutlinedButton(shape = btnShape(), border = outlineBorder(), enabled = idle, onClick = { vm.sfx(Sfx.CLICK); scope.launch { vm.shareLsdj()?.let { shareUris(context, arrayListOf(it), "application/octet-stream") } } }) { GbIcon(Icons.Default.Share); Text("Share") }
                }
                Say(vm, vm.lsdjRomName.orEmpty())
                LazyColumn(Modifier.weight(1f, fill = false), list) { items(kits.filter { !it.empty }, key = { it.slot }) { k ->
                    Column(Modifier.fillMaxWidth().clickable { vm.sfx(Sfx.OPEN); vm.kitsSay = null; vm.kitOpen = k.slot }.padding(vertical = 8.dp)) {
                        Text(k.name.ifBlank { "(no name)" }, style = MaterialTheme.typography.titleMedium, maxLines = 1)
                        Text((if (k.samples.size == 1) "1 sample" else "${k.samples.size} samples") + vm.kitSongs[k.slot]?.let { l -> ", in " + l.take(3).joinToString(", ") + if (l.size > 3) "…" else "" }.orEmpty(), style = MaterialTheme.typography.bodySmall)
                    }
                    HorizontalDivider()
                } }
            } else {
                ChipRow {
                    AppTonalButton(shape = btnShape(), border = pxBorder(), enabled = idle && !kit.full, onClick = { vm.sfx(Sfx.CLICK); add.launch(arrayOf("audio/*", "video/*", "application/ogg")) }) { GbIcon(Icons.Default.Add); Text("Add samples…") }
                    if (vm.micOn) AppTonalButton(shape = btnShape(), border = pxBorder(), onClick = { vm.stopMic() }) { GbIcon(Icons.Default.Stop); Text("Stop") }
                    else AppOutlinedButton(shape = btnShape(), border = outlineBorder(), enabled = idle && !kit.full, onClick = { record(kit.slot) }) { GbIcon(Icons.Default.Mic); Text("Record") }
                    AppOutlinedButton(shape = btnShape(), border = outlineBorder(), enabled = idle, onClick = { vm.sfx(Sfx.CLICK); naming = Triple(kit.name, LsdjKits.NAME) { n -> vm.changeKit(kit.named(n)) } }) { GbIcon(Icons.Default.Edit); Text("Rename") }
                    AppOutlinedButton(shape = btnShape(), border = outlineBorder(), enabled = idle, onClick = { vm.stopSample(); vm.emptyKit(kit.slot) }) { GbIcon(Icons.Default.Delete); Text("Delete kit") }
                }
                ChipRow { PxChip(!half, { vm.sfx(Sfx.CLICK); half = false }, { Text("Normal") }); PxChip(half, { vm.sfx(Sfx.CLICK); half = true }, { Text("Half speed") }) }
                Say(vm, if (half) "Twice the room. Set SPEED to 0.5X in LSDj too." else "${secs(kit.free * 2)} free")
                PxProgress(1f - kit.free / LsdjKits.ROOM.toFloat())
                LazyColumn(Modifier.weight(1f, fill = false)) {
                    if (kit.samples.isEmpty()) item { Text("No samples yet.", style = MaterialTheme.typography.bodyMedium) }
                    itemsIndexed(kit.samples) { i, s ->
                        SongRow(vm, s.name.ifBlank { "(no name)" }, secs(s.steps.size), false, { vm.playSample(s, half) }, if (!idle) emptyList() else listOf(
                            RowAct("Rename", Icons.Default.Edit) { vm.sfx(Sfx.CLICK); naming = Triple(s.name, LsdjKits.SAMPLE_NAME) { n -> vm.changeKit(kit.with(i, s.named(n))) } },
                            RowAct("Delete", Icons.Default.Delete) { vm.stopSample(); vm.changeKit(kit.without(i), Sfx.DELETED) }))
                    }
                }
            }
        }
    }, confirmButton = { Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (vm.kitsBefore.isNotEmpty()) AppTextButton(shape = btnShape(), enabled = idle, onClick = { vm.stopSample(); vm.undoKits() }) { Text("Undo") }
        if (kit == null) SaveToButton(enabled = idle && vm.kitsChanged, onClick = { vm.saveLsdj() }) { Text("Save") } }
    }, dismissButton = { AppTextButton(shape = btnShape(), onClick = ::back) { Text(if (kit != null) "Back" else "Close") } })
    naming?.let { (old, most, done) -> NameDialog(old, most, onDone = { naming = null; done(it) }) { vm.sfx(Sfx.CLOSE); naming = null } }
}

/** What's going on, or came of it; else [what]. Always there, so nothing moves. */
@Composable private fun Say(vm: CamViewModel, what: String) = Text(vm.kitsBusy ?: vm.kitsSay ?: what, style = MaterialTheme.typography.bodySmall)

/** A new name: of what LSDj can write (capitals and numbers, [most] of them), or any when that's null. */
@Composable
internal fun NameDialog(old: String, most: Int?, /** What it does, on its title and button; for something new [old] is only an idea. */ does: String = "Rename", new: Boolean = false, onDone: (String) -> Unit, onClose: () -> Unit) {
    var name by remember(old) { mutableStateOf(old) }
    AppDialog(onDismissRequest = onClose, title = { Text(does) },
        text = { AppTextField(name, { t -> name = if (most == null) t.replace('\n', ' ').take(40) else t.uppercase().filter { it in 'A'..'Z' || it in '0'..'9' || it == ' ' }.take(most) }, Modifier.fillMaxWidth()) },
        confirmButton = { AppButton(shape = btnShape(), enabled = name.isNotBlank() && (new || name.trim() != old), onClick = { onDone(name.trim()) }) { Text(does) } },
        dismissButton = { AppTextButton(shape = btnShape(), onClick = onClose) { Text("Cancel") } })
}
