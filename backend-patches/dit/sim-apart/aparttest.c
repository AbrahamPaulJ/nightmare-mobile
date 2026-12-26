// dit/291 on the Hexagon simulator: every loop whose loads, sums and stores 291 keeps apart, on fixed random data. Prints a hash of each output: run.sh
// compares them with the same loops of a tree without 291, which must agree to the bit. PART 1: the matmuls, 2: norm with rope and copies, 3: the decoder.
#include <stdio.h>
#include <stdint.h>
#include <string.h>
#include <math.h>
#include <stdlib.h>
#include <hexagon_standalone.h>
#include "hex-dma.h"
#include "hvx-utils.h"
#include "htp-ctx.h"

static int sim_run(worker_callback_t f, void * d, unsigned int n) { for (unsigned int i = 0; i < n; i++) f(n, i, d); return 1; }
#undef worker_pool_run_func
#define worker_pool_run_func(p, f, d, n) sim_run((f), (d), (n))
#define dma_queue_push(q, p, ds, ss, rs, nr) (true)
#define dma_queue_pop(q) ((dma_ptr) { 0 })
#define dma_queue_flush(q) ((void) 0)
#define hmx_queue_push(q, d) ((void) (d))
#define hmx_queue_pop(q) ((void) 0)
#undef work_queue_run
#define work_queue_run(q, f, d, n) sim_run((f), (d), (n))
#if PART == 1
#include "matmul-ops.c"
#include "matmul-w8a8.c"
#elif PART == 2
#include "qknorm-rope-ops.c"
#include "softmax-ops.c"
#else
#include "conv2d-ops.c"
#include "groupnorm-ops.c"
int hmx_conv2d_w8a8(struct htp_ops_context * octx) { (void) octx; return HTP_STATUS_NO_SUPPORT; }
#endif
#if PART != 1
bool dma_queue_push_wide(dma_queue * q, dma_ptr d, size_t ds, size_t ss, size_t rs, size_t n) { (void) q; (void) d; (void) ds; (void) ss; (void) rs; (void) n; return false; }
#endif
void HAP_debug_v2(int level, const char * file, int line, const char * format, ...) { printf("FARF %s:%d %s\n", file, line, format); }
void HAP_debug_runtime(int level, const char * file, int line, const char * format, ...) { printf("FARF %s:%d %s\n", file, line, format); }

static struct htp_context ctx;
static uint32_t seed = 7;
static uint32_t rnd(void) { seed = seed * 1664525u + 1013904223u; return seed >> 8; }
static float gauss(void) { float s = 0; for (int i = 0; i < 4; i++) s += (float) (rnd() & 0xffff) / 32768.0f - 1.0f; return s * 0.87f; }
// mostly ordinary values, some 0, some far off, some tiny
static float val(void) { const uint32_t k = rnd() % 64; const float g = gauss(); return k == 0 ? 0.0f : k == 1 ? g * 3000.0f : k == 2 ? g * 1e-6f : k == 3 ? -0.0f : g; }
static void * room(size_t n) { uint8_t * p = memalign(128, n + 512); memset(p, 0x7b, n + 512); return p; }
static float *  floats(size_t n) { float * p = room(n * 4); for (size_t i = 0; i < n; i++) p[i] = val(); return p; }
static __fp16 * halves(size_t n) { __fp16 * p = room(n * 2); for (size_t i = 0; i < n; i++) p[i] = (__fp16) val(); return p; }
static void tell(const char * what, int a, int b, int c, const void * p, size_t n) {
    uint32_t h = 2166136261u;
    for (size_t i = 0; i < n; i++) h = (h ^ ((const uint8_t *) p)[i]) * 16777619u;
    printf("hash %s %d %d %d %08x\n", what, a, b, c, (unsigned) h);
}

#if PART == 1
static void widen(void) {  // all 65536 values of fp16
    __fp16 * in = room(131072);
    float *  y  = room(262144);
    for (int i = 0; i < 65536; i++) ((uint16_t *) in)[i] = (uint16_t) i;
    hvx_copy_f32_f16_uu((uint8_t *) y, (const uint8_t *) in, 65536);
    tell("widen", 0, 0, 0, y, 262144);
}
static void out16(void) {
    enum { N = 128, M = 64, S = 160 };
    __fp16 * t = halves((size_t) N * M);
    float *  b = floats(S * M + 1);
    for (int k = 0; k < 16; k++) {
        const int cols = k & 1 ? 90 : 128, rows = k & 2 ? 31 : 32, start = k & 8 ? 32 : 0;
        const float scale = k & 4 ? 0.25f : 1.0f;
        for (int two = 0; two < 2; two++) {
            float * y = room(S * M * 4);
            transfer_output_chunk_fp16_to_fp32_col_chunk(y, two ? b + 1 : NULL, t, start, rows, N, N, S, S, cols, scale);
            tell(two ? "out16+src2" : "out16", cols, rows, k, y, S * M * 4);
            free(y);
        }
    }
    // called through a pointer, so compiled as in the library: inlined here, clang moved a qf32 value with a plain register copy, which loses
    // its last bit on v79 (without 291 128 of 1024 values were not the exact fp16 -> f32 conversion; the library's function has no such copy)
    void (* volatile scattered)(float *, const __fp16 *, uint32_t, uint32_t, uint32_t, uint32_t, const struct mmid_row_mapping *, uint32_t, uint32_t, size_t, size_t, uint32_t) = transfer_output_chunk_fp16_to_fp32_scattered;
    struct mmid_row_mapping map[M];
    for (int i = 0; i < M; i++) { map[i].i1 = (i * 13) % M; map[i].i2 = i % 2; }
    for (int cne = 63; cne <= 64; cne++) {
        float * y = room(2 * S * M * 4);
        scattered(y, t, 0, 0, M, N, map, 0, M, S * 4, S * M * 4, cne);
        tell("out16-scattered", cne, 0, 0, y, 2 * S * M * 4);
        free(y);
    }
}
static void in16(void) {
    enum { K = 128, M = 64, S = 160 };
    float * x = floats(2 * S * (M + 1));
    for (int i = 0; i < 2 * S * M; i += 97) x[i] *= 200.0f;  // past fp16
    for (int k = 0; k < 4; k++) {
        const int rows = k & 1 ? 45 : 64, valid = k & 2 ? 100 : 128;
        __fp16 * t = room(K * M * 2);
        transfer_activation_chunk_fp32_to_fp16(t, x + 3, rows, K, S, valid);
        tell("in16", rows, valid, 0, t, K * M * 2);
        memset(t, 0x7b, K * M * 2);
        transfer_activation_chunk_fp32_to_fp16_col_chunk(t, x, rows, K, S, 32, 96, valid - 32);
        tell("in16-cols", rows, valid, 0, t, K * M * 2);
        struct mmid_row_mapping map[M];
        for (int i = 0; i < M; i++) { map[i].i1 = (i * 13) % M; map[i].i2 = i % 2; }
        const struct fastdiv_values div = init_fastdiv_values(M);
        memset(t, 0x7b, K * M * 2);
        transfer_activation_chunk_fp32_to_fp16_gathered(t, x, 0, 0, rows, K, map, 0, M, M, &div, S * 4, S * M * 4, rows, valid);
        tell("in16-gathered", rows, valid, 0, t, K * M * 2);
        free(t);
    }
}
static void out8(void) {
    enum { N = 128, M = 64, S = 256 };
    static const int groups[4] = { 1, 2, 5, 18 };
    float *  bf = floats(S * M);
    __fp16 * bh = halves(S * M);
    for (int g = 0; g < 4; g++) {
        const int G = groups[g];
        uint8_t * o = room((size_t) G * N / 32 * 2 * 2048);
        for (int i = 0; i < G * N / 32 * 2 * 2048; i++) o[i] = (uint8_t) rnd();
        float * da = room(G * M * 4), * dw = room((size_t) G * N * 4);
        for (int i = 0; i < G * M; i++) da[i] = 1e-3f * (1.0f + fabsf(gauss()));
        for (int i = 0; i < G * N; i++) dw[i] = 1e-3f * (1.0f + fabsf(gauss()));
        for (int k = 0; k < 24; k++) {
            const int bias = k % 3, half = k / 3 & 1, tail = k / 6 & 1, nt = k / 12 & 1;
            const void * b = bias == 0 ? NULL : bias == 1 ? (const void *) bh : (const void *) bf;
            const size_t be = bias == 1 ? 2 : 4;
            const int cols = tail ? (half ? 87 : 107) : 128, rows = tail ? 62 : 64;
            uint8_t * y = room(S * M * 4);
            resolve_w8a8_output_col_chunk_fn(G, half ? 2 : 4, b, be, nt)(y, b, o, da, dw, 0, rows, M, 0, N, N, G, S, S, cols, be);
            tell("out8", G, k, 0, y, S * M * 4);
            free(y);
        }
        free(o); free(da); free(dw);
    }
}
static void fused(void) {
    enum { D = 128, H = 3, M = 46 };
    static struct htp_thread_trace tr[2];
    __fp16 * t = halves((size_t) H * D * 64);
    float *  w = floats(D), * th = floats(M * 2 * D), * none = room(2 * D * 4);
    for (int i = 0; i < M * D; i++) { const float a = gauss(); th[i * 2] = cosf(a); th[i * 2 + 1] = sinf(a); }
    for (int i = 0; i < D; i++) { none[i * 2] = 1; none[i * 2 + 1] = 0; }
    for (int k = 0; k < 16; k++) {
        const bool half = k & 1, norm = k & 2, pairs = k & 4, rope = k & 8;
        if (!norm && (pairs || rope)) continue;
        uint8_t * y = room((size_t) H * M * D * 4);
        mm_ex_heads_state_t s;
        memset(&s, 0, sizeof(s));
        s.traces = tr; s.tiles = t; s.dst = y; s.row_stride = D * (half ? 2 : 4); s.head_stride = M * D * 4; s.f16 = half; s.norm = norm ? w : NULL; s.theta = rope ? th : NULL;
        s.no_rope = none; s.pairs = pairs; s.eps = 1e-5f; s.head_dim = D; s.n_heads = H; s.n_rows = M;
        sim_run(mm_ex_heads_worker, &s, 2);
        tell("heads", k, 0, 0, y, (size_t) H * M * D * 4);
        free(y);
    }
    for (int k = 0; k < 2; k++) {
        float * y = room(M * 160 * 4);
        mm_ex_situ_state_t s;
        memset(&s, 0, sizeof(s));
        s.traces = tr; s.tiles = t; s.dst = y; s.dst_stride = 160; s.n_rows = M - 1; s.n_col_tiles = 4; s.swiglu = k; s.out_scale = 0x4400;
        sim_run(mm_ex_situ_worker, &s, 2);
        tell("gate", k, 0, 0, y, M * 160 * 4);
        free(y);
    }
}
static void more(void) {  // the row norm in two passes, its scale, a bias, a LoRA's factor
    enum { D = 128, H = 2, M = 46 };
    static struct htp_thread_trace tr[2];
    __fp16 * t = halves((size_t) H * D * 64);
    float *  w = floats(H * D), * th = floats(M * 2 * D), * none = room(2 * D * 4);
    for (int i = 0; i < D; i++) { none[i * 2] = 1; none[i * 2 + 1] = 0; }
    for (int i = 0; i < M * D; i++) { const float a = gauss(); th[i * 2] = cosf(a); th[i * 2 + 1] = sinf(a); }
    for (int k = 0; k < 4; k++) {
        const bool half = k & 1;
        uint8_t *  y = room((size_t) H * M * D * 4);
        float *    sums = room(64 * 4), * sc = floats(64);
        memset(sums, 0, 64 * 4);
        mm_ex_rownorm_state_t s;
        memset(&s, 0, sizeof(s));
        s.traces = tr; s.tiles = t; s.dst = y; s.row_stride = D * (half ? 2 : 4); s.head_stride = M * D * 4; s.f16 = half; s.weight = w; s.theta = k & 2 ? th : NULL; s.no_rope = none; s.sums = sums;
        s.head_dim = D; s.n_heads = H; s.n_rows = M;
        sim_run(mm_ex_rownorm_worker, &s, 2);
        tell("rownorm", k, 0, 0, y, (size_t) H * M * D * 4);
        tell("rownorm-sums", k, 0, 0, sums, M * 4);
        mm_ex_row_scale_state_t r;
        memset(&r, 0, sizeof(r));
        r.traces = tr; r.dst = y; r.row_stride = s.row_stride; r.head_stride = s.head_stride; r.f16 = half; r.scale = sc; r.head_dim = D; r.n_heads = H; r.n_rows = M;
        sim_run(mm_ex_row_scale_worker, &r, 2);
        tell("row-scale", k, 0, 0, y, (size_t) H * M * D * 4);
        mm_ex_q8_state_t q;
        memset(&q, 0, sizeof(q));
        uint8_t * z = room(2 * 4 * HTP_MM_WEIGHT_ALIGNED_TILE_SIZE_Q8_0);
        q.traces = tr; q.dst = z; q.src = half ? (const uint8_t *) t : (const uint8_t *) th; q.row_stride = 128 * (half ? 2 : 4); q.f16 = half; q.rows = 40; q.n_k_tiles = 4;
        sim_run(mm_ex_q8_tiles_worker, &q, 1);
        tell("lora-q8", k, 0, 0, z, 2 * 4 * HTP_MM_WEIGHT_ALIGNED_TILE_SIZE_Q8_0);
    }
    HVX_Vector out[32];
    const HVX_Vector mul = hvx_vec_splat_f32(0.37f);
    for (int k = 0; k < 4; k++) {
        for (int i = 0; i < 32; i++) out[i] = mm_ex_load_32hf((k & 1 ? (const uint8_t *) (t + 64 * i + 1) : (const uint8_t *) (th + 64 * i + 1)), k & 1, i + 1, k & 2 ? &mul : NULL);
        uint16_t h[1024];
        memcpy(h, out, sizeof(h));
        // a scaled fp16 factor's -0 came out as 0 and now stays -0: the same number, so the one difference that counts as none
        for (int i = 0; k == 3 && i < 1024; i++) h[i] = h[i] == 0x8000 ? 0 : h[i];
        tell("lora-16", k, 0, 0, h, sizeof(h));
    }
    mm_ex_bias_state_t b;
    memset(&b, 0, sizeof(b));
    b.traces = tr; b.tiles = t; b.bias = th + 1; b.n_row_tiles = 2; b.n_col_tiles = 4;
    sim_run(mm_ex_bias_worker, &b, 2);
    tell("bias", 0, 0, 0, t, 8 * 2048);
}
static void all(void) { widen(); out16(); in16(); out8(); fused(); more(); }

#elif PART == 2
static void all(void) {
    enum { H = 3, M = 13 };
    static const int dims[3] = { 64, 128, 256 };
    for (int k = 0; k < 6; k++) {
        const int D = dims[k % 3];
        float * x = floats(H * M * D), * w = floats(D), * th = floats(M * 2 * D), * y = room(H * M * D * 4);
        struct qknorm_rope_context c;
        memset(&c, 0, sizeof(c));
        c.ctx = &ctx; c.src = x; c.weight = w; c.theta = th; c.dst = y; c.head_dim = D; c.n_heads = H; c.n_tokens = M; c.n_batches = 1;
        c.src_head_stride = D; c.src_token_stride = H * D; c.src_batch_stride = H * D * M; c.epsilon = 1e-5f; c.n_threads = 2; c.split_half = k >= 3;
        sim_run(qknorm_rope_worker, &c, 2);
        tell("norm-rope", D, k >= 3, 0, y, H * M * D * 4);
    }
    float *  x = floats(1024);
    __fp16 * h = halves(1024);
    for (int n = 256; n <= 317; n += 61) for (int a = 0; a < 2; a++) {
        __fp16 * yh = room(1024 * 2);
        float *  y  = room(1024 * 4);
        hvx_copy_f16_f32_uu((uint8_t *) (yh + a), (const uint8_t *) (x + a), n);
        tell("copy-16-32", n, a, 0, yh, 2048);
        hvx_copy_f32_f16_uu((uint8_t *) (y + a), (const uint8_t *) (h + a), n);
        tell("copy-32-16", n, a, 0, y, 4096);
        memset(y, 0x7b, 4096);
        hvx_scale_f32((uint8_t *) (y + a), (const uint8_t *) (x + a), n, 0.37f);
        tell("scale", n, a, 0, y, 4096);
    }
    float * mask = floats(256), * p = room(1024), * q = room(1024), * y = room(1024), * s = room(1024);
    for (int i = 0; i < 256; i++) s[i] = gauss() * 3;
    hvx_fast_softmax_prep_f32((const uint8_t *) s, (uint8_t *) p, 256, 0.5f, (const uint8_t *) mask, 1.0f);
    tell("softmax-in", 0, 0, 0, p, 1024);
    hvx_fast_softmax_f32((const uint8_t *) s, (uint8_t *) y, (uint8_t *) q, 256);
    tell("softmax", 0, 0, 0, y, 1024);
}
#else
static void all(void) {
    enum { OC = 34, W = 100, H = 8, XT = 3 };
    __fp16 * c = halves(2 * H * XT * 1024);
    float *  bias = floats(OC), * res = floats((size_t) (2 * OC + 2) * W * H);
    static const int flags[4] = { 0, HTP_CONV2D_BIAS, HTP_CONV2D_BIAS | HTP_CONV2D_RESIDUAL, HTP_CONV2D_BIAS | HTP_CONV2D_DUP_UP_RESIDUAL };
    for (int k = 0; k < 16; k++) {
        const int f = flags[k & 3], x0 = k & 4 ? 4 : 0, odd = k & 8 ? 1 : 0;
        for (int half = 0; half < ((f & ~HTP_CONV2D_BIAS) ? 1 : 2); half++) {
            float *     y = room((size_t) OC * W * H * 4);
            atomic_uint next = 0;
            struct conv2d_store_state s;
            memset(&s, 0, sizeof(s));
            s.ctx = &ctx; s.c = c; s.dst = y; s.bias = bias; s.residual = f & ~HTP_CONV2D_BIAS ? res : NULL; s.ow = W; s.oh = H; s.oc = OC - odd; s.x0 = x0; s.y0 = 0; s.valid_w = W - x0 - 2;
            s.tile_h = H; s.x_tiles = XT; s.m_tiles = H * XT; s.residual_w = W / 2; s.residual_h = H / 2; s.residual_channel_ratio = 1; s.residual_factor_t = 1; s.next_pair = &next; s.flags = f; s.output_f16 = half;
            conv2d_store_output_worker(1, 0, &s);
            tell("conv-out", k, half, 0, y, (size_t) OC * W * H * 4);
            free(y);
        }
    }
    float * x = floats(32 * 40 * 60);
    for (int k = 0; k < 2; k++) {
        const int XH = 6, tiles = 2 * XH * 9 * 1 * 4;
        __fp16 *  a = room((size_t) tiles * 2048);
        struct conv2d_prepare_state s;
        memset(&s, 0, sizeof(s));
        s.ctx = &ctx; s.src = x; s.a = a; s.src_w = 60; s.src_h = 40; s.sx0 = 2 + k; s.sy0 = 1; s.kh = s.kw = 3; s.ic_blocks = 1; s.n_groups = 2; s.group_channels = 16; s.k_tiles = s.activation_k_tiles = 9;
        s.tile_w = 64; s.tile_h = XH - 2; s.halo_h = XH; s.halo_w = 66; s.x_tiles = 2; s.m_tiles = (XH - 2) * 2; s.upscale2 = s.direct_upscale2 = true;
        conv2d_prepare_upscale_group_direct(&s, 0);
        conv2d_prepare_upscale_group_direct(&s, 1);
        tell("conv-in-up2", k, 0, 0, a, (size_t) tiles * 2048);
    }
    enum { C = 5, S = 230 };
    float * y = room(C * S * 4), * st = room(S * 4), * w = floats(C);
    struct rms_norm_mul_silu_state r = { .src = floats(C * S), .weight = w, .dst = y, .stats = st, .spatial = S, .channels = C, .count = S, .epsilon = 1e-6f };
    sim_run(rms_norm_mul_silu_worker, &r, 1);
    tell("rms-silu", 0, 0, 0, y, C * S * 4);
}
#endif

int main(void) {
    SIM_ACQUIRE_HVX;
    all();
    printf("aparttest part %d: end\n", PART);
    return 0;
}
