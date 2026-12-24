package com.abrah.nightmare

import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * ⭐ The owner's call, 2026-12-24: a Hugging Face LoRA's preview is loaded from Hugging Face's own hosts only. A repo's card is
 * its author's text, and an address in it was opened wherever it pointed, by every phone whose search listed the repo.
 */
@RunWith(RobolectricTestRunner::class)
class HuggingFacePreviewHostTest {

    private val file = "https://huggingface.co/a/b/resolve/main/x.png"

    private val others = listOf(
        "https://example.com/x.png",
        "http://huggingface.co/a/b/resolve/main/x.png",
        "https://huggingface.co.example.com/x.png",
        "https://nothuggingface.co/x.png",
        "https://nothf.co/x.png",
        "https://huggingface.co@example.com/x.png",
        "https://huggingface.co:pw@example.com/x.png",
        "https://example.com\\@huggingface.co/x.png",
        "https://example.com\\.huggingface.co/x.png",
        "https://example.com?.huggingface.co/x.png",
        "https://example.com#.hf.co/x.png",
        "https://example.com/huggingface.co/x.png",
        "https://someone.hf.space/x.png",
        "https://huggingface.co:8443/x.png",
        " https://huggingface.co/x.png",
    )

    /** The picture a search result shows for a repo whose card lists [urls]. */
    private fun thumb(vararg urls: String): String? {
        val widget = JSONArray(urls.map { JSONObject().put("output", JSONObject().put("url", it)) })
        val repo = JSONObject().put("id", "a/b").put("cardData", JSONObject().put("widget", widget))
        return LoraSources.parseHfItems(JSONArray(listOf(repo))).single().thumb
    }

    @Test
    fun onlyHuggingFacesOwnHostsGiveAPreview() {
        assertEquals("a file of the repo", file, thumb("x.png"))
        assertEquals(file, thumb(file))
        for (own in listOf("https://us.aws.cdn.hf.co/x?sig=1", "https://cdn-uploads.huggingface.co/x.png", "https://HuggingFace.co/x.png")) {
            assertTrue(own, LoraSources.isHuggingFace(own))
        }
        for (url in others) {
            assertFalse(url, LoraSources.isHuggingFace(url))
            if (url.startsWith("http")) assertNull(url, thumb(url))
        }
        assertEquals("the repo's own sample after another site's", file, thumb("https://example.com/x.png", "x.png"))
    }

    /** ⚠ Where the checked address leads is checked too: each redirect, before it is opened. */
    @Test
    fun aRedirectOffHuggingFaceIsNotOpened() {
        val opened = mutableListOf<String>()
        fun follow(vararg answers: String?): HttpURLConnection? {
            opened.clear()
            val left = answers.toMutableList()
            return LoraSources.openThumb(file) { url -> opened += url; Answer(url, left.removeAt(0)) }
        }
        val storage = "https://us.aws.cdn.hf.co/x?sig=1"
        assertNotNull(follow(null))
        assertNotNull("its storage", follow(storage, null))
        assertEquals(listOf(file, storage), opened)
        assertNotNull("a renamed repo, by its path", follow("/a/c/resolve/main/x.png", storage, null))
        assertEquals("https://huggingface.co/a/c/resolve/main/x.png", opened[1])
        for (url in others.filter { it.startsWith("http") } + "//example.com/x.png") {
            assertNull(url, follow(url))
            assertEquals("only the first address: $url", listOf(file), opened)
        }
        assertNull("in circles", follow(*Array(9) { file }))
    }

    /** One answer: a redirect to [to], or the picture. */
    private class Answer(url: String, private val to: String?) : HttpURLConnection(URL(url)) {
        override fun getResponseCode() = if (to == null) 200 else 302
        override fun getHeaderField(name: String?): String? = to.takeIf { name == "Location" }
        override fun connect() {}
        override fun disconnect() {}
        override fun usingProxy() = false
    }
}
