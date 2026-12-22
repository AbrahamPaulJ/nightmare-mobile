package com.abrah.nightmare.vlm

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** ⭐ Audit A14-1: Describe or Enhance during a render refuses; it stopped the backend under the render. */
@RunWith(RobolectricTestRunner::class)
class DescribeUnderRenderTest {
    private val gb = 1L shl 30

    @Test
    fun aRenderIsNotStoppedForDescribe() {
        assertEquals(VisionDescriber.Unload.REFUSE, VisionDescriber.unloadFor(4 * gb, loaded = true, rendering = true))
        assertEquals(VisionDescriber.Unload.STOP, VisionDescriber.unloadFor(4 * gb, loaded = true, rendering = false))
        assertEquals(VisionDescriber.Unload.NO, VisionDescriber.unloadFor(6 * gb, loaded = true, rendering = true))
        assertEquals(VisionDescriber.Unload.NO, VisionDescriber.unloadFor(4 * gb, loaded = false, rendering = true))
    }

    /** ⭐ Audit A05-2: leaving the app, or a Run starting, does not end the process under an answer. */
    @Test
    fun trimLeavesAnAnswerInFlightAlone() {
        var binds = 0
        val ctx = object : android.content.ContextWrapper(androidx.test.core.app.ApplicationProvider.getApplicationContext()) {
            override fun bindService(i: android.content.Intent, c: android.content.ServiceConnection, flags: Int): Boolean { binds++; return false }
        }
        VisionDescriber.appContext = ctx
        VisionDescriber.lastUse = System.currentTimeMillis()
        try {
            VisionDescriber.whileAnswering { VisionDescriber.trim() }
            assertEquals("nothing is told to end", 0, binds)
            VisionDescriber.trim()
            assertEquals("idle, it ends", 1, binds)
        } finally {
            VisionDescriber.appContext = null
            VisionDescriber.lastUse = 0L
        }
    }
}
