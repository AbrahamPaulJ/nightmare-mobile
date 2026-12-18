// dit/147: the NEON repacks against the loops they replace, identical bytes and speed. clang++ --target=aarch64-linux-android30 -O3 -static-libstdc++ t.cpp
#include <cstdio>
#include <cstdint>
#include <cstring>
#include <cstdlib>
#include <vector>
#include <thread>
#include <chrono>
#include "neon.h"
// the originals' inner loops (ggml-hexagon.cpp), one tile; qs = the first row's 16 or 32 quant bytes
static void old_nib(const uint8_t * qs, size_t st, uint8_t * t) {
    uint8_t q[32][32];
    for (int r = 0; r < 32; r++) for (int i = 0; i < 16; i++) { q[r][i] = qs[r * st + i] & 15; q[r][i + 16] = qs[r * st + i] >> 4; }
    for (int cp = 0; cp < 16; cp++) for (int r = 0; r < 32; r++) t[cp * 32 + r] = (q[r][2 * cp + 1] << 4) | q[r][2 * cp];
}
static void old_q8(const uint8_t * qs, size_t st, uint8_t * t) {
    for (int cp = 0; cp < 16; cp++) for (int r = 0; r < 32; r++) { t[cp * 64 + 2 * r] = qs[r * st + cp * 2]; t[cp * 64 + 2 * r + 1] = qs[r * st + cp * 2 + 1]; }
}
typedef void (*fn)(const uint8_t *, size_t, uint8_t *);
static double run(fn f, const uint8_t * src, size_t blk, size_t off, size_t tb, size_t stride_t, int ne0, int ne1, uint8_t * dst, int nth) {
    double best = 1e9;
    for (int rep = 0; rep < 4; rep++) {
        auto t0 = std::chrono::steady_clock::now(); std::vector<std::thread> w; const int nk = ne0 / 32, nc = ne1 / 32; const size_t st = (size_t) nk * blk;
        for (int i = 0; i < nth; i++) w.emplace_back([=] { for (int ct = nc * i / nth; ct < nc * (i + 1) / nth; ct++) for (int kt = 0; kt < nk; kt++) f(src + (size_t) ct * 32 * st + kt * blk + off, st, dst + ((size_t) ct * nk + kt) * stride_t); });
        for (auto & x : w) x.join();
        const double s = std::chrono::duration<double>(std::chrono::steady_clock::now() - t0).count(); if (s < best) best = s;
    }
    return best;
}
int main() {
    const int ne0 = 4096, ne1 = 8192; int bad = 0;
    struct { const char * n; size_t blk, off, tb, pad; fn a, b; } c[] = { {"q8_0", 34, 2, 1024, 1152, old_q8, nm_repack_tile_q8}, {"q4_0", 18, 2, 512, 576, old_nib, nm_repack_tile_nibbles}, {"mxfp4", 17, 1, 512, 544, old_nib, nm_repack_tile_nibbles} };
    for (auto & x : c) {
        const size_t n = (size_t) ne0 / 32 * ne1 * x.blk; std::vector<uint8_t> s(n); uint32_t v = 1; for (auto & b : s) { v = v * 1664525u + 1013904223u; b = v >> 24; }
        std::vector<uint8_t> d0((size_t) ne0 / 32 * ne1 / 32 * x.pad, 7), d1(d0);
        for (int nth : {1, 8}) {
            const double a = run(x.a, s.data(), x.blk, x.off, x.tb, x.pad, ne0, ne1, d0.data(), nth), b = run(x.b, s.data(), x.blk, x.off, x.tb, x.pad, ne0, ne1, d1.data(), nth);
            const bool same = d0 == d1; bad += !same; printf("%-6s %d threads: old %.2f GB/s, NEON %.2f GB/s, %.1fx, %s\n", x.n, nth, n / a / 1e9, n / b / 1e9, a / b, same ? "identical" : "DIFFERENT");
        }
    }
    uint8_t s[34 * 32] = {1, 2, 3}, a[1024], b[1024]; old_q8(s + 2, 34, a); nm_repack_tile_q8(s + 2, 34, b); b[5] ^= 1; printf("control (one bit flipped): %s\n", memcmp(a, b, 1024) ? "caught" : "BLIND"); return bad;
}
