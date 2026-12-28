package com.abrah.nightmare.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.sp
import com.abrah.nightmare.FastIdle
import com.abrah.nightmare.goldenPath
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** ⭐ [StudioTextField] takes back what material3 1.5 added above a label, and nothing else. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class StudioTextFieldTest {

    @get:Rule(order = FastIdle.OUTER)
    val fastIdle = FastIdle()

    @get:Rule
    val rule = createComposeRule()

    /** ⚠ Each tag sits on a box AROUND the field: the field's own node still counts the 1dp that was taken back. */
    private fun check(font: Float, golden: String) {
        var room = 0f
        rule.setContent {
            val d = LocalDensity.current
            room = with(Density(d.density, font)) { 18.sp.toDp().value / 2 - 8.sp.toDp().value }
            CompositionLocalProvider(LocalDensity provides Density(d.density, font)) {
                NightmareTheme(darkTheme = true) {
                    Surface {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            val w = Modifier.fillMaxWidth()
                            Box(w.testTag("label")) { StudioTextField("a lighthouse", {}, w, label = { Text("Group name") }) }
                            Box(w.testTag("empty")) { StudioTextField("", {}, w, label = { Text("Group name") }, singleLine = true) }
                            Box(w.testTag("error")) {
                                StudioTextField(
                                    "12x", {}, w, label = { Text("Group size") }, isError = true,
                                    supportingText = { Text("Only whole numbers, 1 to 9, please") },
                                )
                            }
                            Box(w.testTag("plain")) { StudioTextField("a lighthouse", {}, w, placeholder = { Text("Search") }) }
                            Box(w.testTag("material")) { OutlinedTextField("a lighthouse", {}, w, label = { Text("Group name") }) }
                            Box(w.testTag("material plain")) { OutlinedTextField("a lighthouse", {}, w) }
                        }
                    }
                }
            }
        }
        rule.waitForIdle()
        fun h(tag: String) = rule.onNodeWithTag(tag).getUnclippedBoundsInRoot().height
        assertEquals("half of our 18sp line less the 8sp of 1.3.1", room, (h("material") - h("label")).value, 0.4f)
        assertEquals("a field with no label is left alone", h("material plain").value, h("plain").value, 0.01f)
        for (t in listOf("label", "empty", "error", "plain")) assertTrue("$t is ${h(t)} tall", h(t) >= 48.dp)
        rule.onRoot().captureRoboImage(goldenPath(this, golden))
    }

    @Test
    fun atTheNormalSize() = check(1f, "text-field")

    @Test
    fun atTwiceTheFontSize() = check(2f, "text-field-font2")
}
