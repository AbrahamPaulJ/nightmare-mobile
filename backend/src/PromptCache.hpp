#ifndef PROMPTCACHE_HPP
#define PROMPTCACHE_HPP

#include <algorithm>
#include <cstdint>
#include <cstring>
#include <filesystem>
#include <fstream>
#include <string>
#include <system_error>
#include <utility>
#include <vector>

#include "Sha256.hpp"

// Persistent per-prompt CLIP cache lives on disk under
// {modelDir}/cache/prompt_<sha32>.bin. Positive and negative prompts are
// looked up independently: a single side hit still skips half the CLIP work.
// A prompt that uses a textual-inversion embedding is excluded (its CLIP
// output depends on embedding state we don't want baked into a stable file).
namespace prompt_cache {

constexpr char kMagic[4] = {'P', 'C', 'L', 'P'};
// 2 (audit CPP-6): on SDXL a prompt weight now sits on its own token, so an
// encoding saved by version 1 is the old picture's.
// 3 (native review 1 and 7): the number in a bracket is read by another rule
// (PromptSyntax.hpp), so "(camera: 50mm lens)" or "(mood: nancy)" saved by
// version 2 holds a weight of 50, or NaN. And the number is now the weight of
// the whole bracket ("(hat:1.3)" is 1.3, it was 1.43), so every prompt with a
// number in a bracket saved by version 2 is the old picture's.
constexpr uint32_t kVersion = 3;
constexpr uint32_t kModeSd15 = 0;
constexpr uint32_t kModeSdxl = 1;
// Anima (Qwen text encoder): 512-token context, no pooled output. Its own mode
// keeps its files from ever colliding with a 77-token CLIP cache entry.
constexpr uint32_t kModeAnima = 2;
// Audit CPP-7: how many prompt files one model keeps. Each new positive and
// each new negative left a file for good (0.2 to 3.8 MB): 500 prompt edits on
// an SDXL Swap model were 1.9 GB inside its folder, with nothing to clear it.
constexpr size_t kKeep = 64;

struct Header {
  char magic[4];
  uint32_t version;
  uint32_t mode;
  uint32_t seq_len;
  uint32_t hidden_dim;
  uint32_t pooled_dim;
};

inline bool isPromptFile(const std::string &name) {
  return name.size() > 11 && name.compare(0, 7, "prompt_") == 0 &&
         name.compare(name.size() - 4, 4, ".bin") == 0;
}

// Keeps the newest `keep` prompt_*.bin of `cache_dir` by modification time and
// deletes the rest. Other cache files (aspect_latent_*.bin, the MNN and
// upscaler caches) are not prompt files and are left alone. Errors are
// ignored: a file that cannot be listed or removed costs disk, not a render.
inline void trim(const std::string &cache_dir, size_t keep = kKeep) {
  if (cache_dir.empty()) return;
  namespace fs = std::filesystem;
  std::error_code ec;
  std::vector<std::pair<fs::file_time_type, fs::path>> files;
  for (fs::directory_iterator it(cache_dir, ec), end; !ec && it != end;
       it.increment(ec)) {
    if (!isPromptFile(it->path().filename().string())) continue;
    std::error_code tec;
    auto t = fs::last_write_time(it->path(), tec);
    if (!tec) files.emplace_back(t, it->path());
  }
  if (files.size() <= keep) return;
  std::sort(files.begin(), files.end());
  for (size_t i = 0; i + keep < files.size(); i++) {
    std::error_code rec;
    fs::remove(files[i].second, rec);
  }
}

inline std::string cachePath(const std::string &cache_dir,
                             const std::string &prompt_text) {
  if (cache_dir.empty()) return "";
  return cache_dir + "/prompt_" + Sha256::hashHex(prompt_text, 32) + ".bin";
}

// Reads {hidden_states[, pooled]} from disk for `prompt_text`. Returns true
// on a valid hit; the destination buffers must already be sized for the
// expected layout. The file is silently treated as miss when missing, wrong
// magic/version, or dimension mismatch.
//   - hidden_dst: seq_len * hidden_dim float32
//   - pooled_dst: pooled_dim float32 (nullptr for SD1.5)
inline bool load(const std::string &cache_dir, const std::string &prompt_text,
                 uint32_t mode, uint32_t seq_len, uint32_t hidden_dim,
                 uint32_t pooled_dim, float *hidden_dst, float *pooled_dst) {
  std::string path = cachePath(cache_dir, prompt_text);
  if (path.empty()) return false;
  std::ifstream ifs(path, std::ios::binary);
  if (!ifs) return false;

  Header h{};
  ifs.read(reinterpret_cast<char *>(&h), sizeof(h));
  if (!ifs) return false;
  if (std::memcmp(h.magic, kMagic, 4) != 0) return false;
  if (h.version != kVersion) return false;
  if (h.mode != mode) return false;
  if (h.seq_len != seq_len) return false;
  if (h.hidden_dim != hidden_dim) return false;
  if (h.pooled_dim != pooled_dim) return false;

  size_t hidden_bytes = size_t(h.seq_len) * h.hidden_dim * sizeof(float);
  ifs.read(reinterpret_cast<char *>(hidden_dst), hidden_bytes);
  if (!ifs) return false;
  if (pooled_dim > 0) {
    if (!pooled_dst) return false;
    size_t pooled_bytes = size_t(pooled_dim) * sizeof(float);
    ifs.read(reinterpret_cast<char *>(pooled_dst), pooled_bytes);
    if (!ifs) return false;
  }
  // A prompt in use is a new file to trim(): the oldest go first.
  ifs.close();
  std::error_code ec;
  std::filesystem::last_write_time(
      path, std::filesystem::file_time_type::clock::now(), ec);
  return true;
}

inline void save(const std::string &cache_dir, const std::string &prompt_text,
                 uint32_t mode, uint32_t seq_len, uint32_t hidden_dim,
                 uint32_t pooled_dim, const float *hidden_src,
                 const float *pooled_src) {
  std::string path = cachePath(cache_dir, prompt_text);
  if (path.empty()) return;
  std::ofstream ofs(path, std::ios::binary | std::ios::trunc);
  if (!ofs) return;

  Header h{};
  std::memcpy(h.magic, kMagic, 4);
  h.version = kVersion;
  h.mode = mode;
  h.seq_len = seq_len;
  h.hidden_dim = hidden_dim;
  h.pooled_dim = pooled_dim;
  ofs.write(reinterpret_cast<const char *>(&h), sizeof(h));
  ofs.write(reinterpret_cast<const char *>(hidden_src),
            size_t(h.seq_len) * h.hidden_dim * sizeof(float));
  if (pooled_dim > 0 && pooled_src) {
    ofs.write(reinterpret_cast<const char *>(pooled_src),
              size_t(pooled_dim) * sizeof(float));
  }
  ofs.close();
  trim(cache_dir);
}

}  // namespace prompt_cache

#endif  // PROMPTCACHE_HPP
