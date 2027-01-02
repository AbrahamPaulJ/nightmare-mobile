package com.abrah.nightmare

import android.graphics.Bitmap
import android.os.Looper
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.canvas.KeptDetails
import com.abrah.nightmare.canvas.ResultsStore
import com.abrah.nightmare.canvas.defaultWorkflow
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** ⭐ Audit V2-10, V2-11: Results is read, and files are deleted, off the main thread. */
@RunWith(RobolectricTestRunner::class)
class ResultsReadTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val vm = HarnessViewModel(app)
    private val store = ResultsStore(File(app.filesDir, "results"))

    @After fun stop() { vm.viewModelScope.cancel() }

    private fun keep(id: String) = store.keep(
        Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888), id, defaultWorkflow(), NODE_TYPES, "1", "m", "a cat",
    ).id

    private fun until(what: String, ok: () -> Boolean) {
        repeat(400) {
            shadowOf(Looper.getMainLooper()).idleFor(25, TimeUnit.MILLISECONDS)
            if (ok()) return
            Thread.sleep(10)
        }
        throw AssertionError("never: $what")
    }

    @Test
    fun aRefreshReadsNothingOnTheMainThread() {
        val id = keep("a")
        // ⚠ Held: a read that ends before the caller lets go of the thread is shown in place, though it was read elsewhere.
        withIoHeld {
            vm.refreshResults()
            // ⚠ Nothing ran the looper since: a list here was read on this thread.
            assertTrue("read while the screen waited", vm.kept.isEmpty())
            assertFalse(vm.resultsRead)
        }
        // ⚠ The screen is still held: the folder is read meanwhile, so what was there then is what is shown.
        Thread.sleep(1000)
        store.delete(id)
        until("shown") { vm.resultsRead }
        assertEquals("read before the screen was free", listOf(id), vm.kept.map { it.id })
        assertTrue(vm.resultsRead)
        assertEquals(1, vm.keptGroups.size)
    }

    /** ⭐ A delete leaves the screen at once, and a listing that began before it does not bring it back. */
    @Test
    fun aDeletedResultGoesAtOnceAndStaysGone() {
        val a = keep("a")
        val b = keep("b")
        vm.refreshResults()
        until("both") { vm.kept.size == 2 }
        vm.refreshResults()
        // ⚠ That listing is read by now and waits to be shown, with the picture still in it.
        Thread.sleep(1000)
        vm.deleteResult(a)
        assertEquals(listOf(b), vm.kept.map { it.id })
        val seen = mutableSetOf<List<String>>()
        until("the files gone") { seen += vm.kept.map { it.id }; store.read(a) == null }
        repeat(20) { shadowOf(Looper.getMainLooper()).idleFor(25, TimeUnit.MILLISECONDS); seen += vm.kept.map { it.id }; Thread.sleep(5) }
        assertEquals("it came back", setOf(listOf(b)), seen)
    }

    /** ⭐ A folder that will not be listed is not an empty one: the pictures stay, and the next reading brings the truth. */
    @Test
    fun aFailedListingKeepsTheList() {
        keep("a"); keep("b")
        vm.refreshResults()
        until("both") { vm.kept.size == 2 }
        val dir = File(app.filesDir, "results")
        val aside = File(app.filesDir, "results-aside")
        assertTrue(dir.renameTo(aside))
        dir.writeText("no folder")
        vm.refreshResults()
        until("the failure noted") { assertEquals("the pictures left the screen", 2, vm.kept.size); vm.log.any { it.bad && "results:" in it.text } }
        assertEquals("nothing to tell while the list is there", null, vm.failure)
        assertTrue(dir.delete() && aside.renameTo(dir))
        keep("c")
        vm.refreshResults()
        until("all three") { vm.kept.size == 3 }
    }

    /** ⭐ …and with no list to go on showing it is said, never "nothing kept"; it is asked again by itself. */
    @Test
    fun aFirstListingThatFailsIsSaidAndTriedAgain() {
        val dir = File(app.filesDir, "results")
        dir.deleteRecursively()
        dir.writeText("no folder")
        vm.refreshResults()
        until("said") { vm.failure?.text == app.getString(R.string.results_not_read) }
        assertFalse("read, though it was not", vm.resultsRead)
        vm.refreshResults()
        Thread.sleep(300)
        assertTrue(dir.delete())
        keep("a")
        until("read at the next try") { vm.resultsRead && vm.kept.size == 1 }
        assertEquals("the error is over", null, vm.failure)
    }

    /** ⭐ An item whose own details will not open stays, by what is known of it, and its bin works. */
    @Test
    fun anItemWhoseDetailsWillNotOpenStaysAndCanBeDeleted() {
        val a = keep("a")
        val b = keep("b")
        fun shut(id: String) { KeptDetails.open = { if (it.name == "$id.json") throw java.io.FileNotFoundException("Too many open files") else it.readText() } }
        try {
            shut(b)
            vm.refreshResults()
            until("both, one without its details") { vm.kept.size == 2 }
            assertTrue(vm.kept.single { it.id == b }.detailsUnread)
            assertEquals("the other is whole", "a cat", vm.kept.single { it.id == a }.prompt)
            assertTrue("nothing deletes it by itself", vm.kept.single { it.id == b }.byHand)
            assertTrue("its files stay", File(app.filesDir, "results/$b.json").isFile && File(app.filesDir, "results/$b.png").isFile)

            KeptDetails.open = { it.readText() }
            vm.refreshResults()
            until("whole again") { vm.kept.none { it.detailsUnread } }

            shut(b)
            vm.toggleResultFavourite(vm.kept.single { it.id == a })
            until("read again") { vm.kept.single { it.id == a }.favourite }
            assertEquals("what was known of it is still shown", "a cat", vm.kept.single { it.id == b }.prompt)

            vm.deleteResult(b)
            until("its files gone") { !File(app.filesDir, "results/$b.json").exists() && !File(app.filesDir, "results/$b.png").exists() }
            assertEquals(listOf(a), vm.kept.map { it.id })
        } finally {
            KeptDetails.open = { it.readText() }
        }
    }

    /** ⭐ …and a moment's trouble is over at the next try, with no one asking. */
    @Test
    fun detailsThatOpenAtTheSecondTryAreWhole() {
        val a = keep("a")
        val tries = java.util.concurrent.atomic.AtomicInteger()
        try {
            KeptDetails.open = { if (tries.incrementAndGet() == 1) throw java.io.IOException("Too many open files") else it.readText() }
            vm.refreshResults()
            until("read") { vm.resultsRead }
            assertEquals(listOf(a to "a cat"), vm.kept.map { it.id to it.prompt })
        } finally {
            KeptDetails.open = { it.readText() }
        }
    }

    /** ⭐ Old clips are opened one by one for their lengths: the list must not wait for that. */
    @Test
    fun theListIsShownBeforeTheClipsAreOpened() {
        val id = keep("a")
        File(app.filesDir, "results/$id.mp4").writeBytes(byteArrayOf(1))
        val go = java.util.concurrent.CountDownLatch(1)
        val was = com.abrah.nightmare.canvas.ClipLength.reader
        com.abrah.nightmare.canvas.ClipLength.reader = { go.await(20, TimeUnit.SECONDS); com.abrah.nightmare.canvas.ClipLength(5_000, 80) }
        try {
            vm.refreshResults()
            until("shown while the clip is being opened") { vm.resultsRead }
            assertEquals(null, vm.kept.single().clipMs)
            go.countDown()
            until("its length") { vm.kept.single().clipMs == 5_000L }
        } finally {
            go.countDown()
            com.abrah.nightmare.canvas.ClipLength.reader = was
        }
    }

    @Test
    fun aModelsFilesAreDeletedOffTheMainThread() {
        val main = Thread.currentThread()
        var removedOn: Thread? = null
        var refreshedOn: Thread? = null
        vm.removing("deleted it", { refreshedOn = Thread.currentThread() }, { false }) { removedOn = Thread.currentThread() }
        until("refreshed") { refreshedOn != null }
        assertTrue("deleted on the main thread", removedOn != null && removedOn !== main)
        assertEquals(main, refreshedOn)
    }

    /** ⚠ A delete that fails says so and still reads the row again. */
    @Test
    fun aFailedDeleteIsSaid() {
        var refreshed = false
        vm.removing("deleted it", { refreshed = true }, { false }) { throw java.io.IOException("no") }
        until("refreshed") { refreshed }
        assertTrue(vm.log.any { it.bad && "could not delete" in it.text })
        assertTrue(vm.log.none { it.text == "deleted it" })
    }

    /** ⭐ A tool's delete returns false for a file that will not go: it said "deleted" and the row still read installed. */
    @Test
    fun aDeleteThatLeavesTheFilesIsSaid() {
        var refreshed = false
        vm.removing("deleted it", { refreshed = true }, { true }) { }
        until("refreshed") { refreshed }
        assertTrue(vm.log.none { it.text == "deleted it" })
        assertEquals(app.getString(R.string.models_not_deleted), vm.modelError)
    }

    /** ⚠ Local Dream's copy of the same upscaler is still "installed" after ours is gone: that is not a failed delete. */
    @Test
    fun deletingAnUpscalerLocalDreamAlsoHasIsNotAFailure() {
        val spec = UpscalerCatalog.allSpecs().first { !it.ggml }
        val ld = kotlin.io.path.createTempDirectory("ld").toFile()
        LocalDreamModels.rootOverride = ld
        try {
            val theirs = File(ld, "${spec.id}/${UpscalerCatalog.FILE_NAME}").apply { parentFile!!.mkdirs(); writeBytes(byteArrayOf(1)) }
            val ours = File(spec.ownDir(app), spec.fileName).apply { parentFile!!.mkdirs(); writeBytes(byteArrayOf(1)) }
            vm.deleteUpscaler(spec)
            until("said") { vm.log.any { it.text == "deleted ${spec.label}" || "could not delete" in it.text } }
            assertEquals(null, vm.modelError)
            assertTrue(vm.log.any { it.text == "deleted ${spec.label}" })
            assertFalse(ours.exists())
            assertTrue("Local Dream's own file", theirs.isFile)
        } finally {
            LocalDreamModels.rootOverride = null
            ld.deleteRecursively()
            spec.ownDir(app).deleteRecursively()
        }
    }
}
