// dit/260: the real Qwen Image 2.1 runner with random weights on the CPU, steps with the kept prefix against whole steps.
// usage: t; exit 0 = all hold. Built a second time from a broken copy of the header, where it must exit 1 (run.sh).
#include <cstdio>
#include <random>
#include "ggml-alloc.h"
#include "stable-diffusion.h"
#include "ggml-backend.h"
#include "ggml-cpu.h"
#include "model/diffusion/qwen_image_2_1.hpp"

using F = sd::Tensor<float>;
static std::mt19937 rng(7);
static void noise(float* v, int64_t n, float scale, float mean = 0.f) {
    std::normal_distribution<float> normal;
    for (int64_t i = 0; i < n; ++i) v[i] = mean + scale * normal(rng);
}
static F random_tensor(std::vector<int64_t> shape) {
    F t(shape);
    noise(t.data(), t.numel(), 1.f);
    return t;
}

struct Runner : public Qwen::QwenImage21Runner {
    ggml_backend_buffer_t buffer;
    Runner(ggml_backend_t cpu, const String2TensorStorage& weights) : QwenImage21Runner(cpu, weights, "m") {
        buffer = ggml_backend_alloc_ctx_tensors(params_ctx, cpu);
        std::map<std::string, ggml_tensor*> all;
        QwenImage21Runner::get_param_tensors(all, "m");
        for (auto& [name, w] : all) {
            std::vector<float> v(ggml_nelements(w));
            const bool qk = name.find("norm_q") != std::string::npos || name.find("norm_k") != std::string::npos;
            GGML_ASSERT(w->type == GGML_TYPE_F32);
            // open gates and strong attention, or random blocks pass the picture on and the prefix hardly shows in it
            const float gain = name.find("modulation") != std::string::npos ? 6.f : name.find("to_") != std::string::npos ? 3.f : 1.f;
            noise(v.data(), v.size(), qk || w->ne[1] == 1 ? 0.1f : gain / sqrtf((float)w->ne[0]), qk ? 1.f : 0.f);
            ggml_backend_tensor_set(w, v.data(), 0, ggml_nbytes(w));
        }
        alloc_params_ctx();  // no weight manager here, which registered weights need: these are plain tensors with their data
    }
    size_t held() const { return cache_.held_bytes(); }
};

int main() {
    sd_set_log_callback([](enum sd_log_level_t level, const char* text, void*) { if (level != SD_LOG_DEBUG) printf("      | %s", text); }, nullptr);
    const int64_t dim = 512, blocks = 4;
    String2TensorStorage weights;
    auto add = [&](std::string name, int64_t a, int64_t b) {
        const int64_t ne[2] = {a, b};
        weights["m." + name] = TensorStorage("m." + name, GGML_TYPE_F32, ne, b > 1 ? 2 : 1, 0);
    };
    add("img_in.weight", 64, dim); add("proj_out.weight", dim, 64); add("txt_in.in_layer.weight", dim, dim);
    for (int64_t i = 0; i < blocks; ++i) {
        const std::string p = "transformer_blocks." + std::to_string(i) + ".";
        add(p + "attn.norm_q.weight", 128, 1); add(p + "img_mlp.gate_up.weight", dim, 2 * 1536); add(p + "img_mlp.out.weight", 1536, dim);
    }
    ggml_backend_t cpu = ggml_backend_cpu_init();
    Runner runner(cpu, weights);
    runner.set_flash_attention_enabled(true);

    // text 6, a picture of 8 x 8 (16 slots), text 4: 74 prefix tokens before 12 x 16 of the new picture
    sd::Tensor<int32_t> slots(std::vector<int64_t>{26});
    for (int i = 0; i < 26; ++i) slots.data()[i] = i >= 6 && i < 22 ? 1 : 0;
    F context[2] = {random_tensor({dim, 26}), random_tensor({dim, 26})};
    std::vector<F> refs[2] = {{random_tensor({8, 8, 64, 1})}, {random_tensor({8, 8, 64, 1})}};
    F x[3]; for (auto& t : x) t = random_tensor({16, 12, 64, 1});
    const float at[3] = {1000.f, 640.f, 210.f};

    auto step = [&](int i, int c, int r) {
        F t(std::vector<int64_t>{1}); t.data()[0] = at[i];
        DiffusionParams p;
        p.x = &x[i]; p.timesteps = &t; p.context = &context[c]; p.ref_latents = &refs[r]; p.ref_image_params.pass_to_dit = true;
        p.extra = QwenImage21DiffusionExtra{&slots};
        return runner.compute(4, p);
    };
    int bad = 0;
    auto check = [&](bool ok, const char* what) { printf("%s: %s\n", ok ? "ok  " : "FAIL", what); bad += !ok; };
    auto apart = [&](const F& a, const F& b) {
        if (a.empty() || a.numel() != b.numel()) return 9.;
        double d = 0, n = 0;
        for (int64_t i = 0; i < a.numel(); ++i) { d += pow(a.data()[i] - b.data()[i], 2); n += pow(b.data()[i], 2); }
        return n > 0 ? sqrt(d / n) : 9.;
    };
    struct Case { int i, c, r; };
    const Case cases[] = {{0, 0, 0}, {1, 0, 0}, {2, 0, 0}, {1, 1, 0}, {1, 0, 1}, {2, 0, 0}};  // three steps, another prompt, another picture, back
    std::vector<F> whole;
    unsetenv("NM_QWEN21_PREFIX_CACHE");
    for (auto& k : cases) whole.push_back(step(k.i, k.c, k.r));
    printf("      another prompt moves a step by %.3f, another reference by %.3f\n", apart(whole[3], whole[1]), apart(whole[4], whole[1]));
    check(runner.held() == 0 && !whole[0].empty() && apart(whole[1], whole[3]) > .02 && apart(whole[1], whole[4]) > .02,
          "off by default; the prompt and the reference both change the picture");
    runner.runner_end();

    const size_t block = 2 * 2 * dim * 74, hidden = 4 * dim * 74;
    auto run = [&](const char* mb, const char* least, size_t want, double most, const char* what) {
        setenv("NM_QWEN21_PREFIX_CACHE", mb, 1); setenv("NM_QWEN21_PREFIX_MIN", least, 1);
        double worst = 0; size_t i = 0;
        for (auto& k : cases) worst = std::max(worst, apart(step(k.i, k.c, k.r), whole[i++]));
        printf("      %s: largest relative error %.2e, %zu bytes held, %zu expected\n", what, worst, runner.held(), want);
        check(worst < most && runner.held() >= want && runner.held() < want + 64 * 1024, what);
        runner.runner_end();
        check(runner.held() == 0, "the end of a run frees it");
    };
    run("100", "1", 3 * blocks * block, 1e-3, "all blocks kept, three prefixes");
    run("100", "512", 0, 1e-6, "a short prefix is not kept");
    run("1", "1", blocks * block + block + hidden, 1e-3, "1 MB: one prefix whole, one block of the next, nothing of the last");
    run("0", "1", 0, 1e-6, "0 MB is off");
    runner.set_flash_attention_enabled(false);
    run("100", "1", 0, 1e-2, "without flash attention the steps run whole");
    if (bad) printf("%d failed\n", bad);
    return bad != 0;
}
