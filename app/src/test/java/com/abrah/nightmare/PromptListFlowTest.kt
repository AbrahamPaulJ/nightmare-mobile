package com.abrah.nightmare

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.canvas.LocalPromptRolls
import com.abrah.nightmare.canvas.RollToggle
import com.abrah.nightmare.ui.NightmareTheme
import com.abrah.nightmare.ui.addonSize
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** ⭐ The dice without a list, in the real app model: the popup, the download, and the roll that was asked for. */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
@org.robolectric.annotation.Config(qualifiers = "w384dp-h700dp-xhdpi")
class PromptListFlowTest {
    @get:Rule(order = FastIdle.OUTER) val fastIdle = FastIdle()
    @get:Rule val rule = createComposeRule()

    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private lateinit var hf: PromptListServer
    private lateinit var vm: HarnessViewModel
    private var shown = ""

    @Before
    fun up() {
        PromptListServer.wipe(app)
        hf = PromptListServer(app)
        vm = HarnessViewModel(app)
        val flow = com.abrah.nightmare.canvas.CanvasState(com.abrah.nightmare.canvas.Workflow(Graph(listOf(
            Node("prompt", "core.prompt", mapOf("prompt" to "my own words")), Node("s", "moss.sample", inputs = mapOf("prompt" to Source("prompt"))),
        )), emptyMap()))
        vm.editCanvas { flow }
        PromptPacks.ensureLoaded(app)
    }

    @After
    fun down() {
        vm.viewModelScope.cancel()
        hf.close()
        PromptListServer.wipe(app)
    }

    private fun prompt() = vm.canvas.workflow.graph.byId["prompt"]?.params?.get("prompt").orEmpty()
    private fun s(id: Int, vararg a: Any) = app.getString(id, *a)

    private fun screen() {
        rule.setContent {
            NightmareTheme { CompositionLocalProvider(LocalPromptRolls provides vm.promptRolls) { Column {
                PromptPacks.diceFor(vm.canvas.workflow.graph, "prompt")?.let { d -> RollToggle(d, "prompt", prompt()) { shown = it } }
                vm.missingModel?.let { MissingModelDialog(it, vm) }
            } } }
        }
        rule.waitForIdle()
    }

    private fun tap() { rule.onNodeWithContentDescription(s(R.string.roll_action)).performClick(); rule.waitForIdle() }
    private fun until(what: () -> Boolean) = rule.waitUntil(10_000) { org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); what() }
    private fun listed() = (vm.missingModel as? HarnessViewModel.MissingModel.PromptList)?.listed

    @OptIn(com.github.takahirom.roborazzi.ExperimentalRoborazziApi::class)
    @Test
    fun theFirstTapAsksAndTheRollComesWithTheList() {
        hf.host("moss", 2, "a", "b", "c")
        screen()
        tap()
        until { listed() != null }
        assertEquals("nothing before he says yes", "my own words", prompt())
        rule.onNodeWithText(s(R.string.prompt_list_of, "MOSS-Image")).assertExists()
        rule.onNodeWithText(s(R.string.prompt_list_needs_body, 3, addonSize(hf.files["moss-2.json"]!!.size.toLong()))).assertExists()
        // ⭐ One window, not two: this one says it, and the dice never again.
        rule.onNodeWithText(s(R.string.roll_replaces)).assertExists()
        com.github.takahirom.roborazzi.captureScreenRoboImage(goldenPath(this, "prompt-list-popup-first"))
        rule.onNodeWithText(s(R.string.download)).performClick()
        until { vm.missingModel == null }
        val rolled = prompt()
        assertTrue(rolled, rolled in listOf("text a", "text b", "text c"))
        assertEquals("the box shows it", rolled, shown)
        assertEquals("my own words", PromptPacks.undoOf("prompt", rolled))
        // ⭐ From now on without asking.
        tap()
        assertNull(vm.missingModel)
        assertTrue(shown, shown in listOf("text a", "text b", "text c") && shown != rolled)
    }

    /** The popup with the list's count and size. */
    @OptIn(com.github.takahirom.roborazzi.ExperimentalRoborazziApi::class)
    @Test
    fun thePopup() {
        hf.host("moss", 2, *Array(300) { "m$it" })
        val listed = PromptLists.refresh(app).single().copy(bytes = 220_904)
        vm.missingModel = HarnessViewModel.MissingModel.PromptList("moss", listed)
        screen()
        com.github.takahirom.roborazzi.captureScreenRoboImage(goldenPath(this, "prompt-list-popup"))
    }

    /** ⚠ While the index is read: a moving bar and Cancel, nothing to accept. The clock stands, the bar never ends. */
    @OptIn(com.github.takahirom.roborazzi.ExperimentalRoborazziApi::class)
    @Test
    fun thePopupWhileTheIndexIsRead() {
        rule.mainClock.autoAdvance = false
        vm.missingModel = HarnessViewModel.MissingModel.PromptList("moss", null)
        screen()
        rule.mainClock.advanceTimeBy(500)
        com.github.takahirom.roborazzi.captureScreenRoboImage(goldenPath(this, "prompt-list-popup-reading"))
        rule.onNodeWithText(s(R.string.cancel)).assertExists()
        rule.onAllNodesWithText(s(R.string.download)).assertCountEquals(0)
    }

    @Test
    fun notNowForgetsTheRoll() {
        hf.host("moss", 2, "a", "b")
        screen()
        tap()
        until { listed() != null }
        rule.onNodeWithText(s(R.string.model_not_now)).performClick()
        rule.waitForIdle()
        vm.installPromptList("moss")
        until { PromptPacks.packs?.get("moss") != null && vm.promptLists.downloading == null }
        assertEquals("my own words", prompt())
    }

    /** ⚠ A dice tapped while the list comes by itself: nobody pressed anything yet, so it asks when the list is here. */
    @Test
    fun aListThatCameByItselfAsksBeforeItReplaces() {
        hf.host("moss", 2, "a", "b")
        hf.gate = java.util.concurrent.CountDownLatch(1)
        screen()
        vm.promptLists.fetchQuietly("moss")
        until { "moss-2.json" in hf.asked }
        tap()
        until { listed() != null }
        hf.gate.countDown()
        until { (vm.missingModel as? HarnessViewModel.MissingModel.PromptList)?.landed == true }
        rule.waitForIdle()
        assertEquals("my own words", prompt())
        rule.onNodeWithText(s(R.string.roll_replaces)).assertExists()
        rule.onNodeWithText(s(R.string.cancel)).performClick()
        rule.waitForIdle()
        assertNull(vm.missingModel)
        assertEquals("my own words", prompt())
        assertEquals("Cancel writes nothing into the box", "", shown)
        tap()
        rule.onNodeWithText(s(R.string.tag_replace)).performClick()
        rule.waitForIdle()
        // ⚠ With the list here the dice writes through the box, not the canvas.
        assertTrue(shown, shown.startsWith("text "))
        assertEquals("my own words", PromptPacks.undoOf("prompt", shown))
    }

    /** ⚠ Hidden, it asks nothing later: he may be on another screen by then. */
    @Test
    fun hiddenAListThatCameByItselfAsksNothing() {
        hf.host("moss", 2, "a", "b")
        hf.gate = java.util.concurrent.CountDownLatch(1)
        screen()
        vm.promptLists.fetchQuietly("moss")
        until { "moss-2.json" in hf.asked }
        tap()
        until { listed() != null }
        rule.onNodeWithText(s(R.string.model_hide)).performClick()
        rule.waitForIdle()
        hf.gate.countDown()
        until { PromptPacks.packs?.get("moss") != null && vm.promptLists.downloading == null }
        rule.waitForIdle()
        assertNull(vm.missingModel)
        assertEquals("my own words", prompt())
    }

    /** …and Replace in that window rolls. */
    @Test
    fun replaceInTheWindowThatCameWithTheListRolls() {
        hf.host("moss", 2, "a", "b")
        hf.gate = java.util.concurrent.CountDownLatch(1)
        screen()
        vm.promptLists.fetchQuietly("moss")
        until { "moss-2.json" in hf.asked }
        tap()
        until { listed() != null }
        hf.gate.countDown()
        until { (vm.missingModel as? HarnessViewModel.MissingModel.PromptList)?.landed == true }
        rule.waitForIdle()
        rule.onNodeWithText(s(R.string.tag_replace)).performClick()
        until { vm.missingModel == null }
        assertTrue(prompt(), prompt().startsWith("text "))
        assertEquals("the box shows it", prompt(), shown)
        assertEquals("my own words", PromptPacks.undoOf("prompt", prompt()))
        assertFalse("said once", PromptPacks.tells(app, "words"))
    }

    /** ⚠ Over an empty box the window does not say it, so Download there is no answer to it. */
    @Test
    fun downloadOverAnEmptyBoxIsNoAnswer() {
        hf.host("moss", 2, "a", "b")
        vm.editCanvas { it.setParam("prompt", "prompt", "") }
        screen()
        tap()
        until { listed() != null }
        rule.onAllNodesWithText(s(R.string.roll_replaces)).assertCountEquals(0)
        rule.onNodeWithText(s(R.string.download)).performClick()
        until { vm.missingModel == null }
        assertTrue(prompt(), prompt().startsWith("text "))
        assertTrue("still to be said", PromptPacks.tells(app, "words"))
    }

    /** ⭐ Hide: the download goes on and so does the roll, over what he typed meanwhile. */
    @Test
    fun hiddenItStillRolls() {
        hf.host("moss", 2, "a", "b")
        hf.gate = java.util.concurrent.CountDownLatch(1)
        screen()
        tap()
        until { listed() != null }
        rule.onNodeWithText(s(R.string.download)).performClick()
        until { vm.missingProgress != null }
        rule.onNodeWithText(s(R.string.model_hide)).performClick()
        rule.waitForIdle()
        vm.editCanvas { it.setParam("prompt", "prompt", "typed since") }
        hf.gate.countDown()
        until { prompt() != "typed since" }
        assertEquals("typed since", PromptPacks.undoOf("prompt", prompt()))
    }

    @Test
    fun withoutANetworkThePopupGoesAndTheBoxStays() {
        screen()
        tap()
        until { vm.missingModel == null }
        assertEquals("my own words", prompt())
        rule.onAllNodesWithText(s(R.string.download)).assertCountEquals(0)
        assertTrue(org.robolectric.shadows.ShadowToast.shownToastCount() > 0)
    }

    /** ⭐ A model that is downloading does not hold up a list of some hundred kB. */
    @Test
    fun aModelsDownloadDoesNotStandInItsWay() {
        hf.host("moss", 2, "a", "b")
        screen()
        vm.installing = "some-model"
        try {
            tap()
            until { listed() != null }
            rule.onNodeWithText(s(R.string.download)).performClick()
            until { vm.missingModel == null }
            assertTrue(prompt().startsWith("text "))
            assertEquals("some-model", vm.installing)
        } finally {
            vm.installing = null
        }
    }

    /** ⭐ The last prompt of a round, and the card, look for a newer list; nothing comes by itself. */
    @Test
    fun aRoundRolledThroughLooksForANewerList() {
        PromptPacks.told(app)
        hf.host("moss", 2, "a", "b")
        vm.installPromptList("moss")
        until { PromptPacks.packs?.get("moss") != null && vm.promptLists.downloading == null }
        hf.host("moss", 3, "a", "b", "c")
        screen()
        val asked = hf.asked.size
        tap()
        assertEquals("not at every roll", asked, hf.asked.size)
        tap()
        until { vm.promptLists.rows.first { it.family == "moss" }.update }
        assertNull("no popup", vm.missingModel)
        assertEquals(2, PromptPacks.packs?.get("moss")?.version)
        vm.installPromptList("moss")
        until { PromptPacks.packs?.get("moss")?.version == 3 && vm.promptLists.downloading == null }
        assertFalse(vm.promptLists.rows.first { it.family == "moss" }.update)
        vm.promptLists.delete("moss")
        assertFalse(vm.promptLists.rows.first { it.family == "moss" }.installed)
        assertEquals("the size of what a download brings", 3, vm.promptLists.rows.first { it.family == "moss" }.count)
    }
}
