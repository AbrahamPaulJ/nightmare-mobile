package com.abrah.nightmare.canvas

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.abrah.nightmare.FastIdle
import com.abrah.nightmare.MainView
import com.abrah.nightmare.NODE_TYPES
import com.abrah.nightmare.R
import com.abrah.nightmare.agent.AgentConfig
import com.abrah.nightmare.agent.ChatItem
import com.abrah.nightmare.agent.Provider
import com.abrah.nightmare.goldenPath
import com.abrah.nightmare.ui.AgentActions
import com.abrah.nightmare.ui.AgentScreen
import com.abrah.nightmare.ui.AgentUi
import com.abrah.nightmare.ui.NightmareTheme
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** ⭐ The Chat inside the real canvas screen (Abraham, 2026-12-31): its pictures and its Run are the Output's own, each row acts on its picture. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w384dp-h832dp-xhdpi")
class ChatResultTest {
    @get:Rule(order = FastIdle.OUTER)
    val fastIdle = FastIdle()

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val dir = TemporaryFolder()

    private var state by mutableStateOf(CanvasState(defaultWorkflow()).withView(null))
    private var items by mutableStateOf(emptyList<ChatItem>())
    private var log by mutableStateOf(RunLogState())
    private var status by mutableStateOf<RunStatus?>(null)
    private var provider = Provider.OPENROUTER
    private var atWork: String? = null
    private var chatsRun by mutableStateOf(true)
    private var busy by mutableStateOf<Boolean?>(null)
    private val done = mutableListOf<String>()
    private val out get() = state.workflow.graph.nodes.last { it.type == "core.output" }.id

    private fun bitmap(from: Int, to: Int) = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888).apply {
        android.graphics.Canvas(this).drawPaint(android.graphics.Paint().apply { shader = android.graphics.LinearGradient(0f, 0f, 512f, 512f, from, to, android.graphics.Shader.TileMode.CLAMP) })
    }
    private val pictures = mapOf("first" to bitmap(0xFF2B5876.toInt(), 0xFFE0A458.toInt()), "second" to bitmap(0xFF14532D.toInt(), 0xFFFDE68A.toInt()), LIVE to bitmap(0xFF444444.toInt(), 0xFF8888AA.toInt()))

    private fun picture(id: String) = ChatItem.Picture(
        dir.newFile("$id.png").apply { outputStream().use { pictures.getValue(id).compress(Bitmap.CompressFormat.PNG, 100, it) } }.path, node = out, image = id,
    )

    private fun shows(id: String) { state = state.copy(previews = mapOf(out to (id to 1f)), rendered = mapOf(out to id)) }

    private fun show() {
        rule.setContent {
            NightmareTheme(darkTheme = true) {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                    CanvasScreen(
                        state = state, types = NODE_TYPES, status = emptyMap(), busy = busy ?: log.running, chatsRun = chatsRun, onCancelRun = { done += "cancel" }, image = null, onGesture = { state = it }, onEdit = { e -> state = e(state) },
                        imageFor = { pictures[it]?.asImageBitmap() }, onRun = {}, onBack = {}, mainView = MainView.AGENT, modelLabel = "MOSS-Image SFT (4-step model)",
                        runLog = log, runStatus = status,
                        onSaveImage = { done += "save $it" }, onShareImage = { done += "share $it" }, onSendImage = { done += "send $it" }, onKeepImage = { done += "keep $it" },
                        onStarImage = { done += "star $it" }, onClearOutput = { done += "clear $it" }, onUpscaleNode = { done += "upscale $it" }, onDisabledAction = { done += it },
                        detailsOfNode = { listOf("Seed" to "7") },
                        chatPictures = ChatPictures(
                            use = { p, act -> done += "back ${p.image}"; act(p.image!!) }, drop = { done += "drop ${it.image}" }, remove = { done += "remove $it" },
                            details = { listOf("Seed" to "8") }, seed = { "8" }, openFlow = { done += "flow ${it.image}" },
                        ),
                        agentContent = { m, frames ->
                            com.abrah.nightmare.ui.PanelCard(m.padding(horizontal = com.abrah.nightmare.ui.SCREEN_GUTTER).padding(top = 8.dp)) {
                                AgentScreen(
                                    AgentUi(items, log.running || atWork != null, AgentConfig(provider, provider.baseUrl, "openai/gpt-4o-mini", hasKey = true), null, emptyMap(), false, null, log, atWork = atWork),
                                    AgentActions(), Modifier.padding(com.abrah.nightmare.ui.PANEL_PAD), frames,
                                )
                            }
                        },
                    )
                }
            }
        }
        settle()
    }

    /** ⚠ The Chat reads its pictures' files off the main thread. */
    private fun settle() { repeat(20) { rule.waitForIdle(); Thread.sleep(10) }; rule.waitForIdle() }
    private fun text(id: Int) = rule.activity.getString(id)
    private fun press(id: Int) { rule.onNodeWithContentDescription(text(id)).performClick(); rule.waitForIdle() }
    /** ⚠ A run's time is drawn, and under a second it shows every millisecond. */
    private fun later() = org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(12_340))
    private fun said() = done.toList().also { done.clear() }
    private fun shoot(name: String) = rule.onRoot().captureRoboImage(goldenPath(this, "chat-$name"))
    private val icons = listOf(R.string.picture_cd_keep_picture, R.string.picture_cd_share_picture, R.string.picture_cd_send_to_flow, R.string.picture_cd_keep_favourite, R.string.picture_cd_save_picture)
    private val words = listOf("keep", "share", "send", "star", "save")

    private val answered = listOf(ChatItem.User("Generate an image of a cow using MOSS, 512²"), ChatItem.Tool("new_flow", "txt2img", true), ChatItem.Tool("run", "", true))

    private fun finished(name: String) {
        shows("first")
        items = answered + picture("first") + ChatItem.Assistant("Here is your cow.") + ChatItem.Took(84_000, 71_000, 1, 0, "chat log")
        provider = Provider.PHONE
        show()
        shoot(name)
    }

    /** ⭐ A finished answer: the Output's frame and icons, the time, the log's box, and the one line over a chat with the phone's model. */
    @Test fun finished384() = finished("done-w384")
    @Test @Config(qualifiers = "w320dp-h640dp-xhdpi") fun finished320() = finished("done-w320")

    /** ⭐ A provider's model is not the phone's: no line. */
    @Test
    fun onlyThePhonesModelIsSaidToBeSlow() {
        show()
        rule.onNodeWithText(text(R.string.chat_phone_slow)).assertDoesNotExist()
    }

    private fun running(name: String) {
        later()
        items = answered.dropLast(1)
        log = RunLogState(lines = listOf(RunLine("generate", "rendering")), now = "Text to image", model = "MOSS-Image SFT (4-step model)", step = 2 to 5, startedAtMs = 1L)
        status = RunStatus(RunStatus.Kind.COUNTED, "Step 2/4 · 49%", "2/4 · 49%", 0.49f)
        shows(LIVE)
        show()
        // ⭐ The picture forming, which the Chat's own frame never had.
        rule.onNodeWithContentDescription(text(R.string.run_forming_cd)).assertExists()
        rule.onNodeWithText("MOSS-Image SFT (4-step)", substring = true).assertExists()
        shoot(name)
    }

    @Test fun running384() = running("run-w384")
    @Test @Config(qualifiers = "w320dp-h640dp-xhdpi") fun running320() = running("run-w320")

    /** ⭐⭐ While its Output shows it, the icons are the Output's; when the canvas has moved on, each still acts on ITS picture. */
    @Test
    fun everyIconActsOnItsOwnPicture() {
        shows("first")
        items = listOf(picture("first"))
        // ⚠ The gallery icon takes no tap in the clock's first second (its guard against two).
        later()
        show()
        icons.forEach(::press)
        press(R.string.results_cd_upscale_picture)
        assertEquals(words.map { "$it first" } + "upscale $out", said())

        rule.runOnIdle { shows("second") }
        settle()
        later()
        icons.forEach(::press)
        assertEquals(words.flatMap { listOf("back first", "$it first") }, said())
        rule.onNodeWithContentDescription(text(R.string.chat_picture_upscale_gone)).performClick()
        assertEquals("dimmed, and it says why", listOf(text(R.string.chat_picture_upscale_gone)), said())
        press(R.string.open_flow)
        assertEquals(listOf("flow first"), said())
        press(R.string.picture_cd_clear_picture)
        rule.onNodeWithText(text(R.string.chat_picture_clear_body)).assertExists()
        rule.onNodeWithText(text(R.string.picture_clear)).performClick()
        rule.waitForIdle()
        assertEquals(listOf("drop first"), said())

        // …and a tap opens the full screen on it, not on the canvas's.
        rule.onNode(hasContentDescription(text(R.string.inspector_cd_node_image)) and hasClickAction()).performClick()
        rule.waitForIdle()
        assertEquals("first", state.viewing)
        assertEquals(null, state.viewedNode)
    }

    /** ⭐ The box beside the time opens the last request's log, with Copy in it. */
    @Test
    fun theLogOpensFromTheLastAnswer() {
        items = listOf(ChatItem.Assistant("Hello."), ChatItem.Took(9_000, null, 0, 0, "the old log"), ChatItem.Assistant("Again."), ChatItem.Took(8_000, null, 0, 0, LOG))
        show()
        rule.onNodeWithText("9.0s").assertExists()
        rule.onNodeWithText(text(R.string.run_bar_log)).performClick()
        rule.waitForIdle()
        rule.onNodeWithText("decode 5.1 s", substring = true).assertExists()
        rule.onNodeWithText(text(R.string.copy)).assertExists()
        rule.onNode(androidx.compose.ui.test.isDialog()).captureRoboImage(goldenPath(this, "chat-log-w384"))
    }

    private companion object {
        const val LIVE = LIVE_FRAME_PREFIX + "1"
        val LOG = """
            Nightmare Mobile 1.6.501 · Chat, last request
            chip: SM8750 · HTP v79 (measured) · VTCM 8 MB
            memory at the start: 6.1 GB free of 11.7 GB
            chat model: Qwen3.5 4B · Qwen3.5-4B-Q4_0.gguf · vlm-engine-5
            engine: qwen35 4B Q4_0 · context 16384 tokens · NPU sessions HTP0:0,HTP0:1

            1. model 13.1 s
               load 5.0 s
               prompt 2808 tokens, 0 kept, 2808 read
               prefill 3.1 s, 905.8 tokens/s
               wrote 60 tokens
               decode 5.1 s, 11.8 tokens/s
        """.trimIndent()
    }

    /** ⭐ Abraham, 2027-01-01: one tick, on by default, adds the pictures' log under the Chat's numbers; none without a picture. */
    @Test
    fun theLogTakesThePicturesLog() {
        items = listOf(ChatItem.Assistant("Here is your cow."), ChatItem.Took(84_000, 71_000, 1, 0, LOG, "run:\nprompt: ran 0ms\nsampler: ran 9.1s"))
        show()
        rule.onNodeWithText(text(R.string.run_bar_log)).performClick()
        rule.waitForIdle()
        rule.onNodeWithText("sampler: ran 9.1s", substring = true).assertExists()
        rule.onNode(androidx.compose.ui.test.isDialog()).captureRoboImage(goldenPath(this, "chat-log-pictures-w384"))
        rule.onNodeWithText(text(R.string.chat_log_runs)).performClick()
        rule.waitForIdle()
        rule.onNodeWithText("sampler: ran 9.1s", substring = true).assertDoesNotExist()
        rule.onNodeWithText("decode 5.1 s", substring = true).assertExists()
    }

    @Test
    fun aRequestWithoutAPictureHasNoTick() {
        items = listOf(ChatItem.Assistant("Hello."), ChatItem.Took(8_000, null, 0, 0, LOG))
        show()
        rule.onNodeWithText(text(R.string.run_bar_log)).performClick()
        rule.waitForIdle()
        rule.onNodeWithText(text(R.string.chat_log_runs)).assertDoesNotExist()
    }

    private fun enlarging(name: String) {
        later()
        items = answered.dropLast(1)
        log = RunLogState(lines = listOf(RunLine("generate", "ran 9.1s")), now = "output", stage = "Upscaling with Kandinsky 4x", step = 2 to 9, startedAtMs = 1L)
        status = RunStatus(RunStatus.Kind.COUNTED, "Upscaling with Kandinsky 4x · 22%", "22%", 0.22f)
        shows(LIVE)
        show()
        rule.onNodeWithText("Upscaling with Kandinsky 4x", substring = true).assertExists()
        rule.onNodeWithText("output", substring = true).assertDoesNotExist()
        shoot(name)
    }

    /** ⭐⭐ Abraham, 2027-01-01: "each model running shud be made clear in chat mode". */
    @Test fun enlarging384() = enlarging("enlarging-w384")
    @Test @Config(qualifiers = "w320dp-h640dp-xhdpi") fun enlarging320() = enlarging("enlarging-w320")

    /** ⭐ …the chat model too, with its name whole beside what it does. */
    @Test
    fun theChatsOwnModelIsNamed() {
        items = answered.take(1)
        atWork = "Qwen3.5 4B"
        show()
        rule.onNodeWithText("Qwen3.5 4B").assertExists()
        rule.onNodeWithText(text(R.string.status_working), substring = true).assertExists()
        shoot("model-working-w384")
    }

    /** ⭐⭐ Abraham, 2027-01-01, "Hide the bar in Chat": no Run in it, only Cancel for a run the person started outside, until that ends. */
    @Test
    fun theChatHasNoRunBarButForARunFromOutside() {
        items = answered.take(1)
        busy = false
        show()
        rule.onNodeWithText(text(R.string.run)).assertDoesNotExist()
        rule.runOnIdle { busy = true }
        rule.waitForIdle()
        rule.onNodeWithText(text(R.string.cancel)).assertDoesNotExist()
        rule.runOnIdle { chatsRun = false }
        rule.waitForIdle()
        shoot("run-from-outside-w384")
        rule.onNodeWithText(text(R.string.cancel)).performClick()
        assertEquals(listOf("cancel"), said())
        rule.runOnIdle { busy = false }
        rule.waitForIdle()
        rule.onNodeWithText(text(R.string.cancel)).assertDoesNotExist()
        rule.onNodeWithText(text(R.string.run)).assertDoesNotExist()
    }
}
