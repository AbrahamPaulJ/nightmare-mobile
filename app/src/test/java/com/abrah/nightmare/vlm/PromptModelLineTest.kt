package com.abrah.nightmare.vlm

import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.assertTextContains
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
 * ⭐ TG-009 (the owner, 2026-12-24): the Enhance window names the model that writes the answer, and while an image
 * model's encoder stands in, the shipped model's download is one tap away.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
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
                    onEnhance = { _, _, _ -> },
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

    private enum class Here { NOTHING, FILES, FILES_AND_ENGINE_4 }

    /** Smart describe's and the Chat's own files as their downloads leave them, and engine 4 as an update of the app finds it. */
    private fun put(here: Here) {
        clean()
        VisionDescriber.devicesOverride = VisionDescriber.TWO_SESSIONS
        if (here != Here.NOTHING) files(here)
        // ⚠ What another test's phone had is still remembered.
        for (m in listOf(VisionDescriber, PhoneChat, VlmEngineModel)) m.refresh(app)
    }

    private fun files(here: Here) {
        for ((path, size) in VisionDescriber.FILES.files) sparseFile(VisionDescriber.FILES.file(app, path), size)
        PhoneChat.source(app).let { sparseFile(it.model, it.modelBytes) }
        File(PhoneChat.source(app).model.parentFile, ".sha256-ok").writeText(PhoneChat.SHA256)
        if (here == Here.FILES) return
        val (url, sizes) = VlmEngine.PACK.before!!
        for ((name, bytes) in sizes) sparseFile(File(VlmEngine.dir(app).apply { mkdirs() }, name), bytes)
        File(VlmEngine.dir(app), ".vlm-engine").writeText(url)
    }

    /**
     * ⭐⭐ The model on the phone and no engine: Enhance, Describe, the link and the Chat say that the engine alone is missing. They said
     * "needs a model", and it read as if the model were deleted (Abraham, 1.6.501). With engine 4 nothing is asked, with nothing here the model.
     */
    @Test
    fun aMissingEngineIsNotCalledAMissingModel() {
        val vm = com.abrah.nightmare.HarnessViewModel(app)
        rule.setContent { NightmareTheme(darkTheme = true) { vm.missingModel?.let { com.abrah.nightmare.MissingModelDialog(it, vm) } } }
        val size = com.abrah.nightmare.ui.addonSize(VlmEngine.BYTES)
        val chat = com.abrah.nightmare.agent.SetupInput(com.abrah.nightmare.agent.Provider.PHONE, "", PhoneChat.label, null, "", null)
        class Place(val name: String, val model: com.abrah.nightmare.DescribeModel, val title: Int, val runs: String, val engineTitle: Int, val ask: () -> Unit)
        val vl = PromptSources.Kind.SHIPPED.label
        val places = listOf(
            Place("Enhance", VisionDescriber, R.string.enhance_needs_title, vl, R.string.prompt_engine_label) { vm.enhancePrompt("none", "prompt", 1) {} },
            Place("Describe", VisionDescriber, R.string.describe_needs_title, vl, R.string.prompt_engine_label) { vm.describePicture("none", com.abrah.nightmare.DescribeMode.VLM_PROSE) {} },
            Place("the link", VisionDescriber, R.string.enhance_needs_title, vl, R.string.prompt_engine_label) { vm.offerPromptModel(forEnhance = true) },
            Place("the Chat", PhoneChat, R.string.chat_needs_title, PhoneChat.label, R.string.chat_engine_title) { vm.saveChatSetup(chat) },
        )
        for (p in places) {
            fun ask(here: Here) { rule.runOnIdle { put(here); vm.missingModel = null; p.ask() }; rule.waitForIdle() }
            fun asked() = (vm.missingModel as? com.abrah.nightmare.HarnessViewModel.MissingModel.Describe)?.model
            ask(Here.NOTHING)
            assertEquals("${p.name}, nothing here", p.model, asked())
            rule.onNodeWithText(app.getString(p.title)).assertExists()
            ask(Here.FILES)
            assertEquals("${p.name}, no engine", VlmEngineModel, asked())
            rule.onNodeWithText(app.getString(p.engineTitle)).assertExists()
            rule.onNodeWithText(app.getString(R.string.chat_engine_body, p.runs, size)).assertExists()
            rule.onNodeWithText(app.getString(p.title)).assertDoesNotExist()
            if (p.name == "Enhance") com.github.takahirom.roborazzi.captureScreenRoboImage(com.abrah.nightmare.goldenPath(this, "enhance-needs-its-engine"))
            // ⚠ Enhance and Describe would go on to the model itself here: what they look at first.
            rule.runOnIdle { put(Here.FILES_AND_ENGINE_4); vm.missingModel = null }
            assertEquals("${p.name}, engine 4", true, if (p.model == PhoneChat) PhoneChat.isInstalled(app) else VisionDescriber.canEnhance(app) && VisionDescriber.canDescribe(app))
            if (p.name == "the link" || p.model == PhoneChat) {
                rule.runOnIdle { p.ask() }
                assertNull("${p.name}, engine 4", vm.missingModel)
            }
        }
        rule.runOnIdle { vm.missingModel = null }
        app.getSharedPreferences("nightmare_agent", 0).edit().clear().commit()
    }

    /** ⭐ …and the local API's answer to a picture it cannot describe. */
    @Test
    fun theApiSaysWhichOfTheTwoIsMissing() {
        fun said(here: Here): String? { put(here); return com.abrah.nightmare.api.AppVision(app).missing() }
        val get = "Download it in the app first (Models, Tools)"
        assertEquals("${VisionDescriber.label} is not installed. $get", said(Here.NOTHING))
        assertEquals("${PromptSources.Kind.SHIPPED.label} is here. Only the engine that runs it is missing. $get", said(Here.FILES))
        assertNull(said(Here.FILES_AND_ENGINE_4))
    }

    /** ⭐ …and so do the two cards on the Models tab, whose Repair fetches the engine and none of the model's gigabytes again. */
    @Test
    fun theCardsRepairIsTheEngineAlone() {
        val vm = com.abrah.nightmare.HarnessViewModel(app)
        for (m in listOf(VisionDescriber, PhoneChat)) {
            fun row(here: Here) = run { put(here); vm.describeRow(app, m) }
            row(Here.NOTHING).let { assertEquals("${m.id}, nothing", listOf(false, false, m.bytes), listOf(it.installed, it.partial, it.shownBytes)) }
            row(Here.FILES).let { assertEquals("${m.id}, no engine", listOf(false, true, VlmEngine.BYTES), listOf(it.installed, it.partial, it.shownBytes)) }
            row(Here.FILES_AND_ENGINE_4).let { assertEquals("${m.id}, engine 4", listOf(true, false), listOf(it.installed, it.partial)) }
        }
        put(Here.FILES)
        val was = VisionDescriber.FILES.files.map { (p, _) -> VisionDescriber.FILES.file(app, p).lastModified() }
        VisionDescriber.FILES.install(app, "x", { error("fetched again: $it") }, { true })
        assertEquals(was, VisionDescriber.FILES.files.map { (p, _) -> VisionDescriber.FILES.file(app, p).lastModified() })
    }

    /** ⭐ An image model's encoder picked, Smart describe's files here, no engine: the window's link names the engine, not a download of the model. */
    @Test
    fun theLinkNamesTheEngineWhenTheFilesAreHere() {
        val engine = app.getString(R.string.prompt_model_download, app.getString(R.string.prompt_engine_label))
        val model = app.getString(R.string.prompt_model_download, app.getString(R.string.describe_vlm_label))
        put(Here.FILES)
        val nine = ModelCatalog.listers(PromptSources.QWEN35_9B).first { !it.isCustom }
        sparseFile(File(root(), nine.id + "/llm.gguf"), PromptSources.QWEN35_9B.bytes)
        sparkle(mutableListOf())
        open()
        rule.onNodeWithText(engine).assertExists()
        rule.onNodeWithText(model).assertDoesNotExist()
    }

    private fun engine() {
        val engine = VlmEngine.dir(app).apply { mkdirs() }
        for ((name, bytes) in VlmEngine.FILES) sparseFile(File(engine, name), bytes)
        File(engine, ".vlm-engine").writeText(VlmEngine.URL)
    }

    private fun sparkle(writes: MutableList<Int>) = rule.setContent {
        NightmareTheme(darkTheme = true) {
            EnhanceToggle(
                prompt = "a cat", onEnhance = { seed, _, _ -> writes += seed }, onWrite = {}, onGetPromptModel = {},
                family = PromptEnhance.Instructions.MOSS,
            )
        }
    }

    private fun open() {
        rule.onNodeWithContentDescription(app.getString(R.string.enhance_action)).performClick()
        rule.waitForIdle()
    }

    /** ⭐ The user, 2026-12-29: a tap opens the window and writes nothing; what is typed over the app's own is a prompt of one's own. */
    @Test
    fun aTapOpensTheWindowAndKeepsWhatIsTyped() {
        sparseFile(File(root(), "krea2_turbo/llm.gguf"), PromptSources.VL4B.bytes)
        engine()
        val writes = mutableListOf<Int>()
        sparkle(writes)
        open()
        assertEquals("the tap writes nothing", 0, writes.size)
        val field = rule.onNode(hasSetTextAction())
        field.assertTextContains(PromptEnhance.builtIn(PromptEnhance.Instructions.MOSS))
        rule.onNodeWithText(app.getString(R.string.prompts_moss)).assertExists()
        // One model on the phone: named, no choice.
        rule.onNodeWithText(app.getString(R.string.enhance_model)).assertDoesNotExist()

        field.performTextReplacement("Write a haiku.")
        rule.waitForIdle()
        assertEquals("Write a haiku.", PromptStore.own(app, PromptSlot(PromptKind.ENHANCE_MOSS)))
        assertNull("one list per way of writing", PromptStore.own(app, PromptSlot(PromptKind.ENHANCE_PROSE)))
        rule.onNodeWithText(app.getString(R.string.prompts_mine)).assertExists()

        rule.onNodeWithText(app.getString(R.string.enhance_write)).performClick()
        rule.waitForIdle()
        assertEquals("Write writes", 1, writes.size)
        rule.onNode(hasSetTextAction()).assertDoesNotExist()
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
        open()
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
        open()
        assertNull(VisionDescriber.source(app, picture = false))
        com.github.takahirom.roborazzi.captureScreenRoboImage(com.abrah.nightmare.goldenPath(this, "enhance-window-one-session"))
        rule.onNodeWithText(use).performClick()
        rule.waitForIdle()
        rule.onNodeWithText(use).assertDoesNotExist()
        assertEquals(PromptSources.Kind.QWEN3_8B, VisionDescriber.source(app, picture = false)?.kind)
        val from = ModelCatalog.byId("flux2_klein_9b")!!.label
        rule.onNodeWithText(app.getString(R.string.prompt_model_from, PromptSources.Kind.QWEN3_8B.label, from)).assertExists()
    }

    /** ⭐ The popup with that offer: three buttons, stacked, none cut. */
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
            NightmareTheme(darkTheme = true) { EnhanceToggle(prompt = "a cat", onEnhance = { _, _, done -> answer = done }, onWrite = {}) }
        }
        open()
        rule.onNodeWithText(app.getString(R.string.enhance_write)).performClick()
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

    /** The window, a prompt of one's own and a choice of models. */
    @Test
    fun theWindowIsDrawn() {
        VisionDescriber.devicesOverride = VisionDescriber.TWO_SESSIONS
        sparseFile(File(root(), "krea2_turbo/llm.gguf"), PromptSources.VL4B.bytes)
        val nine = ModelCatalog.listers(PromptSources.QWEN35_9B).first { !it.isCustom }
        sparseFile(File(root(), nine.id + "/llm.gguf"), PromptSources.QWEN35_9B.bytes)
        engine()
        PromptStore.save(app, PromptSlot(PromptKind.ENHANCE_MOSS), null, "At night", "Rewrite the idea for MOSS-Image. Always at night.", default = true)
        sparkle(mutableListOf())
        open()
        com.github.takahirom.roborazzi.captureScreenRoboImage(com.abrah.nightmare.goldenPath(this, "enhance-window"))
    }
}
