// dit/348: two Krea 2 blocks with random weights on the CPU, 4 heads of 128 that share 2 key heads, without a LoRA and with one on every layer of the attention.
// The separate path makes the LoRA with plain products of its own. usage: t <0|1: LoRA> <0|1: reference tokens at time 0> <out.bin>; prints the ops of its
// graph. NM_KREA_QKV_FUSED=1: q, k and v as joined products.
#define main main_of_317
#include "../317-ideogram-fused/t.cpp"
#undef main
#include "model/diffusion/krea2.hpp"

int main(int, char** argv) {
    const bool with_lora = atoi(argv[1]) != 0, with_refs = atoi(argv[2]) != 0;
    const int64_t n = 96, dim = 512, hd = 128, rank = 32;
    ggml_backend_t cpu = ggml_backend_cpu_init();
    ggml_context* pc   = ggml_init({16 << 20, nullptr, true});
    ggml_context* gc   = ggml_init({16 << 20, nullptr, true});
    Krea2::Krea2Config config;
    config.features = dim; config.heads = dim / hd; config.kv_heads = 2;
    std::vector<std::shared_ptr<Krea2::KreaSingleStreamBlock>> block;
    std::map<std::string, ggml_tensor*> weights;
    auto lora = std::make_shared<TestLora>();
    for (int i = 0; i < 2; ++i) {
        const std::string pre = "blocks." + std::to_string(i);
        block.push_back(std::make_shared<Krea2::KreaSingleStreamBlock>(config));
        block[i]->init(pc, {}, pre);
        block[i]->get_param_tensors(weights, pre);
        for (const char* name : {"wq", "wk", "wv", "gate", "wo"}) {
            ggml_tensor* w = weights.at(pre + ".attn." + name + ".weight");
            lora->pairs[pre + ".attn." + name + "."] = {ggml_new_tensor_2d(pc, GGML_TYPE_F32, w->ne[0], rank), ggml_new_tensor_2d(pc, GGML_TYPE_F32, rank, w->ne[1])};
        }
    }
    auto x    = ggml_new_tensor_3d(pc, GGML_TYPE_F32, dim, n, 1);
    auto pe   = ggml_new_tensor_4d(pc, GGML_TYPE_F32, 2, 2, hd / 2, n);
    auto vec  = ggml_new_tensor_3d(pc, GGML_TYPE_F32, 6 * dim, 1, 1);
    auto refs = ggml_new_tensor_3d(pc, GGML_TYPE_F32, 6 * dim, 1, 1);
    ggml_backend_alloc_ctx_tensors(pc, cpu);
    std::mt19937 rng(7);
    std::normal_distribution<float> normal;
    auto fill = [&](ggml_tensor* w, float scale) {
        std::vector<float> v(ggml_nelements(w));
        for (float& f : v) f = scale * normal(rng);
        if (w->type != GGML_TYPE_F32) { fprintf(stderr, "a weight that is not f32\n"); exit(2); }
        ggml_backend_tensor_set(w, v.data(), 0, ggml_nbytes(w));
    };
    for (auto& [name, w] : weights) fill(w, ggml_n_dims(w) == 1 ? 0.3f : 0.04f);  // a norm's scale counts from 1
    for (auto& [name, p] : lora->pairs) { fill(p.down, 0.1f); fill(p.up, 0.1f); }
    fill(x, 1.f); fill(vec, 0.5f); fill(refs, 0.5f);
    std::vector<float> rope(ggml_nelements(pe));
    for (int64_t i = 0; i < n; ++i) for (int64_t j = 0; j < hd / 2; ++j) {
        const float g = i * powf(10000.f, -2.f * j / hd), r[4] = {cosf(g), -sinf(g), sinf(g), cosf(g)};
        memcpy(&rope[4 * (i * hd / 2 + j)], r, sizeof(r));
    }
    ggml_backend_tensor_set(pe, rope.data(), 0, ggml_nbytes(pe));
    auto one = ggml_new_tensor_1d(gc, GGML_TYPE_F32, 1); ggml_set_name(one, "ggml_runner_build_in_tensor:one");  // the runner's constant: a Krea norm is 1 + its scale
    GGMLRunnerContext ctx;
    ctx.backend = cpu; ctx.ggml_ctx = gc; ctx.flash_attn_enabled = true;
    if (with_lora) ctx.weight_adapter = lora;
    ggml_tensor* out = x;
    for (auto& b : block) out = b->forward(&ctx, out, vec, pe, with_refs ? refs : nullptr, with_refs ? 64 : -1, nullptr);
    out = ggml_cont(gc, out);
    ggml_cgraph* graph = ggml_new_graph(gc);
    ggml_build_forward_expand(graph, out);
    ggml_backend_alloc_ctx_tensors(gc, cpu);
    const float v1 = 1.f; ggml_backend_tensor_set(one, &v1, 0, sizeof(v1));
    if (ggml_backend_graph_compute(cpu, graph) != GGML_STATUS_SUCCESS) return 1;
    int ex = 0, rope_ops = 0, mm = 0, cpy = 0;
    for (int i = 0; i < ggml_graph_n_nodes(graph); ++i) {
        const ggml_op op = ggml_graph_node(graph, i)->op;
        ex += op == GGML_OP_MUL_MAT_EX; rope_ops += op == GGML_OP_QKNORM_ROPE; mm += op == GGML_OP_MUL_MAT; cpy += op == GGML_OP_CPY;
    }
    printf("ex %d normrope %d mm %d cpy %d lora %d\n", ex, rope_ops, mm, cpy, lora->used);
    std::vector<float> v(ggml_nelements(out));
    ggml_backend_tensor_get(out, v.data(), 0, ggml_nbytes(out));
    FILE* f = fopen(argv[3], "wb"); fwrite(v.data(), 4, v.size(), f); fclose(f);
}
