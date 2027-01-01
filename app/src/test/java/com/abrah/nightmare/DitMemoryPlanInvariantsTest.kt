package com.abrah.nightmare

import com.abrah.nightmare.npu.H3Node
import com.abrah.nightmare.npu.WanA14Node
import com.abrah.nightmare.npu.WanFunNode
import com.abrah.nightmare.npu.WanNsfw13Node
import com.abrah.nightmare.npu.WanVideoNode
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ⭐⭐ Rules [DitMemoryPlan.plan] keeps for EVERY phone and model, over a grid (archs 69/73/75/79/81 and an unknown chip,
 * RAM 8/12/16/24 GB, free RAM 1-18 GB, every DiT in the catalogue at its start size and its largest, a picture read or
 * not, every video model at its default and largest clip, three imports). The 2026-11-30 budget audit's §7: the case
 * table ([DitMemoryPlanCasesTest]) holds the reports; this holds what no report may break.
 *
 * ⚠ A rule today's logic breaks is listed in [KNOWN_EXCEPTIONS] with its reason, never loosened in the check.
 */
class DitMemoryPlanInvariantsTest {

    private val archs = listOf(69 to true, 73 to true, 75 to true, 79 to true, 81 to true, 68 to false)
    private val rams = listOf(7L shl 30, 11L shl 30, 15L shl 30, 22L shl 30)
    // ⚠ Trimmed (budget step 2: the grid cost 12 s of the 3-minute suite): a point either side of every free-RAM threshold.
    private val avails = listOf(1, 3, 4.5, 6, 6.3, 7, 7.5, 8, 9, 10, 13, 18).map { (it.toDouble() * 1e9).toLong() }
    private val caps = listOf(null, "1.25", "1.75", "2.25", "2.75")

    /** ⭐ One request shape: a model at a size, and how to build its request on a chip of a given arch. */
    private data class Shape(val label: String, val family: Family?, val build: (arch: Int) -> DitMemoryPlan.Request)

    private val pictureShapes: List<Shape> = ModelCatalog.builtIn.filter { it.isDit && it.family != Family.WAN }.flatMap { spec ->
        val max = ModelCatalog.ditMaxPixels(spec.family)?.let { kotlin.math.sqrt(it.toDouble()).toInt() } ?: ModelCatalog.ditMax(spec.family)
        listOf(spec.bornAt.width to spec.bornAt.height, max to max).flatMap { (w, h) ->
            listOf(0, 1).map { pictures ->
                Shape("${spec.id} ${w}x$h pictures=$pictures", spec.family) { _ ->
                    DitMemoryPlan.Request(spec, spec.family, w, h, pictures, gpuWhole = false)
                }
            }
        }
    } + listOf(
        // ⭐ Anima reading a character ([SnapRef]).
        ModelCatalog.byId("anima_turbo_1_1")!!.let { s -> Shape("anima snapref", s.family) { DitMemoryPlan.Request(s, width = 1024, height = 1024, pictures = 1, snapRef = 1) } },
        // ⭐ Z-Image on the GPU route, and three imports: a big fp16 MOSS, a Q8 MOSS, and a Klein 9B the size of ours.
        ModelCatalog.byId("z_image_turbo")!!.let { s -> Shape("z_image_turbo gpu", s.family) { DitMemoryPlan.Request(s, width = 1024, height = 1024, gpuWhole = true) } },
        ModelCatalog.byId("moss_image")!!.copy(isCustom = true).let { s -> Shape("moss import 10.2 GB", s.family) { DitMemoryPlan.Request(s, width = 1024, height = 1024, ditBytes = 10_200_000_000L) } },
        ModelCatalog.byId("moss_image")!!.copy(isCustom = true).let { s -> Shape("moss import 5 GB", s.family) { DitMemoryPlan.Request(s, width = 768, height = 1280, ditBytes = 5_000_000_000L) } },
        ModelCatalog.byId("flux2_klein_9b")!!.copy(isCustom = true).let { s -> Shape("klein 9b import", s.family) { DitMemoryPlan.Request(s, width = 768, height = 768, ditBytes = 5_616_208_032L) } },
    )

    private val videoShapes: List<Shape> = listOf(
        ModelCatalog.WAN22 to WanVideoNode.name,
        ModelCatalog.WAN22_FUN to WanFunNode.name,
        ModelCatalog.WAN22_A14B to WanA14Node.name,
        ModelCatalog.WAN22_A14B_I2V to WanA14Node.name,
        ModelCatalog.WAN21_NSFW13 to WanNsfw13Node.name,
        ModelCatalog.MINIMAX_H3 to H3Node.name,
        ModelCatalog.MINIMAX_H3_REF to H3Node.name,
    ).flatMap { (spec, type) ->
        listOf(false, true).flatMap { stream ->
            listOf("default", "largest").map { size ->
                Shape("${spec.id} $size stream=$stream", spec.family) { arch ->
                    val prof = WanVideoNode.profileOf(type, arch)
                    val (w, h) = if (size == "default") WanVideoNode.sizeOf(emptyMap(), prof)
                    else WanVideoNode.fitArea(prof.maxSide, prof.maxSide, widthMoved = true, prof = prof)
                    val frames = WanVideoNode.framesFor(if (size == "default") 1 else prof.maxSeconds, prof)
                    DitMemoryPlan.Request(spec, clip = DitMemoryPlan.Clip(WanVideoNode.pinnedBytes(w, h, frames, prof), prof, stream))
                }
            }
        }
    }

    private val shapes = pictureShapes + videoShapes

    /** ⚠ GiB, or infinity for whole: a bigger value is more room. */
    private fun gib(budget: String?): Double = budget?.toDouble() ?: Double.POSITIVE_INFINITY

    private fun plan(s: Shape, arch: Int, known: Boolean, ram: Long, avail: Long, cap: String?) =
        DitMemoryPlan.plan(s.build(if (known) arch else 0), DitMemoryPlan.Device(arch, known, ram, avail), cap)

    private fun dev(arch: Int, known: Boolean, ram: Long) = "v$arch${if (known) "" else "?"} ram=${ram shr 30}GiB"

    @Test
    fun aLearnedCapOnlyEverLowersTheBudget() {
        val bad = mutableListOf<String>()
        var checks = 0
        for (s in shapes) for ((arch, known) in archs) for (ram in rams) for (avail in avails.filter { it < ram }) {
            val none = gib(plan(s, arch, known, ram, avail, null).budget)
            for (cap in caps.filterNotNull()) {
                checks++
                val with = gib(plan(s, arch, known, ram, avail, cap).budget)
                if (with > none) bad += "${s.label} ${dev(arch, known, ram)} avail=$avail cap=$cap: $with > $none"
            }
        }
        assertTrue("$checks checks\n" + bad.take(20).joinToString("\n"), bad.isEmpty())
    }

    /** ⭐ Audit §4 item 3: below v79 no cap puts a model over its own chip budget (Klein 9B's 2.25 / 1.5; a clip's own). */
    @Test
    fun belowV79NoModelIsEverAboveItsChipBudget() {
        val bad = mutableListOf<String>()
        for (s in shapes) for ((arch, known) in archs.filter { it.second && it.first < ModelCatalog.DIT_MIN_ARCH }) for (ram in rams) {
            val avail = ram / 2
            val req = s.build(arch)
            val device = DitMemoryPlan.Device(arch, true, ram, avail)
            val chip = if (req.clip != null) DitMemoryPlan.keyBudget(req, device, null) else DitMemoryPlan.lowArchDitBudget(req.spec, arch)
            for (cap in caps) {
                val got = DitMemoryPlan.plan(req, device, cap).budget
                if (gib(got) > gib(chip)) bad += "${s.label} ${dev(arch, known, ram)} cap=$cap: $got over the chip's $chip"
            }
        }
        assertTrue(bad.take(20).joinToString("\n"), bad.isEmpty())
    }

    @Test
    fun moreFreeRamNeverGivesLessRoomOrStreamsWhatRanWhole() {
        val bad = mutableListOf<String>()
        for (s in shapes) for ((arch, known) in archs) for (ram in rams) for (cap in listOf(null, "1.75")) {
            val plans = avails.filter { it < ram }.map { it to plan(s, arch, known, ram, it, cap) }
            plans.zipWithNext { (a1, p1), (a2, p2) ->
                if (gib(p2.budget) < gib(p1.budget)) bad += "${s.label} ${dev(arch, known, ram)} cap=$cap: ${p1.budget} at $a1 free, ${p2.budget} at $a2"
                if (p2.allDisk && !p1.allDisk) bad += "${s.label} ${dev(arch, known, ram)}: streams at $a2 free, not at $a1"
            }
        }
        assertTrue(bad.take(20).joinToString("\n"), bad.isEmpty())
    }

    /**
     * ⭐ At the same free RAM a bigger phone never gets less room. ⚠ Not part of the step-1 brief but cheap, and it pins the
     * one known incoherence so a second one cannot hide behind it ([KNOWN_EXCEPTIONS]).
     */
    @Test
    fun aBiggerPhoneWithTheSameFreeRamNeverGetsLessRoom() {
        val bad = mutableListOf<String>()
        for (s in shapes) for ((arch, known) in archs) for (avail in avails) for (cap in listOf(null, "1.75")) {
            val plans = rams.filter { avail < it }.map { it to plan(s, arch, known, it, avail, cap) }
            plans.zipWithNext { (r1, p1), (r2, p2) ->
                if (gib(p2.budget) < gib(p1.budget) && s.family !in KNOWN_EXCEPTIONS)
                    bad += "${s.label} v$arch avail=$avail: ${p1.budget} at ${r1 shr 30} GiB, ${p2.budget} at ${r2 shr 30} GiB"
            }
        }
        assertTrue(bad.take(20).joinToString("\n"), bad.isEmpty())
    }

    /** ⭐ Every size the size control offers gets a plan: whole, or a positive budget (the plan refuses nothing today). */
    @Test
    fun everyOfferedSizeGetsAUsablePlan() {
        val bad = mutableListOf<String>()
        for (s in shapes) for ((arch, known) in archs) for (ram in rams) for (avail in listOf(1_000_000_000L, ram / 2)) for (cap in caps) {
            val p = runCatching { plan(s, arch, known, ram, avail, cap) }.getOrNull()
            if (p == null) { bad += "${s.label} ${dev(arch, known, ram)}: threw"; continue }
            val b = p.budget
            if (b != null && (b.toDoubleOrNull() ?: 0.0) <= 0.0) bad += "${s.label} ${dev(arch, known, ram)}: budget '$b'"
            if (b != null && !p.allDisk && p.keyBudget != null) bad += "${s.label}: a key budget without all=disk stays resident"
        }
        assertTrue(bad.take(20).joinToString("\n"), bad.isEmpty())
    }

    /**
     * ⭐ Budget step 2: siblings get the same answer. Krea 2, Ideogram 4 and Z-Image (fp8) are Krea-sized DiTs on one
     * footprint, so on the same phone with the same free RAM they run whole, or stream, together (audit §4 item 6: the
     * last two ran unbudgeted on 16 GB where Krea streamed).
     */
    @Test
    fun krealikeSiblingsRunWholeOrStreamTogether() {
        // ⚠ The Krea edits only from the 16 GB class up: below it they always stream (S25, 2027-01-01: no slower).
        val edits = listOf("krea2_edit", "krea2_identity_edit")
        val siblings = listOf("krea2_turbo", "ideogram_4_turbo", "ideogram_46_dev", "z_image_turbo")
        val bad = mutableListOf<String>()
        for (ram in rams) for (avail in avails.filter { it < ram }) {
            val whole = (if (ram >= Prefs.LOWRAM_BELOW_BYTES) siblings + edits else siblings).associateWith { id ->
                val spec = ModelCatalog.byId(id)!!
                DitMemoryPlan.plan(DitMemoryPlan.Request(spec, width = 1024, height = 1024), DitMemoryPlan.Device(79, true, ram, avail)).budget == null
            }
            if (whole.values.toSet().size > 1) bad += "ram=${ram shr 30} GiB avail=$avail: $whole"
        }
        assertTrue(bad.joinToString("; "), bad.isEmpty())
    }

    private companion object {
        /**
         * ⚠ Known exceptions (the audit's §4 item 5): Krea 2's costs are measured per RAM class. Whole: 7.7 GB on the 12 GB
         * S25 (2026-12-19, whole from 9.2 GB free) and ~7.4 GB on a 16 GB phone (whole from 9.4, Saved #7754), so they
         * differ only between 9.2 and 9.4. 5 GiB: from 6.9 GB free on 12 GB, from 6.6 on 16 GB (not measured there).
         */
        // ⭐ Ideogram 4 and Z-Image take Krea's footprint since budget step 2 (`DitMemoryPlan.footprint`), both costs with it.
        val KNOWN_EXCEPTIONS = setOf(Family.KREA2, Family.KREA2_EDIT, Family.IDEOGRAM, Family.IDEOGRAM46, Family.ZIMAGE)
    }
}
