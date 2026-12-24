// dit/240: one Qwen Image 2.1 attention with random weights on the CPU, an edit's four segments (text, photo, text, picture).
// usage: small <out.bin>; prints the ops of its graph. NM_QWEN21_FUSED=0 builds the separate ops.
#include <cstdio>
#include <random>
#include "ggml-alloc.h"
#include "ggml-backend.h"
#include "ggml-cpu.h"
#include "model/diffusion/qwen_image_2_1.hpp"

int main(int, char** argv) {
    Qwen::QwenImage21Config config;
    config.hidden_size = 512;
    const int64_t n    = 64;
    std::vector<Qwen::QwenImage21Segment> segments = {{0, 10, 0, -1}, {10, 26, 0, 0}, {26, 32, 10, -1}, {32, n, 0, 1}};
    ggml_backend_t cpu = ggml_backend_cpu_init();
    ggml_context* pc   = ggml_init({16 << 20, nullptr, true});
    ggml_context* gc   = ggml_init({16 << 20, nullptr, true});
    Qwen::QwenImage21Attention attn(config);
    attn.init(pc);
    std::mt19937 rng(7);
    std::normal_distribution<float> normal;
    auto fill = [&](ggml_tensor* t, float scale, float mean = 0.f) {
        std::vector<float> v(ggml_nelements(t));
        for (float& f : v) f = mean + scale * normal(rng);
        ggml_backend_tensor_set(t, v.data(), 0, ggml_nbytes(t));
    };
    auto x   = ggml_new_tensor_3d(pc, GGML_TYPE_F32, config.hidden_size, n, 1);
    auto pe  = ggml_new_tensor_4d(pc, GGML_TYPE_F32, 2, 2, config.head_dim / 2, n);
    auto idx = ggml_new_tensor_1d(pc, GGML_TYPE_I32, n);
    std::vector<ggml_tensor*> masks;
    for (auto& s : segments) masks.push_back(s.image_index < 0 ? ggml_new_tensor_2d(pc, GGML_TYPE_F32, s.end, s.end - s.start) : nullptr);
    ggml_backend_alloc_ctx_tensors(pc, cpu);
    std::map<std::string, ggml_tensor*> weights;
    attn.get_param_tensors(weights, "a");
    for (auto& [name, w] : weights) name.find("norm") != std::string::npos ? fill(w, 0.1f, 1.f) : fill(w, 0.04f);
    fill(x, 1.f);
    std::vector<float> rope(ggml_nelements(pe));
    for (int64_t t = 0; t < n; ++t) for (int64_t j = 0; j < config.head_dim / 2; ++j) {
        const float a = t * powf(10000.f, -2.f * j / config.head_dim), r[4] = {cosf(a), -sinf(a), sinf(a), cosf(a)};
        memcpy(&rope[4 * (t * config.head_dim / 2 + j)], r, sizeof(r));
    }
    ggml_backend_tensor_set(pe, rope.data(), 0, ggml_nbytes(pe));
    std::vector<int32_t> order(n);
    for (int64_t i = 0; i < n; ++i) order[i] = (int32_t)i;
    ggml_backend_tensor_set(idx, order.data(), 0, ggml_nbytes(idx));
    for (size_t i = 0; i < segments.size(); ++i) if (masks[i]) {
        const auto& s = segments[i];
        std::vector<float> m(ggml_nelements(masks[i]), 0.f);
        for (int64_t q = s.start; q < s.end; ++q) for (int64_t k = q + 1; k < s.end; ++k) m[k + s.end * (q - s.start)] = -INFINITY;
        ggml_backend_tensor_set(masks[i], m.data(), 0, ggml_nbytes(masks[i]));
    }
    GGMLRunnerContext ctx;
    ctx.backend = cpu; ctx.ggml_ctx = gc; ctx.flash_attn_enabled = true;
    ggml_tensor* out  = ggml_cont(gc, attn.forward(&ctx, x, pe, idx, segments, masks));
    ggml_cgraph* graph = ggml_new_graph(gc);
    ggml_build_forward_expand(graph, out);
    ggml_backend_alloc_ctx_tensors(gc, cpu);
    if (ggml_backend_graph_compute(cpu, graph) != GGML_STATUS_SUCCESS) return 1;
    int concat = 0, rows = 0, fused = 0;
    for (int i = 0; i < ggml_graph_n_nodes(graph); ++i) {
        const ggml_op op = ggml_graph_node(graph, i)->op;
        concat += op == GGML_OP_CONCAT; rows += op == GGML_OP_SET_ROWS; fused += op == GGML_OP_MUL_MAT_EX;
    }
    printf("concat %d set_rows %d fused %d\n", concat, rows, fused);
    std::vector<float> v(ggml_nelements(out));
    ggml_backend_tensor_get(out, v.data(), 0, ggml_nbytes(out));
    FILE* f = fopen(argv[1], "wb"); fwrite(v.data(), 4, v.size(), f); fclose(f);
}
