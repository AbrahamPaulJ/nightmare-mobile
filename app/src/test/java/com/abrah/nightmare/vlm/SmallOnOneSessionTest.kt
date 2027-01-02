package com.abrah.nightmare.vlm

import android.app.ApplicationExitInfo
import android.graphics.Bitmap
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.DeviceProbe
import com.abrah.nightmare.ModelCatalog
import com.abrah.nightmare.R
import com.abrah.nightmare.agent.LlmError
import com.abrah.nightmare.agent.PhoneChatModel
import com.abrah.nightmare.sparseFile
import org.json.JSONArray
import org.json.JSONObject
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
 * ⭐⭐ GitHub #257 (an S24 Ultra): the second NPU session was refused, and the Chat's 4B ended its process on the one left, at every message. Through
 * the real service, only the engine stood in for: each fall, what is kept of it and for how long. The 8B and 9B: [BigOnOneSessionTest].
 */
@RunWith(RobolectricTestRunner::class)
class SmallOnOneSessionTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val vd = VisionDescriber
    private val marks = app.getSharedPreferences("vlm", 0)
    private val crash = ApplicationExitInfo.REASON_CRASH_NATIVE
    private val two = VisionDescriber.TWO_SESSIONS

    private class Try(val devices: String, val layers: Int, val ctx: Int, val apart: Boolean, val eyes: Boolean, val said: Int?, val low: Boolean = false)
    private val tries = CopyOnWriteArrayList<Try>()

    @Before @After
    fun clean() {
        ModelCatalog.root(app).deleteRecursively()
        VlmEngine.dir(app).deleteRecursively()
        VlmService.standIn = null
        vlmProcess(app, null)
        vd.appContext = null
        vd.devicesOverride = null
        VlmExit.waitMs = 50L
        vd.endMs = 50L
        // ⚠ Without it the phone has no free memory, and every step waits its 2 s for some.
        shadowOf(app.getSystemService(android.app.ActivityManager::class.java))
            .setMemoryInfo(android.app.ActivityManager.MemoryInfo().apply { availMem = 10L shl 30; totalMem = 11L shl 30 })
        marks.edit().clear().commit()
        PromptModelLog.logcat = { emptyList() }
        chip(75, "SM8650")
    }

    @After
    fun chipBack() { DeviceProbe.measuredForTest(null); vd.endMs = 5_000L }

    private fun chip(arch: Int, soc: String) =
        DeviceProbe.measuredForTest(DeviceProbe.Caps(arch = arch, vtcmMb = 8, measured = true, soc = soc, qualcomm = true, ramBytes = 11L shl 30))

    private fun ended(reason: Int): Nothing {
        vlmProcess(app, null)
        shadowOf(app.getSystemService(android.app.ActivityManager::class.java)).addApplicationExitInfo(
            org.robolectric.shadows.ShadowActivityManager.ApplicationExitInfoBuilder.newBuilder()
                .setProcessName(app.packageName + ":vlm").setPid(4301).setReason(reason).setStatus(6).setTimestamp(System.currentTimeMillis()).build(),
        )
        throw IllegalStateException(VisionDescriber.PROCESS_ENDED)
    }

    private fun refused(): Nothing = error("could not load the model Qwen3.5-4B-Q4_0.gguf [engine: ggml-hex: HTP0:1 failed to open session]")

    private fun engine(write: (Try) -> String) {
        val dir = VlmEngine.dir(app).apply { mkdirs() }
        for ((name, bytes) in VlmEngine.FILES) sparseFile(File(dir, name), bytes)
        File(dir, ".vlm-engine").writeText(VlmEngine.URL)
        PhoneChat.source(app).let { sparseFile(it.model, it.modelBytes); File(it.model.parentFile, ".sha256-ok").writeText(PhoneChat.SHA256) }
        val s = Robolectric.buildService(VlmService::class.java).create().get()
        VlmService.standIn = { d, _ ->
            vlmProcess(app, 4301)
            Try(
                d.getString(VlmService.K_DEVICES)!!, d.getInt(VlmService.K_NPU_LAYERS), d.getInt(VlmService.K_CTX),
                d.getBoolean(VlmService.K_HOSTBUF_OFF), d.getBoolean(VlmService.K_VISION_NPU), vd.again.value, d.getBoolean(VlmService.K_LOW_MAP),
            ).also { tries += it }.let(write)
        }
        shadowOf(app).setComponentNameAndServiceForBindService(android.content.ComponentName(app, VlmService::class.java), s.onBind(null))
        // ⚠ Not listed before it is asked: one left from another test is ended first, 5 s.
        vlmProcess(app, null)
    }

    private fun <T> off(block: () -> T): Result<T> {
        tries.clear()
        var out: Result<T>? = null
        Thread { out = runCatching(block) }.start()
        repeat(2_000) { if (out == null) { shadowOf(android.os.Looper.getMainLooper()).idle(); Thread.sleep(10) } }
        return out ?: throw AssertionError("no answer")
    }

    private val phone = PhoneChatModel(app) { false }
    private var ctx: android.content.Context = app
    private fun chat(): Result<String> = off { (if (ctx === app) phone else PhoneChatModel(ctx) { false }).complete(JSONArray().put(JSONObject().put("role", "user").put("content", "go")), JSONArray()).getString("content") }
    private fun enhance() = off { vd.rewrite(ctx, VisionPrompts.Ask("Be short.", "a cat", 300, 0.3f, 1)) }
    private fun walked() = tries.map { "${it.devices} ${it.layers} ${it.ctx}${if (it.apart) " apart" else ""}" }

    private val both = "$two 99 16384"
    private val one = "HTP0 99 16384"
    private val less = "HTP0 29 16384 apart"
    private val cpu = "none 0 16384"

    /** The S24 Ultra of the report: the second session is refused, and one holds the model only without the CPU's part and four layers. */
    private fun s24(t: Try): String = if (t.devices == two) refused() else if (t.devices == "HTP0" && !t.apart) ended(crash) else "Fine."

    private val key = PromptSources.prefKey("one_step", PhoneChat.source(app))
    private val devices = PromptSources.prefKey("devices", PhoneChat.source(app))

    /** As if the step had been written [ms] ago. */
    private fun age(ms: Long) = marks.getString(key, null)!!.split(' ').let { (name, falls, at, where) -> marks.edit().putString(key, "$name $falls ${at.toLong() - ms} $where").commit() }
    private fun kept() = marks.getString(key, null)?.split(' ')?.take(2)?.joinToString(" ")

    @Test
    fun theReportedPhoneAnswersWithLessAndStaysThere() {
        engine(::s24)
        assertEquals("Fine.", chat().getOrThrow())
        assertEquals(listOf(both, one, less), walked())
        assertEquals("the refused session is kept as it was before", "HTP0", marks.getString(devices, null))
        assertEquals("Fine.", chat().getOrThrow())
        assertEquals("the next message starts where this one answered", listOf(less), walked())
    }

    @Test
    fun whereLessCrashesTooTheCpuAnswersAndIsKept() {
        engine { if (it.devices == "none") "Fine." else if (it.devices == two) refused() else ended(crash) }
        assertEquals("Fine.", chat().getOrThrow())
        assertEquals(listOf(both, one, less, cpu), walked())
        assertEquals("Fine.", chat().getOrThrow())
        assertEquals(listOf(cpu), walked())
        assertEquals("the CPU is the step's word, not the sessions'", "HTP0", marks.getString(devices, null))
    }

    /** ⭐ With less the process can say no in words in place of a crash: the CPU then as well. */
    @Test
    fun aRefusalWithLessGoesToTheCpu() {
        for (words in listOf("could not load the model /x.gguf", "could not create a context of 16384 tokens", "reading the prompt failed at token 0", "decode failed after 0 tokens")) {
            marks.edit().clear().commit()
            engine { if (it.devices == "none") "Fine." else if (it.devices == two) refused() else if (it.apart) error(words) else ended(crash) }
            assertEquals(words, "Fine.", chat().getOrThrow())
            assertEquals(words, listOf(both, one, less, cpu), walked())
        }
    }

    /** ⚠ One crash can be chance: a day later the better way is tried again, and when it answers the step is forgotten. */
    @Test
    fun aChanceCrashMovesNobodyDownForGood() {
        var chance = true
        engine { if (it.devices == two) refused() else if (!it.apart && chance) ended(crash) else "Fine." }
        chat().getOrThrow()
        chance = false
        age(VisionDescriber.FIRST_MS - 60_000)
        chat().getOrThrow()
        assertEquals("not yet", listOf(less), walked())
        age(60_000)
        chat().getOrThrow()
        assertEquals("a day later", listOf(one), walked())
        assertNull(marks.getString(key, null))
        chat().getOrThrow()
        assertEquals(listOf(one), walked())
    }

    /** ⭐ It fell again on its new try: that is no chance, and it is not asked about each day. */
    @Test
    fun aPhoneThatFallsAgainKeepsTheStepLonger() {
        engine(::s24)
        chat().getOrThrow()
        age(VisionDescriber.FIRST_MS)
        assertEquals("Fine.", chat().getOrThrow())
        assertEquals(listOf(one, less), walked())
        age(VisionDescriber.LATER_MS - 60_000)
        chat().getOrThrow()
        assertEquals("a month", listOf(less), walked())
        age(60_000)
        chat().getOrThrow()
        assertEquals(listOf(one, less), walked())
    }

    /** ⭐ After a crash a REFUSED load is the same full window: less first, and never the CPU for good. */
    @Test
    fun aRefusalAfterACrashIsNotTheCpuForGood() {
        fun refusesOne(t: Try) = if (t.devices == two) ended(crash) else if (t.devices == "HTP0" && !t.apart) refused() else "Fine."
        engine(::refusesOne)
        assertEquals("Fine.", chat().getOrThrow())
        assertEquals("in one question", listOf(both, one, less), walked())
        assertEquals(null to "less 1", marks.getString(devices, null) to kept())

        // The step had answered, a day passed, and the way above it says no in words.
        marks.edit().clear().commit()
        engine(::s24)
        chat().getOrThrow()
        age(VisionDescriber.FIRST_MS)
        engine { if (it.devices == "HTP0" && !it.apart) refused() else "Fine." }
        assertEquals("Fine.", chat().getOrThrow())
        assertEquals(listOf(one, less), walked())
        assertEquals("a refusal is no second fall", "HTP0" to "less 1", marks.getString(devices, null) to kept())
        // ⚠ And where less is refused too: the CPU, for a day.
        age(VisionDescriber.FIRST_MS)
        engine { if (it.devices == "none") "Fine." else refused() }
        assertEquals("Fine.", chat().getOrThrow())
        assertEquals(listOf(one, less, cpu), walked())
        assertEquals("HTP0" to "cpu 1", marks.getString(devices, null) to kept())
    }

    /** ⚠ A lower step is reached for the first time: one chance end of less was a month on the CPU. */
    @Test
    fun aLowerStepBeginsWithADay() {
        engine(::s24)
        chat().getOrThrow()
        age(VisionDescriber.FIRST_MS)
        engine { if (it.devices == "none") "Fine." else ended(crash) }
        chat().getOrThrow()
        assertEquals("cpu 1", kept())
        age(VisionDescriber.FIRST_MS)
        engine(::s24)
        chat().getOrThrow()
        assertEquals(listOf(one, less), walked())
        assertEquals("one crashed for the second time", "less 2", kept())
    }

    /** ⭐ Android moves the settings to a new phone, and a new engine may hold what the old one did not. */
    @Test
    fun anotherChipOrEngineHasNotFallen() {
        engine(::s24)
        chat().getOrThrow()
        chip(75, "SM8635")
        engine { "Fine." }
        chat().getOrThrow()
        assertEquals("another chip", listOf(one), walked())
        chip(75, "SM8650")
        chat().getOrThrow()
        assertEquals("the same one", listOf(less), walked())
        marks.edit().putString(key, marks.getString(key, null)!!.replace(VlmEngine.named(app), "vlm-engine-0")).commit()
        chat().getOrThrow()
        assertEquals("another engine", listOf(one), walked())
    }

    /** ⭐ Said in the person's language wherever it is asked, and for a refusal as for a crash. */
    @Test
    fun enhanceSaysItHasNoWayLeftToo() {
        sparseFile(File(ModelCatalog.root(app), "krea2_turbo/llm.gguf"), PromptSources.VL4B.bytes)
        for (end in listOf<() -> Nothing>({ ended(crash) }, { refused() }, { error("could not create a context of 4096 tokens") })) {
            marks.edit().clear().commit()
            engine { if (it.devices == two) refused() else if (it.devices == "none") end() else ended(crash) }
            val e = enhance().exceptionOrNull()!!
            assertEquals(app.getString(R.string.chat_phone_nowhere), e.message)
            assertTrue("try 4: NPU sessions none" in PromptModelLog.of(e)!!)
        }
    }

    /** ⚠ Each answer on the step would have put its end off. */
    @Test
    fun anAnswerOnTheStepDoesNotMakeItYounger() {
        engine(::s24)
        chat().getOrThrow()
        age(1_000_000)
        val was = marks.getString(key, null)
        chat().getOrThrow()
        assertEquals(was, marks.getString(key, null))
    }

    /** ⚠ A clock set back: a step from the future does not hold, and the walk still ends in an answer. */
    @Test
    fun aStepFromTheFutureDoesNotHold() {
        engine(::s24)
        chat().getOrThrow()
        age(-VisionDescriber.FIRST_MS)
        assertEquals("Fine.", chat().getOrThrow())
        assertEquals(listOf(one, less), walked())
    }

    /** TG-099's fall, two sessions to one by a crash, is a chance too, and can need the next step on the same message. */
    @Test
    fun aCrashOnTwoSessionsWalksOnAndIsTriedAgain() {
        engine { if (it.apart) "Fine." else ended(crash) }
        assertEquals("Fine.", chat().getOrThrow())
        assertEquals(listOf(both, one, less), walked())
        marks.edit().clear().commit()
        engine { if (it.devices == two) ended(crash) else "Fine." }
        chat().getOrThrow()
        assertEquals(listOf(both, one), walked())
        chat().getOrThrow()
        assertEquals(listOf(one), walked())
        age(VisionDescriber.FIRST_MS)
        engine { "Fine." }
        chat().getOrThrow()
        assertEquals(listOf(both), walked())
        assertNull(marks.getString(key, null))
    }

    /** ⚠ Nothing held it: the sentence says so, the log has every try, and the next message may walk again. */
    @Test
    fun whenNothingAnswersTheReasonAndEveryTryAreSaid() {
        engine { if (it.devices == two) refused() else ended(crash) }
        val e = chat().exceptionOrNull() as LlmError
        assertEquals(app.getString(R.string.chat_phone_nowhere), e.message)
        assertEquals(listOf(both, one, less, cpu), walked())
        val log = phone.facts!!
        for (s in listOf("try 1: NPU sessions $two", "HTP0:1 failed to open session", "try 2: NPU sessions HTP0,", "try 3: NPU sessions HTP0, fewer layers there", "try 4: NPU sessions none", "crashed in native code"))
            assertTrue("$s in\n$log", s in log)
        assertNull(marks.getString(key, null))
        chat()
        assertEquals(4, tries.size)
    }

    /** ⚠ Memory ran out on the CPU: that is said, and the way there is not forgotten. */
    @Test
    fun aKillForMemoryIsSaidAsOneAtEveryStep() {
        engine { if (it.devices == two) refused() else if (it.devices == "none") ended(ApplicationExitInfo.REASON_LOW_MEMORY) else ended(crash) }
        assertEquals(app.getString(R.string.chat_phone_ended), (chat().exceptionOrNull() as LlmError).message)
        assertTrue(marks.getString(key, null)!!.startsWith("cpu "))
        marks.edit().clear().commit()
        engine { if (it.devices == two) refused() else ended(ApplicationExitInfo.REASON_LOW_MEMORY) }
        assertEquals(app.getString(R.string.chat_phone_ended), (chat().exceptionOrNull() as LlmError).message)
        assertEquals("no second load into the same memory", listOf(both, one), walked())
        assertNull(marks.getString(key, null))
    }

    /** ⚠ An error of the question's own on the CPU is not the phone's: the step stays. */
    @Test
    fun aQuestionTooLongOnTheCpuLosesNoStep() {
        engine { if (it.devices == "none") "Fine." else if (it.devices == two) refused() else ended(crash) }
        chat().getOrThrow()
        engine { error("the prompt is 17000 tokens, more than the context's 16384") }
        assertEquals(app.getString(R.string.chat_phone_full), (chat().exceptionOrNull() as LlmError).message)
        assertEquals(listOf(cpu), walked())
        assertTrue(marks.getString(key, null)!!.startsWith("cpu 1 "))
    }

    /** ⭐ Enhance with a 4B takes the same way, its window says each step, and the Chat's step is not its. */
    @Test
    fun enhanceWithA4BWalksTheSameWay() {
        engine { if (it.devices == "none") "A cat." else if (it.devices == two) refused() else ended(crash) }
        sparseFile(File(ModelCatalog.root(app), "krea2_turbo/llm.gguf"), PromptSources.VL4B.bytes)
        assertEquals("A cat.", enhance().getOrThrow())
        assertEquals(listOf("$two 99 4096", "HTP0 99 4096", "HTP0 33 2048 apart", "none 0 4096"), walked())
        assertEquals(listOf(null, null, R.string.prompt_again_less, R.string.prompt_on_cpu), tries.map { it.said })
        assertNull("the window's line went with the answer", vd.again.value)
        enhance().getOrThrow()
        assertEquals(listOf("none 0 4096"), walked())
        chat().getOrThrow()
        assertEquals("the Chat's model has its own", both, walked().first())
    }

    /** ⭐ A picture with less is read on the CPU: its reader alone takes the room the step makes. ⚠ And only there: the step's end brings it back. */
    @Test
    fun aPictureWithLessIsReadOnTheCpuForAsLongAsTheStepHolds() {
        engine { if (it.devices == two) refused() else if (!it.apart) ended(crash) else "A red cat on a mat in the sun, in soft light." }
        val dir = File(ModelCatalog.root(app), ModelCatalog.listers(PromptSources.VL4B_VISION).first { spec -> spec.files.any { it == PromptSources.VL4B } }.id)
        for (f in listOf(PromptSources.VL4B, PromptSources.VL4B_VISION)) sparseFile(File(dir, f.name), f.bytes)
        val source = vd.source(app, picture = true)!!
        val photo = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        val ask = VisionPrompts.Ask("Be short.", "Describe it.", 300, 0.3f, 1)
        fun look() = off { vd.look(app, photo, ask) }
        look().getOrThrow()
        assertEquals(listOf(two to true, "HTP0" to true, "HTP0" to false), tries.map { it.devices to it.eyes })
        look().getOrThrow()
        assertEquals(listOf("HTP0" to false), tries.map { it.devices to it.eyes })
        assertFalse("not learned as an NPU that cannot read", marks.contains(PromptSources.prefKey("vision_cpu", source)))
    }

    // ---- GitHub #264: an 8 Elite Gen 5 whose driver refuses the engine's 64-bit mapping ----

    private val refusal = "E/nmvlm   : ggml-hex: HTP0:0 buffer mapping failed : domain_id 3 size 1023410176 fd 151 error 0x00000182"
    private fun readable() { ctx = ListedAtTheBind(app); PromptModelLog.logcat = { args -> if ("nmvlm:I" in args) listOf(refusal) else emptyList() } }

    /** The reporter's three ends, as long as the model is mapped above 4 GB: two crashes, and between them a picture that is not read. */
    private fun gen5(t: Try): String =
        if (t.low || t.devices == "none") SEEN
        else if (t.devices == "HTP0" && t.eyes) error("reading the picture failed (1) [engine: mtmd_batch_encode: error: ggml-hex: fastrpc_mmap failed (see log for details)]")
        else ended(crash)

    private fun look(): Result<String> {
        val dir = File(ModelCatalog.root(app), ModelCatalog.listers(PromptSources.VL4B_VISION).first { spec -> spec.files.any { it == PromptSources.VL4B } }.id)
        for (f in listOf(PromptSources.VL4B, PromptSources.VL4B_VISION)) if (!File(dir, f.name).isFile) sparseFile(File(dir, f.name), f.bytes)
        return off { vd.look(ctx, Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888), VisionPrompts.Ask("Be short.", "Describe it.", 300, 0.3f, 1)) }
    }
    private fun ways() = tries.map { "${it.devices}${if (it.low) " low" else ""}${if (it.eyes) " eyes" else ""}${if (it.apart) " less" else ""}" }

    @Test
    fun aRefusedMappingIsTriedTheOlderWayFirstAndThatIsKept() {
        chip(81, "SM8850")
        readable()
        engine(::gen5)
        assertEquals(SEEN, look().getOrThrow())
        assertEquals("the same two sessions, the picture still read on the NPU", listOf("$two eyes", "$two low eyes"), ways())
        assertNull("nothing is slower, so nothing is said", tries.last().said)
        assertTrue(vd.lastLog(chat = false)!!.let { "HTP0:1, model mapped above 4 GB, picture" in it && "HTP0:1, model mapped below 4 GB, picture" in it })
        assertEquals(SEEN, look().getOrThrow())
        assertEquals("the next one starts there", listOf("$two low eyes"), ways())
        assertNull("no step down was learned", marks.getString(PromptSources.prefKey("one_step", vd.source(app, picture = true)!!), null))
        assertEquals(SEEN, enhance().getOrThrow())
        assertTrue("Enhance as well", tries.single().low)
        assertEquals(SEEN, chat().getOrThrow())
        assertTrue("and the Chat's model: it is the phone's driver", tries.single().low && tries.single().devices == two)
    }

    @Test
    fun theRefusalIsForgottenWithANewSystemOrEngine() {
        chip(81, "SM8850")
        readable()
        engine(::gen5)
        look().getOrThrow()
        val kept = marks.getString("low_map", null)!!
        for (other in listOf(kept.substringBeforeLast('@') + "@older", "vlm-engine-5@" + kept.substringAfter('@'))) {
            marks.edit().putString("low_map", other).commit()
            look().getOrThrow()
            assertEquals(other, listOf("$two eyes", "$two low eyes"), ways())
        }
        vd.forgetDevices(app)
        assertFalse(marks.contains("low_map"))
    }

    /** ⚠ The reporter's order where the older way fails too: every step of before comes after it, and the CPU answers. */
    @Test
    fun whenTheOlderMappingFailsTooTheStepsOfBeforeFollow() {
        chip(81, "SM8850")
        readable()
        engine { gen5(Try(it.devices, it.layers, it.ctx, it.apart, it.eyes, it.said)) }
        assertEquals(SEEN, look().getOrThrow())
        assertEquals(listOf("$two eyes", "$two low eyes", "HTP0 low eyes", "HTP0 low", "HTP0 low less", "none"), ways())
        look().getOrThrow()
        assertEquals(listOf("none"), ways())
    }

    /** ⭐ A phone that lets no app read its log: nobody knows why it crashed, and the next way has the older mapping all the same. */
    @Test
    fun withoutALogTheNextWayHasTheOlderMapping() {
        chip(81, "SM8850")
        engine(::gen5)
        assertEquals(SEEN, look().getOrThrow())
        assertEquals(listOf("$two eyes", "HTP0 low eyes"), ways())
        look().getOrThrow()
        assertEquals(listOf("HTP0 low eyes"), ways())
        // ⚠ It was chance: a day later this phone is back where it was.
        assertFalse(marks.contains("low_map"))
        val step = PromptSources.prefKey("one_step", vd.source(app, picture = true)!!)
        marks.getString(step, null)!!.split(' ').let { (name, falls, at, where) -> marks.edit().putString(step, "$name $falls ${at.toLong() - VisionDescriber.FIRST_MS} $where").commit() }
        engine { SEEN }
        look().getOrThrow()
        look().getOrThrow()
        assertEquals(listOf("$two eyes"), ways())
    }

    /** ⚠ Android ended it for memory, or the older mapping did not answer either: a healthy phone is not moved over. */
    @Test
    fun onlyAnAnswerKeepsTheOlderMapping() {
        chip(81, "SM8850")
        engine { ended(ApplicationExitInfo.REASON_LOW_MEMORY) }
        assertTrue(look().isFailure)
        assertEquals(listOf("$two eyes"), ways())
        assertFalse(marks.contains("low_map"))
        readable()
        engine { if (it.devices == "none") SEEN else ended(crash) }
        look().getOrThrow()
        assertEquals("none", ways().last())
        assertFalse("the CPU answered, not the older mapping", marks.contains("low_map"))
    }

    /** ⚠ A v81 phone where it works, and every older chip, whatever it says: nothing changes. */
    @Test
    fun nobodyElseGetsTheOlderMappingOrAnotherTry() {
        chip(81, "SM8850")
        engine { SEEN }
        look().getOrThrow()
        assertEquals(listOf("$two eyes"), ways())
        marks.edit().clear().commit()
        chip(79, "SM8750")
        readable()
        engine { if (it.devices == two) ended(crash) else SEEN }
        look().getOrThrow()
        assertEquals(listOf("$two eyes", "HTP0 eyes"), ways())
        assertFalse("one way there is, so the log names none", "mapped" in vd.lastLog(chat = false)!!)
    }

    /** ⚠ Without the 64-bit mapping a session holds about 3.5 GB: a model that does not fit does not try. */
    @Test
    fun aModelTooBigForTheOlderMappingSkipsIt() {
        fun of(bytes: Long, kind: PromptSources.Kind = PromptSources.Kind.VL4B) = PromptSources.Source(kind, File("m.gguf"), bytes)
        assertTrue(PromptSources.fitsWindows(of(PromptSources.VL4B.bytes), "HTP0"))
        assertTrue(PromptSources.fitsWindows(of(PromptSources.QWEN35_9B.bytes, PromptSources.Kind.QWEN35_9B), two))
        assertTrue("split, so only a part goes there", PromptSources.fitsWindows(of(PromptSources.QWEN35_9B.bytes, PromptSources.Kind.QWEN35_9B), "HTP0"))
        assertFalse(PromptSources.fitsWindows(of(4_280_000_000L), "HTP0"))
        assertFalse(PromptSources.fitsWindows(of(7_000_000_000L), two))
    }

    private companion object { const val SEEN = "A red cat on a mat in the sun, in soft light." }

    /** Four of the 32 layers go to the CPU ([PromptSources.npuLayers]: why four); the engine counts its output as one more. */
    @Test
    fun onlyLessOnOneSessionMovesLayers() {
        val s = PhoneChat.source(app)
        assertEquals(29, PromptSources.npuLayers(s, "HTP0", less = true))
        assertEquals(99, PromptSources.npuLayers(s, "HTP0"))
        assertEquals(99, PromptSources.npuLayers(s, two, less = true))
        assertEquals(0, PromptSources.npuLayers(s, "none", less = true))
    }

    /** ⭐ No crash at all, and each way refused: the same sentence, not the engine's line with the file's path. */
    @Test
    fun threeRefusalsAreSaidInTheSentence() {
        sparseFile(File(ModelCatalog.root(app), "krea2_turbo/llm.gguf"), PromptSources.VL4B.bytes)
        engine { refused() }
        val e = enhance().exceptionOrNull()!!
        assertEquals(listOf(two, "HTP0", "none"), tries.map { it.devices })
        assertEquals(app.getString(R.string.chat_phone_nowhere), e.message)
    }
}
