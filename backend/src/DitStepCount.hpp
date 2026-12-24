// Which of the DiT engine's progress callbacks are the SAMPLER's steps (PipelineDit::forwardProgress).
//
// The engine has ONE progress callback, and three things report through it: the sampler (0, then 1..n of
// the schedule), the VAE's tiles, and the model loader (tensors loaded of tensors to load). With the
// weights streamed from disk (`all=disk`: every chip below v79, and a phone short of memory), the loader
// runs inside every sampling step, once per graph segment, and a segment of exactly n tensors reports
// "n of n". A MOSS block streams 4, 10 and 12 tensors, an Anima block 3 and 20, a LoRA's blocks their own
// count; so a 4-step MOSS render counted "4 of 4" during its first step and the bar sat at 4/4 for the
// whole render (TG-052, reproduced on the S25 with `all=disk`, 2026-12-18; at 8 steps an 8-tensor segment
// does the same).
//
// The VAE's tiles (0, then 1..n tiles, the same shape as the sampler's steps) never reach here with a total: the
// engine wrapper (local-dream's DitEngine.cpp forward_progress, v3.0.0-alpha.4) routes every callback outside its
// sampling window, "generating image:" to "sampling completed", as total 0, and offer() drops a total of 0. The pinned
// engine logs that window after the reference and img2img encodes and before the decode, so an encode of exactly
// `steps` tiles is not counted (TG-019, read 2026-12-24). No rule here could tell such tiles from steps by their
// numbers alone (the loader also reports partway counts); ⚠ an engine pin that moves "generating image:" before the
// encodes brings that bug back, so check the log order when the pin moves.
//
// ⇒ A sampler step counts only when it is the next one: the sampler reports every step in turn (Euler,
// Heun's paired calls, Spectrum's predicted steps, an img2img's trimmed schedule), a loader's segment jumps
// from 0 to its total. ⚠ Except a route that reports steps scaled: dit/116's `mossrun` (8 Gen 1,
// NM_MOSS_EXTERN) shows a pack that runs fewer steps than asked as 2, 4, 6, 8; it streams nothing in
// the engine, so it keeps the jumps.
#ifndef DITSTEPCOUNT_HPP
#define DITSTEPCOUNT_HPP

#include <algorithm>

struct DitStepCount {
  // The highest sampler step counted so far.
  int sampled = 0;
  // The schedule's length, once a callback of it has come (0 before).
  int steps = 0;
  // A callback with the schedule's length has come: the bar may move.
  bool started = false;
  // The route reports steps scaled (see above): a step may skip ahead.
  bool jumps = false;

  // [expected] is the schedule the request runs (an img2img's trimmed one), [requested] the steps asked
  // for. True when the callback was the sampler's.
  bool offer(int step, int total, int expected, int requested) {
    if (total <= 0) return false;
    if (total != expected && total != std::max(1, requested)) return false;
    const int s = std::clamp(step, 0, total);
    if (!jumps && s > sampled + 1) return false;
    started = true;
    steps = total;
    sampled = std::max(sampled, s);
    return true;
  }
};

#endif  // DITSTEPCOUNT_HPP
