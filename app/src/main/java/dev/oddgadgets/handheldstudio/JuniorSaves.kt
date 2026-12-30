package dev.oddgadgets.handheldstudio

import android.net.Uri
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.VideogameAsset
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The saves on the SD card of the EZ-Flash Junior in the reader ([JuniorCard]): LSDj's and the camera's, listed to open one. */
fun CamViewModel.lookOnJunior() {
    if (!readerPresent) { sfx(Sfx.WARNING); message = "Plug in the reader first."; return }
    runOp("Looking on the SD card…", onFile = false) { cart ->
        val found = CardSaves.find((cart as CameraCart).juniorCard()) { d, t -> progress = d.toFloat() / t }
        if (found.isEmpty()) { sfx(Sfx.WARNING); message = "No LSDj or camera saves there." } else { sfx(Sfx.OPEN); juniorSaves = found }
    }
}

/** One of them copied off the card, and that copy opened like any backup: nothing on the card changes. */
internal fun CamViewModel.openFromJunior(f: CardSaves.Found) {
    juniorSaves = null; var copy: Uri? = null
    if (!readerPresent) { sfx(Sfx.WARNING); message = "Plug in the reader first."; return }
    runOp("Copying the save…", onDone = { copy?.let(::openSaveFile) }, onFile = false) { cart ->
        // Looked up again: it can be another card by now.
        val card = (cart as CameraCart).juniorCard()
        val now = CardSaves.find(card).firstOrNull { it.name == f.name && it.camera == f.camera } ?: throw java.io.IOException("That save isn't on the card anymore.")
        val data = card.read(now.file) { d, t -> progress = d.toFloat() / t }
        copy = withContext(Dispatchers.IO) { Storage.saveDownload(ctx, data, GameSaves.fileName(f.name, Storage.stamp()), "Saves") }
        message = "Saved to Download/Handheld Studio/Saves."
    }
}

@Composable
internal fun JuniorSavesDialog(vm: CamViewModel, found: List<CardSaves.Found>) {
    fun close() { vm.sfx(Sfx.CLOSE); vm.juniorSaves = null }
    AppDialog(onDismissRequest = ::close, title = { Text("On the SD card") },
        text = { Column { Text("Opens a copy. The card stays as it is.", style = MaterialTheme.typography.bodySmall)
            LazyColumn(Modifier.padding(top = 4.dp).heightIn(max = 420.dp)) { items(found, key = { it.file.name }) { f ->
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    GbIcon(if (f.camera) Icons.Default.PhotoCamera else Icons.Default.VideogameAsset)
                    Column(Modifier.weight(1f).padding(end = 6.dp)) {
                        Text(f.name, own = true, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(if (f.camera) "Game Boy Camera" else LsdjSave.PROGRAM, style = MaterialTheme.typography.bodySmall)
                    }
                    AppTonalButton(shape = btnShape(), enabled = vm.busy == null, onClick = { vm.sfx(Sfx.CLICK); vm.openFromJunior(f) }) { Text("Open") }
                } } } } },
        confirmButton = { AppTextButton(shape = btnShape(), onClick = ::close) { Text("Close") } })
}
