// dit/356 on the Hexagon simulator: hmx_mm_2d_f32 itself, with worker threads, DMA and HMX queue as direct calls (as guardtest.c). Without a fault the check must be
// silent and change no byte, whatever the block length and with rows of huge values. Then one fault at a time, put in as the real ones could come: into the weights'
// copy, their tiles, the rows' tiles or the result of one job. Each must be found and repaired: the bytes of a clean run. A fault that stays ends after two more passes.
#include <stdio.h>
#include <stdint.h>
#include <string.h>
#include <math.h>
#include <stdlib.h>
#include <hexagon_standalone.h>

#include "hex-dma.h"
#include "hvx-utils.h"
#include "htp-ctx.h"

enum { NONE, AT_COPY, AT_LATE, AT_TILES, AT_ROWS, AT_SKIP, AT_ZERO, AT_BIG, AT_FIRST, AT_STAYS, AT_STAYS_OTHER, AT_ONE, AT_N };
static const char * const at_name[AT_N] = { "none", "the weights' copy", "weights there only after the DMA said done", "the weights' tiles", "the rows' tiles", "a job that never ran",
    "a result of zeros", "a result of 65504", "the first block's weights", "zeros in every pass", "other numbers in every pass", "one value" };
static int       where, at_job, at_push, jobs, pushes, threads = 3;  // the fault comes before or after job at_job, or in the copy at_push, both counted from 1
static uint8_t * spoil, * late_dst;
static uint8_t   late_real[128];
static const uint8_t * w_from, * w_to;  // only the weights' copies count, the rows come by DMA too
static int       pops;
#define OF_W(p) ((const uint8_t *) (p).src >= w_from && (const uint8_t *) (p).src < w_to)
static float     delta;
static void junk(void * p, int seed) { for (int i = 0; i < 64; i++) ((volatile uint16_t *) p)[i] = 0x5000 + ((i * 37 + seed * 101) & 0x3ff); }  // 32 to 64

static int sim_run(worker_callback_t f, void * d, unsigned int n) {
    for (unsigned int i = 0; i < n; i++) f(n, i, d);
    if (late_dst) { memcpy(late_dst, late_real, 128); late_dst = NULL; }
    return 1;
}
static dma_ptr  sim_q[64];
static unsigned sim_w, sim_r;
static bool sim_push(dma_ptr p, size_t ds, size_t ss, size_t rs, size_t nr) {
    for (size_t i = 0; i < nr; i++) memcpy((uint8_t *) p.dst + i * ds, (const uint8_t *) p.src + i * ss, rs);
    if (OF_W(p) && ++pushes == at_push && (where == AT_COPY || where == AT_FIRST)) junk(p.dst, 1);
    sim_q[sim_w++ & 63] = p;
    return true;
}
static dma_ptr sim_pop(void) {
    dma_ptr p = sim_q[sim_r++ & 63];
    if (OF_W(p) && ++pops == at_push && where == AT_LATE) { late_dst = (uint8_t *) p.dst; memcpy(late_real, late_dst, 128); junk(late_dst, 1); }
    return p;
}
static void sim_result(void * job, int n);
static bool sim_hmx(struct hmx_queue_desc d) {
    jobs++;
    if (jobs == at_job && (where == AT_TILES || where == AT_ROWS)) junk(spoil, 1);
    if (!(jobs == at_job && where == AT_SKIP)) d.func(d.data);
    sim_result(d.data, jobs);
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
static float worst;  // how near a clean row comes to what it is allowed
#define NM_MMC_WATCH(d, room) do { const float q = (room) > 0 ? fabsf(d) / (NM_MMC_EPS * sqrtf(room)) : 0; if (q > worst) worst = q; } while (0)
#include "matmul-ops.c"
#include "qknorm-rope-ops.c"
#include "matmul-w8a8.c"
void HAP_debug_v2(int level, const char * file, int line, const char * format, ...) { printf("FARF %s:%d %s\n", file, line, format); }
void HAP_debug_runtime(int level, const char * file, int line, const char * format, ...) { printf("FARF %s:%d %s\n", file, line, format); }

static void sim_result(void * data, int n) {
    const hmx_matmul_job_t * j = (const hmx_matmul_job_t *) data;
    volatile uint16_t * o = (volatile uint16_t *) j->output; const uint32_t all = j->n_row_tiles * j->n_col_tiles * 1024;
    if (n == at_job && (where == AT_ZERO || where == AT_BIG)) { for (uint32_t i = 0; i < all; i++) o[i] = where == AT_BIG ? 0x7bff : 0; }
    // two passes give the same zeros, and the block is left: the job after them is the next block's
    if (n >= at_job && (n - at_job) % 3 == 0 && n < at_job + 6 && where == AT_STAYS) { for (uint32_t i = 0; i < all; i++) o[i] = 0; }
    if (n >= at_job && (n - at_job) % 3 == 0 && n < at_job + 9 && where == AT_STAYS_OTHER) { junk((void *) o, n); }
    if (n == at_job && where == AT_ONE) { __fp16 * f = (__fp16 *) j->output; f[70] = (__fp16) ((float) f[70] + delta); }
}

enum { K = 512, N = 192, NC = 64, MMAX = 640 };
static struct htp_context ctx;
static uint32_t seed = 7;
static float frnd(void) { seed = seed * 1664525u + 1013904223u; return (float) ((seed >> 8) & 0xffff) / 32768.0f - 1.0f; }
static unsigned long long cycles;

static int product(float * dst, const float * src2, const float * x, const uint8_t * w, int M, int MC, bool check, int fault, int job, int push) {
    const struct fastdiv_values one = init_fastdiv_values(1), k_div = init_fastdiv_values(K);
    struct htp_mm_hmx_vtcm_layout L;
    htp_mm_hmx_vtcm_layout_build(&L, HTP_MM_KERNEL_HMX_2D, HTP_TYPE_F16, K, MC, NC, 1, false, true, 1, 0);
    if (L.total_bytes > ctx.vtcm_size) { printf("checktest: BENCH BROKEN, %u bytes of VTCM\n", (unsigned) L.total_bytes); return -2; }
    memset(ctx.vtcm_base, 0x5a, L.total_bytes);
    if (!src2) memset(dst, 0, M * N * 4);
    sim_w = sim_r = 0; jobs = pushes = pops = 0; w_from = w; w_to = w + K * N * 2; late_dst = NULL; where = fault; at_job = job; at_push = push; worst = 0;
    spoil = ctx.vtcm_base + (fault == AT_TILES ? L.off_scratch[((job - 1) % 3) % 2] : L.off_act + 32 * K * 2) + 4096;
#ifdef HAS_MMC
    memset(ctx.nm_mmc, 0, sizeof(ctx.nm_mmc));
    ctx.nm_act_op = 9;
    ctx.octx.flags = check ? HTP_OPFLAGS_MM_CHECK : 0;
#endif
    const unsigned long long t0 = hexagon_sim_read_pcycles();
    const int r = hmx_mm_2d_f32(&ctx, dst, src2, x, w, M, K, N, K, K * 2, HTP_TYPE_F16, K, N, src2 ? N : 0, N, MC, NC, 1, ctx.n_threads, 1, &one, &k_div, 0, 0, L.total_bytes, 1.0f, NULL, NULL, 0, 0);
    cycles = hexagon_sim_read_pcycles() - t0;
    return r;
}

static unsigned word(int w) {
#ifdef HAS_MMC
    return ctx.nm_mmc[w];
#else
    return 0;
#endif
}
static bool words(unsigned checked, unsigned fixed, unsigned left, unsigned first, unsigned skipped) {
    return word(0) == checked && word(1) == fixed && word(2) == left && word(3) == first && word(4) == skipped;
}

int main(void) {
    SIM_ACQUIRE_HVX;
    uint32_t ssr;
    __asm__ volatile("%0 = ssr" : "=r"(ssr));
    ssr |= (1u << 26);
    __asm__ volatile("ssr = %0; isync" : : "r"(ssr));
    const uint32_t vb = __rdcfg(__vtcm_base) << 16;
    for (uint32_t off = 0; off < (8u << 20); off += (1u << 20)) add_translation((void *) (vb + off), (void *) (vb + off), 0);
    ctx.n_threads = 3; ctx.n_threads_div = init_fastdiv_values(3); ctx.vtcm_base = (uint8_t *) vb; ctx.vtcm_size = 2u << 20; ctx.mdev.count = 1;

    float * x = memalign(128, MMAX * K * 4), * a = memalign(128, MMAX * N * 4), * b = memalign(128, MMAX * N * 4), * c = memalign(128, MMAX * N * 4);
    __fp16 * w = memalign(128, K * N * 2);
    for (int i = 0; i < K * N; i++) w[i] = (__fp16) (0.1f * frnd());
    int bad = 0;
    // without a fault: kinds of rows, and the row blocks the engine gives H3
    static const char * const kind_name[] = { "even rows", "a huge value in every third row", "rows of very different size", "tiny rows" };
    for (int kind = 0; kind < 4; kind++) {
        for (int i = 0; i < MMAX * K; i++) {
            x[i] = frnd();
            if (kind == 1 && i % K == 77 && i / K % 3 == 0) x[i] = 3000.0f;
            if (kind == 2) x[i] *= powf(10.0f, (float) (i / K % 7 - 3));
            if (kind == 3) x[i] *= 1e-3f;
        }
        static const int mc[3] = { 96, 224, 320 };
        for (int t = 0; t < 3; t++) {
            const int M = mc[t] * 2 - 27 * (t == 1);  // one with a last block that is not whole
            bad += product(a, NULL, x, (uint8_t *) w, M, mc[t], false, NONE, 0, 0) != 0; const unsigned long long plain = cycles;
            bad += product(b, NULL, x, (uint8_t *) w, M, mc[t], true, NONE, 0, 0) != 0;
            const bool same = !memcmp(a, b, M * N * 4), ok = same && words(2, 0, 0, 0, 0) && worst < 0.25f;
            printf("checktest: %s, %s, blocks of %d: %u checked, %u wrong, nearest row at %.3f of what is allowed, %.0f %% more cycles, outputs %s\n", ok ? "ok" : "WRONG", kind_name[kind], mc[t], word(0), word(1) + word(2) + word(3),
                   worst, 100.0 * ((double) cycles / plain - 1), same ? "the same" : "DIFFER");
            bad += !ok;
        }
    }
    for (int i = 0; i < MMAX * K; i++) x[i] = frnd();
    enum { M = 288, MC = 96 };  // three blocks of three jobs; the second block's second job is 5, its weights the 5th copy
    bad += product(a, NULL, x, (uint8_t *) w, M, MC, false, NONE, 0, 0) != 0;
    if (jobs != 9 || pushes != 9) { printf("checktest: BENCH BROKEN, %d jobs, %d copies\n", jobs, pushes); return 2; }
    for (int f = AT_COPY; f <= AT_FIRST; f++) {
        const int push = f == AT_FIRST ? 2 : 5;
        product(c, NULL, x, (uint8_t *) w, M, MC, false, f, 5, push);
        if (!memcmp(a, c, M * N * 4)) { printf("checktest: BENCH BROKEN, %s changed nothing\n", at_name[f]); return 2; }
        bad += product(b, NULL, x, (uint8_t *) w, M, MC, true, f, 5, push) != 0;
        const bool same = !memcmp(a, b, M * N * 4);
        const bool ok = same && (f == AT_FIRST ? words(5, 0, 0, 1, 0) : words(3, 1, 0, 0, 0)) && word(5) == 9 && word(6) == MC && word(7) >> 16 == MC && (word(7) & 0xffff) > 0;
        printf("checktest: %s, fault in %s: %u checked, %u repaired, %u left, %u begun again, op %u row %u, %u of %u rows, %d jobs, output %s\n", ok ? "ok" : "WRONG", at_name[f], word(0), word(1), word(2), word(3),
               word(5), word(6), word(7) & 0xffff, word(7) >> 16, jobs, same ? "repaired" : "STILL WRONG");
        bad += !ok;
    }
    for (int f = AT_STAYS; f <= AT_STAYS_OTHER; f++) {  // the same wrong result again ends one pass sooner
        bad += product(b, NULL, x, (uint8_t *) w, M, MC, true, f, 5, 0) != 0;
        const bool rest = !memcmp(a, b, MC * N * 4) && !memcmp(a + 2 * MC * N, b + 2 * MC * N, MC * N * 4);
        const bool ok = rest && words(3, 0, 1, 0, 0) && jobs == (f == AT_STAYS ? 12 : 15);
        printf("checktest: %s, %s: %u checked, %u repaired, %u left, %d jobs, the other blocks %s\n", ok ? "ok" : "WRONG", at_name[f], word(0), word(1), word(2), jobs, rest ? "right" : "WRONG");
        bad += !ok;
    }
    // one value of a result, off by a part of its row's length (here about sqrt(N) * 1.3): where the check begins to see it
    float len = 0; for (int i = 0; i < N; i++) len += a[MC * N + i] * a[MC * N + i];
    len = sqrtf(len);
    for (int p = 0; p < 6; p++) {
        static const float part[6] = { 0.002f, 0.005f, 0.01f, 0.02f, 0.05f, 0.2f };
        delta = part[p] * len;
        bad += product(b, NULL, x, (uint8_t *) w, M, MC, true, AT_ONE, 5, 0) != 0;
        const bool seen = word(1) == 1, ok = p < 3 || (seen && !memcmp(a, b, M * N * 4));
        printf("checktest: %s, one value off by %.3f of its row: %s\n", ok ? "ok" : "WRONG", part[p], seen ? "seen and repaired" : "not seen");
        bad += !ok;
    }
    // a product that leaves 16 bits cannot fit: no endless work, the same bytes as without the check
    for (int i = 0; i < K; i++) { x[(MC + 3) * K + i] = w[5 * K + i] > 0 ? 9000.0f : -9000.0f; }
    bad += product(a, NULL, x, (uint8_t *) w, M, MC, false, NONE, 0, 0) != 0;
    bad += product(b, NULL, x, (uint8_t *) w, M, MC, true, NONE, 0, 0) != 0;
    { const bool same = !memcmp(a, b, M * N * 4), ok = same && word(0) == 3 && word(1) == 0 && word(3) == 0 && jobs <= 15;
      printf("checktest: %s, a row too big for 16 bits: %u checked, %u left, %d jobs, outputs %s\n", ok ? "ok" : "WRONG", word(0), word(2), jobs, same ? "the same" : "DIFFER"); bad += !ok; }
    for (int i = 0; i < M * K; i++) x[i] = frnd();
    // a residual that lies where the result goes: it cannot be computed twice, so it is left alone and counted
    for (int i = 0; i < M * N; i++) a[i] = b[i] = frnd();
    bad += product(a, a, x, (uint8_t *) w, M, MC, false, NONE, 0, 0) != 0;
    bad += product(b, b, x, (uint8_t *) w, M, MC, true, NONE, 0, 0) != 0;
    { const bool same = !memcmp(a, b, M * N * 4), ok = same && words(0, 0, 0, 0, 1) && jobs == 9;
      printf("checktest: %s, a residual in the result's place: %u checked, %u left alone, outputs %s\n", ok ? "ok" : "WRONG", word(0), word(4), same ? "the same" : "DIFFER"); bad += !ok; }
    for (int i = 0; i < M * N; i++) c[i] = frnd();
    bad += product(a, NULL, x, (uint8_t *) w, M, MC, false, NONE, 0, 0) != 0; memset(b, 0, M * N * 4);
    bad += product(b, c, x, (uint8_t *) w, M, MC, true, AT_TILES, 5, 0) != 0;
    { float e = 0; for (int i = 0; i < M * N; i++) { const float d = fabsf(b[i] - (a[i] + c[i])); if (d > e) e = d; }
      const bool ok = e < 1e-5f && words(3, 1, 0, 0, 0);
      printf("checktest: %s, a residual beside it and a fault: %u repaired, %.7f off at most\n", ok ? "ok" : "WRONG", word(1), e); bad += !ok; }
    printf("checktest: %s\n", bad ? "FAIL" : "PASS");
    return bad;
}
