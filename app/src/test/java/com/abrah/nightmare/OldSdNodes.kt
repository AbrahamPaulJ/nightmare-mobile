package com.abrah.nightmare

/**
 * ⚠ Test fixtures only: the three decomposed SD node types the alpha deleted (`docs/ALPHA.md` §1), kept here as
 * they were so [ExecutorTest] still drives the executor's cache, scheduling and refusal rules through a real
 * encode, sample, decode chain. The app registers none of them ([NODE_TYPES]); [EXECUTOR_TEST_TYPES] adds them.
 */

internal object OldTextEncodeNode : NodeType {
    // ⚠ Both prompts, in the order they are read. The negative is second
    // because it is the one people check rather than compose.
    override val prose = listOf("prompt", "negative")

    /** ⚠ Reaches the backend, so never run for a preview. [NodeType.appSide]. */
    override val appSide = false
    override val name = "sd.clip_encode"
    /** ⚠ Replaced by the fused sampler — docs/ARCHITECTURE.md §5.7. Registered
     * for one build so the old graph and the new one can be rendered side by
     * side at the same seed, then deleted. [NodeType.hidden]. */
    override val hidden = true
    override val version = "1"
    override val inputs = emptyList<Port>()
    override val outputs = listOf(Port("cond", "COND"))
    override val category = "conditioning"
    /**
     * ⭐ The ONLY place a prompt is written. [SampleNode] used to carry a copy
     * and ignore it whenever this node was wired; it no longer has one.
     *
     * ⚠ A default rather than none. A node added from the palette must arrive
     * with every param present, or it fails with "missing param" -- an error
     * about the app rather than about the empty prompt the user can plainly
     * see.
     *
     * ⭐⭐ **And the default is the CHECKPOINT's, not a literal** -- the same
     * rule [SampleNode] applies to `steps`/`cfg`/`scheduler`, extended to the
     * two fields upstream carries beside them ([ModelSpec.prompt]). A prompt
     * style is the thing a checkpoint's author knows and we cannot guess: an
     * anime model and a photographic one want opposite negatives, and the app
     * shipped the catalogue's per-model text while showing every new node an
     * empty box. ⭐ `local-dream`'s `Model.codeDefaults` + `config.json`, which
     * DreamUI dropped for one hardcoded prompt. The user's ask, 2026-09-12.
     *
     * ⚠ An IMPORTED model's is empty unless its own `config.json` says
     * otherwise ([CustomModels.Config]) -- deliberately. We know nothing about
     * a checkpoint someone brought, and handing it a built-in's prompt would
     * bias it toward a model it is not.
     */
    override val widgets get() = listOf(
        Widget(
            "prompt", "string", SelectedModel.spec.starterPrompt,
            hintRes = R.string.hint_prompt_cond,
        ),
        Widget(
            "negative", "string", SelectedModel.spec.starterNegative,
            hintRes = R.string.hint_negative,
        ),
    )

    override fun contextKey(node: Node): ContextKey? = null

    override suspend fun run(ctx: NodeCtx, node: Node, inputs: Map<String, Value>): Value =
        when (val r = ctx.host.encodeText(node.str("prompt"), node.str("negative"))) {
            is Ops.Result.Ok -> Value.Handle(r.value.handle, "cond")
            is Ops.Result.Err -> throw OpFailure("encode_text", r.code, r.body)
        }
}

internal object OldSampleNode : NodeType {
    /** ⚠ Reaches the backend, so never run for a preview. [NodeType.appSide]. */
    override val appSide = false
    override val name = "sd.sample_legacy"
    /** ⚠ Replaced by the fused sampler — docs/ARCHITECTURE.md §5.7. Registered
     * for one build so the old graph and the new one can be rendered side by
     * side at the same seed, then deleted. [NodeType.hidden]. */
    override val hidden = true
    /**
     * ⚠ 2: the prompt left the node, so nothing it cached under 1 is comparable.
     * ⚠ 3: `scheduler` is sent. Everything cached under 2 was rendered with the
     * backend's `dpm` default, and a cached latent from then is not what this
     * node would produce now -- on a model whose default is not `dpm` it is a
     * visibly different picture.
     */
    override val version = "3"
    /**
     * ⚠ `latent` is OPTIONAL: connected it means img2img, unconnected it means
     * start from noise. The executor only requires the inputs a graph actually
     * wires, so one node type covers both — and a separate "img2img sampler"
     * node would be the same op with a different name and a second cache key.
     *
     * ⚠⚠ `cond` is NOT optional, and it is the only input that is not. An
     * unwired sampler cannot render anything at all now, so it refuses by name
     * in [run] rather than sending an empty prompt to CLIP and returning the
     * soup that a null conditioning produces.
     */
    override val inputs = listOf(Port("cond", "COND"), Port("latent", "LATENT"))
    override val outputs = listOf(Port("latent", "LATENT"))
    override val category = "sampling"
    override val widgets get() = listOf(
        // ⚠⚠ Defaults from the MODEL, not from a literal. A distilled
        // checkpoint publishes something like 10 steps at cfg 1.5, and this
        // app's 20/7.5 renders it burnt and oversaturated rather than failing
        // -- measured on device 2026-09-10. A checkpoint that says nothing gets
        // ModelCatalog.DEFAULT_STEPS/DEFAULT_CFG, which are these same numbers.
        Widget("steps", "int", SelectedModel.spec.steps.toString(), 1.0, STEPS_MAX.toDouble()),
        // ⚠ `fine`: the slider weights its travel toward 1.0 and keeps two
        // decimals there, because a distilled checkpoint lives between 1.0 and
        // 2.0 and a linear 1..20 track gives that band 5% of its length.
        Widget("cfg", "float", SelectedModel.spec.cfg.toString(), 1.0, 20.0, fine = true),
        // ⭐ 0 rolls a new seed on every Run. A fixed seed is what makes a
        // render reproducible; 0 is what makes Run mean "give me another one"
        // instead of returning the cached picture unchanged.
        Widget(
            "seed", "int", "0",
            hintRes = R.string.hint_seed_picture,
        ),
        // ⚠ Only read when `latent` is connected. 1.0 renoises completely,
        // which is txt2img with extra steps -- the backend defaults to 0.6 for
        // the same reason.
        Widget("denoise", "float", "0.65", 0.0, 1.0),
        // ⭐⭐ The sampler. ⚠⚠ This node did not send one until 2026-09-10, so
        // every render this app ever made used the backend's `dpm` default --
        // including checkpoints whose author published a different one. On a
        // distilled model at its own settings (10 steps, cfg 1.5) that is the
        // difference between a crunchy over-sharpened picture and a clean one.
        //
        // ⚠ Defaults from the MODEL, like `model`/`width`/`height` above: the
        // checkpoint knows which sampler it was tuned for and the user should
        // not have to. ⚠ Chips, not text -- an unknown value falls through to
        // `dpm` inside the backend in silence (`ModelCatalog.SCHEDULERS`).
        Widget(
            "scheduler", "string", SelectedModel.spec.scheduler,
            options = ModelCatalog.SCHEDULERS,
            hintRes = R.string.hint_sampler,
        ),
        // ⚠ model / width / height are the CONTEXT KEY (§4), not ordinary
        // knobs: changing either costs a backend relaunch, and v1 pins one key
        // for the whole graph. They are listed so the inspector can show them,
        // and the executor still refuses a graph that needs two.
        Widget("model", "string", SelectedModel.id, locked = CONTEXT_KEY_LOCK, contextKey = true),
        *aspectWidget(),
        // ⚠⚠ contextKey but NOT locked: a size is chosen ON a node now, and
        // choosing it rewrites every other backend node in the graph
        // ([contextKeyRetarget]) rather than leaving two keys behind. The
        // inspector replaces this pair with ONE chip row of the sizes the
        // model's patches actually make reachable -- a free number field would
        // let a user type 640, which has no patch and fails at launch.
        Widget("width", "int", SelectedModel.res.width.toString(), contextKey = true),
        Widget("height", "int", SelectedModel.res.height.toString(), contextKey = true),
    )

    override fun contextKey(node: Node) = backendContextKey(node)

    override suspend fun run(ctx: NodeCtx, node: Node, inputs: Map<String, Value>): Value {
        // ⚠⚠ Required, and refused HERE with the fix in the sentence. A user who
        // drags a Sampler out of the palette has a node that cannot run until
        // they wire text into it, and "missing param prompt" would have pointed
        // at a knob that no longer exists.
        val cond = inputs["cond"]
            ?: throw IllegalArgumentException(
                "node \"${node.id}\": nothing is wired into \"cond\". " +
                    "the prompt lives in a Text Encode node now; connect one"
            )
        if (!(cond is Value.Handle && cond.kind == "cond")) {
            throw IllegalArgumentException(
                "node \"${node.id}\": input \"cond\" carries ${cond.describe()}, " +
                    "not a conditioning"
            )
        }
        // ⚠ Absent is normal, not an error: an unconnected `latent` is txt2img.
        val from = inputs["latent"]
        if (from != null && !(from is Value.Handle && from.kind == "latent")) {
            throw IllegalArgumentException(
                "node \"${node.id}\": input \"latent\" carries ${from.describe()}, not a latent"
            )
        }
        val r = ctx.host.sample(
            steps = node.int("steps"),
            cfg = node.dbl("cfg"),
            seed = node.int("seed"),
            width = node.int("width"),
            height = node.int("height"),
            latentHandle = (from as? Value.Handle)?.id,
            denoise = node.dbl("denoise"),
            scheduler = node.str("scheduler"),
            condHandle = cond.id,
            // ⚠ Only a ratio that actually crops is sent. `1:1` (and anything
            // malformed) resolves to null, which is exactly what the backend
            // does with equal terms -- so the two agree on "no aspect" without
            // the app having to know that.
            aspect = nodeAspect(node)
                ?.takeIf { ModelCatalog.aspectTarget(it, Res(node.int("width"), node.int("height"))) != null },
            // ⚠ No previews from the executor yet. They cost a VAE decode per
            // stride (measured by the `preview` op), so turning them on is a
            // per-node choice the canvas makes, not a default.
            onProgress = ctx.onProgress,
        )
        return when (r) {
            is Ops.Result.Ok -> Value.Handle(r.value.handle, "latent")
            is Ops.Result.Err -> throw OpFailure("sample", r.code, r.body)
        }
    }
}

internal object OldVaeDecodeNode : NodeType {
    /** ⚠ Reaches the backend, so never run for a preview. [NodeType.appSide]. */
    override val appSide = false
    override val name = "sd.vae_decode"
    /** ⚠ Replaced by the fused sampler — docs/ARCHITECTURE.md §5.7. Registered
     * for one build so the old graph and the new one can be rendered side by
     * side at the same seed, then deleted. [NodeType.hidden]. */
    override val hidden = true
    override val version = "1"
    override val inputs = listOf(Port("latent", "LATENT"))
    override val outputs = listOf(Port("image", "IMAGE"))
    override val category = "latent"
    override val widgets get() = listOf(
        Widget("model", "string", SelectedModel.id, locked = CONTEXT_KEY_LOCK, contextKey = true),
        // ⚠⚠ contextKey but NOT locked: a size is chosen ON a node now, and
        // choosing it rewrites every other backend node in the graph
        // ([contextKeyRetarget]) rather than leaving two keys behind. The
        // inspector replaces this pair with ONE chip row of the sizes the
        // model's patches actually make reachable -- a free number field would
        // let a user type 640, which has no patch and fails at launch.
        Widget("width", "int", SelectedModel.res.width.toString(), contextKey = true),
        Widget("height", "int", SelectedModel.res.height.toString(), contextKey = true),
        // ⚠ Declared here as well as on the sampler because THIS node is where
        // the crop happens -- see [run]. [aspectRetarget] keeps the two equal.
        *aspectWidget(),
    )

    override fun contextKey(node: Node) = backendContextKey(node)

    /**
     * ⚠⚠ **The aspect crop that `/generate` does and the op path does not.**
     *
     * `opSample` sets `return_latent = true`, and `generate()` returns on that
     * flag (`Pipeline.hpp`) **before** `decodeToPixels` and therefore before its
     * own `needsAspectCrop` / `cropCenter` at the tail. So on the monolithic
     * path a 16:9 request yields a 1024x576 picture, and on the decomposed node
     * path the identical request yields the target rectangle **letterboxed
     * inside a full 1024² frame** — sampled correctly, never cut out.
     *
     * ⇒ Reattached here, in Kotlin, on the decoded bitmap. App-side by choice:
     * no rebuild, no patch to regenerate, and it cannot break the shared C++
     * that `/generate` still depends on.
     *
     * ⚠ Centred, because the backend centres the rectangle it paints
     * (`req.width - paint_w) / 2`). Off-by-one here is an off-centre picture
     * with nothing to report it, which is why [ModelCatalog.aspectTarget]
     * mirrors the C++ sum exactly rather than approximating the ratio.
     */
    override suspend fun run(ctx: NodeCtx, node: Node, inputs: Map<String, Value>): Value {
        val latent = inputs["latent"]
            ?: throw IllegalArgumentException("node \"${node.id}\": input \"latent\" is not connected")
        if (latent !is Value.Handle || latent.kind != "latent") {
            throw IllegalArgumentException(
                "node \"${node.id}\": input \"latent\" carries ${latent.describe()}, not a latent"
            )
        }
        return decode(ctx, latent.id, node.int("width"), node.int("height"), nodeAspect(node))
    }

    /**
     * ⭐⭐ latent -> pixels, aspect crop included — and the ONLY implementation.
     *
     * ⚠⚠ The fused sampler ends with this call (docs/ARCHITECTURE.md §5.7). The
     * aspect crop below is the half that must not be re-typed anywhere: it
     * exists because `/sample` returns before the C++ does its own crop, so a
     * second copy that forgot it would letterbox every non-square picture.
     */
    suspend fun decode(
        ctx: NodeCtx,
        latentId: String,
        w: Int,
        h: Int,
        aspect: String?,
    ): Value.Image {
        return when (val r = ctx.host.vaeDecode(latentId, w, h)) {
            is Ops.Result.Ok -> {
                val full = ctx.images.decode(r.value.png)
                    ?: throw OpFailure("vae_decode", 200,
                        "returned ${r.value.png.size} B that would not decode as an image")
                val target = aspect?.let { ModelCatalog.aspectTarget(it, Res(w, h)) }
                if (target == null || (target.width == full.width && target.height == full.height)) {
                    // ⭐ The backend already hashed these pixels, so its rgb_sha
                    // IS the content address -- no reason to hash a megabyte
                    // again, and using the same id everywhere means a decode and
                    // a re-decode are interchangeable to everything downstream.
                    val id = ctx.images.put(full, png = r.value.png, id = "img_" + r.value.rgbSha)
                    return Value.Image(id, full.width, full.height)
                }
                // ⚠ Refuse rather than clamp: a target bigger than the canvas
                // means [ModelCatalog.aspectTarget] and the backend disagree,
                // and silently shrinking the crop would hide exactly the drift
                // that comment warns about.
                if (target.width > full.width || target.height > full.height) {
                    throw OpFailure("vae_decode", 200,
                        "aspect $aspect wants ${target.width}x${target.height} " +
                            "out of a ${full.width}x${full.height} canvas")
                }
                val cropped = cropCenter(full, target.width, target.height)
                // ⚠⚠ A DIFFERENT id, derived from the backend's hash plus the
                // crop. Reusing `rgb_sha` would address the uncropped frame,
                // so a graph that changed only its aspect would serve the
                // previous shape's pixels out of the image store.
                val id = ctx.images.put(
                    cropped, id = "img_" + r.value.rgbSha + "_${target.width}x${target.height}",
                )
                Value.Image(id, cropped.width, cropped.height)
            }
            is Ops.Result.Err -> throw OpFailure("vae_decode", r.code, r.body)
        }
    }
}

internal val EXECUTOR_TEST_TYPES: Map<String, NodeType> =
    NODE_TYPES + listOf(OldTextEncodeNode, OldSampleNode, OldVaeDecodeNode).associateBy { it.name }
