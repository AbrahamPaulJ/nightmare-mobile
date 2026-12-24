// dit/061 (threads, fp8 a word at a time) and dit/147 (NEON): a weight repacked the fast way must give the plain loops' tiles, and unpack to the
// weight itself. FAST and PLAIN are ggml-hexagon.cpp's own functions, taken out by run.sh; PLAIN has the threads, the NEON and the fp8 words off.
#include <algorithm>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <thread>
#include <vector>
#if defined(__ARM_NEON)
#include <arm_neon.h>
#endif
#include "ggml.h"
#include "ggml-impl.h"
#include "ggml-quants.h"
#include "ggml-hexagon/htp/htp-ops.h"
#ifndef HTP_CONV2D_TILE_BYTES
#define HTP_CONV2D_TILE_BYTES 2048u
#endif
#include "need.inc"
namespace FAST {
#include "fast.inc"
#ifdef CONTROL
#define CTL 1
#endif
}
namespace PLAIN {
#include "plain.inc"
}
typedef void (*pack_fn)(ggml_tensor *, const void *, size_t);
typedef void (*unpack_fn)(void *, const ggml_tensor *, size_t, size_t);

static int check(const char * name, ggml_type type, pack_fn fast, pack_fn plain, unpack_fn unpack, int64_t k, int64_t rows, int64_t mats, uint32_t seed) {
    ggml_tensor t;
    memset(&t, 0, sizeof(t));
    t.type = type;
    t.ne[0] = k; t.ne[1] = rows; t.ne[2] = mats; t.ne[3] = 1;
    t.nb[0] = ggml_type_size(type); t.nb[1] = ggml_row_size(type, k); t.nb[2] = t.nb[1] * rows; t.nb[3] = t.nb[2] * mats;
    const size_t n = t.nb[3];
    std::vector<uint8_t> src(n), back(n, 0x5a);
    for (auto & b : src) { seed = seed * 1664525u + 1013904223u; b = (uint8_t) (seed >> 16); }
    if (type == GGML_TYPE_F8_E4M3) for (auto & b : src) if (b == 0x80) b = 0;  // stored as 0, on purpose
    const size_t room = (size_t) ((k + 31) / 32) * ((rows + 31) / 32) * mats * 1152 + 256;  // the largest tile is q8_0's, 1088 bytes
    std::vector<uint8_t> a(room, 0xa5), b(room, 0xa5);
    t.data = a.data(); fast(&t, src.data(), n);
#ifdef CTL
    a[room / 3] ^= 1;
#endif
    t.data = b.data(); plain(&t, src.data(), n);
    int bad = 0;
    if (a != b) { size_t i = 0; while (a[i] == b[i]) i++; printf("FAIL %s %lld x %lld x %lld: the fast tiles differ from the plain ones at byte %zu\n", name, (long long) k, (long long) rows, (long long) mats, i); bad++; }
    t.data = a.data(); unpack(back.data(), &t, 0, n);
    if (back != src) { size_t i = 0; while (back[i] == src[i]) i++; printf("FAIL %s %lld x %lld x %lld: unpacked, byte %zu is not the weight's\n", name, (long long) k, (long long) rows, (long long) mats, i); bad++; }
    return bad;
}

int main() {
    // odd rows; one row; a matrix over 1 MB, which takes several threads; three matrices
    const int64_t size[][3] = {{32, 32, 1}, {64, 1, 1}, {96, 33, 1}, {128, 95, 3}, {2048, 1024, 1}, {4096, 1507, 1}, {3840, 640, 2}};
    int bad = 0, n = 0;
    for (auto & s : size) {
#define ONE(T, f) bad += check(#f, T, [](ggml_tensor * t, const void * d, size_t z) { FAST::repack_##f##_tiled(t, d, 0, z); }, \
    [](ggml_tensor * t, const void * d, size_t z) { PLAIN::repack_##f##_tiled(t, d, 0, z); }, FAST::repack_tiled_##f, s[0], s[1], s[2], 7 + n), n++
        ONE(GGML_TYPE_Q4_0, q4_0);
        ONE(GGML_TYPE_Q4_1, q4_1);
        ONE(GGML_TYPE_Q8_0, q8_0);
        ONE(GGML_TYPE_MXFP4, mxfp4);
        bad += check("f8_e4m3", GGML_TYPE_F8_E4M3, FAST::repack_f8_e4m3_tiled, PLAIN::repack_f8_e4m3_tiled, FAST::repack_tiled_f8_e4m3, s[0], s[1], s[2], 7 + n), n++;
    }
    printf("%d weights, %d wrong, NEON %s\n", n, bad,
#if defined(__ARM_NEON) && defined(__aarch64__)
           "on");
#else
           "off (not an ARM machine)");
#endif
    return bad ? 1 : 0;
}
