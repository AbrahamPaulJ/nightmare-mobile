package com.abrah.nightmare.ui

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
}
