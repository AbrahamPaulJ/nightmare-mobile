package com.abrah.nightmare.canvas

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.abrah.nightmare.DeviceProbe
import com.abrah.nightmare.ModelSpec
import com.abrah.nightmare.R
import com.abrah.nightmare.RunOn
import com.abrah.nightmare.ui.MeasureTextStyle
import com.abrah.nightmare.ui.Radius
import com.abrah.nightmare.ui.studio

/**
 * ⭐⭐ Right of the seed (the user, 2026-12-19): this phone's NPU, and where the flow's model runs.
 *
 * ⚠ The rule, one for every model type: **a card on the run bar opens something**. The NPU is no card since 2026-12-27 (the user: "much
 * more subtle", needed only in debugging screenshots): dim text on every flow, whose tap still opens the Device page. The mode card is there only where Run on exists ([com.abrah.nightmare.DitRoute.offered], the DiT picture
 * models, and Wan on an 8 Elite): SD 1.5, SDXL, other video and music have one route and nothing to choose, so they show none.
 */
data class RunCards(
    val caps: DeviceProbe.Caps,
    /** ⭐ The flow's first model with a Run on choice, in run order; null hides the mode card. */
    val spec: ModelSpec? = null,
    /** ⭐ Where [spec] runs now, Auto resolved ([com.abrah.nightmare.ui.routeOf], the Models card's own words). */
    val route: String = "",
    /** ⭐ The sidebar's Device popup ([com.abrah.nightmare.ui.DeviceSheet]). */
    val onDevice: () -> Unit = {},
    val onRunOn: (ModelSpec, RunOn) -> Unit = { _, _ -> },
    /** ⭐ Decoder: Full (true) or Auto ([com.abrah.nightmare.DitDecoder]), in the same window. */
    val onDecoder: (ModelSpec, Boolean) -> Unit = { _, _ -> },
    /** ⚠ False while the app works, as the Models page's Run on is: the mode card dims and cannot be tapped. */
    val canChoose: Boolean = true,
    /** ⭐ The ways [spec] can run ([com.abrah.nightmare.ui.StepMode]); empty for a model with one way, whose card and window stay as they were. */
    val modes: List<com.abrah.nightmare.ui.StepMode> = emptyList(),
    /** ⭐ The window's title: the model, whichever mode it is in. */
    val modesOf: String = "",
    /** ⭐ The steps the node is set to, on the card. */
    val steps: Int = 0,
    /** ⭐ What the last change of mode did to the node, until the next Run. */
    val changed: com.abrah.nightmare.ui.ModeChange? = null,
    val onMode: (com.abrah.nightmare.ui.StepMode) -> Unit = {},
    val onDownloadMode: (com.abrah.nightmare.ui.StepMode) -> Unit = {},
)

/** ⭐ "v79", or null where no Snapdragon NPU was detected: not a Snapdragon, or a chip nothing is known of. */
internal fun htpOf(caps: DeviceProbe.Caps): String? = if (caps.qualcomm && caps.known) "v${caps.arch}" else null

/** ⚠ One item of the seed row, so the pair wraps together and never splits over two lines. */
@Composable
internal fun RunBarCards(cards: RunCards) {
    var choosing by remember(cards.spec?.id) { mutableStateOf(false) }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            htpOf(cards.caps) ?: stringResource(R.string.bar_htp, stringResource(R.string.bar_htp_none)),
            Modifier.clickable(role = Role.Button, onClickLabel = stringResource(R.string.device_title), onClick = cards.onDevice)
                .heightIn(min = 28.dp).wrapContentHeight().padding(horizontal = 4.dp),
            style = MeasureTextStyle, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f), maxLines = 1, softWrap = false,
        )
        if (cards.spec != null) BarCard(
            if (cards.modes.isEmpty()) cards.route else stepsLabel(cards.steps, cards.route),
            onClickLabel = if (cards.modes.isEmpty()) stringResource(R.string.run_on_title, cards.spec.label) else cards.modesOf,
            onClick = { choosing = true },
            enabled = cards.canChoose,
        )
    }
    // ⭐ The SAME popup as the model's ⋮ on the Models page.
    if (choosing && cards.spec != null && cards.modes.isNotEmpty()) com.abrah.nightmare.ui.ModeDialog(
        cards.spec, cards.modesOf, cards.modes, cards.spec.id, onMode = cards.onMode, onDownload = cards.onDownloadMode,
        onRunOn = { cards.onRunOn(cards.spec, it) }, onDecoder = { cards.onDecoder(cards.spec, it) }, onDismiss = { choosing = false },
    ) else if (choosing && cards.spec != null) com.abrah.nightmare.ui.RunOnDialog(
        cards.spec, onPick = { cards.onRunOn(cards.spec, it) }, onDecoder = { cards.onDecoder(cards.spec, it) }, onDismiss = { choosing = false },
    )
}

/** ⭐ "4 steps · NPU INT8", shorter where it would not stand beside a locked seed (measured in `StepModesScreenshotTest`). */
@Composable
private fun stepsLabel(steps: Int, route: String): String {
    val width = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp
    return if (width < 364) stringResource(R.string.bar_steps, steps)
    else stringResource(R.string.bar_steps_route, steps, if (width < 392) route.removePrefix("NPU ") else route)
}

/**
 * ⭐ The compact button's look ([com.abrah.nightmare.ui.StudioTextButton]: an outlined edge, the accent label) at the seed
 * row's height. ⚠ Not the RAM pill's borderless ground: on the Run bar's card that ground is the card's own colour, and the
 * two read as plain text nobody would tap.
 */
@Composable
private fun BarCard(text: String, onClickLabel: String, onClick: () -> Unit, enabled: Boolean = true) {
    val shape = RoundedCornerShape(Radius.badge)
    Row(
        Modifier.alpha(if (enabled) 1f else 0.38f)
            .heightIn(min = 28.dp)
            .clip(shape)
            .border(1.dp, MaterialTheme.studio.controlBorder, shape)
            .clickable(enabled = enabled, role = Role.Button, onClickLabel = onClickLabel, onClick = onClick)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, style = MeasureTextStyle, color = MaterialTheme.studio.accentText, maxLines = 1, softWrap = false)
    }
}
