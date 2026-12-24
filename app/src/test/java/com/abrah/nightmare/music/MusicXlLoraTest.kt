package com.abrah.nightmare.music

import com.abrah.nightmare.Node
import com.abrah.nightmare.SdSampler
import com.abrah.nightmare.canvas.hiddenKnob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ⭐ ACE-Step 1.5 XL takes no LoRA (the owner, 2026-12-24): the ACE-Step LoRAs are made for the 2B (`docs/MUSIC.md`). With
 * XL chosen the LoRA row is not shown and no LoRA is sent; the param is kept, so switching back to the 2B shows the row
 * with its value and sends it again.
 */
class MusicXlLoraTest {

    private val lora = "song-style.safetensors@0.8"

    private fun node(model: String) = Node("music", MusicNode.name, params = mapOf(MusicNode.MODEL to model, SdSampler.LORAS to lora))

    @Test
    fun xlHidesTheLoraRowAndTheTwoBShowsIt() {
        assertTrue("XL: no LoRA row", hiddenKnob(node(MusicNode.XL), SdSampler.LORAS))
        assertFalse("the 2B keeps its LoRA row", hiddenKnob(node(MusicNode.TURBO), SdSampler.LORAS))
        assertFalse("YuE2 keeps its LoRA row", hiddenKnob(node(MusicNode.YUE), SdSampler.LORAS))
        assertTrue("Flash as before", hiddenKnob(node(MusicNode.FLASH), SdSampler.LORAS))
    }

    @Test
    fun aFlowSavedWithALoraAndSwitchedToXlSendsNoneAndBackToTheTwoBSendsIt() {
        val saved = mapOf(MusicNode.MODEL to MusicNode.TURBO, SdSampler.LORAS to lora)
        assertEquals("the 2B sends its LoRA", listOf("song-style.safetensors" to 0.8), MusicNode.requestOf(saved, "pop").loras)
        val xl = saved + (MusicNode.MODEL to MusicNode.XL)
        val r = MusicNode.requestOf(xl, "pop")
        assertTrue(r.xl)
        assertTrue("XL is sent no LoRA", r.loras.isEmpty())
        assertEquals("the value is kept in the flow", lora, xl[SdSampler.LORAS])
        val back = xl + (MusicNode.MODEL to MusicNode.TURBO)
        assertEquals("back on the 2B it is sent again", listOf("song-style.safetensors" to 0.8), MusicNode.requestOf(back, "pop").loras)
    }
}
