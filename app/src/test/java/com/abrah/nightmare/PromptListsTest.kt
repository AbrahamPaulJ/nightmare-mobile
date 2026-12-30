package com.abrah.nightmare

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/** ⭐ The dice's lists from the network ([PromptLists]): the index, the check of a file, a newer version, and what a failure leaves in place. */
@RunWith(RobolectricTestRunner::class)
class PromptListsTest {
    private val ctx get() = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var hf: PromptListServer

    @Before
    fun up() { PromptListServer.wipe(ctx); hf = PromptListServer(ctx) }

    @After
    fun down() { hf.close(); PromptListServer.wipe(ctx) }

    private fun install(family: String = "moss", cancelled: () -> Boolean = { false }) = PromptLists.install(ctx, family, {}, cancelled)
    private fun here(family: String = "moss") = PromptLists.file(ctx, family).takeIf { it.isFile }?.let { PromptPacks.read(it.readText(), family) }
    private fun folder() = File(ctx.filesDir, "prompts").list().orEmpty().sorted()

    /** ⚠ A flow asks for its list by itself: a test without a server of its own must not get as far as Hugging Face. */
    @Test
    fun noTestReachesHuggingFace() {
        Prefs.setDownloadBase(ctx, Prefs.HF_ORIGIN)
        val why = runCatching { PromptLists.refresh(ctx) }.exceptionOrNull()
        assertEquals("no network under Robolectric", why?.message)
        assertEquals("no network under Robolectric", runCatching { install() }.exceptionOrNull()?.message)
    }

    // ---- the index ----

    private fun index(change: JSONObject.() -> Unit = {}, line: JSONObject.() -> Unit = {}): String = JSONObject().put("format", 1).put("lists", JSONArray().put(
        JSONObject().put("family", "moss").put("name", "MOSS-Image").put("version", 2).put("count", 3).put("bytes", 100)
            .put("sha256", "ab".repeat(32)).put("url", "https://huggingface.co/a/b/resolve/main/moss-2.json").apply(line),
    )).apply(change).toString()

    @Test
    fun aWrongIndexIsRefusedWhole() {
        assertEquals(listOf("moss" to 2), PromptLists.readIndex(index()).map { it.family to it.version })
        assertEquals("a later version's field", 1, PromptLists.readIndex(index(line = { put("new", 1) })).size)
        assertEquals("a later version's family", 0, PromptLists.readIndex(index(line = { put("family", "krea") })).size)
        val wrong = mapOf(
            "cut off" to index().dropLast(9),
            "format" to index({ put("format", 2) }),
            "another host" to index(line = { put("url", "https://example.com/moss-2.json") }),
            "a host that begins like it" to index(line = { put("url", "https://huggingface.co.example.com/moss-2.json") }),
            "no sha256" to index(line = { put("sha256", "") }),
            "no bytes" to index(line = { put("bytes", 0) }),
            "far too many bytes" to index(line = { put("bytes", 5L shl 30) }),
            "no prompts" to index(line = { put("count", 0) }),
            "a family twice" to index({ getJSONArray("lists").put(getJSONArray("lists").getJSONObject(0)) }),
        )
        for ((what, text) in wrong) assertTrue(what, runCatching { PromptLists.readIndex(text) }.isFailure)
    }

    @Test
    fun aBadIndexLeavesTheKeptOne() {
        hf.host("moss", 2, "a", "b")
        PromptLists.refresh(ctx)
        hf.files["index.json"] = "<html>busy</html>".toByteArray()
        assertTrue(runCatching { PromptLists.refresh(ctx) }.isFailure)
        assertEquals(listOf(2), PromptLists.known(ctx).map { it.version })
        assertEquals(listOf("index.json"), folder())
    }

    // ---- a list ----

    @Test
    fun aListComesThroughTheMirrorAndIsWhole() {
        hf.host("moss", 2, "a", "b")
        val pack = install()
        assertEquals(2 to 2, pack.version to pack.prompts.size)
        assertEquals(pack, here())
        assertEquals("the control: both from here", listOf("index.json", "moss-2.json"), hf.asked.toList())
        assertEquals(listOf("index.json", "moss.json"), folder())
    }

    /** ⚠ Whatever is wrong with the new one, the old one stays and nothing half lies beside it. */
    @Test
    fun aBadFileLeavesTheOldList() {
        hf.host("moss", 2, "a", "b")
        val old = install()
        fun refused(what: String) {
            assertTrue(what, runCatching { install() }.isFailure)
            assertEquals(what, old, here())
            assertEquals(what, listOf("index.json", "moss.json"), folder())
        }
        // ⚠ The same length as the file here: a check that trusts a size would take it.
        hf.host("moss", 3, "c", "d") { put("sha256", "00".repeat(32)) }
        assertEquals("the control: as long as the old one", hf.files["moss-2.json"]!!.size, hf.files["moss-3.json"]!!.size)
        refused("sha256")
        hf.host("moss", 3, "c", "d"); hf.files["moss-3.json"] = hf.files["moss-3.json"]!!.copyOf(60)
        refused("cut off")
        hf.host("moss", 3, "c", "d") { put("count", 5) }
        refused("another count")
        hf.host("moss", 3, "c", "d") { put("version", 4) }
        refused("another version")
        hf.host("moss", 3, "c", "d"); hf.files.remove("moss-3.json")
        refused("not there")
        hf.host("moss", 3, "c", "d")
        assertEquals("the control: a good one is taken", 3, install().version)
        assertEquals(3, here()?.version)
    }

    @Test
    fun aCancelLeavesTheOldList() {
        hf.host("moss", 2, "a", "b")
        val old = install()
        hf.host("moss", 3, "c", "d")
        assertTrue(runCatching { install { true } }.exceptionOrNull() is ModelInstaller.Cancelled)
        assertEquals(old, here())
        assertEquals(listOf("index.json", "moss.json"), folder())
    }

    /** ⭐ Half a round rolled, then Update: what he has seen stays seen where the new list still has it. */
    @Test
    fun anUpdateKeepsWhatWasSeen() {
        hf.host("moss", 2, "a", "b", "c", "d")
        val two = install()
        val seen = (1..2).map { PromptPacks.roll(ctx, two) }.toSet()
        assertFalse(PromptPacks.roundOver(ctx, two))
        hf.host("moss", 3, "a", "b", "c", "d", "e", "f")
        val three = install()
        val rest = (1..4).map { PromptPacks.roll(ctx, three) }.toSet()
        assertEquals(setOf("a", "b", "c", "d", "e", "f").map { "text $it" }.toSet() - seen, rest)
        assertTrue(PromptPacks.roundOver(ctx, three))
    }

    @Test
    fun withoutANetworkTheListHereIsRead() {
        hf.host("moss", 2, "a", "b")
        install()
        hf.close()
        Prefs.setDownloadBase(ctx, "http://127.0.0.1:1/")
        assertTrue(runCatching { PromptLists.refresh(ctx) }.isFailure)
        PromptPacks.forget()
        PromptPacks.ensureLoaded(ctx)
        assertEquals(setOf("moss"), PromptPacks.packs?.keys)
        assertEquals(1, PromptLists.known(ctx).size)
    }

    /** ⚠ An app killed in the middle of a download. */
    @Test
    fun theRestOfADownloadGoesAtTheNextStart() {
        val dir = File(ctx.filesDir, "prompts").apply { mkdirs() }
        File(dir, "moss.json123.part").writeText("{")
        PromptPacks.ensureLoaded(ctx)
        assertEquals(emptyList<String>(), folder())
        assertEquals(emptyMap<String, Any>(), PromptPacks.packs)
    }
}
