package dev.oddgadgets.handheldstudio

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// Printing photos, and what a printer emulator sends.
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PrintDialog(vm: CamViewModel, photos: List<CameraSave.Photo>, onManage: () -> Unit, onPrinted: () -> Unit = {}, onDismiss: () -> Unit) {
    var chosen by remember { mutableStateOf(vm.printers.firstOrNull()?.id) }
    // One again every time: an old number would waste paper.
    var copies by remember { mutableIntStateOf(1) }
    var pickSize by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { vm.sfx(Sfx.OPEN) }
    ShowingPicture(vm, print = true)
    val printer = vm.printers.firstOrNull { it.id == chosen } ?: vm.printers.firstOrNull()
    val first = photos.firstOrNull()
    // Ask the printer what's loaded and select it, so the size is right without picking it by hand.
    var detecting by remember { mutableStateOf(false) }
    var detected by remember { mutableStateOf<MediaDetect.Result?>(null) }
    LaunchedEffect(printer?.id) {
        detected = null
        val p = printer ?: return@LaunchedEffect
        if (p.model == PrinterModel.EPSON) return@LaunchedEffect
        detecting = true
        val r = vm.detectMedia(p)
        detecting = false
        detected = r
        if (r?.media != null) vm.sfx(Sfx.DETECTED)
        r?.media?.let { m -> vm.printers.firstOrNull { it.id == p.id }?.takeIf { it.mediaId != m.id }?.let { vm.savePrinter(it.copy(mediaId = m.id)) } }
    }
    val preview by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, first, printer?.media, vm.printScaleTick, vm.printDarkness, vm.printGrid, vm.printFill, vm.printSmooth, vm.lookKey) {
        value = if (first == null || printer == null) null else withContext(Dispatchers.Default) { dotsBitmap(vm.printPreview(first, printer.media, vm.printTone(printer)), ThermalProfile.of(printer.model)) }
    }
    AppDialog(
        onDismissRequest = { vm.sfx(Sfx.CLOSE); onDismiss() },
        title = { Text(if (photos.size == 1) "Print ${photos[0].title}" else "Print ${photos.size} photos") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()).opensUp(vm), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (vm.printers.isEmpty()) {
                    Text("No printer yet.")
                    AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = onManage) { Text("Find printers…") }
                    return@Column
                }
                // One line per choice; the full lists only open when asked for.
                if (vm.printers.size == 1) Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(printer?.let { printerName(vm, it) } ?: "", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                    AppTextButton(shape = btnShape(), onClick = onManage) { Text("Printers…") }
                } else Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { ChipRow { vm.printers.forEach { p -> PxChip(p.id == printer?.id, { chosen = p.id }, { Text(printerName(vm, p)) }) } } }
                    AppTextButton(shape = btnShape(), onClick = onManage, contentPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp)) { Text("Printers…") }
                }
                // Not calibrated yet: where to do it, right here (each printer's card in the list has it).
                if (printer != null && vm.printTone(printer) == PrintJobs.Tone(1.0)) Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Not calibrated", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                    AppTextButton(shape = btnShape(), onClick = onManage) { Text("Calibrate…") }
                }
                if (printer != null) {
                    val d = detected
                    val epson = printer.model == PrinterModel.EPSON
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(printer.media.label, style = MaterialTheme.typography.titleSmall)
                            if (!epson) Text(
                                when {
                                    detecting -> "Checking…"
                                    d == null -> "Couldn't check"
                                    d.media?.id == printer.media.id -> "In the printer"
                                    d.media != null -> "Printer has ${d.media.label}"
                                    else -> "Printer has \"${d.reported}\""
                                },
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        AppTextButton(shape = btnShape(), onClick = { pickSize = !pickSize }) { Text(if (pickSize) "Done" else "Change") }
                    }
                    if (pickSize) ChipRow {
                        printer.model.media.forEach { m ->
                            PxChip(m.id == printer.media.id, { vm.sfx(Sfx.CLICK); vm.savePrinter(printer.copy(mediaId = m.id)); pickSize = false }, { Text(m.label) })
                        }
                    }
                    val b = preview
                    Box(Modifier.fillMaxWidth().background(Color.White).border(1.dp, MaterialTheme.colorScheme.outline).padding(8.dp), contentAlignment = Alignment.Center) {
                        if (b == null) Box(Modifier.fillMaxWidth(0.6f).height(40.dp), contentAlignment = Alignment.Center) { PxProgress(null) }
                        else ZoomImage(b, tr("Print preview. Pinch or double-tap to zoom."), Modifier.fillMaxWidth().aspectRatio(b.width.toFloat() / b.height))
                    }
                    Nudge("Copies", copies, 1..20) { vm.sfx(Sfx.CLICK); copies = it }
                    Text("Darkness", style = MaterialTheme.typography.titleSmall)
                    PxSteps("Darkness", vm.printDarkness, PrintJobs.DARKNESS_STEPS) { vm.updatePrintDarkness(it) }
                    // Smooth = the screen look in fine dots; Fill width = bigger pixels (Smooth: white sides cut); Grid = lines between pixels.
                    ChipRow {
                        PxChip(vm.printSmooth, { vm.updatePrintSmooth(!vm.printSmooth) }, { Text("Smooth") })
                        PxChip(vm.printFill, { vm.updatePrintFill(!vm.printFill) }, { Text("Fill width") })
                        if (!vm.printSmooth && (first?.takeIf { it.width > 128 }?.let { it.width to it.height } ?: vm.framedSize).let { (w, h) -> PrintJobs.gridFits(printer.media, w, h) }) PxChip(vm.printGrid, { vm.updatePrintGrid(!vm.printGrid) }, { Text("Grid") })
                    }
                    // The same effect switches as the photo viewer; the print preview above follows them.
                    if (vm.printSmooth && (!vm.lcd.enabled || !vm.lcd.crt && vm.lcd.screen in listOf(ScreenKind.DMG, ScreenKind.POCKET))) {
                        val l = vm.lcd
                        ChipRow {
                            PxChip(l.shadow > 0, { vm.updateLcd(l.copy(enabled = true, shadow = (l.shadow + 1) % 3)) },
                                { Text(listOf("No shadow", "Soft shadow", "Strong shadow")[l.shadow]) })
                            PxChip(l.boldGrid, { vm.updateLcd(l.copy(enabled = true, boldGrid = !l.boldGrid)) }, { Text("Bold grid") })
                            PxChip(l.grain, { vm.updateLcd(l.copy(enabled = true, grain = !l.grain)) }, { Text("Grain") })
                        }
                    }
                }
            }
        },
        confirmButton = {
            AppButton(shape = btnShape(), enabled = printer != null && vm.busy == null, onClick = { printer?.let { vm.print(photos, it, copies) }; onPrinted(); onDismiss() }) { Text((photos.size * copies).let { if (it > 1) "Print $it" else "Print" }) }
        },
        dismissButton = { AppTextButton(shape = btnShape(), onClick = { vm.sfx(Sfx.CLOSE); onDismiss() }) { Text("Cancel") } },
    )
}

/** The model without its maker ("QL-710W"), with how it's reached when there are two of the same. */
private fun printerName(vm: CamViewModel, p: SavedPrinter): String = p.model.short.let { n -> when {
    vm.printers.count { it.model == p.model } <= 1 -> n
    p.isUsb -> "$n (USB)"
    else -> "$n (${p.serviceName ?: p.host})"
} }

internal fun dotsBitmap(d: Dots, profile: ThermalProfile): androidx.compose.ui.graphics.ImageBitmap {
    // As it comes out on thermal paper (dot gain, blotchy dark areas, deep grey ink), not plain black and white.
    val px = PrintJobs.thermalLook(d, profile)
    return android.graphics.Bitmap.createBitmap(px, d.w, d.h, android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap()
}

/**
 * Pictures from a printer emulator: a microcontroller the Game Boy prints to over the link cable, passing them on
 * over USB. Listens while open; or opens a log saved from one.
 */
@Composable
internal fun PrinterAdapterDialog(vm: CamViewModel, onDismiss: () -> Unit) {
    val openLog = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri -> uri?.let { vm.importPrinterLog(it) } }
    AppDialog(
        onDismissRequest = onDismiss,
        title = { Text("From printer") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (vm.printerListening) "Listening. Print from the Game Boy." else "A Game Boy Printer emulator on USB.",
                    style = MaterialTheme.typography.bodyMedium)
                if (vm.printerReceived > 0) Text(if (vm.printerReceived == 1) "1 picture in the library." else "${vm.printerReceived} pictures in the library.",
                    style = MaterialTheme.typography.bodyMedium)
                vm.printerLast?.let { PaperFeed(vm, it, vm.printerReceived) }
                if (vm.printerListening) PxProgress(null)
                AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { openLog.launch("text/*") }) {
                    GbIcon(Icons.Default.FolderOpen); Text("Open a log…")
                }
            }
        },
        confirmButton = {
            if (vm.printerListening) AppButton(shape = btnShape(), onClick = { vm.stopPrinter() }) { GbIcon(Icons.Default.Stop); Text("Stop") }
            else AppButton(shape = btnShape(), onClick = { vm.listenPrinter() }) { GbIcon(Icons.Default.Usb); Text("Listen") }
        },
        dismissButton = { AppTextButton(shape = btnShape(), onClick = onDismiss) { Text("Close") } },
    )
}
