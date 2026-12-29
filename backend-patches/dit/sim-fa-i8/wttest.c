// dit/304 on the Hexagon simulator: the weights' bytes made 64 at a time against the loop of before, every byte of the tiles, the scales and the
// constants. CONTROL leaves out the old formula for the weights on the edge of the rounding: the check must notice.
#include <stdio.h>
#include <stdlib.h>
#include <hexagon_standalone.h>
#define CV_I8_SIM
static int old_way;
#define CV_I8_OLD_WEIGHTS old_way
#ifdef CONTROL
#define CV_I8_NO_OLD
#endif
#include "conv2d-w8a8.c"

void HAP_debug_v2(int level, const char * file, int line, const char * format, ...) { printf("FARF %s:%d %s\n", file, line, format); }
void HAP_debug_runtime(int level, const char * file, int line, const char * format, ...) { printf("FARF %s:%d %s\n", file, line, format); }

static uint32_t seed = 7;
static uint32_t rnd(void) { seed = seed * 1664525u + 1013904223u; return seed >> 8; }
static float gauss(void) { float g = 0; for (int i = 0; i < 4; i++) g += (float) (rnd() & 0xffff) / 32768.0f - 1.0f; return g * 0.87f; }
static uint64_t cycles(void) { uint64_t c; __asm__ volatile("%0 = c15:14" : "=r"(c)); return c; }

// KIND of each output channel's weights: 0 like a model's; 1 any finite bits, subnormal and -0 too; 2 on the edge: the largest is 127, the others
// halves; 3 none but zeros; 4 the largest is subnormal; 5 one is infinite
static float weight(int kind, int i) {
    union { uint16_t u; __fp16 f; } w;
    switch (kind) {
        case 1: do { w.u = (uint16_t) rnd(); } while ((w.u & 0x7c00) == 0x7c00); return w.f;
        case 2: return i == 5 ? (__fp16) 127 : (__fp16) ((float) (int) (rnd() % 254) - 126.5f);
        case 3: w.u = (rnd() & 1) << 15; return w.f;
        case 4: w.u = (uint16_t) (rnd() & 0x83ff); return w.f;
        case 5: return i == 9 ? (__fp16) __builtin_inff() : (__fp16) gauss();
    }
    return (__fp16) (gauss() * 0.1f);
}

static int run(int ic, int oc, int ks, int kd, int tiled, int parts, int kinds) {
    const int kk = ks * ks, icp = (ic + 31) / 32 * 32;
    const size_t n = (size_t) oc * ic * kd * kk;
    // ⚠ the plain weights end where the memory does not go on being theirs: what follows must not count
    __fp16 * r = memalign(128, n * 2 + 256);
    for (size_t i = 0; i < n + 128; i++) r[i] = (__fp16) 900;
    for (int o = 0; o < oc; o++) for (int c = 0; c < ic; c++) for (int q = 0; q < kk; q++)
        r[(((size_t) o * ic + c) * kd + kd - 1) * kk + q] = (__fp16) weight(kinds ? o % 6 : 0, c * kk + q);
    const __fp16 * given = r;
    const int kts = kk * icp / 32;
    if (tiled) {
        const size_t bytes = (size_t) ((oc + 31) / 32) * kts * 2048;
        __fp16 * t = memalign(128, bytes);
        memset(t, 0, bytes);
        for (int o = 0; o < oc; o++) for (int c = 0; c < ic; c++) for (int q = 0; q < kk; q++)
            t[((size_t) (o / 32) * kts + q * (icp / 32) + c / 32) * 1024 + (o % 32) / 2 * 64 + c % 32 * 2 + (o & 1)] = r[((size_t) o * ic + c) * kk + q];
        given = t;
    }
    cv_i8_state s;
    memset(&s, 0, sizeof(s));
    s.n_threads = 1; s.oc = oc; s.ks = ks; s.up = 1; s.weight = given; s.tiled = tiled; s.kd = kd; s.two = oc <= 16;
    s.ic_real = ic; s.ic_all = icp; s.ic = icp / parts; s.nct = (oc + 31) / 32;
    cv_i8_layout_build(&s.L, s.ic * kk, s.nct, 1, 1);
    const size_t held = s.L.act[0];  // the weights, the bank and the constants come first
    uint8_t * a = memalign(2048, s.L.total), * b = memalign(2048, s.L.total);
    int bad = 0;
    uint64_t t_old = 0, t_new = 0;
    for (s.ic0 = 0; s.ic0 < s.ic_all; s.ic0 += s.ic) {
        memset(a, 0x55, s.L.total); memset(b, 0x55, s.L.total);
        for (uint32_t ct = 0; ct < s.nct; ct++) {
            uint64_t t0 = cycles();
            s.vtcm = a; old_way = 1; cv_i8_weight_tile(&s, ct, (HVX_Vector *) (a + s.L.scratch));
            uint64_t t1 = cycles();
            s.vtcm = b; old_way = 0; cv_i8_weight_tile(&s, ct, (HVX_Vector *) (b + s.L.scratch));
            t_old += t1 - t0; t_new += cycles() - t1;
        }
        for (size_t i = 0; i < held; i++) bad += a[i] != b[i];
    }
    const double each = (double) oc * icp * kk;
    printf("simtest weights %s %d>%d k%d of %d time slices, parts %d, kinds %d: %d bytes differ; instructions' cycles a weight %.1f, before %.1f %s\n", tiled ? "tiled" : "plain", ic, oc, ks, kd, parts, kinds, bad,
           (double) t_new / each, (double) t_old / each, bad ? "WRONG" : "ok");
    return bad != 0;
}

int main(void) {
    SIM_ACQUIRE_HVX;
    uint32_t ssr;
    __asm__ volatile("%0 = ssr" : "=r"(ssr));
    ssr |= (1u << 26) | (1u << 23);  // HVX, and the cycle counter
    __asm__ volatile("ssr = %0; isync" : : "r"(ssr));
    if (CASE == 1) return run(96, 40, 3, 1, 1, 1, 1);     // tiles, every kind of weight
    if (CASE == 2) return run(96, 40, 3, 3, 0, 1, 1);     // plain, the last of three time slices
    if (CASE == 3) return run(144, 36, 3, 3, 0, 5, 1);    // channels that end inside a block, in parts
    if (CASE == 4) return run(1152, 32, 3, 3, 0, 2, 0);   // Qwen Image 2.1's widest
    if (CASE == 5) return run(80, 70, 1, 1, 1, 3, 1);     // 1x1 of tiles, in parts
    if (CASE == 6) return run(50, 33, 3, 3, 0, 1, 0);     // plain, the last output alone in its tile, the last weights at the end of the memory
    if (CASE == 7) return run(64, 12, 3, 1, 1, 1, 1);     // dit/263: the rests start from these bytes
    if (CASE == 8) return run(512, 32, 3, 1, 1, 1, 0);    // FLUX.1's
    return 2;
}
