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
