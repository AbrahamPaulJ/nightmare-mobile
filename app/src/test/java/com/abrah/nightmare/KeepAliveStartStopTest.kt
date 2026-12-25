package com.abrah.nightmare

import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * ⭐ Review four: Android crashes an app that stops a service it asked to start in the foreground before that service
 * got to call startForeground. A hold that ends at once did that: a backend that exits as it starts, a download refused
 * in its first milliseconds. The stop now waits for the start, which stops itself when no hold is left.
 */
@RunWith(RobolectricTestRunner::class)
class KeepAliveStartStopTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()

    @org.junit.Before fun fresh() {
        BackendKeepAliveService.resetForTest()
        while (shadowOf(app).nextStartedService != null) Unit
        while (shadowOf(app).nextStoppedService != null) Unit
    }

    @org.junit.After fun stop() { BackendKeepAliveService.resetForTest() }

    /** Android delivering the start [BackendKeepAliveService.hold] asked for. */
    private fun deliver(start: Intent, id: Int = 1): BackendKeepAliveService =
        Robolectric.buildService(BackendKeepAliveService::class.java, start).create().startCommand(0, id).get()

    @Test
    fun aHoldThatEndsBeforeItsStartArrivesStopsNothingUntilItHas() {
        BackendKeepAliveService.hold(app, BackendKeepAliveService.BACKEND)
        val start = shadowOf(app).nextStartedService
        assertNotNull(start)
        BackendKeepAliveService.release(app, BackendKeepAliveService.BACKEND)
        assertNull("stopped before startForeground, Android crashes the app", shadowOf(app).nextStoppedService)

        val service = deliver(start)
        assertNotNull("it went to the foreground first", shadowOf(service).lastForegroundNotification)
        assertTrue("then stopped itself: nothing holds it", shadowOf(service).isStoppedBySelf)
    }

    @Test
    fun aHoldStillThereWhenItsStartArrivesKeepsTheService() {
        BackendKeepAliveService.hold(app, BackendKeepAliveService.DOWNLOAD, "downloading")
        val service = deliver(shadowOf(app).nextStartedService)
        assertFalse(shadowOf(service).isStoppedBySelf)

        BackendKeepAliveService.release(app, BackendKeepAliveService.DOWNLOAD)
        assertEquals(
            "started, so the last release stops it as before",
            BackendKeepAliveService::class.java.name, shadowOf(app).nextStoppedService?.component?.className,
        )
    }

    private val shown get() = shadowOf(app.getSystemService(android.app.NotificationManager::class.java))

    /** ⭐ Android refuses a start from the background. Two such holds, one ended: an ongoing notification stayed with no service behind it. */
    @Test
    fun aHoldThatWasRefusedPostsNothing() {
        app.getSystemService(android.app.NotificationManager::class.java).cancelAll()
        val background = object : android.content.ContextWrapper(app) {
            override fun startForegroundService(service: Intent?): android.content.ComponentName = throw IllegalStateException("not allowed from the background")
        }
        BackendKeepAliveService.hold(background, BackendKeepAliveService.BACKEND)
        BackendKeepAliveService.hold(background, BackendKeepAliveService.SONG, "making a song")
        assertEquals("both are remembered", 2, BackendKeepAliveService.holdsForTest().size)
        BackendKeepAliveService.release(background, BackendKeepAliveService.BACKEND)
        assertEquals(0, shown.size())
        BackendKeepAliveService.release(background, BackendKeepAliveService.SONG)
        assertEquals(0, shown.size())
    }

    /** ...and with the service up, the line of the hold that is left is shown, as ever. */
    @Test
    fun aHoldThatIsLeftShowsItsLine() {
        BackendKeepAliveService.hold(app, BackendKeepAliveService.DOWNLOAD, "downloading")
        deliver(shadowOf(app).nextStartedService)
        BackendKeepAliveService.hold(app, BackendKeepAliveService.SONG, "making a song")
        BackendKeepAliveService.release(app, BackendKeepAliveService.SONG)
        assertEquals("downloading", shown.allNotifications.last().extras.getString(android.app.Notification.EXTRA_TEXT))
    }

    @Test
    fun aSecondHoldTakenBeforeTheFirstStartArrivesKeepsTheService() {
        BackendKeepAliveService.hold(app, BackendKeepAliveService.BACKEND)
        val first = shadowOf(app).nextStartedService
        BackendKeepAliveService.release(app, BackendKeepAliveService.BACKEND)
        BackendKeepAliveService.hold(app, BackendKeepAliveService.DOWNLOAD, "downloading")
        val second = shadowOf(app).nextStartedService
        assertNull(shadowOf(app).nextStoppedService)

        assertFalse("a download holds it", shadowOf(deliver(first, 1)).isStoppedBySelf)
        assertFalse(shadowOf(deliver(second, 2)).isStoppedBySelf)
        BackendKeepAliveService.release(app, BackendKeepAliveService.DOWNLOAD)
        assertNotNull(shadowOf(app).nextStoppedService)
    }
}
