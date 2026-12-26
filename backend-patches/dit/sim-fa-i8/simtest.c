// dit/175 on the Hexagon simulator: one head of INT8 flash attention (flash-attn-w8a8.c whole, one thread) against an
// f32 reference (the simulator does doubles in software: minutes a case). CONTROL makes the reference 5 % sharper: the check must notice.
#include <stdio.h>
#include <stdlib.h>
#include <hexagon_standalone.h>
#define FA_I8_SIM
#include "flash-attn-w8a8.c"

void HAP_debug_v2(int level, const char * file, int line, const char * format, ...) { printf("FARF %s:%d %s\n", file, line, format); }
void HAP_debug_runtime(int level, const char * file, int line, const char * format, ...) { printf("FARF %s:%d %s\n", file, line, format); }

static uint32_t seed = 11;
static float frnd(void) { seed = seed * 1664525u + 1013904223u; return (float) ((seed >> 8) & 0xffff) / 32768.0f - 1.0f; }
static float gauss(void) { return (frnd() + frnd() + frnd() + frnd()) * 0.87f; }

// n queries, kv keys of d dims; `same`: queries that resemble one key each (a peaked row); odd rows are left flat
static int run(uint8_t * vtcm, size_t vtcm_size, int n, int kv, int d, float amp, float same, uint32_t parts, uint32_t n_bias, float bias) {  // dit/271: bias on the first n_bias keys
    const int DV = d;
    float *  q = memalign(128, n * d * 4);
    __fp16 * k = memalign(128, kv * d * 2);
    __fp16 * v = memalign(128, kv * DV * 2);
    float *  y = memalign(128, n * DV * 4);
    memset(y, 0x7f, n * DV * 4);
    for (int i = 0; i < kv * d; i++) k[i] = (__fp16) (amp * gauss());
    for (int i = 0; i < kv * DV; i++) v[i] = (__fp16) (gauss() * (1 + (i % DV) % 7) + (i % DV == 3 ? 2 : 0));
    for (int r = 0; r < n; r++) {
        const float w = r % 2 ? 0 : same;
        for (int i = 0; i < d; i++) q[r * d + i] = amp * gauss() * (1 - w) + w * (float) k[(r * 7 % kv) * d + i];
    }
    fa_i8_state s;
    memset(&s, 0, sizeof(s));
    s.vtcm = vtcm; s.n_threads = 1; s.n_kv = kv; s.n_q = n; s.dk = d; s.dv = DV; s.scale = 1.0f / sqrtf(d);
    s.n_bias_keys = n_bias; s.key_bias = bias;
    const uint32_t w = fa_i8_solve(&s.L, fa_i8_part(kv, parts), n, d, DV, 1, vtcm_size);
    if (!w) { printf("simtest fa-i8: solve FAILED\n"); return 1; }
    memset(vtcm, 0x55, s.L.total);  // stale
    s.q = (void *) q; s.k = (void *) k; s.v = (void *) v; s.dst = (void *) y;
    s.q_nb1 = d * 4; s.k_nb1 = d * 2; s.v_nb1 = DV * 2; s.dst_nb2 = DV * 4;
    if (!fa_i8_head_parts(NULL, &s, parts, w)) { printf("simtest fa-i8: no memory FAILED\n"); return 1; }
    double e[2] = { 0, 0 }, t[2] = { 0, 0 }, dot = 0;
    float * p = malloc(kv * sizeof(float));
    for (int r = 0; r < n; r++) {
        float m = -1e30f, sum = 0;
        for (int c = 0; c < kv; c++) {
            float x = 0;
            for (int i = 0; i < d; i++) x += q[r * d + i] * (float) k[c * d + i];
            p[c] = x * s.scale + (c < (int) n_bias ? bias : 0);
#ifdef CONTROL
            p[c] *= 1.05f;
#endif
            if (p[c] > m) m = p[c];
        }
        for (int c = 0; c < kv; c++) sum += p[c] = expf(p[c] - m);
        for (int i = 0; i < DV; i++) {
            float o = 0;
            for (int c = 0; c < kv; c++) o += p[c] * (float) v[c * DV + i];
            o /= sum;
            const float f = y[r * DV + i] - o;
            e[r % 2] += f * f; t[r % 2] += o * o; dot += y[r * DV + i] * o;
        }
    }
    const double peaked = sqrt(e[0] / t[0]), flat = sqrt(e[1] / t[1]);
    const int bad = !(peaked < 0.03) || !(flat < 0.03) || !(dot > 0);
    uint32_t hash = 2166136261u;  // of the output, as convtest.c: sim-apart compares two builds by it
    for (size_t i = 0; i < (size_t) n * DV * 4; i++) hash = (hash ^ ((const uint8_t *) y)[i]) * 16777619u;
    printf("simtest fa-i8 q %d kv %d d %d amp %.1f waves of %u parts %u bias %.2f on %u: rel-err even rows %.4f odd rows %.4f hash %08x %s\n", n, kv, d, amp, (unsigned) w, (unsigned) parts, bias, (unsigned) n_bias, peaked, flat, (unsigned) hash,
           bad ? "WRONG" : "ok");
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
    uint8_t * vt = (uint8_t *) vb;
    const size_t MB = 1u << 20;
    if (CASE == 1) return run(vt, MB, 64, 64, 128, 1.0f, 0.5f, 1, 0, 0);
    if (CASE == 2) return run(vt, MB, 133, 278, 128, 1.0f, 0.5f, 1, 0, 0);   // partial tiles, several waves
    if (CASE == 3) return run(vt, MB, 70, 1046, 64, 1.0f, 0.8f, 1, 0, 0);    // more than 32 key tiles, 64 dims
    if (CASE == 4) return run(vt, MB, 22, 40, 192, 1.5f, 0.9f, 1, 0, 0);     // a text refiner's few tokens, 192 dims
    if (CASE == 5) return run(vt, MB, 261, 320, 128, 0.3f, 0.0f, 1, 0, 0);   // almost flat rows
    if (CASE == 6) return run(vt, MB, 70, 1046, 64, 1.0f, 0.8f, 3, 0, 0);    // the keys in parts, the last one shorter
    if (CASE == 7) return run(vt, MB, 133, 500, 128, 0.3f, 0.0f, 2, 0, 0);   // in parts, almost flat rows
    if (CASE == 8) return run(vt, MB, 133, 278, 128, 1.0f, 0.5f, 1, 150, 0.693f);  // a tile with keys of both kinds
    if (CASE == 9) return run(vt, MB, 70, 1046, 64, 1.0f, 0.8f, 3, 400, -2.0f);    // the bias ends inside the second part
    return 2;
}
