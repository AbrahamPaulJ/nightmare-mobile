package com.abrah.nightmare.canvas

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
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
                Surface { Column(Modifier.verticalScroll(rememberScrollState())) {
                    NodeInspectorBody(nodeId = "s", node = node, type = NODE_TYPES[node.type], onSetParam = { _, k, v -> node = node.copy(params = node.params + (k to v)) }, onDelete = {}, canSweep = true)
                } }
            }
        }
    }

    @Test fun itTurnsTheSettingAndSaysWhenItDoesNothing() {
        node = anima("steps" to "12")
        page()
        assertEquals(1, count(label))
        assertEquals(0, count(few))
        rule.onNodeWithText(label).performScrollTo().performClick()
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
