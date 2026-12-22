package com.abrah.nightmare

import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.canvas.Workflow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** ⭐ Audit A03-2: a setting that is in no node's params (a model's fixed prompt) makes the next Run render again. */
@RunWith(RobolectricTestRunner::class)
class RenderSettingsTest {
    private val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val ops = HarnessOps(ctx, object : HarnessOps.Sink { override fun say(text: String, bad: Boolean) {} })
    private val flow = Workflow(Graph(listOf(Node("p", "core.prompt", mapOf("prompt" to "a fox")))), emptyMap())

    private fun outcome(): Outcome = runBlocking { ops.runWorkflow(flow) }.runs.single().outcome

    @Test(timeout = 120_000)
    fun aChangedFixedPromptIsNotServedFromTheCache() {
        assertEquals(Outcome.RAN, outcome())
        assertEquals(Outcome.CACHED, outcome())
        PromptPrefix.set(ctx, "some_model", "90s look")
        assertEquals(Outcome.RAN, outcome())
        assertEquals("the same words again change nothing", Outcome.CACHED, run { PromptPrefix.set(ctx, "some_model", "90s look"); outcome() })
        UltraFix.save(ctx, UltraFix.load(ctx))
        assertEquals(Outcome.RAN, outcome())
        Prefs.setUpscalerFor(ctx, UpscaleSlot.entries.first(), UpscaleSlot.entries.first().id)
        assertEquals(Outcome.RAN, outcome())
    }
}
