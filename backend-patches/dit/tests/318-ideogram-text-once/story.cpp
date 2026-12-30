// dit/318: many requests in one process and one context. story DIT LLM VAE LORA A.ppm B.ppm EDITS(0|1): a line a picture: name, hash of its pixels, how often the
// text was projected, how often it was taken from the step before, the prompts' token counts.
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <fstream>
#include <string>
#include <vector>
#include "stable-diffusion.h"
static int projected, taken, segments; static std::string tokens;
static void on_log(sd_log_level_t, const char* t, void*) {
    if (const char* p = strstr(t, "the prompt's ")) { projected++; tokens += std::to_string(atoi(p + 13)) + ","; }
    if (strstr(t, "taken from the step before")) taken++;
    if (strstr(t, "executing segment") && strstr(t, "ideogram4")) segments++;
    fputs(t, stderr);
}
struct Pic { sd_image_t i{}; std::vector<uint8_t> d; };
static Pic read(const char* p) {
    Pic r; std::ifstream f(p, std::ios::binary); std::string m; int w, h, top; if (!(f >> m >> w >> h >> top)) exit(2);
    f.get(); r.d.resize(size_t(w) * h * 3); f.read((char*)r.d.data(), r.d.size()); r.i.width = w; r.i.height = h; r.i.channel = 3; return r;
}
int main(int, char** v) {
    sd_set_log_callback(on_log, nullptr);
    sd_ctx_params_t c; sd_ctx_params_init(&c);
    c.diffusion_model_path = v[1]; c.llm_path = v[2]; c.vae_path = v[3]; c.n_threads = 4; c.lora_apply_mode = getenv("STORY_MERGED") ? LORA_APPLY_IMMEDIATELY : LORA_APPLY_AT_RUNTIME; c.rng_type = CPU_RNG;
    if (const char* m = getenv("STORY_VRAM")) c.max_vram = m;
    sd_ctx_t* ctx = new_sd_ctx(&c); if (!ctx) { puts("no context"); return 1; }
    Pic a = read(v[5]), b = read(v[6]); a.i.data = a.d.data(); b.i.data = b.d.data(); sd_image_t refs[2] = {a.i, b.i};
    float sigmas[4] = {1.f, 0.9376f, 0.684f, 0.f};
    const char *A = "a red ball on a hill", *B = "a blue cup on a hill"; int bad = 0;
    auto draw = [&](const char* name, const char* prompt, const char* no, float cfg, float lora, int w, int batch, int nref) {
        sd_img_gen_params_t g; sd_img_gen_params_init(&g); sd_lora_t l{false, lora, v[4]};
        if (lora != 0) { g.loras = &l; g.lora_count = 1; }
        g.prompt = prompt; g.negative_prompt = no; g.width = w; g.height = 256; g.seed = 46; g.strength = 1; g.batch_count = batch;
        g.sample_params.sample_steps = 3; g.sample_params.custom_sigmas = sigmas; g.sample_params.custom_sigmas_count = 4;
        g.sample_params.guidance.txt_cfg = cfg; g.sample_params.sample_method = EULER_SAMPLE_METHOD;
        if (nref) { g.ref_images = refs; g.ref_images_count = nref; }
        projected = taken = segments = 0; tokens.clear(); sd_image_t* px = nullptr; int n = 0;
        if (!generate_image(ctx, &g, &px, &n) || n != batch) { printf("%s FAILED\n", name); bad++; return; }
        for (int k = 0; k < n; k++) {
            unsigned long long h = 1469598103934665603ull; for (size_t i = 0; i < size_t(px[k].width) * px[k].height * px[k].channel; i++) h = (h ^ px[k].data[i]) * 1099511628211ull;
            printf("%s%d %016llx %d %d %s %d\n", name, k, h, projected, taken, tokens.empty() ? "-" : tokens.c_str(), segments);
        }
        free_sd_images(px, n);
    };
    draw("first", A, "", 1, 0, 256, 1, 0);
    draw("prompt", B, "", 1, 0, 256, 1, 0);
    draw("again", A, "", 1, 0, 256, 1, 0);
    draw("negative", A, B, 4, 0, 256, 1, 0);
    draw("lora", A, "", 1, 1.f, 256, 1, 0);
    draw("strength", A, "", 1, .5f, 256, 1, 0);
    draw("nolora", A, "", 1, 0, 256, 1, 0);
    draw("size", A, "", 1, 0, 320, 1, 0);
    draw("batch", A, "", 1, 0, 256, 2, 0);
    if (v[7][0] == '1') {
        draw("edit", A, "", 1, 0, 256, 1, 1);
        draw("edit2", A, "", 1, 0, 256, 1, 2);
        draw("after", A, "", 1, 0, 256, 1, 0);
    }
    free_sd_ctx(ctx);
    return bad != 0;
}
