package com.abrah.nightmare

import android.graphics.Bitmap
import android.os.Looper
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.canvas.Result
import com.abrah.nightmare.canvas.ResultsStore
import com.abrah.nightmare.canvas.Workflow
import com.abrah.nightmare.canvas.defaultWorkflow
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.cancel
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** ⭐ What a picture in Results keeps of how it was made, and what is made of it from there (the walk through Results, 2026-12-30). */
@RunWith(RobolectricTestRunner::class)
class ResultCopiesTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val vm = HarnessViewModel(app)
    private val dir = File(app.filesDir, "results")
    private val store = ResultsStore(dir)

    @After fun stop() { vm.viewModelScope.cancel(); RunLock.release(BackendIdle.CANVAS); BackendIdle.resetForTest(); RunWakeLock.resetForTest() }

    private fun until(done: () -> Boolean) {
        repeat(1000) { shadowOf(Looper.getMainLooper()).idleFor(5, TimeUnit.MILLISECONDS); if (done()) return; Thread.sleep(5) }
    }

    private fun bitmap(w: Int = 32, h: Int = 16) = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    private fun keptAs(imageId: String): Result { until { vm.kept.any { it.imageId == imageId } }; return vm.kept.first { it.imageId == imageId } }
    private fun samplerOf(g: Graph) = g.nodes.last { isSampler(it.type) }
    private fun armed(w: Workflow) = w.graph.nodes.flatMap { it.params.keys }.filter { it.startsWith(BatchParams.PREFIX) }

    /** The starter flow, its sampler with [params]. */
    private fun flow(vararg params: Pair<String, String>) = defaultWorkflow().let { w -> w.copy(graph = w.graph.withParams(samplerOf(w.graph).id, mapOf(*params))) }

    /** ⭐ Open flow on one picture of a sweep, then Run: that picture, not the whole sweep again. */
    @Test
    fun aSweepsPictureIsKeptWithItsOwnValuesAndNothingArmed() {
        val swept = flow("seed" to "77", "batch:seed" to "1..8")
        assertEquals("the control: it is a sweep", 1, BatchParams.axesOf(swept.graph).size)
        val image = vm.ops.images.put(bitmap())
        vm.keepResult(image, flow = swept, batchId = "b1", batchLabel = "seed 77")
        val r = keptAs(image)
        assertFalse("not in the file either", BatchParams.PREFIX in JSONObject(File(dir, "${r.id}.json").readText()).getString("flow"))
        vm.openResultFlow(r.id)
        until { vm.canvas.workflow.graph.nodes.any { it.params["seed"] == "77" } }
        assertEquals(emptyList<String>(), armed(vm.canvas.workflow))
        assertEquals("77", samplerOf(vm.canvas.workflow.graph).params["seed"])
    }

    @Test
    fun aSweepsPictureKeptBeforeOpensWithNothingArmed() {
        val swept = flow("seed" to "78", "batch:seed" to "1..8")
        val old = store.keep(bitmap(), "img_old", swept, NODE_TYPES, "78", "m", "a cat", batchId = "b0", batchLabel = "seed 78")
        assertEquals(emptyList<String>(), armed(store.flow(old.id)!!.workflow))
        val brought = store.keep(bitmap(), null, swept, NODE_TYPES, "78", "m", "a cat", batchLabel = "seed 78")
        assertEquals("one brought back from its file has only the label", emptyList<String>(), armed(store.flow(brought.id)!!.workflow))
        // ⚠ A picture that was no sweep's keeps what its flow had.
        val one = store.keep(bitmap(), "img_one", swept, NODE_TYPES, "78", "m", "a cat")
        assertEquals(listOf("batch:seed"), armed(store.flow(one.id)!!.workflow))
    }

    /** ⭐ A random seed's picture opened from Results shows the seed that made it, with an open padlock; one tap locks it. */
    @Test
    fun anOpenedPictureShowsItsSeedAndOneTapLocksIt() {
        val r = store.keep(bitmap(), "img_seed", flow("seed" to "0"), NODE_TYPES, "424242", "m", "a cat")
        vm.openResultFlow(r.id)
        val out = vm.canvas.workflow.graph.nodes.first { it.type == MediaOutputNode.name }.id
        until { vm.canvas.previews[out] != null }
        val shown = vm.canvas.previews.getValue(out).first
        fun lock() = com.abrah.nightmare.canvas.seedLock(vm.canvas.workflow.graph, out, { "seed 5  10 ms" }, vm.canvas.openedSeeds[shown])!!
        assertEquals("not that of a Run tried since", "424242", lock().value)
        assertFalse("Run stays random", lock().locked)
        val (key, value) = com.abrah.nightmare.canvas.toggleSeedLock(lock())
        vm.updateCanvas(vm.canvas.setParam(lock().sampler, key, value))
        assertTrue(lock().locked)
        assertEquals("424242", samplerOf(vm.canvas.workflow.graph).params["seed"])
        for (f in listOf("CanvasScreen.kt", "NodeInspector.kt")) {
            val src = File("src/main/java/com/abrah/nightmare/canvas/$f").readText()
            assertEquals("the seed row and the lock of $f", 2, Regex("openedSeeds\\[").findAll(src).count())
        }
    }

    /** ⚠ A result keeps its model's NAME: looked up as an id it was never found, and UltraFix took the selected model. */
    @Test
    fun ultraFixTakesThePicturesModel() {
        val spec = ModelCatalog.all.first { it.family == Family.SDXL && it.id != SelectedModel.id && it.label != it.id }
        val r = store.keep(bitmap(), "img_model", flow("model" to spec.id), NODE_TYPES, "1", spec.label, "a cat")
        assertEquals(spec.id, vm.modelBehind(r)?.id)
        // A picture whose flow has no sampler is known by the name alone.
        val photo = Workflow(Graph(listOf(Node("photo", "core.image", params = mapOf("uri" to "/x.png")))), emptyMap())
        assertEquals(spec.id, vm.modelBehind(store.keep(bitmap(), "img_name", photo, NODE_TYPES, "1", spec.label, "a cat"))?.id)
        assertTrue("usable(modelBehind(r)) ?: usable(" in File("src/main/java/com/abrah/nightmare/HarnessViewModel.kt").readText())
    }

    private fun info(r: Result) = vm.detailsOf(r).toMap()
    private val model get() = app.getString(R.string.knob_model)

    /** ⭐ An A1111 picture brought into Results: its Info and a saved copy name the model it was made with, not the one selected here. */
    @Test
    fun anImportedPictureNamesItsOwnModel() {
        val said = "a cat\nSteps: 20, Sampler: Euler a, CFG scale: 7, Seed: 99, Size: 32x16, Model: otherMix"
        val png = File(app.cacheDir, "a1111.png")
        // ⚠ Its own text only, behind the header (8 + 25 bytes): [PngInfo.wrap] writes our chunk too, and an empty one is not a picture of A1111's.
        val plain = java.io.ByteArrayOutputStream().also { bitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        png.writeBytes(plain.copyOfRange(0, 33) + PngInfo.textChunk("parameters", said) + plain.copyOfRange(33, plain.size))
        org.robolectric.shadows.ShadowToast.reset()
        vm.importResultPictures(listOf(android.net.Uri.fromFile(png)))
        until { vm.kept.any { it.model == "otherMix" } && org.robolectric.shadows.ShadowToast.shownToastCount() > 1 }
        val r = vm.kept.first { it.model == "otherMix" }
        assertEquals("otherMix", info(r)[model])
        assertEquals("otherMix", JSONObject(vm.resultPngInfo(r.id, always = true)!!.json).getString("model"))
        val toast = org.robolectric.shadows.ShadowToast.getTextOfLatestToast()
        assertTrue("the sentence Flows says: $toast", "otherMix" in toast)
        // One brought in before has no mark, one that named no model says none, and our own picture is its flow's.
        assertEquals("oldMix", info(store.keep(bitmap(), null, flow(), NODE_TYPES, "9", "oldMix", "a cat"))[model])
        assertFalse(model in info(store.keep(bitmap(), null, flow(), NODE_TYPES, "9", null, "a cat")))
        val own = flow()
        val label = ModelCatalog.all.first().label
        val ours = own.copy(graph = own.graph.withParams(samplerOf(own.graph).id, mapOf("model" to ModelCatalog.all.first().id)))
        assertEquals(label, info(store.keep(bitmap(), "img_own", ours, NODE_TYPES, "9", "renamed since", "a cat"))[model])
    }

    /** ⭐ "Use" on a picture: the node keeps it when the picture leaves Results. */
    @Test
    fun usingAPictureCopiesIt() {
        val r = store.keep(bitmap(), "img_use", flow(), NODE_TYPES, "1", "m", "a cat")
        val file = store.imageFile(r.id)
        assertEquals("the control: Info offers the file in Results", file.absolutePath, vm.infoTransferFor(r).picturePath)
        vm.applyTransfer(mapOf(com.abrah.nightmare.ui.TransferItem.Picture(file.absolutePath) to com.abrah.nightmare.ui.NEW_IMAGE_NODE), append = false)
        fun uri() = vm.canvas.workflow.graph.nodes.firstOrNull { it.type == "core.image" }?.params?.get("uri").orEmpty()
        until { uri().isNotEmpty() }
        val copy = File(uri())
        assertEquals("sent", copy.parentFile!!.name)
        assertTrue("the sweep knows its name: ${copy.name}", Regex("sent_[0-9a-z_]+\\.png").matches(copy.name))
        assertTrue(copy.readBytes().contentEquals(file.readBytes()))
        store.delete(r.id)
        assertTrue("and it stays", copy.isFile)
    }

    private fun enlarged(r: Result): Result {
        val before = vm.kept.map { it.id }.toSet()
        vm.enlargeOpens = { true }
        vm.enlargeRuns = { _, _ -> GraphRun(listOf(NodeRun("upscale", MediaOutputNode.name, Outcome.RAN, 8_200, "")), mapOf("upscale" to Value.Image(vm.ops.images.put(bitmap(64, 32)), 64, 32)), 8_300) }
        vm.upscaleResult(r.id, UpscalerCatalog.ALL.first().id, 2)
        // ⚠ Until the upscale has let go too: the picture is listed a moment before, and the next one is refused while it runs.
        until { !vm.busy && vm.kept.any { it.id !in before && it.id != r.id && it.width == 64 } }
        return vm.kept.first { it.id !in before && it.id != r.id && it.width == 64 }
    }

    /** ⭐⭐ A kept picture enlarged is that picture: its prompt, seed, model and whole flow, with the upscale on its Output and in its times. */
    @Test
    fun anEnlargedPictureKeepsWhatMadeIt() {
        val w = flow("seed" to "0")
        val sampler = samplerOf(w.graph).id
        val out = w.graph.nodes.first { it.type == MediaOutputNode.name }.id
        val typed = w.graph.nodes.first { it.type == "core.prompt" }.id
        val own = w.copy(graph = w.graph.withParams(typed, mapOf("prompt" to "a red fox")))
        val r = store.keep(bitmap(), "img_small", own, NODE_TYPES, "31337", "The model", "a red fox",
            times = mapOf(sampler to 20_000L, out to 10L, "@@total" to 21_000L), ranOn = mapOf(sampler to "NPU"), fixedPrompts = mapOf(sampler to "masterpiece"))
        val big = enlarged(r)
        assertEquals(listOf("31337", "The model", "a red fox"), listOf(big.seed, big.model, big.prompt))
        assertEquals(r.fixedPrompts, big.fixedPrompts)
        assertEquals("NPU", big.ranOn[sampler])
        assertEquals("the render, then the upscale, once", mapOf(sampler to 20_000L, out to 8_200L, "@@total" to 29_190L), big.times)
        val info = info(big)
        assertEquals("a red fox", info[app.getString(R.string.transfer_prompt)])
        assertEquals("31337", info[app.getString(R.string.knob_seed)])
        assertEquals("64x32", info[app.getString(R.string.palette_node_output)])
        assertEquals("2x", info[app.getString(R.string.knob_upscale)])
        assertEquals("8.2s", info[app.getString(R.string.info_time_upscale)])
        assertTrue("a saved copy says it", "a red fox" in vm.resultPngInfo(big.id, always = true)!!.parameters)
        // Open flow is the picture's own, and names no file of Results.
        store.delete(r.id)
        val opened = store.flow(big.id)!!.workflow.graph
        assertEquals(own.graph.nodes.map { it.id }, opened.nodes.map { it.id })
        assertTrue(MediaOutputNode.autoUpscales(opened.byId.getValue(out)))
        assertEquals("the seed row stays on random", "0", opened.byId.getValue(sampler).params["seed"])
    }

    /** ⚠ Enlarged twice: the scale and the time of both, and past what one upscale does the little flow, on a copy of its own. */
    @Test
    fun aPictureEnlargedTwiceSaysTheWholeScale() {
        val out = defaultWorkflow().graph.nodes.first { it.type == MediaOutputNode.name }.id
        fun up(by: String) = defaultWorkflow().let { w -> w.copy(graph = w.graph.withParams(out, mapOf(MediaOutputNode.UPSCALE to "true", MediaOutputNode.SCALE to by))) }
        val r = store.keep(bitmap(), "img_2x", up("2x"), NODE_TYPES, "5", "m", "a cat", times = mapOf(out to 4_000L, "@@total" to 30_000L))
        val (flow, times) = enlargedFlow(up("2x"), r, "sharp", 2, null, 5_000L)!!
        assertEquals("4x", flow.graph.byId.getValue(out).params[MediaOutputNode.SCALE])
        assertEquals(mapOf(out to 9_000L, "@@total" to 35_000L), times)
        assertEquals("no times, none invented", emptyMap<String, Long>(), enlargedFlow(up("2x"), r.copy(times = emptyMap()), "sharp", 2, null, 5_000L)!!.second)
        assertEquals(null, enlargedFlow(up("4x"), r, "sharp", 2, null, 5_000L))
        val four = store.keep(bitmap(), "img_4x", up("4x"), NODE_TYPES, "6", "m", "a small cat")
        val big = enlarged(four)
        val photo = store.flow(big.id)!!.workflow.graph.nodes.single { it.type == "core.image" }.params.getValue("uri")
        assertEquals("sent", File(photo).parentFile!!.name)
        store.delete(four.id)
        assertTrue("Open flow still runs", File(photo).isFile)
        assertEquals("a small cat", info(big)[app.getString(R.string.transfer_prompt)])
        assertEquals("6", info(big)[app.getString(R.string.knob_seed)])
        assertTrue("a small cat" in vm.resultPngInfo(big.id, always = true)!!.parameters)
    }

    /** ⭐ Edit face and UltraFix keep their one-step flow, with what drew the picture. */
    @Test
    fun anEditedPictureKeepsWhoDrewIt() {
        val r = store.keep(bitmap(), "img_face", flow(), NODE_TYPES, "12", "The model", "a man")
        val image = vm.ops.images.put(bitmap(16, 16))
        vm.keepResult(image, flow = Workflow(Graph(listOf(Node(ULTRAFIX_NODE, "core.image", params = mapOf("uri" to "/x.png")))), emptyMap()), times = mapOf(ULTRAFIX_NODE to 9_000L, "@@total" to 9_000L), original = r)
        val made = keptAs(image)
        assertEquals(listOf("12", "The model", "a man"), listOf(made.seed, made.model, made.prompt))
        assertEquals("9.0s", info(made)[app.getString(R.string.info_time_ultrafix)])
        val src = File("src/main/java/com/abrah/nightmare/HarnessViewModel.kt").readText()
        assertEquals("both pass it on", 2, Regex("original = r[,)]").findAll(src.substringAfter("fun faceEditResult(").substringBefore("var upscaleNodePick")).count())
    }

    /** ⚠ The seed shown is the picture's: with another one typed the padlock beside it is open. */
    @Test
    fun aPadlockIsClosedOnlyOnTheSeedShown() {
        val g = flow("seed" to "5").graph
        val out = g.nodes.first { it.type == MediaOutputNode.name }.id
        fun lock(opened: String?) = com.abrah.nightmare.canvas.seedLock(g, out, { null }, opened)!!
        assertEquals("424242" to false, lock("424242").let { it.value to it.locked })
        assertEquals("5" to true, lock("5").let { it.value to it.locked })
        assertEquals("5" to true, lock(null).let { it.value to it.locked })
        // ⭐ …and one a Run here made: 5 typed after it is not the 123 it shows.
        fun after(line: String) = com.abrah.nightmare.canvas.seedLock(g, out, { line }, null)!!.let { it.value to it.locked }
        assertEquals("123" to false, after("seed 123  1132 ms"))
        assertEquals("5" to true, after("seed 5  1132 ms"))
        assertEquals("a Run with it typed rolls nothing", "5" to true, after("1132 ms"))
    }

    /** ⚠ The model selected when a picture was imported, or enlarged by an older version, never drew it. */
    @Test
    fun ultraFixDoesNotTakeAModelThatOnlyWasSelected() {
        val (a, b) = ModelCatalog.all.filter { it.family == Family.SDXL }.distinctBy { it.label }.take(2)
        fun imported(name: String?) = store.keep(bitmap(), null, flow("model" to a.id), NODE_TYPES, "9", name, "a cat")
        assertEquals("a name nobody has here", null, vm.modelBehind(imported("otherMix")))
        assertEquals(b.id, vm.modelBehind(imported(b.label))?.id)
        assertEquals("a model renamed since", MossModes.FULL, vm.modelBehind(imported("MOSS-Image SFT (Full model, 50 steps)"))?.id)
        val little = Workflow(MediaOutputNode.upscaleGraph("/x.png", "sharp", 2), emptyMap())
        assertEquals("an enlarged copy of an older version", null, vm.modelBehind(store.keep(bitmap(), "img_oldbig", little, NODE_TYPES, null, a.label, null)))
        assertEquals(a.id, vm.modelBehind(store.keep(bitmap(), "img_newbig", little, NODE_TYPES, "3", a.label, "a cat"))?.id)
    }

    @Test
    fun aPictureThatNamedNoModelHasNoneWhenEnlarged() {
        val r = store.keep(bitmap(), null, flow(), NODE_TYPES, "9", null, "a cat", ranOn = mapOf(com.abrah.nightmare.canvas.ResultNotes.says(null)))
        assertFalse("the control", model in info(r))
        val big = enlarged(r)
        assertFalse(model in info(big))
        assertTrue(JSONObject(vm.resultPngInfo(big.id, always = true)!!.json).isNull("model"))
    }

    @Test
    fun anImportedPictureOnTheCanvasNamesItsOwnModel() {
        val r = store.keep(bitmap(), null, flow(), NODE_TYPES, "9", "otherMix", "a cat")
        vm.openResultFlow(r.id)
        val out = vm.canvas.workflow.graph.nodes.first { it.type == MediaOutputNode.name }.id
        until { vm.canvas.previews[out] != null }
        assertEquals("otherMix", vm.detailsOfNode(out).toMap()[model])
        assertEquals("otherMix", JSONObject(vm.canvasPngInfo(vm.canvas.previews.getValue(out).first, always = true)!!.json).getString("model"))
    }

    @Test
    fun ofTwoOutputsTheOneThatShowedItIsEnlarged() {
        val w = defaultWorkflow()
        val a = w.graph.nodes.first { it.type == MediaOutputNode.name }
        val two = w.copy(graph = Graph(w.graph.nodes + a.copy(id = "other", params = a.params + (MediaOutputNode.UPSCALE to "true") + (MediaOutputNode.SCALE to "2x"))))
        val r = store.keep(bitmap(), "img_two", two, NODE_TYPES, "5", "m", "a cat", batchId = "b", batchLabel = a.id)
        val g = enlargedFlow(two, r, "sharp", 2, null, 5_000L)!!.first.graph
        assertEquals("2x", g.byId.getValue(a.id).params[MediaOutputNode.SCALE])
        assertTrue(MediaOutputNode.autoUpscales(g.byId.getValue(a.id)))
        assertEquals("the other as it was", two.graph.byId["other"], g.byId["other"])
    }

    /** ⚠ A phone with no room for a copy: the picture, prompt and seed still come. */
    @Test
    fun usingAPictureWorksWithoutRoomForACopy() {
        val sent = File(app.filesDir, "sent").apply { deleteRecursively(); writeText("full") }
        try {
            val r = store.keep(bitmap(), "img_full", flow(), NODE_TYPES, "1", "m", "a cat")
            val path = store.imageFile(r.id).absolutePath
            val w = flow()
            vm.updateCanvas(vm.canvas.copy(workflow = w))
            val typed = w.graph.nodes.first { it.type == "core.prompt" }.id
            vm.applyTransfer(mapOf(com.abrah.nightmare.ui.TransferItem.Picture(path) to com.abrah.nightmare.ui.NEW_IMAGE_NODE, com.abrah.nightmare.ui.TransferItem.Prompt("a red fox") to typed), append = false)
            until { vm.canvas.workflow.graph.nodes.any { it.params["uri"] == path } }
            assertEquals(path, vm.canvas.workflow.graph.nodes.first { it.type == "core.image" }.params["uri"])
            assertEquals("a red fox", vm.canvas.workflow.graph.byId.getValue(typed).params["prompt"])
        } finally { sent.delete() }
    }

    /** ⚠ On a full phone the copy made for a picture that then was not kept took the room of the next. */
    @Test
    fun aPictureThatWasNotKeptLeavesNoCopy() {
        val out = defaultWorkflow().graph.nodes.first { it.type == MediaOutputNode.name }.id
        val four = defaultWorkflow().let { w -> w.copy(graph = w.graph.withParams(out, mapOf(MediaOutputNode.UPSCALE to "true", MediaOutputNode.SCALE to "4x"))) }
        val r = store.keep(bitmap(), "img_lost", four, NODE_TYPES, "6", "m", "a cat")
        vm.enlargeOpens = { true }
        vm.enlargeRuns = { _, _ -> GraphRun(emptyList(), mapOf("upscale" to Value.Image("gone from memory", 64, 32)), 10) }
        org.robolectric.shadows.ShadowToast.reset()
        vm.upscaleResult(r.id, UpscalerCatalog.ALL.first().id, 2)
        until { !vm.busy && org.robolectric.shadows.ShadowToast.shownToastCount() > 1 }
        assertFalse(org.robolectric.shadows.ShadowToast.showedToast(app.getString(R.string.upscale_kept)))
        assertEquals(emptyList<File>(), File(app.filesDir, "sent").listFiles().orEmpty().toList())
    }

    @Test
    fun aSingleRunIsKeptWithNothingArmed() {
        val src = File("src/main/java/com/abrah/nightmare/HarnessViewModel.kt").readText()
        assertTrue("MediaOutputNode.nameUpscaler(BatchParams.released(it.graph))" in src.substringAfter("private fun runCanvas(auto: Boolean)").substringBefore("private fun runBatch"))
    }

    @Test
    fun theFilterReadsWhatTheItemKeeps() {
        val little = Workflow(Graph(listOf(Node(ULTRAFIX_NODE, "core.image", params = mapOf("uri" to "/x.png")))), emptyMap())
        val fixed = vm.resultTags(store.keep(bitmap(), "img_fixed", little, NODE_TYPES, "3", "The model", "a red fox"))
        assertTrue("a red fox" in fixed.prompt && "a red fox" in fixed.text)
        assertEquals(setOf("The model"), fixed.models)
        val photo = store.keep(bitmap(), "img_photo", little, NODE_TYPES, null, "The model", "text left on the canvas")
        assertEquals("a photo no model drew", emptySet<String>(), vm.resultTags(photo).models)
        assertEquals(setOf("otherMix"), vm.resultTags(store.keep(bitmap(), null, flow(), NODE_TYPES, "9", "otherMix", "a cat")).models)
        assertEquals("one that named none", emptySet<String>(), vm.resultTags(store.keep(bitmap(), null, flow(), NODE_TYPES, "9", null, "a cat")).models)
    }

    /** ⚠ The copy of an enlarged picture is still that Output's: enlarged again, the other Output got the scale. */
    @Test
    fun ofTwoOutputsTheSameOneIsEnlargedTwice() {
        val w = defaultWorkflow()
        val a = w.graph.nodes.first { it.type == MediaOutputNode.name }
        val two = w.copy(graph = Graph(w.graph.nodes + a.copy(id = "other", params = a.params + (MediaOutputNode.UPSCALE to "true") + (MediaOutputNode.SCALE to "2x"))))
        val once = enlarged(store.keep(bitmap(), "img_first", two, NODE_TYPES, "5", "m", "a cat", batchId = "b", batchLabel = a.id))
        assertEquals("an item of its own", a.id to null, once.batchLabel to once.batchId)
        val g = store.flow(enlarged(once).id)!!.workflow.graph
        assertEquals("4x", g.byId.getValue(a.id).params[MediaOutputNode.SCALE])
        assertEquals("2x", g.byId.getValue("other").params[MediaOutputNode.SCALE])
        // ⚠ A sweep's label is no Output.
        assertEquals("", enlarged(store.keep(bitmap(), "img_sweep", flow(), NODE_TYPES, "5", "m", "a cat", batchId = "b2", batchLabel = "seed 5")).batchLabel)
    }

    /** ⭐ A Cancel that left one picture of two Outputs says which one it was, too. */
    @Test
    fun oneOfTwoOutputsIsKeptUnderItsName() {
        val w = defaultWorkflow()
        val a = w.graph.nodes.first { it.type == MediaOutputNode.name }
        val on = a.copy(params = a.params + (MediaOutputNode.AUTOSAVE to "true"))
        val two = w.copy(graph = Graph(w.graph.nodes.map { if (it.id == a.id) on else it } + on.copy(id = "other")))
        vm.updateCanvas(vm.canvas.copy(workflow = two))
        val image = vm.ops.images.put(bitmap())
        vm.keepLanded(mapOf(a.id to Value.Image(image, 32, 16)), two)
        assertEquals(a.id to null, keptAs(image).let { it.batchLabel to it.batchId })
    }

    /** ⚠ An item imported before 1.6.494 has no mark: a look on it was kept under the model selected at the import. */
    @Test
    fun aLookOnAnOlderImportNamesItsOwnModel() {
        val out = defaultWorkflow().graph.nodes.first { it.type == MediaOutputNode.name }.id
        val w = defaultWorkflow().let { it.copy(graph = it.graph.withParams(out, mapOf(MediaOutputNode.AUTOSAVE to "true"))) }
        // ⚠ Not of one colour: the look must change something.
        val dull = bitmap().also { b -> for (x in 0 until 32) for (y in 0 until 16) b.setPixel(x, y, android.graphics.Color.rgb(90 + x, 80 + y, 100)) }
        val old = store.keep(dull, null, w, NODE_TYPES, "9", "otherMix", "a cat")
        vm.openResultFlow(old.id)
        until { vm.canvas.previews[out] != null }
        vm.updateCanvas(vm.canvas.setParam(out, MediaOutputNode.AUTO_COLOR, "true"))
        until { vm.kept.any { it.id != old.id } }
        val look = vm.kept.first { it.id != old.id }
        assertEquals("otherMix", com.abrah.nightmare.canvas.ResultNotes.madeWith(look))
        assertEquals("otherMix", info(look)[model])
    }
}
