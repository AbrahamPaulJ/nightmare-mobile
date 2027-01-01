package com.abrah.nightmare

import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.canvas.defaultWorkflow
import com.abrah.nightmare.canvas.img2imgWorkflow
import com.abrah.nightmare.canvas.inpaintWorkflow
import com.abrah.nightmare.canvas.runsOn
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * ⭐⭐ Every recipe must build nodes whose MODEL belongs to the node's own
 * FAMILY.
 *
 * ⚠⚠ This is the test the suite did not have on 2026-09-20, and the bug it
 * missed was found in thirty seconds by a person holding the phone: with
 * FLUX.2 selected, "Inpaint" built an `sd15.inpaint` node carrying
 * `flux2_klein_4b`. `samplerType` correctly fell back to SD 1.5 inpaint
 * because the DiT families have no inpaint type, and `ctxKeyParams`
 * independently returned `SelectedModel.id` — so the type and the model
 * disagreed. It still RENDERED (the backend takes the model it is handed),
 * which is exactly why nothing caught it; the tell was that the checkpoint
 * picker then refused to offer FLUX back, because a DiT model on an inpaint
 * node is a thing it deliberately hides.
 *
 * ⇒ The invariant is not "the inpaint recipe uses AbsoluteReality Inpaint".
 * It is **every recipe, every selected checkpoint, model family == node
 * family** — which is what stops the next family from re-introducing it.
 */
@RunWith(RobolectricTestRunner::class)
class RecipeModelTest {

    private val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()

    @Before
    @After
    fun reset() {
        SelectedModel.set(ctx, V1_MODEL)
    }

    /** The sampler node a recipe built, whichever recipe it was. */
    private fun samplerOf(w: com.abrah.nightmare.canvas.Workflow): Node =
        w.graph.nodes.first { it.type in IMAGE_SAMPLER_TYPES }

    private fun familyOfType(type: String): Family? =
        SdSampler.ALL.firstOrNull { it.name == type }?.family

    /**
     * ⭐ The whole invariant, over every catalogue entry × every recipe. A new
     * family or a new recipe is covered the day it is added.
     */
    @Test
    fun everyRecipeBuildsAModelOfItsOwnNodesFamily() {
        val recipes = listOf(
            "text to image" to ::defaultWorkflow,
            "image to image" to ::img2imgWorkflow,
            "inpaint" to ::inpaintWorkflow,
        )
        for (spec in ModelCatalog.builtIn) {
            SelectedModel.set(ctx, spec.id)
            for ((label, build) in recipes) {
                val node = samplerOf(build())
                val nodeFamily = familyOfType(node.type)
                assertNotNull("$label built an unknown sampler type ${node.type}", nodeFamily)
                val modelId = node.params["model"].orEmpty()
                val model = ModelCatalog.byId(modelId)
                assertNotNull(
                    "$label with ${spec.id} selected named a model the catalogue does not know: $modelId",
                    model,
                )
                assertEquals(
                    "$label with ${spec.id} selected built a ${node.type} node " +
                        "carrying $modelId, which is ${model!!.family}",
                    nodeFamily,
                    model.family,
                )
            }
        }
    }

    /**
     * ⚠ The exact reported case, kept as its own test so a failure names it:
     * a checkpoint whose family CANNOT inpaint, with the Inpaint recipe opened.
     *
     * ⭐ Z-Image, not FLUX.2, since 1.5.507. The original report was about
     * FLUX.2, but ABI 3 gave Klein a real `mask_image` and it now has an
     * inpaint type of its own — so the family that still has none is Z-Image,
     * and it is the one that must substitute. The INVARIANT is unchanged: the
     * recipe never builds a node whose model's family has no inpaint type.
     */
    @Test
    fun inpaintWithANonInpaintFamilySelectedSubstitutes() {
        val orphan = ModelCatalog.builtIn.firstOrNull { spec ->
            SdSampler.ALL.none { it.family == spec.family && it.inpaint }
        }
        assertNotNull("every family can inpaint — this test has nothing to check", orphan)
        SelectedModel.set(ctx, orphan!!.id)
        val node = samplerOf(inpaintWorkflow())
        val model = ModelCatalog.byId(node.params["model"].orEmpty())
        assertNotNull(model)
        assertTrue(
            "the inpaint recipe carried ${model!!.id}, whose family cannot inpaint, onto ${node.type}",
            SdSampler.ALL.any { it.family == model.family && it.inpaint },
        )
        // ⚠ And the node must be an inpaint node at all — falling back to a
        // plain sd15.sample would silently drop the mask the recipe wires in.
        assertTrue(
            "${node.type} is not an inpaint sampler",
            (SdSampler.ALL.first { it.name == node.type }).inpaint,
        )
    }

    /**
     * ⭐⭐ FLUX.2 is now an inpaint family, so the recipe must KEEP it rather
     * than substituting — the other half of the rule above, and the thing that
     * would silently regress if `flux2.inpaint` were ever dropped.
     */
    @Test
    fun inpaintKeepsFluxWhenFluxIsSelected() {
        val flux = ModelCatalog.builtIn.firstOrNull { spec ->
            spec.isDit && SdSampler.ALL.any { it.family == spec.family && it.inpaint }
        } ?: return
        SelectedModel.set(ctx, flux.id)
        val node = samplerOf(inpaintWorkflow())
        assertEquals(
            "the inpaint recipe substituted away from a DiT family that CAN inpaint",
            flux.id,
            node.params["model"].orEmpty(),
        )
        assertTrue((SdSampler.ALL.first { it.name == node.type }).inpaint)
    }

    /**
     * ⭐ The user's ask, 2026-09-20: prefer a checkpoint that is actually
     * downloaded, and on an inpaint node prefer a TRUE inpainting one.
     *
     * ⚠ Drives the [ModelCatalog.installedIds] cache directly rather than
     * writing 1 GB of fixture to disk — the cache is the only thing
     * `ctxKeyParams` reads, since a recipe has no `Context`.
     */
    @Test
    fun inpaintPrefersAnInstalledInpaintCheckpoint() {
        // ⚠ A family that cannot inpaint, so the recipe has to SUBSTITUTE and
        // the preference below is what picks the replacement. With FLUX.2
        // selected there is nothing to choose — it keeps its own checkpoint.
        val dit = ModelCatalog.builtIn.firstOrNull { spec ->
            SdSampler.ALL.none { it.family == spec.family && it.inpaint }
        } ?: return
        val inpaintSpec = ModelCatalog.builtIn.firstOrNull { it.isInpaint }
        assertNotNull("no true inpainting checkpoint in the catalogue", inpaintSpec)
        SelectedModel.set(ctx, dit.id)

        // Nothing installed: it still has to name a model of the right family.
        val bare = ModelCatalog.byId(samplerOf(inpaintWorkflow()).params["model"].orEmpty())
        assertNotNull("with nothing installed the recipe named no known model", bare)

        // ⚠ The inpaint checkpoint present, so it must win — even though the
        // catalogue lists plainer SD 1.5 entries before it.
        ModelCatalog.installedIds = listOf(inpaintSpec!!.id)
        try {
            val picked = samplerOf(inpaintWorkflow()).params["model"].orEmpty()
            assertEquals(
                "the inpaint recipe did not prefer the installed inpainting checkpoint",
                inpaintSpec.id,
                picked,
            )
        } finally {
            ModelCatalog.installedIds = emptyList()
        }
    }

    /**
     * ⭐⭐⭐ **The Use dialog may only offer a flow the model can RUN.**
     *
     * ⚠⚠ Reported from the phone 2026-09-20: *"z-image shouldnt have
     * inpaint"*. The dialog filtered on `usesCheckpoint`, which asks whether a
     * flow needs A checkpoint and never whether it can use THIS one — so Use
     * on Z-Image offered Inpaint, and Z-Image has no inpaint type.
     *
     * ⚠ Over the whole catalogue, not the two families that had the bug: the
     * next family added is covered the day it appears. The oracle is
     * [SdSampler.canInpaint], which is also what the checkpoint picker asks —
     * one rule, two surfaces.
     */
    @Test
    fun useOffersOnlyFlowsTheModelCanRun() {
        var sawInpaintCapable = false
        var sawInpaintIncapable = false
        for (spec in ModelCatalog.builtIn) {
            SelectedModel.set(ctx, spec.id)
            val offered = com.abrah.nightmare.canvas.RECIPES.filter { it.runsOn(spec) }
            // A flow that needs no checkpoint is never offered for one. ⚠ Remove background runs without one (BiRefNet),
            // and RMBG 3.0 opens the same flow with itself in it ([MatteTest]).
            for (r in offered.filterNot { spec.matte && it.id == com.abrah.nightmare.canvas.REMOVE_BG }) {
                assertTrue(
                    "${spec.id} was offered ${r.id}, which does not run on a checkpoint",
                    r.usesCheckpoint,
                )
            }
            val masked = offered.filter { r ->
                r.build().graph.nodes.any { (NODE_TYPES[it.type] as? SdSampler)?.inpaint == true }
            }
            // ⚠ A background remover runs Remove background only, though its family inpaints (RMBG 3.0, Fibo's, #179).
            if (SdSampler.canInpaint(spec.family) && !spec.matte) {
                sawInpaintCapable = true
                assertTrue(
                    "${spec.id} can inpaint but was offered no inpainting flow",
                    masked.isNotEmpty(),
                )
            } else {
                sawInpaintIncapable = true
                assertEquals(
                    "${spec.id} cannot inpaint but Use offered ${masked.map { it.id }}",
                    emptyList<String>(),
                    masked.map { it.id },
                )
            }
        }
        // ⚠⚠ Both halves must actually have been exercised, or a catalogue
        // that lost every DiT model would make this test pass by vacuum.
        assertTrue("no inpaint-capable family in the catalogue", sawInpaintCapable)
        assertTrue("no inpaint-incapable family in the catalogue", sawInpaintIncapable)
    }

    /**
     * ⚠ The DiT families by NAME, because a rule can be right in general while
     * the catalogue quietly stops containing the case that mattered. Z-Image,
     * Qwen 2.1 and Krea 2 inpaint since 2026-10-05 (masked img2img + the
     * composite); FLUX.2 since 2026-10-23 (crop, edit, paste back, `SdSampler.FLUX2_INPAINT`).
     */
    @Test
    fun theDitInpaintRegistry() {
        assertTrue("Z-Image lost its inpaint type", SdSampler.canInpaint(Family.ZIMAGE))
        assertTrue("Qwen 2.1 lost its inpaint type", SdSampler.canInpaint(Family.QWEN21))
        assertTrue("Krea 2 lost its inpaint type", SdSampler.canInpaint(Family.KREA2))
        assertTrue("FLUX.2 lost its inpaint type", SdSampler.canInpaint(Family.FLUX2))
        // ⭐ Fibo 2.0 since 1.6.451: Bria's grey mask, then the paste back (GitHub #179).
        assertTrue("Fibo 2.0 lost its inpaint type (GitHub #179)", SdSampler.canInpaint(Family.FIBO2))
        assertTrue("FLUX.1 lost its inpaint type (GitHub #183)", SdSampler.canInpaint(Family.FLUX1))
        assertTrue("SD 1.5 lost its inpaint type", SdSampler.canInpaint(Family.SD15))
    }

    /** ⭐⭐ FLUX.1 Fill dev (GitHub #183) runs only where there is a mask, and the Inpaint flow opens it at 1.0. */
    @Test
    fun fluxFillIsAnInpaintOnlyModel() {
        val fill = ModelCatalog.byId(ModelCatalog.FLUX1_FILL)!!
        assertTrue(fill.fill)
        assertEquals("flux1_dev", fill.partsFrom)
        // ⭐ Fill launches at BFL's guidance 30 (dit/114); FLUX.1 dev keeps the backend's 3.5.
        assertEquals("30", BackendProcess.ditGuidance(fill))
        assertEquals(null, BackendProcess.ditGuidance(ModelCatalog.byId("flux1_dev")))
        val offered = com.abrah.nightmare.canvas.RECIPES.filter { it.runsOn(fill) }.map { it.id }
        assertEquals("Use on Fill offers Inpaint only", listOf("inpaint"), offered)
        SelectedModel.set(ctx, fill.id)
        val node = samplerOf(inpaintWorkflow())
        assertEquals(SdSampler.FLUX1_INPAINT.name, node.type)
        assertEquals(fill.id, node.params["model"])
        assertEquals("1.0", node.params["denoise"])
        // ⚠ …and a text-to-image flow opened with Fill selected takes FLUX.1 dev, never the Fill model.
        val t2i = samplerOf(com.abrah.nightmare.canvas.defaultWorkflow())
        assertTrue("text to image ran on Fill: ${t2i.params["model"]}", t2i.params["model"] != fill.id)
        val dev = ModelCatalog.byId("flux1_dev")!!
        assertTrue("FLUX.1 dev still runs text to image", "txt2img" in com.abrah.nightmare.canvas.RECIPES.filter { it.runsOn(dev) }.map { it.id })
    }

    /**
     * ⭐⭐⭐ **A FLUX.2 node is born at denoise 1.0, and the recipes agree.**
     *
     * ⚠⚠ For Klein denoise is the MODE, not a strength: 1.0 is "edit" (the
     * base as a clean reference, full distilled schedule) and below 1.0 with a
     * reference wired is the combination that returns the input unchanged.
     * 0.65 came from the SD samplers, where it means something else.
     *
     * ⚠ The recipes are checked as well as the widget, because they used to
     * hardcode "0.65" — two magic numbers, and the node default would have
     * been silently overridden by the flow that opens it.
     */
    @Test
    fun fluxNodesAreBornAtDenoiseOne() {
        // ⭐ Every native EDIT family (FLUX.2, Qwen Image) — [Family.edit].
        assertEquals("1.0", SdSampler.defaultDenoise(Family.FLUX2))
        assertEquals("1.0", SdSampler.defaultDenoise(Family.QWEN21))
        for (f in Family.entries.filter { !it.edit }) {
            assertEquals(
                "$f should keep the ordinary img2img default",
                "0.65",
                SdSampler.defaultDenoise(f),
            )
        }
        // ⚠ …and through the recipe that actually opens, per family.
        for (spec in ModelCatalog.builtIn) {
            SelectedModel.set(ctx, spec.id)
            val node = samplerOf(img2imgWorkflow())
            // ⭐ MiniMax H3 Image has both flows (GitHub #149): its full strength is Image edit's, so Image to image is softer.
            val want = if (spec.family == Family.H3IMAGE) "0.65" else SdSampler.defaultDenoise(familyOfType(node.type)!!)
            assertEquals(
                "image to image on ${spec.id} built denoise ${node.params["denoise"]}",
                want,
                node.params["denoise"],
            )
        }
    }

    /**
     * ⭐⭐ **FLUX.2's edit is its own flow, named and placed for it.**
     *
     * Asked 2026-09-20. It began as per-family wording on the shared img2img
     * recipe and became a separate recipe the same day, because a Klein edit
     * belongs LATE in a list ordered by what a flow costs (`CLAUDE.md`) while
     * img2img on SD 1.5 belongs early — and one recipe cannot sit twice.
     */
    @Test
    fun fluxEditIsItsOwnFlowAfterUpscale() {
        val ids = com.abrah.nightmare.canvas.RECIPES.map { it.id }
        assertTrue("flux_edit is missing", "flux_edit" in ids)
        // ⚠⚠ The ORDER is the rule, so it is the thing asserted: after the
        // upscaler, before the video pair.
        assertTrue(
            "flux_edit is not after upscale: $ids",
            ids.indexOf("flux_edit") > ids.indexOf("upscale"),
        )
        assertTrue(
            "flux_edit is not before the video flows: $ids",
            ids.indexOf("flux_edit") < ids.indexOf("t2v"),
        )
        val edit = com.abrah.nightmare.canvas.RECIPES.first { it.id == "flux_edit" }
        assertEquals("Image edit", edit.label)
        // ⚠ The list is not filtered by device, so the card states its own
        // requirement — that sentence is the gate.
        assertTrue("the card does not say it is FLUX.2 only", edit.about.contains("FLUX.2"))
        // ⚠ The chip it names is the one `minArch` gates on, so the copy cannot
        // drift from the gate (it said "8 Elite" after the gate dropped to v75).
        val chip = com.abrah.nightmare.ui.archLabel(edit.minArch).removeSuffix("+")
        assertTrue("the card does not name $chip", edit.about.contains(chip))
    }

    /**
     * ⭐⭐ **Each of the two flows is offered to the right family, and only
     * one of them is offered to FLUX.2.**
     */
    @Test
    fun fluxIsOfferedTheEditAndNotImageToImage() {
        val flux = ModelCatalog.builtIn.first { it.family == Family.FLUX2 }
        val offered = com.abrah.nightmare.canvas.RECIPES.filter { it.runsOn(flux) }.map { it.id }
        assertTrue("FLUX.2 was not offered its edit", "flux_edit" in offered)
        assertTrue("FLUX.2 was still offered plain img2img", "img2img" !in offered)

        val sd = ModelCatalog.builtIn.first { it.family == Family.SD15 }
        val sdOffered = com.abrah.nightmare.canvas.RECIPES.filter { it.runsOn(sd) }.map { it.id }
        assertTrue("SD 1.5 lost image to image", "img2img" in sdOffered)
        assertTrue("SD 1.5 was offered the FLUX edit", "flux_edit" !in sdOffered)
    }

    /** ⭐ GitHub #149: MiniMax H3 Image is offered Image edit, at the size its edits need, AND Image to image, all at the size it starts at (TG-080). */
    @Test
    fun h3ImageIsOfferedBothPictureFlowsAtItsEditSize() {
        val h3 = ModelCatalog.byId("minimax_h3_image")!!
        val offered = com.abrah.nightmare.canvas.RECIPES.filter { it.runsOn(h3) }.map { it.id }
        assertTrue("$offered", "flux_edit" in offered && "img2img" in offered)
        SelectedModel.set(ctx, h3.id)
        for ((flow, size) in listOf(com.abrah.nightmare.canvas.fluxEditWorkflow() to "1536x1536", img2imgWorkflow() to "1536x1536",
            com.abrah.nightmare.canvas.defaultWorkflow() to "1536x1536")) {
            val n = samplerOf(flow)
            assertEquals(SdSampler.H3IMAGE.name, n.type)
            assertEquals(size, "${n.params["width"]}x${n.params["height"]}")
        }
    }

    /** ⭐ No picture model's Use offers the 14B text to video (the user, 2026-10-27); Flows and the 14B's Use still do. */
    @Test
    fun wan14TextToVideoIsNotOfferedOnPictureModels() {
        for (spec in ModelCatalog.builtIn.filter { it !in ModelCatalog.video }) {
            assertTrue("${spec.id} offered the 14B flow",
                com.abrah.nightmare.canvas.T2V14 !in com.abrah.nightmare.canvas.RECIPES.filter { it.runsOn(spec) }.map { it.id })
        }
        assertTrue(com.abrah.nightmare.canvas.RECIPES.any { it.id == com.abrah.nightmare.canvas.T2V14 })
    }

    /**
     * ⭐⭐⭐ **The edit flow builds FLUX nodes whatever is selected**, and
     * its node is called `edit`.
     *
     * ⚠⚠ Built with SD 1.5 selected on purpose: the card is FLUX-only, so
     * opening it must not quietly produce an SD flow under a FLUX name. That
     * is the same bug `everyRecipeBuildsAModelOfItsOwnNodesFamily` was written
     * for, in the other direction.
     */
    @Test
    fun theEditFlowIsFluxWhateverIsSelected() {
        SelectedModel.set(ctx, V1_MODEL)
        val w = com.abrah.nightmare.canvas.fluxEditWorkflow()
        val node = samplerOf(w)
        assertEquals("the edit node is not called edit", "edit", node.id)
        assertEquals(Family.FLUX2, familyOfType(node.type))
        val model = ModelCatalog.byId(node.params["model"].orEmpty())
        assertNotNull("the edit flow named an unknown checkpoint", model)
        assertEquals("the edit flow named a non-FLUX checkpoint", Family.FLUX2, model!!.family)
        // ⚠⚠ The wires and the layout follow the id, or the flow opens broken.
        val out = w.graph.nodes.first { it.type == "core.output" }
        assertEquals("the output is wired elsewhere", node.id, out.inputs["media"]?.node)
        assertTrue("the layout has no entry for ${node.id}", w.positions.containsKey(node.id))
        // ⚠ …and the canvas calls it an edit.
        assertEquals("FLUX.2 Image edit", (NODE_TYPES[node.type] as SdSampler).titleFor(node))
    }

    /**
     * ⚠⚠ Every recipe wire out of a node with SEVERAL outputs names its port: the executor
     * refuses a bare one rather than guess. Missed on 2026-10-14 when the Wan node gained
     * `last_frame` and every Wan flow stopped running; found on the phone, not here.
     */
    @Test
    fun everyWireFromAMultiOutputNodeNamesItsPort() {
        for (r in com.abrah.nightmare.canvas.RECIPES) {
            val g = r.build().graph
            for (n in g.nodes) for ((port, src) in n.inputs) {
                val from = g.byId[src.node] ?: continue
                val outs = NODE_TYPES[from.type]?.outputs?.size ?: continue
                if (outs > 1) assertNotNull("${r.id}: ${n.id}.$port <- ${src.node}", src.port)
            }
        }
    }

    /** ⭐ GitHub #100: Inpaint's picker and the Use dialog ask [SdSampler.canInpaint], and MOSS had no inpaint type. */
    @Test
    fun mossOpensTheInpaintFlowOnItsOwnSampler() {
        assertTrue(SdSampler.canInpaint(Family.MOSS))
        assertEquals("moss.inpaint", SdSampler.typeFor(Family.MOSS, inpaint = true))
        val spec = ModelCatalog.byId("moss_image")!!
        val recipe = com.abrah.nightmare.canvas.RECIPES.first { it.id == "inpaint" }
        assertTrue(recipe.runsOn(spec))
        SelectedModel.set(ctx, spec.id)
        val node = inpaintWorkflow().graph.nodes.single { (NODE_TYPES[it.type] as? SdSampler)?.inpaint == true }
        assertEquals("moss.inpaint", node.type)
        assertEquals("moss_image", (NODE_TYPES[node.type] as SdSampler).effectiveParams(node)["model"])
    }

    /** ⭐ (Abraham, 2027-01-01) Why are the Krea 2 edits offered in Text to image? They are Krea 2 Turbo with an edit LoRA on it. */
    @Test
    fun theKreaEditsAreNotOfferedInTextToImage() {
        fun flows(id: String) = com.abrah.nightmare.canvas.RECIPES.filter { it.runsOn(ModelCatalog.byId(id)!!) }.map { it.id }
        for (id in listOf(ModelCatalog.KREA2_EDIT, ModelCatalog.KREA2_IDENTITY)) {
            assertFalse(id, "txt2img" in flows(id)); assertTrue(id, "flux_edit" in flows(id))
            SelectedModel.set(ctx, id)
            val w = com.abrah.nightmare.canvas.defaultWorkflow()
            assertEquals("its card opens on Krea 2 itself", ModelCatalog.KREA2_TURBO, samplerOf(w).params["model"])
            assertEquals(SdSampler.KREA2.name, samplerOf(w).type)
            assertEquals("with a prompt for a new picture", ModelCatalog.byId(ModelCatalog.KREA2_TURBO)!!.starterPrompt, w.graph.nodes.first { it.type == "core.prompt" }.params["prompt"])
            assertEquals("the control: Image edit keeps it", id, samplerOf(com.abrah.nightmare.canvas.fluxEditWorkflow()).params["model"])
        }
        for (id in listOf("flux2_klein_4b", "ideogram_46_dev", ModelCatalog.KREA2_TURBO)) assertTrue("$id does both", "txt2img" in flows(id))
        assertFalse(SdSampler.listed(Family.KREA2_EDIT, pictureWired = false, current = false))
        assertTrue("a saved flow keeps the one it has", SdSampler.listed(Family.KREA2_EDIT, pictureWired = false, current = true))
        assertTrue(SdSampler.listed(Family.KREA2_EDIT, pictureWired = true, current = false))
        assertTrue(SdSampler.listed(Family.FLUX2, pictureWired = false, current = false))
    }
}
