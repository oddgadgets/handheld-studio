package dev.oddgadgets.handheldstudio

/** A song the Songs page can play, keep and make a file of: LSDj's ([LsdjSave.SongFile]) or Mario Paint's ([PaintSong]). */
interface Tune {
    val name: String
    /** As a file of its own, and what that's called. */
    val fileName: String
    fun bytes(): ByteArray
    /** What it was made with: said with every song ([about]), and where its audio goes in Download/Handheld Studio. */
    val program: String
    /** Once round, when that's known without playing it. */
    val seconds: Double? get() = null
    /** How long once round is, for one known to start over from its beginning. */
    val turn: Double? get() = null
    /** Whether [file] (kept before) is this song. */
    fun same(file: ByteArray): Boolean = file.contentEquals(bytes())
    fun named(name: String): Tune
    /** Who made it, when it says so. */
    val by: String? get() = null
    /** A file with more songs in it: all of them, in order; else only this one. */
    val all: List<Tune> get() = listOf(this)
    /** What it's called there, when it has a name of its own. */
    val own: String? get() = null
    /** The game or collection it's from, when it says so. */
    val album: String? get() = null
    /** What that file is called. */
    val title: String get() = name
    /** What plays it, when nothing else is needed for that; null: a game file is ([tunePlayer]). */
    fun player(): TunePlayer? = null
    /** Whether the Game Boy's hum can be in it. */
    val hums: Boolean get() = true
    /** What it can be written down as. */
    val scores: List<Score> get() = listOf(Score.MIDI)
    /** Known by its notes, whatever it's called: what an animation keeps of its song. */
    val key: String
}
/** The line under a song's name, the same for all of them: what it was made with, its length if known, how many there are, who by, then [more]. */
fun Tune.about(more: String? = null) = about(program, seconds, listOfNotNull(all.size.takeIf { it > 1 }?.let { tr("$it songs") }, by, more).joinToString(" · ").ifEmpty { null })
fun about(program: String, seconds: Double? = null, more: String? = null): String =
    listOfNotNull(tr(program), seconds?.let { s -> Math.round(s).toInt().coerceAtLeast(1).let { "%d:%02d".format(it / 60, it % 60) } }, more).joinToString(" · ")
/** A text in a song file; none when it's empty or "<?>", as GBS files write what they don't know. */
/** A name field of [len] bytes at [at], up to its first 0: GBS and Trackerboy keep their titles so. */
internal fun tuneText(b: ByteArray, at: Int, len: Int): String? = tuneText(b.copyOfRange(at, at + len).takeWhile { it.toInt() != 0 }.toByteArray())

internal fun tuneText(b: ByteArray, /** Keeps U+001F, which stands for a new line. */ breaks: Boolean = false): String? = String(b, Charsets.UTF_8).let { if ('\uFFFD' in it) String(b, Charsets.ISO_8859_1) else it }.filter { !it.isISOControl() || breaks && it == '\u001F' }.trim().takeIf { it.isNotEmpty() && it != "<?>" }
/** Song [i] of a file: its own name, else its number there. */
internal fun Tune.calledIn(i: Int) = own ?: tr("Song ${(this as? GbsSong)?.number ?: (i + 1)}")
/** [s] to sort by, so 2 comes before 10. */
internal fun natural(s: String) = Regex("\\d+").replace(s.lowercase()) { it.value.padStart(8, '0') }
/** As much of [s] as fits in [max], never half a letter. */
internal fun textBytes(s: String, max: Int): ByteArray { var t = s.trim(); while (t.toByteArray().size > max) t = t.dropLast(1); return t.toByteArray() }
internal fun tuneKey(vararg b: ByteArray) = java.security.MessageDigest.getInstance("SHA-1").also { d -> b.forEach(d::update) }.digest().take(8).joinToString("") { "%02x".format(it) }

/** One song and what it takes to hear it. All sound is stereo, 16-bit, at 44100. */
interface TunePlayer {
    /** How much of what was handed over is the song, and how many seconds of its end fade out. */
    class Length(val frames: Int, val fade: Double, /** It went round: the fade is the start of the repeat, and once round takes this many samples. */ val turn: Int = 0) { val looped get() = turn > 0 }
    /** What each channel is called when they're saved one by one. */
    val channels: List<String>
    /** Plays it as it's made: a quarter second at a time, with the time so far; [parts] gets the channels of it just before. */
    fun stream(cancel: () -> Boolean, hum: () -> Boolean, parts: PartsEar? = null, onChunk: (ShortArray, Double) -> Unit)
    /** For a file: [mix], or each channel [apart]. [onePass]: once round. */
    fun record(maxSeconds: Int, onePass: Boolean, hum: Boolean, progress: (Float) -> Unit, cancel: () -> Boolean, apart: ((List<ShortArray>) -> Unit)?, mix: (ShortArray) -> Unit): Length
    /** Its notes as a file; null when there are none. */
    fun score(kind: Score, maxSeconds: Int, onePass: Boolean, progress: (Float) -> Unit, cancel: () -> Boolean): ByteArray?
    companion object { /** How long one song goes on at most, in seconds, when nothing else ends it. */ const val LONGEST = 3600 }
}

/** Why a song can't be made into that, in words for the user. */
class Unmakable(why: String) : java.io.IOException(why)

/** A song written down instead of sounding: what the Audio window has next to the sound files. */
enum class Score(val label: String, val ending: String, val mime: String, val about: String) {
    MIDI("MIDI", "mid", "audio/midi", "The notes, for music software. Each channel is a track."),
    UGE(HugeSong.PROGRAM, HugeSong.ENDING, "application/octet-stream", "A song to go on with in hUGETracker or GB Studio. Samples stay behind."),
    GBS(GbsSong.PROGRAM, GbsSong.ENDING, "application/octet-stream", "Plays on a Game Boy and in anything that plays game music."),
}

/** The files songs are kept in, all kinds: the one place that knows them by their endings and by what's in them. */
object TuneFiles {
    private val PROGRAMS = mapOf("lsdsng" to LsdjSave.PROGRAM, "lsdprj" to LsdjSave.PROGRAM, PaintSong.ENDING to MarioPaint.NAME, GbsSong.ENDING to GbsSong.PROGRAM, HugeSong.ENDING to HugeSong.PROGRAM, TbmSong.ENDING to TbmSong.PROGRAM, VgmSong.ENDING to VgmSong.PROGRAM, VgmSong.PACKED to VgmSong.PROGRAM, FurSong.ENDING to FurSong.PROGRAM, MidiSong.ENDING to MidiSong.PROGRAM, "midi" to MidiSong.PROGRAM)
    /** What the app keeps them as. */
    val ENDINGS = PROGRAMS.keys - "lsdprj" - VgmSong.PACKED - MidiSong.ENDING - "midi"
    /** What a song file ending in [ending] was made with; null when that's no song. */
    fun program(ending: String): String? = PROGRAMS[ending.lowercase()]
    /** [data] as a song, called [stem] when it has no name of its own; null when it isn't one that says so (LSDj's don't: [LsdjSave.readFile]). */
    fun read(data: ByteArray, stem: String): Tune? = GbsSong.read(data, stem) ?: HugeSong.read(data, stem) ?: TbmSong.read(data, stem) ?: Carillon.read(data, stem) ?: VgmSong.read(data, stem) ?: FurSong.read(data, stem) ?: MidiSong.read(data, stem)
    /** One the app kept, by its [ending]. */
    fun kept(data: ByteArray, ending: String, stem: String): Tune? = when (ending) { PaintSong.ENDING -> PaintSong.read(data); "lsdsng" -> LsdjSave.readFile(data); else -> read(data, stem) }
    /** Every song in a zip, as they're shared, with the order and names of the lists in it; empty when [data] is none, or has none. */
    fun zipped(data: ByteArray): List<Tune> { if (data.size < 4 || data[0] != 'P'.code.toByte() || data[1] != 'K'.code.toByte()) return emptyList()
        val out = ArrayList<Pair<String, Tune>>(); val lists = ArrayList<Pair<String, ByteArray>>()
        java.util.zip.ZipInputStream(data.inputStream()).use { z -> while (true) { val e = runCatching { z.nextEntry }.getOrNull() ?: break; val file = e.name.substringAfterLast('/'); val ending = file.substringAfterLast('.', "").lowercase()
            val list = ending == "m3u"
            if (e.isDirectory || !list && (program(ending) == null || out.size >= 200) || list && lists.size >= 1000) continue
            val b = java.io.ByteArrayOutputStream(); val part = ByteArray(1 shl 14)
            runCatching { while (b.size() < if (list) LIST else BIGGEST) { val n = z.read(part); if (n < 0) break; b.write(part, 0, n) } }.onFailure { break }
            if (list) { lists += file to b.toByteArray(); continue }
            runCatching { kept(b.toByteArray(), if (ending == "lsdprj") "lsdsng" else ending, file.substringBeforeLast('.')) }.getOrNull()?.let { out += file.lowercase() to it } } }
        val named = GbsSong.lists(lists); return out.map { (file, t) -> if (t is GbsSong) named[file]?.let(t::with) ?: t else t } }
    private const val BIGGEST = 0x400000; private const val LIST = 0x10000
}
