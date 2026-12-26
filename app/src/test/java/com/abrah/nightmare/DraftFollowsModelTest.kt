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
