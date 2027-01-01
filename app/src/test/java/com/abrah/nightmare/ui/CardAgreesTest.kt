package com.abrah.nightmare.ui

import com.abrah.nightmare.DeviceProbe
import com.abrah.nightmare.Family
import com.abrah.nightmare.ModelCatalog
import com.abrah.nightmare.ModelSpec
import com.abrah.nightmare.MossModes
import com.abrah.nightmare.R
import com.abrah.nightmare.Recommended
import com.abrah.nightmare.canvas.RECIPES
import com.abrah.nightmare.canvas.Refusal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ⭐ GitHub #226 (2026-12-26): an 8s Gen 3 listed Qwen Image 2.1 Turbo under "Not for this phone" with a card that said "8 Gen 2+", "NPU INT8"
 * and "Runs on the NPU's matrix unit in its 8-bit mode on the 8s Gen 3". Every model on every chip: a card never says it runs where it does not.
 */
class CardAgreesTest {

    /** The chip, its NPU's arch and VTCM. The first three are the ones without a right 16-bit unit. */
    private val chips = listOf(
        Triple("SM8635", 73, 4), Triple("SM8735", 73, 8), Triple("SM7750", 73, 4),
        Triple("SM8550", 73, 8), Triple("SM7675", 73, 4), Triple("SM8450", 69, 8),
        Triple("SM8650", 75, 8), Triple("SM8750", 79, 8), Triple("SM8850", 81, 8),
    )
    private val runs = setOf(R.string.dit_i8_hmx, R.string.dit_no_hmx, R.string.dit_hvx_only, R.string.experimental_on, R.string.wan_gen1_note)
    private val models = (ModelCatalog.all + ModelCatalog.video).distinctBy { it.id }

    private fun phones() = chips.flatMap { (soc, arch, vtcm) ->
        listOf(8L, 12L, 16L).map { DeviceProbe.Caps(arch, vtcm, measured = true, soc = soc, ramBytes = it shl 30) }
    }

    private fun row(spec: ModelSpec, caps: DeviceProbe.Caps) = ModelRow(
        spec = spec, build = spec.buildFor(caps), noHmx = spec.noHmxOn(caps), installed = false, selected = false, progress = null,
        needsRam = spec.ramNeeded(caps),
    )

    @Test
    fun aModelThisPhoneCannotTakeNeverSaysItRuns() {
        val wrong = ArrayList<String>()
        var closed = 0
        for (caps in phones()) for (spec in models) {
            val row = row(spec, caps)
            if (!row.unsupported()) continue
            closed++
            val what = "${spec.id} on ${caps.soc} ${caps.ramBytes shr 30} GB"
            // ⚠ A video model is drawn by the other card, with [int8VideoLine] as its line.
            val lines = listOf(cardLine(row, caps), int8VideoLine(spec, caps))
            if (lines.any { it != null && it.res in runs }) wrong += "$what says it runs"
            if (lines[0] == null) wrong += "$what gives no reason"
        }
        assertTrue("the test saw closed models", closed > 20)
        assertEquals(emptyList<String>(), wrong)
    }

    /** ⚠ The control: the lines are still there where the model does run. */
    @Test
    fun aModelThatRunsKeepsItsLine() {
        val s = DeviceProbe.Caps(73, 8, measured = true, soc = "SM8735", ramBytes = 16L shl 30)
        val seen = models.map { row(it, s) }.filter { !it.unsupported() }.mapNotNull { cardLine(it, s)?.res }.toSet()
        assertTrue("$seen", R.string.dit_i8_hmx in seen)
    }

    /** ⭐ On an 8 Gen 2 Krea 2 and Fibo 2.0 alone say "experimental"; built-in MOSS, Wan, Qwen Turbo and Ideogram 4.6 say nothing of the kind. MOSS is not a pick there. */
    @Test
    fun an8Gen2SaysItOfKreaAndFiboAlone() {
        val g2 = DeviceProbe.Caps(73, 8, measured = true, soc = "SM8550", ramBytes = 11L shl 30)
        val moss = MossModes.oneCard(ModelCatalog.builtIn.filter { it.family == Family.MOSS && !it.hiddenHere(g2, here = false) }.map { row(it, g2) }, g2)
        assertEquals(listOf(MossModes.FOUR, "moss_image_base"), moss.map { it.spec.id })
        val said = models.map { row(it, g2) }.filter { cardLine(it, g2)?.res == R.string.experimental_on }.map { it.spec.family }.toSet()
        assertEquals(setOf(com.abrah.nightmare.Family.KREA2, com.abrah.nightmare.Family.KREA2_EDIT, com.abrah.nightmare.Family.FIBO2), said)
        val quiet = (moss.map { it.spec } + ModelCatalog.WAN22 + ModelCatalog.WAN22_FUN + listOf("qwen_image_2_1_turbo", "ideogram_46_dev").map { ModelCatalog.byId(it)!! }).map { row(it, g2) }
        assertTrue("they run there", quiet.none { it.unsupported() })
        assertEquals(List(6) { null }, quiet.map { cardLine(it, g2) })
        for (wan in ModelCatalog.video) assertNull(wan.id, int8VideoLine(wan, g2))
        assertTrue("Z-Image stays the pick", Recommended.picks(g2).none { it.spec.family == Family.MOSS })
    }

    @Test
    fun qwenNamesTheChipsItIsFor() {
        val turbo = ModelCatalog.byId("qwen_image_2_1_turbo")!!
        for ((soc, name) in listOf("SM8635" to "8s Gen 3", "SM8735" to "8s Gen 4", "SM7750" to "7 Gen 4")) {
            val caps = DeviceProbe.Caps(73, 4, measured = true, soc = soc, ramBytes = 16L shl 30)
            assertEquals(soc, "8 Gen 2+", modelChipLabel(turbo, caps))
            assertNull(soc, cardLine(row(turbo, caps), caps))
            assertNull(soc, int8VideoLine(ModelCatalog.WAN22, caps))
            // ⭐ The base model stays closed there.
            val base = ModelCatalog.byId("qwen_image_2_1")!!
            assertNull(soc, base.buildFor(caps))
            assertEquals(soc, "8 Gen 3+", modelChipLabel(base, caps))
            assertEquals(soc, Refusal(R.string.not_on_chip, listOf(name)), cardLine(row(base, caps), caps))
        }
        for ((soc, arch) in listOf("SM8550" to 73, "SM7675" to 73, "SM8650" to 75)) {
            val caps = DeviceProbe.Caps(arch, 8, measured = true, soc = soc, ramBytes = 16L shl 30)
            assertNotNull(soc, turbo.buildFor(caps))
            assertEquals(soc, "8 Gen 2+", modelChipLabel(turbo, caps))
        }
    }

    /** ⭐ A phone with no Snapdragon: every closed model names the chip as the reason, not "this device cannot run it". */
    @Test
    fun withNoSnapdragonTheCardNamesTheChip() {
        val caps = DeviceProbe.Caps(DeviceProbe.FLOOR_ARCH, 0, measured = true, soc = "MT6989", ramBytes = 16L shl 30, qualcomm = false)
        // ⭐ SD 1.5's CPU files run there, and the card says "experimental", no more.
        val cpu = ModelCatalog.builtInFor(caps).single { it.id == com.abrah.nightmare.V1_MODEL }
        assertEquals(Refusal(R.string.experimental_on, listOf(com.abrah.nightmare.DeviceProbe.chipName("MT6989"))), cardLine(row(cpu, caps), caps))
        assertEquals("no chip badge beside the CPU pill", null, modelChipLabel(cpu, caps))
        val m = ModelCatalog.byId(com.abrah.nightmare.V1_MODEL)!!
        assertEquals(Refusal(R.string.models_no_snapdragon, listOf(m.label, "MT6989")), cardLine(row(m, caps), caps))
        val short = models.map { row(it, caps) }.filter { it.unsupported() && !it.spec.coresTooOld }.filter { cardLine(it, caps)?.res == R.string.cannot_run_it }
        assertEquals(emptyList<String>(), short.map { it.spec.id })
    }

    /** ⭐ The chips a badge names on an 8s chip do get the model, and the 8s chip it leaves out does not. */
    @Test
    fun swapNamesChipsThatTakeIt() {
        fun caps(soc: String, arch: Int, vtcm: Int) = DeviceProbe.Caps(arch, vtcm, measured = true, soc = soc, ramBytes = 16L shl 30)
        for (m in ModelCatalog.swapModels) {
            for (c in listOf(caps("SM8635", 73, 4), caps("SM7750", 73, 4), caps("SM7675", 73, 2))) {
                assertNull("${m.id} on ${c.soc}", m.buildFor(c))
                assertEquals("${m.id} on ${c.soc}", SWAP_V73_LABEL, modelChipLabel(m, c))
            }
            for (c in listOf(caps("SM8550", 73, 8), caps("SM8735", 73, 8), caps("SM8650", 75, 8), caps("SM8750", 79, 8))) assertNotNull("${m.id} on ${c.soc}", m.buildFor(c))
        }
    }

    /**
     * ⭐ "8 Gen 2+" on a closed card or flow counts an 8s chip in: it is the same NPU generation. ⚠ v73 only: an 8 Gen 1 (v69) has no right
     * 16-bit unit either, and "8 Gen 2+" rightly leaves it out.
     */
    @Test
    fun noClosedCardCountsThisChipIn() {
        val wrong = ArrayList<String>()
        for (caps in phones().filter { it.arch == 73 && it.ditNoHmx && it.ramBytes shr 30 == 16L }) {
            for (spec in models) if (row(spec, caps).unsupported() && modelChipLabel(spec, caps) in setOf(archLabel(73), archLabel(69))) wrong += "${spec.id} on ${caps.soc}"
            for (r in RECIPES) if (!r.runsOnDevice(caps) && flowChipLabel(r, caps) in setOf(archLabel(73), archLabel(69))) wrong += "flow ${r.id} on ${caps.soc}"
        }
        assertEquals(emptyList<String>(), wrong)
    }
}
