package com.abrah.nightmare.agent

import com.abrah.nightmare.R
import org.json.JSONArray
import org.json.JSONObject

/** ⭐ What the chat shows, one line or picture at a time. */
sealed interface ChatItem {
    data class User(val text: String) : ChatItem
    data class Assistant(val text: String) : ChatItem
    /** A tool the agent used, in a few words; [ok] false = it was refused or failed. */
    data class Tool(val name: String, val summary: String, val ok: Boolean) : ChatItem
    /**
     * A picture on disk. [image]: a Run made it, under this id in the picture store, on the Output [node]; null for one the person attached.
     * [clip]: it is the still of this clip or song.
     */
    data class Picture(val path: String, val clip: String? = null, val node: String? = null, val image: String? = null) : ChatItem
    /** ⭐ What a request took from the tap on Send: the whole, and without the Runs when they made [pictures]. [log]: [ChatLog]'s. */
    data class Took(
        val ms: Long, val withoutMs: Long?, val pictures: Int, val clips: Int, val log: String,
        /** The lines of the Runs that made [pictures], for the log's tick; null when it made none. */
        val runs: String? = null,
    ) : ChatItem
    /** [log]: its report, behind the share icon; null for a refusal, before anything was asked. */
    data class Error(val text: String, val log: String? = null) : ChatItem
    /** ⭐ A question with buttons; [answer], the place of the one chosen in [options], is set once tapped (`AgentSession.answer`). */
    data class Ask(val id: Int, val question: String, val options: List<String>, val answer: Int? = null) : ChatItem
    /** A finished run's log, kept in the chat (the live one is drawn from the canvas's own). */
    data class Log(val lines: List<String>) : ChatItem
}

/**
 * What a tool call gave back: [json] for the model, [pictures] for the chat.
 * ⚠⚠ No picture is ever sent TO the model (the user, 2026-10-10): `view_result` sent each finished
 * render as an image, and a text-only model's provider answered "No endpoints found that support
 * input image (HTTP 404)" — for that turn and every later one, the image staying in the history.
 */
class ToolResult(
    val json: JSONObject,
    val pictures: List<String> = emptyList(),
    /** A run's log, for the chat. */
    val log: List<String> = emptyList(),
    /** ⭐ Which of [pictures] is the still of a clip or a song, and its file. */
    val clips: Map<String, String> = emptyMap(),
    /** ⭐ The Output each of [pictures] is on, and its id in the picture store. */
    val made: Map<String, Pair<String, String>> = emptyMap(),
    /** ⭐ A run's log as it may be shared ([CanvasHost.sharedLog]). */
    val shared: List<String> = emptyList(),
    /** ⭐ A failure the person reads as well, with its log: nothing on the phone shows it, and the model may leave it out. */
    val failed: Said? = null,
) {
    val ok get() = !json.has("error")
}

/** ⭐ The agent's tools — their schemas and how to call one. `AgentTools` is the real one. */
interface ToolBox {
    val specs: JSONArray
    fun call(name: String, args: JSONObject): ToolResult
    /** A few words for the chat's tool line. */
    fun summary(name: String, args: JSONObject): String = name
}

/**
 * ⭐⭐⭐ **The agent loop** (`docs/AGENT-API.md` §4): the person's message, then the model and
 * the tools in turn until the model answers without calling one — at most [MAX_STEPS] calls
 * of the model per message, so a model stuck re-trying cannot run renders forever.
 *
 * ⚠ The whole conversation is kept here ([history]), and of it what the model can read is sent every turn ([toSend]); tool answers go back
 * as `tool` messages, and a picture the model asked to SEE as a `user` message with an
 * `image_url` part (an OpenAI tool message carries no image).
 * ⚠ Blocking — the model and the tools both are. [cancelled] is checked between steps.
 * ⚠⚠ What is SENT never has two user turns in a row ([closeOpenTurn]): a turn that got no answer is closed with a note.
 */
class Agent(
    private val model: ChatModel,
    private val tools: ToolBox,
    system: String,
    /** ⭐ An error as the person reads it: [Said]'s text in their language, else the English one ([AgentSession]). */
    private val words: (english: String, said: Said?) -> String = { english, _ -> english },
    /** ⭐ A conversation from before the app was closed ([sofar]); it goes on from there. */
    before: JSONArray? = null,
) {

    val history = JSONArray().put(JSONObject().put("role", "system").put("content", system))

    init {
        before?.let { b -> for (i in 0 until b.length()) history.put(b.get(i)) }
        answerCutCalls()
    }

    /** ⚠ Every write goes through here: [sofar] reads the same list from another thread. */
    private fun add(message: JSONObject) { synchronized(history) { history.put(message) } }

    /** ⭐ [history] without its first message, as it is now: for the disk ([ChatStore]). */
    fun sofar(): JSONArray = synchronized(history) { JSONArray().apply { for (i in 1 until history.length()) put(history.get(i)) } }

    /** ⚠ The app was closed while a tool worked: a call with no answer after it is refused by providers, on this turn and every later one. */
    private fun answerCutCalls() {
        val last = (history.length() - 1 downTo 0).firstOrNull { history.getJSONObject(it).optString("role") != "tool" } ?: return
        val calls = history.getJSONObject(last).optJSONArray("tool_calls") ?: return
        val answered = (last + 1 until history.length()).map { history.getJSONObject(it).optString("tool_call_id") }
        for (i in 0 until calls.length()) {
            val id = calls.getJSONObject(i).optString("id")
            if (id !in answered) add(JSONObject().put("role", "tool").put("tool_call_id", id).put("content", JSONObject().put("error", CUT).toString()))
        }
    }

    /** The first message after the instruction that is still sent. Always the person's own: a turn is sent whole, so no call loses its answer. */
    private var from = 1

    /** ⭐ What the model refused was longer than this ([LlmError.tooLong]), in [ChatModel.tokens]. */
    private var most: Int? = null

    /** ⭐ The model's answer to what fits it. ⚠ Refused for its length it goes again, shorter, until the newest turn is all there is. */
    private fun complete(): JSONObject {
        while (true) {
            val sent = toSend()
            try {
                return model.complete(sent, tools.specs)
            } catch (e: LlmError) {
                if (!e.tooLong) throw e
                val size = model.tokens(sent, tools.specs)
                most = size / 10 * 9
                if (!startLater(size / 2)) throw e
            }
        }
    }

    /**
     * ⭐ The instruction and the newest whole turns, no longer than the model reads. ⚠ Once it is too long half of it goes, not one turn: the
     * phone's model keeps what it has read for as long as the beginning stays the same, and would read all of it again at every message.
     */
    private fun toSend(): JSONArray {
        val limit = listOfNotNull(model.window, most).minOrNull()
        if (limit != null && model.tokens(since(from), tools.specs) > limit) startLater(limit / 2)
        return since(from)
    }

    /** [from] moves to the oldest turn that leaves [target] tokens or fewer, or to the newest. False: it is there already. */
    private fun startLater(target: Int): Boolean {
        val turns = (from + 1 until history.length()).filter { history.getJSONObject(it).optString("role") == "user" }
        if (turns.isEmpty()) return false
        // ⚠ By halves: a kept chat may have hundreds of turns, and each look reads all of it.
        var low = 0
        var high = turns.lastIndex
        while (low < high) {
            val mid = (low + high) / 2
            if (model.tokens(since(turns[mid]), tools.specs) <= target) high = mid else low = mid + 1
        }
        from = turns[low]
        return true
    }

    /** ⭐ [history] from message [start] on. ⚠ The chat's start ([AgentTools.modeNote]) holds for all of it and was said in the first message alone. */
    private fun since(start: Int): JSONArray {
        if (start <= 1) return history
        val mode = history.getJSONObject(1).optString("content").lineSequence().first().takeIf { it.startsWith(AgentTools.MODE) }
        return JSONArray().put(history.get(0)).apply {
            for (i in start until history.length()) {
                val m = history.getJSONObject(i)
                put(if (i == start && mode != null) JSONObject(m.toString()).put("content", mode + "\n" + m.optString("content")) else m)
            }
        }
    }

    /** The turn that just ended was cut by the person's Stop: which note [closeOpenTurn] writes. */
    private var stopped = false

    fun send(text: String, emit: (ChatItem) -> Unit, cancelled: () -> Boolean = { false }) {
        closeOpenTurn()
        add(JSONObject().put("role", "user").put("content", text))
        repeat(MAX_STEPS) { step ->
            if (cancelled()) {
                stopped = true
                return
            }
            val msg = try {
                complete()
            } catch (e: LlmError) {
                // ⚠ A request the person's Stop cut is no failure.
                if (cancelled()) stopped = true else emit(ChatItem.Error(words(e.message.orEmpty(), e.said)))
                return
            }
            val content = msg.optString("content").takeIf { !msg.isNull("content") && it.isNotBlank() }
            val calls = msg.optJSONArray("tool_calls")?.let(::sendable)?.takeIf { it.length() > 0 }
            // ⚠⚠ Nothing said and nothing asked for (a reasoning model that spent the whole reply thinking): kept out of the
            // history, where providers refuse an assistant message with neither, so every later message failed too. Said only
            // when the turn did nothing: after a tool, some models end with an empty answer and the work is there to see.
            if (content == null && calls == null) {
                if (step == 0) emit(ChatItem.Error(words(EMPTY_ANSWER, Said(R.string.agent_empty_answer))))
                return
            }
            // ⚠ Echoed back as the provider sent it, minus fields some providers refuse on input.
            add(
                JSONObject().put("role", "assistant").put("content", content ?: JSONObject.NULL)
                    .apply { calls?.let { put("tool_calls", it) } },
            )
            content?.let { emit(ChatItem.Assistant(it)) }
            if (calls == null) return
            // ⚠ As the model wrote them: [sendable] has already put "{}" for the ones that are not JSON.
            val asked = msg.getJSONArray("tool_calls").let { all -> functionsIn(all).map { argsOf(it.getJSONObject("function")) } }
            for (i in 0 until calls.length()) {
                val call = calls.getJSONObject(i)
                val name = call.getJSONObject("function").optString("name")
                val args = asked[i]
                val refused = call.optString(QwenChat.REFUSED)
                val result = if (refused.isNotEmpty()) {
                    ToolResult(JSONObject().put("error", refused))
                } else if (args == null) {
                    ToolResult(JSONObject().put("error", "the arguments were not JSON"))
                } else if (cancelled()) {
                    ToolResult(JSONObject().put("error", "cancelled by the person"))
                } else {
                    try {
                        tools.call(name, args)
                    } catch (e: Exception) {
                        ToolResult(JSONObject().put("error", e.message ?: e.javaClass.simpleName))
                    }
                }
                emit(ChatItem.Tool(name, args?.let { tools.summary(name, it) } ?: name, result.ok))
                result.failed?.let { if (!cancelled()) emit(ChatItem.Error(words(result.json.optString("error"), it))) }
                if (result.log.isNotEmpty()) emit(ChatItem.Log(result.log))
                result.pictures.forEach { emit(ChatItem.Picture(it, result.clips[it], result.made[it]?.first, result.made[it]?.second)) }
                add(
                    JSONObject().put("role", "tool").put("tool_call_id", call.optString("id"))
                        .put("content", result.json.toString()),
                )
            }
        }
        emit(ChatItem.Error(words("stopped after $MAX_STEPS steps. Say \"go on\" to let it continue", Said(R.string.agent_out_of_steps, MAX_STEPS))))
    }

    /**
     * ⚠⚠ Review round 3, second reading: a turn that ended with no answer (the person's Stop, a failed request, an empty
     * answer, out of steps) leaves the person's message, or a tool's answer, last in [history]. The next message then made
     * two user turns in a row, and a chat template that wants user and assistant in turn refuses that request and every
     * later one, until Clear chat. ⚠ A projection from the templates Mistral and Gemma publish, not measured on a server:
     * both raise on it, and Mistral's skips the tool messages when it checks, so a turn cut after a tool's answer counts.
     * So such a turn is closed, in what is SENT only, with a one-line assistant note that says what happened.
     * ⭐ Why a note and not the two messages joined into one: the person's messages reach the model as typed and each once
     * (one sent again after "send your message again" would arrive doubled), the model is told that the turn was stopped
     * or got no answer, and a turn cut after a tool's answer is covered, where there is no message to join.
     * ⚠ Nothing is emitted: the chat shows what the person asked, and no answer the model never gave.
     * ⚠ Here, before the next message, not where a turn ends: every way out is covered, an exception thrown through [send] too.
     */
    private fun closeOpenTurn() {
        val note = if (stopped) NOTE_STOPPED else NOTE_NO_ANSWER
        stopped = false
        val last = history.optJSONObject(history.length() - 1)?.optString("role")
        if (last == "user" || last == "tool") add(JSONObject().put("role", "assistant").put("content", note))
    }

    companion object {
        /** The calls that name a function: any other can be neither run nor answered. */
        private fun functionsIn(calls: JSONArray): List<JSONObject> =
            (0 until calls.length()).mapNotNull { calls.optJSONObject(it) }.filter { it.optJSONObject("function") != null }

        /** ⚠ Null when they are not JSON, e.g. cut off at the reply's token limit. */
        private fun argsOf(fn: JSONObject): JSONObject? =
            runCatching { JSONObject(fn.optString("arguments").ifBlank { "{}" }) }.getOrNull()

        /**
         * ⚠⚠ Pure: [calls] as they go back in the history. Arguments that are not JSON become "{}": a provider that parses the
         * history (llama-server, several behind OpenRouter) refuses them, on this turn and every later one, though the tool's
         * answer already told the model what was wrong.
         */
        internal fun sendable(calls: JSONArray): JSONArray = JSONArray(
            functionsIn(calls).map { call ->
                if (argsOf(call.getJSONObject("function")) != null) call
                else JSONObject(call.toString()).apply { getJSONObject("function").put("arguments", "{}") }
            },
        )

        const val MAX_STEPS = 12
        const val EMPTY_ANSWER = "the model sent an empty answer. Send your message again, or choose another model in the setup"

        /** ⭐ [closeOpenTurn]'s notes, for the model only. In brackets, as the app's other words to it are (an attached picture's). */
        const val NOTE_STOPPED = "[The person stopped this turn before it was answered.]"
        private const val CUT = "the app was closed before this was done"
        const val NOTE_NO_ANSWER = "[This turn ended without an answer.]"
    }
}
