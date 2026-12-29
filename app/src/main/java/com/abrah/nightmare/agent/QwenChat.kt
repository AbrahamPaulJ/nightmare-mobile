package com.abrah.nightmare.agent

import org.json.JSONArray
import org.json.JSONObject

/**
 * ⭐⭐ The chat as Qwen3.5 reads and writes it. A cloud provider takes messages and a tool list and hands tool calls back; the phone's text
 * engine takes ONE instruction and ONE message, as text ([com.abrah.nightmare.vlm.VlmNative]). [render] writes the first as the second,
 * by the chat template inside the model's own file, and [parse] turns its answer back into the shape [Agent] reads, so the tools run
 * exactly as for any provider.
 * ⭐ Checked 2026-12-30: that template and llama-server gave the same text for the Chat's real opening and for a turn with three tool
 * calls, character for character; the tests here hold what the template writes.
 */
object QwenChat {

    /** The engine's two texts: it puts them in a system and a user turn and opens the answer, its empty think block included. */
    data class Turn(val system: String, val user: String)

    private const val OPEN = "<|im_start|>"
    private const val CLOSE = "<|im_end|>"

    /** The template's own words round the tool list. ⚠ Character for character: the model was trained on them. */
    private const val TOOLS_HEAD = "# Tools\n\nYou have access to the following functions:\n\n<tools>"
    private const val TOOLS_TAIL = "\n</tools>\n\nIf you choose to call a function ONLY reply in the following format with NO suffix:\n\n" +
        "<tool_call>\n<function=example_function_name>\n<parameter=example_parameter_1>\nvalue_1\n</parameter>\n" +
        "<parameter=example_parameter_2>\nThis is the value for the second parameter\nthat can span\nmultiple lines\n</parameter>\n" +
        "</function>\n</tool_call>\n\n<IMPORTANT>\nReminder:\n" +
        "- Function calls MUST follow the specified format: an inner <function=...></function> block must be nested within <tool_call></tool_call> XML tags\n" +
        "- Required parameters MUST be specified\n" +
        "- You may provide optional reasoning for your function call in natural language BEFORE the function call, but NOT after\n" +
        "- If there is no function call available, answer the question like normal with your current knowledge and do not tell the user about function calls\n" +
        "</IMPORTANT>"

    /** Longer than this, a tool's answer from before the person's newest message is left out ([OLD_ANSWER]). */
    private const val KEEP_CHARS = 300

    /**
     * ⭐ What stands for an old tool answer. Every `get_canvas` stays in the history otherwise, and this engine reads all of it again at
     * each answer. Three long chats on the PC: as many good turns with it as without, the last question about a third shorter.
     */
    internal const val OLD_ANSWER = "old answer dropped; call the tool again if you need it"

    /** ⭐ Pure: [messages] (the OpenAI shape, the instruction first) and [tools] as the engine's two texts. */
    fun render(messages: JSONArray, tools: JSONArray): Turn {
        val all = (0 until messages.length()).map { messages.getJSONObject(it) }
        val instruction = all.firstOrNull()?.takeIf { it.optString("role") == "system" }
        val system = buildString {
            if (tools.length() > 0) {
                append(TOOLS_HEAD)
                for (i in 0 until tools.length()) append('\n').append(json(tools.get(i)))
                append(TOOLS_TAIL)
            }
            instruction?.let { text(it) }?.takeIf { it.isNotEmpty() }?.let { if (isNotEmpty()) append("\n\n"); append(it) }
        }
        val rest = if (instruction != null) all.drop(1) else all
        val newest = rest.indexOfLast { it.optString("role") == "user" }
        val body = buildString {
            rest.forEachIndexed { i, m ->
                when (m.optString("role")) {
                    "user" -> append(OPEN).append("user\n").append(text(m)).append(CLOSE).append('\n')
                    "assistant" -> {
                        append(OPEN).append("assistant\n")
                        // ⚠ The template's rule: only the answers after the newest message carry the empty think block.
                        if (i > newest) append("<think>\n\n</think>\n\n")
                        val said = text(m)
                        append(said)
                        m.optJSONArray("tool_calls")?.let { calls ->
                            for (c in 0 until calls.length()) {
                                if (c > 0) append('\n') else if (said.isNotEmpty()) append("\n\n")
                                append(call(calls.getJSONObject(c).getJSONObject("function")))
                            }
                        }
                        append(CLOSE).append('\n')
                    }
                    "tool" -> {
                        if (rest.getOrNull(i - 1)?.optString("role") != "tool") append(OPEN).append("user")
                        val answer = text(m)
                        append("\n<tool_response>\n").append(if (i < newest && answer.length > KEEP_CHARS) OLD_ANSWER else answer).append("\n</tool_response>")
                        if (rest.getOrNull(i + 1)?.optString("role") != "tool") append(CLOSE).append('\n')
                    }
                }
            }
        }
        // ⚠ The engine writes the first turn's head and the last one's end itself.
        return Turn(system, body.removePrefix("${OPEN}user\n").removeSuffix("$CLOSE\n"))
    }

    /** ⚠ The two marks a turn is made of are never the person's, or a picture's file name could open a turn of its own. */
    private fun text(m: JSONObject): String =
        (if (m.isNull("content")) "" else m.optString("content")).trim().replace(OPEN, "<im_start>").replace(CLOSE, "<im_end>")

    private fun call(fn: JSONObject): String = buildString {
        append("<tool_call>\n<function=").append(fn.optString("name")).append(">\n")
        val args = runCatching { JSONObject(fn.optString("arguments").ifBlank { "{}" }) }.getOrNull() ?: JSONObject()
        for (k in args.keys()) {
            val v = args.get(k)
            append("<parameter=").append(k).append(">\n").append(if (v is String) v else json(v)).append("\n</parameter>\n")
        }
        append("</function>\n</tool_call>")
    }

    /** ⚠ Not `toString()`: Android's writes "/" as "\/" and leaves no space after a comma or colon, which the template does. */
    internal fun json(v: Any?): String = when (v) {
        null, JSONObject.NULL -> "null"
        is JSONObject -> v.keys().asSequence().joinToString(", ", "{", "}") { quoted(it) + ": " + json(v.get(it)) }
        is JSONArray -> (0 until v.length()).joinToString(", ", "[", "]") { json(v.get(it)) }
        is String -> quoted(v)
        else -> v.toString()
    }

    private fun quoted(s: String) = buildString {
        append('"')
        for (c in s) when {
            c == '"' -> append("\\\"")
            c == '\\' -> append("\\\\")
            c == '\n' -> append("\\n")
            c == '\r' -> append("\\r")
            c == '\t' -> append("\\t")
            c < ' ' -> append("\\u%04x".format(c.code))
            else -> append(c)
        }
        append('"')
    }

    private val CALL = Regex("(?s)<tool_call>\\s*<function=([^>\\n]+)>(.*?)</function>\\s*(?:</tool_call>|$)")
    private val PARAMETER = Regex("(?s)<parameter=([^>\\n]+)>\\n?(.*?)\\n?</parameter>")

    /**
     * ⭐ Pure: the model's [raw] answer as a provider's message (`content`, `tool_calls`). [tools] says which arguments are text: "1.5" stays
     * text for a name and becomes a number for `cfg`, as llama-server does it. [firstId]: the calls' ids go on from it.
     * ⚠ A call that never closed is not one: it is left out, never run half written.
     */
    fun parse(raw: String, tools: JSONArray, firstId: Int = 0): JSONObject {
        val calls = JSONArray()
        for (m in CALL.findAll(raw)) {
            val name = m.groupValues[1].trim()
            val types = parameters(tools, name)
            val args = JSONObject()
            for (p in PARAMETER.findAll(m.groupValues[2])) {
                val key = p.groupValues[1].trim()
                args.put(key, value(p.groupValues[2], types?.optJSONObject(key)?.optString("type")))
            }
            calls.put(
                JSONObject().put("id", "phone_${firstId + calls.length()}").put("type", "function")
                    .put("function", JSONObject().put("name", name).put("arguments", args.toString())),
            )
        }
        val said = raw.substringBefore("<tool_call>").trim()
        return JSONObject().put("role", "assistant").put("content", said.ifEmpty { JSONObject.NULL })
            .apply { if (calls.length() > 0) put("tool_calls", calls) }
    }

    private fun parameters(tools: JSONArray, name: String): JSONObject? = (0 until tools.length()).firstNotNullOfOrNull { i ->
        tools.getJSONObject(i).optJSONObject("function")?.takeIf { it.optString("name") == name }
            ?.optJSONObject("parameters")?.optJSONObject("properties")
    }

    private val NUMBER = Regex("-?\\d+(\\.\\d+)?([eE][+-]?\\d+)?")

    private fun value(text: String, type: String?): Any {
        if (type == "string") return text
        val t = text.trim()
        return when {
            t == "true" || t == "false" -> t.toBoolean()
            t.startsWith("{") -> runCatching { JSONObject(t) }.getOrNull()
            t.startsWith("[") -> runCatching { JSONArray(t) }.getOrNull()
            NUMBER.matches(t) -> t.toLongOrNull() ?: t.toDoubleOrNull()
            else -> null
        } ?: text
    }
}
