package com.abrah.nightmare

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** GitHub #194: TAEHV comes from our Hugging Face repo first (reachable via the mirror), madebyollin's GitHub is the fallback. */
class TaehvMirrorTest {
    @Test
    fun everyWanTaeIsOnHuggingFaceWithTheGithubFallback() {
        val specs = listOf(
            ModelCatalog.WAN22, ModelCatalog.WAN22_FUN, ModelCatalog.WAN22_A14B,
            ModelCatalog.WAN22_A14B_I2V, ModelCatalog.WAN21_NSFW13,
        )
        for (spec in specs) {
            val tae = spec.files.single { it.name == "tae.safetensors" }
            assertTrue(tae.url, tae.url.startsWith("https://huggingface.co/AbrahamPJ/nightmare-dit-engine/resolve/main/taehv/"))
            val fb = tae.fallbackUrl!!
            assertTrue(fb, fb.startsWith("https://raw.githubusercontent.com/madebyollin/taehv/"))
            assertEquals(tae.url.substringAfterLast('/'), fb.substringAfterLast('/'))
        }
    }

    @Test
    fun hexAnimaTaeHasTheSameTwoSources() {
        assertTrue(HexAnima.TAEW21.url.startsWith("https://huggingface.co/"))
        assertTrue(HexAnima.TAEW21.fallbackUrl!!.startsWith("https://raw.githubusercontent.com/"))
    }

    @Test
    fun hexAnimaAssetsAreOnHuggingFaceFirstWithTheReleaseAsFallback() {
        val hf = "https://huggingface.co/AbrahamPJ/nightmare-dit-engine/resolve/main/"
        val gh = "https://github.com/AbrahamPaulJ/nightmare-mobile/releases/download/hexanima-v69-1/"
        // ⭐ The runners moved on with Wan; the decoders beside them stayed on the first release.
        assertEquals(hf + "hexanima-v69-4.zip", HexAnima.HF_URL)
        assertEquals(gh.replace("v69-1", "v69-4") + "hexanima-v69-4.zip", HexAnima.URL)
        assertEquals(gh.replace("v69-1", "v69-2") + "hexanima-v69-2.zip", HexAnima.URL_BEFORE_IMPORTS)
        assertEquals(gh + "hexanima-v69-1.zip", HexAnima.URL_BEFORE_WAN)
        for (t in listOf(HexAnima.MOSS_VAE, HexAnima.ANIMA_VAE, HexAnima.ANIMA_VAE_V79)) {
            assertEquals(hf + t.file, t.url)
            assertEquals(gh + t.file, t.fallbackUrl)
        }
    }
}
