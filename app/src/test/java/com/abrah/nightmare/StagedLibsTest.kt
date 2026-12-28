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
        // They are a download: a build without one of them is right, one with the unstripped files of before is not.
        val dir = tmp.newFolder("jni")
        assertEquals(emptyList<String>(), StagedLibs.musicProblems(source("music/MusicEngine.kt"), dir))
        File(dir, "libace_synth.so").writeText("28 MB")
        assertEquals(want.size, StagedLibs.musicProblems(source("music/MusicEngine.kt"), dir).size)
        assertTrue("the wrong file itself", StagedLibs.musicProblems(source("music/MusicEngine.kt"), dir).any { "libace_synth.so" in it })
        // The build for older cores has the same names and is only ever a download: bundled, it is a wrong file like any other.
        for ((name, _, sha) in music.V82_FILES) assertTrue(name, StagedLibs.musicPins(source("music/MusicEngine.kt"))[music.jniName(name)].let { it != null && it != sha })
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
        val app = StagedLibs.kotlin(listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory })
        assertTrue("the app's sources are read", "object BackendProcess" in app)
        for (list in listOf("series", "series-gpu")) {
            val patches = StagedLibs.listedPatches(root, File(root, "backend-patches/dit/$list"))
            assertEquals(list, emptyList<String>(), StagedLibs.fusedProblems(patches, source("BackendProcess.kt")))
            assertEquals(list, emptyList<String>(), StagedLibs.snapRefProblems(patches, app))
            // ⭐ Qwen's small decoder ([DitGpu.TAEQI21]): an engine without dit/290 cannot read its file, and the 8s chips have no other quick way.
            assertTrue("$list has dit/290", "f16 = version == VERSION_QWEN_IMAGE_2_1" in patches)
        }
    }

    /** ⭐ An engine from before dit/193 ignores SnapRef's strength and Art style without a word. */
    @Test fun snapRefStrengthNeedsAnEngineThatReadsIt() {
        val app = """val env = mapOf("NM_SNAPREF_STRENGTH" to "0.5")"""
        val engine = """+    const char* e = getenv("NM_SNAPREF_STRENGTH");"""
        assertEquals("an app without them", emptyList<String>(), StagedLibs.snapRefProblems("", "SnapRef"))
        assertEquals(emptyList<String>(), StagedLibs.snapRefProblems(engine, app))
        assertEquals("an engine that reads only the older name", 1, StagedLibs.snapRefProblems("""+ env("NM_SNAPREF_MODE")""", app).size)
        assertEquals("a patch that takes them out does not count", 1, StagedLibs.snapRefProblems(engine.replace("+ ", "- "), app).size)
    }
}
