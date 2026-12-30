package com.abrah.nightmare

import androidx.compose.runtime.snapshots.Snapshot
import kotlin.concurrent.thread
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * ⚠⚠ Compose state born on a background thread while a page is being drawn cannot be read by that page: "Reading a state that was created after the
 * snapshot was taken", a crash at the app's start (2026-12-30, [PromptTokens], first touched by the thread that loads it). [NightmareApp] makes them all first.
 * ⚠ An object is made once in a process: without the cure this fails only where nothing before it in the same JVM has touched them, so run it alone to see it.
 */
@RunWith(RobolectricTestRunner::class)
class StateBeforeThePageTest {

    private fun readableByAnOpenPage(touch: () -> Any?) {
        val page = Snapshot.takeSnapshot()
        try {
            thread { touch() }.join()
            page.enter { touch() }
        } finally {
            page.dispose()
        }
    }

    @Test fun promptTokens() = readableByAnOpenPage { PromptTokens.loadedVocabularies() }
    @Test fun promptPacks() = readableByAnOpenPage { PromptPacks.undoOf("n", "") }
    @Test fun finishNow() = readableByAnOpenPage { FinishNow.shown }
}
