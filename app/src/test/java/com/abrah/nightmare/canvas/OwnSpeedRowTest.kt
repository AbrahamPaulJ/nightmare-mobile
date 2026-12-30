package com.abrah.nightmare.canvas

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.BackendProcess
import com.abrah.nightmare.BatchParams
import com.abrah.nightmare.CustomModels
import com.abrah.nightmare.Graph
import com.abrah.nightmare.ModelCatalog
import com.abrah.nightmare.ModelSpec
import com.abrah.nightmare.NODE_TYPES
import com.abrah.nightmare.Node
import com.abrah.nightmare.PromptPrefix
import com.abrah.nightmare.R
import com.abrah.nightmare.SdSampler
import com.abrah.nightmare.Source
import com.abrah.nightmare.ui.ModelRow
import com.abrah.nightmare.ui.NightmareTheme
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** ⭐ The app's own speed-up under a MOSS import's LoRAs ([OwnSpeedRow]): what it says is what the next picture does. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h640dp-xxhdpi")
class OwnSpeedRowTest {
    @get:Rule(order = com.abrah.nightmare.FastIdle.OUTER)
    val fastIdle = com.abrah.nightmare.FastIdle()

    @get:Rule
    val rule = createComposeRule()

    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val speedUp = "moss_image_sft_8step_dmd_rank1_bf16.safetensors"
    private var params by mutableStateOf(emptyMap<String, String>())
    private var prompt by mutableStateOf("a cat")
    private var listed by mutableStateOf("")
    private var rows by mutableStateOf(emptyList<ModelRow>())
    private var busy by mutableStateOf(false)
    private val toggled = mutableListOf<String>()

    private fun spec(id: String): ModelSpec = ModelCatalog.byId(id)!!
    private fun row(s: ModelSpec) = ModelRow(spec = s, installed = true, selected = false)

    @Before fun anImport() {
        val root = ModelCatalog.root(app).apply { deleteRecursively() }
        File(root, "moss_image_turbo").mkdirs()
        File(File(root, "moss_image_turbo"), ModelCatalog.MOSS_LORA).writeText("x")
        val dir = File(root, "moody").apply { mkdirs() }
        File(dir, CustomModels.MOSS_MARK).writeText("")
        File(dir, CustomModels.DIT_GGUF).writeBytes(ByteArray(16))
        File(dir, CustomModels.PARTS_FROM_FILE).writeText("moss_image_turbo")
        CustomModels.scan(app)
        rows = listOf(row(spec("moody")), row(spec("moss_image_4step")))
        params = mapOf("model" to "moody", "cfg" to "1.0")
    }

    @After fun back() {
        ModelCatalog.root(app).deleteRecursively()
        BackendProcess.lorasDir(app).deleteRecursively()
        PromptPrefix.set(app, "moody", "")
        CustomModels.scan(app)
    }

    @Composable private fun Page() {
        val type = NODE_TYPES["moss.sample"]!!
        val node = Node("sample", "moss.sample", params = params, inputs = mapOf("prompt" to Source("prompt", "prompt")))
        val graph = Graph(listOf(Node("prompt", "core.prompt", params = mapOf("prompt" to prompt, BatchParams.keyFor(BatchParams.PROMPT) to listed)), node))
        CompositionLocalProvider(
            LocalSpeedSwitch provides SpeedSwitch(rows, busy) { toggled += it.id },
            LocalSpeedNode provides speedNodeOf(graph, node, type),
        ) {
            NightmareTheme(darkTheme = true) {
                Surface {
                    Column(Modifier.padding(12.dp)) {
                        LoraRow(type.widgets.first { it.name == SdSampler.LORAS }, params[SdSampler.LORAS].orEmpty(), why = null, onOpen = {})
                    }
                }
            }
        }
    }

    private fun says(id: Int?, vararg args: Any) {
        rule.waitForIdle()
        val all = listOf(app.getString(R.string.moss_speed_on, 8), app.getString(R.string.moss_speed_picked), app.getString(R.string.moss_speed_cfg))
        val want = id?.let { app.getString(it, *args) }
        assertEquals(listOfNotNull(want), all.filter { rule.onAllNodesWithText(it).fetchSemanticsNodes().isNotEmpty() })
    }

    @Test fun itSaysWhatTheNextPictureDoes() {
        rule.setContent { Page() }
        says(R.string.moss_speed_on, 8)
        params = params + (SdSampler.LORAS to "style.safetensors@0.8")
        says(R.string.moss_speed_on, 8)
        params = params + (SdSampler.LORAS to "$speedUp@1.0")
        says(R.string.moss_speed_picked)
        params = params + (SdSampler.LORAS to "$speedUp@0")
        says(R.string.moss_speed_on, 8)
        params = params + (SdSampler.LORAS to "") + ("cfg" to "3.5")
        says(R.string.moss_speed_cfg)
        // ⚠ A sweep with pictures of both kinds: neither sentence would be true.
        params = params + (BatchParams.keyFor("cfg") to "1, 3")
        says(null)
        params = params + (BatchParams.keyFor("cfg") to "2, 3")
        says(R.string.moss_speed_cfg)
    }

    /** ⚠ A run takes the LoRAs in the prompt and its prefix too, if they are on the phone. */
    @Test fun aSpeedUpInThePromptCountsAsPicked() {
        File(BackendProcess.lorasDir(app).apply { mkdirs() }, speedUp).writeText("x")
        prompt = "a cat, <lora:not_here_8step:1>"
        rule.setContent { Page() }
        says(R.string.moss_speed_on, 8)
        prompt = "a cat, <lora:${speedUp.removeSuffix(".safetensors")}:1>"
        says(R.string.moss_speed_picked)
    }

    /** ⚠ A list of prompts takes the place of the one in the box: that one is not drawn. */
    @Test fun aListOfPromptsIsReadPromptByPrompt() {
        File(BackendProcess.lorasDir(app).apply { mkdirs() }, speedUp).writeText("x")
        val tag = "<lora:${speedUp.removeSuffix(".safetensors")}:1>"
        prompt = "a cat, $tag"
        rule.setContent { Page() }
        says(R.string.moss_speed_picked)
        listed = listOf("a dog", "a fox").joinToString("\n")
        says(R.string.moss_speed_on, 8)
        listed = listOf("a dog, $tag", "a fox, $tag").joinToString("\n")
        says(R.string.moss_speed_picked)
        listed = listOf("a dog, $tag", "a fox").joinToString("\n")
        says(null)
    }

    @Test fun oneInThePrefixCountsToo() {
        File(BackendProcess.lorasDir(app).apply { mkdirs() }, speedUp).writeText("x")
        rule.setContent { Page() }
        says(R.string.moss_speed_on, 8)
        // ⚠ Typed while the page is open: the prompt's page may stand beside it.
        rule.runOnIdle { PromptPrefix.set(app, "moody", "<lora:$speedUp:1>") }
        says(R.string.moss_speed_picked)
    }

    /** ⭐ The switch is the ⋮ menu's: off it says nothing more, and a run locks it. */
    @Test fun theSwitchIsTheModelsOwn() {
        rule.setContent { Page() }
        val name = app.getString(R.string.mb_moss_speed)
        rule.onNodeWithText(name).assertIsDisplayed()
        rule.onAllNodes(hasText(name) and hasClickAction()).onFirst().performClick()
        rule.runOnIdle { assertEquals(listOf("moody"), toggled) }
        CustomModels.setMossSpeed(spec("moody").dir(app), false)
        CustomModels.scan(app)
        rows = listOf(row(spec("moody")))
        says(null)
        rule.onNodeWithText(name).assertIsDisplayed()
        busy = true
        rule.waitForIdle()
        rule.onAllNodes(hasText(name) and hasClickAction()).onFirst().assertIsNotEnabled()
    }

    @Test fun aBuiltInModeHasNoSuchRow() {
        params = mapOf("model" to "moss_image_4step", "cfg" to "1.0")
        rule.setContent { Page() }
        rule.onAllNodesWithText(app.getString(R.string.mb_moss_speed)).assertCountEquals(0)
        // ⚠ The control: the same page on the import.
        params = mapOf("model" to "moody", "cfg" to "1.0")
        rule.waitForIdle()
        rule.onAllNodesWithText(app.getString(R.string.mb_moss_speed)).assertCountEquals(1)
    }

    private fun draw(name: String) {
        params = params + (SdSampler.LORAS to "$speedUp@1.0")
        rule.setContent { Page() }
        rule.waitForIdle()
        rule.onRoot().captureRoboImage(com.abrah.nightmare.goldenPath(this, name))
    }

    @Test fun drawn() = draw("moss-import-speed-up")

    @Test @Config(qualifiers = "ru-w320dp-h640dp-xxhdpi") fun drawnInRussian() = draw("moss-import-speed-up-ru-w320")
}
