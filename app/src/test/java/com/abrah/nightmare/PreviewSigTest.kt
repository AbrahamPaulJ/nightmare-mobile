package com.abrah.nightmare

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * When a node's picture can be made without a Run, and when it has gone stale.
 *
 * ⚠⚠ Both halves fail SILENTLY, which is why they are pure functions with a test
 * rather than three lines inside a coroutine. A signature that misses a change
 * shows the previous photo on a node whose params say otherwise — the exact bug
 * reported from the phone on 2026-09-09 — and one that changes for no reason
 * re-decodes a 12 MP JPEG on every frame of a crop drag. Neither throws.
 */
class PreviewSigTest {

    private val types = NODE_TYPES

    /** A live image source and a sampler that reaches the backend. */
    private val graph = Graph(
        listOf(
            Node("photo", "core.image", mapOf("uri" to "/a.png")),
            Node(
                "encode", "sd15.sample",
                mapOf("model" to V1_MODEL, "width" to "512", "height" to "512", "seed" to "1"),
                sources("image" to "photo"),
            ),
        )
    )

    /** ⭐ An app-side image source costs no backend, so it can be shown now. */
    @Test
    fun anAppSideChainIsFree() {
        val need = freeAncestry(graph, "photo", types)
        assertEquals(listOf("photo"), need?.map { it.id })
    }

    /**
     * ⚠⚠ …and a chain that needs the NPU is NOT, however cheap its own node
     * looks. Starting a backend and a render because a sheet opened would be a
     * far worse surprise than a node with no picture yet.
     */
    @Test
    fun aChainThatNeedsTheBackendIsRefused() {
        assertNull(freeAncestry(graph, "encode", types))
    }

    /**
     * ⚠ An uninstalled plugin's node is not free either. Its `contextKey` cannot
     * be asked, and guessing null would run a graph the executor refuses by name.
     */
    @Test
    fun anUnknownTypeIsNotFree() {
        val g = Graph(listOf(Node("x", "somepack:blur", inputs = sources("image" to "photo"))))
        assertNull(freeAncestry(g, "x", types))
    }

    @Test
    fun aNodeThatIsNotInTheGraphHasNoAncestry() {
        assertNull(freeAncestry(graph, "nope", types))
    }

    /** ⭐ A new photo on the SOURCE invalidates the crop node below it. */
    @Test
    fun changingAnUpstreamParamMovesTheSignature() {
        val before = previewSig(freeAncestry(graph, "photo", types)!!)
        val after = previewSig(
            freeAncestry(graph.withParam("photo", "uri", "/b.png"), "photo", types)!!
        )
        assertNotEquals(before, after)
    }

    /** ⭐⭐ …and so does dragging the frame, which is what the cropper writes. */
    @Test
    fun changingTheDrawingMovesTheSignature() {
        val before = previewSig(freeAncestry(graph, "photo", types)!!)
        val after = previewSig(freeAncestry(graph.withParam("photo", "drawing", "/draw.png"), "photo", types)!!)
        assertNotEquals(before, after)
    }

    /**
     * ⚠⚠ Rewiring counts too. Pointing the crop node at a different picture
     * changes no param at all, so a signature over params alone would leave the
     * old photo on the node forever.
     */
    @Test
    fun changingTheImageSourceMovesTheSignature() {
        val before = previewSig(freeAncestry(graph, "photo", types)!!)
        val other = graph.withParam("photo", "uri", "/c.png")
        assertNotEquals(before, previewSig(freeAncestry(other, "photo", types)!!))
    }

    // --- which nodes get one at all ----------------------------------------

    /**
     * ⭐⭐ The whole graph is swept, not just what is open — the first build
     * targeted "the node being edited plus whatever already has a picture",
     * which resolves NOTHING on a cold start and left a restored graph as a row
     * of empty boxes.
     */
    @Test
    fun everyNodeThatMakesAPictureIsATarget() {
        assertEquals(listOf("photo", "encode"), previewTargets(graph, types))
    }

    /** ⭐ A Video node previews its poster without a Run; the Wan node it drives reaches the NPU, so never. */
    @Test
    fun aVideoNodeIsATargetAndWanIsNotFree() {
        val g = Graph(
            listOf(
                Node("clip", com.abrah.nightmare.npu.LoadVideoNode.name, mapOf("uri" to "/x.mp4")),
                Node("motion", com.abrah.nightmare.npu.WanFunNode.name, inputs = mapOf("control" to Source("clip", "video"))),
            )
        )
        assertEquals(listOf("clip", "motion"), previewTargets(g, types))
        assertNotNull(freeAncestry(g, "clip", types))
        assertNull(freeAncestry(g, "motion", types))
    }

    /**
     * ⚠⚠ `encode_text` has NO context key — encoding a prompt does not care
     * about the resolution — and it calls the backend anyway. Without the
     * IMAGE-output filter, opening a canvas would start a server.
     */
    @Test
    fun aBackendSamplerIsNotFreeForPreview() {
        val g = Graph(listOf(Node("t", "sd15.sample")))
        assertEquals(listOf("t"), previewTargets(g, types))
        assertNull("a node that reaches the backend is never free", freeAncestry(g, "t", types))
    }

    /**
     * ⭐⭐ The node that forced [NodeType.appSide] to exist.
     *
     * ⚠⚠ `image.upscale` has NO context key — an upscaler is loaded per request
     * from a path, so it binds nothing at launch — and it emits an IMAGE, so
     * `previewTargets` wants it. If [freeAncestry] still tested `contextKey ==
     * null`, opening a canvas holding one would launch the backend and run a 4x
     * upscale for a picture nobody asked for.
     */
    @Test
    fun aSamplerIsNeverRunForAPreview() {
        // ⚠⚠ This was an `image.upscale` node until 2026-09-22, when that type
        // was DELETED (upscaling is a checkbox on the output). The rule it pins
        // is about [NodeType.appSide], not about upscaling — any node that
        // reaches the backend must be refused by the free test — so a sampler
        // stands in and the assertion is unchanged.
        val g = Graph(
            listOf(
                Node("photo", "core.image", mapOf("uri" to "/a.png")),
                Node("gen", "sd15.sample", inputs = sources("image" to "photo")),
            )
        )
        // It IS a target — it makes a picture — which is exactly why the free
        // test has to be the thing that refuses it.
        assertEquals(listOf("photo", "gen"), previewTargets(g, types))
        assertNull("a sampler reaches the backend", freeAncestry(g, "gen", types))
        // ⚠ …and the photo feeding it is still free on its own, or choosing a
        // picture would stop showing one the moment a sampler was wired after it.
        assertNotNull(freeAncestry(g, "photo", types))
    }

    /**
     * ⚠⚠ `output` SAVES A FILE when `save` is true. It declares no outputs, so
     * the same filter excludes it — otherwise touching the canvas would write a
     * PNG to the gallery.
     */
    @Test
    fun theOutputNodeIsNotAPreviewTarget() {
        val g = Graph(
            listOf(
                Node("photo", "core.image", mapOf("uri" to "/a.png")),
                Node("out", "image.output", mapOf("save" to "true"), sources("image" to "photo")),
            )
        )
        assertEquals(listOf("photo"), previewTargets(g, types))
    }

    /**
     * ⚠ A param map rebuilt in a different order is the SAME node. Otherwise a
     * preview goes stale for having been round-tripped through a file.
     */
    @Test
    fun paramOrderIsNotPartOfTheSignature() {
        val a = Node("n", "core.image", linkedMapOf("uri" to "a", "drawing" to "b"))
        val b = Node("n", "core.image", linkedMapOf("drawing" to "b", "uri" to "a"))
        assertEquals(previewSig(listOf(a)), previewSig(listOf(b)))
    }
}
