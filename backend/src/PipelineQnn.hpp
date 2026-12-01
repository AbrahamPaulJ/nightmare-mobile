#ifndef PIPELINEQNN_HPP
#define PIPELINEQNN_HPP

#include <memory>
#include <string>

#include "Pipeline.hpp"
#include "QnnModel.hpp"
#include "QnnRuntime.hpp"

// Shared base for the QNN-backed formats (sd15npu, sdxl): owns the three
// stage models and the cfg=1 uncond-skip capability common to per-half UNet
// execution.
class PipelineQnn : public Pipeline {
 public:
  using Pipeline::Pipeline;

 protected:
  bool canSkipUncond() const override { return true; }

  // Layout converters between the scheduler's NCHW latents and the NHWC
  // tensors of the ControlNet-shaped graphs.
  static void nchwToNhwc(const float *src, float *dst, int c, int h, int w) {
    for (int ch = 0; ch < c; ++ch)
      for (int y = 0; y < h; ++y)
        for (int x = 0; x < w; ++x)
          dst[((size_t)y * w + x) * c + ch] = src[((size_t)ch * h + y) * w + x];
  }
  static void nhwcToNchw(const float *src, float *dst, int c, int h, int w) {
    for (int ch = 0; ch < c; ++ch)
      for (int y = 0; y < h; ++y)
        for (int x = 0; x < w; ++x)
          dst[((size_t)ch * h + y) * w + x] = src[((size_t)y * w + x) * c + ch];
  }

  std::unique_ptr<QnnModel> unet_;
  std::unique_ptr<QnnModel> vae_decoder_;
  std::unique_ptr<QnnModel> vae_encoder_;
};

#endif  // PIPELINEQNN_HPP
