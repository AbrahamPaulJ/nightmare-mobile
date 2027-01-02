// dit/340: the runners of Wan and Qwen Image 2.1 with random weights (5 small blocks), every way a step can differ from the one before.
// usage: t wan|qwen; a line a step: name, hash of the output, parts that make the timestep's values (0 when it does not run in parts), outputs handed
// over, copied. 333's runner stand-ins are used as they are.
#define main main_of_333
#include "../333-cut-handoff/t.cpp"
#undef main
#include "ggml-alloc.h"
#include "model/adapter/lora.hpp"
#include "model/diffusion/qwen_image_2_1.hpp"
#include "model/diffusion/wan.hpp"
int nm_time_parts = 0;  // counted by run.sh's copy of the runner, a part at a time
static const std::string P = "model.diffusion_model";
using Names = std::vector<std::string>;
using Step  = std::function<sd::Tensor<float>(const std::string& kind, const sd::Tensor<float>& time)>;
static sd::Tensor<float> shaped(uint64_t seed, std::vector<int64_t> shape) {
    sd::Tensor<float> t(shape); auto v = noise(seed, t.numel(), 1); memcpy(t.data(), v.data(), t.numel() * 4); return t;
}
static void fill(ggml_tensor* t, uint64_t seed, float k) {
    auto v = noise(seed, ggml_nelements(t), 1); for (int64_t i = 0; i < v.numel(); i++) v.data()[i] *= k;
    if (t->type == GGML_TYPE_F32) { ggml_backend_tensor_set(t, v.data(), 0, ggml_nbytes(t)); return; }
    GGML_ASSERT(t->type == GGML_TYPE_F16);
    std::vector<ggml_fp16_t> f(v.numel()); ggml_fp32_to_fp16_row(v.data(), f.data(), f.size()); ggml_backend_tensor_set(t, f.data(), 0, ggml_nbytes(t));
}
template <typename Model>
static std::map<std::string, ggml_tensor*> weigh(DiffusionModelRunner& run, Model& model, ggml_backend_t cpu) {
    run.free_params_ctx(); run.alloc_params_ctx(); model.init(run.params_ctx, {}, P);
    std::map<std::string, ggml_tensor*> weights; model.get_param_tensors(weights, P); ggml_backend_alloc_ctx_tensors(run.params_ctx, cpu);
    uint64_t n = 1; for (auto& [name, t] : weights) { ggml_set_name(t, name.c_str()); fill(t, n++, ggml_n_dims(t) > 1 ? 8.5f / sqrtf((float)t->ne[0]) : 1.f); }
    run.set_flash_attention_enabled(true);
    return weights;
}
// every step in one run of the runner, nothing forgotten in between: another step count is other times, and each thing comes back once more at the end
static int all(DiffusionModelRunner& run, const std::map<std::string, ggml_tensor*>& weights, ggml_backend_t cpu, SDVersion version, const Names& on, const Step& step) {
    ggml_context* lc = ggml_init({1 << 20, nullptr, true}); int bad = 0;
    auto lora = [&](uint64_t seed) {  // on the values' own layers and one of a block
        auto l = std::make_shared<LoraModel>("t", cpu, cpu, nullptr, 0, version); l->multiplier = 1.f; std::vector<ggml_tensor*> ts;
        for (auto& w : on) {
            auto t = weights.at(P + w); auto down = ggml_new_tensor_2d(lc, GGML_TYPE_F16, t->ne[0], 8), up = ggml_new_tensor_2d(lc, GGML_TYPE_F16, 8, t->ne[1]);
            l->lora_tensors["lora." + P + w + ".lora_down"] = down; l->lora_tensors["lora." + P + w + ".lora_up"] = up; ts.push_back(down); ts.push_back(up);
        }
        ggml_backend_alloc_ctx_tensors(lc, cpu); for (auto t : ts) fill(t, seed++, 1.f);
        std::set<std::string> names; for (auto& w : weights) names.insert(w.first);
        l->preprocess_lora_tensors(names);
        return std::static_pointer_cast<WeightAdapter>(std::make_shared<MultiLoraAdapter>(std::vector<std::shared_ptr<LoraModel>>{l}));
    };
    auto call = [&](const std::string& name, float at, std::shared_ptr<WeightAdapter> adapter = nullptr, std::string kind = "") {
        if (kind.empty()) kind = name.substr(0, name.find('.'));
        sd::Tensor<float> time(std::vector<int64_t>{1}); time.data()[0] = at * 1000.f; nm_time_parts = 0; run.set_weight_adapter(adapter);
        auto out = step(kind, time);
        if (out.empty()) { printf("%s FAILED\n", name.c_str()); bad = 2; return; }
        unsigned long long h = 1469598103934665603ull; bool good = true; float top = 0;
        for (int64_t i = 0; i < out.numel(); i++) { uint32_t b; memcpy(&b, out.data() + i, 4); h = (h ^ b) * 1099511628211ull; good = good && std::isfinite(out.data()[i]); top = std::max(top, std::fabs(out.data()[i])); }
        printf("%s %016llx %d %d %d%s\n", name.c_str(), h, nm_time_parts, run.cut_cache_.counts.handed, run.cut_cache_.counts.copied, good && top > 0 ? "" : " BAD-NUMBERS"); fflush(stdout);
    };
    auto one = lora(500), two = lora(700);
    for (float at : {1.f, .7f, .4f}) call("plain." + std::to_string(at).substr(0, 4), at);
    for (float at : {1.f, .85f, .5f, .2f}) call("steps." + std::to_string(at).substr(0, 4), at);
    for (float at : {1.f, .7f, 0.f}) call("image." + std::to_string(at).substr(0, 4), at);
    call("lora.one", 1.f, one, "plain"); call("lora.two", 1.f, two, "plain"); call("lora.none", 1.f, nullptr, "plain"); call("lora.image", 1.f, one, "image"); call("lora.one-again", 1.f, one, "plain");
    run.runner_end();
    return bad;
}
int main(int argc, char** argv) {
    sd_set_log_callback([](sd_log_level_t l, const char* t, void*) { if (l == SD_LOG_ERROR) fputs(t, stderr); }, nullptr);
    ggml_backend_t cpu = ggml_backend_cpu_init(); ggml_backend_cpu_set_n_threads(cpu, 4); auto loaded = std::make_shared<Loaded>();
    const std::string which = argc > 1 ? argv[1] : "";
    if (which == "wan") {
        String2TensorStorage names; names[P + ".blocks.29.modulation"] = TensorStorage();  // the runner takes 30 or 40 blocks only; the small model comes after
        WAN::WanRunner run(cpu, names, P, VERSION_WAN2_2_TI2V, loaded);
        auto& c = run.config; c.in_dim = c.out_dim = 4; c.dim = 256; c.ffn_dim = 512; c.num_heads = 2; c.text_dim = 128; c.num_layers = 5;
        run.wan = WAN::Wan(c); auto weights = weigh(run, run.wan, cpu);
        const auto x = shaped(50, {16, 16, 3, 4}), words = shaped(7, {128, 12});
        return all(run, weights, cpu, VERSION_WAN2_2_TI2V, {".time_embedding.0.weight", ".time_projection.1.weight", ".blocks.2.self_attn.q.weight"}, [&](const std::string& kind, const sd::Tensor<float>& time) {
            if (kind != "image") return run.compute(4, x, time, words);
            sd::Tensor<float> both(std::vector<int64_t>{2}); both.data()[0] = 0.f; both.data()[1] = time.data()[0];  // a start image: its frame at 0, the others at t
            return run.compute(4, x, both, words);
        });
    }
    if (which != "qwen") { fputs("which model?\n", stderr); return 1; }
    Qwen::QwenImage21Runner run(cpu, {}, P, loaded);
    auto& c = run.config; c.in_channels = c.out_channels = 4; c.hidden_size = 256; c.context_dim = 128; c.intermediate_size = 512; c.num_layers = 5;
    run.model = Qwen::QwenImage21Model(c); auto weights = weigh(run, run.model, cpu);
    const auto x = shaped(50, {16, 16, 4, 1}), words = shaped(7, {128, 12}), more = shaped(8, {128, 32}); const std::vector<sd::Tensor<float>> photo{shaped(90, {8, 8, 4, 1})};
    sd::Tensor<int32_t> slots(std::vector<int64_t>{32}); for (int i = 0; i < 32; i++) slots.data()[i] = i >= 8 && i < 24 ? 1 : 0;  // 16 places in the text for 64 picture tokens
    return all(run, weights, cpu, VERSION_QWEN_IMAGE_2_1, {".time_text_embed.timestep_embedder.linear_1.weight", ".modulation.1.weight", ".transformer_blocks.2.attn.to_q.weight"}, [&](const std::string& kind, const sd::Tensor<float>& time) {
        DiffusionParams p; p.x = &x; p.timesteps = &time; p.context = &words; p.extra = QwenImage21DiffusionExtra{};
        if (kind == "image") { p.context = &more; p.ref_latents = &photo; p.ref_image_params.pass_to_dit = true; p.extra = QwenImage21DiffusionExtra{&slots}; }
        return run.compute(4, p);
    });
}
