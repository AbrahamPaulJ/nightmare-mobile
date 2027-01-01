// Anima: its sizes, its inputs, and its 28 blocks out of the shared parts; and one block on the processor in 32 bit to check them against.
#pragma once
#include "ml_drift/samples/check/gpu.h"

namespace {

constexpr int kDim = 2048, kHeads = 16, kHead = 128, kText = 1024, kTextTokens = 512, kMlp = 8192, kLora = 256;

struct Rope {
  std::vector<float> c, s;  // tokens x 64
};
// Anima stretches the height's and the width's circle by 4 (4^(42/40) on the base); the made-up runs do not need it.
Rope MakeRope(int tokens, double stretch = 1) {
  const int side = static_cast<int>(std::lround(std::sqrt(static_cast<double>(tokens))));
  const int dims[3] = {44, 42, 42};
  Rope r;
  r.c.resize(static_cast<size_t>(tokens) * 64);
  r.s.resize(r.c.size());
  for (int t = 0; t < tokens; ++t) {
    const int pos[3] = {0, t / side, t % side};
    int j = 0;
    for (int a = 0; a < 3; ++a)
      for (int k = 0; k < dims[a] / 2; ++k, ++j) {
        const double ang = pos[a] / std::pow(a ? 10000.0 * stretch : 10000.0, 2.0 * k / dims[a]);
        r.c[t * 64 + j] = static_cast<float>(std::cos(ang));
        r.s[t * 64 + j] = static_cast<float>(std::sin(ang));
      }
  }
  return r;
}

struct Inputs {
  std::vector<float> x, text, t, temb;
};
Inputs MakeInputs(int tokens) {
  return {Noise("x", static_cast<size_t>(tokens) * kDim, 1.7f), Noise("text", static_cast<size_t>(kTextTokens) * kText, 1.7f),
          Noise("t", kDim, 1.7f), Noise("temb", 3 * kDim, 0.5f)};
}
// 16 channels of height x width to one row of 68 a patch: channel by channel, 2 x 2 points each, the 17th channel is zero.
std::vector<float> Patches(const std::vector<float>& z, int side) {
  std::vector<float> x(static_cast<size_t>(side) * side * 68, 0.0f);
  const int w = 2 * side;
  for (int c = 0; c < 16; ++c)
    for (int y = 0; y < w; ++y)
      for (int i = 0; i < w; ++i) x[(static_cast<size_t>(y / 2) * side + i / 2) * 68 + c * 4 + (y % 2) * 2 + i % 2] = z[(static_cast<size_t>(c) * w + y) * w + i];
  return x;
}
// And back, where the model gives point by point, 16 channels each.
std::vector<float> Unpatch(const std::vector<float>& x, int side) {
  std::vector<float> z(x.size());
  const int w = 2 * side;
  for (int c = 0; c < 16; ++c)
    for (int y = 0; y < w; ++y)
      for (int i = 0; i < w; ++i) z[(static_cast<size_t>(c) * w + y) * w + i] = x[(static_cast<size_t>(y / 2) * side + i / 2) * 64 + ((y % 2) * 2 + i % 2) * 16 + c];
  return z;
}
std::vector<float> TimeWave(float t) {
  std::vector<float> v(kDim);
  for (int j = 0; j < kDim / 2; ++j) {
    const double a = t * std::exp(-std::log(10000.0) * j / (kDim / 2));
    v[j] = static_cast<float>(std::cos(a));
    v[j + kDim / 2] = static_cast<float>(std::sin(a));
  }
  return v;
}

class AnimaGpu : public Gpu {
 public:
  using Gpu::Gpu;
  // Blocks `from` up to, not with, `to`. A part that does not begin the model gets the sum that runs through the blocks instead of the patches.
  void Load(const Inputs& in, const Rope& rope, int from, int to) {
    auto t0 = Clock::now();
    const int n = o_.tokens;
    from_ = from;
    TH x = Input(BHWC(1, 1, n, o_.real && from == 0 ? 68 : kDim), in.x), text = Input(BHWC(1, 1, kTextTokens, kText), in.text);
    TH t = Input(BHWC(1, 1, 1, kDim), in.t), temb;
    x_in_ = x, t_in_ = t;  // the first and the third input
    cos_ = Input(BHWC(1, 1, n, kHead / 2), rope.c);
    sin_ = Input(BHWC(1, 1, n, kHead / 2), rope.s);
    std::vector<md::ValueId> ids = {x.id, text.id, t.id, cos_.id, sin_.id};
    if (o_.real) {  // here x is the picture's patches and t the plain wave of the time
      if (from == 0) {
        x = Watch("patches in", Linear("x_embedder.proj.1", x, kDim));
        if (o_.sum != 1.0f) x = b_.Multiplication(x, o_.sum);
      }
      temb = Watch("time", Linear("t_embedder.1.linear_2", b_.SiLU(Linear("t_embedder.1.linear_1", t, kDim)), 3 * kDim));
      md::Tensor<md::Linear, DataType::kFloat32> g;
      g.shape = md::Linear(kDim);
      g.data = RealWeights("t_embedding_norm", {kDim});
      t = b_.RMSNormalization(t, 1e-6f, &g);
    } else {
      temb = Input(BHWC(1, 1, 1, 3 * kDim), in.temb);
      ids.push_back(temb.id);
    }
    x = R(from == 0 ? "in" : "sum", x), text = R("in", text), cos_ = R("in", cos_), sin_ = R("in", sin_);
    temb = R("time", temb), t = R("time", t);
    TH act = R("time", b_.SiLU(t));
    for (int i = from; i < to; ++i) {
      const std::string p = "set" + std::to_string(i % o_.sets) + ".";
      TH gate;
      TH h = AdaNorm(p + "ada_self", x, act, temb, &gate);
      x = R("sum", b_.Add(x, R("gated", b_.Multiplication(Attention(p + "self", h, h, true), gate))));
      h = AdaNorm(p + "ada_cross", x, act, temb, &gate);
      x = R("sum", b_.Add(x, R("gated", b_.Multiplication(Attention(p + "cross", h, text, false), gate))));
      h = AdaNorm(p + "ada_mlp", x, act, temb, &gate);
      h = R("mlp", Linear(p + "fc2", R("mlp", Gelu(Watch("inside the MLP", R("mlp", Linear(p + "fc1", h, kMlp))))), kDim));
      x = Watch("after a block", R("sum", b_.Add(x, R("gated", b_.Multiplication(h, gate)))));
    }
    if (o_.real && to == o_.blocks) {
      TH m = Linear("final_layer.adaln_modulation.2", Linear("final_layer.adaln_modulation.1", act, kLora), 2 * kDim);
      m = b_.Add(m, b_.Split(temb, Axis::kChannels, std::vector<int>{2 * kDim, kDim})[0]);
      std::vector<TH> v = b_.Split(m, Axis::kChannels, std::vector<int>{kDim, kDim});  // shift, scale
      x = b_.Add(b_.Multiplication(PlainNorm(x), b_.Add(v[1], 1.0f)), v[0]);
      x = R("last", Linear("final_layer.linear", R("last", x), 64));
    }
    Build(ids, x, t0);
  }
  void Next(const std::vector<float>& x, const std::vector<float>& t) {
    Refill(0, x_in_, x);
    Refill(2, t_in_, t);
  }

 private:
  TH AdaNorm(const std::string& p, const TH& x, const TH& act, const TH& temb, TH* gate) {
    TH m = R("mod", b_.Add(R("mod", Linear(p + ".2", R("mod", Linear(p + ".1", act, kLora)), 3 * kDim)), temb));
    std::vector<TH> v = b_.Split(m, Axis::kChannels, std::vector<int>{kDim, kDim, kDim});  // shift, scale, gate
    *gate = Watch("gate", o_.sum == 1.0f ? v[2] : R("mod", b_.Multiplication(v[2], o_.sum)));
    return R("norm", b_.Add(R("norm", b_.Multiplication(R("norm", PlainNorm(x)), R("mod", b_.Add(v[1], 1.0f)))), v[0]));
  }
  TH Attention(const std::string& p, const TH& x, const TH& context, bool rope) {
    TH q = Watch("query", R("qkv", Linear(p + ".q", x, kDim)));
    TH k = Watch("key", R("qkv", Linear(p + ".k", context, kDim)));
    TH v = Watch("value", R("qkv", Linear(p + ".v", context, kDim)));
    return Watch("attention out", R("att", Linear(p + ".o", Attend(p + ".qn", p + ".kn", q, k, v, rope), kDim)));
  }
  TH x_in_, t_in_;
};

// ---------------------------------------------------------------- the same block on the CPU, in 32 bit

void Parallel(int n, const std::function<void(int)>& f) {
  std::atomic<int> next{0};
  std::vector<std::thread> t;
  for (int k = 0; k < 6; ++k)
    t.emplace_back([&] {
      for (int i; (i = next++) < n;) f(i);
    });
  for (auto& x : t) x.join();
}
float Dot(const float* a, const float* b, int n) {
  float s[16] = {0};
  for (int i = 0; i < n; i += 16)
    for (int k = 0; k < 16; ++k) s[k] += a[i + k] * b[i + k];
  float r = 0;
  for (float v : s) r += v;
  return r;
}
using Vec = std::vector<float>;
Vec CpuLinear(const std::string& name, const Vec& x, int in, int out) {
  const RawWeights raw = MakeRaw(name, out, in);
  const int n = static_cast<int>(x.size() / in);
  Vec y(static_cast<size_t>(n) * out);
  Parallel(out, [&](int o) {
    Vec w(in);
    for (int i = 0; i < in; ++i) w[i] = raw.q[static_cast<size_t>(o) * in + i] * raw.scale[o];
    for (int t = 0; t < n; ++t) y[static_cast<size_t>(t) * out + o] = Dot(&w[0], &x[static_cast<size_t>(t) * in], in);
  });
  return y;
}
void CpuQkNorm(const std::string& name, Vec& x) {
  const Vec g = NormGamma(name, kHead);
  for (size_t i = 0; i < x.size(); i += kHead) {
    double s = 0;
    for (int k = 0; k < kHead; ++k) s += static_cast<double>(x[i + k]) * x[i + k];
    const float r = static_cast<float>(1.0 / std::sqrt(s / kHead + 1e-6));
    for (int k = 0; k < kHead; ++k) x[i + k] *= r * g[k];
  }
}
void CpuRotate(const Rope& r, Vec& x, int n) {
  for (int t = 0; t < n; ++t)
    for (int h = 0; h < kHeads; ++h) {
      float* v = &x[static_cast<size_t>(t) * kDim + h * kHead];
      for (int j = 0; j < 64; ++j) {
        const float a = v[j], b = v[j + 64], c = r.c[t * 64 + j], s = r.s[t * 64 + j];
        v[j] = a * c - b * s;
        v[j + 64] = b * c + a * s;
      }
    }
}
Vec CpuAttention(const std::string& p, const Vec& x, const Vec& ctx, int cdim, const Rope* rope) {
  Vec q = CpuLinear(p + ".q", x, kDim, kDim), k = CpuLinear(p + ".k", ctx, cdim, kDim), v = CpuLinear(p + ".v", ctx, cdim, kDim);
  const int nq = static_cast<int>(q.size() / kDim), nk = static_cast<int>(k.size() / kDim);
  CpuQkNorm(p + ".qn", q);
  CpuQkNorm(p + ".kn", k);
  if (rope) CpuRotate(*rope, q, nq), CpuRotate(*rope, k, nk);
  Vec a(q.size(), 0.0f);
  Parallel(nq * kHeads, [&](int j) {
    const size_t at = static_cast<size_t>(j / kHeads) * kDim + (j % kHeads) * kHead;
    const int off = (j % kHeads) * kHead;
    Vec w(nk);
    float top = -1e30f;
    for (int i = 0; i < nk; ++i) {
      w[i] = Dot(&q[at], &k[static_cast<size_t>(i) * kDim + off], kHead) / std::sqrt(static_cast<float>(kHead));
      top = std::max(top, w[i]);
    }
    double sum = 0;
    for (float& e : w) e = std::exp(e - top), sum += e;
    for (int i = 0; i < nk; ++i) {
      const float e = static_cast<float>(w[i] / sum);
      const float* s = &v[static_cast<size_t>(i) * kDim + off];
      for (int d = 0; d < kHead; ++d) a[at + d] += e * s[d];
    }
  });
  return CpuLinear(p + ".o", a, kDim, kDim);
}
Vec CpuAdaNorm(const std::string& p, const Vec& x, const Vec& act, const Vec& temb, Vec* gate) {
  Vec m = CpuLinear(p + ".2", CpuLinear(p + ".1", act, kDim, kLora), kLora, 3 * kDim);
  for (size_t i = 0; i < m.size(); ++i) m[i] += temb[i];
  gate->assign(m.begin() + 2 * kDim, m.end());
  Vec y(x.size());
  for (size_t t = 0; t < x.size(); t += kDim) {
    double mean = 0, var = 0;
    for (int i = 0; i < kDim; ++i) mean += x[t + i];
    mean /= kDim;
    for (int i = 0; i < kDim; ++i) var += (x[t + i] - mean) * (x[t + i] - mean);
    const double r = 1.0 / std::sqrt(var / kDim + 1e-6);
    for (int i = 0; i < kDim; ++i) y[t + i] = static_cast<float>((x[t + i] - mean) * r) * (1.0f + m[kDim + i]) + m[i];
  }
  return y;
}
void CpuAdd(Vec& x, const Vec& h, const Vec& gate) {
  for (size_t i = 0; i < x.size(); ++i) x[i] += h[i] * gate[i % kDim];
}
Vec CpuRun(const Inputs& in, const Rope& rope, int blocks) {
  Vec x = in.x, act = in.t, gate;
  for (float& v : act) v = v / (1.0f + std::exp(-v));
  for (int i = 0; i < blocks; ++i) {
    const std::string p = "set" + std::to_string(i) + ".";
    Vec h = CpuAdaNorm(p + "ada_self", x, act, in.temb, &gate);
    CpuAdd(x, CpuAttention(p + "self", h, h, kDim, &rope), gate);
    h = CpuAdaNorm(p + "ada_cross", x, act, in.temb, &gate);
    CpuAdd(x, CpuAttention(p + "cross", h, in.text, kText, nullptr), gate);
    h = CpuAdaNorm(p + "ada_mlp", x, act, in.temb, &gate);
    h = CpuLinear(p + "fc1", h, kDim, kMlp);
    for (float& v : h) v = 0.5f * v * (1.0f + std::erf(v * 0.70710678f));
    CpuAdd(x, CpuLinear(p + "fc2", h, kMlp, kDim), gate);
  }
  return x;
}

}  // namespace
