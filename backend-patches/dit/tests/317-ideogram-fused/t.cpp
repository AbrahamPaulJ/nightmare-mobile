// dit/317: two Ideogram 4 blocks with random weights on the CPU, 2 heads of 256 as the model's, without a LoRA and with one on every layer the 3-step LoRA touches.
// The separate path makes the LoRA with plain products of its own. usage: t <0|1: LoRA> <out.bin>; prints the ops of its graph. NM_IDEOGRAM_FUSED=1: the fused blocks.
#include <cstdio>
#include <random>
#include "ggml-alloc.h"
#include "ggml-backend.h"
#include "ggml-cpu.h"
#include "model/diffusion/ideogram4.hpp"

struct Pair { ggml_tensor *down, *up; };
struct TestLora : public WeightAdapter {
    std::map<std::string, Pair> pairs;  // by the linear's prefix
    float scale = 0.5f;
    int used = 0;
    ggml_tensor* patch_weight(ggml_context*, ggml_backend_t, ggml_tensor* w, const std::string&) override { return w; }
    ggml_tensor* linear_fused(ggml_context*, ggml_backend_t backend, ggml_tensor*, ggml_tensor* w, const std::string& prefix, const FusedLinear& build, int64_t, int64_t) override {
        auto p = pairs.find(prefix);
        ggml_tensor* out = p == pairs.end() ? build(w, 0, nullptr, nullptr, nullptr) : build(w, 1, &p->second.down, &p->second.up, &scale);
        if (out == nullptr || !ggml_backend_supports_op(backend, out)) return nullptr;
        used += p != pairs.end();
        return out;
    }
    ggml_tensor* forward_with_lora(ggml_context* c, ggml_backend_t, ggml_tensor* x, ggml_tensor* w, ggml_tensor* b, const std::string& prefix, ForwardParams) override {
        ggml_tensor* out = ggml_mul_mat(c, w, x);
        if (b) out = ggml_add(c, out, b);
        return add_lora_to_output(c, nullptr, x, w, out, prefix, {});
    }
    ggml_tensor* add_lora_to_output(ggml_context* c, ggml_backend_t, ggml_tensor* x, ggml_tensor*, ggml_tensor* out, const std::string& prefix, ForwardParams) override {
        auto p = pairs.find(prefix);
        if (p == pairs.end()) return out;
        used++;
        return ggml_add(c, out, ggml_scale(c, ggml_mul_mat(c, p->second.up, ggml_mul_mat(c, p->second.down, x)), scale));
    }
    size_t get_extra_graph_size() override { return 0; }
};

int main(int, char** argv) {
    const bool with_lora = atoi(argv[1]) != 0;
    const int64_t n = 96, dim = 512, hd = 256, ffn = 1024, rank = 32;
    ggml_backend_t cpu = ggml_backend_cpu_init();
    ggml_context* pc   = ggml_init({16 << 20, nullptr, true});
    ggml_context* gc   = ggml_init({16 << 20, nullptr, true});
    Ideogram4::Ideogram4Config config;
    config.emb_dim = dim; config.num_heads = dim / hd; config.intermediate_size = ffn;
    std::vector<std::shared_ptr<Ideogram4::Ideogram4TransformerBlock>> block;
    std::map<std::string, ggml_tensor*> weights;
    auto lora = std::make_shared<TestLora>();
    for (int i = 0; i < 2; ++i) {
        const std::string pre = "layers." + std::to_string(i);
        block.push_back(std::make_shared<Ideogram4::Ideogram4TransformerBlock>(config));
        block[i]->init(pc, {}, pre);
        block[i]->get_param_tensors(weights, pre);
        auto pair = [&](const char* name, int64_t in, int64_t r, int64_t out) {
            lora->pairs[pre + "." + name + "."] = {ggml_new_tensor_2d(pc, GGML_TYPE_F32, in, r), ggml_new_tensor_2d(pc, GGML_TYPE_F32, r, out)};
        };
        pair("attention.qkv", dim, 3 * rank, 3 * dim); pair("attention.o", dim, rank, dim);
        pair("feed_forward.w1", dim, rank, ffn); pair("feed_forward.w3", dim, rank, ffn); pair("feed_forward.w2", ffn, rank, dim);
    }
    auto x  = ggml_new_tensor_3d(pc, GGML_TYPE_F32, dim, n, 1);
    auto pe = ggml_new_tensor_4d(pc, GGML_TYPE_F32, 2, 2, hd / 2, n);
    auto t  = ggml_new_tensor_2d(pc, GGML_TYPE_F32, config.adanln_dim, 1);
    auto zero = ggml_new_tensor_3d(pc, GGML_TYPE_F32, dim, 1, 1);  // what Ideogram4Transformer makes with ggml_ext_zeros
    ggml_backend_alloc_ctx_tensors(pc, cpu);
    std::mt19937 rng(7);
    std::normal_distribution<float> normal;
    auto fill = [&](ggml_tensor* w, float scale, float mean = 0.f) {
        std::vector<float> v(ggml_nelements(w));
        for (float& f : v) f = mean + scale * normal(rng);
        w->type == GGML_TYPE_F32 ? ggml_backend_tensor_set(w, v.data(), 0, ggml_nbytes(w)) : (void) (fprintf(stderr, "a weight that is not f32\n"), exit(2));
    };
    for (auto& [name, w] : weights) name.find("norm") != std::string::npos ? fill(w, 0.1f, 1.f) : fill(w, 0.04f);
    for (auto& [name, p] : lora->pairs) { fill(p.down, 0.1f); fill(p.up, 0.1f); }
    fill(x, 1.f); fill(t, 1.f); fill(zero, 0.f);
    std::vector<float> rope(ggml_nelements(pe));
    for (int64_t i = 0; i < n; ++i) for (int64_t j = 0; j < hd / 2; ++j) {
        const float g = i * powf(10000.f, -2.f * j / hd), r[4] = {cosf(g), -sinf(g), sinf(g), cosf(g)};
        memcpy(&rope[4 * (i * hd / 2 + j)], r, sizeof(r));
    }
    ggml_backend_tensor_set(pe, rope.data(), 0, ggml_nbytes(pe));
    GGMLRunnerContext ctx;
    ctx.backend = cpu; ctx.ggml_ctx = gc; ctx.flash_attn_enabled = true;
    if (with_lora) ctx.weight_adapter = lora;
    ggml_tensor* out = x;
    for (auto& b : block) out = b->forward(&ctx, out, pe, t, nullptr, Ideogram4::fused_enabled() ? zero : nullptr);
    out = ggml_cont(gc, out);
    ggml_cgraph* graph = ggml_new_graph(gc);
    ggml_build_forward_expand(graph, out);
    ggml_backend_alloc_ctx_tensors(gc, cpu);
    if (ggml_backend_graph_compute(cpu, graph) != GGML_STATUS_SUCCESS) return 1;
    int ex = 0, mod = 0, gated = 0, glu = 0;
    for (int i = 0; i < ggml_graph_n_nodes(graph); ++i) {
        const ggml_op op = ggml_graph_node(graph, i)->op;
        ex += op == GGML_OP_MUL_MAT_EX; mod += op == GGML_OP_MODULATE; gated += op == GGML_OP_GATED_RESIDUAL; glu += op == GGML_OP_GLU;
    }
    printf("ex %d modulate %d gated %d glu %d lora %d\n", ex, mod, gated, glu, lora->used);
    std::vector<float> v(ggml_nelements(out));
    ggml_backend_tensor_get(out, v.data(), 0, ggml_nbytes(out));
    FILE* f = fopen(argv[2], "wb"); fwrite(v.data(), 4, v.size(), f); fclose(f);
}
