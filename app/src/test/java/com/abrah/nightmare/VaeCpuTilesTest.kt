package com.abrah.nightmare

import org.junit.Assert.assertEquals
import org.junit.Test

/** ⭐ Which decoders the backend cuts into tiles on the CPU of any phone ([DitMemoryPlan.vaeCpuTiles]); the size rule is `backend/tests/vae_tile_budget_test.cpp`. */
class VaeCpuTilesTest {
    @Test
    fun onlyAnimasFullDecoderIsNamed() {
        val named = ModelCatalog.all.filter { it.isDit && DitMemoryPlan.vaeCpuTiles(it) }.map { it.family }.toSet()
        assertEquals(setOf(Family.ANIMA_DIT), named)
    }
}
