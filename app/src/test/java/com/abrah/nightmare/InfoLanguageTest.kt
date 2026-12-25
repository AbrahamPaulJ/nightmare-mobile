package com.abrah.nightmare

import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.canvas.choiceWord
import com.abrah.nightmare.ui.TransferItem
import com.abrah.nightmare.ui.transferItemOf
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** ⭐ A picture's Info in the person's language: no English label or raw id is left, and its rows can still be used. */
@RunWith(RobolectricTestRunner::class)
class InfoLanguageTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()

    @After
    fun backToThePhonesLanguage() = AppLanguage.choose(app, "")

    private val sampler = NODE_TYPES.entries.first { (_, t) -> t is SdSampler && t.family == Family.SD15 && t.inpaint }.key

    private fun flow(mask: List<MaskOp>) = Graph(listOf(
        Node("words", "core.prompt", params = mapOf("prompt" to "a cat", "negative" to "blurry")),
        Node("photo", LoadImageNode.name),
        Node("first", sampler, params = mapOf("seed" to "5"), inputs = mapOf("prompt" to Source("words"), "image" to Source("photo"))),
        Node("gen", sampler, params = mapOf("seed" to "7", MaskNode.OPS to MaskState(mask).encode()),
            inputs = mapOf("prompt" to Source("words"), "image" to Source("first"))),
    ))

    private fun rows(vm: HarnessViewModel, tag: String, mask: List<MaskOp> = listOf(MaskOp.Tap(0.5f, 0.5f, 0))): List<Pair<String, String>> {
        AppLanguage.choose(app, tag)
        return vm.detailsOfGraph(
            flow(mask), null, 64, 64, times = { if (it == "first") null else 9000L }, ranOn = mapOf("first" to "NPU without HMX", "gen" to "NPU INT8"),
            fixed = mapOf("gen" to "best quality"),
        ) { "7" }
    }

    @Test
    fun noEnglishLabelIsLeftInAnotherLanguage() {
        val vm = HarnessViewModel(app)
        try {
            val en = rows(vm, "en")
            for (label in listOf("Node", "Fixed prompt", "Prompt", "Negative", "Seed", "Mask", "Output", "Samplers in the chain", "Time · whole flow"))
                assertEquals("$label: $en", 1, en.count { it.first == label })
            for (start in listOf("Model · ", "Ran on · ", "Time · ")) assertTrue("$start: $en", en.any { it.first.startsWith(start) })
            assertTrue("$en", en.any { it.second == "cached" } && en.any { it.second == "NPU without HMX" } && en.any { it.second == "0 strokes, 1 tapped" })
            for (tag in listOf("ja", "ko", "zh", "ru")) {
                val there = rows(vm, tag)
                assertEquals(tag, en.size, there.size)
                // CFG is CFG everywhere.
                val same = en.zip(there).filter { (a, b) -> a.first == b.first }.map { it.first.first }
                assertTrue("$tag still says $same", same.all { it == "CFG" })
                for (raw in listOf("cached", "NPU without HMX", "0 strokes, 1 tapped")) assertTrue("$tag: $raw", there.none { it.second == raw })
                assertTrue("$tag: a name stays", there.any { it.second == "NPU INT8" })
            }
        } finally { vm.viewModelScope.cancel() }
    }

    /** ⚠⚠ The rows were matched by their English words: translated without this, Use from Info was gone in four languages. */
    @Test
    fun promptNegativeAndSeedCanBeUsedInEveryLanguage() {
        val vm = HarnessViewModel(app)
        try {
            for (tag in listOf("en", "ja", "ko", "zh", "ru")) {
                val items = rows(vm, tag).mapNotNull { (k, v) -> transferItemOf(k, v, app::getString) }
                assertEquals(tag, listOf(TransferItem.Prompt("a cat"), TransferItem.Negative("blurry"), TransferItem.Seed("7")).toSet(), items.toSet())
                assertEquals("$tag: one of each", 3, items.size)
            }
        } finally { vm.viewModelScope.cancel() }
    }

    /** ⚠ An inverted, erased or named mask was counted as strokes nobody painted. */
    @Test
    fun onlyStrokesAreCountedAsStrokes() {
        val vm = HarnessViewModel(app)
        try {
            assertEquals("on", rows(vm, "en", listOf(MaskOp.Pick("clothes"), MaskOp.Invert)).single { it.first == "Mask" }.second)
            assertEquals("0 strokes, 1 tapped", rows(vm, "en", listOf(MaskOp.Tap(0.5f, 0.5f, 0), MaskOp.Invert)).single { it.first == "Mask" }.second)
        } finally { vm.viewModelScope.cancel() }
    }

    /** Every choice stored as an id has a word, by its knob's name; the same word in a prompt is left alone. */
    @Test
    fun aChoiceIsAWordAndAPromptIsNot() {
        AppLanguage.choose(app, "ja")
        for (p in listOf(CropNode.PAD_BLACK, CropNode.PAD_BLUR, CropNode.PAD_GREEN)) assertTrue("pad $p", choiceWord(CropNode.PAD, p, app) != p)
        for (d in listOf("body", SwapInputs.POSE_WHOLE)) assertTrue(d, choiceWord(SdSampler.POSE_DETECTOR, d, app) != d)
        assertTrue(choiceWord("motion_mode", "as_is", app) != "as_is")
        assertEquals("black", choiceWord("prompt", "black", app))
    }
}
