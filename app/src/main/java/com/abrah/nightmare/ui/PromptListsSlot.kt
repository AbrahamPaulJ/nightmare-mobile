package com.abrah.nightmare.ui

import com.abrah.nightmare.PromptListRow

/** ⭐ The dice's lists for the Models page, a [ToolCard] each, and what the cards can do. [onLook]: whether there are newer ones, asked as Tools opens. */
class PromptListsSlot(
    val rows: List<PromptListRow>,
    val onInstall: (family: String) -> Unit = {},
    val onCancel: () -> Unit = {},
    val onDelete: (family: String) -> Unit = {},
    val onLook: () -> Unit = {},
)
