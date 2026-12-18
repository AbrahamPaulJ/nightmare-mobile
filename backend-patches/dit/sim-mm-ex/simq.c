// dit/133 on the Hexagon simulator: the five q8 activation quantizers, each block read back as int8 x its stored fp16 scale
// and held to ideal 8-bit rounding, over block maxima from 5e-4 (where the fp16 reciprocal they used gave a garbage scale) to
// 1e6. The test of nm-ace-speed's fix, widened to every function. CASE is the function.
#include <stdio.h>
#include <stdint.h>
#include <string.h>
#include <math.h>
#include <stdlib.h>
#include <hexagon_standalone.h>

#include "hex-dma.h"
#include "hvx-utils.h"
#include "htp-ctx.h"

static int sim_run(worker_callback_t f, void * d, unsigned int n) { for (unsigned int i = 0; i < n; i++) f(n, i, d); return 1; }
static dma_ptr   sim_q[64];
static unsigned  sim_w, sim_r;
static bool sim_push(dma_ptr p, size_t ds, size_t ss, size_t rs, size_t nr) {
    for (size_t i = 0; i < nr; i++) memcpy((uint8_t *) p.dst + i * ds, (const uint8_t *) p.src + i * ss, rs);
    sim_q[sim_w++ & 63] = p;
    return true;
}
static dma_ptr sim_pop(void) { return sim_q[sim_r++ & 63]; }
static bool sim_hmx(struct hmx_queue_desc d) { d.func(d.data); return true; }
#undef worker_pool_run_func
#define worker_pool_run_func(p, f, d, n) sim_run((f), (d), (n))
#define dma_queue_push(q, p, ds, ss, rs, nr) sim_push((p), (ds), (ss), (rs), (nr))
#define dma_queue_pop(q) sim_pop()
#define dma_queue_flush(q) ((void) 0)
#define hmx_queue_push(q, d) sim_hmx(d)
#define hmx_queue_pop(q) ((void) 0)
#undef work_queue_run
#define work_queue_run(q, f, d, n) sim_run((f), (d), (n))
#include "matmul-ops.c"
#include "hvx-quant.h"
#include "qknorm-rope-ops.c"

int hmx_w8a8_mm_2d_f32(struct htp_context * ctx, float * dst, const float * bias, uint32_t bias_stride,
                       const float * act, const uint8_t * weight, int m, int k, int n, int act_stride, int weight_stride,
                       int weight_type, int dst_stride, int dst_cols, const struct htp_mm_kernel_params * kp, float s,
                       const float * cs) { return -1; }
void HAP_debug_v2(int level, const char * file, int line, const char * format, ...) { printf("FARF %s:%d %s\n", file, line, format); }
void HAP_debug_runtime(int level, const char * file, int line, const char * format, ...) { printf("FARF %s:%d %s\n", file, line, format); }

static uint32_t seed = 7;
static float u01(void) { seed = seed * 1664525u + 1013904223u; return (float) ((seed >> 8) & 0xffff) / 65536.0f; }
static struct htp_context ctx;

enum { N = 1024 };
static const char * const names[] = { "", "tiled q8_0", "tiled q8_1", "flat q8_0", "flat q8_1", "row q8_0" };

int main(void) {
    SIM_ACQUIRE_HVX;
    (void) ctx;
    static float   x[N] __attribute__((aligned(128)));
    static uint8_t y[N / 128 * 4 * 1280 + 4096] __attribute__((aligned(128)));
    static const float mags[] = { 5e-4f, 2e-3f, 8e-3f, 0.05f, 1.0f, 100.0f, 6e4f, 1e6f };
    int bad = 0;
    float worst = 99;
    for (int m = 0; m < 8; m++) {
        for (int i = 0; i < N; i++) x[i] = (u01() * 2 - 1) * mags[m];
        if (m == 4) for (int i = 128; i < 256; i++) x[i] = 0;  // a block of zeros
        memset(y, 0x5a, sizeof(y));
        if (CASE == 1) quantize_row_f32_q8_0_tiled(x, y, N);
        if (CASE == 2) quantize_row_f32_q8_1_tiled(x, y, N);
        if (CASE == 3) quantize_row_f32_q8_0_flat(x, y, N);
        if (CASE == 4) quantize_row_f32_q8_1_flat(x, y, N);
        if (CASE == 5) hvx_quantize_row_q8_0_f32(y, x, N);
        double sg = 0, en = 0, ei = 0;
        const int span = CASE == 1 ? 128 : 32;  // values that share a scale
        for (int b = 0; b < N / 32; b++) {
            const int8_t * q; uint16_t u; int8_t t[32];
            if (CASE <= 2) {  // 8 vectors of 4 values replicated, then the scale
                const uint8_t * p = y + (size_t) b * (CASE == 1 ? 1152 : 1280);
                for (int j = 0; j < 8; j++) memcpy(t + 4 * j, p + j * 128, 4);
                memcpy(&u, p + 8 * 128, 2); q = t;
            } else if (CASE <= 4) {  // all quants, then a scale a block, or the scale and the scaled sum
                q = (const int8_t *) y + b * 32; memcpy(&u, y + N + (size_t) b * (CASE == 3 ? 2 : 4), 2);
            } else {
                const block_q8_0 * k = (const block_q8_0 *) y + b; q = k->qs; memcpy(&u, &k->d, 2);
            }
            __fp16 dh; memcpy(&dh, &u, 2);
            float d = (float) dh, mx = 0;
#ifdef CONTROL
            d *= 1.02f;  // the check must notice a scale 2 % off
#endif
            for (int i = 0; i < span; i++) mx = fmaxf(mx, fabsf(x[b * 32 / span * span + i]));
            const float di = mx / 127.0f;
            for (int i = 0; i < 32; i++) {
                const float v = x[b * 32 + i], id = di > 0 ? roundf(v / di) * di : 0, g = (float) q[i] * d;
                sg += v * v; en += (v - g) * (v - g); ei += (v - id) * (v - id);
            }
        }
        const float snr = 10 * log10f(sg / (en + 1e-30)), ideal = 10 * log10f(sg / (ei + 1e-30));
        const int wrong = !(snr > ideal - 1.0f);
        printf("  max %8.1e: %5.1f dB, ideal 8-bit %5.1f%s\n", mags[m], snr, ideal, wrong ? "  <" : "");
        bad += wrong;
        if (!(snr - ideal > worst)) worst = snr - ideal;
    }
    printf("simtest quantizer %s: worst %.2f dB against ideal, %d of 8 ranges off %s\n", names[CASE], worst, bad, bad ? "WRONG" : "ok");
    return bad != 0;
}
