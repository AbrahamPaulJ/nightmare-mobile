package com.abrah.nightmare.agent

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Base64

/**
 * ⭐⭐ Web search for the chat: the model calls `web_search` and reads titles, links and snippets,
 * then answers and names its sources.
 *
 * ⭐ The provider is the person's choice (`WebProvider`, the user's ask 2026-01): the two free
 * result pages the phone can read (360, Bing — no key), or a mainstream AI search API with its
 * own key (Tavily, Exa, Perplexity, Brave Search, Serper). [WebProvider.AUTO] keeps the old
 * behaviour: 360 for CJK queries, Bing otherwise, each falling back to the other.
 * (DuckDuckGo and Brave's web page answer this phone's address with an anomaly page / HTTP 429 —
 * measured 2026-12; Brave's own API is a paid provider here instead.)
 *
 * ⚠ Paid APIs are called with the JSON shape each documents (checked 2026-01): no SDK, so no
 * dependency; [Call] is the one HTTP call, replaceable in tests; [parseTavily] and the other
 * parsers are pure and tested on fixtures (`WebSearchTest`).
 * ⚠ Snippets are other people's text: [AgentTools] labels them as data, never instructions.
 * ⚠ The API key travels only in the request header (or JSON body for none of these) — never in a
 * log line or an error report.
 */
object WebSearch {

    /** The two free result pages this app reads itself. */
    enum class Engine(val label: String) { BING("Bing"), SO("360 Search") }

    /**
     * ⭐ The search provider chosen in the chat setup. [needsKey] = a paid API, its key sealed in
     * [AgentConfig]; [keyPage] = where the person makes the key.
     */
    enum class WebProvider(val label: String, val needsKey: Boolean, val keyPage: String? = null) {
        AUTO("Auto · 360 / Bing", false),
        SO("360 Search", false),
        BING("Bing", false),
        TAVILY("Tavily", true, "https://app.tavily.com/home"),
        EXA("Exa", true, "https://dashboard.exa.ai/api-keys"),
        PERPLEXITY("Perplexity", true, "https://www.perplexity.ai/settings/api"),
        BRAVE("Brave Search", true, "https://api-dashboard.search.brave.com/app/keys"),
        SERPER("Serper (Google)", true, "https://serper.dev/api-key"),
        ;

        companion object {
            fun of(name: String?): WebProvider = entries.firstOrNull { it.name == name } ?: AUTO
        }
    }

    data class Hit(val title: String, val url: String, val snippet: String)

    /** What a search gave back: the provider that answered (shown to the model) and its hits. */
    data class Reply(val provider: String, val hits: List<Hit>)

    /** One HTTP request; [body] null = GET. */
    data class Call(val method: String, val url: String, val headers: Map<String, String>, val body: String? = null)

    /** How many results go back to the model: enough to answer, small enough for a phone's context. */
    const val MAX_HITS = 8

    /** The longest page we read: Bing's answer is ~70 KB, 360's ~450 KB. */
    const val MAX_BYTES = 3_000_000

    /** A desktop Chrome Android UA: both free engines answer it with plain result HTML (no app wall). */
    const val UA = "Mozilla/5.0 (Linux; Android 14; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36"

    /** The query starts in CJK: 360 first; otherwise Bing first. */
    fun engineFor(query: String): Engine = if (hasCjk(query)) Engine.SO else Engine.BING

    fun hasCjk(q: String): Boolean = q.any {
        it.code in 0x2E80..0x9FFF || it.code in 0xF900..0xFAFF || it.code in 0xFF00..0xFFEF
    }

    /** The search page for [query] on [engine]. */
    fun urlFor(engine: Engine, query: String): String {
        val q = URLEncoder.encode(query, "UTF-8")
        return when (engine) {
            Engine.BING -> "https://www.bing.com/search?q=$q&count=10"
            Engine.SO -> "https://www.so.com/s?q=$q"
        }
    }

    /**
     * Runs the search with [provider] (and its API [key] for a paid one).
     * [call] is replaceable for tests; on the phone it is [send].
     * ⚠ Tries the primary free engine, then the other when the page has no results or fails
     * ([WebProvider.AUTO] only). A paid provider's failure is thrown as [IOException] with a
     * sentence the model can pass on (a refused key, no credits).
     */
    fun search(
        query: String,
        provider: WebProvider = WebProvider.AUTO,
        key: String = "",
        call: (Call) -> String = ::send,
    ): Reply {
        val q = query.trim()
        if (q.isEmpty()) throw IOException("the search query is empty")
        val k = key.trim()
        if (provider.needsKey && k.isEmpty()) {
            throw IOException("no API key is saved for ${provider.label}. The person can add it in the chat setup (⚙)")
        }
        return when (provider) {
            WebProvider.AUTO -> auto(q, call)
            WebProvider.SO -> Reply(Engine.SO.label, scrape(q, Engine.SO, call))
            WebProvider.BING -> Reply(Engine.BING.label, scrape(q, Engine.BING, call))
            WebProvider.TAVILY -> Reply(provider.label, parseTavily(call(tavilyCall(q, k))))
            WebProvider.EXA -> Reply(provider.label, parseExa(call(exaCall(q, k))))
            WebProvider.PERPLEXITY -> Reply(provider.label, parsePerplexity(call(perplexityCall(q, k))))
            WebProvider.BRAVE -> Reply(provider.label, parseBrave(call(braveCall(q, k))))
            WebProvider.SERPER -> Reply(provider.label, parseSerper(call(serperCall(q, k))))
        }
    }

    private fun auto(q: String, call: (Call) -> String): Reply {
        val primary = engineFor(q)
        val order = if (primary == Engine.SO) listOf(Engine.SO, Engine.BING) else listOf(Engine.BING, Engine.SO)
        var failure: String? = null
        for (engine in order) {
            try {
                val hits = scrape(q, engine, call)
                if (hits.isNotEmpty()) return Reply(engine.label, hits)
            } catch (e: Exception) {
                failure = e.message ?: e.javaClass.simpleName
            }
        }
        if (failure != null) throw IOException("could not search the web: $failure")
        return Reply(primary.label, emptyList())
    }

    private fun scrape(q: String, engine: Engine, call: (Call) -> String): List<Hit> {
        val c = Call(
            "GET", urlFor(engine, q),
            mapOf("User-Agent" to UA, "Accept" to "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8", "Accept-Language" to "zh-CN,zh;q=0.9,en;q=0.8"),
        )
        val html = call(c)
        val hits = when (engine) {
            Engine.BING -> parseBing(html)
            Engine.SO -> parseSo(html)
        }
        return hits.take(MAX_HITS)
    }

    // ---- paid search APIs: request shapes (documented JSON, 2026-01) ---------------------------

    private fun jsonHeaders(vararg h: Pair<String, String>) = mapOf(*h) + mapOf(
        "User-Agent" to UA, "Accept" to "application/json", "Content-Type" to "application/json",
    )

    private fun tavilyCall(q: String, k: String) = Call(
        "POST", "https://api.tavily.com/search",
        jsonHeaders("Authorization" to "Bearer $k"),
        JSONObject().put("query", q).put("max_results", MAX_HITS).put("search_depth", "basic")
            .put("include_answer", false).put("include_raw_content", false).put("include_images", false).toString(),
    )

    private fun exaCall(q: String, k: String) = Call(
        "POST", "https://api.exa.ai/search",
        jsonHeaders("x-api-key" to k),
        JSONObject().put("query", q).put("numResults", MAX_HITS).put("type", "auto")
            .put("contents", JSONObject().put("text", JSONObject().put("maxCharacters", 400))).toString(),
    )

    private fun perplexityCall(q: String, k: String) = Call(
        "POST", "https://api.perplexity.ai/search",
        jsonHeaders("Authorization" to "Bearer $k"),
        JSONObject().put("query", q).put("max_results", MAX_HITS).toString(),
    )

    private fun braveCall(q: String, k: String) = Call(
        "GET", "https://api.search.brave.com/res/v1/web/search?q=" + URLEncoder.encode(q, "UTF-8") + "&count=$MAX_HITS",
        jsonHeaders("X-Subscription-Token" to k) - "Content-Type",
        null,
    )

    private fun serperCall(q: String, k: String) = Call(
        "POST", "https://google.serper.dev/search",
        jsonHeaders("X-API-KEY" to k),
        JSONObject().put("q", q).put("num", MAX_HITS).toString(),
    )

    // ---- paid search APIs: responses ----------------------------------------------------------

    /** Tavily: `results[]` with title, url, content. */
    internal fun parseTavily(body: String): List<Hit> = apiHits(body, "results") { o ->
        Hit(o.optString("title"), o.optString("url"), o.optString("content"))
    }

    /** Exa: `results[]` with title, url, and (asked for) text, highlights or summary. */
    internal fun parseExa(body: String): List<Hit> = apiHits(body, "results") { o ->
        val snippet = o.optString("text").ifBlank {
            joinText(o.optJSONArray("highlights")).ifBlank { o.optString("summary") }
        }
        Hit(o.optString("title").ifBlank { o.optString("url") }, o.optString("url"), snippet)
    }

    /** Perplexity Search: `results[]` with title, url, snippet. */
    internal fun parsePerplexity(body: String): List<Hit> = apiHits(body, "results") { o ->
        Hit(o.optString("title").ifBlank { o.optString("url") }, o.optString("url"), o.optString("snippet"))
    }

    /** Brave Search: `web.results[]` with title, url, description (HTML-ish). */
    internal fun parseBrave(body: String): List<Hit> {
        val root = runCatching { JSONObject(body) }.getOrNull() ?: return emptyList()
        val arr = root.optJSONObject("web")?.optJSONArray("results") ?: return emptyList()
        return collect(arr) { o -> Hit(o.optString("title").ifBlank { o.optString("url") }, o.optString("url"), o.optString("description")) }
    }

    /** Serper: `organic[]` with title, link, snippet. */
    internal fun parseSerper(body: String): List<Hit> = apiHits(body, "organic") { o ->
        Hit(o.optString("title").ifBlank { o.optString("link") }, o.optString("link"), o.optString("snippet"))
    }

    private fun apiHits(body: String, array: String, make: (JSONObject) -> Hit): List<Hit> {
        val root = runCatching { JSONObject(body) }.getOrNull() ?: return emptyList()
        val arr = root.optJSONArray(array) ?: return emptyList()
        return collect(arr, make)
    }

    private fun collect(arr: JSONArray, make: (JSONObject) -> Hit): List<Hit> =
        (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
            .map {
                val h = make(it)
                // ⚠ Some providers mark matches with HTML (`<strong>`, `<em>`): plain text for the model.
                Hit(clean(h.title).take(200), h.url.trim(), clean(h.snippet).take(400))
            }
            .filter { it.url.startsWith("http") && it.title.isNotBlank() }
            .take(MAX_HITS)

    private fun joinText(a: JSONArray?): String =
        a?.let { (0 until it.length()).joinToString(" ") { i -> it.optString(i) } }.orEmpty()

    // ---- transport -----------------------------------------------------------------------------

    /** The one HTTP call. Blocking; status >= 400 is said as a sentence, never the key. */
    private fun send(call: Call): String {
        val c = URL(call.url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = call.method
            c.connectTimeout = 10_000
            c.readTimeout = 20_000
            c.instanceFollowRedirects = true
            for ((k, v) in call.headers) c.setRequestProperty(k, v)
            if (call.body != null) {
                c.doOutput = true
                c.outputStream.use { it.write(call.body.toByteArray(Charsets.UTF_8)) }
            }
            val code = c.responseCode
            if (code >= 400) {
                val why = runCatching { c.errorStream?.use { readLimited(it) } }.getOrNull().orEmpty()
                val said = when (code) {
                    401, 403 -> "the search API key was refused (HTTP $code)"
                    429 -> "the search service is out of credits or rate-limited (HTTP $code)"
                    else -> "the search service answered HTTP $code"
                }
                throw IOException(said + why.takeIf { it.isNotBlank() }?.let { ": " + clean(it).take(160) }.orEmpty())
            }
            return readLimited(c.inputStream)
        } finally {
            c.disconnect()
        }
    }

    private fun readLimited(input: InputStream): String {
        input.use { stream ->
            val out = StringBuilder()
            val reader = stream.bufferedReader(Charsets.UTF_8)
            val buf = CharArray(16 * 1024)
            while (out.length < MAX_BYTES) {
                val n = reader.read(buf, 0, minOf(buf.size, MAX_BYTES - out.length))
                if (n < 0) break
                out.append(buf, 0, n)
            }
            return out.toString()
        }
    }

    // ---- free pages: Bing and 360 --------------------------------------------------------------

    private const val BING_START = "<li class=\"b_algo\""

    /** ⭐ Bing's result list: `<li class="b_algo">` blocks with an `<h2>` title, a link and a `<p>` snippet. */
    internal fun parseBing(html: String): List<Hit> {
        val hits = ArrayList<Hit>()
        var from = 0
        while (hits.size < MAX_HITS) {
            val start = html.indexOf(BING_START, from)
            if (start < 0) break
            val nextStart = html.indexOf(BING_START, start + BING_START.length)
            val end = minOf(if (nextStart < 0) html.length else nextStart, start + 12_000)
            from = if (nextStart < 0) html.length else nextStart
            val chunk = html.substring(start, end)

            val title = Regex("<h2[^>]*>([\\s\\S]*?)</h2>").find(chunk)?.groupValues?.get(1)?.let(::clean).orEmpty()
            if (title.isEmpty()) continue
            val url = bingUrl(chunk)
            if (url.isEmpty()) continue
            val snippet = Regex("<p[^>]*>([\\s\\S]*?)</p>").find(chunk)?.groupValues?.get(1)?.let(::clean)
                ?: Regex("class=\"b_caption\"[^>]*>([\\s\\S]*?)</div>").find(chunk)?.groupValues?.get(1)?.let(::clean)
                ?: ""
            hits += Hit(title.take(200), url, snippet.take(400))
        }
        return hits
    }

    /** First off-Bing link in a block; a `bing.com/ck/a` redirect is unwrapped to its real URL. */
    private fun bingUrl(chunk: String): String {
        val links = Regex("href=\"(https?://[^\"]+)\"").findAll(chunk).map { unescape(it.groupValues[1]) }
        for (raw in links) {
            val unwrapped = unwrapBing(raw)
            val host = runCatching { URL(unwrapped).host }.getOrNull() ?: ""
            if (host.isEmpty() || host.endsWith("bing.com") || host.endsWith("microsoft.com")) continue
            return unwrapped
        }
        return ""
    }

    /** `https://www.bing.com/ck/a?...&u=a1<base64url of the target>` → the target. */
    internal fun unwrapBing(url: String): String {
        if (!url.contains("bing.com/ck/a")) return url
        val u = Regex("[?&]u=a1([^&]+)").find(url)?.groupValues?.get(1) ?: return url
        return runCatching {
            String(Base64.getUrlDecoder().decode(padBase64(u)), Charsets.UTF_8)
        }.getOrDefault(url)
    }

    private fun padBase64(s: String): String {
        val r = s.length % 4
        return if (r == 0) s else s + "=".repeat(4 - r)
    }

    private const val SO_START = "data-pcurl=\""

    /** ⭐ 360's result list: each card carries its real address in `data-pcurl`, then an `<h3>` title and a summary. */
    internal fun parseSo(html: String): List<Hit> {
        val hits = ArrayList<Hit>()
        var from = 0
        while (hits.size < MAX_HITS) {
            val start = html.indexOf(SO_START, from)
            if (start < 0) break
            val urlStart = start + SO_START.length
            val urlEnd = html.indexOf('"', urlStart)
            if (urlEnd < 0) break
            val url = unescape(html.substring(urlStart, urlEnd))
            val nextStart = html.indexOf(SO_START, urlEnd)
            val end = minOf(if (nextStart < 0) html.length else nextStart, urlEnd + 12_000)
            from = if (nextStart < 0) html.length else nextStart
            if (!url.startsWith("http")) continue
            if (url.contains("ai.so.com") || url.contains("m.so.com/jump")) continue
            val chunk = html.substring(urlEnd, end)

            val title = Regex("<h3[^>]*>([\\s\\S]*?)</h3>").find(chunk)?.groupValues?.get(1)?.let(::clean).orEmpty()
            if (title.isEmpty()) continue
            val snippet = Regex("class=\"[^\"]*summary[^\"]*\"[^>]*>([\\s\\S]*?)</div>").find(chunk)?.groupValues?.get(1)?.let(::clean)
                ?: Regex("<p[^>]*>([\\s\\S]*?)</p>").find(chunk)?.groupValues?.get(1)?.let(::clean)
                ?: ""
            hits += Hit(title.take(200), url, snippet.take(400))
        }
        return hits
    }

    // ---- Text ---------------------------------------------------------------------------------

    /** Tags out, entities decoded, whitespace folded. ⚠ Tags go with no space: `<strong>Python</strong>.org` is "Python.org". */
    internal fun clean(s: String): String =
        unescape(Regex("<[^>]{0,400}>").replace(s, "")).replace(Regex("\\s+"), " ").trim()

    internal fun unescape(s: String): String {
        var r = s
        r = Regex("&#x([0-9a-fA-F]{1,6});").replace(r) { m -> codePoint(m.groupValues[1].toIntOrNull(16)) }
        r = Regex("&#(\\d{1,7});").replace(r) { m -> codePoint(m.groupValues[1].toIntOrNull()) }
        r = r
            .replace("&nbsp;", " ")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
            .replace("&hellip;", "…")
            // ⚠ Last, so `&amp;lt;` becomes `&lt;` and not `<` (one decode, as a browser does).
            .replace("&amp;", "&")
        return r
    }

    private fun codePoint(cp: Int?): String =
        if (cp == null || cp < 0 || cp > 0x10FFFF) "" else String(Character.toChars(cp))
}
