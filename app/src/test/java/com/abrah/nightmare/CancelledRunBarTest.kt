package com.abrah.nightmare

import android.os.Looper
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * ⭐ Review four, the owner's call (2026-12-24): the run bar says a run was cancelled for a Run or a batch only, and in
 * the person's language. It said "cancelled" in English in all five, and after ANY cancelled run: an upscale or a face
 * edit stopped in Results wrote it on the canvas's bar, over whatever the last Run had left there.
 */
@RunWith(RobolectricTestRunner::class)
class CancelledRunBarTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val vm = HarnessViewModel(app)

    @org.junit.Before fun fresh() { BackendIdle.resetForTest(); RunWakeLock.resetForTest() }

    @org.junit.After fun stop() {
        vm.viewModelScope.cancel()
        RunLock.release(BackendIdle.CANVAS)
        BackendIdle.resetForTest()
        RunWakeLock.resetForTest()
    }

    private fun until(done: () -> Boolean) {
        repeat(400) {
            shadowOf(Looper.getMainLooper()).idle()
            if (done()) return
            Thread.sleep(5)
        }
    }

    /** A run under [label] that goes on until it is stopped, stopped the way the Cancel button stops one. */
    private fun cancelARun(label: String) {
        var started = false
        assertNull("the control: $label starts", vm.run(label) { started = true; awaitCancellation() })
        until { started }
        assertTrue("the control: $label is running", started && vm.busy)
        vm.cancelRun()
        until { !vm.busy }
        assertFalse("the control: $label has ended", vm.busy)
    }

    /** What an earlier Run left on the bar: it ran out of memory. */
    private fun anEarlierRunFailed(): String {
        assertNull(vm.run("graph") { throw OutOfMemoryError("cancelled-run-bar-test") })
        until { vm.runError != null && !vm.busy }
        val left = app.getString(R.string.run_no_memory)
        assertEquals("the control: the bar holds the earlier failure", left, vm.runError)
        return left
    }

    /** The four things Results starts under the same latch as a Run ([HarnessViewModel.run]'s labels). */
    private val fromResults = listOf("upscale", "upscale-batch", "face edit", "ultrafix")

    @Test
    fun aCancelledRunSaysSo() {
        cancelARun("canvas")
        assertEquals(app.getString(R.string.run_cancelled), vm.runError)
    }

    @Test
    fun aCancelledBatchSaysSo() {
        cancelARun("batch")
        assertEquals(app.getString(R.string.run_cancelled), vm.runError)
    }

    @Test
    fun aCancelInResultsWritesNothingOnAnEmptyBar() {
        for (label in fromResults) {
            cancelARun(label)
            assertNull("$label: the bar showed nothing, and shows nothing", vm.runError)
        }
    }

    @Test
    fun aCancelInResultsLeavesWhatTheLastRunSaid() {
        val left = anEarlierRunFailed()
        for (label in fromResults) {
            cancelARun(label)
            assertEquals("$label: the bar keeps what it showed", left, vm.runError)
        }
    }

    /** ⚠ The same Cancel, of a Run this time: the bar is the Run's again. */
    @Test
    fun aCancelledRunTakesTheBarFromAnEarlierFailure() {
        anEarlierRunFailed()
        cancelARun("canvas")
        assertEquals(app.getString(R.string.run_cancelled), vm.runError)
    }

    /**
     * ⭐ SD 1.5's GPU failed and the Run starts once more on the CPU by itself: a Cancel before that ends it there.
     * ⚠ [cancel] false is the control: without it the second Run does start.
     */
    private fun repeatsAfterAGpuFailure(cancel: Boolean): Boolean {
        val again = app.getString(R.string.run_auto_retry)
        DeviceProbe.measuredForTest(DeviceProbe.Caps(66, 2, measured = true, soc = "SM8250"))
        val before = BackendProcess.lastModelId
        BackendProcess.exitForTest(null, null)
        BackendProcess.lastModelForTest(V1_MODEL)
        MnnRoute.lastOnGpu = true
        try {
            assertNull(vm.run("canvas") { if (cancel) vm.cancelRun(); vm.runFailed("the engine ${MnnRoute.BLANK}") })
            until { !vm.busy }
            assertTrue("the control: the GPU's failure was learned", MnnRoute.failed)
            return vm.log.any { it.text == again }
        } finally {
            until { !vm.busy }
            BackendProcess.lastModelForTest(before)
            MnnRoute.failedForTest(false)
            MnnRoute.lastOnGpu = false
            app.getSharedPreferences("device_probe", android.content.Context.MODE_PRIVATE).edit().clear().commit()
            DeviceProbe.measuredForTest(null)
        }
    }

    @Test
    fun aRunWhoseGpuFailedStartsOnceMore() = assertTrue(repeatsAfterAGpuFailure(cancel = false))

    @Test
    fun aCancelBeforeTheRepeatEndsIt() {
        assertFalse(repeatsAfterAGpuFailure(cancel = true))
        assertEquals(app.getString(R.string.run_cancelled), vm.runError)
    }

    /**
     * ⚠ The run's first hop ends before the main thread looks, so its block runs while the run is still being started: a
     * Cancel there found no job. It was red now and then on a busy machine, here and in [UpscaleResultCancelTest].
     */
    @Test
    fun aCancelBeforeTheRepeatEndsItAlsoWhenTheRunStartsAtOnce() {
        vm.startsOn = kotlinx.coroutines.Dispatchers.Unconfined
        assertFalse(repeatsAfterAGpuFailure(cancel = true))
        assertEquals(app.getString(R.string.run_cancelled), vm.runError)
    }

    @Test
    fun aCancelStopsARunThatStartsAtOnce() {
        vm.startsOn = kotlinx.coroutines.Dispatchers.Unconfined
        var inside = false
        var wentOn = false
        assertNull(vm.run("canvas") { inside = true; vm.cancelRun(); kotlinx.coroutines.yield(); wentOn = true })
        assertTrue("the control: the block ran before run returned", inside)
        until { !vm.busy }
        assertFalse("stopped at the Cancel", wentOn)
        assertEquals(app.getString(R.string.run_cancelled), vm.runError)
    }

    @Test
    fun aRunThatEndsAtOnceLeavesNoJobBehind() {
        vm.startsOn = kotlinx.coroutines.Dispatchers.Unconfined
        assertNull(vm.run("canvas") { })
        assertFalse("the control: it has ended", vm.busy)
        assertNull("no run is left", vm.runJobNow())
    }

    /** ⚠ A Cancel as early as one can come: the run ends whole, and the next one starts. */
    @Test
    fun aCancelRightAfterTheStartLeavesNothingTaken() {
        assertNull(vm.run("canvas") { awaitCancellation() })
        vm.cancelRun()
        until { !vm.busy }
        assertFalse("ended", vm.busy)
        assertNull("no run is left", vm.runJobNow())
        assertNull("the engine is free", RunLock.heldBy)
        assertEquals(app.getString(R.string.run_cancelled), vm.runError)
        var ran = false
        assertNull("the next one starts", vm.run("canvas") { ran = true })
        until { ran && !vm.busy }
        assertTrue("and runs", ran)
    }

    /** ⚠ Started from a coroutine that runs on this thread already, `launch` alone only queues the run: [HarnessViewModel.run] came back with no job. */
    @Test
    fun aRunStartedFromACoroutineHasItsJobAtOnce() {
        var job: kotlinx.coroutines.Job? = null
        var busy = false
        vm.viewModelScope.launch {
            assertNull(vm.run("canvas") { awaitCancellation() })
            busy = vm.busy
            job = vm.runJobNow()
        }
        until { busy }
        assertTrue("the control: it runs", busy)
        assertTrue("and can be waited for", job != null)
        vm.cancelRun()
        until { !vm.busy }
        assertTrue(job!!.isCancelled)
        assertEquals(app.getString(R.string.run_cancelled), vm.runError)
    }

    /** ⭐ It was the English word in every language: the bar's text is the language's own, with no "cancel" in it. */
    private fun theBarIsInTheLanguageOfThePhone() {
        cancelARun("canvas")
        val bar = vm.runError.orEmpty()
        assertEquals(app.getString(R.string.run_cancelled), bar)
        assertTrue("the control: it says something", bar.isNotBlank())
        assertFalse(bar, "cancel" in bar.lowercase())
    }

    @Test @Config(qualifiers = "ja") fun aCancelledRunSaysSoInJapanese() = theBarIsInTheLanguageOfThePhone()
    @Test @Config(qualifiers = "ko") fun aCancelledRunSaysSoInKorean() = theBarIsInTheLanguageOfThePhone()
    @Test @Config(qualifiers = "ru") fun aCancelledRunSaysSoInRussian() = theBarIsInTheLanguageOfThePhone()
    @Test @Config(qualifiers = "zh") fun aCancelledRunSaysSoInChinese() = theBarIsInTheLanguageOfThePhone()
}
