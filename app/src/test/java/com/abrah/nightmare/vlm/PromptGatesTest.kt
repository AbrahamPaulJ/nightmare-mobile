package com.abrah.nightmare.vlm

import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.DescribeMode
import com.abrah.nightmare.HarnessViewModel
import com.abrah.nightmare.ModelCatalog
import com.abrah.nightmare.sparseFile
import java.io.File
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * ⭐ TG-009: the gates of Enhance and Describe on the phone's real folders ([VisionDescriber.canEnhance],
 * [VisionDescriber.canDescribe], [VisionDescriber.missingFor]) and the popup the view model opens from them. An image
 * model's encoder with no engine asks for the engine alone (9 MB), not the shipped 2.8 GB; nothing installed asks for
 * the shipped model.
 */
@RunWith(RobolectricTestRunner::class)
class PromptGatesTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val vd = VisionDescriber
    private fun root() = ModelCatalog.root(app)

    @Before
    @After
    fun clean() {
        root().deleteRecursively()
        VlmEngine.dir(app).deleteRecursively()
        // ⚠ Objects outlive a test under Robolectric: no harness pin from another class.
        vd.sourcePin = null
        SwapNames.stub = null
        vd.devicesOverride = null
        vd.forgetDevices(app)
    }

    /** Krea 2's Qwen3-VL 4B, at its exact size. */
    private fun encoder() = sparseFile(File(root(), "krea2_turbo/llm.gguf"), PromptSources.VL4B.bytes)

    /** Fibo 2.0 Dev's projector for that 4B. */
    private fun projector() = sparseFile(File(root(), "fibo2_dev/llm_vision.gguf"), PromptSources.VL4B_VISION.bytes)

    /** The engine as its install leaves it: every file at its size, and the stamp. */
    private fun engine() {
        val dir = VlmEngine.dir(app).apply { mkdirs() }
        for ((name, bytes) in VlmEngine.FILES) sparseFile(File(dir, name), bytes)
        File(dir, ".vlm-engine").writeText(VlmEngine.URL)
        assertTrue("the engine reads as installed", VlmEngine.isInstalled(app))
    }

    @Test
    fun nothingInstalledAsksForTheShippedModel() {
        assertFalse(vd.canEnhance(app))
        assertFalse(vd.canDescribe(app))
        assertSame(vd, vd.missingFor(app, picture = false))
        assertSame(vd, vd.missingFor(app, picture = true))
        // ⚠ The engine alone is not enough: there is no model to run.
        engine()
        assertFalse(vd.canEnhance(app))
        assertSame(vd, vd.missingFor(app, picture = false))
    }

    @Test
    fun anEncoderWithoutTheEngineAsksForTheEngineAlone() {
        encoder()
        assertFalse(vd.canEnhance(app))
        assertSame(VlmEngineModel, vd.missingFor(app, picture = false))
        assertTrue("a few MB, not the shipped model", VlmEngineModel.bytes < 10_000_000L)
        // No projector: Describe still asks for the shipped model.
        assertSame(vd, vd.missingFor(app, picture = true))
        projector()
        assertSame(VlmEngineModel, vd.missingFor(app, picture = true))
    }

    @Test
    fun withTheEngineTheEncoderEnhancesAndDescribesOnlyWithItsProjector() {
        encoder()
        engine()
        assertTrue(vd.canEnhance(app))
        assertFalse(vd.canDescribe(app))
        projector()
        assertTrue(vd.canDescribe(app))
        val s = vd.source(app, picture = true)!!
        assertEquals(PromptSources.Kind.VL4B, s.kind)
        assertEquals(ModelCatalog.byId("krea2_turbo")!!.label, s.from)
        assertEquals(File(root(), "fibo2_dev/llm_vision.gguf"), s.mmproj)
    }

    /** ⭐ The 8 Gen 2 with only FLUX.2 Klein 9B here: the popup offers its encoder beside the download, and a pick goes on. */
    @Test
    fun onOneSessionThePopupOffersTheBigEncoder() {
        vd.devicesOverride = "HTP0"
        sparseFile(File(root(), "flux2_klein_9b/llm.gguf"), PromptSources.QWEN3_8B.bytes)
        engine()
        val klein = ModelCatalog.byId("flux2_klein_9b")!!.label
        val vm = HarnessViewModel(app)
        try {
            assertFalse("never by itself", vd.canEnhance(app))
            vm.enhancePrompt("none", "prompt", 1) {}
            val m = vm.missingModel as HarnessViewModel.MissingModel.Describe
            assertSame(vd, m.model)
            assertEquals(listOf(app.getString(com.abrah.nightmare.R.string.prompt_model_option, "Qwen3 8B", klein)), m.instead.map { it.label })
            // Describe is offered nothing but the download.
            vm.describePicture("none", DescribeMode.VLM_PROSE) {}
            assertEquals(HarnessViewModel.MissingModel.Describe(vd), vm.missingModel)

            // ⭐ Picked with no engine here: what was asked goes on, to the engine's own few MB.
            VlmEngine.dir(app).deleteRecursively()
            vm.enhancePrompt("none", "prompt", 1) {}
            vm.usePromptModel((vm.missingModel as HarnessViewModel.MissingModel.Describe).instead.single())
            assertEquals(PromptSources.Kind.QWEN3_8B, vd.source(app, picture = false)?.kind)
            assertEquals(HarnessViewModel.MissingModel.Describe(VlmEngineModel, forEnhance = true), vm.missingModel)

            // ⭐ It did not load: remembered ([VisionDescriber]'s pref), said in a sentence, not offered again.
            val marks = app.getSharedPreferences("vlm", 0)
            // ⚠ The mark of 1.6.501 and before was also written for an idle end: it counts no longer, and the model gets a fresh try.
            marks.edit().putString("devices:llm.gguf:${PromptSources.QWEN3_8B.bytes}", "none").commit()
            assertEquals(PromptSources.Kind.QWEN3_8B, vd.source(app, picture = false)?.kind)
            val where = "${VlmEngine.URL.substringAfterLast('/').removeSuffix(".zip")}@${com.abrah.nightmare.DeviceProbe.caps().soc}".replace(' ', '_')
            marks.edit().putString("one_no_step:llm.gguf:${PromptSources.QWEN3_8B.bytes}", "no 1 ${System.currentTimeMillis()} $where").commit()
            vm.promptModelFailed(PromptSources.Kind.QWEN3_8B) {}
            val f = vm.missingModel as HarnessViewModel.MissingModel.Describe
            assertEquals(app.getString(com.abrah.nightmare.R.string.prompt_model_did_not_load, "Qwen3 8B"), f.failed)
            assertSame("the usual download", vd, f.model)
            assertTrue(f.instead.isEmpty())
            assertEquals(null, vd.source(app, picture = false))
        } finally {
            vm.viewModelScope.cancel()
            EnhanceSettings.setModel(app, PromptSources.Kind.SHIPPED)
        }
    }

    /** ⭐ The button's whole way: the scene and its default, the picture to the model, and the words alone where the model reads no picture. */
    @Test
    fun enhanceSendsTheScenesTextAndThePicture() {
        app.getSharedPreferences("vlm", 0).edit().clear().commit()
        encoder(); engine(); projector()
        assertTrue(vd.enhanceSees(app))
        val vm = HarnessViewModel(app)
        val photo = File(app.cacheDir, "enhance-photo.png").apply {
            outputStream().use { android.graphics.Bitmap.createBitmap(12, 8, android.graphics.Bitmap.Config.ARGB_8888).compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        }
        val asks = java.util.concurrent.LinkedBlockingQueue<Pair<VisionPrompts.Ask, Int?>>()
        vd.stub = { ask, p -> asks += ask to p?.width; "a knight in armour" }
        try {
            vm.editCanvas { com.abrah.nightmare.canvas.CanvasState(com.abrah.nightmare.canvas.RECIPES.first { it.id == "inpaint" }.build()) }
            val graph = vm.canvas.workflow.graph
            val prompt = graph.nodes.first { it.type == "core.prompt" }.id
            val kind = PromptEnhance.targetFor(graph, prompt).instructions.kind
            vm.editCanvas { it.setParams(prompt, mapOf("prompt" to "replace her with a knight")) }
            fun ask(picture: String?): Pair<VisionPrompts.Ask, Int?> {
                vm.enhancePrompt(prompt, "prompt", 5, picture) {}
                return asks.poll(20, java.util.concurrent.TimeUnit.SECONDS)!!
            }
            val inpaint = PromptSlot(kind, PromptScene.INPAINT)
            ask(photo.path).let { (a, w) -> assertEquals(12, w); assertTrue(inpaint.builtIn in a.system + a.user) }
            ask(null).let { (a, w) -> assertEquals(null, w); assertFalse(inpaint.builtIn in a.system + a.user); assertTrue(kind.builtIn in a.system + a.user) }
            PromptStore.save(app, inpaint, null, "Mine", "Only the hat.", default = true)
            assertTrue("the person's own, with the picture", ask(photo.path).let { (a, w) -> w == 12 && "Only the hat." in a.system + a.user && "The picture is" !in a.system + a.user })
            File(root(), "fibo2_dev/llm_vision.gguf").delete()
            assertFalse(vd.enhanceSees(app))
            assertEquals("no picture for a model that reads none", null, ask(photo.path).second)
        } finally {
            vd.stub = null
            vm.viewModelScope.cancel()
            app.getSharedPreferences("vlm", 0).edit().clear().commit()
        }
    }

    /** ⭐⭐ (Abraham, 2026-12-31: "Why error but no log share?") Describe, Enhance and the swap each fail with a log, and none has the person's words. */
    @Test
    fun everyFailureOfThePromptModelHasALog() {
        app.getSharedPreferences("vlm", 0).edit().clear().commit()
        encoder(); engine(); projector()
        val vm = HarnessViewModel(app)
        val photo = File(app.cacheDir, "failed-photo.png").apply {
            outputStream().use { android.graphics.Bitmap.createBitmap(12, 8, android.graphics.Bitmap.Config.ARGB_8888).compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        }
        var why: Exception? = PromptModelLog(listOf("prompt model: X")).onto(java.io.IOException("the engine's words"))
        vd.stub = { _, _ -> why?.let { throw it } ?: "a knight in armour" }
        try {
            vm.editCanvas { com.abrah.nightmare.canvas.CanvasState(com.abrah.nightmare.canvas.RECIPES.first { it.id == "inpaint" }.build()) }
            val prompt = vm.canvas.workflow.graph.nodes.first { it.type == "core.prompt" }.id
            vm.editCanvas { it.setParams(prompt, mapOf("prompt" to "replace her with a knight")) }
            fun wait(ask: ((String?) -> Unit) -> Unit): String? {
                var out: String? = null; var came = false
                ask { out = it; came = true }
                repeat(4_000) { if (!came) { org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); Thread.sleep(5) } }
                assertTrue(came)
                return out
            }
            fun way(kind: String, start: ((String?) -> Unit) -> Unit) = kind to start
            val ways = mapOf(
                "Enhance" to way(com.abrah.nightmare.canvas.ENHANCE) { d -> vm.enhancePrompt(prompt, "prompt", 5, null, d) },
                "Describe" to way(com.abrah.nightmare.canvas.DESCRIBE) { d -> vm.describePicture(photo.path, DescribeMode.VLM_PROSE, null, d) },
            )
            for ((name, way) in ways) {
                val (of, ask) = way
                assertEquals(null, wait(ask))
                val f = vm.failure!!
                assertEquals(name, of, f.of)
                assertTrue(f.text, "the engine's words" in f.text)
                for (s in listOf("asked by: $name", "prompt model: X", "free memory at the end", "the engine's words")) assertTrue("$name: $s in\n${f.log}", s in f.log!!)
                assertFalse(f.log, "knight" in f.log!!)
                // ⭐ It works afterwards: the notice goes.
                val before = why
                why = null
                assertEquals("a knight in armour", wait(ask)?.lowercase()?.trimEnd('.'))
                assertEquals(null, vm.failure)
                why = before
            }
            // A picked model that did not load says it in the popup, or here, with the log either way.
            vm.promptModelFailed(PromptSources.Kind.QWEN3_8B, "THE LOG") {}
            assertEquals("THE LOG", (vm.missingModel as? HarnessViewModel.MissingModel.Describe)?.failedLog ?: vm.failure?.log)
        } finally {
            vd.stub = null
            vm.viewModelScope.cancel()
            app.getSharedPreferences("vlm", 0).edit().clear().commit()
        }
    }

    /** ⚠ Cancel while the picture is still read: nothing was asked yet, so nothing is, and the next question is not held up. */
    @Test
    fun aCancelWhileThePictureIsReadAsksNothing() {
        app.getSharedPreferences("vlm", 0).edit().clear().commit()
        encoder(); engine(); projector()
        val vm = HarnessViewModel(app)
        val png = java.io.ByteArrayOutputStream().also {
            android.graphics.Bitmap.createBitmap(12, 8, android.graphics.Bitmap.Config.ARGB_8888).compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        }.toByteArray()
        val uri = android.net.Uri.parse("content://slow/photo.png")
        val reads = java.util.concurrent.LinkedBlockingQueue<java.util.concurrent.CountDownLatch>()
        org.robolectric.Shadows.shadowOf(app.contentResolver).registerInputStreamSupplier(uri) {
            java.util.concurrent.CountDownLatch(1).also { reads += it }.await(20, java.util.concurrent.TimeUnit.SECONDS)
            png.inputStream()
        }
        val asked = java.util.concurrent.LinkedBlockingQueue<Int>()
        vd.stub = { _, p -> asked += p?.width ?: 0; "a knight in armour" }
        try {
            vm.editCanvas { com.abrah.nightmare.canvas.CanvasState(com.abrah.nightmare.canvas.RECIPES.first { it.id == "inpaint" }.build()) }
            val prompt = vm.canvas.workflow.graph.nodes.first { it.type == "core.prompt" }.id
            vm.editCanvas { it.setParams(prompt, mapOf("prompt" to "replace her with a knight")) }
            val ways = mapOf<String, () -> Unit>(
                "Enhance" to { vm.enhancePrompt(prompt, "prompt", 5, uri.toString()) {} },
                "Describe" to { vm.describePicture(uri.toString(), DescribeMode.VLM_PROSE) {} },
            )
            for ((name, ask) in ways) {
                ask()
                val reading = reads.poll(20, java.util.concurrent.TimeUnit.SECONDS)!!
                vd.cancel()
                reading.countDown()
                assertEquals("$name, cancelled", null, asked.poll(2, java.util.concurrent.TimeUnit.SECONDS))
                ask()
                reads.poll(20, java.util.concurrent.TimeUnit.SECONDS)!!.countDown()
                assertEquals("control: $name, not cancelled", 12, asked.poll(20, java.util.concurrent.TimeUnit.SECONDS))
            }
        } finally {
            vd.stub = null
            vm.viewModelScope.cancel()
            app.getSharedPreferences("vlm", 0).edit().clear().commit()
        }
    }

    /** ⭐ A character swap through the view model: the mask says who goes, the second picture goes to its own question, and Cancel ends all of it. */
    @Test
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    fun aSwapReadsTheMaskAndTheSecondPictureAndStopsOnCancel() {
        encoder(); engine(); projector()
        val vm = HarnessViewModel(app)
        fun picture(w: Int, h: Int) = vm.ops.images.put(android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888).apply { eraseColor(-1) })
        val asked = java.util.concurrent.CopyOnWriteArrayList<Pair<String, Int?>>()
        val people = """[{"bbox_2d": [50, 50, 450, 990], "sex": "woman", "hair": "red, long", "eyes": "green", "clothes": "red dress"},
            {"bbox_2d": [550, 50, 950, 990], "sex": "man", "hair": "black, short", "eyes": "blue", "clothes": "grey suit"}]"""
        fun answer(ask: VisionPrompts.Ask) = when (ask.user) {
            SwapLook.QUESTION -> """{"sex": "girl", "hair_length": "long", "hair_colour": "green", "eyes": "red", "clothes": ["white dress"], "marks": []}"""
            SwapPrompt.PEOPLE -> people
            else -> if (ask.maxTokens == 60) "in: Rem\nfrom: Re:Zero" else "standing, upper body"
        }
        try {
            val flow = com.abrah.nightmare.canvas.RECIPES.first { it.id == "inpaint" }.build()
            val prompt = flow.graph.nodes.first { it.type == "core.prompt" }.id
            val paint = flow.graph.nodes.first { it.type in com.abrah.nightmare.INPAINT_TYPES }
            val photo = paint.inputs.getValue("image").node
            val left = com.abrah.nightmare.MaskState(listOf(com.abrah.nightmare.MaskOp.Stroke(com.abrah.nightmare.MaskStrokeData(listOf(.25f to .2f, .25f to .8f), .12f)))).encode()
            val nodes = flow.graph.nodes.map { n ->
                when (n.id) {
                    paint.id -> n.copy(type = com.abrah.nightmare.SdSampler.ANIMA_DIT_INPAINT.name, params = n.params + (com.abrah.nightmare.MaskNode.OPS to left))
                    prompt -> n.copy(params = n.params + ("prompt" to "replace her with rem"))
                    else -> n
                }
            }
            val first = picture(900, 1200)
            vm.editCanvas {
                com.abrah.nightmare.canvas.CanvasState(flow.copy(graph = flow.graph.copy(nodes = nodes)))
                    .copy(previews = mapOf(photo to (first to .75f)), rendered = mapOf(photo to first))
            }
            fun swap(second: String?, then: () -> Unit = {}): SwapPrompt.Result? {
                asked.clear()
                org.robolectric.shadows.ShadowToast.reset()
                var out: Result<SwapPrompt.Result?>? = null
                vm.swapPrompt(prompt, "prompt", second) { out = Result.success(it) }
                then()
                for (i in 0 until 1500) {
                    org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
                    if (out != null) break
                    Thread.sleep(10)
                }
                return out!!.getOrThrow()
            }
            vd.stub = { ask, p -> asked += ask.user to p?.width; answer(ask) }
            val plain = swap(null)!!
            assertEquals("the one under the mask", "a girl, long red hair, green eyes, red dress", plain.goes)
            assertEquals("rem (re:zero)" to null, plain.character to plain.fromPicture)
            assertEquals(3, asked.size)
            val second = swap(picture(64, 64))!!
            assertEquals(true, second.fromPicture)
            assertTrue(second.prompt, "green hair" in second.prompt)
            assertEquals("the second picture, and to one question", listOf(SwapLook.QUESTION), asked.filter { it.second == 64 }.map { it.first })

            // ⚠ Before the first question: none is asked. Between two: no other is. No toast after either.
            assertEquals(null, swap(null) { vd.cancel() })
            assertEquals("asked after Cancel", 0, asked.size)
            assertEquals(0, org.robolectric.shadows.ShadowToast.shownToastCount())
            vd.stub = { ask, p -> asked += ask.user to p?.width; vd.cancel(); answer(ask) }
            assertEquals(null, swap(null))
            assertEquals(1, asked.size)
            assertEquals(0, org.robolectric.shadows.ShadowToast.shownToastCount())
            // The next one is not held back by it.
            vd.stub = { ask, _ -> answer(ask) }
            assertEquals(plain, swap(null))

            // ⚠ The characters' file refused (cut short, empty, another file): one sentence, no crash, and the next swap works.
            val whole = File("src/main/assets/${SwapNames.ASSET}").readBytes()
            val unpacked = java.util.zip.GZIPInputStream(whole.inputStream()).readBytes()
            fun packed(b: ByteArray) = java.io.ByteArrayOutputStream().also { o -> java.util.zip.GZIPOutputStream(o).use { it.write(b) } }.toByteArray()
            for ((what, file) in listOf(
                "half the file" to whole.copyOf(whole.size / 2), "empty" to ByteArray(0),
                "half the table" to packed(unpacked.copyOf(unpacked.size / 2)), "another file" to packed("rem\t".toByteArray()),
            )) {
                SwapNames.stub = file
                assertEquals(what, null, swap(null))
                assertEquals(what, 1, org.robolectric.shadows.ShadowToast.shownToastCount())
                assertEquals(what, app.getString(com.abrah.nightmare.R.string.swap_no_list), org.robolectric.shadows.ShadowToast.getTextOfLatestToast())
                assertFalse(what, vd.rewriting.value)
            }
            SwapNames.stub = null
            assertEquals(plain, swap(null))

            // ⭐⭐ Failed, or answered with nothing of use: the notice with its log, none of the person's words in it, no toast; the next swap clears it.
            val ways = listOf<Pair<String, (VisionPrompts.Ask) -> String>>(
                "the engine's words" to { _ -> throw PromptModelLog(listOf("prompt model: X")).onto(java.io.IOException("the engine's words")) },
                app.getString(com.abrah.nightmare.R.string.enhance_unusable) to { ask -> if (ask.user == SwapPrompt.PEOPLE) "no list" else answer(ask) },
            )
            for ((why, reply) in ways) {
                vd.stub = { ask, _ -> reply(ask) }
                assertEquals(why, null, swap(null))
                org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
                val f = vm.failure!!
                assertEquals(com.abrah.nightmare.canvas.ENHANCE, f.of)
                assertTrue(f.text, why in f.text)
                for (s in listOf("asked by: the character swap", why) + (if (why == "the engine's words") listOf("prompt model: X", "free memory at the end") else emptyList())) assertTrue("$s in\n${f.log}", s in f.log!!)
                assertFalse(f.log, "replace her" in f.log!!)
                assertEquals(why, 0, org.robolectric.shadows.ShadowToast.shownToastCount())
                vd.stub = { ask, _ -> answer(ask) }
                assertEquals(plain, swap(null))
                assertEquals(null, vm.failure)
            }

            // ⭐ The window with Cancel stands on this one: on from the start to the end, not off in the gaps between the questions.
            val on = java.util.concurrent.CopyOnWriteArrayList<Boolean>()
            val watch = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined)
            watch.launch { vd.rewriting.collect { on += it } }
            swap(null)
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            watch.cancel()
            assertEquals(listOf(false, true, false), on.toList())

            // ⚠ A second start ends the first and waits for it: never two at once, and no late toast.
            val running = java.util.concurrent.atomic.AtomicInteger()
            val most = java.util.concurrent.atomic.AtomicInteger()
            vd.stub = { ask, _ -> most.accumulateAndGet(running.incrementAndGet(), ::maxOf); Thread.sleep(30); running.decrementAndGet(); answer(ask) }
            val firsts = java.util.concurrent.CopyOnWriteArrayList<SwapPrompt.Result?>()
            vm.swapPrompt(prompt, "prompt", null) { firsts += it }
            assertEquals(plain, swap(null))
            assertEquals(listOf(null) to 1, firsts.toList() to most.get())
            assertEquals(0, org.robolectric.shadows.ShadowToast.shownToastCount())
            vd.stub = { ask, _ -> answer(ask) }

            // ⚠ A model without eyes: said, and nothing asked.
            File(root(), "fibo2_dev/llm_vision.gguf").delete()
            assertEquals(null, swap(null))
            assertEquals(app.getString(com.abrah.nightmare.R.string.enhance_no_eyes), org.robolectric.shadows.ShadowToast.getTextOfLatestToast())
        } finally {
            vd.stub = null
            vm.viewModelScope.cancel()
        }
    }

    /** ⚠ A clear pixel keeps a colour nobody sees, often black: it goes to the model as grey. */
    @Test
    fun aClearPictureIsNotBlackToTheModel() {
        val b = android.graphics.Bitmap.createBitmap(32, 32, android.graphics.Bitmap.Config.ARGB_8888)
        b.setPixel(1, 0, 0xFFFF0000.toInt())
        val f = File(app.cacheDir, "clear.rgb")
        assertEquals(32 to 32, vd.writeRgb(b, f))
        assertEquals(listOf(128, 128, 128, 255, 0, 0), f.readBytes().take(6).map { it.toInt() and 0xFF })
    }

    @Test
    fun theViewModelsPopupAsksForWhatIsMissing() {
        val vm = HarnessViewModel(app)
        try {
            vm.enhancePrompt("none", "prompt", 1) {}
            assertEquals(HarnessViewModel.MissingModel.Describe(vd, forEnhance = true), vm.missingModel)
            vm.describePicture("none", DescribeMode.VLM_PROSE) {}
            assertEquals(HarnessViewModel.MissingModel.Describe(vd), vm.missingModel)

            encoder()
            vm.enhancePrompt("none", "prompt", 1) {}
            assertEquals(HarnessViewModel.MissingModel.Describe(VlmEngineModel, forEnhance = true), vm.missingModel)
            // A picture needs a projector: the shipped model is asked for.
            vm.describePicture("none", DescribeMode.VLM_PROSE) {}
            assertEquals(HarnessViewModel.MissingModel.Describe(vd), vm.missingModel)

            projector()
            vm.describePicture("none", DescribeMode.VLM_PROSE) {}
            assertEquals(HarnessViewModel.MissingModel.Describe(VlmEngineModel), vm.missingModel)
        } finally {
            vm.viewModelScope.cancel()
        }
    }
}
