package com.abrah.nightmare.ui

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * ⭐ Review accessibility-and-small-screens-1: material3 1.3.1's AlertDialog never scrolls its text slot, so a tall body
 * cuts off its last controls in landscape, at a large font or with the keyboard up (the LoRA note dialog's Copy / Add
 * to prompt / Replace prompt). These dialogs' bodies scroll themselves, as [com.abrah.nightmare.canvas.BatchSheet] does.
 */
class LongDialogsScrollTest {
    private val src = listOf("src/main/java", "app/src/main/java").map(::File).first { it.isDirectory }
        .resolve("com/abrah/nightmare")

    /** (file, a line that starts the dialog): the dialog's first `text = {` slot is checked. */
    private val dialogs = listOf(
        "canvas/LoraPicker.kt" to "fun LoraNoteDialog(",
        "ui/ResultsScreen.kt" to "fun UpscalePicker(",
        "ui/ShellDrawer.kt" to "fun SupportDialog(",
        "ui/DeviceSheet.kt" to "fun DeviceSheet(",
        "canvas/InspectorPanels.kt" to "else -> com.abrah.nightmare.ui.StudioDialog(\n            ownScroll = true,\n            onDismissRequest = close,\n            title = {\n                Row(verticalAlignment = Alignment.CenterVertically) {\n                    Text(stringResource(R.string.describe_action)",
    )

    @Test
    fun theLongDialogsScrollTheirBody() {
        val bad = dialogs.mapNotNull { (file, anchor) ->
            val s = src.resolve(file).readText().replace("\r\n", "\n")
            val at = s.indexOf(anchor)
            if (at < 0) return@mapNotNull "$file: '$anchor' not found"
            val slot = s.indexOf("text = {", at)
            val column = s.indexOf("Column(", slot)
            val head = s.substring(column, s.indexOf('{', column))
            "$file: the text slot's Column does not scroll".takeIf { "verticalScroll(" !in head }
        }
        assertEquals(emptyList<String>(), bad)
    }
}
