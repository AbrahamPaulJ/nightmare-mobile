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
import com.abrah.nightmare.PromptTokens
import com.abrah.nightmare.goldenPath
import com.abrah.nightmare.sources
import com.abrah.nightmare.ui.NightmareTheme
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** ⭐ A whole Inpaint flow in one view, as Abraham had it on 2026-12-31, at 0.2x: with the token counts, which no other picture of the canvas has. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w384dp-h832dp-xxhdpi")
class CanvasFarTest {
    @get:Rule(order = FastIdle.OUTER) val fastIdle = FastIdle()
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Suppress("UNCHECKED_CAST")
    private val counts get() = PromptTokens::class.java.getDeclaredField("cache").apply { isAccessible = true }.get(PromptTokens) as MutableMap<String, Int>

    @After fun forget() { counts -= listOf("ANIMA:$PROMPT", "ANIMA:$NEGATIVE") }

    @Test fun hisFlowFromFar() = flow(0.2f, "canvas-far-inpaint")

    /** ⭐ GitHub #258: between the old end of the zoom and the new one. */
    @Test fun fromTwiceAsFar() = flow(0.09f, "canvas-far-names")
    @Test fun fromTheFarEnd() = flow(CANVAS_MIN_ZOOM, "canvas-far-end")

    private fun flow(zoom: Float, golden: String) {
        counts["ANIMA:$PROMPT"] = 196
        counts["ANIMA:$NEGATIVE"] = 50
        val nodes = listOf(
            Node("prompt", "core.prompt", params = mapOf("prompt" to PROMPT, "negative" to NEGATIVE)),
            Node("image", "core.image"),
            Node("generate", "animadit.inpaint", inputs = sources("prompt" to "prompt", "image" to "image"), params = mapOf("model" to "anima_turbo_1_2b")),
            Node("output", "core.output", inputs = sources("media" to "generate")),
        )
        val places = mapOf("prompt" to Pt(0f, 0f), "image" to Pt(652f, 1130f), "generate" to Pt(1008f, 590f), "output" to Pt(1301f, 830f))
        rule.setContent {
            NightmareTheme(darkTheme = true) {
                GraphCanvas(Workflow(Graph(nodes), places), NODE_TYPES, Viewport(Pt(24f, 24f), zoom), Modifier.fillMaxSize())
            }
        }
        rule.waitForIdle()
        rule.onRoot().captureRoboImage(goldenPath(this, golden))
    }

    private companion object {
        const val PROMPT = "masterpiece, best quality, safe, 1girl, jean \\(genshin impact\\), genshin impact, blonde hair, long hair, ponytail, blue eyes, " +
            "black ribbon, white shirt, blue cape, standing in a garden at noon, looking at the viewer, soft light, detailed background"
        const val NEGATIVE = "worst quality, low quality, lowres, bad anatomy, bad hands, extra fingers, blurry, watermark"
    }
}
