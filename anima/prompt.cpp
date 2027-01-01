// A typed prompt as the numbers gpu_check's `picture` takes, on the processor alone, with the ggml engine's own code:
//   prompt <model .safetensors> <text model .gguf> <out .safetensors> <size> <seed> <threads> <prompt>
// The text model goes out of memory before the model's six text layers come in, and everything is gone when this program ends, before a GPU is touched.
#include <chrono>
#include <cstdio>
#include <cstring>
#include <fstream>
#include <memory>
#include <string>

#include "conditioning/conditioner.hpp"
#include "core/rng_philox.hpp"
#include "model/diffusion/anima.hpp"
#include "model_manager.h"

static const char* kAdapter = "model.diffusion_model.net.llm_adapter";

// AnimaNet::forward's part before the blocks: the adapter, the words' weights, zeros or a cut up to 512 tokens
struct TextLayers : public GGMLRunner {
    Anima::LLMAdapter net;
    std::vector<float> q_pe, k_pe;
    TextLayers(ggml_backend_t backend, const String2TensorStorage& tensors, std::shared_ptr<RunnerWeightManager> manager)
        : GGMLRunner(backend, manager), net(1024, 1024, 1024, 6, 16) {
        net.init(params_ctx, tensors, kAdapter);
    }
    std::string get_desc() override { return "anima text layers"; }
    void get_param_tensors(std::map<std::string, ggml_tensor*>& tensors) { net.get_param_tensors(tensors, kAdapter); }

    ggml_tensor* positions(std::vector<float>& v, int64_t n) {
        v = Anima::AnimaRunner::gen_1d_rope_pe_vec(n, 64, 10000.f);
        ggml_tensor* t = ggml_new_tensor_4d(compute_ctx, GGML_TYPE_F32, 2, 2, 32, (int64_t)v.size() / (2 * 2 * 32));
        set_backend_tensor_data(t, v.data());
        return t;
    }
    sd::Tensor<float> run(int threads, const SDCondition& c) {
        auto graph = [&]() -> ggml_cgraph* {
            ggml_tensor* source  = make_input(c.c_crossattn);
            ggml_tensor* ids     = make_input(c.c_t5_ids);
            ggml_tensor* weights = make_input(c.c_t5_weights);
            ggml_cgraph* gf      = ggml_new_graph_custom(compute_ctx, 8192, false);
            auto ctx             = get_context();
            ggml_tensor* x       = net.forward(&ctx, source, ids, positions(q_pe, ids->ne[0]), positions(k_pe, source->ne[1]));
            ggml_tensor* w       = ggml_reshape_3d(compute_ctx, weights, 1, ggml_nelements(weights), 1);
            x                    = ggml_mul(compute_ctx, x, ggml_repeat_4d(compute_ctx, w, x->ne[0], x->ne[1], x->ne[2], 1));
            ggml_build_forward_expand(gf, x);
            return gf;
        };
        auto out = GGMLRunner::compute(graph, threads, false);
        return out ? std::move(*out) : sd::Tensor<float>();
    }
};

static long peak_mb() {
    std::ifstream f("/proc/self/status");
    for (std::string l; std::getline(f, l);)
        if (l.rfind("VmHWM:", 0) == 0) return atol(l.c_str() + 6) / 1024;
    return 0;
}
static double since(std::chrono::steady_clock::time_point t) { return std::chrono::duration<double>(std::chrono::steady_clock::now() - t).count(); }
static int stop(const char* why) { printf("STOPPED: %s\n", why); return 1; }

static std::shared_ptr<ModelManager> manager_of(const ModelLoader& loader, int threads) {
    auto m = std::make_shared<ModelManager>();
    m->set_n_threads(threads);
    return m->set_loader(loader) ? m : nullptr;
}

int main(int argc, char** argv) {
    setvbuf(stdout, nullptr, _IOLBF, 0);
    if (argc != 8) return stop("prompt <model> <text model> <out> <size> <seed> <threads> <prompt>");
    const int size = atoi(argv[4]), threads = atoi(argv[6]);
    if (size < 256 || size > 2048 || size % 16 || threads < 1) return stop("the size is 256 to 2048 in steps of 16, and at least one thread");
    ggml_backend_t cpu = sd_backend_cpu_init();
    ModelLoader loader;
    if (!cpu || !loader.init_from_file(argv[1], "model.diffusion_model.") || !loader.init_from_file(argv[2], "text_encoders.llm.")) return stop("a file could not be read");
    loader.convert_tensors_name();
    if (!sd_version_is_anima(loader.get_sd_version())) return stop("this is no Anima model");
    // The file's weights are bf16, and ggml rounds the other side of such a product to bf16 as well, 8 bits of each number: 44 dB. In f16 they lose nothing.
    loader.set_wtype_override(GGML_TYPE_COUNT, "llm_adapter=f16");
    if (getenv("WORDS_F32")) loader.set_wtype_override(GGML_TYPE_F32);  // for a test: everything in 32 bit, to judge the faster ways by
    const auto& tensors = loader.get_tensor_storage_map();
    const auto in_ram   = ModelManager::ResidencyMode::ParamBackend;

    auto t0 = std::chrono::steady_clock::now();
    SDCondition c;
    {
        auto manager = manager_of(loader, threads);
        if (!manager) return stop("the text model");
        AnimaConditioner text(cpu, tensors, manager);
        if (!manager->register_runner_params(ModelComponent::Conditioner, text, in_ram, cpu, cpu) || !manager->validate_registered_tensors()) return stop("the text model's layers");
        ConditionerParams p;
        p.text = argv[7];
        c      = text.get_learned_condition(threads, p);
        if (!manager->unregister_param_tensors(ModelComponent::Conditioner)) return stop("the text model is still in use");  // the manager writes into the model's tensors when it lets go, and without this they go first
    }
    printf("text model: %.2f s, %ld MB peak\n", since(t0), peak_mb());
    if (c.c_crossattn.empty()) return stop("the text model gave nothing");

    t0 = std::chrono::steady_clock::now();
    sd::Tensor<float> x;
    {
        auto manager = manager_of(loader, threads);
        if (!manager) return stop("the text layers");
        TextLayers layers(cpu, tensors, manager);
        if (!manager->register_runner_params(ModelComponent::Diffusion, layers, in_ram, cpu, cpu) || !manager->validate_registered_tensors()) return stop("the model's text layers");
        x = layers.run(threads, c);
        if (!manager->unregister_param_tensors(ModelComponent::Diffusion)) return stop("the text layers are still in use");
    }
    if (x.empty() || x.numel() % 1024) return stop("the text layers gave nothing");
    std::vector<float> text(512 * 1024, 0.f);
    memcpy(text.data(), x.data(), std::min<size_t>(text.size(), x.numel()) * 4);
    for (float v : text)
        if (!std::isfinite(v)) return stop("the text layers gave a number that is none");
    printf("text layers: %.2f s, %ld MB peak, %lld tokens\n", since(t0), peak_mb(), (long long)x.numel() / 1024);

    PhiloxRNG rng;
    rng.manual_seed((uint64_t)strtoull(argv[5], nullptr, 10));
    const int k                     = size / 8;
    const std::vector<float> noise  = rng.randn(16 * k * k);
    const std::string s             = std::to_string(k), a = std::to_string(text.size() * 4), b = std::to_string((text.size() + noise.size()) * 4);
    std::string h = "{\"text\":{\"dtype\":\"F32\",\"shape\":[512,1024],\"data_offsets\":[0," + a + "]},\"noise\":{\"dtype\":\"F32\",\"shape\":[16," + s + "," + s + "],\"data_offsets\":[" + a + "," + b + "]}}";
    h.resize((h.size() + 7) / 8 * 8, ' ');
    const uint64_t n = h.size();
    FILE* f          = fopen(argv[3], "wb");
    bool ok          = f && fwrite(&n, 8, 1, f) == 1 && fwrite(h.data(), 1, n, f) == n && fwrite(text.data(), 4, text.size(), f) == text.size() && fwrite(noise.data(), 4, noise.size(), f) == noise.size();
    if (f && fclose(f)) ok = false;
    if (!ok) return remove(argv[3]), stop("the numbers could not be written");
    ggml_backend_free(cpu);
    printf("DONE\n");
    return 0;
}
