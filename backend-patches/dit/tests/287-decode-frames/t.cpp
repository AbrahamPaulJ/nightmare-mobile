// dit/287: the engine's own clip decode around a stand-in decoder, so the joining, the checks and the memory are the engine's. One case a process.
// Prints "<case> <frames> <WxH> <hash of every byte> peak <MB>", then the engine's "decode check" lines.
#include "pipeline/video.cpp"
#include <csignal>
#include <cstdio>
#include <cstring>
#include <sys/prctl.h>
#include <unistd.h>
#include "ggml-cpu.h"
#include "model/vae/tae.hpp"
using namespace sd::pipeline;

static std::string checks;
static void log_cb(sd_log_level_t, const char* text, void*) { if (text && strstr(text, "decode check")) checks += strstr(text, "decode check"); }
static void no_dumps() {
    prctl(PR_SET_DUMPABLE, 0);
    for (int s : {SIGABRT, SIGSEGV, SIGBUS, SIGFPE, SIGILL}) signal(s, [](int n) { _exit(128 + n); });
}
static long peak_mb() {
    long kb = 0; char l[256]; FILE* f = fopen("/proc/self/status", "r");
    while (f && fgets(l, sizeof l, f)) if (sscanf(l, "VmHWM: %ld", &kb) == 1) break;
    if (f) fclose(f);
    return kb / 1024;
}

struct Fake : public TinyVideoAutoEncoder {
    std::string kind; int calls = 0;
    Fake(ggml_backend_t b, std::string k) : TinyVideoAutoEncoder(b, String2TensorStorage{}, "tae", true, VERSION_WAN2_2_TI2V), kind(std::move(k)) {}
    // the latent's value under each pixel, bent by the place in the tile and in the window: a frame or a pixel joined in another way shows
    sd::Tensor<float> _compute(const int, const sd::Tensor<float>& z, bool) override {
        ++calls;
        if (kind == "fails" && calls % 3 == 2) return {};
        const int64_t w = z.shape()[0], h = z.shape()[1], t = z.shape()[2], W = w * 16, H = h * 16, T = 1 + (t - 1) * 4;
        sd::Tensor<float> o({W, H, T, 3, 1});
        uint32_t r = 7;
        for (int64_t c = 0; c < 3; ++c) for (int64_t f = 0; f < T; ++f) for (int64_t y = 0; y < H; ++y) {
            float* row = o.data() + ((c * T + f) * H + y) * W;
            const float* in = z.data() + ((c * t + (f + 3) / 4) * h + y / 16) * w;
            for (int64_t x = 0; x < W; ++x) {
                if (kind == "static") { r = r * 1664525u + 1013904223u; row[x] = r >> 31 ? 1.f : 0.f; }
                else if (kind == "flat") row[x] = 0.5f;
                else row[x] = 0.1f + 0.7f * in[x / 16] + 0.0011f * (float)(x % 97) + 0.0007f * (float)(y % 89) + 0.003f * (float)f;
            }
        }
        return o;
    }
};

int main(int argc, char** argv) {
    no_dumps();
    const std::string which = argc > 1 ? argv[1] : "";
    int w = 20, h = 12, t = 13, frames = 0; const char* args = "temporal_tile_frames=6,temporal_tile_overlap=3,temporal_tile_cut=1"; bool space = false; std::string kind = "plain";
    if (which == "large") { w = 80; h = 44; t = 31; space = true; }  // 1280x704, 121 frames, as the app decodes it
    else if (which == "whole") { w = 52; h = 30; t = 31; }           // 832x480
    else if (which == "blend") args = "temporal_tile_frames=6,temporal_tile_overlap=2";
    else if (which == "deep") { args = "temporal_tile_frames=5,temporal_tile_overlap=4"; space = true; }  // a frame under up to four windows
    else if (which == "tiles8") { args = "temporal_tile_frames=8,temporal_tile_overlap=3,temporal_tile_cut=1"; space = true; }
    else if (which == "short") t = 4;                                // one window
    else if (which == "trim") frames = 41;
    else if (which == "static" || which == "flat" || which == "fails") kind = which;
    else if (which != "plain" && which != "spoiled") { fprintf(stderr, "which?\n"); return 3; }

    sd_set_log_callback(log_cb, nullptr);
    sd_set_progress_callback([](int, int, float, void*) {}, nullptr);  // its bar goes to the output that run.sh compares
    static StableDiffusionGGML engine; auto* sd = &engine; sd->n_threads = 1; sd->version = VERSION_WAN2_2_TI2V;
    sd->first_stage_model = std::make_shared<Fake>(ggml_backend_cpu_init(), kind);
    sd_tiling_params_t p{}; p.enabled = space; p.temporal_tiling = true; p.extra_tiling_args = args; p.target_overlap = 0.25f;
    if (space) p.tile_size_x = p.tile_size_y = w > 40 ? 32 : 8;
    sd->vae_tiling_params = p;
    GenerationRequest* request = (GenerationRequest*)calloc(1, sizeof(GenerationRequest)); request->frames = frames;
    sd::Tensor<float> z({w, h, t, 48, 1}); uint32_t r = 1;
    for (int64_t i = 0; i < z.numel(); ++i) { r = r * 1664525u + 1013904223u; z.data()[i] = (float)(r >> 16) / 65536.f; }

    int n = 0; sd_image_t* out = decode_video_outputs(sd, *request, z, &n);
    uint64_t hash = 1469598103934665603ull;
    for (int i = 0; out && i < n; ++i) for (size_t b = 0; b < (size_t)out[i].width * out[i].height * out[i].channel; ++b) hash = (hash ^ out[i].data[b]) * 1099511628211ull;
    if (out) printf("%s %d %ux%u %016llx peak %ld\n", which.c_str(), n, out[0].width, out[0].height, (unsigned long long)hash, peak_mb());
    else printf("%s no clip peak %ld\n", which.c_str(), peak_mb());
    printf("%s", checks.c_str()); fflush(stdout); _exit(0);
}
