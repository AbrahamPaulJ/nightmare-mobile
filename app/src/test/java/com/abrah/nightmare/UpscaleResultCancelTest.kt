package com.abrah.nightmare

import android.graphics.Bitmap
import android.os.Looper
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowToast

/** ⭐ Cancel on Results' "Upscaling with…" notice: nothing new in Results, no word of a failure, and a Run can start. ⚠ No `@Test(timeout)`: it leaves the main thread, which [until] turns. */
@RunWith(RobolectricTestRunner::class)
class UpscaleResultCancelTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val vm = HarnessViewModel(app)

    @Before fun fresh() { BackendIdle.resetForTest(); RunWakeLock.resetForTest() }
    @After fun stop() { vm.viewModelScope.cancel(); RunLock.release(BackendIdle.CANVAS); Backend.abortInFlight(); BackendIdle.resetForTest(); RunWakeLock.resetForTest() }

    private fun until(done: () -> Boolean) {
        repeat(1000) { shadowOf(Looper.getMainLooper()).idleFor(5, TimeUnit.MILLISECONDS); if (done()) return; Thread.sleep(5) }
    }

    private fun picture() = vm.ops.images.put(Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888))

    private fun kept(): String {
        val image = picture()
        vm.keepResult(image)
        until { vm.kept.any { it.imageId == image } }
        return vm.kept.first { it.imageId == image }.id
    }

    private val done get() = GraphRun(listOf(NodeRun("upscale", MediaOutputNode.name, Outcome.RAN, 900, "")), mapOf("upscale" to Value.Image(picture(), 32, 32)), 900)

    private fun said(): String = vm.failure?.text ?: if (ShadowToast.getLatestToast() == null) "" else ShadowToast.getTextOfLatestToast()

    private fun start(id: String) {
        ShadowToast.reset(); vm.dismissFailure()
        vm.upscaleResult(id, UpscalerCatalog.ALL.first().id)
        until { vm.upscalingResult != null }
        assertNotNull("the control: the notice is up, not: ${said()}", vm.upscalingResult)
    }

    private fun cancelledCleanly(before: Int) {
        until { !vm.busy }
        assertFalse("ended", vm.busy)
        assertNull("the notice is gone", vm.upscalingResult)
        // Time enough for a picture kept by mistake to arrive.
        var turns = 0
        until { vm.kept.size != before || ++turns > 40 }
        assertEquals("nothing new in Results", before, vm.kept.size)
        assertEquals("only the toast of the start", app.getString(R.string.upscale_with, UpscalerCatalog.ALL.first().label), said())
        assertNull("nothing red on the canvas", vm.runError)
        var ran = false
        assertNull("a Run starts", vm.run("canvas") { ran = true })
        until { ran && !vm.busy }
        assertTrue("and runs", ran)
    }

    @Test
    fun whileTheUpscalerOpens() {
        val id = kept(); val before = vm.kept.size
        var opening = false
        vm.enlargeOpens = { opening = true; awaitCancellation() }
        start(id); until { opening }
        vm.cancelRun()
        cancelledCleanly(before)
    }

    @Test
    fun whileItWorksOnATile() {
        val backend = HungBackend()
        try {
            val id = kept(); val before = vm.kept.size
            vm.enlargeOpens = { true }
            vm.enlargeRuns = { _, _ ->
                val code = withContext(Dispatchers.IO) { backend.upscaleBeingAwaited().get(30, TimeUnit.SECONDS).code }
                GraphRun(emptyList(), emptyMap(), 1, error = "http $code")
            }
            start(id); until { Backend.sendingBytes() }
            // Reading the reply, not only sent ([HungBackend.upscaleBeingAwaited]).
            Thread.sleep(300)
            val t0 = System.nanoTime()
            vm.cancelRun()
            cancelledCleanly(before)
            assertTrue("within seconds", (System.nanoTime() - t0) / 1_000_000 < 5_000)
        } finally { backend.close() }
    }

    @Test
    fun asItsPictureArrives() {
        val id = kept(); val before = vm.kept.size
        vm.enlargeOpens = { true }
        vm.enlargeRuns = { _, _ -> done.also { vm.cancelRun() } }
        ShadowToast.reset()
        vm.upscaleResult(id, UpscalerCatalog.ALL.first().id)
        cancelledCleanly(before)
    }

    @Test
    fun andWithoutACancelThePictureIsKept() {
        val id = kept(); val before = vm.kept.size
        vm.enlargeOpens = { true }
        vm.enlargeRuns = { _, _ -> done }
        vm.upscaleResult(id, UpscalerCatalog.ALL.first().id)
        until { vm.kept.size > before }
        assertEquals(before + 1, vm.kept.size)
    }

    /** ⚠ A full phone: "Kept as a new result" was said while the write was still to fail, and a selection counted it as done. */
    @Test
    fun aPictureThatCouldNotBeWrittenIsNotCalledKept() {
        val id = kept(); val before = vm.kept.size
        val dir = java.io.File(app.filesDir, "results"); val away = java.io.File(app.filesDir, "results-away")
        vm.enlargeOpens = { true }
        vm.enlargeRuns = { _, _ ->
            // A FILE where the folder was, once the picture is read: nothing can be written into it, on any OS.
            if (dir.isDirectory) { assertTrue("the control: moved", dir.renameTo(away)); dir.writeText("full") }
            done
        }
        try {
            for (several in listOf(false, true)) {
                ShadowToast.reset(); vm.dismissFailure()
                val one = vm.kept.firstOrNull { it.id == id } ?: com.abrah.nightmare.canvas.Result(id = id, savedAt = 0L, seed = null, model = null, prompt = null, width = 8, height = 8)
                if (several) vm.upscaleSelectedResults(listOf(one), UpscalerCatalog.ALL.first().id, 2) else vm.upscaleResult(id, UpscalerCatalog.ALL.first().id)
                until { vm.busy }
                until { !vm.busy }
                assertFalse("$several", ShadowToast.showedToast(app.getString(R.string.upscale_kept)))
                if (several) said().lines().let { assertEquals(app.getString(R.string.upscale_batch_done_some, 0, 1, 1, 0), it[0]); assertTrue("and why: $it", it[1].startsWith(app.getString(R.string.save_failed, "").trim())) }
                else assertTrue(said(), said().startsWith(app.getString(R.string.save_failed, "").trim()))
                dir.delete(); assertTrue(away.renameTo(dir))
            }
        } finally { if (away.isDirectory) { dir.delete(); away.renameTo(dir) } }
        assertTrue(vm.kept.size <= before)
    }

    /** ⭐ An engine that hangs in an upscale is stopped as after a Run, or the next Run waits behind it; one that only failed is kept. */
    @Test
    fun aSilentEngineIsStoppedAndAFailedOneIsNot() {
        val id = kept(); val before = vm.kept.size
        var stopped = 0
        vm.stopsEngine = { stopped++ }
        vm.enlargeOpens = { true }
        for ((error, stops) in listOf("the file is broken" to 0, "node \"upscale\": upscale failed http -1. $ENGINE_SILENT [SocketTimeoutException: Read timed out]" to 1)) {
            vm.enlargeRuns = { _, _ -> GraphRun(emptyList(), emptyMap(), 1, error = error) }
            ShadowToast.reset(); vm.dismissFailure()
            vm.upscaleResult(id, UpscalerCatalog.ALL.first().id)
            until { !vm.busy && error in said() }
            assertTrue("it is said: ${said()}", error in said())
            assertEquals(error, stops, stopped)
        }
        assertEquals("nothing new in Results", before, vm.kept.size)
    }

    /** ⚠ An upscale answers once, at its end: a slow processor's is no hang after 5 minutes. */
    @Test
    fun aSlowUpscaleIsNotCalledAHang() {
        assertTrue(Ops.UPSCALE_TIMEOUT_MS >= 30 * 60_000)
        val src = java.io.File("src/main/java/com/abrah/nightmare/Backend.kt").readText().substringAfter("suspend fun upscale(")
        assertTrue("and it is what the request waits", "readTimeoutMs: Int = UPSCALE_TIMEOUT_MS," in src.substringBefore("): Result<Upscaled>") && "readTimeoutMs = readTimeoutMs," in src)
    }

    /** ⚠ A read that timed out is a hang only while the engine lives. UltraFix waits 30 minutes for that, so its own stop is read from the source. */
    @Test
    fun aTimeoutIsSilenceOnlyWhileTheEngineLives() {
        val field = BackendProcess::class.java.getDeclaredField("process").apply { isAccessible = true }
        val was = field.get(BackendProcess)
        try {
            field.set(BackendProcess, null)
            assertFalse("no engine", engineSilent(-1, "SocketTimeoutException: Read timed out"))
            field.set(BackendProcess, Living)
            assertTrue(engineSilent(-1, "SocketTimeoutException: Read timed out"))
            assertFalse("it hung up", engineSilent(-1, "EOFException"))
            assertFalse("it answered", engineSilent(500, "SocketTimeoutException"))
        } finally { field.set(BackendProcess, was) }
        val fix = java.io.File("src/main/java/com/abrah/nightmare/HarnessViewModel.kt").readText().substringAfter("fun ultrafixResult(").substringBefore("is Ops.Result.Ok")
        assertTrue("engineSilent(out.code, out.body)" in fix && "stopIfSilent(why)" in fix)
    }

    private object Living : Process() {
        override fun getOutputStream(): java.io.OutputStream = java.io.ByteArrayOutputStream()
        override fun getInputStream(): java.io.InputStream = java.io.ByteArrayInputStream(ByteArray(0))
        override fun getErrorStream(): java.io.InputStream = java.io.ByteArrayInputStream(ByteArray(0))
        override fun waitFor(): Int = 0
        override fun exitValue(): Int = throw IllegalThreadStateException()
        override fun isAlive() = true
        override fun destroy() {}
    }

    /** ⚠ A server that holds a model works a `.pth` to its end behind the hang-up, and the next Run waited for it. */
    @Test
    fun aSlowUpscalerIsStoppedWithItsServer() {
        assertTrue("upscales only", stopsAfterUpscaleCancel(upscaling = true, slow = false, upscalesOnly = true))
        assertTrue("a model and a slow upscaler", stopsAfterUpscaleCancel(upscaling = true, slow = true, upscalesOnly = false))
        assertFalse("a model and a fast one keep the model", stopsAfterUpscaleCancel(upscaling = true, slow = false, upscalesOnly = false))
        assertFalse("no upscale was cut", stopsAfterUpscaleCancel(upscaling = false, slow = false, upscalesOnly = true))
    }
}
