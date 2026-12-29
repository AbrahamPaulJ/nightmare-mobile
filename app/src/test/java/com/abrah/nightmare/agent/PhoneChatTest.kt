package com.abrah.nightmare.agent

import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.DeviceProbe
import com.abrah.nightmare.HarnessViewModel
import com.abrah.nightmare.ModelCatalog
import com.abrah.nightmare.R
import com.abrah.nightmare.sparseFile
import com.abrah.nightmare.ui.canSaveSetup
import com.abrah.nightmare.vlm.Asks
import com.abrah.nightmare.vlm.PhoneChat
import com.abrah.nightmare.vlm.PromptSources
import com.abrah.nightmare.vlm.VisionDescriber
import com.abrah.nightmare.vlm.VisionPrompts
import com.abrah.nightmare.vlm.VlmEngine
import java.io.File
import java.io.IOException
import kotlinx.coroutines.cancel
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** ⭐ The Chat on the model on this phone: who it is offered to, its download, and an answer's way back into the agent. */
@RunWith(RobolectricTestRunner::class)
class PhoneChatTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val prefs get() = app.getSharedPreferences("nightmare_agent", 0)

    @Before @After
    fun clean() {
        ModelCatalog.root(app).deleteRecursively()
        VlmEngine.dir(app).deleteRecursively()
        VisionDescriber.chatStub = null
        prefs.edit().clear().commit()
    }

    private fun model() = PhoneChat.source(app).let { sparseFile(it.model, it.modelBytes) }

    private fun engine() {
        val dir = VlmEngine.dir(app).apply { mkdirs() }
        for ((name, bytes) in VlmEngine.FILES) sparseFile(File(dir, name), bytes)
        File(dir, ".vlm-engine").writeText(VlmEngine.URL)
    }

    private fun caps(arch: Int, soc: String) = DeviceProbe.Caps(arch = arch, vtcmMb = 8, measured = true, soc = soc, qualcomm = true)

    @Test
    fun offeredFromThe8Gen3Up() {
        assertTrue(PhoneChat.offeredOn(true, caps(75, "SM8650")))
        assertTrue(PhoneChat.offeredOn(true, caps(79, "SM8750")))
        assertFalse(PhoneChat.offeredOn(true, caps(73, "SM8550")))
        assertFalse("no room or no engine for its cores", PhoneChat.offeredOn(false, caps(79, "SM8750")))
        assertFalse(PhoneChat.offeredOn(true, null))
    }

    /** ⭐ The Chat only: neither Enhance nor Describe finds it. */
    @Test
    fun enhanceAndDescribeDoNotSeeIt() {
        model()
        engine()
        assertTrue(PhoneChat.isInstalled(app))
        assertFalse(VisionDescriber.canEnhance(app))
        assertFalse(VisionDescriber.canDescribe(app))
        assertTrue(VisionDescriber.enhanceChoices(app).isEmpty())
        assertEquals("the engine is the Chat's here, no part of a stopped download", 0L, VisionDescriber.leftBytes(app))
    }

    /** ⚠ Both prompt models run on one engine: it goes with the last of them. */
    @Test
    fun theEngineGoesWithTheLastModel() {
        model()
        engine()
        VisionDescriber.delete(app)
        assertTrue(PhoneChat.isInstalled(app))
        PhoneChat.delete(app)
        assertFalse(PhoneChat.filesHere(app))
        assertFalse(VlmEngine.isInstalled(app))
        // An image model's encoder still needs it.
        model()
        engine()
        sparseFile(File(ModelCatalog.root(app), "krea2_turbo/llm.gguf"), PromptSources.VL4B.bytes)
        PhoneChat.delete(app)
        assertTrue(VlmEngine.isInstalled(app))
    }

    @Test
    fun savingItOrSendingWithoutTheModelAsksForTheDownload() {
        val vm = HarnessViewModel(app)
        try {
            vm.saveChatSetup(SetupInput(Provider.PHONE, "", PhoneChat.label, null, "", null))
            assertTrue(vm.agent.config.ready)
            val asked = HarnessViewModel.MissingModel.Describe(PhoneChat, forChat = true)
            assertEquals(asked, vm.missingModel)
            vm.dismissMissingModel()
            assertNull(vm.missingModel)
            assertFalse("the box keeps the words", vm.sendChat("a fox"))
            assertEquals(asked, vm.missingModel)
            assertTrue(vm.agent.items.isEmpty())
        } finally {
            vm.viewModelScope.cancel()
        }
    }

    /** ⭐ Trying the phone's model costs nobody their key: some providers show one once. */
    @Test
    fun theProvidersKeyStaysThroughATry() {
        prefs.edit().putString("provider", "OPENROUTER").putString("base", Provider.OPENROUTER.baseUrl).putString("key", "sealed").commit()
        AgentConfig.save(app, Provider.PHONE, "", PhoneChat.label, null, "")
        val c = AgentConfig.load(app)
        assertTrue(c.ready)
        assertTrue(c.keySavedFor(Provider.OPENROUTER, Provider.OPENROUTER.baseUrl))
        assertFalse(c.keySavedFor(Provider.XAI, Provider.XAI.baseUrl))
        AgentConfig.save(app, Provider.OPENROUTER, "", "some/model", null, "")
        assertTrue(AgentConfig.load(app).ready)
        assertTrue(canSaveSetup(Provider.PHONE, "", "", "", c))
    }

    private val tools = JSONArray("""[{"type":"function","function":{"name":"run","parameters":{"type":"object","properties":{}}}}]""")
    private fun user(t: String) = JSONArray().put(JSONObject().put("role", "system").put("content", "Be short.")).put(JSONObject().put("role", "user").put("content", t))

    @Test
    fun anAnswerIsAProvidersMessage() {
        var seen: VisionPrompts.Ask? = null
        VisionDescriber.chatStub = { seen = it; "Running.\n\n<tool_call>\n<function=run>\n</function>\n</tool_call>" }
        val m = PhoneChatModel(app) { false }.complete(user("go"), tools)
        assertEquals("Running.", m.getString("content"))
        assertEquals("run", m.getJSONArray("tool_calls").getJSONObject(0).getJSONObject("function").getString("name"))
        assertEquals("go", seen!!.user)
        assertTrue(seen!!.system.startsWith("# Tools") && seen!!.system.endsWith("Be short."))
        assertEquals("one size for every turn, or each loads the model again", PhoneChatModel.CONTEXT, PromptSources.ctxFor(seen!!))
    }

    @Test
    fun aChatTooLongIsSaidInWords() {
        VisionDescriber.chatStub = { throw IOException("the prompt is 17000 tokens, more than the context's 16384") }
        val e = assertThrows(LlmError::class.java) { PhoneChatModel(app) { false }.complete(user("go"), tools) }
        assertEquals(app.getString(R.string.chat_phone_full), e.message)
    }

    /** ⭐ Two at work at once: the agent's question and the person's Enhance. Each Cancel is its own. */
    @Test
    fun theChatsStopAndEnhancesCancelLeaveEachOtherAlone() {
        val asks = Asks()
        val enhance = asks.next()
        val chat = asks.nextOfChat()
        assertTrue("the dialog still follows Enhance", asks.shows(enhance))
        assertFalse(asks.shows(chat))
        asks.cancel(chat)
        assertTrue(asks.isCancelled(chat))
        assertFalse(asks.isCancelled(enhance))
        val next = asks.nextOfChat()
        asks.cancel()
        assertTrue(asks.isCancelled(enhance))
        assertFalse(asks.isCancelled(next))
    }
}
