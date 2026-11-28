package com.abrah.nightmare

import com.abrah.nightmare.vlm.VisionDescriber
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** GitHub #151: a model that will not load on two NPU sessions tries one, then the CPU, then gives up. */
class VlmFallbackTest {
    @Test
    fun theLadderEndsOnTheCpu() {
        assertEquals("HTP0", VisionDescriber.fallbackDevices("HTP0:0,HTP0:1"))
        assertEquals("none", VisionDescriber.fallbackDevices("HTP0"))
        assertNull(VisionDescriber.fallbackDevices("none"))
    }
}
