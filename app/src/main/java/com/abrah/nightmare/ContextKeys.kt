package com.abrah.nightmare

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch

// What a graph needs launched: aspect and context keys, the retargets a model switch makes, the order
// multi-checkpoint graphs run in. Split out of Executor.kt along top-level declarations (1.6.352, CLAUDE.md: a file past
// ~2,000 lines).

/**
 * ⭐⭐ The aspect chip, declared **only by the families that can honour it**.
 *
 * ⚠⚠ Not a context-key knob and deliberately not locked: `aspect_ratio` is a
 * REQUEST field that costs no relaunch (`ModelCatalog.aspectTarget`). Locking
 * it would say the opposite of what is true, and putting it in the key would
 * make a change of shape cost 2.3-5 s for nothing.
 *
 * ⚠ Absent on SD 1.5 rather than present-and-ignored: the backend only reads
 * `aspect_ratio` for `sdxl`/`anima`, so on SD 1.5 this would be a knob that
 * silently does nothing — and SD 1.5 has real resolutions instead.
 *
 * ⚠ A spread, so a family switch simply removes it. An `aspect` param already
 * written stays in `node.params` and keeps being hashed into the cache key
 * (that is `applyDefaults`' rule), which is correct: it is the value the node
 * would use again if the user switched back.
 *
 * ⚠ `internal`: the fused sampler declares the same knob, and a second
 * copy of "which families crop to shape" is the drift `aspectAgrees` stops.
 *
 * ⚠⚠ [spec] is the model of the TYPE declaring it — `SdSampler` passes its own
 * family's. Reading the top-bar selection here gave an SD 1.5 node an aspect
 * chip whenever SDXL was selected, which read as "the model switch did nothing"
 * (2026-09-17). The legacy types still default to the selection.
 */
internal fun aspectWidget(spec: ModelSpec = SelectedModel.spec): Array<Widget> =
    if (!spec.fixedCanvas) emptyArray()
    else arrayOf(
        Widget(
            "aspect", "string", ModelCatalog.DEFAULT_ASPECT,
            options = ModelCatalog.ASPECTS,
            hintRes = R.string.hint_fixed_family_shape,
            hintArgs = listOf(spec.native),
        )
    )

/**
 * ⭐ Keep `aspect` identical on every node in the graph that declares it.
 *
 * ⚠⚠ **The sampler and the decoder must agree or the picture is wrong, and
 * nothing would report it.** `/sample` uses the ratio to place the inpaint
 * rectangle; the decode node uses it to cut that rectangle back out. Two
 * different values crop the wrong region of a correctly rendered canvas — a
 * plausible picture, off centre, with no error anywhere.
 *
 * ⇒ Written graph-wide from one choice, by WIDGET rather than by node type, for
 * the same reason [modelRecipeRetarget] is: a plugin node declaring `aspect`
 * gets the same treatment and one that does not is left alone.
 */
fun aspectRetarget(
    graph: Graph,
    types: Map<String, NodeType>,
    aspect: String,
): Map<String, Map<String, String>> {
    val out = LinkedHashMap<String, Map<String, String>>()
    for (n in graph.nodes) {
        val t = types[n.type] ?: continue
        // ⚠⚠ Only the FIXED-CANVAS aspect ([aspectWidget]'s vocabulary):
        // `image.crop` declares an `aspect` of its own, and a ratio written there
        // from a sampler's chip would re-frame a crop nobody touched.
        val w = t.widgets.firstOrNull { it.name == "aspect" } ?: continue
        if (w.options != ModelCatalog.ASPECTS) continue
        if (n.params["aspect"] == aspect) continue
        out[n.id] = mapOf("aspect" to aspect)
    }
    return out
}

/**
 * ⭐⭐ The `aspect` this node should actually act on, or **null**.
 *
 * ⚠⚠ **A leftover `aspect` param is normal and must be ignored, not obeyed.**
 * The chip is only DECLARED by a fixed-canvas family ([aspectWidget]), but a
 * param already written stays in `node.params` when the graph is retargeted to
 * SD 1.5 — that is `applyDefaults`' rule, and it is right, because switching
 * back should restore the user's choice. What was wrong was ACTING on it:
 * `RequestParser.hpp` only reads `aspect_ratio` for `sdxl`/`anima`, so on SD 1.5
 * the backend rendered a full frame while the app cropped it anyway. Reported
 * from the phone 2026-09-11 as a decode of **432x768** — 768 with a stale 9:16
 * applied to it.
 *
 * ⚠ Keyed on the node's OWN `model`, never [SelectedModel]: the graph is
 * authoritative (`docs/MODELS.md` §4), and this must agree with what the
 * SAMPLER sent for the same node.
 */
fun nodeAspect(node: Node): String? {
    val spec = ModelCatalog.byId(node.params["model"].orEmpty()) ?: return null
    if (!spec.fixedCanvas) return null
    return node.params["aspect"]
}

/**
 * ⭐⭐ The [ContextKey] of a node that names a checkpoint -- the ONE place the
 * three backend node types derive one.
 *
 * ⚠⚠ `--type` used to be the literal `"sd15npu"` written out four times: here
 * three times and once in [BackendProcess]. Four literals that must agree are a
 * bug waiting for the second family, and the failure is silent rather than
 * loud -- `sdxl` forces 1024 inside the backend's request parser whatever the
 * client sends, so a node keyed at 512 against an SDXL process renders 1024 and
 * reports success. ⇒ Both sides now read [ModelCatalog.backendTypeOf], and a
 * family is data.
 *
 * ⚠ Keyed on the node's OWN `model` param, not on [SelectedModel]: the graph is
 * authoritative (`docs/MODELS.md` §4), and it is what the executor refuses two
 * of.
 */
fun backendContextKey(node: Node): ContextKey {
    // ⭐⭐ A DiT model's size is a REQUEST field, not a launch one: no patch,
    // no graph compiled per shape. Keying on the node's width/height would
    // relaunch the backend for every slider move, so it keys on the model's
    // native size — one process serves every size.
    // ⚠ A fixed-canvas family (SDXL, Anima on the NPU) keys on its own square too: the backend forces it, and a
    // stray size on the node launched at 1536x2048 for a 1024² model (GitHub #60, [SdSampler.canvasOf]).
    val dit = ModelCatalog.byId(node.str("model"))?.takeIf { it.isDit || it.fixedCanvas }
    return ContextKey(
        ModelCatalog.backendTypeOf(node.str("model")),
        node.str("model"),
        dit?.native?.width ?: node.int("width"),
        dit?.native?.height ?: node.int("height"),
    )
}

/**
 * ⭐ The checkpoints this graph names, in order, without duplicates.
 *
 * ⚠ Read off the WIDGET declaration rather than off `contextKey()`, so it
 * cannot throw on a malformed param -- it is asked on the path that OPENS a
 * workflow, and a graph that will not run must still open.
 *
 * ⚠ `.size > 1` here is the same condition the executor refuses a run for; this
 * is just the version the UI can ask before there is anything to refuse.
 */
fun contextKeyModels(graph: Graph, types: Map<String, NodeType>): List<String> =
    graph.nodes.mapNotNull { n ->
        val t = types[n.type] ?: return@mapNotNull null
        // ⚠⚠ A node bound to ONE model has no `model` knob and still names a key: Wan video
        // ([com.abrah.nightmare.npu.WanVideoNode]). Without this its graph read as "no model"
        // and Run launched an upscaler-only backend. Guarded: this path must not throw.
        if (t.widgets.none { it.name == "model" && it.contextKey }) runCatching { t.contextKey(n)?.model }.getOrNull()
        else n.params["model"]
    }.distinct()

/**
 * ⭐ The resolutions this graph's backend nodes name, without duplicates.
 *
 * ⚠ The sibling of [contextKeyModels] and for the same reason: read off the
 * WIDGET declaration rather than off `contextKey()`, so it cannot throw on a
 * malformed param. It is asked on the path that OPENS a workflow, and a graph
 * that will not run must still open.
 *
 * ⚠ A node missing either half contributes nothing rather than a half-formed
 * size — `applyDefaults` will fill it in, and guessing here would make the
 * adopted resolution depend on which node happened to be incomplete.
 */
fun contextKeyResolutions(graph: Graph, types: Map<String, NodeType>): List<Res> =
    graph.nodes.mapNotNull { n ->
        val t = types[n.type] ?: return@mapNotNull null
        val keyed = t.widgets.filter { it.contextKey }.map { it.name }.toSet()
        if ("width" !in keyed || "height" !in keyed) return@mapNotNull null
        val w = n.params["width"]?.toIntOrNull() ?: return@mapNotNull null
        val h = n.params["height"]?.toIntOrNull() ?: return@mapNotNull null
        Res(w, h)
    }.distinct()

/**
 * ⭐⭐ What to write into each node so the whole graph names [spec] -- i.e. the
 * "which rewrites every node" half of the executor's own advice.
 *
 * ⚠⚠ It was advice about something that did not exist. A graph naming a model
 * the user had deleted (or switched away from mid-edit) reports "needs 2 backend
 * contexts", and the fix it prints is "open Models and select one, which
 * rewrites every node" -- but selecting a model only moved a global, so a user
 * who followed the instruction exactly stayed stuck, with three locked knobs
 * they could not edit and no other way out.
 *
 * ⚠ Driven by the WIDGET declaration rather than by a list of param names, so a
 * plugin node that declares its own context-key knobs is retargeted too, and a
 * node that merely happens to carry a param called `width` is not.
 *
 * ⚠ Returns only nodes that actually change, so a caller can tell "nothing to
 * do" from "done" without diffing the graph.
 */
fun contextKeyRetarget(
    graph: Graph,
    types: Map<String, NodeType>,
    spec: ModelSpec,
    /**
     * ⚠ The size to write, defaulting to the model's native one. Passed
     * explicitly when the user picks a resolution: that is the SAME act as
     * picking a model -- both rewrite the whole graph's context key, which is
     * what keeps §5.2's one-key-per-graph pin true while the size is editable.
     */
    res: Res = spec.native,
): Map<String, Map<String, String>> {
    val wanted = mapOf(
        "model" to spec.id,
        "width" to res.width.toString(),
        "height" to res.height.toString(),
    )
    val out = LinkedHashMap<String, Map<String, String>>()
    for (n in graph.nodes) {
        val t = types[n.type] ?: continue
        val keyed = t.widgets.filter { it.contextKey }.map { it.name }.toSet()
        val change = wanted.filterKeys { it in keyed && n.params[it] != wanted[it] }
        if (change.isNotEmpty()) out[n.id] = change
    }
    return out
}

/**
 * ⭐⭐ The new model's own recipe, written ONTO the graph.
 *
 * ⚠⚠ **This exists because a default resolved at RUN time is not
 * reproducible.** `steps`/`cfg`/`scheduler` default from the selected model
 * ([ModelSpec]), so a node carrying none of them renders differently after a
 * model switch while the graph on disk is byte-identical. The numbers the
 * inspector shows are the new model's; what actually ran is whatever the
 * defaults resolved to at that moment, and nothing records which.
 *
 * ⇒ Switching models WRITES the new model's numbers into every sampler, so
 * displayed == stored == rendered. ⚠ It overwrites a value set by hand, and
 * that is the intended trade: asking for a checkpoint is asking for its
 * published recipe. The change is announced in the run log, never silent.
 *
 * ⚠ Deliberately NOT `seed` — that one is the user's, and switching models is
 * no reason to lose a seed they locked.
 */
fun modelRecipeRetarget(
    graph: Graph,
    types: Map<String, NodeType>,
    spec: ModelSpec,
): Map<String, Map<String, String>> {
    val out = LinkedHashMap<String, Map<String, String>>()
    for (n in graph.nodes) {
        val t = types[n.type] ?: continue
        // ⚠ By WIDGET, not by node type: a plugin sampler declaring the same
        // knobs gets the same treatment, and one that does not is left alone.
        val has = t.widgets.map { it.name }.toSet()
        val wanted = mapOf(
            "steps" to spec.steps.toString(),
            "cfg" to spec.cfg.toString(),
            "scheduler" to spec.scheduler,
        )
        val change = wanted.filterKeys { it in has && n.params[it] != wanted[it] }
        if (change.isNotEmpty()) out[n.id] = change
    }
    return out
}

/**
 * ⭐⭐ The new model's STARTER PROMPT, written onto the graph -- but only over
 * text the app itself put there.
 *
 * ⚠⚠ **This is the one retarget that must not overwrite the user.**
 * [modelRecipeRetarget] overwrites `steps`/`cfg` by design, because asking for
 * a checkpoint is asking for its published recipe. A prompt is the opposite:
 * it is the sentence the user came to write, and a model switch that erased it
 * would be the worst kind of data loss -- silent, and on the one field nothing
 * else in the app can reconstruct.
 *
 * ⚠ So "untouched" is decided by VALUE, not by tracking edits: a field is the
 * app's to rewrite when it is blank or still carries some catalogue model's own
 * prompt, which is exactly the set of strings this function and the recipes
 * ever write. Anything else was typed by a person and is left alone. That is
 * `local-dream`'s `!prefs.hasSaved` rule without the per-model store -- a graph
 * is not a screen, and the text lives in the file rather than in preferences.
 *
 * ⚠ Both fields or neither, and keyed on the node declaring BOTH widgets --
 * the CLIP-encode shape. A plugin node with a lone `prompt` string widget means
 * something else by it.
 */
/**
 * ⚠⚠ The literals the RECIPES carried before they read the model — app-written
 * text that predates [ModelSpec.prompt] being consumed at all.
 *
 * Without them the feature looks broken on the one graph everybody has: the
 * canvas autosave was built from a recipe that hardcoded these, so every
 * existing canvas would read as "the user typed this" and never pick up a
 * checkpoint's own prompt. ⚠ The risk is the mirror image and it is small: a
 * user who deliberately kept `a cat on grass` loses it on a model switch, and
 * can type it back. ⚠ Frozen — never extend this with a value the app still
 * writes, or the untouched test stops meaning anything.
 */
private val LEGACY_RECIPE_TEXT = setOf(
    "a cat on grass",
    "blurry, lowres",
    "masterpiece, best quality, highly detailed,",
    // ⭐ The anime models' negative up to 1.6.487: it held "2girl", which took a second person out of a picture that asked for one.
    OLD_NEG_ANIME,
)

private const val OLD_NEG_ANIME =
    "lowres, bad anatomy, bad hands, missing fingers, extra fingers, bad arms, missing legs, missing arms, poorly drawn face, " +
        "bad face, fused face, cloned face, three crus, fused feet, fused thigh, extra crus, ugly fingers, horn, realistic photo, " +
        "huge eyes, worst face, 2girl, long fingers, disconnected limbs,"

/**
 * ⭐ [this] with an untouched old anime negative as the preset is now; the same object when it holds none. ⚠ Letter for letter, so
 * nothing a person typed. ⚠ For the starter flows a person goes on with (the view model's restored canvas and its drafts), never
 * for a saved flow or a result's: that one must give its picture again.
 */
internal fun Graph.withTodaysAnimeNegative(): Graph =
    if (nodes.none { it.params["negative"] == OLD_NEG_ANIME }) this
    else copy(nodes = nodes.map { n ->
        if (n.params["negative"] == OLD_NEG_ANIME) n.copy(params = n.params + ("negative" to ModelCatalog.NEG_ANIME)) else n
    })

fun modelPromptRetarget(
    graph: Graph,
    types: Map<String, NodeType>,
    spec: ModelSpec,
    /** ⭐ The random prompt the open flow began with ([PromptPacks.startOf]): ours as well. It stays on a model of its own family. */
    random: String? = null,
): Map<String, Map<String, String>> {
    val out = LinkedHashMap<String, Map<String, String>>()
    // ⚠ Every model's, not just the previously selected one: A -> B -> C must
    // still recognise A's prompt as ours. ⚠ `all` rather than `builtIn`, so an
    // imported model's `config.json` prompt counts too.
    // ⚠⚠ The FAMILY defaults count as ours too, and leaving them out was the
    // bug waiting to happen: since 2026-09-15 a new graph opens on
    // [ModelSpec.starterPrompt], which is the family text whenever a checkpoint
    // has none — so text this app wrote a minute ago would have read as
    // "the user typed this" and frozen forever.
    val ours = ModelCatalog.all.flatMap { listOf(it.prompt, it.negative) }.toSet() +
        Family.entries.flatMap { listOf(it.prompt, it.negative) } +
        "" + LEGACY_RECIPE_TEXT + listOfNotNull(random)
    val staysRandom = random != null && PromptPacks.nameOf(spec.family) == PromptPacks.OPENS_RANDOM
    val wanted = mapOf("prompt" to spec.starterPrompt, "negative" to spec.starterNegative)
    for (n in graph.nodes) {
        val t = types[n.type] ?: continue
        val has = t.widgets.map { it.name }.toSet()
        if (!has.containsAll(wanted.keys)) continue
        val change = wanted.filterKeys { k ->
            n.params[k].orEmpty() in ours && n.params[k] != wanted[k] && !(staysRandom && k == "prompt" && n.params[k] == random)
        }
        if (change.isNotEmpty()) out[n.id] = change
    }
    return out
}


/**
 * ⭐⭐⭐ **The process scheduler** — a topological order that switches backend
 * context as few times as it can.
 *
 * `docs/ARCHITECTURE.md` §4. `--type`, `--model_dir` and `--patch` bind at
 * BACKEND LAUNCH, so changing checkpoint or resolution is a kill + relaunch
 * costing **2.3–5 s** — about a whole render. A graph using two checkpoints was
 * REFUSED until 2026-09-15; now it is ordered.
 *
 * ⭐ The rule, in one sentence a user can predict: **finish everything runnable
 * under the checkpoint that is already loaded before switching.** When nothing
 * is runnable under it, switch to whichever key has the most ready work.
 *
 * ⚠⚠ Not optimal in general — minimising transitions over a DAG is a hard
 * problem — and it does not need to be: a canvas holds a handful of samplers,
 * and a rule a person can state beats one they cannot. ⚠ Where two keys tie,
 * the user's own node ORDER breaks it, which is §4's rule for batch axes and
 * the same instinct here.
 *
 * ⚠ A node with a NULL key (every app-side node, `image.upscale`, the video
 * path) runs under whatever is loaded and never forces a switch — that property
 * is what makes a mixed graph tractable at all.
 *
 * @param order a valid topological order; the result is a permutation of it.
 */
fun scheduleByKey(
    order: List<Node>,
    keyOf: (Node) -> ContextKey?,
    /**
     * ⭐ The key the backend ALREADY holds, when one does. Work under it runs
     * first, so a graph naming the loaded checkpoint never starts by leaving it.
     */
    start: ContextKey? = null,
): List<Node> {
    if (order.size < 2) return order
    val keys = order.associate { it.id to keyOf(it) }
    if (keys.values.filterNotNull().distinct().size < 2) return order

    // Dependencies as ids, so "ready" is a set test rather than a graph walk.
    val deps = order.associate { n -> n.id to n.inputs.values.map { it.node }.toSet() }
    val done = mutableSetOf<String>()
    val left = order.toMutableList()
    val out = ArrayList<Node>(order.size)
    // ⚠ Starts at what is loaded, or null — then the FIRST key is chosen by the
    // same rule as every other switch rather than by whichever node is first.
    var current: ContextKey? = start

    while (left.isNotEmpty()) {
        val ready = left.filter { done.containsAll(deps.getValue(it.id)) }
        // ⚠ A graph whose remaining nodes are all blocked is a cycle, which
        // `topoSort` refuses before this runs. Emitting the rest unchanged is
        // the safe answer rather than looping forever.
        if (ready.isEmpty()) { out += left; break }

        // Everything that needs no key, and everything already under it.
        val free = ready.filter { keys[it.id] == null || keys[it.id] == current }
        if (free.isNotEmpty()) {
            for (n in free) { out += n; done += n.id }
            left.removeAll(free.toSet())
            continue
        }
        // Nothing runnable here: switch to the key with the most ready work.
        // ⚠ `maxByOrNull` keeps the FIRST maximum, and `ready` is in the user's
        // node order — so a tie is broken the way they laid the graph out.
        current = ready.mapNotNull { keys[it.id] }
            .groupingBy { it }.eachCount()
            .entries.maxByOrNull { it.value }?.key
    }
    return out
}

/**
 * ⭐ Each `core.output` moved up to just after its last input (#7221).
 *
 * ⚠ The topological order is declaration order, so an Output written after a video node waited
 * for the whole video before it saved or showed the picture it was handed. It costs nothing and
 * feeds nothing ([MediaOutputNode] has no outputs), so running it early changes no other node's
 * order and never forces a checkpoint switch. Two Outputs on one input keep their order.
 *
 * @param order a valid topological order; the result is a permutation of it.
 */
fun outputsEarly(order: List<Node>): List<Node> {
    val isOutput = { n: Node -> n.type == MediaOutputNode.name }
    if (order.none(isOutput)) return order
    val out = order.filterNot(isOutput).toMutableList()
    for (n in order.filter(isOutput)) {
        val deps = n.inputs.values.map { it.node }.toSet()
        var at = out.indexOfLast { it.id in deps } + 1
        while (at < out.size && isOutput(out[at])) at++
        out.add(at, n)
    }
    return out
}

/**
 * ⭐⭐ The context key a Run must LAUNCH with: the first one [scheduleByKey]
 * will reach. Null when the graph names none, or cannot be ordered.
 *
 * ⚠⚠ Launching for anything else is a wasted start. Run used to launch for the
 * GLOBAL selection, so a sampler naming another checkpoint paid a start for the
 * selected model and then a relaunch for its own — on every Run, because the
 * next Run launched the selection again. Reported from the phone, 2026-09-16:
 * *"its always starting the model on every run"*.
 *
 * ⚠ [loaded] is passed through for the same reason the executor passes it: a
 * two-checkpoint graph should begin with whichever one is already up.
 */
fun launchKeyFor(graph: Graph, types: Map<String, NodeType>, loaded: ContextKey?): ContextKey? {
    val order = (topoSort(graph) as? Order.Ok)?.nodes ?: return null
    fun keyOf(n: Node) = try {
        types[n.type]?.contextKey(n)
    } catch (e: IllegalArgumentException) {
        null
    }
    return scheduleByKey(order, ::keyOf, loaded).firstNotNullOfOrNull(::keyOf)
}

/**
 * ⭐ The key a Run's pre-run launch asks for: [launchKeyFor]'s, unless the backend already holds ANOTHER key this graph
 * names, which is then kept. The executor switches only for a node that missed the cache, so keeping it costs nothing
 * when the first node misses (the switch moves to the executor) and saves a launch when it hits.
 * ⚠⚠ Review graph-runner-3: in Text to video (14B) with the picture's seed locked, Run killed the loaded 14B to load
 * the picture model, served the picture from the cache, then loaded the 14B again.
 */
fun preRunKeyFor(graph: Graph, types: Map<String, NodeType>, loaded: ContextKey?): ContextKey? {
    val first = launchKeyFor(graph, types, loaded) ?: return null
    if (loaded == null || first == loaded) return first
    val named = graph.nodes.any { n ->
        try { types[n.type]?.contextKey(n) == loaded } catch (e: IllegalArgumentException) { false }
    }
    return if (named) loaded else first
}

/**
 * ⭐ How many backend relaunches [order] will cost, for the run bar to say so
 * BEFORE the button is pressed.
 *
 * ⚠ Counted off the SCHEDULED order, never the graph: the whole point of
 * [scheduleByKey] is that the count depends on the order chosen.
 */
fun keyTransitions(order: List<Node>, keyOf: (Node) -> ContextKey?): Int {
    var current: ContextKey? = null
    var n = 0
    for (node in order) {
        val k = keyOf(node) ?: continue
        if (k != current) { if (current != null) n++; current = k }
    }
    return n
}
