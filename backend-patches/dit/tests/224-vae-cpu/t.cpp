// dit/224: Anima's full decoder (the Wan / Qwen Image VAE) for one picture on the CPU, with random weights: time, work memory, and the pixels to a file.
// t <out file or -> <latent side> <threads>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <cmath>
#include <random>
#include <vector>
#include "ggml-alloc.h"
#include "ggml-backend.h"
#include "ggml-cpu.h"
#include "ggml.h"
#include "model/vae/wan_vae.hpp"

int main(int c, char** v) {
    const int L = atoi(v[2]), threads = atoi(v[3]);
    ggml_backend_t cpu = ggml_backend_cpu_init();
    ggml_backend_cpu_set_n_threads(cpu, threads);
    ggml_context* wc = ggml_init({(size_t)700 << 20, nullptr, false});
    WAN::WanVAE ae(true, VERSION_WAN2);
    ae.init(wc, {}, "");
    std::map<std::string, ggml_tensor*> P;
    ae.get_param_tensors(P, "");
    std::mt19937 g(7);
    std::normal_distribution<float> d(0, 1);
    for (auto& p : P) {
        ggml_tensor* t = p.second;
        const bool conv = t->type == GGML_TYPE_F16;
        // a conv's fan-in keeps the numbers near 1; bias small; gamma 1
        const float s = conv ? 1.f / std::sqrt((float)(t->ne[0] * t->ne[1] * (t->ne[3] > 1 ? t->ne[2] : 1)) * 128.f) : 0.05f;
        const float m = !conv && p.first.find("gamma") != std::string::npos ? 1.f : 0.f;
        for (int64_t i = 0; i < ggml_nelements(t); i++) {
            const float x = m + s * d(g);
            if (conv) ((ggml_fp16_t*)t->data)[i] = ggml_fp32_to_fp16(x); else ((float*)t->data)[i] = x;
        }
    }
    ggml_context* gc = ggml_init({(size_t)32 << 20, nullptr, true});
    GGMLRunnerContext rc;
    rc.backend = cpu; rc.ggml_ctx = gc; rc.conv2d_direct_enabled = true;  // as the app launches it (vae_conv_direct)
    ggml_tensor* z = ggml_new_tensor_4d(gc, GGML_TYPE_F32, L, L, 1, 16);
    ggml_set_input(z);
    ggml_tensor* o = ae.decode(&rc, z);
    ggml_cgraph* gf = ggml_new_graph_custom(gc, 20480, false);
    ggml_build_forward_expand(gf, o);
    ggml_gallocr_t ga = ggml_gallocr_new(ggml_backend_cpu_buffer_type());
    ggml_gallocr_alloc_graph(ga, gf);
    for (int64_t i = 0; i < ggml_nelements(z); i++) ((float*)z->data)[i] = d(g);
    const int64_t t0 = ggml_time_ms();
    ggml_backend_graph_compute(cpu, gf);
    printf("%dx%d, %d threads: %.1f s, compute buffer %.0f MB\n", L * 8, L * 8, threads, (ggml_time_ms() - t0) / 1000., ggml_gallocr_get_buffer_size(ga, 0) / 1048576.);
    if (strcmp(v[1], "-")) { FILE* f = fopen(v[1], "wb"); fwrite(o->data, 1, ggml_nbytes(o), f); fclose(f); }
    return 0;
}
