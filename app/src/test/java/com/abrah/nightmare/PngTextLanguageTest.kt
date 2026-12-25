package com.abrah.nightmare

import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.canvas.RECIPES
import com.abrah.nightmare.canvas.knobLabel
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** ⭐ The text inside a saved picture is read by other programs: its keys are English, whatever language the app is in. */
@RunWith(RobolectricTestRunner::class)
class PngTextLanguageTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()

    @After
    fun backToThePhonesLanguage() = AppLanguage.choose(app, "")

    @Test
    fun aJapanesePhoneWritesTheSameTextAsAnEnglishOne() {
        val vm = HarnessViewModel(app)
        try {
            vm.openRecipe(RECIPES.first { it.id == "txt2img" })
            val flow = vm.canvas.workflow
            val gen = flow.graph.nodes.first { it.type in IMAGE_SAMPLER_TYPES }
            // Every knob off its default that has a word of its own in Japanese.
            fun said(tag: String): Pair<String, List<String>> {
                AppLanguage.choose(app, tag)
                val knobs = NODE_TYPES.getValue(gen.type).widgets.filter { it.name !in listOf("prompt", "seed", "model") }
                val g = knobs.fold(flow.graph) { g, w -> if (w.default?.toFloatOrNull() != null) g.withParam(gen.id, w.name, (w.default!!.toFloat() + 1).toString()) else g }
                val text = vm.pngInfoOf(flow.copy(graph = g), null, null, 64, 64, emptyMap(), 0L, "", null, emptyMap(), emptyMap()) { "7" }!!.parameters
                return text to knobs.map { it.name.knobLabel(app) }
            }
            val (english, enLabels) = said("en")
            val (japanese, jaLabels) = said("ja")
            assertNotEquals("the control: the screen's labels are translated", enLabels, jaLabels)
            val shown = enLabels.indices.filter { enLabels[it] != jaLabels[it] && enLabels[it] + ": " in english }
            assertTrue("the control: such a knob is in the text: $english", shown.isNotEmpty())
            assertEquals(english, japanese)
        } finally { vm.viewModelScope.cancel() }
    }
}
