package com.abrah.nightmare

import android.os.Looper
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import java.net.InetAddress
import java.net.ServerSocket
import java.time.Duration
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowSystemClock

/**
 * ⭐ A download keeps the CPU awake for its whole length ([HarnessViewModel.installing]). It held the foreground service
 * alone, so with the screen off the phone could sleep in the pause between two tries and the download stood still.
 */
@RunWith(RobolectricTestRunner::class)
class DownloadAwakeTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val vm = HarnessViewModel(app)
    private val savedNap = ModelInstaller.nap

    @Before
    fun fresh() {
        RunWakeLock.resetForTest()
        BackendKeepAliveService.resetForTest()
        // ⚠ The service's path, also in a build that uses the job (`DownloadJobTest` has that one).
        DownloadJob.resetForTest()
        DownloadJob.enabled = false
    }

    /** ⚠ Robolectric records a start and never delivers it, and a start on its way is never stopped: Android's part, done here. */
    private fun deliverStarts() {
        while (true) {
            val start = shadowOf(app).nextStartedService ?: return
            if (start.component?.className != BackendKeepAliveService::class.java.name) continue
            Robolectric.buildService(BackendKeepAliveService::class.java, start).create().startCommand(0, 1)
        }
    }

    /** ⚠ The scope first: clearing `installing` starts the next queued download in it. */
    @After
    fun stop() {
        vm.viewModelScope.cancel()
        vm.installing = null
        RunWakeLock.resetForTest()
        BackendKeepAliveService.resetForTest()
        DownloadJob.resetForTest()
        ModelInstaller.nap = savedNap
        DeviceProbe.measuredForTest(null)
        Prefs.setDownloadBase(app, Prefs.HF_ORIGIN)
    }

    @Test
    fun aDownloadKeepsTheCpuAwakeUntilItEnds() {
        vm.installing = "pose-tool"
        assertTrue(RunWakeLock.heldForTest())
        vm.installing = null
        assertFalse("given back at its end", RunWakeLock.heldForTest())
    }

    /** ⚠ Each ends on its own clock: a download that lands does not let the phone sleep under a render. */
    @Test
    fun aRunBesideItKeepsItsOwnHold() {
        RunWakeLock.begin(app)
        vm.installing = "pose-tool"
        vm.installing = null
        assertTrue("the run goes on", RunWakeLock.heldForTest())
        RunWakeLock.end()
        assertFalse(RunWakeLock.heldForTest())
    }

    /** ⭐ The hold ends by itself after an hour. Several GB on a slow link take longer; one that hangs does not keep it. */
    @Test
    fun aLongDownloadKeepsTheHoldAndAHungOneLosesIt() {
        vm.installing = "pose-tool"
        repeat(3) {
            ShadowSystemClock.advanceBy(Duration.ofMinutes(50))
            vm.tickProgress(ModelInstaller.Progress("downloading", it + 1L, 10L))
        }
        ShadowSystemClock.advanceBy(Duration.ofMinutes(50))
        assertTrue("200 minutes in, and it still moves", RunWakeLock.heldForTest())
        ShadowSystemClock.advanceBy(Duration.ofMinutes(20))
        assertFalse("over an hour with no progress", RunWakeLock.heldForTest())
    }

    /**
     * ⭐ The next queued model starts under the holds of the one before it. The service was stopped between the two, and
     * Android refuses to start it again for an app that is out of sight.
     */
    @Test
    fun aQueuedModelTakesTheHoldsOver() {
        // Every connection is hung up on, so the queued download fails without asking any site.
        ServerSocket(0, 64, InetAddress.getLoopbackAddress()).use { dead ->
            Thread {
                while (true) runCatching { dead.accept().close() }.onFailure { return@Thread }
            }.apply { isDaemon = true }.start()
            Prefs.setDownloadBase(app, "http://127.0.0.1:${dead.localPort}/")
            ModelInstaller.coldForTest()
            ModelInstaller.nap = {}
            val caps = DeviceProbe.Caps(arch = 79, vtcmMb = 8, measured = true, soc = "SM8750")
            DeviceProbe.measuredForTest(caps)
            val spec = ModelCatalog.builtIn.first { it.licence == null && it.buildFor(caps) != null }

            vm.installing = "pose-tool"
            deliverStarts()
            vm.installModel(spec)
            assertEquals(listOf(spec.id), vm.downloadQueue)
            vm.installing = null
            assertEquals("the queued one started", spec.id, vm.installing)
            assertNull("the service was not stopped in between", shadowOf(app).nextStoppedService)
            assertTrue(RunWakeLock.heldForTest())
            deliverStarts()

            val until = System.currentTimeMillis() + 20_000
            while (vm.installing != null && System.currentTimeMillis() < until) {
                shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(10)
            }
            assertNull("it ended", vm.installing)
            assertEquals(BackendKeepAliveService::class.java.name, shadowOf(app).nextStoppedService?.component?.className)
            assertFalse("and gave the CPU back", RunWakeLock.heldForTest())
        }
    }
}
