package com.abrah.nightmare

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** ⭐ A person reads the engine's sentence alone; the op, the status and the body as it came stay in the report. Never an empty message. */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class OpFailureWordsTest {
    private val sentence = "This upscaler does not fit: it takes 2 inputs and gives 1x3x832x480 16-bit float, and the app needs " +
        "192x192 float tiles in and 768x768 out."
    private val body = """{"error":{"message":"Server Err: $sentence","type":"server_error"}}"""

    @Before
    fun clean() = BackendProcess.output.clear()

    @Test
    fun theEnginesSentenceStandsAlone() {
        assertEquals(sentence, OpFailure("upscale", 500, body).message)
        assertEquals(sentence, explainOpFailure(500, body))
        assertEquals("width is odd", OpFailure("generate", 400, """{"error":{"message":"Invalid Arg: width is odd","type":"request_error"}}""").message)
        assertEquals("no such file", OpFailure("generate", 500, """{"error":"no such file"}""").message)
    }

    @Test
    fun theReportKeepsTheAnswerAsItCame() {
        val e = OpFailure("upscale", 500, body)
        assertEquals(body, e.body)
        ErrorReport.record(e)
        val trace = ErrorReport.last!!.trace
        assertTrue(trace, trace.startsWith("OpFailure: upscale failed http 500. $body"))
    }

    @Test
    fun aBodyThatIsNotJsonIsShownAsItIs() {
        for (b in listOf("no such handle", "{ cut off", "[1, 2]")) {
            assertNull(b, engineSays(b))
            assertEquals("upscale failed http 500. $b", OpFailure("upscale", 500, b).message)
        }
    }

    @Test
    fun noErrorBecomesAnEmptyMessage() {
        for (b in listOf("", "  \n")) {
            assertEquals("upscale failed http 500. The image engine gave no reason", OpFailure("upscale", 500, b).message)
            assertTrue(OpFailure("upscale", 500, b).toString().endsWith("(empty body)"))
        }
        // JSON without a sentence in it: the raw body is still better than nothing.
        for (b in listOf("{}", """{"error":null}""", """{"error":{}}""", """{"error":{"message":""}}""", """{"error":{"message":"Server Err: "}}""", """{"error":{"message":null}}""")) {
            assertNull(b, engineSays(b))
            assertEquals("upscale failed http 500. $b", OpFailure("upscale", 500, b).message)
        }
    }

    /** ⚠ The app's own explanation of a known failure still wins over the engine's words, and still finds them inside the JSON. */
    @Test
    fun aKnownFailureKeepsItsExplanation() {
        BackendProcess.output.addFirst("Req Rcvd")
        BackendProcess.output.addFirst("Request feature fp16 enable with value 1 unsupported")
        val m = OpFailure("generate", 500, """{"error":{"message":"Server Err: ControlNet did not load","type":"server_error"}}""").message!!
        assertTrue(m, "has no fp16 operations, and the ControlNet" in m)
        assertFalse(m, "{" in m)
    }

    /** ⭐ The graphics driver refused a buffer: a full phone and a piece over the chip's own limit are two causes with two ways out. */
    @Test
    fun aGraphicsChipsRefusalIsSaidByItsCause() {
        fun said(mb: String, err: Int, code: Int = 500, body: String = "DiT generation failed"): String {
            BackendProcess.output.clear()
            BackendProcess.output.addFirst("Req Rcvd")
            BackendProcess.output.addFirst("ggml_backend_opencl_buffer_type_alloc_buffer: failed to allocate $mb MiB (err=$err). Consider reducing -ngl")
            return OpFailure("generate", code, body).message!!
        }
        assertTrue(said("838.00", -4), "ran out of memory. Lower the size or close other apps" in said("838.00", -4))
        val piece = said("1152.00", -61)
        assertTrue(piece, "larger piece of memory than this phone's graphics chip allows. Lower the size" in piece)
        assertFalse(piece, "close other apps" in piece)
        assertFalse("another cause is not guessed", "memory" in said("838.00", -30))
        assertFalse("an upscale after it failed of something else", "memory" in said("838.00", -4, body = "upscaler not found"))
        said("838.00", -4)
        BackendProcess.output.addFirst("Req Rcvd")
        assertFalse("an earlier render's", "memory" in OpFailure("generate", 500, "DiT generation failed").message!!)
    }
}
