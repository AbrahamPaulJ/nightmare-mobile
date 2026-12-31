// dit/326: Anima's runner with random weights (28 small blocks and 7 of the control branch, the text adapter at its own size), many calls of one run after
// another. usage: t; a line a call: name, hash of its output, MADE | TAKEN | - (the text), tensors kept, ops in the last piece.
// ONLY=<group,group>: just these runs, each is independent of the others. DUMP=<file>: every output's numbers too (tests/327-anima-empty-rows).
// Compiled with -fno-access-control: it looks into the runner's cache.
#include <cstdio>
#include <cstring>
#include "ggml-alloc.h"
#include "ggml-backend.h"
#include "ggml-cpu.h"
#include "model/adapter/lora.hpp"
#include "model/diffusion/anima.hpp"
using V = std::vector<float>;
static std::string said;
static void on_log(sd_log_level_t level, const char* t, void*) {
    if (level == SD_LOG_ERROR) fputs(t, stderr);
    if (strstr(t, "the text taken from the step before")) said += "TAKEN";
    if (strstr(t, "the text's k and v made")) said += "MADE";
}
static V noise(uint64_t s, size_t n, float scale, float mean = 0) {
    V v(n); s = s * 0x9E3779B97F4A7C15ull + 1;
    for (float& f : v) { s ^= s << 13; s ^= s >> 7; s ^= s << 17; f = mean + scale * ((float)(s >> 40) / 8388608.f - 1.f); }
    return v;
}
static void fill(ggml_tensor* t, const V& v) {
    if (t->type == GGML_TYPE_F32) { ggml_backend_tensor_set(t, v.data(), 0, ggml_nbytes(t)); return; }
    std::vector<ggml_fp16_t> f(v.size()); ggml_fp32_to_fp16_row(v.data(), f.data(), v.size()); ggml_backend_tensor_set(t, f.data(), 0, ggml_nbytes(t));
}
struct Text { sd::Tensor<float> context; sd::Tensor<int32_t> ids; sd::Tensor<float> weights; };
static Text text(uint64_t seed, int64_t n) {
    Text r{sd::Tensor<float>(std::vector<int64_t>{1024, n}), sd::Tensor<int32_t>(std::vector<int64_t>{n}), sd::Tensor<float>(std::vector<int64_t>{n})};
    V v = noise(seed, 1024 * n, 1.f); memcpy(r.context.data(), v.data(), v.size() * 4);
    for (int64_t i = 0; i < n; i++) { r.ids.data()[i] = (int32_t)((seed * 7919 + i * 131) % 32000); r.weights.data()[i] = 1.f; }
    return r;
}
// The runner refuses a graph with weights when nobody manages them: here they are always loaded.
struct Loaded : DeviceResidencyManager {
    using P = std::vector<ggml_tensor*>;
    bool segmented_compute_enabled() const override { return true; }
    bool prefetch_enabled() const override { return false; }
    void set_workspace_reclaimer(uintptr_t, std::function<bool()>) override {}
    void remove_runtime_owner(uintptr_t) override {}
    bool fits_compute_backend_capacity(const DeviceMemoryRequest&, const P&) const override { return true; }
    bool assign_compute_backend(const P&, ggml_backend_t) override { return true; }
    bool prepare_params(const P&) override { return true; }
    void release_compute_backend_params(const P&) override {}
    void evict_compute_backend_params(const P&) override {}
    WeightResidencyInfo inspect_compute_backend_params(const P&) const override { return {}; }
    void update_runtime_residency(uintptr_t, ggml_backend_t, size_t) override {}
    bool ensure_compute_backend_capacity(const DeviceMemoryRequest&, const P&, const std::vector<P>&, const P&) override { return true; }
    WeightPrefetchResult prefetch_params(uintptr_t, const P&) override { return {}; }
    bool activate_prefetched_params(uintptr_t, const P&) override { return true; }
    void clear_prefetched_params(uintptr_t) override {}
};
int main() {
    sd_set_log_callback(on_log, nullptr);
    ggml_backend_t cpu = ggml_backend_cpu_init(); ggml_backend_cpu_set_n_threads(cpu, 4);
    auto loaded = std::make_shared<Loaded>();
    Anima::AnimaRunner run(cpu, {}, "model.diffusion_model", loaded);
    run.config.hidden_size = 256; run.config.num_heads = 2; run.config.control_layers = 7;
    run.net = Anima::AnimaNet(run.config);
    run.free_params_ctx(); run.alloc_params_ctx();
    const std::string P = "model.diffusion_model.net"; run.net.init(run.params_ctx, {}, P);
    std::map<std::string, ggml_tensor*> weights; run.net.get_param_tensors(weights, P);
    ggml_backend_alloc_ctx_tensors(run.params_ctx, cpu);
    uint64_t n = 1;
    for (auto& [name, t] : weights) {
        const bool norm = name.find("norm") != std::string::npos;
        fill(t, noise(n++, ggml_nelements(t), norm ? .2f : 1.7f / sqrtf((float)t->ne[0]), norm ? 1.f : 0.f));
    }
    run.set_flash_attention_enabled(true);
    ggml_context* lc = ggml_init({1 << 20, nullptr, true});
    // a LoRA on what is kept alone: k and v of two blocks, and a layer of the adapter
    auto lora = [&](uint64_t seed, float strength) {
        auto l = std::make_shared<LoraModel>("t", cpu, cpu, nullptr, 0, VERSION_ANIMA); l->multiplier = strength; std::vector<ggml_tensor*> ts;
        for (const char* w : {".blocks.0.cross_attn.k_proj.weight", ".blocks.5.cross_attn.v_proj.weight", ".llm_adapter.blocks.2.self_attn.q_proj.weight"}) {
            auto t = weights.at(P + w); auto down = ggml_new_tensor_2d(lc, GGML_TYPE_F16, t->ne[0], 8), up = ggml_new_tensor_2d(lc, GGML_TYPE_F16, 8, t->ne[1]);
            l->lora_tensors["lora." + P + w + ".lora_down"] = down; l->lora_tensors["lora." + P + w + ".lora_up"] = up; ts.push_back(down); ts.push_back(up);
        }
        ggml_backend_alloc_ctx_tensors(lc, cpu);
        for (auto t : ts) fill(t, noise(seed++, ggml_nelements(t), .3f));
        std::set<std::string> names; for (auto& w : weights) names.insert(w.first);
        l->preprocess_lora_tensors(names);
        return std::static_pointer_cast<WeightAdapter>(std::make_shared<MultiLoraAdapter>(std::vector<std::shared_ptr<LoraModel>>{l}));
    };
    sd::Tensor<float> picture(std::vector<int64_t>{16, 16, 16, 1}); { V v = noise(99, 4096, 1.f); memcpy(picture.data(), v.data(), v.size() * 4); }
    int step = 0, bad = 0;
    const std::string only = getenv("ONLY") ? "," + std::string(getenv("ONLY")) + "," : "";
    auto call = [&](const std::string& name, const Text& t, std::shared_ptr<WeightAdapter> a = nullptr, bool control = false) {
        if (!only.empty() && only.find("," + name.substr(0, name.find('.')) + ",") == std::string::npos) return;
        sd::Tensor<float> x(std::vector<int64_t>{16, 16, 16, 1}), time(std::vector<int64_t>{1});
        V v = noise(1000 + step, 4096, 1.f); memcpy(x.data(), v.data(), v.size() * 4); time.data()[0] = 1.f - .07f * (step % 10); step++;
        run.set_weight_adapter(a); run.control = control ? &picture : nullptr; run.control_strength = 1.f; said.clear();
        auto out = run.compute(4, x, time, t.context, t.ids, t.weights);
        if (out.numel() != 4096) { printf("%s FAILED\n", name.c_str()); bad = 1; return; }
        unsigned long long h = 1469598103934665603ull; bool finite = true;
        for (int64_t i = 0; i < out.numel(); i++) { uint32_t b; memcpy(&b, out.data() + i, 4); h = (h ^ b) * 1099511628211ull; finite = finite && std::isfinite(out.data()[i]); }
        if (const char* f = getenv("DUMP")) { static FILE* o = fopen(f, "wb"); fwrite(out.data(), 4, 4096, o); fflush(o); }
        const auto& last = run.graph_cut_plan_cache_.graph_cut_plans.front().segments.back();
        printf("%s %016llx %s %d %d%s\n", name.c_str(), h, said.empty() ? "-" : said.c_str(), (int)run.cache_.committed_.size(), (int)last.internal_node_indices.size(), finite ? "" : " NOT-A-NUMBER");
        fflush(stdout);
    };
    auto end = [&] { run.runner_end(); step = 0; };
    const Text A = text(1, 20), B = text(2, 30), C = text(3, 20);
    Text words = A, ids = A, loud = A; words.context.data()[777] += .5f; ids.ids.data()[3] += 1; loud.weights.data()[3] = 1.3f;
    // two of a kind in one run, twice: the second pair must be each its own. The same step number gives the same picture, so a and b are compared too.
    auto pair = [&](const std::string& name, const Text& a, const Text& b, std::shared_ptr<WeightAdapter> la = nullptr, std::shared_ptr<WeightAdapter> lb = nullptr) {
        call(name + ".a1", a, la); step--; call(name + ".b1", b, lb); call(name + ".a2", a, la); step--; call(name + ".b2", b, lb); call(name + ".a3", a, la); end();
    };
    call("plain.1", A); call("plain.2", A); call("plain.3", A); end();
    pair("prompt", A, B); pair("word", A, words); pair("id", A, ids); pair("weight", A, loud);
    auto one = lora(500, 1.f), half = lora(500, .5f), other = lora(700, 1.f);
    pair("lora", A, A, nullptr, one); pair("strength", A, A, one, half); pair("loras", A, A, one, other);  // as SnapRef: two sets, in turns
    call("freed.1", A, lora(500, 1.f)); call("freed.2", A, lora(700, 1.f)); call("freed.3", A, lora(500, .5f)); end();
    for (int i = 0; i < 2; i++) { call("three.a" + std::to_string(i), A); call("three.b" + std::to_string(i), B); call("three.c" + std::to_string(i), C); } end();
    call("control.1", A, nullptr, true); call("control.2", A, nullptr, true); call("control.off", A); call("control.on", A, nullptr, true); end();
    call("late.1", A); call("late.2", A, nullptr, true); call("late.3", A, nullptr, true); end();
    call("before.1", A); call("before.2", A); end();
    auto k = weights.at(P + ".blocks.0.cross_attn.k_proj.weight"); fill(k, noise(4711, ggml_nelements(k), 1.7f / 32));  // a LoRA written into the weights
    call("merged.1", A); call("merged.2", A); end();
    return bad;
}
