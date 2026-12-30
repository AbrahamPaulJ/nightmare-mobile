package com.abrah.nightmare.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.ViewConfiguration
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.unit.sp

/**
 * ⭐⭐ How much the Default view fits on the screen (the user, 2026-12-30: "It makes the default view nodes shrink vertically. Text get
 * smaller to fit the elements. Horizontal length can remain same. Until we hit the minimum zoom level ... At that point you can switch to
 * 2 col ... and a single wider col beneath it for output node"). [gap] stands between a node's controls and [foot] under the last, both as
 * the eye sees them.
 * ⭐ In two columns it goes on to half size (the user, the same day: "each column is showing too less. You can shrink everything even
 * further, maybe even as much as the advanced view"), where texts have no least size and every control still works in place (the user, the
 * same day: "Its not useful for it to open a window"): its touch area does not shrink with it ([Zoomed]).
 */
enum class DefaultZoom(val scale: Float, val gap: Dp, val foot: Dp) {
    NORMAL(1f, 12.dp, 20.dp),
    P96(0.96f, 10.dp, 16.dp),
    P92(0.92f, 8.dp, 12.dp),
    P88(0.88f, 7.dp, 10.dp),
    P84(0.84f, 6.dp, 8.dp),
    P80(0.80f, 5.dp, 7.dp),
    TWO80(0.80f, 5.dp, 7.dp),
    TWO70(0.70f, 4.dp, 6.dp),
    TWO60(0.60f, 4.dp, 5.dp),
    TWO50(0.50f, 3.dp, 4.dp);

    val columns: Boolean get() = this >= TWO80

    /** ⭐ The step the page has while a person types: no smaller than the first one with two columns, or the text cannot be read. */
    fun typed(): DefaultZoom = minOf(this, TWO80)

    /** ⭐ What this phone, held like this, and this flow can show: the smallest size in place of two columns that have no room. */
    fun among(steps: List<DefaultZoom>): DefaultZoom = if (this in steps) this else steps.last()
}

/** ⭐ The steps offered: two columns only [withColumns]. */
fun zoomSteps(withColumns: Boolean): List<DefaultZoom> = DefaultZoom.entries.filter { withColumns || !it.columns }

/** ⚠ The least room for two columns upright: at 360dp each has about 160dp, and a larger font than 1.3 leaves a word a line there. */
private const val COLUMNS_WIDTH = 360
private const val COLUMNS_FONT = 1.3f

/** ⭐ Pure: whether two columns have room upright; sideways the page has two of its own. */
fun columnsFit(widthDp: Int, heightDp: Int, fontScale: Float): Boolean = widthDp >= COLUMNS_WIDTH && heightDp >= widthDp && fontScale <= COLUMNS_FONT + 0.01f

@Composable
@ReadOnlyComposable
internal fun columnsFit(): Boolean = androidx.compose.ui.platform.LocalConfiguration.current.let { columnsFit(it.screenWidthDp, it.screenHeightDp, it.fontScale) }

/** ⭐ A node drawn in one of two columns upright: what needs a phone's width finds another place ([com.abrah.nightmare.canvas.BorderIcons]). */
internal val LocalHalfWidth = androidx.compose.runtime.staticCompositionLocalOf { false }

/** ⚠ The least a text in one column is drawn at before the person's own font size: below it notes cannot be read at arm's length. */
private const val LEAST_SP = 11f

/**
 * ⭐ The phone's density made smaller: every dp and sp inside shrinks and the width in pixels stays, so a page keeps its full width.
 * ⚠ It ASKS [of] for each text size instead of scaling the font scale: Android 14 enlarges big text less than small, and a plain
 * `Density(density * s, fontScale)` would lose that curve.
 */
internal data class ZoomedDensity(val of: Density, val zoom: DefaultZoom) : Density {
    override val density: Float get() = of.density * zoom.scale
    override val fontScale: Float get() = of.fontScale

    override fun TextUnit.toDp(): Dp {
        val own = value
        val shown = if (zoom.columns) own * zoom.scale else maxOf(own * zoom.scale, minOf(own, LEAST_SP))
        return with(of) { shown.sp.toDp() } / zoom.scale
    }

    override fun Dp.toSp(): TextUnit = with(of) { (this@toSp * zoom.scale).toSp() }.let { if (it.isSpecified) it / zoom.scale else it }
}

/**
 * ⭐ A control takes the taps within 48dp of the eye at every step. ⚠ Compose measures that area in the density of the page, so at half
 * size it was 24dp. Nothing is drawn larger, and what is drawn keeps its own taps; between two controls see [touchEdge].
 */
private class FullTouch(private val of: ViewConfiguration, private val zoom: DefaultZoom) : ViewConfiguration by of {
    override val minimumTouchTargetSize: DpSize get() = of.minimumTouchTargetSize / zoom.scale
}

/** Its own height and, at the sides, room for what is drawn past them. */
private val EDGE = object : androidx.compose.ui.graphics.Shape {
    override fun createOutline(size: androidx.compose.ui.geometry.Size, layoutDirection: androidx.compose.ui.unit.LayoutDirection, density: Density) =
        androidx.compose.ui.graphics.Outline.Rectangle(androidx.compose.ui.geometry.Rect(-size.width, 0f, 2 * size.width, size.height))
}

/**
 * ⭐ A slider's taps end where the next control is nearer. ⚠ Compose asks the distance only between two controls with an edge (a chip and a
 * button have one): a slider has none, so it took all of the gap it reached, and a tap meant for the chip under it moved it unseen.
 */
internal fun Modifier.touchEdge(): Modifier = graphicsLayer { clip = true; shape = EDGE }

/** ⚠ One shape for every step: a page wrapped only when it is smaller would be built again on the change, its open folds lost. */
@Composable
internal fun Zoomed(zoom: DefaultZoom, content: @Composable () -> Unit) {
    val own = LocalDensity.current
    val touch = LocalViewConfiguration.current
    CompositionLocalProvider(
        LocalDensity provides remember(own, zoom) { if (zoom == DefaultZoom.NORMAL) own else ZoomedDensity(own, zoom) },
        LocalViewConfiguration provides remember(touch, zoom) { if (zoom == DefaultZoom.NORMAL) touch else FullTouch(touch, zoom) },
        content = content,
    )
}

/** ⚠ Read from the density and not from a value of its own: a dialog or a menu opened from the page has the phone's, and is Normal. */
@Composable
@ReadOnlyComposable
internal fun zoomHere(): DefaultZoom = (LocalDensity.current as? ZoomedDensity)?.zoom ?: DefaultZoom.NORMAL

/**
 * ⭐ [size] as it shrinks with the page, but never drawn smaller than [floor]. ⚠ Not under 80 %: the page would grow back to that step's
 * height, and there the touch area alone keeps its size ([FullTouch]).
 */
@Composable
@ReadOnlyComposable
internal fun notUnder(size: Dp, floor: Dp): Dp = zoomHere().let { if (it == DefaultZoom.NORMAL || it > DefaultZoom.TWO80) size else maxOf(size, floor / it.scale) }

/** Between a node's controls, and under its last one ([DefaultZoom.gap], [DefaultZoom.foot]). */
@Composable
@ReadOnlyComposable
internal fun nodeGap(): Dp = zoomHere().let { it.gap / it.scale }

@Composable
@ReadOnlyComposable
internal fun nodeFoot(): Dp = zoomHere().let { it.foot / it.scale }
