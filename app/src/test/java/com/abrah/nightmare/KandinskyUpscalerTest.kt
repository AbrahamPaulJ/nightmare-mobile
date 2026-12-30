package com.abrah.nightmare

import android.graphics.Bitmap
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import java.io.ByteArrayOutputStream
import java.io.File
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * ⭐ Kandinsky, the upscaler that is a diffusion model ([UpscalerSpec.diffusion]): behind both buttons, never inside a render,
 * in a backend of its own, and only on the chips that compute it right.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class KandinskyUpscalerTest {

    private val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val spec = UpscalerCatalog.byId("upscaler_kandinsky")!!

    /** ⚠ A JVM test is on no known chip, where it is not offered. */
    @Before
    fun anEightElite() = DeviceProbe.measuredForTest(DeviceProbe.Caps(79, 8, measured = true, soc = "SM8750"))

    @After
    fun tearDown() {
        DeviceProbe.measuredForTest(null)
        for (s in UpscaleSlot.entries) Prefs.setUpscalerForTest(s, null)
        BackendProcess.modelsDir(ctx).deleteRecursively()
        DitEngine.dir(ctx).deleteRecursively()
        UpscalerCatalog.refresh(ctx)
        DeviceProbe.hmxI8BadForTest(false)
    }

    private fun install(id: String, file: String) {
        File(BackendProcess.modelsDir(ctx), id).apply { mkdirs() }.resolve(file).writeBytes(ByteArray(16) { 1 })
        UpscalerCatalog.refresh(ctx)
    }

    private fun installKandinsky() {
        install(spec.id, "upscaler.gguf")
        sparseFile(File(spec.dir(ctx), spec.decoder!!.name), spec.decoder!!.bytes)
        UpscalerCatalog.refresh(ctx)
        // ⚠ Its engine too, or every run here downloads the real one: 23 MB, and a 404 for one that is not published yet.
        sparseFile(DitEngine.file(ctx), DitEngine.FILE_BYTES)
        File(DitEngine.dir(ctx), ".dit-engine").writeText(DitEngine.URL)
        assertTrue(DitEngine.isInstalled(ctx))
    }

    @Test
    fun itNeedsBothFilesAndBothArePinned() {
        install(spec.id, "upscaler.gguf")
        assertFalse("the model without its decoder cannot run", spec.installed(ctx))
        installKandinsky()
        assertTrue(spec.installed(ctx))
        assertEquals(64, spec.builds.single().sha256!!.length)
        assertEquals(64, spec.decoder!!.sha256.length)
    }

    @Test
    fun itIsOfferedWhereTheMatrixUnitComputesItRight() {
        fun runs(soc: String, arch: Int) = spec.buildFor(DeviceProbe.Caps(arch, 8, measured = true, soc = soc)) != null
        assertTrue("8 Elite", runs("SM8750", 79))
        assertTrue("8 Gen 3", runs("SM8650", 75))
        assertTrue("8 Gen 2", runs("SM8550", 73))
        for (soc in listOf("SM8635", "SM8735", "SM7675")) assertFalse("$soc: no other v73 chip", runs(soc, 73))
        assertFalse("8 Gen 1", runs("SM8450", 69))
    }

    /** ⭐ 12 GB and up, as Krea 2 there; and not where this phone's own self-test found its fp16 wrong. */
    @Test
    fun anEightGen2TakesItWith12GbAndARightUnit() {
        fun gen2(ram: Long) = DeviceProbe.Caps(73, 8, measured = true, soc = "SM8550", ramBytes = ram)
        assertFalse("8 GB", spec.runsOn(gen2(7_400L shl 20)))
        assertTrue("12 GB", spec.runsOn(gen2(11_200L shl 20)))
        assertTrue("said to be experimental", spec.buildFor(gen2(11_200L shl 20))!!.gen2RunsOn(gen2(11_200L shl 20)))
        assertFalse("not on an 8 Gen 3", spec.builds.single().gen2RunsOn(DeviceProbe.Caps(75, 8, measured = true, soc = "SM8650")))
        assertEquals(3_600_000, Ops.restoreTimeoutMs(gen2(0)))
        assertEquals(1_800_000, Ops.restoreTimeoutMs(DeviceProbe.Caps(75, 8, measured = true, soc = "SM8650")))
        DeviceProbe.hmxBadForTest(true)
        try { assertFalse("its fp16 failed the self-test", spec.runsOn(gen2(0))) } finally { DeviceProbe.hmxBadForTest(false) }
    }

    /** ⭐ Each chip starts in what the S25 held to it was looked at in (2026-12-30). */
    @Test
    fun belowV79ItIsLoadedInParts() {
        fun env(soc: String, arch: Int) = BackendProcess.restorerEnv(DeviceProbe.Caps(arch, 8, measured = true, soc = soc), false)
        assertEquals(
            mapOf("GGML_HEXAGON_OPFUSION" to "0", "NM_RESTORE_MAX_VRAM" to "1", "GGML_HEXAGON_OPFILTER" to "CONV_2D_UPSCALE|CONCAT|SWIGLU|SITU"),
            env("SM8550", 73),
        )
        assertEquals(mapOf("GGML_HEXAGON_W8A8" to "1", "GGML_HEXAGON_OPFUSION" to "0", "NM_RESTORE_MAX_VRAM" to "1"), env("SM8650", 75))
        assertTrue("the backend in this tree reads it", "NM_RESTORE_MAX_VRAM" in File("../backend/src/main.cpp").readText())
    }

    /** ⚠ It ran with none of these until 2026-12-29: another mode than the one looked at on a phone. */
    @Test
    fun itsEngineStartsInTheModeItWasLookedAtIn() {
        fun env(soc: String, arch: Int, noFusion: Boolean = false) = BackendProcess.restorerEnv(DeviceProbe.Caps(arch, 8, measured = true, soc = soc), noFusion)
        assertEquals(mapOf("GGML_HEXAGON_W8A8" to "1", "GGML_HEXAGON_OPFUSION" to "246"), env("SM8750", 79))
        assertEquals("0", env("SM8750", 79, noFusion = true)["GGML_HEXAGON_OPFUSION"])
        assertEquals("below v79 unfused", "0", env("SM8650", 75)["GGML_HEXAGON_OPFUSION"])
    }

    /** ⭐ INT8 by [DitRoute]'s rule: never where this phone's products came out wrong, nor on a chip it was never offered on. */
    @Test
    fun itAsksForInt8OnlyWhereTheOtherModelsMay() {
        fun int8(arch: Int) = BackendProcess.restorerEnv(DeviceProbe.Caps(arch, 8, measured = true, soc = "SM8750"), false)["GGML_HEXAGON_W8A8"]
        assertEquals(listOf("1", "1", "1", null), listOf(75, 79, 81, 85).map(::int8))
        assertTrue("still offered there", spec.runsOn(DeviceProbe.Caps(85, 8, measured = true, soc = "")))
        DeviceProbe.hmxI8BadForTest(true)
        try { assertNull("the self-test failed here", int8(79)) } finally { DeviceProbe.hmxI8BadForTest(false) }
    }

    @Test
    fun aButtonRunsItAndARenderNeverDoes() {
        installKandinsky()
        for (slot in UpscaleSlot.entries) {
            Prefs.setUpscalerForTest(slot, spec.id)
            assertEquals(spec.id, UpscalerChoice.resolve(ctx, slot.id)?.id)
            assertEquals("Hires fix and Enlarge keep the built-in", slot.id, UpscalerChoice.resolve(ctx, slot.id, quick = true)?.id)
        }
        assertNull("nothing else installed: they say so instead of taking minutes", UpscalerChoice.auto())
        install("upscaler_realistic", "upscaler.bin")
        assertEquals("upscaler_realistic", UpscalerChoice.auto())
    }

    private class Host(val base: OpHost = BackendHost) : OpHost by base {
        val asked = mutableListOf<Int>()
        val creative = mutableListOf<Int>()
        var quick = 0
        override suspend fun residentHandles(): Set<String>? = emptySet()
        override suspend fun upscale(rgb: ByteArray, width: Int, height: Int, upscalerPath: String): Ops.Result<Ops.Upscaled> {
            quick++; return Ops.Result.Err(501, "no")
        }
        override suspend fun restore(
            rgb: ByteArray, width: Int, height: Int, upscalerPath: String, factor: Int, creativity: Int, onProgress: (Ops.Progress) -> Unit,
        ): Ops.Result<Ops.Upscaled> {
            asked += factor
            creative += creativity
            onProgress(Ops.Progress(1, 3, 10))
            val out = ByteArrayOutputStream()
            Bitmap.createBitmap(width * factor, height * factor, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.JPEG, 90, out)
            return Ops.Result.Ok(Ops.Upscaled(out.toByteArray(), width * factor, height * factor, 1, 1))
        }
    }

    private fun picture(): String {
        val f = File(ctx.cacheDir, "kan.png")
        f.outputStream().use { Bitmap.createBitmap(64, 96, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it) }
        return f.absolutePath
    }

    @Test
    fun itRunsInAnEngineOfItsOwnAtTheSizeAsked() = runBlocking {
        installKandinsky()
        val host = Host()
        var started = 0
        val steps = mutableListOf<String>()
        for ((scale, factor) in listOf(2 to 2, 3 to 4, 4 to 4)) {
            val images = ImageStore()
            val r = Executor(host, images = images, android = ctx, switchKey = { true }, upscaleServer = { started++; true })
                .run(MediaOutputNode.upscaleGraph(picture(), spec.id, scale), onProgress = { _, s, t -> steps += "$s/$t" })
            assertNull(r.error)
            val img = r.outputs["upscale"]!!.previewImage()!!
            assertEquals("${scale}x", 64 * scale to 96 * scale, img.w to img.h)
            assertEquals(factor, host.asked.last())
        }
        assertEquals("one engine of its own for each", 3, started)
        assertEquals("never the quick route", 0, host.quick)
        assertTrue("1/3" in steps)
    }

    @Test
    fun withNoEngineOfItsOwnItSaysSoAndNeverRuns() = runBlocking {
        installKandinsky()
        val host = Host()
        val r = Executor(host, android = ctx, switchKey = { true }, upscaleServer = { false }).run(MediaOutputNode.upscaleGraph(picture(), spec.id, 2))
        assertTrue(r.runs.any { it.outcome == Outcome.FAILED && "engine of its own" in it.detail })
        assertTrue(host.asked.isEmpty())
    }

    /** ⭐ GitHub #235: what the node says reaches the backend, 4 when it says nothing. ⚠ Both halves ship together: an older backend is silent. */
    @Test
    fun theCreativityReachesTheBackend() = runBlocking {
        installKandinsky()
        val host = Host()
        for ((set, sent) in listOf(4 to 4, 0 to 0, 8 to 8)) {
            val g = MediaOutputNode.upscaleGraph(picture(), spec.id, 2, set)
            assertEquals("not written at its own 4", set != 4, MediaOutputNode.CREATIVITY in g.byId.getValue("upscale").params)
            assertNull(Executor(host, android = ctx, switchKey = { true }, upscaleServer = { true }).run(g).error)
            assertEquals(sent, host.creative.last())
        }
        assertTrue("the backend in this tree reads it", "X-Upscaler-Creativity" in File("../backend/src/main.cpp").readText())
        for (v in listOf(0, 4, 8)) assertEquals("and the app sends it", mapOf("X-Upscaler-Factor" to "4", "X-Upscaler-Creativity" to "$v"), Ops.restoreAsks(4, v))
    }

    /** ⭐ Upscale on a canvas picture writes the chosen value into its Output node, and none for an upscaler that does not read it. */
    @Test
    fun aCanvasPictureHandsItsCreativityToTheNode() {
        installKandinsky()
        install("upscaler_realistic", "upscaler.bin")
        val vm = HarnessViewModel(ApplicationProvider.getApplicationContext())
        try {
            fun after(id: String, creativity: Int): Map<String, String> {
                val g = Graph(listOf(Node("photo", LoadImageNode.name), Node("out", MediaOutputNode.name, inputs = sources("media" to "photo"))))
                vm.updateCanvas(com.abrah.nightmare.canvas.CanvasState(com.abrah.nightmare.canvas.Workflow(g, emptyMap())))
                vm.upscaleFromNode("out", id, 4, creativity)
                return vm.canvas.workflow.graph.byId.getValue("out").params
            }
            for (v in listOf(0, 8)) assertEquals("$v", after(spec.id, v)[MediaOutputNode.CREATIVITY])
            assertNull(after("upscaler_realistic", 8)[MediaOutputNode.CREATIVITY])
        } finally {
            vm.viewModelScope.cancel(); RunLock.release(BackendIdle.CANVAS); Backend.abortInFlight(); BackendIdle.resetForTest(); RunWakeLock.resetForTest()
        }
    }

    /** ⭐ Another creativity is another picture; for an upscaler that does not read it, and at 4, nothing changes. */
    @Test
    fun theCreativityIsPartOfTheLook() {
        fun key(id: String, c: String?) =
            PostSteps.upscaleKey(mapOf(MediaOutputNode.UPSCALE to "true", MediaOutputNode.UPSCALER to id, MediaOutputNode.SCALE to "2x") + listOfNotNull(c?.let { MediaOutputNode.CREATIVITY to it })) { it }
        assertEquals("${spec.id}_2", key(spec.id, null))
        assertEquals(key(spec.id, null), key(spec.id, "4"))
        assertEquals("${spec.id}_2_c7", key(spec.id, "7"))
        assertEquals("upscaler_realistic_2", key("upscaler_realistic", "7"))
        assertTrue(MediaOutputNode.CREATIVITY in PostSteps.KEYS)
    }

    /** ⭐ Offered where the chosen button runs Kandinsky, and nowhere else. */
    @Test
    fun onlyKandinskyTakesACreativity() {
        installKandinsky()
        install("upscaler_realistic", "upscaler.bin")
        assertTrue(UpscalerChoice.takesCreativity(ctx, spec.id))
        assertTrue(!UpscalerChoice.takesCreativity(ctx, UpscaleSlot.entries.first().id))
        Prefs.setUpscalerForTest(UpscaleSlot.entries.first(), spec.id)
        assertTrue(UpscalerChoice.takesCreativity(ctx, UpscaleSlot.entries.first().id))
    }
}
