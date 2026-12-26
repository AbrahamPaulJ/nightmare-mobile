package com.abrah.nightmare

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import com.abrah.nightmare.canvas.RECIPES
import com.abrah.nightmare.canvas.REMOVE_BG
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** ⭐ On a phone with no Snapdragon a flow's card names the imported SDXL MNN model only where the flow takes one. */
@RunWith(RobolectricTestRunner::class)
class NoNpuCardTextTest {
    @get:Rule(order = FastIdle.OUTER)
    val fastIdle = FastIdle()

    @get:Rule val rule = createComposeRule()

    private fun says(id: String, times: Int) {
        rule.setContent {
            com.abrah.nightmare.ui.WorkflowsScreen(
                recipes = RECIPES.filter { it.id == id }, saved = emptyList(), error = null,
                onOpenRecipe = {}, onOpenSaved = {}, onDeleteSaved = {},
                caps = DeviceProbe.Caps(arch = 68, vtcmMb = 2, measured = false, soc = "MT6989", qualcomm = false),
            )
        }
        val card = RECIPES.single { it.id == id }.label
        org.junit.Assert.assertTrue("the card is there", rule.onAllNodesWithText(card).fetchSemanticsNodes().isNotEmpty())
        val n = rule.onAllNodesWithText("SDXL MNN", substring = true).fetchSemanticsNodes().size
        org.junit.Assert.assertEquals(id, times, n)
    }

    @Test fun removeBackgroundBringsItsOwnModel() = says(REMOVE_BG, 0)

    @Test fun textToImageRunsAnImportedOne() = says("txt2img", 1)
}
