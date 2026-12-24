package com.abrah.nightmare

import android.os.Environment
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/**
 * ⭐ Security review, 2026-12-24: the launch's diagnostic files (`nightmare-dit-env.txt` and its siblings) were also read
 * from the public Download folder, where any app, or a file a browser saved, can put one once this app has All files
 * access. The env file goes whole into the engine's environment, which names the programs and libraries the engine
 * starts. They are read from the app's own external files folder only, which only this app and the shell can write.
 * ⚠ Robolectric for a `Context` and its two folders.
 */
@RunWith(RobolectricTestRunner::class)
class DiagnosticFilesTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()

    private val files = mapOf(
        "nightmare-dit-sigmas.txt" to "1.0,0.5,0",
        "nightmare-wan-vae-tile.txt" to "32",
        "nightmare-gpu-families.txt" to "zimage",
    )

    @Test
    fun aFileInThePublicDownloadFolderChangesNoLaunch() {
        val own = app.getExternalFilesDir(null)!!.apply { mkdirs() }
        val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).apply { mkdirs() }
        // ⚠ The control: two folders, or the lines below would prove nothing.
        assertNotEquals(own.canonicalFile, downloads.canonicalFile)
        val planted = files.map { (name, text) -> File(downloads, name).apply { writeText(text) } }
        try {
            assertTrue("the control: the files are there", planted.all { it.isFile })
            assertNull(BackendProcess.readDitSigmasOverride(app))
            assertNull(BackendProcess.readWanVaeTileOverride(app))
            assertEquals(emptySet<Family>(), BackendProcess.readGpuFamilies(app))
        } finally {
            planted.forEach { it.delete() }
        }
    }

    @Test
    fun theSameFilesInTheAppsOwnFolderAreRead() {
        val own = app.getExternalFilesDir(null)!!.apply { mkdirs() }
        val placed = files.map { (name, text) -> File(own, name).apply { writeText(text) } }
        try {
            assertEquals(listOf(1.0, 0.5, 0.0), BackendProcess.readDitSigmasOverride(app))
            assertEquals(32, BackendProcess.readWanVaeTileOverride(app))
            assertEquals(setOf(Family.ZIMAGE), BackendProcess.readGpuFamilies(app))
        } finally {
            placed.forEach { it.delete() }
        }
    }

    @Test
    fun aFilesTextIsTrimmedAndAnEmptyOrMissingOneIsNothing() {
        val folder = tmp.newFolder("own")
        File(folder, "nightmare-dit-env.txt").writeText("  GGML_HEXAGON_NHVX=4\n")
        assertEquals("GGML_HEXAGON_NHVX=4", BackendProcess.diagnosticText(folder, "nightmare-dit-env.txt"))
        File(folder, "nightmare-dit-chip.txt").writeText(" \n")
        assertNull(BackendProcess.diagnosticText(folder, "nightmare-dit-chip.txt"))
        assertNull(BackendProcess.diagnosticText(folder, "nightmare-dit-backend.txt"))
        // ⚠ A folder of that name is not a file, and no folder at all (shared storage not mounted) is not the working directory.
        File(folder, "nightmare-dit-params.txt").mkdirs()
        assertNull(BackendProcess.diagnosticText(folder, "nightmare-dit-params.txt"))
        assertNull(BackendProcess.diagnosticText(null, "nightmare-dit-env.txt"))
    }

    /** ⚠ The whole class of mistake, in the launch's own file: nothing there asks for the public folders again. */
    @Test
    fun theLaunchNamesNoPublicFolder() {
        val source = File("src/main/java/com/abrah/nightmare/BackendProcess.kt")
        assertTrue("source not found from ${File(".").absolutePath}", source.isFile)
        val text = source.readText()
        // ⚠ The control: a scan of the wrong file would pass for the wrong reason.
        assertTrue("nightmare-dit-env.txt" in text)
        assertFalse("getExternalStoragePublicDirectory" in text)
        assertFalse("DIRECTORY_DOWNLOADS" in text)
    }
}
