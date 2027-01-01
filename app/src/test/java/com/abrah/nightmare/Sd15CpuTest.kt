package com.abrah.nightmare

import android.app.Application
import android.content.Context
import android.os.Build
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.ui.routeOf
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.util.ReflectionHelpers

/** ⭐⭐ SD 1.5 on the CPU or GPU: a phone with no Snapdragon from its first start to the download, and where the model then runs. */
@RunWith(RobolectricTestRunner::class)
class Sd15CpuTest {
    private val ctx: Application = ApplicationProvider.getApplicationContext()
    private val others = listOf("Mediatek" to "MT6989", "Samsung" to "s5e9945", "Google" to "Tensor G4")
    private val five = ModelCatalog.SD15_CPU_BYTES.keys.toList()
    private var selected = ""

    private fun onChip(maker: String, soc: String) {
        ReflectionHelpers.setStaticField(Build::class.java, "SOC_MANUFACTURER", maker)
        ReflectionHelpers.setStaticField(Build::class.java, "SOC_MODEL", soc)
        ctx.getSharedPreferences("device_probe", Context.MODE_PRIVATE).edit().clear().commit()
        DeviceProbe.measuredForTest(null)
        DeviceProbe.loadHmxVerdict(ctx)
    }

    private fun installedAt(first: Long, last: Long) {
        val info = ctx.packageManager.getPackageInfo(ctx.packageName, 0).apply { firstInstallTime = first; lastUpdateTime = last }
        org.robolectric.Shadows.shadowOf(ctx.packageManager).installPackage(info)
    }

    @Before
    fun before() { selected = SelectedModel.id }

    @After
    fun after() {
        onChip("", "")
        DitGpu.openClForTest = null
        DitRoute.setForTest(emptyMap())
        MnnRoute.failedForTest(false)
        MnnRoute.lastOnGpu = false
        SelectedModel.set(ctx, selected)
        BackendProcess.modelsDir(ctx).deleteRecursively()
        ModelCatalog.root(ctx).deleteRecursively()
        ctx.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE).edit().clear().commit()
    }

    /** ⭐ The five are first among what such a phone can have, once each, and a Snapdragon's list has no row more than before. */
    @Test
    fun theFiveAreOfferedWhereThereIsNoNpu() {
        onChip("QTI", "SM8750")
        val before = ModelCatalog.builtIn
        assertTrue(before.none { it.backendType == ModelCatalog.SD15_CPU })
        for ((maker, soc) in others) {
            onChip(maker, soc)
            val caps = DeviceProbe.caps()
            assertEquals(soc, before.map { it.id }, ModelCatalog.builtIn.map { it.id })
            assertEquals(soc, five, ModelCatalog.all.filter { it.buildFor(caps) != null && !it.isDit }.map { it.id })
            for (id in five) {
                val spec = ModelCatalog.byId(id)!!
                val build = spec.buildFor(caps)!!
                assertEquals(ModelCatalog.SD15_CPU_BASE_URL + ModelCatalog.SD15_CPU_BYTES.getValue(id).first, spec.url(build))
                assertTrue(spec.url(build), spec.url(build).startsWith("https://huggingface.co/xororz/sd-mnn/resolve/"))
                // ⚠ The weights lie beside each network: a download that keeps the .mnn alone draws nothing.
                for (net in listOf("clip_v2", "unet", "vae_decoder", "vae_encoder")) assertTrue("$id $net", spec.wanted("$net.mnn") && spec.wanted("$net.mnn.weight"))
                assertEquals(Res(512, 512), spec.native)
            }
        }
        // ⭐ A Snapdragon whose NPU is older than every runtime here, once measured. ⚠ An unknown one is offered the NPU still.
        DeviceProbe.measuredForTest(DeviceProbe.Caps(66, 2, measured = true, soc = "SM8250"))
        assertEquals(ModelCatalog.SD15_CPU, ModelCatalog.byId(V1_MODEL)!!.backendType)
        onChip("QTI", "SM7750")
        assertEquals(ModelCatalog.SD15_NPU, ModelCatalog.byId(V1_MODEL)!!.backendType)
    }

    /** ⭐⭐ First start: the view, then AbsoluteReality offered; the tap opens Text to image on it with the download of its CPU files. */
    @Test
    fun theFirstStartLeadsToTheDownload() {
        for ((maker, soc) in others) {
            onChip(maker, soc)
            ctx.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE).edit().clear().commit()
            installedAt(1000, 1000)
            Prefs.load(ctx)
            val vm = HarnessViewModel(ctx)
            try {
                assertNull("the view is asked first", vm.startOffer)
                vm.chooseDefaultView(MainView.NODES)
                val offer = vm.startOffer
                assertNotNull(soc, offer)
                assertEquals(V1_MODEL, offer!!.fastest.id)
                assertNull("one model", offer.quality)
                vm.chooseStartModel(offer.fastest)
                assertEquals("txt2img", vm.openedRecipeId)
                val asked = (vm.missingModel as HarnessViewModel.MissingModel.Checkpoint).offer
                assertEquals(V1_MODEL, asked.id)
                assertEquals(1_190_041_452L, asked.buildFor(DeviceProbe.caps())!!.bytes)
                assertNull("only asked", vm.installing)
                Prefs.load(ctx)
                assertFalse("answered", Prefs.startModelAsk)
            } finally { vm.viewModelScope.cancel() }
        }
    }

    /** ⭐ A phone that had the app already, its question long settled with nothing to offer, is asked once; a Snapdragon never by an update. */
    @Test
    fun anUpdateBringsTheOfferOnce() {
        fun settled() = ctx.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE).edit().clear()
            .putString("default_view", "NODES").putBoolean("start_model_ask", false).commit()
        installedAt(1000, 2000)
        onChip("Mediatek", "MT6989"); settled(); Prefs.load(ctx)
        assertTrue(Prefs.startModelAsk)
        val vm = HarnessViewModel(ctx)
        try {
            assertEquals(V1_MODEL, vm.startOffer!!.fastest.id)
            vm.dismissStartOffer()
            assertNull(vm.startOffer)
        } finally { vm.viewModelScope.cancel() }
        Prefs.load(ctx)
        assertFalse("Not now is an answer", Prefs.startModelAsk)
        onChip("QTI", "SM8750"); settled(); Prefs.load(ctx)
        assertFalse(Prefs.startModelAsk)
    }

    /** ⭐ Auto: the GPU on a Snapdragon, the CPU elsewhere; the person's pick decides over both. */
    @Test
    fun autoTakesTheGpuOfASnapdragonAlone() {
        val mali = DeviceProbe.Caps(DeviceProbe.FLOOR_ARCH, 0, true, "MT6989", qualcomm = false)
        val adreno = DeviceProbe.Caps(66, 2, measured = true, soc = "SM8250")
        val spec = ModelCatalog.builtInFor(mali).single { it.id == V1_MODEL }
        DitGpu.openClForTest = true
        assertEquals(listOf(RunOn.AUTO, RunOn.GPU, RunOn.CPU), DitRoute.rows(spec))
        assertTrue(DitRoute.offered(spec, mali))
        assertEquals("CPU", routeOf(spec, mali, RunOn.AUTO))
        assertEquals("GPU", routeOf(spec, mali, RunOn.GPU))
        assertEquals("GPU", routeOf(spec, adreno, RunOn.AUTO))
        assertEquals("CPU", routeOf(spec, adreno, RunOn.CPU))
        // ⭐ …and the run log names the same: it said "NPU" of every model but a DiT.
        DeviceProbe.measuredForTest(adreno)
        assertEquals("GPU", MnnRoute.where(spec))
        DeviceProbe.measuredForTest(mali)
        assertEquals("CPU", MnnRoute.where(spec))
        assertNull(MnnRoute.where(ModelCatalog.byId("flux2_klein_4b")))
        // ⚠ A pick for an MNN model is no reason to download the DiT models' GPU engine.
        onChip("Mediatek", "MT6989")
        DitRoute.setForTest(mapOf(V1_MODEL to RunOn.GPU))
        assertFalse(DitRoute.anyGpu())
        DitRoute.setForTest(mapOf("flux2_klein_4b" to RunOn.GPU))
        assertTrue(DitRoute.anyGpu())
        DitGpu.openClForTest = false
        assertEquals(DitRoute.No.NO_OPENCL, DitRoute.whyNot(spec, RunOn.GPU, adreno))
        assertEquals("CPU", routeOf(spec, adreno, RunOn.GPU))
    }

    /** ⚠ SDXL's own MNN imports ask for the GPU as before, on every chip, with no driver found and after an SD 1.5 failure; only a CPU pick differs. */
    @Test
    fun sdxlKeepsItsGpu() {
        val xl = ModelSpec(id = "xl", label = "xl", builds = emptyList(), family = Family.SDXL, backendType = ModelCatalog.SDXL_MNN, runtime = Runtime.CPU, prompt = "", negative = "")
        MnnRoute.failedForTest(true)
        for ((maker, soc) in others + ("QTI" to "SM8750")) for (driver in listOf(true, false)) {
            onChip(maker, soc)
            MnnRoute.failedForTest(true)
            DitGpu.openClForTest = driver
            DitRoute.setForTest(emptyMap())
            assertTrue("$soc $driver", MnnRoute.asksGpu(ModelCatalog.SDXL_MNN, xl))
            assertEquals("$soc $driver", if (driver) "GPU" else "CPU", routeOf(xl, DeviceProbe.caps()))
            DitRoute.setForTest(mapOf("xl" to RunOn.CPU))
            assertFalse("$soc $driver, by hand", MnnRoute.asksGpu(ModelCatalog.SDXL_MNN, xl))
        }
    }

    /** ⭐ A GPU that crashed or drew one colour is left for the CPU, a pick of it included, and stays left after a restart. */
    @Test
    fun aGpuThatFailsIsLeftForTheCpu() {
        val adreno = DeviceProbe.Caps(66, 2, measured = true, soc = "SM8250")
        DeviceProbe.measuredForTest(adreno)
        DitGpu.openClForTest = true
        val spec = ModelCatalog.byId(V1_MODEL)!!
        fun exit(code: Int, byApp: Boolean = false) = BackendProcess.Exit(code, 0L, byApp, 1)
        val blank = "the engine returned a blank picture (every pixel #000000)"
        // ⚠ The controls: Cancel, Android's memory, an ordinary error, and a crash of a picture the CPU was drawing.
        MnnRoute.lastOnGpu = true
        assertFalse(MnnRoute.learnFailed(ctx, V1_MODEL, exit(143, byApp = true), "EOFException"))
        assertFalse(MnnRoute.learnFailed(ctx, V1_MODEL, exit(137), "EOFException"))
        assertFalse(MnnRoute.learnFailed(ctx, V1_MODEL, null, "SocketTimeoutException"))
        // ⚠ …and another model's crash after a cancelled picture, which leaves the mark on.
        assertFalse(MnnRoute.learnFailed(ctx, "flux2_klein_4b", exit(139), "EOFException"))
        assertFalse(MnnRoute.learnFailed(ctx, null, exit(139), "EOFException"))
        MnnRoute.lastOnGpu = false
        assertFalse(MnnRoute.learnFailed(ctx, V1_MODEL, exit(139), blank))
        assertEquals("GPU", routeOf(spec, adreno))

        for ((end, why) in listOf(exit(139) to "EOFException", null to blank, null to "Failed to create temporary MNN UNET session!")) {
            MnnRoute.failedForTest(false)
            DitRoute.set(ctx, V1_MODEL, RunOn.GPU)
            MnnRoute.lastOnGpu = true
            assertTrue(why, MnnRoute.learnFailed(ctx, V1_MODEL, end, why))
            assertEquals(RunOn.AUTO, DitRoute.choice(V1_MODEL))
            assertEquals("CPU", routeOf(spec, adreno))
        }
        MnnRoute.failedForTest(false)
        DitGpu.load(ctx)
        assertEquals("after a restart", "CPU", routeOf(spec, adreno))
        assertEquals("by hand it is tried again", "GPU", routeOf(spec, adreno, RunOn.GPU))
    }

    /** ⚠ The Mali driver's own folder is on SD 1.5's library path alone: with it SDXL's Auto could move from the CPU to that GPU. */
    @Test
    fun onlySd15LooksInTheMaliDriversFolder() {
        val mali = "/vendor/lib64/egl/mt6989"
        assertEquals(mali, MnnRoute.launchDir(ModelCatalog.SD15_CPU, mali))
        for (type in listOf(ModelCatalog.SDXL_MNN, ModelCatalog.SD15_NPU, "flux", null)) assertNull("$type", MnnRoute.launchDir(type, mali))
        assertNull("no Mali", MnnRoute.launchDir(ModelCatalog.SD15_CPU, null))
    }

    /** ⭐ A phone sold with 6 GB starts at 384x384, one with 8 GB at 512x512: the flow, a new node and the size kept for the model. Every size stays. */
    @Test
    fun aPhoneWithLittleMemoryStartsSmaller() {
        val recipe = com.abrah.nightmare.canvas.RECIPES.first { it.id == "txt2img" }
        for ((ram, side) in listOf(5_600L to 384, 7_400L to 512, 0L to 512)) {
            onChip("Mediatek", "MT6989")
            DeviceProbe.measuredForTest(DeviceProbe.Caps(DeviceProbe.FLOOR_ARCH, 0, true, "MT6989", ramBytes = ram * 1_000_000L, qualcomm = false))
            val spec = ModelCatalog.byId(V1_MODEL)!!
            assertEquals("$ram", Res(side, side), spec.bornAt)
            val offered = Recommended.start()!!.fastest
            assertEquals("$ram, the card of the first start", V1_MODEL to "${side}x$side", offered.id to com.abrah.nightmare.ui.startSize(offered, DeviceProbe.caps()))
            assertEquals("the list and its first are as they were", ModelCatalog.SD15_CPU_SIZES, spec.resolutions)
            ctx.getSharedPreferences("nightmare", Context.MODE_PRIVATE).edit().clear().commit()
            SelectedModel.set(ctx, "flux2_klein_4b")
            fun added() = com.abrah.nightmare.canvas.CanvasState(recipe.build())
                .addNode(SdSampler.SD15, com.abrah.nightmare.canvas.Pt(0f, 0f)).workflow.graph.nodes.last()
            assertEquals("$ram, a new node", "$side", added().params["width"])
            SelectedModel.set(ctx, V1_MODEL)
            assertEquals("$ram, the model in use", Res(side, side), SelectedModel.res)
            val node = recipe.build().graph.nodes.single { it.params["model"] == V1_MODEL }
            assertEquals("$ram, the flow", "$side" to "$side", node.params["width"] to node.params["height"])
        }
        // ⚠ The controls: another model on the small phone, and the NPU's own files of the same model.
        DeviceProbe.measuredForTest(DeviceProbe.Caps(79, 8, true, "SM8750", ramBytes = 5_600_000_000L))
        assertEquals(Res(512, 512), ModelCatalog.byId(V1_MODEL)!!.bornAt)
        assertEquals(Res(768, 768), ModelCatalog.byId("flux2_klein_9b")!!.bornAt)
    }

    /** ⭐ Inpaint opens on a phone without a Snapdragon, on one of the five. ⚠ The control: a flow that needs the NPU stays shut. */
    @Test
    fun itPaintsAMask() {
        val recipes = com.abrah.nightmare.canvas.RECIPES
        for ((maker, soc) in others) {
            onChip(maker, soc)
            val caps = DeviceProbe.caps()
            for (id in five) for (inpaint in listOf(true, false)) assertTrue("$soc $id $inpaint", SdSampler.takes(inpaint, ModelCatalog.byId(id)!!, caps))
            val recipe = recipes.single { it.id == "inpaint" }
            assertTrue(soc, recipe.runsOnDevice(caps))
            assertFalse(soc, recipes.single { it.id == "t2v" }.runsOnDevice(caps))
            SelectedModel.set(ctx, V1_MODEL)
            val node = recipe.build().graph.nodes.single { it.type == SdSampler.typeFor(Family.SD15, true) }
            assertEquals(soc, V1_MODEL, node.params["model"])
        }
    }

    private companion object { const val PREFS_FILE = "nightmare.prefs" }
}
