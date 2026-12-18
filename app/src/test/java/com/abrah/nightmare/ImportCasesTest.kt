package com.abrah.nightmare

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * ⭐⭐ Every import report we have acted on, as ONE row each: a tensor as the checkpoint holds it, on a chip, and the
 * dtype the ENGINE then reads, through the same choice the import makes ([Fp8Q8Gguf.converts] below v79, else
 * [Fp8Widen]). The guard of `docs/DIT-BUDGET-AUDIT.md` §7, for imports.
 *
 * ⚠⚠ APPEND-ONLY. Rows are only ever ADDED. A fix that needs a row's expectation changed must say, in the row's `why`,
 * why the original report no longer applies (a measurement, not a reason), and the old row moves to `docs/LEGACY.md`.
 *
 * `expect` is the dtype the engine loads: `F8_E4M3` (native fp8 matmul, v79+), `F16`, `F32`, `Q8_0` (a GGUF). Rows cite
 * a report, never a person.
 */
@RunWith(RobolectricTestRunner::class)
class ImportCasesTest {

    private data class Case(
        val source: String,
        val arch: Int,
        val family: Family,
        val name: String,
        val dtype: String,
        val shape: List<Long>,
        val expect: String,
        val why: String = "",
    )

    private val cases = listOf(
        // ── Krea 2 ──
        Case("2026-10-19 realme SM8750, krea2Turbo4Step_v10", 79, Family.KREA2, "blocks.0.prenorm.scale", "F8_E4M3",
            listOf(6144), "F32", why = "an fp8 norm scale aborted ggml-cpu's dup (ops.cpp:571)"),
        Case("2026-10-19 realme SM8750, krea2Turbo4Step_v10", 79, Family.KREA2, "last.modulation.lin", "F8_E4M3",
            listOf(2, 6144), "F32"),
        Case("2026-10-19 realme SM8750, krea2Turbo4Step_v10", 79, Family.KREA2, "txtfusion.projector.weight", "F8_E4M3",
            listOf(1, 12), "F32"),
        Case("Saved #8071 vivo SM8650 (1.6.293)", 75, Family.KREA2, "blocks.0.attn.wq.weight", "F8_E4M3",
            listOf(6144, 6144), "Q8_0", why = "fp8 is native only on v79+; the first block outgrew the budget widened"),
        Case("Saved #8071 vivo SM8650 (1.6.293)", 75, Family.KREA2, "txtfusion.layerwise_blocks.0.attn.wq.weight",
            "F8_E4M3", listOf(2560, 2560), "Q8_0", why = "a 3-D input: Q8_0 runs on the CPU there"),
        Case("Saved #9318 OnePlus SM8750 (1.6.409), lustify-v10-krea-turbo-fp8", 79, Family.KREA2,
            "txtfusion.layerwise_blocks.0.attn.wq.weight", "F8_E4M3", listOf(2560, 2560), "F16",
            why = "fed [2560, 12, tokens]: the NPU takes no fp8 matmul with a third dim, the CPU no fp8 (ops.cpp:571 at segment 1)"),
        Case("Saved #9318 OnePlus SM8750 (1.6.409), lustify-v10-krea-turbo-fp8", 79, Family.KREA2,
            "model.diffusion_model.txtfusion.layerwise_blocks.1.mlp.down.weight", "F8_E4M3", listOf(2560, 6912), "F16"),
        Case("Saved #9318 OnePlus SM8750 (1.6.409), lustify-v10-krea-turbo-fp8", 79, Family.KREA2,
            "txtfusion.refiner_blocks.0.attn.wq.weight", "F8_E4M3", listOf(2560, 2560), "F8_E4M3",
            why = "a 2-D input: native fp8"),
        Case("Saved #9318 OnePlus SM8750 (1.6.409), lustify-v10-krea-turbo-fp8", 79, Family.KREA2,
            "blocks.0.mlp.down.weight", "F8_E4M3", listOf(6144, 16384), "F8_E4M3"),
        // ── FLUX.2 Klein ──
        Case("1.6.214 Klein 9B pruned_fp8 (unsupported dtype F8_E5M2)", 79, Family.FLUX2,
            "double_blocks.0.img_attn.qkv.weight", "F8_E5M2", listOf(12288, 4096), "F8_E4M3"),
        Case("1.6.214 Klein 9B pruned_fp8 (unsupported dtype F8_E5M2)", 79, Family.FLUX2,
            "double_blocks.0.img_attn.norm.key_norm.scale", "F8_E5M2", listOf(128), "F32"),
        Case("1.6.215 S25, a KJ Z-Image's E5M2 marker stopped the load", 79, Family.ZIMAGE, "scaled_fp8", "F8_E5M2",
            listOf(2), "F8_E4M3"),
        // ── MOSS-Image ──
        Case("Saved #8177 vivo SM8650 (1.6.307), Moody MOSS Mix fp8", 75, Family.MOSS, "blocks.0.attn.qkv.weight",
            "F8_E4M3", listOf(4096, 4096), "Q8_0", why = "fp8 below v79 aborted at ops.cpp:571"),
    )

    /** The dtype the engine loads for [c], by the import's own choice of converter. */
    private fun outcome(c: Case): String {
        // A header with the row's tensor and one plain fp8 matmul weight, as every row's checkpoint has.
        val h = JSONObject()
        fun put(name: String, dtype: String, shape: List<Long>) =
            h.put(name, JSONObject().put("dtype", dtype).put("shape", JSONArray(shape)).put("data_offsets", JSONArray(listOf(0, 1))))
        put("blocks.31.attn.wo.weight", "F8_E4M3", listOf(64L, 64L))
        put(c.name, c.dtype, c.shape)
        val head = CustomModels.DitHead(h.toString(), false, emptySet())
        val caps = DeviceProbe.Caps(arch = c.arch, vtcmMb = 8, measured = true, soc = "SM0000")
        if (Fp8Q8Gguf.converts(head, c.family, caps)) {
            return when (Fp8Q8Gguf.rule(c.family).type(c.name, c.shape.toLongArray(), c.dtype)) {
                SafetensorsGguf.Q8_0 -> "Q8_0"
                SafetensorsGguf.F16 -> "F16"
                SafetensorsGguf.F32 -> "F32"
                else -> "BF16"
            }
        }
        return when (Fp8Widen.actOf(c.name, c.dtype, c.shape)) {
            Fp8Widen.Act.F32 -> "F32"
            Fp8Widen.Act.F16 -> "F16"
            Fp8Widen.Act.E4M3 -> "F8_E4M3"
            null -> c.dtype
        }
    }

    @Test
    fun everyReportedImportLoadsAsTheEngineCanRunIt() {
        val wrong = cases.mapNotNull { c ->
            val got = outcome(c)
            if (got == c.expect) null else "${c.source}: ${c.name} ${c.dtype} on v${c.arch} -> $got, want ${c.expect} (${c.why})"
        }
        assertEquals(wrong.joinToString("\n"), 0, wrong.size)
    }

    /**
     * ⭐ The invariant the rows share: on a chip with native fp8 an fp8 tensor stays fp8 only as a 2-D matmul weight the
     * engine runs on a 2-D input; below v79 none stays fp8 in a family [Fp8Q8Gguf] converts.
     */
    @Test
    fun noFp8ReachesTheEngineOffItsNativePath() {
        for (c in cases) {
            val got = outcome(c)
            if (got != "F8_E4M3") continue
            val matmul = c.shape.size == 2 && c.shape[1] % 32 == 0L && c.shape[0] >= 32
            assertEquals("${c.source}: ${c.name}", true, c.arch >= 79 && matmul && !Fp8Widen.batchedInput(c.name) ||
                c.name == "scaled_fp8")
        }
    }
}
