package com.abrah.nightmare

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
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

/** ⭐ The eye in a fullscreen viewer's corner lay on the seed's lock (2026-12-22): nothing may touch it, at any width or seed. */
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

    private fun check(name: String, lock: Boolean, seed: Boolean = true, content: @Composable () -> Unit) {
        rule.setContent { NightmareTheme(darkTheme = true) { content() } }
        rule.waitForIdle()
        val eye = rule.onNodeWithContentDescription(text(R.string.viewer_hide_buttons)).fetchSemanticsNode()
        val others = rule.onAllNodes(
            SemanticsMatcher("a button or a text") {
                SemanticsActions.OnClick in it.config || SemanticsProperties.Text in it.config
            },
            useUnmergedTree = true,
        ).fetchSemanticsNodes().filter { it.boundsInRoot != eye.boundsInRoot && it.boundsInRoot.height < 200f }
        val hit = others.filter { it.boundsInRoot.overlaps(eye.boundsInRoot) }
        assertEquals("on the eye", emptyList<String>(), hit.map { "${it.config} ${it.boundsInRoot}" })
        // ⚠ The control: the pills' own buttons are among what was looked at, whole and on the screen.
        val root = rule.onRoot().fetchSemanticsNode().boundsInRoot
        // ⭐ Centred on the SCREEN, not on what the eye leaves of it (the user, 2026-12-22).
        val pills = rule.onNodeWithTag("viewer-pills", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertEquals("$pills in $root", root.center.x, pills.center.x, 1f)
        assertTrue("$pills on the eye ${eye.boundsInRoot}", !pills.overlaps(eye.boundsInRoot))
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

    private fun results(name: String, seed: String?) = check(name, lock = false, seed = seed != null) {
        val r = Result(id = "r1", savedAt = 0L, seed = seed, model = "m", prompt = "p", width = 1024, height = 1024)
        ResultViewer(
            items = listOf(r, r.copy(id = "r2")), startIndex = 0, imageFor = { picture }, detailsFor = { emptyList() },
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
}
