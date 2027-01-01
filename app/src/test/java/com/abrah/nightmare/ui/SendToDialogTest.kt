package com.abrah.nightmare.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.abrah.nightmare.FastIdle
import com.abrah.nightmare.HarnessViewModel.SendChoices
import com.abrah.nightmare.R
import com.abrah.nightmare.canvas.RECIPES
import com.abrah.nightmare.goldenPath
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** ⭐ The Chat's row in the Send to window: with one picture it takes it, with several it is dimmed and says why. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w384dp-h760dp-xhdpi")
class SendToDialogTest {
    @get:Rule(order = FastIdle.OUTER)
    val fastIdle = FastIdle()

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private var sent = 0

    private fun show(name: String, more: List<File>) {
        rule.setContent {
            NightmareTheme(darkTheme = true) {
                SendToDialog(
                    SendChoices(File("a.png"), listOf("image"), RECIPES.filter { it.id == "img2img" || it.id == "inpaint" }, listOf("harbour"), more, chat = true),
                    onChat = { sent++ }, onCurrent = {}, onRecipe = {}, onSaved = {}, onDismiss = {},
                )
            }
        }
        rule.waitForIdle()
        rule.onNode(isDialog()).captureRoboImage(goldenPath(this, name))
    }

    private val row get() = rule.onNodeWithText(rule.activity.getString(R.string.agent_title))

    @Test
    fun onePicture() {
        show("send-to-chat", emptyList())
        row.performClick()
        assertEquals(1, sent)
    }

    @Test
    fun severalPictures() {
        show("send-to-chat-several", listOf(File("b.png")))
        rule.onNodeWithText(rule.activity.getString(R.string.send_to_chat_one)).assertExists()
        row.assertIsNotEnabled()
        row.performClick()
        assertEquals(0, sent)
    }
}
