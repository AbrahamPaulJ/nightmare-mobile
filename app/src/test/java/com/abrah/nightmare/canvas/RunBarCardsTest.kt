package com.abrah.nightmare.canvas

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.abrah.nightmare.DeviceProbe
import com.abrah.nightmare.ModelCatalog
import com.abrah.nightmare.RunOn
import com.abrah.nightmare.goldenPath
import com.abrah.nightmare.ui.NightmareTheme
import com.abrah.nightmare.drawGolden
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

internal val S25_CAPS = DeviceProbe.Caps(arch = 79, vtcmMb = 8, measured = true, soc = "SM8750", ramBytes = 11L shl 30)

/** The real bar ([RunBar]) with everything that is not looked at left out. */
@androidx.compose.runtime.Composable
internal fun TestBar(
    seeds: List<SeedState>, cards: RunCards? = null, busy: Boolean = false, graph: Boolean = false, sweeps: List<ArmedSweep> = emptyList(),
    onToggleSeed: (SeedState) -> Unit = {}, status: RunStatus? = null, startedAtMs: Long = 0L, error: String? = null, failedLog: suspend () -> String? = { null }, onCloseStatus: () -> Unit = {}, shows: BarShows? = null, others: Boolean = false,
) = RunBar(
    state = CanvasState(defaultWorkflow()).withView(null), busy = busy, onRun = {}, onCancelRun = {}, onBatch = {}, onAdd = {}, onBack = {},
    onToggleZoomLock = {}, onTogglePanLock = {}, onSelectAll = {}, onDeleteSelected = {}, onClearSelection = {},
    seeds = seeds, onToggleSeed = onToggleSeed, armedSweeps = sweeps, graphControls = graph, cards = cards, shows = shows,
    status = status, startedAtMs = startedAtMs, runError = error, failedLog = failedLog, onCloseStatus = onCloseStatus, others = others,
)

private val load = com.abrah.nightmare.ui.ShellLoad("MOSS-Image", com.abrah.nightmare.ui.LoadState.LOADED, "5.1", "11.4", "35", listOf("52", "48", "50"))

/** Off, as it comes; and everything on. */
private val nothing = BarShows(load = { load })
private val everything = BarShows(ram = true, battery = true, chips = true, chipsOffered = { true }, load = { load })

/** What the app gives every bar: without a report there is no log to open. */
@androidx.compose.runtime.Composable
private fun InApp(dark: Boolean = true, font: Float = 1f, /** Sideways the page is lower than the rows: where the picture starts, in pixels. */ from: Int? = null, content: @androidx.compose.runtime.Composable () -> Unit) {
    val d = androidx.compose.ui.platform.LocalDensity.current
    NightmareTheme(darkTheme = dark) {
        androidx.compose.runtime.CompositionLocalProvider(
            com.abrah.nightmare.ui.LocalErrorReport provides { "log" },
            androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(d.density, font),
        ) { Column(if (from == null) Modifier else Modifier.verticalScroll(rememberScrollState(from)), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() } }
    }
}

/** ⭐ The flat bar ([RunBar]) in every state of its row, on four phones and in the longest language. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h700dp-xxhdpi")
class RunBarCardsScreenshotTest {

    private val moss = ModelCatalog.byId("moss_image_4step")!!

    private fun shoot(name: String, font: Float = 1f, from: Int? = null) = drawGolden(filePath = goldenPath(this, name)) {
        InApp(font = font, from = from) {
                val random = SeedState(null, nodeId = "a")
                val locked = random.copy(value = "1312268168")
                val int8 = RunCards(moss, "NPU INT8")
                TestBar(listOf(random), int8, shows = nothing)
                TestBar(listOf(locked), int8, shows = nothing)
                TestBar(listOf(random), int8, shows = everything)
                // ⭐ SD 1.5, SDXL, video, music: nothing to choose.
                TestBar(listOf(random), RunCards(), shows = nothing)
                // ⭐ Two samplers, and a picture's seed with its Fix pass's: one button.
                TestBar(listOf(random.copy(label = "a"), locked.copy(nodeId = "b", label = "b")), int8, shows = nothing)
                TestBar(listOf(random), int8, sweeps = listOf(ArmedSweep("a", "seed", 4)), shows = nothing)
                TestBar(listOf(locked), int8, busy = true, shows = nothing)
                // ⭐ The Chat, and a flow that rolls no seed.
                TestBar(emptyList(), shows = nothing)
        }
    }

    @Test fun at411() = shoot("run-bar-cards")

    @Test @Config(qualifiers = "w384dp-h760dp-xxhdpi") fun at384() = shoot("run-bar-cards-w384")

    @Test @Config(qualifiers = "ru-w384dp-h760dp-xxhdpi") fun inRussian() = shoot("run-bar-cards-ru")

    @Test @Config(qualifiers = "w360dp-h760dp-xxhdpi") fun at360() = shoot("run-bar-cards-w360")

    @Test @Config(qualifiers = "w320dp-h860dp-xxhdpi") fun at320() = shoot("run-bar-cards-w320")

    @Test @Config(qualifiers = "w320dp-h1500dp-xxhdpi") fun at320InLargeLetters() = shoot("run-bar-cards-w320-font200", 2f)

    @Test @Config(qualifiers = "w832dp-h479dp-land-xhdpi") fun wide() = shoot("run-bar-cards-wide", from = 0)
}

/** ⭐ The bar's status ([RunStatusLine]) in each of [RunStatus.Kind]'s classes. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w384dp-h760dp-xxhdpi")
class RunBarStatusScreenshotTest {

    private fun shoot(name: String, dark: Boolean = true, font: Float = 1f, from: Int? = null) = drawGolden(filePath = goldenPath(this, name)) {
        InApp(dark, font, from) {
                val ctx = androidx.compose.ui.platform.LocalContext.current
                val seed = listOf(SeedState(null, nodeId = "a"))
                val face = Doing.Counted(3, 8, Doing.Counted.What.FACE, 1 to 2, leftMs = 9_000)
                val download = Doing.Background("Krea 2 Turbo", 0.64f)
                fun of(vararg d: Doing, f: Float? = null) = runStatus(d.toList(), f, ctx)
                TestBar(seed, status = of(Doing.Finished(26_500)), shows = nothing)
                TestBar(seed, status = of(Doing.Failed(Doing.Failed.Why.MEMORY)), shows = nothing)
                TestBar(seed, status = of(Doing.Waiting(45), f = 0.33f), busy = true, shows = everything)
                TestBar(seed, status = of(Doing.Counted(3, 8, leftMs = 40_000), download, f = 0.33f), busy = true, shows = nothing)
                TestBar(seed, status = of(face, f = 0.7f), busy = true, shows = nothing)
                TestBar(seed, status = of(Doing.Stage(ctx.getString(com.abrah.nightmare.R.string.run_cn_pose)), f = 0.12f), busy = true)
                TestBar(seed, status = of(Doing.Loading("MOSS-Image Turbo (8 steps)"), f = 0.06f), busy = true)
                TestBar(seed, status = of(Doing.Finished(26_500, notes = 1)), shows = nothing)
                TestBar(listOf(SeedState("7", nodeId = "a", label = "a"), SeedState(null, nodeId = "b", label = "b")), status = of(Doing.Finished(26_500), download), shows = nothing)
                // ⚠ A download alone leaves the seed its place.
                TestBar(listOf(SeedState("1312268168", nodeId = "a")), RunCards(ModelCatalog.byId("moss_image_4step")!!, "NPU INT8"), status = of(download), shows = nothing)
        }
    }

    /** ⭐ Default's and Advanced's bar while the Chat draws: one line that names it, its clock, Cancel. */
    private fun chatDraws(name: String) = drawGolden(filePath = goldenPath(this, name)) {
        InApp {
            val ctx = androidx.compose.ui.platform.LocalContext.current
            val began = android.os.SystemClock.elapsedRealtime().coerceAtLeast(1)
            val seed = listOf(SeedState("1312268168", nodeId = "a"))
            for (d in listOf(Doing.Loading("MOSS-Image Turbo (8 steps)"), Doing.Counted(3, 8, leftMs = 40_000), Doing.Stage(ctx.getString(com.abrah.nightmare.R.string.run_cn_pose)))) for (graph in listOf(false, true))
                TestBar(seed, status = runStatus(listOf(d), 0.33f, ctx)!!.by(ctx.getString(com.abrah.nightmare.R.string.agent_title)), startedAtMs = began, busy = true, graph = graph, shows = nothing, others = true)
        }
    }

    @Test fun theChatDrawsAt384() = chatDraws("run-bar-chat-draws-w384")

    @Test @Config(qualifiers = "w320dp-h760dp-xxhdpi") fun theChatDrawsAt320() = chatDraws("run-bar-chat-draws-w320")

    @Test @Config(qualifiers = "ru-w320dp-h760dp-xxhdpi") fun theChatDrawsInRussian() = chatDraws("run-bar-chat-draws-ru-w320")

    @Test fun at384() = shoot("run-bar-status-w384")

    @Test @Config(qualifiers = "ru-w384dp-h760dp-xxhdpi") fun inRussian() = shoot("run-bar-status-ru")

    @Test @Config(qualifiers = "w320dp-h760dp-xxhdpi") fun at320() = shoot("run-bar-status-w320")

    @Test @Config(qualifiers = "w832dp-h479dp-land-xhdpi") fun sideways() = shoot("run-bar-status-land", from = 0)

    @Test @Config(qualifiers = "w832dp-h479dp-land-xhdpi") fun sidewaysTheRest() = shoot("run-bar-status-land-2", from = 100_000)

    @Test @Config(qualifiers = "w320dp-h1500dp-xxhdpi") fun at320InLargeLetters() = shoot("run-bar-status-w320-font200", font = 2f)

    @Test fun inLight() = shoot("run-bar-status-light", dark = false)

    /** ⭐ TG-098: the run's own time beside what goes on, at 9.9 s and at 1 min 23 s, loading too. Where it is narrow the time left goes. */
    private fun clock(name: String, font: Float = 1f) {
        org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMinutes(3))
        val now = android.os.SystemClock.elapsedRealtime()
        drawGolden(filePath = goldenPath(this, name)) {
            InApp(font = font) {
                val ctx = androidx.compose.ui.platform.LocalContext.current
                val seed = listOf(SeedState(null, nodeId = "a"))
                fun of(d: Doing, f: Float) = runStatus(listOf(d), f, ctx)
                TestBar(seed, status = of(Doing.Loading("MOSS-Image Turbo (8 steps)"), 0.06f), startedAtMs = now - 9_900, busy = true, shows = nothing)
                TestBar(seed, status = of(Doing.Counted(3, 8, leftMs = 40_000), 0.33f), startedAtMs = now - 83_000, busy = true, shows = nothing)
                TestBar(seed, status = of(Doing.Counted(3, 8, Doing.Counted.What.FACE, 1 to 2, leftMs = 9_000), 0.7f), startedAtMs = now - 83_000, busy = true, shows = everything)
                TestBar(seed, status = of(Doing.Stage(ctx.getString(com.abrah.nightmare.R.string.run_decoding)), 0.97f), startedAtMs = now - 83_000, busy = true, shows = nothing)
                TestBar(seed, status = of(Doing.Finished(83_000), 1f), startedAtMs = now - 83_000, shows = nothing)
            }
        }
    }

    /** ⭐ A failed run: the red box with its ✕ alone, one share, the bar's. */
    private fun failed(name: String, font: Float = 1f) = drawGolden(filePath = goldenPath(this, name)) {
        InApp(font = font) {
            val ctx = androidx.compose.ui.platform.LocalContext.current
            TestBar(
                listOf(SeedState(null, nodeId = "a")), status = runStatus(listOf(Doing.Failed(Doing.Failed.Why.MEMORY)), null, ctx),
                error = "generate: the engine stopped, the phone was short of memory. Close other apps and press Run again", shows = nothing,
            )
        }
    }

    /** ⭐ A Cancel in a decode: its sentence stays on one line in each of the five languages. */
    @Test @Config(qualifiers = "w360dp-h860dp-xxhdpi") fun cancelledInTheDecode() = drawGolden(filePath = goldenPath(this, "run-bar-cancelled-decoding-w360")) {
        InApp {
            val ctx = androidx.compose.ui.platform.LocalContext.current
            listOf("en", "ru", "zh", "ja", "ko").forEach { tag ->
                val of = android.content.res.Configuration(ctx.resources.configuration).apply { setLocale(java.util.Locale.forLanguageTag(tag)) }
                TestBar(
                    listOf(SeedState(null, nodeId = "a")), status = runStatus(listOf(Doing.Finished(9_000, cancelled = true)), null, ctx),
                    error = ctx.createConfigurationContext(of).getString(com.abrah.nightmare.R.string.run_cancelled_decoding), shows = nothing,
                )
            }
        }
    }

    @Test fun failedAt384() = failed("run-bar-failed-w384")
    @Test @Config(qualifiers = "ru-w320dp-h860dp-xxhdpi") fun failedInRussian() = failed("run-bar-failed-ru-w320", 1.3f)

    @Test fun clockAt384() = clock("run-bar-clock-w384")
    @Test @Config(qualifiers = "w320dp-h760dp-xxhdpi") fun clockAt320() = clock("run-bar-clock-w320")
    @Test @Config(qualifiers = "ru-w320dp-h860dp-xxhdpi") fun clockInRussian() = clock("run-bar-clock-ru-w320")
    @Test @Config(qualifiers = "ja-w320dp-h860dp-xxhdpi") fun clockInJapanese() = clock("run-bar-clock-ja-w320")
    @Test @Config(qualifiers = "w320dp-h1500dp-xxhdpi") fun clockInLargeLetters() = clock("run-bar-clock-w320-font200", 2f)

    /** ⭐ "Finish now" beside Cancel; under it where both words do not fit. */
    private fun finishing(name: String, font: Float) {
        com.abrah.nightmare.FinishNow.frame(offered = true)
        try {
            drawGolden(filePath = goldenPath(this, name)) {
                InApp(font = font) {
                    val ctx = androidx.compose.ui.platform.LocalContext.current
                    TestBar(listOf(SeedState(null, nodeId = "a")), status = runStatus(listOf(Doing.Counted(3, 8, leftMs = 40_000)), 0.33f, ctx), busy = true, shows = nothing)
                }
            }
        } finally { com.abrah.nightmare.FinishNow.reset() }
    }

    @Test @Config(qualifiers = "ru-w320dp-h760dp-xxhdpi") fun finishNowInLargeRussian() = finishing("run-bar-finish-ru-w320-font200", 2f)

    @Test fun finishNow() = finishing("run-bar-finish-w384", 1f)
}

/** ⭐ What the bar's card and its seeds open. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class RunBarCardsTest {

    @get:Rule(order = com.abrah.nightmare.FastIdle.OUTER) val fastIdle = com.abrah.nightmare.FastIdle()
    @get:Rule val rule = createComposeRule()

    @Test
    fun eachCardOpensItsPopup() {
        var picked: RunOn? = null
        val moss = ModelCatalog.byId("moss_image_4step")!!
        rule.setContent {
            NightmareTheme {
                RunBarCards(RunCards(moss, "NPU INT8", onRunOn = { _, on -> picked = on }))
            }
        }
        rule.onNodeWithText("NPU INT8").performClick()
        rule.onNodeWithText("Run ${moss.label} on").assertIsDisplayed()
        rule.onNodeWithText("CPU").performClick()
        assertEquals(RunOn.CPU, picked)
        rule.onNodeWithText("Run ${moss.label} on").assertDoesNotExist()
    }

    /** ⭐ TG-098: the clock is there from the start to the end of a run, nothing moves while it grows, and the count stays where it is narrow. */
    @Test @Config(qualifiers = "w320dp-h760dp-xxhdpi")
    fun theBarHasTheRunsTime() {
        org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMinutes(3))
        val now = android.os.SystemClock.elapsedRealtime()
        var began by androidx.compose.runtime.mutableLongStateOf(now - 9_900)
        var busy by androidx.compose.runtime.mutableStateOf(true)
        var told by androidx.compose.runtime.mutableStateOf(RunStatus(RunStatus.Kind.COUNTED, "Step 3/8 · 33% · about 40 s left", "3/8 · 33%", 0.33f))
        rule.setContent { NightmareTheme { TestBar(listOf(SeedState(null, nodeId = "a")), busy = busy, status = told, startedAtMs = began) } }
        val short = rule.onNodeWithText("9.9s", useUnmergedTree = true).getBoundsInRoot()
        val count = rule.onNodeWithText("3/8", substring = true, useUnmergedTree = true).getBoundsInRoot()
        rule.runOnIdle { began = now - 83_000 }
        val long = rule.onNodeWithText("1m23s", useUnmergedTree = true).getBoundsInRoot()
        assertEquals(short.left.value to short.right.value, long.left.value to long.right.value)
        assertEquals(count, rule.onNodeWithText("3/8", substring = true, useUnmergedTree = true).getBoundsInRoot())
        rule.runOnIdle { told = RunStatus(RunStatus.Kind.LOADING, "Loading the model", "Loading", 0.02f) }
        rule.onNodeWithText("1m23s", useUnmergedTree = true).assertIsDisplayed()
        rule.runOnIdle { told = RunStatus(RunStatus.Kind.FINISHED, "Done in 1 min 23 s", "Done"); busy = false }
        rule.onNodeWithText("1m23s", useUnmergedTree = true).assertDoesNotExist()
    }

    /** ⚠ As on the Models page, no Run on change while the app works. */
    @Test
    fun theModeCannotBeChangedMidRun() {
        val moss = ModelCatalog.byId("moss_image_4step")!!
        rule.setContent { NightmareTheme { RunBarCards(RunCards(moss, "NPU INT8", canChoose = false)) } }
        rule.onNodeWithText("NPU INT8").performClick()
        rule.onNodeWithText("Run ${moss.label} on").assertDoesNotExist()
    }

    private val seeds = listOf(SeedState(null, nodeId = "a", label = "a"), SeedState("7", nodeId = "b", label = "b"))

    /** ⭐ Several seeds are one button on the bar; each has its own lock in the list it opens. */
    @Test
    fun severalSeedsAreAList() {
        var toggled = ""
        rule.setContent { NightmareTheme { TestBar(seeds, onToggleSeed = { toggled = it.nodeId }) } }
        rule.onNodeWithText("b · seed: 7").assertDoesNotExist()
        rule.onNodeWithText("Seeds").performClick()
        rule.onNodeWithText("b · seed: 7").assertIsDisplayed()
        rule.onNodeWithContentDescription("Release the seed", substring = true).performClick()
        assertEquals("b", toggled)
    }

    /** ⭐ The status takes the seed's place while a run goes; its end stays until it is tapped (or the flow is changed: [com.abrah.nightmare.RunStatusLeavesTest]). */
    @Test
    fun theStatusGivesTheSeedBack() {
        var toggled = ""
        val status = androidx.compose.runtime.mutableStateOf<RunStatus?>(RunStatus(RunStatus.Kind.COUNTED, "Step 3/8", "3/8", 0.3f))
        val busy = androidx.compose.runtime.mutableStateOf(true)
        rule.setContent { NightmareTheme { TestBar(listOf(SeedState("7", nodeId = "a")), busy = busy.value, status = status.value, onCloseStatus = { status.value = null }, onToggleSeed = { toggled = it.nodeId }) } }
        rule.onNodeWithText("Step 3/8").assertIsDisplayed()
        rule.onNodeWithText("seed: 7").assertDoesNotExist()
        status.value = RunStatus(RunStatus.Kind.FINISHED, "Done in 26.5 s", "Done in 26.5 s")
        busy.value = false
        rule.onNodeWithText("Done in 26.5 s").assertIsDisplayed()
        // ⭐ The seed is kept with ONE tap at that moment, as before.
        rule.onNodeWithContentDescription("Release the seed", substring = true).performClick()
        assertEquals("a", toggled)
        rule.onNodeWithText("Done in 26.5 s").performClick()
        rule.onNodeWithText("seed: 7").assertIsDisplayed()
        status.value = RunStatus(RunStatus.Kind.BACKGROUND, "Downloading X", "X", 0.5f)
        rule.onNodeWithText("seed: 7").assertIsDisplayed()
        rule.onNodeWithText("↓ 50%").assertIsDisplayed()
    }

    /** ⭐ Right after a run both seeds can be locked in one go: the first lock takes "Done" away, and the list stays open. */
    @Test
    fun theSeedsListOutlivesDone() {
        val status = androidx.compose.runtime.mutableStateOf<RunStatus?>(RunStatus(RunStatus.Kind.FINISHED, "Done in 26.5 s", "Done in 26.5 s"))
        val now = androidx.compose.runtime.mutableStateOf(listOf(SeedState(null, nodeId = "a", label = "a"), SeedState(null, nodeId = "b", label = "b")))
        rule.setContent { InApp { TestBar(now.value, status = status.value, onToggleSeed = { t -> status.value = null; now.value = now.value.map { if (it.nodeId == t.nodeId) it.copy(value = "7") else it } }) } }
        rule.onNodeWithContentDescription("locked", substring = true).performClick()
        rule.onAllNodesWithContentDescription("Lock the last seed", substring = true)[0].performClick()
        rule.onNodeWithText("a · seed: 7").assertIsDisplayed()
        rule.onNodeWithContentDescription("Lock the last seed", substring = true).performClick()
        rule.onNodeWithText("b · seed: 7").assertIsDisplayed()
    }

    /** ⭐ The popup stays open when a run ends under it. */
    @Test
    fun thePopupOutlivesARun() {
        val busy = androidx.compose.runtime.mutableStateOf(true)
        rule.setContent { InApp { TestBar(seeds, busy = busy.value, shows = nothing, status = if (busy.value) RunStatus(RunStatus.Kind.COUNTED, "Step 3/8", "3/8", 0.3f) else RunStatus(RunStatus.Kind.FINISHED, "Done in 26.5 s", "Done in 26.5 s")) } }
        rule.onNodeWithContentDescription("Choose what this bar shows").performClick()
        busy.value = false
        rule.onNodeWithText("Done in 26.5 s").assertExists()
        rule.onNodeWithText("Free RAM").assertIsDisplayed()
    }

    /** ⭐ (the user, 2026-12-31) "Run bar" was no name for it. */
    @Test
    fun thePopupIsTheBottomBars() {
        rule.setContent { InApp { TestBar(seeds, shows = nothing) } }
        rule.onNodeWithContentDescription("Choose what this bar shows").performClick()
        rule.onNodeWithText("Bottom bar").assertIsDisplayed()
        rule.onNodeWithText("Select what to show on the bottom bar").assertIsDisplayed()
    }

    private val KINDS = com.abrah.nightmare.MossModes.run { mapOf(FOUR to com.abrah.nightmare.MossModes.Kind.FOUR, SIX to com.abrah.nightmare.MossModes.Kind.SIX, FULL to com.abrah.nightmare.MossModes.Kind.FULL, FAST to com.abrah.nightmare.MossModes.Kind.FAST) }

    /** ⭐ Beside a model's modes and a locked seed Run keeps its room, whichever words the mode's card takes. */
    private fun runKeepsItsRoom() {
        val spec = ModelCatalog.byId("moss_image_4step")!!
        val modes = com.abrah.nightmare.MossModes.all(spec)
        val shown = androidx.compose.runtime.mutableStateOf(modes.first())
        rule.setContent {
            val named = com.abrah.nightmare.ui.stepModes(modes.map { com.abrah.nightmare.MossModes.State(it.id, KINDS.getValue(it.id), 0L, null, false) })
            InApp { TestBar(listOf(SeedState("1312268168", nodeId = "a")), RunCards(shown.value, "NPU INT8", modes = named, modesOf = "MOSS-Image SFT"), shows = nothing) }
        }
        val run = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().getString(com.abrah.nightmare.R.string.run)
        assertEquals("the control: every mode", 4, modes.size)
        for (m in modes) {
            shown.value = m
            rule.waitForIdle()
            val w = rule.onNodeWithText(run).getBoundsInRoot().let { it.right - it.left }
            org.junit.Assert.assertTrue("${m.id}: Run is $w wide", w >= 87.dp)
        }
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE) fun runKeepsItsRoomAt411() = runKeepsItsRoom()
    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE) @Config(qualifiers = "w384dp-h832dp-xxhdpi") fun runKeepsItsRoomAt384() = runKeepsItsRoom()
    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE) @Config(qualifiers = "ru-w411dp-h891dp-xxhdpi") fun runKeepsItsRoomAt411InRussian() = runKeepsItsRoom()
    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE) @Config(qualifiers = "ru-w384dp-h832dp-xxhdpi") fun runKeepsItsRoomAt384InRussian() = runKeepsItsRoom()

    /** ⭐ What does not fit goes up, the first named first; and all of it where nothing helps. */
    @Test
    fun theFewestPartsGoUp() {
        val all = listOf("download", "card", "choose")
        assertEquals(emptySet<String>(), movedUp(all) { true })
        assertEquals(setOf("download"), movedUp(all) { it.size <= 2 })
        assertEquals(all.toSet(), movedUp(all) { false })
    }

    /** ⭐ (the user, 2026-12-30: "Default bottom bar to everything off") Nothing is read for the bar until a switch in its popup is on. */
    @Test
    fun theBarShowsWhatIsChosen() {
        var asked = 0
        val on = androidx.compose.runtime.mutableStateOf(setOf<String>())
        rule.setContent {
            InApp {
                TestBar(seeds, shows = BarShows(
                    ram = com.abrah.nightmare.Prefs.KEY_BAR_RAM in on.value, battery = com.abrah.nightmare.Prefs.KEY_BAR_BATTERY in on.value,
                    chips = com.abrah.nightmare.Prefs.KEY_CHIP_TEMPS in on.value, chipsOffered = { true },
                    onSet = { k, v -> on.value = if (v) on.value + k else on.value - k }, load = { asked++; load },
                ))
            }
        }
        rule.onNodeWithText("RAM", substring = true).assertDoesNotExist()
        assertEquals(0, asked)
        rule.onNodeWithContentDescription("Choose what this bar shows").performClick()
        rule.onNodeWithText("Free RAM").performClick()
        rule.onNodeWithText("Battery temperature").performClick()
        rule.onNodeWithText("Chip temperatures").performClick()
        rule.onNodeWithText("OK").performClick()
        assertEquals(setOf("bar_ram", "bar_battery", "chip_temps"), on.value)
        val line = rule.onNodeWithText("RAM", substring = true).fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.Text].joinToString("").replace('\u00A0', ' ')
        assertEquals("RAM 5.1 / 11.4 GB free · Battery 35°C · CPU 52° GPU 48° NPU 50°", line)
    }

    /** ⭐ Everything on the row is whole on the narrowest phone in the largest letters, and Run is still a button. */
    // ⚠ NATIVE, here and at runKeepsItsRoom: without it every letter is one pixel wide, and nothing is ever too narrow.
    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE) @Config(qualifiers = "w320dp-h1500dp-xxhdpi")
    fun nothingIsCutInLargeLetters() {
        val done = RunStatus(RunStatus.Kind.FINISHED, "Done in 26.5 s", "Done in 26.5 s")
        rule.setContent {
            InApp(font = 2f) {
                TestBar(listOf(SeedState("1312268168", nodeId = "a")), RunCards(ModelCatalog.byId("moss_image_4step")!!, "NPU INT8"), shows = nothing)
                TestBar(listOf(SeedState(null, nodeId = "a")), status = done, shows = nothing)
            }
        }
        // ⚠ "Done in 26.5 s" is spoken by its own semantics, so its letters cannot be asked: its box holds the two lines, and the picture shows them.
        rule.onNodeWithText("Done in 26.5 s").getBoundsInRoot().let { org.junit.Assert.assertTrue("Done has $it", it.right - it.left >= 90.dp && it.bottom - it.top >= 60.dp) }
        for (t in listOf("1312268168", "NPU INT8", "Log")) {
            val out = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
            rule.onNodeWithText(t, useUnmergedTree = true).assertIsDisplayed().fetchSemanticsNode().config.getOrNull(androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult)?.action?.invoke(out)
            assertEquals("$t was not measured", 1, out.size)
            // ⚠ Not [TextLayoutResult.hasVisualOverflow]: it is true wherever a text is narrower than the room it was offered, as the seed is.
            val o = out.single()
            assertEquals("$t is cut at its end", t.length, o.getLineEnd(o.lineCount - 1))
            org.junit.Assert.assertFalse("$t is cut below, or ends in …", o.didOverflowHeight || (0 until o.lineCount).any { o.isLineEllipsized(it) })
            for (l in 0 until o.lineCount) org.junit.Assert.assertTrue("$t is cut at its side: line $l in ${o.size}", o.getLineRight(l) - o.getLineLeft(l) <= o.size.width + 1f)
        }
        for (i in 0..1) rule.onAllNodesWithText("Run")[i].getBoundsInRoot().let { org.junit.Assert.assertTrue("Run is ${it.right - it.left}", it.right - it.left >= 60.dp) }
    }

    private fun barHeight(shows: BarShows? = nothing): Float {
        rule.setContent { NightmareTheme { androidx.compose.foundation.layout.Box(Modifier.testTag("bar")) { TestBar(listOf(seeds[1].copy(label = null)), RunCards(ModelCatalog.byId("moss_image_4step")!!, "NPU INT8"), shows = shows) } } }
        return rule.onNodeWithTag("bar").getBoundsInRoot().let { it.bottom - it.top }.value
    }

    /** ⭐ (the user, 2026-12-30: "make bottom bar shorter") Run with 8dp over and under it upright, 4 sideways, and never less than 12 to the edge. */
    @Test @Config(qualifiers = "w384dp-h832dp-xxhdpi")
    fun theBarIsFlatUpright() = assertEquals(56f + 4f, barHeight(), 0.5f)

    @Test @Config(qualifiers = "w832dp-h384dp-land-xxhdpi")
    fun theBarIsFlatterSideways() = assertEquals(48f + 8f, barHeight(), 0.5f)

    /** ⭐ One line more, and only once something is chosen. */
    @Test @Config(qualifiers = "w384dp-h832dp-xxhdpi")
    fun theReadoutIsALineOfItsOwn() = org.junit.Assert.assertTrue(barHeight(BarShows(ram = true, load = { load })) in 74f..86f)

    @OptIn(com.github.takahirom.roborazzi.ExperimentalRoborazziApi::class)
    @Test @Config(qualifiers = "w384dp-h500dp-xxhdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun thePopup() {
        rule.setContent { InApp { TestBar(listOf(SeedState(null, nodeId = "a")), shows = BarShows(chipsOffered = { true })) } }
        rule.onNodeWithContentDescription("Choose what this bar shows").performClick()
        rule.waitForIdle()
        com.github.takahirom.roborazzi.captureScreenRoboImage(goldenPath(this, "run-bar-choose"))
    }
}
