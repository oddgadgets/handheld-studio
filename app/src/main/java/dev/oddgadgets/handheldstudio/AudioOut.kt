package dev.oddgadgets.handheldstudio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack

/**
 * The one way the app opens the speaker: 16-bit sound, [rate] a second. Streaming with a buffer of [bytes] (what's
 * written waits while it's full), or with [pcm] already in it (short sounds and samples). [game]: the app's own
 * sounds and music, which follow the game volume's rules; else media. [effect]: a sound effect, not music.
 * [quick]: as little delay as the phone can (a keyboard being played).
 */
internal fun pcmTrack(rate: Int, stereo: Boolean, bytes: Int = 0, pcm: ShortArray? = null, game: Boolean = false, effect: Boolean = false, quick: Boolean = false): AudioTrack =
    AudioTrack.Builder()
        .setAudioAttributes(AudioAttributes.Builder().setUsage(if (game) AudioAttributes.USAGE_GAME else AudioAttributes.USAGE_MEDIA)
            .setContentType(if (effect) AudioAttributes.CONTENT_TYPE_SONIFICATION else AudioAttributes.CONTENT_TYPE_MUSIC).build())
        .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(rate)
            .setChannelMask(if (stereo) AudioFormat.CHANNEL_OUT_STEREO else AudioFormat.CHANNEL_OUT_MONO).build())
        .setTransferMode(if (pcm != null) AudioTrack.MODE_STATIC else AudioTrack.MODE_STREAM)
        .setBufferSizeInBytes(if (pcm != null) pcm.size * 2 else bytes)
        .apply { if (quick) setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY) }
        .build().also { t -> if (pcm != null) t.write(pcm, 0, pcm.size) }

/** The smallest buffer the phone takes for this sound, in bytes. */
internal fun pcmLeast(rate: Int, stereo: Boolean) =
    AudioTrack.getMinBufferSize(rate, if (stereo) AudioFormat.CHANNEL_OUT_STEREO else AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
