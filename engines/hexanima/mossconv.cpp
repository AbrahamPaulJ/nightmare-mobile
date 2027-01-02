// mossconv: makes the MOSS-Image pack that HexAnima's mossrun reads, ON THE PHONE, from the files Nightmare Mobile's MOSS-Image
// install already holds. MIT License.
//
// Copyright (c) 2026 Nightmare Mobile contributors.
// The output formats and the conversion rules are HexAnima's (github.com/ayanoby/hexanima, MIT, Copyright (c) 2026 ayanoby):
// moss/export_moss.py, moss/export_te.py, moss/export_glue.py, moss/export_all_q8.py, moss/make_lora8.py, read back by
// moss/mossrun/mossrun.cpp and moss/mossrun/lorafold.cpp. This file reimplements those Python exporters in C++ so the pack can be
// made from our GGUFs on the phone; where both see the same input they write the same bytes (engines/hexanima/golden_moss.sh).
//
//   mossconv check MODELDIR
//       -> "ok dit_blocks=42 te_layers=32 steps=8 out_bytes=<n> ..." or "error <text>"
//   mossconv convert MODELDIR OUTDIR [--strength S] [--threads N] [--resume] [--only LIST]
//   mossconv lora PACKDIR LORA.safetensors [--strength S] [--threads N]     a finished pack at another strength (relora)
//       -> "progress <done> <total>" lines, then "done"; or "error <text>" (exit 1)
//
// MODELDIR (our install's names): dit.gguf (MOSS-Image SFT), llm.gguf (Qwen3.5-9B), tokenizer.json, vae.safetensors (only its
// bn.running_mean / bn.running_var), lora_latest.safetensors, time_embedding.safetensors, dataspace.safetensors (lodestones'
// MOSS-Image-SFT-8-steps-dmd at one commit: the DMD LoRA and its data-space sampler).
// OUTDIR (what `mossrun` `load OUTDIR` reads): glue.bin, embd.q40 (or embd.q4k for a Q4_K token_embd), te/te00..te31.bin + te32.bin,
// ref/{proj,ref0,ref1}.bin, dit/blk00..41.bin, tok_vocab.txt / tok_merges.txt / tok_special.txt (QwenTok.java's input), mossconv.ok.
//
// lodestones' DMD LoRA goes in the packs' base "turbo" LoRA slot (export_moss.py's place for darask0's 4-step LoRA) at --strength
// (default 0.7, what HexAnima built its 8-step add-on with, moss/NOTES.md), and glue.bin carries lodestones' time path and its 8 step
// codes, so mossrun's BASE mode samples the 8-step DMD (backend-patches/hexanima/003 lets `gen` take 8 steps there).
//
// Matrices: Q4_0 / Q4_1 / Q4_K encoder matrices become HexAnima's 4-bit "q4a" tiles WITHOUT loss (Q4_0 = scale d, min -8d; Q4_1 =
// scale d, min m; Q4_K as export_te.py); every other matrix is dequantised and requantised to HexAnima's q8 g32 tiles exactly as
// export_all_q8.q8tiles does (fp16 rounding, per-column max/127 scale with a 6.2e-5 floor, round half to even, offset binary).
//
// dit.gguf may also be an imported SFT fine-tune as the community publishes it, or as Nightmare Mobile converts one: q, k, v in one
// proj.qkv, every name behind "model.diffusion_model.", no rope.bands, a matrix with its scale beside it (weight_scale or
// scale_weight, one number or one per output row), which is multiplied in, and the 1/16 scale of an fp16-fix build (Model::find_fix). golden_moss.sh holds both layouts to the same bytes.
// One layer / block is in memory at a time (a few hundred MB at most); each file is written as NAME.tmp and renamed when whole.
#include <algorithm>
#include <atomic>
#include <cerrno>
#include <cstdarg>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <fcntl.h>
#include <functional>
#include <map>
#include <memory>
#include <string>
#include <sys/stat.h>
#include <sys/statvfs.h>
#include <thread>
#include <unistd.h>
#include <vector>

#if defined(__clang__)
#pragma clang fp contract(off)   // no fused multiply-add: every product and sum rounds as numpy's does
#endif

typedef std::vector<uint8_t> Bytes;
static int g_threads = 4;

// ---- half precision, round to nearest even like numpy's astype(float16) (software on every CPU, so x86 CI proves the phone) --
static uint16_t f2h(float f) {
  uint32_t x; memcpy(&x, &f, 4);
  uint32_t sign = (x >> 16) & 0x8000, e = (x >> 23) & 0xff, m = x & 0x7fffff;
  if (e == 0xff) return sign | 0x7c00 | (m ? 0x200 | (m >> 13) : 0);
  int ne = (int)e - 127 + 15;
  if (ne >= 31) return sign | 0x7c00;
  if (ne <= 0) {
    if (ne < -10) return sign;
    m |= 0x800000; int sh = 14 - ne; uint32_t h = m >> sh, rem = m & ((1u << sh) - 1), half = 1u << (sh - 1);
    if (rem > half || (rem == half && (h & 1))) h++;
    return sign | h;
  }
  uint32_t h = ((uint32_t)ne << 10) | (m >> 13), rem = m & 0x1fff;
  if (rem > 0x1000 || (rem == 0x1000 && (h & 1))) h++;
  return sign | h;
}
static float h2f(uint16_t h) {
  uint32_t sign = (uint32_t)(h & 0x8000) << 16, e = (h >> 10) & 0x1f, m = h & 0x3ff, x;
  if (e == 0) { if (!m) x = sign; else { int s = 0; while (!(m & 0x400)) { m <<= 1; s++; } m &= 0x3ff; x = sign | ((uint32_t)(113 - s) << 23) | (m << 13); } }
  else if (e == 31) x = sign | 0x7f800000 | (m << 13);
  else x = sign | ((e + 112) << 23) | (m << 13);
  float f; memcpy(&f, &x, 4); return f;
}
static float rd16(const uint8_t* p) { uint16_t h; memcpy(&h, p, 2); return h2f(h); }
static float bf2f(uint16_t b) { uint32_t x = (uint32_t)b << 16; float f; memcpy(&f, &x, 4); return f; }

// ---- small helpers -------------------------------------------------------------------------------------------------------------------
struct Fail { std::string msg; };
[[noreturn]] static void fail(const std::string& m) { throw Fail{m}; }
static std::string fmt(const char* f, ...) __attribute__((format(printf, 1, 2)));
static std::string fmt(const char* f, ...) { char b[1024]; va_list a; va_start(a, f); vsnprintf(b, sizeof b, f, a); va_end(a); return b; }
static void par_for(int n, const std::function<void(int, int)>& f) {   // f(item, worker)
  int nt = std::max(1, std::min(g_threads, n)); std::atomic<int> next(0);
  auto run = [&](int w) { for (int i; (i = next.fetch_add(1)) < n;) f(i, w); };
  std::vector<std::thread> th; for (int w = 1; w < nt; w++) th.emplace_back(run, w);
  run(0); for (auto& t : th) t.join();
}
static bool exists(const std::string& p) { struct stat st; return stat(p.c_str(), &st) == 0; }
static void mkdirs(const std::string& p) {
  for (size_t i = 1; i <= p.size(); i++) if (i == p.size() || p[i] == '/') {
    std::string d = p.substr(0, i); if (mkdir(d.c_str(), 0755) != 0 && errno != EEXIST) fail("cannot create " + d);
  }
}
struct Out {   // NAME.tmp, renamed to NAME by close()
  std::string path, tmp; FILE* f = nullptr; uint64_t n = 0;
  explicit Out(const std::string& p) : path(p), tmp(p + ".tmp") { f = fopen(tmp.c_str(), "wb"); if (!f) fail("cannot write " + tmp); }
  ~Out() { if (f) { fclose(f); unlink(tmp.c_str()); } }
  void put(const void* p, size_t len) { if (len && fwrite(p, 1, len, f) != len) fail("write failed (storage full?) " + tmp); n += len; }
  void zeros(uint64_t len) { static const uint8_t z[65536] = {0}; while (len) { size_t k = (size_t)std::min<uint64_t>(len, sizeof z); put(z, k); len -= k; } }
  void close() {
    if (fflush(f) != 0 || fsync(fileno(f)) != 0) fail("write failed (storage full?) " + tmp);
    if (fclose(f) != 0) { f = nullptr; fail("write failed (storage full?) " + tmp); }
    f = nullptr; if (rename(tmp.c_str(), path.c_str()) != 0) fail("cannot rename " + tmp);
  }
};
static void pread_all(int fd, void* dst, uint64_t len, uint64_t off, const std::string& what) {
  uint8_t* p = (uint8_t*)dst;
  while (len) { ssize_t r = pread(fd, p, (size_t)std::min<uint64_t>(len, 1u << 30), (off_t)off); if (r <= 0) fail("cannot read " + what); p += r; off += r; len -= r; }
}

// ---- just enough JSON (safetensors headers, tokenizer.json) --------------------------------------------------------------------------
struct JP {
  const char* p; const char* e;
  JP(const char* b, size_t n) : p(b), e(b + n) {}
  void ws() { while (p < e && (*p == ' ' || *p == '\n' || *p == '\r' || *p == '\t')) p++; }
  bool eat(char c) { ws(); if (p < e && *p == c) { p++; return true; } return false; }
  void need(char c) { if (!eat(c)) fail(fmt("bad JSON near byte: expected '%c'", c)); }
  static void utf8(std::string& o, uint32_t c) {
    if (c < 0x80) o += (char)c;
    else if (c < 0x800) { o += (char)(0xc0 | (c >> 6)); o += (char)(0x80 | (c & 63)); }
    else if (c < 0x10000) { o += (char)(0xe0 | (c >> 12)); o += (char)(0x80 | ((c >> 6) & 63)); o += (char)(0x80 | (c & 63)); }
    else { o += (char)(0xf0 | (c >> 18)); o += (char)(0x80 | ((c >> 12) & 63)); o += (char)(0x80 | ((c >> 6) & 63)); o += (char)(0x80 | (c & 63)); }
  }
  uint32_t hex4() {
    if (e - p < 4) fail("bad JSON escape");
    uint32_t v = 0;
    for (int i = 0; i < 4; i++) { char c = *p++; v <<= 4; if (c >= '0' && c <= '9') v |= c - '0'; else if (c >= 'a' && c <= 'f') v |= c - 'a' + 10; else if (c >= 'A' && c <= 'F') v |= c - 'A' + 10; else fail("bad JSON escape"); }
    return v;
  }
  std::string str() {
    ws(); if (p >= e || *p != '"') fail("bad JSON: expected a string"); p++; std::string o;
    while (true) {
      if (p >= e) fail("bad JSON: open string");
      char c = *p++;
      if (c == '"') return o;
      if (c != '\\') { o += c; continue; }
      if (p >= e) fail("bad JSON escape");
      char x = *p++;
      switch (x) {
        case '"': o += '"'; break; case '\\': o += '\\'; break; case '/': o += '/'; break; case 'b': o += '\b'; break;
        case 'f': o += '\f'; break; case 'n': o += '\n'; break; case 'r': o += '\r'; break; case 't': o += '\t'; break;
        case 'u': {
          uint32_t c1 = hex4();
          if (c1 >= 0xd800 && c1 < 0xdc00 && e - p >= 6 && p[0] == '\\' && p[1] == 'u') {
            const char* s = p; p += 2; uint32_t c2 = hex4();
            if (c2 >= 0xdc00 && c2 < 0xe000) c1 = 0x10000 + ((c1 - 0xd800) << 10) + (c2 - 0xdc00); else p = s;
          }
          utf8(o, c1); break;
        }
        default: fail("bad JSON escape");
      }
    }
  }
  int64_t integer() {
    ws(); bool neg = eat('-'); int64_t v = 0; bool any = false;
    while (p < e && *p >= '0' && *p <= '9') { v = v * 10 + (*p++ - '0'); any = true; }
    if (!any) fail("bad JSON: expected an integer");
    if (p < e && (*p == '.' || *p == 'e' || *p == 'E')) fail("bad JSON: expected an integer");
    return neg ? -v : v;
  }
  void skip() {
    ws(); if (p >= e) fail("bad JSON: truncated");
    if (*p == '"') { str(); return; }
    if (*p == '{') { p++; if (eat('}')) return; do { str(); need(':'); skip(); } while (eat(',')); need('}'); return; }
    if (*p == '[') { p++; if (eat(']')) return; do skip(); while (eat(',')); need(']'); return; }
    while (p < e && *p != ',' && *p != '}' && *p != ']' && *p != ' ' && *p != '\n' && *p != '\r' && *p != '\t') p++;
  }
  template <class F> void object(F f) { need('{'); if (eat('}')) return; do { std::string k = str(); need(':'); f(k); } while (eat(',')); need('}'); }
  template <class F> void array(F f) { need('['); if (eat(']')) return; do f(); while (eat(',')); need(']'); }
};

// ---- safetensors ----------------------------------------------------------------------------------------------------------------------
struct STensor { std::string dtype; std::vector<int64_t> shape; uint64_t b = 0, e = 0; };
struct ST {
  std::string path; int fd = -1; uint64_t base = 0; std::map<std::string, STensor> t;
  void open(const std::string& p) {
    path = p; fd = ::open(p.c_str(), O_RDONLY); if (fd < 0) fail("missing " + p);
    uint64_t n; pread_all(fd, &n, 8, 0, p); if (n > (256u << 20)) fail("bad safetensors header in " + p);
    std::string h(n, '\0'); pread_all(fd, &h[0], n, 8, p); base = 8 + n;
    JP j(h.data(), h.size());
    j.object([&](const std::string& k) {
      if (k == "__metadata__") { j.skip(); return; }
      STensor s;
      j.object([&](const std::string& f) {
        if (f == "dtype") s.dtype = j.str();
        else if (f == "shape") j.array([&] { s.shape.push_back(j.integer()); });
        else if (f == "data_offsets") { std::vector<int64_t> o; j.array([&] { o.push_back(j.integer()); }); if (o.size() != 2) fail("bad offsets in " + p); s.b = o[0]; s.e = o[1]; }
        else j.skip();
      });
      t[k] = s;
    });
  }
  ~ST() { if (fd >= 0) ::close(fd); }
  const STensor& get(const std::string& k) const { auto i = t.find(k); if (i == t.end()) fail(path.substr(path.rfind('/') + 1) + " has no " + k); return i->second; }
  bool has(const std::string& k) const { return t.count(k) != 0; }
  std::vector<float> f32(const std::string& k) const {   // F32 / F16 / BF16 -> float (exact)
    const STensor& s = get(k); int64_t n = 1; for (int64_t d : s.shape) n *= d;
    int es = s.dtype == "F32" ? 4 : (s.dtype == "F16" || s.dtype == "BF16") ? 2 : 0; if (!es) fail(k + ": unsupported dtype " + s.dtype);
    if ((int64_t)(s.e - s.b) != n * es) fail(k + ": bad size");
    Bytes raw(s.e - s.b); pread_all(fd, raw.data(), raw.size(), base + s.b, path); std::vector<float> v(n);
    for (int64_t i = 0; i < n; i++) {
      if (es == 4) memcpy(&v[i], &raw[i * 4], 4);
      else { uint16_t h; memcpy(&h, &raw[i * 2], 2); v[i] = s.dtype == "F16" ? h2f(h) : bf2f(h); }
    }
    return v;
  }
};

// ---- GGUF (v2 / v3) ------------------------------------------------------------------------------------------------------------------
enum { T_F32 = 0, T_F16 = 1, T_Q4_0 = 2, T_Q4_1 = 3, T_Q5_0 = 6, T_Q5_1 = 7, T_Q8_0 = 8, T_Q4_K = 12, T_Q5_K = 13, T_Q6_K = 14, T_BF16 = 30 };
static bool type_info(int t, int& blk, int& bytes) {
  switch (t) {
    case T_F32: blk = 1; bytes = 4; return true;   case T_F16: case T_BF16: blk = 1; bytes = 2; return true;
    case T_Q4_0: blk = 32; bytes = 18; return true; case T_Q4_1: blk = 32; bytes = 20; return true;
    case T_Q5_0: blk = 32; bytes = 22; return true; case T_Q5_1: blk = 32; bytes = 24; return true;
    case T_Q8_0: blk = 32; bytes = 34; return true; case T_Q4_K: blk = 256; bytes = 144; return true;
    case T_Q5_K: blk = 256; bytes = 176; return true; case T_Q6_K: blk = 256; bytes = 210; return true;
  }
  return false;
}
static const char* type_name(int t) {
  switch (t) { case T_F32: return "F32"; case T_F16: return "F16"; case T_BF16: return "BF16"; case T_Q4_0: return "Q4_0"; case T_Q4_1: return "Q4_1";
    case T_Q5_0: return "Q5_0"; case T_Q5_1: return "Q5_1"; case T_Q8_0: return "Q8_0"; case T_Q4_K: return "Q4_K"; case T_Q5_K: return "Q5_K"; case T_Q6_K: return "Q6_K"; }
  return "unsupported";
}
struct GTensor { std::string name; std::vector<int64_t> ne; int type = 0; uint64_t off = 0; int64_t K() const { return ne[0]; } int64_t N() const { int64_t n = 1; for (size_t i = 1; i < ne.size(); i++) n *= ne[i]; return n; } };
struct GG {
  std::string path; int fd = -1; uint64_t data = 0; std::map<std::string, GTensor> t;
  // buffered header reader
  Bytes buf; uint64_t bufoff = 0, pos = 0;
  void fill(uint64_t need) {
    if (pos >= bufoff && pos + need <= bufoff + buf.size()) return;
    bufoff = pos; buf.assign(std::max<uint64_t>(need, 1u << 20), 0);
    ssize_t r = pread(fd, buf.data(), buf.size(), (off_t)bufoff); if (r < (ssize_t)need) fail("truncated GGUF " + path); buf.resize(r);
  }
  template <class T> T rd() { fill(sizeof(T)); T v; memcpy(&v, &buf[pos - bufoff], sizeof(T)); pos += sizeof(T); return v; }
  std::string rs() { uint64_t n = rd<uint64_t>(); if (n > (1u << 24)) fail("bad GGUF string in " + path); fill(n); std::string s((const char*)&buf[pos - bufoff], n); pos += n; return s; }
  void skipv(uint32_t ty) {
    static const int sz[13] = {1, 1, 2, 2, 4, 4, 4, 1, 0, 0, 8, 8, 8};
    if (ty > 12) fail("bad GGUF value type in " + path);
    if (ty == 8) { uint64_t n = rd<uint64_t>(); pos += n; return; }
    if (ty == 9) { uint32_t et = rd<uint32_t>(); uint64_t n = rd<uint64_t>(); if (et == 8 || et == 9) { for (uint64_t i = 0; i < n; i++) skipv(et); } else { if (et > 12) fail("bad GGUF array in " + path); pos += n * sz[et]; } return; }
    pos += sz[ty];
  }
  void open(const std::string& p) {
    path = p; fd = ::open(p.c_str(), O_RDONLY); if (fd < 0) fail("missing " + p);
    uint32_t magic = rd<uint32_t>(); if (magic != 0x46554747) fail(p + " is not a GGUF file");
    uint32_t ver = rd<uint32_t>(); if (ver < 2 || ver > 3) fail(fmt("GGUF version %u is not supported", ver));
    uint64_t nt = rd<uint64_t>(), nkv = rd<uint64_t>(); uint64_t align = 32;
    for (uint64_t i = 0; i < nkv; i++) {
      std::string k = rs(); uint32_t ty = rd<uint32_t>();
      if (k == "general.alignment" && ty == 4) align = rd<uint32_t>(); else skipv(ty);
    }
    for (uint64_t i = 0; i < nt; i++) {
      GTensor g; g.name = rs(); uint32_t nd = rd<uint32_t>(); if (nd < 1 || nd > 5) fail("bad tensor rank in " + p);
      for (uint32_t d = 0; d < nd; d++) g.ne.push_back((int64_t)rd<uint64_t>());
      g.type = (int)rd<uint32_t>(); g.off = rd<uint64_t>(); t[g.name] = g;
    }
    data = (pos + align - 1) / align * align; buf.clear(); buf.shrink_to_fit();
  }
  ~GG() { if (fd >= 0) ::close(fd); }
  bool has(const std::string& k) const { return t.count(k) != 0; }
  const GTensor& get(const std::string& k) const { auto i = t.find(k); if (i == t.end()) fail(path.substr(path.rfind('/') + 1) + " has no " + k); return i->second; }
  uint64_t nbytes(const GTensor& g) const {
    int blk, by; if (!type_info(g.type, blk, by)) fail(g.name + fmt(": GGUF type %d is not supported", g.type));
    if (g.K() % blk) fail(g.name + ": row not a whole number of blocks");
    return (uint64_t)(g.K() / blk) * by * g.N();
  }
  std::shared_ptr<Bytes> raw(const GTensor& g) const { auto b = std::make_shared<Bytes>(nbytes(g)); pread_all(fd, b->data(), b->size(), data + g.off, g.name); return b; }
};

// ---- dequantisation: ggml's block formats, float32 arithmetic in gguf-py's order (gguf/quants.py) -----------------------------------
static void k_scale_min(const uint8_t* s, int j, int& sc, int& m) {
  if (j < 4) { sc = s[j] & 63; m = s[j + 4] & 63; } else { sc = (s[j + 4] & 0xF) | ((s[j - 4] >> 6) << 4); m = (s[j + 4] >> 4) | ((s[j] >> 6) << 4); }
}
static void dequant_row(int type, const uint8_t* src, int64_t K, float* y) {
  switch (type) {
    case T_F32: memcpy(y, src, K * 4); return;
    case T_F16: for (int64_t i = 0; i < K; i++) y[i] = rd16(src + 2 * i); return;
    case T_BF16: for (int64_t i = 0; i < K; i++) { uint16_t b; memcpy(&b, src + 2 * i, 2); y[i] = bf2f(b); } return;
    case T_Q4_0: for (int64_t b = 0; b < K / 32; b++, src += 18, y += 32) { float d = rd16(src); const uint8_t* q = src + 2;
        for (int j = 0; j < 16; j++) { y[j] = d * (float)((q[j] & 15) - 8); y[j + 16] = d * (float)((q[j] >> 4) - 8); } } return;
    case T_Q4_1: for (int64_t b = 0; b < K / 32; b++, src += 20, y += 32) { float d = rd16(src), m = rd16(src + 2); const uint8_t* q = src + 4;
        for (int j = 0; j < 16; j++) { float a = d * (float)(q[j] & 15), c = d * (float)(q[j] >> 4); y[j] = a + m; y[j + 16] = c + m; } } return;
    case T_Q5_0: for (int64_t b = 0; b < K / 32; b++, src += 22, y += 32) { float d = rd16(src); uint32_t qh; memcpy(&qh, src + 2, 4); const uint8_t* q = src + 6;
        for (int j = 0; j < 16; j++) { int x0 = (q[j] & 15) | (((qh >> j) << 4) & 0x10), x1 = (q[j] >> 4) | ((qh >> (j + 12)) & 0x10); y[j] = d * (float)(x0 - 16); y[j + 16] = d * (float)(x1 - 16); } } return;
    case T_Q5_1: for (int64_t b = 0; b < K / 32; b++, src += 24, y += 32) { float d = rd16(src), m = rd16(src + 2); uint32_t qh; memcpy(&qh, src + 4, 4); const uint8_t* q = src + 8;
        for (int j = 0; j < 16; j++) { int x0 = (q[j] & 15) | (((qh >> j) << 4) & 0x10), x1 = (q[j] >> 4) | ((qh >> (j + 12)) & 0x10); float a = d * (float)x0, c = d * (float)x1; y[j] = a + m; y[j + 16] = c + m; } } return;
    case T_Q8_0: for (int64_t b = 0; b < K / 32; b++, src += 34, y += 32) { float d = rd16(src); for (int j = 0; j < 32; j++) y[j] = (float)(int8_t)src[2 + j] * d; } return;
    case T_Q4_K: case T_Q5_K: {
      const bool five = type == T_Q5_K; const int bs = five ? 176 : 144;
      for (int64_t b = 0; b < K / 256; b++, src += bs, y += 256) {
        float d = rd16(src), dmin = rd16(src + 2); const uint8_t* sc = src + 4; const uint8_t* qh = src + 16; const uint8_t* qs = src + (five ? 48 : 16);
        for (int c = 0; c < 4; c++) for (int h = 0; h < 2; h++) {
          int s, m; k_scale_min(sc, 2 * c + h, s, m); float dl = d * (float)s, ml = dmin * (float)m; const int sub = 2 * c + h;
          for (int l = 0; l < 32; l++) { int q = h ? qs[c * 32 + l] >> 4 : qs[c * 32 + l] & 15; if (five) q |= ((qh[l] >> sub) & 1) << 4; float a = dl * (float)q; y[sub * 32 + l] = a - ml; }
        }
      }
      return;
    }
    case T_Q6_K: for (int64_t b = 0; b < K / 256; b++, src += 210, y += 256) {
        const uint8_t* ql = src; const uint8_t* qh = src + 128; const int8_t* sc = (const int8_t*)(src + 192); float d = rd16(src + 208);
        for (int n = 0; n < 2; n++) for (int l = 0; l < 32; l++) {
          const uint8_t* L = ql + 64 * n; const uint8_t* H = qh + 32 * n; const int8_t* S = sc + 8 * n; float* Y = y + 128 * n; int is = l / 16;
          int q1 = ((L[l] & 15) | (((H[l] >> 0) & 3) << 4)) - 32, q2 = ((L[l + 32] & 15) | (((H[l] >> 2) & 3) << 4)) - 32;
          int q3 = ((L[l] >> 4) | (((H[l] >> 4) & 3) << 4)) - 32, q4 = ((L[l + 32] >> 4) | (((H[l] >> 6) & 3) << 4)) - 32;
          float d1 = d * (float)S[is], d2 = d * (float)S[is + 2], d3 = d * (float)S[is + 4], d4 = d * (float)S[is + 6];
          Y[l] = d1 * (float)q1; Y[l + 32] = d2 * (float)q2; Y[l + 64] = d3 * (float)q3; Y[l + 96] = d4 * (float)q4;
        }
      }
      return;
  }
  fail(fmt("GGUF type %d is not supported", type));
}

// ---- matrices: N output rows of K inputs (torch's [out, in]); the tiles are built from 32 rows (one n-panel) at a time ---------------
struct Mat {
  int64_t N = 0, K = 0;
  virtual ~Mat() {}
  virtual void rows(int64_t r0, int64_t n, float* dst) const = 0;   // n rows of K floats
  virtual bool q4() const { return false; }                         // 4-bit with per-32 scale and min: q4a without loss
  virtual void q4row(int64_t, uint8_t*, float*, float*) const {}     // nibbles [K], scale [K/32], min [K/32]
};
static std::string scale_of(const GG& g, const std::string& name) {   // the tensor holding a matrix's scale, "" for none
  const std::string w = ".weight"; if (name.size() < w.size() || name.compare(name.size() - w.size(), w.size(), w) != 0) return "";
  const std::string b = name.substr(0, name.size() - w.size());
  for (const char* n : {".weight_scale", ".scale_weight"}) if (g.has(b + n)) return b + n;
  return "";
}
struct TMat : Mat {   // a GGUF tensor, or [n] of its rows from [r0] on
  std::shared_ptr<Bytes> raw; int type; uint64_t stride; std::vector<float> scale;   // scale: one a row, multiplied in
  TMat(const GG& g, const std::string& name, int64_t r0 = 0, int64_t n = 0) {
    const GTensor& t = g.get(name); K = t.K(); type = t.type; stride = g.nbytes(t) / t.N(); N = n ? n : t.N();
    raw = std::make_shared<Bytes>((size_t)(stride * N)); pread_all(g.fd, raw->data(), raw->size(), g.data + t.off + stride * r0, name);
    const std::string sc = scale_of(g, name); if (sc.empty()) return;
    const GTensor& s = g.get(sc); std::vector<float> v((size_t)(s.K() * s.N())); auto b = g.raw(s);
    dequant_row(s.type, b->data(), (int64_t)v.size(), v.data());
    scale.resize((size_t)N); for (int64_t i = 0; i < N; i++) scale[i] = v.size() == 1 ? v[0] : v[r0 + i];
  }
  // A matrix or bias of the DiT as the original model scales it: see Model::fp16fix.
  static TMat dit(const GG& g, const std::string& name, bool fixed) {
    TMat m(g, name); if (!fixed) return m;
    auto starts = [&](const char* p) { return name.compare(0, strlen(p), p) == 0; }; auto holds = [&](const char* p) { return name.find(p) != std::string::npos; };
    const bool gates = starts("shared_block_modulation.");
    if (!gates && !starts("video_embedder.") && !starts("text_embedder.proj.") && !(starts("text_embedder.blocks.") && (holds(".proj.") || holds(".ffn_down.")))) return m;
    if (m.scale.empty()) m.scale.assign((size_t)m.N, 1.0f);
    for (int64_t i = 0; i < m.N; i++) { const int64_t c = i * 6 / m.N; if (!gates || c == 2 || c == 5) m.scale[i] *= 16.0f; }
    return m;
  }
  void rows(int64_t r0, int64_t n, float* dst) const override {
    for (int64_t i = 0; i < n; i++) {
      float* y = dst + i * K; dequant_row(type, raw->data() + (r0 + i) * stride, K, y);
      if (!scale.empty()) for (int64_t k = 0; k < K; k++) y[k] *= scale[r0 + i];
    }
  }
  bool q4() const override { return scale.empty() && (type == T_Q4_0 || type == T_Q4_1 || type == T_Q4_K); }
  void q4row(int64_t r, uint8_t* q, float* S, float* M) const override {
    const uint8_t* s = raw->data() + r * stride;
    if (type == T_Q4_0 || type == T_Q4_1) {
      const int bs = type == T_Q4_0 ? 18 : 20;
      for (int64_t b = 0; b < K / 32; b++, s += bs) {
        float d = rd16(s); S[b] = d; M[b] = type == T_Q4_0 ? -8.0f * d : rd16(s + 2); const uint8_t* qs = s + bs - 16;
        for (int j = 0; j < 16; j++) { q[b * 32 + j] = qs[j] & 15; q[b * 32 + 16 + j] = qs[j] >> 4; }
      }
      return;
    }
    for (int64_t b = 0; b < K / 256; b++, s += 144) {   // export_te.q4k_parts
      float d = rd16(s), dmin = rd16(s + 2); const uint8_t* qs = s + 16;
      for (int j = 0; j < 8; j++) { int sc, m; k_scale_min(s + 4, j, sc, m); S[b * 8 + j] = d * (float)sc; M[b * 8 + j] = -(dmin * (float)m); }
      for (int c = 0; c < 4; c++) for (int l = 0; l < 32; l++) { q[b * 256 + c * 64 + l] = qs[c * 32 + l] & 15; q[b * 256 + c * 64 + 32 + l] = qs[c * 32 + l] >> 4; }
    }
  }
};
struct FMat : Mat {   // floats [N][K]
  std::vector<float> v;
  FMat(std::vector<float> d, int64_t n, int64_t k) : v(std::move(d)) { N = n; K = k; if ((int64_t)v.size() != n * k) fail("internal: FMat size"); }
  void rows(int64_t r0, int64_t n, float* dst) const override { memcpy(dst, v.data() + r0 * K, n * K * 4); }
};
struct CatMat : Mat {   // rows of a, then rows of b, ... (np.concatenate(..., 0))
  std::vector<const Mat*> m;
  explicit CatMat(std::vector<const Mat*> parts) : m(std::move(parts)) { K = m[0]->K; for (auto* x : m) { if (x->K != K) fail("internal: CatMat K"); N += x->N; } }
  template <class F> void at(int64_t r, F f) const { for (auto* x : m) { if (r < x->N) { f(x, r); return; } r -= x->N; } }
  void rows(int64_t r0, int64_t n, float* dst) const override { for (int64_t i = 0; i < n; i++) at(r0 + i, [&](const Mat* x, int64_t r) { x->rows(r, 1, dst + i * K); }); }
  bool q4() const override { for (auto* x : m) if (!x->q4()) return false; return true; }
  void q4row(int64_t r, uint8_t* q, float* S, float* M) const override { at(r, [&](const Mat* x, int64_t rr) { x->q4row(rr, q, S, M); }); }
};
struct IlvMat : Mat {   // 32-row blocks interleaved (first half block j, second half block j), the up_gate n-panel interleave
  const Mat* a;
  explicit IlvMat(const Mat* m) : a(m) { N = m->N; K = m->K; if (N % 64) fail("internal: IlvMat N"); }
  int64_t src(int64_t r) const { int64_t p = r / 32, w = r % 32; return ((p & 1) ? N / 2 : 0) + (p / 2) * 32 + w; }
  void rows(int64_t r0, int64_t n, float* dst) const override { for (int64_t i = 0; i < n; i++) a->rows(src(r0 + i), 1, dst + i * K); }
  bool q4() const override { return a->q4(); }
  void q4row(int64_t r, uint8_t* q, float* S, float* M) const override { a->q4row(src(r), q, S, M); }
};
struct BiasMat : Mat {   // export_moss.bias_lora: the "LoRA B" whose column 0 is the bias, K = 128
  std::vector<float> b;
  explicit BiasMat(std::vector<float> v) : b(std::move(v)) { N = (int64_t)b.size(); K = 128; }
  void rows(int64_t r0, int64_t n, float* dst) const override { memset(dst, 0, n * K * 4); for (int64_t i = 0; i < n; i++) dst[i * K] = b[r0 + i]; }
};

// ---- HexAnima tile records ----------------------------------------------------------------------------------------------------------
// q8 (export_all_q8.q8tiles): 1152 B per 32x32 tile = 64 halfwords of scale (halfword l = column l/2) + 1024 B offset-binary int8 in
// the h16 tile order [16][32][2] (input row 2i+e, column c at byte (i*32+c)*2+e). Inputs are fp16-rounded first (wt16).
static const int Q8 = 1152, Q4A = 768;
static void tile_q8(const float* rows, int64_t ld, int64_t k0, uint8_t* rec) {   // rows: 32 output rows (fp16-rounded), stride ld
  float sf[32];
  for (int c = 0; c < 32; c++) {
    float mx = 0; const float* r = rows + c * ld + k0; for (int i = 0; i < 32; i++) mx = std::max(mx, std::fabs(r[i]));
    float s = mx / 127.0f; uint16_t h = s < 6.2e-5f ? f2h(6.2e-5f) : f2h(s); sf[c] = h2f(h);
    memcpy(rec + 4 * c, &h, 2); memcpy(rec + 4 * c + 2, &h, 2);
  }
  for (int i = 0; i < 16; i++) for (int c = 0; c < 32; c++) for (int e = 0; e < 2; e++) {
    float v = nearbyintf(rows[c * ld + k0 + 2 * i + e] / sf[c]); v = std::min(127.0f, std::max(-127.0f, v));
    rec[128 + (i * 32 + c) * 2 + e] = (uint8_t)((int)v + 128);
  }
}
// q4a (export_te.q4a_tiles): 768 B = 64 halfwords scale + 64 halfwords min (halfword l = column l/2) + 512 B nibbles: halfword
// position p of the h16 tile order goes to byte (p/256)*128 + p%128, low nibble if p%256 < 128 else high. value = nibble*scale + min.
static void tile_q4a(const uint8_t* q, const float* S, const float* M, int64_t K, int64_t k, uint8_t* rec) {   // q [32][K], S/M [32][K/32]
  const int64_t kb = K / 32;
  for (int c = 0; c < 32; c++) {
    uint16_t s = f2h(S[c * kb + k]), m = f2h(M[c * kb + k]);
    memcpy(rec + 4 * c, &s, 2); memcpy(rec + 4 * c + 2, &s, 2); memcpy(rec + 128 + 4 * c, &m, 2); memcpy(rec + 128 + 4 * c + 2, &m, 2);
  }
  memset(rec + 256, 0, 512);
  for (int i = 0; i < 16; i++) for (int c = 0; c < 32; c++) for (int e = 0; e < 2; e++) {
    int p = (i * 32 + c) * 2 + e, w = p % 256; uint8_t v = q[c * K + k * 32 + 2 * i + e];
    if (w < 128) rec[256 + (p / 256) * 128 + w] |= v; else rec[256 + (p / 256) * 128 + w - 128] |= (uint8_t)(v << 4);
  }
}
// A matrix as tiles [nb][kb(+4)]: q8 records with the LoRA "B rows" (lo, K = 128) as 4 extra K tiles per n-panel, or q4a records.
static uint64_t mat_bytes(const Mat& m, bool lora, bool q4a) { return (uint64_t)(m.N / 32) * (m.K / 32 + (lora ? 4 : 0)) * (q4a ? Q4A : Q8); }
static Bytes tiles(const Mat& m, const Mat* lo, bool q4a) {
  if (m.N % 32 || m.K % 32) fail("internal: matrix not a multiple of 32");
  const int64_t nb = m.N / 32, kb = m.K / 32, kbp = kb + (lo ? 4 : 0), rec = q4a ? Q4A : Q8;
  Bytes out((size_t)(nb * kbp * rec));
  struct WB { std::vector<float> f, l, S, M; std::vector<uint8_t> q; };
  std::vector<WB> wb(g_threads);
  par_for((int)nb, [&](int p, int w) {
    WB& b = wb[w]; uint8_t* dst = out.data() + (size_t)p * kbp * rec;
    if (q4a) {
      b.q.resize(32 * m.K); b.S.resize(32 * kb); b.M.resize(32 * kb);
      for (int r = 0; r < 32; r++) m.q4row(p * 32 + r, &b.q[r * m.K], &b.S[r * kb], &b.M[r * kb]);
      for (int64_t k = 0; k < kb; k++) tile_q4a(b.q.data(), b.S.data(), b.M.data(), m.K, k, dst + k * rec);
      return;
    }
    b.f.resize(32 * m.K); m.rows(p * 32, 32, b.f.data()); for (float& v : b.f) v = h2f(f2h(v));
    for (int64_t k = 0; k < kb; k++) tile_q8(b.f.data(), m.K, k * 32, dst + k * rec);
    if (lo) {
      b.l.resize(32 * 128); lo->rows(p * 32, 32, b.l.data()); for (float& v : b.l) v = h2f(f2h(v));
      for (int k = 0; k < 4; k++) tile_q8(b.l.data(), 128, k * 32, dst + (kb + k) * rec);
    }
  });
  return out;
}

// ---- the model directory -------------------------------------------------------------------------------------------------------------
static std::string lora_key(int block, int j) { static const char* n[6] = {"q", "k", "v", "o", "ffn_up_gate", "ffn_down"}; return fmt("diffusion_model.layers.%d.proj.%s.", block, n[j]); }
static void check_lora(const ST& lora, int block) {
  for (int j = 0; j < 6; j++) {
    const std::string k = lora_key(block, j); const int64_t in = j == 5 ? 8192 : 3072, out = j == 4 ? 16384 : 3072;
    if (lora.get(k + "lora_down.weight").shape != std::vector<int64_t>{128, in}) fail(k + "lora_down.weight: the turbo slot takes rank 128");
    if (lora.get(k + "lora_up.weight").shape != std::vector<int64_t>{out, 128}) fail(k + "lora_up.weight has the wrong shape");
    lora.get(k + "alpha");
  }
}
struct Model {
  std::string dir; GG dit, llm; ST lora, temb, ds, vae; int blocks = 0, layers = 0, steps = 0; double strength = 0.7;
  void open(const std::string& d) {
    dir = d; dit.open(d + "/dit.gguf"); llm.open(d + "/llm.gguf");
    lora.open(d + "/lora_latest.safetensors"); temb.open(d + "/time_embedding.safetensors"); ds.open(d + "/dataspace.safetensors"); vae.open(d + "/vae.safetensors");
    if (!exists(d + "/tokenizer.json")) fail("missing " + d + "/tokenizer.json");
    {   // an import's names, without the prefix
      const std::string pre = "model.diffusion_model."; std::map<std::string, GTensor> t;
      for (auto& e : dit.t) { const bool has = e.first.compare(0, pre.size(), pre) == 0; if (!t.emplace(has ? e.first.substr(pre.size()) : e.first, e.second).second) fail("dit.gguf holds " + e.first + " twice"); }
      dit.t.swap(t);
    }
    while (dit.has(fmt("layers.%d.proj.q.weight", blocks)) || fused(blocks)) blocks++;
    while (llm.has(fmt("blk.%d.attn_norm.weight", layers))) layers++;
    const bool any = getenv("MOSSCONV_ANY") != nullptr;   // golden tests: fewer blocks / layers
    if (!any && blocks != 42) fail(fmt("dit.gguf has %d blocks, MOSS-Image has 42", blocks));
    if (!any && layers != 32) fail(fmt("llm.gguf has %d layers, Qwen3.5-9B has 32", layers));
    if (blocks < 1 || layers < 1) fail("no blocks or layers found");
    // shapes mossrun's kernels are built for (ne order: [in, out])
    auto shp = [](const GG& g, const std::string& n, std::vector<int64_t> want) {
      const GTensor& t = g.get(n); int b, by;
      if (t.ne != want) { std::string s; for (auto x : t.ne) s += fmt(" %lld", (long long)x); fail(n + " has shape" + s); }
      if (!type_info(t.type, b, by)) fail(n + fmt(": GGUF type %d is not supported", t.type));
    };
    for (auto& e : dit.t) {   // a scale of a form not known here would leave the weights silently wrong: refused
      const std::string& n = e.first; const size_t d = n.rfind('.'); if (d == std::string::npos) continue;
      const std::string l = n.substr(d); if (l != ".weight_scale" && l != ".scale_weight") continue;
      const std::string w = n.substr(0, d) + ".weight"; if (!dit.has(w)) fail(n + " has no weight beside it");
      if (scale_of(dit, w) != n) fail(w + " has two scales");
      const GTensor& s = e.second; const int64_t c = s.K() * s.N(), rows = dit.get(w).N();
      if (s.type != T_F32 && s.type != T_F16 && s.type != T_BF16) fail(n + fmt(" has GGUF type %d, which is not read as a scale", s.type));
      if (c != 1 && c != rows) fail(n + fmt(" has %lld values for %lld rows", (long long)c, (long long)rows));
    }
    for (int i = 0; i < blocks; i++) {
      std::string p = fmt("layers.%d.", i);
      if (fused(i)) shp(dit, p + "proj.qkv.weight", {3072, 9216});
      else for (const char* n : {"q", "k", "v"}) shp(dit, p + "proj." + n + ".weight", {3072, 3072});
      shp(dit, p + "proj.o.weight", {3072, 3072});
      shp(dit, p + "proj.ffn_up_gate.weight", {3072, 16384}); shp(dit, p + "proj.ffn_down.weight", {8192, 3072});
      shp(dit, p + "q_norm.weight", {128}); shp(dit, p + "k_norm.weight", {128}); shp(dit, p + "norm1.weight", {3072}); shp(dit, p + "norm2.weight", {3072});
      check_lora(lora, i);
    }
    for (int i = 0; i < 2; i++) {
      std::string p = fmt("text_embedder.blocks.%d.", i);
      shp(dit, p + "qkv.weight", {3072, 9216}); shp(dit, p + "qkv.bias", {9216}); shp(dit, p + "proj.weight", {3072, 3072}); shp(dit, p + "proj.bias", {3072});
      shp(dit, p + "ffn_up.weight", {3072, 8192}); shp(dit, p + "ffn_gate.weight", {3072, 8192}); shp(dit, p + "ffn_down.weight", {8192, 3072});
      shp(dit, p + "ffn_up.bias", {8192}); shp(dit, p + "ffn_gate.bias", {8192}); shp(dit, p + "ffn_down.bias", {3072});
      shp(dit, p + "q_norm.weight", {128}); shp(dit, p + "k_norm.weight", {128}); shp(dit, p + "norm1.weight", {3072}); shp(dit, p + "norm2.weight", {3072});
    }
    shp(dit, "text_embedder.proj.weight", {4096, 3072}); shp(dit, "text_embedder.proj.bias", {3072});
    shp(dit, "video_embedder.weight", {128, 3072}); shp(dit, "video_embedder.bias", {3072});
    shp(dit, "shared_block_modulation.weight", {3072, 18432}); shp(dit, "video_head_modulation.weight", {3072, 6144});
    shp(dit, "final_linear_video.weight", {3072, 128}); shp(dit, "final_norm_video.weight", {3072});
    if (dit.has("rope.bands")) shp(dit, "rope.bands", {16});
    find_fix();
    for (int i = 0; i < layers; i++) {
      std::string p = fmt("blk.%d.", i);
      shp(llm, p + "attn_norm.weight", {4096}); shp(llm, p + "post_attention_norm.weight", {4096});
      shp(llm, p + "ffn_gate.weight", {4096, 12288}); shp(llm, p + "ffn_up.weight", {4096, 12288}); shp(llm, p + "ffn_down.weight", {12288, 4096});
      if (llm.has(p + "attn_qkv.weight")) {
        shp(llm, p + "attn_qkv.weight", {4096, 8192}); shp(llm, p + "attn_gate.weight", {4096, 4096}); shp(llm, p + "ssm_alpha.weight", {4096, 32});
        shp(llm, p + "ssm_beta.weight", {4096, 32}); shp(llm, p + "ssm_out.weight", {4096, 4096}); shp(llm, p + "ssm_conv1d.weight", {4, 8192});
        shp(llm, p + "ssm_a", {32}); shp(llm, p + "ssm_dt.bias", {32}); shp(llm, p + "ssm_norm.weight", {128});
      } else {
        shp(llm, p + "attn_q.weight", {4096, 8192}); shp(llm, p + "attn_k.weight", {4096, 1024}); shp(llm, p + "attn_v.weight", {4096, 1024});
        shp(llm, p + "attn_output.weight", {4096, 4096}); shp(llm, p + "attn_q_norm.weight", {256}); shp(llm, p + "attn_k_norm.weight", {256});
      }
    }
    shp(llm, "output_norm.weight", {4096});
    const GTensor& e = llm.get("token_embd.weight");
    if (e.ne.size() != 2 || e.ne[0] != 4096 || (e.type != T_Q4_0 && e.type != T_Q4_K)) fail(fmt("token_embd.weight must be Q4_0 or Q4_K, 4096 wide (is %s)", type_name(e.type)));
    for (const char* n : {"time_embedding.0.weight", "time_embedding.0.bias", "time_embedding.2.weight", "time_embedding.2.bias", "shared_block_modulation.bias", "video_head_modulation.bias"}) temb.get(n);
    if (temb.get("time_embedding.0.weight").shape != std::vector<int64_t>{3072, 256} || temb.get("time_embedding.2.weight").shape != std::vector<int64_t>{3072, 3072}) fail("time_embedding.safetensors has the wrong shapes");
    if (ds.get("latent_mix.Q").shape != std::vector<int64_t>{128, 128}) fail("dataspace.safetensors: latent_mix.Q has the wrong shape");
    const STensor& sc = ds.get("step_codes"); if (sc.shape.size() != 1 || sc.shape[0] < 1 || sc.shape[0] > 64) fail("dataspace.safetensors: bad step_codes"); steps = (int)sc.shape[0];
    if (vae.get("bn.running_mean").shape != std::vector<int64_t>{128} || vae.get("bn.running_var").shape != std::vector<int64_t>{128}) fail("vae.safetensors has no 128-channel bn statistics");
  }
  // Some 16-bit checkpoints (kohakumoss_fp16_fix) keep the blocks' running sum at 1/16, so that it fits fp16: both embedders, the refiner's two
  // output matrices and the two gates of shared_block_modulation are stored at 1/16. HexAnima's runner works at the original scale and the time path
  // here is lodestones', so they are multiplied back (export_moss_orig.py's SW.fix). Not every such file says so, and a GGUF made from one never
  // does: it is told by the gates' own bias, whose size beside the shifts' and scales' is GATES in the model and hardly moves in a fine-tune.
  bool fp16fix = false;
  void find_fix() {
    const char* n = "shared_block_modulation.bias"; if (!dit.has(n)) return;   // lodestones' replaces it; without one there is nothing to tell by
    TMat m(dit, n); std::vector<float> v((size_t)(m.N * m.K)); m.rows(0, m.N, v.data()); if (v.size() != 18432) fail(std::string(n) + " has the wrong shape");
    double e[6] = {0}; for (size_t i = 0; i < v.size(); i++) e[i / 3072] += (double)v[i] * v[i];
    const double GATES = 1.2522, r = std::pow(e[2] * e[5] / (e[1] * e[4]), 0.25) / GATES;
    if (r > 0.5 && r < 2) return;
    if (r > 0.5 / 16 && r < 2.0 / 16) { fp16fix = true; return; }
    fail(fmt("shared_block_modulation: the gates are stored at %.3g times the model's scale, which is not known here", r));
  }
  TMat dmat(const std::string& n) const { return TMat::dit(dit, n, fp16fix); }
  std::vector<float> dvec(const std::string& n) const { TMat m = dmat(n); std::vector<float> v((size_t)(m.N * m.K)); m.rows(0, m.N, v.data()); return v; }
  bool fused(int i) const { return dit.has(fmt("layers.%d.proj.qkv.weight", i)); }
  TMat proj(int i, int j) const {   // q, k, v, o, ffn_up_gate, ffn_down of a block; fused, the first three are thirds of qkv
    static const char* const names[6] = {"q", "k", "v", "o", "ffn_up_gate", "ffn_down"}; const std::string p = fmt("layers.%d.proj.", i);
    return j < 3 && fused(i) ? TMat(dit, p + "qkv.weight", j * 3072, 3072) : TMat(dit, p + names[j] + ".weight");
  }
  bool delta(int i) const { return llm.has(fmt("blk.%d.attn_qkv.weight", i)); }
  bool q4(const std::string& n) const { int t = llm.get(n).type; return t == T_Q4_0 || t == T_Q4_1 || t == T_Q4_K; }
};

// ---- glue.bin (export_glue.py): "MGL1", int32 n, n x {char name[40]; int32 dtype (0 f32, 1 f16); int32 nd; int32 dims[3]; int64 off;
// int64 bytes}, data 128-byte aligned, the file ends where the last tensor ends --------------------------------------------------------
struct GlueT { std::string name; int dt; std::vector<int64_t> dims; std::function<void(Out&)> write; uint64_t bytes; };
static std::vector<int64_t> torch_shape(const GTensor& t) { std::vector<int64_t> s(t.ne.rbegin(), t.ne.rend()); return s; }
// MOSS-Image's own rope.bands, 10^(-i/4), bit for bit as the model publishes them: the same in every fine-tune, and most leave them out.
static const uint32_t ROPE_BANDS[16] = {0x3f800000, 0x3f0ff59a, 0x3ea1e89b, 0x3e361887, 0x3dcccccd, 0x3d6655c2, 0x3d0186e3, 0x3c91ad39, 0x3c23d70a, 0x3bb8449c, 0x3b4f3e38, 0x3ae91528, 0x3a83126f, 0x3a136a16, 0x39a5cb60, 0x393a7753};
static std::vector<GlueT> glue_list(const Model& M) {
  std::vector<GlueT> T;
  auto gg = [&](const char* n, int dt) {   // a DiT GGUF tensor as f32 (0) or f16 (1), streamed 32 rows at a time
    const GTensor& t = M.dit.get(n); std::vector<int64_t> sh = torch_shape(t); uint64_t cnt = t.K() * t.N();
    T.push_back({n, dt, sh, [&M, n, dt](Out& o) {
      TMat m = M.dmat(n); std::vector<float> f; std::vector<uint16_t> h;
      for (int64_t r = 0; r < m.N; r += 32) { int64_t k = std::min<int64_t>(32, m.N - r); f.resize(k * m.K); m.rows(r, k, f.data());
        if (dt == 0) o.put(f.data(), f.size() * 4); else { h.resize(f.size()); for (size_t i = 0; i < f.size(); i++) h[i] = f2h(f[i]); o.put(h.data(), h.size() * 2); } }
    }, cnt * (dt ? 2 : 4)});
  };
  auto st = [&](const ST& s, const char* n, const char* as) {   // a safetensors tensor as f32
    const STensor& t = s.get(n); uint64_t cnt = 1; for (auto d : t.shape) cnt *= d;
    T.push_back({as, 0, t.shape, [&s, n](Out& o) { std::vector<float> v = s.f32(n); o.put(v.data(), v.size() * 4); }, cnt * 4});
  };
  gg("video_embedder.weight", 0); gg("video_embedder.bias", 0);
  for (const char* n : {"time_embedding.0.weight", "time_embedding.0.bias", "time_embedding.2.weight", "time_embedding.2.bias"}) st(M.temb, n, n);
  gg("shared_block_modulation.weight", 1); st(M.temb, "shared_block_modulation.bias", "shared_block_modulation.bias");
  gg("video_head_modulation.weight", 1); st(M.temb, "video_head_modulation.bias", "video_head_modulation.bias");
  gg("final_linear_video.weight", 0); gg("final_norm_video.weight", 0);
  st(M.ds, "latent_mix.Q", "latent_mix.Q"); st(M.ds, "step_codes", "step_codes"); 
  if (M.dit.has("rope.bands")) gg("rope.bands", 0);
  else T.push_back({"rope.bands", 0, {16}, [](Out& o) { o.put(ROPE_BANDS, sizeof ROPE_BANDS); }, sizeof ROPE_BANDS});
  st(M.vae, "bn.running_mean", "bn.mean"); st(M.vae, "bn.running_var", "bn.var");
  return T;
}
static uint64_t glue_size(const Model& M) {
  auto T = glue_list(M); uint64_t off = (8 + T.size() * 76 + 127) / 128 * 128, end = off;
  for (auto& t : T) { end = off + t.bytes; off = (end + 127) / 128 * 128; }
  return end;
}
static void write_glue(const Model& M, const std::string& path) {
  auto T = glue_list(M); Out o(path);
  uint64_t off = (8 + T.size() * 76 + 127) / 128 * 128; std::vector<uint64_t> offs;
  o.put("MGL1", 4); int32_t n = (int32_t)T.size(); o.put(&n, 4);
  for (auto& t : T) {
    uint8_t e[76] = {0}; if (t.name.size() > 40) fail("internal: glue name"); memcpy(e, t.name.data(), t.name.size());
    int32_t v[5] = {t.dt, (int32_t)t.dims.size(), 1, 1, 1}; for (size_t i = 0; i < t.dims.size() && i < 3; i++) v[2 + i] = (int32_t)t.dims[i];
    memcpy(e + 40, v, 20); int64_t ob[2] = {(int64_t)off, (int64_t)t.bytes}; memcpy(e + 60, ob, 16); o.put(e, 76);
    offs.push_back(off); off = (off + t.bytes + 127) / 128 * 128;
  }
  for (size_t i = 0; i < T.size(); i++) {
    o.zeros(offs[i] - o.n); uint64_t before = o.n; T[i].write(o);
    if (o.n - before != T[i].bytes) fail("internal: glue tensor size " + T[i].name);
  }
  o.close();
}

// ---- te/teNN.bin (export_te.pack_te_layer): int32 off[8], fmt[8] (1 q8, 2 q4a), nb[8], kb[8], voff; zero pad to 4096; matrices; f32 vectors
struct TeMat { const Mat* m = nullptr; bool q4a = false; };
static void te_mats(const Model& M, int i, std::vector<TeMat>& mats, std::vector<std::unique_ptr<Mat>>& keep, bool load) {
  // load == false: shapes only (sizes for the disk check), nothing is read
  const GG& g = M.llm; std::string p = fmt("blk.%d.", i);
  struct Shape : Mat { Shape(int64_t n, int64_t k) { N = n; K = k; } void rows(int64_t, int64_t, float*) const override {} };
  auto ten = [&](const std::string& n) -> const Mat* {
    if (!load) { const GTensor& t = g.get(n); keep.emplace_back(new Shape(t.N(), t.K())); } else keep.emplace_back(new TMat(g, n));
    return keep.back().get();
  };
  auto single = [&](const std::string& n) { TeMat t; t.m = ten(n); t.q4a = M.q4(n); mats.push_back(std::move(t)); };
  auto cat_q8 = [&](const std::string& a, const std::string& b) {
    const Mat* x = ten(a); const Mat* y = ten(b); keep.emplace_back(new CatMat({x, y})); TeMat t; t.m = keep.back().get(); t.q4a = false; mats.push_back(std::move(t));
  };
  if (M.delta(i)) { single(p + "attn_qkv.weight"); single(p + "attn_gate.weight"); cat_q8(p + "ssm_alpha.weight", p + "ssm_beta.weight"); single(p + "ssm_out.weight"); }
  else { single(p + "attn_q.weight"); cat_q8(p + "attn_k.weight", p + "attn_v.weight"); single(p + "attn_output.weight"); }
  {   // pack_gu: gate and up interleaved per 32 rows (gate block j, up block j); q4a only when both are 4-bit
    const Mat* ga = ten(p + "ffn_gate.weight"); const Mat* up = ten(p + "ffn_up.weight");
    keep.emplace_back(new CatMat({ga, up})); const Mat* c = keep.back().get(); keep.emplace_back(new IlvMat(c));
    TeMat t; t.m = keep.back().get(); t.q4a = M.q4(p + "ffn_gate.weight") && M.q4(p + "ffn_up.weight") && M.llm.get(p + "ffn_gate.weight").type == M.llm.get(p + "ffn_up.weight").type;
    mats.push_back(std::move(t));
  }
  single(p + "ffn_down.weight");
}
static std::vector<std::string> te_vec_names(const Model& M, int i) {
  std::string p = fmt("blk.%d.", i); std::vector<std::string> v = {p + "attn_norm.weight", p + "post_attention_norm.weight"};
  if (M.delta(i)) { v.push_back(p + "ssm_conv1d.weight"); v.push_back(p + "ssm_a"); v.push_back(p + "ssm_dt.bias"); v.push_back(p + "ssm_norm.weight"); }
  else { v.push_back(p + "attn_q_norm.weight"); v.push_back(p + "attn_k_norm.weight"); }
  return v;
}
static uint64_t te_size(const Model& M, int i) {
  std::vector<TeMat> mats; std::vector<std::unique_ptr<Mat>> keep; te_mats(M, i, mats, keep, false);
  uint64_t n = 4096; for (auto& t : mats) n += mat_bytes(*t.m, false, t.q4a);
  for (auto& v : te_vec_names(M, i)) { const GTensor& t = M.llm.get(v); n += t.K() * t.N() * 4; }
  return n;
}
static std::vector<float> gfloats(const GG& g, const std::string& n) { TMat m(g, n); std::vector<float> v(m.N * m.K); m.rows(0, m.N, v.data()); return v; }
static void write_te(const Model& M, int i, const std::string& path) {
  std::vector<TeMat> mats; std::vector<std::unique_ptr<Mat>> keep; te_mats(M, i, mats, keep, true);
  int32_t h[33] = {0}; uint64_t off = 4096;
  for (size_t j = 0; j < mats.size(); j++) { h[j] = (int32_t)off; h[8 + j] = mats[j].q4a ? 2 : 1; h[16 + j] = (int32_t)(mats[j].m->N / 32); h[24 + j] = (int32_t)(mats[j].m->K / 32); off += mat_bytes(*mats[j].m, false, mats[j].q4a); }
  h[32] = (int32_t)off;
  Out o(path); o.put(h, sizeof h); o.zeros(4096 - sizeof h);
  for (auto& t : mats) { Bytes b = tiles(*t.m, nullptr, t.q4a); o.put(b.data(), b.size()); }
  for (auto& n : te_vec_names(M, i)) {
    std::vector<float> v = gfloats(M.llm, n);
    if (n.find("ssm_conv1d") != std::string::npos) {   // torch [8192][4] -> .T -> [4][8192]
      const GTensor& t = M.llm.get(n); const int64_t a = t.K(), b = t.N(); std::vector<float> tr(v.size());
      for (int64_t c = 0; c < b; c++) for (int64_t j = 0; j < a; j++) tr[j * b + c] = v[c * a + j];
      v.swap(tr);
    }
    o.put(v.data(), v.size() * 4);
  }
  if (o.n != te_size(M, i)) fail("internal: te size");
  o.close();
}
static void write_te_final(const Model& M, const std::string& path) {   // te32.bin: output_norm f32, padded to 16384 B
  std::vector<float> v = gfloats(M.llm, "output_norm.weight"); Out o(path); o.put(v.data(), v.size() * 4); o.zeros(16384 - v.size() * 4); o.close();
}

// ---- dit/blkNN.bin and ref/*.bin (export_moss.py), 135,397,376 B each ---------------------------------------------------------------
static const uint64_t PACK = 135397376, W_AQKV = 131973120, W_GAIN = 135364608;
static void put_gain(Out& o, const GG& g, const std::string& p) {   // q gain / sqrt(128) (numpy 2: float64 then float32), k gain, norm1, norm2
  std::vector<float> gain;
  for (float x : gfloats(g, p + "q_norm.weight")) gain.push_back((float)((double)x / std::sqrt(128.0)));
  for (const char* n : {"k_norm.weight", "norm1.weight", "norm2.weight"}) { auto v = gfloats(g, p + n); gain.insert(gain.end(), v.begin(), v.end()); }
  o.put(gain.data(), gain.size() * 4); o.zeros(8192 * 4 - gain.size() * 4);
}
// The speed-up LoRA's two halves are stored apart as q8 tiles, and B's columns are so small (0.02 of the scale floor of 6.2e-5) that 5 to 27 % of the
// product was lost. B times 8 and A through 8 is the same product and loses 1 to 4 % (30 of lora_latest's 252 pairs, at 0.7). A power of two: exact.
static const float LORA_SHIFT = 8;
static const int64_t W_K[6] = {3072, 3072, 3072, 3072, 3072, 8192}, W_N[6] = {3072, 3072, 3072, 3072, 16384, 3072};
struct Lora6 {   // one block's speed-up as the pack holds it: B scaled by alpha/rank*strength as float32 (torch's scalar multiply)
  std::vector<float> A[6]; std::unique_ptr<Mat> B[6];
  Lora6(const ST& f, int i, double strength) {
    for (int j = 0; j < 6; j++) {
      std::string k = lora_key(i, j); std::vector<float> al = f.f32(k + "alpha"); if (al.size() != 1) fail(k + "alpha is not a scalar");
      A[j] = f.f32(k + "lora_down.weight"); for (float& x : A[j]) x /= LORA_SHIFT;
      std::vector<float> b = f.f32(k + "lora_up.weight"); const float s = (float)((double)al[0] / 128.0 * strength); for (float& x : b) x = s * x * LORA_SHIFT;
      B[j].reset(new FMat(std::move(b), W_N[j], 128));
    }
  }
  Bytes a_tiles() const {   // A_qkv [in][384] = lora_down q, k, v as rows; then A_o, A_up_gate, A_down (no strength: make_lora8.py scales B only)
    FMat q(A[0], 128, W_K[0]), k(A[1], 128, W_K[1]), v(A[2], 128, W_K[2]); CatMat c({&q, &k, &v}); Bytes t = tiles(c, nullptr, false);
    for (int j = 3; j < 6; j++) { FMat a(A[j], 128, W_K[j]); Bytes u = tiles(a, nullptr, false); t.insert(t.end(), u.begin(), u.end()); }
    return t;
  }
};
static void write_block(const Model& M, int i, const std::string& path) {
  const std::string p = fmt("layers.%d.", i); Out o(path); Lora6 l(M.lora, i, M.strength);
  for (int j = 0; j < 6; j++) {
    TMat w = M.proj(i, j); Bytes t;
    if (j == 4) { IlvMat wi(&w), bi(l.B[j].get()); t = tiles(wi, &bi, false); } else t = tiles(w, l.B[j].get(), false);
    o.put(t.data(), t.size());
  }
  if (o.n != W_AQKV) fail("internal: block layout");
  { Bytes t = l.a_tiles(); o.put(t.data(), t.size()); }
  if (o.n != W_GAIN) fail("internal: block layout");
  put_gain(o, M.dit, p);
  if (o.n != PACK) fail("internal: block size");
  o.close();
}
static void pwrite_all(int fd, const void* src, uint64_t len, uint64_t off, const std::string& what) {
  const char* p = (const char*)src;
  while (len) { ssize_t r = pwrite(fd, p, len, off); if (r < 0 && errno == EINTR) continue; if (r <= 0) fail("cannot write " + what + ": " + strerror(errno)); p += r; len -= r; off += r; }
}
// The speed-up of a finished block once more, at another strength: the bytes write_block gives, 8 MB of the 135, in place.
static void rewrite_lora(const ST& lora, int i, double strength, const std::string& path) {
  Lora6 l(lora, i, strength); int fd = ::open(path.c_str(), O_WRONLY); if (fd < 0) fail("cannot open " + path);
  try {
    uint64_t off = 0;
    for (int j = 0; j < 6; j++) {
      const uint64_t kb = W_K[j] / 32, nb = W_N[j] / 32; Bytes t;
      if (j == 4) { IlvMat bi(l.B[j].get()); t = tiles(bi, nullptr, false); } else t = tiles(*l.B[j], nullptr, false);
      for (uint64_t n = 0; n < nb; n++) pwrite_all(fd, t.data() + n * 4 * Q8, 4 * Q8, off + (n * (kb + 4) + kb) * Q8, path);
      off += nb * (kb + 4) * Q8;
    }
    Bytes t = l.a_tiles(); if (off != W_AQKV || off + t.size() != W_GAIN) fail("internal: block layout");
    pwrite_all(fd, t.data(), t.size(), off, path); if (fsync(fd)) fail("cannot write " + path);
  } catch (...) { ::close(fd); throw; }
  ::close(fd);
}
static void write_refiner(const Model& M, int i, const std::string& path) {   // export_moss.pack_refiner: biases ride as LoRA row 0
  const std::string p = fmt("text_embedder.blocks.%d.", i); Out o(path);
  {
    TMat qkv(M.dit, p + "qkv.weight"); std::vector<float> qb = gfloats(M.dit, p + "qkv.bias");
    for (int j = 0; j < 3; j++) {
      std::vector<float> w((size_t)3072 * 3072); qkv.rows(j * 3072, 3072, w.data()); FMat part(std::move(w), 3072, 3072);
      BiasMat b(std::vector<float>(qb.begin() + j * 3072, qb.begin() + (j + 1) * 3072)); Bytes t = tiles(part, &b, false); o.put(t.data(), t.size());
    }
  }
  { TMat w = M.dmat(p + "proj.weight"); BiasMat b(M.dvec(p + "proj.bias")); Bytes t = tiles(w, &b, false); o.put(t.data(), t.size()); }
  {
    TMat up(M.dit, p + "ffn_up.weight"), ga(M.dit, p + "ffn_gate.weight"); CatMat c({&up, &ga}); IlvMat ci(&c);
    std::vector<float> bb = gfloats(M.dit, p + "ffn_up.bias"), bg = gfloats(M.dit, p + "ffn_gate.bias"); bb.insert(bb.end(), bg.begin(), bg.end());
    BiasMat b(std::move(bb)); IlvMat bi(&b); Bytes t = tiles(ci, &bi, false); o.put(t.data(), t.size());
  }
  { TMat w = M.dmat(p + "ffn_down.weight"); BiasMat b(M.dvec(p + "ffn_down.bias")); Bytes t = tiles(w, &b, false); o.put(t.data(), t.size()); }
  if (o.n != W_AQKV) fail("internal: refiner layout");
  o.zeros(1327104 + 442368 + 442368 + 1179648); put_gain(o, M.dit, p);
  if (o.n != PACK) fail("internal: refiner size");
  o.close();
}
static void write_proj(const Model& M, const std::string& path) {   // export_moss.pack_proj: 4096 -> 3072 + bias, padded to a block pack
  TMat w = M.dmat("text_embedder.proj.weight"); BiasMat b(M.dvec("text_embedder.proj.bias")); Bytes t = tiles(w, &b, false);
  if (t.size() != (size_t)96 * 132 * Q8) fail("internal: proj size");
  Out o(path); o.put(t.data(), t.size()); o.zeros(PACK - t.size()); o.close();
}

// ---- embedding rows: the GGUF's token_embd bytes as they are (mossrun reads one 2,304 B row per token) ------------------------------
static std::string embd_name(const Model& M) { return M.llm.get("token_embd.weight").type == T_Q4_0 ? "embd.q40" : "embd.q4k"; }
static void write_embd(const Model& M, const std::string& path) {
  const GTensor& t = M.llm.get("token_embd.weight"); uint64_t n = M.llm.nbytes(t), off = M.llm.data + t.off; Out o(path); Bytes b(64u << 20);
  for (uint64_t d = 0; d < n;) { uint64_t k = std::min<uint64_t>(b.size(), n - d); pread_all(M.llm.fd, b.data(), k, off + d, "token_embd.weight"); o.put(b.data(), k); d += k; }
  o.close();
}

// ---- tok_vocab.txt (one token per line, line = id), tok_merges.txt ("a b" in rank order), tok_special.txt ("id<TAB>content" per added
// token): what HexAnima's QwenTok.java reads, from tokenizer.json ---------------------------------------------------------------------
static void write_tok(const std::string& json, const std::string& out) {
  int fd = ::open(json.c_str(), O_RDONLY); if (fd < 0) fail("missing " + json); struct stat st; fstat(fd, &st);
  std::string s((size_t)st.st_size, '\0'); pread_all(fd, &s[0], s.size(), 0, json); ::close(fd);
  std::vector<std::string> vocab; std::vector<std::string> merges; std::vector<std::pair<int64_t, std::string>> special; bool hasv = false, hasm = false;
  JP j(s.data(), s.size());
  j.object([&](const std::string& k) {
    if (k == "added_tokens") j.array([&] { int64_t id = -1; std::string c; bool hc = false;
        j.object([&](const std::string& f) { if (f == "id") id = j.integer(); else if (f == "content") { c = j.str(); hc = true; } else j.skip(); });
        if (id < 0 || !hc) fail("tokenizer.json: an added token without id or content");
        special.push_back({id, c}); });
    else if (k == "model") j.object([&](const std::string& f) {
        if (f == "vocab") { hasv = true; j.object([&](const std::string& tok) { int64_t id = j.integer(); if (id < 0 || id > 10000000) fail("tokenizer.json: bad vocab id");
            if ((int64_t)vocab.size() <= id) vocab.resize(id + 1);
            vocab[id] = tok; }); }
        else if (f == "merges") { hasm = true; j.array([&] { j.ws(); if (j.p < j.e && *j.p == '[') { std::string m; int n = 0; j.array([&] { m += (n++ ? " " : "") + j.str(); }); if (n != 2) fail("tokenizer.json: a merge is not a pair"); merges.push_back(m); } else merges.push_back(j.str()); }); }
        else j.skip(); });
    else j.skip();
  });
  if (!hasv || !hasm || vocab.empty()) fail("tokenizer.json has no BPE model");
  for (auto& v : vocab) if (v.find('\n') != std::string::npos || v.find('\r') != std::string::npos) fail("tokenizer.json: a token holds a line break");
  auto put = [&](const std::string& name, const std::function<void(std::string&)>& f) { std::string b; f(b); Out o(out + "/" + name); o.put(b.data(), b.size()); o.close(); };
  put("tok_vocab.txt", [&](std::string& b) { for (auto& v : vocab) { b += v; b += '\n'; } });
  put("tok_merges.txt", [&](std::string& b) { for (auto& m : merges) { b += m; b += '\n'; } });
  put("tok_special.txt", [&](std::string& b) { for (auto& p : special) { b += std::to_string(p.first); b += '\t'; b += p.second; b += '\n'; } });
}

// ---- main ----------------------------------------------------------------------------------------------------------------------------
struct Unit { std::string kind; int idx; std::string file; uint64_t bytes; };
static std::vector<Unit> units(const Model& M, const std::string& out) {
  std::vector<Unit> u;
  u.push_back({"glue", 0, out + "/glue.bin", glue_size(M)});
  u.push_back({"tok", 0, out + "/tok_special.txt", 8u << 20});
  u.push_back({"embd", 0, out + "/" + embd_name(M), M.llm.nbytes(M.llm.get("token_embd.weight"))});
  for (int i = 0; i < M.layers; i++) u.push_back({"te", i, out + fmt("/te/te%02d.bin", i), te_size(M, i)});
  u.push_back({"te", M.layers, out + fmt("/te/te%02d.bin", M.layers), 16384});
  u.push_back({"proj", 0, out + "/ref/proj.bin", PACK});
  for (int i = 0; i < 2; i++) u.push_back({"ref", i, out + fmt("/ref/ref%d.bin", i), PACK});
  for (int i = 0; i < M.blocks; i++) u.push_back({"dit", i, out + fmt("/dit/blk%02d.bin", i), PACK});
  return u;
}
static bool picked(const std::string& only, const Unit& u) {   // --only glue,tok,embd,te,te:3,ref,proj,dit,dit:0
  if (only.empty()) return true;
  size_t a = 0;
  while (a <= only.size()) {
    size_t b = only.find(',', a); if (b == std::string::npos) b = only.size(); std::string w = only.substr(a, b - a); a = b + 1;
    size_t c = w.find(':'); std::string k = w.substr(0, c);
    if ((k == u.kind || (k == "ref" && u.kind == "proj")) && (c == std::string::npos || atoi(w.c_str() + c + 1) == u.idx)) return true;
  }
  return false;
}
static void put_text(const std::string& path, const std::string& s) { Out o(path); o.put(s.data(), s.size()); o.close(); }
static void put_ok(const std::string& pack, double strength, int steps, const std::string& embd) {
  put_text(pack + "/mossconv.ok", fmt("mossconv 1\nstrength %.4f\nsteps %d\nembd %s\nlora_shift %d\n", strength, steps, embd.c_str(), (int)LORA_SHIFT)); unlink((pack + "/lora.part").c_str());
}
// mossconv lora PACKDIR LORA.safetensors [--strength S]: another strength for a finished pack, without its original. lora.part stands beside mossconv.ok
// from before the first byte changed until after the last: with it there the blocks may be mixed, and the same command runs again; it reads none of them.
static int relora(const std::string& pack, const std::string& file, double strength) {
  std::string embd; int steps = 0, blocks = 0; char k[64], v[64]; struct stat st;
  FILE* f = fopen((pack + "/mossconv.ok").c_str(), "r"); if (!f) fail("no finished pack in " + pack);
  while (fscanf(f, "%63s %63s", k, v) == 2) { if (!strcmp(k, "steps")) steps = atoi(v); else if (!strcmp(k, "embd")) embd = v; }
  fclose(f); if (steps < 1 || embd.empty()) fail("mossconv.ok cannot be read");
  for (; stat((pack + fmt("/dit/blk%02d.bin", blocks)).c_str(), &st) == 0; blocks++) if ((uint64_t)st.st_size != PACK) fail(fmt("dit/blk%02d.bin has the wrong size", blocks));
  if (getenv("MOSSCONV_ANY") ? blocks < 1 : blocks != 42) fail(fmt("the pack has %d blocks, MOSS-Image has 42", blocks));
  ST lora; lora.open(file); for (int i = 0; i < blocks; i++) check_lora(lora, i);
  put_text(pack + "/lora.part", fmt("strength %.4f\n", strength)); printf("progress 0 %d\n", blocks);
  for (int i = 0; i < blocks; i++) { rewrite_lora(lora, i, strength, pack + fmt("/dit/blk%02d.bin", i)); printf("progress %d %d\n", i + 1, blocks); }
  put_ok(pack, strength, steps, embd); printf("done\n"); return 0;
}
#ifndef MOSSCONV_AS_HEADER   // wanconv.cpp takes the readers above
int main(int argc, char** argv) {
  setvbuf(stdout, nullptr, _IOLBF, 0);
  if (argc < 3) { fprintf(stderr, "usage: mossconv check MODELDIR | convert MODELDIR OUTDIR [--strength S] [--threads N] [--resume] [--only LIST] | lora PACKDIR LORA.safetensors [--strength S]\n"); return 2; }
  const std::string cmd = argv[1];
  try {
    Model M; std::string out, only; bool resume = false;
    g_threads = (int)std::max(1u, std::min(8u, std::thread::hardware_concurrency()));
    for (int a = cmd == "check" ? 3 : 4; a < argc; a++) {
      std::string s = argv[a];
      if (s == "--strength" && a + 1 < argc) M.strength = atof(argv[++a]);
      else if (s == "--threads" && a + 1 < argc) g_threads = std::max(1, atoi(argv[++a]));
      else if (s == "--resume") resume = true;
      else if (s == "--only" && a + 1 < argc) only = argv[++a];
      else fail("unknown argument " + s);
    }
    if (!(M.strength > 0 && M.strength <= 4)) fail("--strength must be in (0, 4]");
    if (cmd == "lora") { if (argc < 4) fail("usage: mossconv lora PACKDIR LORA.safetensors [--strength S]"); return relora(argv[2], argv[3], M.strength); }
    M.open(argv[2]);
    if (cmd == "check") {
      uint64_t total = 0; for (auto& u : units(M, ".")) total += u.bytes;
      printf("ok dit_blocks=%d te_layers=%d steps=%d embd=%s fp16_fix=%d out_bytes=%llu\n", M.blocks, M.layers, M.steps, type_name(M.llm.get("token_embd.weight").type), (int)M.fp16fix, (unsigned long long)total);
      return 0;
    }
    if (cmd != "convert" || argc < 4) fail("usage: mossconv convert MODELDIR OUTDIR");
    out = argv[3]; mkdirs(out); mkdirs(out + "/te"); mkdirs(out + "/ref"); mkdirs(out + "/dit");
    std::vector<Unit> all = units(M, out), todo;
    for (auto& u : all) if (picked(only, u)) todo.push_back(u);
    uint64_t need = 0; for (auto& u : todo) if (!(resume && exists(u.file))) need += u.bytes;
    struct statvfs vf; if (statvfs(out.c_str(), &vf) == 0) { uint64_t fr = (uint64_t)vf.f_bavail * vf.f_frsize;
      if (fr < need + (256u << 20)) fail(fmt("not enough free space: need %llu MB, %llu MB free", (unsigned long long)(need >> 20) + 256, (unsigned long long)(fr >> 20))); }
    unlink((out + "/mossconv.ok").c_str());
    int done = 0; const int total = (int)todo.size();
    printf("progress 0 %d\n", total);
    for (auto& u : todo) {
      if (!(resume && exists(u.file))) {
        if (u.kind == "glue") write_glue(M, u.file);
        else if (u.kind == "tok") write_tok(M.dir + "/tokenizer.json", out);
        else if (u.kind == "embd") write_embd(M, u.file);
        else if (u.kind == "te") { if (u.idx == M.layers) write_te_final(M, u.file); else write_te(M, u.idx, u.file); }
        else if (u.kind == "proj") write_proj(M, u.file);
        else if (u.kind == "ref") write_refiner(M, u.idx, u.file);
        else if (u.kind == "dit") write_block(M, u.idx, u.file);
      }
      printf("progress %d %d\n", ++done, total);
    }
    if (only.empty()) put_ok(out, M.strength, M.steps, embd_name(M));
    printf("done\n");
    return 0;
  } catch (const Fail& f) {
    printf("error %s\n", f.msg.c_str()); return 1;
  } catch (const std::bad_alloc&) {
    printf("error out of memory\n"); return 1;
  }
}
#endif
