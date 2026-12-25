// dit/253: one Wan block with random weights on the CPU; with a second argument, dit/254: Anima's cross-attention. usage: small <out.bin> [anima]; prints how many fused ops its graph has.
// NM_WAN_FUSED=0 builds the separate ops, NM_WAN_TOKEN_CHUNK=40 takes the 14B's path in chunks of tokens.
#include <cstdio>
#include <random>
#include "ggml-alloc.h"
#include "ggml-backend.h"
#include "ggml-cpu.h"
#include "model/diffusion/wan.hpp"
#include "model/diffusion/anima.hpp"

int main(int argc, char** argv) {
    const int64_t dim = 512, heads = 4, d = dim / heads, n = 120, text = 50;
    ggml_backend_t cpu = ggml_backend_cpu_init();
    ggml_context* pc   = ggml_init({16 << 20, nullptr, true});
    ggml_context* gc   = ggml_init({64 << 20, nullptr, true});
    WAN::WanAttentionBlock block(true, dim, 1024, heads, true, true);
    Anima::AnimaAttention cross(dim, dim, heads, d);
    const bool anima = argc > 2;
    anima ? cross.init(pc) : block.init(pc);
    std::mt19937 rng(7);
    std::normal_distribution<float> normal;
    auto fill = [&](ggml_tensor* t, float scale, float mean = 0.f) {
        std::vector<float> v(ggml_nelements(t));
        for (float& f : v) f = mean + scale * normal(rng);
        ggml_backend_tensor_set(t, v.data(), 0, ggml_nbytes(t));
    };
    auto x   = ggml_new_tensor_3d(pc, GGML_TYPE_F32, dim, n, 1);
    auto e   = ggml_new_tensor_3d(pc, GGML_TYPE_F32, dim, 6, 1);
    auto c   = ggml_new_tensor_3d(pc, GGML_TYPE_F32, dim, text, 1);
    auto pe  = ggml_new_tensor_4d(pc, GGML_TYPE_F32, 2, 2, d / 2, n);
    ggml_backend_alloc_ctx_tensors(pc, cpu);
    std::map<std::string, ggml_tensor*> weights;
    anima ? cross.get_param_tensors(weights, "a") : block.get_param_tensors(weights, "a");
    for (auto& [name, w] : weights) {
        const bool norm = name.find("norm") != std::string::npos, bias = name.find("bias") != std::string::npos;
        norm && !bias ? fill(w, 0.2f, 1.f) : fill(w, bias ? 0.5f : 0.04f);
    }
    fill(x, 1.f); fill(e, 0.3f); fill(c, 1.f);
    std::vector<float> rope(ggml_nelements(pe));
    for (int64_t t = 0; t < n; ++t) for (int64_t j = 0; j < d / 2; ++j) {
        const float a = t * powf(10000.f, -2.f * j / d), r[4] = {cosf(a), -sinf(a), sinf(a), cosf(a)};
        memcpy(&rope[4 * (t * d / 2 + j)], r, sizeof(r));
    }
    ggml_backend_tensor_set(pe, rope.data(), 0, ggml_nbytes(pe));
    GGMLRunnerContext ctx;
    ctx.backend = cpu; ctx.ggml_ctx = gc; ctx.flash_attn_enabled = true;
    ggml_tensor* out   = ggml_cont(gc, anima ? cross.forward(&ctx, x, c) : block.forward(&ctx, x, e, pe, c));
    ggml_cgraph* graph = ggml_new_graph(gc);
    ggml_build_forward_expand(graph, out);
    ggml_backend_alloc_ctx_tensors(gc, cpu);
    if (ggml_backend_graph_compute(cpu, graph) != GGML_STATUS_SUCCESS) return 1;
    int fused = 0;
    for (int i = 0; i < ggml_graph_n_nodes(graph); ++i) fused += ggml_graph_node(graph, i)->op == GGML_OP_MUL_MAT_EX;
    printf("fused %d\n", fused);
    std::vector<float> v(ggml_nelements(out));
    ggml_backend_tensor_get(out, v.data(), 0, ggml_nbytes(out));
    FILE* f = fopen(argv[1], "wb"); fwrite(v.data(), 4, v.size(), f); fclose(f);
}
