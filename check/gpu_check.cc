// Speed and correctness of one Anima-shaped transformer on the phone's GPU, through ML Drift's OpenCL backend.
// The weights are made up here, so this measures time and memory and never a picture.
//
//   gpu_check speed tokens=1024|4096 type=int8|fp16 [blocks=28] [sets=N] [passes=5] [piece=16] [prio=low] [i8conv=1] [profile=1]
//   gpu_check check tokens=256 type=int8|fp16|fp32|int8f32 [blocks=2]
//   gpu_check real model=<anima .safetensors> in=<folder> type=.. [gelu=tanh] [watch=1] [sum=0.0625] [save=<file>]
//     one whole step of the real model: <folder> holds latent, timestep, text and output of the ggml engine as .f32
//   gpu_check picture model=<neutral .safetensors> words=<prepared words> decoder=<taew2_1 .safetensors> png=<file> type=.. [parts=2 store=<file> kernels=<file>]
//     a whole picture with nothing of the ggml engine beside it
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
#include "ml_drift/samples/check/picture.h"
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

constexpr int kDim = 2048, kHeads = 16, kHead = 128, kText = 1024, kTextTokens = 512, kMlp = 8192, kLora = 256;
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
std::vector<float> RealWeights(const std::string& name, const std::vector<long>& shape) {
  std::vector<float> v;
  const std::string bad = g_file->Read(AnimaName(name), shape, &v);
  if (!bad.empty()) Stop("weights", bad);
  return v;
}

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
std::vector<float> NormGamma(const std::string& name) {
  if (g_file) return RealWeights(name, {kHead});
  std::vector<float> g = Noise(name, kHead, 0.3f);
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

// ---------------------------------------------------------------- the graph on the GPU

struct Options {
  std::string swap;  // with parts=: a file for the ready weights; every part keeps its kernels, all share one set of weight memory, and a step only copies
  bool store = false;  // store=: the same file, but it stays, and the next start reads it instead of the model's weights
  int parts = 1;  // the blocks are loaded in this many parts, one after the other in every step, for a phone without room for all of them
  int stop = 0;   // end after this many of the steps
  int steps = 0;  // a whole picture: this many steps, each one's start checked against the engine's
  int tokens = 1024, blocks = 28, sets = 0, passes = 5, piece = 0, top = 16, chunk = 0;
  double job_ms = 0;  // the longest layer job of an earlier run, stretched to the number of tokens of this one
  double att_ms = 0;  // milliseconds for a million attention scores, the slowest of an earlier run
  int att_heads = 0, att_q = 0;  // heads and query tokens of one attention job; 0 leaves it to the engine
  std::string type = "int8";
  bool head = true, low = true, i8conv = true, profile = true, check = false;
  bool real = false, tanh = false, watch = false;
  // 16 bit imitated on a GPU that has only 32: these kinds of values are rounded as a half number would be, "all" for every kind, "-kind" to leave one out.
  // in, time, mod, norm, qkv, att, mlp, gated, sum, last, scale; zero: scales under the smallest normal half become 0, as on a GPU without the tiny ones; zerobig: under 1e-4, worse than any GPU seen, so that the check of them can fail.
  std::string round;
  bool sum32 = false;  // 16-bit values whose products are added up in 32 bit
  bool lift = false;  // no row scale of the 8-bit weights under the smallest normal half
  bool Half(const std::string& kind) const {
    const std::string all = "," + round + ",";
    if (all.find(",-" + kind + ",") != std::string::npos) return false;
    return all.find("," + kind + ",") != std::string::npos || (kind != "zero" && kind != "zerobig" && all.find(",all,") != std::string::npos);
  }
  // The sum that runs through the blocks is carried at this size: at full size it reaches 257,000, and 16 bit ends at 65,504. The norm before each layer takes it out.
  float sum = 1.0f;
  std::string model, in, save;
  std::string kernels;  // a file that keeps the built GPU programs between starts
  std::string words, decoder, png;  // a picture on its own: the words as numbers with their noise, the small decoder, and where the picture goes
  bool Int8() const { return type.rfind("int8", 0) == 0; }           // int8f32: int8 weights with the rest in 32 bit
  bool F32() const { return type.size() > 2 && type.compare(type.size() - 2, 2, "32") == 0; }
};

// How many heads the engine itself puts in one job (BatchedMatMulSoftmaxBatchedMatMulSeparateKernels at the pinned commit).
int EngineHeads(const md::GpuInfo& g, int q, int k, int heads) {
  const long m = static_cast<long>(q) * k;
  int t = heads;
  if (g.IsMali()) t = m >= 4096L * 4096 ? 4 : m >= 4096L * 2048 ? 8 : heads;
  else if (!g.IsIntel()) t = m >= 4096L * 4096 ? 1 : m >= 4096L * 2048 ? 2 : m >= 2048L * 2048 ? 4 : m >= 2048L * 1024 ? 8 : heads;
  return t < heads && heads % t == 0 ? t : heads;
}
double MillionScores(const md::GpuInfo& g, const Options& o) {  // the biggest attention job of this run
  double most = 0;
  for (int k : {o.tokens, kTextTokens}) {
    const int q = o.att_q ? std::min(o.att_q, o.tokens) : o.tokens;
    most = std::max(most, 1e-6 * EngineHeads(g, q, k, o.att_heads ? o.att_heads : kHeads) * q * k);
  }
  return most;
}

static uint64_t Hash64(const void* p, size_t n) {
  const uint8_t* b = static_cast<const uint8_t*>(p);
  uint64_t h = 0x9E3779B97F4A7C15ull ^ n;
  for (; n >= 8; b += 8, n -= 8) {
    uint64_t v;
    memcpy(&v, b, 8);
    h = (h ^ v) * 0xFF51AFD7ED558CCDull;
    h ^= h >> 32;
  }
  for (; n; ++b, --n) h = (h ^ *b) * 1099511628211ull;
  return h;
}

// The weights of parts that are alike: one set of memory on the GPU, and the bytes of every part, in the GPU's own layout, in a file.
// Without a key the file is gone with the program. With a key it stays: kMagic, the bytes, a table of them, and the table's place at the end. It is written
// beside its name and gets the name when it is whole, so a program that was ended never leaves half a file under it. The key says for which model, GPU, driver
// and way of calculating the bytes are good; any other key, and the file is made anew.
constexpr char kMagic[] = "GPU rows 1\n\n\n\n\n";  // 15 letters and the zero
class Swap {
 public:
  Swap(md::cl::Environment* env, const std::string& path, int parts, const std::string& key, long long bytes) : env_(env), path_(path), key_(key), items_(parts) {
    if (!key_.empty() && Open()) return;
    struct statvfs v;
    const size_t cut = path.rfind('/');
    const double need = bytes * 1.01 + 3e8;
    if (statvfs(cut == std::string::npos ? "." : path.substr(0, cut).c_str(), &v) != 0) Stop("storage", "cannot tell how much is free");
    if (const double free = static_cast<double>(v.f_bavail) * v.f_frsize; free < need)
      Stop("storage", std::to_string(static_cast<long>(need / 1e6)) + " MB are needed, " + std::to_string(static_cast<long>(free / 1e6)) + " MB are free");
    made_ = key_.empty() ? path : path + ".part";
    fd_ = open(made_.c_str(), O_CREAT | O_TRUNC | O_RDWR, 0600);
    if (fd_ < 0) Stop("swap", "cannot write " + made_);
    if (key_.empty()) unlink(made_.c_str());  // gone with the program, however it ends
    else Write(kMagic, sizeof kMagic);
  }
  bool Ready() const { return ready_; }
  // While part `k` is loaded: its bytes go into the file and onto the GPU, into the memory the part before it used.
  // From a stored file `d` is only the shape, and the bytes follow with In().
  md::cl::Tensor* Keep(int k, const std::string& name, const md::TensorDescriptor& d) {
    auto& t = gpu_[name];
    const bool first = !t;
    if (first) {
      t = std::make_unique<md::cl::Tensor>();
      MUST(t->CreateFromDescriptor(d, env_->context()));
      size_ += d.GetMemorySizeInBytes();
    } else if (t->GetMemorySizeInBytes() != d.GetMemorySizeInBytes()) {
      Stop("swap", name + " has another size in another part");
    }
    Item i{t.get(), d, 0, 0, 0};
    i.d.SetData({});
    if (ready_) {
      auto it = table_.find(Name(k, name));
      if (it == table_.end() || it->second.bytes != d.GetMemorySizeInBytes()) Damaged("no right place for " + Name(k, name));
      i.at = it->second.at, i.bytes = it->second.bytes, i.hash = it->second.hash;
    } else {
      if (!first) MUST(t->UploadDescriptorData(d, env_->queue()));
      MUST(env_->queue()->WaitForCompletion());
      i.at = end_, i.bytes = d.GetData().size(), i.hash = Hash64(d.GetData().data(), i.bytes);
      Write(d.GetData().data(), i.bytes);
      table_[Name(k, name)] = {i.at, i.bytes, i.hash};
    }
    items_[k].push_back(std::move(i));
    return t.get();
  }
  // Every part has been loaded once: the file is whole and gets its name.
  void Finish() {
    if (key_.empty() || ready_ || done_) return;
    done_ = true;
    std::string t = std::to_string(key_.size()) + "\n" + key_ + "\n";
    for (const auto& e : table_) t += e.first + " " + std::to_string(e.second.at) + " " + std::to_string(e.second.bytes) + " " + std::to_string(e.second.hash) + "\n";
    const uint64_t tail[3] = {static_cast<uint64_t>(end_), t.size(), Hash64(t.data(), t.size())};
    Write(t.data(), t.size());
    Write(tail, sizeof tail);
    if (fsync(fd_) != 0 || rename(made_.c_str(), path_.c_str()) != 0) Stop("swap", "cannot finish " + path_);
    Say("store: written, %.0f MB, %zu pieces", end_ / 1048576.0, table_.size());
  }
  // Part `k` onto the GPU. The file is dropped from the memory's cache first, so that the time holds for a phone that had to give it up.
  void In(int k) {
    if (!ready_) fsync(fd_);
    posix_fadvise(fd_, 0, 0, POSIX_FADV_DONTNEED);
    double read = 0, up = 0, mb = 0;
    for (Item& i : items_[k]) {
      auto t0 = Clock::now();
      std::vector<uint8_t> b(i.bytes);
      if (!ReadAt(b.data(), b.size(), i.at)) Damaged("it is cut short");
      if (ready_ && !i.seen && Hash64(b.data(), b.size()) != i.hash) Damaged("its numbers have changed");
      i.seen = true;
      read += Ms(t0);
      t0 = Clock::now();
      mb += i.bytes / 1048576.0;
      md::TensorDescriptor d = i.d;
      d.SetData(std::move(b));
      MUST(i.t->UploadDescriptorData(d, env_->queue()));
      MUST(env_->queue()->WaitForCompletion());
      up += Ms(t0);
    }
    Say("swap: part %d, %.0f MB in %zu tensors: file %.0f ms, to the GPU %.0f ms", k, mb, items_[k].size(), read, up);
  }
  double Mb() const { return size_ / 1048576.0; }

 private:
  struct Place {
    off_t at;
    size_t bytes;
    uint64_t hash;
  };
  struct Item {
    md::cl::Tensor* t;
    md::TensorDescriptor d;
    off_t at;
    size_t bytes;
    uint64_t hash;
    bool seen = false;
  };
  static std::string Name(int k, const std::string& name) { return std::to_string(k) + "/" + name; }
  void Write(const void* p, size_t n) {
    for (size_t done = 0; done < n;) {
      const ssize_t k = pwrite(fd_, static_cast<const uint8_t*>(p) + done, n - done, end_ + done);
      if (k <= 0) Stop("swap", "cannot write " + made_);
      done += k;
    }
    end_ += n;
  }
  bool ReadAt(void* p, size_t n, off_t at) const {
    for (size_t done = 0; done < n;) {
      const ssize_t k = pread(fd_, static_cast<uint8_t*>(p) + done, n - done, at + done);
      if (k <= 0) return false;
      done += k;
    }
    return true;
  }
  // A stored file that went bad is taken away, and the next start makes it anew.
  [[noreturn]] void Damaged(const std::string& why) {
    if (!ready_) Stop("swap", path_ + ": " + why);
    unlink(path_.c_str());
    Say("STOPPED store: %s; it is removed, start again", why.c_str());
    _exit(7);
  }
  // The stored file, if it is there and made for this key. One of ours that does not fit is removed; a file that is not ours is never touched.
  bool Open() {
    fd_ = open(path_.c_str(), O_RDONLY);
    if (fd_ < 0) return false;
    const off_t size = lseek(fd_, 0, SEEK_END);
    char m[sizeof kMagic];
    if (!ReadAt(m, sizeof m, 0) || memcmp(m, kMagic, sizeof m) != 0) Stop("store", path_ + " is there and is not a file of this program");
    uint64_t tail[3];
    std::string t, why = "it is not whole";
    if (size > static_cast<off_t>(sizeof m + sizeof tail) && ReadAt(tail, sizeof tail, size - sizeof tail) && tail[1] < 1u << 24 &&
        tail[0] + tail[1] + sizeof tail == static_cast<uint64_t>(size)) {
      t.resize(tail[1]);
      if (ReadAt(&t[0], t.size(), tail[0]) && Hash64(t.data(), t.size()) == tail[2]) {
        const size_t line = t.find('\n') + 1, n = strtoull(t.c_str(), nullptr, 10);
        why = "it was made for something else";
        if (t.compare(line, n, key_) == 0 && n == key_.size()) {
          for (size_t at = line + n + 1; at < t.size();) {
            const size_t a = t.find(' ', at), e = t.find('\n', at);
            char* p = &t[a];
            const unsigned long long where = strtoull(p, &p, 10), bytes = strtoull(p, &p, 10), hash = strtoull(p, &p, 10);
            table_[t.substr(at, a - at)] = {static_cast<off_t>(where), static_cast<size_t>(bytes), hash};
            at = e + 1;
          }
          end_ = tail[0];
          ready_ = true;
          Say("store: used, %.0f MB, %zu pieces", end_ / 1048576.0, table_.size());
          return true;
        }
      }
    }
    Say("store: made anew, %s", why.c_str());
    close(fd_);
    unlink(path_.c_str());
    return false;
  }
  md::cl::Environment* env_;
  std::string path_, key_, made_;
  std::vector<std::vector<Item>> items_;
  std::map<std::string, std::unique_ptr<md::cl::Tensor>> gpu_;
  std::map<std::string, Place> table_;
  int fd_ = -1;
  bool ready_ = false, done_ = false;
  off_t end_ = 0;
  size_t size_ = 0;
};

// The programs the driver built for this GPU, kept between starts: kKernels, then the length and hash of the rest, the key, and ML Drift's own list of them.
// ML Drift looks a program up by its text and options, so a changed text never finds an old program. The key is for the GPU and its driver. A file of ours that
// does not fit, is damaged or is refused by the driver is removed and everything is built as without it; a file that is not ours is never touched.
// While the stored programs are first used a mark lies beside the file. If it is still there at the next start, that one did not survive them, and they go.
constexpr char kKernels[] = "GPU kernels 1\n\n";  // 15 letters and the zero
class Kernels {
 public:
  Kernels(md::cl::Environment* env, const std::string& path, const std::string& key) : env_(env), path_(path), key_(std::to_string(key.size()) + "\n" + key + "\n") {
    std::vector<uint8_t> all;
    if (FILE* f = fopen(path.c_str(), "rb")) {
      uint8_t b[65536];
      for (size_t n; (n = fread(b, 1, sizeof b, f)) > 0;) all.insert(all.end(), b, b + n);
      fclose(f);
      if (all.size() < sizeof kKernels || memcmp(all.data(), kKernels, sizeof kKernels) != 0) Stop("kernels", path + " is there and is not a file of this program");
    } else {
      unlink(Mark().c_str());
      return;
    }
    const std::string why = Take(all);
    if (why.empty()) return;
    *env_->program_cache() = md::cl::ProgramCache();
    had_ = 0;
    unlink(path_.c_str());
    unlink(Mark().c_str());
    Say("kernels: built anew, %s", why.c_str());
  }
  // The first answer is there: the stored programs are good, and new ones are written down. Nothing here can stop a run.
  void Finish() {
    unlink(Mark().c_str());
    const size_t now = env_->program_cache()->GetProgramCount();
    Say("kernels: %zu from the file, %zu built", had_, now - had_);
    if (now == had_) return;
    const auto t0 = Clock::now();
    std::vector<uint8_t> list;
    if (!env_->program_cache()->GetSerializedCache(*env_->GetDevicePtr(), &list).ok()) {
      Say("kernels: the driver does not hand them out, nothing is kept");
      return;
    }
    const double out = Ms(t0) / 1000;
    list.insert(list.begin(), key_.begin(), key_.end());
    const uint64_t head[2] = {list.size(), Hash64(list.data(), list.size())};
    const std::string part = path_ + ".part";
    FILE* f = fopen(part.c_str(), "wb");
    bool ok = f && fwrite(kKernels, 1, sizeof kKernels, f) == sizeof kKernels && fwrite(head, 1, sizeof head, f) == sizeof head && fwrite(list.data(), 1, list.size(), f) == list.size() &&
              fflush(f) == 0 && fsync(fileno(f)) == 0;
    if (f) ok = fclose(f) == 0 && ok;
    if (ok && rename(part.c_str(), path_.c_str()) == 0) {
      Say("kernels: written, %.1f MB; %.1f s, %.1f of them until the driver had handed them out", list.size() / 1e6, Ms(t0) / 1000, out);
    } else {
      unlink(part.c_str());
      Say("kernels: cannot write %s, nothing is kept", path_.c_str());
    }
  }

 private:
  std::string Mark() const { return path_ + ".trying"; }
  std::string Take(const std::vector<uint8_t>& all) {
    if (access(Mark().c_str(), F_OK) == 0) return "the last start did not get through with them";
    const size_t from = sizeof kKernels + 16;
    uint64_t head[2];
    if (all.size() < from) return "the file is not whole";
    memcpy(head, &all[sizeof kKernels], sizeof head);
    if (head[0] != all.size() - from || Hash64(&all[from], head[0]) != head[1]) return "the file is not whole";
    if (head[0] <= key_.size() || memcmp(&all[from], key_.data(), key_.size()) != 0) return "they were made for another GPU or driver";
    const int mark = open(Mark().c_str(), O_CREAT | O_WRONLY, 0600);
    if (mark < 0) return "no mark can be written beside them";
    close(mark);
    const std::vector<uint8_t> list(all.begin() + from + key_.size(), all.end());
    if (!env_->program_cache()->AddSerializedCache(env_->context(), *env_->GetDevicePtr(), list).ok()) return "the driver does not take them";
    had_ = env_->program_cache()->GetProgramCount();
    return "";
  }
  md::cl::Environment* env_;
  std::string path_, key_;
  size_t had_ = 0;
};

class Gpu {
 public:
  Gpu(md::cl::Environment* env, const Options& o, Swap* swap = nullptr, int part = 0) : swap_(swap), part_(part), env_(env), o_(o), info_(env->GetDevicePtr()->GetInfo()) {
    create_.precision = o.F32() ? md::CalculationsPrecision::kF32 : o.sum32 ? md::CalculationsPrecision::kF32F16 : md::CalculationsPrecision::kF16;
    create_.storage_type = md::cl::GetFastestStorageType(info_);
    create_.hints.Add(md::ModelHints::kFastTuning);
    if (!o.i8conv) create_.hints.Add(md::ModelHints::kDisallow8bitConvs);
    type_ = o.F32() ? DataType::kFloat32 : DataType::kFloat16;
    b_ = GpuModelBuilder(info_, create_.hints, create_.precision, create_.storage_type);
  }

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
    out_ = x;
    std::vector<md::ValueId> outs = {out_.id};
    for (const auto& w : watched_) outs.push_back(w.second.id);
    host_.clear();
    const double weights_ms = Ms(t0);
    t0 = Clock::now();
    md::GpuModel model;
    MUST(b_.GetGpuModel(ids, outs, &model));
    std::string route;
    for (const auto& node : model.nodes) {
      names_.push_back(node.name);
      if (route.empty() && node.name.find("mat_mul") != std::string::npos) route = node.name;
    }
    if (!o_.round.empty()) Say("rounded as 16 bit: %s, at %d places", o_.round.c_str(), rounded_);
    Say("attention by %s", route.empty() ? "one fused kernel" : ("separate kernels, " + route).c_str());
    MUST(ctx_.InitFromGpuModel(create_, &model, env_));
    MUST(env_->queue()->WaitForCompletion());
    Say("load: %.1f s (weights %.1f, kernels %.1f), %zu GPU jobs", (weights_ms + Ms(t0)) / 1000, weights_ms / 1000, Ms(t0) / 1000,
        names_.size());
    Say("memory on the GPU: weights and inputs %.0f MB, between layers %.0f MB, constants %.0f MB", external_ / 1048576.0,
        ctx_.GetSizeOfMemoryAllocatedForIntermediateTensors() / 1048576.0, ctx_.GetConstantTensorsSize() / 1048576.0);
  }

  // What a row's scale becomes on this GPU: one 8-bit layer in the model's own shape, every weight 127 and every input 1, so that a row gives
  // 2048 x 127 x its scale; and the scales alone, multiplied by 4096. The scales run from 5e-6 to 2e-4 around 6.1e-5, the smallest normal half.
  static float ProofScale(int row) { return static_cast<float>(5e-6 * std::pow(40.0, row / (kDim - 1.0))); }
  void Proof(int tokens) {
    std::vector<float> scales(kDim);
    for (int i = 0; i < kDim; ++i) scales[i] = ProofScale(i);
    TH x = Input(BHWC(1, 1, tokens, kDim), Vec1(static_cast<size_t>(tokens) * kDim)), y = Input(BHWC(1, 1, 1, kDim), scales);
    TH row = LinearOne("proof", x, kDim), alone = b_.Multiplication(y, 4096.0f);
    md::GpuModel model;
    MUST(b_.GetGpuModel(std::vector<md::ValueId>{x.id, y.id}, std::vector<md::ValueId>{row.id, alone.id}, &model));
    for (const auto& node : model.nodes) Say("  job: %s", node.name.c_str());
    MUST(ctx_.InitFromGpuModel(create_, &model, env_));
    MUST(ctx_.AddToQueue(env_->queue()));
    MUST(env_->queue()->WaitForCompletion());
    const std::vector<float> a = Value(row), c = Value(alone);
    int gone_a = 0, gone_c = 0, lost = 0;
    float top_a = 0, top_c = 0, off = 0;
    for (int i = 0; i < kDim; ++i) {
      if (a[i] == 0) ++gone_a, top_a = scales[i];
      else off = std::max(off, std::fabs(a[i] / (kDim * 127 * scales[i]) - 1));
      if (scales[i] >= kLeastScale && std::fabs(a[i] / (kDim * 127 * scales[i]) - 1) > 0.02f) ++lost;
      if (c[i] == 0) ++gone_c, top_c = scales[i];
      const bool near = std::fabs(scales[i] - 6.1035e-5f) < 1.5e-7f;
      if (near || i % 200 == 0) Say("  scale %.3e: the layer's row gives %.3f of what it should, the scale alone %.3f", scales[i], a[i] / (kDim * 127 * scales[i]), c[i] / (4096 * scales[i]));
    }
    Say("rows that are 0: %d of %d, the largest scale among them %.4e; the others at most %.2f %% off", gone_a, kDim, top_a, 100 * off);
    Say("scales alone that are 0: %d, the largest %.4e", gone_c, top_c);
    // The model's rows never go under kLeastScale (lift=1), so only what is lost from there on spoils a picture.
    Say("the small numbers over %d tokens are %s: %d rows of a size the model uses came out wrong", tokens, lost ? "WRONG" : "RIGHT", lost);
  }
  static std::vector<float> Vec1(size_t n) { return std::vector<float>(n, 1.0f); }

  void Finished(const md::cl::CLEvent& e) {  // Wait() alone keeps an error to itself
    e.Wait();
    const cl_int state = Get(e.GetState(), "the state of a GPU job");
    if (state < 0) Stop("a GPU job", "OpenCL error " + std::to_string(state));
  }

  // One pass, in pieces with two of them in flight, so that the screen gets its turn in between. piece=N hands over N jobs at a
  // time; piece=0 finds the number itself, for about 30 ms a piece; piece=-1 hands the whole pass to the driver at once.
  double Pass() {
    const auto t0 = Clock::now();
    md::cl::CLCommandQueue* q = env_->queue();
    if (o_.piece < 0) {
      MUST(ctx_.AddToQueue(q));
      MUST(q->WaitForCompletion());
      return Ms(t0);
    }
    md::cl::CLEvent before;
    auto last = Clock::now();
    for (int at = 0; at != -1;) {
      md::cl::CLEvent e;
      at = Get(ctx_.AddToQueue(q, at, o_.piece ? o_.piece : jobs_, &e), "AddToQueue");
      if (const cl_int f = md::cl::clFlush(q->queue()); f != CL_SUCCESS) Stop("clFlush", "OpenCL error " + std::to_string(f));
      if (before.is_valid()) {
        Finished(before);
        const double ms = Ms(last);
        last = Clock::now();
        if (ms > 40) jobs_ = std::max(1, static_cast<int>(jobs_ * 30 / ms));
        else if (ms < 15) jobs_ = std::min(o_.tokens > 1024 ? 12 : 24, jobs_ + 2);  // the next jobs may be heavier than these
      }
      before = std::move(e);
    }
    MUST(q->WaitForCompletion());
    return Ms(t0);
  }

  // Every job alone with its own clock: which kinds cost the time, and the longest one, which is what a screen would feel.
  void Profile() {
    md::cl::ProfilingCommandQueue* q = env_->profiling_queue();
    std::map<std::string, std::pair<double, int>> kinds;
    std::string longest;
    double most = 0, sum = 0, layer = 0, attention = 0;
    for (int at = 0, i = 0; at != -1; ++i) {
      md::cl::CLEvent e;
      at = Get(ctx_.AddToQueue(q, at, 1, &e), "AddToQueue");
      Finished(e);
      const double ms = e.GetEventTimeMs();
      const std::string name = i < static_cast<int>(names_.size()) ? names_[i] : "?";
      auto& k = kinds[name.substr(0, 90)];
      k.first += ms;
      ++k.second;
      sum += ms;
      if (ms > most) most = ms, longest = name;
      double& part = name.find("mat_mul") != std::string::npos || name.find("softmax") != std::string::npos ? attention : layer;
      part = std::max(part, ms);
    }
    Say("longest single GPU job: %.1f ms (%s)", most, longest.c_str());
    Say("longest layer job: %.1f ms, attention: %.2f ms for a million scores", layer, attention / MillionScores(info_, o_));
    std::vector<std::pair<double, std::string>> v;
    for (auto& k : kinds) v.push_back({k.second.first, std::to_string(k.second.second) + " x " + k.first});
    std::sort(v.rbegin(), v.rend());
    Say("jobs alone add up to %.0f ms:", sum);
    for (size_t i = 0; i < v.size() && i < static_cast<size_t>(o_.top); ++i) Say("  %7.1f ms %4.1f%%  %s", v[i].first, 100 * v[i].first / sum, v[i].second.c_str());
  }

  std::vector<float> Output() { return Value(out_); }
  void Next(const std::vector<float>& x, const std::vector<float>& t) {
    Refill(0, x_in_, x);
    Refill(2, t_in_, t);
  }
  // The largest number each kind of layer gives: 16-bit numbers end at 65504.
  void Ranges() {
    std::map<std::string, std::pair<float, std::string>> most;
    std::map<std::string, int> seen;
    for (const auto& w : watched_) {
      float m = 0;
      for (float v : Value(w.second)) m = std::isfinite(v) ? std::max(m, std::fabs(v)) : INFINITY;
      const std::string where = std::to_string(seen[w.first]++);
      if (m >= most[w.first].first) most[w.first] = {m, where};
    }
    for (const auto& m : most) Say("largest number %s: %.1f (number %s of %d)", m.first.c_str(), m.second.first, m.second.second.c_str(), seen[m.first]);
  }

 private:
  Swap* swap_;
  int part_;
  std::vector<float> Value(const TH& h) {
    md::TensorFloat32 r;
    MUST(ctx_.GetOutputTensor(h.id, env_->queue(), &r));
    return std::move(r.data);
  }
  // The nearest half number, still kept in 32 bit: 11 bits, ties to even, the tiny ones in steps of 2^-24.
  TH R(const std::string& kind, const TH& x) {
    if (!o_.Half(kind)) return x;
    md::OperationDef def;
    def.src_tensors.push_back(x.tensor_desc);
    TH y = b_.AddTensor(x.tensor_desc.GetBHWCShape(), x.tensor_desc.GetDataType());
    def.dst_tensors.push_back(y.tensor_desc);
    md::ElementwiseDescriptor e;
    e.code = R"(  {
    uint4 u = as_uint4(in_value);
    uint4 n = (u + (uint4)(0x0FFFu) + ((u >> 13) & (uint4)(1u))) & (uint4)(0xFFFFE000u);
    float4 tiny = rint(in_value * 16777216.0f) * 5.9604644775390625e-8f;
    out_value = select(as_float4(n), tiny, isless(fabs(in_value), (float4)(6.103515625e-5f)));
  }
)";
    b_.AddGpuOperation(std::vector<TH>{x}, y, std::make_unique<md::GPUOperation>(md::CreateGpuOperation(def, std::move(e))), "round to half");
    ++rounded_;
    return y;
  }
  TH Watch(const std::string& kind, const TH& x) {
    if (o_.watch) watched_.push_back({kind, x});
    return x;
  }
  TH Gelu(const TH& x) { return o_.tanh ? b_.MakeGeluTanh(x) : b_.MakeGelu(x); }
  // The model's rounding covers the blocks; the few layers around them stay whole.
  bool Rounded(const std::string& name) const { return o_.Int8() && (!o_.real || name.rfind("set", 0) == 0); }
  TH Input(const BHWC& s, const std::vector<float>& v) {
    TH h = b_.AddTensor(s, type_);
    md::TensorFloat32 t;
    t.shape = s;
    t.data = v;
    md::TensorDescriptor d = h.tensor_desc;
    d.UploadData(t);
    Attach(h, d);
    return h;
  }
  void Attach(const TH& h, const md::TensorDescriptor& d) {
    tensors_.push_back(std::make_unique<md::cl::Tensor>());
    MUST(tensors_.back()->CreateFromDescriptor(d, env_->context()));
    MUST(env_->queue()->WaitForCompletion());
    external_ += d.GetMemorySizeInBytes();
    create_.external_immutable_tensors[h.id] = tensors_.back().get();
  }
  // New numbers in an input that is already bound: the next step's latent and time.
  void Refill(size_t input, const TH& h, const std::vector<float>& v) {
    md::TensorFloat32 t;
    t.shape = h.tensor_desc.GetBHWCShape();
    t.data = v;
    md::TensorDescriptor d = h.tensor_desc;
    d.UploadData(t);
    MUST(tensors_[input]->UploadDescriptorData(d, env_->queue()));
    MUST(env_->queue()->WaitForCompletion());
  }
  TH External(const md::TensorDescriptor& d, const std::string& name = "") {
    TH h = b_.AddTensor(d);
    if (swap_ && !name.empty()) {  // "set17.self.q/w" is block 3 of a part that begins at 14
      const size_t dot = name.find('.');
      create_.external_immutable_tensors[h.id] = swap_->Keep(part_, std::to_string(atoi(name.c_str() + 3) - from_) + name.substr(dot), d);
      return h;
    }
    Attach(h, d);
    return h;
  }

  static float HalfOf(float x) {
    int e;
    const float m = std::frexp(x, &e);
    return std::ldexp(std::nearbyint(m * 2048.0f), e - 11);
  }
  struct Host {
    md::WeightsDescription desc;
    md::TensorDescriptor w, scale, sum;
  };
  // In a speed run every set gets memory of its own on the GPU but the same numbers, so they are made only once.
  // In a check run every layer has its own numbers.
  const Host& HostWeights(const std::string& name, int out, int in) {
    const bool own = o_.check || o_.real;
    if (swap_ && swap_->Ready() && Rounded(name)) return Shape(out, in);
    const std::string key = own ? name : std::to_string(out) + "x" + std::to_string(in);
    auto it = host_.find(key);
    if (it != host_.end()) return it->second;
    if (own) host_.clear();
    RawWeights raw;
    std::vector<float> whole;
    if (o_.real) {
      raw.shape = OHWI(out, 1, 1, in);
      if (Rounded(name) && g_file->InRows(AnimaName(name))) {
        const std::string bad = g_file->Rows(AnimaName(name), {out, in}, &raw.q, &raw.scale);
        if (!bad.empty()) Stop("weights", bad);
      } else {
        whole = RealWeights(name, {out, in});
        if (Rounded(name)) RoundRows(whole, out, &raw.q, &raw.scale, o_.lift ? kLeastScale : 0.0f);
      }
    } else {
      raw = MakeRaw(key, out, in);
      if (name == "proof") {
        std::fill(raw.q.begin(), raw.q.end(), 127);
        for (int i = 0; i < out; ++i) raw.scale[i] = ProofScale(i);
      }
    }
    return host_[key] = Lay(name, out, in, std::move(raw), std::move(whole));
  }
  // The same descriptions without any numbers, for weights that come from the stored file: made once a shape, from zeros.
  const Host& Shape(int out, int in) {
    const std::string key = std::to_string(out) + "x" + std::to_string(in);
    auto it = shapes_.find(key);
    if (it != shapes_.end()) return it->second;
    RawWeights raw;
    raw.shape = OHWI(out, 1, 1, in);
    raw.q.assign(static_cast<size_t>(out) * in, 0);
    raw.scale.assign(out, 1.0f);
    Host h = Lay("set0.", out, in, std::move(raw), {});
    for (md::TensorDescriptor* d : {&h.w, &h.scale, &h.sum}) d->SetData({});
    return shapes_[key] = std::move(h);
  }
  // Weights in the order this GPU wants.
  Host Lay(const std::string& name, int out, int in, RawWeights raw, std::vector<float> whole) {
    Host h;
    if (Rounded(name)) {
      md::Tensor<OHWI, DataType::kInt8> w;
      w.shape = raw.shape;
      w.data = std::move(raw.q);
      h.desc = b_.GetFullyConnectedInt8WeightsDesc(raw.shape);
      h.w = md::GetTensorDescriptorForWeightsLayout(w, h.desc);
      h.sum = md::CreateConstantLinearTensorDescriptor(info_, md::GetWeightsAccumulatedInputChannels(w));
      md::Tensor<OHWI, DataType::kFloat32> s;
      s.shape = OHWI(out, 1, 1, 1);
      s.data = raw.scale;
      for (float& x : s.data) {
        if ((o_.Half("zero") && std::fabs(x) < 6.103515625e-5f) || (o_.Half("zerobig") && std::fabs(x) < 1e-4f)) x = 0;
        if (o_.Half("scale")) x = std::fabs(x) < 6.103515625e-5f ? std::nearbyint(x * 16777216.0f) / 16777216.0f : static_cast<float>(HalfOf(x));
      }
      h.scale = md::ScaleOrZeroPointToTensorDesc(info_, s, type_);
    } else {
      md::Tensor<OHWI, DataType::kFloat32> w;
      w.shape = raw.shape;
      w.data = std::move(whole);
      w.data.resize(static_cast<size_t>(out) * in);
      for (int o = 0; !o_.real && o < out; ++o)
        for (int i = 0; i < in; ++i) w.data[static_cast<size_t>(o) * in + i] = raw.q[static_cast<size_t>(o) * in + i] * raw.scale[o];
      h.desc = b_.GetFullyConnectedWeightsDesc(type_, raw.shape);
      auto d = md::GetTensorDescriptorsForWeightsLayout(w, h.desc);
      if (d.size() != 1) Stop("weights", "the layout needs more than one tensor");
      h.w = std::move(d[0]);
    }
    return h;
  }
  // A layer over many tokens in one job can hold the GPU longer than a frame, so it is cut into runs of `chunk` tokens.
  TH Linear(const std::string& name, const TH& x, int out) {
    const int n = x.tensor_desc.GetBHWCShape().w;
    if (o_.chunk <= 0 || n <= o_.chunk) return LinearOne(name, x, out);
    std::vector<int> sizes;
    for (int left = n; left > 0; left -= o_.chunk) sizes.push_back(std::min(left, o_.chunk));
    std::vector<TH> parts = b_.Split(x, Axis::kWidth, sizes);
    for (TH& p : parts) p = LinearOne(name, p, out);
    return b_.Concat(parts, Axis::kWidth);
  }
  TH LinearOne(const std::string& name, const TH& x, int out) {
    const int in = x.tensor_desc.GetBHWCShape().c;
    auto it = weights_.find(name);
    if (it == weights_.end()) {
      const Host& h = HostWeights(name, out, in);
      const OHWI shape(out, 1, 1, in);
      GpuModelBuilder::Weights w;
      if (Rounded(name)) {
        TH data = External(h.w, name + "/w"), scale = External(h.scale, name + "/scale"), sum = External(h.sum, name + "/sum");
        w = md::CreateExternalWeights(data, h.desc, shape, OHWI(out, 1, 1, 1), &scale, nullptr, &sum);
      } else {
        w = md::CreateExternalWeights(External(h.w), h.desc, shape);
      }
      it = weights_.emplace(name, w).first;
    }
    if (Rounded(name)) return b_.FullyConnectedInt8ExternalWeights(x, it->second, nullptr);
    return Get(b_.FullyConnectedExternalWeights(x, it->second), "FullyConnectedExternalWeights");
  }

  TH AdaNorm(const std::string& p, const TH& x, const TH& act, const TH& temb, TH* gate) {
    TH m = R("mod", b_.Add(R("mod", Linear(p + ".2", R("mod", Linear(p + ".1", act, kLora)), 3 * kDim)), temb));
    std::vector<TH> v = b_.Split(m, Axis::kChannels, std::vector<int>{kDim, kDim, kDim});  // shift, scale, gate
    *gate = Watch("gate", o_.sum == 1.0f ? v[2] : R("mod", b_.Multiplication(v[2], o_.sum)));
    return R("norm", b_.Add(R("norm", b_.Multiplication(R("norm", PlainNorm(x)), R("mod", b_.Add(v[1], 1.0f)))), v[0]));
  }
  TH PlainNorm(const TH& x) {
    md::Tensor<md::Linear, DataType::kFloat32> one, zero;
    one.shape = zero.shape = md::Linear(kDim);
    one.data.assign(kDim, 1.0f);
    zero.data.assign(kDim, 0.0f);
    return b_.LayerNormalization(x, one, zero, 1e-6f * o_.sum * o_.sum);
  }
  TH Heads(const TH& x) {  // (1, 1, tokens, 2048) to (1, 16, tokens, 128)
    const int n = x.tensor_desc.GetBHWCShape().w;
    return b_.Transpose(b_.Reshape(x, BHWC(1, n, kHeads, kHead)), BHWC(0, 2, 1, 3));
  }
  TH QkNorm(const std::string& name, const TH& x) {
    md::Tensor<md::Linear, DataType::kFloat32> g;
    g.shape = md::Linear(kHead);
    g.data = NormGamma(o_.check || o_.real ? name : "gamma");
    return b_.RMSNormalization(x, 1e-6f, &g);
  }
  TH Rotate(const TH& x) {
    std::vector<TH> h = b_.Split(x, Axis::kChannels, std::vector<int>{kHead / 2, kHead / 2});
    TH a = b_.Elementwise(b_.Multiplication(h[0], cos_), b_.Multiplication(h[1], sin_), md::OperationType::kSub);
    TH c = b_.Add(b_.Multiplication(h[1], cos_), b_.Multiplication(h[0], sin_));
    return b_.Concat(a, c, Axis::kChannels);
  }
  // An attention job grows with the square of the tokens, so on a slow GPU it is cut by heads and by runs of query tokens.
  TH Scores(const TH& q, const TH& k, const TH& v) {
    const int n = q.tensor_desc.GetBHWCShape().w;
    const int heads = o_.att_heads ? o_.att_heads : kHeads, run = o_.att_q ? std::min(o_.att_q, n) : n;
    std::vector<int> hs(kHeads / heads, heads), runs;
    for (int left = n; left > 0; left -= run) runs.push_back(std::min(left, run));
    auto cut = [&](const TH& x, Axis axis, const std::vector<int>& sizes) {
      return sizes.size() == 1 ? std::vector<TH>{x} : b_.Split(x, axis, sizes);
    };
    const std::vector<TH> qh = cut(q, Axis::kHeight, hs), kh = cut(k, Axis::kHeight, hs), vh = cut(v, Axis::kHeight, hs);
    std::vector<TH> all;
    for (size_t h = 0; h < hs.size(); ++h) {
      std::vector<TH> row = cut(qh[h], Axis::kWidth, runs);
      for (TH& x : row) x = Get(b_.BatchedMatMulSoftmaxBatchedMatMul(x, kh[h], vh[h]), "attention");
      all.push_back(row.size() == 1 ? row[0] : b_.Concat(row, Axis::kWidth));
    }
    return all.size() == 1 ? all[0] : b_.Concat(all, Axis::kHeight);
  }
  TH Attention(const std::string& p, const TH& x, const TH& context, bool rope) {
    TH q = R("qkv", QkNorm(p + ".qn", Heads(Watch("query", R("qkv", Linear(p + ".q", x, kDim))))));
    TH k = R("qkv", QkNorm(p + ".kn", Heads(Watch("key", R("qkv", Linear(p + ".k", context, kDim))))));
    TH v = Heads(Watch("value", R("qkv", Linear(p + ".v", context, kDim))));
    if (rope) q = R("qkv", Rotate(q)), k = R("qkv", Rotate(k));
    q = R("qkv", b_.Multiplication(q, 1.0f / std::sqrt(static_cast<float>(kHead))));
    TH a = R("att", Scores(q, b_.Transpose(k, BHWC(0, 1, 3, 2)), v));
    a = b_.Reshape(b_.Transpose(a, BHWC(0, 2, 1, 3)), BHWC(1, 1, x.tensor_desc.GetBHWCShape().w, kDim));
    return Watch("attention out", R("att", Linear(p + ".o", a, kDim)));
  }

  md::cl::Environment* env_;
  Options o_;
  md::GpuInfo info_;
  md::CreateGpuModelInfo create_;
  DataType type_;
  GpuModelBuilder b_;
  int from_ = 0;
  std::vector<std::unique_ptr<md::cl::Tensor>> tensors_;  // must outlive the context below
  md::cl::InferenceContext ctx_;
  std::map<std::string, Host> host_, shapes_;
  std::map<std::string, GpuModelBuilder::Weights> weights_;
  std::vector<std::string> names_;
  uint64_t external_ = 0;
  int jobs_ = 4;
  TH cos_, sin_, out_, x_in_, t_in_;
  std::vector<std::pair<std::string, TH>> watched_;
  int rounded_ = 0;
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
  const Vec g = NormGamma(name);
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

int main(int argc, char** argv) {
  // Started from adb, a program inherits a shield against Android's memory killer, and the phone would go down in its place.
  if (FILE* f = fopen("/proc/self/oom_score_adj", "w")) {
    fputs("1000", f);
    fclose(f);
  }
  Options o;
  if (argc < 2) {
    Say("gpu_check speed|check|scales [tokens=] [type=int8|fp16|fp32|int8f32] [blocks=] [sets=] [passes=] [piece=] [prio=low|normal] [i8conv=] [profile=]");
    return 1;
  }
  o.check = std::string(argv[1]) == "check";
  const bool proof = std::string(argv[1]) == "scales";
  const bool alone = std::string(argv[1]) == "picture";
  o.real = alone || std::string(argv[1]) == "real";
  if (alone) o.steps = 10, o.tanh = o.lift = true, o.sum = 0.0625f;
  if (o.real) o.passes = 0, o.profile = false;
  if (o.check) o.tokens = 256, o.blocks = 2, o.passes = 1, o.profile = false;
  for (int i = 2; i < argc; ++i) {
    const std::string a = argv[i];
    const size_t eq = a.find('=');
    const std::string k = a.substr(0, eq), v = eq == std::string::npos ? "" : a.substr(eq + 1);
    if (k == "tokens") o.tokens = atoi(v.c_str());
    else if (k == "type" && (v == "int8" || v == "fp16" || v == "fp32" || v == "int8f32")) o.type = v;
    else if (k == "blocks") o.blocks = atoi(v.c_str());
    else if (k == "model") o.model = v;
    else if (k == "in") o.in = v;
    else if (k == "save") o.save = v;
    else if (k == "words") o.words = v;
    else if (k == "kernels") o.kernels = v;
    else if (k == "decoder") o.decoder = v;
    else if (k == "png") o.png = v;
    else if (k == "gelu") o.tanh = v == "tanh";
    else if (k == "steps") o.steps = atoi(v.c_str());
    else if (k == "sum") o.sum = atof(v.c_str());
    else if (k == "watch") o.watch = v != "0";
    else if (k == "top") o.top = atoi(v.c_str());
    else if (k == "head") o.head = v != "0";
    else if (k == "chunk") o.chunk = atoi(v.c_str());
    else if (k == "job") o.job_ms = atof(v.c_str());
    else if (k == "att") o.att_ms = atof(v.c_str());
    else if (k == "seconds") g_max_seconds = atof(v.c_str());
    else if (k == "sets") o.sets = atoi(v.c_str());
    else if (k == "round") o.round = v;
    else if (k == "sum32") o.sum32 = v != "0";
    else if (k == "lift") o.lift = v != "0";
    else if (k == "parts") o.parts = atoi(v.c_str());
    else if (k == "swap") o.swap = v;
    else if (k == "store") o.swap = v, o.store = true;
    else if (k == "stop") o.stop = atoi(v.c_str());
    else if (k == "floor") g_floor_mb = std::max(900L, atol(v.c_str()));
    else if (k == "passes") o.passes = atoi(v.c_str());
    else if (k == "piece") o.piece = atoi(v.c_str());
    else if (k == "prio") o.low = v != "normal";
    else if (k == "i8conv") o.i8conv = v != "0";
    else if (k == "profile") o.profile = v != "0";
    else {
      Say("unknown argument %s", a.c_str());
      return 1;
    }
  }
  if (alone != !o.words.empty() || alone != !o.png.empty() || alone != !o.decoder.empty() || (alone && o.steps < 2)) {
    Say("picture needs words=, decoder= and png=, and nothing else takes them");
    return 1;
  }
  const int side = static_cast<int>(std::lround(std::sqrt(static_cast<double>(o.tokens))));
  if (o.tokens < 16 || side * side != o.tokens || o.blocks < 1) {
    Say("tokens must be a square number, blocks at least 1");
    return 1;
  }
  // Weights are twice the size in 16 bit: 6 separate sets shared by the 28 blocks keep the peak under 3 GB. With less memory
  // free, sets are shared in int8 too. That changes the memory and hardly the time, and the text says how many there were.
  const bool asked = o.sets > 0;
  if (!asked) o.sets = o.Int8() ? o.blocks : std::min(o.blocks, 6);
  if (o.real) o.blocks = 28;
  o.sets = o.check || o.real ? o.blocks : std::min(o.sets, o.blocks);
  const long free0 = ProcMb("/proc/meminfo", "MemAvailable:");
  const int set_mb = o.F32() && !o.Int8() ? 270 : o.Int8() ? 68 : 135;
  // Everything but the weights: 480 MB at most on the S25 with one head a job, and room for the scores where a job has more.
  const long rest = 700 + (o.tokens > 1024 ? 500 : 0);
  const long room = (free0 - g_floor_mb - rest) / set_mb;
  if (!o.swap.empty() && (o.parts < 2 || o.blocks % o.parts || !o.Int8())) {
    Say("swap= and store= need parts= of the same size and 8-bit weights");
    return 1;
  }
  if (o.parts < 1 || o.parts > o.blocks || (o.parts > 1 && (!o.real || o.steps < 1 || o.watch))) {
    Say("parts= is for a whole picture with the real model");
    return 1;
  }
  const int at_once = (o.sets + o.parts - 1) / o.parts;
  if (room < (o.check || o.real ? at_once : asked ? o.sets : 2)) {
    Say("NOT RUN: %ld MB of memory are free, this part needs about %ld MB", free0, g_floor_mb + rest + set_mb * (o.check || o.real || asked ? static_cast<long>(at_once) : 2L));
    return 5;
  }
  if (!o.round.empty() && !o.F32()) {
    Say("round= is for the 32-bit types");
    return 1;
  }
  if (o.parts == 1 && o.sets > room) o.sets = static_cast<int>(room);
  // From a measured job to runs of tokens that stay under about 50 ms.
  if (o.job_ms > 50 && o.chunk == 0) o.chunk = std::max(256, static_cast<int>(o.tokens * 45 / o.job_ms) / 256 * 256);

  Guard();
  MUST(md::cl::LoadOpenCL());
  md::cl::Environment env;
  md::cl::EnvironmentOptions eo;
  eo.priority = o.low ? md::cl::PriorityHint::kLow : md::cl::PriorityHint::kNormal;
  MUST(md::cl::CreateEnvironment(&env, eo));
  const md::GpuInfo& info = env.GetDevicePtr()->GetInfo();
  if (o.att_ms > 0) {  // from a measured rate to attention jobs under about 50 ms
    const double allowed = 45 / o.att_ms;
    if (MillionScores(info, o) > allowed) {
      const int k = std::max(o.tokens, kTextTokens);
      for (o.att_heads = 8; o.att_heads > 1 && 1e-6 * o.att_heads * o.tokens * k > allowed;) o.att_heads /= 2;
      if (1e-6 * o.tokens * k > allowed) o.att_q = std::max(256, static_cast<int>(allowed * 1e6 / k) / 256 * 256);
    }
  }
  if (o.head) {
    Say("chip %s, memory %ld MB, %ld MB free", Prop("ro.soc.model").c_str(), ProcMb("/proc/meminfo", "MemTotal:"), free0);
    Say("GPU %s | %s | driver %s", info.opencl_info.device_name.c_str(), info.opencl_info.platform_version.c_str(),
        info.opencl_info.driver_version.c_str());
  }
  if (o.att_heads) Say("attention cut to %d heads and %d tokens a job", o.att_heads, o.att_q ? o.att_q : o.tokens);
  Say("%s: %d tokens (%dx%d picture), %s, %d blocks with %d separate weight sets, %s, %s priority%s", argv[1], o.tokens,
      side * 16, side * 16, o.type.c_str(), o.blocks, o.sets, (o.chunk ? "layers cut at " + std::to_string(o.chunk) + " tokens" : std::string("layers whole")).c_str(), o.low ? "low" : "normal", (std::string(o.i8conv ? "" : ", no int8 kernels") + (o.sum32 ? ", sums in 32 bit" : "") + (o.lift ? ", tiny scales lifted" : "")).c_str());

  if (proof) {
    for (int n : {o.tokens, 1}) {  // the time's layers see one token, and one token takes another kernel
      Say("a layer over %d tokens", n);
      Gpu gpu(&env, o);
      gpu.Proof(n);
    }
    Say("DONE");
    fflush(stdout);
    _exit(0);
  }
  WeightsFile file, words, decoder;
  Vec after1, last;
  Inputs in;
  std::vector<float> latent, wanted;
  if (o.real) {
    const std::string bad = file.Open(o.model);
    if (!bad.empty()) Stop("weights", bad);
    g_file = &file;
    const size_t points = static_cast<size_t>(o.tokens) * 64;
    float time = 1;
    if (alone) {
      const std::vector<long> picture = {16, 2 * side, 2 * side};
      std::string wrong = decoder.Open(o.decoder);
      if (wrong.empty()) wrong = words.Open(o.words);
      if (wrong.empty()) wrong = words.Read("noise", picture, &latent);
      if (wrong.empty()) wrong = words.Read("text", {kTextTokens, kText}, &in.text);
      if (wrong.empty() && words.Has("after1")) wrong = words.Read("after1", picture, &after1);
      if (wrong.empty() && words.Has("final")) wrong = words.Read("final", picture, &last);
      if (!wrong.empty()) Stop("words", wrong);
    } else {
      latent = ReadFloats(o.in + "/latent.f32", points);
      time = ReadFloats(o.in + "/timestep.f32", 1)[0];
      wanted = ReadFloats(o.in + "/output.f32", points);
      in.text = ReadFloats(o.in + "/text.f32", static_cast<size_t>(kTextTokens) * kText);
    }
    in.x = Patches(latent, side);
    in.t = TimeWave(time);
    Say("the real model, %zu tensors; time %.4f", file.Count(), time);
  } else {
    in = MakeInputs(o.tokens);
  }
  const Rope rope = MakeRope(o.tokens, o.real ? std::pow(4.0, 42.0 / 40) : 1);
  if (o.real && !alone) {  // the engine's own table: [cos, -sin, sin, cos] for every pair
    const std::vector<float> r = ReadFloats(o.in + "/rope.f32", static_cast<size_t>(o.tokens) * 256);
    float off = 0;
    for (size_t i = 0; i < rope.c.size(); ++i) off = std::max({off, std::fabs(rope.c[i] - r[4 * i]), std::fabs(rope.s[i] - r[4 * i + 2])});
    Say("positions: at most %.1e away from the engine's", off);
    if (off > 1e-3f) Stop("positions", "not the engine's");
  }
  std::unique_ptr<Gpu> whole;  // the model on the GPU, or none when it is loaded in parts
  Vec in_parts;
  std::unique_ptr<Swap> swap;  // before the parts that point into it
  std::vector<std::unique_ptr<Gpu>> kept;
  if (!o.swap.empty()) {
    std::string key;
    if (o.store) {
      const auto& cl = env.GetDevicePtr()->GetInfo().opencl_info;
      const std::string mark = file.Mark();
      if (mark.empty()) Stop("weights", "the model cannot be read");
      // `1` is this program's own way of laying the weights out: count it up when that changes, or ML Drift's pinned commit.
      key = "1; ML Drift 0a90993b; model " + mark + "; " + cl.device_name + "; " + cl.opencl_c_version + "; " + cl.platform_version + "; " + cl.driver_version + "; parts " + std::to_string(o.parts) + ", " + o.type +
            ", 8-bit kernels " + std::to_string(o.i8conv) + ", sum32 " + std::to_string(o.sum32) + ", lift " + std::to_string(o.lift) + ", round " + o.round;
      for (char& c : key)
        if (c == '\n') c = ' ';
    }
    swap = std::make_unique<Swap>(&env, o.swap, o.parts, key, file.RowBytes());
  }
  std::unique_ptr<Kernels> kernels;
  if (o.real && !o.kernels.empty()) {
    const auto k0 = Clock::now();
    const auto& cl = env.GetDevicePtr()->GetInfo().opencl_info;
    // `1` counts this file's own form. Change the commit with ML Drift's.
    std::string key = "1; ML Drift 0a90993b; " + cl.device_name + "; " + cl.opencl_c_version + "; " + cl.platform_version + "; " + cl.driver_version;
    for (char& c : key)
      if (c == '\n') c = ' ';
    kernels = std::make_unique<Kernels>(&env, o.kernels, key);
    Say("kernels: looked at in %.1f s", Ms(k0) / 1000);
  }
  // One step with the blocks in parts: each part is loaded, run and taken off the GPU before the next one.
  auto Step = [&](const Vec& patches, const Vec& wave) {
    double ms = 0;
    Inputs now;
    now.x = patches, now.text = in.text, now.t = wave;
    for (int k = 0; swap && k < o.parts; ++k) {
      if (static_cast<int>(kept.size()) == k) {
        kept.push_back(std::make_unique<Gpu>(&env, o, swap.get(), k));
        kept[k]->Load(now, rope, o.blocks * k / o.parts, o.blocks * (k + 1) / o.parts);
        if (swap->Ready()) swap->In(k);
        else if (k + 1 == o.parts) swap->Finish();
        Say("swap: one set of weights on the GPU, %.0f MB", swap->Mb());
      } else {
        swap->In(k);
        kept[k]->Next(now.x, now.t);
      }
      ms += kept[k]->Pass();
      now.x = kept[k]->Output();
      Looks(now.x);
    }
    for (int k = 0; !swap && k < o.parts; ++k) {
      Gpu part(&env, o);
      part.Load(now, rope, o.blocks * k / o.parts, o.blocks * (k + 1) / o.parts);
      ms += part.Pass();
      now.x = part.Output();
      Looks(now.x);
    }
    in_parts = std::move(now.x);
    return ms;
  };
  if (o.parts == 1) {
    whole = std::make_unique<Gpu>(&env, o);
    whole->Load(in, rope, 0, o.blocks);
  }
  g_working = true;
  const double first = whole ? whole->Pass() : Step(in.x, in.t);
  Say("first pass: %.0f ms", first);
  if (kernels) kernels->Finish();
  if (o.real) Say("read from the model's file: %lld MB; the first answer after %.1f s", file.BytesRead() / 1000000, Ms(g_start) / 1000);
  std::vector<double> t;
  const auto t0 = Clock::now();
  for (int i = 0; whole && i < o.passes && (i == 0 || (Ms(t0) < 80000 && LeftMs() > 2.5 * first)); ++i) t.push_back(whole->Pass());
  if (!t.empty()) {
    std::string all;
    for (double x : t) all += " " + std::to_string(static_cast<long>(x));
    std::sort(t.begin(), t.end());
    Say("one pass: %.0f ms (median of %zu:%s)", t[t.size() / 2], t.size(), all.c_str());
  }
  Vec got = whole ? whole->Output() : in_parts;
  if (o.steps > 0) {
    // Euler steps on the engine's own schedule for a flow model, shift 3, from full noise to nothing.
    std::vector<float> at;
    for (int i = 0; i < o.steps; ++i) {
      const float u = ((o.steps > 1 ? 999.0f - 999.0f / (o.steps - 1) * i : 999.0f) + 1) / 1000;
      at.push_back(3 * u / (1 + 2 * u));
    }
    at.push_back(0);
    const Vec none(latent.size(), 0.0f);
    const auto p0 = Clock::now();
    std::string ms;
    for (int i = 0; i < (o.stop ? std::min(o.stop, o.steps) : o.steps); ++i) {
      const std::string n = i ? "." + std::to_string(i) : "";
      if (!alone) {
        const float want_at = ReadFloats(o.in + "/timestep" + n + ".f32", 1)[0];
        if (std::fabs(want_at - at[i]) > 1e-4f) Stop("schedule", "step " + std::to_string(i) + " is at " + std::to_string(at[i]) + ", the engine's at " + std::to_string(want_at));
      }
      if (i > 0) {
        if (whole) whole->Next(Patches(latent, side), TimeWave(at[i]));
        ms += " " + std::to_string(static_cast<long>(whole ? whole->Pass() : Step(Patches(latent, side), TimeWave(at[i]))));
        got = whole ? whole->Output() : in_parts;
      }
      Looks(got);
      const Vec v = Unpatch(got, side);
      for (size_t j = 0; j < latent.size(); ++j) latent[j] += (at[i + 1] - at[i]) * v[j];
      for (float x : latent)
        if (!std::isfinite(x)) Stop("the picture", "step " + std::to_string(i + 1) + " gave numbers that are not finite");
      if (alone) {
        const Vec& there = i == 0 ? after1 : i + 1 == o.steps && o.steps == 10 ? last : none;
        if (&there != &none && !there.empty()) Say("step %d of %d, against the prepared numbers: %.1f dB", i + 1, o.steps, SnrDb(there, latent, none));
        else Say("step %d of %d", i + 1, o.steps);
        continue;
      }
      const Vec there = ReadFloats(o.in + (i + 1 < o.steps ? "/latent." + std::to_string(i + 1) : std::string("/final")) + ".f32", latent.size());
      Say("after step %d of %d, against the ggml engine: %.1f dB", i + 1, o.steps, SnrDb(there, latent, none));
    }
    Say("steps after the first:%s ms; all of them %.0f s", ms.c_str(), (Ms(p0) + first) / 1000);
    FILE* f = o.save.empty() ? nullptr : fopen(o.save.c_str(), "wb");
    if (!o.save.empty() && (!f || fwrite(latent.data(), 4, latent.size(), f) != latent.size() || fclose(f) != 0)) Stop("save", "cannot write " + o.save);
    if (alone && !o.stop) {
      kept.clear(), whole.reset(), swap.reset();  // the GPU gives everything back before the picture is made
      const auto d0 = Clock::now();
      Vec rgb;
      std::string wrong = SmallDecoder().Decode(decoder, latent, 2 * side, &rgb);
      if (wrong.empty()) wrong = WritePng(o.png, rgb, 16 * side, 16 * side);
      if (!wrong.empty()) Stop("the picture", wrong);
      Say("picture: %d x %d, made of the numbers in %.1f s; the whole %.1f s", 16 * side, 16 * side, Ms(d0) / 1000, Ms(g_start) / 1000);
    }
    Say("memory: %ld MB less free at the lowest point, %ld MB peak in the program itself", free0 - g_min_free.load(), ProcMb("/proc/self/status", "VmHWM:"));
    Say("DONE");
    fflush(stdout);
    _exit(0);
  }
  Looks(got);
  if (o.real) {
    got = Unpatch(got, side);
    const Vec none(got.size(), 0.0f);
    Vec turned = got;  // a control: one point to the side must score badly
    std::rotate(turned.begin(), turned.begin() + 1, turned.end());
    Say("the whole step against the ggml engine: %.1f dB; control, one point to the side: %.1f dB", SnrDb(wanted, got, none), SnrDb(wanted, turned, none));
    if (o.watch) whole->Ranges();
    if (!o.save.empty()) {
      FILE* f = fopen(o.save.c_str(), "wb");
      if (!f || fwrite(got.data(), 4, got.size(), f) != got.size() || fclose(f) != 0) Stop("save", "cannot write " + o.save);
    }
  }
  if (o.profile && LeftMs() > 2 * first) whole->Profile();
  Say("memory: %ld MB less free at the lowest point, %ld MB peak in the program itself", free0 - g_min_free.load(),
      ProcMb("/proc/self/status", "VmHWM:"));
  if (o.check) {
    const auto c0 = Clock::now();
    const Vec want = CpuRun(in, rope, o.blocks);
    Vec swapped = want;  // a control: the right numbers one token out of place must score badly
    std::rotate(swapped.begin(), swapped.begin() + kDim, swapped.end());
    const double db = SnrDb(want, got, in.x);
    Say("the GPU's answer is %s", db > 30 ? "RIGHT" : "WRONG");
    Say("against the CPU in 32 bit (%.1f s): %.1f dB; control, one token out of place: %.1f dB", Ms(c0) / 1000, db,
        SnrDb(want, swapped, in.x));
  }
  Say("DONE");
  fflush(stdout);
  _exit(0);
}
