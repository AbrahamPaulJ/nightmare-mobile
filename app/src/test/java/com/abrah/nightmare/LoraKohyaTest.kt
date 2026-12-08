package com.abrah.nightmare

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** ⭐ kohya-named MOSS LoRAs did nothing (Saved #8838-8841, 2026-12-07); [LoraKohya] renames them to the engine's names. */
@RunWith(RobolectricTestRunner::class)
class LoraKohyaTest {

    private fun le(n: Int) = ByteBuffer.allocate(n).order(ByteOrder.LITTLE_ENDIAN)

    /** A safetensors file of F32 tensors, each 4 bytes: [names] in order, [data] packed after the header. */
    private fun write(f: File, names: List<String>, data: ByteArray = ByteArray(names.size * 4) { it.toByte() }) {
        val h = JSONObject().put("__metadata__", JSONObject().put("ss_network_dim", "4"))
        names.forEachIndexed { i, n ->
            h.put(n, JSONObject().put("dtype", "F32").put("shape", JSONArray().put(1))
                .put("data_offsets", JSONArray().put(i * 4L).put(i * 4L + 4)))
        }
        val json = h.toString().toByteArray()
        f.outputStream().use { o ->
            o.write(le(8).putLong(json.size.toLong()).array())
            o.write(json)
            o.write(data)
        }
    }

    private fun read(f: File): Pair<JSONObject, ByteArray> {
        val all = f.readBytes()
        val len = ByteBuffer.wrap(all, 0, 8).order(ByteOrder.LITTLE_ENDIAN).long.toInt()
        return JSONObject(String(all, 8, len)) to all.copyOfRange(8 + len, all.size)
    }

    @Test
    fun theTestersKeyGetsTheEnginesName() {
        val modules = LoraKohya.modulesFromTensors(listOf("layers.0.proj.q.weight", "layers.0.proj.k.weight", "layers.0.mlp.fc1.bias"))
        val r = LoraKohya.renames(listOf("lora_unet_layers_0_proj_q.lora_down.weight", "lora_unet_layers_0_proj_q.alpha"), modules)
        assertEquals("diffusion_model.layers.0.proj.q.lora_down.weight", r["lora_unet_layers_0_proj_q.lora_down.weight"])
        assertEquals("diffusion_model.layers.0.proj.q.alpha", r["lora_unet_layers_0_proj_q.alpha"])
    }

    @Test
    fun anUnderscoreInsideAModuleNameStays() {
        // `proj_out` is one name: the model's own tensors say so.
        val modules = LoraKohya.modulesFromTensors(listOf("model.diffusion_model.layers.3.attn.proj_out.weight"))
        val r = LoraKohya.renames(listOf("lora_unet_layers_3_attn_proj_out.lora_up.weight"), modules)
        assertEquals("diffusion_model.layers.3.attn.proj_out.lora_up.weight", r.values.single())
    }

    @Test
    fun aFusedQkvStandsForItsThreeParts() {
        val modules = LoraKohya.modulesFromTensors(listOf("layers.1.proj.qkv.weight"))
        assertTrue("layers.1.proj.q" in modules && "layers.1.proj.k" in modules && "layers.1.proj.v" in modules)
        val r = LoraKohya.renames(listOf("lora_unet_layers_1_proj_v.lora_down.weight"), modules)
        assertEquals("diffusion_model.layers.1.proj.v.lora_down.weight", r.values.single())
    }

    @Test
    fun unknownAmbiguousAndTextEncoderKeysAreLeftAlone() {
        // `a.b_c` and `a_b.c` flatten alike: neither is guessed.
        val modules = setOf("a.b_c", "a_b.c", "layers.0.proj.q")
        val r = LoraKohya.renames(
            listOf("lora_unet_a_b_c.lora_down.weight", "lora_unet_nowhere_9.lora_down.weight", "lora_te1_text_model.lora_down.weight"),
            modules,
        )
        assertTrue(r.isEmpty())
    }

    @Test
    fun theFileIsRewrittenOnceWithItsDataUntouched() {
        val dit = File.createTempFile("dit", ".safetensors")
        write(dit, listOf("layers.0.proj.q.weight", "layers.0.proj.k.weight"))
        val lora = File.createTempFile("lora", ".safetensors")
        val names = listOf("lora_unet_layers_0_proj_q.lora_down.weight", "lora_unet_layers_0_proj_q.lora_up.weight", "lora_te_x.alpha")
        val data = ByteArray(12) { (it * 7).toByte() }
        write(lora, names, data)

        assertEquals(2, LoraKohya.ensure(lora, dit))
        val (h, bytes) = read(lora)
        assertTrue(h.has("diffusion_model.layers.0.proj.q.lora_down.weight"))
        assertTrue(h.has("diffusion_model.layers.0.proj.q.lora_up.weight"))
        assertTrue(h.has("lora_te_x.alpha"))
        assertEquals("4", h.getJSONObject("__metadata__").getString("ss_network_dim"))
        assertEquals(4L, h.getJSONObject("diffusion_model.layers.0.proj.q.lora_up.weight").getJSONArray("data_offsets").getLong(0))
        assertArrayEquals(data, bytes)
        // ⚠ The second run finds nothing to do and leaves the file as it is.
        assertEquals(0, LoraKohya.ensure(lora, dit))
    }
}
