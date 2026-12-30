package com.abrah.nightmare

import android.graphics.Bitmap
import android.os.Looper
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.canvas.Result
import com.abrah.nightmare.portrait.LivePortrait
import com.abrah.nightmare.ui.FaceEditFor
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowToast

/** ⭐ Results' Edit face, Done: refused while something runs it keeps its sliders and speaks of itself. */
@RunWith(RobolectricTestRunner::class)
class FaceEditResultTest {
    @get:Rule(order = FastIdle.OUTER)
    val fastIdle = FastIdle()

    @get:Rule
    val rule = createComposeRule()

    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    // ⚠ Only where a test asks for it: its first look at every model's files goes on behind a screen that is being drawn.
    private val made = lazy { HarnessViewModel(app) }
    private val vm by made

    @Before fun fresh() { BackendIdle.resetForTest(); RunWakeLock.resetForTest(); ShadowToast.reset() }
    @After fun stop() {
        if (made.isInitialized()) vm.viewModelScope.cancel()
        RunLock.release(BackendIdle.CANVAS); BackendIdle.resetForTest(); RunWakeLock.resetForTest()
        LivePortrait.dir(app).deleteRecursively()
    }

    private fun until(done: () -> Boolean) {
        repeat(1000) { shadowOf(Looper.getMainLooper()).idleFor(5, TimeUnit.MILLISECONDS); if (done()) return; Thread.sleep(5) }
    }

    private fun picture() = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)

    private fun kept(): Result {
        for (f in LivePortrait.FILES.getValue(LivePortrait.tiers().first())) sparseFile(java.io.File(LivePortrait.dir(app), f.name), f.bytes)
        val image = vm.ops.images.put(picture())
        vm.keepResult(image)
        until { vm.kept.any { it.imageId == image } }
        return vm.kept.first { it.imageId == image }
    }

    private val moved = mapOf("mouth_smile" to "0.6")

    @Test
    fun refusedItSaysSoWithoutSpeakingOfAnUpscale() {
        val r = kept()
        assertEquals(null, vm.run("canvas") { awaitCancellation() })
        assertFalse(vm.faceEditResult(r, moved))
        assertEquals(app.getString(R.string.not_done, app.getString(R.string.run_already_running)), ShadowToast.getTextOfLatestToast())
        val src = java.io.File("src/main/java/com/abrah/nightmare/HarnessViewModel.kt").readText().substringAfter("fun ultrafixResult(").substringBefore("var upscaleNodePick")
        assertTrue("UltraFix too", "R.string.not_done, it" in src && "upscale_not_done" !in src)
    }

    /** ⚠ Done with every slider at 0 kept the same picture a second time. Taken even while something runs: there is nothing to wait for. */
    @Test
    fun withNothingMovedItClosesAndKeepsNothing() {
        val r = kept()
        val before = vm.kept.size
        assertEquals(null, vm.run("canvas") { awaitCancellation() })
        assertTrue(vm.faceEditResult(r, LivePortrait.SLIDERS.associateWith { "0.0" }))
        assertEquals("nothing said", 0, ShadowToast.shownToastCount())
        assertEquals(before, vm.kept.size)
    }

    @Test
    fun theEditorStaysUntilTheEditIsTaken() {
        var takes = false
        var closed = 0
        rule.setContent {
            FaceEditFor(Result(id = "r", savedAt = 0L, seed = "1", model = "m", prompt = "p", width = 8, height = 8),
                { picture().asImageBitmap() }, { _, _ -> takes }, {}, { closed++ })
        }
        val done = { rule.onNodeWithText(app.getString(R.string.face_edit_done)).performSemanticsAction(SemanticsActions.OnClick); rule.waitForIdle() }
        done()
        assertEquals("refused: it stays", 0, closed)
        takes = true
        done()
        assertEquals(1, closed)
    }
}
