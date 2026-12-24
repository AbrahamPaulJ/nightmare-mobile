"""carry_cpu.py <ggml>: the CPU backend's flash attention cut into the NPU's key blocks. NM_FA_CARRY=exact: no blocks; old: the 2^x between blocks as
v79 works it out before dit/273 (last constant 36.0625); fixed: with 0.000154. Scores rounded to fp16 in all three. No mask and 192 keys or more,
as on the NPU. NM_FA_STATS=<file> takes both errors of every op, NM_FA_DUMP=<dir> 64 rows of a head for rows.c. For a test build only."""
import sys
f = sys.argv[1] + "/src/ggml-cpu/ops.cpp"
s = open(f).read()
code = r'''
#define __fp16 uint16_t
#include "flash-attn-ops.h"
#undef __fp16
#include <vector>
#include <string>
static float nm_carry(float d, float e5) {
    const float x = GGML_CPU_FP16_TO_FP32(GGML_CPU_FP32_TO_FP16(std::max(d, -24.0f))), k = truncf(x - 0.5f), t = x - k;
    const float y = (((((e5 * t + 0.00134f) * t + 0.00962f) * t + 0.05551f) * t + 0.24023f) * t + 0.69336f) * t + 1.0f;
    return ldexpf(y, (int) k);
}
static bool nm_fa_carry(const ggml_compute_params * params, ggml_tensor * dst) {
    static const char * mode = getenv("NM_FA_CARRY");
    const ggml_tensor * q = dst->src[0], * k = dst->src[1], * v = dst->src[2];
    if (!mode || dst->src[3] || dst->src[4] || k->ne[1] < 192 || q->ne[2] != k->ne[2] || q->ne[3] != 1) return false;
    const int64_t DK = k->ne[0], DV = v->ne[0], NQ = q->ne[1], NK = k->ne[1], NH = q->ne[2];
    size_t Br = 0, Bc = 0; bool keep = false;
    if (hmx_fa_find_chunk_size(&Br, &Bc, 1, (DK + 63) / 64 * 64, (DV + 63) / 64 * 64, NQ, NK, 8u << 20, 6, q->type == GGML_TYPE_F32, false, &keep)) return false;
    float scale; memcpy(&scale, dst->op_params, 4); scale *= 1.44269504f;
    auto row = [](const ggml_tensor * t, int64_t i1, int64_t i2, float * out) {
        const char * p = (const char *) t->data + i1 * t->nb[1] + i2 * t->nb[2];
        if (t->type == GGML_TYPE_F16) ggml_cpu_fp16_to_fp32((const ggml_fp16_t *) p, out, t->ne[0]); else memcpy(out, p, t->ne[0] * 4);
    };
    std::vector<float> K(DK * NK), V(DV * NK), Q(DK), S(NK), S16(NK), O[3];
    for (auto & o : O) o.resize(DV);
    const int64_t total = NH * NQ, r0 = total * params->ith / params->nth, r1 = total * (params->ith + 1) / params->nth;
    int64_t have = -1;
    double e_old = 0, e_new = 0, norm = 0, too_much = 0; int64_t carries = 0;
    auto scores = [&](int64_t h, int64_t i) {
        if (h != have) { for (int64_t j = 0; j < NK; j++) { row(k, j, h, &K[j * DK]); row(v, j, h, &V[j * DV]); } have = h; }
        row(q, i, h, Q.data());
        for (int64_t j = 0; j < NK; j++) {
            ggml_vec_dot_f32(DK, &S[j], 0, &K[j * DK], 0, Q.data(), 0, 1);
            S[j] *= scale; S16[j] = GGML_CPU_FP16_TO_FP32(GGML_CPU_FP32_TO_FP16(S[j]));
        }
    };
    static const char * dump = getenv("NM_FA_DUMP");
    if (dump && params->ith == 0) {
        static int call = 0; const int c = call++;
        if (c == 6 || c == 27 || c == 48) {
            scores(NH / 2, 0);
            FILE * f = fopen((std::string(dump) + "/rows-" + std::to_string(c) + ".bin").c_str(), "wb");
            const int32_t head[4] = { 64, (int32_t) NK, (int32_t) DV, (int32_t) Bc }; fwrite(head, 4, 4, f);
            for (int r = 0; r < 64; r++) { scores(NH / 2, r * (NQ - 1) / 63); fwrite(S16.data(), 4, NK, f); }
            fwrite(V.data(), 4, DV * NK, f); fclose(f);
        }
    }
    static const bool stats = getenv("NM_FA_STATS") != nullptr;
    const int want = !strcmp(mode, "exact") ? 0 : !strcmp(mode, "old") ? 1 : 2;
    for (int64_t it = r0; it < r1; it++) {
        const int64_t h = it / NQ, i = it % NQ;
        scores(h, i);
        for (int w = 0; w < 3; w++) {
            if (w != want && !stats) continue;
            float * o = O[w].data(); std::fill(o, o + DV, 0.0f);
            float m = -10000.0f, l = 0; const int64_t step = w ? (int64_t) Bc : NK;
            for (int64_t b = 0; b < NK; b += step) {
                const int64_t e = std::min(NK, b + step); float mb = m;
                for (int64_t j = b; j < e; j++) mb = std::max(mb, S16[j]);
                if (b) {
                    const float c = nm_carry(m - mb, w == 1 ? 36.0625f : 0.000154f);
                    if (w == 1) { too_much += c / exp2f(m - mb) - 1; carries++; }
                    l *= c; ggml_vec_scale_f32(DV, o, c);
                }
                for (int64_t j = b; j < e; j++) { const float p = exp2f(S16[j] - mb); l += p; if (p > 1e-7f) ggml_vec_mad_f32(DV, o, &V[j * DV], p); }
                m = mb;
            }
            ggml_vec_scale_f32(DV, o, 1.0f / l);
        }
        if (stats) for (int64_t d = 0; d < DV; d++) {
            const double x = O[0][d], a = O[1][d] - x, n = O[2][d] - x; norm += x * x; e_old += a * a; e_new += n * n;
        }
        memcpy((char *) dst->data + (h + i * dst->ne[1]) * dst->nb[1], O[want].data(), DV * 4);
    }
    if (stats) {
        static FILE * f = fopen(getenv("NM_FA_STATS"), "a");
        fprintf(f, "%s|%lld|%lld|%d|%.9g|%.9g|%.9g|%.9g|%lld\n", dst->name, (long long) NQ, (long long) NK, (int) Bc, e_old, e_new, norm, too_much, (long long) carries);
        fflush(f);
    }
    return true;
}

'''
a = "void ggml_compute_forward_flash_attn_ext(\n"
assert s.count(a) == 1
i = s.index(a)
j = s.index("    switch (dst->op_params[3]) {", i)
s = s[:i] + code + s[i:j] + "    if (nm_fa_carry(params, dst)) {\n        return;\n    }\n" + s[j:]
open(f, "w").write(s)
