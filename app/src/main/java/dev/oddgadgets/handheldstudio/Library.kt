package dev.oddgadgets.handheldstudio

import android.content.Context
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** The whole file or the one that was there: a phone that goes off or is full halfway never leaves half a file. */
internal fun File.writeSafely(b: ByteArray) {
    val t = File("$path.tmp")
    try { java.io.FileOutputStream(t).use { it.write(b); it.fd.sync() }; if (!t.renameTo(this)) throw java.io.IOException("Couldn't keep it.") }
    catch (e: Exception) { t.delete(); throw e }
}

/**
 * Photos kept on the phone: the camera's own pixel data (not a PNG), so they can still be shown in any palette, frame
 * and size, printed and shared, after the camera has been erased or the photo deleted. One small file per photo in
 * the app's private storage (128×112 pixels plus a few bytes).
 */
object Library {
    class Item(val id: Long, val savedAt: Long, val from: String, val width: Int, val height: Int, val pixels: ByteArray,
               val color: ColorCombine.Layers? = null, val binnedAt: Long? = null,
               /** An animation's frames or a merge's photos, and ms per frame (0 = a merge). */
               val parts: List<CameraSave.Part>? = null, val frameMs: Int = 0, val info: PhotoInfo? = null,
               /** The song under an animation's video ([Tune.key]). */ val song: String? = null) {
        /** The same picture with something else said about it. */
        fun with(from: String = this.from, binnedAt: Long? = null, info: PhotoInfo? = this.info, song: String? = this.song) = Item(id, savedAt, from, width, height, pixels, color, binnedAt, parts, frameMs, info, song)
        /** As a photo for the viewer, numbered after the camera's own. */
        fun photo(n: Int): CameraSave.Photo {
            val day = SimpleDateFormat(tr("d MMM"), Words.locale).format(Date(savedAt))
            // In the bin: crossed out like a deleted photo on the cartridge, until it's gone for good.
            return CameraSave.Photo(CameraSave.LIBRARY_BASE + n, -1, width, height, pixels, deleted = binnedAt != null, empty = false,
                label = "$from · $day", stem = "Handheld-Studio-library-$id", color = color, binnedAt = binnedAt, parts = parts, frameMs = frameMs, info = info, song = song)
        }
        /** In the Library's Mario Paint tab instead of between the photos. */
        val paint = MarioPaint.owns(width, height, parts, frameMs)
        fun samePicture(p: CameraSave.Photo) = p.width == width && p.height == height && p.pixels.contentEquals(pixels) && p.color?.over contentEquals color?.over && samePictures(parts, p.parts)
    }

    /** Two animations are only the same when every picture is; one on its own ([b] without) is found in the animation it starts, not the other way round. */
    fun samePictures(a: List<CameraSave.Part>?, b: List<CameraSave.Part>?) = b == null || a != null && a.size == b.size &&
        a.indices.all { a[it].pixels.contentEquals(b[it].pixels) && a[it].color?.over.contentEquals(b[it].color?.over) }

    private const val MAGIC = "GBCL"
    /** 1: grey photos. 2: adds the colour layers (a count, then per layer: channel, strength, pixels).
     *  3: adds the parts of an animation or merge (a count, then ms per frame (0 = merge), each part's size and pixels).
     *  4: after each part, its colour layers like in 2.
     *  5: ends with what the camera wrote down with it (owner, comment, how long it took, whether it was traded), empty if nothing.
     *  6: after each colour layers, what's drawn on them (its packed size, 0 = nothing). Only written when something is.
     *  7: ends with an animation's song. Only written when it has one. */
    private const val VERSION = 7
    const val COLOR = "Color photo"
    /** The largest side a kept picture can have (a long panorama). */
    const val MAX_SIDE = 8192

    private fun DataOutputStream.color(c: ColorCombine.Layers?, version: Int) {
        val layers = c?.layers?.withIndex()?.filter { it.value != null }.orEmpty()
        writeByte(layers.size)
        for ((ch, px) in layers) { writeByte(if (ch == 3) 3 or (c!!.mix.ordinal shl 4) else ch); writeFloat(c!!.gains[ch]); write(pack(px!!)) }
        if (version < 6 || layers.isEmpty()) return
        val o = c!!.over ?: run { writeInt(0); return }
        val packed = ByteArrayOutputStream().also { b -> DataOutputStream(java.util.zip.DeflaterOutputStream(b)).use { d -> o.forEach(d::writeInt) } }.toByteArray()
        writeInt(packed.size); write(packed)
    }
    private fun DataInputStream.pixels(n: Int): ByteArray {
        val packed = ByteArray((n + 3) / 4).also { readFully(it) }
        return ByteArray(n) { k -> ((packed[k / 4].toInt() shr ((k % 4) * 2)) and 3).toByte() }
    }
    private fun DataInputStream.color(w: Int, h: Int, version: Int): ColorCombine.Layers? {
        val n = readUnsignedByte(); if (n == 0) return null
        val layers = arrayOfNulls<ByteArray>(4); val gains = FloatArray(4) { 1f }; var mix = ColorCombine.Mix.BRIGHTNESS
        // The brightness photo's number also says how it goes in; versions before 0.4.67 take it as plain brightness.
        repeat(n) { val b = readUnsignedByte(); val ch = (b and 15).coerceIn(0, 3); ColorCombine.Mix.entries.getOrNull(b shr 4)?.let { if (ch == 3) mix = it }; gains[ch] = readFloat(); layers[ch] = pixels(w * h) }
        val size = if (version >= 6) readInt() else 0
        val over = if (size <= 0) null else DataInputStream(java.util.zip.InflaterInputStream(ByteArray(size.also { require(it <= available()) }).also { readFully(it) }.inputStream())).use { d -> IntArray(w * h) { d.readInt() } }
        return ColorCombine.Layers(w, h, layers.toList(), gains, mix, over)
    }

    fun encode(item: Item): ByteArray = ByteArrayOutputStream().also { bytes ->
        DataOutputStream(bytes).use { o ->
            // Without a drawing the file stays one that versions before 0.6.14 read too.
            val version = if (item.song != null) 7 else if (item.color?.over != null || item.parts.orEmpty().any { it.color?.over != null }) 6 else 5
            o.writeBytes(MAGIC); o.writeByte(version)
            o.writeLong(item.id); o.writeLong(item.savedAt); o.writeUTF(item.from)
            o.writeShort(item.width); o.writeShort(item.height)
            o.write(pack(item.pixels))
            o.color(item.color, version)
            val f = item.parts.orEmpty()
            o.writeShort(f.size)
            if (f.isNotEmpty()) { o.writeShort(item.frameMs); f.forEach { o.writeShort(it.width); o.writeShort(it.height); o.write(pack(it.pixels)); o.color(it.color, version) } }
            val about = item.info ?: PhotoInfo()
            o.writeUTF(about.owner); o.writeUTF(about.comment); o.writeUTF(about.shot); o.writeBoolean(about.copy)
            item.song?.let(o::writeUTF)
        }
    }.toByteArray()

    fun decode(data: ByteArray): Item? = runCatching {
        DataInputStream(data.inputStream()).use { i ->
            val magic = ByteArray(4).also { i.readFully(it) }
            val version = i.readUnsignedByte()
            if (String(magic, Charsets.US_ASCII) != MAGIC || version !in 1..VERSION) return null
            val id = i.readLong(); val at = i.readLong(); val from = i.readUTF()
            val w = i.readUnsignedShort(); val h = i.readUnsignedShort()
            if (w !in 1..MAX_SIDE || h !in 1..MAX_SIDE) return null
            val px = i.pixels(w * h)
            val color = if (version >= 2) i.color(w, h, version) else null
            var parts: List<CameraSave.Part>? = null; var ms = 0
            if (version >= 3) {
                val n = i.readUnsignedShort()
                if (n > 0) {
                    ms = i.readUnsignedShort()
                    parts = List(n) {
                        val pw = i.readUnsignedShort(); val ph = i.readUnsignedShort()
                        if (pw !in 1..MAX_SIDE || ph !in 1..MAX_SIDE) return null
                        CameraSave.Part(pw, ph, i.pixels(pw * ph), if (version >= 4) i.color(pw, ph, version) else null)
                    }
                }
            }
            val info = if (version >= 5) { val owner = i.readUTF(); val comment = i.readUTF(); val shot = i.readUTF(); PhotoInfo(owner, comment, i.readBoolean(), shot).orNull() } else null
            Item(id, at, from, w, h, px, color, parts = parts, frameMs = ms, info = info, song = if (version >= 7) i.readUTF() else null)
        }
    }.getOrNull()

    private fun dir(ctx: Context) = File(ctx.filesDir, "library").apply { mkdirs() }

    private fun put(ctx: Context, item: Item) = File(dir(ctx), "${item.id}.gbcl").writeSafely(encode(item))
    /** What was read before, by file: only new and changed ones are read again (a library can be thousands of photos). */
    private val known = java.util.concurrent.ConcurrentHashMap<String, Triple<Long, Long, Item>>()
    private fun item(f: File): Item? { val at = f.lastModified(); val n = f.length()
        known[f.path]?.let { (a, l, i) -> if (a == at && l == n) return i }
        return decode(f.readBytes())?.also { known[f.path] = Triple(at, n, it) } }

    /** Everything kept, newest first, the ones in the bin marked. Photos 24 h in the bin are deleted for good first. */
    fun load(ctx: Context, now: Long = System.currentTimeMillis()): List<Item> {
        val bin = readBin(ctx)
        val (old, keep) = bin.entries.partition { expired(it.value, now) }
        if (old.isNotEmpty()) { old.forEach { File(dir(ctx), "${it.key}.gbcl").delete() }; writeBin(ctx, keep.associate { it.key to it.value }) }
        val left = keep.associate { it.key to it.value }
        val files = dir(ctx).listFiles { f -> f.name.endsWith(".gbcl") }.orEmpty()
        if (known.size > files.size) known.keys.retainAll(files.map { it.path }.toSet())
        return files.mapNotNull(::item)
            .map { if (it.id in left) it.with(binnedAt = left[it.id]) else it }
            .sortedByDescending { it.savedAt }
    }

    // ----- the bin: removed photos stay 24 h, crossed out, so they can still be recovered -----

    /** Choices for how long the bin keeps photos, in hours: 0 = no bin (gone at once), -1 = until deleted by hand. */
    val BIN_HOURS = listOf(0, 1, 24, 168, -1)
    const val HOUR_MS = 60 * 60 * 1000L
    /** Set from the settings: how long the bin keeps photos. */
    @Volatile var binHours = 24
    fun expired(binnedAt: Long, now: Long, hours: Int = binHours) = hours >= 0 && now - binnedAt >= hours * HOUR_MS
    /** Hours left in the bin (at least 1), or null when the bin keeps photos until deleted by hand. */
    fun hoursLeft(binnedAt: Long, now: Long = System.currentTimeMillis(), hours: Int = binHours): Long? =
        if (hours < 0) null else ((hours * HOUR_MS - (now - binnedAt) + HOUR_MS - 1) / HOUR_MS).coerceAtLeast(1)

    /** id → when it went in the bin. */
    fun binOf(dir: File): Map<Long, Long> = runCatching {
        File(dir, "bin.txt").readLines().mapNotNull { l -> l.split(' ').takeIf { it.size == 2 }?.let { (a, b) -> a.toLongOrNull()?.let { id -> b.toLongOrNull()?.let { id to it } } } }.toMap()
    }.getOrDefault(emptyMap())
    fun binOf(dir: File, bin: Map<Long, Long>) = File(dir, "bin.txt").let { f ->
        if (bin.isEmpty()) { f.delete(); Unit } else f.writeSafely(bin.entries.joinToString("\n") { "${it.key} ${it.value}" }.toByteArray())
    }
    private fun readBin(ctx: Context) = binOf(dir(ctx))
    private fun writeBin(ctx: Context, bin: Map<Long, Long>) = binOf(dir(ctx), bin)
    fun bin(ctx: Context, ids: Collection<Long>, now: Long = System.currentTimeMillis()) = writeBin(ctx, readBin(ctx) + ids.associateWith { now })
    fun unbin(ctx: Context, ids: Collection<Long>) = writeBin(ctx, readBin(ctx) - ids.toSet())

    /** Four pixels per byte, like the camera packs them (values 0..3). */
    private fun pack(px: ByteArray) = ByteArray((px.size + 3) / 4).also { packed ->
        px.forEachIndexed { i, v -> packed[i / 4] = (packed[i / 4].toInt() or ((v.toInt() and 3) shl ((i % 4) * 2))).toByte() }
    }

    /** A colour picture: kept with its layers, [Item.pixels] its grey version. Same [id] replaces it. */
    fun addColor(ctx: Context, layers: ColorCombine.Layers, id: Long? = null, now: Long = System.currentTimeMillis(), savedAt: Long = now, name: String = COLOR,
                 /** A merge tweaked again keeps the photos it was made of. */
                 parts: List<CameraSave.Part>? = null): Item {
        val item = Item(id ?: (now * 100 + 97), savedAt, name, layers.width, layers.height, layers.grey(), layers, parts = parts)
        put(ctx, item)
        return item
    }

    private fun parts(from: List<CameraSave.Photo>) = from.map { CameraSave.Part(it.width, it.height, it.pixels.copyOf(), it.color) }

    /** An animation: the frames in order (all one size), [ms] each. */
    fun addAnimation(ctx: Context, frames: List<CameraSave.Photo>, ms: Int, id: Long? = null, now: Long = System.currentTimeMillis(), savedAt: Long = now,
                     name: String = "Animation", song: String? = null): Item {
        val first = frames[0]
        val item = Item(id ?: (now * 100 + 95), savedAt, name, first.width, first.height, first.pixels.copyOf(), parts = parts(frames), frameMs = ms.coerceAtLeast(1), song = song)
        put(ctx, item)
        return item
    }

    /** A merge (double exposure, HDR, panorama), keeping the photos it's made of so it can be split again. */
    fun addMerged(ctx: Context, px: ByteArray, w: Int, h: Int, label: String, from: List<CameraSave.Photo>, now: Long = System.currentTimeMillis(),
                  /** A merge of colour pictures, done channel by channel. */
                  color: ColorCombine.Layers? = null, id: Long? = null, savedAt: Long = now): Item {
        val item = Item(id ?: (now * 100 + 96), savedAt, label, w, h, px.copyOf(), color, parts = parts(from))
        put(ctx, item)
        return item
    }

    fun add(ctx: Context, p: CameraSave.Photo, now: Long = System.currentTimeMillis()): Item {
        val item = Item(now * 100 + (p.index % 100), now, p.title, p.width, p.height, p.pixels.copyOf(), info = p.info)
        put(ctx, item)
        return item
    }

    /** A photo from another app's library, with the day it was taken there. [n]: its place among those coming in now. */
    fun bring(ctx: Context, p: CameraSave.Photo, name: String, savedAt: Long, n: Int, now: Long): Item =
        Item((now + n) * 100 + 94, savedAt, name, p.width, p.height, p.pixels, p.color, parts = p.parts, frameMs = p.frameMs, info = p.info, song = p.song).also { put(ctx, it) }

    /** A new name for a kept photo (what it's listed and saved under); the rest stays as it was. */
    fun rename(ctx: Context, item: Item, name: String) = put(ctx, item.with(from = name))
    /** Another song for an animation; null for none. */
    fun song(ctx: Context, item: Item, key: String?) = put(ctx, item.with(song = key))

    /** Another comment with a kept photo; "" for none. */
    fun comment(ctx: Context, item: Item, text: String) =
        put(ctx, item.with(info = (item.info ?: PhotoInfo()).with(text)))

    fun remove(ctx: Context, id: Long) { File(dir(ctx), "$id.gbcl").delete(); unbin(ctx, listOf(id)) }
}

/** A bin time as shown in Settings: Instant, 1 h, 24 h, 7 days, Never. */
fun binLabel(hours: Int) = when (hours) { 0 -> "Instant"; -1 -> "Never"; 168 -> "7 days"; else -> "$hours h" }
