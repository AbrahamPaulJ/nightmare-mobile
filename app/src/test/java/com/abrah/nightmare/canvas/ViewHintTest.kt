package com.abrah.nightmare.canvas

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import com.abrah.nightmare.MainView
import com.abrah.nightmare.NODE_TYPES
import com.abrah.nightmare.goldenPath
import com.abrah.nightmare.ui.NightmareTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** ⭐ A hold on the view button's name says what the current view is (the user, 2026-12-28); a tap still opens the list. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class ViewHintTest {
    @get:Rule(order = com.abrah.nightmare.FastIdle.OUTER)
    val fastIdle = com.abrah.nightmare.FastIdle()

    @get:Rule
    val rule = createComposeRule()

    private fun screen(dark: Boolean = true) = rule.setContent {
        var view by remember { mutableStateOf(MainView.NODES) }
        NightmareTheme(darkTheme = dark) {
            CanvasScreen(
                version = "1.6.013", state = CanvasState(defaultWorkflow()).withView(null), types = NODE_TYPES, status = emptyMap(),
                busy = false, image = null, onGesture = {}, onRun = {}, onBack = {}, backendUp = true, flowName = "unsaved flow",
                modelLabel = "Absolute Reality", mainView = view, onView = { view = it },
            )
        }
    }

    @OptIn(com.github.takahirom.roborazzi.ExperimentalRoborazziApi::class)
    private fun holdAndSee(view: String, sentence: String, picture: String? = null) {
        val name = rule.onNode(hasContentDescription("$view. $sentence", substring = true))
        rule.onAllNodesWithText(sentence, substring = true).assertCountEquals(0)
        // ⭐ The finger stays down for the picture, as in [IconHintShotsTest].
        name.performTouchInput { down(center) }
        rule.mainClock.advanceTimeBy(700)
        rule.waitForIdle()
        rule.onNodeWithText(sentence, substring = true).assertExists()
        if (picture != null) com.github.takahirom.roborazzi.captureScreenRoboImage(goldenPath(this, picture))
        name.performTouchInput { up() }
        rule.mainClock.advanceTimeBy(3_000)
        rule.waitForIdle()
        rule.onAllNodesWithText(sentence, substring = true).assertCountEquals(0)
        // ⚠ The hold presses nothing: the list of views stays closed.
        rule.onAllNodesWithText("Chat").assertCountEquals(0)
    }

    @Test
    fun aHoldSaysWhatTheCurrentViewIs() {
        screen()
        holdAndSee("Default", "One step at a time", "view-hint-default")
        rule.onNodeWithContentDescription("Next view").performClick()
        rule.waitForIdle()
        holdAndSee("Advanced", "The whole flow as connected boxes")
    }

    @Test
    @Config(qualifiers = "ru-w320dp-h640dp-xxhdpi")
    @OptIn(com.github.takahirom.roborazzi.ExperimentalRoborazziApi::class)
    fun theHintFitsANarrowPhone() {
        screen(dark = false)
        rule.onNode(hasContentDescription("По одному шагу", substring = true)).performTouchInput { down(center) }
        rule.mainClock.advanceTimeBy(700)
        rule.waitForIdle()
        rule.onNodeWithText("По одному шагу", substring = true).assertExists()
        com.github.takahirom.roborazzi.captureScreenRoboImage(goldenPath(this, "view-hint-narrow-ru"))
    }

    @Test
    fun aTapStillOpensTheList() {
        screen()
        rule.onAllNodesWithText("Advanced").assertCountEquals(0)
        rule.onNode(hasContentDescription("Default. ", substring = true)).performClick()
        rule.onAllNodesWithText("Advanced").assertCountEquals(1)
    }
}
