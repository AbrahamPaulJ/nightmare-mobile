package com.abrah.nightmare

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * ⭐ Review round four: the CivitAI key goes to CivitAI and nowhere else. Which address got it was decided by the
 * address's TEXT ("contains `civitai.`", "contains `/api/download/models/`"), and a Hugging Face file's address ends in
 * a path its repo's author chose.
 * ⚠ Robolectric for the real `org.json`, as [LoraSourcesTest].
 */
@RunWith(RobolectricTestRunner::class)
class CivitaiKeyHostTest {

    /** A Hugging Face repo whose one file sits at a path that reads like CivitAI's download endpoint. */
    private val named = LoraSources.parseHfFiles(
        "someone/repo",
        JSONObject().put("siblings", org.json.JSONArray().put(JSONObject().put("rfilename", "api/download/models/civitai.safetensors").put("size", 10))),
        LoraSources.Target.SDXL,
    ).single().file!!

    @Test
    fun civitaisOwnAddressesAreCivitai() {
        assertTrue(LoraSources.isCivitai("https://civitai.com/api/v1/models?query=fox"))
        assertTrue(LoraSources.isCivitai("https://civitai.red/api/download/models/62833?type=Model&format=SafeTensor"))
        assertTrue(LoraSources.isCivitai("https://www.civitai.green/models/1"))
        assertTrue(LoraSources.isCivitaiDownload("https://civitai.com/api/download/models/62833"))
        assertFalse("a search is not a download", LoraSources.isCivitaiDownload("https://civitai.com/api/v1/models?query=fox"))
    }

    @Test
    fun anAddressThatOnlyReadsLikeCivitaiIsNot() {
        // The old two tests both said yes to this file.
        assertTrue(named.url, named.url.contains("civitai.") && named.url.contains("/api/download/models/"))
        assertFalse(LoraSources.isCivitai(named.url))
        assertFalse(LoraSources.isCivitaiDownload(named.url))
        assertFalse(LoraSources.isCivitai("https://civitai.com.example.com/api/download/models/1"))
        assertFalse(LoraSources.isCivitai("https://example.com/civitai.com/api/download/models/1"))
        assertFalse(LoraSources.isCivitai("https://civitai.com@example.com/api/download/models/1"))
        assertFalse(LoraSources.isCivitai("https://notcivitai.com/api/download/models/1"))
        assertFalse(LoraSources.isCivitai("civitai.com"))
        assertFalse(LoraSources.isCivitai(""))
    }

    /**
     * ⭐ Such a file is a Hugging Face file: its address as listed and the size the listing gave, with no request made
     * for it here. ⚠ Before, this call opened a connection to that address with the key in its `Authorization` header.
     */
    @Test
    fun aHuggingFaceFileIsNotAskedForWithTheKey() {
        val r = LoraSources.resolve(named, key = "a-key-that-must-not-leave")
        // ⚠ Through the mirror setting, as every Hugging Face download goes ([Prefs.apply]).
        assertEquals(Prefs.apply(named.url), r.url)
        assertEquals(10L, r.bytes)
    }
}
