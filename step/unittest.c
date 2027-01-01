// Is the imitated unit a good one? One product and one attention against plain arithmetic; argument: what NM_UNIT is set to.
#include <math.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include "ggml.h"
#include "ggml-cpu.h"
static float gauss(void) { float s = 0; for (int i = 0; i < 12; ++i) s += (float) rand() / RAND_MAX; return s - 6; }
static float off(const float * a, const float * b, size_t n) { double d = 0, s = 0; for (size_t i = 0; i < n; ++i) { d += (a[i] - b[i]) * (a[i] - b[i]); s += b[i] * b[i]; } return (float) sqrt(d / s); }
int main(int argc, char ** argv) {
    const int zeros = argc > 1 && !strcmp(argv[1], "zeros"); int bad = 0;
    struct ggml_context * c = ggml_init((struct ggml_init_params) { (size_t) 1 << 30, NULL, false });
    for (int t = 0; t < 2; ++t) {
        const int k = t ? 8192 : 1536, n = t ? 1536 : 8192, m = 37;
        float * w = malloc(4ull * k * n), * x = malloc(4ull * k * m), * want = calloc(4ull * n * m, 1);
        for (long i = 0; i < (long) k * n; ++i) w[i] = gauss() * .02f;
        for (long i = 0; i < (long) k * m; ++i) x[i] = gauss() * (i % k == 7 ? 9 : 1) + (t ? .5f : 0);
        for (int r = 0; r < m; ++r) for (int o = 0; o < n; ++o) { float s = 0; for (int i = 0; i < k; ++i) s += x[(long) r * k + i] * w[(long) o * k + i]; want[(long) r * n + o] = s; }
        struct ggml_tensor * tw = ggml_new_tensor_2d(c, GGML_TYPE_Q8_0, k, n), * tx = ggml_new_tensor_2d(c, GGML_TYPE_F32, k, m);
        ggml_quantize_chunk(GGML_TYPE_Q8_0, w, tw->data, 0, n, k, NULL); memcpy(tx->data, x, ggml_nbytes(tx));
        struct ggml_tensor * y = ggml_mul_mat(c, tw, tx); struct ggml_cgraph * g = ggml_new_graph(c); ggml_build_forward_expand(g, y); ggml_graph_compute_with_ctx(c, g, 4);
        const float e = off(y->data, want, (size_t) n * m); printf("product %d inputs, %d outputs: off by %.4f\n", k, n, e); bad |= zeros ? e != 1 : e > .03f;
    }
    for (int t = 0; t < 2; ++t) {
        const int d = 128, h = 12, nq = 300, nk = 700; const float small = t ? 1.0f / 256 : 1;   // V as the 3D model hands it over
        struct ggml_tensor * q = ggml_new_tensor_3d(c, GGML_TYPE_F32, d, nq, h), * ka = ggml_new_tensor_3d(c, GGML_TYPE_F16, d, nk, h), * v = ggml_new_tensor_3d(c, GGML_TYPE_F16, d, nk, h);
        float * fq = q->data, * fk = malloc(4 * d * nk * h), * fv = malloc(4 * d * nk * h), * want = calloc(4 * d * h * nq, 1);
        for (int i = 0; i < d * nk * h; ++i) { fk[i] = gauss(); fv[i] = gauss() * .5f * small; } for (int i = 0; i < d * nq * h; ++i) fq[i] = gauss() * .6f + fk[(i / d * 7 % nk) * d + i % d] * .4f;
        ggml_fp32_to_fp16_row(fk, ka->data, d * nk * h); ggml_fp32_to_fp16_row(fv, v->data, d * nk * h);
        for (int a = 0; a < h; ++a) for (int r = 0; r < nq; ++r) { double s[700], top = -1e9, sum = 0; for (int i = 0; i < nk; ++i) { s[i] = 0; for (int j = 0; j < d; ++j) s[i] += fq[(a * nq + r) * d + j] * fk[(a * nk + i) * d + j]; s[i] /= sqrt(d); if (s[i] > top) top = s[i]; }
            for (int i = 0; i < nk; ++i) { s[i] = exp(s[i] - top); sum += s[i]; } for (int i = 0; i < nk; ++i) for (int j = 0; j < d; ++j) want[(r * h + a) * d + j] += (float) (s[i] / sum * fv[(a * nk + i) * d + j]); }
        struct ggml_tensor * y = ggml_flash_attn_ext(c, q, ka, v, NULL, 1 / sqrtf(d), 0, 0); struct ggml_cgraph * g = ggml_new_graph(c); ggml_build_forward_expand(g, y); ggml_graph_compute_with_ctx(c, g, 4);
        const float e = off(y->data, want, (size_t) d * h * nq); printf("attention, V %s: off by %.4f\n", t ? "divided by 256" : "as it is", e); bad |= zeros ? e != 1 : e > .1f;
    }
    puts(bad ? "unittest: WRONG" : "unittest: as it should be"); return bad;
}
