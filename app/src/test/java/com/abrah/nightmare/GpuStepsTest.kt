package com.abrah.nightmare

import com.abrah.nightmare.canvas.runsOn
import com.abrah.nightmare.ui.routeOf
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** ⭐ Anima on the GPU of a phone without a Snapdragon ([GpuSteps]): who gets it, what it downloads, and the stub. */
@RunWith(RobolectricTestRunner::class)
class GpuStepsTest {
    @get:Rule val tmp = TemporaryFolder()

    private val exynos = DeviceProbe.Caps(arch = 0, vtcmMb = 0, measured = false, soc = "s5e9945", qualcomm = false, ramBytes = 11L shl 30)
    private val turbo = ModelCatalog.byId("anima_turbo_1_2b")!!

    @Before fun on() { GpuSteps.play = false; GpuSteps.ready = true; GpuSteps.forced = false; GpuSteps.verdictForTest(GpuSteps.Verdict.UNKNOWN) }
    @After fun off() { GpuSteps.play = false; GpuSteps.ready = false; GpuSteps.forced = false; GpuSteps.verdictForTest(GpuSteps.Verdict.UNKNOWN) }

    @Test fun `both Anima Turbos run on the GPU off a Snapdragon, and nothing else does`() {
        assertEquals(GpuSteps.IDS, ModelCatalog.all.filter { GpuSteps.wants(it, exynos) }.map { it.id }.toSet())
        for (id in GpuSteps.IDS) {
            val spec = ModelCatalog.byId(id)!!
            assertEquals("GPU", routeOf(spec, exynos))
            assertEquals("GPU (ML Drift)", BackendProcess.routeWhere(spec, false, exynos))
            assertFalse("no Run on choice", DitRoute.offered(spec, exynos))
        }
    }

    @Test fun `no Snapdragon's choice changes`() {
        val chips = listOf("SM8450" to 69, "SM8550" to 73, "SM8650" to 75, "SM8750" to 79, "SM8350" to 68)
            .map { (soc, arch) -> DeviceProbe.Caps(arch = arch, vtcmMb = 8, measured = true, soc = soc, ramBytes = 11L shl 30) }
        fun all() = chips.flatMap { c -> ModelCatalog.all.map { listOf(c.soc, it.id, it.buildFor(c), routeOf(it, c), DitGpu.smallTae(it, c), it.ramNeeded(c)) } }
        val with = all()
        GpuSteps.ready = false
        assertEquals(all(), with)
    }

    @Test fun `without the engine and the program, or after a wrong test, it is not offered`() {
        GpuSteps.ready = false
        assertNull(turbo.buildFor(exynos))
        GpuSteps.ready = true
        for (v in GpuSteps.Verdict.entries) {
            GpuSteps.verdictForTest(v)
            assertEquals(v.name, v !in setOf(GpuSteps.Verdict.WRONG, GpuSteps.Verdict.SMALL, GpuSteps.Verdict.STOPPED), GpuSteps.wants(turbo, exynos))
        }
    }

    @Test fun `a phone under 8 GB is told the memory it needs`() {
        val small = exynos.copy(ramBytes = 5L shl 30)
        assertNull(turbo.buildFor(small))
        assertEquals(ModelCatalog.SMALL_RAM, turbo.ramNeeded(small))
        assertEquals(0L, turbo.ramNeeded(exynos))
    }

    @Test fun `the program's answers are read, and anything else is a failure that refuses nothing`() {
        assertEquals(GpuSteps.Verdict.FAST, GpuSteps.read("right way=1\n"))
        assertEquals(GpuSteps.Verdict.PLAIN, GpuSteps.read("right way=2"))
        assertEquals(GpuSteps.Verdict.WRONG, GpuSteps.read("wrong answers"))
        assertEquals(GpuSteps.Verdict.SMALL, GpuSteps.read("wrong small"))
        assertEquals(GpuSteps.Verdict.DRIVER, GpuSteps.read("failed the driver could not be used"))
        assertEquals(R.string.gpu_steps_driver, GpuSteps.whyNot(GpuSteps.Verdict.DRIVER))
        assertFalse(GpuSteps.Verdict.DRIVER.refuses)
        for (s in listOf("", "failed memory", "right way=3")) assertEquals(s, GpuSteps.Verdict.FAILED, GpuSteps.read(s))
        assertFalse(GpuSteps.Verdict.FAILED.refuses)
    }

    @Test fun `the download is the makers' file, the stub is what stays under the model's name`() {
        val b = turbo.buildFor(exynos)!!
        assertEquals(turbo.files.size, b.files.size)
        val dit = b.files.single { it.name == ModelSpec.DIT_WEIGHTS }
        val own = turbo.files.single { it.name == CustomModels.DIT_GGUF }
        assertEquals(own.url, dit.url)
        assertEquals(own.sourceBytes, dit.sourceBytes)
        assertEquals(GpuSteps.Stub.BYTES, dit.bytes)
        assertTrue(dit.convert != null)
        assertEquals(turbo.files.filter { it != own }, b.files.filter { it != dit })
        assertTrue("the same file each time it is asked", turbo.buildFor(exynos) === b)
        assertTrue("the stub's length is no memory", GpuSteps.loadedBytes(turbo) < 3_000_000_000L)
    }

    private fun tensors(name: String, head: String, body: ByteArray) = tmp.newFile(name).apply {
        val h = head.toByteArray()
        writeBytes(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(h.size.toLong()).array() + h + body)
    }

    private fun rows() = tensors("rows", """{"a":{"dtype":"I8","shape":[700000],"data_offsets":[0,700000]}}""", ByteArray(700_000) { ((it * 7 + it / 251) % 256).toByte() })

    @Test fun `the mark is the one the program and the engine compute`() =
        assertEquals("700071-189175320430237181", GpuSteps.Stub.mark(rows()))

    @Test fun `the stub lists every layer, keeps the text's numbers and has no others`() {
        val body = ByteArray(3000) { (it % 200 + 1).toByte() }
        val src = tensors("src", """{"__metadata__":{"x":"y"},"model.diffusion_model.blocks.0.self_attn.q_proj.weight":{"dtype":"BF16","shape":[500],"data_offsets":[0,1000]},
            "model.diffusion_model.llm_adapter.w":{"dtype":"BF16","shape":[750],"data_offsets":[1000,2500]},"model.diffusion_model.z":{"dtype":"BF16","shape":[250],"data_offsets":[2500,3000]}}""", body)
        val rows = rows()
        val out = File(tmp.root, "stub")
        assertEquals(GpuSteps.Stub.HEAD + 3004L, GpuSteps.Stub.write(src, out, rows))
        val b = out.readBytes()
        assertEquals(GpuSteps.Stub.HEAD + 3004, b.size)
        assertEquals(GpuSteps.Stub.HEAD - 8L, ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).long)
        val head = JSONObject(String(b, 8, GpuSteps.Stub.HEAD - 8))
        assertEquals(5, head.length())
        assertEquals("[3000,3004]", head.getJSONObject("model.diffusion_model.nm_stub.700071-189175320430237181").getJSONArray("data_offsets").toString())
        val want = ByteArray(3004).also { body.copyInto(it, 1000, 1000, 2500) }
        assertArrayEquals(want, b.copyOfRange(GpuSteps.Stub.HEAD, b.size))
    }

    @Test fun `another model's file is refused`() {
        val src = tensors("other", """{"double_blocks.0.w":{"dtype":"F32","shape":[1],"data_offsets":[0,4]}}""", ByteArray(4))
        assertTrue(runCatching { GpuSteps.Stub.write(src, File(tmp.root, "no"), rows()) }.exceptionOrNull() is IOException)
        assertFalse(File(tmp.root, "no").exists())
    }

    @Test fun `a model whose weights are gone is not whole`() {
        assertEquals(GpuSteps.ROWS, GpuSteps.lacks(tmp.root))
        java.io.RandomAccessFile(File(tmp.root, GpuSteps.ROWS), "rw").use { it.setLength(GpuSteps.ROWS_BYTES) }
        assertNull(GpuSteps.lacks(tmp.root))
    }

    private val ctx get() = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()

    @Test fun `the store's build never has it`() {
        GpuSteps.play = true
        assertFalse(GpuSteps.wants(turbo, exynos))
        GpuSteps.forced = true
        assertFalse(GpuSteps.wants(turbo, exynos))
        GpuSteps.verdictForTest(GpuSteps.Verdict.WRONG)
        assertFalse(GpuSteps.refused(turbo, exynos))
    }

    @Test fun `it works from a prompt alone`() {
        assertTrue(turbo.textOnlyOn(exynos))
        assertTrue("a prompt", SdSampler.takes(false, turbo, exynos))
        assertFalse("a mask", SdSampler.takes(true, turbo, exynos))
        assertEquals(emptySet<String>(), ModelFeatures.told(turbo).let { GpuSteps.forced = true; ModelFeatures.told(turbo) })
        val flows = com.abrah.nightmare.canvas.RECIPES.filter { it.runsOn(turbo) }.map { it.id }
        assertTrue(flows.toString(), "txt2img" in flows && "img2img" !in flows && "inpaint" !in flows)
        GpuSteps.ready = false
        assertTrue("as before elsewhere", com.abrah.nightmare.canvas.RECIPES.filter { it.runsOn(turbo) }.map { it.id }.containsAll(listOf("txt2img", "img2img", "inpaint")))
    }

    @Test fun `Fix faces is neither shown nor run`() {
        val type = NODE_TYPES[SdSampler.typeFor(turbo.family, inpaint = false)] as SdSampler
        val node = Node("s", type.name, params = mapOf("model" to turbo.id, com.abrah.nightmare.detail.Detailer.FIX_FACES to "true"))
        assertTrue(type.detailWanted(node))
        GpuSteps.forced = true
        assertFalse(type.detailWanted(node))
        assertTrue(com.abrah.nightmare.canvas.hiddenKnob(node, com.abrah.nightmare.detail.Detailer.FIX_FACES))
    }

    @Test fun `a new node starts at 512, where the other phones start as before`() {
        assertEquals(Res(512, 512), ModelCatalog.cpuStart(turbo, exynos))
        GpuSteps.ready = false
        assertNull(ModelCatalog.cpuStart(turbo, exynos))
    }

    @Test fun `a start that fails leaves the 8 Gen 1's setting alone and says its own reason`() {
        Prefs.setLowRam(ctx, Prefs.KEY_V69_NPU, true)
        val said = BackendProcess.gpuStepsFailure(ctx, IOException("This phone's GPU could not finish its test."))
        assertEquals("This phone's GPU could not finish its test.", said.why)
        assertEquals("cancelled", BackendProcess.gpuStepsFailure(ctx, ModelInstaller.Cancelled()).why)
        assertTrue(Prefs.v69Npu)
    }

    private fun failed(why: String) = listOf("[ERROR] gpu steps: an older one, no answer in time; its log: /x", "Req Rcvd", "[ERROR] gpu steps: $why; its log: /x/gpu_steps.log", "DiT generation failed")

    @Test fun `the engine's words say why a picture did not come`() {
        val e = GpuSteps.End.entries.associateBy { it.name }
        assertEquals(e["MEMORY"], GpuSteps.end(failed("a step failed, the program ended without a word")))
        assertEquals(e["STORAGE"], GpuSteps.end(failed("the numbers cannot be written, is the storage full?")))
        assertEquals(e["STORAGE"], GpuSteps.end(failed("a step failed, \"error storage: 2 GB are needed\"")))
        assertEquals(e["SILENT"], GpuSteps.end(failed("a step failed, no answer in time")))
        assertEquals(e["OTHER"], GpuSteps.end(failed("a step failed, \"error the answer: numbers that are not finite\"")))
        assertNull("an older request's", GpuSteps.end(listOf("[ERROR] gpu steps: a step failed, no answer in time; its log: /x", "Req Rcvd", "fine")))
        assertNull("a Cancel is no failure", GpuSteps.end(listOf("Req Rcvd", "gpu steps: cancelled after 2.0s, stopped")))
    }

    @Test fun `two failures in a row close it, one does not, nor two with a picture between them`() {
        GpuSteps.worked()
        val log = failed("a step failed, no answer in time")
        assertFalse(GpuSteps.failed(ctx, log))
        GpuSteps.worked()
        assertFalse(GpuSteps.failed(ctx, log))
        assertTrue(GpuSteps.wants(turbo, exynos))
        assertTrue(GpuSteps.failed(ctx, log))
        assertFalse(GpuSteps.wants(turbo, exynos))
        assertEquals(R.string.gpu_steps_closed, GpuSteps.whyNot())
        GpuSteps.load(ctx)
        assertEquals("kept over a restart", GpuSteps.Verdict.STOPPED, GpuSteps.verdict)
    }

    @Test fun `memory and storage never close it`() {
        GpuSteps.worked()
        for (why in listOf("a step failed, the program ended without a word", "the numbers cannot be written, is the storage full?"))
            repeat(5) { assertFalse(GpuSteps.failed(ctx, failed(why))) }
        assertTrue(GpuSteps.wants(turbo, exynos))
    }

    @Test fun `the model's step is measured, and broken or missing numbers are below everything`() {
        val want = FloatArray(1000) { kotlin.math.sin(it * 0.7f) }
        assertEquals(40.0, GpuSteps.near(want, FloatArray(1000) { want[it] * 1.01f }), 0.1)
        assertTrue(GpuSteps.near(want, FloatArray(1000) { want[(it + 1) % 1000] }) < 10)
        assertTrue(GpuSteps.near(want, want.copyOf().also { it[7] = Float.NaN }) < 0)
        assertTrue(GpuSteps.near(want, want.copyOf(999)) < 0)
    }

    @Test fun `the download goes only after the converter's own end`() {
        val last = "448 layers in 8 bit, 119 as they were, ${GpuSteps.ROWS_BYTES} bytes"
        assertTrue(GpuSteps.whole(GpuSteps.Ended(listOf(last), 0), GpuSteps.ROWS_BYTES))
        assertFalse("exit", GpuSteps.whole(GpuSteps.Ended(listOf(last), 1), GpuSteps.ROWS_BYTES))
        assertFalse("no last line", GpuSteps.whole(GpuSteps.Ended(emptyList(), 0), GpuSteps.ROWS_BYTES))
        assertFalse("too short", GpuSteps.whole(GpuSteps.Ended(listOf(last), 0), GpuSteps.ROWS_BYTES - 1))
    }

    @Test fun `the stub counts as what it takes, and a move keeps its holes out of the way`() {
        val dit = turbo.buildFor(exynos)!!.files.single { it.name == ModelSpec.DIT_WEIGHTS }
        assertTrue("2.25 GB are made, not 4.2", dit.madeBytes in 2_200_000_000L..2_300_000_000L)
        assertEquals("every other file as before", emptyList<RemoteFile>(), ModelCatalog.all.flatMap { it.files }.filter { it.madeBytes != it.bytes })
        val src = tmp.newFile("holes").also { f -> java.io.RandomAccessFile(f, "rw").use { it.setLength(5L shl 20); it.seek(3L shl 20); it.write(ByteArray(10) { 7 }) } }
        val out = File(tmp.root, "copied")
        var wrote = 0L
        ModelStorage.copyHoles(src, out, { false }) { wrote += it }
        assertArrayEquals(src.readBytes(), out.readBytes())
        assertEquals(1L shl 20, wrote)
        assertEquals("a file of another model", 10L, GpuSteps.onDisk(tmp.newFile(ModelSpec.DIT_WEIGHTS).apply { writeBytes(ByteArray(10)) }))
    }

    @Test fun `a picture drawn this way names no LoRA, one from elsewhere keeps it`() {
        val p = mapOf(SdSampler.LORAS to "a:1", "steps" to "10")
        assertEquals(mapOf("steps" to "10"), GpuSteps.told(p, GpuSteps.WHERE))
        assertEquals(p, GpuSteps.told(p, "NPU"))
        assertEquals(p, GpuSteps.told(p, null))
    }

    @Test fun `every report holds the GPU's own log, whatever model is in use`() {
        File(ctx.cacheDir, "gpu-steps").mkdirs()
        File(ctx.cacheDir, "gpu-steps/gpu_test.log").writeText("GPU some chip\nexit 0: wrong answers\n")
        assertTrue("exit 0: wrong answers" in ErrorReport.build(ctx, "no", emptyList(), emptyList()))
        GpuSteps.ready = false
        assertFalse("exit 0: wrong answers" in ErrorReport.build(ctx, "no", emptyList(), emptyList()))
    }
}
