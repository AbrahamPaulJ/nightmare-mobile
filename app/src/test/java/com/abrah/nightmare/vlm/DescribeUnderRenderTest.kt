package com.abrah.nightmare.vlm

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowProcess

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
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        VisionDescriber.appContext = ctx
        try {
            vlmProcess(ctx, 4101)
            VisionDescriber.whileAnswering {
                VisionDescriber.trim()
                assertEquals("not ended under the answer", false, ShadowProcess.wasKilled(4101))
            }
            assertEquals("the trim that was asked is done once the answer is there", true, ShadowProcess.wasKilled(4101))
            vlmProcess(ctx, 4102)
            VisionDescriber.whileAnswering { }
            assertEquals("an answer nobody asked to trim keeps the model for the next", false, ShadowProcess.wasKilled(4102))
            VisionDescriber.trim()
            assertEquals("idle, it ends", true, ShadowProcess.wasKilled(4102))
        } finally {
            vlmProcess(ctx, null)
            VisionDescriber.appContext = null
        }
    }

    private fun passes(ms: Long) {
        val timers = org.robolectric.shadows.ShadowLooper.getAllLoopers().single { it.thread.name == "idle-release" }
        org.robolectric.Shadows.shadowOf(timers).idleFor(ms, java.util.concurrent.TimeUnit.MILLISECONDS)
    }

    /**
     * ⭐ Five minutes after the last answer the model goes, with the app in front (Abraham, 2027-01-02). ⚠ The app counts: nothing here runs in
     * the `:vlm` process, which Android freezes.
     */
    @Test
    fun theModelGoesFiveMinutesAfterTheLastAnswer() {
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        VisionDescriber.appContext = ctx
        try {
            vlmProcess(ctx, 4201)
            VisionDescriber.whileAnswering { }
            passes(290_000)
            assertEquals("a pause keeps it", false, ShadowProcess.wasKilled(4201))
            // A question just before the time, and one being answered as it passes: it counts from the end of the last one.
            VisionDescriber.whileAnswering {
                VisionDescriber.whileAnswering { }
                passes(600_000)
                assertEquals("never under an answer", false, ShadowProcess.wasKilled(4201))
            }
            passes(290_000)
            assertEquals("counted anew", false, ShadowProcess.wasKilled(4201))
            passes(11_000)
            assertEquals("five minutes", true, ShadowProcess.wasKilled(4201))
            assertEquals("the process's own end comes after the app's", true, VlmService.IDLE_MS > VisionDescriber.IDLE_MS)
        } finally {
            vlmProcess(ctx, null)
            VisionDescriber.appContext = null
        }
    }
}

/** ⭐ As on a phone: the process runs, and is listed, before a question is connected to it. Without that the app knows no pid and reads none of its log. */
internal class ListedAtTheBind(app: android.content.Context, private val pid: Int = 4301) : android.content.ContextWrapper(app) {
    override fun getApplicationContext(): android.content.Context = this
    override fun bindService(service: android.content.Intent, conn: android.content.ServiceConnection, flags: Int): Boolean {
        if (flags and BIND_IMPORTANT != 0) vlmProcess(baseContext, pid)
        return super.bindService(service, conn, flags)
    }
}

/** What Android lists for this app: the vision model's process [pid], or none. */
internal fun vlmProcess(ctx: android.content.Context, pid: Int?) {
    val am = ctx.getSystemService(android.content.Context.ACTIVITY_SERVICE) as android.app.ActivityManager
    org.robolectric.Shadows.shadowOf(am).setProcesses(
        listOfNotNull(pid).map { android.app.ActivityManager.RunningAppProcessInfo(ctx.packageName + ":vlm", it, arrayOf(ctx.packageName)) },
    )
}
