package com.abrah.nightmare.canvas

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import com.abrah.nightmare.OwnBody
import com.abrah.nightmare.goldenPath
import com.abrah.nightmare.pose.ReadyPose
import com.abrah.nightmare.ui.NightmareTheme
import com.abrah.nightmare.ui.PANEL_PAD
import com.abrah.nightmare.ui.Space
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** ⭐ [KeepBodySwitch] under the ready poses. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class KeepBodyScreenshotTest {
    private fun shoot(name: String, dark: Boolean = true) = captureRoboImage(filePath = goldenPath(this, name)) {
        NightmareTheme(darkTheme = dark) { Surface(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(PANEL_PAD), verticalArrangement = Arrangement.spacedBy(Space.m)) {
                ReadyPoseRow { }
                KeepBodySwitch(mapOf(OwnBody.PARAM to "true"), ReadyPose.WALKING) { _, _ -> }
                KeepBodySwitch(mapOf(OwnBody.PARAM to "false"), ReadyPose.WALKING) { _, _ -> }
                KeepBodySwitch(emptyMap(), null) { _, _ -> error("not drawn without a pose") }
            }
        } }
    }

    @Test @Config(qualifiers = "w412dp-h600dp-xhdpi") fun normal() = shoot("keep-body")
    @Test @Config(qualifiers = "w412dp-h600dp-xhdpi") fun light() = shoot("keep-body-light", dark = false)
    @Test @Config(qualifiers = "ru-w320dp-h600dp-xhdpi") fun narrowRussian() = shoot("keep-body-narrow-ru")
    @Test @Config(qualifiers = "ja-w320dp-h600dp-xhdpi") fun narrowJapanese() = shoot("keep-body-narrow-ja")
}
