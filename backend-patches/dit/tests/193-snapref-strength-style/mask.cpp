// dit/193: flash attention with the strength's mask is one softmax in which each reference key counts `strength` times,
// as the author's node merges it. Against that sum written out, on ggml's CPU backend.
#include <cmath>
#include <cstdio>
#include <random>

#include "ggml-cpu.h"
#include "model/diffusion/anima_snapref.hpp"

int main() {
    int bad    = 0;
    auto check = [&](bool ok, const char* what, double e) { printf("%s %s (%.2e)\n", ok ? "ok  " : "FAIL", what, e); bad += !ok; };
    const int D = 128, H = 2, R = 70, T = 37;  // no multiple of the kernels' blocks
    ggml_context* ctx = ggml_init({size_t(64) << 20, nullptr, false});
    std::mt19937 rng(7);
    std::normal_distribution<float> normal;
    auto fill16 = [&](ggml_tensor* t) { for (int64_t i = 0; i < ggml_nelements(t); i++) ((ggml_fp16_t*)t->data)[i] = ggml_fp32_to_fp16(normal(rng)); };
    ggml_tensor* q = ggml_new_tensor_3d(ctx, GGML_TYPE_F32, D, T, H);
    ggml_tensor* k = ggml_new_tensor_3d(ctx, GGML_TYPE_F16, D, R + T, H);
    ggml_tensor* v = ggml_new_tensor_3d(ctx, GGML_TYPE_F16, D, R + T, H);
    for (int64_t i = 0; i < ggml_nelements(q); i++) ((float*)q->data)[i] = normal(rng);
    fill16(k);
    fill16(v);
    auto run = [&](float bias, bool masked) {
        ggml_tensor* mask = nullptr;
        if (masked) {
            std::vector<ggml_fp16_t> m;
            AnimaSnapRef::fill_key_mask(m, R, T, bias);
            mask = ggml_new_tensor_2d(ctx, GGML_TYPE_F16, R + T, T);
            GGML_ASSERT(m.size() * 2 == ggml_nbytes(mask));
            memcpy(mask->data, m.data(), ggml_nbytes(mask));
        }
        ggml_tensor* out = ggml_flash_attn_ext(ctx, q, k, v, mask, 1.f / sqrtf(D), 0, 0);
        ggml_flash_attn_ext_set_prec(out, GGML_PREC_F32);
        ggml_cgraph* gf = ggml_new_graph(ctx);
        ggml_build_forward_expand(gf, out);
        ggml_graph_compute_with_ctx(ctx, gf, 1);
        return out;  // [D, H, T]
    };
    auto error = [&](ggml_tensor* out, double strength) {
        double num = 0, den = 0;
        for (int h = 0; h < H; h++) {
            for (int t = 0; t < T; t++) {
                std::vector<double> w(R + T), want(D, 0.0);
                double sum = 0;
                for (int j = 0; j < R + T; j++) {
                    double dot = 0;
                    for (int d = 0; d < D; d++) dot += ((float*)q->data)[(h * T + t) * D + d] * ggml_fp16_to_fp32(((ggml_fp16_t*)k->data)[(h * (R + T) + j) * D + d]);
                    sum += w[j] = std::exp(dot / std::sqrt((double)D)) * (j < R ? strength : 1.0);
                }
                for (int j = 0; j < R + T; j++)
                    for (int d = 0; d < D; d++) want[d] += w[j] / sum * ggml_fp16_to_fp32(((ggml_fp16_t*)v->data)[(h * (R + T) + j) * D + d]);
                for (int d = 0; d < D; d++) {
                    const double got = ((float*)out->data)[(t * H + h) * D + d];
                    num += (got - want[d]) * (got - want[d]);
                    den += want[d] * want[d];
                }
            }
        }
        return std::sqrt(num / den);
    };
    for (double s : {0.5, 2.0, 0.05}) {
        const double e = error(run((float)std::log(s), true), s);
        check(e < 5e-3, "a reference key counts strength times", e);
    }
    const double plain = error(run(0, false), 1.0), other = error(run((float)std::log(2.0), true), 1.0);
    check(plain < 5e-3, "no mask is the trained strength", plain);
    check(other > 5e-2, "and strength 2 is told apart from it", other);
    ggml_free(ctx);
    return bad != 0;
}
