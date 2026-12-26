// dit/289: the engine's own decode around a stand-in decoder that takes its brightness from the tile, as group norm does.
// Prints the tiles that were computed, a hash of the picture, then the engine's "vae decode:" lines. One case a process.
#include "pipeline/video.cpp"
#include <cstdio>
#include <cstring>
#include <map>
#include <unistd.h>
#include "ggml-cpu.h"
#include "model/vae/vae.hpp"

static std::string lines;
static void log_cb(sd_log_level_t, const char* t, void*) { if (t && strstr(t, "vae decode: ")) lines += strstr(t, "vae decode: "); }

struct Fake : public VAE {
    std::string tiles; int64_t free_mb = 1 << 20, refuse_over = 1 << 30; int n = 0, last_w = 0, last_h = 0;
    Fake(ggml_backend_t b, SDVersion v) : VAE(v, b) { scale_input = false; }
    int64_t nm_free_mb() const { return free_mb; }  // no "override": the tree without dit/289 has none
    void flush() { if (n) tiles += " " + std::to_string(n) + "x[" + std::to_string(last_w) + "x" + std::to_string(last_h) + "]"; n = 0; }
    sd::Tensor<float> _compute(const int, const sd::Tensor<float>& z, bool decode_graph) override {
        const int64_t w = z.shape()[0], h = z.shape()[1], s = get_scale_factor();
        if (w != last_w || h != last_h) flush();
        last_w = (int)w; last_h = (int)h; ++n;
        if (decode_graph && w * h > refuse_over) return {};
        if (!decode_graph) return sd::Tensor<float>::zeros({w / s, h / s, 128, 1});
        double mean = 0; for (int64_t i = 0; i < w * h; ++i) mean += z.data()[i]; mean /= (double)(w * h);
        sd::Tensor<float> o({w * s, h * s, 3, 1});
        for (int64_t c = 0; c < 3; ++c) for (int64_t y = 0; y < h * s; ++y) for (int64_t x = 0; x < w * s; ++x)
            o.data()[(c * h * s + y) * w * s + x] = 0.4f + 0.2f * (z.data()[(y / s) * w + x / s] - (float)mean) + 0.0001f * (float)(x % 13);
        return o;
    }
    int get_encoder_output_channels(int c) override { return c; }
    sd::Tensor<float> vae_output_to_latents(const sd::Tensor<float>& v, std::shared_ptr<RNG>) override { return v; }
    sd::Tensor<float> diffusion_to_vae_latents(const sd::Tensor<float>& v) override { return v; }
    sd::Tensor<float> vae_to_diffusion_latents(const sd::Tensor<float>& v) override { return v; }
    void get_param_tensors(std::map<std::string, ggml_tensor*>&) override {}
    std::string get_desc() override { return "fake_vae"; }
};

int main(int argc, char** argv) {
    const std::string c = argc > 1 ? argv[1] : "";
    int w = 64, h = 64, tile = 16; SDVersion v = VERSION_FLUX2_KLEIN; bool encode = false, silent = false, on = true; int64_t free_mb = 1 << 20, refuse = 1 << 30;
    if (c == "room") free_mb = 4657; else if (c == "less") free_mb = 4656; else if (c == "tight") free_mb = 3659; else if (c == "none") free_mb = 2663;
    else if (c == "app2") free_mb = 3160; else if (c == "app512") free_mb = 3159; else if (c == "app512least") free_mb = 2164; else if (c == "app8gb") free_mb = 2163;
    else if (c == "unknown") free_mb = -1; else if (c == "refused") refuse = 64 * 40; else if (c == "refused2") refuse = 1024; else if (c == "refused3") refuse = 256; else if (c == "never") refuse = 0;
    else if (c == "wide") { w = 84; h = 60; free_mb = 4500; } else if (c == "tall") { w = 60; h = 84; }
    else if (c == "small") { w = 24; h = 20; } else if (c == "one") { w = 16; h = 16; }
    else if (c == "moss") { v = VERSION_MOSS_IMAGE; w = 40; h = 52; } else if (c == "other") v = VERSION_FLUX;
    else if (c == "encode") encode = true; else if (c == "preview") silent = true; else if (c == "untiled") on = false;
    else if (c != "plain") { fprintf(stderr, "which?\n"); return 3; }
    sd_set_log_callback(log_cb, nullptr); sd_set_progress_callback([](int, int, float, void*) {}, nullptr);
    static StableDiffusionGGML e; e.n_threads = 1; e.version = v;
    auto f = std::make_shared<Fake>(ggml_backend_cpu_init(), v); f->free_mb = free_mb; f->refuse_over = refuse; e.first_stage_model = f;
    sd_tiling_params_t p{}; p.enabled = on; p.tile_size_x = p.tile_size_y = tile; p.target_overlap = 0.25f; e.vae_tiling_params = p;
    const int s = f->get_scale_factor(); if (encode) { w *= s; h *= s; }
    sd::Tensor<float> z({w, h, encode ? 3 : 4, 1}); uint32_t r = 1;
    for (int64_t i = 0; i < z.numel(); ++i) { r = r * 1664525u + 1013904223u; z.data()[i] = (float)(r >> 16) / 65536.f; }
    auto o = encode ? f->encode(1, z, p) : silent ? f->decode(1, z, p, false, false, false, true) : e.decode_first_stage(z);
    f->flush(); uint64_t hash = 1469598103934665603ull; const unsigned char* b = (const unsigned char*)o.data();
    for (size_t i = 0; !o.empty() && i < (size_t)o.numel() * 4; ++i) hash = (hash ^ b[i]) * 1099511628211ull;
    printf("%s:%s %s\n%s", c.c_str(), f->tiles.c_str(), o.empty() ? "nothing" : std::to_string(hash).c_str(), lines.c_str()); fflush(stdout); _exit(0);
}
