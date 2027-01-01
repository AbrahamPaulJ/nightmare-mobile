package com.abrah.nightmare.agent

import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.HarnessViewModel
import com.abrah.nightmare.IMAGE_SAMPLER_TYPES
import com.abrah.nightmare.MediaOutputNode
import com.abrah.nightmare.ModelCatalog
import com.abrah.nightmare.api.ApiCore
import com.abrah.nightmare.canvas.RECIPES
import com.abrah.nightmare.canvas.madeFor
import com.abrah.nightmare.retargetedGraph
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** ⭐ [heldToModel] with the five messages of the PC test (2026-12-30) whose CFG or steps nobody asked for. */
@RunWith(RobolectricTestRunner::class)
class MadeForHeldTest {

    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val vm = HarnessViewModel(app)
    @get:org.junit.Rule val chats = com.abrah.nightmare.onTheChatsFlow { vm }
    private var said: String? = ""
    private var offered: String? = null
    private val tools = AgentTools(
        app,
        ApiCore(app, com.abrah.nightmare.HarnessOps(app, object : com.abrah.nightmare.HarnessOps.Sink {
            override fun say(text: String, bad: Boolean) {}
        }), "agent"),
        // ⚠ Identity: the test IS the main thread.
        VmCanvasHost(vm) { it() },
        said = { said },
        offered = { offered },
    )

    private fun opened(model: String, flow: String = "txt2img"): String {
        val f = RECIPES.first { it.id == flow }.build()
        vm.openWorkflow(f.copy(graph = retargetedGraph(f.graph, vm.nodeTypes, ModelCatalog.byId(model)!!)))
        return sampler()
    }

    private fun sampler() = vm.canvas.workflow.graph.nodes.single { it.type in IMAGE_SAMPLER_TYPES }.id
    private fun params(id: String) = vm.canvas.workflow.graph.byId.getValue(id).params
    /** What the node runs with: its own value, else its type's. */
    private fun value(id: String, k: String): Double? {
        val n = vm.canvas.workflow.graph.byId.getValue(id)
        return (n.params[k] ?: vm.nodeTypes[n.type]?.widgets?.firstOrNull { it.name == k }?.default)?.toDoubleOrNull()
    }

    /** The call's answer, after it was taken. */
    private fun set(message: String?, args: JSONObject): JSONObject {
        said = message
        val r = tools.call("set_params", args)
        assertTrue(r.json.toString(), r.ok)
        return r.json
    }

    private fun set(message: String?, args: String) = set(message, JSONObject(args))

    @Test
    fun theFiveMessagesOfThePcTestKeepTheModelsOwnValues() {
        class Case(val model: String, val flow: String, val message: String, val args: String, val taken: Map<String, Double> = emptyMap())
        val cases = listOf(
            Case("anima_turbo_1_2b", "txt2img", "a knight standing in a ruined cathedral", """{"steps":10,"cfg":7,"width":1024,"height":1024}""", mapOf("steps" to 10.0)),
            Case("anima_turbo_1_2b", "img2img", "turn this into a watercolor painting", """{"denoise":0.45,"steps":20,"cfg":7.5}""", mapOf("denoise" to 0.45)),
            Case("anima_turbo_1_2b", "txt2img", "桜の下で本を読む大人の女性を描いて。縦長で。", """{"height":1024,"width":512,"steps":10,"cfg":7.5}""", mapOf("width" to 512.0, "steps" to 10.0)),
            Case("anima_turbo_1_2b", "txt2img", "Draw a red sports car on a mountain road at sunset, landscape format", """{"width":1920,"height":1080,"steps":20,"cfg":7.5}"""),
            Case(
                "moss_image", "txt2img", "Make me a portrait, 832 by 1216, of a knight in silver armour, 8 steps, seed 1234",
                """{"steps":8,"seed":1234,"width":832,"height":1216,"cfg":7}""", mapOf("steps" to 8.0, "seed" to 1234.0, "width" to 832.0),
            ),
        )
        for (c in cases) {
            val id = opened(c.model, c.flow)
            val steps = value(id, "steps")
            val own = params(id)
            val answer = set(c.message, c.args)
            assertEquals(c.message, 1.0, value(id, "cfg"))
            assertEquals("as before the call, also where the node had none", own["cfg"], params(id)["cfg"])
            if ("steps" !in c.taken) {
                assertEquals(c.message, steps, value(id, "steps"))
                assertEquals(c.message, own["steps"], params(id)["steps"])
            }
            c.taken.forEach { (k, v) -> assertEquals("${c.message}: $k", v, value(id, k)) }
            assertNull(c.message, madeFor(ModelCatalog.byId(c.model), "steps", value(id, "steps").toString()))
            assertTrue(answer.toString(), "\"cfg\" on \"$id\" stays 1, as " in answer.getString("note"))
        }
    }

    @Test
    fun aNumberInThePersonsMessageWins() {
        val id = opened("anima_turbo_1_2b")
        assertFalse(set("cfg 3 and 30 steps please", """{"cfg":3,"steps":30}""").has("note"))
        assertEquals(3.0, value(id, "cfg"))
        assertEquals(30.0, value(id, "steps"))
        // ⭐ Sent again with a later message that names nothing: it is what the node has.
        assertFalse(set("make it night", """{"prompt":"night","cfg":3.0,"steps":30}""").has("note"))
        assertEquals(3.0, value(id, "cfg"))
        // ⭐ …and a guess goes back to the person's 3, not to the model's 1.
        set("make it day", """{"prompt":"day","cfg":7.5}""")
        assertEquals(3.0, value(id, "cfg"))
        set("cfg 3,5", """{"cfg":3.5}""")
        assertEquals(3.5, value(id, "cfg"))
    }

    @Test
    fun theOtherDoorsAreHeldToo() {
        val id = opened("anima_turbo_1_2b")
        set("a red car", """{"params":{"$id":{"cfg":"7.5"}}}""")
        assertEquals(1.0, value(id, "cfg"))
        // add_node, with the settings inside.
        val type = vm.canvas.workflow.graph.byId.getValue(id).type
        said = "add a second picture"
        val r = tools.call("add_node", JSONObject("""{"type":"$type","params":{"model":"anima_turbo_1_2b","cfg":7.5,"steps":20}}"""))
        assertTrue(r.json.toString(), r.ok)
        val added = r.json.getString("id")
        assertEquals(1.0, value(added, "cfg"))
        assertNull(madeFor(ModelCatalog.byId("anima_turbo_1_2b"), "steps", value(added, "steps").toString()))
        assertTrue(r.json.toString(), r.json.has("note"))
    }

    /** ⚠ The line under the call said "cfg 7.5" while the node kept 1. */
    @Test
    fun theChatsLineDoesNotNameAValueThatWasNotTaken() {
        opened("anima_turbo_1_2b")
        val args = JSONObject("""{"cfg":7.5,"seed":5}""")
        set("a red car", args)
        assertEquals("seed 5", tools.summary("set_params", args))
    }

    @Test
    fun everyOtherProviderAndEveryOrdinaryModelAreLeftAlone() {
        val id = opened("anima_turbo_1_2b")
        assertFalse(set(null, """{"cfg":7.5,"steps":20}""").has("note"))
        assertEquals(7.5, value(id, "cfg"))
        assertEquals(20.0, value(id, "steps"))
        val ordinary = ModelCatalog.all.first { it.family == com.abrah.nightmare.Family.SD15 && !it.isCustom && madeFor(it, "cfg", "9") == null }
        val other = opened(ordinary.id)
        assertFalse(set("a red car", """{"cfg":9,"steps":33}""").has("note"))
        assertEquals(9.0, value(other, "cfg"))
        assertEquals(33.0, value(other, "steps"))
    }

    @Test
    fun numbersAreReadAsAPersonWritesThem() {
        assertEquals(setOf(3.5, 832.0, 1216.0, 8.0), numbersIn("cfg 3,5 at 832x1216, 8 steps."))
        assertEquals(setOf(12.0), numbersIn("ステップを１２に"))
        assertTrue(numbersIn("twelve steps").isEmpty())
    }

    private fun output() = vm.canvas.workflow.graph.nodes.last { it.type == MediaOutputNode.name }

    /** ⭐⭐ Abraham, 2027-01-01: nobody asked for a larger picture, so the phone's model does not switch it on. */
    @Test
    fun anUpscaleNobodyAskedForStaysOff() {
        opened("z_image_turbo")
        val args = """{"params":{"${output().id}":{"auto_upscale":"true"}}}"""
        assertTrue("auto_upscale" in set("Generate an image of a cow using MOSS , 512x768", args).getString("note"))
        assertFalse(MediaOutputNode.autoUpscales(output()))
        assertFalse(set("a cow, upscale it please", args).has("note"))
        assertTrue(MediaOutputNode.autoUpscales(output()))
        opened("z_image_turbo")
        assertFalse("a provider's model is taken at its word", set(null, """{"params":{"${output().id}":{"auto_upscale":"true"}}}""").has("note"))
        assertTrue(MediaOutputNode.autoUpscales(output()))
    }

    @Test
    fun aLargerPictureIsAskedForInManyLanguages() {
        for (s in listOf(
            "upscale it", "Up-scale please", "make it bigger", "enlarge the cow", "in 4k", "a cow, 4x", "2 x larger", "high res", "high-quality",
            "увеличь картинку", "апскейл", "放大两倍", "高清", "拡大して", "高解像度で", "업스케일 해줘", "해상도를 높여", "agrandis l'image", "vergrößern", "resolución más alta",
        )) assertTrue(s, speaksOfEnlarging(s))
        for (s in listOf("Generate an image of a cow using MOSS , 512x768", "a red fox", "a cow 4 x 3 metres", "seed 42, 8 steps", "рыжая лиса", "一只狐狸", "キツネの絵", "여우 그림"))
            assertFalse(s, speaksOfEnlarging(s))
    }

    /** ⭐ Only the graph that runs is changed, and a flow that is nothing but an enlargement still enlarges. */
    @Test
    fun aRunOfTheChatEnlargesOnlyWhenAsked() {
        opened("z_image_turbo")
        val types = vm.nodeTypes
        fun on(g: com.abrah.nightmare.Graph) = g.nodes.any { MediaOutputNode.autoUpscales(it) }
        val off = vm.canvas.workflow.graph
        val with = off.withParams(output().id, mapOf(MediaOutputNode.UPSCALE to "true"))
        assertFalse(on(MediaOutputNode.forChat(with, asked = false, types)))
        assertTrue(on(MediaOutputNode.forChat(with, asked = true, types)))
        assertTrue(on(MediaOutputNode.forChat(off, asked = true, types)))
        assertEquals(off, MediaOutputNode.forChat(off, asked = false, types))
        val upscale = RECIPES.first { it.id == "upscale" }.build().graph
        assertTrue("the control: the Upscale flow enlarges", on(upscale))
        assertTrue(on(MediaOutputNode.forChat(upscale, asked = false, types)))
    }

    /** ⭐ "Shall I upscale it?", "yes": that is asking for it. A yes to anything else is not. */
    @Test
    fun aYesToTheChatsOwnOfferIsAskingForIt() {
        fun taken(message: String, before: String?): Boolean {
            opened("z_image_turbo")
            offered = before
            val held = set(message, """{"params":{"${output().id}":{"auto_upscale":"true"}}}""").has("note")
            assertEquals(!held, MediaOutputNode.autoUpscales(output()))
            return !held
        }
        assertTrue(taken("yes", "Here is your cow. Shall I upscale it?"))
        assertTrue(taken("Да, давай", "Увеличить картинку?"))
        assertFalse("another offer", taken("yes", "Shall I add a dog?"))
        assertFalse("no offer", taken("yes", null))
        assertFalse("not a yes", taken("no", "Shall I upscale it?"))
        assertFalse("a request of its own", taken("yes, and add a dog", "Shall I upscale it?"))
        offered = null
    }

    @Test
    fun aShortYesInTheAppsLanguages() {
        for (s in listOf("yes", "Yes please!", "ok", "Sure, go ahead", "do it", "да", "Да, пожалуйста.", "好的", "可以，谢谢", "はい、お願いします", "うん", "네", "네, 부탁해요")) assertTrue(s, saysYes(s))
        for (s in listOf("", "no", "no thanks", "do not", "thanks", "it", "yes but smaller", "нет", "不要", "いいえ", "아니요", "yes yes yes yes yes")) assertFalse(s, saysYes(s))
    }

    /** ⭐ "Right before" is the chat's last answer since the person wrote, over its time and its picture; never an older one. */
    @Test
    fun theAnswerBeforeIsTheLastOneOnly() {
        val offer = listOf(ChatItem.User("a cow"), ChatItem.Assistant("Working on it."), ChatItem.Assistant("Upscale it?"), ChatItem.Took(9_000, null, 0, 0, "log"))
        assertEquals("Upscale it?", answerBefore(offer))
        assertNull(answerBefore(offer + ChatItem.User("no") + ChatItem.Took(9_000, null, 0, 0, "log")))
        assertNull(answerBefore(emptyList()))
    }
}
