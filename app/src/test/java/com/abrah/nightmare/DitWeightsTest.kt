package com.abrah.nightmare

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** ⭐ [DitWeights]: which import files "NPU, faster (INT8)" can speed up, from the types their header names. */
@RunWith(RobolectricTestRunner::class)
class DitWeightsTest {

    private fun header(vararg t: Triple<String, Int, List<Int>>) = JSONObject().apply {
        put("__metadata__", JSONObject(mapOf("format" to "pt")))
        var i = 0
        for ((type, n, shape) in t) repeat(n) { put("w${i++}", JSONObject().put("dtype", type).put("shape", JSONArray(shape))) }
    }

    private val big = listOf(4096, 4096)

    @Test
    fun theTypesTheInt8ProductsTake() {
        for (t in listOf("F8_E4M3", "Q8_0", "Q4_0", "MXFP4")) assertTrue(t, DitWeights.int8Helps(header(Triple(t, 20, big))))
        for (t in listOf("BF16", "F16", "F32", "Q4_K", "Q5_K", "Q6_K", "Q4_1")) assertFalse(t, DitWeights.int8Helps(header(Triple(t, 20, big))))
    }

    /** ⚠ By size, not by count: an fp8 file has more small 16-bit tensors than fp8 ones. */
    @Test
    fun aMixedFileGoesByItsWeight() {
        assertTrue(DitWeights.int8Helps(header(Triple("F8_E4M3", 10, big), Triple("F32", 200, listOf(64, 64)), Triple("BF16", 300, listOf(4096)))))
        assertFalse(DitWeights.int8Helps(header(Triple("BF16", 10, big), Triple("F8_E4M3", 4, big))))
        assertTrue("nothing to go by: the engine decides", DitWeights.int8Helps(JSONObject()))
        assertTrue("a file that is not there", DitWeights.int8Helps(java.io.File("no-such-file")))
    }
}
