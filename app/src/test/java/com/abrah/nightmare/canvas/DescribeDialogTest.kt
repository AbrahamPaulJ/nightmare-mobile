package com.abrah.nightmare.canvas

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.abrah.nightmare.NODE_TYPES
import com.abrah.nightmare.Node
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * ⭐⭐ The prompt's describe button (`docs/FLORENCE.md`) — its window, what is asked of the
 * model and what is written (the user, 2026-12-29: a tap selects, the button describes, the answer is always shown first).
 */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class DescribeDialogTest {

    @get:Rule(order = com.abrah.nightmare.FastIdle.OUTER)
    val fastIdle = com.abrah.nightmare.FastIdle()

    @get:Rule
    val rule = createComposeRule()

    /** What the prompt holds after the test's taps. */
    private var written: String? = null

    private val seeds = mutableListOf<Int?>()

    /** What the fake model was asked for: (picture, mode). */
    private var asked: Pair<String, com.abrah.nightmare.DescribeMode>? = null

    /** The fake model's answer, held until [answer] — null = still describing. */
    private var pending: ((String?) -> Unit)? = null

    private fun show(
        prompt: String,
        default: com.abrah.nightmare.DescribeMode = com.abrah.nightmare.DescribeMode.DETAILED,
        ready: Boolean = true,
        pictures: List<DescribePicture> = listOf(DescribePicture("photo", "img-1", null)),
        vision: com.abrah.nightmare.DescribeMode? = null,
    ) {
        rule.setContent { androidx.compose.runtime.CompositionLocalProvider(com.abrah.nightmare.ui.LocalFailure provides com.abrah.nightmare.ui.FailureNow(failure) { failure = null }) {
            var node by remember { mutableStateOf(Node("prompt", "core.prompt", params = mapOf("prompt" to prompt, "negative" to ""))) }
            NodeInspectorBody(
                nodeId = "prompt",
                node = node,
                type = NODE_TYPES["core.prompt"],
                onSetParam = { _, name, value ->
                    if (name == "prompt") written = value
                    node = node.copy(params = node.params + (name to value))
                },
                onDelete = {},
                onReset = {},
                onDescribe = { picture, mode, seed, done -> asked = picture to mode; seeds += seed; pending = done },
                describePictures = pictures,
                describeVision = vision,
                describeDefault = default,
                describeReady = { ready },
            )
        } }
    }

    private var failure by mutableStateOf<com.abrah.nightmare.ui.Failure?>(null)

    /** ⭐ It failed: the window again, with what happened and the share icon. ⚠ Not after a Cancel, nor for another action's failure. */
    @Test
    fun aFailedDescribeComesBackWithItsLog() {
        show("")
        rule.onNodeWithContentDescription("Describe a picture").performClick()
        rule.onNodeWithText("Describe").performClick()
        rule.runOnIdle { failure = com.abrah.nightmare.ui.Failure(DESCRIBE, "It stopped.", "ITS REPORT") }
        answer(null)
        rule.onNodeWithText("From your phone").assertIsDisplayed()
        rule.onNodeWithText("It stopped.").assertIsDisplayed()
        rule.onNodeWithContentDescription("Error details").performClick()
        rule.onNodeWithText("ITS REPORT").assertIsDisplayed()
        rule.onNodeWithText("Share").performClick()
        rule.onNodeWithText("Cancel").performClick()
        rule.runOnIdle { failure = com.abrah.nightmare.ui.Failure(DESCRIBE, "Another one's.") }
        rule.waitForIdle()
        rule.onNodeWithText("From your phone").assertDoesNotExist()
    }

    private fun answer(caption: String?) {
        rule.runOnIdle { pending!!(caption) }
        rule.waitForIdle()
    }

    @Test
    fun theButtonOpensAPickerOfCanvasPicturesAndThePhone() {
        show("")
        rule.onNodeWithContentDescription("Describe a picture").performClick()
        rule.onNodeWithText("photo").assertIsDisplayed()
        rule.onNodeWithText("From your phone").assertIsDisplayed()
        rule.onNodeWithText("Florence-2 PromptGen").assertIsDisplayed()
        rule.onNodeWithText("Short").assertIsDisplayed()
        rule.onNodeWithText("Detailed").assertIsDisplayed()
        // ⭐ Florence-2 takes no instructions.
        rule.onNodeWithText("Default prompt").assertDoesNotExist()
    }

    /** ⚠ The node's page holds nothing picked for the flow before ([PerPromptBox]): its window goes with that flow. */
    @Test
    fun anotherFlowOpenedClosesTheWindow() {
        show("")
        rule.onNodeWithContentDescription("Describe a picture").performClick()
        rule.onNodeWithText("From your phone").assertIsDisplayed()
        rule.runOnIdle { PromptFlow.opened++ }
        rule.waitForIdle()
        rule.onNodeWithText("From your phone").assertDoesNotExist()
    }

    /** ⭐ Shown first for an empty prompt too, with nothing to add it after. */
    @Test
    fun anEmptyPromptIsAskedToo() {
        show("")
        rule.onNodeWithContentDescription("Describe a picture").performClick()
        rule.onNodeWithText("Describe").performClick()
        assertEquals("img-1" to com.abrah.nightmare.DescribeMode.DETAILED, asked)
        answer("A green car parked in front of a building.")
        assertNull(written)
        rule.onNodeWithText("Add after your prompt").assertDoesNotExist()
        // Florence-2 would write the same again.
        rule.onNodeWithText("Try again").assertDoesNotExist()
        rule.onNodeWithText("Use it").performClick()
        assertEquals("A green car parked in front of a building.", written)
    }

    /** ⭐⭐ Text already there is ASKED about, with the caption shown — the user's call. */
    @Test
    fun aPromptWithTextAsksAndAddsAfterIt() {
        show("masterpiece, best quality")
        rule.onNodeWithContentDescription("Describe a picture").performClick()
        rule.onNodeWithText("Describe").performClick()
        answer("A green car.")
        assertNull("nothing is written before the answer", written)
        rule.onNodeWithText("A green car.").assertIsDisplayed()
        rule.onNodeWithText("Add after your prompt").performClick()
        assertEquals("masterpiece, best quality, A green car.", written)
    }

    @Test
    fun replaceTakesTheWholePrompt() {
        show("masterpiece, best quality")
        rule.onNodeWithContentDescription("Describe a picture").performClick()
        rule.onNodeWithText("Describe").performClick()
        answer("A green car.")
        rule.onNodeWithText("Use it").performClick()
        assertEquals("A green car.", written)
    }

    @Test
    fun theChosenChipIsWhatTheModelIsAskedFor() {
        show("")
        rule.onNodeWithContentDescription("Describe a picture").performClick()
        rule.onNodeWithText("Short").performClick()
        rule.onNodeWithText("Describe").performClick()
        assertEquals("img-1" to com.abrah.nightmare.DescribeMode.SHORT, asked)
    }

    /** ⭐ An anime checkpoint opens the dialog on Tags — the user's call, 2026-10-08. */
    @Test
    fun anAnimeCheckpointOpensOnTags() {
        show("", default = com.abrah.nightmare.DescribeMode.TAGS)
        rule.onNodeWithContentDescription("Describe a picture").performClick()
        rule.onNodeWithText("WD tagger").assertIsDisplayed()
        rule.onNodeWithText("Describe").performClick()
        assertEquals("img-1" to com.abrah.nightmare.DescribeMode.TAGS, asked)
    }

    /** ⚠ Cancelled while describing: the caption that lands later must not be written. */
    @Test
    fun cancellingWhileDescribingWritesNothing() {
        show("")
        rule.onNodeWithContentDescription("Describe a picture").performClick()
        rule.onNodeWithText("Describe").performClick()
        rule.onNodeWithText("Cancel").performClick()
        answer("A green car.")
        assertNull(written)
    }

    /** ⚠ A failure (toasted by the VM) closes the dialog and writes nothing. */
    @Test
    fun aFailedDescribeWritesNothing() {
        show("")
        rule.onNodeWithContentDescription("Describe a picture").performClick()
        rule.onNodeWithText("Describe").performClick()
        answer(null)
        assertNull(written)
    }

    /** ⚠ Positive prompt only: the negative has no describe button. */
    @Test
    fun onlyThePositivePromptHasTheButton() {
        show("")
        rule.onNodeWithContentDescription("Describe a picture").assertIsDisplayed()
        assertEquals(
            1,
            rule.onAllNodes(androidx.compose.ui.test.hasContentDescription("Describe a picture"))
                .fetchSemanticsNodes().size,
        )
    }

    /**
     * ⚠⚠ The phone's report, 2026-10-08: with the model missing, "Describing…" sat
     * over the download popup. The dialog must step aside — and come back with the
     * caption once the download lands.
     */
    @Test
    fun aMissingModelShowsNoDescribingSpinner() {
        show("masterpiece", ready = false)
        rule.onNodeWithContentDescription("Describe a picture").performClick()
        rule.onNodeWithText("Describe").performClick()
        assertEquals(0, rule.onAllNodes(androidx.compose.ui.test.hasText("Describing", substring = true)).fetchSemanticsNodes().size)
        assertEquals(0, rule.onAllNodes(androidx.compose.ui.test.hasText("From your phone")).fetchSemanticsNodes().size)
        answer("A green car.")
        rule.onNodeWithText("Add after your prompt").performClick()
        assertEquals("masterpiece, A green car.", written)
    }

    /** ⚠ …and a download the person declined closes nothing that is still open. */
    @Test
    fun aDeclinedDownloadWritesNothing() {
        show("", ready = false)
        rule.onNodeWithContentDescription("Describe a picture").performClick()
        rule.onNodeWithText("Describe").performClick()
        answer(null)
        assertNull(written)
        assertEquals(0, rule.onAllNodes(androidx.compose.ui.test.hasText("From your phone")).fetchSemanticsNodes().size)
    }

    /** ⭐ Two pictures: none is guessed, a tap selects and describes nothing yet. */
    @Test
    fun aTapSelectsAndTheButtonDescribes() {
        show("", pictures = listOf(DescribePicture("photo", "img-1", null), DescribePicture("result", "img-2", null)))
        rule.onNodeWithContentDescription("Describe a picture").performClick()
        rule.onNodeWithText("Describe").assertIsNotEnabled()
        rule.onNodeWithText("result").performClick()
        rule.onNodeWithText("result").assertIsSelected()
        rule.onNodeWithText("photo").assertIsNotSelected()
        assertNull("a tap only selects", asked)
        rule.onNodeWithText("Describe").performClick()
        assertEquals("img-2" to com.abrah.nightmare.DescribeMode.DETAILED, asked)
    }

    /** ⭐ The vision model: its ways of writing, the prompt of each, and Try again with another seed on the same picture. */
    @Test
    fun theVisionModelShowsItsPromptAndTriesAgain() {
        val tags = com.abrah.nightmare.DescribeMode.VLM_TAGS
        show("", default = tags, vision = tags)
        // ⭐ With the vision model the Negative box has the button too; the prompt's is the first.
        rule.onAllNodes(androidx.compose.ui.test.hasContentDescription("Describe a picture"))[0].performClick()
        rule.onNodeWithText("Qwen3-VL 4B").assertExists()
        rule.onNodeWithText("Layout").assertDoesNotExist()
        rule.onNodeWithText(com.abrah.nightmare.vlm.PromptKind.DESCRIBE_TAGS.builtIn).assertExists()
        rule.onNodeWithText("Sentences").performClick()
        rule.onNodeWithText(com.abrah.nightmare.vlm.PromptKind.DESCRIBE_PROSE.builtIn).assertExists()
        rule.onNodeWithText("Describe").performClick()
        answer("A cat.")
        rule.onNodeWithText("Try again").performClick()
        assertEquals("img-1" to com.abrah.nightmare.DescribeMode.VLM_PROSE, asked)
        assertNull("the first keeps its fixed seed", seeds.first())
        org.junit.Assert.assertNotNull(seeds.last())
        assertEquals(2, seeds.size)
        assertNull(written)
    }
}
