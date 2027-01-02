package com.abrah.nightmare

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.canvas.LoraRow
import com.abrah.nightmare.canvas.missingText
import com.abrah.nightmare.ui.LibraryScreen
import com.abrah.nightmare.ui.LibraryTab
import com.abrah.nightmare.ui.ModelRow
import com.abrah.nightmare.ui.ModelsScreen
import com.abrah.nightmare.ui.NightmareTheme
import com.abrah.nightmare.ui.cardLine
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.util.ReflectionHelpers

/** ⭐ What a person without a Snapdragon sees of Anima on the GPU ([GpuSteps]). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class GpuStepsScreenshotTest {
    @get:Rule(order = FastIdle.OUTER) val fastIdle = FastIdle()
    @get:Rule val rule = createComposeRule()
    private val ctx: android.content.Context = ApplicationProvider.getApplicationContext()
    private val caps get() = DeviceProbe.caps().copy(ramBytes = 11L shl 30)

    private fun chip(maker: String, soc: String) {
        ReflectionHelpers.setStaticField(android.os.Build::class.java, "SOC_MANUFACTURER", maker)
        ReflectionHelpers.setStaticField(android.os.Build::class.java, "SOC_MODEL", soc)
        ctx.getSharedPreferences("device_probe", android.content.Context.MODE_PRIVATE).edit().clear().commit()
        DeviceProbe.measuredForTest(null)
        DeviceProbe.loadHmxVerdict(ctx)
    }

    @Before fun on() { chip("Google", "Tensor G4"); CpuFeatures.i8mmForTest = true; GpuSteps.ready = true; GpuSteps.verdictForTest(GpuSteps.Verdict.UNKNOWN) }
    @After fun off() { DitGpu.openClForTest = null; GpuSteps.engineKnows = DitEngine.GPU_KNOWS_STEPS; CpuFeatures.v82ForTest = null; GpuSteps.ready = GpuSteps.ON; GpuSteps.verdictForTest(GpuSteps.Verdict.UNKNOWN); CpuFeatures.i8mmForTest = null; chip("", "") }

    /** ⚠ The bar of a running test never rests, so the clock is stopped for every picture. What must be on it is asked too: an empty one passes no check. */
    private fun shoot(name: String, shows: String, open: String? = null, content: @androidx.compose.runtime.Composable () -> Unit) {
        rule.mainClock.autoAdvance = false
        // ⚠ As the app hands it over: without it no notice has its share icon.
        rule.setContent { androidx.compose.runtime.CompositionLocalProvider(com.abrah.nightmare.ui.LocalErrorReport provides { "log" }) { content() } }
        rule.mainClock.advanceTimeBy(600)
        open?.let { rule.onNodeWithText(it).performClick(); rule.mainClock.advanceTimeBy(600) }
        assertTrue(shows, rule.onAllNodesWithText(shows, substring = true).fetchSemanticsNodes().isNotEmpty())
        rule.onRoot().captureRoboImage(goldenPath(this, name))
    }

    @androidx.compose.runtime.Composable
    private fun Page(error: String? = null, progress: ModelInstaller.Progress? = null) {
            NightmareTheme(darkTheme = true) {
                LibraryScreen(tab = LibraryTab.MODELS, onTab = {}, flows = {}, models = {
                    ModelsScreen(
                        rows = GpuSteps.IDS.sorted().map { ModelCatalog.byId(it)!! }.map { s ->
                            ModelRow(s, s.buildFor(caps), false, false, progress = progress.takeIf { _ -> s.id.endsWith("1") }, needsRam = s.ramNeeded(caps))
                        },
                        busy = progress != null, error = error, onInstall = {}, onCancel = {}, onDelete = {}, onSelect = {},
                    )
                })
            }
        }

    @Test fun theCard() = shoot("gpu-steps-card", ctx.getString(R.string.experimental_on, DeviceProbe.chipName(caps.soc))) { Page() }

    @Test fun theTestBeforeTheDownload() =
        shoot("gpu-steps-testing", ctx.getString(R.string.phase_testing_gpu)) { Page(progress = ModelInstaller.Progress(GpuSteps.TESTING, 0, 0)) }

    @Test fun noDriver() = ctx.getString(GpuSteps.whyNot(GpuSteps.Verdict.DRIVER)).let { shoot("gpu-steps-driver", it) { Page(it) } }.also { shareIcon() }

    private fun shareIcon() = assertTrue(rule.onAllNodesWithContentDescription(ctx.getString(R.string.err_details)).fetchSemanticsNodes().isNotEmpty())

    @Test fun wrongAnswers() {
        GpuSteps.verdictForTest(GpuSteps.Verdict.WRONG)
        val s = ModelCatalog.byId("anima_turbo_1_1")!!
        assertEquals(R.string.gpu_steps_wrong, cardLine(ModelRow(s, s.buildFor(caps), false, false), caps)!!.res)
        ctx.getString(GpuSteps.whyNot()).let { said ->
            shoot("gpu-steps-wrong", said, open = ctx.getString(R.string.mb_section_unsupported, 2)) { Page(said) }
            assertEquals("the notice and both cards", 3, rule.onAllNodesWithText(said, substring = true).fetchSemanticsNodes().size)
        }
        shareIcon()
    }

    /** ⭐ A Snapdragon 888: what it takes before the download, and the GPU's files offered beside a copy that is there. */
    @Test fun anOlderSnapdragon() {
        chip("QTI", "SM8350"); DitGpu.openClForTest = true; GpuSteps.engineKnows = true; CpuFeatures.i8mmForTest = false; CpuFeatures.v82ForTest = true
        val s = GpuSteps.IDS.sorted().map { ModelCatalog.byId(it)!! }
        val rows = listOf(ModelRow(s[0], s[0].buildFor(caps), false, false), ModelRow(s[1], s[1].buildFor(caps), true, false, updateBytes = GpuSteps.Stub.BYTES))
        assertEquals(R.string.gpu_part_card, cardLine(rows[0], caps)!!.res)
        shoot("gpu-steps-older", ctx.getString(R.string.gpu_part_offer, com.abrah.nightmare.ui.addonSize(GpuSteps.Stub.BYTES), com.abrah.nightmare.ui.addonSize(GpuSteps.BESIDE_BYTES))) {
            NightmareTheme(darkTheme = true) {
                LibraryScreen(tab = LibraryTab.MODELS, onTab = {}, flows = {}, models = {
                    ModelsScreen(rows = rows, busy = false, error = null, onInstall = {}, onCancel = {}, onDelete = {}, onSelect = {})
                })
            }
        }
    }

    @Test fun theLockedLora() = shoot("gpu-steps-lora", ctx.getString(R.string.gpu_steps_no_lora)) {
        NightmareTheme(darkTheme = true) {
            Surface {
                Column(Modifier.padding(12.dp)) {
                    LoraRow(
                        NODE_TYPES["animadit.sample"]!!.widgets.first { it.name == SdSampler.LORAS }, "",
                        why = missingText(ModelCatalog.byId("anima_turbo_1_1"), ModelFeatures.LORA), onOpen = {},
                    )
                }
            }
        }
    }
}
