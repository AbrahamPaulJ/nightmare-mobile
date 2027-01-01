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
 * lands on the Chat's own flow, through the same rules, and it asks before deleting or replacing
 * a file (2026-10-08). What it leaves alone: `ChatOwnFlowTest`.
 */
@RunWith(RobolectricTestRunner::class)
class AgentCanvasTest {

    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val vm = HarnessViewModel(app)
    @get:org.junit.Rule val chats = com.abrah.nightmare.onTheChatsFlow { vm }
    private val asked = mutableListOf<String>()
    private var answer = AgentTools.CANCEL
    private val attached = mutableMapOf<String, String>()

    private val core =
        ApiCore(app, com.abrah.nightmare.HarnessOps(app, object : com.abrah.nightmare.HarnessOps.Sink {
            override fun say(text: String, bad: Boolean) {}
        }), "agent")

    private val tools = AgentTools(
        app,
        core,
        // ⚠ Identity: the test IS the main thread.
        VmCanvasHost(vm) { it() },
        ask = { q, _ -> asked += q; answer },
        attachments = { attached },
    )

    private fun call(name: String, args: String = "{}") = tools.call(name, JSONObject(args))

    private fun opened(id: String) = vm.openWorkflow(RECIPES.first { it.id == id }.build())

    @Test
    fun aFlowIsReplacedWithoutAsking() {
        opened("txt2img")
        call("set_params", """{"prompt":"a lighthouse"}""")
        val r = call("new_flow", """{"flow":"img2img"}""")
        assertTrue(r.json.toString(), r.ok)
        assertTrue(asked.isEmpty())
        assertTrue("the img2img recipe has an image node", vm.canvas.workflow.graph.nodes.any { it.type == "core.image" })
    }

    /** ⭐ Save refuses a name another saved flow has; the chat has asked about it by then, so its Replace still replaces. */
    @Test
    fun aTakenNameIsReplacedOnlyWhenThePersonSaysReplace() {
        val file = java.io.File(app.filesDir, "workflows/harbour.json")
        opened("img2img")
        assertTrue("a free name is not asked about", call("save_flow", """{"name":"harbour"}""").ok)
        assertTrue(asked.isEmpty())
        val first = file.readText()
        opened("txt2img")
        answer = AgentTools.CANCEL
        assertFalse(call("save_flow", """{"name":"harbour"}""").ok)
        assertEquals(1, asked.size)
        assertEquals(first, file.readText())
        answer = AgentTools.REPLACE
        val r = call("save_flow", """{"name":"harbour"}""")
        assertTrue(r.json.toString(), r.ok)
        assertFalse(first == file.readText())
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

    /** The picture sampler of [family] on the canvas in the text-to-image flow, at [size]. */
    private fun samplerOf(family: com.abrah.nightmare.Family, size: String = "1024x1024"): String {
        val spec = com.abrah.nightmare.ModelCatalog.all.first { it.family == family }
        val flow = RECIPES.first { it.id == "txt2img" }.build()
        vm.openWorkflow(flow.copy(graph = com.abrah.nightmare.retargetedGraph(flow.graph, vm.nodeTypes, spec)))
        val id = vm.canvas.workflow.graph.nodes.single { it.type in com.abrah.nightmare.IMAGE_SAMPLER_TYPES }.id
        val (w, h) = size.split("x")
        assertTrue(call("set_params", """{"width":$w,"height":$h}""").ok)
        return id
    }

    private fun sizeOf(id: String) = vm.canvas.workflow.graph.byId.getValue(id).params.let { "${it["width"]}x${it["height"]}" }

    /** ⭐ The tool offers `aspect`, and Anima and MOSS have no such knob: it sets the size the Shape row on screen would. */
    @Test
    fun aShapeSetsTheSizeWhereTheModelHasNoAspect() {
        for (family in listOf(com.abrah.nightmare.Family.ANIMA_DIT, com.abrah.nightmare.Family.MOSS)) {
            val id = samplerOf(family)
            val r = call("set_params", """{"aspect":"4:3"}""")
            assertTrue("$family: ${r.json}", r.ok)
            assertEquals("$family", "1280x960", sizeOf(id))
            assertNull("no knob it does not have", vm.canvas.workflow.graph.byId.getValue(id).params["aspect"])
        }
    }

    /** The refusal of a set_params call, which leaves the canvas as it was. */
    private fun refusedSet(args: String): String {
        val before = vm.canvas.workflow.graph
        val r = call("set_params", args)
        assertFalse("$args was taken", r.ok)
        assertEquals(before, vm.canvas.workflow.graph)
        return r.json.getString("error")
    }

    /** ⭐ A size and a shape that disagree are refused, never one of the two dropped; a size of about that shape stands. */
    @Test
    fun aShapeThatContradictsTheSizeIsRefused() {
        val id = samplerOf(com.abrah.nightmare.Family.MOSS)
        for (size in listOf(""""width":1024,"height":1024""", """"width":1024""")) {
            val said = refusedSet("""{$size,"aspect":"16:9"}""")
            assertTrue(said, "does not go with the size sent" in said)
        }
        for ((shape, why) in listOf("wide" to "not a shape", "100:1" to "no size near 1024x1024", "1e30:1e-30" to "no size near 1024x1024")) {
            val said = refusedSet("""{"aspect":"$shape"}""")
            assertTrue(said, why in said && "Send \"width\" and \"height\"" in said)
        }
        assertTrue(call("set_params", """{"width":832,"height":1216,"aspect":"2:3"}""").ok)
        assertEquals("832x1216", sizeOf(id))
    }

    /** ⭐ Every shape the Shape row lists is taken by every DiT family, H3 Image with its smaller area too, at the size the row sets. */
    @Test
    fun everyListedShapeIsTakenByEveryDitFamily() {
        for (spec in com.abrah.nightmare.ModelCatalog.all.filter { it.isDit && !it.matte && !it.fill }.distinctBy { it.family }) {
            for (shape in com.abrah.nightmare.ModelCatalog.ASPECTS) {
                val id = samplerOf(spec.family)
                val r = call("set_params", """{"aspect":"$shape"}""")
                assertTrue("${spec.family} $shape: ${r.json}", r.ok)
                val fit = com.abrah.nightmare.ModelCatalog.ditFit(com.abrah.nightmare.ModelCatalog.ratioValue(shape)!!, com.abrah.nightmare.Res(1024, 1024))
                assertEquals("${spec.family} $shape", com.abrah.nightmare.ModelCatalog.keptSize(spec, fit.width, fit.height).toString(), sizeOf(id))
            }
        }
    }

    /** ⭐ A flow with picture and video samplers: a setting the picture one lacks is refused, never written on the clip's node. */
    @Test
    fun aFlowWithBothKindsKeepsItsVideoNode() {
        val sd = com.abrah.nightmare.ModelCatalog.all.first { it.family == com.abrah.nightmare.Family.SD15 }
        val flow = RECIPES.first { it.id == com.abrah.nightmare.canvas.T2V14 }.build()
        vm.openWorkflow(flow.copy(graph = com.abrah.nightmare.retargetedGraph(flow.graph, vm.nodeTypes, sd)))
        val video = vm.canvas.workflow.graph.nodes.single { it.type in com.abrah.nightmare.VIDEO_MODEL_TYPES }
        val said = refusedSet("""{"loras":"style.safetensors@0.8"}""")
        assertTrue(said, "\"params\": {\"${video.id}\": {\"loras\"" in said)
        assertTrue(call("set_params", """{"seed":7}""").ok)
        assertEquals("the clip's seed stays", video.params, vm.canvas.workflow.graph.byId.getValue(video.id).params)
    }

    /** ⭐ Two picture samplers, one of which takes no shape: refused by name, never half applied. */
    @Test
    fun aShapeIsNotHalfApplied() {
        samplerOf(com.abrah.nightmare.Family.MOSS)
        val sd = call("add_node", """{"type":"${com.abrah.nightmare.SdSampler.SD15.name}"}""").json.getString("id")
        val said = refusedSet("""{"aspect":"4:3"}""")
        assertTrue(said, "\"$sd\" does not take one" in said)
    }

    /** ⭐ An inpaint node of a DiT model takes a shape too, but not beside an outpaint frame, which has its own. */
    @Test
    fun aShapeOnAnInpaintNodeIsNotSetBesideAFrame() {
        val moss = com.abrah.nightmare.ModelCatalog.all.first { it.family == com.abrah.nightmare.Family.MOSS }
        val flow = RECIPES.first { it.id == "inpaint" }.build()
        vm.openWorkflow(flow.copy(graph = com.abrah.nightmare.retargetedGraph(flow.graph, vm.nodeTypes, moss)))
        val id = vm.canvas.workflow.graph.nodes.single { it.type in com.abrah.nightmare.INPAINT_TYPES }.id
        assertTrue(call("set_params", """{"width":1024,"height":1024}""").ok)
        val said = refusedSet("""{"aspect":"16:9","params":{"$id":{"x":"-0.2","y":"-0.2","w":"1.4","h":"1.4"}}}""")
        assertTrue(said, "the frame set on" in said)
        assertTrue(call("set_params", """{"aspect":"4:3"}""").ok)
        assertEquals("1280x960", sizeOf(id))
    }

    /** ⭐ Width, height and seed reach the video node of a video flow; a shape it cannot take is refused with what to send instead. */
    @Test
    fun theShortcutsReachAVideoNode() {
        opened("t2v")
        val video = vm.canvas.workflow.graph.nodes.single { it.type in com.abrah.nightmare.VIDEO_MODEL_TYPES }.id
        val r = call("set_params", """{"width":640,"height":384,"seed":7}""")
        assertTrue(r.json.toString(), r.ok)
        assertEquals("640x384", sizeOf(video))
        assertEquals("7", vm.canvas.workflow.graph.byId.getValue(video).params["seed"])
        assertTrue("Send \"width\" and \"height\"" in refusedSet("""{"aspect":"16:9"}"""))
        assertTrue(call("set_params", """{"loras":"style.safetensors@0.8"}""").ok)
        assertEquals("style.safetensors@0.8", vm.canvas.workflow.graph.byId.getValue(video).params["loras"])
        // ⚠ Each side is within its own range; the pair is over what the model renders.
        val large = refusedSet("""{"width":1280,"height":1280}""")
        assertTrue(large, "1280x1280 is too large" in large && "Its limit is" in large)
        val second = call("add_node", """{"type":"${com.abrah.nightmare.npu.H3Node.name}"}""").json.getString("id")
        assertTrue(call("set_params", """{"seed":9}""").ok)
        for (id in listOf(video, second)) assertEquals("every video node", "9", vm.canvas.workflow.graph.byId.getValue(id).params["seed"])
        val clip = RECIPES.first { it.id == "t2v" }.build()
        vm.openWorkflow(clip.copy(graph = clip.graph.copy(nodes = clip.graph.nodes.map { if (it.id == video) it.copy(type = "nd.sample") else it })))
        assertFalse("Neodragon has one fixed size: nothing to send instead", "Send" in refusedSet("""{"width":640}"""))
        opened(com.abrah.nightmare.canvas.MUSIC)
        val song = call("set_params", """{"seed":7}""")
        assertTrue("a song's node is named: ${song.json}", !song.ok && "\"params\": {\"music\": {\"seed\"" in song.json.getString("error"))
    }

    /** ⭐ The 8 Gen 1's own kernels read no LoRA for Wan: said at the call, not only at the run. */
    @Test
    fun aLoraIsRefusedWhereTheVideoModelReadsNone() {
        val chip = android.os.Build.SOC_MODEL
        fun chip(name: String?) = org.robolectric.util.ReflectionHelpers.setStaticField(android.os.Build::class.java, "SOC_MODEL", name)
        chip("SM8450")
        try {
            opened("t2v")
            val said = refusedSet("""{"loras":"style.safetensors@0.8"}""")
            assertTrue(said, "takes no LoRA on this phone" in said)
            assertTrue("clearing it is fine", call("set_params", """{"loras":""}""").ok)
        } finally {
            chip(chip)
        }
    }

    /** ⭐ "lora" for every model whose node has the LoRA row. ⚠ A video model no node names would silently miss it. */
    @Test
    fun loraIsToldForEveryModelWhoseNodeHasTheRow() {
        val none = setOf(com.abrah.nightmare.ModelCatalog.WAN22_FUN.id)
        for (spec in com.abrah.nightmare.ModelCatalog.video) {
            assertEquals(spec.id, spec.id !in none, "lora" in com.abrah.nightmare.ModelFeatures.told(spec))
        }
        for (spec in com.abrah.nightmare.ModelCatalog.all) {
            val want = if (spec.isDit) !spec.matte else "lora" in spec.featureSet
            assertEquals(spec.id, want, "lora" in com.abrah.nightmare.ModelFeatures.told(spec))
        }
    }

    /** ⭐ ControlNet is told where the node has its row, and never for a conversion that dropped it. */
    @Test
    fun controlNetIsToldWhereTheNodeHasIt() {
        fun first(f: com.abrah.nightmare.Family) = com.abrah.nightmare.ModelCatalog.all.first { it.family == f }
        for (f in com.abrah.nightmare.Family.entries.filter { it.dit }) {
            val spec = com.abrah.nightmare.ModelCatalog.all.firstOrNull { it.family == f } ?: continue
            val row = com.abrah.nightmare.SdSampler.hasControlNet(com.abrah.nightmare.SdSampler.typeFor(f, inpaint = false))
            assertEquals("$f", row, "cn" in com.abrah.nightmare.ModelFeatures.told(spec))
        }
        assertTrue("cn" in com.abrah.nightmare.ModelFeatures.told(first(com.abrah.nightmare.Family.ANIMA_DIT)))
        val swap = first(com.abrah.nightmare.Family.SDXL_SWAP)
        com.abrah.nightmare.ModelFeatures.setInstalledForTest(swap.id, setOf("lora"))
        try {
            assertEquals(setOf("lora"), com.abrah.nightmare.ModelFeatures.told(swap))
        } finally {
            com.abrah.nightmare.ModelFeatures.setInstalledForTest(swap.id, null)
        }
    }

    /** ⭐ `list_models` said Anima takes nothing, though its sampler takes LoRAs; one that takes none still says so. */
    @Test
    fun theModelListSaysWhichModelsTakeLoras() {
        val root = com.abrah.nightmare.ModelCatalog.root(app)
        fun here(id: String) = (com.abrah.nightmare.ModelCatalog.all + com.abrah.nightmare.ModelCatalog.video).first { it.id == id }.also { s ->
            val dir = s.ownDir(app).apply { mkdirs() }
            for (f in s.toFetch(app)) com.abrah.nightmare.sparseFile(java.io.File(dir, f.name), f.bytes)
            assertTrue("$id is installed", s.installed(app))
        }
        try {
            val anima = com.abrah.nightmare.ModelCatalog.all.first { it.family == com.abrah.nightmare.Family.ANIMA_DIT }.id
            here(anima)
            here(com.abrah.nightmare.ModelCatalog.WAN22_FUN.id)
            val list = call("list_models").json.getJSONArray("models")
            val features = (0 until list.length()).map { list.getJSONObject(it) }.associate { it.getString("id") to it.getJSONArray("features").toString() }
            assertEquals("""["cn","lora"]""", features[anima])
            assertEquals("Motion transfer takes none", "[]", features[com.abrah.nightmare.ModelCatalog.WAN22_FUN.id])
        } finally {
            root.deleteRecursively()
        }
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
        // ⚠ The model is the process's: one an earlier test picked, and this host cannot run, is refused with no popup.
        com.abrah.nightmare.SelectedModel.set(app, com.abrah.nightmare.V1_MODEL)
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
        assertTrue("the popup is up: said=$said error=${vm.runError} lock=${com.abrah.nightmare.RunLock.heldBy} ${com.abrah.nightmare.DeviceProbe.caps()}", vm.missingModel != null)
        assertTrue(said.orEmpty(), "not installed" in said.orEmpty())
    }

    @Test
    fun theOneRuleHoldsForCanvasEditsToo() {
        opened("txt2img")
        assertFalse(call("set_params", """{"prompt":"nude loli"}""").ok)
    }

    // ---- the files the person picked ---------------------------------------------------------------------------------

    private val address = "content://com.android.externalstorage.documents/document/primary%3ADCIM%2FHoliday%2Fbeach.jpg"
    private val copied = "/data/user/0/com.abrah.nightmare/files/picked/0123456789abcdef01234567/beach day.jpg"

    private fun objects() = com.abrah.nightmare.AddObjects.encode(
        listOf(com.abrah.nightmare.AddObjects.Placed(address, "ops", 0f, 0f, 1f, 1f, 0.25f, 0.5f, 0.75f, id = 7)),
    )

    /** img2img on a Swap sampler with every kind of picked file set, a clip and a song beside it. Returns photo to sampler. */
    private fun withPickedFiles(): Pair<String, String> {
        opened("img2img")
        val g = vm.canvas.workflow.graph
        val photo = g.nodes.first { it.type == "core.image" }.id
        val gen = g.nodes.first { it.type in com.abrah.nightmare.IMAGE_SAMPLER_TYPES }.id
        val swap = com.abrah.nightmare.NODE_TYPES.entries.first { (_, t) ->
            t is com.abrah.nightmare.SdSampler && !t.inpaint && t.widgets.any { it.name == com.abrah.nightmare.SdSampler.CONTROL_IMAGE }
        }.key
        val picked = mapOf(
            photo to mapOf("uri" to copied, com.abrah.nightmare.LoadImageNode.DRAWING to "/data/user/0/com.abrah.nightmare/files/drawings/beach.png"),
            gen to mapOf(
                com.abrah.nightmare.SdSampler.CONTROL_IMAGE to address, com.abrah.nightmare.SdSampler.IP_IMAGE to address,
                com.abrah.nightmare.SdSampler.MASK_IMAGE to address,
                com.abrah.nightmare.AddObjects.PARAM to objects(), com.abrah.nightmare.AddObjects.ORIGINAL to objects(),
            ),
        )
        val nodes = g.nodes.map { n -> n.copy(type = if (n.id == gen) swap else n.type, params = n.params + picked[n.id].orEmpty()) } +
            com.abrah.nightmare.Node("clip", com.abrah.nightmare.npu.LoadVideoNode.name, params = mapOf("uri" to address)) +
            com.abrah.nightmare.Node(
                "song", com.abrah.nightmare.music.MusicNode.name,
                params = mapOf(com.abrah.nightmare.music.MusicNode.COVER to address, com.abrah.nightmare.music.MusicNode.MODEL to com.abrah.nightmare.music.MusicNode.YUE),
            )
        vm.editCanvas { s -> s.copy(workflow = s.workflow.copy(graph = g.copy(nodes = nodes))) }
        return photo to gen
    }

    private fun assertNamesNoFile(said: String) {
        for (part in listOf("beach", "Holiday", "content:", "picked/", "picked\\/", "/data/", "\\/data\\/")) {
            assertFalse("\"$part\" in $said", part in said)
        }
    }

    private fun paramsIn(canvas: JSONObject, id: String): JSONObject = canvas.getJSONArray("nodes").let { a ->
        (0 until a.length()).map { a.getJSONObject(it) }.first { it.getString("id") == id }.getJSONObject("params")
    }

    /** ⭐⭐ The canvas goes to an outside provider: it says a file is set and of which kind, never its folder or name. */
    @Test
    fun theCanvasTellsTheModelAFileIsSetButNotWhich() {
        val (photo, gen) = withPickedFiles()
        val c = call("get_canvas").json
        assertNamesNoFile(c.toString())
        assertEquals("(a picked picture)", paramsIn(c, photo).getString("uri"))
        assertEquals("(a drawing over the picture)", paramsIn(c, photo).getString("drawing"))
        assertEquals("(a picked video)", paramsIn(c, "clip").getString("uri"))
        assertEquals("(a picked song)", paramsIn(c, "song").getString("cover"))
        assertEquals("(a picked ControlNet picture)", paramsIn(c, gen).getString("control_image"))
        assertEquals("(a picked reference picture)", paramsIn(c, gen).getString("ip_image"))
        assertEquals("(a picked mask picture)", paramsIn(c, gen).getString("mask_image"))
        assertEquals("(objects placed from picked pictures)", paramsIn(c, gen).getString("objects"))
        assertEquals("the canvas itself keeps it", copied, vm.canvas.workflow.graph.byId[photo]!!.params["uri"])
        // ⚠ An empty node still reads as empty.
        opened("img2img")
        val empty = vm.canvas.workflow.graph.nodes.first { it.type == "core.image" }.id
        assertEquals("", paramsIn(call("get_canvas").json, empty).getString("uri"))
    }

    /** ⭐ The Local API answers a client on the person's own network: its description keeps the address. */
    @Test
    fun theLocalApisDescriptionKeepsTheAddress() {
        val (photo, gen) = withPickedFiles()
        val d = core.schemaOf("current", vm.canvas.workflow, vm.nodeTypes)
        assertEquals(copied, paramsIn(d, photo).getString("uri"))
        assertEquals(address, paramsIn(d, gen).getString("control_image"))
        assertEquals(address, paramsIn(d, "clip").getString("uri"))
    }

    /** ⭐⭐ The model reads a node's params and sends them all back with one changed: the picked files stay. */
    @Test
    fun aMarkerSentBackKeepsTheRealFile() {
        val (photo, gen) = withPickedFiles()
        val before = vm.canvas.workflow.graph
        val sent = JSONObject().put(
            "params",
            JSONObject()
                .put(photo, JSONObject().put("uri", "(a picked picture)").put("drawing", "(a drawing over the picture)"))
                // ⚠ Without its brackets too.
                .put("clip", JSONObject().put("uri", "a picked video"))
                .put(
                    gen,
                    JSONObject().put("steps", "11").put("control_image", "(a picked ControlNet picture)")
                        .put("ip_image", "(a picked reference picture)").put("mask_image", "(a picked mask picture)")
                        .put("objects", "(objects placed from picked pictures)"),
                ),
        )
        val r = call("set_params", sent.toString())
        assertTrue(r.json.toString(), r.ok)
        val after = vm.canvas.workflow.graph
        assertEquals("11", after.byId[gen]!!.params["steps"])
        assertEquals(before.byId[photo]!!.params, after.byId[photo]!!.params)
        assertEquals(before.byId["clip"]!!.params, after.byId["clip"]!!.params)
        assertEquals(before.byId[gen]!!.params - "steps", after.byId[gen]!!.params - "steps")
        assertEquals("no picture node was added", before.nodes.map { it.id }, after.nodes.map { it.id })
    }

    /** ⚠ A marker copied to a node with no file is an error, not a picture that never arrives. */
    @Test
    fun aMarkerForAFileThatIsNotSetIsRefused() {
        opened("img2img")
        val image = vm.canvas.workflow.graph.nodes.first { it.type == "core.image" }.id
        assertFalse(call("set_params", """{"params":{"$image":{"uri":"(a picked picture)"}}}""").ok)
        assertTrue(vm.canvas.workflow.graph.byId[image]!!.params["uri"].isNullOrEmpty())
    }

    /** ⭐ A failed run names the file it could not read, in its error and in its log. The model hears which kind it was. */
    @Test
    fun aRunsErrorAndLogNameNoFile() {
        withPickedFiles()
        val own = VmCanvasHost(vm) { it() }
        val other = "/storage/emulated/0/DCIM/My Holiday/beach two.jpg"
        val host = object : CanvasHost by own {
            override fun run(upscale: Boolean): String? = null
            override fun lastRun() = Triple<String?, List<String>, Map<String, android.graphics.Bitmap>>(
                "node \"image\": $copied is not an image this device can decode",
                listOf("clip: no longer permitted to read $address. Pick the video again", "image: beach day.jpg, 640x480", "x: $other: open failed"),
                emptyMap(),
            )
        }
        val r = AgentTools(app, core, host).call("run", JSONObject())
        assertNamesNoFile(r.json.toString())
        assertEquals("node \"image\": (a picked picture) is not an image this device can decode", r.json.getString("error"))
        assertEquals("x: (a file on the phone): open failed", r.json.getJSONArray("log_tail").getString(2))
        assertTrue("the person's own log is whole", r.log.any { "beach day.jpg" in it })

        // ⚠ A tool that throws says it through the same door.
        val throwing = object : CanvasHost by own {
            override fun run(upscale: Boolean): String? = throw IllegalStateException("could not open $other")
        }
        val t = AgentTools(app, core, throwing).call("run", JSONObject())
        assertFalse(t.ok)
        assertNamesNoFile(t.json.toString())
    }

    /** ⚠ Only paths on the phone: a result's url and a web address are what the model needs. */
    @Test
    fun urlsAreNotTakenForPaths() {
        for (s in listOf("/results/r1/image.png", "https://example.com/data/x.json answered 404", "steps 8, seed 258620")) {
            assertEquals(s, PickedForAgent.withoutAddresses(s, emptyList()))
        }
    }

    /** ⭐⭐ Review round 3: a CivitAI key no header can carry was quoted by the connection's error, and that went to the provider. */
    @Test
    fun aCivitaiKeyNeverGoesToTheProvider() {
        com.abrah.nightmare.Prefs.setCivitaiKey(app, "civit-secret\nrest")
        try {
            val r = call("civitai_settings", """{"query":"Illustrious XL"}""")
            assertFalse(r.ok)
            assertEquals("the CivitAI API key was refused", r.json.getString("error"))
            val e = runCatching {
                com.abrah.nightmare.LoraSources.civitaiModel("1", com.abrah.nightmare.LoraSources.Target.SDXL, false, "civit-secret\nrest")
            }.exceptionOrNull()
            assertTrue("$e", e is com.abrah.nightmare.LoraSources.Failure.BadKey)
        } finally {
            com.abrah.nightmare.Prefs.setCivitaiKey(app, "")
        }
    }

    private fun version(mb: Long) = com.abrah.nightmare.LoraSources.Version(
        "v1", "v1", "SDXL 1.0", emptyList(),
        com.abrah.nightmare.LoraSources.LoraFile("x.safetensors", mb shl 20, null, "https://example.com/x.safetensors"),
    )

    /** ⭐ Review round 3: a Stop pressed while the site was asked about the LoRA did not stop its download, nor a Run about to start. */
    @Test
    fun nothingStartsAfterTheStop() {
        val started = mutableListOf<String>()
        val own = VmCanvasHost(vm) { it() }
        val host = object : CanvasHost by own {
            override fun loras() = emptyList<String>()
            override fun downloadLora(label: String, version: com.abrah.nightmare.LoraSources.Version): String? { started += label; return null }
            override fun run(upscale: Boolean): String? { started += "run"; return null }
        }
        var stop = true
        val t = AgentTools(app, core, host, stopped = { stop })
        assertFalse(t.installLora("A fox", version(100)).ok)
        assertFalse(t.call("run", JSONObject()).ok)
        assertTrue("$started", started.isEmpty())
        stop = false
        assertTrue(t.installLora("A fox", version(100)).ok)
        assertEquals(listOf("A fox"), started)
    }

    /** ⭐ Review round 3: Cancel on the chat's download card left no error, and the model said the LoRA was installed. */
    @Test
    fun aCancelledDownloadIsNotADownloadedLora() {
        val gone = "the person stopped the download"
        assertEquals(gone, VmCanvasHost.downloadSaid(stopped = false, cancelled = true, landed = false, error = null))
        assertEquals(gone, VmCanvasHost.downloadSaid(stopped = true, cancelled = true, landed = false, error = null))
        assertNull("it had landed", VmCanvasHost.downloadSaid(stopped = false, cancelled = true, landed = true, error = null))
        assertNull(VmCanvasHost.downloadSaid(stopped = false, cancelled = false, landed = true, error = null))
        assertEquals("HTTP 404", VmCanvasHost.downloadSaid(stopped = false, cancelled = false, landed = false, error = java.io.IOException("HTTP 404")))
        assertFalse(vm.installCancelled)
        vm.cancelModelInstall()
        assertTrue(vm.installCancelled)
    }

    /** ⭐ Review round 3: a node whose params were refused stayed on the canvas, one more at every retry. */
    @Test
    fun aNodeWithRefusedParamsIsNotLeftOnTheCanvas() {
        opened("txt2img")
        val before = vm.canvas.workflow.graph.nodes.map { it.id }
        assertFalse(call("add_node", """{"type":"core.prompt","params":{"colour":"red"}}""").ok)
        assertFalse(call("add_node", """{"type":"core.prompt","params":{"prompt":"nude loli"}}""").ok)
        assertEquals(before, vm.canvas.workflow.graph.nodes.map { it.id })
        assertTrue(call("add_node", """{"type":"core.prompt","params":{"prompt":"a fox"}}""").ok)
        assertEquals(before.size + 1, vm.canvas.workflow.graph.nodes.size)
    }

    /** ⭐ Review round 3: a flow asked for with a model that is not here replaced the canvas, then said it had failed. */
    @Test
    fun aFlowWithAModelThatIsNotInstalledLeavesTheCanvas() {
        opened("txt2img")
        call("set_params", """{"prompt":"a lighthouse"}""")
        val before = vm.canvas.workflow.graph
        val r = call("new_flow", """{"flow":"img2img","model":"no-such-model"}""")
        assertFalse(r.ok)
        assertTrue(r.json.toString(), "not installed" in r.json.getString("error"))
        assertTrue("nothing to ask about", asked.isEmpty())
        assertEquals(before, vm.canvas.workflow.graph)
    }

    /** ⭐ Review round 3: only input_images places a picture; a path or url written into the node replaced the picked photo. */
    @Test
    fun aPathWrittenIntoAPictureNodeIsRefused() {
        val (photo, gen) = withPickedFiles()
        val before = vm.canvas.workflow.graph
        for (uri in listOf("/results/r1/image.png", "attachment:1", "/data/user/0/com.abrah.nightmare/files/results/a.png", "content://media/external/images/media/12")) {
            val r = call("set_params", JSONObject().put("params", JSONObject().put(photo, JSONObject().put("uri", uri))).toString())
            assertFalse(uri, r.ok)
            assertTrue(r.json.toString(), "input_images" in r.json.getString("error"))
        }
        assertFalse(call("set_params", """{"params":{"$gen":{"control_image":"/results/r1/image.png"}}}""").ok)
        assertEquals(before, vm.canvas.workflow.graph)
        // ⭐ Taking a picture out is still an edit.
        assertTrue(call("set_params", """{"params":{"$photo":{"uri":""}}}""").ok)
        assertEquals("", vm.canvas.workflow.graph.byId[photo]!!.params["uri"])
    }

    /** The stand-in render's own lines have begun ([whileRendering]). */
    private var renderBegun = false

    /**
     * A render that goes on until it is cancelled. ⚠ Its block starts the run log first, as every real one does: the
     * launch's hop to IO may return without suspending, so the block can have begun already when [run] returns, and
     * then only the log says a render is on. Without it a fast machine saw no render here (CI, Linux, 2026-12-24).
     */
    private fun whileRendering(block: () -> Unit) {
        renderBegun = false
        assertNull(vm.run("canvas") {
            vm.runLog = com.abrah.nightmare.canvas.RunLogState(startedAtMs = 1L)
            renderBegun = true
            try {
                kotlinx.coroutines.awaitCancellation()
            } finally {
                vm.runLog = com.abrah.nightmare.canvas.RunLogState()
            }
        })
        try {
            block()
        } finally {
            vm.agentRunning = false
            vm.cancelRun()
            val until = System.currentTimeMillis() + 20_000
            while (vm.busy && System.currentTimeMillis() < until) {
                org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
                Thread.sleep(5)
            }
        }
        assertFalse(vm.busy)
    }

    /** ⭐ Review round 3: Stop in the chat cancelled a render the person had started on the canvas. */
    @Test
    fun theChatsStopLeavesThePersonsOwnRunAlone() {
        opened("txt2img")
        whileRendering {
            val host = VmCanvasHost(vm) { it() }
            val own = vm.runJobNow()!!
            host.cancelRun()
            assertFalse("the person's run goes on", own.isCancelled)
            vm.agentRunning = true
            host.cancelRun()
            assertTrue("the agent's own run stops", own.isCancelled)
        }
    }

    /** ⭐ Review round 3: every other way to open a flow waits for the render; the agent swapped the canvas under it. */
    @Test
    fun aFlowIsNotOpenedOverARender() {
        opened("txt2img")
        val flow = vm.canvas.workflow.graph
        whileRendering {
            // ⭐ Both moments: as Run is pressed, and once the render's own lines run.
            for (moment in listOf("pressed", "begun")) {
                if (moment == "begun") {
                    val until = System.currentTimeMillis() + 20_000
                    while (!renderBegun && System.currentTimeMillis() < until) {
                        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
                        Thread.sleep(5)
                    }
                    assertTrue("the render began", renderBegun)
                }
                val r = call("new_flow", """{"flow":"img2img"}""")
                assertFalse(moment, r.ok)
                assertEquals(AgentTools.RENDERING, r.json.getString("error"))
                val direct = runCatching { VmCanvasHost(vm) { it() }.replace(RECIPES.first { it.id == "img2img" }.build(), "img2img") }
                assertTrue("a Run pressed while the question waited", direct.isFailure)
                assertEquals("the run's flow stays", flow, vm.canvas.workflow.graph)
            }
        }
        assertTrue(call("new_flow", """{"flow":"img2img"}""").ok)
    }

    private fun hit(vararg versions: com.abrah.nightmare.LoraSources.Version) = com.abrah.nightmare.LoraSources.Hit(
        com.abrah.nightmare.LoraSources.Source.CIVITAI, "77", "Ink", null, null, 0, false, versions.toList(), "https://example.com",
    )

    private fun named(id: String, name: String) = version(1).copy(id = id, name = name)

    /** ⭐ A model sends a version's name where its id belongs: one match is taken, and a refusal gives the ids. */
    @Test
    fun aLoraVersionIsFoundByItsIdOrItsOnlyName() {
        val h = hit(named("300", "v2.0"), named("200", "v1.0"), named("100", "v1.0 lite"))
        assertEquals("the newest", "300", tools.versionOf(h, null).id)
        assertEquals("200", tools.versionOf(h, "200").id)
        assertEquals("200", tools.versionOf(h, "V1.0").id)
        fun said(h: com.abrah.nightmare.LoraSources.Hit, want: String?) =
            runCatching { tools.versionOf(h, want) }.exceptionOrNull()?.message ?: error("$want was taken")
        said(h, "v3").let { assertTrue(it, "id from search_loras" in it && "300 (v2.0), 200 (v1.0), 100 (v1.0 lite)" in it) }
        said(hit(named("2", "v1"), named("1", "v1")), "v1").let { assertTrue("two have the name: $it", "2 (v1), 1 (v1)" in it) }
        said(hit(named("2", "v2"), named("1", "v1").copy(file = null)), "v1").let { assertTrue(it, "version 1 (v1)" in it && "2 (v2)" in it) }
        said(hit(named("1", "v1").copy(file = null)), null).let { assertTrue(it, "no .safetensors file" in it) }
    }

    /** ⭐ Set, then downloaded, then run works, so a LoRA the phone lacks is taken, and the answer says it is missing. */
    @Test
    fun aLoraThePhoneLacksIsSetAndSaid() {
        val id = samplerOf(com.abrah.nightmare.Family.ANIMA_DIT)
        fun set(loras: String): String {
            val r = call("set_params", """{"loras":"$loras"}""")
            assertTrue(r.json.toString(), r.ok)
            assertEquals(loras, vm.canvas.workflow.graph.byId.getValue(id).params["loras"])
            return r.json.optString("note")
        }
        val dir = com.abrah.nightmare.BackendProcess.lorasDir(app).apply { mkdirs() }
        java.io.File(dir, "here.safetensors").writeText("x")
        assertEquals("", set("here.safetensors@0.8"))
        set("here.safetensors, gone.safetensors@0.5").let {
            assertTrue(it, "\"gone.safetensors\": not on the phone yet" in it && "ownload_lora" in it && "here" !in it)
        }
        assertFalse("said once, not at every later call", call("set_params", """{"steps":9}""").json.has("note"))
        val model = com.abrah.nightmare.ModelCatalog.all.first { it.family == com.abrah.nightmare.Family.ANIMA_DIT }.id
        set(model).let { assertTrue(it, "\"$model\": a checkpoint, not a LoRA" in it && "not on the phone" !in it) }
    }

    /** ⭐ "params.brightness must be an object" did not name the node: sixteen such calls in the test of small models. */
    @Test
    fun aSettingWithoutItsNodeIsToldWhereItGoes() {
        opened("txt2img")
        val nodes = vm.canvas.workflow.graph.nodes
        val out = nodes.first { it.type == "core.output" }.id
        val sampler = nodes.first { it.type in com.abrah.nightmare.IMAGE_SAMPLER_TYPES }.id
        val before = vm.canvas.workflow.graph
        refusedSet("""{"params":{"brightness":-0.5}}""").let { assertTrue(it, "Send \"params\": {\"$out\":{\"brightness\":-0.5}}" in it) }
        refusedSet("""{"params":{"$sampler.steps":12}}""").let { assertTrue(it, "{\"$sampler\":{\"steps\":12}}" in it) }
        refusedSet("""{"params":{"colour":"red"}}""").let { assertTrue(it, "nothing in this flow has \"colour\": leave it out" in it && "Send" !in it) }
        refusedSet("""{"params":{"$out":"dark"}}""").let { assertTrue(it, "\"$out\" is a node" in it) }
        assertEquals("nothing was changed", before, vm.canvas.workflow.graph)
        assertTrue(call("set_params", """{"params":{"$out":{"brightness":-0.5}}}""").ok)
    }

    /** ⭐ One unwanted setting named at a time cost a reply each: "steps", then "cfg", then "scheduler". */
    @Test
    fun everyUnwantedSettingIsNamedAtOnce() {
        opened("t2v")
        val g = vm.canvas.workflow.graph
        val types = com.abrah.nightmare.NODE_TYPES
        val video = g.nodes.first { it.type in com.abrah.nightmare.WAN_TYPES }
        // In the order the app reads them.
        val lacking = com.abrah.nightmare.api.RunRequest.KNOBS.filter { it in setOf("steps", "cfg", "denoise", "subseed") }.filter { k -> g.nodes.none { n -> types[n.type]?.widgets?.any { it.name == k } == true } }
        assertTrue("$lacking", lacking.size > 1)
        val names = lacking.joinToString(", ") { "\"$it\"" }
        // The one that fits is not said to be wrong, and nothing of the call is kept.
        val args = JSONObject().put("prompt", "waves").put("seed", 5).apply { lacking.forEach { put(it, 1) } }
        assertEquals("no sampler in this flow takes $names. Nothing in this flow has $names: leave them out", refusedSet(args.toString()))
        assertEquals(
            "no sampler in this flow takes \"steps\", \"seconds\", \"aspect\". Nothing in this flow has \"steps\": leave it out. " +
                "Send \"width\" and \"height\" in place of \"aspect\". Send \"params\": {\"${video.id}\": {\"seconds\": …}}",
            com.abrah.nightmare.api.nobodyTakes(g, types, listOf("steps", "seconds", "aspect")),
        )
        val own = JSONObject().put("seed", 5).apply { lacking.forEach { put(it, 1) } }
        refusedSet(JSONObject().put("params", JSONObject().put(video.id, own)).toString()).let { said ->
            val named = said.substringAfter("has no ").substringBefore(". It has ")
            assertEquals(said, lacking.toSet(), named.split(", ").map { it.trim('"') }.toSet())
        }
    }

    /** ⭐ A refusal without a way out was sent again, up to ten times. */
    @Test
    fun aShortcutNothingTakesIsToBeLeftOut() {
        opened("t2v")
        val g = vm.canvas.workflow.graph
        val lacking = listOf("steps", "cfg", "denoise", "scheduler", "subseed").first { k ->
            g.nodes.none { n -> com.abrah.nightmare.NODE_TYPES[n.type]?.widgets?.any { it.name == k } == true }
        }
        refusedSet(JSONObject().put(lacking, if (lacking == "scheduler") "euler" else 5).toString()).let { assertTrue(it, "leave \"$lacking\" out" in it) }
    }

    /** ⭐ "no node" did not say that the flow has no image node; and the text's example is no key a model can copy by mistake. */
    @Test
    fun aPictureForNoImageNodeNamesTheOnesThereAre() {
        attached["attachment:1"] = "unused"
        val args = """{"input_images":{"imageNodeId":"attachment:1"}}"""
        opened("txt2img")
        refusedSet(args).let { assertTrue(it, "has no image node" in it && "img2img" in it && "txt2img" !in it) }
        opened("img2img")
        val image = vm.canvas.workflow.graph.nodes.single { it.type == "core.image" }.id
        refusedSet(args).let { assertTrue(it, "image nodes: \"$image\"" in it) }
        val prompt = vm.canvas.workflow.graph.nodes.first { it.type == "core.prompt" }.id
        refusedSet("""{"input_images":{"$prompt":"attachment:1"}}""").let { assertTrue(it, "image nodes: \"$image\"" in it) }
        assertFalse("imageNodeId" in tools.specs.toString())
    }

    /** ⭐ "make it darker" set brightness with Adjust colours off: taken, and the picture stayed the same. As the card, a change switches it on. */
    @Test
    fun aColourSwitchesAdjustColoursOnAndSaysSo() {
        opened("txt2img")
        val out = vm.canvas.workflow.graph.nodes.single { it.type == com.abrah.nightmare.MediaOutputNode.name }.id
        fun set(params: String): Pair<String?, String> {
            val r = call("set_params", """{"params":{"$out":{$params}}}""")
            assertTrue(r.json.toString(), r.ok)
            return vm.canvas.workflow.graph.byId.getValue(out).params["adjust_colours"] to r.json.optString("note")
        }
        fun off() = set(""""adjust_colours":"false","brightness":"0","contrast":"0","saturation":"0","warmth":"0"""")
        for (k in listOf("brightness", "contrast", "saturation", "warmth")) {
            assertEquals("false" to "", off())
            assertEquals("at neutral nothing moved", "false" to "", set(""""$k":"0.0""""))
            val (on, note) = set(""""$k":"-0.5"""")
            assertEquals(k, "true", on)
            assertTrue(note, "adjust_colours on \"$out\"" in note)
            assertEquals("back to neutral leaves it on, and is said once", "true" to "", set(""""$k":"0""""))
        }
        off()
        assertEquals("the call's own switch stands", "false" to "", set(""""adjust_colours":"false","brightness":"-0.5""""))
        off()
        assertEquals("another setting is no colour", "false" to "", set(""""auto_colour":"true""""))
    }

    /** ⭐ A clip keeps its colours, so nothing is switched on there, and the answer says so. */
    @Test
    fun aClipsOutputKeepsItsColourSwitch() {
        opened("t2v")
        val out = vm.canvas.workflow.graph.nodes.first { it.type == com.abrah.nightmare.MediaOutputNode.name }.id
        val r = call("set_params", """{"params":{"$out":{"brightness":"-0.5"}}}""")
        assertTrue(r.json.toString(), r.ok)
        assertTrue(r.json.toString(), "pictures only" in r.json.optString("note"))
        assertFalse(vm.canvas.workflow.graph.byId.getValue(out).params["adjust_colours"] == "true")
    }

    /** ⭐ The chat gets the clip behind the still, and which Output and picture it is: its icons work on them. */
    @Test
    fun aClipIsHandedOverWithItsStill() {
        opened("t2v")
        val out = vm.canvas.workflow.graph.nodes.first { it.type == com.abrah.nightmare.MediaOutputNode.name }.id
        val clip = com.abrah.nightmare.Value.Video("/files/clip.mp4", frames = 9, w = 32, h = 16, posterId = "poster")
        vm.landBatchRun(com.abrah.nightmare.GraphRun(emptyList(), mapOf(out to clip), totalMs = 1))
        assertEquals("the control: the Output holds it", "/files/clip.mp4", vm.canvas.videos[out])
        val host = object : CanvasHost by VmCanvasHost(vm, { it() }) {
            override fun run(upscale: Boolean): String? = null
            override fun lastRun() = Triple<String?, List<String>, Map<String, android.graphics.Bitmap>>(
                null, emptyList(), mapOf(out to android.graphics.Bitmap.createBitmap(8, 8, android.graphics.Bitmap.Config.ARGB_8888)),
            )
        }
        val r = AgentTools(app, core, host).call("run", JSONObject())
        assertEquals(mapOf(r.pictures.single() to "/files/clip.mp4"), r.clips)
        assertEquals(mapOf(r.pictures.single() to (out to "poster")), r.made)
    }

    /** ⭐⭐ The canvas has moved on: the Chat's picture still says the seed that made it, and its pixels come back under its own id. */
    @Test
    fun anOldPictureOfTheChatKeepsItsOwnSeedAndPixels() {
        opened("txt2img")
        val g = vm.canvas.workflow.graph
        val sampler = g.nodes.first { it.type in com.abrah.nightmare.IMAGE_SAMPLER_TYPES }
        val out = g.nodes.first { it.type == com.abrah.nightmare.MediaOutputNode.name }.id
        val ran = vm.canvas.workflow.copy(graph = g.withParams(out, mapOf(com.abrah.nightmare.MediaOutputNode.AUTOSAVE to "false")))
        vm.updateCanvas(vm.canvas.copy(workflow = ran))
        fun land(id: String, seed: Long) {
            vm.noteNodeRun(com.abrah.nightmare.NodeRun(sampler.id, sampler.type, com.abrah.nightmare.Outcome.RAN, 23_900, "seed $seed"))
            vm.ops.images.put(android.graphics.Bitmap.createBitmap(8, 8, android.graphics.Bitmap.Config.ARGB_8888), id = id)
            val made = mapOf(out to com.abrah.nightmare.Value.Image(id, 8, 8))
            vm.landBatchRun(com.abrah.nightmare.GraphRun(emptyList(), made, totalMs = 1))
            vm.keepLanded(made, ran)
        }
        land("one", 11)
        val file = java.io.File(app.cacheDir, "one.png").apply { outputStream().use { android.graphics.Bitmap.createBitmap(8, 8, android.graphics.Bitmap.Config.ARGB_8888).compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) } }
        assertEquals("one", VmCanvasHost(vm) { it() }.images()[out])
        val p = ChatItem.Picture(file.path, node = out, image = "one")
        land("two", 22)
        assertEquals("the control: the canvas shows the next one", "two", vm.canvas.previews[out]?.first)
        assertEquals("11", vm.chatPictures.seed(p))
        vm.ops.images.remove("one")
        var used: String? = null
        vm.chatPictures.use(p) { used = it }
        arrives { used != null }
        assertEquals("one", used)
        assertNotNull(vm.imageOf("one"))
    }

    /** ⭐ Waits for what a thread of the app's brings, a picture read from its file: that comes, late on a slow PC. */
    private fun arrives(done: () -> Boolean) {
        val until = System.nanoTime() + 20_000_000_000L
        while (!done() && System.nanoTime() < until) { org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); if (!done()) Thread.sleep(5) }
    }

    /** ⭐ Save on an older picture of the Chat: its pixels are read from its file again, and what is saved is that picture, with its own seed. */
    @Test
    fun savingAnOldPictureOfTheChatWritesThatPicture() {
        opened("txt2img")
        val g = vm.canvas.workflow.graph
        val sampler = g.nodes.first { it.type in com.abrah.nightmare.IMAGE_SAMPLER_TYPES }
        val out = g.nodes.first { it.type == com.abrah.nightmare.MediaOutputNode.name }.id
        val ran = vm.canvas.workflow.copy(graph = g.withParams(out, mapOf(com.abrah.nightmare.MediaOutputNode.AUTOSAVE to "false")))
        vm.updateCanvas(vm.canvas.copy(workflow = ran))
        fun pixels(colour: Int) = android.graphics.Bitmap.createBitmap(8, 8, android.graphics.Bitmap.Config.ARGB_8888).apply { eraseColor(colour) }
        fun land(id: String, seed: Long, colour: Int) {
            vm.noteNodeRun(com.abrah.nightmare.NodeRun(sampler.id, sampler.type, com.abrah.nightmare.Outcome.RAN, 23_900, "seed $seed"))
            vm.ops.images.put(pixels(colour), id = id)
            val made = mapOf(out to com.abrah.nightmare.Value.Image(id, 8, 8))
            vm.landBatchRun(com.abrah.nightmare.GraphRun(emptyList(), made, totalMs = 1))
            vm.keepLanded(made, ran)
        }
        val red = android.graphics.Color.RED; val blue = android.graphics.Color.BLUE
        land("one", 11, red)
        // ⚠ As the Chat takes it in, while its Output still shows it.
        vm.rememberForChat(out, "one")
        val file = java.io.File(app.cacheDir, "one.png").apply { outputStream().use { pixels(red).compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) } }
        land("two", 22, blue)
        vm.ops.images.remove("one")
        assertNull("the control: its pixels are gone", vm.ops.images.get("one"))

        val row = android.net.Uri.parse("content://${android.provider.MediaStore.AUTHORITY}/external/row/7")
        val written = java.io.ByteArrayOutputStream()
        var shown = false
        org.robolectric.shadows.ShadowContentResolver.registerProviderInternal(android.provider.MediaStore.AUTHORITY, object : android.content.ContentProvider() {
            override fun onCreate() = true
            override fun query(u: android.net.Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?) = null
            override fun getType(u: android.net.Uri): String? = null
            override fun insert(u: android.net.Uri, v: android.content.ContentValues?): android.net.Uri = row
            override fun delete(u: android.net.Uri, s: String?, a: Array<String>?) = 1
            override fun update(u: android.net.Uri, v: android.content.ContentValues?, s: String?, a: Array<String>?): Int { shown = true; return 1 }
        })
        org.robolectric.Shadows.shadowOf(app.contentResolver).registerOutputStreamSupplier(row) { written }
        vm.chatPictures.use(ChatItem.Picture(file.path, node = out, image = "one")) { vm.saveImage(it) }
        arrives { shown }
        assertTrue("it is in the gallery", shown)
        val bytes = written.toByteArray()
        assertEquals("the older picture, not the one on the canvas", red, android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size).getPixel(4, 4))
        val said = String(bytes, Charsets.ISO_8859_1)
        assertTrue("its own seed", "Seed: 11" in said && "Seed: 22" !in said)
    }

    /** ⭐⭐ More pictures than the session remembers flows of: an autosaved one is described by the flow Results kept, not by the canvas's. */
    @Test
    fun aPictureOnlyResultsRemembersIsDescribedByItsOwnFlow() {
        opened("txt2img")
        val g = vm.canvas.workflow.graph
        val out = g.nodes.first { it.type == com.abrah.nightmare.MediaOutputNode.name }.id
        val prompt = g.nodes.first { it.type == "core.prompt" }.id
        fun land(id: String, words: String, autosave: Boolean) {
            val ran = vm.canvas.workflow.copy(graph = g.withParams(out, mapOf(com.abrah.nightmare.MediaOutputNode.AUTOSAVE to "$autosave")).withParams(prompt, mapOf("prompt" to words)))
            vm.updateCanvas(vm.canvas.copy(workflow = ran))
            vm.ops.images.put(android.graphics.Bitmap.createBitmap(8, 8, android.graphics.Bitmap.Config.ARGB_8888), id = id)
            val made = mapOf(out to com.abrah.nightmare.Value.Image(id, 8, 8))
            vm.landBatchRun(com.abrah.nightmare.GraphRun(emptyList(), made, totalMs = 1))
            vm.keepLanded(made, ran)
        }
        fun until(done: () -> Boolean) = repeat(400) { org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); if (!done()) Thread.sleep(5) }
        land("cow", "a cow in a field", autosave = true)
        until { vm.kept.any { it.imageId == "cow" } }
        val file = java.io.File(app.cacheDir, "cow.png").apply { outputStream().use { vm.ops.images.get("cow")!!.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) } }
        repeat(70) { land("other$it", "a red car", autosave = false) }
        val p = ChatItem.Picture(file.path, node = out, image = "cow")
        fun told() = vm.chatPictures.details(p).joinToString { it.second }
        assertTrue("the control: forgotten, it would be the canvas's: ${told()}", "a red car" in told())
        var used: String? = null
        vm.chatPictures.use(p) { used = it }
        until { used != null }
        assertEquals("cow", used)
        assertTrue(told(), "a cow in a field" in told() && "a red car" !in told())
    }

    /** ⭐ "The same, but at night" can only keep the picture when the seed it was made with is told: the flow still says 0. */
    @Test
    fun theSeedThatMadeThePictureIsTold() {
        opened("txt2img")
        val g = vm.canvas.workflow.graph
        val sampler = g.nodes.first { it.type in com.abrah.nightmare.IMAGE_SAMPLER_TYPES }
        val out = g.nodes.first { it.type == com.abrah.nightmare.MediaOutputNode.name }.id
        assertFalse("no picture yet, so no seed", call("get_canvas").json.has("last_seed"))
        val ran = vm.canvas.workflow.copy(graph = g.withParams(out, mapOf(com.abrah.nightmare.MediaOutputNode.AUTOSAVE to "false")))
        vm.updateCanvas(vm.canvas.copy(workflow = ran))
        vm.noteNodeRun(com.abrah.nightmare.NodeRun(sampler.id, sampler.type, com.abrah.nightmare.Outcome.RAN, 23_900, "seed 4242"))
        val image = vm.ops.images.put(android.graphics.Bitmap.createBitmap(8, 8, android.graphics.Bitmap.Config.ARGB_8888))
        // ⚠ Shown first, as a run does it: keepLanded only keeps what is on the Output already.
        vm.landBatchRun(com.abrah.nightmare.GraphRun(emptyList(), mapOf(out to com.abrah.nightmare.Value.Image(image, 8, 8)), totalMs = 1))
        vm.keepLanded(mapOf(out to com.abrah.nightmare.Value.Image(image, 8, 8)), ran)
        assertEquals(4242L, call("get_canvas").json.getLong("last_seed"))
        assertTrue(call("set_params", """{"prompt":"at night"}""").ok)
        assertEquals("still that picture's after an edit", 4242L, call("get_canvas").json.getLong("last_seed"))

        val host = object : CanvasHost by VmCanvasHost(vm, { it() }) {
            override fun run(upscale: Boolean): String? = null
        }
        val result = AgentTools(app, core, host).call("run", JSONObject()).json.getJSONArray("results").getJSONObject(0)
        assertEquals(out, result.getString("node"))
        assertEquals(4242L, result.getLong("seed"))
        assertFalse("one picture, one seed", call("get_canvas").json.has("last_seed_of"))
    }

    /** ⭐ A picture and then a clip from it: the seed told is the one of the node "seed" is written on. The clip's was told and set on the picture. */
    @Test
    fun theSeedToldIsTheOneTheShortcutSets() {
        val flow = com.abrah.nightmare.canvas.wan14TextToVideoWorkflow()
        val out = "output"
        val ran = flow.copy(graph = flow.graph.withParams(out, mapOf(com.abrah.nightmare.MediaOutputNode.AUTOSAVE to "false")))
        vm.openWorkflow(ran)
        fun type(id: String) = vm.canvas.workflow.graph.byId.getValue(id).type
        vm.noteNodeRun(com.abrah.nightmare.NodeRun("generate", type("generate"), com.abrah.nightmare.Outcome.RAN, 23_900, "seed 11"))
        vm.noteNodeRun(com.abrah.nightmare.NodeRun("video", type("video"), com.abrah.nightmare.Outcome.RAN, 90_000, "seed 22"))
        val image = vm.ops.images.put(android.graphics.Bitmap.createBitmap(8, 8, android.graphics.Bitmap.Config.ARGB_8888))
        vm.keepLanded(mapOf(out to com.abrah.nightmare.Value.Image(image, 8, 8)), vm.canvas.workflow)
        assertEquals("the control: the nearest sampler is the clip's", "22", vm.seedShownOn(out))
        val told = call("get_canvas").json.getLong("last_seed")
        assertEquals(11L, told)
        assertTrue(call("set_params", """{"seed":$told}""").ok)
        assertEquals("11", vm.canvas.workflow.graph.byId.getValue("generate").params["seed"])
        assertEquals("0", vm.canvas.workflow.graph.byId.getValue("video").params["seed"])
    }

    /** Two Outputs with a picture each: the seed says whose it is. */
    @Test
    fun withTwoPicturesTheSeedSaysWhoseItIs() {
        opened("txt2img")
        val host = object : CanvasHost by VmCanvasHost(vm, { it() }) {
            var held = linkedMapOf("output" to 11L, "output2" to 22L)
            override fun seeds(): Map<String, Long> = held
        }
        val two = AgentTools(app, core, host)
        two.call("get_canvas", JSONObject()).json.let {
            assertEquals(11L, it.getLong("last_seed"))
            assertEquals("output", it.getString("last_seed_of"))
        }
        host.held = linkedMapOf("output" to 11L, "output2" to 11L)
        assertFalse(two.call("get_canvas", JSONObject()).json.has("last_seed_of"))
    }

    /** ⭐ Web search asks with the key of the moment, and a call from an older conversation is refused once it is off. */
    @Test
    fun aWebSearchTakesTheKeyOfTheMoment() {
        var key = "first"
        var service: WebSearch.WebProvider? = WebSearch.WebProvider.TAVILY
        val sent = mutableListOf<String>()
        val t = AgentTools(app, core, VmCanvasHost(vm) { it() }, search = ChatSearch({ service }, { key }) { c, _ ->
            sent += c.headers["Authorization"].orEmpty()
            """{"results":[{"title":"A fox","url":"https://example.com","content":"red"}]}"""
        })
        fun names(of: AgentTools) = (0 until of.specs.length()).map { of.specs.getJSONObject(it).getJSONObject("function").getString("name") }
        assertTrue("web_search" in names(t))
        fun ask() = t.call("web_search", JSONObject().put("query", "foxes"))
        assertEquals("https://example.com", ask().json.getJSONArray("results").getJSONObject(0).getString("url"))
        key = "second"
        assertTrue(ask().ok)
        assertEquals(listOf("Bearer first", "Bearer second"), sent)
        service = null
        assertFalse(ask().ok)
        assertFalse("and without any", call("web_search", """{"query":"foxes"}""").ok)
        assertFalse("web_search" in names(tools))
        assertEquals("nothing more was sent", 2, sent.size)
    }
}
