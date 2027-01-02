package com.abrah.nightmare

import androidx.test.core.app.ApplicationProvider
import java.io.IOException
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * ⭐ Cores without dotprod, fp16 or atomics (Cortex-A73, A53): no build of the image engine runs there, the ARMv8.2 one included, so no DiT model
 * is offered, nothing is downloaded and nothing starts. The 888 and the Pixel 6, whose cores lack i8mm alone, keep theirs.
 */
@RunWith(RobolectricTestRunner::class)
class EngineOldCoresTest {
    private val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val sd835 = DeviceProbe.Caps(arch = 62, vtcmMb = 0, measured = false, soc = "MSM8998")
    private val sd888 = DeviceProbe.Caps(arch = 68, vtcmMb = 4, measured = false, soc = "SM8350")
    private val elite = DeviceProbe.Caps(arch = 79, vtcmMb = 8, measured = true, soc = "SM8750")
    private val anima = ModelCatalog.all.first { it.isDit && it.family == Family.ANIMA_DIT && it.buildFor(sd888) != null }
    private val esrgan = UpscalerCatalog.ALL.first { it.ggml && !it.diffusion }
    private var asked = 0

    @Before fun old() {
        CpuFeatures.i8mmForTest = false; CpuFeatures.v82ForTest = false; DitGpu.openClForTest = true
        DitEngine.downloadForTest = { _, _, _ -> asked++; throw IOException("no network") }
    }

    @After fun clean() {
        CpuFeatures.i8mmForTest = null; CpuFeatures.v82ForTest = null; DitGpu.openClForTest = null; DitEngine.downloadForTest = null
        DitEngine.dir(ctx).deleteRecursively(); BackendProcess.modelsDir(ctx).deleteRecursively()
    }

    @Test fun noDitModelIsOffered() {
        for (caps in listOf(sd835, sd888, elite)) for (m in ModelCatalog.all.filter { it.isDit }) {
            assertNull("${m.id} on ${caps.soc}", m.buildFor(caps))
            assertTrue(m.id, m.chipBlocked(caps))
        }
        CpuFeatures.v82ForTest = true
        assertNotNull("the control: an 888 keeps Anima on its processor", anima.buildFor(sd888))
        CpuFeatures.i8mmForTest = true; CpuFeatures.v82ForTest = false
        assertNotNull("the control: with i8mm the other question is not asked", anima.buildFor(elite))
    }

    /** ⭐ Cores that lack i8mm alone, and no OpenCL driver: the one build for them is the GPU's, which links that driver. */
    @Test fun withoutI8mmTheEngineNeedsOpenClToo() {
        CpuFeatures.v82ForTest = true
        assertTrue("the control: an 888", DitEngine.startsHere)
        DitGpu.openClForTest = false
        assertFalse(DitEngine.startsHere)
        for (caps in listOf(sd888, DeviceProbe.Caps(arch = 68, vtcmMb = 0, measured = false, soc = ""))) assertNull(caps.soc, anima.buildFor(caps))
        val said = listOf(
            assertThrows(IOException::class.java) { DitEngine.install(ctx, onProgress = {}) },
            assertThrows(IOException::class.java) { ModelInstaller.install(ctx, anima, anima.builds.first(), onProgress = {}) },
            assertThrows(IOException::class.java) { UpscalerCatalog.ensureEngine(ctx, esrgan) },
        ).map { it.message!! }
        for (s in said) assertTrue("the driver, not the cores: $s", s.endsWith(": " + ctx.getString(R.string.run_on_no_opencl)) && DitEngine.OLD_CORES !in s)
        assertEquals("a host was asked", 0, asked)
        CpuFeatures.i8mmForTest = true
        assertTrue("the control: with i8mm the NPU engine needs no OpenCL", DitEngine.startsHere)
        assertFalse(DitEngine.URL, "gpu" in DitEngine.URL)
    }

    /** ⭐ No switch, route or chip gives cores without i8mm an engine built with it: a chip the app does not know was one. */
    @Test fun withoutI8mmItIsAlwaysTheArmv82Build() {
        CpuFeatures.v82ForTest = true
        assertFalse("nothing here asks for the GPU", DitGpu.wanted(DeviceProbe.Caps(arch = 79, vtcmMb = 8, measured = true, soc = "SM8750")))
        assertFalse(DitGpu.wanted())
        assertTrue(DitEngine.URL, DitEngine.URL.endsWith("-gpu-v82.zip"))
        assertEquals(DitEngine.URL, DitEngine.current().url)
        assertEquals(DitEngine.current().fileBytes, DitEngine.FILE_BYTES)
    }

    /** ⭐ Where the GPU works out Anima's steps beside the engine, the engine is never one of ggml's GPU ones, and needs no `libOpenCL.so`. */
    @Test fun beside_the_gpu_program_the_engine_has_no_opencl() {
        CpuFeatures.v82ForTest = true; DitGpu.openClForTest = false
        assertFalse("the control: without it such a phone has no engine", DitEngine.startsHere)
        try {
            GpuSteps.ready = true; GpuSteps.forced = true; GpuSteps.play = false
            for (openCl in listOf(false, true)) {
                DitGpu.openClForTest = openCl
                assertTrue(DitEngine.startsHere)
                CpuFeatures.i8mmForTest = false
                assertTrue(DitEngine.URL, DitEngine.URL.endsWith("-cpu-v82.zip"))
                CpuFeatures.i8mmForTest = true
                assertEquals(DitEngine.npuPin, DitEngine.pin)
                assertEquals(DitEngine.current().fileBytes, DitEngine.FILE_BYTES)
            }
            CpuFeatures.i8mmForTest = false; CpuFeatures.v82ForTest = false
            assertFalse("cores too old for either build", DitEngine.startsHere)
            CpuFeatures.v82ForTest = true
            GpuSteps.play = true
            assertTrue("the store's build keeps the GPU one: ${DitEngine.URL}", DitEngine.URL.endsWith("-gpu-v82.zip"))
        } finally { GpuSteps.ready = GpuSteps.ON; GpuSteps.forced = false; GpuSteps.play = BuildConfig.PLAY }
    }

    @Test fun otherModelsAreNotTouched() {
        val sdxl = ModelCatalog.all.first { !it.isDit && it.buildFor(elite) != null }
        assertNotNull(sdxl.id, sdxl.buildFor(elite))
        assertFalse(sdxl.chipBlocked(elite))
    }

    @Test fun nothingIsDownloaded() {
        val engine = assertThrows(IOException::class.java) { DitEngine.install(ctx, onProgress = {}) }
        assertTrue(engine.message, engine.message!!.endsWith(DitEngine.OLD_CORES))
        val model = assertThrows(IOException::class.java) { ModelInstaller.install(ctx, anima, anima.builds.first(), onProgress = {}) }
        assertEquals("${anima.label} ${DitEngine.OLD_CORES}", model.message)
        val up = assertThrows(IOException::class.java) { UpscalerCatalog.ensureEngine(ctx, esrgan) }
        assertEquals("${esrgan.label} ${DitEngine.OLD_CORES}", up.message)
        assertEquals("a host was asked", 0, asked)
        CpuFeatures.v82ForTest = true
        assertThrows(IOException::class.java) { DitEngine.install(ctx, onProgress = {}) }
        assertTrue("the control: an 888 asks", asked > 0)
    }

    /** ⚠ One an older app version fetched is no engine there. */
    @Test fun anEngineFromBeforeIsNoEngine() {
        DitEngine.dir(ctx).mkdirs()
        sparseFile(DitEngine.file(ctx), DitEngine.FILE_BYTES)
        assertFalse(DitEngine.isInstalled(ctx))
        val up = assertThrows(IOException::class.java) { UpscalerCatalog.ensureEngine(ctx, esrgan) }
        assertTrue(up.message, DitEngine.OLD_CORES in up.message!!)
    }

    @Test fun theEnginesUpscalersAreNotOfferedEither() {
        assertFalse(esrgan.runsOn(sd835)); assertFalse(esrgan.runsOn(elite))
        val qnn = UpscalerCatalog.ALL.first { !it.ggml }
        assertTrue(qnn.runsOn(elite))
        CpuFeatures.v82ForTest = true
        assertTrue("the control", esrgan.runsOn(sd888))
    }

    /** ⚠ The launch refuses before it looks for the engine, and a Run says it before the engine's download is offered. */
    @Test fun theLaunchAndTheRunSayIt() {
        val src = java.io.File("src/main/java/com/abrah/nightmare/")
        val launch = java.io.File(src, "BackendProcess.kt").readText()
        assertTrue(launch.indexOf("dit && !DitEngine.startsHere") in 1 until launch.indexOf("dit && !DitEngine.isInstalled(context)"))
        val vm = java.io.File(src, "HarnessViewModel.kt").readText()
        assertTrue(vm.indexOf("spec?.coresTooOld == true") in 1 until vm.indexOf("spec.isDit && !com.abrah.nightmare.DitEngine.isInstalled(ctx)"))
        assertTrue(vm.indexOf("wan.coresTooOld") in 1 until vm.indexOf("if (wan.buildFor(caps) == null)"))
    }
}
