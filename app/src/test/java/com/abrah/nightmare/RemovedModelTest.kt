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
