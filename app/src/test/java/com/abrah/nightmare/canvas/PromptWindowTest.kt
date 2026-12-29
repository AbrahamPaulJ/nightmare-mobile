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
