package com.abrah.nightmare

import com.abrah.nightmare.vlm.VisionDescriber
import com.abrah.nightmare.vlm.VisionDescriber.Route
import com.abrah.nightmare.vlm.engineDetail
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * GitHub #151: a model that will not load on two NPU sessions tries one, then the CPU, then gives up.
 * GitHub #196, #190: a picture the NPU's vision encoder cannot read is read once more on the CPU.
 */
class VlmFallbackTest {
    @Test
    fun theLadderEndsOnTheCpu() {
        assertEquals("HTP0", VisionDescriber.fallbackDevices("HTP0:0,HTP0:1"))
        assertEquals("none", VisionDescriber.fallbackDevices("HTP0"))
        assertNull(VisionDescriber.fallbackDevices("none"))
    }

    private val npu = Route("HTP0", visionNpu = true)

    @Test
    fun aPictureTheNpuCannotReadIsReadOnTheCpu() {
        // The S23 Ultra's words (#196), the language model staying on the same sessions.
        assertEquals(Route("HTP0", visionNpu = false), VisionDescriber.nextRoute(npu, "reading the picture failed (1)", true, true, false))
        // With the engine's detail behind it, and with the sessions pinned by the harness: still retried.
        assertEquals(
            Route("HTP0:0,HTP0:1", visionNpu = false),
            VisionDescriber.nextRoute(Route("HTP0:0,HTP0:1", true), "reading the picture failed (1) [engine: failed to encode image]", true, true, true),
        )
    }

    @Test
    fun thePictureRetryHappensOnceAndOnlyForAPicture() {
        // Already on the CPU: no second retry, the error stands.
        assertNull(VisionDescriber.nextRoute(Route("HTP0", false), "reading the picture failed (1)", true, true, false))
        // The whole model on the CPU: nothing left to move.
        assertNull(VisionDescriber.nextRoute(Route("none", true), "reading the picture failed (1)", true, true, false))
        // A text-only Enhance has no picture to move.
        assertNull(VisionDescriber.nextRoute(npu, "reading the picture failed (1)", false, true, false))
        // Any other failure is not this ladder's.
        assertNull(VisionDescriber.nextRoute(npu, "decode failed after 3 tokens", true, true, false))
        assertNull(VisionDescriber.nextRoute(npu, null, true, true, false))
    }

    @Test
    fun aLoadFailureKeepsItsOwnLadder() {
        val two = Route("HTP0:0,HTP0:1", true)
        assertEquals(Route("HTP0", true), VisionDescriber.nextRoute(two, "could not load the model /x.gguf", true, true, false))
        assertNull(VisionDescriber.nextRoute(two, "could not load the model /x.gguf", true, false, false)) // the file is missing
        assertNull(VisionDescriber.nextRoute(two, "could not load the model /x.gguf", true, true, true)) // pinned by the harness
    }

    @Test
    fun theCpuReadsASmallerPicture() {
        assertEquals(1024, VisionDescriber.imageTokens(visionNpu = true))
        assertTrue(VisionDescriber.imageTokens(visionNpu = false) < 1024)
    }

    @Test
    fun bothFailuresAreShownTheCpusFirst() {
        val m = VisionDescriber.bothFailed("reading the picture failed (1)", "reading the picture failed (1) [engine: out of memory]")
        assertTrue(m, m.startsWith("reading the picture failed (1) [engine: out of memory]"))
        assertTrue(m, m.contains("NPU failed: reading the picture failed (1)"))
    }

    @Test
    fun theEngineDetailIsItsLastWarnings() {
        val lines = listOf(
            "--------- beginning of main",
            "llama_context: n_ctx_per_seq (4096) < n_ctx_train (262144)",
            "ggml-hex: HTP0 graph compute failed: 0x0000000e",
            "encoder failed",
            "failed to encode image",
            "reading the picture failed (1)",
        )
        assertEquals(
            "ggml-hex: HTP0 graph compute failed: 0x0000000e | encoder failed | failed to encode image",
            engineDetail(lines, "reading the picture failed (1)"),
        )
        assertEquals("", engineDetail(listOf("--------- beginning of main", "reading the picture failed (1)"), "reading the picture failed (1)"))
        assertTrue(engineDetail(List(5) { "x".repeat(200) }, "e").length <= 300)
    }
}
