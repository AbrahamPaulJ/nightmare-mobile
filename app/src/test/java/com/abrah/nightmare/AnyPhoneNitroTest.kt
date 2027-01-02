package com.abrah.nightmare

import android.content.Context
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.ui.ModelRow
import com.abrah.nightmare.ui.cardLine
import com.abrah.nightmare.ui.routeOf
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.util.ReflectionHelpers
import java.io.File

/** ⭐⭐ NitroFusion 2 and Klein 4B on a phone without a Snapdragon: straight to the CPU, and nothing else moves ([DitGpu.offSnapdragon]). */
@RunWith(RobolectricTestRunner::class)
class AnyPhoneNitroTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val others = listOf("Mediatek" to "MT6989", "Samsung" to "s5e9945", "Google" to "Tensor G4", "" to "MT6835")
    private val nitro get() = ModelCatalog.byId("nitrofusion2")!!
    private val klein4 get() = ModelCatalog.byId("flux2_klein_4b")!!
    private val klein9 get() = ModelCatalog.byId("flux2_klein_9b")!!

    private fun onChip(maker: String, soc: String) {
        ReflectionHelpers.setStaticField(Build::class.java, "SOC_MANUFACTURER", maker)
        ReflectionHelpers.setStaticField(Build::class.java, "SOC_MODEL", soc)
        ctx.getSharedPreferences("device_probe", Context.MODE_PRIVATE).edit().clear().commit()
        DeviceProbe.measuredForTest(null)
        DeviceProbe.loadHmxVerdict(ctx)
        DitGpu.failedForTest(false)
        CpuFeatures.i8mmForTest = true
    }

    private fun gb(n: Double) = DeviceProbe.caps().copy(ramBytes = (n * (1L shl 30)).toLong())

    @After
    fun clear() {
        onChip("", "")
        DitGpu.openClForTest = null
        DitGpu.playForTest = null
        CpuFeatures.i8mmForTest = null
        CpuFeatures.v82ForTest = null
        DitRoute.setForTest(emptyMap())
    }

    @Test
    fun itRunsOnTheCpuWithOrWithoutAnOpenClDriver() {
        for ((maker, soc) in others) for (openCl in listOf(true, false)) {
            onChip(maker, soc)
            DitGpu.openClForTest = openCl
            val caps = gb(11.0)
            val said = "$soc, OpenCL $openCl"
            assertEquals(said, listOf("dit.gguf" to 3_506_423_872L), nitro.buildFor(caps)!!.files.take(1).map { it.name to it.bytes })
            assertEquals(said, "CPU", routeOf(nitro, caps))
            assertEquals(said, "route: CPU (Auto)", BackendProcess.routeLine(nitro, gpuRoute = DitGpu.runs(nitro, caps), caps = caps))
            val env = DitGpu.launchEnv(ctx, nitro, caps)
            assertEquals(said, BlankDiagnosis.CPU_ALL, env["NM_DIT_BACKEND"])
            assertEquals(said, Res(512, 512), nitro.bornAt)
            assertEquals(1, nitro.steps)
            // A CPU pick is the same route, with the same files; the GPU cannot be picked.
            DitRoute.setForTest(mapOf(nitro.id to RunOn.CPU))
            assertEquals(said, 3_506_423_872L, nitro.buildFor(caps)!!.files.first().bytes)
            assertEquals(said, "CPU", routeOf(nitro, caps))
            DitRoute.setForTest(emptyMap())
            assertEquals(said, if (openCl) DitRoute.No.UNTESTED else DitRoute.No.NO_OPENCL, DitRoute.whyNot(nitro, RunOn.GPU, caps))
            // Klein 4B is offered where it was, on the CPU now; 9B nowhere.
            assertEquals(said, openCl, klein4.buildFor(caps) != null)
            assertEquals(said, "CPU", routeOf(klein4, caps))
            assertNull(said, klein9.buildFor(caps))
        }
    }

    @Test
    fun theCardSaysExperimentalAndUnder8GbItSaysTheRam() {
        for ((maker, soc) in others) {
            onChip(maker, soc)
            DitGpu.openClForTest = true
            fun line(caps: DeviceProbe.Caps) = cardLine(ModelRow(nitro, installed = false, selected = false, build = nitro.buildFor(caps), needsRam = nitro.ramNeeded(caps)), caps)
            assertEquals(soc, R.string.experimental_on, line(gb(7.3))!!.res)
            assertEquals(soc, R.string.experimental_on, line(gb(11.0))!!.res)
            val small = gb(5.5)
            assertNull(soc, nitro.buildFor(small))
            assertEquals(soc, R.string.needs_ram_gb, line(small)!!.res)
            assertEquals(soc, listOf<Any>(8), line(small)!!.args)
            // Klein 4B had no RAM limit there and has none now.
            assertNotNull(soc, klein4.buildFor(small))
        }
    }

    /** ⭐ A copy that is on the phone stays usable, under the RAM limit and with the other weights file too, and nothing is asked for again. */
    @Test
    fun anInstalledCopyIsKept() {
        for (openCl in listOf(true, false)) for (ram in listOf(5.5, 11.0)) for (build in nitro.builds) {
            onChip("Google", "Tensor G4")
            DitGpu.openClForTest = openCl
            DeviceProbe.measuredForTest(gb(ram))
            val said = "OpenCL $openCl, $ram GB, ${build.files.first().bytes} bytes"
            assertTrue("the control: nothing is here", nitro.missing(ctx).isNotEmpty())
            for (f in build.files) sparseFile(File(nitro.ownDir(ctx), f.name), f.bytes)
            assertEquals(said, emptyList<String>(), nitro.missing(ctx))
            assertTrue(said, nitro.keptHere(DeviceProbe.caps()))
            // ⚠ Half a file is no copy.
            sparseFile(File(nitro.ownDir(ctx), "dit.gguf"), 1000)
            assertEquals(said, listOf("dit.gguf"), nitro.missing(ctx))
            nitro.ownDir(ctx).deleteRecursively()
        }
        onChip("QTI", "SM8750")
        assertFalse(nitro.keptHere(DeviceProbe.caps()))
    }

    /** ⚠ The run log's long CPU warning names an NPU, a GPU and another model's 96 minutes: not for one step at 512x512. Klein 4B keeps it. */
    @Test
    fun theRunLogSaysNothingOfAnotherModel() {
        onChip("Google", "Tensor G4")
        DitGpu.openClForTest = true
        val caps = gb(11.0)
        fun words(s: ModelSpec, sampler: SdSampler) = sampler.cpuWords(Node("s", sampler.name, params = mapOf("model" to s.id)), s, caps)
        assertNull(words(nitro, SdSampler.ZIMAGE))
        assertEquals(R.string.run_dit_all_cpu, words(klein4, SdSampler.FLUX2))
    }

    /** ⚠ Only for a model that takes this route: Z-Image itself is not offered there, and its launch fetched a file nothing reads. */
    @Test
    fun onlyItsOwnDecoderIsFetched() {
        onChip("Google", "Tensor G4")
        DitGpu.openClForTest = false
        val caps = gb(11.0)
        val asked = mutableListOf<String>()
        fun launch(s: ModelSpec) { DitGpu.taeTried.clear(); DitGpu.launchTinyDecoder(ctx, s, caps, background = { it() }) { asked += s.id } }
        for (s in ModelCatalog.builtIn.filter { it.isDit }) launch(s)
        assertEquals(listOf(nitro.id), asked)
        DitGpu.taeTried.clear()
    }

    /** ⚠ Told before the download: without [GpuSteps] an engine for these cores exists only as the one that links an OpenCL driver, and for still older ones there is none. */
    @Test
    fun oldCoresAreToldBeforeTheDownload() {
        onChip("Google", "Tensor G4")
        CpuFeatures.i8mmForTest = false
        CpuFeatures.v82ForTest = true
        DitGpu.openClForTest = true
        assertNotNull(nitro.buildFor(gb(11.0)))
        DitGpu.openClForTest = false
        assertNotNull("the one without OpenCL, beside the GPU's program", nitro.buildFor(gb(11.0)))
        fun told() {
            assertNull(nitro.buildFor(gb(11.0)))
            assertTrue(nitro.coresTooOld)
            assertEquals(R.string.cannot_run_it, cardLine(ModelRow(nitro, installed = false, selected = false, build = null), gb(11.0))!!.res)
        }
        try { GpuSteps.ready = false; told() } finally { GpuSteps.ready = GpuSteps.ON }
        CpuFeatures.v82ForTest = false
        told()
    }

    /** ⭐ The other build keeps what every build had until now: offered with an OpenCL driver alone, and called the GPU's. */
    @Test
    fun theOtherBuildIsUnchanged() {
        for ((maker, soc) in others) {
            onChip(maker, soc)
            DitGpu.playForTest = true
            DitGpu.openClForTest = true
            val caps = gb(5.5)
            for (spec in listOf(nitro, klein4)) {
                assertNotNull(soc, spec.buildFor(caps))
                assertEquals(soc, "GPU", routeOf(spec, caps))
                assertEquals(soc, DitGpu.BACKEND, DitGpu.launchEnv(ctx, spec, caps)["NM_DIT_BACKEND"])
            }
            assertEquals(Res(1024, 1024), nitro.bornAt)
            DitGpu.openClForTest = false
            for (spec in listOf(nitro, klein4, klein9)) assertNull(soc, spec.buildFor(caps))
        }
    }

    /** ⚠ No Snapdragon moves: the whole catalogue answers the same with the rule on and off, on every chip the app knows. */
    @Test
    fun noSnapdragonChanges() {
        for (soc in DeviceProbe.SOC_TO_ARCH.keys) for (openCl in listOf(true, false)) for (ram in listOf(5.5, 7.3, 11.0)) {
            onChip("QTI", soc)
            DitGpu.openClForTest = openCl
            val caps = gb(ram)
            fun all() = ModelCatalog.builtIn.filter { it.isDit }.map { s ->
                listOf(s.id, s.buildFor(caps), routeOf(s, caps), s.ramNeeded(caps), s.bornAt, BackendProcess.routeLine(s, DitGpu.runs(s, caps), caps), DitGpu.launchEnv(ctx, s, caps))
            }
            DitGpu.playForTest = true
            val before = all()
            DitGpu.playForTest = false
            assertEquals("$soc, OpenCL $openCl, $ram GB", before, all())
            assertFalse(soc, DitGpu.offSnapdragon(caps))
            assertEquals(soc, openCl, DitGpu.switchShown(caps))
        }
        // ⚠ A chip no table knows, and one that names no maker, keep it too.
        for ((maker, soc) in listOf("QTI" to "SM7750", "QTI" to "SM9999", "" to "")) {
            onChip(maker, soc)
            DitGpu.openClForTest = true
            assertTrue("$maker $soc", DitGpu.switchShown())
        }
    }

    /** ⭐ No dead switch: without a Snapdragon no model takes the GPU route it switches, so Settings has nothing to switch. [GpuSteps] has no switch. */
    @Test
    fun settingsHidesTheSwitchThatDoesNothing() {
        for ((maker, soc) in others) {
            onChip(maker, soc)
            DitGpu.openClForTest = true
            assertFalse(soc, DitGpu.switchShown())
            assertTrue(soc, ModelCatalog.builtIn.filter { it.isDit && !GpuSteps.wants(it) }.none { routeOf(it, DeviceProbe.caps()) == "GPU" })
            DitGpu.playForTest = true
            assertTrue(soc, DitGpu.switchShown())
            DitGpu.playForTest = null
        }
    }
}
