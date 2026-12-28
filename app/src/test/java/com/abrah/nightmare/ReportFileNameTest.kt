package com.abrah.nightmare

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** ⭐ A shared report's file is named after what it is: a good run's log was `nightmare-error-…` (the user, 2026-12-28). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ReportFileNameTest {

    private fun report(model: String, error: String? = null) =
        "Nightmare full log\ntime: 2026-12-28 14:50:07\n\n" + (error?.let { "error: $it\n\n" } ?: "") +
            "app: 1.6.490 (811) · GitHub build\nphone: x\n\nlast run:\n  whatever\n\nmodel: $model\n  dit.gguf  5.0 MB\n"

    private fun name(model: String, kind: ErrorReport.Kind = ErrorReport.Kind.LOG, error: String? = null) = ErrorReport.fileName(kind, report(model, error))

    private val anima = ModelCatalog.byId("anima_turbo_1_1")!!.let { "${it.label} [${it.id}] · ${it.family} · ${it.backendType}" }

    @Test
    fun aGoodRunIsALogAndAFailedOneAnError() {
        assertEquals("nightmare-log-anima-turbo-1-1-1.6.490-20261228-1450.txt", name(anima))
        assertEquals("nightmare-error-anima-turbo-1-1-1.6.490-20261228-1450.txt", name(anima, ErrorReport.Kind.ERROR, "it broke\nmodel: x"))
    }

    @Test
    fun withoutAModelItIsLeftOut() = assertEquals("nightmare-log-1.6.490-20261228-1450.txt", name("none"))

    @Test
    fun aModelOfTheUsersOwnIsNeverNamed() {
        val own = "nightmare-log-own-model-1.6.490-20261228-1450.txt"
        assertEquals(own, name("My Secret [v2] Mix [my_secret_mix] · ANIMA · dit"))
        assertEquals(own, name("my_secret_mix"))
        assertEquals(own, name("secret-song.safetensors"))
    }

    @Test
    fun aSongsModelIsNamed() =
        assertEquals("nightmare-log-ace-step-1-5-1.6.490-20261228-1450.txt", name(com.abrah.nightmare.music.MusicModel.LABEL))

    /** ⚠ Not through the share sheet: FileProvider refuses every path on Windows. The tap's own file: `ErrorDetailsTest`. */
    @Test
    fun theShareSheetSaysWhatItIs() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        assertEquals(listOf("Share log", "Share error report"), ErrorReport.Kind.entries.map { app.getString(it.share) })
    }
}
