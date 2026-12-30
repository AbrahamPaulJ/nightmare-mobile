package com.abrah.nightmare

import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.canvas.RECIPES
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * ⭐ Audit V1-1: the edits of a built-in flow survive a change of the sampler's model. The draft key kept the model
 * the flow was opened on, so leaving the flow refused the canvas as "not this flow" and it reopened as the starter.
 */
@RunWith(RobolectricTestRunner::class)
class DraftFollowsModelTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val vm = HarnessViewModel(app)
    private val first = SelectedModel.id

    @org.junit.After fun stop() {
        vm.viewModelScope.cancel()
        SelectedModel.set(app, first)
    }

    private fun opened(id: String) { vm.openRecipe(RECIPES.first { it.id == id }) }
    private fun g() = vm.canvas.workflow.graph
    private fun sampler() = g().nodes.single { it.type in IMAGE_SAMPLER_TYPES }
    private fun prompt() = g().nodes.first { it.type == "core.prompt" }

    @Test
    fun aBuiltInFlowKeepsItsEditsAfterTheSamplersModelIsChanged() {
        opened("txt2img")
        val other = ModelCatalog.builtIn.first {
            it.family == SelectedModel.spec.family && it.id != SelectedModel.id && it !in ModelCatalog.video
        }
        assertNotEquals(other.id, sampler().params["model"])
        vm.applyNodeModel(sampler().id, other, sampler().type, takeRecipe = false)
        vm.editCanvas { s -> s.setParams(prompt().id, mapOf("prompt" to "a lighthouse at dusk")) }

        opened("img2img")
        opened("txt2img")
        assertEquals("the prompt typed before leaving", "a lighthouse at dusk", prompt().params["prompt"])
        assertEquals("and the model chosen on the sampler", other.id, sampler().params["model"])
    }

    /** ⭐ Image edit opens on FLUX.2 whatever model is in use: its edits were kept under the one in use and looked for under FLUX.2. */
    @Test
    fun aFlowThatBringsItsOwnModelKeepsItsEdits() {
        SelectedModel.set(app, ModelCatalog.builtIn.first { it.family == Family.SD15 }.id)
        opened("flux_edit")
        assertNotEquals("the control: another model than the one in use", Family.SD15, SelectedModel.spec.family)
        vm.editCanvas { s -> s.setParams(prompt().id, mapOf("prompt" to "make it snow")) }
        opened("txt2img")
        opened("flux_edit")
        assertEquals("make it snow", prompt().params["prompt"])
        assertEquals(emptyList<String>(), saved())
    }

    /** ⭐ An Advanced flow used on an SDXL Swap model comes back as it was left: it made one more saved flow per visit. */
    @Test
    fun anAdvancedFlowOnAnSdxlSwapModelIsStillThatFlow() {
        opened("swap_t2i")
        val sdxl = ModelCatalog.builtIn.first { it.family == Family.SDXL_SWAP }
        // ⚠ The type goes with the family, as the model list sends it: an SDXL model on the SD 1.5 node is no flow of this app.
        vm.applyNodeModel(sampler().id, sdxl, SdSampler.typeFor(sdxl.family, inpaint = false), takeRecipe = false)
        vm.editCanvas { s -> s.setParams(prompt().id, mapOf("prompt" to "a tin robot")) }
        for (visit in 1..2) {
            opened("img2img")
            opened("swap_t2i")
            assertEquals("visit $visit", "a tin robot", prompt().params["prompt"])
            assertEquals(sdxl.id, sampler().params["model"])
        }
        assertEquals("nothing saved beside it", emptyList<String>(), saved())
    }

    private fun saved() = com.abrah.nightmare.canvas.WorkflowStore(java.io.File(app.filesDir, "workflows")).saved().map { it.name }

    /** ⭐ Walk 494, flows 2: a new name for the generator was enough to lose the prompt and every other edit, without a word. */
    @Test
    fun aRenamedGeneratorKeepsTheEditsAndALostWireMakesAFlowOfItsOwn() {
        opened("txt2img")
        vm.editCanvas { s -> s.setParams(prompt().id, mapOf("prompt" to "a lighthouse at dusk")) }
        vm.editCanvas { s -> s.renameNode(sampler().id, "Portrait") }
        assertEquals("the control: it is renamed", "Portrait", sampler().id)
        opened("img2img")
        opened("txt2img")
        assertEquals("a lighthouse at dusk", prompt().params["prompt"])
        assertEquals("Portrait", sampler().id)
        assertEquals("nothing was saved for it", emptyList<String>(), saved())

        opened("img2img")
        vm.editCanvas { s -> s.setParams(prompt().id, mapOf("prompt" to "a harbour in fog")) }
        vm.editCanvas { s -> s.copy(workflow = s.workflow.copy(graph = s.workflow.graph.disconnected(sampler().id, "image"))) }
        org.robolectric.shadows.ShadowToast.reset()
        opened("txt2img")
        assertEquals(listOf("img2img_01"), saved())
        assertEquals(app.getString(R.string.flow_kept_as, "img2img_01"), org.robolectric.shadows.ShadowToast.getTextOfLatestToast())
        vm.openSaved("img2img_01")
        assertEquals("a harbour in fog", prompt().params["prompt"])
        opened("txt2img")
        assertEquals("a saved flow makes no second one", listOf("img2img_01"), saved())
    }

    /** ⭐ …and the second road to the same loss: a flow from Results or Chat, which has no draft. */
    @Test
    fun aChangedFlowFromResultsOrChatIsKept() {
        opened("txt2img")
        val flow = vm.canvas.workflow
        val kept = com.abrah.nightmare.canvas.ResultsStore(java.io.File(app.filesDir, "results"))
            .keep(android.graphics.Bitmap.createBitmap(8, 8, android.graphics.Bitmap.Config.ARGB_8888), "img_a", flow, NODE_TYPES, "1", "m", "a cat")
        val ways = listOf<Pair<String, () -> Unit>>("Results" to { vm.openResultFlow(kept.id) }, "Chat" to { vm.openForAgent(flow, "txt2img") })
        for ((n, way) in ways.withIndex()) {
            fun open() { way.second(); org.robolectric.shadows.ShadowLooper.idleMainLooper() }
            open()
            opened("img2img")
            assertEquals("${way.first}, not changed: nothing to keep", n, saved().size)
            open()
            vm.editCanvas { s -> s.setParams(prompt().id, mapOf("prompt" to way.first)) }
            opened("img2img")
            assertEquals(way.first, n + 1, saved().size)
            vm.openSaved("flow_0${n + 1}")
            assertEquals(way.first, prompt().params["prompt"])
        }
    }

    /** ⭐ What the Chat or an import wrote is not the person's work: no saved flow for it, until they change something themselves. */
    @Test
    fun whatTheChatOrAnImportWroteIsNotKept() {
        opened("txt2img")
        val flow = vm.canvas.workflow
        val host = com.abrah.nightmare.agent.VmCanvasHost(vm) { it() }
        fun type(text: String) = vm.editCanvas { s -> s.setParams(prompt().id, mapOf("prompt" to text)) }
        fun chat(text: String) = host.edit { s -> s.setParams(prompt().id, mapOf("prompt" to text)) }

        vm.openForAgent(flow, "txt2img")
        chat("the Chat's words")
        opened("img2img")
        assertEquals("the Chat's alone", 0, saved().size)

        vm.openForAgent(flow, "txt2img")
        val other = ModelCatalog.builtIn.first { it.family == SelectedModel.spec.family && it.id != SelectedModel.id && it !in ModelCatalog.video }
        vm.selectModel(other)
        assertEquals("the control: the import rewrote the flow", other.id, sampler().params["model"])
        opened("img2img")
        assertEquals("an import's alone", 0, saved().size)

        vm.openForAgent(flow, "txt2img")
        chat("the Chat's words")
        type("my words")
        opened("img2img")
        assertEquals("changed after the Chat", 1, saved().size)

        vm.openForAgent(flow, "txt2img")
        type("my words")
        host.edit { s -> s.setParams(sampler().id, mapOf("steps" to "9")) }
        opened("img2img")
        assertEquals("changed before the Chat wrote again", 2, saved().size)
    }

    /** ⭐ Remove background is two flows, BiRefNet's and RMBG 3.0's: each keeps its own edits, whichever one the list opens. */
    @Test
    fun theTwoBackgroundRemoversKeepTheirOwnEdits() {
        val r = RECIPES.first { it.id == com.abrah.nightmare.canvas.REMOVE_BG }
        fun open(rmbg: Boolean) = vm.openRecipe(r.copy(build = { com.abrah.nightmare.canvas.removeBgWorkflow(rmbg) }))
        fun picture() = g().nodes.first { it.type == "core.image" }
        for (rmbg in listOf(false, true)) {
            open(rmbg)
            vm.editCanvas { s -> s.setParams(picture().id, mapOf("uri" to "/none/$rmbg.png")) }
        }
        for (rmbg in listOf(false, true)) {
            open(rmbg)
            assertEquals("/none/$rmbg.png", picture().params["uri"])
            assertEquals(rmbg, cutsWithRmbg(g()))
        }
    }

    /** ⭐ The old anime preset held "2girl"; a draft that still has it, untouched, goes on with today's. */
    @Test
    fun aDraftWithTheOldAnimeNegativeGetsTodays() {
        val old = ModelCatalog.NEG_ANIME.replace("worst face, ", "worst face, 2girl, ")
        for ((had, gets) in listOf(old to ModelCatalog.NEG_ANIME, "$old blue" to "$old blue")) {
            opened("txt2img")
            vm.editCanvas { s -> s.setParams(prompt().id, mapOf("prompt" to "two girls", "negative" to had)) }
            opened("img2img")
            opened("txt2img")
            assertEquals("two girls", prompt().params["prompt"])
            assertEquals(gets, prompt().params["negative"])
        }
    }
}
