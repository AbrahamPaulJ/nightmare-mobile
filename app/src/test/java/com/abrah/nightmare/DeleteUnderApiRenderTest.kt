package com.abrah.nightmare

import android.os.Looper
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import java.io.File
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * ⭐ Review concurrency-2: Models, Delete, while an API client or the agent renders. That render does not set the
 * canvas's `busy`, so Delete was enabled, stopped the backend under the render and removed the files it reads.
 */
@RunWith(RobolectricTestRunner::class)
class DeleteUnderApiRenderTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val vm = HarnessViewModel(app)
    private val spec = ModelCatalog.builtIn.first { it !in ModelCatalog.video }
    private lateinit var weights: File

    @org.junit.Before fun install() {
        weights = File(spec.ownDir(app).apply { mkdirs() }, "delete-under-api-render.bin").apply { writeText("x") }
    }

    @org.junit.After fun stop() {
        vm.viewModelScope.cancel()
        RunLock.release("api")
        RunLock.release(BackendIdle.CANVAS)
        weights.delete()
    }

    @Test
    fun anApiRenderKeepsTheModelItMayBeReading() {
        assertTrue(RunLock.tryAcquire("api"))
        vm.deleteModel(spec)
        repeat(20) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(5) }
        assertEquals(app.getString(R.string.delete_busy_rendering), vm.modelError)
        assertTrue("its files are still there", weights.isFile)
    }

    @Test
    fun theCanvasHoldingTheLockIsNotRefusedHere() {
        assertTrue(RunLock.tryAcquire(BackendIdle.CANVAS))
        vm.deleteModel(spec)
        assertNotEquals(app.getString(R.string.delete_busy_rendering), vm.modelError)
    }
}
