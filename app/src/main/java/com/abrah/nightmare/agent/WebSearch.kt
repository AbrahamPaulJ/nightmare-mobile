package com.abrah.nightmare.agent

import com.abrah.nightmare.R
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/** ⭐ A search that failed. [message]: for the model, without a word the service wrote; [said]: the same for the person, null where there is nothing to say (their Stop). */
class WebSearchError(message: String, val said: Said? = null) : IOException(message)

/**
 * ⭐ The Chat's web search as it is set up, asked anew at every search: a key replaced meanwhile is the one that is sent.
 * [provider]: null = off, or the model on this phone answers ([AgentConfig.searchNow]).
 */
class ChatSearch(
    val provider: () -> WebSearch.WebProvider?,
    val key: (WebSearch.WebProvider) -> String,
    val ask: (call: WebSearch.Call, stopped: () -> Boolean) -> String = { call, stopped -> WebSearch.send(call, stopped = stopped) },
)

/**
 * ⭐⭐ Web search for the Chat with a provider's model: it calls `web_search`, reads titles, links and snippets, then answers and names its
 * sources. The service is the person's choice, with their own key ([WebProvider]).
 *
 * ⚠ Each is called with the JSON it documents, no SDK; [send] is the one HTTP call, and the parsers are pure (`WebSearchTest`).
 * ⚠ Snippets are other people's text: [AgentTools] labels them as data, never instructions.
 * ⚠⚠ The key goes in the request header and nowhere else. The search words and what was found are in no log and no report ([ChatLog.searched]).
 */
object WebSearch {

    /** ⭐ The services. [keyPage]: where the person makes the key. */
    enum class WebProvider(val label: String, val keyPage: String) {
        TAVILY("Tavily", "https://app.tavily.com/home"),
        EXA("Exa", "https://dashboard.exa.ai/api-keys"),
        PERPLEXITY("Perplexity", "https://www.perplexity.ai/settings/api"),
        BRAVE("Brave Search", "https://api-dashboard.search.brave.com/app/keys"),
        SERPER("Serper (Google)", "https://serper.dev/api-key"),
        ;

        companion object {
            fun of(name: String?): WebProvider = entries.firstOrNull { it.name == name } ?: TAVILY
        }
    }

    data class Hit(val title: String, val url: String, val snippet: String)

    /** What a search gave back: the service that answered (shown to the model) and its hits. */
    data class Reply(val provider: String, val hits: List<Hit>)

    /** One HTTP request; [body] null = GET. [service]: its name, for a failure's sentence. */
    data class Call(val method: String, val url: String, val headers: Map<String, String>, val body: String? = null, val service: String = "")

    /** How many results go back to the model. */
    const val MAX_HITS = 8

    /** A hit with a longer address is left out: all of it would go to the model. */
    private const val MAX_URL = 2_000

    /** The longest answer that is read, in characters; eight results are a few thousand. */
    const val MAX_CHARS = 1_000_000

    /** ⭐ The whole search, from the name's lookup to the last byte. */
    const val LIMIT_MS = 20_000

    /** ⭐ Asks [provider] with [key]. Every failure is a [WebSearchError]; nothing found is an empty list. */
    fun search(query: String, provider: WebProvider, key: String, call: (Call) -> String = { send(it) }): Reply {
        val q = query.trim()
        if (q.isEmpty()) throw WebSearchError("the search query is empty")
        val k = key.trim()
        val name = provider.label
        if (k.isEmpty()) throw WebSearchError("no key is saved for $name. The person can add one in the Chat setup", Said(R.string.web_no_key, name))
        // ⚠ The connection's own error would quote the key ([LlmClient.keyReads]).
        if (!LlmClient.keyReads(k)) throw WebSearchError("the key of $name has a character no key has", Said(R.string.web_key_bad, name))
        val request = when (provider) {
            WebProvider.TAVILY -> tavilyCall(q, k)
            WebProvider.EXA -> exaCall(q, k)
            WebProvider.PERPLEXITY -> perplexityCall(q, k)
            WebProvider.BRAVE -> braveCall(q, k)
            WebProvider.SERPER -> serperCall(q, k)
        }.copy(service = name)
        val body = call(request)
        return Reply(name, try { hitsOf(provider, body) } catch (e: Unreadable) {
            throw WebSearchError("the answer of $name could not be read (${e.why})", Said(R.string.web_unreadable, name, e.why))
        })
    }

    // ---- the requests (each service's documented JSON, 2026-01) -----------------------------------

    private fun jsonHeaders(vararg h: Pair<String, String>) = mapOf(*h) + mapOf(
        "User-Agent" to "NightmareMobile", "Accept" to "application/json", "Content-Type" to "application/json",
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

    // ---- the answers ------------------------------------------------------------------------------

    /** ⚠ [why]: the app's own words. Never a piece of the answer, which may quote the search. */
    private class Unreadable(val why: String) : Exception()

    internal fun hitsOf(provider: WebProvider, body: String): List<Hit> {
        val o = try { JSONObject(body) } catch (e: org.json.JSONException) { throw Unreadable("not JSON") }
        return when (provider) {
            WebProvider.TAVILY -> hits(o, "results") { Hit(it.text("title"), it.text("url"), it.text("content")) }
            WebProvider.EXA -> hits(o, "results") {
                Hit(it.text("title"), it.text("url"), it.text("text").ifBlank { joinText(it.optJSONArray("highlights")).ifBlank { it.text("summary") } })
            }
            WebProvider.PERPLEXITY -> hits(o, "results") { Hit(it.text("title"), it.text("url"), it.text("snippet")) }
            // ⚠ These two leave the list out when they found nothing, and then still say what was asked.
            WebProvider.BRAVE -> if (!o.has("web") && o.has("query")) emptyList()
            else hits(o.optJSONObject("web") ?: throw Unreadable("no \"web\""), "results") { Hit(it.text("title"), it.text("url"), it.text("description")) }
            WebProvider.SERPER -> if (!o.has("organic") && o.has("searchParameters")) emptyList()
            else hits(o, "organic") { Hit(it.text("title"), it.text("link"), it.text("snippet")) }
        }
    }

    /** ⚠ `optString` gives "null" for a null: Exa's title can be one. */
    private fun JSONObject.text(k: String) = if (isNull(k)) "" else optString(k)

    private fun hits(o: JSONObject, list: String, make: (JSONObject) -> Hit): List<Hit> {
        val all = o.optJSONArray(list) ?: throw Unreadable("no \"$list\"")
        val read = (0 until all.length()).mapNotNull { all.optJSONObject(it) }.map(make)
            // ⚠ Some mark the matches with HTML (`<strong>`): plain text for the model.
            .map { Hit(clean(it.title).ifBlank { it.url.trim() }.take(200), it.url.trim(), clean(it.snippet).take(400)) }
            .filter { it.url.startsWith("http") && it.url.length <= MAX_URL }
        if (read.isEmpty() && all.length() > 0) throw Unreadable("no address in \"$list\"")
        return read.take(MAX_HITS)
    }

    private fun joinText(a: JSONArray?): String =
        a?.let { (0 until it.length()).joinToString(" ") { i -> it.optString(i) } }.orEmpty()

    // ---- transport -----------------------------------------------------------------------------

    /** The request under way, for the one who waits for it. */
    private class Under {
        @Volatile var open: HttpURLConnection? = null
        @Volatile var given = false
    }

    /**
     * ⭐ The one HTTP call, blocking, over after [limitMs] whatever it is doing, and soon after [stopped].
     * ⚠ On a thread of its own: a connection's own limits start again at each step, and a name's lookup has none.
     */
    internal fun send(call: Call, limitMs: Int = LIMIT_MS, stopped: () -> Boolean = { false }): String {
        if (stopped()) throw WebSearchError(LlmClient.STOPPED)
        val under = Under()
        val task = FutureTask { request(call, limitMs, under) }
        Thread(task, "web-search").apply { isDaemon = true }.start()
        val until = System.nanoTime() + limitMs * 1_000_000L
        try {
            while (true) {
                if (stopped()) throw WebSearchError(LlmClient.STOPPED)
                val left = (until - System.nanoTime()) / 1_000_000L
                if (left <= 0) {
                    val seconds = (limitMs / 1000).coerceAtLeast(1)
                    throw WebSearchError("${call.service} did not answer within $seconds s", Said(R.string.web_slow, call.service, seconds))
                }
                try { return task.get(minOf(left, LOOK_MS), TimeUnit.MILLISECONDS) } catch (e: TimeoutException) { /* looked at again */ }
            }
        } catch (e: ExecutionException) {
            val cause = e.cause
            if (cause is WebSearchError) throw cause
            // ⚠ Its kind, not its message: that can name the address, and Brave's has the search in it.
            val kind = generateSequence(cause) { it.cause }.take(3).joinToString(" < ") { it.javaClass.simpleName }
            throw WebSearchError("${call.service} could not be reached ($kind)", Said(R.string.web_unreachable, call.service, kind))
        } finally {
            under.given = true
            if (!task.isDone) under.open?.let { runCatching { it.disconnect() } }
        }
    }

    private const val LOOK_MS = 100L

    private fun request(call: Call, limitMs: Int, under: Under): String {
        val c = URL(call.url).openConnection() as HttpURLConnection
        under.open = c
        try {
            if (under.given) throw WebSearchError(LlmClient.STOPPED)
            c.requestMethod = call.method
            c.connectTimeout = limitMs
            c.readTimeout = limitMs
            // ⚠⚠ The key goes to the service's own address and no other, as CivitAI's does ([com.abrah.nightmare.LoraSources.resolve]).
            c.instanceFollowRedirects = false
            for ((k, v) in call.headers) c.setRequestProperty(k, v)
            c.doOutput = call.body != null
            c.connect()
            // ⚠ Stopped while the name was looked up, where there is nothing yet to cut: neither the key nor the words go out after it.
            if (under.given) throw WebSearchError(LlmClient.STOPPED)
            if (call.body != null) {
                c.outputStream.use { it.write(call.body.toByteArray(Charsets.UTF_8)) }
            }
            val code = c.responseCode
            // ⚠ The service's own words stay out: they go to the model, and they can quote the search or the key.
            if (code !in 200..299) throw refused(call.service, code)
            return readLimited(c.inputStream) ?: throw WebSearchError(
                "the answer of ${call.service} could not be read (too long)", Said(R.string.web_unreadable, call.service, "too long"),
            )
        } finally {
            c.disconnect()
        }
    }

    /** ⭐ Pure. 402 is Exa's for no credits, 432 and 433 Tavily's for a plan's limit. */
    internal fun refused(service: String, code: Int): WebSearchError = when (code) {
        401, 403 -> WebSearchError("$service refused the search key (HTTP $code)", Said(R.string.web_key_refused, service, code))
        402, 429, 432, 433 -> WebSearchError("$service: no credits left, or too many searches (HTTP $code)", Said(R.string.web_limit, service, code))
        else -> WebSearchError("$service answered HTTP $code", Said(R.string.web_http, service, code))
    }

    /** Null: longer than [MAX_CHARS]. */
    private fun readLimited(input: InputStream): String? {
        input.bufferedReader(Charsets.UTF_8).use { reader ->
            val out = StringBuilder()
            val buf = CharArray(16 * 1024)
            while (out.length <= MAX_CHARS) {
                val n = reader.read(buf)
                if (n < 0) return out.toString()
                out.append(buf, 0, n)
            }
        }
        return null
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
