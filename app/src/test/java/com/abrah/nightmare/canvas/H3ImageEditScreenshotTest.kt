package com.abrah.nightmare.canvas

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import com.abrah.nightmare.NODE_TYPES
import com.abrah.nightmare.Node
import com.abrah.nightmare.SdSampler
import com.abrah.nightmare.sources
import com.abrah.nightmare.ui.NightmareTheme
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * ⭐ GitHub #149: the MiniMax H3 Image edit sheet with its photo and a reference. The note says the size an edit needs, and the
 * Reference tab's size is the short edge the engine reads (1024, 1536, 2048), with no "encoded at your output size" warning.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class H3ImageEditScreenshotTest {
    @Test fun sheet() = shoot("inspector-h3image-edit", null)
    /** ⚠ A tall screen: the popup's tab is drawn under the sheet here, and its size control is what this pins. */
    @Config(qualifiers = "w411dp-h1700dp-xxhdpi")
    @Test fun referenceTab() = shoot("h3image-popup-reference", 1)

    private fun shoot(name: String, tab: Int?) = captureRoboImage(filePath = com.abrah.nightmare.goldenPath(this, name)) {
        NightmareTheme(darkTheme = true) {
            Surface(Modifier.fillMaxSize()) {
                NodeInspectorBody(
                    nodeId = "edit",
                    node = Node(
                        "edit", SdSampler.H3IMAGE.name,
                        params = mapOf("model" to "minimax_h3_image", "steps" to "6", "seed" to "0", "width" to "1536", "height" to "1536"),
                        inputs = sources("image" to "photo", "reference" to "ref", "prompt" to "prompt"),
                    ),
                    type = NODE_TYPES[SdSampler.H3IMAGE.name],
                    onSetParam = { _, _, _ -> }, onDelete = {}, onReset = {},
                    cropSource = stripeSource(300, 220),
                    refSource = stripeSource(200, 320),
                    inlinePopupTab = tab,
                )
            }
        }
    }
}
