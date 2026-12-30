package com.abrah.nightmare.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.abrah.nightmare.DeviceProbe
import com.abrah.nightmare.canvas.CanvasColors

/** ⭐ How the app writes its version, in the sidebar and to a screen reader. */
internal fun versionWords(version: String) = "v$version"

/**
 * ⭐ What the top row says under ☰, so that a screenshot tells which build it shows and on what NPU (the user, 2026-12-30: "App version and htp
 * version is a must"). [chip] is the NPU's version ("v79"), or the chip's own name where that is not known.
 */
data class AppBuild(val version: String, val chip: String) {
    /** ⭐ A trial build's name ("1.6.494-ui") has a line of its own: it takes no width from the model. */
    val lines: List<String> get() = version.split('-', limit = 2) + listOf(chip).filter { it.isNotBlank() }

    val spoken: String get() = listOf(versionWords(version), chip).filter { it.isNotBlank() }.joinToString(", ")

    companion object {
        fun of(version: String, caps: DeviceProbe.Caps) = AppBuild(version, if (caps.qualcomm && caps.known) "v${caps.arch}" else caps.soc.take(10))
    }
}

/** ⭐ A step quieter than the icons beside it, and still at least 4.5:1 on the canvas, light or dark (`NarrowPhoneTest`). */
internal fun buildColour(muted: Color, ground: Color): Color = lerp(muted, ground, 0.1f)

/**
 * ⭐ ☰ and, right under it, the build in letters 5.5dp high: read without a mistake off a picture of the screen, and in nobody's way. ⚠ dp, so a large font does
 * not widen the row. ⚠ The ONE drawing of it: a sheet draws ☰ again over the dimmed bar ([ShellAnchors]), and two that differ would show double.
 */
@Composable
internal fun MenuGlyph(build: AppBuild?) = Column(horizontalAlignment = Alignment.CenterHorizontally) {
    Icon(Icons.Filled.Menu, contentDescription = null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(20.dp))
    if (build != null) Column(Modifier.clearAndSetSemantics { contentDescription = build.spoken }, horizontalAlignment = Alignment.CenterHorizontally) {
        val style = with(LocalDensity.current) { TextStyle(fontFamily = Inter, fontWeight = FontWeight.SemiBold, fontSize = 5.5.dp.toSp(), lineHeight = 6.5.dp.toSp()) }
            .copy(color = buildColour(MaterialTheme.colorScheme.onSurfaceVariant, CanvasColors.background))
        for (line in build.lines) BasicText(line, style = style, maxLines = 1, softWrap = false)
    }
}
