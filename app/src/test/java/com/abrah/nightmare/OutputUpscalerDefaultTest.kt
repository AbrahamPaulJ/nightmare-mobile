package com.abrah.nightmare

import android.graphics.Bitmap
import android.os.Looper
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.canvas.RECIPES
import java.io.File
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode

/**
 * ⭐ Review round four: the Output's upscaler default follows what is installed, as the Upscale node's does. It was read
 * once, when the app started. Someone with no upscaler who then downloaded only Realistic 4x and switched Upscale on
 * was shown Anime 4x on the Output's sheet and asked to download it, until the app was restarted.
 * ⚠⚠ A default that moves is the NEXT Run's: a picture that is there keeps the upscaler that enlarged it.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OutputUpscalerDefaultTest {

    private val ctx = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val realistic = "upscaler_realistic"
    private val anime = "upscaler_anime"

    /** ⚠ Named, not the test host's: with no Snapdragon another upscaler stands behind each button. */
    @Before
    fun aSnapdragon() {
        DeviceProbe.measuredForTest(DeviceProbe.Caps(arch = 79, vtcmMb = 8, measured = true, soc = "SM8750"))
    }

    @After
    fun tearDown() {
        DeviceProbe.measuredForTest(null)
        BackendProcess.modelsDir(ctx).deleteRecursively()
        File(ctx.cacheDir, "looks").deleteRecursively()
        UpscalerCatalog.refresh(ctx)
    }

    private fun install(id: String) {
        File(BackendProcess.modelsDir(ctx), id).apply { mkdirs() }.resolve("upscaler.bin").writeBytes(ByteArray(16) { 1 })
        UpscalerCatalog.refresh(ctx)
    }

    private fun defaultOf(type: NodeType) = type.widgets.first { it.name == MediaOutputNode.UPSCALER }.default

    @Test
    fun anUpscalerDownloadedWhileTheAppIsOpenBecomesTheOutputsDefault() {
        UpscalerCatalog.refresh(ctx)
        // Nothing installed when the node types load: the first button, so a Run can name the download.
        assertEquals(anime, defaultOf(MediaOutputNode))

        // Realistic 4x alone is downloaded, with the app still open.
        install(realistic)
        assertEquals("the Upscale node follows", realistic, defaultOf(UpscaleNode))
        assertEquals("and so does the Output", realistic, defaultOf(MediaOutputNode))

        // What a Run reads for an Output that names no upscaler, which is every Output a flow starts with.
        val out = Node("out", MediaOutputNode.name, mapOf(MediaOutputNode.UPSCALE to "true"))
        assertEquals(realistic, MediaOutputNode.effectiveParams(out)[MediaOutputNode.UPSCALER])
    }

    /** ⭐ A flow as it ran names the upscaler it ran with, where an Output that enlarges names none. */
    @Test
    fun aRunsFlowNamesTheUpscalerItRanWith() {
        val on = mapOf(MediaOutputNode.UPSCALE to "true")
        val flow = Graph(listOf(
            Node("none", MediaOutputNode.name, on),
            Node("named", MediaOutputNode.name, on + (MediaOutputNode.UPSCALER to "upscaler_remacri")),
            Node("off", MediaOutputNode.name),
        ))
        val ran = MediaOutputNode.nameUpscaler(flow, realistic)
        assertEquals(realistic, ran.byId.getValue("none").params[MediaOutputNode.UPSCALER])
        assertEquals("upscaler_remacri", ran.byId.getValue("named").params[MediaOutputNode.UPSCALER])
        assertNull("it enlarges nothing", ran.byId.getValue("off").params[MediaOutputNode.UPSCALER])
        assertSame("nothing left to name", ran, MediaOutputNode.nameUpscaler(ran, anime))
    }

    // ---- a picture on the Output when another upscaler lands ----------------------------------------

    /** ⚠ No flat colour: a colour step has to change the pixels, or the look has the id of the one before it. */
    private fun picture(size: Int, red: Int) = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).also { b ->
        for (x in 0 until size) for (y in 0 until size) b.setPixel(x, y, android.graphics.Color.rgb(red + x / 4, 80 + y / 4, 100))
    }

    private fun until(what: String, ok: () -> Boolean) {
        repeat(400) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(50)); if (ok()) return; Thread.sleep(10) }
        throw AssertionError("never: $what")
    }

    /** ⚠ "Nothing happened" is asked after the time a look and its write to Results take. */
    private fun settle() = repeat(20) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(200)); Thread.sleep(10) }

    /** What [HarnessViewModel.installUpscaler] ends in, once the file is here. */
    private fun land(vm: HarnessViewModel, id: String) {
        install(id)
        vm.refreshUpscalers()
        vm.postLooks.syncAll()
    }

    /**
     * Text to image with only Realistic 4x here, and the picture a Run made on its Output, enlarged by the Run itself when
     * [upscaled]. ⚠ What each upscaler makes of the picture lies ready in the looks' cache, Anime's a little smaller: nothing
     * asks the backend, and an enlargement by the wrong one is seen by its size.
     */
    private fun afterARun(upscaled: Boolean, body: (vm: HarnessViewModel, out: String) -> Unit) {
        install(realistic)
        val vm = HarnessViewModel(ctx)
        try {
            vm.openRecipe(RECIPES.first { it.id == "txt2img" })
            val g = vm.canvas.workflow.graph
            val sampler = g.nodes.first { it.type in IMAGE_SAMPLER_TYPES }.id
            val out = g.nodes.first { it.type == MediaOutputNode.name }.id
            vm.updateCanvas(vm.canvas.setParam(out, MediaOutputNode.UPSCALE, "$upscaled"))
            val made = vm.ops.images.put(picture(32, 90))
            LookCache(File(ctx.cacheDir, "looks")).run {
                put("up_${made}_${realistic}_4", picture(128, 120))
                put("up_${made}_${anime}_4", picture(120, 150))
            }
            val side = if (upscaled) 128 else 32
            val shown = if (upscaled) vm.ops.images.put(picture(128, 120)) else made
            val values = mapOf<String, Value>(sampler to Value.Image(made, 32, 32), out to Value.Image(shown, side, side))
            // The flow as [HarnessViewModel.runCanvas] takes it, and its picture on the canvas and in Results.
            val ran = vm.canvas.workflow.let { it.copy(graph = MediaOutputNode.nameUpscaler(it.graph)) }
            vm.landBatchRun(GraphRun(emptyList(), values, 25_100))
            vm.keepLanded(values, ran)
            until("kept") { vm.kept.any { it.imageId == shown } }
            body(vm, out)
        } finally {
            vm.viewModelScope.cancel()
        }
    }

    /**
     * ⚠⚠ A Run stopped in its enlargement leaves the picture as it was drawn, with Upscale still on for the next Run. An upscaler
     * installed later started that very enlargement again, unasked. One that FAILED for want of its upscaler is made when it lands.
     */
    @Test
    fun aStoppedEnlargementDoesNotStartAgainWhenAnUpscalerIsInstalled() {
        for (stopped in listOf(true, false)) afterARun(upscaled = false) { vm, out ->
            vm.updateCanvas(vm.canvas.copy(workflow = vm.canvas.workflow.copy(graph = vm.canvas.workflow.graph.withParams(out, mapOf(MediaOutputNode.UPSCALE to "true")))))
            settle() // what the switch itself starts, on the picture before
            val sampler = vm.canvas.workflow.graph.byId.getValue(out).inputs.getValue("media").node
            val made = vm.ops.images.put(picture(33, if (stopped) 60 else 70))
            LookCache(File(ctx.cacheDir, "looks")).run {
                put("up_${made}_${realistic}_4", picture(132, 120)); put("up_${made}_${anime}_4", picture(121, 150))
            }
            val ran = vm.canvas.workflow.let { it.copy(graph = MediaOutputNode.nameUpscaler(it.graph)) }
            vm.keepLanded(emptyMap(), ran, made = mapOf(sampler to Value.Image(made, 33, 33)), stopped = stopped)
            settle()
            assertEquals("as it was drawn", made, vm.canvas.previews[out]?.first)
            land(vm, anime)
            if (stopped) { settle(); assertEquals("still", made, vm.canvas.previews[out]?.first) }
            else until("enlarged") { vm.canvas.previews[out]?.first != made }
        }
    }

    /**
     * ⚠⚠ Only Realistic here, Upscale switched on after the Run, then Anime downloaded for something else: the default moved,
     * so the picture was enlarged a second time with Anime, unasked, and its item in Results became that one.
     */
    @Test
    fun aPictureAlreadyEnlargedStaysWhenAnotherUpscalerIsInstalled() = afterARun(upscaled = false) { vm, out ->
        fun looks() = vm.postLooks.of(out)!!
        vm.updateCanvas(vm.canvas.setParam(out, MediaOutputNode.UPSCALE, "true"))
        until("enlarged") { looks().items.size == 2 }
        val big = vm.canvas.previews[out]!!.first
        assertEquals("by Realistic", 128, looks().current.width)
        until("written") { vm.kept.singleOrNull()?.imageId == big }
        val asked = vm.postLooks.asked[out]

        land(vm, anime)
        assertEquals("the control: the default moved", anime, UpscalerChoice.nodeDefault())
        assertEquals("the install asks for nothing here", asked, vm.postLooks.asked[out])
        settle()
        assertEquals("nothing was enlarged again", 2, looks().items.size)
        assertEquals(big, vm.canvas.previews[out]!!.first)
        assertEquals("its item in Results is untouched", listOf(big), vm.kept.map { it.imageId })

        // A colour tried on it now is a colour on that same enlargement.
        vm.updateCanvas(vm.canvas.setParam(out, MediaOutputNode.AUTO_COLOR, "true"))
        until("coloured") { looks().items.size == 3 }
        assertEquals("still Realistic's", 128, looks().current.width)

        // ⭐ The next Run takes the new one; on this picture it is named for nothing until that is asked for.
        assertEquals(anime, MediaOutputNode.nameUpscaler(vm.canvas.workflow.graph).byId.getValue(out).params[MediaOutputNode.UPSCALER])
        vm.updateCanvas(vm.canvas.withUpscaler(anime))
        settle()
        assertEquals("only named", 128, looks().current.width)
        vm.postLooks.enlarge(out)
        until("enlarged by the one named") { looks().current.width == 120 }
    }

    /** ⭐ While an Output enlarges its picture, Results knows an upscaler is at work: its button was not dimmed, and refused after the choice. */
    @Test
    fun resultsKnowsOfAnOutputsOwnEnlargement() = afterARun(upscaled = false) { vm, out ->
        var opening = false
        vm.enlargeOpens = { opening = true; kotlinx.coroutines.awaitCancellation() }
        assertNull(vm.upscalerBusy)
        // ⚠ 2x: nothing lies ready in the cache for it.
        vm.updateCanvas(vm.canvas.copy(workflow = vm.canvas.workflow.copy(
            graph = vm.canvas.workflow.graph.withParams(out, mapOf(MediaOutputNode.UPSCALE to "true", MediaOutputNode.SCALE to "2x")),
        )))
        until("at work") { opening }
        assertEquals(UpscalerCatalog.byId(realistic)!!.label, vm.upscalerBusy)
        assertNull("Results' own notice is not up", vm.upscalingResult)
        vm.cancelRun()
        until("stopped") { !vm.busy }
        assertNull(vm.upscalerBusy)
    }

    /** ⚠ The same for a picture its RUN enlarged: Info named the upscaler installed after it, and a colour enlarged it with that one. */
    @Test
    fun aPictureItsRunEnlargedGoesOnNamingItsUpscaler() = afterARun(upscaled = true) { vm, out ->
        val its = UpscalerChoice.infoName(ctx, realistic, realistic)
        val shown = vm.canvas.previews[out]!!.first
        assertNull("the canvas itself names none", vm.canvas.workflow.graph.byId.getValue(out).params[MediaOutputNode.UPSCALER])
        assertEquals(its, vm.detailsOfNode(out).toMap()["Upscaler"])

        land(vm, anime); settle()
        assertEquals(shown, vm.canvas.previews[out]!!.first)
        assertEquals("Info on the canvas", its, vm.detailsOfNode(out).toMap()["Upscaler"])

        vm.updateCanvas(vm.canvas.setParam(out, MediaOutputNode.AUTO_COLOR, "true"))
        until("coloured") { vm.postLooks.of(out)!!.items.size == 3 }
        assertEquals("still Realistic's", 128, vm.postLooks.of(out)!!.current.width)
        until("written") { vm.kept.singleOrNull()?.imageId == vm.canvas.previews[out]!!.first }
        assertEquals("Info in Results", its, vm.detailsOf(vm.kept.single()).toMap()["Upscaler"])
    }

    /**
     * ⚠ The built-in shares its button's id: Remacri chosen behind Realistic after the enlargement, then the built-in deleted. The
     * picture stays the built-in's, under a new colour too, and Info says so. ⚠ Nothing of Remacri's is in the cache: an
     * enlargement by it would ask the backend and fail.
     */
    @Test
    fun aPictureStaysItsBuiltInUpscalersWhenItsButtonGetsAnother() = afterARun(upscaled = false) { vm, out ->
        val remacri = "upscaler_remacri"
        val its = UpscalerChoice.infoName(ctx, realistic, realistic)
        fun looks() = vm.postLooks.of(out)!!
        try {
            vm.updateCanvas(vm.canvas.setParam(out, MediaOutputNode.UPSCALE, "true"))
            until("enlarged") { looks().items.size == 2 }
            File(BackendProcess.modelsDir(ctx), remacri).apply { mkdirs() }.resolve("upscaler.pth").writeBytes(ByteArray(16) { 1 })
            UpscalerCatalog.refresh(ctx)
            vm.chooseUpscaler(UpscaleSlot.REALISTIC, remacri)
            assertEquals("the control: another model behind the button", remacri, UpscalerChoice.resolve(ctx, realistic)?.id)
            settle()
            assertEquals(2, looks().items.size)
            vm.updateCanvas(vm.canvas.setParam(out, MediaOutputNode.AUTO_COLOR, "true"))
            until("coloured") { looks().items.size == 3 }
            assertEquals(128, looks().current.width)
            until("written") { vm.kept.singleOrNull()?.imageId == vm.canvas.previews[out]!!.first }
            assertEquals(its, vm.detailsOf(vm.kept.single()).toMap()["Upscaler"])

            File(BackendProcess.modelsDir(ctx), realistic).deleteRecursively()
            vm.refreshUpscalers()
            vm.updateCanvas(vm.canvas.setParams(out, mapOf(MediaOutputNode.ADJUST to "true", MediaOutputNode.WARMTH to "0.3")))
            until("coloured without it") { looks().items.size == 4 }
            assertEquals(128, looks().current.width)
        } finally {
            Prefs.setUpscalerFor(ctx, UpscaleSlot.REALISTIC, realistic)
        }
    }

    /**
     * ⚠⚠ Info on the canvas named the upscaler that stands behind the button today: one chosen in Settings after the Run was said to
     * have made the picture. The same for a picture kept by hand after that, and for a colour tried on it.
     */
    @Test
    fun infoNamesTheUpscalerThatMadeThePictureNotTheOneBehindItsButtonNow() {
        val remacri = "upscaler_remacri"
        val its = UpscalerChoice.infoName(ctx, realistic, realistic)
        val other = UpscalerChoice.infoName(ctx, remacri, remacri)
        try {
            afterARun(upscaled = true) { vm, out ->
                fun info() = vm.detailsOfNode(out).toMap()["Upscaler"]
                val shown = vm.canvas.previews[out]!!.first
                assertEquals(its, info())
                File(BackendProcess.modelsDir(ctx), remacri).apply { mkdirs() }.resolve("upscaler.pth").writeBytes(ByteArray(16) { 1 })
                UpscalerCatalog.refresh(ctx)
                vm.chooseUpscaler(UpscaleSlot.REALISTIC, remacri)
                assertEquals("the control: another model behind the button", remacri, UpscalerChoice.resolve(ctx, realistic)?.id)
                settle()
                assertEquals("nothing was enlarged again", shown, vm.canvas.previews[out]!!.first)
                assertEquals("Info on the canvas", its, info())

                // Kept by hand now, with its autosaved item gone.
                vm.kept.forEach { vm.deleteResult(it.id) }
                until("dropped") { vm.kept.isEmpty() }
                vm.keepResult(shown)
                until("kept by hand") { vm.kept.size == 1 }
                assertEquals("Info in Results", its, vm.detailsOf(vm.kept.single()).toMap()["Upscaler"])

                vm.updateCanvas(vm.canvas.setParam(out, MediaOutputNode.AUTO_COLOR, "true"))
                until("coloured") { vm.postLooks.of(out)!!.items.size == 3 }
                assertEquals("on the same enlargement", 128, vm.postLooks.of(out)!!.current.width)
                assertEquals("Info under a colour", its, info())

                // The control: a picture made with the other one from here on says so.
                val sampler = vm.canvas.workflow.graph.byId.getValue(out).inputs.getValue("media").node
                val made = vm.ops.images.put(picture(34, 40))
                val next = vm.ops.images.put(picture(136, 40))
                val values = mapOf<String, Value>(sampler to Value.Image(made, 34, 34), out to Value.Image(next, 136, 136))
                vm.landBatchRun(GraphRun(emptyList(), values, 25_100))
                vm.keepLanded(values, vm.canvas.workflow.let { it.copy(graph = MediaOutputNode.nameUpscaler(it.graph, realistic)) })
                assertEquals("the next Run's", other, info())
            }
        } finally {
            Prefs.setUpscalerFor(ctx, UpscaleSlot.REALISTIC, realistic)
        }
    }

    /** ⚠ Another upscaler chosen after a Run enlarged the picture, then "Upscale now": the enlargement there was taken for the new one's, and nothing happened. */
    @Test
    fun upscaleNowTakesTheUpscalerChosenAfterTheRun() {
        val remacri = "upscaler_remacri"
        try {
            afterARun(upscaled = true) { vm, out ->
                File(BackendProcess.modelsDir(ctx), remacri).apply { mkdirs() }.resolve("upscaler.pth").writeBytes(ByteArray(16) { 1 })
                UpscalerCatalog.refresh(ctx)
                val drawn = vm.postLooks.of(out)!!.original.imageId
                val shown = vm.canvas.previews[out]!!.first
                LookCache(File(ctx.cacheDir, "looks")).put("up_${drawn}_${remacri}_4", picture(124, 30))
                vm.chooseUpscaler(UpscaleSlot.REALISTIC, remacri)
                settle()
                assertEquals("choosing it enlarges nothing", shown, vm.canvas.previews[out]!!.first)
                vm.postLooks.enlarge(out)
                until("enlarged by the one chosen") { vm.postLooks.of(out)!!.current.width == 124 }
                assertEquals(UpscalerChoice.infoName(ctx, remacri, remacri), vm.detailsOfNode(out).toMap()["Upscaler"])
            }
        } finally {
            Prefs.setUpscalerFor(ctx, UpscaleSlot.REALISTIC, realistic)
        }
    }

    /** ⚠ After a restart no Run is remembered: the picture's item in Results says which upscaler made it, and without one only the button is named. */
    @Test
    fun aPictureFromBeforeARestartAsksItsItemForItsUpscaler() {
        val remacri = "upscaler_remacri"
        val its = UpscalerChoice.infoName(ctx, realistic, realistic)
        try {
            afterARun(upscaled = true) { vm, out ->
                val before = vm.canvas
                File(BackendProcess.modelsDir(ctx), remacri).apply { mkdirs() }.resolve("upscaler.pth").writeBytes(ByteArray(16) { 1 })
                UpscalerCatalog.refresh(ctx)
                Prefs.setUpscalerFor(ctx, UpscaleSlot.REALISTIC, remacri)
                val again = HarnessViewModel(ctx)
                try {
                    again.refreshResults()
                    until("Results read") { again.kept.isNotEmpty() }
                    again.updateCanvas(before.copy(workflow = before.workflow.copy(graph = MediaOutputNode.nameUpscaler(before.workflow.graph, realistic))))
                    // ⚠ [HarnessViewModel.updateCanvas] takes no picture from outside: it lands as a Run's does, and no flow is remembered for it.
                    val shown = before.previews.getValue(out).first
                    again.landBatchRun(GraphRun(emptyList(), mapOf(out to Value.Image(shown, 128, 128)), 0))
                    assertEquals("the control: the picture is there", shown, again.canvas.previews[out]?.first)
                    assertEquals(its, again.detailsOfNode(out).toMap()["Upscaler"])
                    again.kept.forEach { again.deleteResult(it.id) }
                    until("dropped") { again.kept.isEmpty() }
                    assertEquals(UpscalerChoice.infoName(ctx, realistic, null), again.detailsOfNode(out).toMap()["Upscaler"])
                } finally {
                    again.viewModelScope.cancel()
                }
            }
        } finally {
            Prefs.setUpscalerFor(ctx, UpscaleSlot.REALISTIC, realistic)
        }
    }
}
