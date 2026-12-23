// Host test: the prompt cache keeps its newest files only (PromptCache.hpp, audit CPP-7).
//
//   bash backend/tests/run.sh
//
// Every new positive and every new negative prompt left a file in <model>/cache for good, 0.2 to
// 3.8 MB each. save() now trims the folder to prompt_cache::kKeep prompt files, oldest first, and a
// hit makes its file new again. Files that are not prompt files stay.
#include <chrono>
#include <cstdio>
#include <filesystem>
#include <fstream>
#include <string>
#include <vector>

#include "../src/PromptCache.hpp"

namespace fs = std::filesystem;

namespace {

int failures = 0;

void expect(bool ok, const char *what) {
  if (!ok) {
    std::printf("FAIL %s\n", what);
    ++failures;
  }
}

size_t promptFiles(const fs::path &dir) {
  size_t n = 0;
  for (const auto &e : fs::directory_iterator(dir))
    if (prompt_cache::isPromptFile(e.path().filename().string())) n++;
  return n;
}

}  // namespace

int main() {
  const fs::path dir = fs::temp_directory_path() / "nm_prompt_cache_test";
  fs::remove_all(dir);
  fs::create_directories(dir);
  const std::string d = dir.string();

  const uint32_t seq = 4, hidden = 3;
  std::vector<float> rows(seq * hidden, 0.5f);
  // Another cache file of the same folder: never a prompt file.
  const fs::path other = dir / "aspect_latent_512x768.bin";
  std::ofstream(other, std::ios::binary) << "x";

  // 70 prompts, each stamped a second after the one before and all of them in the past, so the
  // file a save() has just written is the newest when that save trims.
  const auto base = fs::file_time_type::clock::now() - std::chrono::seconds(1000);
  auto name = [](int i) { return "prompt number " + std::to_string(i); };
  for (int i = 0; i < 70; i++) {
    prompt_cache::save(d, name(i), prompt_cache::kModeSd15, seq, hidden, 0, rows.data(), nullptr);
    fs::last_write_time(prompt_cache::cachePath(d, name(i)), base + std::chrono::seconds(i));
  }
  expect(promptFiles(dir) == prompt_cache::kKeep, "70 saves leave kKeep prompt files");
  expect(fs::exists(prompt_cache::cachePath(d, name(69))), "the newest is kept");
  expect(!fs::exists(prompt_cache::cachePath(d, name(0))), "the oldest is gone");
  expect(!fs::exists(prompt_cache::cachePath(d, name(5))), "prompt 5 is gone");
  expect(fs::exists(prompt_cache::cachePath(d, name(6))), "prompt 6 is the oldest kept");
  expect(fs::exists(other), "a cache file that is not a prompt stays");

  // A hit makes its file new: the next save drops prompt 7, not prompt 6.
  std::vector<float> got(seq * hidden, 0.0f);
  expect(prompt_cache::load(d, name(6), prompt_cache::kModeSd15, seq, hidden, 0, got.data(), nullptr),
         "prompt 6 loads");
  expect(got[0] == 0.5f, "with what was saved");
  prompt_cache::save(d, name(70), prompt_cache::kModeSd15, seq, hidden, 0, rows.data(), nullptr);
  expect(promptFiles(dir) == prompt_cache::kKeep, "still kKeep after one more");
  expect(fs::exists(prompt_cache::cachePath(d, name(6))), "the prompt just used is kept");
  expect(!fs::exists(prompt_cache::cachePath(d, name(7))), "the oldest unused one went");

  // No folder: nothing to do, nothing thrown.
  prompt_cache::trim("");
  prompt_cache::trim((dir / "missing").string());

  fs::remove_all(dir);
  if (failures) {
    std::printf("prompt_cache_test: %d failure(s)\n", failures);
    return 1;
  }
  std::printf("prompt_cache_test: ok\n");
  return 0;
}
