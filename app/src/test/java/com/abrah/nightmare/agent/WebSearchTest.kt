package com.abrah.nightmare.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.json.JSONObject
import java.io.IOException
import java.util.Base64

/**
 * ⭐ Web search for the chat: engine choice, both HTML parsers and the fallback, on fixtures shaped
 * like the pages measured 2026-12 (Bing `<li class="b_algo">`, 360 `<div data-pcurl=…>`).
 */
class WebSearchTest {

    private val bing = """
        <ol id="b_results">
        <li class="b_algo" data-id iid=SERP.1><link rel="stylesheet" href="/rp/a.css"/><div class="b_tpcn"><a class="tilk" href="https://www.python.org/">python.org</a></div><div class="b_algoheader"><a href="https://www.python.org/" h="ID=SERP,1.2"><h2>Welcome to <strong>Python</strong>.org</h2></a></div><div class="b_caption"><p class="b_lineclamp3">Experienced programmers in any other language can pick up Python very quickly &amp; easily.</p></div></li>
        <li class="b_algo" data-id iid=SERP.2><h2><a href="https://docs.python.org/3/library/asyncio.html">asyncio — Asynchronous I/O</a></h2><div class="b_caption"><p>asyncio is a library to write concurrent code.</p></div></li>
        <li class="b_algo" data-id iid=SERP.3><div class="b_tpcn"><a href="https://www.bing.com/ck/a?!&amp;&amp;p=abc&amp;u=a1${b64("https://example.com/redirected?a=1&b=2")}&amp;ntb=1">site</a></div><h2><a href="https://www.bing.com/ck/a?!&amp;&amp;p=abc&amp;u=a1${b64("https://example.com/redirected?a=1&b=2")}&amp;ntb=1">Redirected hit</a></h2><p>Its link is a Bing redirect.</p></li>
        </ol>
    """.trimIndent()

    private val so = """
        <div id="results">
        <div data-pcurl="https://post.smzdm.com/p/apm97r90/" class="g-card res-list" ><a class=alink href="https://m.so.com/jump?u=x"><h3 class="res-title"> 猫咪<em>品种</em>大全  </h3></a><div class="res-con"><div class="summary sumext-line-3"> <b>家猫品种(纯种)</b>。美国短毛猫 &amp; more </div></div></div>
        <div class="g-card res-list og" data-pcurl="https://ai.so.com/search?search=x"><h3>AI answer</h3><div class="summary">skip me</div></div>
        <div data-pcurl="https://www.bagong.cn/cat/" class="g-card res-list"><h3>猫咪品种大全 品种介绍、性格与图片</h3><div class="summary">收录52 个猫咪品种</div></div>
        </div>
    """.trimIndent()

    private fun b64(s: String): String = Base64.getUrlEncoder().withoutPadding().encodeToString(s.toByteArray())

    @Test
    fun chineseQueriesStartWith360AndOthersWithBing() {
        assertEquals(WebSearch.Engine.SO, WebSearch.engineFor("猫品种有哪些"))
        assertEquals(WebSearch.Engine.BING, WebSearch.engineFor("python asyncio tutorial"))
        assertTrue(WebSearch.hasCjk("布偶猫 性格"))
        assertFalse(WebSearch.hasCjk("cat breeds"))
    }

    @Test
    fun bingResultsKeepTitleLinkAndSnippet() {
        val hits = WebSearch.parseBing(bing)
        assertEquals(3, hits.size)
        assertEquals("Welcome to Python.org", hits[0].title)
        assertEquals("https://www.python.org/", hits[0].url)
        assertEquals("Experienced programmers in any other language can pick up Python very quickly & easily.", hits[0].snippet)
        assertEquals("asyncio — Asynchronous I/O", hits[1].title)
        assertEquals("https://docs.python.org/3/library/asyncio.html", hits[1].url)
    }

    @Test
    fun aBingRedirectLinkIsUnwrapped() {
        val hit = WebSearch.parseBing(bing).last()
        assertEquals("Redirected hit", hit.title)
        assertEquals("https://example.com/redirected?a=1&b=2", hit.url)
    }

    @Test
    fun soResultsUseTheRealAddressAndSkipTheAiCard() {
        val hits = WebSearch.parseSo(so)
        assertEquals(2, hits.size)
        assertEquals("猫咪品种大全", hits[0].title)
        assertEquals("https://post.smzdm.com/p/apm97r90/", hits[0].url)
        assertTrue(hits[0].snippet.contains("美国短毛猫 & more"))
        assertEquals("https://www.bagong.cn/cat/", hits[1].url)
    }

    @Test
    fun aChineseQueryFallsBackToBingWhen360HasNoResults() {
        val asked = mutableListOf<String>()
        val (engine, hits) = WebSearch.search("猫 品种") { c ->
            asked += c.url
            if (c.url.contains("so.com")) "<html>empty</html>" else bing
        }
        assertEquals("Bing", engine)
        assertEquals(3, hits.size)
        assertEquals(2, asked.size)
    }

    @Test
    fun aLatinQueryFallsBackTo360WhenBingFails() {
        val (engine, hits) = WebSearch.search("cat breeds") { c ->
            if (c.url.contains("bing.com")) throw IOException("the search engine answered HTTP 503") else so
        }
        assertEquals("360 Search", engine)
        assertEquals(2, hits.size)
    }

    @Test
    fun bothEnginesFailingSaysSo() {
        try {
            WebSearch.search("anything") { throw IOException("no network") }
            throw AssertionError("expected IOException")
        } catch (e: IOException) {
            assertTrue(e.message!!.contains("no network"))
        }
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
    fun aPaidProviderWithoutAKeySaysSoAndSendsNothing() {
        var sent = 0
        try {
            WebSearch.search("q", WebSearch.WebProvider.TAVILY, "") { sent++; "{}" }
            throw AssertionError("expected IOException")
        } catch (e: IOException) {
            assertTrue(e.message!!.contains("no API key is saved for Tavily"))
        }
        assertEquals(0, sent)
    }

    @Test
    fun theSystemPromptMentionsWebSearchOnlyWhenItIsOn() {
        assertTrue(AgentTools.systemPrompt("English", webSearch = true).contains("web_search"))
        val off = AgentTools.systemPrompt("English", webSearch = false)
        assertFalse(off.contains("web_search"))
        assertFalse(off.contains("search the internet"))
    }

    @Test
    fun entitiesAreDecodedOnce() {
        assertEquals("a & b < c", WebSearch.unescape("a &amp; b &lt; c"))
        assertEquals("&#39;", WebSearch.unescape("&amp;#39;"))
        assertEquals("’", WebSearch.unescape("&#8217;"))
        assertEquals("\uD83D\uDE3A", WebSearch.unescape("&#x1F63A;"))
    }
}
