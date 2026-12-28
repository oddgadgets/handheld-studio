package dev.oddgadgets.handheldstudio

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// [CamViewModel], part of it by subject: Live View, and the phone's camera with the same limits. What it remembers stays in the class.

fun CamViewModel.updateLiveBrightness(v: Int) { liveBrightness = v.coerceIn(1, 16); prefs.edit().putInt("liveBrightness", liveBrightness).apply() }
fun CamViewModel.updateLiveContrast(v: Int) { liveContrast = v.coerceIn(1, 16); prefs.edit().putInt("liveContrast", liveContrast).apply() }
/** Held, the exposure starts from what the camera had picked. */
fun CamViewModel.holdExposure(on: Boolean) { if (on == exposureHeld) return; exposureHeld = on; prefs.edit().putBoolean("exposureHeld", on).putInt("liveExposure", liveExposure).apply(); sfx(Sfx.CLICK) }
/** The filter shot whose exposure is set by hand now, or null: one for everything. */
val CamViewModel.exposureShot: Int? get() = if (exposureHeld && guided && !phoneSource) rgbShots.size.coerceAtMost(3) else null
/** The exposure in use. */
val CamViewModel.exposureNow: Int get() = exposureShot?.let { shotExposures[it] }?.takeIf { it > 0 } ?: liveExposure
fun CamViewModel.updateExposure(v: Int) {
    val to = v.coerceIn(LiveCapture.SHORTEST, LiveCapture.LONGEST); val k = exposureShot
    if (k == null) { liveExposure = to; prefs.edit().putInt("liveExposure", to).apply(); return }
    shotExposures = shotExposures.mapIndexed { i, e -> if (i == k) to else e }; prefs.edit().putString("shotExposures", shotExposures.joinToString(":")).apply()
}
fun CamViewModel.toggleLiveSharpen() { liveSharpen = !liveSharpen; prefs.edit().putBoolean("liveSharpen", liveSharpen).apply(); sfx(Sfx.CLICK) }
fun CamViewModel.startLive() {
    if (liveJob != null || busy != null || cartBusy) return
    cartBusy = true; liveStarting = true; sfx(Sfx.CLICK)
    liveJob = viewModelScope.launch {
        var opened = false
        try {
            val cart = usb.open(); opened = true
            readerLabel = cart.firmware?.label
            try {
                withContext(Dispatchers.IO) {
                    CameraCart(cart).checkCamera()
                    LiveCapture(cart).use { cam ->
                        cam.start()
                        var last = System.nanoTime()
                        while (isActive) {
                            hdrTake?.takeIf { !it.shots.isCompleted }?.let { t ->
                                t.shots.complete(cam.series(t.exposures, liveContrast, liveSharpen) { px -> viewModelScope.launch(Dispatchers.Main) { liveFrame = px } })
                                last = System.nanoTime()
                            }
                            val px = cam.capture(liveBrightness, liveContrast, liveSharpen, if (exposureHeld) exposureNow else null)
                            val t = System.nanoTime(); val fps = 1e9f / (t - last).coerceAtLeast(1); last = t
                            withContext(Dispatchers.Main) {
                                if (!liveRunning) sfx(Sfx.DETECTED)
                                if (!exposureHeld) liveExposure = cam.exposure
                                liveFrame = px; liveRunning = true; liveStarting = false
                                liveFps = if (liveFps == 0f) fps else liveFps * 0.8f + fps * 0.2f
                            }
                        }
                    }
                }
            } finally {
                withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { cart.close() }
            }
        } catch (_: kotlinx.coroutines.CancellationException) {
        } catch (e: Exception) {
            sfx(Sfx.ERROR); message = readerWhy(e, opened)
        } finally {
            hdrTake?.shots?.complete(null)
            liveRunning = false; liveStarting = false; liveFps = 0f; liveJob = null; cartBusy = false
            refreshReader()
        }
    }
}

fun CamViewModel.stopLive() {
    if (liveJob != null) { liveJob?.cancel(); sfx(Sfx.CLOSE) }
    if (phoneOn) { phoneOn = false; sfx(Sfx.CLOSE) }
}

fun CamViewModel.togglePhoneCamera() {
    if (phoneCamera) pickSource(false)
    phoneCamera = !phoneCamera; prefs.edit().putBoolean("phoneCamera", phoneCamera).apply(); sfx(Sfx.CLICK)
}
/** The next kind of camera there is (cartridge, phone, 3D), round and round; false when there's only one. */
fun CamViewModel.nextCamera(): Boolean {
    val all = listOfNotNull(0, 1.takeIf { phoneCamera }, 2.takeIf { has3d }); if (all.size < 2) return false
    val now = if (camera3d && has3d) 2 else if (phoneSource) 1 else 0
    when (all[(all.indexOf(now) + 1) % all.size]) { 2 -> pick3d(); 1 -> pickSource(true); else -> pickSource(false) }
    return true
}
fun CamViewModel.pick3d() { if (camera3d) return; stopLive(); lightOff(); liveFrame = null; camera3d = true; sfx(Sfx.CLICK) }
fun CamViewModel.toggleStereoCountdown() { stereoCountdown = !stereoCountdown; prefs.edit().putBoolean("stereoCountdown", stereoCountdown).apply(); sfx(Sfx.CLICK) }
fun CamViewModel.pickSource(phone: Boolean) {
    if (camera3d) { camera3d = false; if (phone == phoneSource) { sfx(Sfx.CLICK); return } }
    if (phone == phoneSource) return
    stopLive(); lightOff(); liveFrame = null; liveColor = null; rgbShots = emptyList()
    phoneSource = phone; prefs.edit().putBoolean("phoneSource", phone).apply(); sfx(Sfx.CLICK)
}
fun CamViewModel.togglePhoneRaw() { phoneRaw = !phoneRaw; prefs.edit().putBoolean("phoneRaw", phoneRaw).apply(); sfx(Sfx.CLICK) }
fun CamViewModel.flipPhone() { if (light) { if (screenLight) light = false else lightOff() }; phoneFront = !phoneFront; prefs.edit().putBoolean("phoneFront", phoneFront).apply(); sfx(Sfx.CLICK) }
fun CamViewModel.startPhone() { if (!phoneOn) { phoneOn = true; liveStarting = true; sfx(Sfx.CLICK) } }
fun CamViewModel.toggleLiveColor() = pickColorStyle(if (liveColorMode) ColorStyle.OFF else if (phoneSource) ColorStyle.ONCE else ColorStyle.FILTERS)
fun CamViewModel.toggleBrightShot() { brightShot = !brightShot; prefs.edit().putBoolean("brightShot", brightShot).apply(); rgbShots = emptyList() }
/** Throws away the filter shots taken so far (they stay in the library) and starts again at red. */
fun CamViewModel.restartShots() { if (rgbShots.isNotEmpty()) { rgbShots = emptyList(); sfx(Sfx.CLOSE) } }
fun CamViewModel.toggleStream() {
    if (streamUrl != null) { stream.stop(); streamUrl = null; sfx(Sfx.CLOSE); return }
    try {
        stream.start()
        streamUrl = "http://${StreamServer.address(ctx) ?: "this-phone"}:${StreamServer.PORT}"
        sfx(Sfx.CLICK)
    } catch (e: Exception) { sfx(Sfx.ERROR); message = "Couldn't start the stream." }
}

/** The shots of a colour photo as photos of their own, instead of the colour photo. */
fun CamViewModel.keepShots(shots: List<CameraSave.Photo>) = addToLibrary(shots)

fun CamViewModel.pickPhoneSpeed(s: GbSpeed) { phoneSpeed = s; prefs.edit().putInt("phoneSpeed", s.ordinal).apply(); sfx(Sfx.CLICK) }
fun CamViewModel.pickColorStyle(s: ColorStyle) {
    colorStyle = s; liveColorMode = s != ColorStyle.OFF; rgbShots = emptyList()
    prefs.edit().putInt("colorStyle", s.ordinal).putBoolean("liveColor", liveColorMode).apply(); sfx(Sfx.CLICK)
}
/** Turns a phone frame into a picture with the current levels, in grey or colour. Called off the main thread. */
fun CamViewModel.onPhoneFrame(f: PhoneFrames.Frame) {
    if (!phoneOn) return
    val now = android.os.SystemClock.uptimeMillis()
    if (phoneSpeed != GbSpeed.PHONE) {
        if (now < nextPhoneFrame) return
        val ms = GbSpeed.frameMs(phoneExposure) / (if (phoneSpeed == GbSpeed.DOUBLE) 2 else 1)
        nextPhoneFrame = now + ms
    }
    val style = colorStyle
    val px = when {
        // Shot by shot with simulated filters: the viewfinder shows the channel the next shot is taken through.
        liveColorMode && style == ColorStyle.STEPS && rgbShots.size < 3 -> PhoneFrames.picture(PhoneFrames.rgb(f)[rgbShots.size], liveBrightness, liveContrast, liveSharpen)
        else -> PhoneFrames.picture(PhoneFrames.luma(f), liveBrightness, liveContrast, liveSharpen)
    }
    val layers = if (!liveColorMode || style != ColorStyle.ONCE) null else PhoneFrames.rgb(f).map { PhoneFrames.picture(it, liveBrightness, liveContrast, liveSharpen) }
        .let { (r, g, b) -> ColorCombine.Layers(GbPicture.W, GbPicture.H, listOf(r, g, b, null)) }
    showPhoneFrame(px, layers)
}
internal fun CamViewModel.showPhoneFrame(px: ByteArray, layers: ColorCombine.Layers?) = viewModelScope.launch(Dispatchers.Main) {
    if (!phoneOn) return@launch
    liveColor = layers
    if (!liveRunning) sfx(Sfx.DETECTED)
    val t = System.nanoTime(); val fps = if (phoneLast == 0L) 0f else 1e9f / (t - phoneLast).coerceAtLeast(1); phoneLast = t
    liveFrame = px; liveRunning = true; liveStarting = false
    liveFps = if (liveFps == 0f) fps else liveFps * 0.8f + fps * 0.2f
}
fun CamViewModel.onPhoneCamera(cam: androidx.camera.core.Camera?) {
    phoneCam = cam
    if (cam == null) { liveRunning = false; liveStarting = false; liveFps = 0f; phoneLast = 0L; light = false }
}
fun CamViewModel.onPhoneError(text: String) { phoneOn = false; liveStarting = false; sfx(Sfx.ERROR); message = text }

/** Seconds between a time-lapse's pictures; 0 = off. */
internal val LAPSE_EVERY = listOf(0, 5, 10, 30, 60, 300)
internal fun lapseLabel(s: Int) = if (s == 0) "Off" else if (s < 60) "$s s" else "${s / 60} min"
/** How long each picture shows, and how many there can be. */
internal const val LAPSE_MS = 125; internal const val LAPSE_MAX = 300
/** When the next picture is due: on the same beat; what was missed while the phone was busy or asleep is skipped, not caught up on. */
internal fun lapseNext(due: Long, now: Long, every: Long) = due + every * ((now - due).coerceAtLeast(0) / every + 1)
fun CamViewModel.pickLapse(s: Int) { setLapse(s); if (s > 0) setHdr(0); sfx(Sfx.CLICK) }
private fun CamViewModel.setLapse(s: Int) { lapseEvery = s; prefs.edit().putInt("lapseEvery", s).apply() }
/** How many shots HDR can take. One or the other: a time-lapse's pictures are single ones. */
internal val HDR_SHOTS = listOf(0, 3, 5)
fun CamViewModel.pickHdr(n: Int) { setHdr(n); if (n > 0) setLapse(0); sfx(Sfx.CLICK) }
private fun CamViewModel.setHdr(n: Int) { hdrShots = n; prefs.edit().putInt("hdrShots", n).apply() }
/** Take picture takes several at different exposures and keeps them as one (only the cart's exposure can be set). */
val CamViewModel.hdrs: Boolean get() = hdrShots > 0 && !phoneSource && !liveColorMode && lapseEvery == 0
/** The shots into one HDR picture in the library, made of them as Merge… does it: Edit merge opens it, Split gives them back. */
private suspend fun CamViewModel.snapHdr() {
    val take = CamViewModel.HdrTake(LiveCapture.around(exposureNow, hdrShots)); hdrTake = take
    sfx(Sfx.SHUTTER)
    try {
        val px = take.shots.await() ?: return
        liveShots++
        val from = px.mapIndexed { i, s -> CameraSave.Photo(80 + i, -1, GbPicture.W, GbPicture.H, s, deleted = false, empty = false, label = "Photo ${i + 1}") }
        val one = if (px.size == 1) px[0] else withContext(Dispatchers.Default) { Merge.hdr(px, GbPicture.W, GbPicture.H) }
        library = withContext(Dispatchers.IO) {
            if (px.size == 1) Library.add(ctx, from[0]) else Library.addMerged(ctx, one, GbPicture.W, GbPicture.H, Merge.Mode.HDR.label, from)
            Library.load(ctx)
        }
        flyShot(CameraSave.Photo(99, -1, GbPicture.W, GbPicture.H, one, deleted = false, empty = false, label = Merge.Mode.HDR.label)); sfx(Sfx.SAVED)
        message = "Taken. It's in the library."
    } catch (e: kotlinx.coroutines.CancellationException) { throw e
    } catch (e: Exception) { sfx(Sfx.ERROR); message = why(e) } finally { hdrTake = null }
}
/** Take picture starts and ends a time-lapse (color photos are taken one at a time). */
val CamViewModel.lapses: Boolean get() = lapseEvery > 0 && !liveColorMode

/**
 * A picture every [CamViewModel.lapseEvery] seconds, into one animation in the library, until it's ended, the camera stops or it's full.
 * It's in the library's folder from the second picture on, so a flat battery never costs more than the last one. A flash each time, but
 * no sound or vibration: that would shake the camera.
 */
private suspend fun CamViewModel.runLapse() {
    val taken = ArrayList<CameraSave.Photo>(); val at = System.currentTimeMillis(); val id = at * 100 + 94; val every = lapseEvery * 1000L
    lapseCount = 0; sfx(Sfx.SHUTTER)
    var next = android.os.SystemClock.elapsedRealtime(); var last: ByteArray? = null
    try {
        while (lapseCount != null && liveRunning && taken.size < LAPSE_MAX) {
            val left = next - android.os.SystemClock.elapsedRealtime()
            if (left > 0) { kotlinx.coroutines.delay(left.coerceAtMost(100)); continue }
            next = lapseNext(next, android.os.SystemClock.elapsedRealtime(), every)
            // The same frame again: the camera is paused (another app in front).
            val px = liveFrame?.takeIf { it !== last } ?: continue
            last = px
            taken += CameraSave.Photo(99, -1, GbPicture.W, GbPicture.H, px.copyOf(), deleted = false, empty = false, label = "Time-lapse")
            lapseCount = taken.size; liveShots++
            if (taken.size > 1) { val all = taken.toList(); withContext(Dispatchers.IO) { Library.addAnimation(ctx, all, LAPSE_MS, id = id, savedAt = at, name = "Time-lapse") } }
        }
        if (taken.isEmpty()) return
        library = withContext(Dispatchers.IO) { if (taken.size == 1) Library.add(ctx, taken[0]); Library.load(ctx) }
        flyShot(taken.last()); sfx(Sfx.SAVED)
        message = if (taken.size == 1) "Taken. It's in the library." else "Time-lapse of ${taken.size} pictures, in the library."
    } catch (e: kotlinx.coroutines.CancellationException) { throw e
    } catch (e: Exception) { sfx(Sfx.ERROR); message = why(e) } finally { lapseCount = null }
}

/** Keeps the picture in the viewfinder in the library; with a time-lapse picked, starts or ends that. */
fun CamViewModel.snapLive() = viewModelScope.launch {
    if (lapseCount != null) { lapseCount = null; return@launch }
    if (lapses) { if (!snapping && liveFrame != null) { snapping = true; try { runLapse() } finally { snapping = false } }; return@launch }
    if (snapping) return@launch
    if (liveFrame == null) return@launch
    snapping = true
    try {
        if (hdrs) { if (liveRunning) snapHdr(); return@launch }
        // Front camera with its light on: the screen goes white at full brightness, the camera settles, then the shot.
        if (screenLight && light) { screenFlash = true; kotlinx.coroutines.delay(600) }
        val px = liveFrame ?: return@launch
        snapOne(px)
    } finally { snapping = false; screenFlash = false }
}
internal suspend fun CamViewModel.snapOne(px: ByteArray) {
    sfx(Sfx.SHUTTER); liveShots++
    val layers = liveColor
    if (liveColorMode && phoneSource && colorStyle == ColorStyle.ONCE && layers != null) { keepColor(layers); return }
    if (guided) {
        // One of the filter shots (red, green, blue, and maybe one without): into its slot on the viewfinder. The last
        // opens Combine colors with all of them; only what comes out of that goes into the library.
        val shots = rgbShots + px.copyOf()
        val names = SHOT_NAMES
        val photo = CameraSave.Photo(99, -1, GbPicture.W, GbPicture.H, px.copyOf(), deleted = false, empty = false, label = names[shots.size - 1])
        flyShot(photo, slot = shots.size - 1)
        rgbShots = shots
        if (shots.size < shotsNeeded) return
        // The last one is seen going in.
        for (n in 0 until 30) if (this.shots.isEmpty()) break else kotlinx.coroutines.delay(50)
        kotlinx.coroutines.delay(150)
        rgbShots = emptyList()
        combineRequest = shots.mapIndexed { i, s -> CameraSave.Photo(99, -1, GbPicture.W, GbPicture.H, s, deleted = false, empty = false, label = names[i]) }
        return
    }
    val p = CameraSave.Photo(99, -1, GbPicture.W, GbPicture.H, px.copyOf(), deleted = false, empty = false, label = if (phoneSource) "Phone camera" else "Live View")
    flyShot(p)
    try {
        library = withContext(Dispatchers.IO) { Library.add(ctx, p); Library.load(ctx) }
        message = "Taken. It's in the library."
    } catch (e: Exception) { sfx(Sfx.ERROR); message = why(e) }
}
