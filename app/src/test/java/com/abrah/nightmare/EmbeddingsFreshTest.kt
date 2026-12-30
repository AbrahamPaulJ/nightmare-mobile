package com.abrah.nightmare

import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import java.io.File
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** ⭐ An embedding imported or deleted counts from the next Run on: the engine reads the folder only at its start. */
@RunWith(RobolectricTestRunner::class)
class EmbeddingsFreshTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val dir = BackendProcess.embeddingsDir(app).apply { mkdirs() }

    @Test
    fun anotherSetOfFilesNeedsAnotherStart() {
        val none = BackendProcess.embeddingsNow(dir)
        val f = File(dir, "easynegative.safetensors").apply { writeBytes(ByteArray(8)) }
        val one = BackendProcess.embeddingsNow(dir)
        assertNotEquals(none, one)
        // ⚠ Another file of the same name and size.
        f.setLastModified(1_000_000L)
        assertNotEquals(one, BackendProcess.embeddingsNow(dir))
        f.delete()
        assertEquals(none, BackendProcess.embeddingsNow(dir))
        val sdxl = Family.SDXL
        assertTrue(BackendProcess.embeddingsStale(none, one, sdxl))
        assertFalse(BackendProcess.embeddingsStale(one, one, sdxl))
        assertFalse("reads none", BackendProcess.embeddingsStale(none, one, Family.entries.first { it.dit }))
        assertFalse("uses none", BackendProcess.embeddingsStale(none, one, Family.ANIMA))
        assertFalse("not started by this app", BackendProcess.embeddingsStale(null, one, sdxl))
    }

    /** ⚠ A real launch needs a phone; that a serving engine is asked is read from the source. */
    @Test
    fun aServingEngineIsAsked() {
        val src = File("src/main/java/com/abrah/nightmare/HarnessOps.kt").readText()
        assertTrue("BackendProcess.embeddingsStale(ctx, target.model)" in src)
    }

    @Test
    fun aDeleteDropsTheKeptResults() {
        File(dir, "gone.safetensors").writeBytes(ByteArray(8))
        val vm = HarnessViewModel(app)
        try {
            val before = RenderSettings.version
            vm.deleteEmbedding("gone.safetensors")
            assertFalse(File(dir, "gone.safetensors").exists())
            assertNotEquals(before, RenderSettings.version)
        } finally {
            vm.viewModelScope.cancel()
        }
    }
}
