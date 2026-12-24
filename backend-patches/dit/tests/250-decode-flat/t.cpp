// dit/250: which decodes are called flat (GitHub #219), on the engine's own decode_check.hpp
#include "pipeline/decode_check.hpp"
#include <cstdio>
#include <functional>
#include <vector>
static int bad = 0;
static void is(const char* name, bool want, int F, const std::function<float(int, int, int, int)>& px) {
    const int W = 96, H = 64, C = 3;
    std::vector<float> f((size_t)W * H * F * C);
    for (int c = 0; c < C; ++c) for (int t = 0; t < F; ++t) for (int y = 0; y < H; ++y) for (int x = 0; x < W; ++x)
        f[(((size_t)c * F + t) * H + y) * W + x] = px(c, t, y, x);
    const float s = nm_flat_spread(f.data(), W, H, F, C); const bool got = s <= NM_FLAT_SPREAD;
    printf("%s %-52s spread %.5f, %s\n", got == want ? "ok  " : "BAD ", name, s, got ? "FLAT" : "not flat"); bad += got != want;
}
int main() {
    const float L = 1.f / 255.f; const auto noise = [](int a, int b, int c, int d) { return (float)((a * 7919 + b * 104729 + c * 1299709 + d * 15485863) % 1000) / 1000.f; };
    is("a black clip", true, 49, [&](int, int, int, int) { return 0.f; });
    is("a clip of one brown, each channel another value", true, 49, [&](int c, int, int, int) { return 0.2f + 0.15f * c; });
    is("one colour with a rounding's noise", true, 25, [&](int c, int t, int y, int x) { return 0.5f + 0.5f * L * noise(c, t, y, x); });
    is("a picture of one colour (one frame)", true, 1, [&](int, int, int, int) { return 0.4f; });
    is("a clip that is no number", true, 9, [&](int, int, int, int) { return NAN; });
    is("a night scene: black with 5 levels of grain", false, 49, [&](int c, int t, int y, int x) { return 5 * L * noise(c, t, y, x); });
    is("black, one small lamp in one frame", false, 49, [&](int, int t, int y, int x) { return t == 30 && y > 40 && y < 44 && x > 50 && x < 54 ? 0.3f : 0.f; });
    is("a fade: each frame flat, the frames differ", false, 25, [&](int, int t, int, int) { return t / 25.f; });
    is("detail in the blue channel alone", false, 9, [&](int c, int, int, int x) { return c == 2 ? x / 960.f : 0.1f; });
    is("a soft grey gradient", false, 9, [&](int, int, int y, int) { return 0.5f + y / 1000.f; });
    return bad ? 1 : 0;
}
