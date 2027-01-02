// dit/342: a clip piece of H3's sizes (tiles of 16 x 16 latents, 16 px each), where every tile is a little off by itself as a transformer's tiles are. The
// fault is GitHub #246's: a block of 192 tokens of one tile, 12 rows of 16, turned into noise.
#include "runtime/tiling.h"

#include <cmath>
#include <cstdio>
#include <cstring>
#include <limits>

#include "core/util.h"
void pretty_progress(int, int, float) {}
void log_printf(sd_log_level_t, const char*, int, const char*, ...) {}

static const int F = 3, C = 3;  // frames, channels
static uint32_t r = 7;
static float rnd() { r = r * 1664525u + 1013904223u; return (float)(r >> 8 & 0xffff) / 65536.f; }
struct Fault { int tile; int plane; int row; float value; bool noise; };
using T = sd::Tensor<float>;

static T decode(int w, int h, float off, Fault q, float* worst) {  // w, h in latents
    T z = T::zeros({w, h, 1, 1});
    for (int y = 0; y < h; ++y) for (int x = 0; x < w; ++x) z.data()[y * w + x] = y * 1000.f + x;
    int k = 0;
    uint32_t keep = r;
    r = 99;
    auto one = [&](const T& in) {
        const int iw = in.shape()[0], ih = in.shape()[1], W = iw * 16, H = ih * 16;
        const int x0 = (int)in.data()[0] % 1000 * 16, y0 = (int)in.data()[0] / 1000 * 16;
        T out = T::zeros({W, H, F, C});
        for (int p = 0; p < F * C; ++p) {
            const float shift = off * (rnd() - 0.5f);
            for (int y = 0; y < H; ++y) for (int x = 0; x < W; ++x) {
                const float gx = (x0 + x) * 0.05f + p, gy = (y0 + y) * 0.031f;
                out.data()[((size_t)p * H + y) * W + x] = 0.5f + 0.3f * std::sin(gx) * std::cos(gy) + 0.1f * std::sin((x0 + x) * 1.3f) * std::sin((y0 + y) * 1.7f) + shift;
            }
        }
        if (k == q.tile) for (int y = q.row * 16; y < std::min(H, q.row * 16 + 192); ++y) for (int x = 0; x < W; ++x)
            out.data()[((size_t)q.plane * H + y) * W + x] = q.noise ? rnd() : q.value;
        ++k;
        return out;
    };
    T out = process_tiles_2d(z, w * 16, h * 16, 16, 16 < w ? 16 : w, 16 < h ? 16 : h, 0.25f, false, false, one, true, worst);
    r = keep;
    return out;
}
static bool eq(const T& a, const T& b) { return a.numel() == b.numel() && memcmp(a.data(), b.data(), a.numel() * 4) == 0; }
static int bad = 0;
static void is(bool ok, const char* what) { if (!ok) { printf("FAIL: %s\n", what); ++bad; } }

int main() {
    const Fault none{-1, 0, 0, 0.f, false};
    const float limit = 20 / 255.f;
    struct Size { int w, h, tiles; };
    for (Size s : {Size{40, 24, 8}, Size{52, 30, 15}, Size{30, 52, 15}, Size{33, 33, 9}}) {
        float w = 0.f;
        const T plain = decode(s.w, s.h, 6 / 255.f, none, nullptr), with = decode(s.w, s.h, 6 / 255.f, none, &w);
        is(eq(plain, with), "the check changes no bit");
        is(w > 0.f && w < 6.1f / 255.f, "tiles that differ by up to 6 levels are measured as that");
        printf("%d x %d: clean tiles differ by %.1f of 255", s.w * 16, s.h * 16, w * 255);
        float least = 1e9f;
        int n = 0;
        for (int t = 0;; ++t) {
            float seen = 0.f;
            const T f = decode(s.w, s.h, 6 / 255.f, {t, F * C - 1, 2 + t % 3, 0.f, true}, &seen);
            if (eq(f, plain)) break;
            ++n;
            least = std::min(least, seen);
        }
        is(n >= 4, "every tile was spoilt once");
        is(least > 2 * limit, "192 tokens of noise in any one tile stand out");
        printf(", with a block of noise in one of %d tiles by %.1f or more\n", n, least * 255);
    }
    float w = 0.f;
    decode(16, 16, 0.02f, none, &w);
    is(w == 0.f, "one tile has no neighbour");

    const int W = 40, H = 24;
    const T clean = decode(W, H, 6 / 255.f, none, nullptr);
    auto play = [&](std::vector<Fault> script, NmTileCheck& c) {
        size_t i = 0;
        T out = c.run<T>(limit, [&](float* worst) { return i < script.size() ? decode(W, H, 6 / 255.f, script[i++], worst) : (++i, T()); });
        return std::make_pair(out, i);
    };
    const Fault bad1{4, 3, 2, 0.f, true}, bad2{1, 5, 1, 3.f, false}, mild{2, 0, 2, 0.f, true}, nan{3, 1, 3, std::numeric_limits<float>::quiet_NaN(), false};
    { NmTileCheck c; auto o = play({none}, c); is(o.second == 1 && eq(o.first, clean) && c.again == 0 && c.pieces == 1, "a clean piece is decoded once"); }
    { NmTileCheck c; auto o = play({bad1, none}, c); is(o.second == 2 && eq(o.first, clean) && c.mended == 1 && c.worst < limit && c.before > limit, "a faulty piece is replaced"); }
    { NmTileCheck c; auto o = play({nan, none}, c); is(o.second == 2 && eq(o.first, clean) && c.mended == 1, "values that are no numbers are a fault"); }
    { NmTileCheck c; auto o = play({bad1, bad1}, c); is(o.second == 2 && eq(o.first, decode(W, H, 6 / 255.f, bad1, nullptr)) && c.again == 1 && c.mended == 0, "the same twice is the picture"); }
    { NmTileCheck c; auto o = play({bad1}, c); is(o.second == 2 && eq(o.first, decode(W, H, 6 / 255.f, bad1, nullptr)) && c.mended == 0, "a second decode that fails changes nothing"); }
    { NmTileCheck c; float a = 0, b = 0; decode(W, H, 6 / 255.f, mild, &a); decode(W, H, 6 / 255.f, bad2, &b);
      auto o = play({mild, bad2}, c); is(a > limit && b > a && eq(o.first, decode(W, H, 6 / 255.f, mild, nullptr)) && c.mended == 0, "a second decode that is worse is not taken"); }
    { NmTileCheck c; auto o = play({}, c); is(o.first.empty() && o.second == 1, "a failed decode stays failed"); }
    // dit/346: what the log says of each piece that was decoded again, and nothing of the others
    auto ends = [](const std::string& s, const char* e) { const std::string x = e; return s.size() > x.size() && s.compare(s.size() - x.size(), x.size(), x) == 0; };
    { NmTileCheck c; play({none}, c); is(c.alarm.empty(), "no line for a clean piece"); play({bad1, none}, c); is(c.alarm.compare(0, 8, "piece 2,") == 0 && ends(c.alarm, ", other bytes, taken"), "the line of a piece that was replaced");
      play({bad1, bad1}, c); is(c.alarm.compare(0, 8, "piece 3,") == 0 && ends(c.alarm, ", the same bytes, not taken"), "the line of a piece that came out the same"); play({mild, bad2}, c); is(ends(c.alarm, ", other bytes, not taken"), "the line of a second decode that is worse");
      play({bad1}, c); is(ends(c.alarm, ": that failed"), "the line of a second decode that failed"); play({none}, c); is(c.alarm.empty(), "the line goes with its piece"); }
    if (bad) return printf("%d checks failed\n", bad), 1;
    printf("342: tiles compared where they overlap: all checks passed\n");
}
