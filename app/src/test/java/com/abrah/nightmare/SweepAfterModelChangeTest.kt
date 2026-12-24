package com.abrah.nightmare

import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.canvas.RECIPES
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * ⭐ Review round four: an armed sampler sweep is a list of names, and the names are a model family's. A node moved
 * to another family kept the list. A name that family has not is not refused at Run (Anima runs its second sampler
 * for every name but one, a DiT model its default), so a sweep of three rendered three identical pictures, each
 * labelled with a sampler that did not make it.
 */
@RunWith(RobolectricTestRunner::class)
class SweepAfterModelChangeTest {

    private val key = BatchParams.keyFor("scheduler")
    private val anima = SdSampler.typeFor(Family.ANIMA, inpaint = false)
    private val sd15 = SdSampler.typeFor(Family.SD15, inpaint = false)

    private fun swept(type: String, params: Map<String, String>) =
        BatchParams.axesOf(Graph(listOf(Node("generate", type, params)))).firstOrNull { it.param == "scheduler" }?.values

    @Test
    fun aSamplerSweepKeepsTheNamesTheNewFamilyHas() {
        val armed = mapOf("seed" to "0", key to "dpm,euler,euler_a", BatchParams.keyFor("cfg") to "5..7")
        assertEquals("as armed, on the family it was armed on", listOf("dpm", "euler", "euler_a"), swept(sd15, armed))
        val moved = BatchParams.afterRetype(armed, anima, NODE_TYPES)
        assertEquals(listOf("euler", "euler_a"), swept(anima, moved))
        assertEquals("a range means the same on any family", "5..7", moved[BatchParams.keyFor("cfg")])
        assertEquals("0", moved["seed"])
    }

    @Test
    fun fewerThanTwoNamesLeftIsNoSweep() {
        val moved = BatchParams.afterRetype(mapOf(key to "dpm,dpm_sde,euler_a"), anima, NODE_TYPES)
        assertFalse("the sweep is released, not left armed on one name", key in moved)
        assertNull(swept(anima, moved))
    }

    @Test
    fun theSameFamilyKeepsEveryName() {
        val armed = mapOf(key to "dpm,euler_a,lcm")
        assertEquals(armed, BatchParams.afterRetype(armed, sd15, NODE_TYPES))
        // ⚠ Nothing armed, nothing changed.
        assertEquals(mapOf("seed" to "7"), BatchParams.afterRetype(mapOf("seed" to "7"), anima, NODE_TYPES))
    }

    /** ⭐ The model picked for the whole canvas (the top bar, Use on a model) retypes its samplers the same way. */
    @Test
    fun aModelPickedForTheWholeCanvasCleansTheSweepToo() {
        val model = ModelCatalog.builtIn.first { it.family == Family.ANIMA }
        val g = Graph(listOf(
            Node("text", "core.prompt"),
            Node("generate", sd15, mapOf("model" to V1_MODEL, "width" to "512", "height" to "512", key to "dpm,euler,euler_a,lcm"), sources("prompt" to "text")),
        ))
        val n = retargetedGraph(g, NODE_TYPES, model).byId.getValue("generate")
        assertEquals(anima, n.type)
        assertEquals("euler,euler_a", n.params[key])
    }

    /** ⭐ …and the model changed on the node itself, which already replaced the node's own sampler and left its sweep. */
    @Test
    fun aModelChangedOnTheNodeCleansItsSweep() {
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        val selected = SelectedModel.id
        val vm = HarnessViewModel(app)
        try {
            vm.openRecipe(RECIPES.first { it.id == "txt2img" })
            val id = vm.canvas.workflow.graph.nodes.single { it.type in IMAGE_SAMPLER_TYPES }.id
            vm.editCanvas { it.setParam(id, key, "dpm,euler,euler_a") }
            vm.applyNodeModel(id, ModelCatalog.builtIn.first { it.family == Family.ANIMA }, anima, takeRecipe = false)
            val node = vm.canvas.workflow.graph.byId.getValue(id)
            assertEquals(anima, node.type)
            assertEquals("euler,euler_a", node.params[key])
        } finally {
            vm.viewModelScope.cancel()
            // ⚠ The selection follows a flow that names one model: put back for the tests after this one.
            SelectedModel.set(app, selected)
        }
    }
}
