package com.abrah.nightmare.music

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.HexAnima
import com.abrah.nightmare.ModelInstaller
import com.abrah.nightmare.Prefs
import com.abrah.nightmare.SharedFiles
import com.abrah.nightmare.sparseFile
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** ⭐⭐ The music engines are a download ([MusicEngine.MUSIC], [MusicEngine.FLASH_PACK]) unless the build carries them. */
@RunWith(RobolectricTestRunner::class)
class MusicEngineDownloadTest {
    private val app: Context get() = ApplicationProvider.getApplicationContext()
    private val skel = "libggml-htp-v79.so"
    private lateinit var libs: File

    @Before fun noLibs() {
        libs = File(app.cacheDir, "libs").apply { deleteRecursively(); mkdirs() }
        app.applicationInfo.nativeLibraryDir = libs.absolutePath
    }

    @After fun clean() {
        for (p in listOf(MusicEngine.MUSIC, MusicEngine.FLASH_PACK, pack(File("none"), 0))) p.dir(app).deleteRecursively()
    }

    /** ⚠ A fixed time: a zip carries its files' times in steps of 2 s, and the same one made twice must have one sha256. */
    private fun zip(vararg files: Pair<String, String>) = File(app.cacheDir, "e.zip").apply {
        ZipOutputStream(outputStream()).use { z -> files.forEach { (n, t) -> z.putNextEntry(ZipEntry(n).apply { time = 1_700_000_000_000 }); z.write(t.toByteArray()); z.closeEntry() } }
    }

    /** A program of 7 bytes and a skel of 4, as [zip] makes them. */
    private fun pack(zip: File, bytes: Long = zip.length(), sha: String = if (zip.isFile) SharedFiles.sha256(zip) else "", before: Pair<String, Map<String, Long>>? = null) = MusicEngine.Pack(
        "Test engine", "https://github.com/x/test-engine-1.zip", bytes, sha,
        listOf(Triple(MusicEngine.MAIN, 7L, ""), Triple(skel, 4L, "")), "ci-1", "test-engine", ".test-engine", MusicEngine::jniName, before,
    )

    @Test fun githubFirstAndTheMirrorSettingHuggingFaceFirst() {
        for (p in listOf(MusicEngine.MUSIC, MusicEngine.FLASH_PACK)) {
            assertEquals(listOf(p.url, p.hfUrl), MusicEngine.sources(p, Prefs.HF_ORIGIN))
            assertEquals(listOf(p.hfUrl, p.url), MusicEngine.sources(p, Prefs.HF_MIRROR))
            assertEquals("one archive under one name on both", p.url.substringAfterLast('/'), p.hfUrl.substringAfterLast('/'))
            assertTrue("the mirror setting rewrites only this address", p.hfUrl.startsWith(Prefs.HF_ORIGIN))
            assertEquals("the release is named as its file", p.url.substringAfterLast('/').removeSuffix(".zip"), p.url.substringBeforeLast('/').substringAfterLast('/'))
        }
    }

    /** ⭐ An app may not start a file of its own data folder: the system's linker does. The names are the ones the bundled files had. */
    @Test fun aDownloadedProgramIsStartedThroughTheLinker() {
        for ((name, file) in listOf(
            MusicEngine.MAIN to "music-engine/libace_synth.so", MusicEngine.LM to "music-engine/libace_lm.so",
            MusicEngine.YUE to "music-engine/libyue_synth.so", MusicEngine.TRANSCRIBE to "music-engine/libyue_transcribe.so",
            MusicEngine.FLASH to "flash-engine/libflash_cli.so",
        )) assertEquals(listOf(HexAnima.LINKER, File(app.filesDir, file).absolutePath), MusicEngine.command(app, name))
        val run = File("src/main/java/com/abrah/nightmare/music/MusicNode.kt").readText()
        assertFalse("every start goes through command()", "MusicEngine.exe(" in run)
    }

    @Test fun aBuildThatCarriesTheFilesStartsThemItself() {
        val p = MusicEngine.FLASH_PACK
        for ((n, size, _) in p.files) sparseFile(File(libs, MusicEngine.flashJniName(n)), size)
        assertTrue(MusicEngine.bundled(app, p))
        assertEquals(listOf(File(libs, "libflash_cli.so").absolutePath), MusicEngine.command(app, MusicEngine.FLASH))
        assertFalse("each engine for itself", MusicEngine.bundled(app, MusicEngine.MUSIC))
        // A build may carry a part of a pack, for the models it offers. The old, unstripped program is no part of it.
        File(libs, "libflash_ggml-htp-v73.so").delete()
        assertTrue(MusicEngine.bundled(app, p))
        sparseFile(File(libs, "libflash_cli.so"), 28_000_000)
        assertFalse(MusicEngine.bundled(app, p))
    }

    /** ⭐ After the update: the models are here, and of the engine only the old version's links, which lead nowhere. */
    @Test fun whatAnOlderVersionLeftIsNoEngineAndIsReplaced() {
        val z = zip("LICENSES.txt" to "MIT", "libace_synth.so" to "program", skel to "skel")
        val p = pack(z)
        p.dir(app).mkdirs()
        File(p.dir(app), skel).writeText("")
        p.stamp(app).writeText("ci-1")
        assertFalse(MusicEngine.isInstalled(app, p))
        MusicEngine.installFrom(app, p, z)
        assertTrue(MusicEngine.isInstalled(app, p))
        assertEquals("program", p.file(app, MusicEngine.MAIN).readText())
        assertEquals("the pushed archive stays, nothing else is left", setOf("libace_synth.so", skel, ".test-engine"), p.dir(app).list()!!.toSet())
        // The next archive has a new address: this one is no longer the engine.
        p.stamp(app).writeText("https://github.com/x/test-engine-0.zip")
        assertFalse(MusicEngine.isInstalled(app, p))
    }

    /** ⭐ After an update that brings a new archive: the one from before is an engine still, offline too, and only [MusicEngine.refresh] replaces it. */
    @Test fun theArchiveBeforeStaysAnEngineUntilTheNewOneCame() {
        val z = zip("libace_synth.so" to "program", skel to "skel")
        val old = "https://github.com/x/test-engine-0.zip"
        val p = pack(z, before = old to mapOf(MusicEngine.MAIN to 5L, skel to 4L))
        p.dir(app).mkdirs()
        p.file(app, MusicEngine.MAIN).writeText("older")
        p.file(app, skel).writeText("skel")
        p.stamp(app).writeText(old)
        assertTrue("a song starts with it", MusicEngine.isInstalled(app, p))
        assertFalse(MusicEngine.isNewest(app, p))
        MusicEngine.withEngine(app, p, 100, {}, { false }) {}
        assertEquals("a model's download leaves it", "older", p.file(app, MusicEngine.MAIN).readText())
        // The new one cannot be had (here for want of space, as with no network an IOException): the old one stays whole and the song goes on.
        val none = pack(z, bytes = 1L shl 60, before = p.before)
        assertFalse(MusicEngine.refresh(app, none, { error("nothing was fetched") }))
        assertTrue(MusicEngine.isInstalled(app, none))
        assertEquals("older", p.file(app, MusicEngine.MAIN).readText())
        // A new archive that is not whole changes no file, and one cut off between two renames leaves an engine too.
        val short = zip("libace_synth.so" to "program")
        assertThrows(IOException::class.java) { MusicEngine.installFrom(app, pack(short, before = p.before), short) }
        assertEquals("older", p.file(app, MusicEngine.MAIN).readText())
        p.file(app, MusicEngine.MAIN).writeText("program")
        assertTrue(MusicEngine.isInstalled(app, p))
        assertFalse(MusicEngine.isNewest(app, p))
        MusicEngine.installFrom(app, p, zip("libace_synth.so" to "program", skel to "skel"))
        assertTrue(MusicEngine.isNewest(app, p))
        assertTrue(MusicEngine.refresh(app, p, { error("nothing to fetch") }))
        // Another older archive, or one with a file cut short, is no engine.
        p.stamp(app).writeText("https://github.com/x/test-engine-00.zip")
        assertFalse(MusicEngine.isInstalled(app, p))
    }

    /** ⭐ Archive 5 repairs a hang: a phone with 2 or 1 still plays offline, and its next new song on the NPU fetches 5 first. Its kept songs stay. */
    @Test fun aPhoneWithAnOlderMusicEngineMovesToTheRepairedOneAtItsNextNewSong() {
        val p = MusicEngine.MUSIC
        val at = "https://github.com/AbrahamPaulJ/nightmare-mobile/releases/download/"
        assertEquals(at + "music-engine-5/music-engine-5.zip", p.url)
        val two = p.before!!
        val one = p.older.single()
        assertEquals(at + "music-engine-2/music-engine-2.zip", two.first)
        assertEquals(at + "music-engine-1/music-engine-1.zip", one.first)
        assertEquals("the libraries are as long as they were", listOf(MusicEngine.YUE), p.files.filter { two.second[it.first] != it.second }.map { it.first })
        assertEquals(listOf(MusicEngine.YUE), p.files.filter { one.second[it.first] != it.second }.map { it.first })
        p.dir(app).mkdirs()
        for ((had, yue) in listOf(two to "ace-ci-52038692320+009", one to "ace-ci-52038692320")) {
            for ((n, size) in had.second) sparseFile(p.file(app, n), size)
            p.stamp(app).writeText(had.first)
            assertTrue(MusicEngine.isInstalled(app))
            assertFalse(MusicEngine.isNewest(app, p))
            assertEquals(yue, MusicEngine.yueBuild(app))
            assertEquals("ace-ci-51776487689", MusicEngine.build(app))
        }
        sparseFile(p.file(app, MusicEngine.YUE), 5)
        assertFalse("a file cut short", MusicEngine.isInstalled(app))
        for ((n, size, _) in p.files) sparseFile(p.file(app, n), size)
        p.stamp(app).writeText(p.url)
        assertEquals("ace-ci-52038692320+009+012+016", MusicEngine.yueBuild(app))
        assertEquals(MusicEngine.MUSIC_BUILD, MusicEngine.build(app))
        val src = File("src/main/java/com/abrah/nightmare/music/MusicNode.kt").readText()
        assertEquals("one way, never a condition", 1, Regex("MusicEngine\\.refresh\\(").findAll(src).count())
        for (f in listOf("suspend fun renderSong(", "suspend fun renderYue(", "suspend fun transcribe(")) {
            val from = src.indexOf(f)
            assertTrue(f, from > 0)
            val fetch = src.indexOf("if (device != \"CPU\") newestEngine(context, MusicEngine.", from)
            assertTrue("$f after the engine is there, before it starts", fetch in src.indexOf("needEngine(", from) until src.indexOf("runEngine(", from))
        }
        assertEquals("a kept song is filed under the build that first made it", 3, Regex("sha\\(.*MusicEngine\\.BUILD\\b").findAll(src).count())
        assertEquals("ace-ci-51776487689", MusicEngine.BUILD)
    }

    /** ⭐ Flash's archive 2 repairs a hang: a phone with 1 (1.6.489 to 1.6.500) still plays offline, and its next new song fetches 2 first. Its kept songs stay. */
    @Test fun aPhoneWithFlashEngineOneMovesToTheRepairedOneAtItsNextNewSong() {
        val p = MusicEngine.FLASH_PACK
        assertTrue(p.url.endsWith("/flash-engine-2/flash-engine-2.zip"))
        val (url, sizes) = p.before!!
        assertEquals("https://github.com/AbrahamPaulJ/nightmare-mobile/releases/download/flash-engine-1/flash-engine-1.zip", url)
        assertEquals(5_605_016L, sizes[MusicEngine.FLASH])
        p.dir(app).mkdirs()
        for ((n, size) in sizes) sparseFile(p.file(app, n), size)
        p.stamp(app).writeText(url)
        assertTrue(MusicEngine.isFlashInstalled(app))
        assertFalse(MusicEngine.isNewest(app, p))
        val src = File("src/main/java/com/abrah/nightmare/music/MusicNode.kt").readText()
        val at = src.indexOf("suspend fun renderFlash(")
        val fetch = src.indexOf("newestEngine(context, MusicEngine.FLASH_PACK, ", at)
        assertTrue("after the look for a kept song, before the engine starts", fetch in src.indexOf("keptSong(", at) until src.indexOf("runEngine(", at))
        assertTrue("a kept song is filed under the build that first made it", "MusicEngine.FLASH_SONGS + " in src)
        assertEquals("flash-ci-51491687746", MusicEngine.FLASH_SONGS)
    }

    @Test fun aWrongArchiveIsRefusedAndNotKept() {
        val z = zip("libace_synth.so" to "program", skel to "skel")
        for (p in listOf(pack(z, sha = "0".repeat(64)), pack(z, bytes = z.length() + 1))) {
            assertThrows(IOException::class.java) { MusicEngine.installFrom(app, p, z) }
            assertFalse(MusicEngine.isInstalled(app, p))
            assertEquals(emptyList<String>(), p.dir(app).list()!!.toList())
        }
        val short = zip("libace_synth.so" to "program")
        assertThrows("a file is missing in it", IOException::class.java) { MusicEngine.installFrom(app, pack(short), short) }
        assertFalse(MusicEngine.isInstalled(app, pack(short)))
    }

    /** ⭐ Installed once, a model's download reports its own numbers and nothing is asked of the network. */
    @Test fun aModelsDownloadAsksForTheEngineOnlyWhenItIsNotHere() {
        val z = zip("libace_synth.so" to "program", skel to "skel")
        val p = pack(z)
        MusicEngine.installFrom(app, p, z)
        val seen = mutableListOf<ModelInstaller.Progress>()
        MusicEngine.withEngine(app, p, 100, { seen += it }, { false }) { it(ModelInstaller.Progress("downloading", 40, 100)) }
        assertEquals(listOf(ModelInstaller.Progress("downloading", 40, 100)), seen)
        val model = File("src/main/java/com/abrah/nightmare/music/MusicModel.kt").readText()
        assertEquals("ACE-Step, XL, YuE2, its VAE and its covers", 5, Regex("MusicEngine\\.music, ").findAll(model).count())
        assertEquals(1, Regex("MusicEngine\\.FLASH_PACK, ").findAll(model).count())
    }

    /** ⭐ A song made before plays without an engine, so each route looks for it first and asks for the engine after. */
    @Test fun aKeptSongIsLookedForBeforeTheEngineIsAskedFor() {
        val src = File("src/main/java/com/abrah/nightmare/music/MusicNode.kt").readText()
        for ((from, kept) in listOf("suspend fun renderSong(" to "keptSong(context, r, key, out", "suspend fun renderFlash(" to "keptSong(context, r, key, out", "suspend fun renderYue(" to "keptSong(context, r, key, out", "suspend fun transcribe(" to "transcribed before")) {
            val at = src.indexOf(from)
            assertTrue(from, at > 0)
            val engine = src.indexOf("needEngine(context", at)
            assertTrue("$from looks for the kept one first", src.indexOf(kept, at) in at until engine)
            assertTrue("$from asks before it starts the engine", engine < src.indexOf("runEngine(", at))
        }
        // ⚠ The three say so through one function, which starts nothing itself.
        val kept = src.indexOf("suspend fun keptSong(")
        val body = src.substring(kept, src.indexOf("\n    }", kept))
        assertTrue("it says the song was kept", "say(MusicLog.KEPT)" in body)
        assertTrue("it needs no engine", "needEngine(" !in body && "runEngine(" !in body)
    }
}
