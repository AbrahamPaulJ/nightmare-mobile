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

    private fun edit(pictures: Int, size: Int = 1024): GraphRun = runBlocking {
        val photo = java.io.File(tmp.root, "p.png").apply { writeBytes(ditSolidPng(64, 64, 0xFF3366AA.toInt())) }.absolutePath
        val ports = (listOf("image", "reference") + SdSampler.EXTRA_REFS).take(pictures)
        Executor(host, android = app).run(
            Graph(
                ports.map { Node("n_$it", "core.image", mapOf("uri" to photo)) } + Node("prompt", "core.prompt", mapOf("prompt" to "a cat", "negative" to "")) +
                    Node(
                        "sample", SdSampler.QWEN21.name,
                        mapOf("model" to "m", "width" to "$size", "height" to "$size", "steps" to "4", "cfg" to "1.0", "seed" to "1"),
                        ports.associateWith { Source("n_$it") } + ("prompt" to Source("prompt")),
                    ),
            ),
            onLog = { _, text -> said += text },
        )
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
