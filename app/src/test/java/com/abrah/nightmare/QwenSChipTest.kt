package com.abrah.nightmare

import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.canvas.RECIPES
import com.abrah.nightmare.canvas.Refusal
import com.abrah.nightmare.canvas.runsOn
import com.abrah.nightmare.ui.ModelRow
import com.abrah.nightmare.ui.cardLine
import java.io.File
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

/** ⭐ GitHub #226: Qwen Image 2.1 Turbo on the 8s Gen 3, 8s Gen 4 and 7 Gen 4, with its small decoder ([ModelSpec.qwenOnSChip]). */
@RunWith(RobolectricTestRunner::class)
class QwenSChipTest {
    private val ctx = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val turbo = ModelCatalog.byId("qwen_image_2_1_turbo")!!
    private val base = ModelCatalog.byId("qwen_image_2_1")!!
    private val tae = ModelCatalog.QWEN21_TAE

    private fun caps(soc: String, arch: Int = 73, vtcm: Int = 8) = DeviceProbe.Caps(arch, vtcm, measured = true, soc = soc, ramBytes = 11L shl 30)
    private val s8g3 = caps("SM8635", vtcm = 4)
    private val sChips = listOf(s8g3, caps("SM8735"), caps("SM7750", vtcm = 4))
    private val others = listOf(caps("SM8550"), caps("SM7675"), caps("SM8650", 75), caps("SM8750", 79), caps("SM8850", 81))

    @Before
    @After
    fun reset() {
        DeviceProbe.measuredForTest(null)
        DeviceProbe.hmxI8BadForTest(false)
        DitGpu.taeTried.clear()
        QwenDecode.resetForTest()
        DitDecoder.set(ctx, turbo.id, false)
        Prefs.setLowRam(ctx, Prefs.KEY_DIT_INT8_HMX, true)
        turbo.ownDir(ctx).deleteRecursively()
    }

    private fun install(files: List<RemoteFile>) = files.forEach { sparseFile(File(turbo.ownDir(ctx), it.name), it.bytes) }

    @Test
    fun onlyTurboOpensAndOnlyThereWithTheDecoder() {
        for (c in sChips) {
            assertEquals(c.soc, turbo.files + tae, turbo.buildFor(c)!!.files)
            assertFalse(c.soc, turbo.closedOnSChip(c))
            assertNull("the base model on ${c.soc}", base.buildFor(c))
        }
        for (c in others) {
            assertEquals("${c.soc} is left as it was", turbo.files, turbo.buildFor(c)!!.files)
            assertFalse(c.soc, turbo.textOnlyOn(c) || turbo.int8Blocked(c))
        }
        assertFalse("no other model lists the decoder", (ModelCatalog.all + ModelCatalog.video).any { m -> m.id != turbo.id && m.builds.any { tae in it.files } })
        assertTrue("a pinned commit, not a branch", Regex("/resolve/[0-9a-f]{40}/").containsMatchIn(tae.url))
        assertEquals(64, tae.sha256!!.length)
    }

    /** ⭐ A phone that already has the model fetches the 31 MB alone, and so does Repair. */
    @Test
    fun aPhoneWithTheModelIsAskedForTheDecoderOnly() {
        install(turbo.files)
        DeviceProbe.measuredForTest(caps("SM8550"))
        assertTrue("an 8 Gen 2 has it all", turbo.installed(ctx))
        DeviceProbe.measuredForTest(s8g3)
        assertEquals("the launch fetches it, it is no Repair", emptyList<String>(), turbo.missing(ctx))
        assertTrue(turbo.installed(ctx))
        assertEquals(tae.bytes, turbo.fetchBytes(ctx, turbo.buildFor(s8g3)))
        install(listOf(tae))
        assertTrue(turbo.installed(ctx))
        assertEquals(File(turbo.ownDir(ctx), tae.name).absolutePath, DitGpu.int8TinyDecoder(ctx, turbo))
    }

    /** ⭐ The launch as it was measured: INT8 alone, fused blocks, the small decoder on the NPU. */
    @Test
    fun theLaunchIsTheOneThatWasMeasured() {
        for (c in sChips) {
            val env = BackendProcess.hmxEnv(turbo, c, "/x/${tae.name}")
            assertEquals(c.soc, mapOf(
                BackendProcess.W8A8_KEY to "1", BackendProcess.I8ONLY_KEY to "1", BackendProcess.CONV3D_I8_KEY to "0", "NM_DIT_TAESD" to "/x/${tae.name}",
            ), env)
            assertFalse(BackendProcess.v73CpuVae(turbo, c, small = true))
        }
        assertEquals("Full: the model's own on the CPU", BlankDiagnosis.CPU_VAE, BackendProcess.hmxEnv(turbo, s8g3)["NM_DIT_BACKEND"])
        assertNull("the base has no small decoder", DitGpu.int8Tae(base))
        assertNull("nor has an import", DitGpu.int8Tae(turbo.copy(id = "my_import", isCustom = true)))
        assertFalse("the 8 Gen 2 never decodes with it", "NM_DIT_TAESD" in BackendProcess.hmxEnv(turbo, caps("SM8550"), "/x/t"))
        // ⭐ Missing or damaged at a launch: fetched beside it, as Anima's.
        val asked = mutableListOf<String>()
        sparseFile(File(turbo.ownDir(ctx), tae.name), tae.bytes - 1)
        assertNull(DitGpu.launchTinyDecoder(ctx, turbo, s8g3, background = { it() }) { asked += it.file })
        assertEquals(listOf(tae.name), asked)
        install(listOf(tae))
        assertEquals("the next launch has it", File(turbo.ownDir(ctx), tae.name).absolutePath, DitGpu.launchTinyDecoder(ctx, turbo, s8g3))
        DitDecoder.set(ctx, turbo.id, true)
        assertNull(DitGpu.int8TinyDecoder(ctx, turbo))
    }

    /** ⭐ TG-085: the full log says which decoder a launch got and where, and whose choice it was. */
    @Test
    fun theLogSaysWhichDecoderTheLaunchGot() {
        val s8g4 = caps("SM8735")
        fun line(small: String?, full: Boolean) = RunFacts.decoder(turbo.family, BackendProcess.hmxEnv(turbo, s8g4, small), full)
        assertEquals("decoder: small, on the NPU (Auto)", line("/x/taeqi2_1.safetensors", false))
        assertEquals("decoder: full, on the CPU (Full)", line(null, true))
        assertEquals("the file is missing", "decoder: full, on the CPU (Auto)", line(null, false))
        assertEquals("decoder: full, on the NPU (Auto)", RunFacts.decoder(Family.FLUX2, emptyMap(), false))
        assertEquals("decoder: small, on the CPU (Auto)", RunFacts.decoder(Family.FLUX2, mapOf("NM_DIT_BACKEND" to DitGpu.BACKEND, "NM_DIT_TAESD" to "/x/t"), false))
        assertNull("a clip has its own", RunFacts.decoder(Family.WAN, emptyMap(), true))
        assertNull(RunFacts.decoder(Family.ANIMA_DIT, emptyMap(), true, ownRoute = true))
    }

    /** ⭐ Its 8-bit unit switched off or failed: nobody has run it, so it is refused in one sentence, on the card and at Run. */
    @Test
    fun withoutTheEightBitModeItSaysWhy() {
        fun line(c: DeviceProbe.Caps) = cardLine(ModelRow(turbo, turbo.buildFor(c), false, false, noHmx = turbo.noHmxOn(c)), c)
        assertEquals(Refusal(R.string.wan_int8_experimental, listOf("8s Gen 3")), line(s8g3))
        for (off in listOf({ DeviceProbe.hmxI8BadForTest(true) }, { DeviceProbe.hmxI8BadForTest(false); Prefs.setLowRam(ctx, Prefs.KEY_DIT_INT8_HMX, false) })) {
            off()
            assertNull(turbo.buildFor(s8g3))
            assertTrue(turbo.chipBlocked(s8g3))
            assertEquals(Refusal(R.string.int8_blocked, listOf(turbo.label)), line(s8g3))
        }
        assertNotNull("an 8 Gen 2 is not asked", turbo.buildFor(caps("SM8550")))
        DeviceProbe.measuredForTest(s8g3)
        val vm = HarnessViewModel(ctx)
        val flow = RECIPES.first { it.id == "txt2img" }.build()
        vm.openWorkflow(flow.copy(graph = flow.graph.copy(nodes = flow.graph.nodes.map { n ->
            if ("model" in n.params) n.copy(type = SdSampler.QWEN21.name, params = n.params + ("model" to turbo.id)) else n
        })))
        vm.runCanvas()
        repeat(400) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            if (vm.runError != null) return@repeat
            Thread.sleep(5)
        }
        assertEquals(ctx.getString(R.string.int8_blocked, turbo.label), vm.runError)
    }

    /** ⭐ Text to image alone there: the flows that need a picture do not offer it. */
    @Test
    fun onlyTextToImageOffersIt() {
        fun flows() = RECIPES.filter { it.usesCheckpoint && it.runsOn(turbo) && it.runsOnDevice(DeviceProbe.caps()) }.map { it.id }
        DeviceProbe.measuredForTest(s8g3)
        val here = flows()
        assertTrue("$here", "txt2img" in here)
        assertTrue("$here", listOf("inpaint", "flux_edit", "img2img").none { it in here })
        DeviceProbe.measuredForTest(caps("SM8550"))
        assertTrue("an 8 Gen 2 as before", "inpaint" in flows())
    }
}
