package com.abrah.nightmare

import java.io.File
import nightmare.StagedLibs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** ⭐ The build's guard against an APK whose prebuilt libraries are not the ones the app pins (`buildSrc`, [StagedLibs]). */
class StagedLibsTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun source(path: String) =
        listOf(File("src/main/java/com/abrah/nightmare/$path"), File("app/src/main/java/com/abrah/nightmare/$path")).first { it.isFile }.readText()

    /** A folder holding one small file per pin, and the pins that describe it. */
    private fun staged(): Pair<String, File> {
        val dir = tmp.newFolder()
        val kt = listOf("v75", "v79").joinToString("\n") { v ->
            val f = File(dir, "libggml-htp-$v.so").apply { writeText("skel $v") }
            "\"${f.name}\" to \"${StagedLibs.sha256(f)}\","
        }
        return kt to dir
    }

    @Test fun theRightFilesPass() {
        val (kt, dir) = staged()
        assertEquals(emptyList<String>(), StagedLibs.ditProblems(kt, dir, true))
    }

    @Test fun anotherEnginesFileFails() {
        val (kt, dir) = staged()
        File(dir, "libggml-htp-v79.so").writeText("skel v78")   // the same size, as a rebuilt skel has
        val bad = StagedLibs.ditProblems(kt, dir, false)
        assertTrue("$bad", bad.size == 1 && "libggml-htp-v79.so is " in bad[0])
    }

    @Test fun aMissingOrUnknownFileFails() {
        val (kt, dir) = staged()
        File(dir, "libggml-htp-v75.so").renameTo(File(dir, "libggml-htp-v99.so"))
        assertEquals(listOf("libggml-htp-v75.so is missing", "libggml-htp-v99.so is not pinned"), StagedLibs.ditProblems(kt, dir, false))
    }

    @Test fun aCleanCloneBuildsAndOurOwnReleaseDoesNot() {
        val (kt, _) = staged()
        assertEquals(emptyList<String>(), StagedLibs.ditProblems(kt, tmp.newFolder(), false))
        assertEquals(1, StagedLibs.ditProblems(kt, tmp.newFolder(), true).size)
    }

    /** ⚠ A pin list the check cannot read must fail it, never pass it. */
    @Test fun noPinsIsAFailure() {
        assertEquals(1, StagedLibs.ditProblems("", tmp.newFolder(), false).size)
    }

    /** ⭐ 2026-12-24: a checkout held the backend from before a fix, and nothing said so. */
    @Test fun anotherBackendFails() {
        val so = File(tmp.newFolder(), "libstable_diffusion_core.so").apply { writeText("core 2") }
        val tree = "a".repeat(40)
        val pin = "# a comment\r\n$tree ${StagedLibs.sha256(so)}\r\n"
        assertEquals(emptyList<String>(), StagedLibs.coreProblems(pin, tree, so))
        assertEquals(emptyList<String>(), StagedLibs.coreProblems(pin, null, so))
        // The source moved on and nobody staged a new library.
        assertEquals(1, StagedLibs.coreProblems(pin, "b".repeat(40), so).size)
        so.writeText("core 1")   // the same size, as the real one nearly was
        assertTrue("so is " in StagedLibs.coreProblems(pin, tree, so).single())
        so.delete()
        assertEquals(listOf("libstable_diffusion_core.so is missing"), StagedLibs.coreProblems(pin, tree, so))
        assertEquals(1, StagedLibs.coreProblems("", tree, so).size)
    }

    @Test fun readsTheAppsOwnPins() {
        assertEquals(DitEngine.SKELS, StagedLibs.ditPins(source("DitEngine.kt")))
        val music = com.abrah.nightmare.music.MusicEngine
        val want = music.FILES.associate { music.jniName(it.first) to it.third } + music.FLASH_FILES.associate { music.flashJniName(it.first) to it.third }
        assertEquals(want, StagedLibs.musicPins(source("music/MusicEngine.kt")))
    }

    /** ⭐ Qwen Image 2.1's fused blocks are on in the engine and were checked in INT8 only: 16-bit must turn them off. */
    @Test fun anEngineThatFusesQwenNeedsAnAppThatSaysNoFor16Bit() {
        val on = """static const bool on = [] { const char* e = getenv("NM_QWEN21_FUSED"); return e == nullptr || strcmp(e, "0") != 0; }();"""
        val key = """const val QWEN21_FUSED_KEY = "NM_QWEN21_FUSED""""
        val off = """if (spec?.family == Family.QWEN21 && !int8) mapOf(QWEN21_FUSED_KEY to "0") else emptyMap()"""
        val app = "$key\nunitEnv(spec) + qwenFusedEnv(spec, int8)\n$off"
        assertEquals("an engine without them", emptyList<String>(), StagedLibs.fusedProblems("another patch", ""))
        assertEquals(emptyList<String>(), StagedLibs.fusedProblems(on, app))
        assertEquals("an app that knows nothing of it", 1, StagedLibs.fusedProblems(on, "").size)
        assertEquals("written and never added to a launch", 1, StagedLibs.fusedProblems(on, "$key\n$off").size)
    }

    /** The pinned engines' own lists against this app, as the build checks them. */
    @Test fun thePinnedEnginesFitThisApp() {
        val root = listOf(File("."), File("..")).first { File(it, "backend-patches/dit/series").isFile }
        for (list in listOf("series", "series-gpu")) assertEquals(list, emptyList<String>(),
            StagedLibs.fusedProblems(StagedLibs.listedPatches(root, File(root, "backend-patches/dit/$list")), source("BackendProcess.kt")))
    }
}
