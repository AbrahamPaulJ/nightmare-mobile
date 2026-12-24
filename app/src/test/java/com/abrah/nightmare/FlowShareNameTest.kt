package com.abrah.nightmare

import com.abrah.nightmare.canvas.WorkflowStore
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * ⭐ A flow named in Japanese, Korean, Russian or Chinese was shared as nightmare.json (the file name kept only
 * A-Z and digits), and the receiver's import, Latin-only too, named it "nightmare" or "imported".
 */
class FlowShareNameTest {
    @get:Rule val tmp = TemporaryFolder()

    /** The name the receiving phone saves a flow under, when it was shared under [name]. */
    private fun sentAndImported(name: String): String {
        val store = WorkflowStore(tmp.root)
        return importName(Share.sanitise(name) + ".json", emptySet()) { store.validName(it) == null }
    }

    @Test
    fun aFlowKeepsItsNameInAnyScript() {
        for (name in listOf("猫の絵", "Портрет", "고양이 그림", "人像 2", "Café look", "my-flow_3")) {
            assertEquals(name, Share.sanitise(name))
            assertEquals(name, sentAndImported(name))
        }
    }

    @Test
    fun aFileNameStillCannotLeaveItsFolder() {
        assertEquals("ab", Share.sanitise("a/../b"))
        assertEquals("nightmare", Share.sanitise("../.."))
        assertEquals(40, Share.sanitise("画".repeat(60)).length)
    }
}
