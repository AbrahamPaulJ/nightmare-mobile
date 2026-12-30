package com.abrah.nightmare

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.res.Configuration
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.canvas.RECIPES
import com.abrah.nightmare.canvas.RunLogState
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.io.File
import java.util.Locale

/** ⭐ The word at the end of a download's line was English in every language: "2.1 GB / 4.3 GB · downloading". */
@RunWith(RobolectricTestRunner::class)
class PhaseTextTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val main = File("src/main/java/com/abrah/nightmare")
    private val others = listOf("ja", "ko", "ru", "zh")

    @After
    fun backToThePhonesLanguage() = AppLanguage.choose(app, "")

    private fun speaking(tag: String): Context =
        app.createConfigurationContext(Configuration(app.resources.configuration).apply { setLocale(Locale.forLanguageTag(tag)) })

    /** Every phase an installer reports, read from the sources, so a new one without its words fails here. */
    private fun phases(): Set<String> {
        val found = sortedSetOf("reconnecting")
        val made = Regex("ModelInstaller\\.Progress\\(\"([^\"]+)\"")
        val label = Regex(", \"(downloading[^\"]*)\",")
        main.walk().filter { it.extension == "kt" }.forEach { f ->
            val s = f.readText()
            val here = when (f.name) {
                "ModelInstaller.kt" -> listOf(Regex("[^.\\w]Progress\\(\"([^\"]+)\""), label)
                "Int8Gguf.kt", "MxFp8Gguf.kt" -> listOf(Regex("\"((?:converting|reading) [^\"]+)\""))
                else -> listOf(made, label)
            }
            here.forEach { r -> r.findAll(s).forEach { found += it.groupValues[1].replace(Regex("\\$\\w+"), "unet.bin") } }
        }
        return found
    }

    @Test
    fun everyPhaseHasItsWordsInEveryLanguage() {
        val all = phases()
        assertTrue("the scan found too little: $all", all.size >= 18 && "converting 4-bit ConvRot to Q4_0" in all && "extracting unet.bin" in all)
        for (p in all) {
            assertEquals("English stays as it was", p, phaseText(speaking("en"), p))
            for (tag in others) {
                val said = phaseText(speaking(tag), p)
                assertNotEquals("$tag still says it in English", p, said)
                for (name in listOf("unet.bin", "Q8_0", "Q4_0", "fp8", "mxfp8")) assertEquals("$tag: $p became $said", Regex("\\b$name\\b") in p, Regex("(?<![A-Za-z0-9])$name(?![A-Za-z0-9])") in said)
            }
        }
    }

    /** ⭐ …and those without a count, which the status line shows as a stage. */
    @Test
    fun aRunsStageIsSaidInTheAppsLanguage() {
        val stages = sortedSetOf<String>()
        File(main, "music/MusicNode.kt").readLines().filter { "phase = " in it && "Progress(" in it }
            .forEach { l -> Regex("\"([^\"]+)\"").findAll(l.substringAfter("phase = ")).forEach { stages += it.groupValues[1] } }
        assertTrue("the scan found too little: $stages", stages.size >= 12)
        for (p in stages) for (tag in others) assertNotEquals("$tag still says it in English", p, phaseText(speaking(tag), p))
    }

    /** A run's phases that come with a count, read from the sources. */
    @Test
    fun aRunsPhaseIsSaidInTheAppsLanguage() {
        val counted = Regex("Ops\\.Progress\\((?!0, 0)[^\"]*?phase = \"([^\"]+)\"")
        val said = main.walk().filter { it.extension == "kt" }.flatMap { f -> f.readLines().flatMap { l -> counted.findAll(l).map { it.groupValues[1] } } }.toSet() +
            com.abrah.nightmare.npu.WanFun.Mode.entries.map { it.id.replace('_', ' ') } + OwnBody.DRAWING + OwnBody.MEASURING
        assertEquals(setOf("composing", "writing the melody", "pose", "as is", "drawing the person", "measuring"), said)
        for (p in said) {
            val log = RunLogState(step = 12 to 49, phase = p, startedAtMs = 1L)
            assertEquals("12/49 · $p", log.stepLabel(speaking("en")))
            for (tag in others) assertEquals(tag, "12/49 · " + phaseText(speaking(tag), p).also { assertNotEquals(tag, p, it) }, log.stepLabel(speaking(tag)))
        }
        val decoding = RunLogState(step = 8 to 9, askedSteps = 8, lastIsDecode = true, startedAtMs = 1L)
        assertEquals("no phase: as before", "8/8 · デコード中", decoding.stepLabel(speaking("ja")))
    }

    /** ⚠ Both frames ask with a context: the label with the decode's word alone leaves the phase English. The bar's line is told the phase in the app's words. */
    @Test
    fun noScreenShowsARunsPhaseAsTheNodeWroteIt() {
        val calls = listOf("HarnessViewModel.kt", "canvas/RunFrame.kt", "canvas/RunLog.kt").flatMap { n -> File(main, n).readLines().filter { Regex("\\b(?:log|state)\\.stepLabel\\(") in it } }
        assertEquals("$calls", 2, calls.size)
        assertTrue("$calls", calls.all { "stepLabel(app)" in it || "LocalContext.current)" in it })
        val told = File(main, "HarnessViewModel.kt").readLines().filter { Regex("\\bphase\\?\\.let\\b.*statusLine\\.said") in it }
        assertEquals("$told", 1, told.size)
        assertTrue("$told", "phaseText(app, it)" in told.single())
    }

    /** The video installer's label is translated before it comes here. */
    @Test
    fun whatIsNotKnownIsShownAsItCame() = assertEquals("clipg をダウンロード中", phaseText(speaking("ja"), "clipg をダウンロード中"))

    @Test
    fun theNoticeSaysItInTheAppsLanguage() {
        val nm = shadowOf(app.getSystemService(NotificationManager::class.java))
        fun line(share: Float?): String {
            DownloadNotice.progress(app, "Z-Image Turbo", "downloading", share)
            return nm.allNotifications.single().extras.getCharSequence(Notification.EXTRA_TEXT).toString()
        }
        try {
            AppLanguage.choose(app, "ja")
            assertEquals("50% · ダウンロード中", line(0.5f))
            assertEquals("ダウンロード中", line(null))
        } finally { DownloadNotice.clear(app) }
    }

    /** ⚠ The popup, the import card, the agent's card and the move's card have no test of their own that could show a phase. */
    @Test
    fun noScreenShowsAPhaseAsTheInstallerWroteIt() {
        val screens = File(main, "ui").listFiles()!!.filter { it.extension == "kt" } + File(main, "MainActivity.kt")
        val shown = screens.flatMap { f -> f.readLines().filter { Regex("\\b(?:p|it|progress|moving)\\??\\.phase\\b") in it && !it.trim().startsWith("//") }.map { f.name to it.trim() } }
        assertTrue("$shown", shown.size >= 7)
        assertEquals(emptyList<Pair<String, String>>(), shown.filter { "phaseText(" !in it.second })
    }

    @Test
    fun theDimmedKeepButtonSaysWhyInTheAppsLanguage() {
        val vm = HarnessViewModel(app)
        try {
            vm.openRecipe(RECIPES.first { it.id == "txt2img" })
            val flow = vm.canvas.workflow
            val out = flow.graph.nodes.first { it.type == MediaOutputNode.name }.id
            vm.openWorkflow(flow.copy(graph = flow.graph.withParams(out, mapOf(MediaOutputNode.AUTOSAVE to "true"))))
            AppLanguage.choose(app, "en")
            val en = vm.keepDisabledReason!!
            assertTrue(en, en.startsWith("autosave is on."))
            for (tag in others) {
                AppLanguage.choose(app, tag)
                assertNotEquals(tag, en, vm.keepDisabledReason)
            }
        } finally { vm.viewModelScope.cancel() }
    }
}
