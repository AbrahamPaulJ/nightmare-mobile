package com.abrah.nightmare

import android.content.res.Configuration
import android.net.ConnectivityManager
import android.os.Looper
import androidx.lifecycle.viewModelScope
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
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * ⭐ The owner's call (2026-12-24): a download that cannot reach Hugging Face at all ends in one sentence that names the
 * mirror setting ([ModelInstaller.whyFailed]). A drop in the middle, a refusal, another site, a mirror already chosen and
 * a phone with no network keep their own words.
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
        DitEngine.downloadForTest = null
        DitEngine.dir(app).deleteRecursively()
        ModelInstaller.nap = savedNap
        Prefs.setDownloadBase(app, Prefs.HF_ORIGIN)
        made.forEach { ModelInstaller.discard(it) }
    }

    /** ⚠ The real address with no way to it: every connection out goes to [dead], so the test never asks the site itself. */
    private fun offline() = ProxySelector.setDefault(object : ProxySelector() {
        override fun select(uri: URI): List<Proxy> = listOf(
            if (uri.host == "127.0.0.1") Proxy.NO_PROXY
            else Proxy(Proxy.Type.HTTP, InetSocketAddress(InetAddress.getLoopbackAddress(), dead.localPort))
        )

        override fun connectFailed(uri: URI, sa: SocketAddress, ioe: IOException) = Unit
    })

    private fun dest() = File(app.cacheDir, "ms-${System.nanoTime()}.bin").also { made += it }

    private fun thrown(download: () -> Unit): Throwable =
        runCatching(download).exceptionOrNull() ?: throw AssertionError("it arrived")

    /** What a download of a file on Hugging Face throws. */
    private fun failure(d: File): Throwable = thrown { ModelInstaller.fetch(onHf, d, 1_000_000L, "downloading", {}) }

    private val onHf = Prefs.HF_ORIGIN + "someone/model/resolve/main/x.bin"

    /** A host that gave no answer in any try, as [ModelInstaller.fetch] throws it. */
    private fun silent(host: String, arriving: Boolean = false) =
        ModelInstaller.NoAnswer(host, arriving, "$host did not answer (x.bin).", SocketTimeoutException("timeout"))

    @Test
    fun huggingFaceOutOfReachNamesTheMirrorSetting() {
        offline()
        val e = failure(dest())
        assertEquals("$e", sentence, ModelInstaller.whyFailed(app, e))
    }

    /** ⭐ No network on the phone at all: nothing is blocked and no mirror helps, so it says to check the connection. */
    @Test
    fun aPhoneWithNoNetworkIsToldToCheckTheConnection() {
        offline()
        val network = shadowOf(app.getSystemService(ConnectivityManager::class.java))
        network.setDefaultNetworkActive(false)
        val d = dest()
        val e = failure(d)
        assertEquals("huggingface.co did not answer. Check the connection, then download again.", ModelInstaller.whyFailed(app, e))
        network.setDefaultNetworkActive(true)
        assertEquals("connected, and the site is out of reach", sentence, ModelInstaller.whyFailed(app, e))
    }

    /** ⚠ With a mirror chosen already the sentence would send a person to the setting they came from. */
    @Test
    fun aChosenMirrorThatIsSilentIsNamedItself() {
        Prefs.setDownloadBase(app, "http://127.0.0.1:${dead.localPort}/")
        val d = dest()
        assertEquals(
            "127.0.0.1 did not answer. Check the connection, then download again.",
            ModelInstaller.whyFailed(app, failure(d)),
        )
    }

    @Test
    fun everyOtherFailureKeepsItsOwnWords() {
        val own = listOf(
            ModelInstaller.GaveUp("the download stopped short. 2 of 6 MB arrived (x.bin).", SocketException("Connection reset")),
            IOException("HTTP 404 for https://huggingface.co/someone/model/resolve/main/x.bin"),
            ModelInstaller.Cancelled(),
        )
        for (e in own) assertEquals(e.message, ModelInstaller.whyFailed(app, e))
        assertEquals("import failed: no .bin inside", ModelInstaller.whyFailed(app, IOException("no .bin inside"), "import failed: no .bin inside"))
        // ⭐ A silent host is named without the mirror setting. The first: the link dropped between two files of one model.
        for (e in listOf(silent("huggingface.co", arriving = true), silent("github.com"), silent("hf-mirror.com")))
            assertEquals("${e.host} did not answer. Check the connection, then download again.", ModelInstaller.whyFailed(app, e))
    }

    /** ⭐ Found under what a caller wrapped it in too, and the wrapping goes: it is one sentence. */
    @Test
    fun aWrappedFailureIsTheSameSentence() {
        val runtime = IOException("the runtime could not be downloaded: huggingface.co did not answer", silent("huggingface.co"))
        assertEquals(sentence, ModelInstaller.whyFailed(app, runtime))
        assertEquals(sentence, ModelInstaller.whyFailed(app, runtime, "import failed: ${runtime.message}"))
    }

    /**
     * ⭐ A file with a second address on another site, which refuses it: Hugging Face out of reach is still what a person
     * reads. The mirror setting mends that; what the other site said is nothing they can act on.
     */
    @Test
    fun aSecondAddressThatRefusesDoesNotHideIt() {
        offline()
        val asked = AtomicInteger()
        ServerSocket(0, 16, InetAddress.getLoopbackAddress()).use { other ->
            Thread {
                while (true) {
                    val s = runCatching { other.accept() }.getOrNull() ?: break
                    runCatching {
                        s.use {
                            val lines = s.getInputStream().bufferedReader(Charsets.ISO_8859_1)
                            while (!lines.readLine().isNullOrEmpty()) Unit
                            asked.incrementAndGet()
                            s.getOutputStream().write("HTTP/1.1 404 No\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                        }
                    }
                }
            }.apply { isDaemon = true }.start()
            val e = thrown {
                ModelInstaller.fetchWithFallback(onHf, "http://127.0.0.1:${other.localPort}/x.bin", dest(), 1_000_000L, "downloading", {})
            }
            assertEquals("the second address was asked", 1, asked.get())
            assertEquals("$e", sentence, ModelInstaller.whyFailed(app, e))
        }
    }

    /** ⭐ …and the engine's two hosts, GitHub first. What Hugging Face did answer is not hidden behind the sentence. */
    @Test
    fun theEngineOutOfReachIsTheSameSentence() {
        fun said(how: (String) -> IOException): String {
            DitEngine.downloadForTest = { url, _, _ -> throw how(java.net.URL(Prefs.apply(url)).host) }
            return ModelInstaller.whyFailed(app, thrown { DitEngine.install(app, onProgress = {}) })
        }
        fun refused(host: String) = IOException("HTTP 404 for https://$host/x.bin")
        assertEquals("neither answers", sentence, said { silent(it) })
        assertEquals("GitHub refuses", sentence, said { if (it == "github.com") refused(it) else silent(it) })
        assertEquals(
            "${DitEngine.LABEL}: no source answered. github.com did not answer (x.bin); HTTP 404 for https://huggingface.co/x.bin",
            said { if (it == "github.com") silent(it) else refused(it) },
        )
        Prefs.setDownloadBase(app, Prefs.HF_MIRROR)
        assertEquals(
            "hf-mirror.com did not answer. Check the connection, then download again.",
            said { silent(it) },
        )
    }

    /**
     * ⭐ …and the NPU runtime, the first thing a new phone's first model fetches, from Hugging Face alone. What had come of
     * it stays for the next try (every failure deleted it), and a Cancel ends its pauses (it heard none).
     */
    @Test
    fun theNpuRuntimeOutOfReachIsTheSameSentence() {
        offline()
        val dir = File(app.cacheDir, "runtime-${System.nanoTime()}").apply { mkdirs() }
        try {
            val part = File(dir, "libQnnHtp.so.part").apply { writeBytes(ByteArray(1_000)) }
            assertEquals(sentence, ModelInstaller.whyFailed(app, thrown { QnnPack.ensure(dir, listOf("libQnnHtp.so")) }))
            assertEquals("what had come", 1_000L, part.length())

            var cancelled = false
            ModelInstaller.nap = { cancelled = true }
            val e = thrown { QnnPack.ensure(dir, listOf("libQnnHtp.so"), { cancelled }) }
            assertTrue("got $e", e is ModelInstaller.Cancelled)
        } finally {
            dir.deleteRecursively()
        }
    }

    /** ⭐ From a tool's Download button to the error line of the Models screen. */
    @Test
    fun aToolSaysItOnTheModelsScreen() {
        val vm = HarnessViewModel(app)
        fun said(): String? {
            vm.installPose()
            val until = System.currentTimeMillis() + 20_000
            while (vm.installing != null && System.currentTimeMillis() < until) {
                shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(10)
            }
            return vm.modelError
        }
        try {
            offline()
            assertEquals(sentence, said())
            Prefs.setDownloadBase(app, "http://127.0.0.1:${dead.localPort}/")
            assertEquals("a chosen mirror", "127.0.0.1 did not answer. Check the connection, then download again.", said())
        } finally {
            vm.viewModelScope.cancel()
        }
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
