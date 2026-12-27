package dev.vibribbonee.camdump

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Sell
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** Opens [p]'s tags, and says which it has. */
@Composable
internal fun TagsButton(vm: CamViewModel, p: CameraSave.Photo) {
    if (!p.inLibrary || p.deleted) return
    val has = vm.tagsOf(p)
    AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { vm.sfx(Sfx.OPEN); vm.tagging = listOf(p) }) {
        GbIcon(Icons.Default.Sell); Text(if (has.isEmpty()) "Tags…" else has.joinToString(", ").let { if (it.length > 24) it.take(23) + "…" else it }, maxLines = 1) }
}

/** The tags on [photos]: tap one to put it on all of them or take it off, or type a new one. */
@Composable
internal fun TagsDialog(vm: CamViewModel, photos: List<CameraSave.Photo>, onDone: () -> Unit) {
    var name by remember { mutableStateOf("") }
    // One taken off its last photo stays here until the window closes, to put it back on.
    var known by remember { mutableStateOf(vm.tags.keys.sortedBy { it.lowercase() }) }
    fun add() { if (name.isBlank()) return; vm.tag(photos, name, true); name = ""; known = known + vm.tags.keys.filter { it !in known } }
    // What's typed but not added yet counts too.
    fun done() { add(); vm.sfx(Sfx.CLOSE); onDone() }
    AppDialog(onDismissRequest = ::done, title = { Text(if (photos.size == 1) "Tags" else "Tags for ${photos.size} photos") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (known.isNotEmpty()) ChipRow { known.forEach { t -> val on = photos.all { t in vm.tagsOf(it) }; PxChip(on, { vm.tag(photos, t, !on) }, { Text(t) }) } }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                AppTextField(name, { name = it.take(TAG_LENGTH) }, Modifier.weight(1f), label = { Text("New tag") }, singleLine = true)
                AppTonalButton(shape = btnShape(), border = pxBorder(), enabled = name.isNotBlank(), onClick = ::add) { Text("Add") }
            }
        }
    }, confirmButton = { AppButton(shape = btnShape(), onClick = ::done) { Text("Done") } })
}
