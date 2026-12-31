// One double and one single block of FLUX.2 Klein 4B with made-up 8-bit weights, through the engine's own graph, once on the processor and once on the GPU.
// klein_check cpu <out> <side> | gpu <the processor's out> <side>
#include <chrono>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <random>
#include <thread>
#include "ggml-alloc.h"
#include "ggml-backend.h"
#include "ggml-cpu.h"
#ifdef NM_OPENCL
#include "ggml-opencl.h"
#endif
#include "model/diffusion/flux.hpp"

static double now() { return std::chrono::duration<double>(std::chrono::steady_clock::now().time_since_epoch()).count(); }
static void say(ggml_log_level level, const char* text, void*) {
    static bool more = false;  // a continued line belongs to the one before
    const bool keep = level == GGML_LOG_LEVEL_CONT ? more : level >= GGML_LOG_LEVEL_WARN || strstr(text, "one program per kernel") || strstr(text, "driver version") || strstr(text, "compiling");
    more = keep;
    if (keep) printf("%s", text);
}

int main(int argc, char** argv) {
    setvbuf(stdout, nullptr, _IOLBF, 0);
    if (argc < 4) return 2;
    const bool gpu = !strcmp(argv[1], "gpu");
    const int side = atoi(argv[3]) / 16, txt = 512;
    ggml_log_set(say, nullptr);
    double t = now();
    ggml_backend_t be = nullptr;
#ifdef NM_OPENCL
    if (gpu) be = ggml_backend_opencl_init();
#endif
    if (gpu && be) printf("GPU programs ready: %.1f s\n", now() - t);
    if (gpu && !be) {
        if (!getenv("NM_CPU_AS_GPU")) { printf("The GPU part did not start.\n"); return 4; }
        be = ggml_backend_cpu_init();
    }
    if (!be) { be = ggml_backend_cpu_init(); ggml_backend_cpu_set_n_threads(be, std::max(2, std::min(6, (int) std::thread::hardware_concurrency() - 2))); }
    ggml_backend_buffer_type_t buft = ggml_backend_get_default_buffer_type(be);

    Flux::FluxConfig c = Flux::FluxConfig::detect_from_weights({}, "", VERSION_FLUX2_KLEIN);
    c.hidden_size = 3072; c.num_heads = 24; c.context_in_dim = 7680; c.depth = 1; c.depth_single_blocks = 1; c.guidance_embed = false;
    String2TensorStorage types;
    {   // every plain weight in 8 bit, as in the file the app downloads
        ggml_context* names = ggml_init({4 << 20, nullptr, true});
        Flux::Flux probe(c); probe.init(names, {}, "");
        std::map<std::string, ggml_tensor*> w; probe.get_param_tensors(w, "");
        for (auto& [n, x] : w) if (ggml_n_dims(x) == 2) types[n] = TensorStorage(n, GGML_TYPE_Q8_0, x->ne, 2, 0);
        ggml_free(names);
    }
    ggml_context* pc = ggml_init({4 << 20, nullptr, true});
    Flux::Flux flux(c); flux.init(pc, types, "");
    std::map<std::string, ggml_tensor*> weights; flux.get_param_tensors(weights, "");
    ggml_tensor* x    = ggml_new_tensor_4d(pc, GGML_TYPE_F32, side, side, 128, 1);
    ggml_tensor* text = ggml_new_tensor_3d(pc, GGML_TYPE_F32, 7680, txt, 1);
    ggml_tensor* time = ggml_new_tensor_1d(pc, GGML_TYPE_F32, 1);
    ggml_tensor* pe   = ggml_new_tensor_4d(pc, GGML_TYPE_F32, 2, 2, c.axes_dim_sum / 2, side * side + txt);
    t = now();
    ggml_backend_buffer_t held = ggml_backend_alloc_ctx_tensors(pc, be);
    if (!held) { printf("Not enough GPU memory for the weights.\n"); return 5; }
    ggml_backend_buffer_set_usage(held, GGML_BACKEND_BUFFER_USAGE_WEIGHTS);
    size_t eight = 0, all = 0;
    std::vector<float> row; std::vector<uint8_t> q;
    for (auto& [n, w] : weights) {
        std::mt19937 rng(std::hash<std::string>{}(n) & 0xffffffff);  // the same numbers in both runs, whatever the order
        std::normal_distribution<float> normal;
        const bool norm = n.find("norm") != std::string::npos;
        const float s = norm ? 0.1f : 1.f / sqrtf((float) w->ne[0]);
        std::vector<float> pool(1 << 16); for (float& f : pool) f = (norm ? 1.f : 0.f) + s * normal(rng);
        row.resize(w->ne[0]); q.resize(ggml_nbytes(w));
        const size_t rs = ggml_row_size(w->type, w->ne[0]);
        for (int64_t r = 0; r < ggml_nrows(w); ++r) {
            size_t at = rng();
            for (float& f : row) f = pool[at++ & 0xffff];
            if (w->type == GGML_TYPE_F32) memcpy(q.data() + r * rs, row.data(), rs);
            else ggml_quantize_chunk(w->type, row.data(), q.data() + r * rs, 0, 1, w->ne[0], nullptr);
        }
        ggml_backend_tensor_set(w, q.data(), 0, q.size());
        all += q.size(); if (w->type == GGML_TYPE_Q8_0) eight += q.size();
    }
    auto fill = [&](ggml_tensor* w, uint32_t seed) {
        std::mt19937 rng(seed); std::normal_distribution<float> normal;
        std::vector<float> v(ggml_nelements(w)); for (float& f : v) f = normal(rng);
        ggml_backend_tensor_set(w, v.data(), 0, ggml_nbytes(w));
    };
    fill(x, 1); fill(text, 2);
    const float at = 0.75f; ggml_backend_tensor_set(time, &at, 0, 4);
    std::vector<float> rope = Rope::gen_flux_pe(side, side, 1, 1, txt, {3}, {}, Rope::RefIndexMode::INCREASE, 10.f, c.theta, false, false, c.axes_dim, false);
    if (rope.size() != (size_t) ggml_nelements(pe)) { printf("positions: %zu values, %lld wanted\n", rope.size(), (long long) ggml_nelements(pe)); return 2; }
    ggml_backend_tensor_set(pe, rope.data(), 0, ggml_nbytes(pe));
    printf("weights: %zu MB, %zu of them in 8 bit, %.1f s\n", all >> 20, eight >> 20, now() - t);

    ggml_context* gc = ggml_init({64 << 20, nullptr, true});
    GGMLRunnerContext rc; rc.backend = be; rc.ggml_ctx = gc; rc.flash_attn_enabled = true;
    ggml_tensor* out = flux.forward(&rc, x, time, text, nullptr, nullptr, nullptr, pe);
    ggml_cgraph* graph = ggml_new_graph_custom(gc, 4096, false);
    ggml_build_forward_expand(graph, out);
    int flash = 0, refused = 0;
    for (int i = 0; i < ggml_graph_n_nodes(graph); ++i) {
        ggml_tensor* n = ggml_graph_node(graph, i); flash += n->op == GGML_OP_FLASH_ATTN_EXT;
        if (!ggml_backend_supports_op(be, n)) { ++refused; printf("The GPU refuses %s (%s), sizes %lld %lld %lld\n", ggml_op_desc(n), n->name, (long long) n->ne[0], (long long) n->ne[1], (long long) n->ne[2]); }
    }
    printf("%d steps in the graph, flash attention in %d of 2 blocks\n", ggml_graph_n_nodes(graph), flash);
    if (refused) return 4;
    ggml_gallocr_t ga = ggml_gallocr_new(buft);
    if (!ggml_gallocr_alloc_graph(ga, graph)) { printf("Not enough GPU memory for the graph.\n"); return 5; }
    printf("memory between the steps: %zu MB\n", ggml_gallocr_get_buffer_size(ga, 0) >> 20);
    std::vector<float> v(ggml_nelements(out));
    for (int pass = 0; pass < (gpu ? 3 : 1); ++pass) {
        t = now();
        if (ggml_backend_graph_compute(be, graph) != GGML_STATUS_SUCCESS) { printf("The run failed.\n"); return 4; }
        ggml_backend_tensor_get(out, v.data(), 0, ggml_nbytes(out));
        printf("one pass of 2 blocks at %d: %.0f ms\n", side * 16, 1000 * (now() - t));
    }
    if (!gpu) { FILE* f = fopen(argv[2], "wb"); if (!f) return 2; fwrite(v.data(), 4, v.size(), f); fclose(f); printf("DONE\n"); return 0; }
    std::vector<float> ref(v.size()); FILE* f = fopen(argv[2], "rb");
    if (!f || fread(ref.data(), 4, ref.size(), f) != ref.size()) { printf("the processor's answer is missing\n"); return 2; }
    fclose(f);
    auto db = [&](size_t shift) { double e = 0, p = 0; for (size_t i = 0; i < v.size(); ++i) { const double r = ref[(i + shift) % v.size()], d = v[i] - r; e += d * d; p += r * r; } return 10 * log10(p / std::max(e, 1e-30)); };
    int odd = 0; for (float a : v) odd += !std::isfinite(a);
    const double d = db(0);
    printf("against the processor: %.1f dB (the wrong place: %.1f dB), %d numbers not finite\n", d, db(1), odd);
    printf("the GPU's answer is %s\n", d > 25 && !odd ? "RIGHT" : "WRONG");
    printf("DONE\n");
    return 0;
}
