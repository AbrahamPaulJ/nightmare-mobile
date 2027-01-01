package com.abrah.nightmare

import androidx.compose.runtime.MutableState
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import java.io.File
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** ⚠ TG-103: a download that ended, however it did, is not what a later crash is blamed on. */
@RunWith(RobolectricTestRunner::class)
class DownloadLeavesNoCrashNoteTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val vm = HarnessViewModel(app)
    private val note = File(app.filesDir, "in-flight.txt")

    @After fun gone() { busy(false); CrashReport.clear(app); vm.viewModelScope.cancel() }

    @Suppress("UNCHECKED_CAST")
    private fun busy(on: Boolean) {
        (HarnessViewModel::class.java.getDeclaredField("busy\$delegate").apply { isAccessible = true }.get(vm) as MutableState<Boolean>).value = on
    }

    private fun call(name: String, vararg args: String) {
        HarnessViewModel::class.java.getDeclaredMethod(name, *args.map { String::class.java }.toTypedArray()).apply { isAccessible = true }.invoke(vm, *args)
    }

    private val endings = listOf<Pair<String, () -> Unit>>(
        "done" to { call("downloadSucceeded", "MODEL") },
        "failed" to { call("downloadFailed", "MODEL", "no network") },
        "cancelled" to { call("downloadCancelled") },
    )

    @Test
    fun everyEndingTakesTheNoteAway() {
        for ((name, end) in endings) {
            CrashReport.mark(app, "downloading MODEL")
            CrashReport.onWriter().get()
            assertTrue("the control: $name", note.exists())
            end()
            assertEquals(name, false, note.exists())
        }
    }

    /** ⚠ A run that goes on beside the download keeps what it wrote there, through the download's progress and its end. */
    @Test
    fun aRunBesideItKeepsItsNote() {
        fun ticked() {
            vm.installing = ModelCatalog.builtIn.first().id
            vm.tickProgress(ModelInstaller.Progress("downloading", 1, 2))
            CrashReport.onWriter().get()
        }
        for ((name, end) in endings) {
            CrashReport.mark(app, "rendering $name")
            CrashReport.onWriter().get()
            busy(true)
            ticked()
            end()
            assertEquals("rendering $name", note.readLines().first())
            busy(false)
            CrashReport.clear(app)
        }
        ticked()
        assertTrue("the control: alone it does write one", note.readLines().first().startsWith("downloading "))
        vm.installing = null
    }
}
