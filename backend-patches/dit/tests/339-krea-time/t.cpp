// dit/339: Krea 2's runner with random weights (5 small blocks), every way a step can differ from the one before. usage: t; a line a step: name, hash of the
// output, parts that make the timestep's vectors (0 when it does not run in parts), outputs handed over, copied. 333's runner stand-ins are used as they are.
#define main main_of_333
#include "../333-cut-handoff/t.cpp"
#undef main
#include "ggml-alloc.h"
#include "model/adapter/lora.hpp"
#include "model/diffusion/krea2.hpp"
int nm_time_parts = 0;  // counted by run.sh's copy of the runner, a part at a time
int main() {
    sd_set_log_callback([](sd_log_level_t l, const char* t, void*) { if (l == SD_LOG_ERROR) fputs(t, stderr); }, nullptr);
    ggml_backend_t cpu = ggml_backend_cpu_init(); ggml_backend_cpu_set_n_threads(cpu, 4);
    auto loaded = std::make_shared<Loaded>();
    const std::string P = "model.diffusion_model";
    Krea2::Krea2Runner run(cpu, {}, P, loaded);
    auto& c = run.config; c.in_channels = c.out_channels = 4; c.features = 256; c.heads = 2; c.kv_heads = 1; c.text_dim = 128; c.text_heads = c.text_kv_heads = 1; c.text_layers = 3; c.layers = 5; c.update_axes_dim();
    run.model = Krea2::Krea2Model(c);
    run.free_params_ctx(); run.alloc_params_ctx(); run.model.init(run.params_ctx, {}, P);
    std::map<std::string, ggml_tensor*> weights; run.model.get_param_tensors(weights, P);
    ggml_backend_alloc_ctx_tensors(run.params_ctx, cpu);
    uint64_t n = 1;
    for (auto& [name, t] : weights) {
        ggml_set_name(t, name.c_str());
        auto v = noise(n++, ggml_nelements(t), 1); const float k = ggml_n_dims(t) > 1 ? 8.5f / sqrtf((float)t->ne[0]) : 1.f;
        for (int64_t i = 0; i < v.numel(); i++) v.data()[i] *= k;
        if (t->type == GGML_TYPE_F32) { ggml_backend_tensor_set(t, v.data(), 0, ggml_nbytes(t)); continue; }
        GGML_ASSERT(t->type == GGML_TYPE_F16);
        std::vector<ggml_fp16_t> f(v.numel()); ggml_fp32_to_fp16_row(v.data(), f.data(), f.size()); ggml_backend_tensor_set(t, f.data(), 0, ggml_nbytes(t));
    }
    run.set_flash_attention_enabled(true);
    auto latent = [](uint64_t s) { auto v = noise(s, 1024, 1); sd::Tensor<float> t(std::vector<int64_t>{16, 16, 4, 1}); memcpy(t.data(), v.data(), 4096); return t; };
    const auto words = noise(7, c.text_dim * c.text_layers, 12);
    const auto& zero = REF_IMAGE_PRESETS.at("krea2_ostris_edit");  // its reference is at timestep 0: a second pair of vectors
    const auto& plain = REF_IMAGE_PRESETS.at("krea2_edit");        // its reference has the picture's
    GGML_ASSERT(zero.force_ref_timestep_zero && !plain.force_ref_timestep_zero);
    ggml_context* lc = ggml_init({1 << 20, nullptr, true});
    auto lora = [&](uint64_t seed) {  // on the vectors' own layers and one of a block
        auto l = std::make_shared<LoraModel>("t", cpu, cpu, nullptr, 0, VERSION_KREA2); l->multiplier = 1.f; std::vector<ggml_tensor*> ts;
        for (const char* w : {".tmlp.0.weight", ".tproj.1.weight", ".blocks.2.attn.wq.weight"}) {
            auto t = weights.at(P + w); auto down = ggml_new_tensor_2d(lc, GGML_TYPE_F16, t->ne[0], 8), up = ggml_new_tensor_2d(lc, GGML_TYPE_F16, 8, t->ne[1]);
            l->lora_tensors["lora." + P + w + ".lora_down"] = down; l->lora_tensors["lora." + P + w + ".lora_up"] = up; ts.push_back(down); ts.push_back(up);
        }
        ggml_backend_alloc_ctx_tensors(lc, cpu);
        for (auto t : ts) { auto v = noise(seed++, ggml_nelements(t), 1); std::vector<ggml_fp16_t> f(v.numel()); ggml_fp32_to_fp16_row(v.data(), f.data(), f.size()); ggml_backend_tensor_set(t, f.data(), 0, ggml_nbytes(t)); }
        std::set<std::string> names; for (auto& w : weights) names.insert(w.first);
        l->preprocess_lora_tensors(names);
        return std::static_pointer_cast<WeightAdapter>(std::make_shared<MultiLoraAdapter>(std::vector<std::shared_ptr<LoraModel>>{l}));
    };
    int bad = 0;
    // one step: the picture so far (the same for every kind, so that they can be compared), its time, and what goes with it
    auto call = [&](const std::string& name, float at, const RefImageParams* edit = nullptr, std::shared_ptr<WeightAdapter> adapter = nullptr) {
        sd::Tensor<float> time(std::vector<int64_t>{1}); time.data()[0] = at; nm_time_parts = 0; run.set_weight_adapter(adapter);
        auto out = edit ? run.compute(4, latent(50), time, words, {latent(90)}, *edit) : run.compute(4, latent(50), time, words);
        if (out.numel() != 1024) { printf("%s FAILED\n", name.c_str()); bad = 2; return; }
        unsigned long long h = 1469598103934665603ull; bool good = true; float top = 0;
        for (int64_t i = 0; i < out.numel(); i++) { uint32_t b; memcpy(&b, out.data() + i, 4); h = (h ^ b) * 1099511628211ull; good = good && std::isfinite(out.data()[i]); top = std::max(top, std::fabs(out.data()[i])); }
        printf("%s %016llx %d %d %d%s\n", name.c_str(), h, nm_time_parts, run.cut_cache_.counts.handed, run.cut_cache_.counts.copied, good && top > 0 ? "" : " BAD-NUMBERS"); fflush(stdout);
    };
    // all in one run of the runner, nothing forgotten in between: another step count is other times, and each thing comes back once more at the end
    auto one = lora(500), two = lora(700);
    for (float at : {1.f, .7f, .4f}) call("picture." + std::to_string(at).substr(0, 4), at);
    for (float at : {1.f, .85f, .5f, .2f}) call("steps." + std::to_string(at).substr(0, 4), at);
    for (float at : {1.f, .7f}) call("zero." + std::to_string(at).substr(0, 4), at, &zero);
    for (float at : {1.f, .7f}) call("plain." + std::to_string(at).substr(0, 4), at, &plain);
    call("lora.one", 1.f, nullptr, one); call("lora.two", 1.f, nullptr, two); call("lora.none", 1.f); call("lora.edit", 1.f, &zero, one); call("lora.one-again", 1.f, nullptr, one);
    run.runner_end();
    return bad;
}
