// op_conv_2d_snake (the HTP op itself) on hexagon-sim against a float reference written from the op's definition.
// CASE picks one case, so the cases run as parallel processes. WRONG=1: alpha x1.01 in the reference, =2: time taps
// swapped in the reference (the controls: each must come out far from the kernel).
#include <stdio.h>
#include <stdlib.h>
#include <math.h>
#include <hexagon_standalone.h>
#define HTP_HAS_HMX 1
#include "hmx-conv2d-snake-ops.c"

#ifndef WRONG
#define WRONG 0
#endif
#ifndef XE2_BIT
#define XE2_BIT 26
#endif

struct cs_case { const char * name; int C, F, T, out, kw, kh, pad, uf, ut, snake, bias, skip; size_t vtcm; };
static const struct cs_case cases[] = {
    { "b0.up-like",     64,  6, 40,  64, 3, 3, 1, 1, 1, 1, 1, 1, 8u << 20 },
    { "b1.up 2x2",      64,  5, 33,  64, 2, 2, 1, 2, 2, 1, 1, 1, 8u << 20 },
    { "b5.up 4x1",      64,  4, 36,  64, 2, 3, 1, 4, 1, 1, 1, 1, 8u << 20 },
    { "b3.up tiny vtcm",64,  7, 70,  64, 2, 3, 1, 2, 1, 1, 1, 1, 200u << 10 },
    { "conv tiny vtcm", 64,  9, 70, 128, 3, 3, 1, 1, 1, 1, 1, 0, 120u << 10 },
    { "shortcut",      128,  8, 64, 128, 1, 1, 0, 1, 1, 0, 0, 0, 8u << 20 },
    { "output 7x7",     64, 12, 40,   2, 7, 7, 3, 1, 1, 0, 1, 0, 8u << 20 },
};

static uint32_t seed = 7;
static float u01(void) { seed = seed * 1664525u + 1013904223u; return (float) ((seed >> 8) & 0xffff) / 65536.0f; }
static float gs(float s) { return (u01() + u01() + u01() + u01() - 2.0f) * 1.732f * s; }
static float r16(float f) { return (float) (__fp16) f; }

static void tensor(struct htp_tensor * t, void * d, int type, int es, int n0, int n1, int n2) {
    memset(t, 0, sizeof(*t));
    t->data = (uint32_t) d; t->type = type;
    t->ne[0] = n0; t->ne[1] = n1; t->ne[2] = n2; t->ne[3] = 1;
    t->nb[0] = es; t->nb[1] = es * n0; t->nb[2] = t->nb[1] * n1; t->nb[3] = t->nb[2] * n2;
}

int main(void) {
    SIM_ACQUIRE_HVX;
    uint32_t ssr;
    __asm__ volatile("%0 = ssr" : "=r"(ssr));
    ssr |= (1u << XE2_BIT);
    __asm__ volatile("ssr = %0; isync" : : "r"(ssr));
    const uint32_t vb = __rdcfg(__vtcm_base) << 16;
    for (uint32_t off = 0; off < (8u << 20); off += (1u << 20)) {
        add_translation((void *) (vb + off), (void *) (vb + off), 0);
    }

#if CASE == 99
    // v73/v75 round qf32 products differently: up to ~3 f32 ulps of the argument at |y| = 2000 (f16 inputs that large step by 1)
#define SIN_TOL (__HVX_ARCH__ >= 79 ? 1e-4 : 4e-4)
    // sine and Snake alone: every vector of a sweep to +-2000
    double es = 0, ek = 0;
    for (int i = 0; i < 4000; ++i) {
        float in[32] __attribute__((aligned(128))), o1[32] __attribute__((aligned(128))), o2[32] __attribute__((aligned(128)));
        for (int j = 0; j < 32; ++j) in[j] = (u01() * 2 - 1) * (i < 2000 ? 10.0f : 2000.0f);
        hvx_vmem(o1) = hvx_vec_sin_f32(hvx_vmem(in));
        hvx_vmem(o2) = hvx_vec_snake_f32(hvx_vmem(in), hvx_vec_splat_f32(1.37f), hvx_vec_splat_f32(0.6f));
        for (int j = 0; j < 32; ++j) {
            const double s = sin((double) (float) (in[j] * 1.37f)), d1 = fabs(o1[j] - sin((double) in[j])), d2 = fabs(o2[j] - (in[j] + 0.6f * s * s));
            if (d1 > es) es = d1;
            if (d2 > ek) ek = d2;
        }
    }
    printf("simtest sin: max abs %.2e, snake: max abs %.2e %s\n", es, ek, es < SIN_TOL && ek < 2 * SIN_TOL ? "ok" : "WRONG");
    return 0;
#else
    const struct cs_case * c = &cases[CASE];
    const int s = c->uf * c->ut, oc = c->out * s, ict = c->C / 32, oct = (oc + 31) / 32;
    const int Fr = c->F + 2 * c->pad - c->kw + 1, Tr = c->T + 2 * c->pad - c->kh + 1;
    const int Fd = c->uf > 1 ? c->F * c->uf : Fr, Td = c->ut > 1 ? c->T * c->ut : Tr;
    const size_t nw = (size_t) c->kw * c->kh * c->C * oc, nt = (size_t) 1024 * c->kw * c->kh * ict * oct;
    float *  wf = malloc(nw * 4);                                   // [oc][ic][kh][kw]
    __fp16 * wt = memalign(2048, nt * 2);
    __fp16 * x  = memalign(128, (size_t) c->C * c->F * c->T * 2);
    float *  u  = malloc((size_t) c->C * c->F * c->T * 4);
    float *  al = memalign(128, c->F * 4 + 128), * ib = memalign(128, c->F * 4 + 128), * bi = memalign(128, c->out * 4 + 128);
    __fp16 * sk = memalign(128, (size_t) c->out * (Fd / c->uf) * (Td / c->ut) * 2);
    __fp16 * d  = memalign(128, (size_t) c->out * Fd * Td * 2 + 256);
    if (!wf || !wt || !x || !u || !d || !sk) { printf("simtest %s: no memory WRONG\n", c->name); return 1; }

    memset(wt, 0, nt * 2);
    const float ws = 1.0f / sqrtf((float) c->kw * c->kh * c->C);
    for (int o = 0; o < oc; ++o) for (int i = 0; i < c->C; ++i) for (int y = 0; y < c->kh; ++y) for (int q = 0; q < c->kw; ++q) {
        const float v = r16(gs(ws));
        wf[(((size_t) o * c->C + i) * c->kh + y) * c->kw + q] = v;
        const size_t tile = ((((size_t) (o / 32) * c->kw + q) * c->kh) + y) * ict + i / 32;
        wt[tile * 1024 + ((i % 32) / 2) * 64 + (o % 32) * 2 + (i & 1)] = (__fp16) v;     // ggml_conv_2d_snake_pack
    }
    for (int f = 0; f < c->F; ++f) { al[f] = gs(3.0f); ib[f] = gs(0.5f); }
    for (int i = 0; i < c->out; ++i) bi[i] = gs(1.0f);
    for (int t = 0; t < c->T; ++t) for (int f = 0; f < c->F; ++f) for (int i = 0; i < c->C; ++i) {
        const size_t k = ((size_t) t * c->F + f) * c->C + i;
        x[k] = (__fp16) gs(2.0f);
        const float sn = sinf(al[f] * (WRONG == 1 ? 1.01f : 1.0f) * (float) x[k]);
        u[k] = c->snake ? r16((float) x[k] + ib[f] * sn * sn) : (float) x[k];
    }
    for (size_t i = 0; i < (size_t) c->out * (Fd / c->uf) * (Td / c->ut); ++i) sk[i] = (__fp16) gs(1.0f);
    for (size_t i = 0; i < (size_t) c->out * Fd * Td; ++i) d[i] = (__fp16) 777.0f;

    struct htp_tensor tw, tx, ta, tb, tq, ts, td;
    tensor(&tw, wt, HTP_TYPE_F16, 2, 1024, c->kw * c->kh * ict, oct);
    tensor(&tx, x, HTP_TYPE_F16, 2, c->C, c->F, c->T);
    tensor(&ta, al, HTP_TYPE_F32, 4, c->F, 1, 1);
    tensor(&tb, ib, HTP_TYPE_F32, 4, c->F, 1, 1);
    tensor(&tq, bi, HTP_TYPE_F32, 4, c->out, 1, 1);
    tensor(&ts, sk, HTP_TYPE_F16, 2, c->out, Fd / c->uf, Td / c->ut);
    tensor(&td, d, HTP_TYPE_F16, 2, c->out, Fd, Td);
    static struct htp_context ctx;
    static struct htp_ops_context o;
    static dma_queue dq;
    ctx.dma[0] = &dq; ctx.hmx_enabled = true; ctx.vtcm_base = (uint8_t *) vb; ctx.vtcm_size = c->vtcm; ctx.n_threads = 4;
    o.ctx = &ctx; o.n_threads = 4; o.dst = &td;
    o.src[0] = &tw; o.src[1] = &tx; o.src[2] = c->snake ? &ta : NULL; o.src[3] = c->snake ? &tb : NULL;
    o.src[4] = c->bias ? &tq : NULL; o.src[5] = c->skip ? &ts : NULL;
    const int32_t pr[7] = { c->kw, c->kh, c->pad, c->pad, c->uf, c->ut, oc };
    memcpy(o.op_params, pr, sizeof(pr));
    const int st = op_conv_2d_snake(&o);

    double e2 = 0, r2 = 0, mx = 0;
    for (int t = 0; t < Td; ++t) for (int f = 0; f < Fd; ++f) for (int i = 0; i < c->out; ++i) {
        const int fp = f + c->uf / 2, tp = t + c->ut / 2;
        const int rf = fp / c->uf, rt = tp / c->ut, q = fp % c->uf + c->uf * (tp % c->ut + c->ut * i);
        // three output channels of 64 are enough to see any layout slip, and keep the scalar reference short
        if (c->out > 2 && i % 64 != (t * 7 + f * 3) % 64 && i % 64 != 0 && i % 64 != 63) continue;
        float acc = 0;
        for (int y = 0; y < c->kh; ++y) for (int z = 0; z < c->kw; ++z) {
            const int a = rf - c->pad + z, b = rt - c->pad + (WRONG == 2 ? c->kh - 1 - y : y);
            if (a < 0 || a >= c->F || b < 0 || b >= c->T) continue;
            const float * up = u + ((size_t) b * c->F + a) * c->C;
            const float * wp = wf + (size_t) q * c->C * c->kh * c->kw + y * c->kw + z;
            for (int k = 0; k < c->C; ++k) acc += up[k] * wp[(size_t) k * c->kh * c->kw];
        }
        if (c->skip) acc += (float) sk[((size_t) (t / c->ut) * (Fd / c->uf) + f / c->uf) * c->out + i];
        if (c->bias) acc += bi[i];
        const double got = d[((size_t) t * Fd + f) * c->out + i], df = fabs(got - acc);
        e2 += df * df; r2 += (double) acc * acc; if (!(df <= mx)) mx = df;
    }
    const double db = 10 * log10(r2 / (e2 > 1e-30 ? e2 : 1e-30));
    printf("simtest %-16s wrong %d: status %d, %.1f dB, max abs %.2e %s\n", c->name, WRONG, st, db, mx,
           (WRONG ? db < 45 : db > 55 && st == HTP_STATUS_OK) ? "ok" : "WRONG");
    return 0;
#endif
}
