package com.abrah.nightmare.canvas

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import com.abrah.nightmare.FastIdle
import com.abrah.nightmare.ui.DefaultZoom
import com.abrah.nightmare.ui.NightmareTheme
import com.abrah.nightmare.ui.Zoomed
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** ⭐ The icons over a result: the area each takes lies round the icon that is drawn and over no other, at full size and at half. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w384dp-h832dp-xxhdpi")
class IconAreasTest {
    @get:Rule(order = FastIdle.OUTER)
    val fastIdle = FastIdle()

    @get:Rule
    val rule = createComposeRule()

    private fun check(zoom: DefaultZoom) {
        rule.setContent {
            NightmareTheme(darkTheme = true) {
                Zoomed(zoom) {
                    Row(Modifier.padding(horizontal = 40.dp, vertical = 60.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        PictureActions(
                            tint = Color.White, deleteTint = Color.Red, isClip = false, onDelete = {}, onKeep = {}, onDownload = {}, onShare = {}, onStar = {},
                            kept = false, favourite = false, starKeptTint = Color.Yellow, starIdleTint = Color.Gray, onSendTo = {}, onUpscale = {}, onInfo = {},
                        )
                    }
                }
            }
        }
        rule.waitForIdle()
        val icons = rule.onAllNodes(SemanticsMatcher("can be clicked") { it.config.getOrNull(SemanticsActions.OnClick) != null })
            .fetchSemanticsNodes().sortedBy { it.boundsInRoot.left }
        assertEquals(8, icons.size)
        icons.forEach { assertEquals("$zoom: round its own icon", it.boundsInRoot.center.x, it.touchBoundsInRoot.center.x, 1f) }
        icons.zipWithNext { a, b -> assertTrue("$zoom: ${a.touchBoundsInRoot} lies over ${b.touchBoundsInRoot}", a.touchBoundsInRoot.right <= b.touchBoundsInRoot.left + 1.5f) }
        val least = with(rule.density) { 48.dp.toPx() }
        icons.forEach { assertTrue("$zoom: a finger's height", it.touchBoundsInRoot.height >= least - 1f) }
    }

    @Test fun atFullSize() = check(DefaultZoom.NORMAL)
    @Test fun atHalfSize() = check(DefaultZoom.TWO50)
}
