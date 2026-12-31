package com.abrah.nightmare.music

import com.abrah.nightmare.DeviceProbe
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * ⭐ Review knob-parity-1 (2026-12-24): the Music node's Model dropdown listed every model on every chip, so an 8 Gen 3
 * (which could not run it then) was offered ACE-Music V1 Flash and an 8s Gen 3 XL and YuE2, and the run refused each. Only what the chip runs now,
 * by the run's own gates; the node's current model stays.
 */
class MusicModelChoicesTest {

    private fun caps(arch: Int, soc: String) = DeviceProbe.Caps(arch = arch, vtcmMb = 8, measured = true, soc = soc)

    private val all = listOf(MusicNode.TURBO, MusicNode.XL, MusicNode.YUE, MusicNode.FLASH)

    @Test
    fun anEightEliteIsOfferedEveryModel() {
        assertEquals(all, MusicNode.modelsOffered(all, MusicNode.TURBO, caps(79, "SM8750")))
    }

    @Test
    fun anEightGen3AndAnEightGen2AreOfferedEveryModel() {
        assertEquals(all, MusicNode.modelsOffered(all, MusicNode.TURBO, caps(75, "SM8650")))
        assertEquals(all, MusicNode.modelsOffered(all, MusicNode.TURBO, caps(73, "SM8550")))
    }

    @Test
    fun anEightSGen3IsOfferedAceStepAndYue2() {
        // ⚠ Its fp16 NPU makes songs wrong (MusicModel.npuWrong): XL and Flash are refused there, ACE-Step 1.5 and YuE2 are made in INT8.
        assertEquals(listOf(MusicNode.TURBO, MusicNode.YUE), MusicNode.modelsOffered(all, MusicNode.TURBO, caps(73, "SM8635")))
        // ⚠ ...and the 7 Gen 4's (DeviceProbe.Caps.musicNpuWrong). The 7+ Gen 3 and 7s Gen 3, which only a compiler calls wrong, keep theirs.
        assertEquals(listOf(MusicNode.TURBO, MusicNode.YUE), MusicNode.modelsOffered(all, MusicNode.TURBO, caps(73, "SM7750")))
        for (soc in listOf("SM7675", "SM7635")) {
            assertEquals(soc, listOf(MusicNode.TURBO, MusicNode.XL, MusicNode.YUE), MusicNode.modelsOffered(all, MusicNode.TURBO, caps(73, soc)))
        }
    }

    @Test
    fun theNodesOwnModelStaysEvenWhereTheChipCannotRunIt() {
        // ⭐ A saved flow that holds Flash still shows Flash, as the video chooser keeps its node's type.
        assertEquals(
            listOf(MusicNode.TURBO, MusicNode.XL, MusicNode.YUE, MusicNode.FLASH),
            MusicNode.modelsOffered(all, MusicNode.FLASH, caps(73, "SM7675")),
        )
    }

    @Test
    fun anUnknownChipIsNotOfferedFlashButKeepsXl() {
        // ⚠ Flash never runs on the CPU; XL is offered to an unknown chip, as every flow is.
        val unknown = DeviceProbe.Caps(arch = DeviceProbe.FLOOR_ARCH, vtcmMb = 2, measured = false, soc = "")
        assertEquals(
            listOf(MusicNode.TURBO, MusicNode.XL, MusicNode.YUE),
            MusicNode.modelsOffered(all, MusicNode.TURBO, unknown),
        )
    }
}
