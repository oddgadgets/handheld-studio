package dev.oddgadgets.handheldstudio

import android.content.Context
import android.media.midi.MidiDevice
import android.media.midi.MidiDeviceInfo
import android.media.midi.MidiManager
import android.media.midi.MidiOutputPort
import android.media.midi.MidiReceiver
import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin

/** What a MIDI keyboard sends, byte by byte: [on] gets each key with its force (0: let go) and each push of the pedal. */
class MidiStream(private val pedal: (Boolean) -> Unit = {}, /** Clocks, start and stop: single bytes that can come in between anything. */ private val clock: (Int) -> Unit = {}, /** Another sound picked. */ private val program: (Int) -> Unit = {}, private val on: (key: Int, force: Int) -> Unit) {
    private var status = 0; private var first = -1
    fun feed(b: ByteArray, from: Int, count: Int) { for (i in from until from + count) { val v = b[i].toInt() and 255
        when { v >= 0xF8 -> clock(v)
            v >= 0xF0 -> { status = 0; first = -1 }
            v >= 0x80 -> { status = v; first = -1 }
            status == 0 -> {}
            status shr 4 == 0xC -> program(v)
            status shr 4 == 0xD -> {}
            first < 0 -> first = v
            else -> { val a = first; first = -1; when (status shr 4) { 9 -> on(a, v); 8 -> on(a, 0); 0xB -> if (a == 64) pedal(v >= 64) else if (a == 120 || a == 123) (0..127).forEach { on(it, 0) } } } } } }
}

/** What's played on it while it's recorded, in beats from [start] (nanoseconds) at [bpm]. */
class KeysTake(val bpm: Int, /** Null: it starts with the first key. */ private var start: Long?) {
    private class Down(val force: Int, val from: Double, var let: Boolean = false)
    private val down = HashMap<Int, Down>(); private val hits = ArrayList<MidiSong.Hit>(); private var pedal = false
    val count get() = hits.size + down.size
    private fun beat(t: Long) = (t - (start ?: t)) / 1e9 * bpm / 60
    private fun end(key: Int, b: Double) { down.remove(key)?.let { hits += MidiSong.Hit(0, key, it.force, maxOf(0.0, it.from), maxOf(it.from + 0.05, b)) } }
    @Synchronized fun key(key: Int, force: Int, t: Long) {
        if (force > 0) { if (start == null) start = t; val b = beat(t); end(key, b)
            // During the count: only what was meant for the first beat.
            if (b > -0.5) down[key] = Down(force, b) }
        else down[key]?.let { if (pedal) it.let = true else end(key, beat(t)) } }
    @Synchronized fun pedal(on: Boolean, t: Long) { pedal = on; if (!on) down.filterValues { it.let }.keys.toList().forEach { end(it, beat(t)) } }
    /** Everything up to now. */
    @Synchronized fun done(t: Long): List<MidiSong.Hit> { down.keys.toList().forEach { end(it, beat(t)) }; return hits.toList() }
    fun song(t: Long, name: String) = MidiSong.make(done(t), bpm.toDouble(), name)
}

/** The first MIDI device that's plugged in or paired, the next one when that goes; [gone] when it does. [hear] gets its bytes on its own thread, with when they came (nanoseconds). */
class MidiPlug(ctx: Context, private val gone: () -> Unit = {}, private val hear: (msg: ByteArray, from: Int, count: Int, at: Long) -> Unit) {
    var name by mutableStateOf<String?>(null); private set
    private val main = Handler(Looper.getMainLooper()); private val midi = ctx.getSystemService(Context.MIDI_SERVICE) as? MidiManager
    private var device: MidiDevice? = null; private var port: MidiOutputPort? = null; private var id = -1; @Volatile private var closed = false
    private val receiver = object : MidiReceiver() { override fun onSend(msg: ByteArray, offset: Int, count: Int, timestamp: Long) { hear(msg, offset, count, System.nanoTime().let { if (timestamp in 1..it) timestamp else it }) } }
    private val watch = object : MidiManager.DeviceCallback() {
        override fun onDeviceAdded(info: MidiDeviceInfo) { if (device == null) open(info) }
        override fun onDeviceRemoved(info: MidiDeviceInfo) { if (info.id == id) { drop(); look() } } }

    init { midi?.registerDeviceCallback(watch, main); look() }
    @Suppress("DEPRECATION") private fun look() { midi?.devices?.firstOrNull { it.outputPortCount > 0 && it.type != MidiDeviceInfo.TYPE_VIRTUAL }?.let(::open) }
    private fun open(info: MidiDeviceInfo) { if (info.outputPortCount == 0 || info.type == MidiDeviceInfo.TYPE_VIRTUAL) return
        midi?.openDevice(info, { d -> if (d == null) return@openDevice; if (closed || device != null) { d.close(); return@openDevice }
            device = d; id = info.id; port = d.openOutputPort(0)?.also { it.connect(receiver) }; val p = info.properties
            name = if (port == null) null else p.getString(MidiDeviceInfo.PROPERTY_NAME) ?: p.getString(MidiDeviceInfo.PROPERTY_PRODUCT) ?: MidiSong.PROGRAM }, main) }
    private fun drop() { runCatching { port?.close() }; runCatching { device?.close() }; port = null; device = null; id = -1; name = null; gone() }
    fun close() { closed = true; midi?.unregisterDeviceCallback(watch); drop() }
}

/** The keyboard that's plugged in (or paired), what it plays heard at once, and the clicks. */
class MidiKeys(ctx: Context) {
    var take by mutableStateOf<KeysTake?>(null); private set
    /** How many notes there are in it. */
    var notes by mutableIntStateOf(0); private set
    private val main = Handler(Looper.getMainLooper()); private val sound = KeySound()
    private var now = 0L
    private val stream = MidiStream({ on -> take?.pedal(on, now); sound.pedal(on) }) { key, force -> take?.let { it.key(key, force, now); val n = it.count; main.post { notes = n } }; sound.key(key, force) }
    private val plug = MidiPlug(ctx, { sound.quiet() }) { msg, from, count, at -> now = at; stream.feed(msg, from, count) }
    val name get() = plug.name

    init { sound.start() }

    /** [clicks]: four of them first, and then along with it. */
    fun record(bpm: Int, clicks: Boolean) { val from = if (clicks) System.nanoTime() + (4 * 60e9 / bpm).toLong() else null; notes = 0; take = KeysTake(bpm, from); sound.click(from, bpm) }
    /** Ends it: what was played, null when that was nothing. */
    fun stop(name: String): HugeSong? { val t = take; take = null; sound.click(null, 0); return t?.song(System.nanoTime(), name) }
    fun close() { plug.close(); sound.stop() }
}

/** The keys as they're pressed, on [ChipBand]'s piano, with as little wait as the phone can. */
private class KeySound {
    private class Key(val key: Int, val force: Int)
    private val todo = ConcurrentLinkedQueue<Key>(); @Volatile private var on = false; @Volatile private var held = false; @Volatile private var beat: Pair<Long, Int>? = null
    fun key(key: Int, force: Int) { todo += Key(key, force) }
    fun pedal(down: Boolean) { held = down }
    fun quiet() { held = false; (0..127).forEach { todo += Key(it, 0) } }
    /** Clicks from four beats before [from]; null: none. */
    fun click(from: Long?, bpm: Int) { beat = from?.let { it to bpm } }
    fun start() { on = true; Thread(::run, "keys").start() }
    fun stop() { on = false }
    private fun run() { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO)
        val rate = GbRecorder.RATE; val least = android.media.AudioTrack.getMinBufferSize(rate, android.media.AudioFormat.CHANNEL_OUT_MONO, android.media.AudioFormat.ENCODING_PCM_16BIT)
        val track = runCatching { android.media.AudioTrack.Builder().setAudioAttributes(android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_MEDIA).setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setAudioFormat(android.media.AudioFormat.Builder().setSampleRate(rate).setChannelMask(android.media.AudioFormat.CHANNEL_OUT_MONO).setEncoding(android.media.AudioFormat.ENCODING_PCM_16BIT).build())
            .setPerformanceMode(android.media.AudioTrack.PERFORMANCE_MODE_LOW_LATENCY).setBufferSizeInBytes(maxOf(least, 512)).build() }.getOrNull() ?: return
        val voices = ArrayList<Pair<Int, ChipBand.Voice>>(); val let = HashSet<Int>(); val out = ShortArray(128); var last = Int.MIN_VALUE; var tick = -1; var high = false
        try { track.play()
            while (on) {
                while (true) { val k = todo.poll() ?: break
                    if (k.force > 0) { voices.filter { it.first == k.key }.forEach { it.second.off = true; it.second.quick = true }; let -= k.key; if (voices.size > 24) voices.removeAt(0); voices += k.key to ChipBand.Voice(Patch.PIANO, k.key.toDouble()).also { it.follow(k.key.toDouble(), (k.force / 8).coerceIn(2, 15)) } }
                    else let += k.key }
                if (!held && let.isNotEmpty()) { voices.forEach { if (it.first in let) it.second.off = true }; let.clear() }
                beat?.let { (from, bpm) -> val n = Math.floor((System.nanoTime() - from) / 1e9 * bpm / 60).toInt(); if (n != last) { if (n >= -4) { tick = 0; high = Math.floorMod(n, 4) == 0 }; last = n } } ?: run { last = Int.MIN_VALUE }
                for (i in out.indices) { var s = 0.0; for ((_, v) in voices) s += v.next()
                    if (tick >= 0) { val t = tick / rate.toDouble(); s += sin(2 * PI * (if (high) 1760 else 1320) * t) * exp(-t * 60) * 5000; if (++tick > rate / 10) tick = -1 }
                    out[i] = s.roundToInt().coerceIn(-32768, 32767).toShort() }
                voices.removeAll { it.second.done }
                if (track.write(out, 0, out.size) < 0) break } }
        finally { runCatching { track.pause(); track.flush() }; track.release() } }
}

/** Recording what's played on a MIDI keyboard; after that it's a song like any other ([keepPlayed]). */
@Composable
internal fun KeysWindow(vm: CamViewModel, onClose: () -> Unit) { val ctx = LocalContext.current
    val keys = remember { vm.stopSong(); MidiKeys(ctx.applicationContext) }; DisposableEffect(Unit) { onDispose { if (vm.playingSong == KEYS) vm.stopSong(); keys.close() } }
    var bpm by remember { mutableIntStateOf(120) }; var clicks by remember { mutableStateOf(true) }; var song by remember { mutableStateOf<HugeSong?>(null) }
    val recording = keys.take != null; val f = song
    // Nobody touches the phone while playing.
    StayAwake(); var leaving by remember { mutableStateOf(false) }
    fun keep() { val s = song ?: return; onClose(); vm.keepPlayed(s) }
    fun close() { if (song != null) { vm.sfx(Sfx.OPEN); leaving = true } else { vm.sfx(Sfx.CLOSE); onClose() } }
    if (leaving) { KeepChanges(vm, { leaving = false }) { if (it) keep() else { vm.sfx(Sfx.CLOSE); onClose() } }; return }
    AppDialog(onDismissRequest = { if (!recording) close() }, title = { Text("MIDI keyboard") }, text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        keys.name.let { if (it != null) Text(it, own = true, style = MaterialTheme.typography.titleSmall) else Text("Plug in your keyboard with a USB cable.") }
        if (recording) Text(if (keys.notes == 0) "Play!" else "${keys.notes} notes") else {
            Row(verticalAlignment = Alignment.CenterVertically) { Text("Tempo"); AppSlider("Tempo", bpm.toFloat(), { bpm = it.roundToInt() }, Modifier.weight(1f).padding(horizontal = 8.dp), valueRange = 50f..220f); Text("$bpm", own = true) }
            ChipRow { PxChip(clicks, { vm.sfx(Sfx.CLICK); clicks = !clicks }, { Text("Metronome") }) } }
        ChipRow(Modifier.fillMaxWidth()) {
            AppButton(shape = btnShape(), enabled = recording || keys.name != null, onClick = { if (recording) { song = keys.stop(tr("Keys")); if (song == null) vm.message = "Nothing was played." } else { vm.stopSong(); song = null; keys.record(bpm, clicks) } }) {
                GbIcon(if (recording) Icons.Default.Stop else Icons.Default.FiberManualRecord); Text(if (recording) "Stop" else if (f != null) "Record again" else "Record") }
            if (f != null) { val on = vm.playingSong == KEYS; AppTonalButton(shape = btnShape(), onClick = { vm.playSong(KEYS, f, listOf(KEYS to f)) }) { GbIcon(if (on) Icons.Default.Stop else Icons.Default.PlayArrow); Text(if (on) "Stop" else "Play") } } }
    } },
        confirmButton = { SaveToButton(::keep, enabled = f != null && !recording) { GbIcon(Icons.Default.SaveAlt); Text("Keep") } },
        dismissButton = { AppTextButton(shape = btnShape(), enabled = !recording, onClick = ::close) { Text("Cancel") } })
}
internal const val KEYS = "keys"
