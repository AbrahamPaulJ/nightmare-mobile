package com.abrah.nightmare

import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * ⭐ A run holds the background service from its start to its end. ⚠⚠ Only the engine did, and a clip in parts stops the engine between
 * two of them: with the screen off Android refused the next hold, and nothing kept the app up for the rest of the job.
 */
@RunWith(RobolectricTestRunner::class)
class RunHoldTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val holds get() = BackendKeepAliveService.holdsForTest()

    @Before
    fun fresh() {
        BackendIdle.resetForTest(); BackendKeepAliveService.resetForTest()
        while (shadowOf(app).nextStartedService != null) Unit
        while (shadowOf(app).nextStoppedService != null) Unit
    }

    @After
    fun end() { fresh(); RunHold.forgetForTest() }

    /** ⚠ No test here hands it the app: [NightmareApp] does, and without that no run holds anything. */
    @Test
    fun theAppItselfTakesTheHold() {
        RunHold.forgetForTest()
        BackendIdle.begin()
        assertTrue("nobody has said which app", holds.isEmpty())
        BackendIdle.end()
        (app as NightmareApp).onCreate()
        BackendIdle.begin()
        assertEquals(setOf(BackendKeepAliveService.RUN), holds)
        BackendIdle.end()
    }

    /** The check at each app opening uses the engine and holds nothing; a run that begins beside it does. */
    @Test
    fun theCheckAtTheAppsOpeningTakesNone() {
        BackendIdle.begin(hold = false)
        assertTrue(holds.isEmpty())
        BackendIdle.begin()
        assertEquals(setOf(BackendKeepAliveService.RUN), holds)
        BackendIdle.end()
        BackendIdle.end()
        assertTrue(holds.isEmpty())
        val src = java.io.File("src/main/java/com/abrah/nightmare/HarnessViewModel.kt").readText()
        assertTrue("BackendIdle.begin(hold = label != \"health\")" in src)
    }

    @Test
    fun theServiceStaysUpWhileARunRestartsItsEngine() {
        BackendIdle.begin()
        assertEquals(setOf(BackendKeepAliveService.RUN), holds)
        val service = Robolectric.buildService(BackendKeepAliveService::class.java, shadowOf(app).nextStartedService).create().startCommand(0, 1)
        try {
            BackendKeepAliveService.hold(app, BackendKeepAliveService.BACKEND)
            service.withIntent(shadowOf(app).nextStartedService).startCommand(0, 2)
            BackendKeepAliveService.release(app, BackendKeepAliveService.BACKEND)
            assertNull("the engine is down between two parts, the run is not over", shadowOf(app).nextStoppedService)
            BackendIdle.begin()
            BackendIdle.end()
            assertNull("a graph inside the run ended", shadowOf(app).nextStoppedService)
            BackendIdle.end()
            assertNotNull("the run is over", shadowOf(app).nextStoppedService)
            assertTrue(holds.isEmpty())
        } finally { service.destroy() }
    }

    @Test
    fun aHoldAndroidRefusedIsAskedForAgainInFrontAndNeverAfterTheRun() {
        var refuses = true
        var asked = 0
        RunHold.start(object : ContextWrapper(app) {
            override fun getApplicationContext(): Context = this
            override fun startForegroundService(service: Intent?): android.content.ComponentName? {
                asked++
                if (refuses) throw IllegalStateException("not allowed from the background")
                return super.startForegroundService(service)
            }
        })
        BackendIdle.begin()
        assertEquals("the run goes on without it", 1, asked)
        refuses = false
        BackendIdle.visible()
        assertEquals("asked again in front", 2, asked)
        BackendIdle.visible()
        assertEquals("once is enough", 2, asked)
        BackendIdle.end()
        assertFalse(BackendKeepAliveService.RUN in holds)
        BackendIdle.visible()
        assertEquals("no run, no hold", 2, asked)
    }

    /** ⚠ A retry needs a backend; that the run before it hands its use on is read from the source. */
    @Test
    fun aRunThatFollowsByItselfTakesOverTheHold() {
        val src = java.io.File("src/main/java/com/abrah/nightmare/HarnessViewModel.kt").readText().replace("\r\n", "\n")
        val end = src.substringAfter("RunLock.release(BackendIdle.CANVAS)\n                val retry")
        assertTrue(end.indexOf("if (retry) BackendIdle.begin()") in 0 until end.indexOf("BackendIdle.end()"))
        assertTrue("runCanvas(auto = true); runJob?.join() } finally { BackendIdle.end() }" in end)
    }
}
