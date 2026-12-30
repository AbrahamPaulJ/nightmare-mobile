package com.abrah.nightmare

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import com.abrah.nightmare.canvas.CompareWith
import com.abrah.nightmare.canvas.CropRect
import com.abrah.nightmare.canvas.FullscreenImage
import com.abrah.nightmare.canvas.SeedLock
import com.abrah.nightmare.ui.NightmareTheme
import com.abrah.nightmare.canvas.Result
import com.abrah.nightmare.ui.ResultViewer
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** ⭐ The eye in a fullscreen viewer's corner lay on the seed's lock (2026-12-22): nothing may touch it, nor Back beside it, at any width or seed. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w320dp-h640dp-xhdpi")
class ViewerCornerTest {

    @get:Rule(order = FastIdle.OUTER)
    val fastIdle = FastIdle()

    @get:Rule
    val rule = createComposeRule()

    private val seed = "1521459070"
    private val longest = "18446744073709551615"
    private val picture = android.graphics.Bitmap.createBitmap(64, 64, android.graphics.Bitmap.Config.ARGB_8888)
        .apply { eraseColor(android.graphics.Color.rgb(40, 160, 90)) }.asImageBitmap()

    private fun text(id: Int) = androidx.test.core.app.ApplicationProvider
        .getApplicationContext<android.content.Context>().getString(id)

    private fun check(name: String, lock: Boolean, seed: Boolean = true, count: String? = null, content: @Composable () -> Unit) {
        rule.setContent { NightmareTheme(darkTheme = true) { content() } }
        rule.waitForIdle()
        val eye = rule.onNodeWithContentDescription(text(R.string.viewer_hide_buttons)).fetchSemanticsNode()
        // ⭐ Back is the eye's twin, directly left of it.
        val back = rule.onNodeWithContentDescription(text(R.string.mb_back)).fetchSemanticsNode().boundsInRoot
        assertEquals("$back beside ${eye.boundsInRoot}", eye.boundsInRoot.translate(-eye.boundsInRoot.width, 0f), back)
        val others = rule.onAllNodes(
            SemanticsMatcher("a button or a text") {
                SemanticsActions.OnClick in it.config || SemanticsProperties.Text in it.config
            },
            useUnmergedTree = true,
        ).fetchSemanticsNodes().filter { it.boundsInRoot != eye.boundsInRoot && it.boundsInRoot != back && it.boundsInRoot.height < 200f }
        val hit = others.filter { it.boundsInRoot.overlaps(eye.boundsInRoot) || it.boundsInRoot.overlaps(back) }
        assertEquals("on the eye or on Back", emptyList<String>(), hit.map { "${it.config} ${it.boundsInRoot}" })
        // ⚠ The control: the pills' own buttons are among what was looked at, whole and on the screen.
        val root = rule.onRoot().fetchSemanticsNode().boundsInRoot
        // ⭐ Centred on the SCREEN, not on what the eye leaves of it (the user, 2026-12-22).
        val pills = rule.onNodeWithTag("viewer-pills", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertEquals("$pills in $root", root.center.x, pills.center.x, 1f)
        assertTrue("$pills on Back $back or the eye ${eye.boundsInRoot}", !pills.overlaps(eye.boundsInRoot) && !pills.overlaps(back))
        // ⭐ …and so is the page's number.
        count?.let { n ->
            val at = rule.onNode(androidx.compose.ui.test.hasText(n), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            assertEquals("$at in $root", root.center.x, at.center.x, 1f)
        }
        val wanted = if (!seed) emptyList() else listOf(R.string.inspector_cd_copy_seed) + if (lock) listOf(R.string.inspector_cd_keep_seed) else emptyList()
        for (id in wanted) {
            val b = rule.onNodeWithContentDescription(text(id)).fetchSemanticsNode().boundsInRoot
            assertTrue("${text(id)} $b", b.width >= 72f && b.right <= root.right && !b.overlaps(eye.boundsInRoot))
        }
        rule.onRoot().captureRoboImage(goldenPath(this, name))
    }

    private fun canvas(name: String, seed: String?) = check(name, lock = true, seed = seed != null) {
        FullscreenImage(
            picture, onDismiss = {}, onSave = {}, seed = seed, seedLock = seed?.let { SeedLock("s", false, it) }, hasSampler = true,
            compare = CompareWith(picture, CropRect(0f, 0f, 1f, 1f)),
        )
    }

    private fun results(name: String, seed: String?) = check(name, lock = false, seed = seed != null, count = "1 / 167") {
        val r = Result(id = "r1", savedAt = 0L, seed = seed, model = "m", prompt = "p", width = 1024, height = 1024)
        ResultViewer(
            items = List(167) { r.copy(id = "r$it") }, startIndex = 0, imageFor = { picture }, detailsFor = { emptyList() },
            onDismiss = {}, onOpenFlow = {}, onDelete = {},
        )
    }

    @Test @Config(qualifiers = "w411dp-h891dp-xhdpi") fun canvas411NoSeed() = canvas("viewer-corner-411-noseed", null)
    @Test @Config(qualifiers = "w411dp-h891dp-xhdpi") fun results411NoSeed() = results("viewer-corner-results-411-noseed", null)
    @Test @Config(qualifiers = "w411dp-h891dp-xhdpi") fun canvas411() = canvas("viewer-corner-411", seed)
    @Test @Config(qualifiers = "w411dp-h891dp-xhdpi") fun results411() = results("viewer-corner-results-411", seed)
    @Test fun canvas320() = canvas("viewer-corner-320", seed)
    @Test fun canvas320Long() = canvas("viewer-corner-320-long", longest)
    @Test @Config(qualifiers = "w360dp-h780dp-xhdpi") fun canvas360() = canvas("viewer-corner-360", seed)
    @Test @Config(qualifiers = "w360dp-h780dp-xhdpi") fun canvas360Long() = canvas("viewer-corner-360-long", longest)
    @Test @Config(qualifiers = "w384dp-h832dp-xhdpi") fun canvas384() = canvas("viewer-corner-384", seed)
    @Test fun results320() = results("viewer-corner-results-320", seed)
    @Test fun results320Long() = results("viewer-corner-results-320-long", longest)
    @Test @Config(qualifiers = "w360dp-h780dp-xhdpi") fun results360() = results("viewer-corner-results-360", seed)

    /** ⭐ (the user, 2026-12-31) Back closes the viewer as the phone's does. Hidden with the others, and the eye does not move. */
    private fun backCloses(viewer: @Composable (onDismiss: () -> Unit) -> Unit) {
        var closed = 0
        rule.setContent { NightmareTheme(darkTheme = true) { viewer { closed++ } } }
        fun eye(hint: Int) = rule.onNodeWithContentDescription(text(hint))
        val at = eye(R.string.viewer_hide_buttons).fetchSemanticsNode().boundsInRoot
        eye(R.string.viewer_hide_buttons).performClick()
        rule.waitForIdle()
        rule.onNodeWithContentDescription(text(R.string.mb_back)).assertDoesNotExist()
        assertEquals(at, eye(R.string.viewer_show_buttons).fetchSemanticsNode().boundsInRoot)
        eye(R.string.viewer_show_buttons).performClick()
        rule.waitForIdle()
        assertEquals("the control: the eye closes nothing", 0, closed)
        rule.onNodeWithContentDescription(text(R.string.mb_back)).performClick()
        rule.waitForIdle()
        assertEquals(1, closed)
    }

    private fun canvasBack(video: String? = null) = backCloses { FullscreenImage(picture, onDismiss = it, onSave = {}, seed = seed, videoPath = video, compare = CompareWith(picture, CropRect(0f, 0f, 1f, 1f))) }

    private fun resultsBack() = backCloses {
        ResultViewer(
            items = List(2) { n -> Result(id = "r$n", savedAt = 0L, seed = seed, model = "m", prompt = "p", width = 64, height = 64) }, startIndex = 0,
            imageFor = { picture }, detailsFor = { emptyList() }, onDismiss = it, onOpenFlow = {}, onDelete = {},
        )
    }

    @Test fun backClosesTheCanvasViewer() = canvasBack()
    @Test fun backClosesAClip() = canvasBack(video = "/no/such/clip.mp4")
    @Test @Config(qualifiers = "w640dp-h360dp-land-xhdpi") fun backClosesTheCanvasViewerSideways() = canvasBack()
    @Test fun backClosesResults() = resultsBack()
    @Test @Config(qualifiers = "w640dp-h360dp-land-xhdpi") fun backClosesResultsSideways() = resultsBack()

    /** ⭐ "1 / 3": above the information, clear of the picture and the eye, gone with the other controls and with a single look. */
    private fun lookCount(name: String, w: Int, h: Int) {
        val pic = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888).apply { eraseColor(GREEN) }.asImageBitmap()
        var count by androidx.compose.runtime.mutableIntStateOf(3)
        lateinit var view: android.view.View
        rule.setContent {
            view = androidx.compose.ui.platform.LocalView.current
            NightmareTheme(darkTheme = true) {
                FullscreenImage(
                    pic, onDismiss = {}, onSave = {}, seed = seed, seedLock = SeedLock("s", false, seed), hasSampler = true,
                    looks = com.abrah.nightmare.canvas.LooksNav(0, count),
                )
            }
        }
        rule.waitForIdle()
        val look = rule.onNodeWithTag("viewer-look", useUnmergedTree = true)
        val at = look.fetchSemanticsNode().boundsInRoot
        assertEquals("the number alone", 1, rule.onAllNodes(androidx.compose.ui.test.hasText("1 / 3"), useUnmergedTree = true).fetchSemanticsNodes().size)
        val size = rule.onAllNodes(androidx.compose.ui.test.hasText("${w}x$h"), useUnmergedTree = true).fetchSemanticsNodes().single().boundsInRoot
        assertTrue("$at above the size $size", at.bottom <= size.top)
        val eye = rule.onNodeWithContentDescription(text(R.string.viewer_hide_buttons)).fetchSemanticsNode().boundsInRoot
        assertTrue("$at on the eye $eye", !at.overlaps(eye))
        val drawn = android.graphics.Bitmap.createBitmap(view.rootView.width, view.rootView.height, android.graphics.Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { view.rootView.draw(android.graphics.Canvas(drawn)) }
        val px = IntArray(drawn.width * drawn.height).also { drawn.getPixels(it, 0, drawn.width, 0, 0, drawn.width, drawn.height) }
        val green = px.indices.filter { px[it] == GREEN }
        assertTrue("no picture drawn", green.isNotEmpty())
        val picture = androidx.compose.ui.geometry.Rect(
            green.minOf { it % drawn.width }.toFloat(), green.minOf { it / drawn.width }.toFloat(),
            green.maxOf { it % drawn.width } + 1f, green.maxOf { it / drawn.width } + 1f,
        )
        assertTrue("$at on the picture $picture", !at.overlaps(picture))
        rule.onRoot().captureRoboImage(goldenPath(this, name))
        count = 1
        rule.waitForIdle()
        look.assertDoesNotExist()
        count = 3
        rule.waitForIdle()
        look.assertExists()
        rule.onNodeWithContentDescription(text(R.string.viewer_hide_buttons)).performClick()
        rule.waitForIdle()
        look.assertDoesNotExist()
    }

    @Test @Config(fontScale = 2f) fun lookCount320LargeFont() = lookCount("viewer-look-320-font2", 64, 64)
    @Test @Config(qualifiers = "w360dp-h780dp-xhdpi") fun lookCountTallPicture() = lookCount("viewer-look-360-tall", 64, 256)
    @Test @Config(qualifiers = "w780dp-h360dp-land-xhdpi") fun lookCountSideways() = lookCount("viewer-look-sideways", 64, 64)

    private companion object { val GREEN = android.graphics.Color.rgb(40, 160, 90) }
}
