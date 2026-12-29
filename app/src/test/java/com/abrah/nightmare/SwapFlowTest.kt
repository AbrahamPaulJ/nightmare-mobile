package com.abrah.nightmare

import android.graphics.Bitmap
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.canvas.RECIPES
import com.abrah.nightmare.canvas.ResultsStore
import com.abrah.nightmare.canvas.toJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.cancel
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper

/**
 * ⭐ The Default view's Swap flow and Remove input (`HarnessViewModel.swapFlows` / `swapFlow`, the
 * user's ask 2026-10-11): one-sampler flows only, and what both flows share comes along.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SwapFlowTest {

    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val vm = HarnessViewModel(app)

    /** ⚠ The view model's background work (model and disk scans) must not run on into the next test class: a scan
     *  that ends calls `CrashReport.clear`, a process-wide state, and `CrashReportTest` failed under it. */
    @org.junit.After fun stop() { vm.viewModelScope.cancel() }

    private fun opened(id: String) { vm.openRecipe(RECIPES.first { it.id == id }) }
    private fun g() = vm.canvas.workflow.graph
    private fun sampler() = g().nodes.single { it.type in IMAGE_SAMPLER_TYPES }
    private fun prompt() = g().nodes.first { it.type == "core.prompt" }

    @Test
    fun aOneSamplerFlowOffersItsModelsFlowsWithTheOpenOneMarked() {
        opened("txt2img")
        val flows = vm.swapFlows()
        assertNotNull(flows)
        assertTrue(flows!!.any { it.recipe.id == "img2img" && it.takesPicture })
        assertTrue(flows.single { it.current }.recipe.id == "txt2img")
        assertFalse(flows.single { it.current }.takesPicture)
    }

    /**
     * ⭐ Review round four: a flow that is not a starter flow (a result's, an imported file, a saved flow opened by
     * Send to; all three go through `openWorkflow`) kept the LAST starter flow's mark. With Text to image opened
     * earlier, an Image to image result's flow showed "Text to image · current", and that row did nothing.
     */
    @Test
    fun aFlowThatIsNotAStarterFlowMarksNoneAsCurrent() {
        opened("txt2img")
        assertEquals("txt2img", vm.openedRecipeId)
        vm.openWorkflow(RECIPES.first { it.id == "img2img" }.build())
        assertNull(vm.openedRecipeId)
        val flows = vm.swapFlows()
        assertNotNull(flows)
        assertTrue("every row can be picked", flows!!.none { it.current })
        assertTrue(flows.any { it.recipe.id == "txt2img" })
        // ⚠ A starter flow still marks itself, opened after it.
        opened("img2img")
        assertEquals("img2img", vm.swapFlows()!!.single { it.current }.recipe.id)
    }

    private fun until(what: String, done: () -> Boolean) {
        val end = System.nanoTime() + 15_000_000_000L
        while (!done()) {
            assertTrue("never: $what", System.nanoTime() < end)
            ShadowLooper.idleMainLooper(50, java.util.concurrent.TimeUnit.MILLISECONDS)
            Thread.sleep(5)
        }
    }

    /** ⭐ …by each way a person opens one, Text to image on the canvas before it: a result's flow, a picked file, Send to a saved flow. */
    @Test
    fun aResultsFlowAnImportAndSendToMarkNoneAsCurrent() {
        opened("img2img")
        vm.saveWorkflowAs("harbour")
        val flow = vm.canvas.workflow
        val picture = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        val kept = ResultsStore(java.io.File(app.filesDir, "results")).keep(picture, "img_a", flow, NODE_TYPES, "1", "m", "a cat")
        val file = Uri.parse("content://picked/harbour.json")
        shadowOf(app.contentResolver).registerInputStreamSupplier(file) { flow.toJson(NODE_TYPES).byteInputStream() }
        val ways = listOf<Pair<String, () -> Unit>>(
            "a result's flow" to { vm.openResultFlow(kept.id) },
            "a picked file" to { vm.importWorkflow(file) },
            "Send to a saved flow" to {
                vm.offerSendImage(vm.ops.images.put(picture))
                until("the Send to choices") { vm.pendingSend != null }
                vm.sendToSaved("harbour")
            },
        )
        for ((way, take) in ways) {
            opened("txt2img")
            assertEquals("the control, before $way", "txt2img", vm.swapFlows()!!.single { it.current }.recipe.id)
            take()
            until("$way opens") { sampler().inputs["image"] != null }
            assertNull(way, vm.openedRecipeId)
            assertEquals(way, emptyList<String>(), vm.swapFlows()!!.filter { it.current }.map { it.recipe.id })
        }
    }

    @Test
    fun swappingCarriesThePromptSeedAndPictureAndRemoveInputGoesBackToTextToImage() {
        opened("txt2img")
        vm.editCanvas { s -> s.setParams(prompt().id, mapOf("prompt" to "a lighthouse", "negative" to "fog")) }
        vm.editCanvas { s -> s.setParams(sampler().id, mapOf("seed" to "4242", "steps" to "13")) }

        vm.swapFlow(RECIPES.first { it.id == "img2img" })
        val image = g().nodes.single { it.type == "core.image" }
        assertEquals("a lighthouse", prompt().params["prompt"])
        assertEquals("fog", prompt().params["negative"])
        assertEquals("4242", sampler().params["seed"])
        assertEquals("13", sampler().params["steps"])

        vm.editCanvas { s -> s.setParam(image.id, "uri", "/sdcard/cat.png") }
        val t2i = vm.swapFlows()!!.first { !it.takesPicture }
        vm.swapFlow(t2i.recipe)
        assertNull("Remove input leaves no picture node", g().nodes.firstOrNull { it.type == "core.image" })
        assertEquals("a lighthouse", prompt().params["prompt"])
        assertEquals("4242", sampler().params["seed"])

        vm.swapFlow(RECIPES.first { it.id == "img2img" })
        assertEquals("…and an image flow gets the picture back only if it had one", "", g().nodes.single { it.type == "core.image" }.params["uri"].orEmpty())
    }

    private fun video() = g().nodes.single { it.type in VIDEO_MODEL_TYPES }
    private val h3 = com.abrah.nightmare.npu.H3Node.name

    /** ⭐ The video pair swaps like t2i and i2i (the user, 2026-10-30), the node's model kept. */
    @Test
    fun theVideoPairSwapsKeepingTheModelItsSettingsAndThePrompt() {
        opened(com.abrah.nightmare.canvas.T2V)
        vm.setVideoModel(video().id, h3)
        vm.editCanvas { s -> s.setParams(prompt().id, mapOf("prompt" to "a cat says hello")) }
        vm.editCanvas { s -> s.setParams(video().id, mapOf("seed" to "77", "seconds" to "0.9")) }
        val flows = vm.swapFlows()!!
        assertEquals(listOf(com.abrah.nightmare.canvas.T2V, com.abrah.nightmare.canvas.I2V), flows.map { it.recipe.id })
        assertEquals(com.abrah.nightmare.canvas.T2V, flows.single { it.current }.recipe.id)

        vm.swapFlow(flows.single { it.takesPicture }.recipe)
        assertEquals(h3, video().type)
        assertNotNull(video().inputs["image"])
        assertEquals("77", video().params["seed"])
        assertEquals("0.9", video().params["seconds"])
        assertEquals("a cat says hello", prompt().params["prompt"])

        val image = g().nodes.single { it.type == "core.image" }
        vm.editCanvas { s -> s.setParam(image.id, "uri", "/sdcard/cat.png") }
        vm.swapFlow(vm.swapFlows()!!.first { !it.takesPicture }.recipe)
        assertNull("Remove input leaves no picture node", g().nodes.firstOrNull { it.type == "core.image" })
        assertEquals(h3, video().type)
        assertEquals("a cat says hello", prompt().params["prompt"])
    }

    @Test
    fun anOpeningPromptBecomesTheOtherFlowsAndTheOneWayModelsHaveNoSwap() {
        opened(com.abrah.nightmare.canvas.T2V)
        vm.setVideoModel(video().id, h3)
        assertEquals(com.abrah.nightmare.npu.VideoPrompts.H3, prompt().params["prompt"])
        vm.swapFlow(RECIPES.first { it.id == com.abrah.nightmare.canvas.I2V })
        assertEquals(com.abrah.nightmare.npu.VideoPrompts.H3_I2V, prompt().params["prompt"])

        vm.setVideoModel(video().id, com.abrah.nightmare.npu.WanA14Node.name)
        assertEquals("Wan 2.2 14B animates a picture only: one flow, so no Swap", 1, vm.swapFlows()!!.size)
    }

    /** ⭐ Use on the model the node already is: a cleared or leftover opening prompt loads, the person's own text stays. */
    @Test
    fun useOnTheSameModelFillsABlankPromptButNeverThePersonsText() {
        opened(com.abrah.nightmare.canvas.T2V)
        vm.setVideoModel(video().id, h3)
        vm.editCanvas { s -> s.setParams(prompt().id, mapOf("prompt" to "")) }
        vm.setVideoModel(video().id, h3)
        assertEquals("blank", com.abrah.nightmare.npu.VideoPrompts.H3, prompt().params["prompt"])

        vm.editCanvas { s -> s.setParams(prompt().id, mapOf("prompt" to com.abrah.nightmare.npu.VideoPrompts.WAN_T2V)) }
        vm.setVideoModel(video().id, h3)
        assertEquals("another model's opening prompt", com.abrah.nightmare.npu.VideoPrompts.H3, prompt().params["prompt"])

        vm.editCanvas { s -> s.setParams(prompt().id, mapOf("prompt" to "a cat says hello")) }
        vm.setVideoModel(video().id, h3)
        assertEquals("the person's own", "a cat says hello", prompt().params["prompt"])
    }

    /** ⚠ `forNode`, not `forType`: the 14B's text to video keeps its own opening prompt on a same-model Use. */
    @Test
    fun useOnThe14BKeepsItsTextToVideoPrompt() {
        opened(com.abrah.nightmare.canvas.T2V14)
        val a14 = com.abrah.nightmare.npu.WanA14Node.name
        val video = g().nodes.single { it.type == a14 }
        val before = g().nodes.first { it.id == video.inputs["prompt"]?.node }.params["prompt"]
        vm.setVideoModel(video.id, a14)
        assertEquals(before, g().nodes.first { it.id == video.inputs["prompt"]?.node }.params["prompt"])
    }

    /** ⭐ Fix faces and hands with their strength, and the variation seed: a swap turned them off without a word. */
    @Test
    fun aSwapKeepsFixFacesAndTheVariation() {
        opened("txt2img")
        val set = mapOf(
            com.abrah.nightmare.detail.Detailer.FIX_FACES to "true", com.abrah.nightmare.detail.Detailer.FIX_HANDS to "true",
            com.abrah.nightmare.detail.Detailer.DETAIL_DENOISE to "0.55", com.abrah.nightmare.detail.Detailer.FIX_SEED to "77",
            SdSampler.SUBSEED to "99", SdSampler.SUBSEED_STRENGTH to "0.3",
        )
        vm.editCanvas { s -> s.setParams(sampler().id, set) }
        vm.swapFlow(RECIPES.first { it.id == "img2img" })
        val declared = NODE_TYPES.getValue(sampler().type).widgets.map { it.name }.toSet()
        assertTrue("the new flow has them", com.abrah.nightmare.detail.Detailer.FIX_FACES in declared && SdSampler.SUBSEED in declared)
        for ((k, v) in set) if (k in declared) assertEquals(k, v, sampler().params[k])
        assertTrue("nothing the new sampler does not have", set.keys.none { it !in declared && it in sampler().params })
    }

    private fun drops() = vm.swapFlows()!!.map { it.drops }.distinct()

    /** ⭐ A starter flow as it opens has nothing of the person's: no question, on any of them, with or without its pictures. */
    @Test
    fun noStarterFlowAsksBeforeASwap() {
        val asks = RECIPES.filter { r -> (r.usesCheckpoint || r.id in setOf(com.abrah.nightmare.canvas.T2V, com.abrah.nightmare.canvas.I2V)) && com.abrah.nightmare.canvas.swapDrops(r.build().graph) }.map { it.id }
        assertEquals(emptyList<String>(), asks)
        opened("img2img")
        vm.editCanvas { s -> s.setParam(g().nodes.single { it.type == "core.image" }.id, "uri", "/sdcard/cat.png") }
        vm.editCanvas { s -> s.setParams(prompt().id, mapOf("prompt" to "a lighthouse")) }
        assertEquals("the prompt and the picture come along", listOf(false), drops())
    }

    /** ⭐ (Abraham, 2026-12-29) …and one with a node or a wire of the person's own does: the swap opens the new flow without it. */
    @Test
    fun aNodeOrAWireOfOnesOwnIsAsked() {
        fun with(id: String, change: (Graph) -> Graph): List<Boolean> {
            opened(id)
            vm.editCanvas { s -> s.copy(workflow = s.workflow.copy(graph = change(s.workflow.graph), positions = s.workflow.positions + ("mine" to com.abrah.nightmare.canvas.Pt(0f, 900f)))) }
            return drops()
        }
        assertEquals("a second prompt", listOf(true), with("txt2img") { it.copy(nodes = it.nodes + Node("mine", "core.prompt")) })
        assertEquals("a second output", listOf(true), with("txt2img") { g ->
            val s = g.nodes.single { it.type in IMAGE_SAMPLER_TYPES }
            g.copy(nodes = g.nodes + Node("mine", "core.output", inputs = mapOf("media" to Source(s.id))))
        })
        assertEquals("a picture nothing reads", listOf(true), with("txt2img") { it.copy(nodes = it.nodes + Node("mine", "core.image", mapOf("uri" to "/sdcard/cat.png"))) })
        assertEquals("a wire into the prompt", listOf(true), with("img2img") { g ->
            val i = g.nodes.single { it.type == "core.image" }
            g.copy(nodes = g.nodes.map { if (it.type == "core.prompt") it.copy(inputs = mapOf("text" to Source(i.id))) else it })
        })
    }
}
