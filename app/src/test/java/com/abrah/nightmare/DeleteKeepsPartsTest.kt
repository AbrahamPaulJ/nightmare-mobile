package com.abrah.nightmare

import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.ui.ModelKind
import com.abrah.nightmare.ui.ModelRow
import com.abrah.nightmare.ui.sectionsOf
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/**
 * ⭐⭐ Delete never breaks another model, whatever it borrowed and however (Telegram #9487 and #9489-9492, 2026-12-21: with
 * MOSS-Image SFT deleted every MOSS but one asked for `moss_image/tokenizer.json`; with a Qwen model deleted a Krea 2 import
 * left the list). Each test is one pair of holder and borrower, through the app's own [ModelInstaller.delete].
 */
@RunWith(RobolectricTestRunner::class)
class DeleteKeepsPartsTest {

    private val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
    private fun root() = ModelCatalog.root(ctx)

    @Before
    @After
    fun clean() {
        root().deleteRecursively()
        CustomModels.scan(ctx)
    }

    private val sft get() = ModelCatalog.byId("moss_image")!!
    private val fourStep get() = ModelCatalog.byId("moss_image_4step")!!
    private val turbo get() = ModelCatalog.byId("moss_image_turbo")!!
    private val krea get() = ModelCatalog.byId("krea2_turbo")!!
    private val parts = listOf("llm.gguf", "vae.safetensors", "tokenizer.json")

    /** A file of the right length that takes no disk. */
    private fun place(dir: File, name: String, bytes: Long): File {
        dir.mkdirs()
        val f = File(dir, name)
        java.nio.file.Files.newByteChannel(
            f.toPath(), java.nio.file.StandardOpenOption.CREATE_NEW, java.nio.file.StandardOpenOption.WRITE,
            java.nio.file.StandardOpenOption.SPARSE,
        ).use { it.position(bytes - 1).write(java.nio.ByteBuffer.wrap(byteArrayOf(0))) }
        return f
    }

    /** [spec] as Download leaves it: every file no installed model lends. */
    private fun install(spec: ModelSpec) {
        val dir = spec.ownDir(ctx).apply { mkdirs() }
        for (f in spec.toFetch(ctx)) place(dir, f.name, f.bytes)
        assertTrue("${spec.id} is installed", spec.installed(ctx))
    }

    /** An import folder of [mark]'s family with its own weights, and [set] up by the caller; scanned. */
    private fun import(name: String, mark: String, set: (File) -> Unit): ModelSpec {
        val dir = File(root(), name)
        place(dir, "dit.gguf", 1000)
        File(dir, mark).createNewFile()
        set(dir)
        CustomModels.scan(ctx)
        return spec(name)
    }

    private fun spec(name: String): ModelSpec = CustomModels.registered.first { it.id == name }

    private fun delete(spec: ModelSpec) {
        ModelInstaller.delete(ctx, spec)
        CustomModels.scan(ctx)
        assertFalse("${spec.id} is gone", spec.ownDir(ctx).exists())
    }

    // ── built-in from built-in ──

    @Test
    fun aBuiltInKeepsWhatItBorrowedFromABuiltIn() {
        listOf(sft, fourStep, turbo).forEach(::install)
        assertFalse("Turbo borrows them", File(turbo.ownDir(ctx), "tokenizer.json").exists())
        delete(sft)
        for (m in listOf(fourStep, turbo)) {
            assertEquals(m.id, emptyList<String>(), m.missing(ctx))
            for (p in parts) assertTrue("${m.id} $p", m.partFile(m.ownDir(ctx), p)?.isFile == true)
        }
        // ⭐ What the engine is told by path: before 1.6.441 `moss_image/tokenizer.json`, which no longer exists.
        assertEquals(fourStep.ownDir(ctx).name, turbo.partFile(turbo.ownDir(ctx), "tokenizer.json")!!.parentFile!!.name)
        delete(fourStep)
        assertEquals("the last one holds them itself", emptyList<String>(), turbo.missing(ctx))
        assertTrue(File(turbo.ownDir(ctx), "tokenizer.json").isFile)
    }

    // ── import from built-in ──

    @Test
    fun anImportThatBorrowsByNameKeepsItsParts() {
        install(sft)
        val mine = import("moody_moss", "MOSS") { File(it, CustomModels.PARTS_FROM_FILE).writeText(sft.id) }
        assertTrue(mine.installed(ctx))
        val speed = mine.ownLora
        assertNotNull("the speed-up comes from the donor", speed)
        assertEquals(parts.toSet() + speed, SharedFiles.wouldKeep(root(), sft.ownDir(ctx)).map { it.name }.toSet())
        delete(sft)
        assertEquals(emptyList<String>(), spec("moody_moss").missing(ctx))
        assertEquals("and the speed-up stays with it", speed, spec("moody_moss").ownLora)
        assertTrue(spec("moody_moss").let { it.ownLoraFile(it.ownDir(ctx)) }?.isFile == true)
    }

    /** ⚠ The file goes to another built-in here, so the imports' references must follow it there. */
    @Test
    fun anImportFollowsAFileHandedToAnotherBuiltIn() {
        listOf(sft, turbo).forEach(::install)
        import("by_name", "MOSS") { File(it, CustomModels.PARTS_FROM_FILE).writeText(sft.id) }
        import("by_reference", "MOSS") { d -> parts.forEach { SharedFiles.writeRef(d, it, File(sft.ownDir(ctx), it)) } }
        delete(sft)
        assertTrue("Turbo holds it now", File(turbo.ownDir(ctx), "llm.gguf").isFile)
        for (m in listOf("by_name", "by_reference")) {
            assertEquals(m, emptyList<String>(), spec(m).missing(ctx))
            assertEquals(turbo.id, SharedFiles.resolve(File(root(), m), "tokenizer.json")!!.parentFile!!.name)
        }
        delete(turbo)
        for (m in listOf("by_name", "by_reference")) assertEquals(m, emptyList<String>(), spec(m).missing(ctx))
    }

    // ── import from import ──

    @Test
    fun anImportKeepsWhatItBorrowedFromAnImport() {
        val a = import("krea_a", CustomModels.KREA2_MARK) { d -> krea.files.filter { it.name in parts }.forEach { place(d, it.name, it.bytes) } }
        for (n in listOf("krea_b", "krea_c")) import(n, CustomModels.KREA2_MARK) { d ->
            parts.forEach { SharedFiles.writeRef(d, it, File(a.ownDir(ctx), it)) }
        }
        delete(a)
        assertEquals(emptyList<String>(), spec("krea_b").missing(ctx))
        assertEquals(emptyList<String>(), spec("krea_c").missing(ctx))
        delete(spec("krea_b"))
        assertEquals(emptyList<String>(), spec("krea_c").missing(ctx))
    }

    /** ⚠ A first reader that has a copy of its own ended the search, and the others lost the file. */
    @Test
    fun aReaderWithItsOwnCopyDoesNotStopTheOthers() {
        val llm = krea.files.first { it.name == "llm.gguf" }
        val a = import("krea_a", CustomModels.KREA2_MARK) { d -> krea.files.filter { it.name in parts }.forEach { place(d, it.name, it.bytes) } }
        import("krea_b", CustomModels.KREA2_MARK) { d ->
            parts.forEach { SharedFiles.writeRef(d, it, File(a.ownDir(ctx), it)) }
            place(d, llm.name, llm.bytes)
        }
        import("krea_c", CustomModels.KREA2_MARK) { d -> parts.forEach { SharedFiles.writeRef(d, it, File(a.ownDir(ctx), it)) } }
        delete(a)
        assertEquals(emptyList<String>(), spec("krea_b").missing(ctx))
        assertEquals(emptyList<String>(), spec("krea_c").missing(ctx))
    }

    // ── already lost, before this fix ──

    /** ⭐ The file is still on the phone in another model: found again by the next look at the models folder. */
    @Test
    fun aLostPartStillOnThePhoneIsFoundAgain() {
        install(krea)
        val gone = File(root(), "qwen_gone/tokenizer.json")
        val mine = import("krea_b", CustomModels.KREA2_MARK) { d ->
            SharedFiles.writeRef(d, "tokenizer.json", gone)
            listOf("llm.gguf", "vae.safetensors").forEach { SharedFiles.writeRef(d, it, File(krea.ownDir(ctx), it)) }
        }
        assertEquals(emptyList<String>(), mine.missing(ctx))
        assertEquals(krea.id, SharedFiles.target(mine.ownDir(ctx), "tokenizer.json")!!.parentFile!!.name)
    }

    /** ⭐ It is nowhere: the import stays among the models on the phone, says what is missing and costs its download only. */
    @Test
    fun aLostPartThatIsNowhereIsNamedAndCanBeDownloaded() {
        val mine = import("krea_b", CustomModels.KREA2_MARK) { d ->
            krea.files.filter { it.name == "llm.gguf" || it.name == "vae.safetensors" }.forEach { place(d, it.name, it.bytes) }
            SharedFiles.writeRef(d, "tokenizer.json", File(root(), "qwen_gone/tokenizer.json"))
        }
        assertEquals(listOf("tokenizer.json"), mine.missing(ctx))
        assertEquals(krea.files.first { it.name == "tokenizer.json" }.bytes, CustomModels.repairBytes(ctx, mine))
        val row = ModelRow(mine, installed = false, selected = false, partial = true, missing = mine.missing(ctx), repairable = true)
        assertEquals(listOf(row), sectionsOf(listOf(row), ModelKind.entries.first(), "").installed)
    }

    /** ⚠ Its own weights are gone: nothing of ours can bring those back, so no Repair is offered. */
    @Test
    fun anImportWithoutItsWeightsOffersNoRepair() {
        val mine = import("krea_b", CustomModels.KREA2_MARK) { }
        File(mine.ownDir(ctx), "dit.gguf").delete()
        assertTrue(mine.missing(ctx).isNotEmpty())
        assertNull(CustomModels.repairBytes(ctx, mine))
    }

    /** ⭐ The models folder moved to the other place: the references still name the old one. */
    @Test
    fun aReferenceSurvivesAMoveOfTheModelsFolder() {
        install(krea)
        val dir = import("krea_b", CustomModels.KREA2_MARK) { d ->
            parts.forEach { File(d, it + SharedFiles.REF).writeText("/old/place/models/${krea.id}/$it") }
        }.ownDir(ctx)
        for (p in parts) assertEquals(File(krea.ownDir(ctx), p).absolutePath, SharedFiles.refs(dir)[p]!!.absolutePath)
        delete(krea)
        assertEquals(emptyList<String>(), spec("krea_b").missing(ctx))
    }
}
