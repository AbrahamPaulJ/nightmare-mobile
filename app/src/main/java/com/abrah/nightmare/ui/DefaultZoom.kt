package com.abrah.nightmare.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.unit.sp

/**
 * ⭐⭐ How much the Default view fits on the screen (the user, 2026-12-30: "It makes the default view nodes shrink vertically. Text get
 * smaller to fit the elements. Horizontal length can remain same. Until we hit the minimum zoom level ... At that point you can switch to
 * 2 col ... and a single wider col beneath it for output node"). [gap] stands between a node's controls and [foot] under the last, both as
 * the eye sees them. ⚠ [COLUMNS] is as small as [P80]: below it the notes cannot be read.
 */
enum class DefaultZoom(val scale: Float, val gap: Dp, val foot: Dp) {
    NORMAL(1f, 12.dp, 20.dp),
    P96(0.96f, 10.dp, 16.dp),
    P92(0.92f, 8.dp, 12.dp),
    P88(0.88f, 7.dp, 10.dp),
    P84(0.84f, 6.dp, 8.dp),
    P80(0.80f, 5.dp, 7.dp),
    COLUMNS(0.80f, 5.dp, 7.dp);

    /** ⭐ What this phone, held like this, and this flow can show: the smallest size in place of two columns that have no room. */
    fun among(steps: List<DefaultZoom>): DefaultZoom = if (this in steps) this else steps.last()
}

/** ⭐ The steps offered: two columns only [withColumns]. */
fun zoomSteps(withColumns: Boolean): List<DefaultZoom> = DefaultZoom.entries.filter { withColumns || it != DefaultZoom.COLUMNS }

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

/** ⚠ The least a text is drawn at before the person's own font size: below it notes cannot be read at arm's length. */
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
        val shown = maxOf(own * zoom.scale, minOf(own, LEAST_SP))
        return with(of) { shown.sp.toDp() } / zoom.scale
    }

    override fun Dp.toSp(): TextUnit = with(of) { (this@toSp * zoom.scale).toSp() }.let { if (it.isSpecified) it / zoom.scale else it }
}

/** ⚠ One shape for every step: a page wrapped only when it is smaller would be built again on the change, its open folds lost. */
@Composable
internal fun Zoomed(zoom: DefaultZoom, content: @Composable () -> Unit) {
    val own = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides remember(own, zoom) { if (zoom == DefaultZoom.NORMAL) own else ZoomedDensity(own, zoom) }, content = content)
}

/** ⚠ Read from the density and not from a value of its own: a dialog or a menu opened from the page has the phone's, and is Normal. */
@Composable
@ReadOnlyComposable
internal fun zoomHere(): DefaultZoom = (LocalDensity.current as? ZoomedDensity)?.zoom ?: DefaultZoom.NORMAL

/** ⭐ [size] as it shrinks with the page, but never seen smaller than [floor]: what a finger has to hit. */
@Composable
@ReadOnlyComposable
internal fun notUnder(size: Dp, floor: Dp): Dp = zoomHere().let { if (it == DefaultZoom.NORMAL) size else maxOf(size, floor / it.scale) }

/** Between a node's controls, and under its last one ([DefaultZoom.gap], [DefaultZoom.foot]). */
@Composable
@ReadOnlyComposable
internal fun nodeGap(): Dp = zoomHere().let { it.gap / it.scale }

@Composable
@ReadOnlyComposable
internal fun nodeFoot(): Dp = zoomHere().let { it.foot / it.scale }
