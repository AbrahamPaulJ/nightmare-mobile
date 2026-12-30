package com.abrah.nightmare.canvas

import com.abrah.nightmare.Family
import com.abrah.nightmare.Graph
import com.abrah.nightmare.ModelCatalog
import com.abrah.nightmare.NODE_TYPES
import com.abrah.nightmare.Node
import com.abrah.nightmare.PromptTokens
import com.abrah.nightmare.Source
import org.junit.Assert.assertEquals
import org.junit.Test

/** ⭐ "70/77" with a Prefix of 20 tokens was already cut: the count under a prompt holds what the model gets in front of it. */
class PrefixCountedTest {
    private val model = ModelCatalog.builtIn.first { it.family == Family.SDXL }
    private val graph = Graph(listOf(
        Node("p", "core.prompt", params = mapOf("prompt" to "a red fox", "negative" to "blurry")),
        Node("s", "sdxl.sample", params = mapOf("model" to model.id), inputs = mapOf("prompt" to Source("p"))),
    ))
    private val budget = PromptTokens.budgetFor(graph, "p")!!

    /** ⚠ A JVM test has no vocabulary: the counts are put where [PromptTokens] keeps them. */
    private fun counted(vararg texts: Pair<String, Int>) {
        val cache = PromptTokens::class.java.getDeclaredField("cache").apply { isAccessible = true }.get(PromptTokens)
        @Suppress("UNCHECKED_CAST") texts.forEach { (t, n) -> (cache as MutableMap<String, Int>)["${budget.name}:$t"] = n }
    }

    @Test
    fun thePromptsCountHoldsThePrefixAndTheNegativesDoesNot() {
        counted("a red fox" to 5, "film photo, a red fox" to 8, "blurry" to 3)
        assertEquals(8, PromptTokens.countBox("prompt", "a red fox", budget, "film photo,")!!.used)
        assertEquals(5, PromptTokens.countBox("prompt", "a red fox", budget, "")!!.used)
        assertEquals(3, PromptTokens.countBox("negative", "blurry", budget, "film photo")!!.used)
    }

    @Test
    fun theBoxOnTheCanvasSaysTheSame() {
        counted("a red fox" to 5, "film photo, a red fox" to 8, "blurry" to 3)
        val workflow = Workflow(graph, mapOf("p" to Pt(0f, 0f), "s" to Pt(400f, 0f)))
        fun counts(prefix: String) = layout(workflow, NODE_TYPES) { id -> if (id == model.id) prefix else "" }
            .first { it.id == "p" }.prose!!.counts.map { it?.used }
        assertEquals(listOf(8, 3), counts("film photo"))
        assertEquals(listOf(5, 3), counts(""))
    }
}
