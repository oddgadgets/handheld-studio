package dev.oddgadgets.handheldstudio

import java.io.IOException
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * The sample kits in an LSDj game file, as LSDPatcher lays them out (MIT, Johan Kotlinski, see README): a kit fills a
 * 16 KB bank that starts with 60 40 (an unused one with FF FF): where each of its up to 15 samples ends, their names of 3
 * letters, the kit's of 6, then the samples, 4 bits a step at 11468 a second. Songs name a kit by its place among those
 * banks, so a kit never moves. Nothing of LSDj is shipped: it's the user's own file that changes.
 */
object LsdjKits {
    const val BANK = 0x4000
    const val SLOTS = 15
    const val RATE = 11468
    /** Bytes for samples in a kit; two steps a byte. */
    const val ROOM = 0x3FA0
    const val NAME = 6
    const val SAMPLE_NAME = 3
    /** Steps a sample is made of: one turn of the wave channel. */
    private const val WAVE = 32
    private const val DATA = 0x60; private const val NAMES = 0x22; private const val KIT_NAME = 0x52; private const val LOOPS = 0x5C; private const val VERSION = 0x5F

    /** [steps]: 0..15, 15 the highest. */
    class Sample(val name: String, val steps: ByteArray) {
        val bytes get() = steps.size / 2
        fun named(n: String) = Sample(n, steps)
    }
    /** [slot]: its number as songs know it. [loops]: which samples LSDj always loops, as it wrote it. */
    class Kit(val slot: Int, val name: String, val samples: List<Sample>, internal val loops: Int = 0) {
        val empty get() = samples.isEmpty() && name.isBlank()
        val free get() = ROOM - samples.sumOf { it.bytes }
        val full get() = samples.size >= SLOTS || free < WAVE / 2
        /** More at the end changes nothing for the ones there; with one gone the loops no longer point at the right ones. */
        fun plus(s: Sample) = Kit(slot, name, samples + s, loops)
        fun without(i: Int) = Kit(slot, name, samples.filterIndexed { k, _ -> k != i })
        fun with(i: Int, s: Sample) = Kit(slot, name, samples.mapIndexed { k, o -> if (k == i) s else o }, loops)
        fun named(n: String) = Kit(slot, n, samples, loops)
    }

    private fun u8(b: ByteArray, at: Int) = b[at].toInt() and 0xFF
    private fun u16(b: ByteArray, at: Int) = u8(b, at) or (u8(b, at + 1) shl 8)

    /** The banks that are kits or free to become one, in order: a kit's number is its place here. */
    fun banks(rom: ByteArray): List<Int> = (1 until rom.size / BANK).filter { b -> val a = u8(rom, b * BANK); val c = u8(rom, b * BANK + 1); a == 0x60 && c == 0x40 || a == 0xFF && c == 0xFF }

    /** LSDj 9.2 and up play a wave one step late, so kits for it are stored turned by one (and marked so). */
    private fun turned(rom: ByteArray): Boolean {
        val v = Regex("(\\d+)\\.(\\d+)").find(String(rom, 0x134, 15, Charsets.US_ASCII)) ?: return true
        return v.groupValues[1].toInt() * 100 + v.groupValues[2].toInt() >= 902
    }

    fun read(rom: ByteArray): List<Kit> = banks(rom).mapIndexed { n, b -> read(rom, n, b * BANK) }
    private fun read(rom: ByteArray, slot: Int, at: Int): Kit {
        if (u8(rom, at) == 0xFF) return Kit(slot, "", emptyList())
        fun text(from: Int, n: Int) = String(rom, from, n, Charsets.ISO_8859_1).substringBefore('\u0000').filter { it in ' '..'~' }
        val turned = u8(rom, at + VERSION) == 1
        val samples = ArrayList<Sample>()
        for (i in 0 until SLOTS) {
            val from = u16(rom, at + 2 * i) - 0x4000; val to = u16(rom, at + 2 * i + 2) - 0x4000
            if (from < DATA || to <= from || to > BANK) break
            val raw = ByteArray((to - from) * 2) { k -> (u8(rom, at + from + k / 2) shr (if (k % 2 == 0) 4 else 0) and 15).toByte() }
            samples += Sample(text(at + NAMES + i * SAMPLE_NAME, SAMPLE_NAME).trimEnd('-', ' '), if (turned) ByteArray(raw.size) { k -> val w = k / WAVE * WAVE
                (15 - raw[if (w + WAVE <= raw.size) w + (k - w + 1) % WAVE else k]).toByte() } else raw)
        }
        return Kit(slot, text(at + KIT_NAME, NAME).trimEnd(), samples, u16(rom, at + LOOPS))
    }

    /** [rom] with [kit] in its place; everything else stays byte for byte. */
    fun write(rom: ByteArray, kit: Kit): ByteArray {
        if (kit.samples.size > SLOTS || kit.free < 0) throw IOException("That's more than fits in a kit.")
        val at = banks(rom)[kit.slot] * BANK; val out = rom.copyOf(); val turned = turned(rom)
        val fresh = u8(rom, at) == 0xFF
        for (k in DATA until BANK) out[at + k] = -1
        out[at] = 0x60; out[at + 1] = 0x40
        var pos = DATA
        for (i in 0 until SLOTS) {
            val s = kit.samples.getOrNull(i)
            s?.let { x -> for (k in x.steps.indices) { val w = k / WAVE * WAVE; val to = if (turned && w + WAVE <= x.steps.size) w + (k - w + 1) % WAVE else k
                val v = if (turned) 15 - x.steps[k] else x.steps[k].toInt(); val b = at + pos + to / 2
                out[b] = (if (to % 2 == 0) u8(out, b) and 0x0F or (v shl 4) else u8(out, b) and 0xF0 or v).toByte() }; pos += x.bytes }
            val end = if (s == null) 0 else 0x4000 + pos
            out[at + 2 * i + 2] = end.toByte(); out[at + 2 * i + 3] = (end shr 8).toByte()
            val n = s?.name?.padEnd(SAMPLE_NAME, '-') ?: "\u0000--"
            for (k in 0 until SAMPLE_NAME) out[at + NAMES + i * SAMPLE_NAME + k] = n[k].code.toByte()
        }
        val name = kit.name.padEnd(NAME); for (k in 0 until NAME) out[at + KIT_NAME + k] = name[k].code.toByte()
        out[at + LOOPS] = kit.loops.toByte(); out[at + LOOPS + 1] = (kit.loops shr 8).toByte()
        out[at + VERSION] = if (turned) 1 else if (fresh) 0 else rom[at + VERSION].takeIf { it.toInt() != 1 } ?: 0
        return summed(out)
    }

    /** The two sums in the header, right again ([rom] itself changes). */
    private fun summed(rom: ByteArray): ByteArray {
        var h = 0; for (i in 0x134 until 0x14D) h = h - rom[i] - 1
        rom[0x14D] = h.toByte()
        var s = 0; for (i in rom.indices) if (i != 0x14E && i != 0x14F) s += rom[i].toInt() and 0xFF
        rom[0x14E] = (s shr 8).toByte(); rom[0x14F] = s.toByte()
        return rom
    }

    /** [rom] with that kit free again. */
    fun clear(rom: ByteArray, slot: Int): ByteArray { val at = banks(rom)[slot] * BANK; return summed(rom.copyOf().also { it.fill(-1, at, at + BANK) }) }

    /** The kits [song] (unpacked) plays, by number. A kit instrument names two; a note plays a sample of the first (its high half), the second (its low half) or both. */
    fun used(song: ByteArray): Set<Int> = buildSet { for (k in 0 until 0xFF0) {
        val note = song[k].toInt() and 255; val i = song[0x7000 + k].toInt() and 255
        if (note == 0 || i >= 64 || song[0x3080 + 16 * i].toInt() != 2) continue
        if (note shr 4 != 0) add(song[0x3080 + 16 * i + 2].toInt() and 63); if (note and 15 != 0) add(song[0x3080 + 16 * i + 9].toInt() and 63)
    } }

    /** A name of 3 letters for a file's sound that the kit doesn't have yet. */
    fun nameFor(file: String, taken: Collection<String>): String {
        val n = file.substringBeforeLast('.').uppercase().filter { it in 'A'..'Z' || it in '0'..'9' }.take(SAMPLE_NAME).ifEmpty { "SMP" }
        if (n !in taken) return n
        return (2..99).map { k -> n.take(SAMPLE_NAME - "$k".length) + k }.firstOrNull { it !in taken } ?: n
    }

    /**
     * [pcm] (one channel, -1..1, [rate] a second) as LSDj plays it: silence at both ends off, as loud as it goes,
     * 11468 steps a second (or half that with [half], twice as long and duller; LSDj then plays it at half speed) in 16
     * levels, with a little noise so quiet parts don't turn to steps. No more than [room] bytes: the end fades out
     * there ([Made.cut]). Null when there's nothing to hear.
     */
    class Made(val steps: ByteArray, val cut: Boolean)
    fun make(pcm: FloatArray, rate: Int, half: Boolean, room: Int = ROOM, noise: java.util.Random = java.util.Random()): Made? {
        if (pcm.isEmpty() || room < WAVE / 2) return null
        val mean = pcm.average().toFloat(); val top = pcm.maxOf { abs(it - mean) }; if (top < 0.001f) return null
        val from = pcm.indexOfFirst { abs(it - mean) >= top / 16 }; val to = pcm.indexOfLast { abs(it - mean) >= top / 16 } + 1
        val out = if (half) RATE / 2 else RATE; val most = room / (WAVE / 2) * WAVE
        val want = ((to - from) * out.toLong() / rate).toInt().coerceAtLeast(1); val n = minOf(want, most)
        // Everything too high for the new rate out first, in the same go: a windowed sinc around each step.
        val step = rate.toDouble() / out; val cut = minOf(1.0, 1 / step) * 0.94; val reach = 16 / cut
        val made = FloatArray(n) { i -> val c = from + i * step; var sum = 0.0; var weight = 0.0
            for (k in kotlin.math.ceil(c - reach).toInt()..(c + reach).toInt()) { val d = k - c; val x = d * cut
                val w = (if (abs(x) < 1e-9) 1.0 else sin(PI * x) / (PI * x)) * (0.5 + 0.5 * cos(PI * d / reach)); weight += w
                if (k in pcm.indices) sum += w * (pcm[k] - mean) }
            (sum / weight).toFloat() }
        if (want > most) for (i in 0 until minOf(n, 256)) made[n - 1 - i] *= i / 256f
        val peak = made.maxOf { abs(it) }.takeIf { it > 0 } ?: return null
        var last = noise.nextFloat()
        // The rest of the last wave is silence.
        return Made(ByteArray((n + WAVE - 1) / WAVE * WAVE) { i -> val r = noise.nextFloat(); val d = last - r; last = r
            Math.round((if (i < n) made[i] / peak * 7.5f + d else 0f) + 7.5f).coerceIn(0, 15).toByte() }, want > most)
    }

    /** [s] to hear, one channel at [rate] a second: each step held, as the wave channel does. */
    fun heard(s: Sample, rate: Int = 44100, half: Boolean = false): ShortArray { val r = if (half) RATE / 2 else RATE
        return ShortArray((s.steps.size.toLong() * rate / r).toInt()) { i -> ((s.steps[(i.toLong() * r / rate).toInt()] - 7.5) / 7.5 * 14000).toInt().toShort() } }

    /**
     * [new], another version of LSDj, with the kits, fonts and palettes of [old] in it. Each kit keeps its number, so
     * songs still find it. Fonts and palettes stay [new]'s own when they can't be found in both ([Moved.look] false).
     */
    class Moved(val rom: ByteArray, val kits: Int, val look: Boolean)
    fun move(old: ByteArray, new: ByteArray): Moved {
        val a = banks(old); val b = banks(new); val mine = read(old).filter { !it.empty }
        if ((mine.maxOfOrNull { it.slot } ?: 0) >= b.size) throw IOException("That LSDj has no room for all your kits.")
        var out = new.copyOf()
        // Between two that store them alike, as they are; else made anew.
        for (k in mine) if (turned(old) == turned(new) || u8(old, a[k.slot] * BANK + VERSION) == 1 && turned(new)) old.copyInto(out, b[k.slot] * BANK, a[k.slot] * BANK, (a[k.slot] + 1) * BANK) else out = write(out, k)
        val look = look(old)?.let { o -> look(out)?.let { n -> if (o.palettes > n.palettes) null else o to n } }
        look?.let { (o, n) ->
            old.copyInto(out, n.gfx, o.gfx, o.gfx + GFX + 3 * FONT)
            old.copyInto(out, n.fontNames, o.fontNames, o.fontNames + 15)
            old.copyInto(out, n.colors, o.colors, o.colors + PALETTE * o.palettes)
            old.copyInto(out, n.paletteNames, o.paletteNames, o.paletteNames + 5 * o.palettes)
        }
        return Moved(summed(out), mine.size, look != null)
    }
    private const val GFX = 46 * 16; private const val FONT = 0xE96; private const val PALETTE = 40
    /** Where a version keeps its fonts and palettes, found by what's around them. */
    private class Look(val gfx: Int, val fontNames: Int, val colors: Int, val paletteNames: Int, val palettes: Int)
    private fun look(rom: ByteArray): Look? {
        if (rom.size < 31 * BANK) return null
        // Three font names of 4 and a 0, then the palettes' names, twice (the first time for a grey Game Boy).
        val names = (27 * BANK until 28 * BANK - 15).firstOrNull { i -> (0 until 15).all { k -> (rom[i + k].toInt() == 0) == (k % 5 == 4) } } ?: return null
        var n = 0; while (names + 19 + 5 * n < rom.size && rom[names + 19 + 5 * n].toInt() == 0) n++; n /= 2
        // The palettes end where the screens' backgrounds begin.
        val back = (BANK until 2 * BANK - 20).firstOrNull { i -> (0..16).all { rom[i + it].toInt() == 0 } && (17..19).all { rom[i + it].toInt() == 72 } } ?: return null
        val gfx = (30 * BANK until 31 * BANK - 4).firstOrNull { i -> rom[i].toInt() == 1 && rom[i + 1].toInt() == 46 && rom[i + 2].toInt() == 0 && rom[i + 3].toInt() == 1 } ?: return null
        val at = gfx + 2 + 8 * 16
        if (n == 0 || back - PALETTE * n < BANK || at + GFX + 3 * FONT > 31 * BANK) return null
        return Look(at, names, back - PALETTE * n, names + 15 + 5 * n, n)
    }
}
