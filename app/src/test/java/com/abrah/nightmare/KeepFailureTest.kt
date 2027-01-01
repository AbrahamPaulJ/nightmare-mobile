package com.abrah.nightmare

import android.graphics.Bitmap
import android.os.Looper
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowToast

/**
 * ⭐ Audit V3-3: a keep that fails says so on screen, and a batch counts what is IN Results, not what it rendered
 * (a full disk gave "All 4 are in Results" over an empty Results tab).
 */
@RunWith(RobolectricTestRunner::class)
class KeepFailureTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()

    /** ⚠ A FILE where the results folder goes: nothing can be written into it, on any OS. */
    private val blocked = File(app.filesDir, "results").apply { parentFile?.mkdirs(); writeText("not a folder") }
    private val vm = HarnessViewModel(app)

    @org.junit.After fun stop() { vm.viewModelScope.cancel(); blocked.delete() }

    private fun until(done: () -> Boolean) {
        repeat(200) {
            shadowOf(Looper.getMainLooper()).idleFor(25, TimeUnit.MILLISECONDS)
            if (done()) return
            Thread.sleep(10)
        }
    }

    @Test
    fun aFailedKeepSaysSoAndIsNotCounted() {
        val id = vm.ops.images.put(Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888))
        vm.keepResult(id, batchId = "b1", batchLabel = "run 1")
        until { vm.failure != null }
        assertNotNull("a failed keep is said on screen", vm.failure)
        assertNotNull("and its log has the reason", ErrorReport.last)
        assertTrue(vm.failure!!.text.startsWith(app.getString(R.string.save_failed, "").trim()))

        vm.viewModelScope.launch { vm.settleBatch("b1", done = 1, total = 1, started = 0L) }
        until { vm.runError != null }
        assertEquals("nothing is in Results", 0, vm.runLog.keptCount)
        assertNotNull("and the run bar says so", vm.runError)
        assertNull(vm.reviewOffer)
    }

    /** ⭐ A run that went on without one of its parts (the details of a 3D object, its repainting) says so in the notice with the share icon. */
    @Test
    fun aPartThatFailedIsSaidWithTheShareIcon() {
        vm.said("object", Said.Note("a LoRA was left out"))
        assertNull("the control: an ordinary note is no failure", vm.failure)
        vm.said("object", Said.Note("The details were not added: no memory", failed = true))
        assertEquals("The details were not added: no memory", vm.failure?.text)
    }
}
