package com.abrah.nightmare

import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.ui.ModelRow
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** ⭐ The download popup (`HarnessViewModel.missingModel`). */
@RunWith(RobolectricTestRunner::class)
class MissingPopupTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val vm = HarnessViewModel(app)

    /** ⚠ The scope first: clearing `installing` starts the next queued download in it. */
    @org.junit.After fun stop() { vm.viewModelScope.cancel(); vm.installing = null }

    /**
     * ⭐ Hires fix and Enlarge never run the diffusion upscaler: it is not offered for them, and having it alone still asks for one they can
     * use, at the switch and at Run. It was offered (2.2 GB), and the render then said that no upscaler was installed.
     */
    @Test
    fun hiresFixAndEnlargeAskForAnUpscalerTheyCanUse() {
        val slow = UpscalerCatalog.byId("upscaler_kandinsky")!!
        DeviceProbe.measuredForTest(DeviceProbe.Caps(79, 8, measured = true, soc = "SM8750"))
        // ⚠ The flow opens on the selected model, the app's own state: another test left Anima there, which empty files do not install.
        val selected = SelectedModel.id
        SelectedModel.set(app, V1_MODEL)
        try {
            for (s in UpscaleSlot.entries) Prefs.setUpscalerForTest(s, slow.id)
            val w = com.abrah.nightmare.canvas.defaultWorkflow()
            val at = w.graph.nodes.first { NODE_TYPES[it.type] is SdSampler }
            ModelCatalog.byId(at.params["model"].orEmpty())?.let { m ->
                val d = m.dir(app).apply { mkdirs() }
                m.requiredFiles.forEach { java.io.File(d, it).writeText("") }
            }
            for (alone in listOf(false, true)) {
                if (alone) {
                    val d = slow.ownDir(app).apply { mkdirs() }
                    java.io.File(d, slow.fileName).writeText("x")
                    sparseFile(java.io.File(d, slow.decoder!!.name), slow.decoder!!.bytes)
                }
                UpscalerCatalog.refresh(app)
                assertEquals(alone, slow.id in UpscalerCatalog.installedIds)
                for (knob in listOf(SdSampler.HIRES, SdSampler.ENLARGE)) {
                    vm.missingModel = null
                    vm.openWorkflow(w)
                    val now = vm.canvas
                    val on = now.workflow.graph.nodes.map { n -> if (n.id == at.id) n.copy(params = n.params + (knob to "true")) else n }
                    vm.updateCanvas(now.copy(workflow = now.workflow.copy(graph = Graph(on))))
                    fun asked() = (vm.missingModel as? HarnessViewModel.MissingModel.Upscale)?.spec
                    assertEquals("$knob switched on, installed alone: $alone", false, asked()?.diffusion)
                    if (knob == SdSampler.ENLARGE) continue  // this node has Hires fix, so its Run reads that one
                    vm.missingModel = null
                    vm.runCanvas()
                    val until = System.currentTimeMillis() + 20_000
                    while (vm.missingModel == null && vm.busy && System.currentTimeMillis() < until) {
                        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); Thread.sleep(5)
                    }
                    assertEquals("$knob at Run, installed alone: $alone, got ${vm.missingModel} ${vm.runError}", false, asked()?.diffusion)
                }
            }
        } finally {
            SelectedModel.set(app, selected)
            for (s in UpscaleSlot.entries) Prefs.setUpscalerForTest(s, null)
            BackendProcess.modelsDir(app).deleteRecursively()
            UpscalerCatalog.refresh(app)
            DeviceProbe.measuredForTest(null)
        }
    }

    /** ⭐ Audit V1-6: the face editor opens when its model lands with the popup hidden, and never on another popup. */
    @Test
    fun theFaceEditorOpensWhenItsModelLandsAndNotOnALaterPopup() {
        val store = com.abrah.nightmare.canvas.ResultsStore(java.io.File(app.filesDir, "results"))
        val r = store.keep(
            android.graphics.Bitmap.createBitmap(8, 8, android.graphics.Bitmap.Config.ARGB_8888), "face_a",
            com.abrah.nightmare.canvas.defaultWorkflow(), NODE_TYPES, "1", "m", "a face",
        )
        assertTrue("the model is asked for", vm.askFaceModel(r))
        vm.installing = vm.missingModel!!.installId
        vm.dismissMissingModel() // Hide: the download goes on
        vm.faceModelLanded()
        assertEquals(r, vm.faceEditReady)
        vm.faceEditShown()
        vm.missingModel = HarnessViewModel.MissingModel.Segment
        vm.dismissMissingModel()
        assertEquals("not opened a second time", null, vm.faceEditReady)

        // …and another popup in between ends the wait.
        assertTrue(vm.askFaceModel(r))
        vm.dismissMissingModel()
        vm.missingModel = HarnessViewModel.MissingModel.Segment
        vm.dismissMissingModel()
        vm.faceModelLanded()
        assertEquals(null, vm.faceEditReady)
    }

    /** ⭐ Audit V1-5: during another download, the popup's Download queues a checkpoint once and says so; a tool says to wait. */
    @Test
    fun duringAnotherDownloadACheckpointIsQueuedOnceAndAToolSaysToWait() {
        val spec = ModelCatalog.builtIn.first { it.licence == null && it !in ModelCatalog.video }
        vm.installing = "pose-tool"
        vm.missingModel = HarnessViewModel.MissingModel.Checkpoint(spec.id, spec, substitute = false)
        vm.downloadMissingModel()
        vm.downloadMissingModel()
        assertEquals(listOf(spec.id), vm.downloadQueue)
        assertTrue(org.robolectric.shadows.ShadowToast.getTextOfLatestToast().contains(spec.label))

        org.robolectric.shadows.ShadowToast.reset()
        vm.missingModel = HarnessViewModel.MissingModel.Segment
        vm.downloadMissingModel()
        assertEquals("pose-tool", vm.installing)
        assertTrue("a tool that cannot start says why", org.robolectric.shadows.ShadowToast.getLatestToast() != null)
    }

    /** ⭐ Audit V1-3: a video model that has landed turns the popup into Run; it went back to Download. */
    @Test
    fun aVideoModelThatLandedIsInstalledForThePopup() {
        val wan = ModelCatalog.video.first()
        vm.missingModel = HarnessViewModel.MissingModel.Checkpoint(wan.id, wan, substitute = false)
        vm.wanRows = listOf(ModelRow(wan, installed = false, selected = false))
        assertFalse(vm.missingInstalled)
        vm.wanRows = listOf(ModelRow(wan, installed = true, selected = false))
        assertTrue(vm.missingInstalled)
    }
}
