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

    @Test fun anHtmlPageIsNotAnOpenAiAnswer() {
        val page = "<!doctype html><html><head><title>Open WebUI</title></head></html>"
        reply = { _, _ -> "200 OK\r\nContent-Type: text/html\r\nContent-Length: ${page.length}\r\nConnection: close\r\n\r\n$page" }
        for (call in listOf<() -> Any>({ LlmClient(base, "", "m").models() }, { LlmClient(base, "", "m").complete(JSONArray(), JSONArray()) })) {
            val e = runCatching { call() }.exceptionOrNull()
            assertTrue("$e", e is LlmError)
            assertTrue("${e?.message}", e?.message.orEmpty().startsWith("the address did not answer as an OpenAI-compatible API: <!doctype html>"))
        }
    }

    @Test fun aRealAnswerStillReads() {
        reply = { _, _ -> ok("""{"data":[{"id":"b"},{"id":"a"}]}""") }
        assertEquals(listOf("a", "b"), LlmClient(base, "", "m").models())
    }
}
