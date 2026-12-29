package com.abrah.nightmare.ui

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** ⭐ Ordinary text stays readable on the card of the model in use, whatever palette the phone hands out. */
class ReadableContainerTest {
    // Android 15's own high-contrast values, then Android 16's normal ones.
    private val highDark = darkColorScheme(
        surfaceContainer = Color(0xFF1E1F25), surfaceContainerHighest = Color(0xFF33343A),
        surfaceVariant = Color(0xFF44464F), secondaryContainer = Color(0xFF8A90A5), onSecondaryContainer = Color(0xFF000000),
        onSurface = Color(0xFFFCFAFF), onSurfaceVariant = Color(0xFFC9CAD4),
    )
    private val highLight = lightColorScheme(
        surfaceContainer = Color(0xFFEEEDF4), surfaceContainerHighest = Color(0xFFE2E2E9),
        surfaceVariant = Color(0xFFE1E2EC), secondaryContainer = Color(0xFF6E7488), onSecondaryContainer = Color(0xFFFFFFFF),
        onSurface = Color(0xFF1A1B20), onSurfaceVariant = Color(0xFF40434B),
    )
    private val normalDark = darkColorScheme(
        surfaceContainer = Color(0xFF1E1F25), surfaceContainerHighest = Color(0xFF33343A),
        surfaceVariant = Color(0xFF44464F), secondaryContainer = Color(0xFF404659), onSecondaryContainer = Color(0xFFDCE2F9),
        onSurface = Color(0xFFE2E2E9), onSurfaceVariant = Color(0xFFC5C6D0),
    )
    private val normalLight = lightColorScheme(
        surfaceContainer = Color(0xFFEEEDF4), surfaceContainerHighest = Color(0xFFE2E2E9),
        surfaceVariant = Color(0xFFE1E2EC), secondaryContainer = Color(0xFFDCE2F9), onSecondaryContainer = Color(0xFF404659),
        onSurface = Color(0xFF1A1B20), onSurfaceVariant = Color(0xFF44464F),
    )

    @Test
    fun aHighContrastPaletteGetsAFillThatOrdinaryTextCanBeReadOn() {
        for (s in listOf(highDark, highLight)) {
            assertTrue(contrast(s.onSurfaceVariant, s.secondaryContainer) < 4.5f)
            val r = s.withReadableContainer()
            for (text in listOf(r.onSurface, r.onSurfaceVariant, r.onSecondaryContainer)) assertTrue(contrast(text, r.secondaryContainer) >= 4.5f)
        }
    }

    @Test
    fun aNormalPaletteIsLeftAlone() {
        for (s in listOf(normalDark, normalLight)) assertSame(s, s.withReadableContainer())
    }

    /** The badge of every family and of video, on a plain card, on a listed one and on the one in use. */
    @Test
    fun aBadgeReadsOnEveryCardInEveryPalette() {
        val colours = com.abrah.nightmare.Family.entries.map { familyColor(it) }.toSet() + VideoColor
        for (s in listOf(highDark, highLight, normalDark, normalLight).map { it.withReadableContainer() }) for (c in colours) {
            val text = s.readableOnTint(c)
            for (card in listOf(s.surfaceContainer, s.surfaceVariant, s.secondaryContainer)) {
                val ratio = contrast(text, c.copy(alpha = 0.16f).compositeOver(card))
                assertTrue("$c on $card: $ratio", ratio >= 4.5f)
            }
        }
    }

    /** ⭐ …and in the app's own light theme, whatever its accent: the family badges were 1.5 to 2.5:1 there. */
    @Test
    fun aBadgeReadsInTheLightThemeOfEveryAccent() {
        val colours = com.abrah.nightmare.Family.entries.map { familyColor(it) }.toSet() + VideoColor
        for (a in com.abrah.nightmare.Prefs.Accent.entries) {
            val s = lightScheme(paletteOf(a))
            for (c in colours + s.primary + s.tertiary + s.error) for (card in listOf(s.surface, s.surfaceContainerLow, s.surfaceContainer, s.surfaceVariant, s.secondaryContainer)) {
                val ratio = contrast(s.readableOnTint(c), c.copy(alpha = 0.16f).compositeOver(card))
                assertTrue("$a: $c on $card: $ratio", ratio >= 4.5f)
            }
        }
    }

    @Test
    fun theRatioIsWcags() = assertEquals(21f, contrast(Color.White, Color.Black), 0.01f)
}
