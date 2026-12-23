// dit/224: the Wan family's VAEs on the CPU: time, work memory, and the values to a file.
// t <out file> <what> <latent side> <latent frames> <threads> [weights]
// what: wan21 (Wan 2.1, Qwen Image, Anima), wan22, qwen21 with "-dec" or "-enc", on random weights and input; "real": a drawn picture (or a clip of it
// moving) through the encoder and the decoder of `weights`, a safetensors file with the Wan names.
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <cmath>
#include <fstream>
#include <random>
#include <string>
#include <vector>
#include "ggml-alloc.h"
#include "ggml-backend.h"
#include "ggml-cpu.h"
#include "ggml.h"
#include "json.hpp"
#include "model/vae/wan_vae.hpp"

typedef std::map<std::string, ggml_tensor*> Params;
static std::mt19937 g(7);
static std::normal_distribution<float> d(0, 1);

static void random_weights(Params& P) {
    for (auto& p : P) {
        ggml_tensor* t = p.second;
        const bool conv = t->type == GGML_TYPE_F16;
        // a convolution's fan-in keeps the numbers near 1; bias small; gamma 1
        const float s = conv ? 1.f / std::sqrt((float)(t->ne[0] * t->ne[1] * (t->ne[3] > 1 ? t->ne[2] : 1)) * 128.f) : 0.05f;
        const float m = !conv && p.first.find("gamma") != std::string::npos ? 1.f : 0.f;
        for (int64_t i = 0; i < ggml_nelements(t); i++) {
            const float x = m + s * d(g);
            if (conv) ((ggml_fp16_t*)t->data)[i] = ggml_fp32_to_fp16(x); else ((float*)t->data)[i] = x;
        }
    }
}

static bool file_weights(Params& P, const char* path) {
    std::ifstream f(path, std::ios::binary);
    uint64_t n = 0;
    f.read((char*)&n, 8);
    std::string h(n, ' ');
    f.read(&h[0], n);
    const auto j = nlohmann::json::parse(h);
    for (auto& p : P) {
        if (!j.contains(p.first)) { printf("%s is not in the file\n", p.first.c_str()); return false; }
        const auto& e = j[p.first];
        const std::string ty = e["dtype"];
        const size_t w = ty == "F32" ? 4 : 2, a = e["data_offsets"][0], b = e["data_offsets"][1], c = ggml_nelements(p.second);
        if (b - a != c * w || (ty != "F32" && ty != "F16" && ty != "BF16")) { printf("%s: %s, %zu bytes for %zu values\n", p.first.c_str(), ty.c_str(), b - a, c); return false; }
        std::vector<char> raw(b - a);
        f.seekg(8 + n + a);
        f.read(raw.data(), raw.size());
        std::vector<float> x(c);
        if (ty == "F32") memcpy(x.data(), raw.data(), raw.size());
        else if (ty == "F16") ggml_fp16_to_fp32_row((const ggml_fp16_t*)raw.data(), x.data(), c);
        else ggml_bf16_to_fp32_row((const ggml_bf16_t*)raw.data(), x.data(), c);
        if (p.second->type == GGML_TYPE_F16) ggml_fp32_to_fp16_row(x.data(), (ggml_fp16_t*)p.second->data, c); else memcpy(p.second->data, x.data(), c * 4);
    }
    return true;
}

static std::vector<float> run(ggml_backend_t cpu, WAN::WanVAE& ae, bool dec, std::vector<int64_t> ne, const std::vector<float>& in, const char* name, int threads) {
    ggml_context* gc = ggml_init({(size_t)64 << 20, nullptr, true});
    GGMLRunnerContext rc;
    rc.backend = cpu; rc.ggml_ctx = gc; rc.conv2d_direct_enabled = true;  // as the app launches it (vae_conv_direct)
    ggml_tensor* z = ggml_new_tensor_4d(gc, GGML_TYPE_F32, ne[0], ne[1], ne[2], ne[3]);
    ggml_set_input(z);
    ggml_tensor* o = ggml_cont(gc, dec ? ae.decode(&rc, z) : ae.encode(&rc, z));
    ggml_cgraph* gf = ggml_new_graph_custom(gc, 65536, false);
    ggml_build_forward_expand(gf, o);
    ggml_gallocr_t ga = ggml_gallocr_new(ggml_backend_cpu_buffer_type());
    ggml_gallocr_alloc_graph(ga, gf);
    memcpy(z->data, in.data(), in.size() * 4);
    const int64_t t0 = ggml_time_ms();
    ggml_backend_graph_compute(cpu, gf);
    printf("%s %lldx%lldx%lld to %lldx%lldx%lld, %d threads: %.1f s, compute buffer %.0f MB\n", name, (long long)ne[0], (long long)ne[1], (long long)ne[2],
           (long long)o->ne[0], (long long)o->ne[1], (long long)o->ne[2], threads, (ggml_time_ms() - t0) / 1000., ggml_gallocr_get_buffer_size(ga, 0) / 1048576.);
    std::vector<float> r((float*)o->data, (float*)o->data + ggml_nelements(o));
    ggml_gallocr_free(ga);
    ggml_free(gc);
    return r;
}

int main(int c, char** v) {
    const std::string what = v[2];
    const int64_t L = atoi(v[3]), F = atoi(v[4]);
    const int threads = atoi(v[5]);
    const bool real = what == "real", dec = what.find("-dec") != std::string::npos;
    ggml_backend_t cpu = ggml_backend_cpu_init();
    ggml_backend_cpu_set_n_threads(cpu, threads);
    ggml_context* wc = ggml_init({(size_t)3000 << 20, nullptr, false});
    const SDVersion ver = what.rfind("wan22", 0) == 0 ? VERSION_WAN2_2_TI2V : what.rfind("qwen21", 0) == 0 ? VERSION_QWEN_IMAGE_2_1 : VERSION_WAN2;
    WAN::WanVAE ae(dec, ver);
    ae.init(wc, {}, "");
    Params P;
    ae.get_param_tensors(P, "");
    if (real) { if (c < 7 || !file_weights(P, v[6])) return 3; } else random_weights(P);
    const int64_t px = L * 8 * (ver == VERSION_WAN2 ? 1 : 2), T = 1 + 4 * (F - 1), C = ae.input_channels / (ae.patch_size * ae.patch_size);
    std::vector<float> out;
    if (real) {  // a gradient, a disc, stripes, thin lines like letters and a noisy corner, sliding 3 pixels a frame
        std::vector<float> x(px * px * T * 3);
        for (int64_t k = 0; k < 3; k++) for (int64_t t = 0; t < T; t++) for (int64_t y = 0; y < px; y++) for (int64_t i = 0; i < px; i++) {
            const float a = (float)(i + 3 * t) / px, b = (float)y / px;
            float q = 0.9f * (k == 0 ? a : k == 1 ? b : 1 - a) + 0.05f;
            if ((a - .4f) * (a - .4f) + (b - .4f) * (b - .4f) < .05f) q = k == 0 ? .85f : .25f;
            if (b > .7f && a < .6f) q = ((i + 3 * t) / 2 + y / 6 * k) % 5 < 2 ? .1f : .95f;
            if (b < .2f && a > .7f) q = .5f + .15f * d(g);
            x[((k * T + t) * px + y) * px + i] = std::min(1.f, std::max(0.f, q)) * 2 - 1;
        }
        const auto z = run(cpu, ae, false, {px, px, T, 3}, x, "encode", threads);
        out = run(cpu, ae, true, {L, L, F, ae.z_dim}, z, "decode", threads);
    } else {
        std::vector<float> x(dec ? L * L * F * ae.z_dim : px * px * T * C);
        for (float& q : x) q = d(g);
        out = dec ? run(cpu, ae, true, {L, L, F, ae.z_dim}, x, v[2], threads) : run(cpu, ae, false, {px, px, T, C}, x, v[2], threads);
    }
    FILE* f = fopen(v[1], "wb");
    if (!f) return 3;
    fwrite(out.data(), 4, out.size(), f);
    fclose(f);
    return 0;
}
