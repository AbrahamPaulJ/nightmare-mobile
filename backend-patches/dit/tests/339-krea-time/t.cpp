// dit/339: Krea 2's runner with random weights (5 small blocks), three steps of a picture and three of an edit. usage: t; a line a step: name, hash of the
// output, parts that make the timestep's vectors (0 when it does not run in parts), outputs handed over, copied. 333's runner stand-ins are used as they are.
#define main main_of_333
#include "../333-cut-handoff/t.cpp"
#undef main
#include "ggml-alloc.h"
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
    auto zero = REF_IMAGE_PRESETS.at("krea2_ostris_edit"); zero.force_ref_timestep_zero = true;  // the reference at timestep 0: a second pair of vectors
    for (const std::string& kind : {std::string("picture"), std::string("edit")}) {
        for (int s = 0; s < 3; s++) {
            sd::Tensor<float> time(std::vector<int64_t>{1}); time.data()[0] = 1.f - .3f * s; nm_time_parts = 0;
            auto out = kind == "edit" ? run.compute(4, latent(50 + s), time, words, {latent(90)}, zero) : run.compute(4, latent(50 + s), time, words);
            if (out.numel() != 1024) { printf("%s.%d FAILED\n", kind.c_str(), s); return 2; }
            unsigned long long h = 1469598103934665603ull; bool good = true; float top = 0;
            for (int64_t i = 0; i < out.numel(); i++) { uint32_t b; memcpy(&b, out.data() + i, 4); h = (h ^ b) * 1099511628211ull; good = good && std::isfinite(out.data()[i]); top = std::max(top, std::fabs(out.data()[i])); }
            printf("%s.%d %016llx %d %d %d%s\n", kind.c_str(), s, h, nm_time_parts, run.cut_cache_.counts.handed, run.cut_cache_.counts.copied, good && top > 0 ? "" : " BAD-NUMBERS");
            fflush(stdout);
        }
        run.runner_end();
    }
}
