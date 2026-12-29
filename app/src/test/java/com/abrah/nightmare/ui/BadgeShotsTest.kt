package com.abrah.nightmare.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.abrah.nightmare.Family
import com.abrah.nightmare.drawGolden
import com.abrah.nightmare.goldenPath
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** ⭐ One badge of each colour on the three cards it sits on: a plain card, a listed one, the one in use. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class BadgeShotsTest {
    @Test fun light() = shoot("badges-light", false)
    @Test fun dark() = shoot("badges-dark", true)

    @OptIn(ExperimentalLayoutApi::class)
    private fun shoot(name: String, dark: Boolean) = drawGolden(filePath = goldenPath(this, name)) {
        NightmareTheme(darkTheme = dark) {
            val s = MaterialTheme.colorScheme
            Column(Modifier.background(s.surface).padding(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                for (card in listOf(s.surfaceContainer, s.surfaceVariant, s.secondaryContainer)) FlowRow(
                    Modifier.fillMaxWidth().background(card).padding(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    for ((c, f) in Family.entries.groupBy { familyColor(it) }) Badge(f.first().label, c)
                    Badge("Video", VideoColor)
                    Badge("Inpaint", s.primary)
                    Badge("NSFW", s.error)
                    Badge("512×512")
                }
            }
        }
    }
}
