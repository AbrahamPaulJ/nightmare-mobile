// dit/262: a Linear with an input scale, as one product that carries it against SCALE, product, SCALE. usage: t <out.bin> [no: neither linear allows it], then
// the graph's op counts on stdout. The environment says which way.
#include <cstdio>
#include <random>
#include "ggml-cpu.h"
#include "model/common/ggml_block.hpp"

int main(int argc, char** argv) {
    ggml_backend_t cpu = ggml_backend_cpu_init();
    ggml_context* pc = ggml_init({16 << 20, nullptr, true});
    ggml_context* gc = ggml_init({16 << 20, nullptr, true});
    Linear plain(256, 512, false, false, false, 1.f / 32.f), biased(512, 128, true, false, false, 1.f / 128.f), unscaled(128, 64, false);
    if (argc < 3) { plain.allow_scale_in_op(); biased.allow_scale_in_op(); }
    plain.init(pc); biased.init(pc); unscaled.init(pc);
    auto x = ggml_new_tensor_3d(pc, GGML_TYPE_F32, 256, 70, 1);
    ggml_backend_alloc_ctx_tensors(pc, cpu);
    std::mt19937 rng(7);
    std::normal_distribution<float> normal;
    for (ggml_tensor* t = ggml_get_first_tensor(pc); t != nullptr; t = ggml_get_next_tensor(pc, t)) {
        std::vector<float> v(ggml_nelements(t));
        for (float& f : v) f = normal(rng);
        ggml_backend_tensor_set(t, v.data(), 0, ggml_nbytes(t));
    }
    GGMLRunnerContext ctx;
    ctx.backend = cpu; ctx.ggml_ctx = gc;
    auto out   = unscaled.forward(&ctx, biased.forward(&ctx, plain.forward(&ctx, x)));
    auto graph = ggml_new_graph(gc);
    ggml_build_forward_expand(graph, out);
    ggml_backend_alloc_ctx_tensors(gc, cpu);
    if (ggml_backend_graph_compute(cpu, graph) != GGML_STATUS_SUCCESS) return 1;
    int scale = 0, ex = 0, mm = 0, add = 0;
    for (int i = 0; i < ggml_graph_n_nodes(graph); ++i) {
        const ggml_op op = ggml_graph_node(graph, i)->op;
        scale += op == GGML_OP_SCALE; ex += op == GGML_OP_MUL_MAT_EX; mm += op == GGML_OP_MUL_MAT; add += op == GGML_OP_ADD;
    }
    printf("scale %d ex %d mul_mat %d add %d\n", scale, ex, mm, add);
    std::vector<float> v(ggml_nelements(out));
    ggml_backend_tensor_get(out, v.data(), 0, ggml_nbytes(out));
    FILE* f = fopen(argv[1], "wb"); fwrite(v.data(), 4, v.size(), f); fclose(f);
    return 0;
}
