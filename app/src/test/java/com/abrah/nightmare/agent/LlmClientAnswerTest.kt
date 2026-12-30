package com.abrah.nightmare.agent

import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import org.json.JSONArray
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * ⭐ What the agent's client says when an address answers, but not as an OpenAI-compatible API (review round 2,
 * network-clients-3). ⚠ A bare [ServerSocket], as `ParallelFetchTest`; Robolectric for the real org.json.
 */
@RunWith(RobolectricTestRunner::class)
class LlmClientAnswerTest {
    private lateinit var server: ServerSocket

    /** The whole response after the status line's "HTTP/1.1 ", by the request's path. */
    @Volatile private var reply: (path: String, body: String) -> String = { _, _ -> "404 Not Found\r\nContent-Length: 0\r\n\r\n" }

    /** Each request as "METHOD path body". */
    private val seen = CopyOnWriteArrayList<String>()

    @Before fun up() {
        server = ServerSocket(0, 16, java.net.InetAddress.getLoopbackAddress())
        Thread {
            while (!server.isClosed) {
                val s = runCatching { server.accept() }.getOrNull() ?: break
                Thread { runCatching { serve(s) } }.start()
            }
        }.apply { isDaemon = true }.start()
    }

    @After fun down() = server.close()

    private fun serve(s: java.net.Socket) = s.use {
        val input = s.getInputStream()
        val reader = input.bufferedReader(Charsets.ISO_8859_1)
        val first = reader.readLine() ?: return
        var length = 0
        while (true) {
            val line = reader.readLine() ?: return
            if (line.isEmpty()) break
            if (line.startsWith("Content-Length:", ignoreCase = true)) length = line.substringAfter(':').trim().toInt()
        }
        val body = CharArray(length).also { var n = 0; while (n < length) { val r = reader.read(it, n, length - n); if (r < 0) break; n += r } }
        val path = first.split(' ')[1]
        seen += "${first.substringBefore(' ')} $path ${String(body)}"
        s.getOutputStream().apply {
            write(("HTTP/1.1 " + reply(path, String(body))).toByteArray(Charsets.UTF_8))
            flush()
        }
        Unit
    }

    private val base get() = "http://127.0.0.1:${server.localPort}/v1"

    private fun ok(json: String) = "200 OK\r\nContent-Type: application/json\r\nContent-Length: ${json.toByteArray().size}\r\nConnection: close\r\n\r\n$json"

    @Test fun aRedirectToHttpsNamesWhereItGoes() {
        reply = { _, _ -> "301 Moved Permanently\r\nLocation: https://my-host/v1/models\r\nContent-Length: 0\r\nConnection: close\r\n\r\n" }
        val e = runCatching { LlmClient(base, "", "m").models() }.exceptionOrNull()
        assertTrue("$e", e is LlmError)
        assertEquals("the address redirects to https://my-host/v1/models: use that address", e?.message)
    }

    /** ⚠ Review round 2, network-clients-3: a 3xx with no Location does not say "redirects to null". */
    @Test fun aRedirectWithNoLocationSaysItsCode() {
        reply = { _, _ -> "300 Multiple Choices\r\nContent-Length: 0\r\nConnection: close\r\n\r\n" }
        val e = runCatching { LlmClient(base, "", "m").models() }.exceptionOrNull()
        assertTrue("$e", e is LlmError)
        assertEquals("HTTP 300 from the address", e?.message)
    }

    @Test fun anHtmlPageIsNotAnOpenAiAnswer() {
        val page = "<!doctype html><html><head><title>Open WebUI</title></head></html>"
        reply = { _, _ -> "200 OK\r\nContent-Type: text/html\r\nContent-Length: ${page.length}\r\nConnection: close\r\n\r\n$page" }
        for (call in listOf<() -> Any>({ LlmClient(base, "", "m").models() }, { LlmClient(base, "", "m").complete(JSONArray(), JSONArray()) })) {
            val e = runCatching { call() }.exceptionOrNull()
            assertTrue("$e", e is LlmError)
            assertTrue("${e?.message}", e?.message.orEmpty().startsWith("the address did not answer as an OpenAI-compatible API: <!doctype html>"))
        }
    }

    /** ⭐ The chat shows these in the person's language ([Said]); the English one is the sentence the tests and the log read. */
    @Test fun whatWentWrongIsSaidInThePersonsLanguage() {
        val app = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>()
        fun len(head: String, body: String = "") = "$head\r\nContent-Length: ${body.length}\r\nConnection: close\r\n\r\n$body"
        fun failed(address: String = base, key: String = "") =
            runCatching { LlmClient(address, key, "m").complete(JSONArray(), JSONArray()) }.exceptionOrNull() as LlmError
        val cases = listOf(
            len("301 Moved Permanently\r\nLocation: https://my-host/v1"), len("300 Multiple Choices"), len("200 OK", "<html>"), len("200 OK", "{}"),
            len("200 OK", """{"choices":[{}]}"""),
        ).map { r -> reply = { _, _ -> r }; failed() } + failed(key = "sk…") + failed(address = "nowhere")
        for (e in cases) assertEquals(e.message, e.said?.let { app.getString(it.text, *it.args) })
        assertEquals("each its own sentence", cases.size, cases.map { it.said!!.text }.toSet().size)
        org.robolectric.RuntimeEnvironment.setQualifiers("+ru")
        assertEquals("ответ адреса: HTTP 300", cases[1].said!!.let { app.getString(it.text, *it.args) })
    }

    @Test fun aRealAnswerStillReads() {
        reply = { _, _ -> ok("""{"data":[{"id":"b"},{"id":"a"}]}""") }
        assertEquals(listOf("a", "b"), LlmClient(base, "", "m").models())
    }

    private fun listed(id: String, completion: String, maxOut: Int, reasoning: Boolean = false) = org.json.JSONObject()
        .put("id", id).put("context_length", 262_144)
        .put("pricing", org.json.JSONObject().put("prompt", "0.000001").put("completion", completion))
        .put("top_provider", org.json.JSONObject().put("max_completion_tokens", maxOut))
        .put("supported_parameters", JSONArray().put("tools").put("max_tokens").apply { if (reasoning) put("reasoning") })

    /**
     * ⭐ Review round 2, network-clients-6: OpenRouter's budget probe asks the cheapest model that a key with no credits
     * still cannot afford, one that does not reason, not the first (newest) in the list.
     */
    @Test fun theBudgetProbeAsksTheCheapestModelThatIsStillRefused() {
        val data = JSONArray()
            .put(listed("frontier/pro-thinking", "0.00006", 128_000, reasoning = true))
            .put(listed("tiny/cheap", "0.0000001", 32_768))
            .put(listed("mid/chat-thinking", "0.000010", 64_000, reasoning = true))
            .put(listed("mid/chat", "0.000015", 64_000))
        reply = { path, _ ->
            if (path.endsWith("/models")) ok(org.json.JSONObject().put("data", data).toString())
            else {
                val err = """{"error":{"message":"This request requires more credits, or fewer max_tokens. You requested up to 64000 tokens, but can only afford 1373."}}"""
                "402 Payment Required\r\nContent-Type: application/json\r\nContent-Length: ${err.length}\r\nConnection: close\r\n\r\n$err"
            }
        }
        LlmClient(base, "k", "", capReply = true).models(chatOnly = true)
        val probe = seen.single { it.startsWith("POST ") }
        // ⚠ Parsed: org.json writes a slash as "\/".
        assertEquals(probe, "mid/chat", org.json.JSONObject(probe.substringAfter(' ').substringAfter(' ')).getString("model"))
    }

    @Test fun noModelThatIsStillRefusedMeansNoProbe() {
        assertEquals(null, LlmClient.probeModel(listOf(listed("tiny/cheap", "0.0000001", 32_768), listed("short/out", "0.00006", 8_000))))
    }

    /** ⭐ Review round 3: a key a header cannot carry is said as such, before anything is sent, and never quoted. */
    @Test fun aKeyAHeaderCannotCarryIsNeverQuoted() {
        for (key in listOf("sk-secret\nrest", "sk-secret…rest")) {
            val client = LlmClient(base, key, "m")
            for (call in listOf<() -> Any>({ client.models() }, { client.complete(JSONArray(), JSONArray()) })) {
                val e = runCatching { call() }.exceptionOrNull()
                assertTrue("$e", e is LlmError)
                assertEquals(LlmClient.BAD_KEY, e?.message)
            }
        }
        assertTrue("nothing was sent", seen.isEmpty())
        assertTrue(LlmClient.keyReads("sk-or-v1-0a_B.c") && LlmClient.keyReads("my own server's key") && LlmClient.keyReads(""))
    }

    /**
     * ⭐ Review round 3: Stop ends a request the model has not answered; it was waited for up to 180 s.
     * ⚠ The JDK's connection may ask once more when it is cut before the reply is read (`HungBackend`), so every
     * connection after the first is closed at once.
     */
    @Test(timeout = 60_000) fun aStopEndsARequestThatHasNoAnswerYet() {
        val held = CopyOnWriteArrayList<java.net.Socket>()
        val asked = java.util.concurrent.CountDownLatch(1)
        ServerSocket(0, 16, java.net.InetAddress.getLoopbackAddress()).use { silent ->
            Thread {
                while (true) {
                    val s = runCatching { silent.accept() }.getOrNull() ?: break
                    if (held.isNotEmpty()) { s.close(); continue }
                    held += s
                    runCatching { s.getInputStream().read() }
                    asked.countDown()
                }
            }.apply { isDaemon = true }.start()
            var stop = false
            val client = LlmClient("http://127.0.0.1:${silent.localPort}/v1", "", "m", stopped = { stop })
            val ended = java.util.concurrent.CompletableFuture<Throwable?>()
            Thread { ended.complete(runCatching { client.complete(JSONArray(), JSONArray()) }.exceptionOrNull()) }
                .apply { isDaemon = true }.start()
            assertTrue(asked.await(20, java.util.concurrent.TimeUnit.SECONDS))
            Thread.sleep(200)
            stop = true
            client.abort()
            val e = ended.get(20, java.util.concurrent.TimeUnit.SECONDS)
            assertTrue("$e", e is LlmError)
            assertEquals(LlmClient.STOPPED, e?.message)
        }
        held.forEach { runCatching { it.close() } }
    }

    @Test fun aStoppedChatSendsNothingMore() {
        val e = runCatching { LlmClient(base, "", "m", stopped = { true }).complete(JSONArray(), JSONArray()) }.exceptionOrNull()
        assertEquals(LlmClient.STOPPED, e?.message)
        assertTrue(seen.isEmpty())
    }

    /** What [e] says in English, from its string: the two must be one sentence. */
    private fun inEnglish(e: Throwable?): String? = (e as? LlmError)?.said?.let {
        androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>().getString(it.text, *it.args)
    }

    /** ⭐ A server that is still writing was reached: "could not reach" sent the person to the Wi-Fi. */
    @Test fun aSlowAnswerIsNotAnAddressThatCannotBeReached() {
        reply = { _, _ -> Thread.sleep(1_500); ok("{}") }
        val slow = runCatching { LlmClient(base, "", "m", answerMs = 200).complete(JSONArray(), JSONArray()) }.exceptionOrNull()
        assertEquals("reached $base, but no answer came in 1 min. Try a smaller model", slow?.message)
        assertEquals(slow?.message, inEnglish(slow))
        // The control: nobody listens there.
        val gone = ServerSocket(0, 1, java.net.InetAddress.getLoopbackAddress()).use { "http://127.0.0.1:${it.localPort}/v1" }
        val e = runCatching { LlmClient(gone, "", "m", answerMs = 200).complete(JSONArray(), JSONArray()) }.exceptionOrNull()
        assertTrue("$e", e?.message.orEmpty().startsWith("could not reach $gone"))
    }

    /** ⭐ An address typed without "http://" gets it; one on the internet gets "https://", as the key goes with it. */
    @Test fun anAddressGetsItsScheme() {
        for ((typed, whole) in listOf(
            "192.168.1.20:8080/v1" to "http://192.168.1.20:8080/v1",
            " localhost:1234/v1 " to "http://localhost:1234/v1",
            "my-pc:8080/v1" to "http://my-pc:8080/v1",
            "my-pc.local/v1" to "http://my-pc.local/v1",
            "100.100.1.2/v1" to "http://100.100.1.2/v1",
            "127.0.0.1:1234/v1" to "http://127.0.0.1:1234/v1",
            "10.0.0.5/v1" to "http://10.0.0.5/v1",
            "[::1]:8080/v1" to "http://[::1]:8080/v1",
            "[fe80::1]:8080/v1" to "http://[fe80::1]:8080/v1",
            "[fd12:3456::1]/v1" to "http://[fd12:3456::1]/v1",
            "api.mistral.ai/v1" to "https://api.mistral.ai/v1",
            // ⚠⚠ An address in numbers on the internet: the key went there in the clear.
            "203.0.113.5:8000/v1" to "https://203.0.113.5:8000/v1",
            "100.200.1.2/v1" to "https://100.200.1.2/v1",
            "172.32.0.1/v1" to "https://172.32.0.1/v1",
            "[2001:db8::1]:8080/v1" to "https://[2001:db8::1]:8080/v1",
            "http://api.example.com/v1" to "http://api.example.com/v1",
            "https://192.168.1.20/v1" to "https://192.168.1.20/v1",
            "" to "",
        )) assertEquals(typed, whole, AgentConfig.addressOf(Provider.CUSTOM, typed))
        assertEquals(Provider.OPENAI.baseUrl, AgentConfig.addressOf(Provider.OPENAI, "192.168.1.20"))
    }
}
