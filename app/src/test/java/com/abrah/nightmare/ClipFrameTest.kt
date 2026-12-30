package com.abrah.nightmare

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.canvas.CropRect
import com.abrah.nightmare.canvas.asParams
import com.abrah.nightmare.canvas.clipFrame
import com.abrah.nightmare.canvas.clipParams
import com.abrah.nightmare.canvas.cropRectOf
import com.abrah.nightmare.canvas.imageToVideoWorkflow
import com.abrah.nightmare.canvas.refitToAspect
import com.abrah.nightmare.canvas.wanVideoWorkflow
import com.abrah.nightmare.npu.H3Node
import com.abrah.nightmare.npu.VideoSampleNode
import com.abrah.nightmare.npu.WanVideoNode
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper

/**
 * ⭐ A photo of another shape than the clip is cropped to it, never pressed into it: a new photo sets the crop to the whole
 * picture, and a portrait photo came out wide and short in an 832x480 clip. A circle in the photo stays a circle.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ClipFrameTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val whole = CropRect.WHOLE.asParams().toMap()

    /** 3:4, white, a black circle 300 px across in the middle. */
    private val photo = Bitmap.createBitmap(600, 800, Bitmap.Config.ARGB_8888).apply {
        eraseColor(Color.WHITE)
        Canvas(this).drawCircle(300f, 400f, 150f, Paint().apply { color = Color.BLACK })
    }

    /** How wide and how high the black of [b] is, through its middle. */
    private fun circle(b: Bitmap): Pair<Int, Int> {
        fun dark(c: Int) = Color.red(c) < 128
        return (0 until b.width).count { dark(b.getPixel(it, b.height / 2)) } to (0 until b.height).count { dark(b.getPixel(b.width / 2, it)) }
    }

    private fun assertRound(what: String, b: Bitmap) {
        val (w, h) = circle(b)
        assertTrue("$what: the circle is $w wide and $h high in ${b.width}x${b.height}", w > 50 && kotlin.math.abs(w - h) <= 3)
    }

    @Test
    fun theRunsFrameKeepsItsShapeOnEveryVideoModel() {
        for (type in WAN_TYPES + VideoSampleNode.name) for ((w, h) in listOf(832 to 480, 480 to 832, 640 to 640)) {
            assertRound("$type", clipFrame(type, whole, photo, w, h))
        }
        // ⭐ As much of the photo as the clip can hold, round its middle.
        val r = cropRectOf(Node("v", WanVideoNode.name, clipParams(WanVideoNode.name, whole, 600, 800, 832, 480)))
        assertEquals(1f, r.w, 1e-3f)
        assertEquals(0.5f, r.y + r.h / 2, 1e-3f)
    }

    /** ⭐ What fits is left to the number: a person's own crop, one with borders, and "Match picture"'s whole photo. */
    @Test
    fun aCropOfTheClipsShapeIsLeftAsItIs() {
        for ((w, h) in listOf(832 to 480, 704 to 1280, 480 to 480)) for (from in listOf(CropRect(0.1f, 0.2f, 0.6f, 0.5f), CropRect(0.41f, 0.3f, 0.07f, 0.3f), CropRect(-0.5f, -0.1f, 2f, 1.2f))) {
            val own = refitToAspect(from, 600, 800, w.toFloat() / h).asParams().toMap() + ("seed" to "7")
            assertSame("$own at ${w}x$h", own, clipParams(WanVideoNode.name, own, 600, 800, w, h))
        }
        assertSame(whole, clipParams(WanVideoNode.name, whole, 600, 800, 864, 1152))
    }

    @Test
    fun theOthersAreNotTouched() {
        val follows = whole + (WanVideoNode.FOLLOW_PICTURE to "true")
        assertSame("a clip that takes its picture's shape", follows, clipParams(WAN_TYPES.first(), follows, 600, 800, 832, 480))
        for (type in IMAGE_SAMPLER_TYPES) assertSame(type, whole, clipParams(type, whole, 600, 800, 832, 480))
    }

    /** ⚠ Text to video (14B) changed to Neodragon keeps the mark that its picture is followed, and Neodragon follows nothing. */
    @Test
    fun aFlowThatFollowedItsPictureIsCroppedOnNeodragon() {
        val vm = HarnessViewModel(app)
        try {
            vm.openWorkflow(com.abrah.nightmare.canvas.wan14TextToVideoWorkflow())
            vm.setVideoModel("video", VideoSampleNode.name)
            val n = vm.canvas.workflow.graph.byId.getValue("video")
            assertEquals("kept for the change back", "true", n.params[WanVideoNode.FOLLOW_PICTURE])
            val (w, h) = VideoSampleNode.framesTo(n)
            assertRound("the first Run", clipFrame(n.type, whole + n.params, photo, w, h))
        } finally { vm.viewModelScope.cancel() }
    }

    /** ⭐ …and one that does follow shows its picture in the shape its clip gets, not pressed into the sliders'. */
    @Test
    fun theNodeOfAClipThatFollowsShowsThePicturesShape() {
        for (type in listOf(WanVideoNode.name, com.abrah.nightmare.npu.WanA14Node.name, H3Node.name)) {
            val vm = HarnessViewModel(app)
            try {
                val flow = wanVideoWorkflow(i2v = true)
                vm.openWorkflow(flow.copy(graph = Graph(flow.graph.nodes.map {
                    if (it.id == "video") it.copy(type = type, params = mapOf("seed" to "0", WanVideoNode.FOLLOW_PICTURE to "true")) else it
                })))
                vm.editCanvas { it.setParam("image", "uri", saved()) }
                val n = vm.canvas.workflow.graph.byId.getValue("video")
                val (w, h) = WanVideoNode.followedSize(n.params, 600, 800, WanVideoNode.profileOf(type, WanVideoNode.deviceArch()))
                assertTrue("$type: ${w}x$h", w < h)
                assertRound(type, preview(vm, w, h))
            } finally { vm.viewModelScope.cancel() }
        }
    }

    private fun saved(): String {
        val f = java.io.File.createTempFile("photo", ".png").apply { deleteOnExit() }
        f.outputStream().use { photo.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return f.path
    }

    /** The node's own preview at the shape of its clip, once it is drawn. */
    private fun preview(vm: HarnessViewModel, w: Int, h: Int): Bitmap {
        val end = System.nanoTime() + 15_000_000_000L
        while (true) {
            ShadowLooper.idleMainLooper(50, java.util.concurrent.TimeUnit.MILLISECONDS)
            val b = vm.canvas.previews["video"]?.let { vm.ops.images.get(it.first) }
            if (b != null && b.width == w && b.height == h) return b
            assertTrue("never drawn at ${w}x$h: ${b?.width}x${b?.height}", System.nanoTime() < end)
            Thread.sleep(5)
        }
    }

    @Test
    fun theNodeShowsTheSameAfterANewPhotoAndAfterAModelChange() {
        val vm = HarnessViewModel(app)
        try {
            vm.openWorkflow(wanVideoWorkflow(i2v = true))
            vm.editCanvas { it.setParam("image", "uri", saved()) }
            assertRound("a new photo", preview(vm, 832, 480))
            // ⭐ "Match picture", then another model: the crop stays the whole photo and the size goes back to 832x480.
            vm.editCanvas { it.setParams("video", mapOf("width" to "864", "height" to "1152")) }
            assertRound("matched", preview(vm, 864, 1152))
            vm.setVideoModel("video", H3Node.name)
            val (w, h) = H3Node.framesTo(vm.canvas.workflow.graph.byId.getValue("video"))
            vm.editCanvas { it.setParam("video", "seed", "5") }
            assertRound("another model", preview(vm, w, h))
        } finally { vm.viewModelScope.cancel() }
    }

    @Test
    fun neodragonShowsItToo() {
        val vm = HarnessViewModel(app)
        try {
            vm.openWorkflow(imageToVideoWorkflow())
            vm.editCanvas { it.setParam("image", "uri", saved()) }
            val (w, h) = VideoSampleNode.framesTo(vm.canvas.workflow.graph.byId.getValue("video"))
            assertRound("Neodragon", preview(vm, w, h))
        } finally { vm.viewModelScope.cancel() }
    }
}
