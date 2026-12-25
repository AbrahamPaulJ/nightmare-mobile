package com.abrah.nightmare.canvas

import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.ModelCatalog
import com.abrah.nightmare.NODE_TYPES
import com.abrah.nightmare.Node
import com.abrah.nightmare.Prefs
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** ⭐ The Default view's Negative box: folded while it is the model's own text, and what is sent stays the same to the letter. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class NegativeFoldTest {
    @get:Rule(order = com.abrah.nightmare.FastIdle.OUTER)
    val fastIdle = com.abrah.nightmare.FastIdle()

    @get:Rule
    val rule = createComposeRule()

    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val model = ModelCatalog.byId("absolutereality")!!
    private val own = model.starterNegative

    @Before @After
    fun folded() = Prefs.setNegativeOpen(app, false)

    private val writes = mutableListOf<Pair<String, String>>()
    private var node by mutableStateOf(Node("prompt", "core.prompt", params = mapOf("prompt" to "a cat", "negative" to own)))
    private var page by mutableStateOf(0)
    private var advanced by mutableStateOf(false)

    private fun show() = rule.setContent {
        key(page) {
            NodeInspectorBody(
                nodeId = "prompt", node = node, type = NODE_TYPES["core.prompt"],
                onSetParam = { _, name, value -> writes += name to value; node = node.copy(params = node.params + (name to value)) },
                onDelete = {}, nodeActions = advanced, prefixModel = model,
            )
        }
    }

    private fun boxes(text: String) = rule.onAllNodes(hasSetTextAction() and hasText(text)).fetchSemanticsNodes().size

    @Test
    fun theModelsOwnNegativeIsAHeadingUntilItIsTapped() {
        assertTrue("the control: this model has one", own.isNotBlank())
        show()
        assertEquals("folded", 0, boxes(own))
        assertEquals("the prompt is there", 1, boxes("a cat"))
        rule.onNodeWithText("Negative").performClick()
        rule.waitForIdle()
        assertEquals(1, boxes(own))
        // Another page, and the next start of the app.
        page++
        rule.waitForIdle()
        assertEquals("it stays open", 1, boxes(own))
        Prefs.load(app)
        assertTrue(Prefs.negativeOpen)
        assertEquals("folding and opening write nothing", emptyList<Pair<String, String>>(), writes)
        assertEquals("what is sent, to the letter", own, node.params["negative"])
    }

    @Test
    fun ownWordsAnEmptyBoxAndTheAdvancedViewAreDrawnAsBefore() {
        node = node.copy(params = node.params + ("negative" to "$own "))
        show()
        assertEquals("one letter more is a person's own", 1, boxes("$own "))
        assertFalse("seeing it is not opening it", Prefs.negativeOpen)
        node = node.copy(params = node.params + ("negative" to ""))
        page++
        rule.waitForIdle()
        assertEquals("prompt and negative", 2, rule.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().size)
        node = node.copy(params = node.params + ("negative" to own))
        advanced = true
        page++
        rule.waitForIdle()
        assertEquals("Advanced", 1, boxes(own))
        assertEquals(emptyList<Pair<String, String>>(), writes)
    }
}
