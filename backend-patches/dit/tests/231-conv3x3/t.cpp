// dit/231: ggml's CPU conv 2D over the shapes the new copies treat apart: borders, row ends, batches, strides, kernel sizes and types.
// Writes every output's bytes to argv[1]: the build without the patch and the build with it must write the same file.
#include <math.h>
#include <stdio.h>
#include <string.h>
#include <random>
#include <vector>
#include "ggml-cpu.h"
#include "ggml.h"
#ifdef __aarch64__
#ifndef __ARM_FEATURE_FP16_VECTOR_ARITHMETIC
#error "without fp16 arithmetic the fast copy is not compiled and this test would look at nothing"
#endif
#endif
int main(int argc, char** argv) {
    FILE* f = fopen(argv[1], "wb");
    int n = 0;
    std::mt19937 g(1);
    std::normal_distribution<float> d(0, 1);
    for (ggml_type t : {GGML_TYPE_F16, GGML_TYPE_F32})
        for (int k : {1, 3, 5}) for (int s : {1, 2}) for (int dil : {1, 2}) for (int pad : {0, 1, 2})
            for (int w : {5, 16, 37}) for (int h : {5, 23}) for (int b : {1, 2}) for (int threads : {1, 4}) {
                if (dil * (k - 1) + 1 > 5 + 2 * pad) continue;
                ggml_context* c = ggml_init({64 * 1024 * 1024, nullptr, false});
                ggml_tensor *K = ggml_new_tensor_4d(c, t, k, k, 6, 7), *X = ggml_new_tensor_4d(c, GGML_TYPE_F32, w, h, 6, b);
                std::vector<float> v(ggml_nelements(K));
                for (float& x : v) x = d(g);
                if (t == GGML_TYPE_F16) ggml_fp32_to_fp16_row(v.data(), (ggml_fp16_t*)K->data, v.size()); else memcpy(K->data, v.data(), v.size() * 4);
                for (int64_t i = 0; i < ggml_nelements(X); i++) ((float*)X->data)[i] = d(g);
                ggml_tensor* o = ggml_conv_2d_direct(c, K, X, s, s, pad, pad, dil, dil);
                ggml_cgraph* gf = ggml_new_graph(c);
                ggml_build_forward_expand(gf, o);
                ggml_graph_compute_with_ctx(c, gf, threads);
                for (int64_t i = 0; i < ggml_nelements(o); i++) if (!isfinite(((float*)o->data)[i])) { printf("not finite: k %d s %d dil %d pad %d %dx%d\n", k, s, dil, pad, w, h); return 1; }
                fwrite(o->data, 1, ggml_nbytes(o), f);
                n++;
                ggml_free(c);
            }
    fclose(f);
    printf("%d convolutions\n", n);
}
