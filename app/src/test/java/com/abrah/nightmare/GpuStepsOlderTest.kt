package com.abrah.nightmare

import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.ui.ModelRow
import com.abrah.nightmare.ui.cardLine
import com.abrah.nightmare.ui.routeOf
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.ServerSocket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CopyOnWriteArrayList

/** ⭐ Anima on an older Snapdragon: the GPU's own program beside the processor, picture by picture ([GpuSteps.draws], [GpuSteps.begin]). */
@RunWith(RobolectricTestRunner::class)
class GpuStepsOlderTest {
    private val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val old = DeviceProbe.Caps(arch = 68, vtcmMb = 4, measured = true, soc = "SM8350", ramBytes = 7_300_000_000L)
    private fun chip(soc: String, arch: Int) = old.copy(soc = soc, arch = arch)
    private val turbo get() = ModelCatalog.byId("anima_turbo_1_1")!!
    private val dir get() = turbo.ownDir(ctx)
    private val asked = CopyOnWriteArrayList<String>()
    private val body = ByteArray(300_007) { (it * 31 + it / 7).toByte() }
    private lateinit var server: ServerSocket

    @Before fun on() {
        ModelCatalog.root(ctx).deleteRecursively()
        GpuSteps.play = false; GpuSteps.ready = true; GpuSteps.forced = false; GpuSteps.stand = null
        GpuSteps.load(ctx); GpuSteps.forced = false
        GpuSteps.verdictForTest(GpuSteps.Verdict.UNKNOWN); GpuSteps.freshForTest(); GpuSteps.stubBytes = LEN
        // ⚠ As an 888: cores without i8mm, so the OpenCL engine of the ARMv8.2 kind.
        DitGpu.openClForTest = true; CpuFeatures.i8mmForTest = false; CpuFeatures.v82ForTest = true; GpuSteps.engineKnows = true
        DeviceProbe.measuredForTest(old)
        server = ServerSocket(0, 16, java.net.InetAddress.getLoopbackAddress())
        Thread {
            while (!server.isClosed) (runCatching { server.accept() }.getOrNull() ?: break).use {
                val r = it.getInputStream().bufferedReader(Charsets.ISO_8859_1)
                asked += r.readLine().orEmpty()
                while (!r.readLine().isNullOrEmpty()) Unit
                it.getOutputStream().apply { write("HTTP/1.1 200 OK\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray()); write(body); flush() }
            }
        }.apply { isDaemon = true }.start()
    }

    @After fun off() {
        server.close(); File(BackendProcess.lorasDir(ctx), "nobody.safetensors").delete()
        ModelCatalog.root(ctx).deleteRecursively(); BackendProcess.runtimeDir(ctx).deleteRecursively()
        GpuSteps.ready = GpuSteps.ON; GpuSteps.forced = false; GpuSteps.stand = null; GpuSteps.stubBytes = GpuSteps.Stub.BYTES; GpuSteps.freshForTest()
        GpuSteps.verdictForTest(GpuSteps.Verdict.UNKNOWN); DitRoute.setForTest(emptyMap())
        GpuSteps.engineKnows = DitEngine.GPU_KNOWS_STEPS; BackendProcess.launched = null; GpuSteps.up = { BackendProcess.isRunning }
        BackendProcess.launchedGpuSteps = false; GpuSteps.takeClosed(); GpuSteps.worked(); synchronized(BackendProcess.output) { BackendProcess.output.clear() }
        DitGpu.openClForTest = null; CpuFeatures.i8mmForTest = null; CpuFeatures.v82ForTest = null; DeviceProbe.measuredForTest(null); ErrorReport.availableForTest = null
        org.robolectric.shadows.ShadowStatFs.reset()
    }

    private fun sparse(f: File, bytes: Long) {
        f.parentFile!!.mkdirs(); f.delete()
        java.nio.file.Files.newByteChannel(f.toPath(), java.nio.file.StandardOpenOption.CREATE_NEW, java.nio.file.StandardOpenOption.WRITE, java.nio.file.StandardOpenOption.SPARSE)
            .use { it.position(bytes - 1).write(ByteBuffer.wrap(byteArrayOf(0))) }
    }
    private fun stub(f: File) = RandomAccessFile(f, "rw").use { it.setLength(LEN); it.write(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(GpuSteps.Stub.HEAD - 8L).array()) }
    /** The processor's files, as every phone of this kind has them today. */
    private fun oldCopy() = turbo.files.forEach { sparse(File(dir, it.name), it.bytes) }
    /** ⚠ With its small decoders: without them it counts as not installed, and they come over the network. */
    private fun engine() {
        sparse(File(DitEngine.dir(ctx), DitEngine.FILE), DitEngine.FILE_BYTES); File(DitEngine.dir(ctx), ".dit-engine").writeText(DitEngine.URL)
        DitGpu.ALL.forEach { sparse(DitGpu.taeFile(ctx, it), it.bytes) }
        assertTrue(DitEngine.isInstalled(ctx))
    }
    private fun gpuPart() { sparse(File(dir, GpuSteps.ROWS), GpuSteps.ROWS_BYTES); stub(File(dir, ModelSpec.DIT_WEIGHTS)) }

    private fun key(model: String = turbo.id, type: SdSampler = NODE_TYPES[SdSampler.typeFor(turbo.family, inpaint = false)] as SdSampler, wires: List<String> = emptyList(), vararg more: Pair<String, String>) =
        type.contextKey(Node("s", type.name, mapOf("model" to model) + more, wires.associateWith { Source("p", "image") }))

    @Test fun `who has both ways, and who keeps what they had`() {
        for (id in GpuSteps.IDS) assertTrue(id, GpuSteps.beside(ModelCatalog.byId(id), old))
        assertEquals("nothing else", GpuSteps.IDS, ModelCatalog.all.filter { GpuSteps.beside(it, old) }.map { it.id }.toSet())
        assertFalse("the engine and the other models keep their route", GpuSteps.here(old))
        assertFalse("nothing is locked", GpuSteps.wants(turbo, old))
        assertFalse(turbo.textOnlyOn(old))
        val no = listOf(chip("SM8450", 69), chip("SM8475", 69), chip("SM7475", 69), chip("SM8550", 73), chip("SM8650", 75), chip("SM8750", 79), chip("SM9999", 68), chip("", 68),
            old.copy(ramBytes = 5_500_000_000L), old.copy(qualcomm = false))
        for (c in no) { assertFalse(c.toString(), GpuSteps.beside(turbo, c)) }
        DitGpu.openClForTest = false
        assertFalse("no driver", GpuSteps.beside(turbo, old))
        DitGpu.openClForTest = true
        GpuSteps.play = true
        assertFalse("the licence", GpuSteps.beside(turbo, old))
    }

    /** ⚠ The engine of before knows nothing of the program: with the GPU's file as its only weights it would compute a picture from zeros. */
    @Test fun `only with an engine that knows the program`() {
        assertTrue("an 888 runs the OpenCL engine", DitEngine.gpu && "-v82" in DitEngine.URL)
        assertEquals("the pinned one has dit/350 and 351", DitEngine.GPU_KNOWS_STEPS, "next21" !in DitEngine.URL)
        GpuSteps.engineKnows = false
        assertFalse(GpuSteps.older(old))
        assertFalse(GpuSteps.beside(turbo, old))
        oldCopy(); gpuPart()
        assertFalse(key().gpuSteps)
    }

    @Test fun `every other model of the phone, and Anima on every other one, is what it was`() {
        val chips = listOf(old, chip("SM8450", 69), chip("SM7475", 69), chip("SM8550", 73), chip("SM8750", 79), old.copy(ramBytes = 5_500_000_000L))
        fun all() = chips.flatMap { c -> ModelCatalog.all.filter { !(c == old && it.id in GpuSteps.IDS) }.map { listOf(c.soc, it.id, it.buildFor(c), routeOf(it, c), DitGpu.smallTae(it, c), it.ramNeeded(c)) } }
        val with = all(); val engine = DitEngine.URL
        GpuSteps.ready = false
        assertEquals(all(), with)
        assertEquals(engine, DitEngine.URL)
    }

    @Test fun `a new download makes both of one file, and says what stays`() {
        val b = turbo.buildFor(old)!!
        assertEquals(listOf(ModelSpec.DIT_WEIGHTS) + turbo.files.map { it.name }, b.files.map { it.name })
        assertEquals("one download", turbo.files.sumOf { maxOf(it.bytes, it.sourceBytes) }, turbo.fetchBytes(ctx, b))
        val said = cardLine(ModelRow(turbo, b, false, false), old)!!
        assertEquals(R.string.gpu_part_card, said.res)
        assertEquals(listOf<Any>("888", com.abrah.nightmare.ui.addonSize(7_372_000_000L)), said.args)
        assertEquals("GPU", routeOf(turbo, old))
        assertTrue("the same each time", turbo.buildFor(old) === b)
    }

    @Test fun `a copy that is there stays whole and on the processor, and is offered the rest`() {
        oldCopy()
        assertTrue(turbo.installed(ctx))
        assertEquals(emptyList<String>(), turbo.missing(ctx))
        assertEquals("CPU", routeOf(turbo, old))
        assertFalse(key().gpuSteps)
        assertEquals("the GPU's file alone", LEN, turbo.updateBytes(ctx))
        gpuPart()
        assertEquals("GPU", routeOf(turbo, old))
        assertTrue(key().gpuSteps)
        assertEquals(0L, turbo.updateBytes(ctx))
        assertTrue("a launch takes one of the two", turbo.loadedBytes(ctx) < 3_300_000_000L)
        File(dir, GpuSteps.ROWS).delete()
        assertFalse("its weights are gone: the processor", key().gpuSteps)
        assertTrue(turbo.installed(ctx))
        assertTrue("…and it is offered again", turbo.updateBytes(ctx) > 0)
        // ⚠ Another lost file: the repair is that one, not 4 GB more.
        File(dir, "tokenizer.json").delete()
        assertEquals(listOf("tokenizer.json"), turbo.missing(ctx))
        assertEquals(turbo.files.single { it.name == "tokenizer.json" }.bytes, turbo.fetchBytes(ctx, turbo.buildFor(old)))
    }

    @Test fun `words alone go to the GPU, everything else to the processor as before`() {
        oldCopy(); gpuPart()
        assertTrue(key().gpuSteps)
        assertTrue("1024 too", key(more = arrayOf("width" to "1024", "height" to "1024")).gpuSteps)
        assertFalse("a LoRA", key(more = arrayOf(SdSampler.LORAS to "a.safetensors:0.8")).gpuSteps)
        for (w in listOf("image", "reference")) assertFalse(w, key(wires = listOf(w)).gpuSteps)
        for (k in listOf(com.abrah.nightmare.detail.Detailer.FIX_FACES, com.abrah.nightmare.detail.Detailer.FIX_HANDS)) assertFalse(k, key(more = arrayOf(k to "true")).gpuSteps)
        assertFalse("Inpaint", key(type = NODE_TYPES[SdSampler.typeFor(turbo.family, inpaint = true)] as SdSampler).gpuSteps)
        for (m in ModelCatalog.all.filter { it.family == Family.ANIMA_DIT && it.id !in GpuSteps.IDS }) assertFalse(m.id, key(model = m.id).gpuSteps)
        DitRoute.setForTest(mapOf(turbo.id to RunOn.CPU))
        assertFalse("the person's pick", key().gpuSteps)
        DitRoute.setForTest(emptyMap())
        for (v in GpuSteps.Verdict.entries.filter { it.refuses }) {
            GpuSteps.verdictForTest(v)
            assertFalse(v.name, key().gpuSteps)
            assertEquals("the model is not closed", "CPU", routeOf(turbo, old))
            assertTrue(turbo.installed(ctx))
            assertEquals("nor offered again", 0L, turbo.updateBytes(ctx))
        }
    }

    private val links: (File, File) -> Unit = { target, at -> if (at.exists()) throw IOException("there"); at.writeText(target.name) }
    private fun begin(vararg free: Long): File? = free.iterator().let { i -> var last = free.last(); GpuSteps.begin(ctx, turbo, dir, {}, { false }, { if (i.hasNext()) i.next().also { last = it } else last }, links) }

    @Test fun `the engine starts without the processor's file, or on the processor when anything is wrong`() {
        oldCopy()
        GpuSteps.stand = GpuSteps.Stand({ _, _, _, _ -> 0L })
        assertNull("no files for it", begin(4_000_000_000L))
        gpuPart()
        val from = begin(4_000_000_000L)!!.list()!!.toSet()
        assertTrue(from.toString(), ModelSpec.DIT_WEIGHTS in from && "llm.gguf" in from && CustomModels.DIT_GGUF !in from)
        var tries = 0
        GpuSteps.stand = GpuSteps.Stand({ _, _, _, _ -> 0L }, prepare = { tries++; throw IOException("the GPU's test") })
        ErrorReport.availableForTest = 4_000_000_000L
        assertNull(begin(4_000_000_000L))
        assertEquals(R.string.gpu_cpu_test, GpuSteps.reason)
        assertNull(begin(4_000_000_000L))
        assertEquals("its test is not run before every picture", 1, tries)
        assertEquals("still said", R.string.gpu_cpu_test, GpuSteps.reason)
        assertEquals("what it was, for the run log", "the GPU's test", GpuSteps.cause)
        assertFalse(GpuSteps.stale(asked = true, onProgram = false))
        GpuSteps.passed()
        assertNull("a download's check was right", begin(4_000_000_000L))
        assertEquals(2, tries)
        GpuSteps.freshForTest()
        GpuSteps.stand = GpuSteps.Stand({ _, _, _, _ -> 0L }, check = { throw ModelInstaller.Cancelled() })
        assertTrue("a Cancel is no failure", runCatching { begin(4_000_000_000L) }.exceptionOrNull() is ModelInstaller.Cancelled)
        GpuSteps.stand = GpuSteps.Stand({ _, _, _, _ -> 0L })
        assertTrue(begin(4_000_000_000L) != null)
    }

    @Test fun `short of memory the processor draws, and the GPU again when there is some`() {
        val m = GpuSteps.MIN_FREE_RAM
        assertTrue("it fell while the engine is up", GpuSteps.stale(true, onProgram = true, again = false, free = m - 1))
        assertFalse(GpuSteps.stale(true, onProgram = true, again = false, free = m))
        assertTrue("it is back", GpuSteps.stale(true, onProgram = false, again = true, free = m))
        assertFalse("another reason than memory", GpuSteps.stale(true, onProgram = false, again = false, free = m))
        assertFalse(GpuSteps.stale(true, onProgram = false, again = true, free = m - 1))
        assertFalse("a picture for the processor", GpuSteps.stale(false, onProgram = false, again = true, free = m))
        assertFalse("nobody knows", GpuSteps.stale(true, onProgram = true, again = false, free = 0L))
        oldCopy(); gpuPart()
        GpuSteps.stand = GpuSteps.Stand({ _, _, _, _ -> 0L })
        assertNull("short all the while", begin(m - 1))
        assertEquals(R.string.gpu_cpu_memory, GpuSteps.reason)
        assertTrue("the engine of before gives its memory back in some seconds", begin(m - 1, m - 1, m + 1) != null)
    }

    @Test fun `closed here means the processor, and the words say so`() {
        oldCopy(); gpuPart()
        val log = listOf("Req Rcvd", "[ERROR] gpu steps: a step failed, no answer in time; its log: /x")
        GpuSteps.worked()
        GpuSteps.failed(ctx, log, 512 * 512)
        assertEquals(ctx.getString(R.string.gpu_steps_closed_cpu), GpuSteps.failed(ctx, log, 512 * 512))
        assertEquals(R.string.gpu_steps_wrong_cpu, GpuSteps.whyNot(GpuSteps.Verdict.WRONG))
        val type = NODE_TYPES[SdSampler.typeFor(turbo.family, inpaint = false)] as SdSampler
        val words = { type.cpuWords(Node("s", type.name, mapOf("model" to turbo.id)), turbo, old) }
        assertEquals("the Run says it", R.string.gpu_steps_closed_cpu, words())
        GpuSteps.verdictForTest(GpuSteps.Verdict.WRONG)
        assertEquals(R.string.gpu_steps_wrong_cpu, words())
        assertFalse(GpuSteps.refused(turbo, old))
        assertTrue(turbo.installed(ctx))
    }

    @Test fun `numbers that come out wrong, and the file's making, leave the processor's model whole`() {
        oldCopy(); gpuPart()
        GpuSteps.dropOld(dir)
        assertTrue("made beside it", File(dir, CustomModels.DIT_GGUF).isFile)
        GpuSteps.reject(ctx, turbo, dir)
        assertEquals("only the GPU's files go", turbo.files.map { it.name }.toSet(), dir.list()!!.toSet())
        assertTrue(turbo.installed(ctx))
        gpuPart()
        GpuSteps.forced = true
        GpuSteps.dropOld(dir)
        assertFalse("elsewhere nothing reads it", File(dir, CustomModels.DIT_GGUF).exists())
        GpuSteps.reject(ctx, turbo, dir)
        assertFalse("elsewhere nothing could use the rest", File(dir, ModelSpec.DIT_WEIGHTS).exists())
    }

    /** ⚠ Refused, or with a pick under "Runs on", the GPU's files stay: counted in, the engine was let go after every picture. */
    @Test fun `only the way in use counts as memory`() {
        oldCopy()
        val cpu = turbo.loadedBytes(ctx)
        gpuPart()
        assertEquals(cpu, turbo.loadedBytes(ctx))
        GpuSteps.verdictForTest(GpuSteps.Verdict.STOPPED)
        assertEquals("refused", cpu, turbo.loadedBytes(ctx))
        GpuSteps.verdictForTest(GpuSteps.Verdict.UNKNOWN); DitRoute.setForTest(mapOf(turbo.id to RunOn.CPU))
        assertEquals("the person's pick", cpu, turbo.loadedBytes(ctx))
        sparse(ModelInstaller.sourceOf(File(dir, CustomModels.DIT_GGUF)), 3_000_000_000L)
        assertEquals("a stopped second download", cpu, turbo.loadedBytes(ctx))
        assertEquals("the plan of a start sees the processor's file", File(dir, CustomModels.DIT_GGUF).length(), BackendProcess.ditBytesOf(ctx, turbo))
    }

    // ---- a whole Run ----

    private val starts = ArrayList<ContextKey>()
    private var launched: ContextKey? = null
    private val notes = ArrayList<String>()
    /** A Run as the app makes it. ⚠ A start for another key alone, as [HarnessOps.ensureBackend]. [fails]: what the program does to each picture. */
    private fun run(side: Int, prompt: String = "a castle", fails: (() -> Ops.Result.Err?) = { null }): Pair<String?, Int> {
        var onGpu = 0
        val whole = WholeRenderHost()
        val host = object : OpHost by whole {
            override suspend fun generate(
                prompt: String, negative: String, steps: Int, cfg: Double, seed: Int, width: Int, height: Int, imagePng: ByteArray?, denoise: Double,
                maskPng: ByteArray?, referencePngs: List<ByteArray>, loras: List<Pair<String, Double>>, onProgress: (Ops.Progress) -> Unit, scheduler: String?, control: DepthControl?,
            ): Ops.Result<Ops.Decoded> {
                if (BackendProcess.launchedGpuSteps) { onGpu++; fails()?.let { return it } }
                return whole.generate(prompt, negative, steps, cfg, seed, width, height, imagePng, denoise, maskPng, referencePngs, loras, onProgress, scheduler, control)
            }
        }
        val type = SdSampler.typeFor(turbo.family, inpaint = false)
        val g = Graph(listOf(
            Node("prompt", "core.prompt", mapOf("prompt" to prompt, "negative" to "")),
            Node("s", type, mapOf("model" to turbo.id, "width" to "$side", "height" to "$side", "seed" to "${++seed}", "steps" to "4"), mapOf("prompt" to Source("prompt", "prompt"))),
        ))
        val start = { k: ContextKey -> if (!k.gpuSteps && noCpu != null) { BackendProcess.lastRefusal = noCpu; false } else { if (k != launched) { starts += k; launched = k; BackendProcess.launchedGpuSteps = k.gpuSteps
            BackendProcess.launched = BackendProcess.Launched(k.model, if (k.gpuSteps) GpuSteps.WHERE else "CPU", "e", emptyList()) }; true } }
        val ex = Executor(host, android = ctx, loadedKey = { launched }, switchKey = { k -> start(k) })
        return kotlinx.coroutines.runBlocking { ex.run(g, onLog = { _, l -> notes += l }) }.error to onGpu
    }
    private var seed = 0
    /** Why the processor's start fails too, or null where it comes up. */
    private var noCpu: String? = null
    private fun said(res: Int) = notes.count { ctx.getString(res) in it }
    private fun engineSays(why: String) = Ops.Result.Err(500, "no").also { synchronized(BackendProcess.output) { BackendProcess.output.clear(); listOf("Req Rcvd", "[ERROR] gpu steps: $why; its log: /x").forEach { l -> BackendProcess.output.addFirst(l) } } }

    @Test fun `a picture that fails on the GPU is drawn by the processor in the same Run, and twice means that size stays there`() {
        oldCopy(); gpuPart()
        ErrorReport.availableForTest = 4_000_000_000L
        val memory = { engineSays("a step failed, the program ended without a word") }
        for (n in 1..2) {
            launched = null
            assertEquals("Run $n", null to 1, run(1024, fails = memory))
            assertFalse("the processor is up", BackendProcess.launchedGpuSteps)
            assertEquals("said once a Run", n, said(R.string.gpu_cpu_memory))
            assertEquals("and the engine's own words", n, notes.count { "GPU: 500: no" in it })
            assertEquals("what drew it", "CPU", RunFacts.snapshot().parts.last().where)
            assertEquals("the run log too", 1, notes.takeLastWhile { ctx.getString(R.string.gpu_cpu_memory) !in it }.count { turbo.label in it && " CPU " in it })
        }
        assertEquals("the third asks the GPU no more", null to 0, run(1024, fails = memory))
        assertEquals(1, said(R.string.gpu_cpu_size))
        assertEquals("another size does", null to 1, run(512))
        assertTrue(BackendProcess.launchedGpuSteps)
        assertEquals("an engine that is gone, with no word of the program", null to 1, run(512, fails = { Ops.Result.Err(0, "gone") }))
        assertEquals(1, said(R.string.gpu_cpu_failed))
        noCpu = "the engine's file is gone"
        try { assertTrue("no picture from either: the real reason", noCpu!! in run(512, fails = { Ops.Result.Err(0, "gone") }).first.orEmpty()) } finally { BackendProcess.lastRefusal = null }
    }

    @Test fun `a test that did not finish is said with its real reason, and a Run beside a download's test says it is a test`() {
        oldCopy(); gpuPart()
        GpuSteps.stand = GpuSteps.Stand({ _, _, _, _ -> 0L }, prepare = { throw IOException("no space left") })
        assertNull(begin(4_000_000_000L))
        launched = key().also { BackendProcess.launchedGpuSteps = false; BackendProcess.launched = BackendProcess.Launched(it.model, "CPU", "e", emptyList()) }
        assertEquals(null to 0, run(512))
        assertEquals(1, said(R.string.gpu_cpu_test))
        assertEquals(1, notes.count { "GPU: no space left" in it })
        assertFalse(GpuSteps.testing)
        assertTrue(GpuSteps.whileTesting { GpuSteps.testing })
        runCatching { GpuSteps.whileTesting { throw IOException("it failed") } }
        assertFalse("over, however it ends", GpuSteps.testing)
    }

    @Test fun `memory that falls after the start, and a LoRA in the prompt, go to the processor`() {
        oldCopy(); gpuPart()
        GpuSteps.up = { true }
        ErrorReport.availableForTest = GpuSteps.MIN_FREE_RAM - 1
        assertEquals(null to 0, run(512))
        assertEquals(1, said(R.string.gpu_cpu_memory))
        assertEquals("CPU", RunFacts.snapshot().parts.last().where)
        assertEquals(listOf(true, false), starts.map { it.gpuSteps })
        ErrorReport.availableForTest = 4_000_000_000L
        starts.clear()
        File(BackendProcess.lorasDir(ctx).apply { mkdirs() }, "nobody.safetensors").writeBytes(ByteArray(64))
        assertEquals(null to 0, run(512, prompt = "a castle <lora:nobody:0.8>"))
        assertEquals(listOf(true, false), starts.map { it.gpuSteps })
        assertEquals(1, said(R.string.gpu_cpu_lora))
    }

    @Test fun `a Run goes on beside the second download`() {
        oldCopy()
        val vm = HarnessViewModel(ctx as android.app.Application)
        engine()
        assertTrue(vm.runsBesideDownload(turbo.id) { listOf(turbo.id) })
        File(dir, CustomModels.DIT_GGUF).delete()
        assertFalse("nothing to draw with yet", vm.runsBesideDownload(turbo.id) { listOf(turbo.id) })
    }

    @Test fun `a start that fails is made once more, after a stop, and no third time`() = kotlinx.coroutines.runBlocking {
        oldCopy(); gpuPart()
        GpuSteps.stand = GpuSteps.Stand({ _, _, _, _ -> 0L })
        val did = ArrayList<String>()
        // ⚠ An engine that is alive and silent: until it is stopped every start says "already running" and the mark stays.
        suspend fun start(again: Boolean): Boolean {
            check(did.size < 9) { "no end: $did" }
            did += "start"
            return GpuSteps.startAgain(again, { did += "stop" }) { start(true) } ?: false
        }
        BackendProcess.launchedGpuSteps = true
        assertFalse(start(false))
        assertEquals(listOf("start", "stop", "start"), did)
        assertEquals(R.string.gpu_cpu_failed, GpuSteps.reason)
        assertNull("the second one is the processor's", begin(4_000_000_000L))
        BackendProcess.launchedGpuSteps = false; did.clear()
        assertFalse(start(false))
        assertEquals("the processor's own failure is the answer", listOf("start"), did)
    }

    // ---- through the real installer ----

    private val made = CopyOnWriteArrayList<String>()
    /** The catalogue's entry with its 4 GB download small and on the local server; the other files are there. */
    private fun small(): ModelSpec {
        val f = turbo.files.map {
            if (it.name != CustomModels.DIT_GGUF) it else it.copy(url = "http://127.0.0.1:${server.localPort}/a", sourceBytes = body.size.toLong(), bytes = 5000L, madeBytes = 5000L,
                convert = { src, dst, on, _ -> assertTrue(src.readBytes().contentEquals(body)); made += "processor"; on(1, 4); on(4, 4); dst.writeBytes(ByteArray(5000)); 5000L })
        }
        for (n in DeviceProbe.runtimeLibs(QnnPack.FILES.keys.toList())) QnnPack.FILES[n]?.let { sparse(File(BackendProcess.runtimeDir(ctx), n), it.first) }
        engine()
        f.filter { it.convert == null }.forEach { sparse(File(dir, it.name), it.bytes) }
        org.robolectric.shadows.ShadowStatFs.registerStats(dir, 1_000_000, 700_000, 700_000)
        ErrorReport.availableForTest = 4_000_000_000L
        return turbo.copy(files = f, builds = listOf(turbo.builds.first().copy(files = f)))
    }
    private val right = GpuSteps.Stand({ src, dst, _, _ -> assertTrue(src.readBytes().contentEquals(body)); made += "GPU"; gpuRows(dst); LEN }, check = { made += "check" })
    private fun gpuRows(dst: File) { sparse(File(dst.parentFile, GpuSteps.ROWS), GpuSteps.ROWS_BYTES); stub(dst) }
    private fun install(s: ModelSpec, update: Boolean = false, onProgress: (ModelInstaller.Progress) -> Unit = {}) = ModelInstaller.install(ctx, s, s.buildFor(old)!!, onProgress, update = update)
    private fun left() = dir.list()!!.toSet() - turbo.files.map { it.name }.toSet()

    @Test fun `one download, two files, and the bar counts it once`() {
        GpuSteps.stand = right
        val s = small()
        val bar = CopyOnWriteArrayList<ModelInstaller.Progress>()
        install(s) { bar += it }
        assertEquals(1, asked.size)
        assertEquals(listOf("GPU", "processor", "check"), made.toList())
        assertEquals(setOf(ModelSpec.DIT_WEIGHTS, GpuSteps.ROWS), left())
        val steps = bar.filter { it.total > 0 }
        assertEquals("one total", 1, steps.map { it.total }.toSet().size)
        assertTrue("never past its end", steps.all { it.done <= it.total })
        assertEquals("never back", steps.map { it.done }.sorted(), steps.map { it.done })
        assertTrue(GpuSteps.draws(s, old))
    }

    @Test fun `a GPU that fails its test, its file or its step leaves a model for the processor`() {
        for ((at, stand) in listOf(
            "the test" to GpuSteps.Stand(right.convert, prepare = { throw IOException("no") }),
            "the file" to GpuSteps.Stand({ _, _, _, _ -> throw IOException("no") }),
            "the step" to GpuSteps.Stand(right.convert, check = { throw IOException("no") }),
        )) {
            ModelCatalog.root(ctx).deleteRecursively(); asked.clear(); made.clear(); GpuSteps.freshForTest()
            GpuSteps.stand = stand
            val s = small()
            val bar = CopyOnWriteArrayList<ModelInstaller.Progress>()
            install(s) { bar += it }
            if (at == "the test") assertTrue("the bar goes with the processor's file", bar.filter { it.phase == "converting" }.map { it.done }.toSet().size > 1)
            assertEquals(at, 1, asked.size)
            assertTrue(at, "processor" in made)
            assertTrue(at, s.installed(ctx))
            assertFalse("no download is left: $at", dir.list()!!.any { it.endsWith(".source") })
        }
    }

    @Test fun `with room for the processor's files alone those come, and the rest is offered`() {
        GpuSteps.stand = right
        val s = small()
        // both: 2.25 GB for the GPU's and a little; a block is 4 KB
        org.robolectric.shadows.ShadowStatFs.registerStats(dir, 1_000_000, 200_000, 200_000)
        install(s)
        assertEquals(1, asked.size)
        assertEquals(listOf("processor"), made.toList())
        assertTrue(s.installed(ctx))
        assertTrue("offered", s.updateBytes(ctx) > 0)
        assertTrue("asked for alone it says so", runCatching { install(s, update = true) }.exceptionOrNull() is IOException)
        assertTrue(s.installed(ctx))
    }

    @Test fun `a Cancel between the two, then on, and the GPU's file alone`() {
        GpuSteps.stand = right
        val s = small()
        val gguf = s.files.first { it.name == CustomModels.DIT_GGUF }
        var stop = true
        val once = gguf.copy(convert = { a, b, on, c -> if (stop) throw ModelInstaller.Cancelled() else gguf.convert!!.run(a, b, on, c) })
        val t = s.files.map { if (it === gguf) once else it }.let { f -> s.copy(files = f, builds = listOf(s.builds.first().copy(files = f))) }
        assertTrue(runCatching { install(t) }.exceptionOrNull() is ModelInstaller.Cancelled)
        assertTrue("its download is kept", ModelInstaller.sourceOf(File(dir, CustomModels.DIT_GGUF)).isFile)
        assertEquals("nothing is left to fetch", 0L, t.fetchBytes(ctx, t.buildFor(old)))
        stop = false
        install(t)
        assertEquals("one download in all", 1, asked.size)
        assertTrue(t.installed(ctx) && GpuSteps.made(dir))
        // ⚠ The GPU's file is here and the processor's is not: it brings its own download, which the card says and the bar counts.
        File(dir, CustomModels.DIT_GGUF).delete()
        assertEquals(body.size.toLong(), t.fetchBytes(ctx, t.buildFor(old)))
    }

    @Test fun `the second download leaves the old copy whole, whatever becomes of it`() {
        val s = small()
        val dit = File(dir, CustomModels.DIT_GGUF).apply { writeBytes(ByteArray(5000) { 3 }) }
        fun whole(at: String) { assertTrue(at, s.installed(ctx)); assertTrue(at, dit.readBytes().contentEquals(ByteArray(5000) { 3 })) }
        for ((at, stand) in listOf(
            "the test" to GpuSteps.Stand(right.convert, prepare = { throw IOException("no") }),
            "the file" to GpuSteps.Stand({ _, _, _, _ -> throw IOException("no") }),
            "a Cancel" to GpuSteps.Stand({ _, _, _, _ -> throw ModelInstaller.Cancelled() }),
        )) {
            GpuSteps.freshForTest(); GpuSteps.stand = stand
            assertTrue("it is said: $at", runCatching { install(s, update = true) }.exceptionOrNull() is IOException)
            whole(at)
            assertFalse(at, GpuSteps.made(dir))
        }
        // ⚠ A picture is being drawn: the GPU's test waits for its end.
        GpuSteps.freshForTest(); made.clear()
        var drawing = true; var waited = 0
        GpuSteps.stand = GpuSteps.Stand(right.convert, prepare = { assertFalse("not beside a picture", drawing) }, check = right.check)
        assertTrue(RunLock.tryAcquire("a Run"))
        try { install(s, update = true) { if (it.phase == "waiting for the render to end" && ++waited == 2) { drawing = false; RunLock.release("a Run") } } } finally { RunLock.release("a Run") }
        assertEquals(2, waited)
        assertEquals("the download of before is used", 1, asked.size)
        assertEquals(listOf("GPU", "check"), made.toList())
        whole("after it")
        assertEquals(setOf(ModelSpec.DIT_WEIGHTS, GpuSteps.ROWS), left())
        assertTrue(GpuSteps.draws(s, old))
        assertEquals(0L, s.updateBytes(ctx))
    }

    private companion object { const val LEN = 6L shl 20 }
}
