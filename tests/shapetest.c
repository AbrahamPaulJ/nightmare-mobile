// CONCAT, PAD and COS on hexagon-sim against scalar references. WRONG=1 shifts the reference by one element.
#include <stdio.h>
#include <stdlib.h>
#include <math.h>
#include <hexagon_standalone.h>
#define HTP_HAS_HMX 1
#include "shape-ops.c"
#include "hvx-sin.h"

#ifndef WRONG
#define WRONG 0
#endif

static void shape(struct htp_tensor * t, void * d, int type, int es, int n0, int n1, int n2, int n3) {
    memset(t, 0, sizeof(*t));
    t->data = (uint32_t) d; t->type = type;
    t->ne[0] = n0; t->ne[1] = n1; t->ne[2] = n2; t->ne[3] = n3;
    t->nb[0] = es; t->nb[1] = es * n0; t->nb[2] = t->nb[1] * n1; t->nb[3] = t->nb[2] * n2;
}
static uint32_t at(const struct htp_tensor * t, int es, int a, int b, int c, int d) {
    const uint8_t * p = (const uint8_t *) t->data + a * t->nb[0] + b * t->nb[1] + c * t->nb[2] + d * t->nb[3];
    return es == 4 ? *(const uint32_t *) p : *(const uint16_t *) p;
}

static struct htp_context ctx;
static struct htp_ops_context o;

int main(void) {
    SIM_ACQUIRE_HVX;
    int bad = 0, runs = 0;
    o.ctx = &ctx; o.n_threads = 4;
    uint8_t * A = memalign(128, 1 << 20), * B = memalign(128, 1 << 20), * D = memalign(128, 2 << 20);
    for (int es = 2; es <= 4; es += 2) {
        const int ty = es == 4 ? HTP_TYPE_F32 : HTP_TYPE_F16;
        for (int i = 0; i < (1 << 20) / es; ++i) {
            if (es == 4) { ((uint32_t *) A)[i] = 1 + i; ((uint32_t *) B)[i] = 0x40000000u + i; }
            else         { ((uint16_t *) A)[i] = (uint16_t) (1 + i * 7); ((uint16_t *) B)[i] = (uint16_t) (0x4000 + i * 5); }
        }
        // the LM's window: a 3-wide tail before a transposed projection, 1 and 37 steps; then every dim, odd sizes
        for (int k = 0; k < 6; ++k) {
            struct htp_tensor a, b, d;
            int dim = k < 2 ? 0 : k - 2;
            if (k < 2) {
                const int steps = k ? 37 : 1, ch = 777;
                shape(&a, A, ty, es, 3, ch, 1, 1);
                shape(&b, B, ty, es, steps, ch, 1, 1);
                b.nb[0] = ch * es; b.nb[1] = es;                         // [channels, steps] transposed
                shape(&d, D, ty, es, 3 + steps, ch, 1, 1);
            } else {
                int na[4] = { 65, 7, 5, 3 }, nb[4] = { 65, 7, 5, 3 }, nd[4];
                nb[dim] = 4;
                for (int i = 0; i < 4; ++i) nd[i] = i == dim ? na[i] + nb[i] : na[i];
                shape(&a, A, ty, es, na[0], na[1], na[2], na[3]);
                shape(&b, B, ty, es, nb[0], nb[1], nb[2], nb[3]);
                shape(&d, D, ty, es, nd[0], nd[1], nd[2], nd[3]);
            }
            memset(D, 0xee, 2 << 20);
            o.src[0] = &a; o.src[1] = &b; o.dst = &d; o.op_params[0] = dim;
            int e = op_concat(&o) != HTP_STATUS_OK;
            for (int i3 = 0; i3 < d.ne[3]; ++i3) for (int i2 = 0; i2 < d.ne[2]; ++i2) for (int i1 = 0; i1 < d.ne[1]; ++i1) for (int i0 = 0; i0 < d.ne[0]; ++i0) {
                int i[4] = { i0, i1, i2, i3 };
                const struct htp_tensor * s = &a;
                if (i[dim] >= a.ne[dim]) { i[dim] -= a.ne[dim]; s = &b; }
                if (WRONG) i[0] = (i[0] + 1) % s->ne[0];
                e += at(&d, es, i0, i1, i2, i3) != at(s, es, i[0], i[1], i[2], i[3]);
            }
            bad += e != 0; ++runs;
        }
        for (int k = 0; k < 4; ++k) {
            static const int P[4][8] = { { 3, 0, 0, 0, 0, 0, 0, 0 }, { 0, 5, 1, 2, 0, 0, 0, 0 }, { 0, 0, 0, 0, 2, 1, 1, 0 }, { 1, 1, 1, 1, 1, 1, 1, 1 } };
            struct htp_tensor a, d;
            shape(&a, A, ty, es, 41, 9, 4, 2);
            if (k == 3) { a.ne[0] = 9; a.ne[1] = 41; a.nb[0] = 41 * es; a.nb[1] = es; }  // a transposed source
            const int * p = P[k];
            shape(&d, D, ty, es, a.ne[0] + p[0] + p[1], a.ne[1] + p[2] + p[3], a.ne[2] + p[4] + p[5], a.ne[3] + p[6] + p[7]);
            memset(D, 0xee, 2 << 20);
            o.src[0] = &a; o.src[1] = NULL; o.dst = &d; memcpy(o.op_params, p, 32);
            int e = op_pad(&o) != HTP_STATUS_OK;
            for (int i3 = 0; i3 < d.ne[3]; ++i3) for (int i2 = 0; i2 < d.ne[2]; ++i2) for (int i1 = 0; i1 < d.ne[1]; ++i1) for (int i0 = 0; i0 < d.ne[0]; ++i0) {
                const int a0 = i0 - p[0] + WRONG, a1 = i1 - p[2], a2 = i2 - p[4], a3 = i3 - p[6];
                const int in = a0 >= 0 && a0 < a.ne[0] && a1 >= 0 && a1 < a.ne[1] && a2 >= 0 && a2 < a.ne[2] && a3 >= 0 && a3 < a.ne[3];
                e += at(&d, es, i0, i1, i2, i3) != (in ? at(&a, es, a0, a1, a2, a3) : 0);
            }
            bad += e != 0; ++runs;
        }
    }
    double ec = 0;
    for (int i = 0; i < 1500; ++i) {
        float in[32] __attribute__((aligned(128))), out[32] __attribute__((aligned(128)));
        for (int j = 0; j < 32; ++j) in[j] = (float) ((i * 32 + j) * (i < 750 ? 0.0007 : 0.0211)) * ((j & 1) ? -1 : 1);
        hvx_vmem(out) = hvx_vec_cos_f32(hvx_vmem(in));
        for (int j = 0; j < 32; ++j) { const double e = fabs(out[j] - cos((double) in[j])); if (!(e <= ec)) ec = e == e ? e : INFINITY; }
    }
    const int ok = WRONG ? bad == runs : bad == 0 && ec < (__HVX_ARCH__ >= 79 ? 1e-4 : 4e-4);
    printf("simtest shape: wrong %d: %d of %d concat/pad cases differ, cos max abs %.2e %s\n", WRONG, bad, runs, ec, ok ? "ok" : "WRONG");
    return 0;
}
