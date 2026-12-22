package com.abrah.nightmare

import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * ⭐ Audit A04-3: Test the NPU marks the backend in use for its whole length, as a Run does. Unmarked, the screen going
 * off released the backend under the leg in flight.
 */
@RunWith(RobolectricTestRunner::class)
class DiagnoseInUseTest {
    private val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val ops = HarnessOps(ctx, object : HarnessOps.Sink { override fun say(text: String, bad: Boolean) {} })

    @Test(timeout = 120_000)
    fun theBackendIsInUseDuringALegAndFreeAfter() {
        val dit = ModelCatalog.builtIn.first { it.isDit && it !in ModelCatalog.video }
        val seen = ArrayList<Boolean>()
        runBlocking {
            // Not installed: the leg fails at the launch, which is enough to see the mark.
            ops.diagnoseBlank(dit.id, onLeg = { _, _, _ -> seen += BackendIdle.inUse() }, cancelled = { seen.isNotEmpty() })
        }
        assertEquals(listOf(true), seen)
        assertFalse("released at the end", BackendIdle.inUse())
    }
}
