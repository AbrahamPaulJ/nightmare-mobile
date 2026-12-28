package com.abrah.nightmare.canvas

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import com.abrah.nightmare.BatchParams
import com.abrah.nightmare.Graph
import com.abrah.nightmare.HexAnima
import com.abrah.nightmare.HexMossKnobs
import com.abrah.nightmare.NegativePrompt
import com.abrah.nightmare.Node
import com.abrah.nightmare.NodeType
import com.abrah.nightmare.Prefs
import com.abrah.nightmare.PromptNode
import com.abrah.nightmare.SdSampler
import com.abrah.nightmare.Source
import com.abrah.nightmare.detail.Detailer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * ⭐ GitHub #217: on HexAnima's 8 Gen 1 route MOSS reads no sampler, schedule, shift, CFG or negative prompt, and at most 8
 * steps, so none of those is offered there. One test a control, each with its other half: off the route it is back.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class HexMossKnobsTest {

    @get:Rule(order = com.abrah.nightmare.FastIdle.OUTER)
    val fastIdle = com.abrah.nightmare.FastIdle()

    @get:Rule
    val rule = createComposeRule()

    private val samplingWasOpen = Prefs.samplingOpen

    @Before
    fun route() {
        Prefs.hexAnimaForce = true
        Prefs.setSamplingOpen(RuntimeEnvironment.getApplication(), true)
    }

    @After
    fun reset() {
        Prefs.hexAnimaForce = false
        Prefs.v69Npu = true
        Prefs.setSamplingOpen(RuntimeEnvironment.getApplication(), samplingWasOpen)
    }

    private fun moss(vararg params: Pair<String, String>, inputs: Map<String, Source> = emptyMap()) =
        Node("gen", SdSampler.MOSS.name, params = mapOf("model" to HexAnima.MOSS_ID) + params, inputs = inputs)

    private fun offRoute(check: () -> Unit) {
        Prefs.v69Npu = false
        try { check() } finally { Prefs.v69Npu = true }
    }

    private fun hiddenOnlyOnTheRoute(knob: String) {
        assertTrue("$knob is a MOSS knob", SdSampler.MOSS.widgets.any { it.name == knob })
        assertTrue("$knob on the route", hiddenKnob(moss(), knob))
        offRoute { assertFalse("$knob off the route", hiddenKnob(moss(), knob)) }
    }

    /** ⚠ One dropdown pair draws both: the schedule is the suffix of the sampler's value. */
    @Test fun samplerAndSchedule() = hiddenOnlyOnTheRoute("scheduler")

    @Test fun shift() = hiddenOnlyOnTheRoute(SdSampler.SHIFT)

    @Test fun cfg() = hiddenOnlyOnTheRoute("cfg")

    @Test
    fun stepsEndAtEight() {
        fun max(n: Node) = HexMossKnobs.capped(n, SdSampler.MOSS.widgets).first { it.name == "steps" }.let { w ->
            w.max to BatchParams.sweepFor("steps", w.min, w.max, true).max
        }
        assertEquals("the slider and its sweep", 8.0 to 8.0, max(moss()))
        offRoute { assertEquals(60.0 to 60.0, max(moss())) }
        assertFalse("steps itself is read", hiddenKnob(moss(), "steps"))
        assertFalse("so is the seed", hiddenKnob(moss(), "seed"))
    }

    @Test
    fun negativePrompt() {
        fun graph(vararg fed: Node) = Graph(listOf(Node("p", PromptNode.name)) + fed)
        val wire = mapOf("prompt" to Source("p"))
        val onRoute = moss(inputs = wire)
        assertTrue(NegativePrompt.unread(graph(onRoute), "p"))
        assertFalse("a prompt that feeds nothing yet keeps both boxes", NegativePrompt.unread(graph(), "p"))
        assertFalse(
            "a second model still reads it",
            NegativePrompt.unread(graph(onRoute, Node("sd", SdSampler.SD15.name, inputs = wire)), "p"),
        )
        offRoute { assertFalse(NegativePrompt.unread(graph(onRoute), "p")) }
    }

    /** ⚠ The same MOSS on the same phone takes our own engine for these, which reads every knob. */
    @Test
    fun aRenderTheRunnerCannotMakeKeepsItsKnobs() {
        assertFalse("a picture going in", hiddenKnob(moss(inputs = mapOf("image" to Source("photo"))), "cfg"))
        assertFalse("a reference", hiddenKnob(moss(inputs = mapOf("reference" to Source("photo"))), "cfg"))
        assertFalse("Fix faces", hiddenKnob(moss(Detailer.FIX_FACES to "true"), "cfg"))
        assertFalse("Inpaint", hiddenKnob(Node("i", SdSampler.MOSS_INPAINT.name, params = mapOf("model" to HexAnima.MOSS_ID)), "cfg"))
        assertFalse("MOSS Base", hiddenKnob(moss("model" to "moss_image_base"), "cfg"))
        // ⚠ Anima on the same route keeps our sampler and CFG: only its DiT runs there.
        assertFalse("Anima", hiddenKnob(Node("a", SdSampler.ANIMA_DIT.name, params = mapOf("model" to "anima_turbo_1_1")), "cfg"))
    }

    /** ⚠ GitHub #34's trap: a sweep armed before the route was taken has no toggle left to turn it off. */
    @Test
    fun aSweepOnAHiddenKnobDoesNotRun() {
        val g = Graph(listOf(moss(BatchParams.keyFor("cfg") to "1..3", BatchParams.keyFor("seed") to "1..4")))
        assertEquals(listOf("seed"), BatchParams.axesOf(g).map { it.param })
        offRoute { assertEquals(setOf("cfg", "seed"), BatchParams.axesOf(g).map { it.param }.toSet()) }
    }

    /** ⭐ Past 8 the runner draws the 8-step picture again: rendered once, and counted and labelled as 8. */
    @Test
    fun aStepsSweepEndsAtEight() {
        fun axis(spec: String) = BatchParams.axesOf(Graph(listOf(moss(BatchParams.keyFor("steps") to spec)))).map { it.values }
        assertEquals(listOf(listOf("4", "6", "8")), axis("4..12 by 2"))
        assertEquals("one value is no sweep", emptyList<List<String>>(), axis("10, 20"))
        assertEquals("the armed row says the same", listOf("4", "6", "8"), BatchParams.valuesOf("steps", "4..12 by 2", moss()))
        offRoute { assertEquals(listOf(listOf("4", "6", "8", "10", "12")), axis("4..12 by 2")) }
    }

    /** ⭐ GitHub #222: 7 steps is not offered on the route; a kept 7 runs as 8, and every other number is left alone. */
    @Test
    fun sevenStepsRunAsEight() {
        fun steps(n: Node) = HexMossKnobs.settled(Graph(listOf(n))).nodes.single().params["steps"]
        assertEquals("8", steps(moss("steps" to "7")))
        for (s in listOf("4", "5", "6", "8", "20")) assertEquals(s, steps(moss("steps" to s)))
        offRoute { assertEquals("7", steps(moss("steps" to "7"))) }
        assertEquals("our own engine makes this one", "7", steps(moss("steps" to "7", Detailer.FIX_FACES to "true")))
        val same = Graph(listOf(moss("steps" to "6")))
        assertTrue("nothing to change, nothing to save", HexMossKnobs.settled(same) === same)
    }

    @Test
    fun aSweepLeavesSevenOut() {
        val g = Graph(listOf(moss()))
        assertEquals(listOf("5", "6", "8"), typedValues(g, "gen" to "steps", "5, 6, 7, 8"))
        assertEquals(listOf("4", "5", "6", "8"), BatchParams.valuesOf("steps", "4..8 by 1", moss()))
        offRoute { assertEquals(listOf("5", "6", "7", "8"), typedValues(g, "gen" to "steps", "5, 6, 7, 8")) }
    }

    @Test
    fun thePageShowsEightForAKeptSeven() {
        page(moss("steps" to "7"), SdSampler.MOSS)
        rule.onAllNodesWithText("Steps   8").assertCountEquals(1)
        rule.onAllNodesWithText("Steps   7").assertCountEquals(0)
    }

    @Test
    fun theSliderWritesNoSeven() {
        val w = HexMossKnobs.capped(moss(), SdSampler.MOSS.widgets).first { it.name == "steps" }
        assertEquals(listOf(4, 5, 6, 8, 8), (4..8).map(w::raised))
        offRoute { assertEquals(7, HexMossKnobs.capped(moss(), SdSampler.MOSS.widgets).first { it.name == "steps" }.raised(7)) }
    }

    @Test
    fun aTypedBatchOfStepsEndsAtEight() {
        val g = Graph(listOf(moss()))
        assertEquals(listOf("6", "8"), typedValues(g, "gen" to "steps", "6, 8, 10, 12"))
        assertEquals("one run, and it says 8", listOf("8"), typedValues(g, "gen" to "steps", "10, 20"))
        assertEquals("only the steps end there", listOf("10", "20"), typedValues(g, "gen" to "seed", "10, 20"))
        offRoute { assertEquals(listOf("6", "8", "10", "12"), typedValues(g, "gen" to "steps", "6, 8, 10, 12")) }
    }

    private fun page(node: Node, type: NodeType, negativeUnread: Boolean = false) = rule.setContent {
        MaterialTheme {
            NodeInspectorBody(
                nodeId = node.id, node = node, type = type,
                onSetParam = { _, _, _ -> }, onDelete = {}, onReset = {}, negativeUnread = negativeUnread,
            )
        }
    }

    @Test
    fun thePageOnTheRoute() {
        page(moss(), SdSampler.MOSS)
        rule.onAllNodesWithText("CFG", substring = true).assertCountEquals(0)
        rule.onAllNodesWithText("Scheduler", substring = true).assertCountEquals(0)
        rule.onAllNodesWithText("Shift", substring = true).assertCountEquals(0)
        assertTrue("the seed stays", rule.onAllNodesWithText("Seed", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue("so do the steps", rule.onAllNodesWithText("Steps", substring = true).fetchSemanticsNodes().isNotEmpty())
    }

    /** ⭐ A flow from another phone keeps its 20 steps; the page names the 8 that run. ⚠ Off the route the 20 is what runs. */
    @Test
    fun thePageNamesTheStepsThatRun() {
        page(moss("steps" to "20"), SdSampler.MOSS)
        rule.onAllNodesWithText("Steps   8").assertCountEquals(1)
        rule.onAllNodesWithText("Steps   20").assertCountEquals(0)
    }

    @Test
    fun offTheRouteThePageNamesItsOwnSteps() {
        Prefs.v69Npu = false
        page(moss("steps" to "100"), SdSampler.MOSS)
        rule.onAllNodesWithText("Steps   100").assertCountEquals(1)
    }

    /** ⭐ A sweep whose values all end at 8 is one run: the page shows the slider, never "Batching 0 values". */
    @Test
    fun aSweepThatIsOneRunShowsTheSlider() {
        page(moss("steps" to "20", BatchParams.keyFor("steps") to "10, 20"), SdSampler.MOSS)
        rule.onAllNodesWithText("Steps   8").assertCountEquals(1)
        rule.onAllNodesWithText("Batching", substring = true).assertCountEquals(0)
    }

    /** ⭐ The sweep dialog counts what runs, as the armed row does. */
    @Test
    fun theSweepDialogCountsWhatRuns() {
        val n = moss(BatchParams.keyFor("steps") to "4..12 by 2")
        val w = HexMossKnobs.capped(n, SdSampler.MOSS.widgets).first { it.name == "steps" }
        rule.setContent { MaterialTheme { BatchDialog(n, w, alreadyArmed = 1, onDismiss = {}, onSet = {}) } }
        assertTrue(rule.onAllNodesWithText("4, 6, 8", substring = true).fetchSemanticsNodes().isNotEmpty())
        rule.onAllNodesWithText("4, 6, 8, 10", substring = true).assertCountEquals(0)
    }

    @Test
    fun thePageOffTheRoute() {
        Prefs.v69Npu = false
        page(moss(), SdSampler.MOSS)
        for (t in listOf("CFG", "Scheduler", "Shift"))
            assertTrue(t, rule.onAllNodesWithText(t, substring = true).fetchSemanticsNodes().isNotEmpty())
    }

    @Test
    fun thePromptPageWithoutItsNegativeBox() {
        page(Node("p", PromptNode.name), PromptNode, negativeUnread = true)
        rule.onAllNodesWithText("Negative", substring = true, ignoreCase = true).assertCountEquals(0)
    }
}
