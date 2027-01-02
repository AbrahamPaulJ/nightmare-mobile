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
    @After fun off() { GpuSteps.play = false; GpuSteps.ready = GpuSteps.ON; GpuSteps.forced = false; GpuSteps.verdictForTest(GpuSteps.Verdict.UNKNOWN) }

    @Test fun `both Anima Turbos run on the GPU off a Snapdragon, and nothing else does`() {
        assertEquals(GpuSteps.IDS, ModelCatalog.all.filter { GpuSteps.wants(it, exynos) }.map { it.id }.toSet())
        for (id in GpuSteps.IDS) {
            val spec = ModelCatalog.byId(id)!!
            assertEquals("GPU", routeOf(spec, exynos))
            assertEquals("GPU (ML Drift)", BackendProcess.routeWhere(spec, false, exynos))
            assertFalse("no Run on choice", DitRoute.offered(spec, exynos))
        }
    }

    /** ⚠ The owner's word, 2027-01-02: this way is experimental, and every card of it says so. A phone that names no chip said nothing. */
    @Test fun `each card of it says experimental, on every chip, before the download and after it`() {
        for (soc in listOf("s5e9945", "Tensor G4", "MT6989", "a chip nobody knows", "")) for (id in GpuSteps.IDS) for (installed in listOf(false, true)) {
            val caps = exynos.copy(soc = soc)
            val spec = ModelCatalog.byId(id)!!
            val said = com.abrah.nightmare.ui.cardLine(com.abrah.nightmare.ui.ModelRow(spec, spec.buildFor(caps), installed, false), caps)
            assertEquals("$soc $id $installed", R.string.experimental_on, said?.res)
            assertTrue("the name of $soc", said!!.args.single().toString().isNotBlank())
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

    /** ⚠ "Wrong answers" closes the models for good; a way that ran out of memory has given none. */
    @Test fun `a way that ran out of memory is not a wrong answer`() {
        val log = "0.9 s way 1: exit 10\n1.9 s STOPPED: only 890 MB of memory left\n2.0 s way 2: exit 3\n"
        assertEquals(GpuSteps.Verdict.FAILED, GpuSteps.read("wrong answers", log))
        assertEquals(GpuSteps.Verdict.FAILED, GpuSteps.read("wrong small", log.replace("exit 10", "exit 11")))
        assertEquals("both ways ended by themselves", GpuSteps.Verdict.WRONG, GpuSteps.read("wrong answers", "way 1: exit 10\nway 2: exit 11\n"))
        assertEquals("the second way is right", GpuSteps.Verdict.PLAIN, GpuSteps.read("right way=2", "way 1: exit 3\nway 2: exit 0\n"))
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
        assertEquals("the program's own stop, before Android's", e["MEMORY"], GpuSteps.end(failed("a step failed, \"error memory: only 900 MB left\"")))
        assertEquals("its own clock", e["SILENT"], GpuSteps.end(failed("a step failed, \"error time: 840 seconds are over\"")))
        assertEquals("a place is no reason", e["OTHER"], GpuSteps.end(failed("a step failed, \"error the file: /storage/emulated/0/x\"").map { it.replace("/x/gpu_steps.log", "/storage/emulated/0/gpu_steps.log") }))
        assertEquals(e["OTHER"], GpuSteps.end(failed("a step failed, \"error the answer: numbers that are not finite\"")))
        assertNull("an older request's", GpuSteps.end(listOf("[ERROR] gpu steps: a step failed, no answer in time; its log: /x", "Req Rcvd", "fine")))
        assertNull("a Cancel is no failure", GpuSteps.end(listOf("Req Rcvd", "gpu steps: cancelled after 2.0s, stopped")))
    }

    @Test fun `two failures in a row close it, one does not, nor two with a picture between them`() {
        GpuSteps.worked(); GpuSteps.takeClosed()
        fun log() = failed("a step failed, no answer in time")
        val silent = ctx.getString(R.string.gpu_steps_silent)
        assertEquals(silent, GpuSteps.failed(ctx, log(), START))
        GpuSteps.worked()
        assertEquals(silent, GpuSteps.failed(ctx, log(), START))
        assertTrue(GpuSteps.wants(turbo, exynos))
        assertFalse(GpuSteps.takeClosed())
        assertEquals(ctx.getString(R.string.gpu_steps_closed), GpuSteps.failed(ctx, log(), START))
        assertFalse(GpuSteps.wants(turbo, exynos))
        assertTrue("the engine is stopped", GpuSteps.takeClosed())
        assertFalse("once", GpuSteps.takeClosed())
        GpuSteps.load(ctx)
        assertEquals("kept over a restart", GpuSteps.Verdict.STOPPED, GpuSteps.verdict)
    }

    /** ⚠ The line stays in the engine's log: a request that was refused, or never sent, would read it again. */
    @Test fun `one failure is counted once, whatever fails after it`() {
        GpuSteps.worked()
        val log = failed("a step failed, no answer in time")
        assertEquals(ctx.getString(R.string.gpu_steps_silent), GpuSteps.failed(ctx, log, START))
        repeat(3) { assertNull(GpuSteps.failed(ctx, log + "[ERROR] another request was refused", START, GpuSteps.line(log))) }
        assertNull("no line of this way at all", GpuSteps.failed(ctx, listOf("Req Rcvd", "[ERROR] DiT generation failed"), START))
        assertTrue(GpuSteps.wants(turbo, exynos))
        // ⚠ Nowhere but at the sampler's own request: a failed upscale after it is an upscale's.
        val src = File("src/main/java/com/abrah/nightmare")
        assertEquals(listOf("Fused.kt"), src.walkTopDown().filter { f -> f.extension == "kt" && f.readText().let { "GpuSteps.failed(" in it || "GpuSteps.worked(" in it || "GpuSteps.end(" in it } }.map { it.name }.toList())
    }

    private val START = 512 * 512
    private val gone = "[ERROR] gpu steps: the program does not go, it hangs in the driver"
    private val held = listOf("Req Rcvd", "[ERROR] gpu steps: the program of before still hangs in the driver", "DiT generation failed")

    /** ⚠ While it hangs every request ends at once: a Cancel and two taps on Run closed both models. */
    @Test fun `a program that still hangs in the driver is said, and counts once, where it hung`() {
        GpuSteps.worked()
        val said = ctx.getString(R.string.gpu_steps_held)
        // a Cancel: nothing of it counts, not even where its late line comes in the next request
        assertNull(GpuSteps.failed(ctx, listOf("Req Rcvd", "gpu steps: cancelled after 20.0s, the program had to be ended", gone), START))
        assertNull("the cancelled one's late line alone", GpuSteps.failed(ctx, listOf("Req Rcvd", gone, "DiT generation failed"), START))
        repeat(3) { assertEquals(said, GpuSteps.failed(ctx, held, START)) }
        assertEquals(said, GpuSteps.failed(ctx, listOf("Req Rcvd", gone) + held.drop(1), START))
        // a request that hung: its own reason, once, though the last line is the other
        val hung = failed("a step failed, no answer in time").let { it.dropLast(1) + gone + it.last() }
        assertEquals(ctx.getString(R.string.gpu_steps_silent), GpuSteps.failed(ctx, hung, START))
        repeat(3) { assertEquals(said, GpuSteps.failed(ctx, hung + held, START, GpuSteps.line(hung))) }
        assertTrue(GpuSteps.wants(turbo, exynos))
        assertEquals("the second that hung", ctx.getString(R.string.gpu_steps_closed), GpuSteps.failed(ctx, hung + held + hung, START, GpuSteps.line(hung + held)))
    }

    /** ⚠ Our own notice asks for a smaller size: two tries at a large one closed a model that draws at 512. */
    @Test fun `a picture larger than the start size never closes it`() {
        GpuSteps.worked()
        fun log() = failed("a step failed, no answer in time")
        repeat(4) { assertEquals(ctx.getString(R.string.gpu_steps_silent), GpuSteps.failed(ctx, log(), 768 * 768)) }
        assertEquals("the first that counts", ctx.getString(R.string.gpu_steps_silent), GpuSteps.failed(ctx, log(), 448 * 576))
        assertTrue(GpuSteps.wants(turbo, exynos))
        assertEquals(ctx.getString(R.string.gpu_steps_closed), GpuSteps.failed(ctx, log(), START))
    }

    /** ⚠ The place is the new one from the move's start: a stub there without its rows was deleted at the next Run, and its 4.2 GB with it. */
    @Test fun `a move that stops half way leaves no stub without its weights, and can be ended later`() {
        val src = tmp.newFolder("half"); val dst = tmp.newFolder("there")
        val m = File(src, "models/a").apply { mkdirs() }; val n = File(dst, "models/a")
        val names = listOf(ModelSpec.DIT_WEIGHTS, GpuSteps.ROWS, "a.txt", "vae.safetensors")
        for (f in names) File(m, f).writeText(f)
        try {
            for (stop in 1..3) {
                var moved = 0
                ModelStorage.rename = { a, b -> if (moved++ == 1) throw IOException("stopped"); a.renameTo(b) }
                assertTrue(runCatching { ModelStorage.moveRoots(src, dst, {}, { false }) }.exceptionOrNull() is IOException)
                assertEquals("files there after stop $stop", stop, n.list()!!.size)
                assertFalse("the stub before its weights", File(n, ModelSpec.DIT_WEIGHTS).exists())
            }
            ModelStorage.rename = { a, b -> a.renameTo(b) }
            assertEquals(emptyList<File>(), ModelStorage.moveRoots(src, dst, {}, { false }))
            for (f in names) assertEquals(f, File(n, f).readText())
        } finally { ModelStorage.rename = { a, b -> a.renameTo(b) } }
    }

    @Test fun `memory and storage never close it, and do not count towards it`() {
        GpuSteps.worked()
        for (why in listOf("a step failed, the program ended without a word", "a step failed, \"error memory: only 900 MB left\"", "the numbers cannot be written, is the storage full?"))
            repeat(5) { assertFalse(why, GpuSteps.failed(ctx, failed(why), START) == ctx.getString(R.string.gpu_steps_closed)) }
        assertEquals("the first that counts", ctx.getString(R.string.gpu_steps_silent), GpuSteps.failed(ctx, failed("a step failed, no answer in time"), START))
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

    @Test fun `a wrong sum with the makers' own bytes before it is the processor's, with others a damaged download`() {
        val k = GpuSteps.Known("rows", "source", "step")
        var read = 0
        fun judge(whole: Boolean, code: Int, rows: String, source: String) = GpuSteps.judge(whole, code, k, { rows }) { read++; source }
        assertEquals(GpuSteps.Made.RIGHT, judge(true, 0, "rows", "other"))
        assertEquals("4 GB are read only where it matters", 0, read)
        assertEquals("the model's step decides", GpuSteps.Made.OTHER_SUM, judge(true, 0, "other", "source"))
        assertEquals(GpuSteps.Made.DAMAGED, judge(true, 0, "other", "other"))
        assertEquals("numbers the converter refused", GpuSteps.Made.DAMAGED, judge(false, 1, "", "other"))
        assertEquals("full storage: the download stays", GpuSteps.Made.FAILED, judge(false, 1, "", "source"))
        assertEquals("ended by Android", GpuSteps.Made.FAILED, judge(false, 137, "", "other"))
    }

    @Test fun `the step after a download waits while something renders, or memory is short`() {
        var ran = 0
        try {
            ErrorReport.availableForTest = 4_000_000_000L
            assertTrue(RunLock.tryAcquire("canvas"))
            assertFalse(ModelInstaller.alone(GpuSteps.MIN_FREE_RAM) { ran++ })
            assertEquals("the run keeps its lock", "canvas", RunLock.heldBy)
            RunLock.release("canvas")
            assertTrue(ModelInstaller.alone(GpuSteps.MIN_FREE_RAM) { ran++; assertEquals(ModelInstaller.UPDATE, RunLock.heldBy) })
            assertNull(RunLock.heldBy)
            runCatching { ModelInstaller.alone(GpuSteps.MIN_FREE_RAM) { throw IOException("no") } }
            assertNull("let go after a failure too", RunLock.heldBy)
            ErrorReport.availableForTest = 2_000_000_000L
            assertFalse(ModelInstaller.alone(GpuSteps.MIN_FREE_RAM) { ran++ })
            assertEquals(1, ran)
        } finally { ErrorReport.availableForTest = null; RunLock.release("canvas") }
    }

    /** ⚠ The weights may go before the stub, or be at the other end already after a stopped move. */
    @Test fun `a move between two storages leaves the stub's holes out, with its weights before it or after it`() {
        val len = 6L shl 20
        try {
            GpuSteps.stubBytes = len
            ModelStorage.rename = { a, b -> a.name.endsWith(".moving") && a.renameTo(b) }
            for (first in listOf(true, false)) {
                val src = tmp.newFolder("from$first"); val dst = tmp.newFolder("to$first")
                val m = File(src, "models/a").apply { mkdirs() }
                val stub = File(m, ModelSpec.DIT_WEIGHTS)
                java.io.RandomAccessFile(stub, "rw").use { it.setLength(len); it.write(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(GpuSteps.Stub.HEAD - 8L).array()); it.seek(3L shl 20); it.write(7) }
                val bytes = stub.readBytes()
                File(if (first) File(dst, "models/a").apply { mkdirs() } else m, GpuSteps.ROWS).writeBytes(ByteArray(10) { 1 })
                assertTrue(GpuSteps.isStub(stub))
                var done = 0L
                ModelStorage.moveRoots(src, dst, { p -> done = maxOf(done, p.done) }, { false })
                assertArrayEquals(bytes, File(dst, "models/a/${ModelSpec.DIT_WEIGHTS}").readBytes())
                assertFalse(stub.exists())
                assertEquals("two of its six MB hold anything; weights first: $first", (2L shl 20) + if (first) 0 else 10, done)
            }
        } finally { GpuSteps.stubBytes = GpuSteps.Stub.BYTES; ModelStorage.rename = { a, b -> a.renameTo(b) } }
    }

    @Test fun `only this way's notices are as wide as the screen`() {
        assertTrue(GpuSteps.says(ctx, ctx.getString(R.string.gpu_steps_driver)))
        assertFalse(GpuSteps.says(ctx, "no source answered"))
        GpuSteps.ready = false
        assertFalse(GpuSteps.says(ctx, ctx.getString(R.string.gpu_steps_driver)))
    }

    /** Measured in the app 2027-01-02, in four parts, engine included: 1.17 to 1.28 GB a picture, the first one the most. ⚠ The limit, the line and the parts belong together. */
    @Test fun `the program works in quarters and stops itself before Android closes apps`() {
        val args = GpuSteps.env(ctx, turbo, tmp.root)["NM_GPU_ARGS"]!!.split("|")
        assertTrue(args.toString(), "parts=4" in args && "floor=900" in args)
        val left = GpuSteps.MIN_FREE_RAM - 900L * (1 shl 20)
        assertTrue("$left", left in 1_280_000_000L..1_330_000_000L)
    }

    /** ⚠ "Run again" in an error starts the Run once more by itself: short of memory it met the same refusal. */
    @Test fun `short of memory the Run is not repeated by itself`() = assertFalse("Run again" in ctx.getString(R.string.gpu_steps_memory))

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
