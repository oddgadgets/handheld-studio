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
    /** Whether [file] (kept before) is this song. */
    fun same(file: ByteArray): Boolean = file.contentEquals(bytes())
    fun named(name: String): Tune
    /** Known by its notes, whatever it's called: what an animation keeps of its song. */
    val key: String
}
/** The line under a song's name, the same for all of them: what it was made with, its length if known, then [more]. */
fun Tune.about(more: String? = null) = about(program, seconds, more)
fun about(program: String, seconds: Double? = null, more: String? = null): String =
    listOfNotNull(tr(program), seconds?.let { s -> Math.round(s).toInt().coerceAtLeast(1).let { "%d:%02d".format(it / 60, it % 60) } }, more).joinToString(" · ")
internal fun tuneKey(vararg b: ByteArray) = java.security.MessageDigest.getInstance("SHA-1").also { d -> b.forEach(d::update) }.digest().take(8).joinToString("") { "%02x".format(it) }

/** One song and what it takes to hear it. All sound is stereo, 16-bit, at 44100. */
interface TunePlayer {
    /** What each channel is called when they're saved one by one. */
    val channels: List<String>
    /** Plays it as it's made: a quarter second at a time, with the time so far. */
    fun stream(cancel: () -> Boolean, hum: () -> Boolean, onChunk: (ShortArray, Double) -> Unit)
    /** For a file: [mix], or each channel [apart]. [onePass]: once round. */
    fun record(maxSeconds: Int, onePass: Boolean, hum: Boolean, progress: (Float) -> Unit, cancel: () -> Boolean, apart: ((List<ShortArray>) -> Unit)?, mix: (ShortArray) -> Unit): LsdjPlayer.Length
    /** Its notes as a MIDI file; null when there are none. */
    fun midi(maxSeconds: Int, onePass: Boolean, progress: (Float) -> Unit, cancel: () -> Boolean): ByteArray?
}

/** [f] on the user's own LSDj. */
class LsdjTune(private val player: LsdjPlayer, private val f: LsdjSave.SongFile) : TunePlayer {
    private val save get() = LsdjSave.empty(f.song).bytes
    override val channels = listOf("PU1", "PU2", "WAV", "NOI")
    override fun stream(cancel: () -> Boolean, hum: () -> Boolean, onChunk: (ShortArray, Double) -> Unit) = player.stream(save, cancel = cancel, hum = hum, onChunk = onChunk)
    override fun record(maxSeconds: Int, onePass: Boolean, hum: Boolean, progress: (Float) -> Unit, cancel: () -> Boolean, apart: ((List<ShortArray>) -> Unit)?, mix: (ShortArray) -> Unit) =
        player.record(save, maxSeconds, progress = progress, cancel = cancel, hum = hum, onePass = onePass, apart = apart, mix = mix)
    override fun midi(maxSeconds: Int, onePass: Boolean, progress: (Float) -> Unit, cancel: () -> Boolean): ByteArray? {
        val notes = SongMidi(SongMidi.tempo(f.song))
        val len = player.record(save, maxSeconds, onePass = onePass, progress = progress, cancel = cancel, notes = notes) { }
        return if (cancel()) null else notes.file(len.frames.toDouble() / player.rate - if (len.looped) len.fade else 0.0, f.name.ifBlank { "song" })
    }
}
