package com.abrah.nightmare.canvas

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import com.abrah.nightmare.FastIdle
import com.abrah.nightmare.Graph
import com.abrah.nightmare.NODE_TYPES
import com.abrah.nightmare.Node
import com.abrah.nightmare.goldenPath
import com.abrah.nightmare.sources
import com.abrah.nightmare.ui.NightmareTheme
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** ⭐ Krea 2 Identity Edit in Advanced before its first Run: the output's card has the frame of the picture to come, and the card under it makes way. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w384dp-h832dp-xxhdpi")
class OutputFrameLooksTest {
    @get:Rule(order = FastIdle.OUTER) val fastIdle = FastIdle()
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun identityEditBeforeItsFirstRun() {
        val nodes = listOf(
            Node("prompt", "core.prompt", params = mapOf("prompt" to "The same woman in a red raincoat, walking over a bridge in the rain", "negative" to "")),
            Node("image", "core.image"),
            Node("edit", "krea2edit.sample", inputs = sources("prompt" to "prompt", "image" to "image"), params = mapOf("model" to "krea2_identity_edit", "width" to "832", "height" to "1216")),
            Node("output", "core.output", inputs = sources("media" to "edit")),
            // ⭐ A card that stood close under it slides down by the same rule as under a longer prompt.
            Node("next", "core.image"),
        )
        val places = mapOf("prompt" to Pt(20f, 20f), "image" to Pt(20f, 330f), "edit" to Pt(490f, 60f), "output" to Pt(420f, 330f), "next" to Pt(440f, 560f))
        rule.setContent {
            NightmareTheme(darkTheme = true) { GraphCanvas(Workflow(Graph(nodes), places), NODE_TYPES, Viewport(Pt(0f, 200f), 0.46f), Modifier.fillMaxSize()) }
        }
        rule.waitForIdle()
        rule.onRoot().captureRoboImage(goldenPath(this, "canvas-output-frame"))
    }
}
