package com.abrah.nightmare.pose

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.NODE_TYPES
import com.abrah.nightmare.SdSampler
import com.abrah.nightmare.SwapInputs
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.nio.FloatBuffer
import kotlin.math.ln

/** ⭐ GitHub #214: DWPose reads a photo for the openpose ControlNet, every person in it, drawn as in training. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WholeBodyControlTest {

    private fun resource(name: String) = checkNotNull(javaClass.getResourceAsStream("/dwpose/$name")) { name }

    /** Two people who overlap, as DWPose's own `draw_pose` painted them on a PC (cv2). */
    @Test
    fun theSkeletonIsTheReferences() {
        val lines = resource("points.txt").bufferedReader().readLines()
        val (w, h) = lines[0].split(" ").map { it.toInt() }
        val people = lines.drop(1).filter { it.isNotBlank() }.map { l -> l.split(" ").map { it.toFloat() }.toFloatArray() }
        assertEquals(2, people.size)
        val want = BitmapFactory.decodeStream(resource("reference.png"))
        fun differs(b: Bitmap): Double {
            var off = 0; var drawn = 0
            for (y in 0 until h) for (x in 0 until w) {
                val a = b.getPixel(x, y) and 0xFFFFFF; val r = want.getPixel(x, y) and 0xFFFFFF
                if (a != 0 || r != 0) drawn++
                if ((0..16 step 8).any { kotlin.math.abs((a shr it and 0xFF) - (r shr it and 0xFF)) > 2 }) off++
            }
            return off.toDouble() / drawn
        }
        val ours = differs(OpenPoseRender.renderReference(people, w, h))
        assertTrue("$ours of the drawn pixels differ", ours < 0.05)
        // ⚠ The control: Motion transfer's drawing is not this one, so the bar can fail.
        val motion = differs(OpenPoseRender.renderWholeBody(people, w, h))
        assertTrue("Motion transfer's differs by $motion only", motion > 0.05)
    }

    /** The finder's raw output with a box at ([cx], [cy]) of size [w] x [h], in the 640 input's pixels. */
    private fun FloatArray.put(cx: Float, cy: Float, w: Float, h: Float, person: Float, other: Float = 0f, stride: Int = 8) {
        val gx = (cx / stride).toInt(); val gy = (cy / stride).toInt()
        val before = when (stride) { 8 -> 0; 16 -> 80 * 80; else -> 80 * 80 + 40 * 40 }
        val o = (before + gy * (640 / stride) + gx) * 85
        this[o] = cx / stride - gx; this[o + 1] = cy / stride - gy; this[o + 2] = ln(w / stride); this[o + 3] = ln(h / stride)
        this[o + 4] = 1f; this[o + 5] = person; this[o + 6] = other
    }

    @Test
    fun everyPersonIsFoundOnceAndNothingElse() {
        val out = FloatArray((80 * 80 + 40 * 40 + 20 * 20) * 85)
        out.put(100f, 200f, 60f, 160f, 0.9f)
        out.put(108f, 200f, 60f, 160f, 0.8f)           // the same person, a cell further
        out.put(300f, 200f, 50f, 150f, 0.6f)
        out.put(200f, 60f, 40f, 40f, 0.05f, 0.95f)     // a bicycle
        out.put(350f, 380f, 20f, 40f, 0.2f)            // too unsure
        out.put(330f, 130f, 100f, 200f, 0.5f, stride = 16)
        out.put(200f, 330f, 300f, 150f, 0.4f, stride = 32)
        val found = PersonFinder.decode(FloatBuffer.wrap(out), 0.5f)
        assertEquals(listOf(0.9f, 0.6f, 0.5f, 0.4f), found.map { it.score })
        assertArrayEquals(floatArrayOf(100f, 510f, 700f, 810f), found[3].box, 0.5f)
        // ⭐ In the PICTURE's pixels: the input is half its size here.
        assertArrayEquals(floatArrayOf(140f, 240f, 260f, 560f), found[0].box, 0.5f)
    }

    /** ⚠ Blue first, green, red, from the TOP LEFT, and grey past the picture: read as RGB the finder loses one person in twenty. */
    @Test
    fun theFinderReadsBlueFirst() {
        val wide = Bitmap.createBitmap(640, 320, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(200, 100, 10)) }
        val t = PersonFinder.tensorOf(wide, 1f)
        val n = 640 * 640
        assertEquals(listOf(10f, 100f, 200f), listOf(t.get(0), t.get(n), t.get(2 * n)))
        assertEquals(114f, t.get(n - 1), 0f)
    }

    @Test
    fun aCrowdReadsItsLargest() {
        val crowd = (11..40).map { PersonFinder.Person(floatArrayOf(0f, 0f, it.toFloat(), it.toFloat()), 0.5f) }
        val read = WholeBodyPose.largest(crowd)
        assertEquals(WholeBodyPose.MAX_PEOPLE, read.size)
        assertEquals(40f, read.first().box[2], 0f)
        assertEquals(3, WholeBodyPose.largest(crowd.take(3)).size)
        // ⚠ A speck: read, it would be the whole picture's pose once more.
        assertEquals(0, WholeBodyPose.largest(listOf(PersonFinder.Person(floatArrayOf(5f, 5f, 14f, 30f), 0.5f))).size)
    }

    /** ⭐ Nobody found: the whole picture is read, and kept only when it looks like a person. */
    @Test
    fun aWholePictureNeedsHalfABody() {
        fun joints(n: Int) = FloatArray(WholeBodyPose.POINTS * 3).also { p -> for (i in 0 until n) p[i * 3 + 2] = 0.6f; for (i in 30 until 80) p[i * 3 + 2] = 0.6f }
        assertTrue(WholeBodyPose.isSomebody(joints(9)))
        assertFalse(WholeBodyPose.isSomebody(joints(4)))
    }

    /** ⭐ A finished DWPose skeleton is used as it is: its face is white dots, which read as a photo's grey before. */
    @Test
    fun aSkeletonWithAFaceIsASkeleton() {
        val face = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLACK) }
        val c = Canvas(face); val p = Paint()
        p.color = Color.WHITE; for (i in 0 until 68) c.drawCircle(60f + (i % 12) * 12, 40f + (i / 12) * 14, 4f, p)
        p.color = Color.rgb(153, 0, 0); p.strokeWidth = 8f; c.drawLine(40f, 200f, 220f, 210f, p)
        assertTrue(PoseDetector.looksLikeSkeleton(face))
        // ⚠ Resized, more of each dot is grey edge than white.
        assertTrue(PoseDetector.looksLikeSkeleton(Bitmap.createScaledBitmap(face, 128, 128, true)))
        // ⚠ White on black alone is a line drawing or an edge map, not a pose.
        val lines = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLACK) }
        p.color = Color.WHITE; Canvas(lines).drawLine(40f, 200f, 220f, 210f, p)
        assertFalse(PoseDetector.looksLikeSkeleton(lines))
        // ⚠ ...and so is white lettering with a small coloured mark.
        for (y in 20..230 step 14) Canvas(lines).drawLine(20f, y.toFloat(), 236f, y.toFloat(), p.apply { strokeWidth = 5f })
        p.color = Color.RED; Canvas(lines).drawCircle(30f, 240f, 6f, p)
        assertFalse(PoseDetector.looksLikeSkeleton(lines))
    }

    /** ⭐ Each choice asks for its own download, and a flow saved before the choice existed keeps the detector it had. */
    @Test
    fun theChoiceAsksForItsOwnModel() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val photo = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(180, 140, 120)) }
        assertEquals(SwapInputs.OPENPOSE, SwapInputs.hint(ctx, photo, SwapInputs.OPENPOSE, null).missing)
        assertEquals(
            SwapInputs.POSE_WHOLE,
            SwapInputs.hint(ctx, photo, SwapInputs.OPENPOSE, null, poseDetector = SwapInputs.POSE_WHOLE).missing,
        )
        for (t in listOf(SdSampler.SD15_SWAP, SdSampler.SD15_SWAP_INPAINT, SdSampler.SDXL_SWAP)) {
            val w = NODE_TYPES.getValue(t.name).widgets.single { it.name == SdSampler.POSE_DETECTOR }
            assertEquals(SwapInputs.POSE_BODY, w.default)
        }
    }

    /** ⭐ DWPose here for Motion transfer: only the people finder is still to come, and it stays installed meanwhile. */
    @Test
    fun anInstalledDwposeFetchesOnlyTheFinder() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        assertEquals(WholeBodyPose.BYTES + WholeBodyPose.FINDER_BYTES, WholeBodyPose.missingBytes(ctx))
        WholeBodyPose.dir(ctx).mkdirs()
        try {
            java.io.RandomAccessFile(WholeBodyPose.file(ctx), "rw").use { it.setLength(WholeBodyPose.BYTES) }
            java.io.File(WholeBodyPose.dir(ctx), ".rev").writeText("1")
            assertTrue(WholeBodyPose.isInstalled(ctx))
            assertFalse(WholeBodyPose.readsPictures(ctx))
            assertEquals(WholeBodyPose.FINDER_BYTES, WholeBodyPose.missingBytes(ctx))
        } finally {
            WholeBodyPose.delete(ctx)
        }
    }
}
