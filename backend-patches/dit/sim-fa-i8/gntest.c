// dit/182 on the Hexagon simulator: the 16-bit group norm's sums and its scale, shift and SiLU against an f32 reference.
// CONTROL sums as the code did before: below v79 the check must notice. Cases 4 and 5: dit/184, the f32 path's chunks.
#include <stdio.h>
#include <stdlib.h>
#include <hexagon_standalone.h>
#include "htp-ctx.h"
#define work_queue_run(...) ((void) 0)
#include "groupnorm-ops.c"

// dma-queue.c is not in this test, and nothing here moves data (dit/214: every arch names the wide copy)
bool dma_queue_push_wide(dma_queue * q, dma_ptr d, size_t ds, size_t ss, size_t rs, size_t n) { (void) q; (void) d; (void) ds; (void) ss; (void) rs; (void) n; return false; }

void HAP_debug_v2(int level, const char * file, int line, const char * format, ...) { printf("FARF %s:%d %s\n", file, line, format); }
void HAP_debug_runtime(int level, const char * file, int line, const char * format, ...) { printf("FARF %s:%d %s\n", file, line, format); }

static uint32_t seed = 11;
static float frnd(void) { seed = seed * 1664525u + 1013904223u; return (float) ((seed >> 8) & 0xffff) / 32768.0f - 1.0f; }

#ifdef CONTROL
static __attribute__((noinline)) void old_sums(struct group_norm_accum * acc, const __fp16 * x, int n) {
    HVX_Vector s0 = Q6_V_vzero(), s1 = Q6_V_vzero(), q0 = Q6_V_vzero(), q1 = Q6_V_vzero();
    for (int i = 0; i + 64 <= n; i += 64) {
        const HVX_VectorPair p = hvx_vec_f16_to_f32(hvx_vmemu(x + i));
        s0 = hvx_vec_add_f32_f32(s0, Q6_V_lo_W(p));
        s1 = hvx_vec_add_f32_f32(s1, Q6_V_hi_W(p));
        q0 = hvx_vec_add_f32_f32(q0, hvx_vec_mul_f32_f32(Q6_V_lo_W(p), Q6_V_lo_W(p)));
        q1 = hvx_vec_add_f32_f32(q1, hvx_vec_mul_f32_f32(Q6_V_hi_W(p), Q6_V_hi_W(p)));
    }
    acc->sum[0] = s0; acc->sum[1] = s1; acc->square[0] = q0; acc->square[1] = q1;
}
#endif

static int run(int n, float amp, float shift) {
    __fp16 * x = memalign(128, n * 2 + 256), * y = memalign(128, n * 2 + 256);
    double   s = 0, q = 0;
    for (int i = 0; i < n; i++) { x[i] = (__fp16) (amp * (frnd() + frnd() + frnd()) + shift); s += (float) x[i]; q += (double) (float) x[i] * (float) x[i]; }
    const float m = s / n, v = q / n;
    struct group_norm_accum acc;
    group_norm_accum_init(&acc);
#ifdef CONTROL
    old_sums(&acc, x, n);
#else
    group_norm_accumulate_f16(&acc, x, n);
#endif
    float gm = 0, gv = 0;
    group_norm_accum_finish(&acc, n, &gm, &gv);
    const float is = 1.0f / sqrtf(v - m * m + 1e-6f), gs = 1.0f / sqrtf(gv - gm * gm + 1e-6f);
    float w[1] = { 1.3f }, b[1] = { -0.2f };
    struct group_norm_state st;
    memset(&st, 0, sizeof(st));
    st.weight = w; st.bias = b; st.spatial = n; st.channels = 1; st.element_size = 2; st.flags = HTP_GROUP_NORM_AFFINE | HTP_GROUP_NORM_SILU;
    group_norm_transform_f16(&st, 0, 0, x, y, n, hvx_vec_splat_f32(gm), hvx_vec_splat_f32(gs));
    float e = 0, r = 0;
    for (int i = 0; i < n; i++) {
        const float z = ((float) x[i] - m) * is * 1.3f - 0.2f, want = z / (1.0f + expf(-z)), d = (float) y[i] - want;
        e += d * d; r += want * want;
    }
    const float rel = sqrtf(e / r);
    const int   bad = !(rel < 0.01f) || !(fabsf(gm - m) < 0.001f * sqrtf(v)) || !(fabsf(gv - v) < 0.001f * v);
    printf("simtest gn-f16 n %d amp %.1f shift %.1f: mean %.4f want %.4f, square %.4f want %.4f, out rel-err %.4f %s\n", n, amp, shift, gm, m, gv, v, rel, bad ? "WRONG" : "ok");
    return bad;
}

// dit/184: a group of 12 channels of 112 x 144 in chunks of a slot, as the worker cuts it: 348,160 bytes is 4 MB of VTCM over 6 threads.
// Every value must be written and right. CONTROL cuts whole rows, as before: the last 16 values of a chunk stay unwritten.
static int run32(uint32_t slot_bytes, uint32_t width, uint32_t height) {
#ifdef CONTROL
    const uint32_t chunk = ((slot_bytes / sizeof(float)) / width) * width;
#else
    const uint32_t chunk = GROUP_NORM_CHUNK_F32(slot_bytes);
#endif
    const uint32_t sp = width * height, n = sp * 12;
    float * in = memalign(128, slot_bytes + 256), * out = memalign(128, slot_bytes + 256), * x = memalign(128, n * 4 + 256);
    float   w[12], b[12];
    double  s = 0, q = 0;
    for (int c = 0; c < 12; c++) { w[c] = 1.0f + 0.1f * c; b[c] = 0.05f * c - 0.2f; }
    for (uint32_t i = 0; i < n; i++) { x[i] = frnd() + 0.3f; s += x[i]; q += (double) x[i] * x[i]; }
    struct group_norm_accum acc;
    group_norm_accum_init(&acc);
    for (uint32_t at = 0; at < n; at += chunk) {
        const uint32_t k = hex_smin(chunk, n - at);
        memcpy(in, x + at, k * 4);
        group_norm_accumulate_f32(&acc, in, k);
    }
    float gm = 0, gv = 0;
    group_norm_accum_finish(&acc, n, &gm, &gv);
    const float m = s / n, v = q / n, is = 1.0f / sqrtf(v - m * m + 1e-6f), gs = 1.0f / sqrtf(gv - gm * gm + 1e-6f);
    struct group_norm_state st;
    memset(&st, 0, sizeof(st));
    st.weight = w; st.bias = b; st.spatial = sp; st.width = width; st.channels = 12; st.element_size = 4; st.flags = HTP_GROUP_NORM_AFFINE | HTP_GROUP_NORM_SILU;
    uint32_t wrong = 0, first = 0;
    for (uint32_t at = 0; at < n; at += chunk) {
        const uint32_t k = hex_smin(chunk, n - at);
        memcpy(in, x + at, k * 4);
        for (uint32_t i = 0; i < k; i++) { out[i] = 1e6f; }
        group_norm_transform_f32(&st, 0, at, in, out, k, hvx_vec_splat_f32(gm), hvx_vec_splat_f32(gs));
        for (uint32_t i = 0; i < k; i++) {
            const uint32_t c = (at + i) / sp;
            const float    z = (x[at + i] - m) * is * w[c] + b[c], want = z / (1.0f + expf(-z));
            if (!(fabsf(out[i] - want) < 0.03f)) { first = wrong ? first : at + i; wrong++; }
        }
    }
    printf("simtest gn-f32 slot %u, %u x %u, chunk %u: %u values wrong, the first %u %s\n", (unsigned) slot_bytes, (unsigned) width, (unsigned) height, (unsigned) chunk, (unsigned) wrong, (unsigned) first, wrong ? "WRONG" : "ok");
    return wrong != 0;
}

int main(void) {
    SIM_ACQUIRE_HVX;
    if (CASE == 1) return run(4096, 1.0f, 0.3f);
    if (CASE == 2) return run(50021, 6.0f, -2.0f);  // an odd length
    if (CASE == 3) return run(300, 0.05f, 0.0f);
    if (CASE == 4) return run32(348160, 112, 144);
    if (CASE == 5) return run32(698368, 104, 152);  // 832x1216 on 8 MB
    return 2;
}
