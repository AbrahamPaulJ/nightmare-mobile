// dit/280: the adapter's names, the character's tokens from a mask, and the kept K and V with each head's gain.
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <string>

#include "model/diffusion/moss_snapref.hpp"
#include "name_conversion.h"

int main() {
    int bad    = 0;
    auto check = [&](bool ok, const std::string& what) { printf("%s %s\n", ok ? "ok  " : "FAIL", what.c_str()); bad += !ok; };
    const struct { const char *in, *out; } names[] = {
        {"read.layers.7.ffn_up_gate.lora_down", "lora.snapref_ref.model.diffusion_model.layers.7.proj.ffn_up_gate.weight.lora_down"},
        {"draw.layers.41.q.lora_up", "lora.snapref_tgt.model.diffusion_model.layers.41.proj.q.weight.lora_up"},
        {"multi.read.layers.0.o.lora_down", "lora.snapref_duo_ref.model.diffusion_model.layers.0.proj.o.weight.lora_down"},
        {"multi.draw.layers.3.o.lora_up", "lora.snapref_duo_tgt.model.diffusion_model.layers.3.proj.o.weight.lora_up"},
        {"lam", "lora.snapref_lam"}, {"role", "lora.snapref_role"}, {"multi.lam", "lora.snapref_duo_lam"}, {"multi.role", "lora.snapref_duo_role"}};
    for (const auto& n : names) {
        const std::string got = convert_tensor_name(std::string("lora.moss_snapref.") + n.in, VERSION_MOSS_IMAGE);
        check(got == n.out, std::string(n.in) + " -> " + got);
    }

    const char* file = "/tmp/keep280.pgm";
    auto write = [&](const std::string& head, const std::vector<uint8_t>& px) {
        FILE* f = fopen(file, "wb");
        fwrite(head.data(), 1, head.size(), f);
        fwrite(px.data(), 1, px.size(), f);
        fclose(f);
    };
    std::vector<uint8_t> px(64 * 32, 0);  // 4 x 2 tokens of 16: the second one full, the last one 40 %, the fifth one half
    for (int y = 0; y < 32; y++) for (int x = 0; x < 64; x++) {
        if (y < 16 && x >= 16 && x < 32) px[y * 64 + x] = 255;
        if (y >= 16 && x >= 48) px[y * 64 + x] = 102;
        if (y >= 16 && x < 8) px[y * 64 + x] = 255;
    }
    write("P5 64 32 255\n", px);
    using V = std::vector<int32_t>;
    check(MossSnapRef::kept_tokens(MossSnapRef::read_pgm(file), 4, 2) == V({1, 4}), "a token stays from half white on");
    check(MossSnapRef::kept_tokens(MossSnapRef::read_pgm(file), 2, 1).size() == 2, "a mask that finds nothing keeps every token");
    write("P5 4 2 255\n", {0, 255, 0, 0, 255, 0, 0, 0});
    check(MossSnapRef::kept_tokens(MossSnapRef::read_pgm(file), 8, 4) == V({2, 3, 10, 11, 16, 17, 24, 25}), "a mask smaller than the tokens");
    px.assign(62 * 32, 0);  // 62 x 32 on 48 x 32: 7 columns cut on the left, so the first token is columns 7 to 22. Squeezed, it would be 0 to 19
    for (int y = 0; y < 32; y++) for (int x = 7; x < 15; x++) px[y * 62 + x] = 255;
    write("P5 62 32 255\n", px);
    check(MossSnapRef::kept_tokens(MossSnapRef::read_pgm(file), 3, 2) == V({0, 3}), "the mask is cut as the picture is");
    auto fit = [](int w, int h, int rw, int rh) { const auto f = MossSnapRef::cover(w, h, rw, rh); return std::vector<int64_t>{f.w, f.h, f.x, f.y}; };
    using F = std::vector<int64_t>;
    check(fit(1000, 1500, 576, 880) == F({587, 880, 5, 0}) && fit(1500, 1000, 880, 576) == F({880, 587, 0, 5}) && fit(512, 768, 512, 768) == F({512, 768, 0, 0}),
          "scaled to cover, cut in the middle");
    write("P5 64 32 255\n", std::vector<uint8_t>(9, 255));
    check(MossSnapRef::read_pgm(file).px.empty(), "a file cut short is no mask");
    write("P6 4 2 255\n", px);
    check(MossSnapRef::read_pgm(file).px.empty(), "a colour picture is no mask");
    check(MossSnapRef::kept_tokens(MossSnapRef::read_pgm("/tmp/none280"), 3, 1) == V({0, 1, 2}), "no file keeps every token");

    std::vector<ggml_fp16_t> in(2 * 3 * 2), out(2 * 4 * 2, ggml_fp32_to_fp16(-9.f));  // 2 channels, 3 tokens, 2 heads -> tokens 1, 2 of 4
    for (size_t i = 0; i < in.size(); i++) in[i] = ggml_fp32_to_fp16((float)i);
    const float gain[2] = {2.f, -0.5f};
    MossSnapRef::gather(in.data(), 2, 3, 2, {0, 2}, gain, out.data(), 1, 4);
    const float want[16] = {-9, -9, 0, 2, 8, 10, -9, -9, -9, -9, -3, -3.5f, -5, -5.5f, -9, -9};
    bool same = true;
    for (int i = 0; i < 16; i++) same = same && ggml_fp16_to_fp32(out[i]) == want[i];
    check(same, "the kept rows, each head times its gain, at their place");

    auto strength = [](const char* s) { s ? setenv("NM_SNAPREF_STRENGTH", s, 1) : unsetenv("NM_SNAPREF_STRENGTH"); return MossSnapRef::strength(); };
    check(strength(nullptr) == 1 && strength("x") == 1 && strength("nan") == 1 && strength("-1") == 1, "nonsense is the trained strength");
    check(strength("0") == 0 && strength("0.0") == 0, "0 is no reading at all");
    auto known = [](const char* m) { m ? setenv("NM_SNAPREF_MODE", m, 1) : unsetenv("NM_SNAPREF_MODE"); return MossSnapRef::mode_known(); };
    check(!known("style") && !known("cs") && !known("x") && known("char") && known("duo") && known(nullptr), "a style or a mix is no character");
    check(strength("0.5") == 0.5f && strength("9") == 2 && strength("0.001") == 0.05f, "linear, held to 0.05 .. 2");
    auto pixels = [](const char* s) { s ? setenv("NM_SNAPREF_PIXELS", s, 1) : unsetenv("NM_SNAPREF_PIXELS"); return MossSnapRef::max_pixels(); };
    check(pixels(nullptr) == 524288 && pixels("9999999") == 524288 && pixels("393216") == 393216, "never more than half a megapixel");
    remove(file);
    return bad != 0;
}
