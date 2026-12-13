package com.abrah.nightmare

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * ⭐ GitHub #169 / #186: video launches (Wan 2.2, MiniMax H3) run 4 HVX threads, RedMagic's 6 drew colour grids;
 * stills keep the chip's own count; the v69 trial keeps its 3.
 */
class DitHvxEnvTest {

    @Test
    fun everyVideoModelIsCappedAtFour() {
        val video = (ModelCatalog.all + ModelCatalog.video).filter { it.family == Family.WAN }
        assert(video.any { it.id == "minimax_h3_fast" } && video.any { it.id == "wan22_ti2v_turbo" })
        for (spec in video) {
            assertEquals(spec.id, mapOf("GGML_HEXAGON_NHVX" to "4"), BackendProcess.hvxEnv(spec.family, v69Trial = false))
        }
    }

    @Test
    fun stillsKeepTheChipsOwnCount() {
        for (spec in (ModelCatalog.all + ModelCatalog.video).filter { it.isDit && it.family != Family.WAN }) {
            assertEquals(spec.id, emptyMap<String, String>(), BackendProcess.hvxEnv(spec.family, v69Trial = false))
        }
        assertEquals(emptyMap<String, String>(), BackendProcess.hvxEnv(null, v69Trial = false))
    }

    @Test
    fun theV69TrialKeepsItsThreeEvenForVideo() {
        assertEquals(mapOf("GGML_HEXAGON_NHVX" to "3"), BackendProcess.hvxEnv(Family.WAN, v69Trial = true))
        assertEquals(mapOf("GGML_HEXAGON_NHVX" to "3"), BackendProcess.hvxEnv(Family.ANIMA_DIT, v69Trial = true))
    }
}
