package com.abrah.nightmare.canvas

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.abrah.nightmare.DeviceProbe
import com.abrah.nightmare.ModelCatalog
import com.abrah.nightmare.RunOn
import com.abrah.nightmare.goldenPath
import com.abrah.nightmare.ui.NightmareTheme
import com.abrah.nightmare.drawGolden
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

internal val S25_CAPS = DeviceProbe.Caps(arch = 79, vtcmMb = 8, measured = true, soc = "SM8750", ramBytes = 11L shl 30)

/** The real bar ([RunBar]) with everything that is not looked at left out. */
@androidx.compose.runtime.Composable
internal fun TestBar(
    seeds: List<SeedState>, cards: RunCards? = null, busy: Boolean = false, graph: Boolean = false, sweeps: List<ArmedSweep> = emptyList(),
    onToggleSeed: (SeedState) -> Unit = {},
) = RunBar(
    state = CanvasState(defaultWorkflow()).withView(null), busy = busy, onRun = {}, onCancelRun = {}, onBatch = {}, onAdd = {}, onBack = {},
    onToggleZoomLock = {}, onTogglePanLock = {}, onSelectAll = {}, onDeleteSelected = {}, onClearSelection = {},
    seeds = seeds, onToggleSeed = onToggleSeed, armedSweeps = sweeps, graphControls = graph, cards = cards,
)

/** ⭐ The flat bar ([RunBar]) in every state of its row, on four phones and in the longest language. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h700dp-xxhdpi")
class RunBarCardsScreenshotTest {

    private val moss = ModelCatalog.byId("moss_image_4step")!!

    private fun shoot(name: String) = drawGolden(filePath = goldenPath(this, name)) {
        NightmareTheme(darkTheme = true) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val random = SeedState(null, nodeId = "a")
                val locked = random.copy(value = "1312268168")
                val int8 = RunCards(moss, "NPU INT8")
                TestBar(listOf(random), int8)
                TestBar(listOf(locked), int8)
                // ⭐ SD 1.5, SDXL, video, music: nothing to choose.
                TestBar(listOf(random), RunCards())
                // ⭐ Two samplers, and a picture's seed with its Fix pass's: one button.
                TestBar(listOf(random.copy(label = "a"), locked.copy(nodeId = "b", label = "b")), int8)
                TestBar(listOf(random), int8, sweeps = listOf(ArmedSweep("a", "seed", 4)))
                TestBar(listOf(locked), int8, busy = true)
                // ⭐ The Chat, and a flow that rolls no seed.
                TestBar(emptyList())
            }
        }
    }

    @Test fun at411() = shoot("run-bar-cards")

    @Test @Config(qualifiers = "w384dp-h760dp-xxhdpi") fun at384() = shoot("run-bar-cards-w384")

    @Test @Config(qualifiers = "ru-w384dp-h760dp-xxhdpi") fun inRussian() = shoot("run-bar-cards-ru")

    @Test @Config(qualifiers = "w360dp-h760dp-xxhdpi") fun at360() = shoot("run-bar-cards-w360")

    @Test @Config(qualifiers = "w320dp-h860dp-xxhdpi") fun at320() = shoot("run-bar-cards-w320")
}

/** ⭐ What the bar's card and its seeds open. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class RunBarCardsTest {

    @get:Rule(order = com.abrah.nightmare.FastIdle.OUTER) val fastIdle = com.abrah.nightmare.FastIdle()
    @get:Rule val rule = createComposeRule()

    @Test
    fun eachCardOpensItsPopup() {
        var picked: RunOn? = null
        val moss = ModelCatalog.byId("moss_image_4step")!!
        rule.setContent {
            NightmareTheme {
                RunBarCards(RunCards(moss, "NPU INT8", onRunOn = { _, on -> picked = on }))
            }
        }
        rule.onNodeWithText("NPU INT8").performClick()
        rule.onNodeWithText("Run ${moss.label} on").assertIsDisplayed()
        rule.onNodeWithText("CPU").performClick()
        assertEquals(RunOn.CPU, picked)
        rule.onNodeWithText("Run ${moss.label} on").assertDoesNotExist()
    }

    /** ⚠ As on the Models page, no Run on change while the app works. */
    @Test
    fun theModeCannotBeChangedMidRun() {
        val moss = ModelCatalog.byId("moss_image_4step")!!
        rule.setContent { NightmareTheme { RunBarCards(RunCards(moss, "NPU INT8", canChoose = false)) } }
        rule.onNodeWithText("NPU INT8").performClick()
        rule.onNodeWithText("Run ${moss.label} on").assertDoesNotExist()
    }

    private val seeds = listOf(SeedState(null, nodeId = "a", label = "a"), SeedState("7", nodeId = "b", label = "b"))

    /** ⭐ Several seeds are one button on the bar; each has its own lock in the list it opens. */
    @Test
    fun severalSeedsAreAList() {
        var toggled = ""
        rule.setContent { NightmareTheme { TestBar(seeds, onToggleSeed = { toggled = it.nodeId }) } }
        rule.onNodeWithText("b · seed: 7").assertDoesNotExist()
        rule.onNodeWithText("Seeds").performClick()
        rule.onNodeWithText("b · seed: 7").assertIsDisplayed()
        rule.onNodeWithContentDescription("Release the seed", substring = true).performClick()
        assertEquals("b", toggled)
    }

    private fun barHeight(): Float {
        rule.setContent { NightmareTheme { androidx.compose.foundation.layout.Box(Modifier.testTag("bar")) { TestBar(listOf(seeds[1].copy(label = null)), RunCards(ModelCatalog.byId("moss_image_4step")!!, "NPU INT8")) } } }
        return rule.onNodeWithTag("bar").getBoundsInRoot().let { it.bottom - it.top }.value
    }

    /** ⭐ (the user, 2026-12-30: "make bottom bar shorter") 56dp upright and 44 sideways, and 12 for the phone's own safe edge under it. */
    @Test @Config(qualifiers = "w384dp-h832dp-xxhdpi")
    fun theBarIsFlatUpright() = assertEquals(56f + 12f, barHeight(), 0.5f)

    @Test @Config(qualifiers = "w832dp-h384dp-land-xxhdpi")
    fun theBarIsFlatterSideways() = assertEquals(44f + 12f, barHeight(), 0.5f)
}
