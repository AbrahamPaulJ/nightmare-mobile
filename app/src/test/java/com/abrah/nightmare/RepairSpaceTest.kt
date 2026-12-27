package com.abrah.nightmare

import androidx.test.core.app.ApplicationProvider
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowStatFs

/**
 * ⭐ Review round 3: Repair on an import whose encoder download stopped near its end asked for the whole encoder's room
 * again, and was refused on a phone that had room for the rest.
 */
@RunWith(RobolectricTestRunner::class)
class RepairSpaceTest {
    private val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val krea get() = ModelCatalog.byId("krea2_turbo")!!
    private val llm get() = krea.files.first { it.name == "llm.gguf" }

    @Before
    fun up() {
        clean()
        // ⚠ The engine reads as installed, or Repair would fetch it first ([DitImportTest]).
        sparseFile(DitEngine.file(ctx), DitEngine.FILE_BYTES)
        File(DitEngine.dir(ctx), ".dit-engine").writeText(DitEngine.URL)
        assertTrue(DitEngine.isInstalled(ctx))
    }

    @After
    fun clean() {
        ShadowStatFs.reset()
        DitEngine.dir(ctx).deleteRecursively()
        ModelCatalog.root(ctx).deleteRecursively()
        CustomModels.scan(ctx)
    }

    /** What Repair answers for a Krea 2 import without its encoder, [held] bytes of it fetched, 200 MB free. */
    private fun repair(held: Long): Throwable? {
        val dir = File(ModelCatalog.root(ctx), "krea_b").apply { mkdirs() }
        File(dir, "dit.gguf").writeBytes(ByteArray(1000))
        File(dir, CustomModels.KREA2_MARK).createNewFile()
        for (f in krea.files.filter { it.name == "vae.safetensors" || it.name == "tokenizer.json" }) sparseFile(File(dir, f.name), f.bytes)
        if (held > 0) sparseFile(File(dir, "llm.gguf.part"), held)
        CustomModels.scan(ctx)
        val spec = CustomModels.registered.first { it.id == "krea_b" }
        assertEquals(listOf("llm.gguf"), spec.missing(ctx))
        val blocks = ((200L shl 20) / 4096).toInt()
        ShadowStatFs.registerStats(dir.absolutePath, blocks, blocks, blocks)
        // ⚠ Cancelled at once: past the space check nothing may reach the network.
        return runCatching { CustomModels.repair(ctx, spec, isCancelled = { true }) }.exceptionOrNull()
    }

    @Test
    fun onlyTheRestOfAStoppedPartNeedsRoom() {
        val e = repair(held = llm.bytes - (100L shl 20))
        assertTrue("100 MB to fetch, 200 MB free: $e", e is ModelInstaller.Cancelled)
    }

    @Test
    fun aPartNotStartedStillNeedsItsWholeRoom() {
        val e = repair(held = 0)
        assertTrue("$e", e?.message.orEmpty().startsWith("not enough free space"))
    }

    /** ⭐ Parts an import lacks come over the network: under Android's transfer job, which goes when they are here. */
    @Test
    fun thePartsOfAnImportAreFetchedUnderTheTransferJob() {
        val jobs = ctx.getSystemService(android.app.job.JobScheduler::class.java)
        val nap = ModelInstaller.nap
        try {
            DownloadJob.resetForTest()
            DownloadJob.enabled = true
            jobs.cancelAll()
            Prefs.setDownloadBase(ctx, "http://127.0.0.1:1/")
            var during = 0
            ModelInstaller.nap = { during = maxOf(during, jobs.allPendingJobs.size) }
            val dir = File(ModelCatalog.root(ctx), "krea_b").apply { mkdirs() }
            File(dir, "dit.gguf").writeBytes(ByteArray(1000))
            File(dir, CustomModels.KREA2_MARK).createNewFile()
            for (f in krea.files.filter { it.name == "vae.safetensors" || it.name == "llm.gguf" }) sparseFile(File(dir, f.name), f.bytes)
            CustomModels.scan(ctx)
            val blocks = ((1L shl 30) / 4096).toInt()
            ShadowStatFs.registerStats(dir.absolutePath, blocks, blocks, blocks)
            val e = runCatching { CustomModels.repair(ctx, CustomModels.registered.first { it.id == "krea_b" }) }.exceptionOrNull()
            assertTrue("no server there: $e", e is java.io.IOException)
            assertEquals("held while it fetches", 1, during)
            assertEquals("and given back", 0, jobs.allPendingJobs.size)
        } finally {
            ModelInstaller.nap = nap
            Prefs.setDownloadBase(ctx, Prefs.HF_ORIGIN)
            DownloadJob.resetForTest()
        }
    }
}
