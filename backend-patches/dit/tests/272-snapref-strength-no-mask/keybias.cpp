// dit/270 and 272: SnapRef's strength as flash attention's bias on its first keys gives, bit for bit, what the mask of dit/193 gave,
// on ggml's CPU backend: its tiled kernel, its row by row one, one thread and several. CONTROL biases one key too few: it must be seen.
#include <cmath>
#include <cstdio>
#include <random>

#include "ggml-alloc.h"
#include "ggml-cpu.h"
#include "model/diffusion/anima_snapref.hpp"

static int bad = 0;

static void one(ggml_backend_t cpu, int D, int H, int R, int T, double strength, int threads) {
    const float bias  = (float)std::log(strength);
    ggml_context* ctx = ggml_init({size_t(256) << 20, nullptr, false});
    std::mt19937 rng(7);
    std::normal_distribution<float> normal;
    ggml_tensor* q = ggml_new_tensor_3d(ctx, GGML_TYPE_F32, D, T, H);
    ggml_tensor* k = ggml_new_tensor_3d(ctx, GGML_TYPE_F16, D, R + T, H);
    ggml_tensor* v = ggml_new_tensor_3d(ctx, GGML_TYPE_F16, D, R + T, H);
    for (int64_t i = 0; i < ggml_nelements(q); i++) ((float*)q->data)[i] = normal(rng);
    for (ggml_tensor* t : {k, v})
        for (int64_t i = 0; i < ggml_nelements(t); i++) ((ggml_fp16_t*)t->data)[i] = ggml_fp32_to_fp16(normal(rng));

    int masks = 0;
    AnimaSnapRef::Strength s;
    s.refs      = R;
    s.bias      = bias;
    s.make_mask = [&] {
        masks++;
        std::vector<ggml_fp16_t> m;
        AnimaSnapRef::fill_key_mask(m, R, T, bias);
        ggml_tensor* mask = ggml_new_tensor_2d(ctx, GGML_TYPE_F16, R + T, T);
        memcpy(mask->data, m.data(), ggml_nbytes(mask));
        return mask;
    };
    const float scale = 1.f / sqrtf((float)D);
    auto run          = [&](ggml_tensor* out) {
        ggml_flash_attn_ext_set_prec(out, GGML_PREC_F32);
        ggml_cgraph* gf = ggml_new_graph(ctx);
        ggml_build_forward_expand(gf, out);
        ggml_graph_compute_with_ctx(ctx, gf, threads);
        return out;
    };
    ggml_tensor* by_key = s.attend(ctx, cpu, q, k, v, scale);
#ifdef CONTROL
    ggml_flash_attn_ext_set_key_bias(by_key, R - 1, bias);
#endif
    const bool no_mask = masks == 0 && by_key->src[3] == nullptr && ggml_flash_attn_ext_get_key_bias(by_key, nullptr) > 0;
    run(by_key);
    ggml_tensor* masked = run(s.attend(ctx, nullptr, q, k, v, scale));  // no backend to ask: the mask, as before
    s.attend(ctx, nullptr, q, k, v, scale);
    const bool one_mask = masks == 1 && masked->src[3] != nullptr;
    ggml_tensor* plain  = run(ggml_flash_attn_ext(ctx, q, k, v, nullptr, scale, 0, 0));
    const bool same = memcmp(by_key->data, masked->data, ggml_nbytes(masked)) == 0;
    const bool acts = memcmp(by_key->data, plain->data, ggml_nbytes(plain)) != 0;
    const bool ok   = no_mask && one_mask && same && acts;
    printf("%s head %d x %d, %d + %d keys, strength %.2f, %d threads: same bytes %d, no mask %d, one mask at most %d, differs from strength 1 %d\n",
           ok ? "ok  " : "FAIL", H, D, R, T, strength, threads, same, no_mask, one_mask, acts);
    bad += !ok;
    ggml_free(ctx);
}

int main() {
    ggml_backend_t cpu = ggml_backend_cpu_init();
    for (double s : {0.05, 0.5, 0.9, 1.3, 2.0}) {
        one(cpu, 128, 2, 70, 37, s, 1);     // row by row: fewer queries than a tile
        one(cpu, 128, 2, 70, 130, s, 1);    // tiled, the last biased key inside a tile
        one(cpu, 128, 3, 128, 200, s, 4);   // whole tiles, several threads
        one(cpu, 128, 2, 1, 99, s, 2);      // one biased key
    }
    ggml_backend_free(cpu);
    return bad != 0;
}
