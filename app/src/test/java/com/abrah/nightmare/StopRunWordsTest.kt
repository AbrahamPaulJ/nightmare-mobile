package com.abrah.nightmare

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.canvas.RECIPES
import com.abrah.nightmare.canvas.StopRunDialog
import com.abrah.nightmare.canvas.formatMs
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** ⭐ "Stop this run?" said that Run again carries on. With a random seed, the usual state, everything is made anew. */
@RunWith(RobolectricTestRunner::class)
class StopRunWordsTest {
    @get:Rule(order = FastIdle.OUTER)
    val fastIdle = FastIdle()

    @get:Rule val rule = createComposeRule()
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()

    @Test
    fun aRandomSeedIsNotCarriedOnFrom() {
        val ops = HarnessOps(app, object : HarnessOps.Sink { override fun say(text: String, bad: Boolean) = Unit })
        val g = RECIPES.first { it.id == "txt2img" }.build().graph
        val sampler = g.nodes.first { it.type in IMAGE_SAMPLER_TYPES }.id
        assertTrue(ops.rollsSeeds(g.withParams(sampler, mapOf("seed" to "0"))))
        assertFalse(ops.rollsSeeds(g.withParams(sampler, mapOf("seed" to "4711"))))
    }

    /** ⚠ What joins the seeds to the question needs a run: read from the source. */
    @Test
    fun theQuestionIsAskedOfTheRunUnderWay() {
        val main = java.io.File("src/main/java/com/abrah/nightmare")
        assertTrue("nextRunCarriesOn = !ops.rollsSeeds(ran.graph)" in main.resolve("HarnessViewModel.kt").readText())
        assertTrue("carriesOn = vm.nextRunCarriesOn" in main.resolve("MainActivity.kt").readText())
    }

    @Test
    fun theQuestionSaysWhatIsLost() {
        rule.setContent { StopRunDialog(180_000, carriesOn = false, onStop = {}, onKeep = {}) }
        rule.onNodeWithText(app.getString(R.string.stop_run_body_lost, formatMs(180_000))).assertExists()
    }

    @Test
    fun andThatItCarriesOnWhereItDoes() {
        rule.setContent { StopRunDialog(180_000, carriesOn = true, onStop = {}, onKeep = {}) }
        rule.onNodeWithText(app.getString(R.string.stop_run_body, formatMs(180_000))).assertExists()
    }
}
