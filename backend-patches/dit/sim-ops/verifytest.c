// spike-mm-verify on the Hexagon simulator: hmx_mm_2d_f32 itself, as in guardtest.c. 160 rows in blocks of 64, 192 columns in blocks of 64: three jobs a
// pass. A fault comes once, just before one HMX job: into the activation tiles or the weight tiles that job reads, or into the copy of its weights or of its activation, picked by where it is copied from. The check must find it, name the
// block, the column block and the part, and leave the output a run without a fault gives. Without a fault it must be silent and change nothing.
// Four more faults (2026-12-24): weights that arrive only after the DMA said done, a job reported done that never ran, and an output of zeros
// or of the largest number, as a job without its scale would leave.
#include <stdio.h>
#include <stdint.h>
#include <string.h>
#include <math.h>
#include <stdlib.h>
#include <hexagon_standalone.h>

#include "hex-dma.h"
#include "hvx-utils.h"
#include "htp-ctx.h"

static const void * late_src; static int late_nth;  // the nth copy from here is not there yet when it is popped: it comes when the next threaded step is over
static uint8_t late_real[128]; static uint8_t * late_dst;
static int sim_run(worker_callback_t f, void * d, unsigned int n) {
    for (unsigned int i = 0; i < n; i++) f(n, i, d);
    if (late_dst) { memcpy(late_dst, late_real, 128); late_dst = NULL; }
    return 1;
}
static dma_ptr   sim_q[64];
static unsigned  sim_w, sim_r;
static const void * bad_src;  // the copy from here goes wrong,
static int       bad_nth;   // the nth time
static float     bad_value;
static bool sim_push(dma_ptr p, size_t ds, size_t ss, size_t rs, size_t nr) {
    for (size_t i = 0; i < nr; i++) memcpy((uint8_t *) p.dst + i * ds, (const uint8_t *) p.src + i * ss, rs);
    if (p.src == bad_src && --bad_nth == 0) {
        for (int i = 0; i < 32; i++) { if (bad_value) ((volatile float *) p.dst)[i] = bad_value; else ((volatile uint16_t *) p.dst)[i] = 0x5400; }
    }
    sim_q[sim_w++ & 63] = p;
    return true;
}
static int wide;  // copies by HVX
static bool sim_push_wide(dma_ptr p, size_t ds, size_t ss, size_t rs, size_t nr) { wide++; return sim_push(p, ds, ss, rs, nr); }
static int cached, two_queues[2];  // pushes on the second, the cached queue
static dma_ptr sim_pop(void) {
    dma_ptr p = sim_q[sim_r++ & 63];
    if (p.src == late_src && --late_nth == 0) { late_dst = (uint8_t *) p.dst; memcpy(late_real, late_dst, 128); for (int i = 0; i < 64; i++) ((volatile uint16_t *) late_dst)[i] = 0x5400; }
    return p;
}
static int skip_at, fill_at; static uint16_t fill_with;
static void sim_fill(void * job);
static int       jobs, spoil_at;  // the job before which the fault comes, 0: never
static uint8_t * spoil;
static bool sim_hmx(struct hmx_queue_desc d) {
    if (++jobs == spoil_at) { for (int i = 0; i < 64; i++) ((volatile uint16_t *) spoil)[i] = 0x5400; }  // 64.0
    if (jobs != skip_at) d.func(d.data);
    if (jobs == fill_at) sim_fill(d.data);
    return true;
}
#undef worker_pool_run_func
#define worker_pool_run_func(p, f, d, n) sim_run((f), (d), (n))
#define dma_queue_push(q, p, ds, ss, rs, nr) (cached += (const void *) (q) == &two_queues[1], sim_push)((p), (ds), (ss), (rs), (nr))
#define dma_queue_push_wide(q, p, ds, ss, rs, nr) (cached += (const void *) (q) == &two_queues[1], sim_push_wide)((p), (ds), (ss), (rs), (nr))
#define dma_queue_pop(q) sim_pop()
#define dma_queue_flush(q) ((void) 0)
#define hmx_queue_push(q, d) sim_hmx(d)
#define hmx_queue_pop(q) ((void) 0)
#undef work_queue_run
#define work_queue_run(q, f, d, n) sim_run((f), (d), (n))
#include "matmul-ops.c"
#include "qknorm-rope-ops.c"
#include "matmul-w8a8.c"
static void sim_fill(void * data) {
    const hmx_matmul_job_t * j = (const hmx_matmul_job_t *) data;
    for (uint32_t i = 0; i < j->n_row_tiles * j->n_col_tiles * 1024; i++) ((volatile uint16_t *) j->output)[i] = fill_with;
}
void HAP_debug_v2(int level, const char * file, int line, const char * format, ...) { printf("FARF %s:%d %s\n", file, line, format); }
void HAP_debug_runtime(int level, const char * file, int line, const char * format, ...) { printf("FARF %s:%d %s\n", file, line, format); }

enum { K = 256, N = 192, M = 160, MC = 64, NC = 64 };
static struct htp_context ctx;
static uint32_t seed = 7;
static float frnd(void) { seed = seed * 1664525u + 1013904223u; return (float) ((seed >> 8) & 0xffff) / 32768.0f - 1.0f; }

enum { FLAG_VERIFY = 1, FLAG_HVX_COPY = 2, FLAG_CACHED = 4, AT_ACT = 0, AT_WEIGHT, AT_COPY, AT_ACT_COPY, AT_LATE, AT_SKIP, AT_ZERO, AT_BIG, AT_N };
static const char * const at_name[AT_N] = { "activation tiles", "weight tiles", "copied weights", "copied activation", "weights at done", "job never run", "output of zeros", "output of 65504" };
static int product(float * dst, const float * x, const uint8_t * w, int flags, int spoil_job, int where) {
    const struct fastdiv_values one = init_fastdiv_values(1), k_div = init_fastdiv_values(K);
    struct htp_mm_hmx_vtcm_layout L;
    htp_mm_hmx_vtcm_layout_build(&L, HTP_MM_KERNEL_HMX_2D, HTP_TYPE_F16, K, MC, NC, 1, false, true, 1, 0);
    memset(ctx.vtcm_base, 0x5a, ctx.vtcm_size);
    memset(dst, 0, M * N * 4);
    sim_w = sim_r = 0; jobs = wide = cached = 0; late_dst = NULL; late_src = spoil_job && where == AT_LATE ? (const void *) (w + NC * K * 2) : NULL; late_nth = (spoil_job + 1) / 3; skip_at = where == AT_SKIP ? spoil_job : 0;
    fill_at = where == AT_ZERO || where == AT_BIG ? spoil_job : 0; fill_with = where == AT_BIG ? 0x7bff : 0; spoil_at = where >= AT_COPY ? 0 : spoil_job;
    // The second row block's first pass, as job 5 or 8: its weights' second block is copied then for the 2nd or 3rd time, its first rows for the first.
    bad_src = !spoil_job ? NULL : where == AT_COPY ? (const void *) (w + NC * K * 2) : where == AT_ACT_COPY ? (const void *) (x + MC * K) : NULL;
    bad_nth = where == AT_COPY ? (spoil_job + 1) / 3 : 1; bad_value = where == AT_ACT_COPY ? 64.0f : 0.0f;
    spoil = ctx.vtcm_base + (where == AT_WEIGHT ? L.off_scratch[((spoil_job - 1) % 3) % 2] : L.off_act + 32 * K * 2) + 4096;
#ifdef HAS_VERIFY
    memset(ctx.nm_mmv, 0, sizeof(ctx.nm_mmv));
    ctx.nm_act_op = 9;
    ctx.octx.flags = (flags & FLAG_VERIFY ? HTP_OPFLAGS_MM_VERIFY : 0) | (flags & FLAG_HVX_COPY ? HTP_OPFLAGS_MM_HVX_COPY : 0) | (flags & FLAG_CACHED ? HTP_OPFLAGS_MM_CACHED : 0);
#endif
    return hmx_mm_2d_f32(&ctx, dst, NULL, x, w, M, K, N, K, K * 2, HTP_TYPE_F16, K, N, 0, N, MC, NC, 1, ctx.n_threads, 1, &one, &k_div, 0, 0, L.total_bytes, 1.0f, NULL, NULL, 0, 0);
}

static unsigned word(int w) {
#ifdef HAS_VERIFY
    return ctx.nm_mmv[w];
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
    ctx.dma[0] = (dma_queue_t) &two_queues[0]; ctx.dma_cached[0] = (dma_queue_t) &two_queues[1];

    float * x = memalign(128, M * K * 4), * a = memalign(128, M * N * 4), * b = memalign(128, M * N * 4), * c = memalign(128, M * N * 4);
    __fp16 * w = memalign(128, K * N * 2);
    for (int i = 0; i < M * K; i++) x[i] = frnd();
    for (int i = 0; i < K * N; i++) w[i] = (__fp16) (0.1f * frnd());
    int bad = 0;
    bad += product(a, x, (uint8_t *) w, 0, 0, 0) != 0;
    float e = 0, r = 0;
    for (int m = 0; m < M; m += 7) for (int n = 0; n < N; n += 5) {
        float s = 0;
        for (int k = 0; k < K; k++) s += x[m * K + k] * (float) w[n * K + k];
        e += (a[m * N + n] - s) * (a[m * N + n] - s); r += s * s;
    }
    const float rel = sqrtf(e / r);
    printf("verifytest: the product itself, rel-err %.4f, %d jobs\n", rel, jobs);
    if (!(rel < 0.01f) || jobs != 9) { printf("verifytest: BENCH BROKEN\n"); return 2; }
    bad += word(0) != 0;

    for (int copy = 0; copy < 3; copy++) {
        bad += product(b, x, (uint8_t *) w, FLAG_VERIFY | (copy == 1 ? FLAG_HVX_COPY : copy == 2 ? FLAG_CACHED : 0), 0, 0) != 0;
        const int same = !memcmp(a, b, M * N * 4);
        printf("verifytest: no fault, weights by %s: %u checked, %u differed, %d jobs, %d copies by HVX, %d on the cached queue, %u not run, outputs %s\n", copy == 1 ? "HVX" : copy ? "DMA through the cache" : "DMA", word(0), word(1), jobs, wide, cached, word(13), same ? "the same" : "DIFFER");
        bad += !same || word(0) != 3 || word(1) != 0 || jobs != 18 || wide != (copy == 1 ? 18 : 0) || cached != (copy == 2 ? 18 : 0) || word(13) != 0 || word(18) != 0;
    }
    // Job 8 with the check: the second row block's first pass, its second column block. The same place without it is job 5.
    for (int where = AT_ACT; where < AT_N; where++) {
        bad += product(c, x, (uint8_t *) w, 0, 5, where) != 0;
        if (!memcmp(a, c, M * N * 4)) { printf("verifytest: BENCH BROKEN, the fault changed nothing\n"); return 2; }
        bad += product(b, x, (uint8_t *) w, FLAG_VERIFY, 8, where) != 0;
        const int same = !memcmp(a, b, M * N * 4);
        const unsigned col = word(5) & 0xffff, what = word(6);
        static const unsigned parts[AT_N] = { 8, 12, 30, 9, 28, 8, 8, 8 };  // bits: 1 activation, 2 copied, 4 tiles, 8 output, 16 at done
        const unsigned blocks = where == AT_ACT_COPY ? 3 : where == AT_ACT ? 2 : 1, alone = parts[where] == 8 ? MC * NC : 0;
        printf("verifytest: fault: %s: %u checked, %u differed, %u never agreed, op %u row %u, column block %u of %u bad, what 0x%x, %u not run, zeros %u then %u, big %u then %u of %u, %d jobs; output %s\n", at_name[where],
               word(0), word(1), word(2), word(3), word(4), col, word(5) >> 16, what, word(13), word(14), word(15), word(16), word(17), word(18), jobs, same ? "repaired" : "STILL WRONG");
        bad += !same || word(0) != 3 || word(1) != 1 || word(2) != 0 || word(3) != 9 || word(4) != 64 || col != (where == AT_ACT_COPY ? 0u : 1u) || what != parts[where] || word(5) >> 16 != blocks || jobs != 21;
        bad += word(13) != (where == AT_SKIP) || word(18) != alone || word(14) != (where == AT_ZERO ? alone : 0) || word(15) != 0 || word(16) != (where == AT_BIG ? alone : 0) || word(17) != 0;
    }
    printf("verifytest: %s\n", bad ? "FAIL" : "PASS");
    return bad;
}
