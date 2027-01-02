package com.abrah.nightmare

import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** ⭐⭐ GitHub #259: an edit with more pictures than a phone is expected to hold is tried, and its log, its error and its shared report say so. */
@RunWith(RobolectricTestRunner::class)
class ManyReferencesTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val said = mutableListOf<String>()
    private val host = WholeRenderHost()
    private val gen3 = DeviceProbe.Caps(75, 8, true, "SM8650", ramBytes = 11_500_000_000L)
    private val elite = gen3.copy(arch = 79, soc = "SM8750")

    @After
    fun chipBack() = DeviceProbe.measuredForTest(null)

    private fun edit(pictures: Int, size: Int = 1024, photo: Int = 64): GraphRun = runBlocking {
        val from = java.io.File(tmp.root, "p$photo.png").apply { writeBytes(ditSolidPng(photo, 64, 0xFF3366AA.toInt())) }.absolutePath
        val ports = (listOf("image", "reference") + SdSampler.EXTRA_REFS).take(pictures)
        val graph = Graph(
                ports.map { Node("n_$it", "core.image", mapOf("uri" to from)) } + Node("prompt", "core.prompt", mapOf("prompt" to "a cat", "negative" to "")) +
                    Node(
                        "sample", SdSampler.QWEN21.name,
                        mapOf("model" to "m", "width" to "$size", "height" to "$size", "steps" to "4", "cfg" to "1.0", "seed" to "1"),
                        ports.associateWith { Source("n_$it") } + ("prompt" to Source("prompt")),
                    ),
            )
        // ⚠ As the app begins every Run ([HarnessOps.runWorkflow]).
        RunFacts.begin(graph)
        Executor(host, android = app).run(graph, onLog = { _, text -> said += text })
    }

    private fun report(message: String?) = ErrorReport.build(app, message, emptyList(), emptyList())
    private val line = "References: 7 pictures in all, more than expected to work on this phone (2)"
    private val words = "7 pictures, more than expected to work on this phone (2)."

    @Test
    fun sevenAreTriedAndTheReportSaysItAtItsTop() {
        DeviceProbe.measuredForTest(gen3)
        val r = edit(7)
        assertNull(r.error)
        assertEquals("all but the base", 6, host.refs.size)
        assertEquals("$said", 1, said.count { words in it })
        for (m in listOf(null, "it failed")) assertEquals(line, report(m).lines()[2])
    }

    @Test
    fun anErrorSaysItToo() {
        DeviceProbe.measuredForTest(gen3)
        host.fail = "generate failed"
        val r = edit(7)
        assertTrue(r.error, "generate failed" in r.error.orEmpty() && words in r.error.orEmpty())
        // ⚠ The next run has only the two that fit, and nothing of it is left.
        val two = edit(2)
        assertFalse(two.error, words in two.error.orEmpty())
        assertFalse("References:" in report("it failed"))
    }

    @Test
    fun aPhoneThatHoldsThemSaysNothing() {
        DeviceProbe.measuredForTest(elite)
        edit(4)
        assertFalse("$said", said.any { "expected to work" in it })
        assertFalse("References:" in report("it failed"))
    }

    /** ⚠ The app's own memory is the other one that can run out, and that error passes the executor by. */
    @Test
    fun aFullAppSaysItToo() {
        DeviceProbe.measuredForTest(gen3)
        val full = OutOfMemoryError("test")
        host.lost = full
        assertEquals(full, runCatching { edit(7) }.exceptionOrNull())
        assertEquals("No memory.\n$words", RunFacts.withReferences(full, "No memory."))
        assertEquals("another error is not its", "No memory.", RunFacts.withReferences(OutOfMemoryError(), "No memory."))
    }

    /** ⚠ Every picture a Run holds is there until it ends: seven photos, and six of them cut out. */
    @Test
    fun theStoreHoldsAWholeEdit() {
        val s = ImageStore()
        val ids = (1..13).map { s.put(android.graphics.Bitmap.createBitmap(4, 4, android.graphics.Bitmap.Config.ARGB_8888), id = "p$it") }
        assertTrue("the base is the oldest", ids.all { it in s })
    }

    /** ⚠ Up to three references go as they are; of more, none over 2048. */
    @Test
    fun manyReferencesAreSentSmaller() {
        assertEquals(listOf(SdSampler.REF_ORIGINAL, "1024", null), listOf(SdSampler.REF_ORIGINAL, "1024", null).map { SdSampler.referenceEdge(Family.QWEN21, it, 3) })
        assertEquals(listOf("2048", "1024", "2048", "2048"), listOf(SdSampler.REF_ORIGINAL, "1024", "4096", null).map { SdSampler.referenceEdge(Family.QWEN21, it, 4) })
        assertEquals("H3 Image reads its own edge, and 1024 for a word of another model", SdSampler.REF_ORIGINAL, SdSampler.referenceEdge(Family.H3IMAGE, SdSampler.REF_ORIGINAL, 4))
        fun longest(pictures: Int): List<Int> {
            edit(pictures, photo = 2400)
            return host.refs.map { b ->
                android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }.also { android.graphics.BitmapFactory.decodeByteArray(b, 0, b.size, it) }.outWidth
            }
        }
        assertEquals(List(3) { 2400 }, longest(4))
        assertEquals(List(4) { 2048 }, longest(5))
    }

    /** ⚠ Ideogram 4.6 reads each reference at its own size, so a small canvas does not make room for eight. */
    @Test
    fun ideogramsPicturesDoNotShrinkWithTheCanvas() {
        fun n(c: DeviceProbe.Caps, side: Int) = SdSampler.expectedPictures(Family.IDEOGRAM46, c.arch, c.ramBytes, side, side)
        assertEquals(4, n(elite, 1024))
        assertEquals(5, n(elite, 512))
        assertEquals("half as large there", 6, n(gen3, 512))
        assertEquals(2, n(elite, 1536))
    }

    /** ⭐ The row's other note is of one more picture: none at the model's own end. */
    @Test
    fun aFullRowSaysNothingOfOneMore() {
        DeviceProbe.measuredForTest(elite)
        assertNull(com.abrah.nightmare.canvas.referenceNote(app, 512, 512, 3, 4, Family.FLUX2, "flux2_klein_4b"))
    }

    @Test
    fun theNumberFollowsPhoneAndSize() {
        fun n(c: DeviceProbe.Caps, w: Int, h: Int, f: Family = Family.QWEN21) = SdSampler.expectedPictures(f, c.arch, c.ramBytes, w, h)
        assertEquals(4, n(elite, 1024, 1024))
        assertEquals(4, n(elite, 832, 1216))
        assertEquals(2, n(gen3, 1024, 1088))
        assertEquals(2, n(elite.copy(ramBytes = 7_500_000_000L), 1024, 1024))
        assertEquals("smaller pictures, more of them", 9, n(elite, 512, 512))
        assertEquals("never past the model's own", 4, n(elite, 512, 512, Family.FLUX2))
        assertEquals("an edit with one reference is not warned about here", 2, n(gen3, 1536, 1536))
        assertNull("its own sum", n(elite, 1536, 1536, Family.H3IMAGE))
    }
}
