// Simulator check of dit/115's whole INT8 chain on one chunk, single-threaded: our repacked tiles -> layout fix ->
// upstream's requantizer -> upstream's activation quantizer -> HMX -> upstream's f32 epilogue, against a double
// reference from the same quantized weights. Exercises the same kernel calls matmul-w8a8.c makes.
#include <stdio.h>
#include <stdint.h>
#include <string.h>
#include <math.h>
#include <stdlib.h>
#include <hexagon_standalone.h>
#ifdef CYC  // cycles of each step, one thread; a packet is a cycle; with SIMFLAGS=--timing not even these cases end in 10 minutes; nothing is compared
#include <hexagon_sim_timer.h>
static unsigned long long cyc_[6];
#define LAP(i) (cyc_[i] = hexagon_sim_read_pcycles())
#else
#define LAP(i) ((void) 0)
#endif

#pragma clang diagnostic ignored "-Wunused-function"
#include "hvx-utils.h"
#include "hvx-arith.h"
#include "hmx-utils.h"
#include "matmul-ops.h"
#include "hmx-w8a8-compat.h"
#include "hmx-mm-w8a8-kernels.h"

// --- fixes, copied from htp/matmul-w8a8.c ---
static void fix_q4_0(uint8_t * tile) {
    const HVX_Vector m0f = Q6_Vb_vsplat_R(0x0F);
    for (int v = 0; v < 4; ++v) {
        HVX_Vector V = ((HVX_Vector *) tile)[v];
        HVX_Vector L = Q6_V_vand_VV(V, m0f);
        HVX_Vector H = Q6_Vub_vlsr_VubR(V, 4);
        HVX_VectorPair W = Q6_W_vshuff_VVR(H, L, -1);
        HVX_Vector A = Q6_Vh_vshuff_Vh(Q6_V_lo_W(W));
        HVX_Vector B = Q6_Vh_vshuff_Vh(Q6_V_hi_W(W));
        ((HVX_Vector *) tile)[v] = Q6_V_vor_VV(A, Q6_Vh_vasl_VhR(B, 4));
    }
}
static void fix_q8_0(uint8_t * tile) {
    for (int v = 0; v < 8; ++v) ((HVX_Vector *) tile)[v] = Q6_Vh_vshuff_Vh(((HVX_Vector *) tile)[v]);
}

static void fix_f8(uint8_t * tile) {
    const HVX_Vector keep = Q6_V_vsplat_R(0xff0000ff);
    const HVX_Vector b1   = Q6_V_vsplat_R(0x0000ff00);
    const HVX_Vector b2   = Q6_V_vsplat_R(0x00ff0000);
    for (int v = 0; v < 8; ++v) {
        HVX_Vector V = ((HVX_Vector *) tile)[v];
        HVX_Vector r = Q6_V_vand_VV(V, keep);
        r = Q6_V_vor_VV(r, Q6_V_vand_VV(Q6_Vuw_vlsr_VuwR(V, 8), b1));
        r = Q6_V_vor_VV(r, Q6_V_vand_VV(Q6_Vw_vasl_VwR(V, 8), b2));
        ((HVX_Vector *) tile)[v] = r;
    }
}

static uint32_t seed = 7;
static float frnd(void) { seed = seed * 1664525u + 1013904223u; return (float) ((seed >> 8) & 0xffff) / 32768.0f - 1.0f; }

static inline uint16_t f32_to_f16(float f) { __fp16 h = (__fp16) f; uint16_t u; memcpy(&u, &h, 2); return u; }
static inline float f16_to_f32(uint16_t u) { __fp16 h; memcpy(&h, &u, 2); return (float) h; }

#define MAXK 4096
#define MAXN 96
#define MAXM 64

static float W[MAXN][MAXK] __attribute__((aligned(128)));     // dequantized reference weights (n, k)
static float X[MAXM][MAXK] __attribute__((aligned(128)));     // activations (m, k)
static float Y[MAXM][MAXN] __attribute__((aligned(128)));     // device result
static float B[MAXN] __attribute__((aligned(128)));           // bias row

static int run_s(uint8_t * vtcm, int wtype, int K, int N, int M, bool fwht, bool use_bias, uint32_t s0) {
    seed = s0;
    const uint32_t ats      = htp_mm_get_weight_aligned_tile_size(wtype);
    const uint32_t nkt      = K / 32;
    const uint32_t nct      = N / 32;
    const uint32_t n_groups = (K + 2047) / 2048;
    const uint32_t mc_pad   = (M + 63) & ~63;

    // layout, single slot, from the shared builder
    struct htp_mm_w8a8_layout L;
    htp_mm_w8a8_layout_build(&L, K, M, N, N, ats, false, 1);
    uint8_t * act  = vtcm + L.off_act;
    float *   asc  = (float *) (vtcm + L.off_act_scales);
    uint8_t * raw  = vtcm + L.off_raw[0];
    uint8_t * wt   = vtcm + L.off_wt[0];
    uint8_t * out  = vtcm + L.off_out[0];
    uint8_t * f32s = vtcm + L.off_act_f32;
    memset(vtcm, 0, L.total);

    // 1. random weights, quantized, in OUR tile layout (ggml-hexagon.cpp repack), and the dequantized reference
    for (uint32_t ct = 0; ct < nct; ++ct) {
        for (uint32_t kt = 0; kt < nkt; ++kt) {
            uint8_t * tile = raw + ((size_t) ct * nkt + kt) * ats;
            uint16_t * sc = (uint16_t *) (tile + (wtype == HTP_TYPE_Q4_0 || wtype == HTP_TYPE_Q4_1 ? 512 : 1024));
            for (int row = 0; row < 32; ++row) {
                float v[32], amax = 0;
                for (int i = 0; i < 32; ++i) {
#ifdef GAUSS
                    // roughly Gaussian like trained weights (sum of 4 uniforms), not uniform full-scale
                    v[i] = (frnd() + frnd() + frnd() + frnd()) * 0.5f * (1.0f + (row % 5));
#else
                    v[i] = frnd() * (1.0f + (row % 5));
#endif
                    amax = fmaxf(amax, fabsf(v[i]));
                }
                if (wtype == HTP_TYPE_F8_E4M3) {
                    // ours: f8_e4m3_tile_offset(row, col), 0x80 stored as 0; random codes without the NaNs
                    static const uint8_t lane[4] = { 0, 2, 1, 3 };
                    for (int i = 0; i < 32; ++i) {
                        uint8_t code;
                        do { seed = seed * 1664525u + 1013904223u; code = (uint8_t) (seed >> 24); } while ((code & 0x7f) == 0x7f || (code & 0x7f) > 0x60);
                        if (code == 0x80) code = 0;
                        const int tr = (i / 4) * 4 + row / 8, tc = (row % 8) * 4 + lane[i % 4];
                        tile[tr * 32 + tc] = code;
                        const int e = (code >> 3) & 15, mnt = code & 7;
                        const float mag = e ? ldexpf(1.0f + mnt / 8.0f, e - 7) : ldexpf(mnt / 8.0f, -6);
                        W[ct * 32 + row][kt * 32 + i] = (code & 0x80) ? -mag : mag;
                    }
                    continue;
                }
                if (wtype == HTP_TYPE_Q4_1) {  // dit/211: ggml q4_1, d = (max - min) / 15, m = min; rows off centre, one constant
                    float lo = 1e30f, hi = -1e30f;
                    for (int i = 0; i < 32; ++i) {
                        v[i] = row == 7 ? 0.5f : v[i] + ((row % 4) - 1.5f) * 0.8f;
                        lo = fminf(lo, v[i]); hi = fmaxf(hi, v[i]);
                    }
                    const float d = (hi - lo) / 15.0f, id = d ? 1.0f / d : 0.0f;
                    sc[2 * row] = f32_to_f16(d); sc[2 * row + 1] = f32_to_f16(lo);
                    const float dd = f16_to_f32(sc[2 * row]), mm = f16_to_f32(sc[2 * row + 1]);
                    uint8_t q[32];
                    for (int i = 0; i < 32; ++i) { int qi = (int) ((v[i] - lo) * id + 0.5f); q[i] = (uint8_t) (qi > 15 ? 15 : qi); }
                    for (int cp = 0; cp < 16; ++cp) tile[cp * 32 + row] = (uint8_t) (q[2 * cp + 1] << 4 | q[2 * cp]);
                    for (int i = 0; i < 32; ++i) W[ct * 32 + row][kt * 32 + i] = q[i] * dd + mm;
                } else if (wtype == HTP_TYPE_Q4_0) {
                    // ggml q4_0: d = max/-8 (signed max), q = round(v/d) + 8 clamped 0..15
                    float maxv = 0; for (int i = 0; i < 32; ++i) if (fabsf(v[i]) > fabsf(maxv)) maxv = v[i];
                    const float d = maxv / -8.0f; const float id = d ? 1.0f / d : 0.0f;
                    const uint16_t dh = f32_to_f16(d); const float dd = f16_to_f32(dh);
                    uint8_t q[32];
                    for (int i = 0; i < 32; ++i) { int qi = (int) (v[i] * id + 8.5f); q[i] = (uint8_t) (qi > 15 ? 15 : qi < 0 ? 0 : qi); }
                    for (int cp = 0; cp < 16; ++cp) tile[cp * 32 + row] = (uint8_t) (q[2 * cp + 1] << 4 | q[2 * cp]);
                    sc[row] = dh;
                    for (int i = 0; i < 32; ++i) W[ct * 32 + row][kt * 32 + i] = ((int) q[i] - 8) * dd;
                } else {
                    const float d = amax / 127.0f; const float id = d ? 1.0f / d : 0.0f;
                    const uint16_t dh = f32_to_f16(d); const float dd = f16_to_f32(dh);
                    int8_t q[32];
                    for (int i = 0; i < 32; ++i) q[i] = (int8_t) roundf(v[i] * id);
                    for (int cp = 0; cp < 16; ++cp) {
                        tile[cp * 64 + 2 * row + 0] = (uint8_t) q[2 * cp];
                        tile[cp * 64 + 2 * row + 1] = (uint8_t) q[2 * cp + 1];
                    }
                    sc[row] = dh;
                    for (int i = 0; i < 32; ++i) W[ct * 32 + row][kt * 32 + i] = q[i] * dd;
                }
            }
        }
    }
    for (int r = 0; r < M; ++r) for (int k = 0; k < K; ++k) X[r][k] = frnd() * (1.0f + (r % 3)) + ((k % 97) == 0 ? 8.0f : 0.0f);
    for (int c = 0; c < N; ++c) B[c] = frnd();

    LAP(0);
    // 2. layout fix + requantize, every (column tile, K group) unit, as nm_w8a8_rescale_worker does
    int_weight_rescale_state_t st;
    memset(&st, 0, sizeof(st));
    resolve_int_weight_rescale_fns(wtype, fwht, &st.rescale_2k_fn, &st.rescale_tail_fn);
    if (!st.rescale_2k_fn) { printf("type %d: rel-err none, this engine has no INT8 weights of it\n", wtype); return 1; }
    st.dst_wt_base = wt; st.dst_bias_base = wt + L.wt_bias_offset; st.dst_scales_base = (float *) (wt + L.wt_scales_offset);
    st.src_raw = raw; st.n_col_tiles = nct; st.n_k_tiles = nkt; st.n_groups = n_groups;
    st.tail_tiles = nkt - (n_groups - 1) * 64; st.aligned_tile_size = ats; st.raw_shift = 0;
    st.n_groups_div = init_fastdiv_values(n_groups);
    for (uint32_t u = 0; u < nct * n_groups; ++u) {
        const uint32_t ct = u / n_groups, g = u % n_groups;
        const uint32_t nt = (g + 1 < n_groups) ? 64 : st.tail_tiles;
        uint8_t * base = raw + ((size_t) ct * nkt + g * 64) * ats;
        for (uint32_t t = 0; t < nt; ++t) {
#ifdef NOFIX
            continue;
#endif
            if (wtype == HTP_TYPE_Q4_0 || wtype == HTP_TYPE_Q4_1) fix_q4_0(base + t * ats);
            else if (wtype == HTP_TYPE_Q8_0) fix_q8_0(base + t * ats);
            else fix_f8(base + t * ats);
        }
        rescale_int_weight_unit(&st, ct, g, u);
    }

    LAP(1);
    // 3. activations: 4 rows a step through VTCM rows, as nm_w8a8_act_worker does
    const size_t rb = (size_t) K * 4;
    for (uint32_t r = 0; r < mc_pad; r += 4) {
        const uint32_t valid = (r < (uint32_t) M) ? ((M - r) < 4 ? (M - r) : 4) : 0;
        for (uint32_t i = 0; i < valid; ++i) memcpy(f32s + i * rb, X[r + i], rb);
        quantize_act_step_rows_f32_w8a8(act, asc, f32s, rb, r, valid, mc_pad, nkt, n_groups, K, fwht);
    }

    LAP(2);
    // 4. HMX
    core_dot_chunk_w8a8_sm(out, act, wt, wt + L.wt_bias_offset, mc_pad / 64, nct, nkt, n_groups);

    LAP(3);
    // 5. epilogue to f32, the row-chunk call of nm_w8a8_output_row_worker with one worker
    w8a8_output_col_chunk_fn_t fn = resolve_w8a8_output_col_chunk_fn(n_groups, sizeof(float), use_bias ? B : NULL, sizeof(float), true);
    memset(Y, 0, sizeof(Y));
    fn(&Y[0][0], use_bias ? B : NULL, out, asc, (const float *) (wt + L.wt_scales_offset), 0, M, mc_pad, 0, N, N, n_groups,
       MAXN, 0, N, sizeof(float));

    LAP(4);
#ifdef CYC
    printf("cycles (rel-err below) type %d K %d N %d M %d fwht %d: weights %.4f a value, activations %.4f a value, HMX %.0f MAC a cycle, output %.4f a value and group\n",
           wtype, K, N, M, (int) fwht, (double) (cyc_[1] - cyc_[0]) / ((double) K * N), (double) (cyc_[2] - cyc_[1]) / ((double) K * mc_pad),
           (double) K * N * mc_pad / (double) (cyc_[3] - cyc_[2]), (double) (cyc_[4] - cyc_[3]) / ((double) N * M * n_groups));
    fflush(stdout);
    return 0;  // the reference below takes the timing simulator half an hour; the runs without CYC compare
#endif

    // 6. compare
    double e2 = 0, r2 = 0, o2 = 0;
    for (int r = 0; r < M; ++r) for (int c = 0; c < N; ++c) {
        double ref = use_bias ? B[c] : 0.0;
        for (int k = 0; k < K; ++k) ref += (double) W[c][k] * X[r][k];
        const double o = Y[r][c];
        e2 += (o - ref) * (o - ref); r2 += ref * ref; o2 += o * o;
    }
    const double rel = sqrt(e2 / (r2 > 1e-30 ? r2 : 1e-30)), ratio = sqrt(o2 / (r2 > 1e-30 ? r2 : 1e-30));
    printf("%-5s K %4d N %3d M %2d fwht %d bias %d: rel-err %.4f out/ref %.3f %s\n", wtype == HTP_TYPE_Q4_1 ? "q4_1" : wtype == HTP_TYPE_Q4_0 ? "q4_0" : wtype == HTP_TYPE_Q8_0 ? "q8_0" : "f8",
           K, N, M, (int) fwht, (int) use_bias, rel, ratio, rel < 0.05 ? "ok" : "WRONG");
    return rel < 0.05 ? 0 : 1;
}

static int run(uint8_t * vtcm, int wtype, int K, int N, int M, bool fwht, bool use_bias) {
    return run_s(vtcm, wtype, K, N, M, fwht, use_bias, 7);
}

int main(void) {
    SIM_ACQUIRE_HVX;
#ifndef XE2_BIT
#define XE2_BIT 26
#endif
    {
        uint32_t ssr;
        __asm__ volatile("%0 = ssr" : "=r"(ssr));
        ssr |= (1u << XE2_BIT);
        __asm__ volatile("ssr = %0; isync" : : "r"(ssr));
        __asm__ volatile("%0 = ssr" : "=r"(ssr));
        printf("ssr 0x%08lx\n", (unsigned long) ssr);
    }
    uint32_t vb = __rdcfg(__vtcm_base) << 16;
    uint32_t vs = __rdcfg(__tcm_size);
    printf("vtcm base 0x%08lx cfg size %lu\n", (unsigned long) vb, (unsigned long) vs);
#if defined(NOMAP)
    // the simulator's own mapping of VTCM
#elif defined(BIGPAGE)
    // one 16 MB page, as QuRT maps VTCM on a phone: an HMX access range must not cross a TLB page
    add_translation_extended(BIGPAGE_IDX, (void *) vb, vb, 7, 7, 0, 0, 0, 3);
#else
    for (uint32_t off = 0; off < (8u << 20); off += (1u << 20)) {
        add_translation((void *) (vb + off), (void *) (vb + off), 0);
    }
#endif
#ifndef VSHIFT
#define VSHIFT 0
#endif
    uint8_t * vtcm = (uint8_t *) vb + VSHIFT;
    int bad = 0;
#ifdef ONLY_Q4_1  // dit/211; Q4_0 beside it on the same shapes
    bad += run(vtcm, HTP_TYPE_Q4_0, 256, 64, 64, false, false);
    bad += run(vtcm, HTP_TYPE_Q4_1, 256, 64, 64, false, false);
    bad += run(vtcm, HTP_TYPE_Q4_1, 256, 96, 50, false, true);
    bad += run(vtcm, HTP_TYPE_Q4_1, 320, 96, 40, false, true);
    bad += run(vtcm, HTP_TYPE_Q4_1, 2560, 64, 20, false, true);
    printf("chaintest: %s\n", bad ? "FAIL" : "PASS");
    return bad;
#endif
#ifdef CYC
    bad += run(vtcm, HTP_TYPE_Q4_0, 512, 64, 64, false, false);
    bad += run(vtcm, HTP_TYPE_Q8_0, 512, 64, 64, false, false);
    bad += run(vtcm, HTP_TYPE_Q4_0, 1024, 64, 64, false, false);
    printf("chaintest: %s\n", bad ? "FAIL" : "PASS");
    return bad;
#endif
#ifdef ONLY_REST
    bad += run(vtcm, HTP_TYPE_Q8_0, 2560, 64, 20, false, false);
    bad += run(vtcm, HTP_TYPE_F8_E4M3, 3072, 96, 64, false, false);
    bad += run(vtcm, HTP_TYPE_F8_E4M3, 3072, 96, 64, true, false);
    printf("chaintest: %s\n", bad ? "FAIL" : "PASS");
    return bad;
#endif
#ifdef ONLY_Q8_4096
    bad += run(vtcm, HTP_TYPE_Q8_0, 4096, 96, 64, false, true);
    printf("chaintest: %s\n", bad ? "FAIL" : "PASS");
    return bad;
#endif
#ifdef AB
    // FWHT A/B on identical data
    run(vtcm, HTP_TYPE_Q8_0, 256, 64, 64, false, false);
    run(vtcm, HTP_TYPE_Q8_0, 256, 64, 64, true, false);
    run(vtcm, HTP_TYPE_Q4_0, 3072, 96, 37, false, true);
    run(vtcm, HTP_TYPE_Q4_0, 3072, 96, 37, true, true);
#else
    bad += run(vtcm, HTP_TYPE_Q4_0,  256, 64, 64, false, false);
    bad += run(vtcm, HTP_TYPE_Q4_0,  256, 96, 50, false, true);
    bad += run(vtcm, HTP_TYPE_F8_E4M3, 256, 64, 64, false, false);
    bad += run(vtcm, HTP_TYPE_F8_E4M3, 256, 96, 40, true, true);
#ifdef FULL
    bad += run(vtcm, HTP_TYPE_Q4_0, 4096, 96, 64, false, false);
    bad += run(vtcm, HTP_TYPE_Q8_0, 4096, 96, 64, false, true);
    bad += run(vtcm, HTP_TYPE_Q8_0, 2560, 64, 20, false, false);
    bad += run(vtcm, HTP_TYPE_F8_E4M3, 3072, 96, 64, false, false);
#endif
#endif
    printf("chaintest: %s\n", bad ? "FAIL" : "PASS");
    return bad;
}
