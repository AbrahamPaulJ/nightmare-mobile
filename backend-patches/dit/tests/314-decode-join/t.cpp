// dit/314: static rectangles of the sizes and at the places seen in GitHub #202, put into copies of one clean picture. Joined, it must be the clean one.
#include "pipeline/decode_check.hpp"

#include <algorithm>
#include <cstdarg>
#include <cstdio>
#include <cstring>
#include <memory>
#include <string>
#include <vector>

struct Picture {
    std::vector<int64_t> s;
    std::vector<float> v;
    bool empty() const { return v.empty(); }
    const std::vector<int64_t>& shape() const { return s; }
    int64_t dim() const { return (int64_t)s.size(); }
    int64_t numel() const { return (int64_t)v.size(); }
    float* data() { return v.data(); }
};
struct Decoder {
    std::vector<Picture> script;
    size_t calls = 0;
    Picture decode(int, int, int, bool, bool, bool) { return calls < script.size() ? script[calls++] : (++calls, Picture()); }
};
static std::string line;
static void say(const char* f, ...) {
    char b[600];
    va_list a;
    va_start(a, f);
    vsnprintf(b, sizeof(b), f, a);
    va_end(a);
    line = b;
}
#define LOG_WARN(...) say(__VA_ARGS__)
#define LOG_INFO(...) say(__VA_ARGS__)
static const char* model_version_to_str[] = {"model"};

// the engine's lines, as decode_first_stage has them after the first decode; returns how often it decoded again
static size_t engine(Picture& decoded, std::vector<Picture> more, bool decode_video = false) {
    const int decode_retry = 1, version = 0, n_threads = 1, latents = 0, vae_tiling_params = 0;
    const bool circular_x = false, circular_y = false;
    auto first_stage_model = std::make_shared<Decoder>();
    first_stage_model->script = std::move(more);
    line.clear();
#include "block.inc"
    return first_stage_model->calls;
}

struct Rect { int x0, x1, y0, y1; };
static const std::vector<Rect> ONE = {{44, 146, 268, 310}, {138, 274, 334, 430}, {692, 776, 662, 704}, {98, 278, 726, 822}};
static const std::vector<Rect> TWO = {{90, 294, 274, 370}, {210, 430, 622, 718}, {234, 422, 774, 870}, {176, 266, 732, 774}};
// the same sizes where they touch none of ONE
static const std::vector<Rect> APART = {{520, 724, 274, 370}, {400, 620, 560, 656}, {500, 688, 800, 896}, {850, 940, 732, 774}};
static std::vector<Rect> moved(std::vector<Rect> r, int dx, int dy) {
    for (auto& q : r) q.x0 += dx, q.x1 += dx, q.y0 += dy, q.y1 += dy;
    return r;
}
static Picture clean(int W = 1024, int H = 1024, int F = 0) {
    Picture p;
    p.s = F ? std::vector<int64_t>{W, H, F, 3} : std::vector<int64_t>{W, H, 3, 1};
    for (int c = 0; c < 3; ++c) for (int t = 0; t < (F ? F : 1); ++t) for (int y = 0; y < H; ++y) for (int x = 0; x < W; ++x) {
        const float grain = (float)((x * 7919 + y * 104729 + c * 1299709 + t) % 101) / 2000.f;
        p.v.push_back(y < 300 && x < 200 ? 0.f : x > 900 ? 1.f : 0.2f + 0.3f * (x + y) / (W + H) + 0.1f * c + grain);  // some pure black and white too
    }
    return p;
}
static uint32_t r = 1;
static Picture with(Picture p, const std::vector<Rect>& rects) {
    const int64_t W = p.s[0], H = p.s[1];
    for (const auto& q : rects) for (int64_t c = 0; c < p.numel() / (W * H); ++c) for (int y = q.y0; y < q.y1; ++y) for (int x = q.x0; x < q.x1; ++x) {
        r = r * 1664525u + 1013904223u;
        p.v[(c * H + y) * W + x] = (r >> 31) ? 1.f : 0.f;
    }
    return p;
}
static bool equal(const Picture& a, const Picture& b) { return a.v.size() == b.v.size() && !memcmp(a.v.data(), b.v.data(), a.v.size() * sizeof(float)); }
static int wrong = 0;
static void is(bool ok, const char* what) {
    printf("%s %s\n       %s\n", ok ? "ok  " : "FAIL", what, line.empty() ? "(no line)" : line.c_str());
    wrong += !ok;
}

int main() {
    const Picture C = clean();
    {
        Picture d = C; size_t n = engine(d, {});
        is(n == 0 && equal(d, C) && line.empty(), "a clean decode: no second decode, nothing said, no byte changed");
    }
    {
        Picture d = with(C, ONE); size_t n = engine(d, {C});
        is(n == 1 && equal(d, C), "a clean second decode: the clean picture");
    }
    {
        Picture d = with(C, ONE); size_t n = engine(d, {with(C, APART)});
        is(n == 1 && equal(d, C), "static in both, nowhere the same: two decodes give the clean picture, byte for byte");
    }
    {
        Picture d = with(C, ONE); size_t n = engine(d, {with(C, TWO), with(C, moved(ONE, 500, -200))});
        is(n == 2 && equal(d, C), "the rectangles of both pictures, which overlap: a third decode, the clean picture");
    }
    bool all = true;
    for (int dx = 0; dx < 8; ++dx) {  // every way a rectangle can lie on the blocks
        Picture d = with(C, moved(ONE, dx, dx * 3)); size_t n = engine(d, {with(C, moved(APART, 7 - dx, 5 * dx))});
        all = all && n == 1 && equal(d, C);
    }
    is(all, "the same, moved by 0 to 7 pixels: every way a rectangle can lie on the blocks");
    {
        const Rect same = {400, 502, 500, 542};
        Picture d = with(C, {ONE[0], ONE[3], same}); size_t n = engine(d, {with(C, {{600, 800, 100, 196}, same}), with(C, {same})});
        bool rest = true;
        for (int c = 0; c < 3; ++c) for (int y = 0; y < 1024; ++y) for (int x = 0; x < 1024; ++x) {
            if (x < same.x0 || x >= same.x1 || y < same.y0 || y >= same.y1) rest = rest && d.v[(c * 1024 + y) * 1024 + x] == C.v[(c * 1024 + y) * 1024 + x];
        }
        is(n == 2 && !equal(d, C) && rest && line.find("1 still static") != std::string::npos, "CONTROL, one place static in all three: said so, and the rest is clean");
    }
    {
        // the third decode's own rectangle reaches over the edge of the place: it is not taken half
        const Rect both = {400, 502, 500, 542};
        Picture d = with(C, {both}); const Picture a = d; size_t n = engine(d, {with(C, {both}), with(C, {{490, 700, 480, 576}})});
        bool outside = true;
        for (int c = 0; c < 3; ++c) for (int y = 0; y < 1024; ++y) for (int x = 504; x < 1024; ++x) outside = outside && d.v[(c * 1024 + y) * 1024 + x] == C.v[(c * 1024 + y) * 1024 + x];
        is(n == 2 && outside && line.find("1 still static") != std::string::npos, "a third decode that is static across the edge brings nothing of its own in");
    }
    {
        Picture d = with(C, ONE); size_t n = engine(d, {with(C, {{0, 1024, 0, 1024}}), C});
        is(n == 2 && equal(d, C), "a second decode that is static all over, a clean third");
    }
    {
        Picture d = with(C, ONE); size_t n = engine(d, {with(C, TWO)});
        is(n == 2 && !d.empty() && line.find("2 passes joined") != std::string::npos, "the third decode fails: the first two are kept, joined");
    }
    {
        Picture near = C; for (auto& f : near.v) f = f > 0.f && f < 1.f ? f + 0.0002f : f;
        Picture d = with(C, ONE); size_t n = engine(d, {near});
        float worst = 0; for (size_t i = 0; i < d.v.size(); ++i) worst = std::max(worst, std::fabs(d.v[i] - C.v[i]));
        is(n == 1 && worst < 0.001f, "decodes that differ by a twentieth of a level: joined, no edge above it");
    }
    {
        const Picture K = clean(1000, 750);  // sides that are no multiple of 8 or 16
        Picture d = with(K, {{900, 1000, 700, 750}}); size_t n = engine(d, {with(K, {{0, 90, 0, 42}})});
        is(n == 1 && equal(d, K), "rectangles in the corners of an odd size");
    }
    {
        const Picture K = with(C, {{300, 420, 300, 420}});  // a picture that is meant to hold static
        Picture d = K; size_t n = engine(d, {K});
        is(n == 1 && equal(d, K) && line.find("both passes agree") != std::string::npos, "static that is the picture: kept, as before");
    }
    {
        const Picture K = clean(320, 320, 3);
        Picture d = with(K, {{40, 140, 60, 156}}); size_t n = engine(d, {K, K}, true);
        is(n == 1 && equal(d, K) && line.find("second pass kept") != std::string::npos, "a clip: one more decode at most, the better one, as before");
    }
    return wrong ? 1 : 0;
}
