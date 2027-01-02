package com.abrah.nightmare

import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** ⭐ GitHub #261: an Anima 2B LoRA on Anima 2.9B landed on the wrong blocks, every tensor of it, and nothing said so. */
@RunWith(RobolectricTestRunner::class)
class LoraAnima29Test {

    private val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>()
    private val dir = File(ctx.cacheDir, "t261").apply { deleteRecursively(); mkdirs() }
    private val cache = File(dir, "cache").apply { mkdirs() }

    /** The twelve blocks the makers put in, by their card. */
    private val added = setOf(2, 5, 8, 11, 14, 17, 21, 24, 27, 30, 33, 36)

    private fun write(name: String, keys: List<String>): File = File(dir, name).also { f ->
        val h = JSONObject().put("__metadata__", JSONObject().put("ss_network_dim", "4"))
        keys.forEachIndexed { i, k ->
            h.put(k, JSONObject().put("dtype", "F32").put("shape", JSONArray().put(1)).put("data_offsets", JSONArray().put(i * 4L).put(i * 4L + 4)))
        }
        val json = h.toString().toByteArray()
        f.outputStream().use { o ->
            o.write(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(json.size.toLong()).array())
            o.write(json)
            o.write(ByteArray(keys.size * 4) { (it / 4 + 1).toByte() })
        }
    }

    /** Each tensor's first byte by its name: which weights stand under which name. */
    private fun read(f: File): Map<String, Int> {
        val all = f.readBytes()
        val len = ByteBuffer.wrap(all, 0, 8).order(ByteOrder.LITTLE_ENDIAN).long.toInt()
        val h = JSONObject(String(all, 8, len))
        return h.keys().asSequence().filter { it != "__metadata__" }.associateWith { all[8 + len + h.getJSONObject(it).getJSONArray("data_offsets").getInt(0)].toInt() }
    }

    @Before fun fresh() { LoraLibrary.setBase(ctx, "a.safetensors", null) }
    @After fun clean() { LoraLibrary.setBase(ctx, "a.safetensors", null); dir.deleteRecursively() }

    @Test
    fun theTableIsThe40BlocksWithoutTheTwelveAdded() {
        assertEquals((0 until 40).filter { it !in added }, LoraAnima29.PLACES.toList())
    }

    @Test
    fun everyFormOfABlockNameMovesAndNothingElse() {
        fun m(s: String) = LoraAnima29.moved(s)
        assertEquals("diffusion_model.blocks.18.cross_attn.k_proj.lora_A.weight", m("diffusion_model.blocks.12.cross_attn.k_proj.lora_A.weight"))
        assertEquals("lora_unet_blocks_18_cross_attn_k_proj.lora_down.weight", m("lora_unet_blocks_12_cross_attn_k_proj.lora_down.weight"))
        assertEquals("lycoris_blocks_18_mlp_layer1.lokr_w1", m("lycoris_blocks_12_mlp_layer1.lokr_w1"))
        assertEquals("transformer.transformer_blocks.18.attn2.to_k.lora_A.weight", m("transformer.transformer_blocks.12.attn2.to_k.lora_A.weight"))
        assertEquals("net.blocks.39.mlp.layer2.alpha", m("net.blocks.27.mlp.layer2.alpha"))
        assertEquals("blocks.1.adaln_modulation_mlp.1.lora_B.weight", m("blocks.1.adaln_modulation_mlp.1.lora_B.weight"))
        for (k in listOf(
            "diffusion_model.llm_adapter.blocks.3.cross_attn.k_proj.lora_A.weight", "lora_unet_llm_adapter_blocks_3_cross_attn_k_proj.alpha",
            "diffusion_model.final_layer.linear.lora_A.weight", "lora_te_layers_5_self_attn_q_proj.alpha", "single_blocks.5.linear1.weight",
            "diffusion_model.blocks.28.mlp.layer1.alpha",
        )) assertEquals(k, m(k))
    }

    /** ⭐ A made-up LoRA with one tensor a block: each one's weights stand in the block that holds the 2B's own. */
    @Test
    fun eachBlocksWeightsGoWhereTheModelsBlockWent() {
        for (form in listOf("diffusion_model.blocks.%d.cross_attn.k_proj.lora_A.weight", "lora_unet_blocks_%d_cross_attn_k_proj.lora_down.weight")) {
            val adapter = "diffusion_model.llm_adapter.blocks.2.cross_attn.k_proj.lora_A.weight"
            val f = write("a.safetensors", (0 until 28).map { form.format(it) } + adapter)
            val before = f.readBytes()
            val out = LoraAnima29.of(f, cache)
            val got = read(out)
            assertEquals(29, got.size)
            LoraAnima29.PLACES.forEachIndexed { from, to -> assertEquals("block $from", from + 1, got[form.format(to)]) }
            added.forEach { assertFalse("block $it is new", form.format(it) in got) }
            assertEquals(29, got[adapter])
            assertNotEquals(f, out)
            assertEquals("the engine names it by its file", f.name, out.name)
            assertArrayEquals("the file itself is as it was", before, f.readBytes())
            assertEquals(LoraLibrary.Base.ANIMA29, LoraLibrary.baseOf(out))
        }
    }

    @Test
    fun aCopyIsMadeOnceAndAgainForAnotherFileOfThatName() {
        val f = write("a.safetensors", listOf("blocks.12.cross_attn.k_proj.lora_A.weight"))
        val one = LoraAnima29.of(f, cache)
        val at = one.lastModified()
        assertEquals(one, LoraAnima29.of(f, cache))
        assertEquals(at, one.lastModified())
        write("a.safetensors", listOf("blocks.12.cross_attn.k_proj.lora_A.weight", "blocks.13.cross_attn.k_proj.lora_A.weight"))
        val two = LoraAnima29.of(f, cache)
        assertNotEquals(one, two)
        assertEquals(2, read(two).size)
        assertTrue(File(cache, LoraAnima29.DIR).walkTopDown().none { it.name.endsWith(".part") })
    }

    @Test
    fun onlyA2bLoraOnA29OfOurEngineIsMoved() {
        val small = write("a.safetensors", (0 until 28).map { "blocks.$it.cross_attn.k_proj.lora_A.weight" })
        val big = write("big.safetensors", (0 until 40).map { "blocks.$it.cross_attn.k_proj.lora_A.weight" })
        val style = write("style.safetensors", listOf("blocks.0.attn.qkv_proj.lora_A.weight"))
        val asked = listOf(small, big, style).map { it.absolutePath to 0.8 }
        assertEquals("the 2B, and the 8 Gen 1 route", asked, LoraAnima29.fit(asked, anima29 = false, cache, emptyMap()))
        val sent = LoraAnima29.fit(asked, anima29 = true, cache, emptyMap())
        assertNotEquals(asked[0].first, sent[0].first)
        assertEquals(0.8, sent[0].second, 0.0)
        assertEquals(asked.drop(1), sent.drop(1))
        // ⭐ One for the 2.9B that touches low blocks only reads as a 2B's: the base set by hand wins.
        assertEquals(asked, LoraAnima29.fit(asked, anima29 = true, cache, mapOf("a.safetensors" to LoraLibrary.Base.ANIMA29)))
    }

    /** ⚠ The way the picture takes it: what the running model is decides, whoever asks for the render. */
    @Test
    fun theRunningModelDecides() {
        val f = write("a.safetensors", (0 until 28).map { "blocks.$it.cross_attn.k_proj.lora_A.weight" })
        val asked = listOf(f.absolutePath to 1.0)
        fun sent(id: String, hex: Boolean) = BackendProcess.lorasFitted(ctx, ModelCatalog.byId(id)!!, hex, asked)
        val two = ModelCatalog.builtIn.first { it.family == Family.ANIMA_DIT && !it.anima29 }.id
        assertEquals(asked, sent(two, false))
        assertEquals(asked, sent("anima_29b_preview", true))
        assertNotEquals(asked, sent("anima_29b_preview", false))
    }

    /** ⭐ Where LoRAs are picked, a 2.9B offers its own first and the 2B's next. */
    @Test
    fun a29TakesBoth() {
        val B = LoraLibrary.Base.Companion
        assertEquals(listOf(LoraLibrary.Base.ANIMA29, LoraLibrary.Base.ANIMA), B.takenBy(LoraLibrary.Base.ANIMA29))
        assertEquals(listOf(LoraLibrary.Base.ANIMA), B.takenBy(LoraLibrary.Base.ANIMA))
        assertEquals(emptyList<LoraLibrary.Base>(), B.takenBy(null))
        val g = Graph(listOf(Node("p", PromptNode.name), Node("s", SdSampler.ANIMA_DIT.name, mapOf("model" to "anima_29b_preview"), mapOf("prompt" to Source("p", "prompt")))))
        assertEquals(setOf(LoraLibrary.Base.ANIMA29, LoraLibrary.Base.ANIMA), PromptLoras.hintFor(g, "p").bases)
    }
}
