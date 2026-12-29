#ifndef STARTNOISE_HPP
#define STARTNOISE_HPP

#include <algorithm>
#include <cmath>
#include <cstddef>
#include <limits>
#include <string>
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

// ---------------------------------------------------------------------------
// What a quantized UNet can hold (nightmare 065). Its input and its output
// have a fixed 16-bit range, about -4.6 to 5.1, and a noise value beyond it
// is cut. dpm and euler take away exactly the noise the model reports, so
// what was cut off stays in the picture: a black and white dot of about 15 px
// (Juggernaut XL v75, seed 12345: -4.96 where the output ends at -4.59).
struct Range {
  float lo = -std::numeric_limits<float>::infinity();
  float hi = std::numeric_limits<float>::infinity();
  bool limited() const { return std::isfinite(lo) || std::isfinite(hi); }
  // The part both hold.
  void meet(float l, float h) {
    lo = std::max(lo, l);
    hi = std::min(hi, h);
  }
};

// Values up to this far beyond the range stay as they are. Seen on a flat grey
// wall, dpm 20 steps: over by 0.06 nothing, 0.10 a faint tint, 0.15 a small
// dot, 0.22 and more a black one. Every picture they are in keeps its bytes.
constexpr float kLeaveAlone = 0.06f;
// Below this a model whose tensors show no range is not measured: the ends of
// those files (SDXL) are 4.3 and more. ⚠ Not for a range that is shown: the
// output of the SD 1.5 Swap files for v79 ends at -3.85.
constexpr float kMeasureFrom = 4.2f;

inline float largest(const xt::xarray<float> &z) {
  float m = 0.0f;
  for (size_t i = 0; i < z.size(); ++i) m = std::max(m, std::abs(z.data()[i]));
  return m;
}

// Brings every value that is beyond the range by more than kLeaveAlone to its
// end; returns how many. `scale`: the noise is already multiplied by it.
inline size_t limit(xt::xarray<float> &z, const Range &r, float scale = 1.0f) {
  size_t n = 0;
  float *v = z.data();
  for (size_t i = 0; i < z.size(); ++i) {
    if (v[i] < (r.lo - kLeaveAlone) * scale) {
      v[i] = r.lo * scale;
      ++n;
    } else if (v[i] > (r.hi + kLeaveAlone) * scale) {
      v[i] = r.hi * scale;
      ++n;
    }
  }
  return n;
}

// Whether a sampler keeps what the model could not take away. Those that add
// noise of their own at each step (Euler a, LCM, the SDE ones) lose it on the
// way: simulated with their real schedules, no spot was left.
inline bool keepsNoise(std::string sampler) {
  for (const char *end : {"_karras", "_exponential"}) {
    const std::string e = end;
    if (sampler.size() > e.size() &&
        sampler.compare(sampler.size() - e.size(), e.size(), e) == 0)
      sampler.resize(sampler.size() - e.size());
  }
  for (const char *adds : {"euler_a", "eulera", "dpmpp_sde", "lcm",
                           "lcm_trailing", "dpm_sde", "dpm3_sde"})
    if (sampler == adds) return false;
  return true;
}

// Most SDXL files take and give float32 and go to 16 bits inside the graph, so
// no tensor tells the range. One UNet run does: noise with 128 far values on
// each side, 6 to 7.5. A model that holds them gives each back near its own
// value; one that does not gives the end of its range for all of them.
struct Probe {
  xt::xarray<float> sample;  // [1, channels, h, w]
  std::vector<size_t> low, high;
};

inline Probe probe(int channels, int h, int w) {
  Probe p;
  const std::vector<int> shape = {1, channels, h, w};
  // An engine of its own: the render's stream does not move.
  xt::random::default_engine_type engine(1u);
  p.sample = xt::random::randn<float>(shape, 0.0f, 1.0f, engine);
  for (int k = 0, c = 0; c < channels; ++c)
    for (int i = 0; i < 8; ++i)
      for (int j = 0; j < 8; ++j, ++k) {
        const int y = (4 * i + 1 + (c & 1) * 2) * h / 32;
        const int x = (4 * j + 1 + (c & 2)) * w / 32;
        const size_t at = ((size_t)c * h + y) * w + x;
        const float far = 6.0f + 1.5f * (float)(k / 2) / (float)(channels * 32);
        const bool high = ((i + j) & 1) != 0;
        p.sample.data()[at] = high ? far : -far;
        (high ? p.high : p.low).push_back(at);
      }
  return p;
}

// The range the model's answer to probe() shows, open on a side with no clear
// end: the answers there must lie together (80 % of them within 0.15, where
// the values asked span 1.5) and between 3.5 and 5.8.
inline Range measured(const Probe &p, const float *answer) {
  auto side = [&](const std::vector<size_t> &at, float sign) {
    std::vector<float> v;
    for (size_t i : at) v.push_back(sign * answer[i]);
    std::sort(v.begin(), v.end());
    const float inf = std::numeric_limits<float>::infinity();
    if (v.size() < 10 || !std::isfinite(v.front()) || !std::isfinite(v.back()))
      return inf;
    const float middle = v[v.size() / 2];
    const bool flat = v[v.size() * 9 / 10] - v[v.size() / 10] < 0.15f;
    return flat && middle > 3.5f && middle < 5.8f ? middle : inf;
  };
  Range r;
  r.lo = -side(p.low, -1.0f);
  r.hi = side(p.high, 1.0f);
  return r;
}

}  // namespace start_noise

#endif  // STARTNOISE_HPP
