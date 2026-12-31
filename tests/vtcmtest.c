// matmul(x), an op that writes VTCM, matmul(x) again: the second result must equal the first. SSMFILE is the op's source, with or
// without patch 009. The HVX matmul (1 row) keeps x converted in VTCM and reuses it when the next matmul has the same src1.
#include <stdio.h>
#include <stdlib.h>
#include <math.h>
#include <hexagon_standalone.h>
#include "matmul-ops.c"
#include SSMFILE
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
    ctx.vtcm_base = memalign(2048, 1 << 20); ctx.vtcm_size = 1 << 20; ctx.n_threads = 4;
    o.ctx = &ctx; o.n_threads = 4;
    const int K = 256, N = 64, C = 512;
    __fp16 * w = memalign(128, K * N * 2); float * x = memalign(128, K * 4), * r[3];
    float * cx = memalign(128, 4 * C * 4), * cw = memalign(128, 4 * C * 4), * cd = memalign(128, C * 4);
    for (int i = 0; i < K * N; ++i) w[i] = rnd(1.0f);
    for (int i = 0; i < K; ++i) x[i] = rnd(1.0f);
    for (int i = 0; i < 4 * C; ++i) { cx[i] = rnd(4.0f); cw[i] = rnd(1.5f); }
    struct htp_tensor tw, tx, td[3], tcx, tcw, tcd;
    shape(&tw, w, HTP_TYPE_F16, 2, K, N); shape(&tx, x, HTP_TYPE_F32, 4, K, 1);
    for (int i = 0; i < 3; ++i) { r[i] = memalign(128, N * 4); memset(r[i], 0, N * 4); shape(&td[i], r[i], HTP_TYPE_F32, 4, N, 1); }
    shape(&tcx, cx, HTP_TYPE_F32, 4, 4, C); tcx.nb[0] = C * 4; tcx.nb[1] = 4;
    shape(&tcw, cw, HTP_TYPE_F32, 4, 4, C); shape(&tcd, cd, HTP_TYPE_F32, 4, C, 1);
    int e = 0;
    for (int i = 0; i < 3; ++i) {
        if (i == 2) {
            o.src[0] = &tcx; o.src[1] = &tcw; o.src[2] = NULL; o.dst = &tcd; o.op_params[0] = 3;
            e += op_ssm_conv_causal_silu(&o) != HTP_STATUS_OK;
        }
        o.src[0] = &tw; o.src[1] = &tx; o.src[2] = NULL; o.dst = &td[i]; e += op_matmul(&o) != HTP_STATUS_OK;
    }
    double ref = 0, again = 0, after = 0;
    for (int n = 0; n < N; ++n) {
        double s = 0; for (int k = 0; k < K; ++k) s += (double) w[n * K + k] * x[k];
        const double q = fabs(r[0][n] - s), g = fabs(r[1][n] - r[0][n]); if (!(q <= ref)) ref = q; if (!(g <= again)) again = g;
        after += !(r[2][n] == r[0][n]);
    }
    printf("vtcmtest errors %d: first matmul against scalar %.2e, repeated %.2e, rows that differ after the op %.0f of 64 -> %s\n", e, ref, again, after, !(ref < 0.05) || again != 0 ? "TEST INVALID" : after == 0 ? "SAME" : "STALE");
    return 0;
}
