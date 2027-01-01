package com.abrah.nightmare.agent

import android.graphics.Bitmap
import android.os.Looper
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.Family
import com.abrah.nightmare.HarnessOps
import com.abrah.nightmare.HarnessViewModel
import com.abrah.nightmare.IMAGE_SAMPLER_TYPES
import com.abrah.nightmare.ImageStore
import com.abrah.nightmare.ModelCatalog
import com.abrah.nightmare.api.ApiCore
import com.abrah.nightmare.canvas.CropRect
import com.abrah.nightmare.canvas.RECIPES
import com.abrah.nightmare.canvas.cropRectOf
import com.abrah.nightmare.canvas.framingOutSize
import com.abrah.nightmare.canvas.wholePhotoFraming
import com.abrah.nightmare.padRuleOf
import com.abrah.nightmare.retargetedGraph
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.Duration
import kotlinx.coroutines.cancel
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode

/** ⭐ A photo the person attaches in Chat: which way up it is, and the shape it is rendered at (the walk of 2026-12-30, chat 3 and 4). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ChatPhotoTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val vm = HarnessViewModel(app)
    @get:org.junit.Rule val chats = com.abrah.nightmare.onTheChatsFlow { vm }
    private val core = ApiCore(app, HarnessOps(app, object : HarnessOps.Sink {
        override fun say(text: String, bad: Boolean) {}
    }), "agent")
    private val attached = mutableMapOf<String, String>()
    private val tools = AgentTools(app, core, VmCanvasHost(vm) { it() }, attachments = { attached })

    @After fun end() = vm.viewModelScope.cancel()

    private fun file(bytes: ByteArray) = File.createTempFile("photo", ".img").apply { deleteOnExit(); writeBytes(bytes) }

    private fun bytes(w: Int, h: Int, format: Bitmap.CompressFormat): ByteArray = ByteArrayOutputStream().also {
        Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF336699.toInt()) }.compress(format, 95, it)
    }.toByteArray()

    /** A JPEG of [w] x [h] pixels with the turn mark [orientation], as a camera writes an upright photo. */
    private fun turned(w: Int, h: Int, orientation: Int): File {
        val jpeg = bytes(w, h, Bitmap.CompressFormat.JPEG)
        val tiff = byteArrayOf(0x49, 0x49, 0x2A, 0, 8, 0, 0, 0, 1, 0, 0x12, 0x01, 3, 0, 1, 0, 0, 0, orientation.toByte(), 0, 0, 0, 0, 0, 0, 0)
        val body = "Exif".toByteArray() + byteArrayOf(0, 0) + tiff
        val mark = byteArrayOf(0xFF.toByte(), 0xE1.toByte(), 0, (body.size + 2).toByte()) + body
        return file(jpeg.copyOfRange(0, 2) + mark + jpeg.copyOfRange(2, jpeg.size))
    }

    private fun sampler() = vm.canvas.workflow.graph.nodes.single { it.type in IMAGE_SAMPLER_TYPES }

    /** Image to image on a model of [family], with a portrait photo attached. */
    private fun opened(family: Family) {
        val flow = RECIPES.first { it.id == "img2img" }.build()
        val spec = ModelCatalog.all.first { it.family == family }
        vm.openWorkflow(flow.copy(graph = retargetedGraph(flow.graph, vm.nodeTypes, spec)))
        attached["attachment:1"] = file(bytes(600, 900, Bitmap.CompressFormat.PNG)).path
    }

    private fun set(more: String = ""): JSONObject {
        val image = vm.canvas.workflow.graph.nodes.first { it.type == "core.image" }.id
        return tools.call("set_params", JSONObject("""{"input_images":{"$image":"attachment:1"}$more}""")).also { assertTrue(it.json.toString(), it.ok) }.json
    }

    /** The whole photo stands in the frame, at the size the sampler has. */
    private fun assertWholePhoto() {
        val s = sampler()
        val (w, h) = framingOutSize(s, vm.nodeTypes[s.type])
        val want = wholePhotoFraming(600, 900, w.toFloat() / h, padRuleOf(s))
        val got: CropRect = cropRectOf(s)
        for ((a, b) in listOf(want.x to got.x, want.y to got.y, want.w to got.w, want.h to got.h)) assertEquals("$want, $got", a, b, 0.002f)
        assertTrue("no fit is left waiting", vm.pendingAutoFrame.isEmpty())
        assertNull("no crop window opens by itself", vm.canvas.cropRequest)
    }

    private fun later() = repeat(20) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50)); Thread.sleep(10) }

    /** ⭐ "Rework this as a 16:9 painting" in one call: the photo's own shape came a moment later and took the place of the one asked for. */
    @Test
    fun aShapeSentWithThePhotoStays() {
        opened(Family.ANIMA_DIT)
        set(""","width":1344,"height":768""")
        for (i in 0..1) {
            assertEquals("1344x768", sampler().params.let { "${it["width"]}x${it["height"]}" })
            assertWholePhoto()
            later()
        }
    }

    /** ⭐ A Run in the same reply started before the fit, and pressed the whole photo into the model's square. */
    @Test
    fun aPhotoIsFittedBeforeTheAnswer() {
        opened(Family.ANIMA_DIT)
        set()
        val (w, h) = sampler().params.let { it.getValue("width").toInt() to it.getValue("height").toInt() }
        assertEquals("the photo's own shape", 600f / 900f, w.toFloat() / h, 0.05f)
        assertWholePhoto()
    }

    /** ⭐ The photo in one call and the shape in the next, before the photo's preview is there: it stayed pressed into the new shape. */
    @Test
    fun aShapeSentRightAfterThePhotoFitsTheWholePhoto() {
        opened(Family.ANIMA_DIT)
        set()
        assertWholePhoto()
        val r = tools.call("set_params", JSONObject("""{"width":1344,"height":768}"""))
        assertTrue(r.json.toString(), r.ok)
        for (i in 0..1) {
            assertEquals("1344x768", sampler().params.let { "${it["width"]}x${it["height"]}" })
            assertWholePhoto()
            later()
        }
    }

    /** A crop the call sets is the call's. */
    @Test
    fun aCropSentWithThePhotoStays() {
        opened(Family.ANIMA_DIT)
        set(""","width":1024,"height":1024,"params":{"${sampler().id}":{"x":"0.1","y":"0.2","w":"0.6","h":"0.4"}}""")
        assertEquals(CropRect(0.1f, 0.2f, 0.6f, 0.4f), cropRectOf(sampler()))
        assertTrue(vm.pendingAutoFrame.isEmpty())
    }

    /** ⭐ A photo's size as it is seen: a camera stores an upright one lying down, with a mark. */
    @Test
    fun aPhotosSizeCountsItsTurnMark() {
        assertEquals(60 to 40, ImageStore.sizeOf(file(bytes(60, 40, Bitmap.CompressFormat.PNG))))
        assertEquals(60 to 40, ImageStore.sizeOf(turned(60, 40, 1)))
        assertEquals("upside down", 60 to 40, ImageStore.sizeOf(turned(60, 40, 3)))
        assertEquals(40 to 60, ImageStore.sizeOf(turned(60, 40, 6)))
        assertEquals(40 to 60, ImageStore.sizeOf(turned(60, 40, 8)))
        assertNull(ImageStore.sizeOf(file("no picture".toByteArray())))
    }

    /** ⭐ What the chat shows and what is described: upright, and a large photo smaller. */
    @Test
    fun aPhotoStandsUprightInTheChat() {
        fun shown(f: File) = ImageStore.forChat(f)?.let { it.width to it.height }
        assertEquals(40 to 60, shown(turned(60, 40, 6)))
        assertEquals(60 to 40, shown(turned(60, 40, 1)))
        assertEquals(1500 to 2000, shown(turned(2000, 1500, 6)))
        assertEquals("half the size, still upright", 900 to 1200, shown(turned(2400, 1800, 8)))
        assertNull(shown(file("no picture".toByteArray())))
    }

    /** ⭐ The model hears the whole photo's size, as it is seen: it chose a landscape shape for a portrait photo. */
    @Test
    fun theModelHearsTheSizeAsSeen() {
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main)
        try {
            val session = AgentSession(app, core, VmCanvasHost(vm) { it() }, scope)
            assertTrue(session.describe(turned(2400, 1800, 6).path).startsWith("[The person attached a picture: attachment:1 (1800x2400). "))
        } finally { scope.cancel() }
    }
}
