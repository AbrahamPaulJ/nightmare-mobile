package com.abrah.nightmare.canvas

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import com.abrah.nightmare.FastIdle
import com.abrah.nightmare.MainView
import com.abrah.nightmare.NODE_TYPES
import com.abrah.nightmare.R
import com.abrah.nightmare.goldenPath
import com.abrah.nightmare.ui.NightmareTheme
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** ⭐ The Advanced view as it opens with the larger text, and the panel that changes it ([TextSizeMode]). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w384dp-h832dp-xhdpi")
class TextSizeModeTest {
    @get:Rule(order = FastIdle.OUTER)
    val fastIdle = FastIdle()

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    @After fun asEverybodyStarts() { CanvasText.size = CanvasTextSize.NORMAL }

    private var state by mutableStateOf(CanvasState(defaultWorkflow()))
    private var open by mutableStateOf(false)

    private fun show(workflow: Workflow) {
        state = CanvasState(workflow).withView(null)
        rule.setContent {
            NightmareTheme(darkTheme = true) {
                CanvasScreen(
                    state = state, types = NODE_TYPES, status = emptyMap(), busy = false, image = null, onGesture = { state = it }, onEdit = { e -> state = e(state) },
                    onRun = {}, onBack = {}, mainView = MainView.GRAPH, modelLabel = "AbsoluteReality",
                    onTextSize = { CanvasText.size = it }, textSizeOpen = open, onZoomDone = { open = false },
                )
            }
        }
        rule.waitForIdle()
    }

    private fun openPanel() { rule.runOnIdle { open = true }; rule.waitForIdle() }
    private fun text(id: Int) = rule.activity.getString(id)
    private fun shoot(name: String) = rule.onRoot().captureRoboImage(goldenPath(this, name))

    @Test fun textToImage() { show(defaultWorkflow()); shoot("advanced-text-txt2img") }

    @Test fun inpaint() { show(inpaintWorkflow()); shoot("advanced-text-inpaint") }

    @Test fun thePanel() { show(defaultWorkflow()); openPanel(); shoot("text-size-mode") }

    /** ⭐ The buttons go through the steps, stop at both ends and change the open flow at once; the flow under the panel is not touched; Done and Back leave. */
    @Test
    fun theStepsAndTheWayOut() {
        show(defaultWorkflow()); openPanel()
        rule.onNodeWithText(text(R.string.zoom_normal)).assertIsDisplayed()
        val seen = mutableListOf<CanvasTextSize>()
        repeat(4) { rule.onNodeWithContentDescription(text(R.string.zoom_larger)).performClick(); rule.waitForIdle() }
        assertEquals(CanvasTextSize.LARGE, CanvasText.size)
        rule.onNodeWithText("114%").assertIsDisplayed()
        repeat(4) { rule.onNodeWithContentDescription(text(R.string.zoom_smaller)).performClick(); rule.waitForIdle(); seen += CanvasText.size }
        assertEquals(CanvasTextSize.entries.drop(1) + CanvasTextSize.SMALLEST, seen)
        rule.onNodeWithText("71%").assertIsDisplayed()
        // ⚠ The pinch belongs to the zoom mode.
        rule.onAllNodes(hasText(text(R.string.zoom_pinch))).assertCountEquals(0)
        val before = state
        rule.onNodeWithTag("text-size-mode").performTouchInput { click(androidx.compose.ui.geometry.Offset(centerX, height * 0.4f)) }
        rule.waitForIdle()
        assertEquals(before, state)
        rule.onNodeWithText(text(R.string.crop_done)).performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("text-size-mode").assertDoesNotExist()
        openPanel()
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
        rule.onNodeWithTag("text-size-mode").assertDoesNotExist()
    }

    /** ⭐ Done is whole on the narrowest phone and sideways, in the largest letters. */
    private fun doneIsWhole() {
        show(defaultWorkflow()); openPanel()
        val done = rule.onNodeWithText(text(R.string.crop_done)).fetchSemanticsNode()
        val screen = rule.onNodeWithTag("text-size-mode").fetchSemanticsNode().size.height
        assertTrue("${done.positionInRoot.y}, ${done.size} of $screen", done.positionInRoot.y >= 0f && done.positionInRoot.y + done.size.height <= screen)
    }

    @Test @Config(qualifiers = "ru-w320dp-h640dp-xhdpi", fontScale = 2f)
    fun doneIsWholeOnTheNarrowest() = doneIsWhole()

    @Test @Config(qualifiers = "ru-w640dp-h320dp-land-xhdpi", fontScale = 2f)
    fun doneIsWholeSideways() = doneIsWhole()
}
