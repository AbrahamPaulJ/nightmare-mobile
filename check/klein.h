// FLUX.2 Klein 4B: its sizes, its inputs, and its blocks out of the shared parts.
// 5 double blocks (picture and words, each side with layers of its own, one attention over both) and 20 joined ones. A joined block's two wide layers are cut
// where their parts meet: q, k and v | the MLP's way in, and the attention's way out | the MLP's. Each piece has the shape of one side of a double block, so the
// model is 30 units with the same four layers: units 0 to 9 are the double blocks' picture and words sides in turn, 10 to 29 the joined blocks. Parts of equal
// length then share one set of weight memory. The numbers of a step (shift, scale and gate for everything) and the words' first layer are made on the processor:
// one token, and once a picture, against 280 and 50 MB that would stay on the GPU.
#pragma once
#include "ml_drift/samples/check/gpu.h"

namespace klein {

constexpr int kDim = 3072, kHeads = 24, kHead = 128, kPoints = 128, kText = 7680, kTextTokens = 512, kMlp = 9216, kUnits = 30, kDouble = 10;
// One step's numbers, kDim each. The gates carry the size of the running sum already, the scales their 1.
enum Row { kPicture = 0, kWords = 6, kJoined = 12, kLast = 15, kRows = 17 };  // shift, scale, gate | shift, scale, gate | and so on

// "set7.qkv" is one layer of unit 7 in the file that neutral.cc writes.
inline std::string Name(const std::string& name) {
  const std::string root = "model.diffusion_model.";
  const size_t dot = name.find('.');
  return root + (name.rfind("set", 0) == 0 ? "blocks." + name.substr(3, dot - 3) + name.substr(dot) : name) + ".weight";
}

struct Rope {
  std::vector<float> c, s;  // (words + picture) x 64
};
// Four circles of 16 pairs: the picture's places use the second and the third, the words' the last.
inline Rope MakeRope(int side, int high = 0) {  // places in a row, and rows; one number for a square
  Rope r;
  const int all = kTextTokens + side * (high ? high : side);
  for (int t = 0; t < all; ++t) {
    const int at = t - kTextTokens, pos[4] = {0, at < 0 ? 0 : at / side, at < 0 ? 0 : at % side, at < 0 ? t : 0};
    for (int a = 0; a < 4; ++a)
      for (int k = 0; k < 16; ++k) {
        const double angle = pos[a] / std::pow(2000.0, 2.0 * k / 32);
        r.c.push_back(static_cast<float>(std::cos(angle)));
        r.s.push_back(static_cast<float>(std::sin(angle)));
      }
  }
  return r;
}

// 128 channels of the picture's places to one row a place, and back.
inline std::vector<float> Turn(const std::vector<float>& x, size_t rows) {
  const size_t cols = x.size() / rows;
  std::vector<float> y(x.size());
  for (size_t r = 0; r < rows; ++r)
    for (size_t c = 0; c < cols; ++c) y[c * rows + r] = x[r * cols + c];
  return y;
}

// One layer on the processor, over all rows of x.
inline std::vector<float> Layer(const std::string& name, const std::vector<float>& x, int in, int out) {
  const std::vector<float> w = RealWeights(name, {out, in});
  const size_t n = x.size() / in;
  std::vector<float> y(n * out);
  Parallel(out, [&](int o) {
    for (size_t t = 0; t < n; ++t) y[t * out + o] = Dot(&w[static_cast<size_t>(o) * in], &x[t * in], in);
  });
  return y;
}
inline std::vector<float> Silu(std::vector<float> x) {
  for (float& v : x) v = v / (1.0f + std::exp(-v));
  return x;
}
inline std::vector<float> Words(const std::vector<float>& text, float sum) {
  std::vector<float> y = Layer("txt_in", text, kText, kDim);
  for (float& v : y) v *= sum;
  return y;
}
// When the steps of a picture of `tokens` are taken, from 1 to 0: the makers' schedule, which begins slower the larger the picture is (the engine's Flux2Scheduler).
inline std::vector<float> Times(int tokens, int steps) {
  const float many = 0.00016927f * tokens + 0.45666666f, few = 8.73809524e-05f * tokens + 1.89833333f, a = (many - few) / 190;
  const float mu = tokens > 4300 ? many : a * steps + (many - 200 * a), e = std::exp(mu);
  std::vector<float> at = {1};
  for (int i = 1; i < steps; ++i) at.push_back(e / (e + (1 / (1 - static_cast<float>(i) / steps) - 1)));
  at.push_back(0);
  return at;
}
// kRows x kDim numbers for the time `at`, from 1 to 0.
inline std::vector<float> StepNumbers(float at, float sum) {
  std::vector<float> wave(256);
  for (int j = 0; j < 128; ++j) {
    const float a = at * 1000.0f * std::exp(-std::log(10000.0f) * j / 128);
    wave[j] = std::cos(a), wave[j + 128] = std::sin(a);
  }
  const std::vector<float> v = Silu(Layer("time_in.out_layer", Silu(Layer("time_in.in_layer", wave, 256, kDim)), kDim, kDim));
  std::vector<float> all;
  const std::pair<const char*, int> parts[] = {{"double_stream_modulation_img.lin", 6}, {"double_stream_modulation_txt.lin", 6}, {"single_stream_modulation.lin", 3}, {"final_layer.adaLN_modulation.1", 2}};
  for (const auto& p : parts) {
    const std::vector<float> y = Layer(p.first, v, kDim, p.second * kDim);
    all.insert(all.end(), y.begin(), y.end());
  }
  for (int r = 0; r < kRows; ++r)
    for (int i = 0; i < kDim; ++i) {
      float& x = all[static_cast<size_t>(r) * kDim + i];
      if (r % 3 == 1) x += 1.0f;
      if (r % 3 == 2) x *= sum;
    }
  return all;
}

class Gpu : public ::Gpu {
 public:
  using ::Gpu::Gpu;
  // Units `from` up to, not with, `to`. x: the picture's points for the part that begins the model, else the sum over words and picture that the part before gave.
  void Load(const std::vector<float>& x, const std::vector<float>& words, const std::vector<float>& numbers, const Rope& rope, int from, int to) {
    const auto t0 = Clock::now();
    if (from % 2 && from < kDouble) Stop("parts", "a double block cannot be cut in two");
    const int n = o_.tokens, all = kTextTokens + n;
    from_ = from;
    TH sum = x_in_ = Input(from ? BHWC(1, 1, all, kDim) : BHWC(1, 1, n, kPoints), x);
    TH steps = steps_in_ = Input(BHWC(1, 1, kRows, kDim), numbers);
    cos_ = Input(BHWC(1, 1, all, kHead / 2), rope.c);
    sin_ = Input(BHWC(1, 1, all, kHead / 2), rope.s);
    std::vector<md::ValueId> ids = {sum.id, steps.id, cos_.id, sin_.id};
    steps = R("mod", steps), cos_ = R("in", cos_), sin_ = R("in", sin_);
    step_ = b_.Split(steps, Axis::kWidth, std::vector<int>(kRows, 1));
    TH picture, text;
    if (from == 0) {
      picture = Linear("img_in", R("in", sum), kDim);
      if (o_.sum != 1.0f) picture = b_.Multiplication(picture, o_.sum);
      picture = R("sum", picture);
      words_at_ = NextInput();
      text = words_in_ = Input(BHWC(1, 1, kTextTokens, kDim), words);
      ids.push_back(text.id);
      text = R("sum", text);
    } else if (from < kDouble) {
      std::vector<TH> v = b_.Split(R("sum", sum), Axis::kWidth, std::vector<int>{kTextTokens, n});
      text = v[0], picture = v[1];
    }
    int u = from;
    for (; u < std::min(to, kDouble); u += 2) Double(u, &picture, &text);
    if (from < kDouble) sum = b_.Concat(text, picture, Axis::kWidth);
    for (; u < to; ++u) sum = Joined(u, sum);
    if (to == kUnits) {
      sum = b_.Split(sum, Axis::kWidth, std::vector<int>{kTextTokens, n})[1];
      sum = R("last", Linear("final_layer.linear", R("last", Shifted(sum, kLast)), kPoints));
    }
    Build(ids, sum, t0);
  }
  void Next(const std::vector<float>& x, const std::vector<float>& numbers) {
    Refill(0, x_in_, x);
    Refill(1, steps_in_, numbers);
  }
  void Words(const std::vector<float>& words) {
    if (from_ == 0) Refill(words_at_, words_in_, words);  // the other parts get them inside the sum
  }

 private:
  static std::string Set(int unit) { return "set" + std::to_string(unit) + "."; }
  TH Shifted(const TH& x, int row) { return R("norm", b_.Add(R("norm", b_.Multiplication(R("norm", PlainNorm(x)), step_[row + 1])), step_[row])); }
  TH Gated(const TH& x, const TH& h, int row) { return Watch("the sum", R("sum", b_.Add(x, R("gated", b_.Multiplication(h, step_[row + 2]))))); }
  // q, k and v of one unit's tokens, in heads and normed.
  std::vector<TH> Qkv(const std::string& p, const TH& h) {
    std::vector<TH> v = b_.Split(Watch("q, k and v", R("qkv", Linear(p + "qkv", h, 3 * kDim))), Axis::kChannels, std::vector<int>{kDim, kDim, kDim});
    return {R("qkv", QkNorm(p + "qn", Heads(v[0]))), R("qkv", QkNorm(p + "kn", Heads(v[1]))), Heads(v[2])};
  }
  TH Mlp(const std::string& p, const TH& h) {
    std::vector<TH> v = b_.Split(Watch("MLP in", R("mlp", Linear(p + "mlp1", h, 2 * kMlp))), Axis::kChannels, std::vector<int>{kMlp, kMlp});
    return R("mlp", Linear(p + "mlp2", Watch("MLP gated", R("mlp", b_.Multiplication(R("mlp", b_.SiLU(v[0])), v[1]))), kDim));
  }
  void Double(int unit, TH* picture, TH* text) {
    const std::string p = Set(unit), t = Set(unit + 1);
    const std::vector<TH> a = Qkv(p, Shifted(*picture, kPicture)), b = Qkv(t, Shifted(*text, kWords));
    const TH both = Mix(b_.Concat(b[0], a[0], Axis::kWidth), b_.Concat(b[1], a[1], Axis::kWidth), b_.Concat(b[2], a[2], Axis::kWidth), true);
    const std::vector<TH> out = b_.Split(both, Axis::kWidth, std::vector<int>{kTextTokens, o_.tokens});
    *picture = Gated(*picture, R("att", Linear(p + "proj", out[1], kDim)), kPicture);
    *picture = Gated(*picture, Mlp(p, Shifted(*picture, kPicture + 3)), kPicture + 3);
    *text = Gated(*text, R("att", Linear(t + "proj", out[0], kDim)), kWords);
    *text = Gated(*text, Mlp(t, Shifted(*text, kWords + 3)), kWords + 3);
  }
  TH Joined(int unit, const TH& x) {
    const std::string p = Set(unit);
    const TH h = Shifted(x, kJoined);
    const std::vector<TH> a = Qkv(p, h);
    return Gated(x, b_.Add(R("att", Linear(p + "proj", Mix(a[0], a[1], a[2], true), kDim)), Mlp(p, h)), kJoined);
  }
  TH x_in_, steps_in_, words_in_;
  size_t words_at_ = 0;
  std::vector<TH> step_;
};

}  // namespace klein
