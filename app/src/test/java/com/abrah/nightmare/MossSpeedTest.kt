package com.abrah.nightmare

import com.abrah.nightmare.canvas.hiddenKnob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** ⭐ GitHub #193: MOSS-Image SFT's two speed LoRAs and the strength: the choice becomes a file and a weight. */
class MossSpeedTest {

    private val sft = mapOf("model" to "moss_image")

    @Test
    fun noParamsIsWhatAlwaysShipped() {
        assertEquals(MossSpeed.Pick("lora_latest.safetensors", 1.0), MossSpeed.pickOf(sft))
    }

    @Test
    fun theChoiceNamesTheFileAndTheStrengthTheWeight() {
        assertEquals(MossSpeed.Pick("lora_original.safetensors", 0.7), MossSpeed.pickOf(sft + mapOf("speed_lora" to "Original", "speed_lora_strength" to "0.7")))
        assertEquals(MossSpeed.Pick("lora_latest.safetensors", 0.7), MossSpeed.pickOf(sft + mapOf("speed_lora" to "Latest", "speed_lora_strength" to "0.7")))
        assertEquals("a saved flow's lowercase", MossSpeed.ORIGINAL_FILE, MossSpeed.pickOf(sft + mapOf("speed_lora" to "original"))!!.file)
    }

    @Test
    fun aBadValueIsTheDefaultAndStrengthStaysInRange() {
        assertEquals(MossSpeed.Pick("lora_latest.safetensors", 1.0), MossSpeed.pickOf(sft + mapOf("speed_lora" to "Newest", "speed_lora_strength" to "x")))
        assertEquals(2.0, MossSpeed.pickOf(sft + mapOf("speed_lora_strength" to "9"))!!.strength, 0.0)
        assertEquals(0.0, MossSpeed.pickOf(sft + mapOf("speed_lora_strength" to "-1"))!!.strength, 0.0)
        assertEquals(1.0, MossSpeed.pickOf(sft + mapOf("speed_lora_strength" to ""))!!.strength, 0.0)
    }

    @Test
    fun onlyTheBuiltInSftHasTheChoice() {
        for (id in listOf("moss_image_base", "moss_image_4step", "moss_image_turbo", "a_moss_import", "")) {
            assertNull(id, MossSpeed.pickOf(mapOf("model" to id, "speed_lora" to "Original")))
        }
    }

    /** ⚠ The same size as `lora_latest`, so a name of its own; pinned like it; not a required file of the model. */
    @Test
    fun originalIsAnOptionalPinnedFileOfItsOwn() {
        val spec = ModelCatalog.byId("moss_image")!!
        assertTrue(MossSpeed.ORIGINAL_URL.contains("/resolve/f95df83b5e90ae91ea412434b3f9b7f1c8c6314f/lora.safetensors"))
        assertEquals(spec.files.first { it.name == ModelCatalog.MOSS_SFT_LORA }.bytes, MossSpeed.ORIGINAL_BYTES)
        assertFalse("not downloaded with the model", spec.files.any { it.name == MossSpeed.ORIGINAL_FILE || it.url == MossSpeed.ORIGINAL_URL })
        assertEquals(64, MossSpeed.ORIGINAL_SHA256.length)
        assertEquals("lora_latest.safetensors", spec.ownLora)
    }

    @Test
    fun theKnobsAreDeclaredWithTheLoraStrengthsRange() {
        val widgets = SdSampler.MOSS.widgets.associateBy { it.name }
        val choice = widgets.getValue("speed_lora")
        assertEquals(listOf("Latest", "Original"), choice.options)
        assertEquals("Latest", choice.default)
        val strength = widgets.getValue("speed_lora_strength")
        assertEquals("1.0", strength.default)
        assertEquals(LoraSpec.MIN, strength.min!!, 0.0)
        assertEquals(LoraSpec.MAX, strength.max!!, 0.0)
        assertTrue("MOSS Inpaint too", SdSampler.MOSS_INPAINT.widgets.any { it.name == "speed_lora" })
        assertFalse("not on other families", SdSampler.KREA2.widgets.any { it.name == "speed_lora" })
    }

    @Test
    fun theKnobsShowOnTheSftNodeOnly() {
        fun hidden(model: String, knob: String) = hiddenKnob(Node("n", "moss.sample", mapOf("model" to model)), knob)
        for (knob in listOf("speed_lora", "speed_lora_strength")) {
            assertFalse(knob, hidden("moss_image", knob))
            for (id in listOf("moss_image_base", "moss_image_4step", "moss_image_turbo")) assertTrue("$knob on $id", hidden(id, knob))
        }
    }
}
