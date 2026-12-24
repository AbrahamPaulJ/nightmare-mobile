package com.abrah.nightmare.vlm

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
@Config(sdk = [34], qualifiers = "w320dp-h640dp-xxhdpi")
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
    }

    @Test
    fun theEnhanceDialogNamesTheEncoderAndOffersTheShippedModel() {
        sparseFile(File(root(), "krea2_turbo/llm.gguf"), PromptSources.VL4B.bytes)
        val engine = VlmEngine.dir(app).apply { mkdirs() }
        for ((name, bytes) in VlmEngine.FILES) sparseFile(File(engine, name), bytes)
        File(engine, ".vlm-engine").writeText(VlmEngine.URL)

        var offered = 0
        rule.setContent {
            NightmareTheme(darkTheme = true) {
                EnhanceToggle(
                    prompt = "a cat",
                    onEnhance = { _, done -> done("A cat asleep on a red sofa, soft window light.") },
                    onWrite = {},
                    onGetPromptModel = { offered++ },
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
        // ⭐ The dialog steps aside, so the popup is not opened under it.
        rule.onNodeWithText(link).assertDoesNotExist()
    }
}
