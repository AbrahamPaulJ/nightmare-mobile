package com.abrah.nightmare.npu

import androidx.lifecycle.viewModelScope
import com.abrah.nightmare.DeviceProbe
import kotlinx.coroutines.cancel
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** ⭐ GitHub #122: Neodragon's contexts are v79 binaries, so a chip KNOWN to be below v79 never sees it. */
@RunWith(RobolectricTestRunner::class)
class VideoGateTest {

    private val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
    private val prefs get() = ctx.getSharedPreferences("nightmare.prefs", android.content.Context.MODE_PRIVATE)

    @org.junit.After
    fun forget() {
        prefs.edit().clear().commit()
        VideoGate.load(ctx, 1)
    }

    /** ⭐ Audit A12-6: the app swiped away in the seconds after an update hid Neodragon until the next update. */
    @Test
    fun aProbeCutShortIsAskedOnceMoreOnAPhoneThatPassedBefore() {
        prefs.edit().putString("video_gate_1", "yes").putString("video_gate_2", "probing").commit()
        VideoGate.load(ctx, 2)
        assertEquals("asked again", null, VideoGate.supported)
        // It dies again.
        prefs.edit().putString("video_gate_2", "probing").commit()
        VideoGate.load(ctx, 2)
        assertEquals("twice is a no", false, VideoGate.supported)
        VideoGate.load(ctx, 2)
        assertEquals("and stays one", false, VideoGate.supported)
    }

    /** ⭐ …and on a fresh install, where the check runs at the end of the first model's download: an Exit there lost Neodragon. */
    @Test
    fun aProbeCutShortOnAFreshInstallIsAskedOnceMoreToo() {
        repeat(2) { death ->
            prefs.edit().putString("video_gate_2", "probing").commit()
            VideoGate.load(ctx, 2)
            assertEquals("death ${death + 1}", if (death == 0) null else false, VideoGate.supported)
        }
        VideoGate.load(ctx, 2)
        assertEquals("and stays one", false, VideoGate.supported)
    }

    /**
     * ⭐ The first start of a fresh install fetched the NPU runtime for this question, 36 to 204 MB with no word. It asks nothing until a
     * model's install has brought it, and an app closed meanwhile leaves no "probing" that would read as a "no".
     */
    @Test
    fun theFirstStartDownloadsNothingAndTheEndOfAnInstallAsksAgain() {
        val app = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>()
        val code = com.abrah.nightmare.BuildConfig.VERSION_CODE
        val runtime = com.abrah.nightmare.BackendProcess.runtimeDir(app).apply { deleteRecursively() }
        DeviceProbe.measuredForTest(caps(79, "SM8750").copy(measured = true))
        VideoGate.load(ctx, code)
        val vm = com.abrah.nightmare.HarnessViewModel(app)
        fun until(what: String, done: () -> Boolean) {
            val end = System.currentTimeMillis() + 15_000
            while (!done()) {
                assertTrue("never: $what", System.currentTimeMillis() < end)
                org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); Thread.sleep(5)
            }
        }
        try {
            vm.probeVideoSupport()
            until("it waits") { vm.videoProbeWaits }
            assertEquals("nothing fetched", emptyList<String>(), runtime.list().orEmpty().toList())
            assertEquals("nothing written", null, prefs.getString("video_gate_$code", null))
            VideoGate.load(ctx, code)
            assertEquals("not known, which shows video", null, VideoGate.supported)
            // The runtime is here now, and an install ends.
            runtime.mkdirs()
            for (n in DeviceProbe.runtimeLibs(com.abrah.nightmare.QnnPack.FILES.keys.toList())) {
                com.abrah.nightmare.sparseFile(java.io.File(runtime, n), com.abrah.nightmare.QnnPack.FILES.getValue(n).first)
            }
            vm.installing = "a_model"
            vm.installing = null
            until("the answer") { VideoGate.supported != null }
            assertTrue(prefs.getString("video_gate_$code", null) in listOf("yes", "no"))
        } finally {
            vm.viewModelScope.cancel()
            runtime.deleteRecursively()
            DeviceProbe.measuredForTest(null)
        }
    }

    private fun withRuntime(block: (com.abrah.nightmare.HarnessViewModel, (String, () -> Boolean) -> Unit) -> Unit) {
        val app = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>()
        val runtime = com.abrah.nightmare.BackendProcess.runtimeDir(app).apply { deleteRecursively(); mkdirs() }
        DeviceProbe.measuredForTest(caps(79, "SM8750").copy(measured = true))
        for (n in DeviceProbe.runtimeLibs(com.abrah.nightmare.QnnPack.FILES.keys.toList())) {
            com.abrah.nightmare.sparseFile(java.io.File(runtime, n), com.abrah.nightmare.QnnPack.FILES.getValue(n).first)
        }
        VideoGate.load(ctx, com.abrah.nightmare.BuildConfig.VERSION_CODE)
        val vm = com.abrah.nightmare.HarnessViewModel(app)
        try {
            block(vm) { what, done ->
                val end = System.currentTimeMillis() + 15_000
                while (!done()) {
                    assertTrue("never: $what", System.currentTimeMillis() < end)
                    org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); Thread.sleep(5)
                }
            }
        } finally {
            vm.viewModelScope.cancel()
            runtime.deleteRecursively()
            DeviceProbe.measuredForTest(null)
        }
    }

    /** ⭐ The check loads the NPU into this process: not beside a render, an API client's included. */
    @Test
    fun theCheckWaitsWhileAnApiClientRenders() = withRuntime { vm, until ->
        assertTrue(com.abrah.nightmare.RunLock.tryAcquire("api"))
        try {
            vm.probeVideoSupport()
            assertTrue(vm.videoProbeWaits)
        } finally { com.abrah.nightmare.RunLock.release("api") }
        assertEquals("nothing written", null, prefs.getString("video_gate_${com.abrah.nightmare.BuildConfig.VERSION_CODE}", null))
        vm.probeVideoSupport()
        until("the control: asked with nothing rendering") { VideoGate.supported != null }
    }

    /** ⭐ The answer comes before Neodragon's 8.6 GB: a "no" ends the download before its first file. */
    @Test
    fun neodragonIsNotDownloadedOnAPhoneThatSaysNo() = withRuntime { vm, until ->
        prefs.edit().putString("video_gate_${com.abrah.nightmare.BuildConfig.VERSION_CODE}", "no").commit()
        VideoGate.load(ctx, com.abrah.nightmare.BuildConfig.VERSION_CODE)
        vm.installVideoModels()
        until("it ends") { vm.installing == null }
        assertTrue(vm.modelError.orEmpty(), vm.modelError.orEmpty().contains(ctx.getString(com.abrah.nightmare.R.string.cannot_run_it)))
        assertEquals("not one file", emptyList<String>(), NpuFiles.ctxDir(ctx).list().orEmpty().toList())
    }

    /** ⭐ Audit A12-6: hidden is hidden, but files already here keep a row, with nothing on it but Delete. */
    @Test
    fun aHiddenNeodragonShowsOnlyWhileItsFilesAreHere() {
        val row = com.abrah.nightmare.ui.VideoRow(installedBytes = 5L, totalBytes = 9L, missing = listOf("x"), weightsMissing = emptyList())
        assertEquals(row, row.shown(hidden = false))
        assertTrue(row.shown(hidden = true)!!.deleteOnly)
        assertEquals(null, row.copy(installedBytes = 0L).shown(hidden = true))
    }

    private fun caps(arch: Int, soc: String, qualcomm: Boolean = true) =
        DeviceProbe.Caps(arch = arch, vtcmMb = 8, measured = false, soc = soc, qualcomm = qualcomm)

    @Test
    fun anEightSGen4IsBelowTheFloor() = assertTrue(VideoGate.belowFloor(caps(73, "SM8735")))

    @Test
    fun anEightEliteIsNot() = assertFalse(VideoGate.belowFloor(caps(79, "SM8750")))

    @Test
    fun anUnknownChipStillAsksTheCanary() =
        assertFalse(VideoGate.belowFloor(caps(DeviceProbe.FLOOR_ARCH, "XYZ1234")))

    @Test
    fun aChipKnownNotToBeASnapdragonIsBelowIt() = assertTrue(VideoGate.belowFloor(caps(DeviceProbe.FLOOR_ARCH, "MT6989", qualcomm = false)))
}
