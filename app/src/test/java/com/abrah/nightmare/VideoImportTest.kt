package com.abrah.nightmare

import androidx.test.core.app.ApplicationProvider
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * ⭐ GitHub #229: a video model picked with the Models "+" is told as one, before the copy, and every picture family still imports.
 * `video_kinds.json.gz`: the real tensor names of 9 video files, blocks 0 and 1 only, read off Hugging Face on 2026-12-27.
 */
@RunWith(RobolectricTestRunner::class)
class VideoImportTest {
    private val ctx get() = ApplicationProvider.getApplicationContext<android.content.Context>()
    private fun fixture(name: String) = JSONObject(java.util.zip.GZIPInputStream(javaClass.getResourceAsStream("/headers/$name")!!).reader().readText())
    private val video = fixture("video_kinds.json.gz").let { j -> j.keys().asSequence().associateWith { f -> j.getJSONArray(f).let { a -> List(a.length()) { a.getString(it) } } } }

    private fun table(names: List<String>) = names.joinToString(",", "{", "}") { """"$it":{"dtype":"F16","shape":[8,8],"data_offsets":[0,0]}""" }
    private fun file(names: List<String>): ByteArray = table(names).toByteArray().let {
        ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(it.size.toLong()).array() + it
    }

    @Test fun everyRealVideoFileIsToldAsOne() {
        for (what in listOf("1.3B", "5B", "14B", "Diffusers", "Hunyuan", "LTX")) assertTrue(what, video.keys.any { what in it })
        for ((f, names) in video) {
            assertEquals(f, CustomModels.ImportKind.Video, CustomModels.sniffImport(f.substringAfterLast('/')) { ByteArrayInputStream(file(names)) })
            // ComfyUI's prefix is on some of them and not on others.
            val bare = names.map { it.removePrefix("model.diffusion_model.") }
            assertEquals(f, CustomModels.ImportKind.Video, CustomModels.kindOfHeader(table(bare)))
            assertEquals(f, CustomModels.ImportKind.Video, CustomModels.kindOfHeader(table(bare.map { "model.diffusion_model.$it" })))
        }
    }

    /** ⚠ One real file of each picture family, and more: none is taken for a video model. */
    @Test fun everyPictureFamilyIsStillOffered() {
        val real = fixture("import_kinds.json.gz")
        val seen = mutableSetOf<Family>()
        for (f in real.keys()) {
            val family = real.getJSONObject(f).getString("is").takeIf { it.isNotEmpty() && it != "encoder" }?.let { Family.valueOf(it) } ?: continue
            val a = real.getJSONObject(f).getJSONArray("names")
            assertEquals(f, CustomModels.ImportKind.Checkpoint(family), CustomModels.kindOfHeader(table(List(a.length()) { a.getString(it) })))
            seen += family
        }
        assertEquals(com.abrah.nightmare.ui.IMPORTABLE_DIT.toSet() - seen, emptySet<Family>())
    }

    /** ⚠ A LoRA for Wan is a LoRA, and imports as one. */
    @Test fun aWanLoraIsStillALora() {
        val names = listOf("diffusion_model.blocks.0.self_attn.q.lora_A.weight", "diffusion_model.blocks.0.self_attn.q.lora_B.weight", "diffusion_model.patch_embedding.lora_A.weight")
        assertEquals(CustomModels.ImportKind.Lora, CustomModels.kindOfHeader(table(names)))
    }

    /** ⭐ On a family's own page too, and nothing is written. The sentence names the app's own video models. */
    @Test fun aPickOnAFamilysPageIsRefusedBeforeTheCopy() {
        val names = video.entries.first { "5B" in it.key }.value
        val e = runCatching {
            CustomModels.importDit(ctx, "my_video", Family.ZIMAGE, { ByteArrayInputStream(file(names)) }, {})
        }.exceptionOrNull()
        assertEquals(CustomModels.videoModelText(ctx), e?.message)
        assertFalse(File(ModelCatalog.root(ctx), "my_video").exists())
    }

    /** ⚠ Only what the phone can have is named: the 14B and H3 ask for more than an 8 GB 8s Gen 4 has. */
    @Test fun theSentenceNamesThisPhonesModels() {
        val big = CustomModels.videoModelText(ctx, DeviceProbe.Caps(arch = 81, vtcmMb = 8, measured = true, soc = "SM8850", ramBytes = 12L * 1000 * 1000 * 1000 * 95 / 100))
        for (m in listOf("Wan 2.2 Turbo", "Wan 2.2 14B", "MiniMax H3")) assertTrue(big, m in big)
        val small = CustomModels.videoModelText(ctx, DeviceProbe.Caps(arch = 73, vtcmMb = 8, measured = true, soc = "SM8735", ramBytes = 7_510L * 1024 * 1024))
        assertTrue(small, "Wan 2.2 Turbo" in small)
        for (m in listOf("14B", "H3", "Neodragon")) assertFalse(small, m in small)
        val none = CustomModels.videoModelText(ctx, DeviceProbe.Caps(arch = 0, vtcmMb = 0, measured = false, soc = "MT6989", qualcomm = false))
        assertEquals(ctx.getString(R.string.import_is_video_none), none)
        assertFalse("mature: only where the person asked for it", "NSFW" in big)
    }
}
