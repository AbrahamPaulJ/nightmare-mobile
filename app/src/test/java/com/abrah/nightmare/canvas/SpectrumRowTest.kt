package com.abrah.nightmare.canvas

import android.content.Context
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.BackendProcess
import com.abrah.nightmare.BatchParams
import com.abrah.nightmare.FastIdle
import com.abrah.nightmare.Family
import com.abrah.nightmare.ModelCatalog
import com.abrah.nightmare.NODE_TYPES
import com.abrah.nightmare.Node
import com.abrah.nightmare.R
import com.abrah.nightmare.SdSampler
import com.abrah.nightmare.goldenPath
import com.abrah.nightmare.ui.NightmareTheme
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** ⭐ GitHub #249: "Predict some steps" stands under the Steps knob, for the models it reaches, with the settings' own state. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xhdpi")
class SpectrumRowTest {
    @get:Rule(order = FastIdle.OUTER) val fastIdle = FastIdle()
    @get:Rule val rule = createComposeRule()

    private val ctx get() = ApplicationProvider.getApplicationContext<Context>()
    private val label get() = ctx.getString(R.string.steps_predict)
    private val few get() = ctx.getString(R.string.steps_predict_few)
    private var node by mutableStateOf(Node("s", SdSampler.ANIMA_DIT.name))
    private var on by mutableStateOf(false)
    private val asked = mutableListOf<Boolean>()

    private fun model(family: Family) = ModelCatalog.builtIn.first { it.family == family }.id
    private fun anima(vararg p: Pair<String, String>) = Node("s", SdSampler.ANIMA_DIT.name, params = mapOf("model" to model(Family.ANIMA_DIT)) + p)
    private fun count(text: String): Int { rule.waitForIdle(); return rule.onAllNodesWithText(text).fetchSemanticsNodes().size }

    private fun page() = rule.setContent {
        NightmareTheme(darkTheme = true) {
            CompositionLocalProvider(LocalSpectrum provides SpectrumSwitch(on) { asked += it; on = it }) {
                Surface {
                    NodeInspectorBody(nodeId = "s", node = node, type = NODE_TYPES[node.type], onSetParam = { _, k, v -> node = node.copy(params = node.params + (k to v)) }, onDelete = {}, canSweep = true)
                }
            }
        }
    }

    @Test fun itTurnsTheSettingAndSaysWhenItDoesNothing() {
        node = anima("steps" to "12")
        page()
        assertEquals(1, count(label))
        assertEquals(0, count(few))
        rule.onNodeWithText(label).performScrollTo()
        rule.onNode(androidx.compose.ui.test.isToggleable()).performClick()
        rule.waitForIdle()
        assertEquals(listOf(true), asked)
        node = anima("steps" to "${SPECTRUM_MIN_STEPS - 1}")
        assertEquals(1, count(few))
        node = anima("steps" to "$SPECTRUM_MIN_STEPS")
        assertEquals(0, count(few))
        // ⭐ A sweep of the steps: it does something as soon as one of them is long enough.
        node = anima("steps" to "4", BatchParams.keyFor("steps") to "4, 6")
        assertEquals(1, count(label)); assertEquals(1, count(few))
        node = anima("steps" to "4", BatchParams.keyFor("steps") to "4, 12")
        assertEquals(1, count(label)); assertEquals(0, count(few))
    }

    /** ⭐ From a picture at a low denoise the engine draws fewer steps than the knob says. */
    @Test fun aPictureToStartFromCounts() {
        assertEquals(listOf(12, 12, 8, 7, 1, 8, 1), listOf(12 to 1.0, 12 to 0.99, 10 to 0.7, 12 to 0.5, 12 to 0.0, 8 to 0.95, 1 to 0.5).map { (s, d) -> stepsDrawn(s, d) })
        fun from(denoise: String, vararg p: Pair<String, String>) = anima("steps" to "12", "denoise" to denoise, *p).copy(inputs = mapOf("image" to com.abrah.nightmare.Source("p")))
        node = from("0.5")
        page()
        assertEquals("7 steps drawn", 1, count(few))
        node = from("0.6")
        assertEquals("8 steps drawn", 0, count(few))
        node = from("0.5", BatchParams.keyFor("denoise") to "0.4, 0.8")
        assertEquals("one of the sweep is long enough", 0, count(few))
        node = anima("steps" to "12", "denoise" to "0.5")
        assertEquals("no picture", 0, count(few))
    }

    /** ⚠ The GPU's own program predicts no step ([com.abrah.nightmare.GpuSteps]), so the row is not there either. */
    @Test fun notOnTheGpusOwnProgram() {
        com.abrah.nightmare.CpuFeatures.i8mmForTest = true
        com.abrah.nightmare.GpuSteps.ready = true
        com.abrah.nightmare.GpuSteps.forced = true
        try {
            node = anima("steps" to "12", "model" to "anima_turbo_1_1")
            page()
            assertEquals("Anima on the GPU", 0, count(label))
            com.abrah.nightmare.GpuSteps.forced = false
            node = anima("steps" to "14", "model" to "anima_turbo_1_1")
            assertEquals("a phone with its own way", 1, count(label))
        } finally {
            com.abrah.nightmare.GpuSteps.ready = com.abrah.nightmare.GpuSteps.ON
            com.abrah.nightmare.GpuSteps.forced = false
            com.abrah.nightmare.CpuFeatures.i8mmForTest = null
        }
    }

    /** ⚠ An 8 Gen 1's own runner never gets the switch, so it is not there; where our engine draws, it is. */
    @Test fun notOnTheEightGen1Route() {
        com.abrah.nightmare.Prefs.hexAnimaForce = true
        try {
            node = anima("steps" to "12")
            page()
            assertEquals("Anima on the route", 0, count(label))
            val moss = Node("s", SdSampler.MOSS.name, params = mapOf("model" to com.abrah.nightmare.HexAnima.MOSS_ID))
            node = moss
            assertEquals("MOSS on the route", 0, count(label))
            node = moss.copy(inputs = mapOf("image" to com.abrah.nightmare.Source("p")))
            assertEquals("MOSS from a picture leaves it", 1, count(label))
            com.abrah.nightmare.Prefs.v69Npu = false
            node = anima("steps" to "14")
            assertEquals("the route switched off", 1, count(label))
        } finally {
            com.abrah.nightmare.Prefs.hexAnimaForce = false
            com.abrah.nightmare.Prefs.v69Npu = true
        }
    }

    @Test fun onlyTheModelsItReaches() {
        page()
        var others = 0
        for ((type, t) in NODE_TYPES) {
            val family = (t as? SdSampler)?.family ?: continue
            val id = ModelCatalog.builtIn.firstOrNull { it.family == family }?.id ?: continue
            node = Node("s", type, params = mapOf("model" to id))
            val want = if (family in BackendProcess.SPECTRUM_FAMILIES) 1 else 0
            assertEquals("$type, $id", want, count(label))
            if (want == 0) others++
        }
        assertTrue("the control: others are there", others > 3)
    }

    @Test fun asItLooks() {
        node = anima("steps" to "6")
        page()
        rule.onNodeWithText(label).performScrollTo()
        rule.waitForIdle()
        rule.onRoot().captureRoboImage(goldenPath(this, "steps-predict"))
    }
}
