package com.abrah.nightmare.agent

import com.abrah.nightmare.R
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicBoolean

/** ⭐ The Chat's web search: what each service is sent, what is read of its answer, and every way it fails. ⚠ [WebSearch.send] only ever meets a server of the test's own. */
@RunWith(RobolectricTestRunner::class)
class WebSearchTest {

    private var server: ServerSocket? = null

    @After fun end() { server?.close() }

    /** Answers every request with [serve], given the request's head; returns the address. */
    private fun serving(serve: (head: String, out: java.io.OutputStream) -> Unit): String {
        val s = ServerSocket(0, 16, java.net.InetAddress.getLoopbackAddress()).also { server = it }
        Thread {
            while (true) {
                val c = runCatching { s.accept() }.getOrNull() ?: break
                Thread {
                    runCatching {
                        c.use {
                            val r = it.getInputStream().bufferedReader()
                            val head = generateSequence { r.readLine()?.takeIf { l -> l.isNotEmpty() } }.joinToString("\n")
                            serve(head, it.getOutputStream())
                        }
                    }
                }.apply { isDaemon = true }.start()
            }
        }.apply { isDaemon = true }.start()
        return "http://127.0.0.1:${s.localPort}/search?q=red+fox"
    }

    private fun failure(block: () -> Unit): WebSearchError =
        try { block(); throw AssertionError("no failure") } catch (e: WebSearchError) { e }

    private fun get(url: String) = WebSearch.Call("GET", url, mapOf("X-Subscription-Token" to "k-secret"), service = "Brave Search")

    /** ⚠⚠ The key goes to the service alone: a redirect is an error, and where it points is never asked. */
    @Test
    fun aRedirectIsNotFollowed() {
        val heads = CopyOnWriteArrayList<String>()
        var there = ""
        there = serving { head, out ->
            heads += head.lineSequence().first()
            out.write("HTTP/1.1 302 Found\r\nLocation: ${there.substringBefore("/search")}/elsewhere\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
        }
        val e = failure { WebSearch.send(get(there)) }
        assertEquals("Brave Search answered HTTP 302", e.message)
        assertEquals(listOf("GET /search?q=red+fox HTTP/1.1"), heads.toList())
    }

    /** ⚠⚠ What the service writes stays out of the sentence, which goes to the model: it may quote the key and the search. */
    @Test
    fun aRefusalCarriesNoWordOfTheService() {
        for ((code, said) in listOf(401 to R.string.web_key_refused, 402 to R.string.web_limit, 429 to R.string.web_limit, 432 to R.string.web_limit, 500 to R.string.web_http)) {
            server?.close()
            val body = "bad key k-secret for 'red fox'"
            val e = failure { WebSearch.send(get(serving { _, out -> out.write("HTTP/1.1 $code No\r\nContent-Length: ${body.length}\r\nConnection: close\r\n\r\n$body".toByteArray()) })) }
            assertTrue("${e.message}", "HTTP $code" in e.message!!)
            assertEquals(said, e.said!!.text)
            for (w in listOf("k-secret", "fox", "127.0.0.1")) assertFalse("$w in ${e.message}", w in e.message!!)
        }
    }

    /** ⚠ One limit over all of it: each byte that came started a connection's own limit again. */
    @Test
    fun anAnswerThatDripsEndsAtTheLimit() {
        val url = serving { _, out ->
            out.write("HTTP/1.1 200 OK\r\nConnection: close\r\n\r\n".toByteArray())
            while (true) { out.write(' '.code); out.flush(); Thread.sleep(50) }
        }
        val t = System.nanoTime()
        val e = failure { WebSearch.send(get(url), limitMs = 1_000) }
        val ms = (System.nanoTime() - t) / 1_000_000
        assertEquals(R.string.web_slow, e.said!!.text)
        assertTrue("$ms ms", ms in 900..10_000)
    }

    /** ⭐ The chat's Stop ends it, and that is no failure to tell. */
    @Test
    fun stopEndsASearchThatHangs() {
        val asked = CountDownLatch(1)
        val url = serving { _, _ -> asked.countDown(); Thread.sleep(30_000) }
        val stop = AtomicBoolean()
        Thread { asked.await(); stop.set(true) }.apply { isDaemon = true }.start()
        val t = System.nanoTime()
        val e = failure { WebSearch.send(get(url)) { stop.get() } }
        assertNull(e.said)
        assertTrue("well before its ${WebSearch.LIMIT_MS} ms", (System.nanoTime() - t) / 1_000_000 < 10_000)
        assertNull("stopped before it began", failure { WebSearch.send(get(url)) { true } }.said)
    }

    /** ⚠ Nobody there: the kind of the failure, never the address, which has the search in it. */
    @Test
    fun anUnreachableServiceIsSaidWithoutTheAddress() {
        val url = serving { _, _ -> }
        server!!.close()
        val e = failure { WebSearch.send(get(url)) }
        assertEquals(R.string.web_unreachable, e.said!!.text)
        assertTrue(e.message!!, "ConnectException" in e.message!!)
        for (w in listOf("fox", "127.0.0.1")) assertFalse(e.message!!, w in e.message!!)
    }

    /** ⭐ An answer that does not read is an error with its reason; one that found nothing is no error. */
    @Test
    fun whatDoesNotReadIsNotNoResults() {
        for (p in WebSearch.WebProvider.entries) {
            for (body in listOf("<html>red fox</html>", "", "{}", """{"results":"red fox","web":"red fox","organic":"red fox"}""", """{"results":[{"a":1}],"web":{"results":[{"a":1}]},"organic":[{"a":1}]}""")) {
                val e = failure { WebSearch.search("red fox", p, "k") { body } }
                assertEquals("$p $body", R.string.web_unreadable, e.said!!.text)
                assertFalse(e.message!!, "fox" in e.message!!)
            }
            val none = """{"results":[],"web":{"results":[]},"organic":[]}"""
            assertTrue("$p", WebSearch.search("red fox", p, "k") { none }.hits.isEmpty())
        }
        assertTrue(WebSearch.search("x", WebSearch.WebProvider.BRAVE, "k") { """{"type":"search","query":{"original":"x"}}""" }.hits.isEmpty())
        assertTrue(WebSearch.search("x", WebSearch.WebProvider.SERPER, "k") { """{"searchParameters":{"q":"x"}}""" }.hits.isEmpty())
    }

    /** ⚠ An address goes to the model whole, so one without end is left out. */
    @Test
    fun aHitWithAnEndlessAddressIsLeftOut() {
        val body = """{"results":[{"title":"long","url":"https://a.b/${"x".repeat(5_000)}","content":"c"},{"title":"short","url":"https://a.b","content":"c"}]}"""
        assertEquals(listOf("short"), WebSearch.search("q", WebSearch.WebProvider.TAVILY, "k") { body }.hits.map { it.title })
    }

    /** ⚠ A connection quotes a header it refuses, key and all. */
    @Test
    fun aKeyThatCannotBeSentIsNotSent() {
        val e = failure { WebSearch.search("q", WebSearch.WebProvider.EXA, "exa-ab…yz") { throw AssertionError("sent") } }
        assertEquals(R.string.web_key_bad, e.said!!.text)
        assertFalse("exa-ab" in e.message!!)
    }

    @Test
    fun tavilySendsItsKeyAndParsesResults() {
        val calls = mutableListOf<WebSearch.Call>()
        val body = """{"results":[{"title":"Tavily hit","url":"https://example.com/a","content":"first snippet"}]}"""
        val r = WebSearch.search("cat breeds", WebSearch.WebProvider.TAVILY, "tvly-secret") { c -> calls += c; body }
        assertEquals("Tavily", r.provider)
        assertEquals(1, r.hits.size)
        assertEquals("first snippet", r.hits[0].snippet)
        val c = calls.single()
        assertEquals("POST", c.method)
        assertEquals("https://api.tavily.com/search", c.url)
        assertEquals("Bearer tvly-secret", c.headers["Authorization"])
        assertEquals("cat breeds", JSONObject(c.body!!).getString("query"))
    }

    @Test
    fun exaUsesItsOwnHeaderAndReadsTextOrHighlights() {
        val calls = mutableListOf<WebSearch.Call>()
        val body = """{"results":[{"title":"Exa hit","url":"https://example.com/b","text":"the page text"},{"title":"Second","url":"https://example.com/c","highlights":["one","two"]}]}"""
        val r = WebSearch.search("cat breeds", WebSearch.WebProvider.EXA, "exa-key") { c -> calls += c; body }
        assertEquals("the page text", r.hits[0].snippet)
        assertEquals("one two", r.hits[1].snippet)
        val c = calls.single()
        assertEquals("https://api.exa.ai/search", c.url)
        assertEquals("exa-key", c.headers["x-api-key"])
        assertEquals(8, JSONObject(c.body!!).getInt("numResults"))
    }

    @Test
    fun perplexityReadsItsSnippets() {
        val calls = mutableListOf<WebSearch.Call>()
        val body = """{"results":[{"title":"Perp hit","url":"https://example.com/d","snippet":"short"}]}"""
        val r = WebSearch.search("q", WebSearch.WebProvider.PERPLEXITY, "pplx-key") { c -> calls += c; body }
        assertEquals("short", r.hits.single().snippet)
        assertEquals("Bearer pplx-key", calls.single().headers["Authorization"])
        assertEquals("https://api.perplexity.ai/search", calls.single().url)
    }

    @Test
    fun braveIsAGetWithItsSubscriptionTokenAndHtmlDescriptions() {
        val calls = mutableListOf<WebSearch.Call>()
        val body = """{"web":{"results":[{"title":"Brave hit","url":"https://example.com/e","description":"a <strong>bold</strong> find"}]}}"""
        val r = WebSearch.search("cat breeds", WebSearch.WebProvider.BRAVE, "brave-key") { c -> calls += c; body }
        assertEquals("a bold find", r.hits.single().snippet)
        val c = calls.single()
        assertEquals("GET", c.method)
        assertTrue(c.url.startsWith("https://api.search.brave.com/res/v1/web/search?q=cat+breeds"))
        assertEquals("brave-key", c.headers["X-Subscription-Token"])
    }

    @Test
    fun serperReadsOrganicResults() {
        val calls = mutableListOf<WebSearch.Call>()
        val body = """{"organic":[{"title":"Serper hit","link":"https://example.com/f","snippet":"google snippet"}]}"""
        val r = WebSearch.search("q", WebSearch.WebProvider.SERPER, "serper-key") { c -> calls += c; body }
        assertEquals("Serper hit", r.hits.single().title)
        assertEquals("https://example.com/f", r.hits.single().url)
        assertEquals("serper-key", calls.single().headers["X-API-KEY"])
        assertEquals("https://google.serper.dev/search", calls.single().url)
    }

    @Test
    fun withoutAKeyNothingIsSent() {
        val e = failure { WebSearch.search("q", WebSearch.WebProvider.TAVILY, " ") { throw AssertionError("sent") } }
        assertEquals(R.string.web_no_key, e.said!!.text)
    }

    @Test
    fun theSystemPromptMentionsWebSearchOnlyWhenItIsOn() {
        assertTrue(AgentTools.systemPrompt(androidx.test.core.app.ApplicationProvider.getApplicationContext(), "English", webSearch = true).contains("web_search"))
        val off = AgentTools.systemPrompt(androidx.test.core.app.ApplicationProvider.getApplicationContext(), "English", webSearch = false)
        assertFalse(off.contains("web_search"))
        assertFalse(off.contains("search the internet"))
        assertEquals("the same but for the two sentences", off.lines().size + 1, AgentTools.systemPrompt(androidx.test.core.app.ApplicationProvider.getApplicationContext(), "English", webSearch = true).lines().size)
        assertEquals("off unless asked for", off, AgentTools.systemPrompt(androidx.test.core.app.ApplicationProvider.getApplicationContext(), "English"))
        fun names(t: org.json.JSONArray) = (0 until t.length()).map { t.getJSONObject(it).getJSONObject("function").getString("name") }
        assertEquals(names(AgentTools.toolList()) + "web_search", names(AgentTools.toolList(webSearch = true)))
    }

    @Test
    fun entitiesAreDecodedOnce() {
        assertEquals("a & b < c", WebSearch.unescape("a &amp; b &lt; c"))
        assertEquals("&#39;", WebSearch.unescape("&amp;#39;"))
        assertEquals("’", WebSearch.unescape("&#8217;"))
        assertEquals("\uD83D\uDE3A", WebSearch.unescape("&#x1F63A;"))
    }
}
