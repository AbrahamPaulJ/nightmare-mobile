package com.abrah.nightmare

import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.io.IOException
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * ⭐ Review round four: a phone that already holds an upscaler the DiT engine runs, and no engine. Nothing offered the
 * engine there (the popup asks for it with a DiT model only, the start-up update looked at DiT models only), so the
 * upscale ended in the backend's "cannot load the DiT engine: dlopen failed". The run now fetches a missing engine
 * ([UpscalerCatalog.ensureEngine]) and the start-up update counts such an upscaler ([UpscalerCatalog.wantsEngine]).
 * ⚠ [DitEngine.downloadForTest] stands in for both hosts: nothing touches the network.
 */
@RunWith(RobolectricTestRunner::class)
class UpscalerEngineAtRunTest {

    private val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val root get() = BackendProcess.modelsDir(ctx)
    private val build = UpscalerBuild("any", 16, minArch = 0, minVtcmMb = 0, anyChip = true)
    private val esrgan = UpscalerSpec("test_esrgan", "Test ESRGAN", "", remoteDir = "x", builds = listOf(build), fileName = "upscaler.pth")
    private val qnn = UpscalerSpec("test_qnn", "Test QNN", "", remoteDir = "x", builds = listOf(build))
    private var asked = 0

    private fun noNetwork() {
        DitEngine.downloadForTest = { _, _, _ -> asked++; throw IOException("no network") }
    }

    @After
    fun tearDown() {
        DitEngine.downloadForTest = null
        root.deleteRecursively()
        DitEngine.dir(ctx).deleteRecursively()
        UpscalerCatalog.refresh(ctx)
    }

    @Test
    fun aMissingEngineIsFetchedForTheUpscaleAndAFailureNamesBoth() {
        noNetwork()
        try {
            UpscalerCatalog.ensureEngine(ctx, esrgan)
            fail("no engine and no network: the upscale cannot run")
        } catch (e: IOException) {
            val said = e.message.orEmpty()
            assertTrue("names the upscaler: $said", "Test ESRGAN" in said)
            assertTrue("names the engine: $said", DitEngine.LABEL in said)
        }
        assertTrue("both hosts were asked", asked >= 1)
    }

    @Test
    fun anEngineFromBeforeAnUpdateIsLeftToTheBackend() {
        noNetwork()
        DitEngine.file(ctx).apply { parentFile?.mkdirs(); writeBytes(ByteArray(8) { 1 }) }
        assertFalse("not this build's engine", DitEngine.isInstalled(ctx))
        UpscalerCatalog.ensureEngine(ctx, esrgan)
        assertEquals("a run never waits for the network over an engine that may still work", 0, asked)
    }

    @Test
    fun aQnnUpscalerAndNoUpscalerAskForNothing() {
        noNetwork()
        UpscalerCatalog.ensureEngine(ctx, qnn)
        UpscalerCatalog.ensureEngine(ctx, null)
        assertEquals(0, asked)
    }

    @Test
    fun theStartUpUpdateCountsAnUpscalerTheEngineRuns() {
        UpscalerCatalog.refresh(ctx)
        assertFalse("nothing installed", UpscalerCatalog.wantsEngine(ctx))
        File(root, "my-qnn").apply { mkdirs() }.resolve("upscaler.bin").writeBytes(ByteArray(8) { 2 })
        UpscalerCatalog.refresh(ctx)
        assertFalse("a QNN upscaler runs without it", UpscalerCatalog.wantsEngine(ctx))
        File(root, "my-esrgan").apply { mkdirs() }.resolve("upscaler.pth").writeBytes(ByteArray(8) { 3 })
        UpscalerCatalog.refresh(ctx)
        assertTrue("an imported ESRGAN needs it", UpscalerCatalog.wantsEngine(ctx))
    }
}
