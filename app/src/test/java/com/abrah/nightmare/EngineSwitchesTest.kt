package com.abrah.nightmare

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** ⭐ The switches the app gives the DiT engine for what a phone has proved: on there, and nowhere else. */
class EngineSwitchesTest {
    private fun caps(arch: Int, soc: String, measured: Boolean = false, ram: Long = 11L shl 30) =
        DeviceProbe.Caps(arch = arch, vtcmMb = 8, measured = measured, soc = soc, ramBytes = ram)
    private val s25 = caps(79, "SM8750")
    private val none = emptyMap<String, String>()
    private val others = listOf(
        caps(68, "SM8350"), caps(69, "SM8450"), caps(73, "SM8550"), caps(73, "SM8635"), caps(73, "SM8735"), caps(75, "SM8650"),
        caps(81, "SM8850"), caps(85, "SM8950"), caps(79, "SM9999"), s25.copy(qualcomm = false),
    )

    /** ⭐ Engine `dit/253`. ⚠ A model or a chip is added with its measurement, never to make this pass. */
    @Test
    fun wansFusedOpsAreForThe5BModelsOnV79() {
        val fiveB = setOf("wan22_ti2v_turbo", "wan22_fun5b_control")
        val models = ModelCatalog.all + ModelCatalog.video
        for (id in fiveB) assertTrue("$id is in the catalogue", models.any { it.id == id })
        for (m in models) {
            val want = if (m.id in fiveB) mapOf("NM_WAN_FUSED" to "1") else none
            for (c in listOf(s25, caps(79, "SM9999", measured = true))) assertEquals("${m.id} on ${c.soc}", want, BackendProcess.wanFusedEnv(m, c, noFusion = false))
            for (c in others) assertEquals("${m.id} on v${c.arch} ${c.soc}", none, BackendProcess.wanFusedEnv(m, c, noFusion = false))
            assertEquals("fusions are off on this phone, ${m.id}", none, BackendProcess.wanFusedEnv(m, s25, noFusion = true))
        }
        assertEquals("no model", none, BackendProcess.wanFusedEnv(null, s25, noFusion = false))
    }

    /** ⭐ Engine `dit/317`. ⚠ A chip is added with its measurement, never to make this pass. */
    @Test
    fun ideogram46sFusedBlocksAreForInt8OnV79AndV75() {
        val m = ModelCatalog.byId("ideogram_46_dev")!!
        val on = mapOf("NM_IDEOGRAM_FUSED" to "1")
        val g3 = caps(75, "SM8650")
        for (c in listOf(s25, caps(79, "SM9999", measured = true), g3)) {
            assertEquals(c.soc, on, BackendProcess.ideogramFusedEnv(m, c, int8 = true, noFusion = false))
            assertEquals("16-bit on ${c.soc}", none, BackendProcess.ideogramFusedEnv(m, c, int8 = false, noFusion = false))
            assertEquals("fusions are off on this phone", none, BackendProcess.ideogramFusedEnv(m, c, int8 = true, noFusion = true))
        }
        for (c in listOf(caps(73, "SM8550"), caps(73, "SM8635"), caps(73, "SM8735"), caps(81, "SM8850"), caps(85, "SM8950"), g3.copy(qualcomm = false))) {
            assertEquals("v${c.arch} ${c.soc}", none, BackendProcess.ideogramFusedEnv(m, c, int8 = true, noFusion = false))
        }
        // Ideogram 4: the 8 Elite alone
        val four = ModelCatalog.byId("ideogram_4_turbo")!!
        assertEquals(on, BackendProcess.ideogramFusedEnv(four, s25, int8 = true, noFusion = false))
        assertEquals("16-bit", none, BackendProcess.ideogramFusedEnv(four, s25, int8 = false, noFusion = false))
        assertEquals("fusions are off on this phone", none, BackendProcess.ideogramFusedEnv(four, s25, int8 = true, noFusion = true))
        for (c in listOf(g3, caps(81, "SM8850"), caps(73, "SM8550"))) assertEquals("Ideogram 4 on ${c.soc}", none, BackendProcess.ideogramFusedEnv(four, c, int8 = true, noFusion = false))
        // 4.6 at 12 steps: the same file on the same blocks, without the LoRA. ⚠ The times above are the 3 steps' own.
        val twelve = ModelCatalog.byId(MossModes.IDEOGRAM_TWELVE)!!
        for (c in listOf(s25, g3)) assertEquals("12 steps on ${c.soc}", on, BackendProcess.ideogramFusedEnv(twelve, c, int8 = true, noFusion = false))
        for (o in ModelCatalog.all.filter { it.id != m.id && it.id != four.id && it.id != twelve.id }) assertEquals(o.id, none, BackendProcess.ideogramFusedEnv(o, s25, int8 = true, noFusion = false))
        assertEquals("no model", none, BackendProcess.ideogramFusedEnv(null, s25, int8 = true, noFusion = false))
    }

    /** ⭐ Engine `dit/293`. ⚠ A chip is added with its measurement, never to make this pass. Which file it is: [H3UpdateTest]. */
    @Test
    fun h3sFusedBlocksAreForTheTurboFileOnV79() {
        val on = mapOf("NM_H3_FUSED" to "1")
        for (c in listOf(s25, caps(79, "SM9999", measured = true))) assertEquals(c.soc, on, BackendProcess.h3FusedEnv(true, c, noFusion = false))
        for (c in others) assertEquals("v${c.arch} ${c.soc}", none, BackendProcess.h3FusedEnv(true, c, noFusion = false))
        val dir = java.io.File("no-such-folder")
        assertTrue("H3 Image", ModelCatalog.h3FusedRan(ModelCatalog.byId("minimax_h3_image"), dir))
        for (m in ModelCatalog.all.filter { it.id != "minimax_h3_image" }) assertEquals(m.id, false, ModelCatalog.h3FusedRan(m, dir))
        assertEquals("another file", none, BackendProcess.h3FusedEnv(false, s25, noFusion = false))
        assertEquals("fusions are off on this phone", none, BackendProcess.h3FusedEnv(true, s25, noFusion = true))
    }

    /** ⭐ Engine `dit/342`: MiniMax H3's clips on every chip, and no other model: H3 Image has another decoder. */
    @Test
    fun h3sTilesAreCheckedForItsClipsAlone() {
        val models = ModelCatalog.all + ModelCatalog.video
        val h3 = setOf(ModelCatalog.MINIMAX_H3.id, ModelCatalog.MINIMAX_H3_REF.id)
        assertTrue("both are in the catalogue", models.map { it.id }.containsAll(h3))
        for (m in models) assertEquals(m.id, if (m.id in h3) mapOf("NM_H3_TILE_CHECK" to "60") else none, BackendProcess.h3TileCheckEnv(m))
        assertEquals("no model", none, BackendProcess.h3TileCheckEnv(null))
    }

    /** ⭐ Engine `dit/289`: FLUX.2 and MOSS on v79's NPU, which a phone has run; not FLUX.3 and Fibo 2.0, whose decoder it is too. An 8 GB phone asks too: the engine looks at the free RAM. */
    @Test
    fun flux2sDecodeComesInLargePiecesOnV79() {
        val on = mapOf("NM_VAE_DECODE_WHOLE" to "2000")
        fun env(m: ModelSpec, c: DeviceProbe.Caps, noFusion: Boolean = false, elsewhere: Boolean = false) = BackendProcess.decodeWholeEnv(m, c, noFusion, elsewhere)
        val run = setOf(Family.FLUX2, Family.MOSS)
        val dits = ModelCatalog.all.filter { it.isDit }
        assertEquals("each of them is in the catalogue", run, dits.map { it.family }.toSet() intersect run)
        for (m in dits) {
            val want = if (m.family in run) on else none
            for (c in listOf(s25, caps(79, "SM8750", ram = 7L shl 30))) assertEquals("${m.id}, ${c.ramBytes shr 30} GiB", want, env(m, c))
            for (c in others) assertEquals("${m.id} on v${c.arch} ${c.soc}", none, env(m, c))
            assertEquals("${m.id} on the GPU or the CPU", none, env(m, s25, elsewhere = true))
            assertEquals("${m.id}, fusions off", none, env(m, s25, noFusion = true))
        }
    }
}
