package com.abrah.nightmare.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import com.abrah.nightmare.FastIdle
import com.abrah.nightmare.goldenPath
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** ⭐ #234: THE dialog keeps its text readable sideways, and the rows of its buttons fit their labels. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE) // ⚠ else every letter is 1px wide and all labels fit
@Config(qualifiers = "w780dp-h360dp-land-xxhdpi")
class StudioDialogTest {
    @get:Rule(order = FastIdle.OUTER) val fastIdle = FastIdle()
    @get:Rule val rule = createComposeRule()

    private fun show(labels: List<String>) {
        rule.setContent {
            NightmareTheme(darkTheme = true) {
                StudioDialog(
                    onDismissRequest = {}, title = { Text("Title") },
                    text = { Column { for (i in 1..40) Text("line $i") } },
                    confirmButton = { DialogButtonStack { for (l in labels) StudioOutlinedButton(onClick = {}, modifier = Modifier.fillMaxWidth()) { Text(l) } } },
                )
            }
        }
        rule.waitForIdle()
    }

    private fun box(text: String) = rule.onNodeWithText(text).getUnclippedBoundsInRoot()

    private val four = listOf("Diagnose", "Full log", "Copy all", "Close")

    @Test
    fun sidewaysTheButtonsStandBesideTheTextAndTheTextScrolls() {
        show(four)
        val first = box("line 1")
        for (l in four) {
            rule.onNodeWithText(l).assertIsDisplayed()
            assertTrue("$l stands under the text", box(l).left >= first.right)
        }
        // ⚠ The fault: nothing of the text was left. Half the window's height is the least here.
        rule.onNodeWithText("line 8").assertIsDisplayed()
        rule.onNodeWithText("line 40").performScrollTo().assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-port-xxhdpi")
    fun uprightTheMainOneIsWideAndTheOthersShareARow() {
        show(four)
        assertEquals(1, four.drop(1).map { box(it).top }.distinct().size)
        assertTrue(box("Diagnose").bottom < box("Close").top)
        assertEquals("the row ends where the main one does", box("Diagnose").right.value, box("Close").right.value, 1f)
        assertEquals(36f, box("Close").height.value, 0.5f)
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp-port-xxhdpi")
    fun aLabelTooLongForTheRowTakesOneOfItsOwn() {
        val long = listOf("Diagnose", "Show the whole report", "Copy everything there is", "Close")
        show(long)
        assertEquals(4, long.map { box(it).top }.distinct().size)
        for (l in long) assertEquals("$l is cut into lines", 36f, box(l).height.value, 0.5f)
    }

    private fun golden(name: String, body: @androidx.compose.runtime.Composable () -> Unit) {
        rule.setContent { NightmareTheme(darkTheme = true, content = body) }
        rule.waitForIdle()
        com.github.takahirom.roborazzi.captureScreenRoboImage(goldenPath(this, name))
    }

    private val rows = listOf(
        "Prompt" to "a red fox sitting in a snowy pine forest at dawn, soft light, photograph", "Steps" to "4", "Seed" to "508671904",
        "Model" to "MOSS-Image SFT (4-step model)", "Width" to "1024", "Height" to "768", "Ran on" to "NPU INT8", "Time" to "20.6s",
    )

    /** ⭐ The window he reported: four buttons, and its text had one line left. */
    @Test
    fun infoSideways() = golden("dialog-info-sideways") { ResultInfoDialog(rows, null, DiagnoseOffer(emptyMap(), null) {}, "log") {} }

    @Test
    @Config(qualifiers = "ru-w780dp-h360dp-land-xxhdpi", fontScale = 1.5f)
    fun infoSidewaysInRussianLarge() = golden("dialog-info-sideways-ru-large") { ResultInfoDialog(rows, null, DiagnoseOffer(emptyMap(), null) {}, "log") {} }

    /** ⚠ A scroll inside a scroll stops the app when the dialog opens, and only then: every call is read instead. */
    @Test
    fun aTextThatScrollsByItselfSaysSo() {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }.map { File(it, "app/src/main/java/com/abrah/nightmare") }.first { it.isDirectory }
        var calls = 0
        val scroll = Regex("verticalScroll|LazyColumn|LazyVertical")
        // ⚠ The LoRA window's list scrolls in a function of its own ("LoraPickerContent"): each function a dialog calls is read too.
        val scrolling = root.walk().filter { it.extension == "kt" }.flatMap { f ->
            Regex("(?m)^(?:internal |private )?fun ([A-Z]\\w+)\\([\\s\\S]*?^}").findAll(f.readText()).filter { scroll.containsMatchIn(it.value) }.map { it.groupValues[1] }
        }.toSet() - "StudioDialog"
        val wrong = root.walk().filter { it.extension == "kt" && it.name != "StudioDialog.kt" }.flatMap { f ->
            val text = f.readText()
            assertTrue("${f.name} draws Material's dialog, not StudioDialog", !Regex("(?<![A-Za-z])AlertDialog\\(").containsMatchIn(text))
            Regex("(?<![A-Za-z])StudioDialog\\(").findAll(text).mapNotNull { m ->
                calls++
                var i = m.range.last + 1
                var depth = 1
                while (depth > 0) { if (text[i] == '(') depth++ else if (text[i] == ')') depth--; i++ }
                val call = text.substring(m.range.first, i)
                val scrolls = scroll.containsMatchIn(call) || Regex("\\b([A-Z]\\w+)\\(").findAll(call).any { it.groupValues[1] in scrolling }
                "${f.name}:${text.substring(0, m.range.first).count { it == '\n' } + 1}".takeIf { scrolls != ("ownScroll = true" in call) }
            }.toList()
        }.toList()
        assertTrue("found $calls dialogs; is the folder read right?", calls > 35)
        assertEquals(emptyList<String>(), wrong)
    }
}
