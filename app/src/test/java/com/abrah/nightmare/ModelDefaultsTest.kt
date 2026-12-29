package com.abrah.nightmare

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.canvas.NodeInspectorBody
import com.abrah.nightmare.canvas.RECIPES
import com.abrah.nightmare.ui.NightmareTheme
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** ⭐ "Save as this model's defaults" (the user, 2026-12-30): an import opens on what the person saved for it; a built-in has no such button. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class ModelDefaultsTest {
    @get:Rule(order = FastIdle.OUTER)
    val fastIdle = FastIdle()

    @get:Rule
    val rule = createComposeRule()

    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val wasOpen = Prefs.samplingOpen

    @Before fun open() = Prefs.setSamplingOpen(app, true)

    private val made = mutableListOf<HarnessViewModel>()
    private val wereInstalled = ModelCatalog.installedIds

    private fun viewModel() = HarnessViewModel(app).also { made += it }

    /** ⚠ The list of models and what is installed are the app's, not a test's: left behind, the next test's flow opens on "mine". */
    @After fun close() {
        Prefs.setSamplingOpen(app, wasOpen)
        made.forEach { it.viewModelScope.cancel() }
        ModelCatalog.root(app).deleteRecursively()
        CustomModels.scan(app)
        ModelCatalog.installedIds = wereInstalled
    }

    private fun until(what: String, done: () -> Boolean) {
        for (i in 0 until 1000) {
            shadowOf(android.os.Looper.getMainLooper()).idle()
            if (done()) return
            Thread.sleep(10)
        }
        throw AssertionError("never: $what")
    }

    private fun HarnessViewModel.set(node: String, name: String, value: String) = editCanvas { it.setParam(node, name, value) }

    private fun onDisk(name: String) = File(ModelCatalog.root(app), name).apply {
        mkdirs()
        for (f in ModelCatalog.SD15_REQUIRED) File(this, f).writeText("x")
    }

    @Test
    fun whatIsSavedIsWhatChoosingTheModelOffers() {
        val dir = onDisk("mine")
        onDisk("other")
        val vm = viewModel()
        vm.refreshModels()
        until("the imports are listed") { vm.modelRows.count { it.canRename } == 2 }
        vm.openWorkflow(RECIPES.first { it.id == "txt2img" }.build())
        val node = vm.canvas.workflow.graph.nodes.single { it.type in IMAGE_SAMPLER_TYPES }
        val words = node.inputs.getValue("prompt").node

        // A built-in has nothing to save into.
        vm.set(node.id, "model", ModelCatalog.all.first { it.family == Family.SD15 && !it.isCustom }.id)
        assertNull(vm.defaultsSaver(node.id))
        assertNull("nor has a node that makes no picture", vm.defaultsSaver(words))

        fun save(steps: String, prompt: String) {
            vm.set(node.id, "model", "mine")
            for ((k, v) in mapOf("steps" to steps, "cfg" to "3.5", "scheduler" to "euler")) vm.set(node.id, k, v)
            vm.set(words, "prompt", prompt)
            vm.set(words, "negative", "mist")
            org.robolectric.shadows.ShadowToast.reset()
            vm.defaultsSaver(node.id)!!()
            until("it says so") { org.robolectric.shadows.ShadowToast.getTextOfLatestToast() != null }
            assertEquals(app.getString(R.string.model_defaults_saved), org.robolectric.shadows.ShadowToast.getTextOfLatestToast())
            // ⚠ At once, not when the Models page has read the disk again: this is the list the Switch window reads.
            val now = ModelCatalog.byId("mine")!!
            assertEquals(listOf(steps, prompt, "mist"), listOf("${now.steps}", now.prompt, now.negative))
        }
        save("13", "a harbour")
        save("17", "a red harbour")

        // From another model, the window offers them; that other import is as it was.
        val other = ModelCatalog.byId("other")!!
        assertEquals("" to 20, other.prompt to other.steps)
        vm.set(node.id, "model", "other")
        vm.set(node.id, "steps", "20")
        vm.set(words, "prompt", "something else")
        vm.setNodeModel(node.id, "mine")
        val offered = vm.pendingSwap!!
        assertEquals("17 steps, cfg 3.5, euler", offered.recipe)
        assertEquals("a red harbour" to "mist", offered.prompt to offered.negative)
        assertEquals("its name and files are left alone", "mine", CustomModels.scan(app).single { it.id == dir.name }.label)
    }

    /** ⚠ The page he is on says it: the Models page's own error line is not there. */
    @Test
    fun aSaveThatFailsSaysSoAndChangesNothing() {
        val dir = onDisk("mine")
        val vm = viewModel()
        vm.refreshModels()
        until("the import is listed") { vm.modelRows.any { it.canRename } }
        vm.openWorkflow(RECIPES.first { it.id == "txt2img" }.build())
        val node = vm.canvas.workflow.graph.nodes.single { it.type in IMAGE_SAMPLER_TYPES }
        vm.set(node.id, "model", "mine")
        val save = vm.defaultsSaver(node.id)!!
        // A folder of that name: it is there, and no text comes out of it.
        val unreadable = File(dir, "config.json").apply { delete(); mkdirs(); File(this, "x").writeText("x") }
        org.robolectric.shadows.ShadowToast.reset()
        save()
        until("it says something") { org.robolectric.shadows.ShadowToast.getTextOfLatestToast() != null }
        val said = org.robolectric.shadows.ShadowToast.getTextOfLatestToast()
        assertEquals(app.getString(R.string.save_failed, "").trim(), said.take(app.getString(R.string.save_failed, "").trim().length))
        assertEquals(listOf("x"), unreadable.list()!!.toList())
    }

    private var saved = 0

    private fun page(import: Boolean) = rule.setContent {
        NightmareTheme(darkTheme = true) {
            androidx.compose.material3.Surface {
                NodeInspectorBody(
                    nodeId = "gen", node = Node("gen", SdSampler.MOSS.name, params = mapOf("model" to "mine", "seed" to "7", "steps" to "12")), type = SdSampler.MOSS,
                    onSetParam = { _, _, _ -> }, onDelete = {}, onReset = {},
                    defaultsSaver = { if (import) ({ saved++ }) else null },
                )
            }
        }
    }

    @Test
    fun theButtonIsInTheOpenFoldOfAnImport() {
        page(import = true)
        rule.onNodeWithText(app.getString(R.string.model_defaults_save)).performScrollTo().performClick()
        assertEquals(1, saved)
        rule.onRoot().captureRoboImage(goldenPath(this, "model-defaults-button"))
    }

    @Test
    fun aBuiltInHasNoButton() {
        page(import = false)
        rule.onAllNodesWithText(app.getString(R.string.model_defaults_save)).assertCountEquals(0)
    }

    @Test
    fun aClosedFoldHidesIt() {
        Prefs.setSamplingOpen(app, false)
        page(import = true)
        rule.onAllNodesWithText(app.getString(R.string.model_defaults_save)).assertCountEquals(0)
    }
}
