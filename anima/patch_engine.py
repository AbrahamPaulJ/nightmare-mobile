"""Adds two things to the ggml engine's source, for a test build only. patch_engine.py <stable-diffusion.cpp>
NM_W8A8=1   every linear layer of Anima's 28 blocks gets its input rounded as ML Drift rounds it before an 8-bit layer
            (quantize_and_dequantize.cc at 0a90993b: each token between its own minimum and maximum, 255 steps)
NM_TAP=dir  the first call of the model writes its inputs, the text after the adapter, and its output, as 32-bit floats"""
import sys, pathlib
root = pathlib.Path(sys.argv[1])
def edit(name, pairs):
    p = root / name; s = p.read_text(encoding='utf8')
    for a, b in pairs:
        assert s.count(a) == 1, (name, a, s.count(a)); s = s.replace(a, b)
    p.write_text(s, encoding='utf8')

edit('src/model/common/ggml_block.hpp', [
('class Linear : public UnaryBlock {', r'''inline std::atomic<long> nm_w8a8_calls{0};
inline bool nm_w8a8() {
    static const bool on = [] {
        if (getenv("NM_W8A8") == nullptr) return false;
        atexit([] { printf("W8A8 rounded %ld layer inputs\n", nm_w8a8_calls.load()); });
        return true;
    }();
    return on;
}
inline void nm_w8a8_round(ggml_tensor* dst, const ggml_tensor* a, int ith, int nth, void*) {
    const int64_t n = a->ne[0], rows = ggml_nelements(a) / n;
    GGML_ASSERT(a->type == GGML_TYPE_F32 && dst->type == GGML_TYPE_F32 && ggml_is_contiguous(a) && ggml_is_contiguous(dst));
    if (ith == 0) nm_w8a8_calls++;
    for (int64_t r = rows * ith / nth; r < rows * (ith + 1) / nth; r++) {
        const float* x = (const float*)a->data + r * n;
        float* y       = (float*)dst->data + r * n;
        float lo = x[0], hi = x[0];
        for (int64_t i = 1; i < n; i++) {
            lo = std::min(lo, x[i]);
            hi = std::max(hi, x[i]);
        }
        const float range = hi - lo;
        for (int64_t i = 0; i < n; i++) {
            const int q = range > 0.f ? std::max(0, std::min(255, (int)((x[i] - lo) * (255.f / range) + 0.5f))) : 0;
            y[i]        = lo + q * (range / 255.f);
        }
    }
}
class Linear : public UnaryBlock {'''),
('''    ggml_tensor* forward(GGMLRunnerContext* ctx, ggml_tensor* x) override {
        ggml_tensor* w            = params["weight"];
''', '''    ggml_tensor* forward(GGMLRunnerContext* ctx, ggml_tensor* x) override {
        ggml_tensor* w            = params["weight"];
        if (nm_w8a8() && prefix.find(".net.blocks.") != std::string::npos) {
            x = ggml_map_custom1(ctx->ggml_ctx, ggml_is_contiguous(x) ? x : ggml_cont(ctx->ggml_ctx, x), nm_w8a8_round, GGML_N_TASKS_MAX, nullptr);
        }
'''),
('''                               int64_t row0 = 0, int64_t rows = 0) {
''', '''                               int64_t row0 = 0, int64_t rows = 0) {
        if (nm_w8a8()) return nullptr;
'''),
])
p = root / 'src/model/common/ggml_block.hpp'; s = p.read_text(encoding='utf8')
i = s.index('#include'); p.write_text(s[:i] + '#include <algorithm>\n#include <atomic>\n#include <cstdio>\n#include <cstdlib>\n' + s[i:], encoding='utf8')

edit('src/model/diffusion/anima.hpp', [
('''    struct AnimaNet : public GGMLBlock {''', r'''    // The first call's values, written where they pass by.
    inline void nm_tap_write(ggml_tensor* dst, const ggml_tensor* a, int ith, int, void* name) {
        if (ith != 0) return;
        GGML_ASSERT(a->type == GGML_TYPE_F32 && ggml_is_contiguous(a));
        memcpy(dst->data, a->data, ggml_nbytes(a));
        const std::string path = std::string(getenv("NM_TAP")) + "/" + (const char*)name + ".f32";
        if (FILE* old = fopen(path.c_str(), "rb")) {
            fclose(old);
            return;
        }
        FILE* f = fopen(path.c_str(), "wb");
        GGML_ASSERT(f != nullptr);
        fwrite(a->data, 1, ggml_nbytes(a), f);
        fclose(f);
        printf("TAP %s %d %d %d %d\n", (const char*)name, (int)a->ne[0], (int)a->ne[1], (int)a->ne[2], (int)a->ne[3]);
    }
    inline ggml_tensor* nm_tap(GGMLRunnerContext* ctx, ggml_tensor* x, const char* name) {
        if (getenv("NM_TAP") == nullptr) return x;
        return ggml_map_custom1(ctx->ggml_ctx, ggml_is_contiguous(x) ? x : ggml_cont(ctx->ggml_ctx, x), nm_tap_write, 1, (void*)name);
    }

    struct AnimaNet : public GGMLBlock {'''),
('''            auto padding_mask = ggml_ext_zeros(ctx->ggml_ctx, x->ne[0], x->ne[1], 1, x->ne[3]);
            x                 = ggml_concat(''', '''            x                 = nm_tap(ctx, x, "latent");
            timestep          = nm_tap(ctx, timestep, "timestep");
            auto padding_mask = ggml_ext_zeros(ctx->ggml_ctx, x->ne[0], x->ne[1], 1, x->ne[3]);
            x                 = ggml_concat('''),
('''            sd::ggml_graph_cut::mark_graph_cut(x, "anima.prelude", "x");
''', '''            encoder_hidden_states = nm_tap(ctx, encoder_hidden_states, "text");
            image_pe              = nm_tap(ctx, image_pe, "rope");
            sd::ggml_graph_cut::mark_graph_cut(x, "anima.prelude", "x");
'''),
('''            x = DiT::unpatchify_and_crop(ctx->ggml_ctx, x, H, W, config.patch_size, config.patch_size, false);  // [N, C, H, W]

            return x;''', '''            x = DiT::unpatchify_and_crop(ctx->ggml_ctx, x, H, W, config.patch_size, config.patch_size, false);  // [N, C, H, W]

            return nm_tap(ctx, x, "output");'''),
])
print('patched')
