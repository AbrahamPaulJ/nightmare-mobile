"""For a test build only. patch_krea.py <stable-diffusion.cpp>
NM_KREA_TAP=<folder>: what every call of Krea 2's model gets and gives, <name>.<call>.bin = int32 count of dims, int32 dims (innermost first), float32 values."""
import sys, pathlib
p = pathlib.Path(sys.argv[1]) / 'src/model/diffusion/krea2.hpp'; s = p.read_text(encoding='utf8')
def r(a, b):
    global s
    assert s.count(a) == 1, (s.count(a), a); s = s.replace(a, b)
r('namespace Krea2 {\n', '''namespace Krea2 {
    static inline void nm_tap(const char* name, int call, const sd::Tensor<float>& t) {
        const char* dir = getenv("NM_KREA_TAP");
        if (dir == nullptr) return;
        const std::string path = std::string(dir) + "/" + name + "." + std::to_string(call) + ".bin";
        FILE* f = fopen(path.c_str(), "wb");
        GGML_ASSERT(f != nullptr);
        std::vector<int32_t> head{(int32_t)t.shape().size()};
        for (auto d : t.shape()) head.push_back((int32_t)d);
        fwrite(head.data(), 4, head.size(), f);
        GGML_ASSERT(fwrite(t.data(), 4, (size_t)t.numel(), f) == (size_t)t.numel());
        fclose(f);
    }
''')
r('''            return compute(n_threads,
                           *diffusion_params.x,''', '''            static int calls = 0;
            const int call   = calls++;
            nm_tap("x", call, *diffusion_params.x);
            nm_tap("t", call, *diffusion_params.timesteps);
            if (call == 0) {
                nm_tap("context", 0, tensor_or_empty(diffusion_params.context));
                if (diffusion_params.ref_latents)
                    for (size_t i = 0; i < diffusion_params.ref_latents->size(); ++i) nm_tap(("ref" + std::to_string(i)).c_str(), 0, (*diffusion_params.ref_latents)[i]);
            }
            auto nm_out = compute(n_threads,
                           *diffusion_params.x,''')
i = s.index('auto nm_out = compute('); j = s.index('diffusion_params.ref_image_params);\n', i) + len('diffusion_params.ref_image_params);\n')
s = s[:j] + '            nm_tap("out", call, nm_out);\n            return nm_out;\n' + s[j:]
p.write_text(s, encoding='utf8'); print('patched')
