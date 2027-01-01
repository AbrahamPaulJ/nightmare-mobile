package com.abrah.nightmare

import androidx.compose.foundation.layout.fillMaxSize
import com.abrah.nightmare.agent.AgentConfig
import com.abrah.nightmare.agent.AgentMode
import com.abrah.nightmare.agent.ChatItem
import com.abrah.nightmare.agent.Provider
import com.abrah.nightmare.canvas.RunLine
import com.abrah.nightmare.canvas.RunLogState
import com.abrah.nightmare.ui.AgentActions
import com.abrah.nightmare.ui.AgentScreen
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import com.abrah.nightmare.ui.AgentUi
import com.abrah.nightmare.ui.NightmareTheme
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * ⭐ The Agent view (`docs/AGENT-API.md` §4b): the setup before a key (with saved setups), a new
 * chat's three starts, and a conversation with a question and a live run.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class AgentScreenshotTest {

    private val ready = AgentConfig(Provider.OPENROUTER, Provider.OPENROUTER.baseUrl, "openai/gpt-4o-mini", hasKey = true)

    /** [setup]: the setup itself; [AgentScreen] opens on the chat once a setup is ready, as the phone's always is. */
    private fun shoot(name: String, ui: AgentUi, setup: Boolean = false) =
        drawGolden(filePath = goldenPath(this, name)) {
            NightmareTheme(darkTheme = true) {
                androidx.compose.material3.Surface(
                    androidx.compose.ui.Modifier.fillMaxSize(),
                    // ⚠ The theme's own background, as the app's Agent view uses — a custom colour has
                    // no content colour and drew every unstyled text black.
                    color = androidx.compose.material3.MaterialTheme.colorScheme.background,
                ) {
                    if (setup) androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.padding(16.dp)) { com.abrah.nightmare.ui.AgentSetup(ui, AgentActions()) {} }
                    else AgentScreen(ui, AgentActions(), androidx.compose.ui.Modifier.padding(16.dp), com.abrah.nightmare.canvas.ChatFrames({}, ui.runLog?.let { run -> {
                        androidx.compose.runtime.CompositionLocalProvider(com.abrah.nightmare.canvas.LocalRunShare provides 0.66f) {
                            com.abrah.nightmare.canvas.ChatRun(com.abrah.nightmare.canvas.CanvasState(com.abrah.nightmare.canvas.defaultWorkflow()), NODE_TYPES, run) { null }
                        }
                    } }))
                }
            }
        }

    private fun ui(
        items: List<ChatItem> = emptyList(),
        config: AgentConfig = ready,
        mode: AgentMode? = null,
        busy: Boolean = false,
        runLog: RunLogState? = null,
    ) = AgentUi(items, busy, config, mode, emptyMap(), false, null, runLog)

    @Test
    fun setup() = shoot(
        "agent-setup",
        AgentUi(
            emptyList(), false, AgentConfig(Provider.OPENROUTER, Provider.OPENROUTER.baseUrl, "", hasKey = false),
            null, emptyMap(), false, null, null, profiles = listOf("Grok NSFW", "GPT cheap"),
        ),
    )

    private val searching = AgentUi(
        emptyList(), false,
        ready.copy(webSearch = true, searchKeys = setOf(com.abrah.nightmare.agent.WebSearch.WebProvider.TAVILY)),
        null, emptyMap(), false, null, null,
    )

    /** ⭐ Web search on, its key saved: who gets what in one line, and the way to remove the key. Tall, so that all of it is there. */
    @Test
    @Config(qualifiers = "w360dp-h1100dp-xxhdpi")
    fun setupSearch() = shoot("agent-setup-search", searching, setup = true)

    /** …and in Russian at 320 dp, the longest in the least room. */
    @Test
    @Config(qualifiers = "ru-w320dp-h1240dp-xxhdpi")
    fun setupSearchRu() = shoot("agent-setup-search-ru-320", searching, setup = true)

    /** ⭐ The model on this phone: no key, no model box, and what stays here. At 360 dp, where the provider's name must keep to one line. */
    @Test
    @Config(qualifiers = "w360dp-h780dp-xxhdpi")
    fun setupPhone() = shoot("agent-setup-phone", phoneSetup, setup = true)

    /** …and in Russian, the longest of the five. */
    @Test
    @Config(qualifiers = "ru-w360dp-h780dp-xxhdpi")
    fun setupPhoneRu() = shoot("agent-setup-phone-ru", phoneSetup, setup = true)

    private val phoneSetup = AgentUi(
        emptyList(), false, AgentConfig(Provider.PHONE, "", "", hasKey = false),
        null, emptyMap(), false, null, null, phoneModel = true,
    )

    @Test
    fun start() = shoot("agent-start", ui(mode = AgentMode.CREATE_RUN))

    /** ⭐ A newer engine comes before the answer: one line over the bar, in the longest of the five. */
    @Test
    @Config(qualifiers = "ru-w360dp-h780dp-xxhdpi")
    fun engineComing() {
        val coming = com.abrah.nightmare.vlm.VlmEngine.coming
        coming.value = ModelInstaller.Progress("downloading", 3, 5)
        try { shoot("agent-engine-coming-ru", ui(items = listOf(ChatItem.User("маяк на скале")), mode = AgentMode.CREATE_RUN, busy = true)) } finally { coming.value = null }
    }

    @Test
    fun chat() {
        // ⚠ The run's time is drawn: under a second it shows every millisecond, and the frames before the picture take 2 or 3.
        org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(12_340))
        shoot(
            "agent-chat",
            ui(
                items = listOf(
                    ChatItem.User("a lighthouse on a cliff at sunset"),
                    ChatItem.Tool("list_models", "", true),
                    ChatItem.Tool("new_flow", "txt2img · absolutereality", true),
                    ChatItem.Ask(1, "A saved flow “lighthouse” already exists. Replace it with the Chat’s flow?", listOf("Replace", "Cancel"), answer = 0),
                    ChatItem.Tool("set_params", "“a lighthouse on a cliff at sunset” · steps 20", true),
                    ChatItem.Assistant("## Your flow is ready\nI set up **Text to image** on *AbsoluteReality*:\n- 20 steps, CFG 7.5\n- seed `random`\n\nRunning it now."),
                    ChatItem.Tool("run", "", true),
                ),
                mode = AgentMode.CREATE_RUN,
                busy = true,
                runLog = RunLogState(
                    lines = listOf(RunLine("generate", "rendering"), RunLine("generate", "reading the prompt")),
                    now = "generate", step = 12 to 20, startedAtMs = 1L,
                ),
            ),
        )
    }
}
