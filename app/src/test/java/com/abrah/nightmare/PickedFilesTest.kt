package com.abrah.nightmare

import android.app.Application
import android.net.Uri
import android.os.Looper
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.core.app.ActivityOptionsCompat
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.canvas.PickCopy
import com.abrah.nightmare.canvas.ResultsStore
import com.abrah.nightmare.canvas.SongPicker
import com.abrah.nightmare.canvas.Workflow
import com.abrah.nightmare.canvas.WorkflowStore
import com.abrah.nightmare.canvas.rememberPickCopy
import com.abrah.nightmare.ui.NightmareTheme
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * ⭐ Review untrusted-files-2: every picked picture, video and song held a read grant for ever, and past Android's 512 the
 * oldest flows lost theirs. A pick is a file of the app's own now ([PickedFiles]), deleted when nothing names it.
 */
@RunWith(RobolectricTestRunner::class)
class PickedFilesTest {

    @get:Rule(order = FastIdle.OUTER)
    val fastIdle = FastIdle()

    @get:Rule
    val rule = createComposeRule()

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val grants get() = app.contentResolver.persistedUriPermissions.map { it.uri }
    private val day = 24 * 3_600_000L

    private fun document(name: String, bytes: ByteArray): Uri {
        val uri = Uri.parse("content://picked/$name")
        shadowOf(app.contentResolver).registerInputStreamSupplier(uri) { bytes.inputStream() }
        return uri
    }

    private fun bytes(n: Int, seed: Int = 1) = ByteArray(n) { (it * 7 + seed).toByte() }

    private fun flow(uri: String) = Workflow(Graph(listOf(Node("image", LoadImageNode.name, params = mapOf("uri" to uri)))), emptyMap())

    @Test
    fun aPickIsCopiedAndHoldsNoGrant() {
        val b = bytes(70_000)
        val held = PickedFiles.bring(app, document("beach.jpg", b))
        val f = File(held)
        assertTrue("in the app's own storage: $held", f.canonicalPath.startsWith(PickedFiles.dir(app).canonicalPath))
        assertArrayEquals(b, f.readBytes())
        assertEquals("it keeps its name", "beach.jpg", f.name)
        assertEquals("no grant is taken", emptyList<Uri>(), grants)
        assertEquals("the same picture again is the same file", held, PickedFiles.bring(app, document("again.jpg", b)))
        val other = PickedFiles.bring(app, document("beach.jpg", bytes(70_000, 2)))
        assertNotEquals("another picture of the same name is another file", held, other)
        assertFalse("no half copy is left", PickedFiles.dir(app).walk().any { it.name.endsWith(".part") })
    }

    @Test
    fun aFileOverTheLimitKeepsItsAddressAndItsGrantUntilTheGrantsRunOut() {
        val big = document("film.mp4", bytes(5_000))
        assertEquals(big.toString(), PickedFiles.bring(app, big, limit = 1_000))
        assertEquals("its grant is kept, as before", listOf(big), grants)
        assertTrue("nothing of it is left", PickedFiles.dir(app).walk().none { it.isFile })
        // ⚠ With the grants used up another one would push the oldest out: the file is copied whatever its size.
        val next = document("film2.mp4", bytes(6_000))
        assertTrue(File(PickedFiles.bring(app, next, limit = 1_000, grantsFull = 1)).isFile)
        assertEquals(listOf(big), grants)
    }

    @Test
    fun aFileThatCannotBeCopiedIsKeptAsALinkAndACancelledOneIsNotKept() {
        val broken = Uri.parse("content://picked/broken.jpg")
        shadowOf(app.contentResolver).registerInputStreamSupplier(broken) {
            object : java.io.InputStream() { override fun read(): Int = throw java.io.IOException("the drive went away") }
        }
        assertEquals("a pick is never lost", broken.toString(), PickedFiles.bring(app, broken))
        val stopped = runCatching { PickedFiles.bring(app, document("slow.jpg", bytes(10)), stopped = { true }) }.exceptionOrNull()
        assertTrue("$stopped", stopped is CancellationException)
        assertTrue(PickedFiles.dir(app).walk().none { it.isFile })
    }

    /** ⭐⭐ The rule: a copy goes when no saved flow, draft, canvas or result names it, and not in its first day. */
    @Test
    fun aCopyIsDeletedOnlyWhenNothingNamesItAnyMore() {
        fun pick(i: Int) = PickedFiles.bring(app, document("p$i.jpg", bytes(100, i)))
        val saved = pick(1)
        val draft = pick(2)
        val canvas = pick(3)
        val result = pick(4)
        val placed = pick(5)
        val loose = pick(6)
        val flows = WorkflowStore(File(app.filesDir, "workflows"))
        flows.save("mine", flow(saved), NODE_TYPES)
        flows.save("current", flow(canvas), NODE_TYPES)
        WorkflowStore(File(app.filesDir, "drafts")).save("txt2img", flow(draft), NODE_TYPES)
        val results = ResultsStore(File(app.filesDir, "results"))
        val bmp = android.graphics.Bitmap.createBitmap(8, 8, android.graphics.Bitmap.Config.ARGB_8888)
        val kept = results.keep(bmp, null, flow(result), NODE_TYPES, "1", null, "p")
        val objects = AddObjects.encode(listOf(AddObjects.Placed(placed, "", 0f, 0f, 1f, 1f, 0f, 0f, 1f)))
        flows.save("objects", Workflow(Graph(listOf(Node("x", "core.prompt", params = mapOf(AddObjects.PARAM to objects)))), emptyMap()), NODE_TYPES)

        assertEquals("nothing in its first day", 0, PickedFiles.sweep(app))
        val later = System.currentTimeMillis() + day + 60_000
        assertEquals(1, PickedFiles.sweep(app, later))
        assertFalse("nothing named it", File(loose).exists())
        for (p in listOf(saved, draft, canvas, result, placed)) assertTrue("$p is still named", File(p).isFile)

        results.delete(kept.id)
        assertEquals("its result was deleted", 1, PickedFiles.sweep(app, later))
        assertFalse(File(result).exists())
        // ⚠ A folder that is there and cannot be listed may name anything: nothing goes.
        val drafts = File(app.filesDir, "drafts")
        val aside = File(app.filesDir, "drafts_aside")
        flows.delete("mine")
        assertTrue(drafts.renameTo(aside) && drafts.createNewFile())
        assertEquals("a folder that will not list", 0, PickedFiles.sweep(app, later))
        assertTrue(drafts.delete() && aside.renameTo(drafts))
        assertEquals("its flow was deleted", 1, PickedFiles.sweep(app, later))
        assertFalse(File(saved).exists())
        assertTrue("the canvas's own stays", File(canvas).isFile)
    }

    @Test
    fun aPicksNameAndHash() {
        assertEquals("my photo (1).jpg".replace("(", "_").replace(")", "_"), PickedFiles.safeName("DCIM/my photo (1).jpg"))
        assertEquals("猫の絵.png", PickedFiles.safeName("猫の絵.png"))
        assertEquals("file", PickedFiles.safeName(".."))
        assertEquals("the extension is kept", 60, PickedFiles.safeName("a".repeat(300) + ".mp4").also { assertTrue(it.endsWith(".mp4")) }.length)
        val a = PickedFiles.bring(app, document("video.mp4", bytes(50, 1)))
        val b = PickedFiles.bring(app, document("video.mp4", bytes(50, 2)))
        fun address(p: String) = Value.Video(p, 1, 8, 8, "poster").address()
        assertNotEquals("two clips of one name are two clips to a render's cache", address(a), address(b))
        assertEquals("a render's own clip is still its file name", "wan_1.mp4", address("/cache/video/wan_1.mp4"))
        assertNull(PickedFiles.hashIn("/cache/video/wan_1.mp4"))
        assertEquals("a song's path opens as a file", "file", PickedFiles.uriOf("/data/picked/my song.mp3").scheme)
        assertEquals("an older flow's address as it is", "content", PickedFiles.uriOf("content://picked/a").scheme)
    }

    /** ⭐ Through a real picker: what lands on the node is the copy, not the address. */
    @Test
    fun aPickerLandsTheCopy() {
        val b = bytes(3_000)
        val uri = document("song.mp3", b)
        val owner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry = object : ActivityResultRegistry() {
                override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
                    dispatchResult(requestCode, uri)
                }
            }
        }
        var landed: String? = null
        rule.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
                NightmareTheme { SongPicker(current = "", onPicked = { landed = it }, onClear = {}) }
            }
        }
        rule.onNodeWithText(app.getString(R.string.music_cover_choose)).performClick()
        for (i in 0 until 300) {
            shadowOf(Looper.getMainLooper()).idle()
            if (landed != null) break
            Thread.sleep(10)
        }
        assertArrayEquals("landed $landed", b, File(landed!!).readBytes())
        assertEquals("no grant is held", emptyList<Uri>(), grants)
    }

    /** A document whose bytes come only once [gate] opens, as a cloud drive's do. */
    private fun waiting(name: String, bytes: ByteArray, gate: CountDownLatch): Uri {
        val uri = Uri.parse("content://picked/$name")
        shadowOf(app.contentResolver).registerInputStreamSupplier(uri) {
            gate.await(20, TimeUnit.SECONDS)
            bytes.inputStream()
        }
        return uri
    }

    private fun until(what: String, done: () -> Boolean) {
        for (i in 0 until 500) {
            shadowOf(Looper.getMainLooper()).idle()
            if (done()) return
            Thread.sleep(10)
        }
        throw AssertionError("never: $what")
    }

    /** ⚠ A cancelled pick ends only when its drive answers: it must not land, nor hide the next pick's dialog. */
    @Test
    fun aCancelledPickNeitherLandsNorHidesTheNextOnesDialog() {
        val first = CountDownLatch(1)
        val second = CountDownLatch(1)
        val landed = mutableListOf<String>()
        val copy = PickCopy(app, "a")
        try {
            copy.bring(listOf(waiting("one.jpg", bytes(100, 1), first))) { landed += it }
            shadowOf(Looper.getMainLooper()).idleFor(400, TimeUnit.MILLISECONDS)
            assertTrue("a slow copy shows", copy.showing)
            copy.cancel()
            assertFalse(copy.showing)
            copy.bring(listOf(waiting("two.jpg", bytes(100, 2), second))) { landed += it }
            shadowOf(Looper.getMainLooper()).idleFor(400, TimeUnit.MILLISECONDS)
            assertTrue("the next one shows", copy.showing)
            first.countDown()
            for (i in 0 until 30) {
                shadowOf(Looper.getMainLooper()).idle()
                assertTrue("the cancelled one hid it", copy.showing)
                Thread.sleep(10)
            }
            second.countDown()
            until("the second lands") { landed.isNotEmpty() }
            assertEquals("two.jpg", File(landed.single()).name)
            until("its dialog goes") { !copy.showing }
        } finally {
            first.countDown()
            second.countDown()
        }
    }

    /** ⚠ Turning the phone makes the page anew: the copy under way keeps its dialog and its Cancel. */
    @Test
    fun aCopyUnderWayIsFoundAgainWhenThePageIsMadeAnew() {
        val gate = CountDownLatch(1)
        val tester = StateRestorationTester(rule)
        var copy: PickCopy? = null
        var landed: String? = null
        tester.setContent { NightmareTheme { copy = rememberPickCopy() } }
        try {
            rule.runOnIdle { copy!!.bring(listOf(waiting("clip.mp4", bytes(100), gate))) { landed = it.first() } }
            val before = copy
            tester.emulateSavedInstanceStateRestore()
            rule.runOnIdle { assertSame(before, copy) }
        } finally { gate.countDown() }
        until("it lands") { landed != null }
        assertEquals("clip.mp4", File(landed!!).name)
    }

    /** ⭐ `sent/` (shared pictures, Send to a flow, the chat's) by the same rule. It was never cleaned at all. */
    @Test
    fun aSentPictureIsDeletedOnlyWhenNothingNamesIt() {
        val dir = File(app.filesDir, "sent").apply { mkdirs() }
        fun sent(name: String) = File(dir, name).apply { writeBytes(bytes(100)) }
        val inFlow = sent("sent_1700000000001.png")
        val inDraft = sent("shared_1700000000002_0.img")
        val inResult = sent("agent_${"a1".repeat(12)}.png")
        val inApi = sent("sent_1700000000004.png")
        val loose = listOf(sent("sent_1700000000005.png"), sent("shared_1700000000005_1.img"), sent("agent_${"b2".repeat(12)}.png"))
        val notOurs = sent("holiday.png")
        val flows = WorkflowStore(File(app.filesDir, "workflows"))
        flows.save("mine", flow(inFlow.path), NODE_TYPES)
        WorkflowStore(File(app.filesDir, "drafts")).save("img2img", flow(inDraft.path), NODE_TYPES)
        val bmp = android.graphics.Bitmap.createBitmap(8, 8, android.graphics.Bitmap.Config.ARGB_8888)
        ResultsStore(File(app.filesDir, "results")).keep(bmp, null, flow(inResult.path), NODE_TYPES, "1", null, "p")
        ResultsStore(File(app.filesDir, "api/results")).keep(bmp, null, flow(inApi.path), NODE_TYPES, "1", null, "p")
        val later = System.currentTimeMillis() + day + 60_000

        assertEquals("nothing in its first day", 0, PickedFiles.sweep(app))
        // ⚠ A flow that cannot be read may name any of them: nothing goes. (A folder where the file should be cannot be read as one.)
        val drafts = File(app.filesDir, "drafts")
        val aside = File(app.filesDir, "drafts_aside")
        assertTrue(drafts.renameTo(aside) && drafts.createNewFile())
        assertEquals("a folder that will not list", 0, PickedFiles.sweep(app, later))
        assertTrue(drafts.delete() && aside.renameTo(drafts))

        assertEquals("every one nothing names", loose.size, PickedFiles.sweep(app, later))
        assertTrue(loose.none { it.exists() })
        for (f in listOf(inFlow, inDraft, inResult, inApi, notOurs)) assertTrue("${f.name} stays", f.isFile)
        flows.delete("mine")
        assertEquals("its flow was deleted", 1, PickedFiles.sweep(app, later))
        assertFalse(inFlow.exists())
    }
}
