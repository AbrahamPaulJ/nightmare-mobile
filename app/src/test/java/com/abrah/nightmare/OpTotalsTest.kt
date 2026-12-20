package com.abrah.nightmare

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.zip.GZIPInputStream

/** ⭐ The per-op times of a real log: MOSS 1024x1024, 2 steps, INT8 with its LoRA, the S25 forced to an 8 Gen 3's v75 and 4 threads (`docs/KROMA.md` §10a). */
class OpTotalsTest {

    private val log by lazy {
        GZIPInputStream(javaClass.getResourceAsStream("/optotals/moss-v75-2steps.log.gz")!!).bufferedReader().readLines()
    }

    @Test
    fun aRealLogAddsUpByPartAndOp() {
        val t = OpTotals()
        assertFalse(t.done)
        // ⚠ Every per-op line is eaten, and nothing else: those must never reach the 400-line buffer.
        log.forEach { assertEquals(it, "profile-op " in it, t.take(it)) }
        assertTrue(t.done)
        val lines = t.lines()
        val text = lines.joinToString("\n")
        // The DiT first, with what `agg.py` reads from the same log: 11.5 s, attention 4.43 s in 84 ops.
        assertTrue(text, lines[1].startsWith("  DiT: 11.4") || lines[1].startsWith("  DiT: 11.5"))
        assertTrue(text, "13.8 s with the rest of it" in lines[1])
        assertTrue(text, Regex("""^ +4\.43 s +84x +\d+ M cycles +\d+-\d+ MHz +FLASH_ATTN_EXT 128:4119 hmx-pipe$""").containsMatchIn(lines[2]))
        // ⭐ A matmul's uses apart, by its weight: gate + up, then down.
        assertTrue(text, "MUL_MAT_EX 3072:16384" in text && "MUL_MAT_EX 8192:3072" in text)
        // ⚠ A fused op's name carries extra `|`: it is still one kind, not two.
        assertEquals(text, 1, lines.count { "GATED_RESIDUAL" in it })
        assertTrue(text, "  text encoder: " in text && "  decode: " in text)
        assertEquals(text, 2, lines.count { "MOSS-Image streamed step" in it })
        assertTrue("short enough to read: ${lines.size}", lines.size <= 26)
        // ⚠ Nothing of the model's tensor names or a LoRA's file goes out.
        assertFalse(text, "layers" in text || "lora" in text)
    }

    @Test
    fun aLaunchThatTimedNothingSaysNothing() {
        val t = OpTotals()
        assertFalse(t.take("[INFO   ] image.cpp:1115 - sampling completed, taking 13.75s"))
        assertEquals(emptyList<String>(), t.lines())
    }

    /** ⚠ A cut line is kept out of the log all the same, and counts as nothing. */
    @Test
    fun aCutLineIsNotCounted() {
        val t = OpTotals()
        assertTrue(t.take("ggml-hex: HTP0 profile-op MUL_MAT|a x b -> c|3072:30"))
        assertEquals(emptyList<String>(), t.lines())
    }
}
