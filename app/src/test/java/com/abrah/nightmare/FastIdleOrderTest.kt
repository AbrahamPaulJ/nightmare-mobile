package com.abrah.nightmare

import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * ⭐ What a background thread leaves between two tests must not hang the next one ([FastIdle]). The Compose rule waits for idle
 * before the body; with FastIdle inside it this test sat in that wait and its body never ran.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class FastIdleOrderTest {
    @get:Rule(order = FastIdle.OUTER)
    val fastIdle = FastIdle()

    @get:Rule
    val rule = createComposeRule()

    /** Before every other rule: Compose's applier is dead and a write is waiting, as after an unlucky test. */
    @get:Rule(order = FastIdle.OUTER - 1)
    val leftOver = TestRule { base, _ ->
        object : org.junit.runners.model.Statement() {
            override fun evaluate() = ComposeMain.whileDead {
                val state = mutableStateOf(0)
                // ⚠ A state's first snapshot does not count its writes as changes: move past it, or nothing is pending.
                Snapshot.takeMutableSnapshot().apply { enter { state.value++ }; apply() }
                Snapshot.sendApplyNotifications()
                Thread { state.value++ }.apply { start(); join() }
                assertTrue("the control: a change is waiting", Snapshot.current.hasPendingChanges())
                base.evaluate()
            }
        }
    }

    @Test
    fun aWriteLeftBetweenTestsDoesNotHangTheNextOne() {
        rule.setContent { Text("drawn") }
        rule.onAllNodesWithText("drawn").assertCountEquals(1)
    }

    /** ⭐ A model an earlier class chose is not the next one's: a picture of the starting flow was red by the order of the classes. */
    @Test
    fun aModelLeftByAnotherClassIsForgotten() {
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>()
        SelectedModel.set(ctx, ModelCatalog.all.first { it.family == Family.ANIMA }.id)
        ctx.getSharedPreferences("nightmare", 0).edit().clear().commit() // what the next test's own app has stored: nothing
        var seen: String? = null
        val body = object : org.junit.runners.model.Statement() { override fun evaluate() { seen = SelectedModel.id } }
        FastIdle().apply(body, org.junit.runner.Description.createTestDescription(FastIdleOrderTest::class.java, "y")).evaluate()
        org.junit.Assert.assertEquals(V1_MODEL, seen)
    }

    /** ⚠ [ResultsFullscreenTest] shares a JVM now: a class that runs after it must say so, not hang on what it left. */
    @Test
    fun aClassAfterTheLastOneFails() {
        var ran = false
        val body = object : org.junit.runners.model.Statement() { override fun evaluate() { ran = true } }
        val me = org.junit.runner.Description.createTestDescription(FastIdleOrderTest::class.java, "x")
        System.setProperty(FastIdle.LAST_RAN, "yes")
        try {
            val said = org.junit.Assert.assertThrows(IllegalStateException::class.java) { FastIdle().apply(body, me).evaluate() }
            assertTrue(said.message, "must be the last" in said.message!!)
        } finally {
            System.clearProperty(FastIdle.LAST_RAN)
        }
        assertTrue("the test itself does not run", !ran)
    }
}
