package com.abrah.nightmare.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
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

/** ⚠ 5dp of 6.5: smaller letters cannot be read off a picture. */
private const val LEAST_SHARE = 5f / 6.5f

/** [line] under ☰ with the share of its letters' size: smaller where it is too wide ([fits]: room to width), and in two where that would be too small to read. */
internal fun chipLines(line: String, fits: (String) -> Float): List<Pair<String, Float>> {
    fun sized(t: String) = t to fits(t).let { if (it < 1f) it * 0.98f else 1f }
    val whole = sized(line)
    if (whole.second >= LEAST_SHARE || line.length < 2) return listOf(whole)
    val at = line.indexOf(' ').takeIf { it > 0 } ?: ((line.length + 1) / 2)
    return listOf(line.take(at), line.drop(at).trim()).map(::sized)
}

/** ☰'s button, on the bar and over a sheet. */
internal val MENU_SHAPE = androidx.compose.foundation.shape.RoundedCornerShape(Radius.button)

/** ☰'s lines, as they are seen. */
internal val MENU_WIDTH = 24.dp

/**
 * ⭐ ☰ and, right under it, the build in letters 6.5dp high: read without a mistake off a picture of the screen, and in nobody's way. ⚠ dp, so a large font does
 * not widen the row. ⚠ The ONE drawing of it: a sheet draws ☰ again over the dimmed bar ([ShellAnchors]), and two that differ would show double.
 * ⚠ Never wider than the lines: a longer name ("Tensor G5") gets smaller letters ([chipLines]), or it would stand in the gap beside it. [shift]: from its cell's middle.
 */
@Composable
internal fun MenuGlyph(build: AppBuild?, shift: Dp) = Column(Modifier.offset(x = shift).requiredWidth(MENU_WIDTH), horizontalAlignment = Alignment.CenterHorizontally) {
    Icon(MenuIcon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(MENU_WIDTH, 16.dp))
    if (build != null) Column(Modifier.padding(top = 2.dp).clearAndSetSemantics { contentDescription = build.spoken }, horizontalAlignment = Alignment.CenterHorizontally) {
        val density = LocalDensity.current
        val measurer = rememberTextMeasurer()
        val style = with(density) { TextStyle(fontFamily = Inter, fontWeight = FontWeight.SemiBold, fontSize = 6.5.dp.toSp(), lineHeight = 7.5.dp.toSp()) }
            .copy(color = buildColour(MaterialTheme.colorScheme.onSurfaceVariant, CanvasColors.background))
        val lines = remember(build, density) {
            val room = with(density) { MENU_WIDTH.toPx() }
            build.lines.flatMap { chipLines(it) { t -> room / measurer.measure(t, style, maxLines = 1, softWrap = false).size.width.coerceAtLeast(1) } }
        }
        for ((line, share) in lines) BasicText(line, style = if (share < 1f) style.copy(fontSize = style.fontSize * share) else style, maxLines = 1, softWrap = false)
    }
}
