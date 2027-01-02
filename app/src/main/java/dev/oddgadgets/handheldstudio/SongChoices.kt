package dev.oddgadgets.handheldstudio

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Brush
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Piano
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material.icons.filled.SdCard
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.VideogameAsset
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp

/** Which of the Songs page's two questions is up. */
internal enum class Choosing { MAKE, ADD }

/** On a button that's one of a list: what it is, and in a few words what that's for. */
@Composable
internal fun RowScope.ChoiceText(icon: ImageVector, what: String, about: String? = null) {
    // Beside the name: in the pixel looks on its line (the words under it can run to three), elsewhere a list's own size, in the middle.
    Box(Modifier.align(if (LocalGbLook.current) Alignment.Top else Alignment.CenterVertically).then(if (LocalGbLook.current) Modifier.padding(end = 8.dp) else Modifier.width(34.dp)), contentAlignment = Alignment.TopStart) {
        if (LocalGbLook.current) GbIcon(icon, gap = false) else if (LocalPlayerLook.current) PlayerLook.Icon(icon, 24.dp) else androidx.compose.material3.Icon(icon, null, Modifier.size(24.dp)) }
    Column(Modifier.weight(1f)) { Text(if (LocalGbLook.current) tr(what).replace("…", "...") else tr(what), style = MaterialTheme.typography.titleSmall, own = true); if (about != null) Text(about, style = MaterialTheme.typography.bodySmall) } }

@Composable
private fun Choices(vm: CamViewModel, title: String, onClose: () -> Unit, content: @Composable () -> Unit) =
    AppDialog(onDismissRequest = { vm.sfx(Sfx.CLOSE); onClose() }, title = { Text(title) }, text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() } },
        confirmButton = { AppTextButton(shape = btnShape(), onClick = { vm.sfx(Sfx.CLOSE); onClose() }) { Text("Cancel") } })
@Composable
private fun Choice(icon: ImageVector, what: String, about: String, enabled: Boolean = true, onClick: () -> Unit) =
    AppOutlinedButton(shape = btnShape(), border = outlineBorder(), modifier = Modifier.fillMaxWidth(), enabled = enabled, onClick = onClick) { ChoiceText(icon, what, about) }

/** Every way to make a song, for somebody who knows none of them. */
@Composable
internal fun MakeMusic(vm: CamViewModel, onKeys: () -> Unit, onClose: () -> Unit) = Choices(vm, "Make music", onClose) {
    // Easiest first; what needs more (a keyboard, LSDj) after. Works for everybody ([OwnSounds]).
    Choice(Icons.Default.Brush, "Mario Paint song", "Put notes on a sheet, easy to begin with") { onClose(); vm.editSong() }
    Choice(Icons.Default.Sync, "Remix or join songs", "Put songs together, whole or in parts") { onClose(); vm.startMix() }
    Choice(Icons.Default.VideogameAsset, "LSDj song", "A whole studio on a Game Boy, takes some learning") { onClose(); vm.newInLsdj() }
    Choice(Icons.Default.GraphicEq, "LSDj drum kits", "Your own sounds, to use in LSDj") { onClose(); vm.openKits() }
    Choice(Icons.Default.Piano, "MIDI keyboard", "Plug one in, play and record your ideas") { onClose(); vm.sfx(Sfx.OPEN); onKeys() }
}

/** Everywhere songs can come from. */
@Composable
internal fun AddFrom(vm: CamViewModel, onFile: () -> Unit, onCard: () -> Unit, onSave: () -> Unit, onClose: () -> Unit) = Choices(vm, "Add songs from", onClose) {
    Choice(Icons.Default.FolderOpen, "This phone", "GBS, MIDI, LSDj and more, or a zip") { onClose(); vm.sfx(Sfx.CLICK); onFile() }
    Choice(Icons.Default.VideogameAsset, "Cartridge", if (vm.readerPresent) "LSDj or Carillon in the reader" else "Plug in the reader first", vm.readerPresent) { onClose(); vm.readSongs() }
    Choice(Icons.Default.SdCard, if (vm.cardTree == null) "SD card…" else "Other SD card…", "The one from a flash cart") { onClose(); vm.sfx(Sfx.CLICK); onCard() }
    Choice(Icons.Default.SaveAlt, "LSDj save", "Open a .sav to see and change its songs") { onClose(); vm.sfx(Sfx.CLICK); onSave() }
}
