// Host test: where a prompt's ids, weights and second-encoder ids go (PromptLayout.hpp, audit
// CPP-5 and CPP-6).
//
//   bash backend/tests/run.sh
//
// CPP-5: an embedding's slots carry id 49407, the end-of-text id. The end of the prompt was found by
// searching for the first 49407, so on SDXL every word after an embedding was token 0 for the second
// encoder and the pooled vector was read at the embedding. CPP-6: with no weight pushed for BOS,
// weights[i] belonged to ids[i + 1]: "a (cat:1.5) on a mat" weighted "a".
#include <cstdio>
#include <vector>

#include "../src/PromptLayout.hpp"

namespace {

int failures = 0;

void expect(bool ok, const char *what) {
  if (!ok) {
    std::printf("FAIL %s\n", what);
    ++failures;
  }
}

using prompt_layout::Chunk;
using prompt_layout::kBos;
using prompt_layout::kEos;
using prompt_layout::Slot;

}  // namespace

int main() {
  // "myembedding, bad hands": two embedding slots, then three word tokens.
  {
    const std::vector<Slot> content = {{kEos, 1.0f}, {kEos, 1.0f}, {267, 1.0f}, {2103, 1.0f}, {3500, 1.0f}};
    const Chunk c = prompt_layout::layout(content.data(), content.size(), 77, true);
    expect(c.ids.size() == 77 && c.ids_2.size() == 77 && c.weights.size() == 77, "77 of each");
    expect(c.ids[0] == kBos && c.ids_2[0] == kBos, "BOS first");
    expect(c.eos == 6, "the prompt ends after its five positions");
    expect(c.ids_2[3] == 267 && c.ids_2[4] == 2103 && c.ids_2[5] == 3500,
           "encoder 2 sees the words after the embedding");
    expect(c.ids_2[6] == kEos, "encoder 2 has the end token at the end");
    bool zeros = true;
    for (int i = 7; i < 77; i++) zeros = zeros && c.ids_2[i] == 0;
    expect(zeros, "encoder 2 pads with 0 after the end");
    bool pads = true;
    for (int i = 6; i < 77; i++) pads = pads && c.ids[i] == kEos;
    expect(pads, "encoder 1 pads with 49407");
  }

  // "a (cat:1.5) on a mat": the weight is on "cat".
  {
    const std::vector<Slot> content = {{320, 1.0f}, {2368, 1.5f}, {525, 1.0f}, {320, 1.0f}, {4875, 1.0f}};
    const Chunk c = prompt_layout::layout(content.data(), content.size(), 77, true);
    bool own = c.weights[0] == 1.0f;
    for (size_t i = 0; i < content.size(); i++)
      own = own && c.ids[i + 1] == content[i].id && c.weights[i + 1] == content[i].weight;
    expect(own, "weights[i] belongs to ids[i]");
    expect(c.weights[2] == 1.5f && c.ids[2] == 2368, "1.5 is on cat");
    expect(c.weights[1] == 1.0f, "not on the token before it");

    // SD 1.5's 77-token path keeps the old layout (upstream's choice): one short, one off.
    const Chunk old = prompt_layout::layout(content.data(), content.size(), 77, false);
    expect(old.weights.size() == 76, "no BOS weight: 76 weights");
    expect(old.weights[1] == 1.5f, "the old layout has cat's weight one place early");
    expect(old.ids == c.ids && old.ids_2 == c.ids_2 && old.eos == c.eos, "ids do not depend on it");
  }

  // An empty prompt, and one longer than the room.
  {
    const Chunk empty = prompt_layout::layout(nullptr, 0, 77, true);
    expect(empty.eos == 1 && empty.ids[1] == kEos && empty.ids_2[1] == kEos && empty.ids_2[2] == 0,
           "an empty prompt ends at 1");
    std::vector<Slot> lots(100, Slot{9, 1.2f});
    const Chunk full = prompt_layout::layout(lots.data(), lots.size(), 77, true);
    expect(full.ids.size() == 77 && full.eos == 76, "75 positions fit, the end is the last slot");
    expect(full.ids[75] == 9 && full.ids[76] == kEos && full.ids_2[76] == kEos, "the last slot is the end token");
    expect(full.weights.size() == 77 && full.weights[75] == 1.2f && full.weights[76] == 1.0f, "weights follow");
  }

  if (failures) {
    std::printf("prompt_layout_test: %d failure(s)\n", failures);
    return 1;
  }
  std::printf("prompt_layout_test: ok\n");
  return 0;
}
