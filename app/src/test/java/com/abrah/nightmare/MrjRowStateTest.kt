package com.abrah.nightmare

import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import java.io.File
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * ⭐ Review round 3: a Mr.J row says what its model's own card says. A model that had lost a file read installed on his
 * tab, with a Use that could only fail and no Repair.
 */
@RunWith(RobolectricTestRunner::class)
class MrjRowStateTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val vm = HarnessViewModel(app)
    private val krea get() = ModelCatalog.byId("krea2_turbo")!!

    @Before
    fun up() {
        ModelCatalog.root(app).deleteRecursively()
        CustomModels.scan(app)
    }

    @After
    fun down() {
        vm.viewModelScope.cancel()
        ModelCatalog.root(app).deleteRecursively()
        CustomModels.scan(app)
    }

    private fun entry(id: String, file: String, kind: MrjCatalog.Kind) =
        MrjCatalog.Entry(repo = "x/y", file = file, bytes = 1000, kind = kind, family = null, id = id, label = id, mature = false)

    private fun folder(e: MrjCatalog.Entry) = File(ModelCatalog.root(app), e.id).apply { mkdirs() }

    /** The row his tab shows for [e] after a models refresh. */
    private fun rowOf(e: MrjCatalog.Entry): HarnessViewModel.MrjRow {
        vm.mrjEntries = listOf(e)
        vm.refreshModels(offMain = false)
        return vm.mrjRows.single()
    }

    /** A Krea 2 import of his with its own weights and [parts]. */
    private fun kreaImport(e: MrjCatalog.Entry, parts: List<String>) {
        val dir = folder(e)
        File(dir, "dit.gguf").writeBytes(ByteArray(1000))
        File(dir, CustomModels.KREA2_MARK).createNewFile()
        for (p in parts) sparseFile(File(dir, p), krea.files.first { it.name == p }.bytes)
    }

    @Test
    fun aModelThatLostAPartIsIncompleteAndRepairsOnlyThat() {
        val e = entry("mrj_krea", "krea2-a-Q4_0.gguf", MrjCatalog.Kind.DIT)
        kreaImport(e, listOf("llm.gguf", "vae.safetensors"))
        val row = rowOf(e)
        assertFalse("its tokenizer is gone", row.installed)
        assertTrue(row.partial)
        assertEquals("Repair fetches the part, not his file again", e.id, vm.mrjRepair(e)?.id)
    }

    @Test
    fun aWholeModelIsInstalled() {
        val e = entry("mrj_krea", "krea2-a-Q4_0.gguf", MrjCatalog.Kind.DIT)
        kreaImport(e, listOf("llm.gguf", "vae.safetensors", "tokenizer.json"))
        val row = rowOf(e)
        assertTrue(row.installed)
        assertFalse(row.partial)
        assertNull(vm.mrjRepair(e))
    }

    /** ⭐ Only his zip holds an SD model's files: Repair downloads it again. */
    @Test
    fun anSdModelThatLostAFileIsIncompleteAndDownloadsAgain() {
        val e = entry("mrj_sd", "m.zip", MrjCatalog.Kind.SD15)
        val dir = folder(e)
        ModelCatalog.SD15_REQUIRED.filter { it != "vae_decoder.bin" }.forEach { File(dir, it).writeText("x") }
        val row = rowOf(e)
        assertFalse(row.installed)
        assertTrue(row.partial)
        assertNull(vm.mrjRepair(e))
    }

    /** ⭐ A progress tick only moves the bar: it re-read every row's folder on the main thread, hundreds of times a download. */
    @Test
    fun aProgressTickReadsNoFolder() {
        val a = entry("mrj_a", "a.zip", MrjCatalog.Kind.SD15)
        val b = entry("mrj_b", "b.zip", MrjCatalog.Kind.SD15)
        vm.mrjEntries = listOf(a, b)
        // ⚠ b has no folder, so a row read again from the disk would say not installed.
        vm.mrjRows = listOf(
            HarnessViewModel.MrjRow(a, installed = false, progress = null),
            HarnessViewModel.MrjRow(b, installed = true, progress = null),
        )
        vm.installing = a.id
        try {
            val p = ModelInstaller.Progress("downloading", 5, 10)
            vm.tickProgress(p)
            assertEquals(listOf(p, null), vm.mrjRows.map { it.progress })
            assertEquals(listOf(false, true), vm.mrjRows.map { it.installed })
        } finally {
            vm.installing = null
        }
    }

    /** ⭐ Repair pressed on the import's own card in Models: that card's bar moves too. */
    @Test
    fun aRepairsTickReachesTheModelsOwnCard() {
        val e = entry("mrj_krea", "krea2-a-Q4_0.gguf", MrjCatalog.Kind.DIT)
        kreaImport(e, listOf("llm.gguf", "vae.safetensors"))
        rowOf(e)
        vm.installing = e.id
        try {
            val p = ModelInstaller.Progress("downloading", 5, 10)
            vm.tickProgress(p)
            assertEquals(p, vm.modelRows.single { it.spec.id == e.id }.progress)
            assertEquals(p, vm.mrjRows.single().progress)
        } finally {
            vm.installing = null
        }
    }

    @Test
    fun aModelNeverDownloadedIsNeither() {
        val row = rowOf(entry("mrj_none", "m.zip", MrjCatalog.Kind.SD15))
        assertFalse(row.installed)
        assertFalse(row.partial)
    }
}
