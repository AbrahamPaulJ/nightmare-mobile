package com.abrah.nightmare

import com.abrah.nightmare.npu.WanVideoNode
import org.junit.Assert.assertEquals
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
 * (`all=disk`), `nodisk`, `tile=16`, `refcap` (the reference cap below v79). Rows cite a report, never a person.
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
        val expect: String,
        val why: String = "",
    )

    private val gb = 1_000_000_000L
    private val gb8 = 7L shl 30
    private val gb12 = 11L shl 30
    private val gb16 = 15L shl 30

    private val cases = listOf(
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
        Case("GitHub #161 S25 Ultra", 79, gb12, 5 * gb, "flux2_klein_4b", 960, 1344, pictures = 1, expect = "budget=4 disk tile=16"),
        Case("1.6.226 S25", 79, gb12, 6 * gb, "flux2_klein_4b", 576, 1024, pictures = 1, expect = "budget=4 disk",
            why = "reaped unbudgeted at 6.3 GB free"),
        Case("1.6.226 S25, 512² edit", 79, gb12, 6 * gb, "flux2_klein_4b", 512, 512, pictures = 1, expect = "whole nodisk",
            why = "renders unbudgeted in 20 s"),
        Case("Saved #7754 16 GB Krea", 79, gb16, 7_900_000_000L, "krea2_turbo", 1024, 1024, expect = "budget=5"),
        Case("Saved #7440 16 GB Fibo", 79, gb16, 7_000_000_000L, "fibo2_edit_turbo", 1024, 1024, expect = "budget=4"),
        Case("Saved #7193 12 GB realme", 79, gb12, 4_600_000_000L, "z_image_turbo", 1024, 1024, expect = "budget=4 disk"),
        Case("1.6.270 S25 GPU route", 79, gb12, 4_600_000_000L, "z_image_turbo", 1024, 1024, gpuWhole = true,
            expect = "whole nodisk", why = "a streamed GPU step took 99 s"),
        Case("1.6.177 S25 Krea", 79, gb12, 5_360_000_000L, "krea2_turbo", 1024, 1024, expect = "budget=4"),
        Case("1.6.177 12 GB tester Krea", 79, gb12, 7_500_000_000L, "krea2_turbo", 1024, 1024, expect = "whole",
            why = "the 1.6.160 fixed 4 GiB had slowed this phone from 3-4 min to 8"),
        Case("1.6.197 S25 Ideogram", 79, gb12, 6 * gb, "ideogram_4_turbo", 1024, 1024, expect = "budget=4"),
        Case("1.6.285 S25 FLUX.1", 79, gb12, 7_300_000_000L, "flux1_dev", 1024, 1024, expect = "budget=4",
            why = "whole at 7.3 GB free was taken by lmkd"),
        Case("MINIMAX-H3 §7 3072²", 79, gb12, 7 * gb, "minimax_h3_image", 3072, 3072, expect = "budget=4"),
        // ── imports ──
        Case("Saved #7118 fp16 MOSS import", 79, gb12, 5_500_000_000L, "moss_image", 1024, 1024, importBytes = 10_200_000_000L,
            expect = "budget=4"),
        Case("Saved #7339 Q8 MOSS import", 79, gb12, 4_569L shl 20, "moss_image", 768, 1280, importBytes = 5 * gb, expect = "budget=4"),
        Case("S#7755 Klein 9B import", 79, gb12, 5_790L shl 20, "flux2_klein_9b", 768, 768, importBytes = 5_616_208_032L,
            expect = "whole", why = "streamed at 4 and 5 GiB it failed; whole it renders"),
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
        Case("audit 2026-11-30 §4.6 Ideogram 16 GB", 79, gb16, 6 * gb, "ideogram_4_turbo", 1024, 1024, expect = "budget=4",
            why = "Krea-sized and unbudgeted on 16 GB; 16 GB phones reported 0.5-0.9 GB left with Krea and Fibo whole"),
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
    )

    private fun planOf(c: Case): DitMemoryPlan.Plan {
        val base = ModelCatalog.byId(c.model) ?: error("${c.source}: no model ${c.model}")
        val spec = if (c.importBytes > 0) base.copy(isCustom = true) else base
        val clip = c.profile?.let { DitMemoryPlan.Clip(WanVideoNode.pinnedBytes(c.w, c.h, c.frames, it), it, c.stream) }
        return DitMemoryPlan.plan(
            DitMemoryPlan.Request(spec, spec.family, c.w, c.h, c.pictures, clip, c.importBytes, c.gpuWhole),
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
    }
}
