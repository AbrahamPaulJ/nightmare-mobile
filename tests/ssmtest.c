// SSM_CONV_CAUSAL_SILU and the split contiguous copy on hexagon-sim against scalar references. WRONG=1 reverses the taps.
#include <stdio.h>
#include <stdlib.h>
#include <math.h>
#include <hexagon_standalone.h>
#define HTP_HAS_HMX 1
#include "ssm-silu-ops.c"
#include "cpy-ops.c"
#ifndef WRONG
#define WRONG 0
#endif

static void shape(struct htp_tensor * t, void * d, int type, int es, int n0, int n1) {
    memset(t, 0, sizeof(*t));
    t->data = (uint32_t) d; t->type = type; t->size = es * n0 * n1;
    t->ne[0] = n0; t->ne[1] = n1; t->ne[2] = 1; t->ne[3] = 1;
    t->nb[0] = es; t->nb[1] = es * n0; t->nb[2] = t->nb[1] * n1; t->nb[3] = t->nb[2];
}
static uint32_t seed = 7;
static float rnd(float s) { seed = seed * 1664525u + 1013904223u; return ((float) (seed >> 8) / 8388608.0f - 1.0f) * s; }

int main(void) {
    SIM_ACQUIRE_HVX;
    static struct htp_context ctx; static struct htp_ops_context o;
    ctx.vtcm_base = memalign(2048, 1 << 20); ctx.vtcm_size = 1 << 20;
    o.ctx = &ctx; o.n_threads = 4;
    int bad = 0, runs = 0; double worst = 0;
    static const int cases[][5] = { { 4, 6144, 1, 3, 0 }, { 4, 512, 37, 3, 1 }, { 4, 512, 37, 0, 0 }, { 4, 64, 2, 0, 1 }, { 3, 96, 11, 2, 1 }, { 4, 256, 9, 1, 0 } };
    for (int c = 0; c < 6; ++c, ++runs) {
        const int K = cases[c][0], C = cases[c][1], T = cases[c][2], hist = cases[c][3], rows = T + hist;
        float * x = memalign(128, rows * C * 4), * w = memalign(128, K * C * 4), * b = memalign(128, C * 4), * d = memalign(128, T * C * 4);
        for (int i = 0; i < rows * C; ++i) x[i] = rnd(4.0f);
        for (int i = 0; i < K * C; ++i) w[i] = rnd(1.5f);
        for (int i = 0; i < C; ++i) b[i] = rnd(1.0f);
        struct htp_tensor tx, tw, tb, td;
        shape(&tx, x, HTP_TYPE_F32, 4, rows, C); tx.nb[0] = C * 4; tx.nb[1] = 4;
        shape(&tw, w, HTP_TYPE_F32, 4, K, C); shape(&tb, b, HTP_TYPE_F32, 4, C, 1); shape(&td, d, HTP_TYPE_F32, 4, C, T);
        o.src[0] = &tx; o.src[1] = &tw; o.src[2] = cases[c][4] ? &tb : NULL; o.dst = &td; o.op_params[0] = hist;
        int e = op_ssm_conv_causal_silu(&o) != HTP_STATUS_OK;
        double m = 0;
        for (int t = 0; t < T; ++t) for (int i = 0; i < C; ++i) {
            float v = cases[c][4] ? b[i] : 0.0f;
            for (int k = 0; k < K; ++k) { const int r = t + hist - (K - 1) + k; if (r >= 0) v += x[r * C + i] * w[i * K + (WRONG ? K - 1 - k : k)]; }
            const double err = fabs(d[t * C + i] - v / (1.0f + expf(-v)));
            if (!(err <= m)) m = err == err ? err : INFINITY;
        }
        if (!(m <= worst)) worst = m;
        bad += e || m > 2e-3;
        free(x); free(w); free(b); free(d);
    }
    // copies: contiguous over 64 KB (the split path), odd tail, and a guard after the end
    for (int c = 0; c < 2; ++c, ++runs) {
        const int n = c ? 262144 : 20011;
        uint32_t * s = memalign(128, n * 4 + 128), * d = memalign(128, n * 4 + 128);
        for (int i = 0; i < n; ++i) s[i] = i * 2654435761u;
        for (int i = 0; i < n + 32; ++i) d[i] = 0xeeeeeeee;
        struct htp_tensor ts, td; shape(&ts, s, HTP_TYPE_F32, 4, n, 1); shape(&td, d, HTP_TYPE_F32, 4, n, 1);
        o.src[0] = &ts; o.src[1] = o.src[2] = NULL; o.dst = &td;
        int e = op_cpy(&o) != HTP_STATUS_OK;
        for (int i = 0; i < n; ++i) e += d[i] != s[(i + WRONG) % n];
        for (int i = n; i < n + 32; ++i) e += d[i] != 0xeeeeeeee;
        bad += e != 0; free(s); free(d);
    }
    printf("simtest ssm+copy: wrong %d: %d of %d cases differ, conv max abs %.2e %s\n", WRONG, bad, runs, worst, (WRONG ? bad == runs : bad == 0) ? "ok" : "WRONG");
    return 0;
}
