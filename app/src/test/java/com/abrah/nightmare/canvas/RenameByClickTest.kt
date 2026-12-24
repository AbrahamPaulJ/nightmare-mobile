package com.abrah.nightmare.canvas

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import com.abrah.nightmare.NODE_TYPES
import com.abrah.nightmare.Node
import com.abrah.nightmare.npu.H3Node
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * ⭐ Review accessibility-and-small-screens-5: a node was renamed only by double-tapping its name, which TalkBack and
 * Switch Access never send (they click), so for them rename did not exist.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class RenameByClickTest {

    @get:Rule(order = com.abrah.nightmare.FastIdle.OUTER)
    val fastIdle = com.abrah.nightmare.FastIdle()

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun theNameIsANamedClickThatOpensTheRename() {
        val node = Node("hero shot", H3Node.name)
        rule.setContent {
            NodeInspectorBody(nodeId = node.id, node = node, type = NODE_TYPES[H3Node.name], onSetParam = { _, _, _ -> }, onDelete = {}, onReset = {})
        }
        rule.onNodeWithText("hero shot")
            .assert(SemanticsMatcher("its click is named rename") { it.config.getOrNull(SemanticsActions.OnClick)?.label == "rename" })
            .performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        rule.onNodeWithText("Node name").assertExists()
    }
}
