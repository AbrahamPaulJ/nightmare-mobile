package com.abrah.nightmare.canvas

import android.content.Context
import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.abrah.nightmare.FastIdle
import com.abrah.nightmare.MainView
import com.abrah.nightmare.MediaOutputNode
import com.abrah.nightmare.NODE_TYPES
import com.abrah.nightmare.Prefs
import com.abrah.nightmare.R
import com.abrah.nightmare.goldenPath
import com.abrah.nightmare.ui.DefaultZoom
import com.abrah.nightmare.ui.NightmareTheme
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** ⭐ Upright in two columns: the picture beside its settings with a frame before the first Run, and a Prompt box that fills its column. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w384dp-h832dp-xhdpi")
class ResultBesideTest {
    @get:Rule(order = FastIdle.OUTER)
    val fastIdle = FastIdle()

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private var state by mutableStateOf(CanvasState(defaultWorkflow()))
    private var zoom by mutableStateOf(DefaultZoom.TWO50)
    private var turned by mutableStateOf(false)
    private var log by mutableStateOf<RunLogState?>(null)
    private var status by mutableStateOf<RunStatus?>(null)
    private var shown by mutableStateOf<ImageBitmap?>(null)

    @After fun closeTheFold() = Prefs.setPostOpen(rule.activity, false)

    private fun made(w: Int, h: Int) = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
        android.graphics.Canvas(this).drawPaint(android.graphics.Paint().apply {
            shader = android.graphics.LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), 0xFF2B5876.toInt(), 0xFFE0A458.toInt(), android.graphics.Shader.TileMode.CLAMP)
        })
    }.asImageBitmap()

    /** His flow: Text to image with MOSS-Image, Post-processing open. */
    private fun flow(w: Int, h: Int): Workflow = defaultWorkflow().let { f ->
        f.copy(graph = f.graph.copy(nodes = f.graph.nodes.map { n ->
            if (n.id != "generate") n else n.copy(type = "moss.sample", params = n.params + mapOf("model" to "moss_image_4step", "width" to "$w", "height" to "$h", "aspect" to (aspects[w to h] ?: "custom")))
        }))
    }
    private val aspects = mapOf((1024 to 768) to "4:3", (768 to 1024) to "3:4", (1024 to 1024) to "1:1", (1344 to 768) to "16:9")

    private fun show(flow: Workflow, postOpen: Boolean = true) {
        Prefs.setPostOpen(rule.activity, postOpen)
        state = CanvasState(flow).withView(null)
        FastIdle.opening {
            rule.setContent {
                val phone = androidx.compose.ui.platform.LocalConfiguration.current
                val held = if (!turned) phone else android.content.res.Configuration(phone).apply { screenWidthDp = phone.screenHeightDp; screenHeightDp = phone.screenWidthDp }
                CompositionLocalProvider(androidx.compose.ui.platform.LocalConfiguration provides held) { NightmareTheme(darkTheme = true) {
                    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                        CanvasScreen(
                            state = state, types = NODE_TYPES, status = emptyMap(), busy = log != null, image = null, onGesture = { state = it }, onEdit = { e -> state = e(state) },
                            imageFor = { shown }, onRun = {}, onBack = {}, mainView = MainView.NODES, modelLabel = "MOSS-Image SFT (4-step model)",
                            nodesVertical = true, zoom = zoom, onZoom = { zoom = it }, runLog = log ?: RunLogState(), runStatus = status,
                            runCards = RunCards(com.abrah.nightmare.ModelCatalog.byId("moss_image_4step")!!, "NPU INT8"),
                        )
                    }
                } }
            }
            rule.waitForIdle()
        }
    }

    private fun set(what: () -> Unit) { rule.runOnIdle(what); rule.waitForIdle() }
    private fun out() = state.workflow.graph.nodes.last { it.type == "core.output" }.id
    private fun run() = set { log = RunLogState(startedAtMs = 1L, now = "generate", step = 2 to 5); status = RunStatus(RunStatus.Kind.COUNTED, "Step 2/4 · 49%", "2/4 · 49%", 0.49f) }
    private fun land(w: Int, h: Int) = set { log = null; status = null; shown = made(w, h); state = state.copy(previews = mapOf(out() to ("p" to w.toFloat() / h)), rendered = mapOf(out() to "p")) }
    private fun shoot(name: String) = rule.onRoot().captureRoboImage(goldenPath(this, "beside-$name"))
    private fun text(id: Int) = rule.activity.getString(id)

    private fun all(m: SemanticsMatcher) = rule.onAllNodes(m, useUnmergedTree = true).fetchSemanticsNodes().map { Rect(it.positionInRoot, androidx.compose.ui.geometry.Size(it.size.width.toFloat(), it.size.height.toFloat())) }
    /** ⚠ Placed: without room for it the frame is composed but neither measured nor drawn, and the test tree still lists it. */
    private fun empty() = rule.onAllNodes(hasTestTag("empty-frame"), useUnmergedTree = true).fetchSemanticsNodes().filter { it.layoutInfo.isPlaced }
        .map { Rect(it.positionInRoot, androidx.compose.ui.geometry.Size(it.size.width.toFloat(), it.size.height.toFloat())) }.singleOrNull()
    private fun running() = all(hasTestTag("run-frame")).single()
    private fun picture() = all(hasContentDescription(text(R.string.inspector_cd_node_image)) and hasClickAction()).single()
    private fun setting() = all(hasText(MediaOutputNode.AUTOSAVE.knobLabel(rule.activity))).last()
    private fun left() = rule.onNode(hasScrollToIndexAction()).fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].maxValue()

    private fun same(what: String, a: Rect, b: Rect) {
        for ((x, y) in listOf(a.left to b.left, a.top to b.top, a.right to b.right, a.bottom to b.bottom)) assertEquals("$what: $a and $b", x, y, 1.5f)
    }

    /** ⭐ The frame, the run and the picture have one place and one size, the settings beside them stay, and nothing scrolls. */
    private fun stays(w: Int, h: Int, vararg pictures: String) {
        show(flow(w, h))
        val frame = empty()!!
        val settings = setting()
        assertEquals("shape", w.toFloat() / h, frame.width / frame.height, 0.03f)
        assertTrue("beside: $frame, $settings", frame.right < settings.left)
        assertTrue("at least 120 dp: $frame", frame.height >= 120 * rule.density.density || frame.width > frame.height * 1.5f)
        assertEquals("nothing to scroll to", 0f, left(), 0f)
        fun shot(state: String) = pictures.filter { it.endsWith(state) }.forEach { shoot(it) }
        shot("before")
        run()
        same("running", frame, running()); same("settings, running", settings, setting())
        shot("running")
        land(w, h)
        assertNull(empty())
        same("picture", frame, picture()); same("settings, picture", settings, setting())
        assertEquals("nothing to scroll to", 0f, left(), 0f)
        shot("picture")
    }

    @Test fun wide43() = stays(1024, 768, "43-before", "43-running", "43-picture")
    @Test fun tall34() = stays(768, 1024, "34-picture")
    @Test fun square() = stays(1024, 1024)
    @Test fun wide169() = stays(1344, 768)

    /** ⭐ Every step of the two columns, before a Run; where too little height is left there is no frame, and the page is as it was. */
    @Test
    fun everyStep() {
        show(flow(1024, 768))
        for (z in DefaultZoom.entries) {
            set { zoom = z }
            val f = empty()
            if (!z.columns || z == DefaultZoom.TWO80) assertNull("$z", f)
            if (f != null) assertTrue("$z: $f", f.right < setting().left) else if (z.columns) assertTrue("$z", setting().left < 60 * rule.density.density)
        }
    }

    /** What is drawn in the run's frame to say how far it is. */
    private fun drawn() = rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo) and androidx.compose.ui.test.hasAnyAncestor(hasTestTag("run-frame")), useUnmergedTree = true)
        .fetchSemanticsNodes().map { it.config[SemanticsProperties.ProgressBarRangeInfo].current }

    /** Kandinsky at 23 of its 27 tiles, as the upscaler tells it: only the status line hears of them. */
    private fun upscaling() = set {
        val teller = StatusTeller({ rule.activity })
        teller.beside(listOf(Doing.Counted(23, 27, label = "Kandinsky 4x", job = Job.UPSCALE)))
        status = teller.now
        log = RunLogState(startedAtMs = 1L, now = "Kandinsky 4x")
    }

    /** ⭐ "the progress bars seem out of sync? Why do we have 2 anyway?" (Abraham, 2026-12-31): 15 % on the picture, 85 % at the bottom. */
    @Test
    fun anUpscaleHasOneNumberAndOneBar() {
        show(flow(1024, 1024))
        upscaling()
        assertEquals("the notice and the bar", 23f / 27, status!!.fraction!!, 1e-4f)
        rule.onNodeWithText("23/27 · 85%", substring = true).assertIsDisplayed()
        assertEquals("the ring in the log", listOf(23f / 27), drawn())
        // A picture in the frame: its line has the name and the clock, and no bar.
        set { shown = made(1024, 1024); state = state.copy(previews = mapOf(out() to ("live_1" to 1f))) }
        assertEquals("on the picture", emptyList<Float>(), drawn())
        assertEquals(1, rule.onAllNodes(hasText("Kandinsky 4x") and androidx.compose.ui.test.hasAnyAncestor(hasTestTag("run-frame")), useUnmergedTree = true).fetchSemanticsNodes().size)
    }

    /** ⭐ …and in words: a count alone, else the bar's own percentage. */
    @Test
    fun aRunsTextHasNoPercentageOfItsOwn() {
        show(flow(1024, 1024))
        run()
        val frame = { words: String -> rule.onAllNodes(hasText(words, substring = true) and androidx.compose.ui.test.hasAnyAncestor(hasTestTag("run-frame")), useUnmergedTree = true).fetchSemanticsNodes().size }
        assertEquals("the bar's", 1, frame("49%"))
        set { log = log!!.copy(askedSteps = 4) }
        assertEquals("the count", 1, frame("2/4"))
        assertEquals("alone", 0, frame("%"))
    }

    /** ⭐ …and Chat, which has no bar at the bottom, keeps its ring, at the same number. */
    @Test
    fun theChatsFrameSaysTheSameNumber() {
        rule.setContent {
            NightmareTheme(darkTheme = true) {
                com.abrah.nightmare.ui.AgentScreen(
                    com.abrah.nightmare.ui.AgentUi(
                        emptyList(), true, com.abrah.nightmare.agent.AgentConfig(com.abrah.nightmare.agent.Provider.OPENROUTER, "https://example.com", "a-model", hasKey = true),
                        null, emptyMap(), false, null, log,
                    ),
                    com.abrah.nightmare.ui.AgentActions(),
                    frames = ChatFrames({}, log?.let { run -> { CompositionLocalProvider(LocalRunShare provides status.share()) { ChatRun(state, NODE_TYPES, run) { null } } } }),
                )
            }
        }
        upscaling()
        assertEquals(listOf(23f / 27), drawn())
        // ⚠ A download is no run: its share is not the ring's.
        set { status = RunStatus(RunStatus.Kind.BACKGROUND, "Downloading Krea · 64%", "↓ 64%", 0.64f) }
        assertEquals(listOf(0f), drawn())
    }

    @Test fun nothingToPress() {
        show(flow(1024, 768))
        rule.onNodeWithText("1024 x 768").assertIsDisplayed().assertHasNoClickAction()
    }

    /** The size in the empty frame: every word drawn, in three lines at most, inside the frame and in its middle both ways. */
    private fun sizeIsWhole(w: Int, h: Int, what: String) {
        val n = rule.onAllNodesWithText("$w x $h", useUnmergedTree = true).fetchSemanticsNodes().single { it.layoutInfo.isPlaced }
        val read = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
        n.config[androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult].action!!.invoke(read)
        val t = read.single()
        val lines = (0 until t.lineCount).map { t.layoutInput.text.text.substring(t.getLineStart(it), t.getLineEnd(it)).trim() }
        // ⭐ As it is drawn: what the letters' pixels take of the frame, without its edge and its round corners.
        val frames = rule.onAllNodes(hasTestTag("empty-frame"), useUnmergedTree = true)
        val b = frames[frames.fetchSemanticsNodes().indexOfFirst { it.layoutInfo.isPlaced }].captureToImage().asAndroidBitmap()
        val ground = b.getPixel(b.width / 2, 4)
        val (edge, corner) = 4 to 26
        var (left, right) = b.width to -1
        var (top, bottom) = b.height to -1
        for (y in edge until b.height - edge) for (x in edge until b.width - edge) {
            if ((x < corner || x >= b.width - corner) && (y < corner || y >= b.height - corner) || b.getPixel(x, y) == ground) continue
            left = minOf(left, x); right = maxOf(right, x); top = minOf(top, y); bottom = maxOf(bottom, y)
        }
        val told = "$what: $lines at $left..$right, $top..$bottom of ${b.width} x ${b.height}"
        assertTrue(told, lines.size <= 3 && lines.joinToString(" ") == "$w x $h" && lines.none { it == "x $h" })
        assertTrue(told, right > left && left > edge && right < b.width - edge - 1)
        assertEquals(told, b.width / 2f, (left + right) / 2f, 4f)
        assertEquals(told, b.height / 2f, (top + bottom) / 2f, 6f)
    }

    /** ⭐ Abraham, 1.6.501: at 512x2048 the frame said "512 x". The size is whole at every step that draws the frame. */
    @Test fun theSizeIsWholeAtEveryShape() {
        show(flow(1024, 768))
        for ((w, h) in listOf(512 to 2048, 2048 to 512, 2048 to 2048)) {
            // ⚠ A step with no room for a frame has none ([NodePagePolicy]): on this phone the largest ones.
            val seen = DefaultZoom.entries.filter { it.columns }.filter { z ->
                set { zoom = z; state = CanvasState(flow(w, h)).withView(null) }
                (empty() != null).also { if (it) sizeIsWhole(w, h, "$z") }
            }
            assertTrue("$w x $h", seen.isNotEmpty())
            set { zoom = seen.first() }
            if (w != h) shoot("size-${w}x$h")
        }
    }

    /** ⭐ …and in a frame of any width, clips' sizes too, with the phone's own letters and the largest. */
    @Test fun theSizeIsWholeInAnyFrame() {
        var size by mutableStateOf(512 to 2048)
        var wide by mutableStateOf(200)
        var font by mutableStateOf(1f)
        val place = ResultPlace(PageRoom())
        rule.setContent {
            val own = androidx.compose.ui.platform.LocalDensity.current
            CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(own.density, font)) {
                NightmareTheme(darkTheme = true) { Box(Modifier.width(wide.dp).height(160.dp)) { EmptyFrame(ResultSpot(place, size)) } }
            }
        }
        for (s in listOf(512 to 2048, 2048 to 512, 832 to 480, 480 to 832, 1280 to 704, 512 to 320)) for (f in listOf(1f, 2f)) for (dp in listOf(300, 200, 160)) {
            set { size = s; font = f; wide = dp }
            sizeIsWhole(s.first, s.second, "font $f, $dp dp")
        }
    }

    /** ⭐ Width and Height change the frame at once. */
    @Test fun theShapeFollows() {
        show(flow(1024, 768))
        val wide = empty()!!
        set { state = CanvasState(flow(768, 1024)).withView(null) }
        val tall = empty()!!
        assertTrue("$wide, $tall", wide.width > wide.height && tall.height > tall.width)
        rule.onNodeWithText("768 x 1024").assertIsDisplayed()
    }

    /**
     * ⭐ Heights are told from one part to another while the page is measured: it must come to rest, or a phone draws for ever. After each
     * change a few passes, and then none in 60 frames.
     */
    @Test
    fun thePageComesToRest() {
        show(flow(1024, 768))
        rule.mainClock.autoAdvance = false
        val wrong = mutableListOf<String>()
        // ⚠ The clock alone draws nothing: the view is measured when the main thread is idle.
        fun frames(n: Int) = repeat(n) { rule.mainClock.advanceTimeByFrame(); rule.waitForIdle() }
        fun rests(what: String, change: () -> Unit) {
            rule.runOnUiThread(change)
            NodePagePolicy.passes = 0
            frames(30)
            val some = NodePagePolicy.passes
            frames(60)
            val late = NodePagePolicy.passes - some
            println("comes to rest, $what: $some passes, then $late")
            if (some !in 1..240 || late != 0) wrong += "$what: $some passes, then $late"
        }
        for (z in listOf(DefaultZoom.TWO60, DefaultZoom.TWO70, DefaultZoom.TWO80, DefaultZoom.P80, DefaultZoom.TWO50)) rests("$z") { zoom = z }
        val fold = rule.onNodeWithText(text(R.string.post_processing))
        rests("closed") { fold.fetchSemanticsNode().let { n -> generateSequence(n) { it.parent }.firstNotNullOf { it.config.getOrNull(androidx.compose.ui.semantics.SemanticsActions.OnClick) }.action!!() } }
        rests("open") { fold.fetchSemanticsNode().let { n -> generateSequence(n) { it.parent }.firstNotNullOf { it.config.getOrNull(androidx.compose.ui.semantics.SemanticsActions.OnClick) }.action!!() } }
        rests("size") { state = CanvasState(flow(768, 1024)).withView(null) }
        assertTrue("$wrong", wrong.isEmpty())
    }

    /** ⚠ Room for the picture, then too little, and room again: the title was measured twice on that step, and the app died. */
    @Test
    fun fromRoomToTooLittleAndBack() {
        show(flow(1024, 768))
        val frame = empty()!!
        fun there(what: String) = same(what, frame, if (shown == null) empty()!! else picture())
        for (round in 1..2) {
            for (z in listOf(DefaultZoom.TWO80, DefaultZoom.P80, DefaultZoom.NORMAL, DefaultZoom.TWO70)) { set { zoom = z }; set { zoom = DefaultZoom.TWO50 }; there("$z") }
            val fold = { rule.onNodeWithText(text(R.string.post_processing)).performTouchInput { click() }; rule.waitForIdle() }
            fold(); there("closed"); fold(); there("open")
            keyboard(300); keyboard(0); there("typed")
            set { turned = true }; set { turned = false }; there("turned")
            if (round == 1) land(1024, 768)
        }
    }

    /** ⭐ Several outputs: each has a frame of the same size, also with the columns scrolled off the screen, and back. */
    @Test
    fun severalOutputs() {
        val one = flow(1024, 768)
        val last = one.graph.nodes.last { it.type == "core.output" }
        show(one.copy(graph = one.graph.copy(nodes = one.graph.nodes + (2..5).map { last.copy(id = "output$it") })))
        fun frames() = all(hasTestTag("empty-frame"))
        val first = frames().first()
        fun sameSize(what: String) = frames().also { assertTrue(what, it.isNotEmpty()) }.forEach { assertEquals("$what: $it", first.size.toString(), it.size.toString()) }
        sameSize("at the top")
        val list = rule.onNode(hasScrollToIndexAction())
        list.performScrollToIndex(5); rule.waitForIdle()
        assertTrue("the columns are off the screen", rule.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isEmpty())
        sameSize("scrolled down")
        list.performScrollToIndex(0); rule.waitForIdle()
        same("back at the top", first, frames().first())
        sameSize("back at the top")
    }

    /** ⭐ A song has no size, so no frame stands for it. */
    @Test fun aSongHasNoFrame() {
        show(musicWorkflow())
        assertNull(empty())
    }

    // ---- the Prompt box

    private fun prompt() = rule.onNode(hasSetTextAction() and hasText(state.workflow.graph.byId["prompt"]!!.params["prompt"]!!.take(12), substring = true))
    private fun box() = prompt().fetchSemanticsNode().let { Rect(it.positionInRoot, androidx.compose.ui.geometry.Size(it.size.width.toFloat(), it.size.height.toFloat())) }

    /** ⭐ It fills its column down to the end of the other one, and stays so while a person types. */
    @Test
    fun theBoxFillsItsColumn() {
        show(flow(1024, 768))
        val d = rule.density.density
        val before = box()
        val reset = all(hasText(text(R.string.inspector_reset_defaults))).last()
        assertTrue("$before", before.height > 150 * d)
        val ends = all(hasSetTextAction()).maxOf { it.bottom }
        assertEquals("both columns end together", reset.bottom, ends, 16 * d)
        // ⚠ Low in the box, far under its text: all of it can be typed in.
        prompt().performTouchInput { click(Offset(width / 2f, height * 0.9f)) }
        prompt().assertIsFocused()
        same("focused, no keyboard", before, box())
        keyboard(300)
        prompt().assertIsFocused().assertIsDisplayed()
        assertEquals("typing", before.size, box().size)
        keyboard(0)
        same("after typing", before, box())
    }

    /** ⭐ A prompt longer than the room scrolls inside; one that fits has no line limit there. */
    @Test
    fun aLongPromptStaysInItsRoom() {
        show(flow(1024, 768))
        val before = box()
        set { state = state.setParam("prompt", "prompt", state.workflow.graph.byId["prompt"]!!.params["prompt"] + ", soft light, photograph, a long line of words".repeat(20)) }
        same("the box", before, box())
    }

    @Test fun video() { show(imageToVideoWorkflow()); shoot("video-before") }
    @Test @Config(qualifiers = "w360dp-h740dp-xhdpi") fun w360() { show(flow(1024, 768)); val f = empty()!!; land(1024, 768); same("picture", f, picture()) }
    @Test @Config(qualifiers = "w320dp-h640dp-xhdpi") fun w320() { show(flow(1024, 768)); assertNull(empty()) }
    @Test @Config(qualifiers = "ru-w384dp-h832dp-xhdpi") fun russian() { show(flow(1024, 768)); val f = empty()!!; land(1024, 768); same("picture", f, picture()) }
    @Test @Config(qualifiers = "ru-w384dp-h832dp-xhdpi", fontScale = 1.3f) fun russianFont13() { show(flow(1024, 768)); land(1024, 768); shoot("ru-font13-picture") }
    @Test @Config(fontScale = 2f) fun font2() { show(flow(1024, 768)); assertNull(empty()) }

    private fun keyboard(dp: Int) {
        rule.runOnUiThread {
            val px = (dp * rule.activity.resources.displayMetrics.density).toInt()
            ViewCompat.dispatchApplyWindowInsets(
                rule.activity.window.decorView,
                WindowInsetsCompat.Builder().setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, px)).build(),
            )
        }
        rule.waitForIdle()
    }

    // ---- what stands under the picture

    @Test fun looksMoveNothing() = looks(512, 384, "looks")
    @Test fun looksMoveNothingWide() = looks(512, 288)
    @Test fun looksMoveNothingTall() = looks(384, 512)

    /** ⭐ The second look, the arrows and an enlargement move neither the picture nor a setting, and the slider rests at the settings' side. */
    private fun looks(w: Int, h: Int, name: String? = null) {
        Prefs.setPostOpen(rule.activity, true)
        val first = made(w, h); val large = made(w * 4, h * 4)
        var nav by mutableStateOf(LooksNav(0, 1, original = first))
        var pic by mutableStateOf(first)
        var with by mutableStateOf<CompareWith?>(null)
        val room = PageRoom().apply { window = 1400; above = 300 }
        val spot = ResultSpot(ResultPlace(room), w to h)
        rule.setContent {
            NightmareTheme(darkTheme = true) {
                CompositionLocalProvider(LocalResultSpot provides spot) {
                    Box(Modifier.width(384.dp).background(MaterialTheme.colorScheme.background)) {
                        NodeInspectorBody(
                            nodeId = "out", node = com.abrah.nightmare.Node("out", "core.output"), type = MediaOutputNode, onSetParam = { _, _, _ -> }, onDelete = {},
                            preview = pic, looks = nav, compareWith = with, seed = "3735928559", onSaveImage = {}, scrolls = false, nodeActions = false,
                        )
                    }
                }
            }
        }
        rule.waitForIdle()
        val p = picture(); val s = setting()
        assertTrue("beside", spot.place.beside && p.right < s.left)
        set { nav = LooksNav(1, 2, original = first); pic = large; with = CompareWith(first, CropRect(0f, 0f, 1f, 1f), choice = true) }
        same("picture", p, picture()); same("setting", s, setting())
        val handle = all(hasContentDescription(text(R.string.compare_handle_cd))).single()
        assertTrue("$p, $handle, $s", handle.left >= p.right && handle.right <= s.left)
        val arrows = listOf(R.string.cd_look_back, R.string.cd_look_forward).map { all(hasContentDescription(text(it))).last() }
        assertTrue("$arrows, $s", arrows.all { it.top >= p.bottom - 8 * rule.density.density && it.left >= 0f && it.right <= s.left })
        name?.let { shoot(it) }
    }
}
