package com.abrah.nightmare

import com.abrah.nightmare.canvas.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** ⭐ Which side of the Default view each node stands on with the phone held sideways ([nodeColumns]). */
@RunWith(RobolectricTestRunner::class)
class NodeColumnsTest {
    private fun cols(w: Workflow) = nodeColumns(w, NODE_TYPES).let { c -> listOf(c.inputs, c.makers, c.results, c.loose).map { l -> l.map { it.id } } }
    private fun wf(vararg n: Node) = Workflow(Graph(n.toList()), emptyMap(), emptyMap())

    /** The flows of the study's table: every result alone at the right, inputs and makers by what they are. */
    @Test
    fun theAppsOwnFlows() {
        val flows = mapOf(
            "text to image" to defaultWorkflow(), "image to image" to img2imgWorkflow(), "inpaint" to inpaintWorkflow(), "motion" to motionTransferWorkflow(),
            "text to video 14B" to wan14TextToVideoWorkflow(), "music" to musicWorkflow(), "upscale" to upscaleWorkflow(),
        )
        val shape = flows.mapValues { (_, w) ->
            val c = nodeColumns(w, NODE_TYPES)
            assertEquals("every node once", w.graph.nodes.map { it.id }.toSet(), (c.left + c.results).map { it.id }.toSet())
            assertEquals("every node once", w.graph.nodes.size, c.left.size + c.results.size)
            assertTrue(c.results.all { it.type == "core.output" })
            listOf(c.inputs.size, c.makers.size, c.results.size, c.loose.size)
        }
        assertEquals(
            mapOf(
                "text to image" to listOf(1, 1, 1, 0), "image to image" to listOf(2, 1, 1, 0), "inpaint" to listOf(2, 1, 1, 0), "motion" to listOf(3, 1, 1, 0),
                "text to video 14B" to listOf(1, 2, 1, 0), "music" to listOf(1, 1, 1, 0), "upscale" to listOf(1, 0, 1, 0),
            ),
            shape,
        )
    }

    /** ⭐ A control picture of its own is one more input. */
    @Test
    fun aControlPicture() = assertEquals(
        listOf(listOf("prompt", "image", "control"), listOf("inpaint"), listOf("output"), emptyList()),
        cols(wf(
            Node("prompt", "core.prompt"), Node("image", "core.image"), Node("control", "core.image"),
            Node("inpaint", "sd15.sample", inputs = sources("prompt" to "prompt", "image" to "image", "control" to "control")),
            Node("output", "core.output", inputs = sources("media" to "inpaint")),
        )),
    )

    private val prompt = Node("prompt", "core.prompt")
    private fun gen(id: String, vararg from: Pair<String, String>) = Node(id, "sd15.sample", inputs = sources(*from))
    private fun out(id: String, from: String) = Node(id, "core.output", inputs = sources("media" to from))

    /** ⭐ An output a later step reads on from is not where the flow ends. */
    @Test
    fun anOutputInTheMiddle() = assertEquals(
        listOf(listOf("prompt"), listOf("a", "mid", "b"), listOf("end"), emptyList()),
        cols(wf(prompt, gen("a", "prompt" to "prompt"), out("mid", "a"), gen("b", "prompt" to "prompt", "image" to "mid"), out("end", "b"))),
    )

    @Test
    fun twoBranches() = assertEquals(
        listOf("one", "two"),
        cols(wf(prompt, gen("a", "prompt" to "prompt"), gen("b", "prompt" to "prompt"), out("one", "a"), out("two", "b")))[2].sorted(),
    )

    @Test
    fun aLooseOutputStaysLeft() = assertEquals(
        listOf(listOf("prompt"), listOf("a"), listOf("end"), listOf("stray")),
        cols(wf(prompt, gen("a", "prompt" to "prompt"), out("end", "a"), Node("stray", "core.output"))),
    )

    /** ⚠ Two halves of one size: neither is loose. */
    @Test
    fun noMajority() = assertEquals(
        emptyList<String>(), cols(wf(Node("i", "core.image"), out("o", "i"), Node("j", "core.image"), out("p", "j")))[3],
    )

    /** ⚠ A type the app does not know: by its wires. */
    @Test
    fun anUnknownType() = assertEquals(
        listOf(listOf("x"), listOf("y"), listOf("o"), emptyList()),
        cols(wf(Node("x", "who.knows"), Node("y", "who.knows", inputs = sources("in" to "x")), out("o", "y"))),
    )

    /** ⭐ Upright: what goes in beside what makes, every output under them, a loose node last. */
    @Test
    fun upright() {
        fun up(w: Workflow) = uprightColumns(w, NODE_TYPES)?.let { c -> listOf(c.first, c.second, c.under).map { l -> l.map { it.id } } }
        assertEquals(listOf(listOf("prompt"), listOf("a", "b"), listOf("mid", "end")), up(wf(prompt, gen("a", "prompt" to "prompt"), out("mid", "a"), gen("b", "prompt" to "prompt", "image" to "mid"), out("end", "b"))))
        assertEquals(listOf(listOf("prompt"), listOf("a"), listOf("end", "stray")), up(wf(prompt, gen("a", "prompt" to "prompt"), out("end", "a"), Node("stray", "core.output"))))
        assertEquals("one step before the output", null, up(upscaleWorkflow()))
        for (w in listOf(defaultWorkflow(), img2imgWorkflow(), inpaintWorkflow(), imageToVideoWorkflow(), motionTransferWorkflow(), wan14TextToVideoWorkflow(), musicWorkflow())) {
            val c = uprightColumns(w, NODE_TYPES)!!
            assertEquals("every node once", w.graph.nodes.map { it.id }.sorted(), (c.first + c.second + c.under).map { it.id }.sorted())
            assertTrue(c.under.last().type == "core.output" && c.rowOf(c.under.last().id) == c.under.size && c.rowOf(c.first[0].id) == 0)
        }
    }

    @Test
    fun noResultNoColumns() = assertTrue(nodeColumns(wf(prompt, gen("a", "prompt" to "prompt")), NODE_TYPES).results.isEmpty())
}
