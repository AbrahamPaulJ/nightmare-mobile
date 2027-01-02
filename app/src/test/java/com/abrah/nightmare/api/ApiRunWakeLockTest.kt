package com.abrah.nightmare.api

import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.Graph
import com.abrah.nightmare.HarnessOps
import com.abrah.nightmare.Node
import com.abrah.nightmare.SdSampler
import com.abrah.nightmare.canvas.Workflow
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowPowerManager

/**
 * ⭐ local-api-1: an API render's launch (the model load before the render, 5 to 60 s, minutes for a first 8 Gen 1
 * MOSS copy) ran with no wake lock, so a phone with its screen off could sleep mid-load. The launch here reaches
 * [HarnessOps.ensureBackend]'s "no model installed" line, which is said while the lock must be held.
 */
@RunWith(RobolectricTestRunner::class)
class ApiRunWakeLockTest {

    /** ⚠ A run another class left under way holds a lock of ITS phone: this one would renew that and make none here. */
    @org.junit.Before fun fresh() { com.abrah.nightmare.RunWakeLock.resetForTest() }

    @Test(timeout = 30_000)
    fun theLaunchBeforeAnApiRenderHoldsTheWakeLock() {
        val ctx = ApplicationProvider.getApplicationContext<android.app.Application>()
        val heldWhenSaid = CopyOnWriteArrayList<Boolean>()
        val ops = HarnessOps(ctx, object : HarnessOps.Sink {
            override fun say(text: String, bad: Boolean) {
                heldWhenSaid += ShadowPowerManager.getLatestWakeLock()?.isHeld == true
            }
        })
        val core = ApiCore(ctx, ops, "api")
        val graph = Graph(listOf(Node("generate", SdSampler.SD15.name, params = mapOf("model" to "nope"))))
        val answer = core.run(ApiCore.Prepared("r1", Workflow(graph, emptyMap()))).answer
        assertEquals("the backend did not start for this flow", answer.optString("error"))
        assertTrue("the launch said something", heldWhenSaid.isNotEmpty())
        assertTrue("the CPU is kept awake through the launch: $heldWhenSaid", heldWhenSaid.all { it })
        assertFalse("and let go after it", ShadowPowerManager.getLatestWakeLock()?.isHeld == true)
    }
}
