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
        val json = """{"choices":[{"message":{"role":"assistant","content":"Fine."}}]}"""
        c.getOutputStream().apply {
            write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${json.length}\r\nConnection: close\r\n\r\n$json".toByteArray())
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
}
