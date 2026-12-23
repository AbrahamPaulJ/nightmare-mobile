// A stand-in NPU for wanrun: modes 91, 90 and 92 of HexAnima's flux3 kernels in plain float, from their contract (blk.c's comments
// and patch 006), so the runner's own work is checked without a phone: layouts, positions, modulation order, the pack's offsets.
// NM_FAKE_FP16=1 rounds to 16 bits where the real kernels store 16 bits (rotations, products, bias, normed q and k, scores, exp, row
// sums, GELU), and prints how near their unnormalised attention sums come to the largest fp16. The real kernels are checked in wan-sim. MIT License. Copyright (c) 2026 Nightmare Mobile contributors.
#include <atomic>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <map>
#include <thread>
#include <vector>
extern "C" {
#include "rpcmem.h"
#include "remote.h"
#include "mega.h"
}
#include "blk_meta.h"
typedef std::vector<float> V;
static std::map<int, uint8_t*> g_fd; static std::map<void*, int> g_ptr; static std::map<int, bool> g_map; static int g_next = 100000;
extern "C" {
void rpcmem_init(void) {}
void* rpcmem_alloc(int, unsigned, int n) { void* p = aligned_alloc(4096, ((size_t)n + 4095) & ~(size_t)4095); memset(p, 0x5a, n); g_fd[++g_next] = (uint8_t*)p; g_ptr[p] = g_next; return p; }
void rpcmem_free(void* p) { g_fd.erase(g_ptr[p]); g_ptr.erase(p); free(p); }
int rpcmem_to_fd(void* p) { return g_ptr.at(p); }
int remote_session_control(uint32_t, void*, uint32_t) { return 0; }
int fastrpc_mmap(int, int fd, void*, int, size_t, int) { g_map[fd] = true; return 0; }
int fastrpc_munmap(int, int fd, void*, size_t) { g_map[fd] = false; return 0; }
int mega_open(const char*, remote_handle64* h) { *h = 1; return 0; }
int mega_close(remote_handle64) { return 0; }
}
// The rows [0, n) on every core: the real 5B model runs on this too (wan-check.yml).
template <class Fn> static void rows(int n, Fn f) { const int k = std::max(1, std::min(n, (int)std::thread::hardware_concurrency())); std::vector<std::thread> t; for (int i = 0; i < k; i++) t.emplace_back([=] { for (int r = (int)((long)n * i / k); r < (int)((long)n * (i + 1) / k); r++) f(r); }); for (auto& e : t) e.join(); }
static const bool F16 = getenv("NM_FAKE_FP16") != nullptr;
static inline float r16(float v) { if (!F16) return v; volatile __fp16 h = (__fp16)v; return h; }
static std::atomic<int> g_top{0};   // the largest |P V| or row sum before the division, whole numbers
static float h16(const uint8_t* p, size_t i) { __fp16 h; memcpy(&h, p + 2 * i, 2); return h; }
static size_t t16(int r, int c, int nc) { return (((size_t)(r / 32) * nc + c / 32) * 1024) + (r % 32 / 2) * 64 + c % 32 * 2 + r % 2; }
static size_t t32(int r, int c, int nc) { return (((size_t)(r / 32) * nc + c / 32) * 1024) + r % 32 * 32 + c % 32; }
static V get16(const uint8_t* p, int rows, int cols) { V v((size_t)rows * cols); for (int r = 0; r < rows; r++) for (int c = 0; c < cols; c++) v[(size_t)r * cols + c] = h16(p, t16(r, c, cols / 32)); return v; }
static V rot(const V& x, int rows, int cols, const uint8_t* hn) {
  V y(x.size(), 0.f); std::vector<float> H(65536);
  for (int r = 0; r < 256; r++) for (int c = 0; c < 256; c++) H[r * 256 + c] = h16(hn, ((((size_t)(c / 32) * 8 + r / 32) * 16 + r % 32 / 2) * 32 + c % 32) * 2 + r % 2);
  ::rows(rows, [&](int t) { for (int b = 0; b < cols; b += 256) for (int r = 0; r < 256; r++) { const float a = x[(size_t)t * cols + b + r]; for (int c = 0; c < 256; c++) y[(size_t)t * cols + b + c] += a * H[r * 256 + c]; } if (F16) for (int c = 0; c < cols; c++) y[(size_t)t * cols + c] = r16(y[(size_t)t * cols + c]); });
  return y;
}
// y = x W^T + b; W: panels of 32 outputs, 64 halfwords of scale (each twice), then offset-binary int8 [K/32][16][32][2]
static V mul(const V& x, int rows, int K, const uint8_t* w, int N, const uint8_t* bias, int parts = 1) {   // parts: that many partial sums over K, each stored, as mode 92's second product
  V y((size_t)rows * N), W((size_t)N * K); const size_t P = 128 + (size_t)K * 32;
  ::rows(N, [&](int n) { const uint8_t* p = w + n / 32 * P; const float s = h16(p, 2 * (n % 32)); for (int k = 0; k < K; k++) W[(size_t)n * K + k] = s * ((int)p[128 + (k / 2) * 64 + n % 32 * 2 + k % 2] - 128); });
  ::rows(N, [&](int n) { const float bn = bias ? h16(bias, 2 * n) : 0.f; for (int t = 0; t < rows; t++) { float y0 = 0; for (int p = 0; p < parts; p++) { float s = 0; for (int k = K / parts * p; k < K / parts * (p + 1); k++) s += x[(size_t)t * K + k] * W[(size_t)n * K + k]; s = r16(s); y0 += p == parts - 1 ? r16(s + bn) : s; } y[(size_t)t * N + n] = y0; } });
  return y;
}
extern "C" int mega_block(remote_handle64, const int* m, int nmeta, int wfd, int bfd, const uint8_t* mod, int modlen, int*, int, int* rc) {
  *rc = 0; if (nmeta != M_NMETA || !g_map[wfd] || !g_map[bfd]) { fprintf(stderr, "fake: buffers not mapped, or the wrong meta size\n"); return -1; }
  uint8_t *b = g_fd.at(bfd); const uint8_t* w = g_fd.at(wfd) + m[M_WOFF]; const int nc = m[M_NCB], D = nc * 32, n = m[M_NTOK]; float* x = (float*)(b + m[M_X]); const float* g = (const float*)mod;
  const uint8_t* hn = b + m[M_HN]; auto nbs = [](int K) { return (size_t)128 + (size_t)K * 32; };
  const int sp = m[M_SPLIT];   // rows from sp on use the second modulation set
  if (m[M_MODE] == 91) {
    if (modlen != (sp ? 4 : 2) * D * 4 || !(m[M_OPT] & 1)) return -2;
    for (int r = 0; r < n; r++) { double mu = 0, s = 0; for (int c = 0; c < D; c++) mu += x[t32(r, c, nc)]; mu /= D; for (int c = 0; c < D; c++) { const double d = x[t32(r, c, nc)] - mu; s += d * d; }
      const float* u = sp && r >= sp ? g + 2 * D : g; const double k = 1 / std::sqrt(s / D + 1e-6); for (int c = 0; c < D; c++) { __fp16 h = (__fp16)((x[t32(r, c, nc)] - mu) * k * u[c] + u[D + c]); memcpy(b + m[M_A0] + 2 * t16(r, c, nc), &h, 2); } }
    return 0;
  }
  if (modlen != (sp ? 2 : 1) * D * 4) return -2;
  const V h = rot(get16(b + m[M_A0], n, D), n, D, hn); V out;
  if (m[M_MODE] == 90) {
    const int H = m[M_HEADS], hd = D / H, nk = m[M_NVALID], kv = m[M_KVALID] > 0 ? m[M_KVALID] : nk, fl = m[M_A4]; if (hd != 128 || nk % 32 || kv > nk || fl & 4) return -3;
    const V k0 = m[M_A1] == m[M_A0] ? h : rot(get16(b + m[M_A1], nk, D), nk, D, hn); const size_t S = (size_t)nc * nbs(D);
    const uint8_t* vec = w + 4 * S; const float *qg = (const float*)vec, *kg = qg + D; const uint8_t* bb = vec + D * 8; const size_t BV = (size_t)nc * 128;
    V q = mul(h, n, D, w, D, bb), k = mul(k0, nk, D, w + S, D, bb + BV), v = mul(k0, nk, D, w + 2 * S, D, bb + 2 * BV);
    auto norm = [&](V& a, int rows, const float* gain, bool rope, int co, int si) { const float *C = (const float*)(b + co), *Z = (const float*)(b + si);
      for (int r = 0; r < rows; r++) { float* p = &a[(size_t)r * D]; double s = 0; for (int c = 0; c < D; c++) s += (double)p[c] * p[c]; const float u = (float)(1 / std::sqrt(s / D + 1e-6)); for (int c = 0; c < D; c++) p[c] *= u * gain[c];
        if (rope) for (int j = 0; j < H; j++) for (int d = 0; d < hd / 2; d++) { const size_t at = (((size_t)(r / 32) * H + j) * (hd / 64) + d / 32) * 1024 + r % 32 * 32 + d % 32; float &e = p[j * hd + d], &f = p[j * hd + d + hd / 2]; const float e0 = e, f0 = f; e = e0 * C[at] - f0 * Z[at]; f = e0 * Z[at] + f0 * C[at]; } if (F16) for (int c = 0; c < D; c++) p[c] = r16(p[c]); } };
    norm(q, n, qg, fl & 1, m[M_COS], m[M_SIN]); norm(k, nk, kg, fl & 2, m[M_A5], m[M_A6]); V o((size_t)n * D, 0.f);
    ::rows(n, [&](int r) { std::vector<double> s(kv); for (int j = 0; j < H; j++) { double mx = -1e30, z = 0; for (int t = 0; t < kv; t++) { float a = 0; for (int d = 0; d < hd; d++) a += q[(size_t)r * D + j * hd + d] * k[(size_t)t * D + j * hd + d]; s[t] = r16(a); mx = std::max(mx, s[t]); }
      for (int t = 0; t < kv; t++) { s[t] = r16((float)std::exp((double)r16((float)(s[t] - mx)))); z += s[t]; } float* y = &o[(size_t)r * D + j * hd]; for (int t = 0; t < kv; t++) for (int d = 0; d < hd; d++) y[d] += (float)s[t] * v[(size_t)t * D + j * hd + d];
      float top = (float)z; for (int d = 0; d < hd; d++) { top = std::max(top, std::fabs(y[d])); y[d] = r16(r16(y[d]) / r16((float)z)); } int was = g_top; while ((int)top > was && !g_top.compare_exchange_weak(was, (int)top)) {} } });
    if (F16) { static int told = 0; if (g_top > told) { told = g_top; fprintf(stderr, "fake fp16: largest attention sum so far %d of 65504 (%d rows, %d keys)\n", told, n, kv); } }
    out = mul(rot(o, n, D, hn), n, D, w + 3 * S, D, bb + 3 * BV);
  } else if (m[M_MODE] == 92) {
    const int F = m[M_A1] * 32; if (!(m[M_OPT] & 2)) return -3; const size_t o2 = (size_t)(F / 32) * nbs(D), ob = o2 + (size_t)nc * nbs(F);
    V a = mul(h, n, D, w, F, w + ob); for (float& e : a) { if (!F16) e = 0.5f * e * (1 + std::tanh(0.7978845608f * (e + 0.044715f * e * e * e))); else { const float u = std::fabs(e); e = r16(std::max(e, 0.f) - r16(0.5f * u * (1 - std::tanh(0.7978845608f * (u + 0.044715f * u * u * u))))); } } out = mul(rot(a, n, F, hn), n, F, w + o2, D, w + ob + (size_t)F * 4, F16 ? 2 : 1);
  } else return -4;
  for (int r = 0; r < n; r++) for (int c = 0; c < D; c++) x[t32(r, c, nc)] += g[sp && r >= sp ? D + c : c] * out[(size_t)r * D + c];
  return 0;
}
