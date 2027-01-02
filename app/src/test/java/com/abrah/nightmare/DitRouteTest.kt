package com.abrah.nightmare

import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * ⭐⭐ [DitRoute] (TG-028, TG-037, the user 2026-12-13): on a chip whose NPU runs DiTs without HMX, every model of a
 * family measured on the GPU takes it by default, imports included; and a per-model Run on pick that this phone can do
 * wins, while one it cannot is never applied.
 */
@RunWith(RobolectricTestRunner::class)
class DitRouteTest {

    private val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val s8g4 = DeviceProbe.Caps(arch = 73, vtcmMb = 8, measured = true, soc = "SM8735", ramBytes = 11L shl 30)
    private val s25 = DeviceProbe.Caps(arch = 79, vtcmMb = 8, measured = true, soc = "SM8750", ramBytes = 11L shl 30)
    private val v69 = DeviceProbe.Caps(arch = 69, vtcmMb = 8, measured = true, soc = "SM8450", ramBytes = 11L shl 30)
    private val klein4 = ModelCatalog.byId("flux2_klein_4b")!!
    private val qwenTurbo = ModelCatalog.byId("qwen_image_2_1_turbo")!!
    private val ideogram46 = ModelCatalog.byId("ideogram_46_dev")!!
    private val ideogram4 = ModelCatalog.byId("ideogram_4_turbo")!!

    /** A FLUX.2 import, as [CustomModels] builds one: no builds, its weights first in [ModelSpec.requiredFiles]. */
    private fun import(weights: String, family: Family = Family.FLUX2) = ModelSpec(
        id = "my_import", label = "My import", family = family, backendType = ModelCatalog.KLEIN,
        builds = emptyList(), prompt = "", negative = "", isCustom = true,
        requiredFiles = listOf(weights, "llm.gguf", "vae.safetensors", "tokenizer.json"),
    )

    @After
    fun reset() {
        DitGpu.openClForTest = null
        DitRoute.setForTest(emptyMap())
        DitRoute.trialFamilies = emptySet()
        DitRoute.int8ForTest = null
        Prefs.setLowRam(ctx, Prefs.KEY_DIT_GPU, false)
        Prefs.setLowRam(ctx, Prefs.KEY_DIT_INT8_HMX, true)
        DeviceProbe.hmxI8BadForTest(false)
    }

    /** ⭐ TG-028: an imported or Mr.J Klein (a GGUF) on an 8s Gen 4 renders on the GPU, as the catalogue Klein does. */
    @Test
    fun anImportOfAMeasuredFamilyTakesTheGpuWhereHmxIsOff() {
        DitGpu.openClForTest = true
        Prefs.setLowRam(ctx, Prefs.KEY_DIT_GPU, true)
        val gguf = import(CustomModels.DIT_GGUF)
        assertTrue(DitGpu.runs(gguf, s8g4))
        assertFalse("an fp8 safetensors: the Adreno has no FP8", DitGpu.runs(import(ModelSpec.DIT_WEIGHTS), s8g4))
        assertFalse("the S25's HMX works: the NPU as before", DitGpu.runs(gguf, s25))
        assertFalse("a family not measured on the GPU stays on the NPU", DitGpu.runs(import(CustomModels.DIT_GGUF, Family.MOSS), s8g4))
        // ⚠ A family tried by the diagnostic file is treated as measured, for measuring it.
        DitRoute.trialFamilies = setOf(Family.MOSS)
        assertTrue(DitGpu.runs(import(CustomModels.DIT_GGUF, Family.MOSS), s8g4))
    }

    /**
     * ⭐ GitHub #212 (the user, 2026-12-22): Klein on an 8s chip runs on the NPU's INT8 unit by default. A GPU chosen by hand
     * stays, and so does the GPU default where INT8 does not work, or for a model that is not Klein 4B.
     */
    @Test
    fun kleinOnAn8sChipTakesTheNpuUnlessTheGpuWasChosen() {
        DitGpu.openClForTest = true
        Prefs.ditGpuForTest(on = true, byHand = false)
        val s8g3 = s8g4.copy(soc = "SM8635", vtcmMb = 4)
        val gguf = import(CustomModels.DIT_GGUF)
        val k9 = ModelCatalog.byId("flux2_klein_9b")!!
        for (c in listOf(s8g4, s8g3)) for (m in listOf(klein4, gguf)) {
            assertFalse("${m.id} on ${c.soc}", DitGpu.runs(m, c))
            assertEquals("NPU INT8", com.abrah.nightmare.ui.autoRouteOf(m, c))
        }
        assertTrue("Klein 9B is not measured on INT8: the GPU (#105)", DitGpu.runs(k9, s8g4))
        assertTrue("an imported 9B too", DitGpu.runs(gguf.copy(ownDitParts = true), s8g4))
        assertTrue("NitroFusion 2 keeps the GPU", DitGpu.runs(ModelCatalog.byId("nitrofusion2")!!, s8g4))
        assertTrue("the GPU engine stays installed", DitGpu.wanted(s8g4))
        assertTrue("the S25 with the switch on, as before", DitGpu.runs(klein4, s25))
        DitRoute.setForTest(mapOf(klein4.id to RunOn.GPU))
        assertTrue("picked under Run on", DitGpu.runs(klein4, s8g4))
        DitRoute.setForTest(emptyMap())
        DeviceProbe.hmxI8BadForTest(true)
        assertTrue("its INT8 self-test failed: the GPU, not the NPU without HMX", DitGpu.runs(klein4, s8g4))
        DeviceProbe.hmxI8BadForTest(false)
        Prefs.ditGpuForTest(on = true, byHand = true)
        assertTrue("the switch set by hand", DitGpu.runs(klein4, s8g4))
    }

    /**
     * ⭐ The switch off and on again on a chip that has it on by itself is where it was: Klein 4B went to the GPU for good. ⚠ On a
     * chip where it is off from the start, on is a pick by hand, after a restart too.
     */
    @Test
    fun theSwitchOffAndOnAgainOnAn8sChipIsTheDefaultAgain() {
        val chip = android.os.Build.SOC_MODEL
        fun chip(name: String?) = org.robolectric.util.ReflectionHelpers.setStaticField(android.os.Build::class.java, "SOC_MODEL", name)
        DitGpu.openClForTest = true
        try {
            chip("SM8735")
            Prefs.setLowRam(ctx, Prefs.KEY_DIT_GPU, false)
            assertFalse("off", DitGpu.switchOn(s8g4))
            assertTrue(Prefs.ditGpuSetByHand)
            Prefs.setLowRam(ctx, Prefs.KEY_DIT_GPU, true)
            for (restarted in listOf(false, true)) {
                if (restarted) Prefs.load(ctx)
                assertTrue("on", DitGpu.switchOn(s8g4))
                assertFalse("the default, restarted: $restarted", Prefs.ditGpuSetByHand)
                assertFalse("Klein 4B on the NPU", DitGpu.runs(klein4, s8g4))
                assertTrue("Klein 9B on the GPU", DitGpu.runs(ModelCatalog.byId("flux2_klein_9b")!!, s8g4))
            }
            chip("SM8750")
            Prefs.setLowRam(ctx, Prefs.KEY_DIT_GPU, false)
            Prefs.setLowRam(ctx, Prefs.KEY_DIT_GPU, true)
            Prefs.load(ctx)
            assertTrue("a pick by hand where it is off from the start", Prefs.ditGpuSetByHand && DitGpu.runs(klein4, s25))
        } finally {
            chip(chip)
        }
    }

    /**
     * ⭐ 2026-12-24: the 7 Gen 4 keeps the default a failed fp16 self-test gave it ([DitGpu.noHmxDefault]), without the failed launch:
     * Klein 9B and NitroFusion 2 on the GPU, Klein 4B on the NPU's INT8 unit. ⚠ It is not GPU-first by name ([Prefs.GPU_FIRST_SOCS]):
     * nobody has timed its GPU. The switch turned off by hand still decides. ⚠ The 7+ Gen 3 takes it only once its self-test failed.
     */
    @Test
    fun aSnapdragon7Gen4TakesTheFailedSelfTestsDefaultAtOnce() {
        DitGpu.openClForTest = true
        val k9 = ModelCatalog.byId("flux2_klein_9b")!!
        val nitro = ModelCatalog.byId("nitrofusion2")!!
        val gen3 = s8g4.copy(soc = "SM7675", vtcmMb = 2)
        Prefs.ditGpuForTest(on = false, byHand = false)
        for (m in listOf(k9, nitro, klein4)) assertFalse("${m.id} on a 7+ Gen 3, no verdict", DitGpu.runs(m, gen3))
        try {
            for ((soc, learned) in listOf("SM7750" to false, "SM7750" to true, "SM7675" to true)) {
                DeviceProbe.hmxBadForTest(learned)
                assertFalse(soc, Prefs.ditGpuDefault(soc))
                val c = s8g4.copy(soc = soc, vtcmMb = 4)
                Prefs.ditGpuForTest(on = false, byHand = false)
                for (m in listOf(k9, nitro)) assertTrue("${m.id} on $soc", DitGpu.runs(m, c))
                assertFalse("Klein 4B on $soc", DitGpu.runs(klein4, c))
                assertEquals(soc, "NPU INT8", com.abrah.nightmare.ui.autoRouteOf(klein4, c))
                Prefs.ditGpuForTest(on = false, byHand = true)
                assertFalse("the switch turned off by hand on $soc", DitGpu.runs(k9, c))
            }
        } finally {
            DeviceProbe.hmxBadForTest(false)
        }
        Prefs.ditGpuForTest(on = false, byHand = false)
        assertFalse("the control: an 8 Gen 2 stays on the NPU", DitGpu.runs(k9, s8g4.copy(soc = "SM8550")))
    }

    /** ⭐ INT8 is offered per approved family, on a chip with fp16 HMX at v75-v81, and it sets the engine's switch. */
    @Test
    fun int8IsAPickForAnApprovedFamily() {
        val moss = ModelCatalog.byId("moss_image_4step")!!
        DitRoute.setForTest(mapOf(moss.id to RunOn.NPU_INT8))
        DitRoute.int8ForTest = emptySet()
        assertFalse("no row before the family is approved", RunOn.NPU_INT8 in DitRoute.rows(moss))
        assertFalse("and a stored pick is not applied", DitRoute.int8(moss, s25))
        DitRoute.int8ForTest = null
        for (f in listOf(Family.MOSS, Family.KREA2, Family.ANIMA_DIT, Family.FLUX2, Family.ZIMAGE)) {
            val all = ModelCatalog.all.filter { it.family == f }
            assertTrue("$f has a model", all.isNotEmpty())
            assertTrue("approved 2026-12-19: $f", all.all { RunOn.NPU_INT8 in DitRoute.rows(it) })
        }
        assertTrue("nobody else", ModelCatalog.all.filter { it.family !in DitRoute.INT8_FAMILIES && it.id != qwenTurbo.id && it.id !in DitRoute.INT8_PICKS }.none { RunOn.NPU_INT8 in DitRoute.rows(it) })
        assertEquals(mapOf(BackendProcess.W8A8_KEY to "1"), BackendProcess.hmxEnv(moss, s25))
        assertTrue("INT8" in BackendProcess.routeLine(moss, false, s25))
        assertFalse("the NPU, not the GPU", DitGpu.runs(moss, s25))
        val gen2 = s25.copy(arch = 73, soc = "SM8550")
        assertEquals(DitRoute.No.INT8_CHIP, DitRoute.whyNot(moss, RunOn.NPU_INT8, gen2))
        assertEquals("its NPU runs INT8 whatever is picked", DitRoute.No.INT8_ALWAYS, DitRoute.whyNot(moss, RunOn.NPU_INT8, s8g4))
        assertFalse(DitRoute.int8(moss, gen2))
    }

    /**
     * ⭐⭐ The user, 2026-12-19: Auto means INT8 wherever INT8 could be picked, 16-bit everywhere else; the NPU pick is the
     * way back to 16-bit. ⚠ Append-only: one row per model and chip.
     */
    @Test
    fun autoIsInt8WhereverInt8CouldBePicked() {
        DitGpu.openClForTest = true
        val fp8 = import(ModelSpec.DIT_WEIGHTS)
        val g3 = s25.copy(arch = 75, soc = "SM8650")
        val g5 = s25.copy(arch = 81, soc = "SM8850")
        val g6 = s25.copy(arch = 85, soc = "SM8975")
        data class Case(val what: String, val spec: ModelSpec, val caps: DeviceProbe.Caps, val int8: Boolean)
        val cases = listOf("moss_image_4step", "flux2_klein_4b", "flux2_klein_9b", "z_image_turbo", "anima_turbo_1_1", "qwen_image_2_1_turbo")
            .map { Case("$it on an 8 Elite", ModelCatalog.byId(it)!!, s25, true) } +
            ModelCatalog.all.filter { it.family == Family.KREA2 }.map { Case("${it.id} on an 8 Elite", it, s25, true) } +
            listOf(
                Case("MOSS on an 8 Gen 3", ModelCatalog.byId("moss_image_4step")!!, g3, true),
                Case("MOSS on an 8 Elite Gen 5", ModelCatalog.byId("moss_image_4step")!!, g5, true),
                Case("MOSS on a v85, whose skel has no INT8", ModelCatalog.byId("moss_image_4step")!!, g6, false),
                Case("MOSS on an 8 Gen 2", ModelCatalog.byId("moss_image_4step")!!, s25.copy(arch = 73, soc = "SM8550"), false),
                Case("Klein on an 8s Gen 4 (its own INT8 route or the GPU)", klein4, s8g4, false),
                Case("Anima on an 8 Gen 1 (HexAnima)", ModelCatalog.byId("anima_turbo_1_1")!!, v69, false),
                Case("MOSS on a MediaTek", ModelCatalog.byId("moss_image_4step")!!, s25.copy(qualcomm = false), false),
                Case("an fp8 import", fp8, s25, true),
                Case("a Q4_0 import", import(CustomModels.DIT_GGUF), s25, true),
                Case("a 16-bit or K-quant import", fp8.copy(int8Helps = false), s25, false),
                Case("Wan 2.2 Turbo on an 8 Elite", ModelCatalog.WAN22, s25, true),
                Case("Wan 2.2 Turbo on an 8 Gen 3, not measured", ModelCatalog.WAN22, g3, false),
                Case("Wan 2.2 Turbo on an 8 Elite Gen 5, not measured", ModelCatalog.WAN22, g5, false),
                Case("Fun Control, never timed", ModelCatalog.WAN22_FUN, s25, false),
                Case("Wan 2.2 14B", ModelCatalog.WAN22_A14B, s25, false),
                Case("Qwen Turbo on an 8 Gen 3", qwenTurbo, g3, true),
                Case("Qwen Turbo on an 8 Elite Gen 5, not measured: a pick only", qwenTurbo, g5, false),
                Case("Qwen Turbo on an 8 Gen 2", qwenTurbo, s25.copy(arch = 73, soc = "SM8550"), true),
                Case("Qwen Turbo on a 7+ Gen 3", qwenTurbo, s25.copy(arch = 73, soc = "SM7675"), true),
                Case("Qwen Turbo on an 8s Gen 4", qwenTurbo, s8g4, false),
                Case("Ideogram 4.6 on an 8 Elite", ideogram46, s25, true),
                Case("Ideogram 4.6 on an 8 Gen 3", ideogram46, g3, true),
                Case("Ideogram 4 on an 8 Elite", ideogram4, s25, true),
                Case("Ideogram 4 on an 8 Elite Gen 5, not measured: a pick only", ideogram4, g5, false),
                Case("Ideogram 4.6 on an 8 Gen 2", ideogram46, s25.copy(arch = 73, soc = "SM8550"), true),
                Case("Ideogram 4.6 on an 8 Elite Gen 5, not measured: a pick only", ideogram46, g5, false),
                Case("Ideogram 4.6 on an 8s Gen 4 (the INT8 unit alone, a launch of its own)", ideogram46, s8g4, false),
                Case("the Qwen base model, not measured", ModelCatalog.byId("qwen_image_2_1")!!, s25, false),
                Case("a Qwen import, not measured", import(CustomModels.DIT_GGUF, Family.QWEN21), s25, false),
            )
        for (c in cases) {
            assertEquals(c.what, c.int8, DitRoute.autoInt8(c.spec, c.caps))
            assertEquals(c.what, c.int8, DitRoute.int8(c.spec, c.caps))
            // ⭐ The card, the popup and the live log ([RunFacts.modeName]) name one mode.
            val gpu = DitRoute.gpu(c.spec, c.caps)
            if (c.spec.isDit && !HexAnima.wants(c.spec, c.caps)) assertEquals(
                c.what, RunFacts.modeName(BackendProcess.routeWhere(c.spec, gpu, c.caps)).removeSuffix(" without HMX"),
                com.abrah.nightmare.ui.routeOf(c.spec, c.caps),
            )
            if (c.int8) assertEquals(c.what, "NPU INT8", com.abrah.nightmare.ui.routeOf(c.spec, c.caps))
            // ⚠ Wan's files hold Q4_1 parts too, with a switch of their own.
            val env = mapOf(BackendProcess.W8A8_KEY to "1") + if (c.spec == ModelCatalog.WAN22 || c.spec == ideogram46 || c.spec == ideogram4) mapOf(BackendProcess.W8A8_Q4_1_KEY to "1") else if (c.spec.family == Family.KREA2 && c.caps.arch == 79) mapOf(BackendProcess.W8A8_MIN_COLS_KEY to "64") else emptyMap()
            assertEquals(c.what, c.int8, BackendProcess.hmxEnv(c.spec, c.caps) == env)
            if (c.int8) {
                assertEquals(c.what, "route: NPU, INT8 HMX (Auto)", BackendProcess.routeLine(c.spec, false, c.caps))
                // ⭐ The NPU pick is 16-bit again, and the CPU pick is no INT8 either.
                for (on in listOf(RunOn.NPU, RunOn.CPU)) assertFalse("${c.what}, ${on.name}", DitRoute.int8(c.spec, c.caps, on))
                assertEquals(c.what, "NPU", com.abrah.nightmare.ui.routeOf(c.spec, c.caps, RunOn.NPU))
            }
        }
    }

    /** ⭐ Ideogram 4.6 on the 8s chips: the INT8 unit alone with its Q4_1 weights, the decode on it too, no fused blocks and none of Qwen's rules; said to be experimental there and on the 8 Gen 2. */
    @Test
    fun ideogram46BelowV75() {
        val env = BackendProcess.hmxEnv(ideogram46, s8g4)
        for (k in listOf(BackendProcess.W8A8_KEY, BackendProcess.W8A8_Q4_1_KEY, BackendProcess.I8ONLY_KEY)) assertEquals(k, "1", env[k])
        assertEquals("the decode stays on the NPU", null, env["NM_DIT_BACKEND"])
        assertTrue(BackendProcess.int8Decode(ideogram46, s8g4))
        assertEquals(emptyMap<String, String>(), BackendProcess.fusedEnv(ideogram46, int8 = true))
        assertFalse("it reads pictures there", ideogram46.textOnlyOn(s8g4))
        assertTrue(ideogram46.ideogram46OnSChip(s8g4))
        val g2 = s25.copy(arch = 73, soc = "SM8550")
        assertTrue(ideogram46.v73ExperimentalOn(g2)); assertFalse(ideogram46.ideogram46OnSChip(g2))
        for (c in listOf(s25, s25.copy(arch = 75, soc = "SM8650"))) assertFalse(c.soc, ideogram46.v73ExperimentalOn(c) || ideogram46.ideogram46OnSChip(c))
        assertEquals("CONCAT|SWIGLU", BackendProcess.lowArchOpFilter(73, int8Only = true, family = Family.IDEOGRAM46))
        // ⭐ Open on the three chips it was run for, with 12 GB; closed on the rest of their generation.
        fun card(c: DeviceProbe.Caps) = com.abrah.nightmare.ui.cardLine(com.abrah.nightmare.ui.ModelRow(ideogram46, ideogram46.buildFor(c), false, false), c)?.res
        for (soc in listOf("SM8735", "SM8635")) {
            val c = s8g4.copy(soc = soc, vtcmMb = if (soc == "SM8635") 4 else 8)
            assertTrue(soc, ideogram46.buildFor(c) != null)
            assertEquals(soc, null, card(c))
        }
        assertTrue(ideogram46.buildFor(g2) != null)
        assertEquals(null, card(g2))
        assertEquals("8 GB", null, ideogram46.buildFor(g2.copy(ramBytes = 7L shl 30)))
        for (soc in listOf("SM7675", "SM7750", "SM9999")) {
            val c = s25.copy(arch = 73, soc = soc)
            assertEquals(soc, null, ideogram46.buildFor(c))
            assertEquals(soc, "8 Gen 3+", com.abrah.nightmare.ui.modelChipLabel(ideogram46, c))
        }
    }

    /** ⭐ Qwen Turbo: an 8 Elite Gen 5 gets 16-bit from Auto and INT8 by hand. */
    @Test
    fun qwenTurboInt8IsAPickWhereItIsNotMeasured() {
        for ((arch, soc) in listOf(81 to "SM8850")) {
            val c = s25.copy(arch = arch, soc = soc)
            DitRoute.setForTest(emptyMap())
            assertFalse("$soc: Auto is 16-bit", DitRoute.int8(qwenTurbo, c))
            assertEquals("$soc: the launch, on the old graph", mapOf(BackendProcess.QWEN21_FUSED_KEY to "0"), BackendProcess.hmxEnv(qwenTurbo, c))
            assertTrue("$soc: the row is there", RunOn.NPU_INT8 in DitRoute.rows(qwenTurbo))
            assertEquals("$soc: it can be picked", null, DitRoute.whyNot(qwenTurbo, RunOn.NPU_INT8, c))
            DitRoute.setForTest(mapOf(qwenTurbo.id to RunOn.NPU_INT8))
            assertTrue("$soc: the pick is applied", DitRoute.int8(qwenTurbo, c))
            assertEquals("$soc: the launch", "1", BackendProcess.hmxEnv(qwenTurbo, c)[BackendProcess.W8A8_KEY])
        }
    }

    /** ⭐ MiniMax H3 Image: INT8 is Auto's on the 8 Elite, where its pictures were looked at, and a pick on v75 and v81. An import of it has no such row. */
    @Test
    fun h3ImageInt8IsAutosOnlyWhereMeasured() {
        val m = ModelCatalog.byId("minimax_h3_image")!!
        for ((arch, soc) in listOf(75 to "SM8650", 79 to "SM8750", 81 to "SM8850")) {
            val c = s25.copy(arch = arch, soc = soc)
            DitRoute.setForTest(emptyMap())
            assertTrue("$soc: the row", RunOn.NPU_INT8 in DitRoute.rows(m))
            assertEquals("$soc: it can be picked", null, DitRoute.whyNot(m, RunOn.NPU_INT8, c))
            assertEquals("$soc: Auto", arch == 79, DitRoute.int8(m, c))
            assertEquals("$soc: its launch", if (arch == 79) mapOf(BackendProcess.W8A8_KEY to "1") else emptyMap<String, String>(), BackendProcess.hmxEnv(m, c))
            DitRoute.setForTest(mapOf(m.id to RunOn.NPU_INT8))
            assertEquals("$soc: the pick, with no other family's switch", mapOf(BackendProcess.W8A8_KEY to "1"), BackendProcess.hmxEnv(m, c))
            DitRoute.setForTest(mapOf(m.id to RunOn.NPU))
            assertEquals("$soc: 16-bit by hand", false, DitRoute.int8(m, c))
        }
        DitRoute.setForTest(emptyMap())
        assertTrue("an import", RunOn.NPU_INT8 !in DitRoute.rows(m.copy(id = "custom_h3")))
    }

    /** ⭐ FLUX.3 Klein and Fibo 2.0: the row is there, Auto is INT8 only on the 8 Elite, for the two with measured pairs, and INT8 fuses their blocks. */
    @Test
    fun flux3AndFiboInt8IsAPickAndAutosWhereMeasured() {
        val keys = mapOf("flux3_klein" to BackendProcess.FLUX3_FUSED_KEY, "fibo2_edit_turbo" to BackendProcess.FIBO2_FUSED_KEY, "fibo2_dev" to BackendProcess.FIBO2_FUSED_KEY)
        assertEquals(DitRoute.INT8_PICKS - "minimax_h3_image" - MossModes.IDEOGRAM46_IDS - "ideogram_4_turbo" - "krea2_edit" - "krea2_identity_edit", keys.keys)
        for ((id, key) in keys) for ((arch, soc) in listOf(75 to "SM8650", 79 to "SM8750", 81 to "SM8850")) {
            val m = ModelCatalog.byId(id)!!
            val c = s25.copy(arch = arch, soc = soc)
            DitRoute.setForTest(emptyMap())
            assertTrue("$id: the row", RunOn.NPU_INT8 in DitRoute.rows(m))
            assertEquals("$id $soc: it can be picked", null, DitRoute.whyNot(m, RunOn.NPU_INT8, c))
            val auto = id != "fibo2_dev" && arch == 79
            assertEquals("$id $soc: Auto", auto, DitRoute.int8(m, c))
            if (auto) assertEquals("$id $soc: Auto's launch", mapOf(BackendProcess.W8A8_KEY to "1", key to "1"), BackendProcess.hmxEnv(m, c))
            for (on in if (auto) listOf(RunOn.NPU) else listOf(RunOn.AUTO, RunOn.NPU)) {
                DitRoute.setForTest(mapOf(id to on))
                assertFalse("$id $soc ${on.name}: 16-bit", DitRoute.int8(m, c))
                assertEquals("$id $soc ${on.name}: the launch it had", emptyMap<String, String>(), BackendProcess.hmxEnv(m, c))
            }
            DitRoute.setForTest(mapOf(id to RunOn.NPU_INT8))
            assertEquals("$id $soc: the pick", mapOf(BackendProcess.W8A8_KEY to "1", key to "1"), BackendProcess.hmxEnv(m, c))
        }
        val flux3 = ModelCatalog.byId("flux3_klein")!!
        assertEquals("v73: no", DitRoute.No.INT8_CHIP, DitRoute.whyNot(flux3, RunOn.NPU_INT8, s25.copy(arch = 73, soc = "SM8550")))
        DitRoute.setForTest(mapOf(klein4.id to RunOn.NPU_INT8))
        assertEquals("another INT8 model hears of neither", mapOf(BackendProcess.W8A8_KEY to "1"), BackendProcess.hmxEnv(klein4, s25))
    }

    /** ⭐ Engine next22: Krea 2 alone gets the quicker products, in INT8 on the 8 Elite alone. */
    @Test
    fun kreasQuickerProductsAreItsOwn() {
        val key = BackendProcess.W8A8_MIN_COLS_KEY
        val krea = ModelCatalog.byId(ModelCatalog.KREA2_TURBO)!!
        for (m in ModelCatalog.builtIn.filter { it.isDit && DitRoute.whyNot(it, RunOn.NPU_INT8, s25) == null }) {
            DitRoute.setForTest(mapOf(m.id to RunOn.NPU_INT8))
            assertEquals(m.id, if (m.family == Family.KREA2) "64" else null, BackendProcess.hmxEnv(m, s25)[key])
        }
        DitRoute.setForTest(mapOf(krea.id to RunOn.NPU_INT8))
        assertEquals("the control", "64", BackendProcess.hmxEnv(krea, s25)[key])
        for ((arch, soc) in listOf(75 to "SM8650", 81 to "SM8850"))
            assertEquals("$soc: not measured", null, BackendProcess.hmxEnv(krea, s25.copy(arch = arch, soc = soc))[key])
        DitRoute.setForTest(mapOf(krea.id to RunOn.NPU))
        assertEquals("in 16 bit", null, BackendProcess.hmxEnv(krea, s25)[key])
    }

    /** ⭐ The Krea edits: the row is there on every chip with INT8, Auto stays in 16-bit until a phone has made their pair, and the pick turns on no other family's switch. */
    @Test
    fun kreaEditInt8IsAPickAlone() {
        for (id in listOf("krea2_edit", "krea2_identity_edit")) for ((arch, soc) in listOf(75 to "SM8650", 79 to "SM8750", 81 to "SM8850")) {
            val m = ModelCatalog.byId(id)!!
            val c = s25.copy(arch = arch, soc = soc)
            DitRoute.setForTest(emptyMap())
            assertEquals("$id $soc: it can be picked", null, DitRoute.whyNot(m, RunOn.NPU_INT8, c))
            assertFalse("$id $soc: Auto", DitRoute.int8(m, c))
            DitRoute.setForTest(mapOf(id to RunOn.NPU_INT8))
            assertEquals("$id $soc: the pick", mapOf(BackendProcess.W8A8_KEY to "1"), BackendProcess.hmxEnv(m, c))
        }
        assertEquals(emptyMap<String, String>(), BackendProcess.fusedEnv(ModelCatalog.byId("krea2_edit")!!, int8 = true))
    }

    /** ⭐ A phone whose INT8 products failed the engine's own test gets 16-bit under Auto, and a stored INT8 pick is not applied. */
    @Test
    fun aFailedInt8TestTurnsInt8Off() {
        DitGpu.openClForTest = true
        val int8 = ModelCatalog.all.filter { DitRoute.autoInt8(it, s25) }
        assertEquals("every approved family, Qwen Turbo, FLUX.3, Fibo, H3 Image and both Ideograms", DitRoute.INT8_FAMILIES + Family.QWEN21 + Family.FLUX3 + Family.FIBO2 + Family.H3IMAGE + Family.IDEOGRAM46 + Family.IDEOGRAM, int8.map { it.family }.toSet())
        DitRoute.setForTest(int8.drop(1).associate { it.id to RunOn.NPU_INT8 })  // the first stays on Auto
        assertTrue("before: INT8, by Auto and by hand", int8.all { DitRoute.int8(it, s25) })
        // A phone that passed the test (or has not run it): no reason on any row, so the popup says nothing of a test.
        for (m in ModelCatalog.all) for (on in RunOn.entries) assertFalse("${m.id} ${on.name}: no word of the test", DitRoute.whyNot(m, on, s25) == DitRoute.No.INT8_FAILED)
        for (m in int8) assertEquals("${m.id}: the row can be picked", null, DitRoute.whyNot(m, RunOn.NPU_INT8, s25))
        DeviceProbe.hmxI8BadForTest(true)
        for (m in int8) {
            assertEquals(m.id, DitRoute.No.INT8_FAILED, DitRoute.whyNot(m, RunOn.NPU_INT8, s25))
            assertFalse("${m.id}: Auto", DitRoute.autoInt8(m, s25))
            assertFalse("${m.id}: in force", DitRoute.int8(m, s25))
            assertFalse("${m.id}: the launch", BackendProcess.W8A8_KEY in BackendProcess.hmxEnv(m, s25))
        }
    }

    /**
     * ⭐ Qwen's fused blocks (engine `dit/240`) run with INT8 alone. Everywhere else the launch turns them off, so the 16-bit pick
     * draws the picture 1.6.483 drew at that seed. ⭐ The 8s chips run Turbo in INT8 alone: fused, as it was measured there (GitHub #226).
     */
    @Test
    fun qwenKeepsItsOldGraphOutsideInt8() {
        DitGpu.openClForTest = true
        val off = BackendProcess.QWEN21_FUSED_KEY to "0"
        assertEquals("Auto: INT8, fused", mapOf(BackendProcess.W8A8_KEY to "1"), BackendProcess.hmxEnv(qwenTurbo, s25))
        for (on in listOf(RunOn.NPU, RunOn.CPU)) {
            DitRoute.setForTest(mapOf(qwenTurbo.id to on))
            assertEquals("picked ${on.name}: 16-bit, the old graph", mapOf(off), BackendProcess.hmxEnv(qwenTurbo, s25))
        }
        DitRoute.setForTest(emptyMap())
        val gen2 = s25.copy(arch = 73, soc = "SM8550")
        assertEquals("an 8 Gen 2: INT8, fused", mapOf(BackendProcess.W8A8_KEY to "1"), BackendProcess.hmxEnv(qwenTurbo, gen2))
        DitRoute.setForTest(mapOf(qwenTurbo.id to RunOn.NPU))
        assertEquals("...and 16-bit by hand", mapOf(off), BackendProcess.hmxEnv(qwenTurbo, gen2))
        DitRoute.setForTest(emptyMap())
        val s8 = BackendProcess.hmxEnv(qwenTurbo, s8g4)
        assertEquals("an 8s Gen 4: its own INT8 route", "1", s8[BackendProcess.W8A8_KEY])
        assertFalse("...fused", BackendProcess.QWEN21_FUSED_KEY in s8)
        val import = import(CustomModels.DIT_GGUF, Family.QWEN21)
        assertEquals("...an import on the old graph, as before", "0", BackendProcess.hmxEnv(import, s8g4)[BackendProcess.QWEN21_FUSED_KEY])
        assertEquals("Diagnose's NPU legs", mapOf(off), BackendProcess.qwenFusedEnv(qwenTurbo, int8 = false))
        assertEquals("Diagnose's 16-bit leg is the 16-bit pick", "0", BlankDiagnosis.BITS16.env[BackendProcess.QWEN21_FUSED_KEY])
        val base = ModelCatalog.byId("qwen_image_2_1")!!
        assertEquals("the base model under Auto: 16-bit, the old graph", mapOf(off), BackendProcess.hmxEnv(base, s25))
        DitRoute.setForTest(mapOf(klein4.id to RunOn.NPU))
        assertFalse("no other model hears of it, 16-bit included", BackendProcess.QWEN21_FUSED_KEY in BackendProcess.hmxEnv(klein4, s25))
    }

    /** ⭐ An import whose weights the INT8 products do not take (16-bit, a K-quant): the row is there, dimmed, and a pick is Auto. */
    @Test
    fun int8IsDimmedForAFileItCannotSpeedUp() {
        val fp8 = import(ModelSpec.DIT_WEIGHTS)
        assertNull(DitRoute.whyNot(fp8, RunOn.NPU_INT8, s25))
        val bf16 = fp8.copy(int8Helps = false)
        assertTrue(RunOn.NPU_INT8 in DitRoute.rows(bf16))
        assertEquals(DitRoute.No.INT8_WEIGHTS, DitRoute.whyNot(bf16, RunOn.NPU_INT8, s25))
        assertEquals(RunOn.AUTO, DitRoute.effective(bf16, s25, RunOn.NPU_INT8))
        assertFalse("…and Auto is 16-bit for it", DitRoute.int8(bf16, s25, RunOn.NPU_INT8))
        assertNull("the plain NPU is still offered", DitRoute.whyNot(bf16, RunOn.NPU, s25))
    }

    /** ⭐ A Run on pick this phone can do wins over Auto; one it cannot (with the reason) is never applied. */
    @Test
    fun aPickWinsWhenThePhoneCanDoIt() {
        DitGpu.openClForTest = true
        val gguf = import(CustomModels.DIT_GGUF)
        assertFalse("Auto on the S25, switch off: the NPU", DitGpu.runs(gguf, s25))
        DitRoute.setForTest(mapOf(gguf.id to RunOn.GPU))
        assertTrue("picked GPU", DitGpu.runs(gguf, s25))
        assertTrue("one model on the GPU fetches the GPU engine", DitGpu.wanted(s25))
        assertFalse("…but does not move another model's Auto there", DitGpu.runs(klein4, s25))
        DitRoute.setForTest(mapOf(gguf.id to RunOn.CPU))
        assertTrue(DitRoute.cpu(gguf, s25))
        assertFalse(DitGpu.runs(gguf, s25))
        assertEquals("CPU", com.abrah.nightmare.ui.routeOf(gguf, s25))
        // ⚠ An NPU pick on an 8s Gen 4 with the GPU on: the NPU, as the person asked.
        Prefs.setLowRam(ctx, Prefs.KEY_DIT_GPU, true)
        DitRoute.setForTest(mapOf(gguf.id to RunOn.NPU))
        assertFalse(DitGpu.runs(gguf, s8g4))
        assertEquals("NPU INT8", com.abrah.nightmare.ui.routeOf(gguf, s8g4))
        assertEquals("Auto would take the GPU", "GPU", com.abrah.nightmare.ui.autoRouteOf(gguf, s8g4))
    }

    /** ⭐ What cannot be done is said, and falls back to Auto. */
    @Test
    fun anImpossiblePickSaysWhyAndIsIgnored() {
        DitGpu.openClForTest = false
        val gguf = import(CustomModels.DIT_GGUF)
        assertEquals(DitRoute.No.NO_OPENCL, DitRoute.whyNot(gguf, RunOn.GPU, s25))
        DitRoute.setForTest(mapOf(gguf.id to RunOn.GPU))
        assertEquals(RunOn.AUTO, DitRoute.effective(gguf, s25))
        DitGpu.openClForTest = true
        assertEquals(DitRoute.No.NOT_GGUF, DitRoute.whyNot(import(ModelSpec.DIT_WEIGHTS), RunOn.GPU, s25))
        assertEquals(DitRoute.No.UNTESTED, DitRoute.whyNot(import(CustomModels.DIT_GGUF, Family.MOSS), RunOn.GPU, s25))
        assertEquals(DitRoute.No.NPU_HANGS, DitRoute.whyNot(gguf, RunOn.NPU, v69))
        assertEquals(DitRoute.No.NO_NPU, DitRoute.whyNot(gguf, RunOn.NPU, s25.copy(qualcomm = false)))
        assertNull("the CPU runs anything", DitRoute.whyNot(gguf, RunOn.CPU, v69))
        assertNull(DitRoute.whyNot(gguf, RunOn.GPU, s25))
        assertFalse("nothing to pick on an unknown chip", DitRoute.offered(ModelCatalog.WAN22, s25.copy(arch = 68, soc = "", measured = false)))
    }

    /**
     * ⭐ On the 8 Elite, Wan 2.2 Turbo's Auto is INT8 and a stored 16-bit pick stays 16-bit; Fun Control's Auto launches as it always
     * did, with INT8 as a pick. ⚠ On every other chip, and for the
     * other video models, there is no menu, and a pick stored there is not applied.
     */
    @Test
    fun wanTurboOnAn8EliteIsInt8UnderAutoAndFunControlOnlyByAPick() {
        val int8 = mapOf(BackendProcess.W8A8_KEY to "1", BackendProcess.W8A8_Q4_1_KEY to "1")
        val two = listOf(ModelCatalog.WAN22, ModelCatalog.WAN22_FUN)
        for (wan in two) {
            assertTrue(wan.id, DitRoute.offered(wan, s25))
            val turbo = wan == ModelCatalog.WAN22
            assertEquals(wan.id, if (turbo) listOf(RunOn.AUTO, RunOn.NPU, RunOn.NPU_INT8) else listOf(RunOn.AUTO, RunOn.NPU_INT8), DitRoute.rows(wan))
            DitRoute.setForTest(emptyMap())
            assertEquals(wan.id, turbo, DitRoute.autoInt8(wan, s25))
            assertEquals(wan.id, if (turbo) int8 else emptyMap(), BackendProcess.hmxEnv(wan, s25))
            // ⭐ The label of Auto and the run log name what ran.
            assertEquals(if (turbo) "NPU INT8" else "NPU", com.abrah.nightmare.ui.routeOf(wan, s25))
            assertEquals(if (turbo) "route: NPU, INT8 HMX (Auto)" else "route: NPU (Auto)", BackendProcess.routeLine(wan, gpuRoute = false, s25))
            DitRoute.setForTest(mapOf(wan.id to RunOn.NPU))
            assertTrue("${wan.id}: 16-bit by hand", BackendProcess.hmxEnv(wan, s25).isEmpty())
            assertEquals("NPU", com.abrah.nightmare.ui.routeOf(wan, s25))
            DitRoute.setForTest(mapOf(wan.id to RunOn.NPU_INT8))
            assertEquals(wan.id, int8, BackendProcess.hmxEnv(wan, s25))
            assertEquals("NPU INT8", com.abrah.nightmare.ui.routeOf(wan, s25))
            for ((arch, soc) in listOf(75 to "SM8650", 73 to "SM8550", 81 to "SM8850")) {
                val c = s25.copy(arch = arch, soc = soc)
                assertFalse("${wan.id} on $soc", DitRoute.offered(wan, c))
                for (pick in RunOn.entries) assertFalse("${wan.id} on $soc, $pick", DitRoute.int8(wan, c, pick))
            }
            try {
                DeviceProbe.hmxI8BadForTest(true)
                assertTrue("a failed self-test takes the pick away", BackendProcess.hmxEnv(wan, s25).isEmpty())
                DitRoute.setForTest(emptyMap())
                assertTrue("...and Auto goes back to 16-bit", BackendProcess.hmxEnv(wan, s25).isEmpty())
            } finally {
                DeviceProbe.hmxI8BadForTest(false)
            }
        }
        for (other in ModelCatalog.video - two.toSet()) assertFalse(other.id, DitRoute.offered(other, s25))
    }

    /** ⭐ The pick survives a restart (its own preferences file, read at load). */
    @Test
    fun aPickIsKept() {
        DitRoute.set(ctx, "my_import", RunOn.CPU)
        DitRoute.setForTest(emptyMap())
        DitRoute.load(ctx)
        assertEquals(RunOn.CPU, DitRoute.choice("my_import"))
        DitRoute.set(ctx, "my_import", RunOn.AUTO)
        DitRoute.load(ctx)
        assertEquals(RunOn.AUTO, DitRoute.choice("my_import"))
    }

    /** ⭐ The run log's route line names the route and whether it was picked. */
    @Test
    fun theRouteLineSaysWhichRouteRan() {
        DitGpu.openClForTest = true
        val gguf = import(CustomModels.DIT_GGUF)
        assertEquals("route: GPU (Auto)", BackendProcess.routeLine(gguf, gpuRoute = true, s8g4))
        // ⭐ 1.6.394 (`dit/115`): INT8 HMX on the 8s Gen 4; HMX off once its int8 self-test failed, or turned off by hand.
        assertEquals("route: NPU, INT8 HMX (Auto)", BackendProcess.routeLine(gguf, gpuRoute = false, s8g4))
        DeviceProbe.hmxI8BadForTest(true)
        assertEquals("route: NPU without HMX (Auto)", BackendProcess.routeLine(gguf, gpuRoute = false, s8g4))
        DeviceProbe.hmxI8BadForTest(false)
        Prefs.setLowRam(ctx, Prefs.KEY_DIT_INT8_HMX, false)
        assertEquals("route: NPU without HMX (Auto)", BackendProcess.routeLine(gguf, gpuRoute = false, s8g4))
        Prefs.setLowRam(ctx, Prefs.KEY_DIT_INT8_HMX, true)
        DitRoute.setForTest(mapOf(gguf.id to RunOn.CPU))
        assertEquals("route: CPU (Run on: CPU)", BackendProcess.routeLine(gguf, gpuRoute = false, s25))
    }

    /** ⭐ The INT8 HMX choice is bound at launch but is not in the ContextKey: a changed one makes the running backend stale. */
    @Test
    fun aChangedInt8HmxChoiceMakesTheRunningBackendStale() {
        val gguf = import(CustomModels.DIT_GGUF)
        assertTrue(gguf.i8HmxOn(s8g4))
        assertFalse("launched on INT8, still wanted", BackendProcess.i8HmxStale(true, gguf, s8g4))
        Prefs.setLowRam(ctx, Prefs.KEY_DIT_INT8_HMX, false)
        assertTrue("switched off after the launch: relaunch", BackendProcess.i8HmxStale(true, gguf, s8g4))
        assertFalse("launched with it off, still off", BackendProcess.i8HmxStale(false, gguf, s8g4))
        Prefs.setLowRam(ctx, Prefs.KEY_DIT_INT8_HMX, true)
        assertTrue("switched on after an HMX-off launch: relaunch", BackendProcess.i8HmxStale(false, gguf, s8g4))
        assertFalse("the S25 never uses it", BackendProcess.i8HmxStale(false, gguf, s25))
    }

    /** ⭐ The GPU route's free-RAM gate (GitHub #105's rule): Klein 9B's 4.5 GB + the 2 GB floor; unmeasured, no gate. */
    @Test
    fun theGpuGateIsTheFootprintPlusTheFloor() {
        val k9 = ModelCatalog.byId("flux2_klein_9b")!!
        assertEquals(6_500_000_000L, DitMemoryPlan.gpuNeed(DitMemoryPlan.Request(k9, gpu = true)))
        assertNull(DitMemoryPlan.gpuNeed(DitMemoryPlan.Request(klein4, gpu = true)))
        assertNull("not on the GPU, no gate", DitMemoryPlan.gpuNeed(DitMemoryPlan.Request(k9, gpu = false)))
    }

    /** ⭐ GitHub #104: HexAnima's 8 Gen 1 NPU route runs under Auto or an NPU pick (never refused as hanging); CPU skips it. */
    @Test
    fun hexAnimaFollowsThePick() {
        DitGpu.openClForTest = true
        val anima = import(CustomModels.DIT_GGUF, Family.ANIMA_DIT)
        assertTrue(DitRoute.hexAnima(anima, v69, RunOn.AUTO))
        assertNull("the NPU is offered where HexAnima runs", DitRoute.whyNot(anima, RunOn.NPU, v69))
        assertTrue(DitRoute.hexAnima(anima, v69, RunOn.NPU))
        assertFalse(DitRoute.hexAnima(anima, v69, RunOn.CPU))
        assertFalse("a Klein is not on the route", DitRoute.hexAnima(klein4, v69, RunOn.AUTO))
    }
}
