package com.abrah.nightmare

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Eight sampler names and three schedules over the wire values `<sampler>[_karras|_exponential]`
 * (backend 029, GitHub #19), and the DiT engine's samplers by their own names.
 *
 * ⚠⚠ The thing these tests actually guard is that the PRESENTATION never
 * invents a wire value the backend does not know. `Pipeline.hpp` matches the
 * scheduler by name and **an unknown base falls through to `dpm` in silence** —
 * so a UI that could emit `lcm_karras` would render with the wrong sampler and
 * report success.
 */
class SamplerNamingTest {

    /** ⭐ Round trip: every shipped wire value must survive split → join. */
    @Test
    fun everyWireValueRoundTrips() {
        for (v in ModelCatalog.SCHEDULERS + ModelCatalog.DIT_SCHEDULERS) {
            val (base, schedule) = ModelCatalog.splitScheduler(v)
            assertEquals("$v did not round-trip", v, ModelCatalog.joinScheduler(base, schedule))
        }
    }

    /** ⚠⚠ Whatever the picker can produce must be a value the backend knows. */
    @Test
    fun thePickerCanOnlyProduceKnownWireValues() {
        for ((id, _) in ModelCatalog.SAMPLERS) {
            for ((sfx, _) in ModelCatalog.SCHEDULES) {
                val v = ModelCatalog.joinScheduler(id, sfx)
                assertTrue("\"$v\" is not a scheduler the backend implements", v in ModelCatalog.SCHEDULERS)
            }
        }
    }

    /** ⚠⚠ **LCM has no schedule to change**: never `lcm_karras` or `lcm_exponential`. */
    @Test
    fun lcmNeverGainsAScheduleSuffix() {
        assertFalse(ModelCatalog.schedulesSupported("lcm"))
        assertEquals("lcm", ModelCatalog.joinScheduler("lcm", "_karras"))
        assertEquals("lcm", ModelCatalog.joinScheduler("lcm", "_exponential"))
        assertEquals("lcm", ModelCatalog.joinScheduler("lcm", true))
    }

    /** ⭐ Backend 060's DMD2 schedule: LCM on trailing timesteps, a sampler of its own, and no schedule either. */
    @Test
    fun lcmTrailingIsASamplerWithoutASchedule() {
        assertFalse(ModelCatalog.schedulesSupported(ModelCatalog.LCM_TRAILING))
        assertEquals("lcm_trailing", ModelCatalog.joinScheduler(ModelCatalog.LCM_TRAILING, "_karras"))
        assertEquals("lcm_trailing" to "", ModelCatalog.splitScheduler("lcm_trailing"))
        assertEquals("LCM Trailing (DMD2)", ModelCatalog.schedulerLabel("lcm_trailing"))
        assertTrue("lcm_trailing" in ModelCatalog.SCHEDULERS)
        assertTrue(ModelCatalog.SCHEDULERS.none { it.startsWith("lcm_trailing_") })
    }

    /** ⚠ …and every other SD sampler has all three, or the dropdown is a lie. */
    @Test
    fun everyOtherSamplerHasEverySchedule() {
        for ((id, _) in ModelCatalog.SAMPLERS.filter { it.first != "lcm" && it.first != ModelCatalog.LCM_TRAILING }) {
            assertTrue(ModelCatalog.schedulesSupported(id))
            assertTrue(ModelCatalog.joinScheduler(id, "_karras") in ModelCatalog.SCHEDULERS)
            assertTrue(ModelCatalog.joinScheduler(id, "_exponential") in ModelCatalog.SCHEDULERS)
        }
    }

    /** ⚠ The old ids (saved flows, `config.json`s) still parse as they did. */
    @Test
    fun theOldIdsStillParse() {
        assertEquals("dpm_sde" to "_karras", ModelCatalog.splitScheduler("dpm_sde_karras"))
        assertEquals("euler_a" to "", ModelCatalog.splitScheduler("euler_a"))
        assertEquals("dpm" to "", ModelCatalog.splitScheduler("dpm"))
    }

    /** ⚠ An unknown value resolves to the DEFAULT rather than passing through. */
    @Test
    fun anUnknownSchedulerFallsBackToTheDefault() {
        val (base, schedule) = ModelCatalog.splitScheduler("unipc_exponential")
        assertEquals(ModelCatalog.DEFAULT_SCHEDULER, base)
        assertEquals("", schedule)
    }

    /**
     * ⭐ The DiT families offer the engine's names, and since engine ABI 108 (`dit/032`) the same three schedules as
     * SD; Wan and Iris their names only (no schedule in the video request; Iris has its own sigmas); Anima (QNN) its two.
     */
    /** H3 Image's spectral sampler (engine dit/102 + dit/104) is its own: no other family lists it, and it takes no schedule. */
    @Test
    fun theSpectralSamplerIsH3ImagesAlone() {
        val h3 = ModelCatalog.schedulersFor(Family.H3IMAGE)
        assertTrue(ModelCatalog.H3_SPECTRAL in h3)
        assertTrue(ModelCatalog.DIT_SCHEDULERS.all { it in h3 })
        for (f in listOf(Family.FLUX2, Family.ZIMAGE, Family.WAN, Family.IRIS, Family.ANIMA_DIT)) {
            assertTrue(f.name, ModelCatalog.H3_SPECTRAL !in ModelCatalog.schedulersFor(f))
        }
        assertEquals(ModelCatalog.H3_SPECTRAL to "", ModelCatalog.splitScheduler(ModelCatalog.H3_SPECTRAL))
        assertEquals(ModelCatalog.H3_SPECTRAL, ModelCatalog.joinScheduler(ModelCatalog.H3_SPECTRAL, "_karras"))
        assertEquals("Euler Spectral", ModelCatalog.schedulerLabel(ModelCatalog.H3_SPECTRAL))
    }

    @Test
    fun ditFamiliesOfferTheEnginesSamplers() {
        assertEquals(ModelCatalog.DIT_SCHEDULERS, ModelCatalog.schedulersFor(Family.FLUX2))
        assertTrue("er_sde" in ModelCatalog.schedulersFor(Family.ANIMA_DIT))
        assertTrue("er_sde_karras" in ModelCatalog.schedulersFor(Family.ZIMAGE))
        assertEquals(ModelCatalog.DIT_COMMON_SAMPLER_IDS, ModelCatalog.schedulersFor(Family.WAN))
        assertEquals(ModelCatalog.DIT_COMMON_SAMPLER_IDS, ModelCatalog.schedulersFor(Family.IRIS))
        assertEquals(listOf("euler", "euler_a"), ModelCatalog.schedulersFor(Family.ANIMA))
        assertEquals("dpm++2m_karras", ModelCatalog.joinScheduler("dpm++2m", "_karras"))
        assertEquals("er_sde" to "_exponential", ModelCatalog.splitScheduler("er_sde_exponential"))
        assertEquals("ER-SDE Karras", ModelCatalog.schedulerLabel("er_sde_karras"))
        // ⚠ LCM has no schedule to change, on either engine.
        assertEquals("lcm", ModelCatalog.joinScheduler("lcm", "_karras"))
    }

    /** Labels read the way other SD tools name them. */
    @Test
    fun labelsAreTheFamiliarNames() {
        assertEquals("DPM++ 2M", ModelCatalog.schedulerLabel("dpm"))
        assertEquals("DPM++ 2M SDE Karras", ModelCatalog.schedulerLabel("dpm_sde_karras"))
        assertEquals("DPM++ 3M SDE Exponential", ModelCatalog.schedulerLabel("dpm3_sde_exponential"))
        // ⭐ GitHub #121: the single-step SDE, a schedule like the rest, its cost in its name.
        assertEquals("DPM++ SDE (2x slower) Karras", ModelCatalog.schedulerLabel("dpmpp_sde_karras"))
        assertEquals("dpmpp_sde" to "_karras", ModelCatalog.splitScheduler("dpmpp_sde_karras"))
        assertEquals("Euler A", ModelCatalog.schedulerLabel("euler_a"))
        assertEquals("LCM", ModelCatalog.schedulerLabel("lcm"))
        assertEquals("ER-SDE", ModelCatalog.schedulerLabel("er_sde"))
        assertEquals("DPM++ 2M", ModelCatalog.schedulerLabel("dpm++2m"))
    }

    /** ⭐ SGM Uniform and Bong Tangent (backend 039): every DiT sampler has them, no SD sampler does. */
    @Test
    fun theDitModelsGetSgmUniformAndBongTangent() {
        assertTrue("euler_sgm_uniform" in ModelCatalog.DIT_SCHEDULERS)
        assertTrue("euler_a_bong_tangent" in ModelCatalog.DIT_SCHEDULERS)
        assertTrue(ModelCatalog.SCHEDULERS.none { it.endsWith("_sgm_uniform") || it.endsWith("_bong_tangent") })
        assertEquals("euler_a" to "_bong_tangent", ModelCatalog.splitScheduler("euler_a_bong_tangent"))
        // ⭐ GitHub #111: `_beta57` must not read as `_beta` + "57", nor `_beta` as the start of `_beta57`.
        assertEquals("euler" to "_beta57", ModelCatalog.splitScheduler("euler_beta57"))
        assertEquals("euler" to "_beta", ModelCatalog.splitScheduler("euler_beta"))
        assertEquals("euler" to "_radiance_shift", ModelCatalog.splitScheduler("euler_radiance_shift"))
        assertEquals("heun" to "_linear_quadratic", ModelCatalog.splitScheduler("heun_linear_quadratic"))
        assertEquals("dpm++2m_sde" to "_sgm_uniform", ModelCatalog.splitScheduler("dpm++2m_sde_sgm_uniform"))
        assertEquals("Euler SGM Uniform", ModelCatalog.schedulerLabel("euler_sgm_uniform"))
        assertEquals("lcm", ModelCatalog.joinScheduler("lcm", "_sgm_uniform"))
        // ⭐ Simple and Beta (backend 043), the same way.
        assertEquals("euler" to "_simple", ModelCatalog.splitScheduler("euler_simple"))
        assertEquals("res_multistep" to "_beta", ModelCatalog.splitScheduler("res_multistep_beta"))
        assertTrue(ModelCatalog.SCHEDULERS.none { it.endsWith("_simple") || it.endsWith("_beta") })
    }
}
