package com.abrah.nightmare.agent

import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.HarnessOps
import com.abrah.nightmare.HarnessViewModel
import com.abrah.nightmare.api.ApiCore
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** ⭐ Review round 3: what the chat's Stop leaves on the screen. */
@RunWith(RobolectricTestRunner::class)
class AgentSessionStopTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val core = ApiCore(app, HarnessOps(app, object : HarnessOps.Sink {
        override fun say(text: String, bad: Boolean) {}
    }), "agent")
    private val session = AgentSession(app, core, VmCanvasHost(HarnessViewModel(app)) { it() }, scope)

    @After fun end() = scope.cancel()

    private fun until(done: () -> Boolean) {
        repeat(2_000) {
            shadowOf(Looper.getMainLooper()).idle()
            if (done()) return
            Thread.sleep(5)
        }
    }

    private fun question() = session.items.filterIsInstance<ChatItem.Ask>().singleOrNull()

    /** Asks off the main thread, as the agent does, and returns once the question is on the screen. */
    private fun asked(): CompletableFuture<Int> {
        val said = CompletableFuture<Int>()
        Thread { said.complete(session.ask("Delete the LoRA?", listOf(AgentTools.DELETE, AgentTools.CANCEL))) }
            .apply { isDaemon = true }.start()
        until { question() != null }
        return said
    }

    /** ⭐ The buttons go with the question: a tap on Delete after Stop said "Delete" and deleted nothing. */
    @Test
    fun aQuestionTheStopAnsweredHasNoLiveButtons() {
        val said = asked()
        session.stop()
        assertEquals(AgentTools.CANCEL, said.get(20, TimeUnit.SECONDS))
        until { question()?.answer != null }
        assertEquals(1, question()?.answer)
        // ⚠ A tap that was already on its way does not rewrite what happened.
        session.answer(question()!!.id, 0)
        assertEquals(1, question()?.answer)
    }

    @Test
    fun aTappedAnswerIsTheOneKept() {
        val said = asked()
        session.answer(question()!!.id, 0)
        assertEquals(AgentTools.DELETE, said.get(20, TimeUnit.SECONDS))
        repeat(5) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(5) }
        assertEquals(0, question()?.answer)
        assertTrue(session.items.none { it is ChatItem.Error })
    }

    /** ⭐ In another language the buttons have other words and mean the same: they were English, and compared by their words. */
    @Test
    @org.robolectric.annotation.Config(qualifiers = "ru")
    fun aTranslatedButtonIsTheSameAnswer() {
        val said = asked()
        assertEquals(listOf("Удалить", "Отмена"), question()!!.options)
        session.answer(question()!!.id, 0)
        assertEquals(AgentTools.DELETE, said.get(20, TimeUnit.SECONDS))
    }
}
