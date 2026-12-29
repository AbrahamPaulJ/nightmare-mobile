@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.abrah.nightmare.ui

import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.CircularWavyProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProgressIndicatorDefaults
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.SuggestionChipDefaults
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * ⭐ Where the "Material 3 style" switch ([LocalMaterial3]) picks Material 3 Expressive's own part (TG-081).
 * A screen calls these and never asks about the switch itself. ⚠ Off, each one is exactly the call it replaced:
 * Violet Studio's pictures must not change by a pixel. On, nothing takes more room than it did off.
 */

/** ⭐ A progress bar; [progress] null = nothing to count yet. Expressive's wave when the switch is on. */
@Composable
fun StudioLinearProgress(
    progress: (() -> Float)?,
    modifier: Modifier = Modifier,
    /** ⚠ Null leaves Material's own height; a given one is also rounded at the ends (the run log's 6dp bar). */
    thickness: Dp? = null,
) {
    // ⭐ Under a sheet: no wave and no sweep.
    val covered = LocalCovered.current
    if (LocalMaterial3.current && !covered) {
        // ⚠ The wave needs 10dp, the flat bar takes 4: it swings over the gap around it, so no card grows.
        val wave = modifier.inHeightOf(thickness ?: 4.dp)
        if (progress == null) LinearWavyProgressIndicator(wave) else LinearWavyProgressIndicator(progress, wave)
        return
    }
    val bar = if (thickness == null) modifier else modifier.height(thickness).clip(RoundedCornerShape(thickness / 2))
    if (progress == null && !covered) LinearProgressIndicator(bar) else LinearProgressIndicator(progress = progress ?: { 0f }, modifier = bar)
}

/** Lays out as [slot] tall whatever the content needs, centred on it. */
private fun Modifier.inHeightOf(slot: Dp) = layout { measurable, constraints ->
    val p = measurable.measure(constraints.copy(minHeight = 0, maxHeight = androidx.compose.ui.unit.Constraints.Infinity))
    val h = slot.roundToPx()
    layout(p.width, h) { p.place(0, (h - p.height) / 2) }
}

/** Android's "Remove animations" (or animator scale 0). Read as state: a change while the app is open counts at once. */
@Composable
internal fun animationsRemoved(): Boolean =
    rememberCoroutineScope().coroutineContext[MotionDurationScale]?.scaleFactor == 0f

/** ⭐ A spinner, or a ring when [progress] is known. Expressive's morphing shape, or its wavy ring, when the switch is on. */
@Composable
fun StudioCircularProgress(
    modifier: Modifier = Modifier,
    progress: (() -> Float)? = null,
    color: Color = Color.Unspecified,
    strokeWidth: Dp = ProgressIndicatorDefaults.CircularStrokeWidth,
) {
    val c = if (color == Color.Unspecified) ProgressIndicatorDefaults.circularColor else color
    // ⚠ The morphing shape changes on a timer of its own, so it goes on jumping every 650 ms with animations removed.
    // The plain spinner and both waves stand still then.
    // ⭐ Under a sheet: a still ring.
    val covered = LocalCovered.current
    val expressive = LocalMaterial3.current && !covered && !(progress == null && animationsRemoved())
    when {
        expressive && progress == null -> LoadingIndicator(modifier, color = c)
        expressive && progress != null -> {
            val stroke = with(LocalDensity.current) { Stroke(strokeWidth.toPx(), cap = StrokeCap.Round) }
            CircularWavyProgressIndicator(progress, modifier, color = c, stroke = stroke, trackStroke = stroke)
        }
        progress == null && !covered -> CircularProgressIndicator(modifier, color = c, strokeWidth = strokeWidth)
        else -> CircularProgressIndicator(progress = progress ?: { 0f }, modifier = modifier, color = c, strokeWidth = strokeWidth)
    }
}

/** ⭐ THE filter chip. With the switch on it takes Expressive's shapes, which change as it is pressed and picked. */
@Composable
fun StudioFilterChip(
    selected: Boolean,
    onClick: () -> Unit,
    label: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    leadingIcon: @Composable (() -> Unit)? = null,
    /** Violet Studio's corners; the switch on has shapes of its own. */
    shape: Shape = FilterChipDefaults.shape,
) {
    if (LocalMaterial3.current) {
        FilterChip(selected, onClick, label, FilterChipDefaults.shapes(), modifier, enabled, leadingIcon)
    } else {
        // ⚠ The edge by name: material3 1.5 draws it in `outlineVariant`, too faint for a chip nobody picked yet.
        val edge = FilterChipDefaults.filterChipBorder(enabled, selected, borderColor = MaterialTheme.colorScheme.outline)
        FilterChip(selected, onClick, label, modifier, enabled, leadingIcon, shape = shape, border = edge)
    }
}

/** ⭐ A suggestion under the prompt box (a tag, a LoRA). ⚠ Its edge by name, as [StudioFilterChip]'s. */
@Composable
fun StudioSuggestionChip(onClick: () -> Unit, label: @Composable () -> Unit) {
    if (LocalMaterial3.current) SuggestionChip(onClick, label)
    else SuggestionChip(onClick, label, border = SuggestionChipDefaults.suggestionChipBorder(true, borderColor = MaterialTheme.colorScheme.outline))
}

/** ⭐ Material's type with the headings and labels in their emphasized weight: the same sizes, so nothing grows taller. */
/** ⚠ Never plain `Typography()`: Kotlin picks an older constructor there, whose emphasized styles are copies of the normal ones. */
internal fun expressiveTypography(): Typography = Typography(fontFamily = FontFamily.SansSerif).let { t ->
    t.copy(
        headlineSmall = t.headlineSmallEmphasized,
        titleLarge = t.titleLargeEmphasized, titleMedium = t.titleMediumEmphasized, titleSmall = t.titleSmallEmphasized,
        labelLarge = t.labelLargeEmphasized,
    )
}
