package dev.oddgadgets.handheldstudio

import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.Deflater
import java.util.zip.Inflater
import org.json.JSONObject

/**
 * Photos as one file gb-printer-web's Import takes (its own .json, written from its code's description of it): the camera's pixels
 * as Game Boy tiles, so palettes and frames can still be changed there. Each picture's tiles are hex lines, deflated, under
 * their hash; `state` lists the pictures and the palette they're shown in. [read] takes such a file (its Export) back in.
 */
object GbPrinterWeb {
    class Pic(val photo: CameraSave.Photo, val title: String, val at: Long, val tags: List<String> = emptyList(), val favorite: Boolean = false, val turn: Int = 0)

    /** Its pictures are always 20 tiles wide. */
    fun fits(p: CameraSave.Photo) = p.stereo == null && p.width <= W && p.stills.none { it.width > W }

    private const val W = 160; private const val H = 144
    private const val FAVORITE = "__filter:favourite__"

    fun write(pics: List<Pic>, palette: Palette, out: Appendable, now: Long = System.currentTimeMillis()) {
        val short = "gbcam" + palette.name.lowercase(Locale.ROOT).filter { it in 'a'..'z' || it in '0'..'9' }
        val date = SimpleDateFormat("yyyy-MM-dd HH:mm:ss:SSS", Locale.US)
        val written = HashSet<String>(); val images = ArrayList<String>()
        out.append("{")
        /** The tiles of [px] in the file (once), and their hash. */
        fun tiles(px: ByteArray, w: Int, h: Int): Pair<String, Int> {
            val lines = lines(px, w, h); val packed = pack(lines.joinToString("\n")); val hash = hash(packed)
            if (written.add(hash)) out.append(quote(hash)).append(":").append(quote(packed)).append(",\n")
            return hash to lines.size
        }
        for (pic in pics) pic.photo.stills.let { stills -> stills.forEachIndexed { k, p ->
            val title = if (stills.size > 1) "${pic.title} ${k + 1}" else pic.title
            val tags = (if (pic.favorite) listOf(FAVORITE) else emptyList()) + pic.tags
            val meta = p.info?.let { i -> listOfNotNull(i.owner.ifEmpty { null }?.let { "\"userName\":" + quote(it) }, i.comment.ifEmpty { null }?.let { "\"comment\":" + quote(it) },
                i.shot.ifEmpty { null }?.let { "\"exposure\":" + quote(it) }, if (i.copy) "\"isCopy\":true" else null) }.orEmpty()
            // An animation's pictures a thousandth of a second apart, so they stay in order.
            fun common(hash: String) = "\"hash\":${quote(hash)},\"created\":${quote(date.format(Date(pic.at + k)))},\"title\":${quote(title)},\"frame\":null," +
                "\"tags\":[${tags.joinToString(",", transform = ::quote)}],\"lockFrame\":false,\"rotation\":${pic.turn and 3},\"mirror\":0,\"meta\":${if (meta.isEmpty()) "null" else meta.joinToString(",", "{", "}")}"
            val c = p.color?.flat()
            images += if (c == null || !c.complete) {
                val (hash, n) = tiles(p.pixels, p.width, p.height)
                "{\"type\":\"mono\",${common(hash)},\"lines\":$n,\"palette\":${quote(short)},\"invertPalette\":false,\"framePalette\":null,\"invertFramePalette\":false}"
            } else {
                val on = (0..3).filter { c.layers[it] != null }; val hashes = on.associateWith { tiles(c.layers[it]!!, c.width, c.height).first }
                // Black to white in each colour, as strong as it was set here. Ours by brightness has no twin there: multiplied is the nearest.
                val strong = on.joinToString(",") { ch -> "\"${"rgbn"[ch]}\":" + (0..3).map { (it * 85 * c.gains[ch]).toInt().coerceIn(0, 255) } }
                val blend = when (c.mix) { ColorCombine.Mix.SCREEN -> "screen"; ColorCombine.Mix.OVERLAY -> "overlay"; ColorCombine.Mix.SOFT -> "softlight"; else -> "multiply" }
                "{\"type\":\"rgbn\",${common(hash(hashes.values.joinToString() + strong + blend))},\"palette\":{$strong,\"blend\":\"$blend\"},\"hashes\":{${hashes.entries.joinToString(",") { "\"${"rgbn"[it.key]}\":\"${it.value}\"" }}}}"
            }
        } }
        out.append("\"state\":{\"images\":[").append(images.joinToString(",\n")).append("],\n\"palettes\":[{\"shortName\":${quote(short)},\"name\":${quote(palette.name)},\"palette\":[")
            .append(palette.colors.joinToString(",") { "\"#%06x\"".format(Locale.US, it) }).append("],\"origin\":\"Handheld Studio\",\"isPredefined\":false}],\"lastUpdateUTC\":${now / 1000}}}")
    }

    /** Whether [data] could be such a file: only then is it worth reading as text. */
    fun looksLike(data: ByteArray): Boolean {
        if ((data.firstOrNull { it > 32 } ?: return false) != '{'.code.toByte()) return false
        val key = "\"images\"".toByteArray()
        return (0..data.size - key.size).any { i -> data[i] == key[0] && key.indices.all { data[i + it] == key[it] } }
    }

    /** The pictures in a file of its Export, in its order, and how many couldn't be read (their tiles aren't in the file). Null when it's another file. */
    fun read(text: String): Pair<List<Pic>, Int>? {
        val all = runCatching { JSONObject(text) }.getOrNull() ?: return null
        val images = all.optJSONObject("state")?.optJSONArray("images") ?: return null
        val out = ArrayList<Pic>(); var lost = 0
        for (i in 0 until images.length()) {
            val o = images.optJSONObject(i) ?: continue
            val pic = runCatching { pic(all, o, out.size) }.getOrNull()
            if (pic == null) lost++ else out += pic
        }
        return out to lost
    }

    private fun pic(all: JSONObject, o: JSONObject, n: Int): Pic? {
        val hashes = o.optJSONObject("hashes"); val meta = o.optJSONObject("meta")
        val framed = !o.isNull("frame") && o.optString("frame").isNotEmpty()
        val color: ColorCombine.Layers?; val px: ByteArray; val w: Int; val h: Int
        if (hashes == null) {
            val t = tiles(all, o.getString("hash")) ?: return null
            val c = if (framed || bare(t)) middle(t) else null
            color = null; px = c ?: t; w = if (c != null) 128 else W; h = px.size / w
        } else {
            val t = "rgbn".map { ch -> hashes.optString("$ch").ifEmpty { null }?.let { tiles(all, it) } }; val on = t.filterNotNull()
            if (on.isEmpty() || on.any { it.size != on[0].size }) return null
            val cut = on[0].size == W * H && (framed || on.all(::bare)); w = if (cut) 128 else W
            val layers = t.map { l -> l?.let { if (cut) middle(it) else it } }; h = layers.firstNotNullOf { it }.size / w
            val p = o.optJSONObject("palette")
            val gains = FloatArray(4) { k -> p?.optJSONArray("rgbn"[k].toString())?.let { a -> (0 until a.length()).maxOfOrNull { a.optInt(it) } }?.let { it / 255f } ?: 1f }
            val mix = when (p?.optString("blend")) { "screen" -> ColorCombine.Mix.SCREEN; "overlay" -> ColorCombine.Mix.OVERLAY; "softlight" -> ColorCombine.Mix.SOFT; else -> ColorCombine.Mix.MULTIPLY }
            // One or two colours only: a grey photo of the first.
            color = ColorCombine.Layers(w, h, layers, gains, mix).takeIf { it.complete }; px = color?.grey() ?: layers.firstNotNullOf { it }
        }
        val tags = o.optJSONArray("tags")?.let { a -> List(a.length()) { a.optString(it) } }.orEmpty()
        val info = meta?.let { PhotoInfo(it.optString("userName"), it.optString("comment"), it.optBoolean("isCopy")).orNull() }
        return Pic(CameraSave.Photo(n, -1, w, h, px, deleted = false, empty = false, color = color, info = info), o.optString("title").trim(), time(o.optString("created")),
            tags.filter { !it.startsWith("__") }, FAVORITE in tags, o.optInt("rotation") and 3)
    }
    private fun time(s: String) = listOf("yyyy-MM-dd HH:mm:ss:SSS", "yyyy-MM-dd HH:mm:ss").firstNotNullOfOrNull { f -> runCatching { SimpleDateFormat(f, Locale.US).parse(s)?.time }.getOrNull() } ?: 0L

    /** The tiles kept under [hash] as pixels, 160 wide. */
    private fun tiles(all: JSONObject, hash: String): ByteArray? {
        val s = all.optString(hash).ifEmpty { return null }
        val text = if (s.length > 32 && s.take(32).all { it in '0'..'9' || it in 'A'..'F' || it in 'a'..'f' }) s else unpack(s)
        val lines = text.split('\n').map { it.filterNot(Char::isWhitespace) }.filter { it.length == 32 }
        if (lines.size < 20 || lines.size > 20 * 64) return null
        val b = ByteArray(lines.size / 20 * 320) { (Character.digit(lines[it / 16][it % 16 * 2], 16) shl 4 or Character.digit(lines[it / 16][it % 16 * 2 + 1], 16)).toByte() }
        return GbPicture.decodeTiles(b, 0, W, lines.size / 20 * 8)
    }
    private fun unpack(s: String): String {
        val inf = Inflater(); val o = java.io.ByteArrayOutputStream(); val b = ByteArray(8192)
        try { inf.setInput(s.toByteArray(Charsets.ISO_8859_1))
            while (!inf.finished() && o.size() < 1 shl 20) { val k = inf.inflate(b); if (k == 0 && (inf.needsInput() || inf.needsDictionary())) break; o.write(b, 0, k) } } finally { inf.end() }
        return String(o.toByteArray(), Charsets.US_ASCII)
    }
    /** Nothing round the photo but one shade: no frame was printed with it. */
    private fun bare(px: ByteArray) = px.size == W * H && px.indices.all { i -> val x = i % W; val y = i / W; x in 16 until 144 && y in 16 until 128 || px[i] == px[0] }
    /** The camera's own part of a whole picture. */
    private fun middle(px: ByteArray): ByteArray? = if (px.size != W * H) null else ByteArray(128 * 112) { px[(16 + it / 128) * W + 16 + it % 128] }

    /** One line of hex a tile, the photo in the middle of a 160 × 144 picture (taller when it is), black around it where a frame goes. */
    internal fun lines(px: ByteArray, w: Int, h: Int): List<String> {
        val full = if (h <= H) H else (h + 7) / 8 * 8; val x0 = (W - w) / 2; val y0 = (full - h) / 2
        val all = ByteArray(W * full) { 3 }
        for (y in 0 until h) px.copyInto(all, (y0 + y) * W + x0, y * w, (y + 1) * w)
        val t = GbPicture.encodeTiles(all, W, full)
        return List(t.size / 16) { n -> buildString(32) { for (k in 0 until 16) { val b = t[n * 16 + k].toInt() and 255; append("0123456789ABCDEF"[b shr 4]).append("0123456789ABCDEF"[b and 15]) } } }
    }

    /** Deflated, a character a byte. */
    private fun pack(s: String): String {
        val d = Deflater(8).apply { setStrategy(Deflater.FILTERED); setInput(s.toByteArray(Charsets.US_ASCII)); finish() }
        val b = ByteArray(4096); val o = java.io.ByteArrayOutputStream()
        try { while (!d.finished()) o.write(b, 0, d.deflate(b)) } finally { d.end() }
        return String(o.toByteArray(), Charsets.ISO_8859_1)
    }
    /** As its object-hash makes it for a text. */
    internal fun hash(s: String) = MessageDigest.getInstance("SHA-1").digest("string:${s.length}:$s".toByteArray()).joinToString("") { "%02x".format(it) }

    internal fun quote(s: String) = buildString(s.length + 2) {
        append('"')
        for (c in s) when { c == '"' || c == '\\' -> append('\\').append(c); c < ' ' || c in '\u007f'..'\u009f' -> append("\\u%04x".format(Locale.US, c.code)); else -> append(c) }
        append('"')
    }
}
