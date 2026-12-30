package com.abrah.nightmare

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.canvas.WorkflowStore
import com.abrah.nightmare.canvas.defaultWorkflow
import com.abrah.nightmare.ui.NameDialog
import com.abrah.nightmare.ui.NightmareTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** ⭐ Rename keeps its window open on a name the store refuses, and says why: it closed, and the name typed was gone. */
@RunWith(RobolectricTestRunner::class)
class RenameDialogTest {
    @get:Rule(order = FastIdle.OUTER)
    val fastIdle = FastIdle()

    @get:Rule val rule = createComposeRule()

    @Test
    fun aRefusedNameIsSaidInTheWindow() {
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        val store = WorkflowStore(java.io.File(app.cacheDir, "rename").apply { deleteRecursively() })
        for (n in listOf("harbour", "quay")) store.save(n, defaultWorkflow(), NODE_TYPES)
        var given: String? = null
        rule.setContent {
            NightmareTheme {
                NameDialog(
                    title = "Rename", initial = "harbour", confirm = "OK", onDismiss = {}, onConfirm = { given = it },
                    validate = { store.renameError("harbour", it) },
                )
            }
        }
        for (bad in listOf("quay", "a/b")) {
            rule.onNode(hasSetTextAction()).performTextReplacement(bad)
            rule.onNodeWithText(store.renameError("harbour", bad)!!).assertExists()
            rule.onNodeWithText("OK").assertIsNotEnabled()
            // ⚠ The store itself refuses the same name in the same words.
            assertEquals(store.renameError("harbour", bad), store.rename("harbour", bad))
        }
        rule.onNode(hasSetTextAction()).performTextReplacement("pier")
        rule.onNodeWithText("OK").assertIsEnabled().performClick()
        assertEquals("pier", given)
    }
}
