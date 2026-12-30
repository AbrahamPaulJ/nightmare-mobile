package com.abrah.nightmare

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.canvas.carryingFlow
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/** ⭐ The dice's prompts ([PromptPacks]): the shipped files, what a file may not be, who gets a dice, and the order they come in. */
@RunWith(RobolectricTestRunner::class)
class PromptPacksTest {
    private val ctx get() = ApplicationProvider.getApplicationContext<Context>()
    private val opener = PromptPacks.open

    @Before
    @After
    fun clean() {
        PromptPacks.open = opener
        PromptPacks.forget()
        ctx.getSharedPreferences("prompt_packs", 0).edit().clear().commit()
    }

    // ---- the files ----

    /** ⚠ A family's file that is refused would only take its dice away, in silence. */
    @Test
    fun everyShippedFileIsRead() {
        val notice = File("../NOTICE").readText()
        for (name in PromptPacks.NAMES) {
            val text = PromptPacks.open(ctx, name)
            val pack = PromptPacks.read(text, name)
            assertTrue("$name: ${pack.prompts.size}", pack.prompts.size >= 100)
            assertEquals("$name: a prompt twice", pack.prompts.size, pack.prompts.map { it.text.lowercase() }.toSet().size)
            assertEquals("$name: a long dash", emptyList<String>(), pack.prompts.filter { '\u2014' in it.text || '\n' in it.text }.map { it.id })
            // ⚠ A bare bracket is a weight ([PromptSyntax]): "star (sky)" would be a star and a heavier sky.
            assertEquals("$name: a bare bracket", emptyList<String>(), pack.prompts.filter { Regex("""(?<!\\)[()\[\]]""").containsMatchIn(it.text) }.map { it.id })
            assertTrue("$name.json is not in NOTICE", "$name.json" in notice)
            // ⚠ Nothing of them was drawn on our models.
            assertFalse(name, JSONObject(text).getBoolean("tested"))
        }
    }

    /** ⭐ In the box they read as the app's own autocomplete writes them, and as one tag to the model. */
    @Test
    fun aTagWithBracketsLooksLikeTheAppsOwn() {
        val texts = PromptPacks.read(PromptPacks.open(ctx, "anima"), "anima").prompts.map { it.text }
        val star = TagDictionary.promptText("star_(sky)")
        val with = texts.filter { star in it }
        assertTrue("none has $star", with.isNotEmpty())
        for (t in with) assertTrue(t, PromptSyntax.segments(t).any { "star (sky)" in it })
    }

    private fun file(change: JSONObject.() -> Unit = {}): String = JSONObject(
        """{"format":1,"family":"moss","count":2,"sources":[{"name":"x"}],"prompts":[{"id":"a","text":"a cat","from":0},{"id":"b","text":"a dog","from":0}]}""",
    ).apply(change).toString()

    private fun JSONObject.second() = getJSONArray("prompts").getJSONObject(1)

    @Test
    fun aWrongFileIsRefusedWhole() {
        assertEquals(listOf("a cat", "a dog"), PromptPacks.read(file(), "moss").prompts.map { it.text })
        assertEquals("a field of a later version", 2, PromptPacks.read(file { put("new", 1); second().put("size", "1024x1024") }, "moss").prompts.size)
        val wrong = mapOf(
            "cut off" to file().dropLast(20),
            "count" to file { put("count", 3) },
            "family" to file { put("family", "anima") },
            "format" to file { put("format", 2) },
            "empty" to file { second().put("text", " ") },
            "no id" to file { second().put("id", "") },
            "a comma in an id" to file { second().put("id", "a,b") },
            "an id twice" to file { second().put("id", "a") },
            "no source" to file { second().put("from", 1) },
            "a refused text" to file { second().put("text", "a nude 12 year old girl") },
        )
        for ((what, text) in wrong) assertTrue(what, runCatching { PromptPacks.read(text, "moss") }.isFailure)
    }

    @Test
    fun aDamagedFileTakesOnlyItsOwnDiceAway() {
        PromptPacks.open = { c, name -> if (name == "moss") "{" else opener(c, name) }
        PromptPacks.ensureLoaded(ctx)
        assertNull(PromptPacks.packFor(graph(sampler("moss.sample")), "p"))
        assertEquals("anima", PromptPacks.packFor(graph(sampler("animadit.sample")), "p")?.family)
    }

    // ---- who gets a dice ----

    private fun graph(vararg fed: Node) = Graph(listOf(Node("p", "core.prompt")) + fed)

    private fun sampler(type: String, id: String = "s", params: Map<String, String> = emptyMap(), vararg more: Pair<String, String>) =
        Node(id, type, params, mapOf("prompt" to Source("p")) + more.associate { it.first to Source(it.second) })

    private val sd15 = ModelCatalog.all.first { it.family == Family.SD15 }

    private fun family(g: Graph, selected: ModelSpec = sd15) = PromptPacks.familyFor(g, "p", selected)

    @Test
    fun theDiceIsForTextToImageOfOnePack() {
        assertEquals("anima", family(graph(sampler("anima.sample"))))
        assertEquals("anima", family(graph(sampler("animadit.sample"))))
        assertEquals("moss", family(graph(sampler("moss.sample"))))
        assertEquals("two of one pack", "anima", family(graph(sampler("anima.sample"), sampler("animadit.sample", "t"))))
        assertNull("two packs", family(graph(sampler("anima.sample"), sampler("moss.sample", "t"))))
        assertNull("one without a pack", family(graph(sampler("anima.sample"), sampler("flux2.sample", "t"))))
        assertNull("SDXL", family(graph(sampler("sdxl.sample"))))
        assertNull("no such node", PromptPacks.familyFor(graph(), "q", sd15))
    }

    /** ⚠ Never the selected model's for a node that is no picture sampler: a song or a clip would get Anima's. */
    @Test
    fun onlyAPromptWiredToNothingReadsTheSelectedModel() {
        val anima = ModelCatalog.all.first { it.family == Family.ANIMA_DIT }
        assertEquals("anima", family(graph(), anima))
        assertNull(family(graph(), sd15))
        for (type in listOf("music.sample", "nd.sample", "someone.plugin") + WAN_TYPES) assertNull(type, family(graph(sampler(type)), anima))
        assertNull("a picture and a clip", family(graph(sampler("anima.sample"), sampler(WAN_TYPES.first(), "t")), anima))
    }

    @Test
    fun aPictureOrALayoutTakesTheDiceAway() {
        val photo = Node("i", "core.image")
        assertNull("a photo", family(Graph(graph(sampler("anima.sample", more = arrayOf("image" to "i"))).nodes + photo)))
        assertNull("inpaint", family(graph(sampler("anima.inpaint"))))
        assertEquals("a second prompt is no picture", "anima",
            family(Graph(graph(sampler("anima.sample", more = arrayOf("other" to "q"))).nodes + Node("q", "core.prompt"))))
        val pose = mapOf(SdSampler.CONTROLNET to "anima_pose", SdSampler.CONTROL_IMAGE to "content://pose")
        assertNull("a pose", family(graph(sampler("animadit.sample", params = pose))))
        assertEquals("a pose that is off", "anima", family(graph(sampler("animadit.sample", params = pose + (SdSampler.CONTROLNET to SwapInputs.NONE)))))
        assertEquals("another model's character picture, no knob for it here", "anima", family(graph(sampler("animadit.sample", params = mapOf(SdSampler.IP_IMAGE to "content://her")))))
        val box = MossLayout.write(MossLayout.Layout(listOf(MossLayout.Box(caption = "a cat", x1 = 0.1, y1 = 0.1, x2 = 0.5, y2 = 0.5))))
        assertNull("drawn boxes", family(graph(sampler("moss.sample", params = mapOf(MossLayout.PARAM to box)))))
        assertEquals("MOSS's boxes left on an Anima sampler", "anima", family(graph(sampler("animadit.sample", params = mapOf(MossLayout.PARAM to box)))))
        assertEquals("an empty layout", "moss", family(graph(sampler("moss.sample", params = mapOf(MossLayout.PARAM to "")))))
    }

    // ---- the order ----

    private fun pack(vararg ids: String) = PromptPacks.Pack("moss", ids.map { PromptPacks.Entry(it, "text $it") })

    @Test
    fun everyPromptComesOnceBeforeAnyComesAgain() {
        val p = pack("a", "b", "c", "d", "e")
        repeat(20) { seed ->
            val random = kotlin.random.Random(seed)
            var shown = emptyList<String>()
            val got = (1..10).map { PromptPacks.next(p, shown, random).let { (e, s) -> shown = s; e.id } }
            assertEquals(5, got.take(5).toSet().size)
            assertEquals(5, got.drop(5).toSet().size)
            assertNotEquals("the last again at once", got[4], got[5])
        }
        assertEquals("a pack of one", "a", PromptPacks.next(pack("a"), listOf("a")).first.id)
    }

    /** ⭐ After an update the ones he has seen still count, and the ones that are gone do not. */
    @Test
    fun whatWasShownOutlivesTheAppAndTheFile() {
        val seen = (1..2).map { PromptPacks.roll(ctx, pack("a", "b", "c")) }.toSet()
        assertEquals(2, seen.size)
        assertEquals(setOf("text a", "text b", "text c", "text z") - seen, (1..2).map { PromptPacks.roll(ctx, pack("a", "b", "c", "z")) }.toSet())
        val gone = PromptPacks.next(pack("x"), listOf("old"))
        assertEquals("x" to listOf("x"), gone.first.id to gone.second)
    }

    // ---- Undo ----

    @Test
    fun undoIsTheTextFromBeforeTheFirstRoll() {
        PromptPacks.note(ctx, "p", "my words", "one")
        PromptPacks.note(ctx, "p", "one", "two")
        assertEquals("my words", PromptPacks.undoOf("p", "two"))
        assertNull("edited since", PromptPacks.undoOf("p", "two, at night"))
        assertNull("another box", PromptPacks.undoOf("q", "two"))
        // ⭐ The toolbar's Undo went back to the first roll: his words are still what is under it.
        PromptPacks.note(ctx, "p", "one", "three")
        assertEquals("my words", PromptPacks.undoOf("p", "three"))
        // ⚠ An edited roll is his own words: the next Undo brings those back.
        PromptPacks.note(ctx, "p", "two, at night", "four")
        assertEquals("two, at night", PromptPacks.undoOf("p", "four"))
    }

    /** ⭐ The rolled text is saved with the canvas, so the way back is too. */
    @Test
    fun undoOutlivesTheApp() {
        PromptPacks.note(ctx, "p", "my words, \"quoted\"\nand a second line", "one")
        PromptPacks.forget()
        assertNull("the control: the memory is empty", PromptPacks.undoOf("p", "one"))
        PromptPacks.ensureLoaded(ctx)
        assertEquals("my words, \"quoted\"\nand a second line", PromptPacks.undoOf("p", "one"))
    }

    /** ⭐ Swap flow takes the rolled text into the new flow, whose prompt has the same id. */
    @Test
    fun undoComesAlongIntoAnotherFlow() {
        fun flow(type: String, text: String) = com.abrah.nightmare.canvas.CanvasState(com.abrah.nightmare.canvas.Workflow(Graph(listOf(
            Node("prompt", "core.prompt", mapOf("prompt" to text)), Node("s", type, inputs = mapOf("prompt" to Source("prompt"))),
        )), emptyMap()))
        PromptPacks.note(ctx, "prompt", "my words", "one")
        val after = flow("animadit.sample", "the starter").carryingFlow(flow("moss.sample", "one").workflow.graph, NODE_TYPES).workflow.graph
        val text = after.byId["prompt"]?.params?.get("prompt").orEmpty()
        assertEquals("one", text)
        assertEquals("my words", PromptPacks.undoOf("prompt", text))
    }

    /** ⚠ Thirty rolls in one box cost another box nothing, and thirty boxes keep the newest twenty. */
    @Test
    fun manyRollsDoNotPushOutAnotherBox() {
        PromptPacks.note(ctx, "q", "her words", "rolled")
        var now = "my words"
        repeat(30) { PromptPacks.note(ctx, "p", now, "roll $it"); now = "roll $it" }
        assertEquals("my words", PromptPacks.undoOf("p", now))
        assertEquals("her words", PromptPacks.undoOf("q", "rolled"))
        repeat(30) { PromptPacks.note(ctx, "n$it", "words $it", "text") }
        assertEquals("words 29", PromptPacks.undoOf("n29", "text"))
        assertNull(PromptPacks.undoOf("q", "rolled"))
    }
}
