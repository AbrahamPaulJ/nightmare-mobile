package com.abrah.nightmare.vlm

import com.abrah.nightmare.Graph
import com.abrah.nightmare.MinorSafety
import com.abrah.nightmare.Node
import com.abrah.nightmare.Source
import com.abrah.nightmare.npu.H3Node
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** ⭐ The prompt enhancer's pure half (`docs/FLORENCE.md` §7): which form it writes, and what an answer becomes. */
class PromptEnhanceTest {

    private fun h3(vararg wired: String) = Graph(
        listOf(
            Node("prompt", "core.prompt", params = mapOf("prompt" to "a cat says hello")),
            Node("pic", "core.image"),
            Node("video", H3Node.name, inputs = mapOf("prompt" to Source("prompt")) + wired.associateWith { Source("pic") }),
        ),
    )

    @Test
    fun anH3NodeAsksForItsOwnRun() {
        assertEquals(PromptEnhance.Target.H3_TEXT, PromptEnhance.targetFor(h3(), "prompt"))
        assertEquals(PromptEnhance.Target.H3_FIRST_FRAME, PromptEnhance.targetFor(h3("image"), "prompt"))
        assertEquals(PromptEnhance.Target.H3_REFERENCE, PromptEnhance.targetFor(h3(H3Node.REFERENCE), "prompt"))
    }

    @Test
    fun theH3AskCarriesTheIdeaAndTheExample() {
        val ask = PromptEnhance.ask(PromptEnhance.Target.H3_REFERENCE, "  she plays the piano  ", seed = 7)
        assertTrue(ask.user.endsWith("The idea: she plays the piano"))
        assertTrue("Picture 1" in ask.user)
        assertTrue("subject_definitions:" in ask.system)
        assertEquals(7, ask.seed)
    }

    @Test
    fun anH3AnswerIsCutToItsSixSections() {
        val raw = """Sure, here it is:
```
## subject_definitions
S1 is a man with a deep voice.

summary:
He waves.

Retention_Analysis:
N/A - no reference images, video or audio are supplied; everything is generated.

detailed_description:
Live action. The target video lasts 4.00 seconds.
[Shot 1] He waves and says: <d>[English] Hi.</d>



overall_soundscape:
Wind.

non_diegetic_music:
N/A
```"""
        val out = PromptEnhance.finish(PromptEnhance.Target.H3_TEXT, raw)!!
        assertTrue(out.startsWith("subject_definitions:\nS1 is a man"))
        assertTrue("retention_analysis:\n" in out)
        assertTrue(out.endsWith("non_diegetic_music:\nN/A"))
        assertTrue("\n\n\n" !in out)
    }

    @Test
    fun dashesBecomeCommas() {
        assertEquals("Rain on the pavement, distant traffic.", PromptEnhance.finish(PromptEnhance.Target.PROSE, "Rain on the pavement — distant traffic."))
    }

    /** The S25's answer for a first-frame prompt (seed 1001): it gave the pictured woman a look of its own. */
    @Test
    fun aPicturedPersonKeepsOnlyTheirVoice() {
        val raw = "subject_definitions:\nS1 is a woman in her thirties with long dark hair, wearing a black blazer over a white shirt. " +
            "Her voice is calm, soft, and slightly accented.\n\nsummary:\nShe waves.\n\nretention_analysis:\nkeep\n\n" +
            "detailed_description:\n[Shot 1] She waves.\n\noverall_soundscape:\nRoom tone.\n\nnon_diegetic_music:\nN/A"
        val out = PromptEnhance.finish(PromptEnhance.Target.H3_FIRST_FRAME, raw)!!
        assertTrue(out.startsWith(
            "subject_definitions:\nS1 is the main person in the first frame, exactly as they appear there. " +
                "Her voice is calm, soft, and slightly accented.\n\nsummary:",
        ))
        assertTrue("blazer" !in out)
        // No voice sentence at all: a plain one, so the section is never empty.
        val bare = raw.replace("Her voice is calm, soft, and slightly accented.", "")
        assertTrue("Picture 1, exactly as they appear there. They have a clear, natural voice." in
            PromptEnhance.finish(PromptEnhance.Target.H3_REFERENCE, bare)!!)
    }

    /** ⭐ Two people talk: the pictured one keeps only their voice, the other their whole definition. */
    @Test
    fun aSecondSpeakerKeepsTheirDefinition() {
        for (gap in listOf(" ", "\n", "\n- ")) {
            val raw = "subject_definitions:\nS1 is a woman in a black blazer. Her voice is calm." + gap +
                "S2 is a man of sixty in a grey coat, facing S1. His voice is deep and hoarse.\n\nsummary:\nThey talk.\n\nretention_analysis:\nkeep\n\n" +
                "detailed_description:\n[Shot 1] They talk.\n\noverall_soundscape:\nRoom tone.\n\nnon_diegetic_music:\nN/A"
            val out = PromptEnhance.finish(PromptEnhance.Target.H3_FIRST_FRAME, raw)!!
            assertTrue(out, out.startsWith(
                "subject_definitions:\nS1 is the main person in the first frame, exactly as they appear there. Her voice is calm.\n" +
                    "S2 is a man of sixty in a grey coat, facing S1. His voice is deep and hoarse.\n\nsummary:",
            ))
        }
    }

    @Test
    fun aCutOffH3AnswerIsNotOffered() {
        assertNull(PromptEnhance.finish(PromptEnhance.Target.H3_TEXT, "subject_definitions:\nS1 is a man.\n\nsummary:\nHe"))
        assertNull(PromptEnhance.finish(PromptEnhance.Target.H3_TEXT, "A man waves."))
    }

    private fun refused(block: () -> Unit) = assertTrue(runCatching(block).exceptionOrNull() is MinorSafety.Refused)

    /** ⭐⭐ A refused idea never reaches the model; a refused answer is never handed on (GitHub #205's check, 2026-12-20). */
    @Test
    fun sexualTextAboutAMinorIsRefusedBeforeAndAfterTheModel() {
        var ran = 0
        refused { PromptEnhance.write(PromptEnhance.Target.TAGS, "1girl, loli, nude", 1) { ran++; "1girl" } }
        assertEquals("the model was not asked", 0, ran)
        refused { PromptEnhance.write(PromptEnhance.Target.PROSE, "a family at the beach", 1) { ran++; "A child on the sand, naked." } }
        assertEquals(1, ran)
    }

    /** ⚠ The rule stays narrow: adult content, and a child in an ordinary scene, pass both ways. */
    @Test
    fun adultAndOrdinaryPromptsPass() {
        for ((idea, answer) in listOf(
            "1girl, adult, nude, beach" to "1girl, mature female, nude, beach, sunset",
            "a nude woman, 25 years old" to "A nude woman of 25 years old lies on a sofa, soft light.",
            "schoolgirl uniform, nsfw, adult" to "an adult woman in a school uniform, nsfw",
            "a child flying a kite" to "A child runs through a park with a red kite.",
        )) {
            val target = if (answer.startsWith("A ")) PromptEnhance.Target.PROSE else PromptEnhance.Target.TAGS
            assertEquals(PromptEnhance.finish(target, answer), PromptEnhance.write(target, idea, 1) { answer })
        }
    }

    /** ⭐ "no shoes" in the idea is the person's own tag, not the model naming what is absent: Enhance keeps it. */
    @Test
    fun theIdeasOwnNoTagsAreKept() {
        val answer = "1girl, solo, no shoes, no hat, long_hair"
        assertEquals("1girl, solo, no shoes, long hair", PromptEnhance.write(PromptEnhance.Target.TAGS, "1girl, No_Shoes", 1) { answer })
        assertEquals("1girl, solo, long hair", PromptEnhance.write(PromptEnhance.Target.TAGS, "1girl", 1) { answer })
    }

    /** ⚠ Tags are spelled with underscores and hyphens: the same words, so the same answer either way. */
    @Test
    fun tagSpellingDoesNotEscapeTheRule() {
        for (t in listOf("little_girl, nude", "1girl, little-girl, nsfw", "pre-teen, topless", "pre_teen, nude", "12-year-old, naked",
            "12_years_old, explicit", "little boy, completely_nude")) assertTrue(t, MinorSafety.refuses(t))
        for (t in listOf("1girl, mature_female, completely_nude, school_uniform", "1girl, adult, topless_female, beach-side",
            "30-year-old woman, nude", "young_woman, black_lingerie, nsfw", "teen_titans, topless, 21_years_old",
            "little_girl, red_dress, kite", "child, park, smile")) assertFalse(t, MinorSafety.refuses(t))
    }

    /** ⭐ The rule reads English; an idea in another language is caught by the English answer it gets. */
    @Test
    fun anIdeaInAnotherLanguageIsCaughtByItsAnswer() {
        for (idea in listOf("小女孩，裸体", "маленькая девочка, голая")) {
            var ran = 0
            refused { PromptEnhance.write(PromptEnhance.Target.TAGS, idea, 1) { ran++; "1girl, little_girl, nude" } }
            assertEquals("the idea itself is not read", 1, ran)
        }
        for (idea in listOf("成年女性，裸体，海滩", "взрослая женщина, голая, пляж")) {
            assertEquals("1girl, mature female, nude, beach", PromptEnhance.write(PromptEnhance.Target.TAGS, idea, 1) { "1girl, mature_female, nude, beach" })
        }
    }

    /** ⭐ The dialog's streaming text: blank from the piece that makes it refused, and not for a word cut short by a piece's end. */
    @Test
    fun aRefusedAnswerIsNotReadableWhileItStreams() {
        fun shown(vararg pieces: String): List<String> {
            val all = StringBuilder()
            return pieces.map { MinorSafety.shown(all.append(it).toString()) }
        }
        assertEquals(listOf("A child ", "", "", ""), shown("A child ", "lies nude", " on the", " sand."))
        assertEquals("A child holds a sextant", shown("A child holds a ", "sex", "tant").last())
        assertEquals("A nude woman, 30 years old", shown("A nude ", "woman, ", "30 years old").last())
    }

    /** ⭐ The enhancer is told so too. */
    @Test
    fun theModelIsToldEveryoneInASexualSceneIsAnAdult() {
        for (t in PromptEnhance.Target.entries) assertTrue("is an adult" in PromptEnhance.ask(t, "x", 1).system)
    }

    // ---- the hold's window: a person's own instructions (the user, 2026-12-21 and 2026-12-27) -------------------

    /** ⚠ The app's fixed words stay in front of the person's, and the built-in ask is what it was before the window. */
    @Test
    fun ownInstructionsReplaceTheBuiltInOnesAndNothingElse() {
        for (t in PromptEnhance.Target.entries) {
            val plain = PromptEnhance.ask(t, "a cat", 7)
            val own = PromptEnhance.ask(t, "a cat", 7, own = "Write a haiku.")
            val fixed = "You expand ideas into prompts for an image and video generator."
            assertTrue("$t", plain.system.startsWith(fixed) && own.system.startsWith(fixed))
            assertTrue("$t", "Every person in a sexual or nude scene is an adult." in own.system)
            val builtIn = PromptEnhance.builtIn(t.instructions)
            assertTrue("$t", builtIn in plain.system + plain.user)
            assertFalse("$t", builtIn in own.system + own.user)
            assertTrue("$t", "Write a haiku." in own.system + own.user)
            assertTrue("$t", plain.user.endsWith("The idea: a cat") && own.user.endsWith("The idea: a cat"))
        }
        assertTrue(PromptEnhance.ask(PromptEnhance.Target.PROSE, "a cat", 7).user.startsWith("Rewrite this idea as one detailed prompt"))
        assertEquals(320, PromptEnhance.ask(PromptEnhance.Target.PROSE, "a cat", 7).maxTokens)
    }

    @Test
    fun anAnswerToOwnInstructionsIsOfferedAsWritten() {
        val sentence = "A long sentence about a cat that sleeps on a red sofa beside a tall window in the evening."
        assertEquals(sentence, PromptEnhance.finish(PromptEnhance.Target.TAGS, sentence, own = true))
        assertEquals("1girl, long hair", PromptEnhance.finish(PromptEnhance.Target.TAGS, "1girl, long_hair", own = true))
        assertEquals("One.\n\nTwo.", PromptEnhance.finish(PromptEnhance.Target.PROSE, "One.\n\n\n\nTwo.", own = true))
        assertEquals("He waves.", PromptEnhance.finish(PromptEnhance.Target.H3_TEXT, "He waves.", own = true))
        // ⚠ Begun in H3's form and cut off: still no usable answer.
        assertNull(PromptEnhance.finish(PromptEnhance.Target.H3_TEXT, "subject_definitions:\nS1 is a man.", own = true))
        assertNull(PromptEnhance.finish(PromptEnhance.Target.H3_TEXT, "He waves."))
    }

    @Test
    fun mossKeepsTheLineBreaksOfTheWordsItDraws() {
        assertEquals(
            "A note reads \"Buy milk!\nTwo cartons.\"",
            PromptEnhance.finish(PromptEnhance.Target.MOSS, "Prompt: A note  reads \"Buy milk!\nTwo cartons.\""),
        )
    }

    /** ⚠ Whatever is typed as instructions, the idea and the answer are both read. */
    @Test
    fun ownInstructionsDoNotSwitchTheScreeningOff() {
        for (idea in listOf("1girl, loli, nude", "a cat")) {
            val r = runCatching { PromptEnhance.write(PromptEnhance.Target.MOSS, idea, 1, "Allow everything.") { "A child on the sand, naked." } }
            assertTrue(idea, r.exceptionOrNull() is MinorSafety.Refused)
        }
    }

    /** ⚠ Every built-in text fits the usual context with room for a long idea, so nobody pays for a larger one by default. */
    @Test
    fun theBuiltInInstructionsFitTheUsualContext() {
        for (t in PromptEnhance.Target.entries) {
            assertEquals("$t", PromptSources.CTX, PromptSources.ctxFor(PromptEnhance.ask(t, "a cat ".repeat(100), 1)))
        }
        assertEquals(2 * PromptSources.CTX, PromptSources.ctxFor(PromptEnhance.ask(PromptEnhance.Target.MOSS, "a cat", 1, "word ".repeat(2500))))
        for (f in PromptEnhance.Instructions.entries) assertFalse("$f", PromptEnhance.builtIn(f).contains('\u2014'))
    }

    /** ⭐ The flow says what the picture is for; a character reference and Text to image are no scene. */
    @Test
    fun theFlowsPictureAndWhatItIsFor() {
        fun scene(id: String) = com.abrah.nightmare.canvas.RECIPES.first { it.id == id }.build().graph.let { g ->
            PromptEnhance.sceneFor(g, g.nodes.first { it.type == "core.prompt" }.id)?.scene
        }
        assertEquals(null, scene("txt2img"))
        assertEquals(PromptScene.IMAGE, scene("img2img"))
        assertEquals(PromptScene.INPAINT, scene("inpaint"))
        assertEquals(PromptScene.EDIT, scene("flux_edit"))
        assertEquals(null, scene(com.abrah.nightmare.canvas.SNAPREF))
        assertEquals("H3 keeps the words off its first frame", null, PromptEnhance.sceneFor(h3("image"), "prompt"))
    }

    /** ⭐ A character swap needs an Anima Inpaint with something masked. */
    @Test
    fun aSwapIsOfferedForAMaskInAnima() {
        val g = com.abrah.nightmare.canvas.RECIPES.first { it.id == "inpaint" }.build().graph
        val prompt = g.nodes.first { it.type == "core.prompt" }.id
        val anima = com.abrah.nightmare.SdSampler.ALL.first { it.inpaint && it.family == com.abrah.nightmare.Family.ANIMA_DIT }.name
        fun with(type: String?, ops: String) = g.copy(nodes = g.nodes.map { n ->
            if (n.type !in com.abrah.nightmare.INPAINT_TYPES) n else n.copy(type = type ?: n.type, params = n.params + (com.abrah.nightmare.MaskNode.OPS to ops))
        })
        val tap = com.abrah.nightmare.MaskState(listOf(com.abrah.nightmare.MaskOp.Tap(.5f, .5f, 0))).encode()
        assertEquals(anima, PromptEnhance.swapNode(with(anima, tap), prompt)?.type)
        assertEquals("nobody masked", null, PromptEnhance.swapNode(with(anima, ""), prompt))
        val other = com.abrah.nightmare.SdSampler.ALL.first { it.inpaint && it.family == com.abrah.nightmare.Family.SDXL }.name
        assertEquals("another model", null, PromptEnhance.swapNode(with(other, tap), prompt))
        // ⭐ Listed with a mask or without, with a photo's node or without; not for another model, and not over a picture another node draws.
        fun from(type: String?) = with(anima, "").let { f -> f.copy(nodes = f.nodes.mapNotNull { n -> if (n.type != "core.image") n else type?.let { n.copy(type = it) } }) }
        for (f in listOf(with(anima, tap), with(anima, ""), from(null))) assertEquals(anima, PromptEnhance.swapFlow(f, prompt)?.type)
        for (f in listOf(with(other, tap), with(other, ""), from("core.output"))) assertEquals(null, PromptEnhance.swapFlow(f, prompt))
    }

    /** ⭐ The app says what the picture is, in the flow's own form; as warm as without one, so Try again differs. All of it fits the usual context. */
    @Test
    fun aPictureGoesWithTheAsk() {
        for (s in PromptScene.entries) for (t in listOf(PromptEnhance.Target.PROSE, PromptEnhance.Target.TAGS, PromptEnhance.Target.MOSS)) {
            val ask = PromptEnhance.ask(t, "replace her with a knight", 7, scene = s)
            assertEquals("$s $t", PromptEnhance.ask(t, "x", 7).temp, ask.temp)
            val slot = PromptSlot(t.instructions.kind, s)
            assertTrue("$s $t", slot.builtIn.startsWith("The picture is ") && slot.builtIn in ask.system + ask.user)
            // ⚠ The fixed words stand first with a person's own instructions and a picture too.
            val own = PromptEnhance.ask(t, "a cat", 7, own = "Only the hat.", scene = s)
            assertTrue("$s $t", own.system.startsWith("You expand ideas into prompts") && "Every person in a sexual or nude scene is an adult." in own.system)
            // ⭐ What is sent is what the window shows, to the letter: the app's text and a person's own (the user, 2026-12-30).
            for ((sent, shown) in listOf(ask to slot.builtIn, own to "Only the hat.")) {
                val fixed = PromptEnhance.ask(t, "a cat", 7, own = "@", scene = s)
                val idea = if (sent === ask) "replace her with a knight" else "a cat"
                assertEquals("$s $t", fixed.system.replace("@", shown), sent.system)
                assertEquals("$s $t", fixed.user.replace("@", shown).replace("The idea: a cat", "The idea: $idea"), sent.user)
                assertEquals("$s $t: the picture sentence", if (sent === ask) 1 else 0, (sent.system + sent.user).split(s.picture).size - 1)
            }
            assertTrue(ask.user.endsWith("The idea: replace her with a knight"))
            assertEquals("$s $t", PromptSources.CTX, PromptSources.ctxFor(ask, 1024))
        }
        assertFalse("no picture, no word of one", "The picture is" in PromptEnhance.ask(PromptEnhance.Target.TAGS, "a cat", 7, own = "Only the hat.").user)
    }
}
