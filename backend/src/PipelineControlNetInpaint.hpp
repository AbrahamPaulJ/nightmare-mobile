#ifndef PIPELINECONTROLNETINPAINT_HPP
#define PIPELINECONTROLNETINPAINT_HPP

#include <memory>
#include <stdexcept>
#include <string>
#include <vector>

#include "Config.hpp"
#include "PipelineSd15Inpaint.hpp"
#include "QnnRuntime.hpp"

// sd15npu_control_inpaint: pose-guided inpainting.
//
// Extends the INPAINT pipeline rather than the ControlNet one, deliberately.
// PipelineSd15Inpaint already carries everything this needs except the control
// branch -- MNN CLIP, the NCHW VAE encoder *and* decoder in [-1,1], the
// scheduler, previews, resolution patches, and the mask/masked-image
// conditioning. PipelineControlNet has none of the VAE side: the AI Hub bundle
// ships a decoder only, in 0..1 NHWC, so building on it would mean
// reimplementing the encoder path that inpainting cannot work without.
//
// What is added here is exactly one thing: run controlnet.bin each step and
// hand its 13 residuals to a 16-input UNet.
//
// LAYOUT. Both new graphs are NHWC (chosen so one controlnet.bin also drives AI
// Hub's UNet), while the rest of the pipeline is NCHW. The 13 residuals never
// need transposing -- they leave the ControlNet in NHWC and enter the UNet in
// NHWC, and the C++ only ever sees them as flat float buffers. Only the latent
// in and the output latent are transposed.
class PipelineControlNetInpaint : public PipelineSd15Inpaint {
 public:
  // Parameter order mirrors PipelineSd15Npu's exactly (decoder BEFORE encoder --
  // swapping them compiles fine and fails at runtime), with controlnet_path
  // appended.
  PipelineControlNetInpaint(TextEncoder &text_encoder,
                            const std::string &model_dir, std::string clip_path,
                            std::string unet_path,
                            std::string vae_decoder_path,
                            std::string vae_encoder_path,
                            std::string patch_path, bool use_v_pred,
                            std::string controlnet_path)
      : PipelineSd15Inpaint(text_encoder, model_dir, std::move(clip_path),
                            std::move(unet_path), std::move(vae_decoder_path),
                            std::move(vae_encoder_path), std::move(patch_path),
                            use_v_pred),
        controlnet_path_(std::move(controlnet_path)) {}

  bool initialize() override {
    if (!PipelineSd15Inpaint::initialize()) return false;
    controlnet_ = qnn_runtime::createModel(controlnet_path_, "controlnet");
    if (!controlnet_) {
      QNN_ERROR("Failed create QNN ControlNet model.");
      return false;
    }
    return qnn_runtime::initializeApp("ControlNet", controlnet_) == EXIT_SUCCESS;
  }

  bool isControlNet() const override { return true; }

 protected:
  void endDenoise() override {
    PipelineSd15Inpaint::endDenoise();
    latent_nhwc_.clear();
    latent_nhwc_.shrink_to_fit();
    out_nhwc_.clear();
    out_nhwc_.shrink_to_fit();
    residuals_.clear();
    residuals_.shrink_to_fit();
    residuals_written_ = false;
  }

  void runUnetStep(const GenerationRequest &req, const float *latents_batch2,
                   float timestep, bool skip_uncond, Conditioning &cond,
                   float *out_batch2) override {
    if (!controlnet_ || !unet_) throw std::runtime_error("QNN models missing");
    if (mask_lat_.empty() || masked_lat_.empty())
      throw std::runtime_error("inpaint conditioning not prepared");

    // ⭐ No hint = plain 9-channel inpainting from the SAME model. Zero
    // residuals are the identity at the skip connections, so this is exactly
    // the no-ControlNet path -- and it skips the control branch entirely
    // rather than running it and multiplying by zero.
    const bool use_control = !req.control_image_data.empty();

    const int h = sample_height, w = sample_width;
    const size_t plane = (size_t)w * h;
    const size_t latent_size = 4 * plane;

    // ---- ControlNet: once per step, on the positive embedding --------------
    // Both CFG halves reuse the residuals, matching PipelineControlNet and the
    // AI Hub reference app: a step is 1 x controlnet + 2 x unet, not 2 x each.
    // The ControlNet takes the 4-CHANNEL latent -- the 9-channel concat happens
    // afterwards, exactly as diffusers does it.
    if (use_control) {
      ctrl_latent_nhwc_.resize(4 * plane);
      nchwToNhwc(latents_batch2 + latent_size, ctrl_latent_nhwc_.data(), 4, h,
                 w);

      if (StatusCode::SUCCESS !=
          controlnet_->executeControlnetGraphs(
              ctrl_latent_nhwc_.data(), timestep, cond.posHidden(),
              req.control_image_data.data(), residuals_))
        throw std::runtime_error("QNN controlnet exec failed");

      if (req.control_strength != 1.0f) {
        for (auto &r : residuals_)
          for (auto &v : r) v *= req.control_strength;
      }
    } else if (residuals_.empty()) {
      // built once per request; endDenoise() releases them
      if (!unet_->zeroControlResiduals(residuals_))
        throw std::runtime_error("failed sizing zero residuals");
      // Fresh buffers -> the graph's residual inputs do not hold them yet.
      residuals_written_ = false;
    }

    // ⭐ With a hint the residuals change every step, so they must be written
    // every call. WITHOUT one they are zeros for the whole request and the QNN
    // input buffers keep what was last written into them -- so writing them on
    // call 2..2N is 13.4 MB of quantization per call for a value that cannot
    // have changed. Write once, then reuse.
    // ⚠ Evaluated per CALL, not per step: the second half of a CFG step already
    // has them, which is the first of the 2N-1 writes this saves.
    const auto write_res = [&] { return use_control || !residuals_written_; };

    // ---- UNet: 9-channel latent + the 13 residuals -------------------------
    // ⚠ buildUnetInput fills unet_in_ with 9 * plane floats in NCHW; the graph
    // declares NHWC and writeNamedQuantU16 copies tensorElems(*t) floats from
    // whatever pointer it is given. Passing the NCHW buffer directly would not
    // error -- it would silently scramble the channels. Transpose first.
    latent_nhwc_.resize(kInpaintUnetInChannels * plane);
    out_nhwc_.resize(latent_size);

    if (!skip_uncond) {
      buildUnetInput(latents_batch2);
      nchwToNhwc(unet_in_.data(), latent_nhwc_.data(), kInpaintUnetInChannels,
                 h, w);
      if (StatusCode::SUCCESS !=
          unet_->executeControlUnetGraphs(latent_nhwc_.data(), timestep,
                                          cond.negHidden(), residuals_,
                                          out_nhwc_.data(), write_res()))
        throw std::runtime_error("QNN UNET exec failed (uncond)");
      nhwcToNchw(out_nhwc_.data(), out_batch2, 4, h, w);
      residuals_written_ = true;
    }

    buildUnetInput(latents_batch2 + latent_size);
    nchwToNhwc(unet_in_.data(), latent_nhwc_.data(), kInpaintUnetInChannels, h,
               w);
    if (StatusCode::SUCCESS !=
        unet_->executeControlUnetGraphs(latent_nhwc_.data(), timestep,
                                        cond.posHidden(), residuals_,
                                        out_nhwc_.data(), write_res()))
      throw std::runtime_error("QNN UNET exec failed (cond)");
    nhwcToNchw(out_nhwc_.data(), out_batch2 + latent_size, 4, h, w);
    residuals_written_ = true;
  }

 private:
  const std::string controlnet_path_;
  std::unique_ptr<QnnModel> controlnet_;

  std::vector<float> ctrl_latent_nhwc_;  // [1,h,w,4] for the control branch
  std::vector<float> latent_nhwc_;       // [1,h,w,9] for the UNet
  std::vector<float> out_nhwc_;          // [1,h,w,4]
  std::vector<std::vector<float>> residuals_;
  // True once [residuals_] has been quantized into the UNet's 13 residual
  // inputs, which persist until ~QnnModel. Reset per request by endDenoise().
  bool residuals_written_ = false;
};

#endif  // PIPELINECONTROLNETINPAINT_HPP
