package com.abrah.nightmare

import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.io.IOException
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * ⭐ Audit A04-2: one failed download (airplane mode, a captive Wi-Fi) is not the 8 Gen 1 NPU route failing. It switched
 * "NPU for Anima and MOSS" off for good; every later Run was the GPU or CPU.
 */
@RunWith(RobolectricTestRunner::class)
class RouteFailureTest {
    @get:Rule val tmp = TemporaryFolder()
    private val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()

    @After fun reset() { Prefs.setLowRam(ctx, Prefs.KEY_V69_NPU, true) }

    @Test
    fun aFailedDownloadOrNoRoomLeavesTheRouteOn() {
        Prefs.setLowRam(ctx, Prefs.KEY_V69_NPU, true)
        val why = BackendProcess.routeFailure(ctx, HexAnima.DownloadFailed("hexanima.zip: timeout")).why
        assertTrue(Prefs.v69Npu)
        assertTrue(why, "press Run again" in why && "now off" !in why)
        BackendProcess.routeFailure(ctx, HexAnima.NoRoom("free 3.1 GB more and press Run again"))
        assertTrue(Prefs.v69Npu)
    }

    /** ⭐ Its files on Hugging Face, and Hugging Face out of reach: the one sentence, and the route stays on. */
    @Test
    fun aRouteWhoseFilesAreOutOfReachNamesTheMirrorSetting() {
        Prefs.setLowRam(ctx, Prefs.KEY_V69_NPU, true)
        val e = runCatching {
            HexAnima.download(Prefs.HF_ORIGIN + "x.bin", "https://b.example/x.bin", File(tmp.root, "x.bin.part"), 8, {}, { false }) { url ->
                throw if ("b.example" in url) IOException("HTTP 404 for $url")
                else ModelInstaller.NoAnswer("huggingface.co", false, "huggingface.co did not answer (x.bin).", IOException("timeout"))
            }
        }.exceptionOrNull() as Exception
        assertEquals(ctx.getString(R.string.download_hf_no_answer), BackendProcess.routeFailure(ctx, e).why)
        assertTrue(Prefs.v69Npu)
    }

    @Test
    fun theRouteItselfFailingStillSwitchesItOff() {
        Prefs.setLowRam(ctx, Prefs.KEY_V69_NPU, true)
        val why = BackendProcess.routeFailure(ctx, IOException("animaconv failed (exit 1)")).why
        assertFalse(Prefs.v69Npu)
        assertTrue("now off" in why)
    }

    @Test
    fun aShortBodyFromTheFirstAddressTriesTheOther() {
        val part = tmp.newFile("x.bin.part")
        val asked = mutableListOf<String>()
        // ⚠ The fake RESUMES, as the real fetch does: it appends what is missing to whatever the part holds.
        HexAnima.download("https://a.example/x", "https://b.example/x", part, 8, {}, { false }) { url ->
            asked += url
            if (asked.size == 1) part.writeBytes(ByteArray(3) { 'E'.code.toByte() })
            else part.appendBytes(ByteArray(8) { 7 }.copyOfRange(part.length().toInt(), 8))
        }
        assertEquals(2, asked.size)
        assertEquals("https://b.example/x", asked[1])
        // ⭐ FIXREVIEW-1: the whole file from the second address, not the first one's wrong bytes with the rest after.
        org.junit.Assert.assertArrayEquals(ByteArray(8) { 7 }, part.readBytes())
    }

    /** ⭐ FIXREVIEW-1: a short body from BOTH addresses is a failed download, and nothing is left to resume after. */
    @Test
    fun aShortBodyFromBothAddressesLeavesNoPart() {
        val part = tmp.newFile("y.bin.part")
        val e = runCatching {
            HexAnima.download("https://a.example/y", "https://b.example/y", part, 8, {}, { false }) { part.appendBytes(ByteArray(3)) }
        }.exceptionOrNull()
        assertTrue(e is HexAnima.DownloadFailed)
        assertFalse(part.exists())
    }

    @Test
    fun bothAddressesFailingIsADownloadFailure() {
        val part = File(tmp.root, "y.bin.part")
        val e = runCatching {
            HexAnima.download("https://a.example/y", "https://b.example/y", part, 8, {}, { false }) { throw IOException("no route to host") }
        }.exceptionOrNull()
        assertTrue(e is HexAnima.DownloadFailed)
    }

    /** ⭐ Audit A04-1: Cancel during the 12 GB conversion is not the route failing: the switch stays on. */
    @Test
    fun aCancelledConversionLeavesTheRouteOn() {
        Prefs.setLowRam(ctx, Prefs.KEY_V69_NPU, true)
        val why = BackendProcess.routeFailure(ctx, HexAnima.ConversionCancelled()).why
        assertTrue(Prefs.v69Npu)
        assertTrue(why, "now off" !in why)
    }

    /** ⭐ Wan has no other route on an 8 Gen 1: its failure is said, and Anima and MOSS keep theirs. */
    @Test
    fun wansFailureLeavesTheRouteOnForTheOthers() {
        Prefs.setLowRam(ctx, Prefs.KEY_V69_NPU, true)
        val why = BackendProcess.routeFailure(ctx, IOException("wanconv failed"), ModelCatalog.WAN22).why
        assertTrue(Prefs.v69Npu)
        assertTrue(why, "wanconv failed" in why && "now off" !in why)
        BackendProcess.routeFailure(ctx, IOException("animaconv failed"))
        assertFalse(Prefs.v69Npu)
    }

    /**
     * ⭐ Audit A04-1: the 12 GB copy is announced by the step that makes it (the launch): a MOSS model on the route
     * with no pack yet. Not once the pack exists, not off the route, not for another model.
     */
    @Test
    fun theFirstMossLaunchSaysItMakesTheCopy() {
        val moss = ModelCatalog.byId(HexAnima.MOSS_ID)!!
        val dir = tmp.newFolder("moss")
        assertTrue(HexAnima.packFirst(moss, dir, onRoute = true))
        assertFalse(HexAnima.packFirst(moss, dir, onRoute = false))
        assertFalse(HexAnima.packFirst(ModelCatalog.all.first { it.family != Family.MOSS }, dir, onRoute = true))
        java.io.File(dir, HexAnima.MOSS_PACK).apply { mkdirs() }.resolve("mossconv.ok").writeText("")
        assertFalse(HexAnima.packFirst(moss, dir, onRoute = true))
    }

    /** ⭐ An update must not make Anima and MOSS download again, and Wan never waits for Anima's decoder. */
    @Test
    fun eachModelAsksOnlyForItsOwnFiles() {
        val dir = HexAnima.dir(ctx)
        try {
            for (r in HexAnima.RUNNERS - setOf("wanrun", "wanconv")) HexAnima.bin(ctx, r).apply { parentFile!!.mkdirs(); writeText("x") }
            val stamp = File(dir, ".hexanima").apply { writeText(HexAnima.URL_BEFORE_WAN) }
            assertFalse("Anima's decoder is missing", HexAnima.isInstalled(ctx))
            java.io.RandomAccessFile(HexAnima.taeFile(ctx), "rw").use { it.setLength(HexAnima.TAEW21.bytes) }
            assertTrue("the release before Wan's", HexAnima.isInstalled(ctx))
            assertFalse(HexAnima.isInstalled(ctx, wan = true))
            for (r in listOf("wanrun", "wanconv")) HexAnima.bin(ctx, r).writeText("x")
            assertFalse("the stamp is the older one", HexAnima.isInstalled(ctx, wan = true))
            stamp.writeText(HexAnima.URL)
            HexAnima.taeFile(ctx).delete()
            assertTrue(HexAnima.isInstalled(ctx, wan = true))
            HexAnima.bin(ctx, "vaerun").delete()
            java.io.RandomAccessFile(HexAnima.taeFile(ctx), "rw").use { it.setLength(HexAnima.TAEW21.bytes) }
            assertFalse("a runner short", HexAnima.isInstalled(ctx))
        } finally {
            dir.deleteRecursively()
        }
    }

    /** ⭐ Cancel during the downloads: no converter runs yet to be stopped, and the copy of minutes followed. */
    @Test
    fun aCancelDuringTheDownloadsStartsNoConversion() {
        val moss = tmp.newFolder("moss")
        org.robolectric.shadows.ShadowStatFs.registerStats(moss.path, 1 shl 23, 1 shl 23, 1 shl 23)
        for (f in HexAnima.MOSS_EXTRA) java.io.RandomAccessFile(File(moss, f.file), "rw").use { it.setLength(f.bytes) }
        // ⚠ No download is left on a chip without the NPU decoder, so what is asked here is the converter's own start.
        val quiet = DeviceProbe.Caps(arch = 79, vtcmMb = 8, measured = false, soc = "SM8750", ramBytes = 12L shl 30)
        try {
            HexAnima.prepareMoss(ctx, moss, quiet, cancelled = { true })
            org.junit.Assert.fail("it went on")
        } catch (e: kotlinx.coroutines.CancellationException) {
            org.junit.Assert.assertNull("nothing half-made stays", File(moss, HexAnima.MOSS_PACK).takeIf { it.exists() })
        }
        assertEquals("cancelled", BackendProcess.routeFailure(ctx, ModelInstaller.Cancelled()).why)
    }

    /** ⭐ …and it reaches the download itself: a file still missing, and the fetch is asked to stop. */
    @Test
    fun aCancelReachesTheRoutesDownloads() {
        val moss = tmp.newFolder("mossdl")
        org.robolectric.shadows.ShadowStatFs.registerStats(moss.path, 1 shl 23, 1 shl 23, 1 shl 23)
        val quiet = DeviceProbe.Caps(arch = 79, vtcmMb = 8, measured = false, soc = "SM8750", ramBytes = 12L shl 30)
        var cancel = false
        var asked = 0
        val was = HexAnima.fetcher
        HexAnima.fetcher = { _, _, _, _, cancelled ->
            asked++
            assertFalse(cancelled())
            cancel = true
            if (cancelled()) throw ModelInstaller.Cancelled()
            throw AssertionError("the download does not hear a Cancel")
        }
        try {
            try {
                HexAnima.prepareMoss(ctx, moss, quiet, cancelled = { cancel })
                org.junit.Assert.fail("it went on")
            } catch (e: ModelInstaller.Cancelled) {
                assertEquals("the other address is not tried after a Cancel", 1, asked)
                assertFalse(File(moss, HexAnima.MOSS_PACK).exists())
            }
        } finally { HexAnima.fetcher = was }
    }

    /**
     * ⭐ Anima's runner and MOSS's are judged alike: one that said why it failed ends the route; one that was simply gone (Android's
     * memory, or a runner that cannot run) does not, and the second in a row names the switch.
     */
    @Test
    fun aRunnerThatIsGoneIsCountedAndOneThatFailedEndsTheRoute() {
        val gone = listOf(
            "[ERROR] anima extern: animad did not start (); its log: /x/animad.log",
            "[ERROR] anima extern: animad is gone",
            "[ERROR] anima extern: the DiT call failed (no answer: animad died or timed out); animad's log: /x/animad.log",
            "[ERROR] moss extern: mossrun did not load the pack (mossrun exited); its log: /x/mossrun.log",
            "[ERROR] moss extern: the render failed (mossrun is gone); mossrun's log: /x/mossrun.log",
            "[ERROR] moss extern: cannot start mossrun",
        )
        for (l in gone) {
            assertFalse(l, BackendProcess.hexAnimaFailed(listOf(l)))
            assertTrue(l, BackendProcess.hexRunnerGone(listOf("Req Rcvd: P:a", l)))
        }
        assertFalse("an older picture's", BackendProcess.hexRunnerGone(listOf("Req Rcvd: P:a", gone[1], "Req Rcvd: P:b", "bad size")))
        for (l in listOf(
            "[ERROR] anima extern: animad did not start (error: dsp open 0x80000406); its log: /x/animad.log",
            "[ERROR] anima extern: the DiT call failed (error: graph 3); animad's log: /x/animad.log",
        )) {
            assertTrue(l, BackendProcess.hexAnimaFailed(listOf(l)))
            assertFalse(l, BackendProcess.hexRunnerGone(listOf(l)))
        }
        // ⚠ Lines of a render that is fine, or of a full disk.
        for (l in listOf(
            "[INFO ] anima extern: latent 128x90 padded to 128x96 for the NPU tiles",
            "[INFO ] anima extern: animad ready in 3.1s",
            "[ERROR] anima extern: cannot write the inputs to /x (storage full?)",
        )) assertFalse(l, BackendProcess.hexAnimaFailed(listOf(l)) || BackendProcess.hexRunnerGone(listOf(l)))
        val h = RouteHangs()
        assertFalse(h.gone())
        h.worked(launch = 1)
        assertFalse("a picture in between, from the same launch", h.gone())
        assertTrue(h.gone())
    }

    /** A process that goes at [goesAt] ("term" or "kill") and writes down what it was sent. */
    private class Fake(private val goesAt: String, private val name: String = "Process[pid=24389, hasExited=false]") : Process() {
        val sent = mutableListOf<String>()
        private fun gone() = goesAt in sent
        override fun destroy() { sent += "term" }
        override fun destroyForcibly(): Process { sent += "force"; return this }
        override fun waitFor(): Int = 0
        override fun waitFor(timeout: Long, unit: java.util.concurrent.TimeUnit) = gone()
        override fun isAlive() = !gone()
        override fun exitValue(): Int = if (gone()) 0 else throw IllegalThreadStateException()
        override fun getInputStream(): java.io.InputStream = "".byteInputStream()
        override fun getErrorStream(): java.io.InputStream = "".byteInputStream()
        override fun getOutputStream(): java.io.OutputStream = java.io.ByteArrayOutputStream()
        override fun toString() = name
    }

    /** ⚠ Android's `destroyForcibly()` is a second SIGTERM, so an engine that takes none is killed by its number, if it is still ours. */
    @Test
    fun anEngineThatDoesNotGoIsKilledAndOnlyThen() {
        fun end(f: Fake, ours: Boolean = true) = f.also { p ->
            BackendProcess.end(p, graceMs = 1, ours = { pid -> assertEquals(24389, pid); ours }, kill = { p.sent += "kill" })
        }.sent.toList()
        assertEquals("it went by itself", listOf("term"), end(Fake("term")))
        assertEquals(listOf("term", "kill"), end(Fake("kill")))
        assertEquals("the number is another process by now", listOf("term", "force"), end(Fake("kill"), ours = false))
        assertEquals("no number", listOf("term", "force"), end(Fake("kill", "java.lang.UNIXProcess@1f")))
        assertEquals("never the whole phone", listOf("term", "force"), end(Fake("kill", "Process[pid=0]")))
    }

    @Test
    fun onlyOurOwnChildIsOurs() {
        val pkg = "com.abrah.nightmare"
        val status = "Name:\tlibstable_diffu\nPid:\t24389\nPPid:\t19608\nTracerPid:\t0\n"
        val cmd = "/data/app/~~k7==/$pkg-tT0==/lib/arm64/libstable_diffusion_core.so\u0000--type\u0000sd15npu"
        assertTrue(BackendProcess.childOf(status, cmd, 19608, pkg))
        assertFalse("another app's child", BackendProcess.childOf(status, cmd, 19609, pkg))
        assertFalse("not our binary", BackendProcess.childOf(status, "/system/bin/sh", 19608, pkg))
    }

    /** ⭐ A MOSS runner that failed ends the route as Anima's does; the lines of a normal or cancelled render do not. */
    @Test
    fun aFailedMossRunnerIsTheRouteFailing() {
        for (bad in listOf(
            "[ERROR] moss extern: the render failed (dsp error 0x27); mossrun's log: /x/mossrun.log",
            "[ERROR] moss extern: mossrun did not load the pack (mossrun was silent for 600 s (NM_MOSS_TIMEOUT)); its log: /x/mossrun.log",
        )) assertTrue(bad, BackendProcess.hexAnimaFailed(listOf(bad)))
        assertFalse(BackendProcess.hexAnimaFailed(listOf(
            "[INFO ] moss extern: the NPU route has no CFG: the negative prompt and the CFG scale are ignored",
            "[INFO ] moss extern: mossrun loaded in 9.1s",
            "[INFO ] moss extern: cancelled, mossrun killed (the next render reloads)",
            "[ERROR] moss extern: 4096x4096 does not fit the NPU route (sides multiples of 16, at most 6,144 patches of 16x16)",
            "[ERROR] moss extern: the LoRA fold failed (bad rank); its log: /x/lorafold.log",
            // ⚠ What a runner ended by Android for memory leaves.
            "[ERROR] moss extern: the render failed (mossrun exited); mossrun's log: /x/mossrun.log",
            "[ERROR] moss extern: the render failed (mossrun is gone); mossrun's log: /x/mossrun.log",
            "[ERROR] moss extern: mossrun did not load the pack (mossrun exited); its log: /x/mossrun.log",
            "[ERROR] moss extern: mossrun did not load the pack (mossrun is gone); its log: /x/mossrun.log",
            "[ERROR] moss extern: cannot start mossrun",
        )))
    }

    /** ⭐ The route's MOSS runner is text to image only: Inpaint and Fix faces ask for our own engine, a plain render does not. */
    @Test
    fun aMossRenderThatReadsAPictureStaysOffTheRoute() {
        Prefs.setLowRam(ctx, Prefs.KEY_V69_NPU, true)
        Prefs.hexAnimaForce = true
        try {
            val plain = Node("s", "moss.sample", mapOf("model" to HexAnima.MOSS_ID))
            assertFalse(SdSampler.MOSS.contextKey(plain).ownEngine)
            assertTrue(SdSampler.MOSS.contextKey(plain.copy(params = plain.params + ("fix_faces" to "true"))).ownEngine)
            assertTrue(SdSampler.MOSS_INPAINT.contextKey(plain.copy(type = "moss.inpaint")).ownEngine)
            // ⭐ …and the warning says that, not that the NPU cannot run the model.
            assertTrue(SdSampler.MOSS.offHexAnima(plain.copy(params = plain.params + ("fix_faces" to "true")), ModelCatalog.byId(HexAnima.MOSS_ID)))
            assertFalse(SdSampler.MOSS.offHexAnima(plain, ModelCatalog.byId(HexAnima.MOSS_ID)))
            val gen1 = DeviceProbe.Caps(arch = 69, vtcmMb = 8, measured = false, soc = "SM8450", ramBytes = 12L shl 30)
            val moss = ModelCatalog.byId(HexAnima.MOSS_ID)!!
            val faces = plain.copy(params = plain.params + ("fix_faces" to "true"))
            assertEquals(R.string.run_moss_off_npu, SdSampler.MOSS.cpuWords(faces, moss, gen1))
            assertEquals(null, SdSampler.MOSS.cpuWords(plain, moss, gen1))
            Prefs.setLowRam(ctx, Prefs.KEY_V69_NPU, false)
            assertFalse("no route, nothing to stay off", SdSampler.MOSS_INPAINT.contextKey(plain.copy(type = "moss.inpaint")).ownEngine)
        } finally { Prefs.hexAnimaForce = false }
    }
}
