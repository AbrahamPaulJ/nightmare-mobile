package com.abrah.nightmare

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * ⭐ Which launches get `NM_KEEP_RUNNERS` (`dit/095`, LIST-N4 H1c) and `NM_SPECTRUM` (`dit/094`, GitHub #98): Anima's
 * DiT only, the one family measured; keeping only on a 12 GB phone (~3 GB more held between renders).
 */
class DitSpeedEnvTest {
    private val anima = ModelCatalog.byId("anima_turbo_1_1")!!
    private val twelve = 11L shl 30
    private val eight = 7L shl 30

    @Test
    fun animaOnATwelveGbPhoneKeepsItsWeights() {
        assertEquals(mapOf("NM_KEEP_RUNNERS" to "1"), BackendProcess.ditSpeedEnv(anima, twelve, spectrum = false))
        assertEquals(mapOf("NM_KEEP_RUNNERS" to "1", "NM_SPECTRUM" to "4"), BackendProcess.ditSpeedEnv(anima, twelve, spectrum = true))
    }

    @Test
    fun anEightGbPhoneLoadsAgainButMayStillPredictSteps() {
        assertEquals(emptyMap<String, String>(), BackendProcess.ditSpeedEnv(anima, eight, spectrum = false))
        assertEquals(mapOf("NM_SPECTRUM" to "4"), BackendProcess.ditSpeedEnv(anima, eight, spectrum = true))
        // ⚠ Unknown RAM (0) is the safe side: nothing held.
        assertEquals(emptyMap<String, String>(), BackendProcess.ditSpeedEnv(anima, 0L, spectrum = false))
    }

    /** ⭐ MOSS-Image takes Spectrum (measured, 1.6.291) but never keeping: with it MOSS Turbo hung after its graph-cut plan. */
    @Test
    fun mossPredictsStepsButNeverKeepsItsWeights() {
        for (spec in ModelCatalog.all.filter { it.family == Family.MOSS }) {
            assertEquals(spec.id, mapOf("NM_SPECTRUM" to "4"), BackendProcess.ditSpeedEnv(spec, twelve, spectrum = true))
            assertEquals(spec.id, emptyMap<String, String>(), BackendProcess.ditSpeedEnv(spec, twelve, spectrum = false))
        }
    }

    /** ⭐ GitHub #260, #202: asked for, Qwen's NPU decode is compared; not its CPU or GPU one, nor another family's, nor unasked. */
    @Test
    fun onlyQwensNpuDecodeIsDoneTwiceAndOnlyWhenAsked() {
        val on = mapOf("NM_DECODE_TWICE" to "2")
        val none = emptyMap<String, String>()
        for (spec in ModelCatalog.all.filter { it.isDit }) {
            val qwen = spec.family == Family.QWEN21
            assertEquals(spec.id, if (qwen) on else none, BackendProcess.decodeTwiceEnv(spec, on = true, gpuRoute = false, backend = null, engineHas = true))
            assertEquals(spec.id, none, BackendProcess.decodeTwiceEnv(spec, on = false, gpuRoute = false, backend = null, engineHas = true))
            assertEquals(spec.id, none, BackendProcess.decodeTwiceEnv(spec, on = true, gpuRoute = true, backend = null, engineHas = true))
            for (cpu in listOf(BlankDiagnosis.CPU_VAE, BlankDiagnosis.CPU_ALL)) {
                assertEquals(spec.id, none, BackendProcess.decodeTwiceEnv(spec, on = true, gpuRoute = false, backend = cpu, engineHas = true))
            }
            assertEquals(spec.id, none, BackendProcess.decodeTwiceEnv(spec, on = true, gpuRoute = false, backend = null, engineHas = false))
            assertEquals("a loaded engine is let go", qwen, spec.takesAtLaunch(Prefs.KEY_DECODE_TWICE))
        }
        assertEquals(none, BackendProcess.decodeTwiceEnv(null, on = true, gpuRoute = false, backend = null, engineHas = true))
        assertEquals("off at first", false, Prefs.LowRam(sdxl = false, anima = false, animaSeqDit = false).decodeTwice)
    }

    /** ⭐ The full log says when the check was asked for and not done, and why; an engine without `dit/341` never counts as having done it. */
    @Test
    fun aSecondDecodeThatIsNotDoneIsSaid() {
        val qwen = ModelCatalog.all.first { it.family == Family.QWEN21 }
        fun line(on: Boolean = true, gpu: Boolean = false, backend: String? = null, has: Boolean = true, spec: ModelSpec = qwen): String? {
            val env = BackendProcess.decodeTwiceEnv(spec, on, gpu, backend, has) + (backend?.let { mapOf("NM_DIT_BACKEND" to it) } ?: emptyMap())
            return BackendProcess.decodeTwiceLine(spec, on, gpu, env, has)
        }
        assertEquals("each picture decoded twice and compared", line())
        assertEquals("decode twice: asked for, NOT done: the GPU engine on this phone does not have it", line(has = false))
        assertEquals("decode twice: asked for, NOT done: the picture is decoded on the CPU", line(backend = BlankDiagnosis.CPU_VAE))
        assertEquals("decode twice: asked for, NOT done: the model runs on the GPU", line(gpu = true))
        assertEquals(null, line(on = false))
        assertEquals("another family was never asked", null, line(spec = anima))
    }

    @Test
    fun anUnmeasuredFamilyGetsNeither() {
        val others = ModelCatalog.all.filter { it.isDit && it.family != Family.ANIMA_DIT && it.family != Family.MOSS }
        assert(others.isNotEmpty())
        for (spec in others) assertEquals(spec.id, emptyMap<String, String>(), BackendProcess.ditSpeedEnv(spec, twelve, spectrum = true))
        assertEquals(emptyMap<String, String>(), BackendProcess.ditSpeedEnv(null, twelve, spectrum = true))
    }
}
