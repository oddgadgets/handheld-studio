package dev.oddgadgets.handheldstudio

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Everything Handheld Studio keeps, in one file: photos, the bin, frames and borders, palettes, the camera's letters and stamps,
 * songs, 3D photos and the settings. Uninstalling the app takes all of that with it; this file stays in Download.
 * A zip: [MARK] first (what it is), then `settings.json`, then the app's own files under `files/`. New kinds of files
 * go in by themselves: only what [skipped] names stays out.
 */
object AppBackup {
    const val MARK = "gbcam-backup.json"
    private const val SETTINGS = "settings.json"
    /** Written last: without it the file was cut off. */
    private const val END = "end"
    private const val VERSION = 1

    /** What a backup holds, for the window that asks. */
    data class About(val made: Long, val photos: Int, val frames: Int, val songs: Int, val three: Int)
    /** What came in. */
    data class Done(val photos: Int, val frames: Int, val songs: Int, val three: Int)
    class Damaged : Exception("That backup is damaged. Nothing changed.")

    /** Made again by itself (fonts), or only true at this moment (the song save that's open). */
    private fun skipped(path: String) = path.startsWith("fonts/") || path == "lsdj-open.sav" || path.startsWith("profile") || path.endsWith(".tmp")
    /** Folders this install was given: another one has to ask again. */
    private val phoneOnly = setOf("stereoTree", "lsdjTree", "wifiLogin")

    private fun tree(dir: File) = dir.walkTopDown().filter { it.isFile }.map { it.relativeTo(dir).invariantSeparatorsPath to it }.filterNot { skipped(it.first) }.sortedBy { it.first }.toList()
    private fun songs(paths: Collection<String>) = paths.count { it.startsWith("songs/") }
    private fun three(paths: Collection<String>) = paths.count { it.startsWith("stereo/") && !it.startsWith("stereo/.") }

    fun write(files: File, prefs: Map<String, *>, out: OutputStream, now: Long = System.currentTimeMillis(), progress: (Float) -> Unit = {}) {
        val all = tree(files); val names = all.map { it.first }
        ZipOutputStream(out.buffered()).use { z ->
            fun put(name: String, text: String) { z.putNextEntry(ZipEntry(name)); z.write(text.toByteArray()); z.closeEntry() }
            put(MARK, JSONObject().put("version", VERSION).put("made", now).put("photos", names.count { it.endsWith(".gbcl") })
                .put("frames", names.count { it.startsWith("frames/") && it.endsWith(".png") }).put("songs", songs(names)).put("three", three(names)).toString())
            put(SETTINGS, encode(prefs.filterKeys { it !in phoneOnly }))
            all.forEachIndexed { i, (n, f) ->
                // Gone in between (the bin emptied itself): left out.
                if (f.exists()) { z.putNextEntry(ZipEntry("files/$n")); f.inputStream().use { it.copyTo(z) }; z.closeEntry() }
                progress((i + 1f) / all.size)
            }
            put(END, "")
        }
    }

    /** What [input] holds, or null when it isn't one of ours. Reads only its start. */
    fun about(input: InputStream): About? = runCatching {
        ZipInputStream(input.buffered()).use { z ->
            if (z.nextEntry?.name != MARK) return null
            JSONObject(z.readBytes().decodeToString()).let { About(it.getLong("made"), it.optInt("photos"), it.optInt("frames"), it.optInt("songs"), it.optInt("three")) }
        }
    }.getOrNull()

    /**
     * Unpacks [input] into [room] first, so a cut-off file changes nothing, then adds what isn't here yet to [files].
     * Nothing here goes or is written over. Returns what came in and the settings to put in place ([Done], prefs):
     * all of the backup's with [settings], else only what this phone has none of; made palettes and unlocked consoles
     * of both are kept.
     */
    fun restore(input: InputStream, room: File, files: File, here: Map<String, *>, settings: Boolean, now: Long = System.currentTimeMillis()): Pair<Done, Map<String, Any>> {
        room.deleteRecursively(); room.mkdirs()
        try {
            val prefs = unpack(input, room)
            val from = File(room, "files")
            val moved = frames(File(from, "frames"), File(files, "frames"))
            val photos = library(File(from, "library"), File(files, "library"), now)
            // The still points of 3D photos and the bin of theirs: ours stay, the others join.
            lines(File(from, "stereo-depth.txt"), File(files, "stereo-depth.txt")) { it }
            val fresh = tree(File(from, "stereo")).map { it.first }.filterNot { File(files, "stereo/$it").exists() }.toSet()
            val binned = StereoBin.read(File(from, "stereo/.bin.txt")).filterKeys { it in fresh }.mapValues { now }
            if (binned.isNotEmpty()) File(files, "stereo/.bin.txt").let { it.parentFile!!.mkdirs(); StereoBin.write(it, binned + StereoBin.read(it)) }
            File(from, SongList.FILE).takeIf { it.exists() }?.let { f -> val to = File(files, SongList.FILE); if (to.exists()) { to.writeText(SongList.encode(SongList.both(SongList.decode(to.readText()), SongList.decode(f.readText())))) } }
            val came = tree(from).filterNot { it.first.startsWith("frames/") || it.first.startsWith("library/") }.mapNotNull { (n, f) ->
                val to = File(files, n); if (to.exists()) null else { to.parentFile?.mkdirs(); f.copyTo(to); n } }
            return Done(photos, moved.size, songs(came), three(came)) to merge(prefs, here, settings, moved)
        } finally { room.deleteRecursively() }
    }

    private fun unpack(input: InputStream, room: File): Map<String, Any> = try {
        var prefs: Map<String, Any>? = null; var whole = false
        ZipInputStream(input.buffered()).use { z ->
            if (z.nextEntry?.name != MARK) throw Damaged()
            while (true) { val e = z.nextEntry ?: break
                if (e.name == SETTINGS) { prefs = decode(z.readBytes().decodeToString()); continue }
                if (e.name == END) { whole = true; break }
                val n = e.name.removePrefix("files/")
                if (e.isDirectory || n == e.name || skipped(n)) continue
                val f = File(room, "files/$n")
                // Never outside the folder, whatever a file calls itself.
                if (!f.canonicalPath.startsWith(File(room, "files").canonicalPath + File.separator)) throw Damaged()
                f.parentFile!!.mkdirs(); f.outputStream().use { z.copyTo(it) }
            }
        }
        prefs?.takeIf { whole } ?: throw Damaged()
    } catch (e: java.util.zip.ZipException) { throw Damaged() } catch (e: java.io.EOFException) { throw Damaged() } catch (e: org.json.JSONException) { throw Damaged() }

    /** Photos: one with the same picture stays as it is. What was in the bin starts its time there again. */
    private fun library(from: File, to: File, now: Long): Int {
        fun File.items() = listFiles { f -> f.name.endsWith(".gbcl") }.orEmpty().mapNotNull { f -> Library.decode(f.readBytes())?.let { f to it } }
        fun same(a: Library.Item, b: Library.Item) = a.width == b.width && a.height == b.height && a.pixels.contentEquals(b.pixels) && (a.color == null) == (b.color == null) && a.color?.over.contentEquals(b.color?.over) && a.parts?.size == b.parts?.size && Library.samePictures(a.parts, b.parts)
        val ours = to.items().groupBy { it.second.pixels.contentHashCode() }
        val bin = Library.binOf(from); val add = LinkedHashMap<Long, Long>(); var n = 0
        to.mkdirs()
        for ((f, item) in from.items()) {
            if (File(to, f.name).exists() || ours[item.pixels.contentHashCode()].orEmpty().any { same(it.second, item) }) continue
            f.copyTo(File(to, f.name)); n++
            if (item.id in bin) add[item.id] = now
        }
        if (add.isNotEmpty()) Library.binOf(to, Library.binOf(to) + add)
        return n
    }

    /** Frames and borders. Returns backup id → id here for the ones that came in. */
    private fun frames(from: File, to: File): Map<Long, Long> {
        val list = runCatching { KeptFrames.decode(File(from, "index.json").readText()) }.getOrDefault(emptyList())
        val ours = runCatching { KeptFrames.decode(File(to, "index.json").readText()) }.getOrDefault(emptyList())
        val bytes = ours.mapNotNull { k -> File(to, "${k.id}.png").takeIf { it.exists() }?.readBytes() }
        val all = ours.toMutableList(); val moved = LinkedHashMap<Long, Long>()
        to.mkdirs()
        for (k in list) {
            val png = File(from, "${k.id}.png").takeIf { it.exists() }?.readBytes() ?: continue
            if (bytes.any { it.contentEquals(png) }) continue
            val id = if (all.none { it.id == k.id }) k.id else all.maxOf { it.id } + 1
            File(to, "$id.png").writeBytes(png)
            all += k.copy(id = id, name = KeptFrames.freeName(k.name, all.map { it.name })); moved[k.id] = id
        }
        if (moved.isNotEmpty()) File(to, "index.json").writeText(KeptFrames.encode(all))
        return moved
    }

    private fun lines(from: File, to: File, map: (Map<String, Long>) -> Map<String, Long>) {
        val l = map(StereoBin.read(from)); if (l.isNotEmpty()) StereoBin.write(to, l + StereoBin.read(to))
    }

    /** The settings to put in place. [moved]: frames that got another number here. */
    internal fun merge(backup: Map<String, Any>, here: Map<String, *>, settings: Boolean, moved: Map<Long, Long>): Map<String, Any> {
        val out = HashMap<String, Any>()
        for ((k, v) in backup) if (k !in phoneOnly && (settings || here[k] == null)) out[k] = v
        for (k in listOf("myFrame", "around")) (out[k] as? Long)?.let { id -> moved[id]?.let { out[k] = it } }
        val names = (here["savedPalettes"] as? String).orEmpty().lines().filter { it.isNotBlank() }
        val more = (backup["savedPalettes"] as? String).orEmpty().lines().filter { l -> l.isNotBlank() && names.none { it.substringBefore('\t') == l.substringBefore('\t') } }
        if (names.isNotEmpty() || more.isNotEmpty()) out["savedPalettes"] = (names + more).joinToString("\n")
        val open = ((here["unlocked"] as? Set<*>).orEmpty() + (backup["unlocked"] as? Set<*>).orEmpty()).map { "$it" }.toSet()
        if (open.isNotEmpty()) out["unlocked"] = open
        val stars = ((here["favorites"] as? Set<*>).orEmpty() + (backup["favorites"] as? Set<*>).orEmpty()).map { "$it" }.toSet()
        if (stars.isNotEmpty()) out["favorites"] = stars
        val turns = LinkedHashMap<String, String>(); for (m in listOf(backup, here)) for (t in (m["turns"] as? Set<*>).orEmpty()) turns["$t".substringBefore(':')] = "$t"
        if (turns.isNotEmpty()) out["turns"] = turns.values.toSet()
        return out
    }

    internal fun encode(prefs: Map<String, *>): String = JSONObject().apply {
        for ((k, v) in prefs) when (v) {
            is Boolean -> put(k, JSONArray().put("b").put(v)); is Int -> put(k, JSONArray().put("i").put(v)); is Long -> put(k, JSONArray().put("l").put(v))
            // As text: JSON has no float, and a number would come back a little off.
            is Float -> put(k, JSONArray().put("f").put(v.toString())); is String -> put(k, JSONArray().put("s").put(v))
            is Set<*> -> put(k, JSONArray().put("t").put(JSONArray(v.map { "$it" })))
        }
    }.toString()
    internal fun decode(s: String): Map<String, Any> = JSONObject(s).let { o -> buildMap {
        for (k in o.keys()) { val a = o.getJSONArray(k)
            when (a.getString(0)) { "b" -> put(k, a.getBoolean(1)); "i" -> put(k, a.getInt(1)); "l" -> put(k, a.getLong(1)); "f" -> a.getString(1).toFloatOrNull()?.let { put(k, it) }
                "s" -> put(k, a.getString(1)); "t" -> put(k, a.getJSONArray(1).let { l -> (0 until l.length()).map { l.getString(it) }.toSet() }) } }
    } }
}
