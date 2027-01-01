// dit/222 on the Hexagon simulator: hmx_mm_2d_f32 itself, with worker threads, DMA and HMX queue as direct calls (as sim-mm-ex/simtest.c). 160 rows in blocks
// of 64, 192 columns in blocks of 64. A writer outside the loop puts 128 bytes into the activation tiles, rows 96 to 127, just before the sixth HMX job.
// The guard must say so, name the block and the stripe, stay silent without a writer, and never change an output.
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
static int       jobs, spoil_at;  // the job before which the outside writer writes, 0: never
static uint8_t * spoil;
static bool sim_hmx(struct hmx_queue_desc d) {
    if (++jobs == spoil_at) { for (int i = 0; i < 64; i++) ((volatile uint16_t *) spoil)[i] = 0x5400; }  // 64.0
    d.func(d.data);
    return true;
}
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
#include "qknorm-rope-ops.c"
void HAP_debug_v2(int level, const char * file, int line, const char * format, ...) { printf("FARF %s:%d %s\n", file, line, format); }
void HAP_debug_runtime(int level, const char * file, int line, const char * format, ...) { printf("FARF %s:%d %s\n", file, line, format); }

enum { K = 256, N = 192, M = 160, MC = 64, NC = 64 };
static struct htp_context ctx;
static uint32_t seed = 7;
static float frnd(void) { seed = seed * 1664525u + 1013904223u; return (float) ((seed >> 8) & 0xffff) / 32768.0f - 1.0f; }

static int product(float * dst, const float * x, const uint8_t * w, bool guard, int spoil_job) {
    const struct fastdiv_values one = init_fastdiv_values(1), k_div = init_fastdiv_values(K);
    struct htp_mm_hmx_vtcm_layout L;
    htp_mm_hmx_vtcm_layout_build(&L, HTP_MM_KERNEL_HMX_2D, HTP_TYPE_F16, K, MC, NC, 1, false, true, 1, 0);
    memset(ctx.vtcm_base, 0x5a, ctx.vtcm_size);
    memset(dst, 0, M * N * 4);
    sim_w = sim_r = 0; jobs = 0; spoil_at = spoil_job; spoil = ctx.vtcm_base + L.off_act + 32 * K * 2 + 4096;
#ifdef HAS_GUARD
    memset(ctx.nm_act, 0, sizeof(ctx.nm_act));
    ctx.nm_act_op = 9;
    ctx.octx.flags = guard ? HTP_OPFLAGS_ACT_GUARD : 0;
#endif
    return hmx_mm_2d_f32(&ctx, dst, NULL, x, w, M, K, N, K, K * 2, HTP_TYPE_F16, K, N, 0, N, MC, NC, 1, ctx.n_threads, 1, &one, &k_div, 0, 0, L.total_bytes, 1.0f, NULL, NULL, 0, 0);
}

static uint32_t word(int w) {
#ifdef HAS_GUARD
    return ctx.nm_act[w];
#else
    return 0;
#endif
}

int main(void) {
    SIM_ACQUIRE_HVX;
    uint32_t ssr;
    __asm__ volatile("%0 = ssr" : "=r"(ssr));
    ssr |= (1u << 26);
    __asm__ volatile("ssr = %0; isync" : : "r"(ssr));
    const uint32_t vb = __rdcfg(__vtcm_base) << 16;
    for (uint32_t off = 0; off < (8u << 20); off += (1u << 20)) add_translation((void *) (vb + off), (void *) (vb + off), 0);
    ctx.n_threads = 3; ctx.n_threads_div = init_fastdiv_values(3); ctx.vtcm_base = (uint8_t *) vb; ctx.vtcm_size = 1u << 20; ctx.mdev.count = 1;

    float * x = memalign(128, M * K * 4), * a = memalign(128, M * N * 4), * b = memalign(128, M * N * 4), * c = memalign(128, M * N * 4), * d = memalign(128, M * N * 4);
    __fp16 * w = memalign(128, K * N * 2);
    for (int i = 0; i < M * K; i++) x[i] = frnd();
    for (int i = 0; i < K * N; i++) w[i] = (__fp16) (0.1f * frnd());
    int bad = 0;

    bad += product(a, x, (uint8_t *) w, false, 0) != 0;
    const uint32_t off = word(0);
    float e = 0, r = 0;
    for (int m = 0; m < M; m += 7) for (int n = 0; n < N; n += 5) {
        float s = 0;
        for (int k = 0; k < K; k++) s += x[m * K + k] * (float) w[n * K + k];
        e += (a[m * N + n] - s) * (a[m * N + n] - s); r += s * s;
    }
    int zeros = 0; for (int i = 0; i < M * N; i++) zeros += a[i] == 0.0f;
    printf("guardtest: stock source: %d of %d outputs are zero, return %d\n", zeros, M * N, bad);
    const float rel = sqrtf(e / r);
    printf("guardtest: the product itself, rel-err %.4f; row blocks checked with the guard off: %u\n", rel, (unsigned) off);
    if (!(rel < 0.01f)) { printf("guardtest: BENCH BROKEN\n"); return 2; }
    bad += off != 0;

    bad += product(b, x, (uint8_t *) w, true, 0) != 0;
    const int same = !memcmp(a, b, M * N * 4);
    printf("guardtest: guard on, no writer: %u checked, %u changed, outputs %s\n", (unsigned) word(0), (unsigned) word(1), same ? "the same" : "DIFFER");
    bad += !same || word(0) != 3 || word(1) != 0;

    bad += product(c, x, (uint8_t *) w, false, 6) != 0;
    bad += product(d, x, (uint8_t *) w, true, 6) != 0;
    int hit = 0, outside = 0;
    for (int m = 0; m < M; m++) for (int n = 0; n < N; n++) if (d[m * N + n] != a[m * N + n]) { hit++; outside += !(m >= 96 && m < 128 && n >= 128); }
    const int same2 = !memcmp(c, d, M * N * 4);
    printf("guardtest: a writer: %d outputs spoiled, %d of them outside rows 96-127, columns 128-191; %u checked, %u changed, op %u row %u of %u, stripes 0x%x; outputs %s guard off\n", hit, outside,
           (unsigned) word(0), (unsigned) word(1), (unsigned) word(3), (unsigned) word(4), (unsigned) word(5), (unsigned) word(6), same2 ? "as with the" : "NOT as with the");
    if (!hit || outside) { printf("guardtest: BENCH BROKEN\n"); return 2; }
    bad += !same2 || word(0) != 3 || word(1) != 1 || word(3) != 9 || word(4) != 64 || word(5) != 64 || word(6) != 2;
    printf("guardtest: %s\n", bad ? "FAIL" : "PASS");
    return bad;
}
