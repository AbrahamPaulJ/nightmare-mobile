package com.abrah.nightmare

import com.abrah.nightmare.canvas.Pt
import com.abrah.nightmare.canvas.Workflow
import com.abrah.nightmare.canvas.toJson
import com.abrah.nightmare.canvas.workflowFromJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** ⭐ MOSS-Image SFT starts at 6 steps (the user, 2026-12-26), 8 stays a pick, and a flow from before keeps the 8 it was made with. */
@RunWith(RobolectricTestRunner::class)
class MossSixStepsTest {
    private fun flow(model: String, vararg more: Pair<String, String>, type: String = SdSampler.MOSS.name) =
        Workflow(Graph(listOf(Node("generate", type, params = mapOf("model" to model) + more))), mapOf("generate" to Pt(0f, 0f)))

    private fun opened(json: String): String? = workflowFromJson(json).workflow.graph.nodes.single().params["steps"]

    /** A file as 1.6.486 wrote it: the same, without the field that says whose defaults it means. */
    private fun old(w: Workflow): String = org.json.JSONObject(w.toJson(NODE_TYPES)).apply { remove("defaults") }.toString()

    @Test
    fun sftAndItsQ8StartAtSixAndTheOthersStay() {
        fun steps(id: String) = ModelCatalog.byId(id)!!.steps
        assertEquals(listOf(6, 6), listOf(steps(HexAnima.MOSS_ID), steps(HexAnima.MOSS_Q8_ID)))
        assertEquals("not compared at 6", listOf(8, 8), listOf(steps("moss_image_base"), steps("moss_image_turbo")))
        assertEquals(4, steps("moss_image_4step"))
        // What Reset defaults, the picker and the API's own flows write.
        val to = modelRecipeRetarget(flow(HexAnima.MOSS_ID, "steps" to "20").graph, NODE_TYPES, ModelCatalog.byId(HexAnima.MOSS_ID)!!)
        assertEquals("6", to["generate"]?.get("steps"))
    }

    @Test
    fun theWarningBeginsBelowSix() {
        fun warned(steps: Int) = SdSampler.MOSS.fewMossSteps(mapOf("model" to HexAnima.MOSS_ID, "steps" to "$steps"))
        assertEquals(listOf(6, 6, null, null), listOf(4, 5, 6, 8).map(::warned))
    }

    /** ⚠ A knob nobody moved is not in the file, so without this an old flow would quietly go from 8 to 6. */
    @Test
    fun aFlowFromBeforeKeepsItsEight() {
        for (m in listOf(HexAnima.MOSS_ID, HexAnima.MOSS_Q8_ID)) assertEquals(m, "8", opened(old(flow(m))))
        assertEquals("8", opened(old(flow(HexAnima.MOSS_ID, type = SdSampler.MOSS_INPAINT.name))))
        assertEquals("a number of its own", "5", opened(old(flow(HexAnima.MOSS_ID, "steps" to "5"))))
        assertNull("Turbo's default has not moved", opened(old(flow("moss_image_turbo"))))
        assertNull("another family", opened(old(flow("sd15", type = SdSampler.SD15.name))))
    }

    @Test
    fun aFlowSavedNowFollowsTheModel() {
        assertNull(opened(flow(HexAnima.MOSS_ID).toJson(NODE_TYPES)))
        // ⭐ Opened once and saved again, an old flow still says 8.
        val again = workflowFromJson(old(flow(HexAnima.MOSS_ID))).workflow
        assertEquals("8", opened(again.toJson(NODE_TYPES)))
    }
}
