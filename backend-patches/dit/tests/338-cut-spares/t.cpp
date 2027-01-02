// dit/338: a made-up model in parts like Klein: a few blocks that pass two tensors on, then many that pass the two joined. usage: t; a line a step: hash
// of the output, outputs handed over, copied, and new buffers made for them. 333's runner stand-ins are used as they are.
#define main main_of_333
#include "../333-cut-handoff/t.cpp"
#undef main
static const int DOUBLES = 5, SINGLES = 20, N_TXT = 8;
struct Like : GGMLRunner {
    using GGMLRunner::GGMLRunner;
    std::string get_desc() override { return "like klein"; }
    sd::Tensor<float> x, text, w[2 * DOUBLES + SINGLES];
    std::optional<sd::Tensor<float>> step() {
        return compute([&]() {
            auto c = compute_ctx; ggml_cgraph* g = new_graph_custom(1024); int n = 0;
            auto cut   = [&](ggml_tensor* t, const std::string& part, const char* name) { sd::ggml_graph_cut::mark_graph_cut(t, part, name); return t; };
            auto block = [&](ggml_tensor* h) { return ggml_add(c, h, ggml_silu(c, ggml_mul_mat(c, make_input(w[n++]), h))); };
            ggml_tensor* img = cut(ggml_scale(c, make_input(x), .75f), "first", "img");
            ggml_tensor* txt = cut(ggml_scale(c, make_input(text), 1.5f), "first", "txt");
            for (int i = 0; i < DOUBLES; i++) {  // each reads both, as joint attention does
                ggml_tensor* was = img; const std::string part = "double." + std::to_string(i);
                img = cut(ggml_add(c, block(img), ggml_repeat(c, ggml_view_2d(c, txt, D, 1, txt->nb[1], 0), img)), part, "img");
                txt = cut(ggml_add(c, block(txt), ggml_view_2d(c, was, D, N_TXT, was->nb[1], 0)), part, "txt");
                ggml_build_forward_expand(g, img); ggml_build_forward_expand(g, txt);
            }
            ggml_tensor* h = ggml_concat(c, txt, img, 1);
            for (int i = 0; i < SINGLES; i++) h = cut(block(h), "single." + std::to_string(i), "h");
            ggml_build_forward_expand(g, ggml_scale(c, h, .5f));
            return g;
        }, 4, false);
    }
};
int main() {
    sd_set_log_callback([](sd_log_level_t l, const char* t, void*) { if (l == SD_LOG_ERROR || strstr(t, "outputs between")) fputs(t, stderr); }, nullptr);
    auto loaded = std::make_shared<Loaded>();
    Like run(ggml_backend_cpu_init(), loaded);
    run.text = noise(5, D, N_TXT);
    for (int i = 0; i < 2 * DOUBLES + SINGLES; i++) run.w[i] = noise(100 + i, D, D);
    for (int s = 0; s < 3; s++) {
        run.x = noise(1000 + s, D, N);
        auto out = run.step();
        if (!out.has_value() || out->numel() != D * (N + N_TXT)) { printf("FAILED\n"); return 2; }
        unsigned long long h = 1469598103934665603ull; bool good = true; float top = 0;
        for (int64_t i = 0; i < out->numel(); i++) { uint32_t b; memcpy(&b, out->data() + i, 4); h = (h ^ b) * 1099511628211ull; good = good && std::isfinite(out->data()[i]); top = std::max(top, std::fabs(out->data()[i])); }
        printf("%016llx %d %d %d%s\n", h, run.cut_cache_.counts.handed, run.cut_cache_.counts.copied, run.cut_cache_.counts.made, good && top > 0 ? "" : " BAD-NUMBERS");
    }
}
