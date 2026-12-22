package com.abrah.nightmare

import android.graphics.Bitmap
import android.os.Looper
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.canvas.Result
import com.abrah.nightmare.canvas.ResultsStore
import com.abrah.nightmare.canvas.defaultWorkflow
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode

/** ⭐ One item in Results per picture, the last look wins, its original beside it (the user, 2026-12-22). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ResultsLooksTest {
    @get:Rule val tmp = TemporaryFolder()

    private val dir by lazy { tmp.newFolder() }
    private val store by lazy { ResultsStore(dir) }
    private val out = defaultWorkflow().graph.nodes.first { it.type == MediaOutputNode.name }.id

    private fun pic(size: Int, colour: Int = 0xFF3366AA.toInt()) =
        Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).apply { eraseColor(colour) }

    private fun flow(vararg p: Pair<String, String>) = defaultWorkflow().let { it.copy(graph = it.graph.withParams(out, p.toMap())) }

    private fun keep(s: ResultsStore = store, auto: Boolean = true) =
        s.keep(pic(8), "base", flow(), NODE_TYPES, "7", "m", "a cat", auto = auto)

    private fun look(s: ResultsStore, id: String, size: Int = 32) = s.replaceLook(
        id, pic(size), "look$size", flow(MediaOutputNode.UPSCALE to "true"), NODE_TYPES, pic(8), "base",
    )

    private fun size(s: ResultsStore, key: String) = s.full(key)?.width

    @Test
    fun theLastLookIsTheItemAndTheOriginalStaysWithIt() {
        val r = keep()
        look(store, r.id, 32); look(store, r.id, 16)
        val all = store.all()
        assertEquals("one item per picture", 1, all.size)
        assertEquals("look16", all[0].imageId)
        assertEquals(16, all[0].width); assertEquals(16, size(store, r.id))
        assertEquals(Result.Original("base", 8, 8), all[0].original)
        assertEquals(8, size(store, store.originalKey(r.id)))
        assertEquals("true", store.flow(r.id)!!.workflow.graph.byId[out]!!.params[MediaOutputNode.UPSCALE])
        assertEquals("the seed and the time are the picture's", "7" to r.savedAt, all[0].seed to all[0].savedAt)
        store.delete(r.id)
        assertEquals(emptyList<String>(), dir.list()!!.toList())
    }

    @Test
    fun backAtTheOriginalNoCopyIsKept() {
        val r = keep()
        look(store, r.id)
        store.replaceLook(r.id, pic(8), "base", flow(), NODE_TYPES, pic(8), "base")
        assertNull(store.all().single().original)
        assertFalse(File(dir, "${r.id}.orig.png").exists())
    }

    @Test
    fun aRunWithPostProcessingKeepsItsOriginalToo() {
        val r = store.keep(pic(32), "look", flow(), NODE_TYPES, "7", "m", "p", auto = true, original = pic(8), originalId = "base")
        assertEquals("base", store.read(r.id)!!.original!!.imageId)
        assertEquals(8, size(store, store.originalKey(r.id)))
    }

    /** ⭐⭐ Killed at every step of the change: the old look or the new one, picture and settings of the same one. */
    @Test
    fun anAppKilledInTheMiddleHasTheOldLookOrTheNewNeverHalf() {
        val steps = listOf("original", "look", "written", "committed", "picture")
        for (at in steps) {
            val d = tmp.newFolder()
            val r = keep(ResultsStore(d))
            assertNotNull(look(ResultsStore(d), r.id, 16))
            val dying = ResultsStore(d).apply { step = { if (it == at) throw Error("killed at $it") } }
            assertTrue(at, runCatching { look(dying, r.id, 32) }.exceptionOrNull()?.message == "killed at $at")
            val s = ResultsStore(d)
            val now = s.all().single()
            val want = if (at in listOf("committed", "picture")) 32 else 16
            assertEquals(at, "look$want", now.imageId)
            assertEquals(at, want, now.width)
            assertEquals("$at: the pixels are the same look's", want, size(s, r.id))
            assertEquals(at, 8, size(s, s.originalKey(r.id)))
            assertTrue(at, d.list()!!.none { it.endsWith(".next") })
        }
    }

    @Test
    fun aStarredOrHandKeptOrOlderItemIsNeverRewritten() {
        val starred = keep(); store.setFavourite(starred.id, true)
        assertNull(look(store, starred.id))
        store.setFavourite(starred.id, false)
        assertNull("the star was a decision", look(store, starred.id))
        val hand = keep(auto = false)
        assertNull(look(store, hand.id))
        val old = keep()
        File(dir, "${old.id}.json").let { f -> f.writeText(org.json.JSONObject(f.readText()).apply { remove("looks"); remove("original") }.toString()) }
        assertNull(look(store, old.id))
        assertEquals(3, store.all().size)
        assertTrue(store.all().all { it.imageId == "base" && it.original == null })
    }

    @Test
    fun theOriginalComesBackAndCanBeUndoneUntilHeLeaves() {
        val r = keep(); look(store, r.id, 32)
        val back = store.bringBackOriginal(r.id, NODE_TYPES)!!
        assertEquals("base", back.imageId); assertEquals(8, size(store, r.id)); assertTrue(back.canUndo); assertNull(back.original)
        assertEquals("false", store.flow(r.id)!!.workflow.graph.byId[out]!!.params[MediaOutputNode.UPSCALE])
        val undone = store.undoOriginal(r.id)!!
        assertEquals("look32", undone.imageId); assertEquals(32, size(store, r.id)); assertFalse(undone.canUndo)
        assertEquals("base", undone.original!!.imageId)
        store.bringBackOriginal(r.id, NODE_TYPES); store.forgetUndo(r.id)
        val left = store.read(r.id)!!
        assertEquals("base", left.imageId); assertFalse(left.canUndo)
        assertEquals(setOf("${r.id}.png", "${r.id}.json"), dir.list()!!.toSet())
    }

    // ---- when it is written ([LookKeeper]) --------------------------------------------------------

    private val scope = CoroutineScope(Dispatchers.Default + Job())
    @org.junit.After fun stop() = scope.cancel()

    private fun pending(id: String, original: String = "base") = LookKeeper.Pending(
        id, pic(32), original, pic(8), flow(), NODE_TYPES,
        keepNew = { store.keep(pic(32), id, flow(), NODE_TYPES, "7", "m", "p", auto = true, original = pic(8), originalId = original) },
    )

    @Test
    fun leavingWritesTheLastLookAtOnce() = runBlocking {
        val keeper = LookKeeper(scope, store, waitMs = 60_000)
        val r = keep(); keeper.bind("o", r.id, "base")
        keeper.later("o", pending("a")); keeper.later("o", pending("b"))
        assertEquals("base", store.all().single().imageId)
        keeper.flush().join()
        assertEquals("b", store.all().single().imageId)
    }

    @Test
    fun aStarFreezesTheItemAndTheNextLookStartsItsOwn() = runBlocking {
        val keeper = LookKeeper(scope, store, waitMs = 60_000)
        val r = keep(); keeper.bind("o", r.id, "base")
        keeper.later("o", pending("a")); keeper.flush().join()
        store.setFavourite(r.id, true)
        keeper.later("o", pending("b")); keeper.flush().join()
        keeper.later("o", pending("c")); keeper.flush().join()
        assertEquals("the starred one stays, the new item takes the later looks", setOf("a", "c"), store.all().map { it.imageId }.toSet())
        assertTrue(store.all().all { it.original?.imageId == "base" })
        assertEquals("a", store.all().single { it.favourite }.imageId)
    }

    @Test
    fun eachOutputHasItsOwnItemAndANewPictureIsANewOne() = runBlocking {
        val keeper = LookKeeper(scope, store, waitMs = 60_000)
        val r = keep(); keeper.bind("o", r.id, "base")
        keeper.later("o", pending("a")); keeper.later("p", pending("b")); keeper.flush().join()
        assertEquals(setOf("a", "b"), store.all().map { it.imageId }.toSet())
        keeper.later("o", pending("n", original = "next")); keeper.flush().join()
        assertEquals(setOf("a", "b", "n"), store.all().map { it.imageId }.toSet())
    }

    // ---- the whole way, on the app's own view model -----------------------------------------------

    private fun until(what: String, ok: () -> Boolean) {
        repeat(400) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(50)); if (ok()) return; Thread.sleep(10) }
        throw AssertionError("never: $what")
    }

    private fun onTheCanvas(autosave: Boolean, body: (HarnessViewModel, ResultsStore, String) -> Unit) {
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        val s = ResultsStore(File(app.filesDir, "results"))
        val vm = HarnessViewModel(app)
        try {
            val dull = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888).also { b ->
                for (x in 0 until 32) for (y in 0 until 32) b.setPixel(x, y, android.graphics.Color.rgb(90 + x, 80 + y, 100))
            }
            val r = s.keep(dull, "base", flow(MediaOutputNode.AUTOSAVE to "$autosave"), NODE_TYPES, "7", "m", "p", auto = true)
            vm.refreshResults()
            vm.openResultFlow(r.id)
            until("shown") { vm.canvas.previews[out] != null }
            body(vm, s, r.id)
        } finally {
            vm.viewModelScope.cancel()
        }
    }

    @Test
    fun aSwitchOnTheCanvasChangesThePictureAndItsItem() = onTheCanvas(autosave = true) { vm, s, id ->
        val seed = vm.canvas.workflow.graph.byId["generate"]!!.params
        vm.updateCanvas(vm.canvas.setParam(out, MediaOutputNode.AUTO_COLOR, "true"))
        until("a look") { vm.postLooks.of(out)!!.items.size == 2 }
        until("written") { s.read(id)!!.imageId != "base" }
        assertEquals(vm.canvas.previews[out]!!.first, s.read(id)!!.imageId)
        assertEquals("base", s.read(id)!!.original!!.imageId)
        assertEquals(1, s.all().size)
        assertEquals("no sampler and no seed", seed, vm.canvas.workflow.graph.byId["generate"]!!.params)
        assertFalse(vm.busy)
        vm.postLooks.back(out)
        until("back") { s.read(id)!!.imageId == "base" }
        assertEquals("false", vm.canvas.workflow.graph.byId[out]!!.params[MediaOutputNode.AUTO_COLOR])
    }

    @Test
    fun withAutosaveOffOnlyTheSaveIconKeepsAndItKeepsWhatIsShown() = onTheCanvas(autosave = false) { vm, s, id ->
        vm.updateCanvas(vm.canvas.setParam(out, MediaOutputNode.AUTO_COLOR, "true"))
        until("a look") { vm.postLooks.of(out)!!.items.size == 2 }
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(5))
        assertEquals("base", s.all().single().imageId)
        val shown = vm.canvas.previews[out]!!.first
        vm.toggleKeepResult(shown)
        until("kept") { s.all().size == 2 }
        val kept = s.all().single { it.id != id }
        assertEquals(shown, kept.imageId)
        assertFalse(kept.auto)
        assertEquals("base", kept.original!!.imageId)
        assertEquals("7", kept.seed)
    }
}
