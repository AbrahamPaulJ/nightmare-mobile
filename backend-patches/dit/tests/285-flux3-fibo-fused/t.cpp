// dit/285 and 286: one FLUX.3 block or one Fibo 2.0 block with random weights on the CPU, over 1, 2 or 3 ranges of tokens (a stream of one kind,
// a picture and its text, an edit). usage: t <flux3|fibo> <ranges> <out.bin>; prints the ops of its graph. NM_FLUX3_FUSED=1 / NM_FIBO2_FUSED=1: the fused blocks.
#include <cstdio>
#include <random>
#include "ggml-alloc.h"
#include "ggml-backend.h"
#include "ggml-cpu.h"
#include "model/diffusion/flux3.hpp"
#include "model/diffusion/fibo2.hpp"

int main(int, char** argv) {
    const bool flux3 = !strcmp(argv[1], "flux3");
    const int kinds  = atoi(argv[2]);
    const std::vector<int64_t> lengths = kinds == 1 ? std::vector<int64_t>{96} : kinds == 2 ? std::vector<int64_t>{40, 56} : std::vector<int64_t>{24, 40, 32};
    const int64_t n = 96, dim = 512, hd = 128;
    ggml_backend_t cpu = ggml_backend_cpu_init();
    ggml_context* pc   = ggml_init({16 << 20, nullptr, true});
    ggml_context* gc   = ggml_init({16 << 20, nullptr, true});
    Flux3::Flux3Config c3;
    c3.hidden_size = dim; c3.mlp_dim = 1536; c3.heads = (int)(dim / hd);
    Fibo2::Fibo2Config cf;
    cf.dim = dim; cf.ffn_dim = 1536; cf.head_dim = hd; cf.fused_qkv = cf.fused_ffn = cf.fused_kv = true;
    Flux3::Block a(c3);
    Fibo2::TransformerBlock b(cf, false);
    GGMLBlock& block = flux3 ? static_cast<GGMLBlock&>(a) : static_cast<GGMLBlock&>(b);
    block.init(pc);
    std::mt19937 rng(7);
    std::normal_distribution<float> normal;
    auto fill = [&](ggml_tensor* t, float scale, float mean = 0.f) {
        std::vector<float> v(ggml_nelements(t));
        for (float& f : v) f = mean + scale * normal(rng);
        ggml_backend_tensor_set(t, v.data(), 0, ggml_nbytes(t));
    };
    auto x  = ggml_new_tensor_3d(pc, GGML_TYPE_F32, dim, n, 1);
    auto pe = ggml_new_tensor_4d(pc, GGML_TYPE_F32, 2, 2, hd / 2, n);
    std::vector<ggml_tensor*> vec;
    for (int i = 0; i < 9; ++i) vec.push_back(ggml_new_tensor_2d(pc, GGML_TYPE_F32, flux3 ? dim : 256, 1));
    auto zero = ggml_new_tensor_3d(pc, GGML_TYPE_F32, dim, 1, 1);  // what Fibo2Model makes with ggml_ext_zeros
    ggml_backend_alloc_ctx_tensors(pc, cpu);
    std::map<std::string, ggml_tensor*> weights;
    block.get_param_tensors(weights, "a");
    for (auto& [name, w] : weights) name.find("norm") != std::string::npos ? fill(w, 0.1f, 1.f) : fill(w, 0.04f);
    fill(x, 1.f);
    for (auto v : vec) fill(v, 0.5f);
    fill(zero, 0.f);
    std::vector<float> rope(ggml_nelements(pe));
    for (int64_t t = 0; t < n; ++t) for (int64_t j = 0; j < hd / 2; ++j) {
        const float g = t * powf(10000.f, -2.f * j / hd), r[4] = {cosf(g), -sinf(g), sinf(g), cosf(g)};
        memcpy(&rope[4 * (t * hd / 2 + j)], r, sizeof(r));
    }
    ggml_backend_tensor_set(pe, rope.data(), 0, ggml_nbytes(pe));
    GGMLRunnerContext ctx;
    ctx.backend = cpu; ctx.ggml_ctx = gc; ctx.flash_attn_enabled = true;
    ggml_tensor* out;
    if (flux3) {
        std::vector<Flux::ModulationOut> mods;
        for (int i = 0; i < kinds; ++i) mods.push_back({vec[3 * i], vec[3 * i + 1], vec[3 * i + 2]});
        out = a.forward(&ctx, x, pe, mods, lengths);
    } else {  // the clean tokens before, the noisy ones, the clean ones after
        const int start = kinds == 1 ? 0 : (int)lengths[0], count = (int)lengths[kinds == 1 ? 0 : 1];
        out = b.forward(&ctx, x, pe, vec[0], vec[1], start, count, nullptr, zero);
    }
    out = ggml_cont(gc, out);
    ggml_cgraph* graph = ggml_new_graph(gc);
    ggml_build_forward_expand(graph, out);
    ggml_backend_alloc_ctx_tensors(gc, cpu);
    if (ggml_backend_graph_compute(cpu, graph) != GGML_STATUS_SUCCESS) return 1;
    int ex = 0, mod = 0, gated = 0, concat = 0, repeat = 0;
    for (int i = 0; i < ggml_graph_n_nodes(graph); ++i) {
        const ggml_op op = ggml_graph_node(graph, i)->op;
        ex += op == GGML_OP_MUL_MAT_EX; mod += op == GGML_OP_MODULATE; gated += op == GGML_OP_GATED_RESIDUAL; concat += op == GGML_OP_CONCAT; repeat += op == GGML_OP_REPEAT;
    }
    printf("ex %d modulate %d gated %d concat %d repeat %d\n", ex, mod, gated, concat, repeat);
    std::vector<float> v(ggml_nelements(out));
    ggml_backend_tensor_get(out, v.data(), 0, ggml_nbytes(out));
    FILE* f = fopen(argv[3], "wb"); fwrite(v.data(), 4, v.size(), f); fclose(f);
}
