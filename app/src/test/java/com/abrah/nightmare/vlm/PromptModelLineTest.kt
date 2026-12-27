package com.abrah.nightmare.vlm

import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.FastIdle
import com.abrah.nightmare.ModelCatalog
import com.abrah.nightmare.R
import com.abrah.nightmare.canvas.EnhanceToggle
import com.abrah.nightmare.sparseFile
import com.abrah.nightmare.ui.NightmareTheme
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * ⭐ TG-009 (the owner, 2026-12-24): the Enhance dialog names the model that writes the answer, and while an image
 * model's encoder stands in, the shipped model's download is one tap away.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w320dp-h640dp-xxhdpi")
class PromptModelLineTest {
    @get:Rule(order = FastIdle.OUTER)
    val fastIdle = FastIdle()

    @get:Rule
    val rule = createComposeRule()

    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private fun root() = ModelCatalog.root(app)

    @Before
    @After
    fun clean() {
        root().deleteRecursively()
        VlmEngine.dir(app).deleteRecursively()
        VisionDescriber.sourcePin = null
        VisionDescriber.devicesOverride = null
        VisionDescriber.forgetDevices(app)
        app.getSharedPreferences("vlm", 0).edit().clear().commit()
    }

    @Test
    fun theEnhanceDialogNamesTheEncoderAndOffersTheShippedModel() {
        sparseFile(File(root(), "krea2_turbo/llm.gguf"), PromptSources.VL4B.bytes)
        val engine = VlmEngine.dir(app).apply { mkdirs() }
        for ((name, bytes) in VlmEngine.FILES) sparseFile(File(engine, name), bytes)
        File(engine, ".vlm-engine").writeText(VlmEngine.URL)

        var offered = 0
        var forEnhance = false
        rule.setContent {
            NightmareTheme(darkTheme = true) {
                EnhanceToggle(
                    prompt = "a cat",
                    onEnhance = { _, done -> done("A cat asleep on a red sofa, soft window light.") },
                    onWrite = {},
                    onGetPromptModel = { offered++; forEnhance = it },
                )
            }
        }
        rule.onNodeWithContentDescription(app.getString(R.string.enhance_action)).performClick()
        rule.waitForIdle()

        val from = ModelCatalog.byId("krea2_turbo")!!.label
        rule.onNodeWithText(app.getString(R.string.prompt_model_from, PromptSources.Kind.VL4B.label, from)).assertExists()
        val link = app.getString(R.string.prompt_model_download, app.getString(R.string.describe_vlm_label))
        rule.onNodeWithText(link).performClick()
        rule.waitForIdle()
        assertEquals("the shipped model's download popup is asked for", 1, offered)
        assertEquals("in Enhance's words", true, forEnhance)
        // ⭐ The dialog steps aside, so the popup is not opened under it.
        rule.onNodeWithText(link).assertDoesNotExist()
    }

    /** ⭐ The popup says what was tapped: Enhance runs on Describe's model, and it said "Describing needs a model" for both. */
    @Test
    fun thePopupSaysEnhanceWhenEnhanceAsked() {
        val vm = com.abrah.nightmare.HarnessViewModel(app)
        rule.setContent { NightmareTheme(darkTheme = true) { vm.missingModel?.let { com.abrah.nightmare.MissingModelDialog(it, vm) } } }
        val enhance = app.getString(R.string.enhance_needs_title)
        val describe = app.getString(R.string.describe_needs_title)
        fun says(yes: String, no: String) {
            rule.waitForIdle()
            rule.onNodeWithText(yes).assertExists()
            rule.onNodeWithText(no).assertDoesNotExist()
        }
        rule.runOnIdle { vm.enhancePrompt("none", "prompt", 1) {} }
        says(enhance, describe)
        rule.runOnIdle { vm.describePicture("none", com.abrah.nightmare.DescribeMode.VLM_PROSE) {} }
        says(describe, enhance)
        rule.runOnIdle { vm.offerPromptModel(forEnhance = true) }
        says(enhance, describe)
        rule.runOnIdle { vm.offerPromptModel(forEnhance = false) }
        says(describe, enhance)
    }

    private fun engine() {
        val engine = VlmEngine.dir(app).apply { mkdirs() }
        for ((name, bytes) in VlmEngine.FILES) sparseFile(File(engine, name), bytes)
        File(engine, ".vlm-engine").writeText(VlmEngine.URL)
    }

    private fun sparkle(writes: MutableList<Int>) = rule.setContent {
        NightmareTheme(darkTheme = true) {
            EnhanceToggle(
                prompt = "a cat", onEnhance = { seed, _ -> writes += seed }, onWrite = {}, onGetPromptModel = {},
                family = PromptEnhance.Instructions.MOSS,
            )
        }
    }

    private fun hold() {
        rule.onNodeWithContentDescription(app.getString(R.string.enhance_action)).performTouchInput { longClick() }
        rule.waitForIdle()
    }

    /** ⭐ The user, 2026-12-27: a hold opens the window and writes nothing; what is typed there is kept, and Reset takes it back. */
    @Test
    fun aHoldOpensTheInstructionsAndKeepsWhatIsTyped() {
        sparseFile(File(root(), "krea2_turbo/llm.gguf"), PromptSources.VL4B.bytes)
        engine()
        val writes = mutableListOf<Int>()
        sparkle(writes)
        hold()
        assertEquals("a hold writes nothing", 0, writes.size)
        rule.onNodeWithText(app.getString(R.string.enhance_rules_moss)).assertExists()
        rule.onNodeWithText(app.getString(R.string.enhance_default)).assertDoesNotExist()
        // One model on the phone: named, no choice.
        rule.onNodeWithText(app.getString(R.string.enhance_model)).assertDoesNotExist()

        val field = rule.onNode(hasSetTextAction())
        field.performTextReplacement("Write a haiku.")
        rule.waitForIdle()
        assertEquals("Write a haiku.", EnhanceSettings.own(app, PromptEnhance.Instructions.MOSS))
        assertNull("one text per family", EnhanceSettings.own(app, PromptEnhance.Instructions.PROSE))
        rule.onNodeWithText(app.getString(R.string.enhance_default)).performScrollTo().performClick()
        rule.waitForIdle()
        assertNull(EnhanceSettings.own(app, PromptEnhance.Instructions.MOSS))

        rule.onNodeWithText(app.getString(R.string.enhance_write)).performClick()
        rule.waitForIdle()
        assertEquals("Write writes", 1, writes.size)
        rule.onNodeWithText(app.getString(R.string.enhance_rules_moss)).assertDoesNotExist()
    }

    /** ⭐ More than one prompt model: a choice, remembered, and what a plain tap runs on. */
    @Test
    fun theWindowPicksTheModel() {
        VisionDescriber.devicesOverride = VisionDescriber.TWO_SESSIONS
        sparseFile(File(root(), "krea2_turbo/llm.gguf"), PromptSources.VL4B.bytes)
        val nine = ModelCatalog.listers(PromptSources.QWEN35_9B).first { !it.isCustom }
        sparseFile(File(root(), nine.id + "/llm.gguf"), PromptSources.QWEN35_9B.bytes)
        engine()
        sparkle(mutableListOf())
        assertEquals(PromptSources.Kind.VL4B, VisionDescriber.source(app, picture = false)?.kind)
        hold()
        val first = app.getString(R.string.prompt_model_option, PromptSources.Kind.VL4B.label, ModelCatalog.byId("krea2_turbo")!!.label)
        rule.onNodeWithText(first).performClick()
        rule.waitForIdle()
        rule.onNodeWithText(app.getString(R.string.prompt_model_option, PromptSources.Kind.QWEN35_9B.label, nine.label)).performClick()
        rule.waitForIdle()
        assertEquals(PromptSources.Kind.QWEN35_9B, VisionDescriber.source(app, picture = false)?.kind)
        assertEquals("Describe keeps the order", null, VisionDescriber.source(app, picture = true))
    }

    private fun klein9b(): String {
        VisionDescriber.devicesOverride = "HTP0"
        sparseFile(File(root(), "flux2_klein_9b/llm.gguf"), PromptSources.QWEN3_8B.bytes)
        engine()
        return app.getString(R.string.prompt_model_option, PromptSources.Kind.QWEN3_8B.label, ModelCatalog.byId("flux2_klein_9b")!!.label)
    }

    /** ⭐ One NPU session: the window offers the big encoder and says nothing is in use until it is picked. */
    @Test
    fun onOneSessionTheWindowOffersTheBigEncoder() {
        val use = app.getString(R.string.prompt_model_use, klein9b())
        sparkle(mutableListOf())
        hold()
        assertNull(VisionDescriber.source(app, picture = false))
        com.github.takahirom.roborazzi.captureScreenRoboImage(com.abrah.nightmare.goldenPath(this, "enhance-window-one-session"))
        rule.onNodeWithText(use).performClick()
        rule.waitForIdle()
        rule.onNodeWithText(use).assertDoesNotExist()
        assertEquals(PromptSources.Kind.QWEN3_8B, VisionDescriber.source(app, picture = false)?.kind)
        val from = ModelCatalog.byId("flux2_klein_9b")!!.label
        rule.onNodeWithText(app.getString(R.string.prompt_model_from, PromptSources.Kind.QWEN3_8B.label, from)).assertExists()
    }

    /** ⭐ The popup with that offer: three buttons, stacked, none cut at 320 dp. */
    @Test
    fun thePopupOffersTheBigEncoder() {
        val use = app.getString(R.string.prompt_model_use, klein9b())
        val vm = com.abrah.nightmare.HarnessViewModel(app)
        vm.enhancePrompt("none", "prompt", 1) {}
        rule.setContent { NightmareTheme(darkTheme = true) { vm.missingModel?.let { com.abrah.nightmare.MissingModelDialog(it, vm) } } }
        rule.waitForIdle()
        rule.onNodeWithText(use).assertExists()
        com.github.takahirom.roborazzi.captureScreenRoboImage(com.abrah.nightmare.goldenPath(this, "enhance-popup-one-session"))
        rule.runOnIdle { vm.promptModelFailed(PromptSources.Kind.QWEN3_8B) {} }
        rule.waitForIdle()
        rule.onNodeWithText(app.getString(R.string.prompt_model_did_not_load, "Qwen3 8B")).assertExists()
        rule.onNodeWithText(app.getString(R.string.download)).assertExists()
    }

    /** ⭐ What the popup set going shows its progress: the dialog had stepped aside for it, and a big model takes a while. */
    @Test
    fun theDialogComesBackWhileThePickedModelWrites() {
        klein9b()
        var answer: ((String?) -> Unit)? = null
        rule.setContent {
            NightmareTheme(darkTheme = true) { EnhanceToggle(prompt = "a cat", onEnhance = { _, done -> answer = done }, onWrite = {}) }
        }
        rule.onNodeWithContentDescription(app.getString(R.string.enhance_action)).performClick()
        rule.waitForIdle()
        val working = app.getString(R.string.enhance_working)
        rule.onNodeWithText(working).assertDoesNotExist()
        try {
            rule.runOnIdle { VisionDescriber.rewriting.value = true }
            rule.waitForIdle()
            rule.onNodeWithText(working).assertExists()
            rule.runOnIdle { VisionDescriber.rewriting.value = false; answer!!("A cat asleep.") }
            rule.waitForIdle()
            rule.onNodeWithText("A cat asleep.").assertExists()
        } finally {
            VisionDescriber.rewriting.value = false
        }
    }

    /** ⭐ A screen reader has no hold: the window is a named action on the button. */
    @Test
    fun theHoldIsANamedAction() {
        sparkle(mutableListOf())
        val node = rule.onNodeWithContentDescription(app.getString(R.string.enhance_action)).fetchSemanticsNode()
        val action = node.config[androidx.compose.ui.semantics.SemanticsActions.OnLongClick]
        assertEquals(app.getString(R.string.enhance_window), action.label)
        rule.runOnIdle { action.action!!.invoke() }
        rule.waitForIdle()
        rule.onNodeWithText(app.getString(R.string.enhance_rules_moss)).assertExists()
    }

    /** The window at 320 dp, changed instructions and a choice of models. */
    @Test
    fun theWindowIsDrawn() {
        VisionDescriber.devicesOverride = VisionDescriber.TWO_SESSIONS
        sparseFile(File(root(), "krea2_turbo/llm.gguf"), PromptSources.VL4B.bytes)
        val nine = ModelCatalog.listers(PromptSources.QWEN35_9B).first { !it.isCustom }
        sparseFile(File(root(), nine.id + "/llm.gguf"), PromptSources.QWEN35_9B.bytes)
        engine()
        EnhanceSettings.setOwn(app, PromptEnhance.Instructions.MOSS, PromptEnhance.builtIn(PromptEnhance.Instructions.MOSS) + "\nAlways at night.")
        sparkle(mutableListOf())
        hold()
        com.github.takahirom.roborazzi.captureScreenRoboImage(com.abrah.nightmare.goldenPath(this, "enhance-window"))
    }
}
