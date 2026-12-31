# flash-ci

CI-only orphan branch: builds audio.cpp (0xShug0/audio.cpp, Apache-2.0, ShugoAI LLC) with only the `ace_music`
family (ACE-Music V1 Flash) for arm64 Android, CPU-only and with ggml's Hexagon backend, plus HTP skels.
Patches in `patches/` apply in order and must each change the tree. Weights are NOT here: they are under the
ACE Music V1 Flash Community License (https://acemusic.ai).

## Patches

- `001-ace-music-module-placement.patch`: each ACE Music module (lm, text_encoder, dit, decoder) takes its own
  device through the existing `exec_plan` session option, with `params.threads` (default 4) for a module moved to
  the CPU. `dit` and `decoder` also take `params.cpu_fallback`: the module stays on the accelerator and the ops it
  lacks run on the CPU through `ggml_backend_sched`, refused past `params.max_cpu_gflop` (default 1) of CPU work per
  evaluation. Every placement is logged as an `[ace_music.placement]` line. On Hexagon the fallback needs
  `GGML_HEXAGON_HOSTBUF=0`. Example:
  `--session-option 'exec_plan={"lm":{"backend":"cpu"},"text_encoder":{"backend":"cpu"},"dit":{"params":{"cpu_fallback":true}},"decoder":{"backend":"cpu"}}'`
- `002-ace-music-dit-htp-attention-layout.patch`: when the DiT runs on an HTP device, its RoPE input is made
  contiguous and flash attention gets F16 K, V (and mask), the layouts ggml-hexagon's kernels accept, so attention no
  longer falls back to the CPU. No effect on any other backend or module.
- `003-ace-music-memory.patch`: peak memory. `sequential_modules` loads each module when its stage starts and frees
  the ones whose stage is over (the text towers after encoding, the LM before the DiT, the DiT and decoder at the end;
  offline runs, the same windows in the same order). `decoder_column_budget_mb` bounds each decoder convolution's
  im2col on every backend (upstream does it for CUDA and HIP only): at the default 128-frame tile the decoder planned
  14.1 GB of compute buffer, 2.2 GB with 256 MB (a 10 s run on a PC CPU: peak RSS 4.1 GB). Every stage logs an
  `[ace_music.memory]` line (VmRSS, VmSwap and the process's own DMA-BUF from its fdinfo), and
  `AUDIOCPP_OOM_SCORE_ADJ` lets the engine raise its own OOM score before it loads anything.
- `004-ace-music-decoder-htp.patch`: the waveform decoder on the NPU. A new ggml op, `ggml_conv_2d_snake`, runs one
  decoder convolution with its Snake activation, bias, upsampled shortcut and phase unpacking in one pass over F16,
  channel-last activations: an HMX kernel on Hexagon v73+ (no im2col, weights tiled once at load) and a reference on the
  CPU. `GGML_OP_SIN` also runs on Hexagon now. Chosen with `exec_plan.decoder.impl=fused`; other plans are unchanged.
- `005-ace-music-lm-htp.patch`: the language model on the NPU. `exec_plan.lm.impl=split` runs all its layers on the
  accelerator and keeps the token and position embeddings and the logits on the CPU, outside the graph; long prompts go
  through in chunks of 512. CONCAT, zero PAD and COS run on Hexagon (the DiT used the CPU for them).
  The HVX quantizer of matmul activations computes its block scales in f32: in f16 every block whose largest value was
  about 1e-3 or less came out as noise.
  `ACE_MUSIC_LM_TRACE`, `ACE_MUSIC_LM_FORCE` and `ACE_MUSIC_LM_ONLY` compare two placements token by token.
- `006-hexagon-profile-table.patch`: `GGML_HEXAGON_PROFILE=1` also prints, at exit, the NPU time summed per op and shape
  (`[hex-prof]` lines on stderr). Off by default.
- `007-gated-delta-net-channel-rows.patch`: on an accelerator, the gated delta net convolves rows of channels
  (`ggml_ssm_conv_causal_silu_ext`, with a Hexagon kernel) instead of transposing its projection to rows of time and back:
  those two copies and the convolution were about 80 % of a DiT step. Contiguous copies over 64 KB use all HVX threads.
- `008-hexagon-matmul-rows-and-progress.patch`: matmuls of more than 1,024 activation rows stay on Hexagon (a song with
  lyrics needs them; the HMX kernels chunk the rows anyway), and `[ace_music.progress] music n/m` and `dit n/m` lines on stderr.
- `009-hexagon-vtcm-src1-cache.patch`: the ops of 004 and 007 and the one-token GATED_DELTA_NET write to the start of VTCM, where
  the HVX matmul (under 32 rows) keeps its quantized src1 for the next matmul with the same input; they now drop that copy. Without it the
  language model's one-token steps were wrong from 007 on.
- `010-fast-exit.patch`: the CLI leaves through `_exit` (stdout and stderr flushed first) once every output is written and
  every session object is gone. ggml-hexagon never closes its NPU session, so a plain return ran the static destructors with
  it open, the `dlclose` of `libcdsprpc.so` among them: the teardown that ends acestep.cpp's `ace-synth` with exit 139 on a
  v81 phone. With `GGML_HEXAGON_PROFILE` set the CLI still returns normally, so 006's table prints. The `audio_out=` line
  is flushed as soon as the WAV is in place, so a caller can tell a finished song from one cut short.
- `011-dit-freed-before-the-decoder.patch`: with `sequential_modules` (offline), every window's latents are rendered first, the DiT
  is freed, and then all windows are decoded in the same order. No window reads decoded audio, so the song is the same; the DiT and the
  decoder are no longer in NPU memory together (1.98 GB mapped before, more than some Hexagon v73 phones give one process).
- `012-worker-pool-claim.patch`: the NPU's thread pool takes a job together with its count, in one step. Before, a late worker could take a part of the next job and drop it, and the song waited for ever (`tests/pool`).
- `013-hexagon-stores-land.patch`: a matrix unit job counts as done, and a range as cleaned out of the cache, only when the stores have landed (dit/311 and dit/319 of the image engine, both from upstream llama.cpp, MIT).

`tests/run.sh` runs the Hexagon kernels of 004, 005, 007 and 009 on the simulator for v73, v75 and v79, each beside a control that must fail.
