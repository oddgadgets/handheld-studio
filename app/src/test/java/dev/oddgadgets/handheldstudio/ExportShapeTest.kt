package dev.oddgadgets.handheldstudio

import org.junit.Assert.assertEquals
import org.junit.Test

class ExportShapeTest {
    /** The smallest canvas of the shape the picture fits in whole: nothing cut, nothing stretched. */
    @Test fun itFitsWholeInTheSmallestOfItsShape() {
        assertEquals(640 to 576, ExportShape.AS_IS.size(640, 576))
        assertEquals(640 to 640, ExportShape.SQUARE.size(640, 576))
        assertEquals(640 to 800, ExportShape.PORTRAIT.size(640, 576))
        assertEquals(640 to 1138, ExportShape.STORY.size(640, 576))
        assertEquals(864 to 576, ExportShape.PHOTO.size(640, 576))
        // Wide ones grow the other way.
        assertEquals(1280 to 1280, ExportShape.SQUARE.size(1280, 448))
        for (e in ExportShape.entries) for ((w, h) in listOf(640 to 576, 1280 to 448, 512 to 1344)) { val (cw, ch) = e.size(w, h); assert(cw >= w && ch >= h) { "$e $w×$h → $cw×$ch" } }
    }
}
