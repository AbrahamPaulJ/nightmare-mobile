package com.abrah.nightmare

import android.net.Uri
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.canvas.Pt
import com.abrah.nightmare.canvas.Workflow
import com.abrah.nightmare.canvas.WorkflowStore
import com.abrah.nightmare.canvas.toJson
import java.io.File
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * ⭐ Review four, the owner's call (2026-12-24): an autosaved flow that cannot be read at start is copied once beside the
 * autosave, as `current.json.unreadable`, before anything writes over it. The restore left such a file "alone", and the
 * first edit of the starter flow was then autosaved over it: whatever it held was gone for good.
 */
@RunWith(RobolectricTestRunner::class)
class UnreadableAutosaveTest {

    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()

    /** The same directory [HarnessViewModel] keeps its own store in. */
    private val dir get() = File(app.filesDir, "workflows")
    private fun store() = WorkflowStore(dir)
    private val autosave get() = File(dir, "current.json")
    private val copy get() = File(dir, "current.json.unreadable")

    private fun mine(uri: String? = null) = Workflow(
        Graph(
            listOf(Node("only_mine", "sd.clip_encode", mapOf("prompt" to "kept", "negative" to ""))) +
                listOfNotNull(uri?.let { Node("image", LoadImageNode.name, params = mapOf("uri" to it)) }),
        ),
        mapOf("only_mine" to Pt(12f, 34f)),
    )

    /** A flow file cut short: most of a flow, and not one the app opens. */
    private fun cutShort(): String = mine().toJson(NODE_TYPES).let { it.dropLast(it.length / 3) }

    /** The starter flow's prompt as the autosave holds it; null while the autosave does not open. */
    private fun savedPrompt(): String? =
        runCatching { store().load("current") }.getOrNull()?.workflow?.graph?.byId?.get("prompt")?.params?.get("prompt")

    private fun leave(text: String) {
        dir.mkdirs()
        autosave.writeText(text)
        assertTrue("the control: this file must not open", runCatching { store().load("current") }.isFailure)
    }

    @org.junit.After
    fun noRunLeftOver() {
        BackendIdle.resetForTest()
        RunWakeLock.resetForTest()
    }

    /** ⚠ Repeatedly: the restore hops to IO and back to Main, which Robolectric leaves paused ([WorkflowRestoreTest]). */
    private fun settle() {
        repeat(50) {
            shadowOf(android.os.Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
        shadowOf(android.os.Looper.getMainLooper()).idle()
    }

    /** ⚠ A bounded wait that drains Main as [settle] does: the read and the copy are two hops to IO and back. */
    private fun until(done: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 10_000
        while (!done() && System.currentTimeMillis() < deadline) {
            shadowOf(android.os.Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
    }

    @Test
    fun theFlowThatWouldNotReadIsKeptAsideBeforeTheFirstEditIsSavedOverIt() {
        val held = cutShort()
        leave(held)
        val vm = HarnessViewModel(app)
        vm.restoreWorkflow()
        until { copy.isFile }
        settle()
        assertTrue("kept aside as soon as it would not read", copy.isFile)
        assertEquals("as it was", held, copy.readText())

        // The canvas holds the starter flow; its first edit is autosaved over the file.
        vm.editCanvas { s -> s.setParam("prompt", "prompt", "typed after the start") }
        vm.flushAutosave()
        settle()
        assertEquals("the control: the autosave is the canvas again", "typed after the start", savedPrompt())
        assertEquals("what it replaced is still there, whole", held, copy.readText())
        assertFalse("and it is not offered as a flow", store().saved().any { "unreadable" in it.name })
        vm.viewModelScope.cancel()
    }

    /** ⚠ An edit that waited for the restore is replayed the moment it lands, and saved 150 ms later: the copy comes first. */
    @Test
    fun anEditThatWaitedForTheRestoreDoesNotBeatTheCopy() {
        val held = cutShort()
        leave(held)
        val vm = HarnessViewModel(app)
        vm.editAfterRestore { s -> s.setParam("prompt", "prompt", "typed while it was read") }
        vm.restoreWorkflow()
        // ⚠ Watched by its length and read once it has changed: a file held open cannot be replaced on Windows, where
        // these tests also run, and a save that met this test's own read would be lost.
        until { autosave.length() != held.length.toLong() }
        until { savedPrompt() == "typed while it was read" }
        assertEquals("the control: the waiting edit was saved over the file", "typed while it was read", savedPrompt())
        assertTrue(copy.isFile)
        assertEquals(held, copy.readText())
        vm.viewModelScope.cancel()
    }

    /** ⚠ Once. A later unreadable file may be the emptier one, and must not replace the copy that holds a flow. */
    @Test
    fun aCopyThatIsThereIsNotReplacedByALaterUnreadableFile() {
        val s = store()
        leave("first {")
        assertEquals(copy, s.keepUnreadable("current"))
        assertEquals("first {", copy.readText())
        assertEquals("copied, not moved: the file itself is only ever read", "first {", autosave.readText())

        autosave.writeText("second {")
        assertNull("only once", s.keepUnreadable("current"))
        assertEquals("first {", copy.readText())
        assertEquals("second {", autosave.readText())
        assertEquals("nothing half-made is left beside them", setOf("current.json", "current.json.unreadable"), dir.list().orEmpty().toSet())
    }

    @Test
    fun aFileThatHoldsNothingIsNotTheOneCopy() {
        val s = store()
        assertNull("no file at all", s.keepUnreadable("current"))
        dir.mkdirs()
        autosave.writeText("")
        assertNull("an empty file", s.keepUnreadable("current"))
        // ⚠ What a save cut off by a power loss can leave: the length of a flow, and nothing in it.
        autosave.writeBytes(ByteArray(4096))
        assertNull("nothing but zero bytes", s.keepUnreadable("current"))
        autosave.writeText(" \n\t\r\n")
        assertNull("nothing but blanks", s.keepUnreadable("current"))
        assertFalse(copy.exists())
        autosave.writeText("{ cut short")
        assertNotNull("the next one that holds something is kept", s.keepUnreadable("current"))
        assertEquals("{ cut short", copy.readText())
    }

    /** ⚠ The Flows tab lists, opens, renames and deletes by name: no name reaches the copy, and none trips over it. */
    @Test
    fun theCopyIsNeverAFlowAndTheFlowListLeavesItAlone() {
        val s = store()
        s.save("alpha", mine(), NODE_TYPES)
        s.save("beta", mine(), NODE_TYPES)
        leave("{ cut short")
        assertNotNull(s.keepUnreadable("current"))

        assertEquals(setOf("alpha", "beta"), s.saved().map { it.name }.toSet())
        assertNotNull("not a name a flow can have", s.validName("current.json.unreadable"))
        assertNull("nor one that opens as a flow", s.load("current.json.unreadable"))
        assertNull(s.rename("alpha", "gamma"))
        // The whole list is deleted, one by one, as the tab does it.
        s.saved().forEach { s.delete(it.name) }
        assertEquals(emptyList<String>(), s.saved().map { it.name })
        assertEquals("deleting every flow does not take it", "{ cut short", copy.readText())
    }

    /**
     * ⚠ The copies of picked pictures are deleted when no flow names them any more ([PickedFiles.sweep]). The kept file
     * still names its own, so they stay beside it after the autosave has been written over.
     */
    @Test
    fun thePicturesTheKeptFlowNamesAreNotSweptAway() {
        val uri = Uri.parse("content://picked/p1.jpg")
        shadowOf(app.contentResolver).registerInputStreamSupplier(uri) { ByteArray(100) { (it * 7).toByte() }.inputStream() }
        val picture = PickedFiles.bring(app, uri)
        assertTrue("the control: the pick was copied into the app", File(picture).isFile)

        val s = store()
        // ⚠ Its last brace gone: every name it holds is still in it.
        leave(mine(picture).toJson(NODE_TYPES).trimEnd().dropLast(1))
        assertNotNull(s.keepUnreadable("current"))
        // The save that follows: a canvas that names no picture.
        s.save("current", mine(), NODE_TYPES)

        val later = System.currentTimeMillis() + PickedFiles.UNNAMED_MS + 60_000
        assertEquals("still named, by the copy", 0, PickedFiles.sweep(app, later))
        assertTrue(File(picture).isFile)
        // ⚠ The control: without the copy nothing names it, and it goes.
        assertTrue(copy.delete())
        assertEquals(1, PickedFiles.sweep(app, later))
        assertFalse(File(picture).exists())
    }
}
