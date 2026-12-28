// dit/293: four MiniMax H3 blocks with random weights on the CPU, over 1 to 5 or 7 ranges of tokens: a picture; a picture after its text;
// a clip (text, sound, frames); a clip from a start picture (text, that picture, sound, frames). A clip has a timestep each for frames, sound and start picture.
// 5 and 7: an edit of one picture and of two: what the text encoder saw of a picture counts as picture inside the text, the pictures given follow the text as one range.
// usage: t <ranges> <out.bin>; prints the ops of its graph. NM_H3_FUSED=1: the fused blocks.
#include <cstdio>
#include <random>
#include "ggml-alloc.h"
#include "ggml-backend.h"
#include "ggml-cpu.h"
#include "model/diffusion/minimax_h3.hpp"

int main(int, char** argv) {
    const int kinds = atoi(argv[1]);
    const int64_t n = 96, dim = 512, hd = 128;
    ggml_backend_t cpu = ggml_backend_cpu_init();
    ggml_context* pc   = ggml_init({16 << 20, nullptr, true});
    ggml_context* gc   = ggml_init({64 << 20, nullptr, true});
    MiniMaxH3::Config c;
    c.hidden_size = dim; c.num_attention_heads = dim / hd; c.attention_head_dim = hd; c.ffn_hidden_size = 1536; c.time_embed_dim = 8;
    c.adaln_curve_grid = 1025;  // as H3 Image's file: no SiLU before the modulation
    std::vector<std::shared_ptr<MiniMaxH3::TransformerBlock>> blocks;
    std::map<std::string, ggml_tensor*> weights;
    for (int i = 0; i < 4; ++i) {
        blocks.push_back(std::make_shared<MiniMaxH3::TransformerBlock>(c));
        blocks[i]->init(pc);
        blocks[i]->get_param_tensors(weights, "b" + std::to_string(i));
    }
    auto x  = ggml_new_tensor_3d(pc, GGML_TYPE_F32, dim, n, 1);
    auto t  = ggml_new_tensor_2d(pc, GGML_TYPE_F32, c.time_embed_dim, kinds > 2 ? 4 : 1);
    auto pe = ggml_new_tensor_4d(pc, GGML_TYPE_F32, 2, 2, hd / 2, n);
    ggml_backend_alloc_ctx_tensors(pc, cpu);
    std::mt19937 rng(7);
    std::normal_distribution<float> normal;
    auto fill = [&](ggml_tensor* t, float scale, float mean = 0.f) {
        std::vector<float> v(ggml_nelements(t));
        for (float& f : v) f = mean + scale * normal(rng);
        ggml_backend_tensor_set(t, v.data(), 0, ggml_nbytes(t));
    };
    for (auto& [name, w] : weights) name.find("norm") != std::string::npos ? fill(w, 0.1f, 1.f) : fill(w, name.find("adaln") != std::string::npos ? 0.2f : 0.04f);
    fill(x, 1.f);
    fill(t, 1.f);
    std::vector<float> rope(ggml_nelements(pe));
    for (int64_t i = 0; i < n; ++i) for (int64_t j = 0; j < hd / 2; ++j) {  // 48 pairs turn, the last 16 do not (build_rope)
        const float a = j < 48 ? i * powf(10000.f, -2.f * (j % 16) / 32) : 0.f, r[4] = {cosf(a), -sinf(a), sinf(a), cosf(a)};
        memcpy(&rope[4 * (i * hd / 2 + j)], r, sizeof(r));
    }
    ggml_backend_tensor_set(pe, rope.data(), 0, ggml_nbytes(pe));
    std::vector<MiniMaxH3::TokenModulationSpan> spans;
    if (kinds == 1) spans = {{0, n, 0}};
    else if (kinds == 2) spans = {{0, 24, 1}, {24, 40, 0}, {40, n, 0}};  // two neighbours of one modulation are one range
    else if (kinds == 3) spans = {{0, 24, 1}, {24, 36, 5}, {36, n, 0}};  // rows as build_layout gives them: timestep * 3 + 0 picture, 1 text, 2 sound
    else if (kinds == 4) spans = {{0, 24, 1}, {24, 44, 6}, {44, 56, 5}, {56, n, 0}};
    else if (kinds == 5) spans = {{0, 7, 1}, {7, 31, 0}, {31, 36, 1}, {36, 60, 6}, {60, n, 0}};
    else if (kinds == 7) spans = {{0, 5, 1}, {5, 17, 0}, {17, 20, 1}, {20, 32, 0}, {32, 36, 1}, {36, 50, 6}, {50, 60, 6}, {60, n, 0}};
    else return 2;
    GGMLRunnerContext ctx;
    ctx.backend = cpu; ctx.ggml_ctx = gc; ctx.flash_attn_enabled = true;
    ggml_tensor* out = x;
    for (auto& b : blocks) out = b->forward(&ctx, out, t, spans, pe);
    out                = ggml_cont(gc, out);
    ggml_cgraph* graph = ggml_new_graph(gc);
    ggml_build_forward_expand(graph, out);
    ggml_backend_alloc_ctx_tensors(gc, cpu);
    if (ggml_backend_graph_compute(cpu, graph) != GGML_STATUS_SUCCESS) return 1;
    const float x_scale = 1.f / 128.f;  // op params as ggml_mul_mat_ex_set_swiglu_scale leaves them
    int ex = 0, mod = 0, gated = 0, swiglu = 0;
    for (int i = 0; i < ggml_graph_n_nodes(graph); ++i) {
        const ggml_tensor* g = ggml_graph_node(graph, i);
        ex += g->op == GGML_OP_MUL_MAT_EX; mod += g->op == GGML_OP_MODULATE; gated += g->op == GGML_OP_GATED_RESIDUAL;
        swiglu += g->op == GGML_OP_MUL_MAT_EX && g->op_params[4] == GGML_MUL_MAT_EX_SWIGLU && !memcmp(&g->op_params[6], &x_scale, sizeof(x_scale));
    }
    printf("ex %d swiglu %d modulate %d gated %d\n", ex, swiglu, mod, gated);
    std::vector<float> v(ggml_nelements(out));
    ggml_backend_tensor_get(out, v.data(), 0, ggml_nbytes(out));
    FILE* f = fopen(argv[2], "wb"); fwrite(v.data(), 4, v.size(), f); fclose(f);
}
