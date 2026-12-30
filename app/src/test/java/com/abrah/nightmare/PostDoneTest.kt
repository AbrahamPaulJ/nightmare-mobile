package com.abrah.nightmare

import android.graphics.Bitmap
import android.os.Looper
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.canvas.Result
import com.abrah.nightmare.canvas.ResultNotes
import com.abrah.nightmare.canvas.ResultsStore
import com.abrah.nightmare.canvas.Workflow
import com.abrah.nightmare.canvas.defaultWorkflow
import com.abrah.nightmare.canvas.knobLabel
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.cancel
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** ⭐ Info lists every step really done after the drawing, and none that was only asked for; its last row is the chip that made it (2026-12-30). */
@RunWith(RobolectricTestRunner::class)
class PostDoneTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val vm = HarnessViewModel(app)
    private val store = ResultsStore(File(app.filesDir, "results"))
    private val start = defaultWorkflow()
    private val out = start.graph.nodes.first { it.type == MediaOutputNode.name }.id
    private val src = start.graph.byId.getValue(out).inputs.getValue("media").node
    private val sharp = UpscalerCatalog.ALL.first().id

    @After fun stop() { vm.viewModelScope.cancel(); RunLock.release(BackendIdle.CANVAS); BackendIdle.resetForTest(); RunWakeLock.resetForTest(); DeviceProbe.measuredForTest(null) }

    private fun until(done: () -> Boolean) {
        repeat(1000) { shadowOf(Looper.getMainLooper()).idleFor(5, TimeUnit.MILLISECONDS); if (done()) return; Thread.sleep(5) }
    }

    private var colour = 0
    private fun picture(w: Int, h: Int = w) = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF000000.toInt() + ++colour) }
    private fun image(w: Int) = Value.Image(vm.ops.images.put(picture(w)), w, w)
    private fun flow(vararg p: Pair<String, String>) = start.copy(graph = start.graph.withParams(out, mapOf(*p)))
    private fun s(id: Int) = app.getString(id)
    private fun info(r: Result) = vm.detailsOf(r).toMap()
    private fun kept(imageId: String): Result { until { vm.kept.any { it.imageId == imageId } }; return vm.kept.first { it.imageId == imageId } }

    private val upscaling = arrayOf(MediaOutputNode.UPSCALE to "true", MediaOutputNode.SCALE to "4x", MediaOutputNode.UPSCALER_MODEL to sharp)

    /** A Run of [w] whose Output got a picture [from] wide and made one [to] wide, kept as autosave keeps it. */
    private fun ran(w: Workflow, from: Int, to: Int): Result {
        val widths = HashMap<String, Pair<String, Int>>()
        val drawn = image(from)
        val made = if (to == from) drawn else image(to)
        vm.notePost(w.graph, widths, src, drawn)
        vm.notePost(w.graph, widths, out, made)
        vm.keepResult(made.id, flow = w)
        return kept(made.id)
    }

    @Test
    fun aStepIsReadBackAsItWasWritten() {
        val all = listOf(
            PostDone.Step.Upscale("m", 4, 6), PostDone.Step.Upscale("m", 2), PostDone.Step.AutoColour,
            PostDone.Step.Adjust(mapOf(PostSteps.SLIDERS.first() to 0.25f)), PostDone.Step.Face, PostDone.Step.UltraFix,
        )
        assertEquals(all, PostDone.read(PostDone.written(all)))
        assertEquals("nothing done is known, not unknown", emptyList<PostDone.Step>(), PostDone.read(PostDone.written(emptyList())))
        assertEquals(null, PostDone.read(null))
        assertEquals("of a later version", listOf(PostDone.Step.Face), PostDone.read("sparkle\t3\nface"))
    }

    @Test
    fun aRunsStepsAreAllListed() {
        val slider = PostSteps.SLIDERS.first()
        val i = info(ran(flow(*upscaling, MediaOutputNode.AUTO_COLOR to "true", MediaOutputNode.ADJUST to "true", slider to "0.2"), 16, 64))
        assertEquals("4x", i[s(R.string.knob_upscale)])
        assertEquals(UpscalerChoice.infoName(app, sharp, sharp), i[s(R.string.knob_upscaler)])
        assertEquals(s(R.string.info_on), i[s(R.string.knob_auto_colour)])
        assertTrue("${i[s(R.string.knob_adjust_colours)]}", "+0.20" in i.getValue(s(R.string.knob_adjust_colours)))
    }

    /** ⚠ Asked for and refused as too large, or done smaller: what the pixels say. */
    @Test
    fun anUpscaleThatWasNotDoneIsNotListedAndASmallerOneSaysItsOwn() {
        assertFalse(s(R.string.knob_upscale) in info(ran(flow(*upscaling), 16, 16)))
        assertEquals("2x", info(ran(flow(*upscaling), 16, 32))[s(R.string.knob_upscale)])
    }

    /** ⚠ Switched on with every slider at zero, nothing was changed. */
    @Test
    fun coloursAtZeroAreNoStep() {
        assertFalse(s(R.string.knob_adjust_colours) in info(ran(flow(MediaOutputNode.ADJUST to "true"), 16, 16)))
    }

    /** ⭐ An edited copy's flow is one step: the steps before it came from the picture. */
    @Test
    fun anEditedCopyKeepsTheStepsBeforeIt() {
        val r = ran(flow(*upscaling), 16, 64)
        val little = Workflow(Graph(listOf(Node(ULTRAFIX_NODE, "core.image", params = mapOf("uri" to "/x.png")))), emptyMap())
        val id = image(64).id
        vm.keepResult(id, flow = little, original = r, post = PostDone.of(r, store.flow(r.id)?.workflow?.graph, NODE_TYPES) + PostDone.Step.UltraFix)
        val i = info(kept(id))
        assertEquals("4x", i[s(R.string.knob_upscale)])
        assertEquals(s(R.string.info_on), i[s(R.string.ultrafix_title)])
        val source = File("src/main/java/com/abrah/nightmare/HarnessViewModel.kt").readText()
        assertTrue("Edit face too", "PostDone.Step.Face).written()" in source.substringAfter("fun faceEditResult("))
    }

    /** ⚠ A colour step that changes no pixel gives the same picture: run after run, one record. */
    @Test
    fun aStepThatChangedNothingDoesNotPileUp() {
        val w = flow(MediaOutputNode.AUTO_COLOR to "true")
        val r = ran(w, 16, 16)
        val same = vm.ops.images.get(r.imageId!!)!!.let { Value.Image(r.imageId!!, it.width, it.height) }
        repeat(3) { val widths = HashMap<String, Pair<String, Int>>(); vm.notePost(w.graph, widths, src, same); vm.notePost(w.graph, widths, out, same) }
        val again = image(64)
        vm.keepResult(again.id, flow = w, original = r, post = PostDone.of(kept(r.imageId!!), w.graph, NODE_TYPES))
        assertEquals(emptyList<PostDone.Step>(), PostDone.read(kept(again.id).ranOn[PostDone.KEY]))
    }

    /** ⚠ A clip passes its Output as it is: Upscale left on there lists nothing. */
    @Test
    fun aClipListsNoUpscale() {
        val clip = Graph(listOf(
            Node("clip", com.abrah.nightmare.npu.WanVideoNode.name),
            Node("o", MediaOutputNode.name, mapOf(*upscaling), sources("media" to "clip")),
        ))
        assertTrue("the control", MediaOutputNode.takesVideo(clip, clip.byId.getValue("o"), NODE_TYPES))
        assertFalse(s(R.string.knob_upscale) in info(store.keep(picture(16), "img_clip", Workflow(clip, emptyMap()), NODE_TYPES, "5", "m", "a cat")))
        assertEquals(emptyList<PostDone.Step>(), PostDone.asked(clip, "o", NODE_TYPES))
    }

    /** ⭐ Upscale in Results on a picture already enlarged, past what one flow can say: both. */
    @Test
    fun enlargedInResultsSaysTheWholeScale() {
        val r = ran(flow(*upscaling), 16, 64)
        vm.enlargeOpens = { true }
        val big = image(128)
        vm.enlargeRuns = { _, _ -> GraphRun(listOf(NodeRun("upscale", MediaOutputNode.name, Outcome.RAN, 8_200, "")), mapOf("upscale" to big), 8_300) }
        vm.upscaleResult(r.id, sharp, 2)
        assertEquals("8x", info(kept(big.id))[s(R.string.knob_upscale)])
    }

    /** ⭐ One from before this has no record: its flow is asked, of two Outputs the one that showed it. */
    @Test
    fun anOlderPictureAsksItsOwnOutput() {
        val a = start.graph.byId.getValue(out)
        val two = start.copy(graph = Graph(start.graph.nodes + a.copy(id = "other", params = a.params + upscaling)))
        fun old(id: String, by: String) = info(store.keep(picture(16), id, two, NODE_TYPES, "5", "m", "a cat", batchId = "b", batchLabel = by))
        assertFalse(s(R.string.knob_upscale) in old("img_plain", out))
        assertEquals("4x", old("img_big", "other")[s(R.string.knob_upscale)])
    }

    /** ⭐ After a restart, and in the PNG of a saved copy. */
    @Test
    fun theRecordOutlivesTheAppAndIsInThePng() {
        val r = ran(flow(*upscaling, MediaOutputNode.AUTO_COLOR to "true"), 16, 64)
        val again = ResultsStore(File(app.filesDir, "results")).all().first { it.id == r.id }
        assertEquals(r.ranOn[PostDone.KEY], again.ranOn[PostDone.KEY])
        assertEquals(s(R.string.info_on), info(again)[s(R.string.knob_auto_colour)])
        val inPng = JSONObject(vm.resultPngInfo(r.id, always = true)!!.json).toString()
        assertTrue(inPng, PostDone.KEY in inPng)
    }

    /** ⭐ Fix faces switched on that found nothing is not listed. */
    @Test
    fun aFixThatRedrewNothingIsNotListed() {
        val sampler = start.graph.nodes.last { isSampler(it.type) }.id
        val fix = com.abrah.nightmare.detail.Detailer.FIX_FACES
        val w = start.copy(graph = start.graph.withParams(sampler, mapOf(fix to "true")))
        fun rows(id: String, ranOn: Map<String, String>) = info(store.keep(picture(16), id, w, NODE_TYPES, "5", "m", "a cat", ranOn = ranOn))
        val label = fix.knobLabel(app)
        val done = rows("img_fixed", emptyMap())
        val not = rows("img_none", mapOf(com.abrah.nightmare.detail.Detailer.leftMark(sampler) to fix))
        assertEquals("the control", s(R.string.info_on), done[label])
        assertFalse("${not[label]}", not[label] == done[label])
        vm.refreshResults()
        until { vm.kept.count { it.imageId == "img_fixed" || it.imageId == "img_none" } == 2 }
        fun png(id: String) = vm.resultPngInfo(vm.kept.first { it.imageId == id }.id, always = true)!!.parameters
        val english = fix.knobLabel(AppLanguage.english(app))
        assertTrue("$english in the PNG", "$english: true" in png("img_fixed"))
        assertFalse("$english: true" in png("img_none"))
        RunFacts.fix(fix, did = false)
        assertEquals(setOf(fix), RunFacts.takeFixesLeft())
        RunFacts.fix(fix, did = false); RunFacts.fix(fix, did = true)
        assertEquals(emptySet<String>(), RunFacts.takeFixesLeft())
    }

    /** ⭐ The chip that made it, last; a picture that does not say gets nothing, least of all this phone's. */
    @Test
    fun theLastRowIsTheChipThatMadeIt() {
        DeviceProbe.measuredForTest(DeviceProbe.Caps(arch = 79, vtcmMb = 8, measured = true, soc = "SM8750"))
        val told = store.keep(picture(16), "img_chip", start, NODE_TYPES, "5", "m", "a cat", ranOn = mapOf(ResultNotes.CHIP to "SM8650 · HTP v75"))
        assertEquals(s(R.string.info_chip) to "SM8650 · HTP v75", vm.detailsOf(told).last())
        assertTrue(com.abrah.nightmare.ui.infoText(vm.detailsOf(told, leaving = true)).trimEnd().endsWith("SM8650 · HTP v75"))
        val old = store.keep(picture(16), "img_old", start, NODE_TYPES, "5", "m", "a cat")
        assertFalse(s(R.string.info_chip) in info(old))
        assertTrue(vm.errorReport(null).endsWith("SM8750 · HTP v79"))
        fun png(r: Result): String { vm.refreshResults(); until { vm.kept.any { it.id == r.id } }; return vm.resultPngInfo(r.id, always = true)!!.parameters }
        assertTrue("the picture's own in the PNG too", "Chip: SM8650" in png(told))
        assertFalse("not this phone's", "Chip:" in png(old) || "Device:" in png(old))
    }

    @Test
    fun aChipWithNoNpuGivesItsNameOnly() {
        assertEquals("SM8750 · HTP v79", DeviceProbe.Caps(arch = 79, vtcmMb = 8, measured = true, soc = "SM8750").name)
        assertEquals("Tensor G4", DeviceProbe.Caps(arch = 68, vtcmMb = 0, measured = false, soc = "Tensor G4", qualcomm = false).name)
        val unknown = DeviceProbe.Caps(arch = DeviceProbe.FLOOR_ARCH, vtcmMb = 0, measured = false, soc = "SM0000")
        assertEquals("an arch nobody read is not said", "SM0000", unknown.name)
    }
}
