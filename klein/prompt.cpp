// A typed prompt as the numbers klein_check's picture mode takes, on the processor alone, with the ggml engine's own code:
//   klein_prompt <text model .gguf> <out .safetensors> <size> <seed> <threads> <prompt>
// FLUX.2 Klein looks at the text model's state after 9, 18 and 27 of its layers, so the layers after the 27th are never read from the file.
#include <chrono>
#include <cmath>
#include <cstdio>
#include <cstring>
#include <fstream>
#include <memory>
#include <string>

#include "conditioning/conditioner.hpp"
#include "core/rng_philox.hpp"
#include "model_manager.h"

static long peak_mb() {
    std::ifstream f("/proc/self/status");
    for (std::string l; std::getline(f, l);)
        if (l.rfind("VmHWM:", 0) == 0) return atol(l.c_str() + 6) / 1024;
    return 0;
}
static int stop(const char* why) { printf("STOPPED: %s\n", why); return 1; }

int main(int argc, char** argv) {
    setvbuf(stdout, nullptr, _IOLBF, 0);
    if (argc != 7) return stop("klein_prompt <text model> <out> <size> <seed> <threads> <prompt>");
    const int size = atoi(argv[3]), threads = atoi(argv[5]);
    if (size < 256 || size > 2048 || size % 16 || threads < 1) return stop("the size is 256 to 2048 in steps of 16, and at least one thread");
    ggml_backend_t cpu = sd_backend_cpu_init();
    ModelLoader loader;
    if (!cpu || !loader.init_from_file(argv[1], "text_encoders.llm.")) return stop("the text model could not be read");
    loader.convert_tensors_name();
    if (getenv("WORDS_F32")) loader.set_wtype_override(GGML_TYPE_F32);  // for a test: everything in 32 bit, to judge the faster ways by. About 12 GB
    String2TensorStorage tensors;
    int layers = 0, left = 0;
    for (const auto& t : loader.get_tensor_storage_map()) {
        const size_t at = t.first.find(".layers.");
        const int n     = at == std::string::npos ? -1 : atoi(t.first.c_str() + at + 8);
        layers          = std::max(layers, n + 1);
        if (n >= 27) left++;
        else tensors[t.first] = t.second;
    }
    const auto words = tensors.find("text_encoders.llm.model.embed_tokens.weight");
    if (layers != 36 || words == tensors.end() || words->second.ne[0] != 2560) return stop("this is not Qwen3 4B");
    printf("%d of %d layers, %d tensors left out\n", 27, layers, left);

    const auto t0 = std::chrono::steady_clock::now();
    SDCondition c;
    {
        auto manager = std::make_shared<ModelManager>();
        manager->set_n_threads(threads);
        if (!manager->set_loader(loader)) return stop("the text model");
        LLMEmbedder text(cpu, tensors, VERSION_FLUX2_KLEIN, "", false, manager);
        if (!manager->register_runner_params(ModelComponent::Conditioner, text, ModelManager::ResidencyMode::ParamBackend, cpu, cpu) || !manager->validate_registered_tensors())
            return stop("the text model's layers");
        ConditionerParams p;
        p.text = argv[6];
        c      = text.get_learned_condition(threads, p);
        if (!manager->unregister_param_tensors(ModelComponent::Conditioner)) return stop("the text model is still in use");  // before its tensors go: the manager writes into them
    }
    // 512 places always; a longer text is cut there, as the makers do. What a place holds depends on the words before it only.
    const size_t n = 512 * 7680;
    if (c.c_crossattn.empty() || c.c_crossattn.numel() % 7680 || (size_t)c.c_crossattn.numel() < n) return stop("the text model gave something else");
    for (size_t i = 0; i < n; i++)
        if (!std::isfinite(c.c_crossattn.data()[i])) return stop("the text model gave a number that is none");
    printf("text model: %.2f s, %ld MB peak, %lld places\n", std::chrono::duration<double>(std::chrono::steady_clock::now() - t0).count(), peak_mb(), (long long)c.c_crossattn.numel() / 7680);

    PhiloxRNG rng;
    rng.manual_seed((uint64_t)strtoull(argv[4], nullptr, 10));
    const int k                    = size / 16;
    const std::vector<float> noise = rng.randn(128 * k * k);
    const std::string s            = std::to_string(k), a = std::to_string(n * 4), b = std::to_string((n + noise.size()) * 4);
    std::string h = "{\"text\":{\"dtype\":\"F32\",\"shape\":[512,7680],\"data_offsets\":[0," + a + "]},\"noise\":{\"dtype\":\"F32\",\"shape\":[128," + s + "," + s + "],\"data_offsets\":[" + a + "," + b + "]}}";
    h.resize((h.size() + 7) / 8 * 8, ' ');
    const uint64_t m = h.size();
    FILE* f          = fopen(argv[2], "wb");
    bool ok          = f && fwrite(&m, 8, 1, f) == 1 && fwrite(h.data(), 1, m, f) == m && fwrite(c.c_crossattn.data(), 4, n, f) == n && fwrite(noise.data(), 4, noise.size(), f) == noise.size();
    if (f && fclose(f)) ok = false;
    if (!ok) return remove(argv[2]), stop("the numbers could not be written");
    ggml_backend_free(cpu);
    printf("DONE\n");
    return 0;
}
