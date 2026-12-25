#ifndef UPSCALERFIT_HPP
#define UPSCALERFIT_HPP

#include <cstddef>
#include <cstdint>
#include <string>
#include <vector>

// Whether an NPU upscaler file is one the tile loop can run. The loop
// (Upscaler.hpp) hands QnnModel::executeUpscalerGraphs one 192x192 float tile
// and takes one 768x768 float tile back, and nothing else. ⚠ The import screen
// takes a .bin by its name, so a file made for another tile, factor or number
// type (a 128 px Real-ESRGAN, an x2, an 8-bit one) was run as if it were one
// of ours: the engine crashed, or the picture was noise. Such a file is
// refused, with a sentence that says what it holds. No dependencies, so the
// host tests can check it: backend/tests/upscaler_fit_test.cpp.
namespace upscaler_fit {

constexpr int kTile = 192;
constexpr int kOutputTile = 768;
// The floats copied in and out for one tile: three colour planes of each.
constexpr size_t kInputFloats = (size_t)3 * kTile * kTile;
constexpr size_t kOutputFloats = (size_t)3 * kOutputTile * kOutputTile;

// One tensor of the file's graph.
struct Tensor {
  bool float32 = false;        // the only number type the two copies handle
  std::string type;            // for the sentence: "float", "8-bit"
  std::vector<uint32_t> dims;  // as the graph gives them
};

// How many values the tensor holds. A product too large to count is the
// largest count there is, so it matches nothing.
inline size_t count(const Tensor &t) {
  size_t n = 1;
  for (uint32_t d : t.dims) {
    if (d != 0 && n > SIZE_MAX / d) return SIZE_MAX;
    n *= d;
  }
  return n;
}

// "1x3x128x128 float"
inline std::string describe(const Tensor &t) {
  std::string s;
  for (uint32_t d : t.dims) {
    if (!s.empty()) s += "x";
    s += std::to_string(d);
  }
  if (s.empty()) s = "a single value";
  return s + " " + (t.type.empty() ? "of another type" : t.type);
}

// Colours last (1x192x192x3): the same count of floats in another order. The
// tile loop copies whole colour planes, so such a file ran and gave a
// scrambled picture. No plane is 3 wide, so a last size of 3 is always that.
inline bool coloursLast(const Tensor &t) {
  return t.dims.size() > 1 && t.dims.back() == 3;
}

// Empty when the file fits: one input of 3 x 192 x 192 floats, and a first
// output of 3 x 768 x 768, colours first in both. Otherwise the one sentence for the person who
// imported the file; it reaches the app as the error of /upscale.
inline std::string misfit(const std::vector<Tensor> &inputs,
                          const std::vector<Tensor> &outputs) {
  if (inputs.size() == 1 && !outputs.empty() && inputs[0].float32 &&
      count(inputs[0]) == kInputFloats && outputs[0].float32 &&
      count(outputs[0]) == kOutputFloats) {
    if (!coloursLast(inputs[0]) && !coloursLast(outputs[0])) return "";
    return "This upscaler does not fit: it takes " + describe(inputs[0]) +
           " and gives " + describe(outputs[0]) +
           ", and the app needs the colours first: 1x3x192x192 in, "
           "1x3x768x768 out.";
  }
  const std::string takes = inputs.size() == 1
                                ? describe(inputs[0])
                                : std::to_string(inputs.size()) + " inputs";
  const std::string gives = outputs.empty() ? "nothing" : describe(outputs[0]);
  const std::string tile = std::to_string(kTile) + "x" + std::to_string(kTile);
  const std::string output_tile =
      std::to_string(kOutputTile) + "x" + std::to_string(kOutputTile);
  return "This upscaler does not fit: it takes " + takes + " and gives " +
         gives + ", and the app needs " + tile + " float tiles in and " +
         output_tile + " out.";
}

}  // namespace upscaler_fit

#endif  // UPSCALERFIT_HPP
