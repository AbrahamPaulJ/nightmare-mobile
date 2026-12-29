// Host test: the noise a render starts from, and the variation seed (StartNoise.hpp, native review 2).
//
//   bash backend/tests/run.sh
//
// Review 2: with a variation strength above 0 the pipeline reseeded xtensor's default engine for the
// variation seed and again for the seed, and meant to step over the seed's first block with
// `(void)randn(shape)`. randn is lazy, so that line drew nothing: the second block was the first one
// again and every later draw (a sampler's noise at each step) came one block early. And only the
// first block was bent toward the variation seed, so img2img and inpaint, which start from the
// second, did not follow the strength.
#include <algorithm>
#include <cmath>
#include <cstdio>
#include <vector>

#include "../src/StartNoise.hpp"

namespace {

int failures = 0;

void expect(bool ok, const char *what) {
  if (!ok) {
    std::printf("FAIL %s\n", what);
    ++failures;
  }
}

using Noise = xt::xarray<float>;

// The first `count` blocks of a seed's own stream, drawn the plain way.
std::vector<Noise> blocks(unsigned seed, const std::vector<int> &shape, int count) {
  xt::random::seed(seed);
  std::vector<Noise> out;
  for (int i = 0; i < count; i++) {
    Noise block = xt::random::randn<float>(shape);
    out.push_back(block);
  }
  return out;
}

bool same(const Noise &a, const Noise &b) {
  return a.size() == b.size() && std::equal(a.begin(), a.end(), b.begin());
}

// The root mean square of a - b: about 1.41 for two unrelated noises, 0 for the same one.
double apart(const Noise &a, const Noise &b) {
  if (a.size() != b.size() || a.size() == 0) return 1e9;
  double sum = 0.0;
  for (size_t i = 0; i < a.size(); i++) {
    const double d = (double)a.data()[i] - b.data()[i];
    sum += d * d;
  }
  return std::sqrt(sum / (double)a.size());
}

double length(const Noise &a) {
  double sum = 0.0;
  for (size_t i = 0; i < a.size(); i++) sum += (double)a.data()[i] * a.data()[i];
  return std::sqrt(sum);
}

void check(const std::vector<int> &shape) {
  const unsigned seed = 1234, subseed = 99;
  const std::vector<Noise> s = blocks(seed, shape, 3);     // the seed's stream
  const std::vector<Noise> v = blocks(subseed, shape, 2);  // the variation seed's
  expect(apart(s[0], s[1]) > 1.0 && apart(s[1], s[2]) > 1.0 && apart(s[0], v[0]) > 1.0 && apart(s[1], v[1]) > 1.0,
         "the blocks used below are unrelated noises");

  // Strength 0 is the seed's stream as it always was.
  {
    const start_noise::Pair p = start_noise::draw(shape, seed, subseed, 0.0f);
    const Noise next = xt::random::randn<float>(shape);
    expect(same(p.latents, s[0]) && same(p.noise, s[1]), "strength 0: the seed's first two blocks, bit for bit");
    expect(same(next, s[2]), "strength 0: the next draw is the seed's third block");
  }

  // Whatever the strength, the draws after the two blocks are the ones strength 0 makes: a sampler's
  // noise at each step does not move with the variation seed.
  for (float strength : {0.01f, 0.3f, 1.0f}) {
    const start_noise::Pair p = start_noise::draw(shape, seed, subseed, strength);
    const Noise next = xt::random::randn<float>(shape);
    expect(same(next, s[2]), "strength above 0: the next draw is still the seed's third block");
    expect(apart(p.noise, s[0]) > 1.0, "strength above 0: the second block is not the first one again");
  }

  // A small strength is a small change, to both blocks (0.01 moves each value by 0.016 of a noise).
  {
    const start_noise::Pair p = start_noise::draw(shape, seed, subseed, 0.01f);
    expect(!same(p.latents, s[0]) && apart(p.latents, s[0]) < 0.03, "strength 0.01 nudges the first block");
    expect(!same(p.noise, s[1]) && apart(p.noise, s[1]) < 0.03, "strength 0.01 nudges the second block");
  }

  // Strength 1, and anything above it, is the variation seed's own two blocks.
  {
    const start_noise::Pair p = start_noise::draw(shape, seed, subseed, 1.0f);
    expect(apart(p.latents, v[0]) < 1e-6, "strength 1: the first block is the variation seed's first");
    expect(apart(p.noise, v[1]) < 1e-6, "strength 1: the second block is the variation seed's second");
    const start_noise::Pair over = start_noise::draw(shape, seed, subseed, 2.5f);
    expect(same(over.latents, p.latents) && same(over.noise, p.noise), "a strength above 1 is 1");
  }

  // In between, each block is the slerp of the two seeds' blocks. For the first block that is what
  // it was before the change: plain text to image with a sampler that adds no noise keeps its picture.
  {
    const start_noise::Pair p = start_noise::draw(shape, seed, subseed, 0.3f);
    expect(same(p.latents, start_noise::slerp(0.3f, s[0], v[0])), "strength 0.3: the first blocks, slerped");
    expect(same(p.noise, start_noise::slerp(0.3f, s[1], v[1])), "strength 0.3: the second blocks, slerped");
  }

  // A strength below 0, or one that is not a number, is off.
  {
    const start_noise::Pair below = start_noise::draw(shape, seed, subseed, -0.5f);
    const start_noise::Pair nan = start_noise::draw(shape, seed, subseed, std::nanf(""));
    expect(same(below.latents, s[0]) && same(below.noise, s[1]), "a strength below 0 is off");
    expect(same(nan.latents, s[0]) && same(nan.noise, s[1]), "a NaN strength is off");
  }

  // The slerp: its ends are the two noises, and halfway it has a noise's length (a plain mix of two
  // unrelated noises would be 0.71 of it, which is a flatter picture).
  {
    expect(apart(start_noise::slerp(0.0f, s[0], v[0]), s[0]) < 1e-6, "slerp at 0 is the first noise");
    expect(apart(start_noise::slerp(1.0f, s[0], v[0]), v[0]) < 1e-6, "slerp at 1 is the second noise");
    const double half = length(start_noise::slerp(0.5f, s[0], v[0]));
    const double low = std::min(length(s[0]), length(v[0])), high = std::max(length(s[0]), length(v[0]));
    expect(half > 0.98 * low && half < 1.02 * high, "slerp at 0.5 keeps the length of a noise");
    expect(apart(start_noise::slerp(0.4f, s[0], s[0]), s[0]) < 1e-6, "a noise slerped with itself is itself");
  }
}

// nightmare (065): the start noise and what a quantized UNet can hold. Juggernaut XL v75's range, read on the phone: the
// output ends at -4.5923, the input at 5.10.
void checkLimit() {
  using namespace start_noise;
  const std::vector<int> shape = {1, 4, 128, 128};
  Range jugg;
  jugg.meet(-4.918f, 5.10f);
  jugg.meet(-4.5923f, 5.151f);
  expect(jugg.lo == -4.5923f && jugg.hi == 5.10f, "a range is what the input and the output both hold");

  Noise dot = draw(shape, 12345, 0, 0.0f).latents;
  const Noise was = dot;
  // On the phone at channel 2, x 103, y 88 (the dot at 828, 708). libstdc++ gives each pair of values the other way round: found here.
  const size_t at = std::min_element(was.data(), was.data() + was.size()) - was.data();
  expect(was.data()[at] < -4.9f, "seed 12345 has its far value where the dot was");
  expect(limit(dot, jugg) == 1 && dot.data()[at] == jugg.lo, "seed 12345: that value alone comes to the range's end");
  dot.data()[at] = was.data()[at];
  expect(same(dot, was), "seed 12345: every other value keeps its bytes");
  for (unsigned seed : {1u, 2u, 3u, 4u, 42u}) {
    Noise z = draw(shape, seed, 0, 0.0f).latents;
    const Noise before = z;
    expect(limit(z, jugg) == 0 && same(z, before), "a clean seed keeps its bytes");
  }
  Noise scaled = xt::eval(was * 14.6146f);
  expect(limit(scaled, jugg, 14.6146f) == 1 && std::abs(scaled.data()[at] - jugg.lo * 14.6146f) < 1e-4f, "the scaled noise of Euler as well");
  Noise free = was;
  expect(limit(free, Range()) == 0 && same(free, was), "a model with no range changes nothing");

  // The measuring run, against models that cut at given ends and answer with a small error.
  const Probe p = probe(4, 128, 128);
  expect(p.low.size() == 128 && p.high.size() == 128, "128 far values on each side");
  std::vector<size_t> all = p.low;
  all.insert(all.end(), p.high.begin(), p.high.end());
  std::sort(all.begin(), all.end());
  expect(std::unique(all.begin(), all.end()) == all.end() && all.back() < p.sample.size(), "each at a place of its own");
  auto model = [&](float lo, float hi, float error) {
    std::vector<float> a(p.sample.begin(), p.sample.end());
    for (size_t i = 0; i < a.size(); ++i) a[i] = std::min(std::max(a[i], lo), hi) + error * std::sin((float)i);
    return measured(p, a.data());
  };
  const Range r = model(-4.5923f, 5.10f, 0.02f);
  expect(std::abs(r.lo + 4.5923f) < 0.03f && std::abs(r.hi - 5.10f) < 0.03f, "a model's two ends are found");
  expect(!model(-100.0f, 100.0f, 0.02f).limited(), "a model that holds every value has no limit");
  expect(!model(-2.0f, 2.0f, 0.02f).limited(), "ends nowhere near noise's (a v-prediction model) are none");
  expect(!model(-4.6f, 4.6f, 0.5f).limited(), "answers that do not lie together are none");
  const Range one = model(-4.44f, 100.0f, 0.02f);
  expect(std::isfinite(one.lo) && !std::isfinite(one.hi), "one end can be open");
  std::vector<float> broken(p.sample.size(), std::nanf(""));
  expect(!measured(p, broken.data()).limited(), "a broken answer is no range");

  // It moves nothing in the render's own stream.
  xt::random::seed(7);
  const Noise a = xt::random::randn<float>(shape);
  xt::random::seed(7);
  (void)probe(4, 64, 64);
  const Noise b = xt::random::randn<float>(shape);
  expect(same(a, b), "the measuring noise leaves the seed's stream alone");
  expect(probe(4, 64, 96).low.size() == 128, "any size");

  for (const char *s : {"dpm", "dpm_karras", "euler", "euler_exponential", "dpm3"}) expect(keepsNoise(s), "keeps what is cut");
  for (const char *s : {"euler_a", "euler_a_karras", "dpm_sde", "dpm3_sde_exponential", "lcm", "lcm_trailing", "dpmpp_sde_karras"})
    expect(!keepsNoise(s), "adds noise of its own");
}

}  // namespace

int main() {
  checkLimit();
  check({1, 4, 64, 64});    // SD 1.5 at 512 px
  check({1, 4, 128, 128});  // SDXL at 1024 px
  check({1, 16, 96, 64});   // a 16-channel latent
  check({1, 3, 5, 7});      // an odd count: the engine's position must not depend on it

  if (failures) {
    std::printf("start_noise_test: %d failure(s)\n", failures);
    return 1;
  }
  std::printf("start_noise_test: ok\n");
  return 0;
}
