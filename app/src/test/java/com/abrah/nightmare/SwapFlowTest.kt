package com.abrah.nightmare

import android.graphics.Bitmap
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.canvas.RECIPES
import com.abrah.nightmare.canvas.ResultsStore
import com.abrah.nightmare.canvas.opensWith
import com.abrah.nightmare.canvas.swapWired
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
    @org.junit.After fun stop() { vm.viewModelScope.cancel(); SelectedModel.set(app, model) }
    private val model = SelectedModel.id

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

    /** ⚠ A picture picked in Describe or Enhance is the flow's it was picked in ([com.abrah.nightmare.canvas.PerPromptBox]). */
    @Test
    fun openingAFlowDropsWhatWasPickedInEnhance() {
        opened("txt2img")
        val before = com.abrah.nightmare.canvas.PromptFlow.opened
        vm.swapFlow(RECIPES.first { it.id == "img2img" })
        assertTrue(com.abrah.nightmare.canvas.PromptFlow.opened > before)
    }

    /** What each flow of the list says it leaves behind, without the open one's. */
    private fun drops() = vm.swapFlows()!!.filter { !it.current }.map { f -> f.recipe.id to f.drops.map { it.name(app) } }
    private fun said(to: String) = vm.swapFlows()!!.single { it.recipe.id == to }.drops.map { it.name(app) }
    private fun word(id: Int) = app.getString(id)
    /** ⚠ Not [opened], which brings back the last case's edits (the flow's draft). */
    private fun fresh(id: String) = vm.openWorkflow(RECIPES.first { it.id == id }.build())
    private fun change(f: (Graph) -> Graph) = vm.openWorkflow(vm.canvas.workflow.let { it.copy(graph = f(it.graph)) })

    /** ⭐ A starter flow as it opens has nothing of the person's: no question, on any of them, with or without its pictures. */
    @Test
    fun noStarterFlowAsksBeforeASwap() {
        for (r in RECIPES.filter { r -> r.usesCheckpoint || r.id in setOf(com.abrah.nightmare.canvas.T2V, com.abrah.nightmare.canvas.I2V) }) {
            opened(r.id)
            assertEquals(r.id, emptyList<Any>(), vm.swapFlows().orEmpty().filter { it.drops.isNotEmpty() }.map { f -> f.recipe.id to f.drops.map { it.name(app) } })
        }
        opened("img2img")
        vm.editCanvas { s -> s.setParam(g().nodes.single { it.type == "core.image" }.id, "uri", "/sdcard/cat.png") }
        vm.editCanvas { s -> s.setParams(prompt().id, mapOf("prompt" to "a lighthouse")) }
        assertEquals("the prompt and the picture come along", emptyList<String>(), said("inpaint"))
        assertEquals("…but no picture into a flow that takes none", listOf(word(R.string.palette_node_image)), said("txt2img"))
    }

    /** ⭐ An armed batch was gone after a swap, ten typed prompts with it, and nothing said so. */
    @Test
    fun anArmedBatchComesAlongOrIsNamed() {
        val batch = word(R.string.batch)
        fun arm(id: String, param: String, spec: String) = vm.editCanvas { it.setParam(id, BatchParams.keyFor(param), spec) }
        fun armed() = BatchParams.axesOf(g()).associate { it.param to it.values }
        val lines = "a lighthouse\na harbour, fog\na gull"
        opened("txt2img")
        arm(prompt().id, BatchParams.PROMPT, lines); arm(sampler().id, "seed", "1..4")
        val had = armed()
        assertEquals("the control: both are armed", setOf("prompt", "seed"), had.keys)
        assertEquals(emptyList<String>(), said("img2img"))
        vm.swapFlow(RECIPES.first { it.id == "img2img" })
        assertEquals(had, armed())

        // ⚠ Text to image reads no Denoise: every picture of that batch would be the same one.
        // ⚠ [fresh]: opened again it has the batch just swapped to it.
        fresh("img2img")
        arm(sampler().id, "denoise", "0.4,0.6,0.8"); arm(sampler().id, "cfg", "2,4")
        assertEquals("another flow with a picture holds it", emptyList<String>(), said("inpaint"))
        assertEquals(listOf(batch), said("txt2img"))
        vm.swapFlow(RECIPES.first { it.id == "txt2img" })
        assertEquals("the other one came along", mapOf("cfg" to listOf("2", "4")), armed())

        // The video pair, whose settings travel by another road.
        opened(com.abrah.nightmare.canvas.T2V)
        vm.setVideoModel(g().nodes.single { it.type in VIDEO_MODEL_TYPES }.id, com.abrah.nightmare.npu.WanVideoNode.name)
        arm(g().nodes.single { it.type in VIDEO_MODEL_TYPES }.id, "seed", "1..3"); arm(prompt().id, BatchParams.PROMPT, lines)
        val clip = armed()
        assertEquals(setOf("prompt", "seed"), clip.keys)
        assertEquals(emptyList<String>(), said(com.abrah.nightmare.canvas.I2V))
        vm.swapFlow(RECIPES.first { it.id == com.abrah.nightmare.canvas.I2V })
        assertEquals(clip, armed())
    }

    /** ⭐ Nothing of the person's in them: an Image node with no picture, and a prompt whose wire was taken out (its text comes along). */
    @Test
    fun anEmptyImageNodeAndAPromptWithoutItsWireAreNoLoss() {
        opened("txt2img")
        change { it.copy(nodes = it.nodes + Node("spare", "core.image")) }
        assertTrue("${drops()}", drops().all { it.second.isEmpty() })
        opened("txt2img")
        vm.editCanvas { s -> s.setParams(prompt().id, mapOf("prompt" to "a lighthouse")) }
        change { it.disconnected(sampler().id, "prompt") }
        assertNull(sampler().inputs["prompt"])
        assertTrue("${drops()}", drops().all { it.second.isEmpty() })
        vm.swapFlow(RECIPES.first { it.id == "img2img" })
        assertEquals("a lighthouse", prompt().params["prompt"])
    }

    /** ⭐ The video pair: Remove input there is the same act. */
    @Test
    fun imageToVideoSaysThePictureStays() {
        opened(com.abrah.nightmare.canvas.I2V)
        assertEquals(emptyList<String>(), said(com.abrah.nightmare.canvas.T2V))
        vm.editCanvas { s -> s.setParam(g().nodes.single { it.type == "core.image" }.id, "uri", "/sdcard/cat.png") }
        assertEquals(listOf(word(R.string.palette_node_image)), said(com.abrah.nightmare.canvas.T2V))
        assertEquals(emptyList<String>(), said(com.abrah.nightmare.canvas.I2V))
    }

    /** Everything a person can put into the open flow, each with a mark of its own to look for afterwards: mark to what it is called. */
    private fun fill(control: String?): Map<String, String> {
        val marks = linkedMapOf<String, String>()
        var s = vm.canvas
        val id = s.workflow.graph.nodes.single { it.type in SAMPLER_TYPES }.id
        val type = s.workflow.graph.byId.getValue(id).type
        val swap = SdSampler.isSwapType(type)
        val family = (NODE_TYPES[type] as? SdSampler)?.family
        fun set(name: String, value: String) { val was = s; s = s.setParam(id, name, value).swapWired(id, name, value, was) }
        prompt().let { s = s.setParams(it.id, mapOf("prompt" to "MARKprompt", "negative" to "MARKnegative")) }
        marks["MARKprompt"] = "the prompt"; marks["MARKnegative"] = "the negative"
        s.workflow.graph.byId.getValue(id).inputs["image"]?.let {
            s = s.setParams(it.node, mapOf("uri" to "/p/MARKphoto.png", LoadImageNode.DRAWING to "MARKdrawing"))
            marks["MARKphoto"] = word(R.string.palette_node_image); marks["MARKdrawing"] = word(R.string.palette_node_image)
        }
        if (SdSampler.hasControlNet(type) && control != null) {
            set(SdSampler.CONTROLNET, SwapInputs.DEPTH)
            if (control.isNotEmpty()) { set(SdSampler.CONTROL_IMAGE, control); marks[control] = word(R.string.cn_label) }
        }
        if (swap) {
            set(SdSampler.IP_ADAPTER, IpAdapter.PLUS); set(SdSampler.IP_IMAGE, "/p/MARKface.png")
            marks["MARKface"] = word(R.string.ip_label)
        }
        for (port in NODE_TYPES.getValue(type).inputs.filter { it.type == "IMAGE" && it.name !in setOf("image", SdSampler.CONTROL) }.map { it.name }) {
            if (swap && port == "reference") continue
            if (port in s.workflow.graph.byId.getValue(id).inputs) { s = s.setParam(s.workflow.graph.byId.getValue(id).inputs.getValue(port).node, "uri", "/p/MARKin_$port.png") }
            else {
                val g = s.workflow.graph
                s = s.copy(workflow = s.workflow.copy(
                    graph = g.copy(nodes = g.nodes + Node("in_$port", "core.image", mapOf("uri" to "/p/MARKin_$port.png"))).connected(id, port, "in_$port"),
                    positions = s.workflow.positions + ("in_$port" to com.abrah.nightmare.canvas.Pt(0f, 2000f)),
                ))
            }
            marks["MARKin_$port"] = when {
                port == SdSampler.MASK_PORT -> word(R.string.inspector_mask)
                family == Family.ANIMA_DIT || family == Family.MOSS -> word(R.string.snapref_takes_character)
                else -> word(R.string.inspector_reference)
            }
        }
        if (type in INPAINT_TYPES) {
            s = s.setParams(id, mapOf(SdSampler.MASK_IMAGE to "/p/MARKmask.png", AddObjects.PARAM to AddObjects.encode(listOf(AddObjects.Placed("/p/MARKobject.png", "", 0f, 0f, 1f, 1f, 0f, 0f, 1f)))))
            marks["MARKmask"] = word(R.string.inspector_mask); marks["MARKobject"] = word(R.string.knob_add_objects)
        }
        if (family == Family.MOSS) {
            s = s.setParam(id, MossLayout.PARAM, MossLayout.write(MossLayout.Layout(listOf(MossLayout.Box(caption = "MARKbox", x1 = 0.1, y1 = 0.1, x2 = 0.5, y2 = 0.5)))))
            marks["MARKbox"] = word(R.string.layout_tab)
        }
        vm.openWorkflow(s.workflow)
        return marks
    }

    /**
     * ⭐⭐ Every pair of flows, of every kind of model, everything filled in: the swap is DONE, and what is really gone from the new
     * flow is what the list said. ⚠ The marks are looked for in the whole new graph, not by [com.abrah.nightmare.canvas.swapDrops]' rules.
     */
    @Test
    fun whatIsGoneIsWhatItSaid() {
        val wrong = mutableListOf<String>()
        val pairs = mutableSetOf<String>()
        val lostEver = mutableSetOf<String>()
        val pose = java.io.File(app.filesDir, "drawings/pose_waving_r2_512x768.png").path
        val specs = ModelCatalog.all.filter { it !in ModelCatalog.video }.groupBy { Triple(it.family, it.fill, it.matte) }.values.map { it.first() }
        fun check(what: String, from: com.abrah.nightmare.canvas.Workflow, marks: Map<String, String>, photoControls: Boolean) {
            vm.openWorkflow(from)
            for (f in vm.swapFlows().orEmpty()) {
                vm.openWorkflow(from)
                val said = f.drops.map { it.name(app) }.toSet()
                vm.swapFlow(f.recipe)
                val all = g().nodes.flatMap { it.params.values }
                val gone = marks.filterKeys { m -> all.none { m in it } }.values.toMutableSet()
                if (photoControls && g().nodes.none { it.params[SdSampler.CONTROLNET] == SwapInputs.DEPTH }) gone += word(R.string.cn_label)
                pairs += "$what > ${f.recipe.id}"; lostEver += gone
                if (gone != said) wrong += "$what > ${f.recipe.id}: gone $gone, said $said"
            }
        }
        for (spec in specs) for (r in RECIPES.filter { it.usesCheckpoint && it.opensWith(spec, DeviceProbe.caps()) }) {
            for (control in listOf("/p/MARKcontrol.png", pose, "")) {
                SelectedModel.set(app, spec.id)
                fresh(r.id)
                val type = g().nodes.singleOrNull { it.type in SAMPLER_TYPES }?.type ?: break
                val photo = control.isEmpty()
                if (control != "/p/MARKcontrol.png" && !SdSampler.hasControlNet(type)) break
                if (photo && sampler().inputs["image"] == null) break
                val marks = fill(control)
                check("${spec.family} ${r.id} ${control.substringAfterLast('/')}", vm.canvas.workflow, marks, photo)
            }
        }
        for (id in listOf(com.abrah.nightmare.canvas.T2V, com.abrah.nightmare.canvas.I2V)) for (type in listOf(h3, com.abrah.nightmare.npu.WanVideoNode.name)) {
            fresh(id); vm.setVideoModel(video().id, type)
            val marks = fill(null)
            check("$type $id", vm.canvas.workflow, marks, false)
        }
        println("SWAP PAIRS ${pairs.size}, lost somewhere: $lostEver")
        assertEquals(emptyList<String>(), wrong)
        assertTrue("${pairs.size} pairs", pairs.size > 40)
        assertTrue("$lostEver", lostEver.containsAll(listOf(R.string.palette_node_image, R.string.cn_label, R.string.snapref_takes_character, R.string.inspector_mask).map(::word)))
    }

    /** ⭐ (Abraham, 2026-12-29) …and one with a node or a wire of the person's own does: the swap opens the new flow without it. */
    /** ⚠ The list is made again on every letter typed into a prompt; the swap is tried when somebody asks what it loses. */
    @Test
    fun theLossesAreFoundWhenTheyAreRead() {
        var tried = 0
        val f = com.abrah.nightmare.canvas.SwapFlow(com.abrah.nightmare.canvas.RECIPES.first(), takesPicture = false, current = false) { tried++; emptyList() }
        assertEquals(0, tried)
        assertEquals(emptyList<Any>(), f.drops + f.drops)
        assertEquals("once", 1, tried)
    }

    @Test
    fun aNodeOrAWireOfOnesOwnIsAsked() {
        fun with(id: String, change: (Graph) -> Graph): List<List<String>> {
            fresh(id)
            vm.editCanvas { s -> s.copy(workflow = s.workflow.copy(graph = change(s.workflow.graph), positions = s.workflow.positions + ("mine" to com.abrah.nightmare.canvas.Pt(0f, 900f)))) }
            return drops().map { it.second }.distinct()
        }
        assertEquals("a second prompt", listOf(listOf("mine")), with("txt2img") { it.copy(nodes = it.nodes + Node("mine", "core.prompt")) })
        assertEquals("a second output", listOf(listOf("mine")), with("txt2img") { g ->
            val s = g.nodes.single { it.type in IMAGE_SAMPLER_TYPES }
            g.copy(nodes = g.nodes + Node("mine", "core.output", inputs = mapOf("media" to Source(s.id))))
        })
        assertEquals("a picture nothing reads", listOf(listOf("mine")), with("txt2img") { it.copy(nodes = it.nodes + Node("mine", "core.image", mapOf("uri" to "/sdcard/cat.png"))) })
        assertEquals("a wire into the prompt: its text comes along", listOf(listOf("the wire into prompt")), with("img2img") { g ->
            val i = g.nodes.single { it.type == "core.image" }
            g.copy(nodes = g.nodes.map { if (it.type == "core.prompt") it.copy(inputs = mapOf("text" to Source(i.id))) else it })
        })
    }

    /** ⭐ A look at another video model and back lost the parts, their prompts and Smooth motion without a word. */
    @Test
    fun aLookAtAnotherVideoModelKeepsWhatBothHave() {
        val wan = com.abrah.nightmare.npu.WanVideoNode
        val parts = com.abrah.nightmare.npu.WanParts
        opened(com.abrah.nightmare.canvas.T2V)
        val set = mapOf(
            "seed" to "77", parts.PARTS to "3", parts.PART_PROMPTS to "one\ntwo\nthree", wan.SMOOTH to "true",
        )
        val own = mapOf("width" to "1280", "height" to "704", "seconds" to "4", SdSampler.LORAS to "wan.safetensors:1.0")
        vm.editCanvas { s -> s.setParams(video().id, set + own) }
        vm.setVideoModel(video().id, h3)
        assertEquals("size, length and LoRAs are the model's own", set, video().params.filterKeys { it in set || it in own })
        vm.setVideoModel(video().id, wan.name)
        assertEquals(set, video().params.filterKeys { it in set || it in own })
    }

    /** ⭐ Text to video (14B): back on it, the clip still takes its picture's shape. */
    @Test
    fun theFollowedPictureIsFollowedAfterALookAtAnotherModel() {
        val wan = com.abrah.nightmare.npu.WanVideoNode
        opened(com.abrah.nightmare.canvas.T2V14)
        val id = g().nodes.single { it.type == com.abrah.nightmare.npu.WanA14Node.name }.id
        for (type in listOf(wan.name, "nd.sample", com.abrah.nightmare.npu.WanA14Node.name)) {
            vm.setVideoModel(id, type)
            assertEquals(type, "true", g().byId[id]!!.params[wan.FOLLOW_PICTURE])
        }
    }
}
