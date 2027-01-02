package dev.oddgadgets.handheldstudio

import android.graphics.Bitmap

/**
 * The shape a saved or shared picture comes in, for where it's going (square posts, portrait posts, stories, prints).
 * Nothing is cut or stretched: the picture stays whole at its whole-pixel size, in the middle, and the rest is filled
 * with the colour of its own edge (the frame's, the border's or the palette's lightest). Stored by ordinal.
 */
enum class ExportShape(val label: String, val w: Int, val h: Int) {
    AS_IS("As it is", 0, 0), SQUARE("Square 1:1", 1, 1), PORTRAIT("Post 4:5", 4, 5), STORY("Story 9:16", 9, 16), PHOTO("Print 3:2", 3, 2);

    /** The smallest canvas of this shape that [pw] × [ph] fits in. */
    fun size(pw: Int, ph: Int): Pair<Int, Int> {
        if (w == 0) return pw to ph
        // Width from the height, or height from the width: whichever is big enough.
        val byH = (ph.toLong() * w + h - 1) / h
        return if (byH >= pw) byH.toInt() to ph else pw to ((pw.toLong() * h + w - 1) / w).toInt()
    }

    /** [b] in this shape: itself when it already is one. */
    fun pad(b: Bitmap): Bitmap {
        val (cw, ch) = size(b.width, b.height)
        if (cw == b.width && ch == b.height) return b
        val out = Bitmap.createBitmap(cw, ch, Bitmap.Config.ARGB_8888)
        out.eraseColor(b.getPixel(0, 0))
        android.graphics.Canvas(out).drawBitmap(b, ((cw - b.width) / 2).toFloat(), ((ch - b.height) / 2).toFloat(), null)
        return out
    }
}
