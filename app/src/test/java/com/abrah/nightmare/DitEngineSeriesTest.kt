package com.abrah.nightmare

import org.junit.Assert.assertEquals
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
     * ⭐ Every patch of the NPU engine is in the GPU engines' list too, or has its reason in `tests/gpu-list/omitted.txt`: one model set to
     * the GPU makes the GPU engine run every model, the NPU ones included ([DitGpu.wanted]). ⚠ This test once began at 117: 100, 102
     * and 104 were missing unseen, and MiniMax H3 Image could not start on such a phone; so were 107 and 108 (GitHub #176).
     */
    @Test
    fun noNpuPatchIsLeftOutOfTheGpuListUnsaid() {
        val gpu = File(dir, "series-gpu").readLines().filter { it.startsWith("backend-patches/") }
        for (p in gpu) assertTrue("$p is listed but missing", File(dir, p.removePrefix("backend-patches/dit/")).isFile)
        fun names(l: List<String>) = l.filter { it.startsWith("backend-patches/") }
            .map { it.substringAfterLast('/').replace("-gpu.", ".").replace("-host.", ".").substringBefore('.') }.toSet()
        val reasons = File(dir, "tests/gpu-list/omitted.txt").readLines().filter { it.isNotBlank() }.associate { it.substringBefore(' ') to it.substringAfter(' ', "") }
        for ((p, why) in reasons) assertTrue("$p has no reason", why.isNotBlank())
        assertEquals("NPU patches the GPU list lacks", emptySet<String>(), names(series) - names(gpu) - reasons.keys)
    }

    /** The GPU list's header names the release the app pins as well. */
    @Test
    fun theGpuSeriesNamesThePinnedRelease() {
        val url = Regex("GPU_URL =\\s+\"([^\"]+)").find(File("src/main/java/com/abrah/nightmare/DitEngine.kt").readText().substringAfter("SKELS_ZIP"))!!.groupValues[1]
        val tag = url.substringAfter("/download/").substringBefore('/')
        assertTrue("series-gpu's header names $tag", File(dir, "series-gpu").readLines().takeWhile { it.startsWith("#") }.any { tag in it })
    }
}
