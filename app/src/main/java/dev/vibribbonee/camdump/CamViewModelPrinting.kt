package dev.vibribbonee.camdump

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.viewModelScope
import dev.vibribbonee.camdump.CamViewModel.Companion.PRINT_GRAYS
import dev.vibribbonee.camdump.CamViewModel.StripSeen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// [CamViewModel], part of it by subject: printing, and printer emulators. What it remembers stays in the class.

internal fun CamViewModel.printerLog() = PrinterLog { w, h, px ->
    val p = CameraSave.Photo(97, -1, w, h, px, deleted = false, empty = false, label = "Printer")
    runCatching { Library.add(ctx, p, System.currentTimeMillis() + printerReceived) }
    viewModelScope.launch(Dispatchers.Main) {
        printerReceived++; printerLast = p; if (!extrasOn) sfx(Sfx.SAVED)
        library = withContext(Dispatchers.IO) { Library.load(ctx) }
    }
}

fun CamViewModel.listenPrinter() {
    if (printerListening) return
    printerReceived = 0; printerLast = null; printerListening = true; sfx(Sfx.CLICK)
    printerJob = viewModelScope.launch {
        try {
            val port = usb.openSerial(PrinterLog.BAUD)
            val log = printerLog()
            try {
                withContext(Dispatchers.IO) {
                    val buf = ByteArray(4096); val line = StringBuilder()
                    while (kotlinx.coroutines.currentCoroutineContext().isActive) {
                        val n = port.read(buf, 200)
                        for (k in 0 until n) {
                            val c = buf[k].toInt().toChar()
                            if (c == '\n' || c == '\r') { if (line.isNotEmpty()) { log.line(line.toString()); line.clear() } }
                            else if (line.length < 20000) line.append(c)
                        }
                    }
                }
            } finally {
                // Tiles still waiting for the end of their picture come out when you stop listening.
                withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { runCatching { log.flush() }; runCatching { port.close() } }
            }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e
        } catch (e: Exception) { sfx(Sfx.ERROR); message = e.message
        } finally { printerListening = false }
    }
}
fun CamViewModel.stopPrinter() { printerJob?.cancel(); printerJob = null; printerListening = false }

/** A text log from a printer emulator (saved from a serial monitor). */
fun CamViewModel.importPrinterLog(uri: Uri) = viewModelScope.launch {
    printerReceived = 0; printerLast = null
    try {
        withContext(Dispatchers.IO) {
            val log = printerLog()
            ctx.contentResolver.openInputStream(uri)!!.bufferedReader().useLines { lines -> lines.forEach(log::line) }
            log.flush()
        }
        kotlinx.coroutines.delay(100)
        if (printerReceived == 0) { sfx(Sfx.ERROR); message = "No pictures in that file." }
    } catch (e: Exception) { sfx(Sfx.ERROR); message = e.message }
}

internal fun CamViewModel.storePrinters(list: List<SavedPrinter>) {
    printers = list
    prefs.edit().putString("printers", list.joinToString("\n") { it.encode() }).apply()
}

/** [p] as it is now, where it was on the list. */
fun CamViewModel.savePrinter(p: SavedPrinter) = storePrinters(if (printers.any { it.id == p.id }) printers.map { if (it.id == p.id) p else it } else printers + p)
/** Takes [p] off the list; returns where it was, for [putBackPrinter]. */
fun CamViewModel.removePrinter(p: SavedPrinter): Int { val at = printers.indexOfFirst { it.id == p.id }; sfx(Sfx.DELETED); storePrinters(printers.filter { it.id != p.id }); return at }
/** Undoing a Remove: the same printer (its calibration with it) back where it was, unless it's been added again. */
fun CamViewModel.putBackPrinter(p: SavedPrinter, at: Int) {
    if (printers.any { it.id == p.id || it.samePlace(p) }) return
    sfx(Sfx.OPEN); storePrinters(printers.toMutableList().apply { add(at.coerceIn(0, size), p) })
}
/** Adding a printer by hand (not the quiet updates when it moves or its roll is detected). */
fun CamViewModel.addPrinter(p: SavedPrinter) { sfx(Sfx.SAVED); storePrinters(printers.filter { it.id != p.id && !it.samePlace(p) } + p) }

fun CamViewModel.startDiscovery() {
    if (discoverJob?.isActive == true) return
    found.clear()
    discovering = true
    discoverJob = viewModelScope.launch {
        try { runCatching {
            kotlinx.coroutines.withTimeoutOrNull(20_000) {
                PrinterNet.discover(ctx).collect { f ->
                    if (found.none { it.serviceName == f.serviceName }) found.add(f)
                    // A saved printer seen at a new address: remember the new one.
                    printers.firstOrNull { it.serviceName == f.serviceName && (it.host != f.host || it.port != f.port) }
                        ?.let { savePrinter(it.copy(host = f.host, port = f.port)) }
                }
            }
        } } finally { discovering = false }
    }
}

fun CamViewModel.stopDiscovery() { discoverJob?.cancel(); discoverJob = null; discovering = false }

fun CamViewModel.printSource(photo: CameraSave.Photo): Bitmap =
    // Smooth: the picked screen look (Game Boy when off) drawn bigger than the label, in greys, finely dithered.
    // No edge shade: it is the casing's shadow on the screen, and on paper it greys the border so it can't be cropped.
    if (printSmooth) framed(photo, PRINT_GRAYS, SMOOTH_PRINT_SCALE, if (lcd.enabled) lcd.copy(bezel = false) else lcd.copy(enabled = true, bezel = false, crt = false, screen = ScreenKind.DMG))
        .let { b -> IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height); ConsoleScreens.greys(it) }
            .let { Bitmap.createBitmap(it, b.width, b.height, Bitmap.Config.ARGB_8888) } }
    else framed(photo, PRINT_GRAYS)

/** Asks the printer which roll or tape is loaded; null if it can't be asked or doesn't answer. */
suspend fun CamViewModel.detectMedia(p: SavedPrinter): MediaDetect.Result? = withContext(Dispatchers.IO) {
    runCatching {
        when {
            p.model == PrinterModel.EPSON -> null
            p.isUsb -> UsbPrinter.status(ctx, p.serviceName!!)?.let { MediaDetect.fromStatus(it, p.model) }
            else -> MediaDetect.overNetwork(PrinterNet.locate(ctx, p).first, p.model)
        }
    }.getOrNull()
}

fun CamViewModel.updatePrintSmooth(on: Boolean) { printSmooth = on; prefs.edit().putBoolean("printSmooth", on).apply() }
fun CamViewModel.updatePrintFill(on: Boolean) { printFill = on; prefs.edit().putBoolean("printFill", on).apply() }
fun CamViewModel.updatePrintGrid(on: Boolean) { printGrid = on; prefs.edit().putBoolean("printGrid", on).apply() }
fun CamViewModel.updatePrintDarkness(v: Int) { printDarkness = v.coerceIn(1, PrintJobs.DARKNESS_STEPS); prefs.edit().putInt("printDarkness", printDarkness).apply() }

/** A printer's calibration for the paper or tape it has (Calibrate in the print dialog), 1 = as built. */
fun CamViewModel.printTone(p: SavedPrinter): PrintJobs.Tone = prefs.getFloat(scaleKey(p), 1f).let { PrintJobs.Tone(prefs.getFloat(scaleKey(p) + ":light", it).toDouble(), it.toDouble()) }
// Each speed darkens the paper differently, so another speed than its usual one has its own.
internal fun CamViewModel.scaleKey(p: SavedPrinter) = "printScale:${p.id}:${p.mediaId}" + printSpeed(p).let { if (it == p.model.speeds.firstOrNull() || p.model.speeds.isEmpty()) "" else ":${it.name}" }
/** How fast GBCam's own prints come out of [p]. */
fun CamViewModel.printSpeed(p: SavedPrinter): PrintSpeed = PrintSpeed.entries.getOrNull(prefs.getInt("printSpeed:${p.id}", -1))?.takeIf { it in p.model.speeds }
    ?: p.model.speeds.firstOrNull() ?: PrintSpeed.NORMAL
fun CamViewModel.pickPrintSpeed(p: SavedPrinter, s: PrintSpeed) { prefs.edit().putInt("printSpeed:${p.id}", s.ordinal).apply(); printScaleTick++; sfx(Sfx.CLICK) }
fun CamViewModel.setPrintTone(p: SavedPrinter, t: PrintJobs.Tone) {
    prefs.edit().putFloat(scaleKey(p), t.dark.toFloat()).putFloat(scaleKey(p) + ":light", t.light.toFloat()).apply(); printScaleTick++
    updatePrintDarkness(PrintJobs.DARKNESS_DEFAULT)
}

fun CamViewModel.printPreview(photo: CameraSave.Photo, media: PrintMedia, tone: PrintJobs.Tone = PrintJobs.Tone(1.0)): Dots {
    val b = printSource(photo)
    val px = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
    if (printSmooth) {
        PrintJobs.cleanWhites(px)
        // Fine dots can scale to any size, so filling the width is just cropping the empty white at the sides.
        if (printFill) {
            val (c, cw) = PrintJobs.cropWhiteSides(px, b.width, b.height)
            return PrintJobs.layout(c, cw, b.height, media, printDarkness, false, false, tone)
        }
    }
    return PrintJobs.layout(px, b.width, b.height, media, printDarkness, printGrid && !printSmooth, printFill && !printSmooth, tone)
}

/** [copies] of each photo, one after the other. */
fun CamViewModel.print(photos: List<CameraSave.Photo>, printer: SavedPrinter, copies: Int = 1) = viewModelScope.launch {
    if (photos.isEmpty()) return@launch
    busy = "Printing…"; progress = null
    var show: kotlinx.coroutines.Job? = null
    try {
        val (host, port) = if (printer.isUsb) printer.host to printer.port else PrinterNet.locate(ctx, printer)
        if (host != printer.host || port != printer.port) savePrinter(printer.copy(host = host, port = port))
        // The paper comes out while the photos go to the printer, not after.
        show = launch { playPrint(photos.flatMap { p -> List(copies) { p } }) }
        val media = printer.media
        photos.forEachIndexed { i, p ->
            val job = withContext(Dispatchers.Default) { PrintJobs.job(printPreview(p, media, printTone(printer)), media, printSpeed(printer)) }
            repeat(copies) { n ->
                if (printer.isUsb) UsbPrinter.send(ctx, printer.serviceName!!, job) else PrinterNet.send(host, port, job)
                if (photos.size * copies > 1) progress = (i * copies + n + 1f) / (photos.size * copies)
            }
        }
        busy = null; progress = null
        show.join()
        val times = if (copies > 1) " ×$copies" else ""
        message = if (photos.size == 1) "Sent ${photos[0].title}$times to the ${printer.model.label}." else "Sent ${photos.size} photos$times to the ${printer.model.label}."
    } catch (e: java.net.SocketTimeoutException) {
        show?.cancel()
        sfx(Sfx.ERROR); message = "The ${printer.model.label} didn't answer."
    } catch (e: java.io.IOException) {
        show?.cancel()
        sfx(Sfx.ERROR); message = "Couldn't reach the ${printer.model.label}: ${e.message}"
    } catch (e: kotlinx.coroutines.CancellationException) { show?.cancel(); throw e
    } catch (e: Exception) {
        show?.cancel()
        sfx(Sfx.ERROR); message = "Printing failed: ${e.message ?: e.toString()}"
    } finally { busy = null; progress = null }
}

/** Prints a strip with a row per scale in [scales], to pick the one that shows all four shades best. */
fun CamViewModel.printCalibration(printer: SavedPrinter, scales: List<Double> = PrintJobs.CALIBRATE_FIRST) = viewModelScope.launch {
    busy = "Printing…"; progress = null
    try {
        val (host, port) = if (printer.isUsb) printer.host to printer.port else PrinterNet.locate(ctx, printer)
        val job = withContext(Dispatchers.Default) { PrintJobs.job(PrintJobs.calibration(printer.media, scales), printer.media, printSpeed(printer)) }
        if (printer.isUsb) UsbPrinter.send(ctx, printer.serviceName!!, job) else PrinterNet.send(host, port, job)
        sfx(Sfx.PRINT); stripSeen = null
        prefs.edit().putString(stripKey(printer), scales.joinToString(" ")).apply(); printScaleTick++
    } catch (e: Exception) {
        sfx(Sfx.ERROR); message = "Couldn't reach the ${printer.model.label}: ${e.message ?: e.toString()}"
    } finally { busy = null }
}
internal fun CamViewModel.stripKey(p: SavedPrinter) = scaleKey(p).replaceFirst("printScale", "printStrip")
/** The rows of the strip printed last for [p] with this paper and speed; kept, so it can be looked at later. */
fun CamViewModel.lastStrip(p: SavedPrinter): List<Double>? = prefs.getString(stripKey(p), null)?.split(" ")?.mapNotNull { it.toDoubleOrNull() }?.takeIf { it.size == PrintJobs.DARKNESS_STEPS }
fun CamViewModel.readStrip(p: SavedPrinter, uri: Uri) = viewModelScope.launch {
    val scales = lastStrip(p) ?: return@launch
    readingStrip = true; stripSeen = null
    try {
        val got = withContext(Dispatchers.Default) {
            val b = BitmapFactory.Options().run { inJustDecodeBounds = true; ctx.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, this) }
                // As big as fits in memory: the printer's dots are averaged as light, not by the decoder.
                inSampleSize = 1; while (outWidth.toLong() / inSampleSize * (outHeight / inSampleSize) > 13_000_000) inSampleSize *= 2
                inJustDecodeBounds = false; ctx.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, this) } } ?: throw java.io.IOException("That file isn't a picture.")
            StripPhoto.read(StripPhoto.shrink(b.width, b.height) { y, row -> b.getPixels(row, 0, b.width, 0, y, b.width, 1) }).also { b.recycle() }
        }
        when (got) {
            is StripPhoto.Result.Found -> { val f = StripPhoto.FLAT
                stripSeen = StripSeen(p.id, scales, Bitmap.createBitmap(got.read.flat, StripPhoto.W * f, StripPhoto.H * f, Bitmap.Config.ARGB_8888).asImageBitmap(), StripPhoto.best(got.read, scales, PrintJobs.stripLevels(p.media))); sfx(Sfx.DETECTED) }
            StripPhoto.Result.TooFar -> { sfx(Sfx.ERROR); message = "Too far away. Fill the photo with the strip." }
            StripPhoto.Result.None -> { sfx(Sfx.ERROR); message = "Couldn't find the strip. Get all four corners in the photo." }
        }
    } catch (e: kotlinx.coroutines.CancellationException) { throw e
    } catch (e: OutOfMemoryError) { sfx(Sfx.ERROR); message = "That photo is too big."
    } catch (e: Exception) { sfx(Sfx.ERROR); message = e.message ?: "Couldn't open that photo."
    } finally { readingStrip = false; java.io.File(ctx.cacheDir, "share/strip.jpg").delete() }
}

fun CamViewModel.printAll(printer: SavedPrinter) {
    val list = bulkPhotos()
    if (list.isEmpty()) { sfx(Sfx.ERROR); message = "There are no photos to print." } else print(list, printer)
}
