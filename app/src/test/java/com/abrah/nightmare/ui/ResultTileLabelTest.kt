package com.abrah.nightmare.ui

import android.app.Application
import android.graphics.Bitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.Graph
import com.abrah.nightmare.Node
import com.abrah.nightmare.canvas.Result
import com.abrah.nightmare.canvas.ResultGroup
import com.abrah.nightmare.canvas.ResultsStore
import com.abrah.nightmare.canvas.Workflow
import com.abrah.nightmare.music.MusicNode
import com.abrah.nightmare.npu.WanVideoNode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * ⭐ Review accessibility-and-small-screens-4: every tile of the Results grid was an unnamed button to TalkBack and its star
 * was silent. It says what it is, its place and its time, and "favourite".
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class ResultTileLabelTest {

    @get:Rule(order = com.abrah.nightmare.FastIdle.OUTER)
    val fastIdle = com.abrah.nightmare.FastIdle()

    @get:Rule
    val rule = createComposeRule()

    @get:Rule
    val tmp = TemporaryFolder()

    private val app = ApplicationProvider.getApplicationContext<Application>()

    private fun result(id: String, at: Long, clip: Boolean = false, song: Boolean = false, star: Boolean = false) =
        Result(id = id, savedAt = at, seed = "1", model = null, prompt = "p", width = 64, height = 64,
            videoPath = if (clip) "/none/$id.mp4" else null, favourite = star, isSong = song)

    private fun time(ms: Long) = android.text.format.DateFormat.getTimeFormat(app).format(java.util.Date(ms))

    @Test
    fun aTileSaysItsKindPlaceTimeAndStar() {
        val now = java.time.LocalDate.of(2026, 12, 24).atTime(18, 0).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        val at = now - 4 * 3_600_000L + 5 * 60_000L
        assertEquals("Picture 3 of 12, today ${time(at)}", resultTileLabel(app, result("a", at), 3, 12, now))
        assertEquals("Video 1 of 2, today ${time(at)}", resultTileLabel(app, result("a", at, clip = true), 1, 2, now))
        assertEquals("Song 1 of 2, today ${time(at)}, favourite", resultTileLabel(app, result("a", at, clip = true, song = true, star = true), 1, 2, now))
        val older = resultTileLabel(app, result("a", at - 3 * 86_400_000L), 3, 12, now)
        assertFalse("not today: $older", "today" in older)
        assertTrue("its date: $older", "2026" in older && older.endsWith(time(at)))
    }

    @Test
    fun everyTileOfTheGridIsNamed() {
        val at = System.currentTimeMillis()
        val results = listOf(result("r0", at), result("r1", at, star = true), result("r2", at, clip = true))
        val thumb = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).asImageBitmap()
        rule.setContent {
            NightmareTheme(darkTheme = true) {
                ResultsScreen(
                    filterState = androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(com.abrah.nightmare.ui.ResultFilter()) },
                    groups = results.map { ResultGroup(null, listOf(it)) },
                    results = results,
                    thumbnailFor = { thumb },
                    onOpenFlow = {},
                    onView = { _, _ -> },
                    onDelete = {},
                    onDiskBytes = 0,
                )
            }
        }
        rule.waitForIdle()
        val said = rule.onAllNodesWithTag(RESULT_THUMB_TAG).fetchSemanticsNodes()
            .map { it.config.getOrNull(SemanticsProperties.ContentDescription) }
        assertEquals(results.mapIndexed { i, r -> listOf(resultTileLabel(app, r, i + 1, 3)) }, said)
        assertTrue("the star is said: ${said[1]}", said[1]!!.single().endsWith("favourite"))
    }

    @Test
    fun aKeptSongIsToldFromAVideoByItsFlow() {
        val store = ResultsStore(tmp.newFolder("results"))
        val mp4 = tmp.newFile("c.mp4").apply { writeBytes(ByteArray(8) { 1 }) }
        val bmp = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        fun kept(type: String, clip: Boolean): Result {
            val flow = Workflow(Graph(listOf(Node("n", type, params = mapOf("prompt" to "music.sample")))), emptyMap())
            return store.read(store.keep(bmp, null, flow, emptyMap(), "1", null, "p", video = mp4.takeIf { clip }).id)!!
        }
        assertTrue(kept(MusicNode.name, true).isSong)
        assertFalse(kept(WanVideoNode.name, true).isSong)
        assertFalse("a picture is never a song", kept(MusicNode.name, false).isSong)
    }
}
