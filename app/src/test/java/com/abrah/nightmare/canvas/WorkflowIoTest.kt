package com.abrah.nightmare.canvas

import com.abrah.nightmare.Graph
import com.abrah.nightmare.NODE_TYPES
import com.abrah.nightmare.Node
import com.abrah.nightmare.Source
import com.abrah.nightmare.sources
import com.abrah.nightmare.NodeCtx
import com.abrah.nightmare.NodeType
import com.abrah.nightmare.Port
import com.abrah.nightmare.Value
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Saving and loading a graph.
 *
 * ⭐ The cases that matter are not "does it round-trip" — they are what happens
 * when the file outlives the app that wrote it: a plugin that is missing, a
 * plugin at the wrong version, a node type this build has never heard of, and a
 * file written by a future format.
 */
@RunWith(RobolectricTestRunner::class)
class WorkflowIoTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val pluginType = fake("com.example.pack:Thing", "com.example.pack@0.1.0")

    private val types = NODE_TYPES + ("com.example.pack:Thing" to pluginType)

    private val workflow = Workflow(
        Graph(
            listOf(
                // ⚠⚠ The CURRENT vocabulary (docs/ARCHITECTURE.md §5.7). A
                // fixture in an older shape is rewritten on load by one of the
                // migrations below, so it would be testing that migration and
                // calling it a round trip.
                Node("t", "core.prompt", params = mapOf("prompt" to "a cat", "negative" to "")),
                Node(
                    "s", "sd15.sample",
                    params = mapOf("seed" to "42", "model" to "dreamshaper"),
                    inputs = sources("prompt" to "t"),
                ),
                Node("d", "core.output", mapOf("save" to "false"), sources("media" to "s")),
                Node("p", "com.example.pack:Thing"),
            )
        ),
        mapOf(
            "t" to Pt(10f, 0f), "s" to Pt(10f, 20f), "d" to Pt(300f, 40.5f),
            "p" to Pt(-5f, 0f),
        ),
    )

    private fun reload(w: Workflow = workflow) = workflowFromJson(w.toJson(types))

    // --- round trip ---------------------------------------------------------

    @Test
    fun nodesParamsAndWiringSurvive() {
        val back = reload().workflow.graph
        assertEquals(listOf("t", "s", "d", "p"), back.nodes.map { it.id })
        assertEquals("a cat", back.byId["t"]!!.params["prompt"])
        assertEquals(Source("t"), back.byId["s"]!!.inputs["prompt"])
        assertEquals(Source("s"), back.byId["d"]!!.inputs["media"])
    }

    /**
     * ⭐ The format guarantee. A wire that names WHICH output it left has to
     * survive the file, or a two-output node would come back wired to whatever
     * the reader guessed — and a workflow already on disk cannot be migrated
     * once that has happened.
     *
     * ⚠ Both spellings in one graph on purpose: `"s"` and `"s:latent"` must
     * round-trip as the DIFFERENT things they are. Collapsing them would look
     * harmless here and lose the distinction the executor refuses on.
     */
    @Test
    fun aNamedOutputPortSurvivesTheFile() {
        val w = Workflow(
            Graph(
                listOf(
                    Node("s", "sd15.sample", mapOf("seed" to "1", "model" to "m")),
                    Node("bare", "core.output", mapOf("save" to "false"), sources("media" to "s")),
                    Node("named", "core.output", mapOf("save" to "false"), sources("media" to "s:image")),
                )
            ),
            mapOf("s" to Pt(0f, 0f), "bare" to Pt(0f, 0f), "named" to Pt(0f, 0f)),
        )
        val back = workflowFromJson(w.toJson(types)).workflow.graph
        assertEquals(Source("s"), back.byId["bare"]!!.inputs["media"])
        assertEquals(Source("s", "image"), back.byId["named"]!!.inputs["media"])
    }

    @Test
    fun positionsSurviveIncludingFractionsAndNegatives() {
        val back = reload().workflow.positions
        assertEquals(Pt(10f, 20f), back["s"])
        assertEquals(Pt(10f, 0f), back["t"])
        assertEquals(Pt(300f, 40.5f), back["d"])
        assertEquals(Pt(-5f, 0f), back["p"])
    }

    /**
     * ⚠ Layout must never reach the executor: the graph half is what runs.
     *
     * ⚠ It is also the check that a CURRENT file is left exactly as written --
     * the migration below rewrites an old sampler, and one that fired on a
     * graph already in the new shape would add an empty Text Encode nobody
     * asked for.
     */
    @Test
    fun theGraphItselfIsUnchanged() = assertEquals(workflow.graph, reload().workflow.graph)

    /**
     * ⚠⚠ The version is the point. A node type string names its plugin but
     * carries no version, so without this a workflow could not say which
     * `com.example.pack` it was built against.
     */
    @Test
    fun theFileRecordsThePluginsItNeeds() {
        val requires = reload().requires
        assertEquals(1, requires.size)
        assertEquals("com.example.pack", requires[0].pluginId)
        assertEquals("0.1.0", requires[0].version)
    }

    /** ⚠ Built-ins are not plugins and must not appear as requirements. */
    @Test
    fun builtInsAreNotRecordedAsRequirements() {
        val onlyBuiltIns = Workflow(
            Graph(listOf(Node("s", "sd15.sample"), Node("d", "sd.vae_decode"))),
            mapOf("s" to Pt(0f, 0f), "d" to Pt(0f, 0f)),
        )
        assertTrue(workflowFromJson(onlyBuiltIns.toJson(types)).requires.isEmpty())
    }

    @Test
    fun aPluginUsedTwiceIsRecordedOnce() {
        val twice = Workflow(
            Graph(listOf(Node("a", "com.example.pack:Thing"), Node("b", "com.example.pack:Thing"))),
            mapOf("a" to Pt(0f, 0f), "b" to Pt(0f, 0f)),
        )
        assertEquals(1, workflowFromJson(twice.toJson(types)).requires.size)
    }

    @Test
    fun anInstalledPluginAtTheRightVersionIsNotMissing() =
        assertTrue(missingRequirements(reload().requires, types).isEmpty())

    /** ⚠ The message names the plugin and the version, because that is the fix. */
    @Test
    fun anAbsentPluginIsReportedByName() {
        val complaints = missingRequirements(reload().requires, NODE_TYPES)
        assertEquals(1, complaints.size)
        assertTrue(complaints[0], complaints[0].contains("com.example.pack"))
        assertTrue(complaints[0], complaints[0].contains("0.1.0"))
    }

    /**
     * ⚠⚠ A version mismatch is reported, not tolerated. A plugin's version is
     * part of its nodes' cache keys and can change what a node produces, so
     * running against a different one is how a workflow quietly stops meaning
     * what it did.
     */
    @Test
    fun aDifferentVersionOfThePluginIsReported() {
        val newer = NODE_TYPES +
            ("com.example.pack:Thing" to fake("com.example.pack:Thing", "com.example.pack@0.2.0"))
        val complaints = missingRequirements(reload().requires, newer)
        assertEquals(1, complaints.size)
        assertTrue(complaints[0], complaints[0].contains("0.2.0"))
        assertTrue(complaints[0], complaints[0].contains("0.1.0"))
    }

    /**
     * ⚠⚠ A node this build cannot resolve is KEPT. Dropping it would silently
     * delete the user's work and leave a graph that looks complete.
     */
    @Test
    fun aNodeOfAnUnknownTypeIsKeptNotDropped() {
        val json = workflow.toJson(types)
        val back = workflowFromJson(json).workflow   // loaded with no type registry at all
        assertEquals(4, back.graph.nodes.size)
        assertEquals("com.example.pack:Thing", back.graph.byId["p"]!!.type)
    }

    // --- bad files ----------------------------------------------------------

    @Test
    fun garbageIsRefusedWithAMessage() {
        val e = assertThrows(WorkflowFormatError::class.java) { workflowFromJson("not json") }
        assertTrue(e.message!!, e.message!!.contains("not a workflow"))
    }

    /** ⭐ A ComfyUI workflow was refused as "workflow format -1; this app reads 2". */
    @Test
    fun aComfyUiWorkflowIsNotAFlowAndNoFormatNumberIsNamed() {
        val e = assertThrows(NotAFlowError::class.java) {
            workflowFromJson("""{"last_node_id": 9, "nodes": [{"id": 3, "type": "KSampler"}], "links": [], "version": 0.4}""")
        }
        assertTrue(e.message!!, "-1" !in e.message!!)
    }

    @Test
    fun aFutureFormatIsRefusedByNumber() {
        val e = assertThrows(WorkflowFormatError::class.java) {
            workflowFromJson("""{"format": 99, "nodes": []}""")
        }
        assertTrue(e.message!!, e.message!!.contains("99"))
    }

    /** ⭐ `docs/ALPHA.md` §1: a flow from before the alpha is refused in one sentence, never migrated or half-loaded. */
    @Test
    fun anOlderFormatIsRefusedInOneSentence() {
        val e = assertThrows(WorkflowFormatError::class.java) {
            workflowFromJson("""{"format": 1, "nodes": [{"id": "s", "type": "sd.sample"}]}""")
        }
        assertTrue(e.message!!, e.message!!.contains("older version"))
    }

    /**
     * ⭐ A format-1 file already in today's shape opens: every result and flow a recent version saved is one, and
     * 1.6.346-352 refused them all (a tester's 998 results lost Reopen and Info, 2026-11-29).
     */
    @Test
    fun aFormatOneFileInTodaysShapeOpens() {
        val loaded = workflowFromJson(
            """{"format": 1, "nodes": [{"id": "p", "type": "core.prompt", "params": {"prompt": "a cat"}},""" +
                """{"id": "o", "type": "core.output", "inputs": {"media": "p"}}]}""",
        )
        assertEquals(listOf("core.prompt", "core.output"), loaded.workflow.graph.nodes.map { it.type })
        assertEquals("a cat", loaded.workflow.graph.nodes[0].params["prompt"])
    }

    /** ⚠ …but one that needed a deleted migration is still refused, even on a type that stays. */
    @Test
    fun aFormatOneFileInAnOldShapeIsRefused() {
        val e = assertThrows(WorkflowFormatError::class.java) {
            workflowFromJson("""{"format": 1, "nodes": [{"id": "o", "type": "core.output", "inputs": {"image": "o"}}]}""")
        }
        assertTrue(e.message!!, e.message!!.contains("older version"))
    }

    @Test
    fun aFileWithNoNodesArrayIsRefused() {
        assertThrows(WorkflowFormatError::class.java) {
            workflowFromJson("""{"format": 2}""")
        }
    }

    @Test
    fun aNodeWithNoTypeIsRefusedByName() {
        val e = assertThrows(WorkflowFormatError::class.java) {
            workflowFromJson("""{"format": 2, "nodes": [{"id": "x"}]}""")
        }
        assertTrue(e.message!!, e.message!!.contains("\"x\""))
    }

    // --- the store ----------------------------------------------------------

    @Test
    fun savingThenLoadingReturnsTheSameGraph() {
        val store = WorkflowStore(tmp.newFolder("wf"))
        store.save("current", workflow, types)
        assertEquals(workflow.graph, store.load("current")!!.workflow.graph)
    }

    @Test
    fun loadingWhenNothingWasSavedIsNull() =
        assertNull(WorkflowStore(tmp.newFolder("wf2")).load("current"))

    /** ⚠ Overwriting must not leave the previous graph behind. */
    @Test
    fun savingTwiceKeepsOnlyTheLatest() {
        val store = WorkflowStore(tmp.newFolder("wf3"))
        store.save("current", workflow, types)
        val smaller = Workflow(Graph(listOf(Node("only", "sd15.sample"))), mapOf("only" to Pt(0f, 0f)))
        store.save("current", smaller, types)
        assertEquals(listOf("only"), store.load("current")!!.workflow.graph.nodes.map { it.id })
    }

    /** ⚠ …and must leave no temp file for the next reader to trip over. */
    @Test
    fun savingLeavesNoTemporaryFile() {
        val dir = tmp.newFolder("wf4")
        WorkflowStore(dir).save("current", workflow, types)
        assertTrue(dir.list()!!.none { it.endsWith(".tmp") })
    }

    // --- the saved view ------------------------------------------------------

    /**
     * ⭐⭐ Where the canvas was, and how it was held, survives a round trip.
     * A workflow that reopens onto empty space is a workflow the user has to go
     * looking for.
     */
    @Test
    fun theViewSurvivesARoundTrip() {
        val view = SavedView(Pt(-820f, 340f), 1.75f, zoomLocked = true, panLocked = false)
        val back = workflowFromJson(workflow.toJson(types, view)).view
        assertEquals(view, back)
    }

    /**
     * ⚠⚠ A file written before views existed still loads, and says it has none
     * -- the field is optional and this is NOT a format bump. Raising the format
     * number would make every workflow anyone has already saved fail to open.
     */
    @Test
    fun aFileWithNoViewLoadsWithNone() {
        assertNull(workflowFromJson(workflow.toJson(types)).view)
    }

    /**
     * ⚠ A scale of zero would leave the canvas un-navigable AND unable to
     * recover, since every gesture is multiplicative. Clamped on the way in,
     * because a hand-edited or truncated file is where this comes from.
     */
    @Test
    fun aSillyScaleIsClamped() {
        val json = workflow.toJson(types, SavedView(Pt(0f, 0f), 0f))
        assertEquals(CANVAS_MIN_ZOOM, workflowFromJson(json).view!!.scale, 0.001f)
    }

    /** ⚠ …and the locks come back with it, which is half of what was asked for. */
    @Test
    fun theLocksTravelWithTheView() {
        val json = workflow.toJson(types, SavedView(Pt(0f, 0f), 1f, panLocked = true))
        val back = workflowFromJson(json).view!!
        assertTrue(back.panLocked)
        assertTrue(!back.zoomLocked)
    }

    // --- the namespaced type names -------------------------------------------

    @Test
    fun pathIdsAreRenamedAndDuplicateIdsDropped() {
        fun flow(vararg ids: String) = """{"format": 2,"nodes":[""" +
            ids.joinToString(",") { """{"id":"$it","type":"core.prompt","params":{},"inputs":{}}""" } + "]}"
        // ⚠⚠ Renamed, never refused: a refused id lost the user's autosave and saved flow on the next load.
        assertEquals(listOf("..-x"), workflowFromJson(flow("../x")).workflow.graph.nodes.map { it.id })
        assertEquals(listOf("node"), workflowFromJson(flow("..")).workflow.graph.nodes.map { it.id })
        // ⚠ A repeated id loads with the later copy dropped and a note, never refused (an autosave holding one
        // would otherwise fail to restore and lose the canvas).
        workflowFromJson(flow("p", "p")).let { assertEquals(1, it.workflow.graph.nodes.size); assertTrue(it.notes.isNotEmpty()) }
        assertEquals(1, workflowFromJson(flow("p")).workflow.graph.nodes.size)
    }


    /**
     * ⭐⭐ A flow saved with a node named "sky/sea" (the inspector once let it through) opens again: the node is
     * renamed "sky-sea", taking a free name if that one is taken, and every wire to it follows, port and all.
     */
    @Test
    fun aFlowSavedWithASlashInANodeNameOpensWithItsWires() {
        val json = """{"format": 2,"nodes":[
            {"id":"sky/sea","type":"core.prompt","params":{"prompt":"a cat"},"inputs":{},"x":10,"y":20,"w":300},
            {"id":"sky-sea","type":"core.prompt","params":{},"inputs":{}},
            {"id":"s","type":"sd15.sample","params":{},"inputs":{"prompt":"sky/sea"}},
            {"id":"o","type":"core.output","params":{},"inputs":{"media":"s:image"}}
        ]}"""
        val w = workflowFromJson(json).workflow
        assertEquals(listOf("sky-sea_2", "sky-sea", "s", "o"), w.graph.nodes.map { it.id })
        assertEquals("a cat", w.graph.byId["sky-sea_2"]!!.params["prompt"])
        assertEquals(Source("sky-sea_2"), w.graph.byId["s"]!!.inputs["prompt"])
        assertEquals(Source("s", "image"), w.graph.byId["o"]!!.inputs["media"])
        assertEquals(Pt(10f, 20f), w.positions["sky-sea_2"])
        assertEquals(300f, w.sizes["sky-sea_2"])
    }

    private fun fake(name: String, version: String) = object : NodeType {
        override val name = name
        override val version = version
        override val category = "misc"
        override val inputs = emptyList<Port>()
        override val outputs = listOf(Port("image", "IMAGE"))
        override fun contextKey(node: Node) = null
        override suspend fun run(ctx: NodeCtx, node: Node, inputs: Map<String, Value>): Value =
            throw UnsupportedOperationException("io only")
    }
}
