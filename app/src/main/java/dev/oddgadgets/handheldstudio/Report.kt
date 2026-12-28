package dev.oddgadgets.handheldstudio

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.URLEncoder

/**
 * A problem or an idea, on its way to the project's GitHub issues: the app only fills in GitHub's own form in the
 * browser. Nothing is sent from here, there's no key in the app, and what goes along is shown first.
 */
internal object Report {
    /** GitHub refuses longer links than about 8,000 characters. */
    const val LINK = 7000
    const val WORDS = 1200
    private const val LOG_LINES = 30

    /** Without what's nobody's business: addresses on the network, files' and people's names in links and paths, mail addresses. */
    fun clean(s: String) = s
        .replace(Regex("(content|file|smb|ftp|https?)://[^\\s,)]+"), "$1://…")
        .replace(Regex("/(storage|data|sdcard|mnt)/[^\\s:,)]+"), "/$1/…")
        .replace(Regex("[\\w.+-]+@[\\w-]+\\.[\\w.]+"), "…@…")
        .replace(Regex("\\b\\d{1,3}(\\.\\d{1,3}){3}\\b"), "x.x.x.x")
        .replace(Regex("\\b([0-9A-Fa-f]{2}:){5}[0-9A-Fa-f]{2}\\b"), "xx:xx")

    /** The first line of [words], as the issue's title. */
    fun title(words: String) = words.trim().lineSequence().first().trim().let { if (it.length > 70) it.take(69).trimEnd() + "…" else it }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
    /** The form on GitHub, filled in. Too long for a link: the oldest lines of [log] go first, then the end of [words]. */
    fun link(problem: Boolean, words: String, details: String, log: List<String>): String {
        var text = words.trim(); var lines = log
        fun url() = Updater.WEBSITE + "/issues/new?template=" + (if (problem) "problem.yml" else "idea.yml") + "&title=" + enc(title(text)) + "&words=" + enc(text) +
            if (problem) "&details=" + enc((listOf(details) + lines).joinToString("\n")) else ""
        while (url().length > LINK && lines.isNotEmpty()) lines = lines.drop(1)
        while (url().length > LINK && text.length > 40) text = text.take(text.length * 9 / 10)
        return url()
    }

    /** What this phone and app are, in English for whoever reads it. */
    fun details(version: String, look: String, language: String) =
        "App $version · Android ${android.os.Build.VERSION.RELEASE} (${android.os.Build.VERSION.SDK_INT}) · ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL} · $look · $language"

    /** A line we wrote ourselves, or an error; the rest is Android talking about drawing. */
    fun ours(line: String) = Regex("^[\\d-]+ [\\d:.]+ (\\w)/([^(]*)").find(line)?.destructured?.let { (level, tag) -> level in "EF" || tag.startsWith("GBCam") || tag.startsWith("Handheld") || tag.trim() == "Updater" } ?: false
    /** The app's own last lines, and what stopped it if it stopped by itself. Android only lets an app read its own. */
    fun log(ctx: Context): List<String> {
        val own = runCatching { ProcessBuilder("logcat", "-d", "-v", "time", "-t", "400", "--pid=" + android.os.Process.myPid()).redirectErrorStream(true).start().inputStream.bufferedReader().use { it.readLines() } }.getOrDefault(emptyList())
        return (own.filter(::ours).takeLast(LOG_LINES) + stopped(ctx)).map { clean(it).take(300) }
    }

    private fun file(ctx: Context) = File(ctx.noBackupFilesDir, "stopped.txt")
    /** What stopped it last time; empty when nothing did. */
    fun stopped(ctx: Context): List<String> = runCatching { file(ctx).takeIf { it.exists() }?.readLines() }.getOrNull().orEmpty()
    fun forget(ctx: Context) { file(ctx).delete() }
    /** The part of an error that tells where it went wrong. */
    fun short(e: Throwable): List<String> { val out = ArrayList<String>(); var c: Throwable? = e
        while (c != null && out.size < 24) { out += (if (c === e) "" else "Caused by: ") + c.toString().lineSequence().first(); c.stackTrace.take(8).forEach { out += "  at $it" }; c = c.cause.takeIf { it !== c } }
        return out }
    /** Writes down what stopped the app, on this phone only, and lets Android go on as usual. */
    fun watch(ctx: Context, version: String) {
        val before = Thread.getDefaultUncaughtExceptionHandler(); if (before is Watch) return
        Thread.setDefaultUncaughtExceptionHandler(Watch(file(ctx), version, before))
    }
    private class Watch(val file: File, val version: String, val next: Thread.UncaughtExceptionHandler?) : Thread.UncaughtExceptionHandler {
        override fun uncaughtException(t: Thread, e: Throwable) {
            runCatching { file.writeText((listOf("Stopped (app $version, ${java.time.LocalDateTime.now().withNano(0)}):") + short(e)).joinToString("\n") { clean(it) }) }
            next?.uncaughtException(t, e)
        }
    }
}

@Composable
fun ReportDialog(vm: CamViewModel, problem: Boolean, onDismiss: () -> Unit) {
    val ctx = LocalContext.current; val links = LocalUriHandler.current
    var words by remember { mutableStateOf("") }; var along by remember { mutableStateOf(problem) }; var shown by remember { mutableStateOf(false) }
    val details = remember { Report.details(Updater.get(ctx).installed, if (vm.gbMode) vm.theme.name else "plain", vm.language.code.ifEmpty { "phone's language" }) }
    var log by remember { mutableStateOf(emptyList<String>()) }
    if (problem) LaunchedEffect(Unit) { log = withContext(Dispatchers.IO) { Report.log(ctx) } }
    AppDialog(onDismissRequest = onDismiss, title = { Text(if (problem) "Report a problem" else "Suggest something") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            AppTextField(words, { words = it.take(Report.WORDS) }, Modifier.fillMaxWidth().heightIn(min = 110.dp), singleLine = false,
                placeholder = { Text(if (problem) "What did you do, and what went wrong?" else "What would you like?") })
            if (problem) {
                SettingRow("Add details", icon = null, subtitle = "Phone, version and log") { PxSwitch(along, { along = it }) }
                if (along) AppTextButton(shape = btnShape(), onClick = { vm.sfx(Sfx.CLICK); shown = !shown }) { Text(if (shown) "Hide details" else "See details") }
                if (along && shown) Text((listOf(details) + log).joinToString("\n"), own = true, style = MaterialTheme.typography.bodySmall)
            }
            Text("Opens GitHub, where you can change it and send it. Everyone can read it there.", style = MaterialTheme.typography.bodySmall)
        }
    }, confirmButton = { AppButton(shape = btnShape(), enabled = words.isNotBlank(), onClick = {
        vm.sfx(Sfx.CLICK); links.openUri(Report.link(problem, words, if (along) details else "", if (along) log else emptyList())); if (problem) Report.forget(ctx); onDismiss()
    }) { Text("Open GitHub") } }, dismissButton = { AppTextButton(shape = btnShape(), onClick = onDismiss) { Text("Cancel") } })
}
