// The NPU's operations on the Hexagon simulator: worker threads, DMA and the HMX queue are direct calls.
#include <stdio.h>
#include <stdint.h>
#include <string.h>
#include <math.h>
#include <stdlib.h>
#include <hexagon_standalone.h>
#include <hexagon_sim_timer.h>
#include "hex-dma.h"
#include "hvx-utils.h"
#include "htp-ctx.h"
static int sim_run(worker_callback_t f, void * d, unsigned int n) { for (unsigned int i = 0; i < n; i++) f(n, i, d); return 1; }
static dma_ptr  sim_q[64];
static unsigned sim_w, sim_r, sim_slot;
static bool sim_push(dma_ptr p, size_t ds, size_t ss, size_t rs, size_t nr) {
    for (size_t i = 0; i < nr; i++) memcpy((uint8_t *) p.dst + i * ds, (const uint8_t *) p.src + i * ss, rs);
    sim_q[sim_w++ & 63] = p;
    return true;
}
static dma_ptr sim_pop(void) { return sim_q[sim_r++ & 63]; }
static bool sim_hmx(struct hmx_queue_desc d) { d.func(d.data); return true; }
#define dma_queue_push(q, p, ds, ss, rs, nr) sim_push((p), (ds), (ss), (rs), (nr))
#define dma_cache_push(q, c, s, ds, ss, rs, nr) sim_push(dma_make_ptr((c)->base + (sim_slot++ % (c)->capacity) * (c)->line_size, (s)), (ds), (ss), (rs), (nr))
#define dma_queue_pop(q) sim_pop()
#define dma_queue_flush(q) ((void) 0)
#define hmx_queue_push(q, d) sim_hmx(d)
#define hmx_queue_pop(q) ((void) 0)
#undef work_queue_run
#define work_queue_run(q, f, d, n) sim_run((f), (d), (n))
void HAP_debug_v2(int level, const char * file, int line, const char * format, ...) { printf("FARF %s:%d %s\n", file, line, format); }
void HAP_debug_runtime(int level, const char * file, int line, const char * format, ...) { printf("FARF %s:%d %s\n", file, line, format); }
static struct htp_context ctx;
static struct htp_ops_context octx;
static uint32_t seed = 7;
static float frnd(void) { seed = seed * 1664525u + 1013904223u; return (float) ((seed >> 8) & 0xffff) / 32768.0f - 1.0f; }
static float gauss(void) { return (frnd() + frnd() + frnd() + frnd()) * 0.87f; }
static void sim_start(int threads) {
    uint32_t ssr;
    __asm__ volatile("%0 = ssr" : "=r"(ssr));
    ssr |= (1u << 26);
    __asm__ volatile("ssr = %0; isync" : : "r"(ssr));
    const uint32_t vb = __rdcfg(__vtcm_base) << 16;
    for (uint32_t off = 0; off < (8u << 20); off += (1u << 20)) add_translation((void *) (vb + off), (void *) (vb + off), 0);
    ctx.n_threads = threads; ctx.n_threads_div = init_fastdiv_values(threads); ctx.vtcm_base = (uint8_t *) vb; ctx.vtcm_size = 4u << 20; ctx.mdev.count = 1; ctx.hmx_enabled = true;
    octx.ctx = &ctx; octx.n_threads = threads; octx.n_threads_div = ctx.n_threads_div;
}
static struct htp_tensor tens(void * p, int type, int esz, int a, int b, int c, int d) {
    struct htp_tensor t; memset(&t, 0, sizeof(t));
    t.data = (uint32_t) p; t.type = type; t.ne[0] = a; t.ne[1] = b; t.ne[2] = c; t.ne[3] = d;
    t.nb[0] = esz; t.nb[1] = esz * a; t.nb[2] = t.nb[1] * b; t.nb[3] = t.nb[2] * c; t.size = t.nb[3] * d;
    return t;
}
