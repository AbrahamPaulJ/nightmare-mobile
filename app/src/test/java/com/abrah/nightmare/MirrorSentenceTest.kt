package com.abrah.nightmare

import android.content.res.Configuration
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.ServerSocket
import java.net.SocketAddress
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.URI
import java.util.Locale
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * ⭐ The owner's call (2026-12-24): a download that cannot reach Hugging Face at all ends in one sentence that names the
 * mirror setting ([ModelInstaller.whyFailed]). A drop in the middle, a refusal, another site and a mirror already chosen
 * keep their own words.
 */
@RunWith(RobolectricTestRunner::class)
class MirrorSentenceTest {

    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val sentence get() = app.getString(R.string.download_hf_no_answer)

    /** Takes every connection and hangs up: a mirror that is down, or the only way out of the phone ([offline]). */
    private lateinit var dead: ServerSocket
    private val made = mutableListOf<File>()
    private val savedNap = ModelInstaller.nap
    private val savedProxies = ProxySelector.getDefault()

    @Before
    fun up() {
        Prefs.setDownloadBase(app, Prefs.HF_ORIGIN)
        ModelInstaller.coldForTest()
        ModelInstaller.nap = {}
        dead = ServerSocket(0, 64, InetAddress.getLoopbackAddress())
        Thread {
            while (!dead.isClosed) {
                val s = runCatching { dead.accept() }.getOrNull() ?: break
                runCatching { s.close() }
            }
        }.apply { isDaemon = true }.start()
    }

    @After
    fun down() {
        ProxySelector.setDefault(savedProxies)
        dead.close()
        ModelInstaller.nap = savedNap
        Prefs.setDownloadBase(app, Prefs.HF_ORIGIN)
        made.forEach { ModelInstaller.discard(it) }
    }

    /** ⚠ The real address with no way to it: every connection goes to [dead], so the test never asks the site itself. */
    private fun offline() = ProxySelector.setDefault(object : ProxySelector() {
        override fun select(uri: URI): List<Proxy> =
            listOf(Proxy(Proxy.Type.HTTP, InetSocketAddress(InetAddress.getLoopbackAddress(), dead.localPort)))

        override fun connectFailed(uri: URI, sa: SocketAddress, ioe: IOException) = Unit
    })

    private fun dest() = File(app.cacheDir, "ms-${System.nanoTime()}.bin").also { made += it }

    /** What a download of a file on Hugging Face throws. */
    private fun failure(d: File): Throwable = runCatching {
        ModelInstaller.fetch(Prefs.HF_ORIGIN + "someone/model/resolve/main/x.bin", d, 1_000_000L, "downloading", {})
    }.exceptionOrNull() ?: throw AssertionError("it arrived")

    /** A host that gave no answer in any try, as [ModelInstaller.fetch] throws it. */
    private fun silent(host: String, arriving: Boolean = false) =
        ModelInstaller.NoAnswer(host, arriving, "$host did not answer (x.bin).", SocketTimeoutException("timeout"))

    @Test
    fun huggingFaceOutOfReachNamesTheMirrorSetting() {
        offline()
        val e = failure(dest())
        assertEquals("$e", sentence, ModelInstaller.whyFailed(app, e))
    }

    /** ⚠ With a mirror chosen already the sentence would send a person to the setting they came from. */
    @Test
    fun aChosenMirrorThatIsSilentIsNamedItself() {
        Prefs.setDownloadBase(app, "http://127.0.0.1:${dead.localPort}/")
        val d = dest()
        assertEquals(
            "127.0.0.1 did not answer (${d.name}). Check the connection, then download again.",
            ModelInstaller.whyFailed(app, failure(d)),
        )
    }

    @Test
    fun everyOtherFailureKeepsItsOwnWords() {
        val own = listOf(
            // The link dropped between two files of one model.
            silent("huggingface.co", arriving = true),
            silent("github.com"),
            silent("hf-mirror.com"),
            ModelInstaller.GaveUp("the download stopped short. 2 of 6 MB arrived (x.bin).", SocketException("Connection reset")),
            IOException("HTTP 404 for https://huggingface.co/someone/model/resolve/main/x.bin"),
            ModelInstaller.Cancelled(),
        )
        for (e in own) assertEquals(e.message, ModelInstaller.whyFailed(app, e))
        assertEquals("import failed: no .bin inside", ModelInstaller.whyFailed(app, IOException("no .bin inside"), "import failed: no .bin inside"))
    }

    /** ⭐ Found under what a caller wrapped it in too, and the wrapping goes: it is one sentence. */
    @Test
    fun aWrappedFailureIsTheSameSentence() {
        val runtime = IOException("the runtime could not be downloaded: huggingface.co did not answer", silent("huggingface.co"))
        assertEquals(sentence, ModelInstaller.whyFailed(app, runtime))
        assertEquals(sentence, ModelInstaller.whyFailed(app, runtime, "import failed: ${runtime.message}"))
    }

    /** ⭐ In each language the sentence holds the setting's path as that language's own Settings screen labels it. */
    @Test
    fun everyLanguageNamesTheSettingByItsLabels() {
        val said = listOf("en", "ru", "zh", "ja", "ko").map { lang ->
            val c = Configuration(app.resources.configuration).apply { setLocale(Locale.forLanguageTag(lang)) }
            val inLang = app.createConfigurationContext(c)
            val text = inLang.getString(R.string.download_hf_no_answer)
            for (id in listOf(R.string.settings, R.string.settings_models, R.string.download_source, R.string.source_mirror)) {
                val label = inLang.getString(id)
                assertTrue("$lang: '$label' not in $text", label in text)
            }
            text
        }
        assertEquals("five languages, each its own", 5, said.toSet().size)
    }
}
