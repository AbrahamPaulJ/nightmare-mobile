package com.abrah.nightmare.canvas

import com.abrah.nightmare.Graph
import com.abrah.nightmare.ModelCatalog
import com.abrah.nightmare.Node
import com.abrah.nightmare.SelectedModel
import com.abrah.nightmare.R
import com.abrah.nightmare.sources

/**
 * The context-key params every backend node in a recipe carries.
 *
 * ⚠⚠ A function, evaluated per build, for the same reason the recipes are
 * ([RECIPES]): it reads [SelectedModel]. ⚠ And the SIZE comes from the model
 * too, not from a `"512"` beside each node -- `sdxl` and `anima` force 1024
 * inside the backend's request parser whatever the client sends, so a recipe
 * carrying a hardcoded 512 would render 1024 in silence on the first non-SD1.5
 * family. `docs/MODELS.md` §3 step 3.
 */
/**
 * ⭐⭐ The sampler type a recipe should build, for the checkpoint in use.
 *
 * ⚠⚠ A recipe cannot name `"sd15.sample"` as a literal since the fork of
 * 2026-09-15: opening "Text to image" with an SDXL checkpoint selected would
 * build a node of the wrong family, which refuses to run rather than rendering.
 * ⇒ The family comes from [SelectedModel], exactly as `model` and the size do.
 */
private fun samplerType(
    inpaint: Boolean = false,
    family: com.abrah.nightmare.Family = SelectedModel.spec.family,
): String = com.abrah.nightmare.SdSampler.typeFor(family, inpaint)

/**
 * ⚠⚠⚠ **The model must match the TYPE this recipe is building, not the
 * selection.** [samplerType] already falls back to SD 1.5 inpaint when the
 * selected family has no inpaint type (the DiT ones), but this function used
 * to hand back `SelectedModel.id` regardless — so opening Inpaint with FLUX.2
 * selected built an `sd15.inpaint` node carrying `flux2_klein_4b`. It rendered
 * nothing useful, and the picker then (correctly) refused to offer FLUX back,
 * which is how it was found from the phone on 2026-09-20.
 *
 * ⚠⚠ The rule already existed — [com.abrah.nightmare.SdSampler.defaultModel]
 * has honoured it since the node rework: *the selected checkpoint when it
 * belongs to this family, that family's entry otherwise.* A dragged-out node
 * obeyed it and a recipe did not, which is the N−1-of-N failure
 * `CLAUDE.md` warns about. This is the same rule, with one addition:
 *
 * ⭐ **Prefer one that is INSTALLED** ([ModelCatalog.installedIds]). The
 * user's ask, 2026-09-20: opening Inpaint should land on AbsoluteReality
 * Inpaint when it is downloaded rather than on the catalogue's first SD 1.5
 * entry, which may be a 1 GB download away. ⚠ A true inpaint checkpoint wins
 * over a plain one of the same family, since the node is an inpaint node.
 */
private fun ctxKeyParams(
    inpaint: Boolean = false,
    /**
     * ⭐ The family this recipe is FOR, when it is not the selected one — a
     * flow that exists only for FLUX.2 ([fluxEditWorkflow]) builds FLUX nodes
     * whatever the user last selected, and the branch below then picks that
     * family's installed checkpoint for it.
     */
    want: com.abrah.nightmare.Family = SelectedModel.spec.family,
): Map<String, String> {
    val type = samplerType(inpaint, want)
    val sampler = com.abrah.nightmare.SdSampler.ALL.firstOrNull { it.name == type }
    val family = sampler?.family ?: want

    // ⚠ The SELECTED size, not the model's native one, WHEN the family
    // matches. A recipe builds NEW nodes, and a new node is born at the size
    // the user last chose for this checkpoint (`SelectedModel.res`) -- opening
    // a recipe at 512 while the picker said 768x512 would silently retarget
    // their whole graph back. ⚠⚠ When the family does NOT match, that size
    // belongs to another family entirely (a DiT 1024 on an SD 1.5 node), so
    // the chosen model's own native size is the only sane answer.
    // ⚠ A background remover is never an ordinary flow's model ([ModelSpec.matte]).
    // ⚠ …and a Fill model only on an inpaint node ([ModelSpec.fill]).
    if (SelectedModel.spec.family == family && !SelectedModel.spec.matte && (inpaint || !SelectedModel.spec.fill)) {
        val res = SelectedModel.res
        return mapOf(
            "model" to SelectedModel.id,
            "width" to res.width.toString(),
            "height" to res.height.toString(),
        )
    }

    val ofFamily = ModelCatalog.all.filter { it.family == family && !it.matte && (inpaint || !it.fill) }
    val installed = ofFamily.filter { it.id in ModelCatalog.installedIds }
    // ⚠ `installed` is empty before `refreshInstalled` has run, and also when
    // the user genuinely has none of this family; both degrade to the
    // catalogue order rather than to no model at all.
    val pool = installed.ifEmpty { ofFamily }
    val pick = (if (inpaint) pool.firstOrNull { it.isInpaint || it.fill } else null)
        ?: pool.firstOrNull()
        ?: return mapOf("model" to SelectedModel.id)
    val res = pick.bornAt
    return mapOf(
        "model" to pick.id,
        "width" to res.width.toString(),
        "height" to res.height.toString(),
    )
}

/**
 * ⭐⭐ The prompt node's text: the SELECTED checkpoint's own, never a literal.
 *
 * ⚠⚠ A recipe carried `"a cat on grass"` for txt2img and a bare quality tag
 * for the other two, which is a prompt tuned for whatever model happened to be
 * selected the day it was typed. The catalogue has carried a per-model prompt
 * and negative since it was written (`ModelCatalog.ModelSpec.prompt`, copied
 * from upstream) and nothing read them: an anime checkpoint opened on a
 * photographic prompt with a photographic negative. The user's ask, 2026-09-12.
 *
 * ⚠ A function, per build, for the reason [ctxKeyParams] is one: it reads
 * [SelectedModel].
 *
 * ⚠⚠ [com.abrah.nightmare.ModelSpec.starterPrompt], not `prompt`: an
 * IMPORTED model carries no text of its own, and a recipe reading the raw field
 * opened it on a blank box. The fallback is the FAMILY's general-purpose pair
 * ([com.abrah.nightmare.Family.prompt]) -- quality tags with no subject, so
 * nothing has to be deleted before typing. The user's ask, 2026-09-15.
 *
 * ⚠ [com.abrah.nightmare.PromptNode]'s widgets default the same way, for a
 * node dragged from the palette.
 */
private fun promptParams(spec: com.abrah.nightmare.ModelSpec = SelectedModel.spec): Map<String, String> = mapOf(
    "prompt" to spec.starterPrompt,
    "negative" to spec.starterNegative,
)

/** ⭐ The family Text to image opens on: the selected one, and Krea 2 itself for an editor made of it ([com.abrah.nightmare.SdSampler.editsOnly]). */
private fun textFamily(): com.abrah.nightmare.Family =
    SelectedModel.spec.family.let { if (com.abrah.nightmare.SdSampler.editsOnly(it)) com.abrah.nightmare.Family.KREA2 else it }

/** ⭐ …and the model whose starting prompt it has. */
private fun textSpec(): com.abrah.nightmare.ModelSpec =
    if (textFamily() == SelectedModel.spec.family) SelectedModel.spec
    else ModelCatalog.byId(ctxKeyParams(want = textFamily()).getValue("model")) ?: SelectedModel.spec

/**
 * The workflow the app opens with.
 *
 * ⚠⚠ ONE definition, two callers: the canvas screen's Run button and the
 * headless `canvas_run` op both use this. A screen that ran a graph the
 * headless check could not reproduce would make every device report
 * unattributable — the two would drift the first time either was edited.
 *
 * ⚠ Built-ins only. A default that used plugin nodes would fail to open on a
 * device with no packs pushed, which is every device except this one.
 */
fun defaultWorkflow(): Workflow = Workflow(
    Graph(
        listOf(
            // ⭐ THE prompt, and it carries TEXT (docs/ARCHITECTURE.md §5.7).
            // First in the chain because it is the first thing anyone changes.
            Node("prompt", "core.prompt", params = promptParams(textSpec())),
            Node(
                "generate", samplerType(family = textFamily()),
                params = ctxKeyParams(want = textFamily()) + mapOf(
                    // ⚠⚠ **No `steps` here, deliberately** -- the node's own
                    // default (20) applies, which is DreamUI's default too.
                    //
                    // This recipe carried `steps = 8`, a fast-first-render
                    // choice made when the only family was SD 1.5 at 512. On
                    // SDXL at 1024 it is a badly undercooked denoise, and it
                    // does not look soft -- it looks BROKEN: rainbow speckle
                    // over the whole frame. Reported from the phone as
                    // "blurry, bad quality" on epiCRealism XL, and measured
                    // there at one seed, 2026-09-09: 8 steps 12 s and unusable,
                    // 20 steps 24 s and clean, 30 steps 38 s and cleaner still.
                    //
                    // ⇒ A default tuned for one family's cost is a trap for the
                    // next one. 20 is the value both families are known good at.
                    //
                    // ⚠⚠ And **no `cfg` either, for exactly the same reason** --
                    // it sat here as a literal 7.5 one line below that warning
                    // until 2026-09-10. A DISTILLED checkpoint publishes cfg
                    // 1.5, and 7.5 does not fail on one: it renders burnt and
                    // oversaturated, which reads as a bad conversion. The
                    // sampler node now defaults both from the MODEL
                    // (`ModelSpec.steps`/`cfg`), so a recipe that named either
                    // would override the checkpoint that knows better.
                    // ⭐ 0, so Run gives a NEW picture each time rather than
                    // the cached one. A fixed seed is opt-in, for when a
                    // render is worth reproducing.
                    "seed" to "0",
                ),
                inputs = sources("prompt" to "prompt"),
            ),
            // ⭐ The end of the flow: it shows the picture and keeps it. The
            // sampler draws its own render too -- this is what says "THIS one is
            // the deliverable", which is what it is for in a chain.
            Node("output", "core.output", inputs = sources("media" to "generate")),
        )
    ),
    // ⚠ One feeder, so the prompt sits alone in the left column and the
    // sampler hangs just under it. [flowLayout] owns every number.
    flowLayout("prompt", "generate", "output"),
)

/**
 * ⭐⭐⭐ **The shape every recipe is laid out in** — the feeders down the LEFT,
 * the renderer in the middle, the output on the right.
 *
 * ⚠⚠ Arranged by hand on the phone and screenshotted, 2026-09-15: *"prompt and
 * image nodes at same side so that the wires dont cross, the wires look clean,
 * and all nodes fit on the screen — just do like this one for all default
 * workflows"*. This function is that arrangement generalised, and it
 * generalises because every recipe here is the SAME shape: N feeders into one
 * renderer into one output.
 *
 * ⚠⚠ It replaces the diagonal of 2026-09-13, and the reason is the one thing
 * a diagonal cannot do: it put `prompt` and `photo` in different COLUMNS, so
 * the prompt's wire had to cross the photo's to reach a sampler whose `prompt`
 * port sits above its `image` port. Stacking the feeders in one column in PORT
 * ORDER makes that crossing impossible rather than merely unlikely.
 *
 * ⚠⚠⚠ What the diagonal got right is kept: a wire must point FORWARD, and
 * an output port sits on a node's right edge while an input sits on the next
 * one's left edge. So each column starts clear of the WIDEST node in the column
 * before it — [WORKER_X] past a 380-wide prose node, [OUTPUT_X] past a 190-wide
 * renderer. A column narrower than the node feeding it draws a backward wire
 * even though the node is further right.
 *
 * ⚠ Nothing here knows a node's HEIGHT (a prompt node is ~300 units, a photo
 * ~140), so the vertical numbers are clearances chosen against the tallest of
 * them rather than a stack. That is also why the columns must not overlap in x:
 * a node that grows a picture or a third prose line then cannot collide with a
 * neighbour.
 *
 * @param ids feeders first, then the renderer, then the output. ⚠ The feeders
 *   must be in the renderer's own PORT order — prompt before image — or the
 *   wires cross again.
 */
private fun flowLayout(vararg ids: String, step: Float = FEED_STEP_Y): Map<String, Pt> {
    // ⭐⭐⭐ **TWO nodes is a feeder and an output, with no worker between
    // them** — the Upscale flow since `image.upscale` was deleted (2026-09-22).
    //
    // ⚠⚠ Without this branch `dropLast(2)` leaves NO feeder, the picture
    // node is laid out as the worker, and the whole graph starts at
    // `TOP - FEED_STEP_Y / 2 + WORKER_DROP` — 350 instead of 500. At the scale a
    // two-node graph fits at, that is 97dp from the top of the screen and the
    // floating top bar is drawn over the first node. Caught by
    // `CanvasStateTest.aFittedViewPutsEveryRecipeOnScreen`, which is exactly
    // what that test is for.
    //
    // ⚠ The output goes in the WORKER column, not the output one: with
    // nothing in between, a wire crossing two empty columns is just a long wire.
    if (ids.size == 2) return mapOf(
        ids[0] to Pt(LEFT, TOP),
        ids[1] to Pt(WORKER_X, TOP + OUTPUT_DROP),
    )
    val feeders = ids.dropLast(2)
    val worker = ids[ids.size - 2]
    val output = ids.last()
    // ⭐ The renderer sits BETWEEN its feeders, which is what keeps both wires
    // short and stops either of them travelling past a node.
    val middle = TOP + (feeders.size - 1) * step / 2f
    return buildMap {
        feeders.forEachIndexed { i, id -> put(id, Pt(LEFT, TOP + i * step)) }
        put(worker, Pt(WORKER_X, middle + WORKER_DROP))
        put(output, Pt(OUTPUT_X, middle + WORKER_DROP + OUTPUT_DROP))
    }
}

/**
 * ⚠⚠⚠ **The clearance under the floating top bar, and it is a WORLD
 * number on purpose.**
 *
 * The bar is drawn over the canvas and is up to four rows — nav, views (Agent · Nodes · Graph,
 * 2026-10-08), flow name, load line — which is ~170dp. A recipe opens at the scale `CanvasState.fitted`
 * picks (~0.32 for the shape below), so the clearance on screen is `TOP * scale`
 * dp on every device: the density cancels, which is why this is not an offset
 * applied to the viewport. `Viewport.offset` is in device PIXELS and nothing
 * that can see the density is in a position to set it.
 *
 * ⚠⚠ It was 120 while recipes opened at ~1x. At 0.32 that is 38dp, and the
 * prompt node's title was drawn underneath the model name — which is the exact
 * bug the 120 was chosen to fix, reappearing because the ZOOM changed and the
 * two numbers were never re-checked together.
 */
private const val TOP = 720f

/**
 * ⭐ [positions] moved so the graph's top-left node sits where a recipe's first
 * node does — so the fit [CanvasState.withView] gives a recipe frames it too.
 * ⚠ Layout only; wires and params are untouched.
 */
fun layoutAtRecipeOrigin(positions: Map<String, com.abrah.nightmare.canvas.Pt>): Map<String, com.abrah.nightmare.canvas.Pt> {
    if (positions.isEmpty()) return positions
    val dx = LEFT - positions.values.minOf { it.x }
    val dy = TOP - positions.values.minOf { it.y }
    return positions.mapValues { (_, p) -> com.abrah.nightmare.canvas.Pt(p.x + dx, p.y + dy) }
}

private const val LEFT = 24f

/**
 * ⚠⚠ Clear of a PROMPT node, not of a photo one. A prompt is born with two
 * prose boxes and their captions, up to ~350 units tall at the smallest text, and it
 * is always the first feeder — so the second feeder is placed below that, not below
 * the short node it happens to be. ⚠ At a larger text the cards slide ([slid]).
 */
private const val FEED_STEP_Y = 380f

/** ⭐ [FEED_STEP_Y] for a flow whose own [prompt] is longer than any model's. */
private fun feedStep(prompt: String): Float = maxOf(
    FEED_STEP_Y,
    layout(
        Workflow(Graph(listOf(Node("prompt", "core.prompt", params = mapOf("prompt" to prompt, "negative" to "")))), emptyMap()),
        com.abrah.nightmare.NODE_TYPES, text = CanvasTextSize.SMALLEST.scale,
    ).single().height + 30f,
)

/**
 * ⚠ Past the 380-wide prose column, with a gap a wire can be seen in.
 *
 * ⚠⚠ The gaps were trimmed (140 → 110, 130 → 100) on 2026-09-15 for one
 * reason: this layout's total WIDTH is what sets the opening zoom, and every
 * unit of gap is a unit the whole graph has to shrink by to fit a phone. Air
 * between columns that costs legibility in the nodes is a bad trade.
 */
private const val WORKER_X = LEFT + Sizes.PROSE_NODE_WIDTH + 110f

/** ⚠ Past the 190-wide renderer. See [WORKER_X] on why the gap is this tight. */
private const val OUTPUT_X = WORKER_X + Sizes.NODE_WIDTH + 100f

/**
 * ⚠ The renderer hangs slightly BELOW the midpoint of its feeders rather than
 * on it: its `prompt` port is near its top, so a centred node would send the
 * first wire faintly upwards.
 */
private const val WORKER_DROP = 40f

/** ⚠ And the output below the renderer again, so its wire reads as forward. */
private const val OUTPUT_DROP = 240f

/**
 * A graph a user can start from.
 *
 * ⚠ Built-ins only, for the same reason [defaultWorkflow] is: a recommended
 * workflow that needed a plugin pack would fail to open on any device that has
 * not been handed one, which is every device but the developer's.
 */
data class Recipe(
    val id: String,
    val label: String,
    val about: String,
    val build: () -> Workflow,
    /**
     * ⭐⭐ Whether this flow runs on a CHECKPOINT.
     *
     * ⚠⚠ The video flows and the upscaler do not: they load their own weights
     * and bind no [com.abrah.nightmare.ContextKey] at all. Offering them when a
     * user has just picked a checkpoint is offering flows that will ignore the
     * choice they made — reported 2026-09-15 as the Use dialog showing every
     * flow.
     */
    val usesCheckpoint: Boolean = true,
    /**
     * ⭐⭐ **The families this flow is FOR**, or null for all of them.
     *
     * ⚠⚠ It replaced a per-family wording map on 2026-09-20, the same day
     * that map was added. The map let one recipe read "Image edit" on FLUX.2
     * and "Image to image" elsewhere, which was the right label and the wrong
     * shape: a Klein edit belongs LATE in the list (it wants an 8 Elite and
     * 6.2 GB) while img2img on SD 1.5 belongs early, and one recipe cannot sit
     * in two places. ⇒ Two recipes, each where it belongs.
     */
    val families: Set<com.abrah.nightmare.Family>? = null,
    /**
     * ⭐⭐⭐ **The HTP arch this flow needs**, 0 for anything.
     *
     * ⚠⚠ **Rule changed 2026-09-20, at the user's ask, hours after it was
     * written the other way.** `CLAUDE.md` said the Flows list is not
     * filtered and a flow that cannot run here says so in its own `about`
     * line — which is what the video pair had always done. It is not enough:
     * a card that reads like an offer, opens, builds a graph and then fails
     * at Run spends a person's time to tell them something the app knew
     * before they tapped. ⇒ The card is still SHOWN, with its reason, and
     * cannot be opened — the pattern the Models tab already uses for a
     * checkpoint this chip cannot load ("Unsupported", `docs/UI.md` §8.1).
     *
     * ⚠ Hidden would be worse than disabled here: this is a whole feature,
     * not a knob, and someone comparing phones should see that the app has it.
     */
    val minArch: Int = 0,
    /** ⭐ A lower floor on the chips without fp16 alone, its model's ([com.abrah.nightmare.Build.noFp16MinArch]); 0 for none. */
    val noFp16MinArch: Int = 0,
    /**
     * ⭐ A heading the Flows list draws above the first card of a run of
     * recipes sharing it — "Advanced" (the user's call, 2026-10-01). ⚠ Not an
     * ordering: [RECIPES] still IS the order, so a section is contiguous there.
     */
    val section: String? = null,
    @androidx.annotation.StringRes val labelRes: Int? = null,
    @androidx.annotation.StringRes val aboutRes: Int? = null,
    /**
     * ⭐ Offered by a picture model's Use and the flow swap ([runsOn]). False for [T2V14]: every picture model can
     * make its first frame, but offering a 17 GB video flow on each was "a bit of a stretch" (the user, 2026-10-27).
     * It stays in Flows and on the Wan 14B's own Use.
     */
    val offeredPerModel: Boolean = true,
    /**
     * ⭐ A flow with a route off the NPU, so it opens on a chip with no Snapdragon NPU: the five SD 1.5 models
     * ([com.abrah.nightmare.ModelCatalog.SD15_CPU_BYTES]) or an imported MNN model renders it on the GPU or CPU on any chip (`docs/MODELS.md`, a MediaTek tester, Saved #7881-7883).
     * Everything else here needs the NPU.
     */
    val anyChip: Boolean = false,
    /**
     * ⭐ The model that opens this flow on an 8 Gen 1 through HexAnima's kernels ([com.abrah.nightmare.HexAnima.wants]), below
     * [minArch], while Settings' switch is on; null for none.
     */
    val gen1Model: String? = null,
    /** ⭐ The models that open this flow on a v73 chip, below [minArch], each on the chips it names ([com.abrah.nightmare.ModelSpec.namedOnV73]); the first is the one it starts with. */
    val v73Models: List<String> = emptyList(),
    /**
     * ⭐ The models this flow renders with, one of which must run here ([modelHere]), where the chip's generation alone does not
     * answer: the 14B also needs the 12 GB class. Null where [minArch] is the whole answer. ⚠ A function: imports come and go.
     */
    val models: (() -> List<com.abrah.nightmare.ModelSpec>)? = null,
    /** ⭐ [aboutRes] there: what it says of other phones' models and lengths is not true on one. */
    @androidx.annotation.StringRes val gen1AboutRes: Int? = null,
    /** ⭐ The one line that stays on its card, what a run costs; [aboutRes] is behind the (i) (the user, 2026-12-28). */
    @androidx.annotation.StringRes val costRes: Int? = null,
    /** ⭐ A flow whose model is a tool, not in the catalogue: its own answer for this phone ([com.abrah.nightmare.three.Trellis.offeredOn]), with [minArch] as the floor its badge names. */
    val offeredOn: ((com.abrah.nightmare.DeviceProbe.Caps) -> Boolean)? = null,
) {

    /** ⭐ What this flow says of itself on this phone. */
    fun aboutOn(caps: com.abrah.nightmare.DeviceProbe.Caps = com.abrah.nightmare.DeviceProbe.caps()): Int? =
        gen1AboutRes?.takeIf { gen1RunsOn(caps) } ?: aboutRes

    /** ⭐ Open here through [gen1Model] alone. */
    fun gen1RunsOn(caps: com.abrah.nightmare.DeviceProbe.Caps): Boolean =
        gen1Model != null && !caps.supportsArch(minArch) &&
            com.abrah.nightmare.HexAnima.wants(com.abrah.nightmare.ModelCatalog.byId(gen1Model), caps)

    /** ⭐ Open here through [v73Models] alone, so only those are offered it ([opensWith]). */
    fun v73RunsOn(caps: com.abrah.nightmare.DeviceProbe.Caps): Boolean = v73Here(caps).isNotEmpty()

    /** ⭐ Those of [v73Models] this phone can run. */
    fun v73Here(caps: com.abrah.nightmare.DeviceProbe.Caps): List<com.abrah.nightmare.ModelSpec> = v73Specs(caps).filter { it.buildFor(caps) != null }

    /** ⭐ ...and those its chip can: with too little RAM the flow is closed, and the RAM is the reason ([flowRefusal]). */
    fun v73Specs(caps: com.abrah.nightmare.DeviceProbe.Caps): List<com.abrah.nightmare.ModelSpec> =
        if (v73Models.isEmpty() || caps.supportsArch(minArch)) emptyList()
        else v73Models.mapNotNull { com.abrah.nightmare.ModelCatalog.byId(it) }.filter { it.namedOnV73(caps) }

    /**
     * ⚠⚠⚠ **An UNKNOWN chip is offered the flow.** Gating on
     * `arch < minArch` alone would hide FLUX and video from every phone no
     * table recognises, because an unrecognised chip reads as the v68 floor
     * — which is the exact shape of the Snapdragon 8 Gen 5 report
     * ([com.abrah.nightmare.DeviceProbe.Caps.known], `docs/DEVICES.md`).
     */
    // ⭐ ...but a chip KNOWN to have no NPU for us runs only what needs none ([anyChip], [DeviceProbe.Caps.noNpu]).
    fun runsOnDevice(caps: com.abrah.nightmare.DeviceProbe.Caps): Boolean =
        if (caps.noNpu) anyChip else !caps.known || (chipOpen(caps) && modelHere(caps) && offeredOn?.invoke(caps) != false)

    /** ⭐ The chip's half of [runsOnDevice]. */
    fun chipOpen(caps: com.abrah.nightmare.DeviceProbe.Caps): Boolean =
        minArch == 0 || caps.supportsArch(floorOn(caps)) || !caps.known || gen1RunsOn(caps) || v73RunsOn(caps)

    /** ⭐ Closed here for its models alone, though its chip floor counts this phone in ([com.abrah.nightmare.ModelSpec.closedOnSChip]). */
    fun closedOnSChip(caps: com.abrah.nightmare.DeviceProbe.Caps): Boolean =
        !runsOnDevice(caps) && chipOpen(caps) && models?.invoke()?.any { it.closedOnSChip(caps) } == true

    /** ⭐ ...and the model's: one of [models] has a build here. ⚠ An import has no builds to ask, so having one counts. */
    private fun modelHere(caps: com.abrah.nightmare.DeviceProbe.Caps): Boolean =
        models?.invoke()?.any { it.isCustom || it.buildFor(caps) != null } ?: true

    /** ⭐ The arch this flow asks of [caps]: what gates it and what its badge says. */
    fun floorOn(caps: com.abrah.nightmare.DeviceProbe.Caps): Int =
        if (noFp16MinArch > 0 && caps.noNpuFp16) noFp16MinArch else minArch

    /** ⚠ Null families means every family; an entry restricts it. */
    fun servesFamily(family: com.abrah.nightmare.Family?): Boolean =
        families == null || family in families
}

/**
 * ⚠ The text node is called **`prompt`**, not `text`.
 *
 * A node's id is its title on the canvas, and "text" named the DATA TYPE where
 * every other node in these recipes is named for its job (`sample`, `decode`,
 * `frame`, `mask`). The thing a person is looking for when they open one of
 * these is where to type the prompt. The user's call, 2026-09-11.
 *
 * ⚠ A saved workflow keeps whatever ids it was written with. ✅ But a node
 * dragged from the palette is born `prompt` too since 2026-09-12 — its id comes
 * from the type's LABEL, and `sd.clip_encode` is labelled `prompt`
 * (`LABEL_OVERRIDES`).
 */

/** ⭐ Image edit's models on a v73 chip ([Recipe.v73Models]). */
private const val FIBO_EDIT = "fibo2_edit_turbo"
private const val IDEOGRAM46_EDIT = com.abrah.nightmare.MossModes.IDEOGRAM_THREE
private const val KREA_EDIT = com.abrah.nightmare.ModelCatalog.KREA2_EDIT
private const val KREA_IDENTITY = com.abrah.nightmare.ModelCatalog.KREA2_IDENTITY

/** ⭐ What the two Advanced flows render with ([Recipe.models]): no SD 1.5 Swap model of ours runs on an 8 Gen 1, 7+ Gen 3 or 8s Gen 3; an import may. */
private val SWAP_MODELS = { com.abrah.nightmare.ModelCatalog.all.filter { it.family == com.abrah.nightmare.Family.SD15_SWAP } }

/**
 * ⭐ The recommended workflows.
 *
 * ⚠ Functions, not values: they read [SelectedModel], so a recipe evaluated once
 * at class-init would pin whichever model happened to be selected at app start.
 */
/**
 * ⭐⭐⭐ **Whether [spec] can actually run this recipe** — the filter the
 * Use dialog offers flows through.
 *
 * ⚠⚠ `usesCheckpoint` alone was the old test and it is not enough: it
 * asks "does this flow need A checkpoint", never "can it use THIS one".
 * Pressing Use on Z-Image therefore offered Inpaint, and Z-Image has no
 * inpaint type — reported 2026-09-20.
 *
 * ⚠ The inpaint-ness is DERIVED from the built graph rather than declared
 * on the recipe, so a recipe that gains or loses a mask cannot leave a stale
 * flag behind. Safe to build here: these graphs are four or five nodes, and
 * [SdSampler.typeFor] keeps a type's inpaint-ness whatever family is
 * selected while it builds.
 */
/**
 * ⭐ One choice in Swap flow ([com.abrah.nightmare.HarnessViewModel.swapFlows]):
 * a recipe this flow's model runs, whether it takes a picture (a text-to-image one is what
 * Remove input swaps to), and whether it is the flow open now.
 */
data class SwapFlow(
    val recipe: Recipe, val takesPicture: Boolean, val current: Boolean,
    private val find: () -> List<SwapLoss> = { emptyList() },
) {
    /**
     * ⭐ What on the canvas would not come along to THIS flow ([swapDrops]); picking it asks first when there is any. ⚠ Found when it is
     * read: it tries the swap, and the list is made again on every letter typed into a prompt.
     */
    val drops: List<SwapLoss> by lazy(LazyThreadSafetyMode.NONE) { find() }
}

fun Recipe.runsOn(spec: com.abrah.nightmare.ModelSpec): Boolean {
    // ⭐ A background remover runs Remove background and nothing else; no picture model runs that one ([ModelSpec.matte]).
    if (spec.matte || id == REMOVE_BG) return spec.matte && id == REMOVE_BG
    if (!usesCheckpoint || !offeredPerModel) return false
    if (!servesFamily(spec.family)) return false
    // ⭐ A character on MOSS-Image needs a newer chip than the flow, which Anima opens ([com.abrah.nightmare.MossSnapRef.MIN_ARCH]).
    if (id == SNAPREF && spec.family == com.abrah.nightmare.Family.MOSS && !mossCharacterHere()) return false
    val wantsMask = build().graph.nodes.any {
        (com.abrah.nightmare.NODE_TYPES[it.type] as? com.abrah.nightmare.SdSampler)?.inpaint == true
    }
    // ⭐ A Fill model runs only where there is a mask ([ModelSpec.fill], GitHub #183).
    if (spec.fill && !wantsMask) return false
    // ⭐ ...and never a model that makes pictures from a prompt alone on this chip ([com.abrah.nightmare.ModelSpec.textOnlyOn], GitHub #226).
    if (wantsMask && spec.textOnlyOn(com.abrah.nightmare.DeviceProbe.caps())) return false
    // ⭐ …nor one with a picture going in, where only the prompt reaches the model ([com.abrah.nightmare.GpuSteps]).
    if (id == "img2img" && com.abrah.nightmare.GpuSteps.wants(spec)) return false
    return !wantsMask || com.abrah.nightmare.SdSampler.canInpaint(spec.family)
}

/** ⭐ [runsOn] and this phone: what Use and Swap flow offer [spec]. ⚠ Image edit on a v73 chip is for the models it names ([Recipe.v73Models]). */
fun Recipe.opensWith(spec: com.abrah.nightmare.ModelSpec, caps: com.abrah.nightmare.DeviceProbe.Caps): Boolean =
    runsOn(spec) && runsOnDevice(caps) && v73Here(caps).let { named -> named.isEmpty() || named.any { it.id == spec.id } }

/** ⭐ The flows a NON-checkpoint model opens — an upscaler, the video pair. */
fun recipesWithId(vararg ids: String): List<Recipe> = RECIPES.filter { it.id in ids }

val RECIPES: List<Recipe> = listOf(
    Recipe(
        "txt2img", "Text to image",
        "A prompt in, a picture out. The one to start with.",
        ::defaultWorkflow,
        // ⚠ Not for a model made to change a picture alone: the two Krea 2 edits.
        families = com.abrah.nightmare.Family.entries.filter { !com.abrah.nightmare.SdSampler.editsOnly(it) }.toSet(),
        section = PICTURES,
        anyChip = true,
        labelRes = R.string.flow_txt2img_name,
        aboutRes = R.string.flow_txt2img_about,
    ),
    Recipe(
        "img2img", "Image to image",
        "A photo from the gallery, re-imagined at the strength you choose.",
        ::img2imgWorkflow,
        // ⚠ Not an edit model (FLUX.2, Qwen Image): there the job is an EDIT
        // and has its own card, further down where its requirements put it.
        // ⭐ MiniMax H3 Image keeps it beside Image edit (GitHub #149 asked for both).
        families = com.abrah.nightmare.Family.entries.filter { !it.edit || it == com.abrah.nightmare.Family.H3IMAGE }.toSet(),
        section = PICTURES,
        anyChip = true,
        labelRes = R.string.flow_img2img_name,
        aboutRes = R.string.flow_img2img_about,
    ),
    Recipe(
        "inpaint", "Inpaint: paint an area to redo",
        "Paint over part of a photo and only that part is re-imagined. Open the " +
            "sampler and tap Mask to paint.",
        ::inpaintWorkflow,
        section = PICTURES,
        // ⭐ SD 1.5's CPU files paint a mask (looked at on the S25's GPU, 2026-12-31), and the mask's own tools run on the CPU.
        anyChip = true,
        labelRes = R.string.flow_inpaint_name,
        aboutRes = R.string.flow_inpaint_about,
    ),
    // ⚠⚠ **Upscale sits with the picture flows, before the video ones.** The
    // user's call, 2026-09-15. It is a PICTURE flow — a photo in, a bigger
    // photo out — and it was only after the video pair because that is the
    // order the two products shipped in. Ordering a list by the git log is the
    // one ordering no user can predict.
    Recipe(
        "upscale", "Upscale a photo",
        "A picture from the gallery, enlarged 4x. No checkpoint involved: " +
            "the upscaler is its own small model, installed under Models.",
        ::upscaleWorkflow,
        usesCheckpoint = false,
        section = PICTURES,
        // ⭐ The engine's upscalers run on the CPU there ([com.abrah.nightmare.UpscalerChoice.wanted]).
        anyChip = true,
        labelRes = R.string.flow_upscale_name,
        aboutRes = R.string.flow_upscale_about,
    ),
    // ⭐ Edit a face (LivePortrait, the user's call 2026-10-21): checkpoint-free like Upscale, ~0.25 s on the NPU on
    // every tier down to v68, so it sits with it.
    Recipe(
        FACE_EDIT, "Edit a face",
        "A photo's faces changed by sliders: smile, eyes, gaze, mouth and head turn. No checkpoint involved.",
        ::faceEditWorkflow,
        usesCheckpoint = false,
        section = FACES,
        labelRes = R.string.flow_face_edit_name,
        aboutRes = R.string.flow_face_edit_about,
    ),
    // ⭐ Animate a portrait (LivePortrait, the user's call 2026-10-21): ~0.2 s a frame on the NPU, a 10 s clip in
    // about a minute and a half on an 8 Elite; far less than any generated clip, so before the video models.
    Recipe(
        ANIMATE, "Animate a portrait",
        "A photo of a face moving the way a face moves in a video you choose. No checkpoint involved.",
        ::animatePortraitWorkflow,
        usesCheckpoint = false,
        section = FACES,
        labelRes = R.string.flow_animate_name,
        aboutRes = R.string.flow_animate_about,
    ),
    // ⭐⭐⭐ **Image edit — FLUX.2 only, and placed by what it COSTS.**
    //
    // ⚠⚠ Its position is the rule, not a preference: this list runs from
    // least demanding to most (`CLAUDE.md`). A Klein edit needs an 8 Elite
    // and 6.2 GB of weights, so it sits after the upscaler and before the
    // video pair. The user's call, 2026-09-20.
    // ⭐⭐ ADVANCED — SD 1.5 Swap with LoRA, ControlNet and IP-Adapter on the
    // sampler, all three present and OFF (the user's call, 2026-10-01). Switching
    // ControlNet or IP-Adapter on wires its picture in as an image node
    // (`SwapWiring.kt`). ⚠ Here, not later: an SD 1.5-class model, so cheaper
    // than every flow below.
    Recipe(
        "swap_t2i", "Text to image: LoRA, ControlNet, IP-Adapter",
        "A Swap model (SD 1.5 or SDXL) with LoRAs, a ControlNet and an IP-Adapter reference, " +
            "all chosen per render on the sampler. Switch each on in its tile.",
        { swapWorkflow(i2i = false) },
        families = setOf(com.abrah.nightmare.Family.SD15_SWAP),
        models = SWAP_MODELS,
        section = ADVANCED,
        labelRes = R.string.flow_swap_t2i_name,
        aboutRes = R.string.flow_swap_t2i_about,
    ),
    Recipe(
        "swap_i2i", "Image to image: LoRA, ControlNet, IP-Adapter",
        "A photo re-imagined by a Swap model, with the same three. ControlNet " +
            "reads the photo itself unless you give it another picture.",
        { swapWorkflow(i2i = true) },
        families = setOf(com.abrah.nightmare.Family.SD15_SWAP),
        models = SWAP_MODELS,
        section = ADVANCED,
        labelRes = R.string.flow_swap_i2i_name,
        aboutRes = R.string.flow_swap_i2i_about,
    ),
    Recipe(
        "flux_edit", com.abrah.nightmare.SdSampler.EDIT_LABEL,
        // ⚠ The requirement is IN the copy, the way the video flows state
        // theirs. This list is not filtered by device or by checkpoint, so a
        // card that cannot run here has to say so itself.
        "FLUX.2 Klein, FLUX.3 Klein, Qwen Image 2.1, Fibo 2.0 Edit, Ideogram 4.6, Krea 2 Edit or MiniMax H3 Image, on an 8 Gen 3 or newer. " +
            "A photo and a prompt: the " +
            "whole picture is re-rendered to follow it, rather than nudged. " +
            "Wire a second picture into the reference port and name them as " +
            "image 1 and image 2 in the prompt.",
        ::fluxEditWorkflow,
        families = com.abrah.nightmare.Family.entries.filter { it.edit }.toSet(),
        minArch = com.abrah.nightmare.ModelCatalog.DIT_GGML_MIN_ARCH,
        v73Models = listOf(FIBO_EDIT, IDEOGRAM46_EDIT, com.abrah.nightmare.MossModes.IDEOGRAM_TWELVE, KREA_EDIT, KREA_IDENTITY),
        section = EDIT,
        labelRes = R.string.flow_flux_edit_name,
        aboutRes = R.string.flow_flux_edit_about,
    ),
    // ⭐ Remove background: BiRefNet on the CPU, any phone ([com.abrah.nightmare.segment.CutoutNode]), or RMBG 3.0 (GitHub #136) where
    // that is the one installed. Its model is its own; Use on RMBG 3.0 offers only this, and opens it on that.
    Recipe(
        REMOVE_BG, "Remove background",
        "A photo with its background made transparent, saved as a PNG. Hair and soft edges stay soft. Works on any phone, in a few seconds on an 8 Elite.",
        ::removeBgWorkflow,
        usesCheckpoint = false,
        anyChip = true,
        section = EDIT,
        labelRes = R.string.flow_remove_bg_name,
        aboutRes = R.string.flow_remove_bg_about,
    ),
    // ⭐⭐ A character from one picture (SnapRef v3 on Anima, GitHub #182, from the 8 Gen 2, and v4 on MOSS-Image, from the 8 Elite);
    // after the two edits. ⚠ Not in the other build flavour ([RECIPES] drops it): Anima's adapter is non-commercial.
    Recipe(
        SNAPREF, "Character from one picture",
        "Draw the character of your picture in a new scene, with Anima or MOSS-Image and SnapRef. Hair and face hold; the outfit can " +
            "change, so describe it in the prompt.",
        ::snapRefWorkflow,
        families = setOf(com.abrah.nightmare.Family.ANIMA_DIT, com.abrah.nightmare.Family.MOSS),
        minArch = com.abrah.nightmare.SnapRef.MIN_ARCH,
        section = EDIT,
        labelRes = R.string.flow_snapref_name,
        aboutRes = R.string.flow_snapref_about,
    ),
    // ⭐⭐ Text to video and Image to video: ONE flow each for Wan 2.2 and Neodragon (the user's call,
    // 2026-10-15: "merge them, default to Wan 2.2 5B"), the model a choice on the video node.
    Recipe(
        T2V, "Text to video",
        "A prompt into a clip. Wan 2.2 Turbo by default (minutes, much better); switch the video node to " +
            "Neodragon for 2 s in about 30 s.",
        { wanVideoWorkflow(i2v = false) },
        usesCheckpoint = false,
        minArch = com.abrah.nightmare.ModelCatalog.WAN22.builds.minOf { it.minArch },
        noFp16MinArch = com.abrah.nightmare.ModelCatalog.WAN22.builds.maxOf { it.noFp16MinArch },
        section = VIDEO,
        gen1Model = com.abrah.nightmare.HexAnima.WAN_ID,
        labelRes = R.string.flow_t2v_name,
        aboutRes = R.string.flow_t2v_about,
        gen1AboutRes = R.string.flow_t2v_about_gen1,
    ),
    Recipe(
        I2V, "Image to video",
        "A picture as the first frame of a clip, moving the way the prompt says. Wan 2.2 Turbo by default; " +
            "Neodragon on the video node for speed.",
        { wanVideoWorkflow(i2v = true) },
        usesCheckpoint = false,
        minArch = com.abrah.nightmare.ModelCatalog.WAN22.builds.minOf { it.minArch },
        noFp16MinArch = com.abrah.nightmare.ModelCatalog.WAN22.builds.maxOf { it.noFp16MinArch },
        section = VIDEO,
        gen1Model = com.abrah.nightmare.HexAnima.WAN_ID.takeIf { com.abrah.nightmare.HexAnima.WAN_I2V },
        labelRes = R.string.flow_i2v_name,
        aboutRes = R.string.flow_i2v_about,
        gen1AboutRes = R.string.flow_i2v_about_gen1,
    ),
    // ⭐⭐ Reference to video (GitHub #82): a picture's subject in a new scene, with sound, on MiniMax H3 Reference. Its
    // picture wires to the H3 node's `reference`, not `image` (that is the first frame). After the 5B's flows: the 8 Gen 3
    // and the 12 GB class, as MiniMax H3. ⚠ Without it the only way in was the Advanced view's hidden port (1.6.280).
    Recipe(
        H3REF, "Reference to video",
        "Your picture's subject (a person, a pet, a product) in a new scene you describe, with sound, by MiniMax H3 " +
            "Reference. Slow: about 8 minutes for 1.6 s on an 8 Elite.",
        ::h3ReferenceWorkflow,
        usesCheckpoint = false,
        minArch = com.abrah.nightmare.ModelCatalog.MINIMAX_H3_REF.builds.minOf { it.minArch },
        models = { listOf(com.abrah.nightmare.ModelCatalog.MINIMAX_H3_REF) },
        section = VIDEO,
        labelRes = R.string.flow_h3ref_name,
        aboutRes = R.string.flow_h3ref_about,
        costRes = R.string.flow_h3ref_cost,
    ),
    // ⭐⭐ Text to video on Wan 2.2 14B: the picture model in the top bar makes the first frame, the 14B animates it
    // (the user's call, 2026-10-25: one 14B download, its image to video experts, not two 17 GB pairs). After the
    // 5B's two flows: an 8 Elite and the 12 GB class.
    Recipe(
        T2V14, "Text to video (14B)",
        "Your picture model makes the first frame from the prompt, then Wan 2.2 14B animates it: the best motion " +
            "and detail, and slow. Check the picture first: a new one takes seconds, a new clip minutes.",
        ::wan14TextToVideoWorkflow,
        minArch = com.abrah.nightmare.ModelCatalog.WAN22_A14B_I2V.builds.minOf { it.minArch },
        models = { listOf(com.abrah.nightmare.ModelCatalog.WAN22_A14B_I2V) },
        section = VIDEO,
        labelRes = R.string.flow_t2v14_name,
        aboutRes = R.string.flow_t2v14_about,
        offeredPerModel = false,
    ),
    // ⭐⭐ Motion transfer, LAST: the most demanding flow in the list.
    Recipe(
        MOTION, "Motion transfer",
        "Your picture moving like a video you choose: its pose frame by frame, with Wan 2.2 Fun Control.",
        ::motionTransferWorkflow,
        usesCheckpoint = false,
        minArch = com.abrah.nightmare.ModelCatalog.WAN22_FUN.builds.minOf { it.minArch },
        noFp16MinArch = com.abrah.nightmare.ModelCatalog.WAN22_FUN.builds.maxOf { it.noFp16MinArch },
        section = VIDEO,
        labelRes = R.string.flow_motion_name,
        aboutRes = R.string.flow_motion_about,
    ),
    // ⭐⭐ Music (ACE-Step 1.5 on the NPU, `music.MusicNode`), in both builds since 2026-12-09
    // (the owner). Its own section, after the video flows. No checkpoint: its weights are a tool's.
    Recipe(
        MUSIC, "Music",
        "A song from a description of its style and your lyrics, made on the phone by ACE-Step 1.5. About 40 s for " +
            "30 s of music on an 8 Elite.",
        ::musicWorkflow,
        usesCheckpoint = false,
        section = MUSIC_SECTION,
        labelRes = R.string.flow_music_name,
        aboutRes = R.string.flow_music_about,
        offeredPerModel = false,
    ),
    // ⭐⭐ Image to 3D (TRELLIS.2, `three.ObjectNode`). Its own section; no checkpoint: its weights are a tool's, as Music's.
    Recipe(
        IMAGE_TO_3D, "Image to 3D",
        "A 3D object from one picture, made on the phone by TRELLIS.2. Best with things; people come out soft.",
        ::imageTo3dWorkflow,
        usesCheckpoint = false,
        minArch = 73,
        offeredOn = com.abrah.nightmare.three.Trellis::offeredOn,
        section = OBJECTS_SECTION,
        labelRes = R.string.flow_image_to_3d_name,
        aboutRes = R.string.flow_image_to_3d_about,
        offeredPerModel = false,
    ),
).filter { it.id != SNAPREF || com.abrah.nightmare.SnapRef.inBuild }

/** ⭐ The video recipes' ids ([com.abrah.nightmare.HarnessViewModel.askUseWan]). ⚠ `t2v`/`i2v` are the
 *  ids the Neodragon flows had: saved references and the Flows icons keep working. */
const val T2V = "t2v"
const val FACE_EDIT = "face_edit"
const val ANIMATE = "animate_portrait"
const val I2V = "i2v"
const val T2V14 = "t2v14"
const val H3REF = "h3_ref"
const val SNAPREF = "snapref"
const val MOTION = "motion"
const val REMOVE_BG = "remove_bg"
const val IMAGE_TO_3D = "image_to_3d"

/** ⭐ [Recipe.section] of [IMAGE_TO_3D]. */
const val OBJECTS_SECTION = "objects"

/**
 * ⭐⭐⭐ Inpainting — the SAME four nodes as image to image, with a mask painted
 * on the sampler.
 *
 * `docs/ARCHITECTURE.md` §5.7. It was TEN nodes until 2026-09-15:
 * `photo → frame → mask → cut → encode → sample → blend → decode → paste`, six
 * of which existed only because a latent was visible on a wire. Every one of
 * those steps still happens — inside [com.abrah.nightmare.RenderNode], calling
 * the same functions the nodes called.
 *
 * ⭐ **A recipe is a starting point, not a machine.** This one and
 * [img2imgWorkflow] build the same graph; what makes it an inpaint is the mask
 * and the denoise, and a user can turn one into the other by painting or by
 * clearing the mask — without rewiring anything.
 *
 * ⚠ `denoise` 0.65, the same as image to image — the user's call, 2026-09-17,
 * replacing an inpaint-only 0.85 ("inside the mask the point is to make
 * something new"). ⚠ If a painted area reads as "the mask did nothing", this is
 * the knob to raise.
 */
fun inpaintWorkflow(): Workflow = inpaintWorkflow(ctxKeyParams(inpaint = true))

private fun inpaintWorkflow(key: Map<String, String>): Workflow = Workflow(
    Graph(
        listOf(
            Node("prompt", "core.prompt", params = promptParams()),
            Node("image", "core.image", params = mapOf("uri" to "")),
            // ⭐ Tap the node, then Mask, to paint. The framing lives here too —
            // there is no crop node in the chain any more, because the sampler
            // fits whatever it is given.
            Node(
                "inpaint", samplerType(inpaint = true),
                params = key + mapOf(
                    "seed" to "0",
                    // ⭐ A Fill model fills the hole whole: 1.0 ([com.abrah.nightmare.ModelSpec.fill], GitHub #183).
                    "denoise" to if (ModelCatalog.byId(key["model"].orEmpty())?.fill == true) "1.0"
                    else com.abrah.nightmare.SdSampler.defaultDenoise(
                        com.abrah.nightmare.SelectedModel.spec.family,
                    ),
                    // ⭐⭐⭐ **Tap to select is ON, as a param** — it was a whole
                    // `mask.segment_model` NODE wired into `segmenter` until
                    // 2026-09-22. Retiring the node from the palette was not
                    // enough: this recipe still BUILT one, so opening Inpaint
                    // still dropped a segmenter on the canvas. Reported the same
                    // day, and fairly — "removed" that leaves the thing being
                    // created is not removed.
                    // ⚠ Same intent as before (the user's call, 2026-09-17): the
                    // Tap tool is the easy way to mask and nobody should have to
                    // know a node exists to find it. Without the model installed
                    // the checkbox now says where to get it.
                    com.abrah.nightmare.SdSampler.TAP_SELECT to "true",
                ),
                inputs = sources("prompt" to "prompt", "image" to "image"),
            ),
            Node("output", "core.output", inputs = sources("media" to "inpaint")),
        )
    ),
    flowLayout("prompt", "image", "inpaint", "output"),
)

/** The Flows list's heading for the SD 1.5 Swap recipes. */
const val ADVANCED = "Advanced"
/** ⭐ The Flows list's other sections, a card each (the user, 2026-10-23), in the list's cost order. */
const val PICTURES = "Pictures"
const val FACES = "Faces"
const val EDIT = "Edit"
const val VIDEO = "Video"

/** ⭐ The Music flow's id and its section (an id, not a label: [com.abrah.nightmare.ui] translates it). */
const val MUSIC = "music"
const val MUSIC_SECTION = "Music"

/** ⭐ The Music flow's starter: a style the model knows well, and two short sections of original lyrics. */
const val MUSIC_PROMPT = "upbeat synth pop, bright analog synths, punchy drums, warm bass, catchy female vocals, summer night mood"
const val MUSIC_LYRICS = "[Verse]\nCity lights are calling out my name\nRunning through the night, it is all a game\n\n" +
    "[Chorus]\nWe are the neon, we are the sound\nDancing till the morning comes around"

/**
 * ⭐⭐ **Music** ([MUSIC]): the Prompt describes the style, the Music node holds the lyrics and the length, and the
 * Output keeps the song as a clip with a waveform cover ([com.abrah.nightmare.music.MusicNode]).
 */
fun musicWorkflow(): Workflow = Workflow(
    Graph(
        listOf(
            Node("prompt", "core.prompt", params = mapOf("prompt" to MUSIC_PROMPT, "negative" to "")),
            Node(
                "music", com.abrah.nightmare.music.MusicNode.name,
                params = mapOf(
                    "seed" to "0",
                    com.abrah.nightmare.music.MusicNode.LYRICS to MUSIC_LYRICS,
                    com.abrah.nightmare.music.MusicNode.SECONDS to com.abrah.nightmare.music.MusicNode.DEFAULT_SECONDS,
                ),
                inputs = sources("prompt" to "prompt"),
            ),
            Node("output", "core.output", inputs = sources("media" to "music:video")),
        )
    ),
    flowLayout("prompt", "music", "output"),
)

/**
 * ⭐⭐ The Advanced flows: a Swap sampler built whatever is selected, SD 1.5's unless an SDXL Swap model is
 * (the FLUX edit's rule — [ctxKeyParams] `want`), with ControlNet and IP-Adapter
 * explicitly OFF and no LoRA, so the three tiles start empty and switching one on
 * is the first thing that changes the render.
 */
fun swapWorkflow(i2i: Boolean): Workflow {
    // ⭐ The selected model's when that is a Swap model: chosen on this very flow's sampler, an SDXL one opened as SD 1.5 the next
    // time, so its edits were not this flow's and became a saved flow at every visit.
    val swap = SelectedModel.spec.family.takeIf { it == com.abrah.nightmare.Family.SDXL_SWAP } ?: com.abrah.nightmare.Family.SD15_SWAP
    val id = "generate"
    val off = mapOf(
        com.abrah.nightmare.SdSampler.CONTROLNET to com.abrah.nightmare.SwapInputs.NONE,
        com.abrah.nightmare.SdSampler.IP_ADAPTER to com.abrah.nightmare.IpAdapter.NONE,
    )
    val sampler = Node(
        id, samplerType(family = swap),
        params = ctxKeyParams(want = swap) + off + mapOf("seed" to "0") +
            (if (i2i) mapOf("denoise" to com.abrah.nightmare.SdSampler.defaultDenoise(swap)) else emptyMap()),
        inputs = if (i2i) sources("prompt" to "prompt", "image" to "image") else sources("prompt" to "prompt"),
    )
    val nodes = listOfNotNull(
        Node("prompt", "core.prompt", params = promptParams()),
        if (i2i) Node("image", "core.image", params = mapOf("uri" to "")) else null,
        sampler,
        Node("output", "core.output", inputs = sources("media" to id)),
    )
    return Workflow(
        Graph(nodes),
        if (i2i) flowLayout("prompt", "image", id, "output") else flowLayout("prompt", id, "output"),
    )
}

/** ⭐ Image edit on MiniMax H3 Image opens at the size its edits need ([com.abrah.nightmare.H3ImageEdit]); any other as it is. */
private fun h3EditSize(p: Map<String, String>): Map<String, String> {
    if (!com.abrah.nightmare.H3ImageEdit.isFor(ModelCatalog.byId(p["model"].orEmpty())?.family)) return p
    val r = com.abrah.nightmare.H3ImageEdit.canvas(p["width"]?.toIntOrNull() ?: return p, p["height"]?.toIntOrNull() ?: return p)
    return p + mapOf("width" to r.width.toString(), "height" to r.height.toString())
}

/** ⭐ Image to image's strength: an edit model's own 1.0, except MiniMax H3 Image, whose 1.0 is the Image edit flow beside it. */
private fun img2imgDenoise(family: com.abrah.nightmare.Family): String =
    if (com.abrah.nightmare.H3ImageEdit.isFor(family)) com.abrah.nightmare.SdSampler.INPAINT_DENOISE
    else com.abrah.nightmare.SdSampler.defaultDenoise(family)

/**
 * Photo in, re-imagined picture out.
 *
 * ⚠ `denoise` is what makes this useful rather than a noisy copy: at 1.0 the
 * source is entirely renoised, which is txt2img with extra steps.
 *
 * ⚠⚠ **No crop node**, and that is the change of 2026-09-15: `image.crop` used
 * to stand here because `sd.vae_encode` demanded an exact 512². The sampler
 * fits the photo itself now, so the node earns its place only when a framing is
 * worth choosing once and feeding to two branches.
 */
fun img2imgWorkflow(): Workflow {
    // ⚠ Plain `generate`: the FLUX.2 flow is its own recipe now
    // ([fluxEditWorkflow]), and this one is ordinary strength-based img2img.
    val id = "generate"
    return Workflow(
    Graph(
        listOf(
            Node("prompt", "core.prompt", params = promptParams()),
            Node("image", "core.image", params = mapOf("uri" to "")),
            Node(
                id, samplerType(),
                // ⚠ No `steps`/`cfg`: the model supplies both (see
                // [defaultWorkflow]). `denoise` stays — it is a property of THIS
                // recipe, not of the checkpoint.
                params = ctxKeyParams() + mapOf("seed" to "0", "denoise" to img2imgDenoise(
                    com.abrah.nightmare.SelectedModel.spec.family,
                )),
                inputs = sources("prompt" to "prompt", "image" to "image"),
            ),
            Node("output", "core.output", inputs = sources("media" to id)),
        )
    ),
    flowLayout("prompt", "image", id, "output"),
    )
}


/**
 * ⭐⭐⭐ **FLUX.2 Klein's edit** — the same four nodes as image to image,
 * and a different job.
 *
 * ⚠⚠ It builds FLUX nodes whatever is selected ([ctxKeyParams] `want`),
 * because the card is FLUX-only and opening it with SD 1.5 selected must not
 * quietly build an SD flow under a FLUX name. The checkpoint is FLUX.2's,
 * preferring an installed one, exactly as the inpaint recipe prefers an
 * installed inpainting checkpoint.
 *
 * ⚠ The node is called **edit**, and a node id is its title on the canvas
 * (`docs/UI.md` §8.11). ⚠⚠ Held in a val: it is also the wire target and
 * the layout key.
 *
 * ⚠ No `denoise` param — unlike [img2imgWorkflow], which pins one. The
 * node is born at 1.0 for FLUX.2 ([SdSampler.defaultDenoise]) and that IS
 * the edit setting, so writing it here would be a second place to keep it.
 */
fun fluxEditWorkflow(): Workflow {
    val id = "edit"
    // ⭐ On a v73 chip the flow opens for the models it names ([Recipe.v73Models]): the selected one, else an installed one, else the first this phone runs.
    val named = RECIPES.first { it.id == "flux_edit" }.v73Here(com.abrah.nightmare.DeviceProbe.caps())
    val v73 = named.firstOrNull { it.id == SelectedModel.id } ?: named.firstOrNull { it.id in ModelCatalog.installedIds } ?: named.firstOrNull()
    // ⭐ The SELECTED model's family when it is an edit model (Qwen Image
    // opens a Qwen edit); FLUX.2 otherwise, the smaller and faster of the two.
    val flux = v73?.family ?: SelectedModel.spec.family.takeIf { it.edit } ?: com.abrah.nightmare.Family.FLUX2
    return Workflow(
        Graph(
            listOf(
                Node("prompt", "core.prompt", params = promptParams()),
                Node("image", "core.image", params = mapOf("uri" to "")),
                Node(
                    id, samplerType(family = flux),
                    params = h3EditSize(ctxKeyParams(want = flux)) + mapOf("seed" to "0") + (if (v73 != null) mapOf("model" to v73.id) else emptyMap()),
                    inputs = sources("prompt" to "prompt", "image" to "image"),
                ),
                Node("output", "core.output", inputs = sources("media" to id)),
            )
        ),
        flowLayout("prompt", "image", id, "output"),
    )
}

/** ⭐ A scene and a pose, no hair, face or outfit: those are the picture's ([snapRefWorkflow]). */
private const val SNAPREF_PROMPT =
    "masterpiece, best quality, score_7, safe, solo, full body, standing, looking at viewer, smile, park, trees, path, day, blue sky, sunlight"

/** ⭐ …and for MOSS-Image, which reads sentences: what the picture is made like comes first, as in its own prompts. */
private const val SNAPREF_PROMPT_MOSS =
    "Illustration, full body view of one person standing in a park on a sunny day and smiling at the viewer, trees and a path behind, detailed background."

/** ⚠ An unknown chip counts as able, as [Recipe.runsOnDevice] has it. */
private fun mossCharacterHere(caps: com.abrah.nightmare.DeviceProbe.Caps = com.abrah.nightmare.DeviceProbe.caps()): Boolean =
    !caps.known || com.abrah.nightmare.SnapRef.runsOn(caps, family = com.abrah.nightmare.Family.MOSS)

/** ⭐ The family [snapRefWorkflow] opens with: the selected model's where it can, else one that is installed, Anima first. */
private fun characterFamily(): com.abrah.nightmare.Family {
    val anima = com.abrah.nightmare.Family.ANIMA_DIT
    val can = if (mossCharacterHere()) listOf(anima, com.abrah.nightmare.Family.MOSS) else listOf(anima)
    return SelectedModel.spec.family.takeIf { it in can }
        ?: can.firstOrNull { f -> ModelCatalog.installedIds.any { ModelCatalog.byId(it)?.family == f } }
        ?: anima
}

/**
 * ⭐ [SNAPREF]: the prompt and a picture on Anima's or MOSS-Image's `reference` ([com.abrah.nightmare.SnapRef]), so it is text to image with
 * the picture's character in it. ⚠ Its own prompt, never the selected model's: that one names a subject ("a cat on grass",
 * a hair colour), which fights the picture's character.
 */
fun snapRefWorkflow(): Workflow {
    val family = characterFamily()
    val scene = if (family == com.abrah.nightmare.Family.MOSS) SNAPREF_PROMPT_MOSS else SNAPREF_PROMPT
    return Workflow(
        Graph(
            listOf(
                Node("prompt", "core.prompt", params = mapOf("prompt" to scene, "negative" to family.negative)),
                Node("image", "core.image", params = mapOf("uri" to "")),
                Node(
                    "character", samplerType(family = family),
                    params = ctxKeyParams(want = family) + mapOf("seed" to "0"),
                    inputs = sources("prompt" to "prompt", "reference" to "image"),
                ),
                Node("output", "core.output", inputs = sources("media" to "character")),
            )
        ),
        flowLayout("prompt", "image", "character", "output"),
    )
}

/** ⭐ [IMAGE_TO_3D]: a picture, [com.abrah.nightmare.three.ObjectNode], its Output. */
fun imageTo3dWorkflow(): Workflow = Workflow(
    Graph(
        listOf(
            Node("image", "core.image", params = mapOf("uri" to "")),
            Node("object", com.abrah.nightmare.three.ObjectNode.name, params = mapOf("model" to com.abrah.nightmare.three.Trellis.ID, "seed" to "0"), inputs = sources("image" to "image")),
            Node("output", "core.output", inputs = sources("media" to "object")),
        )
    ),
    flowLayout("image", "object", "output"),
)

/**
 * ⭐ [REMOVE_BG]: a picture through BiRefNet ([com.abrah.nightmare.segment.CutoutNode]), or with [rmbg] through the edit sampler on
 * RMBG 3.0, whose matte becomes its alpha ([com.abrah.nightmare.Matte]). No prompt node: that model takes only Bria's fixed instruction ([com.abrah.nightmare.ModelSpec.matte]).
 */
fun removeBgWorkflow(): Workflow = removeBgWorkflow(com.abrah.nightmare.segment.Cutout.rmbgInstead())

fun removeBgWorkflow(rmbg: Boolean): Workflow {
    if (!rmbg) return Workflow(
        Graph(
            listOf(
                Node("image", "core.image", params = mapOf("uri" to "")),
                Node("cutout", com.abrah.nightmare.segment.CutoutNode.name, inputs = sources("image" to "image")),
                Node("output", "core.output", inputs = sources("media" to "cutout")),
            )
        ),
        flowLayout("image", "cutout", "output"),
    )
    val spec = ModelCatalog.byId(ModelCatalog.RMBG3)!!
    val res = spec.bornAt
    return Workflow(
        Graph(
            listOf(
                Node("image", "core.image", params = mapOf("uri" to "")),
                Node(
                    "remove", samplerType(family = spec.family),
                    params = mapOf(
                        "model" to spec.id, "width" to res.width.toString(), "height" to res.height.toString(), "seed" to "0",
                    ),
                    inputs = sources("image" to "image"),
                ),
                Node("output", "core.output", inputs = sources("media" to "remove")),
            )
        ),
        flowLayout("image", "remove", "output"),
    )
}

/** ⭐ [FACE_EDIT]: a picture, its faces edited ([com.abrah.nightmare.portrait.FaceEditNode]), the output. */
fun faceEditWorkflow(): Workflow = Workflow(
    Graph(
        listOf(
            Node("image", "core.image", params = mapOf("uri" to "")),
            Node(
                "face", com.abrah.nightmare.portrait.FaceEditNode.name,
                params = mapOf("mouth_smile" to "0.6"),
                inputs = sources("image" to "image"),
            ),
            Node("output", "core.output", inputs = sources("media" to "face")),
        )
    ),
    positions = flowLayout("image", "face", "output"),
)

/** ⭐ [ANIMATE]: a portrait and a driving clip into [com.abrah.nightmare.portrait.AnimatePortraitNode], the clip out. */
fun animatePortraitWorkflow(): Workflow = Workflow(
    Graph(
        listOf(
            Node("image", "core.image", params = mapOf("uri" to "")),
            Node("clip", com.abrah.nightmare.npu.LoadVideoNode.name, params = mapOf("uri" to "")),
            Node(
                "animate", com.abrah.nightmare.portrait.AnimatePortraitNode.name,
                inputs = sources("image" to "image", com.abrah.nightmare.portrait.AnimatePortraitNode.DRIVER to "clip"),
            ),
            Node("output", "core.output", inputs = sources("media" to "animate")),
        )
    ),
    positions = flowLayout("image", "clip", "animate", "output"),
)

/**
 * ⭐⭐ Enlarge a picture, and nothing else.
 *
 * ⚠⚠ **No sampler, no checkpoint, no [ContextKey] at all.** An upscaler binds
 * nothing at backend launch — `/upscale` builds its own QNN context per request
 * and frees it after — so this graph pins the process to nothing and runs beside
 * any model.
 *
 * ⚠ It exists because wiring a photo straight into an upscale node by hand gave
 * no clue what was missing: the node needs an upscaler INSTALLED (Models →
 * Upscalers). Asked for from the phone, 2026-09-11.
 */
fun upscaleWorkflow(): Workflow = Workflow(
    Graph(
        listOf(
            Node("image", "core.image", params = mapOf("uri" to "")),
            // ⭐⭐⭐ **Two nodes, not three** — `image.upscale` is deleted
            // (2026-09-22) and the output does the enlarging.
            // ⚠ No `upscaler` param written: the node's own default is the first
            // INSTALLED one, read at call time, and pinning a literal here would
            // name a file a fresh install does not have.
            Node(
                "output", "core.output",
                params = mapOf(com.abrah.nightmare.MediaOutputNode.UPSCALE to "true"),
                inputs = sources("media" to "image"),
            ),
        )
    ),
    positions = flowLayout("image", "output"),
)

/**
 * ⭐⭐ **Image to video** — a photo brought to life, in the same four nodes as
 * image to image.
 *
 * ⚠⚠ The ONLY difference from [textToVideoWorkflow] is the photo. Since
 * 2026-09-15 there is no first-frame node and no crop node: the sampler makes
 * its own first frame when nothing is wired, and frames the photo itself when
 * one is. The user's call — one video sampler for both.
 *
 * ⭐ It is also the CHEAPER path, measurably: SSD1B never runs (~4 s and
 * 614 MB), and three of the thirteen models are not needed at all.
 */
fun imageToVideoWorkflow(): Workflow = Workflow(
    Graph(
        listOf(
            Node(
                "prompt", "core.prompt",
                // ⚠ A MOTION prompt, not a subject one: the subject is the
                // photo. "a cat walking" against a picture of a harbour is the
                // instruction fighting the image it was given.
                params = mapOf(
                    "prompt" to com.abrah.nightmare.npu.VideoPrompts.forType("nd.sample", i2v = true),
                    "negative" to "",
                ),
            ),
            Node("image", "core.image", params = mapOf("uri" to "")),
            Node(
                "video", "nd.sample",
                params = mapOf("seed" to "0", "upscale" to "true"),
                inputs = sources("prompt" to "prompt", "image" to "image"),
            ),
            Node("output", "core.output", inputs = sources("media" to "video")),
        )
    ),
    flowLayout("prompt", "image", "video", "output"),
)

/**
 * ⭐⭐ **Wan 2.2 video** — the Neodragon pair's shape ([textToVideoWorkflow],
 * [imageToVideoWorkflow]) on [com.abrah.nightmare.npu.WanVideoNode]: the photo, when there is one,
 * is the clip's first frame, so the prompt says what MOVES.
 */
/**
 * ⭐⭐ **Motion transfer** (Wan 2.2 Fun Control, `npu.WanFunNode`): the picture is who appears, the Video
 * node's clip is how they move (its pose by default). Opens at 704x1280 portrait, where faces hold
 * (`docs/VIDEO-GGML.md` §7), for 2 s.
 */
fun motionTransferWorkflow(): Workflow = Workflow(
    Graph(
        listOf(
            Node(
                "prompt", "core.prompt",
                params = mapOf("prompt" to com.abrah.nightmare.npu.VideoPrompts.MOTION, "negative" to ""),
            ),
            Node("image", "core.image", params = mapOf("uri" to "")),
            Node("clip", com.abrah.nightmare.npu.LoadVideoNode.name, params = mapOf("uri" to "")),
            Node(
                "motion", com.abrah.nightmare.npu.WanFunNode.name,
                // ⭐ 480x832 for 5 s (2026-10-27): with the crop following the person, 480p reads face and hands at
                // a third of 704p's time, and one pass of 704p holds only 2 s (`docs/VIDEO-GGML.md` §7).
                params = mapOf(
                    "seed" to "0", "width" to "480", "height" to "832",
                    com.abrah.nightmare.npu.WanFun.START to "0.0", com.abrah.nightmare.npu.WanFun.END to "5.0",
                ),
                inputs = sources("prompt" to "prompt", "image" to "image", com.abrah.nightmare.npu.WanFunNode.CONTROL to "clip"),
            ),
            Node("output", "core.output", inputs = sources("media" to "motion:video")),
        )
    ),
    flowLayout("prompt", "image", "clip", "motion", "output"),
)

fun wanVideoWorkflow(i2v: Boolean): Workflow = Workflow(
    Graph(
        listOfNotNull(
            Node(
                "prompt", "core.prompt",
                params = mapOf(
                    // ⭐ Each video model's own opening prompt ([com.abrah.nightmare.npu.VideoPrompts]).
                    "prompt" to com.abrah.nightmare.npu.VideoPrompts.forType(com.abrah.nightmare.npu.WanVideoNode.name, i2v),
                    "negative" to "",
                ),
            ),
            if (i2v) Node("image", "core.image", params = mapOf("uri" to "")) else null,
            Node(
                "video", com.abrah.nightmare.npu.WanVideoNode.name,
                // ⚠ An 8 Gen 3 opens on the longest clip its NPU holds ([WanVideoNode.fitsNpuMap]).
                params = mapOf("seed" to "0", "seconds" to com.abrah.nightmare.npu.WanVideoNode.openingSeconds().toString()),
                inputs = if (i2v) sources("prompt" to "prompt", "image" to "image") else sources("prompt" to "prompt"),
            ),
            // ⚠ The PORT is named: the Wan node has two outputs (`last_frame`), and the executor
            // refuses a bare wire from a node with more than one.
            Node("output", "core.output", inputs = sources("media" to "video:video")),
        )
    ),
    if (i2v) flowLayout("prompt", "image", "video", "output") else flowLayout("prompt", "video", "output"),
)

/**
 * ⭐⭐ **Reference to video** ([H3REF]): a picture into MiniMax H3's `reference` ([com.abrah.nightmare.npu.H3Node.REFERENCE]),
 * so the node runs MiniMax H3 Reference and the clip keeps the picture's subject in the scene the prompt describes. Opens
 * at the measured size: 384x672 for 1.6 s, 505 s on the S25 (`docs/MINIMAX-H3.md`).
 */
fun h3ReferenceWorkflow(): Workflow = Workflow(
    Graph(
        listOf(
            Node("prompt", "core.prompt", params = mapOf("prompt" to com.abrah.nightmare.npu.VideoPrompts.H3_REF, "negative" to "")),
            Node("image", "core.image", params = mapOf("uri" to "")),
            Node(
                "video", com.abrah.nightmare.npu.H3Node.name,
                params = mapOf("seed" to "0", "seconds" to "1.6", "width" to "384", "height" to "672"),
                inputs = sources("prompt" to "prompt", com.abrah.nightmare.npu.H3Node.REFERENCE to "image"),
            ),
            Node("output", "core.output", inputs = sources("media" to "video:video")),
        )
    ),
    flowLayout("prompt", "image", "video", "output", step = feedStep(com.abrah.nightmare.npu.VideoPrompts.H3_REF)),
)

/**
 * ⭐⭐ **Text to video on Wan 2.2 14B** ([T2V14]): the prompt makes a picture with the checkpoint in the top bar, and
 * the 14B (image to video only, `npu.WanA14Node`) animates it. One prompt feeds both: a scene description reads as
 * both the picture and its motion. The node crops the picture to the clip's shape, as any wired picture.
 */
fun wan14TextToVideoWorkflow(): Workflow = Workflow(
    Graph(
        listOf(
            // ⭐ One prompt read twice, a picture and then its motion ([com.abrah.nightmare.npu.VideoPrompts.WAN14_T2V]).
            Node("prompt", "core.prompt", params = promptParams() + ("prompt" to com.abrah.nightmare.npu.VideoPrompts.WAN14_T2V)),
            Node("generate", samplerType(), params = ctxKeyParams() + mapOf("seed" to "0"), inputs = sources("prompt" to "prompt")),
            Node(
                "video", com.abrah.nightmare.npu.WanA14Node.name,
                // ⭐ The clip takes the picture's shape, whatever the picture model makes ([WanVideoNode.FOLLOW_PICTURE]).
                params = mapOf("seed" to "0", com.abrah.nightmare.npu.WanVideoNode.FOLLOW_PICTURE to "true"),
                inputs = sources("prompt" to "prompt", "image" to "generate"),
            ),
            Node("output", "core.output", inputs = sources("media" to "video:video")),
        )
    ),
    chainLayout("prompt", "generate", "video", "output"),
)

/**
 * ⭐ Two renderers in a row (a picture, then a clip from it): one column each, every wire forward. [flowLayout]
 * puts all feeders in one column, so a feeder that feeds another feeder (prompt into the picture) ran backwards.
 * The prompt also wires straight to the second renderer, past the first: a long wire, still forward.
 */
private fun chainLayout(prompt: String, first: String, second: String, output: String): Map<String, Pt> = mapOf(
    prompt to Pt(LEFT, TOP),
    first to Pt(WORKER_X, TOP + WORKER_DROP),
    second to Pt(OUTPUT_X, TOP + WORKER_DROP + OUTPUT_DROP / 2),
    output to Pt(OUTPUT_X + (OUTPUT_X - WORKER_X), TOP + WORKER_DROP + OUTPUT_DROP),
)

/**
 * ⭐⭐ **Text to video** — a prompt in, a clip out, in the shape of every other
 * recipe here.
 *
 * ⚠⚠ **No [ctxKeyParams].** The video path loads its own QNN context binaries
 * in-process and binds nothing at backend launch, so the checkpoint in the top
 * bar is irrelevant to it — and a video node never forces a model load.
 *
 * ⚠ The first frame is made INSIDE the sampler. It used to be its own node you
 * could look at and re-roll before paying 20 s for the clip; that went with the
 * fusion, and it is the one thing this shape costs.
 */
fun textToVideoWorkflow(): Workflow = Workflow(
    Graph(
        listOf(
            Node(
                "prompt", "core.prompt",
                params = mapOf(
                    "prompt" to com.abrah.nightmare.npu.VideoPrompts.forType("nd.sample", i2v = false),
                    "negative" to "",
                ),
            ),
            Node(
                "video", "nd.sample",
                params = mapOf("seed" to "0", "upscale" to "true"),
                inputs = sources("prompt" to "prompt"),
            ),
            Node("output", "core.output", inputs = sources("media" to "video")),
        )
    ),
    flowLayout("prompt", "video", "output"),
)
