package dev.oddgadgets.handheldstudio

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** The start of any sound file, as one channel: a WAV read here, the rest (MP3, M4A, OGG, FLAC, a video's sound) by the phone's own decoders. */
object AudioIn {
    class Sound(val pcm: FloatArray, val rate: Int)

    /** The first [seconds] of [uri]. */
    fun read(ctx: Context, uri: Uri, seconds: Int = 30): Sound {
        val head = ctx.contentResolver.openInputStream(uri)?.use { i -> val b = ByteArray(12); var n = 0; while (n < 12) { val k = i.read(b, n, 12 - n); if (k < 0) break; n += k }; b } ?: throw IOException("Can't open that file.")
        if (String(head, 0, 4, Charsets.US_ASCII) == "RIFF") {
            val all = ctx.contentResolver.openInputStream(uri)!!.use { i -> val o = java.io.ByteArrayOutputStream(); val b = ByteArray(65536); while (o.size() < MOST) { val k = i.read(b); if (k < 0) break; o.write(b, 0, k) }; o.toByteArray() }
            wav(all, seconds)?.let { return it }
        }
        return decode(ctx, uri, seconds)
    }
    /** The microphone, as plain as the phone gives it, while [going] and at most [seconds]; [onTime] hears how long it's been. */
    @android.annotation.SuppressLint("MissingPermission")
    fun record(ctx: Context, seconds: Int, going: () -> Boolean, onTime: (Float) -> Unit): Sound {
        val rate = 44100; val block = rate / 10
        // Without the phone's own noise and volume control where there's a choice: voice recognition is the next plainest.
        val plain = ctx.getSystemService(android.media.AudioManager::class.java)?.getProperty(android.media.AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED) == "true"
        val mic = android.media.AudioRecord(if (plain) android.media.MediaRecorder.AudioSource.UNPROCESSED else android.media.MediaRecorder.AudioSource.VOICE_RECOGNITION, rate,
            AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(android.media.AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT), block * 8))
        try {
            if (mic.state != android.media.AudioRecord.STATE_INITIALIZED) throw IOException("Can't use the microphone.")
            mic.startRecording(); if (mic.recordingState != android.media.AudioRecord.RECORDSTATE_RECORDING) throw IOException("Can't use the microphone.")
            val all = ShortArray(rate * seconds); var n = 0
            while (going() && n < all.size) { val k = mic.read(all, n, minOf(block, all.size - n)); if (k <= 0) throw IOException("Can't use the microphone."); n += k; onTime(n / rate.toFloat()) }
            return Sound(tapsOff(all, n, rate), rate)
        } finally { runCatching { mic.stop() }; mic.release() }
    }
    /** [n] recorded values without the taps on Record and Stop, which the microphone hears too. */
    internal fun tapsOff(all: ShortArray, n: Int, rate: Int): FloatArray { val from = minOf(rate / 5, n); val to = maxOf(from, n - rate / 10); return FloatArray(to - from) { all[from + it] / 32768f } }
    /** 30 s of the biggest kind there is (96 kHz, stereo, 32 bits). */
    private const val MOST = 24 shl 20

    /** A WAV with plain samples (8 to 32 bits, or floats); null for any other kind. */
    fun wav(b: ByteArray, seconds: Int = 30): Sound? {
        if (b.size < 44 || String(b, 0, 4, Charsets.US_ASCII) != "RIFF" || String(b, 8, 4, Charsets.US_ASCII) != "WAVE") return null
        val d = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN); var at = 12; var kind = 0; var ch = 0; var rate = 0; var bits = 0
        while (at + 8 <= b.size) {
            val id = String(b, at, 4, Charsets.US_ASCII); val size = d.getInt(at + 4).toLong() and 0xFFFFFFFFL; val from = at + 8
            if (id == "fmt " && from + 16 <= b.size) {
                kind = d.getShort(from).toInt() and 0xFFFF; ch = d.getShort(from + 2).toInt(); rate = d.getInt(from + 4); bits = d.getShort(from + 14).toInt()
                // "Extensible": the real kind is further on.
                if (kind == 0xFFFE && size >= 26 && from + 26 <= b.size) kind = d.getShort(from + 24).toInt() and 0xFFFF
            }
            if (id == "data") {
                if (ch !in 1..32 || rate !in 1000..768_000 || !(kind == 1 && bits in listOf(8, 16, 24, 32) || kind == 3 && bits == 32)) return null
                val w = bits / 8; val frames = minOf((minOf(size, (b.size - from).toLong()) / (w * ch)).toInt(), rate * seconds)
                return Sound(FloatArray(frames) { i -> var s = 0f
                    for (c in 0 until ch) { val p = from + (i * ch + c) * w
                        s += when { kind == 3 -> d.getFloat(p).takeIf { it.isFinite() } ?: 0f; bits == 8 -> ((b[p].toInt() and 255) - 128) / 128f; bits == 16 -> d.getShort(p) / 32768f
                            bits == 24 -> ((b[p].toInt() and 255 shl 8) or (b[p + 1].toInt() and 255 shl 16) or (b[p + 2].toInt() shl 24)) / 2147483648f; else -> d.getInt(p) / 2147483648f } }
                    s / ch }, rate)
            }
            if (size > b.size) return null
            at = from + size.toInt() + (size.toInt() and 1)
        }
        return null
    }

    private fun decode(ctx: Context, uri: Uri, seconds: Int): Sound {
        val ex = MediaExtractor(); var codec: MediaCodec? = null
        try {
            ex.setDataSource(ctx, uri, null)
            val t = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true } ?: throw IOException("No sound in that file.")
            val fmt = ex.getTrackFormat(t); ex.selectTrack(t)
            val c = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME)!!).also { codec = it }
            c.configure(fmt, null, null, 0); c.start()
            var rate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE); var ch = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT); var float = false
            var out = FloatArray(1 shl 16); var n = 0; val info = MediaCodec.BufferInfo(); var fed = false; var idle = 0
            while (n < rate * seconds && idle < 500) {
                if (!fed) { val i = c.dequeueInputBuffer(10_000)
                    if (i >= 0) { val k = ex.readSampleData(c.getInputBuffer(i)!!, 0); if (k < 0) { c.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); fed = true } else { c.queueInputBuffer(i, 0, k, ex.sampleTime, 0); ex.advance() } } }
                val o = c.dequeueOutputBuffer(info, 10_000)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) c.outputFormat.let { f -> rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE); ch = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    float = f.containsKey(MediaFormat.KEY_PCM_ENCODING) && f.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT }
                else if (o >= 0) { idle = 0
                    val b = c.getOutputBuffer(o)!!.order(ByteOrder.nativeOrder()); b.position(info.offset); b.limit(info.offset + info.size); val frames = info.size / ((if (float) 4 else 2) * ch)
                    if (n + frames > out.size) out = out.copyOf(maxOf(out.size * 2, n + frames))
                    repeat(frames) { var s = 0f; repeat(ch) { s += if (float) b.getFloat() else b.getShort() / 32768f }; out[n++] = s / ch }
                    c.releaseOutputBuffer(o, false); if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                } else idle++
            }
            return Sound(out.copyOf(minOf(n, rate * seconds)), rate)
        } finally { codec?.let { runCatching { it.stop() }; it.release() }; ex.release() }
    }
}
