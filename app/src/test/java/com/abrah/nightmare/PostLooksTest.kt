package com.abrah.nightmare

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.abrah.nightmare.canvas.CanvasState
import com.abrah.nightmare.canvas.Workflow
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.job
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** ⭐ Post-processing on the picture that is there, and the looks tried on it ([PostLooks], the user 2026-12-22). */
@RunWith(RobolectricTestRunner::class)
class PostLooksTest {
    @get:Rule val tmp = TemporaryFolder()

    private val up = MediaOutputNode.UPSCALE
    private val auto = MediaOutputNode.AUTO_COLOR
    private val scope = CoroutineScope(Dispatchers.Unconfined + Job())

    @After fun stop() = scope.cancel()

    private inner class Phone : PostLooks.Host {
        override var canvas = CanvasState(
            Workflow(
                Graph(
                    listOf("a", "b").flatMap { k ->
                        listOf(
                            Node("s$k", "sd15.sample", params = mapOf("seed" to "0")),
                            Node("o$k", MediaOutputNode.name, inputs = mapOf("media" to Source("s$k", "image"))),
                        )
                    },
                ),
                emptyMap(),
            ),
        )
        override val types = NODE_TYPES
        override var busy = false
        /** The model chosen for a button since; a model's own id is itself. */
        val behind = HashMap<String, String>()
        override fun model(upscaler: String) = behind[upscaler] ?: "m_$upscaler"
        val made = mutableListOf<String>()
        var here = true
        val offers = mutableListOf<Map<String, String>>()
        /** Models deleted since. */
        val gone = mutableSetOf<String>()
        override fun ready(params: Map<String, String>, original: Look) =
            !PostSteps.on(params, up) || here && PostSteps.modelOf(PostSteps.upscaleKey(params, ::model).orEmpty()) !in gone
        override fun offer(params: Map<String, String>) { offers += params }
        override fun ranWith(imageId: String, nodeId: String): Map<String, String>? = null
        val pixels = HashMap<String, Bitmap>()
        val failures = mutableListOf<Throwable>()
        val kept = mutableListOf<Pair<String, String>>()
        var upscales = 0
        var gate: CompletableDeferred<Unit>? = null
        var fail: Throwable? = null
        /** What the step after the enlargement ends in. */
        var spoilt: Throwable? = null

        override fun show(nodeId: String, looks: Looks) {
            canvas = canvas.copy(previews = canvas.previews + (nodeId to (looks.current.imageId to looks.current.aspect)))
        }
        override fun setSettings(nodeId: String, params: Map<String, String>) { canvas = canvas.setParams(nodeId, params) }
        var reading: CompletableDeferred<Unit>? = null
        override suspend fun image(id: String): Bitmap? { reading?.await(); return pixels[id] }
        override suspend fun store(bitmap: Bitmap, looks: Looks): String {
            spoilt?.let { throw it }
            return "img${pixels.size}".also { pixels[it] = bitmap }
        }
        override suspend fun upscale(src: Bitmap, original: Look, params: Map<String, String>): Bitmap {
            upscales++
            made += PostSteps.upscaleKey(params, ::model).orEmpty()
            gate?.await()
            fail?.let { throw it }
            return Bitmap.createBitmap(src.width * 2, src.height * 2, Bitmap.Config.ARGB_8888)
        }
        var took: Long? = null
        override fun upscaleMs(original: Look) = took
        override fun failed(why: Throwable) { failures += why }
        override fun changed(nodeId: String, looks: Looks) { kept += nodeId to looks.current.imageId }

        /** What a Run leaves: the sampler's picture, and the same on its output. */
        fun ran(k: String, id: String) {
            pixels[id] = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
            canvas = canvas.copy(rendered = canvas.rendered + ("s$k" to id), previews = canvas.previews + ("o$k" to (id to 1f)))
        }
        fun shown(k: String) = canvas.previews["o$k"]?.first
        fun param(k: String, p: String) = canvas.workflow.graph.byId.getValue("o$k").params[p]
    }

    private val phone = Phone()
    private val post = PostLooks(scope, phone)

    /** A tap on the page: the param, then what [HarnessViewModel.updateCanvas] does about it. */
    private fun set(k: String, vararg p: Pair<String, String>) {
        val was = PostSteps.read(phone.canvas.workflow.graph.byId.getValue("o$k"))
        phone.canvas = phone.canvas.setParams("o$k", p.toMap())
        post.sync("o$k", was)
    }

    /** The Upscale window's "Upscale now": what it saves, then the asking. */
    private fun now(k: String, vararg p: Pair<String, String>) { set(k, *p, up to "true"); post.enlarge("o$k") }

    /** The colours are worked out off the main thread. */
    /**
     * ⚠ And the job that made it is OVER. The app does all of this on one thread; here a look lands on a worker thread,
     * and a setting changed while it was still landing was written over by it.
     */
    private fun until(what: String, ok: () -> Boolean) {
        repeat(400) { if (scope.coroutineContext.job.children.none() && ok()) return; Thread.sleep(5) }
        throw AssertionError("never: $what. ${post.looks}")
    }

    private fun count(k: String) = post.of("o$k")!!.items.size

    @Test
    fun aSwitchWorksOnThePictureThatIsThere() {
        phone.ran("a", "base")
        val sampler = phone.canvas.workflow.graph.byId["sa"]
        set("a", up to "true")
        until("enlarged") { count("a") == 2 }
        assertEquals(16, post.of("oa")!!.current.width)
        assertEquals("base", post.of("oa")!!.original.imageId)
        // No sampler, no seed, no lock.
        assertEquals(sampler, phone.canvas.workflow.graph.byId["sa"])
        assertEquals("true", phone.param("a", up))
    }

    /** ⭐ The owner, 2026-12-24: an upscale tried on the picture says what it took (its Info's "Time · upscale"). */
    @Test
    fun anUpscaledLookCarriesWhatItsUpscaleTook() {
        phone.took = 8_200
        phone.ran("a", "base")
        set("a", up to "true")
        until("enlarged") { count("a") == 2 }
        assertEquals(8_200L, post.of("oa")!!.current.upscaleMs)
        assertTrue(post.of("oa")!!.current.upscaled)
        assertNull("the original was not enlarged", post.of("oa")!!.original.upscaleMs)
        assertFalse(post.of("oa")!!.original.upscaled)
    }

    /** ⚠ Enlarged, the time not known (from the cache another session made): the look says so, so Info shows no time. */
    @Test
    fun anUpscaledLookWhoseTimeIsNotKnownSaysSo() {
        phone.took = null
        phone.ran("a", "base")
        set("a", up to "true")
        until("enlarged") { count("a") == 2 }
        assertTrue(post.of("oa")!!.current.upscaled)
        assertNull(post.of("oa")!!.current.upscaleMs)
    }

    /** ⭐ The slider's other side: the look before, or the original when that is asked for. The original has none. */
    @Test
    fun theSliderComparesWithTheStepBefore() {
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val seen = HashMap<String, androidx.compose.ui.graphics.ImageBitmap>()
        fun image(id: String) = phone.pixels[id]?.let { b -> seen.getOrPut(id) { b.asImageBitmap() } }
        fun before() = com.abrah.nightmare.canvas.compareFor(phone.canvas, phone.types, "oa", post, ::image)?.before
        phone.ran("a", "base")
        assertNull(before())
        set("a", up to "true"); until("two") { count("a") == 2 }
        val second = phone.shown("a")!!
        assertEquals(image("base"), before())
        set("a", auto to "true"); until("three") { count("a") == 3 }
        assertEquals(image(second), before())
        try {
            Prefs.setCompareOriginal(ctx, true)
            assertEquals(image("base"), before())
        } finally { Prefs.setCompareOriginal(ctx, false) }
        post.back("oa")
        assertEquals(image("base"), before())
    }

    /** ⚠ REG2-1: with a photo in the flow, a Run with a step on lands on a look, and its "Original" is that photo. */
    @Test
    fun onAFlowThatStartsFromAPictureTheOriginalIsThatPicture() {
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val seen = HashMap<String, androidx.compose.ui.graphics.ImageBitmap>()
        fun image(id: String) = phone.pixels[id]?.let { b -> seen.getOrPut(id) { b.asImageBitmap() } }
        fun with() = com.abrah.nightmare.canvas.compareFor(phone.canvas, phone.types, "oa", post, ::image)
        val w = phone.canvas.workflow
        // ⭐ Framed twice as wide as the photo: the render is the photo's part alone, and so is the part it is held against, on every look.
        val zoomed = mapOf("x" to "-0.5", "y" to "0", "w" to "2", "h" to "1", "width" to "512", "height" to "512")
        val whole = com.abrah.nightmare.canvas.CropRect(0f, 0f, 1f, 1f)
        phone.pixels["photo"] = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        phone.canvas = phone.canvas.copy(
            workflow = w.copy(graph = Graph(w.graph.nodes.map { if (it.id == "sa") it.copy(inputs = it.inputs + ("image" to Source("pic", "image")), params = it.params + zoomed) else it } + Node("pic", "core.image"))),
            previews = phone.canvas.previews + ("pic" to ("photo" to 1f)),
        )
        phone.ran("a", "base")
        assertEquals("the render against the photo", image("photo"), with()?.before)
        assertEquals(whole, with()?.rect)
        val sent = with()?.fill
        assertEquals("blur", sent)
        set("a", up to "true"); until("two") { count("a") == 2 }
        assertEquals("the step before, as chosen", image("base"), with()?.before)
        try {
            Prefs.setCompareOriginal(ctx, true)
            assertEquals(image("photo"), with()?.before)
            assertEquals(whole, with()?.rect)
            assertEquals(sent, with()?.fill)
            assertTrue("the menu stays", with()!!.choice)
        } finally { Prefs.setCompareOriginal(ctx, false) }
    }

    /** ⭐ The page goes to the picture for a switch, never for an arrow. */
    @Test
    fun aSwitchAsksForThePictureAnArrowDoesNot() {
        phone.ran("a", "base")
        set("a", auto to "true"); until("two") { count("a") == 2 }
        assertEquals(1, post.asked["oa"])
        post.back("oa"); post.forward("oa")
        assertEquals(1, post.asked["oa"])
        set("a", auto to "false")
        assertEquals("base", phone.shown("a"))
        assertEquals(2, post.asked["oa"])
        assertNull(post.asked["ob"])
    }

    @Test
    fun backAndForwardMoveThePictureAndItsSettingsTogether() {
        phone.ran("a", "base")
        assertEquals(1, count("a"))
        set("a", up to "true"); until("two") { count("a") == 2 }
        set("a", auto to "true"); until("three") { count("a") == 3 }
        val last = phone.shown("a")
        post.back("oa")
        assertEquals("true", phone.param("a", up))
        assertEquals("false", phone.param("a", auto))
        post.back("oa")
        assertEquals("base", phone.shown("a"))
        assertEquals("false", phone.param("a", up))
        assertFalse(post.of("oa")!!.canBack)
        post.back("oa")
        post.forward("oa"); post.forward("oa"); post.forward("oa")
        assertEquals(last, phone.shown("a"))
        assertEquals("true", phone.param("a", auto))
        assertEquals("stepping makes nothing", 3, count("a"))
    }

    private fun line(k: String) = listOf(MediaOutputNode.UPSCALER, MediaOutputNode.SCALE, MediaOutputNode.CREATIVITY).map { phone.param(k, it) }
    private val four = arrayOf(MediaOutputNode.UPSCALER to "kan", MediaOutputNode.SCALE to "4x", MediaOutputNode.CREATIVITY to "8")
    private val two = arrayOf(MediaOutputNode.SCALE to "2x", MediaOutputNode.CREATIVITY to "3")

    /** What a Run with 4x and creativity 8 leaves: the sampler's picture, and that one enlarged on the Output. */
    private fun ranEnlarged(tag: String = "") {
        phone.canvas = phone.canvas.setParams("oa", mapOf(up to "true", *four))
        phone.ran("a", "base$tag")
        phone.pixels["big$tag"] = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
        phone.canvas = phone.canvas.copy(previews = phone.canvas.previews + ("oa" to ("big$tag" to 1f)))
        assertEquals(2, count("a"))
    }

    /** ⚠⚠ Abraham, 2026-12-30: made at 4x, 2x chosen and made, and the line under Upscale said "4x, Creativity 8" again. */
    @Test
    fun theScaleChosenLastStaysWhenTheOriginalIsShown() {
        for (way in listOf("nothing", "switch", "arrows")) {
            ranEnlarged(way)
            now("a", *two); until("2x") { count("a") == 3 }
            assertEquals("landed", listOf("kan", "2x", "3"), line("a"))
            when (way) {
                "switch" -> set("a", up to "false")
                "arrows" -> {
                    post.back("oa")
                    assertEquals("a look says what made it", listOf("kan", "4x", "8"), line("a"))
                    post.back("oa")
                }
            }
            if (way != "nothing") { assertEquals("base$way", phone.shown("a")); assertEquals("false", phone.param("a", up)) }
            assertEquals(way, listOf("kan", "2x", "3"), line("a"))
            assertEquals("nothing made again", 3, count("a"))
            // ⭐ On again it is the 2x that is there already.
            val made = phone.upscales
            if (way != "nothing") { set("a", up to "true"); assertEquals(2, post.of("oa")!!.at) }
            assertEquals(made, phone.upscales)
        }
    }

    @Test
    fun theScaleChosenLastStaysWhenItsEnlargementIsStopped() {
        ranEnlarged()
        set("a", up to "false")
        set("a", *two)
        phone.gate = CompletableDeferred(); phone.fail = PostLooks.Cancelled()
        set("a", up to "true")
        phone.gate!!.complete(Unit)
        until("stopped") { phone.param("a", up) == "false" }
        assertEquals("base", phone.shown("a"))
        assertEquals(listOf("kan", "2x", "3"), line("a"))
        // From the 4x look: that look is shown again, and the choice stays on the node; nothing starts by itself with it.
        set("a", up to "true", *four)
        assertEquals("big", phone.shown("a"))
        phone.gate = CompletableDeferred()
        now("a", *two)
        phone.gate!!.complete(Unit)
        until("stopped again") { post.upscalingNode == null }
        assertEquals("big", phone.shown("a")); assertEquals("true", phone.param("a", up))
        assertEquals(listOf("kan", "2x", "3"), line("a"))
        phone.fail = null; phone.gate = null
        val asked = phone.upscales
        post.syncAll()
        set("a", auto to "true"); until("coloured") { count("a") == 3 }
        assertEquals("unasked", asked, phone.upscales)
        assertEquals(listOf("kan", "2x", "3"), line("a"))
        post.back("oa"); post.back("oa")
        assertEquals(listOf("kan", "2x", "3"), line("a"))
    }

    /** ⭐⭐ Done in the Upscale window saves for the next Run (Abraham, 2026-12-30): nothing that happens next enlarges with it unasked. */
    @Test
    fun aSavedScaleStartsNothingUntilItIsAskedFor() {
        ranEnlarged()
        set("a", *two)
        fun saved() = assertEquals("the next Run's", listOf("kan", "2x", "3"), line("a"))
        assertEquals(0, phone.upscales); assertEquals("big", phone.shown("a")); saved()
        post.syncAll()
        assertEquals("an upscaler installed", 0, phone.upscales)
        // A colour is a colour on the enlargement the picture has.
        set("a", auto to "true"); until("coloured") { count("a") == 3 }
        assertEquals("the Run's own enlargement, not made again", emptyList<String>(), phone.made); saved()
        set("a", auto to "false")
        assertEquals("big", phone.shown("a")); saved()
        // …and one that fails takes only itself back.
        phone.spoilt = PostLooks.Failed("no")
        set("a", MediaOutputNode.ADJUST to "true", MediaOutputNode.WARMTH to "0.3")
        until("failed") { phone.param("a", MediaOutputNode.ADJUST) == "false" }
        saved(); phone.spoilt = null; phone.made.clear()
        assertTrue(post.canEnlarge("oa"))
        now("a"); until("asked for") { count("a") == 4 }
        assertEquals(listOf("m_kan_2"), phone.made)
        now("a"); post.syncAll(); set("a", MediaOutputNode.CREATIVITY to "5")
        assertEquals("once", 1, phone.made.size)
        assertEquals(4, count("a"))
    }

    /** ⚠ The window picks the model behind a button too: the picture keeps the one that enlarged it, also under a new colour. */
    @Test
    fun anotherModelBehindTheButtonIsForTheNextRun() {
        ranEnlarged()
        assertEquals("m_kan_4", post.of("oa")!!.current.signature)
        set("a", MediaOutputNode.SCALE to "4x", MediaOutputNode.CREATIVITY to "7")
        phone.behind["kan"] = "m_new"
        post.syncAll()
        assertEquals(0, phone.upscales)
        set("a", auto to "true"); until("coloured") { count("a") == 3 }
        assertEquals(emptyList<String>(), phone.made)
        assertEquals("m_kan_4|auto", post.of("oa")!!.current.signature)
        assertEquals("the button stays on the node", "kan", phone.param("a", MediaOutputNode.UPSCALER))
        assertEquals("Info names the one that made it", "m_kan",
            post.stamped(phone.canvas.workflow.graph, phone.shown("a")!!).byId.getValue("oa").params[MediaOutputNode.UPSCALER_MODEL])
        assertNull(phone.canvas.workflow.graph.byId.getValue("oa").params[MediaOutputNode.UPSCALER_MODEL])
        now("a"); until("by the new one") { count("a") == 4 }
        assertEquals(listOf("m_new_4"), phone.made)
    }

    /** ⭐ Its upscaler deleted since: a colour goes onto the enlargement there; without its pixels the model behind the button now makes one, and with none the download is offered. */
    @Test
    fun aColourOnAnEnlargementWhoseUpscalerIsGone() {
        ranEnlarged()
        set("a", MediaOutputNode.WARMTH to "0.1")
        phone.gone += "m_kan"
        set("a", auto to "true"); until("coloured") { count("a") == 3 }
        assertEquals(emptyList<String>(), phone.made)
        // A Run that enlarged AND coloured: its enlargement alone was never kept.
        fun ranBoth(tag: String) {
            phone.gone.clear(); phone.behind.clear()
            phone.canvas = phone.canvas.setParams("oa", mapOf(up to "true", auto to "true", *four))
            phone.ran("a", "base$tag")
            phone.pixels["both$tag"] = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
            phone.canvas = phone.canvas.copy(previews = phone.canvas.previews + ("oa" to ("both$tag" to 1f)))
            set("a", MediaOutputNode.WARMTH to "0.2")
            phone.gone += "m_kan"
        }
        ranBoth("1")
        phone.behind["kan"] = "m_new"
        post.syncAll()
        assertEquals("nothing asked for", emptyList<String>(), phone.made)
        set("a", auto to "false"); until("by the one there now") { count("a") == 3 }
        assertEquals(listOf("m_new_4"), phone.made)
        ranBoth("2")
        set("a", auto to "false")
        assertEquals(1, phone.offers.size); assertEquals("both2", phone.shown("a"))
        phone.gone.clear()
        post.syncAll(); until("when it has landed") { count("a") == 3 }
        assertEquals(listOf("m_new_4", "m_kan_4"), phone.made)
    }

    /** ⭐ A Run stopped in its enlargement leaves the switch on over a plain picture: Done there starts nothing either. */
    @Test
    fun aSavedScaleOverAPlainPictureStartsNothing() {
        phone.ran("a", "base")
        phone.canvas = phone.canvas.setParams("oa", mapOf(up to "true", *four))
        set("a", *two)
        set("a", auto to "true"); until("coloured") { count("a") == 2 }
        assertEquals(0, phone.upscales)
        now("a"); until("asked for") { count("a") == 3 }
        assertEquals(listOf("m_kan_2"), phone.made)
    }

    /** ⭐ Asked for while its upscaler is not here: the download is offered, and the picture is enlarged when it has landed. */
    @Test
    fun askedForWithoutItsUpscalerItWaitsForTheDownload() {
        ranEnlarged()
        phone.here = false
        now("a", *two)
        assertEquals(1, phone.offers.size); assertEquals(0, phone.upscales)
        post.syncAll()
        assertEquals("not here yet", 0, phone.upscales)
        assertEquals("offered once", 1, phone.offers.size)
        phone.here = true
        post.syncAll(); until("enlarged") { count("a") == 3 }
        post.syncAll()
        assertEquals(listOf("m_kan_2"), phone.made)
    }

    /** ⚠ No button where it could do nothing: no picture, a Run going, an original that is an enlarged one itself. */
    @Test
    fun upscaleNowIsOnlyThereForAPictureItCanEnlarge() {
        assertFalse(post.canEnlarge("oa"))
        phone.ran("a", "base")
        assertTrue(post.canEnlarge("oa"))
        phone.busy = true
        assertFalse(post.canEnlarge("oa"))
        phone.busy = false
        phone.canvas = phone.canvas.setParams("oa", mapOf(up to "true")).let { it.copy(rendered = emptyMap(), previews = mapOf("oa" to ("old" to 1f))) }
        assertFalse(post.canEnlarge("oa"))
        // ⭐ …and Upscale switched off cannot make it smaller: the page says so.
        set("a", up to "false")
        assertEquals("old", phone.shown("a"))
        assertTrue(post.staysEnlarged("oa"))
        phone.ran("a", "next")
        assertFalse(post.staysEnlarged("oa"))
    }

    /** ⭐ The colours the same: Adjust off, and its sliders stay where the person put them. */
    @Test
    fun theSlidersStayWhenAdjustIsOffAndAnotherPictureTakesNothingOver() {
        phone.ran("a", "base")
        set("a", MediaOutputNode.ADJUST to "true", MediaOutputNode.WARMTH to "0.3"); until("two") { count("a") == 2 }
        set("a", MediaOutputNode.ADJUST to "false")
        assertEquals("base", phone.shown("a"))
        assertEquals("0.3", phone.param("a", MediaOutputNode.WARMTH))
        // ⚠ Chosen on the picture before: a new one begins with what its node says.
        phone.ran("a", "next")
        phone.canvas = phone.canvas.setParams("oa", mapOf(auto to "true", MediaOutputNode.WARMTH to "0.1"))
        post.sync("oa"); until("next") { count("a") == 2 }
        post.back("oa")
        assertEquals("0.1", phone.param("a", MediaOutputNode.WARMTH))
    }

    /** ⚠ An older look read from disk after the bin, or after a Run's new picture, came back onto the node and into Results. */
    @Test
    fun aLookReadBackAfterTheBinDoesNotComeBack() {
        for (then in listOf<String?>(null, "next")) {
            phone.ran("a", "base of $then")
            set("a", auto to "true"); until("two") { count("a") == 2 }
            val kept = phone.kept.size
            val disk = CompletableDeferred<Unit>().also { phone.reading = it }
            post.back("oa")
            phone.canvas = phone.canvas.copy(previews = phone.canvas.previews - "oa")
            then?.let { phone.ran("a", it) }
            disk.complete(Unit); phone.reading = null
            Thread.sleep(50)
            assertEquals(then, phone.shown("a"))
            assertEquals("nothing goes to Results", kept, phone.kept.size)
            phone.canvas = phone.canvas.copy(previews = emptyMap()).setParams("oa", mapOf(auto to "false"))
        }
        // ⚠ The control: with no bin, the look arrives when it has been read.
        phone.ran("a", "last")
        set("a", auto to "true"); until("two") { count("a") == 2 }
        val disk = CompletableDeferred<Unit>().also { phone.reading = it }
        post.back("oa"); disk.complete(Unit); phone.reading = null
        until("back") { phone.shown("a") == "last" }
    }

    @Test
    fun switchingOffShowsTheLookAlreadyMade() {
        phone.ran("a", "base")
        set("a", up to "true"); until("two") { count("a") == 2 }
        set("a", up to "false")
        assertEquals("base", phone.shown("a"))
        set("a", up to "true")
        assertEquals(1, phone.upscales)
        assertEquals(2, count("a"))
    }

    @Test
    fun oneOutputNeverMovesTheOther() {
        phone.ran("a", "base"); phone.ran("b", "other")
        set("a", up to "true"); until("a") { count("a") == 2 }
        set("b", auto to "true"); until("b") { count("b") == 2 }
        val b = phone.shown("b")
        post.back("oa")
        assertEquals("base", phone.shown("a"))
        assertEquals(b, phone.shown("b"))
        assertEquals("true", phone.param("b", auto))
    }

    @Test
    fun cancelledPutsTheSwitchAndThePictureBackAndSaysNothing() {
        phone.ran("a", "base")
        phone.gate = CompletableDeferred(); phone.fail = PostLooks.Cancelled()
        set("a", up to "true")
        assertEquals("oa", post.upscalingNode)
        phone.gate!!.complete(Unit)
        until("back") { phone.param("a", up) == "false" }
        assertEquals("base", phone.shown("a"))
        assertNull(post.upscalingNode)
        assertEquals(1, count("a"))
        assertTrue(phone.failures.isEmpty())
    }

    @Test
    fun aFailureOrNoMemoryPutsItBackAndSaysWhyOnce() {
        phone.ran("a", "base")
        for (why in listOf(PostLooks.Failed("no"), OutOfMemoryError())) {
            phone.failures.clear(); phone.fail = why
            set("a", up to "true")
            until("back") { phone.param("a", up) == "false" }
            assertEquals("base", phone.shown("a"))
            assertEquals(listOf(why), phone.failures)
        }
    }

    @Test
    fun aColourChangedWhileItEnlargesWaitsForThatEnlargement() {
        phone.ran("a", "base")
        phone.gate = CompletableDeferred()
        set("a", up to "true")
        set("a", auto to "true")
        assertEquals(1, phone.upscales)
        phone.gate!!.complete(Unit)
        until("both") { count("a") == 2 }
        assertEquals("true", post.of("oa")!!.current.params[auto])
        assertEquals(1, phone.upscales)
    }

    /**
     * ⚠ An Output that names no upscaler, and another one installed while its picture is being enlarged: that enlargement goes
     * on, and is not made again when it lands. ⭐ A new scale is another enlargement, by the one the page names now.
     */
    @Test
    fun anUpscalerInstalledWhileItEnlargesDoesNotStartItAgain() {
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        fun install(id: String) {
            File(BackendProcess.modelsDir(ctx), id).apply { mkdirs() }.resolve("upscaler.bin").writeBytes(ByteArray(16) { 1 })
            UpscalerCatalog.refresh(ctx)
        }
        fun by() = post.of("oa")!!.current.params[MediaOutputNode.UPSCALER]
        try {
            DeviceProbe.measuredForTest(DeviceProbe.Caps(arch = 79, vtcmMb = 8, measured = true, soc = "SM8750"))
            install("upscaler_realistic")
            phone.ran("a", "base")
            phone.gate = CompletableDeferred()
            set("a", up to "true")
            install("upscaler_anime"); post.syncAll()
            assertEquals("the same enlargement", 1, phone.upscales)
            phone.gate!!.complete(Unit)
            until("enlarged") { count("a") == 2 }
            assertEquals("upscaler_realistic", by())
            post.syncAll()
            assertEquals(1, phone.upscales)
            set("a", MediaOutputNode.SCALE to "2x")
            assertEquals("a scale alone is only saved", 1, phone.upscales)
            post.enlarge("oa"); until("another scale") { count("a") == 3 }
            assertEquals("upscaler_anime", by())
        } finally {
            BackendProcess.modelsDir(ctx).deleteRecursively()
            UpscalerCatalog.refresh(ctx)
            DeviceProbe.measuredForTest(null)
        }
    }

    @Test
    fun switchingOffWhileItEnlargesStopsItAndKeepsThePicture() {
        phone.ran("a", "base")
        phone.gate = CompletableDeferred()
        set("a", up to "true")
        set("a", up to "false")
        assertNull(post.upscalingNode)
        phone.gate!!.complete(Unit)
        assertEquals("base", phone.shown("a"))
        assertEquals("false", phone.param("a", up))
        assertEquals(1, count("a"))
    }

    @Test
    fun aNewPictureStartsItsOwnLooks() {
        phone.ran("a", "base")
        set("a", auto to "true"); until("two") { count("a") == 2 }
        phone.ran("a", "next")
        assertEquals(1, count("a"))
        assertEquals("next", post.of("oa")!!.original.imageId)
    }

    @Test
    fun nothingHappensWhileARunHoldsThePhone() {
        phone.ran("a", "base")
        phone.busy = true
        set("a", auto to "true")
        assertEquals("base", phone.shown("a"))
        assertEquals("the next Run still uses it", "true", phone.param("a", auto))
    }

    @Test
    fun aSliderWithItsSwitchOffIsNoLook() {
        phone.ran("a", "base")
        set("a", MediaOutputNode.WARMTH to "0.3")
        assertEquals(1, count("a"))
        set("a", MediaOutputNode.ADJUST to "true"); until("two") { count("a") == 2 }
    }

    /** ⭐ A picture kept already enlarged, its original gone: a colour is added to it, and it is not enlarged again. */
    @Test
    fun aBakedPictureIsNotEnlargedTwice() {
        phone.pixels["old"] = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        phone.canvas = phone.canvas.setParams("oa", mapOf(up to "true")).let { it.copy(previews = mapOf("oa" to ("old" to 1f))) }
        set("a", auto to "true"); until("two") { count("a") == 2 }
        assertEquals(0, phone.upscales)
        assertEquals(8, post.of("oa")!!.current.width)
    }

    @Test
    fun aPictureTooLargeToEnlargeStillTakesAColour() {
        phone.ran("a", "base")
        phone.canvas = phone.canvas.setParams("oa", mapOf(up to "true"))
        phone.fail = PostLooks.TooLarge("too large")
        set("a", auto to "true"); until("two") { count("a") == 2 }
        assertTrue(phone.failures.isEmpty())
    }

    /** ⭐ From Results the picture stands alone, its own first look: Results keeps no original (the user, 2026-12-22). */
    @Test
    fun aReopenedPictureIsItsOwnFirstLook() {
        phone.ran("a", "kept")
        set("a", auto to "true"); until("two") { count("a") == 2 }
        post.back("oa")
        assertEquals("kept", phone.shown("a"))
    }

    @Test
    fun atMostTwelveAndNeverWithoutTheOriginal() {
        var l = Looks(listOf(Look("base", 1, 1, emptyMap(), "")))
        for (i in 1..30) l = l.added(Look("i$i", 1, 1, emptyMap(), "s$i"))
        assertEquals(Looks.CAP, l.items.size)
        assertEquals("base", l.original.imageId)
        assertEquals("i30", l.current.imageId)
    }

    @Test
    fun theCacheStaysUnderItsSizeAndKeepsWhatItIsToldTo() {
        val dir = File(tmp.root, "looks")
        fun noise(seed: Int) = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).also { b ->
            val r = java.util.Random(seed.toLong()); for (x in 0 until 64) for (y in 0 until 64) b.setPixel(x, y, r.nextInt() or (0xFF shl 24))
        }
        val one = LookCache(dir).run { put("base", noise(0)); file("base").length() }
        val cache = LookCache(dir, one * 3 + one / 2)
        cache.file("base").setLastModified(1)
        for (i in 1..8) { cache.put("l$i", noise(i), setOf("base")); cache.file("l$i").setLastModified(i * 1000L) }
        assertTrue(cache.has("base")); assertTrue(cache.has("l8")); assertFalse(cache.has("l1"))
        assertTrue(dir.listFiles()!!.sumOf { it.length() } <= one * 3 + one / 2)
        assertTrue(dir.listFiles()!!.none { it.name.endsWith(".tmp") })
        assertEquals(64, cache.get("base")!!.width)
    }
}
