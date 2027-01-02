// dit/349: MiniMax H3's sound generator (BigVGAN) with random weights on the processor. usage: t <latent steps, 40 a second; 0 = one activation alone> <threads> <out.bin> [ops]
// ops: every node by itself, the time by kind. NM_AUDIO_FUSED=1: the activation as one step.
#include <chrono>
#include <cstdio>
#include <random>
#include "ggml-alloc.h"
#include "ggml-backend.h"
#include "ggml-cpu.h"
#include "ggml-impl.h"
#include "model/vae/minimax_h3_audio_vae.hpp"

int main(int argc, char** argv) {
    const int64_t T = atoi(argv[1]);
    ggml_backend_t cpu = ggml_backend_cpu_init();
    ggml_backend_cpu_set_n_threads(cpu, atoi(argv[2]));
    ggml_context* pc = ggml_init({16 << 20, nullptr, true});
    ggml_context* gc = ggml_init({64 << 20, nullptr, true});
    MiniMaxH3::BigVGAN net;
    net.init(pc);
    std::map<std::string, ggml_tensor*> weights;
    net.get_param_tensors(weights, "d");
    auto x = ggml_new_tensor_3d(pc, GGML_TYPE_F32, T ? T : 1, 2048, 1);
    ggml_backend_alloc_ctx_tensors(pc, cpu);
    std::mt19937 rng(7);
    std::normal_distribution<float> normal;
    auto put = [&](ggml_tensor* t, const std::vector<float>& v) {
        if (t->type == GGML_TYPE_F16) {
            std::vector<ggml_fp16_t> h(v.size());
            ggml_fp32_to_fp16_row(v.data(), h.data(), v.size());
            ggml_backend_tensor_set(t, h.data(), 0, ggml_nbytes(t));
        } else {
            ggml_backend_tensor_set(t, v.data(), 0, ggml_nbytes(t));
        }
    };
    // filters without symmetry, so that a mirrored one shows; their sums near 2 and 1 as the real ones have; the network's weights small enough that nothing clips
    auto values = [&](const std::string& name, const ggml_tensor* w) {
        std::vector<float> v(ggml_nelements(w));
        const bool filter = name.find("filter") != std::string::npos, log = name.find("alpha") != std::string::npos || name.find("beta") != std::string::npos;
        const bool turned = name.find(".ups.") != std::string::npos;  // [kernel, out, in]
        const float s     = ggml_n_dims(w) < 2 ? 0.05f : 0.4f / sqrtf((float)w->ne[0] * (turned ? w->ne[2] : w->ne[1]));
        float sum = 0;
        for (size_t i = 0; i < v.size(); ++i) sum += v[i] = filter ? exp(-0.3f * (i - 4.5f) * (i - 4.5f)) + 0.02f * i : log ? 0.3f * normal(rng) : s * normal(rng);
        if (filter) for (float& f : v) f *= (name.find("upsample") != std::string::npos ? 2.f : 1.f) / sum;
        return v;
    };
    for (auto& [name, w] : weights) put(w, values(name, w));
    std::vector<float> v(ggml_nelements(x));
    for (float& f : v) f = normal(rng);
    put(x, v);
    GGMLRunnerContext ctx;
    ctx.backend = cpu; ctx.ggml_ctx = gc; ctx.flash_attn_enabled = true;
    auto one = ggml_new_tensor_1d(gc, GGML_TYPE_F32, 1);  // what the engine's runner puts into every graph: its constants are made from it
    ggml_set_name(one, "ggml_runner_build_in_tensor:one");
    auto ob = ggml_backend_alloc_buffer(cpu, 64);
    ggml_backend_tensor_alloc(ob, one, ggml_backend_buffer_get_base(ob));
    put(one, {1.f});
    auto out = net.forward(&ctx, x);
    // one activation alone, 64 channels of 777 samples: the exact comparison
    if (T == 0) {
        auto oc = ggml_init({4 << 20, nullptr, true});
        LTXV::Activation1D act(64);
        act.init(oc);
        std::map<std::string, ggml_tensor*> aw;
        act.get_param_tensors(aw, "a");
        auto ax = ggml_new_tensor_3d(oc, GGML_TYPE_F32, 777, 64, 1);
        ggml_backend_alloc_ctx_tensors(oc, cpu);
        for (auto& [name, w] : aw) put(w, values(name, w));
        std::vector<float> av(ggml_nelements(ax));
        for (float& f : av) f = 2.f * normal(rng);
        put(ax, av);
        out = act.forward(&ctx, ax);
    }
    auto g   = ggml_new_graph_custom(gc, 65536, false);
    ggml_build_forward_expand(g, out);
    auto galloc = ggml_gallocr_new(ggml_backend_cpu_buffer_type());
    if (!ggml_gallocr_alloc_graph(galloc, g)) return 1;
    if (T) put(x, v);
    auto now = [] { return std::chrono::duration<double>(std::chrono::steady_clock::now().time_since_epoch()).count(); };
    const int n = ggml_graph_n_nodes(g);
    if (argc > 4) {
        std::map<std::string, std::pair<double, int>> by;
        for (int i = 0; i < n; ++i) {
            auto one = ggml_graph_view(g, i, i + 1);
            const double t0 = now();
            ggml_backend_graph_compute(cpu, &one);
            auto node = ggml_graph_node(g, i);
            auto& b   = by[std::string(ggml_op_name(node->op)) + (node->op == GGML_OP_MUL_MAT ? node->src[0]->ne[0] > 12 ? " convolution" : " filter" : "")];
            b.first += now() - t0; b.second++;
        }
        std::vector<std::pair<double, std::string>> o; double sum = 0;
        for (auto& [k, b] : by) { o.push_back({b.first, k + " x" + std::to_string(b.second)}); sum += b.first; }
        std::sort(o.rbegin(), o.rend());
        for (auto& [s, k] : o) if (s > sum * .005) printf("  %6.3f s %5.1f %%  %s\n", s, 100 * s / sum, k.c_str());
    }
    const double t0 = now();
    if (ggml_backend_graph_compute(cpu, g) != GGML_STATUS_SUCCESS) return 1;
    int custom = 0; for (int i = 0; i < n; ++i) custom += ggml_graph_node(g, i)->op == GGML_OP_CUSTOM;
    printf("seconds %.3f nodes %d custom %d memory %zu\n", now() - t0, n, custom, ggml_gallocr_get_buffer_size(galloc, 0) >> 20);
    std::vector<float> r(ggml_nelements(out));
    ggml_backend_tensor_get(out, r.data(), 0, ggml_nbytes(out));
    FILE* f = fopen(argv[3], "wb"); fwrite(r.data(), 4, r.size(), f); fclose(f);
}
