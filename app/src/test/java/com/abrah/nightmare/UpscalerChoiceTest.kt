package com.abrah.nightmare

import androidx.test.core.app.ApplicationProvider
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * ⭐⭐ GitHub #189: the model behind each upscale button ([UpscalerChoice]). The default is the built-in, each
 * button lists only what fits it, and a chosen model that is missing falls back to the built-in instead of failing.
 */
@RunWith(RobolectricTestRunner::class)
class UpscalerChoiceTest {

    private val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()

    @After
    fun tearDown() {
        for (s in UpscaleSlot.entries) Prefs.setUpscalerForTest(s, null)
        BackendProcess.modelsDir(ctx).deleteRecursively()
        UpscalerCatalog.refresh(ctx)
    }

    private fun install(id: String, file: String) {
        File(BackendProcess.modelsDir(ctx), id).apply { mkdirs() }.resolve(file).writeBytes(ByteArray(16) { 1 })
        UpscalerCatalog.refresh(ctx)
    }

    @Test
    fun theDefaultIsTheBuiltInAndNothingChanges() {
        assertEquals("upscaler_realistic", UpscalerChoice.chosen(UpscaleSlot.REALISTIC))
        assertEquals("upscaler_anime", UpscalerChoice.chosen(UpscaleSlot.ANIME))
        assertEquals("upscaler_realistic", UpscalerChoice.wanted(UpscaleSlot.REALISTIC).id)
        // ⚠ The button ids ARE the built-ins' ids: every flow saved before #189 still names them.
        assertEquals(listOf("upscaler_anime", "upscaler_realistic"), UpscalerChoice.nodeOptions)
        assertEquals("upscaler_realistic", UpscalerChoice.resolve(ctx, "upscaler_realistic")?.id)
    }

    @Test
    fun eachButtonListsWhatFitsIt() {
        val realistic = UpscalerChoice.options(UpscaleSlot.REALISTIC).map { it.id }
        val anime = UpscalerChoice.options(UpscaleSlot.ANIME).map { it.id }
        assertEquals(listOf("upscaler_realistic", "upscaler_remacri", "upscaler_ultrasharp"), realistic)
        assertEquals(listOf("upscaler_anime", "upscaler_ultrasharp"), anime)
        // ⭐ An import fits both: nothing says what it was trained on.
        install("my_esrgan", "upscaler.pth")
        assertTrue("my_esrgan" in UpscalerChoice.options(UpscaleSlot.REALISTIC).map { it.id })
        assertTrue("my_esrgan" in UpscalerChoice.options(UpscaleSlot.ANIME).map { it.id })
    }

    @Test
    fun theHostedEsrgansRunOnAnyChipAndArePinned() {
        for (id in listOf("upscaler_remacri", "upscaler_ultrasharp")) {
            val spec = UpscalerCatalog.byId(id)!!
            assertTrue(spec.ggml)
            val b = spec.builds.single()
            assertTrue(b.anyChip && b.sha256!!.length == 64 && b.url!!.startsWith(UpscalerCatalog.HOSTED))
        }
    }

    @Test
    fun aMissingChosenModelFallsBackToTheBuiltIn() {
        Prefs.setUpscalerForTest(UpscaleSlot.REALISTIC, "upscaler_remacri")
        // Not downloaded yet: the button runs UltraSharp V2 Lite, and Remacri is what a download offers.
        assertEquals("upscaler_realistic", UpscalerChoice.resolve(ctx, "upscaler_realistic")?.id)
        assertEquals("upscaler_remacri", UpscalerChoice.missing(ctx, "upscaler_realistic")?.id)
        install("upscaler_remacri", "upscaler.pth")
        assertEquals("upscaler_remacri", UpscalerChoice.resolve(ctx, "upscaler_realistic")?.id)
        assertNull(UpscalerChoice.missing(ctx, "upscaler_realistic"))
        // An import that was chosen, then deleted: the built-in again, never a failure.
        Prefs.setUpscalerForTest(UpscaleSlot.ANIME, "gone_import")
        assertEquals("upscaler_anime", UpscalerChoice.wanted(UpscaleSlot.ANIME).id)
        assertEquals("upscaler_anime", UpscalerChoice.resolve(ctx, "upscaler_anime")?.id)
        // ⚠ A model that does not fit the button is not run behind it, even if stored.
        Prefs.setUpscalerForTest(UpscaleSlot.ANIME, "upscaler_remacri")
        assertEquals("upscaler_anime", UpscalerChoice.resolve(ctx, "upscaler_anime")?.id)
        // Other ids run as themselves.
        assertEquals("upscaler_remacri", UpscalerChoice.resolve(ctx, "upscaler_remacri")?.id)
    }

    @Test
    fun hiresAndEnlargeKeepTheFirstInstalledRule() {
        assertNull("nothing installed", UpscalerChoice.auto())
        install("my_esrgan", "upscaler.pth")
        assertEquals("only an import: it runs", "my_esrgan", UpscalerChoice.auto())
        install("upscaler_realistic", "upscaler.bin")
        assertEquals("upscaler_realistic", UpscalerChoice.auto())
        install("upscaler_anime", "upscaler.bin")
        assertEquals("catalogue order, as before #189", "upscaler_anime", UpscalerChoice.auto())
        assertFalse(UpscalerChoice.nodeDefault().isBlank())
    }
}
