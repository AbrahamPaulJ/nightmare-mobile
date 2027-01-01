package com.abrah.nightmare

import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.canvas.RECIPES
import com.abrah.nightmare.canvas.Refusal
import com.abrah.nightmare.canvas.opensWith
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.cancel
import com.abrah.nightmare.ui.GEN2_LABEL
import com.abrah.nightmare.ui.ModelRow
import com.abrah.nightmare.ui.cardLine
import com.abrah.nightmare.ui.flowChipLabel
import com.abrah.nightmare.ui.modelChipLabel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** ⭐ Krea 2 Turbo and Fibo 2.0 Edit Turbo on the 8 Gen 2 ([Build.gen2Too]): that chip alone, experimental, Fibo's edit up to 1024x1024. */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
class Gen2KreaFiboTest {
    private val krea = ModelCatalog.byId("krea2_turbo")!!
    private val fibo = ModelCatalog.byId("fibo2_edit_turbo")!!
    private val ideogram46 = ModelCatalog.byId("ideogram_46_dev")!!
    private val kreaEdits = listOf("krea2_edit", "krea2_identity_edit").map { ModelCatalog.byId(it)!! }
    private val klein = ModelCatalog.byId("flux2_klein_4b")!!
    private val edit = RECIPES.first { it.id == "flux_edit" }

    private fun caps(soc: String, arch: Int = 73, vtcm: Int = 8, gb: Long = 11) =
        DeviceProbe.Caps(arch, vtcm, measured = true, soc = soc, ramBytes = gb shl 30)
    private val gen2 = caps("SM8550")
    private val otherV73 = listOf(caps("SM7675"), caps("SM8635", vtcm = 4), caps("SM8735"), caps("SM7750", vtcm = 4), caps("SM7635"), caps("SM9999"))

    @get:org.junit.Rule
    val tmp = org.junit.rules.TemporaryFolder()

    @After
    fun reset() {
        DeviceProbe.measuredForTest(null)
        DeviceProbe::class.java.getDeclaredField("hmxBad").apply { isAccessible = true }.setBoolean(DeviceProbe, false)
    }

    @Test
    fun theTwoOpenOnThe8Gen2AndOnNoOtherChipOfItsGeneration() {
        for (m in listOf(krea, fibo)) {
            for (soc in listOf("SM8550", "SM8550P", "QCS8550", "QCM8550")) {
                val c = caps(soc)
                assertNotNull("${m.id} on $soc", m.buildFor(c))
                assertTrue(m.v73ExperimentalOn(c))
                assertEquals(Refusal(R.string.moss_experimental, listOf("8 Gen 2")), cardLine(ModelRow(m, m.buildFor(c), false, false), c))
                assertEquals(GEN2_LABEL, modelChipLabel(m, c))
                assertFalse("16-bit there", DitRoute.int8(m, c, RunOn.AUTO))
            }
            for (c in otherV73) {
                assertNull("${m.id} on ${c.soc}", m.buildFor(c))
                assertFalse(m.v73ExperimentalOn(c))
                assertEquals("${c.soc} is not counted in", "8 Gen 3+", modelChipLabel(m, c))
            }
            for (c in listOf(caps("SM8650", 75), caps("SM8750", 79))) assertEquals(c.soc, GEN2_LABEL, modelChipLabel(m, c))
            assertEquals(Refusal(R.string.not_on_chip, listOf("7+ Gen 3")), cardLine(ModelRow(m, null, false, false), otherV73[0]))
            assertNull("8 GB", m.buildFor(caps("SM8550", gb = 7)))
            assertTrue("8 GB is told the RAM", m.ramNeeded(caps("SM8550", gb = 7)) > 0)
            val gen3 = caps("SM8650", 75)
            assertNotNull(m.buildFor(gen3))
            assertFalse(m.v73ExperimentalOn(gen3))
        }
        for (id in listOf("fibo2_dev", ModelCatalog.RMBG3, "qwen_image_2_1", "flux3_klein")) assertNull(id, ModelCatalog.byId(id)!!.buildFor(gen2))
        DeviceProbe::class.java.getDeclaredField("hmxBad").apply { isAccessible = true }.setBoolean(DeviceProbe, true)
        assertNull("its fp16 unit failed", krea.buildFor(gen2))
    }

    /** ⭐ The Krea edits open on the 8 Gen 2 as Krea 2 Turbo does, by the list and by Edit an image, and on no other v73 chip ([ModelCatalog.KREA_EDITS_ON_GEN2]). */
    @Test
    fun theKreaEditsOpenOnThe8Gen2AndOnNoOtherChipOfItsGeneration() {
        for (m in kreaEdits) {
            assertNotNull(m.id, m.buildFor(gen2)); assertTrue(m.id, m.v73ExperimentalOn(gen2)); assertEquals(GEN2_LABEL, modelChipLabel(m, gen2))
            assertTrue("offered by Edit an image", m in edit.v73Here(gen2) + edit.v73Specs(gen2))
            assertNull("8 GB", m.buildFor(caps("SM8550", gb = 7)))
        }
        for (c in otherV73) {
            for (m in kreaEdits) { assertNull("${m.id} on ${c.soc}", m.buildFor(c)); assertFalse(m.v73ExperimentalOn(c)) }
            assertTrue(c.soc, (edit.v73Here(c) + edit.v73Specs(c)).none { it in kreaEdits })
        }
        for (m in kreaEdits) for (c in listOf(caps("SM8650", 75), caps("SM8750", 79))) {
            assertNotNull("${m.id} on ${c.soc}", m.buildFor(c)); assertEquals(GEN2_LABEL, modelChipLabel(m, c))
        }
        assertEquals("the texts go with it", ModelCatalog.KREA_EDITS_ON_GEN2, "8 Gen 2" in ApplicationProvider.getApplicationContext<android.app.Application>().getString(R.string.models_family_krea2edit))
    }

    /** ⭐ A bin in the chip's name is still that chip; a longer number is not. */
    @Test
    fun anSm8550WithItsBinInTheNameIsAnSm8550() {
        for (s in listOf("SM8550-AC", "SM8550AC", "SM8550_AC", "SM8550 AC")) assertEquals(s, "SM8550", DeviceProbe.tabledSoc(s))
        for (s in listOf("SM8550", "SM8550P", "QCS8550", "SM85501", "SM8650", "SM8650-AC", "")) assertEquals(s, DeviceProbe.tabledSoc(s))
    }

    /** ⭐ The built-in Fibo's edit; the Krea edits have their own ([aBiggerEditIsRefusedAtRunAndABiggerPictureIsNot]). An import, a picture from a prompt and Krea 2 Turbo keep every size, as Qwen Turbo and MOSS there. */
    @Test
    fun onlyFibosEditStopsAt1024x1024() {
        val ctx = ApplicationProvider.getApplicationContext<android.app.Application>()
        assertEquals(1024 * 1024, ModelCatalog.gen2EditMaxPixels(fibo.id, gen2))
        for (id in listOf(krea.id, "my_fibo_import", "qwen_image_2_1_turbo")) assertNull(id, ModelCatalog.gen2EditMaxPixels(id, gen2))
        for (c in otherV73 + caps("SM8650", 75) + caps("SM8750", 79)) assertNull(c.soc, ModelCatalog.gen2EditMaxPixels(fibo.id, c))
        DeviceProbe.measuredForTest(gen2)
        for (m in listOf(krea, fibo)) {
            assertTrue(m.serves(ctx, Res(2048, 2048)))
            assertEquals(Res(1024, 1024), m.bornAt)
            assertEquals(Res(1536, 1536), ModelCatalog.keptSize(m, 1536, 1536))
        }
    }

    /** ⚠ At Run: a photo at 960x1280 is refused before anything starts; the same size from a prompt alone is not. */
    @Test
    fun aBiggerEditIsRefusedAtRunAndABiggerPictureIsNot() {
        DeviceProbe.measuredForTest(gen2)
        val said = "8 Gen 2"
        assertTrue(ran(SdSampler.FIBO2.name, fibo.id, "image", 960, 1280)!!.contains(said))
        assertTrue("a reference alone is an edit", ran(SdSampler.FIBO2.name, fibo.id, "reference", 960, 1280)!!.contains(said))
        assertTrue("inpaint too", ran(SdSampler.FIBO2_INPAINT.name, fibo.id, "image", 960, 1280)!!.contains(said))
        assertNull("in any shape", ran(SdSampler.FIBO2.name, fibo.id, "image", 768, 1344))
        assertNull("no picture", ran(SdSampler.FIBO2.name, fibo.id, null, 960, 1280))
        assertNull("an import keeps what it could do", ran(SdSampler.FIBO2.name, "my_fibo_import", "image", 960, 1280))
        // ⭐ The Krea edits start and stop at 640x640 there, in any shape; from words alone every size goes.
        for (m in kreaEdits) {
            assertEquals(m.id, Res(640, 640), m.bornAt)
            assertNull(m.id, ran(SdSampler.KREA2_EDIT.name, m.id, "image", 640, 640))
            assertNull(m.id, ran(SdSampler.KREA2_EDIT.name, m.id, "image", 512, 768))
            assertTrue(m.id, ran(SdSampler.KREA2_EDIT.name, m.id, "image", 768, 768)!!.contains(said))
            assertTrue(m.id, ran(SdSampler.KREA2_EDIT.name, m.id, "image", 1024, 768)!!.contains(said))
            assertNull(m.id, ran(SdSampler.KREA2_EDIT.name, m.id, null, 1024, 1024))
        }
        assertNull("Krea", ran(SdSampler.KREA2.name, krea.id, "image", 960, 1280))
        DeviceProbe.measuredForTest(caps("SM8650", 75))
        assertNull("the 8 Gen 3", ran(SdSampler.FIBO2.name, fibo.id, "image", 960, 1280))
    }

    /** What Run says of [type] with a photo in [port], or null when the picture was made. */
    private fun ran(type: String, model: String, port: String?, w: Int, h: Int): String? = kotlinx.coroutines.runBlocking {
        val photo = tmp.newFile().apply { writeBytes(ditSolidPng(64, 64, 0xFF3366AA.toInt())) }
        val host = WholeRenderHost()
        val r = Executor(host, android = ApplicationProvider.getApplicationContext(), types = NODE_TYPES + SdSampler.HELD.associateBy { it.name }).run(Graph(listOf(
            Node("prompt", "core.prompt", mapOf("prompt" to "make it winter", "negative" to "")),
            Node("photo", "core.image", mapOf("uri" to photo.absolutePath)),
            Node(
                "s", type, mapOf("model" to model, "width" to "$w", "height" to "$h", "steps" to "4", "seed" to "1", MaskNode.OPS to "s0.3:0.5,0.5~0,0.02"),
                mapOf("prompt" to Source("prompt")) + (port?.let { mapOf(it to Source("photo")) } ?: emptyMap()),
            ),
        )))
        assertEquals("made or refused, never both", if (r.error == null) 1 else 0, host.renders)
        r.error?.toString()
    }

    /** ⭐ The same launch the phone test had: 2.0 GiB, weights from disk. */
    @Test
    fun theyLaunchAtTheBudgetTheyWereMeasuredAt() {
        val dev = DitMemoryPlan.Device(73, true, 11L shl 30, 5L shl 30)
        for (m in listOf(krea, fibo) + kreaEdits) {
            val req = DitMemoryPlan.Request(m, m.family, 1024, 1024)
            assertEquals(m.id, "2.0", DitMemoryPlan.plan(req, dev, null).budget)
            assertEquals(m.id, 1.75, DitMemoryPlan.plan(req, dev, "1.75").budget!!.toDouble(), 0.0)
        }
    }

    /** ⭐ Image edit there is Fibo's, Ideogram 4.6's and the Krea edits': their own Use offers it, Klein's does not, and the flow opens on Fibo with neither selected nor installed. */
    @Test
    fun imageEditOpensThereForTheModelsItNames() {
        DeviceProbe.measuredForTest(gen2)
        assertTrue(edit.runsOnDevice(gen2))
        assertEquals(GEN2_LABEL, flowChipLabel(edit, gen2))
        assertTrue(edit.opensWith(fibo, gen2))
        assertTrue(edit.opensWith(ideogram46, gen2))
        for (m in kreaEdits) assertTrue(m.id, edit.opensWith(m, gen2))
        assertFalse(edit.opensWith(klein, gen2))
        assertFalse("Krea does not edit", edit.opensWith(krea, gen2))
        assertTrue("control: Klein on an 8 Gen 3", edit.opensWith(klein, caps("SM8650", 75)))
        val node = edit.build().graph.nodes.single { it.id == "edit" }
        assertEquals(SdSampler.FIBO2.name, node.type)
        assertEquals(fibo.id, node.params["model"])
        assertEquals("1024", node.params["width"])
        assertEquals("Klein is not said to edit there", R.string.rec_what_quick, Recommended.whatOf(Recommended.Pick(Recommended.Role.EDIT, klein), gen2))
        for (c in otherV73.filter { !it.sChip } + caps("SM8550", gb = 7)) assertFalse(c.soc, edit.runsOnDevice(c))
        // ⭐ The 8s Gen 3 and 8s Gen 4: Ideogram 4.6 alone, and the flow starts with it; with 8 GB the RAM is the reason.
        for (c in listOf(caps("SM8635", vtcm = 4), caps("SM8735"))) {
            DeviceProbe.measuredForTest(c)
            assertTrue(c.soc, edit.runsOnDevice(c))
            assertTrue(c.soc, edit.opensWith(ideogram46, c))
            for (m in listOf(fibo, klein) + kreaEdits) assertFalse("${m.id} on ${c.soc}", edit.opensWith(m, c))
            val start = edit.build().graph.nodes.single { it.id == "edit" }
            assertEquals(c.soc, SdSampler.IDEOGRAM46.name, start.type)
            assertEquals(c.soc, ideogram46.id, start.params["model"])
            assertEquals(c.soc, "768", start.params["width"])
            val small = c.copy(ramBytes = 7L shl 30)
            assertFalse(c.soc, edit.runsOnDevice(small))
            assertEquals(c.soc, R.string.needs_ram_gb, com.abrah.nightmare.canvas.flowRefusal(edit, small, "8s").res)
        }
        DeviceProbe.measuredForTest(gen2)
        for (id in listOf("txt2img", "img2img")) assertTrue(id, RECIPES.first { it.id == id }.opensWith(krea, gen2))
    }

    /** ⚠⚠ A 4:3 photo set 1280x960 by itself and Run refused it. Every photo's own shape stays under the limit, and it runs. */
    @Test
    fun aPhotoDroppedIntoImageEditThereSetsASizeThatRuns() {
        for ((w, h) in listOf(400 to 300, 300 to 400, 300 to 200, 250 to 200, 160 to 90, 90 to 195, 200 to 200)) {
            val r = sizeFor(gen2, w, h)
            assertTrue("$w:$h gives $r", r.width.toLong() * r.height <= 1024 * 1024)
            assertEquals("the photo's shape", w.toDouble() / h, r.width.toDouble() / r.height, 0.06 * w / h)
            assertNull("$w:$h runs at $r", ran(SdSampler.FIBO2.name, fibo.id, "image", r.width, r.height))
        }
        assertEquals(Res(1024, 768), sizeFor(gen2, 400, 300))
        assertEquals("control: no limit on the 8 Gen 3", Res(1280, 960), sizeFor(caps("SM8650", 75), 400, 300))
    }

    /** The size the sampler has once a [w]x[h] photo was picked in a fresh Image edit with Fibo on [c]. */
    private fun sizeFor(c: DeviceProbe.Caps, w: Int, h: Int): Res {
        DeviceProbe.measuredForTest(c)
        val photo = tmp.newFile().apply { writeBytes(ditSolidPng(w, h, 0xFF3366AA.toInt())) }
        val vm = HarnessViewModel(ApplicationProvider.getApplicationContext<android.app.Application>())
        try {
            vm.openRecipe(edit)
            fun node() = vm.canvas.workflow.graph.nodes.single { it.type in IMAGE_SAMPLER_TYPES }
            vm.editCanvas { it.setParam(node().id, "model", fibo.id) }
            vm.editCanvas { it.setParam(node().inputs.getValue("image").node, "uri", photo.path) }
            val end = System.nanoTime() + 15_000_000_000L
            while (vm.pendingAutoFrame.isNotEmpty()) {
                assertTrue("the photo was never read", System.nanoTime() < end)
                org.robolectric.shadows.ShadowLooper.idleMainLooper(50, java.util.concurrent.TimeUnit.MILLISECONDS)
                Thread.sleep(5)
            }
            return Res(node().params.getValue("width").toInt(), node().params.getValue("height").toInt())
        } finally { vm.viewModelScope.cancel() }
    }

    /** ⚠ A change of model with the photo not in memory (after a restart) kept 1280x960, and Run refused it. */
    @Test
    fun aModelChangeWithThePhotoNotInMemorySetsASizeThatRuns() {
        fun changed(c: DeviceProbe.Caps, wired: Boolean): Res {
            DeviceProbe.measuredForTest(c)
            val vm = HarnessViewModel(ApplicationProvider.getApplicationContext<android.app.Application>())
            try {
                val photo = Node("photo", "core.image", mapOf("uri" to "/none/photo.png"))
                val node = Node("s", SdSampler.typeFor(klein.family, false), mapOf("model" to klein.id, "width" to "1280", "height" to "960"),
                    if (wired) mapOf("image" to Source("photo")) else emptyMap())
                vm.openWorkflow(com.abrah.nightmare.canvas.Workflow(Graph(listOf(photo, node)), emptyMap()))
                vm.applyNodeModel("s", fibo, SdSampler.typeFor(fibo.family, false), takeRecipe = false)
                val n = vm.canvas.workflow.graph.byId.getValue("s")
                assertEquals(fibo.id, n.params["model"])
                return Res(n.params.getValue("width").toInt(), n.params.getValue("height").toInt())
            } finally { vm.viewModelScope.cancel() }
        }
        assertEquals(Res(1024, 768), changed(gen2, wired = true))
        assertEquals("control: from a prompt", Res(1280, 960), changed(gen2, wired = false))
        assertEquals("control: an 8 Gen 3", Res(1280, 960), changed(caps("SM8650", 75), wired = true))
    }

    /** ⭐ The Shape list of the node's own sheet keeps to it as well, where the node reads a picture. */
    @Test
    fun theLimitHoldsForANodeThatReadsAPicture() {
        DeviceProbe.measuredForTest(gen2)
        fun node(type: String, model: String, port: String?) =
            Node("s", type, mapOf("model" to model), port?.let { mapOf(it to Source("photo")) } ?: emptyMap())
        assertEquals(1024 * 1024, ModelCatalog.editMaxPixels(node(SdSampler.FIBO2.name, fibo.id, "image")))
        assertEquals(1024 * 1024, ModelCatalog.editMaxPixels(node(SdSampler.FIBO2.name, fibo.id, "reference")))
        assertEquals(1024 * 1024, ModelCatalog.editMaxPixels(node(SdSampler.FIBO2_INPAINT.name, fibo.id, null)))
        assertNull("from a prompt", ModelCatalog.editMaxPixels(node(SdSampler.FIBO2.name, fibo.id, null)))
        assertNull("Krea", ModelCatalog.editMaxPixels(node(SdSampler.KREA2.name, krea.id, "image")))
        assertEquals("a size typed larger comes back under it", Res(1024, 768), ModelCatalog.ditFit(4f / 3f, Res(2048, 1536), 1024 * 1024))
    }

    /** ⚠ An 8 Gen 2 with 8 GB was told the chip is too old, under a text that says the 8 Gen 2 can. */
    @Test
    fun withTooLittleRamTheFlowSaysTheRam() {
        val eight = caps("SM8550", gb = 7)
        assertFalse(edit.runsOnDevice(eight))
        assertEquals(com.abrah.nightmare.canvas.Refusal(R.string.needs_ram_gb, listOf(12)), com.abrah.nightmare.canvas.flowRefusal(edit, eight, eight.soc))
        assertEquals(GEN2_LABEL, flowChipLabel(edit, eight))
        for (c in otherV73.filterNot { it.sChip }) assertEquals(c.soc, R.string.flow_unsupported, com.abrah.nightmare.canvas.flowRefusal(edit, c, c.soc).res)
        // ⭐ The 8s Gen 3 and 8s Gen 4 open it with Ideogram 4.6 from 12 GB: only the RAM can close it there.
        for (c in listOf(caps("SM8635", vtcm = 4, gb = 7), caps("SM8735", gb = 7))) {
            assertFalse(c.soc, edit.runsOnDevice(c))
            assertEquals(c.soc, com.abrah.nightmare.canvas.Refusal(R.string.needs_ram_gb, listOf(12)), com.abrah.nightmare.canvas.flowRefusal(edit, c, c.soc))
        }
    }

    /** What the engine wrote on the S25 held to v73 at 1280x1280 (2026-12-29), with the app's own marks: one block over the budget. */
    private fun refusal(need: Double, had: Double) = listOf(
        "Req Rcvd: P:[prompt removed] NP:[prompt removed] S:8 CFG:1",
        " 4000.1ms [ ERROR ] [dit] model_manager.cpp:1851 - model manager cannot make enough memory available on HTP0: " +
            "need $need MB device / $need MB budget, available 17592186044416.00 MB device / $had MB budget",
        " 4000.2ms [ ERROR ] [dit] ggml_runner.cpp:883  - krea2 segment 1/29 (krea2.blocks.0) failed during weight preparation",
    )

    /** ⭐ The size is named by the engine's refusal, never by the size alone, and never one that would fail as well. */
    @Test
    fun aRefusalForMemoryNamesTheSizeThatFits() {
        val most = 1216 * 1216
        val short = refusal(2177.73, 2048.0)
        assertEquals(Res(1216, 1216), sizeThatFits(1280, 1280, most, "2.0", 2.0, short))
        assertEquals("the picture's own shape", Res(1408, 1024), sizeThatFits(2048, 1536, most, "2.0", 2.0, short))
        assertEquals("upright", Res(1024, 1408), sizeThatFits(1536, 2048, most, "2.0", 2.0, short))
        assertEquals("wide", Res(1600, 896), sizeThatFits(2048, 1152, most, "2.0", 2.0, short))
        assertEquals("a phone that maps less", Res(1024, 1024), sizeThatFits(1280, 1280, most, "1.75", 2.0, short))
        assertEquals("it failed under the measured size", Res(1024, 1024), sizeThatFits(1152, 1152, most, "2.0", 2.0, short))
        assertNull("nothing smaller to name", sizeThatFits(1024, 1024, most, "2.0", 2.0, short))
        assertNull("another failure", sizeThatFits(2048, 2048, most, "2.0", 2.0, short.take(1)))
        assertNull("nothing was short", sizeThatFits(2048, 2048, most, "2.0", 2.0, refusal(1500.0, 2048.0)))
        assertNull("a refusal of the run before", sizeThatFits(2048, 2048, most, "2.0", 2.0, short + short.take(1)))
        for (c in otherV73 + caps("SM8650", 75)) assertNull(c.soc, ModelCatalog.gen2LargestMeasured(krea.id, c))
        assertNull("an import", ModelCatalog.gen2LargestMeasured("my_fibo_import", gen2))
        val s8 = listOf("SM8635", "SM8735").map { caps(it, 73) }
        for (c in s8 + gen2) assertEquals(c.soc, Res(1280, 960), ModelCatalog.ditLargest(2048, 1536, ModelCatalog.gen2LargestMeasured("ideogram_46_dev", c)!!))
        for (c in otherV73.filterNot { it.sChip } + caps("SM8650", 75)) assertNull(c.soc, ModelCatalog.gen2LargestMeasured("ideogram_46_dev", c))
        assertNull("an edit has no limit of its own", ModelCatalog.gen2EditMaxPixels("ideogram_46_dev", gen2))
        // ⭐ An engine started at 4 for want of memory starts again once there is enough, and only then.
        assertTrue(DitMemoryPlan.kreaLargeStale("4.25", "4", DitMemoryPlan.KREA_LARGE_NEED))
        assertFalse("still short", DitMemoryPlan.kreaLargeStale("4.25", "4", DitMemoryPlan.KREA_LARGE_NEED - 1))
        assertFalse("it has it", DitMemoryPlan.kreaLargeStale("4.25", "4.25", DitMemoryPlan.KREA_LARGE_NEED))
        assertFalse("another picture", DitMemoryPlan.kreaLargeStale(null, "4", DitMemoryPlan.KREA_LARGE_NEED))
        // ⭐ A 14.6 GB import (GitHub #206): its blocks do not fit 4.25, so the old rule, and never whole. RAM unread: 4, never whole.
        val large = DitMemoryPlan.Request(krea, krea.family, 2048, 2048)
        fun at(ditBytes: Long, free: Long, ram: Long = 12_000_000_000L) = DitMemoryPlan.plan(large.copy(ditBytes = ditBytes), DitMemoryPlan.Device(79, true, ram, free)).budget
        assertEquals("5", at(14_600_000_000L, 7_000_000_000L))
        assertEquals("5", at(14_600_000_000L, 23_000_000_000L, 24_000_000_000L))
        assertEquals("the edits' own LoRA is counted too", "4.25", at(7_300_000_000L, 7_000_000_000L))
        assertEquals("4", at(0L, 0L, 0L))
        // ⭐ Krea 2 on the 8 Elite: 2048x2048 under 4 GiB was 8 MB short (S25, 2027-01-01). A chip between the two keeps the engine's words.
        val (area, under) = ModelCatalog.largestMeasured(krea.id, caps("SM8750", 79))!!
        assertEquals(Res(1792, 1792), sizeThatFits(2048, 2048, area, "4", under, refusal(4104.0, 4096.0)))
        assertEquals("the 8 Gen 2's own", most to 2.0, ModelCatalog.largestMeasured(krea.id, gen2))
        assertNull(ModelCatalog.largestMeasured(krea.id, caps("SM8650", 75)))
    }

    /** ⭐ The whole way: Run ends with that sentence alone, and the engine's words are in what the report takes. */
    @Test
    fun runSaysTheSizeIsTooLarge() {
        val body = """{"error":{"message":"Server Err: DiT generation failed: generate_image failed","type":"server_error"}}"""
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        val host = object : OpHost by WholeRenderHost() {
            override suspend fun generate(
                prompt: String, negative: String, steps: Int, cfg: Double, seed: Int, width: Int, height: Int, imagePng: ByteArray?, denoise: Double,
                maskPng: ByteArray?, referencePngs: List<ByteArray>, loras: List<Pair<String, Double>>, onProgress: (Ops.Progress) -> Unit,
                scheduler: String?, control: DepthControl?,
            ): Ops.Result<Ops.Decoded> = Ops.Result.Err(500, body)
        }
        fun said(model: ModelSpec, type: SdSampler, w: Int, h: Int, budget: String, log: List<String>): String = kotlinx.coroutines.runBlocking {
            BackendProcess.output.clear()
            log.forEach { BackendProcess.output.addFirst(it) }
            BackendProcess.launchedForTest(null, model.id, budget)
            Executor(host, android = app, types = NODE_TYPES + SdSampler.HELD.associateBy { it.name }).run(Graph(listOf(
                Node("prompt", "core.prompt", mapOf("prompt" to "a bakery", "negative" to "")),
                Node("s", type.name, mapOf("model" to model.id, "width" to "$w", "height" to "$h", "steps" to "4", "seed" to "1"), mapOf("prompt" to Source("prompt"))),
            ))).error!!
        }
        try {
            DeviceProbe.measuredForTest(gen2)
            val short = refusal(4955.0, 2048.0)
            for ((m, t) in listOf(krea to SdSampler.KREA2, fibo to SdSampler.FIBO2)) {
                val fits = ModelCatalog.ditLargest(2048, 1536, ModelCatalog.gen2LargestMeasured(m.id)!!)
                val e = said(m, t, 2048, 1536, "2.0", short)
                assertTrue("${m.id}: $e", app.getString(R.string.dit_too_large_try, 2048, 1536, fits.width, fits.height) in e)
                assertFalse("the engine's words are not what a person reads", "DiT generation failed" in e)
                assertTrue(app.getString(R.string.dit_too_large_try, 2048, 2048, 1024, 1024) in said(m, t, 2048, 2048, "1.75", short))
                assertTrue("another failure keeps its words", "generate_image failed" in said(m, t, 2048, 2048, "2.0", short.take(1)))
            }
            DeviceProbe.measuredForTest(caps("SM8650", 75))
            assertTrue("the 8 Gen 3 as before", "DiT generation failed" in said(krea, SdSampler.KREA2, 2048, 2048, "2.75", short))
            val kept = OpFailure("generate", 500, body) { "the size" }
            assertEquals("the size", kept.message)
            assertTrue("the report keeps the engine's words: $kept", "DiT generation failed: generate_image failed" in kept.stackTraceToString())
        } finally {
            BackendProcess.output.clear()
            BackendProcess.launchedForTest(null, null, null)
        }
    }
}
