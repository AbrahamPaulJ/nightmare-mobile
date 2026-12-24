package com.abrah.nightmare.canvas

import com.abrah.nightmare.MaskState
import com.abrah.nightmare.SdSampler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ⭐ Review canvas-and-mask-4: Clear in the mask window takes the mask picture as well as the strokes, so the
 * history's step holds the picture too, and Undo puts it back. The window's own steps, through [EditHistory], as
 * the window drives it: observe every change, and on Undo write what [MaskSnapshot.paramWrites] says.
 */
class MaskPictureUndoTest {

    private val stroke = "s0.3:0.5,0.5~0,0.02"

    private fun step(ops: String?, params: Map<String, String>) = MaskSnapshot.of(MaskState.decode(ops), params)

    @Test
    fun undoAfterClearBringsTheMaskPictureBack() {
        val picked = mapOf(SdSampler.MASK_IMAGE to "content://mask")
        val history = EditHistory<MaskSnapshot>()
        // A picture and no strokes: Clear used to change nothing the history saw, so it recorded no step at all.
        val before = step(null, picked)
        history.observe(before)
        val cleared = step(null, emptyMap())
        history.observe(cleared)
        assertTrue("Clear is a step", history.canUndo)
        var writes = emptyList<Pair<String, String>>()
        history.undo(cleared) { writes = cleared.paramWrites(it) }
        assertEquals(listOf(SdSampler.MASK_IMAGE to "content://mask"), writes)
        // …and Redo takes it out again.
        history.observe(before)
        history.redo(before) { writes = before.paramWrites(it) }
        assertEquals(listOf(SdSampler.MASK_IMAGE to ""), writes)
    }

    @Test
    fun undoAfterClearBringsBackTheStrokesAndThePicture() {
        val picked = mapOf(SdSampler.MASK_IMAGE to "content://mask")
        val before = step(stroke, picked)
        val cleared = step(null, emptyMap())
        assertEquals(before.strokes, MaskState.decode(stroke).encode())
        assertEquals(listOf(SdSampler.MASK_IMAGE to "content://mask"), cleared.paramWrites(before))
        // ⚠ The control: a step that keeps the picture writes nothing for it.
        assertEquals(emptyList<Pair<String, String>>(), step(null, picked).paramWrites(before))
    }
}
