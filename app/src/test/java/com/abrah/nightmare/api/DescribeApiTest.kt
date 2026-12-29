package com.abrah.nightmare.api

import android.app.Application
import android.graphics.Bitmap
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.ImageStore
import com.abrah.nightmare.R
import com.abrah.nightmare.vlm.VisionDescriber
import com.abrah.nightmare.vlm.VisionPrompts
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CountDownLatch

/** ⭐ GitHub #233, `POST /describe`: over a real socket and through [NightmareApi]'s own route, with only the model stood in for. */
// ⚠ Native: the stand-in decoder makes a picture of any bytes.
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
class DescribeApiTest {
    private val ctx: Application = ApplicationProvider.getApplicationContext()
    private val api = NightmareApi(ctx)

    private class FakeVision : Vision {
        var missing: String? = null
        var answer: () -> String = { "a red fox in snow" }
        val asked = mutableListOf<VisionPrompts.Ask>()
        val sizes = mutableListOf<Pair<Int, Int>>()
        var unloads = 0
        override fun missing() = missing
        override fun look(photo: Bitmap, ask: VisionPrompts.Ask): String {
            asked += ask
            sizes += photo.width to photo.height
            return answer()
        }
        override fun unload() { unloads++ }
    }

    private val model = FakeVision()
    private val png = ImageStore.encodePng(Bitmap.createBitmap(40, 24, Bitmap.Config.ARGB_8888))
    private val b64 = java.util.Base64.getEncoder().encodeToString(png)

    @Before
    fun fake() { api.core.vision = model }

    private fun post(body: String, path: String = "/describe", token: String? = ApiSettings.token(ctx)): Pair<Int, String> {
        val s = MiniHttp(0, api::handle)
        s.start()
        try {
            val c = URL("http://127.0.0.1:${s.boundPort}$path").openConnection() as HttpURLConnection
            c.requestMethod = "POST"
            token?.let { c.setRequestProperty("Authorization", "Bearer $it") }
            c.doOutput = true
            c.outputStream.use { it.write(body.toByteArray()) }
            val code = c.responseCode
            val o = JSONObject((if (code < 400) c.inputStream else c.errorStream).bufferedReader().readText())
            if (code == 200) assertTrue(o.has("ms"))
            return code to o.getString(if (code < 400) "text" else "error")
        } finally {
            s.stop()
        }
    }

    private fun body(vararg more: Pair<String, Any>, image: String = b64) =
        JSONObject(mapOf("image" to image) + more).toString()

    private fun result(name: String, bytes: ByteArray) =
        File(File(api.core.resultsDir, "r1").apply { mkdirs() }, name).writeBytes(bytes)

    @Test
    fun aQuestionIsAnsweredAsWritten() {
        model.answer = { " Yes:\n- one face\n- two hands \n" }
        assertEquals(200 to "Yes:\n- one face\n- two hands", post(body("prompt" to "Is the face sharp?")))
        assertEquals("Is the face sharp?", model.asked.single().user)
        assertEquals(256, model.asked.single().maxTokens)
        assertEquals(40 to 24, model.sizes.single())
        assertEquals("the model stays loaded", 0, model.unloads)
        // The other name, a data: prefix, a length, and the process ended after it.
        assertEquals(200, post(body("prompt" to "And now?", "max_tokens" to 40, "unload" to true, image = "data:image/png;base64,$b64"), "/vlm").first)
        assertEquals(40, model.asked.last().maxTokens)
        assertEquals(1, model.unloads)
    }

    /** ⭐ `POST /run` shares the Chat's shortcuts: a video flow takes a size and a seed (then only its model is missing), never one too large. */
    @Test
    fun aRunTakesTheShortcutsOnAVideoFlow() {
        val taken = post("""{"flow":"t2v","width":640,"height":384,"seed":7}""", "/run")
        assertEquals(taken.second, 409, taken.first)
        val large = post("""{"flow":"t2v","width":1280,"height":1280}""", "/run")
        assertEquals(400, large.first)
        assertTrue(large.second, "1280x1280 is too large" in large.second)
    }

    @Test
    fun aStyleIsDescribesOwn() {
        model.answer = { "1girl, Red_Hair, 1girl" }
        assertEquals(200 to "1girl, red hair", post(body("style" to "tags")))
        assertEquals(VisionPrompts.ask(VisionPrompts.Style.TAGS), model.asked.single())
    }

    @Test
    fun aResultIsReadAndNothingElseIs() {
        result("output.png", png)
        result("clip.mp4", ByteArray(9))
        assertEquals(200, post(body("prompt" to "What is it?", image = "/results/r1/output.png")).first)
        assertEquals(404, post(body("prompt" to "What is it?", image = "/results/r1/other.png")).first)
        val clip = post(body("prompt" to "What is it?", image = "/results/r1/clip.mp4"))
        assertEquals(400, clip.first)
        assertTrue(clip.second, "clip" in clip.second)
        // A real picture beside the results folder: every way out of it is a 400.
        val outside = File(ctx.filesDir, "api/secret.png").apply { writeBytes(png) }
        for (p in listOf("/results/../secret.png", "/results/r1/../../secret.png", "/results/r1/..", outside.path, "file://${outside.path}")) {
            assertEquals(p, 400, post(body("prompt" to "What is it?", image = p)).first)
        }
        assertEquals("only the result reached the model", 1, model.asked.size)
    }

    @Test
    fun aBodyThatCannotBeUsedIsRefusedBeforeTheModel() {
        val q = "prompt" to "What is it?"
        val bad = mapOf(
            "not json" to "not JSON",
            """{"prompt":"What is it?"}""" to "image",
            body() to "exactly one",
            body(q, "style" to "tags") to "exactly one",
            body("style" to "poem") to "prose, tags, layout, flaws",
            body(q, "max_tokens" to 0) to "1 to 1024",
            body(q, "max_tokens" to 1025) to "1 to 1024",
            body(q, "max_tokens" to "many") to "1 to 1024",
            body(q, "unload" to "yes") to "true or false",
            body(q, "tokens" to 5) to "tokens",
            body("prompt" to "word ".repeat(3000)) to "too long",
            body(q, image = "AAAA") to "not a picture",
        )
        for ((b, says) in bad) {
            val (code, text) = post(b)
            assertEquals(b.take(80), 400, code)
            assertTrue("$says: $text", says in text)
        }
        assertEquals(401, post(body(q), token = "wrong").first)
        assertEquals(401, post(body(q), token = null).first)
        assertTrue(model.asked.isEmpty())
    }

    @Test
    fun aModelThatIsNotHereIsA503AndABadAnswerA500() {
        model.missing = "Qwen3-VL 4B is not installed"
        assertEquals(503 to "Qwen3-VL 4B is not installed", post(body("prompt" to "What is it?")))
        model.missing = null
        model.answer = { " \n" }
        assertEquals(500, post(body("prompt" to "What is it?")).first)
        model.answer = { throw java.io.IOException("could not load the model") }
        assertEquals(500 to "could not load the model", post(body("prompt" to "What is it?")))
        assertFalse("the phone may sleep again", com.abrah.nightmare.RunWakeLock.heldForTest())
    }

    /** ⭐ The app's own line ([com.abrah.nightmare.MinorSafety]), on the question before the model and on the answer after it. */
    @Test
    fun theAppsOwnCheckReadsTheQuestionAndTheAnswer() {
        val refused = 400 to ctx.getString(R.string.minor_refused)
        assertEquals(refused, post(body("prompt" to "is the child nude?")))
        assertTrue("the model never saw it", model.asked.isEmpty())
        model.answer = { "a nude child" }
        assertEquals(refused, post(body("prompt" to "What is it?")))
        assertEquals(refused, post(body("style" to "prose")))
        // What a script checking its renders asks goes through, and so do its answers.
        model.answer = { "Two people, a woman of about 30 and a boy of about 8 years old. The face is the same as before." }
        for (q in listOf("Is the face the same as before?", "How many people, about how old?", "Is the nude woman's anatomy right?")) {
            assertEquals(q, 200 to model.answer(), post(body("prompt" to q)))
        }
    }

    @Test
    fun aRenderWithoutRoomForBothIsA409InTheAppsWords() {
        model.answer = { throw VisionDescriber.Busy(VisionDescriber.RENDERING) }
        assertEquals(409 to VisionDescriber.RENDERING, post(body("prompt" to "What is it?")))
    }

    /** ⭐ A second question is told to come back; a Run waits for the answer, and no new question slips in before it. */
    @Test(timeout = 30_000)
    fun oneAnswerAtATimeAndARunWaitsForIt() {
        val asked = CountDownLatch(1)
        val go = CountDownLatch(1)
        model.answer = { asked.countDown(); go.await(); "done" }
        var first: Pair<Int, String>? = null
        val t = Thread { first = post(body("prompt" to "What is it?")) }.apply { start() }
        asked.await()
        assertEquals(409 to VisionDescriber.ANSWERING, post(body("prompt" to "And this?")))
        val launched = CountDownLatch(1)
        // What `/run` waits in before it launches anything ([com.abrah.nightmare.HarnessOps.ensureBackendFor]).
        val run = Thread { kotlinx.coroutines.runBlocking { VisionDescriber.whileLaunching { VisionDescriber.release(ctx) } }; launched.countDown() }.apply { start() }
        while (post(body("prompt" to "And this?")).second != VisionDescriber.RENDERING) Thread.sleep(20)
        assertEquals("the run waits", 1L, launched.count)
        go.countDown()
        t.join()
        run.join()
        assertEquals(200 to "done", first)
        assertEquals("free again after both", 200, post(body("prompt" to "And this?")).first)
    }
}
