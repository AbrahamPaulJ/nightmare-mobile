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
 * ⭐ Review round four: an upscaler the DiT engine runs (Remacri 4x, UltraSharp 4x) is installed only once that engine is
 * on the phone. [UpscalerCatalog.install] renamed the file into place first: with the engine's download failed or
 * cancelled the card read Installed, had no Download to press again, and every upscale ended in the backend's "cannot
 * load the DiT engine". ⚠ [DitEngine.downloadForTest] stands in for both hosts, and the upscaler's own bytes are
 * already in its `.part`, so nothing touches the network.
 */
@RunWith(RobolectricTestRunner::class)
class UpscalerEngineFirstTest {

    private val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val root get() = BackendProcess.modelsDir(ctx)
    private val bytes = ByteArray(16) { 7 }
    private val build = UpscalerBuild("any", bytes.size.toLong(), minArch = 0, minVtcmMb = 0, url = "https://example.invalid/x", anyChip = true)

    private fun spec(id: String, fileName: String) =
        UpscalerSpec(id, id, "", remoteDir = id, builds = listOf(build), fileName = fileName)

    /** The download as a finished, checked `.part`: [UpscalerCatalog.download] returns at once on a full one. */
    private fun fetched(spec: UpscalerSpec): File =
        File(spec.ownDir(ctx).apply { mkdirs() }, spec.fileName + ".part").apply { writeBytes(bytes) }

    @After
    fun tearDown() {
        DitEngine.downloadForTest = null
        root.deleteRecursively()
        DitEngine.dir(ctx).deleteRecursively()
        UpscalerCatalog.refresh(ctx)
    }

    @Test
    fun anEngineThatDidNotArriveLeavesTheUpscalerNotInstalled() {
        val esrgan = spec("test_esrgan", "upscaler.pth")
        val part = fetched(esrgan)
        var asked = 0
        DitEngine.downloadForTest = { _, _, _ -> asked++; throw IOException("no network") }
        try {
            UpscalerCatalog.install(ctx, esrgan, build, onProgress = {})
            fail("an upscaler without its engine must not install")
        } catch (e: IOException) {
            assertTrue("the failure names the engine: ${e.message}", DitEngine.LABEL in e.message.orEmpty())
        }
        assertTrue("the engine was asked for", asked > 0)
        assertFalse("not installed: the card keeps its Download", esrgan.installed(ctx))
        assertTrue("the checked download stays for the next press", part.isFile && part.length() == bytes.size.toLong())
    }

    @Test
    fun aQnnUpscalerNeverAsksForTheEngine() {
        val qnn = spec("test_qnn", UpscalerCatalog.FILE_NAME)
        fetched(qnn)
        var asked = 0
        DitEngine.downloadForTest = { _, _, _ -> asked++; throw IOException("no network") }
        UpscalerCatalog.install(ctx, qnn, build, onProgress = {})
        assertEquals(0, asked)
        assertTrue(qnn.installed(ctx))
    }
}
