package com.abrah.nightmare.canvas

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.abrah.nightmare.ModelCatalog
import com.abrah.nightmare.MossModes
import com.abrah.nightmare.R
import com.abrah.nightmare.RunOn
import com.abrah.nightmare.goldenPath
import com.abrah.nightmare.ui.LibraryScreen
import com.abrah.nightmare.ui.LibraryTab
import com.abrah.nightmare.ui.ModeChange
import com.abrah.nightmare.ui.ModeContent
import com.abrah.nightmare.ui.ModelRow
import com.abrah.nightmare.ui.ModelsScreen
import com.abrah.nightmare.ui.NightmareTheme
import com.abrah.nightmare.ui.PANEL_PAD
import com.abrah.nightmare.ui.PanelCard
import com.abrah.nightmare.ui.Radius
import com.abrah.nightmare.ui.SCREEN_GUTTER
import com.abrah.nightmare.ui.StepMode
import com.abrah.nightmare.ui.StudioOutlinedButton
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** ⭐ A model with modes: the card right of the seed, its window's two tabs, and the line after a change. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h900dp-xxhdpi")
class StepModesScreenshotTest {
    private val sft = ModelCatalog.byId("moss_image")!!
    private val four = ModelCatalog.byId(MossModes.FOUR)!!
    private fun bytes(vararg names: String) = sft.files.filter { it.name in names }.sumOf { it.bytes }

    @Before fun elite() = com.abrah.nightmare.DeviceProbe.measuredForTest(S25_CAPS)
    @After fun back() = com.abrah.nightmare.DeviceProbe.measuredForTest(null)

    /** [eight], [fast]: what each still has to download. */
    @Composable
    private fun modes(eight: Long = 0, fast: Long = 0, coming: Float? = null) = com.abrah.nightmare.ui.stepModes(listOf(
        MossModes.State(MossModes.FOUR, MossModes.Kind.FOUR, 0L, null, false),
        MossModes.State(MossModes.SIX, MossModes.Kind.SIX, eight, coming, false),
        // ⭐ Where the parts are missing the phone has the older weights: Full needs the newer.
        MossModes.State(MossModes.FULL, MossModes.Kind.FULL, if (eight > 0) ModelCatalog.MOSS_SFT_DIT.bytes else 0L, null, false),
        MossModes.State(MossModes.FAST, MossModes.Kind.FAST, fast, null, coming != null),
    ))

    private fun bar(name: String, dark: Boolean = true) = captureRoboImage(filePath = goldenPath(this, name)) {
        NightmareTheme(darkTheme = dark) { Surface {
            Column(Modifier.padding(SCREEN_GUTTER), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val random = SeedState(null, nodeId = "a"); val locked = random.copy(value = "1312268168")
                val ram = "RAM 2.8 / 11.6 GB free · CPU 40° GPU 40° NPU 38° · Battery 31°"
                val card = RunCards(S25_CAPS, four, "NPU INT8", modes = modes(), modesOf = "MOSS-Image SFT", steps = 4)
                for ((seed, cards, r) in listOf(
                    Triple(random, card, null), Triple(locked, card, null), Triple(random, card, ram),
                    Triple(random, card.copy(steps = 6, changed = ModeChange(4 to 6, 1.0 to 1.0)), null),
                    Triple(locked, card.copy(steps = 6, changed = ModeChange(4 to 6, 1.0 to 1.0)), ram),
                    // A model with one way to run: as before.
                    Triple(random, RunCards(S25_CAPS, ModelCatalog.byId("z_image_turbo"), "NPU INT8"), null),
                )) PanelCard(Modifier.fillMaxWidth()) { Column(Modifier.padding(PANEL_PAD)) { SeedChipRow(listOf(seed), {}, emptyList(), {}, r, cards) } }
            }
        } }
    }

    @Test fun barAt412() = bar("modes-bar")
    @Test fun barAt412Light() = bar("modes-bar-light", dark = false)
    @Test @Config(qualifiers = "w360dp-h900dp-xxhdpi") fun barAt360() = bar("modes-bar-w360")
    @Test @Config(qualifiers = "w320dp-h1000dp-xxhdpi") fun barAt320() = bar("modes-bar-w320")

    /** The window as [com.abrah.nightmare.ui.ModeDialog] has it, drawn in place: Roborazzi cannot reach a dialog. */
    private fun window(name: String, tab: Int, dark: Boolean, eight: Long = 0, fast: Long = 0, coming: Float? = null) = captureRoboImage(filePath = goldenPath(this, name)) {
        NightmareTheme(darkTheme = dark) { Surface {
            Surface(Modifier.padding(16.dp), shape = RoundedCornerShape(Radius.sheet), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text("MOSS-Image SFT", style = MaterialTheme.typography.headlineSmall)
                    ModeContent(four, S25_CAPS, RunOn.AUTO, false, modes(eight, fast, coming), four.id, tab, {}, {}, {}, {}, {})
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) { StudioOutlinedButton(onClick = {}) { Text(stringResource(R.string.cancel)) } }
                }
            }
        } }
    }

    /** Steps and CFG were set by hand before the change. */
    private fun ask(name: String, dark: Boolean) = captureRoboImage(filePath = goldenPath(this, name)) {
        NightmareTheme(darkTheme = dark) { Surface {
            Surface(Modifier.padding(16.dp), shape = RoundedCornerShape(Radius.sheet), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text(stringResource(R.string.mode_ask_title, stringResource(R.string.mode_8_steps)), style = MaterialTheme.typography.headlineSmall)
                    com.abrah.nightmare.ui.ModeAskContent(ModeChange(5 to 6, 1.5 to 1.0), {}, {}, {})
                }
            }
        } }
    }
    @Test fun askDark() = ask("modes-ask", true)
    @Test fun askLight() = ask("modes-ask-light", false)

    @Test fun steps() = window("modes-steps", 0, true)
    @Test fun stepsLight() = window("modes-steps-light", 0, false)
    @Test fun runOn() = window("modes-run-on", 1, true)
    @Test fun runOnLight() = window("modes-run-on-light", 1, false)

    /** ⭐ Only 4 steps is here: 6 to 8 needs its LoRA, Fast a file of its own. */
    @Test fun partsMissing() = window("modes-missing", 0, true, eight = bytes(ModelCatalog.MOSS_SFT_LORA), fast = bytes("dit.gguf"))
    @Test fun partsMissingLight() = window("modes-missing-light", 0, false, eight = bytes(ModelCatalog.MOSS_SFT_LORA), fast = bytes("dit.gguf"))
    @Test @Config(qualifiers = "w320dp-h1000dp-xxhdpi") fun partsMissingAt320() = window("modes-missing-w320", 0, true, eight = bytes(ModelCatalog.MOSS_SFT_LORA), fast = bytes("dit.gguf"))

    /** ⭐ One is coming and one waits behind it. */
    @Test fun downloading() = window("modes-downloading", 0, true, eight = bytes(ModelCatalog.MOSS_SFT_LORA), fast = bytes("dit.gguf"), coming = 0.42f)
    @Test @Config(qualifiers = "ru-w360dp-h1000dp-xxhdpi") fun missingInRussian() = window("modes-missing-ru", 0, true, eight = bytes(ModelCatalog.MOSS_SFT_LORA), fast = bytes("dit.gguf"))
    @Test @Config(qualifiers = "ja-w360dp-h1000dp-xxhdpi") fun missingInJapanese() = window("modes-missing-ja", 0, true, eight = bytes(ModelCatalog.MOSS_SFT_LORA), fast = bytes("dit.gguf"))
    @Test @Config(qualifiers = "ru-w412dp-h900dp-xxhdpi") fun barInRussian() = bar("modes-bar-ru")

    private fun models(name: String, dark: Boolean, rows: List<ModelRow>) = captureRoboImage(filePath = goldenPath(this, name)) {
        NightmareTheme(darkTheme = dark) { Surface {
            LibraryScreen(tab = LibraryTab.MODELS, onTab = {}, models = {
                ModelsScreen(rows = rows, busy = false, error = null, onInstall = {}, onCancel = {}, onDelete = {}, onSelect = {})
            }, flows = {})
        } }
    }
    private fun row(id: String, here: Boolean = false, size: Long = 0) = ModelCatalog.byId(id)!!.let { s ->
        ModelRow(spec = s, build = s.builds.first(), installed = here, selected = here, onDisk = size)
    }
    /** An 8 Elite with 4 steps and Fast installed: one card for the model. */
    private val rows get() = MossModes.oneCard(listOf(
        row(four.id, here = true, size = four.files.sumOf { it.bytes }), row(MossModes.FAST, here = true, size = bytes("dit.gguf")), row(MossModes.SIX), row("moss_image_base"),
    ), S25_CAPS)

    @Test @Config(qualifiers = "w412dp-h1300dp-xxhdpi") fun modelsPage() = models("modes-models", true, rows)
    /** ⭐ The older weights are here: the card offers the newer ones. */
    @Test @Config(qualifiers = "w360dp-h1300dp-xxhdpi") fun modelsPageUpdate() = models("modes-models-update", true, MossModes.oneCard(listOf(
        row(four.id, here = true, size = four.builds[1].bytes).copy(updateBytes = ModelCatalog.MOSS_SFT_DIT.bytes), row(MossModes.SIX), row("moss_image_base"),
    ), S25_CAPS))
    @Test @Config(qualifiers = "w412dp-h1300dp-xxhdpi") fun modelsPageLight() = models("modes-models-light", false, rows)
}
