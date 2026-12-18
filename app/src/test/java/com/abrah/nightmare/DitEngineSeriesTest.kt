package com.abrah.nightmare

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * ⭐ `backend-patches/dit/series` is the record of what the pinned NPU engine was built from: CI applies exactly that list
 * (README, `dit/`). A pin moved to a new engine without its patch in the list, or a list naming a file that is not in the
 * repo, makes the next engine build a different engine from the one the app downloads.
 */
class DitEngineSeriesTest {
    private val dir = File("../backend-patches/dit")
    private val series = File(dir, "series").readLines()

    @Test
    fun everyListedPatchIsInTheRepo() {
        val listed = series.filter { it.isNotBlank() && !it.startsWith("#") }
        assertTrue("the series lists patches", listed.size > 50)
        for (p in listed) assertTrue("$p is listed but missing", File(dir, p.removePrefix("backend-patches/dit/")).isFile)
    }

    /** The header names the release the app pins, so the two cannot drift apart. */
    @Test
    fun theSeriesNamesThePinnedRelease() {
        val tag = DitEngine.URL.substringAfter("/download/").substringBefore('/')
        assertTrue("series header names $tag", series.takeWhile { it.startsWith("#") }.any { tag in it })
    }

    /**
     * ⭐ dit/117: a runtime LoRA's scale goes on the rank-wide intermediate and is dropped at exactly 1, so MOSS's speed
     * LoRAs (alpha = rank, strength 1) stop paying an f32 SCALE and an unfused ADD on every adapted linear (S25, MOSS
     * 4-step 1024^2: `docs/MOSS.md` §3). The pinned engine must be built with it.
     */
    @Test
    fun theLoraScalePatchIsInThePinnedEngine() {
        assertTrue(series.any { it.endsWith("117-lora-scale-rank-side.sdcpp.patch") })
        val patch = File(dir, "117-lora-scale-rank-side.sdcpp.patch").readText()
        assertTrue("keeps the A/B switch", "NM_LORA_SCALE_OUT" in patch)
    }
}
