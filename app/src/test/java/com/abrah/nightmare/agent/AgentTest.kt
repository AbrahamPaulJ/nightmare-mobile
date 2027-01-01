package com.abrah.nightmare.agent

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * ⭐⭐ The agent loop against a scripted model (`docs/AGENT-API.md` §4): tool calls go out and
 * their answers come back as `tool` messages, a picture to SEE as a `user` image part, the loop
 * stops when the model answers in words — and the one content rule the app holds itself.
 */
@RunWith(RobolectricTestRunner::class)
class AgentTest {

    private fun toolCall(id: String, name: String, args: String) = JSONObject()
        .put("role", "assistant")
        .put("content", JSONObject.NULL)
        .put("tool_calls", JSONArray().put(
            JSONObject().put("id", id).put("type", "function")
                .put("function", JSONObject().put("name", name).put("arguments", args)),
        ))

    private fun words(text: String) = JSONObject().put("role", "assistant").put("content", text)

    private class Script(vararg replies: JSONObject) : ChatModel {
        val seen = mutableListOf<JSONArray>()
        private val left = ArrayDeque(replies.toList())
        override fun complete(messages: JSONArray, tools: JSONArray): JSONObject {
            seen += JSONArray(messages.toString())
            return left.removeFirst()
        }
    }

    private class Tools : ToolBox {
        val calls = mutableListOf<Pair<String, String>>()
        override val specs = JSONArray()
        override fun call(name: String, args: JSONObject): ToolResult {
            calls += name to args.toString()
            return when (name) {
                "run_flow" -> ToolResult(JSONObject().put("results", JSONArray().put("/results/r1/output.png")), pictures = listOf("/p/output.png"))
                else -> ToolResult(JSONObject().put("error", "no tool"))
            }
        }
    }

    @Test
    fun aToolCallRunsAndItsAnswerGoesBack() {
        val model = Script(toolCall("c1", "run_flow", """{"flow":"txt2img","prompt":"a fox"}"""), words("Here is your fox."))
        val tools = Tools()
        val shown = mutableListOf<ChatItem>()
        Agent(model, tools, "sys").send("a fox please", { shown += it })
        assertEquals(listOf("run_flow" to """{"flow":"txt2img","prompt":"a fox"}"""), tools.calls)
        assertEquals(
            listOf(ChatItem.Tool("run_flow", "run_flow", true), ChatItem.Picture("/p/output.png"), ChatItem.Assistant("Here is your fox.")),
            shown,
        )
        // The second turn carried the tool's answer, tied to its call.
        val last = model.seen[1].getJSONObject(model.seen[1].length() - 1)
        assertEquals("tool", last.getString("role"))
        assertEquals("c1", last.getString("tool_call_id"))
    }

    /** ⚠ No picture goes TO the model after a run — a text-only model's provider 404s on one. */
    @Test
    fun aRunSendsNoPictureToTheModel() {
        val model = Script(toolCall("c1", "run_flow", """{"flow":"txt2img","prompt":"a fox"}"""), words("Done."))
        Agent(model, Tools(), "sys").send("a fox", {})
        assertTrue(!model.seen[1].toString().contains("image_url"))
    }

    @Test
    fun badArgumentsAreAnErrorForTheModelNotACrash() {
        val model = Script(toolCall("c1", "run_flow", "{not json"), words("Sorry."))
        val shown = mutableListOf<ChatItem>()
        Agent(model, Tools(), "sys").send("x", { shown += it })
        assertEquals(ChatItem.Tool("run_flow", "run_flow", false), shown[0])
        assertTrue(model.seen[1].getJSONObject(model.seen[1].length() - 1).getString("content").contains("not JSON"))
    }

    @Test
    fun aModelThatNeverStopsIsStopped() {
        val model = Script(*Array(Agent.MAX_STEPS) { toolCall("c$it", "list_flows", "{}") })
        val shown = mutableListOf<ChatItem>()
        Agent(model, Tools(), "sys").send("x", { shown += it })
        assertTrue(shown.last() is ChatItem.Error)
    }

    @Test
    fun aProviderErrorIsSaidInTheChat() {
        val model = ChatModel { _, _ -> throw LlmError("insufficient credits (HTTP 402)") }
        val shown = mutableListOf<ChatItem>()
        Agent(model, Tools(), "sys").send("x", { shown += it })
        assertEquals(listOf(ChatItem.Error("insufficient credits (HTTP 402)")), shown)
    }

    /** A model that reads [window] tokens, or refuses what is longer than [refuses]. */
    private class Small(override val window: Int? = null, val refuses: Int? = null) : ChatModel {
        val seen = mutableListOf<JSONArray>()
        var refused = 0
        override fun complete(messages: JSONArray, tools: JSONArray): JSONObject {
            if (refuses != null && tokens(messages, tools) > refuses) { refused++; throw LlmError("maximum context length", tooLong = true) }
            seen += JSONArray(messages.toString())
            return JSONObject().put("role", "assistant").put("content", "ok")
        }
    }

    private fun talk(turns: Int) = JSONArray().apply {
        for (i in 1..turns) {
            put(JSONObject().put("role", "user").put("content", (if (i == 1) AgentTools.modeNote(AgentMode.CREATE) + "\n" else "") + "question $i"))
            put(toolCall("c$i", "get_canvas", "{}"))
            put(JSONObject().put("role", "tool").put("tool_call_id", "c$i").put("content", "x".repeat(300)))
            put(words("answer $i"))
        }
    }

    private fun starts(a: JSONArray) = a.getJSONObject(1).getString("content")

    /** ⭐ A conversation far longer than the model reads is still answered: the newest turns go, whole, and nothing is taken out of what is kept. */
    @Test
    fun aConversationFarTooLongIsStillAnswered() {
        for (model in listOf(Small(window = 2_000), Small(refuses = 2_000))) {
            val shown = mutableListOf<ChatItem>()
            val a = Agent(model, Tools(), "sys", before = talk(200))
            a.send("the newest", { shown += it })
            assertEquals(listOf<ChatItem>(ChatItem.Assistant("ok")), shown)
            val sent = model.seen.single()
            assertTrue(model.tokens(sent, JSONArray()) <= 2_000)
            val roles = (0 until sent.length()).map { sent.getJSONObject(it).getString("role") }
            assertEquals(listOf("system", "user", "assistant", "tool"), roles.take(4))
            assertEquals("the newest", sent.getJSONObject(sent.length() - 1).getString("content"))
            assertTrue("more than the newest alone", sent.length() > 6)
            assertTrue("the chat's start is still said", starts(sent).startsWith(AgentTools.modeNote(AgentMode.CREATE) + "\nquestion "))
            assertEquals("all of it is kept", 200 * 4 + 2, a.sofar().length())
        }
    }

    /** ⭐ Older turns go in large steps: what is sent begins the same for many messages, which is what the phone's model keeps. */
    @Test
    fun whatIsSentBeginsTheSameForManyMessages() {
        val model = Small(window = 2_000)
        val a = Agent(model, Tools(), "sys", before = talk(200))
        repeat(40) { a.send("next $it", {}) }
        assertTrue("${model.seen.map(::starts).distinct().size} beginnings", model.seen.map(::starts).distinct().size <= 3)
        val refusing = Small(refuses = 2_000)
        val b = Agent(refusing, Tools(), "sys", before = talk(200))
        b.send("first", {})
        val before = refusing.refused
        repeat(20) { b.send("next $it", {}) }
        assertTrue("it does not run into the limit at every message", refusing.refused - before <= 2)
    }

    /** ⚠ The newest turn is never cut: alone too long, the model's refusal is said. */
    @Test
    fun aNewestTurnTooLongByItselfIsSaid() {
        val shown = mutableListOf<ChatItem>()
        Agent(Small(refuses = 100), Tools(), "sys", before = talk(3)).send("y".repeat(3_000), { shown += it })
        assertEquals(listOf<ChatItem>(ChatItem.Error("maximum context length")), shown)
    }

    @Test
    fun aRefusalForLengthIsKnownByItsWords() {
        assertTrue(LlmClient.refusedForLength(400, "This model's maximum context length is 32768 tokens"))
        assertTrue(LlmClient.refusedForLength(400, """{"error":{"code":"context_length_exceeded"}}"""))
        assertTrue(LlmClient.refusedForLength(413, ""))
        assertTrue(!LlmClient.refusedForLength(402, "insufficient credits"))
        assertTrue(!LlmClient.refusedForLength(500, "context length"))
    }

    @Test
    fun theProvidersOwnSentenceIsRead() {
        assertEquals("Invalid API key", LlmClient.providerSays("""{"error":{"message":"Invalid API key","code":401}}"""))
        assertNull(LlmClient.providerSays("<html>bad gateway</html>"))
    }

    @Test
    fun sexualContentWithMinorsIsRefusedAndNothingElseIs() {
        fun r(prompt: String) = AgentTools.refusal(JSONObject().put("flow", "txt2img").put("prompt", prompt))
        assertNotNull(r("nude loli"))
        assertNotNull(r("a 12 year old girl, naked"))
        assertNotNull(r("1girl, little_girl, nude"))
        assertNull(r("a nude woman on a beach, 25 years old"))
        // ⚠⚠ Adult content that merely sounds young is NOT the app's business (the user, 2026-10-08).
        assertNull(r("schoolgirl uniform, nsfw, 1girl, adult"))
        assertNull(r("young woman in lingerie, nsfw"))
        assertNull(r("teen titans cosplay, topless, 21 years old"))
        assertNull(r("a child flying a kite in a park"))
        assertNull(r("a knight in armour"))
        // ⚠ Read in params too, not only the prompt.
        assertNotNull(AgentTools.refusal(JSONObject().put("params", JSONObject().put("prompt", JSONObject().put("prompt", "underage, explicit")))))
    }

    private fun nothing() = JSONObject().put("role", "assistant").put("content", JSONObject.NULL)

    /**
     * ⭐ Review round 3: an empty answer showed nothing, and its null message made the provider refuse every later turn.
     * ⚠ Second reading: left out with nothing in its place, it put two user turns in a row. A note with words stands there.
     */
    @Test
    fun anEmptyAnswerIsSaidAndKeptOutOfTheConversation() {
        val model = Script(nothing(), words("Hello."))
        val agent = Agent(model, Tools(), "sys")
        val shown = mutableListOf<ChatItem>()
        agent.send("hi", { shown += it })
        assertEquals(listOf(ChatItem.Error(Agent.EMPTY_ANSWER)), shown)
        agent.send("hi again", {})
        val sent = model.seen[1].let { all -> (0 until all.length()).map { all.getJSONObject(it) } }
        assertEquals(listOf("system", "user", "assistant", "user"), sent.map { it.getString("role") })
        assertEquals("the empty message itself stays out: what is there has words", Agent.NOTE_NO_ANSWER, sent[2].getString("content"))
    }

    /** ⚠ Some models end a turn that used a tool with an empty answer: the picture is there, and no error is shown. */
    @Test
    fun anEmptyAnswerAfterAToolIsNoError() {
        val shown = mutableListOf<ChatItem>()
        Agent(Script(toolCall("c1", "run_flow", "{}"), nothing()), Tools(), "sys").send("a fox", { shown += it })
        assertTrue(shown.none { it is ChatItem.Error })
    }

    /** ⭐ Review round 3: arguments cut off mid-word went back as they were, and a provider that parses the history refused every later turn. */
    @Test
    fun argumentsThatAreNotJsonDoNotGoBack() {
        val model = Script(toolCall("c1", "run_flow", """{"prompt":"a fo"""), words("Sorry."))
        val tools = Tools()
        Agent(model, tools, "sys").send("a fox", {})
        assertTrue("it did not run", tools.calls.isEmpty())
        val sent = model.seen[1]
        val back = (0 until sent.length()).map { sent.getJSONObject(it) }.first { it.has("tool_calls") }.getJSONArray("tool_calls").getJSONObject(0)
        assertEquals("c1", back.getString("id"))
        assertEquals("{}", back.getJSONObject("function").getString("arguments"))
        assertTrue(sent.getJSONObject(sent.length() - 1).getString("content").contains("not JSON"))
    }

    /** ⚠ A call that names no function is dropped: left in, it has no answer, which providers refuse as well. */
    @Test
    fun aCallThatNamesNoFunctionIsDropped() {
        val calls = JSONArray().put(JSONObject().put("id", "x")).put(toolCall("c1", "run_flow", """{"a":1}""").getJSONArray("tool_calls").getJSONObject(0))
        val kept = Agent.sendable(calls)
        assertEquals(1, kept.length())
        assertEquals("""{"a":1}""", kept.getJSONObject(0).getJSONObject("function").getString("arguments"))
    }

    /** ⭐ Review round 3: the request a Stop cut is not a red line in the chat. */
    @Test
    fun aRequestTheStopCutIsNoError() {
        var stop = false
        val model = ChatModel { _, _ -> stop = true; throw LlmError(LlmClient.STOPPED) }
        val shown = mutableListOf<ChatItem>()
        Agent(model, Tools(), "sys").send("x", { shown += it }, cancelled = { stop })
        assertTrue(shown.isEmpty())
    }

    private fun messages(sent: JSONArray) = (0 until sent.length()).map { sent.getJSONObject(it) }

    /**
     * ⚠ What a chat template that wants user and assistant in turn checks, as the one Mistral publishes does: the system
     * message, the tools' answers and the calls to them aside, the rest goes user, assistant, user.
     */
    private fun takesTurns(sent: JSONArray): Boolean = messages(sent)
        .filterNot { it.getString("role") == "system" || it.getString("role") == "tool" || it.has("tool_calls") }
        .map { it.getString("role") }
        .let { roles -> roles.indices.all { roles[it] == if (it % 2 == 0) "user" else "assistant" } }

    /**
     * ⭐ Review round 3, second reading: a Stop while the model wrote left the person's message last, and the next one made
     * two user turns in a row. A server with such a template refuses that, and every later message, until Clear chat.
     */
    @Test
    fun aMessageAfterAStopIsNotASecondUserTurnInARow() {
        var stop = false
        val seen = mutableListOf<JSONArray>()
        val model = ChatModel { history, _ ->
            seen += JSONArray(history.toString())
            if (seen.size == 1) {
                stop = true
                throw LlmError(LlmClient.STOPPED)
            }
            words("A wolf it is.")
        }
        val agent = Agent(model, Tools(), "sys")
        val shown = mutableListOf<ChatItem>()
        agent.send("a fox", { shown += it }, cancelled = { stop })
        stop = false
        agent.send("no, a wolf", { shown += it }, cancelled = { stop })
        val sent = messages(seen[1])
        assertEquals(listOf("system", "user", "assistant", "user"), sent.map { it.getString("role") })
        assertEquals(Agent.NOTE_STOPPED, sent[2].getString("content"))
        // ⭐ Each message as it was typed, and once: the two are not joined into one.
        assertEquals(listOf("a fox", "no, a wolf"), sent.filter { it.getString("role") == "user" }.map { it.getString("content") })
        // ⭐ The note is for the model only: the chat shows no answer the model never gave.
        assertEquals(listOf<ChatItem>(ChatItem.Assistant("A wolf it is.")), shown)
    }

    /** ⚠ Cut after a tool's answer, there is no message of the person's to close, and such a template skips the tool's: still closed. */
    @Test
    fun aTurnStoppedAfterAToolIsClosedToo() {
        var stop = false
        val tools = object : ToolBox {
            override val specs = JSONArray()
            override fun call(name: String, args: JSONObject): ToolResult {
                stop = true
                return ToolResult(JSONObject().put("ok", true))
            }
        }
        val model = Script(toolCall("c1", "run_flow", "{}"), words("A wolf it is."))
        val agent = Agent(model, tools, "sys")
        agent.send("a fox", {}, cancelled = { stop })
        assertEquals("the model is not asked again after the Stop", 1, model.seen.size)
        stop = false
        agent.send("no, a wolf", {})
        val sent = messages(model.seen[1])
        assertEquals(listOf("system", "user", "assistant", "tool", "assistant", "user"), sent.map { it.getString("role") })
        assertEquals(Agent.NOTE_STOPPED, sent[4].getString("content"))
        assertTrue(takesTurns(model.seen[1]))
    }

    /** ⭐ However a turn ends, the next message's request takes turns: a failed request, an empty answer, out of steps, an answer. */
    @Test
    fun noEndingLeavesTwoUserTurnsInARow() {
        val fails = JSONObject()
        val endings = mapOf(
            "a failed request" to listOf(fails),
            "an empty answer" to listOf(nothing()),
            "a failed request after a tool" to listOf(toolCall("c1", "run_flow", "{}"), fails),
            "an empty answer after a tool" to listOf(toolCall("c1", "run_flow", "{}"), nothing()),
            "out of steps" to List(Agent.MAX_STEPS) { toolCall("c$it", "list_flows", "{}") },
            "an answer" to listOf(words("Here.")),
            "an answer after a tool" to listOf(toolCall("c1", "run_flow", "{}"), words("Here.")),
        )
        for ((ending, replies) in endings) {
            val left = ArrayDeque(replies + words("Then."))
            val seen = mutableListOf<JSONArray>()
            val model = ChatModel { history, _ ->
                seen += JSONArray(history.toString())
                left.removeFirst().also { if (it === fails) throw LlmError("HTTP 500") }
            }
            val agent = Agent(model, Tools(), "sys")
            agent.send("a fox", {})
            assertEquals("$ending: the first turn is over", replies.size, seen.size)
            agent.send("and a wolf", {})
            assertTrue("$ending: ${seen.last()}", takesTurns(seen.last()))
            assertEquals(ending, "and a wolf", messages(seen.last()).last().getString("content"))
        }
    }
}
