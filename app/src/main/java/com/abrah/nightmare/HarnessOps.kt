package com.abrah.nightmare

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.abrah.nightmare.canvas.asParams
import kotlinx.coroutines.async
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first

/**
 * Every harness op, with no UI attached.
 *
 * ⚠⚠ The op bodies live HERE, not in the view model, because they must be
 * runnable with nothing on screen. `am start --es op …` works but brings the app
 * to the FOREGROUND, over whatever the person holding the phone was doing --
 * and this phone is someone's actual phone. [OpService] runs the identical code
 * from a background service, so a test costs the user nothing.
 *
 * ⇒ One copy, two front ends. A service that reimplemented these would drift
 * from the buttons and the two would stop being comparable, which is exactly
 * what makes a device report unattributable.
 */
class HarnessOps(private val ctx: Context, private val sink: Sink) {

    /**
     * Where an op's output goes. Only [say] must be implemented -- a headless
     * caller has no image to show and no progress bar to move, and forcing it
     * to write empty overrides would be noise.
     */
    interface Sink {
        fun say(text: String, bad: Boolean = false)
        fun image(bitmap: Bitmap) {}
        fun progress(stepOfTotal: Pair<Int, Int>?) {}
        fun backend(state: BackendState) {}
        /** ⭐ [model] is on its way into memory; [copied]: how much of its first-time copy is made, while one is. */
        fun loading(model: String?, copied: Float?) {}
        /** ⭐ …and is there, or will not come. */
        fun loaded(served: Boolean) {}
    }

    private fun say(text: String, bad: Boolean = false) = sink.say(text, bad)

    /** Bumped per decode so successive runs differ, and visibly so. */
    private var seed = 42

    /**
     * ⚠ FIXED, unlike [seed]. sample() is content-addressed on the seed, so a
     * bumping one would return a new handle every run and the latent cache
     * could never be seen to work. tools/sample_stream.sh pins 42 too, so the
     * app and the shell client are comparable.
     */
    private val sampleSeed = 42

    /** ⚠ One prompt for the preview measurement, so the two runs differ only in previews. */
    private val PREVIEW_PROMPT = "a cat on grass"
    private val PREVIEW_NEG = "blurry, lowres"

    /**
     * Where app-side pixels live, shared by the executor and by the plugin
     * host. ⚠ ONE store: a plugin returns an image id and the executor has to
     * be able to resolve it, so two stores would fail with "unknown handle" on
     * the first Tier 0 node.
     */
    /** ⚠ Exposed so the canvas can draw node previews from the same store the
     * executor fills; a second store would show stale pictures. */
    val images = ImageStore()

    /**
     * ⚠ Lazy, because constructing it loads libnmjs.so and creates a QuickJS
     * runtime. Doing that when the harness object is built would mean every app
     * start paid for a plugin engine it may never use -- and would turn a
     * missing native library into a crash at launch rather than a legible
     * failure in the op that needed it.
     */
    private val plugins by lazy { PluginHost(images, BackendLatents) }

    /**
     * The bridge from a synchronous host op to a suspending HTTP call.
     *
     * ⚠⚠ `runBlocking`, deliberately and with its eyes open. `host.call` cannot
     * be async (see [LatentOps]), so SOMETHING has to block; doing it here keeps
     * the blocking on the node's own thread, which the executor already owns
     * and runs off the main thread. ⚠ It would be wrong the moment a host op
     * were called from the main thread — which is why nothing may call
     * [HarnessOps] from there.
     */
    private object BackendLatents : LatentOps {
        override fun blend(a: String, b: String, maskPng: ByteArray): String =
            kotlinx.coroutines.runBlocking {
                when (val r = Ops.latentBlend(a, b, maskPng)) {
                    is Ops.Result.Ok -> r.value.handle
                    // ⚠ The backend's own words, not a tidy summary: its error
                    // bodies name the actual problem, and the plugin author is
                    // the one who has to act on it.
                    is Ops.Result.Err -> throw IllegalStateException(
                        "latent.blend failed http ${r.code}: ${r.body.take(160)}"
                    )
                }
            }
    }

    /**
     * ⚠ One instance, held for this object's life, because the CACHE IS ITS
     * STATE. A per-run executor would be correct and would never skip
     * anything, which is the same as not having built it.
     *
     * ⚠ Also lazy, and it must stay that way: it takes [PluginHost.types] by
     * reference so a plugin loaded later shows up without rebuilding the
     * executor -- and building it eagerly would construct the JS runtime at app
     * start through that reference.
     */
    /** ⚠ A test stands in for the engine with these two, set before the first run. */
    internal var host: OpHost = BackendHost
    internal var relaunch: suspend (ContextKey) -> Boolean = { ensureBackend(it) }
    /** ⚠ …and for its start before a run ([ensureBackendFor]). Null: the real one. */
    internal var start: (suspend (Graph) -> Boolean)? = null

    /** ⭐ Upscale switched off on an Output while a Run goes ([UpscaleSwitch]). */
    internal val upscaleSwitch = UpscaleSwitch()

    private val executor by lazy {
        // ⚠ The Context is for OutputNode, which writes to MediaStore. Nothing
        // else in the executor touches the platform, and the parameter is
        // nullable so the JVM tests can build one without Android.
        Executor(
            // ⚠ A live view of [nodeTypes], not `plugins.types`: the held types ([withHeld], Fibo's inpaint, #179) must
            // reach the executor while a harness A/B runs. Given the plain map it refused `unknown type "fibo2.inpaint"`.
            host = host, images = images, android = ctx,
            types = object : AbstractMap<String, NodeType>() {
                override val entries get() = nodeTypes().entries
                override fun get(key: String) = nodeTypes()[key]
                override fun containsKey(key: String) = nodeTypes().containsKey(key)
            },
            // ⭐⭐ The relaunch, mid-graph. The executor decides WHEN a different
            // checkpoint is needed; this is the layer that already knows how to
            // start one and wait for /health.
            switchKey = { key -> relaunch(key) },
            loadedKey = { BackendProcess.launchedKey },
            endedAs = { BackendProcess.endedAs },
            // ⭐ A failed switch says the launch's own refusal, as a failed pre-run launch does.
            switchRefusal = { BackendProcess.lastRefusal },
            stopEngine = { stopBackend() },
            upscaleServer = {
                if (BackendProcess.restorerServer && Backend.probe("/health").code == 200) true
                else { stopBackend(); say("starting an upscale-only backend for the diffusion upscaler…"); launchBackend(upscalerOnly = true, restorer = true) }
            },
            // ⭐ The NSFW output filter: a no-op while it is off ([ContentFilter.screen]).
            screen = { v -> ContentFilter.screen(ctx, images, v) },
            upscaleSwitch = upscaleSwitch,
        )
    }

    /**
     * ⭐⭐ Forget every cached node result.
     *
     * ⚠⚠⚠ **A LoRA is keyed by NAME, and a file can be replaced under its
     * name.** `cacheKey` hashes a node's params, and the `loras` param holds
     * `style.safetensors`, not the bytes behind it — so importing a v2 over a
     * v1 and pressing Run on a locked seed serves the v1 picture back, with
     * nothing on screen saying so. Hashing the file instead would mean reading
     * 90 MB on every key, for a case that happens on import; dropping the cache
     * AT the import costs one re-render and is exact.
     *
     * ⚠ An imported EMBEDDING has a related but different problem and this
     * does not fix it: the backend reads `embeddings/` at LAUNCH
     * (`loadTextualInversions`), so a replaced embedding needs a relaunch, not
     * a cache drop.
     */
    fun dropNodeCache() {
        nodeCacheDrops++
        clearNodes()
    }

    private fun clearNodes() {
        executor.cache.clear()
        SdSampler.forgetBases()
    }

    /** ⭐ The [RenderSettings.version] this node cache was filled under. */
    private var cachedUnder = RenderSettings.version

    /** ⭐ How often [dropNodeCache] ran: a file was replaced under its name, so the same flow may give something else ([SameRun]). */
    internal var nodeCacheDrops = 0
        private set


    /**
     * Dispatch for an op named by intent, so the whole harness is drivable over
     * adb.
     *
     * ⚠ An unknown name LOGS rather than being ignored. A scripted op that
     * silently does nothing is indistinguishable from one that ran and failed,
     * and this project has already lost a session to a check that reported the
     * opposite of the truth.
     */
    suspend fun run(op: String, arg: String? = null) {
        say("intent op: $op" + (arg?.let { " $it" } ?: ""))
        // ⚠ Outside the `when`, or R8 would keep the op's name in every build.
        if (BuildConfig.ENGINE_TRY && op == com.abrah.nightmare.vlm.EngineTry.OP) {
            return com.abrah.nightmare.vlm.EngineTry.op(ctx, arg) { text, bad -> say(text, bad) }
        }
        when (op) {
            "start" -> launchBackend()
            "stop" -> stopBackend()
            "health" -> health()
            "encode_text" -> encodeText()
            "vae_decode" -> vaeDecode()
            "sample" -> sample()
            "graph" -> runGraph()
            "js" -> jsSmoke()
            "plugin" -> pluginGraph()
            "plugin_dir" -> pluginsFromDisk()
            "plugin_zip" -> installZips()
            "preview" -> previewCost()
            "canvas_run" -> canvasRun()
            // ⭐ The local API on / off with no screen (`docs/AGENT-API.md`): `--es arg on|off`.
            // ⚠ The FULL token goes to logcat only (the harness reads it there; only the shell can). [say] gets the
            // last four: run from MainActivity it lands in the in-app log, which an error report carries unredacted.
            "api" -> {
                com.abrah.nightmare.api.ApiSettings.setEnabled(ctx, arg != "off")
                com.abrah.nightmare.api.ApiService.syncWith(ctx)
                val token = com.abrah.nightmare.api.ApiSettings.token(ctx)
                android.util.Log.i("Harness", "api token $token")
                say("api: ${if (arg != "off") "on" else "off"} " +
                    com.abrah.nightmare.api.ApiService.addresses(ctx).joinToString { "$it:${com.abrah.nightmare.api.ApiSettings.PORT}" } +
                    " token …${token.takeLast(4)}")
            }
            "workflow_io" -> workflowRoundTrip()
            "save_image" -> saveImage()
            // ⭐ The reported upscale-save bug, isolated. `--es arg 4096`.
            "save_big" -> saveBig(arg)
            // ⭐⭐ …and the REAL flow: a picture upscaled, then saved.
            "save_upscaled" -> saveUpscaled(arg)
            "vae_roundtrip" -> vaeRoundTrip()
            "img2img" -> img2img()
            "graph_img2img" -> graphImg2Img()
            "cond_wire" -> condWire()
            "load_image" -> loadImageGraph()
            // ⭐ Drivable headlessly, because a download that fails silently on
            // a tab is a download nobody can debug. `--es arg upscaler_anime`.
            "upscalers" -> listUpscalers()
            "upscaler_install" -> installUpscaler(arg)
            // ⭐ GitHub #189: the model behind a button, the SAME setter Settings calls. `--es arg realistic=upscaler_remacri`.
            "upscaler_choose" -> chooseUpscaler(arg)
            // ⭐ LivePortrait ([com.abrah.nightmare.portrait.LivePortrait]): fetch this phone's tier; edit a picture file.
            // `--es arg /sdcard/Download/face.jpg@mouth_smile=1,head_yaw=-0.5` (a slider list after `@`).
            "lp_install" -> lpInstall()
            "lp_edit" -> lpEdit(arg)
            // ⭐ The "Edit a face" FLOW through the executor (`--es arg <file>@slider=v,…`): the node, not the native call.
            "face_flow" -> faceFlow(arg)
            // ⭐ "Animate a portrait" through the executor: `--es arg <photo>@<video>[@seconds]`.
            "animate_flow" -> animateFlow(arg)
            "models" -> listModels()
            // ⭐ What Settings → Clean temp files frees, headless: `temp_clean` lists, `temp_clean go` deletes. A test
            // session cleans the phone after itself without its screen (the user, 2026-10-22).
            "temp_clean" -> {
                val busy = RunLock.heldBy != null
                val targets = TempCleaner.targets(ctx, busy)
                targets.forEach { say("  ${it.absolutePath}") }
                if (arg == "go") say("temp_clean: freed ${TempCleaner.clean(ctx, busy) shr 20} MB")
                else say("temp_clean: ${targets.size} item(s), ${TempCleaner.scan(ctx, busy) shr 20} MB. `--es arg go` deletes them")
            }
            // ⭐ GitHub #78 (CPU and GPU temperatures, not the battery's): which thermal sensors THIS app may read.
            "thermal" -> thermalProbe()
            // ⭐ Saved #8770: the prompt counter vanished on 1.6.364. The vocabularies, then each installed model's budget
            // and the count of [arg] (or a fixed sentence) against it.
            "prompt_tokens" -> promptTokensProbe(arg)
            "model_install" -> installModel(arg)
            "model_delete" -> deleteModel(arg)
            "model_use" -> useModel(arg)
            "spillfill" -> spillFillOp(arg)
            "resolutions" -> listResolutions()
            "res_use" -> useResolution(arg)
            "aspect" -> aspectProbe(arg)
            "model_scan" -> scanModels()
            "model_import" -> importModels()
            "model_import_uri" -> importUri(arg)
            "dit_lora" -> ditLora(arg)
            // ⭐ Diagnose headless (`--es arg "<model id>[|KEY=VALUE;KEY=VALUE]"`, else the selected model): what a
            // tester's button runs. ⚠ The `KEY=VALUE` part is a FAULT for a control on a phone that renders clean
            // (Anima with every fusion on is black), added to every leg; a leg's own setting wins.
            "dit_diagnose" -> {
                val model = arg?.substringBefore('|')?.takeIf { it.isNotBlank() } ?: SelectedModel.id
                val fault = arg?.substringAfter('|', "").orEmpty().split(';')
                    .mapNotNull { kv -> kv.split('=', limit = 2).takeIf { it.size == 2 } }.associate { (k, v) -> k.trim() to v.trim() }
                // ⚠ `full=1` runs every leg past a clean control: proves no leg aborts, on a phone that renders clean.
                val full = fault["full"] == "1"
                val env = fault - "full"
                // ⚠ A switch only, never the loader's variables or a file ([injectable]).
                val refused = env.filterNot { (k, v) -> injectable(k, v) }.keys
                if (refused.isNotEmpty()) {
                    say("diagnose: $refused cannot be injected: a fault is a switch (a number or a word), not a file", bad = true)
                } else {
                    if (env.isNotEmpty()) say("diagnose: injected on every leg: $env")
                    say(diagnoseBlank(model, inject = env, stopWhenClean = !full).report(ModelCatalog.byId(model)?.label ?: model))
                }
            }
            // ⭐ Diagnose one kept picture headless (`--es arg <result id>`): its flow per leg, pictures to
            // `files/diagnose_picture/<n>.png`, the report to the log. What a picture's ⓘ → Diagnose runs.
            "diagnose_picture" -> diagnosePictureOp(arg)
            // ⭐ The newest kept results (`--es arg N`, default 12): each flow's node types, its clip (kept or not, bytes)
            // and picture size. What a Results viewer gets per item, read from the store, no screen needed.
            "results_list" -> {
                val store = com.abrah.nightmare.canvas.ResultsStore(java.io.File(ctx.filesDir, "results"))
                store.all().take(arg?.toIntOrNull() ?: 12).forEach { r ->
                    val types = store.flow(r.id)?.workflow?.graph?.nodes.orEmpty().joinToString(",") { it.type }
                    val clip = r.videoPath?.let { java.io.File(it) }
                    // ⚠ Why a flow would not read (an old shape refused, a missing field), not just an empty list.
                    val why = if (types.isNotEmpty()) "" else runCatching {
                        val meta = java.io.File(ctx.filesDir, "results/${r.id}.json")
                        com.abrah.nightmare.canvas.workflowFromJson(org.json.JSONObject(meta.readText()).getString("flow"))
                        " (empty graph)"
                    }.getOrElse { " (" + it.message + ")" }
                    say("result ${r.id} clip=${clip?.let { if (it.isFile) "${it.length()}B" else "missing" } ?: "none"} types=$types$why")
                }
            }
            "lora_node" -> loraNode(arg)
            "swap" -> swapOp(arg)
            "ultrafix" -> ultrafixOp(arg)
            "hires" -> hiresOp()
            "loras" -> listLoras()
            "latent_blend" -> latentBlend()
            "plugin_latent" -> pluginLatentGraph()
            // ⭐ The in-process NPU runner, on the phone, with nothing else
            // required: no backend process, no checkpoint, no 8.5 GB download.
            "npu_canary" -> npuCanary()
            // ⭐ The whole video recipe, headless. `--es arg "a dog running"`.
            "npu_video" -> npuVideo(arg)
            // ⭐⭐ What the video path is still missing, and fetching it.
            "video_models" -> videoModels()
            "video_install" -> videoInstall()
            // ⭐ Image to video: animate the newest saved picture.
            "npu_i2v" -> npuI2v(arg)
            // ⭐ Wan 2.2 video (`docs/VIDEO-GGML.md`): `--es arg "prompt|seed|seconds|480x832|loras|tag|picture|smooth"`,
            // every field optional. `wan_i2v` animates the newest saved picture.
            "wan_video" -> wanVideo(arg, i2v = false)
            // ⭐ Wan 2.2 14B (`npu.WanA14Node`) is image to video only since 1.6.240: `wan14_i2v`, same arg.
            "wan14_video" -> say("wan14_video: the 14B is image to video only now; run wan14_i2v", bad = true)
            "wan14_i2v" -> wanVideo(arg, i2v = true, type = com.abrah.nightmare.npu.WanA14Node.name)
            // ⭐ NSFW Wan 1.3B (`npu.WanNsfw13Node`), text to video only: `wan13_video`, same arg (no picture).
            "wan13_video" -> wanVideo(arg, i2v = false, type = com.abrah.nightmare.npu.WanNsfw13Node.name)
            // ⭐ MiniMax H3 (`npu.H3Node`), text to video with sound: `h3_video`, same arg (no picture).
            "h3_video" -> wanVideo(arg, i2v = false, type = com.abrah.nightmare.npu.H3Node.name)
            // ⭐ …and with a picture as its first frame: `h3_i2v`, the `wan_i2v` arg (a seventh part names the picture).
            "h3_i2v" -> wanVideo(arg, i2v = true, type = com.abrah.nightmare.npu.H3Node.name)
            // ⭐ …and with the picture as a REFERENCE (H3 Reference, Ref2VA, GitHub #82): `h3_ref`, the `h3_i2v` arg.
            "h3_ref" -> wanVideo(arg, i2v = true, type = com.abrah.nightmare.npu.H3Node.name, asReference = true)
            // ⚠ The one-model A/B: text-only and first-frame clips on the Ref2VA weights (no reference wired).
            // ⭐ The prompt-form A/B (`docs/HEXANIMA-H3.md` §9 a2): `six|seed|seconds|WxH` renders [VideoPrompts.H3], our
            // six sections; `t2va|…` the same scene in MiniMax's three official fields ([VideoPrompts.H3_T2VA]).
            "h3_prompt_ab" -> {
                val f = arg.orEmpty().split('|')
                val p = if (f.firstOrNull() == "t2va") com.abrah.nightmare.npu.VideoPrompts.H3_T2VA else com.abrah.nightmare.npu.VideoPrompts.H3
                wanVideo(listOf(p).plus(f.drop(1)).joinToString("|"), i2v = false, type = com.abrah.nightmare.npu.H3Node.name)
            }
            "h3_video_refw", "h3_i2v_refw", "h3_video_refw_nolora" -> try {
                com.abrah.nightmare.npu.H3Node.probeRefWeights = true
                com.abrah.nightmare.npu.H3Node.probeNoOwnLora = op == "h3_video_refw_nolora"
                wanVideo(arg, i2v = op == "h3_i2v_refw", type = com.abrah.nightmare.npu.H3Node.name)
            } finally {
                com.abrah.nightmare.npu.H3Node.probeRefWeights = false
                com.abrah.nightmare.npu.H3Node.probeNoOwnLora = false
            }
            "wan_i2v" -> wanVideo(arg, i2v = true)
            // ⭐ GitHub #23's chaining: clip A's `last_frame` is clip B's first frame. `--es arg "WxH|seconds"`.
            "wan_chain" -> wanChain(arg)
            // ⭐ Motion transfer (Wan 2.2 Fun Control): the newest saved picture as the reference, a video
            // path as the driving clip. `--es arg "video path|pose|depth|as_is|WxH|seconds|seed"`.
            "wan_motion" -> wanMotion(arg)
            "inpaint" -> inpaint(arg)
            "t2i" -> t2i(arg)
            "bench" -> bench()
            // ⚠ Never beside a render of the person's own, nor theirs beside it. ⚠ [picture] false: "a picture is rendering" would refuse
            // the prompt model the memory of the checkpoint still loaded from the case before.
            "bench_swap" -> if (!RunLock.tryAcquire("bench_swap", picture = false)) say("bench_swap: ${RunLock.heldBy} is rendering", bad = true)
                else try { benchSwap() } finally { RunLock.release("bench_swap") }
            // ⭐ GitHub #149: one timed picture edit through the flow a person opens: `bench/edit_job.txt`, a line each: the
            // tag, the seed, the size, the strength, the photo's path, a reference's path or `-`, then the prompt.
            "edit_bench" -> editBench()
            "engine_sideload" -> engineSideload(arg)
            // ⭐ GitHub #104, HexAnima's v69 route ([HexAnima]): `--es arg force_on|force_off|status|sideload[:file.zip]`.
            // force_on takes the route on a chip HexAnima does not list (the S25 runs its v73+ drain skel).
            "hexanima" -> hexAnimaOp(arg)
            // ⭐ The GPU route ([DitGpu]) on or off as Settings does it: `--es arg on|off`.
            "dit_gpu" -> ditGpu(arg)
            // ⭐ Run on, headless: `run_on <id>:<auto|npu|gpu|cpu>` sets it, `run_on <id>` reads it ([DitRoute]).
            "run_on" -> runOn(arg)
            // ⭐ The decoder, headless: `decoder <id>:<auto|full>` sets it, `decoder <id>` reads it ([DitDecoder]).
            "decoder" -> decoder(arg)
            // ⭐ Prompt translation, timed (`docs/TRANSLATE.md`). `--es arg "ru|красная шляпа, 8k"`;
            // no arg runs a fixed Russian and Chinese set.
            "translate" -> translateProbe(arg)
            // ⭐ The models folder (`ModelStorage`), headless. `--es arg "download|models/qteamix,models/translate"`
            // switches the place and moves ONLY those items; `app|…` moves them back.
            "models_place" -> modelsPlaceProbe(arg)
            "dit_edit" -> ditEdit(arg)
            "dit_bench" -> ditBench(arg)
            // ⭐ TG-078: the next pictures end after this step, as the Finish now button does it; 0 = off.
            "finish_at" -> {
                FinishNow.harnessAt = arg?.trim()?.toIntOrNull() ?: 0
                say("finish_at ${FinishNow.harnessAt}")
            }
            "ckpt_get" -> checkpointGet(arg)
            // ⭐ TG-046: the picture forming on or off ([Prefs.ditLivePreview], the Settings switch), for a timed A/B.
            "live_preview" -> {
                if (arg == "on" || arg == "off") Prefs.setDitLivePreview(ctx, arg == "on")
                say("live_preview: ${if (Prefs.ditLivePreview) "on" else "off"}")
            }
            // ⭐ Tap to select, headless (docs/SEGMENTER.md §5).
            // `--es arg "0.5,0.5"` or `--es arg "0.5,0.5,/sdcard/Download/x.jpg"`.
            "segmenter_install" -> segmenterInstall()
            "pose_install" -> poseInstall()
            "interp_install" -> interpInstall()
            "wholebody_install" -> wholeBodyInstall()
            "snapref_install" -> snapRefInstall()
            "snapref_moss_install" -> mossSnapRefInstall()
            // ⭐ Remove background's BiRefNet, headless and timed: `cutout <file>[,<file>...]` writes `files/cutout/<name>_cut.png` and `_matte.png`.
            "cutout_install" -> cutoutInstall()
            "cutout" -> cutoutProbe(arg)
            "detailer_install" -> detailerInstall()
            // ⭐ The content filter, headless (`docs/ALPHA.md` §3): `filter on|off`, `filter_install`, and
            // `filter_score <file>[,<file>...]` (scores and ms per picture, the cost ALPHA asks to measure).
            "filter" -> {
                if (arg == "on" || arg == "off") Prefs.setContentFilter(ctx, arg == "on")
                say("filter: ${if (Prefs.contentFilter) "on" else "off"}, model ${if (ContentFilter.isInstalled(ctx)) "installed" else "missing"}")
            }
            "filter_install" -> filterInstall()
            "filter_score" -> filterScore(arg)
            // ⭐ The app's language with no tap ([AppLanguage], the card on Settings' first page): `language en` (or ru,
            // zh, ja, ko, phone) sets it as the card does. `language app:en` stores it WITHOUT writing the phone's App
            // languages page: the state of a phone that does not hand the per-app language to a restarted screen.
            // No arg only reports. ⚠ An open screen restarts once, in place; nothing is brought to the front.
            "language" -> languageOp(arg)
            // ⭐ Models / Settings, Free space, headless: `dup_clean` lists, `dup_clean go` replaces the copies with
            // references ([SharedFiles], by content: size, ends, SHA-256).
            "dup_clean" -> {
                val t0 = System.currentTimeMillis()
                val dups = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { SharedFiles.scanInstalled(ctx) }
                dups.forEach { d -> say("  ${d.copy.absolutePath} (${d.bytes shr 20} MB) = ${d.keep.absolutePath}") }
                say("dup_clean: scan ${(System.currentTimeMillis() - t0) / 1000} s")
                if (arg == "go" && RunLock.heldBy == null) {
                    say("dup_clean: freed ${kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { SharedFiles.apply(ModelCatalog.root(ctx), dups) } shr 20} MB")
                } else say("dup_clean: ${dups.size} copies, ${dups.sumOf { it.bytes } shr 20} MB. `--es arg go` replaces them with references")
            }
            "detail_run" -> detailRun(arg)
            "depth_install" -> depthInstall()
            "ip_install" -> ipInstall(arg)
            "depth_probe" -> depthProbe(arg)
            "cn_install" -> cnInstall(arg)
            "segment" -> segmentProbe(arg)
            // ⭐⭐ What does a human PARSER cost on this CPU? Measurement only.
            "parse_probe" -> parseProbe(arg)
            // ⭐ Florence-2 on the CPU, timed — feasibility only. `--es arg "base,caption,4"`.
            // ⭐ The prompt's describe button, headless and timed (docs/FLORENCE.md).
            // `--es arg "short"` / `"detailed|/sdcard/Download/x.jpg"`; no path = the newest saved picture.
            "describe_install" -> describeInstall(arg)
            "describe_vlm_exit" -> { com.abrah.nightmare.vlm.VisionDescriber.trim(); say("describe_vlm_exit: sent") }
            "describe" -> describeProbe(arg)
            // ⭐ The prompt enhancer, headless and timed (docs/FLORENCE.md §7): `--es arg "h3_text|a cat says hello"`;
            // the idea may be a file path (`@/data/local/tmp/idea.txt`) for text the shell would mangle.
            "enhance" -> enhanceProbe(arg)
            // ⭐ The Chat on the phone's model, timed as it really runs: `chat_probe <requests.json>|<MB that must be free>` ([agent.ChatProbe]).
            // ⚠ OpService only: HarnessEntry's run holds [RunLock], and `run_cancel`, which stops it, is not there. The model is unloaded at the end.
            "chat_probe" -> {
                val job = com.abrah.nightmare.agent.ChatProbe.job(arg)
                val asked = job?.let { runCatching { java.io.File(it.file).readText() }.getOrNull() }?.let(com.abrah.nightmare.agent.ChatProbe::requests)
                if (job == null || asked == null) say("chat_probe: give <requests.json>|<MB>, a list of chats that end with the person or a tool", bad = true)
                else com.abrah.nightmare.agent.ChatProbe.run(ctx, job, asked, { block -> lowestFreeDuring(block) }) { text, bad -> say(text, bad) }
            }
            // ⭐ The default prompt of the Enhance window, headless: `moss|<text>` or `moss|@<file>`; nothing after the | = the app's own.
            "enhance_rules" -> {
                val family = com.abrah.nightmare.vlm.PromptEnhance.Instructions.entries.firstOrNull { it.name.equals(arg.orEmpty().substringBefore('|').trim(), ignoreCase = true) }
                var text = arg.orEmpty().substringAfter('|', "").trim()
                if (text.startsWith("@")) text = runCatching { java.io.File(text.drop(1)).readText() }.getOrDefault("")
                if (family == null) say("enhance_rules: moss, h3, tags or prose, then |", bad = true)
                else {
                    if (text.isEmpty()) com.abrah.nightmare.vlm.PromptStore.setDefault(ctx, com.abrah.nightmare.vlm.PromptSlot(family.kind), null) else com.abrah.nightmare.vlm.PromptStore.type(ctx, com.abrah.nightmare.vlm.PromptSlot(family.kind), text)
                    say("enhance_rules ${family.name.lowercase()}: ${if (text.isEmpty()) "built-in" else "${text.length} characters of one's own"}")
                }
            }
            // ⭐ Music (ACE-Step 1.5): where its files go, the 3.7 GB download, and one song through the Music
            // flow, timed. `music` takes `--es arg "caption|seconds|seed|lyrics|device"`, every part optional; lyrics
            // may be `@name`, a file in the app's external files (text the shell would mangle); device `CPU` for the A/B.
            "music_where" -> musicWhere()
            "music_engine_sideload" -> musicEngineSideload(arg)
            "music_engine_start" -> musicEngineStart()
            "vlm_engine_before" -> textEngineBefore()
            "music_install" -> musicInstall()
            "music_install_xl" -> musicInstallXl()
            "music_install_yue" -> musicInstallYue()
            "music_install_flash" -> musicInstallFlash()
            "music_install_cover" -> musicInstallCover()
            "music" -> musicSong(arg)
            "music_import" -> musicImport(arg)
            else -> say("unknown intent op \"$op\"", bad = true)
        }
    }

    // ---- the NPU runner (docs/NEODRAGON.md) ------------------------------

    /**
     * ⭐⭐ Does this phone run a QNN context binary **in our own process**?
     *
     * ⚠⚠ This is the first milestone of the video port and it deliberately
     * proves the thing that could sink it, before anything is built on top: the
     * app already reaches the NPU through a separate PROCESS
     * (`libstable_diffusion_core.so`), and `../Neodragon` measured that an
     * executable exec'd out of an APK is denied the Hexagon fastrpc device.
     * In-process `dlopen` is the route that works — but "works in Neodragon's
     * app" is not "works in this one", and the difference is one `am` command.
     *
     * ⚠ It reports the SNR, not just pass/fail. A canary that loads and returns
     * garbage is the failure mode that matters (fp16 with no fp32 upcast in the
     * layer norm), and a bare "ok" would hide it.
     */
    /**
     * ⭐⭐ What this device has of the video path, in bytes rather than files.
     *
     * ⚠ A file count reads as nearly-done when the one absent graph is 1.5 GB
     * of a 8.5 GB set, which is the number a user actually waits on.
     */
    /**
     * ⭐⭐ **Image to video, driven for the first time.**
     *
     * ⚠⚠ The port has existed since the node was written and nothing in this
     * app had ever supplied it — `docs/NEODRAGON.md` §7, *"i2v is wired but
     * never run"*. A port whose only evidence is that it compiles is a port
     * that has not been tested.
     *
     * ⚠ It takes the newest picture in `Pictures/Nightmare`, so the fixture is
     * something this app made. `Video.bitmapToChw` centre-crops and scales, so
     * the photo's own size does not matter.
     *
     * ⚠⚠ It also exercises the CHEAPER path: with an image supplied, SSD1B
     * never runs and `clipl` / `ssd1bunet` / `ssd1bvaedec` (1.68 GB) are never
     * required to be present at all. A device missing exactly those three
     * should still be able to run this, which is the claim
     * [com.abrah.nightmare.npu.VideoSampleNode.FIRST_FRAME_ONLY] makes.
     */
    private suspend fun npuI2v(arg: String?) {
        val uri = newestSavedImage()
        if (uri == null) {
            say("i2v: nothing in Pictures/${ImageSaver.FOLDER} yet. Run `save_image` first",
                bad = true)
            return
        }
        say("i2v: animating $uri")
        // ⚠ The same recipe a person gets, not a hand-built variant — only the
        // photo is substituted, so this op tests what the Flows tab ships.
        val w0 = com.abrah.nightmare.canvas.imageToVideoWorkflow()
        val g = w0.graph.copy(
            nodes = w0.graph.nodes.map {
                when {
                    it.type == "core.image" -> it.copy(params = it.params + ("uri" to uri))
                    it.type == "core.prompt" && !arg.isNullOrBlank() ->
                        it.copy(params = it.params + ("prompt" to arg))
                    else -> it
                }
            }
        )
        // ⚠ `runWorkflow`, the same entry the canvas uses — it is what rolls
        // `seed = 0` BEFORE the cache key is computed, and a bare `Executor.run`
        // here would be served the first clip on every later run.
        val r = runWorkflow(
            com.abrah.nightmare.canvas.Workflow(g, emptyMap()),
            onNode = { n ->
                say("  ${n.id.padEnd(8)} ${n.outcome.name.lowercase().padEnd(7)} " +
                    "${n.ms} ms  ${n.detail}", bad = n.outcome == Outcome.FAILED)
            },
        )
        if (r.error != null) {
            say("i2v: refused. ${r.error}", bad = true)
            return
        }
        val clip = r.outputs["video"] as? com.abrah.nightmare.Value.Video
        if (clip == null) {
            say("i2v: the graph produced no clip", bad = true)
            return
        }
        say("i2v: ${clip.frames} frames ${clip.w}x${clip.h} from a still")
    }

    /**
     * ⭐⭐ The Inpaint recipe, headless: the newest picture in Pictures/Nightmare,
     * a blob painted off-centre, "Only masked" on, and — with `--es arg stitch` —
     * "Stitch to original" on.
     *
     * ⚠ It checks the two things a person would look at: the CUT is the render
     * size and is a crop rather than the whole frame, and the PASTE is the size
     * of the frame (or of the photo, stitched) rather than a 512 thumbnail. The
     * three pictures are written to `files/inpaint/` so they can be pulled and
     * LOOKED at, which is the only check of a seam there is.
     */
    /** ⚠ Harness only: the built-but-held node types ([SdSampler.HELD]) join [nodeTypes] while a `fibo:` A/B runs (GitHub #179). */
    @Volatile
    private var withHeld = false

    private suspend fun inpaint(arg: String?) {
        // ⭐ `fibo:<leg>` names the model too: the selection and the registry stay as they are.
        withHeld = arg.orEmpty().contains("fibo:")
        try { inpaintRun(arg) } finally { withHeld = false }
    }

    private suspend fun inpaintRun(arg: String?) {
        // ⚠ A photo pushed to `files/inpaint/source.jpg` wins: scoped storage
        // shows this app only the gallery pictures IT saved, and those are all
        // renders at the model's size — too small for "Only masked" to crop.
        val pushed = java.io.File(ctx.getExternalFilesDir(null), "inpaint/source.jpg")
        // ⚠ A plain PATH, not `file://`: `image.load` reads anything that is not
        // `content://` as a file name.
        val uri = if (pushed.canRead()) pushed.absolutePath else newestSavedImage()
        if (uri == null) {
            say("inpaint: nothing in Pictures/${ImageSaver.FOLDER} yet. Run `save_image` first", bad = true)
            return
        }
        // ⭐ `--es arg` is `;`-separated tokens (one token alone is the old form): `stitch`; `d0.95` the denoise;
        // `fibo:grey|plain|redraw` how a Fibo inpaint reaches the engine ([SdSampler.FIBO_MASK], GitHub #179);
        // `dump` writes the engine's input and its patch before the paste ([SdSampler.DUMP_PATCH]); `p:<prompt>`;
        // `seed:<n>`; `stroke:x1,y1,x2,y2,r` (fractions of the photo; r of its width) in place of the blob.
        val tokens = arg.orEmpty().split(';').map { it.trim() }.filter { it.isNotEmpty() }
        fun opt(key: String) = tokens.firstOrNull { it.startsWith("$key:") }?.removePrefix("$key:")
        val stitch = "stitch" in tokens
        // ⭐ `d0.95` overrides the recipe's denoise. Added 2026-09-20:
        // the recipe's 0.65 is tuned for SD 1.5, and on Klein a masked redraw
        // binds the base as a clean reference AS WELL AS the init latent, so
        // at 0.65 over four distilled steps the reference wins and the masked
        // area comes back almost unchanged (measured: 1 strongly-changed
        // pixel). This is the knob that says whether that is the cause.
        val denoiseArg = tokens.firstOrNull { it.startsWith("d") && it.drop(1).toDoubleOrNull() != null }?.drop(1)?.toDouble()
        val stroke = opt("stroke")?.split(',')?.mapNotNull { it.toFloatOrNull() }?.takeIf { it.size == 5 }
        // A small blob up and to the left: small enough that "Only masked" must crop.
        val mask = MaskState(
            ops = listOf(
                if (stroke != null) MaskOp.Stroke(MaskStrokeData(listOf(stroke[0] to stroke[1], stroke[2] to stroke[3]), stroke[4]))
                else MaskOp.Stroke(MaskStrokeData(listOf(0.30f to 0.35f, 0.38f to 0.40f), 0.04f)),
            ),
        )
        val extra = listOfNotNull(
            opt("fibo")?.let { SdSampler.FIBO_MASK to it },
            ("dump" in tokens).takeIf { it }?.let { SdSampler.DUMP_PATCH to "true" },
        ).toMap()
        val w0 = com.abrah.nightmare.canvas.inpaintWorkflow()
        val types = nodeTypes()
        val g = w0.graph.copy(
                nodes = w0.graph.nodes.map {
                    when (it.type) {
                        "core.image" -> it.copy(params = it.params + ("uri" to uri))
                        "core.prompt" -> opt("p")?.let { text -> it.copy(params = it.params + ("prompt" to text)) } ?: it
                        // ⚠⚠ The mask, the paste and the framing are all params
                        // on the SAMPLER now (docs/ARCHITECTURE.md §5.7). Left
                        // pointed at `image.mask` this op silently rendered a
                        // plain img2img and called it an inpaint — the mask
                        // never reached anything.
                        in com.abrah.nightmare.IMAGE_SAMPLER_TYPES -> it.copy(
                            type = if (withHeld) SdSampler.FIBO2_INPAINT.name else it.type,
                            // ⚠ Fibo keeps the recipe's width and height: without them the context key came out null and the
                            // launch fell back to the SELECTED model ("no model installed", #179, 2026-12-22).
                            params = (
                                if (withHeld) it.params.filterKeys { k -> k == "width" || k == "height" } +
                                    mapOf("model" to "fibo2_edit_turbo", "denoise" to "1.0")
                                else it.params
                                ) + mapOf(
                                MaskNode.OPS to mask.encode(),
                                PasteNode.STITCH to stitch.toString(),
                                "seed" to (opt("seed") ?: "4242"),
                            ) + extra + (denoiseArg?.let { d -> mapOf("denoise" to d.toString()) } ?: emptyMap()) + (
                                // ⚠ Stitching is only a test when the frame is
                                // SMALLER than the photo — a whole-photo frame
                                // maps 1:1 and a wrong parent rect would still
                                // land in the right place.
                                if (!stitch) emptyMap()
                                else mapOf(
                                    "fit_x" to "0.25", "fit_y" to "0.2",
                                    "fit_w" to "0.5", "fit_h" to "0.6",
                                )
                            )
                        )
                        else -> it
                    }
                }
            )
        val key = contextKeyModels(g, types).singleOrNull()?.let { m ->
            contextKeyResolutions(g, types).singleOrNull()?.let { res ->
                ContextKey(ModelCatalog.backendTypeOf(m), m, res.width, res.height)
            }
        }
        if (!ensureBackend(key)) {
            say("inpaint: no backend", bad = true)
            return
        }
        val r = runWorkflow(
            com.abrah.nightmare.canvas.Workflow(g, emptyMap()),
            onNode = { n ->
                say("  ${n.id.padEnd(8)} ${n.outcome.name.lowercase().padEnd(7)} ${n.ms} ms  ${n.detail}",
                    bad = n.outcome == Outcome.FAILED)
            },
        )
        if (r.error != null) {
            say("inpaint: refused. ${r.error}", bad = true)
            return
        }
        val dir = java.io.File(ctx.getExternalFilesDir(null), "inpaint").apply { mkdirs() }
        fun dump(id: String, v: Value?) {
            val img = v as? Value.Image ?: return say("  $id: no image", bad = true)
            val png = images.png(img.id) ?: return say("  $id: evicted", bad = true)
            java.io.File(dir, "$id.png").writeBytes(png)
            say("  $id: ${img.w}x${img.h}  region=${img.region}")
        }
        // ⚠⚠ EVERY image output, by its own node id. This dumped a hardcoded
        // `"sample"` — the id the sampler had before the recipe renamed it to
        // `"inpaint"` — so it warned "sample: no image" and wrote NOTHING,
        // while the op still reported the render as fine. The one op whose job
        // is the seam check had not produced a picture to check since the
        // rename (found 2026-09-20, wiring DiT inpaint). Driving it off the
        // real outputs is what stops the next rename doing the same.
        val images = r.outputs.filterValues { it is Value.Image }
        if (images.isEmpty()) say("  no image output at all", bad = true)
        for ((id, v) in images) dump(id, v)
        say("inpaint: stitch=$stitch. Pictures in ${dir.absolutePath}")
    }

    /**
     * ⭐ Text-to-image on the SELECTED model, over a fixed prompt set at fixed
     * seeds, each picture saved — so two checkpoints can be compared picture
     * for picture (`model_use` one, `t2i`, `model_use` the other, `t2i`).
     *
     * ⚠ The prompt AND the negative are set here rather than taken from the
     * model: a comparison where each side used its own starter negative would
     * be measuring the negatives. Written 2026-09-19 to gate the 9-channel
     * inpaint checkpoint's txt2img against its base before offering it.
     */
    /**
     * ⭐⭐ FLUX.2 Klein's three image paths, against ONE base picture, so
     * their outputs can be compared side by side.
     *
     * Upstream's rule (`PipelineDit::generate`) is not three code paths but
     * two booleans over one:
     *
     *   img2img, denoise < 1  -> base is a clean REFERENCE *and* the init
     *                            latent. What this app already shipped, now
     *                            with the reference keeping it on-model.
     *   img2img, denoise = 1  -> base is reference-ONLY and the full distilled
     *                            schedule runs. This is "image edit".
     *   + reference_images[]  -> extra clean references, any aspect ratio.
     *
     * ⚠⚠ The third crashed LocalDream 3.0.0-alpha.2 on this phone
     * (2026-09-20). It is driven ONLY from here, never from the canvas, so
     * that we learn whether the fault is upstream's caller or the engine
     * itself without shipping a control that leads anyone into it.
     *
     * `--es arg refs` turns the reference leg on; without it only the two
     * safe legs run. Pictures land beside the base in files/dit_edit/.
     */
    /**
     * ⭐⭐⭐ **Does a LoRA actually reach the weights?** — the go/no-go for
     * `docs/ROADMAP.md` §2f, and the first thing to run on an ABI 4 engine.
     *
     * Renders ONE fixed neutral prompt at one seed, twice: without the LoRA and
     * with it. Three things then have to agree, and any one of them alone can
     * lie:
     *
     *  1. the engine says how many tensors bound — grep the backend log for
     *     "LoRA tensors have been applied" or "skipped";
     *  2. the two pictures DIFFER. Same seed, same prompt, same steps, so a
     *     byte-identical pair means nothing was applied however cheerful the
     *     log was;
     *  3. …and the second one still decodes to a picture rather than noise,
     *     which is what a botched fp8 merge looks like (`docs/ROADMAP.md` §2e).
     *
     * ⚠ The prompt is deliberately dull and has nothing to do with whatever
     * the LoRA was trained on. This measures whether ΔW reached the tensors,
     * not what the adapter draws.
     *
     * ⚠⚠ `--es arg <path>`, with an optional strength after an `@`:
     * `--es arg /sdcard/Download/foo.safetensors@0.8`. One string extra is all
     * the dispatcher hands an op, so the multiplier rides on the path.
     */
    /** ⭐ What is in [BackendProcess.lorasDir] — the only place the engine can load one from. */
    private fun listLoras() {
        val dir = BackendProcess.lorasDir(ctx)
        val files = dir.listFiles { f ->
            f.isFile && f.extension.equals("safetensors", ignoreCase = true)
        }.orEmpty().sortedBy { it.name.lowercase() }
        say("loras in ${dir.absolutePath}")
        if (files.isEmpty()) {
            say("  none. An adapter left in Download/ cannot be read by the backend", bad = true)
            return
        }
        for (f in files) say("  ${f.name.padEnd(44)} ${f.length() shr 20} MB")
    }

    private suspend fun ditLora(arg: String?) {
        val spec = ModelCatalog.byId(SelectedModel.id)
        if (spec?.isDit != true) {
            return say("dit_lora needs a DiT model selected; ${SelectedModel.id} is not one", bad = true)
        }
        if (arg.isNullOrBlank()) {
            return say("dit_lora needs --es arg <path to a .safetensors>[@strength][#steps,cfg]", bad = true)
        }
        // ⭐ `#steps,cfg` renders both legs at those instead of the model's own (a turbo LoRA wants few steps, cfg 1).
        val knobs = arg.substringAfterLast('#', "").split(',').takeIf { arg.contains('#') }
        val stepsOver = knobs?.getOrNull(0)?.trim()?.toIntOrNull()
        val cfgOver = knobs?.getOrNull(1)?.trim()?.toDoubleOrNull()
        val arg = if (arg.contains('#')) arg.substringBeforeLast('#') else arg
        // ⚠ rsplit: a path may contain an `@`, a strength never does.
        val at = arg.lastIndexOf('@')
        val mult = if (at > 0) arg.substring(at + 1).toDoubleOrNull() ?: 1.0 else 1.0
        val path = if (at > 0 && arg.substring(at + 1).toDoubleOrNull() != null) arg.substring(0, at) else arg
        val lora = java.io.File(path)
        if (!lora.isFile) return say("dit_lora: no such file $path", bad = true)
        say("lora: ${lora.name} (${lora.length() shr 20} MB) at x$mult")

        val res = SelectedModel.res
        if (!ensureBackend(ContextKey(ModelCatalog.backendTypeOf(spec.id), spec.id, res.width, res.height))) {
            return say("dit_lora: no backend", bad = true)
        }
        val dir = java.io.File(ctx.getExternalFilesDir(null), "dit_lora").apply { mkdirs() }
        // ⚠ Neutral on purpose — see the note above.
        val prompt = loraProbePrompt(spec)
        val negative = "worst quality, low quality, blurry, lowres, watermark, text"

        suspend fun leg(label: String, withLora: Boolean): ByteArray? {
            val t0 = System.currentTimeMillis()
            val r = Ops.generate(
                prompt = prompt, negative = negative, steps = stepsOver ?: loraProbeSteps(spec),
                cfg = cfgOver ?: loraProbeCfg(spec), seed = 12345,
                width = res.width, height = res.height, imagePng = null, denoise = 1.0,
                loras = if (withLora) listOf(lora.absolutePath to mult) else emptyList(),
            )
            return when (r) {
                is Ops.Result.Err -> {
                    say("  $label FAILED http ${r.code}. ${r.body.take(200)}", bad = true); null
                }
                is Ops.Result.Ok -> {
                    java.io.File(dir, "$label.png").writeBytes(r.value.png)
                    say("  $label ok ${System.currentTimeMillis() - t0} ms, ${r.value.png.size} bytes")
                    r.value.png
                }
            }
        }

        val plain = leg("without_lora", false) ?: return
        val withL = leg("with_lora", true) ?: return

        // ⚠⚠ The assertion that cannot be faked by a hopeful log line.
        val same = plain.contentEquals(withL)
        say(
            if (same) "dit_lora: IDENTICAL output. The adapter did NOT reach the weights"
            else "dit_lora: output CHANGED. The adapter reached the weights",
            bad = same,
        )
        say("pictures in ${dir.absolutePath}. Pull and LOOK, a changed picture can still be noise")
        drainBackendLog()
    }

    /**
     * ⚠ The LoRA ops' prompt: a house, no person. ⚠⚠ Anima leads with its rating tag
     * `safe`: without one it picks its own rating, and its bare default rendered NSFW
     * (2026-10-13). Its turbo also needs its own steps and cfg, not Klein's 4 at 1.0.
     */
    private fun loraProbePrompt(spec: ModelSpec): String =
        (if (spec.family == Family.ANIMA_DIT) "safe, " else "") +
            "a red brick house beside a lake, clear sky, photorealistic"

    /**
     * ⭐⭐ Runs Diagnose on [modelId]: a fresh backend per leg with that leg's environment
     * ([BackendProcess.diagnosticEnv]), one small render, a verdict. The control first: [BlankDiagnosis.SHIPPED] where
     * this chip decodes the model on the CPU, else [BlankDiagnosis.LEGS]`[0]`; then [BlankDiagnosis.legsAfter] picks
     * the rest by how it came out (none when it is clean: nothing to find). [onLeg] gets (index, total, leg) before
     * each leg, for a progress line. ⚠ The `finally` clears the environment and stops the backend, so the next Run
     * launches as shipped.
     */
    suspend fun diagnoseBlank(
        modelId: String,
        onLeg: (Int, Int, BlankDiagnosis.Leg) -> Unit = { _, _, _ -> },
        cancelled: () -> Boolean = { false },
        /** ⚠ Test only (the `dit_diagnose` op): a fault on every leg, under the leg's own setting. */
        inject: Map<String, String> = emptyMap(),
        /** ⚠ Test only: false runs every leg after a clean control. */
        stopWhenClean: Boolean = true,
    ): BlankDiagnosis.Run {
        val spec = ModelCatalog.byId(modelId)
        if (spec?.isDit != true) {
            say("diagnose needs a DiT model; $modelId is not one", bad = true)
            return BlankDiagnosis.Run(emptyList(), 0, BlankDiagnosis.SIZE)
        }
        val side = BlankDiagnosis.SIZE
        val shipped = spec.noHmxOn(DeviceProbe.caps())
        val key = ContextKey(ModelCatalog.backendTypeOf(spec.id), spec.id, ModelCatalog.DIT_RES.width, ModelCatalog.DIT_RES.height)
        val out = ArrayList<BlankDiagnosis.Outcome>()
        val int8 = spec.i8HmxOn(DeviceProbe.caps())
        val int8Decode = BackendProcess.int8Decode(spec, DeviceProbe.caps())
        val control = if (int8) BlankDiagnosis.SHIPPED_INT8 else if (shipped) BlankDiagnosis.SHIPPED else BlankDiagnosis.LEGS.first()
        // A guess until the control is in: what a grey picture would need.
        var total = 1 + BlankDiagnosis.legsAfter(BlankDiagnosis.Verdict.FLAT, shipped, int8Decode).size
        suspend fun leg(
            i: Int, leg: BlankDiagnosis.Leg, npu: Boolean,
            judge: (BlankDiagnosis.Outcome) -> BlankDiagnosis.Outcome = { it },
        ): BlankDiagnosis.Outcome {
            onLeg(i, total, leg)
            say("diagnose ${i + 1}/$total: ${leg.what}")
            // ⚠ The shipped launch (HMX off where [DeviceProbe.DIT_NO_HMX_SOCS]) is kept unless the NPU is under test.
            BackendProcess.diagnosing = npu
            BackendProcess.diagnosticEnv = inject + leg.env
            suspend fun once(): BlankDiagnosis.Outcome {
                stopBackend()
                val t0 = System.currentTimeMillis()
                return if (!ensureBackend(key)) {
                    BlankDiagnosis.Outcome(
                        leg, BlankDiagnosis.Verdict.FAILED, System.currentTimeMillis() - t0,
                        BackendProcess.failureReason() ?: "the backend would not start",
                    )
                } else when (val r = Ops.generate(
                    prompt = BlankDiagnosis.PROMPT, negative = "", steps = BlankDiagnosis.STEPS, cfg = spec.cfg,
                    seed = BlankDiagnosis.SEED, width = side, height = side, imagePng = null, denoise = 1.0,
                )) {
                    is Ops.Result.Ok -> {
                        val bmp = android.graphics.BitmapFactory.decodeByteArray(r.value.png, 0, r.value.png.size)
                        val px = IntArray(bmp.width * bmp.height).also { bmp.getPixels(it, 0, bmp.width, 0, 0, bmp.width, bmp.height) }
                        BlankDiagnosis.Outcome(
                            leg, BlankDiagnosis.verdictOf(px, bmp.width, bmp.height), System.currentTimeMillis() - t0,
                            BlankDiagnosis.describe(px, bmp.width, bmp.height),
                        ).also { bmp.recycle() }
                    }
                    is Ops.Result.Err -> {
                        val colour = BlankDiagnosis.flatColour(r.body)
                        if (colour != null) BlankDiagnosis.Outcome(leg, BlankDiagnosis.Verdict.FLAT, System.currentTimeMillis() - t0, colour)
                        else BlankDiagnosis.Outcome(
                            leg, BlankDiagnosis.Verdict.FAILED, System.currentTimeMillis() - t0,
                            explainOpFailure(r.code, r.body).take(200),
                        )
                    }
                }
            }
            // ⭐ A FAILED leg runs once more: on the S25 one leg of thirteen lost its backend at launch and the
            // same leg alone was clean three times (2026-10-17). A real fault fails twice and is reported.
            val outcome = once().let { first ->
                if (first.verdict != BlankDiagnosis.Verdict.FAILED) first
                else once().let { second -> second.copy(detail = second.detail + " (after a retry)") }
            }.let(judge)
            say("  ${outcome.verdict.name.lowercase()} in ${outcome.ms / 1000} s: ${outcome.detail.take(80)}")
            return outcome
        }
        // ⭐ Audit A04-3: in use and awake for the whole test, as a Run is ([runWorkflow]). Unmarked, the screen going
        // off released the backend under the leg in flight (it ran again, "after a retry") and the CPU could sleep.
        // ⚠ On IO and NonCancellable, for the reasons given there: `begin` can wait on a stop, and must not leak.
        beginUse()
        try {
            if (!cancelled()) {
                val first = leg(0, control, npu = !shipped)
                out += first
                // ⭐ Noise keeps the shipped launch for every leg: each leg is one change on what was shipped.
                val noise = first.verdict == BlankDiagnosis.Verdict.NOISE
                val rest = BlankDiagnosis.legsAfter(first.verdict, shipped, int8Decode).ifEmpty {
                    if (stopWhenClean) emptyList() else BlankDiagnosis.legsAfter(BlankDiagnosis.Verdict.FLAT, shipped, int8Decode)
                }
                total = 1 + rest.size
                // ⭐ The culprit legs are judged against the shipped picture ([BlankDiagnosis.against]).
                val culprit = shipped && first.verdict == BlankDiagnosis.Verdict.CLEAN
                for ((i, l) in rest.withIndex()) {
                    if (cancelled()) break
                    out += leg(i + 1, l, npu = !noise && !BlankDiagnosis.keepsShipped(l)) { if (culprit) BlankDiagnosis.against(first, it) else it }
                }
            }
        } finally {
            BackendProcess.diagnosticEnv = emptyMap()
            BackendProcess.diagnosing = false
            // ⚠ NonCancellable: a Cancel lands here as a cancellation, which would skip a plain suspend call.
            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { stopBackend() }
            RunWakeLock.end()
            BackendIdle.end()
        }
        return BlankDiagnosis.Run(out, total, side)
    }

    /**
     * ⭐⭐ Diagnose ONE picture's [workflow] ([BlankDiagnosis.pictureLegs]): once per [legs] entry a fresh backend with
     * that leg's environment, the node cache dropped (an unchanged graph would come back from it, not the NPU), and the
     * [terminal] node's picture compared with the first leg's. [onLeg] before each leg; [onPicture] gets each picture's
     * id, to keep; [onRow] everything so far after each leg, so a Cancel still has a report. ⚠ The `finally` clears the environment and stops the backend, so the next Run launches as shipped.
     */
    suspend fun diagnosePicture(
        workflow: com.abrah.nightmare.canvas.Workflow,
        terminal: String,
        legs: List<BlankDiagnosis.Leg>,
        types: Map<String, NodeType> = nodeTypes(),
        onLeg: (Int, Int, BlankDiagnosis.Leg) -> Unit = { _, _, _ -> },
        onPicture: (Int, BlankDiagnosis.Leg, String) -> Unit = { _, _, _ -> },
        onRow: (BlankDiagnosis.PictureRun) -> Unit = {},
    ): BlankDiagnosis.PictureRun {
        @Suppress("NAME_SHADOWING")
        val workflow = workflow.copy(graph = withSeedsRolled(workflow.graph, types))
        val rows = ArrayList<BlankDiagnosis.PictureRow>()
        var times = emptyList<String>()
        fun soFar() = BlankDiagnosis.PictureRun(rows.toList(), times)
        var control: IntArray? = null
        // ⭐ Audit A04-3: held across the legs too, for the launch gap between two of them.
        beginUse()
        try {
            for ((i, leg) in legs.withIndex()) {
                onLeg(i, legs.size, leg)
                say("diagnose picture ${i + 1}/${legs.size}: ${leg.what}")
                BackendProcess.diagnosticEnv = leg.env
                stopBackend()
                dropNodeCache()
                val t0 = System.currentTimeMillis()
                val run = if (ensureBackendFor(workflow.graph, types)) runWorkflow(workflow) else null
                val ms = System.currentTimeMillis() - t0
                // ⚠ A Cancel ends the render with an error first: that leg is not a result, and no next one may start.
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                if (i == 0) {
                    val ops = BackendProcess.opTotals
                    // The picture can be here before the log's last lines are read. ⚠ Bounded: a failed render has no decode.
                    if (run?.error == null) kotlinx.coroutines.withTimeoutOrNull(1_000) { while (!ops.done) kotlinx.coroutines.delay(20) }
                    times = ops.lines()
                }
                val img = run?.outputs?.get(terminal)?.previewImage()
                val bmp = img?.let { images.get(it.id) }
                if (img == null || bmp == null) {
                    val why = run?.error ?: BackendProcess.failureReason() ?: "the backend would not start"
                    say("  failed in ${ms / 1000} s: ${why.take(120)}", bad = true)
                    rows += BlankDiagnosis.PictureRow(i + 1, leg.what, ms, null, why)
                    onRow(soFar())
                    continue
                }
                onPicture(i, leg, img.id)
                val px = IntArray(bmp.width * bmp.height).also { bmp.getPixels(it, 0, bmp.width, 0, 0, bmp.width, bmp.height) }
                val diff = if (i == 0) null else control?.let { BlankDiagnosis.meanDiff(it, px) ?: -1.0 }
                // ⚠ Only the shipped leg is the control: when it failed, no other leg stands in for it.
                if (i == 0) control = px
                say("  ${ms / 1000} s" + (diff?.let { ", %.2f from shipped".format(java.util.Locale.ROOT, it) } ?: ""))
                rows += BlankDiagnosis.PictureRow(i + 1, leg.what, ms, diff, null)
                onRow(soFar())
            }
        } finally {
            BackendProcess.diagnosticEnv = emptyMap()
            // ⚠ NonCancellable: a Cancel lands here as a cancellation, which would skip a plain suspend call.
            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { stopBackend() }
            RunWakeLock.end()
            BackendIdle.end()
        }
        return soFar()
    }

    /** ⭐ The `diagnose_picture` op: [diagnosePicture] on a kept result, pinned to its seed, pictures to a folder. */
    private suspend fun diagnosePictureOp(arg: String?) {
        // ⭐ `new[,steps[,how]]`, how = speed, quick, full, or a number (Full, cancelled after that many legs as the dialog's Cancel does): a fresh Text to image flow on the selected model and size (`model_use`, `res_use`), seed 42 and
        // a neutral prompt, diagnosed with nothing kept: the leg loop on a picture small enough to test with.
        if (arg?.startsWith("new") == true) {
            val steps = arg.split(',').getOrNull(1)?.trim()?.toIntOrNull()
            val stopAt = arg.split(',').getOrNull(2)?.trim()?.toIntOrNull()
            val spec = SelectedModel.spec
            if (!spec.isDit) { say("diagnose_picture new: select a DiT model first", bad = true); return }
            val wf0 = com.abrah.nightmare.canvas.defaultWorkflow()
            val g = wf0.graph.withParams("generate", mapOf("seed" to "42") + (steps?.let { mapOf("steps" to it.toString()) } ?: emptyMap()))
                .withParams("prompt", mapOf("prompt" to (if (spec.family == Family.ANIMA_DIT) "safe, " else "") + "a red fox in snow, daylight", "negative" to ""))
            val depth = BlankDiagnosis.Depth.entries.firstOrNull { it.name.equals(arg.split(',').getOrNull(2)?.trim(), ignoreCase = true) }
            val legs = BlankDiagnosis.pictureRun(depth ?: BlankDiagnosis.Depth.FULL, spec, DeviceProbe.caps(), HexFallback.noFusion(ctx))
            val dir = java.io.File(ctx.filesDir, "diagnose_picture").apply { deleteRecursively(); mkdirs() }
            var soFar = BlankDiagnosis.PictureRun(emptyList(), emptyList())
            try {
                diagnosePicture(
                    wf0.copy(graph = g), "output", legs,
                    onLeg = { i, _, _ -> if (i == stopAt) throw kotlinx.coroutines.CancellationException("stopped after $i legs") },
                    onPicture = { i, _, id ->
                        images.get(id)?.let { b -> java.io.File(dir, "%02d.png".format(i + 1)).outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) } }
                    },
                    onRow = { soFar = it },
                )
            } catch (e: kotlinx.coroutines.CancellationException) {
                // ⚠ Only our own stop: the op's real cancellation goes on.
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
            }
            soFar.report(spec.label, "new flow, ${SelectedModel.res.width}x${SelectedModel.res.height}, seed 42", legs.size).lines().forEach { say(it) }
            say("pictures in ${dir.absolutePath}")
            return
        }
        val store = com.abrah.nightmare.canvas.ResultsStore(java.io.File(ctx.filesDir, "results"))
        // ⚠ No id: the newest kept DiT picture.
        val r = store.all().firstOrNull { it.id == arg } ?: store.all().firstOrNull { k ->
            k.videoPath == null && store.flow(k.id)?.workflow?.graph?.nodes.orEmpty()
                .any { n -> isSampler(n.type) && ModelCatalog.byId(n.params["model"].orEmpty())?.isDit == true }
        }
        val flow = r?.let { store.flow(it.id)?.workflow }
        if (r == null || flow == null) { say("diagnose_picture: no kept result ${arg.orEmpty()}", bad = true); return }
        val types = nodeTypes()
        val seed = r.seed?.takeIf { it.isNotBlank() && it != "0" }
        val graph = flow.graph.nodes.filter { isSampler(it.type) && it.params["seed"].let { s -> s.isNullOrBlank() || s == "0" } }
            .fold(flow.graph) { g, n -> if (seed == null) g else g.withParams(n.id, mapOf("seed" to seed)) }
        val terminal = terminalImageNodes(graph, types).singleOrNull()
        val spec = graph.nodes.firstNotNullOfOrNull { n -> n.params["model"]?.takeIf { isSampler(n.type) }?.let { ModelCatalog.byId(it) } }
        if (terminal == null || spec?.isDit != true) { say("diagnose_picture: ${r.id} is not one DiT picture", bad = true); return }
        val legs = BlankDiagnosis.pictureRun(BlankDiagnosis.Depth.FULL, spec, DeviceProbe.caps(), HexFallback.noFusion(ctx))
        val dir = java.io.File(ctx.filesDir, "diagnose_picture").apply { deleteRecursively(); mkdirs() }
        val done = diagnosePicture(flow.copy(graph = graph), terminal, legs, types, onPicture = { i, _, id ->
            images.get(id)?.let { b -> java.io.File(dir, "%02d.png".format(i + 1)).outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) } }
        })
        done.report(spec.label, "result ${r.id}, seed ${seed ?: "as kept"}", legs.size).lines().forEach { say(it) }
        say("pictures in ${dir.absolutePath}")
    }

    private fun loraProbeSteps(spec: ModelSpec): Int = if (spec.family == Family.ANIMA_DIT) spec.steps else 4

    private fun loraProbeCfg(spec: ModelSpec): Double = if (spec.family == Family.ANIMA_DIT) spec.cfg else 1.0

    /**
     * ⭐⭐⭐ **The `loras` NODE PARAM, end to end through the executor.**
     *
     * ⚠⚠⚠ [ditLora] proves the TRANSPORT and nothing above it: it calls
     * [Ops.generate] directly with a path it built itself, which is the one
     * link in the chain that was never in doubt. Everything a user actually
     * touches sits above that call — the picker writes a string, the param
     * stores it, [SdSampler.parseLoras] resolves it against `_loras`, and
     * [SdSampler.run] passes the result down. That half had unit tests and no
     * device run, which is exactly the gap `CLAUDE.md` keeps naming: green
     * across the suite and never once executed on the phone.
     *
     * So this op takes a NAME, puts it in a node's param, and runs a real
     * three-node graph through [runWorkflow] twice.
     *
     * ⚠ Neutral prompt, fixed seed, and the verdict is a BYTE comparison —
     * never the adapter's own subject matter.
     */
    private suspend fun loraNode(arg: String?) {
        val spec = ModelCatalog.byId(SelectedModel.id)
        if (spec?.isDit != true) {
            return say("lora_node needs a DiT model selected; ${SelectedModel.id} is not one", bad = true)
        }
        val name = arg?.trim().orEmpty()
        if (name.isEmpty()) {
            return say("lora_node needs --es arg <name.safetensors[@strength]> from _loras, or none", bad = true)
        }
        // ⚠ Parsed by the SAME tokeniser the picker writes with, so this op
        // cannot pass a string the UI could not have produced.
        // ⭐ `none`: the same graph twice without one, what a second Run of a prompt costs a person ([Residency]).
        val entries = if (name == "none") emptyList() else com.abrah.nightmare.LoraSpec.parse(name)
        val dir = BackendProcess.lorasDir(ctx)
        for (e in entries) {
            val f = java.io.File(dir, e.name)
            say("  ${e.name} x${com.abrah.nightmare.LoraSpec.number(e.strength)} " +
                if (f.isFile) "(${f.length() shr 20} MB)" else ". NOT INSTALLED")
        }
        val res = SelectedModel.res
        // ⚠⚠ The backend, FIRST. [runWorkflow] relaunches for a key it does
        // not hold, but it cannot start one from nothing — the first leg came
        // back `GET /handles unreachable — backend down, nothing can run`. Same
        // line [ditLora] has, and leaving it out is the whole reason this op
        // exists: the path above [Ops.generate] is where the untested parts are.
        // ⚠⚠ The model's NATIVE size, not [SelectedModel.res]. A DiT context
        // key uses `native` because size is a REQUEST field there — one process
        // serves every size ([backendContextKey]) — so launching at the picked
        // resolution guarantees the executor immediately tears it down and
        // relaunches: `serving …/512x512 but this graph needs …/1024x1024`,
        // measured 2026-09-21, 2.3–5 s wasted on every run of this op.
        val key = ContextKey(
            ModelCatalog.backendTypeOf(spec.id), spec.id,
            spec.native?.width ?: res.width, spec.native?.height ?: res.height,
        )
        val out = java.io.File(ctx.getExternalFilesDir(null), "lora_node").apply { mkdirs() }

        suspend fun leg(label: String, loras: String): ByteArray? {
            // ⚠⚠⚠ **Per LEG, not once for both.** [runWorkflow] ends in
            // `releaseBackendIfTooBig`, and a checkpoint over the RAM gate
            // (`docs/DEVICES.md` §6) is deliberately dropped after every render
            // — Z-Image is 8.2 GB on an 11 GB phone. Ensuring once outside the
            // legs made the second one report `GET /handles unreachable —
            // backend down`, which reads exactly like a product bug and is not
            // one: every Run path in [HarnessViewModel] calls `ensureBackendFor`
            // itself for this reason. The op was the broken check.
            if (!ensureBackend(key)) {
                say("  $label: no backend", bad = true); return null
            }
            val sampler = Node(
                "generate",
                SdSampler.typeFor(spec.family, inpaint = false),
                params = mapOf(
                    "model" to spec.id,
                    "width" to res.width.toString(),
                    "height" to res.height.toString(),
                    "steps" to loraProbeSteps(spec).toString(),
                    "cfg" to loraProbeCfg(spec).toString(),
                    "seed" to "12345",
                    com.abrah.nightmare.SdSampler.LORAS to loras,
                ),
                inputs = mapOf("prompt" to com.abrah.nightmare.Source("prompt", "prompt")),
            )
            val wf = com.abrah.nightmare.canvas.Workflow(
                Graph(
                    listOf(
                        Node(
                            "prompt", "core.prompt",
                            params = mapOf(
                                "prompt" to loraProbePrompt(spec),
                                "negative" to "worst quality, low quality, blurry, lowres, watermark, text",
                            ),
                        ),
                        sampler,
                        Node("output", "core.output", inputs = mapOf("media" to com.abrah.nightmare.Source("generate", "image"))),
                    )
                ),
                positions = emptyMap(),
            )
            val t0 = System.currentTimeMillis()
            val r = runWorkflow(wf, onNode = { n ->
                say("    ${n.id.padEnd(9)} ${n.outcome.name.lowercase().padEnd(7)} ${n.ms} ms  ${n.detail}",
                    bad = n.outcome == Outcome.FAILED)
            })
            if (r.error != null) {
                // ⭐⭐ A REFUSAL is a pass for the missing-file leg and a failure
                // for the others, so it is printed rather than swallowed.
                say("  $label refused. ${r.error}", bad = true)
                return null
            }
            val img = r.outputs["output"] as? Value.Image
                ?: (r.outputs["generate"] as? Value.Image)
            if (img == null) {
                say("  $label produced no image", bad = true); return null
            }
            // ⚠ `png`, not `get` — `get` hands back a Bitmap, and the verdict
            // below is a byte comparison.
            val png = images.png(img.id)
            if (png == null) {
                say("  $label image ${img.id} is not in the store", bad = true); return null
            }
            java.io.File(out, "$label.png").writeBytes(png)
            say("  $label ok ${System.currentTimeMillis() - t0} ms, ${png.size} bytes")
            return png
        }

        val plain = leg("without_lora", "") ?: return
        if (name == "none") {
            dropNodeCache()  // rendered again, not read from a cache
            val second = leg("without_lora_again", "") ?: return
            say("lora_node: a second run is ${if (plain.contentEquals(second)) "identical" else "DIFFERENT"}", bad = !plain.contentEquals(second))
            return drainBackendLog()
        }
        val withL = leg("with_lora", name) ?: return
        val same = plain.contentEquals(withL)
        say(
            if (same) "lora_node: IDENTICAL output. The param did NOT reach the engine"
            else "lora_node: output CHANGED. The param reached the engine",
            bad = same,
        )
        // ⭐ And off again, in the same session: with INT8 the weights are converted in place (engine `dit/166`), so a LoRA
        // must leave them as they were.
        dropNodeCache()
        val again = leg("without_lora_again", "") ?: return
        say("lora_node: without it again is ${if (plain.contentEquals(again)) "identical" else "DIFFERENT from the first"}", bad = !plain.contentEquals(again))
        say("pictures in ${out.absolutePath}")
        drainBackendLog()
    }

    /**
     * ⭐ UltraFix through `/generate` (`UltraFix.kt`): `--es arg "model=<id>;src=/abs.png;size=1024"`.
     * The picture is stretched to size² and repaired in tiles of the family's graph size;
     * writes `files/ultrafix/{in,out}.png` and the time. ⚠ size must be ≥ the tile.
     */
    private suspend fun ultrafixOp(arg: String?) {
        val kv = arg.orEmpty().split(';').mapNotNull { part ->
            part.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0].trim() to it[1].trim() }
        }.toMap()
        val spec = kv["model"]?.let { ModelCatalog.byId(it) } ?: return say("ultrafix: model=<id> needed", bad = true)
        val tile = UltraFix.tileFor(spec.family) ?: return say("ultrafix: ${spec.family} has no UltraFix", bad = true)
        val size = kv["size"]?.toIntOrNull() ?: (tile * 2)
        val src = kv["src"]?.let { android.graphics.BitmapFactory.decodeFile(it) } ?: return say("ultrafix: src=<png> needed", bad = true)
        say("ultrafix: ${spec.id} at ${spec.dir(ctx).absolutePath}; ${size}x$size, tile $tile")
        val res = spec.native ?: ModelCatalog.SD15_NPU_RES
        if (!ensureBackend(ContextKey(ModelCatalog.backendTypeOf(spec.id), spec.id, res.width, res.height))) {
            return say("ultrafix: no backend", bad = true)
        }
        val big = android.graphics.Bitmap.createScaledBitmap(src, size, size, true)
        val out = java.io.File(ctx.getExternalFilesDir(null), "ultrafix").apply { mkdirs() }
        val png = java.io.ByteArrayOutputStream().also { big.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        java.io.File(out, "in.png").writeBytes(png)
        val p = UltraFix.Params()
        val t0 = System.currentTimeMillis()
        when (val r = Ops.generate(
            prompt = UltraFix.QUALITY_PROMPT, negative = spec.negative, steps = p.steps, cfg = spec.cfg, seed = 42,
            width = size, height = size, imagePng = png, denoise = UltraFix.strength(p.denoiseSteps, p.steps),
            ultrafix = true, tileSize = tile, scheduler = spec.scheduler,
        )) {
            is Ops.Result.Err -> say("ultrafix FAILED http ${r.code}. ${r.body.take(300)}", bad = true)
            is Ops.Result.Ok -> {
                java.io.File(out, "out.png").writeBytes(r.value.png)
                say("ultrafix ok ${System.currentTimeMillis() - t0} ms, ${r.value.png.size} bytes -> ${out.absolutePath}/out.png")
            }
        }
    }

    /**
     * ⭐⭐ SD 1.5 Swap end to end through the EXECUTOR — the path a tap on Run
     * takes: `sd15swap.sample` with its LoRA and ControlNet params, one backend
     * launch for every leg (they differ only in request fields).
     *
     * `--es arg "lora=a.safetensors@0.8;lora2=a.safetensors@0.6,b.safetensors@0.5;
     * canny=/abs/photo.jpg;pose=/abs/skeleton.png;model=<id>"` — every key is
     * optional; a leg runs only when its inputs were given. Pictures go to
     * `files/swap/`; each leg's pixels must differ from the base's.
     */
    private suspend fun swapOp(arg: String?) {
        val kv = arg.orEmpty().split(';').mapNotNull { part ->
            part.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0].trim() to it[1].trim() }
        }.toMap()
        val spec = kv["model"]?.let { ModelCatalog.byId(it) }
            ?: ModelCatalog.all.firstOrNull { it.family == com.abrah.nightmare.Family.SD15_SWAP && it.installed(ctx) }
            ?: return say("swap: no SD 1.5 Swap model installed", bad = true)
        // ⭐ An SDXL Swap model runs on its own node type (ControlNet / IP: backends 023, 024).
        val sdxl = spec.family == com.abrah.nightmare.Family.SDXL_SWAP
        say("swap: ${spec.id}; ControlNets installed: ${com.abrah.nightmare.SwapInputs.installedTypes(ctx)}")
        val res = spec.native ?: ModelCatalog.SD15_NPU_RES
        val key = ContextKey(ModelCatalog.backendTypeOf(spec.id), spec.id, res.width, res.height)
        val out = java.io.File(ctx.getExternalFilesDir(null), "swap").apply { mkdirs() }

        suspend fun leg(
            label: String, prompt: String, params: Map<String, String>, photo: String? = null,
            type: String = if (sdxl) SdSampler.SDXL_SWAP.name else SdSampler.SD15_SWAP.name,
        ): ByteArray? {
            if (!ensureBackend(key)) {
                say("  $label: no backend", bad = true); return null
            }
            val sampler = Node(
                "generate", type,
                params = mapOf(
                    "model" to spec.id, "width" to res.width.toString(), "height" to res.height.toString(),
                    "steps" to "20", "cfg" to "7.5", "seed" to "42",
                ) + params,
                inputs = mapOf("prompt" to com.abrah.nightmare.Source("prompt", "prompt")) +
                    (if (photo != null) mapOf("image" to com.abrah.nightmare.Source("photo", "image")) else emptyMap()),
            )
            val wf = com.abrah.nightmare.canvas.Workflow(
                Graph(
                    listOfNotNull(
                        Node("prompt", "core.prompt", params = mapOf("prompt" to prompt, "negative" to "blurry, lowres")),
                        photo?.let { Node("photo", "core.image", params = mapOf("uri" to it)) },
                        sampler,
                        Node("output", "core.output", inputs = mapOf("media" to com.abrah.nightmare.Source("generate", "image"))),
                    )
                ),
                positions = emptyMap(),
            )
            val t0 = System.currentTimeMillis()
            val r = runWorkflow(wf, onNode = { n ->
                say("    ${n.id.padEnd(9)} ${n.outcome.name.lowercase().padEnd(7)} ${n.ms} ms  ${n.detail}",
                    bad = n.outcome == Outcome.FAILED)
            })
            if (r.error != null) {
                say("  $label refused. ${r.error}", bad = true); return null
            }
            val img = r.outputs["output"] as? Value.Image ?: (r.outputs["generate"] as? Value.Image)
            val png = img?.let { images.png(it.id) }
            if (png == null) {
                say("  $label produced no image", bad = true); return null
            }
            java.io.File(out, "$label.png").writeBytes(png)
            say("  $label ok ${System.currentTimeMillis() - t0} ms, ${png.size} bytes")
            return png
        }

        val lake = "a mountain lake at sunrise, pine trees, mist, detailed landscape"
        val house = "a cozy wooden house in a meadow at sunrise, detailed"
        val knight = "a knight in silver armor standing in a castle courtyard, detailed"
        val base = leg("base", lake, emptyMap()) ?: return
        val legs = buildList {
            kv["lora"]?.let { add(Triple("lora", lake, mapOf(SdSampler.LORAS to it))) }
            kv["lora2"]?.let { add(Triple("lora_merged", lake, mapOf(SdSampler.LORAS to it))) }
            kv["canny"]?.let {
                add(Triple("canny", house, mapOf(SdSampler.CONTROLNET to "canny", SdSampler.CONTROL_IMAGE to it)))
                kv["lora"]?.let { l ->
                    add(Triple("lora_canny", house, mapOf(
                        SdSampler.LORAS to l, SdSampler.CONTROLNET to "canny", SdSampler.CONTROL_IMAGE to it,
                    )))
                }
            }
            kv["pose"]?.let {
                add(Triple("pose", knight, mapOf(SdSampler.CONTROLNET to "openpose", SdSampler.CONTROL_IMAGE to it)))
            }
            // ⭐ A PHOTO for openpose: the detector's path, not the skeleton's.
            kv["posephoto"]?.let {
                add(Triple("pose_photo", knight, mapOf(SdSampler.CONTROLNET to "openpose", SdSampler.CONTROL_IMAGE to it)))
            }
            // ⭐ The same photo read by DWPose (`posewhole`): body, hands and face (#214).
            kv["posewhole"]?.let {
                add(Triple("pose_whole", knight, mapOf(
                    SdSampler.CONTROLNET to "openpose", SdSampler.CONTROL_IMAGE to it, SdSampler.POSE_DETECTOR to SwapInputs.POSE_WHOLE,
                )))
            }
            // ⭐ depth: a ready-made map as it is, and a photo through the estimator.
            kv["depth"]?.let {
                add(Triple("depth_map", knight, mapOf(SdSampler.CONTROLNET to "depth", SdSampler.CONTROL_IMAGE to it)))
            }
            kv["depthphoto"]?.let {
                add(Triple("depth_photo", house, mapOf(SdSampler.CONTROLNET to "depth", SdSampler.CONTROL_IMAGE to it)))
            }
            // ⭐⭐ IP-Adapter (a Swap v2 model): the reference picked on the node, at
            // the default strength and at 1.0; `ipface` through the face adapter;
            // with `lora` and `canny` given, all three at once.
            kv["ip"]?.let { ref ->
                val ip = mapOf(SdSampler.IP_IMAGE to ref, SdSampler.IP_ADAPTER to (kv["ipadapter"] ?: IpAdapter.PLUS))
                add(Triple("ip", lake, ip + (kv["ipscale"]?.let { mapOf(SdSampler.IP_SCALE to it) } ?: emptyMap())))
                add(Triple("ip_1.0", lake, ip + mapOf(SdSampler.IP_SCALE to "1.0")))
                if (kv["lora"] != null && kv["canny"] != null) {
                    add(Triple("ip_lora_canny", house, ip + mapOf(
                        SdSampler.LORAS to kv.getValue("lora"),
                        SdSampler.CONTROLNET to "canny", SdSampler.CONTROL_IMAGE to kv.getValue("canny"),
                    )))
                }
            }
            kv["ipface"]?.let { ref ->
                add(Triple("ip_face", "a portrait photo of a person, soft light, detailed",
                    mapOf(SdSampler.IP_IMAGE to ref, SdSampler.IP_ADAPTER to IpAdapter.FACE)))
            }
        }
        var bad = 0
        for ((label, prompt, params) in legs) {
            val png = leg(label, prompt, params)
            if (png == null) { bad++; continue }
            if (png.contentEquals(base)) { bad++; say("  $label: IDENTICAL to base", bad = true) }
        }
        // ⭐⭐ The crop window governs the control picture: the node's OWN photo
        // (nothing picked) as canny, full frame vs the middle quarter zoomed in.
        // The two must differ, and the zoomed one must follow the zoom.
        kv["i2i"]?.let { photo ->
            val full = mapOf(SdSampler.CONTROLNET to "canny", "denoise" to "1.0",
                "x" to "0.0", "y" to "0.0", "w" to "1.0", "h" to "1.0")
            val zoom = full + mapOf("x" to "0.25", "y" to "0.25", "w" to "0.5", "h" to "0.5")
            val a = leg("i2i_full", house, full, photo)
            val b = leg("i2i_zoom", house, zoom, photo)
            if (a == null || b == null) bad++
            else if (a.contentEquals(b)) { bad++; say("  i2i: the crop did NOT reach the control", bad = true) }
        }
        // ⭐⭐ Swap INPAINT (latent blend): a stroke over the middle of the photo,
        // with the LoRA when one was given. Must render and differ from the photo's i2i.
        kv["inpaint"]?.let { photo ->
            val p = mapOf(
                com.abrah.nightmare.MaskNode.OPS to "s0.3:0.5,0.5~0,0.02",
                "denoise" to "0.9",
                "x" to "0.0", "y" to "0.0", "w" to "1.0", "h" to "1.0",
            ) + (kv["lora"]?.let { mapOf(SdSampler.LORAS to it) } ?: emptyMap())
            if (leg("inpaint", "a small red wooden cabin", p, photo, if (sdxl) SdSampler.SDXL_SWAP_INPAINT.name else SdSampler.SD15_SWAP_INPAINT.name) == null) bad++
            // ⭐ …and with canny taken from the node's OWN photo — the ControlNet
            // must reach the inpaint path too (the missing tile, 2026-09-30).
            if (kv.containsKey("inpaintcn")) {
                val cn = leg(
                    "inpaint_canny", "a small red wooden cabin", p + (SdSampler.CONTROLNET to "canny"),
                    photo, if (sdxl) SdSampler.SDXL_SWAP_INPAINT.name else SdSampler.SD15_SWAP_INPAINT.name,
                )
                if (cn == null) bad++
            }
        }
        say("swap: ${legs.size - bad}/${legs.size} legs rendered and differ from base (+ i2i crop, inpaint); pictures in ${out.absolutePath}",
            bad = bad > 0)
        drainBackendLog()
    }

    /**
     * ⭐ TG-049: `ckpt_get` + `--es arg "<CivitAI model id>,<ANIMA|FLUX2|ZIMAGE|KREA>[,<row>]"` downloads one checkpoint
     * file the browser would offer (row 0 = its first, best one) and imports it, as `downloadCheckpoint` does from the
     * Checkpoints browser. Needs the CivitAI key in Settings; from Australia, the PC's `vpn` carried over `adb reverse`.
     */
    private suspend fun checkpointGet(arg: String?) {
        val parts = arg.orEmpty().split(",").map { it.trim() }
        val id = parts.getOrNull(0)?.takeIf { it.isNotEmpty() } ?: return say("ckpt_get: arg is <model id>,<family>[,<row>]", bad = true)
        val target = LoraSources.Target.entries.firstOrNull { it.name.equals(parts.getOrNull(1), ignoreCase = true) }
            ?.takeIf { it in LoraSources.CHECKPOINT_TARGETS } ?: return say("ckpt_get: family is one of ${LoraSources.CHECKPOINT_TARGETS}", bad = true)
        val row = parts.getOrNull(2)?.toIntOrNull() ?: 0
        val key = Prefs.civitaiKey.ifBlank { null }
        say("ckpt_get: CivitAI key ${if (key != null) "set" else "not set"}, ${if (Prefs.matureContent) "civitai.red" else "civitai.com"}")
        try {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                val hit = LoraSources.civitaiModel(id, target, Prefs.matureContent, key, LoraSources.Kind.CHECKPOINT)
                    ?: throw java.io.IOException("model $id has no ${target.label} version")
                hit.versions.forEachIndexed { i, v -> say("  [$i] ${v.name}  ${v.file?.name}  ${(v.file?.bytes ?: 0) shr 20} MB") }
                val v = hit.versions.getOrNull(row) ?: throw java.io.IOException("no row $row")
                val t0 = System.currentTimeMillis()
                var last = 0L
                val progress: (ModelInstaller.Progress) -> Unit = { p ->
                    val now = System.currentTimeMillis()
                    if (now - last > 15_000) { last = now; say("  ${p.phase} ${p.done shr 20}/${p.total shr 20} MB") }
                }
                val f = CheckpointInstall.download(ctx, v, key, CheckpointInstall.familyOf(target), progress) { false }
                say("ckpt_get: downloaded ${f.length() shr 20} MB in ${(System.currentTimeMillis() - t0) / 1000} s")
                val kind = CustomModels.sniffImport(v.file?.name) { java.io.FileInputStream(f) }
                if (kind !is CustomModels.ImportKind.Checkpoint) throw java.io.IOException("not a checkpoint: ${CustomModels.importKindName(kind)}")
                val taken = ModelCatalog.builtIn.map { it.id }.toSet() + ModelCatalog.root(ctx).listFiles().orEmpty().map { it.name }
                val name = CustomModels.nameFromFile(v.file?.name, taken)
                val t1 = System.currentTimeMillis()
                val spec = CustomModels.importDit(ctx, name, kind.family ?: CheckpointInstall.familyOf(target), open = { java.io.FileInputStream(f) }, onProgress = progress)
                f.delete()
                say("ckpt_get: imported ${spec.id} (${spec.family}) in ${(System.currentTimeMillis() - t1) / 1000} s, missing ${spec.missing(ctx)}")
            }
        } catch (e: Exception) {
            say("ckpt_get FAILED. ${e.javaClass.simpleName}: ${e.message}", bad = true)
        }
    }

    /**
     * ⭐ `dit_bench` + `--es arg "t2i,20"` | `"edit,4"`: ONE timed render on the
     * selected DiT model at its size, seed 12345 — for A/Bs a step count or an
     * engine/residency change (Qwen's FP8 DiT, 2026-10-06). `edit` is the native
     * base-only edit (denoise 1, no reference) of `dit_bench/base.png`, made at
     * 4 steps on first use and reused after, so only the edit is timed.
     */
    private suspend fun ditBench(arg: String?) {
        val parts = arg.orEmpty().split(",")
        // ⚠ An optional third part names the model: run from the FOREGROUND
        // (`am start … MainActivity`), the Activity restores the canvas and
        // selects ITS model first, so the selection cannot be relied on.
        val id = parts.getOrNull(2)?.trim()?.takeIf { it.isNotEmpty() } ?: SelectedModel.id
        val spec = ModelCatalog.byId(id)
        if (spec?.isDit != true) return say("dit_bench needs a DiT model; $id is not one", bad = true)
        val mode = parts.getOrNull(0)?.trim().orEmpty()
        val steps = parts.getOrNull(1)?.trim()?.toIntOrNull()
        if (mode !in setOf("t2i", "edit") || steps == null) return say("dit_bench: arg is t2i|edit,<steps>[,<model id>[,<cfg>[,<WxH>]]]", bad = true)
        // ⭐ An optional fourth part is the CFG (1 when absent): a base model, e.g. Anima 2.9B, wants 3.5 to 5.
        val cfg = parts.getOrNull(3)?.trim()?.toDoubleOrNull() ?: 1.0
        // ⭐ …and a fifth the size: a model that is only named is rendered at it, the selection is left alone.
        val res = parts.getOrNull(4)?.let { Res.fromLabel(it.trim()) ?: return say("dit_bench: no size in \"$it\"", bad = true) }
            ?: if (spec.id == SelectedModel.id) SelectedModel.res else spec.native
        val dir = java.io.File(ctx.getExternalFilesDir(null), "dit_bench").apply { mkdirs() }
        // ⭐ Diagnostic: `dit_bench/prompt.txt` is a tester's own render: its seed, its negative, then its prompt, a line each.
        val custom = java.io.File(dir, "prompt.txt").takeIf { it.isFile }?.readLines()?.takeIf { it.size >= 3 }
        val negative = custom?.get(1) ?: "worst quality, low quality, blurry, lowres, watermark, text"
        if (!ensureBackend(ContextKey(ModelCatalog.backendTypeOf(spec.id), spec.id, res.width, res.height))) {
            return say("dit_bench: no backend", bad = true)
        }
        var base: ByteArray? = null
        if (mode == "edit") {
            val f = java.io.File(dir, "base.png")
            if (!f.isFile) {
                say("dit_bench: making base.png (4 steps, untimed)")
                when (val r = Ops.generate(
                    prompt = "a red brick house beside a lake, clear sky, photorealistic",
                    negative = negative, steps = 4, cfg = 1.0, seed = 12345,
                    width = res.width, height = res.height,
                )) {
                    is Ops.Result.Err -> return say("dit_bench: base FAILED http ${r.code}. ${r.body.take(200)}", bad = true)
                    is Ops.Result.Ok -> f.writeBytes(r.value.png)
                }
            }
            base = f.readBytes()
        }
        val t0 = System.currentTimeMillis()
        // ⚠ In use for the render, as [runWorkflow] marks it: unmarked, the app released the backend mid-render while
        // the person used the phone ("exited 143, stopped by the app", Klein 9B forced to v69, 2026-10-21).
        BackendIdle.begin()
        RunWakeLock.begin(ctx)
        val r = try { Ops.generate(
            // ⚠ Anima leads with its rating tag, as [loraProbePrompt] does: without one it picks its own rating.
            prompt = custom?.drop(2)?.joinToString(" ") ?: if (mode == "edit") "make it winter, snow on the roof and ground"
                else (if (spec.family == Family.ANIMA_DIT) "safe, " else "") + "a lovely cat holding a sign that says 'Nightmare',",
            negative = negative, steps = steps, cfg = cfg, seed = custom?.get(0)?.trim()?.toIntOrNull() ?: 12345,
            width = res.width, height = res.height,
            imagePng = base, denoise = 1.0,
        ) } finally { BackendIdle.end(); RunWakeLock.end() }
        val ms = System.currentTimeMillis() - t0
        when (r) {
            is Ops.Result.Err -> say("dit_bench ${spec.id} $mode,$steps FAILED after $ms ms. Http ${r.code} ${explainOpFailure(r.code, r.body).take(200)}", bad = true)
            is Ops.Result.Ok -> {
                val early = r.value.finished?.let { (at, of) -> "_ended$at" to ", ended after step $at of $of" }
                java.io.File(dir, "${spec.id}_${mode}_$steps${early?.first.orEmpty()}.png").writeBytes(r.value.png)
                say("dit_bench ${spec.id} $mode,$steps ${res.width}x${res.height}  $ms ms${early?.second.orEmpty()}")
            }
        }
    }

    private suspend fun ditEdit(arg: String?) {
        val spec = ModelCatalog.byId(SelectedModel.id)
        if (spec?.isDit != true) {
            return say("dit_edit needs a DiT model selected; ${SelectedModel.id} is not one", bad = true)
        }
        val res = SelectedModel.res
        val dir = java.io.File(ctx.getExternalFilesDir(null), "dit_edit").apply { mkdirs() }
        val negative = "worst quality, low quality, blurry, lowres, watermark, text"

        if (!ensureBackend(ContextKey(ModelCatalog.backendTypeOf(spec.id), spec.id, res.width, res.height))) {
            return say("dit_edit: no backend", bad = true)
        }

        // ⭐⭐⭐ `ref1` — the REFERENCE leg as the FIRST render of the
        // process, and the control the other modes cannot be.
        //
        // ⚠⚠ Measured 2026-09-20 at 1024x1024: `refs` ran base →
        // img2img_0.65 → edit_1.0 → edit_with_reference and only the LAST one
        // was reaped — `min watermark is breached and swap is low`, at the text
        // encoder. But `img2img_0.65` makes the same two full-frame VAE encodes
        // and had already survived, so "one encode more" does not explain it
        // and PRESSURE ACCUMULATED OVER THREE RENDERS might. Separating those
        // needs the suspect leg run alone, which is this mode: it reuses
        // `0_base.png` off disk instead of rendering one, so the reference edit
        // is the first thing the process does.
        //
        // ⚠ Falls back to rendering a base when there is no file yet — then
        // it is the SECOND render and says so, rather than silently not being
        // the control it claims.
        val baseFile = java.io.File(dir, "0_base.png")
        val reuse = arg == "ref1" && baseFile.isFile()
        val base = if (reuse) {
            say("dit_edit: reusing ${baseFile.name}. The reference leg runs FIRST in this process")
            Ops.Decoded(baseFile.readBytes(), "", 0L, 0L)
        } else {
            // The base everything else edits, at a fixed seed so a rerun compares.
            say("dit_edit: base. ${res.width}x${res.height}")
            val b = when (
                val r = Ops.generate(
                    prompt = "a red brick house beside a lake, clear sky, photorealistic",
                    negative = negative, steps = 4, cfg = 1.0, seed = 12345,
                    width = res.width, height = res.height,
                )
            ) {
                is Ops.Result.Err -> return say("dit_edit: base FAILED http ${r.code}. ${r.body.take(200)}", bad = true)
                is Ops.Result.Ok -> r.value
            }
            baseFile.writeBytes(b.png)
            say("  base ok (${b.png.size} bytes)")
            b
        }

        val legs = buildList {
            if (arg != "ref1") {
                add(Triple("img2img_0.65", 0.65, false))
                add(Triple("edit_1.0", 1.0, false))
            }
            if (arg == "refs" || arg == "ref1") add(Triple("edit_with_reference", 1.0, true))
        }
        for ((label, denoise, withRef) in legs) {
            val t0 = System.currentTimeMillis()
            val r = Ops.generate(
                prompt = "make it winter, snow on the roof and ground",
                negative = negative, steps = 4, cfg = 1.0, seed = 777,
                width = res.width, height = res.height,
                imagePng = base.png, denoise = denoise,
                referencePngs = if (withRef) listOf(base.png) else emptyList(),
            )
            when (r) {
                is Ops.Result.Err ->
                    say("  $label FAILED http ${r.code}. ${r.body.take(200)}", bad = true)
                is Ops.Result.Ok -> {
                    java.io.File(dir, "$label.png").writeBytes(r.value.png)
                    say("  $label ok  ${System.currentTimeMillis() - t0} ms")
                }
            }
        }
        // ⭐⭐⭐ The NODE path, which is a different code path to the three
        // legs above: they call `/generate` directly, this drives
        // `SdSampler.runDit` through a real graph with the `reference` port
        // wired — and that port sends the picture UNCROPPED, at whatever size
        // it happens to be.
        //
        // ⚠⚠ That difference is the point. The legs above used a
        // canvas-sized reference and did not crash; LocalDream 3.0.0-alpha.2
        // crashes on this phone with one base and one reference, and its UI
        // does not fit a reference to the canvas either. So an
        // ODD-SIZED reference is the live hypothesis, and this leg is what
        // tests it — the gallery photo is 512x768 against a 512x512 canvas.
        if (arg == "refs" || arg == "node") {
            // ⚠⚠ Falls back to the BASE when the gallery is empty, rather than
            // skipping. This leg is now the measurement for the reference OOM
            // (`notes/PROGRESS.md`), and a check that silently does not run is
            // worse than no check — it reports a pass for a leg nobody ran.
            val photo = newestSavedImage() ?: java.io.File(dir, "0_base.png")
                .takeIf { it.isFile() }?.absolutePath
            if (photo == null) {
                say("  node leg SKIPPED. No gallery picture and no 0_base.png to use as a reference")
            } else {
                val types = nodeTypes()
                val basePath = java.io.File(dir, "0_base.png").absolutePath
                val g = com.abrah.nightmare.Graph(
                        listOf(
                            Node("prompt", "core.prompt", params = mapOf(
                                "prompt" to "make it winter, snow on the roof and ground",
                                "negative" to negative,
                            )),
                            Node("base", "core.image", params = mapOf("uri" to basePath)),
                            Node("ref", "core.image", params = mapOf("uri" to photo)),
                            Node(
                                "gen", com.abrah.nightmare.SdSampler.FLUX2.name,
                                params = mapOf(
                                    "model" to spec.id, "seed" to "777",
                                    "steps" to "4", "cfg" to "1.0", "denoise" to "1.0",
                                    "width" to res.width.toString(),
                                    "height" to res.height.toString(),
                                ),
                                inputs = sources(
                                    "prompt" to "prompt", "image" to "base", "reference" to "ref",
                                ),
                            ),
                            Node("out", "core.output", inputs = sources("media" to "gen")),
                        )
                    )
                val t0 = System.currentTimeMillis()
                val r = runWorkflow(com.abrah.nightmare.canvas.Workflow(g, emptyMap()))
                if (r.error != null) {
                    say("  node_reference REFUSED. ${r.error}", bad = true)
                } else {
                    val img = r.outputs.values.filterIsInstance<Value.Image>().lastOrNull()
                    val png = img?.let { images.png(it.id) }
                    if (png == null) say("  node_reference: no picture", bad = true)
                    else {
                        java.io.File(dir, "node_reference.png").writeBytes(png)
                        say("  node_reference ok  ${System.currentTimeMillis() - t0} ms  (ref was the gallery photo, uncropped)")
                    }
                }
            }
        }

        say("dit_edit: done. Pictures in ${dir.absolutePath}")
    }

    private suspend fun modelsPlaceProbe(arg: String?) {
        val parts = arg.orEmpty().split("|", limit = 2)
        val to = com.abrah.nightmare.ModelStorage.Place.entries.firstOrNull { it.name.equals(parts[0], true) }
        if (to == null) { say("  models_place: arg is app|download[|items]", bad = true); return }
        val only = parts.getOrNull(1)?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() }?.toSet()
        val from = if (to == com.abrah.nightmare.ModelStorage.Place.APP) com.abrah.nightmare.ModelStorage.Place.DOWNLOAD
            else com.abrah.nightmare.ModelStorage.Place.APP
        say("  models_place: access=${com.abrah.nightmare.ModelStorage.hasAccess()} was=${com.abrah.nightmare.ModelStorage.place(ctx)} → $to, only=$only")
        stopBackend()
        com.abrah.nightmare.ModelStorage.setPlace(ctx, to)
        val t0 = android.os.SystemClock.elapsedRealtime()
        val kept = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            com.abrah.nightmare.ModelStorage.move(ctx, from, to, onProgress = {}, isCancelled = { false }, only = only)
        }
        val ms = android.os.SystemClock.elapsedRealtime() - t0
        CustomModels.scan(ctx)
        ModelCatalog.refreshInstalled(ctx)
        val left = com.abrah.nightmare.ModelStorage.contents(ctx, from).map { it.first.name }
        say("  models_place: moved in $ms ms, kept ${kept.size}; root=${com.abrah.nightmare.ModelStorage.root(ctx)}; still in $from: $left")
    }

    private suspend fun translateProbe(arg: String?) {
        val cases = if (arg != null && '|' in arg) listOf(arg.substringBefore('|') to arg.substringAfter('|'))
        else listOf(
            "ru" to "красивая девушка в красном платье, (длинные волосы:1.2), 8k, закат на пляже",
            "ru" to "старый моряк с седой бородой, драматичный свет, портрет",
            "zh" to "一只可爱的小猫坐在草地上，阳光明媚，高清，8k",
            "zh" to "穿着汉服的女孩，(樱花:1.3)，古风，精致的面部",
        )
        for ((code, text) in cases) {
            val source = PromptTranslate.Source.entries.firstOrNull { it.code == code }
            if (source == null || !PromptTranslate.installed(ctx, source)) {
                say("  translate: no $code model in ${source?.let { PromptTranslate.dir(ctx, it) }}", bad = true)
                continue
            }
            // ⚠ Twice: the first includes loading the model, the second is what a user waits for after.
            for (pass in 1..2) {
                val t0 = System.nanoTime()
                val out = runCatching { PromptTranslate.translate(ctx, text, source) }
                val ms = (System.nanoTime() - t0) / 1_000_000
                out.onSuccess { say("  translate $code pass $pass ${ms} ms: $text  =>  $it") }
                    .onFailure { say("  translate $code FAILED ${ms} ms: ${it.message}", bad = true) }
            }
        }
    }

    /**
     * ⭐ The sampler's Hires fix ([SdSampler.HIRES]) through the EXECUTOR: the default flow on the
     * selected model, seed 12345, the switch on. Writes `files/hires/out.png` and logs its size and
     * the time — a 512² SD 1.5 render should come back 1024².
     */
    private suspend fun hiresOp() {
        val dir = java.io.File(ctx.getExternalFilesDir(null), "hires").apply { mkdirs() }
        val types = nodeTypes()
        val w0 = com.abrah.nightmare.canvas.defaultWorkflow()
        val g = w0.graph.copy(
                nodes = w0.graph.nodes.map {
                    when {
                        it.type == "core.prompt" -> it.copy(params = it.params + ("prompt" to "masterpiece, best quality, a cat on grass"))
                        it.type in com.abrah.nightmare.IMAGE_SAMPLER_TYPES ->
                            it.copy(params = it.params + mapOf("seed" to "12345", SdSampler.HIRES to "true"))
                        else -> it
                    }
                }
            )
        val key = contextKeyModels(g, types).singleOrNull()?.let { m ->
            contextKeyResolutions(g, types).singleOrNull()?.let { res ->
                ContextKey(ModelCatalog.backendTypeOf(m), m, res.width, res.height)
            }
        }
        if (!ensureBackend(key)) return say("hires: no backend", bad = true)
        val t0 = System.currentTimeMillis()
        val r = runWorkflow(com.abrah.nightmare.canvas.Workflow(g, emptyMap()))
        if (r.error != null) return say("hires: refused. ${r.error}", bad = true)
        val img = r.outputs.values.filterIsInstance<Value.Image>().lastOrNull() ?: return say("hires: no picture", bad = true)
        val png = images.png(img.id) ?: return say("hires: evicted", bad = true)
        java.io.File(dir, "out.png").writeBytes(png)
        say("hires ok ${img.w}x${img.h} in ${System.currentTimeMillis() - t0} ms -> ${dir.absolutePath}/out.png")
    }

    private suspend fun t2i(arg: String? = null) {
        // ⭐ `--es arg 512x768`: the sampler's size (the recipe's own otherwise); Saved #8795's dots were at 512x768.
        val size = arg?.split('x')?.mapNotNull { it.trim().toIntOrNull() }?.takeIf { it.size == 2 }
        val prompts = listOf(
            "masterpiece, best quality, ultra-detailed, realistic, 8k, a cat on grass",
            "portrait photo of an old sailor, wrinkled face, grey beard, dramatic light",
            "a small red sports car parked on a city street at dusk, photorealistic",
            "a cozy living room with a fireplace and bookshelves, warm light, detailed",
            "a mountain lake at sunrise, mist over the water, pine forest",
        )
        val negative = "worst quality, low quality, blurry, lowres, bad anatomy, watermark, text"
        val model = SelectedModel.id
        val dir = java.io.File(ctx.getExternalFilesDir(null), "t2i").apply { mkdirs() }
        val types = nodeTypes()
        for ((i, prompt) in prompts.withIndex()) {
            val w0 = com.abrah.nightmare.canvas.defaultWorkflow()
            val g = w0.graph.copy(
                    nodes = w0.graph.nodes.map {
                        when {
                            it.type == "core.prompt" ->
                                it.copy(params = it.params + mapOf("prompt" to prompt, "negative" to negative))
                            it.type in com.abrah.nightmare.IMAGE_SAMPLER_TYPES ->
                                it.copy(params = it.params + ("seed" to "12345") +
                                    (size?.let { (w, h) -> mapOf("width" to "$w", "height" to "$h") } ?: emptyMap()))
                            else -> it
                        }
                    }
                )
            val key = contextKeyModels(g, types).singleOrNull()?.let { m ->
                contextKeyResolutions(g, types).singleOrNull()?.let { res ->
                    ContextKey(ModelCatalog.backendTypeOf(m), m, res.width, res.height)
                }
            }
            if (!ensureBackend(key)) return say("t2i: no backend", bad = true)
            val t0 = System.currentTimeMillis()
            val r = runWorkflow(com.abrah.nightmare.canvas.Workflow(g, emptyMap()))
            if (r.error != null) return say("t2i: refused. ${r.error}", bad = true)
            val img = r.outputs.values.filterIsInstance<Value.Image>().lastOrNull()
                ?: return say("t2i: no picture", bad = true)
            val png = images.png(img.id) ?: return say("t2i: evicted", bad = true)
            java.io.File(dir, "${model}_$i.png").writeBytes(png)
            say("  t2i $model #$i  ${System.currentTimeMillis() - t0} ms")
        }
        say("t2i: $model done. Pictures in ${dir.absolutePath}")
    }

    /**
     * ⭐ `--es arg <id>[:auto|npu|gpu|cpu]`: a model's Run on pick ([DitRoute]), set if given, then what this phone
     * makes of it: the pick, the route it takes, and per route the reason it cannot (or ok).
     */
    private fun runOn(arg: String?) {
        val (id, what) = (arg ?: "").split(':', limit = 2).let { it[0].trim() to it.getOrNull(1)?.trim() }
        val spec = ModelCatalog.byId(id) ?: return say("run_on: --es arg <id>[:auto|npu|gpu|cpu]", bad = true)
        if (what != null) {
            val on = RunOn.entries.firstOrNull { it.name.equals(what, ignoreCase = true) } ?: return say("run_on: auto|npu|npu_int8|gpu|cpu", bad = true)
            DitRoute.set(ctx, spec.id, on)
            DitEngine.refresh(ctx)
            BackendProcess.stop()
        }
        val caps = DeviceProbe.caps()
        say(
            "run_on: ${spec.id} pick=${DitRoute.choice(spec.id)} effective=${DitRoute.effective(spec, caps)} int8=${DitRoute.int8(spec, caps)} " +
                "gpu=${DitGpu.runs(spec, caps)} " + RunOn.entries.joinToString(" ") { "${it.name.lowercase()}=${DitRoute.whyNot(spec, it, caps) ?: "ok"}" } +
                " engine=${DitEngine.URL.substringAfterLast('/')} installed=${DitEngine.isInstalled(ctx)}",
        )
    }

    /** ⭐ `--es arg <id>[:auto|full]`: a model's decoder ([DitDecoder]), and the small one this phone has for it. */
    private fun decoder(arg: String?) {
        val (id, what) = (arg ?: "").split(':', limit = 2).let { it[0].trim() to it.getOrNull(1)?.trim()?.lowercase() }
        val spec = ModelCatalog.byId(id)
        if (spec == null || what !in listOf(null, "auto", "full")) return say("decoder: --es arg <id>[:auto|full]", bad = true)
        if (what != null) {
            DitDecoder.set(ctx, spec.id, what == "full")
            BackendProcess.stop()
        }
        val caps = DeviceProbe.caps()
        say("decoder: ${spec.id} pick=${if (DitDecoder.full(spec.id)) "full" else "auto"} small=${DitGpu.smallTae(spec, caps)?.file ?: "none"} now=${DitGpu.smallNow(ctx, spec, caps) ?: "full"}")
    }

    /**
     * ⭐ One timed Text to image render as a person gets it (the demo video's speed table, 2026-10-24): the selected
     * model's own flow, steps, cfg, scheduler, size and negative, with the prompt and seed from `bench/job.txt`
     * (line 1 the tag, line 2 the seed, the rest the prompt; a file, so no shell quoting). Writes `<tag>.png` at full
     * size and `<tag>.json` (the params as rendered, the backend start and the render timed apart), then `<tag>.done`
     * last, which is what a PC script waits on: logcat drops lines.
     */
    /**
     * ⭐ Install a DiT engine archive pushed to the app's external files (`--es arg <name>`, default
     * `dit-engine-test.zip`), checked against this build's size and SHA-256 ([DitEngine.installFrom]): a new engine is
     * A/B'd on the phone before its release exists.
     */
    private fun ditGpu(arg: String?) {
        when (arg?.trim()) {
            "on", "off" -> Prefs.setLowRam(ctx, Prefs.KEY_DIT_GPU, arg.trim() == "on")
            null, "" -> Unit
            else -> return say("dit_gpu: arg is on|off", bad = true)
        }
        DitEngine.refresh(ctx)
        BackendProcess.stop()
        val klein = ModelCatalog.byId("flux2_klein_4b")
        say(
            "dit_gpu: pref=${Prefs.ditGpu} switch=${DitGpu.switchOn()} openCl=${DitGpu.hasOpenCl} wanted=${DitGpu.wanted()} " +
                "engine=${DitEngine.URL.substringAfterLast('/')} installed=${DitEngine.isInstalled(ctx)} " +
                "taes=${DitGpu.taesPresent(ctx)} klein build=${klein?.buildFor(DeviceProbe.caps())?.bytes}",
        )
    }

    private fun hexAnimaOp(arg: String?) {
        val a = arg?.trim().orEmpty()
        when {
            a == "force_on" || a == "force_off" -> { Prefs.hexAnimaForce = a == "force_on"; BackendProcess.stop() }
            // ⭐ Anima's decoder on the CPU or the NPU (`dit/112`) on the route, for an A/B: `--es arg vae_cpu|vae_npu`.
            a == "vae_cpu" || a == "vae_npu" -> { HexAnima.animaVaeOff = a == "vae_cpu"; BackendProcess.stop() }
            // ⭐ The route switch itself (Settings, Performance), as a failure turns it off: `--es arg switch_on|switch_off`.
            a == "switch_on" || a == "switch_off" -> { Prefs.setLowRam(ctx, Prefs.KEY_V69_NPU, a == "switch_on"); BackendProcess.stop() }
            // ⭐ Wan's two refusals without filling the phone, until the app restarts: `--es arg limits:<free RAM GB>,<free space GB>`.
            a.startsWith("limits:") -> a.substringAfter(':').split(',').mapNotNull { it.trim().toDoubleOrNull() }.let { l ->
                if (l.size == 2) { HexAnima.WAN_MIN_FREE_RAM = (l[0] * 1e9).toLong(); HexAnima.WAN_PACK_ROOM = (l[1] * 1e9).toLong() }
                BackendProcess.stop()
                say("hexanima limits: ${HexAnima.WAN_MIN_FREE_RAM} B of memory, ${HexAnima.WAN_PACK_ROOM} B of space")
            }
            // ⭐ The runners' own logs, which live in the app's private cache: `--es arg log`.
            a == "log" -> HexAnima.runnerLogs(ctx).forEach { say(it) }
            a.startsWith("sideload") -> {
                // ⚠ A plain name in the app's own folder ([sideloadName]): this installs programs the engine starts.
                val name = sideloadName(a.substringAfter(':', ""), "hexanima-test.zip")
                    ?: return say("hexanima sideload: name a file in ${ctx.getExternalFilesDir(null)}, with no folder", bad = true)
                val f = java.io.File(ctx.getExternalFilesDir(null), name)
                val tae = java.io.File(ctx.getExternalFilesDir(null), HexAnima.TAEW21.file)
                try {
                    BackendProcess.stop()
                    if (!f.isFile) return say("hexanima: no ${f.absolutePath}", bad = true)
                    HexAnima.installFrom(ctx, f.copyTo(java.io.File(HexAnima.dir(ctx).apply { mkdirs() }, "sideload.zip"), overwrite = true))
                    if (tae.length() == HexAnima.TAEW21.bytes) tae.copyTo(HexAnima.taeFile(ctx), overwrite = true)
                } catch (e: Exception) {
                    return say("hexanima sideload FAILED. ${e.message}", bad = true)
                }
            }
        }
        say(
            "hexanima: switch=${Prefs.v69Npu} force=${Prefs.hexAnimaForce} chip=${HexAnima.chip(DeviceProbe.caps())} " +
                "installed=${HexAnima.isInstalled(ctx)} wan=${HexAnima.isInstalled(ctx, wan = true)} tae=${HexAnima.taeFile(ctx).length()} launched=${BackendProcess.launchedHexAnima} " +
                "vae=${HexAnima.animaVae(ctx)?.name ?: "none"}${if (HexAnima.animaVaeOff) " (off)" else ""}",
        )
    }

    private fun engineSideload(arg: String?) {
        val name = sideloadName(arg, "dit-engine-test.zip")
            ?: return say("engine_sideload: name a file in ${ctx.getExternalFilesDir(null)}, with no folder", bad = true)
        val f = java.io.File(ctx.getExternalFilesDir(null), name)
        if (!f.isFile) return say("engine_sideload: no ${f.absolutePath}", bad = true)
        try {
            BackendProcess.stop()
            DitEngine.installFrom(ctx, f)
            // ⭐ Anima's tiny decoder beside it, when pushed there too: a sideload skips the download that brings it ([DitGpu.installInt8Tae]).
            val tae = java.io.File(ctx.getExternalFilesDir(null), HexAnima.TAEW21.file)
            if (tae.length() == HexAnima.TAEW21.bytes) tae.copyTo(DitGpu.taeFile(ctx, HexAnima.TAEW21), overwrite = true)
            say("engine_sideload: installed ${DitEngine.bytesOnDisk(ctx)} bytes from ${f.name}, installed=${DitEngine.isInstalled(ctx)}")
        } catch (e: Exception) {
            say("engine_sideload FAILED. ${e.message}", bad = true)
        }
    }

    /**
     * ⭐ `edit_bench` (GitHub #149): the selected edit model's Image edit flow on a photo, with an optional reference, at the
     * job's size and strength. Writes `bench/<tag>.png`, its `.json` (time, size, refusal) and `<tag>.done` last, as [bench] does.
     */
    private suspend fun editBench() {
        val dir = java.io.File(ctx.getExternalFilesDir(null), "bench").apply { mkdirs() }
        val job = java.io.File(dir, "edit_job.txt").takeIf { it.isFile }?.readLines()?.map { it.trim() }
        if (job == null || job.size < 7) return say("edit_bench: ${dir.absolutePath}/edit_job.txt wants 7 lines", bad = true)
        val (tag, seed, sizeAndEdge, denoise, photo) = job
        // ⭐ `1536x1536@1536`: the photo read at another short edge than the app's ([H3ImageEdit.probePhotoEdge]).
        val size = sizeAndEdge.substringBefore('@')
        val reference = job[5].takeIf { it != "-" }
        val res = Res.fromLabel(size) ?: return say("edit_bench: no size in \"$size\"", bad = true)
        val json = org.json.JSONObject().put("tag", tag).put("model", SelectedModel.id).put("app", BuildConfig.VERSION_NAME)
            .put("seed", seed).put("asked", size).put("denoise", denoise).put("prompt", job.drop(6).joinToString("\n"))
        fun finish(error: String?) {
            json.put("error", error ?: org.json.JSONObject.NULL)
            java.io.File(dir, "$tag.json").writeText(json.toString(2))
            java.io.File(dir, "$tag.done").writeText(if (error == null) "ok" else "error")
            say("edit_bench $tag: " + (error ?: "${json.optLong("render_ms")} ms, ${json.optString("size")}"), bad = error != null)
        }
        val w0 = com.abrah.nightmare.canvas.fluxEditWorkflow()
        val g = w0.graph.copy(
            nodes = w0.graph.nodes.map {
                when {
                    it.type == "core.prompt" -> it.copy(params = it.params + ("prompt" to job.drop(6).joinToString("\n")))
                    it.type == "core.image" -> it.copy(params = it.params + ("uri" to photo))
                    it.type in com.abrah.nightmare.IMAGE_SAMPLER_TYPES -> it.copy(
                        params = it.params + mapOf(
                            "seed" to seed, "denoise" to denoise, "width" to res.width.toString(), "height" to res.height.toString(),
                        ),
                        inputs = if (reference == null) it.inputs else it.inputs + com.abrah.nightmare.sources("reference" to "ref"),
                    )
                    else -> it
                }
            } + listOfNotNull(reference?.let { Node("ref", "core.image", params = mapOf("uri" to it)) }),
        )
        val types = nodeTypes()
        // ⚠ The node's whole launch key, so the timed render does not relaunch the backend.
        if (!ensureBackend(launchKeyFor(g, types, BackendProcess.launchedKey))) return finish("no backend")
        val t0 = System.currentTimeMillis()
        H3ImageEdit.probePhotoEdge = sizeAndEdge.substringAfter('@', "").toIntOrNull()
        val r = try { runWorkflow(com.abrah.nightmare.canvas.Workflow(g, emptyMap())) } finally { H3ImageEdit.probePhotoEdge = null }
        json.put("render_ms", System.currentTimeMillis() - t0)
        if (r.error != null) return finish("refused: ${r.error}")
        val img = r.outputs.values.filterIsInstance<Value.Image>().lastOrNull() ?: return finish("no picture")
        json.put("size", "${img.w}x${img.h}")
        java.io.File(dir, "$tag.png").writeBytes(images.png(img.id) ?: return finish("evicted"))
        finish(null)
    }

    private suspend fun bench() {
        val dir = java.io.File(ctx.getExternalFilesDir(null), "bench").apply { mkdirs() }
        val job = java.io.File(dir, "job.txt").takeIf { it.isFile }?.readLines()
            ?: return say("bench: no ${dir.absolutePath}/job.txt", bad = true)
        val tag = job.getOrNull(0)?.trim().orEmpty().ifEmpty { "run" }
        val seed = job.getOrNull(1)?.trim()?.toLongOrNull() ?: 12345L
        // ⭐ Optional lines before the prompt: `@size=896x1152`, `@steps=6`, `@loras=<name>@1.0,…` ([SdSampler.LORAS]),
        // `@reference=<file>` (a character on Anima, [SnapRef]; `<file>+<file>` for two), `@crop2=x,y,w,h` (the part of the second),
        // `@strength=0.5` and `@takes=style` ([SnapRef.STRENGTH], [SnapRef.TAKES]).
        // `@pose=waving` (a ready pose by its name, wired as its tile wires it), `@keep_body=true` with it (the person's own build).
        val opts = job.drop(2).takeWhile { it.startsWith("@") }.associate { it.drop(1).substringBefore('=').trim() to it.substringAfter('=').trim() }
        val size = opts["size"]?.let { Res.fromLabel(it) ?: return say("bench: no size in \"$it\"", bad = true) }
        val prompt = job.drop(2).dropWhile { it.startsWith("@") }.joinToString("\n").trim()
        val spec = SelectedModel.spec
        val types = nodeTypes()
        val json = org.json.JSONObject()
        fun finish(error: String?) {
            json.put("error", error ?: org.json.JSONObject.NULL)
            java.io.File(dir, "$tag.json").writeText(json.toString(2))
            java.io.File(dir, "$tag.done").writeText(if (error == null) "ok" else "error")
            say("bench $tag: " + (error ?: "${json.optLong("render_ms")} ms render, ${json.optLong("backend_ms")} ms backend"), bad = error != null)
        }
        val refs = opts["reference"]?.split('+').orEmpty()
        val pose = opts["pose"]?.let { n ->
            com.abrah.nightmare.pose.ReadyPose.entries.firstOrNull { it.name.equals(n, ignoreCase = true) } ?: return finish("no ready pose \"$n\"")
        }
        val w0 = if (refs.isEmpty()) com.abrah.nightmare.canvas.defaultWorkflow() else com.abrah.nightmare.canvas.snapRefWorkflow().let { w ->
            // ⭐ The second character the way the inspector adds it.
            if (refs.size < 2) w else com.abrah.nightmare.canvas.CanvasState(w).addReference("character", refs[1], types).workflow
        }
        val drawn = w0.graph.copy(
                nodes = w0.graph.nodes.map {
                    when {
                        it.type == "core.prompt" -> it.copy(params = it.params + ("prompt" to prompt))
                        it.id == "image" -> it.copy(params = it.params + ("uri" to refs.firstOrNull().orEmpty()))
                        it.type in com.abrah.nightmare.IMAGE_SAMPLER_TYPES -> it.copy(
                            params = it.params + mapOf(
                                "seed" to seed.toString(),
                                "steps" to spec.steps.toString(),
                                "cfg" to spec.cfg.toString(),
                                "scheduler" to spec.scheduler,
                                // ⚠ Where a NEW node starts for this model ([ModelSpec.bornAt]), not the size the harness
                                // last used with it (Anima rendered at 512x512 from a stale selection, 2026-10-24).
                                "width" to (size ?: spec.bornAt).width.toString(),
                                "height" to (size ?: spec.bornAt).height.toString(),
                            ) + listOfNotNull(
                                opts["steps"]?.let { s -> "steps" to s },
                                opts["strength"]?.let { s -> SnapRef.STRENGTH to s }, opts["takes"]?.let { s -> SnapRef.TAKES to s },
                                *SnapRef.CROP2.zip(opts["crop2"]?.split(',').orEmpty()).toTypedArray(), opts["loras"]?.let { l -> com.abrah.nightmare.SdSampler.LORAS to l },
                            ),
                        )
                        else -> it
                    }
                }
            )
        val g = if (pose == null) drawn else {
            val n = drawn.nodes.first { it.type in com.abrah.nightmare.IMAGE_SAMPLER_TYPES }
            val (pw, ph) = com.abrah.nightmare.canvas.readyPoseSize(n, applyDefaults(types[n.type]?.widgets.orEmpty(), n))
            val uri = com.abrah.nightmare.canvas.readyPosePicture(ctx, pose, pw, ph)
            drawn.copy(nodes = drawn.nodes.map {
                if (it.id != n.id) it
                else it.copy(params = it.params + (SdSampler.CONTROLNET to SwapInputs.OPENPOSE) + listOfNotNull(opts["keep_body"]?.let { v -> "keep_body" to v }))
            } + Node("control", LoadImageNode.name, mapOf("uri" to uri))).connected(n.id, SdSampler.CONTROL, "control")
        }
        val sampler = g.nodes.first { it.type in com.abrah.nightmare.IMAGE_SAMPLER_TYPES }
        val live = runCatching { applyDefaults(types[sampler.type]?.widgets.orEmpty(), sampler) }.getOrDefault(sampler.params)
        val promptNode = g.nodes.firstOrNull { it.type == "core.prompt" }
        json.put("tag", tag).put("model", spec.id).put("label", spec.label).put("family", spec.family.name)
            .put("app", BuildConfig.VERSION_NAME).put("prompt", prompt)
            .put("negative", promptNode?.params?.get("negative").orEmpty())
            .put("sampler_node", sampler.type).put("params", org.json.JSONObject(live.filterKeys { it != "lora" }))
            .put("width", live["width"]?.toIntOrNull() ?: 0).put("height", live["height"]?.toIntOrNull() ?: 0)
        val key = if (opts["reference"] != null || pose != null) launchKeyFor(g, types, BackendProcess.launchedKey) else contextKeyModels(g, types).singleOrNull()?.let { m ->
            contextKeyResolutions(g, types).singleOrNull()?.let { res ->
                ContextKey(ModelCatalog.backendTypeOf(m), m, res.width, res.height)
            }
        }
        val tb = System.currentTimeMillis()
        if (!ensureBackend(key)) return finish("no backend")
        val backendMs = System.currentTimeMillis() - tb
        json.put("backend_ms", backendMs)
        // ⭐ A `__warm` leg times the model RESIDENT: when the backend had to start (the app releases an idle one), an
        // untimed 1-step render loads the weights first, so the number never includes a load the cold leg already paid.
        if (tag.endsWith("__warm") && backendMs > 500) {
            val tw = System.currentTimeMillis()
            val one = g.copy(nodes = g.nodes.map {
                if (it.type in com.abrah.nightmare.IMAGE_SAMPLER_TYPES) it.copy(params = it.params + ("steps" to "1")) else it
            })
            runWorkflow(com.abrah.nightmare.canvas.Workflow(one, emptyMap()))
            json.put("warmup_ms", System.currentTimeMillis() - tw)
            // ⚠ A model the app releases after EVERY render (Klein 9B, Krea 2: `Residency`) is gone again: start it, and
            // the timed render then includes its load, as every real run of it does (`released_after_render`).
            val ta = System.currentTimeMillis()
            if (!ensureBackend(key)) return finish("no backend after the warm-up")
            val again = System.currentTimeMillis() - ta
            json.put("backend_after_warmup_ms", again).put("released_after_render", again > 500)
        }
        val t0 = System.currentTimeMillis()
        json.put("started_at", t0)
        val r = runWorkflow(com.abrah.nightmare.canvas.Workflow(g, emptyMap()))
        json.put("render_ms", System.currentTimeMillis() - t0)
        if (r.error != null) return finish("refused: ${r.error}")
        val img = r.outputs.values.filterIsInstance<Value.Image>().lastOrNull() ?: return finish("no picture")
        val png = images.png(img.id) ?: return finish("evicted")
        java.io.File(dir, "$tag.png").writeBytes(png)
        finish(null)
    }

    /**
     * ⭐ One character swap as a person gets it, headless: Enhance's own [com.abrah.nightmare.vlm.SwapPrompt.write] with this phone's model, then
     * Anima's Inpaint with that prompt, Pose and Inpaint fix. From `bench/swap.txt`: line 1 the tag, line 2 the seed, then `@photo=<file>`,
     * `@mask=<strokes>` ([MaskState.encode]), `@size=832x1216`, `@model=<id>`, optional `@second=<file>` and `@only=prompt`, the rest the
     * sentence. Files lie in `bench/`. Writes `<tag>.prompt.txt`, `<tag>.png`, `<tag>.json` and last `<tag>.done`, as `bench` does, also when it
     * failed or was cancelled. ⚠ `OpService` only: through `HarnessEntry` the view model's own run holds [RunLock], and this refuses.
     */
    private suspend fun benchSwap() {
        val dir = java.io.File(ctx.getExternalFilesDir(null), "bench").apply { mkdirs() }
        val job = java.io.File(dir, "swap.txt").takeIf { it.isFile }?.readLines() ?: return say("bench_swap: no ${dir.absolutePath}/swap.txt", bad = true)
        val tag = job.getOrNull(0)?.trim().orEmpty().ifEmpty { "swap" }
        for (old in listOf("prompt.txt", "png", "json", "done")) java.io.File(dir, "$tag.$old").delete()
        val opts = job.drop(2).takeWhile { it.startsWith("@") }.associate { it.drop(1).substringBefore('=').trim() to it.substringAfter('=').trim() }
        val sentence = job.drop(2).dropWhile { it.startsWith("@") }.joinToString("\n").trim()
        val json = org.json.JSONObject().put("tag", tag).put("sentence", sentence).put("app", BuildConfig.VERSION_NAME)
        fun finish(error: String?) {
            json.put("error", error ?: org.json.JSONObject.NULL)
            java.io.File(dir, "$tag.json").writeText(json.toString(2))
            java.io.File(dir, "$tag.done").writeText(if (error == null) "ok" else "error")
            say("bench_swap $tag: " + (error ?: "${json.optLong("write_ms")} ms writing, ${json.optLong("render_ms")} ms render, ${json.optLong("backend_ms")} ms backend"), bad = error != null)
        }
        try {
            swapCase(dir, tag, job.getOrNull(1)?.trim()?.toLongOrNull() ?: 1L, sentence, opts, json, ::finish)
        } catch (e: Throwable) {
            finish(if (e is kotlinx.coroutines.CancellationException) "cancelled" else "${e.javaClass.simpleName}: ${e.message}")
            throw e
        }
    }

    private suspend fun swapCase(
        dir: java.io.File, tag: String, seed: Long, sentence: String, opts: Map<String, String>, json: org.json.JSONObject, finish: (String?) -> Unit,
    ) {
        val size = Res.fromLabel(opts["size"].orEmpty()) ?: return finish("no size")
        val spec = ModelCatalog.byId(opts["model"].orEmpty()) ?: return finish("no model \"${opts["model"]}\"")
        if (spec.family != com.abrah.nightmare.Family.ANIMA_DIT) return finish("${spec.id} is not Anima")
        fun file(name: String) = java.io.File(dir, java.io.File(name).name)
        fun bitmap(name: String) = android.graphics.BitmapFactory.decodeFile(file(name).absolutePath)
        val src = bitmap(opts["photo"].orEmpty()) ?: return finish("no photo")
        // ⚠ The app hands over the FRAMED picture; one of another shape would be squeezed here.
        if (kotlin.math.abs(src.width.toDouble() * size.height / (src.height.toDouble() * size.width) - 1) > 0.01) {
            return finish("the photo is ${src.width}x${src.height}, not the shape of ${size.width}x${size.height}")
        }
        val second = opts["second"]?.let { bitmap(it) ?: return finish("no second picture") }
        val state = MaskState.decode(opts["mask"])
        val vd = com.abrah.nightmare.vlm.VisionDescriber
        if (!vd.canEnhance(ctx) || !vd.enhanceSees(ctx)) return finish("no model that writes and sees")
        say("  source ${sourceLine(vd.source(ctx, picture = false))}")
        val t0 = System.currentTimeMillis()
        val photo = android.graphics.Bitmap.createScaledBitmap(src, size.width, size.height, true)
        val box = com.abrah.nightmare.vlm.SwapPrompt.boxOf(com.abrah.nightmare.MaskRaster.rasterise(state, size.width, size.height)) ?: return finish("the mask is empty")
        val cancelled = vd.chain()
        val written = kotlinx.coroutines.coroutineScope {
            // ⚠ A question blocks: `run_cancel` ends the one being answered and asks no other, as the window's Cancel does.
            val work = async(kotlinx.coroutines.Dispatchers.Default) {
                runCatching {
                    com.abrah.nightmare.vlm.SwapPrompt.write({ com.abrah.nightmare.vlm.SwapNames.load(ctx) }, sentence, photo, box, second) { ask, picture ->
                        if (cancelled()) throw kotlinx.coroutines.CancellationException("cancelled")
                        vd.rewrite(ctx, ask, picture)
                    }
                }
            }
            try { work.await() } catch (e: kotlinx.coroutines.CancellationException) { vd.cancel(); throw e }
        }
        json.put("write_ms", System.currentTimeMillis() - t0)
        val swap = written.getOrElse { return finish("${it.javaClass.simpleName}: ${it.message}") } ?: return finish("no such character")
        java.io.File(dir, "$tag.prompt.txt").writeText(swap.prompt)
        json.put("prompt", swap.prompt).put("character", swap.character).put("series", swap.series).put("replaces", swap.goes ?: "").put("how", swap.how)
            .put("look_from_picture", swap.fromPicture ?: org.json.JSONObject.NULL)
        say("  written in ${json.getLong("write_ms")} ms: ${swap.character}, ${swap.how}, look from picture: ${swap.fromPicture}")
        if (opts["only"] == "prompt") return finish(null)
        val types = nodeTypes()
        val w0 = com.abrah.nightmare.canvas.inpaintWorkflow()
        val g = w0.graph.copy(nodes = w0.graph.nodes.map {
            when {
                it.type == "core.prompt" -> it.copy(params = it.params + ("prompt" to swap.prompt))
                it.id == "image" -> it.copy(params = it.params + ("uri" to file(opts.getValue("photo")).absolutePath))
                it.type in com.abrah.nightmare.IMAGE_SAMPLER_TYPES -> AnimaPose.entered(null, it.copy(type = SdSampler.ANIMA_DIT_INPAINT.name, params = mapOf(
                    "model" to spec.id, "width" to size.width.toString(), "height" to size.height.toString(),
                    "steps" to spec.steps.toString(), "cfg" to spec.cfg.toString(), "scheduler" to spec.scheduler,
                    "seed" to seed.toString(),
                    MaskNode.OPS to state.encode(), SdSampler.CONTROLNET to SwapInputs.OPENPOSE,
                )))
                else -> it
            }
        })
        val sampler = g.nodes.first { it.type in com.abrah.nightmare.IMAGE_SAMPLER_TYPES }
        json.put("params", org.json.JSONObject(applyDefaults(types[sampler.type]?.widgets.orEmpty(), sampler)))
        // ⚠ Without its net a pose is the depth figure: not what this measures.
        if (!AnimaPose.on(sampler) || !ControlNetCatalog.isInstalled(ctx, AnimaPose.ID)) return finish("Pose is not ready on this phone")
        val t1 = System.currentTimeMillis()
        if (!ensureBackendFor(g, types)) return finish("no backend")
        json.put("backend_ms", System.currentTimeMillis() - t1).put("inpaint_fix", InpaintFix.on(sampler))
        val t2 = System.currentTimeMillis()
        val r = runWorkflow(com.abrah.nightmare.canvas.Workflow(g, emptyMap()), onNode = { n ->
            say("  ${n.id.padEnd(8)} ${n.outcome.name.lowercase().padEnd(7)} ${n.ms} ms  ${n.detail}", bad = n.outcome == Outcome.FAILED)
        })
        json.put("render_ms", System.currentTimeMillis() - t2)
        if (r.error != null) return finish(r.error)
        val img = r.outputs[sampler.id] as? Value.Image ?: r.outputs["output"] as? Value.Image ?: return finish("no picture")
        java.io.File(dir, "$tag.png").writeBytes(images.png(img.id) ?: return finish("the picture is gone"))
        finish(null)
    }

    private fun videoModels() {
        val vi = com.abrah.nightmare.npu.VideoInstaller
        val have = vi.installedBytes(ctx)
        val missing = vi.missing(ctx)
        val assets = vi.missingAssets(ctx)
        say(
            "video models: %.2f/%.2f GB".format(have / 1e9, vi.totalBytes / 1e9) +
                "  (${missing.size} graph(s) missing, ${assets.size} host weight(s) missing)"
        )
        if (missing.isNotEmpty()) say("  graphs: ${missing.joinToString()}")
        if (assets.isNotEmpty()) say("  weights: ${assets.joinToString()}")
        if (vi.isComplete(ctx)) say("video: ready")
    }

    /**
     * ⭐⭐ Fetch every missing graph from the public repo.
     *
     * ⚠⚠ **8.5 GB.** `CLAUDE.md` says to check Wi-Fi before a large push and
     * that applies far more here than to an APK; the op reports the plan and
     * the connection before it starts rather than after.
     */
    private suspend fun videoInstall() {
        val vi = com.abrah.nightmare.npu.VideoInstaller
        val missing = vi.missing(ctx)
        val assets = vi.missingAssets(ctx)
        if (missing.isEmpty() && assets.isEmpty()) {
            say("video: already complete. Nothing to download")
            return
        }
        say("video: fetching ${missing.size} graph(s) and ${assets.size} weight file(s)")
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                var lastPct = -1
                vi.install(ctx, { p ->
                    val pct = (p.fraction * 100).toInt()
                    // ⚠ Throttled to whole percent: `fetch` reports per MB and
                    // 8500 log lines is not a progress report.
                    if (pct != lastPct) {
                        lastPct = pct
                        sink.progress(pct to 100)
                        if (pct % 5 == 0) say("  ${p.phase}. $pct%")
                    }
                })
            }.fold(
                onSuccess = { say("video: install complete") },
                onFailure = { say("video install: ${it.message}", bad = true) },
            )
            sink.progress(null)
        }
    }

    private fun npuCanary() {
        val runner = com.abrah.nightmare.npu.QnnRunner(ctx)
        say("npu: ${com.abrah.nightmare.DeviceProbe.caps()}")
        val t0 = System.currentTimeMillis()
        val r = com.abrah.nightmare.npu.NpuCanary.run(ctx, runner)
        val ms = System.currentTimeMillis() - t0
        when (r) {
            is com.abrah.nightmare.npu.NpuCanary.Result.Ok ->
                say("npu canary OK. ${"%.2f".format(r.snrDb)} dB in $ms ms")
            is com.abrah.nightmare.npu.NpuCanary.Result.Unsupported ->
                say("npu canary REFUSED in $ms ms. ${r.detail}", bad = true)
            is com.abrah.nightmare.npu.NpuCanary.Result.Fp16Suspect ->
                say("npu canary ran but fp16 is suspect: ${"%.2f".format(r.snrDb)} dB", bad = true)
            is com.abrah.nightmare.npu.NpuCanary.Result.Inconclusive ->
                say("npu canary inconclusive in $ms ms. ${r.detail}", bad = true)
        }
        say("  downloads allowed: ${r.canDownload}")
        // ⚠ Released, not left resident: this op can be run repeatedly while
        // something else holds memory, and a canary is not worth 58 KB of it.
        runner.releaseAll()
    }

    /**
     * ⭐⭐ The `Text to video` recipe, end to end, with nothing on screen.
     *
     * ⚠⚠ Through the EXECUTOR and the real recipe, not by calling the pipeline
     * directly — the same rule [canvasRun] is built on. An op that drove
     * `Video.generate` itself would prove the port works and prove nothing
     * about the graph the user actually runs: the node's model check, its
     * content-addressed file name, the wire into `video.output` and the poster
     * frame are all things only the graph exercises.
     *
     * ⚠ **No backend is started.** This graph names no context key, which is the
     * property that makes the video path independent of the checkpoint picker;
     * starting a server here would hide a regression in exactly that.
     */
    private suspend fun npuVideo(arg: String?) {
        val ctxDir = com.abrah.nightmare.npu.NpuFiles.ctxDir(ctx)
        val wf0 = com.abrah.nightmare.canvas.textToVideoWorkflow()
        // ⚠ The prompt is overridable so a second run differs visibly; the seed
        // stays whatever the recipe says (0 = roll), because a fixed one here
        // would make every run return the CACHED clip and report success for a
        // pipeline that never ran.
        // ⚠⚠ That is exactly what `seed = 0` ITSELF did until 2026-09-12: the
        // roll happened inside the node, after the cache key had hashed "0", so
        // two runs of this op returned one clip. `runRolled` rolls it now.
        // ⚠ `save = true` is FORCED here and the recipe ships it true as well,
        // so this line is belt and braces rather than an override -- it is what
        // keeps the op honest if the default ever moves back.
        val wf = com.abrah.nightmare.canvas.Workflow(
            wf0.graph.copy(
                nodes = wf0.graph.nodes.map {
                    when {
                        // ⭐ `--es arg "a dog running|12345"` pins the seed, which is
                        // what makes two builds COMPARABLE: without it every run
                        // rolls and no numerical change can be told from a new
                        // seed. Used to prove the phase extraction was identical.
                        it.type == "core.prompt" && !arg.isNullOrBlank() ->
                            it.copy(params = it.params + ("prompt" to arg.substringBefore('|')))
                        // ⚠⚠ BOTH seeded nodes, or pinning one still leaves the
                        // other rolling and the clip is not reproducible.
                        it.type in com.abrah.nightmare.SAMPLER_TYPES &&
                            !arg.isNullOrBlank() &&
                            arg.substringAfter('|', "").isNotBlank() ->
                            it.copy(params = it.params + ("seed" to arg.substringAfter('|')))
                        else -> it
                    }
                }
            ),
            wf0.positions,
        )
        val have = ctxDir.listFiles()?.count { it.isFile } ?: 0
        say("video: $have context binaries in $ctxDir")
        val missing = com.abrah.nightmare.npu.NpuFiles.missing(
            ctx, com.abrah.nightmare.npu.Video.requiredModels()
        )
        if (missing.isNotEmpty()) say("  missing: ${missing.joinToString()}", bad = true)
        val missingAssets = com.abrah.nightmare.npu.NpuFiles.missingAssets(ctx)
        if (missingAssets.isNotEmpty()) say("  missing weights: ${missingAssets.joinToString()}", bad = true)

        val t0 = System.currentTimeMillis()
        val r = runWorkflow(wf, onNode = { n ->
            say("  ${n.id.padEnd(8)} ${n.outcome.name.lowercase().padEnd(7)} " +
                "${n.ms} ms  ${n.detail}", bad = n.outcome == Outcome.FAILED)
        })
        if (r.error != null) {
            say("video: refused. ${r.error}", bad = true)
            return
        }
        val clip = r.outputs["video"] as? Value.Video
        if (clip == null) {
            say("video: the graph produced no clip", bad = true)
            return
        }
        say("video: ${clip.frames} frames ${clip.w}x${clip.h} in " +
            "${(System.currentTimeMillis() - t0) / 1000} s")
        say("  ${clip.path} (${java.io.File(clip.path).length() / 1024} KB)")
        images.get(clip.posterId)?.let { sink.image(it) }
    }

    /**
     * ⭐ The Wan recipes ([com.abrah.nightmare.canvas.wanVideoWorkflow]) headless, through
     * [runWorkflow] like [npuVideo]. `arg` = `prompt|seed|seconds|size|shape`, each optional; an
     * empty seed rolls. The clip is saved to the gallery when it works, so it can be watched.
     */
    private suspend fun wanVideo(arg: String?, i2v: Boolean, type: String? = null, asReference: Boolean = false) {
        val f = arg.orEmpty().split('|')
        fun at(i: Int) = f.getOrNull(i)?.trim().orEmpty()
        // ⭐ A seventh part names a picture in the app's external files (a test image pushed there), so a run never
        // reaches into the user's own gallery; without it, the newest picture the app saved.
        val pushed = at(6).takeIf { it.isNotEmpty() }?.let { java.io.File(ctx.getExternalFilesDir(null), it) }
        if (i2v && pushed != null && !pushed.isFile) return say("wan: no ${pushed.absolutePath}", bad = true)
        // ⚠ A plain path, as the image node takes anything not `content://` (a `file://` uri read as a path: ENOENT).
        val uri = if (i2v) pushed?.absolutePath ?: newestSavedImage() ?: run {
            say("wan: nothing in Pictures/${ImageSaver.FOLDER} yet. Run `save_image` first", bad = true)
            return
        } else null
        val w0 = com.abrah.nightmare.canvas.wanVideoWorkflow(i2v)
        val wan = com.abrah.nightmare.npu.WanVideoNode
        val wf = com.abrah.nightmare.canvas.Workflow(
            w0.graph.copy(
                nodes = w0.graph.nodes.map { n ->
                    when {
                        n.type == "core.prompt" && at(0).isNotEmpty() -> n.copy(params = n.params + ("prompt" to at(0)))
                        n.type == "core.image" && uri != null -> n.copy(params = n.params + ("uri" to uri))
                        n.type == wan.name -> n.copy(
                            type = type ?: n.type,
                            inputs = if (asReference) n.inputs.mapKeys { (k, _) -> if (k == "image") com.abrah.nightmare.npu.H3Node.REFERENCE else k } else n.inputs,
                            params = n.params + listOfNotNull(
                                at(1).takeIf { it.isNotEmpty() }?.let { "seed" to it },
                                at(2).takeIf { it.isNotEmpty() }?.let { "seconds" to it },
                                // ⚠ `WxH` (`480x832`); the node's own grid and area cap apply.
                                *at(3).split('x').takeIf { it.size == 2 }?.let { (w, h) ->
                                    arrayOf("width" to w.trim(), "height" to h.trim())
                                }.orEmpty(),
                                // ⭐ The LoRA picker's value (`name.safetensors@0.8`, `LoraSpec`), as the node stores it.
                                at(4).takeIf { it.isNotEmpty() }?.let { com.abrah.nightmare.SdSampler.LORAS to it },
                                // ⭐ An eighth part `smooth`: Smooth motion on ([com.abrah.nightmare.npu.FrameInterp]).
                                ("true").takeIf { at(7) == wan.SMOOTH }?.let { wan.SMOOTH to it },
                                // ⭐ Parts ([com.abrah.nightmare.npu.WanParts]): a ninth part the count, a tenth `0` for Keep
                                // colours off, an eleventh the part prompts with `~` between lines.
                                at(8).takeIf { it.isNotEmpty() }?.let { com.abrah.nightmare.npu.WanParts.PARTS to it },
                                ("false").takeIf { at(9) == "0" }?.let { com.abrah.nightmare.npu.WanParts.KEEP_COLOURS to it },
                                at(10).takeIf { it.isNotEmpty() }?.let { com.abrah.nightmare.npu.WanParts.PART_PROMPTS to it.replace('~', '\n') },
                            ),
                        )
                        else -> n
                    }
                }
            ),
            w0.positions,
        ).let { fitWanFrame(it, uri) }
        // ⭐ A sixth part names a `bench` record (the speed table): `bench/<tag>.mp4`, `.json`, then `.done`.
        val tag = at(5)
        val spec = wf.graph.nodes.firstNotNullOfOrNull { com.abrah.nightmare.npu.WanVideoNode.specOf(it) } ?: ModelCatalog.WAN22
        val benchDir = java.io.File(ctx.getExternalFilesDir(null), "bench").apply { mkdirs() }
        fun benchDone(error: String?, extra: org.json.JSONObject.() -> Unit = {}) {
            if (tag.isEmpty()) return
            val j = org.json.JSONObject().put("tag", tag).put("model", spec.id).put("app", BuildConfig.VERSION_NAME)
                .put("prompt", at(0)).put("error", error ?: org.json.JSONObject.NULL)
            wf.graph.nodes.firstOrNull { it.type in com.abrah.nightmare.WAN_TYPES }?.let { n -> j.put("params", org.json.JSONObject(n.params)) }
            j.extra()
            java.io.File(benchDir, "$tag.json").writeText(j.toString(2))
            java.io.File(benchDir, "$tag.done").writeText(if (error == null) "ok" else "error")
        }
        val tb = System.currentTimeMillis()
        if (!ensureBackendFor(wf.graph)) {
            say("wan: the backend did not start", bad = true)
            benchDone("no backend")
            return
        }
        val backendMs = System.currentTimeMillis() - tb
        say("wan: ${spec.label} ${if (spec.installed(ctx)) "installed" else "MISSING: ${spec.missing(ctx).joinToString()}"}, " +
            "engine ${if (DitEngine.isInstalled(ctx)) "installed" else "MISSING"}")
        val t0 = System.currentTimeMillis()
        val r = runWorkflow(wf, onNode = { n ->
            say("  ${n.id.padEnd(8)} ${n.outcome.name.lowercase().padEnd(7)} " +
                "${n.ms} ms  ${n.detail}", bad = n.outcome == Outcome.FAILED)
        })
        val renderMs = System.currentTimeMillis() - t0
        if (r.error != null) {
            say("wan: refused. ${r.error}", bad = true)
            benchDone("refused: ${r.error}")
            return
        }
        val clip = r.outputs["video"] as? Value.Video
        if (clip == null) {
            say("wan: the graph produced no clip", bad = true)
            benchDone("no clip")
            return
        }
        say("wan: ${clip.frames} frames ${clip.w}x${clip.h} in ${(System.currentTimeMillis() - t0) / 1000} s")
        if (tag.isNotEmpty()) {
            java.io.File(clip.path).copyTo(java.io.File(benchDir, "$tag.mp4"), overwrite = true)
            benchDone(null) {
                put("frames", clip.frames).put("width", clip.w).put("height", clip.h)
                    .put("backend_ms", backendMs).put("render_ms", renderMs).put("started_at", t0)
            }
        }
        say("  ${clip.path} (${java.io.File(clip.path).length() / 1024} KB)")
        com.abrah.nightmare.npu.VideoWriter.publish(ctx, java.io.File(clip.path), "wan_${System.currentTimeMillis()}.mp4") {
            say("  $it")
        }
        images.get(clip.posterId)?.let { sink.image(it) }
    }

    /**
     * ⭐ Two Wan clips, the second started from the first's `last_frame` with its own prompt: the
     * chaining a user wires in advanced view (GitHub #23). Both clips land in Movies/Nightmare, so
     * clip A's last frame can be compared with clip B's first.
     */
    private suspend fun wanChain(arg: String?) {
        val f = arg.orEmpty().split('|')
        val wan = com.abrah.nightmare.npu.WanVideoNode
        val params = buildMap {
            put("seed", "42")
            put("seconds", f.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() } ?: "1")
            f.getOrNull(0)?.split('x')?.takeIf { it.size == 2 }?.let { (w, h) -> put("width", w.trim()); put("height", h.trim()) }
        }
        val g = Graph(
            listOf(
                Node("p1", "core.prompt", mapOf("prompt" to "a red fox trotting through a snowy pine forest", "negative" to "")),
                Node("a", wan.name, params, mapOf("prompt" to Source("p1"))),
                Node("p2", "core.prompt", mapOf("prompt" to "the fox stops and looks straight at the camera", "negative" to "")),
                Node("b", wan.name, params, mapOf("prompt" to Source("p2"), "image" to Source("a", wan.LAST_FRAME))),
            )
        )
        if (!ensureBackendFor(g)) {
            say("wan_chain: the backend did not start", bad = true)
            return
        }
        val t0 = System.currentTimeMillis()
        val r = runWorkflow(com.abrah.nightmare.canvas.Workflow(g, emptyMap()), onNode = { n ->
            say("  ${n.id.padEnd(8)} ${n.outcome.name.lowercase().padEnd(7)} ${n.ms} ms  ${n.detail}", bad = n.outcome == Outcome.FAILED)
        })
        if (r.error != null) {
            say("wan_chain: refused. ${r.error}", bad = true)
            return
        }
        for (id in listOf("a", "b")) {
            val clip = r.outputs[id] as? Value.Video ?: run { say("wan_chain: $id made no clip", bad = true); return }
            say("wan_chain: $id ${clip.frames} frames ${clip.w}x${clip.h}")
            com.abrah.nightmare.npu.VideoWriter.publish(ctx, java.io.File(clip.path), "wanchain_${id}_$t0.mp4") { say("  $it") }
        }
        say("wan_chain: done in ${(System.currentTimeMillis() - t0) / 1000} s")
    }

    /**
     * ⚠ The whole photo centred at the clip's shape, as the canvas fits a new picture
     * ([com.abrah.nightmare.canvas.refitToAspect]). Without it the default whole-picture rect
     * is STRETCHED to the clip: a portrait photo came out squeezed into 832x480.
     */
    /** ⭐ The Motion transfer flow, headless: what a person builds with the picker and the Video node. */
    private suspend fun wanMotion(arg: String?) {
        val f = arg.orEmpty().split('|')
        fun at(i: Int) = f.getOrNull(i)?.trim().orEmpty()
        val picture = newestSavedImage() ?: run {
            say("wan_motion: nothing in Pictures/${ImageSaver.FOLDER} yet", bad = true)
            return
        }
        if (at(0).isEmpty()) { say("wan_motion: needs a video path", bad = true); return }
        val w0 = com.abrah.nightmare.canvas.motionTransferWorkflow()
        val fun0 = com.abrah.nightmare.npu.WanFunNode
        val wf = w0.copy(
            graph = w0.graph.copy(
                nodes = w0.graph.nodes.map { n ->
                    when (n.type) {
                        "core.image" -> n.copy(params = n.params + ("uri" to picture))
                        com.abrah.nightmare.npu.LoadVideoNode.name -> n.copy(params = n.params + ("uri" to at(0)))
                        fun0.name -> n.copy(
                            params = n.params + listOfNotNull(
                                at(1).takeIf { it.isNotEmpty() }?.let { com.abrah.nightmare.npu.WanVideoNode.MOTION_MODE to it },
                                *at(2).split('x').takeIf { it.size == 2 }?.let { (w, h) ->
                                    arrayOf("width" to w.trim(), "height" to h.trim())
                                }.orEmpty(),
                                // ⭐ The window: "1.5-3.5" (seconds into the video), or "2" = 0 to 2.
                                *at(3).takeIf { it.isNotEmpty() }?.let { t ->
                                    val (s, e) = if ('-' in t) t.split('-', limit = 2) else listOf("0", t)
                                    arrayOf(com.abrah.nightmare.npu.WanFun.START to s.trim(), com.abrah.nightmare.npu.WanFun.END to e.trim())
                                }.orEmpty(),
                                at(4).takeIf { it.isNotEmpty() }?.let { "seed" to it },
                                // ⭐ Any other knob: "motion_fps=12;follow=false;smooth=true".
                                *at(5).split(';').mapNotNull { kv ->
                                    kv.split('=', limit = 2).takeIf { it.size == 2 }?.let { (k, v) -> k.trim() to v.trim() }
                                }.toTypedArray(),
                            ),
                        )
                        else -> n
                    }
                }
            ),
        )
        if (!ensureBackendFor(wf.graph)) {
            say("wan_motion: the backend did not start", bad = true)
            return
        }
        val spec = ModelCatalog.WAN22_FUN
        say("wan_motion: ${spec.label} ${if (spec.installed(ctx)) "installed" else "MISSING: ${spec.missing(ctx).joinToString()}"}")
        val t0 = System.currentTimeMillis()
        val r = runWorkflow(wf, onNode = { n ->
            say("  ${n.id.padEnd(8)} ${n.outcome.name.lowercase().padEnd(7)} ${n.ms} ms  ${n.detail}", bad = n.outcome == Outcome.FAILED)
        })
        if (r.error != null) { say("wan_motion: refused. ${r.error}", bad = true); return }
        val clip = r.outputs["motion"] as? Value.Video ?: run { say("wan_motion: no clip", bad = true); return }
        say("wan_motion: ${clip.frames} frames ${clip.w}x${clip.h} in ${(System.currentTimeMillis() - t0) / 1000} s")
        com.abrah.nightmare.npu.VideoWriter.publish(ctx, java.io.File(clip.path), "wan_motion_${System.currentTimeMillis()}.mp4") { say("  $it") }
    }

    private fun fitWanFrame(wf: com.abrah.nightmare.canvas.Workflow, uri: String?): com.abrah.nightmare.canvas.Workflow {
        uri ?: return wf
        val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        (if (uri.startsWith("content://")) ctx.contentResolver.openInputStream(android.net.Uri.parse(uri))
        else java.io.FileInputStream(uri))?.use {
            android.graphics.BitmapFactory.decodeStream(it, null, o)
        }
        if (o.outWidth <= 0 || o.outHeight <= 0) return wf
        val wan = com.abrah.nightmare.npu.WanVideoNode
        return wf.copy(graph = wf.graph.copy(nodes = wf.graph.nodes.map { n ->
            // ⚠ Every Wan type: the 14B's node (`WanA14Node`, renamed above) was skipped and kept the default crop.
            if (n.type !in com.abrah.nightmare.WAN_TYPES) return@map n
            val (w, h) = wan.sizeOf(com.abrah.nightmare.applyDefaults(wan.widgets, n), wan.profileOf(n.type, wan.deviceArch()))
            val r = com.abrah.nightmare.canvas.refitToAspect(
                com.abrah.nightmare.canvas.cropRectOf(n), o.outWidth, o.outHeight, w.toFloat() / h,
            )
            n.copy(params = n.params + r.asParams().toMap())
        }))
    }

    // ---- models ----------------------------------------------------------

    /**
     * The context-key params every backend node in a harness FIXTURE carries.
     *
     * ⚠⚠ These were `"width" to "512", "height" to "512"` written out eleven
     * times, which was correct while every model was SD 1.5 and became a trap
     * the moment SDXL landed: `--type sdxl` forces 1024 inside the backend's
     * request parser whatever the client sends, so a fixture asking for 512
     * samples at 1024 and then asks `/vae_decode` for a 512 picture out of a
     * 1024 latent. The op does not report "the fixture is wrong"; it reports a
     * size error, or decodes plausible garbage, and both read as a bug in
     * whatever the op was actually testing.
     *
     * ⇒ The size comes from the model, exactly as it does for a real node.
     */
    private fun ctxKey(extra: Map<String, String> = emptyMap()): Map<String, String> {
        // ⚠ The SELECTED size, not the model's native one. Once resolution is a
        // live knob those differ, and a fixture pinned to native would launch
        // the backend at the user's size and then ask it for the model's -- the
        // exact mismatch this function was written to stop.
        val res = SelectedModel.res
        return mapOf(
            "model" to SelectedModel.id,
            "width" to res.width.toString(),
            "height" to res.height.toString(),
        ) + extra
    }

    /**
     * ⚠ Deliberately FEWER steps than a real render (the node default is 20).
     * These ops answer "did the pipeline run, cache and return the right
     * shapes", never "is the picture good" -- and a diagnostic that takes three
     * times as long to prove the same thing is a worse diagnostic.
     *
     * ⚠⚠ So do NOT read a harness render as a quality sample. At 8 steps SDXL
     * produces rainbow speckle, which is undercooking rather than breakage:
     * measured on device 2026-09-09, 8/20/30 steps at one seed.
     */
    private val FIXTURE_STEPS = "8"

    /**
     * ⭐ Re-reads the models directory for imported checkpoints.
     *
     * ⚠ The headless counterpart of opening the Models tab. A directory pushed
     * over adb while the app was already running is invisible until something
     * scans, and `--es op models` alone would report it absent — which reads as
     * a broken push rather than a stale catalogue.
     */
    fun scanModels() {
        val found = CustomModels.scan(ctx)
        if (found.isEmpty()) {
            say("no imported models in ${ModelCatalog.root(ctx)}")
            return
        }
        say("imported models: ${found.size}")
        for (spec in found) {
            val missing = spec.missing(ctx)
            // ⚠ Says the family it was INFERRED as. That is the one thing worth
            // checking by eye after an import: everything downstream -- the
            // backend `--type`, the render size, the context key -- follows from
            // it, and a wrong answer here is the silent-wrong-size failure.
            // ⚠⚠ The SCHEDULER is on this line because it is invisible
            // everywhere else and it decides what the pictures look like. A
            // distilled checkpoint rendered under the backend's `dpm` default
            // is coherent and *bad*, which reads as a poor conversion rather
            // than as a setting -- measured 2026-09-10. `config.json` is the
            // only thing that can change it and this is the only place that
            // says whether it was read.
            say(
                "  ${spec.id.padEnd(20)} ${spec.family.label} ${spec.native} " +
                    "sched=${spec.scheduler}  " +
                    if (missing.isEmpty()) {
                        "ok  ${spec.bytesOnDisk(ctx) shr 20} MB"
                    } else {
                        "INCOMPLETE. Missing ${missing.joinToString()}"
                    },
            )
            if (spec.label != spec.id) say("       label \"${spec.label}\" (from config.json)")
        }
    }

    /**
     * ⭐ Installs every zip in `files/models-inbox/`.
     *
     * ⚠ Blocking and gigabytes, exactly like [installModel] -- the service
     * holds the op for its whole duration because the harness has no other way
     * to keep the process alive.
     *
     * ⚠⚠ Deliberately the inbox pattern rather than a path argument: it is the
     * same shape as `plugins-inbox` (`notes/HANDOFF.md` §5), it needs no SAF
     * picker and no screen, and the app can read it without the storage
     * permissions an arbitrary path would need.
     */
    suspend fun importModels() {
        val inbox = CustomModels.inbox(ctx)
        say("importing from $inbox")
        val lines = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            CustomModels.importInbox(ctx)
        }
        if (lines.isEmpty()) {
            // ⚠ Names the directory and the extensions. The likely mistakes are
            // pushing to the models dir instead, and pushing an unzipped tree.
            // ⚠⚠ A DiT `.safetensors` carries its family in the name, because
            // the file cannot say ([CustomModels.importInbox]).
            say(
                "nothing to import. Put a .zip, or <name>.flux2/.zimage.safetensors, in $inbox",
                bad = true,
            )
            return
        }
        for (line in lines) say("  $line", bad = line.startsWith("FAIL"))
        listModels()
    }

    /**
     * ⭐ `--es arg "<file name in Downloads>|<name>[|<family>]"`: the Models "+" import of a DiT checkpoint as a person
     * makes it, from a `content://` stream ([CustomModels.importDit], the breadcrumb included), not the inbox's file
     * path. For the MOSS bf16 imports that crashed the app at Import (Telegram, GitHub #77, 2026-10-31).
     */
    private suspend fun importUri(arg: String?) {
        val parts = arg.orEmpty().split('|')
        val file = parts.getOrNull(0)?.takeIf { it.isNotBlank() } ?: return say("model_import_uri: <file in Downloads>|<name>[|family]", bad = true)
        val name = parts.getOrNull(1)?.takeIf { it.isNotBlank() } ?: file.substringBeforeLast('.')
        val family = parts.getOrNull(2)?.let { f -> Family.entries.firstOrNull { it.name.equals(f, true) } }
        // ⚠ The files table, not the Downloads view: a file adb or curl put there is in the first only.
        val files = android.provider.MediaStore.Files.getContentUri("external")
        val uri = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            ctx.contentResolver.query(
                files, arrayOf(android.provider.MediaStore.MediaColumns._ID),
                "${android.provider.MediaStore.MediaColumns.DISPLAY_NAME}=?", arrayOf(file), null,
            )?.use { c -> if (c.moveToFirst()) android.content.ContentUris.withAppendedId(files, c.getLong(0)) else null }
        } ?: return say("model_import_uri: $file is not in MediaStore (scan it first)", bad = true)
        say("importing $uri as $name (${family ?: "family from the file"})")
        val t0 = System.currentTimeMillis()
        var lastPct = -1L
        try {
            val spec = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                CustomModels.importDit(
                    ctx, name, family,
                    open = { ctx.contentResolver.openInputStream(uri) ?: throw java.io.IOException("cannot read $uri") },
                    onProgress = { p ->
                        CrashReport.mark(ctx, "downloading $name")
                        val pct = if (p.total > 0) p.done * 100 / p.total else -1
                        if (pct / 10 != lastPct / 10) { lastPct = pct; say("  ${p.phase} ${if (pct >= 0) "$pct%" else "${p.done shr 20} MB"}") }
                    },
                )
            }
            say("imported ${spec.id} in ${(System.currentTimeMillis() - t0) / 1000} s, missing: ${spec.missing(ctx).joinToString().ifEmpty { "none" }}")
        } catch (e: Throwable) {
            say("model_import_uri FAILED: $e", bad = true)
            android.util.Log.e("Harness", "model_import_uri", e)
            if (e is Error) throw e
        } finally {
            CrashReport.clear(ctx)
        }
    }

    /** What the catalog holds, and what is actually on disk. */
    fun listModels() {
        say("selected: ${SelectedModel.id}")
        for (spec in ModelCatalog.all) {
            val missing = spec.missing(ctx)
            val state = when {
                missing.isEmpty() -> "installed  ${spec.bytesOnDisk(ctx) shr 20} MB"
                // ⚠ The app's own rule ([ModelSpec.partial]): nothing in its folder. Counting missing files
                // called a model PARTIAL when its only files were lent by another (1.6.348, `docs/ALPHA.md` §2).
                !spec.partial(ctx) -> "absent"
                // ⚠ A DISTINCT state, and the one worth naming: a directory
                // holding some of the files reads as "installed" to anything
                // that only checks the directory exists, and then fails at
                // launch with a path.
                else -> "PARTIAL. Missing ${missing.joinToString()}"
            }
            // ⚠ Wide enough for the longest id in the catalogue --
            // `sdxl_cyberrealistic` is 19 characters, and a column that only
            // fits SD 1.5's names makes every SDXL row ragged. ⚠ An imported id
            // is the user's directory name and can be any length; it ruins the
            // column rather than the meaning, so it is not worth padding for.
            //
            // ⚠⚠ Imported rows are TAGGED. Their family and resolution were
            // inferred from the files rather than published by us, so a reader
            // comparing this list against the catalogue needs to know which
            // rows are claims and which are facts.
            val tag = if (spec.isCustom) "  [imported ${spec.family.label}]" else ""
            say("  ${spec.id.padEnd(20)} ${state}$tag")
        }
    }

    /**
     * ⚠ Blocking, and it is a ~1 GB download. The service holds the op for its
     * whole duration by design -- the harness has no other way to keep the
     * process alive, and a detached install would be killed with the app.
     */
    suspend fun installModel(id: String?) {
        val spec = ModelCatalog.byId(id ?: "")
        if (spec == null) {
            say("model_install needs --es arg <id>; have ${ModelCatalog.all.joinToString { it.id }}", bad = true)
            return
        }
        if (spec.installed(ctx)) {
            // ⭐⭐ Weights present is not "installed" for a DiT family: the
            // engine that runs them is a separate download since 1.5.502, and
            // an app update takes the old APK-shipped copy away. ⚠ Without
            // this the op reports "already installed" about a model that
            // cannot launch — which is exactly what it did on the first run
            // after the 1.5.502 update, with both DiT checkpoints on disk.
            // The UI reaches the same fetch through `MissingModel.Engine`.
            if (spec.isDit && !DitEngine.isInstalled(ctx)) {
                say("${spec.id} has its weights but not ${DitEngine.LABEL} " +
                    "(${DitEngine.BYTES shr 20} MB). Fetching that")
                try {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        DitEngine.install(ctx, onProgress = {})
                    }
                    say("  ok   engine installed, ${DitEngine.bytesOnDisk(ctx) shr 20} MB on disk")
                } catch (e: Exception) {
                    say("  engine install FAILED. ${e.message}", bad = true)
                }
                return
            }
            say("${spec.id} is already installed")
            return
        }
        val build = spec.buildFor(DeviceProbe.caps())
        if (build == null) {
            say("${spec.id} has no build this device can load " +
                "(arch ${DeviceProbe.caps().arch}, needs ${spec.builds.minOf { it.minArch }}; " +
                "RAM ${DeviceProbe.caps().ramBytes shr 20} MB, needs " +
                "${spec.ramNeeded(DeviceProbe.caps()) shr 20} MB)", bad = true)
            return
        }
        say("installing ${spec.label} ${build.tier} (${build.bytes shr 20} MB)")
        val t0 = System.nanoTime()
        var lastPct = -1
        val job = kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job]
        // ⭐ The CPU stays awake as it does for a download the app starts ([HarnessViewModel.installing]).
        RunWakeLock.begin(ctx)
        try {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                ModelInstaller.install(ctx, spec, build, isCancelled = { job?.isActive == false }, onProgress = { p ->
                    // ⚠ Logged per 10%, not per megabyte: logcat drops lines
                    // under flood, and the dropped ones are the interesting end.
                    val pct = (p.fraction * 100).toInt() / 10 * 10
                    if (p.total > 0 && pct != lastPct) {
                        lastPct = pct
                        say("  ${p.phase}: $pct%")
                    }
                })
            }
            val secs = (System.nanoTime() - t0) / 1_000_000_000
            say("  ok   ${spec.id} installed in ${secs}s, ${spec.bytesOnDisk(ctx) shr 20} MB on disk")
        } catch (e: Exception) {
            say("  install FAILED. ${e.message}", bad = true)
        } finally {
            RunWakeLock.end()
        }
    }

    fun deleteModel(id: String?) {
        val spec = ModelCatalog.byId(id ?: "")
        if (spec == null) { say("model_delete needs --es arg <id>", bad = true); return }
        try {
            val kept = ModelInstaller.delete(ctx, spec)
            say("deleted ${spec.id}" + SharedFiles.keptNote(kept))
            // ⚠ The selection moves with it, as the Models screen's delete does ([HarnessViewModel.deleteModel]).
            if (SelectedModel.id == spec.id) {
                (ModelCatalog.installed(ctx).firstOrNull { it.id != spec.id } ?: ModelCatalog.byId(V1_MODEL))
                    ?.let { SelectedModel.set(ctx, it.id); say("selected ${it.id}") }
            }
        } catch (e: Exception) {
            say("delete refused. ${e.message}", bad = true)
        }
    }

    suspend fun useModel(id: String?) {
        val spec = ModelCatalog.byId(id ?: "")
        if (spec == null) { say("model_use needs --es arg <id>", bad = true); return }
        if (!spec.installed(ctx)) {
            say("${spec.id} is not installed. Missing ${spec.missing(ctx).joinToString()}", bad = true)
            return
        }
        val was = SelectedModel.id
        SelectedModel.set(ctx, spec.id)
        say("selected ${spec.id}")
        // ⚠⚠ A running backend was launched with `--model_dir` for the OLD
        // model and does not reload. Leaving it up renders every later graph
        // against the model just switched AWAY from -- silently, because a
        // node's `model` param only feeds the context key and is never compared
        // with what the server is actually holding.
        // ⚠ The UI path does this too (`HarnessViewModel.selectModel`); the two
        // front ends share this file precisely so they cannot drift, and this
        // op having omitted it was that drift.
        if (was != spec.id && Backend.probe("/health").code == 200) {
            say("  stopping the backend. It was launched for $was")
            stopBackend()
        }
        // ⚠ It does NOT retarget the canvas, where `HarnessViewModel.selectModel`
        // does. Not drift: this op has no canvas -- it runs in a service with no
        // window, and the open graph is a view-model field. The divergence it
        // leaves is self-healing, because the next restore adopts the model the
        // GRAPH names (`adoptGraphModel`) rather than the one this set.
    }

    /**
     * ⭐ What sizes the selected model can serve, and which one is chosen.
     *
     * ⚠ Discovered from the patch files on disk
     * ([ModelSpec.availableResolutions]), so this op is also how you find out
     * that an archive shipped fewer patches than expected -- the row simply is
     * not there, and nothing else would say so.
     */
    fun listResolutions() {
        val spec = SelectedModel.spec
        if (spec.fixedCanvas) {
            say("${spec.label} renders a fixed ${spec.native} and crops to shape:")
            for (a in ModelCatalog.ASPECTS) {
                val t = ModelCatalog.aspectTarget(a, spec.native) ?: spec.native
                say("  ${a.padEnd(5)} $t")
            }
            return
        }
        // ⭐⭐ A DiT family serves a GRID, not a list of patch files — there is
        // no file to report present or missing, and 625 rows is not a listing.
        if (spec.isDit) {
            say("${spec.label} renders ${spec.sizesServedText(ctx)}, on either edge")
            say("  * ${SelectedModel.res}")
            return
        }
        val all = spec.availableResolutions(ctx)
        say("${spec.label}: ${all.size} resolution${if (all.size == 1) "" else "s"}")
        for (r in all) {
            val patch = r.patchName?.let { n ->
                if (java.io.File(spec.dir(ctx), n).exists()) n else "$n MISSING"
            } ?: "base unet.bin"
            say("  ${if (r == SelectedModel.res) "*" else " "} ${r.toString().padEnd(9)} $patch")
        }
    }

    /**
     * ⚠ Takes `WxH` — `--es arg 768x512`. It sets the selection and stops a
     * backend launched for another size, exactly as [useModel] does for a
     * model; the size is the same kind of launch-bound field.
     */
    suspend fun useResolution(arg: String?) {
        val want = arg?.let { Res.fromLabel(it) }
        if (want == null) { say("res_use needs --es arg <WxH>, e.g. 768x512", bad = true); return }
        val spec = SelectedModel.spec
        if (!spec.serves(ctx, want)) {
            say("${spec.label} cannot render $want. It serves ${spec.sizesServedText(ctx)}", bad = true)
            return
        }
        val was = SelectedModel.res
        SelectedModel.setRes(ctx, want)
        say("resolution $want")
        // ⚠ Same reasoning as [useModel]: `--patch` binds at launch, so a
        // process started at the old size will not reload into the new one.
        if (was != want && Backend.probe("/health").code == 200) {
            say("  stopping the backend. It was launched at $was")
            stopBackend()
        }
    }

    suspend fun health() {
        val r = Backend.probe("/health")
        when {
            r.code == 200 -> {
                sink.backend(BackendState.UP)
                say("/health 200 in ${r.millis} ms")
            }
            r.code == -1 -> {
                sink.backend(BackendState.DOWN)
                say("/health unreachable after ${r.millis} ms. ${r.body}", bad = true)
                say("  no backend on :${Backend.PORT}. Stage and launch one first.", bad = true)
            }
            else -> {
                // ⚠ A reachable server answering non-200 is a DIFFERENT finding
                // from an absent one, and collapsing them hides which it was.
                sink.backend(BackendState.UP)
                say("/health ${r.code} in ${r.millis} ms. Reachable but unhappy", bad = true)
            }
        }
    }

    suspend fun encodeText() {
        when (val r = Ops.encodeText("a cat on grass", "blurry, lowres")) {
            is Ops.Result.Ok -> {
                val c = r.value
                sink.backend(BackendState.UP)
                say("encode_text ${c.serverMs} ms (wire ${c.wireMs} ms)")
                say("  ${c.handle}  ${c.seqLen}x${c.hiddenDim}")
                // ⚠ Both hashes, because they answer different questions: neg is
                // constant across these calls, pos is not. Showing one would
                // make an unchanged encoder indistinguishable from a working
                // one -- which is exactly how this check was wrong twice on the
                // backend side (backend-patches/README.md).
                say("  neg ${c.negHash}  pos ${c.posHash}")
            }
            is Ops.Result.Err -> {
                say("encode_text FAILED http ${r.code}", bad = true)
                say("  ${r.body.take(180)}", bad = true)
            }
        }
    }

    suspend fun vaeDecode() {
        val s = seed++
        when (val r = Ops.vaeDecode(seed = s)) {
            is Ops.Result.Ok -> {
                val d = r.value
                sink.backend(BackendState.UP)
                val bmp = BitmapFactory.decodeByteArray(d.png, 0, d.png.size)
                if (bmp == null) {
                    // ⚠ A PNG that will not decode is a real outcome, not a
                    // reason to show nothing. Silence here would look identical
                    // to a backend that never answered.
                    say("vae_decode returned ${d.png.size} B that BitmapFactory " +
                        "refused to decode", bad = true)
                } else {
                    sink.image(bmp)
                    say("vae_decode seed $s. ${d.serverMs} ms (wire ${d.wireMs} ms)")
                    say("  ${bmp.width}x${bmp.height}  ${d.png.size} B  sha ${d.rgbSha}")
                }
            }
            is Ops.Result.Err -> {
                say("vae_decode FAILED http ${r.code}", bad = true)
                say("  ${r.body.take(180)}", bad = true)
            }
        }
    }

    /**
     * sample() -> latent handle -> vae_decode -> pixels, with the sampler's
     * progress arriving live.
     *
     * ⭐ The verdict below is the point of the op. Every frame of a buffered
     * response is byte-identical to a streamed one, so "we got 22 progress
     * events" proves nothing about streaming. What separates them is WHEN the
     * first one landed, and the control is the server's own render time: a
     * first frame at ~5% of it streamed, a first frame at ~100% of it did not.
     */
    suspend fun sample() {
        val steps = 20
        say("sample: $steps steps, seed $sampleSeed. Streaming")
        val s = when (val r = Ops.sample(
            prompt = "a cat on grass",
            negative = "blurry, lowres",
            steps = steps,
            seed = sampleSeed,
            onProgress = { p ->
                // ⚠ Called from the IO dispatcher. Compose snapshot state is
                // safe to write off the main thread; the recomposition it
                // schedules is not this coroutine's problem.
                sink.progress(p.step to p.total)
            },
        )) {
            is Ops.Result.Err -> {
                sink.progress(null)
                say("sample FAILED http ${r.code}", bad = true)
                say("  ${r.body.take(180)}", bad = true)
                return
            }
            is Ops.Result.Ok -> r.value
        }
        sink.progress(null)
        sink.backend(BackendState.UP)
        say("sample ${s.serverMs} ms (wire ${s.wireMs} ms). ${s.handle}")
        say("  latent_sha ${s.latentSha}  ${s.progressEvents} progress frames")
        say("  first frame +${s.firstProgressMs} ms, last +${s.lastProgressMs} ms")
        if (s.firstProgressMs in 0 until s.serverMs / 2) {
            say("  STREAMED: progress led the result by ${s.serverMs - s.firstProgressMs} ms")
        } else {
            // Not thrown, because the render itself succeeded. A buffered
            // stream is a transport finding, and calling it a sample failure
            // would send the next session to look in the wrong place.
            say("  BUFFERED? first frame at +${s.firstProgressMs} ms of a " +
                "${s.serverMs} ms render. The client is not streaming", bad = true)
        }

        // The other half of the graph. A handle that cannot be decoded is a
        // handle that proves nothing, so the op does not stop at the latent.
        when (val d = Ops.vaeDecode(latentHandle = s.handle)) {
            is Ops.Result.Ok -> {
                val bmp = BitmapFactory.decodeByteArray(d.value.png, 0, d.value.png.size)
                if (bmp == null) {
                    say("decode returned ${d.value.png.size} B that BitmapFactory " +
                        "refused", bad = true)
                } else {
                    sink.image(bmp)
                    say("vae_decode ${d.value.serverMs} ms. ${bmp.width}x${bmp.height} " +
                        "sha ${d.value.rgbSha}")
                    // ⭐ And LOOK at it. graph_smoke.sh exists because a random
                    // latent decodes just as deterministically as a sampled one
                    // (backend-patches/README.md); only the picture tells them
                    // apart, and this puts it on the screen.
                    say("  ^ that image is the check. A cat, not beige blobs")
                }
            }
            is Ops.Result.Err -> {
                say("vae_decode(handle) FAILED http ${d.code}", bad = true)
                say("  ${d.body.take(180)}", bad = true)
            }
        }
    }

    /**
     * Every node type the canvas can draw, plugins included.
     *
     * ⚠ Touching this builds the plugin host, which creates a QuickJS runtime.
     * That is why the canvas screen is opened deliberately rather than being
     * the app's first screen.
     */
    fun nodeTypes(): Map<String, NodeType> = try {
        if (withHeld) plugins.types + SdSampler.HELD.associateBy { it.name } else plugins.types
    } catch (e: LinkageError) {
        // ⚠ No plugin engine (libnmjs.so did not load — a JVM test, or a broken
        // install): the built-in nodes still work, and the canvas must not die
        // for want of plugins. `ResultsFullscreenTest` composes the real screen.
        android.util.Log.w("HarnessOps", "plugin runtime unavailable. Built-in nodes only", e)
        NODE_TYPES
    }

    /**
     * Run a workflow, reporting each node as it settles.
     *
     * ⭐ The ONE path a graph runs by. The canvas's Run button and the headless
     * `canvas_run` op both call this, so a device report from either is
     * comparable — a screen with its own private run path would drift from the
     * check meant to verify it.
     */
    suspend fun runWorkflow(
        workflow: com.abrah.nightmare.canvas.Workflow,
        onNode: (NodeRun) -> Unit = {},
        onProgress: (String, Int, Int) -> Unit = { _, _, _ -> },
        /** ⭐ Which node is being reached — what the canvas's run log names. */
        onStart: (String, String) -> Unit = { _, _ -> },
        /** ⭐ A node narrating itself while it runs. [com.abrah.nightmare.NodeCtx.log]. */
        onLog: (String, String) -> Unit = { _, _ -> },
        /** ⭐ A node telling the person something. [com.abrah.nightmare.NodeCtx.note]. */
        onWarn: (String, String) -> Unit = { _, _ -> },
        /** ⭐ Which phase a node's progress is ([Ops.Progress.phase]). */
        onPhase: (String, String?) -> Unit = { _, _ -> },
        /** ⭐ A node's value as it lands ([Executor.run]'s `onValue`): an Output's early preview. */
        onValue: (String, Value) -> Unit = { _, _ -> },
        /** ⭐ TG-046: a sampler's picture forming ([Executor.run]'s `onPreview`). */
        onPreview: (String, ByteArray) -> Unit = { _, _ -> },
        /**
         * ⭐ Seeds to use THIS run instead of rolling, by node: `seed`, `fix_seed` and `subseed` (the Output node's Apply now,
         * which reruns on the last run's seeds so only the Output step works). Reported as rolled, so the run bar's
         * locks still find them; never written into the flow.
         */
        pinned: Map<String, Map<String, String>> = emptyMap(),
        /** ⚠ A batch over seeds: the next Run rolls new ones, so nothing it leaves can be carried on ([com.abrah.nightmare.npu.RunResume]). */
        freshNextTime: Boolean = false,
        /** ⭐ What the nodes say of themselves, by class ([Said]). */
        onSaid: (String, Said) -> Unit = { _, _ -> },
        /** ⭐ Each sampler's fixed prompt for THIS run, by node ([PromptPrefix.of]); null: as they are when it renders. */
        fixed: Map<String, String>? = null,
        /** ⭐ Every node is done. ⚠ Before the model is let go, which takes seconds and is not the run. */
        onDone: (GraphRun) -> Unit = {},
    ): GraphRun {
        // ⭐ In use for the whole run, so an out-of-sight release waits for it
        // ([BackendIdle]) — and `finally`, so a failed run still ends the use.
        // ⚠ Off Main: `begin` waits on a release that may be mid-stop (up to 5 s), and this
        // is called from viewModelScope.
        // ⚠ [beginUse]: a cancel landing as that hop returns must not leak the use (no `end`).
        beginUse()
        var finished = false
        try {
            // ⭐ GitHub #222, for the ways in that are not the canvas's Run: the API, the agent, a harness op.
            return runRolled(workflow.copy(graph = HexMossKnobs.settled(workflow.graph)), onNode, onProgress, onStart, onLog, onWarn, onPhase, pinned, onValue, onPreview, freshNextTime, onSaid, fixed)
                .also { finished = it.error == null && it.failed == 0; onDone(it) }
        } finally {
            // ⚠ Changed since: what the node cache holds was made with the old one, and no key says so.
            if (fixed != null && fixed != PromptPrefix.of(ctx, workflow.graph)) RenderSettings.changed()
            try { releaseBackendIfTooBig(finished) } finally { BackendIdle.end(); RunWakeLock.end() }
        }
    }

    /**
     * ⭐ The backend in use and the CPU awake, for a caller whose `finally` ends both. ⚠ Off Main and NonCancellable:
     * [BackendIdle.begin] waits on a release that may be mid-stop (up to 5 s), and must run whole.
     * ⚠⚠ Review four: NonCancellable does not stop the cancel from landing as the hop RETURNS to a cancelled caller: the
     * result is dropped and the hop throws, after `begin` and before the caller's `try`. The use was never ended, so
     * after one Cancel at that moment no model was let go out of sight again and Free memory said a run was using it.
     * ⇒ Either this returns with both begun, or it throws with neither.
     */
    internal suspend fun beginUse() {
        var begun = false
        try {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO + kotlinx.coroutines.NonCancellable) {
                BackendIdle.begin()
                RunWakeLock.begin(ctx)
                begun = true
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            if (begun) { BackendIdle.end(); RunWakeLock.end() }
            throw e
        }
    }

    /**
     * ⭐⭐⭐ **Give the backend back when this checkpoint cannot survive another
     * render** — [Residency] has the measurements and why it is a footprint gate
     * rather than a free-memory reading.
     *
     * ⚠⚠⚠ **Here, in [runWorkflow], and NOT in the view model's run wrapper**,
     * which is where it was first put and where it did nothing. `OpService`
     * calls `HarnessOps` straight, so the headless path never passes through
     * that wrapper — the verification run looked exactly like the bug it was
     * meant to prove fixed, and the fault was the CHECK. ⚠ The second half of
     * the same mistake: `t2i` renders five pictures inside ONE op, so a release
     * that only fired when the op ended would not have helped between them
     * either. `runWorkflow` is the one place both front ends and every
     * multi-render op agree on (the rule `onLog`'s note states two screens up).
     *
     * ⚠ `finally`, so a failed or cancelled run still hands the memory back —
     * that is the moment it is most likely to be needed.
     *
     * ⚠ Reads the LAUNCH key, never [SelectedModel]: what is resident is what
     * must be released, and an upscale-only process has no key and holds no
     * checkpoint, so it is left alone.
     */
    private suspend fun releaseBackendIfTooBig(finished: Boolean) {
        val model = BackendProcess.launchedKey?.model ?: return
        val spec = ModelCatalog.byId(model) ?: return
        val am = ctx.getSystemService(android.content.Context.ACTIVITY_SERVICE)
            as android.app.ActivityManager
        val mi = android.app.ActivityManager.MemoryInfo()
        am.getMemoryInfo(mi)
        // ⚠ What a launch LOADS, not the catalogue's download size and not
        // the directory's size: an imported checkpoint has no `files` list, and
        // an imported DiT keeps 2.6 GB of what it loads in the shared directory
        // ([ModelSpec.loadedBytes]). It is the number the run bar shows too.
        // ⚠ [finished]: a launch that drops its parts holds nothing only BETWEEN pictures. After a Cancel or an error the engine can
        // still be inside a stage with the text encoder loaded, so there its files count and it stops at once.
        val bytes = Residency.heldBytes(spec.loadedBytes(ctx), BackendProcess.launchedKeptBytes, BackendProcess.launchedDropsParts && finished)
        val tooBig = Residency.releaseAfterRun(bytes, mi.totalMem)
        // ⭐ …or the phone itself was left too little to draw with ([Residency.phoneStarved]).
        val starved = !tooBig && Residency.phoneStarved(mi.availMem, mi.totalMem)
        // ⭐ …or a model this launch does not keep would be kept now ([Residency.keepAgain]).
        val again = !tooBig && !starved && finished && Residency.keepAgain(ErrorReport.availableRamBytes(), BackendProcess.launchedKeepNeeds, BackendProcess.askedToKeep)
        if (!tooBig && !starved && !again) return
        if (again) BackendProcess.askedToKeep = true
        kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
            say(when {
                tooBig -> Residency.why(spec.label, bytes, mi.totalMem)
                starved -> Residency.whyStarved(spec.label, mi.availMem)
                else -> Residency.whyKeepAgain(spec.label)
            })
            stopBackend()
        }
    }

    /**
     * ⭐ Rolls every `seed = 0` before running, then executes.
     *
     * ⚠⚠ It must happen HERE, before the executor, because the cache key is
     * computed from the node's params. A random seed chosen inside the node's
     * `run` would be invisible to the key, so the executor would serve the
     * CACHED latent and the roll would change nothing -- the exact complaint
     * ("Run gives the same picture") in a subtler form.
     *
     * ⚠ Only a [SAMPLER_TYPES] node. `vae_encode`'s seed is what makes the same
     * image encode to the same latent, which is what lets everything downstream
     * of it cache; rolling that one would make every img2img graph full price
     * every Run.
     *
     * ⚠⚠ **`nd.video_sample` is one of them, and leaving it out was the bug the
     * paragraph above predicted.** It rolled its own seed INSIDE `run` — after
     * the cache key had been computed from `seed = 0` — so the second Run of a
     * video graph was served the first clip and the roll changed nothing.
     * Reported from the phone, 2026-09-12: *"video player seed 0 is cached, it
     * should be random"*.
     *
     * ⚠ The user's graph is NOT modified -- a rolled copy is run, so the node
     * still reads 0 and still rolls next time.
     */
    /** ⭐ A Run of [g] gives some node a new seed, so the next Run cannot carry on from what this one finished. */
    internal fun rollsSeeds(g: Graph): Boolean = g.nodes.any { n ->
        val type = nodeTypes()[n.type]
        rollsFixSeed(n) || rollsVariationSeed(type, n) ||
            seedRoll(n.type, n.params["seed"], type?.widgets?.firstOrNull { it.name == "seed" }?.default, null, java.util.Random()) != null
    }

    /** ⭐ A Run gives [n] a new Fix seed: a fix is on and its seed is 0. */
    private fun rollsFixSeed(n: Node): Boolean =
        isSampler(n.type) && listOf(com.abrah.nightmare.detail.Detailer.FIX_FACES, com.abrah.nightmare.detail.Detailer.FIX_HANDS)
            .any { n.params[it].equals("true", ignoreCase = true) } &&
            (n.params[com.abrah.nightmare.detail.Detailer.FIX_SEED] ?: "0").trim().toIntOrNull() == 0

    /**
     * ⭐ Audit A04-4: [g] with every seed a Run would roll ([runRolled]) rolled once, for [diagnosePicture]: each leg rolled
     * its own Fix seed, so every leg of a picture made with Fix faces "differed from shipped".
     */
    internal fun withSeedsRolled(g: Graph, types: Map<String, NodeType>): Graph {
        val seeds = seedsFor(g, types)
        return Graph(g.nodes.map { it.copy(params = it.params + seeds[it.id].orEmpty()) })
    }

    /** ⭐ A new seed for every one a Run of [g] would roll, by node, as [runWorkflow]'s `pinned` takes them. */
    internal fun seedsFor(g: Graph, types: Map<String, NodeType>): Map<String, Map<String, String>> {
        val rng = java.util.Random()
        return g.nodes.associate { n ->
            val fix = if (rollsFixSeed(n)) mapOf(com.abrah.nightmare.detail.Detailer.FIX_SEED to (rng.nextInt(Int.MAX_VALUE - 1) + 1).toString()) else emptyMap()
            val default = types[n.type]?.widgets?.firstOrNull { it.name == "seed" }?.default
            val seed = seedRoll(n.type, n.params["seed"], default, null, rng)?.let { mapOf("seed" to it.toString()) }.orEmpty()
            val variation = if (rollsVariationSeed(types[n.type], n)) mapOf(SdSampler.SUBSEED to (rng.nextInt(Int.MAX_VALUE - 1) + 1).toString()) else emptyMap()
            n.id to fix + seed + variation
        }.filterValues { it.isNotEmpty() }
    }

    private suspend fun runRolled(
        workflow: com.abrah.nightmare.canvas.Workflow,
        onNode: (NodeRun) -> Unit,
        onProgress: (String, Int, Int) -> Unit,
        onStart: (String, String) -> Unit = { _, _ -> },
        onLog: (String, String) -> Unit = { _, _ -> },
        onWarn: (String, String) -> Unit = { _, _ -> },
        onPhase: (String, String?) -> Unit = { _, _ -> },
        pinned: Map<String, Map<String, String>> = emptyMap(),
        onValue: (String, Value) -> Unit = { _, _ -> },
        onPreview: (String, ByteArray) -> Unit = { _, _ -> },
        freshNextTime: Boolean = false,
        onSaid: (String, Said) -> Unit = { _, _ -> },
        fixed: Map<String, String>? = null,
    ): GraphRun {
        // ⭐ Audit A03-2: a setting outside the cache key changed since this cache was filled ([RenderSettings]).
        RenderSettings.version.let { v -> if (v != cachedUnder) { cachedUnder = v; clearNodes() } }
        // ⭐ What this run uses, for both logs: Run, a sweep's each run and the headless op all pass here.
        RunFacts.begin(workflow.graph)
        // ⭐⭐ An empty ControlNet / IP-Adapter / image-to-image picture is a
        // warning, not a failed run ([skipEmptyPictures], the user's call, 2026-10-08).
        val (fitting, skipped) = skipEmptyPictures(workflow.graph)
        // ⭐ …and a ready pose picked for another shape is drawn for this one ([com.abrah.nightmare.canvas.withPosesFitted]).
        val runnable = runCatching {
            com.abrah.nightmare.canvas.withPosesFitted(fitting, NODE_TYPES) { pose, w, h -> com.abrah.nightmare.canvas.readyPosePicture(ctx, pose, w, h) }
        }.getOrDefault(fitting)
        for (s in skipped) {
            val swap = workflow.graph.byId[s.consumer]?.type?.let { SdSampler.isSwapType(it) } == true
            val line = when (s.port) {
                SdSampler.CONTROL -> ctx.getString(R.string.run_skip_controlnet, s.imageNode)
                "reference" -> ctx.getString(if (swap) R.string.run_skip_ipadapter else R.string.run_skip_reference, s.imageNode)
                else -> ctx.getString(R.string.run_skip_image, s.imageNode)
            }
            say("⚠ $line")
            onLog(s.consumer, line)
            onWarn(s.consumer, line)
            onSaid(s.consumer, Said.Note(line))
        }
        val rolled = mutableMapOf<String, Int>()
        val rolledFix = mutableMapOf<String, Int>()
        val rolledVariation = mutableMapOf<String, Int>()
        // ⭐ A Motion transfer run Android killed: the same flow, Run again, takes its seeds back so its kept parts
        // are found ([com.abrah.nightmare.npu.RunResume]). ⚠ Only when nothing else pinned this run's seeds.
        val resumable = com.abrah.nightmare.npu.RunResume.resumable(runnable.nodes)
        // ⚠ Any clip whose encode failed carries on as well, its frames being finished (audit A12-5).
        val hasClip = com.abrah.nightmare.npu.RunResume.hasClip(runnable.nodes)
        val resumeKey = if (hasClip) com.abrah.nightmare.npu.RunResume.keyOf(runnable.nodes) else ""
        val given = pinned.filterValues { "seed" in it }.keys
        @Suppress("NAME_SHADOWING")
        val pinned = if (!hasClip || pinned.isNotEmpty()) pinned
            else com.abrah.nightmare.npu.RunResume.pinsFor(ctx, resumeKey)
                ?.also { say("carrying on the run that was stopped, with its seeds") } ?: pinned
        val nodes = runnable.nodes.map { n ->
            // ⭐ The Fix seed rolls like the picture's ([com.abrah.nightmare.detail.Detailer.FIX_SEED], 0 = a new face
            // each Run), only while a fix is on: rolling it with no fix would make an unchanged flow full price.
            val pin = pinned[n.id].orEmpty()
            val fixed = if (rollsFixSeed(n)) {
                val s = pin[com.abrah.nightmare.detail.Detailer.FIX_SEED]?.toIntOrNull()?.takeIf { it > 0 }
                    ?: (java.util.Random().nextInt(Int.MAX_VALUE - 1) + 1)
                rolledFix[n.id] = s
                n.copy(params = n.params + (com.abrah.nightmare.detail.Detailer.FIX_SEED to s.toString()))
            } else n
            // ⭐ The variation seed too: its 0 was sent as the real seed 0, so every Run nudged the picture the same way.
            @Suppress("NAME_SHADOWING")
            val n = if (rollsVariationSeed(nodeTypes()[n.type], fixed)) {
                val s = pin[SdSampler.SUBSEED]?.toIntOrNull()?.takeIf { it > 0 } ?: (java.util.Random().nextInt(Int.MAX_VALUE - 1) + 1)
                rolledVariation[n.id] = s
                fixed.copy(params = fixed.params + (SdSampler.SUBSEED to s.toString()))
            } else fixed
            // ⚠ The default comes from the node's own type: two samplers declare
            // a `seed` widget and hardcoding one would read the wrong default.
            val seedDefault = nodeTypes()[n.type]?.widgets
                ?.firstOrNull { it.name == "seed" }?.default
            // ⭐ Samplers and Music ([seedRoll], [ROLLED_SEED_TYPES]).
            val seed = seedRoll(n.type, n.params["seed"], seedDefault, pin["seed"], java.util.Random()) ?: return@map n
            rolled[n.id] = seed
            n.copy(params = n.params + ("seed" to seed.toString()))
        }
        if (rolled.isNotEmpty()) {
            say("rolled seed: " + rolled.entries.joinToString { "${it.key}=${it.value}" })
        }
        com.abrah.nightmare.npu.RunResume.begun(ctx, resumeKey, rolled, rolledFix, rolledVariation, carriesOn = !freshNextTime, resumable = resumable, given = given)
        try {
        return executor.run(
            Graph(nodes),
            fixed = fixed,
            onStart = { id, type ->
                RunWakeLock.moved("$id starts")
                onStart(id, type)
            },
            onPhase = onPhase,
            onValue = onValue,
            onPreview = onPreview,
            onSaid = onSaid,
            onProgress = { id, step, total ->
                // ⭐ A long run keeps the CPU awake for as long as it moves, not for its first hour alone.
                RunWakeLock.moved("$id $step/$total")
                sink.progress(step to total)
                onProgress(id, step, total)
            },
            // ⭐ A node narrating itself reaches BOTH front ends: the harness log
            // (so `--es op npu_video` shows the same lines the canvas does) and
            // the caller's own sink.
            onLog = { id, text ->
                say("  $text")
                onLog(id, text)
            },
            onWarn = onWarn,
            // ⚠ The rolled seed is shown on the node, or a user watching a
            // picture change every Run has no way to learn WHICH seed made the
            // one they liked.
            // ⚠⚠ A sampler's line names the SETTINGS as well as the seed.
            // A seed alone does not reproduce a picture — steps, cfg and the
            // scheduler are equally part of it, and all three can come from the
            // MODEL rather than from anything written in the graph. This line
            // is the only place the four ever appear together.
            onNode = { n ->
                // ⭐ Whose body this sampler's pose was drawn on, for its page and its picture on the canvas ([OwnBody.shown]).
                if (n.outcome == Outcome.RAN && isSampler(n.type)) RunFacts.snapshot().parts.lastOrNull()?.person?.let { person ->
                    val flow = workflow.graph
                    val asRan = Graph(flow.nodes.map { f -> nodes.firstOrNull { it.id == f.id }?.let { f.copy(params = it.params) } ?: f })
                    flow.byId[n.id]?.let { OwnBody.drawn(flow, asRan, n.id, person, if (fixed != null) fixed[n.id].orEmpty() else OwnBody.prefixOf(ctx, it)) }
                }
                val recipe = if (n.type in com.abrah.nightmare.IMAGE_SAMPLER_TYPES) {
                    workflow.graph.byId[n.id]
                        // ⚠ This node's type supplies the defaults that actually ran.
                        ?.let { node -> nodeTypes()[node.type]?.let { type -> runCatching { type.effectiveParams(node) }.getOrNull() } }
                        ?.let { p ->
                            // ⚠⚠ The EFFECTIVE step count when a latent is
                            // wired, because `denoise` eats steps
                            // (`start_step = steps * (1 - denoise)`) and the
                            // written number is then not what ran. An inpaint
                            // reading "10st" while executing 7 is how a
                            // structureless render looked like a model problem.
                            val written = p["steps"]?.toIntOrNull() ?: 0
                            val d = p["denoise"]?.toDoubleOrNull() ?: 1.0
                            val onLatent = workflow.graph.byId[n.id]
                                ?.inputs?.containsKey("latent") == true
                            val ran = if (onLatent && d > 0.0 && d < 1.0) {
                                written - (written * (1.0 - d)).toInt()
                            } else {
                                written
                            }
                            val steps = if (ran != written) "${ran}st of $written" else "${written}st"
                            "  $steps cfg ${p["cfg"]} ${p["scheduler"]}"
                        }
                        .orEmpty()
                } else {
                    ""
                }
                val seeded = rolled[n.id]?.let { "seed $it  " }.orEmpty() +
                    rolledFix[n.id]?.let { "fix seed $it  " }.orEmpty() +
                    rolledVariation[n.id]?.let { "variation seed $it  " }.orEmpty()
                onNode(
                    if (seeded.isEmpty() && recipe.isEmpty()) n
                    else n.copy(detail = "$seeded${n.detail}$recipe")
                )
            },
        ).also { r ->
            sink.progress(null)
            // ⚠⚠ Publish the picture the graph produced.
            //
            // Only `canvasRun()` used to do this, and the canvas's Run button goes
            // through here instead -- so pressing Run rendered correctly, marked
            // every node CACHED, and showed the user nothing at all. Reported from a
            // real phone as "run gives no image"; the render was never the problem.
            //
            // ⚠ The LAST image in execution order, not a node called "decode": a
            // user's graph need not contain one, and naming it here would make the
            // preview work only for the shipped default.
            val out = r.runs.asReversed()
                .firstNotNullOfOrNull { r.outputs[it.id] as? Value.Image }
            out?.let { img -> images.get(img.id)?.let { sink.image(it) } }
        }
        } finally {
            // ⚠ However it ended (done, failed, cancelled): only a killed process, or finished frames, keeps the seeds.
            if (hasClip) com.abrah.nightmare.npu.RunResume.ended(ctx, resumeKey, rolled, rolledFix, rolledVariation)
        }
    }

    /**
     * ⭐ The canvas's Run, headless.
     *
     * ⚠ It exists so the screen can be verified without taking the screen. It
     * proves the PLUMBING -- default workflow, executor, node statuses, the
     * decoded image -- which is everything about the Run button except the
     * pixels the goldens already pin.
     */
    /**
     * ⚠ Auto-starts the backend, exactly as pressing Run on the canvas does.
     * Keeping that only in the view model made this op test a path no user
     * takes -- the same front-end drift `model_use` had.
     */
    /**
     * ⚠⚠ **`/health` is not the question any more.** It answers 200 from a
     * process launched at ANY resolution, so once `--patch` is on the launch
     * line a healthy backend can still be the wrong one -- and the failure is
     * silent, because `/vae_decode` against graphs of another size decodes
     * plausible garbage rather than erroring.
     *
     * ⇒ Serving AND launched for the key we want. Anything else is a kill and
     * a relaunch, which costs 2.3-5 s (`docs/ARCHITECTURE.md` §4) and is
     * announced rather than silent: it is about a whole render, and a user who
     * is not told will read it as the app having hung.
     */
    suspend fun ensureBackend(
        want: ContextKey? = null,
        /**
         * ⭐⭐ This graph names NO context key, so it needs a server but no
         * checkpoint — an upscale-only flow, or any all-app-side graph that
         * still calls an endpoint.
         *
         * ⚠⚠ Launching the ordinary way for one of those kept a ~1.2 GB SD
         * pipeline resident for nothing, which is what made the load readout
         * name a model the flow was not using. `--upscale` allocates its own
         * QNN context per request on TOP of whatever is resident, so this is
         * also the memory that an upscale-after-t2i had to find.
         */
        noModel: Boolean = false,
    ): Boolean {
        // ⚠ Only THIS attempt's refusal is shown on the run bar ([BackendProcess.lastRefusal]).
        BackendProcess.lastRefusal = null
        var served = false
        try {
            return ensureServing(want, noModel).also { served = it }
        } finally {
            sink.loaded(served)
        }
    }

    private suspend fun ensureServing(want: ContextKey?, noModel: Boolean): Boolean {
        if (noModel) return ensureUpscaleServer()
        val target = want ?: ContextKey(
            ModelCatalog.backendTypeOf(SelectedModel.id),
            SelectedModel.id,
            SelectedModel.res.width,
            SelectedModel.res.height,
        )
        if (Backend.probe("/health").code == 200) {
            val have = BackendProcess.launchedKey
            // ⚠ A null launch key with a live /health is a backend this app did
            // not start -- a leftover from a previous process, or one launched
            // by hand during development. It cannot be verified, so it is
            // replaced rather than trusted.
            // ⭐ The INT8 HMX choice is bound at launch but is not in the key: a changed one relaunches too.
            val unfit = if (have == target) unfitToServe(target) else
                if (have == null) "the running backend was not started by this app. Relaunching"
                else "the backend is serving $have but this graph needs $target. Relaunching"
            if (unfit == null) return true
            sink.loading(ModelCatalog.byId(target.model)?.label, null)
            say(unfit)
            stopBackend()
        } else when (whenSilent(BackendProcess.isRunning, BackendProcess.launchedKey, target)) {
            Silent.LAUNCH -> Unit
            Silent.REPLACE -> stopBackend()
            // ⭐ Audit A04-5: the last launch passed its 90 s and is still loading. Every Run after it said "already
            // running" and failed. ⚠ Waited on, not stopped: a load of 50 s is a slow phone's ordinary one.
            Silent.WAIT -> {
                sink.loading(ModelCatalog.byId(target.model)?.label, null)
                say("the backend is still starting. Waiting for it…")
                if (awaitServing()) {
                    // ⚠ Asked as a launch asks: this one's own launch gave up before its self-test's answer was read.
                    val unfit = unfitToServe(target) ?: return true
                    say(unfit)
                }
                // ⚠ Waited once more and no answer: it hangs. Stopped, so the launch below starts a clean one.
                else if (BackendProcess.isRunning) say("it has not answered. Starting it again", bad = true)
                stopBackend()
            }
        }
        val spec = ModelCatalog.byId(target.model)
        if (spec == null || !spec.installed(ctx)) {
            say("no model installed. Open Models and download one", bad = true)
            return false
        }
        // ⚠ A DiT engine takes the size per request, so a launch size there is a fixed placeholder; a
        // tester's AI read "at 1024x1024" as the app ignoring the 768x768 they had chosen (2026-10-17).
        // ⭐ Audit A04-1: the 12 GB copy is made inside this launch, so it is said here, while Run can still be cancelled.
        if (HexAnima.packFirst(spec, spec.dir(ctx), spec.family.dit && !target.ownEngine && DitRoute.hexAnima(spec))) {
            say(ctx.getString(R.string.run_moss_pack_first))
        }
        sink.loading(spec.label, null)
        say(
            if (spec.family.dit) "starting the backend for ${target.model}…"
            else "starting the backend for ${target.model} at ${target.width}x${target.height}…"
        )
        return launchBackend(target)
    }

    /**
     * ⭐⭐ Bring the backend up for THIS graph — the one pre-run launch, shared by
     * the Run button, the sweep and the headless op so they cannot drift.
     *
     * ⚠⚠ The key is [launchKeyFor]'s: the first the schedule reaches, starting
     * from what is loaded. Never the global selection — that is the bug it
     * replaced (a relaunch on every Run whenever a node named a different
     * checkpoint). ⚠ A graph naming no key gets a server with no model.
     */
    suspend fun ensureBackendFor(
        graph: Graph,
        /** ⚠ The caller's registry — the VM avoids building the plugin host for a plugin-free graph. */
        types: Map<String, NodeType> = nodeTypes(),
    ): Boolean = start?.invoke(graph) ?: com.abrah.nightmare.vlm.VisionDescriber.whileLaunching { makeRoomAndLaunch(graph, types) }

    private suspend fun makeRoomAndLaunch(graph: Graph, types: Map<String, NodeType>): Boolean {
        // ⚠⚠ The prompt's describe models hold up to ~2 GB at their peak and their
        // idle window is a minute, and "describe, then Run" is the flow they exist
        // for — a checkpoint load must not meet them (`PictureModels`' lmkd note).
        com.abrah.nightmare.vlm.VisionDescriber.release(ctx)
        DescribeMode.models.forEach { it.trim() }
        // ⭐ Before the launch key is made: the key says which of Anima's small nets are ready ([AnimaNets.here]).
        if (graph.nodes.any(AnimaNets::usedBy)) kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { AnimaNets.prepare(ctx) }
            ?.let { say("Inpaint fix or Pose could not be made ready: $it", bad = true) }
        val namesNoKey = runCatching { contextKeyModels(graph, types).isEmpty() }.getOrDefault(false)
        // ⚠⚠ Review error-paths-2: the Music flow started an upscale-only server it never calls, which fetched the
        // QNN runtime first, so a song was refused offline and the server stayed resident beside the engine.
        if (namesNoKey && needsNoServer(graph)) return true
        // ⚠ A cut whose picture is enlarged after it: the enlarging needs a server, not the model one may still hold
        // ([com.abrah.nightmare.segment.Cutout.ROOM]). Mid-run it could not be stopped ([NodeCtx.freeEngine]).
        val c = com.abrah.nightmare.segment.Cutout
        if (namesNoKey && BackendProcess.launchedKey != null && graph.nodes.any { it.type == com.abrah.nightmare.segment.CutoutNode.name } && !c.hasRoom(ctx)) stopBackend()
        if (namesNoKey) return ensureBackend(noModel = true)
        return ensureBackend(preRunKeyFor(graph, types, BackendProcess.launchedKey))
    }

    /**
     * ⭐ A graph that runs with no backend process at all: a song and only what a song needs (its prompt, and the
     * output its clip passes through: [MediaOutputNode] upscales pictures only). ⚠ Any other node keeps the
     * upscale-only server, as before: which of them call it is not declared anywhere.
     * ⭐ Or a picture cut out by BiRefNet, which runs in this process: it must work offline, and with none of the NPU's files.
     */
    internal fun needsNoServer(graph: Graph): Boolean = when {
        graph.nodes.any { it.type == com.abrah.nightmare.music.MusicNode.name } -> graph.nodes.all { it.type in SERVER_FREE }
        graph.nodes.any { it.type == com.abrah.nightmare.segment.CutoutNode.name || it.type == com.abrah.nightmare.three.ObjectNode.name } -> graph.nodes.all { runsWithoutEngine(it) }
        else -> false
    }

    private val SERVER_FREE = setOf(com.abrah.nightmare.music.MusicNode.name, PromptNode.name, MediaOutputNode.name)

    suspend fun canvasRun() {
        // ⭐⭐ The user's OWN canvas, not a fixture.
        //
        // ⚠⚠ This ran `defaultWorkflow()` — a hardcoded three-node txt2img —
        // so the headless op tested a graph nobody had, and every "verified on
        // device" claim made through it was about the fixture rather than about
        // what was on screen. A bug reported from the canvas was therefore
        // *unreproducible here by construction*, which is exactly backwards for
        // the one tool meant to reproduce it. Measured 2026-09-10: the autosave
        // held an eight-node inpaint graph while this op reported three.
        //
        // ⚠ Falls back to the default when nothing is saved, so a fresh install
        // still has something to run.
        val wf = runCatching {
            com.abrah.nightmare.canvas.WorkflowStore(java.io.File(ctx.filesDir, "workflows"))
                .load("current")?.workflow
        }.getOrNull() ?: com.abrah.nightmare.canvas.defaultWorkflow()
        say("canvas: ${wf.graph.nodes.size} nodes, " +
            "${nodeTypes().size} types available")
        // ⚠⚠ Launch for the key the GRAPH names, not for the selection. This op
        // reads the autosave straight off disk, so it bypasses the adoption
        // [HarnessViewModel.adoptGraphModel] does when a workflow is opened --
        // a saved graph at 768² would otherwise be run against a backend
        // launched at whatever the picker last said.
        if (!ensureBackendFor(wf.graph)) return
        val r = runWorkflow(wf, onNode = { n ->
            say("  ${n.id.padEnd(8)} ${n.outcome.name.lowercase().padEnd(7)} " +
                "${n.ms} ms  ${n.detail}", bad = n.outcome == Outcome.FAILED)
        })
        if (r.error != null) {
            say("canvas: refused. ${r.error}", bad = true)
            return
        }
        say("canvas: ran ${r.ran}, cached ${r.cached}, failed ${r.failed} in ${r.totalMs} ms")

        // ⚠ The terminal node's image is the check. A graph that "completed"
        // while producing nothing is exactly what a status count cannot show.
        val out = r.outputs["decode"] as? Value.Image
        if (out == null) {
            say("canvas: the graph produced no image", bad = true)
            return
        }
        images.get(out.id)?.let { sink.image(it) }
        say("canvas: ${out.w}x${out.h} ${out.id}")
    }

    /**
     * ⭐ The prompt, as a node -- every graph in this file starts with one.
     *
     * ⚠⚠ The sampler has no prompt of its own any more
     * (docs/ARCHITECTURE.md §3), so a text encode is not decoration here: a graph
     * without one is refused by name and every pass below it measures nothing.
     *
     * ⚠ It adds a node to every prediction in this file, and that is worth
     * having. `encode_text` is 129 ms cold and 0-1 ms once the backend has seen
     * the prompt (docs/ARCHITECTURE.md §3), so a pass that did NOT see it cached
     * would be hiding a re-encode nobody asked for.
     */
    private fun textNode(
        id: String = "text",
        prompt: String = "a cat on grass",
        negative: String = "blurry, lowres",
    ) = Node(id, "sd.clip_encode", params = mapOf("prompt" to prompt, "negative" to negative))

    /**
     * ⭐ The last v1 node: a picture from the device, through the graph.
     *
     * ```
     * load_image ──> vae_encode ──> sample(latent) ──> decode
     * ```
     *
     * ⚠ It uses an image THIS APP wrote to the gallery, found through
     * MediaStore — so the op needs no picker and no permission, and still
     * exercises the real `content://` path a picked image takes.
     */
    suspend fun loadImageGraph() {
        val uri = newestSavedImage()
        if (uri == null) {
            say("load_image: nothing in Pictures/${ImageSaver.FOLDER} yet. Run " +
                "`save_image` first", bad = true)
            return
        }
        say("load_image: $uri")

        val g = Graph(
            listOf(
                Node(
                    "src", "core.image",
                    params = mapOf("uri" to uri) + ctxKey().filterKeys { it != "model" },
                ),
                textNode(prompt = "a dog on snow"),
                Node(
                    "enc", "sd.vae_encode",
                    params = ctxKey(mapOf("seed" to "42")),
                    inputs = sources("image" to "src"),
                ),
                Node(
                    "redo", com.abrah.nightmare.SdSampler.SD15.name,
                    params = mapOf(
                        "steps" to FIXTURE_STEPS, "cfg" to "7.5", "seed" to "7",
                        "denoise" to "0.6",
                    ),
                    inputs = sources("cond" to "text", "latent" to "enc"),
                ),
                Node(
                    "out", "sd.vae_decode",
                    params = ctxKey(),
                    inputs = sources("latent" to "redo"),
                ),
            )
        )

        executor.cache.clear()
        val r = pass("A from a real file", g, expectRan = 5, expectCached = 0)
        if (r.failed > 0 || r.error != null) return

        val src = r.outputs["src"] as? Value.Image
        if (src == null || src.w != 512 || src.h != 512) {
            say("  FAIL load_image gave ${src?.w}x${src?.h}, expected 512x512", bad = true)
            return
        }
        say("  ok   loaded and fitted to ${src.w}x${src.h}")

        // ⚠⚠ The second pass is the check with teeth: load_image is NOT
        // cacheable, because the file behind a URI can change while the id does
        // not. It must re-run while the 1.1 s sampler above it does not.
        val again = pass("B not cached", g, expectRan = 1, expectCached = 4)
        val srcRun = again.runs.firstOrNull { it.id == "src" }
        if (srcRun?.outcome == Outcome.RAN) {
            say("  ok   the loader re-read the file while everything downstream stayed cached")
        } else {
            say("  FAIL load_image was ${srcRun?.outcome}. A file can change behind its " +
                "URI, so it must not be cached", bad = true)
        }

        (r.outputs["out"] as? Value.Image)?.let { img ->
            images.get(img.id)?.let { sink.image(it) }
        }
    }

    /** The most recent image this app put in the gallery, as a content:// URI. */
    private fun newestSavedImage(): String? {
        val uriCol = android.provider.MediaStore.Images.Media._ID
        val where = android.provider.MediaStore.Images.Media.RELATIVE_PATH + " LIKE ?"
        return ctx.contentResolver.query(
            android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            arrayOf(uriCol), where, arrayOf("%${ImageSaver.FOLDER}%"),
            android.provider.MediaStore.Images.Media.DATE_ADDED + " DESC",
        )?.use { c ->
            if (!c.moveToFirst()) null
            else android.content.ContentUris.withAppendedId(
                android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                c.getLong(0),
            ).toString()
        }
    }

    /**
     * ⭐⭐ Is a supplied conditioning actually USED?
     *
     * The check is byte-exact rather than visual, and that is the point. Encode
     * "a dog on snow", then ask the sampler for **"a cat on grass"** while
     * handing it the dog's conditioning. If the conditioning is really what
     * reaches the UNet, the result must be **identical to a plain dog render** —
     * same seed, same steps, same everything else — so the two `latent_sha`
     * values must match.
     *
     * ⚠ And the control is in the same pass: it must ALSO differ from a plain
     * cat render. Without that, an op that ignored the conditioning and
     * secretly rendered the dog anyway would be indistinguishable from one that
     * ignored the *prompt* — and only the second is what we want.
     */
    suspend fun condWire() {
        val neg = "blurry, lowres"
        suspend fun render(prompt: String, cond: String? = null) = Ops.sample(
            prompt = prompt, negative = neg, steps = 8, seed = 42, condHandle = cond,
        )

        val dog = when (val r = render("a dog on snow")) {
            is Ops.Result.Err -> { say("cond_wire: dog FAILED ${r.code}", bad = true); return }
            is Ops.Result.Ok -> r.value
        }
        val cat = when (val r = render("a cat on grass")) {
            is Ops.Result.Err -> { say("cond_wire: cat FAILED ${r.code}", bad = true); return }
            is Ops.Result.Ok -> r.value
        }
        say("cond_wire: dog ${dog.latentSha}, cat ${cat.latentSha}")
        if (dog.latentSha == cat.latentSha) {
            say("  FAIL the two prompts produced the same latent. The fixture is " +
                "not distinguishing anything", bad = true)
            return
        }

        val condDog = when (val r = Ops.encodeText("a dog on snow", neg)) {
            is Ops.Result.Err -> { say("cond_wire: encode FAILED ${r.code}", bad = true); return }
            is Ops.Result.Ok -> r.value
        }
        say("  encoded ${condDog.handle} in ${condDog.serverMs} ms")

        val mixed = when (val r = render("a cat on grass", cond = condDog.handle)) {
            is Ops.Result.Err -> {
                say("cond_wire: mixed FAILED http ${r.code}. ${r.body.take(160)}", bad = true)
                return
            }
            is Ops.Result.Ok -> r.value
        }
        say("  cat prompt + dog conditioning -> ${mixed.latentSha}")

        when {
            mixed.latentSha == dog.latentSha ->
                say("  ok   identical to the dog render: the conditioning is what reached " +
                    "the UNet, not the prompt")
            mixed.latentSha == cat.latentSha ->
                say("  FAIL identical to the CAT render. The conditioning handle was " +
                    "ignored", bad = true)
            else ->
                say("  FAIL matched neither render. Something else differs too", bad = true)
        }

        // ⚠ And the handle must still differ from the dog's, because the prompt
        // string is part of the key. Same picture, different request.
        if (mixed.handle != dog.handle) {
            say("  ok   different handle, same latent. The key covers the prompt as well")
        } else {
            say("  FAIL the two requests collided on one handle", bad = true)
        }
    }

    /**
     * ⭐⭐ The two img2img routes, as NODES rather than as raw ops.
     *
     * | route | graph |
     * |---|---|
     * | latent → latent | `sample → sample(latent)` — no VAE at all |
     * | image → latent | `sample → decode → vae_encode → sample(latent)` |
     *
     * ⚠ The second is what a **Load Image** node will do: pixels have to be
     * encoded. The first is what one sampler feeding another does, and it skips
     * the VAE entirely — which is only possible because both ops agree about
     * what a latent handle means.
     *
     * ⚠⚠ The cheap route must be measurably cheaper. If it is not, the two ops
     * are not actually sharing a latent space and something is silently
     * decoding and re-encoding on the way.
     */
    suspend fun graphImg2Img() {
        // ⚠ Two text nodes, because the two samplers ask for different
        // pictures. They are what carries the prompt now, and route B must
        // find both of them CACHED -- a conditioning that re-encoded between
        // the routes would put 129 ms into the comparison this op exists to
        // make.
        val cat = textNode("text_cat", "a cat on grass")
        val dog = textNode("text_dog", "a dog on snow")
        fun sampler(id: String, seed: Int, cond: String, from: String? = null) = Node(
            id, com.abrah.nightmare.SdSampler.SD15.name,
            params = mapOf(
                "steps" to FIXTURE_STEPS, "cfg" to "7.5", "seed" to seed.toString(),
                "denoise" to "0.6",
            ),
            inputs = sources("cond" to cond) +
                if (from == null) emptyMap() else sources("latent" to from),
        )
        fun decoder(id: String, from: String) = Node(
            id, "sd.vae_decode",
            params = ctxKey(),
            inputs = sources("latent" to from),
        )

        // Route A: latent straight into the next sampler.
        val a = Graph(
            listOf(
                cat, dog,
                sampler("base", 42, "text_cat"),
                sampler("redo", 7, "text_dog", from = "base"),
                decoder("out", "redo"),
            )
        )
        executor.cache.clear()
        val ra = pass("A latent -> latent", a, expectRan = 5, expectCached = 0)
        if (ra.failed > 0 || ra.error != null) return

        // Route B: through pixels, the way a loaded image must go.
        val b = Graph(
            listOf(
                cat, dog,
                sampler("base", 42, "text_cat"),
                decoder("mid", "base"),
                Node(
                    "enc", "sd.vae_encode",
                    params = ctxKey(mapOf("seed" to "42")),
                    inputs = sources("image" to "mid"),
                ),
                sampler("redo", 7, "text_dog", from = "enc"),
                decoder("out", "redo"),
            )
        )
        // ⚠ `base` and both conditionings are already cached from route A,
        // which is the point: the two routes share their expensive half, so
        // what is being compared is the VAE work and nothing else.
        val rb = pass("B image -> latent", b, expectRan = 4, expectCached = 3)
        if (rb.failed > 0 || rb.error != null) return

        val encMs = rb.runs.firstOrNull { it.id == "enc" }?.ms ?: -1
        val midMs = rb.runs.firstOrNull { it.id == "mid" }?.ms ?: -1
        say("  route B paid ${midMs + encMs} ms extra for the VAE " +
            "(decode $midMs + encode $encMs) that route A never touched")
        if (encMs > 0 && midMs > 0) {
            say("  ok   the latent route skips a real cost, not a nominal one")
        } else {
            say("  FAIL the VAE nodes reported no time. Were they cached?", bad = true)
        }

        (rb.outputs["out"] as? Value.Image)?.let { img ->
            images.get(img.id)?.let { sink.image(it) }
            say("  final ${img.w}x${img.h} ${img.id}")
        }
    }

    /**
     * ⭐⭐ img2img, entirely inside the graph: a render fed back into the
     * sampler with a different prompt.
     *
     * ```
     * sample("a cat on grass") ──> latent ──> sample("a dog on snow", denoise) ──> decode
     * ```
     *
     * ⚠ No decode and no encode between them. Both ops speak the same latent
     * space, so the round trip that would cost ~190 ms and 1.4% of the picture
     * is simply not taken — which is the whole reason the two ops were made to
     * agree about what a latent handle means.
     *
     * ⚠⚠ Three denoise strengths in one pass, because a single one proves
     * nothing: the result has to move AWAY from the source as the strength
     * rises. One number on its own is consistent with the input being ignored.
     */
    suspend fun img2img() {
        val base = when (val r = Ops.sample(prompt = "a cat on grass",
            negative = "blurry, lowres", steps = 8, seed = 42)) {
            is Ops.Result.Err -> { say("img2img: base sample FAILED ${r.code}", bad = true); return }
            is Ops.Result.Ok -> r.value
        }
        val baseImage = decodeToBitmap(base.handle) ?: return
        say("img2img: base ${base.handle}")

        var previous: Double? = null
        for (denoise in listOf(0.3, 0.6, 0.9)) {
            val out = when (val r = Ops.sample(
                prompt = "a dog on snow", negative = "blurry, lowres",
                steps = 8, seed = 7, latentHandle = base.handle, denoise = denoise,
            )) {
                is Ops.Result.Err -> {
                    say("  denoise $denoise FAILED http ${r.code}. ${r.body.take(160)}",
                        bad = true)
                    return
                }
                is Ops.Result.Ok -> r.value
            }
            val bmp = decodeToBitmap(out.handle) ?: return
            val diff = meanDiff(baseImage, bmp, 0, 0, bmp.width, bmp.height)
            say("  denoise $denoise -> ${out.serverMs} ms, |diff| from base " +
                "${"%.1f".format(diff)}")
            sink.image(bmp)

            // ⚠ Rising, not merely non-zero. A backend that ignored the input
            // latent would give three unrelated renders whose diffs from the
            // base wander; one that ignored `denoise` would give three
            // identical numbers.
            previous?.let {
                if (diff <= it) {
                    say("  FAIL denoise $denoise moved LESS far than the previous " +
                        "strength. The strength is not being applied", bad = true)
                    return
                }
            }
            previous = diff
        }
        say("  ok   the picture moves further from its source as denoise rises")

        // ⚠ And fewer steps are actually run: denoise 0.3 of 8 steps starts at
        // step 5, so it must be quicker than a full render. A backend that
        // silently ran all 8 would still pass the diff check above.
        say("  (a low denoise should also be quicker. Compare the ms above)")
    }

    /**
     * ⭐ How much does a VAE round trip cost the picture?
     *
     * sample → decode → **encode** → decode. The two decodes are of the same
     * image passed through the VAE one extra time, so the difference between
     * them is the round-trip loss — a number the canvas will need before
     * img2img can be honest about what it does to an image.
     *
     * ⚠ The control is in the same pass: the same two latents decoded twice
     * without an encode between them would differ by zero, and the img2img path
     * is what adds the loss. Quoting a diff with nothing to compare it against
     * would say nothing about the VAE.
     */
    suspend fun vaeRoundTrip() {
        val sampled = when (val r = Ops.sample(prompt = "a cat on grass",
            negative = "blurry, lowres", steps = 8, seed = 42)) {
            is Ops.Result.Err -> { say("vae_roundtrip: sample FAILED ${r.code}", bad = true); return }
            is Ops.Result.Ok -> r.value
        }
        val first = when (val d = Ops.vaeDecode(latentHandle = sampled.handle)) {
            is Ops.Result.Err -> { say("vae_roundtrip: decode FAILED ${d.code}", bad = true); return }
            is Ops.Result.Ok -> d.value
        }
        say("vae_roundtrip: decoded ${first.png.size} B, sha ${first.rgbSha}")

        val encoded = when (val e = Ops.vaeEncode(first.png, seed = 42)) {
            is Ops.Result.Err -> {
                say("vae_roundtrip: encode FAILED http ${e.code}. ${e.body.take(160)}", bad = true)
                return
            }
            is Ops.Result.Ok -> e.value
        }
        say("  encoded in ${encoded.serverMs} ms -> ${encoded.handle} sha ${encoded.latentSha}")

        // ⚠⚠ Determinism first. The handle is content-addressed on the image and
        // the seed, so a second encode of the same bytes must return the SAME
        // handle -- otherwise the executor would re-run every downstream node
        // forever and the cache would look broken rather than the op.
        val again = Ops.vaeEncode(first.png, seed = 42)
        if (again is Ops.Result.Ok && again.value.latentSha == encoded.latentSha) {
            say("  ok   encoding the same image twice gives the same latent")
        } else {
            say("  FAIL a second encode differed. The op is not deterministic", bad = true)
        }

        val second = when (val d = Ops.vaeDecode(latentHandle = encoded.handle)) {
            is Ops.Result.Err -> { say("vae_roundtrip: re-decode FAILED ${d.code}", bad = true); return }
            is Ops.Result.Ok -> d.value
        }

        val a = images.decode(first.png)
        val b = images.decode(second.png)
        if (a == null || b == null) {
            say("vae_roundtrip: a decode produced no bitmap", bad = true)
            return
        }
        sink.image(b)
        val diff = meanDiff(a, b, 0, 0, a.width, a.height)
        say("  round-trip loss: mean |diff| ${"%.2f".format(diff)} of 255 " +
            "(${"%.2f".format(diff / 2.55)}%)")
        // ⚠ A threshold with a REASON: DreamUI measured VAE round-trip noise at
        // ~1/255 outside an inpaint mask (../LocalDream/docs/INPAINT.md), and an
        // encode+decode is one full trip. Well past that means the normalisation
        // or the latent space is wrong, not that the VAE is lossy.
        if (diff < 12.0) say("  ok   within what a VAE round trip costs")
        else say("  FAIL ${"%.1f".format(diff)} is far more than a round trip should cost. " +
            "suspect the pixel range or the latent space", bad = true)
    }

    /**
     * ⭐ A graph that ends in an Output node, saved to the gallery.
     *
     * ⚠⚠ Runs the graph TWICE. The second run is the check that matters: an
     * Output node is not cacheable, so it must write a second file — a cached
     * one would silently save nothing and the user would press Run twice for one
     * picture. The count of files before and after is the evidence.
     */
    /**
     * ⭐⭐ **Exactly what the node's Save button does**, so a failure here is
     * the failure a user reported rather than a different code path that
     * happens to save a file.
     *
     * ⚠⚠ `HarnessViewModel.saveImage` reads the store's PNG and hands it to
     * [ImageSaver]; both halves are attempted here and reported separately,
     * because "no PNG" and "MediaStore refused" are different bugs with the
     * same toast.
     */
    private fun saveLikeTheButton(what: String, imageId: String) {
        val bmp = images.get(imageId)
        say("  $what: ${bmp?.width}x${bmp?.height} in the store")
        val png = try {
            images.png(imageId)
        } catch (e: Throwable) {
            // ⚠⚠ Throwable, not Exception: encoding a 4096² PNG is where an
            // OutOfMemoryError would land, and an Error slipping past a catch
            // is how this would look like "nothing happened".
            say("  $what: PNG encode threw ${e.javaClass.simpleName}: ${e.message}", bad = true)
            null
        }
        if (png == null) {
            say("  $what: no PNG bytes. This is what the button reports as " +
                "\"no longer in memory\"", bad = true)
            return
        }
        say("  $what: ${png.size / 1024} KB of PNG")
        try {
            val uri = ImageSaver.savePng(ctx, png, "harness-$what")
            say("  $what: saved to $uri")
        } catch (e: Throwable) {
            say("  $what: MediaStore threw ${e.javaClass.simpleName}: ${e.message}", bad = true)
        }
    }

    /**
     * ⭐⭐ **The reported bug, isolated**: *"for sdxl after upscale, save to
     * gallery doesn't work from the upscale node, but it works from the result
     * tab after starring"*.
     *
     * ⚠⚠ It does NOT render anything. An SDXL upscale is 1024² → **4096²**,
     * and the question is whether the SAVE path survives a picture that size —
     * not whether the upscaler works, which it demonstrably does since the
     * picture reaches Results. So a bitmap of exactly that size goes into the
     * same store and through the same two calls. ⚠ Results works by reading a
     * PNG off disk that was written at STAR time, which is why it is not
     * evidence that this path works.
     *
     * @param arg the long edge, default 4096. `--es arg 2048` is the SD 1.5 case.
     */
    private fun saveBig(arg: String?) {
        val edge = arg?.toIntOrNull() ?: 4096
        say("save_big: making a ${edge}x$edge bitmap (${(edge.toLong() * edge * 4) shr 20} MB)")
        val bmp = try {
            android.graphics.Bitmap.createBitmap(
                edge, edge, android.graphics.Bitmap.Config.ARGB_8888,
            ).also { b ->
                // ⚠⚠⚠ **NOISE, not stripes.** The first version of this drew 16
                // flat bands, which PNG-compressed to 74 KB — so it "passed"
                // while testing nothing: the whole question is whether a
                // 30-40 MB encode survives, and a fixture that compresses to
                // nothing cannot ask it. `CLAUDE.md`: check the fixture is
                // representative first.
                val rng = java.util.Random(7)
                val row = IntArray(edge)
                for (y in 0 until edge) {
                    for (x in 0 until edge) {
                        row[x] = 0xFF shl 24 or (rng.nextInt() and 0xFFFFFF)
                    }
                    b.setPixels(row, 0, edge, 0, y, edge, 1)
                }
            }
        } catch (e: Throwable) {
            say("save_big: could not even allocate it. ${e.javaClass.simpleName}", bad = true)
            return
        }
        val rt = java.lang.Runtime.getRuntime()
        say("save_big: heap ${(rt.totalMemory() - rt.freeMemory()) shr 20}/" +
            "${rt.maxMemory() shr 20} MB after the bitmap")
        val id = images.put(bmp)
        saveLikeTheButton("big", id)
        say("save_big: heap ${(rt.totalMemory() - rt.freeMemory()) shr 20}/" +
            "${rt.maxMemory() shr 20} MB at the end")
    }

    /**
     * ⭐⭐ **The reported flow, as close as this device can get it**: a real
     * picture, upscaled, then saved exactly as the node's button saves it.
     *
     * ⚠⚠ The report says SDXL, and no SDXL checkpoint is installed here — but
     * the claim under test is about the SIZE the upscaler produces, not about
     * which model made its input. So the input is squared off at 1024 first,
     * which is what an SDXL render is, and the upscaler takes it from there.
     *
     * ⚠ [saveBig] already showed the SAVE survives a 4096² incompressible
     * picture through the byte path, so if this also passes the bug is
     * somewhere the harness cannot see — which is a real finding and needs
     * saying rather than patching around.
     */
    /** ⚠ The photo at [uri] centre-cropped to 1024², as a file a `core.image` can read. */
    private fun square1024(uri: String): String {
        val bytes = if (uri.startsWith("content://")) {
            ctx.contentResolver.openInputStream(android.net.Uri.parse(uri))!!.use { it.readBytes() }
        } else java.io.File(uri).readBytes()
        val src = images.decode(bytes, LoadImageNode.MAX_EDGE)!!
        val side = minOf(src.width, src.height).toFloat()
        val (sq, _) = CropNode.render(
            src, (src.width - side) / 2f / src.width, (src.height - side) / 2f / src.height,
            side / src.width, side / src.height, 1024, 1024, CropNode.PAD_BLACK,
        )
        val f = java.io.File(ctx.cacheDir, "save_upscaled_square.png")
        f.outputStream().use { sq.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return f.absolutePath
    }

    private suspend fun saveUpscaled(arg: String?) {
        val uri = newestSavedImage()
        if (uri == null) {
            say("save_upscaled: nothing in Pictures/${ImageSaver.FOLDER} yet", bad = true)
            return
        }
        // ⭐ `<upscaler>@<picture path>` upscales that file as it is (no square): a fixed input for an A/B (#189).
        // ⭐ `<upscaler>:<0 to 8>` sets Kandinsky's Creativity (#235).
        val asked = arg?.substringBefore('@').orEmpty()
        val which = asked.substringBefore(':').ifBlank { "upscaler_realistic" }
        val creativity = UpscalerChoice.creativityOf(mapOf(MediaOutputNode.CREATIVITY to asked.substringAfter(':', "")))
        val given = arg?.substringAfter('@', "")?.takeIf { it.isNotBlank() }
        say("save_upscaled: $which (runs ${UpscalerChoice.resolve(ctx, which)?.id}, creativity $creativity) on ${given ?: uri}")
        // ⚠ An upscale-only backend: no checkpoint, because this graph names
        // no context key. Same launch the upscale recipe takes.
        if (!ensureBackend(noModel = true)) {
            say("save_upscaled: no backend", bad = true)
            return
        }
        // ⚠ Squared to 1024 BEFORE the graph, as an SDXL render is — the
        // `image.crop` node that did it in-graph was deleted 2026-09-17.
        val g = MediaOutputNode.upscaleGraph(given ?: square1024(uri), which, creativity = creativity)
        val r = runWorkflow(
            com.abrah.nightmare.canvas.Workflow(g, emptyMap()),
            onNode = { n ->
                say("  ${n.id.padEnd(8)} ${n.outcome.name.lowercase().padEnd(7)} " +
                    "${n.ms} ms  ${n.detail}", bad = n.outcome == Outcome.FAILED)
            },
        )
        if (r.error != null) {
            say("save_upscaled: refused. ${r.error}", bad = true)
            return
        }
        val img = r.outputs["upscale"]?.previewImage()
        if (img == null) {
            say("save_upscaled: the upscaler produced no picture", bad = true)
            return
        }
        saveLikeTheButton("upscale", img.id)
    }

    suspend fun saveImage() {
        // ⚠⚠ `image.output` is gone (2026-09-13) — every terminal node draws
        // its own result and carries save/share/star, so the switch had nothing
        // left to do. This op therefore exercises what the BUTTON does, which
        // is the path a user actually takes and the one they reported broken.
        val withOutput = com.abrah.nightmare.canvas.defaultWorkflow()

        val before = countSaved()
        say("save_image: ${before} file(s) in Pictures/${ImageSaver.FOLDER} before")

        val first = runWorkflow(withOutput, onNode = { n ->
            say("  ${n.id.padEnd(7)} ${n.outcome.name.lowercase().padEnd(7)} ${n.ms} ms",
                bad = n.outcome == Outcome.FAILED)
        })
        if (first.error != null || first.failed > 0) {
            say("save_image: first run failed. ${first.error}", bad = true)
            return
        }

        // ⚠ The decode's own picture, saved the way the node's Save button
        // saves it: the store's PNG bytes through [ImageSaver].
        val img = first.outputs["decode"]?.previewImage()
        if (img == null) {
            say("save_image: the decode produced no picture", bad = true)
            return
        }
        saveLikeTheButton("decode", img.id)

        val second = runWorkflow(withOutput)
        say("  second run: ran ${second.ran}, cached ${second.cached}")

        val after = countSaved()
        say("save_image: ${after} file(s) after two runs")
        // ⚠⚠ ONE file, not two: the save is now a BUTTON, pressed once, rather
        // than a node with a side effect that fired on every Run. That the
        // second run adds nothing is the point -- it is what deleting
        // `image.output` was for.
        when {
            after == before + 1 ->
                say("  ok   the button wrote one file, and a second Run added none")
            else ->
                say("  FAIL expected ${before + 1} files, found $after", bad = true)
        }
    }

    /** ⭐ `realistic=<id>` / `anime=<id>`: [Prefs.setUpscalerFor], then what each button now runs. */
    fun chooseUpscaler(arg: String?) {
        val slot = UpscaleSlot.entries.firstOrNull { it.name.equals(arg?.substringBefore('=')?.trim(), ignoreCase = true) }
        val id = arg?.substringAfter('=', "")?.trim().orEmpty()
        UpscalerCatalog.refresh(ctx)
        if (slot == null || UpscalerCatalog.byId(id)?.let { slot in it.slots } != true) {
            say("upscaler_choose: want realistic=<id> or anime=<id>, one of " +
                UpscaleSlot.entries.joinToString("; ") { s -> s.name.lowercase() + ": " + UpscalerChoice.options(s).joinToString { it.id } }, bad = true)
            return
        }
        Prefs.setUpscalerFor(ctx, slot, id)
        for (s in UpscaleSlot.entries) say("  ${s.name.lowercase()}: chosen ${UpscalerChoice.chosen(s)}, runs ${UpscalerChoice.resolve(ctx, s.id)?.id}")
    }

    /** ⭐ What the upscaler catalogue holds and what is on disk. */
    fun listUpscalers() {
        val caps = DeviceProbe.caps()
        say("upscalers (device arch ${caps.arch}, vtcm ${caps.vtcmMb} MB):")
        // ⭐ Imported ones too (an ESRGAN, S#7774): the UI refreshes at start, a headless op must itself.
        UpscalerCatalog.refresh(ctx)
        for (spec in UpscalerCatalog.allSpecs()) {
            val b = spec.buildFor(caps)
            say(
                "  ${spec.id.padEnd(20)} " +
                    (if (spec.installed(ctx)) "installed ${spec.bytesOnDisk(ctx)} B" else "absent") +
                    "  build=" + (b?.tier ?: "none") + " " + (b?.bytes ?: 0) + " B"
            )
            // ⚠ The leftovers too. A 0-byte `.part` is exactly what a broken
            // download leaves, and it is invisible from the Models tab —
            // `installed()` says "absent" and the card offers Download again.
            spec.dir(ctx).listFiles()?.forEach { f ->
                say("      ${f.name}  ${f.length()} B")
            }
        }
    }

    /**
     * ⭐ Install an upscaler by id, reporting the REASON on failure.
     *
     * ⚠ Synchronous and chatty on purpose: this exists because the UI path
     * reported nothing usable when the download failed.
     */
    private suspend fun lpInstall() {
        val lp = com.abrah.nightmare.portrait.LivePortrait
        val tier = lp.tiers().first()
        say("lp_install: tier $tier, ${lp.missingBytes(ctx, tier)} B to fetch into ${lp.dir(ctx)}")
        try {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                lp.installTier(ctx, tier, onProgress = { p -> if (p.done == p.total) say("  ${p.phase} ${p.done}/${p.total}") })
            }
            say("  ok   installed: ${lp.installed(ctx, tier)}")
        } catch (e: Throwable) {
            say("  FAIL ${e.javaClass.simpleName}: ${e.message}", bad = true)
        }
    }

    private suspend fun animateFlow(arg: String?) {
        val parts = arg.orEmpty().split('@')
        if (parts.size < 2) { say("animate_flow: --es arg <photo>@<video>[@seconds]", bad = true); return }
        val base = com.abrah.nightmare.canvas.animatePortraitWorkflow()
        val g = base.graph.copy(nodes = base.graph.nodes.map { n ->
            when (n.id) {
                "image" -> n.copy(params = n.params + ("uri" to parts[0]))
                "clip" -> n.copy(params = n.params + ("uri" to parts[1]))
                "animate" -> parts.getOrNull(2)?.let { n.copy(params = n.params + (com.abrah.nightmare.portrait.AnimatePortraitNode.SECONDS to it)) } ?: n
                else -> n
            }
        })
        val r = runWorkflow(base.copy(graph = g), onNode = { n ->
            say("  ${n.id.padEnd(8)} ${n.outcome.name.lowercase().padEnd(7)} ${n.ms} ms  ${n.detail}", bad = n.outcome == Outcome.FAILED)
        })
        if (r.error != null) { say("animate_flow: refused. ${r.error}", bad = true); return }
        val v = r.outputs["animate"] as? Value.Video ?: run { say("animate_flow: no clip", bad = true); return }
        val dst = java.io.File(ctx.getExternalFilesDir(null), "lp/animate_${System.currentTimeMillis()}.mp4").apply { parentFile?.mkdirs() }
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { java.io.File(v.path).copyTo(dst, overwrite = true) }
        say("animate_flow: ${v.frames} frames ${v.w}x${v.h} in ${r.totalMs} ms -> $dst")
    }

    private suspend fun faceFlow(arg: String?) {
        val (path, spec) = arg.orEmpty().split('@', limit = 2).let { it[0] to it.getOrElse(1) { "mouth_smile=0.6" } }
        val base = com.abrah.nightmare.canvas.faceEditWorkflow()
        val sliders = spec.split(',').filter { '=' in it }.associate { kv -> kv.split('=', limit = 2).let { it[0].trim() to it[1].trim() } }
        val g = base.graph.copy(nodes = base.graph.nodes.map { n ->
            when (n.id) {
                "image" -> n.copy(params = n.params + ("uri" to path))
                "face" -> n.copy(params = n.params.filterKeys { it !in com.abrah.nightmare.portrait.LivePortrait.SLIDERS } + sliders)
                else -> n
            }
        })
        val r = runWorkflow(base.copy(graph = g), onNode = { n ->
            say("  ${n.id.padEnd(8)} ${n.outcome.name.lowercase().padEnd(7)} ${n.ms} ms  ${n.detail}", bad = n.outcome == Outcome.FAILED)
        })
        if (r.error != null) { say("face_flow: refused. ${r.error}", bad = true); return }
        val out = r.outputs["face"] as? Value.Image ?: run { say("face_flow: no picture", bad = true); return }
        val bmp = images.get(out.id) ?: run { say("face_flow: picture not held", bad = true); return }
        val dst = java.io.File(ctx.getExternalFilesDir(null), "lp/flow_${System.currentTimeMillis()}.png").apply { parentFile?.mkdirs() }
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            dst.outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        }
        say("face_flow: ${out.w}x${out.h} in ${r.totalMs} ms -> $dst")
    }

    private suspend fun lpEdit(arg: String?) {
        val parts = arg.orEmpty().split('@', limit = 3)
        val path = parts[0]
        val spec = parts.getOrElse(1) { "mouth_smile=1" }
        // ⭐ An optional third part forces a tier (`…@v68`): another chip's build A/B'd on this phone (an 8 Gen 1's "no change").
        val forced = parts.getOrNull(2)?.trim()?.takeIf { it.isNotEmpty() }
        // ⚠ `v69!`: open the files as they are on disk, unchecked (a graph swapped in from another tier).
        val unchecked = forced?.endsWith("!") == true
        val only = forced?.removeSuffix("!")
        val lp = com.abrah.nightmare.portrait.LivePortrait
        val sliders = FloatArray(lp.SLIDERS.size)
        for (kv in spec.split(',').filter { '=' in it }) {
            val (k, v) = kv.split('=', limit = 2)
            val i = lp.SLIDERS.indexOf(k.trim())
            if (i < 0) { say("lp_edit: no slider \"$k\" (${lp.SLIDERS.joinToString()})", bad = true); return }
            sliders[i] = v.toFloatOrNull() ?: 0f
        }
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            try {
                val t0 = System.nanoTime()
                if (only != null && !unchecked && !lp.installed(ctx, only)) lp.installTier(ctx, only)
                val tier = lp.open(ctx, only, unchecked)
                val tOpen = (System.nanoTime() - t0) / 1e6
                val bmp = android.graphics.BitmapFactory.decodeFile(path)
                    ?: run { say("lp_edit: cannot read $path", bad = true); return@withContext }
                val w = bmp.width
                val h = bmp.height
                val px = IntArray(w * h).also { bmp.getPixels(it, 0, w, 0, 0, w, h) }
                // ⭐ Twice: the first run pays the NPU's warm-up, the second is the number to quote.
                var out: IntArray? = null
                val ms = (1..2).map {
                    out = com.abrah.nightmare.portrait.NativePortrait.edit(px, w, h, sliders, false)
                    com.abrah.nightmare.portrait.NativePortrait.lastMs()
                }
                val o = out ?: run { say("lp_edit: ${com.abrah.nightmare.portrait.NativePortrait.lastError()}", bad = true); return@withContext }
                val res = android.graphics.Bitmap.createBitmap(o, w, h, android.graphics.Bitmap.Config.ARGB_8888)
                val dst = java.io.File(ctx.getExternalFilesDir(null), "lp/edit_${System.currentTimeMillis()}.png").apply { parentFile?.mkdirs() }
                dst.outputStream().use { res.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
                say("lp_edit: tier $tier, open ${"%.0f".format(tOpen)} ms, ${w}x$h, edit ${ms.joinToString { "%.0f".format(it) }} ms -> $dst")
            } catch (e: Throwable) {
                say("lp_edit: FAIL ${e.javaClass.simpleName}: ${e.message}", bad = true)
            }
        }
    }

    suspend fun installUpscaler(id: String?) {
        val spec = UpscalerCatalog.byId(id.orEmpty())
        if (spec == null) {
            say("upscaler_install: unknown id \"$id\"-" +
                UpscalerCatalog.ALL.joinToString { it.id }, bad = true)
            return
        }
        val build = spec.buildFor(DeviceProbe.caps())
        if (build == null) {
            say("upscaler_install: no build for this device", bad = true)
            return
        }
        say("upscaler_install: ${spec.label} tier ${build.tier}, ${build.bytes} B")
        try {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                UpscalerCatalog.install(ctx, spec, build, onProgress = { p ->
                    if (p.done == p.total) say("  ${p.phase} ${p.done}/${p.total}")
                })
            }
            // ⚠ The cached list Hires fix and Enlarge read: without this the install was invisible to them until a
            // screen opened (the demo night, 2026-11-10).
            UpscalerCatalog.refresh(ctx)
            say("  ok   installed ${spec.file(ctx).length()} B at ${spec.file(ctx).absolutePath}")
        } catch (e: Throwable) {
            // ⚠⚠ The CLASS as well as the message. The first failure of this
            // downloader left a 0-byte file and no clue; an IOException and an
            // SSLException want opposite fixes.
            say("  FAIL ${e.javaClass.simpleName}: ${e.message}", bad = true)
        }
    }

    /**
     * ⭐ How long the CPU depth estimator takes on THIS phone: `--es arg <picture>`,
     * five runs (the first opens the session). Writes the map to files/swap/.
     */
    private suspend fun depthProbe(arg: String?) {
        val d = com.abrah.nightmare.pose.DepthEstimator
        if (!d.isInstalled(ctx)) return say("depth_probe: install it first (depth_install)", bad = true)
        val src = arg?.let { AddObjects.load(ctx, it) } ?: return say("depth_probe: --es arg <picture path>", bad = true)
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            val square = android.graphics.Bitmap.createScaledBitmap(src, 512, 512, true)
            var map: android.graphics.Bitmap? = null
            for (i in 1..5) {
                val t0 = System.nanoTime()
                map = d.depth(ctx, square)
                say("  run $i: ${(System.nanoTime() - t0) / 1_000_000} ms")
            }
            map?.let {
                val out = java.io.File(ctx.getExternalFilesDir(null), "swap").apply { mkdirs() }
                java.io.File(out, "depth_probe.png").writeBytes(ImageStore.encodePng(it))
            }
        }
        drainBackendLog()
    }

    /** ⭐ Download this phone's build of a ControlNet type from the hosted repo: `--es arg depth`. */
    private suspend fun cnInstall(arg: String?) {
        val type = arg?.trim().orEmpty()
        val b = ControlNetCatalog.buildFor(type) ?: return say("cn_install: no $type build for this chip", bad = true)
        say("cn_install: $type <- ${b.path} (${b.bytes} B)")
        try {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                ControlNetCatalog.install(ctx, type, onProgress = { p -> if (p.total <= 0) say("  ${p.phase}") })
            }
            say("  ok   installed=${ControlNetCatalog.isInstalled(ctx, type)} ${ControlNetCatalog.bytesOnDisk(ctx, type)} B")
        } catch (e: Throwable) {
            say("  FAIL ${e.javaClass.simpleName}: ${e.message}", bad = true)
        }
    }

    private suspend fun depthInstall() {
        val d = com.abrah.nightmare.pose.DepthEstimator
        say("depth_install: ${d.LABEL}, ${d.BYTES} B")
        try {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                d.install(ctx, onProgress = { p -> if (p.total <= 0) say("  ${p.phase}") })
            }
            say("  ok   ${d.bytesOnDisk(ctx)} B at ${d.dir(ctx).absolutePath}")
        } catch (e: Throwable) {
            say("  FAIL ${e.javaClass.simpleName}: ${e.message}", bad = true)
        }
    }

    /** `music_where`: the engine and the model folder, and what is in place (for an adb copy of the weights). */
    private fun musicWhere() {
        val m = com.abrah.nightmare.music.MusicModel
        val e = com.abrah.nightmare.music.MusicEngine
        say("music_where: build ${e.build(ctx)}, YuE2 ${e.yueBuild(ctx)}, Flash ${e.FLASH_BUILD}")
        for (p in listOf(e.music, e.FLASH_PACK.takeIf { CpuFeatures.hasI8mm }).filterNotNull()) {
            say("  ${p.label}: installed ${e.isInstalled(ctx, p)}, ${if (e.bundled(ctx, p)) "in this build" else "downloaded"}, ${p.dir(ctx).absolutePath}")
            for ((name, _, _) in p.files.filter { p.isProgram(it.first) }) say("    ${e.command(ctx, name).joinToString(" ")} (${e.exe(ctx, name).length()} B)")
        }
        say("  model  ${m.dir(ctx).absolutePath}, installed ${m.isInstalled(ctx)} (${m.bytesOnDisk(ctx)} of ${m.bytes} B)")
    }

    /**
     * `music_engine_sideload [remove]`: the engines' archives from the app's external files folder, under their release names, before they are
     * hosted; `remove` takes the downloaded engines away again, as a phone that just updated the app has them.
     */
    private fun musicEngineSideload(arg: String?) {
        val e = com.abrah.nightmare.music.MusicEngine
        for (p in listOf(e.music, e.FLASH_PACK.takeIf { CpuFeatures.hasI8mm }).filterNotNull()) {
            if (arg?.trim() == "remove") {
                p.dir(ctx).deleteRecursively()
                say("music_engine_sideload: ${p.label} removed, installed ${e.isInstalled(ctx, p)}")
                continue
            }
            val f = java.io.File(ctx.getExternalFilesDir(null), p.url.substringAfterLast('/'))
            if (!f.isFile) { say("music_engine_sideload: no ${f.name}", bad = true); continue }
            try {
                e.installFrom(ctx, p, f)
                say("music_engine_sideload: ${p.label} from ${f.name}, installed ${e.isInstalled(ctx, p)}")
            } catch (x: Exception) {
                say("music_engine_sideload FAILED for ${f.name}. ${x.message}", bad = true)
            }
        }
    }

    /**
     * `vlm_engine_before`: text engine 4 from `vlm-engine-4.zip` in the app's external files folder, as a phone that just updated the app has it.
     * The next answer with a network brings the new one ([com.abrah.nightmare.vlm.VlmEngine.update]).
     */
    private suspend fun textEngineBefore() {
        val e = com.abrah.nightmare.vlm.VlmEngine
        val f = java.io.File(ctx.getExternalFilesDir(null), e.BEFORE.url.substringAfterLast('/'))
        if (!f.isFile) return say("vlm_engine_before: no ${f.name}", bad = true)
        try {
            // ⚠ The process keeps the library it has open.
            com.abrah.nightmare.vlm.VisionDescriber.release(ctx)
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { e.installBefore(ctx, f) }
            say("vlm_engine_before: ${e.named(ctx)}, installed ${e.isInstalled(ctx)}")
        } catch (x: java.io.IOException) {
            say("vlm_engine_before FAILED for ${f.name}. ${x.message}", bad = true)
        }
    }

    /**
     * `music_engine_start`: each program of both engines started the way a song starts it, without a model: it prints its usage and ends. What
     * an exec() refusal or a library the linker cannot find looks like is no usage but one line of the system's.
     */
    private suspend fun musicEngineStart() = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val e = com.abrah.nightmare.music.MusicEngine
        for (p in listOf(e.music, e.FLASH_PACK.takeIf { CpuFeatures.hasI8mm }).filterNotNull()) for ((name, _, _) in p.files.filter { p.isProgram(it.first) }) {
            try {
                val q = ProcessBuilder(e.command(ctx, name)).redirectErrorStream(true).directory(ctx.cacheDir).apply {
                    environment()["LD_LIBRARY_PATH"] = "${p.dir(ctx).absolutePath}:/system/lib64:/vendor/lib64"
                }.start()
                q.outputStream.close()
                val said = java.util.concurrent.FutureTask { q.inputStream.bufferedReader().readText() }.also { Thread(it).start() }
                val ended = q.waitFor(20, java.util.concurrent.TimeUnit.SECONDS)
                if (!ended) q.destroyForcibly()
                val lines = said.get(5, java.util.concurrent.TimeUnit.SECONDS).lines().filter { it.isNotBlank() }
                say("music_engine_start: $name ${if (ended) "exit ${q.exitValue()}" else "still running, ended"}, ${lines.size} lines: ${lines.take(3).joinToString(" | ").take(300)}")
            } catch (x: Exception) {
                say("music_engine_start: $name FAILED ${x.message}", bad = true)
            }
        }
        say("music_engine_start: over")
    }

    /** `music_install`: ACE-Step 1.5's three GGUFs (3.7 GB), each to its exact size. */
    private suspend fun musicInstall() {
        val m = com.abrah.nightmare.music.MusicModel
        say("music_install: ${m.LABEL}, ${m.bytes} B")
        try {
            var last = -1
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                m.install(ctx, onProgress = { p ->
                    val pc = (p.fraction * 100).toInt()
                    if (pc / 10 != last / 10) { last = pc; say("  $pc%") }
                })
            }
            say("  ok   ${m.bytesOnDisk(ctx)} B")
        } catch (e: Throwable) {
            say("  FAIL ${e.javaClass.simpleName}: ${e.message}", bad = true)
        }
    }

    /** `music_install_yue`: YuE2 3B Q8_0 and its VAE (4.3 GB). */
    /** `music_install_cover`: YuE2 covers' SheetSage2 and MERT-v2 (1.0 GB, P4). */
    private suspend fun musicInstallCover() {
        val m = com.abrah.nightmare.music.MusicModel
        say("music_install_cover: ${m.COVER_LABEL}, ${m.COVER_FILES.bytes} B")
        try {
            var last = -1
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                m.installCover(ctx, onProgress = { p ->
                    val pc = (p.fraction * 100).toInt()
                    if (pc / 10 != last / 10) { last = pc; say("  $pc%") }
                })
            }
            say("  ok   ${m.coverOnDisk(ctx)} B")
        } catch (e: Throwable) {
            say("  FAIL ${e.javaClass.simpleName}: ${e.message}", bad = true)
        }
    }

    /** `music_install_flash`: ACE-Music V1 Flash, one Q4_0 GGUF (4.9 GB). */
    private suspend fun musicInstallFlash() {
        val m = com.abrah.nightmare.music.MusicModel
        say("music_install_flash: ${m.FLASH_LABEL}, ${m.FLASH_FILES.bytes} B")
        try {
            var last = -1
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                m.installFlash(ctx, onProgress = { p ->
                    val pc = (p.fraction * 100).toInt()
                    if (pc / 10 != last / 10) { last = pc; say("  $pc%") }
                })
            }
            say("  ok   ${m.flashOnDisk(ctx)} B")
        } catch (e: Throwable) {
            say("  FAIL ${e.javaClass.simpleName}: ${e.message}", bad = true)
        }
    }

    private suspend fun musicInstallYue() {
        val m = com.abrah.nightmare.music.MusicModel
        say("music_install_yue: ${m.YUE_LABEL}, ${m.YUE_FILES.bytes} B")
        try {
            var last = -1
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                m.installYue(ctx, onProgress = { p ->
                    val pc = (p.fraction * 100).toInt()
                    if (pc / 10 != last / 10) { last = pc; say("  $pc%") }
                })
            }
            say("  ok   ${m.yueOnDisk(ctx)} B")
        } catch (e: Throwable) {
            say("  FAIL ${e.javaClass.simpleName}: ${e.message}", bad = true)
        }
    }

    /** `music_install_xl`: ACE-Step 1.5 XL turbo's DiT (5.3 GB), with the shared files when missing. */
    private suspend fun musicInstallXl() {
        val m = com.abrah.nightmare.music.MusicModel
        say("music_install_xl: ${m.XL_LABEL}, ${m.xlBytesNeeded(ctx)} B")
        try {
            var last = -1
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                m.installXl(ctx, onProgress = { p ->
                    val pc = (p.fraction * 100).toInt()
                    if (pc / 10 != last / 10) { last = pc; say("  $pc%") }
                })
            }
            say("  ok   ${m.xlOnDisk(ctx)} B")
        } catch (e: Throwable) {
            say("  FAIL ${e.javaClass.simpleName}: ${e.message}", bad = true)
        }
    }

    /**
     * `music caption|seconds|seed|lyrics|device|lmDevice|model|planner|steps|mp3`: one song through the Music flow ([com.abrah.nightmare.canvas.musicWorkflow]),
     * so it passes the executor, the content filter and the Output node as a tap on Run does, then into Movies/Nightmare.
     */
    private suspend fun musicSong(arg: String?) {
        val f = arg.orEmpty().split('|')
        fun at(i: Int) = f.getOrNull(i)?.trim().orEmpty()
        val node = com.abrah.nightmare.music.MusicNode
        if (com.abrah.nightmare.NODE_TYPES[node.name] == null) return say("music: not in this build", bad = true)
        val lyrics = at(3).let { l ->
            if (l.startsWith("@")) java.io.File(ctx.getExternalFilesDir(null), l.drop(1)).takeIf { it.isFile }?.readText()
                ?: return say("music: no ${l.drop(1)} in ${ctx.getExternalFilesDir(null)}", bad = true)
            else l.replace("\\n", "\n")
        }
        node.deviceOverride = at(4).takeIf { it.isNotEmpty() }
        node.lmDeviceOverride = at(5).takeIf { it.isNotEmpty() }
        node.keepWavTo = java.io.File(ctx.getExternalFilesDir(null), "music_last.wav")
        val w0 = com.abrah.nightmare.canvas.musicWorkflow()
        val wf = com.abrah.nightmare.canvas.Workflow(
            w0.graph.copy(
                nodes = w0.graph.nodes.map { n ->
                    when {
                        n.type == "core.prompt" && at(0).isNotEmpty() -> n.copy(params = n.params + ("prompt" to at(0)))
                        n.type == node.name -> n.copy(params = n.params + listOfNotNull(
                            at(1).takeIf { it.isNotEmpty() }?.let { node.SECONDS to it },
                            at(2).takeIf { it.isNotEmpty() }?.let { "seed" to it },
                            lyrics.takeIf { at(3).isNotEmpty() }?.let { node.LYRICS to it },
                            at(6).takeIf { it.isNotEmpty() }?.let { node.MODEL to it },
                            at(7).takeIf { it.isNotEmpty() }?.let { node.PLANNER to it },
                            at(8).takeIf { it.isNotEmpty() }?.let { node.STEPS to it },
                            at(9).takeIf { it.isNotEmpty() }?.let { node.MP3 to it },
                            at(10).takeIf { it.isNotEmpty() }?.let { com.abrah.nightmare.SdSampler.LORAS to it },
                            // ⭐ P4: 12 = Cover, a file in the app's external files folder (as a file:// URI); 13 = Score, `\n` for lines.
                            at(12).takeIf { it.isNotEmpty() }?.let {
                                node.COVER to android.net.Uri.fromFile(java.io.File(ctx.getExternalFilesDir(null), it)).toString()
                            },
                            at(13).takeIf { it.isNotEmpty() }?.let { node.SCORE to it.replace("\\n", "\n") },
                        ))
                        else -> n
                    }
                }
            ),
            w0.positions,
        )
        val p = wf.graph.nodes.first { it.type == node.name }.params
        say("music: ${p[node.SECONDS]} s, seed ${p["seed"]}, device ${node.deviceOverride ?: "auto"}")
        val t0 = System.currentTimeMillis()
        // ⭐ The live preview's timeline (P1): when each part of the song became playable, against the run's start.
        val watch = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default).launch {
            var last = 0.0
            var playing = false
            // ⭐ `listen` (field 11): press Listen at the first playable part, as a person would, and log the player.
            val listen = at(11) == "listen"
            // ⚠ The state still holds the previous run's until this run's engine starts ([MusicPreview.begin] empties it).
            var armed = false
            com.abrah.nightmare.music.MusicPreview.state.collect { st ->
                if (!armed) { if (st.seconds == 0.0 && !st.playing) armed = true else return@collect }
                if (st.seconds > last) {
                    if (last == 0.0 && listen && !st.playing) com.abrah.nightmare.music.MusicPreview.toggle()
                    last = st.seconds
                    say("  preview: ${"%.1f".format(st.seconds)} s playable at ${(System.currentTimeMillis() - t0) / 1000.0} s")
                }
                if (st.playing != playing) {
                    playing = st.playing
                    say("  preview: player ${if (playing) "started" else "stopped"} at ${(System.currentTimeMillis() - t0) / 1000.0} s")
                }
            }
        }
        val r = try {
            runWorkflow(wf, onNode = { n ->
                say("  ${n.id.padEnd(8)} ${n.outcome.name.lowercase().padEnd(7)} ${n.ms} ms  ${n.detail}", bad = n.outcome == Outcome.FAILED)
            })
        } finally {
            // ⭐ With `listen`, the player plays to the end of the song after the render: wait for it (2 min at most).
            if (at(11) == "listen") {
                kotlinx.coroutines.withTimeoutOrNull(120_000) {
                    com.abrah.nightmare.music.MusicPreview.state.first { !it.playing }
                }
                kotlinx.coroutines.delay(500)
            }
            watch.cancel()
            node.deviceOverride = null
            node.keepWavTo = null
            node.lmDeviceOverride = null
        }
        if (r.error != null) return say("music: refused. ${r.error}", bad = true)
        val clip = r.outputs["music"] as? Value.Video ?: return say("music: the flow produced no song", bad = true)
        say("music: done in ${(System.currentTimeMillis() - t0) / 1000.0} s, ${clip.path} (${java.io.File(clip.path).length() / 1024} KB)")
        com.abrah.nightmare.npu.VideoWriter.publish(ctx, java.io.File(clip.path), "music_${System.currentTimeMillis()}.mp4") { say("  $it") }
        images.get(clip.posterId)?.let { sink.image(it) }
    }

    /**
     * `music_import <file>`: a GGUF in the app's external files folder through the Models "+" import's music path
     * ([com.abrah.nightmare.music.MusicImports]): its kind, its K-quant types if any, then the Model ids the node offers.
     */
    private suspend fun musicImport(arg: String?) {
        val f = java.io.File(ctx.getExternalFilesDir(null), arg.orEmpty().trim())
        if (!f.isFile) return say("music_import: no ${f.absolutePath}", bad = true)
        val t0 = System.currentTimeMillis()
        try {
            val got = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                com.abrah.nightmare.music.MusicImports.import(
                    ctx, f.name, open = { f.inputStream() }, pickBytes = f.length(),
                    pickMark = { com.abrah.nightmare.LoraLibrary.markOf(f) },
                )
            }
            val kind = got.kind
            say("music_import: ${f.name} is $kind, kept as ${got.name}${if (got.copied) "" else " (already there, not copied)"}, " +
                "${f.length() shr 20} MB in ${(System.currentTimeMillis() - t0) / 1000.0} s, " +
                "weight types ${com.abrah.nightmare.GgufHeader.cpuMatmulTypes(f).sorted().joinToString().ifEmpty { "Q8_0/Q4_0/float" }}")
            say("  Model ids: ${com.abrah.nightmare.music.MusicImports.ids.joinToString()}")
        } catch (e: Throwable) {
            say("music_import: FAIL ${e.message}", bad = true)
        }
    }

    /** `describe_install [sentences|tags]` — one of the prompt's describe models, both when blank. */
    private suspend fun describeInstall(arg: String?) {
        val which = when (arg?.trim()) {
            "sentences" -> listOf(ImageCaption)
            "tags" -> listOf(ImageTagger)
            // ⚠ Named only: 5.1 GB is never part of "all".
            "vlm" -> listOf(com.abrah.nightmare.vlm.VisionDescriber)
            else -> listOf(ImageCaption, ImageTagger)
        }
        for (c in which) {
            say("describe_install: ${c.label}, ${c.bytes} B")
            try {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    c.install(ctx, onProgress = { p -> if (p.total <= 0) say("  ${p.phase}") })
                }
                say("  ok   ${c.bytesOnDisk(ctx)} B")
            } catch (e: Throwable) {
                say("  FAIL ${e.javaClass.simpleName}: ${e.message}", bad = true)
            }
        }
    }

    /**
     * ⭐ The describe button's own call, timed: twice on one picture (cold, warm),
     * with the peak RSS. `short` / `detailed` / `tags` / `vlm_prose` / `vlm_tags` / `vlm_layout`, then `|<path>`,
     * then for the vision model `|<devices>` ("none" = the CPU alone, "HTP0", "HTP0:0,HTP0:1", "one+nounit" = as an 8s Gen 4, "reset"), `|cpu` to run its
     * vision encoder on the CPU (`|failnpu`: make its NPU read fail, to walk the CPU retry), and `|<model.gguf>` (a path) in place of the installed weights (a quant A/B),
     * then `|<source>` (TG-009: `shipped`, `vl4b`, `vl8b`: that installed model in place of the order, [vlm.PromptSources.Kind]).
     * Prints the source used and the phone's lowest free memory during each call.
     * ⚠ The `:vlm` process reads the devices once: `describe_vlm_exit` between two.
     */
    private suspend fun describeProbe(arg: String?) {
        val parts = arg.orEmpty().split("|")
        val mode = DescribeMode.entries.firstOrNull { it.name.equals(parts[0].trim(), ignoreCase = true) } ?: DescribeMode.SHORT
        val path = parts.getOrNull(1)?.takeIf { it.isNotBlank() }
        // ⭐ "reset": forget the NPU sessions this phone learned (GitHub #151's ladder), then choose as a fresh install does.
        val devicesArg = parts.getOrNull(2)?.trim()
        if (devicesArg == "reset") com.abrah.nightmare.vlm.VisionDescriber.forgetDevices(ctx)
        com.abrah.nightmare.vlm.VisionDescriber.pinRoute(devicesArg)
        com.abrah.nightmare.vlm.VisionDescriber.visionOnCpu = parts.getOrNull(3)?.trim() == "cpu"
        // ⭐ "failnpu": the picture read fails on the NPU as on the S23/S24 Ultra (GitHub #196, #190), to walk the CPU retry.
        com.abrah.nightmare.vlm.VisionDescriber.failNpuPicture = parts.getOrNull(3)?.trim() == "failnpu"
        com.abrah.nightmare.vlm.VisionDescriber.modelOverride = parts.getOrNull(4)?.trim()?.takeIf { it.isNotEmpty() }
        com.abrah.nightmare.vlm.VisionDescriber.sourcePin = com.abrah.nightmare.vlm.PromptSources.kindNamed(parts.getOrNull(5))
        val photo = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            if (path != null) BitmapFactory.decodeFile(path)
            else newestSavedImage()?.let { AddObjects.load(ctx, it) }
        }
        if (photo == null) return say("describe: no photo (${path ?: "nothing saved"})", bad = true)
        val vd = com.abrah.nightmare.vlm.VisionDescriber
        if (mode.vision != null) {
            if (!vd.canDescribe(ctx)) return say("describe: no model for a picture (${vd.missingFor(ctx, picture = true).label} missing). Run describe_install vlm", bad = true)
            say("  source ${sourceLine(vd.source(ctx, picture = true))}")
        } else if (!mode.model.isInstalled(ctx)) return say("describe: ${mode.model.label} not installed. Run describe_install", bad = true)
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            for (k in 0 until 2) {
                val t = System.nanoTime()
                val (text, minFree) = lowestFreeDuring { mode.describe(ctx, photo) }
                val hwm = java.io.File("/proc/self/status").readLines().firstOrNull { it.startsWith("VmHWM") }
                say("  ${mode.name.lowercase()} ${if (k == 0) "cold" else "warm"} ${(System.nanoTime() - t) / 1_000_000} ms ${hwm.orEmpty()}, lowest free ${minFree shr 20} MB")
                say("  \"$text\"")
            }
        }
    }

    /** TG-009: a source for the probe's log, or "none". */
    private fun sourceLine(s: com.abrah.nightmare.vlm.PromptSources.Source?): String =
        s?.let { "${it.kind.name.lowercase()} ${it.model.path}${it.mmproj?.let { m -> " + ${m.name}" }.orEmpty()}${it.from?.let { f -> " (from $f)" }.orEmpty()}" } ?: "none"

    /** ⭐ [block]'s result and the phone's lowest free memory (`availMem`) while it ran, sampled every 250 ms. */
    private fun <T> lowestFreeDuring(block: () -> T): Pair<T, Long> {
        val am = ctx.getSystemService(android.content.Context.ACTIVITY_SERVICE) as android.app.ActivityManager
        fun free() = android.app.ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }.availMem
        val lowest = java.util.concurrent.atomic.AtomicLong(free())
        val stop = java.util.concurrent.atomic.AtomicBoolean(false)
        val sampler = Thread {
            while (!stop.get()) {
                val f = free()
                lowest.accumulateAndGet(f) { a, b -> minOf(a, b) }
                Thread.sleep(250)
            }
        }.apply { isDaemon = true; start() }
        try {
            return block() to lowest.get()
        } finally {
            stop.set(true)
            sampler.join(1000)
        }
    }

    /**
     * `enhance <target>[:<source>[:<sessions>]]|<idea>` (or `|@<file>`): the sparkle's own call, twice. [source] pins one
     * installed model (TG-009: `shipped`, `vl4b`, `vl8b`, `qwen3_8b`, `qwen35_9b`), else the app's order picks; `one` runs it
     * on one NPU session as the 8 Gen 2 does, `one+nounit` as an 8s Gen 4 (GitHub #238), `cpu` on the CPU, `reset` goes back to the chip's own; the source used and the phone's lowest
     * free memory are printed.
     */
    private suspend fun enhanceProbe(arg: String?) {
        val pe = com.abrah.nightmare.vlm.PromptEnhance
        val head = arg.orEmpty().substringBefore('|').trim()
        com.abrah.nightmare.vlm.VisionDescriber.sourcePin = com.abrah.nightmare.vlm.PromptSources.kindNamed(head.split(':').getOrNull(1)?.ifEmpty { null })
        when (head.split(':').getOrNull(2)) {
            null -> Unit
            "reset" -> { com.abrah.nightmare.vlm.VisionDescriber.pinRoute(null); com.abrah.nightmare.vlm.VisionDescriber.forgetDevices(ctx) }
            else -> com.abrah.nightmare.vlm.VisionDescriber.pinRoute(head.split(':', limit = 3)[2])
        }
        val target = com.abrah.nightmare.vlm.PromptEnhance.Target.entries.firstOrNull { it.name.equals(head.substringBefore(':'), ignoreCase = true) }
            ?: return say("enhance: target is one of ${com.abrah.nightmare.vlm.PromptEnhance.Target.entries.joinToString { it.name.lowercase() }}", bad = true)
        var idea = arg.orEmpty().substringAfter('|', "").trim()
        if (idea.startsWith("@")) idea = runCatching { java.io.File(idea.drop(1)).readText() }.getOrDefault("")
        if (idea.isBlank()) return say("enhance: no idea after the |", bad = true)
        val vd = com.abrah.nightmare.vlm.VisionDescriber
        if (!vd.canEnhance(ctx)) return say("enhance: no model (${vd.missingFor(ctx, picture = false).label} missing). Run describe_install vlm", bad = true)
        say("  source ${sourceLine(vd.source(ctx, picture = false))}")
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            for (k in 0 until 2) {
                val t = System.nanoTime()
                // ⭐ The button's own path, its screening included ([com.abrah.nightmare.vlm.PromptEnhance.write]); the raw answer kept for an unusable one.
                var answer = ""
                val (out, minFree) = lowestFreeDuring { runCatching { pe.write(target, idea, seed = 1000 + k, own = com.abrah.nightmare.vlm.PromptStore.own(ctx, com.abrah.nightmare.vlm.PromptSlot(target.instructions.kind))) { ask -> vd.rewrite(ctx, ask).also { answer = it } } } }
                val raw = out.map { answer }
                val ms = (System.nanoTime() - t) / 1_000_000
                raw.onFailure { e -> say("  enhance ${target.name.lowercase()} FAILED in $ms ms: ${e.message}", bad = true) }
                val text = out.getOrNull()
                say("  enhance ${target.name.lowercase()} ${if (k == 0) "cold" else "warm"} $ms ms, ${raw.getOrNull()?.length ?: 0} chars, ${if (text == null) "UNUSABLE" else "ok"}, lowest free ${minFree shr 20} MB")
                (text ?: raw.getOrNull().orEmpty()).chunked(900).forEach { say("  | $it") }
            }
        }
    }

    /** `ip_install [plus|face]` — the IP-Adapter encoder (shared) and one adapter's head. */
    private suspend fun ipInstall(arg: String?) {
        val adapter = arg?.takeIf { it.isNotBlank() } ?: IpAdapter.PLUS
        say("ip_install: $adapter, ${IpAdapter.bytesToFetch(ctx, adapter)} B to fetch")
        try {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                IpAdapter.install(ctx, adapter, onProgress = { p -> if (p.total <= 0) say("  ${p.phase}") })
            }
            say("  ok   ${IpAdapter.bytesOnDisk(ctx)} B at ${IpAdapter.dir(ctx).absolutePath}")
        } catch (e: Throwable) {
            say("  FAIL ${e.javaClass.simpleName}: ${e.message}", bad = true)
        }
    }

    private suspend fun filterInstall() {
        val f = ContentFilter
        say("filter_install: ${f.LABEL}, ${f.BYTES} B")
        try {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                f.install(ctx, onProgress = { p -> if (p.total <= 0) say("  ${p.phase}") })
            }
            say("  ok   ${f.bytesOnDisk(ctx)} B at ${f.dir(ctx).absolutePath}")
        } catch (e: Throwable) {
            say("  FAIL ${e.javaClass.simpleName}: ${e.message}", bad = true)
        }
    }

    /** ⭐ `filter_score <file>[,<file>...]`: each picture's NSFW score and the ms it took (the first pays the session). */
    private suspend fun filterScore(arg: String?) {
        val paths = arg?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
        if (paths.isEmpty()) return say("filter_score: give --es arg <file>[,<file>...]", bad = true)
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            for (path in paths) {
                val bmp = android.graphics.BitmapFactory.decodeFile(path)
                if (bmp == null) { say("  $path: not a picture", bad = true); continue }
                val t0 = System.nanoTime()
                val score = ContentFilter.score(ctx, bmp)
                val ms = (System.nanoTime() - t0) / 1_000_000
                say("  ${java.io.File(path).name} ${bmp.width}x${bmp.height}: " +
                    (score?.let { "%.4f %s".format(it, if (it > ContentFilter.THRESHOLD) "HIDDEN" else "shown") } ?: "model missing") + " in $ms ms")
                bmp.recycle()
            }
        }
    }

    private suspend fun detailerInstall() {
        val d = com.abrah.nightmare.detail.PartDetector
        say("detailer_install: ${d.LABEL}, ${d.BYTES} B")
        try {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                d.install(ctx, onProgress = { p -> if (p.total <= 0) say("  ${p.phase}") })
            }
            say("  ok   ${d.bytesOnDisk(ctx)} B at ${d.dir(ctx).absolutePath}")
        } catch (e: Throwable) {
            say("  FAIL ${e.javaClass.simpleName}: ${e.message}", bad = true)
        }
    }

    /**
     * ⭐ `detail_run` + `--es arg "faces|hands|both[,<model id>[,<W>x<H>]]"`: prompt, sampler, output through the executor
     * twice at seed 12345, the Fix switches off then on, into `files/detail_run/` (off.png, on.png). Proves
     * the detail pass the way [loraNode] proves LoRAs: through the node, not around it.
     */
    /** ⭐ `detail_run`'s shots: close-up, half body, full body pair, a group, hands. Neutral and clothed. */
    private val DETAIL_SHOTS = listOf(
        "close-up portrait photo of a middle-aged man with a grey beard, wearing a blue sweater, soft window light",
        "half body photo of a young woman in a red coat standing on a city street, looking at the camera",
        "full body photo of two friends waving at the camera in a park, faces and hands visible",
        "photo of four colleagues in business clothes standing together in an office, smiling at the camera",
        "photo of a woman holding a coffee cup with both hands at a cafe table, hands in focus",
    )

    private suspend fun detailRun(arg: String?) {
        val parts = arg.orEmpty().split(",")
        val which = parts.getOrNull(0)?.trim().orEmpty().ifEmpty { "faces" }
        val spec = ModelCatalog.byId(parts.getOrNull(1)?.trim()?.ifEmpty { null } ?: SelectedModel.id)
            ?: return say("detail_run: no such model", bad = true)
        // ⭐ An optional size (GitHub #46: a 576x1024 portrait came back with its face pasted lower, a seam through it).
        val size = parts.getOrNull(2)?.trim()?.split("x")?.mapNotNull { it.toIntOrNull() }?.takeIf { it.size == 2 }
        val rw = size?.get(0) ?: spec.native.width
        val rh = size?.get(1) ?: spec.native.height
        // ⭐ A shot (the user's call 2026-10-19, "a proper test of the detailer flows"): which picture the fix gets.
        val shot = parts.getOrNull(3)?.trim()?.toIntOrNull()?.coerceIn(0, DETAIL_SHOTS.size - 1)
        val key = ContextKey(ModelCatalog.backendTypeOf(spec.id), spec.id, if (spec.isDit) ModelCatalog.DIT_RES.width else rw, if (spec.isDit) ModelCatalog.DIT_RES.height else rh)
        val out = java.io.File(ctx.getExternalFilesDir(null), "detail_run").apply { mkdirs() }
        suspend fun leg(label: String, on: Boolean) {
            if (!ensureBackend(key)) return say("  $label: no backend", bad = true)
            val d = com.abrah.nightmare.detail.Detailer
            val sampler = Node(
                "generate", SdSampler.typeFor(spec.family, inpaint = false),
                params = mapOf(
                    "model" to spec.id, "width" to rw.toString(), "height" to rh.toString(),
                    "seed" to "12345",
                    d.FIX_FACES to (on && which != "hands").toString(),
                    d.FIX_HANDS to (on && which != "faces").toString(),
                ),
                inputs = mapOf("prompt" to com.abrah.nightmare.Source("prompt", "prompt")),
            )
            val wf = com.abrah.nightmare.canvas.Workflow(
                Graph(listOf(
                    Node("prompt", "core.prompt", params = mapOf(
                        "prompt" to if (shot != null) DETAIL_SHOTS[shot]
                            else if (size != null) "photo of a young woman with long brown hair in a white dress standing in a park, looking at the camera"
                            else "full body photo of two friends waving at the camera in a park, faces and hands visible",
                        "negative" to "worst quality, low quality, blurry, lowres, watermark, text",
                    )),
                    sampler,
                    Node("output", "core.output", inputs = mapOf("media" to com.abrah.nightmare.Source("generate", "image"))),
                )),
                positions = emptyMap(),
            )
            val t0 = System.currentTimeMillis()
            val r = runWorkflow(wf, onNode = { n ->
                say("    ${n.id.padEnd(9)} ${n.outcome.name.lowercase().padEnd(7)} ${n.ms} ms  ${n.detail}", bad = n.outcome == Outcome.FAILED)
            })
            if (r.error != null) return say("  $label refused. ${r.error}", bad = true)
            val img = r.outputs["output"] as? Value.Image ?: return say("  $label produced no image", bad = true)
            val png = images.png(img.id) ?: return say("  $label: not in the store", bad = true)
            java.io.File(out, "$label.png").writeBytes(png)
            say("  $label ok ${System.currentTimeMillis() - t0} ms, ${img.w}x${img.h}")
        }
        say("detail_run: $which on ${spec.id}")
        leg("off", false)
        com.abrah.nightmare.detail.Detailer.debugSink = { name, bmp ->
            java.io.File(out, "on-$name.png").writeBytes(ImageStore.encodePng(bmp))
            say("    saved on-$name.png ${bmp.width}x${bmp.height}")
        }
        try { leg("on", true) } finally { com.abrah.nightmare.detail.Detailer.debugSink = null }
        detailSharpness(java.io.File(out, "off.png"), java.io.File(out, "on.png"), which, spec)
        say("detail_run: done")
    }

    /**
     * ⭐ Per found face / hand: its size against the model's canvas (above 1.0 the redraw is SMALLER than the part,
     * then enlarged back: the "blurrier" suspect), and the sharpness inside it before and after (variance of the
     * Laplacian on grey; higher is sharper). A tester (2026-10-19): faces came back blurrier, hands sometimes gone.
     */
    private fun detailSharpness(off: java.io.File, on: java.io.File, which: String, spec: ModelSpec) {
        val a = android.graphics.BitmapFactory.decodeFile(off.path) ?: return
        val b = android.graphics.BitmapFactory.decodeFile(on.path) ?: return
        val d = com.abrah.nightmare.detail.Detailer
        val det = com.abrah.nightmare.detail.PartDetector
        for (part in com.abrah.nightmare.detail.PartDetector.Part.entries) {
            if ((part.name == "FACE" && which == "hands") || (part.name == "HAND" && which == "faces")) continue
            val boxes = d.chosen(det.detect(ctx, a, part).orEmpty(), a.width, a.height)
            say("  ${part.name.lowercase()}: ${boxes.size} found")
            for (box in boxes) {
                val g = d.grown(box, a.width, a.height)
                val side = maxOf(g[2] - g[0], g[3] - g[1])
                val scale = side.toFloat() / minOf(spec.native.width, spec.native.height)
                say("    box ${g.joinToString(",")}  cut/canvas %.2f  sharp off %.0f on %.0f".format(
                    scale, laplacianVar(a, g), laplacianVar(b, g)))
            }
        }
    }

    /** ⚠ Pure: variance of the 4-neighbour Laplacian of grey inside [r] (l, t, r, b). */
    private fun laplacianVar(bmp: android.graphics.Bitmap, r: IntArray): Double {
        val w = r[2] - r[0]
        val h = r[3] - r[1]
        if (w < 3 || h < 3) return 0.0
        val px = IntArray(w * h).also { bmp.getPixels(it, 0, w, r[0], r[1], w, h) }
        fun grey(i: Int) = ((px[i] shr 16 and 255) * 299 + (px[i] shr 8 and 255) * 587 + (px[i] and 255) * 114) / 1000.0
        var sum = 0.0
        var sq = 0.0
        var n = 0
        for (y in 1 until h - 1) for (x in 1 until w - 1) {
            val i = y * w + x
            val l = grey(i - 1) + grey(i + 1) + grey(i - w) + grey(i + w) - 4 * grey(i)
            sum += l; sq += l * l; n++
        }
        val mean = sum / n
        return sq / n - mean * mean
    }

    private suspend fun poseInstall() {
        val pose = com.abrah.nightmare.pose.PoseDetector
        say("pose_install: ${pose.LABEL}, ${pose.BYTES} B")
        try {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                pose.install(ctx, onProgress = { p -> if (p.total <= 0) say("  ${p.phase}") })
            }
            say("  ok   ${pose.bytesOnDisk(ctx)} B at ${pose.dir(ctx).absolutePath}")
        } catch (e: Throwable) {
            say("  FAIL ${e.javaClass.simpleName}: ${e.message}", bad = true)
        }
    }

    /** ⭐ Smooth motion's IFRNet set ([com.abrah.nightmare.npu.FrameInterp]), fetched as the Tools row does. */
    private suspend fun interpInstall() {
        val fi = com.abrah.nightmare.npu.FrameInterp
        say("interp_install: ${fi.LABEL}, tier ${fi.tierFor()}, ${fi.BYTES} B")
        try {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                fi.install(ctx, onProgress = { p -> if (p.total <= 0) say("  ${p.phase}") })
            }
            say("  ok   ${fi.bytesOnDisk(ctx)} B at ${fi.dir(ctx).absolutePath}, installed=${fi.isInstalled(ctx)}")
        } catch (e: Throwable) {
            say("  FAIL ${e.javaClass.simpleName}: ${e.message}", bad = true)
        }
    }

    private suspend fun wholeBodyInstall() {
        val wb = com.abrah.nightmare.pose.WholeBodyPose
        say("wholebody_install: ${wb.LABEL}, ${wb.missingBytes(ctx)} B")
        try {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                wb.install(ctx, onProgress = { p -> if (p.total <= 0) say("  ${p.phase}") })
            }
            say("  ok   ${wb.bytesOnDisk(ctx)} B at ${wb.dir(ctx).absolutePath}, installed=${wb.isInstalled(ctx)}, pictures=${wb.readsPictures(ctx)}")
        } catch (e: Throwable) {
            say("  FAIL ${e.javaClass.simpleName}: ${e.message}", bad = true)
        }
    }

    private suspend fun snapRefInstall() {
        say("snapref_install: ${SnapRef.LABEL}, ${SnapRef.BYTES} B")
        try {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                SnapRef.install(ctx, onProgress = { p -> if (p.total <= 0) say("  ${p.phase}") })
            }
            say("  ok   ${SnapRef.bytesOnDisk(ctx)} B at ${SnapRef.dir(ctx).absolutePath}, installed=${SnapRef.isInstalled(ctx, 2)}")
        } catch (e: Throwable) {
            say("  FAIL ${e.javaClass.simpleName}: ${e.message}", bad = true)
        }
    }

    private suspend fun cutoutInstall() {
        val c = com.abrah.nightmare.segment.Cutout
        say("cutout_install: ${c.LABEL}, ${c.BYTES} B")
        try {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                c.install(ctx, onProgress = { p -> if (p.total <= 0) say("  ${p.phase}") })
            }
            say("  ok   ${c.bytesOnDisk(ctx)} B at ${c.dir(ctx).absolutePath}")
        } catch (e: Throwable) {
            say("  FAIL ${e.javaClass.simpleName}: ${e.message}", bad = true)
        }
    }

    /** ⭐ `cutout <file>[,<file>...]`: each picture's matte and cut-out, with the ms each took (every one opens the model). */
    private suspend fun cutoutProbe(arg: String?) {
        val paths = arg?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
        if (paths.isEmpty()) return say("cutout: give --es arg <file>[,<file>...]", bad = true)
        val out = java.io.File(ctx.getExternalFilesDir(null), "cutout").apply { mkdirs() }
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            for (path in paths) {
                val bmp = android.graphics.BitmapFactory.decodeFile(path)
                if (bmp == null) { say("  $path: not a picture", bad = true); continue }
                try {
                    val t0 = android.os.SystemClock.elapsedRealtime()
                    val matte = com.abrah.nightmare.segment.Cutout.matte(ctx, bmp)
                    val t1 = android.os.SystemClock.elapsedRealtime()
                    val cut = Matte.cut(bmp, matte)
                    val t2 = android.os.SystemClock.elapsedRealtime()
                    val name = java.io.File(path).nameWithoutExtension
                    java.io.File(out, "${name}_matte.png").outputStream().use { matte.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
                    java.io.File(out, "${name}_cut.png").outputStream().use { cut.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
                    say("  $name ${bmp.width}x${bmp.height}: matte ${t1 - t0} ms, cut ${t2 - t1} ms, matte ${matte.width}x${matte.height}")
                } catch (e: Throwable) {
                    say("  $path: FAIL ${e.javaClass.simpleName}: ${e.message}", bad = true)
                }
            }
            say("cutout: done")
        }
    }

    private suspend fun mossSnapRefInstall() {
        say("snapref_moss_install: ${MossSnapRef.LABEL}, ${MossSnapRef.BYTES} B")
        try {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                MossSnapRef.install(ctx, onProgress = { p -> if (p.total <= 0) say("  ${p.phase}") })
            }
            say("  ok   ${MossSnapRef.bytesOnDisk(ctx)} B at ${MossSnapRef.dir(ctx).absolutePath}, installed=${MossSnapRef.isInstalled(ctx)}")
        } catch (e: Throwable) {
            say("  FAIL ${e.javaClass.simpleName}: ${e.message}", bad = true)
        }
    }

    private suspend fun segmenterInstall() {
        val seg = com.abrah.nightmare.segment.Segmenter
        say("segmenter_install: ${seg.LABEL}, ${seg.BYTES} B")
        try {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                seg.install(ctx, onProgress = { p -> if (p.total <= 0) say("  ${p.phase}") })
            }
            say("  ok   ${seg.bytesOnDisk(ctx)} B at ${seg.dir(ctx).absolutePath}")
        } catch (e: Throwable) {
            say("  FAIL ${e.javaClass.simpleName}: ${e.message}", bad = true)
        }
    }

    /**
     * ⭐⭐ One tap, measured and LOOKED at: the trunk and decode times, each
     * candidate written as a PNG to pull, and a second segment of the same point
     * byte-compared against the first (determinism is what storing a tap as a
     * point relies on — `docs/SEGMENTER.md` §3).
     *
     * ⚠ The second segment goes through a FRESH model (`close()` first), or the
     * cache would answer it and the comparison would prove nothing.
     */
    private suspend fun segmentProbe(arg: String?) {
        val seg = com.abrah.nightmare.segment.Segmenter
        val parts = arg.orEmpty().split(",")
        val x = parts.getOrNull(0)?.toFloatOrNull() ?: 0.5f
        val y = parts.getOrNull(1)?.toFloatOrNull() ?: 0.5f
        val path = parts.getOrNull(2)
        if (!seg.isInstalled(ctx)) {
            say("segment: not installed. Run segmenter_install", bad = true)
            return
        }
        val photo = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            if (path != null) android.graphics.BitmapFactory.decodeFile(path)
            else newestSavedImage()?.let { uri ->
                ctx.contentResolver.openInputStream(android.net.Uri.parse(uri))
                    ?.use { android.graphics.BitmapFactory.decodeStream(it) }
            }
        }
        if (photo == null) {
            say("segment: no photo (${path ?: "nothing in Pictures/${ImageSaver.FOLDER}"})", bad = true)
            return
        }
        say("segment: ${photo.width}x${photo.height} at $x,$y")
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            seg.close()
            val t0 = System.nanoTime()
            val a = seg.segment(ctx, photo, x, y)
            val ms = (System.nanoTime() - t0) / 1_000_000
            if (a == null) {
                say("  miss. Nothing contains the tap ($ms ms, open + trunk + decode)", bad = true)
                return@withContext
            }
            val out = java.io.File(ctx.getExternalFilesDir(null), "segment").apply { mkdirs() }
            fun bytes(b: android.graphics.Bitmap): ByteArray =
                java.nio.ByteBuffer.allocate(b.rowBytes * b.height).also { b.copyPixelsToBuffer(it) }.array()
            a.candidates.forEachIndexed { i, c ->
                // ⚠ As a black/white mask, the way the sampler will see it.
                val m = com.abrah.nightmare.MaskRaster.rasterise(
                    com.abrah.nightmare.MaskState(listOf(com.abrah.nightmare.MaskOp.Placed(c))),
                    photo.width, photo.height,
                )
                java.io.File(out, "cand$i.png").outputStream().use {
                    m.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
                }
                val cover = bytes(c).count { (it.toInt() and 0xFF) >= 128 } * 100f / (c.width * c.height)
                say("  cand$i ${c.width}x${c.height} covers ${"%.1f".format(cover)}%" +
                    if (i == a.default) "  <- default" else "")
            }
            say("  first tap $ms ms (open + trunk + decode); PNGs in ${out.absolutePath}")
            val t1 = System.nanoTime()
            seg.segment(ctx, photo, x + 0.0004f, y) // cache miss, same photo: trunk kept
            say("  second point ${(System.nanoTime() - t1) / 1_000_000} ms (trunk cached)")
            seg.close()
            val b = seg.segment(ctx, photo, x, y)
            val same = b != null && b.default == a.default && b.candidates.size == a.candidates.size &&
                a.candidates.indices.all { bytes(a.candidates[it]).contentEquals(bytes(b.candidates[it])) }
            say("  deterministic across a fresh model: $same", bad = !same)
        }
    }

    /**
     * ⭐⭐ Is a human PARSER cheap enough to be the text-prompt segmenter?
     * SegFormer-B2 fine-tuned on ATR (`mattmdjaga/segformer_b2_clothes`, 27.4M,
     * fp32 ONNX) takes a photo and returns ALL 18 labels in one pass — hat,
     * hair, face, the garments, each limb — so "clothes" and "head" are unions
     * of labels rather than a prompt, and switching target costs nothing.
     * The question this op answers is the only one that decides it: what does
     * that one pass cost on this phone's CPU? (`docs/SEGMENTER.md` §6.)
     *
     * ⚠ MEASUREMENT ONLY — no catalogue entry, no download, no node. The model
     * is whatever has been pushed to `files/parse/`, named by the arg's second
     * half and defaulting to `model.onnx`.
     *
     * ⚠ The photo is SQUASHED to 512², the opposite of [SegmentModel]'s
     * letterbox, and deliberately: the model's own `preprocessor_config.json`
     * says `size {512, 512}` with bilinear resample and no padding, so that is
     * what the weights were shown.
     */
    private suspend fun parseProbe(arg: String?) {
        val dir = java.io.File(ctx.getExternalFilesDir(null), "parse").apply { mkdirs() }
        // `<photo>` or `<photo>,<model filename>` — the second half is how two
        // exports are compared on the same picture in one session.
        val parts = arg.orEmpty().split(",")
        val photoPath = parts.getOrNull(0)?.takeIf { it.isNotBlank() }
        val model = java.io.File(dir, parts.getOrNull(1)?.takeIf { it.isNotBlank() } ?: "model.onnx")
        if (!model.isFile) {
            say("parse_probe: push an .onnx to ${model.absolutePath}", bad = true)
            return
        }
        val photo = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            if (photoPath != null) BitmapFactory.decodeFile(photoPath)
            else newestSavedImage()?.let { uri ->
                ctx.contentResolver.openInputStream(android.net.Uri.parse(uri))
                    ?.use { BitmapFactory.decodeStream(it) }
            }
        }
        if (photo == null) {
            say("parse_probe: no photo (${photoPath ?: "nothing in Pictures/" + ImageSaver.FOLDER})", bad = true)
            return
        }
        say("parse_probe: ${photo.width}x${photo.height}, ${model.name} ${model.length()} B")

        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            val env = Onnx.env("nightmare-parse")
            var t = System.nanoTime()
            val session = try {
                env.createSession(
                    model.absolutePath,
                    // ⚠ 4, to match SegmentModel: letting ORT pick oversubscribes big.LITTLE.
                    ai.onnxruntime.OrtSession.SessionOptions().apply { setIntraOpNumThreads(4) },
                )
            } catch (e: Throwable) {
                say("  FAIL open ${e.javaClass.simpleName}: ${e.message}", bad = true)
                return@withContext
            }
            say("  open ${(System.nanoTime() - t) / 1_000_000} ms")
            session.use { ses ->
                val inName = ses.inputNames.first()
                val outName = ses.outputNames.first()

                t = System.nanoTime()
                val dim = 512
                val square = Bitmap.createBitmap(dim, dim, Bitmap.Config.ARGB_8888)
                android.graphics.Canvas(square).drawBitmap(
                    photo, null, android.graphics.Rect(0, 0, dim, dim),
                    android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG),
                )
                val n = dim * dim
                val px = IntArray(n)
                square.getPixels(px, 0, dim, 0, 0, dim, dim)
                square.recycle()
                // NCHW float32, rescale 1/255 then ImageNet mean/std — the
                // numbers are the model's own preprocessor config.
                val mean = floatArrayOf(0.485f, 0.456f, 0.406f)
                val std = floatArrayOf(0.229f, 0.224f, 0.225f)
                val buf = java.nio.FloatBuffer.allocate(3 * n)
                for (c in 0 until 3) {
                    val shift = 16 - 8 * c
                    for (i in 0 until n) {
                        buf.put(((px[i] shr shift and 0xFF) / 255f - mean[c]) / std[c])
                    }
                }
                buf.rewind()
                say("  preprocess ${(System.nanoTime() - t) / 1_000_000} ms ($inName -> $outName)")

                val input = ai.onnxruntime.OnnxTensor.createTensor(
                    env, buf, longArrayOf(1, 3, dim.toLong(), dim.toLong()),
                )
                var labels: ByteArray? = null
                var ow = 0
                var oh = 0
                var classes = 0
                input.use { tensor ->
                    val runs = 4
                    for (k in 0 until runs) {
                        t = System.nanoTime()
                        try {
                            ses.run(mapOf(inName to tensor)).use { out ->
                                val ms = (System.nanoTime() - t) / 1_000_000
                                say("  run $k  $ms ms" + if (k == 0) "   <- cold" else "")
                                if (k == runs - 1) {
                                    val logits = out.associate { it.key to it.value }[outName]
                                        as ai.onnxruntime.OnnxTensor
                                    val shape = logits.info.shape
                                    classes = shape[1].toInt()
                                    oh = shape[2].toInt()
                                    ow = shape[3].toInt()
                                    val f = logits.floatBuffer
                                    val plane = ow * oh
                                    // argmax over the class axis, one byte per pixel.
                                    val best = ByteArray(plane)
                                    val top = FloatArray(plane) { f.get(it) }
                                    for (c in 1 until classes) {
                                        val base = c * plane
                                        for (i in 0 until plane) {
                                            val v = f.get(base + i)
                                            if (v > top[i]) {
                                                top[i] = v
                                                best[i] = c.toByte()
                                            }
                                        }
                                    }
                                    labels = best
                                }
                            }
                        } catch (e: Throwable) {
                            say("  FAIL run ${e.javaClass.simpleName}: ${e.message}", bad = true)
                            return@withContext
                        }
                    }
                }
                val lab = labels
                if (lab == null) {
                    say("  no logits read", bad = true)
                    return@withContext
                }
                say("  logits ${classes}x${oh}x${ow}")

                // ⚠ Coverage and the PNGs are what says whether it FOUND the
                // clothes, which is the half a millisecond count cannot report.
                val counts = IntArray(classes)
                for (b in lab) counts[b.toInt() and 0xFF]++
                val plane = ow * oh
                fun pct(c: Int) = c * 100f / plane
                for (c in 0 until classes) {
                    if (counts[c] == 0) continue
                    val name = ATR_LABELS.getOrElse(c) { "class" + c }
                    say("    $c $name ${"%.1f".format(pct(counts[c]))}%")
                }

                fun write(tag: String, want: IntArray) {
                    val alpha = ByteArray(plane)
                    var hit = 0
                    for (i in 0 until plane) {
                        if ((lab[i].toInt() and 0xFF) in want) {
                            alpha[i] = 255.toByte()
                            hit++
                        }
                    }
                    if (hit == 0) {
                        say("    $tag. Empty", bad = true)
                        return
                    }
                    val bmp = com.abrah.nightmare.segment.SegmentModel.alphaBitmap(alpha, ow, oh)
                    val m = MaskRaster.rasterise(
                        MaskState(listOf(MaskOp.Placed(bmp))), photo.width, photo.height,
                    )
                    java.io.File(dir, "${model.nameWithoutExtension}_$tag.png").outputStream().use {
                        m.compress(Bitmap.CompressFormat.PNG, 100, it)
                    }
                    say("    $tag ${"%.1f".format(pct(hit))}%  -> ${model.nameWithoutExtension}_$tag.png")
                }
                // The unions a user would actually ask for by name.
                write("clothes", intArrayOf(4, 5, 6, 7, 8, 17))
                write("head", intArrayOf(1, 2, 3, 11))
                write("hair", intArrayOf(2))
                write("skin", intArrayOf(11, 12, 13, 14, 15))
                say("  PNGs in ${dir.absolutePath}")
            }
        }
    }

    /** `mattmdjaga/segformer_b2_clothes`' own label order (the ATR set). */
    private val ATR_LABELS = listOf(
        "Background", "Hat", "Hair", "Sunglasses", "Upper-clothes", "Skirt",
        "Pants", "Dress", "Belt", "Left-shoe", "Right-shoe", "Face",
        "Left-leg", "Right-leg", "Left-arm", "Right-arm", "Bag", "Scarf",
    )

    /** How many images this app has in its gallery folder. */
    private fun countSaved(): Int {
        val projection = arrayOf(android.provider.MediaStore.Images.Media._ID)
        val where = android.provider.MediaStore.Images.Media.RELATIVE_PATH + " LIKE ?"
        return ctx.contentResolver.query(
            android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            projection, where, arrayOf("%${ImageSaver.FOLDER}%"), null,
        )?.use { it.count } ?: -1
    }

    /**
     * ⭐ Save a workflow, read it back, and check it is the same graph — on the
     * device's own filesystem rather than a temp folder.
     *
     * ⚠ The JVM tests cover the format; this covers the things only a device
     * has: real app storage, real permissions, and a real `filesDir` that
     * survives the app but not an uninstall.
     */
    suspend fun workflowRoundTrip() {
        val dir = java.io.File(ctx.filesDir, "workflows")
        val store = com.abrah.nightmare.canvas.WorkflowStore(dir)
        val wf = com.abrah.nightmare.canvas.defaultWorkflow()
        try {
            store.save("smoke", wf, nodeTypes())
        } catch (e: Exception) {
            say("workflow_io: save FAILED. ${e.javaClass.simpleName}: ${e.message}", bad = true)
            return
        }
        val file = store.file("smoke")
        say("workflow_io: wrote ${file.length()} B to ${file.absolutePath}")

        val back = try {
            store.load("smoke")
        } catch (e: Exception) {
            say("workflow_io: load FAILED. ${e.message}", bad = true)
            return
        }
        if (back == null) {
            say("workflow_io: nothing loaded back", bad = true)
            return
        }
        // ⚠ The GRAPH is compared, not the file text: what matters is that the
        // executor would run the same thing, and two files can differ in
        // whitespace while meaning the same graph.
        if (back.workflow.graph == wf.graph && back.workflow.positions == wf.positions) {
            say("  ok   ${back.workflow.graph.nodes.size} nodes round-tripped, " +
                "positions intact")
        } else {
            say("  FAIL the graph changed across a save/load", bad = true)
            return
        }
        val missing = com.abrah.nightmare.canvas.missingRequirements(back.requires, nodeTypes())
        say("  requires ${back.requires.size} plugin(s), ${missing.size} missing")
    }

    /**
     * ⭐ What does a live preview cost?
     *
     * The canvas will want the partially-denoised image inside the node, and
     * the backend has forwarded preview frames all along — nothing ever asked
     * for them. Before the canvas depends on it, the number has to exist: a
     * preview is a whole **VAE decode** (~190 ms measured) against a ~130 ms
     * sampler step, so a stride of 1 would more than double a render.
     *
     * ⚠ Measured against a CONTROL in the same pass — the identical render with
     * previews off — because a per-step cost quoted from one run is a cost
     * quoted against nothing.
     *
     * ⚠ A warm-up render first. The first sample after a backend start pays for
     * graph warm-up, and attributing that to previews would overstate them by
     * more than they cost.
     */
    suspend fun previewCost() {
        val steps = 20
        val stride = 4

        say("preview: warming up (the first render after a start is not representative)")
        when (val w = Ops.sample(prompt = PREVIEW_PROMPT, negative = PREVIEW_NEG,
            steps = 8, seed = 4242)) {
            is Ops.Result.Err -> {
                say("preview: warm-up FAILED http ${w.code}. ${w.body.take(160)}", bad = true)
                return
            }
            is Ops.Result.Ok -> say("  warm-up ${w.value.serverMs} ms")
        }

        // ⚠ Different seeds for the two runs, so neither can be served from a
        // cache the other filled. Same everything else.
        val off = Ops.sample(prompt = PREVIEW_PROMPT, negative = PREVIEW_NEG,
            steps = steps, seed = 101)
        val plain = when (off) {
            is Ops.Result.Err -> {
                say("preview: control FAILED http ${off.code}", bad = true); return
            }
            is Ops.Result.Ok -> off.value
        }
        say("  control  ${plain.serverMs} ms for $steps steps " +
            "(${plain.serverMs / steps} ms/step), ${plain.previewFrames} previews")

        var lastPreview: ByteArray? = null
        var previewBytes = 0L
        val on = Ops.sample(
            prompt = PREVIEW_PROMPT, negative = PREVIEW_NEG, steps = steps, seed = 102,
            previewStride = stride,
            onProgress = { p ->
                sink.progress(p.step to p.total)
                p.preview?.let { lastPreview = it; previewBytes += it.size }
            },
        )
        sink.progress(null)
        val withPreviews = when (on) {
            is Ops.Result.Err -> {
                say("preview: preview run FAILED http ${on.code}. ${on.body.take(160)}",
                    bad = true)
                return
            }
            is Ops.Result.Ok -> on.value
        }

        val n = withPreviews.previewFrames
        say("  previews ${withPreviews.serverMs} ms for $steps steps, " +
            "$n frames at stride $stride, ${previewBytes / 1024} KB total")

        if (n == 0) {
            // ⚠ A real outcome, not a measurement. `previewSupported()` is a
            // pipeline capability, so a backend that cannot preview must say so
            // rather than be reported as "previews are free".
            say("  FAIL asked for previews and got none. The pipeline may not " +
                "support them, or the request fields are wrong", bad = true)
            return
        }

        val extra = withPreviews.serverMs - plain.serverMs
        say("  ⇒ ${extra} ms extra, ${extra / n} ms per preview " +
            "against ${plain.serverMs / steps} ms per step")

        // The picture itself: a partially-denoised latent decodes to something
        // recognisable but soft, and looking at it is the only way to tell a
        // real preview from a decode of noise.
        lastPreview?.let { bytes ->
            val bmp = images.decode(bytes)
            if (bmp == null) {
                say("  FAIL the last preview (${bytes.size} B) would not decode", bad = true)
            } else {
                sink.image(bmp)
                say("  last preview ${bmp.width}x${bmp.height}, ${bytes.size} B jpeg")
            }
        }
    }

    /**
     * ⭐ The `latent.blend` op, which is what makes **inpainting a Tier 0 node**
     * — no 9-channel model, works on any 4-channel checkpoint
     * (`../LocalDream/docs/INPAINT.md` §1).
     *
     * ⚠⚠ The two extreme masks are the real test, and they are exact rather
     * than visual: an ALL-BLACK mask must reproduce A's latent **byte for
     * byte**, and an ALL-WHITE mask must reproduce B's. That pins the
     * convention — mask = 1 takes B — which is the one thing here that fails as
     * a plausible picture with the wrong region replaced rather than as an
     * error. A half mask is then checked to differ from both, because two
     * identity cases could also be satisfied by an op that ignored the mask
     * entirely and returned whichever latent it felt like.
     */
    suspend fun latentBlend() {
        val a = when (val r = Ops.sample(prompt = "a cat on grass",
            negative = "blurry, lowres", steps = 8, seed = 42)) {
            is Ops.Result.Err -> { say("latent_blend: sample A FAILED ${r.code}", bad = true); return }
            is Ops.Result.Ok -> r.value
        }
        val b = when (val r = Ops.sample(prompt = "a cat on grass",
            negative = "blurry, lowres", steps = 8, seed = 7)) {
            is Ops.Result.Err -> { say("latent_blend: sample B FAILED ${r.code}", bad = true); return }
            is Ops.Result.Ok -> r.value
        }
        say("latent_blend: A ${a.handle} sha ${a.latentSha}")
        say("             B ${b.handle} sha ${b.latentSha}")

        suspend fun blend(label: String, mask: ByteArray, expect: String?): Ops.Blended? =
            when (val r = Ops.latentBlend(a.handle, b.handle, mask)) {
                is Ops.Result.Err -> {
                    say("  $label FAILED http ${r.code}. ${r.body.take(160)}", bad = true)
                    null
                }
                is Ops.Result.Ok -> {
                    val got = r.value.latentSha
                    when {
                        expect == null -> say("  $label -> sha $got")
                        got == expect -> say("  ok   $label reproduced the expected latent ($got)")
                        else -> say("  FAIL $label gave $got, expected $expect", bad = true)
                    }
                    r.value
                }
            }

        blend("black mask == A", solidMaskPng(0x000000), a.latentSha)
        blend("white mask == B", solidMaskPng(0xFFFFFF), b.latentSha)

        val half = blend("half mask", halfMaskPng(), null) ?: return
        if (half.latentSha == a.latentSha || half.latentSha == b.latentSha) {
            // ⚠ Without this, an op that ignored the mask and returned one input
            // would pass both identity checks above.
            say("  FAIL a half mask reproduced one of the inputs. The mask is " +
                "not being applied", bad = true)
            return
        }
        say("  ok   half mask differs from both inputs")

        // ⚠⚠ "It decoded" is not proof. A blend that ignored the mask's
        // GEOMETRY -- say, averaging everywhere -- would still produce a valid
        // image with a new sha. So decode all three and check WHERE each half
        // came from, with the cross-comparisons as the control: if left-vs-B is
        // not much smaller than left-vs-A, the mask's shape is not being
        // applied even though its sha changed the handle.
        val pa = decodeToBitmap(a.handle) ?: return
        val pb = decodeToBitmap(b.handle) ?: return
        val pm = decodeToBitmap(half.handle) ?: return
        sink.image(pm)

        // ⚠ Quarters, not halves: the VAE is convolutional, so pixels either
        // side of the seam legitimately bleed into each other. Sampling away
        // from the boundary measures the blend rather than the blur.
        val w = pm.width
        val h = pm.height
        val leftVsB = meanDiff(pm, pb, 0, 0, w / 4, h)
        val leftVsA = meanDiff(pm, pa, 0, 0, w / 4, h)
        val rightVsA = meanDiff(pm, pa, w - w / 4, 0, w / 4, h)
        val rightVsB = meanDiff(pm, pb, w - w / 4, 0, w / 4, h)

        say("  left quarter:  vs B ${"%.1f".format(leftVsB)}  vs A ${"%.1f".format(leftVsA)}")
        say("  right quarter: vs A ${"%.1f".format(rightVsA)}  vs B ${"%.1f".format(rightVsB)}")

        // The mask was WHITE on the left, and white takes B.
        val geometryHolds = leftVsB < leftVsA / 2 && rightVsA < rightVsB / 2
        if (geometryHolds) {
            say("  ok   the white half took B and the black half took A. The mask's " +
                "geometry is applied, not just its hash")
        } else {
            say("  FAIL the halves do not match the mask: white was supposed to take B", bad = true)
        }
    }

    /** A latent handle, decoded, or null with the failure already reported. */
    private suspend fun decodeToBitmap(handle: String): android.graphics.Bitmap? =
        when (val d = Ops.vaeDecode(latentHandle = handle)) {
            is Ops.Result.Err -> {
                say("  decode of $handle FAILED http ${d.code}", bad = true)
                null
            }
            is Ops.Result.Ok -> images.decode(d.value.png)
                ?: null.also { say("  decode of $handle produced no bitmap", bad = true) }
        }

    /**
     * Mean absolute RGB difference over a rectangle, 0..255.
     *
     * ⚠ Sampled every 4th pixel. A full 512² comparison of three pairs is a
     * million getPixel calls, and the number this feeds is a ratio -- it does
     * not get more true by being slower.
     */
    private fun meanDiff(
        x: android.graphics.Bitmap, y: android.graphics.Bitmap,
        left: Int, top: Int, width: Int, height: Int,
    ): Double {
        var sum = 0L
        var n = 0
        var py = top
        while (py < top + height) {
            var px = left
            while (px < left + width) {
                val a = x.getPixel(px, py)
                val b = y.getPixel(px, py)
                sum += Math.abs(((a shr 16) and 0xFF) - ((b shr 16) and 0xFF)).toLong()
                sum += Math.abs(((a shr 8) and 0xFF) - ((b shr 8) and 0xFF)).toLong()
                sum += Math.abs((a and 0xFF) - (b and 0xFF)).toLong()
                n += 3
                px += 4
            }
            py += 4
        }
        return if (n == 0) 0.0 else sum.toDouble() / n
    }

    /**
     * ⭐⭐ A CONTRIBUTOR'S node blending latents — the whole tier ladder in one
     * graph.
     *
     * ```
     * sample(42) ─┐
     * sample(7)  ─┼─> LatentMix (plugin, LATENT ports) ──> vae_decode ──> pixels
     * HalfMask   ─┘   (plugin, IMAGE out)
     * ```
     *
     * Two of those five nodes come from a pack that is not in the APK, one of
     * them moves a LATENT through JavaScript, and the executor caches all of
     * them the same way. ⚠ The plugin never sees a pixel or a byte of base64:
     * it passes handles, and the host turns the mask image into what the
     * backend wants.
     */
    suspend fun pluginLatentGraph() {
        val dir = java.io.File(pluginsDir(), "latent-mix")
        val plugin = try {
            Plugin.fromDir(dir)
        } catch (e: Exception) {
            say("plugin_latent: no pack at ${dir.absolutePath}. Push docs/examples/latent-mix " +
                "there first (${e.message})", bad = true)
            return
        }
        val added = try {
            plugins.load(plugin)
        } catch (e: Throwable) {
            say("plugin_latent: load failed. ${e.javaClass.simpleName}: ${e.message}",
                bad = true)
            return
        }
        say("plugin_latent: ${plugin.id} v${plugin.version} -> ${added.joinToString(", ")}")

        // ⚠ ONE text node feeding both samplers, which is the cheap and
        // correct shape: the two renders differ by seed alone, so encoding the
        // same prompt twice would be pure waste -- and a COND handle fanning
        // out to two consumers is a case the executor should be seen doing.
        fun sampler(id: String, seed: Int) = Node(
            id, com.abrah.nightmare.SdSampler.SD15.name,
            params = mapOf(
                "steps" to FIXTURE_STEPS, "cfg" to "7.5", "seed" to seed.toString(),
            ),
            inputs = sources("cond" to "text"),
        )
        val graph = Graph(
            listOf(
                textNode(),
                sampler("a", 42),
                sampler("b", 7),
                Node("mask", "com.example.latent-mix:HalfMask"),
                Node(
                    "mix", "com.example.latent-mix:LatentMix",
                    inputs = sources("a" to "a", "b" to "b", "mask" to "mask"),
                ),
                Node(
                    "decode", "sd.vae_decode",
                    params = ctxKey(),
                    inputs = sources("latent" to "mix"),
                ),
            )
        )

        executor.cache.clear()
        val r = pass("A latent plugin", graph, expectRan = 6, expectCached = 0)
        if (r.failed > 0 || r.error != null) return
        pass("B cached", graph, expectRan = 0, expectCached = 6)

        (r.outputs["decode"] as? Value.Image)?.let { img ->
            images.get(img.id)?.let { bmp ->
                sink.image(bmp)
                say("  ${bmp.width}x${bmp.height} from a latent a PLUGIN blended")
            }
        }

        // ⚠⚠ The wiring check, run last because it deliberately fails: a LATENT
        // into an IMAGE port must be refused by NAME, not discovered later as a
        // missing image handle one step away from the mistake.
        val wrong = Graph(
            listOf(
                textNode(),
                sampler("a", 42),
                Node("mask", "com.example.latent-mix:HalfMask"),
                Node(
                    "mix", "com.example.latent-mix:LatentMix",
                    // mask <- a latent, which is not an IMAGE.
                    inputs = sources("a" to "a", "b" to "a", "mask" to "a"),
                ),
            )
        )
        val bad = executor.run(wrong)
        val mixRun = bad.runs.firstOrNull { it.id == "mix" }
        if (mixRun?.outcome == Outcome.FAILED && mixRun.detail.contains("wants IMAGE")) {
            say("  ok   a latent wired into an image port is refused: ${mixRun.detail.take(120)}")
        } else {
            say("  FAIL a latent into an IMAGE port was not refused. Outcome " +
                "${mixRun?.outcome}, ${mixRun?.detail?.take(120)}", bad = true)
        }
    }

    /** A solid mask. ⚠ At latent resolution already, so nothing is resampled. */
    private fun solidMaskPng(rgb: Int): ByteArray = maskPng { canvas, w, h ->
        canvas.drawColor(0xFF000000.toInt() or rgb)
    }

    /** White on the left half: the blend should take B there and A on the right. */
    private fun halfMaskPng(): ByteArray = maskPng { canvas, w, h ->
        canvas.drawColor(android.graphics.Color.BLACK)
        canvas.drawRect(
            0f, 0f, w / 2f, h.toFloat(),
            android.graphics.Paint().apply { color = android.graphics.Color.WHITE },
        )
    }

    private inline fun maskPng(draw: (android.graphics.Canvas, Int, Int) -> Unit): ByteArray {
        // 64x64 is the latent grid for a 512² render. Sending it at that size
        // means the backend's downsample is a no-op, so a wrong result cannot
        // be blamed on resampling.
        val w = 64
        val h = 64
        val bmp = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
        draw(android.graphics.Canvas(bmp), w, h)
        val out = java.io.ByteArrayOutputStream()
        bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)
        return out.toByteArray()
    }

    // ------------------------------------------------------------------
    // The plugin runtime (docs/ARCHITECTURE.md §6)
    // ------------------------------------------------------------------

    /**
     * ⭐ Proves QuickJS is real on this device, and that the two directions of
     * the bridge work: JS values coming out, and a host op going in.
     *
     * ⚠ It also proves the two things that make the runtime SAFE to hand a
     * downloaded script, and those are the checks with teeth:
     *
     *  - a runaway loop ends the NODE, not the app (the interrupt budget);
     *  - a thrown host op arrives in JS as a catchable error rather than as a
     *    pending JNI exception, which would make every later JNI call in the
     *    thread undefined behaviour.
     *
     * ⚠ Each check states its expected answer, because "it printed something"
     * is not a result -- this project has lost a session to a check that
     * reported the opposite of the truth.
     */
    suspend fun jsSmoke() {
        var hostCalls = 0
        val rt = try {
            JsRuntime { op, args ->
                hostCalls++
                when (op) {
                    "echo" -> args
                    "boom" -> throw IllegalStateException("host op refused")
                    else -> throw IllegalArgumentException("unknown host op \"$op\"")
                }
            }
        } catch (e: Throwable) {
            // ⚠ Throwable, not Exception: a missing libnmjs.so arrives as
            // UnsatisfiedLinkError, which an Exception catch would let through
            // as an app crash rather than a legible finding.
            say("js: could not create a runtime. ${e.javaClass.simpleName}: ${e.message}",
                bad = true)
            return
        }

        rt.use {
            check("arithmetic", "3") { rt.eval("1 + 2") }
            check("string ops", "NIGHTMARE") { rt.eval("'nightmare'.toUpperCase()") }
            check("JSON round trip", """{"a":1}""") {
                rt.eval("JSON.stringify(JSON.parse('{\"a\":1}'))")
            }

            // The bridge, outbound. The prelude stringifies, the host echoes,
            // the prelude parses -- so a wrong answer here localises to one of
            // three places rather than to "JS".
            check("host op round trip", "42") {
                rt.eval("String(__nm.host('echo', {v: 42}).v)")
            }

            // A node, registered and invoked the way a plugin's will be.
            rt.eval(
                """
                __nm.register('demo.double', {
                  run: function (ctx, inputs, widgets) {
                    return { n: inputs.n * widgets.factor };
                  }
                });
                """.trimIndent(),
                "<smoke plugin>",
            )
            check("node invoke", """{"n":14}""") {
                rt.invoke("demo.double", """{"inputs":{"n":7},"widgets":{"factor":2}}""")
            }

            // ⚠⚠ The runaway loop. Budget deliberately small: the point is that
            // the call RETURNS, and the app survives to print the next line.
            val t0 = System.currentTimeMillis()
            val stopped = try {
                rt.eval("var i = 0; while (true) { i++; }", "<runaway>", budgetMs = 800)
                false
            } catch (e: JsException) {
                true
            }
            val loopMs = System.currentTimeMillis() - t0
            if (stopped && loopMs < 5_000) {
                say("  ok   runaway loop interrupted after $loopMs ms")
            } else {
                say("  FAIL runaway loop: stopped=$stopped after $loopMs ms. The " +
                    "interrupt budget is not a real stop", bad = true)
            }

            // A host op that throws must reach JS as a catchable error. If this
            // instead crashed the process, nothing after it would print.
            //
            // ⚠⚠ And the MESSAGE must survive. The bridge used to flatten every
            // host failure to "host op threw", which cost a wrong verdict on
            // 2026-09-08: a permission denial arrived unreadable and the check
            // for it reported the opposite of the truth. So the assertion is on
            // the host's own words, not on the fact that something was thrown.
            check("host error carries its reason", "yes: host op refused") {
                rt.eval("(function(){ try { __nm.host('boom', {}); return 'not thrown'; } " +
                    "catch (e) { return (e.message.indexOf('host op refused') >= 0 " +
                    "? 'yes: host op refused' : 'lost: ' + e.message); } })()")
            }

            // And an unknown op is a *plugin* error, not a host crash.
            check("unknown host op is catchable", "caught") {
                rt.eval("(function(){ try { __nm.host('nope', {}); return 'not thrown'; } " +
                    "catch (e) { return 'caught'; } })()")
            }

            say("js: $hostCalls host calls, runtime closed cleanly")
        }
    }

    /**
     * ⚠ Compares against an EXPECTED value rather than printing what it got. A
     * smoke test that only prints is a smoke test whose failure looks like a
     * pass on a quick read of the log.
     */
    private inline fun check(what: String, expect: String, body: () -> String) {
        val got = try {
            body()
        } catch (e: Exception) {
            say("  FAIL $what threw ${e.javaClass.simpleName}: ${e.message}", bad = true)
            return
        }
        if (got == expect) say("  ok   $what = $got")
        else say("  FAIL $what = $got (expected $expect)", bad = true)
    }

    /**
     * ⭐⭐ The first plugin node, end to end: two text files in the APK's
     * assets become a node the executor runs, caches and invalidates exactly
     * like a built-in.
     *
     * The graph is `sample -> vae_decode -> Resize`, and the three passes ask
     * the three questions that matter for a CONTRIBUTOR'S node rather than for
     * ours:
     *
     *  A  it runs at all, and the pixels really changed size;
     *  B  it is cached like anything else;
     *  C  changing only ITS widget re-runs only IT -- the 2.6 s of NPU work
     *     upstream stays cached, which is the entire reason a graph beats a
     *     pipeline.
     *
     * ⚠ Needs a backend for the first two nodes. The Resize node itself
     * declares no context key (Tier 0 runs app-side), which is why a graph of
     * only Tier 0 nodes needs no backend at all.
     */
    suspend fun pluginGraph() {
        val plugin = try {
            Plugin.fromAssets(ctx, "plugins/resize-pack")
        } catch (e: Exception) {
            say("plugin: could not read the manifest. ${e.javaClass.simpleName}: ${e.message}",
                bad = true)
            return
        }
        say("plugin ${plugin.id} v${plugin.version} api ${plugin.api}, " +
            "${plugin.nodes.size} node(s), permissions ${plugin.permissions}")

        val added = try {
            plugins.load(plugin)
        } catch (e: Throwable) {
            say("plugin: load failed. ${e.javaClass.simpleName}: ${e.message}", bad = true)
            return
        }
        say("  registered: ${added.joinToString(", ")}")

        fun graph(scale: String) = Graph(
            listOf(
                // ⚠ The current node set (`aspect` says why): the old one was refused before the plugin ran.
                Node("prompt", "core.prompt", params = mapOf("prompt" to "a lighthouse on a cliff at sunset, photograph", "negative" to "blurry, lowres")),
                Node(
                    "sample", com.abrah.nightmare.SdSampler.SD15.name,
                    // ⚠ `model` is required since the sampler took one; without it
                    // this op refused before the plugin ran (found 2026-10-06).
                    params = mapOf(
                        "model" to SelectedModel.id,
                        "steps" to FIXTURE_STEPS, "cfg" to "7.5", "seed" to "42",
                    ),
                    inputs = sources("prompt" to "prompt"),
                ),
                Node(
                    "small", "com.nightmare.resize-pack:Resize",
                    params = if (scale.isEmpty()) emptyMap() else mapOf("scale" to scale),
                    inputs = sources("image" to "sample"),
                ),
            )
        )

        executor.cache.clear()
        val a = pass("A plugin cold", graph("0.5"), expectRan = 3, expectCached = 0)
        val small = a.outputs["small"] as? Value.Image
        if (small == null) {
            say("plugin: the node produced no image. Nothing after this means anything",
                bad = true)
            return
        }
        // ⚠ The dimensions ARE the check. "the node ran" is satisfied by a node
        // that returns its input unchanged, and that is exactly what a broken
        // handle round trip would look like.
        if (small.w == 256 && small.h == 256) {
            say("  ok   512x512 -> ${small.w}x${small.h} via ${plugin.id}")
        } else {
            say("  FAIL resize produced ${small.w}x${small.h}, expected 256x256", bad = true)
        }

        // ⭐ The default. The manifest says scale defaults to 0.5, so a node
        // with NO params must key identically to the explicit 0.5 above -- if
        // it re-runs, `effectiveParams` is not feeding the cache key.
        pass("B default == explicit", graph(""), expectRan = 0, expectCached = 3)

        val c = pass("C rescale only", graph("0.25"), expectRan = 1, expectCached = 2)
        (c.outputs["small"] as? Value.Image)?.let {
            if (it.w == 128) say("  ok   rescaled to ${it.w}x${it.h} with the NPU work cached")
            else say("  FAIL rescale produced ${it.w}x${it.h}, expected 128x128", bad = true)
        }

        // ⭐⭐ The permission check, on a real node in a real graph. A pack that
        // declares nothing and calls image.info must be REFUSED before the op
        // runs, and the executor must report that node FAILED rather than
        // quietly yielding nothing.
        val nosy = try {
            Plugin.fromAssets(ctx, "plugins/nosy-pack").also { plugins.load(it) }
        } catch (e: Throwable) {
            say("  FAIL could not load the nosy pack. ${e.message}", bad = true)
            null
        }
        if (nosy != null) {
            val g = Graph(graph("0.25").nodes + Node(
                "nosy", nosy.nodes.single().qualified(nosy.id),
                inputs = sources("image" to "sample"),
            ))
            val d = executor.run(g)
            val run = d.runs.firstOrNull { it.id == "nosy" }
            val denied = run?.outcome == Outcome.FAILED &&
                run.detail.contains("permission")
            if (denied) {
                say("  ok   denied: ${run!!.detail.take(140)}")
            } else {
                // ⚠⚠ The loudest line in this file. A permission check that
                // does not deny is worse than none: it makes the manifest read
                // like a guarantee it is not providing.
                say("  FAIL the nosy node was NOT denied. Outcome ${run?.outcome}, " +
                    "detail ${run?.detail?.take(120)}", bad = true)
            }
        }

        say("  host ops called: ${plugins.surface.calls}, images resident: ${images.size}")
        (c.outputs["small"] as? Value.Image)?.let { img ->
            images.get(img.id)?.let { sink.image(it) }
        }
    }

    /** Where a pushed or downloaded plugin lives. */
    fun pluginsDir(): java.io.File =
        java.io.File(ctx.getExternalFilesDir(null), "plugins")

    /**
     * Install every zip sitting in the inbox, then run whatever that leaves.
     *
     * ⭐ A zip is what a *downloaded* plugin is, so this is the last step of the
     * delivery path that does not require answering "where may a plugin come
     * from" (`notes/HANDOFF.md` §7) — the archive is already on the device and
     * nothing here fetches anything.
     *
     * ```
     * adb push pack.zip /sdcard/Android/data/com.abrah.nightmare/files/plugins-inbox/
     * ```
     *
     * ⚠ A refused archive is reported and SKIPPED, not fatal. One bad download
     * must not stop the packs that are fine from loading, and the reason it was
     * refused is the whole point of printing it.
     */
    suspend fun installZips() {
        val inbox = java.io.File(ctx.getExternalFilesDir(null), "plugins-inbox")
        val zips = inbox.listFiles { f: java.io.File ->
            f.isFile && f.name.endsWith(".zip", ignoreCase = true)
        }?.sortedBy { it.name }
        if (zips.isNullOrEmpty()) {
            say("no zips in ${inbox.absolutePath}", bad = true)
            return
        }
        for (z in zips) {
            try {
                // ⚠ Staged in cacheDir, not in the plugins directory: an
                // archive that fails validation must never exist where the
                // loader walks.
                val dir = PluginInstaller.install(z, pluginsDir(), ctx.cacheDir)
                say("  installed ${z.name} (${z.length()} B) -> ${dir.name}")
            } catch (e: Exception) {
                say("  ${z.name}: REFUSED. ${e.message}", bad = true)
            }
        }
        pluginsFromDisk()
    }

    /**
     * ⭐⭐ THE Tier 0 claim, actually tested: nodes the APK has never seen.
     *
     * Everything before this loaded a pack out of `assets/`, which proves the
     * runtime but not the promise — an asset ships in the app release the tier
     * table says a contributor should not need. This walks
     * `<externalFiles>/plugins/`, loads whatever is there, and chains every
     * image→image node it finds onto the end of a real render.
     *
     * ```
     * adb push docs/examples/center-square /sdcard/Android/data/com.abrah.nightmare/files/plugins/
     * ```
     *
     * ⚠ Generic on purpose. An op that knew the example pack's node name would
     * be testing the example, not the loading — a second pack must work with no
     * code change here, because that is what a contributor is going to do.
     */
    suspend fun pluginsFromDisk() {
        val dir = pluginsDir()
        say("plugin dir: ${dir.absolutePath}")
        val packs = dir.listFiles { f: java.io.File -> f.isDirectory }?.sortedBy { it.name }
        if (packs.isNullOrEmpty()) {
            // ⚠ A finding, not an error. An empty directory means the push has
            // not happened, and saying so with the path is the difference
            // between a five-second fix and a debugging session.
            say("no plugins on disk. Push one to ${dir.absolutePath} first", bad = true)
            return
        }

        val chain = mutableListOf<Pair<String, Plugin.Spec>>()
        for (p in packs) {
            val plugin = try {
                Plugin.fromDir(p)
            } catch (e: Exception) {
                say("  ${p.name}: REFUSED. ${e.message}", bad = true)
                continue
            }
            val added = try {
                plugins.load(plugin)
            } catch (e: Throwable) {
                say("  ${plugin.id}: load failed. ${e.javaClass.simpleName}: ${e.message}",
                    bad = true)
                continue
            }
            say("  loaded ${plugin.id} v${plugin.version} from ${p.name}: " +
                added.joinToString(", "))
            for (spec in plugin.nodes) {
                val takesImage = spec.inputs.any { it.type == "IMAGE" }
                val makesImage = spec.outputs.any { it.type == "IMAGE" }
                if (takesImage && makesImage) chain += spec.qualified(plugin.id) to spec
            }
        }
        if (chain.isEmpty()) {
            say("no image->image nodes among the loaded packs. Nothing to chain", bad = true)
            return
        }

        val nodes = mutableListOf(
            textNode(),
            Node(
                "sample", com.abrah.nightmare.SdSampler.SD15.name,
                params = mapOf(
                    "steps" to FIXTURE_STEPS, "cfg" to "7.5", "seed" to "42",
                ),
                inputs = sources("cond" to "text"),
            ),
            Node(
                "decode", "sd.vae_decode",
                params = ctxKey(),
                inputs = sources("latent" to "sample"),
            ),
        )
        var upstream = "decode"
        chain.forEachIndexed { i, (type, spec) ->
            val id = "p$i"
            val inPort = spec.inputs.first { it.type == "IMAGE" }.name
            nodes += Node(id, type, inputs = sources(inPort to upstream))
            upstream = id
        }

        val expect = nodes.size
        val a = pass("A disk plugins", Graph(nodes), expectRan = expect, expectCached = 0)
        (a.outputs[upstream] as? Value.Image)?.let {
            say("  final image ${it.w}x${it.h} from ${chain.last().first}")
            images.get(it.id)?.let { bmp -> sink.image(bmp) }
        }
        // ⚠ The second pass is the check that a disk-loaded node is a FIRST
        // CLASS node: if it keyed differently from a built-in it would re-run
        // here, and "it worked" would have hidden that.
        pass("B disk plugins cached", Graph(nodes), expectRan = 0, expectCached = expect)
    }

    // ------------------------------------------------------------------
    // The executor (docs/ARCHITECTURE.md §4)
    // ------------------------------------------------------------------

    /**
     * Two independent branches over one model: `sample -> vae_decode`, twice.
     *
     * ⚠ Two branches rather than one, because a single chain cannot show the
     * thing that matters. Changing a seed on a one-branch graph re-runs all of
     * it, and "everything re-ran" is indistinguishable from a cache that does
     * nothing. With two, changing branch B's seed must leave branch A entirely
     * untouched -- and B's DECODE must re-run even though not one of its own
     * params changed, because its input handle did. That propagation is the
     * mechanism; the rest is bookkeeping.
     *
     * ⚠ [FIXTURE_STEPS], not the node default of 20. This op renders four
     * times over its four passes and the point is the skipping, not the
     * picture; 8 steps is ~1 s each at 512 (docs/ARCHITECTURE.md §3) and keeps
     * the whole experiment inside ~15 s. ⚠⚠ On an SDXL model that is ~12 s a
     * pass AND an ugly picture -- undercooked, not broken. Read the PASS/FAIL
     * lines, never the image.
     */
    private fun demoGraph(seedA: Int, seedB: Int): Graph {
        fun sampler(id: String, seed: Int) = Node(
            id = id, type = com.abrah.nightmare.SdSampler.SD15.name,
            params = ctxKey(
                mapOf(
                    "steps" to FIXTURE_STEPS,
                    "cfg" to "7.5",
                    "seed" to seed.toString(),
                )
            ),
            inputs = sources("cond" to "text"),
        )
        fun decoder(id: String, from: String) = Node(
            id = id, type = "sd.vae_decode",
            params = ctxKey(),
            inputs = sources("latent" to from),
        )
        return Graph(
            listOf(
                // ⭐ One conditioning, two branches. It is also what makes
                // pass D's prediction sharper than it was: a restarted backend
                // has forgotten the COND handle too, so the text node re-runs
                // and produces the SAME id, and the samplers below it must be
                // seen re-running for the latent they lost rather than for a
                // key that changed.
                textNode(),
                sampler("sample_a", seedA), decoder("decode_a", "sample_a"),
                sampler("sample_b", seedB), decoder("decode_b", "sample_b"),
            )
        )
    }

    /**
     * ⭐ The op that proves the executor consults the handle table, in four
     * passes over one backend.
     *
     * | pass | graph | predicted |
     * |---|---|---|
     * | A | seeds 42 / 7, cold cache | 5 ran |
     * | B | identical | 5 cached |
     * | C | branch B reseeded | 3 cached (text + A), 2 ran (B) |
     * | D | C's graph after a backend RESTART | 3 ran (text + samplers), 2 cached (decodes) |
     *
     * ⚠⚠ Pass D is the whole reason this op exists rather than a unit test.
     * A pure in-app memo cache passes A, B and C identically -- it is D that
     * separates "remembers what it computed" from "checks the backend still has
     * it". And D's prediction is a SPLIT, not a wipe: the conditioning and the
     * latents are gone, so the text node and both samplers re-run, but every one
     * of those ops is content-addressed and returns the same handle id, so the
     * decodes' keys still match and they must NOT re-run. Predicting 3/2 exactly
     * is what makes the pass falsifiable; 5 ran means the prune is too broad,
     * 5 cached means residency is not consulted at all.
     */
    /**
     * ⭐⭐ Prove the aspect crop on a fixed-canvas family, end to end.
     *
     * ⚠⚠ **The one part of the shape feature a fixture could not otherwise
     * reach.** `aspect_ratio` changes nothing the other ops look at: the
     * context key is the same, the launch line is the same, and `/sample`
     * returns a full-canvas latent either way. What differs is only the SIZE of
     * the picture [VaeDecodeNode] cuts out of it — so the check is the decoded
     * dimensions, compared against [ModelCatalog.aspectTarget], which is itself
     * the app's copy of arithmetic that lives in C++.
     *
     * ⇒ A disagreement here is the drift that copy exists to make visible, and
     * it is invisible to every other op and to every JVM test (which can only
     * check the app's copy against itself).
     *
     * `--es arg 16:9`
     */
    suspend fun aspectProbe(arg: String?) {
        val spec = SelectedModel.spec
        if (!spec.fixedCanvas) {
            say("aspect needs a fixed-canvas model (SDXL/Anima); ${spec.label} is ${spec.family.label}",
                bad = true)
            return
        }
        val ratio = arg ?: ModelCatalog.DEFAULT_ASPECT
        val want = ModelCatalog.aspectTarget(ratio, spec.native)
        if (want == null && ratio != ModelCatalog.DEFAULT_ASPECT) {
            say("\"$ratio\" is not a w:h ratio this app would crop for", bad = true)
            return
        }
        if (!ensureBackend()) return
        val expect = want ?: spec.native
        say("aspect $ratio on ${spec.label}: expecting $expect out of ${spec.native}")
        // ⚠⚠ The CURRENT node set — a prompt into the selected family's fused
        // sampler, which crops its own decode. This op still built the
        // pre-rework `sd.clip_encode -> sd15.sample(cond) -> sd.vae_decode`
        // graph after §5.7 and refused before sampling ("nothing is wired into
        // prompt"), so the one check of aspectTarget against the C++ had not run
        // since the fusion. Found 2026-09-16.
        // ⚠ 20 steps, not FIXTURE_STEPS: at 8 an SDXL render is speckle, and this
        // op is also where an imported SDXL export gets LOOKED at.
        val g = Graph(
            listOf(
                Node(
                    "prompt", "core.prompt",
                    params = mapOf(
                        "prompt" to "a lighthouse on a cliff at sunset, photograph",
                        "negative" to "blurry, lowres",
                    ),
                ),
                Node(
                    "sample",
                    com.abrah.nightmare.SdSampler.typeFor(spec.family, inpaint = false),
                    params = ctxKey(
                        mapOf("steps" to "20", "cfg" to spec.cfg.toString(), "seed" to "42",
                              "scheduler" to spec.scheduler, "aspect" to ratio)
                    ),
                    inputs = sources("prompt" to "prompt"),
                ),
            )
        )
        // ⚠ `executor.run`, not `runWorkflow`: the latter rolls a `seed = 0`
        // into a fresh one, and this fixture pins 42 so two runs of it are
        // comparable.
        val r = executor.run(
            g,
            onProgress = { _, step, total -> sink.progress(step to total) },
            onNode = { n ->
                say("  ${n.id.padEnd(8)} ${n.outcome.name.lowercase().padEnd(7)} " +
                    "${n.ms} ms  ${n.detail}", bad = n.outcome == Outcome.FAILED)
            },
        )
        sink.progress(null)
        if (r.error != null) { say("aspect: refused. ${r.error}", bad = true); return }
        val out = r.outputs["sample"] as? Value.Image
        if (out == null) { say("aspect: no image came out", bad = true); return }
        images.get(out.id)?.let { bmp ->
            sink.image(bmp)
            // ⭐ Pullable, so a render from this op can be LOOKED at, not only sized.
            java.io.File(ctx.getExternalFilesDir(null), "aspect_probe.png").outputStream()
                .use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        if (out.w == expect.width && out.h == expect.height) {
            say("aspect $ratio -> ${out.w}x${out.h} ✓ matches ${expect}")
        } else {
            say("aspect $ratio -> ${out.w}x${out.h} but expected $expect. " +
                "the app's aspectTarget and the backend disagree", bad = true)
        }

        // ⭐⭐ …then IMAGE-TO-IMAGE at the same aspect, fed that render.
        //
        // ⚠⚠ The 2026-09-17 bug: `/sample` with a latent AND an aspect threw the
        // picture away (`backend-patches/README.md`, 003), and every size check
        // above still passed. So this measures CONTENT: the i2i output against its
        // own input. ⚠ The control is the same input MIRRORED — an unrelated
        // picture of identical statistics. A kept photo scores well below it; the
        // bug scored like it.
        val src = images.get(out.id) ?: return
        val file = java.io.File(ctx.cacheDir, "aspect_i2i_src.png")
        file.outputStream().use { src.compress(Bitmap.CompressFormat.PNG, 100, it) }
        val gi = Graph(
            listOf(
                g.nodes[0],
                Node("photo", "core.image", params = mapOf("uri" to file.absolutePath)),
                Node(
                    "i2i",
                    com.abrah.nightmare.SdSampler.typeFor(spec.family, inpaint = false),
                    params = ctxKey(
                        mapOf("steps" to "20", "cfg" to spec.cfg.toString(), "seed" to "7",
                              "scheduler" to spec.scheduler, "aspect" to ratio, "denoise" to "0.5")
                    ),
                    inputs = sources("prompt" to "prompt", "image" to "photo"),
                ),
            )
        )
        val ri = executor.run(gi, onProgress = { _, s, t -> sink.progress(s to t) })
        sink.progress(null)
        val o = (ri.outputs["i2i"] as? Value.Image)?.let { images.get(it.id) }
        if (ri.error != null || o == null) { say("aspect i2i: failed. ${ri.error}", bad = true); return }
        java.io.File(ctx.getExternalFilesDir(null), "aspect_i2i.png").outputStream()
            .use { o.compress(Bitmap.CompressFormat.PNG, 100, it) }
        if (o.width != src.width || o.height != src.height) {
            say("aspect i2i -> ${o.width}x${o.height}, input was ${src.width}x${src.height}", bad = true)
            return
        }
        fun meanDiff(a: Bitmap, b: Bitmap, mirror: Boolean): Double {
            var sum = 0L
            var n = 0L
            for (y in 0 until a.height step 4) for (x in 0 until a.width step 4) {
                val p = a.getPixel(x, y)
                val q = b.getPixel(if (mirror) a.width - 1 - x else x, y)
                for (sh in intArrayOf(0, 8, 16)) sum += kotlin.math.abs(((p shr sh) and 0xFF) - ((q shr sh) and 0xFF))
                n += 3
            }
            return sum.toDouble() / n
        }
        val kept = meanDiff(o, src, mirror = false)
        val control = meanDiff(src, src, mirror = true)
        say("aspect i2i $ratio: |output - input| ${"%.1f".format(kept)}, control (input vs mirrored) ${"%.1f".format(control)}")
        if (kept < control * 0.6) say("aspect i2i ✓ the photo survived")
        else say("aspect i2i ✗ the output is no closer to the input than an unrelated picture", bad = true)
    }

    suspend fun runGraph() {
        executor.cache.clear()
        val a = pass("A cold", demoGraph(42, 7), expectRan = 5, expectCached = 0)
        if (a.error != null || a.failed > 0) {
            say("graph: pass A did not complete. The later passes would be " +
                "measuring nothing. Stopping.", bad = true)
            return
        }
        pass("B identical", demoGraph(42, 7), expectRan = 0, expectCached = 5)
        pass("C reseed B", demoGraph(42, 8), expectRan = 2, expectCached = 3)

        say("pass D: restarting the backend under the cache…")
        if (!restartBackend()) {
            say("graph: no backend after the restart. D not run", bad = true)
            return
        }
        val d = pass("D after restart", demoGraph(42, 8), expectRan = 3, expectCached = 2)
        // ⚠ The prune count is the direct evidence. Without it, a D that
        // happened to re-run the right two nodes for the wrong reason reads as
        // a pass.
        if (d.prunedHandles > 0) {
            say("  dropped ${d.prunedHandles} handle(s) the restarted backend no " +
                "longer held. Residency WAS consulted")
        } else {
            say("  pruned 0 handles after a restart. Residency was NOT consulted, " +
                "so D proves nothing", bad = true)
        }

        // The last decode, on screen where there is one. A verdict table nobody
        // can look at is the mistake graph_smoke.sh exists to prevent.
        (d.outputs["decode_b"] as? Value.Image)?.let { img ->
            images.get(img.id)?.let { bmp ->
                sink.image(bmp)
                say("  ^ decode_b, from the cache. A cat, not beige blobs")
            }
        }
    }

    /** One pass, its node table, and its verdict against the prediction. */
    private suspend fun pass(
        label: String,
        graph: Graph,
        expectRan: Int,
        expectCached: Int,
    ): GraphRun {
        say("pass $label:")
        val r = executor.run(
            graph,
            onProgress = { _, step, total -> sink.progress(step to total) },
        )
        sink.progress(null)
        if (r.error != null) {
            say("  refused: ${r.error}", bad = true)
            return r
        }
        r.runs.forEach { n ->
            val mark = when (n.outcome) {
                Outcome.RAN -> "ran    ${n.ms} ms"
                Outcome.CACHED -> "cached"
                Outcome.FAILED -> "FAILED"
                Outcome.BLOCKED -> "blocked"
            }
            say("  ${n.id.padEnd(9)} $mark  ${n.detail}", bad = n.outcome == Outcome.FAILED)
        }
        val ok = r.ran == expectRan && r.cached == expectCached
        say(
            "  ${if (ok) "PASS" else "FAIL"} $label: ran ${r.ran}, cached ${r.cached} " +
                "(expected $expectRan / $expectCached) in ${r.totalMs} ms",
            bad = !ok,
        )
        return r
    }

    // ------------------------------------------------------------------
    // The backend process
    // ------------------------------------------------------------------

    /**
     * Kill the backend and bring a new one up.
     *
     * ⚠⚠ Waits for /health to go DOWN before starting the replacement, and that
     * wait is the point. `stop()` returns immediately and the dying process
     * keeps :8189 for a moment; a replacement that then fails to bind leaves
     * the OLD server answering /health 200 with all its handles still resident
     * -- so pass D would "restart" nothing and report a cache that works. The
     * check has to prove the old process is gone, not that a process is there.
     */
    suspend fun restartBackend(): Boolean {
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { BackendProcess.stop() }
        var down = false
        repeat(10) {
            if (!down) {
                if (Backend.probe("/health").code != 200) down = true
                else kotlinx.coroutines.delay(500)
            }
        }
        if (!down) {
            say("  backend still answering /health after stop(). Not restarted", bad = true)
            return false
        }
        sink.backend(BackendState.DOWN)
        return launchBackend()
    }

    /**
     * Start the backend as a child of this app, then wait for it to serve.
     *
     * ⚠ start() returns when the process is LAUNCHED, not when it is ready --
     * QNN takes 4-5 s to load its contexts. Polling /health is the difference
     * between "started" and "serving", and reporting the former as the latter
     * is how a first request lands on a socket nobody is listening to.
     */
    /**
     * A server with no diffusion model, for a graph that names no context key.
     *
     * ⚠ A process holding a CHECKPOINT also serves `/upscale` perfectly well,
     * so one that is already up is left alone rather than torn down: the user
     * would pay a relaunch to free memory they may be about to need again. Only
     * an absent backend is started this way.
     */
    private suspend fun ensureUpscaleServer(): Boolean {
        if (Backend.probe("/health").code == 200) {
            if (!BackendProcess.upscalerServer) {
                say("this graph needs no checkpoint; the backend already up is holding one")
            }
            return true
        }
        // ⚠ Audit A04-5: a process that is alive and silent would refuse this launch as "already running".
        if (BackendProcess.isRunning) stopBackend()
        say("starting an upscale-only backend. This graph needs no checkpoint…")
        return launchBackend(upscalerOnly = true)
    }

    /**
     * ⭐ `spillfill` — the [SpillFill] store, for proving its retry on a phone:
     * `<model>=<bytes>` sets (0 clears; a value BELOW the need forces the QNN
     * error the retry learns from), `sdxl_lowram=0|1` sets that real preference
     * (the group exists only without `--lowram`), a bare model id prints.
     * `wan_stream=0|1` sets Video: stream the model, the same way (GitHub #59); `dit_spectrum=0|1` Spectrum (#98), `decode_twice=0|1` Decode check (#260).
     */
    /**
     * ⭐ GitHub #78's question, asked from inside the app (an `adb shell` reads with other rights): each
     * `/sys/class/thermal` zone this process can read, with its type and °C, then Android's own thermal status and
     * headroom (API 29 / 30), which every app may read.
     */
    private fun promptTokensProbe(arg: String?) {
        PromptTokens.ensureLoaded(ctx)
        say("prompt_tokens: ${PromptTokens.loadedVocabularies()}")
        val text = arg?.takeIf { it.isNotBlank() } ?: "a red fox in the snow, morning light, detailed fur, 35mm photo"
        for (spec in ModelCatalog.all.filter { it.installed(ctx) }) {
            val budget = PromptTokens.budgetForModel(spec)
            val count = PromptTokens.count(text, budget)
            say("  ${spec.id} [${spec.family}] budget=${budget?.name ?: "none"} count=${count?.label ?: "null"}")
        }
    }

    private fun thermalProbe() {
        val zones = java.io.File("/sys/class/thermal").listFiles { f -> f.name.startsWith("thermal_zone") }.orEmpty()
            .sortedBy { it.name.removePrefix("thermal_zone").toIntOrNull() ?: 0 }
        var readable = 0
        for (z in zones) {
            val type = runCatching { java.io.File(z, "type").readText().trim() }.getOrElse { "(type: ${it.javaClass.simpleName})" }
            val temp = runCatching { java.io.File(z, "temp").readText().trim() }
            temp.onSuccess { readable++ }
            say("  ${z.name} $type ${temp.fold({ String.format(java.util.Locale.ROOT, "%.1f °C", it.toLong() / 1000.0) }, { "unreadable: ${it.javaClass.simpleName}" })}")
        }
        say("thermal: $readable of ${zones.size} zones readable")
        val pm = ctx.getSystemService(android.os.PowerManager::class.java)
        say("thermal: status ${pm.currentThermalStatus}, headroom in 10 s ${pm.getThermalHeadroom(10)}")
    }

    /** ⭐ The `language` op ([AppLanguage]): sets the app's language, or with no arg only reports it. */
    private fun languageOp(arg: String?) {
        val pick = arg?.trim().orEmpty()
        if (pick.isNotEmpty()) {
            val tag = pick.removePrefix("app:")
            AppLanguage.choose(ctx, if (tag == "phone") "" else tag, tellPhone = !pick.startsWith("app:"))
        }
        val page = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            ctx.getSystemService(android.app.LocaleManager::class.java)?.applicationLocales?.toLanguageTags()
        } else {
            null
        }
        // ⚠ The last part is a text as THIS context reads it (the service's, with no screen): the proof in one line.
        say(
            "language: app \"${AppLanguage.current(ctx)}\", phone's page ${page?.let { "\"$it\"" } ?: "none"}, " +
                "default locale ${java.util.Locale.getDefault().toLanguageTag()}, Settings reads \"${ctx.getString(R.string.settings)}\"",
        )
    }

    private fun spillFillOp(arg: String?) {
        val (k, v) = arg.orEmpty().split('=', limit = 2).let { it[0] to it.getOrNull(1) }
        when {
            k == "sdxl_lowram" && v != null -> {
                Prefs.setLowRam(ctx, Prefs.KEY_SDXL_LOWRAM, v == "1")
                say("spillfill: sdxl lowram = ${Prefs.lowRam(ctx).sdxl}")
            }
            k == "wan_stream" && v != null -> {
                Prefs.setLowRam(ctx, Prefs.KEY_WAN_STREAM, v == "1")
                say("spillfill: wan stream = ${Prefs.wanStream}")
            }
            // ⭐ Settings, Speed: Spectrum, the same way (GitHub #98). ⚠ A launch variable: the next backend reads it.
            k == "dit_spectrum" && v != null -> {
                Prefs.setLowRam(ctx, Prefs.KEY_DIT_SPECTRUM, v == "1")
                say("spillfill: dit spectrum = ${Prefs.ditSpectrum}")
            }
            // ⭐ Settings, Decode check (GitHub #260, [Prefs.decodeTwice]): the same way.
            k == "decode_twice" && v != null -> {
                Prefs.setLowRam(ctx, Prefs.KEY_DECODE_TWICE, v == "1")
                say("spillfill: decode twice = ${Prefs.decodeTwice}")
            }
            // ⭐ INT8 HMX on the chips without fp16 HMX ([Prefs.ditInt8Hmx], `dit/115`): 0 = the old HMX-off route, for an A/B.
            k == "dit_int8_hmx" && v != null -> {
                Prefs.setLowRam(ctx, Prefs.KEY_DIT_INT8_HMX, v == "1")
                say("spillfill: dit int8 hmx = ${Prefs.ditInt8Hmx}, learned bad = ${DeviceProbe.hmxI8Bad}")
            }
            // ⭐ Settings, Heat: the pause, so a headless A/B runs without waits (the user, 2026-11-21) and a script
            // restores the person's own setting after. `heat_pause_at=40|45|50` moves the temperature.
            k == "heat_pause" && v != null -> {
                Prefs.setLowRam(ctx, Prefs.KEY_HEAT_PAUSE, v == "1")
                say("spillfill: heat pause = ${Prefs.heatPause} at ${Prefs.heatPauseAt} °C")
            }
            k == "heat_pause_at" && v != null -> {
                Prefs.setHeatPauseAt(ctx, v.toIntOrNull() ?: Prefs.HEAT_PAUSE_DEFAULT)
                say("spillfill: heat pause = ${Prefs.heatPause} at ${Prefs.heatPauseAt} °C")
            }
            v != null -> {
                SpillFill.setForTest(ctx, k, v.toLongOrNull() ?: 0L)
                say("spillfill: $k = ${SpillFill.stored(ctx, k)}")
            }
            else -> say("spillfill: $k = ${SpillFill.stored(ctx, k)}")
        }
    }

    suspend fun launchBackend(
        want: ContextKey? = null,
        upscalerOnly: Boolean = false,
        restorer: Boolean = false,
    ): Boolean = com.abrah.nightmare.vlm.VisionDescriber.whileLaunching { launchTested(want, upscalerOnly, restorer) }

    private suspend fun launchTested(want: ContextKey?, upscalerOnly: Boolean, restorer: Boolean): Boolean {
        var launched = launchOnce(want, upscalerOnly, restorer)
        // ⭐⭐ The engine's self-tests ([DeviceProbe.hmxBad], [DeviceProbe.hmxI8Bad], the user's call 2026-10-19): a verdict learned
        // now moves the model to another route, so start again on it. ⭐ Engine `dit/105` (GitHub #105): a failed HMX lock ends the
        // launch inside the self-test, so the launch itself failed; it is the self-test's failure all the same.
        // ⭐⭐ GitHub #219 (2026-12-24): (c) a WRONG fp16 test on a launch that computes on fp16 HMX stops the render even when
        // the verdict was known, and (d) a relaunch happens only when the route really changes ([BackendProcess.hmxRoute]),
        // with words that say what it changes to ([relaunchWords]). ⚠ At most two relaunches: each needs a verdict learned once.
        val modelId = want?.model ?: SelectedModel.id
        var relaunches = 0
        while (true) {
            val learned = BackendProcess.takeHmxFailure()
            val wrong = BackendProcess.takeFp16Wrong()
            val before = BackendProcess.launchedHmxRoute
            val now = BackendProcess.hmxRouteNow(ctx, modelId, upscalerOnly, want?.npu == true)
            var next = afterSelfTest(learned, wrong, before, now)
            if (next == AfterSelfTest.RELAUNCH && relaunches >= 2) next = if (wrong) AfterSelfTest.STOP else AfterSelfTest.KEEP
            when (next) {
                AfterSelfTest.KEEP -> break
                AfterSelfTest.STOP -> {
                    val why = ctx.getString(R.string.run_hmx_wrong_stop, ModelCatalog.byId(modelId)?.label ?: modelId)
                    stopBackend()
                    say(why, bad = true)
                    // ⭐ The run bar shows this sentence ([HarnessViewModel.backendRefusal]).
                    BackendProcess.lastRefusal = why
                    return false
                }
                // ⭐ The next launch refuses it in its own sentence ([ModelSpec.chipBlocked]): Wan whose 8-bit test failed too.
                AfterSelfTest.REFUSED -> {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { BackendProcess.stop() }
                    return launchOnce(want, upscalerOnly, restorer)
                }
                AfterSelfTest.RELAUNCH -> {
                    // ⚠ No route of its own (Diagnose): the next launch's is the leg's, so no claim about it.
                    say(relaunchWords(now.takeIf { before != null }, before))
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { BackendProcess.stop() }
                    relaunches++
                    launched = launchOnce(want, upscalerOnly, restorer)
                }
            }
        }
        if (relaunches > 0 || launched) return launched
        // ⭐⭐ A checkpoint whose QNN contexts need a bigger spill-fill group than
        // the backend's constant, or no group at all ([SpillFill]): launch once
        // more with what the log taught. ⚠ Once — [SpillFill.learn] is false when
        // nothing is new, which is what makes this a retry and not a loop.
        // ⭐ GitHub #145: the GPU's OpenCL would not start (a Mali): once more with the DiT on the CPU ([DitGpu.failed]).
        if (DitGpu.learnFailed(ctx, BackendProcess.tail())) {
            say("this phone's GPU would not start the engine. Starting again on the CPU: slower, but it runs")
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { BackendProcess.stop() }
            return launchOnce(want, upscalerOnly, restorer)
        }
        // ⭐ A v85 guess whose skel would not load (GitHub #62): once more on the V81 runtime the APK carries.
        if (DeviceProbe.learnPackFallback(ctx, BackendProcess.tail())) {
            say("this phone's NPU would not take the v85 runtime. Starting again as v${DeviceProbe.PACK_FALLBACK_ARCH}")
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { BackendProcess.stop(); BackendProcess.forgetRuntime() }
            return launchOnce(want, upscalerOnly, restorer)
        }
        // ⭐ ...and the reverse: on the v81 fallback the DSP asked for the V85 stub, so it IS a v85 (a real SM8975).
        if (DeviceProbe.unlearnPackFallback(ctx, BackendProcess.tail())) {
            say("this phone's NPU is a v${DeviceProbe.caps().arch}, not a v${DeviceProbe.PACK_FALLBACK_ARCH}. Starting again on its own runtime")
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { BackendProcess.stop(); BackendProcess.forgetRuntime() }
            return launchOnce(want, upscalerOnly, restorer)
        }
        if (upscalerOnly || !SpillFill.learn(ctx, modelId)) return false
        say("this checkpoint needs ${SpillFill.describe(ctx, modelId)}. Starting again with it")
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { BackendProcess.stop() }
        return launchOnce(want, upscalerOnly, restorer)
    }

    /** ⭐ Why the backend serving [target] must be started again all the same, in words for the log; null when it is fit. */
    private fun unfitToServe(target: ContextKey): String? = unfit(
        // ⭐ GitHub #219: a WRONG fp16 test read after this launch was handed over is a reason too; the relaunch decides.
        hmxFailed = BackendProcess.takeHmxFailure() or BackendProcess.takeFp16Wrong(),
        i8Stale = BackendProcess.i8HmxStale(ctx, ModelCatalog.byId(target.model)),
    )
        // ⭐ Qwen's decode moved to the CPU after a bad one ([QwenDecode]): that is bound at launch too.
        ?: if (QwenDecode.staleLaunch(BackendProcess.launchedNpuDecode)) "Qwen's decode failed on the NPU. Relaunching with it on the CPU"
        // ⭐ An imported embedding did nothing until the engine happened to start again, and a deleted one went on working.
        else if (BackendProcess.embeddingsStale(ctx, target.model)) "the embeddings changed since the engine started. Relaunching with them"
        else if (BackendProcess.hexRouteStale(target.model)) "the model runs on another part of the chip now. Relaunching there"
        else if (DitMemoryPlan.kreaLargeStale(target.memoryBudget, BackendProcess.launchedDitBudget, ErrorReport.availableRamBytes())) "there is memory for this size now. Relaunching with it"
        // ⭐ An older Snapdragon's two ways ([GpuSteps.stale]).
        else if (GpuSteps.stale(target.gpuSteps, BackendProcess.launchedGpuSteps)) "the free memory changed since the engine started. Relaunching"
        else null

    /** Up to 45 s for the launched backend to answer; false when it did not, or exited. */
    private suspend fun awaitServing(): Boolean {
        val t0 = System.nanoTime()
        fun ms() = (System.nanoTime() - t0) / 1_000_000
        // ⚠ A backend that already EXITED will never answer: waiting out the 45 s only delays its reason (a QNN init
        // failure exits in ~3 s).
        if (!awaitAnswer(::ms, { kotlinx.coroutines.delay(it) }, { BackendProcess.isRunning }) { Backend.probe("/health").code == 200 }) return false
        sink.backend(BackendState.UP)
        say("serving after ${ms()} ms")
        return true
    }

    private suspend fun launchOnce(
        want: ContextKey?,
        upscalerOnly: Boolean,
        restorer: Boolean,
        /** ⚠ The one start after a failed one on the GPU's program ([GpuSteps.startAgain]). */
        again: Boolean = false,
    ): Boolean {
        val models = BackendProcess.modelsDir(ctx)
        say("models dir: ${models.absolutePath}")
        val modelId = want?.model ?: SelectedModel.id
        val res = want?.let { Res(it.width, it.height) } ?: SelectedModel.res
        when (val r = BackendProcess.start(
            ctx, modelId = modelId, port = Backend.PORT, res = res,
            upscalerOnly = upscalerOnly, restorer = restorer, memoryBudget = want?.memoryBudget, npu = want?.npu == true,
            flowShift = want?.flowShift, plainStart = want?.plainStart == true, snapRef = want?.snapRef ?: 0,
            snapRefStrength = want?.snapRefStrength, snapRefStyle = want?.snapRefStyle == true,
            onPrepare = { say(it) },
            onCopied = { share -> if (!upscalerOnly) sink.loading(ModelCatalog.byId(modelId)?.label, share) },
            ownEngine = want?.ownEngine == true,
            control = want?.control == true,
            nets = want?.nets ?: 0,
            smallParts = want?.smallParts == true,
            gpuSteps = want?.gpuSteps == true,
            clip = want?.clip,
        )) {
            is BackendProcess.Start.Failed -> {
                say("start failed. ${r.why}", bad = true)
                drainBackendLog()
                // ⚠ Not over one that is up: "already running" is another's, and may be drawing.
                if (!BackendProcess.isRunning) GpuSteps.startAgain(again, ::stopBackend) { launchOnce(want, upscalerOnly, restorer, again = true) }?.let { return it }
                return false
            }
            BackendProcess.Start.Ok -> {
                say("launched, waiting for /health…")
                val up = awaitLoad({ BackendProcess.isRunning }, { say("still loading after 45 s. Waiting as long again") }) { awaitServing() }
                val died = !up && !BackendProcess.isRunning
                if (!up) {
                    // ⚠ Its last lines may still be in the pipe; the reason and
                    // [SpillFill]'s number are in them.
                    if (died) kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        BackendProcess.awaitExit(1_500)
                    }
                    sink.backend(BackendState.DOWN)
                    say(
                        if (died) "the backend exited before serving. Its output follows"
                        else "no /health after 90s. Backend output follows",
                        bad = true,
                    )
                    drainBackendLog()
                    // ⭐ An older Snapdragon has the processor for it: one more start, which goes there ([GpuSteps.begin]).
                    GpuSteps.startAgain(again, ::stopBackend) { launchOnce(want, upscalerOnly, restorer, again = true) }?.let { return it }
                } else BackendProcess.notKeptAtLaunch()?.let { say(it) }
                return up
            }
        }
    }

    suspend fun stopBackend() {
        // ⚠ IO: [BackendProcess.stop] now waits for the process to exit, and
        // this is reached from the main thread.
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { BackendProcess.stop() }
        sink.backend(BackendState.DOWN)
        say("backend stopped")
    }

    /**
     * ⚠ The child's own output is the only place QNN errors appear. Without
     * this a failed start says "no /health" and nothing about why.
     */
    private fun drainBackendLog() {
        synchronized(BackendProcess.output) {
            BackendProcess.output.take(12).forEach { say("  | $it", bad = true) }
        }
    }
}

/**
 * ⭐ [wait] for a launched engine, once more while its process is [alive]: a load of 50 s is a slow phone's ordinary one, and it ended
 * the Run, a batch or a clip in parts with nobody there to press Run again. ⚠ An engine that exited is not waited for.
 */
internal suspend fun awaitLoad(alive: () -> Boolean, slow: () -> Unit, wait: suspend () -> Boolean): Boolean {
    if (wait()) return true
    if (!alive()) return false
    slow()
    return wait()
}

/**
 * ⭐ Asks a starting engine until it [answers]: every 50 ms, and every 250 ms once [ANSWER_SOON_MS] have gone. It was once a second, so
 * an engine that was ready stood there for up to a second more before its first picture (0.9 s on the S25, Anima, 2026-12-31). ⚠ Only
 * while an engine starts; between two questions the coroutine sleeps. A refused question costs the phone next to nothing.
 */
internal suspend fun awaitAnswer(
    now: () -> Long, pause: suspend (Long) -> Unit, alive: () -> Boolean, limitMs: Long = 45_000, answers: suspend () -> Boolean,
): Boolean {
    val t0 = now()
    while (true) {
        if (answers()) return true
        val gone = now() - t0
        if (!alive() || gone >= limitMs) return false
        pause(if (gone < ANSWER_SOON_MS) 50 else 250)
    }
}

private const val ANSWER_SOON_MS = 10_000L

/** ⭐ What a Run does about a backend that does not answer /health ([HarnessOps.ensureBackend], audit A04-5). */
internal enum class Silent { LAUNCH, WAIT, REPLACE }

/** ⭐ What a launch does once its self-tests are read ([afterSelfTest], [HarnessOps.launchBackend]). */
internal enum class AfterSelfTest { KEEP, RELAUNCH, REFUSED, STOP }

/**
 * ⭐ Pure: whether `dit_diagnose` may add [name]=[value] to the engine's launch. A fault for a control is a switch: a
 * number or a word. ⚠⚠ Refused: the loader's own variables (`LD_PRELOAD`, `LD_LIBRARY_PATH`) and every value with a
 * path in it, which is what names a program the engine starts (`NM_ANIMA_EXTERN`, `NM_MOSS_EXTERN`, `NM_WAN_EXTERN`),
 * a folder it loads libraries from, or a file it writes. The op's argument comes from whoever may start the harness,
 * any app the phone's owner gave the DUMP permission included, and the engine runs as this app: such an app could
 * have had its own library loaded into it (security review, 2026-12-24). ⚠ `nightmare-dit-env.txt` is not narrowed:
 * it is read from the app's own folder, which takes files from this app and the shell only.
 */
internal fun injectable(name: String, value: String): Boolean =
    SWITCH_NAME.matches(name) && !name.startsWith("LD_") && '/' !in value

private val SWITCH_NAME = Regex("[A-Z][A-Z0-9_]*")

/**
 * ⭐ Pure: the file a sideload op installs from, by name: [arg], or [fallback] when it names none. Null when [arg] has a
 * folder in it. ⚠⚠ A sideload installs native code (the DiT engine, the 8 Gen 1 route's runners, which are not checked
 * against a hash), and the op's argument comes from whoever may start the harness: the shell, and any app the phone's
 * owner gave the DUMP permission. With `../` in it the zip was read from wherever this app can read, the public
 * Download and Pictures folders included, where any app can put a file. The app's own external files folder takes
 * files from this app and the shell only (security review, 2026-12-24).
 */
internal fun sideloadName(arg: String?, fallback: String): String? {
    val name = arg?.trim().orEmpty().ifEmpty { fallback }
    return name.takeIf { it != "." && it != ".." && it.none { c -> c == '/' || c == '\\' || c == '\u0000' } }
}

/**
 * ⚠ Pure, GitHub #219: [learned] = a verdict new on this phone ([BackendProcess.takeHmxFailure]), [fp16Wrong] = this launch's fp16
 * self-test said WRONG or FAILED, new or known ([BackendProcess.takeFp16Wrong]); [before] and [now] = the launch's route and the
 * one the next launch would take ([BackendProcess.hmxRoute]). A changed route relaunches; a model now refused goes to the launch's
 * own refusal; the same route after a WRONG fp16 test stops (it would compute on that HMX again); anything else carries on.
 * ⚠ [before] null is a launch with no route of its own (Diagnose, a leg's environment): a new verdict relaunches, as before 1.6.485.
 */
internal fun afterSelfTest(learned: Boolean, fp16Wrong: Boolean, before: String?, now: String?): AfterSelfTest = when {
    !learned && !fp16Wrong -> AfterSelfTest.KEEP
    before == null -> if (learned) AfterSelfTest.RELAUNCH else AfterSelfTest.STOP
    now == BackendProcess.ROUTE_BLOCKED -> AfterSelfTest.REFUSED
    now != null && now != before -> AfterSelfTest.RELAUNCH
    fp16Wrong -> AfterSelfTest.STOP
    else -> AfterSelfTest.KEEP
}

/**
 * ⚠ Pure: the log's line for a relaunch from [before] onto [now] ([BackendProcess.hmxRoute]), which says what really changes (GitHub
 * #219, fix d). "Without it: slower, but right" only where the next launch turns the matrix unit off. ⚠ A GPU launch that stays on
 * the GPU is judged by its NPU half ([BackendProcess.hmxRoute] keeps it): "on the GPU" only for a move to the GPU.
 */
internal fun relaunchWords(now: String?, before: String? = null): String {
    val start = "this phone's NPU matrix unit (HMX) failed its self-test. "
    if (now == null) return start + "Starting again"
    val gpu = BackendProcess.ROUTE_GPU
    if (now.startsWith(gpu) && before?.startsWith(gpu) != true) return start + "Starting again on the GPU"
    val env = if (now.startsWith(gpu)) now.removePrefix(gpu).removePrefix(";") else now
    return when {
        "${BackendProcess.NO_HMX_KEY}=0" in env -> start + "Starting again without it: slower, but right"
        "${BackendProcess.I8ONLY_KEY}=1" in env -> "this phone's NPU matrix unit (HMX) failed its 16-bit self-test. Starting again in its 8-bit mode"
        env.isEmpty() -> "this phone's NPU matrix unit (HMX) failed its 8-bit self-test. Starting again in its 16-bit mode"
        else -> start + "Starting again another way"
    }
}

/** ⚠ Pure: a serving backend that would render wrong, or as Settings no longer say: started again ([HarnessOps.ensureBackend]). */
internal fun unfit(hmxFailed: Boolean, i8Stale: Boolean): String? = when {
    // ⚠ GitHub #219 (fix d): no "without it" here. Which route the next launch takes is [HarnessOps.launchBackend]'s to say.
    hmxFailed -> "this phone's NPU matrix unit (HMX) failed its self-test. Starting again"
    i8Stale -> "the INT8 HMX setting changed since this backend launched. Relaunching"
    else -> null
}

/** ⚠ Pure: no process, launch one; one still loading what this Run needs, wait for it; one loading something else, stop it. */
internal fun whenSilent(running: Boolean, have: ContextKey?, want: ContextKey): Silent =
    if (!running) Silent.LAUNCH else if (have == want) Silent.WAIT else Silent.REPLACE
