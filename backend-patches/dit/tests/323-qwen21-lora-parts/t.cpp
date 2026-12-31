// dit/323: one Qwen Image 2.1 block with random weights, its MLP's gate and projection as one weight or apart, and a LoRA of either kind.
// both: one of each at once; stacked: the same two as ONE joined LoRA, which needs no 323.
// usage: t <joined|apart model> <joined|apart|both|stacked|none LoRA> <weight type> <dir>; NM_LORA_FUSED=0 and NM_QWEN21_FUSED=0 as in the engine
#include <cstdio>
#include <random>
#include "ggml-alloc.h"
#include "ggml-backend.h"
#include "ggml-cpu.h"
#include "model/adapter/lora.hpp"
#include "model/diffusion/qwen_image_2_1.hpp"
using V = std::vector<float>;
static V normal(uint32_t seed, size_t n, float s) { std::mt19937 r(seed); std::normal_distribution<float> d; V v(n); for (float& f : v) f = s * d(r); return v; }
static V cat(const V& a, const V& b) { V v(a); v.insert(v.end(), b.begin(), b.end()); return v; }

int main(int, char** argv) {
    const std::string model = argv[1], kind = argv[2], type = argv[3];
    const int64_t K = 512, I = 1024, M = 48;
    const bool turbo = getenv("RANKS") != nullptr;  // the apart LoRA's two parts with a rank and an alpha each their own
    Qwen::QwenImage21Config config;
    config.hidden_size = K; config.intermediate_size = I; config.fused_mlp = model == "joined";
    ggml_backend_t cpu = ggml_backend_cpu_init();
    ggml_context *pc = ggml_init({16 << 20, nullptr, true}), *gc = ggml_init({64 << 20, nullptr, true});
    Qwen::QwenImage21TransformerBlock block(config);
    const std::string P = "model.diffusion_model.transformer_blocks.0";
    String2TensorStorage types;
    const ggml_type wt = type == "q4" ? GGML_TYPE_Q4_0 : type == "q8" ? GGML_TYPE_Q8_0 : type == "f16" ? GGML_TYPE_F16 : GGML_TYPE_F32;
    for (const char* n : {"gate_up", "gate_layer", "proj", "out"}) { TensorStorage s; s.name = P + ".img_mlp." + n + ".weight"; s.type = wt; types[s.name] = s; }
    block.init(pc, types, P);
    std::map<std::string, ggml_tensor*> weights;
    block.get_param_tensors(weights, P);
    auto x   = ggml_new_tensor_3d(pc, GGML_TYPE_F32, K, M, 1);
    auto pe  = ggml_new_tensor_4d(pc, GGML_TYPE_F32, 2, 2, config.head_dim / 2, M);
    auto idx = ggml_new_tensor_1d(pc, GGML_TYPE_I32, M);
    std::vector<ggml_tensor*> mod;
    for (int i = 0; i < 4; ++i) mod.push_back(ggml_new_tensor_2d(pc, GGML_TYPE_F32, K, 2));
    std::map<ggml_tensor*, V> values;
    const V wg = normal(1, K * I, .04f), wp = normal(2, K * I, .04f);
    for (auto& [n, t] : weights) {
        const std::string s = n.substr(P.size());
        V v = s == ".img_mlp.gate_up.weight" ? cat(wg, wp) : s == ".img_mlp.gate_layer.weight" ? wg : s == ".img_mlp.proj.weight" ? wp : normal((uint32_t)(10 + s.size()), ggml_nelements(t), .04f);
        if (s.find("norm") != std::string::npos) for (float& f : v) f += 1.f;
        values[t] = v;
    }
    LoraModel::filter_t none;
    auto lora = std::make_shared<LoraModel>("t", cpu, cpu, nullptr, 0, VERSION_QWEN_IMAGE_2_1);
    lora->multiplier = 0.7f;
    const int64_t R = 16, r2 = turbo ? 24 : R;
    const float ag = 8.f, ap = turbo ? 36.f : 8.f;
    auto put = [&](const std::string& n, int64_t a, int64_t b, const V& v) { auto t = ggml_new_tensor_2d(pc, GGML_TYPE_F16, a, b); values[t] = v; lora->lora_tensors["lora." + P + ".img_mlp." + n] = t; };
    auto alpha = [&](const std::string& n, float a) { auto t = ggml_new_tensor_1d(pc, GGML_TYPE_F32, 1); lora->scalar_values[t] = a; lora->lora_tensors["lora." + P + ".img_mlp." + n + ".alpha"] = t; };
    const V down = normal(3, K * R, .1f), down2 = turbo ? normal(6, K * r2, .1f) : down, ug = normal(4, R * I, .1f), up = normal(5, r2 * I, .1f);
    if (kind == "joined") {
        put("gate_up.weight.lora_down", K, R, down); put("gate_up.weight.lora_up", R, 2 * I, cat(ug, up)); alpha("gate_up.weight", ag);
    } else if (kind == "apart") {
        put("gate_layer.weight.lora_down", K, R, down); put("gate_layer.weight.lora_up", R, I, ug); alpha("gate_layer.weight", ag);
        put("proj.weight.lora_down", K, r2, down2); put("proj.weight.lora_up", r2, I, up); alpha("proj.weight", ap);
    }
    std::vector<std::shared_ptr<LoraModel>> loras{lora};
    const V d2 = normal(43, K * R, .1f), g2 = normal(44, R * I, .1f), p2 = normal(45, R * I, .1f);
    if (kind == "both") {
        put("gate_up.weight.lora_down", K, R, down); put("gate_up.weight.lora_up", R, 2 * I, cat(ug, up)); alpha("gate_up.weight", ag);
    } else if (kind == "stacked") {
        const V u1 = cat(ug, up), u2 = cat(g2, p2); V u;
        for (int64_t row = 0; row < 2 * I; ++row) { u.insert(u.end(), u1.begin() + row * R, u1.begin() + (row + 1) * R); u.insert(u.end(), u2.begin() + row * R, u2.begin() + (row + 1) * R); }
        put("gate_up.weight.lora_down", K, 2 * R, cat(down, d2)); put("gate_up.weight.lora_up", 2 * R, 2 * I, u); alpha("gate_up.weight", 2 * ag);
    }
    if (kind != "none") { put("out.weight.lora_down", I, R, normal(7, I * R, .1f)); put("out.weight.lora_up", R, K, normal(8, R * K, .1f)); alpha("out.weight", ag); }
    if (kind == "both") {  // put and alpha write into `lora`
        lora = std::make_shared<LoraModel>("t2", cpu, cpu, nullptr, 0, VERSION_QWEN_IMAGE_2_1); lora->multiplier = 0.7f; loras.push_back(lora);
        put("gate_layer.weight.lora_down", K, R, d2); put("gate_layer.weight.lora_up", R, I, g2); alpha("gate_layer.weight", ag);
        put("proj.weight.lora_down", K, R, d2); put("proj.weight.lora_up", R, I, p2); alpha("proj.weight", ag);
    }
    ggml_backend_alloc_ctx_tensors(pc, cpu);
    for (auto& [t, v] : values) {
        std::vector<uint8_t> raw(ggml_nbytes(t));
        if (t->type == GGML_TYPE_F32) memcpy(raw.data(), v.data(), raw.size());
        else ggml_quantize_chunk(t->type, v.data(), raw.data(), 0, ggml_nelements(t) / t->ne[0], t->ne[0], nullptr);
        ggml_backend_tensor_set(t, raw.data(), 0, raw.size());
    }
    ggml_backend_tensor_set(x, normal(20, K * M, 1.f).data(), 0, ggml_nbytes(x));
    for (int i = 0; i < 4; ++i) ggml_backend_tensor_set(mod[i], normal(30 + i, 2 * K, .5f).data(), 0, ggml_nbytes(mod[i]));
    V rope; for (int64_t t = 0; t < M; ++t) for (int64_t j = 0; j < config.head_dim / 2; ++j) { const float a = t * powf(10000.f, -2.f * j / config.head_dim); for (float f : {cosf(a), -sinf(a), sinf(a), cosf(a)}) rope.push_back(f); }
    ggml_backend_tensor_set(pe, rope.data(), 0, ggml_nbytes(pe));
    std::vector<int32_t> order(M); for (int64_t i = 0; i < M; ++i) order[i] = (int32_t)i;
    ggml_backend_tensor_set(idx, order.data(), 0, ggml_nbytes(idx));
    std::set<std::string> names; for (auto& w : weights) names.insert(w.first);
    GGMLRunnerContext ctx;
    ctx.backend = cpu; ctx.ggml_ctx = gc; ctx.flash_attn_enabled = true;
    if (kind != "none") { for (auto& l : loras) l->preprocess_lora_tensors(names); ctx.weight_adapter = std::make_shared<MultiLoraAdapter>(loras); }
    Qwen::QwenImage21Layout layout; layout.segments = {{0, 16, 0, -1}, {16, M, 0, 0}}; layout.prefix_length = 16;
    ggml_tensor* one = ggml_new_tensor_1d(gc, GGML_TYPE_F32, 1); ggml_set_name(one, "ggml_runner_build_in_tensor:one");  // the engine's casts look it up
    ggml_tensor* out;
    if (getenv("MERGED")) {  // the LoRA written into the weights, as a merged launch does it
        auto merged = [&](const char* n) { return lora->get_weight_diff(P + ".img_mlp." + n + ".weight", cpu, gc, weights[P + ".img_mlp." + n + ".weight"]); };
        out = config.fused_mlp ? merged("gate_up") : ggml_concat(gc, merged("gate_layer"), merged("proj"), 1);
        out = ggml_cont(gc, out);
    } else out = ggml_cont(gc, block.forward(&ctx, x, mod, pe, idx, nullptr, layout, {nullptr, nullptr}));
    ggml_cgraph* graph = ggml_new_graph_custom(gc, 4096, false);
    ggml_build_forward_expand(graph, out);
    ggml_backend_alloc_ctx_tensors(gc, cpu);
    const float f1 = 1.f; ggml_backend_tensor_set(one, &f1, 0, 4);
    if (ggml_backend_graph_compute(cpu, graph) != GGML_STATUS_SUCCESS) return 1;
    int concat = 0, plain = 0, swiglu = 0;
    for (int i = 0; i < ggml_graph_n_nodes(graph); ++i) {
        auto n = ggml_graph_node(graph, i);
        concat += n->op == GGML_OP_CONCAT;
        if (n->op == GGML_OP_MUL_MAT_EX) { const int act = ((const int32_t*) n->op_params)[4]; plain += act == GGML_MUL_MAT_EX_NONE; swiglu += act == GGML_MUL_MAT_EX_SWIGLU; }
    }
    V v(ggml_nelements(out)); ggml_backend_tensor_get(out, v.data(), 0, ggml_nbytes(out));
    FILE* f = fopen(argv[4], "wb"); fwrite(v.data(), 4, v.size(), f); fclose(f);
    size_t used = 0, all = 0; for (auto& l : loras) { used += l->applied_lora_tensors.size(); all += l->lora_tensors.size(); }
    printf("used %zu of %zu, concat %d, linears with their LoRA in one op %d, swiglu %d\n", used, all, concat, plain, swiglu);
}
