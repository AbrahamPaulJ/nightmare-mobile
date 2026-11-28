package com.abrah.nightmare

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ⭐ The NSFW output filter (`docs/ALPHA.md` §3): the executor's screen and the model's input. The model itself was
 * checked on the PC against OpenNSFW2's Keras original (within 0.0011, 2026-11-29); this pins what the app adds.
 */
class ContentFilterTest {

    private var made = 0

    /** A node that makes a picture with no backend: the stand-in for any sampler. */
    private val maker = object : NodeType {
        override val name = "test.make"
        override val version = "1"
        override val category = "image"
        override val inputs = emptyList<Port>()
        override val outputs = listOf(Port("image", "IMAGE"))
        override fun contextKey(node: Node) = null
        override suspend fun run(ctx: NodeCtx, node: Node, inputs: Map<String, Value>): Value {
            made++
            return Value.Image("img_made", 64, 64)
        }
    }

    private val graph = Graph(listOf(Node("m", "test.make")))

    /** ⭐ A flagged picture fails its node with the reason, never reaches the canvas, and is not cached. */
    @Test
    fun aFlaggedResultFailsItsNodeAndIsNeitherShownNorCached() = runBlocking {
        val shown = mutableListOf<String>()
        val ex = Executor(types = NODE_TYPES + (maker.name to maker), screen = { v -> if (v is Value.Image) "hidden" else null })
        val r = ex.run(graph, onValue = { id, _ -> shown += id })
        assertEquals(1, r.failed)
        assertEquals("hidden", r.runs.single().detail)
        assertTrue("a hidden picture reached the canvas", shown.isEmpty())
        ex.run(graph)
        assertEquals("a hidden picture was served from the cache", 2, made)
    }

    /**
     * ⚠ A value cached while the filter was OFF is screened when the cache serves it after it is switched on.
     * ⚠ A prompt, not a picture: the cache drops a picture missing from the [ImageStore] and this fake stores none.
     */
    @Test
    fun aCacheHitIsScreenedToo() = runBlocking {
        var on = false
        var texts = 0
        val texter = object : NodeType {
            override val name = "test.text"
            override val version = "1"
            override val category = "text"
            override val inputs = emptyList<Port>()
            override val outputs = listOf(Port("prompt", "PROMPT"))
            override fun contextKey(node: Node) = null
            override suspend fun run(ctx: NodeCtx, node: Node, inputs: Map<String, Value>): Value {
                texts++
                return Value.Prompt("a", "")
            }
        }
        val graph = Graph(listOf(Node("t", "test.text")))
        val ex = Executor(types = NODE_TYPES + (texter.name to texter), screen = { v -> if (on && v is Value.Prompt) "hidden" else null })
        assertEquals(1, ex.run(graph).ran)
        assertEquals("the fake is not cached at all", 1, ex.run(graph).cached)
        on = true
        val second = ex.run(graph)
        assertEquals(1, second.failed)
        assertEquals("the cache was bypassed rather than screened", 1, texts)
    }

    /** ⭐ OpenNSFW2's input: the centre 224² of the 256² picture, B, G, R planes, each minus its VGG mean. */
    @Test
    fun theInputIsTheCentreCropInBgrMinusTheMean() {
        val n = ContentFilter.RESIZE
        val px = IntArray(n * n) { i ->
            val x = i % n
            // ⚠ The crop's first column red, everything else (r, g, b) = (10, 20, 30).
            if (x == (n - ContentFilter.CROP) / 2) 0xFFFF0000.toInt() else (0xFF shl 24) or (10 shl 16) or (20 shl 8) or 30
        }
        val buf = ContentFilter.toInput(px)
        val c = ContentFilter.CROP * ContentFilter.CROP
        assertEquals(3 * c, buf.remaining())
        val a = FloatArray(3 * c).also { buf.get(it) }
        // Plane order B, G, R.
        assertEquals(30f - 104f, a[1], 0f)
        assertEquals(20f - 117f, a[c + 1], 0f)
        assertEquals(10f - 123f, a[2 * c + 1], 0f)
        // The crop's first column is the red one: R 255, B 0.
        assertEquals(0f - 104f, a[0], 0f)
        assertEquals(255f - 123f, a[2 * c], 0f)
    }
}
