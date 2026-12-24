// dit/123 on the Hexagon simulator: flash attention's softmax without a mask (in place on the tiles) against an f32
// reference and against the general path, which a mask of zeros selects and which must give the same numbers.
// fa-softmax.c is flash-attn-ops.c up to the phase that calls the workers (run.sh cuts it there). v73 and up since dit/185.
#include <stdio.h>
#include <stdint.h>
#include <string.h>
#include <math.h>
#include <stdlib.h>
#include <hexagon_standalone.h>
#include "fa-softmax.c"

void HAP_debug_v2(int level, const char * file, int line, const char * format, ...) { printf("FARF %s:%d %s\n", file, line, format); }
void HAP_debug_runtime(int level, const char * file, int line, const char * format, ...) { printf("FARF %s:%d %s\n", file, line, format); }

static uint32_t seed = 11;
static float frnd(void) { seed = seed * 1664525u + 1013904223u; return (float) ((seed >> 8) & 0xffff) / 32768.0f - 1.0f; }

enum { BC = 320, ROWS = 64 };
static struct htp_context ctx;
static struct htp_ops_context octx;

typedef struct { __fp16 * s, * p, * d; HVX_Vector * m, * l, * rows; } buf_t;

static size_t at(int r, int c) { return (size_t) (r / 32) * 32 * BC + (size_t) (c / 32) * 1024 + (r % 32 / 2) * 64 + (c % 32) * 2 + r % 2; }

// two key blocks of kv[0] and kv[1] columns over n_rows queries; `bias` on the first n_bias keys (dit/271), which the general path gets as a mask
static int run(uint8_t * vtcm, int n_rows, int kv0, int kv1, float amp, int n_bias, float bias) {
    struct hmx_fa_context fa;
    float pm[2][ROWS], pl[2][ROWS];
    float e_ref = 0, r_ref = 0, o_ref = 0, e_gen = 0, e_l = 0, g_l = 0;  // g_l: the general path's own row sum error
    __fp16 * zeros = memalign(128, ROWS * BC * 2);
    memset(zeros, 0, ROWS * BC * 2);
    struct htp_tensor mask; memset(&mask, 0, sizeof(mask)); mask.ne[0] = BC; mask.ne[1] = ROWS; mask.ne[2] = mask.ne[3] = 1;
    #define BIASED(b, c) ((b) * BC + (c) < n_bias)
    static float S[2][ROWS][BC], P[2][2][ROWS][BC];
    for (int b = 0; b < 2; b++) for (int r = 0; r < ROWS; r++) for (int c = 0; c < BC; c++) S[b][r][c] = (float) (__fp16) (amp * frnd());
    for (int way = 0; way < 2; way++) {  // 0 in place, 1 the general path
        memset(&fa, 0, sizeof(fa)); memset(vtcm, 0, 1u << 20);
        uint8_t * v = vtcm;
        #define TAKE(n) ({ uint8_t * q_ = v; v += ((n) + 2047) & ~2047u; (void *) q_; })
        fa.octx = &octx; fa.n_threads = 1; fa.G = 1; fa.Bc = BC; fa.row_buf_stride = BC / 64; fa.mask_broadcast = true;
        if (!way) { fa.n_bias_keys = n_bias; fa.key_bias = (__fp16) bias; }
        fa.src3_div3 = init_fastdiv_values(1); fa.div_G = init_fastdiv_values(1);
        for (int b = 0; b < 2; b++) { fa.vtcm_s_tiles[b] = TAKE(ROWS * BC * 2); fa.vtcm_p_tiles[b] = TAKE(ROWS * BC * 2); fa.vtcm_d_tiles[b] = TAKE(4 * 2048); }
        fa.vtcm_m_vec = TAKE(ROWS * 4); fa.vtcm_l_vec = TAKE(ROWS * 4); fa.vtcm_row_bufs = TAKE(2 * BC * 2 + 256);
        for (int r = 0; r < ROWS; r++) { ((float *) fa.vtcm_m_vec)[r] = HTP_FA_M_INITIAL_VAL; ((float *) fa.vtcm_l_vec)[r] = 0; }
        for (int b = 0; b < 2; b++) {
            const int kv = b ? kv1 : kv0;
            for (int r = 0; r < ROWS; r++) for (int c = 0; c < BC; c++) fa.vtcm_s_tiles[b][at(r, c)] = c < kv ? (__fp16) S[b][r][c] : (__fp16) 99.0f;  // stale
            for (int r = 0; r < ROWS; r++) for (int c = 0; c < BC; c++) zeros[r * BC + c] = BIASED(b, c) ? (__fp16) bias : (__fp16) 0;
            fa_softmax_args_t a; memset(&a, 0, sizeof(a));
            a.factx = &fa; a.buf_idx = b; a.kv_rows = kv; a.n_rows_g = n_rows; a.n_col_tiles = (kv + 31) / 32; a.n_tiles_per_bc = BC / 32;
            a.n_row_tiles = (n_rows + 31) / 32; a.n_row_tiles_g_br = ROWS / 32; a.Bc = BC; a.G = 1; a.kv_start = b * BC;
            if (way) { a.mask = &mask; a.mask_vtcm = zeros; a.mask_vtcm_row_stride = BC; fa_softmax_thread_mask_broadcast_g1(1, 0, &a); }
            else fa_softmax_thread_nomask(1, 0, &a);
            for (int r = 0; r < n_rows; r++) for (int c = 0; c < kv; c++) P[way][b][r][c] = fa.vtcm_p_tiles[b][at(r, c)];
        }
        memcpy(pm[way], fa.vtcm_m_vec, sizeof(pm[way])); memcpy(pl[way], fa.vtcm_l_vec, sizeof(pl[way]));
    }
    for (int r = 0; r < n_rows; r++) {
        float m = HTP_FA_M_INITIAL_VAL, l = 0;
        for (int b = 0; b < 2; b++) {
            const int kv = b ? kv1 : kv0; float mb = m, sum = 0;
            #define SB(c) (S[b][r][c] + (BIASED(b, c) ? (float) (__fp16) bias * EXP_LOG2E_F : 0))
            for (int c = 0; c < kv; c++) mb = fmaxf(mb, SB(c));
            for (int c = 0; c < kv; c++) {
                float x = SB(c) - mb;
#ifdef CONTROL
                x *= 1.02f;  // the check must notice a softmax 2 % too sharp
#endif
                const float ref = exp2f(x), d = P[0][b][r][c] - ref, g = P[0][b][r][c] - P[1][b][r][c];
                const float o = P[1][b][r][c] - ref; o_ref += o * o;
                e_ref += d * d; r_ref += ref * ref; e_gen = fmaxf(e_gen, fabsf(g)); sum += ref;
            }
            l = (b ? l * exp2f(m - mb) : 0) + sum; m = mb;
        }
        e_l = fmaxf(e_l, fabsf(pl[0][r] / l - 1)); g_l = fmaxf(g_l, fabsf(pl[1][r] / l - 1));
        if (pm[0][r] != pm[1][r]) e_gen = 9;
        e_gen = fmaxf(e_gen, fabsf(pl[0][r] / pl[1][r] - 1));
    }
    const float rel = sqrtf(e_ref / r_ref), old = sqrtf(o_ref / r_ref);
#if __HVX_ARCH__ >= 79
    const int far = !(rel < 0.002f);
#else
    // dit/185: both paths take s - m in qf16 here, a bit short of fp16 (0.3 % at scores of 12): no worse than the general one, and a cap
    const int far = !(rel < 0.004f) || !(n_bias || rel < old + 0.0001f);  // with a bias the two paths round at different places
#endif
    // s + b - m on the general path, s - (m - b) here: with a bias, two more fp16 steps at the scores' size, as a share of 2^x
    const float step = n_bias ? 2 * 0.6931f * exp2f(floorf(log2f(amp + fabsf(bias) * EXP_LOG2E_F)) - 10) : 0;
    const int bad = far || !(e_l < 0.01f) || !(e_l < g_l + 0.0006f)  /* one fp16 rounding of a sum over the engine's present error */ || !(e_gen < 0.002f + step);
    printf("simtest softmax rows %d keys %d+%d amp %.0f bias %.2f on %d: rel-err %.5f (general path's %.5f) row sum %.5f (general path's %.5f) against the general path %.5f %s\n", n_rows, kv0, kv1, amp, bias, n_bias, rel, old, e_l, g_l,
           e_gen, bad ? "WRONG" : "ok");
    return bad;
}

// The 2^x that carries a row's sum and output from one key block to the next, over the whole fraction. From v79 on the compiler's pass for spilled
// qfloat values reloads its constant as an fp16, up to 79 % too much, in an ordinary build; the engine's -flto objects do not show it (run.sh's flag).
static int carry(void) {
    static float in[64] __attribute__((aligned(128)));
    static __fp16 out[64] __attribute__((aligned(128)));
    float worst = 0, at_x = 0;
    for (int k = 0; k < 256; k++) {
        for (int j = 0; j < 64; j++) in[j] = -(float) (k * 64 + j) / 2048.0f;
        *(HVX_Vector *) out = hvx_vec_exp2_f16(hvx_vec_f32_to_f16(((HVX_Vector *) in)[0], ((HVX_Vector *) in)[1]));
        for (int j = 0; j < 64; j++) { const float e = fabsf((float) out[j] / exp2f((float) (__fp16) in[j]) - 1); if (e > worst) { worst = e; at_x = in[j]; } }
    }
    const int bad = !(worst < 0.01f);
    printf("simtest softmax the carry's 2^x: worst %.5f at %.5f %s\n", worst, at_x, bad ? "WRONG" : "ok");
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
    ctx.n_threads = 1; octx.ctx = &ctx;
    int bad = 0;
    if (CASE == 1) bad += run((uint8_t *) vb, 64, 320, 320, 6, 0, 0);
    if (CASE == 2) bad += run((uint8_t *) vb, 64, 320, 278, 12, 0, 0);  // a partial tile, as MOSS's 4118 tokens leave
    if (CASE == 3) bad += run((uint8_t *) vb, 45, 320, 33, 2, 0, 0);    // an odd row count
    if (CASE == 4) bad += run((uint8_t *) vb, 64, 320, 320, 6, 352, -0.693f);   // a whole block and a whole tile of the next
    if (CASE == 5) bad += run((uint8_t *) vb, 64, 320, 278, 12, 75, 0.693f);    // a tile of both kinds, the second block without any
    if (CASE == 6) bad += run((uint8_t *) vb, 45, 320, 20, 2, 330, -2.996f);    // both kinds in the last, partial tile
    if (CASE == 7) bad += run((uint8_t *) vb, 45, 320, 33, 2, 353, 0.693f);     // every key: a plain softmax
    if (CASE == 8) bad += carry();
    return bad;
}
