// dit/355 on the Hexagon simulator: the depthwise convolution with its channels first against the sums in double precision, for a picture wider and narrower
// than the kernel, widths that leave a rest of 1 to 3, one strip a thread and several, and nothing written past the picture. A turned kernel must be seen.
#include <stdio.h>
#include <stdint.h>
#include <string.h>
#include <stdlib.h>
#include <math.h>
#include <hexagon_standalone.h>
#include <hexagon_sim_timer.h>
#ifndef HAS_DW
int main(void) { printf("dwtest: FAIL\n"); return 1; }
#else
#include "hex-dma.h"
#include "hvx-utils.h"
#include "htp-ctx.h"

static dma_ptr  sim_q[64];
static unsigned sim_w, sim_r;
static int sim_run(worker_callback_t f, void * d, unsigned int n) { for (unsigned int i = 0; i < n; i++) f(n, i, d); return 1; }
static bool sim_push(dma_ptr p, size_t ds, size_t ss, size_t rs, size_t nr) {
    for (size_t i = 0; i < nr; i++) memcpy((uint8_t *) p.dst + i * ds, (const uint8_t *) p.src + i * ss, rs);
    sim_q[sim_w++ & 63] = p;
    return true;
}
#define dma_queue_push(q, p, ds, ss, rs, nr) sim_push((p), (ds), (ss), (rs), (nr))
#define dma_queue_flush(q) ((void) (sim_r = sim_w))
#undef work_queue_run
#define work_queue_run(q, f, d, n) sim_run((f), (d), (n))
#include "conv2d-dw-ops.c"
void HAP_debug_v2(int level, const char * file, int line, const char * format, ...) { printf("FARF %s:%d %s\n", file, line, format); }
void HAP_debug_runtime(int level, const char * file, int line, const char * format, ...) { printf("FARF %s:%d %s\n", file, line, format); }

static struct htp_context ctx;
static uint32_t seed = 7;
static float frnd(void) { seed = seed * 1664525u + 1013904223u; return (float) ((seed >> 8) & 0xffff) / 32768.0f - 1.0f; }
static float * mem(size_t n) { float * p = memalign(128, n * 4 + 128); for (size_t i = 0; i < n; i++) p[i] = frnd(); for (size_t i = n; i < n + 32; i++) p[i] = -7.0f; return p; }

static int one(int C, int W, int H, int K, size_t vtcm, int cycles) {
    float * x = mem((size_t) C * W * H), * k = mem((size_t) C * K * K), * y = mem((size_t) C * W * H);
    struct htp_tensor tx = { 0 }, tk = { 0 }, ty = { 0 };
    tx.type = tk.type = ty.type = HTP_TYPE_F32;
    tx.data = (uint32_t) (uintptr_t) x; tk.data = (uint32_t) (uintptr_t) k; ty.data = (uint32_t) (uintptr_t) y;
    tx.ne[0] = ty.ne[0] = W; tx.ne[1] = ty.ne[1] = H; tx.ne[2] = ty.ne[2] = C; tx.ne[3] = ty.ne[3] = 1;
    tx.nb[2] = ty.nb[2] = 4; tx.nb[0] = ty.nb[0] = C * 4; tx.nb[1] = ty.nb[1] = C * 4 * W; tx.nb[3] = ty.nb[3] = C * 4 * W * H;
    tk.ne[0] = tk.ne[1] = K; tk.ne[2] = 1; tk.ne[3] = C; tk.nb[3] = 4; tk.nb[0] = C * 4; tk.nb[1] = C * 4 * K; tk.nb[2] = C * 4 * K * K;
    struct htp_ops_context o; memset(&o, 0, sizeof(o));
    o.ctx = &ctx; o.op = HTP_OP_CONV_2D_DW; o.n_threads = ctx.n_threads; o.src[0] = &tk; o.src[1] = &tx; o.dst = &ty;
    o.op_params[0] = o.op_params[1] = o.op_params[4] = o.op_params[5] = 1; o.op_params[2] = o.op_params[3] = K / 2;
    ctx.vtcm_size = vtcm; memset(ctx.vtcm_base, 0x5a, vtcm); sim_w = sim_r = 0;
    const unsigned long long t0 = hexagon_sim_read_pcycles();
    const int rc = op_conv_2d_dw(&o);
    const unsigned long long t = hexagon_sim_read_pcycles() - t0;
    double worst = 0, turned = 0;
    for (int j = 0; j < H; j++) for (int i = 0; i < W; i++) for (int c = 0; c < C; c += cycles ? 37 : 1) {
        double want = 0, size = 0, other = 0;
        for (int b = 0; b < K; b++) for (int a = 0; a < K; a++) {
            const int yy = j + b - K / 2, xx = i + a - K / 2;
            if (yy < 0 || yy >= H || xx < 0 || xx >= W) continue;
            const double v = x[((size_t) yy * W + xx) * C + c];
            want += v * k[(b * K + a) * C + c]; size += fabs(v * k[(b * K + a) * C + c]); other += v * k[(a * K + b) * C + c];
        }
        const double got = y[((size_t) j * W + i) * C + c];
        worst = fmax(worst, fabs(got - want) / (size + 1e-9)); turned = fmax(turned, fabs(got - other) / (size + 1e-9));
        if (!isfinite(got)) worst = 1e9;
    }
    int past = 0;
    for (int i = 0; i < 32; i++) past += y[(size_t) C * W * H + i] != -7.0f;
    const int bad = rc != HTP_STATUS_OK || !(worst < 1e-6) || (K > 1 && !(turned > 0.01)) || past;
    printf("dwtest: %d channels %dx%d kernel %d vtcm %u: worst %.2e of the sum of sizes, turned %.2e, past %d, rc %d %s\n", C, W, H, K, (unsigned) vtcm, worst, turned, past, rc, bad ? "WRONG" : "ok");
    if (cycles) printf("dwtest: %.2f cycles for 32 products\n", (double) t / ((double) C / 32 * W * H * K * K));
    free(x); free(k); free(y);
    return bad;
}

int main(void) {
    SIM_ACQUIRE_HVX;
    static uint8_t vtcm[1 << 21] __attribute__((aligned(4096)));
    ctx.vtcm_base = vtcm; ctx.n_threads = 3;
    int bad = one(96, 16, 9, 7, 1 << 21, 0);
    bad += one(128, 13, 8, 7, 1 << 21, 0);   // strips of unequal width
    bad += one(256, 14, 8, 7, 3 * 34000, 0); // VTCM for one vector a thread
    bad += one(64, 15, 2, 5, 1 << 21, 0);    // lower than the kernel, and a thread without work
    bad += one(32, 3, 12, 7, 1 << 21, 0);    // narrower than the kernel
    bad += one(384, 32, 12, 7, 1 << 21, 1);
    bad += one(96, 16, 9, 7, 3 * 1000, 0) == 0;  // too little VTCM must be refused (counted as wrong above)
    printf("dwtest: %s\n", bad ? "FAIL" : "PASS");
    return bad;
}
#endif
