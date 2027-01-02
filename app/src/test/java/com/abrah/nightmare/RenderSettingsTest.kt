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

    /**
     * ⭐ Review graph-runner-2: a DiT model's Run on, and the Settings switches that change a DiT's picture or route,
     * are in no node's cache key. With a locked seed the next Run relaunched on the new route and then served the
     * old route's picture as "cached". ⚠ Only a real change counts: the same pick again keeps the cache.
     */
    @Test(timeout = 120_000)
    fun aChangedDitRouteIsNotServedFromTheCache() {
        val spectrum = Prefs.ditSpectrum
        try {
            assertEquals(Outcome.RAN, outcome())
            assertEquals(Outcome.CACHED, outcome())
            DitRoute.set(ctx, "some_dit", RunOn.GPU)
            assertEquals("a new Run on", Outcome.RAN, outcome())
            DitRoute.set(ctx, "some_dit", RunOn.GPU)
            assertEquals("the same Run on again", Outcome.CACHED, outcome())
            Prefs.setLowRam(ctx, Prefs.KEY_DIT_SPECTRUM, !spectrum)
            assertEquals("Spectrum flipped", Outcome.RAN, outcome())
            Prefs.setLowRam(ctx, Prefs.KEY_DIT_SPECTRUM, !spectrum)
            assertEquals("Spectrum written unchanged", Outcome.CACHED, outcome())
            Prefs.setLowRam(ctx, Prefs.KEY_DECODE_TWICE, true)
            assertEquals("Decode twice on", Outcome.RAN, outcome())
            DeviceProbe.hmxI8BadForTest(false)
            DeviceProbe.recordHmxI8SelfTest(ctx, "HMX int8 self-test FAILED")
            assertEquals("INT8 HMX learned bad", Outcome.RAN, outcome())
            DeviceProbe.hmxBadForTest(false)
            DeviceProbe.recordHmxSelfTest(ctx, "HMX self-test FAILED")
            assertEquals("HMX learned bad", Outcome.RAN, outcome())
            DitGpu.failedForTest(false)
            DitGpu.learnFailed(ctx, listOf("backend 'GPUOpenCL' was not found"))
            assertEquals("the GPU learned failed", Outcome.RAN, outcome())
        } finally {
            DitRoute.set(ctx, "some_dit", RunOn.AUTO)
            Prefs.setLowRam(ctx, Prefs.KEY_DIT_SPECTRUM, spectrum)
            Prefs.setLowRam(ctx, Prefs.KEY_DECODE_TWICE, false)
            DeviceProbe.hmxI8BadForTest(false)
            DeviceProbe.hmxBadForTest(false)
            DitGpu.failedForTest(false)
        }
    }
}
