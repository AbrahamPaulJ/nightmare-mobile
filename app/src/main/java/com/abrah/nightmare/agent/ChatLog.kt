package com.abrah.nightmare.agent

import org.json.JSONObject
import java.util.Locale

/** ⭐ What one answer of the model cost, each part null where nobody said it. Milliseconds and tokens. */
class StepCost(
    /** Loading the model, 0 when it was loaded already. */
    val loadMs: Long? = null,
    /** The whole prompt, and how much of it was kept from the answer before and not read again. */
    val prompt: Int? = null,
    val kept: Int? = null,
    val readMs: Long? = null,
    /** From the prompt to the first word, without [loadMs]. */
    val firstMs: Long? = null,
    val written: Int? = null,
    val writeMs: Long? = null,
    /** The engine's own words for what it loaded: architecture, size, quantisation. */
    val loaded: String? = null,
    val context: Int? = null,
    val sessions: String? = null,
    /** What the kept beginnings take of the memory. */
    val savedBytes: Long? = null,
) {
    companion object {
        /** ⭐ The `:vlm` process's line about its last answer ([com.abrah.nightmare.vlm.VlmService]). Before engine 5 it has the times, not the tokens. */
        fun ofEngine(line: String?): StepCost? = runCatching { JSONObject(line.orEmpty()) }.getOrNull()?.takeIf { it.length() > 0 }?.let { j ->
            fun long(k: String) = if (j.has(k)) j.optLong(k) else null
            StepCost(
                long("load_ms"), long("prompt")?.toInt(), long("kept")?.toInt(), long("read_ms"), long("first_ms"), long("written")?.toInt(), long("write_ms"),
                j.optString("model").ifBlank { null }, long("ctx")?.toInt(), j.optString("sessions").ifBlank { null }, long("saves_bytes"),
            )
        }

        /** ⭐ A provider's `usage`: tokens alone, its answer comes in one piece. */
        fun ofUsage(usage: JSONObject?): StepCost? = usage?.let { u ->
            fun int(o: JSONObject?, k: String) = o?.takeIf { it.has(k) && !it.isNull(k) }?.optInt(k)
            StepCost(prompt = int(u, "prompt_tokens"), kept = int(u.optJSONObject("prompt_tokens_details"), "cached_tokens"), written = int(u, "completion_tokens"))
                .takeIf { it.prompt != null || it.written != null }
        }
    }
}

/**
 * ⭐⭐ The clock of one request of the Chat, from the tap on Send to its last word: each answer of the model, each tool, and what the
 * pictures took (Abraham, 2026-12-31). ⚠ The time a question waits for the person is not counted ([waiting]). [now]: the phone's
 * running clock, which no change of the time of day moves.
 */
class ChatMeter(private val now: () -> Long) {

    sealed interface Step { val ms: Long }
    class Answer(override val ms: Long, val cost: StepCost?, val came: Boolean) : Step
    class Tool(override val ms: Long, val name: String, val ok: Boolean, val pictures: Int, val clips: Int, val lines: List<String> = emptyList()) : Step

    private val steps = java.util.Collections.synchronizedList(mutableListOf<Step>())
    private val waited = java.util.concurrent.atomic.AtomicLong()
    @Volatile private var began = 0L

    fun start() { steps.clear(); waited.set(0L); began = now() }

    /** ⭐ [block] waits for the person. */
    fun <T> waiting(block: () -> T): T {
        val t = now()
        try { return block() } finally { waited.addAndGet(now() - t) }
    }

    /** The running time without the waits. */
    private fun counted() = now() - waited.get()

    fun <T> tool(name: String, block: () -> T): T {
        val t = counted()
        var done: T? = null
        try { return block().also { done = it } } finally {
            val r = done as? ToolResult
            steps += Tool(counted() - t, name, if (r != null) r.ok else done != null, r?.pictures?.size ?: 0, r?.clips?.size ?: 0, r?.shared.orEmpty())
        }
    }

    /** ⭐ [m], timed. */
    fun of(m: ChatModel): ChatModel = object : ChatModel {
        override fun abort() = m.abort()
        override val cost get() = m.cost
        override val facts get() = m.facts
        override val window get() = m.window
        override fun tokens(messages: org.json.JSONArray, tools: org.json.JSONArray) = m.tokens(messages, tools)
        override fun complete(messages: org.json.JSONArray, tools: org.json.JSONArray): JSONObject {
            val t = counted()
            var came = false
            try { return m.complete(messages, tools).also { came = true } } finally { steps += Answer(counted() - t, m.cost.takeIf { came }, came) }
        }
    }

    /** ⭐ [box], timed. ⚠ A name the model made up may be anything it read: only a real tool's is written down. */
    fun of(box: ToolBox): ToolBox = object : ToolBox by box {
        private val names = (0 until box.specs.length()).mapNotNull { box.specs.optJSONObject(it)?.optJSONObject("function")?.optString("name") }.toSet()
        override fun call(name: String, args: JSONObject) = tool(if (name in names) name else "(no such tool)") { box.call(name, args) }
    }

    /** ⭐ The steps so far, under a failure's own report. */
    fun soFar(): String = ChatLog.text(emptyList(), synchronized(steps) { steps.toList() }, (counted() - began).coerceAtLeast(0L)).trim()

    /** ⭐ The request is over: its line in the chat, with [head] over the log's steps. */
    fun took(head: List<String>): ChatItem.Took {
        val all = (counted() - began).coerceAtLeast(0L)
        val done = synchronized(steps) { steps.toList() }
        val made = done.filterIsInstance<Tool>().filter { it.pictures > 0 }
        return ChatItem.Took(
            all, made.takeIf { it.isNotEmpty() }?.let { (all - it.sumOf(Tool::ms)).coerceAtLeast(0L) },
            pictures = made.sumOf { it.pictures }, clips = made.sumOf { it.clips }, log = ChatLog.text(head, done, all),
            runs = made.map { it.lines }.filter { it.isNotEmpty() }.joinToString("\n\n") { (listOf("run:") + it).joinToString("\n") }.ifEmpty { null },
        )
    }
}

/**
 * ⭐⭐ The log of the last request, for someone who knows language models (Abraham, 2026-12-31: "so i can share the log"). English, as every
 * report is. ⚠⚠ Never in it: a key, a server's address, a word of the conversation, an error's own text (it may quote any of them), a path.
 */
internal object ChatLog {

    /** The lines above the steps. [model]: a provider's model id. ⚠ A server at home names its models by their files, folders and all. */
    fun head(version: String, chip: String, freeBytes: Long, totalBytes: Long, provider: Provider, model: String, onPhone: String): List<String> = listOf(
        "Nightmare Mobile $version · Chat, last request",
        "chip: $chip",
        "memory at the start: ${gb(freeBytes)} free of ${gb(totalBytes)}",
        "chat model: " + modelOf(provider, model, onPhone),
    )

    fun modelOf(provider: Provider, model: String, onPhone: String): String = when (provider) {
        Provider.PHONE -> onPhone
        Provider.CUSTOM -> model.substringAfterLast('/').substringAfterLast('\\') + " · own server"
        else -> model + " · " + provider.label
    }

    /** The tools that send words to a site and bring strangers' text back. */
    private val SEARCHES = setOf("web_search", "search_loras", "civitai_settings")
    /** The app's own words in their answers. ⚠ Not "error": CivitAI's names the checkpoint it found. */
    private val OURS = setOf("engine", "note", "source", "family", "base", "base_model")

    /** ⭐⭐ Pure: what the Chat searched for and what it found, in [history]: no log and no report carries a word of it. */
    fun searched(history: org.json.JSONArray?): List<String> {
        val out = mutableListOf<String>()
        fun texts(v: Any?, name: String = "") {
            when (v) {
                is JSONObject -> v.keys().forEach { texts(v.opt(it), it) }
                is org.json.JSONArray -> for (i in 0 until v.length()) texts(v.opt(i), name)
                // ⚠ An "id" is CivitAI's number, or a Hugging Face repository: a name.
                is String -> if (name !in OURS && !(name == "id" && v.all(Char::isDigit))) out += v
            }
        }
        fun read(json: String, web: Boolean = false) = texts(runCatching { JSONObject(json) }.getOrNull()?.apply { if (web) remove("error") })
        /** By a call's id: it was the web search, whose errors are the app's own ([WebSearchError]) and are the reason a log gives. */
        val ids = mutableMapOf<String, Boolean>()
        for (i in 0 until (history?.length() ?: 0)) {
            val m = history?.optJSONObject(i) ?: continue
            val calls = m.optJSONArray("tool_calls")
            for (c in 0 until (calls?.length() ?: 0)) {
                val call = calls?.optJSONObject(c) ?: continue
                val f = call.optJSONObject("function") ?: continue
                if (f.optString("name") in SEARCHES) { ids[call.optString("id")] = f.optString("name") == "web_search"; read(f.optString("arguments")) }
            }
            if (m.optString("role") == "tool") ids[m.optString("tool_call_id")]?.let { read(m.optString("content"), web = it) }
        }
        return out
    }

    fun text(head: List<String>, steps: List<ChatMeter.Step>, all: Long): String = buildString {
        head.forEach(::appendLine)
        val answers = steps.filterIsInstance<ChatMeter.Answer>()
        answers.firstNotNullOfOrNull { it.cost?.takeIf { c -> c.loaded != null || c.context != null || c.sessions != null } }?.let { c ->
            appendLine("engine: " + listOfNotNull(c.loaded, c.context?.let { "context $it tokens" }, c.sessions?.let { "NPU sessions $it" }).joinToString(" · "))
        }
        appendLine()
        var n = 0
        for (s in steps) when (s) {
            is ChatMeter.Answer -> { n++; appendLine("$n. model ${sec(s.ms)}" + if (s.came) "" else ", no answer"); s.cost?.let { parts(it).forEach { p -> appendLine("   $p") } } }
            is ChatMeter.Tool -> appendLine("   tool ${s.name} ${sec(s.ms)}" + (if (s.ok) "" else ", refused or failed") + (if (s.pictures > 0) ", ${s.pictures} made" else ""))
        }
        appendLine()
        val tools = steps.filterIsInstance<ChatMeter.Tool>()
        appendLine("model: ${sec(answers.sumOf { it.ms })} in ${answers.size} answers")
        appendLine("tools: ${sec(tools.filter { it.pictures == 0 }.sumOf { it.ms })}")
        appendLine("pictures: ${sec(tools.filter { it.pictures > 0 }.sumOf { it.ms })}")
        append("whole request: ${sec(all)}")
    }

    private fun parts(c: StepCost): List<String> = listOfNotNull(
        c.loadMs?.takeIf { it > 0 }?.let { "load ${sec(it)}" },
        c.prompt?.let { p -> "prompt $p tokens" + (c.kept?.let { ", $it kept, ${p - it} read" }.orEmpty()) },
        c.readMs?.let { ms -> "prefill ${sec(ms)}" + rate(c.prompt?.let { it - (c.kept ?: 0) }, ms) },
        c.firstMs?.let { "first token after ${sec(it + (c.loadMs ?: 0L))}" },
        c.written?.let { "wrote $it tokens" },
        c.writeMs?.let { ms -> "decode ${sec(ms)}" + rate(c.written, ms) },
        c.savedBytes?.takeIf { it > 0 }?.let { "kept states ${it shr 20} MB" },
    )

    private fun rate(tokens: Int?, ms: Long) = if (tokens == null || tokens <= 0 || ms <= 0) "" else String.format(Locale.ROOT, ", %.1f tokens/s", tokens * 1000.0 / ms)
    private fun sec(ms: Long) = String.format(Locale.ROOT, "%.1f s", ms / 1000.0)
    private fun gb(bytes: Long) = String.format(Locale.ROOT, "%.1f GB", bytes / 1e9)
}
