package com.abrah.nightmare.canvas

import android.content.Context
import android.content.res.Configuration
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.Graph
import com.abrah.nightmare.ModelCatalog
import com.abrah.nightmare.NODE_TYPES
import com.abrah.nightmare.Node
import com.abrah.nightmare.SdSampler
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** ⭐ The Advanced view's larger text, measured as it is drawn: no name is cut that was whole, and a prompt has the lines its box was made for. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w384dp-h832dp-xxhdpi")
class CanvasTextTest {
    private val app = ApplicationProvider.getApplicationContext<Context>()
    private fun inLanguage(tag: String): Context =
        app.createConfigurationContext(Configuration(app.resources.configuration).apply { setLocale(Locale.forLanguageTag(tag)) })

    private fun measurer(font: Float) = TextMeasurer(createFontFamilyResolver(app), Density(DENSITY, font), LayoutDirection.Ltr, cacheSize = 0)

    private fun TextLayoutResult.cut() = isLineEllipsized(0) || hasVisualOverflow

    /** ⭐⭐ Over every node there is: what is whole at the smallest text is whole at every size, never smaller, and inside its header or row. */
    @Test
    fun noNameIsCutThatWasWhole() {
        var larger = 0
        for (font in listOf(1f, 1.3f)) for (tag in listOf("en", "ru", "ja")) {
            val measurer = measurer(font)
            val context = inLanguage(tag)
            for (zoom in listOf(0.26f, 0.5f, 1f)) for ((type, node) in NODE_TYPES) {
                val textZoom = maxOf(zoom, LABEL_MIN_ZOOM)
                val scale = zoom * DENSITY
                fun box(size: CanvasTextSize) = layout(Workflow(Graph(listOf(Node("n1", type))), emptyMap()), NODE_TYPES, text = size.scale).single()
                fun header(size: CanvasTextSize) = headerTexts(box(size), scale, textZoom, measurer, NODE_TYPES, context)
                val plain = header(CanvasTextSize.SMALLEST)
                val room = Sizes.HEADER_HEIGHT * scale
                for (size in CanvasTextSize.entries) {
                    val what = "$type, $tag, font $font, zoom $zoom, $size"
                    val h = header(size)
                    assertEquals("$what: the title is cut", plain.title.cut(), h.title.cut())
                    assertTrue("$what: a smaller title", h.title.size.height >= plain.title.size.height)
                    assertEquals("$what: the line under it", plain.subtitle == null, h.subtitle == null)
                    h.subtitle?.let { s ->
                        assertEquals("$what: the line under it is cut", plain.subtitle!!.cut(), s.cut())
                        assertTrue("$what: out of the header", h.top >= 0f && h.top + h.title.size.height + s.size.height <= room + 0.01f)
                    }
                    if (plain.title.size.height <= room) assertTrue("$what: a title out of the header", h.title.size.height <= room)
                    if (h.title.size.height > plain.title.size.height) larger++
                    for (port in node.inputs.map { SdSampler.portLabel(type, it.name) } + node.outputs.map { it.name }) {
                        fun label(text: Float) = portText(measurer, port, scale, textZoom, text, box(size).width * scale, Sizes.PORT_SPACING * scale)
                        val was = label(1f)
                        val now = label(size.scale)
                        assertEquals("$what: port $port", was == null, now == null)
                        if (was != null && now != null) assertEquals("$what: port $port is cut", was.cut(), now.cut())
                    }
                }
            }
        }
        // The control: it is not whole because nothing grew.
        assertTrue("$larger", larger > 100)
    }

    /** ⭐ At a readable zoom the title and the line under it are as large as was asked, at every step. ⚠ Else the last step is no step. */
    @Test
    fun bothLinesFitTheHeaderAtEveryStep() {
        val measurer = measurer(1f)
        for (size in CanvasTextSize.entries) {
            val box = layout(Workflow(Graph(listOf(Node("my photo", "core.image"))), emptyMap()), NODE_TYPES, text = size.scale).single()
            val h = headerTexts(box, DENSITY, 1f, measurer, NODE_TYPES, app)
            assertNotNull("$size", h.subtitle)
            assertEquals("$size", 14f * size.scale, h.title.layoutInput.style.fontSize.value, 0.05f)
            assertEquals("$size", 10f * size.scale, h.subtitle!!.layoutInput.style.fontSize.value, 0.05f)
        }
    }

    /** ⭐ The lines counted for the box hold the lines that are drawn, for every model's words at every size. */
    @Test
    fun aPromptHasTheLinesItsBoxWasMadeFor() {
        val measurer = measurer(1f)
        val words = ModelCatalog.all.flatMap { listOf(it.starterPrompt, it.starterNegative) }.filter { it.isNotBlank() }.distinct()
        assertTrue(words.size > 5)
        for (size in CanvasTextSize.entries) for (text in words) {
            val box = layout(Workflow(Graph(listOf(Node("p", "core.prompt", params = mapOf("prompt" to text, "negative" to "")))), emptyMap()), NODE_TYPES, text = size.scale).single()
            val rect = box.proseRects().first()
            val inner = ((box.width - 2 * Sizes.BODY_PADDING - 2 * Sizes.PROSE_BOX_PAD) * DENSITY).toInt()
            val drawn = proseText(measurer, box, text, Color.White, 1f, inner, box.prose!!.lines.first())
            assertTrue("$size: cut, ${text.take(30)}", !drawn.isLineEllipsized(drawn.lineCount - 1) && !drawn.hasVisualOverflow)
            assertTrue("$size: out of its box, ${text.take(30)}", drawn.size.height <= (rect.third - rect.second - 2 * Sizes.PROSE_BOX_PAD) * DENSITY)
        }
    }

    private companion object { const val DENSITY = 3f }
}
