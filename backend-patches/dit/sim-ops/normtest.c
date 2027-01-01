// dit/335 on the Hexagon simulator: op_modulation with the norm in it against RMS_NORM+MUL's own kernel on every row and then the plain gated residual: the
// same bytes, in VTCM sizes that give one and several rows a block, and with the output lying on the residual. A wrong epsilon must be seen.
#include <stdio.h>
#include <stdint.h>
#include <string.h>
#include <stdlib.h>
#include <hexagon_standalone.h>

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
static dma_ptr sim_pop(void) { return sim_q[sim_r++ & 63]; }
#define dma_queue_push(q, p, ds, ss, rs, nr) sim_push((p), (ds), (ss), (rs), (nr))
#define dma_queue_pop(q) sim_pop()
#define dma_queue_flush(q) ((void) (sim_r = sim_w))
#undef work_queue_run
#define work_queue_run(q, f, d, n) sim_run((f), (d), (n))
#include "modulation-ops.c"
void HAP_debug_v2(int level, const char * file, int line, const char * format, ...) { printf("FARF %s:%d %s\n", file, line, format); }
void HAP_debug_runtime(int level, const char * file, int line, const char * format, ...) { printf("FARF %s:%d %s\n", file, line, format); }

enum { C = 256, T = 75 };
static struct htp_context ctx;
static uint32_t seed = 7;
static float frnd(void) { seed = seed * 1664525u + 1013904223u; return (float) ((seed >> 8) & 0xffff) / 32768.0f - 1.0f; }
static struct htp_tensor * tens(uint32_t rows) {
    struct htp_tensor * t = calloc(1, sizeof(*t));
    t->type = HTP_TYPE_F32; t->ne[0] = C; t->ne[1] = rows; t->ne[2] = t->ne[3] = 1;
    t->nb[0] = 4; t->nb[1] = C * 4; t->nb[2] = t->nb[3] = C * 4 * rows;
    t->size = t->nb[2]; t->data = (uint32_t) (uintptr_t) memalign(128, t->size);
    for (uint32_t i = 0; i < C * rows; i++) ((float *) (uintptr_t) t->data)[i] = frnd() * (1 + i / C % 7);
    return t;
}
static int op(struct htp_tensor * base, struct htp_tensor * branch, struct htp_tensor * gate, struct htp_tensor * norm, struct htp_tensor * dst, float eps) {
    struct htp_ops_context o; memset(&o, 0, sizeof(o));
    o.ctx = &ctx; o.op = HTP_OP_GATED_RESIDUAL; o.n_threads = ctx.n_threads;
    o.src[0] = base; o.src[1] = branch; o.src[2] = gate; o.src[3] = norm; o.dst = dst;
    o.op_params[0] = T; o.op_params[1] = norm != NULL; memcpy(&o.op_params[2], &eps, 4);
    memset(ctx.vtcm_base, 0x5a, ctx.vtcm_size); sim_w = sim_r = 0;
    return op_modulation(&o);
}
#define P(t) ((void *) (uintptr_t) (t)->data)

int main(void) {
    SIM_ACQUIRE_HVX;
    static uint8_t vtcm[1 << 20] __attribute__((aligned(4096)));
    ctx.vtcm_base = vtcm; ctx.n_threads = 3;
    struct htp_tensor * base = tens(T), * branch = tens(T), * gate = tens(1), * norm = tens(1), * normed = tens(T), * two = tens(T), * one = tens(T);
    const size_t n = (size_t) C * T * 4; const float eps = 1e-5f; int bad = 0;
    memset((uint8_t *) P(branch) + 5 * C * 4, 0, C * 4);  // a row of zeros: epsilon alone under the root
    const size_t sizes[] = { 2 * C * 4 + 3 * 3 * 2 * C * 4, 200000, 1 << 20 };
    for (int s = 0; s < 3; s++) {
        ctx.vtcm_size = sizes[s];
        for (int r = 0; r < T; r++) hvx_fast_rms_norm_mul_f32((uint8_t *) P(branch) + r * C * 4, P(norm), (uint8_t *) P(normed) + r * C * 4, C, eps);
        if (op(base, normed, gate, NULL, two, 0) != HTP_STATUS_OK) { printf("FARF the plain op failed\n"); bad++; }
        memset(P(one), 0, n);
        if (op(base, branch, gate, norm, one, eps) != HTP_STATUS_OK) { printf("FARF the op with a norm failed\n"); bad++; }
        if (memcmp(P(one), P(two), n)) { printf("normtest: other bytes than the two ops, vtcm %u\n", (unsigned) sizes[s]); bad++; }
        memcpy(P(one), P(base), n);
        if (op(one, branch, gate, norm, one, eps) != HTP_STATUS_OK || memcmp(P(one), P(two), n)) { printf("normtest: other bytes in place, vtcm %u\n", (unsigned) sizes[s]); bad++; }
        op(base, branch, gate, norm, one, 1e-2f);
        if (!memcmp(P(one), P(two), n)) { printf("normtest: a wrong epsilon is not seen\n"); bad++; }
    }
    float e2 = 0, top = 0;  // and the numbers themselves, in plain floats
    for (int r = 0; r < T; r++) {
        const float * u = (const float *) P(branch) + r * C, * b = (const float *) P(base) + r * C, * g = P(gate), * w = P(norm), * y = (const float *) P(two) + r * C;
        float sum = 0; for (int i = 0; i < C; i++) sum += u[i] * u[i];
        const float k = 1.0f / __builtin_sqrtf(sum / C + eps);
        for (int i = 0; i < C; i++) { const float d = b[i] + u[i] * k * w[i] * g[i] - y[i]; e2 += d * d; top += y[i] * y[i]; }
    }
    if (!(e2 < 1e-9f * top)) { printf("normtest: far from the plain sum\n"); bad++; }
    printf("normtest: %s\n", bad ? "FAIL" : "PASS");
    return bad;
}
