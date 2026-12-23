// Host test: 8-bit pixels survive the way to float and back (PixelBytes.hpp), and the inpaint blend gives an unpainted
// picture back unchanged.
//
//   bash backend/tests/run.sh
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <vector>

#include "../src/LaplacianBlend.hpp"
#include "../src/PixelBytes.hpp"

int main() {
  int failures = 0;
  // RequestParser: pixel / 127.5f - 1.0f
  int changed = 0;
  for (int v = 0; v < 256; ++v) changed += byteFromSigned((float)v / 127.5f - 1.0f) != v;
  if (changed) { std::printf("FAIL %d of 256 values change in one round trip\n", changed); ++failures; }

  if (byteFromSigned(-5) != 0 || byteFromSigned(5) != 255 || byteFromSigned(NAN) != 0 || byteFrom255(254.6) != 255) {
    std::printf("FAIL out of range\n");
    ++failures;
  }

  // decoded values between two levels: no bias
  double sum = 0;
  int n = 0;
  for (double v = -0.999; v < 0.999; v += 0.0007, ++n) sum += byteFromSigned(v) - (v + 1.0) * 127.5;
  if (std::fabs(sum / n) > 0.02) { std::printf("FAIL mean error %.3f levels\n", sum / n); ++failures; }

  // the blend, mask 0 everywhere: the picture itself
  const int H = 64, W = 96;
  std::vector<int> shape = {3, H, W};
  xt::xarray<float> photo = xt::zeros<float>(shape), painted = xt::zeros<float>(shape), mask = xt::zeros<float>(shape);
  std::srand(1);
  std::vector<int> want;
  for (int c = 0; c < 3; ++c)
    for (int y = 0; y < H; ++y)
      for (int x = 0; x < W; ++x) {
        want.push_back(std::rand() & 255);
        photo(c, y, x) = (float)want.back() / 127.5f - 1.0f;
        painted(c, y, x) = (float)(std::rand() & 255) / 127.5f - 1.0f;
      }
  auto out = laplacianPyramidBlend(photo, painted, mask);
  size_t i = 0, moved = 0;
  for (int c = 0; c < 3; ++c)
    for (int y = 0; y < H; ++y)
      for (int x = 0; x < W; ++x) moved += byteFromSigned(out(c, y, x)) != want[i++];
  if (moved) { std::printf("FAIL %zu of %zu unpainted values change\n", moved, i); ++failures; }

  std::printf(failures ? "pixel_bytes_test: FAILED\n" : "pixel_bytes_test: ok\n");
  return failures != 0;
}
