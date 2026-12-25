package com.abrah.nightmare

import android.graphics.Bitmap
import android.os.Looper
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.canvas.RECIPES
import com.abrah.nightmare.canvas.Workflow
import com.abrah.nightmare.canvas.toJson
import com.abrah.nightmare.canvas.toSharedJson
import com.abrah.nightmare.canvas.workflowFromJson
import com.abrah.nightmare.music.MusicNode
import com.abrah.nightmare.npu.LoadVideoNode
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * ⭐ Review media-saving-5: the flow inside every saved and shared picture named the source photo's folder and file. A flow
 * that leaves the app carries no address of a picked file; the one kept on this phone does, or it could not render again.
 */
@RunWith(RobolectricTestRunner::class)
class SharedFlowSourcesTest {

    private val address = "content://com.android.externalstorage.documents/document/primary%3ADCIM%2FHoliday%2Fbeach.jpg"

    private fun objects() = AddObjects.encode(
        listOf(AddObjects.Placed(address, "ops", 0f, 0f, 1f, 1f, 0.25f, 0.5f, 0.75f, layer = 3, rot = 12f, flip = true, id = 7)),
    )

    @Test
    fun aFlowThatLeavesTheAppNamesNoPickedFile() {
        val sampler = NODE_TYPES.keys.first { it in IMAGE_SAMPLER_TYPES }
        val flow = Workflow(
            Graph(
                listOf(
                    Node("photo", LoadImageNode.name, params = mapOf("uri" to address, LoadImageNode.DRAWING to address)),
                    Node("clip", LoadVideoNode.name, params = mapOf("uri" to address)),
                    Node("song", MusicNode.name, params = mapOf(MusicNode.COVER to address, MusicNode.MODEL to MusicNode.YUE)),
                    Node(
                        "gen", sampler,
                        params = mapOf(
                            "steps" to "9", SdSampler.CONTROL_IMAGE to address, SdSampler.IP_IMAGE to address, SdSampler.MASK_IMAGE to address,
                            AddObjects.PARAM to objects(), AddObjects.ORIGINAL to objects(),
                        ),
                    ),
                ),
            ),
            emptyMap(),
        )
        val out = flow.toSharedJson(NODE_TYPES)
        assertFalse("no folder or file name: $out", "beach" in out || "Holiday" in out || "content:" in out)
        val back = workflowFromJson(out).workflow.graph
        assertEquals("the picture node opens empty", "", back.byId.getValue("photo").params["uri"])
        assertEquals("nor its drawing", "", back.byId.getValue("photo").params[LoadImageNode.DRAWING])
        assertEquals("everything else goes along", "9", back.byId.getValue("gen").params["steps"])
        assertEquals(MusicNode.YUE, back.byId.getValue("song").params[MusicNode.MODEL])
        val placed = AddObjects.decode(back.byId.getValue("gen").params[AddObjects.PARAM]).single()
        assertEquals("an object keeps its place", AddObjects.decode(objects()).single().copy(uri = ""), placed)
        // ⚠ The control: what is kept on this phone still names them.
        assertTrue("beach" in flow.toJson(NODE_TYPES))
        assertEquals("the flow itself is not changed", address, flow.graph.byId.getValue("photo").params["uri"])
    }

    @Test
    fun aKeptPicturesOwnInfoNamesNoPickedFileAndItsFlowHereStillDoes() {
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        val vm = HarnessViewModel(app)
        try {
            vm.openRecipe(RECIPES.first { it.id == "img2img" })
            val g = vm.canvas.workflow.graph
            val photo = g.nodes.first { it.type == LoadImageNode.name }.id
            val gen = g.nodes.first { it.type in IMAGE_SAMPLER_TYPES }.id
            val out = g.nodes.first { it.type == MediaOutputNode.name }.id
            // ⚠ A Swap sampler, whose picked ControlNet picture is a knob of its own and so a row of Info and of the text.
            val swap = NODE_TYPES.entries.first { (_, t) -> t is SdSampler && !t.inpaint && t.widgets.any { it.name == SdSampler.CONTROL_IMAGE } }.key
            val ran = vm.canvas.workflow.copy(
                graph = Graph(g.nodes.map { if (it.id == gen) it.copy(type = swap) else it })
                    .withParam(photo, "uri", address).withParam(gen, SdSampler.CONTROL_IMAGE, address),
            )
            fun kept(flow: Workflow): com.abrah.nightmare.canvas.Result {
                val id = vm.ops.images.put(Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888))
                vm.keepLanded(mapOf(out to Value.Image(id, 8, 8)), flow, emptyMap())
                for (i in 0 until 200) {
                    shadowOf(Looper.getMainLooper()).idleFor(25, TimeUnit.MILLISECONDS)
                    if (vm.kept.any { it.imageId == id }) break
                    Thread.sleep(10)
                }
                return vm.kept.first { it.imageId == id }
            }
            val item = kept(ran)
            val info = vm.resultPngInfo(item.id, always = true)!!
            assertFalse("the picture's chunk: ${info.json}", "beach" in info.json)
            assertFalse("the text other apps read: ${info.parameters}", "beach" in info.parameters)
            val rows = com.abrah.nightmare.ui.infoText(vm.detailsOf(item, leaving = true))
            assertFalse("the share's message: $rows", "beach" in rows)
            val here = com.abrah.nightmare.canvas.ResultsStore(java.io.File(app.filesDir, "results")).flow(item.id)!!.workflow.graph
            assertEquals("on this phone the result still knows its picture", address, here.byId.getValue(photo).params["uri"])
            // ⭐ Music's Cover, a row of a song's Info.
            val song = kept(
                ran.copy(
                    graph = Graph(
                        ran.graph.nodes.map {
                            if (it.id == gen) it.copy(type = MusicNode.name, params = mapOf(MusicNode.MODEL to MusicNode.YUE, MusicNode.COVER to address))
                            else it
                        },
                    ),
                ),
            )
            assertFalse("a song's message", "beach" in com.abrah.nightmare.ui.infoText(vm.detailsOf(song, leaving = true)))
            assertFalse("Info on this phone shows a file name, never an address", address in com.abrah.nightmare.ui.infoText(vm.detailsOf(song)))
            val songInfo = vm.resultPngInfo(song.id, always = true)!!
            assertFalse("a song's text", "beach" in songInfo.parameters || "beach" in songInfo.json)
        } finally { vm.viewModelScope.cancel() }
    }

    /** ⭐ Security review 0c-3: a flow somebody else wrote could name a file inside this app, and it opened with it. */
    @Test
    fun anImportedFlowOpensWithoutTheFileAddressesItCarries() {
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        val inside = "file:///data/user/0/com.abrah.nightmare/files/results/x.png"
        val sampler = NODE_TYPES.keys.first { it in IMAGE_SAMPLER_TYPES }
        val json = Workflow(
            Graph(listOf(
                Node("photo", LoadImageNode.name, params = mapOf("uri" to inside)),
                Node("gen", sampler, params = mapOf("steps" to "9", SdSampler.CONTROL_IMAGE to inside)),
            )),
            emptyMap(),
        ).toJson(NODE_TYPES)
        assertTrue("the file names it", "results" in json)
        val vm = HarnessViewModel(app)
        try {
            val uri = android.net.Uri.parse("content://flows/theirs.json")
            shadowOf(app.contentResolver).registerInputStreamSupplier(uri) { json.byteInputStream() }
            vm.importWorkflow(uri)
            val until = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
            while (vm.canvas.workflow.graph.byId["photo"] == null && vm.workflowError == null && System.nanoTime() < until) {
                shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(10)
            }
            val g = vm.canvas.workflow.graph
            assertEquals("no error", null, vm.workflowError)
            assertEquals("the picture node opens empty", "", g.byId.getValue("photo").params["uri"])
            assertEquals("", g.byId.getValue("gen").params[SdSampler.CONTROL_IMAGE])
            assertEquals("everything else comes along", "9", g.byId.getValue("gen").params["steps"])
            val store = com.abrah.nightmare.canvas.WorkflowStore(java.io.File(app.filesDir, "workflows"))
            val saved = store.saved().single().name
            assertFalse("nor the copy it saved", "results" in store.load(saved)!!.workflow.toJson(NODE_TYPES))
        } finally {
            vm.viewModelScope.cancel()
        }
    }
}
