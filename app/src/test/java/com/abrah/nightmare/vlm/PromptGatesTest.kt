package com.abrah.nightmare.vlm

import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.DescribeMode
import com.abrah.nightmare.HarnessViewModel
import com.abrah.nightmare.ModelCatalog
import com.abrah.nightmare.sparseFile
import java.io.File
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * ⭐ TG-009: the gates of Enhance and Describe on the phone's real folders ([VisionDescriber.canEnhance],
 * [VisionDescriber.canDescribe], [VisionDescriber.missingFor]) and the popup the view model opens from them. An image
 * model's encoder with no engine asks for the engine alone (5.5 MB), not the shipped 2.8 GB; nothing installed asks for
 * the shipped model.
 */
@RunWith(RobolectricTestRunner::class)
class PromptGatesTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val vd = VisionDescriber
    private fun root() = ModelCatalog.root(app)

    @Before
    @After
    fun clean() {
        root().deleteRecursively()
        VlmEngine.dir(app).deleteRecursively()
        // ⚠ Objects outlive a test under Robolectric: no harness pin from another class.
        vd.sourcePin = null
        vd.devicesOverride = null
        vd.forgetDevices(app)
    }

    /** Krea 2's Qwen3-VL 4B, at its exact size. */
    private fun encoder() = sparseFile(File(root(), "krea2_turbo/llm.gguf"), PromptSources.VL4B.bytes)

    /** Fibo 2.0 Dev's projector for that 4B. */
    private fun projector() = sparseFile(File(root(), "fibo2_dev/llm_vision.gguf"), PromptSources.VL4B_VISION.bytes)

    /** The engine as its install leaves it: every file at its size, and the stamp. */
    private fun engine() {
        val dir = VlmEngine.dir(app).apply { mkdirs() }
        for ((name, bytes) in VlmEngine.FILES) sparseFile(File(dir, name), bytes)
        File(dir, ".vlm-engine").writeText(VlmEngine.URL)
        assertTrue("the engine reads as installed", VlmEngine.isInstalled(app))
    }

    @Test
    fun nothingInstalledAsksForTheShippedModel() {
        assertFalse(vd.canEnhance(app))
        assertFalse(vd.canDescribe(app))
        assertSame(vd, vd.missingFor(app, picture = false))
        assertSame(vd, vd.missingFor(app, picture = true))
        // ⚠ The engine alone is not enough: there is no model to run.
        engine()
        assertFalse(vd.canEnhance(app))
        assertSame(vd, vd.missingFor(app, picture = false))
    }

    @Test
    fun anEncoderWithoutTheEngineAsksForTheEngineAlone() {
        encoder()
        assertFalse(vd.canEnhance(app))
        assertSame(VlmEngineModel, vd.missingFor(app, picture = false))
        assertTrue("a few MB, not the shipped model", VlmEngineModel.bytes < 10_000_000L)
        // No projector: Describe still asks for the shipped model.
        assertSame(vd, vd.missingFor(app, picture = true))
        projector()
        assertSame(VlmEngineModel, vd.missingFor(app, picture = true))
    }

    @Test
    fun withTheEngineTheEncoderEnhancesAndDescribesOnlyWithItsProjector() {
        encoder()
        engine()
        assertTrue(vd.canEnhance(app))
        assertFalse(vd.canDescribe(app))
        projector()
        assertTrue(vd.canDescribe(app))
        val s = vd.source(app, picture = true)!!
        assertEquals(PromptSources.Kind.VL4B, s.kind)
        assertEquals(ModelCatalog.byId("krea2_turbo")!!.label, s.from)
        assertEquals(File(root(), "fibo2_dev/llm_vision.gguf"), s.mmproj)
    }

    /** ⭐ The 8 Gen 2 with only FLUX.2 Klein 9B here: the popup offers its encoder beside the download, and a pick goes on. */
    @Test
    fun onOneSessionThePopupOffersTheBigEncoder() {
        vd.devicesOverride = "HTP0"
        sparseFile(File(root(), "flux2_klein_9b/llm.gguf"), PromptSources.QWEN3_8B.bytes)
        engine()
        val klein = ModelCatalog.byId("flux2_klein_9b")!!.label
        val vm = HarnessViewModel(app)
        try {
            assertFalse("never by itself", vd.canEnhance(app))
            vm.enhancePrompt("none", "prompt", 1) {}
            val m = vm.missingModel as HarnessViewModel.MissingModel.Describe
            assertSame(vd, m.model)
            assertEquals(listOf(app.getString(com.abrah.nightmare.R.string.prompt_model_option, "Qwen3 8B", klein)), m.instead.map { it.label })
            // Describe is offered nothing but the download.
            vm.describePicture("none", DescribeMode.VLM_PROSE) {}
            assertEquals(HarnessViewModel.MissingModel.Describe(vd), vm.missingModel)

            // ⭐ Picked with no engine here: what was asked goes on, to the engine's own few MB.
            VlmEngine.dir(app).deleteRecursively()
            vm.enhancePrompt("none", "prompt", 1) {}
            vm.usePromptModel((vm.missingModel as HarnessViewModel.MissingModel.Describe).instead.single())
            assertEquals(PromptSources.Kind.QWEN3_8B, vd.source(app, picture = false)?.kind)
            assertEquals(HarnessViewModel.MissingModel.Describe(VlmEngineModel, forEnhance = true), vm.missingModel)

            // ⭐ It did not load: remembered ([VisionDescriber]'s pref), said in a sentence, not offered again.
            app.getSharedPreferences("vlm", 0).edit().putString("devices:llm.gguf:${PromptSources.QWEN3_8B.bytes}", "none").commit()
            vm.promptModelFailed(PromptSources.Kind.QWEN3_8B) {}
            val f = vm.missingModel as HarnessViewModel.MissingModel.Describe
            assertEquals(app.getString(com.abrah.nightmare.R.string.prompt_model_did_not_load, "Qwen3 8B"), f.failed)
            assertSame("the usual download", vd, f.model)
            assertTrue(f.instead.isEmpty())
            assertEquals(null, vd.source(app, picture = false))
        } finally {
            vm.viewModelScope.cancel()
            EnhanceSettings.setModel(app, PromptSources.Kind.SHIPPED)
        }
    }

    /** ⭐ The button's whole way: the scene and its default, the picture to the model, and the words alone where the model reads no picture. */
    @Test
    fun enhanceSendsTheScenesTextAndThePicture() {
        app.getSharedPreferences("vlm", 0).edit().clear().commit()
        encoder(); engine(); projector()
        assertTrue(vd.enhanceSees(app))
        val vm = HarnessViewModel(app)
        val photo = File(app.cacheDir, "enhance-photo.png").apply {
            outputStream().use { android.graphics.Bitmap.createBitmap(12, 8, android.graphics.Bitmap.Config.ARGB_8888).compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        }
        val asks = java.util.concurrent.LinkedBlockingQueue<Pair<VisionPrompts.Ask, Int?>>()
        vd.stub = { ask, p -> asks += ask to p?.width; "a knight in armour" }
        try {
            vm.editCanvas { com.abrah.nightmare.canvas.CanvasState(com.abrah.nightmare.canvas.RECIPES.first { it.id == "inpaint" }.build()) }
            val graph = vm.canvas.workflow.graph
            val prompt = graph.nodes.first { it.type == "core.prompt" }.id
            val kind = PromptEnhance.targetFor(graph, prompt).instructions.kind
            vm.editCanvas { it.setParams(prompt, mapOf("prompt" to "replace her with a knight")) }
            fun ask(picture: String?): Pair<VisionPrompts.Ask, Int?> {
                vm.enhancePrompt(prompt, "prompt", 5, picture) {}
                return asks.poll(20, java.util.concurrent.TimeUnit.SECONDS)!!
            }
            val inpaint = PromptSlot(kind, PromptScene.INPAINT)
            ask(photo.path).let { (a, w) -> assertEquals(12, w); assertTrue(inpaint.builtIn in a.system + a.user) }
            ask(null).let { (a, w) -> assertEquals(null, w); assertFalse(inpaint.builtIn in a.system + a.user); assertTrue(kind.builtIn in a.system + a.user) }
            PromptStore.save(app, PromptSlot(kind), null, "Mine", "Only the hat.", default = true)
            assertTrue("the person's own, with the picture", ask(photo.path).let { (a, w) -> w == 12 && "Only the hat." in a.system + a.user })
            File(root(), "fibo2_dev/llm_vision.gguf").delete()
            assertFalse(vd.enhanceSees(app))
            assertEquals("no picture for a model that reads none", null, ask(photo.path).second)
        } finally {
            vd.stub = null
            vm.viewModelScope.cancel()
            app.getSharedPreferences("vlm", 0).edit().clear().commit()
        }
    }

    /** ⚠ A clear pixel keeps a colour nobody sees, often black: it goes to the model as grey. */
    @Test
    fun aClearPictureIsNotBlackToTheModel() {
        val b = android.graphics.Bitmap.createBitmap(32, 32, android.graphics.Bitmap.Config.ARGB_8888)
        b.setPixel(1, 0, 0xFFFF0000.toInt())
        val f = File(app.cacheDir, "clear.rgb")
        assertEquals(32 to 32, vd.writeRgb(b, f))
        assertEquals(listOf(128, 128, 128, 255, 0, 0), f.readBytes().take(6).map { it.toInt() and 0xFF })
    }

    @Test
    fun theViewModelsPopupAsksForWhatIsMissing() {
        val vm = HarnessViewModel(app)
        try {
            vm.enhancePrompt("none", "prompt", 1) {}
            assertEquals(HarnessViewModel.MissingModel.Describe(vd, forEnhance = true), vm.missingModel)
            vm.describePicture("none", DescribeMode.VLM_PROSE) {}
            assertEquals(HarnessViewModel.MissingModel.Describe(vd), vm.missingModel)

            encoder()
            vm.enhancePrompt("none", "prompt", 1) {}
            assertEquals(HarnessViewModel.MissingModel.Describe(VlmEngineModel, forEnhance = true), vm.missingModel)
            // A picture needs a projector: the shipped model is asked for.
            vm.describePicture("none", DescribeMode.VLM_PROSE) {}
            assertEquals(HarnessViewModel.MissingModel.Describe(vd), vm.missingModel)

            projector()
            vm.describePicture("none", DescribeMode.VLM_PROSE) {}
            assertEquals(HarnessViewModel.MissingModel.Describe(VlmEngineModel), vm.missingModel)
        } finally {
            vm.viewModelScope.cancel()
        }
    }
}
