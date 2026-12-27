package com.abrah.nightmare

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * ⚠⚠ The token count is only worth showing if it is the backend's count, and
 * the half that can drift is the PARSE — [PromptSyntax] is a copy of
 * `PromptSyntax.hpp` (the parse was in `PromptProcessor.hpp` until 2026-12-24). Every expectation
 * below was produced by compiling that header and running it on the same input, 2026-09-16, not by
 * this function; the ones of 2026-12-24 are the cases of `backend/tests/prompt_syntax_test.cpp`.
 */
class PromptTokensTest {

    private fun seg(s: String) = PromptSyntax.segments(s)

    @Test fun commasAreTheirOwnSegments() =
        assertEquals(listOf("a cat", ",", "sitting on grass"), seg("a cat, sitting on grass"))

    /** ⚠ A weight spends no tokens — that is the whole reason to parse at all. */
    @Test fun aWeightIsStripped() =
        assertEquals(listOf("masterpiece", ",", "best quality"), seg("(masterpiece:1.2), best quality"))

    @Test fun bracketsAreStripped() =
        assertEquals(listOf("very detailed", ",", "blurry"), seg("((very detailed)), [blurry]"))

    /** ⚠ `std::stof` fails on `abc`, so the colon stays in the text. */
    @Test fun aColonThatIsNotAWeightStays() =
        assertEquals(listOf("word:abc", "end"), seg("(word:abc) end"))

    @Test fun onlyTheLastColonIsTheWeight() = assertEquals(listOf("a:b"), seg("(a:b:1.5)"))

    @Test fun whitespaceCollapsesAndDropsBeforeACommas() =
        assertEquals(listOf("spaced out", ",", "words"), seg(" spaced   out  ,  words"))

    @Test fun escapesAreLiteral() =
        assertEquals(listOf("foo(bar)", ",", "baz:qux"), seg("foo\\(bar\\), baz\\:qux"))

    @Test fun anUnclosedGroupStillCounts() =
        assertEquals(listOf("unclosed", "group", ",", "still"), seg("unclosed (group, still"))

    @Test fun aStrayCloseIsDropped() = assertEquals(listOf("extra", "close"), seg("extra) close]"))

    @Test fun nestedGroupsSplit() =
        assertEquals(listOf("a", "b", "c", "d", "e"), seg("a (b [c] d) e"))

    @Test fun aNewlineIsASpace() = assertEquals(listOf("line one line two"), seg("line one\nline two"))

    @Test fun spacesAroundAWeight() = assertEquals(listOf("x", "y", "z"), seg("x (y :  0.8 ) z"))

    @Test fun anEmptyWeightedGroupIsNothing() = assertEquals(emptyList<String>(), seg("(:1.2)"))

    /**
     * ⚠ Native review 1 (2026-12-24): a weight is a WHOLE number. The C++ took any leading number
     * (`std::stof`), so `(camera: 50mm lens)` was "camera" at weight 50 and "50mm lens" was gone.
     */
    @Test fun textThatOnlyBeginsLikeANumberIsText() {
        assertEquals(listOf("camera: 50mm lens"), seg("(camera: 50mm lens)"))
        assertEquals(listOf("lens: 85mm", ",", "portrait"), seg("(lens: 85mm), portrait"))
        assertEquals(listOf("count: 3 cats"), seg("(count: 3 cats)"))
        assertEquals(listOf("zoom: 1.5x"), seg("(zoom: 1.5x)"))
        assertEquals(listOf("version:1.3.4"), seg("(version:1.3.4)"))
        assertEquals(listOf("size: 1 . 3"), seg("(size: 1 . 3)"))
    }

    /** ⚠ "nan" and "inf" begin words, and `std::stof` read them as numbers: the weight was NaN. */
    @Test fun nanAndInfAreWords() {
        assertEquals(listOf("mood: nancy"), seg("(mood: nancy)"))
        assertEquals(listOf("artist: nanami"), seg("(artist: nanami)"))
        assertEquals(listOf("light: infrared"), seg("(light: infrared)"))
        assertEquals(listOf("to: infinity"), seg("(to: infinity)"))
        assertEquals(listOf("hat:nan"), seg("(hat:nan)"))
        assertEquals(listOf("hat:-inf"), seg("(hat:-inf)"))
    }

    @Test fun theWeightFormsA1111Reads() {
        for (p in listOf("(hat:1.3)", "(hat: 1.3)", "(hat:.5)", "( hat : 1.3 )", "(hat:\t1.3\n)", "(hat:1.)", "(hat:+1.2)", "(hat:-1)", "(hat:0)"))
            assertEquals(p, listOf("hat"), seg(p))
        // The last colon counts, as in A1111: a ratio at the end of a bracket is a weight.
        assertEquals(listOf("aspect ratio: 16"), seg("(aspect ratio: 16:9)"))
    }

    /** Forms `std::stof` read and A1111 does not, and numbers past a float's range. */
    @Test fun exponentHexAndHugeNumbersAreText() {
        assertEquals(listOf("scale: 1e2"), seg("(scale: 1e2)"))
        assertEquals(listOf("colour: 0x10"), seg("(colour: 0x10)"))
        assertEquals(listOf("hat:1e999"), seg("(hat:1e999)"))
        val huge = "9".repeat(44)
        assertEquals(listOf("hat:$huge"), seg("(hat:$huge)"))
    }

    /** Only ASCII digits are a number to the C++ (`１` is the full-width one). */
    @Test fun otherDigitsAreText() = assertEquals(listOf("hat:１"), seg("(hat:１)"))

    // ---- what a prompt is measured against ------------------------------------

    private fun graph(vararg consumers: Node) =
        Graph(listOf(Node("p", "core.prompt")) + consumers)

    @Test fun anSdSamplerIsClip() = assertEquals(
        PromptTokens.Budget.CLIP,
        PromptTokens.budgetFor(graph(Node("s", "sdxl.sample", inputs = sources("prompt" to "p"))), "p"),
    )

    @Test fun videoIsRawClip() = assertEquals(
        PromptTokens.Budget.CLIP_RAW,
        PromptTokens.budgetFor(graph(Node("v", "nd.sample", inputs = sources("prompt" to "p"))), "p"),
    )

    /** ⚠ Unwired falls back to the selected model's family, which defaults to SD 1.5. */
    @Test fun unwiredFollowsTheSelectedFamily() =
        assertEquals(PromptTokens.Budget.CLIP, PromptTokens.budgetFor(graph(), "p"))

    /** ⚠ No vocabulary loaded (a JVM test) is no count — never a CLIP number for Anima. */
    @Test fun animaWithNoVocabularyGivesNoCount() =
        assertNull(PromptTokens.count("a cat", PromptTokens.Budget.ANIMA))

    /**
     * ⚠⚠ GitHub #25: a prompt into a FLUX.2 node has NO count (Qwen3 reads it whole), and must not
     * borrow the selected model's (the reporter's top bar held an SDXL model: `67/77`).
     */
    @Test fun aDitSamplerHasNoCountWhateverIsSelected() = assertNull(
        PromptTokens.budgetFor(
            graph(Node("s", "flux2.sample", params = mapOf("model" to "flux2_klein_9b"), inputs = sources("prompt" to "p"))),
            "p",
        ),
    )

    @Test fun anAnimaSamplerIsT5() = assertEquals(
        PromptTokens.Budget.ANIMA,
        PromptTokens.budgetFor(graph(Node("s", "anima.sample", inputs = sources("prompt" to "p"))), "p"),
    )

    private fun withAnimaSelected(check: () -> Unit) {
        // ⚠ By reflection: [SelectedModel.set] wants a Context, and this is a plain JVM test.
        val id = SelectedModel::class.java.getDeclaredField("id").apply { isAccessible = true }
        val before = SelectedModel.id
        id.set(SelectedModel, ModelCatalog.builtIn.first { it.family == Family.ANIMA }.id)
        try { check() } finally { id.set(SelectedModel, before) }
    }

    /** ⚠ A tester's Lyrics said `976/512` in red: Anima's budget, from the top bar. Lyrics and Score are the Music node's own. */
    @Test fun theMusicNodesOwnWordsHaveNoCount() = withAnimaSelected {
        val music = Node("m", "music.sample", inputs = sources("prompt" to "p"))
        assertNull(PromptTokens.budgetFor(graph(music), "m"))
        assertNull("wired to its Output", PromptTokens.budgetFor(graph(music, Node("o", "core.output", inputs = sources("media" to "m"))), "m"))
    }

    @Test fun aPromptIntoMusicHasNoCount() = withAnimaSelected {
        assertNull(PromptTokens.budgetFor(graph(Node("m", "music.sample", inputs = sources("prompt" to "p"))), "p"))
    }

    /** ⭐ Shared with a picture: the picture's sampler is the one that cuts. */
    @Test fun aPromptIntoMusicAndAPictureCountsForThePicture() = withAnimaSelected {
        val both = graph(
            Node("m", "music.sample", inputs = sources("prompt" to "p")),
            Node("s", "sdxl.sample", inputs = sources("prompt" to "p")),
        )
        assertEquals(PromptTokens.Budget.CLIP, PromptTokens.budgetFor(both, "p"))
    }

    /** ⚠ The same fall-through: a video node's part prompts, and a node whose PICTURE goes into an image sampler. */
    @Test fun aVideoNodesPartPromptsHaveNoCount() = withAnimaSelected {
        for (type in WAN_TYPES) {
            val g = graph(
                Node("w", type, inputs = sources("prompt" to "p")),
                Node("s", "sdxl.sample", inputs = sources("image" to "w")),
            )
            assertNull(type, PromptTokens.budgetFor(g, "w"))
        }
    }

    @Test fun aPromptThatFeedsNothingFollowsTheSelectedModel() = withAnimaSelected {
        assertEquals(PromptTokens.Budget.ANIMA, PromptTokens.budgetFor(graph(), "p"))
    }

    @Test fun aPromptIntoAnImageSamplerIgnoresTheSelectedModel() = withAnimaSelected {
        assertEquals(PromptTokens.Budget.CLIP, PromptTokens.budgetFor(graph(Node("s", "sdxl.sample", inputs = sources("prompt" to "p"))), "p"))
    }
}
