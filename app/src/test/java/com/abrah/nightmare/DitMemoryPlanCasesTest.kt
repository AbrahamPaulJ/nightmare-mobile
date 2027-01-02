package com.abrah.nightmare

import com.abrah.nightmare.npu.WanVideoNode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ⭐⭐ Every memory report we have acted on, as ONE row each, run through the whole plan ([DitMemoryPlan.plan]): the
 * final `DIT_MAX_VRAM` a phone gets, not one leaf of the chain.
 *
 * ⚠⚠ APPEND-ONLY. Rows are only ever ADDED. A fix that needs a row's expectation changed must say, in the row's `why`,
 * why the original report no longer applies (a measurement, not a reason), and the old expectation moves to
 * `docs/LEGACY.md`. The 2026-11-30 budget audit found four flip-flops, each passing the suite by editing the asserting
 * line in the same commit: this table is the guard against that circle.
 *
 * `expect` is an OUTCOME, a space-separated list of: `whole` (no budget), `budget=X`, `budget<=X`, `budget>=X`, `disk`
 * (`all=disk`), `nodisk`, `tile=16`, `refcap` (the reference cap below v79), `keep` / `nokeep` (the DiT stays loaded
 * between pictures). Rows cite a report, never a person.
 */
class DitMemoryPlanCasesTest {

    private data class Case(
        val source: String,
        val arch: Int,
        val ramBytes: Long,
        val availBytes: Long,
        val model: String,
        val w: Int,
        val h: Int,
        val pictures: Int = 0,
        val frames: Int = 0,
        val profile: WanVideoNode.WanProfile? = null,
        val stream: Boolean = false,
        val learnedCap: String? = null,
        val importBytes: Long = 0L,
        val gpuWhole: Boolean = false,
        /** ⭐ The launch renders on the GPU route ([DitMemoryPlan.Request.gpu]). */
        val gpu: Boolean = false,
        /** ⭐ Anima reading a character ([DitMemoryPlan.Request.snapRef]). */
        val snapRef: Int = 0,
        val expect: String,
        val why: String = "",
    )

    private val gb = 1_000_000_000L
    private val gb8 = 7L shl 30
    private val gb12 = 11L shl 30
    private val gb16 = 15L shl 30

    private val cases = listOf(
        // ── the GPU of a chip whose NPU runs no DiT ──
        Case("1.6.500 S21 FE SM8350, 2026-12-31", 68, gb8, 3_026_000_000L, "flux2_klein_4b", 512, 512, gpu = true, expect = "budget=1.25 disk",
            why = "2.0 GiB asks about 3.7 GB there; the smallest parts that hold a block and its working memory"),
        Case("1.6.500 S21 FE SM8350, nearly nothing free", 68, gb8, 2 * gb, "flux2_klein_4b", 512, 512, gpu = true, expect = "budget=1.25 disk",
            why = "it starts all the same: no new limit"),
        Case("1.6.500 S21 FE SM8350, 1024", 68, gb8, 3_800_000_000L, "flux2_klein_4b", 1024, 1024, gpu = true, expect = "budget=1.25 disk",
            why = "838 MB of working memory and a block of 138 fit"),
        Case("1.6.500 S21 FE SM8350, 1024 edit", 68, gb8, 3_026_000_000L, "flux2_klein_4b", 1024, 1024, pictures = 1, gpu = true, expect = "budget=2.0 disk",
            why = "twice the picture's working memory: a part would not fit 1.25"),
        Case("1.6.500 S21 FE SM8350, over 1.3 megapixels", 68, gb8, 3_800_000_000L, "flux2_klein_4b", 1280, 1280, gpu = true, expect = "budget=2.0 disk",
            why = "a part there may not fit 1.25"),
        Case("1.6.500 S21 FE SM8350, 4 GB free", 68, gb8, 4 * gb, "flux2_klein_4b", 512, 512, gpu = true, expect = "budget=2.0 disk",
            why = "room for the chip's own budget"),
        Case("1.6.500 S21 FE SM8350, free memory unknown", 68, gb8, 0L, "flux2_klein_4b", 512, 512, gpu = true, expect = "budget=2.0 disk",
            why = "as before"),
        Case("DEVICES §3b, 8 Gen 2 on the GPU", 73, gb8, 3 * gb, "flux2_klein_4b", 512, 512, gpu = true, expect = "budget=2.0 disk",
            why = "from v73 on nothing changes"),
        Case("1.6.500 S21 FE SM8350 on the CPU", 68, gb8, 3 * gb, "flux2_klein_4b", 512, 512, expect = "budget=2.0 disk",
            why = "the GPU route only"),
        // ── below v79: the ~3.1 GB map ──
        Case("1.6.127 OnePlus SM8650", 75, gb12, 5 * gb, "flux2_klein_4b", 1024, 1024, expect = "budget=2.75 disk",
            why = "Klein 4B's DiT as one segment failed to map; a budget splits it"),
        Case("GitHub #13/#16", 75, gb12, 5 * gb, "flux2_klein_4b", 1024, 1024, pictures = 1, expect = "budget=2.75 disk refcap tile=16",
            why = "1024² edit/img2img outgrew 2 GiB of compute"),
        Case("GitHub #30", 75, gb12, 5 * gb, "flux2_klein_9b", 1024, 1024, expect = "budget=2.25 disk",
            why = "a real SM8650 aborted Klein 9B at 2.75"),
        Case("audit 2026-11-30 §4.3, GitHub #30", 75, gb12, 5 * gb, "flux2_klein_9b", 1024, 1024, learnedCap = "2.75",
            expect = "budget<=2.25 disk", why = "a lifted cap must not put Klein 9B back at the 2.75 #30 aborted at"),
        Case("1.6.174 Xiaomi SM8550", 73, gb12, 5 * gb, "z_image_turbo", 768, 1024, expect = "budget=2.0 disk",
            why = "a real 8 Gen 2 maps ~2.5 GB; failed at 2.5"),
        Case("DEVICES §3b, S25 forced v73", 73, gb12, 5 * gb, "flux2_klein_9b", 1024, 1024, expect = "budget=1.5 disk"),
        Case("audit 2026-11-30 §4.3, legacy phone cap", 73, gb12, 5 * gb, "flux2_klein_9b", 1024, 1024, learnedCap = "1.75",
            expect = "budget<=1.5", why = "the phone-wide 1.75 must not raise Klein 9B over its v73 1.5"),
        Case("GitHub #97 Zenfone 10 SM8550", 73, gb16, 5 * gb, "flux2_klein_4b", 1024, 1024, learnedCap = "1.5",
            expect = "budget=1.5 disk", why = "this firmware refused at ~1.9 GB; the learned cap holds"),
        Case("GitHub #144 HONOR SM8650", 75, gb12, 5 * gb, "anima_turbo_1_1", 1024, 1024, learnedCap = "1.25",
            expect = "budget=1.25 disk", why = "Anima ran at 1.25 and failed at 1.75"),
        Case("GitHub #123 / Saved #8083", 75, gb12, 5 * gb, "z_image_turbo", 1024, 1024, learnedCap = "1.75",
            expect = "budget=1.75 disk", why = "lifted over the 1.52 GB prelude, never back under it"),
        Case("GitHub #148 Zenfone 10", 73, gb16, 5 * gb, "anima_turbo_1_1", 1024, 1024, learnedCap = "1.25",
            expect = "budget=1.25 disk"),
        Case("GitHub #154 S24 Ultra SM8650", 75, gb12, 5 * gb, "flux2_klein_9b", 1024, 1024, learnedCap = "2.25",
            expect = "budget=2.25 disk", why = "lifted from 1.75 by the budget shortfall"),
        Case("GitHub #141 Z Fold6", 75, gb12, 5 * gb, "flux3_klein", 1088, 1088, expect = "budget=2.75 tile=16"),
        Case("Saved #7722 / 1.6.276", 75, gb12, 5 * gb, "fibo2_edit_turbo", 960, 1280, pictures = 1,
            expect = "budget=2.75 tile=16 refcap", why = "2.25 failed at segment 3/47; the untiled encode was the cause"),
        // ── v79+: RAM and free RAM ──
        // ⚠ These three said 4, 4 and whole: the table handed the launch the pictures, which the app never does ([DitMemoryPlan.plan]). In the app an
        // edit has followed Klein 4B's free-memory rule since that came (GitHub #170), and 2.75 GiB rendered it (1.6.226, 138 s against 127 at 4).
        Case("GitHub #161 S25 Ultra", 79, gb12, 5 * gb, "flux2_klein_4b", 960, 1344, pictures = 1, expect = "budget=2.75 disk tile=16"),
        Case("1.6.226 S25", 79, gb12, 6 * gb, "flux2_klein_4b", 576, 1024, pictures = 1, expect = "budget=2.75 disk",
            why = "unbudgeted it was reaped 7 s into the edit from 6.3 GB free"),
        Case("1.6.226 S25, with room", 79, gb12, 8 * gb, "flux2_klein_4b", 576, 1024, pictures = 1, expect = "budget=4 disk"),
        Case("1.6.226 S25, 512² edit", 79, gb12, 6 * gb, "flux2_klein_4b", 512, 512, pictures = 1, expect = "budget=2.75 disk"),
        Case("Saved #7754 16 GB Krea", 79, gb16, 7_900_000_000L, "krea2_turbo", 1024, 1024, expect = "budget=5"),
        Case("Saved #7440 16 GB Fibo", 79, gb16, 7_000_000_000L, "fibo2_edit_turbo", 1024, 1024, expect = "budget=4"),
        Case("Saved #7193 12 GB realme", 79, gb12, 4_600_000_000L, "z_image_turbo", 1024, 1024, expect = "budget=4 disk"),
        Case("1.6.270 S25 GPU route", 79, gb12, 4_600_000_000L, "z_image_turbo", 1024, 1024, gpuWhole = true,
            expect = "whole nodisk", why = "a streamed GPU step took 99 s"),
        Case("1.6.177 S25 Krea", 79, gb12, 5_360_000_000L, "krea2_turbo", 1024, 1024, expect = "budget=4"),
        // ⚠ Was "whole" until 1.6.421, because streaming had slowed this phone from 3-4 min to 8 (1.6.160). Both halves of that
        // are gone: since dit/050 a segment loads while the one before it runs (S25, 5 GiB, 8 steps: 164-183 s, 0.0-1.4 s of
        // waiting a step), and whole from this much free RAM is what lmkd killed on the S25 (the next row).
        Case("1.6.177 12 GB tester Krea", 79, gb12, 7_500_000_000L, "krea2_turbo", 1024, 1024, expect = "budget=5",
            why = "streaming no longer costs the time it did, and whole takes 7.7 GB"),
        Case("1.6.420 S25 Krea, killed by lmkd", 79, gb12, 7_570_000_000L, "krea2_turbo", 1024, 1024, expect = "budget=5",
            why = "whole: 7.57 GB free fell to 0.67 as the DiT loaded and Android closed the app before step 1"),
        Case("1.6.417 S25 Krea at 5 GiB", 79, gb12, 6_730_000_000L, "krea2_turbo", 1024, 1024, expect = "budget=4",
            why = "5 GiB from here left 0.95 GB; 4 GiB streams without waiting too"),
        Case("1.6.421 S25 Z-Image", 79, gb12, 7_500_000_000L, "z_image_turbo", 1024, 1024, expect = "budget=5 disk",
            why = "whole left 0.82 to 1.51 GB in seven sd-cli runs; 4 GiB streams in 80 s from a cool phone, whole takes about 77"),
        Case("1.6.421 S25 Ideogram, not measured", 79, gb12, 7_500_000_000L, "ideogram_4_turbo", 1024, 1024, expect = "budget=5",
            why = "Krea's size and Krea's rule; whole never measured, its own figure is open"),
        Case("1.6.420 S25 Krea with room", 79, gb12, 9_300_000_000L, "krea2_turbo", 1024, 1024, expect = "whole"),
        Case("1.6.197 S25 Ideogram", 79, gb12, 6 * gb, "ideogram_4_turbo", 1024, 1024, expect = "budget=2.75",
            why = "was 4, and it finished at 4 GiB from 6.0 GB free (327 s, 1.6.197); 2.75 is taken over from Ideogram 4.6's encoder, the same file, not measured here"),
        Case("1.6.285 S25 FLUX.1", 79, gb12, 7_300_000_000L, "flux1_dev", 1024, 1024, expect = "budget=4",
            why = "whole at 7.3 GB free was taken by lmkd"),
        Case("MINIMAX-H3 §7 3072²", 79, gb12, 7 * gb, "minimax_h3_image", 3072, 3072, expect = "budget=4"),
        // ── imports ──
        Case("Saved #7118 fp16 MOSS import", 79, gb12, 5_500_000_000L, "moss_image", 1024, 1024, importBytes = 10_200_000_000L,
            expect = "budget=4"),
        Case("Saved #7339 Q8 MOSS import", 79, gb12, 4_569L shl 20, "moss_image", 768, 1280, importBytes = 5 * gb, expect = "budget=4"),
        Case("S#7755 Klein 9B import", 79, gb12, 5_790L shl 20, "flux2_klein_9b", 768, 768, importBytes = 5_616_208_032L,
            expect = "budget=2 disk", why = "was whole: in parts it failed in 1.6.276, which set no all=disk; the same file renders in parts at 1024 with it"),
        // ── Klein 9B text to image on the NPU (S25, 1.6.501, 2027-01-01): whole it never fits a 12 GB phone ──
        Case("1.6.501, 2027-01-01 S25 Klein 9B, stopped at 1.40 GB", 79, gb12, 5_360_000_000L, "flux2_klein_9b", 1024, 1024, expect = "budget=2 disk",
            why = "whole, it had taken 4 GB while still loading; 4 GiB takes 4.12 and would leave 1.2"),
        Case("1.6.501, 2027-01-01 S25 Klein 9B, stopped at 0.97 GB", 79, gb12, 7_240_000_000L, "flux2_klein_9b", 1024, 1024, expect = "budget=4 disk",
            why = "whole, 6.3 GB were gone at the first step"),
        Case("1.6.501, 2027-01-01 S25 Klein 9B at 4 GiB", 79, gb12, 6_680_000_000L, "flux2_klein_9b", 1024, 1024, expect = "budget=4 disk",
            why = "30.6 s, 2.55 GB free at the lowest"),
        Case("1.6.501, 2027-01-01 S25 Klein 9B at 2 GiB", 79, gb12, 5_590_000_000L, "flux2_klein_9b", 1024, 1024, expect = "budget=2 disk",
            why = "2.61 GB taken, 2.98 free at the lowest: the same bytes as 4 GiB, 32.5 s; 2.75 took 3.57 and 33.6 s"),
        Case("1.6.501, 2027-01-01 S25 Klein 9B at 1.5 GiB", 79, gb12, 4_500_000_000L, "flux2_klein_9b", 1024, 1024, expect = "budget=1.5 disk",
            why = "2.09 GB taken from 6.15 free: the same bytes again, 32.6 s"),
        Case("1.6.501, 2027-01-01 Klein 9B, a larger picture", 79, gb12, 5 * gb, "flux2_klein_9b", 1280, 1280, expect = "budget=2.75 disk",
            why = "2 and 1.5 GiB are known to render at 1024 and no larger"),
        Case("1.6.501, 2027-01-01 Klein 9B edit, little free", 79, gb12, 5_300_000_000L, "flux2_klein_9b", 768, 1024, pictures = 2, expect = "budget=4 disk",
            why = "two pictures: a block with one alone needed 2,344 MB at 960x1024 (GitHub #35)"),
        Case("1.6.501, 2027-01-01 S25 Klein 9B edit of one picture, little free", 79, gb12, 5_300_000_000L, "flux2_klein_9b", 768, 1024, pictures = 1, expect = "budget=2.75 disk",
            why = "clean at 2.75: 3.22 GB taken from 6.08 free, 48.9 s"),
        Case("1.6.501, 2027-01-01 Klein 9B edit of one picture, larger", 79, gb12, 5_300_000_000L, "flux2_klein_9b", 1024, 1024, pictures = 1, expect = "budget=4 disk",
            why = "not measured"),
        Case("1.6.501, 2027-01-01 16 GB Klein 9B with room", 79, gb16, 10_300_000_000L, "flux2_klein_9b", 1024, 1024, expect = "whole"),
        Case("1.6.501, 2027-01-01 16 GB Klein 9B without", 79, gb16, 8 * gb, "flux2_klein_9b", 1024, 1024, expect = "budget=4 disk"),
        Case("1.6.501, 2027-01-01 16 GB Klein 9B, little free", 79, gb16, 5 * gb, "flux2_klein_9b", 1024, 1024, pictures = 1, expect = "budget=4 disk",
            why = "never less than the same edit gets on a 12 GB phone"),
        // ── video ──
        Case("1.6.163 S25 Wan 704x1280 5 s", 79, gb12, 6 * gb, "wan22_ti2v_turbo", 704, 1280, frames = 121,
            profile = WanVideoNode.TURBO, expect = "budget=4 disk"),
        Case("Saved #7101 16 GB 8 Elite Wan", 79, gb16, 9 * gb, "wan22_ti2v_turbo", 704, 1280, frames = 121,
            profile = WanVideoNode.TURBO, expect = "budget=4 disk", why = "3.4 GB of compute aborted resident"),
        Case("1.6.169 8 Gen 3 Wan noise", 75, gb12, 5 * gb, "wan22_ti2v_turbo", 832, 480, frames = 49,
            profile = WanVideoNode.TURBO, expect = "budget=2.75 disk", why = "resident it rendered noise"),
        Case("GitHub #59 16 GB stream switch", 79, gb16, 9 * gb, "wan22_ti2v_turbo", 832, 480, frames = 49,
            profile = WanVideoNode.TURBO, stream = true, expect = "budget=2.75 disk", why = "4 GiB still held it resident"),
        Case("audit 2026-11-30 §4.1, Wan learned", 75, gb12, 5 * gb, "wan22_ti2v_turbo", 832, 480, frames = 49,
            profile = WanVideoNode.TURBO, learnedCap = "2.25", expect = "budget=2.25 disk",
            why = "a clip that learned a smaller budget must launch with it"),
        Case("MINIMAX-H3 §5d H3 video", 79, gb12, 6 * gb, "minimax_h3_fast", 832, 480, frames = 73,
            profile = WanVideoNode.H3, expect = "budget=4.5 disk"),
        // ── budget step 2: one free-RAM rule on every RAM class (audit §6) ──
        Case("audit 2026-11-30 §4.6 Ideogram 16 GB", 79, gb16, 6 * gb, "ideogram_4_turbo", 1024, 1024, expect = "budget=2.75",
            why = "streamed since the audit (was 4); 2.75 is taken over from Ideogram 4.6's encoder, which goes in whole at 4 GiB (S25, 2026-12-31), not run on 16 GB"),
        Case("audit 2026-11-30 §4.6 Z-Image 16 GB", 79, gb16, 7 * gb, "z_image_turbo", 1024, 1024, expect = "budget=5 disk",
            why = "a budget only evicts with all=disk, which the backend does not give Z-Image"),
        Case("audit 2026-11-30 §4.6 Z-Image 16 GB with room", 79, gb16, 10 * gb, "z_image_turbo", 1024, 1024, expect = "whole nodisk"),
        Case("audit 2026-11-30 §4.6 NitroFusion 12 GB", 79, gb12, 7_500_000_000L, "nitrofusion2", 1024, 1024, expect = "budget=5",
            why = "its 7.2 GB Q8 DiT is bigger than Krea's, so its whole cost is scaled up from Krea's"),
        Case("audit 2026-11-30 step 2, fp16 MOSS import 16 GB", 79, gb16, 9 * gb, "moss_image", 1024, 1024,
            importBytes = 10_200_000_000L, expect = "budget=4 disk", why = "a 10.2 GB DiT whole on 9 GB free"),
        Case("audit 2026-11-30 step 2, Krea 16 GB unchanged", 79, gb16, 9_500_000_000L, "krea2_turbo", 1024, 1024, expect = "whole"),
        Case("audit 2026-11-30 §4.2, S25 1.6.359", 79, gb12, 6_700_000_000L, "flux2_klein_9b", 768, 1024, pictures = 2,
            expect = "budget=4 disk", why = "the 9B edit with a reference at 4 GiB rendered in 167 s, 2.56 GB free at the " +
                "lowest; whole, its img2img was killed by lmkd 18 s in (6.0 GB free at launch)"),
        // ── Klein 4B text to image, GitHub #170 (measured on the S25 2026-12-09: ~4.58 GB + ~0.66 GB a megapixel) ──
        Case("GitHub #170 Z Fold7 SM8850", 81, gb12, 5_692L shl 20, "flux2_klein_4b", 1024, 1024, expect = "budget=2.75 disk",
            why = "whole, 1024² took it from 5.4 GB free to 534 MB and lmkd closed the app"),
        Case("GitHub #170, room for it whole", 81, gb16, 9 * gb, "flux2_klein_4b", 1024, 1024, expect = "whole nodisk"),
        // ── Klein 9B on the GPU route, GitHub #105 (S25, 2026-12-13, 512x768 4 steps) ──
        Case("GitHub #105 S25 GPU streamed", 79, gb12, 7_140_000_000L, "flux2_klein_9b", 512, 768, gpu = true,
            expect = "budget=2.75 disk", why = "streamed it rendered in 299 s, 2.68 GB free at the lowest, kgsl 3.53 GB; " +
                "whole (no budget, as the plan gave it), every segment stayed on the GPU and lmkd killed the app in step 1"),
        Case("GitHub #105 8s Gen 4 GPU streamed", 73, gb16, 10 * gb, "flux2_klein_9b", 512, 768, gpu = true,
            expect = "budget=2.75 disk", why = "the v73 1.5 is the NPU's map; on the GPU 2.75 is what was measured"),
        // ── TG-030: a FLUX.2 import bigger than the built-in Klein 9B (a 16 GB SM8850, 1.6.389, report Saved #9173) ──
        Case("TG-030 1.6.389 Klein 9B Q8_0 import edit 16 GB", 81, gb16, 10_310_000_000L, "flux2_klein_9b", 768, 960, pictures = 1,
            importBytes = 9_978_284_192L, expect = "budget=4 disk",
            why = "whole, Android killed it loading the 9.5 GB DiT from 10.3 GB free; up to 1.6.364 the import rule streamed it"),
        Case("TG-030 1.6.389 Klein 9B Q8_0 import text to image 16 GB", 81, gb16, 10_310_000_000L, "flux2_klein_9b", 1024, 1024,
            importBytes = 9_978_284_192L, expect = "budget=4 disk", why = "the same import without a picture: the same rule"),
        Case("TG-030 1.6.389 Klein 9B Q8_0 import with room", 81, gb16, 13_500_000_000L, "flux2_klein_9b", 1024, 1024,
            importBytes = 9_978_284_192L, expect = "whole", why = "DiT + overhead + floor fit what is free: full speed"),
        // ── Klein 4B whole, its encoder released (S25, 2026-12-19: 5.82 GB at 1024²; with the encoder loaded 7.20, 0.67 GB left) ──
        Case("1.6.422 S25 Klein 4B whole in the app", 79, gb12, 7_900_000_000L, "flux2_klein_4b", 1024, 1024, expect = "whole nodisk",
            why = "it left 2.08 GB free"),
        Case("1.6.422 S25 Klein 4B with less free", 79, gb12, 7_300_000_000L, "flux2_klein_4b", 1024, 1024, expect = "budget=2.75 disk",
            why = "the old cost, 5.27 GB, held it whole here with 1.5 GB left, under the floor"),
        // ── MOSS stays loaded between pictures (`dit/171`; S25, 2026-12-19: 3.3 s of 46 went to reading its DiT again) ──
        Case("1.6.420 S25 MOSS in the app", 79, gb12, 7_400_000_000L, "moss_image_4step", 1024, 1024, expect = "whole keep"),
        Case("1.6.420 MOSS short of memory", 79, gb12, 5_500_000_000L, "moss_image_4step", 1024, 1024, expect = "whole nokeep",
            why = "the decode would run beside the DiT"),
        Case("1.6.420 MOSS below v79", 75, gb12, 7_400_000_000L, "moss_image_4step", 1024, 1024, expect = "budget=2.75 nokeep",
            why = "one NPU session maps ~3.1 GB there"),
        Case("1.6.420 a streamed MOSS import", 79, gb16, 9 * gb, "moss_image", 1024, 1024, importBytes = 10_200_000_000L,
            expect = "budget=4 nokeep", why = "a budget evicts as it goes"),
        Case("1.6.420 Krea is not kept", 79, gb16, 12 * gb, "krea2_turbo", 1024, 1024, expect = "whole nokeep", why = "not measured"),
        // ── SnapRef on Anima (S25, 2026-12-20: up to 4.34 GB at 512x768, 4.39 at 1024², `dit/190`) ──
        Case("GitHub #182 S25 a character at 512x768", 79, gb12, 6_430_000_000L, "anima_turbo_1_1", 512, 768, pictures = 1, snapRef = 1,
            expect = "whole nodisk", why = "it left 2.50 GB free"),
        Case("GitHub #182 S25 a character at 512x768, less free", 79, gb12, 5_800_000_000L, "anima_turbo_1_1", 512, 768, pictures = 1, snapRef = 1,
            expect = "budget=2 disk", why = "whole, it went under 2 GB free and was stopped"),
        Case("GitHub #182 S25 a character at 1024", 79, gb12, 6_900_000_000L, "anima_turbo_1_1", 1024, 1024, pictures = 1, snapRef = 1,
            expect = "whole nodisk", why = "it left 3.12 GB free"),
        Case("GitHub #182 S25 a character at 1024, less free", 79, gb12, 6_550_000_000L, "anima_turbo_1_1", 1024, 1024, pictures = 1, snapRef = 1,
            expect = "budget=2 disk", why = "whole, a run that started here left 2.16 GB, too close to the floor"),
        Case("SNAPREF.md §7 two characters at 512x768", 79, gb12, 7_000_000_000L, "anima_turbo_1_1", 512, 768, pictures = 2, snapRef = 2, expect = "whole nodisk"),
        Case("SNAPREF.md §7 two characters, where one still loads whole", 79, gb12, 6_600_000_000L, "anima_turbo_1_1", 512, 768, pictures = 2, snapRef = 2,
            expect = "budget=2 disk", why = "a second picture's K and V and the two branches come on top"),
        Case("GitHub #182 plain Anima is not gated", 79, gb12, 4 * gb, "anima_turbo_1_1", 1024, 1024, expect = "whole nodisk",
            why = "the gate is the reference's alone: plain Anima's launch did not change"),
        // ── GitHub #206: an import of a family with measured costs counts its own size (a 16 GB 8 Elite, 1.6.440) ──
        Case("GitHub #206 INT8 Krea 2 import 16 GB", 79, gb16, 10_755L shl 20, "krea2_turbo", 1024, 1024, importBytes = 14_563_100_000L,
            expect = "budget=5", why = "it counted as the built-in's 6.8 GB, loaded whole and Android closed the app as the DiT " +
                "loaded; the same model streamed at 5 GiB finished in 2m10s"),
        Case("GitHub #206 the same import at its crash", 79, gb16, 9_346L shl 20, "krea2_turbo", 1024, 1024, importBytes = 14_563_100_000L,
            expect = "budget=5", why = "the crash report's own free RAM when it loaded whole"),
        Case("GitHub #206 the built-in Krea from the same free RAM", 79, gb16, 10_755L shl 20, "krea2_turbo", 1024, 1024,
            expect = "whole", why = "unchanged"),
        Case("GitHub #206 a Krea import no bigger than the built-in", 79, gb16, 10_755L shl 20, "krea2_turbo", 1024, 1024,
            importBytes = 6_837_146_720L, expect = "whole"),
        Case("GitHub #206 sibling, INT8 Fibo import 16 GB", 79, gb16, 10_755L shl 20, "fibo2_edit_turbo", 1024, 1024,
            importBytes = 13_000_000_000L, expect = "budget=4", why = "Fibo ignored an import's size too; reasoned, no report"),
        Case("GitHub #206 sibling, INT8 FLUX.1 import 16 GB", 79, gb16, 13_000_000_000L, "flux1_dev", 1024, 1024,
            importBytes = 12_700_000_000L, expect = "budget=4", why = "FLUX.1 ignored it too; reasoned, no report"),
        // ── Ideogram 4.6 (experimental): Krea 2's costs until its own are read off a phone; an edit is judged as text to image is ──
        Case("1.6.500 Ideogram 4.6, 12 GB", 79, gb12, 6 * gb, "ideogram_46_dev", 768, 768, expect = "budget=2.75 disk tile=16",
            why = "4.6 at 4 GiB took 4.3 GB: an edit from 6.20 GB free left 1.90, a start from 4.96 was stopped at 1.48 (S25, 2026-12-31; was 4, never run)"),
        Case("1.6.500 Ideogram 4.6, 12 GB short of memory", 79, gb12, 4_964_000_000L, "ideogram_46_dev", 768, 768, expect = "budget=2.75 disk tile=16",
            why = "at 4 GiB the 4,073 MB encoder went in whole and left 1.48 GB (S25, 2026-12-31)"),
        Case("1.6.500 Ideogram 4.6, 12 GB just under the 4 GiB line", 79, gb12, 6_190_000_000L, "ideogram_46_dev", 768, 768, expect = "budget=2.75 disk tile=16"),
        Case("1.6.500 Ideogram 4.6, 12 GB on the 4 GiB line", 79, gb12, 6_200_000_000L, "ideogram_46_dev", 768, 768, expect = "budget=4 disk tile=16"),
        Case("1.6.500 Ideogram 4, 12 GB short of memory", 79, gb12, 4_964_000_000L, "ideogram_4_turbo", 768, 768, expect = "budget=2.75",
            why = "the same encoder as Ideogram 4.6"),
        Case("1.6.500 Ideogram 4, 16 GB short of memory", 79, gb16, 4_964_000_000L, "ideogram_4_turbo", 768, 768, expect = "budget=2.75"),
        Case("1.6.500 Ideogram 4.6, 12 GB, an edit", 79, gb12, 6 * gb, "ideogram_46_dev", 768, 768, pictures = 1, expect = "budget=2.75 disk tile=16",
            why = "4.6 at 4 GiB took 4.3 GB: an edit from 6.20 GB free left 1.90, a start from 4.96 was stopped at 1.48 (S25, 2026-12-31; was 4, never run)"),
        Case("1.6.500 Ideogram 4.6, 12 GB, two pictures", 79, gb12, 6 * gb, "ideogram_46_dev", 768, 768, pictures = 2, expect = "budget=2.75 disk tile=16",
            why = "4.6 at 4 GiB took 4.3 GB: an edit from 6.20 GB free left 1.90, a start from 4.96 was stopped at 1.48 (S25, 2026-12-31; was 4, never run)"),
        Case("1.6.500 Ideogram 4.6, 8 Gen 3, an edit", 75, gb12, 5 * gb, "ideogram_46_dev", 768, 768, pictures = 1, expect = "budget=2.75 disk tile=16 refcap"),
        Case("1.6.500 Ideogram 4.6, 8 Gen 3, two pictures", 75, gb12, 5 * gb, "ideogram_46_dev", 768, 768, pictures = 2, expect = "budget=2.75 disk tile=16 refcap"),
        Case("1.6.500 Ideogram 4.6, 8 Gen 2", 73, gb12, 5 * gb, "ideogram_46_dev", 768, 768, expect = "budget=2.0 disk tile=16 refcap",
            why = "the S25 held to it: 2,031 MB on the NPU at the most, 4.1 GB free at the lowest (2026-12-31)"),
        Case("1.6.500 Ideogram 4.6, 8 Gen 2, an edit", 73, gb12, 5 * gb, "ideogram_46_dev", 768, 768, pictures = 1, expect = "budget=2.0 disk tile=16 refcap"),
        Case("1.6.500 Ideogram 4.6, 16 GB short of memory", 79, gb16, 7_900_000_000L, "ideogram_46_dev", 768, 768, expect = "budget=5 disk tile=16"),
        // ── The Krea edits: Krea 2's costs with a LoRA more ──
        Case("GitHub #240 Krea 2 Edit, 12 GB, an edit", 79, gb12, 6_730_000_000L, "krea2_edit", 768, 768, pictures = 1, expect = "budget=2.75",
            why = "1.6.501, 2027-01-01, S25: 138 s against 137 at 4 GiB, the same bytes, and less memory (was 4, reckoned)"),
        Case("GitHub #240 Krea 2 Identity Edit, 12 GB with room, an edit", 79, gb12, 10 * gb, "krea2_identity_edit", 768, 768, pictures = 1, expect = "budget=2.75", why = "never whole: more room bought no time"),
        Case("1.6.502 Krea 2 Edit, 12 GB, an edit at 1024x1024", 79, gb12, 6_490_000_000L, "krea2_edit", 1024, 1024, pictures = 1, expect = "budget=4 disk",
            why = "S25, 2027-01-02, outside the app: 237 s, 4.62 GB taken, clean"),
        Case("1.6.502 Krea 2 Identity Edit, 12 GB, an edit at 1024x1024", 79, gb12, 6_720_000_000L, "krea2_identity_edit", 1024, 1024, pictures = 1, expect = "budget=4 disk",
            why = "S25, 2027-01-02, outside the app: 238 s, 4.64 GB taken, clean"),
        Case("1.6.502 Krea 2 Edit, 12 GB with room, an edit at 1024x1024", 79, gb12, 10 * gb, "krea2_edit", 1024, 1024, pictures = 1, expect = "budget=4 disk", why = "never whole, as at 768x768"),
        Case("1.6.502 Krea 2 Edit, 16 GB, an edit at 1024x1024", 79, gb16, 12 * gb, "krea2_edit", 1024, 1024, pictures = 1, expect = "budget=4 disk", why = "the larger costs were measured without a photo; not run on 16 GB"),
        Case("GitHub #240 Krea 2 Edit, 12 GB, no photo", 79, gb12, 6_730_000_000L, "krea2_edit", 1024, 1024, expect = "budget=2.75", why = "fewer tokens than an edit at 768x768; reckoned"),
        Case("GitHub #240 Krea 2 Edit, 12 GB, no photo, large", 79, gb12, 6_730_000_000L, "krea2_edit", 1536, 1536, expect = "budget=4", why = "2.75 is reckoned to end near 2 MP: Krea 2's rule as it was"),
        Case("1.6.501 Krea 2 at 2048x2048, 12 GB", 79, gb12, 6_600_000_000L, "krea2_turbo", 2048, 2048, expect = "budget=4.25", why = "4 GiB was 8 MB short (S25, 2027-01-01)"),
        Case("1.6.501 Krea 2 image to image at 2048x2048, 12 GB", 79, gb12, 6_600_000_000L, "krea2_turbo", 2048, 2048, pictures = 1, expect = "budget=4.25", why = "the same size of picture"),
        Case("1.6.501 Krea 2 at 2048x2048, 12 GB, short of memory", 79, gb12, 6_200_000_000L, "krea2_turbo", 2048, 2048, expect = "budget=4", why = "no room for 4.25: refused, with the size that fits"),
        Case("1.6.501 Krea 2 at 1792x1792, 12 GB", 79, gb12, 6_200_000_000L, "krea2_turbo", 1792, 1792, expect = "budget=4", why = "fits 4 GiB"),
        Case("1.6.501 Krea 2 at 2048x2048, 12 GB, room for 5 GiB", 79, gb12, 7_100_000_000L, "krea2_turbo", 2048, 2048, expect = "budget=4.25", why = "5 GiB was measured at 1024x1024 alone"),
        Case("1.6.501 Krea 2 at 2048x2048, 16 GB, room for it whole", 79, gb16, 11_000_000_000L, "krea2_turbo", 2048, 2048, expect = "budget=4.25", why = "whole it would take about 11 GB at this size, reckoned"),
        Case("GitHub #240 Krea 2 Edit, 12 GB, no photo, 2048x2048", 79, gb12, 6_600_000_000L, "krea2_edit", 2048, 2048, expect = "budget=4.25", why = "as Krea 2"),
        Case("1.6.501 Krea 2 at 2048x2048, 8 Gen 2", 73, gb12, 7_100_000_000L, "krea2_turbo", 2048, 2048, expect = "budget=2.0 disk", why = "the chip's own"),
        Case("GitHub #240 Krea 2 Edit, 16 GB, an edit", 79, gb16, 7_900_000_000L, "krea2_edit", 768, 768, pictures = 1, expect = "budget=5", why = "as Krea 2; no edit was run on a 16 GB phone"),
        Case("GitHub #240 Krea 2 Edit, 8 Gen 3, an edit", 75, gb12, 5 * gb, "krea2_edit", 768, 768, pictures = 1, expect = "budget=2.75 disk", why = "reckoned, not run"),
        Case("GitHub #240 Krea 2 Identity Edit, 8 Gen 2, an edit", 73, gb12, 5 * gb, "krea2_identity_edit", 640, 640, pictures = 1, expect = "budget=2.0 disk", why = "reckoned, not run"),
        Case("1.6.500 Ideogram 4.6, 16 GB with room", 79, gb16, 10 * gb, "ideogram_46_dev", 768, 768, expect = "whole"),
    )

    private fun planOf(c: Case): DitMemoryPlan.Plan {
        val base = ModelCatalog.byId(c.model) ?: error("${c.source}: no model ${c.model}")
        val spec = if (c.importBytes > 0) base.copy(isCustom = true) else base
        val clip = c.profile?.let { DitMemoryPlan.Clip(WanVideoNode.pinnedBytes(c.w, c.h, c.frames, it), it, c.stream) }
        return DitMemoryPlan.plan(
            DitMemoryPlan.Request(spec, spec.family, c.w, c.h, c.pictures, clip, c.importBytes, c.gpuWhole, gpu = c.gpu, snapRef = c.snapRef),
            DitMemoryPlan.Device(c.arch, known = true, ramBytes = c.ramBytes, availBytes = c.availBytes),
            c.learnedCap,
        )
    }

    private fun failure(c: Case, p: DitMemoryPlan.Plan): String? {
        val b = p.budget?.toDouble()
        for (t in c.expect.split(' ').filter { it.isNotBlank() }) {
            val ok = when {
                t == "whole" -> b == null
                t == "disk" -> p.allDisk
                t == "nodisk" -> !p.allDisk
                t == "refcap" -> p.refCapPixels != null
                t == "keep" -> p.keepDit
                t == "nokeep" -> !p.keepDit
                t.startsWith("tile=") -> p.vaeTile == t.substringAfter('=').toInt()
                t.startsWith("budget<=") -> b != null && b <= t.substringAfter("<=").toDouble()
                t.startsWith("budget>=") -> b != null && b >= t.substringAfter(">=").toDouble()
                t.startsWith("budget=") -> b != null && b == t.substringAfter('=').toDouble()
                else -> error("${c.source}: unknown expectation $t")
            }
            if (!ok) return "${c.source} (${c.model} ${c.w}x${c.h}, v${c.arch}): expected '$t', got $p. ${c.why}"
        }
        return null
    }

    /** ⭐ 1.6.486: which launches hold nothing of their model between pictures ([DitMemoryPlan.dropsParts]). Our MOSS on the NPU only. */
    @Test
    fun onlyOurMossDropsEveryPart() {
        fun p(model: String, avail: Long, arch: Int = 79, ram: Long = gb12, import: Long = 0L, gpu: Boolean = false) =
            planOf(Case("drops", arch, ram, avail, model, 512, 512, importBytes = import, gpu = gpu, expect = ""))
        for (m in listOf("moss_image", "moss_image_4step", "moss_image_4step_fast")) {
            // The DiT this entry downloads, and 2.5 GB of room.
            val needs = ModelCatalog.byId(m)!!.files.first { it.name == "dit.gguf" }.bytes + 2_500_000_000L
            val low = p(m, 4_500_000_000L)
            assertTrue(m, low.dropsParts && !low.keepDit)
            assertEquals("$m needs its DiT and the room", needs, low.keepNeeds)
            assertTrue("$m at exactly that is kept", p(m, needs).keepDit)
            assertFalse("$m one byte under is not", p(m, needs - 1).keepDit)
        }
        assertFalse("below v79 it streams", p("moss_image_4step", 4_500_000_000L, arch = 75).dropsParts)
        assertFalse("the GPU route was not measured", p("moss_image_4step", 4_500_000_000L, gpu = true).dropsParts)
        assertFalse("an import keeps the count by its files", p("moss_image", 4_500_000_000L, import = 3_300_000_000L).dropsParts)
        for (m in listOf("qwen_image_2_1_turbo", "krea2_turbo", "flux2_klein_4b", "flux2_klein_9b", "z_image_turbo", "anima_turbo_1_1")) {
            val other = p(m, 4_500_000_000L)
            assertFalse("$m: not measured, counted as before", other.dropsParts)
            assertEquals("$m has no sentence either", null, other.keepNeeds)
        }
    }

    @Test
    fun everyReportedCaseStillHolds() {
        assertTrue("the table seeds about 25 reports", cases.size >= 25)
        val failures = cases.mapNotNull { failure(it, planOf(it)) }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    /** ⭐ Audit §4 item 4: H3 Image's area follows the budget it launches at, so an 8 Gen 3 is not offered 4K. */
    @Test
    fun h3ImageAreaFollowsItsBudget() {
        assertEquals("v79's 4 GiB keeps 3072²", ModelCatalog.H3_IMAGE_MAX_PIXELS, DitMemoryPlan.h3ImageMaxPixels("4"))
        assertEquals("whole: the cap", ModelCatalog.H3_IMAGE_MAX_PIXELS, DitMemoryPlan.h3ImageMaxPixels(null))
        val v75 = DitMemoryPlan.h3ImageMaxPixels("2.75")
        assertTrue("v75 2.75: not 4K 16:9 ($v75)", v75 < 3840 * 2160)
        assertTrue("v75 2.75: 2432² still ($v75)", v75 >= 2432 * 2432)
        // One block at the offered area fits the budget with room: 363 MB a megapixel + 361 MB.
        assertTrue(363.0 * v75 / 1e6 + 361 <= 2.75 * 1024)
        assertTrue("a learned 1.75 shrinks it again", DitMemoryPlan.h3ImageMaxPixels("1.75") < v75)
    }

    @Test
    fun rowsNameAReportAndNoPerson() {
        // ⚠ The repo is public: a source is a report number, a version or a doc section.
        for (c in cases) assertTrue(c.source, Regex("#\\d+|\\d\\.\\d+\\.\\d+|§|audit").containsMatchIn(c.source))
        for (s in sequences) assertTrue(s.source, Regex("#\\d+|\\d\\.\\d+\\.\\d+|§|audit").containsMatchIn(s.source))
    }

    // ───────────────────────── learning SEQUENCES (append-only, like [cases]) ─────────────────────────

    /**
     * One render of a sequence: [lines] are the engine's own (empty = it rendered), [afterAbnormal] that the launch
     * followed a Cancel or a crash ([BackendProcess.endWasAbnormal]).
     */
    private data class Render(val lines: List<String> = emptyList(), val afterAbnormal: Boolean = false, val died: Boolean = false)

    /**
     * ⭐ A phone's learned budget through a run of renders, each launched by the whole plan and each failure read by
     * [npuSpaceRefused] through [DeviceProbe.Learned], the state the app keeps per model. `expectBudget` is the budget
     * the NEXT launch gets; `expectSaid`, words the last failure must say (empty: it rendered).
     */
    private data class Sequence(
        val source: String,
        val arch: Int,
        val model: String,
        val w: Int,
        val h: Int,
        val start: DeviceProbe.Learned,
        val renders: List<Render>,
        val expectBudget: String,
        val expectSaid: String = "",
        val why: String = "",
    )

    private val mapFailed = listOf(
        "Req Rcvd: P:[prompt removed] NP:[prompt removed] S:4 CFG:1",
        " 27215.8ms [ ERROR ] [dit] util.cpp:634  - ggml-hex: HTP0 buffer mapping failed : domain_id 3 size 45096960 fd 30 error 0x00000200",
        " 27231.8ms [ ERROR ] [dit] model_manager.cpp:861  - model manager alloc params backend buffer failed, size = 43.00MB",
        " 27907.0ms [ ERROR ] [dit] ggml_runner.cpp:875  - flux segment 8/34 (flux.double_blocks.6) failed during weight preparation",
    )

    /** ⭐ GitHub #154, 1.6.369, 18:58: at 1.75 the first double block needed 1,177.16 MB of the 1,140 left (652 MB held). */
    private val short175 = listOf(
        "Req Rcvd: P:[prompt removed] NP:[prompt removed] S:4 CFG:1",
        " 16927.2ms [ ERROR ] [dit] model_manager.cpp:1748 - model manager cannot make enough memory available on HTP0: " +
            "need 1094.53 MB device / 1177.16 MB budget, available 17592186044416.00 MB device / 1140.00 MB budget",
        " 16927.3ms [ ERROR ] [dit] ggml_runner.cpp:875  - flux segment 2/34 (flux.double_blocks.0) failed during weight preparation",
    )

    /** ⭐ GitHub #154, 1.6.369, 19:06 (the error report): passing shortfalls on the double blocks, the fatal one last. */
    private val short1786 = listOf(
        "Req Rcvd: P:[prompt removed] NP:[prompt removed] S:4 CFG:1",
        " 16927.2ms [ ERROR ] [dit] model_manager.cpp:1748 - model manager cannot make enough memory available on HTP0: " +
            "need 335.53 MB device / 1177.16 MB budget, available 17592186044416.00 MB device / 1177.16 MB budget",
        " 18490.2ms [ ERROR ] [dit] model_manager.cpp:1748 - model manager cannot make enough memory available on HTP0: " +
            "need 335.53 MB device / 1239.49 MB budget, available 17592186044416.00 MB device / 1177.16 MB budget",
        " 26291.2ms [ ERROR ] [dit] model_manager.cpp:1748 - model manager cannot make enough memory available on HTP0: " +
            "need 295.53 MB device / 1199.49 MB budget, available 17592186044416.00 MB device / 1177.16 MB budget",
        " 27080.3ms [ ERROR ] [dit] model_manager.cpp:1748 - model manager cannot make enough memory available on HTP0: " +
            "need 1718.02 MB device / 1853.10 MB budget, available 17592186044416.00 MB device / 1829.16 MB budget",
        " 27080.3ms [ ERROR ] [dit] ggml_runner.cpp:875  - flux segment 10/34 (flux.single_blocks.0) failed during weight preparation",
    )

    private val rendered = Render()

    private val sequences = listOf(
        Sequence("GitHub #154 1.6.369 18:52-19:06", 75, "flux2_klein_9b", 512, 768, DeviceProbe.Learned(),
            listOf(rendered, Render(mapFailed), Render(short175), Render(mapFailed), Render(short1786)),
            expectBudget = "2.25", expectSaid = "2.25 GiB",
            why = "after a step-down to 1.786 the single block's 23.94 MB shortfall must lift it back to the 2.25 that rendered"),
        Sequence("GitHub #154 1.6.369 20:35-20:55", 75, "flux2_klein_9b", 512, 704, DeviceProbe.Learned(),
            listOf(rendered, rendered, rendered, rendered, Render(mapFailed, afterAbnormal = true)),
            expectBudget = "2.25", expectSaid = "Run again",
            why = "the first run after a Cancel failed to map: restart and run again, never a smaller budget"),
    )

    @Test
    fun everyLearningSequenceEndsWhereItShould() {
        val failures = sequences.mapNotNull { s ->
            val spec = ModelCatalog.byId(s.model) ?: error("${s.source}: no model ${s.model}")
            val device = DitMemoryPlan.Device(s.arch, known = true, ramBytes = gb12, availBytes = 6 * gb)
            val ceiling = DitMemoryPlan.lowArchDitBudget(spec, s.arch)
            fun launched(l: DeviceProbe.Learned) =
                DitMemoryPlan.plan(DitMemoryPlan.Request(spec, spec.family, s.w, s.h), device, l.cap).budget
            var l = s.start
            var said: String? = null
            for (r in s.renders) {
                val at = launched(l)
                if (r.lines.isEmpty()) { l = l.rendered(at); said = null; continue }
                said = npuSpaceRefused(
                    "DiT generation failed: generate_image failed", r.lines, died = r.died,
                    lift = { short -> l.lifted(at, short, ceiling)?.also { l = it }?.cap },
                    learn = { l.lowered(at)?.also { l = it }?.cap },
                    afterAbnormalEnd = { r.afterAbnormal },
                )
            }
            val next = launched(l)
            when {
                next?.toDouble() != s.expectBudget.toDouble() -> "${s.source}: next launch at $next, expected ${s.expectBudget} ($l). ${s.why}"
                s.expectSaid.isNotEmpty() && said?.contains(s.expectSaid) != true -> "${s.source}: said \"$said\". ${s.why}"
                else -> null
            }
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    /** ⭐ 2026-12-26: which clips let their DiT go before the decode ([DitMemoryPlan.Plan.releaseDit]): the 5B, held whole, under 16 GB. */
    @Test
    fun aFiveBillionClipHeldWholeLetsItsDitGoBeforeTheDecode() {
        val wan = com.abrah.nightmare.npu.WanVideoNode
        fun p(spec: ModelSpec, w: Int, h: Int, frames: Int, arch: Int = 79, ram: Long = 11L shl 30, prof: com.abrah.nightmare.npu.WanVideoNode.WanProfile = wan.TURBO, stream: Boolean = false, max: String? = null) =
            DitMemoryPlan.plan(
                DitMemoryPlan.Request(spec, clip = DitMemoryPlan.Clip(wan.pinnedBytes(w, h, frames, prof), prof, stream)),
                DitMemoryPlan.Device(arch, true, ram), maxVramOverride = max,
            )
        listOf(ModelCatalog.WAN22, ModelCatalog.WAN22_FUN).forEach { m ->
            p(m, 832, 480, 121).let { assertTrue(m.id, it.releaseDit && it.budget == null && !it.allDisk) }
            assertTrue("a launch serves short clips too", p(m, 832, 480, 25).releaseDit)
            assertFalse("16 GB holds both", p(m, 832, 480, 121, ram = 15L shl 30).releaseDit)
            // ⚠ Streamed: `all=disk` lets it go anyway, and the launch passes one of the two.
            listOf(p(m, 1280, 704, 121), p(m, 832, 480, 49, stream = true), p(m, 832, 480, 49, arch = 75), p(m, 832, 480, 49, arch = 73))
                .forEach { assertTrue("${m.id} streams", it.allDisk && !it.releaseDit) }
            assertFalse("a diagnostic budget is left as it is", p(m, 832, 480, 49, max = "3").releaseDit)
        }
        assertFalse("1.4 GB, its own decoder", p(ModelCatalog.WAN21_NSFW13, 832, 480, 33, prof = wan.NSFW13).releaseDit)
        assertFalse("always streamed", p(ModelCatalog.WAN22_A14B, 832, 480, 49, prof = wan.A14B).releaseDit)
        ModelCatalog.builtIn.filter { it.isDit && it.family != Family.WAN }.forEach {
            assertFalse(it.id, DitMemoryPlan.plan(DitMemoryPlan.Request(it, width = 1024, height = 1024), DitMemoryPlan.Device(79, true, 11L shl 30, 8_000_000_000L)).releaseDit)
        }
    }
}
