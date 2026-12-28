package com.abrah.nightmare

import android.app.NotificationManager
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.canvas.defaultWorkflow
import com.abrah.nightmare.ui.gb2
import com.abrah.nightmare.ui.progressSizes
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.io.IOException

/** ⭐ What a new user meets while the first model comes down: the notice, the popup, the sizes and the two errors. */
@RunWith(RobolectricTestRunner::class)
class FirstRunWordsTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()

    @After
    fun backToThePhonesLanguage() = AppLanguage.choose(app, "")

    /** ⚠ Both notices did nothing when tapped. */
    @Test
    fun aTapOnADownloadNoticeOpensTheApp() {
        val nm = shadowOf(app.getSystemService(NotificationManager::class.java))
        fun opens() = shadowOf(nm.allNotifications.single().contentIntent).savedIntent.component?.className
        DownloadNotice.progress(app, "Z-Image Turbo", "downloading", 0.5f)
        assertEquals(MainActivity::class.java.name, opens())
        DownloadNotice.done(app, "Z-Image Turbo", ok = true)
        assertEquals(MainActivity::class.java.name, opens())
        DownloadNotice.clear(app)
    }

    @Test
    fun runDuringItsOwnModelsDownloadShowsThePopupAgain() {
        // ⚠ The model is the process's: one an earlier test picked, and this host cannot run, is refused with no popup.
        SelectedModel.set(app, V1_MODEL)
        val vm = HarnessViewModel(app)
        try {
            vm.openWorkflow(defaultWorkflow())
            vm.runCanvas()
            repeat(400) {
                shadowOf(android.os.Looper.getMainLooper()).idle()
                if (vm.missingModel == null) Thread.sleep(5)
            }
            assertNotNull("the popup: error=${vm.runError} busy=${vm.busy} lock=${RunLock.heldBy} ${DeviceProbe.caps()}", vm.missingModel)
            val asked = vm.missingModel!!
            vm.installing = asked.installId
            vm.dismissMissingModel() // Hide
            assertNotNull("the run is still refused", vm.runCanvas())
            assertEquals(asked.installId, vm.missingModel?.installId)
            assertEquals("no line beside the popup", null, vm.runError)

            // ⚠ A folder move is not the flow's download: it keeps its line, and asks nothing.
            vm.dismissMissingModel()
            vm.installing = "\u0000move" // HarnessViewModel.MOVE_ID
            assertNotNull(vm.runCanvas())
            assertEquals(null, vm.missingModel)
            assertEquals(app.getString(R.string.run_models_moving), vm.runError)
        } finally { vm.viewModelScope.cancel(); vm.installing = null }
    }

    /** ⭐ A file the person picked: there is nothing to download again. */
    @Test
    fun anImportThatHasNoRoomSaysToImportAgain() {
        val said = CustomModels.importFailed(app, "My Klein", IOException("parts", ModelInstaller.NoSpace(2_700_000_000, 1_000_000_000)))
        assertEquals("import failed: not enough storage for \"My Klein\". Free some space and import again", said)
        assertEquals("import failed: no .bin inside", CustomModels.importFailed(app, "x", IOException("no .bin inside")))
    }

    @Test
    fun theProgressCountsAsTheCardDoes() {
        val whole = 1007L shl 20
        assertEquals("0.49" to gb2(whole), progressSizes(500L shl 20, whole, gb = true))
        assertEquals("40" to "300 MB", progressSizes(40L shl 20, 300L shl 20))
        assertEquals("1.00" to "2.00 GB", progressSizes(1L shl 30, 2L shl 30))
    }

    @Test
    fun noRoomAndNoAnswerAreSaidInThePersonsLanguage() {
        val room = IOException("import failed", ModelInstaller.NoSpace(8_950_000_000, 5_090_000_000))
        val silent = ModelInstaller.NoAnswer("example.org", false, "example.org did not answer (x.bin).", IOException("timeout"))
        val partly = ModelInstaller.NoAnswer("example.org", true, "example.org did not answer (x.bin).", IOException("timeout"), kept = true)
        assertEquals(
            "This needs 9.0 GB free, and the phone has 5.0 GB. Free some space, then download again.", ModelInstaller.whyFailed(app, room),
        )
        val en = listOf(room, silent, partly).map { ModelInstaller.whyFailed(app, it) }
        for (tag in listOf("ja", "ko", "zh", "ru")) {
            AppLanguage.choose(app, tag)
            val there = listOf(room, silent, partly).map { ModelInstaller.whyFailed(app, it) }
            for ((a, b) in en.zip(there)) assertFalse("$tag: $b", a == b || "did not answer" in b || "free" in b)
            assertTrue(tag, "9.0" in there[0] && "5.0" in there[0] && "example.org" in there[1] && "example.org" in there[2])
        }
        assertTrue("the log keeps the English", room.cause!!.message!!.startsWith("not enough free space: need ~"))
    }
}
