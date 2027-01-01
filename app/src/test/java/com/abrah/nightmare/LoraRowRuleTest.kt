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

/** ⭐ [LoraRowRule]: the engine's rule for a LoRA is left out on an 8 Gen 2 until its NPU stops in a run with one, then the rule is back. */
@RunWith(RobolectricTestRunner::class)
class LoraRowRuleTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private fun caps(soc: String, arch: Int = 73, vtcm: Int = 8) = DeviceProbe.Caps(arch, vtcm, measured = true, soc = soc, ramBytes = 12L shl 30)

    private val request = "Req Rcvd: P:a dog NP: S:8 CFG:1 Seed:42 Size:640x640 Img2Img:1"
    private val lora = "  1010.4ms [  INFO ] [dit] diffusion_engine.cpp:1894 - lora /data/user/0/app/files/loras/a.safetensors:1.00"

    /** ⚠ As the S25 held to v73 printed it, its NPU process ended by engine `dit/105`'s own test hook in the second step (2027-01-01). */
    private val stop = listOf(
        "ggml/src/ggml-hexagon/ggml-hexagon.cpp:3760: ggml-hex: dspqueue_read failed: 0x0000002e",
        " 70386.9ms [ ERROR ] [dit] util.cpp:634  - ggml-hex: HTP0 dspqueue error 0x00000027: the NPU process stopped",
    )

    private fun learned(vararg lines: String, dropped: Boolean = true, tail: List<String> = stop): Boolean {
        lines.forEach(LoraRowRule::line)
        return LoraRowRule.learn(context, dropped, tail)
    }

    @Before
    fun clean() {
        context.getSharedPreferences("lora_row_rule", Context.MODE_PRIVATE).edit().clear().commit()
        LoraRowRule.restarted()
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
        assertFalse("no LoRA", learned(request))
        assertFalse("the LoRA was an earlier picture's", learned(request, lora, request))
        assertFalse("another failure", learned(request, lora, tail = listOf("[ ERROR ] out of memory")))
        val at = " 69839.6ms [  INFO ] [dit] ggml_runner.cpp:957  - "
        assertFalse("while decoding", learned(request, lora, tail = listOf(at + "krea2 executing segment 29/29: ggml_runner.final", at + "wan_vae executing segment 1/1: graph") + stop))
        assertTrue("while sampling", LoraRowRule.stopped(listOf(at + "krea2 executing segment 1/29: krea2.blocks.0") + stop))
        assertTrue("silent", LoraRowRule.stopped(listOf("ggml-hex: HTP0 the NPU has not answered for 300 s")))
        assertFalse("that launch had the rule", learned(request, lora, dropped = false))
        assertFalse(LoraRowRule.holds(context))
        assertTrue("the kept lines need not hold the LoRA's own", learned(request, lora))
    }

    /** ⭐ One chance stop slows the phone until the app starts again, the second one for as long as the engine is the same. */
    @Test
    fun oneStopHoldsUntilTheAppStartsAgainTheSecondForGood() {
        assertTrue(learned(request, lora))
        assertTrue("Run again gets the picture", LoraRowRule.holds(context))
        assertFalse("nothing new while it holds", learned(request, lora))
        LoraRowRule.restarted()
        assertFalse("tried again", LoraRowRule.holds(context))
        assertTrue(learned(request, lora))
        LoraRowRule.restarted()
        assertTrue(LoraRowRule.holds(context))
    }
}
