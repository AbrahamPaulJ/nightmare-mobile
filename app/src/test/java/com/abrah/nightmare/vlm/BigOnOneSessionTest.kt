package com.abrah.nightmare.vlm

import android.app.ApplicationExitInfo
import android.os.Bundle
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.DeviceProbe
import com.abrah.nightmare.ModelCatalog
import com.abrah.nightmare.R
import com.abrah.nightmare.sparseFile
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

/**
 * ⭐⭐ GitHub #248 (an S23 Ultra, one NPU session): Enhance on the 8B of a Klein 9B ended its process at the first graph, every time. Through the
 * real service, only the engine's writing stood in for: once more with less, then the CPU, and the next question starts where this one answered.
 */
@RunWith(RobolectricTestRunner::class)
class BigOnOneSessionTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val vd = VisionDescriber
    private val marks = app.getSharedPreferences("vlm", 0)
    private val key = "llm.gguf:${PromptSources.QWEN3_8B.bytes}"
    private val crash = ApplicationExitInfo.REASON_CRASH_NATIVE

    /** What each try was sent, and what the window said meanwhile. */
    private class Try(val devices: String, val layers: Int, val ctx: Int, val hostOff: Boolean, val said: Int?)
    private val tries = CopyOnWriteArrayList<Try>()

    @Before @After
    fun clean() {
        ModelCatalog.root(app).deleteRecursively()
        VlmEngine.dir(app).deleteRecursively()
        VlmService.standIn = null
        vlmProcess(app, null)
        vd.appContext = null
        vd.devicesOverride = null
        VlmExit.waitMs = 300L
        vd.endMs = 50L
        marks.edit().clear().commit()
        DeviceProbe.measuredForTest(DeviceProbe.Caps(arch = 73, vtcmMb = 8, measured = true, soc = "SM8550", ramBytes = 11L shl 30))
        EnhanceSettings.setModel(app, PromptSources.Kind.SHIPPED)
    }

    @After
    fun chipBack() { DeviceProbe.measuredForTest(null); vd.endMs = 5_000L }

    private fun ended(reason: Int): Nothing {
        vlmProcess(app, null)
        shadowOf(app.getSystemService(android.app.ActivityManager::class.java)).addApplicationExitInfo(
            org.robolectric.shadows.ShadowActivityManager.ApplicationExitInfoBuilder.newBuilder()
                .setProcessName(app.packageName + ":vlm").setPid(4301).setReason(reason).setStatus(6).setTimestamp(System.currentTimeMillis()).build(),
        )
        throw IllegalStateException(VisionDescriber.PROCESS_ENDED)
    }

    private fun phone(write: (Try) -> String) {
        sparseFile(File(ModelCatalog.root(app), "flux2_klein_9b/llm.gguf"), PromptSources.QWEN3_8B.bytes)
        EnhanceSettings.setModel(app, PromptSources.Kind.QWEN3_8B)
        val s = Robolectric.buildService(VlmService::class.java).create().get()
        VlmService.standIn = { d: Bundle, _ ->
            vlmProcess(app, 4301)
            val t = Try(
                d.getString(VlmService.K_DEVICES)!!, d.getInt(VlmService.K_NPU_LAYERS), d.getInt(VlmService.K_CTX),
                d.getBoolean(VlmService.K_HOSTBUF_OFF), vd.again.value,
            )
            tries += t
            write(t)
        }
        shadowOf(app).setComponentNameAndServiceForBindService(android.content.ComponentName(app, VlmService::class.java), s.onBind(null))
        vlmProcess(app, 4301)
    }

    private var ctx: android.content.Context = app
    private fun enhance(ask: VisionPrompts.Ask = VisionPrompts.Ask("Be short.", "a cat", 300, 0.3f, 1)): Result<String> {
        tries.clear()
        var out: Result<String>? = null
        Thread { out = runCatching { vd.rewrite(ctx, ask) } }.start()
        repeat(2_000) { if (out == null) { shadowOf(android.os.Looper.getMainLooper()).idle(); Thread.sleep(10) } }
        assertNull("the window's line went with the answer", vd.again.value)
        return out ?: throw AssertionError("no answer")
    }

    private fun walked() = tries.map { "${it.devices} ${it.layers} ${it.ctx}${if (it.hostOff) " apart" else ""}" }
    private val whole = "HTP0 24 4096"
    private val less = "HTP0 16 2048 apart"
    private val cpu = "none 0 4096"

    @Test
    fun aCrashIsTriedWithLessAndThatIsKept() {
        phone { if (it.hostOff) "A cat." else ended(crash) }
        assertEquals("A cat.", enhance().getOrThrow())
        assertEquals(listOf(whole, less), walked())
        assertEquals(listOf(null, R.string.prompt_again_less), tries.map { it.said })
        assertEquals("A cat.", enhance().getOrThrow())
        assertEquals("the next one starts there, and says nothing", listOf(less), walked())
        assertEquals(listOf(null), tries.map { it.said })
    }

    /** ⭐ The step that must answer in any case: both tries on the NPU crash. */
    @Test
    fun aSecondCrashGoesToTheCpuAndThatIsKept() {
        phone { if (it.devices == "none") "A cat." else ended(crash) }
        assertEquals("A cat.", enhance().getOrThrow())
        assertEquals(listOf(whole, less, cpu), walked())
        assertEquals(listOf(null, R.string.prompt_again_less, R.string.prompt_on_cpu), tries.map { it.said })
        assertEquals("A cat.", enhance().getOrThrow())
        assertEquals(listOf(cpu), walked())
        assertEquals("slow every time, so said every time", listOf(R.string.prompt_on_cpu), tries.map { it.said })
        vd.forgetDevices(app)
        enhance()
        assertEquals("a fresh start walks it again", 3, tries.size)
    }

    @Test
    fun aModelOrContextThatDoesNotFitThereWalksTheSameWay() {
        for (words in listOf("could not load the model /x/llm.gguf", "could not create a context of 4096 tokens", "reading the prompt failed at token 0", "decode failed after 0 tokens")) {
            marks.edit().clear().commit()
            phone { if (it.devices == "none") "A cat." else { vlmProcess(app, null); error(words) } }
            assertEquals(words, "A cat.", enhance().getOrThrow())
            assertEquals(words, listOf(whole, less, cpu), walked())
        }
    }

    /** ⚠ Every step crashed: the failure has each try in its log, and the next question passes over the model. */
    @Test
    fun threeCrashesAreSaidWithTheirLog() {
        phone { ended(crash) }
        val e = enhance().exceptionOrNull()
        assertTrue("$e", e is VisionDescriber.DidNotLoad)
        assertEquals(listOf(whole, less, cpu), walked())
        val log = PromptModelLog.of(e)!!
        for (s in listOf("try 1: NPU sessions HTP0,", "try 2: NPU sessions HTP0, fewer layers there", "try 3: NPU sessions none", "crashed in native code")) assertTrue("$s in\n$log", s in log)
        assertNull(vd.source(app, picture = false))
        // ⭐ Not for good: a day later it gets its try, and after a second time a month later.
        fun age(ms: Long) = marks.edit().apply {
            for (k in listOf("one_no_step:$key", "one_step:$key")) marks.getString(k, null)?.split(' ')?.let { (n, falls, at, where) -> putString(k, "$n $falls ${at.toLong() - ms} $where") }
        }.commit()
        age(VisionDescriber.FIRST_MS)
        assertEquals(PromptSources.Kind.QWEN3_8B, vd.source(app, picture = false)?.kind)
        assertTrue(enhance().exceptionOrNull() is VisionDescriber.DidNotLoad)
        assertEquals(listOf(whole, less, cpu), walked())
        age(VisionDescriber.FIRST_MS)
        assertNull("a month now", vd.source(app, picture = false))
        age(VisionDescriber.LATER_MS)
        phone { "A cat." }
        assertEquals("A cat.", enhance().getOrThrow())
        for (k in listOf("one_no_step:$key", "one_step:$key")) assertFalse("an answer ends it: $k", marks.contains(k))
    }

    /** ⭐ GitHub #264 (v81): the driver refuses the 64-bit mapping and the older one crashes too. Remembered as after one crash, not loaded twice at every tap. */
    @Test
    fun aBigModelThatFailsWithBothMappingsIsPassedOver() {
        DeviceProbe.measuredForTest(DeviceProbe.Caps(arch = 81, vtcmMb = 8, measured = true, soc = "SM8850", qualcomm = true, ramBytes = 15L shl 30))
        val logcat = PromptModelLog.logcat
        PromptModelLog.logcat = { a -> if ("nmvlm:I" in a) listOf("E/nmvlm: ggml-hex: HTP0:0 buffer mapping failed : domain_id 3 size 1 fd 1 error 0x00000182") else emptyList() }
        try {
            ctx = ListedAtTheBind(app)
            phone { ended(crash) }
            marks.edit().putBoolean("not_loaded:$key", true).commit()
            assertEquals("a mark of 1.6.501 knew only one way", PromptSources.Kind.QWEN3_8B, vd.source(app, picture = false)?.kind)
            val both = List(2) { VisionDescriber.TWO_SESSIONS }
            val e = enhance().exceptionOrNull()
            assertTrue("$e", e is VisionDescriber.DidNotLoad)
            assertEquals(both, tries.map { it.devices })
            val log = PromptModelLog.of(e)!!
            for (s in listOf("try 1: NPU sessions HTP0:0,HTP0:1, model mapped above 4 GB", "try 2: NPU sessions HTP0:0,HTP0:1, model mapped below 4 GB")) assertTrue("$s in\n$log", s in log)
            assertEquals("the reason of each try", 2, log.split("buffer mapping failed").size - 1)
            assertNull(vd.source(app, picture = false))
            // ⭐ Not for good: a day later it is asked again, and by a fresh install of the prompt model at once.
            val (n, falls, at, where) = marks.getString("one_no_step:$key", null)!!.split(' ')
            marks.edit().putString("one_no_step:$key", "$n $falls ${at.toLong() - VisionDescriber.FIRST_MS} $where").commit()
            assertEquals(PromptSources.Kind.QWEN3_8B, vd.source(app, picture = false)?.kind)
            enhance()
            assertEquals(both, tries.map { it.devices })
            vd.forgetDevices(app)
            assertEquals(PromptSources.Kind.QWEN3_8B, vd.source(app, picture = false)?.kind)
        } finally { PromptModelLog.logcat = logcat }
    }

    /** ⭐ An update of the app brings a newer engine, which a question fetches: the model passed over on the older one is asked again. */
    @Test
    fun aNewerEngineInTheAppEndsIt() {
        phone { ended(crash) }
        assertTrue(enhance().exceptionOrNull() is VisionDescriber.DidNotLoad)
        assertNull(vd.source(app, picture = false))
        val (n, falls, at, where) = marks.getString("one_no_step:$key", null)!!.split(' ')
        // ⚠ The phone still has the older engine, and the mark was made on it.
        File(VlmEngine.dir(app).apply { mkdirs() }, ".vlm-engine").writeText("https://x/vlm-engine-5.zip")
        marks.edit().putString("one_no_step:$key", "$n $falls $at vlm-engine-5@${where.substringAfter('@')}").commit()
        assertEquals(PromptSources.Kind.QWEN3_8B, vd.source(app, picture = false)?.kind)
    }

    /** ⭐ The CPU is slow, so it gets cancelled: the next tap starts there and not at the two crashes, and no line is left for the next window. */
    @Test
    fun aCancelOnTheCpuKeepsTheWalkAndLeavesNoLine() {
        val go = java.util.concurrent.CountDownLatch(1)
        phone { if (it.devices != "none") ended(crash) else { go.await(20, java.util.concurrent.TimeUnit.SECONDS); "A cat." } }
        var out: Result<String>? = null
        Thread { out = runCatching { vd.rewrite(app, VisionPrompts.Ask("Be short.", "a cat", 300, 0.3f, 1)) } }.start()
        fun until(ok: () -> Boolean) { repeat(1_000) { if (!ok()) { shadowOf(android.os.Looper.getMainLooper()).idle(); Thread.sleep(10) } }; assertTrue(ok()) }
        until { tries.size == 3 }
        assertEquals(R.string.prompt_on_cpu, vd.again.value)
        vd.cancel()
        until { out != null }
        assertTrue("$out", out!!.exceptionOrNull() is java.util.concurrent.CancellationException)
        assertNull(vd.again.value)
        go.countDown()
        assertEquals("A cat.", enhance().getOrThrow())
        assertEquals(listOf(cpu), walked())
    }

    /** ⭐ Android kept no reason for the end: it is walked too, not given up after one try. */
    @Test
    fun anEndWithoutAReasonIsWalkedToo() {
        phone { if (it.devices == "none") "A cat." else { vlmProcess(app, null); error(VisionDescriber.PROCESS_ENDED) } }
        assertEquals("A cat.", enhance().getOrThrow())
        assertEquals(listOf(whole, less, cpu), walked())
    }

    /** ⚠ Android took it because memory was short: another load would be taken as well. */
    @Test
    fun aKillForMemoryIsNotTriedAgain() {
        phone { ended(ApplicationExitInfo.REASON_LOW_MEMORY) }
        assertTrue(enhance().isFailure)
        assertEquals(listOf(whole), walked())
    }

    /** ⭐ Two sessions (v75, v79) try it once, and it is passed over for a day, then for a month: up to 1.6.501 one failure there was for good. */
    @Test
    fun onTwoSessionsItIsAskedAgainToo() {
        DeviceProbe.measuredForTest(DeviceProbe.Caps(arch = 79, vtcmMb = 8, measured = true, soc = "SM8750", ramBytes = 15L shl 30))
        fun asked() = vd.source(app, picture = false)?.kind == PromptSources.Kind.QWEN3_8B
        fun mark(change: (List<String>) -> List<String>) = marks.edit().putString("one_no_step:$key", change(marks.getString("one_no_step:$key", null)!!.split(' ')).joinToString(" ")).commit()
        fun age(ms: Long) = mark { (n, falls, at, where) -> listOf(n, falls, "${at.toLong() - ms}", where) }
        phone { ended(crash) }
        for (wait in listOf(VisionDescriber.FIRST_MS, VisionDescriber.LATER_MS)) {
            assertTrue(enhance().exceptionOrNull() is VisionDescriber.DidNotLoad)
            assertEquals("one try, as before", listOf(VisionDescriber.TWO_SESSIONS), tries.map { it.devices })
            assertFalse("passed over", asked())
            age(wait - 60_000L)
            assertFalse("still, a minute before $wait ms", asked())
            age(60_000L)
            assertTrue("asked again after $wait ms", asked())
        }
        // Another engine has not failed yet, however young the mark is.
        assertTrue(enhance().isFailure)
        assertFalse(asked())
        mark { (n, falls, at, where) -> listOf(n, falls, at, "vlm-engine-5@${where.substringAfter('@')}") }
        assertTrue(asked())
        phone { "A cat." }
        assertEquals("A cat.", enhance().getOrThrow())
        assertFalse("an answer ends it", marks.contains("one_no_step:$key"))
    }

    /** ⭐ It loads on two sessions and cannot run a graph there, in a new process either: passed over for a day, not loaded anew at every tap. One hiccup is no mark. */
    @Test
    fun aModelThatLoadsAndCannotRunIsPassedOverToo() {
        DeviceProbe.measuredForTest(DeviceProbe.Caps(arch = 79, vtcmMb = 8, measured = true, soc = "SM8750", ramBytes = 15L shl 30))
        for (words in listOf("reading the prompt failed at token 0", "decode failed after 0 tokens")) {
            marks.edit().clear().commit()
            phone { error(words) }
            assertTrue(words, enhance().exceptionOrNull() is VisionDescriber.DidNotLoad)
            val two = List(2) { VisionDescriber.TWO_SESSIONS }
            assertEquals(words, two, tries.map { it.devices })
            assertEquals(words, listOf(null, R.string.prompt_again), tries.map { it.said })
            assertNull(words, vd.source(app, picture = false))
            marks.edit().clear().commit()
            phone { if (tries.size == 1) error(words) else "A cat." }
            assertEquals(words, "A cat.", enhance().getOrThrow())
            assertEquals(words, two, tries.map { it.devices })
            assertEquals("nothing is kept of it, only which model Enhance uses", setOf("enhance_model"), marks.all.keys)
            assertEquals(words, PromptSources.Kind.QWEN3_8B, vd.source(app, picture = false)?.kind)
        }
    }

    /** ⭐ A phone that met this before the repair is marked "did not load": it gets its try again, with one session or two. */
    @Test
    fun theOldMarkCountsNoLonger() {
        phone { "A cat." }
        marks.edit().putBoolean("not_loaded:$key", true).commit()
        assertEquals(PromptSources.Kind.QWEN3_8B, vd.source(app, picture = false)?.kind)
        DeviceProbe.measuredForTest(DeviceProbe.Caps(arch = 79, vtcmMb = 8, measured = true, soc = "SM8750", ramBytes = 11L shl 30))
        assertEquals(PromptSources.Kind.QWEN3_8B, vd.source(app, picture = false)?.kind)
        vd.forgetDevices(app)
        assertFalse("and it is cleared away with the rest", marks.contains("not_loaded:$key"))
    }

    /** ⚠ The smaller context never cuts a question: a long one keeps the usual size, and nothing else gets the small one. */
    @Test
    fun theSmallerContextIsForWhatFitsIt() {
        fun ask(words: Int, answer: Int = 600) = VisionPrompts.Ask("", "word ".repeat(words), answer, 0.3f, 1)
        assertEquals(2048, PromptSources.ctxFor(ask(400), less = true))
        assertEquals(4096, PromptSources.ctxFor(ask(400)))
        assertEquals(4096, PromptSources.ctxFor(ask(1_000), less = true))
        assertEquals(8192, PromptSources.ctxFor(ask(2_500), less = true))
        phone { if (it.hostOff) "A cat." else ended(crash) }
        enhance(ask(1_000)).getOrThrow()
        assertEquals(listOf(whole, "HTP0 16 4096 apart"), walked())
        assertEquals("two sessions hold it whole", 99, PromptSources.npuLayers(vd.source(app, false)!!, VisionDescriber.TWO_SESSIONS, less = true))
    }
}
