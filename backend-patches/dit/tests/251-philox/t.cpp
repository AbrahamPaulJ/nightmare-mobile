// dit/251: the noise of every seed is the same, bit for bit, and quick. usage: t <out file> ; prints ns a number
#include <chrono>
#include <cstdint>
#include <cstdio>
#include <memory>
#include "core/rng_philox.hpp"
int main(int c, char** v) {
    FILE* f = fopen(v[1], "wb");
    const uint64_t seeds[] = {0, 1, 42, 1096132848, 0xFFFFFFFFull, 0x100000000ull, 0xFEDCBA9876543210ull, ~0ull};
    for (uint64_t s : seeds) {
        PhiloxRNG r(s);
        for (uint32_t n : {1u, 3u, 65536u, 100003u}) { auto x = r.randn(n); fwrite(x.data(), 4, n, f); }  // the offset moves on by one a call
        r.manual_seed(s + 7); auto x = r.randn(1000); fwrite(x.data(), 4, 1000, f);
    }
    fclose(f);
    PhiloxRNG r(42); const uint32_t n = 524160;  // Wan 5B, 832x480, 25 frames: 52 x 30 x 7 x 48
    float s = 0; auto a = std::chrono::steady_clock::now();
    for (int i = 0; i < 3; i++) s += r.randn(n)[i];
    printf("%.0f\n", std::chrono::duration<double, std::nano>(std::chrono::steady_clock::now() - a).count() / 3 / n);
    return s == 12345.f;
}
