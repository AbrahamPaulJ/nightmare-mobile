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

    /** ⭐ A launch waits for the answer: the checkpoint and the vision model do not fit in memory together. */
    @Test
    fun aLaunchWaitsForTheAnswer() = kotlinx.coroutines.runBlocking {
        val asked = java.util.concurrent.CountDownLatch(1)
        val answer = java.util.concurrent.CountDownLatch(1)
        val t = Thread { VisionDescriber.whileAnswering { asked.countDown(); answer.await() } }.apply { start() }
        asked.await()
        assertEquals("still waiting", null, kotlinx.coroutines.withTimeoutOrNull(300) { VisionDescriber.awaitAnswer() })
        answer.countDown()
        t.join()
        assertEquals(Unit, kotlinx.coroutines.withTimeoutOrNull(2000) { VisionDescriber.awaitAnswer() })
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
            VisionDescriber.whileAnswering {
                VisionDescriber.trim()
                assertEquals("nothing is told to end under the answer", 0, binds)
            }
            assertEquals("the trim that was asked is done once the answer is there", 1, binds)
            VisionDescriber.lastUse = System.currentTimeMillis()
            VisionDescriber.whileAnswering { }
            assertEquals("an answer nobody asked to trim keeps the model for the next", 1, binds)
            VisionDescriber.trim()
            assertEquals("idle, it ends", 2, binds)
        } finally {
            VisionDescriber.appContext = null
            VisionDescriber.lastUse = 0L
        }
    }
}
