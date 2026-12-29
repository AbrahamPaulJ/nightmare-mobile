#ifndef PIPELINEDIT_HPP
#define PIPELINEDIT_HPP

#include <dlfcn.h>
#include <unistd.h>

#include <algorithm>
#include <chrono>
#include <cstdlib>
#include <cstring>
#include <string>
#include <vector>

#include "DitEngine.h"
#include "DitStepCount.hpp"
#include "Pipeline.hpp"
#include "PixelBytes.hpp"

// nightmare (backend 028): one text/image to video request for Wan 2.2 TI2V,
// parsed by /video in main.cpp. Frames leave through a FrameSink as they are
// decoded instead of being held twice.
struct VideoRequest {
  std::string prompt;
  std::string negative_prompt;
  int width = 0;
  int height = 0;
  int frames = 0;
  int fps = 24;
  int steps = 4;
  float cfg = 1.0f;
  float flow_shift = 0.0f;
  uint64_t seed = 0;
  std::string sample_method = "lcm";
  std::vector<float> sigmas;
  // Image to video: the start frame, already width x height RGB8.
  std::vector<uint8_t> start_rgb;
  bool temporal_tiling = true;
  std::string tiling_args;
  // nightmare (031): > 0 also tiles the decode spatially (latent px a side),
  // so a 704p clip's TAEHV decode fits a phone with apps open.
  int vae_tile_size = 0;
  float vae_tile_overlap = 0.25f;
  std::vector<LoraRef> loras;
  int preview_stride = 0;
  std::string preview_format = "jpeg";
  // nightmare (033): Wan 2.2 Fun Control (ABI 107). The control video's frames,
  // RGB8 back to back, and an optional reference picture; empty for none.
  std::vector<uint8_t> control_rgb;
  int control_count = 0;
  int control_width = 0;
  int control_height = 0;
  std::vector<uint8_t> ref_rgb;
  int ref_width = 0;
  int ref_height = 0;
  // nightmare (060): MiniMax-H3 (ABI 113). A file this clip's last latents are left in, and another clip's that this one
  // goes on from: its last `continue_frames` frames (5 or 22) are this clip's first. Empty for neither.
  std::string keep_latents;
  std::string continue_latents;
  int continue_frames = 5;
};

struct VideoResult {
  int frames = 0;
  int width = 0;
  int height = 0;
  int generation_time_ms = 0;
  int first_step_time_ms = 0;
  // nightmare (050): MiniMax-H3's soundtrack (engine ABI 110), float samples interleaved by channel; empty for a
  // silent model.
  std::vector<float> audio;
  int audio_channels = 0;
  int audio_sample_rate = 0;
};

// (index, count, rgb, width, height); throwing stops the generation.
using FrameSink =
    std::function<void(int, int, const uint8_t *, int, int)>;

// nightmare (029): the stable-diffusion.cpp samplers the app offers on a DiT
// node. Anything else (an SD scheduler id, an old flow) renders with Euler, as
// before: str_to_sample_method maps an unknown name to SAMPLE_METHOD_COUNT.
// nightmare (038): the app's one wire value carries a schedule the way the SD
// samplers' does ("euler_karras"): the suffix is the engine's schedule
// (ABI 108), the rest its sampler. "" = the model's own schedule.
// nightmare (039): SGM Uniform and Bong Tangent too, names the engine's
// str_to_scheduler already knows (no engine change).
// nightmare (043): Simple and Beta, ComfyUI's names, likewise already in the
// ABI 108 engine (a tester's wish for MOSS-Image, 2026-10-22).
// nightmare (057): Linear Quadratic, Beta57 and Radiance Shift (GitHub #111),
// names only the dit/097 engine knows; an older engine reads them as the
// model's own schedule.
inline std::string ditSchedule(const std::string &s) {
  for (const char *sfx : {"_karras", "_exponential", "_sgm_uniform", "_bong_tangent",
                          "_simple", "_beta", "_linear_quadratic", "_beta57",
                          "_radiance_shift"}) {
    const size_t n = std::strlen(sfx);
    if (s.size() > n && s.compare(s.size() - n, n, sfx) == 0) return sfx + 1;
  }
  return "";
}

inline const char *ditSampleMethod(const std::string &full) {
  const std::string sch = ditSchedule(full);
  const std::string s = sch.empty() ? full : full.substr(0, full.size() - sch.size() - 1);
  static const char *const kAllowed[] = {
      "euler", "euler_a", "heun", "dpm++2m", "dpm++2m_sde",
      "er_sde", "res_multistep", "lcm", "ipndm"};
  for (const char *a : kAllowed)
    if (s == a) return a;
  return "euler";
}

// Z-Image Turbo, FLUX.2/Klein and Qwen Image 2.1, run by libdit_engine.so.
//
// Unlike every other pipeline here, this one owns no graphs and no scheduler:
// the engine does the whole txt2img/img2img/inpaint round trip behind the DitEngine
// ABI, so generate() is overridden wholesale and the per-stage hooks are never
// reached. The engine ships as a separate APK native library and is dlopened
// at startup; its FastRPC skels are copied from assets to the DSP search path.
//
// These are DiT models with RoPE, with none of the fixed-canvas padding that
// SDXL and Anima need. Android limits dimensions to the HTP/VAE-safe grid.
class PipelineDit : public Pipeline {
 public:
  PipelineDit(TextEncoder &text_encoder, const std::string &model_dir,
              std::string engine_path, std::string diffusion_model_path,
              std::string llm_path, std::string llm_vision_path,
              std::string vae_path, dit_model_kind kind,
              std::string backend, std::string params_backend, int n_threads,
              int vae_tile_size, bool img2img_enabled, int lora_apply_mode,
              std::string t5xxl_path = "", std::string taesd_path = "",
              std::string audio_vae_path = "")
      : Pipeline(text_encoder, model_dir, /*sdxl=*/false, /*use_v_pred=*/false),
        engine_path_(std::move(engine_path)),
        diffusion_model_path_(std::move(diffusion_model_path)),
        llm_path_(std::move(llm_path)),
        llm_vision_path_(std::move(llm_vision_path)),
        vae_path_(std::move(vae_path)),
        kind_(kind),
        backend_(std::move(backend)),
        params_backend_(std::move(params_backend)),
        lora_apply_mode_(lora_apply_mode),
        n_threads_(n_threads),
        vae_tile_size_(vae_tile_size),
        img2img_enabled_(img2img_enabled),
        t5xxl_path_(std::move(t5xxl_path)),
        taesd_path_(std::move(taesd_path)),
        audio_vae_path_(std::move(audio_vae_path)) {}

  ~PipelineDit() override {
    if (ctx_ && api_) api_->destroy(ctx_);
    if (handle_) dlclose(handle_);
  }

  bool finishNow() override { return finish_ != nullptr && finish_(); }

  bool initialize() override {
    handle_ = dlopen(engine_path_.c_str(), RTLD_NOW | RTLD_LOCAL);
    if (!handle_) {
      QNN_ERROR("dlopen %s failed: %s", engine_path_.c_str(), dlerror());
      return false;
    }
    auto get_api = reinterpret_cast<dit_engine_get_api_fn>(
        dlsym(handle_, DIT_ENGINE_ENTRY_SYMBOL));
    if (!get_api) {
      QNN_ERROR("engine entry point missing: %s", dlerror());
      return false;
    }
    // nightmare (062): 114, 113, then the oldest: an engine one step behind loses only what came after it.
    api_ = nullptr;
    engine_abi_ = 0;
    for (int v = DIT_ENGINE_ABI_VERSION; v > DIT_ENGINE_ABI_OLDEST && !api_; v--) {
      api_ = get_api(v);
      if (api_) engine_abi_ = v;
    }
    continues_ = engine_abi_ >= 113;
    // nightmare (060): an engine from before 113 is asked for what it speaks; only going on from latents is then missing.
    if (!api_) api_ = get_api(DIT_ENGINE_ABI_OLDEST);
    if (!api_) {
      QNN_ERROR("engine ABI mismatch; core wants v%d", DIT_ENGINE_ABI_VERSION);
      return false;
    }
    api_->set_log_callback(&PipelineDit::forwardLog, nullptr);
    // "Finish now" (dit/300). Null on an older engine, and left null on the MOSS runner's route, a program of its own that
    // hands back a finished picture only: the app then offers no button.
    {
      const char *moss = std::getenv("NM_MOSS_EXTERN");
      if (moss == nullptr || moss[0] == '\0') {
        finish_ = reinterpret_cast<dit_engine_finish_fn>(dlsym(handle_, "dit_engine_finish"));
        finished_at_ = reinterpret_cast<dit_engine_finished_at_fn>(dlsym(handle_, "dit_engine_finished_at"));
        if (!finished_at_) finish_ = nullptr;
      }
    }

    dit_ctx_params params{};
    params.kind = kind_;
    params.diffusion_model_path = diffusion_model_path_.c_str();
    params.llm_path = llm_path_.empty() ? nullptr : llm_path_.c_str();
    // Only Qwen Image 2.1 has one: its text encoder is a VLM, and the vision
    // tower is what lets a reference picture reach the prompt.
    params.llm_vision_path =
        llm_vision_path_.empty() ? nullptr : llm_vision_path_.c_str();
    // Iris has no VAE: an EMPTY path, not null, which the wrapper's image
    // context refuses. Wan keeps null (its decoder is `taesd_path`).
    params.vae_path =
        vae_path_.empty() && kind_ == DIT_MODEL_WAN ? nullptr : vae_path_.c_str();
    params.backend = backend_.c_str();
    params.params_backend = params_backend_.c_str();
    params.n_threads = n_threads_;
    params.flash_attn = true;
    // Required, not just an optimization: the Hexagon backend repacks every
    // F16 1x1/3x3 conv weight into the HMX tile layout on upload, and only the
    // direct-conv kernel reads that layout. Without it every VAE conv falls
    // back to im2col + mul_mat over the repacked weights.
    params.vae_conv_direct = true;
    // 0 leaves the engine's own choice. Forcing it is a DIAGNOSTIC: AUTO
    // picked at_runtime on this single-device HTP0 context and the adapter
    // never reached the NPU's weights (../docs/ROADMAP.md 2f).
    params.lora_apply_mode = lora_apply_mode_;
    // Wan 2.2 (ABI 106): umT5 on the CPU from a memory map, so its 3.5 GB stay
    // reclaimable page cache rather than pinned DMA-BUF, and flash attention
    // in the DiT only -- the configuration measured with sd-cli
    // (docs/VIDEO-GGML.md in nightmare-mobile).
    if (kind_ == DIT_MODEL_WAN) {
      // nightmare (050): MiniMax-H3 rides this video path with an LLM encoder and a full VAE instead, so an empty
      // umT5 path is null, not "".
      params.t5xxl_path = t5xxl_path_.empty() ? nullptr : t5xxl_path_.c_str();
      params.taesd_path = taesd_path_.empty() ? nullptr : taesd_path_.c_str();
      params.audio_vae_path = audio_vae_path_.empty() ? nullptr : audio_vae_path_.c_str();
      params.enable_mmap = true;
      params.flash_attn = false;
      params.diffusion_flash_attn = true;
    } else if (!taesd_path_.empty()) {
      // nightmare (052): an image model's tiny decoder (main.cpp's NM_DIT_TAESD) decodes instead of the VAE.
      params.taesd_path = taesd_path_.c_str();
      // On the CPU, im2col convs decode taef2 at 1024^2 in 17 s against 24 s direct, for a 1.9 GB buffer
      // against 0.9 GB; the app picks by the phone's RAM (NM_DIT_VAE_DIRECT=0).
      if (const char *env_direct = std::getenv("NM_DIT_VAE_DIRECT");
          env_direct != nullptr && std::string(env_direct) == "0")
        params.vae_conv_direct = false;
    }

    ctx_ = api_->create(&params);
    if (!ctx_) {
      QNN_ERROR("engine create failed: %s", api_->last_error(nullptr));
      return false;
    }
    QNN_INFO("DiT engine loaded from %s", engine_path_.c_str());
    return true;
  }

  bool supportsImg2Img() const override { return img2img_enabled_; }
  bool supportsReferenceEditing() const override {
    return img2img_enabled_ && isNativeEditModel();
  }
  bool supportsUltrafix() const override { return false; }
  // nightmare: only a launch that gave the engine the branch's weights.
  bool supportsDepthControl() const override {
    const char *weights = std::getenv("NM_ANIMA_CONTROL");
    return (weights && *weights) || supportsScene();
  }
  // nightmare (062): Anima's pose net and scene net, at launch, on an engine that speaks 114.
  bool supportsScene() const override {
    const char *weights = std::getenv("NM_ANIMA_LLLITE");
    return weights && *weights && engine_abi_ >= 114;
  }
  bool supportsVideo() const { return kind_ == DIT_MODEL_WAN; }
  // nightmare (050): MiniMax-H3 (the launch with an audio VAE): frames on its 17k+5 grid, sides multiples of 32
  // (its VAE downsamples 16x, its DiT patches 2x2), and a soundtrack.
  bool isH3() const { return !audio_vae_path_.empty(); }
  // nightmare (060): H3 on an engine that speaks ABI 113.
  bool supportsContinue() const { return continues_ && isH3(); }

  VideoResult generateVideo(const VideoRequest &req,
                            const ProgressCallback &progress_callback,
                            const FrameSink &sink) {
    if (!ctx_ || !api_) throw std::runtime_error("DiT engine not initialized");
    if (!supportsVideo())
      throw std::invalid_argument("this model does not make videos");
    if (req.prompt.empty()) throw std::invalid_argument("Prompt empty");
    if (!req.start_rgb.empty() &&
        req.start_rgb.size() !=
            static_cast<size_t>(req.width) * req.height * 3)
      throw std::invalid_argument("start image is not width x height");

    const bool continues = !req.continue_latents.empty();
    // An engine before 113 leaves no latents behind; the "complete" event then names none, and the app joins the old way.
    if (continues && !supportsContinue())
      throw std::invalid_argument(isH3() ? "this engine cannot go on from another clip's latents (needs ABI 113)"
                                         : "this model does not go on from another clip's latents");
    if (continues && !req.start_rgb.empty())
      throw std::invalid_argument("a clip that goes on from another takes no start image");

    api_->set_preview_interval(ctx_, req.preview_stride);

    dit_video_params params{};
    params.prompt = req.prompt.c_str();
    params.negative_prompt = req.negative_prompt.c_str();
    params.width = req.width;
    params.height = req.height;
    params.frames = req.frames;
    params.fps = req.fps;
    params.steps = req.steps;
    params.cfg_scale = req.cfg;
    params.flow_shift = req.flow_shift;
    params.seed = static_cast<int64_t>(req.seed);
    params.sample_method = req.sample_method.c_str();
    if (req.sigmas.size() > 1) {
      params.sigmas = req.sigmas.data();
      params.sigma_count = static_cast<int>(req.sigmas.size());
    }
    if (!req.start_rgb.empty()) {
      params.start_image_rgb = req.start_rgb.data();
      params.start_width = req.width;
      params.start_height = req.height;
    }
    params.temporal_tiling = req.temporal_tiling;
    params.tiling_args = req.tiling_args.c_str();
    params.vae_tile_size = req.vae_tile_size;
    params.vae_tile_overlap = req.vae_tile_overlap;
    if (req.control_count > 0 && !req.control_rgb.empty()) {
      params.control_rgb = req.control_rgb.data();
      params.control_count = req.control_count;
      params.control_width = req.control_width;
      params.control_height = req.control_height;
    }
    if (!req.ref_rgb.empty()) {
      params.ref_image_rgb = req.ref_rgb.data();
      params.ref_width = req.ref_width;
      params.ref_height = req.ref_height;
    }
    if (!req.keep_latents.empty()) params.keep_latents_path = req.keep_latents.c_str();
    if (continues) {
      params.continue_latents_path = req.continue_latents.c_str();
      params.continue_frames = req.continue_frames;
    }
    std::vector<const char *> lora_paths;
    std::vector<float> lora_multipliers;
    for (const auto &lora : req.loras) {
      lora_paths.push_back(lora.path.c_str());
      lora_multipliers.push_back(lora.multiplier);
    }
    if (!lora_paths.empty()) {
      params.lora_paths = lora_paths.data();
      params.lora_multipliers = lora_multipliers.data();
      params.lora_count = static_cast<int>(lora_paths.size());
    }

    params.on_audio = &PipelineDit::forwardVideoAudio;  // engine ABI 110
    VideoCallbacks callbacks;
    callbacks.progress = &progress_callback;
    callbacks.sink = &sink;
    callbacks.preview_format = req.preview_format;
    callbacks.sample_steps = req.sigmas.size() > 1
                                 ? static_cast<int>(req.sigmas.size()) - 1
                                 : std::max(1, req.steps);
    QNN_INFO("[dit] video %dx%dx%d fps=%d steps=%d %s vae_tile=%d/%.2f control=%d ref=%d",
             req.width, req.height, req.frames, req.fps, callbacks.sample_steps,
             continues ? "continued" : req.start_rgb.empty() ? "t2v" : "i2v", req.vae_tile_size,
             req.vae_tile_overlap, req.control_count, req.ref_rgb.empty() ? 0 : 1);
    const auto start = std::chrono::high_resolution_clock::now();
    const bool ok = api_->generate_video(
        ctx_, &params, &PipelineDit::forwardVideoProgress,
        &PipelineDit::forwardVideoPreview, &PipelineDit::forwardVideoFrame,
        &callbacks);
    if (!ok) {
      if (callbacks.pending) std::rethrow_exception(callbacks.pending);
      throw std::runtime_error(std::string("video generation failed: ") +
                               api_->last_error(ctx_));
    }
    VideoResult result;
    result.frames = callbacks.frames;
    result.width = callbacks.width;
    result.height = callbacks.height;
    result.generation_time_ms = static_cast<int>(
        std::chrono::duration_cast<std::chrono::milliseconds>(
            std::chrono::high_resolution_clock::now() - start)
            .count());
    result.first_step_time_ms = callbacks.first_step_ms;
    result.audio = std::move(callbacks.audio);
    result.audio_channels = callbacks.audio_channels;
    result.audio_sample_rate = callbacks.audio_sample_rate;
    return result;
  }

  GenerationResult generate(GenerationRequest &req,
                            const ProgressCallback &progress_callback) override {
    if (!ctx_ || !api_) throw std::runtime_error("DiT engine not initialized");
    if (supportsVideo())
      throw std::invalid_argument("this model makes videos: use /video");
    if (req.prompt.empty()) throw std::invalid_argument("Prompt empty");
    if (safety_interpreter_ && !safety_session_)
      throw std::runtime_error("SafetyChecker missing");
    if (req.img2img && !supportsImg2Img())
      throw std::runtime_error("img2img not available (disabled)");
    const size_t pixel_count =
        static_cast<size_t>(req.width) * static_cast<size_t>(req.height);
    if (req.img2img && req.img_data.size() != 3 * pixel_count)
      throw std::invalid_argument("Invalid img_data");
    if (req.has_mask &&
        (!req.img2img || req.mask_data_full.size() != 3 * pixel_count))
      throw std::invalid_argument("Invalid mask_data");
    if (!req.reference_images.empty() && !isNativeEditModel())
      throw std::invalid_argument(
          "native reference editing is not supported by this DiT model");

    api_->set_preview_interval(
        ctx_, req.show_diffusion_process ? req.show_diffusion_stride : 0);

    // img2img/inpaint arrives as planar float CHW in [-1,1]; the engine takes
    // packed RGB8, the same layout it hands back.
    std::vector<uint8_t> init_rgb;
    if (req.img2img && !req.img_data.empty())
      init_rgb = planarFloatToRgb(req.img_data, req.width, req.height);
    // RequestParser keeps the full-resolution mask as three identical CHW
    // planes for the built-in pipelines. stable-diffusion.cpp wants one
    // packed grayscale plane and performs its own model-specific latent
    // downsampling, which is important because these DiTs do not use the
    // built-in pipelines' four-channel latent layout.
    std::vector<uint8_t> mask_gray;
    if (req.has_mask)
      mask_gray = planarMaskToGray(req.mask_data_full, req.width, req.height);

    // FLUX.2 Klein and Qwen Image 2.1 are unified generation/edit models. Their
    // edit path consumes clean, separately VAE-encoded reference latents (and
    // Qwen also sends each reference through its VLM). The base image (already
    // cropped to the output canvas) is always reference 1, so prompts can name
    // it, followed by the user's extra references. A mask or a denoise strength
    // below 1 additionally starts sampling from the base as the init latent,
    // for a masked redraw or img2img; the reference copy is what keeps the
    // result consistent with the base, which the noised init alone cannot. At
    // strength 1 without a mask the init would be pure noise, so the base stays
    // reference-only and the full distilled schedule runs.
    const bool native_edit =
        isNativeEditModel() && (!req.reference_images.empty() || req.img2img);
    const bool edit_from_base =
        native_edit && req.img2img &&
        (req.has_mask || req.denoise_strength < 1.0f);
    std::vector<const uint8_t *> reference_ptrs;
    std::vector<int> reference_widths;
    std::vector<int> reference_heights;
    if (native_edit) {
      if (!init_rgb.empty()) {
        reference_ptrs.push_back(init_rgb.data());
        reference_widths.push_back(req.width);
        reference_heights.push_back(req.height);
      }
      for (const auto &ref : req.reference_images) {
        if (ref.rgb.empty() || ref.width <= 0 || ref.height <= 0)
          throw std::invalid_argument("Invalid reference image");
        reference_ptrs.push_back(ref.rgb.data());
        reference_widths.push_back(ref.width);
        reference_heights.push_back(ref.height);
      }
    }

    dit_gen_params params{};
    params.prompt = req.prompt.c_str();
    params.negative_prompt = req.negative_prompt.c_str();
    params.width = req.width;
    params.height = req.height;
    params.steps = req.steps;
    params.cfg_scale = req.cfg;
    params.guidance = kDistilledGuidance;
    params.seed = static_cast<int64_t>(req.seed);
    // nightmare (029): the node's sampler when it is one the engine knows by
    // name and we offer; Euler otherwise (every turbo DiT here is tuned for it).
    params.sample_method = ditSampleMethod(req.scheduler_type);
    const std::string schedule = ditSchedule(req.scheduler_type);
    params.scheduler = schedule.empty() ? nullptr : schedule.c_str();
    params.denoise_strength = req.denoise_strength;
    if ((!native_edit || edit_from_base) && !init_rgb.empty()) {
      params.init_image_rgb = init_rgb.data();
      params.init_width = req.width;
      params.init_height = req.height;
    }
    if (!mask_gray.empty()) {
      params.mask_image = mask_gray.data();
      params.mask_width = req.width;
      params.mask_height = req.height;
    }
    if (!reference_ptrs.empty()) {
      params.reference_images_rgb = reference_ptrs.data();
      params.reference_widths = reference_widths.data();
      params.reference_heights = reference_heights.data();
      params.reference_image_count = static_cast<int>(reference_ptrs.size());
    }
    // nightmare: the depth picture. The engine reads its weights at creation
    // (NM_ANIMA_CONTROL), so a launch without them fails this call by name.
    if (!req.dit_control_rgb.empty()) {
      params.control_image_rgb = req.dit_control_rgb.data();
      params.control_width = req.width;
      params.control_height = req.height;
      params.control_strength = req.control_strength;
      params.control_end = req.control_end;
      params.control_start = req.control_start;
    }
    params.scene_strength = req.scene_strength;
    params.scene_start = req.scene_start;
    params.scene_end = req.scene_end;
    // The engine only keeps POINTERS into these, so they have to outlive the
    // generate() call below -- the same reason reference_ptrs is declared out
    // here rather than inside the if.
    std::vector<const char *> lora_paths;
    std::vector<float> lora_multipliers;
    if (!req.loras.empty()) {
      lora_paths.reserve(req.loras.size());
      lora_multipliers.reserve(req.loras.size());
      for (const auto &lora : req.loras) {
        lora_paths.push_back(lora.path.c_str());
        lora_multipliers.push_back(lora.multiplier);
      }
      params.lora_paths = lora_paths.data();
      params.lora_multipliers = lora_multipliers.data();
      params.lora_count = static_cast<int>(lora_paths.size());
    }

    // Full-frame VAE scratch grows with pixel AREA; tile once past the point
    // where it stops fitting. Two corrections to the obvious test, both paid
    // for by an OOM on 2026-09-20 (a 1024x1024 edit with one 1024x1024
    // reference reaped the app as foreground TOP):
    //
    //  - the request may make SEVERAL VAE passes, not one. A reference is
    //    encoded, the init latent is encoded, and the result is decoded; an
    //    edit from a base is three passes plus the decode. The old test was
    //    tuned for a single full-frame decode, so a 1024x1024 edit sat under
    //    the threshold and took 1536 MB of VRAM and 524 MB of RAM per pass.
    //    Measured: 288 MB at 512x512, 1536 MB at 1024x1024.
    //
    //  - a REFERENCE is encoded at its own size, which the output resolution
    //    says nothing about. Testing req.width * req.height only meant a
    //    2048x2048 reference under a 512x512 canvas was never tiled.
    const long out_pixels = static_cast<long>(req.width) * req.height;
    // One pass per reference, one for the init latent, one for the decode.
    const size_t vae_passes = reference_ptrs.size() +
                              (params.init_image_rgb != nullptr ? 1u : 0u) + 1u;
    // The largest single image any pass will put through the VAE.
    long widest = out_pixels;
    for (size_t i = 0; i < reference_ptrs.size(); ++i) {
      widest = std::max(
          widest, static_cast<long>(reference_widths[i]) * reference_heights[i]);
    }
    long budget =
        vae_passes > 1 ? kTileAbovePixelsMultiPass : kTileAbovePixels;
    // ⚠⚠ …and a third for a phone under [kLowRamBytes], whose VAE may run on
    // the CPU (an 8 GB 8 Gen 1, SM8450 / v69, 2026-10-23): Anima's Wan VAE
    // decoding 768x704 full-frame took 3,964 MB of RAM and 602 s, and the app
    // was reaped at 768x768; 512x512 took 1,922 MB and lived. Tiles above
    // 512x512 keep every pass at that cost on such a phone.
    {
      const long pages = sysconf(_SC_PHYS_PAGES);
      const long page = sysconf(_SC_PAGE_SIZE);
      const long long ram = pages > 0 && page > 0
                                ? static_cast<long long>(pages) * page
                                : 0;
      if (ram > 0 && ram < kLowRamBytes)
        budget = std::min(budget, kTileAbovePixelsLowRam);
    }
    // ⚠⚠ …and a SIDE limit, for Qwen Image 2.1's Wan VAE: a full-frame pass
    // with a 1280 px side aborts the NPU (`dspqueue_read failed 0x2e`, 0.2 s
    // into the decode) at 768x1280 and 1280x768 alike, while 1024x1152 --
    // more pixels -- and 1152x1024 decode clean (S25 / v79, 2026-10-14; first
    // seen on a Xiaomi 8 Elite). Neither CONCAT nor CONV_2D_UPSCALE on the CPU
    // changed it. Tiles keep every side the VAE sees under the limit.
    int longest_side = std::max(req.width, req.height);
    for (size_t i = 0; i < reference_ptrs.size(); ++i) {
      longest_side = std::max(
          longest_side, std::max(reference_widths[i], reference_heights[i]));
    }
    const bool side_limited = kind_ == DIT_MODEL_QWEN_IMAGE_2_1 &&
                              longest_side > kMaxFullFrameSideQwen;
    const bool tiled =
        vae_tile_size_ > 0 && (widest > budget || side_limited);
    // ⚠⚠ The tile is in LATENT pixels, and Qwen Image 2.1's VAE compresses 16x where
    // FLUX's does 8x: the same 64 was a 512 px tile for FLUX and a 1024 px one for
    // Qwen, which covered a whole 896x1024 edit as ONE tile and needed 3507 MB on the
    // NPU against an 8 Gen 3's 2816 MB budget (a vivo SM8650, 2026-10-15: 351 s of
    // sampling, then the decode failed). Halved for Qwen: 512 px for every family.
    // ⚠⚠ nightmare (053): Fibo 2.0 Edit has a 16x VAE latent too (the FLUX.2 VAE, launched as krea2 so its kind is
    // Z-Image's), and 64 covered a 960x1280 reference as ONE tile ("VAE Tile size: 60x80, num tiles 1, 1"): an
    // 1,800 MB encode buffer on the NPU, the 1.78 GB that failed to map on a real 8 Gen 3 (S25 forced to v75,
    // 2026-11-04). The app knows the family, so it names the tile: NM_VAE_TILE_LATENT, latent px, at launch.
    static const int env_tile = [] {
      const char *e = std::getenv("NM_VAE_TILE_LATENT");
      return e ? std::atoi(e) : 0;
    }();
    const int tile_latent =
        env_tile > 0 ? env_tile
        : kind_ == DIT_MODEL_QWEN_IMAGE_2_1 ? std::max(1, vae_tile_size_ / 2) : vae_tile_size_;
    if (tiled) {
      params.vae_tile_size = tile_latent;
      params.vae_tile_overlap = 0.25f;
    }
    // ⚠⚠ Says the decision out loud. The buffer sizes in the log are the
    // only other evidence of it, and reading "1536 MB" tells you nothing about
    // WHY: whether the test was not met, the knob was zero, or the engine
    // ignored it. One line here settles which, and this file has already cost
    // a day to theories that a log line would have ended.
    QNN_INFO("[dit] vae: passes=%zu widest=%ldpx budget=%ldpx side=%d tile_size=%d -> %s",
             vae_passes, widest, budget, longest_side, tile_latent,
             tiled ? (side_limited && widest <= budget ? "TILED (side)" : "TILED")
                   : "full-frame");

    // One slot per VAE encode before sampling: every reference, plus the
    // init latent for img2img/inpaint.
    const int pre_sample_steps =
        static_cast<int>(reference_ptrs.size()) +
        (params.init_image_rgb != nullptr ? 1 : 0);
    Callbacks callbacks{&req, &progress_callback, nullptr, {}, 0, DitStepCount{},
                        native_edit && params.init_image_rgb == nullptr,
                        pre_sample_steps};
    // dit/116's mossrun reports a short pack's steps scaled (DitStepCount.hpp).
    {
      const char *moss = std::getenv("NM_MOSS_EXTERN");
      callbacks.count.jumps = moss != nullptr && moss[0] != '\0';
    }
    callbacks.can_finish = finish_ != nullptr;
    const auto start = std::chrono::high_resolution_clock::now();

    // RGB8, or RGBA8 for Qwen Image 2.1, whose VAE carries a native alpha
    // channel. The alpha travels to the app inside the PNG.
    uint8_t *out_image = nullptr;
    int out_width = 0;
    int out_height = 0;
    int out_channels = 0;
    // ⭐ A cap on a REFERENCE's encode, per request (engine dit/021 reads
    // DIT_REF_MAX_PIXELS on every generate). The app passes NM_REF_CAP_PIXELS at
    // launch below HTP v79, where a 1 MP reference's tokens put one DiT block just
    // over the budget (GitHub #35). ⚠ Only when the user wired a reference: an
    // edit's base is reference #1 too, and alone it fits, so it keeps its pixels.
    {
      static const char *cap = std::getenv("NM_REF_CAP_PIXELS");
      if (cap && cap[0] && native_edit && !req.reference_images.empty())
        setenv("DIT_REF_MAX_PIXELS", cap, 1);
      else
        unsetenv("DIT_REF_MAX_PIXELS");
    }
    const bool ok = api_->generate(ctx_, &params, &PipelineDit::forwardProgress,
                                   &PipelineDit::forwardPreview, &callbacks,
                                   &out_image, &out_width, &out_height,
                                   &out_channels);
    if (!ok) {
      // A progress callback that threw (client hung up) is reported by the
      // engine as a cancellation; rethrow the original so /generate answers
      // with the real reason.
      if (callbacks.pending) std::rethrow_exception(callbacks.pending);
      throw std::runtime_error(std::string("DiT generation failed: ") +
                               api_->last_error(ctx_));
    }

    const auto total = std::chrono::duration_cast<std::chrono::milliseconds>(
                           std::chrono::high_resolution_clock::now() - start)
                           .count();

    if (out_channels != 3 && out_channels != 4) {
      api_->free_image(out_image);
      throw std::runtime_error("DiT returned unsupported channel count: " +
                               std::to_string(out_channels));
    }
    GenerationResult result;
    result.image_data.assign(
        out_image, out_image + static_cast<size_t>(out_width) * out_height *
                                     out_channels);
    api_->free_image(out_image);
    if (req.has_mask && req.user_supplied_mask) {
      if (out_width != req.width || out_height != req.height)
        throw std::runtime_error("DiT inpaint output size mismatch");
      blendInpaintResult(result.image_data, out_channels, req);
    }
    // nightmare-mobile: upstream calls applySafetyChecker() here (its
    // b33dafc), which this fork predates. This app never passes
    // --safety_checker, so there is no filter build to keep honest.
    result.width = out_width;
    result.height = out_height;
    result.channels = out_channels;
    result.generation_time_ms = static_cast<int>(total);
    result.first_step_time_ms = callbacks.first_step_ms;
    if (finish_ != nullptr && (result.finished_at = finished_at_()) > 0)
      result.steps_planned = callbacks.count.steps;
    return result;
  }

 protected:
  bool canSkipUncond() const override { return false; }
  bool previewSupported() const override { return true; }

  // The base class drives these from its own denoising loop, which generate()
  // replaces entirely. Reaching one means a caller went around the override,
  // so fail loudly rather than pretend to encode or decode anything.
  void encodeText(const ProcessedPromptPair &, bool, bool,
                  Conditioning &) override {
    throw std::logic_error("DiT engine owns text encoding");
  }
  void vaeEncode(const GenerationRequest &, const float *, float *,
                 float *) override {
    throw std::logic_error("DiT engine owns the VAE encoder");
  }
  void vaeDecode(const GenerationRequest &, const float *, float *) override {
    throw std::logic_error("DiT engine owns the VAE decoder");
  }
  void runUnetStep(const GenerationRequest &, const float *, float, bool,
                   Conditioning &, float *) override {
    throw std::logic_error("DiT engine owns the denoising loop");
  }

 private:
  // Used by guidance-distilled DiTs; Qwen ignores this field. Qwen's default
  // CFG scale is 1, which keeps sampling conditional-only.
  static constexpr float kDistilledGuidance = 3.5f;
  // 1536x1536 still decodes whole on the devices this runs on; 2048 does not.
  static constexpr long kTileAbovePixels = 1536L * 1536L;
  // ⚠ The multi-pass budget, just above 512x512: that size was reliable all
  // day at 288 MB a pass, and 1024x1024 at 1536 MB a pass was not. A request
  // that runs the VAE more than once uses this instead.
  static constexpr long kTileAbovePixelsMultiPass = 640L * 640L;
  // ⚠ Below 10 GiB (an 8 GB phone reports ~7.5): tile above 512x512, the
  // largest full-frame decode measured alive on one (see generate()).
  static constexpr long long kLowRamBytes = 10LL << 30;
  static constexpr long kTileAbovePixelsLowRam = 512L * 512L;
  // ⚠ Qwen Image 2.1's Wan VAE, full frame: 1152 measured clean, 1280 aborts
  // the NPU (see the tiling decision in generate()). 1216 untried.
  static constexpr int kMaxFullFrameSideQwen = 1152;

  bool isNativeEditModel() const {
    // nightmare (046): an own-files (krea2-type) model the app launched as an
    // edit model -- MOSS-Image with an edit LoRA, whose references the engine
    // takes through its per-model preset (dit/047, dit/048) -- edits like
    // Klein: the base picture is reference 1, and the schedule runs whole.
    static const bool env_edit = [] {
      const char *e = std::getenv("NM_DIT_NATIVE_EDIT");
      return e != nullptr && e[0] == '1';
    }();
    // nightmare (049): an own-files model with a vision tower is Fibo 2.0 Edit (dit/056), an editor.
    return kind_ == DIT_MODEL_FLUX2_KLEIN ||
           kind_ == DIT_MODEL_QWEN_IMAGE_2_1 ||
           ((env_edit || !llm_vision_path_.empty()) && kind_ == DIT_MODEL_Z_IMAGE);
  }

  struct Callbacks {
    GenerationRequest *req;
    const ProgressCallback *progress;
    std::exception_ptr pending;
    std::string preview_b64;
    int first_step_ms = 0;
    // The sampler's steps, told from the loader's and the VAE's callbacks
    // (DitStepCount.hpp, TG-052). The engine marks model loading and VAE work
    // outside sampling with total_steps=0; a streamed segment inside it is not.
    DitStepCount count;
    bool full_sampling_schedule = false;
    int pre_sample_steps = 0;
    // The engine can end a picture early and keep it.
    bool can_finish = false;
  };

  struct VideoCallbacks {
    const ProgressCallback *progress = nullptr;
    const FrameSink *sink = nullptr;
    std::exception_ptr pending;
    std::string preview_format;
    std::string preview_b64;
    int first_step_ms = 0;
    int sample_steps = 1;
    int sampled_steps = 0;
    int frames = 0;
    int width = 0;
    int height = 0;
    std::vector<float> audio;
    int audio_channels = 0;
    int audio_sample_rate = 0;
  };

  // nightmare (050): the engine hands the soundtrack over once, before the frames (ABI 110); kept for the endpoint.
  static void forwardVideoAudio(const float *samples, uint64_t sample_count,
                                int channels, int sample_rate, void *user_data) {
    auto *cb = static_cast<VideoCallbacks *>(user_data);
    if (!samples || channels <= 0 || sample_count == 0) return;
    cb->audio.assign(samples, samples + sample_count * static_cast<uint64_t>(channels));
    cb->audio_channels = channels;
    cb->audio_sample_rate = sample_rate;
  }

  // Sampling steps, then one slot for the decode, which finishes when the
  // first frame arrives.
  static bool forwardVideoProgress(int step, int total_steps,
                                   float step_seconds, void *user_data) {
    auto *cb = static_cast<VideoCallbacks *>(user_data);
    if (total_steps > 0) {
      cb->sampled_steps =
          std::max(cb->sampled_steps, std::clamp(step, 0, total_steps));
      if (step == 1)
        cb->first_step_ms = static_cast<int>(step_seconds * 1000.0f);
    }
    try {
      (*cb->progress)(cb->sampled_steps, cb->sample_steps + 1,
                      cb->preview_b64);
      cb->preview_b64.clear();
      return true;
    } catch (...) {
      cb->pending = std::current_exception();
      return false;
    }
  }

  static void forwardVideoPreview(int, const uint8_t *rgb, int width,
                                  int height, void *user_data) {
    auto *cb = static_cast<VideoCallbacks *>(user_data);
    if (!rgb || width <= 0 || height <= 0) return;
    std::vector<uint8_t> data(
        rgb, rgb + static_cast<size_t>(width) * height * 3);
    data = cb->preview_format == "png" ? encodePNG(data, width, height)
                                       : encodeJPEG(data, width, height, 75);
    cb->preview_b64 = base64_encode(std::string(data.begin(), data.end()));
  }

  static bool forwardVideoFrame(int index, int count, const uint8_t *rgb,
                                int width, int height, void *user_data) {
    auto *cb = static_cast<VideoCallbacks *>(user_data);
    try {
      (*cb->sink)(index, count, rgb, width, height);
      cb->frames = index + 1;
      cb->width = width;
      cb->height = height;
      if (index == 0)
        (*cb->progress)(cb->sample_steps + 1, cb->sample_steps + 1, "");
      return true;
    } catch (...) {
      cb->pending = std::current_exception();
      return false;
    }
  }

  static std::vector<uint8_t> planarFloatToRgb(const std::vector<float> &planar,
                                               int width, int height) {
    const size_t plane = static_cast<size_t>(width) * height;
    if (planar.size() < plane * 3) return {};
    std::vector<uint8_t> rgb(plane * 3);
    for (size_t i = 0; i < plane; ++i) {
      for (int c = 0; c < 3; ++c) {
        rgb[i * 3 + c] = byteFromSigned(planar[c * plane + i]);
      }
    }
    return rgb;
  }

  static std::vector<uint8_t> planarMaskToGray(
      const std::vector<float> &planar, int width, int height) {
    const size_t plane = static_cast<size_t>(width) * height;
    if (planar.size() < plane) return {};
    std::vector<uint8_t> gray(plane);
    for (size_t i = 0; i < plane; ++i) {
      const float v = std::clamp(planar[i], 0.0f, 1.0f) * 255.0f;
      gray[i] = static_cast<uint8_t>(std::lround(v));
    }
    return gray;
  }

  // Latent masking keeps the unpainted region structurally fixed, but a VAE
  // encode/decode round trip still changes its pixels slightly. Match the
  // built-in pipelines by blending the decoded result against the exact input
  // image before returning it to previews/history/export.
  static void blendInpaintResult(std::vector<uint8_t> &pixels, int channels,
                                 const GenerationRequest &req) {
    const int width = req.width;
    const int height = req.height;
    const size_t plane = static_cast<size_t>(width) * height;
    if ((channels != 3 && channels != 4) ||
        pixels.size() != static_cast<size_t>(channels) * plane ||
        req.img_data.size() != 3 * plane ||
        req.mask_data_full.size() != 3 * plane)
      throw std::invalid_argument("Invalid DiT inpaint buffers");

    std::vector<int> shape = {3, height, width};
    xt::xarray<float> generated = xt::zeros<float>(shape);
    xt::xarray<float> original = xt::zeros<float>(shape);
    xt::xarray<float> mask = xt::zeros<float>(shape);
    std::copy(req.img_data.begin(), req.img_data.end(), original.begin());
    std::copy(req.mask_data_full.begin(), req.mask_data_full.end(),
              mask.begin());
    for (size_t i = 0; i < plane; ++i) {
      const int y = static_cast<int>(i / width);
      const int x = static_cast<int>(i % width);
      for (int c = 0; c < 3; ++c)
        generated(c, y, x) =
            static_cast<float>(pixels[i * channels + c]) / 127.5f - 1.0f;
    }

    auto blended = laplacianPyramidBlend(original, generated, mask);

    for (size_t i = 0; i < plane; ++i) {
      const int y = static_cast<int>(i / width);
      const int x = static_cast<int>(i % width);
      for (int c = 0; c < 3; ++c) {
        pixels[i * channels + c] = byteFromSigned(blended(c, y, x));
      }
      // Outside the mask the original shows through, so it is opaque there.
      if (channels == 4) {
        const float mask_value =
            std::clamp(req.mask_data_full[i], 0.0f, 1.0f);
        const float alpha = mask_value * pixels[i * 4 + 3] +
                            (1.0f - mask_value) * 255.0f;
        pixels[i * 4 + 3] = byteFrom255(alpha);
      }
    }
  }

  static bool forwardProgress(int step, int total_steps, float step_seconds,
                              void *user_data) {
    auto *cb = static_cast<Callbacks *>(user_data);

    // img2img/inpaint first encodes the source image, so reserve one slot
    // before sampling. Every mode reserves the last slot for VAE decode. Most
    // importantly, use the *effective* step count reported by the engine:
    // denoise strength trims a 4-step Klein request to only 1-3 sampling steps
    // (image.cpp: t_enc = floor(steps * strength), one less at full strength,
    // and t_enc + 1 sampling steps).
    const int expected_steps =
        cb->full_sampling_schedule || !cb->req->img2img ||
                cb->req->denoise_strength >= 1.0f
            ? std::max(1, cb->req->steps)
            : std::clamp(
                  static_cast<int>(cb->req->steps *
                                   cb->req->denoise_strength) +
                      1,
                  1, std::max(1, cb->req->steps));

    // Only the SAMPLER moves the bar. The engine's one progress callback also
    // carries the VAE's tiles (tiling.cpp: 0..n tiles) and the loader's tensor
    // counts, and a tiled reference encode reported 3 of 3 "steps" before
    // sampling began: the bar jumped to 85% in seconds and sat there for the
    // whole render (2026-10-23, Klein 4B and 9B at 576x1024). So a callback
    // counts only when its total is the sampling schedule's own length, and
    // only as the NEXT step: a streamed segment of that many tensors jumps
    // there at once (DitStepCount.hpp, TG-052).
    if (cb->count.offer(step, total_steps, expected_steps, cb->req->steps) &&
        step == 1)
      cb->first_step_ms = static_cast<int>(step_seconds * 1000.0f);
    const int sample_steps =
        cb->count.steps > 0 ? cb->count.steps : expected_steps;
    const int pre_sample = cb->pre_sample_steps;
    const int scale = pre_sample + sample_steps + 1;
    const int reported = cb->count.started
                             ? pre_sample + cb->count.sampled
                             : 0;

    try {
      cb->req->finish_offered = cb->can_finish && cb->count.worthFinishing();
      (*cb->progress)(reported, scale, cb->preview_b64);
      cb->preview_b64.clear();
      return true;
    } catch (...) {
      // The core signals a dropped client by throwing out of the callback;
      // that cannot cross the C ABI, so park it and ask the engine to stop.
      cb->pending = std::current_exception();
      return false;
    }
  }

  static void forwardPreview(int, const uint8_t *rgb, int width, int height,
                             void *user_data) {
    auto *cb = static_cast<Callbacks *>(user_data);
    if (!rgb || width <= 0 || height <= 0) return;
    std::vector<uint8_t> data(
        rgb, rgb + static_cast<size_t>(width) * height * 3);
    if (cb->req->preview_format == "jpeg") {
      data = encodeJPEG(data, width, height, 75);
    } else if (cb->req->preview_format == "png") {
      data = encodePNG(data, width, height);
    }
    cb->preview_b64 = base64_encode(std::string(data.begin(), data.end()));
  }

  static void forwardLog(int level, const char *text, void *) {
    if (level >= 3) {
      QNN_ERROR("[dit] %s", text);
    } else {
      QNN_INFO("[dit] %s", text);
    }
  }

  const std::string engine_path_;
  const std::string diffusion_model_path_;
  const std::string llm_path_;
  const std::string llm_vision_path_;
  const std::string vae_path_;
  const dit_model_kind kind_;
  const std::string backend_;
  const std::string params_backend_;
  const int lora_apply_mode_;
  const int n_threads_;
  const int vae_tile_size_;
  const bool img2img_enabled_;
  const std::string t5xxl_path_;
  const std::string taesd_path_;
  const std::string audio_vae_path_;

  void *handle_ = nullptr;
  dit_engine_finish_fn finish_ = nullptr;
  dit_engine_finished_at_fn finished_at_ = nullptr;
  const dit_engine_api *api_ = nullptr;
  int engine_abi_ = 0;  // nightmare (062): the interface the engine answered to, 0 for the oldest
  bool continues_ = false;  // nightmare (060): the engine answered to ABI 113
  dit_ctx *ctx_ = nullptr;
};

#endif  // PIPELINEDIT_HPP
