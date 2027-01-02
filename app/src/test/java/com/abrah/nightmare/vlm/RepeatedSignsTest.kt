package com.abrah.nightmare.vlm

import android.content.ComponentName
import android.os.Bundle
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.DeviceProbe
import com.abrah.nightmare.ModelCatalog
import com.abrah.nightmare.R
import com.abrah.nightmare.sparseFile
import com.abrah.nightmare.vlm.VisionDescriber.Route
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowProcess

/** ⭐ TG-100: an NPU that calculates wrongly writes the same few signs for ever. What is that, what is not, and where the question goes next. */
@RunWith(RobolectricTestRunner::class)
class RepeatedSignsTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()

    /** Whole, and in the small pieces an answer comes in. */
    private fun seen(text: String): String? {
        val whole = RepeatedSigns().apply { add(text) }.found
        for (size in listOf(1, 2, 3, 7)) {
            assertEquals("in pieces of $size: $text", whole, RepeatedSigns().apply { text.chunked(size).forEach(::add) }.found)
        }
        return whole
    }

    @Test
    fun whatAModelReallyWritesIsLeftAlone() {
        val fine = mapOf(
            "tags" to "1girl, solo, long hair, blue eyes, looking at viewer, smile, school uniform, outdoors, cherry blossoms, masterpiece, best quality",
            "a model that repeats its tags, which the clean-up mends" to "1girl, solo, ".repeat(60),
            "the same in Japanese" to "少女、桜、".repeat(60),
            "a word for ever" to "very ".repeat(200),
            "a layout" to (1..20).joinToString(",", "{\"items\":[", "]}") { "{\"type\":\"text\",\"text\":\"大\",\"bbox\":[0,0,1000,${it * 10}]}" },
            "Japanese" to "夕暮れの海辺に立つ少女が、風に揺れる長い髪を片手で押さえながら、遠くの水平線を静かに見つめている。空は橙色から紫色へと移り変わり、波は穏やかに砂浜へ寄せては返す。",
            "Chinese without a mark" to "黄昏时分一位身穿白色长裙的少女独自站在海边任由海风吹拂她的长发远处的天空由橙色渐渐变为紫色海浪轻轻拍打着沙滩几只海鸥从云层下方缓缓飞过",
            "a Chinese poem" to "床前明月光，疑是地上霜。\n举头望明月，低头思故乡。",
            "a poem that says its words again" to "寻寻觅觅，冷冷清清，凄凄惨惨戚戚。\n" + "知否，知否，应是绿肥红瘦。\n".repeat(12),
            "Korean" to "해 질 녘 바닷가에 선 소녀가 바람에 흩날리는 긴 머리를 한 손으로 잡고 먼 수평선을 바라본다",
            "a song" to "la la la la la la la la\nyeah yeah yeah yeah\n".repeat(12),
            "laughter" to "哈哈哈哈哈哈哈哈哈哈！ああああああああああっ！ㅋㅋㅋㅋㅋㅋㅋㅋ lol!!!!!!!!!!",
            "a long scream" to "Aaaaaa" + "a".repeat(300),
            "code" to "for (int i = 0; i < 10; i++) {\n    if (!a[i] && !b[i]) {\n        c[i] = 0xFFFFFFFF;\n    }\n}\n".repeat(6),
            "a table" to "| 色 | 有 | 無 |\n|---|---|---|\n" + "| 青 | 有 | 無 |\n".repeat(30),
            "lines and stars" to "-".repeat(200) + "\n" + "=".repeat(200) + "\n" + "*".repeat(200) + "\n" + ".".repeat(200) + "\n" + "█".repeat(200),
            "numbers" to "0".repeat(300) + " 101010101010",
            "nothing" to "",
        )
        for ((what, text) in fine) assertNull(what, seen(text))
    }

    @Test
    fun theGarbageIsSeen() {
        // As it stood on the 8 Gen 3's screen.
        val tg100 = "rastructurealgeneralfabric ge其其其fabric以其其其其所其所其其所其所其所aur其ayne其魔鬼万公里aura" + "其".repeat(33) +
            "所" + "其所".repeat(26) + "其其所anine其ayne其魔鬼ophobia" + "其".repeat(20)
        assertEquals("at once, with the scraps still in the row", "48 in a row, 4 different", seen(tg100))
        assertFalse("before its end", RepeatedSigns().apply { add(tg100.dropLast(40)) }.found == null)
        assertEquals("48 in a row, 1 different", seen("!".repeat(60)))
        assertEquals("48 in a row, 1 different", seen("！".repeat(60)))
        assertNotNull("full-width marks between the signs", seen("其所！".repeat(30)))
        assertNotNull(seen("A girl by the sea" + "其fabric以".repeat(20)))
        // The edge: one short of a row, and one kind too many.
        assertNull(seen("其".repeat(RepeatedSigns.ROW - 1)))
        assertNotNull(seen("其".repeat(RepeatedSigns.ROW)))
        assertNotNull(seen("其所以大".repeat(40)))
        assertNull(seen("其所以大小".repeat(40)))
    }

    /** ⚠ A loop after a good answer is the model's own habit: the good words stay, and no route is blamed for it. */
    @Test
    fun onlyTheBeginningIsLookedAt() {
        val good = "A girl in a red coat stands at the shore. ".repeat(6)
        assertNull(seen(good + "好".repeat(300)))
        assertNull(seen("黄昏时分一位身穿白色长裙的少女独自站在海边任由海风吹拂她的长发远处天空由橙渐变为紫".repeat(6) + "好".repeat(300)))
        assertNotNull(seen(good.take(100) + "好".repeat(300)))
    }

    @Test
    fun theLadderAfterIt() {
        fun after(r: Route, big: Boolean = false, pinned: Boolean = false, fileOk: Boolean = true) =
            VisionDescriber.nextRoute(r, VisionDescriber.REPEATED_SIGNS + ": 48 in a row, 1 different", true, fileOk, pinned, big)
        val first = Route(VisionDescriber.TWO_SESSIONS, true)
        val again = first.copy(again = true)
        val noUnit = again.copy(matrixOff = true)
        assertEquals("a fault that comes now and then", again, after(first))
        assertEquals(noUnit, after(again))
        assertEquals(Route("none", false), after(noUnit))
        assertNull("the last one", after(Route("none", false)))
        assertEquals("fewer layers are about memory and stay until the CPU", again.copy(devices = "HTP0", less = true), after(Route("HTP0", true, less = true)))
        assertEquals(Route("none", false), after(Route("HTP0", false, matrixOff = true, less = true, lowMap = true, again = true)))
        assertNull("an 8B on the CPU takes minutes", after(noUnit, big = true))
        assertEquals("a chip whose unit is off anyway", first.copy(matrixOff = true, again = true), after(first.copy(matrixOff = true)))
        assertNull(after(first, pinned = true))
        assertNull(after(first, fileOk = false))
    }

    // ---- through the real service, the engine's writing stood in for ([VlmService.standIn]) ----

    private val vd = VisionDescriber
    private val prefs get() = app.getSharedPreferences("vlm", 0)
    private val asked = CopyOnWriteArrayList<String>()
    private val said = CopyOnWriteArrayList<Int>()
    private val good = "A girl by the sea."
    @Volatile private var slow = false
    private var ctx: android.content.Context = app

    @Before
    fun phone() {
        clean()
        vd.endMs = 50L
        PromptModelLog.logcat = { emptyList() }
        DeviceProbe.measuredForTest(DeviceProbe.Caps(arch = 75, vtcmMb = 8, measured = true, soc = "SM8650", qualcomm = true, ramBytes = 15L shl 30))
        // ⚠ Without it the phone has no free memory, and every new process waits its 2 s for some.
        shadowOf(app.getSystemService(android.app.ActivityManager::class.java))
            .setMemoryInfo(android.app.ActivityManager.MemoryInfo().apply { availMem = 10L shl 30; totalMem = 15L shl 30 })
        val at = File(ModelCatalog.root(app), "krea2_turbo/llm.gguf")
        sparseFile(at, PromptSources.VL4B.bytes)
        val dir = VlmEngine.dir(app).apply { mkdirs() }
        for ((name, bytes) in VlmEngine.FILES) sparseFile(File(dir, name), bytes)
        File(dir, ".vlm-engine").writeText(VlmEngine.URL)
        // A phone with two NPU sessions, for this model.
        prefs.edit().putString(PromptSources.prefKey("devices", VisionDescriber.source(app, picture = false)!!), VisionDescriber.TWO_SESSIONS).commit()
    }

    @After
    fun clean() {
        VlmService.standIn = null
        vd.endMs = 5_000L
        DeviceProbe.measuredForTest(null)
        EnhanceSettings.setModel(app, PromptSources.Kind.SHIPPED)
        ModelCatalog.root(app).deleteRecursively()
        VlmEngine.dir(app).deleteRecursively()
        VlmEngine.fetch = { _, _, _ -> error("no test opens the network") }
        prefs.edit().clear().commit()
        vlmProcess(app, null)
        asked.clear()
        said.clear()
    }

    /** Writes signs without end wherever [spoilt] says so, until it is told to stop. */
    private fun engine(spoilt: (tries: Int, route: String) -> Boolean) {
        val s = Robolectric.buildService(VlmService::class.java).create().get()
        VlmService.standIn = { d: Bundle, part ->
            val route = d.getString(VlmService.K_DEVICES) + if (d.getBoolean(VlmService.K_MATRIX_OFF)) ", no unit" else ""
            asked += route
            vd.again.value?.let { said += it }
            if (spoilt(asked.size, route)) {
                val out = StringBuilder()
                // ⚠ Bounded: the last route is never told to stop.
                while (out.length < 400) { out.append("其所"); if (!part("其所")) break; Thread.sleep(2) }
                out.toString()
            } else {
                val said = StringBuilder()
                // ⚠ As the engine: told to stop, it ends where it is.
                for (w in good.chunked(4)) { said.append(w); if (!part(w)) break; if (slow) Thread.sleep(200) }
                said.toString()
            }
        }
        shadowOf(app).setComponentNameAndServiceForBindService(ComponentName(app, VlmService::class.java), s.onBind(null))
    }

    private fun started(): () -> Result<String>? {
        var out: Result<String>? = null
        Thread { out = runCatching { VisionDescriber.rewrite(ctx, VisionPrompts.Ask("s", "a girl", 50)) } }.start()
        return { out }
    }

    private fun wait(out: () -> Result<String>?): Result<String> {
        repeat(1500) {
            shadowOf(android.os.Looper.getMainLooper()).idle()
            out()?.let { return it }
            Thread.sleep(10)
        }
        throw AssertionError("no answer; asked $asked")
    }

    private fun enhance(): String = wait(started()).getOrThrow()

    private val two = VisionDescriber.TWO_SESSIONS
    private fun key() = prefs.all.keys.singleOrNull { it.startsWith("signs") }
    /** What is kept and how often it was needed: "nounit 1". */
    private fun signs() = key()?.let { prefs.getString(it, null)!!.split(' ').take(2).joinToString(" ") }
    /** As if it had been written [ms] ago, or on another engine or chip. */
    private fun rewrite(ms: Long = 0, where: String? = null) = key()!!.let { k ->
        prefs.getString(k, null)!!.split(' ').let { (name, falls, at, old) -> prefs.edit().putString(k, "$name $falls ${at.toLong() - ms} ${where ?: old}").commit() }
    }

    @Test
    fun aFaultThatDoesNotComeAgainChangesNothing() {
        engine { tries, _ -> tries == 1 }
        assertEquals(good, enhance())
        assertEquals(listOf(two, two), asked.toList())
        assertEquals("the window is not blank meanwhile", listOf(R.string.prompt_again), said.toList())
        assertNull("and says it no longer", vd.again.value)
        assertNull(signs())
        val log = VisionDescriber.lastLog(chat = false)!!
        assertTrue(log, "try 1: NPU sessions $two" in log && "the answer became repeated signs: 48 in a row, 2 different" in log)
        assertTrue(log, "try 2: NPU sessions $two, in a new process" in log)
        assertFalse("no word of an answer", "其" in log || "girl" in log)
    }

    @Test
    fun aUnitThatIsAlwaysWrongStaysOffForThisModel() {
        engine { _, route -> "no unit" !in route }
        assertEquals(good, enhance())
        assertEquals(listOf(two, two, "$two, no unit"), asked.toList())
        assertEquals("nounit 1", signs())
        asked.clear()
        assertEquals(good, enhance())
        assertEquals("the next one goes there at once", listOf("$two, no unit"), asked.toList())
        // Another engine may calculate right.
        rewrite(where = "vlm-engine-0@SM8650")
        asked.clear()
        enhance()
        assertEquals(two, asked.first())
        VisionDescriber.forgetDevices(app)
        assertNull(signs())
    }

    @Test
    fun anNpuThatIsWrongWithoutItsUnitTooGivesWayToTheCpu() {
        engine { _, route -> !route.startsWith("none") }
        assertEquals(good, enhance())
        assertEquals(4, asked.size)
        assertTrue("$asked", asked.last().startsWith("none"))
        assertEquals("cpu 1", signs())
        assertEquals("the CPU is slow, and it is said", listOf(R.string.prompt_again, R.string.prompt_again, R.string.prompt_on_cpu), said.toList())
        assertFalse("what a load that failed is remembered by is not touched", prefs.all.any { it.key.startsWith("vision_cpu") || it.key.startsWith("devices") && it.value == "none" })
        asked.clear()
        assertEquals(good, enhance())
        assertEquals("none", asked.single())
    }

    /** ⭐ Not for good: a day later the matrix unit gets its try, and where it is wrong again a month later. */
    @Test
    fun whatWasLearnedIsTriedAgainLater() {
        var wrong = true
        engine { _, route -> wrong && "no unit" !in route }
        enhance()
        rewrite(ms = VisionDescriber.FIRST_MS)
        asked.clear()
        assertEquals(good, enhance())
        assertEquals(listOf(two, two, "$two, no unit"), asked.toList())
        assertEquals("nounit 2", signs())
        rewrite(ms = VisionDescriber.FIRST_MS)
        asked.clear()
        enhance()
        assertEquals("a month now", listOf("$two, no unit"), asked.toList())
        rewrite(ms = VisionDescriber.LATER_MS)
        wrong = false
        asked.clear()
        enhance()
        assertEquals(listOf(two), asked.toList())
        assertNull("it writes right again", signs())
    }

    /** ⚠ A step about the NPU's memory is another matter: it stays as it was written, its time too. */
    @Test
    fun aStepKeptForACrashIsLeftAsItIs() {
        engine { tries, _ -> tries == 1 }
        val step = PromptSources.prefKey("one_step", vd.source(app, picture = false)!!)
        enhance()
        // As [VisionDescriber] writes it, an hour ago, for the second time.
        prefs.edit().putString(step, "one 2 ${System.currentTimeMillis() - 3_600_000} ${VlmEngine.named(app)}@SM8650").commit()
        val kept = prefs.getString(step, null)
        asked.clear()
        assertEquals(good, enhance())
        assertEquals(listOf("HTP0", "HTP0"), asked.toList())
        assertEquals(kept, prefs.getString(step, null))
    }

    /** ⚠ An 8B that wrote signs did load here: a second load that fails is no mark against it. */
    @Test
    fun aBigModelIsNotPassedOverAfterItsSigns() {
        sparseFile(File(ModelCatalog.root(app), "flux2_klein_9b/llm.gguf"), PromptSources.QWEN3_8B.bytes)
        EnhanceSettings.setModel(app, PromptSources.Kind.QWEN3_8B)
        assertEquals(PromptSources.Kind.QWEN3_8B, vd.source(app, picture = false)?.kind)
        engine { tries, _ -> if (tries == 1) true else error("could not load the model /x/llm.gguf") }
        val e = wait(started()).exceptionOrNull()
        assertTrue("$e", e != null && e !is VisionDescriber.DidNotLoad)
        assertEquals("still offered", PromptSources.Kind.QWEN3_8B, vd.source(app, picture = false)?.kind)
    }

    /** The Chat asks through the same steps: the process that wrote them is ended, and its answer is the second one alone. */
    @Test
    fun theChatIsAskedAgainToo() {
        engine { tries, _ -> tries == 1 }
        ctx = ListedAtTheBind(app, 4311)
        var out: Result<String>? = null
        Thread { out = runCatching { vd.chat(ctx, vd.source(app, picture = false)!!, VisionPrompts.Ask("s", "go", 50)) {} } }.start()
        assertEquals(good, wait { out }.getOrThrow())
        assertEquals(2, asked.size)
        assertTrue(ShadowProcess.wasKilled(4311))
        assertTrue(vd.lastLog(chat = true)!!, "the answer became repeated signs" in vd.lastLog(chat = true)!!)
    }

    /** ⚠⚠ The signs in the window invite a Cancel and a new question: that one meets the same process, and must not be ended with it. */
    @Test
    fun aCancelAtTheSignsLeavesTheNextQuestionAlone() {
        ctx = ListedAtTheBind(app)
        val logcat = PromptModelLog.logcat
        var second: (() -> Result<String>?)? = null
        PromptModelLog.logcat = {
            // Between the signs and the next route: the Cancel, and the question asked again at once.
            if (second == null) { VisionDescriber.cancel(); second = started(); Thread.sleep(300) }
            emptyList()
        }
        try {
            // ⚠ Still writing when the first question would end the process.
            slow = true
            engine { tries, _ -> tries == 1 }
            val first = wait(started()).exceptionOrNull()
            assertTrue("$first", first is java.util.concurrent.CancellationException)
            assertEquals(good, wait(second!!).getOrThrow())
            assertEquals("the first is not asked again", 2, asked.size)
            assertNull(signs())
        } finally {
            PromptModelLog.logcat = logcat
        }
    }

    /**
     * ⚠⚠ The Chat writes signs and an 8B's Enhance, waiting behind it in the same process, starts just before that is ended. Its end is the app's own
     * doing: asked again once the Chat is through, and no mark that the 8B does not load here.
     */
    @Test
    fun aQuestionHitByTheEndOfAnothersProcessIsAskedAgain() {
        sparseFile(File(ModelCatalog.root(app), "flux2_klein_9b/llm.gguf"), PromptSources.QWEN3_8B.bytes)
        val small = vd.source(app, picture = false)!!
        EnhanceSettings.setModel(app, PromptSources.Kind.QWEN3_8B)
        ctx = ListedAtTheBind(app, 4312)
        val began = CopyOnWriteArrayList<String>()
        val inside = CountDownLatch(1)
        var enhance: (() -> Result<String>?)? = null
        val s = Robolectric.buildService(VlmService::class.java).create().get()
        VlmService.standIn = { d, part ->
            val who = if (d.getString(VlmService.K_USER) == "go") "chat" else "enhance"
            began += who
            when {
                who == "chat" && began.count { it == who } == 1 -> { repeat(200) { if (part("其所")) Thread.sleep(2) }; "其所" }
                who == "enhance" && began.count { it == who } == 1 -> {
                    inside.countDown()
                    for (i in 1..500) if (ShadowProcess.wasKilled(4312)) break else Thread.sleep(10)
                    throw IllegalStateException(VisionDescriber.PROCESS_ENDED)
                }
                else -> good
            }
        }
        shadowOf(app).setComponentNameAndServiceForBindService(ComponentName(app, VlmService::class.java), s.onBind(null))
        PromptModelLog.logcat = {
            // Between the signs and the end of their process: Enhance's turn has come.
            if (enhance == null) { enhance = started(); inside.await(10, TimeUnit.SECONDS) }
            emptyList()
        }
        var chat: Result<String>? = null
        Thread { chat = runCatching { vd.chat(ctx, small, VisionPrompts.Ask("s", "go", 50)) {} } }.start()
        assertEquals(good, wait { chat }.getOrThrow())
        assertEquals(good, wait(enhance!!).getOrThrow())
        assertEquals(2, began.count { it == "enhance" })
        assertFalse("no mark against the 8B", prefs.all.keys.any { it.startsWith("one_no_step") || it.startsWith("one_step") })
        assertEquals(PromptSources.Kind.QWEN3_8B, vd.source(app, picture = false)?.kind)
    }

    /** ⚠ A question still waiting when the app ends the process hears that, and not that somebody cancelled it: it is asked again. */
    @Test
    fun aQuestionWaitingAtTheEndOfTheProcessHearsWhy() {
        val service = android.os.Messenger(Robolectric.buildService(VlmService::class.java).create().get().onBind(null))
        val go = CountDownLatch(1)
        val begun = CountDownLatch(1)
        VlmService.standIn = { _, _ -> begun.countDown(); go.await(10, TimeUnit.SECONDS); good }
        val heard = java.util.concurrent.LinkedBlockingQueue<String>()
        val thread = android.os.HandlerThread("heard").apply { start() }
        val reply = android.os.Messenger(object : android.os.Handler(thread.looper) {
            override fun handleMessage(msg: android.os.Message) {
                if (msg.what == VlmService.MSG_FAIL || msg.what == VlmService.MSG_DONE) heard += msg.data.getString(VlmService.K_TEXT)!!
            }
        })
        fun send(what: Int, n: Int) = service.send(android.os.Message.obtain(null, what).apply { data = Bundle().apply { putInt(VlmService.K_ASK, n) }; replyTo = reply })
        try {
            send(VlmService.MSG_DESCRIBE, 1)
            assertTrue(begun.await(10, TimeUnit.SECONDS))
            send(VlmService.MSG_DESCRIBE, 2)
            send(VlmService.MSG_EXIT, 0)
            // The exit has been read before the first is through.
            Thread.sleep(300)
            go.countDown()
            assertEquals(good, heard.poll(10, TimeUnit.SECONDS))
            assertEquals(VlmService.CLOSED, heard.poll(10, TimeUnit.SECONDS))
        } finally {
            go.countDown()
            thread.quitSafely()
        }
    }

    /** ⚠ Asked for, or a damaged file: the words come, and no route is blamed. */
    @Test
    fun theSameSignsEverywhereAreTheAnswer() {
        engine { _, _ -> true }
        assertEquals("其所".repeat(200), enhance())
        assertEquals(4, asked.size)
        assertNull(signs())
        val log = VisionDescriber.lastLog(chat = false)!!
        assertTrue(log, "answered, the answer became repeated signs" in log)
    }
}
