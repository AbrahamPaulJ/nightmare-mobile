package com.abrah.nightmare

import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import java.io.File
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowStatFs
import org.robolectric.shadows.ShadowToast

/** ⭐ What a finished move of the models folder says. */
@RunWith(RobolectricTestRunner::class)
class ModelsMoveSaidTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val vm = HarnessViewModel(app)
    private val src = ModelStorage.rootFor(app, ModelStorage.Place.APP)
    private val dst = ModelStorage.rootFor(app, ModelStorage.Place.DOWNLOAD)

    @After
    fun stop() {
        vm.viewModelScope.cancel()
        src.deleteRecursively(); dst.deleteRecursively()
        ModelStorage.setPlace(app, ModelStorage.Place.APP)
    }

    /** Moves what is under [src] into Download, and gives the toast at its end. */
    private fun move(): String {
        ShadowToast.reset()
        vm.movePlan = HarnessViewModel.MovePlan(ModelStorage.Place.DOWNLOAD, 1, 4)
        vm.confirmMove()
        val until = System.currentTimeMillis() + 10_000
        while ((vm.installing != null || ShadowToast.shownToastCount() == 0) && System.currentTimeMillis() < until) {
            shadowOf(android.os.Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        assertEquals(null, vm.modelError)
        return ShadowToast.getTextOfLatestToast()
    }

    private fun file(root: File, text: String) = File(root, "models/mine/unet.bin").apply { parentFile!!.mkdirs(); writeText(text) }

    /** ⚠ It read "Moving models downloaded", with "Moving models" in English in every language. */
    @Test
    fun aMoveSaysMovedAndNotDownloaded() {
        file(src, "unet")
        assertEquals(app.getString(R.string.models_moved), move())
        assertTrue(File(dst, "models/mine/unet.bin").isFile)
    }

    @Test
    fun aFileThatStaysBehindIsSaid() {
        file(src, "mine")
        file(dst, "theirs, another file")
        assertEquals(app.getString(R.string.models_moved_kept, 1), move())
        assertEquals("mine", File(src, "models/mine/unet.bin").readText())
    }
}
