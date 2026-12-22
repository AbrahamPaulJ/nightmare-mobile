package com.abrah.nightmare.vlm

import org.junit.Assert.assertEquals
import org.junit.Test

/** ⭐ Audit A14-1: Describe or Enhance during a render refuses; it stopped the backend under the render. */
class DescribeUnderRenderTest {
    private val gb = 1L shl 30

    @Test
    fun aRenderIsNotStoppedForDescribe() {
        assertEquals(VisionDescriber.Unload.REFUSE, VisionDescriber.unloadFor(4 * gb, loaded = true, rendering = true))
        assertEquals(VisionDescriber.Unload.STOP, VisionDescriber.unloadFor(4 * gb, loaded = true, rendering = false))
        assertEquals(VisionDescriber.Unload.NO, VisionDescriber.unloadFor(6 * gb, loaded = true, rendering = true))
        assertEquals(VisionDescriber.Unload.NO, VisionDescriber.unloadFor(4 * gb, loaded = false, rendering = true))
    }
}
