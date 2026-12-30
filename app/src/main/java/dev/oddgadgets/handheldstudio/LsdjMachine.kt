package dev.oddgadgets.handheldstudio

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * The owner's own LSDj running in [MiniGb], with picture and sound: the real thing, every screen and key as on a Game Boy.
 * It starts from [save] (a whole 128 KB save: LSDj's own file menu sees its songs); [save] after [stop] is what it holds
 * then. Runs on its own thread, kept in time by the sound (writing waits while the buffer is full). [onAudio] hears every
 * piece of sound it makes (for Record); [hum] is asked for each, so it can be switched while it runs.
 */
class LsdjMachine(rom: ByteArray, start: ByteArray, /** Runs as a Game Boy Color. */ val color: Boolean = false, private val hum: () -> Boolean,
                  /** Sees the song every half minute. */ private val past: LsdjPast = LsdjPast(), /** Whether [onAudio] wants each channel by itself too. */ private val apart: () -> Boolean = { false },
                  private val onAudio: (pcm: ShortArray, parts: List<ShortArray>?) -> Unit = { _, _ -> }) {
    private val gb = MiniGb(rom.size / 0x4000, SgbBorder.Header(rom).type, superGb = false, color = color) { n -> rom.copyOfRange(n * 0x4000, n * 0x4000 + 0x4000) }
    val rate = 44100
    /** The latest picture: 160 × 144 shades, 0 (lightest) to 3. Read it holding its lock, or it can be half of two. */
    val picture = ByteArray(160 * 144)
    /** The same as 15-bit colours when it runs as a Color ([picture]'s lock too). */
    val colors = IntArray(if (color) 160 * 144 else 0)
    /** Counts finished pictures: reading it redraws. */
    var frames by mutableIntStateOf(0); private set
    /** It ran into something it can't run (not LSDj, a bad file). */
    var failed by mutableStateOf(false); private set
    private val pad = PadQueue()
    /** The buttons held from now on: A B Select Start in the low four bits, Right Left Up Down in the high four. */
    fun press(mask: Int) { fingers = mask; press() }
    /** The same from a game controller or keyboard ([PadKeys]), next to what the fingers do. */
    fun pressKeys(mask: Int) { keys = mask; press() }
    /** What the fingers on the screen hold; [shown]: all that's held. */
    var fingers = 0; private set
    private var keys = 0; var shown by mutableIntStateOf(0); private set
    // One direction at a time.
    private fun press() { shown = if (keys and 0xF0 != 0) fingers and 0x0F or keys else fingers or keys; pad.press(shown); block = pad.block }
    /** What's plugged into its link port. */
    val link = LsdjLink()
    /** Channels that aren't heard ([GbApu.muted]). */
    var muted by mutableIntStateOf(0); private set
    fun mute(channels: Int) { muted = channels; gb.apu!!.muted = channels }
    /** Turns [channel] off or on. */
    fun mute1(channel: Int) = mute(muted xor (1 shl channel))
    /** Only [channel]; again: all of them. */
    fun solo(channel: Int) { val rest = 15 and (1 shl channel).inv(); mute(if (muted == rest) 0 else rest) }
    /** A block is marked in LSDj, as far as the buttons tell. */
    var block by mutableStateOf(false); private set
    internal fun shortcut(k: LsdjShortcut) { pad.combo(k.steps(pad.block)); block = pad.block }
    /** Each channel's wave, while it's shown. */
    val scope = SongScope()
    /** The sample that's heard now, counted from the last [start]. */
    val heard get() = runCatching { track?.playbackHeadPosition }.getOrNull() ?: 0
    @Volatile private var running = false
    @Volatile private var track: android.media.AudioTrack? = null
    private var thread: Thread? = null

    init {
        gb.apu = GbApu(rate, color); gb.draws = true
        start.copyInto(gb.saveRam, 0, 0, minOf(start.size, gb.saveRam.size))
        gb.onFrame = { synchronized(picture) { if (color) gb.colors.copyInto(colors) else gb.screen.copyInto(picture) }; frames++ }
    }

    fun start() {
        if (running || failed) return
        running = true
        thread = Thread({ loop() }, "lsdj").apply { priority = Thread.MAX_PRIORITY; start() }
    }

    /** Stops at once (what's waiting to be heard is dropped) and lets go of every button. */
    fun stop() {
        running = false; pad.clear(); fingers = 0; keys = 0; shown = 0; block = pad.block
        track?.let { runCatching { it.pause(); it.flush() } }
        thread?.join(2000); thread = null
    }

    /** What the save holds now (after [stop]). */
    fun save(): ByteArray = gb.saveRam.copyOf(LsdjSave.SIZE)

    private fun loop() {
        runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO) }
        val min = android.media.AudioTrack.getMinBufferSize(rate, android.media.AudioFormat.CHANNEL_OUT_STEREO, android.media.AudioFormat.ENCODING_PCM_16BIT)
        val track = android.media.AudioTrack.Builder()
            .setAudioAttributes(android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_GAME)
                .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setAudioFormat(android.media.AudioFormat.Builder().setEncoding(android.media.AudioFormat.ENCODING_PCM_16BIT).setSampleRate(rate)
                .setChannelMask(android.media.AudioFormat.CHANNEL_OUT_STEREO).build())
            .setTransferMode(android.media.AudioTrack.MODE_STREAM)
            .setBufferSizeInBytes(maxOf(min * 2, rate * 4 * 240 / 1000)).build()
        // Starts small, so a press is heard quickly, and grows a little each time the phone couldn't keep up.
        var wait = maxOf(min / 4, rate * 60 / 1000)
        track.setBufferSizeInFrames(wait)
        var late = 0; var screens = 0
        scope.start(); link.begin(); this.track = track
        val buzz = GbHum(rate)
        try {
            track.play()
            while (running) {
                gb.held = pad.frame()
                gb.apu!!.hum = if (hum()) buzz else null
                val waves = scope.wants; val each = apart(); gb.apu!!.apart = waves || each
                link.frame(gb, System.nanoTime()); if (screens++ % 1800 == 0) past.see(gb.saveRam, android.os.SystemClock.elapsedRealtime())
                // One screen's worth (70224 clocks) at a time.
                val end = gb.clock + 70224
                while (gb.clock < end) { if (gb.stuck) { failed = true; running = false; break }; if (gb.clock >= link.due) link.send(gb); gb.step() }
                val parts = if (waves || each) gb.apu!!.drainApart() else null; if (waves) scope.hear(parts!!)
                val pcm = gb.apu!!.drain(); scope.moved(pcm.size / 2)
                onAudio(pcm, if (each) parts else null)
                track.write(pcm, 0, pcm.size)
                val n = track.underrunCount
                if (n > late) { late = n; wait += rate * 20 / 1000; track.setBufferSizeInFrames(wait) }
            }
        } catch (_: Exception) {
            failed = true
        } finally {
            this.track = null
            runCatching { track.stop() }; track.release()
        }
    }
}

/**
 * Presses in order, each kept for two frames at least: the machine makes its frames in bursts, as the sound asks for
 * them, and LSDj looks at the buttons once a frame, so a quick tap would fall between two looks.
 */
internal class PadQueue {
    private val next = ArrayDeque<Int>()
    private var now = 0; private var shown = 2
    /** What the fingers hold now (the machine may still be a tap behind). */
    var held = 0; private set
    /** The last one queued; what was held when a shortcut came. */
    private var last = 0; private var stale = 0
    @Synchronized fun press(mask: Int) { if (mask != held) {
        // Both at once: B a moment before A, as LSDj only takes something away with B already held.
        val both = Pad.A or Pad.B; val together = mask and both == both && held and both == 0
        held = mask; stale = stale and mask; if (together) push(mask and Pad.A.inv() and stale.inv()); push(mask and stale.inv()) } }
    /**
     * A shortcut: [steps] with nothing else held. What the fingers held is let go of and doesn't count until it's pressed
     * again (coming back by itself, A would put in a note and Select would drop the block); presses made meanwhile come after it.
     */
    @Synchronized fun combo(steps: List<Int>) { push(0); steps.forEach(::push); push(0); stale = held }
    /** The buttons for the frame about to be made. */
    @Synchronized fun frame(): Int {
        if (next.isNotEmpty() && shown >= 2) { now = next.removeFirst(); shown = 0 }
        shown++
        return now
    }
    @Synchronized fun clear() { push(0); next.clear(); held = 0; stale = 0; now = 0; shown = 2 }

    /**
     * A block is marked. LSDj doesn't tell, so it's worked out from the buttons, by its own rules: Select + B marks one
     * (each B more a bigger one, the fourth copies), and copying, cutting, Select alone or another screen ends it.
     */
    var block = false; private set
    private var marks = 0; private var used = false
    private fun push(mask: Int) {
        if (mask == last) return
        val down = mask and last.inv(); val up = last and mask.inv(); last = mask; next.addLast(mask)
        if (down and Pad.SELECT != 0) used = false
        if (mask and Pad.SELECT != 0) {
            if (down and Pad.SELECT.inv() != 0) used = true
            if (down and Pad.B != 0) { marks = if (block) marks + 1 else 1; block = marks < 4 }
            if (down and (Pad.A or Pad.UP or Pad.DOWN or Pad.LEFT or Pad.RIGHT) != 0) block = false
        } else if (down and Pad.B != 0 || up and Pad.SELECT != 0 && !used) block = false
    }
}
