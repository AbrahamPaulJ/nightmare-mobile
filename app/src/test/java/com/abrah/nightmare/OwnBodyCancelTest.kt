package com.abrah.nightmare

import android.graphics.Bitmap
import android.os.Looper
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.pose.BodyMeasure
import com.abrah.nightmare.pose.BodyReader
import com.abrah.nightmare.pose.BodyShape
import com.abrah.nightmare.pose.OpenPoseRender
import com.abrah.nightmare.pose.ReadyPose
import com.abrah.nightmare.pose.WholeBodyPose
import com.abrah.nightmare.segment.ParseModel
import com.abrah.nightmare.segment.SegmentModel
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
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
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode
import java.util.Collections

/**
 * ⭐ Cancel in every stage of "Keep the person's body", through the app's own Run and Cancel: the run ends at the next pass, says it was cancelled as any run does,
 * keeps nothing of a body half read, and the next run draws and measures the person again.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OwnBodyCancelTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val vm = HarnessViewModel(app)

    /** What ran, in order; [at] the name of the pass during which Cancel is pressed. */
    private val ran: MutableList<String> = Collections.synchronizedList(ArrayList())
    private val warned: MutableList<String> = Collections.synchronizedList(ArrayList())
    @Volatile private var at: String? = null
    @Volatile private var reached = false
    @Volatile private var pressed = false

    @Before fun fresh() { BackendIdle.resetForTest(); RunWakeLock.resetForTest(); OwnBody.forget(); FinishNow.reset() }

    @After fun stop() {
        vm.viewModelScope.cancel(); RunLock.release(BackendIdle.CANVAS); BackendIdle.resetForTest(); RunWakeLock.resetForTest(); OwnBody.forget(); FinishNow.reset()
    }

    private fun until(done: () -> Boolean) {
        repeat(2000) { shadowOf(Looper.getMainLooper()).idle(); if (done()) return; Thread.sleep(5) }
    }

    /** A pass of a tool: it cannot be stopped inside, so it goes on until Cancel was pressed, and then ends. */
    private fun pass(name: String) {
        ran += name
        if (at != name) return
        reached = true
        val end = System.currentTimeMillis() + 10_000
        while (!pressed && System.currentTimeMillis() < end) Thread.sleep(2)
    }

    private val points = FloatArray(WholeBodyPose.POINTS * 3) { if (it % 3 == 2) 1f else 8f }

    private val tools = BodyReader.Tools(
        points = { _, _, check -> pass("open finder"); check(); pass("find"); check(); pass("joints"); points },
        labels = { _, _ -> pass("clothes"); ParseModel.Labels(FloatArray(18 * 4) { if (it < 4) 1f else 0f }, 2, 2, 18) },
        masks = { _, _, taps, check, each ->
            pass("open SAM"); check()
            for (i in taps.indices) { pass("tap $i"); each(i, SegmentModel.Logits(listOf(FloatArray(16) { 5f }), 4, 1f, 1f)) }
            true
        },
    )

    private val share = BodyShape.ofFigure(BodyShape.NEUTRAL)
    private val pose = ReadyPose.WALKING.let { OpenPoseRender.render(listOf(it.pose(.5f)), 512, 1024) }

    private suspend fun body(read: (BodyMeasure.Reading?) -> BodyMeasure.Reading?): OwnBody.Posed? {
        val ctx = NodeCtx(WholeRenderHost(), ImageStore(), app, onProgress = {}, log = {}, note = { warned += it })
        return OwnBody.posed(ctx, pose, mapOf("seed" to "7", "steps" to "10"), "k", "a girl", need = { null }, read = { c, b, s -> read(BodyReader.read(c, b, tools, s)) }) { _, _, _, _ ->
            ran += "drawing"
            if (at == "drawing") { reached = true; awaitCancellation() }
            Bitmap.createBitmap(16, 32, Bitmap.Config.ARGB_8888)
        }
    }

    private val good: (BodyMeasure.Reading?) -> BodyMeasure.Reading? = { BodyMeasure.Reading(emptyList(), share) }

    private fun cancelIn(stage: String, read: (BodyMeasure.Reading?) -> BodyMeasure.Reading? = good) {
        ran.clear(); warned.clear(); reached = false; pressed = false; at = stage
        assertNull(vm.run("canvas") { body(read) })
        until { reached }
        assertTrue("the control: the run is in $stage, not $ran", reached && vm.busy)
        vm.cancelRun(); pressed = true
        val t0 = System.currentTimeMillis()
        until { !vm.busy }
        assertFalse("$stage: ended", vm.busy)
        assertTrue("$stage: at once, not after ${System.currentTimeMillis() - t0} ms", System.currentTimeMillis() - t0 < 2_000)
        assertEquals("$stage: nothing after it ran", stage, ran.last())
        assertEquals("$stage: the ordinary words", app.getString(R.string.run_cancelled), vm.runError)
        assertTrue("$stage: no word of the plain figure: $warned", warned.isEmpty())
        FinishNow.frame(true, 3); assertTrue("$stage: the next picture has its Finish now", FinishNow.shown); FinishNow.reset()
    }

    /** The next run knows nothing of this person: it draws and measures, and then does. */
    private fun nextRunIsClean(stage: String) {
        ran.clear(); at = null
        var got: OwnBody.Posed? = null
        assertNull(vm.run("canvas") { got = body(good) })
        until { !vm.busy }
        assertNotNull("$stage: the next run has the body", got)
        assertEquals("$stage: drawn and measured again", listOf("drawing", "open finder", "find", "joints", "clothes", "open SAM"), ran.filter { !it.startsWith("tap") })
        OwnBody.forget()
    }

    @Test
    fun `cancel ends the run at the next pass, in every stage`() {
        for (stage in listOf("drawing", "open finder", "find", "joints", "clothes", "open SAM", "tap 0", "tap 5", "tap 12")) { cancelIn(stage); nextRunIsClean(stage) }
    }

    @Test
    fun `cancel in the last try does not call the person unmeasurable`() {
        val refused = BodyMeasure.Reading(listOf(BodyMeasure.Why.FEET_CUT), share)
        var tries = 0
        cancelIn("tap 12") { tries++; refused }
        assertEquals("the refusal never came", 0, tries)
        nextRunIsClean("refused")
    }

    @Test
    fun `a body measured before the cancel is whole, and is kept`() {
        ran.clear(); at = null; reached = false
        assertNull(vm.run("canvas") { body(good); reached = true; awaitCancellation() })
        until { reached }
        vm.cancelRun(); until { !vm.busy }
        assertEquals(app.getString(R.string.run_cancelled), vm.runError)
        ran.clear()
        var got: OwnBody.Posed? = null
        assertNull(vm.run("canvas") { got = body(good) }); until { !vm.busy }
        assertNotNull("known", got); assertEquals("no second drawing", emptyList<String>(), ran.toList())
    }
}
