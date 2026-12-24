// dit/273: 64 query rows of one real head (scores and values from Anima on the CPU, carry_cpu.py) through flash attention's own softmax and
// carry, block after block as the op does it. The products with V are done here in f32, so what differs is the softmax and the carry.
#include <stdio.h>
#include <stdint.h>
#include <string.h>
#include <math.h>
#include <stdlib.h>
#include <hexagon_standalone.h>
#include "fa-softmax.c"
void HAP_debug_v2(int level, const char * file, int line, const char * format, ...) {}
void HAP_debug_runtime(int level, const char * file, int line, const char * format, ...) {}
enum { ROWS = 64 };
static struct htp_context ctx;
static struct htp_ops_context octx;

int main(void) {
    SIM_ACQUIRE_HVX;
    uint32_t ssr;
    __asm__ volatile("%0 = ssr" : "=r"(ssr));
    ssr |= (1u << 26);
    __asm__ volatile("ssr = %0; isync" : : "r"(ssr));
    const uint32_t vb = __rdcfg(__vtcm_base) << 16;
    for (uint32_t off = 0; off < (8u << 20); off += (1u << 20)) add_translation((void *) (vb + off), (void *) (vb + off), 0);
    ctx.n_threads = 1; octx.ctx = &ctx;
    FILE * f = fopen("rows.bin", "rb");
    int h[4];
    if (!f || fread(h, 4, 4, f) != 4) { printf("OUT no rows.bin\n"); return 1; }
    const int KV = h[1], DV = h[2], BC = h[3];
    float * S = malloc(ROWS * KV * 4), * V = malloc(KV * DV * 4), * O = calloc(ROWS * DV, 4), * R = calloc(ROWS * DV, 4);
    if (fread(S, 4, ROWS * KV, f) != (size_t) ROWS * KV || fread(V, 4, KV * DV, f) != (size_t) KV * DV) { printf("OUT short file\n"); return 1; }
    struct hmx_fa_context fa; memset(&fa, 0, sizeof(fa)); memset((void *) vb, 0, 2u << 20);
    uint8_t * v = (uint8_t *) vb;
    #define TAKE(n) ({ uint8_t * q_ = v; v += ((n) + 2047) & ~2047u; (void *) q_; })
    fa.octx = &octx; fa.n_threads = 1; fa.G = 1; fa.Bc = BC; fa.row_buf_stride = (BC + 127) / 128 * 2; fa.mask_broadcast = true;
    fa.src3_div3 = init_fastdiv_values(1); fa.div_G = init_fastdiv_values(1);
    for (int b = 0; b < 2; b++) { fa.vtcm_s_tiles[b] = TAKE(ROWS * BC * 2); fa.vtcm_p_tiles[b] = TAKE(ROWS * BC * 2); fa.vtcm_d_tiles[b] = TAKE(4 * 2048); }
    fa.vtcm_m_vec = TAKE(ROWS * 4); fa.vtcm_l_vec = TAKE(ROWS * 4); fa.vtcm_row_bufs = TAKE(4 * BC * 2 + 1024);
    for (int r = 0; r < ROWS; r++) { ((float *) fa.vtcm_m_vec)[r] = HTP_FA_M_INITIAL_VAL; ((float *) fa.vtcm_l_vec)[r] = 0; }
    for (int b = 0; b * BC < KV; b++) {
        const int kv = KV - b * BC < BC ? KV - b * BC : BC;
        #define AT(r, c) ((size_t) ((r) / 32) * 32 * BC + (size_t) ((c) / 32) * 1024 + ((r) % 32 / 2) * 64 + ((c) % 32) * 2 + (r) % 2)
        for (int r = 0; r < ROWS; r++) for (int c = 0; c < kv; c++) fa.vtcm_s_tiles[0][AT(r, c)] = (__fp16) S[r * KV + b * BC + c];
        fa_softmax_args_t a; memset(&a, 0, sizeof(a));
        a.factx = &fa; a.buf_idx = 0; a.kv_rows = kv; a.n_rows_g = ROWS; a.n_col_tiles = (kv + 31) / 32; a.n_tiles_per_bc = BC / 32;
        a.n_row_tiles = 2; a.n_row_tiles_g_br = 2; a.Bc = BC; a.G = 1; a.kv_start = b * BC;
        fa_softmax_thread_nomask(1, 0, &a);
        for (int r = 0; r < ROWS; r++) {
            const float d = b ? (float) fa.vtcm_d_tiles[0][(r / 32) * 1024 + (r % 32 / 2) * 64 + (r % 32) * 2 + r % 2] : 0;
            float * o = O + r * DV;
            for (int i = 0; i < DV; i++) o[i] *= d;
            for (int c = 0; c < kv; c++) { const float p = fa.vtcm_p_tiles[0][AT(r, c)]; if (p > 0) for (int i = 0; i < DV; i++) o[i] += p * V[(b * BC + c) * DV + i]; }
        }
    }
    double e = 0, n = 0, worst = 0;
    for (int r = 0; r < ROWS; r++) {
        float m = -1e9f, l = 0; double er = 0, nr = 0;
        for (int c = 0; c < KV; c++) m = fmaxf(m, S[r * KV + c]);
        for (int c = 0; c < KV; c++) { const float p = exp2f(S[r * KV + c] - m); l += p; if (p > 1e-7f) for (int i = 0; i < DV; i++) R[r * DV + i] += p * V[c * DV + i]; }
        for (int i = 0; i < DV; i++) { const double x = R[r * DV + i] / l, d = O[r * DV + i] / ((float *) fa.vtcm_l_vec)[r] - x; er += d * d; nr += x * x; }
        e += er; n += nr; if (sqrt(er / nr) > worst) worst = sqrt(er / nr);
    }
    printf("OUT v%d %s rows 64 keys %d in blocks of %d: the output's error %.5f of it, the worst row %.5f\n", __HVX_ARCH__, WHICH, KV, BC, sqrt(e / n), worst);
    return 0;
}
