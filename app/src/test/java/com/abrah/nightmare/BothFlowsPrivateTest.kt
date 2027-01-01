package com.abrah.nightmare

import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.agent.AgentSession
import com.abrah.nightmare.agent.ChatItem
import com.abrah.nightmare.agent.VmCanvasHost
import com.abrah.nightmare.api.ApiCore
import com.abrah.nightmare.canvas.Workflow
import com.abrah.nightmare.canvas.defaultWorkflow
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * ⭐⭐ Every log that leaves the phone goes to strangers, and there are two flows, the open one and the Chat's (2026-12-31). Neither one's prompt may
 * be in any of them. ⚠ Neither flow RUNS here: a prompt that ran is hidden by [RunFacts] too, and would pass with a flow left out.
 */
@RunWith(RobolectricTestRunner::class)
class BothFlowsPrivateTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val vm = HarnessViewModel(app)

    private val open = "a lighthouse keeper feeding otters"
    private val chats = "seven brass kettles under a willow"
    /** What an engine or a provider may quote, with a word that must stay: the log is not simply emptied. */
    private val quoted = "could not read: $open / $chats / KEPT"

    private fun flow(prompt: String): Workflow = defaultWorkflow().let { w ->
        w.copy(graph = w.graph.withParams(w.graph.nodes.first { it.type == PromptNode.name }.id, mapOf("prompt" to prompt)))
    }

    @Before
    fun bothFlowsHaveAPrompt() {
        RunFacts.begin(Graph(emptyList()))
        vm.updateCanvas(vm.canvas.copy(workflow = flow(open)))
        vm.chatDesk.canvas = vm.chatDesk.canvas.copy(workflow = flow(chats))
    }

    @After
    fun end() {
        vm.viewModelScope.cancel()
        RunFacts.begin(Graph(emptyList()))
    }

    private fun clean(where: String, log: String) {
        assertTrue("$where has what was said: $log", "KEPT" in log)
        assertFalse("$where has the open flow's prompt: $log", open in log)
        assertFalse("$where has the Chat's prompt: $log", chats in log)
    }

    @Test
    fun theErrorReport() {
        vm.history.say(quoted, bad = true)
        clean("the report's message", vm.errorReport(quoted))
        clean("the report's run", vm.errorReport(null))
    }

    @Test
    fun theCrashReport() =
        clean("the crash window", vm.crashWords(CrashReport.Report(0L, quoted, doing = quoted, trace = quoted)))

    @Test
    fun thePromptModelsReport() =
        clean("Enhance's report", vm.promptModelReport("Enhance", quoted, java.io.IOException(quoted), emptyList()))

    @Test
    fun theRunsLinesInTheChatsLog() {
        vm.history.starts(emptyList())
        vm.history.node("image", quoted, bad = true)
        clean("the run's lines", vm.runLinesToShare().joinToString("\n"))
    }

    @Test
    fun theChatsOwnError() {
        val core = ApiCore(app, HarnessOps(app, object : HarnessOps.Sink { override fun say(text: String, bad: Boolean) {} }), "agent")
        val session = AgentSession(app, core, VmCanvasHost(vm) { it() }, vm.viewModelScope)
        val e = session.withLog(ChatItem.Error(quoted), null, java.io.IOException(quoted)) as ChatItem.Error
        clean("the Chat's error", e.log!!)
    }
}
