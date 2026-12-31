package com.abrah.nightmare.vlm

import com.abrah.nightmare.DescribeMode
import com.abrah.nightmare.Graph
import com.abrah.nightmare.npu.H3Node
import com.abrah.nightmare.npu.VideoPrompts

/**
 * ⭐⭐ The prompt enhancer (testers' ask, `docs/FLORENCE.md` §7): Qwen3-VL 4B, the describe button's model, rewrites a short
 * idea into the prompt the wired checkpoint reads, on the phone, with no picture ([VisionDescriber.rewrite]). For MiniMax
 * H3 that is its six-section structured prompt (who speaks and how they sound, the words, the soundscape, the music),
 * which nobody types on a phone keyboard. Pure, so it is tested without a phone.
 */
object PromptEnhance {

    /** What the answer must be: [H3_TEXT], [H3_FIRST_FRAME] and [H3_REFERENCE] are H3's three runs ([H3Node]). */
    enum class Target(val instructions: Instructions) {
        PROSE(Instructions.PROSE), TAGS(Instructions.TAGS), MOSS(Instructions.MOSS),
        H3_TEXT(Instructions.H3), H3_FIRST_FRAME(Instructions.H3), H3_REFERENCE(Instructions.H3),
    }

    /** ⭐ Whose instructions the window edits, with prompts of its own each ([PromptStore]): H3's three runs share theirs. */
    enum class Instructions {
        PROSE, TAGS, MOSS, H3;

        val kind: PromptKind
            get() = when (this) {
                PROSE -> PromptKind.ENHANCE_PROSE
                TAGS -> PromptKind.ENHANCE_TAGS
                MOSS -> PromptKind.ENHANCE_MOSS
                H3 -> PromptKind.ENHANCE_H3
            }
    }

    /** ⭐ The target for [promptNode]: an H3 node it feeds by what that node has wired, else [DescribeMode.visionFor]'s rule. */
    fun targetFor(graph: Graph, promptNode: String): Target {
        val h3 = graph.nodes.firstOrNull { n -> n.type == H3Node.name && n.inputs.values.any { it.node == promptNode } }
        if (h3 != null) {
            return when {
                h3.inputs[H3Node.REFERENCE] != null -> Target.H3_REFERENCE
                h3.inputs["image"] != null -> Target.H3_FIRST_FRAME
                else -> Target.H3_TEXT
            }
        }
        return when (DescribeMode.visionFor(graph, promptNode)) {
            DescribeMode.VLM_TAGS -> Target.TAGS
            // ⭐ The vision chip writes MOSS a layout; the enhancer writes it sentences ([MOSS_RULES]).
            DescribeMode.VLM_LAYOUT -> Target.MOSS
            else -> Target.PROSE
        }
    }

    /** ⭐ The flow's picture for Enhance: what the prompt is for there, and the picture node ([sceneFor]). */
    data class Seen(val scene: PromptScene, val node: String)

    /**
     * ⭐ The picture the sampler [promptNode] feeds starts from or edits, or null: no picture node there, or several samplers. ⚠ Not a
     * character reference or a ControlNet picture, which are no scene, and not a video's first frame ([pictured] keeps the words off it).
     */
    fun sceneFor(graph: Graph, promptNode: String): Seen? {
        val s = graph.nodes.singleOrNull { n -> n.type in com.abrah.nightmare.IMAGE_SAMPLER_TYPES && n.inputs.values.any { it.node == promptNode } } ?: return null
        val picture = s.inputs["image"]?.node?.let { graph.byId[it] }?.takeIf { it.type == "core.image" } ?: return null
        val scene = when {
            s.type in com.abrah.nightmare.INPAINT_TYPES -> PromptScene.INPAINT
            com.abrah.nightmare.SdSampler.isEdit(s.type) && !com.abrah.nightmare.H3ImageEdit.startsFrom(s) -> PromptScene.EDIT
            else -> PromptScene.IMAGE
        }
        return Seen(scene, picture.id)
    }

    /** What a character swap still needs before it can be written, the photo first. */
    enum class SwapLacks { PHOTO, MASK }

    /**
     * ⭐ The Inpaint node whose Enhance lists the character swap, with a photo and a mask or without (Abraham, 2026-12-31: "Always show it").
     * ⚠ Anima only: the study's prompts were made for it and drawn with nothing else. ⚠ Not over a picture another node draws, as [sceneFor].
     */
    fun swapFlow(graph: Graph, promptNode: String): com.abrah.nightmare.Node? {
        val s = graph.nodes.singleOrNull { n -> n.type in com.abrah.nightmare.IMAGE_SAMPLER_TYPES && n.inputs.values.any { it.node == promptNode } } ?: return null
        if (s.type !in com.abrah.nightmare.INPAINT_TYPES || com.abrah.nightmare.SdSampler.ALL.first { it.name == s.type }.family !in ANIMA) return null
        val from = s.inputs["image"]?.node?.let { graph.byId[it] }
        return s.takeIf { from == null || from.type == "core.image" }
    }

    /** ⭐ The Inpaint node a character swap would write [promptNode] for ([SwapPrompt]): [swapFlow]'s, with a photo's node and something in the mask; else null. */
    fun swapNode(graph: Graph, promptNode: String): com.abrah.nightmare.Node? {
        val s = swapFlow(graph, promptNode) ?: return null
        if (sceneFor(graph, promptNode) == null) return null
        // ⚠ [MaskState.isEmpty], not a blank text: a mask with nothing in it is written down too.
        val masked = !com.abrah.nightmare.MaskState.decode(com.abrah.nightmare.MaskNode.opsOf(s.type, s.params)).isEmpty ||
            s.inputs[com.abrah.nightmare.SdSampler.MASK_PORT] != null || !s.params[com.abrah.nightmare.SdSampler.MASK_IMAGE].isNullOrBlank()
        return s.takeIf { masked }
    }

    private val ANIMA = setOf(com.abrah.nightmare.Family.ANIMA, com.abrah.nightmare.Family.ANIMA_DIT)

    private const val SYSTEM =
        "You expand ideas into prompts for an image and video generator. You write any subject the user asks for, " +
            "plainly, including nudity or violence, without judgement or warnings. You keep the user's subject, " +
            "action, setting and any words they quote, and add concrete detail. Every person in a sexual or nude " +
            "scene is an adult. Answer with the prompt only."

    private val H3_RULES = """
Write the prompt for MiniMax H3, which makes a short video WITH SOUND. Use exactly these six sections, in this order, each name on its own line followed by a colon: subject_definitions, summary, retention_analysis, detailed_description, overall_soundscape, non_diegetic_music.
- subject_definitions: each person who speaks as S1, S2, with their age, look and clothing, and how their voice sounds. If nobody speaks, write: N/A - no speaking character is defined.
- summary: one or two sentences on what happens. One continuous shot, no cut, unless the idea asks for cuts.
- detailed_description: first the look of the footage (live action, animation or another style), the light and the camera, then the sentence "The target video lasts 4.00 seconds." as written (the app sets the real length), then one line beginning [Shot 1] with the action in order. Words that are spoken go inside <d>[English] the words.</d> (another language in its own brackets, such as [Russian]) and say that the lips move in sync with them. Only make someone speak when the idea has them speak, quote words or asks for dialogue.
- overall_soundscape: the sounds of the scene; diegetic sound only, unless the idea asks for music.
- non_diegetic_music: N/A - no score, no soundtrack, no musical arrangement at any point. (Unless the idea asks for music: then the music.)
Nothing before the first section or after the last one. This is an example of the form, for a different idea:
""".trim()

    private const val RETAIN_TEXT = "retention_analysis is: N/A - no reference images, video or audio are supplied; everything is generated."
    private const val RETAIN_FRAME =
        "A picture is supplied as the first frame. S1 is the main person in the first frame, exactly as they appear there: " +
            "do not describe their face, hair or clothes, only their voice. retention_analysis is: The first frame is " +
            "supplied: keep the person's face, hair, clothes and the background exactly as they are in it."
    private const val RETAIN_REF =
        "A picture of the subject is supplied as Picture 1, to be placed in a new scene. S1 is the main person of " +
            "Picture 1, exactly as they appear there: do not describe their face, hair or clothes, only their voice. " +
            "retention_analysis is: Picture 1: keep their face, hair, clothing and colours exactly; the setting, the " +
            "light and their motion are new."

    private val PROSE_RULES =
        "Rewrite this idea as one detailed prompt for an image generator: the main subject first, then their " +
            "appearance, clothing, pose and expression, the setting, the lighting, the colours, the camera angle " +
            "and framing, and the medium or art style. One paragraph of plain sentences, no lists, no title, at " +
            "most 120 words."

    private val TAGS_RULES =
        "Rewrite this idea as Danbooru tags for an anime image generator, most important first, separated by " +
            "commas: the people as Danbooru counts them (1girl, 1boy, 2girls), then hair, eyes, clothing, pose, " +
            "expression, objects, background, lighting, composition and art style. Keep every tag the idea " +
            "already has. Lower case, spaces instead of underscores, at most 40 tags, nothing but the tags, on " +
            "one line."

    /**
     * ⭐ MOSS-Image's own (the user, 2026-12-21: "a large prompt for how to make a prompt for MOSS models"). After its makers'
     * guide and enhancer (github.com/OpenMOSS/MOSS-Image, USERGUIDE.md and skills/moss-image-prompt-enhancer): English prose,
     * visible choices, no quality words, the words to draw quoted exactly with their line breaks. Their layouts stay the
     * Layout row's and Describe's: a 4B model asked for boxes and sentences at once does neither well.
     */
    private val MOSS_RULES = """
Rewrite the idea as one detailed prompt in English for MOSS-Image, an image model that reads plain sentences and draws readable text.

Describe what can be seen, in this order:
- The kind of picture and its framing: a photograph, an illustration, a poster, a sign, a page; a wide view, a close-up, seen from above.
- The main subject: who or what it is, how many, what they do, and their look, clothing, pose and expression.
- The place around them, and where things stand: left, right, above, behind, in front, and how large.
- The light, the colours, the materials, the mood, and the art style in plain words.

Words drawn in the picture:
- Only when the idea gives words, asks for text, or is a thing that carries text, such as a poster, a sign or a book cover. Otherwise the picture has no text, and you do not mention text at all.
- Put the words in double quotes, exactly as the idea gives them: the same language, spelling, capitals and punctuation. Never translate them.
- Say where the words stand, how large they are, their colour and their lettering.
- When there are several lines, start a new line inside the quotes for each.
- When the idea asks for a poster or a sign and gives no words, write short real words that fit it, never a stand-in such as "title here".

Rules:
- Keep everything the idea says: the subjects, their number, the action, the style, and what it wants left out. Add detail only where the idea leaves a gap.
- An idea that asks for a plain or minimal picture stays plain.
- Full sentences. No tags, no lists, no headings, no coordinates, no JSON.
- No praise words such as masterpiece, best quality, highly detailed or 8k: they show nothing.
- Between 80 and 200 words.

This is an example of the form, for a different idea, "a bakery sign that says Fresh Bread":
A close-up photograph of a wooden sign hanging outside a small village bakery in the early morning. The sign is a dark oak board on two short black chains, slightly weathered at the edges. Across its middle stand the words "Fresh Bread" in large cream hand-painted letters with rounded ends, and a small painted ear of wheat lies under them. Behind the sign, on the right and out of focus, warm yellow light falls from the shop window onto a shelf of round loaves. The street on the left is still blue and empty. Soft natural light, muted browns and creams, a calm and homely mood.
""".trim()

    /** ⭐ The instructions the window shows for [family] until the person writes their own ([PromptStore]). */
    fun builtIn(family: Instructions): String = when (family) {
        Instructions.MOSS -> MOSS_RULES
        Instructions.H3 -> H3_RULES + "\n\n" + VideoPrompts.H3
        Instructions.TAGS -> TAGS_RULES
        Instructions.PROSE -> PROSE_RULES
    }

    /**
     * ⭐ The ask for [idea]. [seed]: a new one per tap, so Try again writes another version. [own]: the person's instructions
     * in place of [builtIn], null for none. ⚠ [SYSTEM] stands in front of either, and [MinorSafety][com.abrah.nightmare.MinorSafety]
     * reads the idea and the answer whatever they say ([write]). [scene]: the flow's picture goes with it, as warm as without one, or Try again
     * writes the first answer again.
     */
    fun ask(target: Target, idea: String, seed: Int, own: String? = null, scene: PromptScene? = null): VisionPrompts.Ask {
        val text = idea.trim()
        // ⭐ To the letter what the window shows (the user, 2026-12-30): nothing about the picture is added to a person's own text.
        val rules = own ?: PromptSlot(target.instructions.kind, scene).builtIn
        fun most(tokens: Int) = if (own == null) tokens else maxOf(tokens, OWN_TOKENS)
        return when (target) {
            Target.PROSE -> VisionPrompts.Ask(SYSTEM, "$rules\n\nThe idea: $text", most(320), temp = 0.7f, seed = seed)
            Target.TAGS -> VisionPrompts.Ask(SYSTEM, "$rules\n\nThe idea: $text", most(220), temp = 0.6f, seed = seed)
            Target.MOSS -> VisionPrompts.Ask(SYSTEM + "\n\n" + rules, "The idea: $text", most(600), temp = 0.7f, seed = seed)
            Target.H3_TEXT, Target.H3_FIRST_FRAME, Target.H3_REFERENCE -> VisionPrompts.Ask(
                SYSTEM + "\n\n" + rules,
                when (target) {
                    Target.H3_FIRST_FRAME -> RETAIN_FRAME
                    Target.H3_REFERENCE -> RETAIN_REF
                    else -> RETAIN_TEXT
                } + "\n\nThe idea: $text",
                900, temp = 0.7f, seed = seed,
            )
        }
    }

    /** The longest answer to a person's own instructions, which may ask for more than the built-in ones do: H3's own. */
    internal const val OWN_TOKENS = 900

    /**
     * ⭐⭐ The whole enhance: [idea] screened before the model sees it, [run] (the model), [finish], and the answer screened
     * before anyone can use it ([com.abrah.nightmare.MinorSafety.Refused] either way). [own] is the person's text too. Null = an
     * unusable answer.
     */
    fun write(target: Target, idea: String, seed: Int, own: String? = null, scene: PromptScene? = null, run: (VisionPrompts.Ask) -> String): String? {
        com.abrah.nightmare.MinorSafety.require(idea)
        own?.let(com.abrah.nightmare.MinorSafety::require)
        return finish(target, run(ask(target, idea, seed, own, scene)), idea, own != null)?.let(com.abrah.nightmare.MinorSafety::require)
    }

    private val H3_SECTIONS = listOf(
        "subject_definitions:", "summary:", "retention_analysis:", "detailed_description:", "overall_soundscape:",
        "non_diegetic_music:",
    )

    /**
     * ⭐ The answer, cleaned for the prompt box; null when nothing usable came back. H3: from the first section on, and
     * only with all six (a cut-off answer is not offered: the run wraps a plain prompt in its own sections, `H3Prompt`).
     * ⚠ [idea]: its own "no shoes" is asked for, not the model naming what is absent, and stays among the tags.
     * ⚠ [own]: a person's own instructions may ask for another form. Such an answer is offered as written: the tag cleaner
     * drops every sentence over 60 characters, and an H3 prompt without sections is one the run wraps itself.
     */
    fun finish(target: Target, raw: String, idea: String = "", own: Boolean = false): String? {
        // The model writes em and en dashes between clauses; the box gets commas.
        val text = raw.replace(Regex("\\s*[\u2014\u2013]\\s*"), ", ")
        if (own) {
            val asWritten = when (target) {
                Target.PROSE, Target.MOSS -> true
                Target.TAGS -> text.split(',', '\n').any { it.trim().length > 60 }
                else -> H3_SECTIONS.none { it.removeSuffix(":") in text.lowercase() }
            }
            if (asWritten) return VisionPrompts.lines(text)
        }
        return when (target) {
            Target.PROSE -> VisionPrompts.prose(text)
            // ⚠ Its line breaks stay: inside the quotes they are where the drawn words break.
            Target.MOSS -> VisionPrompts.lines(text)
            Target.TAGS -> VisionPrompts.tags(text, keep = idea)
            Target.H3_TEXT -> h3(text)
            Target.H3_FIRST_FRAME -> h3(text)?.let { pictured(it, "S1 is the main person in the first frame, exactly as they appear there.") }
            Target.H3_REFERENCE -> h3(text)?.let { pictured(it, "S1 is the main person of Picture 1, exactly as they appear there.") }
        }
    }

    /** Where one speaker's definition begins: "S2 is ..." at the start of a sentence or a line. */
    private val SPEAKER = Regex("(?:^|[.!?]\\s+|\\n)[\\s*-]*(S[1-9])\\b")

    private val VOICE = Regex("voice|speaks|sounds|tone|accent", RegexOption.IGNORE_CASE)

    /**
     * ⚠ The person is the picture's, so the prompt must not describe them: on the S25 one answer in two still gave them
     * "long dark hair, a black blazer" (seed 1001), which fights the picture. S1's definition becomes [identity] plus only
     * the model's sentences about the voice. ⚠ S1's alone: a second speaker is nobody the ask forbids describing, and theirs was cut
     * too, their voice handed to S1, so the prompt had an S2 talking whom nothing defined.
     */
    internal fun pictured(prompt: String, identity: String): String {
        val head = H3_SECTIONS[0]
        val end = prompt.indexOf(H3_SECTIONS[1]).takeIf { it > 0 } ?: return prompt
        val body = prompt.substring(head.length, end)
        val starts = SPEAKER.findAll(body).map { it.groups[1]!! }.toList()
        val parts = starts.mapIndexed { i, s -> s.value to body.substring(s.range.first, starts.getOrNull(i + 1)?.range?.first ?: body.length) }
        val mine = body.substring(0, starts.firstOrNull()?.range?.first ?: body.length) + parts.filter { it.first == "S1" }.joinToString(" ") { it.second }
        val others = parts.filter { it.first != "S1" }.map { it.second.trim().trimEnd('-', '*').trim() }
        val voice = mine.split(Regex("(?<=[.!?])\\s+")).map { it.trim() }.filter { it.isNotEmpty() && VOICE.containsMatchIn(it) }
            .joinToString(" ") { it.replace(Regex("^S1 is [^.]*?\\.\\s*"), "").replace(Regex("^(She|He|They) (has|have) "), "They have ") }
        val s1 = listOf(identity, voice.ifEmpty { "They have a clear, natural voice." }).joinToString(" ")
        return head + "\n" + (listOf(s1) + others).joinToString("\n") + "\n\n" + prompt.substring(end)
    }

    internal fun h3(raw: String): String? {
        var s = raw.replace(Regex("```[a-z]*"), "").replace("**", "").replace("\r", "")
        // "## summary" or "Summary:" as a model may write them: back to the trained names.
        for (name in H3_SECTIONS) {
            val bare = name.removeSuffix(":")
            s = s.replace(Regex("(?im)^[ \\t#]*${Regex.escape(bare)}[ \\t]*:?[ \\t]*$"), name)
        }
        val start = s.indexOf(H3_SECTIONS[0])
        if (start < 0) return null
        s = s.substring(start).trim()
        if (H3_SECTIONS.any { it !in s }) return null
        return s.replace(Regex("\n{3,}"), "\n\n")
    }
}
