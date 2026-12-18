package com.abrah.nightmare

import com.abrah.nightmare.H3ImageEdit.Fit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** ⭐ GitHub #149: the sizes a MiniMax H3 Image edit draws and reads at (`docs/MINIMAX-H3.md` §7b). */
class H3ImageEditTest {
    private val v79 = 3072L * 3072L
    private val v75 = DitMemoryPlan.h3ImageMaxPixels("2.75").toLong()

    @Test
    fun aSmallEditIsRaisedToTheFloorInItsOwnShape() {
        assertEquals(Res(1536, 1536), H3ImageEdit.canvas(1024, 1024))
        assertEquals(Res(1536, 1536), H3ImageEdit.canvas(512, 512))
        // 16:9 is exact on the grid at 2048x1152, the floor's own area.
        assertEquals(Res(2048, 1152), H3ImageEdit.canvas(1024, 576))
        // At or over the floor, nothing moves.
        assertEquals(Res(1536, 1536), H3ImageEdit.canvas(1536, 1536))
        assertEquals(Res(3840, 2176), H3ImageEdit.canvas(3840, 2176))
    }

    @Test
    fun everyShapeLandsOnTheGridOverTheFloorAndStaysThere() {
        for (w in 512..4096 step 64) for (h in 512..4096 step 64) {
            val r = H3ImageEdit.canvas(w, h)
            assertTrue("$w x $h gave $r", r.width.toLong() * r.height >= H3ImageEdit.MIN_PIXELS * 0.95)
            assertTrue("$r is off the grid", ModelCatalog.ditSupported(r.width, 4096) && ModelCatalog.ditSupported(r.height, 4096))
            assertEquals("raising $r again moved it", r, H3ImageEdit.canvas(r.width, r.height))
            if (w <= 2 * h && h <= 2 * w) assertEquals("$w x $h gave $r", 1.0, (r.width.toDouble() / r.height) / (w.toDouble() / h), 0.06)
        }
    }

    @Test
    fun aPictureIsSentAtItsShortEdgeAndNeverEnlarged() {
        assertEquals(Res(1024, 1024), H3ImageEdit.sentSize(1536, 1536, 1024))
        assertEquals(Res(1365, 1024), H3ImageEdit.sentSize(4000, 3000, 1024))
        assertEquals(Res(800, 600), H3ImageEdit.sentSize(800, 600, 1024))
    }

    /** ⚠ The engine's own resize (`dit/100`): a small picture is read at 1024, a huge one at 2048. */
    @Test
    fun readPixelsFollowTheEngine() {
        assertEquals(1024L * 1024, H3ImageEdit.readPixels(512, 512))
        assertEquals(1024L * 1024, H3ImageEdit.readPixels(1024, 1024))
        assertEquals(2048L * 2048, H3ImageEdit.readPixels(4000, 4000))
        assertEquals(1376L * 1024, H3ImageEdit.readPixels(1365, 1024))
    }

    @Test
    fun theFloorFitsOnBothChipsAndTheAreaIsShared() {
        val one = H3ImageEdit.readPixels(1024, 1024)
        assertEquals(Fit.Ok, H3ImageEdit.fit(1536, 1536, one, v79))
        assertEquals(Fit.Ok, H3ImageEdit.fit(1536, 1536, one, v75))
        assertEquals(Fit.Ok, H3ImageEdit.fit(2048, 2048, one, v79))
        // Text to image's largest has no room left for a photo: the suggestion fits, keeps the shape, and is itself accepted.
        val s = H3ImageEdit.fit(3072, 3072, one, v79) as Fit.Smaller
        assertEquals(s.size.width, s.size.height)
        assertEquals(Fit.Ok, H3ImageEdit.fit(s.size.width, s.size.height, one, v79))
        assertEquals(s.size, H3ImageEdit.canvas(s.size.width, s.size.height))
        assertEquals(Fit.TooManyPictures, H3ImageEdit.fit(1536, 1536, 4 * one, v75))
    }

    /** ⚠ A photo read as a reference AND started from came back unchanged (0.65, the S25), so image to image launches without it. */
    @Test
    fun imageToImageStartsFromThePhotoAndAnEditReadsIt() {
        val photo = mapOf("image" to Source("img"))
        fun node(inputs: Map<String, Source>, denoise: String? = null, type: SdSampler = SdSampler.H3IMAGE) = Node(
            "n", type.name, inputs = inputs,
            params = mapOf("model" to if (type == SdSampler.H3IMAGE) "minimax_h3_image" else "flux3_klein") + listOfNotNull(denoise?.let { "denoise" to it }),
        )
        fun plain(n: Node) = NODE_TYPES.getValue(n.type).contextKey(n)!!.plainStart
        assertTrue(plain(node(photo, "0.65")))
        assertFalse(H3ImageEdit.edits(node(photo, "0.65")))
        for (n in listOf(node(photo), node(photo, "1.0"), node(photo + ("reference" to Source("r")), "0.65"), node(mapOf("reference" to Source("r")), "0.65"))) {
            assertFalse("$n", plain(n))
            assertTrue("$n", H3ImageEdit.edits(n))
        }
        // Text to image and every other family launch as they did.
        assertFalse(plain(node(emptyMap(), "0.65")))
        assertFalse(H3ImageEdit.edits(node(emptyMap())))
        assertFalse(plain(node(photo, "0.65", SdSampler.FLUX3)))
    }

    @Test
    fun theNodeEditsAndItsReferenceKnobIsTheShortEdge() {
        assertTrue(Family.H3IMAGE.edit)
        assertTrue(SdSampler.H3IMAGE.inputs.any { it.name == "reference" })
        val knob = SdSampler.H3IMAGE.widgets.first { it.name == SdSampler.REF_MAX }
        assertEquals(H3ImageEdit.READ_EDGES, knob.options)
        assertEquals("1024", knob.default)
        assertEquals(SdSampler.REF_SIZES, SdSampler.FLUX3.widgets.first { it.name == SdSampler.REF_MAX }.options)
        assertFalse(SdSampler.canInpaint(Family.H3IMAGE))
    }
}
