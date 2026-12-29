package com.abrah.nightmare.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.dp
import com.abrah.nightmare.FastIdle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/** ⭐ A long prompt inside a page that scrolls (the user, 2026-12-30): a quick swipe ends in the box, a finger held down goes on into the page. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TextBoxSwipeTest {
    @get:Rule(order = FastIdle.OUTER)
    val fastIdle = FastIdle()

    @get:Rule
    val rule = createComposeRule()

    private val page = ScrollState(0)
    private val text = (1..20).joinToString("\n") { "line $it" }

    private fun show(field: @Composable (Modifier) -> Unit) {
        rule.setContent {
            NightmareTheme(darkTheme = true) {
                Column(Modifier.fillMaxSize().verticalScroll(page)) {
                    field(Modifier.fillMaxWidth().height(240.dp).testTag("box"))
                    Spacer(Modifier.height(2000.dp))
                }
            }
        }
        rule.waitForIdle()
    }

    /** From near the box's foot to near its top, inside it the whole way. */
    private fun up(ms: Long) {
        rule.onNodeWithTag("box").performTouchInput { swipe(center.copy(y = height * .9f), center.copy(y = height * .15f), ms) }
        rule.waitForIdle()
    }

    @Test
    fun aQuickSwipeEndsInTheBoxAndADragGoesOnIntoThePage() {
        show { StudioTextField(text, {}, it) }
        // ⚠ One swipe: 180 dp under the finger of the 270 or so there are, the rest and more in the fling.
        up(60)
        assertEquals("a quick swipe", 0, page.value)
        up(1500)
        assertTrue("a drag past the end moves the page: ${page.value}", page.value > 0)
    }

    /** ⚠ The control: Material's own box hands the swipe on, which is what the test above must notice. */
    @Test
    fun materialsOwnBoxCarriesOn() {
        show { OutlinedTextField(text, {}, it) }
        up(60)
        assertTrue("${page.value}", page.value > 0)
    }
}
