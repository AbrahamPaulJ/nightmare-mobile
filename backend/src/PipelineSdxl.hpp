#ifndef PIPELINESDXL_HPP
#define PIPELINESDXL_HPP

#include <MNN/Interpreter.hpp>
#include <algorithm>
#include <cstdint>
#include <filesystem>
#include <fstream>
#include <iterator>
#include <vector>
#include <cstdlib>
#include <memory>
#include <stdexcept>
#include <string>

#include "Config.hpp"
#include "MnnUtils.hpp"
#include "PipelineQnn.hpp"

// sdxl: QNN (HTP) UNet/VAE at a fixed 1024x1024, dual MNN CLIP encoders
// (CLIP-L + CLIP-G) with pooled output, plus SDXL micro-conditioning
// (time_ids). In lowram mode every stage model is loaded right before use and
// released right after, trading latency for peak memory.
class PipelineSdxl : public PipelineQnn {
 public:
  PipelineSdxl(TextEncoder &text_encoder, const std::string &model_dir,
               std::string clip_path, std::string clip2_path,
               std::string unet_path, std::string vae_decoder_path,
               std::string vae_encoder_path, bool use_v_pred, bool lowram)
      : PipelineQnn(text_encoder, model_dir, /*sdxl=*/true, use_v_pred),
        clip_path_(std::move(clip_path)),
        clip2_path_(std::move(clip2_path)),
        unet_path_(std::move(unet_path)),
        vae_decoder_path_(std::move(vae_decoder_path)),
        vae_encoder_path_(std::move(vae_encoder_path)),
        lowram_(lowram),
        long_seq_(readLongContext(model_dir)),
        tpl_inpaint_(readSwapFeature(model_dir, "inp")),
        tpl_control_(readSwapFeature(model_dir, "cn")) {
    if (long_seq_)
      QNN_INFO("SDXL long context: %d_masked_v1 (%dx77 tokens + mask)",
               long_seq_, long_seq_ / 77);
    if (tpl_inpaint_)
      QNN_INFO("SDXL Swap inpaint branch: mask + masked_latent fed per render");
    if (tpl_control_)
      QNN_INFO("SDXL Swap ControlNet: res_0..9 fed per step (023)");
  }

  ~PipelineSdxl() override { releaseClips(); }

  bool initialize() override {
    if (lowram_) {
      QNN_INFO(
          "[lowram] SDXL low-RAM mode: skipping pre-load of CLIP/UNET/VAE "
          "models");
      return true;
    }

    try {
      loadClipsIfNeeded();
    } catch (const std::exception &e) {
      QNN_ERROR("%s", e.what());
      return false;
    }
    QNN_INFO("Persistent SDXL MNN CLIP1/CLIP2 sessions created.");

    unet_ = qnn_runtime::createModel(unet_path_, "unet");
    if (!unet_) {
      QNN_ERROR("Failed create QNN UNET model.");
      return false;
    }
    vae_decoder_ = qnn_runtime::createModel(vae_decoder_path_, "vae_decoder");
    if (!vae_decoder_) {
      QNN_ERROR("Failed create QNN VAE Decoder model.");
      return false;
    }
    if (!vae_encoder_path_.empty()) {
      vae_encoder_ = qnn_runtime::createModel(vae_encoder_path_, "vae_encoder");
      if (!vae_encoder_) QNN_WARN("Failed create QNN VAE Enc model.");
    } else {
      QNN_INFO("img2img disabled: VAE encoder not loaded");
    }

    // Probe mode: getProperty(MAX_SPILLFILL_BUFFER_SIZE) returns 0 on this HTP
    // version and pre-2.35 binaries carry no metadata, so the only way to learn
    // each model's real spill-fill need is the backend's own validation error.
    // Register each context as its own group head with a 1-byte budget:
    // creation fails and the backend logs "...is smaller than required
    // spill-fill size N" for each. Read those N from logcat, take the max, then
    // set LOCALDREAM_SDXL_SPILL_FILL_BYTES to it and unset the probe var.
    if (getenv("LOCALDREAM_SDXL_SPILL_FILL_PROBE")) {
      QNN_INFO(
          "[spill-fill] PROBE: forcing each context to log its required size; "
          "generation will NOT run this launch");
      unet_->setSpillFillGroup(1, nullptr);
      qnn_runtime::initializeApp("UNET", unet_);
      vae_decoder_->setSpillFillGroup(1, nullptr);
      qnn_runtime::initializeApp("VAEDecoder", vae_decoder_);
      if (vae_encoder_) {
        vae_encoder_->setSpillFillGroup(1, nullptr);
        qnn_runtime::initializeApp("VAEEncoder", vae_encoder_);
      }
      QNN_INFO(
          "[spill-fill] PROBE done; grep logcat for 'required spill-fill "
          "size'");
      return false;
    }

    // Non-lowram keeps UNet + VAE decoder (+ encoder) resident together but
    // they execute strictly in sequence, never concurrently. Register all three
    // QNN contexts into one group so they share a single HTP spill-fill scratch
    // buffer instead of each reserving its own multi-GB allocation. UNet is the
    // group head (created first, destroyed last); the VAEs reference its
    // handle. Size comes from the env var because pre-2.35 binaries don't carry
    // it.
    const uint64_t sf_bytes = spillFillGroupBytes();
    Qnn_ContextHandle_t group_head = nullptr;
    if (sf_bytes)
      QNN_INFO("[spill-fill] SDXL context group sharing enabled: %llu bytes",
               (unsigned long long)sf_bytes);

    unet_->setSpillFillGroup(sf_bytes, nullptr);
    if (qnn_runtime::initializeApp("UNET", unet_) != EXIT_SUCCESS) return false;
    if (sf_bytes) group_head = unet_->getContextHandle();
    logSpillFill("UNET", unet_);

    vae_decoder_->setSpillFillGroup(sf_bytes, group_head);
    if (qnn_runtime::initializeApp("VAEDecoder", vae_decoder_) != EXIT_SUCCESS)
      return false;
    logSpillFill("VAEDecoder", vae_decoder_);

    if (vae_encoder_) {
      vae_encoder_->setSpillFillGroup(sf_bytes, group_head);
      if (qnn_runtime::initializeApp("VAEEncoder", vae_encoder_) !=
          EXIT_SUCCESS)
        return false;
      logSpillFill("VAEEncoder", vae_encoder_);
    }
    return true;
  }

  bool supportsImg2Img() const override {
    return lowram_ ? !vae_encoder_path_.empty() : vae_encoder_ != nullptr;
  }

 protected:
  // Per-stage decode previews would force a VAE decoder load/release per
  // step in lowram mode; disable them there.
  bool previewSupported() const override { return !lowram_; }
  // Normal SDXL generation is exactly 1024 so tiling never triggers there;
  // only ultrafix inputs exceed the fixed graph size.
  bool vaeTilingSupported() const override { return true; }
  int vaeTilePixelSize() const override { return 1024; }

  // N for an npuforge `N_masked_v1` UNet (231 = 3 chunks, the SDXL Swap v2
  // template's 462 = 6), else xororz's 77. Every buffer (Conditioning, the
  // prompt cache, the /encode_text handle) is sized from this, so the whole
  // pipeline follows it.
  int textSeqLen() const override { return long_seq_ ? long_seq_ : 77; }

  // ⭐⭐ An SDXL Swap conversion with the Inpaint chip (patch 020) is an
  // inpainting model: /sample then hands it the picture and mask (main.cpp)
  // and beginDenoise feeds them to the UNet's `mask` / `masked_latent`
  // inputs, as 017 does for SD 1.5. Before 020 they were dropped here and
  // 018 zero-filled both inputs -- mask 0 tells the model "nothing to repaint,
  // and the picture is a blank latent", so the hole came back muddy and
  // ignored the prompt (Illustrious XL, reported 2026-10-05).
  bool isInpaintModel() const override { return tpl_inpaint_; }

  // ⭐ An SDXL Swap conversion that kept ControlNet (023): `/generate` and
  // `/sample` then accept `control_image` (1024) + `control_strength` +
  // `controlnet` (the path of an SDXL ControlNet context). From
  // swap_features.json, as inpaint: in --lowram the UNet is not loaded yet.
  bool isControlNet() const override { return tpl_control_; }

  void encodeText(const ProcessedPromptPair &prompts, bool need_negative,
                  bool need_positive, Conditioning &cond) override {
    // ⚠⚠ nightmare (032): a new prompt starts a new render, so in lowram the previous
    // render's stage models go FIRST. /generate releases them on exit
    // (releaseTransientModels); the app's op surface (/encode_text, /sample,
    // /vae_decode) never calls it, so the UNet and the VAE decoder stayed mapped
    // and the next render loaded its text encoder beside them. On a 12 GB 8 Gen 3
    // (S24 Ultra, 2026-10-15) every SECOND render back to back rebooted the phone
    // or got the app closed, from 3.6 GB free; Local Dream (/generate) never did.
    if (lowram_) {
      if (controlnet_) releaseControlNet();
      if (unet_) {
        unet_.reset();
        QNN_INFO("[lowram] SDXL UNET released");
      }
      releaseVaeDecoder();
      releaseVaeEncoder();
      loadClipsIfNeeded();
    }
    if (!clip_interpreter_ || !clip2_interpreter_)
      throw std::runtime_error("SDXL CLIP interpreters not initialized!");

    if (long_seq_) {
      if (need_negative)
        runChunkedClip(prompts.negative_embeddings,
                       prompts.negative_embeddings_2, prompts.ids.data(),
                       cond.negHidden(), cond.negPooled(), prompts, 0);
      if (need_positive)
        runChunkedClip(prompts.positive_embeddings,
                       prompts.positive_embeddings_2,
                       prompts.ids.data() + long_seq_, cond.posHidden(),
                       cond.posPooled(), prompts, (size_t)long_seq_ / 77);
      if (lowram_) releaseClips();
      return;
    }

    if (need_negative) {
      runDualClip(prompts.negative_embeddings, prompts.negative_embeddings_2,
                  prompts.ids.data(), cond.negHidden(), cond.negPooled(),
                  prompts.eosOf(0));
    }
    if (need_positive) {
      runDualClip(prompts.positive_embeddings, prompts.positive_embeddings_2,
                  prompts.ids.data() + 77, cond.posHidden(), cond.posPooled(),
                  prompts.eosOf(1));
    }

    if (lowram_) releaseClips();
  }

  // Lowram model lifetimes are stage-scoped, not call-scoped: a stage model
  // loads on first use and is released only when the next stage needs the
  // memory (or by releaseTransientModels on exit). Tiled ultrafix passes
  // call vaeEncode/vaeDecode/runUnetStep dozens of times per stage, so a
  // per-call load/release would reload a multi-GB model once per tile.
  void vaeEncode(const GenerationRequest &, const float *image, float *mean,
                 float *std_dev) override {
    if (lowram_) loadVaeEncoderIfNeeded();
    if (!vae_encoder_) throw std::runtime_error("QNN VAE Enc missing");
    if (StatusCode::SUCCESS != vae_encoder_->executeVaeEncoderGraphsSDXL(
                                   const_cast<float *>(image), mean, std_dev))
      throw std::runtime_error("QNN VAE enc SDXL exec failed");
  }

  // nightmare (065). A v-prediction model answers with something else than the noise: only its input counts there.
  NoiseRange noiseRange(start_noise::Range &r) override {
    if (!unet_) return NoiseRange::None;
    if (unet_->noiseRange(!use_v_pred_, r)) return NoiseRange::Known;
    return use_v_pred_ ? NoiseRange::None : NoiseRange::Measure;
  }

  void beginDenoise(const GenerationRequest &req) override {
    // ⚠ FIRST: the masked-image latent needs the VAE encoder, and lowram
    // releases the encoder below before the UNet loads (never both held).
    if (tpl_inpaint_) prepareInpaintConditioning(req);
    if (lowram_ && !unet_) {
      // The encode stage is over once the UNet is needed; never hold both.
      releaseVaeEncoder();
      // ⚠⚠ Nor the DECODER (027). releaseTransientModels() frees it only when
      // generate() exits, and the app's op surface decodes through /vae_decode,
      // which never does: so the previous render's decoder was still mapped when
      // the next /sample loaded the UNet. On a v75 phone (S24 Ultra, GitHub #11)
      // the UNet's 2.9 GB estimate no longer fit the first session and QNN could
      // not open a second one (unsigned PD unsupported): every SECOND SDXL render
      // failed "Failed init QNN model: unet". Local Dream calls /generate, so it
      // never held both.
      releaseVaeDecoder();
      unet_ = qnn_runtime::createAndInitModel(unet_path_, "unet");
      QNN_INFO("[lowram] SDXL UNET loaded");
      ip_bound_ = -1;  // 024: a fresh UNet has no IP side bound
    }
    // npuforge's SDXL Swap template (patch 018): LoRA per request, exactly as
    // PipelineSd15Npu does it (015). A model without LoRA inputs refuses one.
    // ControlNet (023): the hint as NCHW once per request; the ControlNet runs
    // per step in runUnetStep.
    control_nchw_.clear();
    if (tpl_control_ && !req.control_image_data.empty()) {
      if (!unet_ || !unet_->hasInput("res_0"))
        throw std::runtime_error(
            "swap_features.json lists \"cn\" but the UNet has no res_0..9 "
            "inputs");
      const size_t plane = (size_t)req.width * req.height;
      if (req.control_image_data.size() != 3 * plane)
        throw std::invalid_argument("control_image: expected 3 x " +
                                    std::to_string(plane) + " values");
      control_nchw_.resize(3 * plane);
      for (size_t i = 0; i < plane; ++i)
        for (size_t c = 0; c < 3; ++c)
          control_nchw_[c * plane + i] = req.control_image_data[i * 3 + c];
      loadControlNet(req.controlnet_path);
    }
    if (unet_ && unet_->hasInput("lora_S"))
      unet_->setLora(req.lora_dir, req.lora_strength);
    else if (!req.lora_dir.empty())
      throw std::invalid_argument("'lora_dir': this model has no LoRA inputs");
    // IP-Adapter (024 = 016 on SDXL): ipk_<j> / ipv_<j> per attn2 layer (70),
    // found once the UNet is loaded (in --lowram that is only now). The
    // request's `ip_dir` holds pos/ and neg/ K/V; no ip_dir = zeros.
    if (unet_ && ip_inputs_.empty()) discoverIp();
    if (!ip_inputs_.empty())
      loadIp(req.ip_dir);
    else if (!req.ip_dir.empty())
      throw std::invalid_argument(
          "'ip_dir': this model has no IP-Adapter inputs");
    // Both CFG passes read the same two planes; QnnModel quantizes each into
    // its input once per request.
    if (tpl_inpaint_) {
      if (!unet_ || !unet_->hasInput("mask") ||
          !unet_->hasInput("masked_latent"))
        throw std::runtime_error(
            "swap_features.json lists \"inp\" but the UNet has no "
            "mask / masked_latent inputs");
      unet_->setExtraInput("mask", mask_lat_);
      unet_->setExtraInput("masked_latent", masked_lat_);
    }
  }

  void runUnetStep(const GenerationRequest &req, const float *latents_batch2,
                   float timestep, bool skip_uncond, Conditioning &cond,
                   float *out_batch2) override {
    if (!unet_) throw std::runtime_error("QNN UNET missing");

    const int single_latent_size = 1 * 4 * sample_width * sample_height;
    const int ts = static_cast<int>(timestep);
    float *latents_in = const_cast<float *>(latents_batch2);
    float *time_ids = cond.time_ids.data();

    // ControlNet (023): one pass per step on the positive side (latent,
    // first 77 tokens, pooled, time ids), its 10 residuals scaled by
    // control_strength and shared by both CFG passes -- 015's convention.
    // No hint: the residuals return to zero (the identity) once.
    if (tpl_control_) {
      if (!control_nchw_.empty()) {
        const auto t0 = std::chrono::steady_clock::now();
        if (StatusCode::SUCCESS !=
            controlnet_->executeSdxlControlnet(
                latents_in + single_latent_size, timestep, cond.posHidden(),
                cond.posPooled(), time_ids + 6, control_nchw_.data(),
                residuals_))
          throw std::runtime_error("QNN SDXL controlnet exec failed");
        for (size_t i = 0; i < residuals_.size(); ++i) {
          std::vector<float> r = residuals_[i];
          if (req.control_strength != 1.0f)
            for (auto &v : r) v *= req.control_strength;
          unet_->setExtraInput("res_" + std::to_string(i), std::move(r));
        }
        residuals_set_ = true;
        QNN_INFO("SDXL controlnet step %.0f ms",
                 std::chrono::duration<double, std::milli>(
                     std::chrono::steady_clock::now() - t0)
                     .count());
      } else if (residuals_set_) {
        for (size_t i = 0; i < residuals_.size(); ++i)
          unet_->setExtraInput("res_" + std::to_string(i),
                               std::vector<float>(residuals_[i].size(), 0.0f));
        residuals_set_ = false;
      }
    }

    if (long_seq_) {
      std::vector<float> neg_mask = chunkMask(cond.negHidden());
      std::vector<float> pos_mask = chunkMask(cond.posHidden());
      // ⚠⚠ 016's rule: the uncond pass gets the zeros-image K/V (neg/), the
      // cond pass the reference's -- sharing them cancels the IP effect.
      if (!skip_uncond) bindIp(ip_neg_, 0);
      if (!skip_uncond &&
          StatusCode::SUCCESS != unet_->executeUnetGraphsSDXLMasked(
                                     latents_in, ts, cond.negHidden(), long_seq_,
                                     neg_mask.data(), cond.negPooled(),
                                     time_ids, out_batch2))
        throw std::runtime_error(
            "QNN UNET SDXL (masked) exec failed (uncond)");
      bindIp(ip_pos_, 1);
      if (StatusCode::SUCCESS !=
          unet_->executeUnetGraphsSDXLMasked(
              latents_in + single_latent_size, ts, cond.posHidden(), long_seq_,
              pos_mask.data(), cond.posPooled(), time_ids + 6,
              out_batch2 + single_latent_size))
        throw std::runtime_error(
            "QNN UNET SDXL (masked) exec failed (cond)");
      return;
    }

    if (!skip_uncond) bindIp(ip_neg_, 0);
    if (!skip_uncond &&
        StatusCode::SUCCESS != unet_->executeUnetGraphsSDXL(
                                   latents_in, ts, cond.negHidden(),
                                   cond.negPooled(), time_ids, out_batch2))
      throw std::runtime_error("QNN UNET SDXL exec failed (uncond)");
    bindIp(ip_pos_, 1);

    if (StatusCode::SUCCESS !=
        unet_->executeUnetGraphsSDXL(
            latents_in + single_latent_size, ts, cond.posHidden(),
            cond.posPooled(), time_ids + 6, out_batch2 + single_latent_size))
      throw std::runtime_error("QNN UNET SDXL exec failed (cond)");
  }

  void endDenoise() override {
    mask_lat_.clear();
    mask_lat_.shrink_to_fit();
    masked_lat_.clear();
    masked_lat_.shrink_to_fit();
    control_nchw_.clear();
    control_nchw_.shrink_to_fit();
    if (lowram_ && controlnet_) releaseControlNet();
    if (!lowram_ || !unet_) return;
    unet_.reset();
    QNN_INFO("[lowram] SDXL UNET released");
  }

  void vaeDecode(const GenerationRequest &, const float *latents,
                 float *pixels) override {
    if (lowram_ && !vae_decoder_) {
      vae_decoder_ =
          qnn_runtime::createAndInitModel(vae_decoder_path_, "vae_decoder");
      QNN_INFO("[lowram] SDXL VAE Decoder loaded");
    }
    if (!vae_decoder_) throw std::runtime_error("QNN VAE Dec missing");
    if (StatusCode::SUCCESS != vae_decoder_->executeVaeDecoderGraphsSDXL(
                                   const_cast<float *>(latents), pixels))
      throw std::runtime_error("QNN VAE dec SDXL exec failed");
    // Lowram: stays loaded for the rest of the decode stage; released by
    // releaseTransientModels when generate() exits.
  }

  // Catch-all for lowram: release whatever stage model is still loaded when
  // generate() exits (normal return or exception).
  void releaseTransientModels() override {
    if (!lowram_) return;
    if (controlnet_) releaseControlNet();
    if (clip_interpreter_ || clip2_interpreter_) releaseClips();
    if (unet_) {
      unet_.reset();
      QNN_INFO("[lowram] SDXL UNET released");
    }
    releaseVaeDecoder();
    if (vae_encoder_) releaseVaeEncoder();
  }

 private:
  // Max shared spill-fill buffer (bytes) for the SDXL non-lowram context group.
  // Hardcoded default = 920 MiB, chosen to cover the measured per-model
  // requirements (UNet 89,063,424 / VAE-dec 884,801,536 / VAE-enc 575,668,224)
  // with headroom; the backend honors the group head's value so it must be >=
  // the largest of the three. Sharing one 920 MiB buffer instead of three
  // separate ones saves ~600 MB. The LOCALDREAM_SDXL_SPILL_FILL_BYTES env var
  // overrides this (e.g. after regenerating binaries); set it to 0 to disable
  // sharing entirely.
  static uint64_t spillFillGroupBytes() {
    const char *e = getenv("LOCALDREAM_SDXL_SPILL_FILL_BYTES");
    if (e && *e) return strtoull(e, nullptr, 10);
    return 964689920ULL;  // 920 MiB
  }

  // Diagnostic: log a model's real HTP spill-fill requirement so the right
  // group buffer size can be chosen. Run once with sharing disabled
  // (LOCALDREAM_SDXL_SPILL_FILL_BYTES=0) to read all three clean values.
  static void logSpillFill(const char *name,
                           const std::unique_ptr<QnnModel> &model) {
    if (!model) return;
    uint64_t bytes = model->querySpillFillSize();
    QNN_INFO("[spill-fill] %s requires %llu bytes (%.1f MB)", name,
             (unsigned long long)bytes, bytes / (1024.0 * 1024.0));
  }

 protected:
  // nightmare (036): protected for PipelineSdxlMnn, which shares the dual CLIP.
  void loadClipsIfNeeded() {
    if (!clip_interpreter_) {
      clip_interpreter_ = createMnnInterpreterMmap(clip_path_.c_str());
      if (!clip_interpreter_)
        throw std::runtime_error("Failed load SDXL CLIP1 MNN");
    }
    if (!clip2_interpreter_) {
      clip2_interpreter_ = createMnnInterpreterMmap(clip2_path_.c_str());
      if (!clip2_interpreter_)
        throw std::runtime_error("Failed load SDXL CLIP2 MNN");
    }
    MnnSessionOptions opts;  // CLIP always runs on CPU
    if (!clip_session_) {
      clip_session_ = createMnnSession(clip_interpreter_, opts);
      if (!clip_session_)
        throw std::runtime_error("Failed create SDXL CLIP1 session");
      auto in1 =
          clip_interpreter_->getSessionInput(clip_session_, "input_embedding");
      clip_interpreter_->resizeTensor(in1, {1, 77, text_embedding_size});
      clip_interpreter_->resizeSession(clip_session_);
      clip_interpreter_->releaseModel();
    }
    if (!clip2_session_) {
      clip2_session_ = createMnnSession(clip2_interpreter_, opts);
      if (!clip2_session_)
        throw std::runtime_error("Failed create SDXL CLIP2 session");
      auto in2 = clip2_interpreter_->getSessionInput(clip2_session_,
                                                     "input_embedding");
      clip2_interpreter_->resizeTensor(in2, {1, 77, text_embedding_size_2});
      clip2_interpreter_->resizeSession(clip2_session_);
      clip2_interpreter_->releaseModel();
    }
    if (lowram_) QNN_INFO("[lowram] SDXL CLIP MNN loaded");
  }

  void releaseClips() {
    if (clip_session_ && clip_interpreter_) {
      clip_interpreter_->releaseSession(clip_session_);
    }
    clip_session_ = nullptr;
    if (clip2_session_ && clip2_interpreter_) {
      clip2_interpreter_->releaseSession(clip2_session_);
    }
    clip2_session_ = nullptr;
    delete clip_interpreter_;
    clip_interpreter_ = nullptr;
    delete clip2_interpreter_;
    clip2_interpreter_ = nullptr;
    if (lowram_) QNN_INFO("[lowram] SDXL CLIP MNN released");
  }

 private:
  void loadVaeEncoderIfNeeded() {
    if (vae_encoder_) return;
    if (vae_encoder_path_.empty())
      throw std::runtime_error("[lowram] SDXL VAE Encoder path missing");
    vae_encoder_ =
        qnn_runtime::createAndInitModel(vae_encoder_path_, "vae_encoder");
    QNN_INFO("[lowram] SDXL VAE Encoder loaded");
  }

  void releaseVaeEncoder() {
    if (!vae_encoder_) return;
    vae_encoder_.reset();
    QNN_INFO("[lowram] SDXL VAE Encoder released");
  }

  void releaseVaeDecoder() {
    if (!vae_decoder_) return;
    vae_decoder_.reset();
    QNN_INFO("[lowram] SDXL VAE Decoder released");
  }

  // Encoder 1 (CLIP-L): 77x768 -> last_hidden_state 77x768.
  // Encoder 2 (CLIP-G): 77x1280 -> last_hidden_state 77x1280 + pooled_output
  // 77x1280 (exported without pooling; we select the EOS row here as the true
  // pooled embedding). Hidden states are concatenated along the feature dim:
  // [77, 768] + [77, 1280] = [77, 2048].
  void runDualClip(const std::vector<float> &emb1,
                   const std::vector<float> &emb2, const int *ids77,
                   float *out_hidden_concat, float *out_pooled,
                   int eos_hint = -1) {
    const int concat_dim = text_embedding_size + text_embedding_size_2;

    auto in1 =
        clip_interpreter_->getSessionInput(clip_session_, "input_embedding");
    memcpy(in1->host<float>(), emb1.data(),
           77 * text_embedding_size * sizeof(float));
    clip_interpreter_->runSession(clip_session_);
    auto out1 =
        clip_interpreter_->getSessionOutput(clip_session_, "last_hidden_state");
    const float *out1_data = out1->host<float>();

    auto in2 =
        clip2_interpreter_->getSessionInput(clip2_session_, "input_embedding");
    memcpy(in2->host<float>(), emb2.data(),
           77 * text_embedding_size_2 * sizeof(float));
    clip2_interpreter_->runSession(clip2_session_);
    auto out2_hidden = clip2_interpreter_->getSessionOutput(
        clip2_session_, "last_hidden_state");
    auto out2_pool =
        clip2_interpreter_->getSessionOutput(clip2_session_, "pooled_output");
    const float *out2_hidden_data = out2_hidden->host<float>();
    const float *out2_pool_data = out2_pool->host<float>();

    for (int t = 0; t < 77; t++) {
      memcpy(out_hidden_concat + t * concat_dim,
             out1_data + t * text_embedding_size,
             text_embedding_size * sizeof(float));
      memcpy(out_hidden_concat + t * concat_dim + text_embedding_size,
             out2_hidden_data + t * text_embedding_size_2,
             text_embedding_size_2 * sizeof(float));
    }
    // Pool by picking the EOS row. Audit CPP-5: where the prompt ENDS, as the
    // text encoder laid it out (eos_hint). Searching for the first 49407 found
    // a textual-inversion embedding's slot, which carries that id, so the
    // pooled vector was the embedding's row. The search stays for a caller
    // with no hint; fall back to the last row (76).
    int eos_pos = 76;
    if (eos_hint >= 1 && eos_hint <= 76) {
      eos_pos = eos_hint;
    } else {
      for (int i = 0; i < 77; i++) {
        if (ids77[i] == 49407) {
          eos_pos = i;
          break;
        }
      }
    }
    memcpy(out_pooled, out2_pool_data + eos_pos * text_embedding_size_2,
           text_embedding_size_2 * sizeof(float));
  }

  // npuforge marks its SDXL graph contract in the model directory:
  // `<N>_masked_v1`, N a multiple of 77 (231 plain SDXL, 462 SDXL Swap v2).
  // 0 = no marker (xororz's 77-token graph).
  static int readLongContext(const std::string &model_dir) {
    std::ifstream f(std::filesystem::path(model_dir) / "qnn_context.txt");
    std::string line;
    if (!f || !std::getline(f, line)) return 0;
    const size_t at = line.find("_masked_v1");
    if (at == std::string::npos) return 0;
    size_t b = at;
    while (b > 0 && line[b - 1] >= '0' && line[b - 1] <= '9') b--;
    const int n = b < at ? std::atoi(line.substr(b, at - b).c_str()) : 0;
    return n > 77 && n % 77 == 0 ? n : 0;
  }

  // npuforge writes `swap_features.json` beside an SDXL Swap export:
  // {"template":"sdxl_swap_v2","features":["inp", ...]} -- the features its
  // UNet kept. Read from the file, not unet_->hasInput(): in --lowram the UNet
  // is not loaded when /sample asks isInpaintModel(). beginDenoise checks the
  // inputs are really there once it is.
  // ⚠ Inside the `features` ARRAY only (023): 020 searched for the name
  // anywhere after "features", and npuforge's schema-2 manifest carries a
  // `detail` object keyed by feature name (it keeps `features` last so 020
  // still reads it right; this no longer depends on that).
  static bool readSwapFeature(const std::string &model_dir, const char *name) {
    std::ifstream f(std::filesystem::path(model_dir) / "swap_features.json");
    if (!f) return false;
    const std::string s((std::istreambuf_iterator<char>(f)),
                        std::istreambuf_iterator<char>());
    const size_t key = s.find("\"features\"");
    if (key == std::string::npos) return false;
    const size_t open = s.find('[', key);
    const size_t close = open == std::string::npos ? open : s.find(']', open);
    if (close == std::string::npos) return false;
    return s.substr(open, close - open).find(std::string("\"") + name + "\"") !=
           std::string::npos;
  }

  // The request's ControlNet context, kept until a request names another
  // (015's rule); --lowram releases it with the UNet.
  void loadControlNet(const std::string &path) {
    if (path.empty())
      throw std::invalid_argument(
          "'control_image' needs 'controlnet' (an SDXL controlnet.bin path)");
    if (path == controlnet_path_ && controlnet_) return;
    controlnet_.reset();
    controlnet_path_.clear();
    controlnet_ = qnn_runtime::createAndInitModel(path, "controlnet");
    controlnet_path_ = path;
    QNN_INFO("SDXL controlnet %s feeds the unet's res_0..9", path.c_str());
  }

  // 016's three helpers, verbatim in behaviour (PipelineSd15Npu.hpp).
  void discoverIp() {
    for (int i = 0;; ++i) {
      const std::string k = "ipk_" + std::to_string(i);
      const std::string v = "ipv_" + std::to_string(i);
      const size_t nk = unet_->inputElems(k.c_str());
      const size_t nv = unet_->inputElems(v.c_str());
      if (!nk || !nv) break;
      ip_inputs_.push_back({k, nk});
      ip_inputs_.push_back({v, nv});
    }
    if (!ip_inputs_.empty())
      QNN_INFO("SDXL Swap IP-Adapter: %zu layers (024)", ip_inputs_.size() / 2);
  }

  void loadIp(const std::string &dir) {
    if (ip_loaded_ && dir == ip_dir_) return;
    // nightmare (041): read into locals and swap only on success. The members were emptied
    // first, so a throw (one .raw missing) left `ip_loaded_` true with the OLD dir and empty or
    // half-new buffers, and the next request for the old dir bound zeros with no error.
    std::vector<std::vector<float>> pos(ip_inputs_.size()), neg(ip_inputs_.size());
    for (size_t i = 0; i < ip_inputs_.size(); ++i) {
      const auto &in = ip_inputs_[i];
      for (int side = 0; side < 2; ++side) {
        auto &buf = side ? pos[i] : neg[i];
        buf.assign(in.second, 0.0f);
        if (dir.empty()) continue;
        const std::string path =
            dir + (side ? "/pos/" : "/neg/") + in.first + ".raw";
        std::ifstream f(path, std::ios::binary);
        if (!f) throw std::invalid_argument("'ip_dir': missing " + path);
        f.read(reinterpret_cast<char *>(buf.data()), in.second * sizeof(float));
        if (static_cast<size_t>(f.gcount()) != in.second * sizeof(float))
          throw std::invalid_argument("'ip_dir': " + path + " holds " +
                                      std::to_string(f.gcount()) +
                                      " bytes, the graph wants " +
                                      std::to_string(in.second * 4));
      }
    }
    ip_pos_ = std::move(pos);
    ip_neg_ = std::move(neg);
    ip_dir_ = dir;
    ip_loaded_ = true;
    ip_bound_ = -1;
    QNN_INFO("ip-adapter inputs: %s", dir.empty() ? "none" : dir.c_str());
  }

  // side 0 = uncond (neg), 1 = cond (pos); a no-op when already bound, and
  // with no ip_dir both sides are zeros, so the first bind is the last.
  void bindIp(const std::vector<std::vector<float>> &set, int side) {
    if (ip_inputs_.empty() || ip_bound_ == side ||
        (ip_dir_.empty() && ip_bound_ >= 0))
      return;
    for (size_t i = 0; i < ip_inputs_.size(); ++i)
      unet_->setExtraInput(ip_inputs_[i].first, set[i]);
    ip_bound_ = side;
  }

  void releaseControlNet() {
    controlnet_.reset();
    controlnet_path_.clear();
    QNN_INFO("[lowram] SDXL ControlNet released");
  }

  // Each chunk through both encoders; a chunk the prompt does not reach
  // (ids[77*c] != BOS) stays zero. Pooled comes from the FIRST chunk.
  void runChunkedClip(const std::vector<float> &emb1,
                      const std::vector<float> &emb2, const int *ids,
                      float *out_hidden, float *out_pooled,
                      const ProcessedPromptPair &prompts, size_t first_chunk) {
    const size_t hid = text_embedding_size + text_embedding_size_2;
    std::fill(out_hidden, out_hidden + long_seq_ * hid, 0.0f);
    std::vector<float> pooled(text_embedding_size_2);
    for (int c = 0; c < long_seq_ / 77; c++) {
      if (ids[77 * c] != 49406) continue;
      std::vector<float> e1(emb1.begin() + 77 * c * text_embedding_size,
                            emb1.begin() + 77 * (c + 1) * text_embedding_size);
      std::vector<float> e2(
          emb2.begin() + 77 * c * text_embedding_size_2,
          emb2.begin() + 77 * (c + 1) * text_embedding_size_2);
      runDualClip(e1, e2, ids + 77 * c, out_hidden + 77 * c * hid,
                  c == 0 ? out_pooled : pooled.data(),
                  prompts.eosOf(first_chunk + c));
    }
  }

  // 1 for every row of a chunk the prompt used, 0 for an unused one. Derived
  // from the hidden state rather than carried beside it, so a conditioning
  // restored from the prompt cache or an /encode_text handle (hidden + pooled
  // only) gets the right mask too.
  std::vector<float> chunkMask(const float *hidden) const {
    const size_t hid = text_embedding_size + text_embedding_size_2;
    std::vector<float> mask(long_seq_, 0.0f);
    for (int c = 0; c < long_seq_ / 77; c++) {
      bool any = false;
      for (size_t i = 0; i < 77 * hid && !any; i++)
        any = hidden[77 * c * hid + i] != 0.0f;
      if (any)
        std::fill(mask.begin() + 77 * c, mask.begin() + 77 * (c + 1), 1.0f);
    }
    return mask;
  }

 protected:
  const std::string clip_path_;
  const std::string clip2_path_;
  const std::string unet_path_;
  const std::string vae_decoder_path_;
  const std::string vae_encoder_path_;
  const bool lowram_;

  // nightmare (048): one 77-token chunk through both CLIPs, for a subclass that
  // lays its own chunks out (SDXL MNN). [runDualClip] stays private.
  void encodeChunk77(const std::vector<float> &emb1,
                     const std::vector<float> &emb2, const int *ids77,
                     float *out_hidden_concat, float *out_pooled,
                     int eos_hint = -1) {
    runDualClip(emb1, emb2, ids77, out_hidden_concat, out_pooled, eos_hint);
  }

 private:
  const int long_seq_;
  const bool tpl_inpaint_;
  const bool tpl_control_;
  std::unique_ptr<QnnModel> controlnet_;
  std::string controlnet_path_;
  std::vector<float> control_nchw_;
  std::vector<std::vector<float>> residuals_;
  bool residuals_set_ = false;
  std::vector<std::pair<std::string, size_t>> ip_inputs_;
  std::vector<std::vector<float>> ip_pos_, ip_neg_;
  std::string ip_dir_;
  bool ip_loaded_ = false;
  int ip_bound_ = -1;

  MNN::Interpreter *clip_interpreter_ = nullptr;
  MNN::Interpreter *clip2_interpreter_ = nullptr;
  MNN::Session *clip_session_ = nullptr;
  MNN::Session *clip2_session_ = nullptr;
};

#endif  // PIPELINESDXL_HPP
