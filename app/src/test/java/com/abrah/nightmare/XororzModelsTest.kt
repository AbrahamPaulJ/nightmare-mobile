package com.abrah.nightmare

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** ⭐ Every model of xororz's two repositories is listed, with what its archive says it is. */
class XororzModelsTest {
    @Test
    fun allOfThemAreListed() {
        assertEquals("his 20 and the inpainting one", 21, ModelCatalog.sd15Models.size)
        assertEquals(46, ModelCatalog.sdxlModels.size)
        val all = ModelCatalog.builtIn
        assertEquals("one id each", all.size, all.map { it.id }.distinct().size)
        assertEquals("one name each", all.size, all.map { it.label }.distinct().size)
        val archives = (ModelCatalog.sd15Models + ModelCatalog.sdxlModels).flatMap { s -> s.builds.map { it.archive } }
        assertEquals("no archive twice", archives.size, archives.distinct().size)
    }

    /** ⭐ What each DMD2 archive's own `config.json` says. ⚠ An ordinary one must not get it. */
    @Test
    fun theDmd2OnesRunInFewSteps() {
        val dmd = ModelCatalog.sdxlModels.filter { "_dmd2_" in it.best!!.archive }
        assertEquals(11, dmd.size)
        for (s in dmd) assertEquals(s.id, listOf("lcm", 8, 1.0), listOf(s.scheduler, s.steps, s.cfg))
        for (s in ModelCatalog.sdxlModels - dmd.toSet()) assertFalse(s.id, s.scheduler == "lcm" || s.cfg == 1.0)
    }

    /** ⭐ Made for few steps too, with no `config.json` to say so: the numbers of the makers' own pages (docs/MODELS.md). */
    @Test
    fun theOtherFewStepOnesHaveTheirMakersNumbers() {
        fun of(id: String) = ModelCatalog.byId(id)!!.let { listOf(it.scheduler, it.steps, it.cfg) }
        assertEquals(listOf("dpmpp_sde_karras", 6, 1.5), of("realisticvisionhyper"))
        assertEquals(listOf("dpm_sde", 10, 4.0), of("hyperspirev5"))
        assertEquals(listOf("euler_a_karras", 10, 1.5), of("sdxl_intorealism_ultra_v11"))
        // Ordinary ones whose page asks for less CFG than the app's own 7.5.
        assertEquals(listOf("dpm_sde", 25, 4.0), of("sdxl_gonzalomo_v7"))
        assertEquals(listOf("dpmpp_sde_karras", 12, 3.0), of("realisianv6"))
        assertEquals("nothing on its page", ModelCatalog.DEFAULT_CFG, ModelCatalog.byId("counterfeitv30")!!.cfg, 0.0)
    }

    /** ⚠ The marker is an empty file in the archive; dropped by the installer the model draws noise. */
    @Test
    fun theVPredictionMarkerIsKept() = assertTrue(ModelCatalog.byId("sdxl_noobai_vpred")!!.wanted("V_PRED"))

    @Test
    fun matureIsMarked() = assertTrue(ModelCatalog.byId("sdxl_reed_xxx_v14")!!.mature)
}
