package com.abrah.nightmare

import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * ⭐⭐ **The `[ref]` instrumentation line says something or is not printed.**
 *
 * ⚠⚠⚠ It was unconditional, so a Z-Image text-to-image run logged
 * `image=none reference=none`. Two ways that is wrong rather than merely
 * untidy: a text-to-image run sends no picture at all, so the line carries no
 * information; and `reference` is a **FLUX.2-only port** ([SdSampler.inputs]),
 * so naming it on a Z-Image run invites the reader to hunt for a feature that
 * family does not have. Reported from the run log on 2026-09-21.
 *
 * ⚠ The line itself stays — it is the evidence for `REF_ENCODED_AT_CANVAS`,
 * and the comment on it explains what two reverted fixes cost without it.
 */
@RunWith(RobolectricTestRunner::class)
class DitRefLogTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val said = mutableListOf<String>()

    private val host = WholeRenderHost()

    private fun exec() = Executor(
        host,
        android = ApplicationProvider.getApplicationContext(),
    )

    /** ⚠ `onLog` is where a node's narration comes out ([Executor.run]). */
    private suspend fun run(g: Graph) =
        exec().run(g, onLog = { _, text -> said += text })

    private fun photoFile(): String {
        val f = tmp.newFile("photo.png")
        f.writeBytes(ditSolidPng(64, 64, 0xFF3366AA.toInt()))
        return f.absolutePath
    }

    private fun graph(
        type: String, photo: String? = null, reference: String? = null, extra: Map<String, String> = emptyMap(),
    ): Graph {
        val wires = mutableMapOf("prompt" to Source("prompt"))
        if (photo != null) wires["image"] = Source("photo")
        if (reference != null) wires["reference"] = Source("ref")
        return Graph(
            listOfNotNull(
                Node("prompt", "core.prompt", mapOf("prompt" to "a cat", "negative" to "")),
                photo?.let { Node("photo", "core.image", mapOf("uri" to it)) },
                reference?.let { Node("ref", "core.image", mapOf("uri" to it)) },
                Node(
                    "sample", type,
                    mapOf(
                        "model" to "m", "width" to "64", "height" to "64",
                        "steps" to "4", "cfg" to "1.0", "seed" to "1",
                    ) + extra,
                    wires,
                ),
            )
        )
    }

    private fun refLines() = said.filter { it.startsWith("[ref]") }

    @Test
    fun aZImageTextToImageSaysNothingAboutAReference() = runBlocking {
        run(graph(SdSampler.ZIMAGE.name))
        assertTrue(
            "a text-to-image run sends no picture, so [ref] has nothing to say: ${refLines()}",
            refLines().isEmpty(),
        )
    }

    /**
     * ⚠ Engine ABI 108 (backend 038): a DiT node's schedule rides on its sampler value (`euler_karras`) and must reach
     * the host whole. A filter on the bare sampler ids dropped it, and every Karras render came back Normal.
     */
    @Test
    fun aDitScheduleReachesTheHost() = runBlocking {
        run(graph(SdSampler.FLUX2.name, extra = mapOf("scheduler" to "euler_karras")))
        assertEquals("euler_karras", host.scheduler)
    }

    private val mossSft = mapOf("model" to "moss_image", "steps" to "8")

    /** ⭐ GitHub #193: a MOSS SFT node with no speed LoRA params sends what always shipped, Latest at 1.0. */
    @Test
    fun mossSftSendsLatestAtOneByDefault() = runBlocking {
        val r = run(graph(SdSampler.MOSS.name, extra = mossSft))
        assertTrue("error=${r.error}", r.error == null)
        assertEquals(MossSpeed.Pick("lora_latest.safetensors", 1.0), host.ownLora)
    }

    /** ⭐ GitHub #193: the node's choice and strength reach the host as the file and the weight. */
    @Test
    fun mossSftSendsTheChosenFileAndStrength() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        java.io.RandomAccessFile(MossSpeed.originalFile(ctx)!!.apply { parentFile!!.mkdirs() }, "rw")
            .use { it.setLength(MossSpeed.ORIGINAL_BYTES) }
        val r = run(graph(SdSampler.MOSS.name, extra = mossSft + mapOf("speed_lora" to "Original", "speed_lora_strength" to "0.7")))
        assertTrue("error=${r.error}", r.error == null)
        assertEquals(MossSpeed.Pick("lora_original.safetensors", 0.7), host.ownLora)
        host.ownLora = null
        run(graph(SdSampler.MOSS.name, extra = mossSft + mapOf("speed_lora" to "Latest", "speed_lora_strength" to "0.7")))
        assertEquals(MossSpeed.Pick("lora_latest.safetensors", 0.7), host.ownLora)
    }

    /** ⭐ GitHub #193: Original not downloaded is the download popup, never a render with Latest instead. */
    @Test
    fun originalNotOnThePhoneAsksForTheDownload() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        MossSpeed.originalFile(ctx)!!.delete()
        val r = run(graph(SdSampler.MOSS.name, extra = mossSft + mapOf("speed_lora" to "Original")))
        assertEquals(NeedsDownload.MOSS_ORIGINAL, r.missing)
        assertEquals("nothing rendered", null, host.ownLora)
        assertTrue(MossSpeed.needsDownload(ctx, mossSft + mapOf("speed_lora" to "Original")))
        assertFalse(MossSpeed.needsDownload(ctx, mossSft + mapOf("speed_lora" to "Latest")))
    }

    /** ⭐ GitHub #193: the other MOSS models keep their one LoRA, whatever the params say. */
    @Test
    fun otherMossModelsSendNoChoice() = runBlocking {
        for (id in listOf("moss_image_4step", "moss_image_base", "moss_image_turbo")) {
            host.ownLora = MossSpeed.Pick("stale", 9.0)
            run(graph(SdSampler.MOSS.name, extra = mapOf("model" to id, "speed_lora" to "Original", "speed_lora_strength" to "0.7")))
            assertEquals(id, null, host.ownLora)
        }
    }

    /** ⭐ Images 2 to 4 (2026-10-21): `reference`, `reference_3`, `reference_4`, sent to the host in that order. */
    @Test
    fun threeReferencesReachTheHostInOrder() = runBlocking {
        val colours = listOf(0xFFFF0000.toInt(), 0xFF00FF00.toInt(), 0xFF0000FF.toInt())
        val files = colours.mapIndexed { i, c -> tmp.newFile("r$i.png").apply { writeBytes(ditSolidPng(16 + 8 * i, 16, c)) }.absolutePath }
        val base = graph(SdSampler.FLUX2.name, photo = photoFile())
        val sampler = base.byId.getValue("sample")
        val ports = listOf("reference") + SdSampler.EXTRA_REFS
        val g = base.copy(nodes = base.nodes.map { if (it.id == "sample") sampler.copy(inputs = sampler.inputs + ports.mapIndexed { i, p -> p to Source("r$i") }) else it } +
            files.mapIndexed { i, f -> Node("r$i", "core.image", mapOf("uri" to f)) })
        val r = run(g)
        assertTrue("error=${r.error}", r.error == null)
        val widths = host.refs.map { b ->
            android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                .also { android.graphics.BitmapFactory.decodeByteArray(b, 0, b.size, it) }.outWidth
        }
        assertEquals(listOf(16, 24, 32), widths)
    }

    /**
     * ⭐ Remove background (RMBG 3.0, GitHub #136): no prompt node, Bria's instruction is what the engine gets, and the
     * photo comes back at its own pixels with the matte's brightness as its alpha (the fake matte is 0x112233, luma 31).
     */
    @Test
    fun aBackgroundRemoverSendsItsInstructionAndCutsThePhoto() = runBlocking {
        val images = ImageStore()
        val g = Graph(listOf(
            Node("photo", "core.image", mapOf("uri" to photoFile())),
            Node("sample", SdSampler.FIBO2.name,
                mapOf("model" to ModelCatalog.RMBG3, "width" to "64", "height" to "64", "steps" to "4", "cfg" to "1.0", "seed" to "0"),
                mapOf("image" to Source("photo"))),
        ))
        val r = Executor(host, images = images, android = ApplicationProvider.getApplicationContext()).run(g)
        assertTrue("error=${r.error}", r.error == null)
        assertEquals(Matte.INSTRUCTION, host.prompt)
        val out = images.get((r.outputs["sample"] as Value.Image).id)!!
        assertEquals(64, out.width)
        val px = out.getPixel(10, 10)
        assertEquals(31, px ushr 24)
        // ⚠ The photo's colour, not the matte's (premultiplied storage rounds a channel by at most a step or two).
        assertTrue(Integer.toHexString(px), kotlin.math.abs(((px shr 16) and 0xFF) - 0x33) <= 4 && kotlin.math.abs((px and 0xFF) - 0xAA) <= 6)
        // ⭐ …and without a photo it says what to wire rather than rendering a matte of nothing.
        val bare = Executor(host, android = ApplicationProvider.getApplicationContext())
            .run(Graph(listOf(g.byId.getValue("sample").copy(inputs = emptyMap()))))
        assertTrue("${bare.error}", bare.error?.contains("photo") == true)
    }

    /** ⚠ Same for FLUX.2 — the family is not the test, having a picture is. */
    @Test
    fun aKleinTextToImageSaysNothingEither() = runBlocking {
        run(graph(SdSampler.FLUX2.name))
        assertTrue(refLines().toString(), refLines().isEmpty())
    }

    /**
     * ⭐ …and it IS printed the moment a picture goes over the wire, or the
     * fix would have deleted the evidence instead of quieting it.
     */
    @Test
    fun anImageToImageRunStillStatesItsPixels() = runBlocking {
        val r = run(graph(SdSampler.FLUX2.name, photo = photoFile()))
        val line = refLines().singleOrNull()
        assertTrue("error=${r.error} said=$said", line != null)
        // ⚠ The SIZES are not asserted here — a DiT node renders at its own
        // canvas, not at the node's width/height params, and pinning a number
        // would make this a test of that rule instead of a test of the line.
        assertTrue(line!!, Regex("""image=\d+x\d+""").containsMatchIn(line))
        // ⚠ `reference=none` is INFORMATION here and stays: FLUX.2 has the
        // port, so "nothing was wired to it" is a fact about this run. It is
        // only noise on a family that has no such port at all.
        assertTrue(line, line.contains("reference=none"))
    }
}

/**
 * ⭐⭐ Klein inpaint is crop, EDIT, paste back (`SdSampler.FLUX2_INPAINT`, 2026-10-23): the engine gets the cut with
 * NO mask and strength 1, because with a mask Klein redraws almost nothing inside it (measured 2026-09-20).
 */
@RunWith(RobolectricTestRunner::class)
class FluxInpaintTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun kleinEditsTheCutWholeAndTheMaskStaysInTheApp() = runBlocking {
        val host = WholeRenderHost()
        val f = tmp.newFile("photo.png").apply { writeBytes(ditSolidPng(64, 64, 0xFF3366AA.toInt())) }
        val g = Graph(listOf(
            Node("prompt", "core.prompt", mapOf("prompt" to "make it red", "negative" to "")),
            Node("photo", "core.image", mapOf("uri" to f.absolutePath)),
            Node("s", SdSampler.FLUX2_INPAINT.name, mapOf(
                "model" to "flux2_klein_4b", "width" to "512", "height" to "512", "steps" to "4", "seed" to "1",
                MaskNode.OPS to "s0.3:0.5,0.5~0,0.02",
            ), sources("prompt" to "prompt", "image" to "photo")),
        ))
        val r = Executor(host, android = ApplicationProvider.getApplicationContext()).run(g)
        assertEquals(null, r.error)
        assertEquals("no mask reaches Klein", null, host.mask)
        assertEquals("Klein inpaint starts at the full edit", 1.0, host.denoise!!, 0.0)
        assertTrue(SdSampler.canInpaint(Family.FLUX2))
        // ⭐ …and a Denoise the user set reaches the engine (the user, 2026-10-23: let people experiment).
        val tried = Graph(g.nodes.map { if (it.id == "s") it.copy(params = it.params + ("denoise" to "0.7")) else it })
        assertEquals(null, Executor(host, android = ApplicationProvider.getApplicationContext()).run(tried).error)
        assertEquals(0.7, host.denoise!!, 1e-9)
    }
}

/**
 * ⭐⭐ Fibo 2.0 Edit inpaint (GitHub #179, `SdSampler.FIBO2_INPAINT`): Bria's own mask, the painted area flat grey on the
 * picture the engine edits (diffusers' `BriaFiboEditPipeline`), then the paste back. No mask and no reference reach the
 * engine; the full edit runs.
 */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
class FiboInpaintTest {
    @get:Rule
    val tmp = TemporaryFolder()

    /** ⚠ Fibo's inpaint is held off the registry ([SdSampler.HELD]); these tests run it anyway. */
    private val HELD_TYPES = NODE_TYPES + SdSampler.HELD.associateBy { it.name }

    private fun graph(extra: Map<String, String> = emptyMap()): Graph {
        val f = tmp.newFile().apply { writeBytes(ditSolidPng(64, 64, 0xFF3366AA.toInt())) }
        return Graph(listOf(
            Node("prompt", "core.prompt", mapOf("prompt" to "make it red", "negative" to "")),
            Node("photo", "core.image", mapOf("uri" to f.absolutePath)),
            Node("s", SdSampler.FIBO2_INPAINT.name, mapOf(
                "model" to "fibo2_edit_turbo", "width" to "512", "height" to "512", "steps" to "4", "seed" to "1",
                MaskNode.OPS to "s0.3:0.5,0.5~0,0.02",
            ) + extra, sources("prompt" to "prompt", "image" to "photo")),
        ))
    }

    @Test
    fun fiboEditsTheGreyedCutAndTheMaskStaysInTheApp() = runBlocking {
        val host = WholeRenderHost()
        val r = Executor(host, android = ApplicationProvider.getApplicationContext(), types = HELD_TYPES).run(graph())
        assertEquals(null, r.error)
        assertEquals("no mask reaches Fibo", null, host.mask)
        assertEquals("Fibo inpaint starts at the full edit", 1.0, host.denoise!!, 0.0)
        assertTrue("Bria allows a mask with one picture only", host.refs.isEmpty())
        val sent = android.graphics.BitmapFactory.decodeByteArray(host.image, 0, host.image!!.size)
        val centre = sent.getPixel(sent.width / 2, sent.height / 2)
        assertEquals("the painted area is Bria's grey", 0xFF808080.toInt(), centre)
        val all = IntArray(sent.width * sent.height).also { sent.getPixels(it, 0, sent.width, 0, 0, sent.width, sent.height) }
        assertTrue("the rest of the picture is sent as it is", all.any { it == 0xFF3366AA.toInt() })
        assertFalse("held until the S25 legs pass (docs/FIBO2.md §2e)", SdSampler.canInpaint(Family.FIBO2))
        assertTrue("no reference port on Fibo inpaint", SdSampler.FIBO2_INPAINT.inputs.none { it.name == "reference" })
        assertEquals("1.0", SdSampler.FIBO2_INPAINT.widgets.first { it.name == "denoise" }.default)
    }

    /** ⭐ The A/B legs (`inpaint` harness op): the plain cut, and the masked redraw the other DiTs use. */
    @Test
    fun theAbLegsReachTheEngineAsNamed() = runBlocking {
        val host = WholeRenderHost()
        assertEquals(null, Executor(host, android = ApplicationProvider.getApplicationContext(), types = HELD_TYPES)
            .run(graph(mapOf(SdSampler.FIBO_MASK to SdSampler.FIBO_PLAIN))).error)
        assertEquals(null, host.mask)
        val plain = android.graphics.BitmapFactory.decodeByteArray(host.image, 0, host.image!!.size)
        assertEquals(0xFF3366AA.toInt(), plain.getPixel(plain.width / 2, plain.height / 2))
        assertEquals(null, Executor(host, android = ApplicationProvider.getApplicationContext(), types = HELD_TYPES)
            .run(graph(mapOf(SdSampler.FIBO_MASK to SdSampler.FIBO_REDRAW))).error)
        assertTrue("the redraw sends the mask", host.mask != null)
    }

    /** ⭐ GitHub #179's second ask: a mask PICTURE wired into `mask` is the mask, with nothing painted. */
    @Test
    fun aWiredMaskPictureIsTheMask() = runBlocking {
        val host = WholeRenderHost()
        val photo = tmp.newFile().apply { writeBytes(ditSolidPng(64, 64, 0xFF3366AA.toInt())) }
        val mask = tmp.newFile().apply {
            val bmp = android.graphics.Bitmap.createBitmap(64, 64, android.graphics.Bitmap.Config.ARGB_8888)
            bmp.eraseColor(0xFF000000.toInt())
            android.graphics.Canvas(bmp).drawRect(24f, 24f, 40f, 40f, android.graphics.Paint().apply { color = 0xFFFFFFFF.toInt() })
            val out = java.io.ByteArrayOutputStream()
            bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)
            writeBytes(out.toByteArray())
        }
        val black = tmp.newFile().apply { writeBytes(ditSolidPng(64, 64, 0xFF000000.toInt())) }
        fun g(m: java.io.File) = Graph(listOf(
            Node("prompt", "core.prompt", mapOf("prompt" to "a red square", "negative" to "")),
            Node("photo", "core.image", mapOf("uri" to photo.absolutePath)),
            Node("mask", "core.image", mapOf("uri" to m.absolutePath)),
            Node("s", SdSampler.FIBO2_INPAINT.name, mapOf(
                "model" to "fibo2_edit_turbo", "width" to "512", "height" to "512", "steps" to "4", "seed" to "1",
            ), sources("prompt" to "prompt", "image" to "photo", SdSampler.MASK_PORT to "mask")),
        ))
        val r = Executor(host, android = ApplicationProvider.getApplicationContext(), types = HELD_TYPES).run(g(mask))
        assertEquals(null, r.error)
        val sent = android.graphics.BitmapFactory.decodeByteArray(host.image, 0, host.image!!.size)
        assertEquals("the picture's white is Bria's grey", 0xFF808080.toInt(), sent.getPixel(sent.width / 2, sent.height / 2))
        val none = Executor(WholeRenderHost(), android = ApplicationProvider.getApplicationContext(), types = HELD_TYPES).run(g(black))
        assertEquals("an all-black mask picture masks nothing", "s", none.waiting?.first)
        assertTrue(none.waiting!!.second, none.waiting!!.second.contains("nothing masked"))
        assertTrue("every inpaint node takes a mask picture",
            SdSampler.ALL.filter { it.inpaint }.all { t -> t.inputs.any { it.name == SdSampler.MASK_PORT } })
        assertTrue("no plain sampler does", SdSampler.ALL.filter { !it.inpaint }.none { t -> t.inputs.any { it.name == SdSampler.MASK_PORT } })
    }

    /** ⭐ GitHub #183: FLUX.1 inpaint is the masked render, so Fill gets the picture AND the mask (`VERSION_FLUX_FILL`). */
    @Test
    fun fluxFillGetsThePictureAndTheMask() = runBlocking {
        val host = WholeRenderHost()
        val photo = tmp.newFile().apply { writeBytes(ditSolidPng(64, 64, 0xFF3366AA.toInt())) }
        val g = Graph(listOf(
            Node("prompt", "core.prompt", mapOf("prompt" to "a red wooden door", "negative" to "")),
            Node("photo", "core.image", mapOf("uri" to photo.absolutePath)),
            Node("s", SdSampler.FLUX1_INPAINT.name, mapOf(
                "model" to ModelCatalog.FLUX1_FILL, "width" to "512", "height" to "512", "steps" to "20", "seed" to "1",
                "denoise" to "1.0", MaskNode.OPS to "s0.3:0.5,0.5~0,0.02",
            ), sources("prompt" to "prompt", "image" to "photo")),
        ))
        assertEquals(null, Executor(host, android = ApplicationProvider.getApplicationContext(), types = HELD_TYPES).run(g).error)
        assertTrue("Fill sees the mask", host.mask != null)
        assertTrue("…and the picture", host.image != null)
        assertEquals(1.0, host.denoise!!, 0.0)
    }

    @Test
    fun greyFollowsTheMaskInProportion() {
        val img = android.graphics.Bitmap.createBitmap(3, 1, android.graphics.Bitmap.Config.ARGB_8888)
        img.setPixels(intArrayOf(0xFF000000.toInt(), 0xFFFFFFFF.toInt(), 0xFF204060.toInt()), 0, 3, 0, 0, 3, 1)
        val mask = android.graphics.Bitmap.createBitmap(3, 1, android.graphics.Bitmap.Config.ARGB_8888)
        mask.setPixels(intArrayOf(0xFFFFFFFF.toInt(), 0xFF808080.toInt(), 0xFF000000.toInt()), 0, 3, 0, 0, 3, 1)
        val out = InpaintPixels.greyMasked(img, mask)
        assertEquals(0xFF808080.toInt(), out.getPixel(0, 0))
        // 255 * 127/255 + 128 * 128/255 = 191.25
        assertEquals(0xFFBFBFBF.toInt(), out.getPixel(1, 0))
        assertEquals(0xFF204060.toInt(), out.getPixel(2, 0))
    }
}

private class WholeRenderHost : OpHost {
    /** The last scheduler a whole render was sent. */
    var scheduler: String? = null

    /** The last whole render's prompt. */
    var prompt: String? = null

    /** The references the last whole render was sent, in order. */
    var refs: List<ByteArray> = emptyList()

    /** The last whole render's mask and strength. */
    var mask: ByteArray? = null
    var denoise: Double? = null

    /** The last whole render's picture. */
    var image: ByteArray? = null

    override suspend fun residentHandles(): Set<String> = emptySet()

    /** The last whole render's MOSS speed LoRA choice ([MossSpeed.pickOf]); null = the model's own. */
    var ownLora: MossSpeed.Pick? = null

    override suspend fun generate(
        prompt: String, negative: String, steps: Int, cfg: Double, seed: Int,
        width: Int, height: Int, imagePng: ByteArray?, denoise: Double,
        maskPng: ByteArray?, referencePngs: List<ByteArray>,
        loras: List<Pair<String, Double>>,
        onProgress: (Ops.Progress) -> Unit,
        scheduler: String?,
        ownLora: MossSpeed.Pick?,
    ): Ops.Result<Ops.Decoded> {
        this.ownLora = ownLora
        this.scheduler = scheduler
        this.prompt = prompt
        this.refs = referencePngs
        this.mask = maskPng
        this.denoise = denoise
        this.image = imagePng
        return Ops.Result.Ok(Ops.Decoded(ditSolidPng(width, height, 0xFF112233.toInt()), "sha", 1L, 2L))
    }

    override suspend fun latentBlend(a: String, b: String, maskPng: ByteArray) =
        Ops.Result.Err(501, "no")

    override suspend fun vaeEncode(png: ByteArray, seed: Int, width: Int, height: Int) =
        Ops.Result.Err(501, "no")

    override suspend fun encodeText(prompt: String, negative: String) =
        Ops.Result.Err(501, "no")

    override suspend fun sample(
        steps: Int, cfg: Double, seed: Int,
        width: Int, height: Int, latentHandle: String?, denoise: Double,
        scheduler: String, condHandle: String, aspect: String?,
        inpaintImage: ByteArray?, inpaintMask: ByteArray?,
        template: Ops.TemplateInputs?,
        variation: Ops.Variation?,
        onProgress: (Ops.Progress) -> Unit,
    ) = Ops.Result.Err(501, "no")

    override suspend fun vaeDecode(latentHandle: String, width: Int, height: Int) =
        Ops.Result.Err(501, "no")

    override suspend fun upscale(rgb: ByteArray, width: Int, height: Int, upscalerPath: String) =
        Ops.Result.Err(501, "no")
}

private fun ditSolidPng(w: Int, h: Int, color: Int): ByteArray {
    val bmp = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
    bmp.eraseColor(color)
    val out = java.io.ByteArrayOutputStream()
    bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)
    return out.toByteArray()
}
