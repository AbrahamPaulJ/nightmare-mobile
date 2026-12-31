// The fused norm, factor and rotation in plain C: what the NPU's operation has to give. Also the reference of the simulator's test.
#pragma once
#include <math.h>
#include <stddef.h>
// a [hd, nh, L], w [hd] or [hd, nh] (rows = 1 or nh), th [2 * hd, L] = (cos, -, sin, -) for each pair; d [hd, L, nh]; tokens t0 to t1
static inline void qkr_ref(float * d, const float * a, const float * w, int rows, const float * th, int hd, int nh, int L, int t0, int t1, float eps) {
    for (int t = t0; t < t1; t++) for (int h = 0; h < nh; h++) {
        const float * x = a + ((size_t) t * nh + h) * hd, * g = w + (rows > 1 ? h * hd : 0), * r = th + (size_t) t * 2 * hd;
        float * o = d + ((size_t) h * L + t) * hd, s = 0;
        for (int i = 0; i < hd; i++) s += x[i] * x[i];
        const float n = 1.0f / sqrtf(s / hd + eps);
        for (int j = 0; j < hd / 2; j++) {
            const float e = x[2 * j] * n * g[2 * j], f = x[2 * j + 1] * n * g[2 * j + 1], c = r[4 * j], z = r[4 * j + 2];
            o[2 * j] = e * c - f * z; o[2 * j + 1] = f * c + e * z;
        }
    }
}
