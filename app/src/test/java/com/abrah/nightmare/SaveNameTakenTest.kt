package com.abrah.nightmare

import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.canvas.RECIPES
import com.abrah.nightmare.canvas.WorkflowStore
import java.io.File
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * ⭐ The owner's call, 2026-12-24: Save under a name another saved flow has is refused in Rename's sentence. It replaced that
 * flow without a word. A flow saved again under its own name still replaces itself.
 */
@RunWith(RobolectricTestRunner::class)
class SaveNameTakenTest {

    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val dir = File(app.filesDir, "workflows")
    private val store = WorkflowStore(dir)
    private val vm = HarnessViewModel(app)

    @After
    fun close() = vm.viewModelScope.cancel()

    private fun open(recipe: String) = vm.openRecipe(RECIPES.first { it.id == recipe })
    private fun bytes(name: String) = File(dir, "$name.json").readBytes()
    private fun build(recipe: String) = RECIPES.first { it.id == recipe }.build()

    @Test
    fun aNameAnotherSavedFlowHasIsRefusedAndThatFlowIsKept() {
        store.save("harbour", build("img2img"), NODE_TYPES)
        val before = bytes("harbour")
        open("txt2img")
        val why = vm.workflowNameError("harbour")
        assertNotNull("the dialog says it, and its Save stays off", why)
        assertEquals("a space around it is the same name", why, vm.workflowNameError(" harbour "))
        vm.saveWorkflowAs("harbour")
        assertEquals("Save itself refuses it too", why, vm.workflowError)
        assertArrayEquals("the other flow is as it was", before, bytes("harbour"))
        assertNull("…and the canvas did not take its name", vm.currentWorkflowName)

        store.save("pier", build("txt2img"), NODE_TYPES)
        assertEquals("Rename's own sentence", store.rename("pier", "harbour"), why)
    }

    @Test
    fun aFlowSavedAgainUnderItsOwnNameReplacesItself() {
        open("txt2img")
        vm.saveWorkflowAs("harbour")
        assertEquals("harbour", vm.currentWorkflowName)
        val first = bytes("harbour")
        val prompt = vm.canvas.workflow.graph.nodes.first { it.type == "core.prompt" }.id
        vm.editCanvas { it.setParams(prompt, mapOf("prompt" to "a lighthouse")) }
        assertNull(vm.workflowNameError("harbour"))
        vm.saveWorkflowAs("harbour")
        assertNull(vm.workflowError)
        assertFalse("the new words are in the file", first.contentEquals(bytes("harbour")))
        // Another name makes a second flow, and then the first one's is another flow's.
        vm.saveWorkflowAs("pier")
        assertEquals("pier", vm.currentWorkflowName)
        assertNotNull(vm.workflowNameError("harbour"))
        vm.deleteSaved("harbour")
        assertNull("a deleted flow's name is free", vm.workflowNameError("harbour"))
    }

    /** ⚠ Whatever the file system says of "Harbour" beside "harbour", Save and Rename say the same. */
    @Test
    fun aNameThatDiffersInCaseIsDecidedAsRenameDecidesIt() {
        store.save("harbour", build("img2img"), NODE_TYPES)
        store.save("pier", build("img2img"), NODE_TYPES)
        open("txt2img")
        val save = vm.workflowNameError("Harbour")
        assertEquals(store.rename("pier", "Harbour"), save)
    }

    /** ⚠ The chat asks about a taken name first: the person's Replace replaces. */
    @Test
    fun aPersonWhoSaidReplaceReplaces() {
        store.save("harbour", build("img2img"), NODE_TYPES)
        val before = bytes("harbour")
        open("txt2img")
        vm.saveWorkflowAs("harbour", replace = true)
        assertNull(vm.workflowError)
        assertEquals("harbour", vm.currentWorkflowName)
        assertFalse(before.contentEquals(bytes("harbour")))
        assertNotNull("still no name that is not a plain one", vm.also { it.saveWorkflowAs("../x", replace = true) }.workflowError)
        assertTrue(File(dir, "harbour.json").isFile)
    }
}
