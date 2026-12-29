package com.abrah.nightmare.canvas

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.*
import com.abrah.nightmare.ui.NightmareTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** ⭐ The hint where he holds: the output's row, the top bar, the mask window and the prompt box, on a narrow phone. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w320dp-h640dp-xxhdpi")
class IconHintShotsTest {
    @get:Rule(order = FastIdle.OUTER)
    val fastIdle = FastIdle()

    @get:Rule
    val rule = createComposeRule()

    private val ctx get() = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val picture = Bitmap.createBitmap(192, 192, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF7A5C48.toInt()) }.asImageBitmap()

    private fun show(body: @Composable () -> Unit) {
        rule.setContent { NightmareTheme(darkTheme = true) { Surface(Modifier.fillMaxSize()) { body() } } }
        rule.waitForIdle()
    }

    @OptIn(com.github.takahirom.roborazzi.ExperimentalRoborazziApi::class)
    private fun hold(what: Int, shot: String, scroll: Boolean = false) {
        // ⭐ The finger stays down: the picture is what he sees while he holds.
        val icon = rule.onAllNodes(hasContentDescription(ctx.getString(what))).onFirst()
        if (scroll) icon.performScrollTo()
        icon.performTouchInput { down(center) }
        rule.mainClock.advanceTimeBy(700)
        rule.waitForIdle()
        val said = ctx.getString(what).replaceFirstChar { it.uppercase() }
        rule.onNode(hasText(said)).assertExists()
        com.github.takahirom.roborazzi.captureScreenRoboImage(goldenPath(this, shot))
    }

    @Test
    fun theOutputsRow() {
        show {
            NodeInspectorBody(
                nodeId = "out", node = Node("out", MediaOutputNode.name), type = NODE_TYPES[MediaOutputNode.name],
                onSetParam = { _, _, _ -> }, onDelete = {}, nodeActions = false, preview = picture,
                onSaveImage = {}, onStarImage = {}, onKeepImage = {}, onClearOutput = {}, onUpscale = {}, seed = "1521459070",
            )
        }
        hold(R.string.picture_cd_save_picture, "hint-output")
    }

    @Test
    fun theTopBar() {
        show {
            CanvasScreen(
                state = CanvasState(textToVideoWorkflow()).withView(null), types = NODE_TYPES, status = emptyMap(),
                busy = false, image = null, onGesture = {}, onRun = {}, onBack = {}, backendUp = true, flowName = "Text to video",
            )
        }
        // ⚠ Not Save: at 320dp it leaves the row ([topRowFit]).
        hold(R.string.nav_results, "hint-top-bar")
    }

    @Test
    fun theMaskWindow() {
        show {
            NodeInspectorBody(
                nodeId = "inpaint",
                node = Node(
                    "inpaint", "sd15.inpaint",
                    params = mapOf("width" to "512", "height" to "512", "model" to "absolutereality"),
                    inputs = sources("image" to "photo"),
                ),
                type = NODE_TYPES["sd15.inpaint"], onSetParam = { _, _, _ -> }, onDelete = {}, onReset = {},
                cropSource = stripeSource(300, 220), maskSource = stripeSource(300, 220), inlinePopupTab = 1,
            )
        }
        hold(R.string.cd_mask_picture, "hint-mask", scroll = true)
    }

    /** ⚠ The toolbar alone: a focused text field's own caret window cannot be taken down under Robolectric. */
    @Test
    fun thePromptBox() {
        show {
            Box(contentAlignment = androidx.compose.ui.Alignment.Center) { PromptToolbar(true, true, {}, {}, {}, {}, {}, {}) }
        }
        hold(R.string.tag_heavier, "hint-prompt")
    }
}
