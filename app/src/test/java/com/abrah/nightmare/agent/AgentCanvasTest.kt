package com.abrah.nightmare.agent

import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.HarnessViewModel
import com.abrah.nightmare.api.ApiCore
import com.abrah.nightmare.canvas.RECIPES
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * ⭐⭐ The agent's canvas tools against a REAL view model (`docs/AGENT-API.md` §4b): what it does
 * lands on the canvas the person sees, through the same rules, and it asks before throwing
 * away unsaved work or deleting a file (the user's two, 2026-10-08).
 */
@RunWith(RobolectricTestRunner::class)
class AgentCanvasTest {

    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val vm = HarnessViewModel(app)
    private val asked = mutableListOf<String>()
    private var answer = AgentTools.CANCEL
    private val attached = mutableMapOf<String, String>()

    private val tools = AgentTools(
        app,
        ApiCore(app, com.abrah.nightmare.HarnessOps(app, object : com.abrah.nightmare.HarnessOps.Sink {
            override fun say(text: String, bad: Boolean) {}
        }), "agent"),
        // ⚠ Identity: the test IS the main thread.
        VmCanvasHost(vm) { it() },
        ask = { q, _ -> asked += q; answer },
        attachments = { attached },
    )

    private fun call(name: String, args: String = "{}") = tools.call(name, JSONObject(args))

    private fun opened(id: String) = vm.openWorkflow(RECIPES.first { it.id == id }.build())

    @Test
    fun aCleanCanvasIsReplacedWithoutAsking() {
        opened("txt2img")
        val r = call("new_flow", """{"flow":"img2img"}""")
        assertTrue(r.json.toString(), r.ok)
        assertTrue(asked.isEmpty())
        assertTrue("the img2img recipe has an image node", vm.canvas.workflow.graph.nodes.any { it.type == "core.image" })
    }

    @Test
    fun unsavedWorkIsAskedAboutAndCancelLeavesItAlone() {
        opened("txt2img")
        call("set_params", """{"prompt":"a lighthouse"}""")
        assertTrue(vm.activeFlow.dirty)
        answer = AgentTools.CANCEL
        val r = call("new_flow", """{"flow":"img2img"}""")
        assertFalse(r.ok)
        assertEquals(1, asked.size)
        assertEquals("a lighthouse", vm.canvas.workflow.graph.nodes.first { it.type == "core.prompt" }.params["prompt"])
    }

    @Test
    fun saveFirstSavesThenOpens() {
        opened("txt2img")
        call("set_params", """{"prompt":"a lighthouse"}""")
        answer = AgentTools.SAVE
        assertTrue(call("new_flow", """{"flow":"img2img"}""").ok)
        assertTrue("the old flow is in Saved", com.abrah.nightmare.canvas.WorkflowStore(java.io.File(app.filesDir, "workflows")).saved().isNotEmpty())
        assertTrue(vm.canvas.workflow.graph.nodes.any { it.type == "core.image" })
    }

    @Test
    fun paramsAreCheckedAndWritten() {
        opened("txt2img")
        val sampler = vm.canvas.workflow.graph.nodes.first { it.type in com.abrah.nightmare.IMAGE_SAMPLER_TYPES }.id
        assertTrue(call("set_params", """{"steps":12,"params":{"$sampler":{"seed":"7"}}}""").ok)
        val p = vm.canvas.workflow.graph.byId[sampler]!!.params
        assertEquals("12", p["steps"])
        assertEquals("7", p["seed"])
        assertFalse(call("set_params", """{"params":{"$sampler":{"colour":"red"}}}""").ok)
    }

    @Test
    fun nodesAreAddedWiredAndRemoved() {
        opened("txt2img")
        val id = call("add_node", """{"type":"core.image"}""").json.getString("id")
        assertNotNull(vm.canvas.workflow.graph.byId[id])
        val sampler = vm.canvas.workflow.graph.nodes.first { it.type in com.abrah.nightmare.IMAGE_SAMPLER_TYPES }.id
        assertTrue(call("connect", """{"from":"$id","to":"$sampler","port":"image"}""").ok)
        assertEquals(id, vm.canvas.workflow.graph.byId[sampler]!!.inputs["image"]?.node)
        assertFalse("a port the node has not got", call("connect", """{"from":"$id","to":"$sampler","port":"nope"}""").ok)
        assertTrue(call("remove_node", """{"id":"$id"}""").ok)
        assertNull(vm.canvas.workflow.graph.byId[id])
        assertNull(vm.canvas.workflow.graph.byId[sampler]!!.inputs["image"])
    }

    /**
     * ⭐ Review graph-runner-4: a wire from a video node names its output (a bare one never runs: Wan has video and
     * last_frame), and the canvas's drop rules hold: no loop, no prompt into a picture port, no output it lacks.
     */
    @Test
    fun aVideoNodeIsWiredByItsOutputAndTheCanvasRulesHold() {
        opened("txt2img")
        val g0 = vm.canvas.workflow.graph
        val sampler = g0.nodes.first { it.type in com.abrah.nightmare.IMAGE_SAMPLER_TYPES }.id
        val prompt = g0.nodes.first { it.type == "core.prompt" }.id
        val output = g0.nodes.first { it.type == "core.output" }.id
        val wan = call("add_node", """{"type":"wan.sample"}""").json.getString("id")
        val first = call("connect", """{"from":"$sampler","to":"$wan","port":"image"}""")
        assertTrue(first.json.toString(), first.ok)
        // ⭐ No output named: the first that fits, so a clip into the Output is its video.
        assertTrue(call("connect", """{"from":"$wan","to":"$output","port":"media"}""").ok)
        assertEquals(com.abrah.nightmare.Source(wan, "video"), vm.canvas.workflow.graph.byId[output]!!.inputs["media"])
        // ⭐ …and one named is taken as named.
        assertTrue(call("connect", """{"from":"$wan:last_frame","to":"$output","port":"media"}""").ok)
        assertEquals(com.abrah.nightmare.Source(wan, "last_frame"), vm.canvas.workflow.graph.byId[output]!!.inputs["media"])
        val before = vm.canvas.workflow.graph
        assertFalse("a loop", call("connect", """{"from":"$wan","to":"$sampler","port":"image"}""").ok)
        assertFalse("a prompt into a picture port", call("connect", """{"from":"$prompt","to":"$sampler","port":"image"}""").ok)
        assertFalse("an output the node has not got", call("connect", """{"from":"$wan:nope","to":"$output","port":"media"}""").ok)
        assertEquals("a refused wire changed the graph", before, vm.canvas.workflow.graph)
    }

    @Test
    fun theCanvasReadsBackWithItsSchema() {
        opened("txt2img")
        val c = call("get_canvas").json
        assertTrue(c.getJSONArray("nodes").length() >= 3)
        assertTrue(c.has("unsaved"))
    }

    @Test
    fun aLoraNotInstalledIsNotDeletedAndNothingIsAsked() {
        assertFalse(call("delete_lora", """{"name":"nope.safetensors"}""").ok)
        assertTrue(asked.isEmpty())
    }

    /** ⭐ Audit A07-4, CHECK-B: a picture the chat places is the flow's own copy, and comes without the old one's mask. */
    @Test
    fun anAttachedPictureOutlivesTheChatAndTakesNoOldMask() {
        opened("inpaint")
        val image = vm.canvas.workflow.graph.nodes.first { it.type == "core.image" }.id
        val sampler = vm.canvas.workflow.graph.nodes.first { it.type in com.abrah.nightmare.IMAGE_SAMPLER_TYPES }.id
        vm.editCanvas { s -> s.copy(workflow = s.workflow.copy(graph = s.workflow.graph.withParam(sampler, "ops", "a mask"))) }
        val chat = java.io.File(app.filesDir, "agent/att_1").apply { parentFile!!.mkdirs(); writeText("png") }
        attached["attachment:1"] = chat.absolutePath
        val r = call("set_params", """{"input_images":{"$image":"attachment:1"}}""")
        assertTrue(r.json.toString(), r.ok)
        // ⭐ The same picture sent again is the same file.
        val sent = java.io.File(app.filesDir, "sent")
        val held = sent.list()!!.size
        assertTrue(call("set_params", """{"input_images":{"$image":"attachment:1"}}""").ok)
        assertEquals(held, sent.list()!!.size)
        chat.delete()
        assertEquals("png", java.io.File(vm.canvas.workflow.graph.byId[image]!!.params["uri"]!!).readText())
        assertTrue("the old mask is gone", vm.canvas.workflow.graph.byId[sampler]!!.params["ops"].isNullOrEmpty())
    }

    /** ⭐ Audit A07-7: a Run that only opened the download popup says so, and is not answered with the picture before it. */
    @Test
    fun aRunThatOnlyAskedForADownloadIsAnError() {
        opened("txt2img")
        // ⚠ Off the main thread, as the agent is: [VmCanvasHost.run] waits for a job that needs it.
        val host = VmCanvasHost(vm)
        var said: String? = null
        val t = Thread { said = host.run() }.apply { start() }
        val until = System.currentTimeMillis() + 60_000
        while (t.isAlive && System.currentTimeMillis() < until) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        assertFalse("the run ended", t.isAlive)
        assertTrue("the popup is up", vm.missingModel != null)
        assertTrue(said.orEmpty(), "not installed" in said.orEmpty())
    }

    @Test
    fun theOneRuleHoldsForCanvasEditsToo() {
        opened("txt2img")
        assertFalse(call("set_params", """{"prompt":"nude loli"}""").ok)
    }
}
