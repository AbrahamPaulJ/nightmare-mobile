package com.abrah.nightmare

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.pose.PosePeople
import com.abrah.nightmare.pose.WholeBodyPose
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** ⭐ Pose in Inpaint's ControlNet ([AnimaPose]): the nets at launch, what a run sends, and where it is offered. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AnimaPoseTest {
    private val app get() = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val inpaint = SdSampler.ANIMA_DIT_INPAINT
    private val pack get() = SwapInputs.controlnetFile(app, AnimaPose.ID)
    private val elite = DeviceProbe.Caps(arch = 79, vtcmMb = 8, measured = true, soc = "SM8750")

    @Before fun phone() { DeviceProbe.measuredForTest(elite); CpuFeatures.i8mmForTest = true; PosePeople.forget() }
    @After fun back() { DeviceProbe.measuredForTest(null); CpuFeatures.i8mmForTest = null; PosePeople.forget(); pack.delete(); WholeBodyPose.dir(app).deleteRecursively() }

    private fun node(vararg p: Pair<String, String>, type: SdSampler = inpaint) =
        Node("a", type.name, mapOf("model" to "anima_turbo_1_1", "width" to "832", "height" to "1216", *p))
    private val on = SdSampler.CONTROLNET to "openpose"

    @Test
    fun aLaunchOfItsOwnAndNeverWithDepth() {
        val plain = inpaint.contextKey(node())!!
        assertEquals("off is the launch it always was", plain, inpaint.contextKey(node(SdSampler.CONTROLNET to "none")))
        assertEquals(plain.copy(pose = true, npu = true), inpaint.contextKey(node(on)))
        assertEquals("depth is as it was", plain.copy(control = true, npu = true), inpaint.contextKey(node(SdSampler.CONTROLNET to "depth")))
        assertEquals("a pose picture of its own is the depth figure's", plain.copy(control = true, npu = true), inpaint.contextKey(node(on, SdSampler.CONTROL_IMAGE to "/c.png")))
        assertFalse("not in text to image", SdSampler.ANIMA_DIT.contextKey(node(on, type = SdSampler.ANIMA_DIT))!!.pose)
        assertEquals(mapOf("NM_ANIMA_LLLITE" to pack.absolutePath), AnimaPose.env(app))
        CpuFeatures.i8mmForTest = false
        assertEquals("the GPU engine draws the depth figure", plain.copy(control = true, npu = true), inpaint.contextKey(node(on)))
    }

    @Test
    fun offeredWithTheEngineThatHasTheNets() {
        assertTrue("the NPU engine", DitEngine.interfaceOf(DitEngine.npuPin) >= 114)
        assertTrue(AnimaPose.offered(node()))
        assertEquals(listOf("depth", "openpose"), SwapInputs.offeredFor(Family.ANIMA_DIT, node()).sorted())
        assertFalse("text to image", AnimaPose.offered(node(type = SdSampler.ANIMA_DIT)))
        assertFalse("the GPU engine", AnimaPose.ready(elite, engine = 112))
        assertFalse("an 8 Gen 1", AnimaPose.ready(elite.copy(arch = 69), engine = 114))
        // ⚠ The other engine on this same phone: the page is what it was.
        CpuFeatures.i8mmForTest = false
        assertEquals(listOf("depth"), SwapInputs.offeredFor(Family.ANIMA_DIT, node()))
    }

    /** ⭐ Info lists what the run read: the ControlNet and its strength, and not the settings a pose sets aside. */
    @Test
    fun infoSaysWhatTheRunRead() {
        fun rows(pose: Boolean) = InfoKnobs.rows(inpaint.widgets, applyDefaults(inpaint.widgets, node(SdSampler.CONTROLNET to if (pose) "openpose" else "depth")), InfoKnobs.Facts(image = true, mask = true, maskPose = pose)).map { it.first }
        for (k in listOf(SdSampler.CONTROLNET, SdSampler.CONTROL_STRENGTH)) assertTrue(k, k in rows(true) && k in rows(false))
        for (k in listOf(MaskCropNode.ONLY_MASKED, "grow")) assertTrue(k, k !in rows(true) && k in rows(false))
        assertFalse(SdSampler.POSE_DETECTOR in rows(true))
    }

    private fun points(scene: String) = ByteBuffer.wrap(javaClass.getResourceAsStream("/anima-pose/$scene-133.dat")!!.readBytes())
        .order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().let { b -> FloatArray(b.remaining()).also(b::get) }

    private fun files() {
        sparseFile(pack, AnimaPosePack.BYTES)
        val d = WholeBodyPose.file(app)
        sparseFile(d, WholeBodyPose.BYTES); sparseFile(WholeBodyPose.finderFile(app), WholeBodyPose.FINDER_BYTES)
        File(WholeBodyPose.dir(app), ".rev").writeText("9")
        assertTrue(WholeBodyPose.readsPictures(app))
    }

    private fun run(host: WholeRenderHost, mask: String, vararg p: Pair<String, String>, times: Int = 1): GraphRun {
        val photo = File(app.cacheDir, "photo.png").apply { writeBytes(ditSolidPng(832 * times, 1216 * times, 0xFF3366AA.toInt())) }.absolutePath
        return runBlocking {
            Executor(host, android = app).run(Graph(listOf(
                Node("prompt", "core.prompt", mapOf("prompt" to "a knight", "negative" to "")),
                Node("photo", "core.image", mapOf("uri" to photo)),
                node("seed" to "1", MaskNode.OPS to mask, "grow" to "0.02", MaskCropNode.ONLY_MASKED to "false", "denoise" to "1.0", *p)
                    .copy(inputs = sources("prompt" to "prompt", "image" to "photo")),
            )))
        }
    }

    /** A thick line down the middle of the picture. */
    private val stroke = MaskState(listOf(MaskOp.Stroke(MaskStrokeData(listOf(.5f to .1f, .5f to .9f), .3f)))).encode()

    @Test
    fun aRunSendsTheBodyAndTheScene() {
        files()
        PosePeople.boxesForTest = { listOf(floatArrayOf(0f, 0f, 832f, 1216f)) }
        PosePeople.pointsForTest = { points("6-coffee") }
        val host = WholeRenderHost()
        val r = run(host, stroke, on, SdSampler.CONTROL_STRENGTH to "1.3")
        val c = host.control
        assertNotNull("nothing was sent: ${r.error}", c)
        assertEquals(1.3, c!!.strength, 1e-9); assertEquals(1.0, c.end, 1e-9); assertEquals(AnimaPose.SCENE, c.scene, 1e-9)
        val b = BitmapFactory.decodeByteArray(c.png, 0, c.png!!.size)
        assertEquals(832 to 1216, b.width to b.height)
        assertEquals("black around the body", 0xFF000000.toInt(), b.getPixel(3, 3))
        fun white(png: ByteArray): Int = BitmapFactory.decodeByteArray(png, 0, png.size).let { m -> (0 until m.width).count { m.getPixel(it, m.height / 2) and 0xFF > 127 } }
        val grown = white(host.mask!!)
        run(host, stroke)
        assertNull("off sends nothing", host.control)
        // 5 % of 832 on each side.
        assertEquals(82, grown - white(host.mask!!), 3)
    }

    /** ⚠ The nets were studied on whole pictures: "Only masked", on by default, cuts nothing while the pose is kept. */
    @Test
    fun aRunWithAPoseNeverCuts() {
        files()
        PosePeople.boxesForTest = { listOf(floatArrayOf(0f, 0f, 832f, 1216f)) }
        PosePeople.pointsForTest = { points("6-coffee") }
        // ⚠ On a photo larger than the render: there is nothing to cut on one of its size.
        val small = MaskState(listOf(MaskOp.Stroke(MaskStrokeData(listOf(.5f to .45f, .5f to .55f), .1f)))).encode()
        fun mask(vararg p: Pair<String, String>): ByteArray = WholeRenderHost().also { run(it, small, *p, times = 2) }.mask!!
        assertTrue(mask(on, MaskCropNode.ONLY_MASKED to "false").contentEquals(mask(on, MaskCropNode.ONLY_MASKED to "true")))
        assertFalse("without a pose it does", mask(MaskCropNode.ONLY_MASKED to "false").contentEquals(mask(MaskCropNode.ONLY_MASKED to "true")))
    }

    private fun assertEquals(want: Int, got: Int, by: Int) = assertTrue("$got, not $want", Math.abs(got - want) <= by)

    @Test
    fun nobodyInTheMaskIsSaidAndTheSceneNetGoesAlone() {
        files()
        PosePeople.boxesForTest = { emptyList() }
        PosePeople.pointsForTest = { FloatArray(399) }
        val host = WholeRenderHost()
        val r = run(host, stroke, on)
        assertEquals("${r.error}", 1, host.renders)
        assertNull(host.control!!.png)
        assertEquals(AnimaPose.SCENE, host.control!!.scene, 1e-9)
    }

    @Test
    fun aMissingDownloadIsAskedFor() {
        val host = WholeRenderHost()
        assertEquals(AnimaPose.ID, run(host, stroke, on).missing)
        assertEquals(0, host.renders)
        assertTrue(AnimaPose.asks(Family.ANIMA_DIT, true, node(on), elite, installed = false))
        assertNotNull(ControlNetCatalog.buildFor(AnimaPose.ID, elite))
        assertNull("the depth net keeps its own", ControlNetCatalog.entry(AnimaControl.ID)!!.named)
    }

    /** ⚠ A wrong file is never made into a pack, and a stopped download leaves none. */
    @Test
    fun aDamagedDownloadIsRefused() {
        val asked = ArrayList<String>()
        val e = runCatching { AnimaPose.install(pack, {}, { false }) { url, f, bytes, _, _ -> asked += url; sparseFile(f, bytes) } }.exceptionOrNull()
        assertTrue("$e", e is java.io.IOException)
        assertEquals(1, asked.size)
        assertEquals(0, pack.parentFile!!.listFiles()!!.size)
        assertEquals(116_906_456L, AnimaPose.DOWNLOAD)
    }

    /** ⚠ Clear around it, not black: it lies over the photo and the mask's colour. */
    @Test
    fun theSkeletonIsClearAroundIt() {
        val b = AnimaPose.skeletons(listOf(points("6-coffee")), 832, 1216)
        val px = IntArray(832 * 1216).also { b.getPixels(it, 0, 832, 0, 0, 832, 1216) }
        val drawn = px.filter { it != 0 }
        assertTrue("${drawn.size} of ${px.size} are drawn", drawn.size in 500..px.size / 5)
        assertTrue("solid where it is drawn", drawn.all { it ushr 24 == 255 })
    }
}
