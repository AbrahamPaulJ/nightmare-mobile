package com.abrah.nightmare

import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.canvas.Pt
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * ⭐ Audit A08-2: a finger's steps are applied to the canvas as it is NOW. What the view model wrote between a press
 * and a lift (here an edit) was undone by the lift's press-time copy, and that was what got saved.
 */
@RunWith(RobolectricTestRunner::class)
class GestureStepTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val vm = HarnessViewModel(app)

    @org.junit.After fun stop() { vm.viewModelScope.cancel() }

    @Test
    fun anEditUnderAFingerIsKeptByTheLift() {
        val types = NODE_TYPES
        val node = vm.canvas.workflow.graph.nodes.first().id
        val far = Pt(-5000f, -5000f)
        val view = vm.canvas.viewport
        vm.gesture { it.press(far, types) }
        vm.gesture { it.drag(far, Pt(40f, 40f), types) }
        vm.editCanvas { it.setParam(node, "under_a_finger", "kept") }
        vm.gesture { it.drag(far, Pt(40f, 40f), types) }
        val after = vm.gesture { it.release(far, types) }
        assertEquals("kept", after.workflow.graph.byId.getValue(node).params["under_a_finger"])
        assertEquals("kept", vm.canvas.workflow.graph.byId.getValue(node).params["under_a_finger"])
        assertNotEquals("the pan was lost", view, vm.canvas.viewport)
    }
}
