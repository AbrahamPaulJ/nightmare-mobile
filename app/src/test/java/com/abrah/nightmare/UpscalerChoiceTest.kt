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
        assertEquals(listOf("upscaler_realistic", "upscaler_remacri", "upscaler_ultrasharp", "upscaler_winky", "upscaler_kandinsky"), realistic)
        assertEquals(listOf("upscaler_anime", "upscaler_ultrasharp", "upscaler_kandinsky"), anime)
        // ⭐ An import fits both: nothing says what it was trained on.
        install("my_esrgan", "upscaler.pth")
        assertTrue("my_esrgan" in UpscalerChoice.options(UpscaleSlot.REALISTIC).map { it.id })
        assertTrue("my_esrgan" in UpscalerChoice.options(UpscaleSlot.ANIME).map { it.id })
    }

    /** Our own QNN build: one file for each tier, pinned, the newest a chip can load, and nothing for a chip without the NPU. */
    @Test
    fun winkyHasAPinnedBuildForEachTier() {
        val spec = UpscalerCatalog.byId("upscaler_winky")!!
        assertEquals(listOf("8gen2", "8gen1", "min"), spec.builds.map { it.tier })
        assertEquals(3, spec.builds.map { it.sha256 }.toSet().size)
        for (b in spec.builds) assertTrue(b.sha256!!.length == 64 && b.url == UpscalerCatalog.HOSTED + "winkyupscaler2_detailed_${b.tier}.bin")
        fun tier(arch: Int, vtcm: Int) = spec.buildFor(DeviceProbe.Caps(arch, vtcm, measured = true, soc = "SM8750"))?.tier
        assertEquals(listOf("8gen2", "8gen2", "8gen1", "min", "min"), listOf(tier(79, 8), tier(73, 8), tier(69, 8), tier(69, 2), tier(68, 2)))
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

    /**
     * ⭐ Info names the MODEL an upscale ran (the 1.6.404 walkthrough: "Upscaler: Realistic"): the keep stamps the
     * resolved id on every auto-upscaling output, and Info reads it by Settings' name. A flow kept before the stamp
     * shows its button, not today's choice.
     */
    @Test
    fun infoNamesTheModelTheUpscaleRan() {
        install("upscaler_remacri", "upscaler.pth")
        Prefs.setUpscalerForTest(UpscaleSlot.REALISTIC, "upscaler_remacri")
        // Results' single and batch upscale build this graph and keep it through the same stamp.
        val g = MediaOutputNode.upscaleGraph("/x.png", "upscaler_realistic", 2)
        val stamped = MediaOutputNode.stampUpscalerModel(g) { UpscalerChoice.resolve(ctx, it)?.id }
        val node = stamped.byId["upscale"]!!
        assertEquals("upscaler_remacri", node.params[MediaOutputNode.UPSCALER_MODEL])
        assertEquals("2x", node.params[MediaOutputNode.SCALE])
        assertEquals("Remacri 4x", UpscalerChoice.infoName(ctx, "upscaler_realistic", node.params[MediaOutputNode.UPSCALER_MODEL]))
        // The built-in behind its button is named as Settings names it, not as the button.
        assertEquals("4x UltraSharp V2 Lite", UpscalerChoice.infoName(ctx, "upscaler_realistic", "upscaler_realistic"))
        // An Output node's auto upscale on a canvas flow is stamped the same way; a node not upscaling is left alone.
        val flow = Graph(listOf(
            Node("out", MediaOutputNode.name, params = mapOf(MediaOutputNode.UPSCALE to "true", MediaOutputNode.UPSCALER to "upscaler_realistic")),
            Node("out2", MediaOutputNode.name),
        ))
        val s2 = MediaOutputNode.stampUpscalerModel(flow) { UpscalerChoice.resolve(ctx, it)?.id }
        assertEquals("upscaler_remacri", s2.byId["out"]!!.params[MediaOutputNode.UPSCALER_MODEL])
        assertNull(s2.byId["out2"]!!.params[MediaOutputNode.UPSCALER_MODEL])
        // ⚠ A reopened flow's old stamp is replaced by the run it is kept with.
        Prefs.setUpscalerForTest(UpscaleSlot.REALISTIC, null)
        val again = MediaOutputNode.stampUpscalerModel(s2) { UpscalerChoice.resolve(ctx, it)?.id }
        assertEquals("upscaler_realistic", again.byId["out"]!!.params[MediaOutputNode.UPSCALER_MODEL])
        // An old result with no stamp keeps showing the button it asked for.
        assertEquals(ctx.getString(R.string.upscaler_realistic_label), UpscalerChoice.infoName(ctx, "upscaler_realistic", null))
    }
}
