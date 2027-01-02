package com.abrah.nightmare

import android.content.Context
import android.util.Log
import java.io.File
import java.io.IOException
import java.util.zip.ZipInputStream

/**
 * ⭐⭐ `libdit_engine.so` — the FLUX.2 / Z-Image engine, DOWNLOADED rather than
 * shipped in the APK.
 *
 * ⚠ Why it left the APK: it is 55.7 MB on disk and 21.9 MB deflated inside the
 * archive, which was 23% of `v1.5.500`, and it is dead weight on every phone
 * that never renders a DiT model. Its WEIGHTS already download (6.7–8.8 GB), so
 * the runtime shipping while the model does not was simply inconsistent.
 * `notes/HANDOFF.md` §7.
 *
 * ⚠⚠ It must land in [BackendProcess.runtimeDir] — internal storage — and
 * nowhere else. `getExternalFilesDir` is emulated storage and mounted `noexec`,
 * so a `.so` there cannot be mapped `PROT_EXEC` and `dlopen` fails. That is why
 * this does NOT follow [com.abrah.nightmare.segment.Segmenter] into
 * [BackendProcess.modelsDir]: the segmenter's files are ONNX data read by the
 * CPU, this one is code the backend maps.
 *
 * ⚠ The Hexagon skels (`assets/ditlibs`, 1.8 MB) stay in the APK. They are
 * FastRPC payloads handed to the DSP by bare name, not something anything on
 * the CPU loads, and 1.8 MB does not pay for a second moving part.
 *
 * ⭐ Everything else here is [com.abrah.nightmare.segment.Segmenter]'s shape —
 * a `.part` download, a length check, an unpack through a temp name, a stamp
 * that makes a stale copy reinstall rather than load. Read that one first; the
 * two deviations are argued where they occur.
 */
object DitEngine {

    private const val TAG = "DitEngine"

    const val LABEL = "FLUX.2 / Z-Image engine"

    /** The one entry in [URL]'s archive, and what `--lib_dir` is searched for. */
    const val FILE = BackendProcess.DIT_ENGINE

    /**
     * ⚠⚠ **TAG-PINNED, and that is the whole staleness mechanism.** The engine
     * is ABI-bound to the backend executable in the APK that names it
     * (`DIT_ENGINE_ABI_VERSION`, `backend-src/src/DitEngine.h`), so a mutable
     * `…/main/…` pointer of the kind every model download uses would hand an
     * old install a newer engine than its core. A release asset at a tag cannot
     * move.
     *
     * ⚠ The tag need not match the app version, and by the rule below it
     * normally will not: `v1.5.501` hosted the alpha.1 engine for apps
     * 1.5.502–1.5.503. This is the SECOND engine — upstream local-dream
     * v3.0.0-alpha.2, `DIT_ENGINE_ABI_VERSION` 3, with the Hexagon op fix
     * (their a7dd738) that image editing needs. ⚠⚠ An app built before
     * 1.5.504 keeps fetching the alpha.1 engine from the old tag and keeps
     * working, which is exactly what tag-pinning is for: the core refuses a
     * mismatched ABI outright, so old core + new engine must never meet.
     *
     * The THIRD engine: upstream v3.0.0-alpha.3 (Qwen Image 2.1) plus our LoRA
     * fields, ABI **105** (`backend-patches/dit/003`) — 1xx because our previous
     * LoRA engine and upstream's alpha.3 both called themselves 5 over
     * different structs.
     *
     * ⭐⭐ The NINTH engine, current (1.6.158): the eighth + `dit/018`, `temporal_tile_cut` in the
     * VAE's temporal tiling, which [com.abrah.nightmare.npu.WanVideoNode.TILING] asks for (the Wan
     * decode's seam flicker, `docs/VIDEO-GGML.md` §3). Still ABI 106: an engine without 018 ignores
     * the key, so the backend did not move. CI run 38509077877; skels unchanged.
     *
     * ⭐⭐ The engine current since 1.6.266: `dit-engine-abi110-h3enc`, CI 40950650774 (branch `dit-068`): abi110 +
     * `dit/079` (MiniMax H3's start picture encoded on the NPU's CONV_3D_CAUSAL, not a CPU 3D conv: 94 to 8 s of a
     * 384x672 clip on the S25, `docs/MINIMAX-H3.md` §5e). Still ABI 110; the wrapper only, skels are abi110's.
     * Before it, since 1.6.261: `dit-engine-abi110`, CI 40876155848 (branch `dit-068`): lora14 + `dit/069`-`076`
     * and `dit/078` (MiniMax H3, video with sound). ⚠ **ABI 110**, a two-binary change: `audio_vae_path` and `on_audio`
     * (backend 050); an ABI 108 backend refuses this engine and the other way round. The wrapper only: skels are lora14's.
     * Before it, since 1.6.259: `dit-engine-abi108-lora14`, CI 40741059307 (branch `dit-068`): stream +
     * `dit/068` (a Wan 2.2 A14B user LoRA binds to its expert by a "high:" / "both:" path prefix, TG #7454).
     * The wrapper only: skels are stream's. Still ABI 108.
     * Before it, since 1.6.256: `dit-engine-abi108-stream`, CI 40591974445 (branch `dit-060`): fibo +
     * `dit/060` (a cut graph carries use counts, so a streamed DiT fuses its ops again), `dit/061` (every weight repack
     * threaded, fp8 a word at a time), `dit/062` (the loader reads with `pread` in 16 MiB chunks), `dit/064` + `dit/051`
     * (the graph-cut and runner caches reuse buffers) and `dit/063` + `dit/065` (the qk-norm rope kernel in token
     * blocks with an L2 prefetch). Z-Image streamed at 4 GiB on the S25 (`sd-cli`): sampling 74 to 41 s, pictures
     * byte-identical (`docs/ENGINE-PERF.md` §2g). Still ABI 108; the v69-v81 skels are this build's, v85 stays fibo's.
     * Before it, since 1.6.249: `dit-engine-abi108-fibo`, CI 40386764103 (branch `dit-056`): i2v720 +
     * `dit/055` (FLUX.3 cut points, so an 8 Gen 3's 2.75 GiB streams it), `dit/056` (Fibo 2.0 Edit, upstream #2180) and
     * `dit/057` (Fibo's self-attention through the fused qk-norm + rope: S25 512² 53 to 15 s a step; `docs/FIBO2.md`).
     * Z-Image Turbo byte-identical to i2v720 on the S25. Still ABI 108; skels unchanged.
     * Before it, since 1.6.237: `dit-engine-abi108-i2v720`, CI 40169137127: a14fast + `dit/052` (TAEHV
     * encodes in chunks sized by the clip's area, `SD_TAEHV_ENCODE_CHUNK_MPX`, overlap 6 not 8: Wan 2.2 14B image to
     * video at 720x1280 asked 5.7 GB in one chunk and failed; byte-identical at 320x544) and `dit/053` (two VAE tiles
     * that barely overlap become three: the out-of-memory decode retry split 720 px into two halves meeting at a hard
     * seam). Still ABI 108; skels unchanged.
     * Before it, since 1.6.235: `dit-engine-abi108-a14fast`, CI 40137515324: flux3wan + `dit/046` (a Wan
     * 2.2 14B block in token chunks: 832x480 5 s fits 4.5 GiB, byte-identical), `dit/047`/`048` (MOSS-Image edit
     * references and a per-model reference preset, unused until the backend's `NM_DIT_NATIVE_EDIT`), `dit/049` (the
     * 14B's high-noise Lightning LoRA reaches the high-noise expert: before it every tensor was filtered out and the
     * first two steps ran undistilled) and `dit/050` (streamed weights load while the previous segment computes:
     * 320x480 1 s 182 to 106 s, 480x832 1 s 372 to 273 s, byte-identical). Still ABI 108; skels unchanged.
     * The TWENTIETH engine: `dit-engine-abi108-flux3wan`, CI 40107042364: the wanfa engine + `dit/042`
     * (FLUX.3 Image Klein, a backport of upstream #2143), `dit/043` (its fused Q/K norm + rope), `dit/044` (Wan 2.2
     * A14B's high-noise expert and per-expert LoRAs from the environment) and `dit/045` (FLUX.3's txt_in and mlp_out
     * scaled through the NPU's fp16 matmul, which they overflowed: noise without it). Still ABI 108; skels unchanged.
     * The NINETEENTH engine: `dit-engine-abi108-mossrope`, CI 39739946133: the eighteenth + `dit/035`,
     * MOSS-Image's Q/K norm and rope as one fused op (its composed rope was ~13 of 18.7 s a step at 512², `docs/MOSS.md`
     * §3). Still ABI 108; backend and skels unchanged.
     *
     * The EIGHTEENTH engine: `dit-engine-abi108`, CI 39248301752: the seventeenth + `dit/031` (Hexagon
     * concat of contiguous tensors as HVX block copies: Wan decode 7.50 to 4.85 s, pictures bit-identical) + `dit/032`
     * (**ABI 108**: `dit_gen_params.scheduler`, Karras and Exponential on the DiT samplers; backend 038). ⚠ A
     * two-binary change: an ABI 107 backend refuses this engine and the other way round. New v73-v81 skels.
     *
     * The SEVENTEENTH engine: `dit-engine-abi107-hmxtest`, CI 39103362819: the sixteenth + `dit/030`, an
     * HMX self-test at session start (one Q4_0 256x256 matmul on HMX against the CPU, one `ggml-hex: … HMX self-test:`
     * line, kept in error reports by [BackendProcess.engineNpuLine]); the 8s Gen 3/4 question. S25: ok, rel-err 0.0003.
     * Still ABI 107, backend and skels unchanged.
     *
     * The SIXTEENTH engine: `dit-engine-abi107-ideogram`, CI 39099673021: the fifteenth + `dit/029`,
     * Ideogram 4's Q/K norm and rope as the fused `ggml_qknorm_rope` (its split-half rope reordered into the kernel's
     * interleaved order; 73-85 s a step at 768² before, 36-42 s after, S25). Still ABI 107, backend and skels unchanged.
     *
     * The FIFTEENTH engine: `dit-engine-abi107-moss`, CI 39040008523: the fourteenth + `dit/028`,
     * MOSS-Image (its DiT, the Qwen3.5 encoder with its tokenizer.json via `SD_QWEN35_TOKENIZER`, run-time LoRA on
     * separate q/k/v; ported from upstream #2148, `docs/MOSS.md`). Still ABI 107, backend and skels unchanged.
     *
     * The FOURTEENTH engine: `dit-engine-abi107-lokr2`, CI 38978502945: the thirteenth + `dit/027`,
     * LoKr's runtime forward with a factored w1/w2 in LyCORIS order (a tester's Krea 2 LoKr aborted on
     * `ggml_can_mul_mat` at the first step, 2026-10-16). Still ABI 107, backend and skels unchanged.
     *
     * The THIRTEENTH engine: `dit-engine-abi107-zimage`, CI 38869095514: the twelfth + `dit/025`,
     * Z-Image's `attention.out` pre-scaled 1/16 on Hexagon for non-FP8 weights (its result overflowed fp16, so every
     * Q4_0/Q8_0 GGUF render was a NaN latent, `docs/DIT.md` §2e); what lets an 8 Gen 3 take Z-Image's Q4_0 build.
     * Still ABI 107, backend unchanged; v79/v81 skels byte-identical.
     *
     * The TWELFTH engine: `dit-engine-abi107-encchunk`, CI 38850507798: the eleventh + `dit/024`,
     * TAEHV encodes a long control video in overlapped time chunks (Wan Fun Control at 5 s, GitHub #40;
     * byte-identical to the whole-clip encode). Still ABI 107, backend unchanged; v79/v81 skels byte-identical.
     *
     * The ELEVENTH engine: `dit-engine-abi107-iris`, CI 38776845309: the tenth + `dit/022`,
     * Iris-3B (a pixel-space DiT, no VAE; its default schedule is Turbo's). Still ABI 107, so backend 035
     * (`--type iris`) is the only other half; v79/v81 skels byte-identical.
     *
     * The TENTH engine (1.6.165): `dit-engine-abi107-refcap`, CI 38743114916: the ABI 107
     * one + `dit/021`, a wired reference encoded at no more than `DIT_REF_MAX_PIXELS`, which backend 034
     * sets per request below v79 (GitHub #35). Still ABI 107; v79/v81 skels byte-identical.
     *
     * The NINTH engine: ABI **107** (`dit-engine-abi107-fun`, CI 38704238843): the eighth + `dit/019`
     * (Wan 2.2 Fun 5B Control) + `dit/020` (control frames and a reference picture on the video params),
     * which backend 033 sends. ⚠ ABI 107 against a 106 backend is refused both ways: APK and URL move
     * together. v79/v81 skels unchanged (byte-identical).
     *
     * The EIGHTH engine: ABI **106** — the Anima engine + Wan 2.2 video (`dit/009`,
     * `010`, `012`, `013`, `016`, `017`: `generate_video`, `docs/VIDEO-GGML.md`). The backend moved
     * with it (backend 028), so every DiT install re-fetches it once. CI run 38404727564; skels
     * unchanged (012 is ggml's host side).
     *
     * The SEVENTH (1.6.141): the sixth + `dit/008`, Anima's fused ops (CI run 38253705642).
     *
     * The SIXTH engine (1.6.133): the fifth + `dit/007`, graph-cut points in Qwen Image
     * 2.1's DiT so the budget can split it too (CI run 38105032541; skels unchanged).
     *
     * The FIFTH engine (1.6.129): the fourth + `dit/006`, which reads a VRAM budget
     * from `DIT_MAX_VRAM` so an 8 Gen 3 splits a DiT it cannot map whole ([BackendProcess]).
     * Its v79/v81 skels are byte-identical to the fourth's (CI run 38090219858; ggml unchanged).
     *
     * The FOURTH engine: upstream v3.0.0-alpha.4 (the fused DiT
     * modulation, ~20% per step; Qwen 2.1's FP8 loader), `dit/003` unchanged,
     * STILL ABI 105 — the header did not move, so the backend did not either.
     * ⚠ Its v79/v81 skels came from the same CI run (37434737157) and ship in
     * this APK's `assets/ditlibs`: a new engine is a new URL AND new skels.
     *
     * ⚠ So: a NEW engine build gets a new filename at a new tag, and this
     * constant changes with it — [isInstalled] compares the stamp against this
     * exact string, so changing it is what makes every existing install
     * re-fetch. ⚠⚠ The corollary, and the way to get this wrong: do NOT
     * re-upload the same engine under each release's tag. The URL changing is
     * read as "the engine changed", and every user would re-download 22 MB per
     * app update for nothing. Point at the release the engine LANDED in.
     * (Same rule, same reason, as `Segmenter.URL`'s "a new filename per
     * revision, never an upload over the old one".)
     */
    // ⭐ Current since 1.6.355: the line below + `dit/105` (GitHub #104, #105): a dead NPU process, a refused map, VTCM or
    // HMX lock end the run with a reason instead of waiting for ever; `GGML_HEXAGON_MAX_BUFS` for the v69 trial. CI
    // 46192423995, branch `dit-105-engine`. Still ABI 111; skels v69-v81 rebuilt (`../LocalDream/dit-engine-skel105`).
    // Before it, since 1.6.343: `dit/101` (attention's V cast, ~1 %), `dit/103` (FLUX.1's schedule counts
    // 2x2 patches: no brick texture), `dit/102` + `dit/104` (H3 Image's Euler Spectral, per request: [ModelCatalog.H3_SPECTRAL]).
    // CI 44953449665, branch `dit-104-engine`. Still ABI 111; the skels are unchanged (ggml only).
    // Before it, since 1.6.310: sched097 + `dit/099` (OpenCL only, a no-op here, so both lines stay level) + `dit/100`,
    // MiniMax H3 Image (sd.cpp #2324 ported: the six PDD heads, its 2D VAE). CI 44406412683, branch `dit-100-engine`.
    // Still ABI 111; the wrapper only. ⚠ The GPU engine has no `dit/100`: H3 Image is an NPU model (v79).
    // Before it, since 1.6.295: keep095's line (`dit/094` Spectrum, `dit/095` kept runners, both off unless
    // [BackendProcess.ditSpeedEnv] sets them) + `dit/097`, the schedules `linear_quadratic`, `beta57` and `radiance_shift`
    // (GitHub #111). CI 43537069630 (NPU), 43537079267 (GPU), branch `dit-088-engine`. Still ABI 111; the wrapper only,
    // skels are `dit/091`'s. ⚠ An older engine reads an unknown schedule as the model's own, so old and new mix safely.
    // Before it, since 1.6.382 (GitHub #104 Round 2), `anima113`: the same + `dit/112`, Anima's tiny decoder on the NPU through
    // HexAnima's QNN context and `vaerun` when `NM_ANIMA_VAERUN` is set ([HexAnima.animaEnv]), the CPU decode as its fallback,
    // + `dit/113`, a flat QNN decode (Anima's `vaerun`, MOSS's `vaetile`) falls back to the engine's own decoder (a v69
    // context ran on the S25's v79 and returned zeros). CI 49127792976 (NPU), 49127796437 (GPU), 49127800168 (GPU v82).
    // ABI 111; skels unchanged.
    // Before it, since 1.6.379: lora108 + `dit/111` (every Qwen tokenizer pre-splits as Hugging Face does: it was wrong on
    // 14 of 33 test prompts, double spaces, upper-case contractions, non-ASCII digits; `docs/TOKENIZERS.md`) + `dit/109` and
    // `dit/110` (GitHub #104, HexAnima's 8 Gen 1 route), which stay OFF unless `NM_ANIMA_EXTERN` / `NM_MOSS_EXTERN` are set,
    // and only branch `hexanima-v69` sets them. S25 A/B: plain prompts byte-identical on Anima and MOSS. CI 49087779971. ABI 111.
    // Before it, since 1.6.367: npufail105 + `dit/106` (skel only) + `dit/107` + `dit/108`: below v75, while a runtime
    // LoRA is live (108 sets `GGML_HEXAGON_LORA_ACTIVE`), a matmul with input rows over 65,535 bytes takes HVX. Klein 9B
    // with any LoRA stopped the NPU on an 8 Gen 2 at single_blocks' linear2 (GitHub #176); without a LoRA the same op is
    // fine on HMX, and HVX there was 4x slower. CI 48198651471, branch `dit-107-engine`. ABI 111; skels = 106's.
    // ⭐ Current: fuse173 + `dit/174` to `dit/183`, for the INT8-only chips (8s Gen 3, 8s Gen 4): LoRA on INT8 products (174), INT8 attention
    // (175, in parts where the keys outgrow VTCM 183), INT8 convolutions so the picture decodes on the NPU (178), a 16-bit group norm that is
    // right below v79 (182), and a refused decode tried in two large tiles before nine (180). On every NPU: an imported MOSS gets the fused ops
    // (176, its pictures change once) and the loader no longer sleeps 200 ms per streamed segment (179). `dit/181` is a test switch.
    // The skels also hold `dit/184`: the f32 group norm left the last 16 values of some chunks unwritten, which put coloured bars and a tint
    // into decodes of some sizes (832x1216 on 8 MB of VTCM, 896x1152 on 4 MB): skels CI 50534251855, v85 50534262283; the engine file is the same.
    // ⭐ And `dit/185` (since 1.6.431): v73 and v75 (8 Gen 2, 8 Gen 3) had the old attention softmax, -34 % cycles an attention op on an S25 forced
    // to them. Only those two skels differ from 1.6.430's, CI 50591494278, branch `dit-185-fa-v75` (`docs/KROMA.md` §10a).
    // CI 50518250063, branch `dit-178-all`; v85 50518260611; GPU 50518342481 and 50519287422 (v82), branch `dit-183-gpu`. ABI 111.
    // Before it, since 1.6.423: fuse159 + `dit/147` and `dit/160` to `dit/173`. FLUX.2 Klein and Z-Image on the fused ops (a quarter fewer cycles a step in
    // 16-bit, pictures at 45 dB), and their INT8 ([DitRoute.int8]): an fp8 weight is converted once and kept in its own memory, +1 %.
    // `dit/171` keeps a DiT loaded between pictures ([DitMemoryPlan.keepsDit]). `docs/KROMA.md` §8. New skels v69-v85 again, for all three engines.
    // CI 50440142241, branch `dit-173-engine`; v85 50440145289; GPU 50440148653 and 50440152100 (v82), branch `dit-173-gpu`. ABI 111.
    // Before it, since 1.6.420: fuse135 + `dit/136` to `dit/146`, the fused ops in INT8 behind `GGML_HEXAGON_W8A8` ([DitRoute.int8],
    // the person's pick) and cheaper fp16 attention, + `dit/150` to `dit/156`, Krea 2 streamed (its text half on the NPU, fused MLP,
    // weights evicted before a run), + `dit/157`, a wrong NPU mapping is logged, + `dit/159`, a picture that decodes to static is
    // decoded once more (the fault itself is NOT found, GitHub #202). Seeds: Krea 2 changes slightly once; MOSS and Anima at
    // rounding level (35 and 32 dB against fuse135). The GPU engines carry the ggml-hexagon host patches and 159 only.
    // ⚠ NEW skels v69-v85 go with all three: `dit/157` made the reply longer, so an older skel or engine aborts beside a new one;
    // v85 is rebuilt too (the same list + `033b`, SDK 6.7, CI 50419183376; only the simulator has run it).
    // CI 50417612041, branch `dit-157-engine`; GPU 50419294950 and 50419299564 (v82), branch `dit-157-gpu`. ABI 111.
    // Before it, since 1.6.417: moss116 + `dit/117` to `dit/135`: a linear, its run-time LoRAs and what follows its output as
    // one NPU op, attention with a quarter fewer cycles, the text encoder's output kept for a repeated prompt. S25, 1024²,
    // seconds a step: MOSS 4 steps 10.2 to 6.4, Klein 4B fp8 + LoRA 7.0 to 5.0, Anima Turbo + LoRA 4.6 to 2.9
    // ⚠ Anima's seeds change ONCE here: `dit/135` gives it ggml's own GELU (the NPU's shortcut was 1 % off) and `dit/133`
    // fixes the scale of small 8-bit activation blocks. One step against the CPU: 24 dB with the GELU alone, 19 dB before.
    // (`docs/KROMA.md` §7; `backend-patches/README.md` has each patch and its switch). ⚠ NEW skels v69-v81 in assets/ditlibs
    // go with it; v85 keeps its old one and the new ops are refused there. CI 50314761689, branch `dit-120-engine`; GPU 50314768350
    // and 50314775655 (v82), branch `dit-120-gpu`. ABI 111.
    // Before it, since 1.6.399: i8hmx115 + `dit/116`: MOSS steps on HexAnima's 8 Gen 1 route reach the progress bar (the NPU
    // route branch logged a start line the wrapper does not read, so every step went out with total 0; TG-001). Only the
    // env-gated `NM_MOSS_EXTERN` path changes. CI 49908831639, branch `dit-116-engine`. ABI 111; skels = i8hmx115's.
    // Before it, since 1.6.394: the anima113 line + `dit/114` (`NM_DIT_GUIDANCE`, FLUX.1 Fill at 30; published as `guid114`,
    // never pinned alone) + `dit/115`, INT8 HMX (W8A8) from upstream ggml-hexagon (MIT), off unless `GGML_HEXAGON_W8A8` /
    // `GGML_HEXAGON_HMX_I8ONLY` are set: the 8s Gen 3 / 8s Gen 4 route ([BackendProcess.hmxEnv]). CI 49223728850, branch
    // `dit-115-w8a8`, byte-identical to the S25 A/B kit, where with both unset MOSS and Anima rendered the anima113
    // pictures byte for byte (`docs/ENGINE-PERF.md` §5a). ABI 111; skels v69-v81 rebuilt (`../LocalDream/dit-engine-i8hmx115`).
    // ⭐ Current: the NPU engine is next22 (13c3b518) = next21 + `331`, `333` to `342` (INT8 products in chunks by their cost, asked for per model; work done once a picture or a step; checks of a decode) and `350`, `351`: a phone's GPU may work out the steps of Klein and Anima in a program beside the engine
    // ([GpuSteps]), inert without `NM_GPU_STEPS`. The libraries are next21's. S25, 2027-01-02, that name unset: all seven check pictures are next21's, byte for byte. It is built twice, the second time for
    // cores without i8mm ([NPU_V82_URL]). The two GPU engines are next22 as well (e935e463) = next21's list + `341`, `345`, `350`, `351`: an older Adreno
    // has Anima that way ([GPU_KNOWS_STEPS]). CI: GPU 53276977758, v82 53276984471, branch `engine-next-22-gpu`. S21 FE, 2027-01-02, v82: Anima 1.2b, NitroFusion 2 and Klein 4B drew in the app.
    // Before it: next21, all three from one commit (cd3e4003) = next19 + `dit/324` and `330` (the Krea 2 edit LoRAs: the photo as they were trained on it; preset and boost come from the app,
    // [BackendProcess.refArgs]), `326` (Anima works the prompt out once a picture, the same bytes), `328` (a GGUF's noted shapes, #242), `329` (the switch of [LoraRowRule]), and `254` and `327`, both off and asked
    // for by nobody. The libraries are next18's, byte for byte, under a new archive name. S25, 2027-01-01, NPU engine: Anima Turbo 1.1 at 1024² and MOSS at 512² draw the picture of next17 and next18 byte for byte, Klein 4B
    // at 768² next16's; Krea 2 with both edit LoRAs at 768², and 2048² without a photo. ⚠ Not run on it: Z-Image, Qwen Image, Wan, FLUX.3, Ideogram, a file for `328`. ⚠ The v82 engine: not run on a phone.
    // CI: NPU 53040068455, GPU 53038831823, v82 53090756436, branches `engine-next21` and `engine-next21-gpu`.
    // Before it: the two GPU engines were next19 (c5e7aee5) = next18 + `dit/325`: on the Adreno 660 and 642L the attention kernel of `dit/321` was built before its build options were set, refused, and
    // never tried again. S21 FE (Snapdragon 888), 2026-12-31, Klein 4B Q4_0, 512x512, 4 steps: 417 s against next18's 862, the same picture (38.9 dB), one run each on the v82 engine. Nothing changes where
    // `split_kernel_programs` is off (read, not run). ⚠ The NPU engine comes out of the same commit byte for byte as next18's, so it keeps next18's name and nobody fetches it again. ⚠ The other GPU engine: not run
    // on a phone. ⚠ With it off, one more path asks for these options early: the 512-wide attention (`ensure_fa_f32_f16_prefill_512` in supports_op). Only the picture decoder is that wide, and it runs on the
    // CPU here ([DitGpu.BACKEND], vae=CPU): if the decoder ever moves to the GPU, `dit/325` matters there too. CI: GPU 52947028343, v82 52947045188, NPU for the comparison 52947013533, branch `engine-next19`.
    // ...and the NPU engine next18, all three from one commit (bd57be63) = next17 + `dit/323` (TG-097: a LoRA for Qwen Image 2.1 is applied in full whether its MLP's gate and projection are one
    // tensor or two, on a model file of either kind; up to next17 an apart one lost 128 tensors on the joined Q4_0 files) and, in the GPU engines alone, `dit/321` (one OpenCL program per
    // kernel where the driver cannot build several: the Adreno 660 starts). The libraries are next16's, byte for byte, under a new archive name. S25, 2026-12-31: base Qwen Q4_0 with an apart LoRA
    // 454 of 454 tensors (next17: 326), with a joined one beside it 384 of 384; without a LoRA, on MOSS, on Anima and on Klein 4B on the GPU the picture is next17's, byte for byte.
    // ⚠ Not run on a phone: our Turbo Q4_0 file (the same tensors), a joined LoRA on the FP8 file (PC only), the v82 engine. CI 52935785222, GPU 52935791043, v82 52935797318, branch `engine-next18`.
    // Before it, not released: next17, all three from one commit (c3af6ef0) = next16 + `dit/314` (GitHub #202: a decode with static is run again and the clean parts of two or three decodes are joined; since `dit/159`
    // the better of two whole pictures was kept). Host code alone: the libraries are next16's, byte for byte, under a new archive name. S25, 2026-12-31, Anima Turbo 1.1 at 1024²: next17 draws next16's picture byte for byte,
    // and so does a test build with static put into two decodes at different places (2 passes joined) and at overlapping ones (3 passes); about 2 s a further decode. ⚠ The cause of the static is not found, and the S25 has never
    // shown it by itself. CI: NPU 52871234695, GPU 52871280114 and 52871303785 (v82). ⚠ The GPU engines: not run on a phone.
    // Before it: next16, all three from one commit (71a5b505) = next15 + `dit/318` (Ideogram 4 and 4.6 work the prompt's text out once a run, not at every step; `NM_IDEOGRAM_TEXT_CACHE` "0" is the old way).
    // It changes `ideogram4.hpp` alone. S25, 2026-12-31, Ideogram 4 at 768²: the whole request 100.7 to 72.5 s in fp16 and 94.1 to 62.0 in INT8, both pictures as next15 drew them, byte for byte: that layer ran on
    // the CPU, 4.6 s a step. 4.6's file has it in Q8_0, where it was 0.26 s. The libraries are next15's, byte for byte, under a new archive name. CI: NPU 52838397144, GPU 52838404084 and 52838410894 (v82), the kept
    // text against every other prompt, LoRA, size and edit 52845162004. 4.6 on the S25 in INT8, a text picture and an edit: next15's, byte for byte, and no faster. ⚠ The GPU engines: not run on a phone.
    // Before it: next15, all three from one commit (440bd7fa) = next14 + `dit/317` (Ideogram 4 and 4.6 from fused ops, off unless `NM_IDEOGRAM_FUSED` is "1": [BackendProcess.ideogramFusedEnv]).
    // With it unset the S25 drew next14's text picture and edit byte for byte. It changes `ideogram4.hpp` alone. The libraries are next14's, byte for byte, under a new archive name.
    // CI: NPU 52825597232, GPU 52825605243 and 52825613454 (v82), the tiny whole model 52825591322. ⚠ The GPU engines: not run on a phone.
    // Before it: next14, all three = the engine before each + `dit/316` (Ideogram 4.6: [HAS_IDEOGRAM46]), nothing else: the NPU one on next13b, the GPU ones on next11. Ideogram 4 draws the
    // same bytes with and without it, and every line it changes in shared code asks for 4.6 first. The libraries are next13b's, byte for byte, under a new archive name. CI: NPU 52806843534
    // (f0880169), GPU 52804252113 and 52804259935 (v82, eb42fc5c), against upstream 52806984013. S25, 2026-12-31: 4.6 on the NPU engine, held to v75 and v73 too. ⚠ The GPU engines: never run on a phone with it.
    // Before it: next13b, the NPU engine alone = next10 + `dit/312` (Anima's pose net and scene net, [AnimaControl]'s siblings; interface **114**, which also answers
    // 112 and 113). CI 52510646021 and its picture test 52510571542, commit a152745e. Its libraries are next10's, byte for byte, v85 included. ⚠ The GPU engines stay next11: no 312, they answer 112.
    // Never shipped: next12 (`dit/303`, an NPU silent for 300 s ends the run; `dit/304`, the INT8 convolution's weight bytes) and next13 on it: Kandinsky was slower with it than
    // with next10 in both orders on the S25 (2026-12-30), the picture the same byte for byte.
    // Before it, since 1.6.492: next10 = next7 + `dit/310` and `dit/310b` (Kandinsky ImageSR 2.0: [UpscalerSpec.decoder]), `dit/302` (one frame of a 3D convolution on the INT8 matrix
    // unit; ⚠ on by itself beside [BackendProcess.I8ONLY_KEY], so the app always says "0" there: [BackendProcess.I8_UNIT]) and `dit/311` (a matrix unit job counts as
    // done when its last stores have landed; one line from llama.cpp). NEW skels v69 to v85, each with 311; v85 has it for the first time from the same commit. ABI 113.
    // ⭐ The GPU engines are next11: next6's + 302 and 310, still 112 (no `dit/301`). They have Kandinsky too, since one model set to the GPU brings them in for every
    // model. S25: MOSS's picture as next7 drew it, pixel for pixel, and Kandinsky's the same on both engines, byte for byte; the libraries other than v79 and the v82
    // engine were not run on a phone. CI 52353203408, branch `engine-next-10` (05cf8746), v85 52358248830; GPU 52361771724 and 52361777965 (v82), branch `engine-next-11` (7fb01603).
    // Before it, since 1.6.491: next7 = next6 + `dit/301` and `dit/301b` (a MiniMax H3 clip leaves its last latents in a file, or goes on from another one's, picture and sound:
    // [com.abrah.nightmare.npu.WanParts.HELD]). ABI 113, and it answers a backend that asks for 112. The wrapper only: the skels are next6's, byte for byte.
    // ⚠ The GPU engines stayed next6's (112): on them H3's parts are joined by the last frame, as before. CI 52178040870, branch `engine-next-7` (0cc15f10).
    // Before it, since 1.6.489: next6 = next4 + `dit/291` (below v79 no value waits in a DSP register across a memory access), `dit/292` and `dit/293` (MiniMax H3's blocks fused, v75 to
    // v81), `dit/294` to `dit/297` (a control picture for Anima and a mask's end, per request), `dit/298` (an input picture's encoding kept; off by default), `dit/299` (weights
    // stored for INT8 go on being stored when a model runs in pieces) and `dit/300` ("Finish now": [FinishNow]). ⚠ ABI 112: the backend must be built with this `DitEngine.h`,
    // an older engine beside it is refused. NEW skels v69 to v81; v85 keeps its old one, where the fused products are refused (`opt_arch > 81`).
    // ⚠ The cost of 291 on a real 8 Gen 2 or 8 Gen 3 is counted on the simulator, not measured. CI 52053840893, branch `engine-next-6` (3a79ba4b); GPU 52053844346 and
    // 52053848946 (v82), the same commit; v85 51201850555.
    // Before it, since 1.6.488 (never released on its own): next4 = next3 + `dit/252` and `dit/253` (Wan's blocks fused, off unless `NM_WAN_FUSED` is "1": [BackendProcess.wanFusedEnv]), `dit/280` (one
    // character from a picture on MOSS-Image, [MossSnapRef]; the NPU engine only), `dit/287` (a Wan clip decoded into finished frames: 1.3 GB less at 1280x704 and
    // 5 s, the same bytes), `dit/288` (a LoRA replaced under its name no longer meets the old one's text), `dit/289` (a FLUX.2 decode in large pieces, off unless
    // `NM_VAE_DECODE_WHOLE` is set: [BackendProcess.decodeWholeEnv]) and `dit/290` (Qwen Image 2.1's tiny decoder, [DitGpu.TAEQI21]: Turbo on the 8s chips). NEW skels v69 to v81 (252).
    // ⚠ `dit/291` is NOT in it: its cost on a phone is not measured. ⚠ v85 keeps its old skel: `NM_SNAPREF_MASK` there ([SnapRef.env]), and 252 is refused.
    // CI 51872285221, branch `engine-next-4-release` (3646ea04); GPU 51872301969 and 52017262158 (v82), the same commit; v85 51201850555. ABI 111.
    // Before it, since 1.6.487: next3 = comb250 + `dit/270` to `dit/272` (SnapRef on Anima at a strength other than 1 without the mask: 37.7 s for 47.0 on the S25,
    // 1024x1024, 10 steps), `dit/285` and `dit/286` (FLUX.3 Klein's and Fibo 2.0's blocks fused, off unless `NM_FLUX3_FUSED` or `NM_FIBO2_FUSED` is "1":
    // [BackendProcess.fusedEnv]), `dit/251` (the starting noise faster, the same bytes), `dit/274` (the kept text no longer hangs on the picture's size, but
    // for SDXL and HiDream-O1), `dit/234` (an fp8 Z-Image file with one scale per output), `dit/233`, `dit/273`, `dit/277`, `dit/278`; `dit/275` is off without
    // `NM_TE_PIECES`, which the app does not set. NEW skels v69 to v81. ⚠ v85 keeps its old one, without `dit/271`: `NM_SNAPREF_MASK` there ([SnapRef.env]).
    // CI 51791497073, branch `engine-next-3` (cd088a39); GPU 51791539522 and 51875311845 (v82), the same commit; v85 51201850555. ABI 111.
    // Before it, since 1.6.486: comb250 = audit230-no223 + `dit/193` (SnapRef on Anima takes a strength and a Style mode), `dit/232` (a Wan 2.2 5B clip decodes on
    // the NPU where the app gives it a decoder, with the CPU behind it), `dit/240` (Qwen Image 2.1's blocks fused, on unless `NM_QWEN21_FUSED=0`; only its 8-bit mode
    // was checked) and `dit/250` (a decode of one flat colour is said in the log with the word FLAT, GitHub #219). The wrapper only. CI 51556847804, branch
    // `engine-combined` (a6922238); GPU 51556878963 and 51556906344 (v82), the same branch. ABI 111.
    // Its skels: no223's byte for byte, but for v73's, new with `dit/263`: an 8-bit convolution with up to 16 output channels keeps what
    // rounding left of its weights. Without it every second frame of a Wan 2.2 clip came out slightly bluer on the chips that decode in 8 bits
    // (GitHub #224). CI 51724981907, branch `engine-wan-224` (8ae632e4). ⚠ v75 to v85 lack it: that kernel runs only with [BackendProcess.I8ONLY_KEY].
    // Before it, since 1.6.485: wan231 (wan212 + `dit/230`, Wan 2.2 Turbo's steps through HexAnima's kernels on an 8 Gen 1, inert without `NM_WAN_EXTERN`, +
    // `dit/231`, a faster 3x3 copy in the CPU's convolution) + `dit/213` to `dit/218` and `dit/220` to `dit/224` (`backend-patches/dit/series`; 219 waits).
    // The audit's fixes: DMA sizes the descriptor cannot hold, 16 MB or 65,536 rows and more, copied by HVX instead of cut short (213 to 215), the cut cache's spare no longer charged (216), a clip's decode checked
    // frame by frame (217), an NPU failure ends the run on the GPU engines too (218), a LoRA's rank read from its up half (220), convolution weights as HMX tiles
    // only with the matrix unit (221). 222 is a diagnostic, off without `NM_ACT_GUARD`. ⚠ WITHOUT `dit/223` (the NPU's GELU as ggml's own: it
    // changes what a seed draws on Anima and Wan; `engine-pin-audit230` is the same list with it). `dit/224` and `dit/231`: a
    // picture decoded on the CPU by the Wan-family decoder takes a third of the time and, by the decoder, a sixth to a half of the memory (its values move slightly: 49 dB on Qwen Image). NEW skels v69 to v85.
    // CI 51395242628, branch `engine-pin-audit230-no223`; v85 51201850555. ABI 111. ⚠ The GPU engines run the NPU models too once
    // one model is set to the GPU, and had been left without 100, 102, 104 (MiniMax H3 Image: "unknown", it never started) and 107, 108 (#176).
    // `tests/gpu-list` now fails on such a gap. GPU 51395269532 and 51395291218 (v82), the same branch.
    // Before it, since 1.6.471: duo192 + `dit/211` (Q4_1 weights in the INT8 kernel, off without `GGML_HEXAGON_W8A8_Q4_1`, which only Wan on an
    // INT8-only chip sets: [BackendProcess.hmxEnv]) + `dit/212` (Wan embeds the text once a step when it streams, always on, latents
    // byte-identical): Wan 2.2 on the 8s Gen 3 and 8s Gen 4 (`docs/ENGINE-PERF.md` §6). NEW skels v73-v85; v69's is the same file. CI
    // 51062321356, branch `dit-211-engine`; GPU 51062353560 and 51062361526 (v82), branch `dit-211-gpu`; v85 51062328651. ABI 111.
    // Before it, since 1.6.455: queue201 + `dit/192`, SnapRef reads two characters, a picture each (`docs/SNAPREF.md` §7): inert without `NM_SNAPREF`.
    // The wrapper only: the skels are queue201's, byte for byte. CI 50935982475, branch `dit-192-duo`; GPU 50939662692 and
    // 50939698883 (v82), branch `dit-192-gpu`. ABI 111.
    // Before it, since 1.6.448: snapref190 + `dit/200` (the NPU's worker threads do their part of every job exactly once: a forced race
    // broke 7 of 7 pictures before, 5 of 5 clean after), `dit/201` (v73's wide copy never prefetches past the rows it reads,
    // GitHub #148: 896x896 as v73 passed 2 of 2, the old library died in the same block) and `dit/191` (MOSS's step previews
    // on the 8 Gen 1 route, GitHub #209). Speed the same (0.3 %), pictures byte-identical. NEW skels v69-v85. CI 50883012253,
    // branch `dit-200-queue`; GPU 50864399195 and 50864407662 (v82), branch `dit-200-gpu`; v85 50883020076. ABI 111.
    // Before it, since 1.6.439: fuse183 + `dit/190`, SnapRef on Anima ([SnapRef], `docs/SNAPREF.md`): inert without `NM_SNAPREF`. The
    // wrapper only: the skels are 1.6.431's, byte for byte. CI 50613999498, branch `dit-190-snapref`; GPU 50614011240 and
    // 50614021137 (v82), branch `dit-190-gpu`. ABI 111.
    private const val NPU_URL =
        "https://github.com/AbrahamPaulJ/nightmare-mobile/releases/download/dit-engine-abi114-next22/dit-engine-abi114-next22.zip"

    /**
     * ⭐⭐ The Hexagon skels that go with [NPU_URL] and both GPU engines, by sha256: the files `assets/ditlibs` must hold. A dev or
     * release build fails when it holds others (`buildSrc/.../StagedLibs.java`; the folder is gitignored, so a new pin does not move
     * it). ⚠ A new engine moves these lines with its URL, and their archive goes up beside the engine as [SKELS_ZIP], where
     * `tools/fetch_prebuilt_assets.sh` finds it. The script and the build read this list: keep one entry a line.
     */
    internal val SKELS: Map<String, String> = mapOf(
        "libggml-htp-v69.so" to "1b5c49a95859c64a8993503e183d36055dffd66557c0fd39cf404d0c7fcb5a11",
        "libggml-htp-v73.so" to "987771210cb5f6923fa77614709aea73f9a72fc8182eea9b8d0ea3eed4f62d2c",
        "libggml-htp-v75.so" to "c5ee60b3e5cfec59e7a7d3ff00e3aeb901588796eb456e8f6e078f54c3a3274d",
        "libggml-htp-v79.so" to "c9e9f2ec210c414466794ad023fc9e34b047649dff8c8c590c6f44cc8fe403bb",
        "libggml-htp-v81.so" to "08a8bc87d544dbefe1512a643a65d3e1a23e16e4fc794dac1047456c7b93e45f",
        "libggml-htp-v85.so" to "dea5f1af5972ab8426a419d1e41aaa63ebc2a330b78999f6715a8ccebf64eadc",
    )

    /**
     * ⭐ The archive of [SKELS] on the engine's GitHub release, read by `tools/fetch_prebuilt_assets.sh`. ⚠ Skels that change while the
     * engine does not go up under a NEW name, never over the old file: every tag fetches the name it carries (v1.6.430: `ditlibs.zip`).
     */
    internal const val SKELS_ZIP = "ditlibs-next21.zip"

    /**
     * ⭐⭐ The GPU variant ([DitGpu]): the same patch line + ggml's OpenCL backend with the Adreno kernels and `dit/067`
     * (old drivers, Mali), `080` (the screen's turns), `081` (PR #28446). ⚠ It NEEDS `libOpenCL.so`, so only a phone
     * that has one is ever given it ([DitGpu.hasOpenCl]); it keeps the Hexagon backend, so an NPU model still runs.
     * Still ABI 110. Its own tag and file name, so the stamp tells the two apart and a switch re-fetches.
     */
    private const val GPU_URL =
        "https://github.com/AbrahamPaulJ/nightmare-mobile/releases/download/dit-engine-abi112-next22-gpu/dit-engine-abi112-next22-gpu.zip"

    /**
     * ⭐ The GPU variant built `-march=armv8.2-a+fp16+dotprod` (GitHub #147): the same patches, for cores without the int8
     * matrix instructions ([CpuFeatures.hasI8mm]). The Pixel 6 Pro's Tensor G1 died of SIGILL at the first CPU matmul
     * on the i8mm build (its 244 `smmla`); this one has none. CI 44943887240, branch `dit-103-gpu`. ⚠ It moves with
     * [GPU_URL]: a new GPU engine is built twice, the second time with that `cmake_args`.
     */
    private const val GPU_V82_URL =
        "https://github.com/AbrahamPaulJ/nightmare-mobile/releases/download/dit-engine-abi112-next22-gpu-v82/dit-engine-abi112-next22-gpu-v82.zip"
    private const val GPU_V82_BYTES = 24_285_327L
    private const val GPU_V82_FILE_BYTES = 59_604_984L
    private const val GPU_V82_SHA256 = "e5dca77fef54ad7af32944c21d2605ccab64d9a449cc7aee171bbfed3098ed11"

    /**
     * ⭐ The same engine without OpenCL for cores without i8mm, for [GpuSteps]: the program beside it opens the driver itself, under each of its three names, so
     * the engine must also start where there is no `libOpenCL.so`, which [GPU_V82_URL] needs. ⚠ It moves with [NPU_URL].
     */
    private const val NPU_V82_URL =
        "https://github.com/AbrahamPaulJ/nightmare-mobile/releases/download/dit-engine-abi114-next22/dit-engine-abi114-next22-cpu-v82.zip"
    private const val NPU_V82_BYTES = 23_668_362L
    private const val NPU_V82_FILE_BYTES = 56_911_264L
    private const val NPU_V82_SHA256 = "7e9bb64115a7207c6f87bf1ed6c8b44fe9bebff996de2f8417f0171811e2dfb6"

    /**
     * ⭐ Which of the two this phone runs: the GPU's wherever [DitGpu.wanted], and on every phone without i8mm: the NPU's is built with it alone, so
     * a chip the app does not know, whose DiT is not sent to the GPU, got an engine that dies at its first product.
     * ⚠ Never where [GpuSteps] is asked: the GPU engines lack its patches, and their own route is the processor there ([DitGpu.offSnapdragon]).
     */
    internal val gpu: Boolean get() = !GpuSteps.here() && (DitGpu.wanted() || !CpuFeatures.hasI8mm)

    /**
     * ⚠ Whether [GPU_URL] and [GPU_V82_URL] hold dit/350 and 351: an older Snapdragon runs one of them, and without the two it computes a picture from a
     * file that has no weights ([GpuSteps.older]). True in the change that pins two that do, never before.
     */
    internal const val GPU_KNOWS_STEPS = true

    /** ⭐ …and of the GPU's two, the ARMv8.2 build on cores without i8mm. Every phone with an NPU engine has them. */
    private val v82: Boolean get() = !CpuFeatures.hasI8mm

    /**
     * ⭐ Whether any engine we build runs on this phone's cores: the ARMv8.2 one still needs dotprod, fp16 and atomics on every core
     * ([CpuFeatures.runsV82]), which a Cortex-A73 or A53 has not; its first product there would be a SIGILL.
     * ⚠ And the phone's OpenCL driver, where that build is the GPU one, which links it and would not load without ([DitGpu.hasOpenCl]); [NPU_V82_URL] does not.
     */
    val startsHere: Boolean get() = CpuFeatures.hasI8mm || CpuFeatures.runsV82 && (DitGpu.hasOpenCl || GpuSteps.here())

    /** Said after the name of the model or engine that was asked for. */
    internal const val OLD_CORES = "does not run on this phone: the image engine needs newer processor cores"

    /** ⭐ Why [name] does not run where [startsHere] is false: its cores, or, on cores that would do, the missing OpenCL driver, in the words Run on has for it. */
    internal fun whyNotHere(context: Context, name: String): String =
        if (CpuFeatures.runsV82) "$name: ${context.getString(R.string.run_on_no_opencl)}" else "$name $OLD_CORES"

    /** ⭐ The pinned engine's name, as its release is tagged ("dit-engine-abi111-fuse173"): the full log's engine line. */
    val pin: String get() = URL.substringAfterLast('/').removeSuffix(".zip")

    /** ⭐ [pin] of the NPU engine, whichever of the three runs now. */
    val npuPin: String get() = NPU_URL.substringAfterLast('/').removeSuffix(".zip")

    val URL: String get() = current().url

    /**
     * ⚠⚠ All three pinned engines (NPU, GPU, GPU v82) have `dit/316`, Ideogram 4.6. Set to true ONLY in the commit that pins all three under
     * new names. An engine without it takes 4.6's file for Ideogram 4 and draws a wrong picture with no error, and one model set to the GPU gives
     * EVERY model the GPU engine. `DitEngineSourcesTest` fails while the model stands in the catalogue and this is false.
     */
    internal const val HAS_IDEOGRAM46 = true

    /** ⚠⚠ ...and `dit/324`, the Krea edits: an engine without it takes the photo for something else and draws a broken picture. The same rule as [HAS_IDEOGRAM46]. */
    internal const val HAS_KREA2_EDIT = true

    /**
     * ⚠⚠ The two GPU engines have `dit/341`, the second decode ([Prefs.decodeTwice]). Set to true ONLY in the commit that pins both under new names: an
     * engine without it takes no notice of the ask, and the check would count as done. The NPU engine has it from next22 on.
     */
    internal const val GPU_HAS_DECODE_TWICE = true

    /** ⭐ …and the engine this phone runs. ⚠ One model set to the GPU gives every model the GPU engine, Qwen on the NPU too. */
    val hasDecodeTwice: Boolean get() = !gpu || GPU_HAS_DECODE_TWICE

    /** ⭐ The interface (`DIT_ENGINE_ABI_VERSION`) the pinned engine speaks, read off its release's name, so it moves with the pin. */
    val INTERFACE: Int get() = interfaceOf(URL)

    /** ⚠ Pure: "…/dit-engine-abi112-next6.zip" is 112; 0 for a name that does not say. */
    internal fun interfaceOf(url: String): Int = Regex("-abi(\\d+)-").find(url)?.groupValues?.get(1)?.toInt() ?: 0

    /**
     * ⭐ The same archive, byte for byte, on Hugging Face, where every model already comes from.
     * A user report (2026-10-14): `Unable to resolve host "github.com"`, and the engine was the one
     * download the app could not make. [install] tries [sources] in order; [SHA256] checks whichever
     * answered, so a second source costs no integrity. ⚠ [URL] stays the version stamp either way.
     * ⚠ A new engine uploads here too, under the same file name as its GitHub asset.
     */
    val HF_URL: String get() = current().hfUrl

    /**
     * ⭐ Where [install] looks, in order: GitHub first, unless the user chose a Hugging Face mirror in
     * Settings (China: GitHub crawls there, a tester's report 2026-10-13), then Hugging Face first.
     * [Prefs.apply] rewrites [HF_URL] to that mirror on the way out.
     */
    internal fun sources(downloadBase: String, v: Variant = current()): List<String> =
        if (downloadBase != Prefs.HF_ORIGIN) listOf(v.hfUrl, v.url) else listOf(v.url, v.hfUrl)

    /**
     * ⭐ One engine variant's facts, read ONCE per install. ⚠⚠ Telegram Saved #8955 (an 8s Gen 3, 1.6.364): "no source
     * answered. github.com: downloaded 23341563 bytes, expected 24007012; huggingface.co: the same". 23,341,563 was that
     * build's NPU archive and 24,007,012 the GPU one: the GPU switch (or the chip probe) changed while the first
     * download ran, so the source list still named the NPU archive and every size check read the GPU's. Both hosts
     * "failed" at the same byte, and an install that got through would have stamped the NPU file with the GPU URL.
     */
    internal data class Variant(val url: String, val bytes: Long, val fileBytes: Long, val sha256: String) {
        val hfUrl: String get() = "https://huggingface.co/AbrahamPJ/nightmare-dit-engine/resolve/main/" + url.substringAfterLast('/')
    }

    internal fun current(): Variant = when {
        v82 && !gpu -> Variant(NPU_V82_URL, NPU_V82_BYTES, NPU_V82_FILE_BYTES, NPU_V82_SHA256)
        v82 -> Variant(GPU_V82_URL, GPU_V82_BYTES, GPU_V82_FILE_BYTES, GPU_V82_SHA256)
        gpu -> Variant(GPU_URL, GPU_BYTES, GPU_FILE_BYTES, GPU_SHA256)
        else -> Variant(NPU_URL, NPU_BYTES, NPU_FILE_BYTES, NPU_SHA256)
    }

    /** ⚠ The ARCHIVE's size, measured off the file that was uploaded. */
    val BYTES: Long get() = current().bytes
    private const val NPU_BYTES = 23_668_778L
    private const val NPU_SHA256 = "c6f8d2c265cb7d46353e8f158a284b0033efbe46d4fa633340dbcc62ebedf076"

    /** The unpacked `.so`, checked after extraction. */
    /** ⚠ Public so a test can build an engine fixture without the network. */
    val FILE_BYTES: Long get() = current().fileBytes
    private const val NPU_FILE_BYTES = 56_913_376L

    /**
     * ⭐ The GPU variant: CI 41781422175 (branch `gpu-110`), the NPU list + 067 + 080 + 081 + `085`, `opencl=true`.
     * ⭐ ABI 111 (both engines, CI 41781412760 for the NPU one): `dit/086` an imported ESRGAN's `upscale()` and `087`
     * Real-ESRGAN x2/x1 (Fancy AI, Apache-2.0); the backend's /upscale calls it (054). Skels unchanged.
     * ⚠ 085: the Adreno Q4_0/Q5 GEMM wrote every 080 token chunk at the output's first rows: grey pictures on any GPU
     * without the dense DP4A kernel (an 8 Gen 1, Saved #7647; the S25 with it off). Skels unchanged.
     */
    // ⭐ Current since 1.6.399: the same + `dit/116` (MOSS steps on the 8 Gen 1 route reach the bar), CI 49908907467 (and
    // 49908913657 for v82), branch `dit-116-gpu`.
    // Before it, since 1.6.394: the same + `dit/114` + `dit/115` (INT8 HMX for the NPU models this engine also runs, off unless
    // [BackendProcess.hmxEnv] sets it), CI 49872730729 (and 49872750108 for v82), branch `dit-115-gpu`, whose 115 file differs
    // from the NPU one in one hunk's context only (this list has no `dit/098` / `dit/105`).
    // Before it, since 1.6.382: the same + `dit/112` (Anima's decoder on the NPU, env-gated) + `dit/113` (a flat QNN decode falls
    // back), CI 49127796437 (and 49127800168 for v82), branch `dit-109-gpu`.
    // Before it, since 1.6.379: the same + `dit/111` and the env-gated `dit/109` / `dit/110` (off on main), CI 49087773301 (and
    // 49087776478 for v82), branch `dit-109-gpu`.
    // Before it, since 1.6.309: sched097-gpu + `dit/099`, Z-Image's attention.out scaled 1/16 on OpenCL as on Hexagon
    // (`dit/025`). The plain Adreno Q4_0 GEMM accumulates in half8, so every Z-Image-family model (NitroFusion 2) came out
    // a flat green frame on any GPU without the dense DP4A kernel (item 84, an 8s Gen 4; the S25 with it off).
    // CI 44389663044, branch `dit-099-engine`. Still ABI 111, the wrapper only; the NPU engine is unchanged.
    private const val GPU_BYTES = 24_287_199L
    private const val GPU_FILE_BYTES = 59_607_096L
    private const val GPU_SHA256 = "6ca81444e235487fb68ded0b3fa275cea2591af1b4324c7da59fd1cc2c637250"

    /**
     * ⚠ A deviation from [com.abrah.nightmare.segment.Segmenter], which checks
     * length alone: this archive holds NATIVE CODE that a child process will
     * `dlopen`, and a length check cannot tell a truncated-then-resumed
     * download from a correct one. Hashing 22 MB costs ~100 ms once.
     * ⭐ It is the digest GitHub publishes for the release asset, so there is
     * no second place to keep it in step.
     */
    private val SHA256: String get() = current().sha256

    fun dir(context: Context): File = BackendProcess.runtimeDir(context)

    fun file(context: Context): File = File(dir(context), FILE)

    /** ⚠ Holds the [URL] it was installed from — see that constant. */
    private fun stamp(context: Context) = File(dir(context), ".dit-engine")

    private fun installedUrl(context: Context): String? =
        runCatching { stamp(context).readText().trim() }.getOrNull()

    /** Present, the right size, AND from the URL this build names; on the GPU, with its tiny decoders ([DitGpu]). */
    /**
     * ⭐ The engine this setting wants is the live one, or is made live from the one kept beside it ([restoreSpare]: two
     * renames, nothing downloaded). ⚠ The switch flipped anywhere but Settings (the API's `dit_gpu`, a restored backup)
     * left the other variant live, and `POST /run` refused "needs the DiT engine" with it on the phone (2026-11-15).
     */
    fun isInstalled(context: Context): Boolean {
        if (!startsHere) return false  // ⚠ one an older app version fetched could only crash; [install] says why there is none
        if (liveIsWanted(context)) return true
        if (!synchronized(this) { liveIsWanted(context) || restoreSpare(context) }) return false
        Log.i(TAG, "switched to the kept ${variantOf(URL)} engine, nothing downloaded")
        installed = true
        return liveIsWanted(context)
    }

    /** ⭐ Whether [DitGpu]'s small decoders come with the engine: with a GPU one, and off a Snapdragon, where NitroFusion 2 draws on the processor with its own. */
    private val taes: Boolean get() = gpu || GpuSteps.here()

    private fun liveIsWanted(context: Context): Boolean =
        file(context).length() == FILE_BYTES && installedUrl(context) == URL && (!taes || DitGpu.taesPresent(context))

    fun bytesOnDisk(context: Context): Long = file(context).length()

    /**
     * ⭐ The cheap answer for a launch path that should not hash or stat on
     * every render. Refreshed by [install], [delete] and app start.
     */
    @Volatile
    var installed: Boolean = false
        private set

    fun refresh(context: Context) {
        installed = isInstalled(context)
    }

    /**
     * Fetch and unpack. ⚠ Blocking — off the main thread.
     *
     * ⚠⚠ One at a time, and the second caller re-checks: two DiT installs (or an install and an import) both
     * appended to the same `dit-engine.zip.part` and unpacked into the same `.so.part`, and one renamed it while
     * the other still wrote, so a short engine could be stamped installed. [ModelInstaller]'s guard is per
     * MODEL id; the engine is shared by all of them.
     */
    fun install(
        context: Context,
        onProgress: (ModelInstaller.Progress) -> Unit,
        isCancelled: () -> Boolean = { false },
    ) = synchronized(installLock) {
        if (!startsHere) throw IOException(whyNotHere(context, "the $LABEL"))
        if (isInstalled(context)) {
            refresh(context)
            return@synchronized
        }
        pruneSpares(context)
        // ⭐ The GPU switch flipped back: the wanted variant is a spare beside the live one, two renames away.
        if (restoreSpare(context)) {
            if (taes && !DitGpu.taesPresent(context)) DitGpu.installTaes(context, onProgress, isCancelled)
            refresh(context)
            Log.i(TAG, "$LABEL: switched to the kept ${variantOf(URL)} engine, nothing downloaded")
            return@synchronized
        }
        // ⚠ The engine right and only a tiny decoder missing: fetch that, not the 23 MB again.
        if (taes && file(context).length() == FILE_BYTES && installedUrl(context) == URL) {
            DitGpu.installTaes(context, onProgress, isCancelled)
            refresh(context)
            return@synchronized
        }
        installOnce(context, onProgress, isCancelled)
    }

    private val installLock = Any()

    /** ⚠ Tests only: stands in for the network in [installOnce] (url, the `.part`, expected bytes). Null in the app. */
    @Volatile
    internal var downloadForTest: ((String, File, Long) -> Unit)? = null

    private fun installOnce(
        context: Context,
        onProgress: (ModelInstaller.Progress) -> Unit,
        isCancelled: () -> Boolean,
    ) {
        val dir = dir(context).apply { mkdirs() }
        val zip = File(dir, "dit-engine.zip.part")
        // ⚠⚠ The variant read once ([Variant]): the switch may flip while 23 MB downloads.
        val v = current()
        // ⚠ A partial of another archive (the variant changed since it was cut) is not resumed: same file name.
        val partOf = File(dir, "dit-engine.zip.part.url")
        if (zip.exists() && runCatching { partOf.readText().trim() }.getOrNull() != v.url) zip.delete()
        partOf.writeText(v.url)
        // ⭐ One archive, two hosts: a partial from one resumes from the other (the bytes are the same),
        // and a failure on the first is only logged unless the second fails too.
        val failures = mutableListOf<Pair<String, IOException>>()
        for (src in sources(Prefs.downloadBase, v)) {
            try {
                val fake = downloadForTest
                if (fake != null) fake(src, zip, v.bytes) else UpscalerCatalog.download(src, zip, v.bytes, onProgress, isCancelled)
                if (zip.length() != v.bytes) {
                    val got = zip.length()
                    zip.delete()
                    // ⭐ The archive's name in the message: Saved #8955's two numbers only made sense once someone matched them to files.
                    throw IOException("downloaded $got bytes of ${v.url.substringAfterLast('/')}, expected ${v.bytes}")
                }
                onProgress(ModelInstaller.Progress("verifying", 0, 0))
                val got = sha256(zip)
                if (got != v.sha256) {
                    zip.delete()
                    throw IOException("archive sha256 is $got, expected ${v.sha256}. The download is corrupt")
                }
                failures.clear()
                break
            } catch (e: ModelInstaller.Cancelled) {
                throw e
            } catch (e: IOException) {
                val host = java.net.URL(Prefs.apply(src)).host
                Log.w(TAG, "$LABEL from $host failed: ${e.message}")
                failures += host to e
            }
        }
        if (failures.isNotEmpty()) throw ModelInstaller.noSource(LABEL, failures)
        unpack(context, zip, v, onProgress, isCancelled)
        partOf.delete()
        // ⭐ The GPU variant's tiny decoders come with it (~20 MB), so a model on the GPU never launches without one.
        // ⚠ The variant this install fetched, not the live switch: a flip during the download would skip them or fetch them for nothing.
        if (v.url != NPU_URL || taes) DitGpu.installTaes(context, onProgress, isCancelled)
        // ⭐ Anima's and Z-Image's tiny decoders on the INT8-only chips. ⚠ The engine is in and works without it, so a failed fetch is only logged.
        if (DeviceProbe.caps().ditI8Hmx) {
            runCatching { DitGpu.installInt8Tae(context, onProgress, isCancelled) }.onFailure { Log.w(TAG, "tiny decoders: ${it.message}; Anima and Z-Image decode on the CPU without them") }
        }
        refresh(context)
    }

    /**
     * ⭐ An engine archive pushed by hand (the harness's `engine_sideload`), checked against THIS build's [BYTES] and
     * [SHA256] exactly as a download is: a new engine is A/B'd on the phone before its release exists, and publishing
     * the same bytes under [URL] afterwards changes nothing on a phone that sideloaded them.
     */
    fun installFrom(context: Context, archive: File) = synchronized(installLock) {
        val zip = File(dir(context).apply { mkdirs() }, "dit-engine.zip.part")
        archive.copyTo(zip, overwrite = true)
        val v = current()
        if (zip.length() != v.bytes || sha256(zip) != v.sha256) {
            zip.delete()
            throw IOException("$LABEL: ${archive.name} is not this build's engine (${archive.length()} bytes)")
        }
        unpack(context, zip, v, {}, { false })
    }

    private fun unpack(
        context: Context,
        zip: File,
        v: Variant,
        onProgress: (ModelInstaller.Progress) -> Unit,
        isCancelled: () -> Boolean,
    ) {
        onProgress(ModelInstaller.Progress("extracting", 0, 0))
        // ⚠⚠⚠ `.part` then RENAME, never a write in place — and here that is
        // not only about an interrupted unpack leaving a truncated file.
        // `FileOutputStream` opens with `O_TRUNC`, and truncating a file zaps
        // every page of every mapping of it, COW'd pages included, which
        // discards the linker's `.got.plt` fixups and SIGSEGVs whoever holds
        // it open. That is exactly the "ONE render per process" bug
        // (`docs/NEODRAGON.md` §5b, and the note on
        // [BackendProcess.prepareRuntime]). A re-install while a backend has
        // the engine `dlopen`'d is the same hazard; a rename swaps the
        // directory entry and leaves the old inode intact for that process.
        val tmp = File(dir(context), "$FILE.part")
        var extracted = false
        ZipInputStream(zip.inputStream().buffered(1 shl 16)).use { z ->
            while (true) {
                val entry = z.nextEntry ?: break
                if (entry.isDirectory || entry.name.substringAfterLast('/') != FILE) {
                    z.closeEntry()
                    continue
                }
                if (isCancelled()) throw ModelInstaller.Cancelled()
                tmp.outputStream().use { out -> z.copyTo(out, 1 shl 16) }
                extracted = true
                z.closeEntry()
            }
        }
        if (!extracted) throw IOException("$LABEL: the archive had no $FILE")
        if (tmp.length() != v.fileBytes) {
            val n = tmp.length()
            tmp.delete()
            throw IOException("$LABEL: unpacked $n bytes, expected ${v.fileBytes}")
        }
        tmp.setReadable(true, false)
        tmp.setExecutable(true, false)
        // ⭐ The other variant, when it is the live one, is kept as a spare rather than overwritten ([restoreSpare]).
        keepLiveAsSpare(context, v.url)
        // ⚠ Same directory, same filesystem, so this is `rename(2)`: atomic,
        // and it never truncates the file it replaces.
        if (!tmp.renameTo(file(context))) throw IOException("$LABEL: cannot replace ${file(context)}")
        zip.delete()
        stamp(context).writeText(v.url)
        refresh(context)
        Log.i(TAG, "installed $LABEL (${bytesOnDisk(context)} bytes)")
    }

    fun delete(context: Context) {
        file(context).delete()
        stamp(context).delete()
        for (v in listOf("npu", "gpu")) { spare(context, v).delete(); spareStamp(context, v).delete() }
        refresh(context)
    }

    // ⭐⭐ Both variants kept (the user, 2026-11-14: turning the GPU switch off asked for downloads). The GPU and NPU
    // engines are one file name, so each switch overwrote the other and the next Run asked for 23 MB again. Now the
    // live one is renamed to `libdit_engine.so.<variant>` when the other is installed, and renamed back when the
    // switch flips back: ~57 MB more on disk, no download either way. ⚠ Renames only, never a write in place: a
    // backend may hold the live file mapped ([unpack]'s note), and a rename leaves its inode alone.

    internal fun variantOf(url: String?): String? = when (url) {
        GPU_URL -> "gpu"
        NPU_URL -> "npu"
        else -> null
    }

    private fun spare(context: Context, variant: String) = File(dir(context), "$FILE.$variant")
    private fun spareStamp(context: Context, variant: String) = File(dir(context), ".dit-engine.$variant")
    private fun sizeOf(url: String) = if (url == GPU_URL) GPU_FILE_BYTES else NPU_FILE_BYTES

    /** The live engine, when it is the OTHER current variant and whole, becomes that variant's spare. */
    private fun keepLiveAsSpare(context: Context, wanted: String = URL) {
        val url = installedUrl(context) ?: return
        if (url == wanted) return
        val v = variantOf(url) ?: return
        val live = file(context)
        if (live.length() != sizeOf(url)) return
        if (live.renameTo(spare(context, v))) {
            spareStamp(context, v).writeText(url)
            stamp(context).delete()
        }
    }

    /** ⭐ The wanted variant's spare made live: true when it was there, whole and current. */
    private fun restoreSpare(context: Context): Boolean {
        val want = current()
        val v = variantOf(want.url) ?: return false
        val s = spare(context, v)
        if (s.length() != want.fileBytes) return false
        if (runCatching { spareStamp(context, v).readText().trim() }.getOrNull() != want.url) return false
        keepLiveAsSpare(context, want.url)
        if (!s.renameTo(file(context))) return false
        spareStamp(context, v).delete()
        stamp(context).writeText(want.url)
        return true
    }

    /** ⚠ A spare from an older engine (its URL is neither current one) is 57 MB nobody will run again. */
    private fun pruneSpares(context: Context) {
        for (v in listOf("npu", "gpu")) {
            val url = runCatching { spareStamp(context, v).readText().trim() }.getOrNull()
            if (url == null || variantOf(url) != v || spare(context, v).length() != sizeOf(url)) {
                spare(context, v).delete()
                spareStamp(context, v).delete()
            }
        }
    }

    private fun sha256(f: File): String {
        val md = java.security.MessageDigest.getInstance("SHA-256")
        f.inputStream().buffered(1 shl 16).use { input ->
            val buf = ByteArray(1 shl 16)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}
