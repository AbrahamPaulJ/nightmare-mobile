package com.abrah.nightmare

import android.app.Notification
import android.app.NotificationManager
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import java.io.File
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** ⭐ Two models queued and no room for either: the first one's reason is still there when the second has begun. */
@RunWith(RobolectricTestRunner::class)
class QueuedFailureStaysTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val vm = HarnessViewModel(app)
    private val nm = app.getSystemService(NotificationManager::class.java)
    private val a = ModelCatalog.byId("absolutereality")!!
    private val b = ModelCatalog.all.first { it.id != a.id && it.licence == null && it.buildFor(DeviceProbe.caps()) != null && !it.isCustom }

    /** ⚠ The NPU runtime comes before the check for room: without it here the test fetched its 204 MB from the internet, and that download outlived the test. */
    @Before
    fun runtimeIsHere() {
        for ((name, v) in QnnPack.FILES) sparseFile(File(BackendProcess.runtimeDir(app), name), v.first)
        assertTrue("control: the runtime is here", BackendProcess.runtimeHere(app))
    }

    @After
    fun stop() { DownloadNotice.clear(app); nm.cancelAll(); vm.viewModelScope.cancel() }

    /** ⚠ By the line's start: "AbsoluteReality" is a part of "AbsoluteReality Inpaint". */
    private fun String.linesOf(m: ModelSpec) = lines().count { it.startsWith("${m.label} failed") }

    private fun rows() = nm.activeNotifications.filter { it.id == DownloadNotice.FAILED_ID }

    @Test
    fun theFirstReasonStaysOnModelsAndInTheShade() {
        // ⚠ Robolectric's phone has 0 bytes free: every download is refused for room, with no network asked.
        vm.installModel(a)
        vm.installModel(b)
        assertEquals("control: the second waits", listOf(b.id), vm.downloadQueue)
        val until = System.currentTimeMillis() + 20_000
        while ((vm.installing != null || vm.downloadQueue.isNotEmpty() || rows().size < 2) && System.currentTimeMillis() < until) {
            shadowOf(android.os.Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        val said = vm.modelError.orEmpty()
        assertTrue(said, said.linesOf(a) == 1 && said.linesOf(b) == 1)
        assertEquals(setOf(a.label, b.label), rows().map { it.notification.extras.getString(Notification.EXTRA_TITLE) }.toSet())
        // ⭐ A tap of the person's own starts clean, and a model tried again takes its old row away.
        vm.installing = "pose-tool"
        vm.dismissModelError()
        assertNull(vm.modelError)
        DownloadNotice.progress(app, a.label, "starting", null)
        assertEquals(listOf(b.label), rows().map { it.tag })
        vm.installing = null
    }

    private fun until(what: String, done: () -> Boolean) {
        val end = System.currentTimeMillis() + 20_000
        while (!done()) {
            assertTrue("never: $what, ${vm.modelError}", System.currentTimeMillis() < end)
            shadowOf(android.os.Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
    }

    /** ⭐ The first is queued again while the second one's reason stands: its own old line goes, it is not there twice. */
    @Test
    fun aSecondTryTakesItsOwnOldLineAway() {
        vm.installModel(a)
        vm.installModel(b)
        until("both failed") { vm.installing == null && vm.downloadQueue.isEmpty() && rows().size == 2 }
        vm.installing = "pose-tool"
        vm.installModel(a)
        vm.installing = null
        until("tried again") { vm.installing == null && vm.downloadQueue.isEmpty() && vm.modelError?.lines()?.last()?.linesOf(a) == 1 }
        assertEquals(vm.modelError, 1, vm.modelError!!.linesOf(a))
        assertEquals(vm.modelError, 1, vm.modelError!!.linesOf(b))
    }

    /** ⭐ …and a success takes the failure's row out of the shade, also where no bar was shown in between. */
    @Test
    fun aSuccessTakesTheFailureOutOfTheShade() {
        DownloadNotice.done(app, "Canny", ok = false, detail = "no space")
        assertEquals(listOf("Canny"), rows().map { it.tag })
        DownloadNotice.done(app, "Canny", ok = true)
        assertTrue(rows().isEmpty())
    }
}
