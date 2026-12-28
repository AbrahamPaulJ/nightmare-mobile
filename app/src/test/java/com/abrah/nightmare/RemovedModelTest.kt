package com.abrah.nightmare

import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.canvas.REMOVED_TYPES
import com.abrah.nightmare.canvas.removedModel
import com.abrah.nightmare.canvas.workflowFromJson
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/** ⭐ Iris 3B Turbo left the app (1.6.492): a flow made with it still opens and says why it cannot run, and its folder does not stay behind. */
@RunWith(RobolectricTestRunner::class)
class RemovedModelTest {

    private val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
    private fun root() = ModelCatalog.root(ctx)

    @Before
    @After
    fun clean() {
        root().deleteRecursively()
        CustomModels.scan(ctx)
    }

    private fun flow(format: Int, type: String = "iris.sample") = workflowFromJson(
        """{"format": $format, "nodes": [{"id": "p", "type": "core.prompt", "params": {"prompt": "a fox"}},
            {"id": "s", "type": "$type", "params": {"model": "iris_3b_turbo"}, "inputs": {"prompt": "p.prompt"}}]}""",
    ).workflow.graph

    @Test
    fun anOldFlowOpensInBothFormatsAndNamesTheModel() {
        for (format in listOf(1, 2)) {
            val g = flow(format)
            assertEquals("nothing of the flow is lost", listOf("p", "s"), g.nodes.map { it.id })
            assertEquals("Iris 3B Turbo", removedModel(g.nodes))
        }
        assertNull("the control: a model that is here", removedModel(flow(2, "krea2.sample").nodes))
        assertTrue("a removed type is not one the app still has", REMOVED_TYPES.keys.none { it in NODE_TYPES })
    }

    @Test
    fun aRunSaysItPlainly() = runBlocking {
        assertEquals("Iris 3B Turbo is no longer in the app. Use another model in this flow.", Executor(android = ctx).run(flow(2)).error)
        assertTrue("the control: a plugin that is missing", "unknown type" in Executor(android = ctx).run(flow(2, "a.pack:Thing")).error!!)
    }

    private fun file(dir: String, name: String) = File(File(root(), dir).apply { mkdirs() }, name).apply { writeText(name) }

    @Test
    fun theFolderGoesAndAPartAnotherModelReadsStays() {
        file("iris_3b_turbo", "dit.gguf")
        file("iris_3b_turbo", "tokenizer.json")
        val llm = file("iris_3b_turbo", "llm.gguf")
        val reader = File(root(), "krea2_turbo").apply { mkdirs() }
        SharedFiles.writeRef(reader, "llm.gguf", llm)
        CustomModels.scan(ctx)
        assertFalse("GBs nobody could delete", File(root(), "iris_3b_turbo").exists())
        assertEquals("Krea 2's text encoder", "llm.gguf", File(reader, "llm.gguf").readText())
    }

    // ── what Download leaves: no reference is ever written, the lending is read from the catalogue ──

    /** A file of the right length that takes no disk. */
    private fun place(dir: File, name: String, bytes: Long): File {
        dir.mkdirs()
        return File(dir, name).also { f ->
            java.nio.file.Files.newByteChannel(
                f.toPath(), java.nio.file.StandardOpenOption.CREATE_NEW, java.nio.file.StandardOpenOption.WRITE, java.nio.file.StandardOpenOption.SPARSE,
            ).use { it.position(bytes - 1).write(java.nio.ByteBuffer.wrap(byteArrayOf(0))) }
        }
    }

    private val iris get() = File(root(), "iris_3b_turbo")
    private val lent = mapOf("llm.gguf" to 2_375_774_112L, "tokenizer.json" to 7_032_403L)

    /** Iris as 1.6.491 installed it. */
    private fun installIris() { place(iris, "dit.gguf", 1000); lent.forEach { (n, b) -> place(iris, n, b) } }

    /** [id] installed after Iris: 1.6.491 fetched no file that Iris lent. [own]: it was there first and has its own. */
    private fun install(id: String, own: Boolean = false): ModelSpec {
        val spec = (ModelCatalog.all + ModelCatalog.video).first { it.id == id }
        val dir = File(root(), id).apply { mkdirs() }
        for (f in spec.active) if (own || lent[f.name] != f.bytes) if (spec.lenderOf(dir, f) == null || own) place(dir, f.name, f.bytes)
        return spec
    }

    private fun works(spec: ModelSpec) {
        assertEquals("${spec.id} misses nothing", emptyList<String>(), spec.missing(ctx))
        for (f in spec.active.filter { it.name in lent }) assertEquals("${spec.id} ${f.name}", f.bytes, spec.partFile(File(root(), spec.id), f.name)?.length())
    }

    private fun holders(name: String) = root().listFiles().orEmpty().filter { File(it, name).length() == lent[name] }.map { it.name }

    @Test
    fun everyModelThatReadsItsEncoderKeepsIt() {
        val readers = (ModelCatalog.all + ModelCatalog.video).filter { m -> !m.isCustom && m.active.any { it.name == "llm.gguf" && it.bytes == lent["llm.gguf"] } }
        assertTrue("the test sees them: ${readers.map { it.id }}", readers.map { it.id }.containsAll(listOf("krea2_turbo", "flux3_klein", "minimax_h3_image", "minimax_h3_fast", "minimax_h3_ref")))
        for (r in readers) {
            root().deleteRecursively()
            installIris()
            val spec = install(r.id)
            CustomModels.scan(ctx)
            assertFalse("${r.id}: Iris is gone", iris.exists())
            works(spec)
        }
    }

    @Test
    fun twoReadersShareTheOneCopy() {
        installIris()
        val two = listOf("krea2_turbo", "minimax_h3_image").map { install(it) }
        CustomModels.scan(ctx)
        assertFalse(iris.exists())
        two.forEach(::works)
        assertEquals("moved, never copied", 1, holders("llm.gguf").size)
    }

    @Test
    fun aReaderWithItsOwnCopyKeepsThatAndNobodysCopyGoes() {
        installIris()
        val spec = install("krea2_turbo", own = true)
        CustomModels.scan(ctx)
        assertFalse(iris.exists())
        works(spec)
        assertEquals(listOf("krea2_turbo"), holders("llm.gguf"))
        // Nobody reads it: the folder goes whole.
        root().deleteRecursively()
        installIris()
        CustomModels.scan(ctx)
        assertFalse(iris.exists())
        assertEquals(emptyList<String>(), holders("llm.gguf"))
    }

    /** ⚠ In doubt the folder stays: a reader's place for the file is taken by something that cannot be moved over. */
    @Test
    fun whatCannotBeHandedOverIsNotDeleted() {
        installIris()
        install("krea2_turbo")
        File(root(), "krea2_turbo/tokenizer.json/in the way").mkdirs()
        CustomModels.scan(ctx)
        assertEquals("the one copy is still there", lent["tokenizer.json"], File(iris, "tokenizer.json").length())
        File(root(), "krea2_turbo/tokenizer.json").deleteRecursively()
        CustomModels.scan(ctx)
        assertFalse("and goes over at a later start", iris.exists())
        works(ModelCatalog.byId("krea2_turbo")!!)
    }

    /**
     * ⭐ An import whose name a new built-in took: it keeps its row under a free name, and the built-in's Delete never reaches it. ⚠ Known by the
     * `SDXL` marker, which a zip import keeps and the app's own download never unpacks ([ModelSpec.wanted]).
     */
    @Test
    fun anImportThatANewBuiltInIsNamedAfterStaysInTheList() {
        val id = "sdxl_noobai_vpred"
        val built = ModelCatalog.byId(id)!!
        assertFalse("a download has no such file", built.wanted("SDXL"))
        for (f in ModelCatalog.SDXL_REQUIRED + "SDXL") file(id, f)
        file(id + "_2", "SDXL")  // the first free name is taken
        CustomModels.scan(ctx)
        val mine = CustomModels.registered.first { it.id == id + "_3" }
        assertTrue(mine.isCustom && mine.installed(ctx))
        assertFalse("the built-in has no folder", built.ownDir(ctx).exists())
        CustomModels.scan(ctx)
        assertEquals("once", setOf(id + "_2", id + "_3"), root().list()!!.toSet())
        // The built-in downloaded now, and an older built-in's folder put there by hand: neither is touched.
        for (f in ModelCatalog.SDXL_REQUIRED) file(id, f)
        for (f in ModelCatalog.SDXL_REQUIRED + "SDXL") file("sdxl_base", f)
        CustomModels.scan(ctx)
        assertTrue(built.installed(ctx))
        assertTrue(ModelCatalog.byId("sdxl_base")!!.installed(ctx))
        assertEquals(4, root().list()!!.size)
    }

    @Test
    fun anImportOfThatNameIsKept() {
        file("iris_3b_turbo", "dit.gguf")
        file("iris_3b_turbo", CustomModels.KREA2_MARK)
        CustomModels.scan(ctx)
        assertTrue(File(root(), "iris_3b_turbo/dit.gguf").isFile)
        // Another folder nobody knows is not ours to clear.
        file("something_else", "dit.gguf")
        CustomModels.scan(ctx)
        assertTrue(File(root(), "something_else/dit.gguf").isFile)
    }
}
