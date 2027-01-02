// dit/120 on the Hexagon simulator (no phone): op_matmul_ex itself, the whole of matmul-ops.c included, with the worker
// threads, the DMA queue and the HMX queue replaced by direct calls, against an f32 reference (hardware floats: software doubles took the simulator minutes).
// Built and run by .github/workflows/dit-sim.yml. The simulator maps VTCM in 1 MB pages and faults an HMX range that
// crosses one, so every case's layout stays under 1 MB.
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
static dma_ptr   sim_q[64];
static unsigned  sim_w, sim_r;
static bool sim_push(dma_ptr p, size_t ds, size_t ss, size_t rs, size_t nr) {
    for (size_t i = 0; i < nr; i++) memcpy((uint8_t *) p.dst + i * ds, (const uint8_t *) p.src + i * ss, rs);
    sim_q[sim_w++ & 63] = p;
    return true;
}
static dma_ptr sim_pop(void) { return sim_q[sim_r++ & 63]; }
static bool sim_hmx(struct hmx_queue_desc d) { d.func(d.data); return true; }
#undef worker_pool_run_func
#define worker_pool_run_func(p, f, d, n) sim_run((f), (d), (n))
#define dma_queue_push(q, p, ds, ss, rs, nr) sim_push((p), (ds), (ss), (rs), (nr))
#define dma_queue_pop(q) sim_pop()
#define dma_queue_flush(q) ((void) 0)
#define hmx_queue_push(q, d) sim_hmx(d)
#define hmx_queue_pop(q) ((void) 0)
#undef work_queue_run
#define work_queue_run(q, f, d, n) sim_run((f), (d), (n))
// dit/277: a prefetch that starts at the rotary angles must end with them
static uintptr_t sim_th0, sim_th1; static int sim_past;
static void sim_fetch(const void * p, uint32_t width, uint32_t stride, uint32_t height) {
    const uintptr_t a = (uintptr_t) p;
    if (height && a >= sim_th0 && a <= sim_th1 && a + (size_t) stride * (height - 1) + width > sim_th1) sim_past++;
}
#include "hex-utils.h"
static size_t sim_heap;  // dit/334: 0, or the smallest size the heap refuses
static void * sim_memalign(size_t a, size_t n) { return sim_heap && n >= sim_heap ? NULL : memalign(a, n); }
#define memalign(a, n) sim_memalign((a), (n))
#define hex_l2fetch(p, w, s, h) sim_fetch((p), (w), (s), (h))
#include "matmul-ops.c"
#include "qknorm-rope-ops.c"

#include "matmul-w8a8.c"  // dit/136
void HAP_debug_v2(int level, const char * file, int line, const char * format, ...) { printf("FARF %s:%d %s\n", file, line, format); }
void HAP_debug_runtime(int level, const char * file, int line, const char * format, ...) { printf("FARF %s:%d %s\n", file, line, format); }

static uint32_t seed = 7;
static float frnd(void) { seed = seed * 1664525u + 1013904223u; return (float) ((seed >> 8) & 0xffff) / 32768.0f - 1.0f; }
static uint16_t f2h(float f) { __fp16 h = (__fp16) f; uint16_t u; memcpy(&u, &h, 2); return u; }
static float h2f(uint16_t u) { __fp16 h; memcpy(&h, &u, 2); return (float) h; }

static struct htp_tensor * tens(int type, uint32_t ne0, uint32_t ne1, uint32_t nb0, uint32_t nb1, size_t bytes) {
    struct htp_tensor * t = calloc(1, sizeof(*t));
    t->type = type; t->ne[0] = ne0; t->ne[1] = ne1; t->ne[2] = t->ne[3] = 1;
    t->nb[0] = nb0; t->nb[1] = nb1; t->nb[2] = t->nb[3] = nb1 * ne1;
    t->data = (uint32_t) (uintptr_t) memalign(128, bytes + 256); t->size = bytes;
    memset((void *) (uintptr_t) t->data, 0, bytes + 256);
    return t;
}

static struct htp_context ctx;

// The graph before dit/120-122, from its own kernels: one plain product a factor, f32 tensors between them.
static void plain_product(struct htp_tensor * w, struct htp_tensor * x, struct htp_tensor * dst) {
    struct htp_ops_context o;
    memset(&o, 0, sizeof(o));
    o.ctx = &ctx; o.op = HTP_OP_MUL_MAT_EX; o.n_threads = ctx.n_threads; o.n_threads_div = ctx.n_threads_div;
    o.src[0] = w; o.src[1] = x; o.dst = dst;
    struct htp_mm_kernel_params * kp = (struct htp_mm_kernel_params *) o.kernel_params;
    kp->kernel_type = HTP_MM_KERNEL_HMX_2D; kp->n_hmx = 1; kp->pipeline = 1; kp->m_chunk = 32; kp->n_chunk = 32;
    kp->n_threads = ctx.n_threads; kp->n_act_threads = 1;
    kp->tile_size = htp_mm_get_weight_tile_size(w->type); kp->aligned_tile_size = htp_mm_get_weight_aligned_tile_size(w->type);
    kp->div_n_act_threads = init_fastdiv_values(1); kp->div_ne00_padded = init_fastdiv_values(w->ne[0]);
    sim_w = sim_r = 0;
    if (op_matmul_ex(&o) != HTP_STATUS_OK) printf("FARF the plain product failed\n");
}

// dit/136's reference: dit/115's own INT8 matmul on the same weight and rows
static void plain_int8(struct htp_tensor * w, struct htp_tensor * x, struct htp_tensor * dst, bool fwht) {
    struct htp_mm_kernel_params kp;
    memset(&kp, 0, sizeof(kp));
    uint32_t mc = 0, nc = 0; bool pipe = false; size_t total = 0;
    const uint32_t ats = htp_mm_get_weight_aligned_tile_size(w->type);
    if (!htp_mm_w8a8_solve(w->ne[0], x->ne[1], w->ne[1], ats, ctx.n_threads, ctx.vtcm_size, &mc, &nc, &pipe, &total)) printf("FARF no INT8 chunks\n");
    kp.m_chunk = mc; kp.n_chunk = nc; kp.pipeline = pipe; kp.n_threads = ctx.n_threads; kp.n_prefetch = fwht ? HTP_MM_W8A8_FLAG_FWHT : 0;
    sim_w = sim_r = 0;
    if (hmx_w8a8_mm_2d_f32(&ctx, (float *) (uintptr_t) dst->data, NULL, 0, (const float *) (uintptr_t) x->data, (const uint8_t *) (uintptr_t) w->data, x->ne[1],
                           w->ne[0], w->ne[1], x->nb[1] / 4, w->nb[1], w->type, dst->nb[1] / 4, w->ne[1], &kp, 1.0f, NULL, 0, 0, NULL, 0, 0) != 0) printf("FARF the INT8 product failed\n");
}

// dit/166: the same op three times, its INT8 tiles made anew, made and stored, fetched: the same bits each time. Tiles and tail are put back.
static int KEEP = 0;
static int keep_bad = 0;
static size_t keep_bytes(const struct htp_tensor * w) { return (size_t) w->nb[1] * w->ne[1] + w->ne[1] / 32 * htp_mm_w8a8_keep_tail_bytes(w->ne[0]); }
static void keep_2d(struct htp_tensor * w, struct htp_tensor * x, uint32_t nc, bool pipe, uint32_t mc, const float * ws) {  // dit/115's driver
    const size_t out = (size_t) w->ne[1] * x->ne[1] * 4;
    uint8_t * res[4]; uint8_t * orig = malloc(keep_bytes(w)); memcpy(orig, (void *) (uintptr_t) w->data, keep_bytes(w));
    // dit/167: the fourth time with the inputs in two tensors, as linear2 has them, and the kept tiles
    const int K = w->ne[0], M = x->ne[1], K0 = 64, S1 = K - K0 + 32;
    float * x0 = memalign(128, (size_t) M * K0 * 4), * x1 = memalign(128, (size_t) M * S1 * 4);
    for (int m = 0; m < M; m++) { memcpy(x0 + m * K0, (float *) (uintptr_t) x->data + m * K, K0 * 4); memcpy(x1 + m * S1, (float *) (uintptr_t) x->data + m * K + K0, (K - K0) * 4); }
#ifdef CONTROL
    x1[5] += 1.0f;
#endif
    for (int mode = 0; mode < 4; mode++) {
        struct htp_mm_kernel_params kp; memset(&kp, 0, sizeof(kp));
        kp.m_chunk = mc; kp.n_chunk = nc; kp.pipeline = pipe; kp.n_threads = ctx.n_threads; kp.n_prefetch = HTP_MM_W8A8_FLAG_FWHT;
        res[mode] = memalign(128, out); memset(res[mode], 0, out); memset(ctx.vtcm_base, 0x5a, ctx.vtcm_size);
        sim_w = sim_r = 0;
        uint32_t tail = w->nb[1] * w->ne[1] / 128;
#ifdef CONTROL
        if (mode == 2) tail += 1;
#endif
        const bool two = mode == 3;
        if (hmx_w8a8_mm_2d_f32(&ctx, (float *) res[mode], NULL, 0, two ? x0 : (const float *) (uintptr_t) x->data, (const uint8_t *) (uintptr_t) w->data, x->ne[1], w->ne[0], w->ne[1],
                               two ? K0 : x->nb[1] / 4, w->nb[1], w->type, w->ne[1], w->ne[1], &kp, 0.5f, ws, two ? 2 : mode, tail, two ? x1 : NULL, S1, K0) != 0) { printf("FARF keep_2d failed\n"); keep_bad++; }
        if (sim_w != sim_r) { printf("FARF keep_2d: %u DMAs pushed, %u popped\n", sim_w, sim_r); keep_bad++; }
    }
    const int d1 = memcmp(res[0], res[1], out) != 0, d2 = memcmp(res[0], res[2], out) != 0, d3 = memcmp(res[0], res[3], out) != 0, same = memcmp(orig, (void *) (uintptr_t) w->data, keep_bytes(w)) == 0;
    if (d1 || d2 || d3 || same) { printf("kept, 2D nc %u pipe %d: stored %s, fetched %s, from two inputs %s, the weight %s\n", nc, pipe, d1 ? "differs" : "same", d2 ? "differs" : "same", d3 ? "differs" : "same", same ? "untouched" : "replaced"); keep_bad++; }
    memcpy((void *) (uintptr_t) w->data, orig, keep_bytes(w));
}

// dit/331: which rows and columns go together must not change a byte, in dit/136's op (run() below) and in dit/115's driver
static int chunks_tried = 0, once_tried = 0, short_tried = 0;  // dit/334: every choice of several batches again, with the tiles made once
static void same_bytes(const char * what, const uint8_t * a, uint8_t * b, size_t n, int mc, int nc) {
#ifdef CHUNK_CONTROL
    b[n / 2] ^= 1;  // the check must notice one bit
#endif
    chunks_tried++;
    if (memcmp(a, b, n) != 0) { printf("FARF chunks, %s: %d rows x %d columns give other bytes\n", what, mc, nc); keep_bad++; }
    if (sim_w != sim_r) { printf("FARF chunks, %s: %u DMAs pushed, %u popped\n", what, sim_w, sim_r); keep_bad++; }
}
// dit/252 norms a whole row (Wan, act 8): its squares are summed chunk by chunk, in floats, so other chunks round the sum another way. There
// the values are held to 0.2 % of the value or of the rms, whichever is more; an fp16 step is up to 0.1 %
static void same_values(const uint8_t * a, uint8_t * b, size_t n, bool f16, int mc, int nc) {
    double r2 = 0, worst = 0; size_t differ = 0;
#define AT(p, i) (f16 ? (double) ((const __fp16 *) (p))[i] : (double) ((const float *) (p))[i])
#ifdef CHUNK_CONTROL
    if (f16) { ((__fp16 *) b)[n / 2] *= 1.01f; } else { ((float *) b)[n / 2] *= 1.01f; }
#endif
    for (size_t i = 0; i < n; i++) r2 += AT(a, i) * AT(a, i) / n;
    for (size_t i = 0; i < n; i++) {
        const double d = fabs(AT(a, i) - AT(b, i)) / fmax(fabs(AT(a, i)), sqrt(r2));
        differ += d != 0; if (!(d <= worst)) worst = d;
    }
#undef AT
    chunks_tried++;
    printf("chunks, row norm: %d x %d: %u of %u differ, at most %.1e\n", mc, nc, (unsigned) differ, (unsigned) n, worst);
    if (!(worst <= 2e-3) || sim_w != sim_r) { printf("FARF chunks, row norm: %d rows x %d columns too far off\n", mc, nc); keep_bad++; }
}
static void once_dirty(void) { if (ctx.i8_once_base) memset(ctx.i8_once_base, 0x5a, ctx.i8_once_size); }
static void once_used(uint32_t k, uint32_t n) {  // the op must have stored there: the last column tile's scales are no longer 0x5a
    const size_t end = (size_t) n * k + n / 32 * htp_mm_w8a8_keep_tail_bytes(k); uint32_t last = 0x5a5a5a5a;
    if (ctx.i8_once_size >= end) memcpy(&last, (uint8_t *) ctx.i8_once_base + end - 4, 4);
    once_tried++;
    if (last == 0x5a5a5a5a) { printf("FARF once: nothing was stored\n"); keep_bad++; }
}
// a heap that has no room for the tiles (1), or none beside them (2): each batch makes its own, the same bytes. Once a case
static void once_heap(int f, uint32_t k, uint32_t n) {
    if (f) { free(ctx.i8_once_base); ctx.i8_once_base = NULL; ctx.i8_once_size = ctx.i8_once_short = 0; }
    sim_heap = f == 1 ? (size_t) n * k : f == 2 ? HTP_MM_W8A8_ONCE_ROOM : 0;
}
static void once_none(void) {
    if (ctx.i8_once_base || ctx.i8_once_size || !ctx.i8_once_short) { printf("FARF once: a short heap was not noticed\n"); keep_bad++; }
    short_tried++; sim_heap = 0; ctx.i8_once_short = 0;
}
#define ONCE_HEAPS(f) for (int f = short_tried ? 0 : 2; f >= 0; f--)
static void chunks_2d(struct htp_tensor * w, struct htp_tensor * x, bool fwht) {
    const size_t out = (size_t) w->ne[1] * x->ne[1] * 4; const uint32_t ats = htp_mm_get_weight_aligned_tile_size(w->type);
    uint8_t * first = NULL;
    for (int mc = 64; mc < (int) x->ne[1] + 64; mc += 64) for (int nc = 32; nc <= (int) w->ne[1] && nc <= 96; nc += 32) for (int pipe = 0; pipe < 2; pipe++) {
        struct htp_mm_w8a8_layout L; htp_mm_w8a8_layout_build(&L, w->ne[0], mc, nc, w->ne[1], ats, pipe, ctx.n_threads);
        if (L.total > ctx.vtcm_size) continue;
        struct htp_mm_kernel_params kp; memset(&kp, 0, sizeof(kp));
        kp.m_chunk = mc; kp.n_chunk = nc; kp.pipeline = pipe; kp.n_threads = ctx.n_threads; kp.n_prefetch = fwht ? HTP_MM_W8A8_FLAG_FWHT : 0;
        uint8_t * r = memalign(128, out); memset(r, 0, out); memset(ctx.vtcm_base, 0x5a, ctx.vtcm_size); sim_w = sim_r = 0;
        if (hmx_w8a8_mm_2d_f32(&ctx, (float *) r, NULL, 0, (const float *) (uintptr_t) x->data, (const uint8_t *) (uintptr_t) w->data, x->ne[1], w->ne[0], w->ne[1], x->nb[1] / 4, w->nb[1],
                               w->type, w->ne[1], w->ne[1], &kp, 1.0f, NULL, 0, 0, NULL, 0, 0) != 0) { printf("FARF chunks_2d: %d x %d failed\n", mc, nc); keep_bad++; }
        if (!first) { first = r; continue; }
        same_bytes("plain", first, r, out, mc, nc);
        if ((int) x->ne[1] > mc) ONCE_HEAPS(f) {
            once_heap(f, w->ne[0], w->ne[1]);
            kp.n_prefetch |= HTP_MM_W8A8_FLAG_ONCE; memset(r, 0, out); memset(ctx.vtcm_base, 0x5a, ctx.vtcm_size); sim_w = sim_r = 0; once_dirty();
            if (hmx_w8a8_mm_2d_f32(&ctx, (float *) r, NULL, 0, (const float *) (uintptr_t) x->data, (const uint8_t *) (uintptr_t) w->data, x->ne[1], w->ne[0], w->ne[1], x->nb[1] / 4, w->nb[1],
                                   w->type, w->ne[1], w->ne[1], &kp, 1.0f, NULL, 0, 0, NULL, 0, 0) != 0) { printf("FARF once_2d: %d x %d failed\n", mc, nc); keep_bad++; }
            same_bytes("plain, tiles made once", first, r, out, mc, nc); if (f) once_none(); else once_used(w->ne[0], w->ne[1]);
        }
        free(r);
    }
    free(first);
}

// dit/128's inputs for the next case: the input scale, and the weight scale (0 none, 1 one value, 2 one a channel)
static float X_SCALE = 1.0f, WS0 = 0.0011f;
static int   WS      = 0;
static int   F8_LO   = 0x40;  // the fp8 weights' smallest positive byte: 0x40 for a scaled file's range, 0x18 for plain weights

static float f8_value(uint8_t b) {
    const int e = (b >> 3) & 15, m = b & 7;
    const float v = e ? ldexpf(1.0f + m / 8.0f, e - 7) : ldexpf(m / 8.0f, -6);
    return b & 0x80 ? -v : v;
}

static int EXACT = 0;
static int XROW = 0;     // dit/140: rows 10^-3 to 10^3 in size, each judged by itself
static int NO_ROPE = 0;  // dit/252: a row norm without a rope, no theta at all
#define EXPN(g) expf(fminf(-(g), 80.0f))  // the simulator's expf gives 0 for a very large argument
static float XMAG = 1.0f;  // the rows of x times this: products past what fp16 holds
static float IN_SCALE = 1.0f;  // dit/292: SWIGLU's products are held times this; the result is without it
static int I8 = 0;       // dit/136: the base product on the INT8 HMX; 2: with the rotation
static float GELU(float x) { return EXACT ? 0.5f * x * (1 + tanhf(0.7978845608f * x * (1 + 0.044715f * x * x))) : x / (1 + expf(-1.702f * x)); }

static struct htp_tensor * as_f16(const float * v, int ne0, int ne1) {
    struct htp_tensor * t = tens(HTP_TYPE_F16, ne0, ne1, 2, ne0 * 2, (size_t) ne0 * ne1 * 2);
    for (size_t i = 0; i < (size_t) ne0 * ne1; i++) ((uint16_t *) (uintptr_t) t->data)[i] = f2h(v[i]);
    return t;
}

static int run(uint8_t * vtcm, size_t vsize, int wtype, int K, int N, int M, int mc, int nc, int n_lora, const int * R, const float * S,
               bool bias, bool f16_lora, int act, bool f16_out) {  // act: enum ggml_mul_mat_ex_act
    const bool situ = act == 1, rownorm = act == 8, qknorm = act == 3 || act == 7 || act == 9 || rownorm, heads = act == 2 || qknorm, gelu = act == 4 || act == 5, swiglu = act == 6;
    const int P = situ || swiglu ? 2 : 1, ND = N / P, HD = heads ? 128 : 0, unit = situ || swiglu ? 64 : heads ? HD : 32;
    float * W = calloc((size_t) K * N, 4);
    struct htp_tensor * w;
    if (wtype == HTP_TYPE_Q4_0) {
        w = tens(wtype, K, N, 18, K / 32 * 18, (size_t) K * N / 32 * 18);
        uint8_t * p = (uint8_t *) (uintptr_t) w->data;
        for (int ct = 0; ct < N / 32; ct++) for (int kt = 0; kt < K / 32; kt++) {
            uint8_t * tile = p + ((size_t) ct * (K / 32) + kt) * 576;
            for (int r = 0; r < 32; r++) {
                const uint16_t dh = f2h(0.01f * (1 + r % 5)); const float d = h2f(dh);
                ((uint16_t *) (tile + 512))[r] = dh;
                for (int i = 0; i < 32; i++) {
                    const int q = (int) ((frnd() + 1.0f) * 7.99f);
                    tile[(i / 2) * 32 + r] |= (uint8_t) (i & 1 ? q << 4 : q);
                    W[(size_t) (ct * 32 + r) * K + kt * 32 + i] = (q - 8) * (float) d;
                }
            }
        }
    } else if (wtype == HTP_TYPE_MXFP4) {  // the host's repack: nibbles as q4_0's, then one exponent byte a row
        static const float kv[16] = { 0, 1, 2, 3, 4, 6, 8, 12, 0, -1, -2, -3, -4, -6, -8, -12 };
        w = tens(wtype, K, N, 17, K / 32 * 17, (size_t) K * N / 32 * 17);
        for (int ct = 0; ct < N / 32; ct++) for (int kt = 0; kt < K / 32; kt++) {
            uint8_t * tile = (uint8_t *) (uintptr_t) w->data + ((size_t) ct * (K / 32) + kt) * 544;
            for (int r = 0; r < 32; r++) {
                tile[512 + r] = 121 + r % 4;
                for (int i = 0; i < 32; i++) {
                    const int q = (int) ((frnd() + 1.0f) * 7.99f);
                    tile[(i / 2) * 32 + r] |= (uint8_t) (i & 1 ? q << 4 : q);
                    W[(size_t) (ct * 32 + r) * K + kt * 32 + i] = ldexpf(kv[q], 121 + r % 4 - 128);
                }
            }
        }
    } else if (wtype == HTP_TYPE_Q8_0) {  // dit/336, the host's repack: two inputs a pair of bytes, 32 outputs a vector, then 32 scales
        w = tens(wtype, K, N, 34, K / 32 * 34, (size_t) K * N / 32 * 34 + N / 32 * htp_mm_w8a8_keep_tail_bytes(K));
        for (int ct = 0; ct < N / 32; ct++) for (int kt = 0; kt < K / 32; kt++) {
            uint8_t * tile = (uint8_t *) (uintptr_t) w->data + ((size_t) ct * (K / 32) + kt) * 1088;
            for (int r = 0; r < 32; r++) {
                const uint16_t dh = f2h(0.0006f * (1 + r % 5)); const float d = h2f(dh);
                ((uint16_t *) (tile + 1024))[r] = dh;
                for (int i = 0; i < 32; i++) {
                    const int q = (int) (frnd() * 127.0f);
                    tile[(i / 2) * 64 + 2 * r + (i & 1)] = (uint8_t) (int8_t) q;
                    W[(size_t) (ct * 32 + r) * K + kt * 32 + i] = q * d;
                }
            }
        }
    } else if (wtype == HTP_TYPE_F8_E4M3) {  // the host's repack: words of 4 inputs, 8 outputs a vector quarter
        w = tens(wtype, K, N, 1, K, (size_t) K * N + N / 32 * htp_mm_w8a8_keep_tail_bytes(K));
        for (int ct = 0; ct < N / 32; ct++) for (int kt = 0; kt < K / 32; kt++) {
            uint8_t * tile = (uint8_t *) (uintptr_t) w->data + ((size_t) ct * (K / 32) + kt) * 1024;
            for (int tr = 0; tr < 32; tr++) for (int q = 0; q < 8; q++) for (int j = 0; j < 4; j++) {
                static const int at[4] = { 0, 2, 1, 3 };
                const float x01 = (frnd() + 1.0f) * 0.4999f;
                const uint8_t b = (uint8_t) (F8_LO + (int) (x01 * (0x7e - 0x40))) | (frnd() < 0 ? 0x80 : 0);
                tile[(tr * 8 + q) * 4 + at[j]] = b;
                W[(size_t) (ct * 32 + (tr % 4) * 8 + q) * K + kt * 32 + (tr / 4) * 4 + j] = f8_value(b);
            }
        }
    } else {
        w = tens(HTP_TYPE_F16, K, N, 2, K * 2, (size_t) K * N * 2);
        for (size_t i = 0; i < (size_t) K * N; i++) { const uint16_t h = f2h(frnd() * 0.05f); ((uint16_t *) (uintptr_t) w->data)[i] = h; W[i] = h2f(h); }
    }
    struct htp_tensor * x = tens(HTP_TYPE_F32, K, M, 4, K * 4, (size_t) K * M * 4);
    float * X = (float *) (uintptr_t) x->data;
    for (int i = 0; i < K * M; i++) X[i] = h2f(f2h(frnd() * (1.0f + i % 3))) * (XROW ? powf(10.0f, (float) (i / K % 7) - 3.0f) : 1.0f) * XMAG;
    struct htp_tensor * dst = tens(HTP_TYPE_F32, ND, M, 4, ND * 4, (size_t) ND * M * 4);
    struct htp_tensor * norm = NULL, * theta = NULL;
    if (heads) {
        const int es = f16_out ? 2 : 4;
        dst = tens(f16_out ? HTP_TYPE_F16 : HTP_TYPE_F32, HD, M, es, HD * es, (size_t) N * M * es);
        dst->ne[2] = N / HD; dst->nb[2] = HD * es * M; dst->nb[3] = N * M * es;
    }
    if (qknorm) {
        const int NW = rownorm ? N : HD;  // dit/252: a weight a column
        norm = tens(HTP_TYPE_F32, NW, 1, 4, NW * 4, NW * 4);
        theta = tens(HTP_TYPE_F32, 2 * HD, M, 4, HD * 8, (size_t) M * HD * 8);
        sim_th0 = theta->data; sim_th1 = sim_th0 + (size_t) M * HD * 8;
        for (int i = 0; i < NW; i++) ((float *) (uintptr_t) norm->data)[i] = 1.0f + 0.5f * frnd();
        for (int m = 0; m < M; m++) for (int j = 0; j < HD / 2; j++) {   // [cos, -sin, sin, cos] a pair
            float * t = (float *) (uintptr_t) theta->data + m * 2 * HD + 4 * j; const float a = NO_ROPE ? 0.0f : 0.3f * (m + 1) / (j + 1);
            t[0] = t[3] = cosf(a); t[2] = sinf(a); t[1] = -t[2];
        }
    }
    struct htp_tensor * b = bias ? tens(HTP_TYPE_F32, N, 1, 4, N * 4, N * 4) : NULL;
    if (b) for (int i = 0; i < N; i++) ((float *) (uintptr_t) b->data)[i] = frnd();

    struct htp_ops_context o;
    memset(&o, 0, sizeof(o));
    o.ctx = &ctx; o.op = HTP_OP_MUL_MAT_EX; o.n_threads = ctx.n_threads; o.n_threads_div = ctx.n_threads_div;
    struct htp_tensor * half[2] = { w, NULL };
    if (swiglu) for (int s = 0; s < 2; s++) {  // dit/154: the columns' two halves as two weights, each in its own memory
        half[s] = tens(wtype, K, ND, w->nb[0], w->nb[1], (size_t) ND * w->nb[1] + ND / 32 * htp_mm_w8a8_keep_tail_bytes(K));
        memcpy((void *) (uintptr_t) half[s]->data, (const uint8_t *) (uintptr_t) w->data + (size_t) s * ND * w->nb[1], (size_t) ND * w->nb[1]);
    }
#ifdef CONTROL
    if (swiglu && CASE != 87) { struct htp_tensor * t = half[0]; half[0] = half[1]; half[1] = t; }  // the check must notice value and gate changed places
#endif
    o.src[0] = half[0]; o.src[1] = x; o.src[2] = b; o.dst = dst; o.op_params[0] = n_lora; o.op_params[4] = act; if (norm) { o.src[2] = norm; o.src[9] = theta; const float eps = 1e-6f; memcpy(&o.op_params[5], &eps, 4); }
    if (swiglu) o.src[9] = half[1];
    if (rownorm) o.src[3 + 2 * n_lora] = b;
    if (NO_ROPE) o.src[9] = NULL;
    float * wsv = calloc(N, 4); struct htp_tensor * wst = NULL;
    if (X_SCALE != 1.0f || WS) {
        memcpy(&o.op_params[act == 6 ? 8 : 6], &X_SCALE, 4);  // dit/173: SWIGLU's is after the activation
    }
    if (IN_SCALE != 1.0f) memcpy(&o.op_params[6], &IN_SCALE, 4);
    if (WS) {
        struct htp_tensor * t = tens(HTP_TYPE_F32, WS == 2 ? N : 1, 1, 4, (WS == 2 ? N : 1) * 4, (WS == 2 ? N : 1) * 4);
        for (int i = 0; i < (WS == 2 ? N : 1); i++) ((float *) (uintptr_t) t->data)[i] = WS0 * (1.0f + 0.3f * (i % 7));
        for (int i = 0; i < N; i++) wsv[i] = ((float *) (uintptr_t) t->data)[WS == 2 ? i : 0];
        wst = t;
        if (act == 0) {
            o.src[9] = t;
        } else {  // dit/160: after the LoRAs; SWIGLU's two weights each have their own
            o.op_params[7] = 1; o.src[3 + 2 * n_lora] = t;
            if (swiglu) {
                struct htp_tensor * g = tens(HTP_TYPE_F32, 1, 1, 4, 4, 4);
                *(float *) (uintptr_t) g->data = 0.0005f; o.src[4] = g;
                for (int i = ND; i < N; i++) wsv[i] = 0.0005f;
            }
#ifdef CONTROL
            *(float *) (uintptr_t) (swiglu ? o.src[4] : t)->data *= 1.1f;  // the check must notice a wrong weight scale
#endif
        }
    } else for (int i = 0; i < N; i++) wsv[i] = 1.0f;
    float * LD[3] = {0}, * LU[3] = {0}; int rtot = 0;
    for (int l = 0; l < n_lora; l++) {
        const int es = f16_lora ? 2 : 4, ty = f16_lora ? HTP_TYPE_F16 : HTP_TYPE_F32;
        struct htp_tensor * d = tens(ty, K, R[l], es, K * es, (size_t) K * R[l] * es), * u = tens(ty, R[l], N, es, R[l] * es, (size_t) R[l] * N * es);
        LD[l] = calloc((size_t) K * R[l], 4); LU[l] = calloc((size_t) R[l] * N, 4);
        for (int t = 0; t < 2; t++) {
            struct htp_tensor * T = t ? u : d; float * Q = t ? LU[l] : LD[l];
            for (size_t i = 0; i < (size_t) T->ne[0] * T->ne[1]; i++) {
                const uint16_t h = f2h(frnd() * 0.1f); Q[i] = h2f(h);
                if (f16_lora) ((uint16_t *) (uintptr_t) T->data)[i] = h; else ((float *) (uintptr_t) T->data)[i] = h2f(h);
            }
        }
        o.src[3 + 2 * l] = d; o.src[4 + 2 * l] = u; memcpy(&o.op_params[1 + l], &S[l], 4);
        rtot += (R[l] + 31) / 32 * 32;
    }
    struct htp_mm_kernel_params * kp = (struct htp_mm_kernel_params *) o.kernel_params;
    const uint32_t ats = htp_mm_get_weight_aligned_tile_size(wtype);
    size_t smc = 0, snc = 0, svt = 0; int sat = 0;
    const bool solved = htp_mm_ex_solve(wtype, K, rtot, N, unit, M, ctx.n_threads, ats, 8u << 20, &smc, &snc, &sat, &svt);  // the host's path too
    size_t imc = 0, inc = 0, ivt = 0;
    if (!solved || (I8 && !htp_mm_ex_i8_solve(K, rtot, N, unit, M, ctx.n_threads, ats, 8u << 20, &imc, &inc, &ivt))) { printf("solve FAILED\n"); return 1; }
    if (I8) { smc = imc; snc = inc; }
    kp->kernel_type = I8 ? HTP_MM_KERNEL_HMX_W8A8_2D : HTP_MM_KERNEL_HMX_2D; kp->n_hmx = 1; kp->pipeline = 1; kp->m_chunk = mc; kp->n_chunk = nc;
    kp->n_prefetch = I8 == 2 ? HTP_MM_W8A8_FLAG_FWHT : 0;
    kp->n_threads = ctx.n_threads; kp->n_act_threads = 1;
    kp->tile_size = htp_mm_get_weight_tile_size(wtype); kp->aligned_tile_size = ats;
    kp->div_n_act_threads = init_fastdiv_values(1); kp->div_ne00_padded = init_fastdiv_values(K);
    struct htp_mm_ex_vtcm_layout L;
    htp_mm_ex_layout_build(&L, wtype, K, rtot, mc, nc, 1, ats);
    if (I8) { struct htp_mm_ex_i8_layout J; htp_mm_ex_i8_layout_build(&J, K, rtot, N, mc, nc, ctx.n_threads, ats); L.total_bytes = J.total_bytes; }
    memset(vtcm, 0x5a, vsize);  // stale bytes, as on the phone
    if (L.total_bytes > vsize) { printf("case too big: %u\n", (unsigned) L.total_bytes); return 1; }
    sim_w = sim_r = 0;
    const int rc = op_matmul_ex(&o);
    if (I8) {  // dit/331
        const size_t out = (size_t) ND * M * (f16_out ? 2 : 4);
        uint8_t * first = malloc(out); memcpy(first, (void *) (uintptr_t) dst->data, out);
        const struct htp_mm_kernel_params was = *kp;
        for (int mc2 = 64; mc2 < M + 64; mc2 += 64) for (int nc2 = unit; nc2 <= N && nc2 <= 3 * unit; nc2 += unit) {
            struct htp_mm_ex_i8_layout J; htp_mm_ex_i8_layout_build(&J, K, rtot, N, mc2, nc2, ctx.n_threads, ats);
            if (J.total_bytes > vsize || (mc2 == mc && nc2 == nc)) continue;
            kp->m_chunk = mc2; kp->n_chunk = nc2;
            memset((void *) (uintptr_t) dst->data, 0, out); memset(vtcm, 0x5a, vsize); sim_w = sim_r = 0;
            if (op_matmul_ex(&o) != HTP_STATUS_OK) { printf("FARF chunks: %d x %d failed\n", mc2, nc2); keep_bad++; }
            if (act == 8) { same_values(first, (uint8_t *) (uintptr_t) dst->data, (size_t) ND * M, f16_out, mc2, nc2); continue; }
            same_bytes("joined", first, (uint8_t *) (uintptr_t) dst->data, out, mc2, nc2);
        }
        *kp = was;
        for (int nc2 = unit; M > 64 && act != 8 && wtype != HTP_TYPE_F8_E4M3 && nc2 <= N && nc2 <= 3 * unit; nc2 += unit) {  // dit/334, two batches of rows
            struct htp_mm_ex_i8_layout J; htp_mm_ex_i8_layout_build(&J, K, rtot, N, 64, nc2, ctx.n_threads, ats);
            if (J.total_bytes > vsize) continue;
            kp->m_chunk = 64; kp->n_chunk = nc2; kp->n_prefetch |= HTP_MM_W8A8_FLAG_ONCE;
            ONCE_HEAPS(f) {
            once_heap(f, K, N);
            memset((void *) (uintptr_t) dst->data, 0, out); memset(vtcm, 0x5a, vsize); sim_w = sim_r = 0; once_dirty();
            if (op_matmul_ex(&o) != HTP_STATUS_OK) { printf("FARF once: %d columns failed\n", nc2); keep_bad++; }
            same_bytes("joined, tiles made once", first, (uint8_t *) (uintptr_t) dst->data, out, 64, nc2); if (f) once_none(); else once_used(K, N);
            }
        }
        *kp = was; memcpy((void *) (uintptr_t) dst->data, first, out); free(first);
        if (rtot == 0 && !swiglu && !WS) chunks_2d(w, x, I8 == 2);
        sim_w = sim_r = 0;
    }
    if (KEEP) {
        const size_t out = (size_t) ND * M * (f16_out ? 2 : 4);
        uint8_t * first = malloc(out), * orig[2];
        memcpy(first, (void *) (uintptr_t) dst->data, out);
        for (int t = 0; t < (swiglu ? 2 : 1); t++) { orig[t] = malloc(keep_bytes(half[t])); memcpy(orig[t], (void *) (uintptr_t) half[t]->data, keep_bytes(half[t])); }
        for (int mode = 1; mode < 3; mode++) {
            memset((void *) (uintptr_t) dst->data, 0, out); memset(vtcm, 0x5a, vsize); sim_w = sim_r = 0;
            o.op_params[HTP_MM_W8A8_KEEP_MODE] = mode;
            for (int t = 0; t < (swiglu ? 2 : 1); t++) o.op_params[HTP_MM_W8A8_KEEP_TAIL + t] = half[t]->nb[1] * half[t]->ne[1] / 128;
#ifdef CONTROL
            if (mode == 2) o.op_params[HTP_MM_W8A8_KEEP_TAIL] += 1;  // the check must notice another column's banks
#endif
            if (op_matmul_ex(&o) != HTP_STATUS_OK) { printf("FARF kept, mode %d: the op failed\n", mode); keep_bad++; }
            const int d = memcmp(first, (void *) (uintptr_t) dst->data, out) != 0;
            if (d || sim_w != sim_r) { printf("kept, act %d: %s %s, %u DMAs pushed, %u popped\n", act, mode == 1 ? "stored" : "fetched", d ? "differs" : "same", sim_w, sim_r); keep_bad++; }
        }
        for (int t = 0; t < (swiglu ? 2 : 1); t++) {
            if (memcmp(orig[t], (void *) (uintptr_t) half[t]->data, keep_bytes(half[t])) == 0) { printf("kept: nothing was stored\n"); keep_bad++; }
            memcpy((void *) (uintptr_t) half[t]->data, orig[t], keep_bytes(half[t]));
        }
        memset(&o.op_params[HTP_MM_W8A8_KEEP_MODE], 0, 12);
        memcpy((void *) (uintptr_t) dst->data, first, out);
        float * cs = memalign(128, (size_t) N * 4); for (int i = 0; i < N; i++) cs[i] = 0.5f + 0.01f * i;
        if (K > 2048) {
            keep_2d(w, x, 32, true, 64, cs);
        } else {
            keep_2d(w, x, 64, true, 64, NULL); keep_2d(w, x, 96, true, 64, cs); keep_2d(w, x, 32, false, 128, cs);
        }
    }
    float e2 = 0, r2 = 0, l2 = 0;
    // the same numbers through the separate ops (ranks of whole tiles only): old[], in the new op's layout
    bool chain = true;
    for (int l = 0; l < n_lora; l++) chain = chain && (heads || R[l] % 32 == 0);
    float * old = calloc((size_t) ND * M, 4), o2 = 0; int n_bits = 0;
    if (chain) {
        memset(vtcm, 0x5a, vsize);
        struct htp_tensor * full = tens(HTP_TYPE_F32, N, M, 4, N * 4, (size_t) N * M * 4);
        float * F = (float *) (uintptr_t) full->data;
        if (heads) {  // dit/122 alone: the same product with the same LoRA as dit/120 makes it, so every bit should agree
            struct htp_ops_context p = o;
            p.op_params[4] = 0; p.op_params[7] = 0; p.src[2] = NULL; if (rownorm) p.src[3 + 2 * n_lora] = NULL; p.src[9] = wst; p.dst = full;
            sim_w = sim_r = 0;
            if (op_matmul_ex(&p) != HTP_STATUS_OK) printf("FARF the product failed\n");
        } else if (I8) plain_int8(w, x, full, I8 == 2); else plain_product(w, x, full);
        for (int i = 0; i < N * M && !(heads && wst); i++) F[i] *= wsv[i % N];  // (the op above took it itself)
        for (int i = 0; i < N * M && act == 2; i++) F[i] *= X_SCALE;  // dit/164: plain heads keep the scale
        for (int l = 0; l < n_lora && !heads; l++) {
            struct htp_tensor * z = tens(HTP_TYPE_F32, R[l], M, 4, R[l] * 4, (size_t) R[l] * M * 4), * lo = tens(HTP_TYPE_F32, N, M, 4, N * 4, (size_t) N * M * 4);
            plain_product(as_f16(LD[l], K, R[l]), x, z);
            for (int i = 0; i < R[l] * M; i++) ((float *) (uintptr_t) z->data)[i] *= S[l];
            plain_product(as_f16(LU[l], R[l], N), z, lo);
            for (int i = 0; i < N * M; i++) F[i] += ((float *) (uintptr_t) lo->data)[i];
        }
        if (b) for (int i = 0; i < N * M; i++) F[i] += ((float *) (uintptr_t) b->data)[i % N];
        if (act == 1) {
            for (int m = 0; m < M; m++) for (int i = 0; i < ND; i++) {
                const float v = F[m * N + i], g = F[m * N + ND + i];
                old[m * ND + i] = 4 * tanhf(g / 4) / (1 + EXPN(g)) * 25 * tanhf(v / 25);
            }
        } else if (swiglu) {
            for (int m = 0; m < M; m++) for (int i = 0; i < ND; i++) {
                const float v = F[m * N + i], g = F[m * N + ND + i];
                old[m * ND + i] = v * g / (1 + EXPN(g)) * X_SCALE;
            }
        } else if (rownorm) {  // Wan's RMS_NORM, MUL and rope, in plain floats
            const float * nw = (const float *) (uintptr_t) norm->data;
            for (int m = 0; m < M; m++) {
                const float * t = (const float *) (uintptr_t) theta->data + m * 2 * HD; float s2 = 0;
                for (int i = 0; i < N; i++) s2 += F[m * N + i] * F[m * N + i];
                const float k = 1.0f / sqrtf(s2 / N + 1e-6f);
                for (int i = 0; i < N; i += 2) {
                    const float a0 = F[m * N + i] * k * nw[i], a1 = F[m * N + i + 1] * k * nw[i + 1], * u = t + i % HD * 2;
                    old[m * N + i] = a0 * u[0] - a1 * u[2]; old[m * N + i + 1] = a0 * u[2] + a1 * u[0];
                }
            }
        } else if (qknorm) {  // the op itself, on [head_dim, heads, tokens]
            struct htp_tensor * q = calloc(1, sizeof(*q)), * e = tens(HTP_TYPE_F32, HD, M, 4, HD * 4, (size_t) N * M * 4);
            struct htp_tensor * nk = norm;
            if (act == 9) {  // dit/292: the graph before it: the channels and the weight put in the neighbours' order, then the op
                float * r = malloc((size_t) N * M * 4); memcpy(r, F, (size_t) N * M * 4);
                nk = tens(HTP_TYPE_F32, HD, 1, 4, HD * 4, HD * 4);
                for (int i = 0; i < N * M; i++) { const int c = i % HD, to = c < 48 ? 2 * c : c < 96 ? 2 * (c - 48) + 1 : c; F[i - c + to] = r[i]; if (i < HD) ((float *) (uintptr_t) nk->data)[to] = ((float *) (uintptr_t) norm->data)[c]; }
                free(r);
            }
            *q = *full; q->ne[0] = HD; q->ne[1] = N / HD; q->ne[2] = M; q->nb[1] = HD * 4; q->nb[2] = N * 4; q->nb[3] = N * M * 4;
            e->ne[2] = N / HD;
            struct htp_ops_context k; memset(&k, 0, sizeof(k)); k.ctx = &ctx; k.op = act == 7 || act == 9 ? HTP_OP_QKNORM_ROPE : HTP_OP_QKNORM_ROPE_HALF; k.n_threads = ctx.n_threads;
            k.src[0] = q; k.src[1] = nk; k.src[2] = theta; k.dst = e; memcpy(&k.op_params[0], &o.op_params[5], 4);
            if (op_qknorm_rope(&k) != HTP_STATUS_OK) printf("FARF qknorm_rope failed\n");
            for (int m = 0; m < M; m++) for (int i = 0; i < N; i++) old[m * N + i] = ((float *) (uintptr_t) e->data)[((size_t) (i / HD) * M + m) * HD + i % HD];
        } else for (int i = 0; i < ND * M; i++) old[i] = gelu ? GELU(F[i]) : F[i];
        if (heads && f16_out) {  // with the cast's own rounding, not the compiler's
            float * v = memalign(128, 256); uint16_t * u = memalign(128, 128);
            for (int i = 0; i < N * M; i += 64) {
                memcpy(v, old + i, 256);
                *(HVX_Vector *) u = hvx_vec_f32_to_f16(((HVX_Vector *) v)[0], ((HVX_Vector *) v)[1]);
                for (int j = 0; j < 64; j++) old[i + j] = h2f(u[j]);
            }
        }
    }
    float big = 0; for (int i = 0; i < K; i++) big = fmaxf(big, fabsf(X[i]));
    if (XMAG != 1.0f) printf("largest of x's first row %.0f\n", big);
    float * Z[3];
    for (int l = 0; l < n_lora; l++) {
        Z[l] = calloc((size_t) M * R[l], 4);
        for (int m = 0; m < M; m++) for (int r = 0; r < R[l]; r++) {
            float z = 0;
            for (int k = 0; k < K; k++) z += LD[l][(size_t) r * K + k] * X[m * K + k];
            Z[l][m * R[l] + r] = z * S[l];
        }
    }
    float dmax = 0;  // the largest difference from the separate ops
    int steps = 0;   // and in fp16 steps
    float * line = calloc(N, 4), * got = calloc(N, 4);
    for (int m = 0; m < M; m++) {
     for (int nd = 0; nd < ND; nd++) {
      float part[2] = {0, 0};
      for (int s = 0; s < P; s++) {
        const int n = s * ND + nd;
        float ref = 0, lo = 0;
        for (int k = 0; k < K; k++) ref += W[(size_t) n * K + k] * X[m * K + k];
        ref = ref * wsv[n] + (b ? ((float *) (uintptr_t) b->data)[n] : 0);
        for (int l = 0; l < n_lora; l++) for (int r = 0; r < R[l]; r++) lo += Z[l][m * R[l] + r] * LU[l][(size_t) n * R[l] + r];
#ifdef CONTROL
        if (b && act) ref -= 0.2f * ((float *) (uintptr_t) b->data)[n];  // dit/252: nor a wrong bias under an output step
        lo *= 0.9;   // the check must notice a wrong LoRA
#endif
        part[s] = ref + lo; l2 += lo * lo;
      }
      const float ref = situ ? 4 * tanhf(part[1] / 4) / (1 + EXPN(part[1])) * 25 * tanhf(part[0] / 25) : swiglu ? part[0] * part[1] / (1 + EXPN(part[1])) : gelu ? GELU(part[0]) : part[0];
#ifdef CONTROL
      line[nd] = ref;  // the check must notice a scale taken off again
#else
      line[nd] = act == 2 || act == 6 ? ref * X_SCALE : ref;
#endif
      if (!heads) {
          got[nd] = ((float *) (uintptr_t) dst->data)[m * ND + nd];
      } else {
          const size_t at = ((size_t) (nd / HD) * M + m) * HD + nd % HD;
          got[nd] = f16_out ? h2f(((uint16_t *) (uintptr_t) dst->data)[at]) : ((float *) (uintptr_t) dst->data)[at];
      }
     }
     float row2 = 0;
     for (int i = 0; rownorm && i < N; i++) row2 += line[i] * line[i];
     if (qknorm) for (int h = 0; h < N / HD; h++) {
        float q[128], s2 = 0; float * y = line + h * HD; const float * t = (const float *) (uintptr_t) theta->data + m * 2 * HD;
        for (int j = 0; j < HD; j++) s2 += y[j] * y[j];
#ifndef CONTROL
        if (rownorm) s2 = row2 * HD / N;  // (the check must notice a norm a head)
#endif
        const float k = 1.0f / sqrtf(s2 / HD + 1e-6f);
        for (int j = 0; j < HD; j++) q[j] = y[j] * k * ((float *) (uintptr_t) norm->data)[rownorm ? h * HD + j : j];
        for (int j = 0; j < HD / 2; j++) {
#ifdef CONTROL
            const bool near = act != 7;  // (8 keeps its pairs) // the check must notice the other pairing
#else
            const bool near = act == 7 || rownorm;
#endif
#ifdef CONTROL
            const bool part = false;
#else
            const bool part = act == 9 && j < 48;  // dit/292
#endif
            const float a0 = part ? q[j] : near || act == 9 ? q[2 * j] : q[j], a1 = part ? q[j + 48] : near || act == 9 ? q[2 * j + 1] : q[j + HD / 2];
            y[2 * j]     = a0 * t[4 * j] - a1 * t[4 * j + 2];
            y[2 * j + 1] = a0 * t[4 * j + 2] + a1 * t[4 * j];
        }
     }
     float w = 1.0f;
     if (XROW) { float q = 0; for (int nd = 0; nd < ND; nd++) q += line[nd] * line[nd]; w = q > 0 ? 1.0f / sqrtf(q) : 0; }
     for (int nd = 0; nd < ND; nd++) { const float d = (got[nd] - line[nd]) * w; e2 += d * d; r2 += line[nd] * line[nd] * w * w;
        const float od = (old[m * ND + nd] - line[nd]) * w; o2 += od * od; n_bits += old[m * ND + nd] != got[nd]; const float g = fabsf(old[m * ND + nd] - got[nd]); dmax = g > dmax ? g : dmax;
        if (f16_out && old[m * ND + nd] != got[nd]) { const uint16_t p = f2h(old[m * ND + nd]), q = f2h(got[nd]); const int d = (p ^ q) & 0x8000 ? (p & 0x7fff) + (q & 0x7fff) : abs((int) p - (int) q); steps = d > steps ? d : steps; } }
    }
    if (sim_past) { printf("FARF %d prefetches past the rotary angles\n", sim_past); keep_bad++; }
    const float rel = sqrtf(e2 / r2);
    const int bad = keep_bad || rc != HTP_STATUS_OK || !(rel < (I8 == 2 ? (swiglu ? 0.085f : 0.06f) : I8 ? (swiglu || (situ && WS) ? 0.015f : 0.012f) : 0.004f))  /* swiglu: two such products multiplied, and no worse than the separate ops below */ || (I8 && !chain) || (chain && !(rel < (I8 ? 1.05f : 1.5f) * sqrtf(o2 / r2 + (I8 ? 1e-4f * l2 / r2 : 0)) + 1e-4f))  /* INT8: 1 % of the LoRA, whose first product is INT8 too (dit/137) */ || (heads && n_bits != 0 && !((rownorm || b) && dmax < 8e-3f * sqrtf(r2 / (ND * M)))  /* dit/252: a bias added in fp16, a norm after the store: one fp16 step of a value 8 times the rms */ && !(WS && !I8) && !((act == 7 || act == 9) && (act == 9 && f16_out ? steps <= 1 : dmax < (f16_out ? 1e-3f : 4e-6f) * sqrtf(r2 / (ND * M)))))  /* dit/161: last bits alone; 292: no value more than one fp16 step off */  /* dit/160: fp8's scale is in the HMX's output, not a product after it: the same error, other roundings */;
    printf("simtest %s%s K %4d N %3d M %2d mc %d nc %d lora %d%s bias %d act %d out %s vtcm %u solve %ux%u: rc %d rel-err %.5f (lora %.2f of it) the separate ops %.5f, %d of %d differ, at most %.1e of the rms, %d other chunks, %d with tiles made once, %d with a short heap %s\n",
           wtype == HTP_TYPE_Q4_0 ? "q4_0" : wtype == HTP_TYPE_Q8_0 ? "q8_0" : wtype == HTP_TYPE_MXFP4 ? "mxfp4" : wtype == HTP_TYPE_F8_E4M3 ? "fp8" : "f16 ", I8 == 2 ? " int8 rotated" : I8 ? " int8" : "", K, N, M, mc, nc, n_lora, f16_lora ? " f16" : "", bias, act, f16_out ? "f16" : "f32", (unsigned) L.total_bytes,
           (unsigned) smc, (unsigned) snc, rc, rel, sqrtf(l2 / r2), chain ? sqrtf(o2 / r2) : -1.0f, n_bits, ND * M, dmax / sqrtf(r2 / (ND * M)), chunks_tried, once_tried, short_tried, bad ? "WRONG" : "ok");
    return bad;
}

// dit/344: dit/115's driver with its input width cut in slices, beside the same product uncut: the same integers, summed in another order, so the values are
// held to 1e-5 of the rms. Every choice of rows and columns that fits; a bias for all rows, one a row, or none; rows of x and dst with room between them
static int slices_2d(int wtype, int K, int N, int M, int slices, int bias, bool fwht) {
    const int mx = wtype == HTP_TYPE_MXFP4 || wtype == HTP_TYPE_Q4_0, f8 = wtype == HTP_TYPE_F8_E4M3, nb = f8 ? 32 : wtype == HTP_TYPE_MXFP4 ? 17 : mx ? 18 : 34, tb = nb * 32;
    const int SX = K + 32, SD = N + 32;
    struct htp_tensor * w = tens(wtype, K, N, nb, K / 32 * nb, (size_t) K * N / 32 * nb);
    uint8_t * const W8 = (uint8_t *) (uintptr_t) w->data;
    for (int t = 0; t < N / 32 * (K / 32); t++) {
        uint8_t * tile = W8 + (size_t) t * tb; const int codes = mx ? 512 : 1024;
        for (int i = 0; i < codes; i++) { seed = seed * 1664525u + 1013904223u; uint8_t q = (uint8_t) (seed >> 16); if (f8) q = (q & 0x80) | (0x20 + (q & 0x3f)); tile[i] = !mx && q == 128 ? 0 : q; }
        for (int r = 0; r < 32 && !f8; r++) if (wtype == HTP_TYPE_MXFP4) tile[512 + r] = 117 + r % 4; else ((uint16_t *) (tile + codes))[r] = f2h((mx ? 0.01f : 0.0006f) * (1 + r % 5));
    }
    float * x = memalign(128, (size_t) SX * M * 4), * b = memalign(128, (size_t) SD * M * 4), * d[2] = { memalign(128, (size_t) SD * M * 4), memalign(128, (size_t) SD * M * 4) };
    for (int i = 0; i < SX * M; i++) x[i] = frnd() * (1 + i % 3) * (1 + i / (K / 2) % 2);
    for (int i = 0; i < SD * M; i++) b[i] = frnd() * 3.0f;
    const uint32_t ats = htp_mm_get_weight_aligned_tile_size(wtype); int bad = 0, tried = 0; double rms = 0, top = 0; bool first = true; unsigned differ = 0;
    for (int cut = 1; cut <= slices; cut += slices - 1) for (int mc = 64; mc < M + 64; mc += 64) for (int nc = 32; nc <= N; nc += 32) for (int pipe = 0; pipe < 2; pipe++) {
        if (cut == 1 && !first) continue;
        struct htp_mm_w8a8_layout L; htp_mm_w8a8_layout_build(&L, K / cut, mc, nc, N, ats, pipe, ctx.n_threads);
        if (L.total > ctx.vtcm_size) continue;
        struct htp_mm_kernel_params kp; memset(&kp, 0, sizeof(kp));
        kp.m_chunk = mc; kp.n_chunk = nc; kp.pipeline = pipe; kp.n_threads = ctx.n_threads; kp.n_prefetch = (fwht ? HTP_MM_W8A8_FLAG_FWHT : 0) | (cut > 1 ? cut << HTP_MM_W8A8_SLICE_SHIFT : 0);
        float * g = d[cut > 1];
        for (int i = 0; i < SD * M; i++) g[i] = 77.0f;
        memset(ctx.vtcm_base, 0x5a, ctx.vtcm_size); sim_w = sim_r = 0;
#ifdef CONTROL
        if (cut > 1 && !tried) W8[(size_t) (K / 32 / cut) * tb + 5] ^= 0x44;  // the check must notice one pair of weights of the second slice
#endif
        const int rc = hmx_w8a8_mm_2d_f32(&ctx, g, bias ? b : NULL, bias == 2 ? SD : 0, x, W8, M, K, N, SX, w->nb[1], wtype, SD, N, &kp, 0.5f, NULL, 0, 0, NULL, 0, 0);
        if (rc != 0 || sim_w != sim_r) { printf("FARF slices: rc %d, %u DMAs pushed, %u popped\n", rc, sim_w, sim_r); bad = 1; }
        for (int m = 0; m < M; m++) for (int c = N; c < SD; c++) if (g[m * SD + c] != 77.0f) { printf("FARF slices: written past row %d\n", m); bad = 1; c = SD; m = M; }
        if (cut == 1) { first = false; for (int m = 0; m < M; m++) for (int c = 0; c < N; c++) rms += (double) g[m * SD + c] * g[m * SD + c] / (M * N); rms = sqrt(rms); continue; }
        tried++;
        for (int m = 0; m < M; m++) for (int c = 0; c < N; c++) { const double e = fabs((double) d[0][m * SD + c] - g[m * SD + c]) / rms; differ += e != 0; if (!(e <= top)) top = e; }
    }
    bad |= first || tried < 2 || !(rms > 1e-3) || !(top <= 1e-5);
    printf("simtest %s plain int8%s K %d N %d M %d in %d slices, bias %d: %d choices, rms %.4f, %u values differ, at most %.1e of the rms: %s\n", f8 ? "fp8" : wtype == HTP_TYPE_MXFP4 ? "mxfp4" : mx ? "q4_0" : "q8_0",
           fwht ? " rotated" : "", K, N, M, slices, bias, tried, rms, differ, top, bad ? "WRONG" : "ok");
    return bad;
}

#ifndef CASE
#error "-DCASE=1..N: one case a process, so run.sh runs them side by side"
#endif
int main(void) {
    SIM_ACQUIRE_HVX;
    uint32_t ssr;
    __asm__ volatile("%0 = ssr" : "=r"(ssr));
    ssr |= (1u << 26);
    __asm__ volatile("ssr = %0; isync" : : "r"(ssr));
    const uint32_t vb = __rdcfg(__vtcm_base) << 16;
    for (uint32_t off = 0; off < (8u << 20); off += (1u << 20)) add_translation((void *) (vb + off), (void *) (vb + off), 0);
    ctx.n_threads = 3; ctx.n_threads_div = init_fastdiv_values(3); ctx.vtcm_base = (uint8_t *) vb; ctx.vtcm_size = 1u << 20; ctx.mdev.count = 1;
    uint8_t * v = ctx.vtcm_base; const size_t vs = ctx.vtcm_size;
    const int r1[3] = {128}, r2[3] = {64, 20}, r3[3] = {16, 48, 33}, r4[3] = {64, 32}; const float s1[3] = {1.0f}, s2[3] = {0.7f, -0.35f}, s3[3] = {1.0f, 0.5f, 2.0f};
    int bad = 0;
    if (CASE == 1) bad += run(v, vs, HTP_TYPE_Q4_0, 256, 192, 70, 64, 64, 0, r1, s1, true, false, 0, false);
    if (CASE == 2) bad += run(v, vs, HTP_TYPE_Q4_0, 256, 192, 70, 64, 64, 1, r1, s1, false, false, 0, false);
    if (CASE == 3) bad += run(v, vs, HTP_TYPE_Q4_0, 256, 160, 37, 32, 64, 2, r2, s2, true, false, 0, false);
    if (CASE == 4) bad += run(v, vs, HTP_TYPE_Q4_0, 1152, 64, 34, 32, 32, 1, r1, s1, false, true, 0, false);
    if (CASE == 5) bad += run(v, vs, HTP_TYPE_F16, 256, 96, 64, 64, 32, 3, r3, s3, true, true, 0, false);
    if (CASE == 6) bad += run(v, vs, HTP_TYPE_Q4_0, 256, 256, 70, 64, 64, 1, r1, s1, false, false, 1, false);
    if (CASE == 7) bad += run(v, vs, HTP_TYPE_Q4_0, 256, 320, 37, 32, 128, 0, r1, s1, false, false, 1, false);
    if (CASE == 8) bad += run(v, vs, HTP_TYPE_F16, 256, 192, 64, 64, 64, 2, r2, s2, false, true, 1, false);
    if (CASE == 9) bad += run(v, vs, HTP_TYPE_Q4_0, 256, 384, 70, 64, 128, 1, r1, s1, false, false, 3, false);
    if (CASE == 10) bad += run(v, vs, HTP_TYPE_Q4_0, 256, 384, 37, 32, 256, 1, r1, s1, false, false, 3, true);
    if (CASE == 11) bad += run(v, vs, HTP_TYPE_Q4_0, 256, 256, 45, 32, 128, 0, r1, s1, false, false, 2, true);
    if (CASE == 12) bad += run(v, vs, HTP_TYPE_MXFP4, 256, 160, 70, 64, 64, 1, r1, s1, false, false, 0, false);
    if (CASE == 13) { X_SCALE = 1.0f / 128; bad += run(v, vs, HTP_TYPE_Q4_0, 256, 192, 70, 64, 64, 1, r1, s2, true, false, 0, false); }
    if (CASE == 14) { F8_LO = 0x18; bad += run(v, vs, HTP_TYPE_F8_E4M3, 256, 160, 70, 64, 64, 1, r1, s1, true, false, 0, false); }
    if (CASE == 15) { WS = 1; bad += run(v, vs, HTP_TYPE_F8_E4M3, 256, 192, 70, 64, 64, 2, r2, s2, false, true, 0, false); }
    if (CASE == 16) { WS = 2; X_SCALE = 1.0f / 128; bad += run(v, vs, HTP_TYPE_F8_E4M3, 1152, 128, 34, 32, 32, 1, r1, s1, true, false, 0, false); }
    if (CASE == 17) bad += run(v, vs, HTP_TYPE_Q4_0, 256, 192, 70, 64, 64, 1, r1, s1, false, false, 4, false);
    if (CASE == 18) { EXACT = 1; bad += run(v, vs, HTP_TYPE_Q4_0, 256, 192, 70, 64, 64, 1, r1, s1, false, false, 5, false); }
    // dit/136
    if (CASE == 19) { I8 = 1; bad += run(v, vs, HTP_TYPE_Q4_0, 256, 192, 70, 64, 64, 0, r1, s1, true, false, 0, false); }
    if (CASE == 20) { I8 = 1; bad += run(v, vs, HTP_TYPE_Q4_0, 256, 160, 70, 64, 64, 2, r4, s2, true, false, 0, false); }
    if (CASE == 21) { I8 = 1; bad += run(v, vs, HTP_TYPE_Q4_0, 256, 256, 70, 128, 64, 1, r1, s1, false, true, 1, false); }
    if (CASE == 22) { I8 = 1; bad += run(v, vs, HTP_TYPE_Q4_0, 256, 384, 37, 64, 128, 1, r1, s1, false, false, 2, true); }
    if (CASE == 23) { I8 = 1; bad += run(v, vs, HTP_TYPE_Q4_0, 256, 384, 70, 64, 128, 1, r1, s1, false, false, 3, false); }
    if (CASE == 24) { I8 = 1; EXACT = 1; bad += run(v, vs, HTP_TYPE_Q4_0, 256, 192, 70, 64, 64, 1, r1, s1, false, false, 5, false); }
    if (CASE == 25) { I8 = 1; bad += run(v, vs, HTP_TYPE_Q4_0, 2304, 64, 34, 64, 32, 1, r1, s1, false, false, 0, false); }
    if (CASE == 26) { I8 = 1; X_SCALE = 1.0f / 128; WS = 1; bad += run(v, vs, HTP_TYPE_Q4_0, 256, 192, 70, 64, 64, 2, r4, s2, false, true, 0, false); }
    if (CASE == 27) { I8 = 2; bad += run(v, vs, HTP_TYPE_Q4_0, 256, 192, 70, 64, 64, 1, r1, s1, false, false, 0, false); }
    if (CASE == 28) { I8 = 2; WS = 2; bad += run(v, vs, HTP_TYPE_F8_E4M3, 256, 192, 70, 64, 64, 2, r4, s2, false, true, 0, false); }
    if (CASE == 29) { I8 = 1; X_SCALE = 1.0f / 128; WS = 1; bad += run(v, vs, HTP_TYPE_Q4_0, 256, 192, 70, 64, 64, 0, r1, s1, false, false, 0, false); }  // 26 is nearly all LoRA
    if (CASE == 30) { I8 = 1; bad += run(v, vs, HTP_TYPE_Q4_0, 256, 256, 37, 64, 128, 2, r2, s2, false, false, 2, true); }  // a rank of 20
    // dit/139
    if (CASE == 31) { I8 = 1; bad += run(v, vs, HTP_TYPE_MXFP4, 256, 192, 70, 64, 64, 1, r1, s1, true, false, 0, false); }
    if (CASE == 32) { I8 = 2; bad += run(v, vs, HTP_TYPE_MXFP4, 256, 384, 70, 64, 128, 0, r1, s1, false, false, 2, true); }
    // dit/154
    if (CASE == 33) bad += run(v, vs, HTP_TYPE_MXFP4, 256, 256, 70, 64, 64, 0, r1, s1, false, false, 6, false);
    if (CASE == 34) bad += run(v, vs, HTP_TYPE_Q4_0, 256, 320, 37, 32, 128, 0, r1, s1, false, false, 6, false);
    if (CASE == 35) { I8 = 1; bad += run(v, vs, HTP_TYPE_MXFP4, 256, 256, 70, 64, 64, 0, r1, s1, false, false, 6, false); }
    if (CASE == 36) { I8 = 2; bad += run(v, vs, HTP_TYPE_Q4_0, 256, 384, 70, 64, 128, 0, r1, s1, false, false, 6, false); }
    // dit/140
    if (CASE == 37) { I8 = 1; XROW = 1; bad += run(v, vs, HTP_TYPE_Q4_0, 256, 192, 70, 64, 64, 0, r1, s1, false, false, 0, false); }
    if (CASE == 38) { I8 = 1; bad += run(v, vs, HTP_TYPE_Q4_0, 4160, 64, 10, 64, 32, 0, r1, s1, false, false, 0, false); }
    // dit/160: fp8 weights with their scale under the output steps
    if (CASE == 39) { WS = 1; bad += run(v, vs, HTP_TYPE_F8_E4M3, 256, 256, 70, 64, 128, 2, r2, s2, false, false, 2, true); }
    if (CASE == 40) { WS = 1; bad += run(v, vs, HTP_TYPE_F8_E4M3, 256, 384, 37, 32, 128, 0, r1, s1, false, false, 3, false); }
    if (CASE == 41) { WS = 1; bad += run(v, vs, HTP_TYPE_F8_E4M3, 256, 320, 70, 64, 128, 0, r1, s1, false, false, 6, false); }
    if (CASE == 42) { I8 = 1; WS = 1; bad += run(v, vs, HTP_TYPE_F8_E4M3, 256, 320, 70, 64, 128, 0, r1, s1, false, false, 6, false); }
    if (CASE == 43) { I8 = 2; WS = 1; bad += run(v, vs, HTP_TYPE_F8_E4M3, 256, 256, 70, 64, 128, 0, r1, s1, false, false, 2, true); }
    // dit/161: the rope on neighbours
    if (CASE == 44) bad += run(v, vs, HTP_TYPE_Q4_0, 256, 384, 70, 64, 128, 1, r1, s1, false, false, 7, false);
    if (CASE == 45) { WS = 1; bad += run(v, vs, HTP_TYPE_F8_E4M3, 256, 256, 37, 32, 128, 0, r1, s1, false, false, 7, true); }
    if (CASE == 46) { I8 = 1; WS = 1; bad += run(v, vs, HTP_TYPE_F8_E4M3, 256, 256, 70, 64, 128, 0, r1, s1, false, false, 7, false); }
    // dit/164: V / 128
    if (CASE == 47) { X_SCALE = 1.0f / 128; bad += run(v, vs, HTP_TYPE_Q4_0, 256, 256, 70, 64, 128, 1, r1, s1, false, false, 2, true); }
    if (CASE == 48) { X_SCALE = 1.0f / 128; WS = 1; bad += run(v, vs, HTP_TYPE_F8_E4M3, 256, 256, 37, 32, 128, 1, r1, s1, false, false, 2, true); }
    if (CASE == 49) { I8 = 1; X_SCALE = 1.0f / 128; WS = 1; bad += run(v, vs, HTP_TYPE_F8_E4M3, 256, 256, 70, 64, 128, 0, r1, s1, false, false, 2, true); }
    // dit/166: kept INT8 tiles, bit for bit what is made anew: chunks of one and more column tiles, two K groups, two batches of rows
    if (CASE == 50) { KEEP = 1; I8 = 2; WS = 1; bad += run(v, vs, HTP_TYPE_F8_E4M3, 256, 320, 70, 64, 64, 0, r1, s1, false, false, 6, false); }
    if (CASE == 51) { KEEP = 1; I8 = 1; WS = 1; bad += run(v, vs, HTP_TYPE_F8_E4M3, 256, 384, 70, 64, 128, 0, r1, s1, false, false, 7, false); }
    if (CASE == 52) { KEEP = 1; I8 = 2; WS = 2; bad += run(v, vs, HTP_TYPE_F8_E4M3, 2304, 160, 34, 64, 32, 1, r4, s1, false, false, 0, false); }
    if (CASE == 53) { KEEP = 1; I8 = 1; WS = 1; bad += run(v, vs, HTP_TYPE_F8_E4M3, 256, 480, 70, 64, 192, 0, r1, s1, true, false, 0, false); }
    // dit/173: a SCALE by a power of two fused into SWIGLU
    if (CASE == 54) { X_SCALE = 1.0f / 128; WS = 1; bad += run(v, vs, HTP_TYPE_F8_E4M3, 256, 320, 70, 64, 128, 0, r1, s1, false, false, 6, false); }
    if (CASE == 55) { X_SCALE = 1.0f / 128; KEEP = 1; I8 = 1; WS = 1; bad += run(v, vs, HTP_TYPE_F8_E4M3, 256, 320, 70, 64, 128, 0, r1, s1, false, false, 6, false); }
    // WS0: 256 x the scale is an exact fp16, as in the files read (a BF16 weight's largest value / 448). An inexact one is a gain off by up to
    // 5e-4, which SITU, a product of two such outputs, doubles (0.0011: 7e-4 to 1e-3 against 4e-4).
    if (CASE >= 56 && CASE <= 64) WS0 = 0.001953125f;
    // dit/176: a community MOSS-Image file, fp8 weights with one scale: SITU and the split-half heads under it, up to three LoRAs
    if (CASE == 56) { WS = 1; bad += run(v, vs, HTP_TYPE_F8_E4M3, 256, 256, 70, 64, 128, 0, r1, s1, false, false, 1, false); }
    if (CASE == 57) { WS = 1; bad += run(v, vs, HTP_TYPE_F8_E4M3, 256, 256, 70, 64, 64, 2, r4, s2, false, true, 1, false); }
    if (CASE == 58) { WS = 1; bad += run(v, vs, HTP_TYPE_F8_E4M3, 256, 384, 70, 64, 128, 2, r4, s2, false, true, 3, true); }
    if (CASE == 59) { I8 = 1; WS = 1; bad += run(v, vs, HTP_TYPE_F8_E4M3, 256, 256, 70, 64, 64, 2, r4, s2, false, true, 1, false); }
    if (CASE == 60) { WS = 1; bad += run(v, vs, HTP_TYPE_F8_E4M3, 256, 256, 70, 64, 64, 3, r3, s3, false, true, 1, false); }  // the scale is source 9
    if (CASE == 61) { KEEP = 1; I8 = 2; WS = 1; bad += run(v, vs, HTP_TYPE_F8_E4M3, 256, 384, 70, 64, 128, 0, r1, s1, false, false, 1, false); }
    if (CASE == 62) { KEEP = 1; I8 = 1; WS = 1; bad += run(v, vs, HTP_TYPE_F8_E4M3, 256, 256, 70, 64, 64, 1, r1, s1, false, true, 1, false); }
    if (CASE == 63) { I8 = 1; WS = 1; bad += run(v, vs, HTP_TYPE_F8_E4M3, 256, 384, 70, 64, 128, 2, r4, s2, false, true, 3, false); }
    if (CASE == 64) { KEEP = 1; I8 = 2; WS = 1; bad += run(v, vs, HTP_TYPE_F8_E4M3, 256, 384, 70, 64, 128, 0, r1, s1, false, false, 3, false); }
    // Q4_0 in INT8 at the two shapes of FLUX.3's and Fibo's blocks not above: V / 128 (dit/286), q and k on neighbours
    if (CASE == 65) { I8 = 1; X_SCALE = 1.0f / 128; bad += run(v, vs, HTP_TYPE_Q4_0, 256, 256, 70, 64, 128, 0, r1, s1, false, false, 2, true); }
    if (CASE == 66) { I8 = 1; bad += run(v, vs, HTP_TYPE_Q4_0, 256, 384, 70, 64, 128, 0, r1, s1, false, false, 7, true); }
    if (CASE == 67) { I8 = 1; bad += run(v, vs, HTP_TYPE_Q4_0, 256, 384, 70, 64, 128, 0, r1, s1, false, false, 6, false); }
    // dit/277: 14 rows after the first 64, so one thread has a whole block and then a short one
    if (CASE == 68) bad += run(v, vs, HTP_TYPE_Q4_0, 256, 384, 78, 64, 128, 1, r1, s1, false, false, 3, false);
    // dit/252: a bias under GELU and the heads, and the norm over the whole row
    if (CASE == 69) { EXACT = 1; bad += run(v, vs, HTP_TYPE_Q4_0, 256, 192, 70, 64, 64, 1, r1, s1, true, false, 5, false); }
    if (CASE == 70) { I8 = 1; bad += run(v, vs, HTP_TYPE_Q4_0, 256, 192, 70, 64, 64, 0, r1, s1, true, false, 4, false); }
    if (CASE == 71) bad += run(v, vs, HTP_TYPE_Q4_0, 256, 256, 45, 32, 128, 1, r1, s1, true, false, 2, true);
    if (CASE == 72) { I8 = 1; bad += run(v, vs, HTP_TYPE_Q4_0, 256, 384, 70, 64, 128, 0, r1, s1, true, false, 2, true); }
    if (CASE == 73) bad += run(v, vs, HTP_TYPE_Q4_0, 256, 384, 70, 64, 128, 0, r1, s1, true, false, 8, false);
    if (CASE == 74) bad += run(v, vs, HTP_TYPE_Q4_0, 256, 384, 37, 32, 256, 1, r1, s1, true, false, 8, true);
    if (CASE == 75) { I8 = 1; bad += run(v, vs, HTP_TYPE_Q4_0, 256, 384, 70, 64, 128, 0, r1, s1, true, false, 8, false); }
    if (CASE == 76) { I8 = 1; bad += run(v, vs, HTP_TYPE_Q4_0, 256, 384, 70, 64, 128, 2, r4, s2, true, true, 8, true); }
    if (CASE == 77) { NO_ROPE = 1; bad += run(v, vs, HTP_TYPE_Q4_0, 256, 384, 39, 32, 128, 0, r1, s1, false, false, 8, false); }
    if (CASE == 78) { NO_ROPE = 1; bad += run(v, vs, HTP_TYPE_F16, 256, 256, 70, 64, 128, 0, r1, s1, true, false, 8, true); }
    // dit/254: a norm a head, no rope (Anima's cross-attention)
    if (CASE == 79) { NO_ROPE = 1; bad += run(v, vs, HTP_TYPE_Q4_0, 256, 384, 70, 64, 128, 1, r1, s1, false, false, 7, false); }
    if (CASE == 80) { NO_ROPE = 1; I8 = 1; bad += run(v, vs, HTP_TYPE_Q4_0, 256, 256, 37, 64, 128, 0, r1, s1, false, false, 7, true); }
    // the prefetch of case 68, in the row norm
    if (CASE == 81) bad += run(v, vs, HTP_TYPE_Q4_0, 256, 384, 78, 64, 128, 0, r1, s1, true, false, 8, false);
    // dit/292: MiniMax H3: the rope on the halves of 96 of 128 channels, and SWIGLU's products held / 128, alone and with a SCALE after it
    if (CASE == 82) bad += run(v, vs, HTP_TYPE_Q4_0, 256, 384, 70, 64, 128, 1, r1, s1, false, false, 9, false);
    if (CASE == 83) bad += run(v, vs, HTP_TYPE_Q4_0, 256, 256, 37, 32, 128, 0, r1, s1, false, false, 9, true);
    if (CASE == 84) { I8 = 1; bad += run(v, vs, HTP_TYPE_Q4_0, 256, 384, 70, 64, 128, 0, r1, s1, false, false, 9, true); }
    if (CASE == 85) { IN_SCALE = 1.0f / 128; bad += run(v, vs, HTP_TYPE_Q4_0, 256, 320, 70, 64, 128, 0, r1, s1, false, false, 6, false); }
    if (CASE == 86) { IN_SCALE = X_SCALE = 1.0f / 128; I8 = 1; bad += run(v, vs, HTP_TYPE_Q4_0, 256, 384, 70, 64, 128, 0, r1, s1, false, false, 6, false); }
    // MiniMax H3 Image in INT8: products to about 2e5, which only fit fp16 / 128, and more than one K group (its fc1 is 5376 wide)
#ifdef CONTROL
#define GUARD 1.0f  // the check must notice products that did not fit
#else
#define GUARD (1.0f / 128)
#endif
    if (CASE == 87) { IN_SCALE = GUARD; XMAG = 20000.0f; I8 = 1; bad += run(v, vs, HTP_TYPE_Q4_0, 256, 384, 70, 64, 128, 0, r1, s1, false, false, 6, false); }
    if (CASE == 88) { X_SCALE = 1.0f / 128; XMAG = 20000.0f; I8 = 1; bad += run(v, vs, HTP_TYPE_Q4_0, 256, 256, 70, 64, 128, 0, r1, s1, false, false, 2, true); }
    if (CASE == 89) { IN_SCALE = 1.0f / 128; I8 = 1; bad += run(v, vs, HTP_TYPE_Q4_0, 2304, 128, 34, 64, 64, 0, r1, s1, false, false, 6, false); }
    // dit/336: a Q8_0 weight's INT8 tiles kept in its own place: heads, a LoRA on more than one K group, SWIGLU's halves, the plain op with its bias
    if (CASE == 90) { KEEP = 1; I8 = 2; bad += run(v, vs, HTP_TYPE_Q8_0, 256, 384, 70, 64, 128, 0, r1, s1, false, false, 3, false); }
    if (CASE == 91) { KEEP = 1; I8 = 2; bad += run(v, vs, HTP_TYPE_Q8_0, 2304, 160, 34, 64, 32, 1, r4, s1, false, false, 0, false); }
    if (CASE == 92) { KEEP = 1; I8 = 2; bad += run(v, vs, HTP_TYPE_Q8_0, 256, 320, 70, 64, 64, 0, r1, s1, false, false, 6, false); }
    if (CASE == 93) { KEEP = 1; I8 = 2; bad += run(v, vs, HTP_TYPE_Q8_0, 256, 480, 70, 64, 192, 0, r1, s1, true, false, 0, false); }
    // not rotated: these random weights are the rotation's worst case, and with GELU the separate ops are off by 0.064 too, over the bound
    if (CASE == 94) { KEEP = 1; I8 = 1; bad += run(v, vs, HTP_TYPE_Q8_0, 256, 384, 70, 64, 128, 0, r1, s1, false, false, 1, false); }
    // dit/344
    if (CASE == 95) bad += slices_2d(HTP_TYPE_MXFP4, 4096, 64, 150, 2, 0, false);
    if (CASE == 96) bad += slices_2d(HTP_TYPE_Q8_0, 4096, 64, 70, 2, 1, true);
    if (CASE == 97) bad += slices_2d(HTP_TYPE_Q4_0, 8192, 64, 70, 4, 2, false);
    if (CASE == 98) bad += slices_2d(HTP_TYPE_F8_E4M3, 4096, 64, 70, 2, 2, true);
    // dit/348: Krea 2's q, k and v (its 4-bit weights, the rope on neighbours), without a LoRA and with one
    if (CASE == 99) { I8 = 2; bad += run(v, vs, HTP_TYPE_MXFP4, 256, 384, 70, 64, 128, 0, r1, s1, false, false, 7, false); }
    if (CASE == 100) { I8 = 1; bad += run(v, vs, HTP_TYPE_MXFP4, 256, 384, 70, 64, 128, 1, r1, s1, false, true, 7, true); }
    if (CASE == 101) bad += run(v, vs, HTP_TYPE_MXFP4, 256, 384, 70, 64, 128, 1, r1, s1, false, false, 7, true);
    if (CASE == 102) { I8 = 1; bad += run(v, vs, HTP_TYPE_MXFP4, 256, 384, 70, 64, 128, 1, r1, s1, false, true, 2, true); }
    printf("simtest: %s\n", bad ? "FAIL" : "PASS");
    return bad;
}
