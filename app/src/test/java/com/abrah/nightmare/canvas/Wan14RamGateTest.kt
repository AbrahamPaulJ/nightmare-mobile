package com.abrah.nightmare.canvas

import com.abrah.nightmare.DeviceProbe
import com.abrah.nightmare.ModelCatalog
import com.abrah.nightmare.R
import com.abrah.nightmare.npu.H3Node
import com.abrah.nightmare.npu.WanA14Node
import com.abrah.nightmare.npu.WanNsfw13Node
import com.abrah.nightmare.npu.WanVideoNode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** ⭐ Wan 2.2 14B on a phone with 8 GB said "needs an HTP arch of 75 or newer; this device reports 79" (2026-12-26). It is the RAM. */
class Wan14RamGateTest {
    private fun caps(soc: String, arch: Int, gb: Long) = DeviceProbe.Caps(arch = arch, vtcmMb = 8, measured = true, soc = soc, ramBytes = gb shl 30)
    private val flow = RECIPES.single { it.id == T2V14 }
    private fun chooser(c: DeviceProbe.Caps, node: String = WanVideoNode.name) =
        videoModelChoices(node, hasImage = true, mature = false, caps = c, neodragonHidden = true)

    @Test
    fun anEightGbPhoneIsToldItsRam() {
        for (c in listOf(caps("SM8750", 79, 7), caps("SM8650", 75, 7))) {
            val why = videoRefusal(ModelCatalog.WAN22_A14B_I2V, c)
            assertEquals(c.soc, R.string.models_needs_ram, why.res)
            assertEquals(c.soc, listOf<Any>("Wan 2.2 14B", 7L, 12), why.args)
            assertFalse("the flow is dimmed", flow.runsOnDevice(c))
            assertEquals(Refusal(R.string.needs_ram_gb, listOf(12)), flowRefusal(flow, c, c.soc))
            assertFalse("not a choice on the node", WanA14Node.name in chooser(c))
            assertTrue("...unless it is the node", WanA14Node.name in chooser(c, WanA14Node.name))
        }
    }

    @Test
    fun aTwelveGbPhoneRunsItAndAnOlderChipIsStillToldTheChip() {
        // ⚠ 0 is a RAM nobody read: offered, as every model is.
        for (gb in listOf(11L, 15L, 0L)) caps("SM8750", 79, gb).let { c ->
            assertTrue("$gb GB", flow.runsOnDevice(c) && WanA14Node.name in chooser(c))
        }
        val gen2 = caps("SM8550", 73, 7)
        assertEquals(Refusal(R.string.models_needs_arch, listOf("Wan 2.2 14B", 75, 73)), videoRefusal(ModelCatalog.WAN22_A14B_I2V, gen2))
        assertFalse(flow.runsOnDevice(gen2))
        assertEquals(R.string.flow_unsupported, flowRefusal(flow, gen2, gen2.soc).res)
    }

    /** ⭐ MiniMax H3 asks for the same 12 GB, and its flow and its place in the Model list were open on 8 GB. */
    @Test
    fun miniMaxH3IsGatedAsThe14B() {
        val reference = RECIPES.single { it.id == H3REF }
        val eight = caps("SM8750", 79, 7)
        assertFalse(reference.runsOnDevice(eight))
        assertEquals(Refusal(R.string.needs_ram_gb, listOf(12)), flowRefusal(reference, eight, eight.soc))
        assertFalse("not a choice on the node", H3Node.name in chooser(eight))
        for (gb in listOf(11L, 15L, 0L)) caps("SM8750", 79, gb).let { c ->
            assertTrue("$gb GB", reference.runsOnDevice(c) && H3Node.name in chooser(c))
        }
    }

    /** ⭐ GitHub #219: a phone with RAM enough whose 16-bit mode is wrong was told to have 12 GB. */
    @Test
    fun aBrokenSixteenBitModeIsNotBlamedOnTheRam() {
        DeviceProbe.hmxBadForTest(true)
        try {
            for (gb in listOf(11L, 15L)) for ((soc, arch) in listOf("SM8650" to 75, "SM8750" to 79)) {
                val c = caps(soc, arch, gb)
                assertFalse("$soc $gb GB", flow.runsOnDevice(c))
                assertEquals("$soc $gb GB", 0L, ModelCatalog.WAN22_A14B_I2V.ramNeeded(c))
                assertEquals("$soc $gb GB", R.string.video_fp16_blocked, flowRefusal(flow, c, c.soc).res)
                assertFalse("$soc $gb GB: H3", H3Node.name in chooser(c))
                assertFalse("$soc $gb GB: the 1.3B", WanNsfw13Node.name in videoModelChoices(WanVideoNode.name, hasImage = false, mature = true, caps = c, neodragonHidden = true))
            }
        } finally { DeviceProbe.hmxBadForTest(false) }
    }
}
