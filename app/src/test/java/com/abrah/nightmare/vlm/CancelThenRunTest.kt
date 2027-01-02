package com.abrah.nightmare.vlm

import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.Message
import android.os.Messenger
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.BackendProcess
import com.abrah.nightmare.Graph
import com.abrah.nightmare.HarnessOps
import com.abrah.nightmare.Node
import java.util.concurrent.CancellationException
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowProcess

/**
 * ⭐ Audit A14-4 and A14-2: the app's real question ([VisionDescriber.rewrite]) and a Run's real start
 * ([HarnessOps.ensureBackendFor]), with only the `:vlm` process stood in for: a messenger, and what Android lists.
 */
@RunWith(RobolectricTestRunner::class)
class CancelThenRunTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val got = CopyOnWriteArrayList<Int>()
    /** Each question's word on the NPU's matrix unit, as the `:vlm` process gets it. */
    private val matrixOff = CopyOnWriteArrayList<Boolean>()
    /** Null: still loading, no answer comes. */
    @Volatile private var answer: String? = null
    /** Says that the question's turn has come, as [VlmService] does. */
    @Volatile private var takes = false
    private val thread = HandlerThread("fake-vlm").apply { start() }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val ops = HarnessOps(ctx, object : HarnessOps.Sink { override fun say(text: String, bad: Boolean) {} })

    @Before
    fun start() {
        val fake = Messenger(object : Handler(thread.looper) {
            override fun handleMessage(msg: Message) {
                got += msg.what
                if (msg.what == VlmService.MSG_DESCRIBE) matrixOff += msg.data.getBoolean(VlmService.K_MATRIX_OFF)
                if (takes && msg.what == VlmService.MSG_DESCRIBE) msg.replyTo.send(Message.obtain(null, VlmService.MSG_TAKEN))
                val text = answer ?: return
                if (msg.what == VlmService.MSG_DESCRIBE) {
                    msg.replyTo.send(Message.obtain(null, VlmService.MSG_DONE).apply { data = Bundle().apply { putString(VlmService.K_TEXT, text) } })
                }
            }
        })
        shadowOf(ctx as android.app.Application)
            .setComponentNameAndServiceForBindService(ComponentName(ctx, VlmService::class.java), fake.binder)
    }

    @After
    fun stop() {
        scope.cancel()
        thread.quitSafely()
        vlmProcess(ctx, null)
        VisionDescriber.appContext = null
        BackendProcess.lastRefusal = null
    }

    private fun until(what: String, ok: () -> Boolean) {
        repeat(500) {
            shadowOf(Looper.getMainLooper()).idle()
            if (ok()) return
            Thread.sleep(10)
        }
        throw AssertionError("never: $what")
    }

    private fun ask(): () -> Result<String>? {
        var out: Result<String>? = null
        Thread { out = runCatching { VisionDescriber.rewrite(ctx, VisionPrompts.Ask("system", "user", maxTokens = 50)) } }.start()
        return { out }
    }

    /** [HarnessOps.ensureBackend]'s first line clears the last refusal: that is where the checkpoint's launch begins. */
    private fun runStarts(): () -> Boolean {
        BackendProcess.lastRefusal = "not reached"
        scope.launch { ops.ensureBackendFor(Graph(listOf(Node("p", "core.prompt", mapOf("prompt" to "a fox"))))) }
        return { BackendProcess.lastRefusal != "not reached" }
    }

    @Test
    fun aRunAfterACancelWaitsUntilTheLoadingModelIsGone() {
        vlmProcess(ctx, 4201)
        val out = ask()
        until("asked") { VlmService.MSG_DESCRIBE in got }
        VisionDescriber.cancel()
        until("let go") { out() != null }
        assertTrue("${out()}", out()!!.exceptionOrNull() is CancellationException)
        until("told to stop") { VlmService.MSG_STOP in got }

        val launched = runStarts()
        until("the process is ended, although it is still loading") { ShadowProcess.wasKilled(4201) }
        Thread.sleep(500)
        assertFalse("the checkpoint loads beside the vision model", launched())
        vlmProcess(ctx, null)
        until("the launch goes on") { launched() }
    }

    /** ⭐ A question given up after its ten minutes is stopped in the process too, or the next one waits behind it. */
    @Test
    fun aQuestionThatTakesTooLongIsStopped() {
        val limit = VisionDescriber.answerLimitMs
        VisionDescriber.answerLimitMs = 1_000
        try {
            vlmProcess(ctx, 4206)
            val out = ask()
            until("given up") { out() != null }
            assertTrue("${out()}", out()!!.exceptionOrNull() is java.io.IOException)
            until("told to stop") { VlmService.MSG_STOP in got }
        } finally {
            VisionDescriber.answerLimitMs = limit
        }
    }

    /** The process goes away under the question that is bound to it, as Android says it. */
    private fun processGoes() {
        vlmProcess(ctx, null)
        shadowOf(ctx as android.app.Application).boundServiceConnections.toList()
            .forEach { it.onServiceDisconnected(ComponentName(ctx, VlmService::class.java)) }
    }

    /**
     * ⭐⭐ The process's idle time was up just as a question came: it ended before the question's turn. Asked once more, and nothing is
     * learned from it: a 9B was passed over from then on ([VisionDescriber.remembersBigFailure]). ⚠ Only once, not after a Stop, and not
     * when the question was at work in it.
     */
    @Test
    fun aQuestionTheProcessNeverTookIsAskedOnceMore() {
        val asked = { got.count { it == VlmService.MSG_DESCRIBE } }
        val file = java.io.File(ctx.cacheDir, "nine.gguf").apply { writeBytes(ByteArray(5)) }
        val nine = PromptSources.Source(PromptSources.Kind.QWEN35_9B, file, 5)
        val wait = VlmExit.waitMs
        val prefs = ctx.getSharedPreferences("vlm", Context.MODE_PRIVATE)
        var number = 0
        fun askNine(): () -> Result<String>? {
            var out: Result<String>? = null
            got.clear()
            Thread { out = runCatching { VisionDescriber.chat(ctx, nine, VisionPrompts.Ask("s", "u", maxTokens = 50)) { number = it } } }.start()
            until("asked") { asked() == 1 }
            return { out }
        }
        VlmExit.waitMs = 0
        free(11)
        try {
            vlmProcess(ctx, 4220)
            val first = askNine()
            answer = "ok"
            processGoes()
            until("answered by a new process") { first() != null }
            assertEquals("ok", first()!!.getOrThrow())
            assertEquals(2, asked())
            assertEquals("nothing is learned", emptySet<String>(), prefs.all.keys)

            // A Stop first: not asked again.
            answer = null
            vlmProcess(ctx, 4221)
            val stopped = askNine()
            VisionDescriber.cancel(number)
            processGoes()
            until("let go") { stopped() != null }
            assertTrue("${stopped()}", stopped()!!.exceptionOrNull() is CancellationException)
            assertEquals(1, asked())

            // At work in it: an end is an end.
            takes = true
            vlmProcess(ctx, 4222)
            val taken = askNine()
            Thread.sleep(200)
            processGoes()
            until("said") { taken() != null }
            assertTrue("${taken()}", taken()!!.isFailure)
            assertEquals(1, asked())
            assertEquals("a real end is remembered", setOf("one_no_step:${nine.key}"), prefs.all.keys)
            assertTrue("once: for a day", prefs.getString("one_no_step:${nine.key}", "")!!.startsWith("no 1 "))
            prefs.edit().clear().commit()

            // Never taken, twice: said, not asked for ever.
            takes = false
            vlmProcess(ctx, 4223)
            val twice = askNine()
            processGoes()
            until("asked again") { asked() == 2 }
            processGoes()
            until("said") { twice() != null }
            assertTrue("${twice()}", twice()!!.isFailure)
            assertEquals(2, asked())
            assertEquals("an idle end says nothing about the model", emptySet<String>(), prefs.all.keys)
        } finally {
            VlmExit.waitMs = wait
            prefs.edit().clear().commit()
            file.delete()
        }
    }

    private fun free(gb: Long) = shadowOf(ctx.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager)
        .setMemoryInfo(android.app.ActivityManager.MemoryInfo().apply { availMem = gb shl 30 })

    /** ⭐ The model is still loaded from the first answer: a second question during the same render needs no room for it. */
    @Test
    fun aSecondQuestionDuringARenderDoesNotAskForTheModelsMemoryAgain() {
        answer = "ok"
        val launched = BackendProcess::class.java.getDeclaredField("launchedKey").apply { isAccessible = true }
        launched.set(BackendProcess, com.abrah.nightmare.ContextKey("sd", "a-checkpoint", 512, 512))
        assertTrue(com.abrah.nightmare.RunLock.tryAcquire("test"))
        try {
            free(6)
            vlmProcess(ctx, 4207)
            val first = ask()
            until("answered") { first() != null }
            assertEquals("ok", first()!!.getOrThrow())
            free(2)
            val second = ask()
            until("answered again") { second() != null }
            assertEquals("ok", second()!!.getOrThrow())
            // Another process has nothing loaded: there is no room for it beside the render.
            vlmProcess(ctx, 4208)
            val third = ask()
            until("refused") { third() != null }
            assertEquals(VisionDescriber.RENDERING, third()!!.exceptionOrNull()?.message)
        } finally {
            com.abrah.nightmare.RunLock.release("test")
            launched.set(BackendProcess, null)
        }
    }

    /** ⭐ A song's engine is a process of its own: with nothing loaded here the question went ahead, and Android could end the song. */
    @Test
    fun aQuestionDuringASongIsRefusedWhenMemoryIsShort() {
        answer = "ok"
        val music = com.abrah.nightmare.music.MusicNode
        val song = scope.launch { music.making { kotlinx.coroutines.awaitCancellation() } }
        until("the song runs") { music.generating }
        free(4)
        val short = ask()
        until("refused") { short() != null }
        assertEquals(ctx.getString(com.abrah.nightmare.R.string.vlm_song_running), short()!!.exceptionOrNull()?.message)
        assertFalse("the vision model was not started", VlmService.MSG_DESCRIBE in got)
        // Room for both: answered beside the song.
        free(6)
        val roomy = ask()
        until("answered beside it") { roomy() != null }
        assertEquals("ok", roomy()!!.getOrThrow())
        song.cancel()
        until("the song is over") { !music.generating }
        free(4)
        val after = ask()
        until("answered after it") { after() != null }
        assertEquals("ok", after()!!.getOrThrow())
    }

    /** ⭐ A14-2: the Run after an answer really ends it, and the NEXT question is not the one told to exit. */
    @Test
    fun aRunAfterAnAnswerEndsItAndTheNextQuestionIsAnswered() {
        answer = "a red fox in snow"
        vlmProcess(ctx, 4202)
        val first = ask()
        until("answered") { first() != null }
        assertEquals("a red fox in snow", first()!!.getOrThrow())
        val launched = runStarts()
        until("ended") { ShadowProcess.wasKilled(4202) }
        vlmProcess(ctx, null)
        until("launched") { launched() }

        vlmProcess(ctx, 4203)
        val second = ask()
        until("answered again") { second() != null }
        assertEquals("a red fox in snow", second()!!.getOrThrow())
        assertFalse(VlmService.MSG_EXIT in got)
        assertFalse(ShadowProcess.wasKilled(4203))
    }

    /** ⭐ GitHub #233: the local API's `unload` ends the process with the answer in hand, and its picture file does not stay. */
    @Test
    fun aPictureQuestionThatUnloadsIsAnsweredAndThenEndsTheProcess() {
        answer = "a red fox in snow"
        vlmProcess(ctx, 4209)
        var out: Result<String>? = null
        var early = true
        val photo = android.graphics.Bitmap.createBitmap(40, 24, android.graphics.Bitmap.Config.ARGB_8888)
        Thread {
            out = runCatching {
                VisionDescriber.onlyIfIdle {
                    try { VisionDescriber.look(ctx, photo, VisionPrompts.question("What is it?", 50)) } finally {
                        VisionDescriber.trim()
                        early = ShadowProcess.wasKilled(4209)
                    }
                }
            }
        }.start()
        until("answered") { out != null }
        assertEquals("a red fox in snow", out!!.getOrThrow())
        assertFalse("not under the answer", early)
        assertTrue(ShadowProcess.wasKilled(4209))
        assertEquals(emptyList<String>(), ctx.cacheDir.list().orEmpty().filter { it.startsWith("vlm-in-") })
    }

    /** ⭐ …and the API switched off under its question (its worker interrupted) stops the model's writing. */
    @Test
    fun aQuestionWhoseCallerIsGoneIsStopped() {
        vlmProcess(ctx, 4210)
        val t = Thread { runCatching { VisionDescriber.rewrite(ctx, VisionPrompts.Ask("system", "user", maxTokens = 50)) } }.apply { start() }
        until("asked") { VlmService.MSG_DESCRIBE in got }
        t.interrupt()
        until("told to stop") { VlmService.MSG_STOP in got }
        t.join()
    }

    private fun refusedAsRendering(): Boolean =
        (runCatching { VisionDescriber.onlyIfIdle { } }.exceptionOrNull() as? VisionDescriber.Busy)?.message == VisionDescriber.RENDERING

    /**
     * ⭐ A caller on the network is told to come back from the moment a Run frees the memory until its checkpoint is up: that memory
     * looks free all the while, and the vision model loaded beside the checkpoint.
     */
    @Test
    fun aScriptsQuestionIsNotTakenWhileACheckpointIsStarting() {
        vlmProcess(ctx, 4211)
        val launched = runStarts()
        until("the old answer's process is ended") { ShadowProcess.wasKilled(4211) }
        Thread.sleep(300)
        assertTrue("while the old process goes", refusedAsRendering())
        vlmProcess(ctx, null)
        until("the launch goes on") { launched() }

        // The launch itself, held where it starts the process.
        val lock = BackendProcess::class.java.getDeclaredField("launchLock").apply { isAccessible = true }
            .get(BackendProcess) as java.util.concurrent.locks.ReentrantLock
        lock.lock()
        try {
            scope.launch { ops.launchBackend() }
            until("the launch waits at the lock") { lock.hasQueuedThreads() }
            assertTrue("while the checkpoint loads", refusedAsRendering())
        } finally {
            lock.unlock()
        }
        until("answered again once it is over") { runCatching { VisionDescriber.onlyIfIdle { } }.isSuccess }
    }

    /** ⭐ The API switched off while a process is going leaves no service bound. */
    @Test
    fun aQuestionCutOffWhileAProcessIsGoingLeavesNothingBound() {
        val shadow = shadowOf(ctx as android.app.Application)
        answer = "ok"
        val limit = VisionDescriber.answerLimitMs
        // ⚠ The test before this one had a process on other sessions: the first question ended that one too, and the exit looked for below was its.
        val sent = VisionDescriber::class.java.getDeclaredField("sentDevices").apply { isAccessible = true }
        sent.set(VisionDescriber, null)
        VisionDescriber.answerLimitMs = 10_000
        try {
            VisionDescriber.devicesOverride = "HTP0"
            vlmProcess(ctx, 4212)
            val first = ask()
            until("answered") { first() != null }
            got.clear()
            VisionDescriber.devicesOverride = "none"
            val t = Thread { runCatching { VisionDescriber.rewrite(ctx, VisionPrompts.Ask("system", "user", maxTokens = 50)) } }.apply { start() }
            until("told to exit") { VlmService.MSG_EXIT in got }
            t.interrupt()
            t.join(20_000)
            assertFalse("it ended", t.isAlive)
            assertEquals(0, shadow.boundServiceConnections.size)
        } finally {
            VisionDescriber.devicesOverride = null
            // The next test's process was not started on this one's sessions.
            sent.set(VisionDescriber, null)
            VisionDescriber.answerLimitMs = limit
        }
    }

    /** ⭐ GitHub #238: the matrix unit's switch reaches the engine's process, and one started without it is ended: it reads it once. */
    @Test
    fun theMatrixUnitIsSwitchedOffInAFreshProcess() {
        answer = "ok"
        try {
            VisionDescriber.pinRoute("one")
            vlmProcess(ctx, 4214)
            val first = ask()
            until("answered") { first() != null }
            assertEquals(listOf(false), matrixOff.toList())
            assertFalse(VlmService.MSG_EXIT in got)
            VisionDescriber.pinRoute("one+nounit")
            Thread { runCatching { VisionDescriber.rewrite(ctx, VisionPrompts.Ask("system", "user", maxTokens = 50)) } }.start()
            until("the old process is told to exit") { VlmService.MSG_EXIT in got }
            vlmProcess(ctx, null)
            until("asked again, the unit off") { matrixOff.toList() == listOf(false, true) }
        } finally {
            VisionDescriber.pinRoute(null)
            VisionDescriber::class.java.getDeclaredField("sentDevices").apply { isAccessible = true }.set(VisionDescriber, null)
        }
    }

    /** ⭐ …and a backend that does not take the first signal is killed all the same, the thread still marked as interrupted. */
    @Test
    fun aBackendIsKilledWhenTheThreadThatEndsItIsInterrupted() {
        var killed = 0
        val stubborn = object : Process() {
            override fun toString() = "Process[pid=4213, hasExited=false]"
            override fun destroy() {}
            override fun isAlive() = killed == 0
            override fun exitValue() = if (killed == 0) throw IllegalThreadStateException() else 137
            override fun waitFor(): Int { while (killed == 0) Thread.sleep(10); return 137 }
            override fun getInputStream() = java.io.ByteArrayInputStream(ByteArray(0))
            override fun getErrorStream() = java.io.ByteArrayInputStream(ByteArray(0))
            override fun getOutputStream() = java.io.ByteArrayOutputStream()
        }
        var marked = false
        val t = Thread {
            runCatching { BackendProcess.end(stubborn, 5_000, ours = { true }, kill = { killed = it }) }
            marked = Thread.currentThread().isInterrupted
        }.apply { start() }
        Thread.sleep(100)
        t.interrupt()
        t.join()
        assertEquals(4213, killed)
        assertTrue(marked)
    }

    /** ⚠ Android reuses pids: a new process with a killed one's number is not one that is going. */
    @Test
    fun aNewProcessWithAKilledOnesNumberIsAnsweredAtOnce() {
        answer = "ok"
        vlmProcess(ctx, 4205)
        // ⚠ [VisionDescriber.trim], as when the app is left. A Run trims twice, and the second one forgot the number by itself.
        VisionDescriber.appContext = ctx
        VisionDescriber.trim()
        assertTrue(ShadowProcess.wasKilled(4205))
        vlmProcess(ctx, null)
        val first = ask()
        until("answered after it went") { first() != null }
        assertEquals("ok", first()!!.getOrThrow())
        got.clear()

        vlmProcess(ctx, 4205)
        val from = System.nanoTime()
        val out = ask()
        until("asked") { VlmService.MSG_DESCRIBE in got }
        val ms = (System.nanoTime() - from) / 1_000_000
        assertTrue("waited $ms ms for a process that is well", ms < 4000)
        until("answered") { out() != null }
        assertEquals("ok", out()!!.getOrThrow())
    }

    @Test
    fun aQuestionWaitsForAProcessThatIsGoing() {
        answer = "ok"
        vlmProcess(ctx, 4204)
        VisionDescriber.appContext = ctx
        VisionDescriber.trim()
        val out = ask()
        // The bind and the send each take a turn of the main thread: one look right after one turn saw nothing yet.
        repeat(100) {
            shadowOf(Looper.getMainLooper()).idle()
            assertFalse("sent into a dying process", VlmService.MSG_DESCRIBE in got)
            Thread.sleep(10)
        }
        vlmProcess(ctx, null)
        until("answered") { out() != null }
        assertEquals("ok", out()!!.getOrThrow())
    }
}
