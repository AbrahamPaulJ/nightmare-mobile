// What every part of the check program needs: words out, errors, the guard of memory and time, made-up and real weights.
#pragma once
#ifdef __ANDROID__
#include <sys/system_properties.h>
#endif
#include <fcntl.h>
#include <sys/statvfs.h>
#include <unistd.h>

#include <algorithm>
#include <atomic>
#include <chrono>
#include <cmath>
#include <cstdarg>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <functional>
#include <map>
#include <memory>
#include <string>
#include <thread>
#include <utility>
#include <vector>

#include "absl/status/status.h"
#include "absl/status/statusor.h"
#include "ml_drift/cl/cl_command_queue.h"
#include "ml_drift/cl/cl_event.h"
#include "ml_drift/cl/environment.h"
#include "ml_drift/cl/inference_context.h"
#include "ml_drift/cl/opencl_wrapper.h"
#include "ml_drift/cl/tensor.h"
#include "ml_drift/common/data_type.h"
#include "ml_drift/common/gpu_info.h"
#include "ml_drift/common/gpu_model.h"
#include "ml_drift/common/gpu_model_builder.h"
#include "ml_drift/common/model_hints.h"
#include "ml_drift/common/operations.h"
#include "ml_drift/common/precision.h"
#include "ml_drift/common/shape.h"
#include "ml_drift/common/task/gpu_operation.h"
#include "ml_drift/common/task/quant_params_conversion.h"
#include "ml_drift/common/task/tensor_desc.h"
#include "ml_drift/common/task/weights_conversion.h"
#include "ml_drift/common/task/weights_layout.h"
#include "ml_drift/common/tensor.h"
#include "ml_drift/samples/check/weights_file.h"

namespace md = ml_drift;
using md::Axis;
using md::BHWC;
using md::DataType;
using md::GpuModelBuilder;
using md::OHWI;
using TH = GpuModelBuilder::TensorHandle;
using Clock = std::chrono::steady_clock;

namespace {

double g_max_seconds = 180;
const auto g_start = std::chrono::steady_clock::now();
long g_floor_mb = 900;

void Say(const char* f, ...) {
  va_list a;
  va_start(a, f);
  vprintf(f, a);
  va_end(a);
  printf("\n");
  fflush(stdout);
}
// Exit codes: 2 something could not be built, 3 memory, 4 time, 5 not run for lack of memory, 6 the GPU failed while working.
bool g_working = false;
[[noreturn]] void Stop(const char* what, const std::string& why) {
  Say("STOPPED %s: %s", what, why.c_str());
  _exit(g_working ? 6 : 2);
}
#define MUST(x)                                             \
  do {                                                      \
    absl::Status st_ = (x);                                 \
    if (!st_.ok()) Stop(#x, std::string(st_.message()));    \
  } while (0)
template <typename T>
T Get(absl::StatusOr<T> v, const char* what) {
  if (!v.ok()) Stop(what, std::string(v.status().message()));
  return *std::move(v);
}
double Ms(Clock::time_point a) { return std::chrono::duration<double, std::milli>(Clock::now() - a).count(); }
double LeftMs() { return g_max_seconds * 1000 - Ms(g_start); }

long ProcMb(const char* file, const char* key) {
  FILE* f = fopen(file, "r");
  if (!f) return -1;
  char line[256];
  long kb = -1;
  const size_t n = strlen(key);
  while (fgets(line, sizeof line, f))
    if (!strncmp(line, key, n)) {
      kb = atol(line + n);
      break;
    }
  fclose(f);
  return kb < 0 ? -1 : kb / 1024;
}

// Watches free memory and the clock on its own thread, and ends the program itself when either runs out.
std::atomic<long> g_min_free{1 << 30};
void Guard() {
  std::thread([] {
    for (int blind = 0;;) {
      const long mb = ProcMb("/proc/meminfo", "MemAvailable:");
      if (mb >= 0 && mb < g_min_free) g_min_free = mb;
      blind = mb < 0 ? blind + 1 : 0;
      if (blind > 20) {
        Say("STOPPED: the free memory cannot be read any more");
        _exit(3);
      }
      if (mb >= 0 && mb < g_floor_mb) {
        Say("STOPPED: only %ld MB of memory left", mb);
        _exit(3);
      }
      if (LeftMs() < 0) {
        Say("STOPPED: %.0f seconds are over", g_max_seconds);
        _exit(4);
      }
      std::this_thread::sleep_for(std::chrono::milliseconds(50));
    }
  }).detach();
}

struct Rng {
  uint64_t s;
  explicit Rng(uint64_t seed) : s(seed * 0x9E3779B97F4A7C15ull + 0x1234567) {}
  uint32_t Next() {
    s ^= s << 13;
    s ^= s >> 7;
    s ^= s << 17;
    return static_cast<uint32_t>(s >> 32);
  }
  float Unit() { return (Next() >> 8) * (2.0f / 16777216.0f) - 1.0f; }  // -1 to 1
};
uint64_t Hash(const std::string& s) {
  uint64_t h = 1469598103934665603ull;
  for (unsigned char c : s) h = (h ^ c) * 1099511628211ull;
  return h | 1;
}
std::vector<float> Noise(const std::string& name, size_t n, float amp) {
  Rng r(Hash(name));
  std::vector<float> v(n);
  for (float& x : v) x = r.Unit() * amp;
  return v;
}

// One layer's made-up weights: whole numbers with one scale per output channel. fp16 and fp32 use the same values.
struct RawWeights {
  OHWI shape;
  std::vector<int8_t> q;
  std::vector<float> scale;
};
RawWeights MakeRaw(const std::string& seed, int out, int in) {
  RawWeights w;
  w.shape = OHWI(out, 1, 1, in);
  w.q.resize(static_cast<size_t>(out) * in);
  Rng r(Hash(seed));
  size_t i = 0;
  for (; i + 4 <= w.q.size(); i += 4) {
    const uint32_t v = r.Next();
    for (int k = 0; k < 4; ++k) w.q[i + k] = std::max<int>(-127, static_cast<int8_t>(v >> (8 * k)));
  }
  w.scale.resize(out);
  const float base = 1.0f / (73.6f * std::sqrt(static_cast<float>(in)));
  for (float& s : w.scale) s = base * (1.0f + 0.5f * r.Unit());
  return w;
}

WeightsFile* g_file = nullptr;  // the real weights, or none
std::function<std::string(const std::string&)> g_name;  // what the model's file calls a layer of ours
std::vector<float> RealWeights(const std::string& name, const std::vector<long>& shape) {
  std::vector<float> v;
  const std::string bad = g_file->Read(g_name(name), shape, &v);
  if (!bad.empty()) Stop("weights", bad);
  return v;
}

std::vector<float> NormGamma(const std::string& name, int n) {
  if (g_file) return RealWeights(name, {n});
  std::vector<float> g = Noise(name, n, 0.3f);
  for (float& v : g) v += 1.0f;
  return g;
}

std::vector<float> ReadFloats(const std::string& path, size_t n) {
  FILE* f = fopen(path.c_str(), "rb");
  if (!f) Stop("input", "cannot open " + path);
  std::vector<float> v(n + 1);
  const size_t got = fread(v.data(), 4, n + 1, f);
  fclose(f);
  if (got != n) Stop("input", path + " has another size");
  v.resize(n);
  return v;
}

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

// Signal to noise of what the blocks ADDED, so an untouched input cannot pass.
double SnrDb(const Vec& want, const Vec& got, const Vec& in) {
  double s = 0, e = 0;
  for (size_t i = 0; i < want.size(); ++i) {
    const double w = want[i] - in[i], d = static_cast<double>(got[i]) - want[i];
    s += w * w;
    e += d * d;
  }
  return 10 * std::log10(s / std::max(e, 1e-30));
}

void Looks(const Vec& v) {
  size_t bad = 0, zero = 0;
  double s = 0;
  for (float x : v) {
    if (!std::isfinite(x)) {
      ++bad;
      continue;
    }
    zero += x == 0;
    s += static_cast<double>(x) * x;
  }
  Say("output: %zu values, %zu not finite, %zu zero, size %.3f: %s", v.size(), bad, zero, std::sqrt(s / v.size()),
      bad == 0 && zero < v.size() / 2 ? "ok" : "BAD");
}

std::string Prop(const char* k) {
#ifdef __ANDROID__
  char v[PROP_VALUE_MAX] = {0};
  __system_property_get(k, v);
  return v;
#else
  return std::string("no ") + k;
#endif
}

}  // namespace
