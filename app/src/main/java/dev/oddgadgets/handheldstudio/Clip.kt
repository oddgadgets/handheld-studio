package dev.oddgadgets.handheldstudio

import android.graphics.Bitmap
import android.graphics.Canvas
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.nio.ByteBuffer

/**
 * Moving pictures as an MP4 (H.264): the one encoder, for 3D videos ([StereoVideo.mp4]) and for what else moves
 * ([loop]: animations and wiggles, for places that take no GIFs).
 */
internal object Clip {
    /** The longest side a loop is made for, how long it plays at least, and how long a picture stays at most before it's sent again. */
    const val SIDE = 1080; const val MOST = 1920; const val LEAST_MS = 6000; const val STILL_MS = 40; const val SONG_STILL_MS = 100

    /** Encoders want whole blocks of 16. */
    fun blocks(n: Int) = (n + 15) / 16 * 16
    /** How a [w] × [h] picture is drawn: whole times larger while it stays sharp, or smaller to fit. */
    fun zoom(w: Int, h: Int): Float { val side = maxOf(w, h); return if (side > MOST) MOST / side.toFloat() else (SIDE / side).coerceAtLeast(1).toFloat() }
    /** What's heard with it, ready made, and how long that is. */
    class Sound(val us: Long, val track: Pair<MediaFormat, List<Pair<ByteBuffer, MediaCodec.BufferInfo>>>)
    /** How often each picture is sent, and how many that makes in all: whole rounds, or with a song ([us]) as long as that, stopping anywhere. A song is long, so then a picture that stays is sent less often. */
    fun pace(count: Int, ms: Int, us: Long?): Pair<Int, Int> { val again = (ms / if (us == null) STILL_MS else SONG_STILL_MS).coerceAtLeast(1); val each = ms * 1000L / again
        return again to if (us == null) count * rounds(count, ms) * again else ((us + each - 1) / each).toInt().coerceAtLeast(1) }
    /** How many times [count] pictures of [ms] each go round. */
    fun rounds(count: Int, ms: Int): Int { val once = count * ms; return ((LEAST_MS + once - 1) / once).coerceAtLeast(1) }

    /** [count] pictures of [ms] each, round and round, on black where the blocks stick out. */
    fun loop(out: File, w: Int, h: Int, count: Int, ms: Int, progress: (Float) -> Unit = {}, sound: Sound? = null, picture: (Int) -> Bitmap) {
        val z = zoom(w, h); val pw = (w * z).toInt(); val ph = (h * z).toInt(); val vw = blocks(pw); val vh = blocks(ph)
        // Players and sites expect a steady picture rate, so a slow animation's pictures are sent a few times each.
        val (again, frames) = pace(count, ms, sound?.us); var shown = -1
        val paint = android.graphics.Paint().apply { isFilterBitmap = z < 1f }
        val at = android.graphics.Rect((vw - pw) / 2, (vh - ph) / 2, (vw - pw) / 2 + pw, (vh - ph) / 2 + ph)
        write(out, vw, vh, frames, ms * 1000L / again, sound?.track, progress) { i, c ->
            val k = i / again % count
            (k != shown).also { new -> if (new) { shown = k; c.drawBitmap(picture(k), android.graphics.Rect(0, 0, w, h), at, paint) } }
        }
    }

    /**
     * [frames] pictures of [frameUs] each, [w] × [h] (whole blocks), with [sound] ready made. [draw] puts one on the
     * canvas, which still has the one before; false = nothing changed.
     */
    fun write(out: File, w: Int, h: Int, frames: Int, frameUs: Long, sound: Pair<MediaFormat, List<Pair<ByteBuffer, MediaCodec.BufferInfo>>>? = null,
              progress: (Float) -> Unit = {}, draw: (Int, Canvas) -> Boolean) {
        val vf = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            setInteger(MediaFormat.KEY_BIT_RATE, w * h * 8)
            setInteger(MediaFormat.KEY_FRAME_RATE, (1_000_000 / frameUs).toInt().coerceAtLeast(1))
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        codec.configure(vf, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE); codec.start()
        val mux = MediaMuxer(out.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var track = -1; var started = false; var i = 0; var inDone = false; val info = MediaCodec.BufferInfo()
        val page = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); val cv = Canvas(page).apply { drawColor(android.graphics.Color.BLACK) }
        val px = IntArray(w * h).also { page.getPixels(it, 0, w, 0, 0, w, h) }
        try {
            while (true) {
                if (!inDone) {
                    val k = codec.dequeueInputBuffer(10_000)
                    if (k >= 0) {
                        if (i >= frames) { codec.queueInputBuffer(k, 0, 0, i * frameUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inDone = true }
                        else {
                            if (draw(i, cv)) page.getPixels(px, 0, w, 0, 0, w, h)
                            yuv(px, w, h, codec.getInputImage(k)!!)
                            codec.queueInputBuffer(k, 0, w * h * 3 / 2, i * frameUs, 0)
                            i++; progress(i.toFloat() / frames)
                        }
                    }
                }
                val o = codec.dequeueOutputBuffer(info, 10_000)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    track = mux.addTrack(codec.outputFormat)
                    // All tracks before it starts: a muxer takes none after.
                    val aTrack = sound?.let { mux.addTrack(it.first) }
                    mux.start(); started = true
                    if (aTrack != null) for ((buf, bi) in sound.second) mux.writeSampleData(aTrack, buf, bi)
                } else if (o >= 0) {
                    val ob = codec.getOutputBuffer(o)!!
                    if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                    if (info.size > 0 && started) { ob.position(info.offset); ob.limit(info.offset + info.size); mux.writeSampleData(track, ob, info) }
                    codec.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                }
            }
        } finally {
            runCatching { codec.stop() }; codec.release()
            if (started) runCatching { mux.stop() }; mux.release()
        }
    }

    /** ARGB into the encoder's YUV 4:2:0 picture, whatever its planes' layout. */
    private fun yuv(px: IntArray, w: Int, h: Int, img: android.media.Image) {
        val (yp, up, vp) = img.planes
        val yb = yp.buffer; val ub = up.buffer; val vb = vp.buffer
        for (y in 0 until h) for (x in 0 until w) {
            val c = px[y * w + x]; val r = c shr 16 and 255; val g = c shr 8 and 255; val bl = c and 255
            yb.put(y * yp.rowStride + x * yp.pixelStride, ((66 * r + 129 * g + 25 * bl + 128 shr 8) + 16).toByte())
            if (y and 1 == 0 && x and 1 == 0) {
                ub.put(y / 2 * up.rowStride + x / 2 * up.pixelStride, ((-38 * r - 74 * g + 112 * bl + 128 shr 8) + 128).toByte())
                vb.put(y / 2 * vp.rowStride + x / 2 * vp.pixelStride, ((112 * r - 94 * g - 18 * bl + 128 shr 8) + 128).toByte())
            }
        }
    }
}
