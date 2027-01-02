package com.abrah.nightmare.agent

import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.DeviceProbe
import com.abrah.nightmare.HarnessViewModel
import com.abrah.nightmare.ModelCatalog
import com.abrah.nightmare.R
import com.abrah.nightmare.sparseFile
import com.abrah.nightmare.ui.canSaveSetup
import com.abrah.nightmare.ui.providersOffered
import com.abrah.nightmare.vlm.Asks
import com.abrah.nightmare.vlm.EngineTry
import com.abrah.nightmare.vlm.PhoneChat
import com.abrah.nightmare.vlm.PromptModelLog
import com.abrah.nightmare.vlm.PromptSources
import com.abrah.nightmare.vlm.VisionDescriber
import com.abrah.nightmare.vlm.VisionPrompts
import com.abrah.nightmare.vlm.VlmEngine
import com.abrah.nightmare.vlm.VlmEngineModel
import com.abrah.nightmare.vlm.VlmExit
import com.abrah.nightmare.vlm.VlmService
import com.abrah.nightmare.vlm.vlmProcess
import java.io.File
import java.io.IOException
import java.util.concurrent.CancellationException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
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

/** ⭐ The Chat on the model on this phone: who it is offered to, its download, and an answer's way back into the agent. */
@RunWith(RobolectricTestRunner::class)
class PhoneChatTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val prefs get() = app.getSharedPreferences("nightmare_agent", 0)

    /** ⚠ The stand-in goes at once or never. */
    @Before fun shortWait() { VisionDescriber.endMs = 300L }
    @After fun fullWait() { VisionDescriber.endMs = 5_000L }

    @Before @After
    fun clean() {
        ModelCatalog.root(app).deleteRecursively()
        VlmEngine.dir(app).deleteRecursively()
        VlmService.standIn = null
        vlmProcess(app, null)
        VisionDescriber.appContext = null
        VlmExit.waitMs = 300L
        VlmEngine.fetch = { _, _, _ -> error("no test opens the network") }
        VlmEngine.online = { true }
        VlmEngine.quietMs = 10_000L
        VlmEngine.forgetTries()
        prefs.edit().clear().commit()
    }

    /** ⚠ A phone here has 0 MB free, and every try after a crash then waits its whole two seconds for room: three of them took most of [until]. */
    private fun roomy() = shadowOf(app.getSystemService(android.app.ActivityManager::class.java))
        .setMemoryInfo(android.app.ActivityManager.MemoryInfo().apply { availMem = 12_000L shl 20 })

    /** The file as its install leaves it: whole, and its sha256 checked. */
    private fun model() {
        PhoneChat.source(app).let { sparseFile(it.model, it.modelBytes) }
        File(PhoneChat.source(app).model.parentFile, ".sha256-ok").writeText(PhoneChat.SHA256)
    }

    private fun engine() {
        val dir = VlmEngine.dir(app).apply { mkdirs() }
        for ((name, bytes) in VlmEngine.FILES) sparseFile(File(dir, name), bytes)
        File(dir, ".vlm-engine").writeText(VlmEngine.URL)
    }

    /** ⭐ What a phone has after an update of the app: engine 4, whole, or [which]. */
    private fun engineBefore(which: Pair<String, Map<String, Long>> = VlmEngine.PACK.older.single()) {
        val (url, sizes) = which
        VlmEngine.dir(app).mkdirs()
        for ((name, bytes) in sizes) sparseFile(File(VlmEngine.dir(app), name), bytes)
        File(VlmEngine.dir(app), ".vlm-engine").writeText(url)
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

    /** ⭐ …nor through a named setup, saved before there was a key or with an older one in hand. */
    @Test
    fun aNamedSetupOfThePhonesNeverTouchesAKey() {
        AgentConfig.save(app, Provider.PHONE, "", PhoneChat.label, null, "")
        AgentConfig.saveProfile(app, "phone, no key yet")
        val lan = "http://192.168.7.10:8080/v1"
        prefs.edit().putString("provider", "CUSTOM").putString("base", lan).putString("model", "local").putString("key", "old").putString("key_for", "CUSTOM|$lan").commit()
        AgentConfig.save(app, Provider.PHONE, "", PhoneChat.label, null, "")
        AgentConfig.saveProfile(app, "phone, old key")
        prefs.edit().putString("provider", "CUSTOM").putString("base", lan).putString("model", "local").putString("key", "new").commit()
        for (name in listOf("phone, no key yet", "phone, old key")) {
            AgentConfig.useProfile(app, name)
            val c = AgentConfig.load(app)
            assertEquals(Provider.PHONE, c.provider)
            assertEquals(name, "new", prefs.getString("key", null))
            assertTrue(name, c.keySavedFor(Provider.CUSTOM, lan))
            assertEquals("going back finds the address and the model", AgentConfig.Cloud(Provider.CUSTOM, lan, "local"), c.before)
        }
    }

    @Test
    fun theChoiceIsHiddenWhereItDoesNotRun() {
        assertFalse(Provider.PHONE in providersOffered(false, Provider.OPENROUTER))
        assertTrue(Provider.PHONE in providersOffered(true, Provider.OPENROUTER))
        assertEquals(Provider.entries.size, providersOffered(true, Provider.OPENROUTER).size)
        assertEquals(Provider.entries.size - 1, providersOffered(false, Provider.OPENROUTER).size)
    }

    /** ⭐ The size alone let a damaged file through; and after an update of the engine only the engine is asked for. */
    @Test
    fun theFileIsCheckedOnceAndTheEngineAloneIsAskedForAfterAnUpdate() {
        val file = PhoneChat.source(app).model.apply { parentFile!!.mkdirs(); writeText("abc") }
        assertTrue(runCatching { PhoneChat.check(app, "00") }.exceptionOrNull() is IOException)
        assertFalse("a damaged file does not stay", file.exists())
        file.writeText("abc")
        PhoneChat.check(app, "BA7816BF8F01CFEA414140DE5DAE2223B00361A396177A9CB410FF61F20015AD")
        file.writeText("other")
        PhoneChat.check(app, "BA7816BF8F01CFEA414140DE5DAE2223B00361A396177A9CB410FF61F20015AD")
        assertTrue("not read again at every start", file.exists())
        assertTrue("another pinned file is", runCatching { PhoneChat.check(app, "00") }.exceptionOrNull() is IOException)
        assertFalse(file.exists())

        assertEquals(PhoneChat, PhoneChat.missing(app))
        model()
        assertEquals(VlmEngineModel, PhoneChat.missing(app))
    }

    /** ⭐ The app killed in the middle of the check: no second 2.6 GB asked for, and the check comes before the first answer. */
    @Test
    fun aFileNeverCheckedIsCheckedBeforeTheFirstAnswer() {
        val file = PhoneChat.source(app).model
        file.parentFile!!.mkdirs()
        sparseFile(file, PhoneChat.source(app).modelBytes)
        File(file.parentFile, ".sha256-ok").writeText("the sum of an older file")
        assertEquals("the engine alone", VlmEngineModel, PhoneChat.missing(app))
        file.writeText("damaged")
        service { _, _ -> "never" }
        val e = done("refused", later { chat().complete(user("go"), tools) }).exceptionOrNull()
        assertTrue("$e", (e as LlmError).message!!.contains("SHA-256"))
        assertFalse(file.exists())
    }

    /** ⭐ The app killed after the engine came and before the model's first byte: the Chat's card holds it, not Smart describe's. */
    @Test
    fun anEngineLeftByTheChatsDownloadIsTheChatsOwn() {
        VlmEngine.dir(app).mkdirs()
        File(VlmEngine.dir(app), VlmEngine.MAIN).writeText("engine")
        assertEquals("Smart describe's own", 6L, VisionDescriber.leftBytes(app))
        PhoneChat.source(app).model.parentFile!!.mkdirs()
        assertEquals(6L, PhoneChat.leftBytes(app))
        assertEquals(0L, VisionDescriber.leftBytes(app))
        PhoneChat.delete(app)
        assertEquals(0L, VlmEngine.bytesOnDisk(app))
    }

    // ---- through the real service: only the engine's own writing is stood in for ([VlmService.standIn]) ----

    private fun service(write: (android.os.Bundle, (String) -> Boolean) -> String) {
        val s = Robolectric.buildService(VlmService::class.java).create().get()
        VlmService.standIn = write
        if (!PhoneChat.source(app).model.exists()) model()
        shadowOf(app).setComponentNameAndServiceForBindService(android.content.ComponentName(app, VlmService::class.java), s.onBind(null))
        vlmProcess(app, 4301)
    }

    private fun until(what: String, ok: () -> Boolean) {
        repeat(800) {
            shadowOf(android.os.Looper.getMainLooper()).idle()
            if (ok()) return
            Thread.sleep(10)
        }
        throw AssertionError("never: $what")
    }

    private fun <T> later(block: () -> T): () -> Result<T>? {
        var out: Result<T>? = null
        Thread { out = runCatching(block) }.start()
        return { out }
    }

    private fun <T> done(what: String, out: () -> Result<T>?): Result<T> { until(what) { out() != null }; return out()!! }

    private val tools = JSONArray("""[{"type":"function","function":{"name":"run","parameters":{"type":"object","properties":{}}}}]""")
    private fun user(t: String) = JSONArray().put(JSONObject().put("role", "system").put("content", "Be short.")).put(JSONObject().put("role", "user").put("content", t))
    private fun chat(stopped: () -> Boolean = { false }) = PhoneChatModel(app, stopped)

    @Test
    fun anAnswerIsAProvidersMessage() {
        val seen = CopyOnWriteArrayList<android.os.Bundle>()
        service { d, _ -> seen += d; "Running.\n\n<tool_call>\n<function=run>\n</function>\n</tool_call>" }
        val m = done("answered", later { chat().complete(user("go"), tools) }).getOrThrow()
        assertEquals("Running.", m.getString("content"))
        assertEquals("run", m.getJSONArray("tool_calls").getJSONObject(0).getJSONObject("function").getString("name"))
        val d = seen.single()
        assertEquals("go", d.getString(VlmService.K_USER))
        assertTrue(d.getString(VlmService.K_SYSTEM)!!.let { it.startsWith("# Tools") && it.endsWith("Be short.") })
        assertEquals("one size for every turn, or each loads the model again", PhoneChatModel.CONTEXT, d.getInt(VlmService.K_CTX))
        assertEquals(PhoneChat.source(app).model.path, d.getString(VlmService.K_MODEL))
        assertEquals("no picture part", "", d.getString(VlmService.K_MMPROJ))
        assertTrue("the engine keeps what it read for the next question", d.getBoolean(VlmService.K_KEEP))
        done("rewritten", later { VisionDescriber.rewrite(app, VisionPrompts.Ask("s", "a fox", 50)) }).getOrThrow()
        assertFalse("Enhance reads as before", seen.last().getBoolean(VlmService.K_KEEP))
    }

    // ---- the engine's own update ([VlmEngine.update]) ----

    /** ⭐ Engine 4 is an engine still: no window, whatever the network. A phone with none, or with half of one, is asked. */
    @Test
    fun aPhoneWithTheEngineBeforeIsAskedForNothing() {
        model()
        sparseFile(File(ModelCatalog.root(app), "krea2_turbo/llm.gguf"), PromptSources.VL4B.bytes)
        assertFalse(PhoneChat.isInstalled(app))
        assertEquals("none: the window, as before", VlmEngineModel, PhoneChat.missing(app))
        engineBefore()
        assertTrue(PhoneChat.isInstalled(app))
        assertTrue(VisionDescriber.canEnhance(app))
        assertFalse(VlmEngine.isNewest(app))
        assertEquals("vlm-engine-4", VlmEngine.named(app))
        assertEquals("https://github.com/AbrahamPaulJ/nightmare-mobile/releases/download/vlm-engine-4/vlm-engine-4.zip", VlmEngine.PACK.older.single().first)
        assertEquals("one address for the stamp and the archive", VlmEngine.URL, VlmEngine.PACK.url)
        File(VlmEngine.dir(app), VlmEngine.MAIN).writeText("cut short")
        assertFalse(PhoneChat.isInstalled(app))
        engineBefore(VlmEngine.PACK.before!!)
        assertTrue("engine 5 answers too", PhoneChat.isInstalled(app))
        assertFalse(VlmEngine.isNewest(app))
        assertEquals("vlm-engine-5", VlmEngine.named(app))
        engine()
        assertEquals("vlm-engine-6", VlmEngine.named(app))
    }

    /** ⚠⚠ Engine 6's library cannot speak with an older engine's NPU part: an unpacking cut off between two files leaves no engine, and is not run. */
    @Test
    fun someFilesOfTwoEnginesAreNoEngine() {
        for (old in listOf(VlmEngine.PACK.before!!, VlmEngine.PACK.older.single())) for ((name, bytes) in VlmEngine.FILES) {
            engineBefore(old)
            assertTrue(VlmEngine.isInstalled(app))
            assertTrue("$name can be told from ${old.first}'s", old.second[name] != bytes)
            sparseFile(File(VlmEngine.dir(app), name), bytes)
            assertFalse("$name is the new one's, the rest ${old.first}'s", VlmEngine.isInstalled(app))
        }
    }

    /**
     * ⚠⚠ Engine 4 answers under this app's code wherever engine 6 cannot come, so what it lacks may not be called bare: a missing native
     * function ends the question. The list is what engine 4 exports (read from its `libnmvlm.so`), as its source declares it (CI 51490781281).
     * A change here means another engine, and engine 4 no longer in [VlmEngine.PACK]'s `older`.
     */
    @Test
    fun everyNativeCallIsOneEngineFourHas() {
        val c = Class.forName("com.abrah.nightmare.vlm.VlmNative")
        val now = c.declaredMethods.filter { java.lang.reflect.Modifier.isNative(it.modifiers) }
            .map { m -> m.name + m.parameterTypes.joinToString(",", "(", ")") { it.simpleName } + m.returnType.simpleName }.toSet()
        val four = setOf(
            "nativeInit(String,String)boolean", "nativeLastError()String", "nativeLoad(String,String,int,int,int,boolean,int)long",
            "nativeDescribe(long,byte[],int,int,String,String,int,float,int,float,int,Sink)byte[]", "nativeFree(long)void",
        )
        assertEquals(four + "nativeStats(long)String", now)
        val calls = File("src/main/java/com/abrah/nightmare").walk().filter { it.extension == "kt" }
            .flatMap { it.readLines() }.filter { "VlmNative.nativeStats(" in it }.toList()
        assertTrue("$calls", calls.size == 1 && "catch (e: UnsatisfiedLinkError)" in calls.single())
    }

    /** ⭐ One Send: the line with its bar while the new engine comes, then the same message is answered, by the new engine. */
    @Test
    fun theNewEngineComesBeforeTheAnswerAndTheMessageGoesOnByItself() {
        engineBefore()
        val order = CopyOnWriteArrayList<String>()
        service { d, _ -> order += "asked ${d.getString(VlmService.K_USER)} of ${VlmEngine.named(app)}"; "ok" }
        vlmProcess(app, null)
        val go = CountDownLatch(1)
        VlmEngine.fetch = { _, progress, _ ->
            order += "fetch"
            progress(com.abrah.nightmare.ModelInstaller.Progress("downloading", VlmEngine.BYTES / 2, VlmEngine.BYTES))
            go.await()
            engine()
            true
        }
        val out = later { chat().complete(user("go"), tools) }
        until("the line") { VlmEngine.coming.value?.done == VlmEngine.BYTES / 2 }
        assertEquals("nothing is asked of the old engine meanwhile", listOf("fetch"), order.toList())
        go.countDown()
        assertEquals("ok", done("answered", out).getOrThrow().getString("content"))
        assertEquals(listOf("fetch", "asked go of vlm-engine-6"), order.toList())
        assertNull(VlmEngine.coming.value)
        done("Enhance", later { VisionDescriber.rewrite(app, VisionPrompts.Ask("s", "a fox", 50)) }).getOrThrow()
        assertEquals("once", 1, order.count { it == "fetch" })
    }

    /** ⭐⭐ No network, a host that is down, a link where nothing arrives: engine 4 answers, and the next question does not wait for a new try. */
    @Test
    fun withoutANetworkTheEngineBeforeAnswers() {
        engineBefore()
        service { _, _ -> "by " + VlmEngine.named(app) }
        vlmProcess(app, null)
        fun chatSays() = done("answered", later { chat().complete(user("go"), tools) }).getOrThrow().getString("content")
        VlmEngine.online = { false }
        assertEquals("not even tried", "by vlm-engine-4", chatSays())
        assertEquals("by vlm-engine-4", done("Enhance", later { VisionDescriber.rewrite(app, VisionPrompts.Ask("s", "a fox", 50)) }).getOrThrow())
        val photo = android.graphics.Bitmap.createBitmap(64, 64, android.graphics.Bitmap.Config.ARGB_8888)
        assertEquals("by vlm-engine-4", done("Describe", later { VisionDescriber.look(app, photo, VisionPrompts.Ask("s", "what is it", 50)) }).getOrThrow())
        VlmEngine.online = { true }
        var tries = 0
        VlmEngine.fetch = { _, _, _ -> tries++; false }
        assertEquals("by vlm-engine-4", chatSays())
        assertEquals("by vlm-engine-4", chatSays())
        assertEquals("one try, not one for each question", 1, tries)
        VlmEngine.forgetTries()
        VlmEngine.quietMs = 200
        val given = CountDownLatch(1)
        VlmEngine.fetch = { _, _, stop -> while (!stop()) Thread.sleep(10); given.countDown(); throw com.abrah.nightmare.ModelInstaller.Cancelled() }
        assertEquals("nothing arrives", "by vlm-engine-4", chatSays())
        assertTrue("and that try is given up", given.await(5, java.util.concurrent.TimeUnit.SECONDS))
    }

    /** ⚠ A process that is up has the old library open. ⭐ Stop in the Chat and leaving Enhance end the wait: no half file, and no 10 minutes until the next try. */
    @Test
    fun noUpdateUnderARunningEngineAndAStopLeavesNothingBehind() {
        engineBefore()
        service { _, _ -> "by " + VlmEngine.named(app) }
        var tries = 0
        val parts = listOf("engine.zip.part", VlmEngine.MAIN + ".part").map { File(VlmEngine.dir(app), it) }
        VlmEngine.fetch = { _, _, stop ->
            tries++
            parts.forEach { it.writeText("half") }
            while (!stop()) Thread.sleep(10)
            throw com.abrah.nightmare.ModelInstaller.Cancelled()
        }
        assertEquals("by vlm-engine-4", done("answered", later { chat().complete(user("go"), tools) }).getOrThrow().getString("content"))
        assertEquals(0, tries)
        vlmProcess(app, null)
        val c = chat()
        val out = later { c.complete(user("go"), tools) }
        until("it waits") { VlmEngine.coming.value != null }
        c.abort()
        assertEquals("cancelled", done("stopped", out).exceptionOrNull()?.message)
        assertNull(VlmEngine.coming.value)
        until("no half file") { parts.none { it.exists() } }
        assertTrue("the engine before is untouched", VlmEngine.isInstalled(app))
        assertEquals("vlm-engine-4", VlmEngine.named(app))
        val enhance = later { VisionDescriber.rewrite(app, VisionPrompts.Ask("s", "a fox", 50)) }
        until("the next question tries again at once") { VlmEngine.coming.value != null && tries == 2 }
        VisionDescriber.cancel()
        assertTrue(done("left", enhance).exceptionOrNull() is CancellationException)
        until("no half file") { parts.none { it.exists() } }
        VlmEngine.fetch = { _, _, _ -> engine(); true }
        assertEquals("by vlm-engine-6", done("answered", later { chat().complete(user("go"), tools) }).getOrThrow().getString("content"))
    }

    /** ⚠⚠ The harness puts engine 4 back from its published archive alone: any other file is refused, and the engine that is there stays whole. */
    @Test
    fun onlyThePublishedArchiveOfTheEngineBeforeIsTaken() {
        engine()
        val zip = File(app.getExternalFilesDir(null), "vlm-engine-4.zip")
        val heard = CopyOnWriteArrayList<Pair<String, Boolean>>()
        val ops = com.abrah.nightmare.HarnessOps(app, object : com.abrah.nightmare.HarnessOps.Sink {
            override fun say(text: String, bad: Boolean) { heard += text to bad }
        })
        fun op() { heard.clear(); done("the op", later { runBlocking { ops.run("vlm_engine_before", null) } }).getOrThrow() }
        try {
            zip.delete()
            op()
            assertEquals("vlm_engine_before: no vlm-engine-4.zip" to true, heard.last())
            for (size in listOf(VlmEngine.BEFORE.bytes, 5L)) {
                sparseFile(zip, size)
                op()
                assertTrue("$heard", heard.last().second && "FAILED" in heard.last().first)
                assertTrue("the engine is as it was", VlmEngine.isNewest(app))
                assertEquals("nothing is left of it", VlmEngine.FILES.map { it.first }.toSet() + ".vlm-engine", VlmEngine.dir(app).list()!!.toSet())
            }
        } finally { zip.delete() }
    }

    /**
     * ⚠⚠ In a build people get, no engine but the installed one loads, whatever an op names; in a trial build (`-PengineTry`) one from a
     * folder does, for one life of the app, and the installed one stays. The test holds the state it is built in: run it with the flag too.
     */
    @Test
    fun onlyATrialBuildLoadsAnotherEngine() {
        val trial = com.abrah.nightmare.BuildConfig.ENGINE_TRY
        assertEquals("the name says which build it is", trial, com.abrah.nightmare.BuildConfig.VERSION_NAME.endsWith("-enginetry"))
        engine()
        val from = File(app.cacheDir, "engine-new").apply { mkdirs() }
        val folder = File(app.filesDir, "vlm-engine-trial")
        val seen = CopyOnWriteArrayList<String>()
        service { d, _ -> seen += d.getString(VlmService.K_ENGINE_DIR)!!; "ok" }
        val heard = CopyOnWriteArrayList<String>()
        val ops = com.abrah.nightmare.HarnessOps(app, object : com.abrah.nightmare.HarnessOps.Sink {
            override fun say(text: String, bad: Boolean) { heard += text }
        })
        // ⚠ No process at the start of the op: it ends the one there and waits, and nothing here ends a stand-in.
        fun op(arg: String) { heard.clear(); vlmProcess(app, null); done("the op with $arg", later { runBlocking { ops.run(EngineTry.OP, arg) } }).getOrThrow() }
        try {
            op(from.path)
            assertTrue("$heard", (if (trial) "no ${VlmEngine.MAIN}" else "unknown intent op") in heard.last())
            File(from, VlmEngine.MAIN).writeText("new")
            op(from.path)
            assertEquals("${heard.last()}", trial, heard.last() == "${EngineTry.OP}: on")
            assertEquals(trial, heard.any { "engine file ${VlmEngine.MAIN} 11507a0e2f5e69d5dfa40a62a1bd7b6ee57e6bcd85c67c9b8431b36fff21c437" in it })
            assertEquals(trial, runCatching { EngineTry.start(app, from) }.isSuccess)
            done("answered", later { chat().complete(user("go"), tools) }).getOrThrow()
            assertEquals((if (trial) folder else VlmEngine.dir(app)).path, seen.single())
            assertEquals(trial, folder.exists())
            assertTrue("the installed one stays", VlmEngine.isInstalled(app))
            // The app starts again: whatever a trial left is gone, in either build.
            folder.mkdirs()
            app.onCreate()
            assertFalse(folder.exists())
            if (trial) EngineTry.end(app)
            assertEquals(VlmEngine.dir(app), VlmEngine.runDir(app))
        } finally {
            EngineTry.end(app)
            from.deleteRecursively()
        }
    }

    @Test
    fun aChatTooLongIsSaidInWords() {
        service { _, _ -> throw IllegalStateException("the prompt is 17000 tokens, more than the context's 16384") }
        val e = done("refused", later { chat().complete(user("go"), tools) }).exceptionOrNull()
        assertEquals(app.getString(R.string.chat_phone_full), (e as LlmError).message)
    }

    /** Android's record of the `:vlm` process's end; its process is gone. */
    private fun ended(reason: Int, status: Int = 0, what: String? = null) {
        vlmProcess(app, null)
        shadowOf(app.getSystemService(android.app.ActivityManager::class.java)).addApplicationExitInfo(
            org.robolectric.shadows.ShadowActivityManager.ApplicationExitInfoBuilder.newBuilder()
                .setProcessName(app.packageName + ":vlm").setPid(4301).setReason(reason).setStatus(status).setDescription(what)
                .setTimestamp(System.currentTimeMillis()).build(),
        )
        throw IllegalStateException(VisionDescriber.PROCESS_ENDED)
    }

    private val devices = "devices:" + PhoneChat.source(app).key
    private val routes = app.getSharedPreferences("vlm", 0)

    /**
     * ⭐⭐ TG-099 (a HONOR with an 8 Gen 3): the process crashed on two NPU sessions at the first message. Once more on one, and that is kept once
     * it has answered ([com.abrah.nightmare.vlm.SmallOnOneSessionTest]: for how long, and the steps after it). ⚠ Not after a kill for memory: that is said.
     */
    @Test
    fun aCrashOnTwoSessionsIsTriedOnOneAndAMemoryKillIsNot() {
        roomy()
        val crash = android.app.ApplicationExitInfo.REASON_CRASH_NATIVE
        val seen = CopyOnWriteArrayList<String>()
        fun ask() = done("asked", later { chat().complete(user("go"), tools) })
        fun said() = (ask().exceptionOrNull() as LlmError).message
        engine()
        try {
            routes.edit().putString(devices, VisionDescriber.TWO_SESSIONS).commit()
            service { d, _ -> d.getString(VlmService.K_DEVICES)!!.let { seen += it; if (it == "HTP0") "Fine." else ended(crash, 11) }.toString() }
            assertEquals("Fine.", ask().getOrThrow().getString("content"))
            assertEquals(listOf(VisionDescriber.TWO_SESSIONS, "HTP0"), seen.toList())
            seen.clear()
            assertEquals("Fine.", ask().getOrThrow().getString("content"))
            assertEquals("kept", listOf("HTP0"), seen.toList())

            seen.clear()
            routes.edit().clear().putString(devices, VisionDescriber.TWO_SESSIONS).commit()
            service { d, _ -> seen += d.getString(VlmService.K_DEVICES)!!; ended(android.app.ApplicationExitInfo.REASON_LOW_MEMORY).toString() }
            assertEquals(app.getString(R.string.chat_phone_ended), said())
            assertEquals("no second load into the same memory", 1, seen.size)
            assertEquals("and nothing is learned from it", VisionDescriber.TWO_SESSIONS, routes.getString(devices, null))
        } finally {
            routes.edit().clear().commit()
        }
    }

    /** ⭐⭐ (Abraham, 2026-12-31: "Why error but no log share?") The failure carries what a report needs, and no word of the conversation. */
    @Test
    fun theFailuresLogSaysWhatItRanOnAndWhyItEnded() {
        roomy()
        val logcat = PromptModelLog.logcat
        PromptModelLog.logcat = { a -> if ("--pid" in a) listOf("--------- beginning of main", "I/nmvlm: device 0: HTP0", "W/nmvlm: failed to open session 1") else listOf("F/DEBUG: Abort message: 'no session'", "F/DEBUG: x0 0000") }
        try {
            engine()
            routes.edit().putString(devices, "HTP0").commit()
            service { _, _ -> ended(android.app.ApplicationExitInfo.REASON_CRASH_NATIVE, 6, "native crash").toString() }
            val m = chat()
            assertTrue(done("asked", later { m.complete(user("a lighthouse at dusk"), tools) }).isFailure)
            val log = m.facts!!
            for (s in listOf(
                "Qwen3.5 4B", PhoneChat.source(app).model.name, "2.", "engine: vlm-engine-", "context: 16384 tokens", "free memory before: ", "free memory at the end: ",
                "NPU sessions HTP0", "crashed in native code, status 6, native crash", "failed to open session 1", "Abort message: 'no session'",
            )) assertTrue("$s in\n$log", s in log)
            for (s in listOf("lighthouse", app.filesDir.path, "beginning of", "x0 0000")) assertFalse("$s in\n$log", s in log)

            // The engine's own refusal has one too, and an answer that came leaves one for the errors after it (an unfinished step).
            service { _, _ -> throw IllegalStateException("another reason") }
            assertTrue(done("asked", later { m.complete(user("go"), tools) }).isFailure)
            assertTrue(m.facts!!, "another reason" in m.facts!! && "Android kept" !in m.facts!!)
            service { _, _ -> "Fine." }
            done("asked", later { m.complete(user("go"), tools) }).getOrThrow()
            assertTrue(m.facts!!, "answered" in m.facts!!)
        } finally {
            PromptModelLog.logcat = logcat
            routes.edit().clear().commit()
        }
    }

    /** ⚠ A raw path, or "the vision model's process ended", said nobody what to do. */
    @Test
    fun aModelDeletedOrEndedWhileItAnswersIsSaidInWords() {
        roomy()
        fun said() = (done("refused", later { chat().complete(user("go"), tools) }).exceptionOrNull() as LlmError).message
        model()
        engine()
        service { _, _ -> throw IllegalStateException(VisionDescriber.PROCESS_ENDED) }
        // ⚠ Android gave no reason, so none is made up.
        assertEquals(app.getString(R.string.chat_phone_stopped), said())
        service { _, _ -> throw IllegalStateException("another reason") }
        assertEquals("control: any other is as it was", "another reason", said())
        service { _, _ -> PhoneChat.source(app).model.delete(); throw IllegalStateException("cannot load /storage/emulated/0/model.gguf") }
        assertEquals(app.getString(R.string.chat_needs_title), said())
    }

    /**
     * ⭐ Chat is answering and the person opens Enhance, both on the one process. Enhance's Cancel cut the Chat's answer and passed the
     * half as whole; the Chat's Stop took the waiting Enhance with it.
     */
    @Test
    fun eachStopEndsItsOwnQuestionInTheProcess() {
        for (chatStops in listOf(false, true)) {
            val begun = CopyOnWriteArrayList<String>()
            val go = CountDownLatch(1)
            service { d, part ->
                val q = d.getString(VlmService.K_USER)!!
                begun += q
                if (q == "chat") {
                    go.await()
                    if (!part("half ")) return@service "half"
                }
                "$q whole"
            }
            val model = chat()
            val chat = later { model.complete(user("chat"), tools) }
            until("the Chat's answer is being written") { "chat" in begun }
            val enhance = later { VisionDescriber.rewrite(app, VisionPrompts.Ask("s", "enhance", 50)) }
            until("Enhance waits behind it") { shadowOf(app).boundServiceConnections.size == 2 }
            Thread.sleep(300)
            shadowOf(android.os.Looper.getMainLooper()).idle()
            if (chatStops) model.abort() else VisionDescriber.cancel()
            if (chatStops) assertTrue(done("the Chat let go", chat).exceptionOrNull() is LlmError)
            else assertTrue(done("Enhance let go", enhance).exceptionOrNull() is CancellationException)
            // The stop has reached the process before the writing goes on.
            Thread.sleep(300)
            go.countDown()
            if (chatStops) assertEquals("enhance whole", done("Enhance is answered", enhance).getOrThrow())
            else {
                assertEquals("chat whole", done("the Chat is answered", chat).getOrThrow().getString("content"))
                assertFalse("the one given up is not written", "enhance" in begun)
            }
        }
    }

    /** ⭐ A step of the agent's while a checkpoint starts waits for it: the memory freed for that one still looks free. */
    @Test
    fun theNextStepWaitsWhileACheckpointIsStarting() {
        val begun = CopyOnWriteArrayList<String>()
        service { d, _ -> begun += d.getString(VlmService.K_USER)!!; "ok" }
        val up = CountDownLatch(1)
        val inside = CountDownLatch(1)
        Thread { runBlocking { VisionDescriber.whileLaunching { inside.countDown(); up.await() } } }.start()
        inside.await()
        val out = later { chat().complete(user("go"), tools) }
        repeat(50) { shadowOf(android.os.Looper.getMainLooper()).idle(); Thread.sleep(10) }
        assertTrue(begun.isEmpty())
        // Stop is heard while it waits.
        val other = chat()
        val stopped = later { other.complete(user("two"), tools) }
        Thread.sleep(200)
        other.abort()
        assertTrue(done("stopped", stopped).exceptionOrNull() is LlmError)
        up.countDown()
        assertEquals("ok", done("answered after it", out).getOrThrow().getString("content"))
        assertEquals(listOf("go"), begun.toList())
    }

    /** ⭐ …and once the run goes on, short of memory, it ends with the sentence Enhance ends with. */
    @Test
    fun aStepDuringARunShortOfMemoryIsRefused() {
        // ⚠ The Chat whole, or its error reads "deleted in Models".
        engine()
        service { _, _ -> "ok" }
        shadowOf(app.getSystemService(android.content.Context.ACTIVITY_SERVICE) as android.app.ActivityManager)
            .setMemoryInfo(android.app.ActivityManager.MemoryInfo().apply { availMem = 2L shl 30 })
        vlmProcess(app, 4302)
        assertTrue(com.abrah.nightmare.RunLock.tryAcquire("test"))
        try {
            val e = done("refused", later { chat().complete(user("go"), tools) }).exceptionOrNull()
            assertEquals(VisionDescriber.RENDERING, (e as LlmError).message)
        } finally {
            com.abrah.nightmare.RunLock.release("test")
        }
        // An engine update or the health check holds it for seconds: no picture is rendering.
        assertTrue(com.abrah.nightmare.RunLock.tryAcquire("test", picture = false))
        try {
            assertEquals("ok", done("answered beside it", later { chat().complete(user("go"), tools) }).getOrThrow().getString("content"))
        } finally {
            com.abrah.nightmare.RunLock.release("test")
        }
        assertEquals("ok", done("answered after it", later { chat().complete(user("go"), tools) }).getOrThrow().getString("content"))
    }

    private class Box : ToolBox {
        val calls = CopyOnWriteArrayList<String>()
        override val specs = JSONArray("""[{"type":"function","function":{"name":"run","parameters":{"type":"object","properties":{}}}}]""")
        override fun call(name: String, args: JSONObject): ToolResult { calls += name; return ToolResult(JSONObject().put("ok", true)) }
    }

    /** ⭐ A call cut at the answer's limit, after a step that worked: the model hears of it and writes it again; twice, and the person is told. */
    @Test
    fun aCutCallIsWrittenAgainOrSaid() {
        val whole = "<tool_call>\n<function=run>\n</function>\n</tool_call>"
        val cut = "<tool_call>\n<function=run>\n<parameter=x>\nabc"
        fun turn(vararg answers: String): Pair<Box, List<ChatItem>> {
            val left = java.util.concurrent.ConcurrentLinkedQueue(answers.toList())
            service { _, _ -> left.poll()!! }
            val box = Box()
            val shown = CopyOnWriteArrayList<ChatItem>()
            done("the turn ends", later { Agent(chat(), box, "sys").send("go", { shown += it }) }).getOrThrow()
            return box to shown
        }
        val (again, said) = turn(whole, cut, whole, "Done.")
        assertEquals(listOf("run", "run"), again.calls.toList())
        assertEquals(ChatItem.Assistant("Done."), said.last())
        assertEquals(listOf(true, false, true), said.filterIsInstance<ChatItem.Tool>().map { it.ok })
        val (twice, told) = turn(whole, cut, cut)
        assertEquals(listOf("run"), twice.calls.toList())
        assertEquals(ChatItem.Error(app.getString(R.string.chat_phone_cut)), told.last())
    }

    // ---- the harness's `chat_probe` ----

    @Test
    fun theProbeReadsItsArgumentAndItsRequests() {
        assertEquals(ChatProbe.Job("/a/b.json", 0), ChatProbe.job("/a/b.json"))
        assertEquals(ChatProbe.Job("/a/b.json", 3895), ChatProbe.job(" /a/b.json | 3895 "))
        for (bad in listOf(null, "", "|100", "/a|x", "/a|-1", "/a|1|2")) assertNull("$bad", ChatProbe.job(bad))
        val go = """{"role":"user","content":"go"}"""
        val said = """{"role":"assistant","content":"ok"}"""
        assertEquals(listOf(1, 3), ChatProbe.requests("[[$go],[$go,$said,$go]]")!!.map { it.length() })
        for (bad in listOf("", "{}", "[]", "[[]]", "[$go]", "[[$go,$said]]", """[[{"role":"system","content":"x"},$go]]""")) assertNull(bad, ChatProbe.requests(bad))
    }

    private val said = CopyOnWriteArrayList<String>()

    private fun probe(needMb: Long, vararg asks: String): Pair<kotlinx.coroutines.Job, () -> Result<Unit>?> {
        said.clear()
        model()
        engine()
        shadowOf(app.getSystemService(android.content.Context.ACTIVITY_SERVICE) as android.app.ActivityManager)
            .setMemoryInfo(android.app.ActivityManager.MemoryInfo().apply { availMem = 6000L shl 20 })
        // ⚠ No process yet: the probe ends the one there and waits for it, and nothing here ends a stand-in.
        vlmProcess(app, null)
        val requests = asks.map { JSONArray().put(JSONObject().put("role", "user").put("content", it)) }
        val op = kotlinx.coroutines.Job()
        return op to later {
            runBlocking { kotlinx.coroutines.withContext(op) { ChatProbe.run(app, ChatProbe.Job("", needMb), requests, { it() to (5000L shl 20) }) { t, _ -> said += t } } }
        }
    }

    /** ⭐ What it times is the Chat's own question: the whole instruction, every tool, the Chat's context and reply length. */
    @Test
    fun theProbeAsksAsTheChatDoes() {
        val seen = CopyOnWriteArrayList<android.os.Bundle>()
        service { d, _ -> seen += d; "Yes.\n\n<tool_call>\n<function=get_canvas>\n</function>\n</tool_call>" }
        done("both answered", probe(6000, "a cat", "darker").second).getOrThrow()
        assertEquals(listOf("a cat", "darker"), seen.map { it.getString(VlmService.K_USER) })
        for (d in seen) {
            val system = d.getString(VlmService.K_SYSTEM)!!
            val instruction = AgentTools.systemPrompt(app, app.resources.configuration.locales[0].displayLanguage)
            val asked = JSONArray().put(JSONObject().put("role", "system").put("content", instruction)).put(JSONObject().put("role", "user").put("content", "a cat"))
            assertEquals(QwenChat.render(asked, AgentTools.toolList()).system, system)
            assertEquals(PhoneChatModel.CONTEXT, d.getInt(VlmService.K_CTX))
            assertEquals(PhoneChatModel.REPLY_TOKENS, d.getInt(VlmService.K_MAX_TOKENS))
        }
        assertTrue("$said", said.any { it.startsWith("  chat 2 of 2 ") && "1 calls, 0 broken, lowest free 5000 MB" in it })
        assertTrue("$said", said.any { "get_canvas" in it })
        assertEquals("chat_probe: done", said.last())
    }

    /** ⭐ A call cut at the reply's limit is not counted as a good one, and a failed request does not end the series. */
    @Test
    fun theProbeSaysWhatBrokeAndGoesOn() {
        service { d, _ ->
            when (d.getString(VlmService.K_USER)) {
                "cut" -> "<tool_call>\n<function=set_params>\n<parameter=prompt>\na cat on"
                "fails" -> throw IllegalStateException("decode failed after 3 tokens")
                else -> "Yes."
            }
        }
        done("the series ends", probe(0, "cut", "fails", "good").second).getOrThrow()
        assertTrue("$said", said.any { it.startsWith("  chat 1 of 3 ") && "1 calls, 1 broken" in it })
        assertTrue("$said", said.any { "BROKEN" in it && "set_params" in it })
        assertTrue("$said", said.any { it.startsWith("  chat 2 of 3 FAILED") && "decode failed" in it })
        assertTrue("$said", said.any { it.startsWith("  chat 3 of 3 ") && "0 calls, 0 broken" in it })
        assertEquals("chat_probe: done, 1 failed", said.last())
    }

    @Test
    fun theProbeWantsTheAppToItself() {
        val begun = CopyOnWriteArrayList<String>()
        service { d, _ -> begun += d.getString(VlmService.K_USER)!!; assertTrue(com.abrah.nightmare.RunLock.tryAcquire("test")); "ok" }
        try {
            // A run that begins under the first answer: the second is not asked.
            done("stopped", probe(0, "one", "two").second).getOrThrow()
            assertEquals(listOf("one"), begun.toList())
            assertTrue("$said", said.last().startsWith("chat_probe: stopped after 1 of 2") && "held by test" in said.last())
            done("refused", probe(0, "three").second).getOrThrow()
            assertEquals(listOf("one"), begun.toList())
            assertTrue("$said", ChatProbe.BUSY in said.single())
        } finally {
            com.abrah.nightmare.RunLock.release("test")
        }
    }

    @Test
    fun theProbeLoadsNothingShortOfMemoryOrOnAPinnedRoute() {
        service { _, _ -> throw AssertionError("asked") }
        done("refused", probe(6001, "a cat").second).getOrThrow()
        assertEquals(listOf("chat_probe: 6000 MB free, under 6001: not loaded"), said.toList())
        VisionDescriber.pinRoute("one")
        try {
            done("refused", probe(0, "a cat").second).getOrThrow()
            assertTrue("$said", "pinned" in said.single())
        } finally {
            VisionDescriber.pinRoute(null)
        }
    }

    /** ⭐ `run_cancel`: the answer being written is stopped in the engine's process, and the next request is never asked. */
    @Test
    fun aCancelStopsTheProbe() {
        val begun = CopyOnWriteArrayList<String>()
        val heard = CountDownLatch(1)
        service { d, part ->
            begun += d.getString(VlmService.K_USER)!!
            while (part("x")) Thread.sleep(10)
            heard.countDown()
            "x"
        }
        val (op, out) = probe(0, "one", "two")
        until("the first is being written") { begun.isNotEmpty() }
        op.cancel()
        assertTrue(done("ended", out).exceptionOrNull() is CancellationException)
        until("the engine heard the stop") { heard.count == 0L }
        assertEquals(listOf("one"), begun.toList())
        assertFalse("$said", said.any { "done" in it })
    }

    @Test
    fun theDialogFollowsEnhanceNotTheChat() {
        val asks = Asks()
        val enhance = asks.next()
        val chat = asks.nextOfChat()
        assertTrue(asks.shows(enhance))
        assertFalse(asks.shows(chat))
        asks.cancel()
        assertTrue(asks.isCancelled(enhance))
        assertFalse(asks.isCancelled(chat))
    }
}
