"""After anima/patch_engine.py and anima/patch_picture.py, for a test build only. klein/patch_engine.py <stable-diffusion.cpp>
NM_W8A8=1   also rounds the input of the 80 linear layers of FLUX.2 Klein's blocks
NM_PEAK=1   prints the largest number that passed each place of the blocks, over all steps
NM_TAP=dir  writes Klein's inputs and its output at every step"""
import sys, pathlib
root = pathlib.Path(sys.argv[1])
def edit(name, pairs):
    p = root / name; s = p.read_text(encoding='utf8')
    for a, b in pairs:
        assert s.count(a) == 1, (name, a, s.count(a)); s = s.replace(a, b)
    p.write_text(s, encoding='utf8')
edit('src/model/common/ggml_block.hpp', [
('nm_w8a8() && prefix.find(".net.blocks.") != std::string::npos', 'nm_w8a8() && (prefix.find(".net.blocks.") != std::string::npos || prefix.find("double_blocks.") != std::string::npos || prefix.find("single_blocks.") != std::string::npos)'),
])
edit('src/model/diffusion/flux.hpp', [
('''    // nightmare (dit/163): q, k and v of an attention out of''', r'''    // What passes by: its largest number (NM_PEAK), or all of them in a file (NM_TAP).
    struct NmPlace {
        std::string name;
        float peak = 0.f;
        int calls  = 0;
        bool file  = false;
    };
    inline std::map<std::string, NmPlace>& nm_places() {
        static auto& all = *new std::map<std::string, NmPlace>;  // never destroyed: it is printed at exit, after the statics are gone
        return all;
    }
    inline void nm_pass(ggml_tensor* dst, const ggml_tensor* a, int ith, int, void* at) {
        if (ith != 0) return;
        GGML_ASSERT(a->type == GGML_TYPE_F32 && ggml_is_contiguous(a));
        memcpy(dst->data, a->data, ggml_nbytes(a));
        NmPlace& p     = *(NmPlace*)at;
        const float* x = (const float*)a->data;
        const int call = p.calls++;
        if (!p.file) {
            for (int64_t i = 0; i < ggml_nelements(a); i++) p.peak = std::isfinite(x[i]) ? std::max(p.peak, std::fabs(x[i])) : INFINITY;
            return;
        }
        if (call > 0 && (p.name == "text" || p.name == "rope")) return;
        const std::string path = std::string(getenv("NM_TAP")) + "/" + p.name + (call ? "." + std::to_string(call) : "") + ".f32";
        FILE* f = fopen(path.c_str(), "wb");
        GGML_ASSERT(f != nullptr);
        GGML_ASSERT(fwrite(x, 1, ggml_nbytes(a), f) == ggml_nbytes(a));
        fclose(f);
        printf("TAP %s %d %d %d %d\n", p.name.c_str(), (int)a->ne[0], (int)a->ne[1], (int)a->ne[2], (int)a->ne[3]);
    }
    inline ggml_tensor* nm_place(GGMLRunnerContext* ctx, ggml_tensor* x, const std::string& name, bool file) {
        if (getenv(file ? "NM_TAP" : "NM_PEAK") == nullptr) return x;
        static const int once = atexit([] {
            for (auto& p : nm_places())
                if (!p.second.file) printf("PEAK %-28s %12.2f in %d passes\n", p.second.name.c_str(), p.second.peak, p.second.calls);
        });
        (void)once;
        NmPlace& p = nm_places()[name];
        p.name = name;
        p.file = file;
        return ggml_map_custom1(ctx->ggml_ctx, ggml_is_contiguous(x) ? x : ggml_cont(ctx->ggml_ctx, x), nm_pass, 1, &p);
    }
    inline ggml_tensor* nm_peak(GGMLRunnerContext* ctx, ggml_tensor* x, const std::string& name) { return nm_place(ctx, x, name, false); }
    inline ggml_tensor* nm_tap(GGMLRunnerContext* ctx, ggml_tensor* x, const std::string& name) { return nm_place(ctx, x, name, true); }

    // nightmare (dit/163): q, k and v of an attention out of'''),
# the two-sided blocks
('''            x = mlp_0->forward(ctx, x);
            if (use_mlp_silu_act) {
                x = ggml_ext_silu_act(ctx->ggml_ctx, x);''', '''            x = nm_peak(ctx, mlp_0->forward(ctx, x), "double: MLP in");
            if (use_mlp_silu_act) {
                x = nm_peak(ctx, ggml_ext_silu_act(ctx->ggml_ctx, x), "double: MLP gated");'''),
('''                sd::ggml_graph_cut::mark_graph_cut(img, "flux.double_blocks." + std::to_string(i), "img");''',
 '''                img = nm_peak(ctx, img, "sum, picture, double " + std::to_string(i));
                txt = nm_peak(ctx, txt, "sum, words, double " + std::to_string(i));
                sd::ggml_graph_cut::mark_graph_cut(img, "flux.double_blocks." + std::to_string(i), "img");'''),
# the joined blocks
('''            auto qkv_mlp = linear1->forward(ctx, x_mod);  // [N''', '''            auto qkv_mlp = nm_peak(ctx, linear1->forward(ctx, x_mod), "single: linear1");  // [N'''),
('''            auto output = linear2->forward_segmented(ctx, attn, mlp);''', '''            attn        = nm_peak(ctx, attn, "single: attention");
            mlp         = nm_peak(ctx, mlp, "single: MLP gated");
            auto output = nm_peak(ctx, linear2->forward_segmented(ctx, attn, mlp), "single: linear2");'''),
('''                sd::ggml_graph_cut::mark_graph_cut(txt_img, "flux.single_blocks." + std::to_string(i), "txt_img");''',
 '''                txt_img = nm_peak(ctx, txt_img, std::string("sum, both, single ") + (i < 10 ? "0" : "") + std::to_string(i));
                sd::ggml_graph_cut::mark_graph_cut(txt_img, "flux.single_blocks." + std::to_string(i), "txt_img");'''),
# around the blocks
('''            sd::ggml_graph_cut::mark_graph_cut(img, "flux.prelude", "img");''', '''            img = nm_peak(ctx, img, "sum, picture, in");
            txt = nm_peak(ctx, txt, "sum, words, in");
            vec = nm_peak(ctx, vec, "time");
            sd::ggml_graph_cut::mark_graph_cut(img, "flux.prelude", "img");'''),
('''            auto lin = std::dynamic_pointer_cast<Linear>(blocks["lin"]);
''', '''            auto lin = std::dynamic_pointer_cast<Linear>(blocks["lin"]);
            const char* nm_side = is_double ? "step numbers, double" : "step numbers, single";
'''),
('''            out      = lin->forward(ctx, out);  // [N, multiplier*dim]''', '''            out      = nm_peak(ctx, lin->forward(ctx, out), nm_side);  // [N, multiplier*dim]'''),
])
p = root / 'src/model/diffusion/flux.hpp'; s = p.read_text(encoding='utf8')
i = s.index('#include'); s = s[:i] + '#include <cmath>\n#include <cstdio>\n#include <cstdlib>\n#include <map>\n' + s[i:]
# the plain FLUX path: the later of the two that cut the picture into patches
a = '''            auto img           = DiT::pad_and_patchify(ctx, x, patch_size, patch_size);'''
assert s.count(a) == 1
s = s.replace(a, '''            x        = nm_tap(ctx, x, "latent");
            timestep = nm_tap(ctx, timestep, "timestep");
            context  = nm_tap(ctx, context, "text");
            pe       = nm_tap(ctx, pe, "rope");
''' + a)
a = '''            out = DiT::unpatchify_and_crop(ctx->ggml_ctx, out, H, W, patch_size, patch_size);  // [N, C, H, W]
            return out;'''
assert s[s.index('auto img           = DiT::pad_and_patchify'):].count(a) == 1, 'output'
at = s.index(a, s.index('auto img           = DiT::pad_and_patchify'))
s = s[:at] + a.replace('return out;', 'return nm_tap(ctx, out, "output");') + s[at + len(a):]
p.write_text(s, encoding='utf8')
print('patched for Klein')
