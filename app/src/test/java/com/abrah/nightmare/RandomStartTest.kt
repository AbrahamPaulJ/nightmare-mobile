package com.abrah.nightmare

import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.canvas.RECIPES
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** ⭐ MOSS-Image's Text to image opens with a random prompt each time nobody changed or ran it (Abraham, 2026-12-30). */
@RunWith(RobolectricTestRunner::class)
class RandomStartTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val first = SelectedModel.id
    private val here = ModelCatalog.installedIds
    private val moss = ModelCatalog.builtIn.filter { it.family == Family.MOSS }
    private lateinit var hf: PromptListServer
    private lateinit var vm: HarnessViewModel

    @Before
    fun up() {
        PromptListServer.wipe(app)
        hf = PromptListServer(app)
        DeviceProbe.measuredForTest(DeviceProbe.Caps(arch = 79, vtcmMb = 8, measured = true, soc = "SM8750"))
        SelectedModel.set(app, moss.first().id)
        vm = HarnessViewModel(app)
    }

    @After
    fun down() {
        vm.viewModelScope.cancel()
        hf.close()
        PromptListServer.wipe(app)
        SelectedModel.set(app, first)
        ModelCatalog.installedIds = here
        DeviceProbe.measuredForTest(null)
        ModelCatalog.root(app).deleteRecursively()
        DitEngine.dir(app).deleteRecursively()
    }

    /** ⭐ Run itself, with the model here: it begins, and fails where the engine would load. */
    private fun run() {
        val spec = moss.first()
        for (f in spec.toFetch(app)) sparseFile(java.io.File(spec.ownDir(app), f.name), f.bytes)
        sparseFile(DitEngine.file(app), DitEngine.FILE_BYTES)
        java.io.File(DitEngine.dir(app), ".dit-engine").writeText(DitEngine.URL)
        var loads = 0
        vm.ops.start = { loads++; false }
        vm.runCanvas()
        until { loads > 0 && !vm.busy && !vm.renderingNow }
        assertNull(vm.missingModel)
        assertTrue("it failed", vm.runError != null)
    }

    private fun list(vararg ids: String = Array(40) { "m$it" }) {
        PromptLists.file(app, "moss").writeText(PromptListServer.pack("moss", 2, *ids))
        PromptPacks.forget()
        PromptPacks.ensureLoaded(app)
    }

    private fun open(id: String = "txt2img"): String { vm.openRecipe(RECIPES.first { it.id == id }); return prompt() }
    private fun node() = vm.canvas.workflow.graph.nodes.first { it.type == "core.prompt" }
    private fun prompt() = node().params["prompt"].orEmpty()
    private fun sampler() = vm.canvas.workflow.graph.nodes.single { it.type in IMAGE_SAMPLER_TYPES }
    private fun random(text: String) = text.startsWith("text m")
    private fun again(): String { open("img2img"); return open() }
    private fun until(what: () -> Boolean) {
        val end = System.currentTimeMillis() + 10_000
        while (true) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            if (what()) return
            assertTrue("waited 10 s", System.currentTimeMillis() < end)
            Thread.sleep(10)
        }
    }

    @Test
    fun anUntouchedFlowOpensWithAnotherPromptEachTime() {
        list()
        val seen = (1..5).map { again() }
        assertTrue(seen.toString(), seen.all(::random))
        assertEquals("every one once before any comes again", 5, seen.toSet().size)
        assertFalse("a random prompt is no edit", vm.activeFlow.dirty)
        assertNull("and nothing to go back from", PromptPacks.undoOf(node().id, prompt()))
        assertFalse("only this flow", random(open("img2img")))
        SelectedModel.set(app, ModelCatalog.builtIn.first { it.family == Family.ANIMA_DIT }.id)
        assertFalse("only MOSS", random(open()))
    }

    @Test
    fun anyChangeKeepsTheFlowAsItIs() {
        list()
        open()
        vm.editCanvas { it.setParam(node().id, "prompt", "my own words") }
        assertEquals("my own words", again())
        assertEquals("and at the next visit", "my own words", again())
    }

    @Test
    fun anotherSettingKeepsTheRandomPromptToo() {
        list()
        val was = open()
        vm.editCanvas { it.setParam(sampler().id, "seed", "7") }
        assertEquals(was, again())
        assertEquals("7", sampler().params["seed"])
        vm.editCanvas { it.setParam(sampler().id, "seed", "0") }
        assertNotEquals("set back to how it opened: untouched", was, again())
    }

    @Test
    fun aRunKeepsItsPrompt() {
        list()
        val was = open()
        run()
        assertEquals(was, again())
        assertEquals("and at the next visit", was, again())
    }

    /** ⚠ A Run that only asks for the model made nothing. */
    @Test
    fun aRunThatAsksForTheModelIsNone() {
        list()
        val was = open()
        vm.runCanvas()
        until { vm.missingModel != null && !vm.busy && !vm.renderingNow }
        vm.dismissMissingModel()
        assertNotEquals(was, again())
    }

    /** ⚠ The Chat asks about edits and a Run is none: the prompt of the picture was gone when it opened another flow. */
    @Test
    fun theChatOpeningAnotherFlowKeepsWhatWasRun() {
        list()
        val was = open()
        run()
        vm.openForAgent(RECIPES.first { it.id == "img2img" }.build(), "img2img")
        assertEquals(was, open())
        vm.openForAgent(RECIPES.first { it.id == "img2img" }.build(), "img2img")
        assertEquals("still", was, open())
    }

    @Test
    fun theChatOpeningAnotherFlowLeavesAnUntouchedOneUntouched() {
        list()
        val was = open()
        vm.openForAgent(RECIPES.first { it.id == "img2img" }.build(), "img2img")
        assertNotEquals(was, open())
    }

    /** ⚠ Another model wrote its own prompt over the one of a flow just saved. */
    @Test
    fun savedItIsThePersonsPrompt() {
        list()
        val was = open()
        vm.saveWorkflowAs("mine")
        assertNull(vm.workflowError)
        vm.selectModel(ModelCatalog.builtIn.first { it.family == Family.ANIMA_DIT })
        assertEquals(was, prompt())
    }

    /** ⚠ Swap flow took the random prompt along: the flow it opened counted as edited, and leaving it wrote over the draft there. */
    @Test
    fun aSwapLeavesTheOtherFlowsDraftAlone() {
        list()
        val own = open("img2img")
        vm.editCanvas { it.setParam(node().id, "prompt", "my own words") }
        open()
        vm.swapFlow(RECIPES.first { it.id == "img2img" })
        assertEquals("what it opens with", own, prompt())
        assertFalse("nothing of his in it", vm.activeFlow.dirty)
        open()
        assertEquals("my own words", open("img2img"))
    }

    /** ⚠ An edited flow takes its prompt along, his own or not. */
    @Test
    fun aSwapFromAnEditedFlowBringsThePromptToo() {
        list()
        val was = open()
        vm.editCanvas { it.setParam(sampler().id, "seed", "7") }
        vm.swapFlow(RECIPES.first { it.id == "img2img" })
        assertEquals("7", sampler().params["seed"])
        assertEquals(was, prompt())
    }

    /** ⚠ After a start of the app nothing says what the canvas was opened as: it is still nobody's prompt. */
    @Test
    fun aSwapAfterAnotherStartOfTheAppLeavesThePromptToo() {
        list()
        val own = open("img2img")
        val was = open()
        vm.flushAutosave()
        vm.viewModelScope.cancel()
        vm = HarnessViewModel(app)
        vm.restoreWorkflow()
        until { prompt() == was }
        vm.swapFlow(RECIPES.first { it.id == "img2img" })
        assertEquals(own, prompt())
    }

    /** ⚠ Edited after the Run, the Chat asked and he said it may go. */
    @Test
    fun theChatOpeningAnotherFlowKeepsNoEditedOne() {
        list()
        val was = open()
        run()
        vm.editCanvas { it.setParam(node().id, "prompt", "to be thrown away") }
        vm.openForAgent(RECIPES.first { it.id == "img2img" }.build(), "img2img")
        val next = open()
        assertTrue(next, random(next) && next != was)
    }

    @Test
    fun theChatOpeningAnotherFlowKeepsMovedNodes() {
        list()
        val was = open()
        vm.editCanvas { it.copy(workflow = it.workflow.moved(node().id, com.abrah.nightmare.canvas.Pt(1f, 2f))) }
        vm.openForAgent(RECIPES.first { it.id == "img2img" }.build(), "img2img")
        assertEquals(was, open())
        assertEquals(com.abrah.nightmare.canvas.Pt(1f, 2f), vm.canvas.workflow.positions[node().id])
    }

    /** ⭐ A node moved or resized by hand is a change as well. */
    @Test
    fun aMovedOrResizedNodeKeepsTheFlow() {
        list()
        val was = open()
        vm.editCanvas { it.copy(workflow = it.workflow.moved(node().id, com.abrah.nightmare.canvas.Pt(1f, 2f))) }
        assertEquals(was, again())
        assertEquals(com.abrah.nightmare.canvas.Pt(1f, 2f), vm.canvas.workflow.positions[node().id])
        SelectedModel.set(app, moss[1].id)
        val other = again()
        vm.editCanvas { it.copy(workflow = it.workflow.proseResized(node().id, 5)) }
        assertEquals(other, again())
        assertEquals(5, vm.canvas.workflow.proseLinesOf(node().id))
    }

    /** ⚠ The dice may have written the same prompt here once: no way back from an opening. */
    @Test
    fun anOpeningHasNoWayBackFromAnOldRoll() {
        list("m0")
        PromptPacks.note(app, "prompt", "words from long ago", "text m0")
        assertEquals("text m0", open())
        assertEquals("prompt", node().id)
        assertNull(PromptPacks.undoOf("prompt", "text m0"))
    }

    /** ⚠ The list came after the Run: the standard prompt it was made with stays as well. */
    @Test
    fun aRunKeepsTheStandardPromptToo() {
        val standard = open()
        assertEquals(SelectedModel.spec.starterPrompt, standard)
        run()
        list()
        assertEquals(standard, again())
    }

    /** ⭐ The app started again: the canvas comes back as it was, and is still untouched for the next opening. */
    @Test
    fun anotherStartOfTheAppBringsThePromptBack() {
        list()
        val was = open()
        vm.flushAutosave()
        vm.viewModelScope.cancel()
        vm = HarnessViewModel(app)
        vm.restoreWorkflow()
        until { prompt() == was }
        val next = again()
        assertTrue(next, random(next) && next != was)
    }

    @Test
    fun anotherModelOfTheFamilyKeepsItAndAnotherFamilyTakesItsOwn() {
        list()
        val was = open()
        vm.selectModel(moss[1])
        assertEquals(moss[1].id, sampler().params["model"])
        assertEquals(was, prompt())
        val anima = ModelCatalog.builtIn.first { it.family == Family.ANIMA_DIT }
        vm.selectModel(anima)
        assertEquals(anima.starterPrompt, prompt())
        vm.selectModel(moss.first())
        assertEquals("no roll into an open flow", moss.first().starterPrompt, prompt())
    }

    /** ⚠ What was run on one model stays when another is chosen with Use: each draft has its own answer. */
    @Test
    fun theDraftOfAnotherModelKeepsItsOwnAnswer() {
        list()
        val run = open()
        run()
        val t2i = RECIPES.first { it.id == "txt2img" }
        fun use(spec: ModelSpec): String { vm.askUse(spec); vm.confirmUse(spec, t2i); return prompt() }
        assertNotEquals(run, use(moss[1]))
        assertEquals(run, use(moss.first()))
    }

    @Test
    fun neitherSwapNorTheChatRolls() {
        list()
        open("img2img")
        vm.editCanvas { it.setParam(node().id, "prompt", "carried along") }
        vm.swapFlow(RECIPES.first { it.id == "txt2img" })
        assertEquals("carried along", prompt())
        vm.openForAgent(RECIPES.first { it.id == "txt2img" }.build(), "txt2img")
        assertEquals(SelectedModel.spec.starterPrompt, prompt())
    }

    // ---- the list by itself ----

    private fun lands() = PromptPacks.packs?.get("moss") != null && vm.promptLists.downloading == null

    /** ⭐ Quietly at the first opening, and the open flow is left alone. */
    @Test
    fun theListComesWithTheFirstOpening() {
        hf.host("moss", 2, "m1", "m2", "m3")
        ModelCatalog.installedIds = listOf(moss.first().id)
        val standard = open()
        until(::lands)
        assertEquals("not under his eyes", standard, prompt())
        assertNull(vm.missingModel)
        assertTrue(random(again()))
    }

    @Test
    fun aDeletedListStaysAway() {
        hf.host("moss", 2, "m1", "m2", "m3")
        ModelCatalog.installedIds = listOf(moss.first().id)
        list()
        vm.promptLists.delete("moss")
        open()
        vm.promptLists.fetchQuietly("moss", again = true)
        repeat(20) { org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); Thread.sleep(10) }
        assertEquals(emptyList<String>(), hf.asked.toList())
        assertNull(vm.promptLists.downloading)
        vm.installPromptList("moss")
        until(::lands)
        assertFalse(PromptPacks.leftOut(app, "moss"))
    }

    /** ⭐ No network: not a word, and not again before the app is started again. */
    @Test
    fun aFailureIsSilentAndAskedOnce() {
        ModelCatalog.installedIds = listOf(moss.first().id)
        val toasts = org.robolectric.shadows.ShadowToast.shownToastCount()
        val reported = ErrorReport.last
        val standard = open()
        until { hf.asked.isNotEmpty() && vm.promptLists.downloading == null }
        val asked = hf.asked.size
        assertEquals(standard, again())
        repeat(20) { org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); Thread.sleep(10) }
        assertEquals(asked, hf.asked.size)
        assertEquals(toasts, org.robolectric.shadows.ShadowToast.shownToastCount())
        assertNull(vm.failure)
        assertEquals("nor in a report", reported, ErrorReport.last)
    }
}
