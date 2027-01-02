// dit/353: one block of each model whose input is normed and then modulated, random weights, on the CPU. usage: t <model> <out.bin>; prints how many
// modulations the graph has, how many of them norm by rms, by mean and variance, with weights, and how many norms of whole rows
// are left beside them, and how many gates of dit/354 there are.
#include <cstdio>
#include <random>
#include "ggml-alloc.h"
#include "ggml-impl.h"
#include "ggml-backend.h"
#include "ggml-cpu.h"
#include "model/diffusion/krea2.hpp"
#include "model/diffusion/anima.hpp"
#include "model/diffusion/flux.hpp"
#include "model/diffusion/z_image.hpp"
#include "model/diffusion/moss_image.hpp"

int main(int argc, char** argv) {
    const std::string m = argv[1];
    const int64_t dim = 256, heads = 4, d = dim / heads, n = 90, split = 60;
    ggml_backend_t cpu = ggml_backend_cpu_init(); ggml_backend_cpu_set_n_threads(cpu, 4);
    ggml_context* pc = ggml_init({16 << 20, nullptr, true});
    ggml_context* gc = ggml_init({64 << 20, nullptr, true});
    Krea2::Krea2Config kc; kc.features = dim; kc.heads = heads; kc.kv_heads = 2; kc.update_axes_dim();
    MOSSImage::MOSSImageConfig mc; mc.dim = dim; mc.ffn_dim = 512; mc.head_dim = d;
    std::shared_ptr<GGMLBlock> b;
    if (m == "krea" || m == "krea-edit") b = std::make_shared<Krea2::KreaSingleStreamBlock>(kc);
    if (m == "anima") b = std::make_shared<Anima::AdaLayerNormZero>(dim, 32);
    if (m == "klein-single") b = std::make_shared<Flux::SingleStreamBlock>(dim, heads);
    if (m == "klein-double") b = std::make_shared<Flux::DoubleStreamBlock>(dim, heads, 4.f);
    if (m == "z-image") b = std::make_shared<ZImage::JointTransformerBlock>(0, dim, d, heads, heads, 256, 8.f / 3.f, 1e-5f, true);
    if (m == "moss") b = std::make_shared<MOSSImage::Block>(mc);
    GGML_ASSERT(b != nullptr);
    b->init(pc);
    std::mt19937 rng(7);
    std::normal_distribution<float> normal;
    auto fill = [&](ggml_tensor* t, float scale, float mean = 0.f) {
        std::vector<float> v(ggml_nelements(t));
        for (float& f : v) f = mean + scale * normal(rng);
        if (t->type == GGML_TYPE_F16) { std::vector<ggml_fp16_t> h(v.size()); ggml_fp32_to_fp16_row(v.data(), h.data(), h.size()); ggml_backend_tensor_set(t, h.data(), 0, ggml_nbytes(t)); return; }
        GGML_ASSERT(t->type == GGML_TYPE_F32);
        ggml_backend_tensor_set(t, v.data(), 0, ggml_nbytes(t));
    };
    auto x = ggml_new_tensor_3d(pc, GGML_TYPE_F32, dim, n, 1), text = ggml_new_tensor_3d(pc, GGML_TYPE_F32, dim, n - split, 1), image = ggml_new_tensor_3d(pc, GGML_TYPE_F32, dim, split, 1);
    auto vec = ggml_new_tensor_2d(pc, GGML_TYPE_F32, dim, 1), zero = ggml_new_tensor_1d(pc, GGML_TYPE_F32, dim);
    auto six = ggml_new_tensor_2d(pc, GGML_TYPE_F32, dim * 6, 1), six2 = ggml_new_tensor_2d(pc, GGML_TYPE_F32, dim * 6, 1);
    auto pe = ggml_new_tensor_4d(pc, GGML_TYPE_F32, 2, 2, d / 2, n);
    ggml_backend_alloc_ctx_tensors(pc, cpu);
    std::map<std::string, ggml_tensor*> weights; b->get_param_tensors(weights, "a");
    for (auto& [name, w] : weights) ggml_n_dims(w) > 1 ? fill(w, 0.06f) : name.find("norm") != std::string::npos ? fill(w, 0.2f, m.rfind("krea", 0) == 0 ? 0.f : 1.f) : fill(w, 0.3f);
    fill(x, 1.f, 0.3f); fill(text, 1.f, 0.3f); fill(image, 1.f, 0.3f); fill(vec, 1.f); fill(zero, 0.f); fill(six, 0.3f); fill(six2, 0.3f);
    std::vector<float> rope(ggml_nelements(pe));
    for (int64_t t = 0; t < n; ++t) for (int64_t j = 0; j < d / 2; ++j) {
        const float a = t * powf(10000.f, -2.f * j / d), r[4] = {cosf(a), -sinf(a), sinf(a), cosf(a)};
        memcpy(&rope[4 * (t * d / 2 + j)], r, sizeof(r));
    }
    ggml_backend_tensor_set(pe, rope.data(), 0, ggml_nbytes(pe));
    auto one = ggml_new_tensor_1d(gc, GGML_TYPE_F32, 1); ggml_set_name(one, "ggml_runner_build_in_tensor:one");  // the runner's constant: a Krea norm is 1 + its scale
    GGMLRunnerContext ctx;
    ctx.backend = cpu; ctx.ggml_ctx = gc; ctx.flash_attn_enabled = true;
    ggml_tensor* out = nullptr;
    if (m == "krea") out = std::dynamic_pointer_cast<Krea2::KreaSingleStreamBlock>(b)->forward(&ctx, x, six, pe);
    if (m == "krea-edit") out = std::dynamic_pointer_cast<Krea2::KreaSingleStreamBlock>(b)->forward(&ctx, x, six, pe, six2, split);
    if (m == "anima") out = std::dynamic_pointer_cast<Anima::AdaLayerNormZero>(b)->forward(&ctx, x, vec).first;
    if (m == "klein-single") out = std::dynamic_pointer_cast<Flux::SingleStreamBlock>(b)->forward(&ctx, x, vec, pe);
    if (m == "klein-double") { auto two = std::dynamic_pointer_cast<Flux::DoubleStreamBlock>(b)->forward(&ctx, image, text, vec, pe); out = ggml_concat(gc, two.first, two.second, 1); }
    if (m == "z-image") out = std::dynamic_pointer_cast<ZImage::JointTransformerBlock>(b)->forward(&ctx, x, pe, nullptr, vec, zero);
    if (m == "moss") out = std::dynamic_pointer_cast<MOSSImage::Block>(b)->forward(&ctx, x, pe, six);
    out = ggml_cont(gc, out);
    ggml_cgraph* graph = ggml_new_graph(gc);
    ggml_build_forward_expand(graph, out);
    ggml_gallocr_t ga = ggml_gallocr_new(ggml_backend_cpu_buffer_type());  // as the engine does: a tensor's memory is given away after its last use
    if (!ggml_gallocr_alloc_graph(ga, graph)) return 1;
    const float v1 = 1.f; if (one->buffer) ggml_backend_tensor_set(one, &v1, 0, sizeof(v1));
    if (ggml_backend_graph_compute(cpu, graph) != GGML_STATUS_SUCCESS) return 1;
    int mods = 0, rms = 0, mean = 0, weighted = 0, left = 0, gates = 0;
    for (int i = 0; i < ggml_graph_n_nodes(graph); ++i) {
        auto t = ggml_graph_node(graph, i);
        if (t->op == GGML_OP_MODULATE) { const int k = ggml_get_op_params_i32(t, 1); mods++; rms += k == 1; mean += k == 2; weighted += t->src[5] != nullptr; }
        gates += t->op == GGML_OP_GATED_RESIDUAL && ggml_get_op_params_i32(t, 1) == 2;
        left += (t->op == GGML_OP_RMS_NORM || t->op == GGML_OP_NORM) && t->ne[0] == dim;
    }
    printf("%d %d %d %d %d %d\n", mods, rms, mean, weighted, left, gates);
    std::vector<float> v(ggml_nelements(out));
    ggml_backend_tensor_get(out, v.data(), 0, ggml_nbytes(out));
    FILE* f = fopen(argv[2], "wb"); fwrite(v.data(), 4, v.size(), f); fclose(f);
}
