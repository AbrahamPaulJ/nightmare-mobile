package com.abrah.nightmare.agent

import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.PickedFiles
import java.io.File
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** ⭐ The conversation is there after the app was closed, until it is cleared ([ChatStore]). */
@RunWith(RobolectricTestRunner::class)
class ChatStoreTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val store = ChatStore(app)
    private val talk = File(File(app.filesDir, PickedFiles.CHAT), "talk.json")

    private fun picture(name: String) = File(File(app.filesDir, "agent"), name).apply { parentFile!!.mkdirs(); writeText(name) }
    private fun flow(of: File) = File(talk.parentFile, ChatStore.flowName(of.path) + ".json").apply { parentFile!!.mkdirs(); writeText("{}") }
    private fun message(role: String, text: String) = JSONObject().put("role", role).put("content", text)
    private fun kept(vararg i: ChatItem) = ChatStore.Kept(i.toList(), JSONArray().put(message("user", "a fox")))

    @Test
    fun everyKindOfLineComesBack() {
        val one = picture("results/run_1/output.png")
        val clip = picture("clip.mp4")
        val items = listOf(
            ChatItem.User("a fox"), ChatItem.Assistant("Here."), ChatItem.Tool("run", "", true), ChatItem.Picture(one.path, clip.path, "output", "img_1"),
            ChatItem.Picture(one.path), ChatItem.Took(9_000, 2_000, 1, 0, "log", "runs"), ChatItem.Took(9_000, null, 0, 0, "log"), ChatItem.Error("no", "why"),
            ChatItem.Error("no"), ChatItem.Ask(3, "Delete?", listOf("Delete", "Cancel"), 0), ChatItem.Log(listOf("a", "b")),
        )
        val attached = picture("att_2")
        store.put(1) { ChatStore.Kept(items, JSONArray().put(message("user", "a fox")), mapOf("attachment:1" to one.path), AgentMode.EDIT, "not sent", attached.path) }
        val back = store.read()!!
        assertEquals(items, back.items)
        assertEquals("a fox", back.history.getJSONObject(0).getString("content"))
        assertEquals(mapOf("attachment:1" to one.path), back.attachments)
        assertEquals(AgentMode.EDIT, back.mode)
        assertEquals("not sent", back.draft)
        assertEquals(attached.path, back.attached)
    }

    @Test
    fun whatIsGoneIsLeftOutAndAnOpenQuestionIsAnsweredCancel() {
        val one = picture("run_1.png")
        store.put(1) { kept(ChatItem.Picture(one.path, "/gone.mp4"), ChatItem.Picture("/gone.png"), ChatItem.Ask(1, "Delete?", listOf("Delete", "Cancel"))) }
        assertEquals(listOf(ChatItem.Picture(one.path), ChatItem.Ask(1, "Delete?", listOf("Delete", "Cancel"), 1)), store.read()!!.items)
    }

    @Test
    fun aDamagedFileIsSetAsideAndWhatItNamesIsNotSwept() {
        val one = picture("run_1.png")
        store.put(1) { kept(ChatItem.Picture(one.path)) }
        talk.writeText(talk.readText().dropLast(5))
        val made = flow(one)
        assertNull(store.read())
        assertFalse(talk.exists())
        store.sweep(null)
        assertTrue(one.exists())
        assertTrue(made.exists())
    }

    @Test
    fun theSweepTakesOnlyWhatNoLineNames() {
        val shown = picture("results/run_1/output.png")
        val other = picture("results/run_2/output.png")
        val loose = picture("att_9")
        val flows = listOf(shown, other).map(::flow)
        store.put(1) { kept(ChatItem.Picture(shown.path)) }
        store.sweep(store.read())
        assertTrue(shown.exists())
        assertEquals(listOf(false, false), listOf(other, loose).map { it.exists() })
        assertEquals(listOf(true, false), flows.map { it.exists() })
    }

    @Test
    fun clearDeletesAllOfItAndALateWriteBringsNothingBack() {
        val one = picture("run_1.png")
        val made = flow(one)
        val own = File(talk.parentFile, "current.json").apply { writeText("{}") }
        store.put(1) { kept(ChatItem.Picture(one.path)) }
        store.clear(3)
        store.put(2) { kept(ChatItem.User("late")) }
        assertEquals(listOf(false, false, false), listOf(talk, one, made).map { it.exists() })
        assertTrue("the Chat's own flow stays", own.exists())
        assertNull(store.read())
    }

    @Test
    fun anOlderStateIsDroppedOnlyOnceANewerOneIsWritten() {
        fun said() = store.read()?.items
        runCatching { store.put(3) { error("the storage is full") } }
        store.put(2) { kept(ChatItem.User("older")) }
        assertEquals("an older one is better than none", listOf(ChatItem.User("older")), said())
        store.put(4) { kept(ChatItem.User("newer")) }
        store.put(3) { kept(ChatItem.User("late")) }
        assertEquals("never over a newer", listOf(ChatItem.User("newer")), said())
    }

    /** ⚠ Providers refuse a call with no answer after it. */
    @Test
    fun aCallCutByTheEndOfTheAppIsAnswered() {
        val calls = JSONArray().put(JSONObject().put("id", "a").put("function", JSONObject().put("name", "run").put("arguments", "{}")))
            .put(JSONObject().put("id", "b").put("function", JSONObject().put("name", "run").put("arguments", "{}")))
        val before = JSONArray().put(message("user", "a fox")).put(JSONObject().put("role", "assistant").put("content", JSONObject.NULL).put("tool_calls", calls))
            .put(JSONObject().put("role", "tool").put("tool_call_id", "a").put("content", "{}"))
        val nothing = object : ToolBox {
            override val specs = JSONArray()
            override fun call(name: String, args: JSONObject) = ToolResult(JSONObject())
        }
        val model = object : ChatModel { override fun complete(messages: JSONArray, tools: JSONArray) = message("assistant", "ok") }
        val a = Agent(model, nothing, "the system", before = before)
        assertEquals(listOf("system", "user", "assistant", "tool", "tool"), (0 until a.history.length()).map { a.history.getJSONObject(it).getString("role") })
        assertEquals("b", a.history.getJSONObject(4).getString("tool_call_id"))
        a.send("go on", emit = {})
        assertEquals("the system prompt is not kept", "user", a.sofar().getJSONObject(0).getString("role"))
        assertEquals("ok", a.sofar().let { it.getJSONObject(it.length() - 1) }.getString("content"))
    }
}
