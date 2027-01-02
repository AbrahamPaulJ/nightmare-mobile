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
import kotlinx.coroutines.launch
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

    /** ⚠ A listing that began before the delete and lands right after it still holds the picture: its card came back for a moment. */
    @Test
    fun aListingFromBeforeTheDeleteDoesNotBringTheCardBack() {
        val a = keep("a")
        val b = keep("b")
        vm.refreshResults()
        until("both") { vm.kept.size == 2 }
        val aRead = java.util.concurrent.CountDownLatch(1)
        val goOn = java.util.concurrent.CountDownLatch(1)
        val hold = java.util.concurrent.CountDownLatch(1)
        val once = java.util.concurrent.atomic.AtomicBoolean()
        val aFile = File(app.filesDir, "results/$a.json")
        try {
            KeptDetails.open = { f ->
                val text = f.readText()
                if (f == aFile) { aRead.countDown(); goOn.await(20, TimeUnit.SECONDS) }
                // The reading after the delete: it lets the old one go first.
                if (f.name == "$b.json" && !aFile.exists() && once.compareAndSet(false, true)) { goOn.countDown(); hold.await(20, TimeUnit.SECONDS) }
                text
            }
            vm.refreshResults()
            until("the old listing has it") { aRead.count == 0L }
            vm.deleteResult(a)
            until("the files gone, the next reading begun") { once.get() }
            val seen = mutableSetOf<List<String>>()
            repeat(40) { shadowOf(Looper.getMainLooper()).idleFor(10, TimeUnit.MILLISECONDS); seen += vm.kept.map { it.id }; Thread.sleep(10) }
            assertEquals("it came back", setOf(listOf(b)), seen)
        } finally {
            goOn.countDown(); hold.countDown()
            KeptDetails.open = { it.readText() }
        }
    }

    /** ⚠ A batch's end counts its pictures in the list: one that could not be read is no sign that a picture was not saved. */
    @Test
    fun aBatchDoesNotSayItLostPicturesWhenTheListCouldNotBeRead() {
        fun settled(): String? {
            var over = false
            vm.viewModelScope.launch { vm.settleBatch("b", done = 1, total = 1, started = 0L); over = true }
            until("the batch's end") { over }
            return vm.runError
        }
        val dir = File(app.filesDir, "results")
        dir.deleteRecursively()
        dir.writeText("no folder")
        assertEquals(null, settled())
        assertTrue(dir.delete())
        assertTrue("read, and not there: that one is said", settled() != null)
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
        until("said") { vm.resultsFailed }
        assertFalse("read, though it was not", vm.resultsRead)
        vm.refreshResults()
        Thread.sleep(300)
        assertTrue(dir.delete())
        keep("a")
        until("read at the next try") { vm.resultsRead && vm.kept.size == 1 }
        assertFalse("the error is over", vm.resultsFailed)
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

    /** ⭐ One file that will not open holds nobody up: the list is there after ONE reading, and later readings do not ask three times. */
    @Test
    fun oneShutItemDoesNotHoldTheListBack() {
        keep("a")
        val b = keep("b")
        val asked = java.util.concurrent.atomic.AtomicInteger()
        try {
            KeptDetails.open = { if (it.name == "$b.json") { asked.incrementAndGet(); throw java.io.IOException("Too many open files") } else it.readText() }
            vm.refreshResults()
            until("shown") { vm.resultsRead }
            assertEquals("shown at the first reading", 1, asked.get())
            assertEquals(2, vm.kept.size)
            until("asked again twice") { asked.get() == 3 }
            repeat(20) { shadowOf(Looper.getMainLooper()).idleFor(200, TimeUnit.MILLISECONDS); Thread.sleep(5) }
            assertEquals("and no more", 3, asked.get())
            vm.refreshResults()
            until("read once") { asked.get() == 4 }
            repeat(20) { shadowOf(Looper.getMainLooper()).idleFor(200, TimeUnit.MILLISECONDS); Thread.sleep(5) }
            assertEquals("known to stay shut", 4, asked.get())
        } finally {
            KeptDetails.open = { it.readText() }
        }
    }

    /** ⚠⚠ A filter asks for an item's tags while its flow will not open: what it got then must not outlive the trouble. */
    @Test
    fun theFilterKnowsAnItemAgainOnceItOpens() {
        val a = keep("a")
        try {
            vm.refreshResults()
            until("read") { vm.resultsRead }
            KeptDetails.open = { throw java.io.IOException("Too many open files") }
            val blind = vm.resultTags(vm.kept.single())
            KeptDetails.open = { it.readText() }
            vm.refreshResults()
            until("its tags") { vm.resultTags(vm.kept.single { it.id == a }) != blind }
            assertEquals("as one that was always open", HarnessViewModel(app).let { o -> o.resultTags(vm.kept.single()).also { o.viewModelScope.cancel() } }, vm.resultTags(vm.kept.single()))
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
            until("read, and read again") { vm.kept.singleOrNull()?.prompt == "a cat" }
            assertEquals(listOf(a), vm.kept.map { it.id })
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
