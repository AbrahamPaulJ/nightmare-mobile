package com.abrah.nightmare.canvas

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Looper
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResult
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTouchHeightIsEqualTo
import androidx.compose.ui.test.assertTouchWidthIsEqualTo
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.longClick
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityOptionsCompat
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.DescribeMode
import com.abrah.nightmare.FastIdle
import com.abrah.nightmare.R
import com.abrah.nightmare.goldenPath
import com.abrah.nightmare.ui.NightmareTheme
import com.abrah.nightmare.vlm.PromptKind
import com.abrah.nightmare.vlm.PromptScene
import com.abrah.nightmare.vlm.PromptSlot
import com.abrah.nightmare.vlm.PromptStore
import com.github.takahirom.roborazzi.captureScreenRoboImage
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** ⭐ The windows of Describe and Enhance (the user's yes to the sheet, 2026-12-29): the list of prompts, the editor, the answer. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
// ⭐ At the user's phone's width, with the window that phone gives.
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class PromptWindowTest {
    @get:Rule(order = FastIdle.OUTER)
    val fastIdle = FastIdle()

    @get:Rule
    val rule = createComposeRule()

    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val kind = PromptKind.DESCRIBE_TAGS
    private val slot = PromptSlot(kind)
    private var box = ""

    @Before
    @After
    fun clean() { app.getSharedPreferences("vlm", 0).edit().clear().commit() }

    private fun text(id: Int, vararg a: Any) = app.getString(id, *a)
    private fun tap(id: Int, vararg a: Any) {
        // ⚠ In the part that scrolls, or a button beside it.
        rule.onNodeWithText(text(id, *a)).let { n -> runCatching { n.performScrollTo() }; n.performClick() }
        rule.waitForIdle()
    }

    private fun picture(argb: Int) = android.graphics.Bitmap.createBitmap(90, 60, android.graphics.Bitmap.Config.ARGB_8888).apply { eraseColor(argb) }.asImageBitmap()

    private fun describe(prompt: String = "", mode: DescribeMode = DescribeMode.VLM_TAGS, answer: String? = null) {
        rule.setContent {
            var now by remember { mutableStateOf(prompt) }
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides picker) { NightmareTheme(darkTheme = true) {
                DescribeToggle(
                    prompt = now,
                    pictures = listOf(DescribePicture("Photo", "a", picture(0xFFB5651D.toInt())), DescribePicture("Result", "b", picture(0xFF2E8B57.toInt()))),
                    defaultMode = mode, visionMode = mode,
                    onDescribe = { _, _, _, done -> done(answer) },
                    onWrite = { now = it; box = it },
                    isReady = { true },
                    negative = mode == DescribeMode.VLM_FLAWS,
                )
            } }
        }
        rule.onNodeWithContentDescription(text(R.string.describe_action)).performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Photo").performClick()
        rule.waitForIdle()
    }

    /** ⭐ The swap for this one time, from Other prompts. */
    private fun swapOnce() { others(0); tap(R.string.enhance_use) }

    private fun others(n: Int) = tap(if (n == 0) R.string.prompts_others else R.string.prompts_others_count, n)

    /** ⭐ A hold shows the name and opens nothing. */
    @Test
    fun aHoldOnlyShowsTheName() {
        rule.setContent { NightmareTheme(darkTheme = true) { EnhanceToggle(prompt = "a cat", onEnhance = { _, _, _ -> }, onWrite = {}) } }
        rule.onNodeWithContentDescription(text(R.string.enhance_action)).performTouchInput { longClick() }
        rule.waitForIdle()
        rule.onNodeWithText(text(R.string.enhance_write)).assertDoesNotExist()
    }

    @Test
    fun aNewPromptIsNamedKeptAndMadeTheDefault() {
        describe()
        others(0)
        rule.onNodeWithText(text(R.string.prompts_apps_own)).assertIsDisplayed()
        tap(R.string.prompts_new)
        rule.onNodeWithText(text(R.string.save)).assertIsNotEnabled()
        rule.onNodeWithText(text(R.string.name)).performTextInput("Clothes")
        rule.onNodeWithText(text(R.string.prompts_instructions)).performTextInput("Only the clothes.")
        tap(R.string.save)
        assertNull("kept, the app's own still runs", PromptStore.own(app, slot))
        rule.onNodeWithText("Only the clothes.").assertIsDisplayed()
        tap(R.string.prompts_set_default)
        assertEquals("Only the clothes.", PromptStore.own(app, slot))
        tap(R.string.close)
        rule.onNode(hasSetTextAction()).assertExists()
        rule.onNodeWithText("Clothes").assertExists()
        rule.onNodeWithText(text(R.string.prompts_others_count, 1)).assertExists()
    }

    /** ⭐ Every delete asks, and the app's own offers none. */
    @Test
    fun aDeleteAsksAndTheAppsOwnHasNone() {
        PromptStore.save(app, slot, null, "Clothes", "Only the clothes.", default = true)
        describe()
        others(1)
        rule.onNodeWithContentDescription(text(R.string.prompts_delete_named, text(kind.label))).assertDoesNotExist()
        rule.onNodeWithContentDescription(text(R.string.prompts_delete_named, "Clothes")).performClick()
        rule.waitForIdle()
        assertEquals("asked first", 1, PromptStore.items(app, kind).size)
        tap(R.string.delete)
        assertEquals(0, PromptStore.items(app, kind).size)
        rule.onNodeWithText("Clothes").assertDoesNotExist()
    }

    /** ⚠ The pencil on the app's own makes one of the person's; the app's stays. */
    @Test
    fun editingTheAppsOwnMakesACopy() {
        describe()
        others(0)
        rule.onNodeWithContentDescription(text(R.string.prompts_edit_named, text(kind.label))).performClick()
        rule.waitForIdle()
        rule.onNodeWithText(kind.builtIn).performTextReplacement("Mine now.")
        tap(R.string.save)
        assertEquals("Mine now.", PromptStore.own(app, slot))
        rule.onNodeWithText(text(R.string.prompts_apps_own)).assertExists()
        rule.onNodeWithText("My prompt").assertExists()
    }

    /** ⚠ Back, a tap outside and Cancel ask once when something was typed, and not when nothing was. */
    @Test
    fun leavingTheEditorAsksOnlyForWhatWasTyped() {
        PromptStore.save(app, slot, null, "Clothes", "Only the clothes.", default = false)
        describe()
        others(1)
        fun edit() { rule.onNodeWithContentDescription(text(R.string.prompts_edit_named, "Clothes")).performClick(); rule.waitForIdle() }
        edit()
        tap(R.string.cancel)
        rule.onNodeWithText(text(R.string.prompts_leave_title)).assertDoesNotExist()
        edit()
        rule.onNodeWithText("Only the clothes.").performTextReplacement("Only the shoes.")
        rule.runOnIdle { org.robolectric.shadows.ShadowDialog.getLatestDialog().let { (it as androidx.activity.ComponentDialog).onBackPressedDispatcher.onBackPressed() } }
        rule.waitForIdle()
        rule.onNodeWithText(text(R.string.prompts_leave_title)).assertExists()
        rule.onNodeWithText("Only the shoes.").assertExists()
        tap(R.string.prompts_leave)
        assertEquals("Only the clothes.", PromptStore.items(app, kind).single().text)
        rule.onNodeWithText(text(R.string.prompts_apps_own)).assertExists()
    }

    /** ⚠ Dark mode or another text size draws the screen anew: the window, the editor and what is typed are still there. */
    @Test
    fun whatIsTypedOutlivesANewScreen() {
        val tester = androidx.compose.ui.test.junit4.StateRestorationTester(rule)
        tester.setContent { NightmareTheme(darkTheme = true) { EnhanceToggle(prompt = "a cat", onEnhance = { _, _, _ -> }, onWrite = {}) } }
        rule.onNodeWithContentDescription(text(R.string.enhance_action)).performClick()
        rule.waitForIdle()
        others(0)
        tap(R.string.prompts_new)
        rule.onNodeWithText(text(R.string.name)).performTextInput("Hat")
        rule.onNodeWithText(text(R.string.prompts_instructions)).performTextInput("Only the hat.")
        tester.emulateSavedInstanceStateRestore()
        rule.waitForIdle()
        rule.onNodeWithText("Hat").assertExists()
        tap(R.string.save)
        assertEquals("Only the hat.", PromptStore.items(app, com.abrah.nightmare.vlm.PromptKind.ENHANCE_PROSE).single().text)
    }

    /** ⚠ An emptied field writes nothing under the person's name, and leaves their text as it was. */
    @Test
    fun anEmptiedPromptCannotRun() {
        PromptStore.save(app, slot, null, "Clothes", "Only the clothes.", default = true)
        describe()
        rule.onNode(hasSetTextAction()).performTextReplacement("")
        rule.waitForIdle()
        rule.onNodeWithText(text(R.string.describe_go)).assertIsNotEnabled()
        assertEquals("Only the clothes.", PromptStore.own(app, slot))
        rule.onNode(hasSetTextAction()).performTextReplacement("Only the hat.")
        rule.waitForIdle()
        rule.onNodeWithText(text(R.string.describe_go)).assertIsEnabled()
        assertEquals("Only the hat.", PromptStore.own(app, slot))
    }

    /** ⚠ A model that reads no picture: the switch is off and locked, and says why. */
    @Test
    fun aModelWithoutEyesLocksTheSwitch() {
        val root = com.abrah.nightmare.ModelCatalog.root(app)
        com.abrah.nightmare.sparseFile(java.io.File(root, "krea2_turbo/llm.gguf"), com.abrah.nightmare.vlm.PromptSources.VL4B.bytes)
        try {
            enhanceInpaint()
            rule.onNodeWithText(text(R.string.enhance_no_eyes)).assertExists()
            rule.onNode(androidx.compose.ui.test.isToggleable()).assertIsNotEnabled()
            tap(R.string.enhance_write)
            assertEquals(listOf<String?>(null), sent)
        } finally { root.deleteRecursively() }
    }

    /** ⚠ Letters typed and taken back leave nothing behind in the list. */
    @Test
    fun typedAndTakenBackIsNoPrompt() {
        describe()
        rule.onNode(hasSetTextAction()).performTextReplacement("x")
        rule.onNode(hasSetTextAction()).performTextReplacement(kind.builtIn)
        others(1)
        assertEquals(0, PromptStore.items(app, kind).size)
        assertEquals(0, rule.onAllNodesWithText("My prompt").fetchSemanticsNodes().size)
    }

    /** ⭐ The user, 2026-12-30: "selectable so i can copy. Also add a copy btn". Neither writes into the box. */
    @Test
    fun theAnswerCanBeSelectedAndCopied() {
        val answer = "1girl, solo, blonde hair"
        describe("masterpiece", answer = answer)
        tap(R.string.describe_go)
        val handle = androidx.compose.ui.test.SemanticsMatcher("a selection handle") { n -> n.config.any { it.key.name == "SelectionHandleInfo" } }
        assertEquals(0, rule.onAllNodes(handle).fetchSemanticsNodes().size)
        rule.onNodeWithText(answer).performTouchInput { longClick(androidx.compose.ui.geometry.Offset(20f, 20f)) }
        rule.waitForIdle()
        assertEquals("a word is selected", 2, rule.onAllNodes(handle).fetchSemanticsNodes().size)
        rule.onNodeWithContentDescription(text(R.string.copy)).performClick()
        rule.waitForIdle()
        val clip = app.getSystemService(android.content.ClipboardManager::class.java).primaryClip
        assertEquals(answer, clip?.getItemAt(0)?.text?.toString())
        assertEquals("", box)
        rule.onNodeWithText(text(R.string.enhance_use)).assertExists()
    }

    @Test
    fun theAnswerIsAddedAfterThePrompt() {
        describe("masterpiece", answer = "1girl, solo")
        tap(R.string.describe_go)
        assertEquals("nothing before the answer to it", "", box)
        tap(R.string.describe_add)
        assertEquals("masterpiece, 1girl, solo", box)
    }

    /** ⭐ Enhance: used, then Undo stays a tap. */
    @Test
    fun enhanceUsesAndUndoes() {
        rule.setContent {
            var now by remember { mutableStateOf("a cat") }
            NightmareTheme(darkTheme = true) { EnhanceToggle(prompt = now, onEnhance = { _, _, done -> done("A cat asleep.") }, onWrite = { now = it; box = it }) }
        }
        rule.onNodeWithContentDescription(text(R.string.enhance_action)).performClick()
        rule.waitForIdle()
        tap(R.string.enhance_write)
        tap(R.string.enhance_use)
        assertEquals("A cat asleep.", box)
        rule.onNodeWithContentDescription(text(R.string.enhance_undo)).performClick()
        rule.waitForIdle()
        assertEquals("a cat", box)
    }

    private val sent = mutableListOf<String?>()

    private fun enhanceInpaint() {
        rule.setContent {
            NightmareTheme(darkTheme = true) {
                EnhanceToggle(
                    prompt = "replace her with a knight", onEnhance = { _, p, _ -> sent += p }, onWrite = {},
                    family = com.abrah.nightmare.vlm.PromptEnhance.Instructions.TAGS,
                    picture = EnhancePicture(PromptScene.INPAINT, "img-1", picture(0xFFB5651D.toInt())),
                )
            }
        }
        rule.onNodeWithContentDescription(text(R.string.enhance_action)).performClick()
        rule.waitForIdle()
    }

    /** ⚠ The switch itself: the middle of its row, where a test taps, can be the (i). */
    private fun look() {
        rule.onNode(androidx.compose.ui.test.isToggleable()).performClick()
        rule.waitForIdle()
    }

    /** ⭐ The character swap: its switch, whom it took and who goes over the prompt, and neither Add nor Try again. */
    @Test
    fun aSwapSaysWhoComesAndWhoGoes() {
        val prompt = "1girl, 1boy, standing, street, on the left a boy, short black hair, grey suit, on the right rem, re:zero, blue hair, short hair, maid headdress, maid"
        var asked = 0
        rule.setContent {
            var now by remember { mutableStateOf("make her Rem from Re Zero") }
            NightmareTheme(darkTheme = true) {
                EnhanceToggle(
                    prompt = now, onEnhance = { _, p, _ -> sent += p }, onWrite = { now = it; box = it },
                    family = com.abrah.nightmare.vlm.PromptEnhance.Instructions.TAGS,
                    picture = EnhancePicture(PromptScene.INPAINT, "img-1", picture(0xFFB5651D.toInt()), swaps = true),
                    onSwap = { second, done -> org.junit.Assert.assertNull("none unless added", second); asked++; done(com.abrah.nightmare.vlm.SwapPrompt.Result(prompt, "rem", "re:zero", "a girl, long red hair, red dress", "model")) },
                )
            }
        }
        rule.onNodeWithContentDescription(text(R.string.enhance_action)).performClick()
        rule.waitForIdle()
        rule.onNodeWithText(text(R.string.enhance_look)).assertExists()
        swapOnce()
        rule.waitForIdle()
        rule.onNodeWithText(text(R.string.enhance_look)).assertDoesNotExist()
        rule.onNodeWithText(text(R.string.swap_second)).assertExists()
        rule.onNodeWithContentDescription(text(R.string.agent_detach)).assertDoesNotExist()
        shot("prompt-window-swap")
        tap(R.string.enhance_write)
        assertEquals("the swap alone was asked", 1 to 0, asked to sent.size)
        rule.onNodeWithText(text(R.string.swap_taken, "rem, re:zero")).assertExists()
        rule.onNodeWithText(text(R.string.swap_goes, "a girl, long red hair, red dress")).assertExists()
        rule.onNodeWithText(text(R.string.describe_add)).assertDoesNotExist()
        rule.onNodeWithText(text(R.string.enhance_again)).assertDoesNotExist()
        shot("prompt-window-swap-answer")
        tap(R.string.enhance_use)
        assertEquals(prompt, box)
    }

    /** ⭐⭐ A swap that failed: Enhance's window again, still the swap, with what happened and the share icon behind it. ⚠ Not for a failure of something else. */
    @Test
    fun aFailedSwapComesBackWithItsLog() {
        var failure by mutableStateOf<com.abrah.nightmare.ui.Failure?>(null)
        var end: ((com.abrah.nightmare.vlm.SwapPrompt.Result?) -> Unit)? = null
        rule.setContent {
            CompositionLocalProvider(com.abrah.nightmare.ui.LocalFailure provides com.abrah.nightmare.ui.FailureNow(failure) { failure = null }) { NightmareTheme(darkTheme = true) {
                EnhanceToggle(
                    prompt = "make her Rem from Re Zero", onEnhance = { _, _, _ -> }, onWrite = {},
                    family = com.abrah.nightmare.vlm.PromptEnhance.Instructions.TAGS,
                    picture = EnhancePicture(PromptScene.INPAINT, "img-1", picture(0xFFB5651D.toInt()), swaps = true),
                    onSwap = { _, done -> end = done },
                )
            } }
        }
        reopen()
        swapOnce()
        tap(R.string.enhance_write)
        rule.runOnIdle { failure = com.abrah.nightmare.ui.Failure(DESCRIBE, "Another one's.") }
        rule.waitForIdle()
        rule.onNodeWithText(text(R.string.enhance_write)).assertDoesNotExist()
        rule.runOnIdle { end!!(null); failure = com.abrah.nightmare.ui.Failure(ENHANCE, "It stopped.", "ITS REPORT") }
        rule.waitForIdle()
        rule.onNodeWithText("It stopped.").assertExists()
        rule.onNodeWithText(text(R.string.swap_character_hint)).assertExists()
        rule.onNodeWithContentDescription(text(R.string.err_details)).performClick()
        rule.waitForIdle()
        rule.onNodeWithText("ITS REPORT").assertExists()
        rule.onNodeWithText(text(R.string.err_share)).assertExists()
    }

    private var swaps = 0

    private fun enhanceSwap(here: Boolean = true) {
        rule.setContent {
            NightmareTheme(darkTheme = true) {
                EnhanceToggle(
                    prompt = "make her Rem from Re Zero", onEnhance = { _, p, _ -> sent += p }, onWrite = {},
                    family = com.abrah.nightmare.vlm.PromptEnhance.Instructions.TAGS,
                    picture = EnhancePicture(PromptScene.INPAINT, "img-1", picture(0xFFB5651D.toInt()), swaps = here),
                    onSwap = if (here) { _, _ -> swaps++ } else null,
                )
            }
        }
        rule.onNodeWithContentDescription(text(R.string.enhance_action)).performClick()
        rule.waitForIdle()
    }

    private fun reopen() {
        rule.onNodeWithContentDescription(text(R.string.enhance_action)).performClick()
        rule.waitForIdle()
    }

    /** ⭐ The user, 2026-12-30: "Dont make it the default". "Use it" is one swap, and the next Enhance is the ordinary one again. */
    @Test
    fun aSwapIsAskedForInOtherPromptsAndRunsOnce() {
        enhanceSwap()
        rule.onNodeWithText(text(R.string.swap_character)).assertDoesNotExist()
        rule.onNode(hasSetTextAction()).assertExists()
        swapOnce()
        rule.onNodeWithText(text(R.string.swap_character_hint)).assertExists()
        rule.onNodeWithText(text(R.string.inspector_reset)).assertDoesNotExist()
        rule.onNode(hasSetTextAction()).assertDoesNotExist()
        tap(R.string.enhance_write)
        assertEquals(1 to 0, swaps to sent.size)
        assertEquals("no default was changed", false, PromptStore.swaps(app))
        reopen()
        rule.onNodeWithText(text(R.string.swap_character_hint)).assertDoesNotExist()
        tap(R.string.enhance_write)
        assertEquals(1 to 1, swaps to sent.size)
    }

    /** ⭐ Set as default: every Enhance is a swap, until Reset; the person's own prompts stay in the list. */
    @Test
    fun aSwapAsTheDefaultStaysUntilReset() {
        val tags = PromptSlot(PromptKind.ENHANCE_TAGS)
        PromptStore.save(app, tags, null, "Mine", "Only the hat.", default = true)
        enhanceSwap()
        others(1)
        rule.onAllNodesWithText(text(R.string.prompts_set_default))[1].performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals("one default in the list", 1, rule.onAllNodesWithText(text(R.string.prompts_is_default)).fetchSemanticsNodes().size)
        tap(R.string.close)
        repeat(2) {
            tap(R.string.enhance_write)
            reopen()
        }
        assertEquals(2 to 0, swaps to sent.size)
        tap(R.string.inspector_reset)
        rule.onNodeWithText(PromptKind.ENHANCE_TAGS.builtIn).assertExists()
        rule.onNodeWithText(text(R.string.inspector_reset)).assertIsNotEnabled()
        assertEquals(false to null, PromptStore.swaps(app) to PromptStore.own(app, tags))
        assertEquals("Only the hat.", PromptStore.items(app, PromptKind.ENHANCE_TAGS).single().text)
        tap(R.string.enhance_write)
        assertEquals(2 to 1, swaps to sent.size)
    }

    /** ⭐ Another one set as default takes the swap's place. */
    @Test
    fun anotherDefaultEndsTheSwap() {
        PromptStore.setSwaps(app, true)
        enhanceSwap()
        others(0)
        tap(R.string.prompts_set_default)
        assertEquals(false, PromptStore.swaps(app))
        tap(R.string.close)
        rule.onNodeWithText(PromptKind.ENHANCE_TAGS.builtIn).assertExists()
    }

    /** ⚠ Where no swap can be, one set as the default changes nothing and is not in the list. */
    @Test
    fun aSwapAsTheDefaultIsNothingElsewhere() {
        PromptStore.setSwaps(app, true)
        enhanceSwap(here = false)
        rule.onNodeWithText(PromptKind.ENHANCE_TAGS.builtIn).assertExists()
        rule.onNodeWithText(text(R.string.inspector_reset)).assertIsNotEnabled()
        others(0)
        rule.onNodeWithText(text(R.string.swap_character)).assertDoesNotExist()
        rule.onNodeWithText(text(R.string.prompts_is_default)).assertExists()
        tap(R.string.close)
        tap(R.string.enhance_write)
        assertEquals(0 to 1, swaps to sent.size)
    }

    /** ⚠ A Save under the swap keeps the stored default: every other flow still runs it. */
    @Test
    fun savingAPromptWhileTheSwapIsTheDefaultKeepsTheDefaultUnderIt() {
        val tags = PromptSlot(PromptKind.ENHANCE_TAGS)
        val mine = PromptStore.save(app, tags, null, "Mine", "Only the hatt.", default = true)
        PromptStore.setSwaps(app, true)
        enhanceSwap()
        others(1)
        rule.onNodeWithContentDescription(text(R.string.prompts_edit_named, "Mine")).performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Only the hatt.").performTextReplacement("Only the hat.")
        tap(R.string.save)
        assertEquals(mine.id to "Only the hat.", PromptStore.default(app, tags)?.let { it.id to it.text })
        assertEquals("the swap still runs here", true, PromptStore.swaps(app))
    }

    /** ⚠ Emptied over the app's own there is nothing stored, and Reset is the way back. */
    @Test
    fun resetBringsBackAnEmptiedAppsOwn() {
        describe()
        rule.onNode(hasSetTextAction()).performTextReplacement("")
        rule.waitForIdle()
        rule.onNodeWithText(text(R.string.describe_go)).assertIsNotEnabled()
        tap(R.string.inspector_reset)
        rule.onNodeWithText(kind.builtIn).assertExists()
        rule.onNodeWithText(text(R.string.describe_go)).assertIsEnabled()
        rule.onNodeWithText(text(R.string.inspector_reset)).assertIsNotEnabled()
        assertEquals(0, PromptStore.items(app, kind).size)
    }

    /** ⭐ Two ways out of "Use it" with nothing written: the list again, and Close. */
    @Test
    fun useItEndsWithTheListAndWithClose() {
        enhanceSwap()
        swapOnce()
        others(0)
        tap(R.string.close)
        rule.onNodeWithText(PromptKind.ENHANCE_TAGS.builtIn).assertExists()
        swapOnce()
        tap(R.string.close)
        reopen()
        rule.onNodeWithText(PromptKind.ENHANCE_TAGS.builtIn).assertExists()
        tap(R.string.enhance_write)
        assertEquals(0 to 1, swaps to sent.size)
    }

    /** ⚠ A model that reads no picture cannot swap: said there, and Write waits. */
    @Test
    fun aSwapAsTheDefaultSaysWhenTheModelHasNoEyes() {
        val root = com.abrah.nightmare.ModelCatalog.root(app)
        com.abrah.nightmare.sparseFile(java.io.File(root, "krea2_turbo/llm.gguf"), com.abrah.nightmare.vlm.PromptSources.VL4B.bytes)
        try {
            PromptStore.setSwaps(app, true)
            enhanceSwap()
            rule.onNodeWithText(text(R.string.enhance_no_eyes)).assertExists()
            rule.onNodeWithText(text(R.string.enhance_write)).assertIsNotEnabled()
        } finally { root.deleteRecursively() }
    }

    /** ⭐ …and names the way out where the phone has a model that reads pictures. */
    @Test
    fun aSwapPointsToTheModelThatReadsPictures() {
        val root = com.abrah.nightmare.ModelCatalog.root(app)
        fun file(path: String, f: com.abrah.nightmare.RemoteFile) = com.abrah.nightmare.sparseFile(java.io.File(root, path), f.bytes)
        file("krea2_turbo/llm.gguf", com.abrah.nightmare.vlm.PromptSources.VL4B)
        file("fibo2_dev/llm_vision.gguf", com.abrah.nightmare.vlm.PromptSources.VL4B_VISION)
        file("flux2_klein_9b/llm.gguf", com.abrah.nightmare.vlm.PromptSources.QWEN3_8B)
        val devices = com.abrah.nightmare.vlm.VisionDescriber.devicesOverride
        com.abrah.nightmare.vlm.VisionDescriber.devicesOverride = "HTP0"
        try {
            com.abrah.nightmare.vlm.EnhanceSettings.setModel(app, com.abrah.nightmare.vlm.PromptSources.Kind.QWEN3_8B)
            PromptStore.setSwaps(app, true)
            enhanceSwap()
            rule.onNodeWithText(text(R.string.swap_no_eyes)).assertExists()
            rule.onNodeWithText(text(R.string.enhance_write)).assertIsNotEnabled()
        } finally {
            com.abrah.nightmare.vlm.VisionDescriber.devicesOverride = devices
            root.deleteRecursively()
        }
    }

    /** ⭐ With "Look at the picture" on it is that default Reset changes; the one without a picture stays. */
    @Test
    fun resetWithThePictureLeavesTheOneWithoutIt() {
        val plain = PromptSlot(PromptKind.ENHANCE_TAGS)
        val seen = PromptSlot(PromptKind.ENHANCE_TAGS, PromptScene.INPAINT)
        PromptStore.save(app, plain, null, "Mine", "Only the hat.", default = true)
        PromptStore.save(app, seen, null, "Hers", "Only the coat.", default = true)
        enhanceInpaint()
        look()
        tap(R.string.inspector_reset)
        assertEquals("Only the hat." to null, PromptStore.own(app, plain) to PromptStore.own(app, seen))
        assertEquals(2, PromptStore.items(app, PromptKind.ENHANCE_TAGS).size)
    }

    /** ⚠ The page of a real Text to image prompt, with the swap wired as the app wires it and set as the default: the ordinary Enhance. */
    @Test
    fun textToImageKnowsNoSwap() {
        PromptStore.setSwaps(app, true)
        val graph = defaultWorkflow().graph
        val node = graph.nodes.first { it.type == com.abrah.nightmare.PromptNode.name }
        val pe = com.abrah.nightmare.vlm.PromptEnhance
        assertNull(pe.swapNode(graph, node.id))
        rule.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides picker, LocalSwapPrompt provides { _, _, _, _ -> swaps++ }) {
                NightmareTheme(darkTheme = true) {
                    androidx.compose.foundation.layout.Column {
                        NodeInspectorBody(
                            nodeId = node.id, node = node, type = com.abrah.nightmare.NODE_TYPES[node.type],
                            onSetParam = { _, _, _ -> }, onDelete = {}, onReset = {},
                            onEnhance = { _, _, _, p, _ -> sent += p },
                            enhanceFamily = pe.targetFor(graph, node.id).instructions,
                            enhancePicture = enhancePictureFor(graph, node.id, { "img-1" }) { null },
                        )
                    }
                }
            }
        }
        rule.onAllNodes(androidx.compose.ui.test.hasContentDescription(text(R.string.enhance_action)))[0].performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithText(pe.targetFor(graph, node.id).instructions.kind.builtIn).assertExists()
        others(0)
        rule.onNodeWithText(text(R.string.swap_character)).assertDoesNotExist()
        tap(R.string.close)
        tap(R.string.enhance_write)
        assertEquals(0 to 1, swaps to sent.size)
    }

    private var photoThere by mutableStateOf(false)
    private var masked by mutableStateOf(false)

    /** Enhance over a real Anima Inpaint, wired as the inspector wires it, its photo and mask as [photoThere] and [masked] say. */
    private fun enhanceAnimaInpaint() {
        val anima = com.abrah.nightmare.SdSampler.ALL.first { it.inpaint && it.family == com.abrah.nightmare.Family.ANIMA_DIT }.name
        val tap = com.abrah.nightmare.MaskState(listOf(com.abrah.nightmare.MaskOp.Tap(.5f, .5f, 0))).encode()
        val flow = RECIPES.first { it.id == "inpaint" }.build().graph
        val prompt = flow.nodes.first { it.type == com.abrah.nightmare.PromptNode.name }.id
        rule.setContent {
            val graph = flow.copy(nodes = flow.nodes.map { n ->
                if (n.type !in com.abrah.nightmare.INPAINT_TYPES) n else n.copy(type = anima, params = n.params + (com.abrah.nightmare.MaskNode.OPS to if (masked) tap else ""))
            })
            NightmareTheme(darkTheme = true) {
                val shown = enhancePictureFor(graph, prompt, { "img-1".takeIf { photoThere } }) { picture(0xFFB5651D.toInt()) }
                EnhanceToggle(
                    prompt = "make her Rem from Re Zero", onEnhance = { _, p, _ -> sent += p }, onWrite = { box = it },
                    family = com.abrah.nightmare.vlm.PromptEnhance.Instructions.TAGS, picture = shown,
                    onSwap = if (shown?.listsSwap == true) { _, _ -> swaps++ } else null,
                )
            }
        }
        reopen()
    }

    private fun says(line: Int?) {
        for (l in listOf(R.string.swap_needs_photo, R.string.swap_needs_mask)) rule.onAllNodesWithText(text(l)).assertCountEquals(if (l == line) 1 else 0)
    }

    /** ⭐ Abraham, 2026-12-31: "Always show it". Write asks nothing until the photo and then the mask are there, and says which one is not. */
    @Test
    @Config(qualifiers = "w360dp-h780dp-xxhdpi")
    fun theSwapIsAlwaysListedAndWriteSaysWhatIsMissing() {
        box = "untouched"
        enhanceAnimaInpaint()
        swapOnce()
        says(null)
        tap(R.string.enhance_write)
        says(R.string.swap_needs_photo)
        rule.onNodeWithText(text(R.string.swap_needs_photo)).assertIsDisplayed()
        shot("prompt-window-swap-needs-photo-360")
        tap(R.string.close)
        rule.runOnIdle { photoThere = true }
        reopen()
        swapOnce()
        says(null)
        tap(R.string.enhance_write)
        says(R.string.swap_needs_mask)
        assertEquals("nothing was asked, nothing written", Triple(0, 0, "untouched"), Triple(swaps, sent.size, box))
        tap(R.string.close)
        rule.runOnIdle { masked = true }
        reopen()
        swapOnce()
        tap(R.string.enhance_write)
        says(null)
        assertEquals(1 to 0, swaps to sent.size)
    }

    /** ⭐ Set as default it is the swap that is chosen: the same line, and no ordinary Enhance behind the person's back; Reset is the way to that. */
    @Test
    fun aSwapAsTheDefaultSaysWhatIsMissingToo() {
        PromptStore.setSwaps(app, true)
        photoThere = true
        enhanceAnimaInpaint()
        tap(R.string.enhance_write)
        says(R.string.swap_needs_mask)
        assertEquals(0 to 0, swaps to sent.size)
        tap(R.string.inspector_reset)
        says(null)
        tap(R.string.enhance_write)
        assertEquals(0 to 1, swaps to sent.size)
    }

    /** ⭐ Reset in Describe too. ⚠ What was typed over the default is a prompt of its own by then and stays. */
    @Test
    fun resetGoesBackToTheAppsOwnAndLosesNothing() {
        describe()
        rule.onNodeWithText(text(R.string.inspector_reset)).assertIsNotEnabled()
        rule.onNode(hasSetTextAction()).performTextReplacement("Only the hat.")
        rule.waitForIdle()
        shot("prompt-window-reset")
        tap(R.string.inspector_reset)
        assertNull(PromptStore.own(app, slot))
        rule.onNodeWithText(kind.builtIn).assertExists()
        others(1)
        assertEquals("Only the hat.", PromptStore.items(app, kind).single().text)
    }

    @Test
    @Config(qualifiers = "w360dp-h780dp-xxhdpi")
    fun theListWithTheSwap() { enhanceSwap(); others(0); shot("prompt-library-swap-360") }

    @Test
    @Config(qualifiers = "ru-w360dp-h780dp-xxhdpi")
    fun theListWithTheSwapInRussian() { enhanceSwap(); shot("prompt-window-360-ru"); others(0); shot("prompt-library-swap-360-ru") }

    @Test
    @Config(qualifiers = "w360dp-h780dp-xxhdpi")
    fun theSwapAsTheDefault() { PromptStore.setSwaps(app, true); enhanceSwap(); shot("prompt-window-swap-default-360") }

    /** ⚠ While a swap is written the window says only that: the answers are lists with boxes in numbers. A plain Enhance shows its words. */
    @Test
    fun aSwapsRawAnswersAreNotShown() {
        val raw = "[{\"bbox_2d\": [1, 2, 3, 4]}]"
        val live = com.abrah.nightmare.vlm.VisionDescriber.live
        rule.setContent {
            NightmareTheme(darkTheme = true) {
                EnhanceToggle(
                    prompt = "make her rem", onEnhance = { _, _, _ -> }, onWrite = {}, family = com.abrah.nightmare.vlm.PromptEnhance.Instructions.TAGS,
                    picture = EnhancePicture(PromptScene.INPAINT, "img-1", picture(0xFFB5651D.toInt()), swaps = true), onSwap = { _, _ -> },
                )
            }
        }
        // ⚠ Stands in for the engine's gate, so that Write opens the progress window.
        com.abrah.nightmare.vlm.VisionDescriber.startWriting()
        try {
            live.value = raw
            fun write(swap: Boolean) {
                rule.onNodeWithContentDescription(text(R.string.enhance_action)).performClick()
                rule.waitForIdle()
                if (swap) swapOnce()
                rule.waitForIdle()
                tap(R.string.enhance_write)
                rule.onNodeWithText(text(R.string.enhance_working)).assertExists()
            }
            write(swap = false)
            rule.onNodeWithText(raw).assertExists()
            // ⭐ The engine's own update is said in its place while it lasts.
            val coming = com.abrah.nightmare.vlm.VlmEngine.coming
            try {
                coming.value = com.abrah.nightmare.ModelInstaller.Progress("downloading", 3, 5)
                rule.waitForIdle()
                rule.onNodeWithText(text(R.string.prompt_engine_coming)).assertExists()
                rule.onNodeWithText(text(R.string.enhance_working)).assertDoesNotExist()
            } finally { coming.value = null }
            rule.waitForIdle()
            rule.onNodeWithText(text(R.string.enhance_working)).assertExists()
            tap(R.string.cancel)
            live.value = raw
            write(swap = true)
            rule.onNodeWithText(raw).assertDoesNotExist()
        } finally {
            live.value = ""
            com.abrah.nightmare.vlm.VisionDescriber.endWriting()
        }
    }

    /** The swap's window over a box with [prompt], where picking a picture gives one at once; what each swap was given. */
    private fun swapFromAPicture(prompt: String): List<String?> {
        val uri = android.net.Uri.parse("content://picked/who.png")
        org.robolectric.Shadows.shadowOf(app.contentResolver).registerInputStreamSupplier(uri) {
            java.io.ByteArrayOutputStream().also { android.graphics.Bitmap.createBitmap(64, 64, android.graphics.Bitmap.Config.ARGB_8888).compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }.toByteArray().inputStream()
        }
        val owner = object : androidx.activity.result.ActivityResultRegistryOwner {
            override val activityResultRegistry = object : androidx.activity.result.ActivityResultRegistry() {
                override fun <I, O> onLaunch(requestCode: Int, contract: androidx.activity.result.contract.ActivityResultContract<I, O>, input: I, options: androidx.core.app.ActivityOptionsCompat?) {
                    dispatchResult(requestCode, uri)
                }
            }
        }
        val seconds = ArrayList<String?>()
        rule.setContent {
            androidx.compose.runtime.CompositionLocalProvider(androidx.activity.compose.LocalActivityResultRegistryOwner provides owner) {
                NightmareTheme(darkTheme = true) {
                    EnhanceToggle(
                        prompt = prompt, onEnhance = { _, _, _ -> }, onWrite = {},
                        family = com.abrah.nightmare.vlm.PromptEnhance.Instructions.TAGS,
                        picture = EnhancePicture(PromptScene.INPAINT, "img-1", picture(0xFFB5651D.toInt()), swaps = true),
                        onSwap = { second, done -> seconds += second; done(com.abrah.nightmare.vlm.SwapPrompt.Result("1girl, solo, green hair", "", "", null, "the second picture", fromPicture = true)) },
                    )
                }
            }
        }
        rule.onNodeWithContentDescription(text(R.string.enhance_action)).performClick()
        rule.waitForIdle()
        return seconds
    }

    private fun pickSecond() {
        tap(R.string.describe_from_phone)
        for (i in 0 until 300) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            rule.waitForIdle()
            if (rule.onAllNodes(androidx.compose.ui.test.hasContentDescription(text(R.string.agent_detach))).fetchSemanticsNodes().isNotEmpty()) break
            Thread.sleep(10)
        }
    }

    /** ⭐ An empty box: nothing to rewrite, so no Write, until a second picture says who comes in. */
    @Test
    fun anEmptyBoxNeedsTheSecondPicture() {
        val seconds = swapFromAPicture("")
        val write = { rule.onNodeWithText(text(R.string.enhance_write)) }
        write().assertIsNotEnabled()
        swapOnce()
        write().assertIsNotEnabled()
        pickSecond()
        write().assertIsEnabled()
        tap(R.string.enhance_write)
        assertEquals("one swap, with the picture: $seconds", 1, seconds.filterNotNull().size)
    }

    /** ⭐ …and the way to that window stands on an empty box where a swap can be, and nowhere else. */
    @Test
    fun anEmptyBoxHasTheButtonOnlyForASwap() {
        val node = defaultWorkflow().graph.nodes.first { it.type == com.abrah.nightmare.PromptNode.name }.let { it.copy(params = it.params + ("prompt" to "")) }
        var can by androidx.compose.runtime.mutableStateOf(false)
        rule.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides picker, LocalSwapPrompt provides { _, _, _, _ -> }) {
                NightmareTheme(darkTheme = true) {
                    androidx.compose.foundation.layout.Column {
                        NodeInspectorBody(
                            nodeId = node.id, node = node, type = com.abrah.nightmare.NODE_TYPES[node.type],
                            onSetParam = { _, _, _ -> }, onDelete = {}, onReset = {}, onEnhance = { _, _, _, _, _ -> },
                            enhancePicture = EnhancePicture(PromptScene.INPAINT, "img-1", null, swaps = can),
                        )
                    }
                }
            }
        }
        rule.onNodeWithContentDescription(text(R.string.enhance_action)).assertDoesNotExist()
        rule.runOnIdle { can = true }
        rule.waitForIdle()
        rule.onNodeWithContentDescription(text(R.string.enhance_action)).assertExists()
    }

    /** ⭐ A second picture picked in the window goes with the swap, and the answer says whose look it is; no raw answer is shown on the way. */
    @Test
    fun aSecondPictureGoesWithTheSwap() {
        val seconds = swapFromAPicture("replace her with the girl in this picture")
        swapOnce()
        rule.waitForIdle()
        pickSecond()
        shot("prompt-window-swap-second")
        tap(R.string.enhance_write)
        assertEquals("one swap, with the picture: $seconds", 1, seconds.filterNotNull().size)
        rule.onNodeWithText(text(R.string.swap_look_picture)).assertExists()
        // ⚠ The look's own words stand there to be read before Use: what was left out of it is seen, too.
        rule.onNodeWithText("1girl, solo, green hair").assertIsDisplayed()
        rule.onNodeWithText(text(R.string.enhance_use)).assertExists()
        tap(R.string.cancel)
        // ⭐ The x takes it out again, as in Describe: the next swap goes without it.
        reopen()
        swapOnce()
        rule.onNodeWithContentDescription(text(R.string.agent_detach)).performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithContentDescription(text(R.string.agent_detach)).assertDoesNotExist()
        tap(R.string.enhance_write)
        assertEquals("$seconds", null to 2, seconds.last() to seconds.size)
    }

    /** ⭐ Enhance looks at the flow's picture once its switch is turned on, not before; each has a default of its own. */
    @Test
    fun enhanceSendsTheFlowsPictureOnlySwitchedOn() {
        val plain = text(R.string.describe_tags)
        val inpaint = plain + ", " + text(R.string.prompt_scene_inpaint)
        enhanceInpaint()
        rule.onNodeWithText(inpaint).assertDoesNotExist()
        rule.onNodeWithText(plain).assertExists()
        tap(R.string.enhance_write)
        assertEquals(listOf<String?>(null), sent)
        rule.onNodeWithContentDescription(text(R.string.enhance_action)).performClick()
        rule.waitForIdle()
        look()
        rule.onNodeWithText(inpaint).assertExists()
        tap(R.string.enhance_write)
        assertEquals(listOf(null, "img-1"), sent)
    }

    // ---- a photo from the phone ------------------------------------------------------------------------------------

    /** The phone's picker, answered at once with a plain blue photo. */
    private val picker = object : ActivityResultRegistryOwner {
        override val activityResultRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
                picks++
                when (contract) {
                    is ActivityResultContracts.RequestPermission -> dispatchResult(requestCode, true)
                    is ActivityResultContracts.StartActivityForResult -> dispatchResult(requestCode, ActivityResult(Activity.RESULT_OK, Intent().setData(photo)))
                    else -> dispatchResult(requestCode, photo)
                }
            }
        }
    }
    private val photo = Uri.parse("content://picked/mine.png")
    private var picks = 0

    private fun until(what: String, done: () -> Boolean) {
        for (i in 0 until 500) {
            rule.waitForIdle()
            shadowOf(Looper.getMainLooper()).idle()
            if (done()) return
            Thread.sleep(10)
        }
        throw AssertionError("never: $what")
    }

    private fun yours() = rule.onAllNodesWithText(text(R.string.describe_your_photo)).fetchSemanticsNodes().size

    private fun addPhoto() {
        tap(R.string.describe_from_phone)
        until("the photo landed") { yours() == 1 }
    }

    private fun describeWithPhoto() {
        val png = java.io.ByteArrayOutputStream().also {
            android.graphics.Bitmap.createBitmap(90, 60, android.graphics.Bitmap.Config.ARGB_8888)
                .apply { eraseColor(0xFF2255CC.toInt()) }.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        }.toByteArray()
        shadowOf(app.contentResolver).registerInputStreamSupplier(photo) { png.inputStream() }
        describe()
        addPhoto()
    }

    /** ⭐ "i cant remove photos i add for describe" (the user, 2026-12-30). The canvas's pictures are the flow's: one x, not three. */
    @Test
    fun aPhotoFromThePhoneCanBeRemoved() {
        describeWithPhoto()
        rule.onNodeWithText(text(R.string.describe_your_photo)).assertIsSelected()
        val remove = rule.onNodeWithContentDescription(text(R.string.agent_detach))
        remove.assertTouchHeightIsEqualTo(48.dp).assertTouchWidthIsEqualTo(48.dp)

        // A tap in the picture's middle selects, as on the others.
        rule.onNodeWithText("Photo").performClick()
        rule.onNodeWithText(text(R.string.describe_your_photo)).performTouchInput { click(Offset(centerX, width / 2f)) }
        rule.waitForIdle()
        assertEquals(1, yours())
        rule.onNodeWithText(text(R.string.describe_your_photo)).assertIsSelected()

        // The selected one hands over to the tile before it.
        remove.performClick()
        rule.waitForIdle()
        assertEquals(0, yours())
        rule.onNodeWithContentDescription(text(R.string.agent_detach)).assertDoesNotExist()
        rule.onNodeWithText("Result").assertIsSelected()
        rule.onNodeWithText(text(R.string.describe_go)).assertIsEnabled()

        // Another chosen: it stays chosen, and the photo can be added again.
        addPhoto()
        rule.onNodeWithText("Photo").performClick()
        rule.onNodeWithContentDescription(text(R.string.agent_detach)).performClick()
        rule.waitForIdle()
        assertEquals(0, yours())
        rule.onNodeWithText("Photo").assertIsSelected()
    }

    /** ⚠ The page stays when another flow opens on it, and starter flows share their node ids: the old flow's picture is not picked there. */
    @Test
    fun aPickedPictureStaysWithItsFlowAndItsBox() {
        val png = java.io.ByteArrayOutputStream().also {
            android.graphics.Bitmap.createBitmap(90, 60, android.graphics.Bitmap.Config.ARGB_8888).compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        }.toByteArray()
        shadowOf(app.contentResolver).registerInputStreamSupplier(photo) { png.inputStream() }
        var node by mutableStateOf("p1")
        val swapped = ArrayList<String?>()
        rule.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides picker) { NightmareTheme(darkTheme = true) {
                PerPromptBox(node, "prompt") {
                    EnhanceToggle(
                        prompt = "make her Rem", onEnhance = { _, _, _ -> }, onWrite = {},
                        family = com.abrah.nightmare.vlm.PromptEnhance.Instructions.TAGS,
                        picture = EnhancePicture(PromptScene.INPAINT, "img-1", picture(0xFFB5651D.toInt()), swaps = true),
                        onSwap = { second, done -> swapped += second; done(null) },
                    )
                }
            } }
        }
        fun open() { rule.onNodeWithContentDescription(text(R.string.enhance_action)).performClick(); rule.waitForIdle(); swapOnce() }
        fun held() = rule.onAllNodes(androidx.compose.ui.test.hasContentDescription(text(R.string.agent_detach))).fetchSemanticsNodes().size
        fun pick() { open(); tap(R.string.describe_from_phone); until("the picture landed") { held() == 1 } }
        pick()
        rule.runOnIdle { node = "p2" }
        open()
        assertEquals("another box", 0, held())
        tap(R.string.describe_from_phone); until("the picture landed") { held() == 1 }
        rule.runOnIdle { PromptFlow.opened++ }
        open()
        assertEquals("another flow with the same ids", 0, held())
        tap(R.string.enhance_write)
        assertEquals(listOf<String?>(null), swapped)
    }

    /** ⚠ The x stands out of its picture, above the row of pictures: its top is not cut off. */
    @Test
    fun theXKeepsItsTopEdge() {
        describeWithPhoto()
        rule.onNodeWithContentDescription(text(R.string.agent_detach)).performTouchInput { click(Offset(centerX, 2f)) }
        rule.waitForIdle()
        assertEquals(0, yours())
    }

    /** ⚠ …and over the first 4dp of the + tile, which keeps its edge. ⚠ A test of its own: the photo it picks lands later, after an x. */
    @Test
    fun thePlusTileKeepsItsEdge() {
        describeWithPhoto()
        val before = picks
        rule.onNodeWithText(text(R.string.describe_from_phone)).performTouchInput { click(Offset(1f, width / 4f)) }
        rule.waitForIdle()
        assertTrue(picks > before)
    }

    @Test
    fun aPhotoFromThePhoneIsDrawn() {
        describeWithPhoto()
        // ⚠ Its small copy is read on another thread.
        until("the photo is drawn") {
            val b = rule.onNodeWithText(text(R.string.describe_your_photo)).captureToImage().asAndroidBitmap()
            b.getPixel(b.width / 2, b.width / 2) == 0xFF2255CC.toInt()
        }
        shot("prompt-window-describe-photo")
    }

    // ---- how they look ---------------------------------------------------------------------------------------------

    private fun shot(name: String) = captureScreenRoboImage(goldenPath(this, name))

    @Test
    fun describeIsDrawn() {
        describe()
        rule.onNodeWithText(text(R.string.describe_go)).assertIsDisplayed()
        shot("prompt-window-describe")
    }

    /** ⚠ The longest text: the buttons stay in sight, the rest scrolls. */
    @Test
    fun theButtonsStayInSight() {
        describe(mode = DescribeMode.VLM_LAYOUT)
        rule.onNodeWithText(text(R.string.describe_go)).assertIsDisplayed()
        rule.onNodeWithText(text(R.string.close)).assertIsDisplayed()
        rule.onNode(hasSetTextAction()).performScrollTo()
        rule.onNodeWithText(text(R.string.describe_go)).assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w780dp-h360dp-land-xxhdpi")
    fun describeSidewaysIsDrawn() {
        describe()
        rule.onNodeWithText(text(R.string.describe_go)).assertIsDisplayed()
        shot("prompt-window-sideways")
    }

    @Test
    fun theListIsDrawn() {
        PromptStore.save(app, slot, null, "Clothes only", "List only what the person wears, from top to bottom, with colours.", default = false)
        PromptStore.save(app, slot, null, "Light and place", "List only the place, the light and the colours.", default = false)
        describe()
        others(2)
        shot("prompt-window-list")
    }

    @Test
    fun theEditorIsDrawn() {
        PromptStore.save(app, slot, null, "Clothes only", "List only what the person wears, from top to bottom, with colours.", default = false)
        describe()
        others(1)
        rule.onNodeWithContentDescription(text(R.string.prompts_edit_named, "Clothes only")).performClick()
        rule.waitForIdle()
        shot("prompt-window-edit")
    }

    @Test
    fun theAnswerIsDrawn() {
        describe("masterpiece", answer = "1girl, solo, blonde hair, long hair, blue eyes, white shirt, denim jacket, leaning against wall, arms crossed")
        tap(R.string.describe_go)
        shot("prompt-window-answer")
    }

    @Test
    fun enhanceWithAPictureIsDrawn() {
        enhanceInpaint()
        look()
        shot("prompt-window-enhance-picture")
    }
}
