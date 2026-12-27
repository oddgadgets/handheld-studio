package dev.vibribbonee.camdump

import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewModelScope
import dev.vibribbonee.camdump.ConsoleShare.Login
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

// [CamViewModel], part of it by subject: photos off a New 3DS over Wi-Fi ([ConsoleShare]). What it remembers stays in the class.

private fun CamViewModel.onWifi(): Boolean { val cm = ctx.getSystemService(ConnectivityManager::class.java)
    @Suppress("DEPRECATION") return cm.allNetworks.any { cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true } }

/** What came in before (name, size and date), so photos removed since don't come back. */
private val CamViewModel.wifiSeen get() = File(ctx.filesDir, "wifi-seen.txt")

/** While GBCam is open it looks for the console now and then, and gets what's new once each time it shows up. */
fun CamViewModel.wifiLook(on: Boolean) {
    wifiWatch?.cancel(); wifiWatch = null
    if (!on || wifiLogin == null || !wifiAuto) return
    wifiWatch = viewModelScope.launch { while (true) {
        val l = wifiLogin ?: break
        if (wifiJob?.isActive != true && onWifi()) {
            if (!withContext(Dispatchers.IO) { ConsoleShare.there(l) }) wifiDone = false
            else if (!wifiDone && busy == null) wifiGet(said = false)
        }
        delay(15_000)
    } }
}
fun CamViewModel.turnWifiAuto(on: Boolean) { wifiAuto = on; prefs.edit().putBoolean("wifiAuto", on).apply(); sfx(Sfx.CLICK); wifiLook(on) }

/** Remembers the console and gets its photos. */
fun CamViewModel.wifiConnect(name: String, user: String, password: String) {
    val l = Login(name.trim().trimStart('\\'), user.trim(), password)
    wifiLogin = l; prefs.edit().putString("wifiLogin", l.encode()).apply()
    wifiGet(said = true); wifiLook(true)
}
fun CamViewModel.wifiForget() { wifiStop(); wifiLook(false); wifiLogin = null; wifiSays = null; wifiDone = false; prefs.edit().remove("wifiLogin").apply(); wifiSeen.delete() }
fun CamViewModel.wifiStop() { wifiJob?.cancel() }

/** The console's photos GBCam hasn't had yet, one at a time, newest first; [said] = someone asked, so it also says when there's nothing. */
fun CamViewModel.wifiGet(said: Boolean) {
    val l = wifiLogin ?: return
    if (wifiJob?.isActive == true || busy != null) return
    if (!onWifi()) { if (said) { sfx(Sfx.ERROR); wifiSays = "This phone isn't on Wi-Fi." }; return }
    wifiOn = true; wifiSays = null; wifiRefused = false; busy = "Looking for the 3DS…"; progress = null
    wifiJob = viewModelScope.launch {
        var n = 0; var stereo = false
        fun word(k: Int) = if (k == 1) "1 new photo" else "$k new photos"
        try {
            val seen = withContext(Dispatchers.IO) { runCatching { wifiSeen.readLines().toHashSet() }.getOrDefault(HashSet()) }
            val all = withContext(Dispatchers.IO) { ConsoleShare.list(l) }
            // Already here from its SD card: the same name and size.
            val have = ownStereoFiles.map { it.name.replace(Regex(" \\(\\d+\\)(?=\\.)"), "").uppercase() + it.size }.toSet()
            val todo = all.take(if (cardLimit > 0) cardLimit else all.size).filter { it.key !in seen && it.name.uppercase() + it.size !in have }
            for ((i, r) in todo.withIndex()) {
                busy = "From the 3DS: ${i + 1} of ${todo.size}"; progress = i / todo.size.toFloat()
                val job = this
                withContext(Dispatchers.IO) {
                    val part = File(stereoDir, ".wifi")
                    try { ConsoleShare.read(r, part) { job.isActive }; StereoKeep.keep(stereoDir, r.name, part) } finally { part.delete() }
                    wifiSeen.appendText(r.key + "\n")
                }
                n++; if (stereoName(r.name)) stereo = true
            }
            wifiDone = true
            wifiSays = if (n > 0) "${word(n)}." else if (all.isEmpty()) "No photos on it." else "Nothing new."
        } catch (e: CancellationException) { wifiDone = true; wifiSays = if (n > 0) "Stopped after ${word(n)}." else "Stopped."
        } catch (e: ConsoleShare.Refused) { wifiDone = true; wifiSays = e.message; wifiRefused = true
        } catch (e: Exception) { android.util.Log.w("GBCam", "3DS over Wi-Fi", e)
            // Not there (any more): the watch gets the rest the next time it shows up.
            wifiSays = if (n > 0) "The 3DS went away after ${word(n)}. The rest comes next time." else if (e.message == "Cut off." || progress != null) "The 3DS went away. Try again." else "Can't find it. Is microSD Management open?"
        }
        withContext(NonCancellable) {
            busy = null; progress = null; wifiOn = false
            if (n > 0) {
                ownStereoFiles = withContext(Dispatchers.IO) { ownStereo() }; fingerprints(ownStereoFiles + cardStereo); findStereo()
                sfx(Sfx.SAVED); if (!wifiOpen) message = wifiSays
                if (stereo) unlock(IntroStyle.CTR)
            } else if (said) { sfx(if (wifiSays == "Nothing new." || wifiSays == "Stopped.") Sfx.CLICK else Sfx.ERROR); if (!wifiOpen) message = wifiSays }
        }
    }
}
