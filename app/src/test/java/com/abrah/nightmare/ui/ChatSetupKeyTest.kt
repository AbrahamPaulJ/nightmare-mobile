package com.abrah.nightmare.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.FastIdle
import com.abrah.nightmare.R
import com.abrah.nightmare.agent.AgentConfig
import com.abrah.nightmare.agent.Provider
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** ⚠⚠ A key typed for one provider was sent to the next one picked, by a tap on its Model box. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class ChatSetupKeyTest {
    @get:Rule(order = FastIdle.OUTER)
    val fastIdle = FastIdle()

    @get:Rule
    val rule = createComposeRule()

    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()

    /** Each model list asked for: the provider and the typed key it was asked with. */
    private val asked = mutableListOf<Pair<Provider, String?>>()

    private fun box(label: Int) = rule.onNode(hasText(app.getString(label)) and hasSetTextAction())

    @Test
    fun aTypedKeyStaysWithItsProvider() {
        val ui = AgentUi(
            emptyList(), false, AgentConfig(Provider.OPENROUTER, Provider.OPENROUTER.baseUrl, "", hasKey = false),
            null, emptyMap(), false, null, null,
        )
        rule.setContent {
            NightmareTheme(darkTheme = true) { AgentSetup(ui, AgentActions(onLoadModels = { p, _, k -> asked += p to k })) {} }
        }
        box(R.string.agent_key).performScrollTo().performTextInput("sk-or-typed")
        box(R.string.agent_model).performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals("its own provider's list takes it", listOf<Pair<Provider, String?>>(Provider.OPENROUTER to "sk-or-typed"), asked)

        rule.onNode(hasText(app.getString(R.string.agent_provider)) and hasClickAction()).performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithText(Provider.OPENAI.label).performClick()
        rule.waitForIdle()
        box(R.string.agent_key).performScrollTo().performClick()
        box(R.string.agent_model).performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(Provider.OPENAI to null, asked.last())
    }

    private fun setupOf(config: AgentConfig) = AgentUi(emptyList(), false, config, null, emptyMap(), false, null, null)
    private val online = AgentConfig(Provider.OPENROUTER, Provider.OPENROUTER.baseUrl, "some/model", hasKey = true)

    /** ⭐ No web search for the model on this phone: nothing of it is in its setup, and Save leaves it as it is. */
    @Test
    fun thePhonesModelHasNoWebSearchInItsSetup() {
        var saved: com.abrah.nightmare.agent.SetupInput? = null
        rule.setContent { NightmareTheme(darkTheme = true) { AgentSetup(setupOf(online.copy(provider = Provider.PHONE, baseUrl = "", webSearch = true)), AgentActions()) { saved = it } } }
        rule.onNodeWithText(app.getString(R.string.agent_web_search)).assertDoesNotExist()
        rule.onNodeWithText(app.getString(R.string.agent_search_provider)).assertDoesNotExist()
        rule.onNodeWithText(app.getString(R.string.save)).performScrollTo().performClick()
        assertEquals(null, saved!!.search)
    }

    /** ⭐ On without a key there is nothing to save; with one typed there is, and it goes with its service. */
    @Test
    fun webSearchIsSavedWithAKeyOnly() {
        var saved: com.abrah.nightmare.agent.SetupInput? = null
        rule.setContent { NightmareTheme(darkTheme = true) { AgentSetup(setupOf(online), AgentActions()) { saved = it } } }
        fun save() = rule.onNodeWithText(app.getString(R.string.save)).performScrollTo()
        save().assertIsEnabled()
        rule.onNodeWithText(app.getString(R.string.agent_web_search)).performScrollTo().performClick()
        save().assertIsNotEnabled()
        box(R.string.agent_search_key).performScrollTo().performTextInput("tvly-typed")
        save().assertIsEnabled().performClick()
        assertEquals(com.abrah.nightmare.agent.SearchInput(true, com.abrah.nightmare.agent.WebSearch.WebProvider.TAVILY, "tvly-typed"), saved!!.search)
    }

    /** ⭐ A key goes after a question, and what was typed elsewhere in the form stays. */
    @Test
    fun aSearchKeyIsRemovedAndTheFormStays() {
        val tavily = com.abrah.nightmare.agent.WebSearch.WebProvider.TAVILY
        var config by androidx.compose.runtime.mutableStateOf(online.copy(webSearch = true, searchKeys = setOf(tavily)))
        val removed = mutableListOf<com.abrah.nightmare.agent.WebSearch.WebProvider>()
        rule.setContent {
            NightmareTheme(darkTheme = true) {
                AgentSetup(setupOf(config), AgentActions(onRemoveSearchKey = { removed += it; config = config.copy(webSearch = false, searchKeys = emptySet()) })) {}
            }
        }
        box(R.string.agent_instructions).performScrollTo().performTextInput("in teal")
        rule.onNodeWithText(app.getString(R.string.agent_search_key_delete)).performScrollTo().performClick()
        assertEquals("it asks first", 0, removed.size)
        rule.onNodeWithText(app.getString(R.string.delete)).performClick()
        rule.waitForIdle()
        assertEquals(listOf(tavily), removed)
        rule.onNodeWithText("in teal").assertExists()
        rule.onNodeWithText(app.getString(R.string.agent_search_key_delete)).assertDoesNotExist()
    }
}
