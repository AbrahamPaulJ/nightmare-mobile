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

    /** ⚠ A view model run another class left under way (nobody turns its main thread) still counts as a backend user. */
    @org.junit.Before fun noRunLeftOver() = BackendIdle.resetForTest()

    /** ⭐ Audit A04-4: Diagnose rolls the picture's and the fix's seed once, so every leg renders the same graph. */
    @Test
    fun theSeedsOfADiagnosedPictureAreRolledOnce() {
        val g = Graph(listOf(
            Node("a", "moss.sample", mapOf("seed" to "0", "fix_faces" to "true")),
            Node("b", "moss.sample", mapOf("seed" to "7")),
        ))
        val once = ops.withSeedsRolled(g, NODE_TYPES)
        assertFalse(once.byId.getValue("a").params.let { it["seed"] == "0" || it["fix_seed"].isNullOrEmpty() || it["fix_seed"] == "0" })
        assertEquals("a set seed stays, and no fix means no fix seed", mapOf("seed" to "7"), once.byId.getValue("b").params)
        assertEquals("nothing is left to roll per leg", once, ops.withSeedsRolled(once, NODE_TYPES))
    }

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
