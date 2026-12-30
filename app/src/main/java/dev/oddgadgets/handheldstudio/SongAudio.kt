package dev.oddgadgets.handheldstudio

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Songs as audio files: M4A (AAC, small, plays everywhere) or WAV (full quality). */
object SongAudio {
    /**
     * Stereo 16-bit sound of [frames], read a piece at a time (minutes of it don't fit in memory). Its last [fade]
     * seconds go down to nothing: a song cut short, not one that ended by itself.
     */
    class Pcm(val frames: Int, val rate: Int, fade: Double = 0.0, private val from: (at: Int, n: Int) -> ShortArray) {
        private val fading = minOf(frames, (rate * fade).toInt())
        fun read(at: Int, n: Int): ShortArray {
            val p = from(at, n)
            for (i in maxOf(0, frames - fading - at) until p.size / 2) { val g = 1.0 - (at + i - (frames - fading)).toDouble() / fading; for (k in 0..1) p[2 * i + k] = (p[2 * i + k] * g * g).toInt().toShort() }
            return p
        }
        companion object {
            fun of(all: ShortArray, rate: Int, frames: Int = all.size / 2, fade: Double = 0.0) = Pcm(frames, rate, fade) { at, n -> all.copyOfRange(at * 2, (at + n) * 2) }
            /** Raw samples in [f] ([bytes]). */
            fun of(f: File, rate: Int, frames: Int, fade: Double) = Pcm(frames, rate, fade) { at, n ->
                val b = ByteArray(n * 4); java.io.RandomAccessFile(f, "r").use { it.seek(at * 4L); it.readFully(b) }
                ShortArray(n * 2).also { java.nio.ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(it) }
            }
        }
    }

    /** Sound recorded as it's heard, straight into [file]: a set of an hour is 600 MB, and it's still there if the app was closed on the way. */
    class Take(val file: File, val rate: Int = 44100, going: Boolean = true, /** Each channel by itself too, as many as this. */ apart: Int = 0) {
        private val partFiles = List(apart) { partOf(file, it) }; private var partOuts = partFiles.map { it.outputStream().buffered(1 shl 16) }
        private val heard = BooleanArray(apart)
        /** The channels that made any sound, by number; empty when they weren't kept. */
        val parts get() = partFiles.indices.filter { heard[it] }.map { it to Pcm.of(partFiles[it], rate, frames, 0.0) }
        private var out: java.io.OutputStream? = if (going) file.outputStream().buffered(1 shl 16) else null
        var frames = if (going) 0 else (file.length() / 4).toInt(); private set
        val seconds get() = frames.toDouble() / rate
        /** From the thread that makes the sound; nothing once it's [done]. */
        @Synchronized fun add(pcm: ShortArray, parts: List<ShortArray>? = null) { val o = out ?: return; o.write(bytes(pcm)); frames += pcm.size / 2
            // One that isn't given is silent there, so they all stay as long as the whole.
            partOuts.forEachIndexed { i, p -> val s = parts?.getOrNull(i) ?: ShortArray(pcm.size); p.write(bytes(s)); if (!heard[i] && s.any { kotlin.math.abs(it.toInt()) > 60 }) heard[i] = true } }
        /** Ends it, with what got into the file. */
        @Synchronized fun done(): Take { out?.let { runCatching { it.close() } }; out = null; partOuts.forEach { runCatching { it.close() } }; partOuts = emptyList(); frames = minOf(frames, (file.length() / 4).toInt()); return this }
        val pcm get() = Pcm.of(file, rate, frames, 0.0)
        companion object { private fun partOf(f: File, i: Int) = File(f.path + ".$i"); /** Throws away what [f]'s take left. */ fun delete(f: File) { f.delete(); parts(f) }; /** Only its channels. */ fun parts(f: File) { for (i in 0 until 4) partOf(f, i).delete() } }
    }

    fun bytes(pcm: ShortArray): ByteArray = ByteArray(pcm.size * 2).also { java.nio.ByteBuffer.wrap(it).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().put(pcm) }

    /** [pcm] as a WAV. */
    fun wav(pcm: Pcm, out: java.io.OutputStream, progress: (Float) -> Unit = {}) {
        val size = pcm.frames * 4
        val b = java.nio.ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(36 + size).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(2)
            .putInt(pcm.rate).putInt(pcm.rate * 4).putShort(4).putShort(16).put("data".toByteArray()).putInt(size)
        out.write(b.array())
        for (at in 0 until pcm.frames step PIECE) { out.write(bytes(pcm.read(at, minOf(PIECE, pcm.frames - at)))); progress(at.toFloat() / pcm.frames) }
    }
    private const val PIECE = 16384

    /** [pcm] as an AAC .m4a in [out] (the phone's own encoder). */
    fun m4a(pcm: Pcm, out: File, progress: (Float) -> Unit = {}) {
        val mux = MediaMuxer(out.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4); var track = -1
        try { aac(pcm.rate, 2, 192_000, pcm.frames, pcm::read, progress, { track = mux.addTrack(it); mux.start() }) { b, info -> if (track >= 0) mux.writeSampleData(track, b, info) } }
        finally { if (track >= 0) runCatching { mux.stop() }; mux.release() }
    }

    /** AAC held in memory, its format and samples, for a video ([Clip.write]). */
    fun aac(pcm: Pcm, progress: (Float) -> Unit = {}) = held { f, s -> aac(pcm.rate, 2, 192_000, pcm.frames, pcm::read, progress, f, s) }
    /** The same of one channel, all of it there. */
    fun mono(pcm: ShortArray, rate: Int) = held { f, s -> aac(rate, 1, 64_000, pcm.size, { at, n -> pcm.copyOfRange(at, at + n) }, {}, f, s) }
    private fun held(make: ((MediaFormat) -> Unit, (ByteBuffer, MediaCodec.BufferInfo) -> Unit) -> Unit): Pair<MediaFormat, List<Pair<ByteBuffer, MediaCodec.BufferInfo>>> {
        val got = ArrayList<Pair<ByteBuffer, MediaCodec.BufferInfo>>(); var fmt: MediaFormat? = null
        make({ fmt = it }) { b, info -> got += ByteBuffer.allocate(info.size).put(b).also { it.flip() } to MediaCodec.BufferInfo().also { it.set(0, info.size, info.presentationTimeUs, info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM.inv()) } }
        return fmt!! to got
    }

    /** The one AAC encoder: [frames] of [channels], [read] a piece at a time; first the [format], then each [sample]. */
    private fun aac(rate: Int, channels: Int, bits: Int, frames: Int, read: (at: Int, n: Int) -> ShortArray, progress: (Float) -> Unit, format: (MediaFormat) -> Unit, sample: (ByteBuffer, MediaCodec.BufferInfo) -> Unit) {
        val fmt = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, rate, channels).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, bits); setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
        }
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        codec.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE); codec.start()
        var pos = 0; var inDone = false; val info = MediaCodec.BufferInfo(); val each = 2 * channels
        fun pts(p: Int) = p * 1_000_000L / rate
        try {
            while (true) {
                if (!inDone) {
                    val i = codec.dequeueInputBuffer(10_000)
                    if (i >= 0) {
                        val buf = codec.getInputBuffer(i)!!; buf.clear()
                        val n = minOf(buf.capacity() / each, frames - pos)
                        if (n <= 0) { codec.queueInputBuffer(i, 0, 0, pts(pos), MediaCodec.BUFFER_FLAG_END_OF_STREAM); inDone = true }
                        else {
                            buf.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().put(read(pos, n))
                            codec.queueInputBuffer(i, 0, n * each, pts(pos), 0); pos += n; progress(pos.toFloat() / frames)
                        }
                    }
                }
                val o = codec.dequeueOutputBuffer(info, 10_000)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) format(codec.outputFormat)
                else if (o >= 0) {
                    val b = codec.getOutputBuffer(o)!!
                    if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                    if (info.size > 0) { b.position(info.offset); b.limit(info.offset + info.size); sample(b, info) }
                    codec.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                }
            }
        } finally { runCatching { codec.stop() }; codec.release() }
    }
}
