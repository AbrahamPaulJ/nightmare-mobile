#ifndef PIPELINE_HPP
#define PIPELINE_HPP

#include <MNN/Interpreter.hpp>
#include <algorithm>
#include <chrono>
#include <cmath>
#include <cstring>
#include <functional>
#include <iostream>
#include <memory>
#include <numeric>
#include <optional>
#include <stdexcept>
#include <string>
#include <vector>
#include <xtensor/xadapt.hpp>
#include <xtensor/xarray.hpp>
#include <xtensor/xbuilder.hpp>
#include <xtensor/xeval.hpp>
#include <xtensor/xmanipulation.hpp>
#include <xtensor/xmath.hpp>
#include <xtensor/xrandom.hpp>
#include <xtensor/xview.hpp>

#include "Config.hpp"
#include "DPMSolverMultistepScheduler.hpp"
#include "DPMSolverSDEScheduler.hpp"
#include "EulerAncestralDiscreteScheduler.hpp"
#include "EulerDiscreteScheduler.hpp"
#include "LCMScheduler.hpp"
#include "LaplacianBlend.hpp"
#include "Logger.hpp"
#include "MemUtils.hpp"
#include "MnnUtils.hpp"
#include "PixelBytes.hpp"
#include "PromptCache.hpp"
#include "SDUtils.hpp"
#include "Scheduler.hpp"
#include "StartNoise.hpp"
#include "TextEncoder.hpp"
#include "Tiling.hpp"

// All per-request parameters. Image/mask buffers are pre-decoded by the
// request parser:
//   img_data:       [1,3,H,W] float, -1..1
//   mask_data:      [1,4,H/8,W/8] float, 0..1 (latent-space mask)
//   mask_data_full: [1,3,H,W] float, 0..1 (pixel-space mask)
struct ReferenceImage {
  std::vector<uint8_t> rgb;
  int width = 0;
  int height = 0;
};

// A LoRA adapter for a DiT render: a file on disk and how strongly to apply
// it. DiT only -- a QNN pipeline has no way to apply one, because its graph is
// an AOT-compiled context binary with nowhere to add a branch
// (../docs/ROADMAP.md 2f).
struct LoraRef {
  std::string path;
  float multiplier = 1.0f;
};

struct GenerationRequest {
  std::string prompt;
  std::string negative_prompt;
  int steps = 20;
  float cfg = 7.5f;
  unsigned seed = 0;
  // nightmare: ending the picture now would save a step ("Finish now"); set before each progress callback (PipelineDit).
  bool finish_offered = false;
  // nightmare (037): A1111's variation seed. The starting noise is slerped from
  // seed's toward subseed's by subseed_strength (0 = off, 1 = subseed's alone).
  unsigned subseed = 0;
  float subseed_strength = 0.0f;
  std::string scheduler_type = "dpm";
  bool use_opencl = false;
  bool show_diffusion_process = false;
  int show_diffusion_stride = 1;
  int width = 512;
  int height = 512;
  float denoise_strength = 0.6f;
  bool img2img = false;
  bool has_mask = false;
  std::vector<float> img_data;
  std::vector<float> mask_data;
  std::vector<float> mask_data_full;
  // Clean reference images for native multimodal editing. These are separate
  // from img_data: a reference is appended to the DiT token sequence instead
  // of being noised into the generation latent.
  std::vector<ReferenceImage> reference_images;

  // nightmare: the depth picture that steers an Anima DiT (DitEngine.h's
  // control_image_rgb): RGB8, exactly width x height, near is bright. Its
  // strength is control_strength below; control_end is the share of the steps
  // it acts for.
  std::vector<uint8_t> dit_control_rgb;
  float control_end = 0.5f;
  // nightmare (062): Anima's two small nets (NM_ANIMA_LLLITE, engine interface 114). control_image is then the picture of a body and
  // starts after control_start of the steps. scene_strength over 0: the hole of the mask is drawn to fit the start image around it.
  float control_start = 0.0f;
  float scene_strength = 0.0f;
  float scene_start = 0.0f;
  float scene_end = 1.0f;

  // LoRA adapters, applied by the engine for this generation only. Empty for
  // every family but the DiT ones.
  std::vector<LoraRef> loras;

  // Wire encoding for images sent back to the client: "raw" (RGB bytes),
  // "jpeg" or "png", each base64-wrapped inside the SSE JSON. Raw stays the
  // default for backward compatibility; jpeg shrinks a per-step preview by
  // an order of magnitude, which matters for remote (LAN) clients.
  std::string preview_format = "raw";
  std::string output_format = "raw";

  // SDXL aspect-ratio padded inpaint: when a non-1:1 ratio is requested for an
  // SDXL model, the pipeline still generates a 1024x1024 canvas, masks the
  // outer black border, and crops the centered region before returning.
  bool aspect_pad_inpaint = false;
  int target_crop_width = 0;
  int target_crop_height = 0;
  // True only when the base image is the synthetic white-on-black canvas
  // (txt2img path); this lets the VAE-encoder cache safely persist the encoded
  // latents per target size. False when the user uploaded their own image
  // (img2img / inpaint), where the base image is content-dependent.
  bool aspect_pad_synthetic_base = false;
  // ⭐ The sample() op: run everything up to and including the denoising loop,
  // then return the VAE-ready latent instead of decoding it. Off for every
  // /generate request, so the monolithic path is bit-for-bit unchanged.
  bool return_latent = false;
  // ⭐ img2img FROM A GRAPH: a starting latent supplied by the caller, in the
  // same VAE space opSample() and opVaeEncodeFromRgb() return.
  //
  // ⚠⚠ When this is set, generate() uses it INSTEAD of encoding img_data --
  // which is the whole point: a node graph already holds a latent, and making
  // it decode to pixels just so the backend could encode them again would cost
  // a VAE round trip (~190 ms and 1.4% of the picture, measured) for nothing.
  //
  // ⚠ Empty means "no latent supplied"; img2img then behaves exactly as it
  // always did, so /generate is unaffected.
  std::vector<float> init_latents;
  // ⭐ CONDITIONING supplied by the graph, so `encode_text` can be a wire
  // rather than a hidden step inside the sampler.
  //
  // ⚠ Empty hidden means "encode the prompt yourself", which is what /generate
  // always does. When set, the prompt strings are NOT re-encoded -- so the
  // handle the caller passed is exactly what the UNet sees, which is the only
  // way a CLIP node can be said to feed a sampler at all.
  //
  // ⚠⚠ A prompt is still REQUIRED even when this is set: generate() rejects an
  // empty prompt, and more importantly the prompt is part of the sample handle
  // key. Two renders that differ only in a conditioning handle must not collide,
  // and the conditioning's own hash is what the endpoint adds to the key.
  //
  // ⚠ Held as flat fields rather than as a `Conditioning`, because that struct
  // is declared BELOW this one. Reordering upstream types to hold it by value
  // would churn the patch record for a purely cosmetic gain.
  std::vector<float> init_cond_hidden;    // [2, seq_len, hidden_dim]
  std::vector<float> init_cond_pooled;    // SDXL only; empty for SD1.5
  std::vector<float> init_cond_time_ids;  // SDXL only
  int init_cond_seq = 0;
  int init_cond_dim = 0;
  // True when the request actually carried a "mask" field (real inpaint).
  // False when the mask was auto-installed by the aspect-padding pipeline
  // (txt2img / img2img-with-aspect). Used to decide whether to laplacian-blend
  // the decoded image against the original after generation.
  bool user_supplied_mask = false;
  // Per-step latent blend (re-imposing the original outside the mask at every
  // step). On by default for every model type; set 0 to disable, which is what
  // diffusers does for 9-channel inpainting checkpoints. Kept switchable
  // because that variant is worth re-checking on any new inpaint model -- see
  // the measurement noted at the blend site.
  int mask_latent_blend = 1;

  // ControlNet (--type controlnet): pre-decoded canny hint image in the
  // NHWC 0..1 float layout the QNN graph consumes directly, plus the
  // standard residual multiplier.
  bool has_control = false;
  float control_strength = 1.0f;
  std::vector<float> control_image_data;  // [1,512,512,3] NHWC, 0..1

  // Template UNet (backend-patches 015): a packed LoRA directory of
  // <input>.raw files and its strength, and the ControlNet context that turns
  // control_image into the UNet's residual inputs. Empty = none.
  std::string lora_dir;
  float lora_strength = 1.0f;
  std::string controlnet_path;
  // IP-Adapter (backend-patches 016): a directory holding pos/ and neg/, each
  // with ipk_<i>.raw / ipv_<i>.raw (float32) for the template's ipk_*/ipv_*
  // inputs -- the reference picture's K/V (IP scale folded into V) and the
  // unconditional ones. neg feeds the CFG uncond pass, pos the cond pass.
  std::string ip_dir;

  // Ultrafix: tiled img2img over an arbitrarily large (upscaled) input.
  // VAE encode, every UNet denoising step and the final decode all run as
  // overlapping fixed-size tiles blended back together, so the QNN graphs
  // keep their native size while width/height describe the full image.
  bool ultrafix = false;
  // UNet tile edge in pixel space = the model's native generation size
  // (client-provided for sd15npu, forced to 1024 for SDXL).
  int ultrafix_tile = 512;
};

// step / total_steps / optional base64 preview image.
using ProgressCallback = std::function<void(int, int, const std::string &)>;

// CLIP outputs for the [negative, positive] batch. `hidden` is what the UNet
// consumes as encoder_hidden_states; `pooled` and `time_ids` only exist for
// SDXL.
struct Conditioning {
  std::vector<float> hidden;    // [2, seq_len, hidden_dim]
  std::vector<float> pooled;    // [2, pooled_dim]
  std::vector<float> time_ids;  // [2, 6]
  int hidden_dim = 0;
  int pooled_dim = 0;
  int seq_len = 77;  // 77 for CLIP (SD/SDXL), 512 for Qwen/T5 (Anima)

  float *negHidden() { return hidden.data(); }
  float *posHidden() { return hidden.data() + (size_t)seq_len * hidden_dim; }
  float *negPooled() { return pooled.empty() ? nullptr : pooled.data(); }
  float *posPooled() {
    return pooled.empty() ? nullptr : pooled.data() + pooled_dim;
  }
};

// nightmare (029): "<sampler>[_karras|_exponential]". Samplers: dpm (DPM++ 2M),
// dpm_sde, dpm3 (DPM++ 3M), dpm3_sde, dpmpp_sde (058), euler, euler_a, lcm. The old values
// (dpm_karras, euler_a_karras, ...) parse exactly as before; an unknown base
// is still DPM++ 2M.
inline std::unique_ptr<Scheduler> createSchedulerBase(
    const std::string &base, bool use_karras, const char *timestep_spacing) {
  if (base == "euler_a" || base == "eulera") {
    return std::make_unique<EulerAncestralDiscreteScheduler>(
        1000, 0.00085f, 0.012f, "scaled_linear", "epsilon", timestep_spacing, 0,
        false, use_karras);
  }
  if (base == "euler") {
    return std::make_unique<EulerDiscreteScheduler>(
        1000, 0.00085f, 0.012f, "scaled_linear", "epsilon", timestep_spacing, 0,
        false, use_karras);
  }
  // nightmare (058): DPM++ SDE, two model calls a step (GitHub #121).
  if (base == "dpmpp_sde") {
    return std::make_unique<DPMSolverSDEScheduler>(timestep_spacing, use_karras);
  }
  // nightmare (060): lcm_trailing, LCM on 999/749/499/249 at 4 steps (DMD2).
  if (base == "lcm" || base == "lcm_trailing") {
    auto lcm = std::make_unique<LCMScheduler>(1000, 0.00085f, 0.012f,
                                              "scaled_linear", "epsilon", 50,
                                              10.0f, true, false);
    lcm->set_trailing(base == "lcm_trailing");
    return lcm;
  }
  const int order = (base == "dpm3" || base == "dpm3_sde") ? 3 : 2;
  const bool sde = (base == "dpm_sde" || base == "dpm3_sde");
  return std::make_unique<DPMSolverMultistepScheduler>(
      1000, 0.00085f, 0.012f, "scaled_linear", order, "epsilon",
      timestep_spacing, use_karras, sde ? "sde-dpmsolver++" : "dpmsolver++");
}

inline std::unique_ptr<Scheduler> createScheduler(
    const std::string &scheduler_type, const char *timestep_spacing) {
  auto ends = [&](const std::string &suffix) {
    return scheduler_type.size() > suffix.size() &&
           scheduler_type.compare(scheduler_type.size() - suffix.size(),
                                  suffix.size(), suffix) == 0;
  };
  std::string base = scheduler_type;
  bool karras = false, exponential = false;
  if (ends("_karras")) {
    karras = true;
    base = scheduler_type.substr(0, scheduler_type.size() - 7);
  } else if (ends("_exponential")) {
    exponential = true;
    base = scheduler_type.substr(0, scheduler_type.size() - 12);
  }
  auto s = createSchedulerBase(base, karras, timestep_spacing);
  if (exponential) s->set_exponential_sigmas(true);
  return s;
}

// Base class for the three model formats (sd15cpu / sd15npu / sdxl). The
// whole generation algorithm lives in generate(); subclasses only provide the
// per-stage model execution (CLIP, VAE encode/decode, UNet step), lifecycle
// (persistent vs per-request vs lowram loading) and a few capability flags.
class Pipeline {
 public:
  Pipeline(TextEncoder &text_encoder, std::string model_dir, bool sdxl,
           bool use_v_pred)
      : text_encoder_(text_encoder),
        model_dir_(std::move(model_dir)),
        sdxl_(sdxl),
        use_v_pred_(use_v_pred) {}
  virtual ~Pipeline() = default;
  Pipeline(const Pipeline &) = delete;
  Pipeline &operator=(const Pipeline &) = delete;

  // Loads whatever the format keeps resident. Returns false on failure.
  virtual bool initialize() = 0;
  virtual bool supportsImg2Img() const = 0;
  virtual bool supportsReferenceEditing() const { return false; }
  // nightmare: whether /generate takes a depth picture (dit_control_rgb).
  virtual bool supportsDepthControl() const { return false; }
  // nightmare (062): whether that picture is one of a body, and scene_strength may be asked for.
  virtual bool supportsScene() const { return false; }
  // nightmare: ends the picture being drawn after the step that runs now and keeps it (PipelineDit). Called without the
  // generation mutex, which the drawing holds.
  virtual bool finishNow() { return false; }
  bool isSdxl() const { return sdxl_; }
  // Anima runs the same fixed-1024 graphs as SDXL but isn't an SDXL pipeline;
  // the request parser uses this to force the 1024 canvas.
  virtual bool isAnima() const { return false; }
  // ControlNet pipeline: fixed 512 canvas, requires a control_image, no
  // img2img/mask/ultrafix. The request parser keys its validation on this.
  virtual bool isControlNet() const { return false; }
  // True SD1.5-inpainting checkpoint (9-channel UNet). Requires both an image
  // and a mask: they are fed to the model as extra input channels, not merely
  // blended around it. Note the request's denoise_strength still applies --
  // send 1.0 for a full repaint of the masked region.
  virtual bool isInpaintModel() const { return false; }
  // Ultrafix needs the VAE encoder (img2img) plus fixed-size graphs that can
  // be run as tiles; the MNN (CPU) format has neither constraint nor need.
  virtual bool supportsUltrafix() const {
    return vaeTilingSupported() && supportsImg2Img();
  }

  void setSafetyChecker(MNN::Interpreter *interpreter, MNN::Session *session,
                        float threshold) {
    safety_interpreter_ = interpreter;
    safety_session_ = session;
    nsfw_threshold_ = threshold;
  }

  // Mutates `req` only to release the decoded image buffer once it is no
  // longer needed (a ~190 MB allocation at ultrafix sizes).
  //
  // Virtual for PipelineDit, whose engine owns the whole txt2img round trip
  // and so replaces this instead of filling in the stage hooks below.
  virtual GenerationResult generate(GenerationRequest &req,
                                    const ProgressCallback &progress_callback);

  // --- op surface (Nightmare) --------------------------------------------
  // A node graph needs the stage hooks individually, not just generate().
  // They already exist below; they are merely protected/private, so this is a
  // visibility shim and NOTHING else -- no logic, no reordering, no behaviour
  // change to generate(), which keeps calling the same methods it always did.
  //
  // ⚠ Keep it that way. The moment an op here does something generate() does
  // not, the graph and the monolithic path can disagree about what a "step"
  // means, and that difference will surface as an image that is subtly wrong
  // rather than as an error.
  //
  // ⚠ These do NOT take the generation mutex. main.cpp owns serialisation for
  // both /generate and the op endpoints, because the pipelines share MNN
  // sessions and the global IO dimensions.
  Conditioning opEncodeText(const GenerationRequest &req) {
    return encodePrompts(req);
  }

  /**
   * ⭐ The fused sampler (§3): CLIP, scheduler, the whole denoising loop, and
   * then STOP, returning the VAE-ready latent.
   *
   * ⚠ It calls generate() rather than reimplementing the loop, and that is the
   * point. A second copy of the sampler would drift from the one /generate uses
   * and the two would disagree about what a "step" means -- which shows up as
   * an image that is subtly wrong, never as an error. §3 also decided NOT to
   * expose unet_step in v1 for the same reason: per-step control would force
   * scheduler state out of C++ and into JS.
   *
   * ⚠ Takes `req` by non-const reference because generate() does; it releases
   * the decoded image buffer through it.
   */
  GenerationResult opSample(GenerationRequest &req,
                            const ProgressCallback &progress_callback) {
    req.return_latent = true;
    return generate(req, progress_callback);
  }
  // Latent -> RGB bytes, guarded.
  //
  // ⚠⚠ The guard is the point, and it lives HERE rather than in the caller.
  // vaeDecode() writes into graph tensors sized by the CURRENT global IO
  // dimensions; hand it a latent of the wrong size and it walks off the end and
  // the server dies with SIGSEGV/SEGV_ACCERR. Upstream hit exactly this at
  // 768x512 (../docs/ARCHITECTURE.md §3). An HTTP endpoint takes its sizes from
  // a request body, so "the caller will get it right" is not a safety argument.
  //
  // Returns tightly packed RGB8, height * width * 3, ready for encodePNG.
  std::vector<uint8_t> opVaeDecodeToRgb(const GenerationRequest &req,
                                        const std::vector<float> &latents) {
    const size_t want = (size_t)latentChannels() * (size_t)(req.width / 8) *
                        (size_t)(req.height / 8);
    if (latents.size() != want) {
      throw std::invalid_argument(
          "latent size " + std::to_string(latents.size()) + " != expected " +
          std::to_string(want) + " (" + std::to_string(latentChannels()) +
          " x " + std::to_string(req.height / 8) + " x " +
          std::to_string(req.width / 8) + ") for " +
          std::to_string(req.width) + "x" + std::to_string(req.height));
    }
    // ⚠⚠ The same globals hazard opVaeEncodeFromRgb documents at length:
    // vaeDecode() sizes its memcpys from the Config.hpp globals, and this
    // endpoint bypasses parseGenerationRequest too. The guard above checks the
    // LATENT's length against `req`, which is what makes a mismatch look
    // handled -- it is not, because the graph IO is sized from somewhere else
    // entirely.
    ScopedSizeOverride io(req.width, req.height, req.width / 8, req.height / 8);
    // ⚠⚠ nightmare (032): the decode is a render's LAST stage, so release what
    // generate() releases on exit (its transient_guard). Under lowram the decoder
    // (~1 GB with its spill-fill) otherwise stayed mapped between renders: Local
    // Dream, which calls /generate, idles with nothing loaded; we idled with the
    // decoder and the next render's text encoder loaded beside it (a 12 GB 8 Gen 3
    // rebooted on every second render back to back, 2026-10-15). No-op without lowram.
    ScopeExit transient_guard{[this]() { releaseTransientModels(); }};

    // ⚠⚠⚠ **decodeToPixels(), NEVER vaeDecode() directly** -- the exact mirror
    // of the rule opVaeEncodeFromRgb already follows, and this op broke it.
    //
    // The VAE graph is compiled at vaeTilePixelSize() square (512 for SD 1.5,
    // 1024 for SDXL). decodeToPixels() branches on useTiledVae(): at or below
    // that size it decodes in one pass, and ABOVE it slices the latent into
    // tiles, decodes each under its own ScopedSizeOverride and blends them.
    // Calling vaeDecode() directly skips the slicing and hands a fixed-512
    // graph a full-size buffer.
    //
    // ⚠⚠ **At 512x512 the two paths are identical**, which is why this shipped
    // and why nothing caught it: v1 was pinned to 512 (docs/ARCHITECTURE.md
    // section 5.2), the op tests all ran there, and the bug was invisible until
    // resolution patches made another size reachable. Measured on device
    // 2026-09-11: a ZERO latent -- which must decode to one flat field --
    // came back at 768x512 as a 3x3 grid of mismatched tiles with visible
    // seams, while the same zero latent at 512x512 on the same process was
    // correctly uniform.
    //
    // ⇒ Anything that decodes a latent goes through decodeToPixels(). The
    // encoder's own comment says the same thing about vaeEncode(); the two
    // halves are now consistent.
    std::vector<int> lat_shape = {1, latentChannels(), req.height / 8,
                                  req.width / 8};
    std::vector<float> lat_vec(latents.begin(), latents.end());
    xt::xarray<float> lat = xt::adapt(lat_vec, lat_shape);
    xt::xarray<float> px = decodeToPixels(req, lat, /*verbose=*/false);
    return pixelsToBytes(px);
  }
  /**
   * ⭐ RGB bytes -> a latent, for img2img and for anything that wants to put a
   * picture back into a graph.
   *
   * ⚠⚠ Routes through encodePixelsToLatentStats(), NEVER vaeEncode()
   * directly. vaeEncode copies 3 * width * height floats into a graph input
   * tensor fixed at vaeTilePixelSize() square, so a direct call at any
   * non-512 size overruns it and the server dies with SIGSEGV -- upstream hit
   * exactly that at 768x512 (../docs/ARCHITECTURE.md section 3). The safe path
   * tiles instead.
   *
   * ⚠⚠ Returns the SAME latent space opSample() does: VAE space, ready for
   * opVaeDecodeToRgb. encodeImageToLatent's caller applies vaeToLatents()
   * afterwards to reach model space for the sampler; a handle that sometimes
   * meant one space and sometimes the other would decode to plausible garbage
   * with nothing to indicate which it was.
   *
   * ⚠ Seeds the RNG from req.seed. The latent is mean + std * noise, so
   * without a seed the same image would encode differently every call -- and a
   * content-addressed handle over a non-deterministic op is a cache that never
   * hits and a check that can never be reproduced.
   */
  std::vector<float> opVaeEncodeFromRgb(GenerationRequest &req,
                                        const std::vector<uint8_t> &rgb) {
    const size_t want = (size_t)3 * req.width * req.height;
    if (rgb.size() != want)
      throw std::invalid_argument(
          "image is " + std::to_string(rgb.size()) + " bytes, expected " +
          std::to_string(want) + " for " + std::to_string(req.width) + "x" +
          std::to_string(req.height) + " RGB");

    // ⚠⚠⚠ **The QNN graph helpers size their IO from the Config.hpp GLOBALS,
    // and NOTHING on this endpoint's path sets them.** Only the generate/sample
    // path assigns them ("The QNN graph helpers size their IO from these
    // globals", below); `/vae_encode` deliberately bypasses
    // parseGenerationRequest, and so inherits whatever the last request left --
    // on a freshly launched backend, the defaults: 512x512 pixels, 64x64 latent.
    //
    // At 1024 that made executeVaeEncoderGraphs* copy 3*512*512 floats into a
    // 3*1024*1024 input tensor (three quarters of it left as whatever the heap
    // held) and fill 4*64*64 of the mean/std buffers -- which
    // encodePixelsToLatentStats had also SIZED at 64x64. The `xt::adapt` below
    // then reads them at 1x4x128x128 and runs 49,152 floats off the end of each.
    //
    // ⇒ The latent that came back was heap garbage shaped like a latent. It
    // decoded to a washed-out ghost of the picture, it raised nothing, and
    // because a process's heap layout is stable it was REPRODUCIBLE -- which is
    // what made it look like a caching bug for two days.
    //
    // ⚠ Measured on device 2026-09-10, same image and seed throughout: the
    // first /vae_encode after a launch returns latent_sha c69a9011, and every
    // one after a single /sample returns 24bd8769 -- which round-trips the photo
    // exactly. One /sample in between is the entire difference, because that is
    // the only thing that assigns the globals.
    //
    // ⚠ The user-visible bug was an inpaint/img2img render whose UNMASKED area
    // -- the `vae_encode` latent, carried through `latent_blend` -- came out
    // grey and smeared while the sampled area was clean, on the first Run of a
    // session and after every model switch (which relaunches the process).
    // "Touch the crop and it is fixed" worked because by then a sample HAD run,
    // so the re-encode the changed crop forced was a correct one.
    ScopedSizeOverride io(req.width, req.height, req.width / 8, req.height / 8);
    // nightmare (041): 032's rule on the encode side too. Under lowram the ~575 MB encoder
    // otherwise stayed mapped after a /vae_encode, and the next ControlNet or upscale loaded
    // beside it. No-op without lowram.
    ScopeExit transient_guard{[this]() { releaseTransientModels(); }};

    // NHWC bytes -> NCHW floats in [-1, 1]. ⚠ The same normalisation
    // RequestParser applies to an img2img image (x / 127.5 - 1); a different
    // range here would encode to a latent that decodes to a washed-out or
    // clipped picture rather than to an error.
    std::vector<int> shape_nchw = {1, 3, req.height, req.width};
    xt::xarray<float> nchw = xt::zeros<float>(shape_nchw);
    for (int c = 0; c < 3; ++c)
      for (int y = 0; y < req.height; ++y)
        for (int x = 0; x < req.width; ++x)
          nchw(0, c, y, x) =
              (float)rgb[((size_t)y * req.width + x) * 3 + c] / 127.5f - 1.0f;

    xt::random::seed(req.seed);
    std::vector<float> mean, std_dev;
    encodePixelsToLatentStats(req, nchw, mean, std_dev);

    std::vector<int> lat_shape = {1, latentChannels(), req.height / 8,
                                  req.width / 8};
    auto m = xt::adapt(mean, lat_shape);
    auto sd = xt::adapt(std_dev, lat_shape);
    xt::xarray<float> noise = xt::random::randn<float>(lat_shape);
    xt::xarray<float> lat = xt::eval(m + sd * noise);
    return std::vector<float>(lat.begin(), lat.end());
  }

  int opTextSeqLen() const { return textSeqLen(); }
  int opTextHiddenDim() const { return textHiddenDim(); }
  int opLatentChannels() const { return latentChannels(); }

 protected:
  // --- stage hooks -------------------------------------------------------
  // Runs CLIP for the sides that missed the prompt cache, writing into the
  // matching halves of `cond`.
  virtual void encodeText(const ProcessedPromptPair &prompts,
                          bool need_negative, bool need_positive,
                          Conditioning &cond) = 0;
  // Single VAE-encoder pass at the current global IO dimensions.
  virtual void vaeEncode(const GenerationRequest &req, const float *image,
                         float *mean, float *std_dev) = 0;
  // Single VAE-decoder pass at the current global IO dimensions.
  virtual void vaeDecode(const GenerationRequest &req, const float *latents,
                         float *pixels) = 0;
  // Encode arbitrary NCHW pixels to latent (mean, std), tiling when the input
  // is larger than the fixed VAE encoder graph.
  //
  // ⚠ Anything encoding a full-resolution image MUST come through here rather
  // than calling vaeEncode() directly. vaeEncode copies
  // `3 * output_width * output_height` elements into a graph input tensor that
  // is fixed at vaeTilePixelSize() square (QnnModel.hpp `elementCount`), so at
  // any non-512 resolution a direct call overruns that tensor and the server
  // dies with SIGSEGV/SEGV_ACCERR. That is exactly what inpaint did at 768x512:
  // 3 * 768 * 512 = 1,179,648 elements into a 3 * 512 * 512 = 786,432 buffer.
  void encodePixelsToLatentStats(const GenerationRequest &req,
                                 const xt::xarray<float> &pixels_nchw,
                                 std::vector<float> &out_mean,
                                 std::vector<float> &out_std);

  // Called before / after the denoising loop (load per-request UNet, lowram).
  virtual void beginDenoise(const GenerationRequest &req) {}
  virtual void endDenoise() {}
  // One UNet evaluation over the [negative, positive] batch. When
  // skip_uncond is true only the positive half of out_batch2 is written.
  // `timestep` is float to carry rectified-flow sigmas (Anima); the integer
  // DDPM formats round it back to an int internally.
  virtual void runUnetStep(const GenerationRequest &req,
                           const float *latents_batch2, float timestep,
                           bool skip_uncond, Conditioning &cond,
                           float *out_batch2) = 0;

  // --- capabilities ------------------------------------------------------
  // With cfg = 1.0, noise_pred = uncond + 1*(txt - uncond) = txt, so the
  // unconditional pass is redundant. Backends that evaluate the two batch
  // halves separately (QNN) can skip it to halve UNet time; MNN runs both
  // in a single graph call so the optimization does not apply there.
  virtual bool canSkipUncond() const = 0;

  // nightmare (065): what the loaded UNet can hold (StartNoise.hpp). Known: `r` is it. Measure: its tensors do not say.
  enum class NoiseRange { None, Known, Measure };
  virtual NoiseRange noiseRange(start_noise::Range &) { return NoiseRange::None; }

  // The start noise, brought into that range. Called with the UNet loaded. `scale`: the noise is already multiplied by it.
  void limitStartNoise(const GenerationRequest &req, Conditioning &cond, xt::xarray<float> &noise, float scale) {
    if (!start_noise::keepsNoise(req.scheduler_type)) return;
    start_noise::Range r;
    switch (noiseRange(r)) {
      case NoiseRange::None: return;
      case NoiseRange::Known: break;
      case NoiseRange::Measure:
        if (start_noise::largest(noise) <= start_noise::kMeasureFrom * scale) return;
        // Once for each model and process: it holds for a UNet that is unloaded and loaded again.
        if (!measured_range_) measured_range_ = measureNoiseRange(req, cond);
        r.meet(measured_range_->lo, measured_range_->hi);
        break;
    }
    const size_t n = start_noise::limit(noise, r, scale);
    if (n) std::cout << "Start noise: " << n << " value(s) beyond the UNet's range " << r.lo << " to " << r.hi << " brought to its end\n";
  }

  start_noise::Range measureNoiseRange(const GenerationRequest &req, Conditioning &cond) {
    const auto t0 = std::chrono::high_resolution_clock::now();
    const start_noise::Probe p = start_noise::probe(latentChannels(), sample_height, sample_width);
    const size_t one = p.sample.size();
    std::vector<float> in(2 * one), out(2 * one);
    std::copy(p.sample.begin(), p.sample.end(), in.begin());
    std::copy(p.sample.begin(), p.sample.end(), in.begin() + one);
    // At the first training step the model's answer is the noise it was given, whatever the prompt.
    // ⚠ A run that fails sets no limit and is not tried again; the render's own steps then say what is wrong.
    start_noise::Range r;
    try {
      runUnetStep(req, in.data(), 999.0f, canSkipUncond(), cond, out.data());
      r = start_noise::measured(p, out.data() + one);
    } catch (const std::exception &e) {
      std::cout << "Start noise: the measuring run failed: " << e.what() << "\n";
    }
    std::cout << "Start noise: the UNet's range measured in " << elapsedMs(t0) << "ms: " << r.lo << " to " << r.hi
              << (r.limited() ? "" : ", no clear end, so no limit") << "\n";
    return r;
  }
  std::optional<start_noise::Range> measured_range_;
  virtual bool previewSupported() const = 0;
  // Tiled VAE encode/decode for outputs above the fixed graph size (QNN
  // formats only: MNN handles large resolutions natively).
  virtual bool vaeTilingSupported() const { return false; }
  // Fixed VAE graph edge in pixel space (512 for SD1.5 NPU, 1024 for SDXL).
  virtual int vaeTilePixelSize() const { return 512; }
  // Catch-all invoked when generate() exits (normal return or exception);
  // lowram pipelines release any stage model still loaded.
  virtual void releaseTransientModels() {}

  float vaeScale() const { return sdxl_ ? 0.13025f : 0.18215f; }

  // --- text-conditioning generalization hooks ----------------------------
  // Context sequence length fed to the UNet: CLIP = 77, Anima (T5/Qwen) = 512.
  virtual int textSeqLen() const { return 77; }
  // nightmare (048): a pipeline whose context length follows the PROMPT (SDXL
  // MNN, chunks of 77 as upstream's MNN UNet takes them) picks it here, before
  // encodePrompts sizes anything from textSeqLen().
  virtual void chooseSeqLen(const GenerationRequest &) {}
  // ...and a conditioning handed in by the graph (/sample with an
  // /encode_text handle) keeps the length it was encoded at, when the pipeline
  // can serve it. The default is the fixed-length rule this replaced.
  virtual bool acceptSeqLen(int seq) { return seq == textSeqLen(); }
  // encoder_hidden_states feature dim: SD = 768, SDXL = 768+1280, Anima = 1024.
  virtual int textHiddenDim() const {
    return sdxl_ ? text_embedding_size + text_embedding_size_2
                 : text_embedding_size;
  }
  // Pooled embedding dim (0 when the format has no pooled output).
  virtual int textPooledDim() const {
    return sdxl_ ? text_embedding_size_2 : 0;
  }
  // Whether on-disk prompt caching applies. The cache file records its own
  // seq_len/mode, so any format can opt in (SD/SDXL = 77-token CLIP, Anima =
  // 512-token context); only formats whose CLIP output isn't reproducible from
  // the prompt text alone would override this to false.
  virtual bool promptCacheSupported() const { return true; }

  // --- latent-space generalization hooks ---------------------------------
  // Latent channel count: SD1.5 / SDXL = 4, Anima (Wan-VAE DiT) = 16.
  virtual int latentChannels() const { return 4; }
  // Scheduler factory. Default builds a DDPM-family scheduler from the
  // request; rectified-flow formats (Anima) override this to return a
  // FlowMatchScheduler.
  virtual std::unique_ptr<Scheduler> makeScheduler(
      const GenerationRequest &req, const char *timestep_spacing) {
    return createScheduler(req.scheduler_type, timestep_spacing);
  }
  // Map a model-space latent to the VAE's input space (used before decode and
  // for previews). SD applies a single reciprocal scale; Anima de-normalizes
  // per channel (latent * std + mean).
  virtual void latentsToVae(xt::xarray<float> &latents) const {
    latents = xt::eval((1.0f / vaeScale()) * latents);
  }
  // Inverse of latentsToVae: VAE-encoder output -> model latent space
  // (img2img). SD scales; Anima normalizes per channel ((latent - mean)/std).
  virtual void vaeToLatents(xt::xarray<float> &latents) const {
    latents = xt::eval(vaeScale() * latents);
  }

  // mask plane (latent grid, 1 = repaint) + VAE latent of the image with the
  // masked region blanked -- the inpainting conditioning. Shared by the
  // 9-channel PipelineSd15Inpaint (it concatenates them into the UNet input),
  // the SD 1.5 Swap v3 template (its `mask` / `masked_latent` inputs, patch
  // 017) and the SDXL Swap template's inpaint branch (patch 020) -- which is
  // why it lives HERE: vaeToLatents scales by the family's own factor
  // (0.18215 / 0.13025) and the latent grid is sample_width x sample_height.
  // Mirrors StableDiffusionInpaintPipeline's construction so
  // the runtime input distribution matches what the graph was calibrated on.
  void prepareInpaintConditioning(const GenerationRequest &req) {
    const size_t plane = (size_t)sample_width * sample_height;
    const size_t px = (size_t)req.width * req.height;

    // ⭐⭐ NO MASK = REPAINT THE WHOLE FRAME (nightmare-mobile, 2026-09-19).
    // This used to throw, which made a 9-channel checkpoint an inpaint-only
    // model. With the mask all ones, `image * (mask < 0.5)` is zero
    // everywhere, so the masked-image latent is the encode of a mid-grey
    // frame -- exactly what diffusers' StableDiffusionInpaintPipeline feeds
    // for a full mask -- and the same graph serves txt2img (no image at all)
    // and img2img (the image arrives as the starting latent, not here).
    std::vector<float> masked_image(3 * px, 0.0f);
    if (!req.has_mask) {
      mask_lat_.assign(plane, 1.0f);
    } else {
      if (!req.img2img || req.img_data.empty())
        throw std::invalid_argument("inpainting requires an input image");
      if (req.mask_data.size() < plane)
        throw std::invalid_argument("mask_data too small for latent grid");

      // --- mask channel ----------------------------------------------------
      // RequestParser already decoded the mask straight to the latent grid
      // and replicated it across all 4 channels; we need exactly one plane.
      mask_lat_.assign(req.mask_data.begin(), req.mask_data.begin() + plane);

      // --- masked-image latent --------------------------------------------
      // img_data is NCHW in [-1, 1] (RequestParser: pixel/127.5 - 1), which
      // is the same convention diffusers uses, so `image * (mask < 0.5)` maps
      // directly: the masked region becomes 0, i.e. mid-grey.
      if (req.img_data.size() < 3 * px || req.mask_data_full.size() < px)
        throw std::invalid_argument("image/mask buffers too small");

      for (int c = 0; c < 3; ++c) {
        const float *src = req.img_data.data() + (size_t)c * px;
        float *dst = masked_image.data() + (size_t)c * px;
        // mask_data_full is [1,3,H,W] with the same value in every channel;
        // channel 0 is representative.
        const float *m = req.mask_data_full.data();
        for (size_t i = 0; i < px; ++i) dst[i] = (m[i] < 0.5f) ? src[i] : 0.0f;
      }
    }

    // ⚠ Not vaeEncode() directly. The VAE encoder graph is fixed at 512x512,
    // but vaeEncode copies `3 * output_width * output_height` elements into its
    // input tensor -- so at 768x512 it wrote 1,179,648 elements into a 786,432
    // buffer and the server died with SIGSEGV/SEGV_ACCERR before the first
    // step. 512x512 survived only because there the two are equal.
    //
    // encodePixelsToLatentStats() tiles when the input exceeds the graph, which
    // is what the ordinary img2img path has always done; inpaint conditioning
    // was the one caller that bypassed it. Found by the first non-square
    // inpaint ever run (AbsoluteReality 768x512, 2026-08-12).
    xt::xarray<float> masked_nchw =
        xt::adapt(masked_image, std::vector<int>{1, 3, req.height, req.width});
    std::vector<float> enc_mean, enc_std;
    encodePixelsToLatentStats(req, masked_nchw, enc_mean, enc_std);

    // Take the distribution mean rather than sampling it. The masked-image
    // latent is pure conditioning -- it is not the tensor being denoised -- so
    // the sampling noise would only add variance to the signal telling the
    // model what the surroundings look like.
    xt::xarray<float> lat =
        xt::adapt(enc_mean, {1, 4, sample_height, sample_width});
    vaeToLatents(lat);  // model-space scaling, as diffusers does
    masked_lat_.assign(lat.begin(), lat.end());

    std::cout << "Inpaint conditioning ready: mask coverage "
              << (int)(100.0f *
                       (std::accumulate(mask_lat_.begin(), mask_lat_.end(),
                                        0.0f) /
                        (float)plane))
              << "%" << std::endl;
  }

  std::vector<float> mask_lat_;    // [1,1,h,w], 1 = repaint
  std::vector<float> masked_lat_;  // [1,4,h,w], model-space

  TextEncoder &text_encoder_;
  const std::string model_dir_;
  const bool sdxl_;
  const bool use_v_pred_;

  MNN::Interpreter *safety_interpreter_ = nullptr;
  MNN::Session *safety_session_ = nullptr;
  float nsfw_threshold_ = 0.5f;

 private:
  Conditioning encodePrompts(const GenerationRequest &req);
  xt::xarray<float> encodeImageToLatent(
      const GenerationRequest &req, const xt::xarray<float> &original_image);
  xt::xarray<float> decodeToPixels(const GenerationRequest &req,
                                   const xt::xarray<float> &latents,
                                   bool verbose);
  xt::xarray<float> runUnetTiled(const GenerationRequest &req,
                                 const xt::xarray<float> &latents_scaled,
                                 int timestep, bool skip_uncond,
                                 Conditioning &cond);
  xt::xarray<float> ultrafixInvertNoise(const GenerationRequest &req,
                                        const xt::xarray<float> &z0,
                                        const xt::xarray<float> &timesteps,
                                        int start_step, Conditioning &cond,
                                        const std::function<void()> &on_hop);

  bool useTiledVae(const GenerationRequest &req) const {
    return vaeTilingSupported() &&
           (req.width > vaeTilePixelSize() || req.height > vaeTilePixelSize());
  }
  std::string renderPreview(const GenerationRequest &req,
                            const xt::xarray<float> &latents);

  // All VAE decoders (SD/SDXL and Anima) emit pixels in [-1,1], so map them
  // back with (x+1)/2 then *255.
  static std::vector<uint8_t> pixelsToBytes(const xt::xarray<float> &pixels) {
    // (1, C, H, W) to H x W x C
    const size_t C = pixels.shape(1), H = pixels.shape(2), W = pixels.shape(3);
    std::vector<uint8_t> bytes;
    bytes.reserve(C * H * W);
    for (size_t y = 0; y < H; ++y)
      for (size_t x = 0; x < W; ++x)
        for (size_t c = 0; c < C; ++c)
          bytes.push_back(byteFromSigned(pixels(0, c, y, x)));
    return bytes;
  }

  // Crops the centered crop_w x crop_h region out of a w x h RGB byte image.
  static void cropCenter(std::vector<uint8_t> &data, int w, int h, int crop_w,
                         int crop_h) {
    int px0 = (w - crop_w) / 2;
    int py0 = (h - crop_h) / 2;
    std::vector<uint8_t> cropped((size_t)3 * crop_w * crop_h);
    for (int y = 0; y < crop_h; ++y) {
      const uint8_t *src_row = data.data() + ((size_t)(py0 + y) * w + px0) * 3;
      uint8_t *dst_row = cropped.data() + (size_t)y * crop_w * 3;
      std::memcpy(dst_row, src_row, (size_t)crop_w * 3);
    }
    data = std::move(cropped);
  }

  static bool needsAspectCrop(const GenerationRequest &req) {
    return req.aspect_pad_inpaint && req.target_crop_width > 0 &&
           req.target_crop_height > 0 &&
           (req.target_crop_width != req.width ||
            req.target_crop_height != req.height);
  }

  static int64_t elapsedMs(
      const std::chrono::high_resolution_clock::time_point &start) {
    return std::chrono::duration_cast<std::chrono::milliseconds>(
               std::chrono::high_resolution_clock::now() - start)
        .count();
  }
};

inline Conditioning Pipeline::encodePrompts(const GenerationRequest &req) {
  const int batch_size = 2;
  Conditioning cond;
  chooseSeqLen(req);
  cond.hidden_dim = textHiddenDim();
  cond.pooled_dim = textPooledDim();
  cond.seq_len = textSeqLen();
  cond.hidden.assign((size_t)batch_size * cond.seq_len * cond.hidden_dim, 0.0f);
  if (sdxl_) {
    cond.pooled.assign((size_t)batch_size * cond.pooled_dim, 0.0f);
    cond.time_ids.assign((size_t)batch_size * 6, 0.0f);
    for (int b = 0; b < batch_size; b++) {
      cond.time_ids[b * 6 + 0] = (float)req.height;  // original_size h
      cond.time_ids[b * 6 + 1] = (float)req.width;   // original_size w
      cond.time_ids[b * 6 + 2] = 0.0f;               // crop_top
      cond.time_ids[b * 6 + 3] = 0.0f;               // crop_left
      cond.time_ids[b * 6 + 4] = (float)req.height;  // target_size h
      cond.time_ids[b * 6 + 5] = (float)req.width;   // target_size w
    }
  }

  // Persistent per-prompt CLIP cache. Positive and negative are looked up
  // independently -- a one-sided hit still saves half the CLIP work. A side
  // whose prompt resolves any TI embedding token is excluded from disk
  // caching: the CLIP output then depends on currently-loaded embedding
  // data we don't want frozen into a stable file.
  std::string cache_dir =
      promptCacheSupported() ? ensureCacheDir(model_dir_) : std::string();
  bool neg_cache_eligible =
      !cache_dir.empty() &&
      !text_encoder_.promptHasEmbedding(req.negative_prompt);
  bool pos_cache_eligible =
      !cache_dir.empty() && !text_encoder_.promptHasEmbedding(req.prompt);

  const uint32_t cache_mode =
      isAnima() ? prompt_cache::kModeAnima
                : (sdxl_ ? prompt_cache::kModeSdxl : prompt_cache::kModeSd15);

  bool neg_hit =
      neg_cache_eligible &&
      prompt_cache::load(cache_dir, req.negative_prompt, cache_mode,
                         cond.seq_len, cond.hidden_dim, cond.pooled_dim,
                         cond.negHidden(), cond.negPooled());
  bool pos_hit =
      pos_cache_eligible &&
      prompt_cache::load(cache_dir, req.prompt, cache_mode, cond.seq_len,
                         cond.hidden_dim, cond.pooled_dim, cond.posHidden(),
                         cond.posPooled());

  if (neg_hit) QNN_INFO("Prompt cache hit (negative)");
  if (pos_hit) QNN_INFO("Prompt cache hit (positive)");

  if (neg_hit && pos_hit) {
    QNN_INFO("CLIP cache hit (both sides), skipping CLIP inference");
    return cond;
  }

  ProcessedPromptPair processed = text_encoder_.processPromptPair(
      req.prompt, req.negative_prompt, cond.seq_len);

  auto parsed_input_text = text_encoder_.decode(processed.ids);
  QNN_INFO("Parsed Input Text: %s", parsed_input_text.c_str());

  encodeText(processed, !neg_hit, !pos_hit, cond);

  // Persist freshly-computed CLIP outputs (per side). Sides that used a
  // TI embedding stay out of disk cache.
  if (!neg_hit && neg_cache_eligible) {
    prompt_cache::save(cache_dir, req.negative_prompt, cache_mode, cond.seq_len,
                       cond.hidden_dim, cond.pooled_dim, cond.negHidden(),
                       cond.negPooled());
  }
  if (!pos_hit && pos_cache_eligible) {
    prompt_cache::save(cache_dir, req.prompt, cache_mode, cond.seq_len,
                       cond.hidden_dim, cond.pooled_dim, cond.posHidden(),
                       cond.posPooled());
  }
  return cond;
}

inline void Pipeline::encodePixelsToLatentStats(
    const GenerationRequest &req, const xt::xarray<float> &pixels_nchw,
    std::vector<float> &out_mean, std::vector<float> &out_std) {
  const int latent_ch = latentChannels();
  const size_t plane = (size_t)sample_width * sample_height;
  out_mean.assign(latent_ch * plane, 0.0f);
  out_std.assign(latent_ch * plane, 0.0f);

  if (!useTiledVae(req)) {
    // Fits the graph: one pass at the current global IO dimensions.
    vaeEncode(req, pixels_nchw.data(), out_mean.data(), out_std.data());
    return;
  }

  std::cout << "Using VAE encoder tiling for " << req.width << "x" << req.height
            << " input (latent stats)..." << std::endl;

  const int tile_px = vaeTilePixelSize();
  const int tile_lat = tile_px / 8;

  auto [img_positions, latent_positions, img_overlap_x, img_overlap_y,
        latent_overlap_x, latent_overlap_y] =
      calculate_vae_tile_positions(req.width, req.height, tile_px);

  std::vector<std::pair<xt::xarray<float>, xt::xarray<float>>> tiles;
  tiles.reserve(img_positions.size());

  {
    // The encoder graph's IO size is read from the Config.hpp globals, so they
    // must read as one tile for the duration of the tile passes. This is the
    // step the direct vaeEncode() call was missing.
    ScopedSizeOverride tile_io(tile_px, tile_px, tile_lat, tile_lat);

    for (size_t i = 0; i < img_positions.size(); ++i) {
      auto pos = img_positions[i];
      xt::xarray<float> img_tile =
          xt::view(pixels_nchw, 0, xt::all(),
                   xt::range(pos.second, pos.second + tile_px),
                   xt::range(pos.first, pos.first + tile_px));

      std::vector<float> tile_vec(img_tile.begin(), img_tile.end());
      // 4, not latentChannels(): blend_vae_encoder_tile_stats accumulates a
      // fixed 4-channel plane, and the tiled path is QNN-4-channel only
      // (Anima is 16-channel but never tiles). Matches the img2img tiled path.
      std::vector<float> tile_mean(1 * 4 * tile_lat * tile_lat);
      std::vector<float> tile_std(1 * 4 * tile_lat * tile_lat);

      vaeEncode(req, tile_vec.data(), tile_mean.data(), tile_std.data());

      std::vector<int> tile_shape = {1, 4, tile_lat, tile_lat};
      tiles.push_back(
          {xt::adapt(tile_mean, tile_shape), xt::adapt(tile_std, tile_shape)});
    }
  }

  auto [mean, std_dev] = blend_vae_encoder_tile_stats(
      tiles, latent_positions, sample_height, sample_width, tile_lat,
      latent_overlap_x, latent_overlap_y);

  out_mean.assign(mean.begin(), mean.end());
  out_std.assign(std_dev.begin(), std_dev.end());

  std::cout << "VAE encoder tiling completed: " << tiles.size()
            << " tiles blended into latent stats" << std::endl;
}

inline xt::xarray<float> Pipeline::encodeImageToLatent(
    const GenerationRequest &req, const xt::xarray<float> &original_image) {
  // Latent channel count varies by format (SD/SDXL = 4, Anima = 16); the tiled
  // path below is QNN-4-channel only (Anima never tiles), so it keeps the 4.
  const int latent_ch = latentChannels();
  std::vector<int> shape = {1, latent_ch, sample_height, sample_width};

  if (!useTiledVae(req)) {
    std::vector<float> vae_enc_mean(1 * latent_ch * sample_width *
                                    sample_height);
    std::vector<float> vae_enc_std(1 * latent_ch * sample_width *
                                   sample_height);

    // For SDXL aspect-ratio padded inpaint with a synthetic base (txt2img
    // path) the VAE encoder input is a deterministic white-on-black canvas
    // keyed by target_crop size, so the (mean, std) latent stats are
    // reproducible. Cache them to disk so we pay the encoder cost only once
    // per (model, target size). User-supplied images (img2img / inpaint) are
    // content-dependent and skip the cache.
    std::string black_latent_cache_path;
    bool loaded_from_cache = false;
    if (req.aspect_pad_inpaint && req.aspect_pad_synthetic_base &&
        !model_dir_.empty()) {
      auto cache_dir = ensureCacheDir(model_dir_);
      if (!cache_dir.empty()) {
        black_latent_cache_path = cache_dir + "/aspect_latent_" +
                                  std::to_string(req.target_crop_width) + "x" +
                                  std::to_string(req.target_crop_height) +
                                  ".bin";
      }
      std::ifstream ifs(black_latent_cache_path, std::ios::binary);
      if (ifs) {
        ifs.seekg(0, std::ios::end);
        std::streamsize sz = ifs.tellg();
        size_t expected =
            (vae_enc_mean.size() + vae_enc_std.size()) * sizeof(float);
        if (sz == (std::streamsize)expected) {
          ifs.seekg(0);
          ifs.read(reinterpret_cast<char *>(vae_enc_mean.data()),
                   vae_enc_mean.size() * sizeof(float));
          ifs.read(reinterpret_cast<char *>(vae_enc_std.data()),
                   vae_enc_std.size() * sizeof(float));
          loaded_from_cache = ifs.good();
          if (loaded_from_cache) {
            std::cout << "Loaded aspect-canvas VAE latent from cache: "
                      << black_latent_cache_path << std::endl;
          }
        }
      }
    }

    if (!loaded_from_cache) {
      vaeEncode(req, req.img_data.data(), vae_enc_mean.data(),
                vae_enc_std.data());

      // Persist the freshly-computed aspect-canvas latent stats for reuse
      // on subsequent runs at the same target size.
      if (req.aspect_pad_inpaint && !black_latent_cache_path.empty()) {
        std::ofstream ofs(black_latent_cache_path, std::ios::binary);
        if (ofs) {
          ofs.write(reinterpret_cast<const char *>(vae_enc_mean.data()),
                    vae_enc_mean.size() * sizeof(float));
          ofs.write(reinterpret_cast<const char *>(vae_enc_std.data()),
                    vae_enc_std.size() * sizeof(float));
          if (ofs.good()) {
            std::cout << "Saved aspect-canvas VAE latent to cache: "
                      << black_latent_cache_path << std::endl;
          }
        }
      }
    }

    auto mean = xt::adapt(vae_enc_mean, shape);
    auto std_dev = xt::adapt(vae_enc_std, shape);
    xt::xarray<float> noise_0 = xt::random::randn<float>(shape);
    return xt::eval(mean + std_dev * noise_0);
  }

  // Tiled path (input larger than the fixed VAE graph).
  std::cout << "Using VAE encoder tiling for " << req.width << "x" << req.height
            << " input..." << std::endl;

  const int vae_enc_tile_size = vaeTilePixelSize();
  const int vae_enc_latent_tile_size = vae_enc_tile_size / 8;

  auto [img_positions, latent_positions, img_overlap_x, img_overlap_y,
        latent_overlap_x, latent_overlap_y] =
      calculate_vae_tile_positions(req.width, req.height, vae_enc_tile_size);

  std::cout << "VAE encoder will use " << img_positions.size()
            << " tiles with overlap " << img_overlap_x << "x" << img_overlap_y
            << "px (latent: " << latent_overlap_x << "x" << latent_overlap_y
            << ")" << std::endl;

  std::vector<std::pair<xt::xarray<float>, xt::xarray<float>>>
      encoded_tiles_mean_std;
  encoded_tiles_mean_std.reserve(img_positions.size());

  {
    // The encoder graph IO is sized from the Config.hpp globals; run it at
    // tile size while this scope is active.
    ScopedSizeOverride tile_io(vae_enc_tile_size, vae_enc_tile_size,
                               vae_enc_latent_tile_size,
                               vae_enc_latent_tile_size);

    for (size_t i = 0; i < img_positions.size(); ++i) {
      auto img_pos = img_positions[i];
      xt::xarray<float> img_tile = xt::view(
          original_image, 0, xt::all(),
          xt::range(img_pos.second, img_pos.second + vae_enc_tile_size),
          xt::range(img_pos.first, img_pos.first + vae_enc_tile_size));

      std::vector<float> tile_img_vec(img_tile.begin(), img_tile.end());
      std::vector<float> tile_mean_vec(1 * 4 * vae_enc_latent_tile_size *
                                       vae_enc_latent_tile_size);
      std::vector<float> tile_std_vec(1 * 4 * vae_enc_latent_tile_size *
                                      vae_enc_latent_tile_size);

      vaeEncode(req, tile_img_vec.data(), tile_mean_vec.data(),
                tile_std_vec.data());

      std::vector<int> tile_shape = {1, 4, vae_enc_latent_tile_size,
                                     vae_enc_latent_tile_size};
      encoded_tiles_mean_std.push_back({xt::adapt(tile_mean_vec, tile_shape),
                                        xt::adapt(tile_std_vec, tile_shape)});
      std::cout << "Processed VAE encoder tile " << i + 1 << "/"
                << img_positions.size() << std::endl;
    }
  }

  xt::xarray<float> img_lat = blend_vae_encoder_tiles(
      encoded_tiles_mean_std, latent_positions, sample_height, sample_width,
      vae_enc_latent_tile_size, latent_overlap_x, latent_overlap_y);

  std::cout << "VAE encoder tiling completed: " << encoded_tiles_mean_std.size()
            << " tiles processed and blended" << std::endl;

  return img_lat;
}

inline xt::xarray<float> Pipeline::decodeToPixels(
    const GenerationRequest &req, const xt::xarray<float> &latents,
    bool verbose) {
  if (!useTiledVae(req)) {
    std::vector<float> vae_dec_in_vec(latents.begin(), latents.end());
    std::vector<float> vae_dec_out_pixels(1 * 3 * req.width * req.height);
    vaeDecode(req, vae_dec_in_vec.data(), vae_dec_out_pixels.data());
    std::vector<int> pixel_shape = {1, 3, req.height, req.width};
    xt::xarray<float> pixels = xt::adapt(vae_dec_out_pixels, pixel_shape);
    return pixels;
  }

  const int vae_tile_size = vaeTilePixelSize();
  const int vae_latent_tile_size = vae_tile_size / 8;

  auto [output_positions, latent_positions, overlap_x, overlap_y,
        latent_overlap_x, latent_overlap_y] =
      calculate_vae_tile_positions(req.width, req.height, vae_tile_size);

  if (verbose) {
    std::cout << "VAE decoder will use " << output_positions.size()
              << " tiles with overlap " << overlap_x << "x" << overlap_y
              << "px (latent: " << latent_overlap_x << "x" << latent_overlap_y
              << ")" << std::endl;
  }

  std::vector<xt::xarray<float>> decoded_tiles;
  decoded_tiles.reserve(latent_positions.size());

  {
    ScopedSizeOverride tile_io(vae_tile_size, vae_tile_size,
                               vae_latent_tile_size, vae_latent_tile_size);

    for (size_t i = 0; i < latent_positions.size(); ++i) {
      auto lat_pos = latent_positions[i];
      xt::xarray<float> latent_tile = xt::view(
          latents, 0, xt::all(),
          xt::range(lat_pos.second, lat_pos.second + vae_latent_tile_size),
          xt::range(lat_pos.first, lat_pos.first + vae_latent_tile_size));

      std::vector<float> tile_latent_vec(latent_tile.begin(),
                                         latent_tile.end());
      xt::xarray<float> tile_output =
          xt::zeros<float>({1, 3, vae_tile_size, vae_tile_size});

      vaeDecode(req, tile_latent_vec.data(), tile_output.data());

      decoded_tiles.push_back(std::move(tile_output));

      if (verbose) {
        std::cout << "Processed VAE tile " << i + 1 << "/"
                  << latent_positions.size() << std::endl;
      }
    }
  }

  xt::xarray<float> pixels =
      blend_output_tiles(decoded_tiles, output_positions, req.height, req.width,
                         vae_tile_size, overlap_x, overlap_y);

  if (verbose) {
    std::cout << "VAE tiling completed: " << decoded_tiles.size()
              << " tiles processed and blended" << std::endl;
  }

  return pixels;
}

// One full tiled UNet evaluation for ultrafix: runs the fixed-size UNet graph
// over an overlapping grid of latent tiles, applies CFG per tile, and blends
// the per-tile noise predictions with the same fade weights as the VAE
// tiling. Blending the predictions (instead of per-tile denoised latents)
// keeps a single scheduler step over the full latent, so stateful schedulers
// (DPM history, ancestral noise) see exactly one image-wide trajectory.
inline xt::xarray<float> Pipeline::runUnetTiled(
    const GenerationRequest &req, const xt::xarray<float> &latents_scaled,
    int timestep, bool skip_uncond, Conditioning &cond) {
  const int tile_px = req.ultrafix_tile;
  const int tile_lat = tile_px / 8;
  const int full_w = sample_width;
  const int full_h = sample_height;
  const int min_overlap = tile_lat / 4;
  // Tile origins must stay on the UNet's internal downsampling grid: 4 for
  // SDXL (128 -> 64 -> 32), 8 for SD1.5 (64 -> ... -> 8). Using the exact
  // factor matters for SDXL: custom-aspect sizes (e.g. 3:2 -> 2720px,
  // latent 340) leave dim - tile = 4 (mod 8), so the edge-clamped last tile
  // could never 8-align, ghosting its overlap band - but every SDXL
  // ultrafix latent dim is a multiple of 4, so factor-4 alignment always
  // holds exactly.
  const int grid_align = sdxl_ ? 4 : 8;

  auto [positions, overlap_x, overlap_y] = calculate_latent_tile_grid(
      full_w, full_h, tile_lat, min_overlap, grid_align);

  const int single_size = 4 * tile_lat * tile_lat;
  std::vector<float> tile_in(2 * single_size);
  std::vector<float> tile_out(2 * single_size);
  std::vector<int> tile_shape = {1, 4, tile_lat, tile_lat};

  std::vector<xt::xarray<float>> pred_tiles;
  pred_tiles.reserve(positions.size());

  // The UNet graph IO is sized from the Config.hpp globals; run it at tile
  // size while this scope is active.
  ScopedSizeOverride tile_io(tile_px, tile_px, tile_lat, tile_lat);

  for (auto [x, y] : positions) {
    xt::xarray<float> lat_tile =
        xt::view(latents_scaled, 0, xt::all(), xt::range(y, y + tile_lat),
                 xt::range(x, x + tile_lat));
    std::copy(lat_tile.begin(), lat_tile.end(), tile_in.begin());
    std::copy(lat_tile.begin(), lat_tile.end(), tile_in.begin() + single_size);

    // SDXL micro-conditioning: tell the model this tile is a crop of a
    // larger image instead of a complete composition; otherwise every tile
    // tends to restage the full prompt subject locally.
    //
    // The quantized UNet's time_ids input saturates at its 1024 calibration
    // ceiling, so absolute full-image coordinates (4096...) are useless.
    // Express original_size and the crop origin in a frame scaled so the
    // image's long edge is 1024 (relative tile position is the signal that
    // matters); target_size is the real 1024 render size.
    if (sdxl_ && !cond.time_ids.empty()) {
      const float cond_scale = 1024.0f / (float)std::max(req.width, req.height);
      for (int b = 0; b < 2; ++b) {
        float *tid = cond.time_ids.data() + b * 6;
        tid[0] = std::round((float)req.height * cond_scale);
        tid[1] = std::round((float)req.width * cond_scale);
        tid[2] = std::round((float)(y * 8) * cond_scale);  // crop_top
        tid[3] = std::round((float)(x * 8) * cond_scale);  // crop_left
        tid[4] = (float)tile_px;                           // target_size h
        tid[5] = (float)tile_px;                           // target_size w
      }
    }

    runUnetStep(req, tile_in.data(), timestep, skip_uncond, cond,
                tile_out.data());

    xt::xarray<float> pred;
    if (skip_uncond) {
      std::vector<float> cond_only(tile_out.begin() + single_size,
                                   tile_out.end());
      pred = xt::adapt(cond_only, tile_shape);
    } else {
      std::vector<int> batch2_shape = {2, 4, tile_lat, tile_lat};
      xt::xarray<float> pred_batch = xt::adapt(tile_out, batch2_shape);
      xt::xarray<float> uncond = xt::view(pred_batch, 0);
      xt::xarray<float> txt = xt::view(pred_batch, 1);
      pred = xt::eval(uncond + req.cfg * (txt - uncond));
      pred.reshape({1, 4, tile_lat, tile_lat});
    }
    pred_tiles.push_back(std::move(pred));
  }

  return blend_output_tiles(pred_tiles, positions, full_h, full_w, tile_lat,
                            overlap_x, overlap_y);
}

// Cumulative alpha-bar table of the training noise schedule shared by every
// scheduler we construct (scaled_linear, 0.00085 -> 0.012, 1000 steps).
inline const std::vector<float> &trainAlphasCumprod() {
  static const std::vector<float> table = [] {
    std::vector<float> v(1000);
    const double s0 = std::sqrt(0.00085);
    const double s1 = std::sqrt(0.012);
    double prod = 1.0;
    for (int i = 0; i < 1000; ++i) {
      double b = s0 + (s1 - s0) * i / 999.0;
      prod *= 1.0 - b * b;
      v[i] = (float)prod;
    }
    return v;
  }();
  return table;
}

// Inversion ladder: reverse-schedule timestep indices the DDIM inversion
// walks, from low noise up to the img2img start step, coarsened by the
// stride below. Stride 1 is exact step-for-step inversion - best structure
// fidelity at one guidance-free tiled UNet round per hop; stride 2 halves
// that cost for a small accuracy loss. PixelRush's single jump straight to
// the start step ("one-step inversion") tested visibly worse here: an
// epsilon estimated once on the clean input is too crude for the whole
// lift unless the model was distilled specifically for such jumps (pure
// SDXL-Turbo); DMD2-merged checkpoints keep enough of the base model's
// behaviour that intermediate hops still pay off.
inline std::vector<int> ultrafixInversionLadder(int num_timesteps,
                                                int start_step) {
  constexpr int kInversionStride = 1;
  std::vector<int> ladder;
  for (int j = num_timesteps - 1; j > start_step; j -= kInversionStride) {
    ladder.push_back(j);
  }
  ladder.push_back(start_step);
  return ladder;
}

// PixelRush-style partial inversion: instead of perturbing the base latent
// with random noise (which discards its structure and lets every tile
// re-decide the composition - the cause of repeated prompt subjects), DDIM-
// invert the clean latent deterministically up the reverse ladder to the
// start step. The inverted "noise" carries the image's own low frequencies,
// so the reverse pass spends its capacity on high-frequency detail.
//
// Runs tiled (same grid/crop-conditioning as the reverse pass) and without
// CFG (guidance-free inversion is the standard, stable choice; the cfg > 1
// reverse then injects the prompt-aligned detail). Returns the result
// expressed as an equivalent epsilon against the clean latent, so the
// scheduler's own add_noise reproduces the inverted state exactly in
// whatever latent convention (VP or sigma-style) it uses.
inline xt::xarray<float> Pipeline::ultrafixInvertNoise(
    const GenerationRequest &req, const xt::xarray<float> &z0,
    const xt::xarray<float> &timesteps, int start_step, Conditioning &cond,
    const std::function<void()> &on_hop) {
  const auto &abar = trainAlphasCumprod();
  const auto ladder =
      ultrafixInversionLadder((int)timesteps.size(), start_step);

  xt::xarray<float> z = z0;
  float abar_src = 1.0f;
  for (size_t k = 0; k < ladder.size(); ++k) {
    const int t_tgt = std::clamp((int)timesteps(ladder[k]), 0, 999);
    // DDIM inversion evaluates the model at the source's noise level; the
    // first hop starts from the clean latent and uses the ladder's lowest
    // timestep as the closest in-range evaluation point.
    const int t_eval =
        k == 0 ? t_tgt : std::clamp((int)timesteps(ladder[k - 1]), 0, 999);

    xt::xarray<float> model_out =
        runUnetTiled(req, z, t_eval, /*skip_uncond=*/true, cond);
    xt::xarray<float> eps;
    if (use_v_pred_) {
      // v-prediction: eps = sqrt(abar)*v + sqrt(1-abar)*z at the source.
      eps = xt::eval(std::sqrt(abar_src) * model_out +
                     std::sqrt(1.0f - abar_src) * z);
    } else {
      eps = std::move(model_out);
    }

    const float abar_tgt = abar[t_tgt];
    // Eq. 3: reconstruct x0 at the source level, re-noise to the target.
    xt::xarray<float> x0_pred =
        xt::eval((z - std::sqrt(1.0f - abar_src) * eps) / std::sqrt(abar_src));
    z = xt::eval(std::sqrt(abar_tgt) * x0_pred +
                 std::sqrt(1.0f - abar_tgt) * eps);
    abar_src = abar_tgt;

    if (on_hop) on_hop();
  }

  // Equivalent epsilon: z_K = sqrt(abar_K)*z0 + sqrt(1-abar_K)*eps_equiv.
  return xt::eval((z - std::sqrt(abar_src) * z0) / std::sqrt(1.0f - abar_src));
}

// Decodes the current latents to a base64 RGB preview, cropped the same way
// as the final image so the UI sees consistent framing. Returns "" when the
// decode fails (the progress event is then sent without an image).
inline std::string Pipeline::renderPreview(const GenerationRequest &req,
                                           const xt::xarray<float> &latents) {
  try {
    xt::xarray<float> preview_latents = latents;
    latentsToVae(preview_latents);
    xt::xarray<float> pixels =
        decodeToPixels(req, preview_latents, /*verbose=*/false);

    std::vector<uint8_t> out_data = pixelsToBytes(pixels);
    int preview_w = req.width;
    int preview_h = req.height;
    if (needsAspectCrop(req)) {
      cropCenter(out_data, req.width, req.height, req.target_crop_width,
                 req.target_crop_height);
      preview_w = req.target_crop_width;
      preview_h = req.target_crop_height;
    }
    if (req.preview_format == "jpeg") {
      // Quality 75 is plenty for an in-progress preview and keeps the
      // per-step payload small.
      out_data = encodeJPEG(out_data, preview_w, preview_h, 75);
    } else if (req.preview_format == "png") {
      out_data = encodePNG(out_data, preview_w, preview_h);
    }
    std::string image_str_result(out_data.begin(), out_data.end());
    return base64_encode(image_str_result);
  } catch (const std::exception &e) {
    QNN_WARN("Preview generation failed: %s", e.what());
    return "";
  }
}

inline GenerationResult Pipeline::generate(
    GenerationRequest &req, const ProgressCallback &progress_callback) {
  // ⚠⚠ An empty prompt is refused only when the CLIP encode is actually
  // going to run. A caller that supplied a conditioning has already provided
  // the text -- the encode below is skipped entirely -- so demanding a prompt
  // string as well asks for a field that is never read, and the graph's sampler
  // node no longer has one to send (docs/ARCHITECTURE.md §3). Same reasoning as
  // the img2img guards immediately below: do not validate an input the request
  // does not use.
  if (req.prompt.empty() && req.init_cond_hidden.empty())
    throw std::invalid_argument("Prompt empty");
  if (safety_interpreter_ && !safety_session_)
    throw std::runtime_error("SafetyChecker missing");
  // ⚠⚠ Both img2img guards are skipped when the caller supplied a LATENT.
  // Starting from a latent encodes nothing, so it needs neither pixels nor the
  // VAE encoder -- a build launched with --no_img2img can still do it. Without
  // this, /sample with a latent_handle failed with "Invalid img_data", an error
  // about a field the caller never sent.
  const bool encodes_pixels = req.img2img && req.init_latents.empty();
  if (encodes_pixels && !supportsImg2Img())
    throw std::runtime_error("img2img not available (VAE encoder not loaded)");
  if (req.ultrafix && !supportsUltrafix())
    throw std::runtime_error("ultrafix not available on this backend");
  if (encodes_pixels && req.img_data.size() != (size_t)3 * req.width * req.height)
    throw std::invalid_argument("Invalid img_data");
  if (req.has_mask &&
      (req.mask_data.size() !=
           (size_t)latentChannels() * (req.width / 8) * (req.height / 8) ||
       req.mask_data_full.size() != (size_t)3 * req.width * req.height))
    throw std::invalid_argument("Invalid mask_data");

  // The QNN graph helpers size their IO from these globals.
  output_width = req.width;
  output_height = req.height;
  sample_width = req.width / 8;
  sample_height = req.height / 8;

  // Catch-all guard: release any per-request (lowram) model when this
  // function exits, normal return or exception. The explicit release calls
  // inside the hooks stay in place to free memory between pipeline stages.
  ScopeExit transient_guard{[this]() { releaseTransientModels(); }};

  try {
    auto start_time = std::chrono::high_resolution_clock::now();
    int first_step_time_ms = 0;
    int total_run_steps = req.steps + (req.img2img ? 1 : 0) + 2;
    int current_step = 0;
    const int batch_size = 2;

    // --- CLIP ---
    auto clip_start = std::chrono::high_resolution_clock::now();
    // ⭐ A conditioning handed in by the graph replaces the encode entirely.
    // ⚠ Checked by SHAPE, not merely by non-emptiness: a conditioning from a
    // different model would be the wrong seq_len or hidden_dim, and feeding it
    // to the UNet reads off the end of the buffer rather than failing.
    Conditioning cond;
    if (!req.init_cond_hidden.empty()) {
      const size_t want =
          (size_t)2 * req.init_cond_seq * req.init_cond_dim;
      if (req.init_cond_hidden.size() != want ||
          !acceptSeqLen(req.init_cond_seq) ||
          req.init_cond_dim != textHiddenDim())
        throw std::invalid_argument(
            "conditioning is " + std::to_string(req.init_cond_seq) + "x" +
            std::to_string(req.init_cond_dim) + " (" +
            std::to_string(req.init_cond_hidden.size()) +
            " floats); this model wants " + std::to_string(textSeqLen()) + "x" +
            std::to_string(textHiddenDim()));
      cond.hidden = req.init_cond_hidden;
      cond.pooled = req.init_cond_pooled;
      cond.time_ids = req.init_cond_time_ids;
      cond.seq_len = req.init_cond_seq;
      cond.hidden_dim = req.init_cond_dim;
      cond.pooled_dim = cond.pooled.empty() ? 0 : (int)(cond.pooled.size() / 2);
      std::cout << "CLIP: supplied by the caller\n";
    } else {
      cond = encodePrompts(req);
      std::cout << "CLIP dur: " << elapsedMs(clip_start) << "ms\n";
    }
    current_step++;
    progress_callback(current_step, total_run_steps, "");

    // --- Scheduler & Latents ---
    const char *timestep_spacing = sdxl_ ? "trailing" : "leading";
    std::unique_ptr<Scheduler> scheduler = makeScheduler(req, timestep_spacing);
    if (use_v_pred_) scheduler->set_prediction_type("v_prediction");
    scheduler->set_timesteps(req.steps);
    xt::xarray<float> timesteps = scheduler->get_timesteps();
    // nightmare (058): progress counts model calls; DPM++ SDE makes 2n-1.
    total_run_steps += (int)timesteps.size() - req.steps;
    const int latent_ch = latentChannels();
    std::vector<int> shape = {1, latent_ch, sample_height, sample_width};
    std::vector<int> shape_batch2 = {batch_size, latent_ch, sample_height,
                                     sample_width};
    // nightmare (037): the seed's first two noise blocks, each bent toward the
    // variation seed's by its strength (StartNoise.hpp). Text to image starts
    // from `latents`, img2img and inpaint from `latents_noise`. Every later
    // draw (a sampler's noise at each step, the detail injection) is the one
    // the plain seed makes, at any strength.
    start_noise::Pair start_blocks = start_noise::draw(
        shape, req.seed, req.subseed, req.subseed_strength);
    xt::xarray<float> latents = std::move(start_blocks.latents);
    xt::xarray<float> latents_noise = std::move(start_blocks.noise);

    // Scale initial latents by init_noise_sigma (required for Euler
    // schedulers).
    latents = latents * scheduler->get_init_noise_sigma();

    xt::xarray<float> original_latents, original_image, mask, mask_full;
    int start_step = 0;
    bool denoise_begun = false;  // beginDenoise encodes the masked picture: once

    // --- Img2Img / VAE Encode ---
    if (req.img2img) {
      auto vae_enc_start = std::chrono::high_resolution_clock::now();
      std::vector<int> img_shape = {1, 3, req.height, req.width};

      xt::xarray<float> img_lat_scaled;
      if (!req.init_latents.empty()) {
        // ⭐ The graph handed us a latent: no encode, no pixels.
        //
        // ⚠ original_image stays EMPTY, and that is safe only because it is
        // read again nowhere except the post-decode laplacian blend, which
        // runs only for a user-supplied mask. A masked img2img from a latent
        // would have to carry the pixels too.
        const size_t want = (size_t)latentChannels() * sample_width * sample_height;
        if (req.init_latents.size() != want)
          throw std::invalid_argument(
              "init latent has " + std::to_string(req.init_latents.size()) +
              " floats, expected " + std::to_string(want) + " for " +
              std::to_string(req.width) + "x" + std::to_string(req.height));
        std::vector<int> lat_shape = {1, latentChannels(), sample_height,
                                      sample_width};
        img_lat_scaled = xt::adapt(req.init_latents, lat_shape);
        vaeToLatents(img_lat_scaled);
      } else {
        original_image = xt::adapt(req.img_data, img_shape);
        xt::xarray<float> img_lat = encodeImageToLatent(req, original_image);
        img_lat_scaled = img_lat;
        vaeToLatents(img_lat_scaled);
        std::cout << "VAE Enc dur: " << elapsedMs(vae_enc_start) << "ms\n";
      }

      original_latents = img_lat_scaled;
      start_step = req.steps * (1.0f - req.denoise_strength);
      // Clamp so timesteps(start_step) below is never out-of-bounds. With
      // denoise_strength = 0 (often used to inspect the base image) the
      // unclamped value would equal `steps` and the OOB read produced
      // garbage noise that decoded to a random pattern.
      if (start_step >= req.steps) start_step = req.steps - 1;
      if (start_step < 0) start_step = 0;
      // nightmare (058): from here on an index into `timesteps` (model calls).
      start_step = scheduler->first_eval_of_step(start_step);
      total_run_steps -= start_step;
      scheduler->set_begin_index(start_step);
      xt::xarray<int> t = {(int)(timesteps(start_step))};

      // nightmare (065). Not for ultrafix: its noise is the inversion's, which the model itself gave.
      if (!req.ultrafix) {
        beginDenoise(req);
        denoise_begun = true;
        limitStartNoise(req, cond, latents_noise, 1.0f);
        if (req.aspect_pad_synthetic_base)
          limitStartNoise(req, cond, latents, scheduler->get_init_noise_sigma());
      }

      // For SYNTHETIC-base aspect padding (txt2img path) we replace the
      // mask region with a txt2img-style pure-noise prior so the generated
      // region doesn't inherit the black-canvas bias from VAE encoding.
      // Do NOT do this for user-image base (img2img / inpaint): there the
      // mask region should start from the user's actual image (noised), not
      // pure noise -- otherwise img2img degenerates into txt2img.
      xt::xarray<float> pure_noise_latents;
      if (req.aspect_pad_synthetic_base) {
        pure_noise_latents = xt::eval(latents);
      }

      // Ultrafix (PixelRush-style partial inversion): swap the random
      // q-sample noise for the DDIM-inverted noise of the base latent. The
      // structure then lives in the noise itself instead of being partially
      // destroyed by it, which is what stops tiles from re-staging the
      // prompt subject. Inversion hops are counted into the progress total
      // (they cost one guidance-free tiled UNet round each).
      if (req.ultrafix) {
        auto inv_start = std::chrono::high_resolution_clock::now();
        // The inversion runs the UNet before the denoising loop; let lowram
        // pipelines swap the VAE encoder out for the UNet now (idempotent,
        // called again before the loop).
        beginDenoise(req);
        total_run_steps +=
            (int)ultrafixInversionLadder((int)timesteps.size(), start_step)
                .size();
        latents_noise = ultrafixInvertNoise(
            req, original_latents, timesteps, start_step, cond, [&]() {
              current_step++;
              progress_callback(current_step, total_run_steps, "");
            });
        std::cout << "Ultrafix inversion dur: " << elapsedMs(inv_start)
                  << "ms\n";
      }

      latents = scheduler->add_noise(original_latents, latents_noise, t);

      if (req.has_mask) {
        mask = xt::adapt(req.mask_data,
                         {1, latent_ch, sample_height, sample_width});
        mask_full =
            xt::adapt(req.mask_data_full, {1, 3, output_height, output_width});

        if (req.aspect_pad_synthetic_base) {
          // Inside the mask: txt2img-style pure noise (no black-latent bias).
          // Outside: noised black latent, kept stable each step by the mask
          // blend further down in the denoising loop.
          latents =
              xt::eval(pure_noise_latents * mask + latents * (1.0f - mask));
        }
      }

      // The full-resolution pixel buffers are only needed again for the
      // post-decode laplacian blend, which runs only with a user mask. Free
      // them otherwise: at ultrafix sizes (e.g. 4096x4096) each one holds
      // ~190 MB through the whole denoising loop.
      if (!req.has_mask) {
        req.img_data = std::vector<float>();
        original_image = xt::xarray<float>();
      }

      current_step++;
      progress_callback(current_step, total_run_steps, "");
    }

    // --- UNET Denoising Loop ---
    int single_latent_size = 1 * latent_ch * sample_width * sample_height;

    // Ultrafix: the latent is larger than the fixed UNet graph, so every
    // step runs the graph over an overlapping tile grid.
    const int unet_tile_lat = req.ultrafix_tile / 8;
    const bool unet_tiled = req.ultrafix && (sample_width > unet_tile_lat ||
                                             sample_height > unet_tile_lat);
    if (unet_tiled) {
      std::cout << "Ultrafix: tiled UNet at " << req.ultrafix_tile
                << "px tiles over " << req.width << "x" << req.height
                << std::endl;
    }

    if (!denoise_begun) beginDenoise(req);
    if (!req.img2img)
      limitStartNoise(req, cond, latents, scheduler->get_init_noise_sigma());

    for (int i = start_step; i < (int)timesteps.size(); ++i) {
      if (req.show_diffusion_process && previewSupported() &&
          (i - start_step) % req.show_diffusion_stride == 0) {
        progress_callback(current_step, total_run_steps,
                          renderPreview(req, latents));
      } else {
        progress_callback(current_step, total_run_steps, "");
      }

      auto step_start_time = std::chrono::high_resolution_clock::now();

      // Scale model input (required for Euler schedulers).
      float current_ts = timesteps(i);
      xt::xarray<float> latents_scaled =
          scheduler->scale_model_input(latents, current_ts);

      // nightmare (060): CFG within 1e-3 of 1 counts as 1. The skipped
      // pass would add (cfg - 1) * (cond - uncond), under 0.1 % of the
      // guidance difference, and a slider or a typed 1.0005 no longer
      // costs a second UNet call a step.
      const bool skip_uncond =
          canSkipUncond() && std::fabs(req.cfg - 1.0f) < 1e-3f;

      xt::xarray<float> noise_pred;
      if (unet_tiled) {
        noise_pred =
            runUnetTiled(req, latents_scaled, static_cast<int>(current_ts),
                         skip_uncond, cond);
      } else {
        std::vector<float> latents_in_vec;
        latents_in_vec.reserve(batch_size * single_latent_size);
        latents_in_vec.insert(latents_in_vec.end(), latents_scaled.begin(),
                              latents_scaled.end());
        latents_in_vec.insert(latents_in_vec.end(), latents_scaled.begin(),
                              latents_scaled.end());
        std::vector<float> unet_out_latents(batch_size * single_latent_size);

        runUnetStep(req, latents_in_vec.data(), current_ts, skip_uncond, cond,
                    unet_out_latents.data());

        if (skip_uncond) {
          // cfg = 1 path: only the cond half of unet_out_latents was filled.
          std::vector<float> cond_only(
              unet_out_latents.begin() + single_latent_size,
              unet_out_latents.end());
          noise_pred = xt::adapt(cond_only, shape);
        } else {
          xt::xarray<float> noise_pred_batch =
              xt::adapt(unet_out_latents, shape_batch2);
          xt::xarray<float> uncond = xt::view(noise_pred_batch, 0);
          xt::xarray<float> txt = xt::view(noise_pred_batch, 1);
          noise_pred = xt::eval(uncond + req.cfg * (txt - uncond));
        }
      }

      auto step_dur = elapsedMs(step_start_time);
      if (i == start_step) first_step_time_ms = (int)step_dur;
      std::cout << "UNET step " << i << " dur: " << step_dur << "ms\n";

      // Ultrafix noise injection (PixelRush Eq. 4): slerp a small fresh
      // Gaussian component into the predicted noise. The deterministic
      // inversion + deterministic reverse pair is nearly reconstructive
      // (especially at cfg = 1 with few-step models), which over-smooths;
      // a little spherical randomness flattens the output distribution and
      // restores high-frequency detail. Slerp (not lerp) keeps the noise
      // norm on the Gaussian shell the scheduler expects.
      //
      // The injection amount is scheduled as the time-mirror of the low-freq
      // skip residual below: near-zero at high noise (structure phase, where
      // injected randomness would only fight the structure lock) and ramping
      // up toward the low-noise detail phase, where the detail it adds
      // belongs. The very last step is skipped entirely: its injected noise
      // has no subsequent step to resolve it and would land as grain in the
      // final image.
      const bool is_last_step = (i + 1 >= (int)timesteps.size());
      if (req.ultrafix && !is_last_step) {
        // cosine is ~1 at high noise, ~0 at low noise; (1 - cosine) ramps
        // injection in over the detail phase. kInjectMax caps the random
        // share so the prediction always dominates.
        const float kInjectMax = 0.08f;  // peak random share (lambda floor)
        float cosine =
            0.5f *
            (1.0f + std::cos(3.14159265f * (1000.0f - current_ts) / 1000.0f));
        float inject = kInjectMax * (1.0f - cosine);
        if (inject > 0.005f) {
          const float lambda = 1.0f - inject;  // weight on the prediction
          xt::xarray<float> rand_noise = xt::random::randn<float>(shape);
          const float *a = noise_pred.data();
          const float *b = rand_noise.data();
          double dot = 0.0, norm_a = 0.0, norm_b = 0.0;
          const size_t count = noise_pred.size();
          for (size_t k = 0; k < count; ++k) {
            dot += (double)a[k] * b[k];
            norm_a += (double)a[k] * a[k];
            norm_b += (double)b[k] * b[k];
          }
          const double denom = std::sqrt(norm_a) * std::sqrt(norm_b);
          if (denom > 0.0) {
            const double cos_omega =
                std::clamp(dot / denom, -0.999999, 0.999999);
            const double omega = std::acos(cos_omega);
            const double sin_omega = std::sin(omega);
            const float w_pred = (float)(std::sin(lambda * omega) / sin_omega);
            const float w_rand =
                (float)(std::sin((1.0 - lambda) * omega) / sin_omega);
            noise_pred = xt::eval(w_pred * noise_pred + w_rand * rand_noise);
          }
        }
      }

      latents = scheduler->step(noise_pred, timesteps(i), latents).prev_sample;

      // Ultrafix low-frequency skip residual: pull only the LOW-frequency
      // band of the latent back toward the inversion trajectory, leaving
      // high frequencies (the detail this pass is meant to add) untouched.
      // add_noise(z0, eps_inv, t) reproduces the faithful-reconstruction
      // latent at the next noise level; blurring both and nudging by the
      // low-band difference (latents += w * (blur(orig) - blur(latents)))
      // locks global structure/composition to the base image -- tiles cannot
      // grow new prompt subjects -- without the detail loss of the full-band
      // anchor (HiWave's wavelet structure-guidance, applied in latent
      // space). The weight follows PixelRush's c2 cosine over the full
      // timestep range, so the lock is strong at high noise (structure phase)
      // and gone by the low-noise detail steps.
      if (req.ultrafix && i + 1 < (int)timesteps.size()) {
        const float kStructFrac = 0.3f;  // exponent on the cosine decay
        float cosine =
            0.5f *
            (1.0f + std::cos(3.14159265f * (1000.0f - current_ts) / 1000.0f));
        float w = std::pow(cosine, kStructFrac);
        if (w > 0.02f) {
          xt::xarray<int> t_next = {(int)(timesteps(i + 1))};
          xt::xarray<float> orig_noised =
              scheduler->add_noise(original_latents, latents_noise, t_next);
          // Radius ~ a UNet tile eighth: large enough to be "global structure"
          // relative to the full latent, cheap enough to run each step.
          const int blur_radius = std::max(2, (req.ultrafix_tile / 8) / 16);
          xt::xarray<float> lf_orig =
              gaussian_blur_latent(orig_noised, blur_radius);
          xt::xarray<float> lf_cur = gaussian_blur_latent(latents, blur_radius);
          latents = xt::eval(latents + w * (lf_orig - lf_cur));
        }
      }

      // RePaint-style latent blend: re-impose the original outside the mask.
      //
      // `latents` was advanced to t[i+1] above, so the original has to be
      // re-noised to t[i+1] too -- using t[i] leaves the unmasked region a
      // full step noisier than the masked one at every model input. The last
      // step has no t[i+1] and needs no blend, the pixel-space blend being the
      // final composite; blending there would just re-noise the result.
      // diffusers' inpaint pipelines do both of these.
      //
      // diffusers additionally skips this block entirely for a 9-channel
      // inpainting UNet (`num_channels_unet == 4`), on the reasoning that a
      // model receiving the mask as input already knows what to preserve. That
      // was measured here at a fixed seed on both test masks and did NOT hold:
      // dropping the blend produced a different sample of the same quality
      // (mean |diff| inside the mask 81.3 vs 80.2 on the fill case) while
      // leaving the region outside the mask slightly freer to drift (1.75% vs
      // 1.20% of pixels changed by >8). So the blend stays on for every model;
      // `mask_latent_blend` keeps the comparison one request away.
      const bool do_latent_blend = req.mask_latent_blend != 0;
      if (req.has_mask && do_latent_blend && !is_last_step) {
        xt::xarray<int> t_xt = {(int)(timesteps(i + 1))};
        xt::xarray<float> orig_noised =
            scheduler->add_noise(original_latents, latents_noise, t_xt);
        latents = xt::eval(orig_noised * (1.0f - mask) + latents * mask);
      }

      current_step++;
    }

    endDenoise();

    // --- VAE Decode ---
    auto vae_dec_start = std::chrono::high_resolution_clock::now();

    if (useTiledVae(req)) {
      std::cout << "Using VAE decoder tiling for " << req.width << "x"
                << req.height << " output..." << std::endl;
    }

    latentsToVae(latents);

    // ⭐ sample() stops HERE -- after latentsToVae, before the decoder. That
    // boundary is deliberate: it makes a latent handle mean exactly one thing
    // ("ready for vaeDecode"), so vae_decode never has to ask whether the
    // scaling has been applied yet. Getting that wrong decodes to plausible
    // garbage rather than to an error.
    if (req.return_latent) {
      GenerationResult latent_only;
      latent_only.width = req.width;
      latent_only.height = req.height;
      latent_only.channels = latentChannels();
      latent_only.generation_time_ms = (int)elapsedMs(start_time);
      latent_only.first_step_time_ms = first_step_time_ms;
      latent_only.latent_data.assign(latents.begin(), latents.end());
      return latent_only;
    }

    xt::xarray<float> pixels = decodeToPixels(req, latents, /*verbose=*/true);

    std::cout << "VAE Dec dur: " << elapsedMs(vae_dec_start) << "ms\n";

    // --- Post-process Image ---
    // Laplacian-blend the decoded image against the original only when the
    // user actually painted a mask (real inpaint). For auto-installed aspect
    // masks the "original" is just the synthetic canvas / padded user image
    // and the mask region is the entire visible crop, so blending adds no
    // value and risks contaminating with the surrounding canvas.
    if (req.has_mask && req.user_supplied_mask) {
      if (req.aspect_pad_inpaint) {
        // Blend only inside the centered target rectangle so the discarded
        // black border / pad don't pull dark content into the crop edge.
        int px0 = (req.width - req.target_crop_width) / 2;
        int py0 = (req.height - req.target_crop_height) / 2;
        xt::xarray<float> orig_crop =
            xt::eval(xt::view(original_image, 0, xt::all(),
                              xt::range(py0, py0 + req.target_crop_height),
                              xt::range(px0, px0 + req.target_crop_width)));
        xt::xarray<float> gen_crop = xt::eval(xt::view(
            pixels, 0, xt::all(), xt::range(py0, py0 + req.target_crop_height),
            xt::range(px0, px0 + req.target_crop_width)));
        xt::xarray<float> mask_crop =
            xt::eval(xt::view(mask_full, 0, xt::all(),
                              xt::range(py0, py0 + req.target_crop_height),
                              xt::range(px0, px0 + req.target_crop_width)));
        auto blended = laplacianPyramidBlend(orig_crop, gen_crop, mask_crop);
        // Write back into the same target rectangle of `pixels`.
        auto target_view = xt::view(
            pixels, 0, xt::all(), xt::range(py0, py0 + req.target_crop_height),
            xt::range(px0, px0 + req.target_crop_width));
        target_view = xt::reshape_view(
            blended, {3, req.target_crop_height, req.target_crop_width});
      } else {
        auto orig_img_view = xt::view(original_image, 0);  // (3, H, W)
        auto gen_img_view = xt::view(pixels, 0);           // (3, H, W)
        auto mask_view = xt::view(mask_full, 0);           // (1, H, W)

        auto blended =
            laplacianPyramidBlend(orig_img_view, gen_img_view, mask_view);
        pixels = xt::reshape_view(blended, {1, 3, req.height, req.width});
      }
    }

    std::vector<uint8_t> out_data = pixelsToBytes(pixels);

    int final_width = req.width;
    int final_height = req.height;

    // --- Safety Checker ---
    if (safety_interpreter_) {
      auto safety_start = std::chrono::high_resolution_clock::now();
      float score = 0.0f;

      if (safety_check(out_data, req.width, req.height, score,
                       safety_interpreter_, safety_session_)) {
        std::cout << "NSFW Score: " << score << std::endl;
        if (score > nsfw_threshold_) {
          QNN_WARN("NSFW detected (%.2f>%.2f).", score, nsfw_threshold_);
          std::fill(out_data.begin(), out_data.end(), 255);
        }
      } else {
        QNN_WARN("Safety check failed.");
      }

      std::cout << "Safety check dur: " << elapsedMs(safety_start) << "ms\n";
    }

    current_step++;
    progress_callback(current_step, total_run_steps, "");
    auto total_time = elapsedMs(start_time);

    // SDXL aspect-ratio padded inpaint: crop the centered target region out
    // of the 1024x1024 canvas before returning.
    if (needsAspectCrop(req)) {
      cropCenter(out_data, req.width, req.height, req.target_crop_width,
                 req.target_crop_height);
      final_width = req.target_crop_width;
      final_height = req.target_crop_height;
    }

    return GenerationResult{out_data,
                            final_width,
                            final_height,
                            3,
                            static_cast<int>(total_time),
                            first_step_time_ms};
  } catch (const std::exception &e) {
    QNN_ERROR("Image generation error: %s", e.what());
    throw;
  }
}

#endif  // PIPELINE_HPP
