package com.abrah.nightmare.canvas

import com.abrah.nightmare.Graph
import com.abrah.nightmare.NODE_TYPES
import com.abrah.nightmare.Node
import com.abrah.nightmare.SdSampler
import com.abrah.nightmare.sources
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ⭐⭐ The reference thumbnail on a FLUX.2 sampler.
 *
 * ⚠⚠ [NodeBox.refPreview] is DERIVED in [layout] rather than stored, which is
 * the cheap way to get it — but derived wiring is exactly the kind that stops
 * working in silence. Nothing throws when a thumbnail is simply absent, and
 * the node still renders correctly, so only a test notices.
 *
 * ⚠ The picture shown is the one the UPSTREAM node is already showing: a
 * reference is somebody else's output, so there is no second source of truth
 * to keep in step.
 */
class ReferencePreviewTest {

    private val previews = mapOf(
        "base" to ("img_base" to 1f),
        "ref" to ("img_ref" to 0.5f),
    )

    private fun graph(wireReference: Boolean) = Workflow(
        Graph(
            listOf(
                Node("p", "core.prompt"),
                Node("base", "core.image"),
                Node("ref", "core.image"),
                Node(
                    "gen", SdSampler.FLUX2.name,
                    params = mapOf("model" to "flux2_klein_4b"),
                    inputs = if (wireReference) {
                        sources("prompt" to "p", "image" to "base", "reference" to "ref")
                    } else {
                        sources("prompt" to "p", "image" to "base")
                    },
                ),
            )
        ),
        mapOf("p" to Pt(0f, 0f), "base" to Pt(0f, 100f), "ref" to Pt(0f, 200f), "gen" to Pt(400f, 0f)),
    )

    private fun samplerBox(wireReference: Boolean) =
        layout(graph(wireReference), NODE_TYPES, previews).first { it.id == "gen" }

    /** ⭐ Wired: the sampler shows the reference's OWN picture, not the base's. */
    @Test
    fun aWiredReferenceIsShownOnTheSampler() {
        val box = samplerBox(wireReference = true)
        assertNotNull("no reference thumbnail on a sampler with one wired", box.refPreview)
        assertEquals(
            "the thumbnail showed the wrong picture",
            "img_ref",
            box.refPreview!!.imageId,
        )
    }

    /** ⚠ Unwired: every other node is unchanged, which is most of them. */
    @Test
    fun aSamplerWithNoReferenceHasNoExtraThumbnail() {
        assertNull(samplerBox(wireReference = false).refPreview)
    }

    private fun characters(vararg shown: Pair<String, Pair<String, Float>>, two: Boolean = true) = layout(
        Workflow(
            Graph(
                listOf(
                    Node("a", "core.image"), Node("b", "core.image"),
                    Node("gen", SdSampler.ANIMA_DIT.name, inputs = if (two) sources("reference" to "a", "reference_2" to "b") else sources("reference" to "a")),
                ),
            ),
            mapOf("a" to Pt(0f, 0f), "b" to Pt(0f, 200f), "gen" to Pt(400f, 0f)),
        ),
        NODE_TYPES, mapOf(*shown),
    ).first { it.id == "gen" }

    /** ⭐ Two characters: first left, second right, in one band; a tap opens the one under the finger (the user, 2026-12-22). */
    @Test
    fun twoCharactersShareTheBandAndEachOpens() {
        val box = characters("a" to ("img_a" to 0.5f), "b" to ("img_b" to 2f))
        val (first, second) = box.refPreview!! to box.refSecond!!
        assertEquals(listOf("img_a", "img_b"), listOf(first.imageId, second.imageId))
        assertTrue("side by side", first.left + first.width!! < second.left)
        assertEquals("inside the body", box.width - 2 * Sizes.BODY_PADDING, second.left + second.width!!, 0.01f)
        assertTrue("room for the taller", box.refPreviewTop + first.height <= box.bottom + 0.01f)
        val y = box.refPreviewTop + 5f
        assertEquals(first, box.previewAt(box.topLeft.x + Sizes.BODY_PADDING + 5f, y))
        assertEquals(second, box.previewAt(box.right - Sizes.BODY_PADDING - 5f, y))
        assertNull(first.pickFor)
    }

    /** ⚠ A second one not chosen yet keeps its half, and One is what it always was. */
    @Test
    fun anEmptySecondKeepsItsPlaceAndOneIsUnchanged() {
        val empty = characters("a" to ("img_a" to 1f)).refSecond!!
        assertEquals("" to "b", empty.imageId to empty.pickFor)
        assertNull("nothing chosen, nothing drawn", characters().refPreview)
        val one = characters("a" to ("img_a" to 1f), two = false)
        assertNull(one.refSecond)
        assertEquals(NodeBox.Preview("img_a", one.width - 2 * Sizes.BODY_PADDING), one.refPreview)
    }

    /**
     * ⚠⚠ The box must GROW by the thumbnail, or the picture draws outside the
     * node and over whatever is beneath it. Height and the stacking order are
     * one change, and a wrong `refPreviewTop` still renders — just in the
     * wrong place.
     */
    @Test
    fun theNodeGrowsToFitTheReferenceAndStacksItOnTop() {
        val with = samplerBox(wireReference = true)
        val without = samplerBox(wireReference = false)
        assertTrue(
            "the node did not grow for its reference thumbnail",
            with.height > without.height,
        )
        assertTrue(
            "the reference must sit ABOVE the node's own preview",
            with.refPreviewTop < with.previewTop,
        )
    }
}
