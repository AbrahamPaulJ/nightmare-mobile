#ifndef PIPELINESDXLMNN_HPP
#define PIPELINESDXLMNN_HPP

#include <array>
#include <fstream>
#include "PipelineSdxl.hpp"

// nightmare (036): upstream local-dream's PipelineSdxlMnn (v3.0.0-alpha.2,
// 903284c), `--type sdxlmnn`. FancyAi SDXL MNN package: dual CLIP, and fixed
// 640px (default) or 1024px VAEs. The shared Pipeline owns tiling/scheduling.
// ⭐ nightmare (048): the UNet's context FOLLOWS THE PROMPT, as upstream's: 77
// tokens per chunk, up to kMaxChunks (231, the app's counter), each chunk its
// own BOS..EOS through both CLIPs. A tester's ask (2026-10-26):
// before 048 it was pinned at 77 and a longer prompt was cut. ⚠ A chunk one
// side does not reach is an EMPTY prompt's encoding, never zeros: this UNet
// has no attention mask (npuforge's 231_masked_v1 does), so zero rows would
// still take attention.
class PipelineSdxlMnn : public PipelineSdxl {
 public:
  using PipelineSdxl::PipelineSdxl;

  bool initialize() override {
    std::ifstream tile_file(model_dir_ + "/vae_tile_size.txt");
    // A failed extraction zeroes the target since C++11, so parse into a
    // scratch value and keep the default when the file is empty or garbage.
    int tile_pixels = 0;
    if (tile_file >> tile_pixels && tile_pixels > 0) tile_pixels_ = tile_pixels;
    if (!lowram_) loadClipsIfNeeded();
    QNN_INFO("SDXL MNN: VAE tile %d px%s", tile_pixels_,
             lowram_ ? ", low RAM" : "");
    return true;
  }

  bool supportsImg2Img() const override { return !vae_encoder_path_.empty(); }

  int textSeqLen() const override { return seq_; }

  void chooseSeqLen(const GenerationRequest &req) override {
    seq_ = 77 * std::max(chunksOf(req.prompt), chunksOf(req.negative_prompt));
  }

  bool acceptSeqLen(int seq) override {
    if (seq < 77 || seq > 77 * kMaxChunks || seq % 77 != 0) return false;
    seq_ = seq;
    return true;
  }

 protected:
  int vaeTilePixelSize() const override { return tile_pixels_; }
  // A per-step preview would run this VAE decoder (CPU) every step.
  bool previewSupported() const override { return false; }

  // ⚠ nightmare (032)'s rule: in lowram a new prompt releases the previous
  // render's stage models first. The base releases its QNN ones; these are ours.
  void encodeText(const ProcessedPromptPair &prompts, bool need_negative,
                  bool need_positive, Conditioning &cond) override {
    if (lowram_) {
      for (auto &net : nets_) net.reset();
    } else {
      // The base loads the CLIPs only in lowram; beginDenoise releases them.
      loadClipsIfNeeded();
    }
    if (seq_ == 77) {
      PipelineSdxl::encodeText(prompts, need_negative, need_positive, cond);
      return;
    }
    loadClipsIfNeeded();
    const int chunks = seq_ / 77;
    const size_t hid = text_embedding_size + text_embedding_size_2;
    QNN_INFO("SDXL MNN: %d-token context (%d chunks)", seq_, chunks);
    const auto empty = text_encoder_.processWeightedPrompt("", 77);
    auto side = [&](const std::vector<float> &e1, const std::vector<float> &e2,
                    const int *ids, float *out_hidden, float *out_pooled,
                    size_t first_chunk) {
      std::vector<float> pooled(text_embedding_size_2);
      for (int c = 0; c < chunks; ++c) {
        const bool used = ids[77 * c] == 49406;
        std::vector<float> c1, c2;
        if (used) {
          c1.assign(e1.begin() + (size_t)77 * c * text_embedding_size,
                    e1.begin() + (size_t)77 * (c + 1) * text_embedding_size);
          c2.assign(e2.begin() + (size_t)77 * c * text_embedding_size_2,
                    e2.begin() + (size_t)77 * (c + 1) * text_embedding_size_2);
        }
        encodeChunk77(used ? c1 : empty.weighted_embeddings,
                      used ? c2 : empty.weighted_embeddings_2,
                      used ? ids + 77 * c : empty.ids.data(),
                      out_hidden + (size_t)77 * c * hid, pooled.data(),
                      used ? prompts.eosOf(first_chunk + c) : -1);
        // Upstream's rule: the pooled vector of the LAST chunk holding prompt.
        if (used) std::copy(pooled.begin(), pooled.end(), out_pooled);
      }
    };
    if (need_negative)
      side(prompts.negative_embeddings, prompts.negative_embeddings_2,
           prompts.ids.data(), cond.negHidden(), cond.negPooled(), 0);
    if (need_positive)
      side(prompts.positive_embeddings, prompts.positive_embeddings_2,
           prompts.ids.data() + seq_, cond.posHidden(), cond.posPooled(),
           (size_t)chunks);
    if (lowram_) releaseClips();
  }

  // Chunks of 77 the prompt fills (1..kMaxChunks), read as the encode lays them.
  int chunksOf(const std::string &text) {
    const auto p = text_encoder_.processWeightedPrompt(text, 77 * kMaxChunks);
    int used = 1;
    for (int c = 1; c < kMaxChunks; ++c)
      if (p.ids[77 * c] == 49406) used = c + 1;
    return used;
  }

  void beginDenoise(const GenerationRequest &req) override {
    // ⚠ nightmare (036): the CLIP sessions go BEFORE the UNet's is made. Two
    // resident CLIP sessions held MNN's thread pool (MNN_THREAD_POOL_MAX_TASKS),
    // so the UNet session got none and sampled on ONE core ("The ThreadPool has
    // been used to MNN_THREAD_POOL_MAX_TASKS, can't use thread pool"; 96% CPU on
    // the S25, 2026-10-19). Reloading them per prompt costs about a second.
    releaseClips();
    const int tokens = textSeqLen();
    // The session is resized once at load and the model is released right
    // after, so a live UNet can only serve the context length and backend it
    // was built for. Everything else reuses it: beginDenoise runs once per
    // request and twice per ultrafix pass, and a rebuild costs a multi-GB
    // reload.
    if (nets_[0] && mnn_unet_tokens_ == tokens && mnn_unet_opencl_ == req.use_opencl) return;
    nets_[0].reset();
    auto &net = loadStage(0, unet_path_, req);
    auto context = net.getSessionInput(sessions_[0], "encoder_hidden_states");
    net.resizeTensor(context, {1, tokens, 2048});
    net.resizeSession(sessions_[0]);
    if (req.use_opencl) net.updateCacheFile(sessions_[0]);
    net.releaseModel();
    mnn_unet_tokens_ = tokens;
    mnn_unet_opencl_ = req.use_opencl;
  }

  void runUnetStep(const GenerationRequest &, const float *latents_batch2,
                   float timestep, bool skip_uncond, Conditioning &cond,
                   float *out_batch2) override {
    auto &net = *nets_[0];
    auto session = sessions_[0];
    const int latent_count = 4 * sample_width * sample_height;
    for (int side = skip_uncond ? 1 : 0; side < 2; ++side) {
      for (const auto &[name, input] : net.getSessionInputAll(session)) {
        MNN::Tensor host(input, MNN::Tensor::CAFFE);
        if (name == "timestamp") {
          host.host<int32_t>()[0] = static_cast<int32_t>(timestep);
        } else {
          const float *source = nullptr;
          if (name == "sample") source = latents_batch2 + side * latent_count;
          else if (name == "encoder_hidden_states") source = side ? cond.posHidden() : cond.negHidden();
          else if (name == "text_embeds") source = side ? cond.posPooled() : cond.negPooled();
          else if (name == "time_ids") source = cond.time_ids.data() + side * 6;
          else throw std::runtime_error(name);
          memcpy(host.host<float>(), source, host.size());
        }
        input->copyFromHostTensor(&host);
      }
      const auto code = net.runSession(session);
      if (code != MNN::NO_ERROR) throw std::runtime_error(std::to_string(code));
      auto output = net.getSessionOutput(session, "output");
      MNN::Tensor host(output, MNN::Tensor::CAFFE);
      output->copyToHostTensor(&host);
      memcpy(out_batch2 + side * latent_count, host.host<float>(), latent_count * sizeof(float));
    }
  }

  static constexpr int kMaxChunks = 3;
  int seq_ = 77;

  void endDenoise() override {
    if (lowram_) nets_[0].reset();
  }

  void vaeEncode(const GenerationRequest &req, const float *image, float *mean,
                 float *std_dev) override {
    auto &net = loadStage(1, vae_encoder_path_, req);
    auto input = net.getSessionInput(sessions_[1], "input");
    MNN::Tensor host(input, MNN::Tensor::CAFFE);
    requireFloats(host, (size_t)3 * output_width * output_height, "vae encoder input");
    memcpy(host.host<float>(), image, host.size());
    input->copyFromHostTensor(&host);
    const auto code = net.runSession(sessions_[1]);
    if (code != MNN::NO_ERROR) throw std::runtime_error(std::to_string(code));
    for (const auto &[name, destination] : std::array<std::pair<const char *, float *>, 2>{{
             {"mean", mean}, {"std", std_dev}}}) {
      auto output = net.getSessionOutput(sessions_[1], name);
      MNN::Tensor output_host(output, MNN::Tensor::CAFFE);
      output->copyToHostTensor(&output_host);
      requireFloats(output_host, (size_t)4 * sample_width * sample_height, name);
      memcpy(destination, output_host.host<float>(), output_host.size());
    }
  }

  void vaeDecode(const GenerationRequest &req, const float *latents,
                 float *pixels) override {
    auto &net = loadStage(2, vae_decoder_path_, req);
    auto input = net.getSessionInput(sessions_[2], "input");
    MNN::Tensor host(input, MNN::Tensor::CAFFE);
    requireFloats(host, (size_t)4 * sample_width * sample_height, "vae decoder input");
    memcpy(host.host<float>(), latents, host.size());
    input->copyFromHostTensor(&host);
    const auto code = net.runSession(sessions_[2]);
    if (code != MNN::NO_ERROR) throw std::runtime_error(std::to_string(code));
    auto output = net.getSessionOutput(sessions_[2], "output");
    MNN::Tensor output_host(output, MNN::Tensor::CAFFE);
    output->copyToHostTensor(&output_host);
    requireFloats(output_host, (size_t)3 * output_width * output_height, "vae decoder output");
    memcpy(pixels, output_host.host<float>(), output_host.size());
  }

  void releaseTransientModels() override {
    if (!lowram_) return;
    releaseClips();
    for (auto &net : nets_) net.reset();
  }

 private:
  // nightmare (041): the tensor must hold exactly the floats the caller's buffer does (sized
  // from the Config.hpp globals); `host.size()` bytes were copied either way, so a size the VAE
  // was not built for read or wrote past the request's buffer.
  static void requireFloats(const MNN::Tensor &t, size_t want, const char *what) {
    if ((size_t)t.size() != want * sizeof(float))
      throw std::invalid_argument(std::string(what) + ": the model holds " +
                                  std::to_string(t.size() / sizeof(float)) + " values, the request " +
                                  std::to_string(want) + " (a size this VAE was not built for)");
  }

  MNN::Interpreter &loadStage(size_t stage, const std::string &path,
                              const GenerationRequest &req) {
    if (nets_[stage]) return *nets_[stage];
    if (lowram_) {
      releaseClips();
      for (size_t i = 0; i < nets_.size(); ++i)
        if (i != stage) nets_[i].reset();
    }
    nets_[stage].reset(createMnnInterpreterMmap(path.c_str()));
    if (!nets_[stage]) throw std::runtime_error(path);
    auto &net = *nets_[stage];
    MNN::ScheduleConfig config;
    MNN::BackendConfig backend;
    backend.memory = MNN::BackendConfig::Memory_Low;
    backend.precision = MNN::BackendConfig::Precision_Low;
    backend.power = MNN::BackendConfig::Power_High;
    config.backendConfig = &backend;
    config.type = stage == 0 && req.use_opencl ? MNN_FORWARD_OPENCL : MNN_FORWARD_CPU;
    config.numThread = 4;
    if (config.type == MNN_FORWARD_OPENCL) {
      config.mode = MNN_GPU_MEMORY_BUFFER | MNN_GPU_TUNING_FAST;
      net.setCacheFile((model_dir_ + "/unet.mnnc").c_str());
    }
    if (stage == 0) net.setSessionMode(MNN::Interpreter::Session_Resize_Defer);
    sessions_[stage] = net.createSession(config);
    // nightmare (041): drop the net too, or the next call takes `if (nets_[stage]) return` and
    // runs a null session.
    if (!sessions_[stage]) {
      nets_[stage].reset();
      throw std::runtime_error(path);
    }
    if (stage != 0) net.releaseModel();
    return net;
  }

  int tile_pixels_ = 640;
  // Only meaningful while nets_[0] is live; every reset path goes through the
  // null check in beginDenoise.
  int mnn_unet_tokens_ = 0;
  bool mnn_unet_opencl_ = false;
  std::array<std::unique_ptr<MNN::Interpreter>, 3> nets_;
  std::array<MNN::Session *, 3> sessions_{};
};

#endif  // PIPELINESDXLMNN_HPP
