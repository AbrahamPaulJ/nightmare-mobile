package com.abrah.nightmare.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.abrah.nightmare.R
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * ⭐ The music cards on a chip whose NPU gets music wrong: ACE-Step runs on the processor and takes longer ([ToolRow.onCpu]), YuE2 does
 * not run ([ToolRow.npuWrong]), installed (only ⋮, to delete it) or not.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class MusicCardTest {

    private fun shoot(name: String) = captureRoboImage(filePath = com.abrah.nightmare.goldenPath(this, name)) {
        NightmareTheme(darkTheme = true) {
            Surface {
                Column(Modifier.padding(12.dp)) {
                    for (onCpu in listOf(false, true)) {
                        val row = ToolRow(label = "Music (ACE-Step 1.5)", bytes = 4_376_000_000, installed = onCpu, onDisk = 4_376_000_000, onCpu = onCpu)
                        AddonCard(
                            title = row.label, detail = androidx.compose.ui.res.stringResource(R.string.music_about), note = musicNote(row.onCpu, row.npuWrong, row.cpuOnly), installed = row.installed, sizeBytes = row.bytes,
                            busy = false, progress = null, onCancel = {}, onInstall = {}, onDelete = {}, onUse = {},
                        )
                    }
                    for (installed in listOf(false, true)) {
                        val row = ToolRow(label = "YuE2 3B", bytes = 4_340_000_000, installed = installed, onDisk = 4_340_000_000, supported = false, npuWrong = true)
                        AddonCard(
                            title = row.label, detail = androidx.compose.ui.res.stringResource(R.string.music_yue_about), note = musicNote(row.onCpu, row.npuWrong, row.cpuOnly), installed = row.installed, sizeBytes = row.bytes,
                            busy = false, progress = null, onCancel = {}, onInstall = null, onDelete = {}, onUse = null,
                            unsupportedNote = if (installed) null else musicNote(row.onCpu, row.npuWrong, row.cpuOnly),
                        )
                    }
                }
            }
        }
    }

    @Test
    fun onTheProcessor() = shoot("music_card_on_cpu")

    @Test
    @Config(qualifiers = "ru-w320dp-h891dp-xhdpi")
    fun onTheProcessorInRussianOnANarrowPhone() = shoot("music_card_on_cpu_ru_narrow")
}
