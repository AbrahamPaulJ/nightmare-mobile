package com.abrah.nightmare.agent

import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.HarnessOps
import com.abrah.nightmare.HarnessViewModel
import com.abrah.nightmare.api.ApiCore
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** ⭐ Saving the chat's setup starts a new conversation only when the setup changed, read off what the provider is sent. */
@RunWith(RobolectricTestRunner::class)
class AgentSetupTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val core = ApiCore(app, HarnessOps(app, object : HarnessOps.Sink {
        override fun say(text: String, bad: Boolean) {}
    }), "agent")
    private val session = AgentSession(app, core, VmCanvasHost(HarnessViewModel(app)) { it() }, scope)

    /** Each request's body, in order. */
    private val sent = CopyOnWriteArrayList<String>()

    /** What the provider answers: the status line's end and the body. */
    @Volatile private var answers = "200 OK" to """{"choices":[{"message":{"role":"assistant","content":"Fine."}}]}"""
    /** …and before that, once each. */
    private val next = java.util.concurrent.ConcurrentLinkedQueue<Pair<String, String>>()
    private val server = ServerSocket(0, 16, java.net.InetAddress.getLoopbackAddress()).also { s ->
        Thread {
            while (true) {
                val c = runCatching { s.accept() }.getOrNull() ?: break
                runCatching { c.use(::serve) }
            }
        }.apply { isDaemon = true }.start()
    }

    @After fun end() {
        server.close()
        scope.cancel()
    }

    private fun serve(c: java.net.Socket) {
        val reader = c.getInputStream().bufferedReader(Charsets.ISO_8859_1)
        var length = 0
        while (true) {
            val line = reader.readLine() ?: return
            if (line.isEmpty()) break
            if (line.startsWith("Content-Length:", ignoreCase = true)) length = line.substringAfter(':').trim().toInt()
        }
        val body = StringBuilder()
        while (body.length < length) body.append(reader.read().takeIf { it >= 0 }?.toChar() ?: return)
        sent += body.toString()
        val (status, json) = next.poll() ?: answers
        c.getOutputStream().apply {
            write("HTTP/1.1 $status\r\nContent-Type: application/json\r\nContent-Length: ${json.length}\r\nConnection: close\r\n\r\n$json".toByteArray())
            flush()
        }
    }

    private fun setup(model: String = "m", instructions: String = "", profile: String? = null) = session.saveConfig(
        SetupInput(Provider.CUSTOM, "http://127.0.0.1:${server.localPort}/v1", model, null, instructions, profile),
    )

    /** Says [text] and returns what the provider was sent for it. */
    private fun say(text: String): String {
        val before = sent.size
        session.send(text)
        repeat(4_000) {
            shadowOf(Looper.getMainLooper()).idle()
            if (!session.busy) {
                assertEquals("${session.items.toList()}", before + 1, sent.size)
                return sent.last()
            }
            Thread.sleep(5)
        }
        throw AssertionError("the chat never answered")
    }

    /**
     * ⭐⭐ (Abraham, 2026-12-31: "Why error but no log share?") A provider's failure has its log: the model, the HTTP code, the steps.
     * ⚠⚠ A refusal that quotes the key, the address and the person's own words brings none of them into it.
     */
    @Test
    fun aProvidersFailureHasALogWithNothingPrivateInIt() {
        setup(model = "/home/me/models/qwen.gguf", instructions = "Always paint in teal")
        say("a lighthouse at dusk")
        assertTrue("an answer has no error", session.items.none { it is ChatItem.Error })
        val port = server.localPort
        answers = "401 Unauthorized" to """{"error":{"message":"Incorrect API key provided: sk-ab****yz at http://127.0.0.1:$port/v1 for 'a red fox in deep snow' Always paint in teal"}}"""
        say("a red fox in deep snow")
        val e = session.items.filterIsInstance<ChatItem.Error>().single()
        assertTrue(e.text, "Incorrect API key" in e.text)
        val log = e.log!!
        for (s in listOf("Nightmare error report", "Incorrect API key provided", "phone: ", "chip: ", "Android ", "RAM: ", "asked by: the Chat", "chat model: qwen.gguf · own server", "POST /chat/completions: HTTP 401", "no answer"))
            assertTrue("$s in\n$log", s in log)
        for (s in listOf("sk-ab", "127.0.0.1", "$port", "red fox", "lighthouse", "teal", "/home/me")) assertFalse("$s in\n$log", s in log)

        // Nobody there at all.
        server.close()
        session.send("and now?")
        repeat(4_000) { shadowOf(Looper.getMainLooper()).idle(); if (session.busy) Thread.sleep(5) }
        val gone = session.items.filterIsInstance<ChatItem.Error>().last().log!!
        assertTrue(gone, "not reached, ConnectException" in gone && "127.0.0.1" !in gone)
    }

    private fun calls(tool: String, args: String) = "200 OK" to JSONObject().put("choices", org.json.JSONArray().put(JSONObject().put("message", JSONObject()
        .put("role", "assistant").put("content", JSONObject.NULL).put("tool_calls", org.json.JSONArray().put(JSONObject().put("id", "c1").put("type", "function")
            .put("function", JSONObject().put("name", tool).put("arguments", args))))))).toString()

    /** ⚠ Written by hand: a sealed key needs the phone's keystore. What is stored here does not open, so a search finds no key and sends nothing. */
    private fun aSearchKeyIsStored() = app.getSharedPreferences("nightmare_agent", 0).edit().putString("search_key_TAVILY", "sealed").commit()

    private fun search(on: Boolean) = session.saveConfig(
        SetupInput(Provider.CUSTOM, "http://127.0.0.1:${server.localPort}/v1", "m", null, "", null, SearchInput(on, WebSearch.WebProvider.TAVILY, null)),
    )

    /** ⭐ Web search switched on or off: the model is told at the next message, and the conversation goes on. */
    @Test
    fun webSearchIsToldOnlyWhileItIsOnAndKeepsTheConversation() {
        setup()
        assertFalse("off at first", "web_search" in say("a red fox"))
        aSearchKeyIsStored()
        search(true)
        say("in the snow").let { assertTrue(it, "web_search" in it && "a red fox" in it) }
        assertTrue("still told", "web_search" in say("and now?"))
        search(false)
        say("at night").let { assertTrue(it, "web_search" !in it && "a red fox" in it && "in the snow" in it) }
    }

    /**
     * ⭐ A search that failed stands in the chat with its reason and its log.
     * ⚠⚠ No word of the search in that log, nor in the one of a later failure that quotes it.
     */
    @Test
    fun aFailedSearchHasALogWithoutTheSearch() {
        setup()
        aSearchKeyIsStored()
        search(true)
        next += calls("web_search", """{"query":"Zorblatt festival tickets"}""")
        fun toTheEnd(text: String) {
            session.send(text)
            repeat(4_000) { shadowOf(Looper.getMainLooper()).idle(); if (session.busy) Thread.sleep(5) }
            assertFalse(session.busy)
        }
        toTheEnd("when is it?")
        val e = session.items.filterIsInstance<ChatItem.Error>().single()
        assertEquals(app.getString(com.abrah.nightmare.R.string.web_no_key, "Tavily"), e.text)
        assertTrue(e.log!!, "No key is saved for Tavily" in e.log!! && "tool web_search" in e.log!!)
        assertFalse(e.log!!, "Zorblatt" in e.log!!)
        assertTrue("the model hears of it too", "no key is saved for Tavily" in sent.last())

        next += "500 Oops" to """{"error":{"message":"cannot read Zorblatt festival tickets"}}"""
        toTheEnd("and now?")
        val later = session.items.filterIsInstance<ChatItem.Error>().last().log!!
        assertTrue(later, "cannot read" in later)
        assertFalse(later, "Zorblatt" in later)
    }

    /** ⭐ What the three searching tools were asked and what strangers wrote back is private; the app's own words in it are not. */
    @Test
    fun whatWasSearchedAndFoundIsPrivate() {
        fun asked(id: String, tool: String, args: String) = JSONObject().put("role", "assistant").put("tool_calls", org.json.JSONArray()
            .put(JSONObject().put("id", id).put("function", JSONObject().put("name", tool).put("arguments", args))))
        fun told(id: String, json: String) = JSONObject().put("role", "tool").put("tool_call_id", id).put("content", json)
        val words = ChatLog.searched(org.json.JSONArray()
            .put(asked("1", "web_search", """{"query":"the query"}""")).put(told("1", """{"engine":"Tavily","results":[{"title":"the title","url":"https://a.b","snippet":"the snippet"}]}"""))
            .put(asked("2", "search_loras", """{"query":"pixel art"}""")).put(told("2", """{"family":"SDXL","hits":[{"source":"huggingface","id":"someone/pixel-thing","name":"Pixel Thing","versions":[{"id":"12345","trigger":["pxl style"]}]}]}"""))
            .put(asked("3", "civitai_settings", """{"query":"some model"}""")).put(told("3", """{"example_prompts":["a knight in rain"]}"""))
            .put(asked("4", "list_models", "{}")).put(told("4", """{"models":[{"id":"absolutereality"}]}"""))
            .put(asked("6", "civitai_settings", """{"query":"other model"}""")).put(told("6", """{"error":"\"Found Name\" has no versions"}"""))
            .put(asked("7", "web_search", "{}")).put(told("7", """{"error":"Tavily answered HTTP 500"}"""))
            .put(asked("5", "web_search", "not json")).put(told("5", "")))
        assertEquals(setOf("the query", "the title", "https://a.b", "the snippet", "pixel art", "Pixel Thing", "pxl style", "some model", "a knight in rain", "someone/pixel-thing", "other model", "\"Found Name\" has no versions"), words.toSet())
        assertTrue(ChatLog.searched(null).isEmpty())
    }

    /** The words in the box are the conversation's: Clear chat empties it. */
    @Test
    fun clearChatEmptiesTheBox() {
        session.draft = "a fox in"
        setup()
        assertEquals("a setup saved meanwhile leaves them", "a fox in", session.draft)
        session.newChat()
        assertEquals("", session.draft)
    }

    /** ⭐ With no setup nothing is sent, and the box is told so: it keeps the words. */
    @Test
    fun aSendWithoutASetupIsNotSent() {
        setup(model = "")
        assertFalse(session.send("a fox in snow"))
        assertTrue(session.items.single() is ChatItem.Error)
        assertFalse("nothing to send", session.send("  "))
        assertTrue(sent.isEmpty())
        setup()
        say("a fox in snow")
    }

    @Test
    fun savingTheSameSetupKeepsTheConversation() {
        setup()
        say("a red fox")
        setup()
        assertTrue("saved unchanged", "a red fox" in say("make it blue"))
        // ⭐ Giving the setup a name changes nothing the model sees, nor does picking that same setup.
        setup(profile = "home")
        session.useProfile("home")
        assertTrue("named and picked", "a red fox" in say("now green"))
    }

    /**
     * ⚠ Second reading: with only the two changes this passed when EVERY save forgot the chat, the fault itself. Each change
     * now follows a save of the same setup that must keep the chat, so what is forgotten is the change's doing.
     */
    @Test
    fun aChangedSetupStartsAFreshConversation() {
        setup()
        say("a red fox")
        setup()
        assertTrue("a save alone forgets nothing", "a red fox" in say("in the snow"))
        setup(model = "m2")
        assertFalse("another model", "a red fox" in say("a grey owl"))
        setup(model = "m2")
        assertTrue("the same model saved again", "a grey owl" in say("at night"))
        setup(model = "m2", instructions = "Answer in rhyme")
        assertFalse("other instructions", "a grey owl" in say("a black cat"))
    }

    /** ⭐ A "yes" is held against the answer that stood right before it, for the upscale the chat offers. */
    @Test
    fun theSessionKnowsTheAnswerAMessageIsAbout() {
        setup()
        answers = "200 OK" to """{"choices":[{"message":{"role":"assistant","content":"Here is your cow. Shall I upscale it?"}}]}"""
        say("a cow")
        assertEquals(null, session.offered)
        answers = "200 OK" to """{"choices":[{"message":{"role":"assistant","content":"Done."}}]}"""
        say("yes")
        assertEquals("Here is your cow. Shall I upscale it?", session.offered)
        say("thanks")
        assertEquals("Done.", session.offered)
    }
}
