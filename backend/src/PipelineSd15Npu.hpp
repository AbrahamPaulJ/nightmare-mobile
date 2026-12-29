#ifndef PIPELINESD15NPU_HPP
#define PIPELINESD15NPU_HPP

#include <MNN/Interpreter.hpp>
#include <filesystem>
#include <fstream>
#include <iostream>
#include <memory>
#include <numeric>
#include <stdexcept>
#include <string>
#include <vector>

#include "Config.hpp"
#include "MnnUtils.hpp"
#include "PipelineQnn.hpp"

// sd15npu: UNet and VAE run as persistent QNN (HTP) contexts; CLIP runs on a
// persistent MNN CPU session. Supports zstd resolution patches for unet.bin
// and tiled VAE for outputs above 512px.
class PipelineSd15Npu : public PipelineQnn {
 public:
  PipelineSd15Npu(TextEncoder &text_encoder, const std::string &model_dir,
                  std::string clip_path, std::string unet_path,
                  std::string vae_decoder_path, std::string vae_encoder_path,
                  std::string patch_path, bool use_v_pred)
      : PipelineQnn(text_encoder, model_dir, /*sdxl=*/false, use_v_pred),
        clip_path_(std::move(clip_path)),
        unet_path_(std::move(unet_path)),
        vae_decoder_path_(std::move(vae_decoder_path)),
        vae_encoder_path_(std::move(vae_encoder_path)),
        patch_path_(std::move(patch_path)),
        long_seq_(readLongSeq(model_dir, patch_path_)) {
    if (long_seq_)
      QNN_INFO("SD 1.5 masked long-prompt UNet: %d tokens (%d chunks)",
               long_seq_, long_seq_ / 77);
  }

  // nightmare (062): N for npuforge's masked N-token SD 1.5 UNet, else 77.
  // Launched with `--patch <N>_masked.patch` (a plain export's 77-token unet.bin
  // plus that patch), or a unet.bin that is itself the graph: `qnn_context.txt`
  // = `<N>_masked_v1`, as SDXL marks it. Every buffer is sized from this.
  int textSeqLen() const override { return long_seq_ ? long_seq_ : 77; }

  ~PipelineSd15Npu() override {
    if (clip_session_) clip_interpreter_->releaseSession(clip_session_);
    delete clip_interpreter_;
  }

  bool initialize() override {
    clip_interpreter_ = createMnnInterpreterMmap(clip_path_.c_str());
    if (!clip_interpreter_) {
      QNN_ERROR("Failed load CLIP MNN: %s", clip_path_.c_str());
      return false;
    }
    clip_session_ = createMnnSession(clip_interpreter_, MnnSessionOptions{});
    if (!clip_session_) {
      QNN_ERROR("Failed create persistent MNN CLIP session!");
      return false;
    }
    QNN_INFO("Persistent MNN CLIP session created.");
    auto input =
        clip_interpreter_->getSessionInput(clip_session_, "input_embedding");
    clip_interpreter_->resizeTensor(input, {1, 77, text_embedding_size});
    clip_interpreter_->resizeSession(clip_session_);
    clip_interpreter_->releaseModel();

    // Optional zstd resolution patch, applied in memory against the base
    // unet.bin used as dictionary.
    std::unique_ptr<qnn_runtime::PatchedModelBuffer> patched;
    if (!patch_path_.empty()) {
      QNN_INFO("Applying patch to unet model in memory...");
      patched = qnn_runtime::applyZstdPatchToBuffer(unet_path_, patch_path_);
      if (!patched) {
        QNN_ERROR("Failed to apply patch to unet model buffer");
        return false;
      }
      QNN_INFO("Patch applied successfully to buffer (size: %llu bytes)",
               patched->size);
      qnn_runtime::cleanupOldPatchedFiles(patch_path_);
    }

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

    int status;
    if (patched && patched->buffer) {
      status = qnn_runtime::initializeApp("UNET", unet_, patched->buffer.get(),
                                          patched->size);
    } else {
      status = qnn_runtime::initializeApp("UNET", unet_);
    }
    if (status != EXIT_SUCCESS) return false;
    // A template UNet declares LoRA and ControlNet inputs (backend-patches
    // 015); a plain one has three inputs and none of what follows applies.
    tpl_lora_ = unet_->hasInput("lora_S");
    tpl_control_ = unet_->hasInput("res_0");
    // Swap v3 (patch 017): the inpaint branch, kept at conversion.
    tpl_inpaint_ = unet_->hasInput("mask") && unet_->hasInput("masked_latent");
    // IP-Adapter inputs (patch 016): ipk_<i> / ipv_<i> per attn2 layer.
    for (int i = 0;; ++i) {
      const std::string k = "ipk_" + std::to_string(i);
      const std::string v = "ipv_" + std::to_string(i);
      const size_t nk = unet_->inputElems(k.c_str());
      const size_t nv = unet_->inputElems(v.c_str());
      if (!nk || !nv) break;
      ip_inputs_.push_back({k, nk});
      ip_inputs_.push_back({v, nv});
    }
    if (tpl_lora_ || tpl_control_ || !ip_inputs_.empty() || tpl_inpaint_)
      QNN_INFO("template unet: lora inputs %d, controlnet inputs %d, "
               "ip-adapter layers %zu, inpaint inputs %d",
               tpl_lora_, tpl_control_, ip_inputs_.size() / 2, tpl_inpaint_);
    if (patched) {
      QNN_INFO("Releasing unet patch buffer to free memory");
      patched.reset();
    }

    if (qnn_runtime::initializeApp("VAEDecoder", vae_decoder_) != EXIT_SUCCESS)
      return false;
    if (vae_encoder_ &&
        qnn_runtime::initializeApp("VAEEncoder", vae_encoder_) != EXIT_SUCCESS)
      return false;
    return true;
  }

  // ⚠ Not "loaded now": a tight phone evicts the encoder for the ControlNet
  // (loadControlNet) and reloads it when it is next needed.
  bool supportsImg2Img() const override {
    return vae_encoder_ != nullptr || (vae_tight_ && !vae_encoder_path_.empty());
  }
  // A UNet with residual inputs makes the request parser accept
  // `control_image` (optional here, since the VAE encoder is present) and fix
  // the canvas at 512, the template's size.
  bool isControlNet() const override { return tpl_control_; }
  // Swap v3 (patch 017): `mask` + `masked_latent` inputs make the template an
  // inpainting model. /sample then hands it the picture and mask (main.cpp),
  // and they reach the UNet as conditioning -- the model SEES the hole, as a
  // 9-channel checkpoint does -- instead of being dropped for the app's latent
  // blend. No mask = repaint the whole frame, so txt2img runs on it too.
  bool isInpaintModel() const override { return tpl_inpaint_; }

 protected:
  bool previewSupported() const override { return true; }
  bool vaeTilingSupported() const override { return true; }

  // Swap v3 inpaint: build the two planes once per request and bind them; both
  // CFG passes read the same ones, as in diffusers. QnnModel quantizes each
  // into its input once and keeps it until the next request sets it again.
  // A no-op for every other model (PipelineSd15Inpaint adds its own).
  // nightmare (065). A v-prediction model answers with something else than the noise: only its input counts there.
  NoiseRange noiseRange(start_noise::Range &r) override {
    if (!unet_) return NoiseRange::None;
    if (unet_->noiseRange(!use_v_pred_, r)) return NoiseRange::Known;
    return use_v_pred_ ? NoiseRange::None : NoiseRange::Measure;
  }

  void beginDenoise(const GenerationRequest &req) override {
    if (!tpl_inpaint_) return;
    prepareInpaintConditioning(req);
    unet_->setExtraInput("mask", mask_lat_);
    unet_->setExtraInput("masked_latent", masked_lat_);
  }

  void endDenoise() override {
    if (!tpl_inpaint_) return;
    mask_lat_.clear();
    mask_lat_.shrink_to_fit();
    masked_lat_.clear();
    masked_lat_.shrink_to_fit();
  }

  void encodeText(const ProcessedPromptPair &prompts, bool need_negative,
                  bool need_positive, Conditioning &cond) override {
    if (!clip_interpreter_ || !clip_session_)
      throw std::runtime_error("MNN CLIP missing");
    if (long_seq_) {
      // One CLIP run per chunk the prompt reaches (ids[77c] is BOS); the
      // others stay zero, which is what chunkMask reads.
      auto input =
          clip_interpreter_->getSessionInput(clip_session_, "input_embedding");
      auto run_chunked = [&](const std::vector<float> &emb, const int *ids,
                             float *dst) {
        const size_t chunk = 77 * (size_t)text_embedding_size;
        std::fill(dst, dst + (size_t)long_seq_ * text_embedding_size, 0.0f);
        for (int c = 0; c < long_seq_ / 77; c++) {
          if (ids[77 * c] != 49406) continue;
          memcpy(input->host<float>(), emb.data() + c * chunk,
                 chunk * sizeof(float));
          clip_interpreter_->runSession(clip_session_);
          auto out = clip_interpreter_->getSessionOutput(clip_session_,
                                                         "last_hidden_state");
          memcpy(dst + c * chunk, out->host<float>(), chunk * sizeof(float));
        }
      };
      if (need_negative)
        run_chunked(prompts.negative_embeddings, prompts.ids.data(),
                    cond.negHidden());
      if (need_positive)
        run_chunked(prompts.positive_embeddings,
                    prompts.ids.data() + long_seq_, cond.posHidden());
      return;
    }

    auto input =
        clip_interpreter_->getSessionInput(clip_session_, "input_embedding");
    clip_interpreter_->resizeTensor(input, {1, 77, text_embedding_size});
    clip_interpreter_->resizeSession(clip_session_);

    auto run_side = [&](const std::vector<float> &embeddings, float *dst) {
      memcpy(input->host<float>(), embeddings.data(),
             77 * text_embedding_size * sizeof(float));
      clip_interpreter_->runSession(clip_session_);
      auto out = clip_interpreter_->getSessionOutput(clip_session_,
                                                     "last_hidden_state");
      memcpy(dst, out->host<float>(), 77 * text_embedding_size * sizeof(float));
    };

    if (need_negative) run_side(prompts.negative_embeddings, cond.negHidden());
    if (need_positive) run_side(prompts.positive_embeddings, cond.posHidden());
  }

  void vaeEncode(const GenerationRequest &, const float *image, float *mean,
                 float *std_dev) override {
    if (vae_tight_) ensureVae(vae_encoder_, vae_encoder_path_, "vae_encoder", "VAEEncoder");
    if (!vae_encoder_) throw std::runtime_error("QNN VAE Enc missing");
    if (StatusCode::SUCCESS != vae_encoder_->executeVaeEncoderGraphs(
                                   const_cast<float *>(image), mean, std_dev))
      throw std::runtime_error("QNN VAE enc exec failed");
  }

  void runUnetStep(const GenerationRequest &req, const float *latents_batch2,
                   float timestep, bool skip_uncond, Conditioning &cond,
                   float *out_batch2) override {
    if (!unet_) throw std::runtime_error("QNN UNET missing");

    const int single_latent_size = 1 * 4 * sample_width * sample_height;
    const int ts = static_cast<int>(timestep);
    float *latents_in = const_cast<float *>(latents_batch2);

    // Template UNet (backend-patches 015). LoRA: the request's packed
    // directory and strength; QnnModel rewrites only what changed. ControlNet:
    // one pass per step on the positive embedding, its 13 residuals (scaled by
    // control_strength) shared by both CFG passes -- PipelineControlNet's
    // convention. No control image: the residuals return to zero (the
    // identity) once, then stay written.
    if (tpl_lora_)
      unet_->setLora(req.lora_dir, req.lora_strength);
    else if (!req.lora_dir.empty())
      throw std::invalid_argument("'lora_dir': this model has no LoRA inputs");
    if (tpl_control_) {
      if (!req.control_image_data.empty()) {
        loadControlNet(req.controlnet_path);
        latent_nhwc_.resize(single_latent_size);
        nchwToNhwc(latents_in + single_latent_size, latent_nhwc_.data(), 4,
                   sample_height, sample_width);
        if (StatusCode::SUCCESS !=
            tpl_controlnet_->executeControlnetGraphs(
                latent_nhwc_.data(), timestep, cond.posHidden(),
                req.control_image_data.data(), residuals_))
          throw std::runtime_error("QNN controlnet exec failed");
        for (size_t i = 0; i < residuals_.size(); ++i) {
          std::vector<float> r = residuals_[i];
          if (req.control_strength != 1.0f)
            for (auto &v : r) v *= req.control_strength;
          unet_->setExtraInput("res_" + std::to_string(i), std::move(r));
        }
        residuals_set_ = true;
      } else if (residuals_set_) {
        for (size_t i = 0; i < residuals_.size(); ++i)
          unet_->setExtraInput("res_" + std::to_string(i),
                               std::vector<float>(residuals_[i].size(), 0.0f));
        residuals_set_ = false;
      }
    }

    // IP-Adapter (patch 016): unlike the residuals, the uncond pass gets its
    // OWN K/V (the zeros-image embedding) -- sharing the reference's with it
    // would cancel most of the IP effect in the CFG difference. Each side is
    // written only when the other one is bound (32 small tensors).
    if (!ip_inputs_.empty())
      loadIp(req.ip_dir);
    else if (!req.ip_dir.empty())
      throw std::invalid_argument(
          "'ip_dir': this model has no IP-Adapter inputs");

    if (long_seq_) {
      // The uncond side is the negative prompt's chunks alone: an empty one
      // is mask [1,0,0], as npuforge measured it.
      if (!skip_uncond) {
        std::vector<float> neg_mask = chunkMask(cond.negHidden());
        if (StatusCode::SUCCESS != unet_->executeUnetGraphsMasked(
                                       latents_in, ts, cond.negHidden(),
                                       long_seq_, neg_mask.data(), out_batch2))
          throw std::runtime_error("QNN UNET (masked) exec failed (uncond)");
      }
      std::vector<float> pos_mask = chunkMask(cond.posHidden());
      if (StatusCode::SUCCESS !=
          unet_->executeUnetGraphsMasked(latents_in + single_latent_size, ts,
                                         cond.posHidden(), long_seq_,
                                         pos_mask.data(),
                                         out_batch2 + single_latent_size))
        throw std::runtime_error("QNN UNET (masked) exec failed (cond)");
      return;
    }

    if (!skip_uncond) {
      bindIp(ip_neg_, 0);
      if (StatusCode::SUCCESS !=
          unet_->executeUnetGraphs(latents_in, ts, cond.negHidden(),
                                   out_batch2))
        throw std::runtime_error("QNN UNET exec failed (uncond)");
    }

    bindIp(ip_pos_, 1);
    if (StatusCode::SUCCESS !=
        unet_->executeUnetGraphs(latents_in + single_latent_size, ts,
                                 cond.posHidden(),
                                 out_batch2 + single_latent_size))
      throw std::runtime_error("QNN UNET exec failed (cond)");
  }

  void vaeDecode(const GenerationRequest &, const float *latents,
                 float *pixels) override {
    if (vae_tight_) ensureVae(vae_decoder_, vae_decoder_path_, "vae_decoder", "VAEDecoder");
    if (!vae_decoder_) throw std::runtime_error("QNN VAE Dec missing");
    if (StatusCode::SUCCESS != vae_decoder_->executeVaeDecoderGraphs(
                                   const_cast<float *>(latents), pixels))
      throw std::runtime_error("QNN VAE dec exec failed");
  }

 private:
  const std::string clip_path_;
  const std::string unet_path_;
  const std::string vae_decoder_path_;
  const std::string vae_encoder_path_;
  const std::string patch_path_;
  const int long_seq_;

  // 1 over every row of a chunk the prompt used, 0 over an unused (all-zero)
  // one. From the hidden state, so a conditioning restored from the prompt
  // cache or an /encode_text handle gets the right mask (SDXL's rule).
  std::vector<float> chunkMask(const float *hidden) const {
    const size_t chunk = 77 * (size_t)text_embedding_size;
    std::vector<float> mask(long_seq_, 0.0f);
    for (int c = 0; c < long_seq_ / 77; c++) {
      bool any = false;
      for (size_t i = 0; i < chunk && !any; i++)
        any = hidden[c * chunk + i] != 0.0f;
      if (any) std::fill(mask.begin() + 77 * c, mask.begin() + 77 * (c + 1), 1.0f);
    }
    return mask;
  }

  // `<N>_masked*.patch` by its file name, else a `<N>_masked_v1` first line in
  // qnn_context.txt; N a multiple of 77 above 77. 0 = the 77-token graph.
  static int readLongSeq(const std::string &model_dir,
                         const std::string &patch_path) {
    auto parse = [](const std::string &s) {
      const size_t at = s.find("_masked");
      if (at == std::string::npos) return 0;
      size_t b = at;
      while (b > 0 && s[b - 1] >= '0' && s[b - 1] <= '9') b--;
      const int n = b < at ? std::atoi(s.substr(b, at - b).c_str()) : 0;
      return n > 77 && n % 77 == 0 ? n : 0;
    };
    if (!patch_path.empty())
      return parse(std::filesystem::path(patch_path).filename().string());
    std::ifstream f(std::filesystem::path(model_dir) / "qnn_context.txt");
    std::string line;
    if (!f || !std::getline(f, line)) return 0;
    return line.find("_masked_v1") == std::string::npos ? 0 : parse(line);
  }

  MNN::Interpreter *clip_interpreter_ = nullptr;
  MNN::Session *clip_session_ = nullptr;

  // Set once a ControlNet only fitted with the VAEs released (loadControlNet).
  bool vae_tight_ = false;

  void releaseVaes() {
    vae_decoder_.reset();
    vae_encoder_.reset();
  }

  // Reload one VAE in tight mode; the ControlNet makes room if it has to, and
  // the next ControlNet step loads it again.
  void ensureVae(std::unique_ptr<QnnModel> &model, const std::string &path,
                 const char *name, const char *app) {
    if (model || path.empty()) return;
    auto load = [&]() {
      model = qnn_runtime::createModel(path, name);
      if (!model || qnn_runtime::initializeApp(app, model) != EXIT_SUCCESS) {
        model.reset();
        return false;
      }
      return true;
    };
    if (load()) return;
    if (tpl_controlnet_) {
      QNN_WARN("%s did not fit beside the controlnet: releasing it", app);
      tpl_controlnet_.reset();
      tpl_controlnet_path_.clear();
      if (load()) return;
    }
    throw std::runtime_error(std::string("Failed to reload ") + app);
  }

  // The request's ControlNet context, kept loaded until a request names
  // another; the old one is freed before the new one loads.
  void loadControlNet(const std::string &path) {
    if (path.empty())
      throw std::invalid_argument(
          "'control_image' needs 'controlnet' (a controlnet.bin path)");
    if (path == tpl_controlnet_path_ && tpl_controlnet_) return;
    tpl_controlnet_.reset();
    tpl_controlnet_path_.clear();
    auto load = [&]() {
      tpl_controlnet_ = qnn_runtime::createModel(path, "controlnet");
      if (!tpl_controlnet_ || qnn_runtime::initializeApp(
                                  "ControlNet", tpl_controlnet_) != EXIT_SUCCESS) {
        tpl_controlnet_.reset();
        return false;
      }
      return true;
    };
    // ⚠⚠ A tight phone (an 8 Gen 1, 7.5 GB, 2026-10-11): the NPU would not
    // map the ControlNet's 367 MB beside the UNet and BOTH VAEs ("fastrpc
    // memory map ... failed", "Failed to find available PD"). Neither VAE runs
    // while the ControlNet does -- the encoder before the steps, the decoder
    // after -- so they are evicted and the load retried; from then on they
    // reload when needed and evict the ControlNet in turn (ensureVae).
    if (vae_tight_) releaseVaes();
    if (!load()) {
      if (vae_tight_ || (!vae_decoder_ && !vae_encoder_))
        throw std::runtime_error("Failed to load ControlNet " + path +
                                 ": the NPU could not map it beside the UNet");
      QNN_WARN("controlnet did not fit beside the VAEs: evicting them and retrying");
      vae_tight_ = true;
      releaseVaes();
      if (!load())
        throw std::runtime_error("Failed to load ControlNet " + path +
                                 ": the NPU could not map it beside the UNet, "
                                 "even with the VAEs released");
    }
    tpl_controlnet_path_ = path;
    QNN_INFO("controlnet %s feeds the unet's res_0..12", path.c_str());
  }

  // <ip_dir>/{pos,neg}/<name>.raw, loaded once per directory; "" = zeros
  // (the identity). Throws naming the file that is missing or the wrong size.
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

  bool tpl_lora_ = false;
  bool tpl_control_ = false;
  bool tpl_inpaint_ = false;
  std::vector<std::pair<std::string, size_t>> ip_inputs_;
  std::vector<std::vector<float>> ip_pos_, ip_neg_;
  std::string ip_dir_;
  bool ip_loaded_ = false;
  int ip_bound_ = -1;
  std::unique_ptr<QnnModel> tpl_controlnet_;
  std::string tpl_controlnet_path_;
  std::vector<std::vector<float>> residuals_;
  std::vector<float> latent_nhwc_;
  bool residuals_set_ = false;
};

#endif  // PIPELINESD15NPU_HPP
