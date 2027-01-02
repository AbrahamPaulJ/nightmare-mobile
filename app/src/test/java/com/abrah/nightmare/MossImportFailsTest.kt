package com.abrah.nightmare

import android.os.Looper
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.io.File

/** ⭐ TG-109: what a Run with an imported MOSS that fails on the 8 Gen 1's NPU changes, what it says, and when the change is taken back. */
@RunWith(RobolectricTestRunner::class)
class MossImportFailsTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val vm = HarnessViewModel(app)
    private val sft = ModelCatalog.byId(HexAnima.MOSS_ID)!!
    private val gen1 = DeviceProbe.Caps(arch = 69, vtcmMb = 8, measured = true, soc = "SM8450")
    private val mine = sft.copy(id = "dirty_moss_v3", label = "Dirty MOSS", isCustom = true, mossOnGen1 = true)

    private val request = "[INFO ] Req Rcvd: P:a cat"
    private fun failed(why: String) = "[ERROR] moss extern: the render failed ($why); mossrun's log: /x/mossrun.log"

    @Before
    fun fresh() {
        BackendIdle.resetForTest(); RunWakeLock.resetForTest(); BackendProcess.output.clear()
        Prefs.setLowRam(app, Prefs.KEY_V69_NPU, true)
        DitRoute.set(app, mine.id, RunOn.AUTO)
    }

    @After
    fun stop() {
        vm.viewModelScope.cancel()
        RunLock.release(BackendIdle.CANVAS)
        BackendProcess.hexLaunchForTest(false, null)
        fresh()
        ModelCatalog.root(app).deleteRecursively()
    }

    private fun until(done: () -> Boolean) {
        repeat(400) {
            shadowOf(Looper.getMainLooper()).idle()
            if (done()) return
            Thread.sleep(5)
        }
    }

    /** One Run that fails with [log] as the engine's words, oldest first; gives what the bar says. */
    private fun run(vararg log: String, import: ModelSpec? = mine): String {
        BackendProcess.output.clear()
        log.forEach { BackendProcess.output.addFirst(it) }
        BackendProcess.hexLaunchForTest(true, import)
        assertNull(vm.run("canvas") { vm.runFailed("the engine gave up") })
        until { !vm.busy }
        return vm.runError.orEmpty()
    }

    private fun moved() = DitRoute.choice(mine.id) == RunOn.CPU

    @Test
    fun anImportThatSaidWhyGoesToTheCpuAtOnceAndTheReasonIsShown() {
        val said = run(request, failed("dsp error 0x27"))
        assertTrue(moved())
        assertTrue("the built-in models keep the NPU", Prefs.v69Npu)
        assertTrue(said, "the render failed (dsp error 0x27)" in said && mine.label in said && "mossrun.log" !in said)
        assertTrue("the run log has it too", vm.log.any { "the render failed (dsp error 0x27)" in it.text && mine.label in it.text })
    }

    /** ⚠ A runner that crashes was counted for the whole route, and the person was told to switch the NPU off for every model. */
    @Test
    fun anImportWhoseRunnerIsGoneTwiceGoesToTheCpu() {
        for (why in listOf("mossrun exited", "mossrun: error gen")) {
            fresh()
            run(request, failed(why))
            assertFalse("$why: once can be Android's memory", moved())
            val said = run(request, failed(why))
            assertTrue(why, moved())
            assertTrue(why, Prefs.v69Npu)
            assertFalse(said, app.getString(R.string.dit_v69_npu) in said)
        }
    }

    @Test
    fun theBuiltInModelIsStillToldOfTheSwitch() {
        run(request, failed("mossrun exited"), import = null)
        val said = run(request, failed("mossrun exited"), import = null)
        assertTrue(said, app.getString(R.string.dit_v69_npu) in said)
        assertFalse(moved())
    }

    @Test
    fun anImportAndAnotherModelAreNotTwoInARow() {
        val h = RouteHangs()
        assertFalse(h.gone(mine.id))
        assertFalse(h.gone())
        assertFalse(h.gone(mine.id))
        assertTrue(h.gone(mine.id))
    }

    /** ⚠ A Cancel of a slow first stage and one crash are not two crashes, in either order. */
    @Test
    fun aStuckCancelAndACrashAreNotTwoInARow() {
        val h = RouteHangs()
        assertFalse(h.hung(onRoute = true, launch = 1, of = mine.id))
        assertFalse(h.gone(mine.id))
        assertFalse(h.hung(onRoute = true, launch = 2, of = mine.id))
        assertTrue("two stuck Cancels still name its Run on", h.hung(onRoute = true, launch = 3, of = mine.id))
        assertFalse("the built-in models: one count, as before", h.hung(onRoute = true, launch = 4))
        assertTrue(h.gone())
    }

    /** ⚠ Too little memory for the text model's buffers is no fault of the file or the chip, however often. */
    @Test
    fun tooLittleMemoryChangesNothing() {
        for (import in listOf(mine, null)) for (what in listOf("tebuf", "teblob", "tebuf")) {
            val said = run(request, "[ERROR] moss extern: mossrun did not load the pack (mossrun: error $what); its log: /x/mossrun.log", import = import)
            assertFalse(what, moved())
            assertTrue(what, Prefs.v69Npu)
            assertTrue(said, app.getString(R.string.run_no_memory) in said)
        }
        assertFalse("not asked again by itself", vm.log.any { it.text == app.getString(R.string.run_auto_retry) })
    }

    /** ⚠ The engine stays up after a failure: the Chat's, minutes ago, is not this Run's. */
    @Test
    fun anEarlierRequestsFailureIsNotThisOnes() {
        run(request, failed("dsp error 0x27"), request, "[ERROR] moss extern: cannot write /x/ids.i32 (storage full?)")
        assertFalse(moved())
        assertTrue(Prefs.v69Npu)
    }

    @Test
    fun theAppsOwnPickGoesWithTheFile() {
        DitRoute.offHexAnima(app, mine)
        DitRoute.load(app)
        assertTrue("it outlives the app", moved())
        CustomModels.beginReplace(app, mine.id).done()
        assertFalse("another file under the name", moved())
        DitRoute.offHexAnima(app, mine)
        ModelInstaller.remove(app, mine)
        assertFalse("deleted", moved())
    }

    @Test
    fun aPersonsOwnPickStays() {
        DitRoute.offHexAnima(app, mine)
        DitRoute.set(app, mine.id, RunOn.CPU)
        CustomModels.beginReplace(app, mine.id).done()
        assertTrue(moved())
        ModelInstaller.remove(app, mine)
        assertTrue(moved())
    }

    /** ⚠ The log and the picture's record said NPU for a model on the CPU, and nothing said that it is slow. */
    @Test
    fun onTheCpuEverythingSaysSo() {
        for (spec in listOf(mine, sft, ModelCatalog.byId("anima_turbo_1_1")!!)) {
            val node = Node("s", SdSampler.MOSS.name, mapOf("model" to spec.id))
            DitRoute.setForTest(emptyMap())
            assertEquals(spec.id, "NPU (HexAnima's 8 Gen 1 kernels)", BackendProcess.routeWhere(spec, false, gen1))
            assertNull(spec.id, SdSampler.MOSS.cpuWords(node, spec, gen1))
            DitRoute.setForTest(mapOf(spec.id to RunOn.CPU))
            assertEquals(spec.id, "CPU", BackendProcess.routeWhere(spec, false, gen1))
            assertEquals(spec.id, R.string.run_on_cpu_detail, SdSampler.MOSS.cpuWords(node, spec, gen1))
        }
        DitRoute.setForTest(emptyMap())
    }
}
