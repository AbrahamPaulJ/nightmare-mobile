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
            override fun evaluate() = withDeadApplier {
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

    /** `AndroidUiDispatcher.Main` as it is once a looper reset dropped its message: "already scheduled". Put back after. */
    private fun withDeadApplier(block: () -> Unit) {
        val type = Class.forName("androidx.compose.ui.platform.AndroidUiDispatcher")
        val companion = type.getDeclaredField("Companion").apply { isAccessible = true }.get(null)
        val main = companion.javaClass.getMethod("getMain").invoke(companion) as kotlin.coroutines.CoroutineContext
        val dispatcher = main[kotlin.coroutines.ContinuationInterceptor]!!
        val flags = listOf("scheduledTrampolineDispatch", "scheduledFrameDispatch").map { type.getDeclaredField(it).apply { isAccessible = true } }
        val was = flags.map { it.getBoolean(dispatcher) }
        flags.forEach { it.setBoolean(dispatcher, true) }
        try { block() } finally { flags.zip(was).forEach { (f, v) -> f.setBoolean(dispatcher, v) } }
    }
}
