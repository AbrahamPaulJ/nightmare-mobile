package com.abrah.nightmare

import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * ⭐⭐⭐ The fused sampler — `docs/ARCHITECTURE.md` §5.7.
 *
 * ⚠⚠ **What is worth testing here is the half that is now INVISIBLE.** When
 * `vae_encode`, `latent_blend` and `vae_decode` were nodes, a wrong wire was a
 * wrong wire and `MaskTest` could read it off the graph. Inside one node the
 * same mistake is an argument order, and the failure it produces is a plausible
 * picture with the wrong region replaced — which nothing throws on.
 * ⇒ These assert the CALLS the node makes, not the pixels it returns.
 */
@RunWith(RobolectricTestRunner::class)
// ⚠⚠ NATIVE, or every Canvas draw is a no-op and a pixel check reads 0 —
// which passes "this should be black" for nothing (found 2026-09-17).
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
class FusedSamplerTest {

    @get:Rule
    val tmp = TemporaryFolder()

    // core.image reads a file, so it needs a platform context.
    private fun exec(host: OpHost) =
        Executor(host, android = ApplicationProvider.getApplicationContext())

    /** A sampler wired to a prompt, plus whatever else the test asks for. */
    private fun graph(
        photo: String? = null,
        params: Map<String, String> = emptyMap(),
        // ⚠ The INPAINT type by default: most of these tests are about the
        // mask half, and a `sample` type declares none of its params.
        type: String = SdSampler.SD15_INPAINT.name,
    ): Graph {
        val wires = mutableMapOf("prompt" to Source("prompt"))
        if (photo != null) wires["image"] = Source("photo")
        return Graph(
            listOfNotNull(
                Node("prompt", "core.prompt", mapOf("prompt" to "a cat", "negative" to "blurry")),
                photo?.let { Node("photo", "core.image", mapOf("uri" to it)) },
                Node(
                    "sample", type,
                    mapOf(
                        "model" to "m", "width" to "64", "height" to "64",
                        "steps" to "4", "cfg" to "7.5", "seed" to "1",
                    ) + params,
                    wires,
                ),
            )
        )
    }

    /** A real PNG on disk, because `core.image` decodes a file. */
    private fun photoFile(w: Int = 96, h: Int = 96): String {
        val f = tmp.newFile("photo.png")
        f.writeBytes(solidPng(w, h, 0xFF3366AA.toInt()))
        return f.absolutePath
    }

    // --- what each wiring means ---------------------------------------------

    /**
     * ⭐⭐ Saved #7072: "I fix the seed and rerun with the face fix enabled. Currently it reruns the full diffusion
     * sampling". Switching Fix faces on, or a new Fix strength, keeps the picture; a new seed does not.
     */
    @Test
    fun turningTheFixOnKeepsThePictureItIsFixing() = runBlocking {
        val host = RecordingHost()
        val ex = exec(host)
        val plain = graph(type = SdSampler.SD15.name, params = mapOf("seed" to "4242"))
        assertNull(ex.run(plain).error)
        assertEquals(1, host.samples)
        val fixed = graph(type = SdSampler.SD15.name, params = mapOf("seed" to "4242", "fix_faces" to "true"))
        assertNull(ex.run(fixed).error)
        assertEquals("the picture under the fix is the last run's", 1, host.samples)
        val stronger = graph(type = SdSampler.SD15.name, params = mapOf("seed" to "4242", "fix_faces" to "true", "detail_denoise" to "0.6"))
        assertNull(ex.run(stronger).error)
        assertEquals(1, host.samples)
        val reseeded = graph(type = SdSampler.SD15.name, params = mapOf("seed" to "4243", "fix_faces" to "true"))
        assertNull(ex.run(reseeded).error)
        assertEquals("a new seed is a new picture", 2, host.samples)
    }

    @Test
    fun aPromptAloneIsTextToImage() = runBlocking {
        val host = RecordingHost()
        val r = exec(host).run(graph())
        assertNull(r.error)
        // ⚠ One of each, inside ONE node: the encode, the sample and the decode
        // are what the three deleted nodes used to be.
        assertEquals(1, host.encodesText)
        assertEquals(1, host.samples)
        assertEquals(1, host.decodes)
        // ⭐ No VAE encode: nothing was wired, so there is nothing to start from.
        assertEquals(0, host.encodes)
        assertNull("txt2img must start from noise", host.lastLatentHandle)
    }

    /**
     * ⭐ SD 1.5 Swap sends its per-request inputs; plain SD 1.5 sends none. With
     * no LoRA and ControlNet at none they are all empty — the base model — and
     * no Android context is needed to say so.
     */
    @Test
    fun onlySwapSendsTemplateInputs() = runBlocking {
        val swap = RecordingHost()
        assertNull(exec(swap).run(graph(type = SdSampler.SD15_SWAP.name)).error)
        assertEquals(Ops.TemplateInputs(), swap.lastTemplate)
        val plain = RecordingHost()
        assertNull(exec(plain).run(graph(type = SdSampler.SD15.name)).error)
        assertNull(plain.lastTemplate)
    }

    /**
     * ⚠ A ControlNet that cannot be resolved (here: no model, no picture) stops
     * the run BEFORE the backend is asked for anything — never a plain render.
     */
    @Test
    fun anUnresolvableSwapControlNetNeverSamples() = runBlocking {
        val host = RecordingHost()
        val r = exec(host).run(
            graph(type = SdSampler.SD15_SWAP.name, params = mapOf(SdSampler.CONTROLNET to "canny")),
        )
        assertTrue(r.error != null)
        assertEquals(0, host.samples)
    }

    @Test
    fun aPhotoWiredInIsImageToImage() = runBlocking {
        val host = RecordingHost()
        // ⚠ The plain `sample` type, not the default `inpaint` — this is
        // testing generic photo-wiring, and since 2026-09-19 an inpaint with
        // no mask refuses rather than falling back to a plain i2i render.
        val r = exec(host).run(graph(photo = photoFile(), type = SdSampler.SD15.name))
        assertNull(r.error)
        assertEquals(1, host.encodes)
        // ⭐ …and the sampler started from what the encode produced.
        assertEquals(host.lastEncodeHandle, host.lastLatentHandle)
    }

    /**
     * ⭐⭐ An output asked to upscale a picture already too big WARNS — the
     * app toasts it. It only logged, and the button did nothing visible
     * (reported 2026-09-27).
     */
    @Test
    fun anOutputThatCannotUpscaleSaysSo() = runBlocking {
        val g = Graph(
            listOf(
                Node("photo", "core.image", mapOf("uri" to photoFile(w = 2100, h = 64))),
                Node(
                    "out", MediaOutputNode.name,
                    mapOf(MediaOutputNode.UPSCALE to "true", MediaOutputNode.SCALE to "2x"),
                    mapOf("media" to Source("photo")),
                ),
            )
        )
        val warned = mutableListOf<String>()
        val r = exec(RecordingHost()).run(g, onWarn = { _, text -> warned += text })
        assertNull(r.error)
        assertEquals(1, warned.size)
        assertTrue(warned.single(), warned.single().startsWith("Not upscaled: 2100x64"))
        // ⚠ …and the picture passes through unchanged rather than failing the run.
        assertEquals(2100, r.outputs["out"]?.previewImage()?.w)
    }

    /**
     * ⭐⭐ **The WIRE decides, and nothing else.**
     *
     * ⚠⚠ There was a `start from` switch here so a flow could flip without
     * rewiring. The user removed it 2026-09-15 — *"start from is decided by
     * whether an image is connected, simple as that"* — and they were right for
     * this node: the alternative to a wired photo is nothing at all, so the knob
     * restated what the canvas already showed. ⚠ The VIDEO sampler keeps its
     * switch, where the alternative is four seconds of SSD1B making a first frame.
     */
    @Test
    fun noPhotoWiredMeansNoEncode() = runBlocking {
        val host = RecordingHost()
        assertNull(exec(host).run(graph()).error)
        assertEquals("nothing to start from, so nothing to encode", 0, host.encodes)
        assertNull(host.lastLatentHandle)
    }

    // --- the inpaint half, which used to be four nodes -----------------------

    private val painted = mapOf(
        // ⚠ One stroke over the middle. [MaskState.decode]'s own format.
        MaskNode.OPS to "s0.3:0.5,0.5~0,0.02",
    )

    /** ⭐ Swap INPAINT: the masked render sends the Swap inputs too, and still blends. */
    @Test
    fun swapInpaintSendsTemplateInputsAndBlends() = runBlocking {
        val host = RecordingHost()
        val r = exec(host).run(graph(photo = photoFile(), params = painted, type = SdSampler.SD15_SWAP_INPAINT.name))
        assertNull(r.error)
        assertEquals(Ops.TemplateInputs(), host.lastTemplate)
        assertEquals(1, host.blends)
    }

    @Test
    fun aPaintedMaskBlendsInLatentSpace() = runBlocking {
        val host = RecordingHost()
        val r = exec(host).run(graph(photo = photoFile(), params = painted))
        assertNull(r.error)
        assertEquals(1, host.blends)
    }

    /**
     * ⚠⚠⚠ **base then repaint, and never the other way round.** The mask's
     * WHITE area is where the new pixels show through; swapped, it replaces
     * everything EXCEPT what was painted — a plausible picture and a silent
     * mistake. This is what `MaskTest.theInpaintRecipeWiresBlendCorrectly` used
     * to read off the graph before the wire moved inside the node.
     */
    @Test
    fun theBlendTakesTheSourceAsBaseAndTheRenderAsRepaint() = runBlocking {
        val host = RecordingHost()
        exec(host).run(graph(photo = photoFile(), params = painted))
        assertEquals("base must be the encoded SOURCE", host.lastEncodeHandle, host.blendA)
        assertEquals("repaint must be the SAMPLED latent", host.lastSampleHandle, host.blendB)
    }

    /**
     * ⭐⭐ **An inpaint sends its picture and mask with `sample`** — the ones a
     * 9-channel checkpoint conditions on — and they are the SAME bytes the
     * encode and the blend got. The backend drops them for any other UNet
     * (`backend-patches/006`), which is why the node never asks which kind of
     * model is loaded. ⚠ A mask that differed from the blend's would make the
     * model repaint one region while the blend keeps another.
     */
    @Test
    fun anInpaintSendsItsPictureAndMaskToTheSampler() = runBlocking {
        val host = RecordingHost()
        assertNull(exec(host).run(graph(photo = photoFile(), params = painted)).error)
        assertNotNull("a 9-channel model needs the picture", host.lastInpaintImage)
        assertArrayEquals("the picture must be the one encoded", host.lastEncodePng, host.lastInpaintImage)
        assertArrayEquals("the mask must be the one blended", host.lastBlendMask, host.lastInpaintMask)
    }

    /** ⚠ …and nothing else does: image-to-image has no mask to condition on. */
    @Test
    fun imageToImageSendsNoInpaintFields() = runBlocking {
        val host = RecordingHost()
        assertNull(exec(host).run(graph(photo = photoFile(), type = SdSampler.SD15.name)).error)
        assertNull(host.lastInpaintImage)
        assertNull(host.lastInpaintMask)
    }

    /**
     * ⭐⭐ It FITS whatever it is given — the rule that retired `sizeRefusal`
     * for the image path. A 96x96 photo into a 64x64 model is not an error.
     */
    @Test
    fun aPhotoOfAnySizeIsFittedRatherThanRefused() = runBlocking {
        val host = RecordingHost()
        // ⚠ Plain `sample`, same reason as `aPhotoWiredInIsImageToImage`.
        val r = exec(host).run(graph(photo = photoFile(w = 123, h = 41), type = SdSampler.SD15.name))
        assertNull("a photo of any shape must render", r.error)
        assertEquals(64, host.lastEncodeSize?.first)
        assertEquals(64, host.lastEncodeSize?.second)
    }

    // --- the two editors have something to drive -----------------------------

    /**
     * ⭐⭐ The framing params are `image.crop`'s OWN names, and that is what lets
     * `CropEditor` drive this node without a second spelling.
     *
     * ⚠⚠ 1.4.54 shipped with the params moved onto the sampler and the editors
     * left behind, so inpaint could not be painted by hand at all. The storage
     * and the interface are one change; this is the half a test can hold.
     */
    @Test
    fun theSamplerCarriesTheFramingParamsTheEditorReads() {
        val names = SdSampler.SD15_INPAINT.widgets.map { it.name }.toSet()
        for (p in listOf("x", "y", "w", "h")) {
            assertTrue("the crop editor reads \"$p\"", p in names)
        }
        // ⚠ …and the painting params the mask editor reads.
        for (p in listOf(MaskNode.OPS, "grow", "feather")) {
            assertTrue("the mask editor reads \"$p\"", p in names)
        }
    }

    /**
     * ⭐ A crop frames for its own `out_w`/`out_h`; the sampler frames for its
     * RENDER size. One function answers both, so the editor's viewport and the
     * pixels the node emits cannot disagree.
     */
    @Test
    fun theFramingSizeIsTheRenderSizeOnASampler() {
        val sampler = graph().byId.getValue("sample")
        assertEquals(64 to 64, com.abrah.nightmare.canvas.framingOutSize(sampler))
        val crop = Node("c", "image.crop", mapOf("out_w" to "300", "out_h" to "200"))
        assertEquals(300 to 200, com.abrah.nightmare.canvas.framingOutSize(crop))
    }

    // --- the knobs that must reach the backend -------------------------------

    @Test
    fun theModelsSchedulerAndSeedAreSent() = runBlocking {
        val host = RecordingHost()
        exec(host).run(graph(params = mapOf("scheduler" to "euler_a", "seed" to "77")))
        assertEquals("euler_a", host.lastScheduler)
        assertEquals(77, host.lastSeed)
    }

    /**
     * ⭐ Audit A03-6 + A07-5: a seed of 2^31 or more reaches the engine as that number's 32 bits (it reads the seed
     * unsigned), never as 0. Half of A1111's seeds and every ComfyUI one rendered the seed-0 picture.
     */
    @Test
    fun aLargeSeedIsSentNotZero() = runBlocking {
        for (typed in listOf(2147483648L, 4294967295L)) {
            val host = RecordingHost()
            exec(host).run(graph(params = mapOf("seed" to typed.toString())))
            assertEquals("$typed", typed, host.lastSeed!!.toLong() and 0xFFFFFFFFL)
            // Not "0, roll again" either: the number typed stays on the node.
            assertNull(seedRoll(SdSampler.SD15.name, typed.toString(), "0", null, java.util.Random(1)))
        }
        assertEquals(42, seedOf(" 42 "))
        // A ComfyUI seed (15 digits) is its low 32 bits, and text that is no number is 0 as before.
        assertEquals((123456789012345L and 0xFFFFFFFFL).toInt(), seedOf("123456789012345"))
        // ⭐ 2^64 - 1, ComfyUI's largest, and 2^32, whose low bits are 0: neither is 0, and neither rolls.
        assertEquals(-1, seedOf("18446744073709551615"))
        assertEquals(1, seedOf("4294967296"))
        assertNull(seedRoll(SdSampler.SD15.name, "4294967296", "0", null, java.util.Random(1)))
        assertEquals(0, seedOf("abc"))
        // ⭐ A clip's and a song's: 63 bits, and never the 0 that means "roll again".
        assertEquals(42L, clipSeedOf(" 42 "))
        assertEquals(Long.MAX_VALUE, clipSeedOf(Long.MAX_VALUE.toString()))
        assertEquals(1L, clipSeedOf("9223372036854775808"))
        assertEquals(Long.MAX_VALUE, clipSeedOf("18446744073709551615"))
        assertTrue(clipSeedOf("-5") > 0L)
        assertEquals(0L, clipSeedOf("0"))
        assertEquals(0L, clipSeedOf(null))
        assertNull(seedRoll(SdSampler.SD15.name, "abc", "0", null, java.util.Random(1)))
    }

    /** ⭐ The variation seed is read as the seed is: past 2^31, or with a space, it was 0, one and the same picture for all of them. */
    @Test
    fun aLargeVariationSeedIsSentNotZero() = runBlocking {
        for ((typed, sent) in listOf("4294967295" to 4294967295L, "2147483648" to 2147483648L, " 42 " to 42L)) {
            val host = RecordingHost()
            exec(host).run(graph(type = SdSampler.SD15.name, params = mapOf(SdSampler.SUBSEED to typed, SdSampler.SUBSEED_STRENGTH to "0.3")))
            assertEquals(typed, sent, host.variations.single()!!.subseed.toLong() and 0xFFFFFFFFL)
        }
    }

    /**
     * ⭐ A variation seed of 0 is a new one each Run, as the seed's 0 is: it was sent as the real seed 0, so every Run made the same
     * picture. The number used is in the node's line, and in Info ([VariationSeedInfoTest]).
     */
    @Test
    fun aVariationSeedOfZeroIsANewOneEachRun() = runBlocking {
        val host = RecordingHost()
        val ops = HarnessOps(ApplicationProvider.getApplicationContext(), object : HarnessOps.Sink { override fun say(text: String, bad: Boolean) {} })
        ops.host = host
        ops.relaunch = { true }
        suspend fun run(vararg params: Pair<String, String>): String {
            val lines = mutableListOf<String>()
            val w = com.abrah.nightmare.canvas.Workflow(graph(type = SdSampler.SD15.name, params = mapOf("seed" to "5", *params)), emptyMap())
            assertNull(ops.runWorkflow(w, onNode = { if (it.id == "sample") lines += it.detail }).error)
            return lines.last()
        }
        val said = List(2) { run(SdSampler.SUBSEED to "0", SdSampler.SUBSEED_STRENGTH to "0.3") }
        val sent = host.variations.map { it!!.subseed }
        assertEquals("the second Run is a picture of its own", 2, sent.toSet().size)
        assertTrue("$sent", sent.all { it > 0 })
        assertEquals(sent.map { "$it" }, said.map { rolledVariationIn(it) })
        // A number typed stays, and with no strength there is nothing to roll: the picture is served again.
        assertNull(rolledVariationIn(run(SdSampler.SUBSEED to "7", SdSampler.SUBSEED_STRENGTH to "0.3")))
        assertEquals(7, host.variations.last()!!.subseed)
        val before = host.samples
        repeat(2) { run(SdSampler.SUBSEED to "0", SdSampler.SUBSEED_STRENGTH to "0.0") }
        assertEquals(before + 1, host.samples)
        assertNull(host.variations.last())
    }

    /**
     * ⚠ Two samplers on one prompt encode the text TWICE, and that is the cost
     * §5.7 accepts: a conditioning belongs to the checkpoint that made it, so
     * the wire carries text instead. The backend content-addresses the result,
     * so the second encode is ~0 ms — asserted here as the same handle rather
     * than as a timing.
     */
    @Test
    fun twoSamplersOnOnePromptGetTheSameConditioning() = runBlocking {
        val host = RecordingHost()
        val g = graph()
        val two = Graph(
            g.nodes + Node(
                "second", "sd15.sample",
                g.byId.getValue("sample").params + ("seed" to "2"),
                mapOf("prompt" to Source("prompt")),
            )
        )
        assertNull(exec(host).run(two).error)
        assertEquals(2, host.encodesText)
        assertEquals(1, host.distinctConds.size)
    }

    /**
     * ⭐⭐ The aspect chip belongs to the node's FAMILY, not to the top bar.
     *
     * ⚠⚠ Reported from the phone 2026-09-17 as "switching a node to SD 1.5
     * does not change it": the node had switched, but with SDXL selected in the
     * top bar its inspector still drew SDXL's aspect chip instead of SD 1.5's
     * resolutions. Checked both ways round, so a declaration that ignored the
     * family entirely fails one of them.
     */
    /**
     * ⭐⭐ An SDXL aspect frames the ASPECT's rectangle and encodes it centred
     * on the 1024² canvas — upstream's `padBitmapToCanvas`.
     *
     * ⚠⚠ Reported 2026-09-17: the crop and mask stayed square on SDXL while the
     * backend kept only the middle band, so the framing chosen was not the one
     * rendered. Checked by PIXEL: the band above the rectangle must be black
     * and its middle the photo, which a square encode fails.
     */
    @Test
    fun anSdxlAspectEncodesTheFrameCentredOnTheCanvas() = runBlocking {
        val sdxl = ModelCatalog.all.first { it.family == Family.SDXL }.id
        val host = RecordingHost()
        val g = graph(
            photo = photoFile(),
            type = SdSampler.SDXL.name,
            params = mapOf("model" to sdxl, "width" to "1024", "height" to "1024", "aspect" to "16:9"),
        )
        assertEquals(1024 to 576, SdSampler.SDXL.framesTo(g.byId.getValue("sample")))
        assertNull(exec(host).run(g).error)
        val png = host.lastEncodePng!!
        val enc = android.graphics.BitmapFactory.decodeByteArray(png, 0, png.size)
        assertEquals(1024, enc.width)
        assertEquals(1024, enc.height)
        // (1024 - 576) / 2 = 224 rows of black above the frame.
        assertEquals("above the aspect rectangle is canvas", 0, enc.getPixel(512, 100) and 0xFFFFFF)
        assertEquals("inside it is the photo", 0x3366AA, enc.getPixel(512, 512) and 0xFFFFFF)
    }

    /**
     * ⭐⭐ OUTPAINT: a frame hanging off the photo is MASKED there with nothing
     * painted at all — DreamUI's `protect`, and the reason Run is not a plain
     * image-to-image that repaints invented edges as if they were content.
     */
    @Test
    fun aPaddedInpaintFrameMasksThePaddingWithNothingPainted() = runBlocking {
        val host = RecordingHost()
        val r = exec(host).run(
            graph(
                photo = photoFile(),
                params = mapOf("x" to "-0.2", "y" to "-0.2", "w" to "1.4", "h" to "1.4"),
            )
        )
        assertNull(r.error)
        assertEquals("the padding alone is a mask", 1, host.blends)
        val png = host.lastBlendMask!!
        val m = android.graphics.BitmapFactory.decodeByteArray(png, 0, png.size)
        assertEquals("a padded corner is repainted", 0xFF, m.getPixel(1, 1) and 0xFF)
        assertEquals("the photo's middle is kept", 0, m.getPixel(m.width / 2, m.height / 2) and 0xFF)
    }

    /**
     * ⭐⭐ "Stitch to original" pastes into the whole PHOTO. ⚠ Lost in the fusion
     * and reported 2026-09-17: the toggle was read by nothing. The control is
     * the same half-frame without it, which must stay frame-sized.
     */
    @Test
    fun stitchPastesIntoTheWholePhoto() = runBlocking {
        val half = painted + mapOf("x" to "0.25", "y" to "0.25", "w" to "0.5", "h" to "0.5")
        val off = exec(RecordingHost()).run(graph(photo = photoFile(), params = half))
        val on = exec(RecordingHost()).run(
            graph(photo = photoFile2(), params = half + (PasteNode.STITCH to "true"))
        )
        assertNull(off.error)
        assertNull(on.error)
        val a = off.outputs["sample"] as Value.Image
        val b = on.outputs["sample"] as Value.Image
        assertEquals("without stitch: the frame", 48 to 48, a.w to a.h)
        assertEquals("with stitch: the photo", 96 to 96, b.w to b.h)
    }

    private fun photoFile2(): String {
        val f = tmp.newFile("photo2.png")
        f.writeBytes(solidPng(96, 96, 0xFF3366AA.toInt()))
        return f.absolutePath
    }

    // --- a chain through a node a person must act on --------------------------

    /** generate -> inpaint, the chain the rules below are about. */
    private fun chain(inpaintParams: Map<String, String> = emptyMap()) = Graph(
        listOf(
            Node("prompt", "core.prompt", mapOf("prompt" to "a cat", "negative" to "")),
            Node(
                "gen", SdSampler.SD15.name,
                mapOf("model" to "m", "width" to "64", "height" to "64", "steps" to "4", "seed" to "1"),
                sources("prompt" to "prompt"),
            ),
            Node(
                "inp", SdSampler.SD15_INPAINT.name,
                mapOf("model" to "m", "width" to "64", "height" to "64", "steps" to "4", "seed" to "1") + inpaintParams,
                sources("prompt" to "prompt", "image" to "gen"),
            ),
        )
    )

    /**
     * ⭐⭐ Nothing painted on a GENERATED picture: the render upstream is made,
     * and the inpaint WAITS — no error, and nothing repainted.
     *
     * ⚠⚠ **The rule went through two wrong shapes in one day, 2026-09-18/19,
     * before landing here.** First it skipped the wait and rendered a
     * full-frame repaint unattended (wrong: the person still wants to be
     * stopped). Then it kept the wait but pre-filled the mask editor with a
     * full mask on open (also wrong, reverted the next day — *"lets not do
     * the full masking thing for inpaint. instead if user doesnt mask just
     * show error saying nothing masked, this should be always true for
     * inpaint nodes"*). ⇒ Just the refusal, no auto-fill, and — the actual
     * behaviour change this landed on — it now applies to a PHOTO with
     * nothing painted too, which used to run as a plain re-render and is the
     * second case in this test.
     */
    @Test
    fun anInpaintOnAGeneratedPictureWaitsToBePainted() = runBlocking {
        val host = RecordingHost()
        val r = exec(host).run(chain())
        assertNull("waiting is not an error", r.error)
        assertEquals("inp", r.waiting?.first)
        assertEquals(Outcome.BLOCKED, r.runs.first { it.id == "inp" }.outcome)
        assertEquals("the picture upstream is made", Outcome.RAN, r.runs.first { it.id == "gen" }.outcome)
        assertEquals("only the generate sampled", 1, host.samples)
        // ⭐ …and its line in the run log is not a fault's: no "blocked", not in red.
        val waits = r.runs.first { it.id == "inp" }
        val line = com.abrah.nightmare.canvas.runLineOf(waits.id, waits.outcome, waits.ms, waits.detail, waits.waits)
        assertFalse(line.text, line.bad || "blocked" in line.text)
        val stuck = com.abrah.nightmare.canvas.runLineOf("x", Outcome.BLOCKED, 0, "waiting on y")
        assertTrue("one after a failure stays red", stuck.bad && "blocked" in stuck.text)

        val photo = exec(RecordingHost()).run(graph(photo = photoFile()))
        assertEquals("a photo with nothing painted now refuses too", "sample", photo.waiting?.first)
    }

    /**
     * ⭐⭐ Painted on one picture, handed another: WAIT by name. Painted on the
     * picture that arrives: run. Both in one test, so each is the other's control.
     */
    @Test
    fun aMaskPaintedOnADifferentPictureWaits() = runBlocking {
        val first = exec(RecordingHost()).run(chain())
        val made = (first.outputs["gen"] as Value.Image).id
        val stroke = MaskNode.OPS to "s0.3:0.5,0.5~0,0.02"

        val stale = exec(RecordingHost()).run(chain(mapOf(stroke, MaskNode.PAINTED_ON to "img_somethingelse")))
        assertEquals("inp", stale.waiting?.first)
        assertTrue(stale.waiting!!.second.contains("changed"))

        val host = RecordingHost()
        val fresh = exec(host).run(chain(mapOf(stroke, MaskNode.PAINTED_ON to made)))
        assertNull(fresh.waiting)
        assertNull(fresh.error)
        assertEquals("the inpaint repainted", 1, host.blends)
    }

    /**
     * ⭐ Per kind: inpaint outpaints its bars; image-to-image zooms out and cuts
     * them away (2026-10-05, it never padded before); FLUX.2 edit with *Allow
     * padding* keeps them.
     */
    @Test
    fun padRulesPerKind() {
        assertEquals(PadRule.OUTPAINT, padRuleFor(SdSampler.SDXL_INPAINT.name))
        assertEquals(PadRule.ZOOM, padRuleFor(SdSampler.SD15.name))
        assertEquals(PadRule.ZOOM, padRuleFor(SdSampler.ZIMAGE.name))
        assertEquals(PadRule.WHEN_TOO_SMALL, padRuleFor("image.crop"))
        val flux = Node("f", SdSampler.FLUX2.name, mapOf(SdSampler.ALLOW_PAD to "true"))
        assertEquals(PadRule.PAD, padRuleOf(flux))
        // ⭐ GitHub #208: an edit without the switch never leaves the photo; plain image to image still zooms out.
        assertEquals(PadRule.NEVER, padRuleOf(Node("f", SdSampler.FLUX2.name)))
        assertEquals(PadRule.ZOOM, padRuleOf(Node("s", SdSampler.SD15.name)))
        assertTrue(!SdSampler.zoomsOut(flux.type, flux.params))
        // ⚠ The model sees the blurred mirror on a zoom node, whatever Pad says.
        assertEquals(CropNode.PAD_BLUR, SdSampler.padFill(SdSampler.SD15.name, mapOf(CropNode.PAD to CropNode.PAD_BLACK)))
        assertEquals(CropNode.PAD_GREEN, SdSampler.padFill(SdSampler.SD15_INPAINT.name, mapOf(CropNode.PAD to CropNode.PAD_GREEN)))
    }

    /**
     * ⭐⭐ Image-to-image zoomed out: the render is cut back to the PHOTO's
     * region — a 1.5x frame round a square photo keeps the middle 42 of 64 px
     * (ceil 10.67 .. floor 53.33, rounded inwards so no bar survives).
     */
    @Test
    fun zoomedOutImageToImageKeepsOnlyThePhoto() = runBlocking {
        val zoomed = mapOf("x" to "-0.25", "y" to "-0.25", "w" to "1.5", "h" to "1.5")
        val r = exec(RecordingHost()).run(graph(photo = photoFile(), params = zoomed, type = SdSampler.SD15.name))
        assertNull(r.error)
        val out = r.outputs["sample"] as Value.Image
        assertEquals(42, out.w)
        assertEquals(42, out.h)
        // ⚠ A frame inside the photo is untouched.
        val inside = mapOf("x" to "0.1", "y" to "0.1", "w" to "0.8", "h" to "0.8")
        val r2 = exec(RecordingHost()).run(graph(photo = photoFile2(), params = inside, type = SdSampler.SD15.name))
        assertNull(r2.error)
        assertEquals(64, (r2.outputs["sample"] as Value.Image).w)
    }

    @Test
    fun photoPixelsRoundInwards() {
        val f = CropGeometry.photoInFrame(-0.25f, -0.25f, 1.5f, 1.5f)!!
        assertArrayEquals(intArrayOf(11, 11, 42, 42), CropGeometry.photoPixels(f, 64, 64))
        assertNull(CropGeometry.photoPixels(Frame(0.5f, 0.5f, 0.5f, 0.6f), 64, 64))
    }

    @Test
    fun theAspectChipFollowsTheNodesFamilyNotTheSelection() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val sdxl = ModelCatalog.all.first { it.family == Family.SDXL }.id
        fun declaresAspect(t: SdSampler) = t.widgets.any { it.name == "aspect" }
        try {
            SelectedModel.set(ctx, sdxl)
            assertEquals(false, declaresAspect(SdSampler.SD15))
            assertTrue(declaresAspect(SdSampler.SDXL))
            SelectedModel.set(ctx, V1_MODEL)
            assertTrue(declaresAspect(SdSampler.SDXL_INPAINT))
            assertEquals(false, declaresAspect(SdSampler.SD15_INPAINT))
        } finally {
            SelectedModel.set(ctx, V1_MODEL)
        }
    }

    /**
     * ⭐⭐ Hires fix after a render at a resolution PATCH switches to the model's square graph
     * before UltraFix — the executor's own switch, so the next keyed node switches back. ⚠ A 512
     * tile through the 512x768 graph was a SIGSEGV on the first UNet call (2026-10-11).
     */
    @Test
    fun hiresFixAfterAPatchLoadsTheSquareGraphFirst() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        installUpscaler(ctx)
        val host = RecordingHost()
        val switched = mutableListOf<ContextKey>()
        val r = Executor(host, android = ctx, switchKey = { k -> switched += k; true })
            .run(hiresGraph(64, 96))
        assertNull(r.error)
        val square = ModelCatalog.byId(V1_MODEL)!!.native
        assertEquals(ContextKey(ModelCatalog.backendTypeOf(V1_MODEL), V1_MODEL, square.width, square.height), switched.last())
        assertEquals(1, host.ultrafixes)
    }

    /** ⭐ …and a render already AT the square graph pays no relaunch. */
    @Test
    fun hiresFixAtTheSquareGraphDoesNotSwitch() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        installUpscaler(ctx)
        val square = ModelCatalog.byId(V1_MODEL)!!.native
        val host = RecordingHost()
        val switched = mutableListOf<ContextKey>()
        val r = Executor(host, android = ctx, switchKey = { k -> switched += k; true })
            .run(hiresGraph(square.width, square.height))
        assertNull(r.error)
        assertEquals("only the run's own launch", 1, switched.size)
        assertEquals(1, host.ultrafixes)
    }

    /**
     * ⭐ CHECK-C: a redraw the backend refuses or fails keeps the picture (the upscaled one) and says so. It threw,
     * and the finished render went with the node.
     */
    @Test
    fun hiresFixThatTheBackendRefusesKeepsThePicture() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        installUpscaler(ctx)
        val host = RecordingHost().apply { ultrafixRefuses = true }
        val warned = mutableListOf<String>()
        val r = Executor(host, android = ctx, switchKey = { true }).run(hiresGraph(64, 96), onWarn = { _, t -> warned += t })
        assertNull(r.error)
        assertEquals(1, host.ultrafixes)
        assertTrue(warned.joinToString(), warned.any { it.startsWith("Hires fix: the detail could not be redrawn") })
        assertEquals("the upscaled picture, not nothing", 128, r.outputs["sample"]?.previewImage()?.w)
    }

    /** ⭐ CHECK-C, CPP-1: an inpainting checkpoint has no tiled redraw (it killed the backend): skipped before the upscale. */
    @Test
    fun hiresFixIsSkippedOnAnInpaintingCheckpoint() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        installUpscaler(ctx)
        val host = RecordingHost()
        val warned = mutableListOf<String>()
        val g = hiresGraph(64, 96)
        val inpaint = Graph(g.nodes.map { if (it.id == "sample") it.copy(params = it.params + ("model" to "absreality_inpaint")) else it })
        val r = Executor(host, android = ctx, switchKey = { true }).run(inpaint, onWarn = { _, t -> warned += t })
        assertNull(r.error)
        assertEquals(0, host.ultrafixes)
        assertTrue(warned.joinToString(), warned.any { it.startsWith("Hires fix skipped: this model cannot redraw") })
        assertEquals("the plain render", 64, r.outputs["sample"]?.previewImage()?.w)
    }

    /** ⚠ No way to switch: the render is kept and the person is told — never a crash. */
    @Test
    fun hiresFixThatCannotSwitchKeepsTheRender() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        installUpscaler(ctx)
        val host = RecordingHost()
        val warned = mutableListOf<String>()
        val r = exec(host).run(hiresGraph(64, 96), onWarn = { _, t -> warned += t })
        assertNull(r.error)
        assertEquals(0, host.ultrafixes)
        assertTrue(warned.joinToString(), warned.any { it.startsWith("Hires fix skipped: could not load") })
    }

    /** ⭐ Enlarge ×2 on a sampler with no Hires fix: its OWN output is the doubled picture, for the next node. */
    @Test
    fun enlargeDoublesTheSamplersOwnOutput() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        installUpscaler(ctx)
        val r = exec(RecordingHost()).run(graph(type = SdSampler.SD15_SWAP.name, params = mapOf(SdSampler.ENLARGE to "true")))
        assertNull(r.error)
        assertEquals(128, r.outputs["sample"]?.previewImage()?.w)
    }

    private fun installUpscaler(ctx: android.content.Context) {
        UpscalerCatalog.ALL.first().file(ctx).apply { parentFile?.mkdirs(); writeBytes(ByteArray(8) { 1 }) }
        UpscalerCatalog.refresh(ctx)
    }

    private fun hiresGraph(w: Int, h: Int) = Graph(
        listOf(
            Node("prompt", "core.prompt", mapOf("prompt" to "a cat", "negative" to "blurry")),
            Node(
                "sample", SdSampler.SD15.name,
                mapOf(
                    "model" to V1_MODEL, "width" to "$w", "height" to "$h",
                    "steps" to "4", "cfg" to "7.5", "seed" to "1", SdSampler.HIRES to "true",
                ),
                mapOf("prompt" to Source("prompt")),
            ),
        )
    )
}

/**
 * ⚠ Its own fake rather than [ExecutorTest]'s: what these tests assert is the
 * ARGUMENTS, and recording them in the shared one would add fields nothing else
 * reads.
 */
private class RecordingHost : OpHost {
    val resident = mutableSetOf<String>()
    var samples = 0
    var decodes = 0
    var encodes = 0
    var encodesText = 0
    var blends = 0

    val distinctConds = mutableSetOf<String>()
    var lastLatentHandle: String? = null
    var lastInpaintImage: ByteArray? = null
    var lastInpaintMask: ByteArray? = null
    var lastEncodeHandle: String? = null
    var lastSampleHandle: String? = null
    var lastEncodeSize: Pair<Int, Int>? = null
    var lastScheduler: String? = null
    var lastTemplate: Ops.TemplateInputs? = null
    var lastSeed: Int? = null
    val variations = mutableListOf<Ops.Variation?>()
    var blendA: String? = null
    var blendB: String? = null
    var lastEncodePng: ByteArray? = null
    var lastBlendMask: ByteArray? = null

    override suspend fun residentHandles(): Set<String> = resident.toSet()

    override suspend fun encodeText(prompt: String, negative: String): Ops.Result<Ops.Cond> {
        encodesText++
        val id = "cond_" + (prompt + "|" + negative).hashCode().toUInt().toString(16)
        distinctConds += id
        resident += id
        return Ops.Result.Ok(Ops.Cond(id, 77, 768, "neg", "pos", 129L, 130L))
    }

    override suspend fun vaeEncode(
        png: ByteArray, seed: Int, width: Int, height: Int,
    ): Ops.Result<Ops.Sampled> {
        encodes++
        lastEncodeSize = width to height
        lastEncodePng = png
        val id = "lat_enc_" + listOf(png.size, seed, width, height).joinToString("|")
            .hashCode().toUInt().toString(16)
        lastEncodeHandle = id
        resident += id
        return Ops.Result.Ok(Ops.Sampled(id, "sha_$id", 0, seed, 88L, 90L, 0, -1L, -1L))
    }

    override suspend fun sample(
        steps: Int, cfg: Double, seed: Int,
        width: Int, height: Int, latentHandle: String?, denoise: Double,
        scheduler: String, condHandle: String, aspect: String?,
        inpaintImage: ByteArray?, inpaintMask: ByteArray?,
        template: Ops.TemplateInputs?,
        variation: Ops.Variation?,
        onProgress: (Ops.Progress) -> Unit,
    ): Ops.Result<Ops.Sampled> {
        samples++
        lastLatentHandle = latentHandle
        lastInpaintImage = inpaintImage
        lastInpaintMask = inpaintMask
        lastScheduler = scheduler
        lastSeed = seed
        variations += variation
        lastTemplate = template
        val id = "lat_" + listOf(condHandle, steps, cfg, seed, width, height, latentHandle.orEmpty())
            .joinToString("|").hashCode().toUInt().toString(16)
        lastSampleHandle = id
        resident += id
        return Ops.Result.Ok(Ops.Sampled(id, "sha_$id", steps, seed, 100L, 101L, steps, 5L, 99L))
    }

    override suspend fun latentBlend(
        a: String, b: String, maskPng: ByteArray,
    ): Ops.Result<Ops.Blended> {
        blends++
        blendA = a
        blendB = b
        lastBlendMask = maskPng
        val id = "lat_mix_" + listOf(a, b).joinToString("|").hashCode().toUInt().toString(16)
        resident += id
        return Ops.Result.Ok(Ops.Blended(id, "sha_$id", "mask_sha", 50L))
    }

    override suspend fun vaeDecode(
        latentHandle: String, width: Int, height: Int,
    ): Ops.Result<Ops.Decoded> {
        decodes++
        if (latentHandle !in resident) return Ops.Result.Err(400, "unknown latent: $latentHandle")
        return Ops.Result.Ok(
            Ops.Decoded(solidPng(width, height, latentHandle.hashCode() or 0xFF000000.toInt()),
                "rgb_$latentHandle", 190L, 195L)
        )
    }

    // ⚠ A real 4x JPEG: the sampler's Hires fix decodes it.
    override suspend fun upscale(
        rgb: ByteArray, width: Int, height: Int, upscalerPath: String,
    ): Ops.Result<Ops.Upscaled> {
        val bmp = android.graphics.Bitmap.createBitmap(width * 4, height * 4, android.graphics.Bitmap.Config.ARGB_8888)
        val out = java.io.ByteArrayOutputStream()
        bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, out)
        return Ops.Result.Ok(Ops.Upscaled(out.toByteArray(), width * 4, height * 4, 1, 1))
    }

    var ultrafixes = 0
    var ultrafixRefuses = false

    override suspend fun ultrafix(
        png: ByteArray, width: Int, height: Int,
        prompt: String, negative: String, steps: Int, cfg: Double, seed: Int, denoise: Double,
        tileSize: Int, scheduler: String,
        onProgress: (Ops.Progress) -> Unit,
    ): Ops.Result<Ops.Decoded> {
        ultrafixes++
        if (ultrafixRefuses) return Ops.Result.Err(400, "ultrafix not supported by this backend")
        return Ops.Result.Ok(Ops.Decoded(solidPng(width, height, 0xFF00FF00.toInt()), "rgb_uf", 1L, 2L))
    }
}

private fun solidPng(w: Int, h: Int, color: Int): ByteArray {
    val bmp = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
    bmp.eraseColor(color)
    val out = java.io.ByteArrayOutputStream()
    bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)
    return out.toByteArray()
}
