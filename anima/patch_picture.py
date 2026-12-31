"""After patch_engine.py, for a test build only. patch_picture.py <stable-diffusion.cpp>
NM_TAP          every call of the model is written, the later ones as <name>.<call>.f32 (the text and the positions once)
NM_LATENT_OUT   the finished latent goes to this file, before the decoder
NM_LATENT_IN    the decoder gets the latent of this file instead"""
import sys, pathlib
root = pathlib.Path(sys.argv[1])
def edit(name, pairs):
    p = root / name; s = p.read_text(encoding='utf8')
    for a, b in pairs:
        assert s.count(a) == 1, (name, a, s.count(a)); s = s.replace(a, b)
    p.write_text(s, encoding='utf8')

edit('src/model/diffusion/anima.hpp', [
('''        const std::string path = std::string(getenv("NM_TAP")) + "/" + (const char*)name + ".f32";
        if (FILE* old = fopen(path.c_str(), "rb")) {
            fclose(old);
            return;
        }
''', '''        static std::map<std::string, int> calls;
        const int call = calls[(const char*)name]++;
        if (call > 0 && (!strcmp((const char*)name, "text") || !strcmp((const char*)name, "rope"))) return;
        const std::string path = std::string(getenv("NM_TAP")) + "/" + (const char*)name + (call ? "." + std::to_string(call) : "") + ".f32";
''')])
edit('src/pipeline/diffusion_engine.cpp', [
('''sd::Tensor<float> StableDiffusionGGML::decode_first_stage(const sd::Tensor<float>& x, bool decode_video) {
''', '''static sd::Tensor<float> nm_latent_file(sd::Tensor<float> x) {
    for (const char* name : {"NM_LATENT_OUT", "NM_LATENT_IN"}) {
        const char* path = getenv(name);
        if (path == nullptr) continue;
        const bool in = !strcmp(name, "NM_LATENT_IN");
        FILE* f       = fopen(path, in ? "rb" : "wb");
        GGML_ASSERT(f != nullptr);
        const size_t n = (size_t)x.numel();
        GGML_ASSERT((in ? fread(x.data(), 4, n, f) : fwrite(x.data(), 4, n, f)) == n);
        fclose(f);
        printf("TAP %s %zu values\\n", name, n);
    }
    return x;
}

sd::Tensor<float> StableDiffusionGGML::decode_first_stage(const sd::Tensor<float>& nm_x, bool decode_video) {
    const sd::Tensor<float> x = nm_latent_file(nm_x);
''')])
print('patched for whole pictures')
