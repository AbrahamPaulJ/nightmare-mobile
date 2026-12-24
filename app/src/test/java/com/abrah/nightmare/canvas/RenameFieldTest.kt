package com.abrah.nightmare.canvas

import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import com.abrah.nightmare.NODE_TYPES
import com.abrah.nightmare.Node
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * ⚠⚠ A refused node name is said in the name field itself. The node sheet covers the Run bar, so a refusal
 * sent only there went unseen: the field closed, the old name came back and nothing said why.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class RenameFieldTest {

    @get:Rule(order = com.abrah.nightmare.FastIdle.OUTER)
    val fastIdle = com.abrah.nightmare.FastIdle()

    @get:Rule
    val rule = createComposeRule()

    private val refusal = "A node name cannot contain"

    private fun show(renames: MutableList<Pair<String, String>>) = rule.setContent {
        NodeInspectorBody(
            nodeId = "sky", node = Node("sky", "core.prompt", mapOf("prompt" to "a cat", "negative" to "")),
            type = NODE_TYPES["core.prompt"], onSetParam = { _, _, _ -> }, onDelete = {}, onReset = {},
            onRename = { from, to -> renames += from to to }, takenNames = setOf("sky", "sea"),
        )
    }

    @Test
    fun aRefusedNameStaysOpenWithTheReason() {
        val renames = mutableListOf<Pair<String, String>>()
        show(renames)
        rule.onNodeWithText("sky").performTouchInput { doubleClick() }
        rule.onNodeWithText("Node name").performTextReplacement("sky/sea")
        rule.onNodeWithText("Node name").performImeAction()
        rule.onNodeWithText(refusal, substring = true).assertExists()
        assertEquals("a refused name was sent on", emptyList<Pair<String, String>>(), renames)
        // ⭐ The next keystroke clears it, and a good name goes through.
        rule.onNodeWithText("Node name").performTextReplacement("lake")
        assertEquals(0, rule.onAllNodesWithText(refusal, substring = true).fetchSemanticsNodes().size)
        rule.onNodeWithText("Node name").performImeAction()
        assertEquals(listOf("sky" to "lake"), renames)
    }

    /** ⭐ A name another node has: the field closed, the old name came back and nothing said why. */
    @Test
    fun aNameAnotherNodeHasStaysOpenWithTheReason() {
        val taken = "Another node already has this name."
        val renames = mutableListOf<Pair<String, String>>()
        show(renames)
        rule.onNodeWithText("sky").performTouchInput { doubleClick() }
        rule.onNodeWithText("Node name").performTextReplacement(" sea ")
        assertEquals("nothing is said before the attempt", 0, rule.onAllNodesWithText(taken).fetchSemanticsNodes().size)
        rule.onNodeWithText("Node name").performImeAction()
        rule.onNodeWithText(taken).assertExists()
        assertEquals("a refused name was sent on", emptyList<Pair<String, String>>(), renames)
        // ⭐ Cleared when the text changes, and the node's own name is not another node's.
        rule.onNodeWithText("Node name").performTextReplacement("sky")
        assertEquals(0, rule.onAllNodesWithText(taken).fetchSemanticsNodes().size)
        rule.onNodeWithText("Node name").performImeAction()
        assertEquals(listOf("sky" to "sky"), renames)
    }
}
