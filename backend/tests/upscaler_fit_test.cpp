// Host test: which NPU upscaler files the tile loop may run (UpscalerFit.hpp, native review 3).
//
//   bash backend/tests/run.sh
//
// Review 3: the tile loop works on 192 px tiles of floats in and 768 px tiles out, and the import
// screen takes a .bin by its name. An upscaler made for another tile, factor or number type was run
// as if it were one of ours: the engine crashed, or the picture was noise. Such a file is now refused
// before anything is copied or run, with one sentence that reaches the app as the error of /upscale.
#include <algorithm>
#include <cstdint>
#include <cstdio>
#include <string>
#include <utility>
#include <vector>

#include "../src/UpscalerFit.hpp"

namespace {

int failures = 0;

void expect(bool ok, const char *what) {
  if (!ok) {
    std::printf("FAIL %s\n", what);
    ++failures;
  }
}

using upscaler_fit::misfit;
using upscaler_fit::Tensor;

Tensor floats(std::vector<uint32_t> dims) { return Tensor{true, "float", std::move(dims)}; }
Tensor other(const char *type, std::vector<uint32_t> dims) { return Tensor{false, type, std::move(dims)}; }

// The sentence is exactly this one, and it is fit to show: one sentence, no em dash, and short
// enough to be read whole (the app shows 200 characters of the reply, 33 of them come before it).
void refused(const std::vector<Tensor> &inputs, const std::vector<Tensor> &outputs, const char *sentence) {
  const std::string got = misfit(inputs, outputs);
  const bool ok = got == sentence && got.size() <= 167 && got.back() == '.' &&
                  std::count(got.begin(), got.end(), '.') == 1 && got.find("\xE2\x80\x94") == std::string::npos;
  if (!ok) {
    std::printf("FAIL expected: %s\n     got:      %s\n", sentence, got.empty() ? "(it fits)" : got.c_str());
    ++failures;
  }
}

}  // namespace

int main() {
  const Tensor tile = floats({1, 3, 192, 192});
  const Tensor big = floats({1, 3, 768, 768});

  // What the app ships and what the copies were written for.
  expect(misfit({tile}, {big}).empty(), "a float 192 to 768 upscaler fits");
  // The copies need the number of floats; how the file lists them is its own business.
  expect(misfit({floats({3, 192, 192})}, {floats({3, 768, 768})}).empty(), "the same tiles without the leading 1 fit");
  expect(misfit({tile}, {big, floats({1, 1000})}).empty(), "a second output is never read, so it may be anything");
  expect(upscaler_fit::kInputFloats == 110592 && upscaler_fit::kOutputFloats == 1769472, "the two copies' sizes");

  // Colours last: the right count of floats in the wrong order gave a scrambled picture.
  refused({floats({1, 192, 192, 3})}, {floats({1, 768, 768, 3})},
          "This upscaler does not fit: it takes 1x192x192x3 float and gives 1x768x768x3 float, and the app needs the "
          "colours first: 1x3x192x192 in, 1x3x768x768 out.");
  refused({tile}, {floats({1, 768, 768, 3})},
          "This upscaler does not fit: it takes 1x3x192x192 float and gives 1x768x768x3 float, and the app needs the "
          "colours first: 1x3x192x192 in, 1x3x768x768 out.");
  refused({floats({192, 192, 3})}, {big},
          "This upscaler does not fit: it takes 192x192x3 float and gives 1x3x768x768 float, and the app needs the "
          "colours first: 1x3x192x192 in, 1x3x768x768 out.");

  // Another tile: Qualcomm's own Real-ESRGAN exports take 128 px.
  refused({floats({1, 3, 128, 128})}, {floats({1, 3, 512, 512})},
          "This upscaler does not fit: it takes 1x3x128x128 float and gives 1x3x512x512 float, and the app needs "
          "192x192 float tiles in and 768x768 out.");
  // Another factor.
  refused({tile}, {floats({1, 3, 384, 384})},
          "This upscaler does not fit: it takes 1x3x192x192 float and gives 1x3x384x384 float, and the app needs "
          "192x192 float tiles in and 768x768 out.");
  // A larger tile is refused too: only a corner of it would be filled.
  refused({floats({1, 3, 256, 256})}, {floats({1, 3, 1024, 1024})},
          "This upscaler does not fit: it takes 1x3x256x256 float and gives 1x3x1024x1024 float, and the app needs "
          "192x192 float tiles in and 768x768 out.");
  // Another number type: the same count of values, but not floats.
  refused({other("8-bit", {1, 3, 192, 192})}, {other("8-bit", {1, 3, 768, 768})},
          "This upscaler does not fit: it takes 1x3x192x192 8-bit and gives 1x3x768x768 8-bit, and the app needs "
          "192x192 float tiles in and 768x768 out.");
  refused({tile}, {other("16-bit", {1, 3, 768, 768})},
          "This upscaler does not fit: it takes 1x3x192x192 float and gives 1x3x768x768 16-bit, and the app needs "
          "192x192 float tiles in and 768x768 out.");
  refused({other("16-bit float", {1, 3, 192, 192})}, {big},
          "This upscaler does not fit: it takes 1x3x192x192 16-bit float and gives 1x3x768x768 float, and the app "
          "needs 192x192 float tiles in and 768x768 out.");
  refused({other("", {1, 3, 192, 192})}, {big},
          "This upscaler does not fit: it takes 1x3x192x192 of another type and gives 1x3x768x768 float, and the app "
          "needs 192x192 float tiles in and 768x768 out.");
  // A file that is not an upscaler at all (an SD 1.5 VAE decoder: a latent in, a picture out).
  refused({floats({1, 4, 64, 64})}, {floats({1, 3, 512, 512})},
          "This upscaler does not fit: it takes 1x4x64x64 float and gives 1x3x512x512 float, and the app needs "
          "192x192 float tiles in and 768x768 out.");
  // Not one input, or no output.
  refused({tile, floats({1})}, {big},
          "This upscaler does not fit: it takes 2 inputs and gives 1x3x768x768 float, and the app needs 192x192 float "
          "tiles in and 768x768 out.");
  refused({}, {big},
          "This upscaler does not fit: it takes 0 inputs and gives 1x3x768x768 float, and the app needs 192x192 float "
          "tiles in and 768x768 out.");
  refused({tile}, {},
          "This upscaler does not fit: it takes 1x3x192x192 float and gives nothing, and the app needs 192x192 float "
          "tiles in and 768x768 out.");
  refused({floats({})}, {big},
          "This upscaler does not fit: it takes a single value float and gives 1x3x768x768 float, and the app needs "
          "192x192 float tiles in and 768x768 out.");

  // Sizes whose product does not fit in a size_t are not taken for a small count.
  expect(upscaler_fit::count(floats({65536, 65536, 65536, 65536})) == SIZE_MAX, "a count past size_t is the largest");
  expect(!misfit({floats({65536, 65536, 65536, 65536, 110592})}, {big}).empty(), "and such a file does not fit");
  expect(upscaler_fit::count(floats({4, 0, 7})) == 0, "a zero size is a count of zero");

  if (failures) {
    std::printf("upscaler_fit_test: %d failure(s)\n", failures);
    return 1;
  }
  std::printf("upscaler_fit_test: ok\n");
  return 0;
}
