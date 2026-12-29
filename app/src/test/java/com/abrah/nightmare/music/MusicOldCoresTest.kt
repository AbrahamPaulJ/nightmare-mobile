package com.abrah.nightmare.music

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.CpuFeatures
import com.abrah.nightmare.DeviceProbe
import com.abrah.nightmare.sparseFile
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** ⭐ A phone whose cores lack the int8 matrix instructions (the 888): ACE-Step 1.5 from its own archive, and nothing else of Music. */
@RunWith(RobolectricTestRunner::class)
class MusicOldCoresTest {
    private val app: Context get() = ApplicationProvider.getApplicationContext()
    private val sd888 = DeviceProbe.Caps(arch = 68, vtcmMb = 4, measured = false, soc = "SM8350")
    private val elite = DeviceProbe.Caps(arch = 79, vtcmMb = 8, measured = true, soc = "SM8750")

    @Before fun old() { CpuFeatures.i8mmForTest = false; CpuFeatures.v82ForTest = true }

    @After fun clean() { CpuFeatures.i8mmForTest = null; CpuFeatures.v82ForTest = null }

    @Test fun onlyAceStepIsOffered() {
        val ids = listOf(MusicNode.TURBO, MusicNode.XL, MusicNode.YUE, MusicNode.FLASH)
        assertEquals(listOf(MusicNode.TURBO), MusicNode.modelsOffered(ids, MusicNode.TURBO, sd888))
        assertFalse("covers", MusicNode.coversOn(sd888))
        // the controls: by the cores and not by the chip's name, and nothing changes where they have the instructions
        assertEquals(listOf(MusicNode.TURBO), MusicNode.modelsOffered(ids, MusicNode.TURBO, elite))
        CpuFeatures.i8mmForTest = true
        assertEquals(ids, MusicNode.modelsOffered(ids, MusicNode.TURBO, elite))
        assertTrue(MusicNode.coversOn(elite))
    }

    @Test fun itsCardsDoNotBlameTheNpu() {
        for (m in listOf(MusicNode.XL, MusicNode.YUE, MusicNode.FLASH)) assertFalse(m, MusicNode.saysNotHere(m, sd888, installed = true))
    }

    @Test fun aSavedGraphWithSuchAModelAsksForNoDownload() {
        for (m in listOf(MusicNode.XL, MusicNode.YUE, MusicNode.FLASH)) {
            assertNull(m, MusicNode.downloadFor(m, ace = true, xl = false, yue = false, xlRuns = MusicNode.runsOn(MusicNode.XL, sd888),
                flashRuns = MusicNode.runsOn(MusicNode.FLASH, sd888), yueRuns = MusicNode.runsOn(MusicNode.YUE, sd888)))
        }
    }

    @Test fun aceStepHasAnArchiveOfItsOwnThere() {
        assertSame(MusicEngine.MUSIC_V82, MusicEngine.music)
        assertSame(MusicEngine.MUSIC_V82, MusicEngine.packOf(MusicEngine.MAIN))
        assertEquals(listOf(MusicEngine.MAIN, MusicEngine.LM), MusicEngine.MUSIC_V82.files.map { it.first })
        assertNotEquals("a folder of its own", MusicEngine.MUSIC.dir(app), MusicEngine.MUSIC_V82.dir(app))
        for ((n, _, sha) in MusicEngine.MUSIC_V82.files) assertNotEquals("the other build", MusicEngine.FILES.first { it.first == n }.third, sha)
        CpuFeatures.i8mmForTest = true
        assertSame(MusicEngine.MUSIC, MusicEngine.music)
    }

    /** ⚠ Cores older still (no dotprod or no fp16): no build of ACE-Step either, so nothing is offered, downloaded or started. */
    @Test fun nothingRunsOnOlderCores() {
        CpuFeatures.v82ForTest = false
        val ids = listOf(MusicNode.TURBO, MusicNode.XL, MusicNode.YUE, MusicNode.FLASH)
        for (m in ids) assertFalse(m, MusicNode.runsOn(m, sd888))
        assertFalse(MusicNode.coversOn(sd888))
        for (n in listOf(MusicEngine.MAIN, MusicEngine.LM)) {
            val e = assertThrows(n, IllegalStateException::class.java) { MusicEngine.command(app, n) }
            assertEquals("this music model does not run on this phone", e.message)
        }
        val vm = java.io.File("src/main/java/com/abrah/nightmare/HarnessViewModel.kt").readText()
        assertTrue("no download is asked for it", "if (!runs(model.orEmpty())) null else com.abrah.nightmare.music.MusicNode.downloadFor(" in vm)
        val card = vm.substringAfter("fun refreshMusic() {").substringBefore("fun installMusic()")
        assertTrue("its card offers no download", "supported = com.abrah.nightmare.music.MusicNode.runsOn(com.abrah.nightmare.music.MusicNode.TURBO, DeviceProbe.caps())" in card)
        CpuFeatures.i8mmForTest = true
        assertTrue("the control: with i8mm the other question is not asked", MusicNode.runsOn(MusicNode.TURBO, elite))
    }

    /** ⚠ An older engine with the instructions (1.6.489 to 1.6.491 gave engine 1 to every phone) could only crash here: it is no engine, and it goes. */
    @Test fun anOlderEngineIsNoEngineThere() {
        val p = MusicEngine.MUSIC
        assertEquals(2, p.before.size)
        for ((url, sizes) in p.before) {
            CpuFeatures.i8mmForTest = false
            p.dir(app).mkdirs()
            for ((n, size) in sizes) sparseFile(p.file(app, n), size)
            p.stamp(app).writeText(url)
            assertFalse("the next song asks for its own", MusicEngine.isInstalled(app))
            CpuFeatures.i8mmForTest = true
            assertTrue("the control", MusicEngine.isInstalled(app))
            p.dir(app).deleteRecursively()
        }
    }

    /** ⚠ The last gate: a program built with the instructions never starts there, whoever asks. */
    @Test fun noProgramWithTheInstructionsStarts() {
        for (n in listOf(MusicEngine.YUE, MusicEngine.TRANSCRIBE, MusicEngine.FLASH)) {
            val e = assertThrows(n, IllegalStateException::class.java) { MusicEngine.command(app, n) }
            assertEquals(MusicNode.oldCores(), e.message)
        }
        for (n in listOf(MusicEngine.MAIN, MusicEngine.LM)) assertTrue(n, MusicEngine.command(app, n).last().endsWith(MusicEngine.jniName(n)))
        CpuFeatures.i8mmForTest = true
        assertTrue(MusicEngine.command(app, MusicEngine.YUE).isNotEmpty())
    }
}
