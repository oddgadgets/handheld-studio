package dev.oddgadgets.handheldstudio

/** A song the Songs page can play, keep and make a file of: LSDj's ([LsdjSave.SongFile]) or Mario Paint's ([PaintSong]). */
interface Tune {
    val name: String
    /** As a file of its own, and what that's called. */
    val fileName: String
    fun bytes(): ByteArray
    /** Where its audio goes in Download/Handheld Studio. */
    val folder: String
    /** Whether [file] (kept before) is this song. */
    fun same(file: ByteArray): Boolean = file.contentEquals(bytes())
    fun named(name: String): Tune
    /** Known by its notes, whatever it's called: what an animation keeps of its song. */
    val key: String
}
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
