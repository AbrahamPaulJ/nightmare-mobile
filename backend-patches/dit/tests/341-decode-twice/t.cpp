// dit/341: faults of the kinds seen in GitHub #260 (squares of 8x8), #202 (static) and one over the whole picture, put into copies of one clean picture.
#include "pipeline/decode_check.hpp"

#include <algorithm>
#include <cstdarg>
#include <cstdio>
#include <cstdlib>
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
    const float* data() const { return v.data(); }
};
namespace sd { template <typename> using Tensor = Picture; }
// dit/345: the client hangs up at the ask before decode number hangs_up (1 = the second of all)
enum { SD_CANCEL_ALL = 1 };
static int asks = 0, hangs_up = 0, cancel_flag = 0;
static int get_cancel_flag() { return cancel_flag; }
static void pretty_progress(int step, int steps, float) { if (step == 0 && steps == 0 && ++asks == hangs_up) cancel_flag = SD_CANCEL_ALL; }
struct Decoder {
    std::vector<Picture> script;
    size_t calls = 0;
    Picture decode(int, int, int, bool, bool, bool) { return calls < script.size() ? script[calls++] : (++calls, Picture()); }
};
static std::string lines;
static void say(const char* f, ...) {
    char b[600];
    va_list a;
    va_start(a, f);
    vsnprintf(b, sizeof(b), f, a);
    va_end(a);
    lines += b;
    lines += '\n';
}
#define LOG_WARN(...) say(__VA_ARGS__)
#define LOG_INFO(...) say(__VA_ARGS__)
static int64_t ggml_time_ms() { return 0; }
static const char* model_version_to_str[] = {"model"};

static size_t engine(Picture& decoded, std::vector<Picture> more, const char* set, bool decode_video = false) {
    const int version = 0, n_threads = 1, latents = 0, vae_tiling_params = 0;
    const bool circular_x = false, circular_y = false;
    if (set) setenv("NM_DECODE_TWICE", set, 1);
    else unsetenv("NM_DECODE_TWICE");
    auto first_stage_model    = std::make_shared<Decoder>();
    first_stage_model->script = std::move(more);
    lines.clear();
    asks = cancel_flag = 0;
#include "block.inc"
    return first_stage_model->calls;
}

static uint32_t r = 7;
static float rnd() { r = r * 1664525u + 1013904223u; return (float)(r >> 8 & 0xffff) / 65536.f; }
static Picture clean(int W, int H) {
    Picture p;
    p.s = {W, H, 3, 1};
    p.v.resize((size_t)W * H * 3);
    for (int c = 0; c < 3; ++c)
        for (int y = 0; y < H; ++y)
            for (int x = 0; x < W; ++x) p.v[((size_t)c * H + y) * W + x] = 0.5f + 0.4f * std::sin(x * 0.02f + c) * std::cos(y * 0.013f) + 0.02f * rnd();
    return p;
}
struct Rect { int x, y, w, h; };
enum Kind { FLAT, STATIC, ONE_PLANE, ONE_BIT };
static Picture with(Picture p, const std::vector<Rect>& q, Kind k) {
    const int64_t W = p.s[0], H = p.s[1];
    for (auto& a : q)
        for (int c = k == ONE_PLANE || k == ONE_BIT ? 2 : 0; c < 3; ++c)
            for (int64_t y = a.y; y < std::min<int64_t>(a.y + a.h, H); ++y)
                for (int64_t x = a.x; x < std::min<int64_t>(a.x + a.w, W); ++x) {
                    float& f = p.v[(size_t)((c * H + y) * W + x)];
                    if (k == ONE_BIT) { uint32_t u; memcpy(&u, &f, 4); u ^= 1; memcpy(&f, &u, 4); }
                    else f = k == STATIC ? (rnd() > 0.5f ? 1.f : 0.f) : k == FLAT ? 0.3f * c + 0.11f * rnd() : f + 0.25f;
                }
    return p;
}
static int bad = 0;
static void is(bool ok, const char* what) { if (!ok) { printf("FAIL: %s\n%s", what, lines.c_str()); ++bad; } }
static bool eq(const Picture& a, const Picture& b) { return a.s == b.s && memcmp(a.v.data(), b.v.data(), a.v.size() * 4) == 0; }
static bool has(const char* t) { return lines.find(t) != std::string::npos; }

int main() {
    struct Case { int W, H; std::vector<Rect> q; };
    const std::vector<Case> cases = {  // #260's four pictures: sizes and places
        {1024, 576, {{921, 349, 10, 10}}},
        {768, 1152, {{473, 169, 10, 10}, {449, 981, 10, 10}, {461, 981, 10, 10}}},
        {832, 1216, {{465, 1193, 10, 10}, {505, 1193, 10, 10}, {541, 1193, 10, 10}}},
        {832, 1216, {{373, 1069, 10, 10}, {401, 1069, 10, 10}, {417, 1069, 10, 10}}},
        {1020, 1012, {{1012, 1004, 8, 8}, {0, 0, 1, 1}}},  // the last pixels of sides that 8 does not divide
    };
    for (auto& k : cases) {
        const Picture good = clean(k.W, k.H);
        for (Kind kind : {FLAT, STATIC, ONE_PLANE, ONE_BIT}) {
            const Picture spoilt = with(good, k.q, kind);
            Picture p = spoilt;
            is(engine(p, {good, good}, "2") == 2 && eq(p, good) && has("DIFFER") && has("the second in 0, all three differ in 0"), "a fault in the first decode is taken out");
            p = good;
            is(engine(p, {spoilt, good}, "2") == 2 && eq(p, good) && has("the first was wrong in 0") && !has("the second in 0"), "a fault in the second decode is left out");
            p = good;
            is(engine(p, {with(good, {{200, 200, 30, 20}}, STATIC), with(good, k.q, kind)}, "2") == 2 && eq(p, good), "the third decode's own fault does not come in");
            p = spoilt;
            is(engine(p, {with(good, {{300, 304, 40, 20}}, STATIC), good}, "2") == 2 && eq(p, good), "faults in both, in other places");
            p = spoilt;
            is(engine(p, {good}, "1") == 1 && eq(p, spoilt) && has("DIFFER") && has("the first is kept") && !has("third"), "1 only says it");
            p = spoilt;
            is(engine(p, {spoilt}, "2") == 1 && eq(p, spoilt) && has("are equal"), "the same twice is the picture");
            for (const char* off : {(const char*)nullptr, "0", ""}) {
                p = spoilt;
                is(engine(p, {good, good}, off) == 0 && eq(p, spoilt) && lines.empty(), "off is off, without a line");
            }
        }
    }
    const Picture good = clean(832, 1216);
    Picture p = with(good, {{0, 0, 832, 1216}}, ONE_BIT);
    is(engine(p, {good, good}, "2") == 2 && eq(p, good) && has(" 1 places"), "one bit everywhere: the whole second decode");
    const Picture a = with(good, {{100, 100, 20, 20}}, STATIC);
    p = a;
    is(engine(p, {with(good, {{100, 100, 20, 20}}, STATIC), with(good, {{100, 100, 20, 20}}, STATIC)}, "2") == 2 && eq(p, a) && !has("all three differ in 0"), "three different ones: the first, and it is said");
    p = a;
    is(engine(p, {good}, "2") == 2 && eq(p, a) && has("the third failed"), "no third decode: the first is kept");
    p = a;
    is(engine(p, {}, "2") == 1 && eq(p, a) && has("the second decode failed"), "no second decode: the first is kept");
    p = a;
    is(engine(p, {clean(64, 64)}, "2") == 1 && eq(p, a) && has("the second decode failed"), "a second decode of another size is none");
    p = a;
    is(engine(p, {good, good}, "2", true) == 0 && eq(p, a), "a clip is not decoded twice");
    hangs_up = 1;
    p = a;
    is(engine(p, {good, good}, "2") == 0 && eq(p, a) && has("cancelled, not compared") && !has("failed") && !has("DIFFER"), "a hang-up before the second decode: none is made");
    hangs_up = 2;
    p = a;
    is(engine(p, {good, good}, "2") == 1 && eq(p, a) && has("cancelled before the third") && !has("failed") && !has("DIFFER"), "a hang-up before the third decode: it is not made");
    hangs_up = 0;
    p = with(good, {{473, 169, 10, 10}}, FLAT);
    engine(p, {good, good}, "2");
    is(has("place 1: x 473 to 482, y 169 to 178"), "the place is named to the pixel");
    std::vector<Rect> many;
    for (int i = 0; i < 20; ++i) many.push_back({40 * i, 500, 8, 8});
    p = with(good, many, FLAT);
    engine(p, {good, good}, "2");
    is(has("place 12:") && !has("place 13:") && has("20 places") && eq(p, good), "twelve places are listed, all are counted and mended");
    if (bad) return printf("%d checks failed\n", bad), 1;
    printf("341: a picture decoded twice: all checks passed\n");
}
