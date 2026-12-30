package dev.oddgadgets.handheldstudio

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Saves into the phone's shared Pictures/Handheld Studio and Download/Handheld Studio folders (no permission needed on Android 10+). */
object Storage {
    const val FOLDER = "Handheld Studio"

    fun stamp(): String = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())

    /** The names (without .png) of the pictures Handheld Studio already saved, in any of its folders. */
    fun savedNames(context: Context): Set<String> = runCatching {
        context.contentResolver.query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, arrayOf(MediaStore.Images.Media.DISPLAY_NAME),
            "${MediaStore.Images.Media.RELATIVE_PATH} LIKE ?", arrayOf("${Environment.DIRECTORY_PICTURES}/$FOLDER/%"), null)?.use { c ->
            buildSet { while (c.moveToNext()) add(c.getString(0).substringBeforeLast('.')) }
        }.orEmpty()
    }.getOrDefault(emptySet())

    /** A name that's the same every time the same picture is saved the same way, so Save all can skip it. */
    fun contentName(stem: String, bitmap: Bitmap): String {
        val px = IntArray(bitmap.width * bitmap.height).also { bitmap.getPixels(it, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height) }
        return "$stem-%08x".format(px.contentHashCode() xor (bitmap.width * 31 + bitmap.height))
    }

    /**
     * The one MediaStore writer: a pending entry in [collection] at [folder], filled by [body], then shown. If writing
     * fails the half-made entry is removed, so no empty file is left in the phone's gallery or Download.
     */
    private fun write(context: Context, collection: Uri, folder: String, fileName: String, mime: String, body: (java.io.OutputStream) -> Unit): Uri {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, folder)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(collection, values) ?: error("Couldn't create $fileName")
        try {
            (resolver.openOutputStream(uri) ?: error("Couldn't write $fileName")).use(body)
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (e: Throwable) { runCatching { resolver.delete(uri, null, null) }; throw e }
        return uri
    }
    private fun under(top: String, sub: String) = "$top/$FOLDER" + if (sub.isEmpty()) "" else "/$sub"

    fun savePng(context: Context, bitmap: Bitmap, name: String, subfolder: String): Uri =
        write(context, MediaStore.Images.Media.EXTERNAL_CONTENT_URI, under(Environment.DIRECTORY_PICTURES, subfolder), "$name.png", "image/png") {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }

    fun saveSav(context: Context, data: ByteArray, name: String): Uri = saveDownload(context, data, "$name.sav")

    /** [data] as [fileName] in Download/Handheld Studio, or a folder in it ([sub]). */
    fun saveDownload(context: Context, data: ByteArray, fileName: String, sub: String = "", mime: String = "application/octet-stream"): Uri =
        write(context, MediaStore.Downloads.EXTERNAL_CONTENT_URI, under(Environment.DIRECTORY_DOWNLOADS, sub), fileName, mime) { it.write(data) }

    /** A big one, written as it's made ([body]). */
    fun saveDownload(context: Context, fileName: String, mime: String, sub: String = "", body: (java.io.OutputStream) -> Unit): Uri =
        write(context, MediaStore.Downloads.EXTERNAL_CONTENT_URI, under(Environment.DIRECTORY_DOWNLOADS, sub), fileName, mime, body)

    data class Taken(val name: String, val uri: Uri, val at: Long, val size: Long)
    /** The 3D photos Handheld Studio took (Download/Handheld Studio/3D, `.MPO`): ones thrown away with another app are gone from it. */
    fun taken3d(context: Context): List<Taken> = runCatching {
        val c = MediaStore.Downloads.EXTERNAL_CONTENT_URI
        context.contentResolver.query(c, arrayOf(MediaStore.Downloads._ID, MediaStore.Downloads.DISPLAY_NAME, MediaStore.Downloads.DATE_ADDED, MediaStore.Downloads.SIZE),
            "${MediaStore.Downloads.RELATIVE_PATH} = ?", arrayOf("${Environment.DIRECTORY_DOWNLOADS}/$FOLDER/3D/"), null)?.use { q -> buildList {
            while (q.moveToNext()) { val n = q.getString(1) ?: continue
                if (n.endsWith(".mpo", true)) add(Taken(n, android.content.ContentUris.withAppendedId(c, q.getLong(0)), q.getLong(2) * 1000, q.getLong(3))) } } }
    }.getOrNull().orEmpty()

    /** A file of Handheld Studio's as a link another app can read (the share sheet's): the one place it's made. */
    fun uriOf(context: Context, f: File): android.net.Uri = androidx.core.content.FileProvider.getUriForFile(context, context.packageName + ".files", f)

    /** The one folder share sheets read from, emptied first: what was shared before goes. */
    fun shareDir(context: Context): File = File(context.cacheDir, "share").apply { mkdirs(); listFiles()?.forEach { it.delete() } }

    /** [name], or "name (2)" and so on when it's among [taken]; it's added to them. */
    fun free(name: String, taken: MutableSet<String>): String {
        var n = name; var k = 2; val ext = name.substringAfterLast('.', "").let { if (it.isEmpty()) "" else ".$it" }
        while (!taken.add(n.lowercase())) n = "${name.removeSuffix(ext)} (${k++})$ext"
        return n
    }
    /** Android's share sheet can't carry a whole library: more than this goes as one `.zip`. */
    const val SHARE_MOST = 100
    /** [n] PNGs for one share sheet, made one at a time ([picture]); replaces whatever was shared before. */
    fun sharePngs(dir: File, n: Int, name: (Int) -> String, picture: (Int) -> Bitmap, progress: (Float) -> Unit = {}): List<File> =
        shareFiles(dir, n, { "${name(it)}.png" }, { i, o -> picture(i).compress(Bitmap.CompressFormat.PNG, 100, o) }, progress)
    /** The same for whatever [write] puts in each, under its whole [name]. */
    fun shareFiles(dir: File, n: Int, name: (Int) -> String, write: (Int, java.io.OutputStream) -> Unit, progress: (Float) -> Unit = {}): List<File> {
        val taken = HashSet<String>()
        fun each(put: (String, Int) -> Unit) = repeat(n) { put(free(name(it), taken), it); progress((it + 1f) / n) }
        if (n <= SHARE_MOST) return ArrayList<File>().also { l -> each { f, i -> l += File(dir, f).also { to -> to.outputStream().use { write(i, it) } } } }
        val zip = File(dir, "Photos.zip")
        java.util.zip.ZipOutputStream(zip.outputStream().buffered()).use { z -> z.setLevel(0)
            each { f, i -> z.putNextEntry(java.util.zip.ZipEntry(f)); write(i, z); z.closeEntry() } }
        return listOf(zip)
    }

    /**
     * Picture bytes made elsewhere (a GIF, a JPEG) as [fileName] in Pictures/Handheld Studio, or a folder in it ([sub]); a video
     * (a `video/` [mime]) the same way in Movies/Handheld Studio.
     */
    fun saveImage(context: Context, data: ByteArray, fileName: String, mime: String, sub: String = ""): Uri {
        val video = mime.startsWith("video/")
        return write(context, if (video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            under(if (video) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES, sub), fileName, mime) { it.write(data) }
    }

    /** A file for one share sheet, in the share folder. */
    fun shareBytes(context: Context, name: String, data: ByteArray): File {
        val dir = shareDir(context)
        return File(dir, name).also { it.writeBytes(data) }
    }
}
