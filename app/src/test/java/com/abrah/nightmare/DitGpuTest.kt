package com.abrah.nightmare

import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import java.io.File
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * ⭐ The GPU route ([DitGpu], `docs/GPU-ROUTES.md` §8): who takes it, which build and engine they get, and the launch
 * environment. The user's calls, 2026-10-31: automatic where the NPU cannot run a DiT, opt-in elsewhere, taef2 default.
 */
@RunWith(RobolectricTestRunner::class)
class DitGpuTest {

    private val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
    private fun caps(arch: Int) = DeviceProbe.Caps(arch = arch, vtcmMb = 8, measured = true, soc = "SM8450")
    private val klein = ModelCatalog.byId("flux2_klein_4b")!!

    @After
    fun reset() {
        DitGpu.openClForTest = null
        DitEngine.downloadForTest = null
        ErrorReport.availableForTest = null
        Prefs.setLowRam(ctx, Prefs.KEY_DIT_GPU, false)
        DitDecoder.set(ctx, "flux2_klein_4b", false)
        DeviceProbe.measuredForTest(null)
        ModelCatalog.root(ctx).deleteRecursively()
        DitEngine.dir(ctx).deleteRecursively()
    }

    /**
     * ⭐ The owner's call, 2026-12-24: where Auto takes the GPU by the chip's own default (a 7 Gen 4, or a phone whose fp16 self-test
     * failed), Settings' switch reads on. Turned off by hand it stays off, and the next Run renders again.
     */
    @Test
    fun theSwitchReadsOnWhereTheChipsDefaultIsTheGpu() {
        DitGpu.openClForTest = true
        fun chip(soc: String) = DeviceProbe.Caps(arch = 73, vtcmMb = 4, measured = true, soc = soc)
        val vm = HarnessViewModel(ctx as android.app.Application)
        try {
            DeviceProbe.hmxBadForTest(false)
            Prefs.ditGpuForTest(on = false, byHand = false)
            DeviceProbe.measuredForTest(chip("SM8550"))
            vm.refreshLowRam()
            assertFalse("the control: an 8 Gen 2", vm.lowRam.ditGpu)
            assertFalse(DitGpu.autoWanted())
            // ⚠ Learned while the app is open: Settings reads it as it opens.
            DeviceProbe.recordHmxSelfTest(ctx, "HMX self-test FAILED")
            vm.refreshLowRam()
            assertTrue("its self-test failed", vm.lowRam.ditGpu)
            assertTrue(DitGpu.autoWanted())
            DeviceProbe.hmxBadForTest(false)

            DeviceProbe.measuredForTest(chip("SM7750"))
            assertTrue("a 7 Gen 4", Prefs.lowRam(ctx).ditGpu)
            assertTrue(DitGpu.autoWanted())
            val before = RenderSettings.version
            Prefs.setLowRam(ctx, Prefs.KEY_DIT_GPU, false)
            assertNotEquals("the route moved: no picture from the cache", before, RenderSettings.version)
            assertFalse("turned off by hand", Prefs.lowRam(ctx).ditGpu)
            assertFalse(DitGpu.autoWanted())
            Prefs.load(ctx)
            assertFalse("…and still off after a restart", Prefs.lowRam(ctx).ditGpu)
            assertFalse(DitGpu.autoWanted())
            Prefs.setLowRam(ctx, Prefs.KEY_DIT_GPU, true)
            assertTrue(Prefs.lowRam(ctx).ditGpu && DitGpu.autoWanted())
        } finally {
            vm.viewModelScope.cancel()
            DeviceProbe.hmxBadForTest(false)
        }
    }

    /** ⭐ LIST item 33: the run log warns before a DiT that runs wholly on the CPU, and only then. */
    @Test
    fun aWholeCpuRenderIsKnownBeforeItStarts() {
        // ⚠ Not Anima or MOSS SFT: on an SM8450 those take the HexAnima route (NPU), [HexAnima.wants].
        val cpuOnly = ModelCatalog.all.first { it.isDit && !it.gpu && !HexAnima.wants(it, caps(69)) }
        val s25 = DeviceProbe.Caps(arch = 79, vtcmMb = 8, measured = true, soc = "SM8750")
        DitGpu.openClForTest = true
        assertFalse("the GPU takes Klein on a v69", SdSampler.FLUX2.ditAllOnCpu(klein, caps(69)))
        assertTrue("…not a model it was never measured with", SdSampler.FLUX2.ditAllOnCpu(cpuOnly, caps(69)))
        assertFalse("the NPU runs it on the S25", SdSampler.FLUX2.ditAllOnCpu(cpuOnly, s25))
        DitGpu.openClForTest = false
        assertTrue("no OpenCL: the CPU", SdSampler.FLUX2.ditAllOnCpu(klein, caps(69)))
    }

    /** ⭐ Item 46: a Klein edit with references leaves the GPU route for the NPU where the NPU runs Klein; text to image stays. */
    @Test
    fun aKleinEditWithReferencesGoesToTheNpu() {
        DitGpu.openClForTest = true
        Prefs.setLowRam(ctx, Prefs.KEY_DIT_GPU, true)
        val s25 = DeviceProbe.Caps(arch = 79, vtcmMb = 8, measured = true, soc = "SM8750")
        assertTrue(SdSampler.editOnNpu(Family.FLUX2, 2, klein, s25))
        assertTrue(SdSampler.editOnNpu(Family.FLUX2, 1, klein, s25))
        assertFalse("text to image keeps the GPU", SdSampler.editOnNpu(Family.FLUX2, 0, klein, s25))
        assertFalse("the 8 Gen 1: the GPU is its only fast route", SdSampler.editOnNpu(Family.FLUX2, 2, klein, caps(69)))
        Prefs.setLowRam(ctx, Prefs.KEY_DIT_GPU, false)
        assertFalse("no GPU route, nothing to leave", SdSampler.editOnNpu(Family.FLUX2, 2, klein, s25))
        assertEquals("flux2/flux2_klein_4b/1024x1024 (NPU)", ContextKey("flux2", "flux2_klein_4b", 1024, 1024, npu = true).toString())
    }

    /**
     * ⭐⭐ GitHub #105: Klein 9B takes the GPU route on a chip whose NPU runs it without HMX (an 8s Gen 4: ~23 min on HVX,
     * 299 s streamed on the S25's Adreno), only with the room its streamed footprint needs free at launch, and always
     * streamed. Elsewhere it keeps the NPU.
     */
    @Test
    fun klein9bTakesTheGpuOnlyWhereHmxIsOffAndFreeRamHoldsIt() {
        val k9 = ModelCatalog.byId("flux2_klein_9b")!!
        val s8g4 = DeviceProbe.Caps(arch = 73, vtcmMb = 8, measured = true, soc = "SM8735", ramBytes = 11L shl 30)
        val s25 = DeviceProbe.Caps(arch = 79, vtcmMb = 8, measured = true, soc = "SM8750", ramBytes = 11L shl 30)
        DitGpu.openClForTest = true
        Prefs.setLowRam(ctx, Prefs.KEY_DIT_GPU, true)
        assertTrue("the 8s Gen 4 with the GPU on", DitGpu.runs(k9, s8g4))
        assertTrue("still offered: its one build is the Q4_0 GGUF", k9.buildFor(s8g4) != null)
        assertFalse("the S25's HMX works: the NPU, ~7 s a step", DitGpu.runs(k9, s25))
        assertFalse("no v69 phone was measured", DitGpu.runs(k9, s8g4.copy(arch = 69, soc = "SM8450")))
        assertTrue("Klein 4B unchanged", DitGpu.runs(klein, s25))
        Prefs.setLowRam(ctx, Prefs.KEY_DIT_GPU, false)
        assertFalse("the switch off: the NPU as before", DitGpu.runs(k9, s8g4))
        // Free RAM at launch decides; measured lowest 2.68 GB from 7.14 free, so ~4.5 GB over the 2 GB floor.
        val req = DitMemoryPlan.Request(k9, width = 512, height = 768, gpu = true)
        fun fits(free: Long) = DitMemoryPlan.gpuRouteFits(req, DitMemoryPlan.Device(73, true, 11L shl 30, free))
        assertTrue("the S25's run: 7.14 GB free", fits(7_140_000_000L))
        assertFalse("the #105 report's 8s Gen 4: 4.92 GB free", fits(4_920_000_000L))
        assertFalse("run 1's 5.9 GB free", fits(5_920_000_000L))
        assertFalse("unknown free RAM", fits(0L))
        assertTrue("Klein 4B has no such check", DitMemoryPlan.gpuRouteFits(req.copy(spec = klein), DitMemoryPlan.Device(73, true, 0, 0)))
        // ⚠ Never whole on the GPU, whatever is free or the RAM reading (whole it was killed in step 1).
        for (ram in listOf(0L, 15L shl 30)) {
            val p = DitMemoryPlan.plan(req, DitMemoryPlan.Device(73, true, ram, 12_000_000_000L))
            assertEquals("2.75", p.budget)
            assertTrue(p.allDisk)
        }
    }

    /** ⭐ The user, 2026-11-14: each flip of the GPU switch overwrote the other engine, and the next Run fetched it again. */
    @Test
    fun bothEnginesAreKeptSoTheSwitchDownloadsNothing() {
        DitGpu.openClForTest = true
        val dir = DitEngine.dir(ctx).apply { mkdirs() }
        for (t in DitGpu.ALL) sparseFile(DitGpu.taeFile(ctx, t), t.bytes)
        // The GPU engine is live (as on the S25 after the switch), the NPU one kept beside it from an earlier switch.
        Prefs.setLowRam(ctx, Prefs.KEY_DIT_GPU, true)
        val gpuUrl = DitEngine.URL
        val gpuBytes = DitEngine.FILE_BYTES
        sparseFile(DitEngine.file(ctx), gpuBytes)
        File(dir, ".dit-engine").writeText(gpuUrl)
        assertTrue(DitEngine.isInstalled(ctx))
        Prefs.setLowRam(ctx, Prefs.KEY_DIT_GPU, false)
        val npuUrl = DitEngine.URL
        val npuBytes = DitEngine.FILE_BYTES
        sparseFile(File(dir, DitEngine.FILE + ".npu"), npuBytes)
        File(dir, ".dit-engine.npu").writeText(npuUrl)
        // ⭐ Off: the live one is the GPU's, and asking swaps in the kept NPU one (the API asks before a run, 2026-11-15).
        // ⚠ No network in a JVM test: a download would throw, so passing proves two renames did it.
        assertTrue(DitEngine.isInstalled(ctx))
        DitEngine.install(ctx, onProgress = {})
        assertEquals(npuBytes, DitEngine.file(ctx).length())
        assertEquals("the GPU engine kept", gpuBytes, File(dir, DitEngine.FILE + ".gpu").length())
        // And back on.
        Prefs.setLowRam(ctx, Prefs.KEY_DIT_GPU, true)
        DitEngine.install(ctx, onProgress = {})
        assertTrue(DitEngine.isInstalled(ctx))
        assertEquals(gpuBytes, DitEngine.file(ctx).length())
        assertEquals(npuBytes, File(dir, DitEngine.FILE + ".npu").length())
        DitEngine.delete(ctx)
        assertFalse("delete takes the spares too", File(dir, DitEngine.FILE + ".npu").exists())
    }

    /** ⭐ The user, 2026-11-14: Klein installed with the GPU switch on, then switched off, asked for a 4 GB Repair. */
    @Test
    fun aQ4LeftByTheGpuSwitchRunsOnTheNpuWithNoRepairAndIsNeverReclaimed() {
        DitGpu.openClForTest = true
        DeviceProbe.measuredForTest(caps(79).copy(soc = "SM8750"))
        val d = klein.ownDir(ctx).apply { mkdirs() }
        val q4 = klein.builds.first { b -> b.files.any { it.name == "dit.gguf" } && b.bytes == klein.builds.filter { x -> x.files.any { it.name == "dit.gguf" } }.minOf { it.bytes } }
        for (f in q4.files) sparseFile(File(d, f.name), f.bytes)
        // Off the route the S25's build is FP8, and only the Q4_0 is here: it stands in.
        assertTrue("FP8 is the preferred build", klein.missingPreferred(ctx) == listOf("dit.safetensors"))
        assertEquals("no Repair: the NPU runs the Q4_0", emptyList<String>(), klein.missing(ctx))
        ModelCatalog.reclaimObsolete(ctx)
        assertTrue("the stand-in is never reclaimed as the other build", File(d, "dit.gguf").length() == q4.files.first { it.name == "dit.gguf" }.bytes)
        // ⚠ The reverse holds: on the route only a Q4_0 runs, so an FP8 alone is not installed.
        File(d, "dit.gguf").delete()
        sparseFile(File(d, "dit.safetensors"), klein.files.first { it.name == "dit.safetensors" }.bytes)
        assertEquals(emptyList<String>(), klein.missing(ctx))
        Prefs.setLowRam(ctx, Prefs.KEY_DIT_GPU, true)
        assertEquals("the Adreno cannot run FP8", listOf("dit.gguf"), klein.missing(ctx))
    }

    @Test
    fun theBuildThisPhoneDoesNotRunHasItsDitReclaimedButAGpuModelKeepsItsFp8() {
        DitGpu.openClForTest = true
        // ⚠ Off the route on an 8 Elite: FP8 runs, and a Q4_0 left by the GPU switch would shadow it (backend 014).
        val off = ModelCatalog.obsoleteDits(klein, caps(79)).map { it.name }
        assertEquals(listOf("dit.gguf"), off.distinct())
        // ⚠ On the route: Q4_0 runs and FP8 stays, so the switch turned off again needs no 4 GB download.
        Prefs.setLowRam(ctx, Prefs.KEY_DIT_GPU, true)
        assertTrue("the FP8 under the route's Q4_0 is kept", ModelCatalog.obsoleteDits(klein, caps(79)).isEmpty())
        // Qwen (no GPU route) reclaims both ways, as it did.
        val qwen = ModelCatalog.byId("qwen_image_2_1")!!
        assertTrue(ModelCatalog.obsoleteDits(qwen, caps(79)).all { it.name.startsWith("dit.") })
        assertTrue(ModelCatalog.obsoleteDits(qwen, caps(79)).isNotEmpty())
    }

    @Test
    fun belowV73ItTakesTheGpuOnItsOwnAndOnlyWithAnOpenClDriver() {
        DitGpu.openClForTest = true
        assertTrue("an 8 Gen 1 (v69) went to the CPU; the GPU takes it", DitGpu.wanted(caps(69)))
        assertFalse("an 8 Elite keeps its NPU unless asked", DitGpu.wanted(caps(79)))
        DitGpu.openClForTest = false
        assertFalse("no driver, no route (a Pixel)", DitGpu.wanted(caps(69)))
    }

    @Test
    fun theSwitchSendsAnyPhoneToTheGpu() {
        DitGpu.openClForTest = true
        Prefs.setLowRam(ctx, Prefs.KEY_DIT_GPU, true)
        assertTrue(DitGpu.wanted(caps(79)))
        assertTrue(DitGpu.runs(klein, caps(79)))
        assertFalse("a model not measured there stays where it was", DitGpu.runs(ModelCatalog.byId("anima_turbo_1_1"), caps(79)))
    }

    @Test
    fun onTheGpuKleinIsItsQ4ggufBuildWhateverTheArch() {
        DitGpu.openClForTest = true
        val b = klein.buildFor(caps(69))
        assertTrue("a v69 phone gets a build at all", b != null)
        assertTrue(b!!.files.any { it.name == "dit.gguf" })
        assertEquals("the smallest GGUF: Q4_0", klein.builds.filter { x -> x.files.any { it.name == "dit.gguf" } }.minOf { it.bytes }, b.bytes)
        DitGpu.openClForTest = false
        assertEquals("off the route, a v69 phone gets no Klein build, as before", null, klein.buildFor(caps(69)))
    }

    /**
     * ⭐ Audit A06-1: the NPU's Q8_0 `dit.gguf`, whole, is not the GPU route's Q4_0. It passed as installed there (a
     * whole GGUF of another size), so no download was offered and the Adreno rendered with the wrong weights.
     */
    @Test
    fun theNpusQ8FileIsNotInstalledOnTheGpuRoute() {
        val s8g3 = DeviceProbe.Caps(arch = 75, vtcmMb = 8, measured = true, soc = "SM8650")
        DeviceProbe.measuredForTest(s8g3)
        DitGpu.openClForTest = true
        Prefs.setLowRam(ctx, Prefs.KEY_DIT_GPU, true)
        assertTrue(DitGpu.runs(klein))
        val q4 = klein.active.first { it.name == "dit.gguf" }.bytes
        val q8 = klein.builds.flatMap { it.files }.filter { it.name == "dit.gguf" }.maxOf { it.bytes }
        assertTrue("two sizes of dit.gguf in the catalogue", q8 > q4)
        val dir = klein.ownDir(ctx).apply { mkdirs() }
        for (f in klein.active) if (f.name != "dit.gguf") sparseFile(File(dir, f.name), f.bytes)
        // A whole GGUF of the Q8_0's length: the header, one F32 tensor to the end, and a hole for its data.
        val out = java.io.ByteArrayOutputStream()
        fun buf(n: Int) = java.nio.ByteBuffer.allocate(n).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        fun str(s: String) { val b = s.toByteArray(); out.write(buf(8).putLong(b.size.toLong()).array()); out.write(b) }
        out.write(GgufHeader.MAGIC); out.write(buf(4).putInt(3).array())
        out.write(buf(8).putLong(1).array()); out.write(buf(8).putLong(1).array())
        str("general.architecture"); out.write(buf(4).putInt(8).array()); str("flux")
        val start = (out.size() + 8 + 8 + 4 + 8 + 4 + 8 + 31) / 32 * 32L
        str("a.weight"); out.write(buf(4).putInt(1).array()); out.write(buf(8).putLong((q8 - start) / 4).array())
        out.write(buf(4).putInt(0).array()); out.write(buf(8).putLong(0).array())
        val dit = File(dir, "dit.gguf")
        // ⚠ [sparseFile] first: `setLength` allocates every byte on NTFS, 4.3 GB of the PC's disk.
        sparseFile(dit, q8)
        java.io.RandomAccessFile(dit, "rw").use { it.write(out.toByteArray()) }
        assertTrue("the test's file is a whole GGUF", GgufHeader.isComplete(dit))
        assertEquals(listOf("dit.gguf"), klein.missing(ctx))
        // Off the GPU route the NPU runs that file: nothing to download.
        Prefs.setLowRam(ctx, Prefs.KEY_DIT_GPU, false)
        assertFalse("dit.gguf" in klein.missing(ctx))
    }

    /** ⭐ The user's S21 FE (888, v68): the CPU route runs what an 8 Gen 1 runs; the NPU arch gate was refusing it. */
    @Test
    fun anEightEightEightGetsTheVSixtyNineModelsOnTheCpu() {
        DitGpu.openClForTest = false
        val s888 = DeviceProbe.Caps(arch = 68, vtcmMb = 8, measured = false, soc = "SM8350")
        val anima = ModelCatalog.byId("anima_turbo_1_1")!!
        assertTrue("an 888 runs DiT on the CPU", BackendProcess.ditOnCpu(s888))
        assertTrue("Anima Turbo is offered on the 888", anima.buildFor(s888) != null)
        assertEquals("Klein (v73 builds, GPU off) still is not", null, klein.buildFor(s888))
    }

    @Test
    fun theEngineVariantFollowsTheRoute() {
        DitGpu.openClForTest = false
        val npu = DitEngine.URL
        DitGpu.openClForTest = true
        Prefs.setLowRam(ctx, Prefs.KEY_DIT_GPU, true)
        assertNotEquals(npu, DitEngine.URL)
        assertTrue(DitEngine.URL.contains("-gpu"))
        assertEquals("one archive, two hosts", DitEngine.URL.substringAfterLast('/'), DitEngine.HF_URL.substringAfterLast('/'))
    }

    /**
     * ⭐ Telegram Saved #8955: the switch flipped during the engine download, and the NPU archive was checked against
     * the GPU's size on both hosts. An install reads its variant once: sources, sizes and hash stay one archive's.
     */
    @Test
    fun anInstallKeepsTheVariantItStartedWith() {
        DitGpu.openClForTest = true
        Prefs.setLowRam(ctx, Prefs.KEY_DIT_GPU, false)
        val started = DitEngine.current()
        Prefs.setLowRam(ctx, Prefs.KEY_DIT_GPU, true)
        assertNotEquals("the switch did move the wanted variant", started.url, DitEngine.URL)
        val hosts = DitEngine.sources(Prefs.HF_ORIGIN, started)
        assertEquals(listOf(started.url, started.hfUrl), hosts)
        assertTrue("both hosts serve the archive the install started with", hosts.all { it.endsWith(started.url.substringAfterLast('/')) })
        assertFalse(hosts.any { "-gpu" in it })
        assertNotEquals("its size is the NPU archive's, not the GPU's", DitEngine.BYTES, started.bytes)
    }

    /**
     * ⭐ TG-031: a `.part` cut from the NPU archive, then the GPU switch on. The install must drop that part, not resume
     * it against the GPU archive, and a short download must name the archive it fetched. ⚠ [DitEngine.downloadForTest]
     * stands in for both hosts, so nothing touches the network.
     */
    @Test
    fun aPartOfTheOtherArchiveIsDroppedNotResumed() {
        DitGpu.openClForTest = true
        Prefs.setLowRam(ctx, Prefs.KEY_DIT_GPU, false)
        val npuUrl = DitEngine.current().url
        Prefs.setLowRam(ctx, Prefs.KEY_DIT_GPU, true)
        val want = DitEngine.current()
        assertNotEquals("the switch moved the variant", npuUrl, want.url)
        val dir = DitEngine.dir(ctx).apply { mkdirs() }
        val part = File(dir, "dit-engine.zip.part").apply { writeBytes(ByteArray(4096)) }
        val partOf = File(dir, "dit-engine.zip.part.url").apply { writeText(npuUrl) }
        val asked = mutableListOf<String>()
        val partAtFirstAsk = mutableListOf<Boolean>()
        DitEngine.downloadForTest = { url, dest, _ ->
            asked += url
            partAtFirstAsk += dest.exists()
            dest.writeBytes(ByteArray(10))
        }
        val name = want.url.substringAfterLast('/')
        val message = try {
            DitEngine.install(ctx, onProgress = {})
            null
        } catch (e: java.io.IOException) {
            e.message
        }
        assertEquals("both hosts asked", 2, asked.size)
        assertTrue("both hosts serve the GPU archive", asked.all { it.endsWith(name) })
        assertFalse("the NPU part was deleted before the first host", partAtFirstAsk.first())
        assertEquals("the part now belongs to the GPU archive", want.url, partOf.readText().trim())
        assertFalse("a short download is not kept", part.exists())
        assertTrue("the error names the archive: $message", message != null && "downloaded 10 bytes of $name, expected ${want.bytes}" in message)
    }

    @Test
    fun theLaunchEnvironmentCarriesTheDeviceTheCutsAndTheDecoder() {
        DitGpu.openClForTest = true
        Prefs.setLowRam(ctx, Prefs.KEY_DIT_GPU, true)
        val tae = DitGpu.taeFile(ctx, DitGpu.TAEF2).also { sparseFile(it, DitGpu.TAEF2.bytes) }
        val env = DitGpu.launchEnv(ctx, klein, caps(79))
        assertEquals(DitGpu.BACKEND, env["NM_DIT_BACKEND"])
        // ⚠ An SM8450 (Adreno 730) is not the measured GPU: plain kernels, smaller dispatches (grey and an ANR there).
        assertEquals("5", env["GGML_OPENCL_MM_MAX_GFLOP"])
        assertEquals("0", env["GGML_OPENCL_Q4_0_DENSE_DP4A"])
        assertEquals("0", env["GGML_OPENCL_XMEM_SDPA"])
        // ⭐ The S25's Adreno 830 keeps the settings measured on it.
        val s25 = DitGpu.launchEnv(ctx, klein, caps(79).copy(soc = "SM8750"))
        assertEquals("15", s25["GGML_OPENCL_MM_MAX_GFLOP"])
        assertEquals("Klein keeps the xmem attention", "1", s25["GGML_OPENCL_XMEM_SDPA"])
        assertEquals("1", s25["GGML_OPENCL_Q4_0_DENSE_DP4A"])
        // ⚠ Z-Image is off the route until its faster attention ships (the user, 2026-10-31); its xmem switch waits.
        val zimage = ModelCatalog.byId("z_image_turbo")
        assertTrue("Z-Image stays off the GPU", DitGpu.launchEnv(ctx, zimage, caps(79)).isEmpty())
        assertEquals("Z-Image renders garbage with it", "0", DitGpu.envFor(zimage)["GGML_OPENCL_XMEM_SDPA"])
        assertEquals(tae.absolutePath, env["NM_DIT_TAESD"])
        assertTrue("the CPU's cores, not the backend's 4", env.getValue("NM_DIT_THREADS").toInt() in 4..8)
        assertFalse("an 8 GB phone keeps the small decode buffer", "NM_DIT_VAE_DIRECT" in env)
        val roomy = DitGpu.launchEnv(ctx, klein, caps(79).copy(ramBytes = 12L shl 30))
        assertEquals("a 12 GB phone takes the faster decode", "0", roomy["NM_DIT_VAE_DIRECT"])
        DitDecoder.set(ctx, klein.id, true)
        assertFalse("the full VAE when Full is chosen", "NM_DIT_TAESD" in DitGpu.launchEnv(ctx, klein, caps(79)))
        Prefs.setLowRam(ctx, Prefs.KEY_DIT_GPU, false)
        assertTrue("off the route: nothing changes", DitGpu.launchEnv(ctx, klein, caps(79)).isEmpty())
    }

    /** ⚠ [BackendProcess.keyStarted] is filled in by hand: a new field of [ContextKey] left out of it stays at its default here. */
    @Test
    fun aLaunchIsRecordedWithEveryFieldOfItsKey() {
        val got = BackendProcess.keyStarted(
            klein.id, Res(1, 2), memoryBudget = "4", npu = true, flowShift = "3.0", plainStart = true, snapRef = 2, snapRefStrength = "0.5", snapRefStyle = true,
            ownEngine = true, control = true, nets = 3, smallParts = true,
        )
        val none = ContextKey("", "", 0, 0)
        val left = ContextKey::class.java.declaredFields.filter { !java.lang.reflect.Modifier.isStatic(it.modifiers) && it.name != "clip" && !it.isSynthetic }
            .onEach { it.isAccessible = true }.also { assertTrue("the fields are read", it.size >= 15) }.filter { it.get(got) == it.get(none) }.map { it.name }
        assertTrue("left out: $left", left.isEmpty())
        assertEquals("…and each in its own place", ContextKey(ModelCatalog.backendTypeOf(klein.id), klein.id, 1, 2, "4", true, "3.0", true, 2, "0.5", true, true, true, 3, true), got)
    }

    /**
     * ⭐ FLUX.2 Klein 9B on the NPU of a 12 GB 8 Elite, from the node to the launch, short of memory: the smallest parts are for text to image up to
     * 1024x1024 alone, and an edit of one picture up to 768x1024 may go to 2.75. The launch itself knows neither the pictures nor the size, so an edit got them too (found in review, 2027-01-01).
     */
    @Test
    fun onlyASmallTextToImageRunsKlein9bInItsSmallestParts() {
        val s25 = DeviceProbe.Caps(arch = 79, vtcmMb = 8, measured = true, soc = "SM8750", ramBytes = 11_500_000_000L)
        DeviceProbe.measuredForTest(s25)
        val k9 = ModelCatalog.byId("flux2_klein_9b")!!
        val gb = 1_000_000_000L
        fun key(w: Int, h: Int, vararg wires: String, more: Map<String, String> = emptyMap()) = SdSampler.FLUX2.contextKey(
            Node("a", SdSampler.FLUX2.name, mapOf("model" to k9.id, "width" to "$w", "height" to "$h") + more, wires.associateWith { Source("p", "image") }),
        )
        fun budget(k: ContextKey, free: Long) = DitMemoryPlan.launch(
            k.memoryBudget, BackendProcess.launchRequest(ctx, k9, Res(k.width, k.height), gpu = false).copy(smallParts = k.smallParts),
            DitMemoryPlan.Device.of(DeviceProbe.caps(), free),
        ).budget
        val plain = key(1024, 1024)
        assertEquals("short of memory", "1.5", budget(plain, 4_600_000_000L))
        assertEquals("a little more", "2", budget(plain, 4_620_000_000L))
        assertEquals("…up to where 4 GiB fits, never 2.75", "2", budget(plain, 6_110_000_000L))
        assertEquals("with room", "4", budget(plain, 7 * gb))
        assertEquals("a larger picture", "2.75", budget(key(1280, 1280), 5 * gb))
        for (fix in listOf(com.abrah.nightmare.detail.Detailer.FIX_FACES, com.abrah.nightmare.detail.Detailer.FIX_HANDS)) {
            assertEquals("$fix reads a picture in the same engine", "2.75", budget(key(1024, 1024, more = mapOf(fix to "true")), 5 * gb))
            assertEquals("$fix on the measured edit", "2.75", budget(key(768, 1024, "image", more = mapOf(fix to "true")), 5 * gb))
        }
        assertEquals("an edit larger than the measured one keeps what it had", "4", budget(key(1024, 1024, "image"), 5 * gb))
        val edit = key(768, 1024, "image")
        assertEquals("the measured edit", "2.75", budget(edit, 5 * gb))
        assertEquals("…never in less", "2.75", budget(edit, 3_500_000_000L))
        assertEquals("…with room", "4", budget(edit, 7 * gb))
        assertEquals("…nor ever whole", "4", budget(edit, 11 * gb))
        assertEquals("a second reference", "4", budget(key(768, 1024, "image", "reference"), 5 * gb))
        assertEquals("a small edit", "2.75", budget(key(512, 512, "image"), 5 * gb))
        assertNotEquals("a small edit never runs in the engine started for less", plain, key(512, 512, "image"))
        assertEquals("a smaller picture stays with the same launch", plain, key(768, 768))
        DeviceProbe.measuredForTest(s25.copy(ramBytes = 15_500_000_000L))
        assertEquals("16 GB: text to image and a small edit share one launch", key(1024, 1024), key(512, 512, "image"))
        assertEquals("16 GB, short of memory: the edit's 4 GiB, the launch cannot tell them apart", "4", budget(key(1024, 1024), 5 * gb))
    }

    /** ⭐ The Krea edit NODE says which of its runs fit the smaller parts ([DitMemoryPlan.smallParts]): an edit and a picture from a prompt up to 1024x1024, one launch. */
    @Test
    fun aKreaEditNodeAsksForTheSmallerPartsUpTo1024() {
        val s25 = DeviceProbe.Caps(arch = 79, vtcmMb = 8, measured = true, soc = "SM8750", ramBytes = 11_500_000_000L)
        fun key(id: String, w: Int, h: Int, vararg wires: String) = SdSampler.KREA2_EDIT.contextKey(
            Node("a", SdSampler.KREA2_EDIT.name, mapOf("model" to id, "width" to "$w", "height" to "$h"), wires.associateWith { Source("p", "image") }),
        )
        fun small(id: String, w: Int, h: Int, vararg wires: String) = key(id, w, h, *wires).smallParts
        for (id in listOf("krea2_edit", "krea2_identity_edit")) {
            DeviceProbe.measuredForTest(s25)
            assertTrue(id, small(id, 768, 768, "image"))
            assertTrue(id, small(id, 1024, 1024))
            assertFalse("$id, large without a photo", small(id, 1536, 1536))
            assertFalse("$id, 1024x1024 with a photo", small(id, 1024, 1024, "image"))
            // ⭐ The budget of an edit over 768x768 is in the key, and in no other Krea edit's.
            assertEquals("$id, 1024x1024 with a photo", if (id == "krea2_edit") "4" else null, key(id, 1024, 1024, "image").memoryBudget)
            for (k in listOf(key(id, 768, 768, "image"), key(id, 1024, 1024), key(id, 1536, 1536))) assertNull(id, k.memoryBudget)
            DeviceProbe.measuredForTest(s25.copy(ramBytes = 15_500_000_000L))
            assertFalse("$id on 16 GB", small(id, 768, 768, "image"))
        }
    }

    /** ⭐ A model just stopped gives its memory back over a few seconds: a short reading is taken again before it refuses, and no longer than 5 s. */
    @Test
    fun aShortReadingIsTakenAgainBeforeItRefuses() {
        val total = 3_090_000_000L
        fun settled(first: Long, vararg later: Long, cancelled: Boolean = false): Pair<Long, Int> {
            var slept = 0
            val free = DitMemoryPlan.settledFree(total, first, { later.getOrElse(slept - 1) { later.last() } }, { cancelled }, { slept++ })
            return free to slept
        }
        assertEquals("enough at once", 4_000_000_000L to 0, settled(4_000_000_000L, 0L))
        assertEquals("not read", 0L to 0, settled(0L, 1L))
        assertEquals("the stopped engine's memory comes back", 6_000_000_000L to 3, settled(3_000_000_000L, 3_000_000_000L, 3_050_000_000L, 6_000_000_000L))
        assertEquals("it stays short", 2_500_000_000L to 10, settled(2_400_000_000L, 2_500_000_000L))
        assertEquals("a Cancel does not wait", 2_400_000_000L to 0, settled(2_400_000_000L, 2_500_000_000L, cancelled = true))
    }

    /** ⭐ The sentence before a start that would end in the middle: Klein 9B on the NPU alone, from its smallest measured cost and 1 GB (S25, 2027-01-01). */
    @Test
    fun klein9bAndTheKreaEditsAreRefusedOnlyUnderTheirSmallestParts() {
        val s25 = DitMemoryPlan.Device.of(DeviceProbe.Caps(arch = 79, vtcmMb = 8, measured = true, soc = "SM8750", ramBytes = 11_500_000_000L), 3_000_000_000L)
        fun said(id: String, device: DitMemoryPlan.Device, gpu: Boolean = false, small: Boolean = false, budget: String? = null) = ModelCatalog.byId(id)!!.let { m ->
            DitMemoryPlan.leastNeeded(DitMemoryPlan.Request(m, gpu = gpu, smallParts = small), device, budget)
                ?.let { com.abrah.nightmare.music.MusicModel.ramRefusal(m.label, it, device.availBytes, DitMemoryPlan.LEAST_FLOOR) }
        }
        val k9 = "flux2_klein_9b"
        val words = said(k9, s25)!!
        assertTrue(words, "needs 3.1 GB of free memory and this phone has 3.0 GB now: close other apps" in words)
        assertNull("just enough", said(k9, s25.copy(availBytes = 3_090_000_000L)))
        assertNull("free memory not read", said(k9, s25.copy(availBytes = 0L)))
        assertNull("the GPU route has its own rule", said(k9, s25, gpu = true))
        assertNull("nothing known below v79", said(k9, s25.copy(arch = 75)))
        assertNull("…nor of an unknown chip", said(k9, s25.copy(known = false)))
        for (other in listOf("flux2_klein_4b", "krea2_turbo", "z_image_turbo", "anima_turbo_1_1", "moss_image")) {
            assertNull(other, said(other, s25))
            assertNull(other, said(other, s25, budget = "4"))
        }
        // ⭐ …and the Krea edits, from what one took at 2.75 GiB (S25, 2027-01-01). ⚠ Not on 16 GB, where no edit was measured.
        for (edit in listOf("krea2_edit", "krea2_identity_edit")) {
            assertTrue(edit, "needs 4.5 GB of free memory and this phone has 3.0 GB now" in said(edit, s25, small = true)!!)
            assertNull("$edit, a large picture without a photo: not measured", said(edit, s25))
            assertNull(edit, said(edit, s25.copy(availBytes = 4_500_000_000L), small = true))
            assertNull(edit, said(edit, s25.copy(ramBytes = 15_500_000_000L), small = true))
            assertNull(edit, said(edit, s25.copy(arch = 75), small = true))
            // ⭐ …and one over 768x768 from what it took at 4 GiB (S25, 2027-01-02).
            assertTrue(edit, "needs 5.8 GB of free memory and this phone has 3.0 GB now" in said(edit, s25, budget = "4")!!)
            assertNull(edit, said(edit, s25.copy(availBytes = 5_800_000_000L), budget = "4"))
        }
    }

    /**
     * ⭐ FLUX.2 Klein 4B on a Snapdragon 888 from the node to the launch: the engine starts at the model's native size whatever is drawn, so the smaller
     * parts of a phone short of memory follow the KEY, which knows the run's size and pictures.
     */
    @Test
    fun anOldChipsBudgetFollowsThePictureThatIsDrawn() {
        DitGpu.openClForTest = true
        val s21 = DeviceProbe.Caps(arch = 68, vtcmMb = 2, measured = true, soc = "SM8350", ramBytes = 7_900_000_000L)
        DeviceProbe.measuredForTest(s21)
        assertTrue("the control: the GPU takes it", DitGpu.runs(klein))
        val gb = 1_000_000_000L
        fun key(w: Int, h: Int, vararg wires: String) = SdSampler.FLUX2.contextKey(
            Node("a", SdSampler.FLUX2.name, mapOf("model" to klein.id, "width" to "$w", "height" to "$h"), wires.associateWith { Source("p", "image") }),
        )
        fun budget(k: ContextKey, free: Long = ErrorReport.availableRamBytes()) = DitMemoryPlan.launch(
            k.memoryBudget, BackendProcess.launchRequest(ctx, klein, Res(k.width, k.height), gpu = DitGpu.runs(klein)), DitMemoryPlan.Device.of(DeviceProbe.caps(), free),
        ).budget
        val small = key(512, 512)
        assertEquals("the key's size is not the picture's", Res(1024, 1024), Res(small.width, small.height))
        assertEquals("512", "1.25", budget(small, 3 * gb))
        assertEquals("512, 4 GB free", "2.0", budget(small, 4 * gb))
        // ⚠ The loaded engine takes memory itself: were that in the key, every Run would start it again.
        ErrorReport.availableForTest = 4_500_000_000L
        val first = key(512, 512)
        assertEquals("started with room", "2.0", budget(first))
        ErrorReport.availableForTest = 2 * gb
        assertEquals("the same Run with the engine loaded: it serves again", first, key(512, 512))
        assertEquals("the control: a start now would choose otherwise", "1.25", budget(key(512, 512)))
        assertEquals("1024 after it: the same launch serves it", small, key(1024, 1024))
        val edit = key(1024, 1024, "image")
        assertNotEquals("a 1024 edit after it starts the engine again", small, edit)
        assertEquals("with the budget it always had", "2.0", budget(edit, 3 * gb))
        assertEquals("a 512 edit", "1.25", budget(key(512, 512, "image"), 3 * gb))
        assertEquals("a 512 edit with a second picture", "1.25", budget(key(512, 512, "image", "reference"), 3 * gb))
        assertEquals("with a third", "2.0", budget(key(512, 512, "image", "reference", "reference_3"), 3 * gb))
        assertEquals("a large picture", "2.0", budget(key(1280, 1280), 3 * gb))
        // ⚠ What only the launch knows: the file's size, and whether the GPU had room.
        val launch = BackendProcess.launchRequest(ctx, klein, Res(1024, 1024), gpu = true)
        fun started(r: DitMemoryPlan.Request) = DitMemoryPlan.launch(small.memoryBudget, r, DitMemoryPlan.Device.of(s21, 3 * gb)).budget
        assertEquals("the control: an 8-bit import", "1.25", started(launch.copy(ditBytes = 4_300_629_440L)))
        assertEquals("a 16-bit import keeps the chip's rule", DitMemoryPlan.launch(null, launch.copy(ditBytes = 7_750_000_000L), DitMemoryPlan.Device.of(s21, 3 * gb)).budget,
            started(launch.copy(ditBytes = 7_750_000_000L)))
        assertEquals("on the CPU after all", "2.0", started(launch.copy(ditBytes = 7_750_000_000L, gpu = false)))
        fun asked(spec: ModelSpec) = DitMemoryPlan.keyBudget(DitMemoryPlan.Request(spec, width = 512, height = 512, gpu = true), DitMemoryPlan.Device.of(s21))
        val import = klein.copy(files = emptyList(), builds = emptyList())
        assertEquals("an imported 4B", "1.25", asked(import))
        assertEquals("an imported 9B, whose size the key does not know", null, asked(import.copy(ownDitParts = true)))
        DeviceProbe.measuredForTest(s21.copy(arch = 73, soc = "SM8550", vtcmMb = 8))
        Prefs.setLowRam(ctx, Prefs.KEY_DIT_GPU, true)
        assertEquals("from v73 on nothing changes", null, key(512, 512).memoryBudget)
    }
}
