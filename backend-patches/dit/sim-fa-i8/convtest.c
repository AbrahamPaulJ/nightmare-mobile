// dit/178 on the Hexagon simulator: INT8 2D convolution (conv2d-w8a8.c whole, one thread) against an f32 reference.
// CONTROL shifts the reference's kernel by one pixel: the check must notice.
#include <stdio.h>
#include <stdlib.h>
#include <hexagon_standalone.h>
#define CV_I8_SIM
#define CV_I8_STRIP (CASE == 6 || CASE == 8 || CASE == 10 ? 200000u : CASE == 14 ? 100000u : 1u << 20) // 200000u : 1u << 20)
#include "conv2d-w8a8.c"

void HAP_debug_v2(int level, const char * file, int line, const char * format, ...) { printf("FARF %s:%d %s\n", file, line, format); }
void HAP_debug_runtime(int level, const char * file, int line, const char * format, ...) { printf("FARF %s:%d %s\n", file, line, format); }

static uint32_t seed = 11;
static float frnd(void) { seed = seed * 1664525u + 1013904223u; return (float) ((seed >> 8) & 0xffff) / 32768.0f - 1.0f; }
static float gauss(void) { return (frnd() + frnd() + frnd() + frnd()) * 0.87f; }

#define KD (CASE == 12 || CASE == 14 || CASE == 16 ? 3 : 1)         // dit/302: time slices of a plain weight; the ones before the last are junk that must not count
#define PARTS (CASE == 13 ? 2 : CASE == 14 ? 3 : CASE == 15 ? 2 : CASE == 17 ? 3 : 1)
static int run(uint8_t * vtcm, size_t vtcm_size, int w, int h, int ic, int oc, int ks, int f16, int bias, int tiled, int up, int out16) {
    const int sw = w / up, sh = h / up;
    const int kk = ks * ks, pad = ks / 2, icp = (ic + 31) / 32 * 32;  // dit/302: zeros up to the next 32 channels
    __fp16 * wt = memalign(128, (size_t) oc * ic * kk * 2 + 128);
    float *  x  = memalign(128, (size_t) ic * w * h * 4 + 128);
    __fp16 * xh = memalign(128, (size_t) ic * w * h * 2 + 128), * yh = memalign(128, (size_t) oc * w * h * 2 + 128);
    float *  y  = memalign(128, (size_t) oc * w * h * 4 + 128);
    float    b[256];
    for (int i = 0; i < oc * ic * kk; i++) wt[i] = (__fp16) (gauss() * 0.1f * (1 + i / (ic * kk) % 5));
    for (int i = 0; i < ic * sw * sh; i++) { x[i] = gauss() * (1 + i / (sw * sh) % 3) + 0.3f; xh[i] = (__fp16) x[i]; if (f16) x[i] = (float) xh[i]; }
#if (CASE >= 9 && CASE <= 11) || CASE == 14  // dit/263: a weight far above the rest, as Wan's tiny decoder has in its last layer, on an input that is 0: only the small ones count
    for (int o = 0; o < oc; o++) for (int q = 0; q < kk; q++) wt[((size_t) o * ic + 5) * kk + q] = (__fp16) 8.5f;
    for (int i = 0; i < sw * sh; i++) { x[5 * sw * sh + i] = 0; xh[5 * sw * sh + i] = 0; }
#endif
    for (int i = 0; i < oc; i++) b[i] = gauss() * 2;
    for (int i = 0; i < oc * w * h; i++) { y[i] = 12345.0f; yh[i] = 12344.0f; }
    const __fp16 * given = wt;
    if (KD > 1) {
        __fp16 * r = memalign(128, (size_t) oc * ic * kk * KD * 2 + 128);
        for (int i = 0; i < oc * ic; i++) for (int k = 0; k < KD; k++) for (int q = 0; q < kk; q++)
            r[((size_t) i * KD + k) * kk + q] = k == KD - 1 ? wt[(size_t) i * kk + q] : (__fp16) (gauss() * 3);
        given = r;
    }
    if (tiled) {  // as the host lays a convolution's weights out when they are loaded
        const int kts = kk * icp / 32;
        __fp16 * r = memalign(128, (size_t) ((oc + 31) / 32) * kts * 2048);
        memset(r, 0, (size_t) ((oc + 31) / 32) * kts * 2048);
        for (int o = 0; o < oc; o++) for (int c = 0; c < ic; c++) for (int q = 0; q < kk; q++)
            r[((size_t) (o / 32) * kts + q * (icp / 32) + c / 32) * 1024 + (o % 32) / 2 * 64 + c % 32 * 2 + (o & 1)] = wt[((size_t) o * ic + c) * kk + q];
        given = r;
    }
    cv_i8_state s;
    memset(&s, 0, sizeof(s));
    s.vtcm = vtcm; s.n_threads = 1; s.w = w; s.h = h; s.ic = ic; s.oc = oc; s.ks = ks; s.up = up;
    s.weight = given; s.tiled = tiled; s.bias = bias ? b : NULL; s.src = f16 ? (void *) xh : (void *) x; s.src_f16 = f16; s.dst = out16 ? (void *) yh : (void *) y; s.dst_f16 = out16;
#ifdef CV_I8_MAX_PARTS
    const uint32_t parts = cv_i8_solve_parts(&s.L, kk, icp, oc, 1, vtcm_size);
#else  // a tree without dit/302 (sim-apart): one part, whole channels
    const uint32_t parts = cv_i8_solve(&s.L, ic * kk, oc, 1, vtcm_size) ? 1 : 0;
#endif
    if (parts != PARTS) { printf("simtest conv-i8: solve FAILED, %u parts\n", (unsigned) parts); return 1; }
#ifdef CV_I8_MAX_PARTS
    s.ic_real = ic; s.ic_all = icp; s.ic = icp / parts; s.kd = KD;
#endif
    memset(vtcm, 0x55, s.L.total);  // stale
    if (!cv_i8_conv(NULL, &s)) { printf("simtest conv-i8: conv FAILED\n"); return 1; }
    if (out16) for (int i = 0; i < oc * w * h; i++) y[i] = yh[i] == (__fp16) 12344.0f ? 12345.0f : (float) yh[i];
    float e = 0, t = 0, worst = 0;
    int untouched = 0;
    for (int o = 0; o < oc; o++) for (int r = 0; r < h; r++) for (int c = 0; c < w; c++) {
        float v = bias ? b[o] : 0;
        for (int q = 0; q < kk; q++) {
            int yy = r + q / ks - pad, xx = c + q % ks - pad;
#ifdef CONTROL
            xx += 1;
#endif
            if (yy < 0 || yy >= h || xx < 0 || xx >= w) continue;
            const __fp16 * k = wt + o * ic * kk + q;
            const float *  p = x + yy / up * sw + xx / up;
            for (int i = 0; i < ic; i++) v += (float) k[i * kk] * p[i * sw * sh];
        }
        const float got = y[(o * h + r) * w + c], d = got - v;
        untouched += got == 12345.0f;
        e += d * d; t += v * v; worst = fmaxf(worst, fabsf(d));
    }
    uint32_t hash = 2166136261u;  // of the output: two builds of the kernel that must agree to the bit are compared by it
    for (size_t i = 0; i < (size_t) oc * w * h * 4; i++) hash = (hash ^ ((const uint8_t *) y)[i]) * 16777619u;
    const float rel = sqrtf(e / t), rms = sqrtf(t / (oc * w * h));
    const int bad = !(rel < 0.02f) || !(worst < 0.12f * rms) || untouched;
    printf("simtest conv-i8 %s %dx%d %d>%d k%d %s>%s up%d groups %u tiles %u: rel-err %.4f worst %.3f of rms, untouched %d hash %08x %s\n", tiled ? "tiled" : "plain", w, h, ic, oc, ks, f16 ? "f16" : "f32", out16 ? "f16" : "f32", up,
           (unsigned) s.L.groups, (unsigned) s.L.nct, rel, worst / rms, untouched, (unsigned) hash, bad ? "WRONG" : "ok");
    return bad;
}

int main(void) {
    SIM_ACQUIRE_HVX;
    uint32_t ssr;
    __asm__ volatile("%0 = ssr" : "=r"(ssr));
    ssr |= (1u << 26);
    __asm__ volatile("ssr = %0; isync" : : "r"(ssr));
    const uint32_t vb = __rdcfg(__vtcm_base) << 16;
    for (uint32_t off = 0; off < (8u << 20); off += (1u << 20)) add_translation((void *) (vb + off), (void *) (vb + off), 0);
    uint8_t * vt = (uint8_t *) vb;
    const size_t MB = 1u << 20;
    if (CASE == 1) return run(vt, MB, 16, 9, 32, 32, 3, 0, 1, 0, 1, 0);
    if (CASE == 2) return run(vt, MB, 130, 5, 32, 3, 3, 0, 1, 1, 1, 0);      // two groups a row, the second two pixels wide; an RGB output
    if (CASE == 3) return run(vt, MB, 20, 7, 96, 64, 1, 0, 0, 1, 1, 0);      // 1x1, no bias
    if (CASE == 4) return run(vt, 400 * 1024, 24, 6, 64, 96, 3, 1, 1, 0, 1, 0);  // f16 in, the outputs in blocks
    if (CASE == 5) return run(vt, MB, 33, 6, 128, 32, 3, 0, 1, 1, 1, 0);     // K over 1,024: the product in pieces of 32 tiles
    if (CASE == 6) return run(vt, MB, 40, 37, 32, 32, 3, 0, 1, 1, 1, 0);  // several strips (the test takes a small one)
    if (CASE == 7) return run(vt, MB, 260, 6, 32, 32, 3, 0, 1, 1, 2, 0);  // enlarged, the source just over a vector wide
    if (CASE == 8) return run(vt, MB, 70, 46, 64, 40, 3, 1, 1, 1, 2, 1);  // enlarged, 16 bits in and out, over several strips
    if (CASE == 9) return run(vt, MB, 130, 6, 64, 12, 3, 1, 1, 1, 1, 0);  // dit/263: fails without it
    if (CASE == 10) return run(vt, MB, 70, 46, 64, 12, 3, 1, 1, 1, 2, 1);  // the same, enlarged, 16 bits in and out, over several strips
    if (CASE == 11) return run(vt, MB, 832, 5, 64, 12, 3, 1, 1, 1, 1, 0);  // that layer at a clip's width. ⚠ 1 MB here at most: the pages are 1 MB and an HMX range must not cross one
    if (CASE == 12) return run(vt, MB, 40, 5, 32, 32, 3, 0, 1, 0, 1, 0);  // dit/302: one frame of a 3D convolution
    if (CASE == 13) return run(vt, 300 * 1024, 20, 3, 64, 33, 3, 0, 1, 1, 1, 0);  // dit/302: too wide for the VTCM, in two parts
    if (CASE == 14) return run(vt, 300 * 1024, 35, 6, 96, 12, 3, 0, 1, 0, 1, 0);  // both, three parts, few outputs (263), several strips
    if (CASE == 15) return run(vt, 300 * 1024, 24, 4, 64, 32, 3, 0, 1, 1, 2, 0);  // parts of an enlarged picture
    if (CASE == 16) return run(vt, MB, 24, 4, 48, 32, 3, 0, 1, 0, 1, 0);  // dit/302: 48 channels, of a plain 3D weight
    if (CASE == 17) return run(vt, 300 * 1024, 20, 4, 80, 32, 3, 0, 1, 1, 1, 0);  // 80, of tiles, in parts
    return 2;
}
