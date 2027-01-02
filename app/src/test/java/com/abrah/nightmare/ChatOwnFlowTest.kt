package com.abrah.nightmare

import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.agent.AgentTools
import com.abrah.nightmare.agent.VmCanvasHost
import com.abrah.nightmare.api.ApiCore
import com.abrah.nightmare.canvas.CanvasState
import com.abrah.nightmare.canvas.RECIPES
import com.abrah.nightmare.canvas.RunLogState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLooper
import java.io.File

/** ⭐⭐ The Chat has a flow of its own (Abraham, 2027-01-01): nothing it does reaches the one in Default and Advanced, and nothing done there reaches it. */
@RunWith(RobolectricTestRunner::class)
class ChatOwnFlowTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val before = SelectedModel.id
    private var vm = HarnessViewModel(app)
    private val core = ApiCore(app, HarnessOps(app, object : HarnessOps.Sink { override fun say(text: String, bad: Boolean) {} }), "agent")

    @After
    fun end() {
        vm.viewModelScope.cancel()
        SelectedModel.set(app, before)
        ModelCatalog.root(app).deleteRecursively()
        ModelCatalog.refreshInstalled(app)
    }

    private fun call(name: String, args: String = "{}") =
        AgentTools(app, core, VmCanvasHost(vm) { it() }, ask = { q, _ -> throw AssertionError("asked: $q") }).call(name, JSONObject(args))
            .also { assertTrue(it.json.toString(), it.ok) }

    /** ⚠ An SD 1.5 one is a zip: what it unpacks to makes it installed, not what is fetched. */
    private fun ModelSpec.put() = dir(app).let { d -> d.mkdirs(); for (f in requiredFiles) File(d, f).writeText("") }

    private fun prompt(s: CanvasState) = s.workflow.graph.nodes.first { it.type == PromptNode.name }.let { it.id to it.params["prompt"] }
    private fun model(s: CanvasState) = s.workflow.graph.nodes.first { it.type in IMAGE_SAMPLER_TYPES }.params["model"]
    private fun type(text: String) = vm.editCanvas { it.setParam(prompt(it).first, "prompt", text) }

    private fun until(what: () -> Boolean) {
        val end = System.nanoTime() + 30_000_000_000L
        while (!what()) {
            assertTrue("it never came", System.nanoTime() < end)
            ShadowLooper.idleMainLooper(50, java.util.concurrent.TimeUnit.MILLISECONDS)
            Thread.sleep(5)
        }
    }

    @Test
    fun theChatOpensAndEditsItsOwnFlowAndAsksNothing() {
        vm.openRecipe(RECIPES.first { it.id == "txt2img" })
        type("a lighthouse")
        val open = vm.canvas.workflow
        call("new_flow", """{"flow":"img2img"}""")
        call("set_params", """{"prompt":"a red fox"}""")
        assertEquals("the open flow", open, vm.canvas.workflow)
        assertTrue("still edited, by hand", vm.activeFlow.dirty)
        assertEquals("a red fox", prompt(vm.chatDesk.canvas).second)
        assertTrue(vm.chatDesk.canvas.workflow.graph.nodes.any { it.type == LoadImageNode.name })
        // …and the other way.
        type("a harbour")
        vm.openRecipe(RECIPES.first { it.id == "inpaint" })
        assertEquals("a red fox", prompt(vm.chatDesk.canvas).second)
        // ⭐ His edits are where he left them.
        vm.openRecipe(RECIPES.first { it.id == "txt2img" })
        assertEquals("a harbour", prompt(vm.canvas).second)
    }

    @Test
    fun aRunWritesOnTheFlowItBeganWith() {
        val node = prompt(vm.canvas).first
        val go = CompletableDeferred<Unit>()
        vm.on(vm.chatDesk) {
            assertNull(vm.run("canvas") {
                vm.runLog = RunLogState(startedAtMs = 1L)
                withContext(Dispatchers.IO) { go.await() }
                vm.noteNodeRun(NodeRun(node, PromptNode.name, Outcome.RAN, 5L, "the Chat's"))
            })
        }
        until { vm.chatDesk.runLog.running }
        assertTrue(vm.on(vm.chatDesk) { vm.renderingNow })
        assertFalse("the open flow is free to edit and to open another", vm.renderingNow)
        vm.openRecipe(RECIPES.first { it.id == "img2img" })
        assertTrue("it opened", vm.canvas.workflow.graph.nodes.any { it.type == LoadImageNode.name })
        // ⭐ Both run: the second is refused with a sentence that names the first.
        assertEquals(app.getString(R.string.run_chat_draws), vm.runCanvas())
        assertEquals("the same side again", app.getString(R.string.run_already_running), vm.on(vm.chatDesk) { vm.runCanvas() })
        // ⭐ The line in Default's bar, and none in the Chat's own.
        assertEquals(1L, vm.elsewhere(vm.openDesk)?.startedAtMs)
        assertNull(vm.elsewhere(vm.chatDesk))
        vm.showView(MainView.NODES)
        go.complete(Unit)
        until { !vm.busy }
        assertEquals("the Chat's", vm.chatDesk.status[node]?.detail)
        assertNull(vm.canvasStatus[node])
        assertNull("its time too", vm.nodeMs[node])
        assertFalse(vm.chatDesk.runLog.running)
        assertNull("over", vm.elsewhere(vm.openDesk))
    }

    /** ⭐ The new user: the Chat's flow began before any model was here, then one came; or its own was deleted. It asks only when nothing fits. */
    @Test
    fun theChatsFlowTakesAModelThatIsHereAndAsksOnlyForNone() {
        val (gone, here) = ModelCatalog.builtIn.filter { it.family == ModelCatalog.byId(V1_MODEL)!!.family && !it.isInpaint && !it.matte && !it.fill }.take(2)
        SelectedModel.set(app, gone.id)
        call("new_flow", """{"flow":"txt2img"}""")
        fun run() { vm.on(vm.chatDesk) { vm.runCanvas() }; until { !vm.busy } }
        run()
        assertNotNull("nothing is here: it asks", vm.missingModel)
        assertEquals(gone.id, model(vm.chatDesk.canvas))
        vm.dismissMissingModel()
        here.put()
        ModelCatalog.refreshInstalled(app)
        vm.useIfNoneHere(here, first = true)
        vm.ops.start = { false }
        run()
        assertNull("no question: ${vm.missingModel}", vm.missingModel)
        assertEquals(here.id, model(vm.chatDesk.canvas))
    }

    @Test
    fun theChatsFlowIsThereAfterAnotherStart() {
        vm.openRecipe(RECIPES.first { it.id == "txt2img" })
        type("a lighthouse")
        call("new_flow", """{"flow":"img2img"}""")
        call("set_params", """{"prompt":"a red fox"}""")
        val photo = File(app.filesDir, "photo.png").apply { writeBytes(ditSolidPng(64, 64, 0xFF336699.toInt())) }
        vm.on(vm.chatDesk) { vm.editCanvas { s -> s.setParam(s.workflow.graph.nodes.first { it.type == LoadImageNode.name }.id, "uri", photo.absolutePath) } }
        vm.flushAutosave()
        val chats = vm.chatDesk.canvas.workflow
        vm.viewModelScope.cancel()
        vm = HarnessViewModel(app)
        // ⚠ Before it was opened at all: a crash's report asks for its texts.
        assertTrue("a red fox" in vm.privateTexts())
        assertEquals(chats, vm.chatDesk.canvas.workflow)
        vm.restoreWorkflow()
        until { prompt(vm.canvas).second == "a lighthouse" }
        assertEquals("a red fox", prompt(vm.chatDesk.canvas).second)
        assertTrue("it is no flow of the list", com.abrah.nightmare.canvas.WorkflowStore(File(app.filesDir, "workflows")).saved().none { it.name == PickedFiles.CHAT })
    }

    /** ⚠ The sweep deletes what no flow names. */
    @Test
    fun aPhotoOnlyTheChatsFlowNamesIsKept() {
        fun sent(name: String) = File(File(app.filesDir, PickedFiles.SENT).apply { mkdirs() }, name).apply { writeBytes(byteArrayOf(1)) }
        val named = sent("agent_0123456789abcdef01234567.png")
        val nobodys = sent("agent_fedcba98765432100123456f.png")
        call("new_flow", """{"flow":"img2img"}""")
        vm.on(vm.chatDesk) { vm.editCanvas { s -> s.setParam(s.workflow.graph.nodes.first { it.type == LoadImageNode.name }.id, "uri", named.absolutePath) } }
        vm.flushAutosave()
        // ⚠ Old only now: the sweep this app began at its start may still be at work, and took both while no flow named one.
        for (f in listOf(named, nobodys)) assertTrue(f.setLastModified(1L))
        PickedFiles.sweep(app)
        assertTrue(named.isFile)
        assertFalse("the control", nobodys.isFile)
    }

    /** ⭐ Answer 6: no model named, the one the Chat used last. The app's own choice stays where it is. */
    @Test
    fun theChatsStarterFlowTakesTheModelItUsedLast() {
        val (mine, chats) = ModelCatalog.builtIn.filter { it.family == ModelCatalog.byId(V1_MODEL)!!.family && !it.isInpaint && !it.matte && !it.fill }.take(2)
        for (s in listOf(mine, chats)) s.put()
        ModelCatalog.refreshInstalled(app)
        assertTrue("the control: ${chats.id} is here", chats.installed(app))
        SelectedModel.set(app, mine.id)
        vm.openRecipe(RECIPES.first { it.id == "txt2img" })
        call("new_flow", """{"flow":"txt2img"}""")
        assertEquals("none used yet: the app's", mine.id, model(vm.chatDesk.canvas))
        call("set_params", """{"model":"${chats.id}"}""")
        call("new_flow", """{"flow":"txt2img"}""")
        assertEquals(chats.id, model(vm.chatDesk.canvas))
        assertEquals("the open flow", mine.id, model(vm.canvas))
        assertEquals("the app's choice", mine.id, SelectedModel.id)
        call("new_flow", """{"flow":"txt2img","model":"${mine.id}"}""")
        assertEquals("a named one wins", mine.id, model(vm.chatDesk.canvas))
    }

    /** ⭐ A window answers for the flow that asked, whatever is on screen. */
    @Test
    fun theWindowsAnswerIsForTheFlowThatAsked() {
        vm.openRecipe(RECIPES.first { it.id == "txt2img" })
        call("new_flow", """{"flow":"txt2img"}""")
        val open = vm.canvas.workflow
        vm.on(vm.chatDesk) { vm.runCanvas() }
        until { !vm.busy }
        assertNotNull("no model is here: it asks", vm.missingModel)
        vm.showView(MainView.NODES)
        vm.runFromWindow()
        until { !vm.busy }
        assertNotNull("the Chat's Run again", vm.missingModel)
        assertEquals(open, vm.canvas.workflow)
        assertNull("none of Default's", vm.runError)
        assertTrue(vm.canvasStatus.isEmpty())
        vm.dismissMissingModel()
        assertNull(vm.missingModel)
    }

    /** ⭐ …and a replacement goes into that flow alone, also where both name the same missing model. */
    @Test
    fun aReplacementGoesIntoTheFlowThatAsked() {
        vm.openRecipe(RECIPES.first { it.id == "txt2img" })
        call("new_flow", """{"flow":"txt2img"}""")
        val named = model(vm.canvas)!!
        assertEquals("the control: both name it", named, model(vm.chatDesk.canvas))
        val spec = ModelCatalog.byId(named)!!
        val other = ModelCatalog.all.first { it.family == spec.family && it.id != named && !it.isCustom && !it.fill && !it.matte }
        vm.on(vm.chatDesk) { vm.missingModel = HarnessViewModel.MissingModel.Checkpoint(named, other, substitute = true) }
        // ⚠ Its download is on its way already: no test opens the network.
        vm.installing = other.id
        vm.downloadMissingModel()
        assertEquals("the Chat's, which asked", other.id, model(vm.chatDesk.canvas))
        assertEquals("Default's stays", named, model(vm.canvas))
    }

    /** ⭐ "Send flow to Chat" gives a copy, "Open flow" on a picture of the Chat opens what made it in Default; each leaves the other side's flow alone. */
    @Test
    fun aFlowGoesFromOneSideToTheOther() {
        vm.openRecipe(RECIPES.first { it.id == "txt2img" })
        type("a lighthouse")
        vm.sendFlowToChat()
        assertEquals(MainView.AGENT, vm.canvasView)
        assertEquals("a lighthouse", prompt(vm.chatDesk.canvas).second)
        type("a harbour")
        assertEquals("a copy", "a lighthouse", prompt(vm.chatDesk.canvas).second)

        val bitmap = android.graphics.Bitmap.createBitmap(32, 16, android.graphics.Bitmap.Config.ARGB_8888)
        val file = File(app.cacheDir, "chat-own.png").apply { outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) } }
        com.abrah.nightmare.canvas.ResultsStore(File(app.filesDir, "results")).keep(bitmap, "img_chat", vm.chatDesk.canvas.workflow, NODE_TYPES, "1", "m", "a lighthouse")
        try {
            vm.refreshResults()
            until { vm.isKept("img_chat") }
            call("set_params", """{"prompt":"a red fox"}""")
            vm.openChatFlow(com.abrah.nightmare.agent.ChatItem.Picture(file.path, image = "img_chat"))
            until { vm.canvasView == MainView.NODES }
            assertEquals("the flow that made it", "a lighthouse", prompt(vm.canvas).second)
            until { vm.canvas.previews.values.any { it.first == "img_chat" } }
            assertEquals("the Chat's stays", "a red fox", prompt(vm.chatDesk.canvas).second)
        } finally { File(app.filesDir, "results").deleteRecursively() }
        // ⭐ What was open there is kept as its draft.
        vm.openRecipe(RECIPES.first { it.id == "txt2img" })
        assertEquals("a harbour", prompt(vm.canvas).second)
    }

    /** A Run of [d]'s flow as it goes on: its sampler's line, with the seed and the time. */
    private fun ran(d: com.abrah.nightmare.canvas.FlowDesk, seed: Int, ms: Long) = vm.on(d) {
        val n = vm.canvas.workflow.graph.nodes.first { it.type in IMAGE_SAMPLER_TYPES }
        vm.noteNodeRun(NodeRun(n.id, n.type, Outcome.RAN, ms, "seed $seed"))
    }
    private fun output(s: CanvasState) = s.workflow.graph.nodes.first { it.type == MediaOutputNode.name }.id
    private fun pixels() = android.graphics.Bitmap.createBitmap(32, 16, android.graphics.Bitmap.Config.ARGB_8888)
    private fun told(rows: List<Pair<String, String>>) = rows.joinToString("\n") { "${it.first}: ${it.second}" }
    private fun took(ms: Long) = com.abrah.nightmare.canvas.formatMs(ms)
    /** A picture of the Chat in its file, with the flow that made it beside the chat. Not in Results. */
    private fun chatsPicture(id: String): com.abrah.nightmare.agent.ChatItem.Picture {
        val file = File(app.cacheDir, "$id.png").apply { outputStream().use { pixels().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) } }
        com.abrah.nightmare.canvas.WorkflowStore(File(app.filesDir, PickedFiles.CHAT)).save(com.abrah.nightmare.agent.ChatStore.flowName(file.path), vm.chatDesk.canvas.workflow, NODE_TYPES)
        return com.abrah.nightmare.agent.ChatItem.Picture(file.path, node = output(vm.chatDesk.canvas), image = id)
    }

    /** ⭐ "Open flow" on a picture that is not in Results: its Info and its seed in Default are its own, not those of Default's last Run. */
    @Test
    fun aPictureNotInResultsTakesItsSeedAndTimesAlong() {
        vm.openRecipe(RECIPES.first { it.id == "txt2img" })
        call("new_flow", """{"flow":"txt2img"}""")
        ran(vm.chatDesk, 77, 4_321)
        val p = chatsPicture("img_mine")
        vm.on(vm.chatDesk) { vm.rememberForChat(p.node!!, "img_mine") }
        ran(vm.openDesk, 5, 98_765)
        vm.openChatFlow(p)
        until { vm.canvas.previews.values.any { it.first == "img_mine" } }
        val info = told(vm.detailsOfNode(output(vm.canvas)))
        assertTrue(info, took(4_321) in info && took(98_765) !in info)
        assertEquals("77", vm.seedShownOn(output(vm.canvas)))
        assertEquals("the viewer's and the lock's", "77", vm.canvas.openedSeeds["img_mine"])
    }

    /** ⭐ The app was closed since: what nobody knows any more is left out, in the Chat and after "Open flow", and never another Run's. */
    @Test
    fun afterAnotherStartAPictureHasNoOtherRunsSeed() {
        vm.openRecipe(RECIPES.first { it.id == "txt2img" })
        call("new_flow", """{"flow":"txt2img"}""")
        val p = chatsPicture("img_old")
        ran(vm.chatDesk, 6, 87_654)
        ran(vm.openDesk, 5, 98_765)
        var used = false
        vm.chatPictures.use(p) { used = true }
        until { used }
        assertNull("the Chat's newer Run", vm.chatPictures.seed(p))
        told(vm.chatPictures.details(p)).let { assertTrue(it, took(87_654) !in it) }
        vm.openChatFlow(p)
        until { vm.canvas.previews.values.any { it.first == "img_old" } }
        told(vm.detailsOfNode(output(vm.canvas))).let { assertTrue(it, took(98_765) !in it && took(87_654) !in it) }
        assertNull(vm.seedShownOn(output(vm.canvas)))
    }

    /** ⚠ …also when Default has drawn the same picture again since, so that its flow and pixels are here. */
    @Test
    fun afterAnotherStartAPictureDefaultDrewAgainHasNoOtherRunsSeed() {
        vm.openRecipe(RECIPES.first { it.id == "txt2img" })
        call("new_flow", """{"flow":"txt2img"}""")
        val p = chatsPicture("img_again")
        val out = output(vm.canvas)
        vm.editCanvas { it.setParam(out, MediaOutputNode.AUTOSAVE, "false") }
        vm.ops.images.put(pixels(), id = "img_again")
        val made = mapOf<String, Value>(out to Value.Image("img_again", 32, 16))
        vm.landBatchRun(GraphRun(emptyList(), made, totalMs = 1))
        vm.keepLanded(made, vm.canvas.workflow)
        ran(vm.chatDesk, 6, 87_654)
        var used = false
        vm.chatPictures.use(p) { used = true }
        assertTrue("the control: nothing had to be read", used)
        assertNull("the Chat's newer Run", vm.chatPictures.seed(p))
    }

    /** ⭐ …and one that is in Results has what its item says. */
    @Test
    fun afterAnotherStartResultsKnowsThePicturesSeed() {
        call("new_flow", """{"flow":"txt2img"}""")
        val p = chatsPicture("img_kept")
        com.abrah.nightmare.canvas.ResultsStore(File(app.filesDir, "results")).keep(pixels(), "img_kept", vm.chatDesk.canvas.workflow, NODE_TYPES, "33", "m", "a lighthouse")
        try {
            vm.refreshResults()
            until { vm.isKept("img_kept") }
            ran(vm.chatDesk, 6, 87_654)
            var used = false
            vm.chatPictures.use(p) { used = true }
            until { used }
            assertEquals("33", vm.chatPictures.seed(p))
        } finally { File(app.filesDir, "results").deleteRecursively() }
    }

    @Test
    fun theTwoAreTwo() {
        assertSame(vm.openDesk.canvas, vm.canvas)
        assertSame(vm.chatDesk.canvas, vm.on(vm.chatDesk) { vm.canvas })
        assertSame("back again", vm.openDesk.canvas, vm.canvas)
    }

    /** ⚠ Each file has its own order of saves: with one for both, a save of Default's taken before the Chat's landed was left out. */
    @Test
    fun theChatsSaveLeavesDefaultsToLand() {
        val earlier = vm.openDesk.saveOrder.ticket()
        call("set_params", """{"prompt":"a red fox"}""")
        val file = File(app.filesDir, "chat/current.json")
        until { file.isFile && "a red fox" in file.readText() }
        var landed = false
        vm.openDesk.saveOrder.write(earlier) { landed = true }
        assertTrue(landed)
    }

    /** ⭐ A Run that went on without a part: the notice names the Chat where it was the Chat's. */
    @Test
    fun theNoticeOfAPartLeftOutSaysWhoseRunItWas() {
        vm.on(vm.chatDesk) { vm.said("output", Said.Note("no details", failed = true)) }
        assertEquals(app.getString(R.string.agent_title) + ": no details", vm.failure!!.text)
        vm.said("output", Said.Note("no details", failed = true))
        assertEquals("no details", vm.failure!!.text)
    }
}
