package com.abrah.nightmare

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.agent.AgentConfig
import com.abrah.nightmare.agent.AgentMode
import com.abrah.nightmare.agent.ChatItem
import com.abrah.nightmare.agent.Provider
import com.abrah.nightmare.ui.AgentActions
import com.abrah.nightmare.ui.AgentScreen
import com.abrah.nightmare.ui.AgentUi
import com.abrah.nightmare.ui.NightmareTheme
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** ⭐ The Chat's answer is selectable, and what is inside it still takes a tap: a link opens, a code block's Copy copies the code. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class ChatMessageTapTest {
    @get:Rule(order = FastIdle.OUTER)
    val fastIdle = FastIdle()

    @get:Rule
    val rule = createComposeRule()

    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val opened = mutableListOf<String>()
    /** What the box handed over, and whether it was taken. */
    private val sent = mutableListOf<String>()
    private var items by mutableStateOf(emptyList<ChatItem>())
    private var taken = false
    private var draft by mutableStateOf("")
    /** False: another view is shown in the Chat's place. */
    private var inChat by mutableStateOf(true)
    /** What Android keeps of the screen, and whether the screen is there. */
    private var kept by mutableStateOf(androidx.compose.runtime.saveable.SaveableStateRegistry(null) { true })
    private var onScreen by mutableStateOf(true)
    private val handle = SemanticsMatcher("a selection handle") { n -> n.config.any { it.key.name == "SelectionHandleInfo" } }

    @Before
    fun show() {
        val config = AgentConfig(Provider.OPENROUTER, Provider.OPENROUTER.baseUrl, "openai/gpt-4o-mini", hasKey = true)
        val said = ChatItem.Assistant("[The guide](https://example.com/guide) says how.\n\n```\nsteps = 20\n```\n\nPlain words here.")
        rule.setContent {
            CompositionLocalProvider(LocalUriHandler provides object : UriHandler { override fun openUri(uri: String) { opened += uri } }) {
                CompositionLocalProvider(androidx.compose.runtime.saveable.LocalSaveableStateRegistry provides kept) {
                    if (onScreen) com.abrah.nightmare.ui.KeptDraft(read = { draft }, write = { draft = it })
                }
                NightmareTheme(darkTheme = true) {
                    if (inChat) AgentScreen(
                        AgentUi(listOf(said) + items, false, config, AgentMode.CREATE_RUN, emptyMap(), false, null, null, draft = draft),
                        AgentActions(onSend = { sent += it; taken }, onDraft = { draft = it }),
                    )
                }
            }
        }
        rule.waitForIdle()
    }

    private fun handles() = rule.onAllNodes(handle).fetchSemanticsNodes().size

    /** ⭐ A failure has its log behind the share icon, and the time under it has no second one; a refusal has none. */
    @Test
    fun anErrorInTheChatHasItsShareIcon() {
        val took = ChatItem.Took(4_000, null, 0, 0, "THE STEPS")
        val details = app.getString(R.string.err_details)
        val share = app.getString(R.string.share_log)
        items = listOf(ChatItem.User("go"), ChatItem.Error("It stopped.", "ITS REPORT"), took)
        rule.waitForIdle()
        rule.onNodeWithContentDescription(share).assertDoesNotExist()
        rule.onNodeWithContentDescription(details).performClick()
        rule.onNodeWithText("ITS REPORT").assertExists()
        rule.onNodeWithText(app.getString(R.string.err_share)).performClick()
        items = listOf(ChatItem.User("go"), ChatItem.Error("Set up the chat first."))
        rule.waitForIdle()
        rule.onNodeWithContentDescription(details).assertDoesNotExist()
        items = listOf(ChatItem.User("go"), ChatItem.Assistant("Done."), took)
        rule.waitForIdle()
        rule.onNodeWithContentDescription(share).assertExists()
    }

    /** ⭐ A message that was not sent (the phone's model is still to be downloaded) stays in the box. */
    @Test
    fun theBoxKeepsWhatWasNotSent() {
        rule.onNode(androidx.compose.ui.test.hasSetTextAction()).performTextInput("a fox in snow")
        rule.onNodeWithContentDescription(app.getString(R.string.agent_send)).performClick()
        rule.waitForIdle()
        rule.onNodeWithText("a fox in snow").assertExists()
        taken = true
        rule.onNodeWithContentDescription(app.getString(R.string.agent_send)).performClick()
        rule.waitForIdle()
        rule.onNodeWithText("a fox in snow").assertDoesNotExist()
        assertEquals(listOf("a fox in snow", "a fox in snow"), sent)
    }

    /** ⭐ A look at the flow, or at the setup, took the half-written message with it. */
    @Test
    fun aHalfWrittenMessageOutlivesALookElsewhere() {
        rule.onNode(androidx.compose.ui.test.hasSetTextAction()).performTextInput("a fox in")
        inChat = false
        rule.waitForIdle()
        rule.onNodeWithText("a fox in").assertDoesNotExist()
        inChat = true
        rule.waitForIdle()
        rule.onNodeWithText("a fox in").assertExists()
        repeat(2) {
            rule.onNodeWithContentDescription(app.getString(R.string.agent_setup)).performClick()
            rule.waitForIdle()
        }
        rule.onNodeWithText("a fox in").assertExists()
    }

    /** ⭐ Android ends the app in the background: the words come back with the screen, also when another view was open. */
    @Test
    fun aHalfWrittenMessageOutlivesTheApp() {
        rule.onNode(androidx.compose.ui.test.hasSetTextAction()).performTextInput("a fox in")
        inChat = false
        rule.waitForIdle()
        val saved = rule.runOnIdle { kept.performSave() }
        onScreen = false
        rule.waitForIdle()
        draft = ""
        kept = androidx.compose.runtime.saveable.SaveableStateRegistry(saved) { true }
        onScreen = true
        inChat = true
        rule.waitForIdle()
        rule.onNodeWithText("a fox in").assertExists()
    }

    @Test
    fun aLinkOpensOnATap() {
        rule.onNodeWithText("The guide says how.").performTouchInput { click(Offset(30f, height / 2f)) }
        rule.waitForIdle()
        assertEquals(listOf("https://example.com/guide"), opened)
        assertEquals("a tap selects nothing", 0, handles())
    }

    @Test
    fun aLongPressSelectsAWord() {
        rule.onNodeWithText("Plain words here.").performTouchInput { longClick(Offset(30f, height / 2f)) }
        rule.waitForIdle()
        assertEquals(2, handles())
        assertEquals(emptyList<String>(), opened)
    }

    @Test
    fun aCodeBlockCopiesItsCode() {
        // The block's Copy comes before the message's own.
        rule.onAllNodesWithContentDescription(app.getString(R.string.copy)).onFirst().performTouchInput { click() }
        rule.waitForIdle()
        assertEquals("steps = 20", app.getSystemService(android.content.ClipboardManager::class.java).primaryClip?.getItemAt(0)?.text?.toString()?.trim())
    }
}
