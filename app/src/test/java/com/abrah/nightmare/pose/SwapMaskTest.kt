package com.abrah.nightmare.pose

import android.graphics.BitmapFactory
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/** ⭐ [SwapMask] against the study's own masks and OpenCV's answers: the same to the pixel. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SwapMaskTest {
    private class M(val on: BooleanArray, val w: Int, val h: Int)

    private fun mask(name: String): M {
        val b = javaClass.getResourceAsStream("/anima-pose/$name.png")!!.use { BitmapFactory.decodeStream(it) }
        val px = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
        return M(BooleanArray(px.size) { px[it] and 0xFF > 127 }, b.width, b.height)
    }

    private fun same(name: String, want: M, got: BooleanArray) = assertEquals(name, 0, want.on.indices.count { want.on[it] != got[it] })

    /** The study's own mask from the same clean outline. */
    @Test
    fun theStudysGrowth() {
        val m = mask("dirty-clean")
        same("mask", mask("dirty-mask"), SwapMask.grown(m.on, m.w, m.h))
    }

    @Test
    fun aLargeHoleStaysOpenAndSoDoesTheEdge() {
        val w = 200; val h = 100
        fun ring(hole: Int) = BooleanArray(w * h) { i -> val x = i % w; val y = i / w; x in 20 until 120 && y in 10 until 90 && !(x in 50 until 50 + hole && y in 40 until 40 + hole) }
        assertEquals("64 of 80 pixels allowed", 8000, SwapMask.filled(ring(8), w, h).count { it })
        assertEquals(8000 - 81, SwapMask.filled(ring(9), w, h).count { it })
        val bay = BooleanArray(w * h) { i -> i % w < 100 && !(i % w < 5 && i / w in 40 until 45) }
        assertArrayEquals("open to the picture's edge: no hole", bay, SwapMask.filled(bay, w, h))
        assertEquals("nothing", 0, SwapMask.grown(BooleanArray(w * h), w, h).count { it })
    }
}
