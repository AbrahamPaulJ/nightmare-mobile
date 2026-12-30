package com.abrah.nightmare

import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.canvas.CanvasState
import com.abrah.nightmare.canvas.RECIPES
import com.abrah.nightmare.canvas.toJson
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper

/**
 * ⭐ GitHub #114 for the two ways into a saved flow it missed: an imported flow file (it is saved as it comes in) and
 * a saved flow opened by Send to. Both showed their name until Android closed the app in the background; the canvas
 * then came back as "unsaved flow", and Save offered a new name for a flow that already has one.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SavedFlowNameAfterRestartTest {

    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()

    private fun until(what: String, done: () -> Boolean) {
        val end = System.nanoTime() + 15_000_000_000L
        while (!done()) {
            assertTrue("never: $what", System.nanoTime() < end)
            ShadowLooper.idleMainLooper(50, java.util.concurrent.TimeUnit.MILLISECONDS)
            Thread.sleep(5)
        }
    }

    /** The app closed in the background and opened again: the name its canvas has once [back] says the canvas is back. */
    private fun nameAfterAColdStart(back: (CanvasState) -> Boolean): String? {
        val again = HarnessViewModel(app)
        try {
            again.restoreWorkflow()
            until("the canvas is back") { back(again.canvas) }
            // ⚠ The name lands a moment after the canvas (the saved file is read for it): a short wait, not a long one.
            repeat(100) {
                if (again.currentWorkflowName != null) return@repeat
                ShadowLooper.idleMainLooper(50, java.util.concurrent.TimeUnit.MILLISECONDS)
                Thread.sleep(5)
            }
            return again.currentWorkflowName
        } finally { again.viewModelScope.cancel() }
    }

    private fun promptOf(c: CanvasState): String? =
        c.workflow.graph.nodes.firstOrNull { it.type in IMAGE_SAMPLER_TYPES }?.inputs?.get("prompt")?.node
            ?.let { c.workflow.graph.byId[it] }?.params?.get("prompt")

    @Test
    fun anImportedFlowKeepsItsNameAfterAColdStart() {
        val flow = RECIPES.first { it.id == "txt2img" }.build().let { w ->
            val prompt = w.graph.nodes.first { it.type in IMAGE_SAMPLER_TYPES }.inputs["prompt"]!!.node
            w.copy(graph = w.graph.withParams(prompt, mapOf("prompt" to "a harbour at dawn")))
        }
        val json = flow.toJson(NODE_TYPES)
        val uri = Uri.parse("content://picked/harbour.json")
        shadowOf(app.contentResolver).registerInputStreamSupplier(uri) { json.byteInputStream() }
        val vm = HarnessViewModel(app)
        val name: String
        try {
            vm.importWorkflow(uri)
            until("the import") { vm.currentWorkflowName != null }
            name = vm.currentWorkflowName!!
            assertEquals("a harbour at dawn", promptOf(vm.canvas))
            vm.flushAutosave()
        } finally { vm.viewModelScope.cancel() }
        assertEquals(name, nameAfterAColdStart { promptOf(it) == "a harbour at dawn" })
    }

    /** ⭐ A ComfyUI workflow says what to import instead, and nothing is saved from it. */
    @Test
    fun aComfyUiWorkflowSaysWhatToImport() {
        val uri = Uri.parse("content://picked/comfy.json")
        shadowOf(app.contentResolver).registerInputStreamSupplier(uri) { """{"nodes": [{"id": 3, "type": "KSampler"}], "version": 0.4}""".byteInputStream() }
        val vm = HarnessViewModel(app)
        try {
            val before = vm.savedWorkflows
            vm.importWorkflow(uri)
            until("the refusal") { vm.workflowError != null }
            assertEquals(app.getString(R.string.flows_import_not_a_flow), vm.workflowError)
            assertEquals(before, vm.savedWorkflows)
        } finally { vm.viewModelScope.cancel() }
    }

    /** ⭐ A flow imported during a render is in the list and says so; it said "not opened. Still rendering", and was there all the same. */
    @Test
    fun anImportDuringARenderSaysItIsSaved() {
        val uri = Uri.parse("content://picked/quay.json")
        val json = RECIPES.first { it.id == "txt2img" }.build().toJson(NODE_TYPES)
        shadowOf(app.contentResolver).registerInputStreamSupplier(uri) { json.byteInputStream() }
        val vm = HarnessViewModel(app)
        try {
            vm.openRecipe(RECIPES.first { it.id == "img2img" })
            val open = vm.canvas.workflow
            vm.runLog = com.abrah.nightmare.canvas.RunLogState(startedAtMs = 1L)
            val before = vm.savedWorkflows.map { it.name }.toSet()
            vm.importWorkflow(uri)
            until("the import") { vm.savedWorkflows.size > before.size }
            val name = vm.savedWorkflows.map { it.name }.first { it !in before }
            until("the word") { org.robolectric.shadows.ShadowToast.getTextOfLatestToast() == app.getString(R.string.flows_imported_rendering, name) }
            assertEquals("no refusal beside it", null, vm.workflowError)
            assertEquals("the flow that renders stays", open, vm.canvas.workflow)
        } finally { vm.viewModelScope.cancel() }
    }

    /** ⭐ …and a starter flow comes back with today's anime negative, a saved one as it was saved: it must give its picture again. */
    @Test
    fun onlyAStarterFlowComesBackWithTodaysAnimeNegative() {
        val old = ModelCatalog.NEG_ANIME.replace("worst face, ", "worst face, 2girl, ")
        for (saved in listOf(false, true)) {
            val vm = HarnessViewModel(app)
            val words = "two girls, saved $saved"
            val id: String
            try {
                vm.openRecipe(RECIPES.first { it.id == "txt2img" })
                id = vm.canvas.workflow.graph.nodes.first { it.type == "core.prompt" }.id
                vm.editCanvas { s -> s.setParams(id, mapOf("prompt" to words, "negative" to old)) }
                if (saved) vm.saveWorkflowAs("harbour")
                vm.flushAutosave()
            } finally { vm.viewModelScope.cancel() }
            var back: String? = null
            nameAfterAColdStart { c -> (promptOf(c) == words).also { if (it) back = c.workflow.graph.byId[id]?.params?.get("negative") } }
            assertEquals("saved $saved", if (saved) old else ModelCatalog.NEG_ANIME, back)
        }
    }

    /** ⭐ A starter flow knows which one it is after the app was closed: Swap flow marks it, and Save suggests its name. */
    @Test
    fun aStarterFlowKnowsWhichOneItIsAfterAColdStart() {
        val vm = HarnessViewModel(app)
        try {
            vm.openRecipe(RECIPES.first { it.id == "img2img" })
            val id = vm.canvas.workflow.graph.nodes.first { it.type == "core.prompt" }.id
            vm.editCanvas { s -> s.setParams(id, mapOf("prompt" to "a harbour at dusk")) }
            assertEquals("img2img", vm.openedRecipeId)
            vm.flushAutosave()
        } finally { vm.viewModelScope.cancel() }
        val again = HarnessViewModel(app)
        try {
            again.restoreWorkflow()
            until("the canvas is back") { promptOf(again.canvas) == "a harbour at dusk" }
            assertEquals("img2img", again.openedRecipeId)
        } finally { again.viewModelScope.cancel() }
    }

    @Test
    fun aSavedFlowOpenedBySendToKeepsItsNameAfterAColdStart() {
        val vm = HarnessViewModel(app)
        try {
            vm.openRecipe(RECIPES.first { it.id == "img2img" })
            vm.saveWorkflowAs("harbour")
            assertEquals("harbour", vm.currentWorkflowName)
            // Another flow is on the canvas when a picture is sent to the saved one.
            vm.openRecipe(RECIPES.first { it.id == "txt2img" })
            val picture = vm.ops.images.put(Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888))
            vm.offerSendImage(picture)
            until("the Send to choices") { vm.pendingSend != null }
            assertTrue("the saved flow takes a picture", "harbour" in vm.pendingSend!!.saved)
            vm.sendToSaved("harbour")
            assertEquals("harbour", vm.currentWorkflowName)
            vm.flushAutosave()
        } finally { vm.viewModelScope.cancel() }
        assertEquals("harbour", nameAfterAColdStart { c -> c.workflow.graph.nodes.any { it.type == "core.image" && !it.params["uri"].isNullOrBlank() } })
    }
}
