package dev.oddgadgets.handheldstudio

import java.io.ByteArrayOutputStream
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.roundToInt

/**
 * A song's notes as a MIDI file, read off the sound chip while LSDj plays it ([GbApu.onWrite]), so chains, tables, transposes and
 * grooves are all in it. What LSDj does there (seen in 9.4.2): a pulse or noise note is a trigger, volume steps never are; a wave
 * note is a volume and then its length, as its waves are set going again all the time; a sample is only waves, every 3 ms; slides
 * and vibrato move the pitch every 3 ms, chords and tables once a tick (some 20 ms).
 * Tracks: PU1, PU2, WAV, KIT (samples: which one can't be told, all on the bass drum's key) and NOI (higher noise, higher key: two
 * half tones to a key, as it goes from 5 Hz to 500 kHz). One tempo for the whole file: the times are right after a change of it too,
 * the bars aren't.
 */
class SongMidi(private val bpm: Int, /** Made by LSDj; the others set a wave going once a note. */ private val lsdj: Boolean = true) : ChipEar {
    /** [pitch]: where it is now, in keys; [bends]: when and how far from [key] it went. */
    class Note(val track: Int, val start: Double, var pitch: Double) { val key get() = first.roundToInt().coerceIn(0, 127); var first = pitch; var end = -1.0; var peak = 0; var level = 0; var moved = start; val bends = ArrayList<Pair<Double, Double>>(); /** It came out of the one before without being struck: a chord's next tone, a leap. */ var slid = false }
    /** What a track is called, the channel it plays on, and whether its notes bend. */
    class Part(val name: String, val channel: Int, val bends: Boolean)
    val notes = ArrayList<Note>()
    private val on = arrayOfNulls<Note>(5); private val quiet = DoubleArray(5) { -1.0 }
    private val low = IntArray(3); private val high = IntArray(3)
    private var noise = 0; private var hit = -1.0; private var waves = -1.0

    /** What sounds on [track] now. */
    fun now(track: Int): Note? = on[track]
    private fun pitch(c: Int): Double = key((if (c == 2) 65536.0 else 131072.0) / (2048 - (low[c] or (high[c] shl 8))))
    private fun key(hz: Double) = 69 + 12 * ln(hz / 440) / ln(2.0)

    private fun start(track: Int, t: Double, p: Double): Note { stop(track, t); quiet[track] = -1.0; return Note(track, t, p).also { on[track] = it; notes += it } }
    /** One that ends before it began was never a note. */
    private fun stop(track: Int, t: Double) { on[track]?.let { if (t <= it.start) notes.remove(it) else it.end = t }; on[track] = null }
    private fun move(track: Int, t: Double) { val n = on[track] ?: return; val p = pitch(track); if (p == n.pitch) return
        when {
            // Set right just after the note's trigger.
            t - n.start < 0.004 -> n.first = p
            // A leap out of rest is a note of its own; a slide or vibrato bends the one there is.
            abs(p - n.pitch) >= 0.8 && t - n.moved > 0.006 || abs(p - n.key) > BEND -> { val loud = n.level; start(track, t, p).let { it.peak = loud; it.slid = true }; return }
            else -> n.bends += t to p - n.key
        }
        n.pitch = p; n.moved = t }

    override fun write(t: Double, reg: Int, v: Int) {
        when (reg) {
            0x13, 0x18, 0x1D -> low[(reg - 0x13) / 5] = v
            // Triggers twice within a moment are one note.
            0x14, 0x19 -> { val c = (reg - 0x14) / 5; high[c] = v and 7; if (v and 0x80 != 0 && t - (on[c]?.start ?: -1.0) > 0.004) start(c, t, pitch(c)) else move(c, t) }
            // Setting a wave going comes with a made-up pitch in LSDj; the real one follows. Elsewhere it's a note, unless only its wave changed.
            0x1E -> { high[2] = v and 7; if (v and 0x80 == 0) move(2, t) else if (!lsdj) { if (hit >= 0 || on[2]?.pitch != pitch(2)) start(2, t, pitch(2)); hit = -1.0 } }
            0x1B -> if (lsdj && hit >= 0) { stop(KIT, hit); start(2, hit, pitch(2)); hit = -1.0 }
            0x1C -> if (v and 0x60 != 0) hit = t
            0x30 -> if (lsdj) { if (hit >= 0 && t - hit > 0.004 && waves >= 0 && t - waves < 0.004) { stop(2, hit); start(KIT, hit, 36.0); hit = -1.0 }; waves = t }
            0x22 -> noise = v
            0x23 -> if (v and 0x80 != 0 && t - (on[NOI]?.start ?: -1.0) > 0.004) start(NOI, t, 24 + key(524288.0 / (if (noise and 7 == 0) 0.5 else (noise and 7).toDouble()) / (1 shl (noise shr 4) + 1)) / 2)
        }
    }
    override fun look(t: Double, level: (Int) -> Int) {
        for (track in 0..4) { val n = on[track] ?: continue
            n.level = if (track == KIT) (if (t - waves > 0.008) 0 else level(2)) else level(if (track == NOI) 3 else track)
            if (n.level > 0) { quiet[track] = -1.0; if (t - n.start < 0.1) n.peak = maxOf(n.peak, n.level) }
            // A wave is off for a moment whenever it's changed: only a silence that lasts ends the note. One still to swell isn't over.
            else if (n.peak > 0 || t - n.start > 0.1) { if (quiet[track] < 0) quiet[track] = t else if (t - quiet[track] > 0.009) stop(track, quiet[track]) }
        }
    }

    /** The notes that start before [until] (seconds), the first one at the very start. Null when there are none. */
    fun file(until: Double, name: String): ByteArray? = write(notes, until, name, bpm.toDouble(), PARTS)

    companion object {
        const val KIT = 3; const val NOI = 4; private const val BEND = 48; private const val BEAT = 480
        private val PARTS = listOf(Part("PU1", 0, true), Part("PU2", 1, true), Part("WAV", 2, true), Part("KIT", 9, false), Part("NOI", 3, false))

        /** [notes] as a file with a track for each of [parts] that plays ([Note.track]), [beats] to a bar. */
        fun write(notes: List<Note>, until: Double, name: String, bpm: Double, parts: List<Part>, beats: Int = 4): ByteArray? {
            val all = notes.filter { it.start < until && it.peak > 0 }; val zero = all.minOfOrNull { it.start } ?: return null
            val out = ByteArrayOutputStream(); fun tick(t: Double) = ((t - zero) * bpm / 60 * BEAT).roundToInt().coerceAtLeast(0)
            fun chunk(id: String, b: ByteArray) { out.write(id.toByteArray()); for (s in listOf(24, 16, 8, 0)) out.write(b.size shr s); out.write(b) }
            fun ByteArrayOutputStream.length(v: Int) { for (s in listOf(21, 14, 7)) if (v shr s != 0) write((v shr s and 127) or 128); write(v and 127) }
            fun ByteArrayOutputStream.meta(kind: Int, b: ByteArray) { write(0); write(0xFF); write(kind); length(b.size); write(b) }
            val tracks = parts.indices.mapNotNull { k -> all.filter { it.track == k }.takeIf { it.isNotEmpty() } }
            chunk("MThd", byteArrayOf(0, 1, 0, (tracks.size + 1).toByte(), (BEAT shr 8).toByte(), BEAT.toByte()))
            val beat = (60_000_000 / bpm).toInt()
            chunk("MTrk", ByteArrayOutputStream().apply { meta(3, name.toByteArray()); meta(0x51, byteArrayOf((beat shr 16).toByte(), (beat shr 8).toByte(), beat.toByte())); meta(0x58, byteArrayOf(beats.toByte(), 2, 24, 8)); meta(0x2F, ByteArray(0)) }.toByteArray())
            for (l in tracks) { val part = parts[l[0].track]; val ch = part.channel
                // What happens when; at one moment, notes end before the pitch is set and new ones start.
                val events = ArrayList<Triple<Int, Int, ByteArray>>(); fun bend(t: Int, order: Int, by: Double) { val v = (8192 + by / BEND * 8191).roundToInt().coerceIn(0, 16383); events += Triple(t, order, byteArrayOf((0xE0 or ch).toByte(), (v and 127).toByte(), (v shr 7).toByte())) }
                var bent = false
                for (n in l) { val from = tick(n.start); val to = maxOf(from + 1, tick(if (n.end > 0) minOf(n.end, until) else until))
                    val off = if (part.bends) n.first - n.key else 0.0
                    if (bent || abs(off) > 0.02) { bend(from, 1, off); bent = abs(off) > 0.02 }
                    events += Triple(from, 2, byteArrayOf((0x90 or ch).toByte(), n.key.toByte(), (n.peak * 127 / 15).coerceIn(1, 127).toByte()))
                    for ((t, by) in n.bends) if (t < until) { bend(tick(t), 3, by); bent = true }
                    events += Triple(to, 0, byteArrayOf((0x80 or ch).toByte(), n.key.toByte(), 0)) }
                chunk("MTrk", ByteArrayOutputStream().apply { meta(3, part.name.toByteArray())
                    // How far a full bend goes, in half tones.
                    if (part.bends) for ((c, v) in listOf(101 to 0, 100 to 0, 6 to BEND, 38 to 0)) { write(0); write(0xB0 or ch); write(c); write(v) }
                    var at = 0; for ((t, _, b) in events.sortedWith(compareBy({ it.first }, { it.second }))) { length(t - at); at = t; write(b) }
                    meta(0x2F, ByteArray(0)) }.toByteArray()) }
            return out.toByteArray()
        }
        /** The tempo a song starts at: 40 to 255, and 256 to 295 as 0 to 39. Its own, or a T command's in the first step (where that's known: format 9). */
        fun tempo(song: ByteArray): Int { fun at(i: Int) = song[i].toInt() and 255
            val t = if (at(LsdjSave.SONG - 1) < 9) null else (0..3).firstNotNullOfOrNull { ch -> val chain = at(0x1290 + ch); val phrase = if (chain < 0x80) at(0x2080 + chain * 16) else 255; if (phrase < 255 && at(0x4000 + phrase * 16) == 0x10) at(0x4FF0 + phrase * 16) else null }
            return (t ?: at(0x3FB4)).let { if (it < 40) it + 256 else it } }
    }
}
