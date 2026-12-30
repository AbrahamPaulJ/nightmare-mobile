#include <algorithm>
#include <atomic>
#include <chrono>
#include <cstring>
#include <filesystem>
#include <fstream>
#include <functional>
#include <cstdlib>
#include <iostream>
#include <limits>
#include <map>
#include <memory>
#include <mutex>
#include <random>
#include <sstream>
#include <string>
#include <vector>

#include "Config.hpp"
#include "DeviceProbe.hpp"
#include "Fp16Canary.hpp"
#include "MnnUtils.hpp"
#include "Pipeline.hpp"
#include "PipelineAnima.hpp"
#include "PipelineDit.hpp"
#include "PipelineControlNet.hpp"
#include "PipelineControlNetInpaint.hpp"
#include "PipelineSd15Cpu.hpp"
#include "PipelineSd15Inpaint.hpp"
#include "PipelineSd15Npu.hpp"
#include "PipelineSdxl.hpp"
#include "PipelineSdxlMnn.hpp"
#include "QnnRuntime.hpp"
#include "RequestParser.hpp"
#include "SDUtils.hpp"
#include "SafeTensor2MNN.hpp"
#include "Sha256.hpp"
#include "TextEncoder.hpp"
#include "Upscaler.hpp"
#include "VideoEndpoint.hpp"

// QNN Headers
#include "BuildId.hpp"
#include "Logger.hpp"
#include "PAL/GetOpt.hpp"
#include "QnnSampleAppUtils.hpp"

// External Libraries
#include "httplib.h"
#include "json.hpp"

// The server runs exactly one of three fixed model formats, selected by
// --type. Each format implies the full file layout under --model_dir, the
// diffusion backend (MNN vs QNN), and the CLIP pipeline; nothing else is
// configurable per component.
//   sd15cpu: tokenizer.json clip_v2.mnn pos_emb.bin token_emb.bin
//            unet.mnn vae_encoder.mnn vae_decoder.mnn
//   sd15npu: tokenizer.json clip_v2.mnn pos_emb.bin token_emb.bin
//            unet.bin vae_encoder.bin vae_decoder.bin [+resolution patches]
//   sd15npu_inpaint: same layout as sd15npu, but unet.bin is a 9-channel
//            SD1.5-inpainting graph ([latent 4 | mask 1 | masked latent 4]).
//            Requires image + mask; vae_encoder.bin is mandatory.
//   sdxl:    tokenizer.json clip.mnn pos_emb.bin token_emb.bin clip_2.mnn
//            pos_emb_2.bin token_emb_2.bin unet.bin vae_encoder.bin
//            vae_decoder.bin
//   anima:   tokenizer.json tokenizer_t5.json token_emb.bin clip.bin
//            unet_part1.bin unet_part2.bin vae_decoder.bin
//            [vae_encoder.bin] (optional; enables img2img/inpaint)
//   controlnet: tokenizer.json clip_v2.mnn pos_emb.bin token_emb.bin
//            controlnet.bin unet.bin vae.bin  (Qualcomm AI Hub canny bundle;
//            fixed 512x512, txt2img + canny hint only)
//   sd15npu_control_inpaint: the sd15npu_inpaint layout PLUS controlnet.bin.
//            unet.bin is a 16-input graph -- the 9-channel inpaint latent plus
//            12 down-block residuals and 1 mid-block residual. Uses its OWN
//            vae_encoder/vae_decoder, not the AI Hub bundle's decoder-only
//            vae.bin. Requires image + mask + control_image.
// SD15/SDXL CLIP runs on MNN (CPU); Anima's CLIP (clip.bin) runs on QNN/HTP
// (the C++ side still does the qwen token_emb lookup -> input_embedding).
struct ServerOptions {
  enum class ModelType {
    kSd15Cpu,
    kSd15Npu,
    kSd15NpuInpaint,
    kSdxl,
    // nightmare (036): upstream's SDXL on MNN (CPU, or the GPU via OpenCL).
    kSdxlMnn,
    kAnima,
    kControlNet,
    kSd15NpuControlInpaint,
    kZImage,
    kFlux2Klein,
    kQwenImage21,
    kKrea2,
    kWan,
    kIris,
    // nightmare (050): MiniMax-H3 / FastH3, video with audio (engine ABI 110).
    kH3
  };

  int port = 8081;
  std::string listen_address = "127.0.0.1";
  ModelType type = ModelType::kSd15Npu;
  std::string model_dir;
  std::string lib_dir;
  std::string patch_path;
  std::string safety_checker_path;
  float nsfw_threshold = 0.5f;
  bool use_v_pred = false;
  bool no_img2img = false;  // skip the VAE encoder entirely
  bool lowram = false;
  bool anima_seq_dit = false;  // (anima+lowram) never co-resident DiT halves
  bool upscaler_mode = false;
  bool convert_mode = false;
  bool convert_clip_skip_2 = false;
  bool device_info_mode = false;
  // Non-empty selects the fp16 canary mode; holds the dir with the pair.
  std::string fp16_probe_dir;
  // nightmare (059): an abstract-namespace Unix socket instead of TCP; empty = TCP.
  std::string unix_socket;
  // Z-Image / FLUX.2 Klein (upstream local-dream 7bbdfb0): all three DiT
  // modules on the Hexagon NPU, through libdit_engine.so.
  std::string dit_backend = "diffusion=HTP0,te=HTP0,vae=HTP0";
  // DIAGNOSTIC: NM_DIT_BACKEND overrides the device spec above, e.g.
  // "diffusion=CPU,te=CPU,vae=CPU". It exists to answer one question that
  // cannot be answered any other way -- whether a LoRA applied at runtime
  // reaches HTP-resident weights or only the CPU path -- and the app sets it
  // from Download/nightmare-dit-backend.txt (BackendProcess).
  std::string dit_params_backend;
  // nightmare (033): where a Wan package's umT5 and TAEHV are read when its own
  // directory lacks them. Wan 2.2 Fun Control is its own model (its own DiT) and
  // uses Wan 2.2 Turbo's encoder and decoder when Turbo is installed, so 3.6 GB
  // is not downloaded twice; the app passes Turbo's directory here.
  std::string wan_parts;
  int dit_threads = 4;
  int dit_vae_tile_size = 64;

  bool isSdxl() const { return type == ModelType::kSdxl || type == ModelType::kSdxlMnn; }
  bool isAnima() const { return type == ModelType::kAnima; }
  bool isMnn() const { return type == ModelType::kSd15Cpu || type == ModelType::kSdxlMnn; }
  // DiT formats served by libdit_engine.so: no fixed canvas, no QNN contexts.
  bool isDit() const {
    return type == ModelType::kZImage || type == ModelType::kFlux2Klein ||
           type == ModelType::kQwenImage21 || type == ModelType::kKrea2 ||
           type == ModelType::kWan || type == ModelType::kIris || type == ModelType::kH3;
  }
  // Wan 2.2 TI2V: text/image to video through /video (backend 028).
  bool isWan() const { return type == ModelType::kWan; }
  // nightmare (050): MiniMax-H3, and every type /video serves (its tokenizer is inside the engine).
  bool isH3() const { return type == ModelType::kH3; }
  bool isVideo() const { return isWan() || isH3(); }
};

static void showHelp() {
  std::cout
      << "Usage:\n"
         "  stable_diffusion_core --type <sd15cpu|sd15npu|sdxl> "
         "--model_dir <dir> [--lib_dir <dir>] [options]\n"
         "  stable_diffusion_core --upscaler_mode [--lib_dir <dir>] "
         "[options]\n"
         "  stable_diffusion_core --convert <dir> [--clip_skip_2]\n"
         "\n"
         "Modes:\n"
         "  --type <type>          Model format: sd15cpu (MNN), sd15npu "
         "(QNN), sd15npu_inpaint (QNN), sd15npu_control_inpaint (QNN), sdxl "
         "(QNN), anima (QNN), controlnet (QNN), zimage/klein/qwen21/krea2/iris (DiT "
         "engine)\n"
         "  --upscaler_mode        Upscale-only server, no diffusion model\n"
         "  --device_info          Print HTP vtcm/arch as JSON and exit "
         "(needs --lib_dir only)\n"
         "  --fp16_probe <dir>     Load the fp16 canary pair in <dir> and "
         "print the verdict as JSON (needs --lib_dir)\n"
         "  --convert <dir>        Convert model.safetensors in <dir> to MNN "
         "and exit\n"
         "\n"
         "Paths:\n"
         "  --model_dir <dir>      Directory with the fixed per-type model "
         "files\n"
         "  --lib_dir <dir>        Directory with libQnnHtp.so / "
         "libQnnSystem.so (QNN types)\n"
         "  --patch <file>         zstd resolution patch for unet.bin "
         "(sd15npu)\n"
         "  --safety_checker <f>   NSFW checker MNN model\n"
         "\n"
         "Options:\n"
         "  --port <n>             HTTP port (default 8081)\n"
         "  --listen_all           Listen on 0.0.0.0 instead of 127.0.0.1\n"
         "  --unix_socket <name>   Listen on the abstract Unix socket @<name> "
         "instead of TCP\n"
         "  --no_img2img           Do not load the VAE encoder\n"
         "  --use_v_pred           v-prediction model\n"
         "  --lowram               (sdxl/anima) load/release models per stage;\n"
         "                         (zimage/klein) stream the text encoder from "
         "disk\n"
         "  --anima_seq_dit        (anima+lowram) never keep both DiT halves "
         "resident; for 12GB devices\n"
         "  --dit_params_backend <spec>  (zimage/klein) engine parameter "
         "residency, e.g. all=disk; overrides --lowram\n"
         "  --wan_parts <dir>      (wan) read umt5.gguf / tae.safetensors from here "
         "when --model_dir lacks them\n"
         "  --clip_skip_2          (convert) export CLIP with skip 2\n"
         "  --log_level <n>        QNN log level\n"
         "  --version              Print QNN SDK build id\n"
         "  --help                 Show this help\n";
}

static void showHelpAndExit(std::string &&error) {
  std::cerr << "ERROR: " << error << "\n";
  showHelp();
  std::exit(EXIT_FAILURE);
}

static ServerOptions processCommandLine(int argc, char **argv) {
  using namespace qnn::tools;
  enum OPTIONS {
    OPT_HELP = 0,
    OPT_VERSION,
    OPT_TYPE,
    OPT_MODEL_DIR,
    OPT_LIB_DIR,
    OPT_PORT,
    OPT_LISTEN_ALL,
    OPT_NO_IMG2IMG,
    OPT_USE_V_PRED,
    OPT_SAFETY_CHECKER,
    OPT_CONVERT,
    OPT_CONVERT_CLIP_SKIP_2,
    OPT_PATCH,
    OPT_UPSCALER_MODE,
    OPT_LOWRAM,
    OPT_ANIMA_SEQ_DIT,
    OPT_DIT_PARAMS_BACKEND,
    OPT_WAN_PARTS,
    OPT_LOG_LEVEL,
    OPT_DEVICE_INFO,
    OPT_FP16_PROBE,
    OPT_UNIX_SOCKET
  };
  static struct pal::Option s_longOptions[] = {
      {"help", pal::no_argument, NULL, OPT_HELP},
      {"version", pal::no_argument, NULL, OPT_VERSION},
      {"type", pal::required_argument, NULL, OPT_TYPE},
      {"model_dir", pal::required_argument, NULL, OPT_MODEL_DIR},
      {"lib_dir", pal::required_argument, NULL, OPT_LIB_DIR},
      {"port", pal::required_argument, NULL, OPT_PORT},
      {"listen_all", pal::no_argument, NULL, OPT_LISTEN_ALL},
      {"no_img2img", pal::no_argument, NULL, OPT_NO_IMG2IMG},
      {"use_v_pred", pal::no_argument, NULL, OPT_USE_V_PRED},
      {"safety_checker", pal::required_argument, NULL, OPT_SAFETY_CHECKER},
      {"convert", pal::required_argument, NULL, OPT_CONVERT},
      {"clip_skip_2", pal::no_argument, NULL, OPT_CONVERT_CLIP_SKIP_2},
      {"patch", pal::required_argument, NULL, OPT_PATCH},
      {"upscaler_mode", pal::no_argument, NULL, OPT_UPSCALER_MODE},
      {"lowram", pal::no_argument, NULL, OPT_LOWRAM},
      {"anima_seq_dit", pal::no_argument, NULL, OPT_ANIMA_SEQ_DIT},
      {"dit_params_backend", pal::required_argument, NULL,
       OPT_DIT_PARAMS_BACKEND},
      {"wan_parts", pal::required_argument, NULL, OPT_WAN_PARTS},
      {"log_level", pal::required_argument, NULL, OPT_LOG_LEVEL},
      {"device_info", pal::no_argument, NULL, OPT_DEVICE_INFO},
      {"fp16_probe", pal::required_argument, NULL, OPT_FP16_PROBE},
      {"unix_socket", pal::required_argument, NULL, OPT_UNIX_SOCKET},
      {NULL, 0, NULL, 0}};

  ServerOptions opts;
  std::string typeStr;
  QnnLog_Level_t logLevel = QNN_LOG_LEVEL_ERROR;
  int longIndex = 0, opt = 0;
  while ((opt = pal::getOptLongOnly(argc, argv, "", s_longOptions,
                                    &longIndex)) != -1) {
    switch (opt) {
      case OPT_HELP:
        showHelp();
        std::exit(EXIT_SUCCESS);
        break;
      case OPT_VERSION:
        std::cout << "QNN SDK " << qnn::tools::getBuildId() << "\n";
        std::exit(EXIT_SUCCESS);
        break;
      case OPT_TYPE:
        typeStr = pal::g_optArg;
        break;
      case OPT_MODEL_DIR:
        opts.model_dir = pal::g_optArg;
        break;
      case OPT_LIB_DIR:
        opts.lib_dir = pal::g_optArg;
        break;
      case OPT_PORT:
        opts.port = std::stoi(pal::g_optArg);
        break;
      case OPT_LISTEN_ALL:
        opts.listen_address = "0.0.0.0";
        break;
      case OPT_NO_IMG2IMG:
        opts.no_img2img = true;
        break;
      case OPT_USE_V_PRED:
        opts.use_v_pred = true;
        break;
      case OPT_SAFETY_CHECKER:
        opts.safety_checker_path = pal::g_optArg;
        break;
      case OPT_CONVERT:
        opts.convert_mode = true;
        opts.model_dir = pal::g_optArg;
        break;
      case OPT_CONVERT_CLIP_SKIP_2:
        opts.convert_clip_skip_2 = true;
        break;
      case OPT_PATCH:
        opts.patch_path = pal::g_optArg;
        break;
      case OPT_UPSCALER_MODE:
        opts.upscaler_mode = true;
        break;
      case OPT_LOWRAM:
        opts.lowram = true;
        break;
      case OPT_ANIMA_SEQ_DIT:
        opts.anima_seq_dit = true;
        break;
      case OPT_DIT_PARAMS_BACKEND:
        opts.dit_params_backend = pal::g_optArg;
        break;
      case OPT_WAN_PARTS:
        opts.wan_parts = pal::g_optArg;
        break;
      case OPT_DEVICE_INFO:
        opts.device_info_mode = true;
        break;
      case OPT_UNIX_SOCKET:
        opts.unix_socket = pal::g_optArg;
        break;
      case OPT_FP16_PROBE:
        opts.fp16_probe_dir = pal::g_optArg;
        break;
      case OPT_LOG_LEVEL:
        logLevel = sample_app::parseLogLevel(pal::g_optArg);
        if (logLevel != QNN_LOG_LEVEL_MAX) {
          if (!qnn::log::setLogLevel(logLevel))
            showHelpAndExit("Unable to set log level.");
        }
        break;
      default:
        showHelpAndExit("Invalid argument passed.");
    }
  }

  // ⚠ Must precede the --type / --model_dir checks: the whole point of the
  // probe is to run on a phone with nothing downloaded yet.
  if (opts.upscaler_mode || opts.convert_mode || opts.device_info_mode ||
      !opts.fp16_probe_dir.empty())
    return opts;

  if (typeStr == "sd15cpu")
    opts.type = ServerOptions::ModelType::kSd15Cpu;
  else if (typeStr == "sdxl")
    opts.type = ServerOptions::ModelType::kSdxl;
  else if (typeStr == "sdxlmnn")
    opts.type = ServerOptions::ModelType::kSdxlMnn;
  else if (typeStr == "sd15npu")
    opts.type = ServerOptions::ModelType::kSd15Npu;
  else if (typeStr == "sd15npu_inpaint")
    opts.type = ServerOptions::ModelType::kSd15NpuInpaint;
  else if (typeStr == "anima")
    opts.type = ServerOptions::ModelType::kAnima;
  else if (typeStr == "controlnet")
    opts.type = ServerOptions::ModelType::kControlNet;
  else if (typeStr == "sd15npu_control_inpaint")
    opts.type = ServerOptions::ModelType::kSd15NpuControlInpaint;
  else if (typeStr == "zimage")
    opts.type = ServerOptions::ModelType::kZImage;
  else if (typeStr == "klein")
    opts.type = ServerOptions::ModelType::kFlux2Klein;
  else if (typeStr == "qwen21")
    opts.type = ServerOptions::ModelType::kQwenImage21;
  else if (typeStr == "krea2")
    opts.type = ServerOptions::ModelType::kKrea2;
  else if (typeStr == "wan")
    opts.type = ServerOptions::ModelType::kWan;
  else if (typeStr == "iris")
    opts.type = ServerOptions::ModelType::kIris;
  else if (typeStr == "h3")
    opts.type = ServerOptions::ModelType::kH3;
  else
    showHelpAndExit(typeStr.empty() ? "Missing --type"
                                    : "Invalid --type: " + typeStr);
  if (opts.model_dir.empty()) showHelpAndExit("Missing --model_dir");
  return opts;
}

// Converts model.safetensors (plus any lora.N.safetensors next to it) in the
// model directory to MNN format, then exits.
static void runConvertMode(const ServerOptions &opts) {
  if (!std::filesystem::exists(opts.model_dir)) {
    showHelpAndExit("Model directory does not exist: " + opts.model_dir);
  }
  std::string model_name = "model.safetensors";
  auto model_path = std::filesystem::path(opts.model_dir) / model_name;
  if (!std::filesystem::exists(model_path)) {
    showHelpAndExit("Model file does not exist");
  }

  std::vector<std::string> loras;
  std::vector<float> lora_weights;
  for (int i = 1;; ++i) {
    std::string lora_filename = "lora." + std::to_string(i) + ".safetensors";
    auto lora_path = std::filesystem::path(opts.model_dir) / lora_filename;
    if (!std::filesystem::exists(lora_path)) {
      break;
    }
    loras.push_back(lora_filename);

    std::string weight_filename = "lora." + std::to_string(i) + ".weight";
    auto weight_path = std::filesystem::path(opts.model_dir) / weight_filename;
    float weight = 1.0f;

    if (std::filesystem::exists(weight_path)) {
      std::ifstream weight_file(weight_path);
      if (weight_file.is_open()) {
        weight_file >> weight;
        weight_file.close();
      }
    }
    lora_weights.push_back(weight);
  }

  generateMNNModels(opts.model_dir, model_name, opts.convert_clip_skip_2, loras,
                    lora_weights);
}

// Verifies the fixed per-type file layout under --model_dir and constructs
// the matching pipeline (not yet initialized).
// A DiT package's SHARED parts, beside the model directories rather than
// inside one.
//
// A DiT family loads plain weights at run time, so a user can bring their own
// `dit.safetensors` -- but the text encoder, VAE and tokenizer that go with it
// are ours and identical for every model of that family. Copying 2.6 GB of
// them into each imported model is the alternative, and it is the whole reason
// this exists.
//
// Symlinks are not an option: the models live on Android's FUSE-emulated
// external storage, where neither symlinks nor hard links work.
static constexpr const char *kDitSharedDir = "_dit_shared";

// One model file: the model's OWN directory first, then the shared one.
//
// Returns the model's own path when neither exists, so the caller's "File not
// found" names the file the user expects rather than an internal fallback.
static std::string ditFile(const std::filesystem::path &dir, const char *name) {
  const auto own = dir / name;
  if (std::filesystem::exists(own)) return own.string();
  const auto shared = dir.parent_path() / kDitSharedDir / name;
  if (std::filesystem::exists(shared)) return shared.string();
  return own.string();
}

static std::unique_ptr<Pipeline> createPipeline(const ServerOptions &opts,
                                                TextEncoder &text_encoder) {
  const std::filesystem::path dir(opts.model_dir);
  const bool sdxl = opts.isSdxl();
  const bool anima = opts.isAnima();

  // Z-Image / FLUX.2-Klein: the engine reads the weights itself, so the core
  // only checks that the package is complete and hands over the paths. The
  // engine .so ships in the APK's native library directory, which the app
  // passes as --lib_dir for these types; its FastRPC skels are copied from
  // assets into the runtime directory on the DSP search path.
  // Wan 2.2 TI2V 5B (backend 028, engine ABI 106): a GGUF DiT, a umT5 text
  // encoder and the TAEHV tiny decoder, all in the model's own directory. The
  // text encoder runs on the CPU from a memory map, as measured with sd-cli
  // (docs/VIDEO-GGML.md): ~5 s for a short prompt, and its pages stay
  // reclaimable instead of pinned beside the DiT.
  // nightmare (050): MiniMax-H3 / FastH3 (engine ABI 110): dit.gguf, the video VAE vae.gguf, the audio VAE
  // audio_vae.safetensors and the ClipProj projection clipproj.safetensors in the model's own directory; the
  // Qwen3-VL-4B encoder llm.gguf there or in --wan_parts (Krea 2's). The projection reaches the engine as
  // NM_H3_CLIPPROJ (dit/076), set before the engine loads.
  if (opts.isH3()) {
    auto h3Part = [&](const char *name) {
      const auto own = dir / name;
      if (std::filesystem::exists(own) || opts.wan_parts.empty()) return own.string();
      // nightmare (056): --wan_parts may name several folders, nearest first (a:b): H3 Reference borrows from FastH3,
      // which leaves llm.gguf in Krea 2's. The first folder names a part none of them holds, for the error.
      std::stringstream dirs(opts.wan_parts);
      std::string folder, first;
      while (std::getline(dirs, folder, ':')) {
        const auto part = std::filesystem::path(folder) / name;
        if (first.empty()) first = part.string();
        if (std::filesystem::exists(part)) return part.string();
      }
      return first;
    };
    const std::string dit_path = (dir / "dit.gguf").string();
    const std::string llm_path = h3Part("llm.gguf");
    // nightmare (055): every part may be the donor's (--wan_parts): H3 Reference (Ref2VA) ships only its DiT and
    // borrows FastH3's encoder, VAEs and ClipProj; a vision tower, when present, reads its reference pictures.
    const std::string vae_path = h3Part("vae.gguf");
    const std::string audio_vae_path = h3Part("audio_vae.safetensors");
    const std::string clipproj_path = h3Part("clipproj.safetensors");
    const std::string llm_vision_path =
        std::filesystem::exists(h3Part("llm_vision.gguf")) ? h3Part("llm_vision.gguf") : "";
    for (const auto &p : {dit_path, llm_path, vae_path, audio_vae_path, clipproj_path}) {
      if (!std::filesystem::exists(p)) showHelpAndExit("File not found: " + p);
    }
    setenv("NM_H3_CLIPPROJ", clipproj_path.c_str(), 1);
    if (opts.lib_dir.empty()) showHelpAndExit("Missing --lib_dir for DiT");
    const std::string engine_path =
        (std::filesystem::path(opts.lib_dir) / "libdit_engine.so").string();
    if (!std::filesystem::exists(engine_path))
      showHelpAndExit("DiT engine not installed: " + engine_path);
    std::string backend = "diffusion=HTP0,te=CPU,vae=HTP0";
    if (const char *env_backend = std::getenv("NM_DIT_BACKEND");
        env_backend != nullptr && *env_backend != '\0') {
      backend = env_backend;
      std::cout << "NM_DIT_BACKEND override: " << backend << std::endl;
    }
    return std::make_unique<PipelineDit>(
        text_encoder, opts.model_dir, engine_path, dit_path, llm_path, llm_vision_path, vae_path,
        DIT_MODEL_WAN, backend, opts.dit_params_backend, opts.dit_threads,
        /*vae_tile_size=*/0, /*img2img_enabled=*/false, /*lora_apply_mode=*/0,
        /*t5xxl_path=*/"", /*taesd_path=*/"", audio_vae_path);
  }

  if (opts.isWan()) {
    // The DiT is always the model's own; the encoder and decoder may be another
    // Wan package's (--wan_parts), and the model's own copy wins when it has one.
    auto wanPart = [&](const char *name) {
      const auto own = dir / name;
      if (std::filesystem::exists(own) || opts.wan_parts.empty()) return own.string();
      return (std::filesystem::path(opts.wan_parts) / name).string();
    };
    const std::string dit_path = (dir / "dit.gguf").string();
    const std::string t5_path = wanPart("umt5.gguf");
    const std::string tae_path = wanPart("tae.safetensors");
    for (const auto &p : {dit_path, t5_path, tae_path}) {
      if (!std::filesystem::exists(p)) showHelpAndExit("File not found: " + p);
    }
    if (opts.lib_dir.empty()) showHelpAndExit("Missing --lib_dir for DiT");
    const std::string engine_path =
        (std::filesystem::path(opts.lib_dir) / "libdit_engine.so").string();
    if (!std::filesystem::exists(engine_path))
      showHelpAndExit("DiT engine not installed: " + engine_path);
    std::string backend = "diffusion=HTP0,te=CPU,vae=HTP0";
    if (const char *env_backend = std::getenv("NM_DIT_BACKEND");
        env_backend != nullptr && *env_backend != '\0') {
      backend = env_backend;
      std::cout << "NM_DIT_BACKEND override: " << backend << std::endl;
    }
    return std::make_unique<PipelineDit>(
        text_encoder, opts.model_dir, engine_path, dit_path, "", "", "",
        DIT_MODEL_WAN, backend, opts.dit_params_backend, opts.dit_threads,
        /*vae_tile_size=*/0, /*img2img_enabled=*/false, /*lora_apply_mode=*/0,
        t5_path, tae_path);
  }

  if (opts.isDit()) {
    // The weights are the model's own; the rest may be shared ([ditFile]).
    // Qwen Image 2.1 (upstream local-dream 440899f) ships its DiT as GGUF and
    // adds the VLM's vision tower, which native editing needs.
    const bool qwen = opts.type == ServerOptions::ModelType::kQwenImage21;
    // Krea 2 Turbo (the fork's e70d89b): a Qwen3-VL-4B text encoder and the
    // Wan 2.1 VAE -- like Qwen, none of it is the shared FLUX.2 parts.
    const bool krea2 = opts.type == ServerOptions::ModelType::kKrea2;
    // Iris-3B (dit/022): Qwen3-VL-4B like Krea 2, and NO VAE -- it denoises
    // pixels, so the engine decodes with its pass-through VAE.
    const bool iris = opts.type == ServerOptions::ModelType::kIris;
    const bool own_only = qwen || krea2 || iris;
    // The DiT may be GGUF in ANY family (FLUX.2 Klein 9B ships as Q4_0): the
    // engine picks the loader by extension. A `dit.gguf` wins when both exist.
    std::string dit_path = (dir / "dit.gguf").string();
    if (!std::filesystem::exists(dit_path))
      dit_path = (dir / "dit.safetensors").string();
    // ⚠ Qwen and Krea 2 read their OWN directory only. `_dit_shared` holds the
    // FLUX.2 / Z-Image parts (a Qwen3-4B text encoder, their VAE); a package
    // missing one must fail, not load the wrong family's file in silence.
    // Klein 9B keeps [ditFile]: its own Qwen3-8B wins over the shared 4B.
    // nightmare (040): an own-only package may borrow a SIBLING's parts (--wan_parts, the app's
    // ModelSpec.partsFrom): MOSS-Image Base reads SFT's Qwen3.5 encoder, VAE and tokenizer. The
    // model's own copy still wins; with no donor this is the old own-only lookup.
    const auto own = [&](const char *name) {
      const auto mine = dir / name;
      if (std::filesystem::exists(mine) || opts.wan_parts.empty()) return mine.string();
      const auto donor = std::filesystem::path(opts.wan_parts) / name;
      return std::filesystem::exists(donor) ? donor.string() : mine.string();
    };
    std::string llm_path =
        own_only ? own("llm.gguf") : ditFile(dir, "llm.gguf");
    // nightmare (049): a krea2 launch whose folder holds a vision tower passes it too: Fibo 2.0 Edit
    // reads its reference picture through Qwen3-VL's vision (dit/056). No other krea2 package has one.
    std::string llm_vision_path =
        qwen ? own("llm_vision.gguf")
        : (krea2 && std::filesystem::exists(own("llm_vision.gguf"))) ? own("llm_vision.gguf")
                                                                      : "";
    std::string vae_path = iris       ? ""
                           : own_only ? own("vae.safetensors")
                                      : ditFile(dir, "vae.safetensors");
    for (const auto &p : {dit_path, llm_path, vae_path}) {
      if (p.empty()) continue;
      if (!std::filesystem::exists(p)) showHelpAndExit("File not found: " + p);
    }
    if (qwen && !std::filesystem::exists(llm_vision_path))
      showHelpAndExit("File not found: " + llm_vision_path);
    if (opts.lib_dir.empty()) showHelpAndExit("Missing --lib_dir for DiT");
    // The text encoder is a 4B LLM used once per request; streaming its
    // parameters from disk trades a few seconds for the headroom the DiT
    // itself needs on 12GB devices.
    //
    // Qwen Image 2.1 is 10.8 GB on disk against a 12 GB phone, so every
    // component is loaded lazily and dropped at the end of its stage
    // ("all=disk", upstream's default since 440899f): TE, DiT and VAE are
    // never co-resident. ⚠ Upstream made it the default for EVERY DiT; here
    // it is Qwen only until FLUX.2/Z-Image are measured with it.
    //
    // Krea 2 Turbo is 9.5 GB on disk (a 6.8 GB MXFP4 DiT), so it runs like
    // Qwen. An explicit --dit_params_backend beats EVERYTHING (since 022): it
    // is how FLUX.2 Klein 9B was measured, and how Qwen's FP8 DiT is measured
    // at upstream alpha.4's te=disk against our all=disk.
    const std::string params_backend =
        !opts.dit_params_backend.empty() ? opts.dit_params_backend
        : own_only                       ? "all=disk"
        : opts.lowram                    ? "te=disk"
                                         : "";
    // DIAGNOSTIC override, read once at launch. Answering "does a runtime
    // LoRA reach HTP-resident weights" needs the SAME build to run the same
    // request on the CPU path, and nothing else can ask that question.
    std::string dit_backend = opts.dit_backend;
    if (const char *env_backend = std::getenv("NM_DIT_BACKEND");
        env_backend != nullptr && *env_backend != '\0') {
      dit_backend = env_backend;
      std::cout << "NM_DIT_BACKEND override: " << dit_backend << std::endl;
    }
    // DIAGNOSTIC: 1 = immediately, 2 = at_runtime, unset/0 = the engine
    // decides. AUTO picked at_runtime on this single-device HTP0 context and
    // the adapter never reached the NPU's weights (../docs/ROADMAP.md 2f).
    int lora_apply_mode = 0;
    if (const char *env_mode = std::getenv("NM_DIT_LORA_MODE");
        env_mode != nullptr && *env_mode != '\0') {
      lora_apply_mode = std::atoi(env_mode);
      std::cout << "NM_DIT_LORA_MODE override: " << lora_apply_mode
                << std::endl;
    }
    const std::string engine_path =
        (std::filesystem::path(opts.lib_dir) / "libdit_engine.so").string();
    if (!std::filesystem::exists(engine_path))
      showHelpAndExit("DiT engine not installed: " + engine_path);
    // ⚠ The engine has no Krea 2 kind, and needs none for text to image: the
    // wrapper reads `kind` ONLY to pick the reference-image preset, and
    // stable-diffusion.cpp detects the architecture from the weights. Z-Image
    // is the kind that is not an edit model, so PipelineDit refuses a
    // reference for it rather than sending Krea 2 a FLUX.2 preset.
    const dit_model_kind kind =
        opts.type == ServerOptions::ModelType::kZImage || krea2 || iris
            ? DIT_MODEL_Z_IMAGE
        : qwen ? DIT_MODEL_QWEN_IMAGE_2_1
               : DIT_MODEL_FLUX2_KLEIN;
    // ⭐ nightmare (052): NM_DIT_TAESD names a tiny decoder (taef2 for the FLUX.2 VAE) that decodes instead of the
    // VAE. The app sets it on the GPU route, where the VAE's convolutions took minutes and 488 ms dispatches
    // (docs/GPU-ROUTES.md 8). Unset or missing: the VAE decodes, as before.
    std::string taesd_path;
    if (const char *env_tae = std::getenv("NM_DIT_TAESD");
        env_tae != nullptr && *env_tae != '\0' && std::filesystem::exists(env_tae)) {
      taesd_path = env_tae;
      std::cout << "NM_DIT_TAESD: " << taesd_path << std::endl;
    }
    // nightmare (052): the GPU route leaves the CPU free for the text encoder and the decoder, so the app asks for
    // 8 (Klein 1024^2 in sd-cli: text 12 against 19 s, taef2 12 against 17 s on 4). Unset: 4, as before.
    int dit_threads = opts.dit_threads;
    if (const char *env_threads = std::getenv("NM_DIT_THREADS");
        env_threads != nullptr && std::atoi(env_threads) > 0) {
      dit_threads = std::atoi(env_threads);
      std::cout << "NM_DIT_THREADS: " << dit_threads << std::endl;
    }
    return std::make_unique<PipelineDit>(
        text_encoder, opts.model_dir, engine_path, dit_path, llm_path,
        llm_vision_path, vae_path, kind,
        dit_backend, params_backend, dit_threads,
        opts.dit_vae_tile_size, !opts.no_img2img, lora_apply_mode,
        /*t5xxl_path=*/"", taesd_path);
  }

  // Anima: Qwen "CLIP" (clip.bin, QNN) + split DiT (unet_part1/2.bin) + 16-ch
  // VAE. The Qwen text encoder uses RoPE internally, so there is no
  // pos_emb.bin.
  if (anima) {
    std::string clip_path = (dir / "clip.bin").string();
    std::string unet_part1_path = (dir / "unet_part1.bin").string();
    std::string unet_part2_path = (dir / "unet_part2.bin").string();
    std::string vae_decoder_path = (dir / "vae_decoder.bin").string();
    std::string vae_encoder_path =
        opts.no_img2img ? "" : (dir / "vae_encoder.bin").string();

    std::vector<std::string> required = {
        (dir / "tokenizer.json").string(),
        (dir / "tokenizer_t5.json").string(),
        clip_path,
        unet_part1_path,
        unet_part2_path,
        vae_decoder_path,
        (dir / "token_emb.bin").string(),
    };
    if (!vae_encoder_path.empty()) required.push_back(vae_encoder_path);
    for (const auto &p : required) {
      if (!std::filesystem::exists(p)) showHelpAndExit("File not found: " + p);
    }
    return std::make_unique<PipelineAnima>(
        text_encoder, opts.model_dir, clip_path, unet_part1_path,
        unet_part2_path, vae_decoder_path, vae_encoder_path, opts.lowram,
        opts.anima_seq_dit);
  }

  // ControlNet: AI Hub canny bundle graphs + the standard SD1.5 CLIP-side
  // files (tokenizer / MNN CLIP / embedding tables from any sd15 build).
  if (opts.type == ServerOptions::ModelType::kControlNet) {
    std::string clip_path = (dir / "clip_v2.mnn").string();
    std::string controlnet_path = (dir / "controlnet.bin").string();
    std::string unet_path = (dir / "unet.bin").string();
    std::string vae_path = (dir / "vae.bin").string();
    std::vector<std::string> required = {
        (dir / "tokenizer.json").string(),
        clip_path,
        controlnet_path,
        unet_path,
        vae_path,
        (dir / "pos_emb.bin").string(),
        (dir / "token_emb.bin").string(),
    };
    for (const auto &p : required) {
      if (!std::filesystem::exists(p)) showHelpAndExit("File not found: " + p);
    }
    return std::make_unique<PipelineControlNet>(text_encoder, opts.model_dir,
                                                clip_path, controlnet_path,
                                                unet_path, vae_path);
  }

  const std::string ext = opts.isMnn() ? ".mnn" : ".bin";
  std::string clip_path = (dir / (sdxl ? "clip.mnn" : "clip_v2.mnn")).string();
  std::string clip2_path = sdxl ? (dir / "clip_2.mnn").string() : "";
  std::string unet_path = (dir / ("unet" + ext)).string();
  std::string vae_decoder_path = (dir / ("vae_decoder" + ext)).string();
  std::string vae_encoder_path =
      opts.no_img2img ? "" : (dir / ("vae_encoder" + ext)).string();

  std::vector<std::string> required = {
      (dir / "tokenizer.json").string(),
      clip_path,
      unet_path,
      vae_decoder_path,
      (dir / "pos_emb.bin").string(),
      (dir / "token_emb.bin").string(),
  };
  if (!vae_encoder_path.empty()) required.push_back(vae_encoder_path);
  if (sdxl) {
    required.push_back(clip2_path);
    required.push_back((dir / "pos_emb_2.bin").string());
    required.push_back((dir / "token_emb_2.bin").string());
  }
  for (const auto &p : required) {
    if (!std::filesystem::exists(p)) showHelpAndExit("File not found: " + p);
  }

  switch (opts.type) {
    case ServerOptions::ModelType::kSd15Cpu:
      return std::make_unique<PipelineSd15Cpu>(
          text_encoder, opts.model_dir, clip_path, unet_path, vae_decoder_path,
          vae_encoder_path, opts.use_v_pred);
    case ServerOptions::ModelType::kSd15Npu:
      return std::make_unique<PipelineSd15Npu>(
          text_encoder, opts.model_dir, clip_path, unet_path, vae_decoder_path,
          vae_encoder_path, opts.patch_path, opts.use_v_pred);
    case ServerOptions::ModelType::kSd15NpuInpaint:
      // Same file layout as sd15npu -- only unet.bin differs (9-channel
      // conv_in). CLIP and both VAE graphs are reused from a standard sd15
      // build, the way the controlnet dir borrows its CLIP files.
      return std::make_unique<PipelineSd15Inpaint>(
          text_encoder, opts.model_dir, clip_path, unet_path, vae_decoder_path,
          vae_encoder_path, opts.patch_path, opts.use_v_pred);
    case ServerOptions::ModelType::kSd15NpuControlInpaint: {
      // The sd15npu_inpaint layout PLUS controlnet.bin. Its own VAE graphs are
      // used, not the AI Hub bundle's -- inpainting needs an ENCODER, and that
      // bundle ships a decoder only.
      std::string controlnet_path = (dir / "controlnet.bin").string();
      if (!std::filesystem::exists(controlnet_path))
        showHelpAndExit("File not found: " + controlnet_path);
      if (vae_encoder_path.empty())
        showHelpAndExit(
            "sd15npu_control_inpaint needs a VAE encoder; --no-img2img is "
            "incompatible with inpainting");
      return std::make_unique<PipelineControlNetInpaint>(
          text_encoder, opts.model_dir, clip_path, unet_path, vae_decoder_path,
          vae_encoder_path, opts.patch_path, opts.use_v_pred, controlnet_path);
    }
    case ServerOptions::ModelType::kSdxlMnn:
      return std::make_unique<PipelineSdxlMnn>(
          text_encoder, opts.model_dir, clip_path, clip2_path, unet_path,
          vae_decoder_path, vae_encoder_path, opts.use_v_pred, opts.lowram);
    case ServerOptions::ModelType::kSdxl:
    default:
      return std::make_unique<PipelineSdxl>(
          text_encoder, opts.model_dir, clip_path, clip2_path, unet_path,
          vae_decoder_path, vae_encoder_path, opts.use_v_pred, opts.lowram);
  }
}

// Encodes the final image per the requested wire format and wraps it base64.
static std::string encodeResultImage(const GenerationResult &result,
                                     const std::string &format) {
  if (format == "jpeg") {
    auto jpeg = encodeJPEG(result.image_data, result.width, result.height, 95,
                           result.channels);
    return base64_encode(std::string(jpeg.begin(), jpeg.end()));
  }
  if (format == "png") {
    auto png = encodePNG(result.image_data, result.width, result.height,
                         result.channels);
    return base64_encode(std::string(png.begin(), png.end()));
  }
  return base64_encode(
      std::string(result.image_data.begin(), result.image_data.end()));
}

// Serializes generations: the pipelines share MNN sessions and the global IO
// dimensions, so two requests must never run generate() concurrently (e.g. a
// new request arriving while an aborted one is still winding down).
static std::mutex g_generation_mutex;

// nightmare (054): an imported ESRGAN (a .pth / .safetensors) upscales through the DiT engine's ABI 111
// upscale(), from ANY process: the engine file, and whether this process runs a DiT (then the NPU is
// the engine's own; a QNN pipeline's process keeps it on the CPU, never a second NPU session beside it).
static std::string g_dit_engine_path;
static bool g_dit_process = false;

static std::vector<uint8_t> ggmlUpscale(const std::vector<uint8_t> &rgb, int w, int h,
                                        const std::string &model, const std::string &device,
                                        int *out_w, int *out_h, int *factor) {
  // ⚠ Never dlclose: in a DiT process this is the handle PipelineDit holds.
  void *handle = dlopen(g_dit_engine_path.c_str(), RTLD_NOW | RTLD_LOCAL);
  if (!handle) throw std::runtime_error(std::string("cannot load the DiT engine: ") + dlerror());
  auto get_api = reinterpret_cast<dit_engine_get_api_fn>(dlsym(handle, "dit_engine_get_api"));
  const dit_engine_api *api = get_api ? get_api(DIT_ENGINE_ABI_VERSION) : nullptr;
  if (!api && get_api) api = get_api(DIT_ENGINE_ABI_OLDEST);  // nightmare (060): upscale() is older than either
  if (!api || !api->upscale)
    throw std::runtime_error("the installed DiT engine has no upscaler (needs ABI " +
                             std::to_string(DIT_ENGINE_ABI_OLDEST) + ")");
  dit_upscale_params p{};
  p.model_path = model.c_str();
  p.backend = device.c_str();
  p.n_threads = 4;
  p.tile_size = 128;  // sd-cli's default: 0 left the whole picture as one graph (5.3 GB on the CPU, 1024^2 x4)
  p.rgb = rgb.data();
  p.width = w;
  p.height = h;
  uint8_t *out = nullptr;
  int ow = 0, oh = 0, f = 0;
  if (!api->upscale(&p, &out, &ow, &oh, &f) || !out)
    throw std::runtime_error(std::string("upscale failed: ") + api->last_error(nullptr));
  std::vector<uint8_t> v(out, out + static_cast<size_t>(ow) * oh * 3);
  api->free_image(out);
  *out_w = ow;
  *out_h = oh;
  *factor = f;
  return v;
}

// nightmare (061): Kandinsky ImageSR 2.0 (engine patch dit/310), a diffusion upscaler that works for a minute or more: how far it
// is, for GET /upscale_progress. Every tile is encoded, run and decoded, and each of those is a step.
static std::atomic<int> g_restore_done{0}, g_restore_total{0};

// Bytes the phone can give now, as Android counts it; 0 when it cannot be read.
static uint64_t memAvailable() {
  std::ifstream f("/proc/meminfo");
  std::string key, unit;
  uint64_t kb = 0;
  while (f >> key >> kb >> unit)
    if (key == "MemAvailable:") return kb * 1024;
  return 0;
}

// The model stays whole in memory when the phone has room for it, else 1 GiB of it at a time. ⚠ Read for every picture: what is free
// changes with the other apps. Measured on the S25 Ultra with the 2.1 GB Flash: whole it takes 2.2 GB of what was free, at 1 GiB
// 1.3 GB, and at 2 GiB as much as whole. KEEP_FREE is what stays for Android and the other apps.
// NM_RESTORE_MAX_VRAM=1 (the app, below v79): always in parts. A real 8 Gen 2 gave the NPU less than the whole model needs.
static float restoreMaxVram(const std::string &model) {
  const char *parts = std::getenv("NM_RESTORE_MAX_VRAM");
  if (parts && std::string(parts) == "1") {
    QNN_INFO("restore: %llu MB free, the model 1 GiB at a time on this chip", (unsigned long long)(memAvailable() >> 20));
    return 1.f;
  }
  constexpr uint64_t KEEP_FREE = 2200ull << 20;
  std::error_code ec;
  const auto size = std::filesystem::file_size(model, ec);
  const uint64_t free = memAvailable();
  const bool whole = !ec && free >= size + KEEP_FREE;
  QNN_INFO("restore: %llu MB free, the model %s", (unsigned long long)(free >> 20), whole ? "stays in memory" : "1 GiB at a time");
  return whole ? 0.f : 1.f;
}

static std::vector<uint8_t> restoreWithEngine(const std::vector<uint8_t> &rgb, int w, int h, const std::string &model,
                                              const std::string &device, int factor, int creativity, const std::function<bool()> &gone,
                                              int *out_w, int *out_h) {
  void *handle = dlopen(g_dit_engine_path.c_str(), RTLD_NOW | RTLD_LOCAL);
  if (!handle) throw std::runtime_error(std::string("cannot load the DiT engine: ") + dlerror());
  auto restore = reinterpret_cast<dit_engine_restore_fn>(dlsym(handle, "dit_engine_restore"));
  auto get_api = reinterpret_cast<dit_engine_get_api_fn>(dlsym(handle, "dit_engine_get_api"));
  const dit_engine_api *api = get_api ? get_api(DIT_ENGINE_ABI_VERSION) : nullptr;
  if (!api && get_api) api = get_api(DIT_ENGINE_ABI_OLDEST);
  if (!restore || !api) throw std::runtime_error("the installed DiT engine is too old for this upscaler");
  // The small decoder (taef1) lies beside the model.
  const std::string vae = (std::filesystem::path(model).parent_path() / "taef1.safetensors").string();
  dit_restore_params p{};
  p.size = sizeof(p);
  p.model_path = model.c_str();
  p.vae_path = vae.c_str();
  p.tiny_vae = 1;
  p.rgb = rgb.data();
  p.width = w;
  p.height = h;
  p.factor = factor;
  p.creativity = creativity;
  p.keep_colours = 1;
  p.n_threads = 4;
  p.enable_mmap = 1;
  p.backend = device.c_str();
  p.params_backend = "all=disk";
  p.max_vram = restoreMaxVram(model);
  g_restore_done = 0;
  g_restore_total = 0;
  p.on_step = [](int done, int total, void *user) -> int {
    g_restore_done = done;
    g_restore_total = total;
    return (*static_cast<const std::function<bool()> *>(user))() ? 0 : 1;
  };
  p.user_data = const_cast<std::function<bool()> *>(&gone);
  uint8_t *out = nullptr;
  const int result = restore(&p, &out, out_w, out_h);
  g_restore_total = 0;
  if (result == 2) throw std::runtime_error("upscale cancelled");
  if (result != 0 || !out) throw std::runtime_error(std::string("upscale failed: ") + api->last_error(nullptr));
  std::vector<uint8_t> v(out, out + static_cast<size_t>(*out_w) * *out_h * 3);
  api->free_image(out);
  return v;
}

// --- Nightmare op endpoints -------------------------------------------------
// A node graph needs the stage hooks individually. These sit BESIDE /generate
// and change nothing about it: same pipeline, same mutex, same stage hooks.
//
// ⭐ Handles, not buffers (docs/ARCHITECTURE.md §6). A Conditioning is
// [2, seq_len, hidden_dim] floats -- 473 KB for SD1.5 -- so the response
// carries an id and shape, and the tensor stays server-side. Marshalling it
// through JSON on every edge would dominate a graph that is otherwise 0.2%
// transport.
static std::mutex g_handle_mutex;
static std::map<std::string, Conditioning> g_cond_handles;

// A sampled latent, VAE-ready. Kept server-side for the same reason as
// Conditioning: 4 x 64 x 64 floats is 64 KB, and a graph that moves it through
// JSON on every edge pays for nothing.
struct LatentHandle {
  std::vector<float> data;
  int width = 0;
  int height = 0;
  int channels = 0;
};
static std::map<std::string, LatentHandle> g_latent_handles;

// nightmare (041): the two tables are BOUNDED. Nothing ever erased from them, so every distinct
// prompt pair added a cond (7.5 MB on SDXL's 462-token context) and every seed a latent, and a
// long session of prompt tweaks grew the backend by GBs until lmkd took it. Least recently USED
// goes first once the pair passes kHandleCapBytes; a lookup counts as a use, so a cond reused
// across a batch stays, and the handle just registered is never the one evicted. ⚠ Safe for the
// app: the executor asks GET /handles before trusting a cached handle and recomputes what is gone.
static constexpr size_t kHandleCapBytes = (size_t)512 << 20;
static std::map<std::string, uint64_t> g_handle_used;
static uint64_t g_handle_clock = 0;

static size_t handleBytes(const Conditioning &c) {
  return (c.hidden.size() + c.pooled.size() + c.time_ids.size()) * sizeof(float);
}
static size_t handleBytes(const LatentHandle &l) { return l.data.size() * sizeof(float); }

// ⚠ The caller holds g_handle_mutex.
static void touchHandle(const std::string &h) { g_handle_used[h] = ++g_handle_clock; }

// ⚠ The caller holds g_handle_mutex. [keep] = the handle just registered.
static void evictHandles(const std::string &keep) {
  size_t total = 0;
  for (const auto &kv : g_cond_handles) total += handleBytes(kv.second);
  for (const auto &kv : g_latent_handles) total += handleBytes(kv.second);
  while (total > kHandleCapBytes) {
    std::string oldest;
    uint64_t best = std::numeric_limits<uint64_t>::max();
    auto consider = [&](const std::string &h) {
      if (h == keep) return;
      auto it = g_handle_used.find(h);
      const uint64_t t = it == g_handle_used.end() ? 0 : it->second;
      if (t < best) { best = t; oldest = h; }
    };
    for (const auto &kv : g_cond_handles) consider(kv.first);
    for (const auto &kv : g_latent_handles) consider(kv.first);
    if (oldest.empty()) break;
    if (auto c = g_cond_handles.find(oldest); c != g_cond_handles.end()) {
      total -= handleBytes(c->second);
      g_cond_handles.erase(c);
    } else if (auto l = g_latent_handles.find(oldest); l != g_latent_handles.end()) {
      total -= handleBytes(l->second);
      g_latent_handles.erase(l);
    }
    g_handle_used.erase(oldest);
  }
}

// One sample, one handle -- the body shared by both /sample paths.
//
// ⚠ Factored rather than copied, because of the KEY below: it is the rule
// that decides when two requests are the SAME image. A second copy of that rule
// drifts, and a drifted key serves a stale latent that looks almost right --
// which is a failure that never raises an error. The streaming and the plain
// endpoint differ only in what they do with the progress callback and with the
// JSON this returns.
//
// ⚠ Takes g_generation_mutex itself; the caller must NOT already hold it.
static nlohmann::json sampleToHandle(Pipeline *pipeline, GenerationRequest &req,
                                     const ProgressCallback &progress) {
  // ⚠⚠ A 9-channel inpaint's picture and mask change the result, so they are
  // part of the key -- and hashed BEFORE the render, which may free img_data.
  // Two inpaints of one latent through different masks are different pictures,
  // and a key that ignored the mask would serve a stale latent that looks
  // almost right. Only a user mask counts: /sample receives one only on the
  // 9-channel path (`inpaint_mask`).
  std::string inpaint_key;
  if (req.user_supplied_mask) {
    inpaint_key =
        "mask" +
        Sha256::hashHex(
            std::string(
                reinterpret_cast<const char *>(req.mask_data_full.data()),
                req.mask_data_full.size() * sizeof(float)),
            16) +
        "masked" +
        Sha256::hashHex(
            std::string(reinterpret_cast<const char *>(req.img_data.data()),
                        req.img_data.size() * sizeof(float)),
            16);
  }
  // ⚠⚠ So are a control hint and a template LoRA (backend-patches 015): the
  // same prompt and seed through another hint, ControlNet, LoRA or strength is
  // another picture, and the second render would overwrite the first's handle.
  std::string template_key;
  if (!req.control_image_data.empty())
    template_key +=
        "ctl" +
        Sha256::hashHex(
            std::string(
                reinterpret_cast<const char *>(req.control_image_data.data()),
                req.control_image_data.size() * sizeof(float)),
            16) +
        "\x1f" + std::to_string(req.control_strength) + "\x1f" +
        req.controlnet_path;
  if (!req.lora_dir.empty())
    template_key += "lora" + req.lora_dir + "\x1f" +
                    std::to_string(req.lora_strength);
  if (!req.ip_dir.empty()) template_key += "ip" + req.ip_dir;
  const auto t0 = std::chrono::steady_clock::now();
  GenerationResult out;
  {
    std::lock_guard<std::mutex> lock(g_generation_mutex);
    out = pipeline->opSample(req, progress);
  }
  const auto ms = std::chrono::duration_cast<std::chrono::milliseconds>(
                      std::chrono::steady_clock::now() - t0)
                      .count();

  if (out.latent_data.empty())
    throw std::runtime_error(
        "sample() returned no latent -- return_latent was not honoured");

  // Content-addressed on everything that changes the result. ⚠ Include the
  // scheduler: two runs with identical prompt/steps/cfg/seed and different
  // schedulers are different images, and a handle that collided across them
  // would serve a stale latent that looks almost right.
  std::string key = req.prompt + "" + req.negative_prompt +
                    "" + std::to_string(req.steps) + "" +
                    std::to_string(req.cfg) + "" +
                    std::to_string(req.seed) + "" +
                    req.scheduler_type + "" +
                    std::to_string(req.width) + "x" +
                    std::to_string(req.height);
  // ⚠⚠ The starting latent and the denoise strength are part of the key.
  // Two img2img renders from different images, or from the same image at
  // different strengths, are different pictures -- and a handle that
  // collided across them would serve a stale latent that looks almost
  // right, which is a failure that never raises an error.
  // ⚠⚠ A supplied conditioning is part of the key too, and it must be the
  // TENSOR rather than the handle string: two handles can name identical
  // conditionings (the same prompt encoded twice), and keying on the handle
  // would miss a cache hit that is genuinely available.
  if (!req.init_cond_hidden.empty()) {
    key += "cond" +
           Sha256::hashHex(
               std::string(
                   reinterpret_cast<const char *>(req.init_cond_hidden.data()),
                   req.init_cond_hidden.size() * sizeof(float)),
               16);
  }
  if (!req.init_latents.empty()) {
    key += "img2img" +
           Sha256::hashHex(
               std::string(
                   reinterpret_cast<const char *>(req.init_latents.data()),
                   req.init_latents.size() * sizeof(float)),
               16) +
           "" + std::to_string(req.denoise_strength);
  }
  key += inpaint_key + template_key;
  const std::string handle = "lat_" + Sha256::hashHex(key);

  const std::string lat_hash = Sha256::hashHex(
      std::string(reinterpret_cast<const char *>(out.latent_data.data()),
                  out.latent_data.size() * sizeof(float)),
      16);

  nlohmann::json body = {{"ok", true},
                         {"handle", handle},
                         {"channels", out.channels},
                         {"width", out.width},
                         {"height", out.height},
                         {"floats", out.latent_data.size()},
                         {"latent_sha", lat_hash},
                         {"steps", req.steps},
                         {"cfg", req.cfg},
                         {"seed", req.seed},
                         {"scheduler", req.scheduler_type},
                         {"ms", ms}};
  {
    std::lock_guard<std::mutex> hl(g_handle_mutex);
    LatentHandle lh;
    lh.width = out.width;
    lh.height = out.height;
    lh.channels = out.channels;
    lh.data = std::move(out.latent_data);
    g_latent_handles[handle] = std::move(lh);
    touchHandle(handle);
    evictHandles(handle);
    body["latents_resident"] = g_latent_handles.size();
  }

  return body;
}

// nightmare (041): a size from a request body is checked before anything is allocated from it.
// 0 sized an empty buffer the graph then wrote into, a negative one wrapped `(size_t)3*w*h`, and
// a size off the 8 grid or past the graph is refused by name (QnnModel's vaeCountsMatch catches a
// size the VAE was not built for; this catches the nonsense ones first).
static void requireOpSize(int width, int height) {
  if (width <= 0 || height <= 0 || width > 4096 || height > 4096 || width % 8 != 0 ||
      height % 8 != 0)
    throw std::invalid_argument("width and height must be multiples of 8 between 8 and 4096, got " +
                                std::to_string(width) + "x" + std::to_string(height));
}

static void registerOpEndpoints(httplib::Server &svr, Pipeline *pipeline) {
  svr.Post("/encode_text", [pipeline](const httplib::Request &request,
                                      httplib::Response &res) {
    try {
      auto json = nlohmann::json::parse(request.body);
      GenerationRequest req = parseGenerationRequest(
          json, pipeline->isSdxl(), pipeline->isAnima(),
          pipeline->isControlNet(), pipeline->supportsImg2Img(),
          pipeline->supportsReferenceEditing(), pipeline->supportsUltrafix(),
          pipeline->supportsDepthControl(), pipeline->supportsScene());

      const auto t0 = std::chrono::steady_clock::now();
      Conditioning cond;
      {
        // Same mutex as /generate: the pipelines share MNN sessions and the
        // global IO dimensions, so an op must never run beside a generation.
        std::lock_guard<std::mutex> lock(g_generation_mutex);
        cond = pipeline->opEncodeText(req);
      }
      const auto ms = std::chrono::duration_cast<std::chrono::milliseconds>(
                          std::chrono::steady_clock::now() - t0)
                          .count();

      // Content-addressed: the same prompt pair yields the same handle, which
      // is what makes the executor's caching (§4) fall out for free. \x1f
      // separates the fields so ("ab","c") and ("a","bc") cannot collide.
      const std::string handle =
          "cond_" + Sha256::hashHex(req.prompt + "\x1f" + req.negative_prompt);

      // A few floats from EACH half, so a caller can prove the op ran and is
      // reproducible without moving 473 KB. A handle alone is unfalsifiable.
      //
      // ⚠⚠ Sample BOTH halves. `hidden` is [negative, positive], so a preview
      // taken from the front is entirely the NEGATIVE side. The first version
      // of this did exactly that, and the smoke test then showed byte-identical
      // previews for two different prompts that shared a negative prompt --
      // which looks like a broken encoder and is actually a broken check.
      // ⚠⚠⚠ THIS CHECK HAS BEEN WRONG TWICE. Both times it sampled something
      // that is constant by construction and therefore proved nothing:
      //   v1: sampled the front of `hidden`, which is entirely the NEGATIVE
      //       side -- two different prompts sharing a negative prompt looked
      //       byte-identical.
      //   v2: sampled index 0 of each half, which is the CLIP
      //       start-of-text token -- identical for EVERY prompt, so the
      //       negative and positive halves looked identical to each other.
      // A hash over the whole half cannot sample a constant by accident, which
      // is the entire point. The floats are from token index 1 -- the first
      // position that carries prompt content -- and are for eyeballing only.
      const size_t half = (size_t)cond.seq_len * (size_t)cond.hidden_dim;
      auto hash_half = [&cond](size_t begin, size_t count) -> std::string {
        if (begin + count > cond.hidden.size()) return "short";
        return Sha256::hashHex(
            std::string(reinterpret_cast<const char *>(cond.hidden.data() + begin),
                        count * sizeof(float)),
            16);
      };
      const std::string neg_hash = hash_half(0, half);
      const std::string pos_hash = hash_half(half, half);

      const size_t tok1 = (size_t)cond.hidden_dim;  // second token
      nlohmann::json preview_neg = nlohmann::json::array();
      nlohmann::json preview_pos = nlohmann::json::array();
      for (size_t i = 0; i < 3 && tok1 + i < cond.hidden.size(); ++i)
        preview_neg.push_back(cond.hidden[tok1 + i]);
      for (size_t i = 0; i < 3 && half + tok1 + i < cond.hidden.size(); ++i)
        preview_pos.push_back(cond.hidden[half + tok1 + i]);

      nlohmann::json out = {{"ok", true},
                            {"handle", handle},
                            {"seq_len", cond.seq_len},
                            {"hidden_dim", cond.hidden_dim},
                            {"pooled_dim", cond.pooled_dim},
                            {"floats", cond.hidden.size()},
                            {"bytes", cond.hidden.size() * sizeof(float)},
                            {"neg_hash", neg_hash},
                            {"pos_hash", pos_hash},
                            {"preview_neg", preview_neg},
                            {"preview_pos", preview_pos},
                            {"ms", ms}};
      {
        std::lock_guard<std::mutex> hl(g_handle_mutex);
        g_cond_handles[handle] = std::move(cond);
        touchHandle(handle);
        evictHandles(handle);
        out["handles_resident"] = g_cond_handles.size();
      }

      res.status = 200;
      res.set_content(out.dump(), "application/json");
    } catch (const std::exception &e) {
      nlohmann::json err = {
          {"error",
           {{"message", std::string(e.what())}, {"type", "encode_text_error"}}}};
      res.status = 400;
      res.set_content(err.dump(), "application/json");
    }
  });

  // prompt -> latent. The fused sampler.
  //
  // ⚠ Streaming is OPT-IN via `?stream=1`, mirroring /vae_decode's
  // `?binary=1`. The canvas needs per-node progress (§4); tools/graph_smoke.sh
  // and the harness want one JSON object they can parse with toybox. Making the
  // stream the only shape would have broken both, and an endpoint whose response
  // type changes on nothing the caller said is worse than two it can choose
  // between.
  //
  // The stream narrows /generate's existing contract rather than inventing one:
  // the same `progress` / `complete` / `error` events, and `complete` carries
  // exactly the body the plain call returns, plus `"type"`.
  svr.Post("/sample", [pipeline](const httplib::Request &request,
                                 httplib::Response &res) {
    const bool stream = request.has_param("stream") &&
                        request.get_param_value("stream") != "0";
    try {
      auto json = nlohmann::json::parse(request.body);
      // ⭐⭐ `inpaint_image` / `inpaint_mask`: the picture and mask an inpaint
      // node always sends, consumed ONLY by a 9-channel inpainting UNet, which
      // takes them as conditioning (PipelineSd15Inpaint). Any other model drops
      // them here, so its request is exactly the one it got before these
      // fields existed and the app's latent_blend does the inpainting. The
      // BACKEND decides, because it is the one that knows what its UNet takes
      // (nightmare-mobile, 2026-09-19).
      if (json.contains("inpaint_image") && pipeline->isInpaintModel()) {
        json["image"] = json["inpaint_image"];
        if (json.contains("inpaint_mask")) json["mask"] = json["inpaint_mask"];
      }
      json.erase("inpaint_image");
      json.erase("inpaint_mask");
      auto req = std::make_shared<GenerationRequest>(parseGenerationRequest(
          json, pipeline->isSdxl(), pipeline->isAnima(),
          pipeline->isControlNet(), pipeline->supportsImg2Img(),
          pipeline->supportsReferenceEditing(), pipeline->supportsUltrafix(),
          pipeline->supportsDepthControl(), pipeline->supportsScene()));

      // ⭐ A conditioning handed in by the graph: `encode_text` as a wire.
      //
      // ⚠ Copied out under the lock, like the latent below, because the render
      // outlives the lookup.
      if (json.contains("cond_handle")) {
        const std::string h = json["cond_handle"].get<std::string>();
        std::lock_guard<std::mutex> hl(g_handle_mutex);
        auto it = g_cond_handles.find(h);
        if (it == g_cond_handles.end())
          throw std::invalid_argument("unknown cond_handle: " + h);
        touchHandle(h);
        req->init_cond_hidden = it->second.hidden;
        req->init_cond_pooled = it->second.pooled;
        req->init_cond_time_ids = it->second.time_ids;
        req->init_cond_seq = it->second.seq_len;
        req->init_cond_dim = it->second.hidden_dim;
      }

      // ⭐ img2img from a latent already in the graph.
      //
      // ⚠ The latent is COPIED out under the handle lock rather than held by
      // reference: the render runs for seconds and another request may register
      // or evict handles in the meantime.
      if (json.contains("latent_handle")) {
        const std::string h = json["latent_handle"].get<std::string>();
        {
          std::lock_guard<std::mutex> hl(g_handle_mutex);
          auto it = g_latent_handles.find(h);
          if (it == g_latent_handles.end())
            throw std::invalid_argument("unknown latent_handle: " + h);
          touchHandle(h);
          req->init_latents = it->second.data;
        }
        req->img2img = true;
        // ⚠⚠ A supplied latent is a REAL picture, never the synthetic aspect
        // canvas. The parser sees no "image" field, so with `aspect_ratio` it
        // takes this for txt2img and sets aspect_pad_synthetic_base -- and
        // generate() then overwrites the aspect rectangle with pure noise,
        // throwing the photo away. On a fixed-canvas family every non-1:1
        // img2img and inpaint came back as a texture with nothing of the input
        // in it (reported 2026-09-17, 2:3). The aspect MASK stays: it is what
        // keeps the bars around the rectangle fixed, exactly as /generate does
        // for a user image.
        req->aspect_pad_synthetic_base = false;
        // ⚠ Defaulted to 0.6 rather than to 1.0. denoise 1.0 renoises
        // completely, which is txt2img with extra steps -- a caller that forgot
        // the field would get a result with no trace of the image they supplied
        // and no error to explain it.
        req->denoise_strength = json.value("denoise", 0.6f);
      }

      if (!stream) {
        nlohmann::json body =
            sampleToHandle(pipeline, *req, [](int, int, const std::string &) {});
        res.status = 200;
        res.set_content(body.dump(), "application/json");
        return;
      }

      res.set_header("Content-Type", "text/event-stream");
      res.set_header("Cache-Control", "no-cache");
      res.set_header("Connection", "keep-alive");
      res.set_chunked_content_provider(
          "text/event-stream",
          [pipeline, req](intptr_t, httplib::DataSink &sink) -> bool {
            // The last denominator the sampler reported, so the closing event
            // below needs no knowledge of generate()'s step budget.
            int last_total = 0;
            try {
              nlohmann::json body = sampleToHandle(
                  pipeline, *req,
                  [&sink, &req, &last_total](int s, int t,
                                             const std::string &img) {
                    last_total = t;
                    nlohmann::json p = {
                        {"type", "progress"}, {"step", s}, {"total_steps", t}};
                    if (!img.empty()) {
                      p["image"] = img;
                      p["format"] = req->preview_format;
                    }
                    const std::string ev =
                        "event: progress\ndata: " + p.dump() + "\n\n";
                    // A failed write means the client hung up. Abort the render
                    // instead of burning the NPU on a latent nobody will read
                    // -- this IS §4's visible stop: the canvas cancels a node by
                    // closing the stream, and there is no other way to do it
                    // because opSample() holds the generation mutex throughout.
                    if (!sink.is_writable() ||
                        !sink.write(ev.c_str(), ev.size()))
                      throw std::runtime_error(
                          "Client disconnected, sample aborted");
                  });

              // ⚠ sample() STOPS before the VAE decode, so generate()'s step
              // budget (steps + 2) is never fully spent and a bar driven by
              // these events would freeze one short of full. Close it with the
              // sampler's OWN denominator rather than subtracting a magic 1
              // here: that constant lives in generate() and would rot silently.
              if (last_total > 0) {
                nlohmann::json p = {{"type", "progress"},
                                    {"step", last_total},
                                    {"total_steps", last_total}};
                const std::string ev =
                    "event: progress\ndata: " + p.dump() + "\n\n";
                sink.write(ev.c_str(), ev.size());
              }

              body["type"] = "complete";
              const std::string ev =
                  "event: complete\ndata: " + body.dump() + "\n\n";
              sink.write(ev.c_str(), ev.size());
              sink.done();
              return true;
            } catch (const std::exception &e) {
              nlohmann::json err = {{"type", "error"}, {"message", e.what()}};
              const std::string ev =
                  "event: error\ndata: " + err.dump() + "\n\n";
              sink.write(ev.c_str(), ev.size());
              sink.done();
              return false;
            }
          });
    } catch (const std::exception &e) {
      nlohmann::json err = {
          {"error",
           {{"message", std::string(e.what())}, {"type", "sample_error"}}}};
      res.status = 400;
      res.set_content(err.dump(), "application/json");
    }
  });

  // latent -> PNG.
  //
  // ⚠ Deliberately does NOT go through parseGenerationRequest: that requires a
  // "prompt", and a decode has nothing to do with prompts. Only the dimensions
  // matter, and they must match the dimensions the server was LAUNCHED with --
  // --patch binds resolution at process start (docs/ARCHITECTURE.md §4), so
  // asking for another size here cannot work and must fail loudly rather than
  // decode garbage.
  svr.Post("/vae_decode", [pipeline](const httplib::Request &request,
                                     httplib::Response &res) {
    try {
      auto json = nlohmann::json::parse(request.body);
      GenerationRequest req;
      req.width = json.value("width", 512);
      req.height = json.value("height", 512);
      requireOpSize(req.width, req.height);

      const size_t want = (size_t)pipeline->opLatentChannels() *
                          (size_t)(req.width / 8) * (size_t)(req.height / 8);

      std::vector<float> latents;
      std::string source;
      if (json.contains("latent_handle")) {
        // ⭐ The graph edge: sample() -> vae_decode without the latent ever
        // leaving the server. The handle also carries the dimensions it was
        // sampled at, which override whatever the request asked for -- decoding
        // a 512 latent as if it were 768 is exactly the mismatch the guard in
        // opVaeDecodeToRgb exists to refuse.
        const std::string h = json["latent_handle"].get<std::string>();
        std::lock_guard<std::mutex> hl(g_handle_mutex);
        auto it = g_latent_handles.find(h);
        if (it == g_latent_handles.end())
          throw std::invalid_argument("unknown latent_handle: " + h);
        touchHandle(h);
        latents = it->second.data;
        req.width = it->second.width;
        req.height = it->second.height;
        source = "handle " + h;
      } else if (json.contains("latent_b64")) {
        const std::string raw =
            base64_decode(json["latent_b64"].get<std::string>());
        if (raw.size() % sizeof(float) != 0)
          throw std::invalid_argument("latent_b64 is not a whole number of "
                                      "float32s");
        latents.resize(raw.size() / sizeof(float));
        std::memcpy(latents.data(), raw.data(), raw.size());
        source = "latent_b64";
      } else if (json.contains("seed")) {
        // Deterministic noise, so a decode is reproducible without shipping
        // 64 KB of latent up the wire on every call.
        std::mt19937 rng(json["seed"].get<unsigned>());
        std::normal_distribution<float> nd(0.0f, 1.0f);
        latents.resize(want);
        for (auto &v : latents) v = nd(rng);
        source = "seed";
      } else {
        // All zeros decodes to a flat field -- the cheapest possible proof that
        // the graph ran, with an output that is obviously right or obviously
        // wrong at a glance.
        latents.assign(want, 0.0f);
        source = "zeros";
      }

      const auto t0 = std::chrono::steady_clock::now();
      std::vector<uint8_t> rgb;
      {
        std::lock_guard<std::mutex> lock(g_generation_mutex);
        rgb = pipeline->opVaeDecodeToRgb(req, latents);
      }
      const auto ms = std::chrono::duration_cast<std::chrono::milliseconds>(
                          std::chrono::steady_clock::now() - t0)
                          .count();

      // Hash the PIXELS, not the PNG: a PNG carries encoder metadata and its
      // bytes can differ for identical images, which would make a
      // reproducibility check quietly useless.
      const std::string rgb_hash = Sha256::hashHex(
          std::string(reinterpret_cast<const char *>(rgb.data()), rgb.size()),
          16);
      auto png = encodePNG(rgb, req.width, req.height);

      // ⭐ ?binary=1 returns the PNG as image/png, with the metadata moved into
      // headers. Two reasons, and neither is cosmetic:
      //   - base64 inflates an image 33% for no benefit on a loopback socket
      //     that already moves 1 MB in ~1.3 ms (docs/ARCHITECTURE.md §3).
      //   - extracting a base64 field from a 134 KB single-line JSON on the
      //     DEVICE is not reliable. toybox sed silently produced an empty file,
      //     which looked exactly like a failed decode. `curl -o out.png` cannot
      //     fail that way.
      if (request.has_param("binary")) {
        res.set_header("X-Rgb-Sha", rgb_hash);
        res.set_header("X-Ms", std::to_string(ms));
        res.set_header("X-Source", source);
        res.set_header("X-Width", std::to_string(req.width));
        res.set_header("X-Height", std::to_string(req.height));
        res.status = 200;
        res.set_content(std::string(png.begin(), png.end()), "image/png");
        return;
      }

      nlohmann::json out = {
          {"ok", true},
          {"source", source},
          {"width", req.width},
          {"height", req.height},
          {"latent_floats", latents.size()},
          {"rgb_bytes", rgb.size()},
          {"rgb_sha", rgb_hash},
          {"ms", ms},
          {"png_b64", base64_encode(std::string(png.begin(), png.end()))}};
      res.status = 200;
      res.set_content(out.dump(), "application/json");
    } catch (const std::exception &e) {
      nlohmann::json err = {
          {"error",
           {{"message", std::string(e.what())}, {"type", "vae_decode_error"}}}};
      res.status = 400;
      res.set_content(err.dump(), "application/json");
    }
  });

  // pixels -> latent. The img2img half of the VAE, and the way a picture gets
  // back INTO a graph.
  //
  // ⚠ Takes a base64 image and the dimensions it must be at, exactly like
  // /generate's "image" field, so a client that can do one can do the other.
  svr.Post("/vae_encode", [pipeline](const httplib::Request &request,
                                     httplib::Response &res) {
    try {
      auto json = nlohmann::json::parse(request.body);
      GenerationRequest req;
      req.width = json.value("width", 512);
      req.height = json.value("height", 512);
      requireOpSize(req.width, req.height);
      // ⚠ The seed matters: the latent is mean + std * noise, so it is what
      // makes the same image encode to the same latent twice.
      req.seed = json.value("seed", 42);

      const std::string img_b64 = json.at("image").get<std::string>();
      const std::string dec = base64_decode(img_b64);
      std::vector<uint8_t> buf(dec.begin(), dec.end());
      std::vector<uint8_t> rgb;
      decode_image(buf, rgb, req.width, req.height);
      if (rgb.empty()) throw std::invalid_argument("image would not decode");

      const auto t0 = std::chrono::steady_clock::now();
      std::vector<float> latents;
      {
        std::lock_guard<std::mutex> lock(g_generation_mutex);
        latents = pipeline->opVaeEncodeFromRgb(req, rgb);
      }
      const auto ms = std::chrono::duration_cast<std::chrono::milliseconds>(
                          std::chrono::steady_clock::now() - t0)
                          .count();

      // Content-addressed on the pixels and the seed. ⚠ The IMAGE's bytes,
      // not a name: two different pictures at the same size would otherwise
      // share a handle.
      const std::string img_sha = Sha256::hashHex(dec, 16);
      const std::string handle =
          "lat_" + Sha256::hashHex("enc\x1f" + img_sha + "\x1f" +
                                   std::to_string(req.seed) + "\x1f" +
                                   std::to_string(req.width) + "x" +
                                   std::to_string(req.height));
      const std::string lat_sha = Sha256::hashHex(
          std::string(reinterpret_cast<const char *>(latents.data()),
                      latents.size() * sizeof(float)),
          16);

      nlohmann::json body = {{"ok", true},
                             {"handle", handle},
                             {"channels", pipeline->opLatentChannels()},
                             {"width", req.width},
                             {"height", req.height},
                             {"floats", latents.size()},
                             {"latent_sha", lat_sha},
                             {"image_sha", img_sha},
                             {"seed", req.seed},
                             {"ms", ms}};
      {
        std::lock_guard<std::mutex> hl(g_handle_mutex);
        LatentHandle lh;
        lh.width = req.width;
        lh.height = req.height;
        lh.channels = pipeline->opLatentChannels();
        lh.data = std::move(latents);
        g_latent_handles[handle] = std::move(lh);
        touchHandle(handle);
        evictHandles(handle);
        body["latents_resident"] = g_latent_handles.size();
      }
      res.status = 200;
      res.set_content(body.dump(), "application/json");
    } catch (const std::exception &e) {
      nlohmann::json err = {
          {"error",
           {{"message", std::string(e.what())}, {"type", "vae_encode_error"}}}};
      res.status = 400;
      res.set_content(err.dump(), "application/json");
    }
  });

  // latent + latent + mask -> latent. The op that makes inpainting a TIER 0
  // node (docs/ARCHITECTURE.md §2): RePaint-style latent blending needs no
  // 9-channel model and works on any 4-channel checkpoint
  // (../LocalDream/docs/INPAINT.md §1).
  //
  // ⚠⚠ mask = 1 takes B. That is the same convention as /generate's own
  // per-step blend (`latents = orig*(1-mask) + latents*mask`, where mask means
  // "repaint"), and it is written here because the two MUST agree: a graph that
  // blended the opposite way would produce a plausible picture with the wrong
  // region replaced, and nothing would raise an error.
  //
  // ⚠ The mask arrives as a base64 image and is decoded at LATENT resolution
  // (width/8), greyscaled and divided by 255 -- the identical treatment
  // RequestParser gives an inpaint mask, deliberately, so that a mask drawn for
  // /generate means the same thing here.
  svr.Post("/latent_blend", [pipeline](const httplib::Request &request,
                                       httplib::Response &res) {
    try {
      auto json = nlohmann::json::parse(request.body);
      const std::string ha = json.at("a").get<std::string>();
      const std::string hb = json.at("b").get<std::string>();

      LatentHandle la, lb;
      {
        std::lock_guard<std::mutex> hl(g_handle_mutex);
        auto ia = g_latent_handles.find(ha);
        if (ia == g_latent_handles.end())
          throw std::invalid_argument("unknown latent handle a: " + ha);
        auto ib = g_latent_handles.find(hb);
        if (ib == g_latent_handles.end())
          throw std::invalid_argument("unknown latent handle b: " + hb);
        touchHandle(ha);
        touchHandle(hb);
        la = ia->second;
        lb = ib->second;
      }

      // ⚠ Both dimensions AND the element count. Two latents of the same
      // width and height but different channel counts would blend element-wise
      // into something shaped like a latent and meaning nothing.
      if (la.width != lb.width || la.height != lb.height ||
          la.channels != lb.channels || la.data.size() != lb.data.size())
        throw std::invalid_argument(
            "latents differ: a is " + std::to_string(la.channels) + "x" +
            std::to_string(la.height / 8) + "x" + std::to_string(la.width / 8) +
            " (" + std::to_string(la.data.size()) + " floats), b is " +
            std::to_string(lb.channels) + "x" + std::to_string(lb.height / 8) +
            "x" + std::to_string(lb.width / 8) + " (" +
            std::to_string(lb.data.size()) + ")");

      const int sample_w = la.width / 8;
      const int sample_h = la.height / 8;
      const size_t plane = (size_t)sample_h * sample_w;
      if (la.data.size() != plane * (size_t)la.channels)
        throw std::runtime_error("latent size does not match its dimensions");

      // The mask, at latent resolution. ⚠ A missing mask is an error rather
      // than an implicit 0.5: "blend these two latents somehow" is not a thing
      // a caller means.
      const std::string mask_b64 = json.at("mask").get<std::string>();
      const std::string mask_bytes_str = base64_decode(mask_b64);
      std::vector<uint8_t> mask_buf(mask_bytes_str.begin(),
                                    mask_bytes_str.end());
      std::vector<uint8_t> mask_rgb;
      decode_image(mask_buf, mask_rgb, sample_w, sample_h);
      if (mask_rgb.size() != plane * 3)
        throw std::invalid_argument(
            "mask decoded to " + std::to_string(mask_rgb.size()) +
            " bytes, expected " + std::to_string(plane * 3) + " for " +
            std::to_string(sample_w) + "x" + std::to_string(sample_h));

      std::vector<float> mask(plane);
      for (size_t i = 0; i < plane; ++i) {
        // Mean of RGB, matching RequestParser. A mask is greyscale by
        // convention; averaging is what makes an accidentally-coloured one
        // behave sensibly instead of taking an arbitrary channel.
        const float m = ((float)mask_rgb[i * 3] + (float)mask_rgb[i * 3 + 1] +
                         (float)mask_rgb[i * 3 + 2]) /
                        3.0f / 255.0f;
        mask[i] = m;
      }

      LatentHandle out;
      out.width = la.width;
      out.height = la.height;
      out.channels = la.channels;
      out.data.resize(la.data.size());
      for (int c = 0; c < la.channels; ++c) {
        for (size_t i = 0; i < plane; ++i) {
          const size_t k = (size_t)c * plane + i;
          // The mask is a single spatial plane replicated across channels,
          // exactly as the inpaint path replicates it.
          out.data[k] = la.data[k] * (1.0f - mask[i]) + lb.data[k] * mask[i];
        }
      }

      // Content-addressed on the inputs, like /sample. ⚠ The MASK is part of
      // the key: two blends of the same pair through different masks are
      // different images, and a handle that collided across them would serve a
      // stale latent that looks almost right.
      const std::string mask_sha = Sha256::hashHex(mask_bytes_str, 16);
      const std::string handle =
          "lat_" + Sha256::hashHex(ha + "\x1f" + hb + "\x1f" + mask_sha);
      const std::string lat_sha = Sha256::hashHex(
          std::string(reinterpret_cast<const char *>(out.data.data()),
                      out.data.size() * sizeof(float)),
          16);

      nlohmann::json body = {{"ok", true},
                             {"handle", handle},
                             {"channels", out.channels},
                             {"width", out.width},
                             {"height", out.height},
                             {"floats", out.data.size()},
                             {"latent_sha", lat_sha},
                             {"mask_sha", mask_sha}};
      {
        std::lock_guard<std::mutex> hl(g_handle_mutex);
        g_latent_handles[handle] = std::move(out);
        touchHandle(handle);
        evictHandles(handle);
        body["latents_resident"] = g_latent_handles.size();
      }
      res.status = 200;
      res.set_content(body.dump(), "application/json");
    } catch (const std::exception &e) {
      nlohmann::json err = {
          {"error",
           {{"message", std::string(e.what())}, {"type", "latent_blend_error"}}}};
      res.status = 400;
      res.set_content(err.dump(), "application/json");
    }
  });

  // Inspect the handle table. The executor needs to know what is resident
  // before it decides what to recompute.
  //
  // ⚠⚠ BOTH tables. The first version walked only g_cond_handles, so a
  // /sample that had just registered a latent was answered with `count: 0` --
  // measured 2026-09-08, right after the app rendered from that very handle.
  // An executor trusting that would recompute every latent it already had, and
  // the symptom would be a graph that is merely SLOW: every answer correct,
  // every cache miss invisible. A resident-set report that omits a kind of
  // resident thing is worse than no report.
  svr.Get("/handles", [](const httplib::Request &, httplib::Response &res) {
    nlohmann::json arr = nlohmann::json::array();
    size_t n_cond = 0, n_lat = 0;
    {
      std::lock_guard<std::mutex> hl(g_handle_mutex);
      for (const auto &kv : g_cond_handles) {
        ++n_cond;
        arr.push_back({{"handle", kv.first},
                       // ⚠ Tagged. The two kinds carry different fields, and a
                       // caller that had to infer the kind from which fields
                       // happened to be present would guess wrong the first
                       // time a field was added.
                       {"kind", "conditioning"},
                       {"seq_len", kv.second.seq_len},
                       {"hidden_dim", kv.second.hidden_dim},
                       {"floats", kv.second.hidden.size()}});
      }
      for (const auto &kv : g_latent_handles) {
        ++n_lat;
        arr.push_back({{"handle", kv.first},
                       {"kind", "latent"},
                       {"channels", kv.second.channels},
                       {"width", kv.second.width},
                       {"height", kv.second.height},
                       {"floats", kv.second.data.size()}});
      }
    }
    nlohmann::json out = {{"ok", true},
                          {"count", arr.size()},
                          {"conditioning", n_cond},
                          {"latents", n_lat},
                          {"handles", arr}};
    res.status = 200;
    res.set_content(out.dump(), "application/json");
  });
}

static void registerGenerateEndpoint(httplib::Server &svr, Pipeline *pipeline) {
  // "Finish now": the picture being drawn ends after the step that runs now and comes back over its own /generate stream.
  // ⚠ No generation lock: the drawing holds it until it is done.
  svr.Post("/finish", [pipeline](const httplib::Request &, httplib::Response &res) {
    const bool ok = pipeline->finishNow();
    res.set_content(nlohmann::json{{"finishing", ok}}.dump(), "application/json");
  });
  svr.Post("/generate", [pipeline](const httplib::Request &request,
                                   httplib::Response &res) {
    try {
      auto json = nlohmann::json::parse(request.body);
      auto req = std::make_shared<GenerationRequest>(parseGenerationRequest(
          json, pipeline->isSdxl(), pipeline->isAnima(),
          pipeline->isControlNet(), pipeline->supportsImg2Img(),
          pipeline->supportsReferenceEditing(), pipeline->supportsUltrafix(),
          pipeline->supportsDepthControl(), pipeline->supportsScene()));

      std::cout << "Req Rcvd: P:" << req->prompt
                << " NP:" << req->negative_prompt << " S:" << req->steps
                << " CFG:" << req->cfg << " Seed:" << req->seed
                << " Size:" << req->width << "x" << req->height
                << " Img2Img:" << req->img2img << " Mask:" << req->has_mask
                << " Ultrafix:" << req->ultrafix
                << " Denoise:" << req->denoise_strength
                << " ShowProcess:" << req->show_diffusion_process
                << " Stride:" << req->show_diffusion_stride << std::endl;
      res.set_header("Content-Type", "text/event-stream");
      res.set_header("Cache-Control", "no-cache");
      res.set_header("Connection", "keep-alive");
      res.set_chunked_content_provider(
          "text/event-stream",
          [pipeline, req](intptr_t, httplib::DataSink &sink) -> bool {
            try {
              std::lock_guard<std::mutex> generation_lock(g_generation_mutex);
              auto result = pipeline->generate(
                  *req, [&sink, &req](int s, int t, const std::string &img) {
                    nlohmann::json p = {
                        {"type", "progress"}, {"step", s}, {"total_steps", t}};
                    if (req->finish_offered) p["can_finish"] = true;
                    if (!img.empty()) {
                      p["image"] = img;
                      p["format"] = req->preview_format;
                    }
                    std::string ev =
                        "event: progress\ndata: " + p.dump() + "\n\n";
                    // A failed write means the client hung up (cancelled).
                    // Abort the generation right away instead of burning
                    // NPU/CPU on a result nobody will receive.
                    if (!sink.is_writable() ||
                        !sink.write(ev.c_str(), ev.size()))
                      throw std::runtime_error(
                          "Client disconnected, generation aborted");
                  });
              auto enc_start = std::chrono::high_resolution_clock::now();
              std::string enc_img =
                  encodeResultImage(result, req->output_format);
              auto enc_end = std::chrono::high_resolution_clock::now();
              std::cout
                  << "Enc time: "
                  << std::chrono::duration_cast<std::chrono::milliseconds>(
                         enc_end - enc_start)
                         .count()
                  << "ms\n";
              nlohmann::json c = {
                  {"type", "complete"},
                  {"image", enc_img},
                  {"format", req->output_format},
                  {"seed", req->seed},
                  {"width", result.width},
                  {"height", result.height},
                  {"channels", result.channels},
                  {"generation_time_ms", result.generation_time_ms},
                  {"first_step_time_ms", result.first_step_time_ms}};
              if (result.finished_at > 0) {
                c["finished_at"] = result.finished_at;
                c["steps_planned"] = result.steps_planned;
              }
              std::string ev = "event: complete\ndata: " + c.dump() + "\n\n";
              auto send_start = std::chrono::high_resolution_clock::now();
              sink.write(ev.c_str(), ev.size());
              auto send_end = std::chrono::high_resolution_clock::now();
              std::cout
                  << "Image send time: "
                  << std::chrono::duration_cast<std::chrono::milliseconds>(
                         send_end - send_start)
                         .count()
                  << "ms, size: " << ev.size() << " bytes\n";
              sink.done();
              return true;
            } catch (const std::exception &e) {
              nlohmann::json err = {{"type", "error"}, {"message", e.what()}};
              std::string ev = "event: error\ndata: " + err.dump() + "\n\n";
              sink.write(ev.c_str(), ev.size());
              sink.done();
              return false;
            }
          });
    } catch (const nlohmann::json::parse_error &e) {
      nlohmann::json err = {
          {"error",
           {{"message", "Invalid JSON: " + std::string(e.what())},
            {"type", "request_error"}}}};
      res.status = 400;
      res.set_content(err.dump(), "application/json");
    } catch (const std::invalid_argument &e) {
      nlohmann::json err = {
          {"error",
           {{"message", "Invalid Arg: " + std::string(e.what())},
            {"type", "request_error"}}}};
      res.status = 400;
      res.set_content(err.dump(), "application/json");
    } catch (const std::exception &e) {
      nlohmann::json err = {
          {"error",
           {{"message", "Server Err: " + std::string(e.what())},
            {"type", "server_error"}}}};
      res.status = 500;
      res.set_content(err.dump(), "application/json");
    }
  });
}

// Binary protocol upscale endpoint - optimized for performance.
static void registerUpscaleEndpoint(httplib::Server &svr) {
  svr.Post("/upscale", [](const httplib::Request &req, httplib::Response &res) {
    std::unique_ptr<QnnModel> tempUpscalerApp = nullptr;

    try {
      if (!req.has_header("X-Image-Width")) {
        throw std::invalid_argument("Missing 'X-Image-Width' header");
      }
      if (!req.has_header("X-Image-Height")) {
        throw std::invalid_argument("Missing 'X-Image-Height' header");
      }
      if (!req.has_header("X-Upscaler-Path")) {
        throw std::invalid_argument("Missing 'X-Upscaler-Path' header");
      }

      int original_width = std::stoi(req.get_header_value("X-Image-Width"));
      int original_height = std::stoi(req.get_header_value("X-Image-Height"));
      std::string upscaler_path = req.get_header_value("X-Upscaler-Path");

      // Check if use_opencl header is present (for MNN models).
      bool use_opencl = false;
      if (req.has_header("X-Use-OpenCL")) {
        std::string opencl_str = req.get_header_value("X-Use-OpenCL");
        use_opencl = (opencl_str == "true" || opencl_str == "1");
      }

      // Determine model type based on file extension.
      bool is_mnn_model = false;
      if (upscaler_path.size() >= 4) {
        std::string ext = upscaler_path.substr(upscaler_path.size() - 4);
        std::transform(ext.begin(), ext.end(), ext.begin(), ::tolower);
        is_mnn_model = (ext == ".mnn");
      }
      // nightmare (054): an imported ESRGAN, run by the DiT engine.
      bool is_ggml_model = false;
      bool is_restore_model = false;  // nightmare (061): Kandinsky ImageSR
      {
        std::string lower = upscaler_path;
        std::transform(lower.begin(), lower.end(), lower.begin(), ::tolower);
        auto ends = [&](const char *s) {
          const size_t n = std::strlen(s);
          return lower.size() >= n && lower.compare(lower.size() - n, n, s) == 0;
        };
        is_ggml_model = ends(".pth") || ends(".safetensors");
        is_restore_model = ends(".gguf");
      }

      QNN_INFO("Binary upscale request: %dx%d, upscaler: %s, type: %s%s",
               original_width, original_height, upscaler_path.c_str(),
               is_mnn_model ? "MNN" : "QNN",
               is_mnn_model && use_opencl ? " (OpenCL)" : "");

      std::vector<uint8_t> image_data(req.body.begin(), req.body.end());

      if (image_data.size() != (size_t)original_width * original_height * 3) {
        throw std::invalid_argument(
            "Image data size mismatch. Expected " +
            std::to_string(original_width * original_height * 3) +
            " bytes, got " + std::to_string(image_data.size()) + " bytes");
      }

      // Pre-process: resize if shortest edge < 192.
      const int min_size = 192;
      int process_width = original_width;
      int process_height = original_height;
      std::vector<uint8_t> process_image = image_data;

      // nightmare (061): the diffusion upscaler takes any size (a small picture goes on with its last row and column).
      if (!is_restore_model && std::min(original_width, original_height) < min_size) {
        QNN_INFO("Image too small (%dx%d), resizing to min edge %d",
                 original_width, original_height, min_size);
        process_image =
            resizeImageToMinSize(image_data, original_width, original_height,
                                 min_size, process_width, process_height);
        QNN_INFO("Resized to %dx%d for processing", process_width,
                 process_height);
      }

      // nightmare (041): the NPU is one device. /generate and /sample hold this mutex; /upscale
      // built a QNN context beside a running UNet or DiT (the app reuses the running backend for
      // Results' upscale), which is 027's second-PD failure or an OOM. It waits its turn instead.
      std::unique_lock<std::mutex> npu_lock(g_generation_mutex);
      auto start_time = std::chrono::high_resolution_clock::now();

      xt::xarray<uint8_t> upscaled;
      // nightmare (054): the model's own factor (an imported ESRGAN may be x2 or x1); QNN/MNN are x4.
      int factor = 4;
      std::vector<uint8_t> ggml_rgb;

      if (is_restore_model) {
        // ⚠ Not on the CPU by itself: a picture would take hours there. The app opens it in an upscale-only process.
        const std::string device = req.has_header("X-Upscaler-Device") ? req.get_header_value("X-Upscaler-Device") : "HTP0";
        if (!g_dit_process && device != "CPU")
          throw std::runtime_error("this upscaler needs a process of its own, and this one holds a model on the NPU");
        factor = req.has_header("X-Upscaler-Factor") ? std::stoi(req.get_header_value("X-Upscaler-Factor")) : 4;
        if (factor != 1 && factor != 2 && factor != 4) throw std::invalid_argument("X-Upscaler-Factor must be 1, 2 or 4");
        // How much the model may invent: 0 keeps to the picture, 8 adds the most, 4 is its own default.
        int creativity = 4;
        if (req.has_header("X-Upscaler-Creativity")) {
          const std::string v = req.get_header_value("X-Upscaler-Creativity");
          if (v.size() != 1 || v[0] < '0' || v[0] > '8') throw std::invalid_argument("X-Upscaler-Creativity must be 0 to 8");
          creativity = v[0] - '0';
        }
        int ow = 0, oh = 0;
        ggml_rgb = restoreWithEngine(process_image, process_width, process_height, upscaler_path, device, factor, creativity,
                                     req.is_connection_closed, &ow, &oh);
      } else if (is_ggml_model) {
        const std::string device = req.has_header("X-Upscaler-Device")
                                       ? req.get_header_value("X-Upscaler-Device")
                                       : (g_dit_process ? "HTP0" : "CPU");
        int ow = 0, oh = 0;
        ggml_rgb = ggmlUpscale(process_image, process_width, process_height, upscaler_path,
                               device, &ow, &oh, &factor);
        QNN_INFO("ggml upscaler on %s: x%d", device.c_str(), factor);
      } else if (is_mnn_model) {
        upscaled =
            upscaler::upscaleWithMnn(process_image, process_width,
                                     process_height, upscaler_path, use_opencl);
      } else {
        // Named separately from the failure below: "cannot open the file" and
        // "this process has no QNN runtime" want different answers, and the one
        // message for both sent a search after a file that was there all along.
        if (!qnn_runtime::initialized()) {
          throw std::runtime_error(
              "this backend has no QNN runtime, so it cannot upscale: " +
              upscaler_path);
        }
        tempUpscalerApp = qnn_runtime::createModel(upscaler_path, "upscaler");
        if (!tempUpscalerApp) {
          throw std::runtime_error("Failed to create upscaler model from: " +
                                   upscaler_path);
        }

        auto status = qnn_runtime::initializeApp("Upscaler", tempUpscalerApp);
        if (status != EXIT_SUCCESS) {
          throw std::runtime_error("Failed to initialize upscaler model");
        }

        upscaled = upscaler::upscaleWithQnn(process_image, process_width,
                                            process_height, tempUpscalerApp);
      }
      // ⚠ The context is freed under the lock too, before the next render may map its own.
      tempUpscalerApp.reset();
      npu_lock.unlock();

      auto end_time = std::chrono::high_resolution_clock::now();
      int duration = std::chrono::duration_cast<std::chrono::milliseconds>(
                         end_time - start_time)
                         .count();

      int upscaled_width = process_width * factor;
      int upscaled_height = process_height * factor;

      // Post-process: resize back to target dimensions if needed.
      int final_width = original_width * factor;
      int final_height = original_height * factor;
      std::vector<uint8_t> final_rgb =
          is_ggml_model || is_restore_model ? std::move(ggml_rgb) : std::vector<uint8_t>(upscaled.begin(), upscaled.end());

      if (upscaled_width != final_width || upscaled_height != final_height) {
        QNN_INFO("Resizing output from %dx%d to %dx%d", upscaled_width,
                 upscaled_height, final_width, final_height);
        final_rgb =
            resizeImageToTarget(final_rgb, upscaled_width, upscaled_height,
                                final_width, final_height);
      }

      auto encode_start = std::chrono::high_resolution_clock::now();
      std::vector<uint8_t> output_jpeg =
          encodeJPEG(final_rgb, final_width, final_height, 95);
      auto encode_end = std::chrono::high_resolution_clock::now();
      int encode_duration =
          std::chrono::duration_cast<std::chrono::milliseconds>(encode_end -
                                                                encode_start)
              .count();

      QNN_INFO("Upscaling completed in %d ms: %dx%d -> %dx%d", duration,
               original_width, original_height, final_width, final_height);
      QNN_INFO("JPEG encoding time: %d ms, size: %zu KB", encode_duration,
               output_jpeg.size() / 1024);

      res.status = 200;
      res.set_content(std::string(output_jpeg.begin(), output_jpeg.end()),
                      "image/jpeg");
      res.set_header("X-Output-Width", std::to_string(final_width));
      res.set_header("X-Output-Height", std::to_string(final_height));
      res.set_header("X-Duration-Ms", std::to_string(duration));
      res.set_header("Access-Control-Expose-Headers",
                     "X-Output-Width,X-Output-Height,X-Duration-Ms");

      if (tempUpscalerApp) {
        tempUpscalerApp.reset();
        QNN_INFO("Upscaler model released");
      }

    } catch (const std::invalid_argument &e) {
      tempUpscalerApp.reset();
      nlohmann::json err = {
          {"error",
           {{"message", "Invalid Arg: " + std::string(e.what())},
            {"type", "request_error"}}}};
      res.status = 400;
      res.set_content(err.dump(), "application/json");
    } catch (const std::exception &e) {
      tempUpscalerApp.reset();
      nlohmann::json err = {
          {"error",
           {{"message", "Server Err: " + std::string(e.what())},
            {"type", "server_error"}}}};
      res.status = 500;
      res.set_content(err.dump(), "application/json");
    }
  });
}

// nightmare (061): the steps of the diffusion upscaler at work; total 0 = none is.
static void registerUpscaleProgress(httplib::Server &svr) {
  svr.Get("/upscale_progress", [](const httplib::Request &, httplib::Response &res) {
    nlohmann::json j = {{"done", g_restore_done.load()}, {"total", g_restore_total.load()}};
    res.set_content(j.dump(), "application/json");
  });
}

static void registerTokenizeEndpoint(httplib::Server &svr,
                                     TextEncoder *text_encoder) {
  svr.Post("/tokenize", [text_encoder](const httplib::Request &req,
                                       httplib::Response &res) {
    try {
      auto json = nlohmann::json::parse(req.body);
      std::string text = json.value("prompt", std::string());
      // Anima counts with the T5 tokenizer against the context length (512),
      // far longer than CLIP's 77.
      const int max_len = text_encoder->isAnima() ? anima_text_seq_len : 77;

      TokenizeInfo info = text_encoder->tokenizeInfo(text, max_len);

      nlohmann::json resp = {{"count", info.count},
                             {"max_length", max_len},
                             {"overflow_offset", info.overflow_offset}};
      res.status = 200;
      res.set_content(resp.dump(), "application/json");
    } catch (const std::exception &e) {
      nlohmann::json err = {
          {"error",
           {{"message", std::string(e.what())}, {"type", "tokenize_error"}}}};
      res.status = 400;
      res.set_content(err.dump(), "application/json");
    }
  });
}

int main(int argc, char **argv) {
  // stdout is a pipe to the app, so stdio block-buffers it: everything the DiT
  // engine logged after the last std::endl ("Req Rcvd") sat in this process
  // and never reached an error report while the backend lived (an 8 Gen 3
  // report, 2026-10-10, ended at the request line). One line, one write.
  setvbuf(stdout, nullptr, _IOLBF, 0);
  if (!qnn::log::initializeLogging()) {
    std::cerr << "ERROR: Init logging failed!\n";
    return EXIT_FAILURE;
  }
  ServerOptions opts = processCommandLine(argc, argv);
  // nightmare (054): see ggmlUpscale.
  if (!opts.lib_dir.empty())
    g_dit_engine_path = (std::filesystem::path(opts.lib_dir) / "libdit_engine.so").string();
  // An upscale-only backend holds no QNN model either: its NPU is free for the engine.
  g_dit_process = opts.isDit() || opts.upscaler_mode;

  if (opts.convert_mode) {
    runConvertMode(opts);
    return EXIT_SUCCESS;
  }

  // Measures VTCM and arch and exits. No model, no server, no port.
  if (opts.device_info_mode) return device_probe::run(opts.lib_dir);
  if (!opts.fp16_probe_dir.empty())
    return fp16_canary::run(opts.lib_dir, opts.fp16_probe_dir);

  std::unique_ptr<TextEncoder> text_encoder;
  std::unique_ptr<Pipeline> pipeline;
  MNN::Interpreter *safety_interpreter = nullptr;
  MNN::Session *safety_session = nullptr;

  if (opts.upscaler_mode) {
    QNN_INFO("Upscaler mode - skipping MNN and QNN model initialization");
    // QNN upscalers need --lib_dir; MNN-only upscaling runs without it.
    // nightmare: not fatal, as for an MNN or DiT pipeline below. A phone with no
    // Hexagon NPU gets no QNN runtime, and its upscalers run in the DiT engine,
    // which is found through the same --lib_dir. A QNN upscaler asked for here
    // still fails by name in /upscale ("this backend has no QNN runtime").
    if (!opts.lib_dir.empty() && !qnn_runtime::init(opts.lib_dir))
      QNN_WARN("QNN runtime unavailable; only the engine's upscalers will work");
  } else {
    text_encoder = std::make_unique<TextEncoder>(opts.isSdxl(), opts.isAnima());
    try {
      const std::filesystem::path mdir(opts.model_dir);
      // A DiT package may share its tokenizer with the family ([ditFile]).
      // Deliberately NOT applied to the other types: an SD model whose own
      // tokenizer went missing must fail, not silently load a DiT one.
      // Qwen Image 2.1's and Krea 2's tokenizers are Qwen3-VL's, not the
      // shared Qwen3-4B one.
      // Wan's umT5 tokenizer lives inside the engine; the core has none.
      if (!opts.isVideo())
      text_encoder->loadTokenizer(
          opts.isDit() && opts.type != ServerOptions::ModelType::kQwenImage21 &&
                  opts.type != ServerOptions::ModelType::kKrea2 &&
                  opts.type != ServerOptions::ModelType::kIris
              ? ditFile(mdir, "tokenizer.json")
              // nightmare (040): an own-only package's tokenizer may be its donor's (--wan_parts).
              : (std::filesystem::exists(mdir / "tokenizer.json") || opts.wan_parts.empty()
                     ? (mdir / "tokenizer.json").string()
                     : (std::filesystem::path(opts.wan_parts) / "tokenizer.json").string()));
      // Anima's LLM adapter is fed by a second (T5) tokenizer.
      if (opts.isAnima())
        text_encoder->loadT5Tokenizer((mdir / "tokenizer_t5.json").string());
    } catch (const std::exception &e) {
      std::cerr << "Failed load tokenizer: " << e.what() << std::endl;
      return EXIT_FAILURE;
    }

    pipeline = createPipeline(opts, *text_encoder);
    // The embedding tables and textual inversions belong to the CLIP encoders
    // the core runs itself; a DiT package ships neither, and its text encoder
    // lives inside the engine.
    if (!opts.isDit()) text_encoder->loadEmbeddingTables(opts.model_dir);

    // Textual-inversion embeddings live two levels above the model dir.
    std::filesystem::path embeddingsPath =
        std::filesystem::path(opts.model_dir).parent_path().parent_path() /
        "embeddings";
    if (opts.isDit()) {
      // no-op: see above
    } else if (std::filesystem::exists(embeddingsPath)) {
      try {
        text_encoder->loadTextualInversions(embeddingsPath.string());
        QNN_INFO("Loaded %zu embeddings (SDXL=%d) from %s",
                 text_encoder->embeddingCount(), opts.isSdxl() ? 1 : 0,
                 embeddingsPath.string().c_str());
      } catch (const std::exception &e) {
        QNN_WARN("Failed to load embeddings: %s", e.what());
      }
    } else {
      QNN_INFO("Embeddings directory not found: %s",
               embeddingsPath.string().c_str());
    }

    if (!opts.safety_checker_path.empty()) {
      safety_interpreter =
          createMnnInterpreterMmap(opts.safety_checker_path.c_str());
      if (!safety_interpreter)
        showHelpAndExit("Failed load Safety MNN: " + opts.safety_checker_path);
      MnnSessionOptions safety_opts;
      safety_opts.num_threads = 1;
      safety_session = createMnnSession(safety_interpreter, safety_opts);
      if (!safety_session) {
        QNN_ERROR("Failed create persistent MNN Safety session!");
      } else {
        QNN_INFO("Persistent MNN Safety session created.");
        auto input =
            safety_interpreter->getSessionInput(safety_session, nullptr);
        safety_interpreter->resizeTensor(input, {1, 224, 224, 3});
        safety_interpreter->resizeSession(safety_session);
        safety_interpreter->releaseModel();
      }
      pipeline->setSafetyChecker(safety_interpreter, safety_session,
                                 opts.nsfw_threshold);
    }

    if (!opts.isMnn() && !opts.isDit()) {
      if (opts.lib_dir.empty()) showHelpAndExit("Missing --lib_dir for QNN");
      if (!qnn_runtime::init(opts.lib_dir))
        showHelpAndExit("Failed get QNN system func ptrs.");
    } else if (!opts.lib_dir.empty()) {
      // An MNN or DiT pipeline runs no QNN graph of its own, but /upscale
      // builds one per request inside whatever process is up -- and a QNN
      // upscaler is the only kind this app installs. Skipping this left
      // createModel() dlopen'ing an empty backend path, so every upscale in the
      // app failed for as long as a FLUX.2 model was resident, including one
      // started from Results on a picture no DiT model made.
      // Not fatal: the pipeline itself does not need it, and a failure here
      // must not stop a model that would otherwise render.
      if (!qnn_runtime::init(opts.lib_dir))
        QNN_WARN("QNN runtime unavailable; /upscale will not work this run");
    }

    if (!pipeline->initialize()) {
      std::cerr << "ERROR: Pipeline initialization failed!\n";
      return EXIT_FAILURE;
    }
  }

  // --- HTTP Server ---
  httplib::Server svr;
  // nightmare (042): no wildcard CORS. Nothing that talks to this server is a browser, and
  // `Access-Control-Allow-Origin: *` let any web page the phone opened read /handles and every
  // image a no-preflight POST got back.
  //
  // ⭐⭐ And a token. Loopback is every app on the phone, and request bodies name files this
  // process writes and deletes (/video's `out`) or maps (`controlnet`, `lora_dir`, `ip_dir`). The
  // app launches us with NM_BACKEND_TOKEN in the environment (Android hides other apps' /proc)
  // and sends it as X-Nightmare-Token on every request; anything else is a 401 before routing.
  // ⚠ Unset (a backend run by hand for the harness), nothing is checked, as before.
  if (const char *tok = std::getenv("NM_BACKEND_TOKEN"); tok != nullptr && *tok != '\0') {
    const std::string token(tok);
    svr.set_pre_routing_handler(
        [token](const httplib::Request &req, httplib::Response &res) {
          const std::string got = req.get_header_value("X-Nightmare-Token");
          // Constant time over the token's length: no early exit on the first wrong byte.
          unsigned char diff = got.size() == token.size() ? 0 : 1;
          for (size_t i = 0; i < token.size(); ++i)
            diff |= (unsigned char)(token[i] ^ (i < got.size() ? got[i] : 0));
          if (diff == 0) return httplib::Server::HandlerResponse::Unhandled;
          res.status = 401;
          res.set_content(
              R"({"error":{"message":"missing or wrong backend token","type":"auth_error"}})",
              "application/json");
          return httplib::Server::HandlerResponse::Handled;
        });
  }
  svr.Options(R"(.*)", [](const httplib::Request &, httplib::Response &res) {
    res.status = 204;
  });
  svr.Get("/health", [](const httplib::Request &, httplib::Response &res) {
    res.status = 200;
  });

  if (pipeline) registerGenerateEndpoint(svr, pipeline.get());
  // Nightmare op endpoints, beside /generate rather than instead of it.
  if (pipeline) registerOpEndpoints(svr, pipeline.get());
  // createPipeline builds a PipelineDit for --type wan and h3 (no RTTI here).
  if (pipeline && opts.isVideo())
    registerVideoEndpoint(svr, static_cast<PipelineDit *>(pipeline.get()),
                          g_generation_mutex);
  registerUpscaleEndpoint(svr);
  registerUpscaleProgress(svr);
  // Wan has no tokenizer in the core (its umT5 one is inside the engine).
  if (text_encoder && !opts.isVideo())
    registerTokenizeEndpoint(svr, text_encoder.get());

  // nightmare (059): the app's launches listen on an abstract Unix socket. A phone-side
  // firewall that denies the app network access (a per-app data block, mobile data off
  // on some phones) drops LOOPBACK TCP too, and the app then never reached its own
  // backend. AF_UNIX is not IP and no such rule applies to it.
  bool listened;
  if (!opts.unix_socket.empty()) {
    std::cout << "Server listening on unix:@" << opts.unix_socket << std::endl;
    svr.set_address_family(AF_UNIX);
    // httplib ignores the port for AF_UNIX, but to it port 0 means "pick one".
    listened = svr.listen("@" + opts.unix_socket, 1);
  } else {
    std::cout << "Server listening on " << opts.listen_address << ":" << opts.port
              << std::endl;
    listened = svr.listen(opts.listen_address.c_str(), opts.port);
  }
  if (!listened)
    std::cerr << "ERROR: could not listen (the address is taken, or the socket was refused)"
              << std::endl;

  // --- Cleanup ---
  pipeline.reset();
  if (safety_session) safety_interpreter->releaseSession(safety_session);
  delete safety_interpreter;

  return EXIT_SUCCESS;
}
