// dit/333: a made-up model in parts on the real runner, with everything a part can pass on. usage: t; a line a step: hash of the output, outputs handed
// over, copied, and how often the working memory was built since the step before. Compiled with -fno-access-control: it reads the runner's counts.
#include <cmath>
#include <cstdio>
#include <cstring>
#include "core/ggml_graph_cut.h"
#include "core/ggml_runner.h"
#include "core/util.h"
#include "ggml-cpu.h"
// The runner wants somebody who manages weights: this model has none, its numbers are inputs.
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
static const int D = 64, N = 32;
static sd::Tensor<float> noise(uint64_t s, int64_t a, int64_t b) {
    sd::Tensor<float> t(std::vector<int64_t>{a, b}); s = s * 0x9E3779B97F4A7C15ull + 1;
    for (int64_t i = 0; i < a * b; i++) { s ^= s << 13; s ^= s >> 7; s ^= s << 17; t.data()[i] = .2f * ((float)(s >> 40) / 8388608.f - 1.f); }
    return t;
}
struct Parts : GGMLRunner {
    using GGMLRunner::GGMLRunner;
    std::string get_desc() override { return "parts"; }
    sd::Tensor<float> x, photo, w[7];
    std::optional<sd::Tensor<float>> step() {
        return compute([&]() {
            auto c = compute_ctx; ggml_cgraph* g = new_graph_custom(1024); int n = 0;
            auto cut   = [&](ggml_tensor* t, const char* part, const char* name) { sd::ggml_graph_cut::mark_graph_cut(t, part, name); return t; };
            auto block = [&](ggml_tensor* h) { return ggml_add(c, h, ggml_silu(c, ggml_mul_mat(c, make_input(w[n++]), h))); };
            ggml_tensor* in  = make_input(x);
            ggml_tensor* ref = cut(ggml_scale(c, make_input(photo), 1.5f), "first", "photo");  // a reference picture: read by part 5 and the last
            ggml_build_forward_expand(g, ref);  // made first, so it lies in this part's peak: the part is measured larger than it is once its outputs lie outside
            ggml_tensor* h   = cut(block(ggml_scale(c, in, .75f)), "first", "h");
            ggml_tensor* h1  = cut(block(h), "1", "h");                       // read by part 2 and again by part 3, a skip connection
            ggml_tensor* h2  = cut(block(h1), "2", "h");
            ggml_tensor* h3  = cut(ggml_add(c, block(h2), h1), "3", "h");
            ggml_tensor* all = block(h3);                                     // two outputs in one piece of memory
            ggml_tensor* a   = cut(ggml_view_2d(c, all, D, N / 2, all->nb[1], 0), "4", "a");
            ggml_tensor* b   = cut(ggml_view_2d(c, all, D, N / 2, all->nb[1], all->nb[1] * (N / 2)), "4", "b");
            ggml_tensor* j   = ggml_add(c, block(ggml_concat(c, b, a, 1)), ref);
            ggml_tensor* h5  = cut(ggml_reshape_3d(c, j, D / 2, 2, N), "5", "h");  // an output that is a view of its part's last tensor
            ggml_tensor* k   = ggml_scale_inplace(c, block(ggml_reshape_2d(c, h5, D, N)), .5f);
            ggml_tensor* h6  = cut(k, "6", "h");                              // changed in place after it was made
            ggml_build_forward_expand(g, ggml_mul(c, ggml_add(c, h6, ref), h1));  // h1 once more: a buffer held over six parts
            return g;
        }, 4, false);
    }
};
int main() {
    sd_set_log_callback([](sd_log_level_t l, const char* t, void*) { if (l == SD_LOG_ERROR || strstr(t, "outputs between")) fputs(t, stderr); }, nullptr);
    ggml_backend_t cpu = ggml_backend_cpu_init();
    auto loaded = std::make_shared<Loaded>();
    Parts run(cpu, loaded);
    run.photo = noise(5, D, N);
    for (int i = 0; i < 7; i++) run.w[i] = noise(100 + i, D, D);
    size_t built = 0;
    for (int s = 0; s < 3; s++) {  // three steps of one picture
        run.x = noise(1000 + s, D, N);
        auto out = run.step();
        if (!out.has_value() || out->numel() != D * N) { printf("FAILED\n"); return 2; }
        unsigned long long h = 1469598103934665603ull; bool good = true; float top = 0;
        for (int64_t i = 0; i < out->numel(); i++) { uint32_t b; memcpy(&b, out->data() + i, 4); h = (h ^ b) * 1099511628211ull; good = good && std::isfinite(out->data()[i]); top = std::max(top, std::fabs(out->data()[i])); }
        const size_t now = run.workspace_.build_count();
        printf("%016llx %d %d%s %zu\n", h, run.cut_cache_.counts.handed, run.cut_cache_.counts.copied, good && top > 0 ? "" : " BAD-NUMBERS", now - built); built = now;
    }
}
