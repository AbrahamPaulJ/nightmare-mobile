package com.abrah.nightmare

import android.graphics.Bitmap
import android.graphics.Color
import android.os.Looper
import androidx.compose.runtime.MutableState
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.canvas.CanvasState
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode
import java.nio.ByteBuffer
import java.util.concurrent.TimeUnit

/**
 * ⭐ A minute out of sight with nothing running, the pictures leave memory for files, and every one of them comes back the
 * same: what the canvas draws, what only an Undo step still names, a clip's loop, an added object's cut.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AwayPicturesTest {

    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val room = AwayPictures.keepFree

    @Before
    fun fresh() {
        BackendIdle.resetForTest()
        ClipStore.clear()
        AwayPictures.keepFree = 0
        AwayPictures.open(app)
    }

    @After
    fun reset() {
        AwayPictures.keepFree = room
        AwayPictures.afterWrite = {}
        ClipStore.clear()
    }

    /** ⚠ No two pixels alike and half of them see-through: a wrong row, colour or alpha shows. */
    private fun pic(seed: Int, w: Int = 13, h: Int = 7) = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
        for (y in 0 until h) for (x in 0 until w) setPixel(x, y, Color.argb(if (x % 2 == 0) 255 else 90, x * 19, y * 36, seed))
    }

    private fun raw(b: Bitmap) = ByteArray(b.byteCount).also { b.copyPixelsToBuffer(ByteBuffer.wrap(it)) }

    private fun folder() = java.io.File(app.noBackupFilesDir, "away").walkTopDown().filter { it.isFile }.toList()

    private fun same(what: String, want: ByteArray, got: Bitmap?) {
        assertNotNull("$what is still there", got)
        assertArrayEquals("$what, byte for byte", want, raw(got!!))
    }

    @Test
    fun aStoredPictureComesBackAsItWas() {
        val s = ImageStore()
        val mask = Bitmap.createBitmap(5, 9, Bitmap.Config.ALPHA_8).apply { eraseColor(Color.argb(77, 0, 0, 0)) }
        val (a, m) = raw(pic(1)) to raw(mask)
        s.put(pic(1), png = byteArrayOf(1, 2, 3), id = "a")
        s.put(mask, id = "m")
        s.park { true }
        assertEquals("nothing in memory", 0L, s.bytes)
        assertTrue("a" in s && "m" in s)
        assertEquals("a picture, its PNG and a mask", 3, folder().size)
        assertEquals("trimming cannot lose a parked one", 0, s.trimTo(0, emptySet()))

        same("the picture", a, s.get("a"))
        same("the mask", m, s.get("m"))
        assertEquals(Bitmap.Config.ALPHA_8, s.get("m")!!.config)
        assertArrayEquals("the PNG it came with", byteArrayOf(1, 2, 3), s.png("a"))
        // ⚠ Windows does not delete a file that is still mapped, so there the two pictures' files outlive the read.
        // Android and Linux do. The PNG is read whole, and goes everywhere.
        val mapped = if (java.io.File.separatorChar == '\\') 2 else 0
        assertEquals("read once, then gone from the phone", mapped, folder().size)
    }

    @Test
    fun aRemovedReplacedOrEvictedPictureTakesItsFileWithIt() {
        val s = ImageStore(limit = 3)
        for (id in listOf("a", "b", "c")) s.put(pic(2), id = id)
        s.park { true }
        s.remove("b")
        s.put(pic(3), id = "c")
        assertEquals(1, folder().size)
        s.put(pic(4), id = "d"); s.put(pic(5), id = "e")
        assertNull("the oldest went as ever", s.get("a"))
        assertEquals(0, folder().size)
    }

    @Test
    fun withNoRoomOrAPersonBackItStaysInMemory() {
        val s = ImageStore()
        s.put(pic(1), id = "a")
        AwayPictures.keepFree = Long.MAX_VALUE / 2
        s.park { true }
        assertTrue("no room on the phone", s.bytes > 0)
        AwayPictures.keepFree = 0
        s.park { false }
        assertTrue("the person is back", s.bytes > 0)
        assertEquals(0, folder().size)
    }

    private fun flipAByte(f: java.io.File) = java.io.RandomAccessFile(f, "rw").use {
        it.seek(f.length() / 2); val b = it.read(); it.seek(f.length() / 2); it.write(b xor 1)
    }

    /** ⚠⚠ A picture may exist nowhere else: it leaves memory only when its file was read back and is the same. */
    @Test
    fun aFileThatIsNotWhatWasWrittenLeavesThePictureInMemory() {
        val harm = mapOf<String, (java.io.File) -> Unit>(
            "changed" to ::flipAByte,
            "cut short" to { f -> java.io.RandomAccessFile(f, "rw").use { it.setLength(f.length() - 1) } },
            "gone" to { f -> check(f.delete()) },
        )
        for ((what, hurt) in harm) {
            val s = ImageStore()
            s.put(pic(1), png = byteArrayOf(1, 2, 3), id = "a")
            ClipStore.put("clip", List(4) { pic(20 + it, 384, 10) })
            val held = s.bytes
            AwayPictures.afterWrite = hurt
            s.park { true }
            ClipStore.park { true }
            AwayPictures.afterWrite = {}
            assertEquals("$what: all of it still in memory", held, s.bytes)
            assertEquals("$what: the clip too", 1, ClipStore.awake)
            same("$what: the picture", raw(pic(1)), s.get("a"))
            assertArrayEquals(byteArrayOf(1, 2, 3), s.png("a"))
            assertEquals("$what: no file left", 0, folder().size)
        }
    }

    /** ⚠ What the phone's storage does to a file later cannot be undone, but a damaged picture is never shown as the real one. */
    @Test
    fun aFileDamagedOrGoneLaterIsNeverShown() {
        for ((what, hurt) in mapOf<String, (java.io.File) -> Unit>("changed" to ::flipAByte, "gone" to { f -> check(f.delete()) })) {
            val before = folder().toSet()
            val s = ImageStore()
            s.put(pic(1), id = "a")
            s.put(pic(2), id = "b")
            s.park { true }
            hurt((folder() - before).minByOrNull { it.name.drop(1).toLong() }!!)
            assertNull(what, s.get("a"))
            assertTrue("$what: a run makes it again", "a" !in s)
            assertEquals(0L, s.bytes)
            same("$what: the other one", raw(pic(2)), s.get("b"))
        }
    }

    @Test
    fun anObjectsCutComesBackWithoutItsSource() {
        val o = AddObjects.Placed("content://gone/${System.nanoTime()}", "", 0.1f, 0.1f, 0.6f, 0.6f, 0.5f, 0.5f, 0.4f)
        val first = AddObjects.cuts(listOf(o), { pic(9, 40, 30) }, { _, m -> m }).first.single().second
        val want = raw(first)
        AddObjects.park { true }
        assertEquals("nothing in memory", 0, AddObjects.awake)
        val (again, missing) = AddObjects.cuts(listOf(o), { null }, { _, m -> m })
        assertEquals("the source cannot be read any more, and is not needed", emptyList<String>(), missing)
        same("the cut", want, again.single().second)
    }

    // ---- the view model: when, and what the canvas shows after ----

    private fun turn(until: () -> Boolean) {
        val stop = System.nanoTime() + 5_000_000_000L
        while (!until() && System.nanoTime() < stop) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(5) }
    }

    private fun passes(s: Long) = shadowOf(Looper.getMainLooper()).idleFor(s, TimeUnit.SECONDS)

    /** A canvas that draws "now"; "old" is known only to what has drawn it before, "loose" to the store. */
    private fun canvas(vm: HarnessViewModel) {
        turn { vm.awayHeldBy() == null }
        val out = vm.canvas.workflow.graph.nodes.first { it.type == MediaOutputNode.name }.id
        vm.ops.images.put(pic(3), id = "old")
        vm.imageFor("old")
        vm.ops.images.remove("old")
        vm.ops.images.put(pic(1), id = "now")
        vm.ops.images.put(pic(2), id = "loose")
        @Suppress("UNCHECKED_CAST")
        val state = HarnessViewModel::class.java.getDeclaredField("canvas\$delegate").apply { isAccessible = true }
            .get(vm) as MutableState<CanvasState>
        state.value = state.value.copy(previews = state.value.previews + (out to ("now" to 1f)))
        ClipStore.put("clip", List(4) { pic(20 + it, 384, 10) })
    }

    private fun gone(vm: HarnessViewModel) = vm.ops.images.bytes == 0L && ClipStore.awake == 0

    /**
     * ⭐ Whether the pictures were told to go. The view model does that on the main thread, before the files are written, so after
     * [passes] it is already known: a "nothing went" waits for nothing. (Waiting for [gone] there sat out 5 s, five times a run.)
     */
    private fun told(vm: HarnessViewModel) = vm.ops.images.spill != null

    private fun stays(what: String, vm: HarnessViewModel) {
        assertTrue(what, !told(vm))
        assertTrue(what, !gone(vm))
    }

    private fun goes(what: String, vm: HarnessViewModel) {
        assertTrue("$what: the control, [told] sees it", told(vm))
        turn { gone(vm) }
        assertTrue(what, gone(vm))
    }

    private fun withModel(test: (HarnessViewModel) -> Unit) {
        val vm = HarnessViewModel(app)
        try { test(vm) } finally { vm.viewModelScope.cancel() }
    }

    @Test
    fun aMinuteAwayEmptiesMemoryAndTheCanvasComesBackTheSame() = withModel { vm ->
        canvas(vm)
        val loop = ClipStore.get("clip")!!.map { raw(it.asAndroidBitmap()) }
        vm.leftScreen()
        passes(55)
        stays("a trip to the photo picker costs nothing", vm)
        passes(10)
        goes("nothing left in memory", vm)
        turn { folder().size >= 5 }

        vm.backOnScreen()
        same("what the canvas draws", raw(pic(1)), vm.imageFor("now")?.asAndroidBitmap())
        same("what only the screen still held", raw(pic(3)), vm.imageFor("old")?.asAndroidBitmap())
        same("what an earlier step made", raw(pic(2)), vm.ops.images.get("loose"))
        val back = ClipStore.get("clip")!!
        assertEquals(loop.size, back.size)
        for ((i, f) in back.withIndex()) same("frame $i", loop[i], f.asAndroidBitmap())
    }

    /** ⚠ Back in the app, a dozen new pictures push the canvas's own out of the store before it was drawn again. */
    @Test
    fun aPictureTheCanvasShowsOutlivesTheStoreAfterAwayToo() = withModel { vm ->
        canvas(vm)
        assertNotNull(vm.imageFor("now"))
        vm.leftScreen()
        passes(65); turn { gone(vm) }
        assertTrue(gone(vm))
        vm.backOnScreen()
        repeat(vm.ops.images.limit) { vm.ops.images.put(pic(50 + it), id = "new$it") }
        assertTrue("the store let it go", "now" !in vm.ops.images)
        same("what the canvas draws", raw(pic(1)), vm.imageFor("now")?.asAndroidBitmap())
    }

    /** ⚠ A picture shared to the app opens a second card: it starts before the first one stops, and the app is still on screen. */
    @Test
    fun aSecondCardInFrontIsNotAway() = withModel { vm ->
        canvas(vm)
        vm.backOnScreen()
        vm.backOnScreen()
        vm.leftScreen()
        passes(120)
        stays("the second card is in front", vm)
        vm.leftScreen(turning = true)
        vm.backOnScreen()
        passes(120)
        stays("a rotation is no trip either", vm)
        vm.leftScreen()
        passes(65)
        goes("nothing in front any more", vm)
    }

    @Test
    fun aRunHoldsItOffUntilItIsOver() = withModel { vm ->
        canvas(vm)
        vm.busy = true
        assertEquals("a run", vm.awayHeldBy())
        vm.leftScreen()
        passes(300)
        stays("not under a run", vm)
        vm.busy = false
        passes(6)
        goes("and soon after it", vm)
    }

    @Test
    fun anotherAppsRenderADownloadAndASaveHoldItOffToo() = withModel { vm ->
        turn { vm.awayHeldBy() == null }
        assertNull(vm.awayHeldBy())
        assertTrue(RunLock.tryAcquire("api"))
        try { assertEquals("a run", vm.awayHeldBy()) } finally { RunLock.release("api") }
        BackendIdle.begin()
        try { assertEquals("a run", vm.awayHeldBy()) } finally { BackendIdle.end() }
        vm.installing = "some_model"
        assertEquals("a download or an import", vm.awayHeldBy())
        vm.installing = null

        vm.ops.images.put(pic(1), id = "now")
        vm.saveImage("now")
        assertEquals("a save or a share", vm.awayHeldBy())
        turn { vm.awayHeldBy() == null }
        assertNull("and lets go when the file is written", vm.awayHeldBy())
    }

    @Test
    fun backWithinTheMinuteNothingMoves() = withModel { vm ->
        canvas(vm)
        vm.leftScreen()
        passes(30)
        vm.backOnScreen()
        passes(120)
        stays("back in time", vm)
        assertEquals(0, folder().size)
    }
}
