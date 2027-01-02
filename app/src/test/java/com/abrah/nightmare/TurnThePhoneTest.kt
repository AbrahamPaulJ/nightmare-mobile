package com.abrah.nightmare

import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Bundle
import android.os.Looper
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import com.abrah.nightmare.canvas.DrawWindow
import com.abrah.nightmare.canvas.NodeInspectorBody
import com.abrah.nightmare.canvas.Result
import com.abrah.nightmare.canvas.ResultGroup
import com.abrah.nightmare.ui.ModelRow
import com.abrah.nightmare.ui.ModelsScreen
import com.abrah.nightmare.ui.NightmareTheme
import com.abrah.nightmare.ui.PullDownSheet
import com.abrah.nightmare.ui.ResultsScreen
import com.abrah.nightmare.ui.StudioButton
import com.abrah.nightmare.ui.StudioDialog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * ⭐⭐ What is open stays open when the phone is turned (the user, 2026-12-29: "when screen rotates the popup show here gets
 * force closed"). The screen restarted, and all that a plain `remember` held was gone. Each kind of thing is turned twice: as the
 * MANIFEST says ([MainActivity]'s own flags), where it must stay, and with a restart, where it is lost: the control that shows
 * the check can see it.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-port-xxhdpi")
class TurnThePhoneTest {
    @get:Rule(order = FastIdle.OUTER) val fastIdle = FastIdle()
    @get:Rule val rule = createEmptyComposeRule()

    private val app = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>()
    private fun s(id: Int, vararg a: Any) = app.getString(id, *a)

    private fun turned(restarts: Boolean, body: @Composable () -> Unit, open: ComposeTestRule.() -> Unit, stays: ComposeTestRule.() -> Boolean): Boolean {
        val real = app.packageManager.getActivityInfo(android.content.ComponentName(app, MainActivity::class.java), PackageManager.GET_META_DATA)
        val turning = ActivityInfo.CONFIG_ORIENTATION or ActivityInfo.CONFIG_SCREEN_SIZE or ActivityInfo.CONFIG_SMALLEST_SCREEN_SIZE
        shadowOf(app.packageManager).addOrUpdateActivity(ActivityInfo(real).apply {
            name = TurnProbe::class.java.name
            targetActivity = null
            if (restarts) configChanges = configChanges and turning.inv()
        })
        TurnProbe.body = body
        Robolectric.buildActivity(TurnProbe::class.java).setup().use { screen ->
            rule.waitForIdle()
            rule.open()
            rule.waitForIdle()
            check(rule.stays()) { "the control: it is open before the turn" }
            val before = screen.get()
            screen.configurationChange(Configuration(before.resources.configuration).apply {
                orientation = Configuration.ORIENTATION_LANDSCAPE
                screenWidthDp = 891
                screenHeightDp = 411
            })
            // ⚠ Robolectric starts the new screen and does not show it: nothing would be drawn on it.
            if (screen.get() !== before) screen.visible()
            shadowOf(Looper.getMainLooper()).idle()
            rule.waitForIdle()
            if (restarts) assertNotSame("the control restarts the screen", before, screen.get()) else assertSame("the screen restarted", before, screen.get())
            assertEquals(Configuration.ORIENTATION_LANDSCAPE, screen.get().resources.configuration.orientation)
            return rule.stays()
        }
    }

    private fun keeps(what: String, wasLost: Boolean = true, body: @Composable () -> Unit, open: ComposeTestRule.() -> Unit, stays: ComposeTestRule.() -> Boolean) {
        assertEquals("$what, with a restart", !wasLost, turned(true, body, open, stays))
        assertEquals("$what, as the app is", true, turned(false, body, open, stays))
    }

    private fun ComposeTestRule.shows(text: String) = onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()

    private val picture = android.graphics.Bitmap.createBitmap(96, 64, android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap()
    private val results = (0 until 6).map { Result(id = "r$it", savedAt = 100L - it, seed = "$it", model = null, prompt = "p$it", width = 96, height = 64) }

    /** ⭐ The one reported. */
    @Test
    fun infoOverResults() = keeps(
        "Info over Results",
        body = {
            ResultsScreen(
                filterState = androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(com.abrah.nightmare.ui.ResultFilter()) },
                groups = results.map { ResultGroup(null, listOf(it)) }, results = results, thumbnailFor = { picture }, onOpenFlow = {},
                onView = { _, _ -> }, onDelete = {}, onDiskBytes = 0, detailsFor = { listOf("Steps" to "4") },
            )
        },
        open = { onNodeWithContentDescription(s(R.string.picture_cd_info_picture)).performClick() },
        stays = { shows(s(R.string.results_copy_all)) },
    )

    @Test
    fun aSheet() = keeps(
        "a sheet",
        body = {
            var open by remember { mutableStateOf(false) }
            StudioButton(onClick = { open = true }) { Text("open") }
            if (open) PullDownSheet(onDismiss = { open = false }) { Text("in the sheet") }
        },
        open = { onNodeWithText("open").performClick() },
        stays = { shows("in the sheet") },
    )

    @Test
    fun aMenu() = keeps(
        "a menu",
        body = {
            var open by remember { mutableStateOf(false) }
            Column {
                StudioButton(onClick = { open = true }) { Text("open") }
                DropdownMenu(open, onDismissRequest = { open = false }) { DropdownMenuItem(text = { Text("a choice") }, onClick = {}) }
            }
        },
        open = { onNodeWithText("open").performClick() },
        stays = { shows("a choice") },
    )

    /**
     * ⭐ What was done INSIDE a dialog (a half-typed name): it is laid out another way sideways, and must stay the same tree ([StudioDialog]).
     * ⚠ A counter, not a text field: a dialog holding a text field never goes idle here (docs/UI.md).
     */
    @Test
    fun whatWasDoneInADialog() = keeps(
        "what was done in a dialog",
        body = {
            var open by remember { mutableStateOf(false) }
            StudioButton(onClick = { open = true }) { Text("open") }
            if (open) StudioDialog(
                onDismissRequest = { open = false }, title = { Text("Name") },
                text = {
                    var n by remember { mutableStateOf(0) }
                    StudioButton(onClick = { n++ }) { Text("tapped $n") }
                },
                confirmButton = { StudioButton(onClick = {}) { Text("Save") } },
            )
        },
        open = { onNodeWithText("open").performClick(); waitForIdle(); onNodeWithText("tapped 0").performClick() },
        stays = { shows("tapped 1") },
    )

    /** ⭐ The mask's strokes are saved as they are made; its tool and size were lost. */
    @Test
    fun theMaskEditorsTool() = keeps(
        "the mask editor's tool",
        body = {
            NodeInspectorBody(
                nodeId = "inpaint",
                node = Node("inpaint", "sd15.inpaint", params = mapOf("width" to "512", "height" to "512", "model" to "absolutereality"), inputs = sources("image" to "photo")),
                type = NODE_TYPES["sd15.inpaint"], onSetParam = { _, _, _ -> }, onDelete = {}, onReset = {},
                cropSource = picture, maskSource = picture, inlinePopupTab = 1,
            )
        },
        open = { onNodeWithContentDescription(s(R.string.cd_erase)).performClick() },
        stays = { onAllNodes(hasContentDescription(s(R.string.cd_erase)) and isSelected()).fetchSemanticsNodes().isNotEmpty() },
    )

    @Test
    fun theDrawingsTool() = keeps(
        "the drawing's tool",
        body = { DrawWindow(photo = picture, existing = null, onSave = {}) },
        open = { onNodeWithContentDescription(s(R.string.draw_eraser)).performClick() },
        stays = { onAllNodes(hasContentDescription(s(R.string.draw_eraser)) and isSelected()).fetchSemanticsNodes().isNotEmpty() },
    )

    /** ⭐ How far the Models list was scrolled. */
    @Test
    fun theModelsListsPlace() {
        val rows = ModelCatalog.all.filterNot { it.hexOnly }.map { ModelRow(it, it.buildFor(DeviceProbe.Caps(arch = 79, vtcmMb = 8, measured = true, soc = "SM8750")), false, false) }
        keeps(
            "the Models list's place",
            body = { ModelsScreen(rows = rows, busy = false, error = null, onInstall = {}, onCancel = {}, onDelete = {}, onSelect = {}) },
            open = { list().performScrollToIndex(25) },
            stays = { !shows(rows.first().spec.label) },
        )
    }

    private fun ComposeTestRule.list() = onAllNodes(hasScrollToIndexAction()).let { all -> all[all.fetchSemanticsNodes().lastIndex] }
}

/** A screen of the app's own kind that draws what a test gives it, also after a restart. */
class TurnProbe : LanguageActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { NightmareTheme(darkTheme = true) { Surface(Modifier.fillMaxSize()) { body() } } }
    }

    companion object {
        var body: @Composable () -> Unit = {}
    }
}
