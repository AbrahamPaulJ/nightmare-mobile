package com.abrah.nightmare

import androidx.test.core.app.ApplicationProvider
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * ⭐ Review round four: the Output's upscaler default follows what is installed, as the Upscale node's does. It was read
 * once, when the app started. Someone with no upscaler who then downloaded only Realistic 4x and switched Upscale on
 * was shown Anime 4x on the Output's sheet and asked to download it, until the app was restarted.
 */
@RunWith(RobolectricTestRunner::class)
class OutputUpscalerDefaultTest {

    private val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()

    @After
    fun tearDown() {
        BackendProcess.modelsDir(ctx).deleteRecursively()
        UpscalerCatalog.refresh(ctx)
    }

    private fun defaultOf(type: NodeType) = type.widgets.first { it.name == MediaOutputNode.UPSCALER }.default

    @Test
    fun anUpscalerDownloadedWhileTheAppIsOpenBecomesTheOutputsDefault() {
        UpscalerCatalog.refresh(ctx)
        // Nothing installed when the node types load: the first button, so a Run can name the download.
        assertEquals("upscaler_anime", defaultOf(MediaOutputNode))

        // Realistic 4x alone is downloaded, with the app still open.
        File(BackendProcess.modelsDir(ctx), "upscaler_realistic").apply { mkdirs() }.resolve("upscaler.bin").writeBytes(ByteArray(16) { 1 })
        UpscalerCatalog.refresh(ctx)
        assertEquals("the Upscale node follows", "upscaler_realistic", defaultOf(UpscaleNode))
        assertEquals("and so does the Output", "upscaler_realistic", defaultOf(MediaOutputNode))

        // What a Run reads for an Output that names no upscaler, which is every Output a flow starts with.
        val out = Node("out", MediaOutputNode.name, mapOf(MediaOutputNode.UPSCALE to "true"))
        assertEquals("upscaler_realistic", MediaOutputNode.effectiveParams(out)[MediaOutputNode.UPSCALER])
    }
}
