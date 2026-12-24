package com.abrah.nightmare

import com.abrah.nightmare.canvas.LayoutEdit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ⭐ A MOSS Layout box beside the picture's right or bottom edge. Drawn there it was kept narrower than the smallest
 * box (its far edge was cut at 1), and dragging its corner or typing its width then asked for an edge between 1.02
 * and 1: `coerceIn` throws on that, inside the editor's own gesture, and the app closed.
 */
class MossLayoutEdgeBoxTest {

    private val min = LayoutEdit.MIN_SIDE

    /** ⭐ A finger put down 2% from the right edge and dragged down: the box starts further in, so it is a whole box. */
    @Test
    fun aBoxDrawnDownTheRightEdgeIsTheSmallestWidth() {
        val b = LayoutEdit.drawn(0.98, 0.20, 0.98, 0.60)
        assertEquals(1.0, b.x2, 1e-9)
        assertEquals(min, b.x2 - b.x1, 1e-9)
        assertEquals(0.20, b.y1, 1e-9)
        assertEquals(0.60, b.y2, 1e-9)
    }

    @Test
    fun aBoxDrawnAlongTheBottomEdgeIsTheSmallestHeight() {
        val b = LayoutEdit.drawn(0.10, 0.99, 0.50, 1.0)
        assertEquals(1.0, b.y2, 0.0)
        assertEquals(min, b.y2 - b.y1, 1e-9)
    }

    /** ⚠ Away from the edges a drawn box is what the finger covered, in either direction. */
    @Test
    fun aBoxDrawnInTheMiddleIsWhatWasDragged() {
        val b = LayoutEdit.drawn(0.60, 0.70, 0.20, 0.30)
        assertEquals(0.20, b.x1, 1e-9)
        assertEquals(0.30, b.y1, 1e-9)
        assertEquals(0.60, b.x2, 1e-9)
        assertEquals(0.70, b.y2, 1e-9)
        // A short drag still makes the smallest box.
        val tiny = LayoutEdit.drawn(0.50, 0.50, 0.51, 0.51)
        assertEquals(min, tiny.x2 - tiny.x1, 1e-9)
        assertEquals(min, tiny.y2 - tiny.y1, 1e-9)
    }

    /**
     * ⭐ The box an older build stored (and any a shared flow carries): its near edges are past where a smallest box
     * can start. Every corner can be dragged and its width and height typed without an error, and nothing leaves the
     * picture.
     */
    @Test
    fun aNarrowBoxKeptAtTheEdgeCanStillBeResized() {
        val kept = MossLayout.Box(x1 = 0.98, y1 = 0.97, x2 = 1.0, y2 = 1.0)
        for (right in listOf(false, true)) for (lower in listOf(false, true)) {
            for ((ex, ey) in listOf(0.5 to 0.5, 0.99 to 0.99, 1.4 to 1.4, -0.3 to -0.3)) {
                val b = LayoutEdit.resized(kept, right, lower, ex, ey)
                for (v in listOf(b.x1, b.y1, b.x2, b.y2)) assertTrue("$b", v in 0.0..1.0)
            }
        }
        // Its left top corner pulled out makes it a whole box again.
        val wider = LayoutEdit.resized(kept, right = false, lower = false, ex = 0.5, ey = 0.5)
        assertEquals(0.5, wider.x1, 1e-9)
        assertEquals(0.5, wider.y1, 1e-9)
        // A typed width or height: the far edge stays on the picture.
        assertEquals(1.0, LayoutEdit.far(kept.x1, kept.x1 + 0.5), 0.0)
        assertEquals(1.0, LayoutEdit.far(kept.y1, kept.y1 + 0.01), 0.0)
    }

    /** ⚠ A box too small at the LEFT or top (a shared flow's numbers): the same edits, the same answer. */
    @Test
    fun aBoxThinnerThanTheSmallestAtTheLeftCanStillBeResized() {
        val kept = MossLayout.Box(x1 = 0.0, y1 = 0.0, x2 = 0.02, y2 = 0.01)
        val b = LayoutEdit.resized(kept, right = false, lower = false, ex = 0.3, ey = 0.3)
        assertEquals(0.0, b.x1, 0.0)
        assertEquals(0.0, b.y1, 0.0)
        val grown = LayoutEdit.resized(kept, right = true, lower = true, ex = 0.3, ey = 0.3)
        assertEquals(0.3, grown.x2, 1e-9)
        assertEquals(0.3, grown.y2, 1e-9)
    }

    /** ⚠ A resize of an ordinary box keeps the smallest side and the picture's edges, as it did. */
    @Test
    fun anOrdinaryResizeKeepsTheSmallestSide() {
        val box = MossLayout.Box(x1 = 0.2, y1 = 0.2, x2 = 0.6, y2 = 0.6)
        val squeezed = LayoutEdit.resized(box, right = true, lower = true, ex = 0.1, ey = 0.1)
        assertEquals(0.2 + min, squeezed.x2, 1e-9)
        assertEquals(0.2 + min, squeezed.y2, 1e-9)
        val pulled = LayoutEdit.resized(box, right = false, lower = false, ex = 0.9, ey = -0.5)
        assertEquals(0.6 - min, pulled.x1, 1e-9)
        assertEquals(0.0, pulled.y1, 0.0)
    }

    /** ⚠ A moved or typed place keeps the whole box inside; a box larger than the picture (a shared flow's) starts at 0. */
    @Test
    fun aMovedBoxStaysInside() {
        assertEquals(0.7, LayoutEdit.start(0.9, 0.3), 1e-9)
        assertEquals(0.0, LayoutEdit.start(-0.2, 0.3), 0.0)
        assertEquals(0.0, LayoutEdit.start(0.4, 1.5), 0.0)
    }
}
