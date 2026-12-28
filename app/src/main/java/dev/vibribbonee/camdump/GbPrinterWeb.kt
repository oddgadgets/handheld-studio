package dev.vibribbonee.camdump

import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.Deflater

/**
 * Photos as one file gb-printer-web's Import takes (its own .json, written from its code's description of it): the camera's pixels
 * as Game Boy tiles, so palettes and frames can still be changed there. Each picture's tiles are hex lines, deflated, under
 * their hash; `state` lists the pictures and the palette they're shown in.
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
            val c = p.color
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
            .append(palette.colors.joinToString(",") { "\"#%06x\"".format(Locale.US, it) }).append("],\"origin\":\"GBCam\",\"isPredefined\":false}],\"lastUpdateUTC\":${now / 1000}}}")
    }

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
