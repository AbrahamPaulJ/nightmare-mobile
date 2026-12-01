#ifndef PIPELINECONTROLNET_HPP
#define PIPELINECONTROLNET_HPP

#include <MNN/Interpreter.hpp>
#include <memory>
#include <stdexcept>
#include <string>
#include <vector>

#include "Config.hpp"
#include "MnnUtils.hpp"
#include "PipelineQnn.hpp"

// controlnet: the Qualcomm AI Hub ControlNet-Canny bundle (controlnet.bin +
// 16-input unet.bin + decoder-only vae.bin) driven per denoising step, with
// xororz's tokenizer + MNN CLIP kept for text conditioning (preserves
// textual-inversion support; the bundle's text_encoder.bin is unused).
//
// Differences from the sd15npu graphs this pipeline bridges:
//   - IO layout is NHWC (the rest of the pipeline is NCHW) -> transposed at
//     every graph boundary
//   - vae.bin consumes MODEL-space latents (divides by 0.18215 internally)
//     and emits 0..1 instead of -1..1 -> latentsToVae is identity and
//     vaeDecode remaps the range
//   - no VAE encoder in the bundle -> txt2img only
//   - per the AI Hub reference app, controlnet runs once per step with the
//     positive embedding; both CFG halves consume the same residuals
class PipelineControlNet : public PipelineQnn {
 public:
  PipelineControlNet(TextEncoder &text_encoder, const std::string &model_dir,
                     std::string clip_path, std::string controlnet_path,
                     std::string unet_path, std::string vae_decoder_path)
      : PipelineQnn(text_encoder, model_dir, /*sdxl=*/false,
                    /*use_v_pred=*/false),
        clip_path_(std::move(clip_path)),
        controlnet_path_(std::move(controlnet_path)),
        unet_path_(std::move(unet_path)),
        vae_decoder_path_(std::move(vae_decoder_path)) {}

  ~PipelineControlNet() override {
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

    controlnet_ = qnn_runtime::createModel(controlnet_path_, "controlnet");
    if (!controlnet_) {
      QNN_ERROR("Failed create QNN ControlNet model.");
      return false;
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

    if (qnn_runtime::initializeApp("ControlNet", controlnet_) != EXIT_SUCCESS)
      return false;
    if (qnn_runtime::initializeApp("UNET", unet_) != EXIT_SUCCESS) return false;
    if (qnn_runtime::initializeApp("VAEDecoder", vae_decoder_) != EXIT_SUCCESS)
      return false;
    return true;
  }

  bool supportsImg2Img() const override { return false; }
  bool isControlNet() const override { return true; }

 protected:
  bool previewSupported() const override { return true; }
  bool vaeTilingSupported() const override { return false; }

  // vae.bin embeds the 1/0.18215 scaling; feed model-space latents as-is.
  void latentsToVae(xt::xarray<float> &latents) const override {}

  void encodeText(const ProcessedPromptPair &prompts, bool need_negative,
                  bool need_positive, Conditioning &cond) override {
    if (!clip_interpreter_ || !clip_session_)
      throw std::runtime_error("MNN CLIP missing");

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

  void vaeEncode(const GenerationRequest &, const float *, float *,
                 float *) override {
    throw std::runtime_error("img2img not supported with controlnet");
  }

  void runUnetStep(const GenerationRequest &req, const float *latents_batch2,
                   float timestep, bool skip_uncond, Conditioning &cond,
                   float *out_batch2) override {
    if (!controlnet_ || !unet_) throw std::runtime_error("QNN models missing");
    if (req.control_image_data.empty())
      throw std::runtime_error("control_image missing");

    const int h = sample_height, w = sample_width;
    const int n = 4 * h * w;
    latent_nhwc_.resize(n);
    out_nhwc_.resize(n);

    // generate() fills both batch halves with the same latent, so one
    // transpose serves both UNet passes.
    nchwToNhwc(latents_batch2 + n, latent_nhwc_.data(), 4, h, w);

    if (StatusCode::SUCCESS !=
        controlnet_->executeControlnetGraphs(
            latent_nhwc_.data(), timestep, cond.posHidden(),
            req.control_image_data.data(), residuals_))
      throw std::runtime_error("QNN controlnet exec failed");

    if (req.control_strength != 1.0f) {
      for (auto &r : residuals_)
        for (auto &v : r) v *= req.control_strength;
    }

    if (!skip_uncond) {
      if (StatusCode::SUCCESS !=
          unet_->executeControlUnetGraphs(latent_nhwc_.data(), timestep,
                                          cond.negHidden(), residuals_,
                                          out_nhwc_.data()))
        throw std::runtime_error("QNN UNET exec failed (uncond)");
      nhwcToNchw(out_nhwc_.data(), out_batch2, 4, h, w);
    }

    if (StatusCode::SUCCESS !=
        unet_->executeControlUnetGraphs(latent_nhwc_.data(), timestep,
                                        cond.posHidden(), residuals_,
                                        out_nhwc_.data()))
      throw std::runtime_error("QNN UNET exec failed (cond)");
    nhwcToNchw(out_nhwc_.data(), out_batch2 + n, 4, h, w);
  }

  void vaeDecode(const GenerationRequest &, const float *latents,
                 float *pixels) override {
    if (!vae_decoder_) throw std::runtime_error("QNN VAE Dec missing");

    const int h = sample_height, w = sample_width;
    latent_nhwc_.resize(4 * h * w);
    nchwToNhwc(latents, latent_nhwc_.data(), 4, h, w);

    const int ph = output_height, pw = output_width;
    image_nhwc_.resize((size_t)3 * ph * pw);
    if (StatusCode::SUCCESS != vae_decoder_->executeControlVaeDecoder(
                                   latent_nhwc_.data(), image_nhwc_.data()))
      throw std::runtime_error("QNN VAE dec exec failed");

    // NHWC 0..1 -> the pipeline's NCHW -1..1 contract.
    for (int c = 0; c < 3; ++c)
      for (int y = 0; y < ph; ++y)
        for (int x = 0; x < pw; ++x)
          pixels[((size_t)c * ph + y) * pw + x] =
              image_nhwc_[((size_t)y * pw + x) * 3 + c] * 2.0f - 1.0f;
  }

 private:
  const std::string clip_path_;
  const std::string controlnet_path_;
  const std::string unet_path_;
  const std::string vae_decoder_path_;

  MNN::Interpreter *clip_interpreter_ = nullptr;
  MNN::Session *clip_session_ = nullptr;
  std::unique_ptr<QnnModel> controlnet_;

  // Per-step scratch, reused across calls.
  std::vector<float> latent_nhwc_;
  std::vector<float> out_nhwc_;
  std::vector<float> image_nhwc_;
  std::vector<std::vector<float>> residuals_;
};

#endif  // PIPELINECONTROLNET_HPP
