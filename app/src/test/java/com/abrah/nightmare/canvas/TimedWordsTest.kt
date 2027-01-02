package com.abrah.nightmare.canvas

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.unit.dp
import com.abrah.nightmare.BatchParams
import com.abrah.nightmare.BatchRoom
import com.abrah.nightmare.Graph
import com.abrah.nightmare.LocalBatchRoom
import com.abrah.nightmare.Node
import com.abrah.nightmare.PromptListServer
import com.abrah.nightmare.PromptNode
import com.abrah.nightmare.PromptPacks
import com.abrah.nightmare.SdSampler
import com.abrah.nightmare.Source
import com.abrah.nightmare.ui.NightmareTheme
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** ⭐ GitHub #255: a time that rolls its prompts says so wherever the time stands, or a typed prompt is not used and nobody is told. */
@RunWith(RobolectricTestRunner::class)
class TimedWordsTest {
    @get:Rule(order = com.abrah.nightmare.FastIdle.OUTER) val fastIdle = com.abrah.nightmare.FastIdle()
    @get:Rule val rule = createComposeRule()

    @Before @After fun wipe() = PromptListServer.wipe(RuntimeEnvironment.getApplication())

    private fun flow(spec: String) = Graph(listOf(
        Node("p", PromptNode.name),
        Node("s", SdSampler.ANIMA_DIT.name, mapOf("model" to "anima_turbo_1_2b", BatchParams.keyFor("seed") to spec), mapOf("prompt" to Source("p"))),
    ))

    @Test
    fun theFoldAndTheKnobSayIt() {
        PromptPacks.put("anima", PromptPacks.read(PromptListServer.pack("anima", 1, "a", "b"), "anima"))
        rule.setContent {
            NightmareTheme(darkTheme = true) {
                Column {
                    for (spec in listOf("15 min", "15 min dice")) {
                        val g = flow(spec)
                        val s = g.byId.getValue("s")
                        CompositionLocalProvider(LocalBatchRoom provides BatchRoom({ g }, { 99 })) {
                            Text(armedSummary(s, "seed").orEmpty())
                            ArmedSweepRow("Seed", emptyList(), spec, newPrompts = newPrompts(s, spec)) {}
                        }
                    }
                }
            }
        }
        rule.onAllNodesWithText("new prompts", substring = true).assertCountEquals(2)
        rule.onAllNodesWithText("Pictures for", substring = true).assertCountEquals(4)
    }
}

/** ⭐ …and as it looks. */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
class TimedWordsLooksTest {
    /** The bar and its card's line on a narrow phone, in the longest language. */
    @Test
    @org.robolectric.annotation.Config(qualifiers = "ru-w320dp-h640dp-xxhdpi")
    fun onANarrowPhone() = com.abrah.nightmare.drawGolden(filePath = com.abrah.nightmare.goldenPath(this, "timed-words-ru-320")) {
        NightmareTheme(darkTheme = true) {
            Column(verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
                val random = SeedState(null, nodeId = "a")
                for (rolls in listOf(false, true)) {
                    val time = listOf(ArmedSweep("a", "seed", 1, minutes = 90, newPrompts = rolls))
                    TestBar(listOf(random), sweeps = time)
                    TestBar(listOf(random.copy(label = "a"), random.copy(nodeId = "b", label = "b")), sweeps = time)
                }
            }
        }
    }
}
