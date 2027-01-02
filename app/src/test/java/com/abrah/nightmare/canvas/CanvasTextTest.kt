package com.abrah.nightmare.canvas

import android.content.Context
import android.content.res.Configuration
import androidx.compose.ui.geometry.Rect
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
import com.abrah.nightmare.PromptTokens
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
                    fun ports(size: CanvasTextSize) = portTexts(measurer, box(size), scale, textZoom).let { it.inputs + it.outputs }
                    val names = node.inputs.map { it.name } + node.outputs.map { it.name }
                    for ((i, both) in ports(CanvasTextSize.SMALLEST).zip(ports(size)).withIndex()) {
                        val (was, now) = both
                        assertEquals("$what: port ${names[i]}", was == null, now == null)
                        if (was != null && now != null) assertEquals("$what: port ${names[i]} is cut", was.cut(), now.cut())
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
        for (font in listOf(1f, 1.3f)) for (size in CanvasTextSize.entries) for (zoom in listOf(CANVAS_FAR_ZOOM, 0.2f, 0.26f, 0.3f, 0.4f, 0.5f, 0.7f, 1f, 1.6f))
            for ((prompt, negative) in listOf(long.starterPrompt to long.starterNegative, "a cat" to "")) {
            val measurer = measurer(font)
            val box = layout(Workflow(Graph(listOf(Node("p", "core.prompt", params = mapOf("prompt" to prompt, "negative" to negative)))), emptyMap()), NODE_TYPES, text = size.scale).single()
            val scale = zoom * DENSITY
            val textZoom = maxOf(zoom, LABEL_MIN_ZOOM)
            val pad = Sizes.PROSE_BOX_PAD * scale
            val width = ((box.width - 2 * Sizes.BODY_PADDING) * scale).toInt()
            var above = portTexts(measurer, box, scale, textZoom).end
            for (i in 0..1) {
                val what = "font $font, $size, zoom $zoom, ${prompt.length} letters, field $i"
                val f = proseField(measurer, box, i, "Negative", Color.White, scale, textZoom, width, above)
                val line = proseText(measurer, box, "", Color.White, f.body.layoutInput.style.fontSize.value / (Sizes.PROSE_FONT_SP * box.text), width, 1).size.height
                assertTrue("$what: out of its box", f.body.size.height <= f.height - 2 * pad + 0.02f)
                if (f.body.isLineEllipsized(f.body.lineCount - 1)) {
                    cut++
                    assertTrue("$what: a line is free", f.height - 2 * pad - f.body.size.height < line + 1f)
                }
                assertTrue("$what: the caption lies on what is above it", f.top - f.caption.size.height >= above + 0.15f * f.caption.size.height)
                assertEquals("$what: the box ends where a tap ends", (box.proseRects()[i].third - box.topLeft.y) * scale, f.top + f.height, 0.01f)
                // ⭐ A long prompt's box has the room: its caption and its text are as large as was asked.
                if (font == 1f && zoom >= 0.2f && prompt.length > 100 && i == 0) {
                    assertTrue("$what: a small caption", f.caption.layoutInput.style.fontSize.value >= 9f * textZoom * size.scale - 0.01f)
                    assertEquals("$what: a small text", Sizes.PROSE_FONT_SP * textZoom * size.scale, f.body.layoutInput.style.fontSize.value, 0.01f)
                }
                above = f.top + f.height
            }
        }
        assertTrue("the control: some are cut", cut > 0)
    }

    /** ⭐ GitHub #258: farther out a card has its name alone, whole and inside the card, or none. */
    @Test
    fun fromFarAwayANameIsWholeOrGone() {
        var read = 0
        for (font in listOf(1f, 1.3f, 2f)) for (size in CanvasTextSize.entries) for (zoom in listOf(CANVAS_MIN_ZOOM, 0.07f, 0.1f, 0.149f)) {
            val measurer = measurer(font)
            for ((type, node) in NODE_TYPES) {
                val box = layout(Workflow(Graph(listOf(Node("n1", type, params = node.prose.associateWith { "a cat" }))), emptyMap()), NODE_TYPES, text = size.scale).single()
                val t = farTitle(box, zoom * DENSITY, measurer, NODE_TYPES, app) ?: continue
                read++
                val what = "$type, font $font, $size, zoom $zoom"
                assertTrue("$what: outside, or at the card's edge", t.size.width <= box.width * zoom * DENSITY * (1 - 2 * FAR_MARGIN) && t.size.height <= box.height * zoom * DENSITY)
                assertTrue("$what: cut", !t.hasVisualOverflow && !t.isLineEllipsized(t.lineCount - 1))
                val sp = t.layoutInput.style.fontSize.value
                assertTrue("$what: too small", sp >= FAR_MIN_SP)
                assertTrue("$what: larger than its neighbours", sp <= FAR_SP * size.scale)
            }
        }
        assertTrue("the control: some are there", read > 0)
        val near = layout(Workflow(Graph(listOf(Node("n1", "core.prompt"))), emptyMap()), NODE_TYPES).single()
        assertTrue("a prompt's is read at a tenth", farTitle(near, 0.1f * DENSITY, measurer(1f), NODE_TYPES, app) != null)
    }

    /**
     * ⭐⭐ No text of a card lies on another, with the token count on ("Bit of vertical spacing needed", Abraham, 2026-12-31: `prompt` lay on
     * `196/512`): every node there is, from as far out as the canvas goes. ⚠ The pictures had no count, and nobody saw it.
     */
    @Test
    fun noTwoTextsOfACardTouch() {
        val long = ModelCatalog.all.maxBy { it.starterPrompt.length + it.starterNegative.length }
        val wrong = mutableListOf<String>()
        var counted = 0
        for (font in listOf(1f, 1.3f, 2f)) for (size in CanvasTextSize.entries) for (zoom in listOf(CANVAS_FAR_ZOOM, 0.2f, 0.26f, 0.33f, 0.4f, 0.5f, 0.7f, 1f)) {
            val measurer = measurer(font)
            val scale = zoom * DENSITY
            val textZoom = maxOf(zoom, LABEL_MIN_ZOOM)
            for ((type, node) in NODE_TYPES) for ((prompt, negative) in listOf(long.starterPrompt to long.starterNegative, "a cat" to "").take(if (node.prose.isEmpty()) 1 else 2)) {
                val params = node.prose.associateWith { if (it == "negative") negative else prompt }
                val box = layout(Workflow(Graph(listOf(Node("n1", type, params = params))), emptyMap()), NODE_TYPES, text = size.scale).single()
                    .let { b -> b.copy(prose = b.prose?.let { p -> p.copy(counts = p.fields.map { PromptTokens.Count(196, 512) }) }) }
                val w = box.width * scale
                val texts = mutableListOf<Pair<String, Rect>>()
                fun add(what: String, t: TextLayoutResult?, x: Float, y: Float) { t?.let { texts += what to Rect(x, y, x + it.size.width, y + it.size.height) } }
                val h = headerTexts(box, scale, textZoom, measurer, NODE_TYPES, app)
                add("title", h.title, 12f * scale, h.top)
                add("line under it", h.subtitle, 12f * scale, h.top + h.title.size.height)
                val ports = portTexts(measurer, box, scale, textZoom)
                ports.inputs.forEachIndexed { i, t -> add("in ${box.inputs[i].name}", t, 14f * scale, (box.inputPort(i).y - box.topLeft.y) * scale - (t?.size?.height ?: 0) / 2f) }
                ports.outputs.forEachIndexed { i, t -> add("out ${box.outputs[i].name}", t, w - 14f * scale - (t?.size?.width ?: 0), (box.outputPort(i).y - box.topLeft.y) * scale - (t?.size?.height ?: 0) / 2f) }
                val sizes = (ports.inputs + ports.outputs).mapNotNull { it?.layoutInput?.style?.fontSize }.distinct()
                if (sizes.size > 1) wrong += "$type, font $font, $size, zoom $zoom: port names of $sizes"
                var above = ports.end
                box.prose?.fields?.forEachIndexed { i, (field, _) ->
                    val width = ((box.width - 2 * Sizes.BODY_PADDING) * scale).toInt()
                    val f = proseField(measurer, box, i, field.knobLabel(app), Color.White, scale, textZoom, width, above)
                    add("$field's caption", f.caption, 12f * scale, f.top - f.caption.size.height)
                    f.count?.let { counted++; add("$field's count", it, 12f * scale + width - it.size.width, f.top - it.size.height) }
                    add("$field's text", f.body, (12f + Sizes.PROSE_BOX_PAD) * scale, f.top + Sizes.PROSE_BOX_PAD * scale)
                    above = f.top + f.height
                }
                texts.forEachIndexed { i, (a, one) -> for ((b, two) in texts.drop(i + 1)) {
                    val on = one.intersect(two)
                    if (on.width > 0.5f && on.height > 0.5f) wrong += "$type, font $font, $size, zoom $zoom: $a and $b, ${on.width} x ${on.height}"
                } }
                texts.forEach { (a, t) -> if (t.bottom > box.height * scale + 0.5f || t.right > w + 0.5f) wrong += "$type, font $font, $size, zoom $zoom: $a leaves the card" }
            }
        }
        val kinds = wrong.groupBy { it.substringAfter(": ").substringBefore(" [").substringBefore(",") }.map { (k, v) -> "${v.size} x $k, first: ${v.first()}" }
        assertTrue("${wrong.size}\n" + kinds.take(40).joinToString("\n"), wrong.isEmpty())
        assertTrue("the control: counts are there", counted > 100)
    }

    /** ⭐ The card of the same picture: `prompt` and `control` whole, in one size with the others, where the longest pair has the width. */
    @Test
    fun anInpaintCardsPortsAreWhole() {
        val measurer = measurer(1f)
        for (zoom in listOf(0.2f, 0.26f, 0.4f, 1f)) for (size in CanvasTextSize.entries) {
            val box = layout(Workflow(Graph(listOf(Node("n1", SdSampler.ANIMA_DIT_INPAINT.name))), emptyMap()), NODE_TYPES, text = size.scale).single()
            val ports = portTexts(measurer, box, zoom * DENSITY, maxOf(zoom, LABEL_MIN_ZOOM))
            assertTrue(ports.inputs.size >= 4)
            (ports.inputs + ports.outputs).forEach { assertTrue("$zoom $size: ${it?.layoutInput?.text}", it != null && !it.cut()) }
        }
    }

    private companion object { const val DENSITY = 3f }
}
