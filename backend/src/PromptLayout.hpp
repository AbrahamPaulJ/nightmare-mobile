#ifndef PROMPTLAYOUT_HPP
#define PROMPTLAYOUT_HPP

#include <cstddef>
#include <vector>

// Where a prompt's tokens, their weights and the second encoder's ids go in
// one CLIP chunk. Pure (no tokenizer, no tables), so the host tests can check
// it: backend/tests/prompt_layout_test.cpp.
//
// Audit CPP-5: a textual-inversion embedding's slots carry id 49407, the
// end-of-text id, and the end of the prompt was FOUND by searching for the
// first 49407. With an embedding in the prompt that was the embedding: the
// second SDXL encoder got token 0 for every word after it, and the pooled
// vector was read at the embedding. The end is now carried (Chunk::eos).
//
// Audit CPP-6: the 77-token path pushed no weight for BOS, so weights[i]
// belonged to ids[i + 1] and "a (cat:1.5)" weighted "a". With `bos_weight`
// the two line up. SD 1.5's 77-token path keeps the shift (bos_weight false),
// as upstream does: changing it changes every weighted SD 1.5 picture.
namespace prompt_layout {

constexpr int kBos = 49406;
constexpr int kEos = 49407;

// One content position: a token id, or kEos for an embedding's slot.
struct Slot {
  int id;
  float weight;
};

struct Chunk {
  std::vector<int> ids;        // BOS, content, then 49407 to max_len
  std::vector<int> ids_2;      // the same up to `eos`, 0 after it
  std::vector<float> weights;  // weights[i] is ids[i]'s when bos_weight
  int eos = 0;                 // the slot after the last content position
};

// BOS + at most (max_len - 2) of `content` + the end. Content past the room
// is dropped, as before.
inline Chunk layout(const Slot *content, size_t count, int max_len,
                    bool bos_weight) {
  Chunk c;
  if (max_len < 2) max_len = 2;
  c.ids.reserve(max_len);
  c.weights.reserve(max_len);
  c.ids.push_back(kBos);
  if (bos_weight) c.weights.push_back(1.0f);
  const size_t room = (size_t)max_len - 2;
  const size_t n = count < room ? count : room;
  for (size_t i = 0; i < n; i++) {
    c.ids.push_back(content[i].id);
    c.weights.push_back(content[i].weight);
  }
  c.eos = (int)c.ids.size();
  while ((int)c.ids.size() < max_len) {
    c.ids.push_back(kEos);
    c.weights.push_back(1.0f);
  }
  c.ids_2 = c.ids;
  for (int i = c.eos + 1; i < max_len; i++) c.ids_2[i] = 0;
  return c;
}

}  // namespace prompt_layout

#endif  // PROMPTLAYOUT_HPP
