package com.abrah.nightmare

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** ⭐ [LoraRowRule]: the engine's rule for a LoRA is left out on an 8 Gen 2 until its NPU stops in a run with one, then it holds for good. */
@RunWith(RobolectricTestRunner::class)
class LoraRowRuleTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private fun caps(soc: String, arch: Int = 73, vtcm: Int = 8) = DeviceProbe.Caps(arch, vtcm, measured = true, soc = soc, ramBytes = 12L shl 30)

    private val request = "  10.0ms [ INFO ] Req Rcvd: P:x NP:y"
    private val lora = "  11.0ms [ INFO ] [dit] stable-diffusion.cpp:100  - lora /data/user/0/app/files/loras/a.safetensors:1.00"
    private val stop = "[ ERROR ] [dit] util.cpp:631  - ggml-hex: HTP0 the NPU process stopped (dspqueue error 0x00000027)"

    @Before
    fun clean() {
        context.getSharedPreferences("lora_row_rule", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun onlyTheChipsTheS25WasHeldTo() {
        val off = mapOf("GGML_HEXAGON_WIDE_ROW_RULE" to "0")
        assertEquals(off, LoraRowRule.env(caps("SM8550"), holds = false))
        assertEquals("the phone has learned", emptyMap<String, String>(), LoraRowRule.env(caps("SM8550"), holds = true))
        for (c in listOf(caps("SM8635", vtcm = 4), caps("SM8735"), caps("SM8650", 75), caps("SM8750", 79), caps("SM8450", 69)))
            assertEquals(c.soc, emptyMap<String, String>(), LoraRowRule.env(c, holds = false))
    }

    @Test
    fun aStopCountsOnlyInTheRequestThatHadTheLora() {
        assertTrue(LoraRowRule.stopped(listOf(request, lora, stop)))
        assertFalse("no LoRA", LoraRowRule.stopped(listOf(request, stop)))
        assertFalse("the LoRA was an earlier picture's", LoraRowRule.stopped(listOf(request, lora, request, stop)))
        assertFalse("another failure", LoraRowRule.stopped(listOf(request, lora, "[ ERROR ] out of memory")))
        assertTrue("the request's line has run out of the kept log", LoraRowRule.stopped(listOf("step 7/8", stop)))
    }

    @Test
    fun itIsLearnedOnceAndForGood() {
        val run = listOf(request, lora, stop)
        assertFalse("that launch had the rule", LoraRowRule.learn(context, dropped = false, launch = run))
        assertFalse(LoraRowRule.holds(context))
        assertTrue(LoraRowRule.learn(context, dropped = true, launch = run))
        assertTrue(LoraRowRule.holds(context))
        assertFalse("not twice", LoraRowRule.learn(context, dropped = true, launch = run))
    }
}
