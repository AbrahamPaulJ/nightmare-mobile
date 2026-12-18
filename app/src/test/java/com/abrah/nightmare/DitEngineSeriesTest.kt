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

    /** ⭐ Both lists carry the same fused NPU ops: the GPU engines run the NPU models too ([DitEngine], the S25's own choice). */
    @Test
    fun bothEnginesHaveTheFusedOps() {
        val gpu = File(dir, "series-gpu").readLines().filter { it.startsWith("backend-patches/") }
        for (p in gpu) assertTrue("$p is listed but missing", File(dir, p.removePrefix("backend-patches/dit/")).isFile)
        fun from117(l: List<String>) = l.map { it.substringAfterLast('/').replace("-gpu.", ".") }.filter { it.take(3).toInt() >= 117 }
        assertEquals(from117(series.filter { it.startsWith("backend-patches/") }), from117(gpu))
    }
}
