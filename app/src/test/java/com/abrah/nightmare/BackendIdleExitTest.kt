package com.abrah.nightmare

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ⭐ Audit A05-3: closing the app (a swipe from recents, the notification's Exit) stops the backend under the app's
 * own render, never under an API client's: that one failed with a backend error.
 */
class BackendIdleExitTest {
    @Test
    fun closingTheAppLeavesAnApiClientsRenderAlone() {
        assertFalse(BackendIdle.abandons(running = true, lockHolder = "api"))
        assertFalse(BackendIdle.abandons(running = true, lockHolder = "a1111"))
        // The app's own render is abandoned with the app, as before; so is a model that only sits loaded.
        assertTrue(BackendIdle.abandons(running = true, lockHolder = BackendIdle.CANVAS))
        assertTrue(BackendIdle.abandons(running = true, lockHolder = null))
        assertTrue(BackendIdle.abandons(running = false, lockHolder = "api"))
        assertTrue(BackendIdle.abandons(running = false, lockHolder = null))
    }
}
