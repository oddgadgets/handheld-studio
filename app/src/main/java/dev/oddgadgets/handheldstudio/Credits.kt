package dev.oddgadgets.handheldstudio

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp

/** Whose work Handheld Studio builds on: shown in Settings → Version & backup, and named in the README (CreditsTest checks both). */
internal class Credit(val name: String, val by: String, val what: String, val link: String, /** One of [LICENSES], or none: notes and ideas, no code. */ val license: String? = null)

internal val CREDITS = listOf(
    Credit("FlashGBX", "Lesserkuma", "Reading and writing cartridges, the save's layout, palettes, a frame", "https://github.com/Lesserkuma/FlashGBX", "GPL-3.0"),
    Credit("SameBoy", "Lior Halphon", "The Game Boy's sound chip", "https://github.com/LIJI32/SameBoy", "MIT"),
    Credit("gbsplay", "Tobias Diedrich, Christian Garbs", "How GBS files work", "https://github.com/mmitch/gbsplay"),
    Credit("hUGETracker, hUGEDriver", "SuperDisk", "hUGETracker songs, and how they play", "https://github.com/SuperDisk/hUGETracker"),
    Credit("Trackerboy", "stoneface", "Trackerboy songs, and how they play", "https://github.com/stoneface86/trackerboy", "MIT"),
    Credit("Furnace", "tildearrow and contributors", "Furnace songs, and how they play", "https://github.com/tildearrow/furnace", "GPL-3.0"),
    Credit("Carillon", "Aleksi Eeben", "How Carillon's player is called", "https://gbdev.gg8.se/files/musictools/Aleksi%20Eeben/"),
    Credit("nanoloop", "Oliver Wittchow", "How nanoloop keeps its music", "https://www.nanoloop.com"),
    Credit("ezgb", "lukesau", "How an EZ-Flash Junior reads its SD card", "https://github.com/lukesau/ezgb"),
    Credit("pocket-sync", "neil-morrison44", "What an Analogue Pocket keeps on its card", "https://github.com/neil-morrison44/pocket-sync"),
    Credit("VGM", "The vgmrips community", "How VGM files work", "https://vgmrips.net/wiki/VGM_Specification"),
    Credit("liblsdj", "Stijn Frishert", "LSDj songs", "https://github.com/stijnfrishert/libLSDJ", "MIT"),
    Credit("LSDPatcher", "Johan Kotlinski, Florian Dormont", "LSDj sample kits", "https://github.com/jkotlinski/lsdpatch", "MIT"),
    Credit("Arduinoboy", "Timothy Lamb (trash80)", "How MIDI goes into LSDj", "https://github.com/trash80/Arduinoboy"),
    Credit("usb-serial-for-android", "Mike Wakerly, Kai Morich", "Talking to the reader", "https://github.com/mik3y/usb-serial-for-android", "MIT"),
    Credit("brother_ql", "Philipp Klaus", "Brother label printers", "https://github.com/pklaus/brother_ql", "GPL-3.0"),
    Credit("ptouch", "Nicolai Buchwitz", "Brother tape printers", "https://pypi.org/project/ptouch/", "LGPL-2.1"),
    Credit("jCIFS", "The jCIFS project", "A New 3DS over Wi-Fi", "https://www.jcifs.org", "LGPL-2.1"),
    Credit("gb-printer-web", "Andreas Hahn", "Names and comments in the save", "https://github.com/HerrZatacke/gb-printer-web", "MIT"),
    Credit("Raphaël Boichot", "", "Research on the camera's save", "https://github.com/Raphael-Boichot"),
    Credit("HertzDevil, B00daW, Jangler, ansbaradigeidfran", "", "Research on Mario Paint's save", "https://hackaday.io/project/192149-snes-mario-paint-art-extractor"),
    Credit("Fullsnes, ares", "Martin Korth, Near", "How the Super Nintendo's sound chip works", "https://problemkaputt.de/fullsnes.htm"),
    Credit("Harlequin", "", "The Game Boy screen look", "https://github.com/libretro/glsl-shaders", "GPL-3.0"),
    Credit("AdvanceMAME", "Andrea Mazzoleni", "Smooth pixels (Scale2x)", "https://www.scale2x.it"),
    Credit("AndroidX, Compose, Material icons", "Google", "The app's building blocks", "https://developer.android.com/jetpack", "Apache-2.0"),
)
internal val LICENSES = listOf("GPL-3.0", "MIT", "LGPL-2.1", "Apache-2.0")

@Composable
fun CreditsDialog(vm: CamViewModel, onDismiss: () -> Unit) {
    val links = LocalUriHandler.current; val ctx = LocalContext.current
    // The licence being read; null = the list.
    var reading by remember { mutableStateOf<String?>(null) }
    val text = remember(reading) { reading?.let { n -> ctx.assets.open("licenses/$n.txt").bufferedReader().use { it.readText() }.trim('\n').split(Regex("\n\\s*\n")) } }
    AppDialog(onDismissRequest = { if (reading != null) reading = null else onDismiss() }, title = { Text(reading ?: "Credits") }, text = {
        if (text != null) LazyColumn(Modifier.heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            // Its own line breaks were made for a wide page; a list of notices keeps them.
            items(text.size) { i -> Text(text[i].lines().let { l -> l.joinToString(if (l.all { "Copyright" in it }) "\n" else " ") { it.trim() } }, style = MaterialTheme.typography.bodySmall) }
        } else Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
            for (c in CREDITS) Column(Modifier.fillMaxWidth().clickable { vm.sfx(Sfx.CLICK); links.openUri(c.link) }.padding(vertical = 6.dp)) {
                Text(c.name, style = MaterialTheme.typography.titleSmall)
                Text(c.what, style = MaterialTheme.typography.bodySmall)
                val who = listOfNotNull(c.by.ifEmpty { null }, c.license).joinToString(" · ")
                if (who.isNotEmpty()) Text(who, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text("Licenses", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleSmall)
            ChipRow { LICENSES.forEach { l -> AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { vm.sfx(Sfx.CLICK); reading = l }) { Text(l) } } }
        }
    }, confirmButton = { AppTextButton(shape = btnShape(), onClick = { if (reading != null) { vm.sfx(Sfx.CLICK); reading = null } else onDismiss() }) { Text(if (reading != null) "Back" else "Close") } })
}
