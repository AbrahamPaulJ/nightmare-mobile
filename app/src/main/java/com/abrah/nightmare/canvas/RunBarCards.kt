package com.abrah.nightmare.canvas

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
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
import com.abrah.nightmare.ModelSpec
import com.abrah.nightmare.R
import com.abrah.nightmare.RunOn
import com.abrah.nightmare.ui.MeasureTextStyle
import com.abrah.nightmare.ui.Radius
import com.abrah.nightmare.ui.studio

/**
 * ⭐⭐ Right of the seed (the user, 2026-12-19): where the flow's model runs, on a card that opens the choice.
 *
 * ⚠ Only where Run on exists ([com.abrah.nightmare.DitRoute.offered], the DiT picture models, and Wan on an 8 Elite): SD 1.5, SDXL, other
 * video and music have one route and nothing to choose, so they show none. The phone's NPU ("v79") left the bar on 2026-12-30: the
 * Device page and the Run on window say it.
 */
data class RunCards(
    /** ⭐ The flow's first model with a Run on choice, in run order; null hides the mode card. */
    val spec: ModelSpec? = null,
    /** ⭐ Where [spec] runs now, Auto resolved ([com.abrah.nightmare.ui.routeOf], the Models card's own words). */
    val route: String = "",
    val onRunOn: (ModelSpec, RunOn) -> Unit = { _, _ -> },
    /** ⭐ Decoder: Full (true) or Auto ([com.abrah.nightmare.DitDecoder]), in the same window. */
    val onDecoder: (ModelSpec, Boolean) -> Unit = { _, _ -> },
    /** ⚠ False while the app works, as the Models page's Run on is: the mode card dims and cannot be tapped. */
    val canChoose: Boolean = true,
    /** ⭐ The ways [spec] can run ([com.abrah.nightmare.ui.StepMode]); empty for a model with one way, whose card and window stay as they were. */
    val modes: List<com.abrah.nightmare.ui.StepMode> = emptyList(),
    /** ⭐ The window's title: the model, whichever mode it is in. */
    val modesOf: String = "",
    val onMode: (com.abrah.nightmare.ui.StepMode) -> Unit = {},
    val onDownloadMode: (com.abrah.nightmare.ui.StepMode) -> Unit = {},
)

@Composable
internal fun RunBarCards(cards: RunCards, text: String = runCardWords(cards).first, modifier: Modifier = Modifier) {
    var choosing by remember(cards.spec?.id) { mutableStateOf(false) }
    if (cards.spec != null) BarCard(
        text,
        onClickLabel = if (cards.modes.isEmpty()) stringResource(R.string.run_on_title, cards.spec.label) else cards.modesOf,
        onClick = { choosing = true },
        enabled = cards.canChoose, modifier = modifier,
    )
    // ⭐ The SAME popup as the model's ⋮ on the Models page.
    if (choosing && cards.spec != null && cards.modes.isNotEmpty()) com.abrah.nightmare.ui.ModeDialog(
        cards.spec, cards.modesOf, cards.modes, cards.spec.id, onMode = cards.onMode, onDownload = cards.onDownloadMode,
        onRunOn = { cards.onRunOn(cards.spec, it) }, onDecoder = { cards.onDecoder(cards.spec, it) }, onDismiss = { choosing = false },
    ) else if (choosing && cards.spec != null) com.abrah.nightmare.ui.RunOnDialog(
        cards.spec, onPick = { cards.onRunOn(cards.spec, it) }, onDecoder = { cards.onDecoder(cards.spec, it) }, onDismiss = { choosing = false },
    )
}

/** ⭐ What the card says, and its short form for where the seed needs the room ([SeedChipRow]); a model with one way to run has only the first. */
@Composable
internal fun runCardWords(cards: RunCards): Pair<String, String> =
    cards.modes.firstOrNull { it.id == cards.spec?.id }?.let { modeLabel(it.bar, cards.route) to it.short } ?: (cards.route to cards.route)

/** The card's sides, beside its words. */
internal val RUN_CARD_AROUND = 16.dp

/** ⭐ "4-step model · NPU INT8", the name alone on an upright phone, where both would not stand beside a locked seed and Run. */
@Composable
private fun modeLabel(mode: String, route: String): String =
    if (androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp < 480) mode else "$mode · $route"

/**
 * ⭐ The compact button's look ([com.abrah.nightmare.ui.StudioTextButton]: an outlined edge, the accent label) at the chips'
 * height. ⚠ Never borderless: on the bar's own colour it reads as plain text nobody would tap.
 */
@Composable
private fun BarCard(text: String, onClickLabel: String, onClick: () -> Unit, enabled: Boolean = true, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(Radius.badge)
    Row(
        modifier.alpha(if (enabled) 1f else 0.38f)
            .heightIn(min = 32.dp)
            .clip(shape)
            .border(1.dp, MaterialTheme.studio.controlBorder, shape)
            .clickable(enabled = enabled, role = Role.Button, onClickLabel = onClickLabel, onClick = onClick)
            .padding(horizontal = RUN_CARD_AROUND / 2),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, style = MeasureTextStyle, color = MaterialTheme.studio.accentText, maxLines = 1, softWrap = false, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
    }
}
