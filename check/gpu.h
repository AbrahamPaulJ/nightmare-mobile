// Blocks for a picture model on ML Drift's OpenCL backend, shared by every family: options, stored weights and programs, and the parts a graph is made of.
#pragma once
#include "ml_drift/samples/check/common.h"
#include "ml_drift/samples/check/lora.h"

namespace {

struct Options {
  std::string swap;  // with parts=: a file for the ready weights; every part keeps its kernels, all share one set of weight memory, and a step only copies
  bool store = false;  // store=: the same file, but it stays, and the next start reads it instead of the model's weights
  int parts = 1;  // the blocks are loaded in this many parts, one after the other in every step, for a phone without room for all of them
  int stop = 0;   // end after this many of the steps
  int steps = 0;  // a whole picture: this many steps, each one's start checked against the engine's
  int tokens = 1024, blocks = 28, sets = 0, passes = 5, piece = 0, top = 16, chunk = 0;
  double job_ms = 0;  // the longest layer job of an earlier run, stretched to the number of tokens of this one
  double att_ms = 0;  // milliseconds for a million attention scores, the slowest of an earlier run
  int heads = 16, text_tokens = 512;  // the model's own: attention heads, and the words it always looks at
  int att_heads = 0, att_q = 0;  // heads and query tokens of one attention job; 0 leaves it to the engine
  std::string type = "int8";
  bool head = true, low = true, i8conv = true, profile = true, check = false;
  bool real = false, tanh = false, watch = false;
  // 16 bit imitated on a GPU that has only 32: these kinds of values are rounded as a half number would be, "all" for every kind, "-kind" to leave one out.
  // in, time, mod, norm, qkv, att, mlp, gated, sum, last, scale; zero: scales under the smallest normal half become 0, as on a GPU without the tiny ones; zerobig: under 1e-4, worse than any GPU seen, so that the check of them can fail; zeromid: under 7e-5, where only that check sees it.
  std::string round;
  bool sum32 = false;  // 16-bit values whose products are added up in 32 bit
  bool lift = false;  // no row scale of the 8-bit weights under the smallest normal half
  bool Half(const std::string& kind) const {
    const std::string all = "," + round + ",";
    if (all.find(",-" + kind + ",") != std::string::npos) return false;
    return all.find("," + kind + ",") != std::string::npos || (kind.rfind("zero", 0) != 0 && all.find(",all,") != std::string::npos);
  }
  // The sum that runs through the blocks is carried at this size: at full size it reaches 257,000, and 16 bit ends at 65,504. The norm before each layer takes it out.
  float sum = 1.0f;
  std::string model, in, save;
  std::string kernels;  // a file that keeps the built GPU programs between starts
  std::string ready;  // files, one for each part, that keep the part as it was ready for this GPU: its jobs are then not put together again
  std::string words, decoder, png;  // a picture on its own: the words as numbers with their noise, the small decoder, and where the picture goes
  bool Int8() const { return type.rfind("int8", 0) == 0; }           // int8f32: int8 weights with the rest in 32 bit
  bool F32() const { return type.size() > 2 && type.compare(type.size() - 2, 2, "32") == 0; }
};

// One argument, name=value. False: no such name, or no such type.
bool Take(const std::string& k, const std::string& v, Options* options) {
  Options& o = *options;
  if (k == "tokens") o.tokens = atoi(v.c_str());
  else if (k == "type" && (v == "int8" || v == "fp16" || v == "fp32" || v == "int8f32")) o.type = v;
  else if (k == "blocks") o.blocks = atoi(v.c_str());
  else if (k == "model") o.model = v;
  else if (k == "in") o.in = v;
  else if (k == "save") o.save = v;
  else if (k == "words") o.words = v;
  else if (k == "kernels") o.kernels = v;
  else if (k == "ready") o.ready = v;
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
  else return false;
  return true;
}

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
  for (int k : {o.tokens, o.text_tokens}) {
    const int q = o.att_q ? std::min(o.att_q, o.tokens) : o.tokens;
    most = std::max(most, 1e-6 * EngineHeads(g, q, k, o.att_heads ? o.att_heads : o.heads) * q * k);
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
    if (fsync(fd_) != 0 || rename(made_.c_str(), path_.c_str()) != 0) StopOwn("swap", "cannot finish " + path_);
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
      if (k <= 0) StopOwn("swap", "cannot write " + made_);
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
    if (!ready_) StopOwn("swap", path_ + ": " + why);
    unlink(path_.c_str());
    ClearMarks();
    Say("STOPPED store: %s; it is removed, start again", why.c_str());
    Answer("error store: " + why + "; it is removed");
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

// Lengths and hash of everything this program can do: another build of it never takes a part that an older one kept.
extern "C" const char __executable_start, etext;
uint64_t OwnCode() {
  static const uint64_t h = Hash64(&__executable_start, static_cast<size_t>(&etext - &__executable_start));
  return h;
}

// The programs the driver built for this GPU, kept between starts: kKernels, then the length and hash of the rest, the key, and ML Drift's own list of them.
// ML Drift looks a program up by its text and options, so a changed text never finds an old program. The key is for the GPU and its driver. A file of ours that
// does not fit, is damaged or is refused by the driver is removed and everything is built as without it; a file that is not ours is never touched.
// While the stored programs are first used a mark lies beside the file. If it is still there at the next start, that one did not survive them, and they go.
// How many starts in a row ended without a word while they used a kept file. A driver that dies with what it handed out itself would otherwise fail every
// second time, for ever, as the file is made anew in between. Counted for one GPU, driver and program. Android ends programs without a word too, so the files
// are not given up for good: after kRest starts without them they get one more try.
class Falls {
 public:
  Falls(const std::string& path, const std::string& key) : path_(path), hash_(std::to_string(Hash64(key.data(), key.size()))) {}
  int Count() const {
    char h[32] = "";
    int n = 0;
    if (FILE* f = fopen(path_.c_str(), "r")) {
      if (fscanf(f, "%31s %d", h, &n) != 2 || hash_ != h) n = 0;
      fclose(f);
    }
    return n;
  }
  int Add() const { return Write(Count() + 1); }
  // A start without the files, given up at `limit`, drew its answer.
  void Rest(int limit) const {
    const int n = Count() + 1;
    Write(n >= limit + kRest ? limit - 1 : n);
  }
  void Clear() const { unlink(path_.c_str()); }

 private:
  static constexpr int kRest = 20;
  int Write(int n) const {
    if (FILE* f = fopen(path_.c_str(), "w")) {
      fprintf(f, "%s %d\n", hash_.c_str(), n);
      fflush(f), fsync(fileno(f));
      fclose(f);
    }
    return n;
  }
  std::string path_, hash_;
};

constexpr char kKernels[] = "GPU kernels 1\n\n";  // 15 letters and the zero
class Kernels {
 public:
  Kernels(md::cl::Environment* env, const std::string& path, const std::string& key) : env_(env), path_(path), key_(std::to_string(key.size()) + "\n" + key + "\n"), falls_(path + ".falls", key + " " + std::to_string(OwnCode())) {
    std::vector<uint8_t> all;
    if (FILE* f = fopen(path.c_str(), "rb")) {
      uint8_t b[65536];
      for (size_t n; (n = fread(b, 1, sizeof b, f)) > 0;) all.insert(all.end(), b, b + n);
      fclose(f);
      if (all.size() < sizeof kKernels || memcmp(all.data(), kKernels, sizeof kKernels) != 0) {
        foreign_ = true;
        return;
      }
    } else {
      ClearMark(Mark());
      off_ = falls_.Count() >= kFalls;
      return;
    }
    const std::string why = Take(all);
    if (why.empty()) return;
    *env_->program_cache() = md::cl::ProgramCache();
    had_ = 0;
    unlink(path_.c_str());
    ClearMark(Mark());
    Say("kernels: built anew, %s", why.c_str());
  }
  // The first answer is there: the stored programs are good, and new ones are written down. Nothing here can stop a run.
  void Finish() {
    if (foreign_) {
      Say("kernels: %s is there and is not a file of this program, nothing is kept", path_.c_str());
      return;
    }
    ClearMark(Mark());
    if (had_) falls_.Clear();
    if (off_) {
      falls_.Rest(kFalls);
      Say("kernels: none are kept, %d starts in a row did not get through with them", kFalls);
      return;
    }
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

  // The first answer is no picture: stored programs that had a part in it go.
  void Bad() {
    if (!had_) return;
    falls_.Add();
    unlink(path_.c_str());
    ClearMark(Mark());
  }

 private:
  std::string Mark() const { return path_ + ".trying"; }
  std::string Take(const std::vector<uint8_t>& all) {
    if (access(Mark().c_str(), F_OK) == 0) {
      off_ = falls_.Add() >= kFalls;
      return "the last start did not get through with them";
    }
    const size_t from = sizeof kKernels + 16;
    uint64_t head[2];
    if (all.size() < from) return "the file is not whole";
    memcpy(head, &all[sizeof kKernels], sizeof head);
    if (head[0] != all.size() - from || Hash64(&all[from], head[0]) != head[1]) return "the file is not whole";
    if (head[0] <= key_.size() || memcmp(&all[from], key_.data(), key_.size()) != 0) return "they were made for another GPU or driver";
    if (!SetMark(Mark())) return "no mark can be written beside them";
    const std::vector<uint8_t> list(all.begin() + from + key_.size(), all.end());
    if (!env_->program_cache()->AddSerializedCache(env_->context(), *env_->GetDevicePtr(), list).ok()) return "the driver does not take them";
    had_ = env_->program_cache()->GetProgramCount();
    return "";
  }
  md::cl::Environment* env_;
  static constexpr int kFalls = 3;  // one more than ReadyPart's: a part that falls leaves this mark too, and is the first to go
  std::string path_, key_;
  Falls falls_;
  bool off_ = false, foreign_ = false;
  size_t had_ = 0;
};

// A part as it was once it was ready: ML Drift's own form of it, with every job's program, size and arguments, and its few constants (the norms' weights), not the
// layers' weights. Without it the text of every
// job is put together at each start only to find the program that the driver built long ago. kReady, the length and hash of the rest, the key, the form.
// As with Kernels: what does not fit, is damaged or is refused goes, and the part is made as without it; a mark beside it tells of a start that did not survive it.
constexpr char kReady[] = "GPU part 1\n\n\n\n\n";  // 15 letters and the zero
class ReadyPart {
 public:
  // falls: one file for all parts.
  ReadyPart(const std::string& path, const std::string& key, const Falls& falls) : path_(path), key_(std::to_string(key.size()) + "\n" + key + "\n"), falls_(falls) {
    if (!count_) count_ = std::make_unique<Falls>(falls);
  }
  // True: `ctx` is the part. False: `ctx` is as new.
  bool Take(md::cl::Environment* env, const md::CreateGpuModelInfo& create, md::cl::InferenceContext* ctx) {
    if (access(path_.c_str(), F_OK) == 0 && access(Mark().c_str(), F_OK) == 0) {
      falls_.Add();
      unlink(path_.c_str());
      Say("ready part: made anew, the last start did not get through with it");
    }
    ClearMark(Mark());
    if (falls_.Count() >= kFalls) {
      off_ = resting_ = true;
      unlink(path_.c_str());
      Say("ready part: none is used, %d starts in a row did not get through with one", kFalls);
      return false;
    }
    std::vector<uint8_t> all;
    FILE* f = fopen(path_.c_str(), "rb");
    if (!f) return false;
    uint8_t b[65536];
    for (size_t n; (n = fread(b, 1, sizeof b, f)) > 0;) all.insert(all.end(), b, b + n);
    fclose(f);
    const std::string why = Read(all, env, create, ctx);
    if (why.empty()) {
      used_.insert(path_);
      return true;
    }
    *ctx = md::cl::InferenceContext();
    unlink(path_.c_str());
    ClearMark(Mark());
    Say("ready part: made anew, %s", why.c_str());
    return false;
  }
  bool Off() const { return off_; }
  void Keep(const std::vector<uint8_t>& form) {
    made_ = true;
    std::vector<uint8_t> rest(key_.begin(), key_.end());
    rest.insert(rest.end(), form.begin(), form.end());
    const uint64_t head[2] = {rest.size(), Hash64(rest.data(), rest.size())};
    const std::string part = path_ + ".part";
    FILE* f = fopen(part.c_str(), "wb");
    bool ok = f && fwrite(kReady, 1, sizeof kReady, f) == sizeof kReady && fwrite(head, 1, sizeof head, f) == sizeof head && fwrite(rest.data(), 1, rest.size(), f) == rest.size() &&
              fflush(f) == 0 && fsync(fileno(f)) == 0;
    if (f) ok = fclose(f) == 0 && ok;
    if (ok && rename(part.c_str(), path_.c_str()) == 0) {
      new_.insert(path_);
      Say("ready part: written, %.2f MB", rest.size() / 1e6);
    } else {
      unlink(part.c_str());
      Say("ready part: cannot write %s, nothing is kept", path_.c_str());
    }
  }
  void Survived() { ClearMark(Mark()); }  // a pass went through with it
  // The answer of all parts is right. Only a start that made none of them shows that the driver lives with kept ones.
  static void Good() {
    if (!count_ || counted_) return;
    counted_ = true;
    if (resting_) count_->Rest(kFalls);
    else if (!used_.empty() && !made_) count_->Clear();
  }
  // It is no picture: the kept parts that had a part in it go, and uncounted those that were just made.
  static void Bad() {
    if (!used_.empty()) count_->Add();
    for (const auto* all : {&used_, &new_})
      for (const std::string& p : *all) unlink(p.c_str());
  }

 private:
  std::string Mark() const { return path_ + ".trying"; }
  std::string Read(const std::vector<uint8_t>& all, md::cl::Environment* env, const md::CreateGpuModelInfo& create, md::cl::InferenceContext* ctx) {
    const size_t from = sizeof kReady + 16;
    uint64_t head[2];
    if (all.size() < from || memcmp(all.data(), kReady, sizeof kReady) != 0) return "the file is not whole";
    memcpy(head, &all[sizeof kReady], sizeof head);
    if (head[0] != all.size() - from || Hash64(&all[from], head[0]) != head[1]) return "the file is not whole";
    if (head[0] <= key_.size() || memcmp(&all[from], key_.data(), key_.size()) != 0) return "it was made for something else";
    if (!SetMark(Mark())) return "no mark can be written beside it";
    const std::vector<uint8_t> form(all.begin() + from + key_.size(), all.end());  // by itself, so that it begins at a round address
    const absl::Status s = ctx->RestoreDeserialized(form, env, &create);
    return s.ok() ? "" : "it is refused: " + std::string(s.message());
  }
  static constexpr int kFalls = 2;
  // Of all parts in this start: one was made, they are given up, the count is done; and those that came from their files.
  static inline bool made_ = false, resting_ = false, counted_ = false;
  static inline std::set<std::string> used_, new_;
  static inline std::unique_ptr<Falls> count_;
  std::string path_, key_;
  Falls falls_;
  bool off_ = false;
};

std::string Chip(const md::cl::Environment& env);
std::string PartKey(const md::cl::Environment& env, const Options& o);

// One part of a model on the GPU: how layers, weights, norms, attention and a pass work is here; which layers there are is the family's (anima.h).
class Gpu {
 public:
  int words = 0;  // which words are in it, for a program that changes them
  std::function<bool()> stop;  // asked between two pieces of a pass: true ends it there, and its time is -1
  Gpu(md::cl::Environment* env, const Options& o, Swap* swap = nullptr, int part = 0) : swap_(swap), part_(part), env_(env), o_(o), info_(env->GetDevicePtr()->GetInfo()) {
    create_.precision = o.F32() ? md::CalculationsPrecision::kF32 : o.sum32 ? md::CalculationsPrecision::kF32F16 : md::CalculationsPrecision::kF16;
    create_.storage_type = md::cl::GetFastestStorageType(info_);
    create_.hints.Add(md::ModelHints::kFastTuning);
    if (!o.i8conv) create_.hints.Add(md::ModelHints::kDisallow8bitConvs);
    type_ = o.F32() ? DataType::kFloat32 : DataType::kFloat16;
    b_ = GpuModelBuilder(info_, create_.hints, create_.precision, create_.storage_type);
  }

  // The graph that was described with b_, built for this GPU. ids: what goes in, in the order of Input(); out: the answer.
  void Build(const std::vector<md::ValueId>& ids, const TH& out, Clock::time_point t0) {
    out_ = out;
    std::vector<md::ValueId> outs = {out_.id};
    for (const auto& w : watched_) outs.push_back(w.second.id);
    host_.clear();
    const double weights_ms = Ms(t0);
    t0 = Clock::now();
    if (!o_.ready.empty() && watched_.empty()) {
      std::string key = PartKey(*env_, o_) + "; part " + std::to_string(part_) + ", from " + std::to_string(from_) + "; in and out";
      std::map<md::ValueId, int> held;  // in order: the library's own map has another one at every start
      for (const auto& e : create_.external_immutable_tensors) held[e.first] = 1;
      for (const auto& e : held) key += " " + std::to_string(e.first);
      for (const md::ValueId id : ids) key += " " + std::to_string(id);
      ready_ = std::make_unique<ReadyPart>(o_.ready + "." + std::to_string(part_), key + " " + std::to_string(out_.id), Falls(o_.ready + ".falls", Chip(*env_) + " " + std::to_string(OwnCode())));
      if (ready_->Take(env_, create_, &ctx_)) {
        MUST(env_->queue()->WaitForCompletion());
        Say("load: %.1f s (weights %.1f, kept part %.2f)", (weights_ms + Ms(t0)) / 1000, weights_ms / 1000, Ms(t0) / 1000);
        return;
      }
    }
    md::GpuModel model;
    MUST(b_.GetGpuModel(ids, outs, &model));
    std::string route;
    for (const auto& node : model.nodes) {
      names_.push_back(node.name);
      if (route.empty() && node.name.find("mat_mul") != std::string::npos) route = node.name;
    }
    if (!o_.round.empty()) Say("rounded as 16 bit: %s, at %d places", o_.round.c_str(), rounded_);
    Say("attention by %s", route.empty() ? "one fused kernel" : ("separate kernels, " + route).c_str());
    std::vector<uint8_t> form;
    const bool keep = ready_ && !ready_->Off();
    MUST(ctx_.InitFromGpuModel(create_, &model, env_, keep ? &form : nullptr));
    MUST(env_->queue()->WaitForCompletion());
    if (keep) ready_->Keep(form);
    Say("load: %.1f s (weights %.1f, kernels %.1f), %zu GPU jobs", (weights_ms + Ms(t0)) / 1000, weights_ms / 1000, Ms(t0) / 1000,
        names_.size());
    Say("memory on the GPU: weights and inputs %.0f MB, between layers %.0f MB, constants %.0f MB", external_ / 1048576.0,
        ctx_.GetSizeOfMemoryAllocatedForIntermediateTensors() / 1048576.0, ctx_.GetConstantTensorsSize() / 1048576.0);
  }

  // What a row's scale becomes on this GPU: one 8-bit layer in the model's own shape, every weight 127 and every input 1, so that a row gives
  // 2048 x 127 x its scale; and the scales alone, multiplied by 4096. The scales run from 5e-6 to 2e-4 around 6.1e-5, the smallest normal half.
  static constexpr int kProof = 2048;
  static float ProofScale(int row) { return static_cast<float>(5e-6 * std::pow(40.0, row / (kProof - 1.0))); }
  int Proof(int tokens) {  // how many rows came out wrong
    std::vector<float> scales(kProof);
    for (int i = 0; i < kProof; ++i) scales[i] = ProofScale(i);
    TH x = Input(BHWC(1, 1, tokens, kProof), Vec1(static_cast<size_t>(tokens) * kProof)), y = Input(BHWC(1, 1, 1, kProof), scales);
    TH row = LinearOne("proof", x, kProof), alone = b_.Multiplication(y, 4096.0f);
    md::GpuModel model;
    MUST(b_.GetGpuModel(std::vector<md::ValueId>{x.id, y.id}, std::vector<md::ValueId>{row.id, alone.id}, &model));
    for (const auto& node : model.nodes) Say("  job: %s", node.name.c_str());
    MUST(ctx_.InitFromGpuModel(create_, &model, env_));
    MUST(ctx_.AddToQueue(env_->queue()));
    MUST(env_->queue()->WaitForCompletion());
    const std::vector<float> a = Value(row), c = Value(alone);
    int gone_a = 0, gone_c = 0, lost = 0;
    float top_a = 0, top_c = 0, off = 0;
    for (int i = 0; i < kProof; ++i) {
      if (a[i] == 0) ++gone_a, top_a = scales[i];
      else off = std::max(off, std::fabs(a[i] / (kProof * 127 * scales[i]) - 1));
      if (scales[i] >= kLeastScale && !(std::fabs(a[i] / (kProof * 127 * scales[i]) - 1) <= 0.02f)) ++lost;  // so that "not a number" counts
      if (c[i] == 0) ++gone_c, top_c = scales[i];
      const bool near = std::fabs(scales[i] - 6.1035e-5f) < 1.5e-7f;
      if (near || i % 200 == 0) Say("  scale %.3e: the layer's row gives %.3f of what it should, the scale alone %.3f", scales[i], a[i] / (kProof * 127 * scales[i]), c[i] / (4096 * scales[i]));
    }
    Say("rows that are 0: %d of %d, the largest scale among them %.4e; the others at most %.2f %% off", gone_a, kProof, top_a, 100 * off);
    Say("scales alone that are 0: %d, the largest %.4e", gone_c, top_c);
    // The model's rows never go under kLeastScale (lift=1), so only what is lost from there on spoils a picture.
    Say("the small numbers over %d tokens are %s: %d rows of a size the model uses came out wrong", tokens, lost ? "WRONG" : "RIGHT", lost);
    return lost;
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
      if (ready_) ready_->Survived();
      return Ms(t0);
    }
    md::cl::CLEvent before;
    auto last = Clock::now();
    for (int at = 0; at != -1;) {
      if (stop && stop()) {
        MUST(q->WaitForCompletion());
        if (ready_) ready_->Survived();  // asked to stop, not fallen
        return -1;
      }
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
    if (ready_) ready_->Survived();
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

 protected:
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
  size_t NextInput() const { return tensors_.size(); }  // the place of what comes next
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
      if (Rounded(name) && g_file->InRows(g_name(name))) {
        const std::string bad = g_file->Rows(g_name(name), {out, in}, &raw.q, &raw.scale);
        if (!bad.empty()) StopOwn("weights", bad);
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
        if ((o_.Half("zero") && std::fabs(x) < 6.103515625e-5f) || (o_.Half("zerobig") && std::fabs(x) < 1e-4f) || (o_.Half("zeromid") && std::fabs(x) < 7e-5f)) x = 0;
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
  // A layer with its LoRA: down to the rank, up again, and both answers added. The sum's size (o_.sum) passes through, as both ways only multiply.
  TH LinearOne(const std::string& name, const TH& x, int out) {
    const TH own = LayerOne(name, x, out);
    if (!g_lora) return own;
    const int in = x.tensor_desc.GetBHWCShape().c;
    auto it = lora_.find(name);
    if (it == lora_.end()) {
      const Loras::Pair p = g_lora->At(g_name(name), out, in);
      std::vector<GpuModelBuilder::Weights> w;
      if (p.rank) w = {Beside(p.down, p.rank, in), Beside(p.up, out, p.rank)};
      it = lora_.emplace(name, std::move(w)).first;
    }
    if (it->second.empty()) return own;
    const TH low = Get(b_.FullyConnectedExternalWeights(x, it->second[0]), "the LoRA's first layer");
    return b_.Add(own, Get(b_.FullyConnectedExternalWeights(low, it->second[1]), "the LoRA's second layer"));
  }
  GpuModelBuilder::Weights Beside(const std::vector<float>& v, int out, int in) {
    RawWeights raw;
    raw.shape = OHWI(out, 1, 1, in);
    const Host h = Lay("lora", out, in, std::move(raw), v);
    return md::CreateExternalWeights(External(h.w), h.desc, OHWI(out, 1, 1, in));
  }
  TH LayerOne(const std::string& name, const TH& x, int out) {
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

  TH PlainNorm(const TH& x) {
    md::Tensor<md::Linear, DataType::kFloat32> one, zero;
    const int n = x.tensor_desc.GetBHWCShape().c;
    one.shape = zero.shape = md::Linear(n);
    one.data.assign(n, 1.0f);
    zero.data.assign(n, 0.0f);
    return b_.LayerNormalization(x, one, zero, 1e-6f * o_.sum * o_.sum);
  }
  TH Heads(const TH& x) {  // (1, 1, tokens, width) to (1, heads, tokens, width of a head)
    const BHWC s = x.tensor_desc.GetBHWCShape();
    return b_.Transpose(b_.Reshape(x, BHWC(1, s.w, o_.heads, s.c / o_.heads)), BHWC(0, 2, 1, 3));
  }
  TH QkNorm(const std::string& name, const TH& x) {
    const int n = x.tensor_desc.GetBHWCShape().c;
    md::Tensor<md::Linear, DataType::kFloat32> g;
    g.shape = md::Linear(n);
    g.data = NormGamma(o_.check || o_.real ? name : "gamma", n);
    return b_.RMSNormalization(x, 1e-6f, &g);
  }
  TH Rotate(const TH& x) {  // the first half of a head's numbers against the second
    const int n = x.tensor_desc.GetBHWCShape().c / 2;
    std::vector<TH> h = b_.Split(x, Axis::kChannels, std::vector<int>{n, n});
    TH a = b_.Elementwise(b_.Multiplication(h[0], cos_), b_.Multiplication(h[1], sin_), md::OperationType::kSub);
    TH c = b_.Add(b_.Multiplication(h[1], cos_), b_.Multiplication(h[0], sin_));
    return b_.Concat(a, c, Axis::kChannels);
  }
  // An attention job grows with the square of the tokens, so on a slow GPU it is cut by heads and by runs of query tokens.
  TH Scores(const TH& q, const TH& k, const TH& v) {
    const int n = q.tensor_desc.GetBHWCShape().w;
    const int heads = o_.att_heads ? o_.att_heads : o_.heads, run = o_.att_q ? std::min(o_.att_q, n) : n;
    std::vector<int> hs(o_.heads / heads, heads), runs;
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
  // Queries, keys and values as the layers gave them, (1, 1, tokens, width) each, to what the attention's last layer takes.
  TH Attend(const std::string& qn, const std::string& kn, const TH& qs, const TH& ks, const TH& vs, bool rope) {
    TH q = R("qkv", QkNorm(qn, Heads(qs))), k = R("qkv", QkNorm(kn, Heads(ks))), v = Heads(vs);
    return Mix(q, k, v, rope);
  }
  // The same from heads on, for a family that joins two sides' tokens first.
  TH Mix(TH q, TH k, const TH& v, bool rope) {
    if (rope) q = R("qkv", Rotate(q)), k = R("qkv", Rotate(k));
    const BHWC s = q.tensor_desc.GetBHWCShape();
    q = R("qkv", b_.Multiplication(q, 1.0f / std::sqrt(static_cast<float>(s.c))));
    TH a = R("att", Scores(q, b_.Transpose(k, BHWC(0, 1, 3, 2)), v));
    return b_.Reshape(b_.Transpose(a, BHWC(0, 2, 1, 3)), BHWC(1, 1, s.w, s.c * o_.heads));
  }

  md::cl::Environment* env_;
  Options o_;
  md::GpuInfo info_;
  md::CreateGpuModelInfo create_;
  DataType type_;
  GpuModelBuilder b_;
  int from_ = 0;  // the first block of this part
  std::vector<std::unique_ptr<md::cl::Tensor>> tensors_;  // must outlive the context below
  md::cl::InferenceContext ctx_;
  std::map<std::string, Host> host_, shapes_;
  std::map<std::string, GpuModelBuilder::Weights> weights_;
  std::map<std::string, std::vector<GpuModelBuilder::Weights>> lora_;
  std::unique_ptr<ReadyPart> ready_;
  std::vector<std::string> names_;
  uint64_t external_ = 0;
  int jobs_ = 4;
  TH cos_, sin_, out_;
  std::vector<std::pair<std::string, TH>> watched_;
  int rounded_ = 0;
};

// What a stored file is good for.
std::string Plain(std::string key) {
  for (char& c : key)
    if (c == '\n') c = ' ';
  return key;
}
std::string Chip(const md::cl::Environment& env) {
  const auto& cl = env.device().GetInfo().opencl_info;
  return cl.device_name + "; " + cl.opencl_c_version + "; " + cl.platform_version + "; " + cl.driver_version;
}
// `1` is this program's own way of laying the weights out: count it up when that changes, or ML Drift's pinned commit.
std::string StoreKey(const md::cl::Environment& env, const Options& o, const WeightsFile& file) {
  const std::string mark = file.Mark();
  if (mark.empty()) Stop("weights", "the model cannot be read");
  return Plain("1; ML Drift 0a90993b; model " + mark + "; " + Chip(env) + "; parts " + std::to_string(o.parts) + ", " + o.type +
               ", 8-bit kernels " + std::to_string(o.i8conv) + ", sum32 " + std::to_string(o.sum32) + ", lift " + std::to_string(o.lift) + ", round " + o.round);
}
// `1` counts this file's own form. Change the commit with ML Drift's.
std::string KernelsKey(const md::cl::Environment& env) { return Plain("1; ML Drift 0a90993b; " + Chip(env)); }

// A part's jobs hang on all that shapes its graph. `1` counts ReadyPart's own form.
std::string PartKey(const md::cl::Environment& env, const Options& o) {
  char sum[32];
  snprintf(sum, sizeof sum, "%.9g", static_cast<double>(o.sum));
  static const std::string model = g_file ? g_file->Mark() : "none";  // its norms are in a part
  if (model.empty()) Stop("weights", "the model cannot be read");
  return Plain("2; ML Drift 0a90993b; model " + model + "; program " + std::to_string(OwnCode()) + "; " + Chip(env) + "; " + std::to_string(o.tokens) + " tokens, parts " + std::to_string(o.parts) + ", " + o.type +
               ", 8-bit kernels " + std::to_string(o.i8conv) + ", sum32 " + std::to_string(o.sum32) + ", sum " + sum + ", lift " + std::to_string(o.lift) + ", tanh " +
               std::to_string(o.tanh) + ", chunk " + std::to_string(o.chunk) + ", job " + std::to_string(o.job_ms) + ", att " + std::to_string(o.att_ms) + ", round " + o.round + (g_lora ? "; LoRA " + g_lora->Shape() : ""));
}

// One step with the model in parts. With a swap file every part keeps its kernels and only the weights change; without one each part is loaded, run and taken off
// the GPU before the next. x goes in as what the first part takes, each part's answer goes to the next one, and the last one's stays in x.
// `stop` is asked between two parts and between the pieces of each: true ends the step there, and the answer is -1.
template <typename Model>
double InParts(md::cl::Environment* env, const Options& o, int units, Swap* swap, std::vector<std::unique_ptr<Model>>* kept, std::vector<float>* x,
               const std::function<void(Model&, int, int)>& load, const std::function<void(Model&)>& next, const std::function<bool()>& stop = nullptr) {
  double ms = 0;
  for (int k = 0; k < o.parts; ++k) {
    if (stop && stop()) return -1;
    std::unique_ptr<Model> once;
    if (!swap || static_cast<int>(kept->size()) == k) {
      auto part = std::make_unique<Model>(env, o, swap, k);
      load(*part, units * k / o.parts, units * (k + 1) / o.parts);
      if (swap) {
        kept->push_back(std::move(part));
        if (swap->Ready()) swap->In(k);
        else if (k + 1 == o.parts) swap->Finish();
        Say("swap: one set of weights on the GPU, %.0f MB", swap->Mb());
      } else {
        once = std::move(part);
      }
    } else {
      swap->In(k);
      next(*(*kept)[k]);
    }
    Model& now = swap ? *(*kept)[k] : *once;
    now.stop = stop;
    const double one = now.Pass();
    if (one < 0) return -1;
    ms += one;
    *x = now.Output();
    Looks(*x);
  }
  return ms;
}

}  // namespace
