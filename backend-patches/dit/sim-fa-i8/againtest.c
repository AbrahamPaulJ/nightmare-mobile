// dit/341 on the Hexagon simulator: does a clean INT8 convolution (conv2d-w8a8.c whole, as the Qwen Image decoder uses it) give the same bytes every time?
// The same input again and again, with other leftovers in the VTCM and in the output, 1 to 4 threads and the tasks in another order. The third decode may be
// the judge only if nothing of that reaches the result. CONTROL leaves out one task of one repeat: it must be seen.
#include <stdio.h>
#include <stdlib.h>
#include <hexagon_standalone.h>

#include "hex-utils.h"
#include "hvx-utils.h"
#include "hmx-utils.h"
#include "hmx-queue.h"
#include "work-queue.h"
#include "htp-ctx.h"
#include "htp-ops.h"
#include "matmul-ops.h"
#include "conv2d-ops.h"
#include "conv2d-w8a8.h"

static uint32_t order, sim_quota, sim_skip, sim_taken;
static uint32_t sim_next(uint32_t * next, uint32_t n);
typedef void (*sim_f)(unsigned int, unsigned int, void *);
static void sim_run(sim_f f, void * d, unsigned int n);
#define CV_I8_STRIP 200000u
#define __atomic_fetch_add(p, v, o) sim_next((p), s->n_tasks)
#define work_queue_run(q, f, d, n)  sim_run((f), (d), (n))
#define hmx_queue_make_desc(f, d)   ((f)(d))
#define hmx_queue_push(q, x)        (x)
#define hmx_queue_pop(q)            ((void) 0)
#include "conv2d-w8a8.c"

void HAP_debug_v2(int level, const char * file, int line, const char * format, ...) { printf("FARF %s:%d %s\n", file, line, format); }
void HAP_debug_runtime(int level, const char * file, int line, const char * format, ...) { printf("FARF %s:%d %s\n", file, line, format); }

// task k of n: forwards, backwards, or by a step that has no factor in common with n; a thread takes its share and then no more
static uint32_t sim_next(uint32_t * next, uint32_t n) {
    if (sim_taken++ >= sim_quota || *next >= n) return n;
    const uint32_t k = (*next)++;
    uint32_t to = order == 0 ? k : n - 1 - k;
    if (order == 2) {
        uint32_t step = 7;
        for (;;) { uint32_t a = n, b = step; while (b) { const uint32_t t = a % b; a = b; b = t; } if (a == 1) break; step += 2; }
        to = (uint32_t) (((uint64_t) k * step + 3) % n);
    }
    return to;
}
static void sim_run(sim_f f, void * d, unsigned int n) {
    cv_i8_state * s = d;
    for (unsigned int i = 0; i < n; i++) { sim_taken = 0; sim_quota = i + 1 == n ? s->n_tasks + 1 : s->n_tasks / n + 1; f(n, i, d); }
#ifdef CONTROL
    if (sim_skip && s->phase == 3 && s->wave == 2) {  // as if one task of the store had not been done
        sim_skip = 0;
        const uint32_t x = 5;
        for (uint32_t o = 0; o < s->oc && o < 32; o++) memset(s->dst + (((size_t) o * s->h + s->y0) * s->w + x) * (s->dst_f16 ? 2 : 4), 0x3c, s->dst_f16 ? 2 : 4);
    }
#endif
}

static uint32_t seed = 11;
static float frnd(void) { seed = seed * 1664525u + 1013904223u; return (float) ((seed >> 8) & 0xffff) / 32768.0f - 1.0f; }
static void junk(uint8_t * p, size_t n, int kind) {  // leftovers: a pattern, all ones (no number), zeros, noise
    if (kind < 3) { memset(p, kind == 0 ? 0x55 : kind == 1 ? 0xff : 0, n); return; }
    for (size_t i = 0; i + 4 <= n; i += 4) { seed = seed * 1664525u + 1013904223u; memcpy(p + i, &seed, 4); }
}

static int run(uint8_t * vtcm, size_t vtcm_size, int w, int h, int ic, int oc, int ks, int f16, int kd, int up, uint32_t want_parts) {
    const int sw = w / up, sh = h / up, kk = ks * ks, icp = (ic + 31) / 32 * 32;
    const size_t in = (size_t) ic * sw * sh, out = (size_t) oc * w * h * (f16 ? 2 : 4);
    __fp16 * wt = memalign(128, (size_t) oc * ic * kk * kd * 2 + 128);
    uint8_t * x = memalign(128, in * 4 + 256), * y = memalign(128, out + 256), * first = memalign(128, out + 256);
    float b[256];
    for (int i = 0; i < oc * ic * kk * kd; i++) wt[i] = (__fp16) (frnd() * 0.1f);
    for (size_t i = 0; i < in; i++) { const float v = (frnd() + frnd()) * (1 + i / (sw * sh) % 3) + 0.3f; if (f16) ((__fp16 *) x)[i] = (__fp16) v; else ((float *) x)[i] = v; }
    for (int i = 0; i < oc; i++) b[i] = frnd() * 2;
    int bad = 0, runs = 0;
    for (int again = 0; again < 7; again++) {
        cv_i8_state s;
        memset(&s, 0, sizeof(s));
        s.vtcm = vtcm; s.n_threads = 1 + (again + 3) % 4; s.w = w; s.h = h; s.oc = oc; s.ks = ks; s.up = up; s.weight = wt; s.tiled = false; s.bias = b;
        s.src = x; s.src_f16 = f16; s.dst = y; s.dst_f16 = f16;
        const uint32_t parts = cv_i8_solve_parts(&s.L, kk, icp, oc, s.n_threads, vtcm_size);
        if (parts != want_parts) { printf("simtest again: solve gave %u parts\n", (unsigned) parts); return 1; }
        s.ic_real = ic; s.ic_all = icp; s.ic = icp / parts; s.kd = kd;
        order = again % 3; junk(vtcm, s.L.total, again % 4); junk(y, out, (again + 1) % 4);
        sim_skip = again == 4;
        if (!cv_i8_conv((struct htp_context *) x, &s)) { printf("simtest again: conv FAILED\n"); return 1; }
        if (again == 0) { memcpy(first, y, out); continue; }
        runs++;
        if (memcmp(first, y, out)) { bad++; }
    }
    uint32_t hash = 2166136261u;
    for (size_t i = 0; i < out; i++) hash = (hash ^ first[i]) * 16777619u;
    printf("simtest again %dx%d %d>%d k%d %s up%d %u parts: %d repeats, %d with other bytes, hash %08x %s\n", w, h, ic, oc, ks, f16 ? "f16" : "f32", up, (unsigned) want_parts, runs, bad, (unsigned) hash, bad ? "WRONG" : "ok");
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
    if (CASE == 1) return run(vt, MB, 140, 22, 32, 32, 3, 0, 1, 1, 1);          // several strips, two groups a row
    if (CASE == 2) return run(vt, MB, 260, 12, 64, 32, 3, 0, 1, 2, 1);          // enlarged, as where the squares of #260 come from
    if (CASE == 3) return run(vt, MB, 40, 8, 48, 32, 3, 0, 3, 1, 1);            // one frame of a 3D convolution, 48 channels (the decoder's own kind)
    if (CASE == 4) return run(vt, 400 * 1024, 35, 6, 96, 12, 3, 0, 3, 1, 3);    // that one in parts, few outputs
    if (CASE == 5) return run(vt, MB, 70, 16, 64, 40, 1, 1, 1, 1, 1);           // 1x1, 16 bits in and out
    return 2;
}
