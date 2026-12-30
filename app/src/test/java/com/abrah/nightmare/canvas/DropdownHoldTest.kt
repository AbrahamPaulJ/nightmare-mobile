package com.abrah.nightmare.canvas

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import com.abrah.nightmare.FastIdle
import com.abrah.nightmare.Family
import com.abrah.nightmare.ui.NightmareTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** ⭐ A dropdown's text is not to be selected (Abraham, 2026-12-30: holding the Model brought handles and Copy): a press and a hold open its list. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w384dp-h832dp-xhdpi")
class DropdownHoldTest {
    @get:Rule(order = FastIdle.OUTER) val fastIdle = FastIdle()
    @get:Rule val rule = createComposeRule()

    private var picked by mutableStateOf("Euler")

    private fun show(what: @Composable () -> Unit) = rule.setContent {
        NightmareTheme(darkTheme = true) { Surface(Modifier.fillMaxSize()) { Column { what() } } }
    }

    private fun model() = show {
        CheckpointPicker(listOf(CheckpointChoice("a", "QteaMix", Family.SD15), CheckpointChoice("b", "AbsoluteReality", Family.SD15)), "a") {}
    }

    private fun choice() = show { ChoiceDropdown("Scheduler", null, listOf("Euler", "DPM++ 2M"), picked, { picked = it }, note = "A short note") }

    private val dropdown = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.DropdownList)
    private fun open(other: String) = rule.onAllNodesWithText(other).fetchSemanticsNodes().isNotEmpty()

    private fun heldOpens(value: String, other: String) {
        assertTrue("closed at first", !open(other))
        rule.onNode(dropdown).performTouchInput { longClick() }
        rule.waitForIdle()
        assertTrue("a hold opens the list", open(other))
        val c = rule.onNode(dropdown and hasText(value)).fetchSemanticsNode().config
        assertNull("nothing is selected", c.getOrNull(SemanticsProperties.TextSelectionRange))
        assertNull("nothing can be", c.getOrNull(SemanticsActions.SetSelection))
        assertNull("no text field", c.getOrNull(SemanticsProperties.EditableText))
    }

    @Test
    fun aHoldOnTheModelOpensItsList() { model(); heldOpens("QteaMix", "AbsoluteReality") }

    @Test
    fun aHoldOnAChoiceOpensItsList() { choice(); heldOpens("Euler", "DPM++ 2M") }

    /** ⭐ A tap opens it too, the pick is told and the list closes; a screen reader hears the value, the label and the note. */
    @Test
    fun aTapOpensPicksAndCloses() {
        choice()
        val said = rule.onNode(dropdown).fetchSemanticsNode().config[SemanticsProperties.Text].map { it.text }
        assertEquals(listOf("Euler", "Scheduler", "A short note"), said)
        rule.onNode(dropdown).performClick()
        rule.waitForIdle()
        rule.onNodeWithText("DPM++ 2M").performClick()
        rule.waitForIdle()
        assertEquals("DPM++ 2M", picked)
        assertTrue("closed", !open("Euler"))
    }

    /** ⭐ A hardware keyboard: the dropdown takes the focus, and Enter opens the list. */
    @OptIn(ExperimentalTestApi::class)
    @Test
    fun enterOpensIt() {
        choice()
        rule.onNode(dropdown).performSemanticsAction(SemanticsActions.RequestFocus)
        rule.onNode(dropdown).assertIsFocused().performKeyInput { pressKey(Key.Enter) }
        rule.waitForIdle()
        assertTrue("Enter opens the list", open("DPM++ 2M"))
    }
}
