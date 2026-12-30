package com.abrah.nightmare.canvas

import android.graphics.Bitmap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import com.abrah.nightmare.FastIdle
import com.abrah.nightmare.Graph
import com.abrah.nightmare.Look
import com.abrah.nightmare.Looks
import com.abrah.nightmare.MediaOutputNode
import com.abrah.nightmare.NODE_TYPES
import com.abrah.nightmare.Node
import com.abrah.nightmare.PostLooks
import com.abrah.nightmare.Source
import com.abrah.nightmare.goldenPath
import com.abrah.nightmare.showing
import com.abrah.nightmare.ui.NightmareTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.job
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** ⭐ The edges of the fullscreen viewer step through an Output's looks, as the arrows under its frame do (Abraham, 2026-12-28; 1.6.491 closed instead). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h780dp-xhdpi")
class ViewerLooksTest {
    @get:Rule(order = FastIdle.OUTER)
    val fastIdle = FastIdle()

    @get:Rule val rule = createComposeRule()

    private val scope = CoroutineScope(Dispatchers.Unconfined + Job())
    @After fun stop() = scope.cancel()

    private fun picture(px: Int, color: Int) = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888).also { it.eraseColor(color) }

    private val said = mutableListOf<String>()

    private inner class Phone : PostLooks.Host {
        override var canvas by mutableStateOf(
            CanvasState(
                Workflow(
                    Graph(listOf(Node("s", "sd15.sample"), Node("out", MediaOutputNode.name, inputs = mapOf("media" to Source("s", "image"))))),
                    mapOf("s" to Pt(40f, 240f), "out" to Pt(400f, 240f)),
                ),
                framePending = false, rendered = mapOf("s" to "base"), previews = mapOf("out" to ("base" to 1f)),
            ),
        )
        override val types = NODE_TYPES
        override val busy = false
        val disk = hashMapOf("base" to picture(64, android.graphics.Color.rgb(40, 90, 200)))
        /** ⚠ As on the phone, a look that is not shown leaves memory (all but the original). */
        val memory = HashMap(disk)
        var gate: CompletableDeferred<Unit>? = null
        override fun model(upscaler: String) = upscaler
        override fun ready(params: Map<String, String>, original: com.abrah.nightmare.Look) = true
        override fun ranWith(imageId: String, nodeId: String): Map<String, String>? = null
        override fun show(nodeId: String, looks: Looks) {
            canvas = canvas.showing(nodeId, looks)
            memory.keys.retainAll(setOf("base", looks.current.imageId))
        }
        override fun setSettings(nodeId: String, params: Map<String, String>) { canvas = canvas.setParams(nodeId, params) }
        override suspend fun image(id: String): Bitmap? = disk[id]?.also { memory[id] = it }
        override suspend fun store(bitmap: Bitmap, looks: Looks) = "look${disk.size}".also { disk[it] = bitmap; memory[it] = bitmap }
        override suspend fun upscale(src: Bitmap, original: Look, params: Map<String, String>): Bitmap {
            gate?.await()
            return picture(src.width * (if (params[MediaOutputNode.SCALE] == "4") 4 else 2), android.graphics.Color.rgb(40, 160, 90))
        }
        override fun failed(why: Throwable) { if (why !is PostLooks.Failed) throw why }
    }

    private val phone = Phone()
    private val post = PostLooks(scope, phone)

    private fun upscaled(scale: String) = rule.runOnUiThread {
        phone.canvas = phone.canvas.setParams("out", mapOf(MediaOutputNode.UPSCALE to "true", MediaOutputNode.SCALE to scale))
        post.enlarge("out")
    }

    /**
     * ⚠ And the job that made it is OVER. The app does all of this on one thread; here a look lands on a worker thread, and its
     * list is there a moment before its picture: a viewer opened in between was closed again by the canvas that thread wrote.
     */
    private fun looks(n: Int) = rule.waitUntil(5_000) { scope.coroutineContext.job.children.none() && post.of("out")?.items?.size == n }

    private fun open() {
        phone.canvas = phone.canvas.copy(viewing = phone.canvas.previews.getValue("out").first, viewingNode = "out")
        rule.setContent {
            NightmareTheme(darkTheme = true) {
                CanvasScreen(
                    // ⚠ Fixed: the bar behind the viewer shows it faintly, and every release changed both pictures.
                    state = phone.canvas, types = NODE_TYPES, status = emptyMap(), busy = false, image = null,
                    imageFor = { phone.memory[it]?.asImageBitmap() }, onGesture = {}, onRun = {}, onBack = {},
                    onEdit = { f -> phone.canvas = f(phone.canvas) }, postLooks = post, onUpscaleNode = {}, onDisabledAction = { said += it },
                )
            }
        }
        rule.waitForIdle()
    }

    private fun tap(x: Float) {
        rule.onRoot().performTouchInput { click(Offset(width * x, height * 0.45f)) }
        // ⚠ Past the wait for a second tap: only then would a tap close.
        rule.mainClock.advanceTimeBy(600)
        rule.waitForIdle()
    }

    /** The viewer holds look [at], and so does the frame it goes back to. */
    private fun on(at: Int, px: Int) {
        val l = post.of("out")!!
        assertEquals("the look", at, l.at)
        assertEquals("the viewer", l.current.imageId, phone.canvas.viewing)
        assertEquals("the frame", l.current.imageId, phone.canvas.previews["out"]?.first)
        assertEquals("the size", 1, rule.onAllNodes(hasText("${px}x$px"), useUnmergedTree = true).fetchSemanticsNodes().size)
    }

    @Test
    fun theEdgesStepThroughTheLooksAndNeverClose() {
        upscaled("2"); looks(2)
        upscaled("4"); looks(3)
        open()
        on(2, 256)
        shot("viewer_looks_last")
        tap(0.06f); on(1, 128)
        tap(0.06f); on(0, 64)
        shot("viewer_looks_first")
        tap(0.06f); on(0, 64) // the first look: nothing, and still open
        tap(0.94f); on(1, 128)
        tap(0.94f); on(2, 256)
        tap(0.94f); on(2, 256)
        tap(0.5f)
        assertNull("the middle closes", phone.canvas.viewing)
        assertEquals("the look stays in the frame", 2, post.of("out")!!.at)
    }

    /** ⚠ A step stops an enlargement, so the edges rest with the arrows; the look that lands is the one the viewer shows. */
    @Test
    fun anEdgeTapDoesNotStopAnEnlargement() {
        upscaled("2"); looks(2)
        open()
        phone.gate = CompletableDeferred()
        upscaled("4")
        rule.waitForIdle()
        tap(0.06f)
        on(1, 128)
        assertEquals("out", post.upscalingNode)
        rule.runOnUiThread { phone.gate!!.complete(Unit) }
        looks(3)
        rule.waitForIdle()
        on(2, 256)
    }

    /**
     * What is kept round the picture: its place on the screen follows from it ([ViewerBands.room]). ⚠ The strip's height and top, not its
     * width: sideways it is empty while the enlargement runs, and an empty one is 0 wide.
     */
    private fun place(): List<Float> = listOf("viewer-bottom", "viewer-actions").flatMap { tag ->
        rule.onAllNodes(androidx.compose.ui.test.hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().flatMap { n ->
            assertTrue("$tag has room", n.size.height > 0)
            listOf(n.positionInRoot.y, n.size.height.toFloat()) + if (tag == "viewer-actions") listOf(n.positionInRoot.x, n.size.width.toFloat()) else emptyList()
        }
    }.also { assertTrue("something was measured", it.isNotEmpty()) }
    private fun text(id: Int) = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().getString(id)

    /** ⭐ Opened while it is being enlarged (Abraham, 2026-12-31): it stays open and in its place, and the enlarged one comes in by itself. */
    @Test
    fun openedDuringTheUpscaleTheEnlargedPictureComesIn() {
        phone.gate = CompletableDeferred()
        upscaled("4")
        open()
        val was = place()
        for (name in listOf(com.abrah.nightmare.R.string.picture_cd_clear_picture, com.abrah.nightmare.R.string.results_cd_upscale_picture))
            rule.onNode(androidx.compose.ui.test.hasContentDescription(text(name))).assertDoesNotExist()
        val refused = rule.onAllNodes(androidx.compose.ui.test.hasContentDescription(text(com.abrah.nightmare.R.string.run_already_running)))
        for (i in 0..1) refused[i].performClick()
        assertEquals("the bin and Upscale say why", List(2) { text(com.abrah.nightmare.R.string.run_already_running) }, said)
        rule.runOnUiThread { phone.gate!!.complete(Unit) }
        looks(2)
        rule.waitForIdle()
        on(1, 256)
        assertEquals(was, place())
    }

    /** ⚠ …and when it fails or is stopped, the picture that was there stays, open and in its place. */
    @Test
    fun anUpscaleThatEndsWithoutAPictureLeavesTheViewerAlone() {
        for (why in listOf(PostLooks.Failed("no memory"), PostLooks.Cancelled())) {
            phone.gate = CompletableDeferred()
            upscaled("4")
            if (phone.canvas.viewing == null) open()
            val was = place()
            rule.runOnUiThread { phone.gate!!.completeExceptionally(why) }
            rule.waitUntil(5_000) { scope.coroutineContext.job.children.none() }
            rule.waitForIdle()
            assertNull(post.upscalingNode)
            assertEquals("base", phone.canvas.viewing)
            assertEquals(was, place())
        }
    }

    /** ⭐ …and with the phone on its side, where the strip stands between the two columns: its place tells their widths too. */
    @Test @Config(qualifiers = "w891dp-h411dp-land-xhdpi")
    fun openedDuringTheUpscaleSideways() = openedDuringTheUpscaleTheEnlargedPictureComesIn()

    @Test @Config(qualifiers = "w891dp-h411dp-land-xhdpi")
    fun anUpscaleThatEndsWithoutAPictureSideways() = anUpscaleThatEndsWithoutAPictureLeavesTheViewerAlone()

    /** ⭐ The save icon works on the page too while the picture is being enlarged, on the picture that is there; the rest of its row waits. */
    @Test
    fun theSaveIconOnThePageWorksDuringTheUpscale() {
        val kept = androidx.compose.runtime.mutableStateListOf<String>()
        var run by mutableStateOf(RunLogState())
        rule.setContent {
            NightmareTheme(darkTheme = true) {
                CanvasScreen(
                    state = phone.canvas, types = NODE_TYPES, status = emptyMap(), busy = run.running, image = null, imageFor = { phone.memory[it]?.asImageBitmap() },
                    onGesture = {}, onRun = {}, onBack = {}, onEdit = { f -> phone.canvas = f(phone.canvas) }, postLooks = post, onUpscaleNode = {},
                    onKeepImage = { kept += it }, isKept = { it in kept }, runLog = run, mainView = com.abrah.nightmare.MainView.NODES, nodesVertical = true,
                )
            }
        }
        rule.waitForIdle()
        fun icon(id: Int) = rule.onAllNodes(androidx.compose.ui.test.hasContentDescription(text(id)))
        val save = com.abrah.nightmare.R.string.picture_cd_keep_picture
        val others = listOf(com.abrah.nightmare.R.string.picture_cd_clear_picture, com.abrah.nightmare.R.string.picture_cd_share_picture, com.abrah.nightmare.R.string.picture_cd_save_picture)
        icon(save)[0].performScrollTo()
        val was = icon(save)[0].fetchSemanticsNode().boundsInRoot
        for (o in others) assertEquals(1, icon(o).fetchSemanticsNodes().size)
        phone.gate = CompletableDeferred()
        rule.runOnUiThread { run = RunLogState(startedAtMs = android.os.SystemClock.elapsedRealtime().coerceAtLeast(1), now = "RealESRGAN") }
        upscaled("4")
        rule.waitForIdle()
        assertEquals("out", post.upscalingNode)
        for (o in others) assertEquals("at rest", 0, icon(o).fetchSemanticsNodes().size)
        assertEquals("nothing moved", was, icon(save)[0].fetchSemanticsNode().boundsInRoot)
        icon(save)[0].performClick()
        rule.waitForIdle()
        assertEquals(listOf("base"), kept.toList())
        assertEquals("its tick, at once", 1, icon(com.abrah.nightmare.R.string.picture_cd_kept).fetchSemanticsNodes().size)
        rule.runOnUiThread { phone.gate!!.complete(Unit); run = RunLogState() }
        looks(2)
        rule.waitForIdle()
        assertEquals("the enlarged one is another picture, not kept yet", 1, icon(save).fetchSemanticsNodes().size)
        assertEquals(listOf("base"), kept.toList())
    }

    /** One picture and nothing tried on it: the whole picture closes, as ever. */
    @Test
    fun withOneLookTheEdgeCloses() {
        open()
        tap(0.06f)
        assertNull(phone.canvas.viewing)
    }

    @OptIn(com.github.takahirom.roborazzi.ExperimentalRoborazziApi::class)
    private fun shot(name: String) = com.github.takahirom.roborazzi.captureScreenRoboImage(goldenPath(this, name))
}
