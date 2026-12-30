package com.abrah.nightmare.canvas

import com.abrah.nightmare.Graph
import com.abrah.nightmare.ModelCatalog
import com.abrah.nightmare.NODE_TYPES
import com.abrah.nightmare.Node
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** ⭐ A larger text and the places of the cards: [slid], [HeldCard], and what a drag and the file make of them. */
@RunWith(RobolectricTestRunner::class)
class CardSlideTest {
    @After fun asEverybodyStarts() { CanvasText.size = CanvasTextSize.NORMAL }

    private fun flow(prompt: String, negative: String, vararg more: Pair<String, Pt>) = Workflow(
        Graph(listOf(Node("prompt", "core.prompt", params = mapOf("prompt" to prompt, "negative" to negative))) + more.map { Node(it.first, "core.image", params = mapOf("uri" to "")) }),
        mapOf("prompt" to Pt(24f, 720f)) + more,
    )

    private fun Workflow.at(size: CanvasTextSize, held: Map<String, HeldCard> = emptyMap()) = layout(this, NODE_TYPES, text = size.scale, held = held)
    private fun List<NodeBox>.top(id: String) = first { it.id == id }.topLeft.y
    private fun List<NodeBox>.touching() = flatMapIndexed { i, a -> drop(i + 1).filter { a.covers(it) }.map { "${a.id} and ${it.id}" } }

    private val texts = listOf("sdxl_base", "sdxl_illustrious", "anythingv5").map { id -> ModelCatalog.all.first { it.id == id } }.map { it.starterPrompt to it.starterNegative }

    /** ⭐ A flow saved until now has its photo 380 under the prompt. */
    @Test
    fun aSavedFlowsPhotoIsClearAtEverySizeAndItsPlaceStays() {
        for ((prompt, negative) in texts) {
            val w = flow(prompt, negative, "photo" to Pt(24f, 1100f))
            assertEquals(1100f, w.at(CanvasTextSize.SMALLEST).top("photo"), 0f)
            for (size in CanvasTextSize.entries) assertEquals("$size: ${prompt.take(20)}", emptyList<String>(), w.at(size).touching())
            assertEquals(Pt(24f, 1100f), w.positions["photo"])
        }
        // The control: the longest one does need it.
        val (prompt, negative) = texts.maxBy { it.first.length + it.second.length }
        assertTrue(flow(prompt, negative, "photo" to Pt(24f, 1100f)).at(CanvasTextSize.NORMAL).top("photo") > 1100f)
    }

    /** ⭐ Every flow of ours, with every model's own words in it, which a model change puts there. */
    @Test
    fun noCardOfOurFlowsTouchesAnother() {
        val words = ModelCatalog.all.map { it.starterPrompt to it.starterNegative }.distinct()
        for (recipe in RECIPES) {
            val w = recipe.build()
            val asIs = listOf(w)
            val swapped = words.map { (p, n) ->
                w.copy(graph = Graph(w.graph.nodes.map { if (it.type == "core.prompt") it.copy(params = it.params + mapOf("prompt" to p, "negative" to n)) else it }))
            }
            for (f in asIs + swapped) for (size in CanvasTextSize.entries) assertEquals("${recipe.id} at $size", emptyList<String>(), f.at(size).touching())
        }
    }

    /** ⭐ Pushed by what is missing and the gap there was, and the next one goes with it only where it has to. */
    @Test
    fun aSlidCardPushesTheNext() {
        val (prompt, negative) = texts.maxBy { it.first.length + it.second.length }
        val alone = flow(prompt, negative).at(CanvasTextSize.LARGE).single()
        val photo = flow(prompt, negative, "a" to Pt(24f, 1100f)).at(CanvasTextSize.LARGE).last()
        assertEquals(alone.bottom + 16f, photo.topLeft.y, 0.01f)
        val w = flow(prompt, negative, "a" to Pt(24f, 1100f), "b" to Pt(24f, 1100f + photo.height + 5f), "beside" to Pt(600f, 1100f), "far" to Pt(24f, 4000f))
        val b = w.at(CanvasTextSize.LARGE)
        assertEquals(emptyList<String>(), b.touching())
        assertEquals("the gap they had", 5f, b.top("b") - b.first { it.id == "a" }.bottom, 0.01f)
        assertEquals(1100f, b.top("beside"), 0f)
        assertEquals(4000f, b.top("far"), 0f)
    }

    /** ⭐ A card laid on another on purpose stays on it. */
    @Test
    fun stackedCardsStay() {
        val (prompt, negative) = texts.first()
        for (size in CanvasTextSize.entries) {
            assertEquals(800f, flow(prompt, negative, "on" to Pt(60f, 800f)).at(size).top("on"), 0f)
            // Two photos on each other, under a prompt that grows over both: they go as they lie.
            val b = flow("word ".repeat(60), "", "a" to Pt(24f, 1100f), "b" to Pt(60f, 1130f)).at(size)
            assertEquals(30f, b.top("b") - b.top("a"), 0.01f)
        }
    }

    /**
     * ⭐ Letter by letter the card below goes down by a line and the gap at most. ⚠ It can come up by a line of the smallest text, no more: that
     * text gets its next line at another letter, and the gap the two cards had there is smaller then. What it must never do is jump under the prompt.
     */
    @Test
    fun typingMovesItUpByALineAtMost() {
        for (size in CanvasTextSize.entries) {
            var last = 1100f
            for (n in 0..1200 step 5) {
                val now = flow("a".repeat(n), "", "photo" to Pt(24f, 1100f)).at(size).top("photo")
                assertTrue("$size, $n letters: $last to $now", last - now <= Sizes.PROSE_LINE_HEIGHT + 0.1f && now - last <= Sizes.PROSE_LINE_HEIGHT * size.scale + 16.1f)
                last = now
            }
        }
    }

    /** ⭐ Taken where it is seen, and left under the finger: beside the prompt, on what it grew by, and in a group. */
    @Test
    fun aSlidCardIsDraggedFromWhereItIsSeen() {
        CanvasText.size = CanvasTextSize.NORMAL
        val (prompt, negative) = texts.maxBy { it.first.length + it.second.length }
        for (to in listOf(Pt(0f, 300f), Pt(0f, -60f), Pt(200f, -120f), Pt(0f, 2f))) for (group in listOf(false, true)) {
            var s = CanvasState(flow(prompt, negative, "photo" to Pt(24f, 1100f), "other" to Pt(24f, 1500f)))
            if (group) s = s.copy(multiSelect = true, selection = setOf("photo", "other"))
            fun seen() = layout(s.workflow, NODE_TYPES, held = s.held)
            val before = seen()
            val finger = Pt(120f, before.top("photo") + 12f)
            s = s.press(finger, NODE_TYPES)
            assertEquals("photo", (s.gesture as Gesture.DraggingNode).id)
            assertEquals("a press moves nothing", 1100f, s.workflow.positions.getValue("photo").y, 0f)
            for (part in listOf(0.3f, 0.7f, 1f)) {
                s = s.drag(Pt(finger.x + to.x * part, finger.y + to.y * part), Pt(0f, 0f), NODE_TYPES)
                assertEquals("$to, group $group", before.top("photo") + to.y * part, seen().top("photo"), 0.01f)
                if (!group && to.y == 2f) assertEquals("what is not dragged stays", before.top("other"), seen().top("other"), 0.01f)
                if (group) assertEquals(before.top("other") + to.y * part, seen().top("other"), 0.01f)
            }
            s = s.release(Pt(finger.x + to.x, finger.y + to.y), NODE_TYPES)
            assertEquals(before.top("photo") + to.y, seen().top("photo"), 0.01f)
            assertEquals("what is saved is where it was dropped", before.top("photo") + to.y, s.workflow.positions.getValue("photo").y, 0.01f)
        }
    }

    /** ⭐ The middle one of three taken by a unit: the one under it, which slid too, stays, and the flow is saved with no card on another. */
    @Test
    fun theCardUnderADraggedOneStays() {
        val (prompt, negative) = texts.maxBy { it.first.length + it.second.length }
        val high = flow("a", "", "b" to Pt(24f, 1100f)).at(CanvasTextSize.NORMAL).last().height
        val w = flow(prompt, negative, "b" to Pt(24f, 1100f), "c" to Pt(24f, 1100f + high + 30f), "beside" to Pt(700f, 1100f))
        for (by in listOf(1f, -1f, 10f)) {
            var s = CanvasState(w)
            val before = layout(w, NODE_TYPES)
            assertTrue("the control: it did slide", before.top("c") > w.positions.getValue("c").y)
            val finger = Pt(120f, before.top("b") + 12f)
            s = s.press(finger, NODE_TYPES).drag(Pt(finger.x, finger.y + by), Pt(0f, 0f), NODE_TYPES)
            val now = layout(s.workflow, NODE_TYPES, held = s.held)
            assertEquals(before.top("b") + by, now.top("b"), 0.01f)
            for (id in listOf("prompt", "c", "beside")) assertEquals("$id, by $by", before.top(id), now.top(id), 0.01f)
            for (size in CanvasTextSize.entries) assertEquals("read from the file at $size", emptyList<String>(), s.workflow.at(size).touching())
            assertEquals(1100f, s.workflow.positions.getValue("beside").y, 0f)
        }
        // ⭐ A card that did not slide takes nothing along: the prompt itself.
        val p = layout(w, NODE_TYPES).first()
        val s = CanvasState(w).press(Pt(200f, p.topLeft.y + 12f), NODE_TYPES).drag(Pt(200f, p.topLeft.y + 11f), Pt(0f, 0f), NODE_TYPES)
        assertEquals(w.positions - "prompt", s.workflow.positions - "prompt")
    }

    /** ⭐ A drag brought back to where it began writes nothing, for one card or a group, let go or turned into a pinch; two units further it does. */
    @Test
    fun aDragThatEndsWhereItBeganWritesNothing() {
        val (prompt, negative) = texts.maxBy { it.first.length + it.second.length }
        val w = flow(prompt, negative, "b" to Pt(24f, 1100f), "c" to Pt(24f, 1500f))
        val before = layout(w, NODE_TYPES)
        val finger = Pt(120f, before.top("b") + 12f)
        for (group in listOf(false, true)) for (pinch in listOf(false, true)) for (by in listOf(0f, 0.5f, 3f)) {
            var s = CanvasState(w)
            if (group) s = s.copy(multiSelect = true, selection = setOf("b", "c"))
            s = s.press(finger, NODE_TYPES).drag(Pt(300f, finger.y + 200f), Pt(0f, 0f), NODE_TYPES)
            assertTrue("the control: it was written on the way", s.workflow != w)
            val end = Pt(finger.x, finger.y + by)
            s = s.drag(end, Pt(0f, 0f), NODE_TYPES)
            s = if (pinch) s.pinched() else s.release(end, NODE_TYPES)
            val what = "group $group, pinch $pinch, by $by"
            assertEquals(what, by <= 1f, s.workflow == w)
            if (by <= 1f) assertEquals(what, before.map { it.topLeft }, layout(s.workflow, NODE_TYPES, held = s.held).map { it.topLeft })
        }
    }

    /** ⭐ Dropped clear, a card still makes way for a prompt that is typed longer; held at another place it is an ordinary card. */
    @Test
    fun aDroppedCardStillMakesWay() {
        fun words(n: Int) = "a cat ".repeat(n)
        val short = flow(words(60), "", "photo" to Pt(24f, 1300f))
        val spot = Pt(24f, short.at(CanvasTextSize.NORMAL).first().bottom + 4f)
        val dropped = short.moved("photo", spot)
        val held = heldAt(dropped, setOf("photo")) { dropped.at(CanvasTextSize.NORMAL, it) }
        assertEquals(spot.y, dropped.at(CanvasTextSize.NORMAL, held).top("photo"), 0f)
        var made = 0
        for (n in 61..200) {
            val longer = dropped.copy(graph = flow(words(n), "", "photo" to spot).graph)
            val (prompt, photo) = longer.at(CanvasTextSize.NORMAL, held)
            // ⚠ Longer still, and the smallest text covers it too: then by as much as there, no more.
            val atSmallest = (longer.at(CanvasTextSize.SMALLEST).first().bottom - spot.y).coerceAtLeast(0f)
            assertTrue("$n words", prompt.bottom - photo.topLeft.y <= atSmallest + 0.01f)
            if (atSmallest == 0f && photo.topLeft.y > spot.y) made++
        }
        assertTrue("the control: it had to make way", made > 0)
        val (prompt, negative) = texts.maxBy { it.first.length + it.second.length }
        val old = flow(prompt, negative, "photo" to Pt(24f, 1100f))
        assertEquals(old.at(CanvasTextSize.NORMAL).top("photo"), old.at(CanvasTextSize.NORMAL, mapOf("photo" to HeldCard(Pt(0f, 0f), setOf("prompt")))).top("photo"), 0f)
    }

    /** ⭐ The file holds the places, whatever the size: written, read and written again it is the same. */
    @Test
    fun theFileKnowsNothingOfIt() {
        val (prompt, negative) = texts.maxBy { it.first.length + it.second.length }
        val w = flow(prompt, negative, "photo" to Pt(24f, 1100f))
        val files = CanvasTextSize.entries.map { size ->
            CanvasText.size = size
            CanvasState(w).framedIn(NODE_TYPES, 1080f, 2340f, 2.625f).workflow.toJson(NODE_TYPES)
        }
        assertEquals(1, files.distinct().size)
        val again = workflowFromJson(files[0]).workflow
        assertEquals(files[0], again.toJson(NODE_TYPES))
        assertEquals(1100f, again.positions.getValue("photo").y, 0f)
    }

    /** ⭐ The corner of a prompt card stays with the finger: as many lines as were drawn under it. */
    @Test
    fun theCornerFollowsTheFinger() {
        for (size in CanvasTextSize.entries) {
            CanvasText.size = size
            var s = CanvasState(flow("a", ""))
            val box = layout(s.workflow, NODE_TYPES).single()
            s = s.press(box.resizeCorner, NODE_TYPES)
            s = s.drag(Pt(box.right, box.bottom + 3 * box.proseLine + 1f), Pt(0f, 0f), NODE_TYPES)
            assertEquals("$size", 5, s.workflow.proseLinesOf("prompt"))
        }
    }
}
