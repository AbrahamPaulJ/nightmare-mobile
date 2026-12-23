#include <cstdio>
#include <cstdint>
#include <vector>

#include "pipeline/decode_check.hpp"

struct Decoded {
    std::vector<int64_t> s;
    std::vector<float> v;
    Decoded(std::vector<int64_t> shape) : s(shape) {
        size_t n = 1;
        for (auto d : s) n *= (size_t)d;
        v.assign(n, 0.5f);
    }
    const std::vector<int64_t>& shape() const { return s; }
    int64_t dim() const { return (int64_t)s.size(); }
    int64_t numel() const { return (int64_t)v.size(); }
    float* data() { return v.data(); }
    // a 16x16 cell of static, in one plane
    void spoil(int64_t plane, int64_t cx, int64_t cy) {
        static uint32_t r = 1;
        for (int y = 0; y < 16; ++y) {
            for (int x = 0; x < 16; ++x) {
                r = r * 1664525u + 1013904223u;
                v[(plane * s[1] + cy * 16 + y) * s[0] + cx * 16 + x] = (r >> 31) ? 1.f : 0.f;
            }
        }
    }
};

static bool asks(Decoded& decoded, bool decode_video) {
#include "lines.inc"
    return bad >= NM_STATIC_CELLS;
}

int main() {
    int wrong = 0;
    auto check = [&](Decoded& d, bool video, bool want, const char* what) {
        const bool got = asks(d, video);
        printf("%s %s: %s\n", got == want ? "ok  " : "FAIL", what, got ? "decoded again" : "kept");
        wrong += got != want;
    };
    const int64_t T = 49;  // [W, H, frames, channels]
    {
        Decoded d({832, 480, T, 3});
        for (int64_t t : {0, 12, 24, 36})
            for (int64_t c = 0; c < 3; ++c) d.spoil(c * T + t, 5, 7);
        check(d, true, false, "a clip, one cell in each of four frames");
    }
    {
        Decoded d({832, 480, T, 3});
        for (int64_t i = 0; i < 4; ++i)
            for (int64_t c = 0; c < 3; ++c) d.spoil(c * T + 24, 5 + i, 7);
        check(d, true, true, "a clip, four cells of one frame");
    }
    {
        Decoded d({832, 480, T, 3});
        check(d, true, false, "a clean clip");
    }
    {
        Decoded d({1024, 1024, 3, 1});
        for (int64_t i = 0; i < 4; ++i)
            for (int64_t c = 0; c < 3; ++c) d.spoil(c, 20 + i, 30);
        check(d, false, true, "a picture, four cells");
    }
    {
        Decoded d({1024, 1024, 3, 1});
        for (int64_t i = 0; i < 3; ++i)
            for (int64_t c = 0; c < 3; ++c) d.spoil(c, 20 + i, 30);
        check(d, false, false, "a picture, three cells");
    }
    return wrong ? 1 : 0;
}
