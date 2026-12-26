package com.abrah.nightmare

import androidx.test.core.app.ApplicationProvider
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * ⭐ A text encoder picked as a picture model is refused before the copy (Saved #9849), and no picture model is.
 * `import_kinds.json.gz`: the real tensor names of 9 encoders and 20 picture and video models, layers 0 and 1 only,
 * read off Hugging Face on 2026-12-25. `is` is "encoder", the family the import reads, or "" for one it does not know.
 */
@RunWith(RobolectricTestRunner::class)
class EncoderImportTest {
    private val ctx get() = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val real = JSONObject(java.util.zip.GZIPInputStream(javaClass.getResourceAsStream("/headers/import_kinds.json.gz")!!).reader().readText())
    private fun namesOf(file: String) = real.getJSONObject(file).getJSONArray("names").let { a -> List(a.length()) { a.getString(it) } }
    private val encoders = real.keys().asSequence().filter { real.getJSONObject(it).getString("is") == "encoder" }.toList()
    private val models = real.keys().asSequence().toList() - encoders.toSet()

    private fun table(names: List<String>) = names.joinToString(",", "{", "}") { """"$it":{"dtype":"F16","shape":[8,8],"data_offsets":[0,0]}""" }
    private fun safetensors(json: String): ByteArray = json.toByteArray().let {
        ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(it.size.toLong()).array() + it
    }

    @Test fun everyRealEncoderIsRefused() {
        assertEquals(9, encoders.size)
        for (f in encoders) {
            assertEquals(f, CustomModels.ImportKind.TextEncoder, CustomModels.kindOfHeader(table(namesOf(f))))
            // A LoRA or embedding pick of the same file, under the size cap.
            assertEquals(f, ImportGuard.Refusal.TextEncoder, ImportGuard.refusal(246L shl 20) { CustomModels.kindOfHeader(table(namesOf(f))) })
        }
    }

    @Test fun noRealPictureModelIsRefused() {
        assertEquals(20, models.size)
        for (f in models) {
            // ⭐ The one video model among them has its own answer ([VideoImportTest]).
            if ("Wan2" in f) { assertEquals(f, CustomModels.ImportKind.Video, CustomModels.kindOfHeader(table(namesOf(f)))); continue }
            val family = real.getJSONObject(f).getString("is").takeIf { it.isNotEmpty() }?.let { Family.valueOf(it) }
            assertEquals(f, CustomModels.ImportKind.Checkpoint(family), CustomModels.kindOfHeader(table(namesOf(f))))
        }
    }

    /** ⚠ An all-in-one file carries its encoder beside the model: ComfyUI's prefixes, and bare names. */
    @Test fun aModelWithItsEncoderInsideIsNotRefused() {
        for (m in models) for (e in encoders) {
            val prefixed = namesOf(m).map { "model.diffusion_model." + it.removePrefix("model.diffusion_model.") } + namesOf(e).map { "text_encoders.x.transformer.$it" }
            assertFalse("$m + $e", CustomModels.isTextEncoder(table(prefixed)))
            if (real.getJSONObject(m).getString("is").isNotEmpty()) assertFalse("$m + $e, bare", CustomModels.isTextEncoder(table(namesOf(m) + namesOf(e))))
        }
    }

    /** ⚠ A LoRA names the layers it changes: an encoder's too. */
    @Test fun aLoraForAnEncoderIsStillALora() {
        val lora = table(listOf("text_model.encoder.layers.0.self_attn.q_proj.lora_A.weight", "text_model.encoder.layers.0.self_attn.q_proj.lora_B.weight"))
        assertEquals(CustomModels.ImportKind.Lora, CustomModels.kindOfHeader(lora))
        val other = table(listOf("model.layers.0.self_attn.q_proj.diff.weight"))
        assertNull(ImportGuard.refusal(1L shl 20) { CustomModels.kindOfHeader(other) })
    }

    /** ⭐ On a family's own page the person has named the family: refused all the same, and nothing is written. */
    @Test fun aPickOnAFamilysPageIsRefusedBeforeTheCopy() {
        val says = ctx.getString(R.string.import_is_text_encoder)
        for (f in encoders) {
            val phases = mutableListOf<String>()
            val e = runCatching {
                CustomModels.importDit(ctx, "zimage_abliterated", Family.ZIMAGE, { ByteArrayInputStream(safetensors(table(namesOf(f)))) }, { phases += it.phase })
            }.exceptionOrNull()
            assertEquals(f, says, e?.message)
            assertEquals(f, listOf("checking the file"), phases.distinct())
        }
        assertFalse(File(ModelCatalog.root(ctx), "zimage_abliterated").exists())
    }

    /** ⭐ One imported by an earlier version: [BackendProcess] asks this before it starts the engine. */
    @Test fun anEncoderAlreadyImportedIsFoundAtRun() {
        val dir = File(ctx.cacheDir, "old_import").apply { mkdirs() }
        try {
            val weights = File(dir, ModelSpec.DIT_WEIGHTS)
            assertFalse("no weights", CustomModels.importedEncoder(dir))
            weights.writeBytes(safetensors(table(namesOf(encoders.first()))))
            assertTrue(CustomModels.importedEncoder(dir))
            weights.writeBytes(safetensors(table(namesOf(models.first()))))
            assertFalse(CustomModels.importedEncoder(dir))
            weights.writeBytes(ByteArray(64) { 7 })
            assertFalse("unreadable: the engine's to report", CustomModels.importedEncoder(dir))
        } finally {
            dir.deleteRecursively()
        }
    }
}
