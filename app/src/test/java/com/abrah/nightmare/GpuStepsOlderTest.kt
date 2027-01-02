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
        DitGpu.openClForTest = true; CpuFeatures.i8mmForTest = true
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
        server.close()
        ModelCatalog.root(ctx).deleteRecursively(); BackendProcess.runtimeDir(ctx).deleteRecursively()
        GpuSteps.ready = GpuSteps.ON; GpuSteps.stand = null; GpuSteps.stubBytes = GpuSteps.Stub.BYTES; GpuSteps.freshForTest()
        GpuSteps.verdictForTest(GpuSteps.Verdict.UNKNOWN); DitRoute.setForTest(emptyMap())
        DitGpu.openClForTest = null; CpuFeatures.i8mmForTest = null; DeviceProbe.measuredForTest(null); ErrorReport.availableForTest = null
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
        assertNull(begin(4_000_000_000L))
        assertNull(begin(4_000_000_000L))
        assertEquals("its test is not run before every picture", 1, tries)
        GpuSteps.freshForTest()
        GpuSteps.stand = GpuSteps.Stand({ _, _, _, _ -> 0L }, check = { throw ModelInstaller.Cancelled() })
        assertTrue("a Cancel is no failure", runCatching { begin(4_000_000_000L) }.exceptionOrNull() is ModelInstaller.Cancelled)
        GpuSteps.stand = GpuSteps.Stand({ _, _, _, _ -> 0L })
        assertTrue(begin(4_000_000_000L) != null)
    }

    @Test fun `short of memory the processor draws, and the GPU again when there is some`() {
        val m = GpuSteps.MIN_FREE_RAM
        assertTrue("it fell while the engine is up", GpuSteps.stale(true, onProgram = true, wasShort = false, free = m - 1))
        assertFalse(GpuSteps.stale(true, onProgram = true, wasShort = false, free = m))
        assertTrue("it is back", GpuSteps.stale(true, onProgram = false, wasShort = true, free = m))
        assertFalse("another reason than memory", GpuSteps.stale(true, onProgram = false, wasShort = false, free = m))
        assertFalse(GpuSteps.stale(true, onProgram = false, wasShort = true, free = m - 1))
        assertFalse("a picture for the processor", GpuSteps.stale(false, onProgram = false, wasShort = true, free = m))
        assertFalse("nobody knows", GpuSteps.stale(true, onProgram = true, wasShort = false, free = 0L))
        oldCopy(); gpuPart()
        GpuSteps.stand = GpuSteps.Stand({ _, _, _, _ -> 0L })
        assertTrue("the engine of before gives its memory back in some seconds", begin(m - 1, m - 1, m + 1) != null)
    }

    @Test fun `closed here means the processor, and the words say so`() {
        oldCopy(); gpuPart()
        val log = listOf("Req Rcvd", "[ERROR] gpu steps: a step failed, no answer in time; its log: /x")
        GpuSteps.worked()
        GpuSteps.failed(ctx, log, 512 * 512)
        assertEquals(ctx.getString(R.string.gpu_steps_closed_cpu), GpuSteps.failed(ctx, log, 512 * 512))
        assertEquals(R.string.gpu_steps_wrong_cpu, GpuSteps.whyNot(GpuSteps.Verdict.WRONG))
        assertFalse(GpuSteps.refused(turbo, old))
        assertTrue(turbo.installed(ctx))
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
        sparse(File(DitEngine.dir(ctx), DitEngine.FILE), DitEngine.FILE_BYTES); File(DitEngine.dir(ctx), ".dit-engine").writeText(DitEngine.URL)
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
        GpuSteps.freshForTest(); GpuSteps.stand = right; made.clear()
        install(s, update = true)
        assertEquals("the download of before is used", 1, asked.size)
        assertEquals(listOf("GPU", "check"), made.toList())
        whole("after it")
        assertEquals(setOf(ModelSpec.DIT_WEIGHTS, GpuSteps.ROWS), left())
        assertTrue(GpuSteps.draws(s, old))
        assertEquals(0L, s.updateBytes(ctx))
    }

    private companion object { const val LEN = 6L shl 20 }
}
