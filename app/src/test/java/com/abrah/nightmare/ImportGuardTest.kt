package com.abrah.nightmare

import java.io.ByteArrayInputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

/** ⭐ A picked checkpoint is refused by the LoRA and embedding imports, a real LoRA or embedding is not ([ImportGuard]). */
class ImportGuardTest {
    private fun safetensors(json: String): ByteArray {
        val body = json.toByteArray()
        val head = ByteArray(8)
        var n = body.size.toLong()
        for (i in 0 until 8) { head[i] = (n and 0xFF).toByte(); n = n shr 8 }
        return head + body + ByteArray(64)
    }

    private fun kindOf(bytes: ByteArray): () -> CustomModels.ImportKind? =
        { CustomModels.sniffImport("x.safetensors") { ByteArrayInputStream(bytes) } }

    private val lora = safetensors("""{"lora_unet_input_blocks_4_1_proj_in.lora_down.weight":{}}""")
    private val sd15 = safetensors("""{"model.diffusion_model.input_blocks.0.0.weight":{},"cond_stage_model.transformer.x":{}}""")

    @Test
    fun aFileOverTheCapIsRefusedWithoutReadingIt() {
        var read = false
        val r = ImportGuard.refusal(6L shl 30) { read = true; CustomModels.ImportKind.Lora }
        assertEquals(ImportGuard.Refusal.TooLarge(6144), r)
        assertFalse("a 6 GB file is refused by its size alone", read)
    }

    @Test
    fun anSd15CheckpointUnderTheCapIsRefusedByItsHeader() {
        // ⚠ An SD 1.5 checkpoint in fp16 is 2,132,625,894 bytes: under the 2 GiB cap.
        val sd = ImportGuard.Refusal.Checkpoint("an SD 1.5 or SDXL checkpoint")
        assertEquals(sd, ImportGuard.refusal(2_132_625_894L, kindOf(sd15)))
        assertEquals(sd, ImportGuard.refusal(-1L, kindOf(sd15)))
    }

    @Test
    fun aLoraAnEmbeddingAndAnUnknownTableStillImport() {
        assertNull(ImportGuard.refusal(1_700L shl 20, kindOf(lora)))
        assertNull(ImportGuard.refusal(4_000L, kindOf(safetensors("""{"emb_params":{}}"""))))
        // ⚠ A LoRA in a layout the header reading does not know reads as a DiT checkpoint: never refused for it.
        assertNull(ImportGuard.refusal(300L shl 20, kindOf(safetensors("""{"blocks.0.w":{}}"""))))
        assertNull(ImportGuard.refusal(-1L) { null })
        assertNull(ImportGuard.refusal(LoraSources.MAX_LORA_BYTES) { null })
    }
}
