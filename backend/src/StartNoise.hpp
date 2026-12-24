#ifndef STARTNOISE_HPP
#define STARTNOISE_HPP

#include <algorithm>
#include <cmath>
#include <cstddef>
#include <utility>
#include <vector>
#include <xtensor/xarray.hpp>
#include <xtensor/xeval.hpp>
#include <xtensor/xrandom.hpp>

// The noise an SD, SDXL or Anima render starts from, and the variation seed
// that bends it (nightmare 037). xtensor only, so the host tests can check
// it: backend/tests/start_noise_test.cpp.
namespace start_noise {

// A1111's `slerp` (modules/processing.py) between two noises.
inline xt::xarray<float> slerp(float val, const xt::xarray<float> &low,
                               const xt::xarray<float> &high) {
  double nl = 0.0, nh = 0.0, dot = 0.0;
  for (size_t i = 0; i < low.size(); ++i) {
    nl += (double)low.data()[i] * low.data()[i];
    nh += (double)high.data()[i] * high.data()[i];
    dot += (double)low.data()[i] * high.data()[i];
  }
  dot /= std::sqrt(nl) * std::sqrt(nh);
  if (std::abs(dot) > 0.9995) return xt::eval((1.0f - val) * low + val * high);
  const double omega = std::acos(dot), so = std::sin(omega);
  const float a = (float)(std::sin((1.0 - val) * omega) / so);
  const float b = (float)(std::sin(val * omega) / so);
  return xt::eval(a * low + b * high);
}

struct Pair {
  // Text to image starts from this one.
  xt::xarray<float> latents;
  // img2img and inpaint add this one to the picture they start from; inpaint
  // adds it again at every step.
  xt::xarray<float> noise;
};

// Seeds xtensor's default engine with `seed` and draws the seed's first two
// blocks of `shape`. Every later draw of the render (a sampler's noise at
// each step, UltraFix's detail injection) follows in that same stream.
//
// The variation seed (A1111's subseed) bends BOTH blocks toward the first two
// of its own stream, by `subseed_strength`: 0 leaves the seed alone, 1 gives
// the variation seed's blocks. It draws from an engine of its own, as A1111
// gives the subseed a generator of its own, so the seed's stream is the same
// at any strength.
//
// ⚠ What this replaced reseeded the default engine for the subseed, then
// again for the seed, and stepped over the seed's first block with
// `(void)randn(shape)`. randn is lazy: it draws when its result is assigned,
// so that line drew nothing. At any strength above 0 the second block was the
// first one again and every later draw came one block early: a sampler that
// adds noise (Euler a, LCM, DPM++ SDE) gave another picture at strength 0.01.
// And only `latents` was bent, so on img2img and inpaint, which start from
// `noise`, the strength changed nothing.
inline Pair draw(const std::vector<int> &shape, unsigned seed, unsigned subseed,
                 float subseed_strength) {
  xt::random::seed(seed);
  xt::xarray<float> latents = xt::random::randn<float>(shape);
  xt::xarray<float> noise = xt::random::randn<float>(shape);
  if (subseed_strength > 0.0f) {
    const float strength = std::min(subseed_strength, 1.0f);
    xt::random::default_engine_type sub_engine(subseed);
    xt::xarray<float> sub =
        xt::random::randn<float>(shape, 0.0f, 1.0f, sub_engine);
    xt::xarray<float> sub_noise =
        xt::random::randn<float>(shape, 0.0f, 1.0f, sub_engine);
    latents = slerp(strength, latents, sub);
    noise = slerp(strength, noise, sub_noise);
  }
  return {std::move(latents), std::move(noise)};
}

}  // namespace start_noise

#endif  // STARTNOISE_HPP
