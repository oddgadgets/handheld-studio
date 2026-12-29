package dev.oddgadgets.handheldstudio

import android.net.Uri
import android.provider.DocumentsContract
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

// [CamViewModel], part of it by subject: the sample kits in the user's own LSDj game file ([LsdjKits]). What it remembers stays in the class.

/** Whether Handheld Studio's copy of LSDj was changed here: "" no, "saved" the changes are in a file too, "new" they're only here. */
internal var CamViewModel.kitsState: String
    get() = prefs.getString("lsdjKits", "")!!
    set(v) { prefs.edit().putString("lsdjKits", v).apply(); kitsChanged = v.isNotEmpty() }

fun CamViewModel.openKits() = viewModelScope.launch {
    val rom = lsdjRom() ?: run { kitsAfter = true; message = "Pick your LSDj game file first."; lsdjRomWanted = true; return@launch }
    sfx(Sfx.OPEN); kitsBefore = emptyList(); kitsSay = null; kitOpen = null; showKits(rom)
}
fun CamViewModel.closeKits() { sfx(Sfx.CLOSE); dropMic(); stopSample(); kits = null; kitOpen = null; kitsBefore = emptyList() }

private suspend fun CamViewModel.showKits(rom: ByteArray) {
    // Which songs play which: the ones open now (cartridge or backup) and the kept ones.
    val songs = lsdj?.let { s -> s.songs.mapNotNull { o -> runCatching { s.file(o.slot) }.getOrNull() } + s.working() }.orEmpty() + keptSongs.mapNotNull { it.song as? LsdjSave.SongFile }
    val (k, by) = withContext(Dispatchers.Default) { LsdjKits.read(rom) to songs.flatMap { f -> LsdjKits.used(f.song).map { it to f.name.trim().ifEmpty { "(no name)" } } }.groupBy({ it.first }, { it.second }).mapValues { it.value.distinct() } }
    kits = k; kitSongs = by
}
/** Puts [rom] in place of Handheld Studio's copy, whole or not at all. */
private suspend fun CamViewModel.putRom(rom: ByteArray) {
    withContext(Dispatchers.IO) { lsdjRomFile.writeSafely(rom) }
    romHeld = null; lsdjRomName = romTitle(rom); showKits(rom)
}
/** One change at a time, each with its Undo; [say] tells what came of it. */
private fun CamViewModel.changeRom(sound: Sfx? = Sfx.CLICK, change: suspend (ByteArray) -> Pair<ByteArray, String?>) {
    if (kitsJob?.isActive == true) return
    kitsJob = viewModelScope.launch {
        try { val old = lsdjRom() ?: return@launch; val was = kitsState
            val (new, says) = withContext(Dispatchers.Default) { change(old) }
            if (new.contentEquals(old)) { kitsSay = says; if (says != null) sfx(Sfx.WARNING); return@launch }
            stopSong(); putRom(new); kitsBefore = (kitsBefore + (old to was)).takeLast(8); kitsState = "new"; kitsSay = says; sound?.let(::sfx)
        } catch (e: kotlinx.coroutines.CancellationException) { throw e
        } catch (e: OutOfMemoryError) { sfx(Sfx.ERROR); kitsSay = "That's too big."
        } catch (e: Exception) { sfx(Sfx.ERROR); kitsSay = why(e) }
        finally { kitsBusy = null }
    }
}
fun CamViewModel.changeKit(k: LsdjKits.Kit, sound: Sfx = Sfx.CLICK) = changeRom(sound) { LsdjKits.write(it, k) to null }
fun CamViewModel.emptyKit(slot: Int) { kitOpen = null; changeRom(Sfx.DELETED) { LsdjKits.clear(it, slot) to null } }
fun CamViewModel.undoKits() { val (rom, was) = kitsBefore.lastOrNull() ?: return; if (kitsJob?.isActive == true) return
    kitsJob = viewModelScope.launch { stopSong(); putRom(rom); kitsBefore = kitsBefore.dropLast(1); kitsState = was; kitsSay = null; sfx(Sfx.OPEN)
        if (kits?.getOrNull(kitOpen ?: -1)?.empty == true) kitOpen = null } }
/** An unused one, opened to put samples in. */
fun CamViewModel.newKit() { val k = kits?.firstOrNull { it.empty } ?: run { sfx(Sfx.ERROR); kitsSay = "No room for another kit."; return }
    val names = kits.orEmpty().map { it.name }; val name = (1..99).map { "KIT $it" }.first { it !in names }
    changeKit(k.named(name), Sfx.OPEN); kitOpen = k.slot }

/** Sound files as samples at the end of a kit, as many as fit. */
fun CamViewModel.addSamples(slot: Int, uris: List<Uri>, half: Boolean) {
    if (uris.isNotEmpty()) addSounds(slot, half, Sfx.SAVED, uris.map { u -> suspend { withContext(Dispatchers.IO) { val file = fileName(u) ?: "sample"; file to try { AudioIn.read(ctx, u) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { null } } } })
}
/** [from]: each a name and its sound, null when it can't be read. */
private fun CamViewModel.addSounds(slot: Int, half: Boolean, sound: Sfx?, from: List<suspend () -> Pair<String, AudioIn.Sound?>>) {
    kitsBusy = "Making samples…"
    changeRom(sound) { rom ->
        var k = LsdjKits.read(rom)[slot]; var cut = 0; var left = 0; val bad = ArrayList<String>(); var quiet = 0
        for (get in from) {
            if (k.full) { left++; continue }
            val (file, s) = get(); if (s == null) { bad += file; continue }
            val m = LsdjKits.make(s.pcm, s.rate, half, k.free) ?: run { quiet++; continue }
            if (m.cut) cut++
            k = k.plus(LsdjKits.Sample(LsdjKits.nameFor(file, k.samples.map { it.name }), m.steps))
        }
        val says = listOfNotNull(if (bad.isNotEmpty()) (if (bad.size == 1) "Can't read ${bad[0]}." else "Can't read ${bad.size} of them.") else null, if (quiet > 0) "Nothing to hear in ${if (from.size == 1) "it" else "$quiet of them"}." else null,
            if (cut > 0) "The last one was cut to fit." else null, if (left > 0) "The kit is full: $left left out." else null).joinToString(" ").ifEmpty { null }
        (if (k.samples.size == LsdjKits.read(rom)[slot].samples.size) rom else LsdjKits.write(rom, k)) to says
    }
}

/** At most this many seconds: silence before and after comes off, and a whole kit holds under three (six at half speed). */
private const val MIC_SECONDS = 10
/**
 * Records with the phone's microphone until [stopMic], then puts it at the end of kit [slot] and plays it. Nothing of the app's own
 * sounds or shakes meanwhile: the microphone would hear it.
 */
fun CamViewModel.recordSample(slot: Int, half: Boolean) {
    if (micJob?.isActive == true || kitsJob?.isActive == true) return
    stopSample(); stopSong(); val music = musicWanted
    micOn = true; kitsSay = null; kitsBusy = "Recording…"
    micJob = viewModelScope.launch {
        try {
            if (music) { kitsBusy = "One moment…"; kotlinx.coroutines.delay(1800); if (!micOn) return@launch }   // its music fades out first
            val me = coroutineContext[kotlinx.coroutines.Job]!!
            val s = withContext(Dispatchers.IO) { AudioIn.record(ctx, MIC_SECONDS, { micOn && me.isActive }) { t -> kitsBusy = "Recording… ${"%.1f".format(Words.locale, t)} s" } }
            micOn = false; val had = kits?.getOrNull(slot)?.samples?.size ?: return@launch
            addSounds(slot, half, null, listOf(suspend { "REC" to s })); kitsJob?.join()
            kits?.getOrNull(slot)?.samples?.takeIf { it.size > had && kitOpen == slot }?.let { playSample(it.last(), half) }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e
        } catch (e: Exception) { sfx(Sfx.ERROR); kitsSay = why(e) } finally { micOn = false; if (kitsJob?.isActive != true) kitsBusy = null }
    }
}
fun CamViewModel.stopMic() { micOn = false }
/** Left meanwhile: nothing is kept. */
internal fun CamViewModel.dropMic() { if (micOn) { micOn = false; micJob?.cancel() } }

/** Another version of LSDj ([uri], a game file or a .zip with one), with the kits, fonts and palettes of the one here. */
fun CamViewModel.moveLsdj(uri: Uri) {
    kitsBusy = "Moving your kits…"
    changeRom(Sfx.SAVED) { old ->
        val b = withContext(Dispatchers.IO) { bytes(uri).let { b -> if (b.size > 4 && b[0] == 'P'.code.toByte() && b[1] == 'K'.code.toByte()) gameIn(b) else b } }
        if (b == null || !LsdjPlayer.isLsdjRom(b)) throw IOException("That isn't LSDj.")
        val m = LsdjKits.move(old, b)
        m.rom to "Now ${romTitle(b)}, with your ${m.kits} kits" + (if (m.look) ", fonts and palettes." else ". Fonts and palettes stay the new one's.")
    }
}
private fun gameIn(zip: ByteArray): ByteArray? = java.util.zip.ZipInputStream(zip.inputStream()).use { z ->
    while (true) { val e = z.nextEntry ?: return null; if (!e.isDirectory && (e.name.endsWith(".gb", true) || e.name.endsWith(".gbc", true))) return z.readNBytesOrLess(8 shl 20) }
    @Suppress("UNREACHABLE_CODE") null }
private fun java.io.InputStream.readNBytesOrLess(most: Int): ByteArray { val o = java.io.ByteArrayOutputStream(); val b = ByteArray(65536); while (o.size() < most) { val k = read(b); if (k < 0) break; o.write(b, 0, k) }; return o.toByteArray() }

private fun CamViewModel.kitsFileName(rom: ByteArray) = "${romTitle(rom)} kits.gb"
fun CamViewModel.saveLsdj() = viewModelScope.launch { val rom = lsdjRom() ?: return@launch
    try { withContext(Dispatchers.IO) { Storage.saveDownload(ctx, rom, kitsFileName(rom), "LSDj") }; if (kitsState.isNotEmpty()) kitsState = "saved"; sfx(Sfx.SAVED); kitsSay = "In Download/Handheld Studio/LSDj." }
    catch (e: Exception) { sfx(Sfx.ERROR); kitsSay = why(e) } }
suspend fun CamViewModel.shareLsdj(): Uri? { val rom = lsdjRom() ?: return null; return forShare { Storage.uriOf(ctx, Storage.shareBytes(ctx, kitsFileName(rom), rom)) } }
/** Beside the LSDj on the SD card, as a file of its own: the one there isn't touched. */
fun CamViewModel.lsdjToCard() { val tree = cardTree ?: return; val beside = cardRoms.firstOrNull() ?: return
    if (kitsJob?.isActive == true) return
    kitsBusy = "Writing to the SD card…"
    kitsJob = viewModelScope.launch { val rom = lsdjRom()
        val ok = rom != null && withContext(Dispatchers.IO) { runCatching { val out = putOnCard(tree, DocumentsContract.getDocumentId(beside).substringBeforeLast('/'), kitsFileName(rom), rom); out != null && bytes(out).contentEquals(rom) }.getOrDefault(false) }
        kitsBusy = null; if (ok) { if (kitsState.isNotEmpty()) kitsState = "saved"; sfx(Sfx.SAVED); kitsSay = "On the SD card, next to the other one." } else { sfx(Sfx.ERROR); kitsSay = "Couldn't write it. Is there room on the SD card?" } } }

/** [data] as a new file on the card, synced before it counts (a card taken out right after kept only empty files); nothing is left of one that failed. */
internal fun CamViewModel.putOnCard(tree: Uri, folder: String, name: String, data: ByteArray, mime: String = "application/octet-stream"): Uri? { val r = ctx.contentResolver
    val out = runCatching { DocumentsContract.createDocument(r, DocumentsContract.buildDocumentUriUsingTree(tree, folder), mime, name) }.getOrNull() ?: return null
    return if (runCatching { r.openFileDescriptor(out, "w")!!.use { fd -> java.io.FileOutputStream(fd.fileDescriptor).run { write(data); flush() }; fd.fileDescriptor.sync() } }.isSuccess) out
        else { runCatching { DocumentsContract.deleteDocument(r, out) }; null } }

/** Plays [s] as LSDj does; the one before stops. */
fun CamViewModel.playSample(s: LsdjKits.Sample, half: Boolean) {
    stopSample(); stopSong(); val pcm = LsdjKits.heard(s, half = half); if (pcm.isEmpty()) return
    runCatching { sampleTrack = android.media.AudioTrack.Builder()
        .setAudioAttributes(android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_MEDIA).setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC).build())
        .setAudioFormat(android.media.AudioFormat.Builder().setEncoding(android.media.AudioFormat.ENCODING_PCM_16BIT).setSampleRate(44100).setChannelMask(android.media.AudioFormat.CHANNEL_OUT_MONO).build())
        .setTransferMode(android.media.AudioTrack.MODE_STATIC).setBufferSizeInBytes(pcm.size * 2).build().also { it.write(pcm, 0, pcm.size); it.play() } }
}
internal fun CamViewModel.stopSample() { sampleTrack?.let { t -> runCatching { t.stop() }; t.release() }; sampleTrack = null }
