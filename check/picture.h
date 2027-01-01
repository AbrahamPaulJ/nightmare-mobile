// A finished latent of Anima into a picture, on the processor alone: the decoder of taew2_1 (Ollin Boer Bohan's TAEHV, MIT), for one picture. And a .png writer.
// Plain C++ with vectors of four floats, so it runs on every 64-bit phone: no newer instructions are asked for.
#pragma once
#include <algorithm>
#include <atomic>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <functional>
#include <string>
#include <thread>
#include <vector>

#include "weights_file.h"

class SmallDecoder {
 public:
  // latent: 16 channels of side x side. rgb: 8 x side x 8 x side x 3, from 0 to 1. An empty answer means it worked.
  std::string Decode(const WeightsFile& f, const std::vector<float>& latent, int side, std::vector<float>* rgb) {
    if (latent.size() != static_cast<size_t>(side) * side * 16) return "the latent has another size";
    f_ = &f, bad_.clear();
    Plane z(side, side, 16);
    for (int c = 0; c < 16; ++c)
      for (int i = 0; i < side * side; ++i) z.d[i * 16 + c] = std::tanh(latent[static_cast<size_t>(c) * side * side + i] / 3) * 3;
    // The model makes four frames of one latent and the last of them is the picture: each block looks at the frame before, so the others are made as far as needed.
    std::vector<Plane> x = {Conv(z, nullptr, "decoder.1", 256, true)};
    int n = 3;
    for (int level = 0; level < 3; ++level, n += 6) {
      const int c = level == 0 ? 256 : level == 1 ? 128 : 64;
      for (int b = 0; b < 3 && bad_.empty(); ++b) x = Blocks(x, "decoder." + std::to_string(n + b), c);
      std::vector<Plane> y;
      for (size_t t = 0; t < x.size() && bad_.empty(); ++t) {
        const int times = level == 0 ? 1 : 2;
        for (int k = 0; k < times; ++k) {
          if (level == 2 && (t + 1 < x.size() || k + 1 < times)) continue;
          y.push_back(Conv(Twice(Grow(x[t], "decoder." + std::to_string(n + 4), times, k)), nullptr, "decoder." + std::to_string(n + 5), c == 256 ? 128 : 64, false, false));
        }
      }
      x = std::move(y);
    }
    if (!bad_.empty()) return bad_;
    for (float& v : x[0].d) v = std::max(v, 0.0f);
    Plane p = Conv(x[0], nullptr, "decoder.22", 3, false);
    if (!bad_.empty()) return bad_;
    for (float& v : p.d) {
      if (!std::isfinite(v)) return "the picture holds numbers that are not finite";
      v = std::min(1.0f, std::max(0.0f, v));
    }
    *rgb = std::move(p.d);
    return "";
  }

 private:
  typedef float V __attribute__((vector_size(16)));
  struct Plane {
    int h = 0, w = 0, c = 0;
    std::vector<float> d;  // row by row, all channels of a place together
    Plane() = default;
    Plane(int h_, int w_, int c_) : h(h_), w(w_), c(c_), d(static_cast<size_t>(h_) * w_ * c_) {}
  };
  static void Rows(int n, const std::function<void(int)>& f) {
    std::atomic<int> next{0};
    std::vector<std::thread> t;
    const int many = std::max(1u, std::min(8u, std::thread::hardware_concurrency()));
    for (int k = 0; k < many; ++k)
      t.emplace_back([&] {
        for (int i; (i = next++) < n;) f(i);
      });
    for (auto& x : t) x.join();
  }
  std::vector<float> Get(const std::string& name, const std::vector<long>& shape) {
    std::vector<float> v;
    const std::string bad = f_->Read(name, shape, &v);
    if (!bad.empty()) bad_ = bad, v.assign(1, 0);
    return v;
  }
  // 3 x 3 over `x` and, where given, `past` behind it in the channels.
  Plane Conv(const Plane& x, const Plane* past, const std::string& name, int out, bool relu, bool bias = true) {
    const int in = x.c * (past ? 2 : 1), blocks = (out + 15) / 16;
    Plane y(x.h, x.w, out);
    const std::vector<float> raw = Get(name + ".weight", {out, in, 3, 3}), add = bias ? Get(name + ".bias", {out}) : std::vector<float>(out);
    if (!bad_.empty()) return y;
    // 16 output channels at a time; for each row of the kernel the three places side by side, as the picture has them
    std::vector<float> w(static_cast<size_t>(blocks) * 9 * in * 16), b(static_cast<size_t>(blocks) * 16);
    for (int o = 0; o < out; ++o) {
      b[o] = add[o];
      for (int i = 0; i < in; ++i)
        for (int k = 0; k < 9; ++k) w[((static_cast<size_t>(o / 16) * 9 + k) * in + i) * 16 + o % 16] = raw[(static_cast<size_t>(o) * in + i) * 9 + k];
    }
    // a border of zeros all round
    const int pw = x.w + 2;
    std::vector<float> p(static_cast<size_t>(x.h + 2) * pw * in);
    Rows(x.h, [&](int r) {
      for (int c = 0; c < x.w; ++c) {
        float* to = &p[(static_cast<size_t>(r + 1) * pw + c + 1) * in];
        const size_t at = (static_cast<size_t>(r) * x.w + c) * x.c;
        memcpy(to, &x.d[at], x.c * 4);
        if (past) memcpy(to + x.c, &past->d[at], x.c * 4);
      }
    });
    Rows(x.h, [&](int r) {
      for (int k = 0; k < blocks; ++k)
        for (int c = 0; c < x.w; c += 4) {
          const int n = std::min(4, x.w - c);
          float got[4][16];
          Four(&p[(static_cast<size_t>(r) * pw + c) * in], static_cast<size_t>(pw) * in, in, n, &w[static_cast<size_t>(k) * 9 * in * 16], &b[k * 16], got);
          for (int i = 0; i < n; ++i)
            for (int o = 0; o < std::min(16, out - k * 16); ++o) {
              const float v = got[i][o];
              y.d[(static_cast<size_t>(r) * x.w + c + i) * out + k * 16 + o] = relu && v < 0 ? 0 : v;
            }
        }
    });
    return y;
  }
  // 16 channels of up to four places side by side.
  static void Four(const float* p, size_t row, int in, int n, const float* w, const float* b, float (*got)[16]) {
    V a[4][4];
    for (int i = 0; i < 4; ++i) memcpy(a[i], b, 64);
    const size_t s1 = n > 1 ? in : 0, s2 = n > 2 ? 2 * in : 0, s3 = n > 3 ? 3 * in : 0;  // places past the end are made of the first and thrown away
    for (int y = 0; y < 3; ++y, p += row)
      for (int j = 0; j < 3 * in; ++j, w += 16) {
        V k[4];
        memcpy(k, w, 64);
        const float v0 = p[j], v1 = p[j + s1], v2 = p[j + s2], v3 = p[j + s3];
        for (int q = 0; q < 4; ++q) a[0][q] += k[q] * v0, a[1][q] += k[q] * v1, a[2][q] += k[q] * v2, a[3][q] += k[q] * v3;
      }
    memcpy(got, a, sizeof a);
  }
  std::vector<Plane> Blocks(const std::vector<Plane>& x, const std::string& name, int c) {
    std::vector<Plane> y;
    const Plane none(x[0].h, x[0].w, x[0].c);
    for (size_t t = 0; t < x.size(); ++t) {
      Plane v = Conv(Conv(Conv(x[t], t ? &x[t - 1] : &none, name + ".conv.0", c, true), nullptr, name + ".conv.2", c, true), nullptr, name + ".conv.4", c, false);
      for (size_t i = 0; i < v.d.size(); ++i) v.d[i] = std::max(0.0f, v.d[i] + x[t].d[i]);
      y.push_back(std::move(v));
    }
    return y;
  }
  // Frame `k` of the `times` that this layer makes of one: a mix of the channels, place by place.
  Plane Grow(const Plane& x, const std::string& name, int times, int k) {
    const int c = x.c;
    Plane y(x.h, x.w, c);
    const std::vector<float> w = Get(name + ".conv.weight", {times * c, c, 1, 1});
    if (!bad_.empty()) return y;
    Rows(x.h, [&](int r) {
      for (int i = r * x.w; i < (r + 1) * x.w; ++i)
        for (int o = 0; o < c; ++o) {
          const float *a = &w[static_cast<size_t>(k * c + o) * c], *b = &x.d[static_cast<size_t>(i) * c];
          V s = {0, 0, 0, 0};
          for (int j = 0; j < c; j += 4) {
            V u, v;
            memcpy(&u, a + j, 16);
            memcpy(&v, b + j, 16);
            s += u * v;
          }
          y.d[static_cast<size_t>(i) * c + o] = s[0] + s[1] + s[2] + s[3];
        }
    });
    return y;
  }
  static Plane Twice(const Plane& x) {
    Plane y(2 * x.h, 2 * x.w, x.c);
    for (int r = 0; r < y.h; ++r)
      for (int c = 0; c < y.w; ++c) memcpy(&y.d[(static_cast<size_t>(r) * y.w + c) * x.c], &x.d[(static_cast<size_t>(r / 2) * x.w + c / 2) * x.c], x.c * 4);
    return y;
  }
  const WeightsFile* f_ = nullptr;
  std::string bad_;
};

// rgb from 0 to 1 as a .png, not pressed together: 0.8 MB at 512. An empty answer means it worked.
inline std::string WritePng(const std::string& path, const std::vector<float>& rgb, int w, int h) {
  std::vector<uint8_t> raw;
  for (int y = 0; y < h; ++y) {
    raw.push_back(0);
    for (int x = 0; x < 3 * w; ++x) raw.push_back(static_cast<uint8_t>(std::lround(rgb[static_cast<size_t>(y) * 3 * w + x] * 255)));
  }
  std::vector<uint8_t> z = {0x78, 0x01}, out = {0x89, 'P', 'N', 'G', 13, 10, 26, 10};
  uint32_t a = 1, b = 0;
  for (uint8_t v : raw) a = (a + v) % 65521, b = (b + a) % 65521;
  for (size_t at = 0; at < raw.size(); at += 65535) {
    const size_t n = std::min<size_t>(65535, raw.size() - at);
    for (int v : {static_cast<int>(at + n == raw.size()), static_cast<int>(n & 255), static_cast<int>(n >> 8), static_cast<int>(~n & 255), static_cast<int>(~n >> 8 & 255)}) z.push_back(static_cast<uint8_t>(v));
    z.insert(z.end(), raw.begin() + at, raw.begin() + at + n);
  }
  auto four = [](std::vector<uint8_t>& to, uint32_t v) {
    for (int s = 24; s >= 0; s -= 8) to.push_back(static_cast<uint8_t>(v >> s));
  };
  four(z, b << 16 | a);
  auto chunk = [&](const char* kind, const std::vector<uint8_t>& d) {
    four(out, static_cast<uint32_t>(d.size()));
    const size_t from = out.size();
    out.insert(out.end(), kind, kind + 4);
    out.insert(out.end(), d.begin(), d.end());
    uint32_t c = ~0u;
    for (size_t i = from; i < out.size(); ++i) {
      c ^= out[i];
      for (int k = 0; k < 8; ++k) c = c & 1 ? c >> 1 ^ 0xEDB88320u : c >> 1;
    }
    four(out, ~c);
  };
  std::vector<uint8_t> head;
  four(head, w), four(head, h);
  for (int v : {8, 2, 0, 0, 0}) head.push_back(static_cast<uint8_t>(v));
  chunk("IHDR", head), chunk("IDAT", z), chunk("IEND", {});
  const std::string part = path + ".part";
  FILE* f = fopen(part.c_str(), "wb");
  const bool ok = f && fwrite(out.data(), 1, out.size(), f) == out.size();
  if (!f || fclose(f) != 0 || !ok || rename(part.c_str(), path.c_str()) != 0) return "cannot write " + path;
  return "";
}
