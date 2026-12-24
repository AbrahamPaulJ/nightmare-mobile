#include <algorithm>
#include <cctype>
#include <filesystem>
#include <fstream>
#include <map>
#include <memory>
#include <sstream>
#include <stack>
#include <stdexcept>
#include <string>
#include <vector>

#include "Logger.hpp"
#include "PromptSyntax.hpp"
#include "SafeTensorReader.hpp"

struct PromptToken {
  std::string text;
  float weight;
  bool is_embedding;
  std::vector<float> embedding_data;    // 768-dim (SD1.5 / SDXL encoder 1)
  std::vector<float> embedding_data_2;  // 1280-dim (SDXL encoder 2)
  // Byte offset of this token's text in the original prompt. Lets callers map
  // a token-count limit back to a character position (e.g. greying overflow).
  size_t source_start = 0;
  // Original-prompt byte offset of each byte of `text` (size == text.size()).
  // `text` is the cleaned form (whitespace collapsed, escapes resolved), so a
  // sub-word offset into it must be translated through this map to address the
  // matching character in the user's untouched prompt.
  std::vector<size_t> char_src;
};

class PromptProcessor {
 private:
  std::map<std::string, std::vector<float>> embeddings_;    // last-dim 768
  std::map<std::string, std::vector<float>> embeddings_2_;  // last-dim 1280
  std::string embeddings_dir_;
  bool sdxl_mode_ = false;

  static std::string toLowerCase(const std::string &str) {
    std::string result = str;
    std::transform(result.begin(), result.end(), result.begin(),
                   [](unsigned char c) { return std::tolower(c); });
    return result;
  }

 public:
  PromptProcessor() = default;

  void loadEmbeddings(const std::string &embeddings_dir, bool sdxl_mode) {
    embeddings_dir_ = embeddings_dir;
    sdxl_mode_ = sdxl_mode;
    embeddings_.clear();
    embeddings_2_.clear();

    if (!std::filesystem::exists(embeddings_dir)) {
      return;
    }

    for (const auto &entry :
         std::filesystem::directory_iterator(embeddings_dir)) {
      if (entry.path().extension() != ".safetensors") continue;

      try {
        SafeTensorReader reader(entry.path().string());
        std::string name = entry.path().stem().string();
        std::string name_lower = toLowerCase(name);

        auto tensor_names = reader.get_tensor_names();

        // Prefer well-known SDXL TI key names (clip_l / clip_g) over blind
        // dimension matching. Falls back to first matching shape if naming
        // is non-standard.
        std::string key_768, key_1280;
        for (const auto &tn : tensor_names) {
          std::string tn_lower = toLowerCase(tn);
          auto shape = reader.get_tensor_shape(tn);
          if (shape.empty()) continue;
          int last_dim = shape.back();
          if (last_dim == 768 && key_768.empty() &&
              (tn_lower.find("clip_l") != std::string::npos ||
               tn_lower.find("emb_params") != std::string::npos ||
               tn_lower.find("string_to_param") != std::string::npos)) {
            key_768 = tn;
          }
          if (last_dim == 1280 && key_1280.empty() &&
              tn_lower.find("clip_g") != std::string::npos) {
            key_1280 = tn;
          }
        }
        for (const auto &tn : tensor_names) {
          auto shape = reader.get_tensor_shape(tn);
          if (shape.empty()) continue;
          int last_dim = shape.back();
          if (last_dim == 768 && key_768.empty()) key_768 = tn;
          if (last_dim == 1280 && key_1280.empty()) key_1280 = tn;
        }

        if (sdxl_mode) {
          // SDXL TIs always carry both 768 (clip_l) and 1280 (clip_g).
          // Files missing either side would pollute the corresponding
          // encoder slot with a pad token, so skip them.
          if (key_768.empty() || key_1280.empty()) {
            QNN_WARN(
                "Skip embedding '%s': SDXL requires both 768 and 1280 dim "
                "tensors",
                name.c_str());
            continue;
          }
          reader.read(key_1280, true);
          embeddings_2_[name_lower] = reader.data;
          reader.read(key_768, true);
          embeddings_[name_lower] = reader.data;
        } else {
          if (key_768.empty()) {
            QNN_WARN("Skip embedding '%s': SD1.5 requires a 768-dim tensor",
                     name.c_str());
            continue;
          }
          reader.read(key_768, true);
          embeddings_[name_lower] = reader.data;
        }
      } catch (const std::exception &e) {
        QNN_WARN("Failed to load embedding %s: %s",
                 entry.path().string().c_str(), e.what());
      }
    }
  }

  // The prompt's pieces (PromptSyntax.hpp reads the brackets and weights),
  // each either a textual-inversion embedding or text for the tokenizer.
  std::vector<PromptToken> process(const std::string &prompt) {
    std::vector<PromptToken> tokens;

    for (const auto &piece : prompt_syntax::parse(prompt)) {
      std::string text_lower = toLowerCase(piece.text);

      auto it1 = embeddings_.find(text_lower);
      auto it2 = embeddings_2_.find(text_lower);
      bool found1 = it1 != embeddings_.end();
      bool found2 = it2 != embeddings_2_.end();
      // For SDXL the loader keeps both maps in sync; for SD1.5 only
      // embeddings_ is populated. If a token only matches embeddings_2_
      // the data isn't usable in the current mode, so fall through to
      // text tokenization instead of silently dropping the word.
      if (found1 || (sdxl_mode_ && found2)) {
        PromptToken t;
        t.text = piece.text;
        t.weight = piece.weight;
        t.is_embedding = true;
        if (found1) t.embedding_data = it1->second;
        if (found2) t.embedding_data_2 = it2->second;
        // Embeddings are indivisible vector blocks, so only the start offset
        // is needed (the whole word is flagged on overflow); char_src unused.
        t.source_start = piece.source_start;
        tokens.push_back(std::move(t));
      } else {
        tokens.push_back({piece.text,
                          piece.weight,
                          false,
                          {},
                          {},
                          piece.source_start,
                          piece.char_src});
      }
    }

    return tokens;
  }

  size_t getEmbeddingCount() const { return embeddings_.size(); }
  size_t getEmbedding2Count() const { return embeddings_2_.size(); }

  bool hasEmbedding(const std::string &name) const {
    return embeddings_.find(toLowerCase(name)) != embeddings_.end();
  }
  bool hasEmbedding2(const std::string &name) const {
    return embeddings_2_.find(toLowerCase(name)) != embeddings_2_.end();
  }
};
