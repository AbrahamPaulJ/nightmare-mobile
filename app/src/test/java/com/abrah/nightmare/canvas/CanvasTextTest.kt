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

    /** ⭐⭐ Zoomed out the text keeps its size and the card does not: no prompt is cut over an empty line, none leaves its box, and the captions can be read. */
    @Test
    fun aBoxIsFullBeforeItsTextIsCut() {
        val long = ModelCatalog.all.maxBy { it.starterPrompt.length + it.starterNegative.length }
        var cut = 0
        for (font in listOf(1f, 1.3f)) for (size in CanvasTextSize.entries) for (zoom in listOf(CANVAS_MIN_ZOOM, 0.2f, 0.26f, 0.3f, 0.4f, 0.5f, 0.7f, 1f, 1.6f))
            for ((prompt, negative) in listOf(long.starterPrompt to long.starterNegative, "a cat" to "")) {
            val measurer = measurer(font)
            val box = layout(Workflow(Graph(listOf(Node("p", "core.prompt", params = mapOf("prompt" to prompt, "negative" to negative)))), emptyMap()), NODE_TYPES, text = size.scale).single()
            val scale = zoom * DENSITY
            val textZoom = maxOf(zoom, LABEL_MIN_ZOOM)
            val pad = Sizes.PROSE_BOX_PAD * scale
            val width = ((box.width - 2 * Sizes.BODY_PADDING) * scale).toInt()
            val port = portText(measurer, "image", scale, textZoom, box.text, box.width * scale, Float.MAX_VALUE)!!
            var above = (box.proseTop - Sizes.PROSE_BOX_PAD - box.topLeft.y) * scale
            for (i in 0..1) {
                val what = "font $font, $size, zoom $zoom, ${prompt.length} letters, field $i"
                val f = proseField(measurer, box, i, "Negative", Color.White, scale, textZoom, width)
                val line = proseText(measurer, box, "", Color.White, textZoom, width, 1).size.height
                assertTrue("$what: out of its box", f.body.size.height <= f.height - 2 * pad + 0.01f || f.body.lineCount == 1)
                if (f.body.isLineEllipsized(f.body.lineCount - 1)) {
                    cut++
                    assertTrue("$what: a line is free", f.height - 2 * pad - f.body.size.height < line + 1f)
                }
                // ⚠ Far out a two-line box has no room to give: there the caption is as small as before the larger text, and lies on it no more than then.
                val asSmall = zoom <= LABEL_MIN_ZOOM && f.caption.layoutInput.style.fontSize.value <= 9f * textZoom + 0.01f
                if (!asSmall) assertTrue("$what: the caption lies on what is above it", f.top - f.caption.size.height >= above - 0.01f)
                if (prompt.length > 100 && zoom >= 0.26f && font == 1f) assertTrue("$what: a small caption", !asSmall)
                assertEquals("$what: the box ends where a tap ends", (box.proseRects()[i].third - box.topLeft.y) * scale, f.top + f.height, 0.01f)
                if (font == 1f && zoom in 0.26f..0.5f && prompt.length > 100) assertTrue("$what: a caption smaller than a port", f.caption.layoutInput.style.fontSize.value >= port.layoutInput.style.fontSize.value - 0.01f)
                above = f.top + f.height
            }
        }
        assertTrue("the control: some are cut", cut > 0)
    }

    private companion object { const val DENSITY = 3f }
}
