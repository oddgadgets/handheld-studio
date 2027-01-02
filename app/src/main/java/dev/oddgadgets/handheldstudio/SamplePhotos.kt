package dev.oddgadgets.handheldstudio

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Made-up photos for trying the app without a cartridge: simple drawn scenes, dithered as the camera does
 * ([GbPicture.fromLuma]) and put in a camera save of their own. Our own drawings; nothing of anyone's.
 */
internal object SamplePhotos {
    private const val W = 128
    private const val H = 112

    /** One scene: brightness 0..255 at a point. */
    private val scenes: List<(Float, Float) -> Float> = listOf(
        // Hills under a sun.
        { x, y -> val hill = 74 + 9 * sin(x / 17f); when { y > hill + 14 -> 60f; y > hill -> 110f
            hypot(x - 96, y - 28) < 12 -> 255f; else -> 150 + y * 0.9f } },
        // A city at night, windows lit.
        { x, y -> val col = (x / 14).toInt(); val top = 30 + (col * 37 % 50)
            if (y < top) 20 + y * 0.4f else if ((x.toInt() % 14) in 3..5 && (y.toInt() % 9) in 2..4 && (col + y.toInt() / 9) % 3 != 0) 230f else 45f },
        // A smiling face.
        { x, y -> val d = hypot(x - 64, y - 56); when {
            d > 44 -> 200f; d > 41 -> 30f; hypot(x - 48, y - 44) < 6 || hypot(x - 80, y - 44) < 6 -> 30f
            y > 60 && abs(hypot(x - 64, y - 52) - 24) < 3 && y > 64 -> 30f; else -> 235f } },
        // A tree on a lawn.
        { x, y -> when { hypot(x - 64, y - 40) < 28 -> 70 + 40 * sin(x / 3f) * cos(y / 4f); abs(x - 64) < 5 && y < 92 -> 50f
            y > 90 -> 120f + (x.toInt() % 4) * 8; else -> 215f } },
        // The sea under the moon.
        { x, y -> when { y > 64 -> 60 + 50 * sin(x / 6f + y / 2f).let { if (abs(x - 86) < 10) it + 90 else it }
            hypot(x - 86, y - 30) < 11 -> 250f; else -> 25f + y * 0.5f } },
        // A little house with a lit window.
        { x, y -> val roof = 52 - (22 - abs(x - 64)).coerceAtLeast(0f); when {
            y > 96 -> 110f; x in 38f..90f && y in 52f..96f -> if (x in 46f..60f && y in 60f..74f) 240f else if (x in 70f..82f && y in 72f..96f) 50f else 200f
            abs(x - 64) < 30 && y >= roof - 4 && y < 52 -> 70f; else -> 160f + y * 0.5f } },
        // Mountains with snow on top.
        { x, y -> val peak = 30 + abs(((x + 20) % 64) - 32) * 1.6f; when { y < peak -> 200f - y; y < peak + 10 -> 250f; else -> 90f - (y - peak) * 0.3f } },
        // Flowers.
        { x, y -> val cx = (x / 32).toInt() * 32 + 16f; val cy = 50f + (x / 32).toInt() % 2 * 14
            val d = hypot(x - cx, y - cy); val a = kotlin.math.atan2(y - cy, x - cx)
            when { d < 4 -> 40f; d < 10 + 3 * cos(a * 5) -> 245f; abs(x - cx) < 1.5f && y > cy -> 70f; else -> 130f + 25 * sin(x / 5f) } },
        // A cube on a table.
        { x, y -> when { y > 86 -> 100f; x in 40f..84f && y in 42f..86f -> 235f; x in 84f..100f && y > 30 + (x - 84) * -0.75f + 12 && y < 86 - (x - 84) * 0.75f -> 120f
            y in 30f..42f && x > 40 + (42 - y) && x < 100 - (y - 30) * 0f -> 180f; else -> 60f + y } },
    )

    private fun shot(k: Int) = GbPicture.fromLuma(IntArray(W * H) { i -> scenes[k](i % W + 0.5f, i / W + 0.5f).toInt().coerceIn(0, 255) })

    /** A camera save with every scene in the album, in order. */
    fun save(): ByteArray {
        val b = CameraSave.erasedImage(); val n = scenes.size
        CameraSave.albumBlock(ByteArray(30) { if (it < n) it.toByte() else -1 }).let { it.copyInto(b, 0x11B2); it.copyInto(b, 0x11D7) }
        for (s in 0 until n) GbPicture.slotPicture(shot(s)).copyInto(b, 0x2000 + s * 0x1000)
        return b
    }
}
