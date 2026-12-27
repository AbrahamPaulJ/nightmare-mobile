// dit/298: what makes two encodings the same one, and what does not
#include <cstdio>
#include <cstdlib>
#include "model/vae/nm_encoded_pictures.hpp"
static int bad = 0;
static void want(bool ok, const char* what) { if (!ok) { printf("WRONG: %s\n", what); bad++; } }
int main() {
    sd::Tensor<float> x({64, 48, 3, 1}), y({48, 64, 3, 1});
    for (int64_t i = 0; i < x.numel(); ++i) x.data()[i] = y.data()[i] = (float)(i % 251) / 255.f;
    const sd_tiling_params_t t = {false, false, 0, 0, 0.5f, 0, 0, nullptr};
    auto key = [&](const sd::Tensor<float>& p, sd_tiling_params_t s, bool cx = false, bool cy = false, const char* l = "") { return nm::encoded_key(p, s, cx, cy, l); };
    const std::string k = key(x, t);
    auto same = x;
    want(key(same, t) == k, "a copy of the picture has the same key");
    want(key(y, t) != k, "the same numbers in another shape");
    for (int64_t i : {(int64_t)0, x.numel() / 2, x.numel() - 1}) { auto z = x; z.data()[i] += 1.f / 255.f; want(key(z, t) != k, "one value changed"); }
    { auto z = x; std::swap(z.data()[10], z.data()[11]); want(key(z, t) != k, "two values changed places"); }
    { auto s = t; s.enabled = true; want(key(x, s) != k, "tiles"); auto u = s; u.tile_size_x = 16; want(key(x, u) != key(x, s), "another tile size"); }
    { auto s = t; s.target_overlap = 0.25f; want(key(x, s) != k, "another overlap"); }
    { auto s = t; s.extra_tiling_args = "a=1"; want(key(x, s) != k, "extra tile settings"); }
    want(key(x, t, true) != k && key(x, t, false, true) != k && key(x, t, true) != key(x, t, false, true), "wrap-around");
    want(key(x, t, false, false, "a.safetensors*1") != k, "a LoRA");
    auto cfg = [](const char* v) { v ? setenv("NM_KEEP_ENCODED", v, 1) : unsetenv("NM_KEEP_ENCODED"); return nm::keep_encoded_config(); };
    want(!cfg(nullptr).enabled && !cfg("").enabled && !cfg("0").enabled && !cfg("on").enabled && !cfg("-1").enabled, "off unless a number of pictures is given");
    want(cfg("8").enabled && cfg("8").max_entries == 8, "8 pictures");
    // the last used stay; a failed encode is not kept
    nm::EncodedPictures p; auto c = cfg("2"); int runs = 0; nm::EncodedPictures::Result r;
    auto get = [&](const char* k, bool fail = false) { p.get_or_compute(c, k, true, [&] { runs++; return fail ? sd::Tensor<float>() : x; }, [&](const sd::Tensor<float>& v) { return v.empty() ? c.max_bytes + 1 : (size_t)v.numel() * 4; }, &r); return r == nm::EncodedPictures::Result::HIT; };
    want(!get("a") && !get("b") && get("a") && !get("c") && get("a") && !get("b"), "the least recently used goes first");
    want(!get("f", true) && !get("f", true) && !get("f"), "a failed encode is tried again");
    printf(bad ? "298: %d WRONG\n" : "298: keys and places OK\n", bad);
    return bad != 0;
}
